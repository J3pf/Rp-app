package dev.j3pf.rp.ui.chat

import android.annotation.SuppressLint
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.j3pf.rp.ui.theme.RpShapes
import dev.j3pf.rp.ui.theme.rpSurfaces
import java.io.ByteArrayInputStream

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

    Surface(
        shape = RpShapes.small,
        color = surfaces.insetBlock,
        border = BorderStroke(1.dp, surfaces.hairline),
        modifier = modifier.fillMaxWidth().height(if (compact) 200.dp else 440.dp),
    ) {
        AndroidView(
            modifier = Modifier.fillMaxWidth(),
            factory = { ctx ->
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
            },
            update = { webView ->
                if (webView.tag != document) {
                    webView.tag = document
                    webView.loadDataWithBaseURL("about:blank", document, "text/html", "UTF-8", null)
                }
            },
            onRelease = { webView ->
                webView.stopLoading()
                webView.destroy()
            },
        )
    }
}
