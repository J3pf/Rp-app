package dev.j3pf.rp.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

internal const val MAX_SANDBOXED_HTML_CHARS = 256 * 1024
internal const val MAX_SANDBOXED_CSS_CHARS = 256 * 1024
private const val MAX_SANITIZE_PASSES = 64

/**
 * WebKit Content Blocker rules for iOS `WKWebView`: blocks every load (`.*`) and whitelists
 * `about:` and `data:` via separate `ignore-previous-rules` entries (WebKit's content blocker
 * regex engine does not support `|` alternation).
 */
internal const val IOS_SANDBOXED_HTML_CONTENT_RULES_JSON =
    """[{"trigger":{"url-filter":".*"},"action":{"type":"block"}},""" +
        """{"trigger":{"url-filter":"^about:"},"action":{"type":"ignore-previous-rules"}},""" +
        """{"trigger":{"url-filter":"^data:"},"action":{"type":"ignore-previous-rules"}}]"""

private val STYLE_BLOCK_FALLBACK_RE = Regex("<style\\b[^>]*>[\\s\\S]*?</style\\s*>", RegexOption.IGNORE_CASE)
private val ANY_TAG_FALLBACK_RE = Regex("<[^>]+>")

/** Safe plain-text fallback when a platform WebView or its content-blocking rules are unavailable. */
internal fun extractSandboxedHtmlPlainText(html: String): String {
    val bounded = if (html.length > MAX_SANDBOXED_HTML_CHARS) html.substring(0, MAX_SANDBOXED_HTML_CHARS) else html
    return bounded
        .replace(DANGEROUS_BLOCK_RE, " ")
        .replace(STYLE_BLOCK_FALLBACK_RE, " ")
        .replace(ANY_TAG_FALLBACK_RE, " ")
        .replace(Regex("\\s+"), " ")
        .trim()
        .ifEmpty { "HTML preview unavailable" }
}

private val DANGEROUS_BLOCK_RE =
    Regex("<(script|iframe|object)\\b[^>]*>[\\s\\S]*?</\\1\\s*>", RegexOption.IGNORE_CASE)
private val DANGEROUS_TAG_RE =
    Regex("</?(script|meta|link|base|iframe|object|embed)\\b[^>]*(?:>|$)", RegexOption.IGNORE_CASE)
private val STYLE_CLOSE_RE = Regex("</\\s*style", RegexOption.IGNORE_CASE)
private val SCRIPT_OPEN_RE = Regex("<\\s*/?\\s*script\\b", RegexOption.IGNORE_CASE)

private fun sanitizeToFixedPoint(
    input: String,
    failClosed: (String) -> String,
    transform: (String) -> String,
): String {
    var current = input
    repeat(MAX_SANITIZE_PASSES) {
        val next = transform(current)
        if (next == current) return current
        current = next
    }
    // Fail closed if adversarial deep nesting did not converge within pass budget.
    return failClosed(current)
}

/**
 * Wraps untrusted `gentle_ui` HTML in a strict-CSP read-only document (no scripts, no external
 * network/file loads, only inline CSS + `data:` images). Iteratively strips dangerous tags to a
 * fixed point (failing closed on non-convergence) and matches unclosed EOF tags so nested
 * reassembly payloads (e.g. `<scr<script>ipt>`) cannot survive.
 */
fun buildSandboxedHtmlDocument(
    html: String,
    css: String?,
    darkSurfaceHex: String = "#11161D",
    textHex: String = "#E6EDF3",
): String {
    val boundedHtml = if (html.length > MAX_SANDBOXED_HTML_CHARS) html.substring(0, MAX_SANDBOXED_HTML_CHARS) else html
    val rawCss = css.orEmpty()
    val boundedCss = if (rawCss.length > MAX_SANDBOXED_CSS_CHARS) rawCss.substring(0, MAX_SANDBOXED_CSS_CHARS) else rawCss
    val cleanHtml =
        sanitizeToFixedPoint(
            input = boundedHtml,
            failClosed = { it.replace("<", "&lt;").replace(">", "&gt;") },
        ) { s ->
            s
                .replace(DANGEROUS_BLOCK_RE, "")
                .replace(DANGEROUS_TAG_RE, "")
        }
    val cleanCss =
        sanitizeToFixedPoint(
            input = boundedCss,
            failClosed = { "" },
        ) { s ->
            s
                .replace(STYLE_CLOSE_RE, "/* blocked */")
                .replace(DANGEROUS_BLOCK_RE, "")
                .replace(SCRIPT_OPEN_RE, "/* blocked */")
        }
    return buildString {
        append("<!doctype html><html><head><meta charset=\"utf-8\">")
        append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
        append(
            "<meta http-equiv=\"Content-Security-Policy\" " +
                "content=\"default-src 'none'; base-uri 'none'; form-action 'none'; " +
                "object-src 'none'; frame-src 'none'; style-src 'unsafe-inline'; img-src data:; font-src data:;\">",
        )
        append("<style>")
        append("html,body{margin:0;padding:10px;background:$darkSurfaceHex;color:$textHex;")
        append("font-family:system-ui,-apple-system,sans-serif;font-size:13px;line-height:1.45;word-wrap:break-word;}")
        append("img,svg,table{max-width:100%;}pre,code{white-space:pre-wrap;}")
        if (cleanCss.isNotBlank()) {
            append('\n')
            append(cleanCss)
        }
        append("</style></head><body>")
        append(cleanHtml)
        append("</body></html>")
    }
}

@Composable
expect fun SandboxedHtmlPreview(
    html: String,
    css: String?,
    compact: Boolean,
    modifier: Modifier = Modifier,
)
