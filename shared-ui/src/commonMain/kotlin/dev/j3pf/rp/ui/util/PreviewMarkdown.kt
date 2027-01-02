package dev.j3pf.rp.ui.util

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight

@Immutable
data class SearchHighlightState(
    val query: String = "",
    val isActiveItem: Boolean = false,
)

val LocalSearchHighlight = compositionLocalOf { SearchHighlightState() }

private val SearchHighlightPassiveBg = Color(0xFFFACC15).copy(alpha = 0.38f)
private val SearchHighlightActiveBg = Color(0xFFF59E0B)
private val SearchHighlightActiveFg = Color(0xFF0B0F17)

/** Overlays case-insensitive search match highlights onto an existing [AnnotatedString]. */
fun highlightSearchQuery(
    annotated: AnnotatedString,
    query: String,
    isActiveItem: Boolean = false,
): AnnotatedString {
    val needle = query.trim()
    if (needle.isEmpty() || annotated.text.isEmpty()) return annotated
    val text = annotated.text
    var idx = text.indexOf(needle, startIndex = 0, ignoreCase = true)
    if (idx < 0) return annotated
    val style =
        if (isActiveItem) {
            SpanStyle(
                background = SearchHighlightActiveBg,
                color = SearchHighlightActiveFg,
                fontWeight = FontWeight.Bold,
            )
        } else {
            SpanStyle(
                background = SearchHighlightPassiveBg,
                fontWeight = FontWeight.SemiBold,
            )
        }
    return buildAnnotatedString {
        append(annotated)
        while (idx >= 0) {
            addStyle(style, idx, idx + needle.length)
            idx = text.indexOf(needle, startIndex = idx + needle.length, ignoreCase = true)
        }
    }
}

fun highlightSearchQuery(
    text: String,
    query: String,
    isActiveItem: Boolean = false,
): AnnotatedString = highlightSearchQuery(AnnotatedString(text), query, isActiveItem)

/**
 * Lightweight inline Markdown formatter for compact card/gallery previews.
 * Renders `**bold**`, `` `code` ``, and `*italic*` without showing raw markdown delimiters.
 */
fun formatInlinePreviewMarkdown(
    raw: String,
    boldColor: Color = Color.Unspecified,
    codeColor: Color = Color.Unspecified,
    codeBgColor: Color = Color.Unspecified,
): AnnotatedString =
    buildAnnotatedString {
        val endsWithEllipsis = raw.endsWith("...") || raw.endsWith("…")
        var i = 0
        val n = raw.length
        var noMoreBold = false
        var noMoreCode = false
        var noMoreItalic = false
        while (i < n) {
            when {
                raw.startsWith("**", i) -> {
                    val end = if (noMoreBold) -1 else raw.indexOf("**", i + 2)
                    if (end > i + 2) {
                        val content = raw.substring(i + 2, end)
                        pushStyle(SpanStyle(fontWeight = FontWeight.Bold, color = boldColor))
                        append(content)
                        pop()
                        i = end + 2
                    } else if (endsWithEllipsis && i + 2 < n && !raw[i + 2].isWhitespace()) {
                        val content = raw.substring(i + 2)
                        pushStyle(SpanStyle(fontWeight = FontWeight.Bold, color = boldColor))
                        append(content)
                        pop()
                        i = n
                    } else {
                        if (end < 0) noMoreBold = true
                        append(raw[i])
                        i++
                    }
                }

                raw[i] == '`' -> {
                    val end = if (noMoreCode) -1 else raw.indexOf('`', i + 1)
                    if (end > i + 1) {
                        val content = raw.substring(i + 1, end)
                        pushStyle(
                            SpanStyle(
                                fontFamily = FontFamily.Monospace,
                                color = codeColor,
                                background = codeBgColor,
                            ),
                        )
                        append(content)
                        pop()
                        i = end + 1
                    } else if (endsWithEllipsis && i + 1 < n && !raw[i + 1].isWhitespace()) {
                        val content = raw.substring(i + 1)
                        pushStyle(
                            SpanStyle(
                                fontFamily = FontFamily.Monospace,
                                color = codeColor,
                                background = codeBgColor,
                            ),
                        )
                        append(content)
                        pop()
                        i = n
                    } else {
                        if (end < 0) noMoreCode = true
                        append(raw[i])
                        i++
                    }
                }

                raw[i] == '*' && (i + 1 < n && raw[i + 1] != ' ' && raw[i + 1] != '*') -> {
                    val end = if (noMoreItalic) -1 else raw.indexOf('*', i + 1)
                    if (end > i + 1 && raw[end - 1] != ' ') {
                        val content = raw.substring(i + 1, end)
                        pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                        append(content)
                        pop()
                        i = end + 1
                    } else {
                        if (end < 0) noMoreItalic = true
                        append(raw[i])
                        i++
                    }
                }

                else -> {
                    append(raw[i])
                    i++
                }
            }
        }
    }
