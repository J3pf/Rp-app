package dev.j3pf.rp.ui.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.j3pf.rp.ui.theme.RpShapes
import dev.j3pf.rp.ui.theme.rpSurfaces

private val STYLE_OR_SCRIPT_BLOCK_RE = Regex("<(style|script)\\b[^>]*>[\\s\\S]*?</\\1\\s*>", RegexOption.IGNORE_CASE)
private val HTML_TAG_RE = Regex("<[^>]+>")

internal fun extractJvmSandboxedHtmlPreviewText(
    html: String,
    compact: Boolean,
): String {
    val bounded = if (html.length > MAX_SANDBOXED_HTML_CHARS) html.substring(0, MAX_SANDBOXED_HTML_CHARS) else html
    return bounded
        .replace(STYLE_OR_SCRIPT_BLOCK_RE, " ")
        .replace(HTML_TAG_RE, " ")
        .replace(Regex("\\s+"), " ")
        .trim()
        .take(if (compact) 280 else 1200)
}

@Composable
actual fun SandboxedHtmlPreview(
    html: String,
    css: String?,
    compact: Boolean,
    modifier: Modifier,
) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val preview =
        remember(html, compact) {
            extractJvmSandboxedHtmlPreviewText(html, compact)
        }
    Surface(
        shape = RpShapes.small,
        color = surfaces.insetBlock,
        border = BorderStroke(1.dp, surfaces.hairline),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Text(
                text = preview.ifBlank { "Vista HTML sandboxed (${((html.length + 512) / 1024).coerceAtLeast(1)} KB)" },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
