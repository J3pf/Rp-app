package dev.j3pf.rp.ui.chat

private val FENCED_CODE_REGEX = Regex("```[\\s\\S]*?```")
private val UNCLOSED_FENCED_CODE_REGEX = Regex("```[\\s\\S]*$")
private val INLINE_CODE_REGEX = Regex("`([^`]+)`")
private val MARKDOWN_LINK_REGEX = Regex("\\[([^\\]]+)]\\([^)]+\\)")
private val TRUNCATED_LINK_URL_REGEX = Regex("\\[([^\\]]+)]\\([^)]*$")
private val TRUNCATED_LINK_OPEN_REGEX = Regex("\\[([^\\[\\]\\n]+)$")
private val URL_REGEX = Regex("(?:https?|file)://\\S+")
private val HEADING_PREFIX_REGEX = Regex("(?m)^\\s{0,3}#{1,6}\\s+")
private val INLINE_HEADING_REGEX = Regex("\\s+#{1,6}\\s+")
private val BLOCKQUOTE_PREFIX_REGEX = Regex("(?m)^\\s*>+\\s?")
private val LIST_PREFIX_REGEX = Regex("(?m)^\\s*(?:[-*+]\\s+|\\d+\\.\\s+)")
private val HR_REGEX = Regex("(?m)^\\s*(?:---+|\\*\\*\\*+|___+)\\s*$")
private val INLINE_HR_REGEX = Regex("(?:^|\\s)[-*_]{3,}(?=\\s|$)")
private val FORMATTING_CHARS_REGEX = Regex("[*_~]+")
private val HTML_TAG_REGEX = Regex("<[^>]+>")
private val MULTI_SPACE_REGEX = Regex("\\s+")
private val DUPLICATE_CODE_MARKER_REGEX = Regex("(?:bloque de código\\.\\s*){2,}")
private val SENTENCE_END_CHARS = setOf('.', '?', '!', ':', ';', ',', '…', '—', '–')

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
    text = UNCLOSED_FENCED_CODE_REGEX.replace(text, " bloque de código. ")
    text = MARKDOWN_LINK_REGEX.replace(text, "$1")
    text = TRUNCATED_LINK_URL_REGEX.replace(text, "$1")
    text = TRUNCATED_LINK_OPEN_REGEX.replace(text, "$1")
    text = URL_REGEX.replace(text, " enlace ")
    text = INLINE_CODE_REGEX.replace(text, "$1")
    text = HR_REGEX.replace(text, " ")
    text = INLINE_HR_REGEX.replace(text, " ")
    text = HEADING_PREFIX_REGEX.replace(text, "")
    text = INLINE_HEADING_REGEX.replace(text, " ")
    text = BLOCKQUOTE_PREFIX_REGEX.replace(text, "")
    text = LIST_PREFIX_REGEX.replace(text, "")
    text = HTML_TAG_REGEX.replace(text, " ")
    text = FORMATTING_CHARS_REGEX.replace(text, "")
    val lines =
        text
            .split('\n')
            .map { MULTI_SPACE_REGEX.replace(it, " ").trim() }
            .filter { it.isNotEmpty() }
    text =
        buildString {
            lines.forEachIndexed { idx, line ->
                if (idx > 0) append(' ')
                append(line)
                if (idx < lines.lastIndex && line.last() !in SENTENCE_END_CHARS) {
                    append('.')
                }
            }
        }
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

val HANDS_FREE_SPEECH_RATES: List<Float> = listOf(1.0f, 1.25f, 1.5f)

fun nextHandsFreeSpeechRate(current: Float): Float {
    val idx = HANDS_FREE_SPEECH_RATES.indexOfFirst { kotlin.math.abs(it - current) < 0.01f }
    return if (idx < 0) {
        HANDS_FREE_SPEECH_RATES.first()
    } else {
        HANDS_FREE_SPEECH_RATES[(idx + 1) % HANDS_FREE_SPEECH_RATES.size]
    }
}

fun formatHandsFreeSpeechRate(rate: Float): String =
    when {
        kotlin.math.abs(rate - 1.25f) < 0.01f -> "1.25×"
        kotlin.math.abs(rate - 1.5f) < 0.01f -> "1.5×"
        else -> "1.0×"
    }

/**
 * Safety gate for Hands-Free voice auto-send.
 * Requires explicit opt-in and active Hands-Free mode, and never auto-sends
 * in read-only mode, when biometric unlock is required, on blank transcripts,
 * or for slash commands (`/...`).
 */
fun shouldAutoSendVoiceTranscript(
    transcript: String,
    handsFreeEnabled: Boolean,
    autoSendEnabled: Boolean,
    readOnly: Boolean,
    requiresAuth: Boolean,
): Boolean {
    if (!handsFreeEnabled || !autoSendEnabled || readOnly || requiresAuth) return false
    val trimmed = transcript.trim()
    if (trimmed.isEmpty()) return false
    if (trimmed.startsWith("/")) return false
    return true
}

private val VOICE_DRAFT_SPACE_REGEX = Regex("[ \\t]{2,}")

/**
 * Normalizes a multi-burst voice draft into a clean, single-spaced prompt before sending.
 */
fun cleanVoiceDraftText(raw: String): String =
    raw
        .lines()
        .map { line -> line.trim().replace(VOICE_DRAFT_SPACE_REGEX, " ") }
        .filter { it.isNotEmpty() }
        .joinToString("\n")

/**
 * Appends a spoken STT burst into an accumulated Thought-to-Prompt voice buffer without
 * duplicating whitespace or dropping punctuation between bursts.
 */
fun appendVoiceDraftFragment(
    existing: String,
    spoken: String,
): String {
    val cleanSpoken = cleanVoiceDraftText(spoken)
    if (cleanSpoken.isEmpty()) return cleanVoiceDraftText(existing)
    val cleanExisting = cleanVoiceDraftText(existing)
    if (cleanExisting.isEmpty()) return cleanSpoken
    val separator =
        if (cleanExisting.endsWith(".") || cleanExisting.endsWith("!") || cleanExisting.endsWith("?")) {
            "\n"
        } else {
            ".\n"
        }
    return "$cleanExisting$separator$cleanSpoken"
}
