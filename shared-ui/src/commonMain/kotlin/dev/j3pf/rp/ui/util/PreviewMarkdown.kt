package dev.j3pf.rp.ui.util

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight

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
        var i = 0
        val n = raw.length
        while (i < n) {
            when {
                raw.startsWith("**", i) -> {
                    val end = raw.indexOf("**", i + 2)
                    if (end > i + 2) {
                        val content = raw.substring(i + 2, end)
                        pushStyle(SpanStyle(fontWeight = FontWeight.Bold, color = boldColor))
                        append(content)
                        pop()
                        i = end + 2
                    } else {
                        append(raw[i])
                        i++
                    }
                }

                raw[i] == '`' -> {
                    val end = raw.indexOf('`', i + 1)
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
                    } else {
                        append(raw[i])
                        i++
                    }
                }

                raw[i] == '*' && (i + 1 < n && raw[i + 1] != ' ' && raw[i + 1] != '*') -> {
                    val end = raw.indexOf('*', i + 1)
                    if (end > i + 1 && raw[end - 1] != ' ') {
                        val content = raw.substring(i + 1, end)
                        pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                        append(content)
                        pop()
                        i = end + 1
                    } else {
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
