package com.notebringer.app.ui.editor.blocks

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.LruCache
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.notebringer.app.core.MemoryProfile
import com.notebringer.app.core.MemoryProfileResolver
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.ceil
import kotlin.math.roundToInt

data class LatexBitmapKey(
    val latex: String,
    val isDisplay: Boolean,
    val widthBucketPt: Int,
    val textColorArgb: Int,
    val fontSizeTenthsPt: Int,
    val densityBucket: Int
)

data class LatexBitmapEntry(
    val imageBitmap: ImageBitmap,
    val byteCount: Int,
    val widthDp: Float,
    val heightDp: Float
)

/**
 * Single lazily initialized, FIFO `Mutex`-serialized headless KaTeX `WebView` service backing all
 * resting equations in `OfflineLatexView`. Eliminates mounting live Chromium `WebView` instances per
 * equation while keeping bitmaps in a memory-tier-bounded `LruCache` and releasing the idle
 * `WebView` automatically after 30 seconds of inactivity or on `onTrimMemory`.
 */
class SharedLatexBitmapRenderer private constructor(
    context: Context,
    maxCacheBytes: Int
) {
    private val appContext = context.applicationContext
    private val renderMutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())

    private val cache = object : LruCache<LatexBitmapKey, LatexBitmapEntry>(maxCacheBytes.coerceAtLeast(4 * 1024 * 1024)) {
        override fun sizeOf(key: LatexBitmapKey, value: LatexBitmapEntry): Int = value.byteCount
    }

    private var webView: WebView? = null
    private var templateReadyDeferred: CompletableDeferred<Boolean>? = null
    private var activeRenderDeferred: CompletableDeferred<Pair<Float, Float>>? = null
    private var measuredDpr: Float = 1f
    private var visualRequestSeq: Long = 1L
    private var idleDestroyJob: Job? = null

    @Volatile
    private var webViewCooldownUntilMs: Long = 0L

    fun getCached(key: LatexBitmapKey): LatexBitmapEntry? = cache.get(key)

    suspend fun renderEquation(
        latex: String,
        isDisplay: Boolean,
        widthBucketPt: Int,
        textColorArgb: Int,
        fontSizePt: Float,
        density: Float
    ): LatexBitmapEntry? {
        if (latex.isBlank() || !KatexAssetAvailability.isAvailable(appContext)) return null
        if (System.currentTimeMillis() < webViewCooldownUntilMs) return null
        val safeFontPt = fontSizePt.takeIf { it.isFinite() }?.coerceIn(8f, 64f) ?: 15f
        val logicalDensity = density.takeIf { it.isFinite() && it > 0f } ?: 1f
        val safeDensity = logicalDensity.coerceIn(2f, 3f)
        val densityBucket = (safeDensity * 100f).roundToInt().coerceIn(100, 400)
        val key = LatexBitmapKey(
            latex = latex,
            isDisplay = isDisplay,
            widthBucketPt = widthBucketPt.coerceAtLeast(48),
            textColorArgb = textColorArgb,
            fontSizeTenthsPt = (safeFontPt * 10f).roundToInt(),
            densityBucket = densityBucket
        )
        cache.get(key)?.let { return it }

        return renderMutex.withLock {
            cache.get(key)?.let { return@withLock it }
            if (System.currentTimeMillis() < webViewCooldownUntilMs) return@withLock null
            idleDestroyJob?.cancel()

            val rendered = runCatching {
                withContext(Dispatchers.Main.immediate) {
                    renderOnMain(
                        latex = latex,
                        isDisplay = isDisplay,
                        containerWidthPt = widthBucketPt.coerceAtLeast(48).toFloat(),
                        textColorArgb = textColorArgb,
                        fontSizePt = safeFontPt,
                        density = safeDensity,
                        logicalDensity = logicalDensity
                    )
                }
            }.getOrNull()
            if (rendered != null) {
                cache.put(key, rendered)
            }
            scheduleIdleWebViewTeardown()
            rendered
        }
    }

    fun trimMemoryFraction(keepFraction: Float) {
        val target = (cache.maxSize() * keepFraction.coerceIn(0f, 1f)).toInt()
        cache.trimToSize(target)
        if (keepFraction <= 0.01f) {
            releaseIdleWebViewNow()
        }
    }

    fun evictAll() {
        cache.evictAll()
        releaseIdleWebViewNow()
    }

    fun releaseIdleWebViewNow() {
        idleDestroyJob?.cancel()
        idleDestroyJob = null
        val destroyTask = {
            if (!renderMutex.isLocked) {
                destroyWebViewUnsafe()
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            destroyTask()
        } else {
            mainHandler.post(destroyTask)
        }
    }

    private fun destroyWebViewUnsafe() {
        runCatching {
            activeRenderDeferred?.cancel()
            activeRenderDeferred = null
            templateReadyDeferred?.cancel()
            templateReadyDeferred = null
            webView?.apply {
                stopLoading()
                removeJavascriptInterface("NotebringerKatex")
                clearHistory()
                destroy()
            }
        }
        webView = null
    }

    private fun scheduleIdleWebViewTeardown() {
        idleDestroyJob?.cancel()
        idleDestroyJob = scope.launch {
            delay(IDLE_WEBVIEW_TIMEOUT_MS)
            releaseIdleWebViewNow()
        }
    }

    private suspend fun renderOnMain(
        latex: String,
        isDisplay: Boolean,
        containerWidthPt: Float,
        textColorArgb: Int,
        fontSizePt: Float,
        density: Float,
        logicalDensity: Float
    ): LatexBitmapEntry? {
        val wv = ensureWebViewOnMain() ?: return null
        val dpr = measuredDpr.coerceAtLeast(1f)
        val containerPhysW = (containerWidthPt * density).roundToInt().coerceIn(48, MAX_EDGE_PX)
        val initialPhysH = (fontSizePt * density * 4f).roundToInt().coerceIn(48, 512)
        if (runCatching { measureAndLayout(wv, containerPhysW, initialPhysH) }.isFailure) {
            destroyWebViewUnsafe()
            return null
        }

        val fontSizeCssPx = (fontSizePt * density) / dpr
        val colorCss = KatexWebViewSecurity.toRgbaCss(textColorArgb)
        val jsCall = KatexWebViewSecurity.buildRenderJsCall(latex, isDisplay, colorCss, fontSizeCssPx)

        val sizeDeferred = CompletableDeferred<Pair<Float, Float>>()
        activeRenderDeferred = sizeDeferred
        if (runCatching { wv.evaluateJavascript(jsCall, null) }.isFailure) {
            if (activeRenderDeferred === sizeDeferred) activeRenderDeferred = null
            destroyWebViewUnsafe()
            return null
        }

        val cssSize = withTimeoutOrNull(RENDER_TIMEOUT_MS) { sizeDeferred.await() }
        if (activeRenderDeferred === sizeDeferred) {
            activeRenderDeferred = null
        }
        if (cssSize == null || !cssSize.first.isFinite() || !cssSize.second.isFinite()) {
            Log.w(TAG, "Shared KaTeX snapshot timed out or invalid metrics for equation.")
            return null
        }

        val rawW = ceil(cssSize.first * dpr).toInt().coerceAtLeast(1)
        val rawH = ceil(cssSize.second * dpr).toInt().coerceAtLeast(1)
        val targetW = if (isDisplay) maxOf(rawW, containerPhysW) else rawW

        val downscale = minOf(
            1f,
            MAX_EDGE_PX.toFloat() / targetW.toFloat(),
            MAX_EDGE_PX.toFloat() / rawH.toFloat()
        )
        val bmpW = (targetW * downscale).roundToInt().coerceIn(1, MAX_EDGE_PX)
        val bmpH = (rawH * downscale).roundToInt().coerceIn(1, MAX_EDGE_PX)

        return runCatching {
            measureAndLayout(wv, targetW, rawH)
            awaitVisualCommitBestEffort(wv)

            val bitmap = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.TRANSPARENT)
            val canvas = Canvas(bitmap)
            if (downscale < 0.999f) {
                canvas.scale(downscale, downscale)
            }
            wv.draw(canvas)
            val widthDp = (bmpW / logicalDensity).takeIf { it.isFinite() }?.coerceAtLeast(14f) ?: 24f
            val heightDp = (bmpH / logicalDensity).takeIf { it.isFinite() }?.coerceAtLeast(18f) ?: 22f
            LatexBitmapEntry(
                imageBitmap = bitmap.asImageBitmap(),
                byteCount = bitmap.byteCount,
                widthDp = (widthDp * 10f).roundToInt() / 10f,
                heightDp = (heightDp * 10f).roundToInt() / 10f
            )
        }.onFailure {
            Log.w(TAG, "KaTeX bitmap capture failed", it)
        }.getOrNull()
    }

    private suspend fun ensureWebViewOnMain(): WebView? {
        val existing = webView
        val ready = templateReadyDeferred
        if (existing != null && ready != null) {
            val loaded = withTimeoutOrNull(TEMPLATE_TIMEOUT_MS) { ready.await() } ?: false
            if (loaded) return existing
            destroyWebViewUnsafe()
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
                        runCatching {
                            view.evaluateJavascript("(window.devicePixelRatio || 1).toString()") { res ->
                                val dprVal = res?.trim('"')?.toFloatOrNull()
                                measuredDpr = (dprVal ?: view.resources.displayMetrics.density).coerceIn(1f, 4f)
                                createdDeferred.complete(true)
                            }
                        }.onFailure {
                            createdDeferred.complete(false)
                        }
                    }

                    override fun onRenderProcessGone(
                        view: WebView?,
                        detail: RenderProcessGoneDetail?
                    ): Boolean {
                        Log.w(TAG, "WebView render process gone; falling back safely.")
                        createdDeferred.complete(false)
                        activeRenderDeferred?.cancel()
                        activeRenderDeferred = null
                        destroyWebViewUnsafe()
                        return true
                    }
                }
                onResume()
                measureAndLayout(this, 512, 256)
                loadUrl(KatexWebViewSecurity.TEMPLATE_URL)
            }
        }.onFailure { err ->
            Log.w(TAG, "WebView unavailable for KaTeX rendering; using text fallback.", err)
            webViewCooldownUntilMs = System.currentTimeMillis() + 30_000L
            createdDeferred.complete(false)
        }.getOrNull() ?: return null

        webView = created
        val loaded = withTimeoutOrNull(TEMPLATE_TIMEOUT_MS) { createdDeferred.await() } ?: false
        if (!loaded) {
            destroyWebViewUnsafe()
            return null
        }
        return created
    }

    private suspend fun awaitVisualCommitBestEffort(wv: WebView) {
        val deferred = CompletableDeferred<Unit>()
        val reqId = visualRequestSeq++
        runCatching {
            wv.postVisualStateCallback(
                reqId,
                object : WebView.VisualStateCallback() {
                    override fun onComplete(requestId: Long) {
                        if (requestId == reqId) deferred.complete(Unit)
                    }
                }
            )
            wv.invalidate()
        }.onFailure {
            deferred.complete(Unit)
        }
        withTimeoutOrNull(300L) { deferred.await() }
    }

    private fun measureAndLayout(wv: WebView, widthPx: Int, heightPx: Int) {
        val wSpec = View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY)
        val hSpec = View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY)
        wv.measure(wSpec, hSpec)
        wv.layout(0, 0, widthPx, heightPx)
    }

    companion object {
        private const val TAG = "SharedLatexBitmap"
        private const val IDLE_WEBVIEW_TIMEOUT_MS = 30_000L
        private const val TEMPLATE_TIMEOUT_MS = 3_000L
        private const val RENDER_TIMEOUT_MS = 2_500L
        private const val MAX_EDGE_PX = 2480

        @Volatile
        private var instance: SharedLatexBitmapRenderer? = null

        fun getOrCreate(
            context: Context,
            memoryProfile: MemoryProfile? = null
        ): SharedLatexBitmapRenderer {
            instance?.let { return it }
            return synchronized(this) {
                instance ?: run {
                    val cfg = memoryProfile?.config ?: MemoryProfileResolver.resolveFromContext(context)
                    SharedLatexBitmapRenderer(
                        context = context.applicationContext,
                        maxCacheBytes = cfg.latexBitmapCacheMaxBytes
                    ).also { instance = it }
                }
            }
        }
    }
}
