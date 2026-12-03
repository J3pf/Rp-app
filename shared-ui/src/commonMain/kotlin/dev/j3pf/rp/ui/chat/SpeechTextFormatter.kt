package dev.j3pf.rp.ui.chat

private val FENCED_CODE_REGEX = Regex("```[\\s\\S]*?```")
private val INLINE_CODE_REGEX = Regex("`([^`]+)`")
private val MARKDOWN_LINK_REGEX = Regex("\\[([^\\]]+)]\\([^)]+\\)")
private val URL_REGEX = Regex("https?://\\S+")
private val HEADING_PREFIX_REGEX = Regex("(?m)^\\s{0,3}#{1,6}\\s+")
private val BLOCKQUOTE_PREFIX_REGEX = Regex("(?m)^\\s*>+\\s?")
private val LIST_PREFIX_REGEX = Regex("(?m)^\\s*(?:[-*+]\\s+|\\d+\\.\\s+)")
private val HR_REGEX = Regex("(?m)^\\s*(?:---+|\\*\\*\\*+|___+)\\s*$")
private val FORMATTING_CHARS_REGEX = Regex("[*_~]+")
private val HTML_TAG_REGEX = Regex("<[^>]+>")
private val MULTI_SPACE_REGEX = Regex("\\s+")
private val DUPLICATE_CODE_MARKER_REGEX = Regex("(?:bloque de código\\.\\s*){2,}")

/**
 * Strips fenced code blocks, Markdown formatting, and raw URLs into a concise
 * spoken summary suitable for TTS playback.
 */
fun sanitizeForSpeech(
    markdown: String,
    maxChars: Int = 400,
): String {
    if (markdown.isBlank()) return ""
    val limit = maxChars.coerceAtLeast(32)
    var text = markdown.replace("\r\n", "\n")
    text = FENCED_CODE_REGEX.replace(text, " bloque de código. ")
    text = MARKDOWN_LINK_REGEX.replace(text, "$1")
    text = URL_REGEX.replace(text, " enlace ")
    text = INLINE_CODE_REGEX.replace(text, "$1")
    text = HR_REGEX.replace(text, " ")
    text = HEADING_PREFIX_REGEX.replace(text, "")
    text = BLOCKQUOTE_PREFIX_REGEX.replace(text, "")
    text = LIST_PREFIX_REGEX.replace(text, "")
    text = HTML_TAG_REGEX.replace(text, " ")
    text = FORMATTING_CHARS_REGEX.replace(text, "")
    text = MULTI_SPACE_REGEX.replace(text, " ").trim()
    text = DUPLICATE_CODE_MARKER_REGEX.replace(text, "bloque de código. ").trim()
    if (text.length <= limit) return text

    val window = text.substring(0, limit)
    val sentenceCut =
        listOf(window.lastIndexOf(". "), window.lastIndexOf("? "), window.lastIndexOf("! "))
            .maxOrNull()
            ?.takeIf { it >= limit / 2 }
    if (sentenceCut != null) {
        return window.substring(0, sentenceCut + 1).trim()
    }
    val wordCut = window.lastIndexOf(' ').takeIf { it >= limit / 2 } ?: limit
    return window.substring(0, wordCut).trimEnd('.', ',', ';', ':', ' ') + "…"
}

/** Builds a concise spoken announcement for a newly opened agent prompt/question. */
fun buildPromptSpeech(
    title: String,
    body: String? = null,
    options: List<String> = emptyList(),
    maxChars: Int = 360,
): String {
    val parts = mutableListOf<String>()
    val cleanTitle = sanitizeForSpeech(title, maxChars = 140)
    if (cleanTitle.isNotEmpty()) {
        parts += "Pregunta del agente: $cleanTitle."
    }
    val cleanBody = body?.let { sanitizeForSpeech(it, maxChars = 180) }.orEmpty()
    if (cleanBody.isNotEmpty() && !cleanBody.equals(cleanTitle, ignoreCase = true)) {
        parts += cleanBody
    }
    val cleanOptions = options.map { it.trim() }.filter { it.isNotEmpty() }.take(4)
    if (cleanOptions.isNotEmpty()) {
        parts += "Opciones: ${cleanOptions.joinToString(", ")}."
    }
    return sanitizeForSpeech(parts.joinToString(" "), maxChars = maxChars)
}
