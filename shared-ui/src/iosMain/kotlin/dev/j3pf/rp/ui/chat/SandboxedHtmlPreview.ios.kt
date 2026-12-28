package dev.j3pf.rp.ui.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.UIKitView
import dev.j3pf.rp.ui.theme.RpShapes
import dev.j3pf.rp.ui.theme.rpSurfaces
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCSignatureOverride
import kotlinx.cinterop.readValue
import platform.CoreGraphics.CGRectZero
import platform.Foundation.NSURL
import platform.UIKit.UIColor
import platform.WebKit.WKNavigationAction
import platform.WebKit.WKNavigationActionPolicy
import platform.WebKit.WKNavigationDelegateProtocol
import platform.WebKit.WKNavigationTypeOther
import platform.WebKit.WKWebView
import platform.WebKit.WKWebViewConfiguration
import platform.WebKit.WKWebsiteDataStore
import platform.darwin.NSObject

@OptIn(ExperimentalForeignApi::class)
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
    val document = remember(html, css, bgHex, fgHex) { buildSandboxedHtmlDocument(html, css, bgHex, fgHex) }
    val holder = remember { IosSandboxedWebViewHolder() }

    DisposableEffect(holder) {
        onDispose { holder.dispose() }
    }

    Surface(
        shape = RpShapes.small,
        color = surfaces.insetBlock,
        border = BorderStroke(1.dp, surfaces.hairline),
        modifier = modifier.fillMaxWidth().height(if (compact) 200.dp else 440.dp),
    ) {
        UIKitView(
            modifier = Modifier.fillMaxWidth(),
            factory = { holder.createWebView(document = document, isDark = isDark) },
            update = { webView -> holder.update(webView = webView, document = document, isDark = isDark) },
        )
    }
}

@OptIn(ExperimentalForeignApi::class)
private class IosSandboxedWebViewHolder {
    private val navigationDelegate = SandboxedNavigationDelegate()
    private var webView: WKWebView? = null
    private var lastLoadedDocument: String? = null

    fun createWebView(
        document: String,
        isDark: Boolean,
    ): WKWebView {
        val config =
            WKWebViewConfiguration().apply {
                defaultWebpagePreferences.allowsContentJavaScript = false
                websiteDataStore = WKWebsiteDataStore.nonPersistentDataStore()
                preferences.javaScriptCanOpenWindowsAutomatically = false
            }
        val view =
            WKWebView(frame = CGRectZero.readValue(), configuration = config).apply {
                opaque = false
                backgroundColor = UIColor.clearColor
                scrollView.bounces = false
                scrollView.backgroundColor = UIColor.clearColor
                navigationDelegate = this@IosSandboxedWebViewHolder.navigationDelegate
            }
        webView = view
        loadIfChanged(view, document)
        return view
    }

    fun update(
        webView: WKWebView,
        document: String,
        @Suppress("UNUSED_PARAMETER") isDark: Boolean,
    ) {
        this.webView = webView
        loadIfChanged(webView, document)
    }

    fun dispose() {
        webView?.stopLoading()
        webView?.navigationDelegate = null
        webView = null
        lastLoadedDocument = null
        navigationDelegate.reset()
    }

    private fun loadIfChanged(
        view: WKWebView,
        document: String,
    ) {
        if (lastLoadedDocument == document) return
        lastLoadedDocument = document
        navigationDelegate.allowInitialAboutBlankLoad()
        val baseUrl = NSURL.URLWithString(ABOUT_BLANK)
        view.loadHTMLString(document, baseURL = baseUrl)
    }

    companion object {
        private const val ABOUT_BLANK = "about:blank"
    }
}

@OptIn(ExperimentalForeignApi::class)
private class SandboxedNavigationDelegate :
    NSObject(),
    WKNavigationDelegateProtocol {
    private var pendingInitialLoad = false

    fun allowInitialAboutBlankLoad() {
        pendingInitialLoad = true
    }

    fun reset() {
        pendingInitialLoad = false
    }

    @ObjCSignatureOverride
    override fun webView(
        webView: WKWebView,
        decidePolicyForNavigationAction: WKNavigationAction,
        decisionHandler: (WKNavigationActionPolicy) -> Unit,
    ) {
        val url =
            decidePolicyForNavigationAction.request.URL
                ?.absoluteString
                ?.lowercase()
        val isInitialAboutBlank =
            pendingInitialLoad &&
                decidePolicyForNavigationAction.navigationType == WKNavigationTypeOther &&
                url == "about:blank"
        if (isInitialAboutBlank) {
            pendingInitialLoad = false
            decisionHandler(WKNavigationActionPolicy.WKNavigationActionPolicyAllow)
        } else {
            decisionHandler(WKNavigationActionPolicy.WKNavigationActionPolicyCancel)
        }
    }
}
