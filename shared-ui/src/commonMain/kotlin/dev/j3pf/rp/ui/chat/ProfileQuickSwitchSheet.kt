package dev.j3pf.rp.ui.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.j3pf.rp.protocol.AgentControlResult
import dev.j3pf.rp.protocol.GentleProfileBinding
import dev.j3pf.rp.protocol.GentleProfileEditorState
import dev.j3pf.rp.ui.components.RpModalBottomSheet
import dev.j3pf.rp.ui.theme.LocalRpMonoFontFamily
import dev.j3pf.rp.ui.theme.RpShapes
import dev.j3pf.rp.ui.theme.rpSemantic
import dev.j3pf.rp.ui.theme.rpSurfaces
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

private data class QuickSwitchPendingConfirm(
    val profile: String,
    val title: String,
    val message: String,
    val token: String,
)

/**
 * Lightweight Quick-Switch bottom sheet opened from the chat top bar profile chip.
 * Shows pinned InUse profiles, search, maker chips, prefix grouping, one-tap session apply,
 * and an `"Editar perfiles"` entry point into [GentleControlSheet].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileQuickSwitchSheet(
    onLoadEditor: suspend () -> Result<AgentControlResult>,
    onApplyProfileSession: suspend (profile: String, confirmation: String?) -> Result<AgentControlResult>,
    onOpenFullEditor: () -> Unit,
    onDismiss: () -> Unit,
    onLoadFallbackState: (suspend () -> Result<AgentControlResult>)? = null,
    unsavedProfileNames: Set<String> = emptySet(),
    onProfileApplied: ((String) -> Unit)? = null,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val semantic = MaterialTheme.colorScheme.rpSemantic

    var loading by remember { mutableStateOf(true) }
    var busyProfile by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var editorState by remember { mutableStateOf<GentleProfileEditorState?>(null) }
    var fallbackNames by remember { mutableStateOf<List<String>>(emptyList()) }
    var fallbackActive by remember { mutableStateOf<String?>(null) }
    var pendingConfirm by remember { mutableStateOf<QuickSwitchPendingConfirm?>(null) }

    fun load() {
        scope.launch {
            loading = true
            errorMessage = null
            val editorRes = onLoadEditor()
            val ed = editorRes.getOrNull()?.profileEditor
            if (ed != null) {
                editorState = ed
                fallbackNames = ed.profiles.keys.toList()
                fallbackActive = ed.binding?.session ?: ed.active
            } else {
                val fallbackRes = onLoadFallbackState?.invoke()?.getOrNull()?.profiles
                if (fallbackRes != null) {
                    fallbackNames = fallbackRes.items
                    fallbackActive = fallbackRes.active
                } else {
                    errorMessage =
                        editorRes.exceptionOrNull()?.message
                            ?: editorRes.getOrNull()?.error
                            ?: "No se pudieron cargar los perfiles"
                }
            }
            loading = false
        }
    }

    fun applySession(
        profileName: String,
        confirmation: String? = null,
    ) {
        if (busyProfile != null) return
        scope.launch {
            busyProfile = profileName
            errorMessage = null
            onApplyProfileSession(profileName, confirmation)
                .onSuccess { res ->
                    val pRes = res.profileResult
                    if (pRes?.status == "confirmation_required") {
                        val token = pRes.confirmation?.trim()
                        if (token.isNullOrEmpty()) {
                            errorMessage = "Falta el token de confirmación del perfil"
                        } else {
                            pendingConfirm =
                                QuickSwitchPendingConfirm(
                                    profile = profileName,
                                    title = pRes.title?.takeIf { it.isNotBlank() } ?: "Confirmar perfil",
                                    message = pRes.message?.takeIf { it.isNotBlank() } ?: "¿Aplicar el perfil $profileName?",
                                    token = token,
                                )
                        }
                    } else if (res.ok) {
                        onProfileApplied?.invoke(profileName)
                        onDismiss()
                    } else {
                        errorMessage = res.error?.takeIf { it.isNotBlank() } ?: "No se pudo aplicar el perfil"
                    }
                }.onFailure { err ->
                    errorMessage = err.message ?: "No se pudo aplicar el perfil"
                }
            busyProfile = null
        }
    }

    LaunchedEffect(Unit) {
        load()
    }

    val confirm = pendingConfirm
    if (confirm != null) {
        AlertDialog(
            onDismissRequest = { pendingConfirm = null },
            title = { Text(confirm.title) },
            text = { Text(confirm.message) },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingConfirm = null
                        applySession(confirm.profile, confirm.token)
                    },
                ) {
                    Text("Confirmar")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingConfirm = null }) {
                    Text("Cancelar")
                }
            },
        )
    }

    val parsedProfiles =
        remember(editorState) {
            val ed = editorState ?: return@remember emptyMap()
            ed.profiles.mapValues { (_, element) ->
                parseProfileConfig(element as? JsonObject, ed.workflow)
            }
        }
    val profileNames =
        remember(editorState, fallbackNames) {
            val editorKeys = editorState?.profiles?.keys?.toList() ?: emptyList()
            (editorKeys + fallbackNames).distinct()
        }

    RpModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RpShapes.sheet,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 600.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Cambiar perfil",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "Aplica un perfil a esta sesión con un toque",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, contentDescription = "Cerrar")
                }
            }

            HorizontalDivider(color = surfaces.hairline)

            errorMessage?.takeIf { it.isNotBlank() }?.let { err ->
                Surface(
                    shape = RpShapes.small,
                    color = semantic.danger.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, semantic.danger.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = semantic.danger,
                        modifier = Modifier.padding(10.dp),
                    )
                }
            }

            if (loading && profileNames.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(26.dp), strokeWidth = 2.5.dp)
                }
            } else {
                ProfileLibraryBrowser(
                    profileNames = profileNames,
                    parsedProfiles = parsedProfiles,
                    binding = editorState?.binding,
                    active = editorState?.active ?: fallbackActive,
                    unsavedProfileNames = unsavedProfileNames,
                    busy = busyProfile != null,
                    canApply = true,
                    canEdit = false,
                    onApplyProfile = { name -> applySession(name) },
                )
            }

            HorizontalDivider(color = surfaces.hairline)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                OutlinedButton(
                    onClick = {
                        onDismiss()
                        onOpenFullEditor()
                    },
                    shape = RpShapes.pill,
                ) {
                    Icon(
                        imageVector = Icons.Filled.Edit,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.size(6.dp))
                    Text("Editar perfiles")
                }
            }
            Spacer(Modifier.height(10.dp))
        }
    }
}

/**
 * Shared searchable Profiles v2 library browser used by both [ProfileQuickSwitchSheet] and
 * [GentleControlSheet].
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ProfileLibraryBrowser(
    profileNames: List<String>,
    parsedProfiles: Map<String, ParsedProfileConfig>,
    binding: GentleProfileBinding?,
    active: String?,
    unsavedProfileNames: Set<String>,
    busy: Boolean,
    canApply: Boolean,
    canEdit: Boolean,
    onApplyProfile: (String) -> Unit,
    onEditProfile: ((String) -> Unit)? = null,
) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    var query by remember { mutableStateOf("") }
    var selectedMaker by remember { mutableStateOf<String?>(null) }
    val expandedGroupOverrides = remember { mutableStateMapOf<String, Boolean>() }

    val organized =
        remember(profileNames, parsedProfiles, binding, active, unsavedProfileNames, query, selectedMaker) {
            organizeProfileLibrary(
                profileNames = profileNames,
                parsedProfiles = parsedProfiles,
                binding = binding,
                active = active,
                unsavedProfileNames = unsavedProfileNames,
                query = query,
                selectedMaker = selectedMaker,
            )
        }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (profileNames.isNotEmpty()) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Buscar perfiles, modelos…") },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                trailingIcon =
                    if (query.isNotEmpty()) {
                        {
                            IconButton(onClick = { query = "" }) {
                                Icon(Icons.Filled.Close, contentDescription = "Limpiar búsqueda", modifier = Modifier.size(16.dp))
                            }
                        }
                    } else {
                        null
                    },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        if (organized.availableMakers.size > 1) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FilterChip(
                    selected = selectedMaker == null,
                    onClick = { selectedMaker = null },
                    shape = RpShapes.pill,
                    label = { Text("Todos") },
                )
                for (makerChip in organized.availableMakers) {
                    val sel = selectedMaker.equals(makerChip.maker, ignoreCase = true)
                    FilterChip(
                        selected = sel,
                        onClick = { selectedMaker = if (sel) null else makerChip.maker },
                        shape = RpShapes.pill,
                        label = { Text("${makerChip.maker} (${makerChip.count})") },
                    )
                }
            }
        }

        if (profileNames.isEmpty()) {
            Text(
                text = "No hay perfiles guardados en esta PC.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return
        }

        if (organized.totalMatching == 0) {
            Text(
                text = "Ningún perfil coincide con el filtro.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return
        }

        if (organized.inUse.isNotEmpty()) {
            Text(
                text = "En uso",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
            )
            for (entry in organized.inUse) {
                ProfileLibraryEntryRow(
                    entry = entry,
                    busy = busy,
                    canApply = canApply,
                    canEdit = canEdit && onEditProfile != null,
                    onApply = { onApplyProfile(entry.name) },
                    onEdit = { onEditProfile?.invoke(entry.name) },
                )
            }
        }

        if (organized.ungrouped.isNotEmpty()) {
            if (organized.inUse.isNotEmpty()) {
                Text(
                    text = "Biblioteca",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            for (entry in organized.ungrouped) {
                ProfileLibraryEntryRow(
                    entry = entry,
                    busy = busy,
                    canApply = canApply,
                    canEdit = canEdit && onEditProfile != null,
                    onApply = { onApplyProfile(entry.name) },
                    onEdit = { onEditProfile?.invoke(entry.name) },
                )
            }
        }

        if (organized.prefixGroups.isNotEmpty()) {
            if (organized.inUse.isNotEmpty()) {
                Text(
                    text = "Biblioteca por grupo",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            for (group in organized.prefixGroups) {
                val expanded =
                    if (query.isNotBlank()) {
                        true
                    } else {
                        expandedGroupOverrides[group.prefix] ?: !group.defaultCollapsed
                    }
                Surface(
                    shape = RpShapes.small,
                    color = surfaces.idleCard,
                    border = BorderStroke(1.dp, surfaces.hairline),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .clickable { expandedGroupOverrides[group.prefix] = !expanded }
                                    .padding(horizontal = 4.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "${group.prefix} (${group.entries.size})",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Icon(
                                imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                contentDescription = if (expanded) "Contraer grupo" else "Expandir grupo",
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        if (expanded) {
                            for (entry in group.entries) {
                                ProfileLibraryEntryRow(
                                    entry = entry,
                                    busy = busy,
                                    canApply = canApply,
                                    canEdit = canEdit && onEditProfile != null,
                                    onApply = { onApplyProfile(entry.name) },
                                    onEdit = { onEditProfile?.invoke(entry.name) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProfileLibraryEntryRow(
    entry: ProfileLibraryEntry,
    busy: Boolean,
    canApply: Boolean,
    canEdit: Boolean,
    onApply: () -> Unit,
    onEdit: () -> Unit,
) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val semantic = MaterialTheme.colorScheme.rpSemantic
    val monoFont = LocalRpMonoFontFamily.current
    val isSessionActive = ProfileInUseBadge.SESSION in entry.badges
    val summaryModel =
        entry.config.defaultRoute.model
            ?: entry.config.allConfiguredModelIds().firstOrNull()

    Surface(
        shape = RpShapes.small,
        color = if (isSessionActive) surfaces.activeCard else surfaces.idleCard,
        border =
            BorderStroke(
                1.dp,
                when {
                    entry.hasUnsavedDraft -> semantic.warning.copy(alpha = 0.55f)
                    isSessionActive -> MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                    else -> surfaces.hairline
                },
            ),
        modifier =
            Modifier
                .fillMaxWidth()
                .then(
                    if (canApply && !busy) {
                        Modifier.clickable { onApply() }
                    } else {
                        Modifier
                    },
                ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = entry.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (isSessionActive) FontWeight.Bold else FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!summaryModel.isNullOrBlank()) {
                    Text(
                        text = summaryModel,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (entry.badges.isNotEmpty() || entry.hasUnsavedDraft) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        for (badge in entry.badges) {
                            val tint =
                                when (badge) {
                                    ProfileInUseBadge.SESSION -> MaterialTheme.colorScheme.primary
                                    ProfileInUseBadge.DEFAULT -> semantic.success
                                    ProfileInUseBadge.REPO -> MaterialTheme.colorScheme.tertiary
                                }
                            Surface(
                                shape = RpShapes.extraSmall,
                                color = tint.copy(alpha = 0.16f),
                            ) {
                                Text(
                                    text = badge.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tint,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                )
                            }
                        }
                        if (entry.hasUnsavedDraft) {
                            Surface(
                                shape = RpShapes.extraSmall,
                                color = semantic.warning.copy(alpha = 0.18f),
                            ) {
                                Text(
                                    text = "Sin guardar",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = semantic.warning,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                )
                            }
                        }
                    }
                }
            }
            if (canEdit) {
                OutlinedButton(
                    enabled = !busy,
                    onClick = onEdit,
                    shape = RpShapes.pill,
                ) {
                    Text("Editar")
                }
            } else if (canApply) {
                FilterChip(
                    selected = isSessionActive,
                    enabled = !busy,
                    onClick = onApply,
                    shape = RpShapes.pill,
                    colors =
                        FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.88f),
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        ),
                    label = { Text(if (isSessionActive) "Activo" else "Aplicar") },
                )
            }
        }
    }
}
