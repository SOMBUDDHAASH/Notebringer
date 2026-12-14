package com.notebringer.app.data.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.notebringer.app.ui.editor.blocks.KatexAssetAvailability
import com.notebringer.app.ui.editor.blocks.KatexWebViewSecurity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.Closeable
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Single reusable headless `WebView` snapshotter that renders KaTeX equations to transparent
 * high-DPI bitmaps for off-screen PDF export using strictly local `assets/katex/` resources.
 *
 * Lifecycle: instantiate per export session and invoke [close] inside a `finally` block so the
 * underlying `WebView` and export-scoped bitmap cache are released cleanly.
 */
class OffscreenLatexSnapshotter(
    context: Context
) : Closeable {

    private val appContext = context.applicationContext
    private val renderMutex = Mutex()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val cache = mutableMapOf<LatexCacheKey, Bitmap>()

    private var webView: WebView? = null
    private var templateReadyDeferred: CompletableDeferred<Boolean>? = null
    private var activeRenderDeferred: CompletableDeferred<Pair<Float, Float>>? = null
    private var measuredDevicePixelRatio: Float = 1f
    private var visualRequestSeq: Long = 1L
    private var isClosed = false

    private data class LatexCacheKey(
        val latex: String,
        val isDisplay: Boolean,
        val maxWidthPtRounded: Int,
        val textColorArgb: Int,
        val dpi: Int,
        val baseFontSizeTenthsPt: Int
    )

    suspend fun renderToBitmap(
        latex: String,
        isDisplay: Boolean,
        maxWidthPt: Float,
        textColorArgb: Int,
        dpi: Int
    ): Bitmap? = renderToBitmapWithFontSize(
        latex = latex,
        isDisplay = isDisplay,
        maxWidthPt = maxWidthPt,
        textColorArgb = textColorArgb,
        dpi = dpi,
        baseFontSizePt = if (isDisplay) DEFAULT_DISPLAY_FONT_PT else DEFAULT_INLINE_FONT_PT
    )

    suspend fun renderToBitmapWithFontSize(
        latex: String,
        isDisplay: Boolean,
        maxWidthPt: Float,
        textColorArgb: Int,
        dpi: Int,
        baseFontSizePt: Float
    ): Bitmap? {
        if (latex.isBlank() || maxWidthPt <= 0f) return null

        val clampedBasePt = baseFontSizePt.coerceIn(6f, 36f)
        val cacheKey = LatexCacheKey(
            latex = latex,
            isDisplay = isDisplay,
            maxWidthPtRounded = maxWidthPt.roundToInt(),
            textColorArgb = textColorArgb,
            dpi = dpi,
            baseFontSizeTenthsPt = (clampedBasePt * 10f).roundToInt()
        )

        return renderMutex.withLock {
            if (isClosed) return@withLock null
            cache[cacheKey]?.takeIf { !it.isRecycled }?.let { return@withLock it }

            val scalePxPerPt = effectiveScaleForDpi(dpi)
            if (!KatexAssetAvailability.hasRequiredAssets(appContext)) {
                Log.w(TAG, "Offline KaTeX assets missing during PDF export; falling back to monospace text.")
                val fallback = renderFallbackMonospaceBitmap(
                    latex = latex,
                    maxWidthPt = maxWidthPt,
                    textColorArgb = textColorArgb,
                    scalePxPerPt = scalePxPerPt
                )
                cache[cacheKey] = fallback
                return@withLock fallback
            }

            val bitmap = withContext(Dispatchers.Main) {
                renderInternalOnMain(
                    latex = latex,
                    isDisplay = isDisplay,
                    maxWidthPt = maxWidthPt,
                    textColorArgb = textColorArgb,
                    scalePxPerPt = scalePxPerPt,
                    baseFontSizePt = clampedBasePt
                )
            } ?: renderFallbackMonospaceBitmap(
                latex = latex,
                maxWidthPt = maxWidthPt,
                textColorArgb = textColorArgb,
                scalePxPerPt = scalePxPerPt
            )

            cache[cacheKey] = bitmap
            bitmap
        }
    }

    private suspend fun renderInternalOnMain(
        latex: String,
        isDisplay: Boolean,
        maxWidthPt: Float,
        textColorArgb: Int,
        scalePxPerPt: Float,
        baseFontSizePt: Float
    ): Bitmap? {
        val wv = ensureWebViewInitializedOnMain() ?: return null
        val dpr = measuredDevicePixelRatio.coerceAtLeast(1f)

        // Pre-layout the container so CSS `%` widths (display mode centering) match maxWidthPt.
        val containerPhysW = (maxWidthPt * scalePxPerPt).roundToInt().coerceIn(32, MAX_BITMAP_EDGE_PX)
        val initialPhysH = (baseFontSizePt * scalePxPerPt * 4f).roundToInt().coerceIn(64, 512)
        measureAndLayoutWebView(wv, containerPhysW, initialPhysH)

        // Convert target physical font size into CSS px accounting for Chromium's DPR multiplier.
        val fontSizeCssPx = (baseFontSizePt * scalePxPerPt) / dpr
        val colorCss = KatexWebViewSecurity.toRgbaCss(textColorArgb)
        val jsCall = KatexWebViewSecurity.buildRenderJsCall(
            latex = latex,
            isDisplay = isDisplay,
            colorCss = colorCss,
            fontSizePx = fontSizeCssPx
        )

        val sizeDeferred = CompletableDeferred<Pair<Float, Float>>()
        activeRenderDeferred = sizeDeferred
        wv.evaluateJavascript(jsCall, null)

        val cssSize = withTimeoutOrNull(RENDER_TIMEOUT_MS) { sizeDeferred.await() }
        if (activeRenderDeferred === sizeDeferred) {
            activeRenderDeferred = null
        }

        if (cssSize == null) {
            Log.w(TAG, "KaTeX off-screen snapshot timed out after ${RENDER_TIMEOUT_MS}ms; rendering fallback box.")
            return null
        }

        val rawW = ceil(cssSize.first * dpr).toInt().coerceAtLeast(1)
        val rawH = ceil(cssSize.second * dpr).toInt().coerceAtLeast(1)
        val targetW = if (isDisplay) maxOf(rawW, containerPhysW) else rawW

        val downscale = minOf(
            1f,
            MAX_BITMAP_EDGE_PX.toFloat() / targetW.toFloat(),
            MAX_BITMAP_EDGE_PX.toFloat() / rawH.toFloat()
        )
        val bitmapW = (targetW * downscale).roundToInt().coerceIn(1, MAX_BITMAP_EDGE_PX)
        val bitmapH = (rawH * downscale).roundToInt().coerceIn(1, MAX_BITMAP_EDGE_PX)

        measureAndLayoutWebView(wv, targetW, rawH)
        awaitVisualCommitBestEffort(wv)

        return runCatching {
            val bitmap = Bitmap.createBitmap(bitmapW, bitmapH, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.TRANSPARENT)
            val canvas = Canvas(bitmap)
            if (downscale < 0.999f) {
                canvas.scale(downscale, downscale)
            }
            wv.draw(canvas)
            bitmap
        }.onFailure { err ->
            Log.w(TAG, "WebView draw failed during off-screen KaTeX snapshot", err)
        }.getOrNull()
    }

    private suspend fun ensureWebViewInitializedOnMain(): WebView? {
        if (isClosed) return null
        val existing = webView
        val ready = templateReadyDeferred
        if (existing != null && ready != null) {
            val loaded = withTimeoutOrNull(TEMPLATE_LOAD_TIMEOUT_MS) { ready.await() } ?: false
            return if (loaded && !isClosed) existing else null
        }

        val createdDeferred = CompletableDeferred<Boolean>()
        templateReadyDeferred = createdDeferred

        val created = runCatching {
            WebView(appContext).apply {
                layoutParams = ViewGroup.LayoutParams(512, 256)
                setBackgroundColor(Color.TRANSPARENT)
                setWillNotDraw(false)
                isVerticalScrollBarEnabled = false
                isHorizontalScrollBarEnabled = false
                KatexWebViewSecurity.applyStrictOfflineSettings(settings)
                settings.useWideViewPort = false
                settings.loadWithOverviewMode = false

                val bridge = object {
                    @JavascriptInterface
                    fun onRendered(widthPx: Float, heightPx: Float) {
                        mainHandler.post {
                            activeRenderDeferred?.complete(widthPx to heightPx)
                        }
                    }
                }
                addJavascriptInterface(bridge, "NotebringerKatex")

                webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): WebResourceResponse = KatexWebViewSecurity.interceptLocalKatexAsset(appContext, request)

                    override fun onPageFinished(view: WebView?, url: String?) {
                        if (view == null) {
                            createdDeferred.complete(false)
                            return
                        }
                        view.evaluateJavascript("(window.devicePixelRatio || 1).toString()") { result ->
                            val parsedDpr = result?.trim('"')?.toFloatOrNull()
                            measuredDevicePixelRatio =
                                (parsedDpr ?: view.resources.displayMetrics.density).coerceIn(1f, 4f)
                            createdDeferred.complete(true)
                        }
                    }
                }

                onResume()
                measureAndLayoutWebView(this, 512, 256)
                loadUrl(KatexWebViewSecurity.TEMPLATE_URL)
            }
        }.onFailure { err ->
            Log.w(TAG, "Failed to create off-screen WebView for KaTeX snapshotter", err)
            createdDeferred.complete(false)
        }.getOrNull() ?: return null

        webView = created
        val loaded = withTimeoutOrNull(TEMPLATE_LOAD_TIMEOUT_MS) { createdDeferred.await() } ?: false
        return if (loaded && !isClosed) created else null
    }

    private suspend fun awaitVisualCommitBestEffort(wv: WebView) {
        val visualReady = CompletableDeferred<Unit>()
        val reqId = visualRequestSeq++
        wv.postVisualStateCallback(
            reqId,
            object : WebView.VisualStateCallback() {
                override fun onComplete(requestId: Long) {
                    if (requestId == reqId) {
                        visualReady.complete(Unit)
                    }
                }
            }
        )
        wv.invalidate()
        // Short guard because Chromium may suppress visual state callbacks on unattached WebViews.
        withTimeoutOrNull(VISUAL_COMMIT_WAIT_MS) { visualReady.await() }
    }

    private fun measureAndLayoutWebView(wv: WebView, widthPx: Int, heightPx: Int) {
        val wSpec = View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY)
        val hSpec = View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY)
        wv.measure(wSpec, hSpec)
        wv.layout(0, 0, widthPx, heightPx)
    }

    private fun renderFallbackMonospaceBitmap(
        latex: String,
        maxWidthPt: Float,
        textColorArgb: Int,
        scalePxPerPt: Float
    ): Bitmap {
        val maxWidthPx = (maxWidthPt * scalePxPerPt).roundToInt().coerceIn(48, MAX_BITMAP_EDGE_PX)
        val padPx = (6f * scalePxPerPt).roundToInt().coerceAtLeast(4)
        val availableTextW = (maxWidthPx - padPx * 2).coerceAtLeast(24)

        val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.MONOSPACE
            textSize = (10f * scalePxPerPt).coerceAtLeast(10f)
            color = withAlpha(textColorArgb, 200)
        }
        val layout = StaticLayout.Builder
            .obtain(latex.trim(), 0, latex.trim().length, textPaint, availableTextW)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setIncludePad(false)
            .build()

        var maxLineW = 0f
        for (line in 0 until layout.lineCount) {
            maxLineW = maxOf(maxLineW, layout.getLineWidth(line))
        }
        val boxW = (ceil(maxLineW).toInt() + padPx * 2).coerceIn(24, maxWidthPx)
        val boxH = (layout.height + padPx * 2).coerceIn(24, MAX_BITMAP_EDGE_PX)

        val bitmap = Bitmap.createBitmap(boxW, boxH, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.TRANSPARENT)
        val canvas = Canvas(bitmap)

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = withAlpha(textColorArgb, 18)
        }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (0.75f * scalePxPerPt).coerceAtLeast(1f)
            color = withAlpha(textColorArgb, 72)
        }
        val rect = RectF(
            borderPaint.strokeWidth / 2f,
            borderPaint.strokeWidth / 2f,
            boxW - borderPaint.strokeWidth / 2f,
            boxH - borderPaint.strokeWidth / 2f
        )
        val radius = 4f * scalePxPerPt
        canvas.drawRoundRect(rect, radius, radius, bgPaint)
        canvas.drawRoundRect(rect, radius, radius, borderPaint)

        canvas.save()
        canvas.translate(padPx.toFloat(), padPx.toFloat())
        layout.draw(canvas)
        canvas.restore()
        return bitmap
    }

    override fun close() {
        isClosed = true
        activeRenderDeferred?.cancel()
        activeRenderDeferred = null
        templateReadyDeferred?.cancel()
        templateReadyDeferred = null

        val destroyAction = {
            webView?.apply {
                stopLoading()
                removeJavascriptInterface("NotebringerKatex")
                clearHistory()
                destroy()
            }
            webView = null
            cache.clear()
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            destroyAction()
        } else {
            mainHandler.post(destroyAction)
        }
    }

    private fun withAlpha(argb: Int, alpha: Int): Int =
        (argb and 0x00FFFFFF) or ((alpha.coerceIn(0, 255)) shl 24)

    companion object {
        private const val TAG = "OffscreenLatexSnapshot"
        private const val TEMPLATE_LOAD_TIMEOUT_MS = 3_000L
        private const val RENDER_TIMEOUT_MS = 3_000L
        private const val VISUAL_COMMIT_WAIT_MS = 350L
        private const val MAX_EXPORT_SCALE = 4.2f
        private const val MAX_BITMAP_EDGE_PX = 4096
        private const val DEFAULT_DISPLAY_FONT_PT = 13f
        private const val DEFAULT_INLINE_FONT_PT = 11.5f

        fun effectiveScaleForDpi(dpi: Int): Float =
            (dpi.coerceAtLeast(72) / 72f).coerceIn(1f, MAX_EXPORT_SCALE)
    }
}
