package dev.j3pf.rp.ui.nav

import dev.j3pf.rp.data.secure.Session
import kotlinx.serialization.Serializable

@Serializable
data object OnboardingRoute

@Serializable
data class PairRoute(
    val url: String? = null,
    val code: String? = null,
    /** `relay` o `direct` (PROTOCOLO-V2 §9); por defecto, relay. */
    val endpointKind: String = Session.ENDPOINT_RELAY,
    /** Huella de la clave del endpoint fijada por el QR; obligatoria cuando el endpoint es directo. */
    val fingerprint: String? = null,
)

@Serializable
data object ScanRoute

@Serializable
data object PermissionsRoute

@Serializable
data object AgentsRoute

@Serializable
data object ArchivedAgentsRoute

@Serializable
data object MeshRoute

@Serializable
data object PendingRoute

@Serializable
data object SettingsRoute

@Serializable
data object DetailEmptyRoute

@Serializable
data class ChatRoute(
    val agentId: String,
    val readOnly: Boolean = false,
)

@Serializable
data object NewAgentRoute

@Serializable
data object DevicesRoute

@Serializable
data object MachinesRoute

@Serializable
data object AddMachineRoute

@Serializable
data object NotificationSettingsRoute

@Serializable
data object SecuritySettingsRoute

@Serializable
data object BatteryRoute

@Serializable
data object AboutRoute
