package com.notebringer.app.ui.editor.blocks

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.util.Locale

/**
 * Shared offline asset allowlist & WebView hardening helper for KaTeX rendering
 * (used by both `OfflineLatexView` and `OffscreenLatexSnapshotter`).
 *
 * Notice: `blockNetworkLoads` is intentionally left `false` so Chromium always routes
 * `https://appassets.androidplatform.net/assets/katex/...` through `shouldInterceptRequest`;
 * every non-allowlisted host, scheme, or asset path is immediately rejected inside
 * `shouldInterceptRequest` with an empty HTTP `403` response.
 */
object KatexWebViewSecurity {

    const val ASSET_BASE_URL = "https://appassets.androidplatform.net/assets/katex/"
    const val TEMPLATE_URL = "${ASSET_BASE_URL}katex_template.html"

    @SuppressLint("SetJavaScriptEnabled")
    fun applyStrictOfflineSettings(settings: WebSettings) {
        settings.javaScriptEnabled = true
        settings.blockNetworkLoads = false
        settings.blockNetworkImage = false
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        @Suppress("DEPRECATION")
        settings.allowFileAccessFromFileURLs = false
        @Suppress("DEPRECATION")
        settings.allowUniversalAccessFromFileURLs = false
        settings.displayZoomControls = false
        settings.builtInZoomControls = false
        settings.setSupportZoom(false)
    }

    fun interceptLocalKatexAsset(
        context: Context,
        request: WebResourceRequest?
    ): WebResourceResponse {
        val url = request?.url?.toString().orEmpty()
        if (!url.startsWith(ASSET_BASE_URL)) {
            return forbiddenResponse()
        }
        val relPath = url.removePrefix(ASSET_BASE_URL)
            .substringBefore('?')
            .substringBefore('#')
        if (relPath.isBlank() || relPath.contains("..") || relPath.startsWith("/")) {
            return forbiddenResponse()
        }

        return runCatching {
            val stream = context.assets.open("katex/$relPath")
            val mime = when {
                relPath.endsWith(".html") -> "text/html"
                relPath.endsWith(".css") -> "text/css"
                relPath.endsWith(".js") -> "application/javascript"
                relPath.endsWith(".woff2") -> "font/woff2"
                relPath.endsWith(".woff") -> "font/woff"
                relPath.endsWith(".ttf") -> "font/ttf"
                else -> "application/octet-stream"
            }
            WebResourceResponse(mime, "utf-8", stream)
        }.getOrElse {
            forbiddenResponse()
        }
    }

    private fun forbiddenResponse(): WebResourceResponse = WebResourceResponse(
        "text/plain",
        "utf-8",
        403,
        "Forbidden",
        emptyMap(),
        ByteArrayInputStream(ByteArray(0))
    )

    fun toRgbaCss(colorArgb: Int): String {
        val alpha = ((colorArgb ushr 24) and 0xFF) / 255f
        val r = (colorArgb ushr 16) and 0xFF
        val g = (colorArgb ushr 8) and 0xFF
        val b = colorArgb and 0xFF
        return String.format(Locale.US, "rgba(%d,%d,%d,%.3f)", r, g, b, alpha)
    }

    fun buildRenderJsCall(
        latex: String,
        isDisplay: Boolean,
        colorCss: String,
        fontSizePx: Float
    ): String {
        val quotedLatex = JSONObject.quote(latex)
        val quotedColor = JSONObject.quote(colorCss)
        return "renderMath($quotedLatex, $isDisplay, $quotedColor, $fontSizePx);"
    }
}
