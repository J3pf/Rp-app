package dev.j3pf.rp.data.repo

import dev.j3pf.rp.protocol.NotifyPrefs

/** Categorías de notificación (coinciden con los canales por PC). */
object NotifyCategory {
    const val APPROVALS = "approvals"
    const val QUESTIONS = "questions"
    const val TERMINAL = "terminal"
    const val FINISHED = "finished"
    const val ERRORS = "errors"
    val all = listOf(APPROVALS, QUESTIONS, TERMINAL, FINISHED, ERRORS)

    const val WIRE_PERMISSION = "permission"
    const val WIRE_QUESTION = "question"
    const val WIRE_TERMINAL_WAIT = "terminal_wait"
    const val WIRE_SETTLED = "settled"
    const val WIRE_ERROR = "error"

    private val localToWire =
        mapOf(
            APPROVALS to WIRE_PERMISSION,
            QUESTIONS to WIRE_QUESTION,
            TERMINAL to WIRE_TERMINAL_WAIT,
            FINISHED to WIRE_SETTLED,
            ERRORS to WIRE_ERROR,
        )

    /**
     * Maps persisted local category keys (Android channel names) to canonical `Rp-relay` wire keys,
     * passes through already-canonical keys, and strips stray `"criticalAlways"` entries.
     */
    fun toWireCategories(local: Map<String, Boolean>): Map<String, Boolean> {
        if (local.isEmpty()) return emptyMap()
        val out = linkedMapOf<String, Boolean>()
        for ((key, enabled) in local) {
            if (key == "criticalAlways") continue
            val wireKey = localToWire[key] ?: key
            out[wireKey] = enabled
        }
        return out
    }
}

data class AppSettings(
    /** `"all"` o el `context` de la PC seleccionada en el selector superior. */
    val selectedContext: String = ALL,
    val directPush: Boolean = true,
    val requireUnlockToApprove: Boolean = true,
    val criticalAlways: Boolean = true,
    val appLock: Boolean = false,
    val flagSecure: Boolean = false,
    val onboardingDone: Boolean = false,
    val batteryAsked: Boolean = false,
    val notifyPrefs: NotifyPrefs = NotifyPrefs(),
    /** Agentes silenciados (preferencia local por agente). */
    val mutedAgents: Set<String> = emptySet(),
    val appTheme: String = "auto",
    val chatFontScale: Float = 1.0f,
    /** Persisted zoom factor for FileViewerSheet & FileBrowserSheet preview (Markdown + code). */
    val fileViewerFontScale: Float = DEFAULT_FILE_VIEWER_FONT_SCALE,
    val chatMessageSpacing: String = "normal",
    val selectedMeshMachine: String? = null,
    val selectedMeshGroup: String? = null,
    val multitaskGrouping: String = MULTITASK_STATUS,
    val agentsViewMode: String = AGENTS_VIEW_LIST,
    val agentsGroupByProject: Boolean = false,
    val showThinkingByDefault: Boolean = false,
    /** Locally pinned/favorite agents sorted at the top of Home and the 2x2 switcher. */
    val pinnedAgents: Set<String> = emptySet(),
    /** Saved reusable prompt snippets shown in the composer '+' menu. */
    val promptSnippets: List<String> = DEFAULT_PROMPT_SNIPPETS,
) {
    companion object {
        const val ALL = "all"
        const val MULTITASK_STATUS = "status"
        const val MULTITASK_FOLDER = "folder"
        const val AGENTS_VIEW_LIST = "list"
        const val AGENTS_VIEW_GALLERY = "gallery"
        const val DEFAULT_FILE_VIEWER_FONT_SCALE = 0.90f
        const val MIN_FILE_VIEWER_FONT_SCALE = 0.70f
        const val MAX_FILE_VIEWER_FONT_SCALE = 1.30f
        val DEFAULT_PROMPT_SNIPPETS: List<String> =
            listOf(
                "Revisa el diff actual y dime si hay riesgos antes de commitear",
                "Corre los tests del proyecto y corrige cualquier fallo",
                "Haz un commit convencional con los cambios actuales",
                "Resume en 5 puntos qué quedó hecho y qué falta",
            )
    }
}
