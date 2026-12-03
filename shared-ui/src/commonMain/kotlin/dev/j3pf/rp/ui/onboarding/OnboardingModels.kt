package dev.j3pf.rp.ui.onboarding

import dev.j3pf.rp.data.secure.Session

enum class OnboardingStep(
    val title: String,
) {
    WELCOME("Bienvenida"),
    SCAN_QR("Escanear QR"),
    PAIR("Emparejar"),
    PERMISSIONS("Permisos"),
    PICK_PROJECT("Elegir proyecto"),
    FIRST_CHAT("Primer chat"),
    ;

    val position: Int get() = ordinal + 1

    fun next(): OnboardingStep? = ordered.getOrNull(ordinal + 1)

    companion object {
        val ordered: List<OnboardingStep> = entries.toList()
    }
}

fun pairingEndpointLabel(endpointKind: String): String =
    when (endpointKind) {
        Session.ENDPOINT_DIRECT -> "directa"
        Session.ENDPOINT_RELAY -> "relay"
        else -> "desconocida"
    }

data class PairUiState(
    val busy: Boolean = false,
    val error: String? = null,
    val done: Boolean = false,
    val step: OnboardingStep = OnboardingStep.PAIR,
)
