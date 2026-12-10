package dev.j3pf.rp.ui.chat

import androidx.compose.runtime.Immutable
import dev.j3pf.rp.protocol.AgentSummary
import dev.j3pf.rp.protocol.DevPort

/** Método de entrega elegido en el compositor (PLAN-APP §3). */
enum class DeliveryChoice(
    val label: String,
) {
    AUTO("Automático"),
    TYPED("Como tecleado 🔒"),
    EXTENSION("Mensaje de extensión"),
    COMMAND("Comando /…"),
}

enum class AttachmentUploadState {
    PREPARING,
    READY,
    UPLOADING,
    DONE,
    ERROR,
}

@Immutable
data class TerminalQuickAction(
    val label: String,
    val command: String,
    val isDestructive: Boolean = false,
)

val TERMINAL_QUICK_ACTIONS: List<TerminalQuickAction> =
    listOf(
        TerminalQuickAction(label = "📺 Leer", command = "/term"),
        TerminalQuickAction(label = "⏎ Enter", command = "/term enter"),
        TerminalQuickAction(label = "⎋ Esc", command = "/term esc"),
        TerminalQuickAction(label = "^C Ctrl+C", command = "/term ctrl+c", isDestructive = true),
        TerminalQuickAction(label = "⇥ Tab", command = "/term tab"),
        TerminalQuickAction(label = "y ⏎", command = "/term y"),
        TerminalQuickAction(label = "n ⏎", command = "/term n"),
    )

fun supportsQuickTerminalBar(agent: AgentSummary?): Boolean {
    if (agent == null || !agent.online || agent.redacted) return false
    val isBridged = agent.agentId.contains(":herdr:") || agent.agentId.contains(":rex:")
    val launcher = agent.launcher?.trim().orEmpty()
    val isNativePiLauncher =
        launcher.isEmpty() ||
            launcher == "pi" ||
            launcher == "gentle-shell" ||
            launcher == "gentle-shell-desktop" ||
            launcher == "gentle-shell-server"
    return isBridged || !isNativePiLauncher
}

fun formatDevPortChipLabel(devPort: DevPort): String {
    val cleanLabel = devPort.label?.trim().orEmpty()
    return if (cleanLabel.isNotEmpty()) ":${devPort.port} · $cleanLabel" else ":${devPort.port}"
}

fun devPortLocalUrl(port: Int): String = "http://localhost:$port"
