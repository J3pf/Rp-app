package dev.j3pf.rp.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

internal const val MAX_SANDBOXED_HTML_CHARS = 256 * 1024
internal const val MAX_SANDBOXED_CSS_CHARS = 256 * 1024

private val SCRIPT_BLOCK_RE = Regex("<script\\b[^>]*>[\\s\\S]*?</script\\s*>", RegexOption.IGNORE_CASE)
private val SCRIPT_OPEN_RE = Regex("<script\\b[^>]*>", RegexOption.IGNORE_CASE)
private val META_TAG_RE = Regex("<meta\\b[^>]*>", RegexOption.IGNORE_CASE)
private val STYLE_CLOSE_RE = Regex("</style", RegexOption.IGNORE_CASE)

/**
 * Wraps untrusted `gentle_ui` HTML in a strict-CSP read-only document (no scripts, no external
 * network/file loads, only inline CSS + `data:` images).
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
        boundedHtml
            .replace(SCRIPT_BLOCK_RE, "")
            .replace(SCRIPT_OPEN_RE, "")
            .replace(META_TAG_RE, "")
    val cleanCss =
        boundedCss
            .replace(STYLE_CLOSE_RE, "/* blocked */")
            .replace(SCRIPT_BLOCK_RE, "")
            .replace(SCRIPT_OPEN_RE, "")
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
