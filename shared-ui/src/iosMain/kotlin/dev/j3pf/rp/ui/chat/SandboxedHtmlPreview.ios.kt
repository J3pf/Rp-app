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
import platform.WebKit.WKContentRuleList
import platform.WebKit.WKContentRuleListStore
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
            factory = { holder.createWebView(document = document, isDark = isDark, compact = compact) },
            update = { webView -> holder.update(webView = webView, document = document, isDark = isDark, compact = compact) },
        )
    }
}

@OptIn(ExperimentalForeignApi::class)
private class IosSandboxedWebViewHolder {
    private val navigationDelegate = SandboxedNavigationDelegate()
    private var webView: WKWebView? = null
    private var lastLoadedDocument: String? = null
    private var pendingDocument: String? = null
    private var rulesReady: Boolean = false
    private var disposed: Boolean = false

    fun createWebView(
        document: String,
        isDark: Boolean,
        compact: Boolean,
    ): WKWebView {
        val config =
            WKWebViewConfiguration().apply {
                defaultWebpagePreferences.allowsContentJavaScript = false
                websiteDataStore = WKWebsiteDataStore.nonPersistentDataStore()
                preferences.javaScriptCanOpenWindowsAutomatically = false
            }
        val cachedRules = compiledRuleList
        if (cachedRules != null) {
            config.userContentController.addContentRuleList(cachedRules)
            rulesReady = true
        }
        val view =
            WKWebView(frame = CGRectZero.readValue(), configuration = config).apply {
                opaque = false
                allowsLinkPreview = false
                backgroundColor = UIColor.clearColor
                scrollView.bounces = false
                scrollView.backgroundColor = UIColor.clearColor
                scrollView.pinchGestureRecognizer?.enabled = !compact
                navigationDelegate = this@IosSandboxedWebViewHolder.navigationDelegate
            }
        webView = view
        pendingDocument = document
        if (rulesReady) {
            loadIfChanged(view, document)
        } else {
            compileAndAttachRuleList(view)
        }
        return view
    }

    fun update(
        webView: WKWebView,
        document: String,
        @Suppress("UNUSED_PARAMETER") isDark: Boolean,
        compact: Boolean,
    ) {
        this.webView = webView
        webView.scrollView.pinchGestureRecognizer?.enabled = !compact
        pendingDocument = document
        if (rulesReady) {
            loadIfChanged(webView, document)
        }
    }

    fun dispose() {
        disposed = true
        webView?.stopLoading()
        webView?.navigationDelegate = null
        webView?.configuration?.userContentController?.removeAllContentRuleLists()
        webView = null
        lastLoadedDocument = null
        pendingDocument = null
        navigationDelegate.reset()
    }

    private fun compileAndAttachRuleList(view: WKWebView) {
        val store = WKContentRuleListStore.defaultStore()
        if (store == null) {
            rulesReady = true
            pendingDocument?.let { loadIfChanged(view, it) }
            return
        }
        store.compileContentRuleListForIdentifier(
            identifier = CONTENT_RULE_LIST_ID,
            encodedContentRuleList = BLOCK_NON_LOCAL_RULES_JSON,
        ) { ruleList, _ ->
            if (ruleList != null) {
                compiledRuleList = ruleList
            }
            if (disposed) return@compileContentRuleListForIdentifier
            val activeView = webView ?: return@compileContentRuleListForIdentifier
            if (ruleList != null) {
                activeView.configuration.userContentController.addContentRuleList(ruleList)
            }
            rulesReady = true
            pendingDocument?.let { loadIfChanged(activeView, it) }
        }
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
        private const val CONTENT_RULE_LIST_ID = "dev.j3pf.rp.sandboxed-html-block-external"
        private const val BLOCK_NON_LOCAL_RULES_JSON =
            """[{"trigger":{"url-filter":".*"},"action":{"type":"block"}},{"trigger":{"url-filter":"^(about|data):"},"action":{"type":"ignore-previous-rules"}}]"""

        private var compiledRuleList: WKContentRuleList? = null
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
        val isMainFrame = decidePolicyForNavigationAction.targetFrame?.isMainFrame() == true
        val url =
            decidePolicyForNavigationAction.request.URL
                ?.absoluteString
                ?.lowercase()
        val isInitialAboutBlank =
            pendingInitialLoad &&
                isMainFrame &&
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
