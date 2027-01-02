package dev.j3pf.rp.ui.chat

import android.annotation.SuppressLint
import android.view.View
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.j3pf.rp.ui.theme.RpShapes
import dev.j3pf.rp.ui.theme.rpSurfaces
import java.io.ByteArrayInputStream

private val ANDROID_FALLBACK_STYLE_OR_SCRIPT_RE =
    Regex("<(style|script)\\b[^>]*>[\\s\\S]*?</\\1\\s*>", RegexOption.IGNORE_CASE)
private val ANDROID_FALLBACK_TAG_RE = Regex("<[^>]+>")

internal fun extractAndroidHtmlFallbackText(
    html: String,
    compact: Boolean,
): String {
    val bounded = if (html.length > MAX_SANDBOXED_HTML_CHARS) html.substring(0, MAX_SANDBOXED_HTML_CHARS) else html
    return bounded
        .replace(ANDROID_FALLBACK_STYLE_OR_SCRIPT_RE, " ")
        .replace(ANDROID_FALLBACK_TAG_RE, " ")
        .replace(Regex("\\s+"), " ")
        .trim()
        .take(if (compact) 280 else 1200)
}

internal fun updateSandboxedWebView(
    webView: WebView,
    document: String,
    bgColorInt: Int,
    compact: Boolean,
) {
    webView.setBackgroundColor(bgColorInt)
    webView.settings.setSupportZoom(!compact)
    webView.settings.builtInZoomControls = !compact
    webView.settings.displayZoomControls = false
    if (webView.tag != document) {
        webView.tag = document
        webView.loadDataWithBaseURL("about:blank", document, "text/html", "UTF-8", null)
    }
}

internal fun releaseSandboxedWebView(webView: WebView) {
    runCatching {
        webView.stopLoading()
        webView.loadUrl("about:blank")
        webView.webViewClient = WebViewClient()
        (webView.parent as? ViewGroup)?.removeView(webView)
        webView.removeAllViews()
        webView.destroy()
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
actual fun SandboxedHtmlPreview(
    html: String,
    css: String?,
    compact: Boolean,
    modifier: Modifier,
) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val bgHex = if (isDark) "#11161D" else "#F8FAFC"
    val fgHex = if (isDark) "#E6EDF3" else "#0F172A"
    val bgColorInt = surfaces.insetBlock.toArgb()
    val document = remember(html, css, bgHex, fgHex) { buildSandboxedHtmlDocument(html, css, bgHex, fgHex) }
    var webViewUnavailable by remember { mutableStateOf(false) }

    Surface(
        shape = RpShapes.small,
        color = surfaces.insetBlock,
        border = BorderStroke(1.dp, surfaces.hairline),
        modifier = modifier.fillMaxWidth().height(if (compact) 200.dp else 440.dp),
    ) {
        if (webViewUnavailable) {
            val fallback = remember(html, compact) { extractAndroidHtmlFallbackText(html, compact) }
            Column(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(10.dp),
            ) {
                Text(
                    text =
                        fallback.ifBlank {
                            "Vista HTML no disponible (${((html.length + 512) / 1024).coerceAtLeast(1)} KB)"
                        },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            AndroidView(
                modifier = Modifier.fillMaxWidth(),
                factory = { ctx ->
                    runCatching {
                        WebView(ctx).apply {
                            setBackgroundColor(bgColorInt)
                            settings.javaScriptEnabled = false
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            @Suppress("DEPRECATION")
                            settings.allowFileAccessFromFileURLs = false
                            @Suppress("DEPRECATION")
                            settings.allowUniversalAccessFromFileURLs = false
                            settings.blockNetworkLoads = true
                            settings.blockNetworkImage = true
                            settings.domStorageEnabled = false
                            @Suppress("DEPRECATION")
                            settings.databaseEnabled = false
                            settings.cacheMode = WebSettings.LOAD_NO_CACHE
                            settings.loadWithOverviewMode = true
                            settings.useWideViewPort = true
                            settings.setSupportZoom(!compact)
                            settings.builtInZoomControls = !compact
                            settings.displayZoomControls = false
                            webViewClient =
                                object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(
                                        view: WebView?,
                                        request: WebResourceRequest?,
                                    ): Boolean = true

                                    override fun shouldInterceptRequest(
                                        view: WebView?,
                                        request: WebResourceRequest?,
                                    ): WebResourceResponse? {
                                        val scheme = request?.url?.scheme?.lowercase()
                                        if (scheme == "about" || scheme == "data") return null
                                        return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                                    }
                                }
                        }
                    }.getOrElse {
                        webViewUnavailable = true
                        View(ctx)
                    }
                },
                update = { view ->
                    val webView = view as? WebView ?: return@AndroidView
                    updateSandboxedWebView(
                        webView = webView,
                        document = document,
                        bgColorInt = bgColorInt,
                        compact = compact,
                    )
                },
                onRelease = { view ->
                    val webView = view as? WebView ?: return@AndroidView
                    releaseSandboxedWebView(webView)
                },
            )
        }
    }
}
