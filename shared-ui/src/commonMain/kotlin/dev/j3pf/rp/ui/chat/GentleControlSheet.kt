package dev.j3pf.rp.ui.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.j3pf.rp.protocol.AgentControlRequest
import dev.j3pf.rp.protocol.AgentControlResult
import dev.j3pf.rp.protocol.AgentSummary
import dev.j3pf.rp.protocol.GentleBackgroundSubagentsState
import dev.j3pf.rp.protocol.GentleChangeDiff
import dev.j3pf.rp.protocol.GentleChangesState
import dev.j3pf.rp.protocol.GentleJobOutput
import dev.j3pf.rp.protocol.GentleJobsState
import dev.j3pf.rp.protocol.GentlePermissionsState
import dev.j3pf.rp.protocol.GentleProfileEditorState
import dev.j3pf.rp.protocol.GentleProfilesState
import dev.j3pf.rp.protocol.GentleReviewState
import dev.j3pf.rp.protocol.GentleSessionItem
import dev.j3pf.rp.protocol.GentleSessionsState
import dev.j3pf.rp.protocol.GentleSubagentItem
import dev.j3pf.rp.protocol.GentleSubagentThread
import dev.j3pf.rp.protocol.GentleSubagentsState
import dev.j3pf.rp.protocol.GentleUpdateStatus
import dev.j3pf.rp.protocol.formatCompactTokens
import dev.j3pf.rp.ui.components.RpModalBottomSheet
import dev.j3pf.rp.ui.theme.LocalRpMonoFontFamily
import dev.j3pf.rp.ui.theme.RpShapes
import dev.j3pf.rp.ui.theme.rpSemantic
import dev.j3pf.rp.ui.theme.rpSurfaces
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlin.math.roundToLong

private data class PermissionModeSpec(
    val id: String,
    val label: String,
    val description: String,
    val elevated: Boolean,
    val highDanger: Boolean,
)

private data class PendingProfileConfirm(
    val profile: String,
    val mode: String,
    val title: String,
    val message: String,
    val token: String,
)

private val PERMISSION_MODES =
    listOf(
        PermissionModeSpec(
            id = "normal",
            label = "Normal",
            description = "Pide confirmación antes de ejecutar acciones sensibles.",
            elevated = false,
            highDanger = false,
        ),
        PermissionModeSpec(
            id = "auto",
            label = "Auto",
            description = "Evalúa permisos automáticamente con verificaciones adicionales.",
            elevated = true,
            highDanger = false,
        ),
        PermissionModeSpec(
            id = "yolo",
            label = "YOLO",
            description = "Trabajo acotado sin preguntas frecuentes; acciones destructivas consultan.",
            elevated = true,
            highDanger = true,
        ),
        PermissionModeSpec(
            id = "super-yolo",
            label = "Super YOLO",
            description = "Sin confirmaciones de permisos; rutas privadas siguen protegidas.",
            elevated = true,
            highDanger = true,
        ),
    )

private val ACTIVE_SUBAGENT_STATUSES = setOf("running", "queued", "waiting")

fun supportsGentleControl(agent: AgentSummary?): Boolean {
    if (agent == null || !agent.online || agent.redacted) return false
    val launcher = agent.launcher?.lowercase()
    return launcher == "gentle-shell" ||
        launcher == "gentle-shell-desktop" ||
        launcher == "gentle-shell-server" ||
        !agent.gentleMode.isNullOrBlank()
}

internal fun formatGentleCostUsd(cost: Double): String {
    if (!cost.isFinite() || cost <= 0.0) return "$0.00"
    val clamped = cost.coerceAtMost(1_000_000.0)
    val milliCents = (clamped * 1000.0).roundToLong()
    val whole = milliCents / 1000L
    val frac = (milliCents % 1000L).toString().padStart(3, '0')
    return "$$whole.$frac"
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun GentleControlSheet(
    onLoadState: suspend () -> Result<AgentControlResult>,
    onSetPermissionMode: suspend (String) -> Result<AgentControlResult>,
    onSetReviewMode: suspend (enabled: Boolean, scope: String) -> Result<AgentControlResult>,
    onCancelSubagent: suspend (String) -> Result<AgentControlResult>,
    onApplyProfile: (suspend (profile: String, mode: String, confirmation: String?) -> Result<AgentControlResult>)? = null,
    onClearProfile: (suspend () -> Result<AgentControlResult>)? = null,
    onSwitchSession: (suspend (String) -> Result<AgentControlResult>)? = null,
    onControlAction: (suspend (AgentControlRequest) -> Result<AgentControlResult>)? = null,
    parkedProfileDrafts: Map<String, ParkedProfileDraft> = emptyMap(),
    onParkProfileDraft: (
        (
            profileName: String,
            base: ParsedProfileConfig,
            baseJson: JsonObject,
            draft: ParsedProfileConfig,
        ) -> Unit
    )? = null,
    onMarkProfileDraftStale: ((profileName: String, message: String?) -> Unit)? = null,
    onRebaseProfileDraft: ((profileName: String, freshBase: ParsedProfileConfig, freshBaseJson: JsonObject) -> Unit)? = null,
    onDiscardProfileDraft: ((profileName: String) -> Unit)? = null,
    onProfileChanged: ((String?) -> Unit)? = null,
    initialFocusProfiles: Boolean = false,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()

    var loading by remember { mutableStateOf(true) }
    var busyAction by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var infoMessage by remember { mutableStateOf<String?>(null) }

    var permissions by remember { mutableStateOf<GentlePermissionsState?>(null) }
    var review by remember { mutableStateOf<GentleReviewState?>(null) }
    var subagents by remember { mutableStateOf<GentleSubagentsState?>(null) }
    var profiles by remember { mutableStateOf<GentleProfilesState?>(null) }
    var profileEditor by remember { mutableStateOf<GentleProfileEditorState?>(null) }
    var editingProfileName by remember { mutableStateOf<String?>(null) }
    var localParkedDrafts by remember { mutableStateOf(parkedProfileDrafts) }
    var sessions by remember { mutableStateOf<GentleSessionsState?>(null) }
    var jobs by remember { mutableStateOf<GentleJobsState?>(null) }
    var selectedJobOutput by remember { mutableStateOf<GentleJobOutput?>(null) }
    var changes by remember { mutableStateOf<GentleChangesState?>(null) }
    var selectedChangeDiff by remember { mutableStateOf<GentleChangeDiff?>(null) }
    var expandedThread by remember { mutableStateOf<GentleSubagentThread?>(null) }
    var backgroundSubagents by remember { mutableStateOf<GentleBackgroundSubagentsState?>(null) }
    var pendingBgConfirm by remember { mutableStateOf<Pair<String, String>?>(null) }
    var updateStatus by remember { mutableStateOf<GentleUpdateStatus?>(null) }
    var reviewScope by remember { mutableStateOf("clone") }
    var profileMode by remember { mutableStateOf("session") }
    var pendingProfileConfirm by remember { mutableStateOf<PendingProfileConfirm?>(null) }

    val effectiveParkedDrafts = if (onParkProfileDraft != null) parkedProfileDrafts else localParkedDrafts

    fun parkDraft(
        profileName: String,
        base: ParsedProfileConfig,
        baseJson: JsonObject,
        draft: ParsedProfileConfig,
    ) {
        if (onParkProfileDraft != null) {
            onParkProfileDraft(profileName, base, baseJson, draft)
        } else {
            localParkedDrafts = ProfileDraftParking.park(localParkedDrafts, profileName, base, baseJson, draft)
        }
    }

    fun markDraftStale(
        profileName: String,
        message: String?,
    ) {
        if (onMarkProfileDraftStale != null) {
            onMarkProfileDraftStale(profileName, message)
        } else {
            localParkedDrafts = ProfileDraftParking.markStale(localParkedDrafts, profileName, message)
        }
    }

    fun rebaseDraft(
        profileName: String,
        freshBase: ParsedProfileConfig,
        freshBaseJson: JsonObject,
    ) {
        if (onRebaseProfileDraft != null) {
            onRebaseProfileDraft(profileName, freshBase, freshBaseJson)
        } else {
            localParkedDrafts = ProfileDraftParking.rebaseOnReload(localParkedDrafts, profileName, freshBase, freshBaseJson)
        }
    }

    fun discardDraft(profileName: String) {
        if (onDiscardProfileDraft != null) {
            onDiscardProfileDraft(profileName)
        } else {
            localParkedDrafts = ProfileDraftParking.discard(localParkedDrafts, profileName)
        }
    }

    fun applyResult(res: AgentControlResult) {
        res.permissions?.let { permissions = it }
        res.review?.let { review = it }
        res.subagents?.let { subagents = it }
        res.profiles?.let {
            profiles = it
            onProfileChanged?.invoke(it.active)
        }
        res.profileEditor?.let { ed ->
            profileEditor = ed
            onProfileChanged?.invoke(ed.binding?.session ?: ed.active)
        }
        res.sessions?.let { sessions = it }
        res.jobs?.let { jobs = it }
        res.jobOutput?.let { selectedJobOutput = it }
        res.changes?.let { changes = it }
        res.changeDiff?.let { selectedChangeDiff = it }
        res.subagentThread?.let { expandedThread = it }
        res.backgroundSubagents?.let { backgroundSubagents = it }
        res.updateStatus?.let { updateStatus = it }
        if (!res.ok) {
            errorMessage = res.error?.takeIf { it.isNotBlank() } ?: "No se pudo completar la acción"
        } else {
            errorMessage = null
        }
    }

    fun loadProfileEditorState(rebaseProfile: String? = null) {
        val actionRunner = onControlAction ?: return
        scope.launch {
            actionRunner(AgentControlRequest(agentId = "", action = "get_profile_editor")).onSuccess { res ->
                val ed = res.profileEditor
                if (ed != null) {
                    profileEditor = ed
                    onProfileChanged?.invoke(ed.binding?.session ?: ed.active)
                    if (rebaseProfile != null) {
                        val freshJson = (ed.profiles[rebaseProfile] as? JsonObject) ?: JsonObject(emptyMap())
                        val freshBase = parseProfileConfig(freshJson, ed.workflow)
                        rebaseDraft(rebaseProfile, freshBase, freshJson)
                        infoMessage = "Perfil recargado y tus cambios fueron conservados."
                    }
                }
            }
        }
    }

    fun loadDesktopRpcExtras() {
        val actionRunner = onControlAction ?: return
        scope.launch {
            actionRunner(AgentControlRequest(agentId = "", action = "list_jobs")).onSuccess { res ->
                res.jobs?.let { jobs = it }
            }
        }
        scope.launch {
            actionRunner(AgentControlRequest(agentId = "", action = "get_changes")).onSuccess { res ->
                res.changes?.let { changes = it }
            }
        }
        scope.launch {
            actionRunner(AgentControlRequest(agentId = "", action = "get_background_subagents")).onSuccess { res ->
                res.backgroundSubagents?.let { backgroundSubagents = it }
            }
        }
        scope.launch {
            actionRunner(AgentControlRequest(agentId = "", action = "get_update_status")).onSuccess { res ->
                res.updateStatus?.let { updateStatus = it }
            }
        }
    }

    fun refreshState() {
        scope.launch {
            loading = true
            errorMessage = null
            onLoadState()
                .onSuccess { res ->
                    applyResult(res)
                    loadProfileEditorState()
                    if (res.desktopRpcAvailable == true) {
                        loadDesktopRpcExtras()
                    }
                }.onFailure { errorMessage = it.message ?: "No se pudo cargar el estado de Gentle" }
            loading = false
        }
    }

    fun executeSaveProfile(
        profileName: String,
        draftConfig: ParsedProfileConfig,
        baseJson: JsonObject,
    ) {
        val actionRunner = onControlAction ?: return
        if (busyAction != null) return
        scope.launch {
            busyAction = "profile_save:$profileName"
            infoMessage = null
            errorMessage = null
            val revision = profileEditor?.revision?.takeIf { it.isNotBlank() }
            val profileBase =
                when {
                    revision != null ->
                        buildJsonObject {
                            for ((k, v) in baseJson) {
                                put(k, v)
                            }
                            put("revision", JsonPrimitive(revision))
                        }
                    baseJson.isNotEmpty() -> baseJson
                    else -> null
                }
            actionRunner(
                AgentControlRequest(
                    agentId = "",
                    action = "save_profile",
                    profile = profileName,
                    profileDraft = draftConfig.toGentleProfileDraft(),
                    profileBase = profileBase,
                ),
            ).onSuccess { res ->
                val saveRes = res.profileSave
                when (saveRes?.status) {
                    "saved" -> {
                        discardDraft(profileName)
                        errorMessage = null
                        infoMessage = "Perfil '$profileName' guardado."
                        loadProfileEditorState()
                    }
                    "stale" -> {
                        val staleNote = saveRes.notes.firstOrNull()?.text ?: res.error
                        markDraftStale(profileName, staleNote)
                        errorMessage = null
                    }
                    else -> {
                        val note = saveRes?.notes?.firstOrNull()?.text ?: res.error
                        errorMessage = note?.takeIf { it.isNotBlank() } ?: "No se pudo guardar el perfil"
                    }
                }
            }.onFailure { err ->
                errorMessage = err.message ?: "No se pudo guardar el perfil"
            }
            busyAction = null
        }
    }

    fun executeApplyProfile(
        profileName: String,
        targetMode: String,
        confirmation: String? = null,
    ) {
        val handler = onApplyProfile ?: return
        if (busyAction != null) return
        scope.launch {
            busyAction = "profile:$profileName"
            infoMessage = null
            errorMessage = null
            handler(profileName, targetMode, confirmation)
                .onSuccess { res ->
                    applyResult(res)
                    val pRes = res.profileResult
                    if (pRes?.status == "confirmation_required") {
                        val token = pRes.confirmation?.trim()
                        if (token.isNullOrEmpty()) {
                            errorMessage = "Falta el token de confirmación del perfil"
                        } else {
                            pendingProfileConfirm =
                                PendingProfileConfirm(
                                    profile = profileName,
                                    mode = targetMode,
                                    title = pRes.title?.takeIf { it.isNotBlank() } ?: "Confirmar perfil",
                                    message = pRes.message?.takeIf { it.isNotBlank() } ?: "¿Aplicar el perfil $profileName?",
                                    token = token,
                                )
                        }
                    } else if (res.ok) {
                        onProfileChanged?.invoke(profileName)
                        loadProfileEditorState()
                        infoMessage =
                            if (targetMode == "default") {
                                "Perfil '$profileName' establecido por defecto."
                            } else {
                                "Perfil '$profileName' aplicado en esta sesión."
                            }
                    }
                }.onFailure { err ->
                    errorMessage = err.message ?: "No se pudo aplicar el perfil"
                }
            busyAction = null
        }
    }

    LaunchedEffect(Unit) {
        refreshState()
    }

    val hasActiveSubagents =
        subagents?.items.orEmpty().any { it.status.lowercase() in ACTIVE_SUBAGENT_STATUSES }
    LaunchedEffect(hasActiveSubagents, busyAction) {
        if (!hasActiveSubagents || busyAction != null) return@LaunchedEffect
        while (true) {
            delay(3_500L)
            if (busyAction != null) continue
            onLoadState().onSuccess { res ->
                res.permissions?.let { permissions = it }
                res.review?.let { review = it }
                res.subagents?.let { subagents = it }
                res.profiles?.let { profiles = it }
                res.sessions?.let { sessions = it }
            }
        }
    }

    val confirmDialog = pendingProfileConfirm
    if (confirmDialog != null) {
        AlertDialog(
            onDismissRequest = { pendingProfileConfirm = null },
            title = { Text(confirmDialog.title) },
            text = { Text(confirmDialog.message) },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingProfileConfirm = null
                        executeApplyProfile(confirmDialog.profile, confirmDialog.mode, confirmDialog.token)
                    },
                ) {
                    Text("Confirmar")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingProfileConfirm = null }) {
                    Text("Cancelar")
                }
            },
        )
    }

    RpModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RpShapes.sheet,
    ) {
        val surfaces = MaterialTheme.colorScheme.rpSurfaces
        val semantic = MaterialTheme.colorScheme.rpSemantic

        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 680.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Control Gentle",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "Permisos, revisión RDD, perfiles, sesiones y subagentes",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { if (busyAction == null) refreshState() }) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Actualizar")
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Filled.Close, contentDescription = "Cerrar")
                    }
                }
            }

            HorizontalDivider(color = surfaces.hairline)

            val currentError = errorMessage
            if (!currentError.isNullOrBlank()) {
                Surface(
                    shape = RpShapes.small,
                    color = semantic.danger.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, semantic.danger.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = currentError,
                        style = MaterialTheme.typography.bodySmall,
                        color = semantic.danger,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }

            val currentInfo = infoMessage
            if (!currentInfo.isNullOrBlank()) {
                Surface(
                    shape = RpShapes.small,
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.40f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = currentInfo,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }

            if (loading && permissions == null && review == null && subagents == null) {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp)
                }
            } else {
                val currentProfiles = profiles
                val currentEditor = profileEditor
                val hasProfilesSection =
                    (currentProfiles != null && (currentProfiles.available || currentProfiles.items.isNotEmpty())) ||
                        (currentEditor != null && (currentEditor.canEdit || currentEditor.profiles.isNotEmpty()))

                val renderProfilesBlock: @Composable () -> Unit = {
                    val effectiveProfiles =
                        currentProfiles ?: GentleProfilesState(
                            available = onApplyProfile != null,
                            active = currentEditor?.binding?.session ?: currentEditor?.active,
                            items = currentEditor?.profiles?.keys?.toList() ?: emptyList(),
                        )
                    ProfilesSection(
                        state = effectiveProfiles,
                        editorState = currentEditor,
                        editingProfileName = editingProfileName,
                        parkedDrafts = effectiveParkedDrafts,
                        selectedMode = profileMode,
                        busy = busyAction != null,
                        canApply = onApplyProfile != null && (effectiveProfiles.available || currentEditor != null),
                        canClear = onClearProfile != null && effectiveProfiles.available,
                        onModeChange = { profileMode = it },
                        onSelectProfile = { profileName ->
                            executeApplyProfile(profileName, profileMode, confirmation = null)
                        },
                        onStartEditProfile = { profileName ->
                            editingProfileName = profileName
                            errorMessage = null
                            infoMessage = null
                        },
                        onCloseEditor = { editingProfileName = null },
                        onParkDraft = { name, base, baseJson, draft ->
                            parkDraft(name, base, baseJson, draft)
                        },
                        onSaveProfile = { name, draft, baseJson ->
                            executeSaveProfile(name, draft, baseJson)
                        },
                        onReloadAndRebase = { name ->
                            loadProfileEditorState(rebaseProfile = name)
                        },
                        onDiscardDraft = { name ->
                            discardDraft(name)
                            infoMessage = "Cambios descartados."
                        },
                        onClearProfile = {
                            val clearHandler = onClearProfile ?: return@ProfilesSection
                            if (busyAction != null) return@ProfilesSection
                            scope.launch {
                                busyAction = "profile:clear"
                                infoMessage = null
                                errorMessage = null
                                clearHandler()
                                    .onSuccess { res ->
                                        applyResult(res)
                                        if (res.ok) {
                                            onProfileChanged?.invoke(null)
                                            loadProfileEditorState()
                                            infoMessage = "Perfil de sesión restablecido."
                                        }
                                    }.onFailure { err ->
                                        errorMessage = err.message ?: "No se pudo restablecer el perfil"
                                    }
                                busyAction = null
                            }
                        },
                    )
                }

                if (initialFocusProfiles && hasProfilesSection) {
                    renderProfilesBlock()
                    HorizontalDivider(color = surfaces.hairline)
                }

                // Section 1: Permission Mode
                PermissionsSection(
                    state = permissions,
                    busy = busyAction != null,
                    onSelectMode = { targetMode ->
                        if (busyAction != null) return@PermissionsSection
                        scope.launch {
                            busyAction = "perm:$targetMode"
                            infoMessage = null
                            errorMessage = null
                            onSetPermissionMode(targetMode)
                                .onSuccess { res ->
                                    applyResult(res)
                                    if (res.ok) {
                                        infoMessage = "Modo de permisos actualizado a ${targetMode.uppercase()}."
                                    }
                                }.onFailure { err ->
                                    errorMessage = err.message ?: "No se pudo cambiar el modo de permisos"
                                }
                            busyAction = null
                        }
                    },
                )

                HorizontalDivider(color = surfaces.hairline)

                // Section 2: RDD Review Mode
                ReviewSection(
                    state = review,
                    selectedScope = reviewScope,
                    busy = busyAction != null,
                    onScopeChange = { reviewScope = it },
                    onToggleReview = { targetEnabled ->
                        if (busyAction != null) return@ReviewSection
                        scope.launch {
                            busyAction = "review"
                            infoMessage = null
                            errorMessage = null
                            onSetReviewMode(targetEnabled, reviewScope)
                                .onSuccess { res ->
                                    applyResult(res)
                                    if (res.ok) {
                                        val statusLabel = if (targetEnabled) "activado" else "desactivado"
                                        infoMessage = "Modo revisión (RDD) $statusLabel."
                                    }
                                }.onFailure { err ->
                                    errorMessage = err.message ?: "No se pudo cambiar el modo revisión"
                                }
                            busyAction = null
                        }
                    },
                )

                // Section 3: Profiles (when available or saved profiles exist)
                if (!initialFocusProfiles && hasProfilesSection) {
                    HorizontalDivider(color = surfaces.hairline)
                    renderProfilesBlock()
                }

                HorizontalDivider(color = surfaces.hairline)

                // Section 4: Subagents
                SubagentsSection(
                    state = subagents,
                    busyAction = busyAction,
                    expandedThread = expandedThread,
                    canInspectThread = onControlAction != null,
                    onInspectThread = { taskId ->
                        val runner = onControlAction ?: return@SubagentsSection
                        if (expandedThread?.id == taskId) {
                            expandedThread = null
                            return@SubagentsSection
                        }
                        scope.launch {
                            busyAction = "thread:$taskId"
                            runner(AgentControlRequest(agentId = "", action = "get_subagent_thread", taskId = taskId))
                                .onSuccess { res ->
                                    if (res.ok && res.subagentThread != null) {
                                        expandedThread = res.subagentThread
                                    } else {
                                        errorMessage = res.error ?: "No se pudo leer el hilo del subagente"
                                    }
                                }.onFailure { err -> errorMessage = err.message }
                            busyAction = null
                        }
                    },
                    onCancelSubagent = { taskId ->
                        if (busyAction != null) return@SubagentsSection
                        scope.launch {
                            busyAction = "cancel:$taskId"
                            infoMessage = null
                            errorMessage = null
                            onCancelSubagent(taskId)
                                .onSuccess { res ->
                                    applyResult(res)
                                    if (res.ok) {
                                        infoMessage = "Cancelación solicitada para el subagente."
                                    }
                                }.onFailure { err ->
                                    errorMessage = err.message ?: "No se pudo detener el subagente"
                                }
                            busyAction = null
                        }
                    },
                )

                // Section 4b: Background Subagents Policy & Update Status
                val bgState = backgroundSubagents
                if (bgState != null && bgState.available && onControlAction != null) {
                    HorizontalDivider(color = surfaces.hairline)
                    BackgroundSubagentsSection(
                        state = bgState,
                        busy = busyAction != null,
                        pendingConfirm = pendingBgConfirm,
                        onToggle = { nextPolicy, confirmToken ->
                            scope.launch {
                                busyAction = "bg_subagents"
                                onControlAction(
                                    AgentControlRequest(
                                        agentId = "",
                                        action = "set_background_subagents",
                                        policy = nextPolicy,
                                        confirmation = confirmToken,
                                    ),
                                ).onSuccess { res ->
                                    applyResult(res)
                                    val st = res.backgroundSubagents
                                    if (st?.status == "confirmation_required" && !st.confirmation.isNullOrBlank()) {
                                        pendingBgConfirm = nextPolicy to st.confirmation!!
                                    } else {
                                        pendingBgConfirm = null
                                        if (res.ok) infoMessage = "Subagentes en background: ${nextPolicy.uppercase()}"
                                    }
                                }.onFailure { err -> errorMessage = err.message }
                                busyAction = null
                            }
                        },
                        onCancelConfirm = { pendingBgConfirm = null },
                    )
                }

                // Section 4c: Background Jobs
                val currentJobs = jobs
                if (currentJobs != null && currentJobs.available && onControlAction != null) {
                    HorizontalDivider(color = surfaces.hairline)
                    JobsSection(
                        state = currentJobs,
                        selectedOutput = selectedJobOutput,
                        busyAction = busyAction,
                        onInspectJob = { jobId ->
                            if (selectedJobOutput?.id == jobId) {
                                selectedJobOutput = null
                                return@JobsSection
                            }
                            scope.launch {
                                busyAction = "job:$jobId"
                                onControlAction(AgentControlRequest(agentId = "", action = "get_job_output", jobId = jobId))
                                    .onSuccess { res ->
                                        if (res.ok && res.jobOutput != null) {
                                            selectedJobOutput = res.jobOutput
                                        } else {
                                            errorMessage = res.error ?: "No se pudo leer la salida del job"
                                        }
                                    }.onFailure { err -> errorMessage = err.message }
                                busyAction = null
                            }
                        },
                        onCancelJob = { jobId ->
                            scope.launch {
                                busyAction = "cancel_job:$jobId"
                                onControlAction(AgentControlRequest(agentId = "", action = "cancel_job", jobId = jobId))
                                    .onSuccess { res ->
                                        applyResult(res)
                                        if (res.ok) infoMessage = "Job cancelado."
                                    }.onFailure { err -> errorMessage = err.message }
                                busyAction = null
                            }
                        },
                    )
                }

                // Section 4d: Session-Scoped Changes (main repo + subagent worktrees)
                val currentChanges = changes
                if (currentChanges != null && currentChanges.available && onControlAction != null) {
                    HorizontalDivider(color = surfaces.hairline)
                    SessionChangesSection(
                        state = currentChanges,
                        selectedDiff = selectedChangeDiff,
                        busyAction = busyAction,
                        onInspectDiff = { rootId, filePath ->
                            if (selectedChangeDiff?.root == rootId && selectedChangeDiff?.path == filePath) {
                                selectedChangeDiff = null
                                return@SessionChangesSection
                            }
                            scope.launch {
                                busyAction = "diff:$filePath"
                                onControlAction(
                                    AgentControlRequest(
                                        agentId = "",
                                        action = "get_change_diff",
                                        rootId = rootId,
                                        filePath = filePath,
                                    ),
                                ).onSuccess { res ->
                                    if (res.ok && res.changeDiff != null) {
                                        selectedChangeDiff = res.changeDiff
                                    } else {
                                        errorMessage = res.error ?: "No se pudo leer el diff"
                                    }
                                }.onFailure { err -> errorMessage = err.message }
                                busyAction = null
                            }
                        },
                    )
                }

                // Optional update notice
                val upd = updateStatus
                if (upd != null && upd.available && upd.updateAvailable == true) {
                    HorizontalDivider(color = surfaces.hairline)
                    Text(
                        text = "Actualización de Gentle Shell disponible: ${upd.current.orEmpty()} → ${upd.latest.orEmpty()}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }

                // Section 5: Recent Sessions
                val currentSessions = sessions
                if (currentSessions != null && currentSessions.available && currentSessions.items.isNotEmpty()) {
                    HorizontalDivider(color = surfaces.hairline)
                    SessionsSection(
                        state = currentSessions,
                        busyAction = busyAction,
                        canSwitch = currentSessions.canSwitch && onSwitchSession != null,
                        onSwitchSession = { targetId ->
                            val switchHandler = onSwitchSession ?: return@SessionsSection
                            if (busyAction != null) return@SessionsSection
                            scope.launch {
                                busyAction = "session:$targetId"
                                infoMessage = null
                                errorMessage = null
                                switchHandler(targetId)
                                    .onSuccess { res ->
                                        applyResult(res)
                                        if (res.ok) {
                                            infoMessage = "Cambio de sesión solicitado."
                                            onDismiss()
                                        }
                                    }.onFailure { err ->
                                        errorMessage = err.message ?: "No se pudo cambiar de sesión"
                                    }
                                busyAction = null
                            }
                        },
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PermissionsSection(
    state: GentlePermissionsState?,
    busy: Boolean,
    onSelectMode: (String) -> Unit,
) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val semantic = MaterialTheme.colorScheme.rpSemantic
    val monoFont = LocalRpMonoFontFamily.current

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "Modo de permisos",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            val currentMode = state?.mode
            if (!currentMode.isNullOrBlank()) {
                val isHighDanger = currentMode == "yolo" || currentMode == "super-yolo"
                val badgeTint = if (isHighDanger) semantic.warning else MaterialTheme.colorScheme.primary
                Surface(
                    shape = RpShapes.extraSmall,
                    color = badgeTint.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, badgeTint.copy(alpha = 0.40f)),
                ) {
                    Text(
                        text = currentMode.uppercase(),
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                        fontWeight = FontWeight.Bold,
                        color = badgeTint,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
            }
        }

        if (state == null || !state.available) {
            Text(
                text = "No disponible en esta sesión.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            for (spec in PERMISSION_MODES) {
                val selected = state.mode == spec.id
                FilterChip(
                    selected = selected,
                    enabled = !busy && !selected,
                    onClick = { onSelectMode(spec.id) },
                    shape = RpShapes.pill,
                    label = { Text(spec.label) },
                    leadingIcon =
                        if (spec.elevated) {
                            { Icon(Icons.Filled.Lock, contentDescription = "Requiere biometría", modifier = Modifier.size(16.dp)) }
                        } else {
                            null
                        },
                    colors =
                        if (spec.highDanger) {
                            FilterChipDefaults.filterChipColors(
                                containerColor = surfaces.idleCard,
                                labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                selectedContainerColor = semantic.warning.copy(alpha = 0.20f),
                                selectedLabelColor = semantic.warning,
                                disabledSelectedContainerColor = semantic.warning.copy(alpha = 0.20f),
                                disabledLabelColor =
                                    if (selected) {
                                        semantic.warning
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                            )
                        } else {
                            FilterChipDefaults.filterChipColors(
                                containerColor = surfaces.idleCard,
                                labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                selectedContainerColor =
                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.88f),
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                disabledSelectedContainerColor =
                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.88f),
                                disabledLabelColor =
                                    if (selected) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                            )
                        },
                    border =
                        when {
                            selected && spec.highDanger -> BorderStroke(1.dp, semantic.warning.copy(alpha = 0.60f))
                            selected -> BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.60f))
                            else -> BorderStroke(1.dp, surfaces.hairline)
                        },
                )
            }
        }

        val activeSpec = PERMISSION_MODES.firstOrNull { it.id == state.mode }
        if (activeSpec != null) {
            Text(
                text = activeSpec.description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            text = "Los modos Auto, YOLO y Super YOLO requieren autenticación biométrica.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ReviewSection(
    state: GentleReviewState?,
    selectedScope: String,
    busy: Boolean,
    onScopeChange: (String) -> Unit,
    onToggleReview: (Boolean) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Modo revisión (RDD)",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                if (state != null && state.available) {
                    val effectiveText =
                        when (state.effective) {
                            "enabled" -> "Activo"
                            "disabled" -> "Desactivado"
                            else -> "Desconocido"
                        }
                    val sourceText =
                        when (state.source) {
                            "clone" -> "repositorio"
                            "global" -> "global"
                            "default" -> "por defecto"
                            else -> "desconocido"
                        }
                    Text(
                        text = "Estado: $effectiveText (origen: $sourceText)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (state != null && state.available) {
                val isEnabled = state.effective == "enabled"
                Switch(
                    checked = isEnabled,
                    enabled = !busy,
                    onCheckedChange = { onToggleReview(it) },
                )
            }
        }

        if (state == null || !state.available) {
            Text(
                text = "No disponible en esta sesión.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return
        }

        val surfaces = MaterialTheme.colorScheme.rpSurfaces
        val chipColors =
            FilterChipDefaults.filterChipColors(
                containerColor = surfaces.idleCard,
                labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.88f),
                selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val isClone = selectedScope == "clone"
            FilterChip(
                selected = isClone,
                enabled = !busy,
                onClick = { onScopeChange("clone") },
                shape = RpShapes.pill,
                colors = chipColors,
                border =
                    if (isClone) {
                        BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.60f))
                    } else {
                        BorderStroke(1.dp, surfaces.hairline)
                    },
                label = { Text("Este repositorio") },
            )
            val isGlobal = selectedScope == "global"
            FilterChip(
                selected = isGlobal,
                enabled = !busy,
                onClick = { onScopeChange("global") },
                shape = RpShapes.pill,
                colors = chipColors,
                border =
                    if (isGlobal) {
                        BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.60f))
                    } else {
                        BorderStroke(1.dp, surfaces.hairline)
                    },
                label = { Text("Global") },
            )
        }

        Text(
            text = "Desactivar la revisión automática requiere autenticación biométrica.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProfilesSection(
    state: GentleProfilesState,
    editorState: GentleProfileEditorState?,
    editingProfileName: String?,
    parkedDrafts: Map<String, ParkedProfileDraft>,
    selectedMode: String,
    busy: Boolean,
    canApply: Boolean,
    canClear: Boolean,
    onModeChange: (String) -> Unit,
    onSelectProfile: (String) -> Unit,
    onStartEditProfile: (String) -> Unit,
    onCloseEditor: () -> Unit,
    onParkDraft: (profileName: String, base: ParsedProfileConfig, baseJson: JsonObject, draft: ParsedProfileConfig) -> Unit,
    onSaveProfile: (profileName: String, draft: ParsedProfileConfig, baseJson: JsonObject) -> Unit,
    onReloadAndRebase: (profileName: String) -> Unit,
    onDiscardDraft: (profileName: String) -> Unit,
    onClearProfile: () -> Unit,
) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val chipColors =
        FilterChipDefaults.filterChipColors(
            containerColor = surfaces.idleCard,
            labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.88f),
            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
        )

    val parsedProfiles =
        remember(editorState) {
            val ed = editorState ?: return@remember emptyMap()
            ed.profiles.mapValues { (_, element) ->
                parseProfileConfig(element as? JsonObject, ed.workflow)
            }
        }
    val canEditProfiles = editorState?.canEdit == true

    if (editingProfileName != null && editorState != null && canEditProfiles) {
        val rawJson = (editorState.profiles[editingProfileName] as? JsonObject) ?: JsonObject(emptyMap())
        val parked = parkedDrafts[editingProfileName]
        val baseConfig = parked?.base ?: parsedProfiles[editingProfileName] ?: parseProfileConfig(rawJson, editorState.workflow)
        val baseJson = parked?.baseJson ?: rawJson
        val draftConfig = parked?.draft ?: baseConfig

        GentleProfileEditorPanel(
            profileName = editingProfileName,
            baseConfig = baseConfig,
            draftConfig = draftConfig,
            models = editorState.models,
            agentDefinitions = editorState.agentDefinitions,
            stale = parked?.stale == true,
            staleMessage = parked?.staleMessage,
            busy = busy,
            onDraftChange = { nextDraft ->
                onParkDraft(editingProfileName, baseConfig, baseJson, nextDraft)
            },
            onSave = { onSaveProfile(editingProfileName, draftConfig, baseJson) },
            onReloadAndRebase = { onReloadAndRebase(editingProfileName) },
            onDiscard = { onDiscardDraft(editingProfileName) },
            onBack = onCloseEditor,
        )
        return
    }

    val allProfileNames =
        remember(state.items, editorState) {
            (state.items + editorState?.profiles?.keys.orEmpty()).distinct()
        }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "Perfiles de modelos",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            if (canClear) {
                TextButton(enabled = !busy, onClick = onClearProfile, shape = RpShapes.pill) {
                    Text("Restablecer")
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val isSession = selectedMode == "session"
            FilterChip(
                selected = isSession,
                enabled = !busy,
                onClick = { onModeChange("session") },
                shape = RpShapes.pill,
                colors = chipColors,
                border =
                    if (isSession) {
                        BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.60f))
                    } else {
                        BorderStroke(1.dp, surfaces.hairline)
                    },
                label = { Text("Esta sesión") },
            )
            val isDefault = selectedMode == "default"
            FilterChip(
                selected = isDefault,
                enabled = !busy,
                onClick = { onModeChange("default") },
                shape = RpShapes.pill,
                colors = chipColors,
                border =
                    if (isDefault) {
                        BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.60f))
                    } else {
                        BorderStroke(1.dp, surfaces.hairline)
                    },
                label = { Text("Por defecto") },
                leadingIcon = {
                    Icon(Icons.Filled.Lock, contentDescription = "Requiere biometría", modifier = Modifier.size(16.dp))
                },
            )
        }

        ProfileLibraryBrowser(
            profileNames = allProfileNames,
            parsedProfiles = parsedProfiles,
            binding = editorState?.binding,
            active = editorState?.active ?: state.active,
            unsavedProfileNames = parkedDrafts.keys,
            busy = busy,
            canApply = canApply,
            canEdit = canEditProfiles,
            onApplyProfile = onSelectProfile,
            onEditProfile = if (canEditProfiles) onStartEditProfile else null,
        )
    }
}

@Composable
private fun SubagentsSection(
    state: GentleSubagentsState?,
    busyAction: String?,
    expandedThread: GentleSubagentThread? = null,
    canInspectThread: Boolean = false,
    onInspectThread: (String) -> Unit = {},
    onCancelSubagent: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val items = state?.items.orEmpty()
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "Subagentes (${items.size})",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
        }

        if (state == null || !state.available) {
            Text(
                text = "No disponible en esta sesión.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return
        }

        if (items.isEmpty()) {
            Text(
                text = "No hay subagentes activos ni recientes en esta sesión.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return
        }

        for (item in items) {
            SubagentControlCard(
                item = item,
                cancelling = busyAction == "cancel:${item.id}",
                loadingThread = busyAction == "thread:${item.id}",
                thread = if (expandedThread?.id == item.id) expandedThread else null,
                canInspectThread = canInspectThread,
                anyBusy = busyAction != null,
                onInspectThread = { onInspectThread(item.id) },
                onCancel = { onCancelSubagent(item.id) },
            )
        }
    }
}

@Composable
private fun SubagentControlCard(
    item: GentleSubagentItem,
    cancelling: Boolean,
    loadingThread: Boolean = false,
    thread: GentleSubagentThread? = null,
    canInspectThread: Boolean = false,
    anyBusy: Boolean,
    onInspectThread: () -> Unit = {},
    onCancel: () -> Unit,
) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val semantic = MaterialTheme.colorScheme.rpSemantic
    val monoFont = LocalRpMonoFontFamily.current
    val isActive = item.status.lowercase() in ACTIVE_SUBAGENT_STATUSES
    val statusColor =
        when (item.status.lowercase()) {
            "running", "queued", "waiting" -> semantic.working
            "failed", "timed_out" -> semantic.danger
            "done", "completed" -> semantic.success
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        }
    Surface(
        shape = RpShapes.card,
        border =
            if (isActive) {
                BorderStroke(1.dp, Brush.verticalGradient(listOf(surfaces.topHighlight, surfaces.hairline)))
            } else {
                BorderStroke(1.dp, surfaces.hairline)
            },
        color = if (isActive) surfaces.activeCard else surfaces.idleCard,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                        text = item.agent.ifBlank { item.id },
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val meta =
                        buildList {
                            if (item.model.isNotBlank()) add(item.model)
                            item.thinking?.takeIf { it.isNotBlank() }?.let { add("thinking: $it") }
                            item.activeTool?.takeIf { it.isNotBlank() }?.let { add("tool: $it") }
                        }.joinToString(" · ")
                    if (meta.isNotEmpty()) {
                        Text(
                            text = meta,
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = monoFont,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Surface(
                    shape = RpShapes.extraSmall,
                    color = statusColor.copy(alpha = 0.16f),
                ) {
                    Text(
                        text = item.status.uppercase(),
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                        fontWeight = FontWeight.SemiBold,
                        color = statusColor,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                val stats =
                    buildList {
                        if (item.lastStep.isNotBlank()) add(item.lastStep)
                        val totalTokens =
                            item.usage.total
                                .takeIf { it.isFinite() && it > 0.0 }
                                ?.coerceAtMost((Int.MAX_VALUE - 50_000).toDouble())
                                ?.toInt()
                        if (totalTokens != null) add("${formatCompactTokens(totalTokens)} tok")
                        if (item.usage.cost.isFinite() && item.usage.cost > 0.0) {
                            add(formatGentleCostUsd(item.usage.cost))
                        }
                        item.turns?.let { add("${it}t") }
                        item.toolCalls?.let { add("$it tools") }
                    }.joinToString(" · ")
                Text(
                    text = stats,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (canInspectThread) {
                        TextButton(
                            onClick = onInspectThread,
                            enabled = !anyBusy || loadingThread,
                            shape = RpShapes.pill,
                        ) {
                            if (loadingThread) {
                                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                            } else {
                                Text(if (thread != null) "Ocultar hilo" else "Ver hilo")
                            }
                        }
                    }
                    if (isActive) {
                        OutlinedButton(
                            onClick = onCancel,
                            enabled = !anyBusy,
                            shape = RpShapes.pill,
                            border = BorderStroke(1.dp, semantic.danger.copy(alpha = 0.50f)),
                            colors =
                                ButtonDefaults.outlinedButtonColors(
                                    contentColor = semantic.danger,
                                ),
                        ) {
                            if (cancelling) {
                                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                            } else {
                                Text("Detener")
                            }
                        }
                    }
                }
            }
            if (thread != null) {
                HorizontalDivider(color = surfaces.hairline)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (thread.items.isEmpty()) {
                        Text(
                            text = "Hilo vacío.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        for (entry in thread.items.takeLast(12)) {
                            val line =
                                when (entry.kind) {
                                    "tool" -> "⚙ ${entry.name.orEmpty()}${entry.args?.let { " ($it)" }.orEmpty()}"
                                    "thinking" -> "💭 ${entry.text.orEmpty()}"
                                    else -> entry.text.orEmpty()
                                }
                            if (line.isNotBlank()) {
                                Text(
                                    text = line.take(280),
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                                    color =
                                        if (entry.isError) {
                                            semantic.danger
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                    maxLines = 4,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BackgroundSubagentsSection(
    state: GentleBackgroundSubagentsState,
    busy: Boolean,
    pendingConfirm: Pair<String, String>?,
    onToggle: (policy: String, confirmation: String?) -> Unit,
    onCancelConfirm: () -> Unit,
) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Subagentes en background",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = if (state.effective) "Habilitado (${state.source ?: "default"})" else "Deshabilitado",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            OutlinedButton(
                enabled = !busy,
                shape = RpShapes.pill,
                onClick = { onToggle(if (state.effective) "off" else "on", null) },
            ) {
                Text(if (state.effective) "Desactivar" else "Activar")
            }
        }
        if (pendingConfirm != null) {
            Surface(
                shape = RpShapes.small,
                color = surfaces.insetBlock,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = state.message?.takeIf { it.isNotBlank() } ?: "¿Confirmar cambio a ${pendingConfirm.first.uppercase()}?",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onCancelConfirm) { Text("No") }
                    OutlinedButton(onClick = { onToggle(pendingConfirm.first, pendingConfirm.second) }) { Text("Confirmar") }
                }
            }
        }
    }
}

@Composable
private fun JobsSection(
    state: GentleJobsState,
    selectedOutput: GentleJobOutput?,
    busyAction: String?,
    onInspectJob: (String) -> Unit,
    onCancelJob: (String) -> Unit,
) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val semantic = MaterialTheme.colorScheme.rpSemantic
    val monoFont = LocalRpMonoFontFamily.current
    val allJobs = state.running + state.recent.take(6)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "Jobs en background (${state.running.size} activos)",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
        if (allJobs.isEmpty()) {
            Text(
                text = "Sin jobs activos ni recientes.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return
        }
        for (job in allJobs) {
            val isRunning = job.status.equals("running", ignoreCase = true)
            val isExpanded = selectedOutput?.id == job.id
            Surface(
                shape = RpShapes.small,
                color = if (isRunning) surfaces.activeCard else surfaces.idleCard,
                border = BorderStroke(1.dp, surfaces.hairline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = job.label,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = job.status.uppercase(),
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                                color = if (isRunning) semantic.working else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(
                            enabled = busyAction == null || busyAction == "job:${job.id}",
                            onClick = { onInspectJob(job.id) },
                        ) {
                            Text(if (isExpanded) "Ocultar" else "Salida")
                        }
                        if (isRunning) {
                            OutlinedButton(
                                enabled = busyAction == null,
                                shape = RpShapes.pill,
                                border = BorderStroke(1.dp, semantic.danger.copy(alpha = 0.5f)),
                                onClick = { onCancelJob(job.id) },
                            ) {
                                Text("Cancelar", color = semantic.danger)
                            }
                        }
                    }
                    if (isExpanded) {
                        HorizontalDivider(color = surfaces.hairline)
                        Surface(
                            shape = RpShapes.extraSmall,
                            color = surfaces.insetBlock,
                            border = BorderStroke(1.dp, surfaces.hairline),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = selectedOutput.output.ifBlank { "(sin salida)" }.takeLast(3000),
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier =
                                    Modifier
                                        .horizontalScroll(rememberScrollState())
                                        .padding(8.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SessionChangesSection(
    state: GentleChangesState,
    selectedDiff: GentleChangeDiff?,
    busyAction: String?,
    onInspectDiff: (rootId: String, path: String) -> Unit,
) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val semantic = MaterialTheme.colorScheme.rpSemantic
    val monoFont = LocalRpMonoFontFamily.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "Cambios de la sesión (${state.files.size})",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
        if (state.files.isEmpty()) {
            Text(
                text = "Sin archivos modificados en esta sesión.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return
        }
        for (file in state.files.take(25)) {
            val isExpanded = selectedDiff?.root == file.root && selectedDiff.path == file.path
            Surface(
                shape = RpShapes.small,
                color = surfaces.idleCard,
                border = BorderStroke(1.dp, surfaces.hairline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = file.path,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        file.added?.let { a ->
                            Text("+$a", style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont), color = semantic.success)
                        }
                        file.deleted?.let { d ->
                            Text("-$d", style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont), color = semantic.danger)
                        }
                        TextButton(
                            enabled = busyAction == null || busyAction == "diff:${file.path}",
                            onClick = { onInspectDiff(file.root, file.path) },
                        ) {
                            Text(if (isExpanded) "Ocultar" else "Diff")
                        }
                    }
                    if (isExpanded) {
                        HorizontalDivider(color = surfaces.hairline)
                        val diffText = selectedDiff.diff.ifBlank { "(sin diff)" }.take(4000)
                        val diffLines = remember(diffText) { diffText.lines() }
                        Surface(
                            shape = RpShapes.extraSmall,
                            color = surfaces.insetBlock,
                            border = BorderStroke(1.dp, surfaces.hairline),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier =
                                    Modifier
                                        .horizontalScroll(rememberScrollState())
                                        .padding(8.dp),
                                verticalArrangement = Arrangement.spacedBy(1.dp),
                            ) {
                                for (line in diffLines) {
                                    val lineColor =
                                        when {
                                            line.startsWith("+++") || line.startsWith("---") ->
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            line.startsWith("+") -> semantic.success
                                            line.startsWith("-") -> semantic.danger
                                            line.startsWith("@@") -> MaterialTheme.colorScheme.primary
                                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                                        }
                                    Text(
                                        text = line,
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                                        color = lineColor,
                                        softWrap = false,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SessionsSection(
    state: GentleSessionsState,
    busyAction: String?,
    canSwitch: Boolean,
    onSwitchSession: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "Sesiones recientes (${state.items.size})",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
        for (sess in state.items.take(8)) {
            SessionControlRow(
                item = sess,
                switching = busyAction == "session:${sess.id}",
                canSwitch = canSwitch && !sess.current && busyAction == null,
                onSwitch = { onSwitchSession(sess.id) },
            )
        }
    }
}

@Composable
private fun SessionControlRow(
    item: GentleSessionItem,
    switching: Boolean,
    canSwitch: Boolean,
    onSwitch: () -> Unit,
) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val monoFont = LocalRpMonoFontFamily.current

    Surface(
        shape = RpShapes.card,
        border =
            if (item.current) {
                BorderStroke(
                    1.dp,
                    Brush.verticalGradient(
                        listOf(
                            surfaces.topHighlight,
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.45f),
                            surfaces.hairline,
                        ),
                    ),
                )
            } else {
                BorderStroke(1.dp, surfaces.hairline)
            },
        color = if (item.current) surfaces.activeCard else surfaces.idleCard,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = item.name?.takeIf { it.isNotBlank() } ?: item.firstMessage.ifBlank { item.id },
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val meta =
                    buildList {
                        if (item.current) add("Actual")
                        item.messageCount?.let { add("$it mensajes") }
                        if (item.project.isNotBlank() && item.project != "unknown") add(item.project)
                    }.joinToString(" · ")
                if (meta.isNotEmpty()) {
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (!item.current && canSwitch) {
                OutlinedButton(
                    onClick = onSwitch,
                    enabled = !switching,
                    shape = RpShapes.pill,
                    border = BorderStroke(1.dp, surfaces.hairline),
                ) {
                    if (switching) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                    } else {
                        Text("Cambiar")
                    }
                }
            }
        }
    }
}
