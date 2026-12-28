package dev.j3pf.rp.ui.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.j3pf.rp.protocol.AgentModelInfo
import dev.j3pf.rp.protocol.GentleAgentDefinition
import dev.j3pf.rp.ui.components.rememberFreshInteractionGuard
import dev.j3pf.rp.ui.theme.LocalRpMonoFontFamily
import dev.j3pf.rp.ui.theme.RpShapes
import dev.j3pf.rp.ui.theme.rpSemantic
import dev.j3pf.rp.ui.theme.rpSurfaces

private val ORCHESTRATOR_MODES =
    listOf(
        null to "Por defecto",
        "guided" to "guided",
        "sdd" to "sdd",
        "auto" to "auto",
    )

private fun formatSharedModelLabel(
    shared: SharedRoute<String?>,
    fallback: String = "Heredado",
): String =
    when (shared) {
        is SharedRoute.Same -> shared.value?.takeIf { it.isNotBlank() } ?: fallback
        is SharedRoute.Mixed -> "Mixto (${shared.distinctCount})"
    }

private fun formatSharedThinkingLabel(shared: SharedRoute<String?>): String =
    when (shared) {
        is SharedRoute.Same -> shared.value?.takeIf { it.isNotBlank() } ?: "—"
        is SharedRoute.Mixed -> "Mixto"
    }

/**
 * Job-grouped Profile Editor panel embedded inside [GentleControlSheet] when `canEdit == true`.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun GentleProfileEditorPanel(
    profileName: String,
    baseConfig: ParsedProfileConfig,
    draftConfig: ParsedProfileConfig,
    models: List<AgentModelInfo>,
    agentDefinitions: List<GentleAgentDefinition>,
    stale: Boolean,
    staleMessage: String?,
    busy: Boolean,
    onDraftChange: (ParsedProfileConfig) -> Unit,
    onSave: () -> Unit,
    onReloadAndRebase: () -> Unit,
    onDiscard: () -> Unit,
    onBack: () -> Unit,
) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val semantic = MaterialTheme.colorScheme.rpSemantic
    val monoFont = LocalRpMonoFontFamily.current

    val jobGroups =
        remember(draftConfig, agentDefinitions) {
            buildProfileJobGroups(draftConfig, agentDefinitions)
        }
    val allAgentsShared =
        remember(draftConfig, jobGroups) {
            resolveAllAgentsSharedRoute(draftConfig, jobGroups)
        }
    val diff =
        remember(baseConfig, draftConfig, agentDefinitions) {
            computeProfileDiff(baseConfig, draftConfig, agentDefinitions)
        }
    val isDirty = !diff.isEmpty
    val expandedJobs = remember(profileName) { mutableStateMapOf<ProfileJob, Boolean>() }
    val saveGuard = rememberFreshInteractionGuard("profile-save:$profileName:${diff.hashCode()}:$stale")

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // Editor header
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(32.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Volver a perfiles")
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Editar: $profileName",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "Rutas por trabajo, esfuerzo acotado por modelo y flujo",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (isDirty) {
                Surface(
                    shape = RpShapes.extraSmall,
                    color = semantic.warning.copy(alpha = 0.18f),
                ) {
                    Text(
                        text = "Sin guardar",
                        style = MaterialTheme.typography.labelSmall,
                        color = semantic.warning,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
        }

        // Stale rebase banner
        if (stale) {
            Surface(
                shape = RpShapes.small,
                color = semantic.warning.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, semantic.warning.copy(alpha = 0.50f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "El perfil cambió en escritorio — recarga y revisa tus cambios",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = semantic.warning,
                    )
                    staleMessage?.takeIf { it.isNotBlank() }?.let { detail ->
                        Text(
                            text = detail,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Button(
                            enabled = !busy,
                            onClick = onReloadAndRebase,
                            shape = RpShapes.pill,
                        ) {
                            Text("Recargar y mantener cambios")
                        }
                        OutlinedButton(
                            enabled = !busy,
                            onClick = onDiscard,
                            shape = RpShapes.pill,
                        ) {
                            Text("Descartar")
                        }
                    }
                }
            }
        }

        // Bulk "Todos los agentes" row
        val bulkModel = (allAgentsShared.model as? SharedRoute.Same)?.value
        val bulkModelInfo = remember(bulkModel, models) { findModelInfo(bulkModel, models) }
        val bulkThinkingLevels =
            remember(bulkModelInfo) {
                if (bulkModelInfo != null) supportedThinkingLevels(bulkModelInfo) else THINKING_LEVELS
            }
        RouteEditorCard(
            title = ProfileJob.ALL_AGENTS_LABEL,
            subtitle = "Aplica modelo, esfuerzo o nivel Fast a todos los trabajos",
            modelLabel = formatSharedModelLabel(allAgentsShared.model, fallback = "Sin definir"),
            isMixed =
                allAgentsShared.model is SharedRoute.Mixed ||
                    allAgentsShared.thinking is SharedRoute.Mixed ||
                    allAgentsShared.fast is SharedRoute.Mixed,
            models = models,
            selectedThinking = (allAgentsShared.thinking as? SharedRoute.Same)?.value,
            supportedLevels = bulkThinkingLevels,
            thinkingEnabled = !busy,
            thinkingHint = null,
            fastChecked = (allAgentsShared.fast as? SharedRoute.Same)?.value == true,
            busy = busy,
            highlighted = true,
            expandable = false,
            expanded = false,
            onToggleExpand = {},
            onSelectModel = { chosen ->
                onDraftChange(
                    updateAllAgentsRoute(
                        config = draftConfig,
                        groups = jobGroups,
                        models = models,
                        modelOverride = chosen,
                    ),
                )
            },
            onSelectThinking = { lvl ->
                onDraftChange(
                    updateAllAgentsRoute(
                        config = draftConfig,
                        groups = jobGroups,
                        models = models,
                        thinkingOverride = lvl,
                    ),
                )
            },
            onToggleFast = { fast ->
                onDraftChange(
                    updateAllAgentsRoute(
                        config = draftConfig,
                        groups = jobGroups,
                        models = models,
                        fastOverride = fast,
                    ),
                )
            },
        )

        // 7 ProfileJob rows
        for (group in jobGroups) {
            val shared = group.sharedRoute
            val sameModel = (shared.model as? SharedRoute.Same)?.value
            val modelInfo = remember(sameModel, models) { findModelInfo(sameModel, models) }
            val canEditEffort = canEditThinkingForJob(group.job, sameModel)
            val levels =
                remember(modelInfo, sameModel) {
                    if (modelInfo != null) {
                        supportedThinkingLevels(modelInfo)
                    } else {
                        THINKING_LEVELS.filter { it != "xhigh" && it != "max" }
                    }
                }
            val isExpanded = expandedJobs[group.job] == true
            val canExpand = group.agents.size > 1

            RouteEditorCard(
                title = group.job.displayName,
                subtitle =
                    if (group.agents.size == 1) {
                        group.agents.single()
                    } else {
                        "${group.agents.size} agentes"
                    },
                modelLabel = formatSharedModelLabel(shared.model),
                isMixed =
                    shared.model is SharedRoute.Mixed ||
                        shared.thinking is SharedRoute.Mixed ||
                        shared.fast is SharedRoute.Mixed,
                models = models,
                selectedThinking = (shared.thinking as? SharedRoute.Same)?.value,
                supportedLevels = levels,
                thinkingEnabled = !busy && canEditEffort,
                thinkingHint =
                    if (!canEditEffort) {
                        "Requiere modelo propio para ajustar esfuerzo"
                    } else {
                        null
                    },
                fastChecked = (shared.fast as? SharedRoute.Same)?.value == true,
                busy = busy,
                highlighted = false,
                expandable = canExpand,
                expanded = isExpanded,
                onToggleExpand = { expandedJobs[group.job] = !isExpanded },
                onSelectModel = { chosen ->
                    onDraftChange(
                        updateJobRoute(
                            config = draftConfig,
                            jobGroup = group,
                            models = models,
                            modelOverride = chosen,
                        ),
                    )
                },
                onSelectThinking = { lvl ->
                    onDraftChange(
                        updateJobRoute(
                            config = draftConfig,
                            jobGroup = group,
                            models = models,
                            thinkingOverride = lvl,
                        ),
                    )
                },
                onToggleFast = { fast ->
                    onDraftChange(
                        updateJobRoute(
                            config = draftConfig,
                            jobGroup = group,
                            models = models,
                            fastOverride = fast,
                        ),
                    )
                },
                expandedContent =
                    if (canExpand && isExpanded) {
                        {
                            Column(
                                modifier = Modifier.padding(top = 6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                HorizontalDivider(color = surfaces.hairline)
                                for (agentName in group.agents) {
                                    val route = draftConfig.routeForAgent(agentName)
                                    val agentModelInfo = remember(route.model, models) { findModelInfo(route.model, models) }
                                    val agentLevels =
                                        remember(agentModelInfo) {
                                            if (agentModelInfo != null) {
                                                supportedThinkingLevels(agentModelInfo)
                                            } else {
                                                THINKING_LEVELS.filter { it != "xhigh" && it != "max" }
                                            }
                                        }
                                    IndividualAgentRouteRow(
                                        agentName = agentName,
                                        route = route,
                                        models = models,
                                        supportedLevels = agentLevels,
                                        busy = busy,
                                        onSelectModel = { chosen ->
                                            onDraftChange(
                                                updateAgentRoute(
                                                    config = draftConfig,
                                                    agentName = agentName,
                                                    models = models,
                                                    modelOverride = chosen,
                                                ),
                                            )
                                        },
                                        onSelectThinking = { lvl ->
                                            onDraftChange(
                                                updateAgentRoute(
                                                    config = draftConfig,
                                                    agentName = agentName,
                                                    models = models,
                                                    thinkingOverride = lvl,
                                                ),
                                            )
                                        },
                                        onToggleFast = { fast ->
                                            onDraftChange(
                                                updateAgentRoute(
                                                    config = draftConfig,
                                                    agentName = agentName,
                                                    models = models,
                                                    fastOverride = fast,
                                                ),
                                            )
                                        },
                                    )
                                }
                            }
                        }
                    } else {
                        null
                    },
            )
        }

        // Workflow settings
        Surface(
            shape = RpShapes.small,
            color = surfaces.idleCard,
            border = BorderStroke(1.dp, surfaces.hairline),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Flujo de trabajo",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "Modo del orquestador",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val modeOptions =
                    remember(draftConfig.orchestratorMode) {
                        val cur = draftConfig.orchestratorMode
                        if (cur != null && ORCHESTRATOR_MODES.none { it.first == cur }) {
                            ORCHESTRATOR_MODES + (cur to cur)
                        } else {
                            ORCHESTRATOR_MODES
                        }
                    }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    for ((value, label) in modeOptions) {
                        FilterChip(
                            selected = draftConfig.orchestratorMode == value,
                            enabled = !busy,
                            onClick = { onDraftChange(draftConfig.copy(orchestratorMode = value)) },
                            shape = RpShapes.pill,
                            label = { Text(label) },
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Ingeniería controlada",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = "Aplica verificaciones estrictas durante el desarrollo",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = draftConfig.controlledEngineering == true,
                        enabled = !busy,
                        onCheckedChange = { enabled ->
                            onDraftChange(draftConfig.copy(controlledEngineering = enabled))
                        },
                    )
                }
            }
        }

        // Live diff preview
        if (!diff.isEmpty) {
            Surface(
                shape = RpShapes.small,
                color = surfaces.insetBlock,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Cambios pendientes",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    for (jd in diff.jobDiffs) {
                        val line =
                            buildString {
                                append("• ${jd.job.displayName}: ")
                                append(formatSharedModelLabel(jd.beforeModel))
                                append(" → ")
                                append(formatSharedModelLabel(jd.afterModel))
                                if (jd.beforeThinking != jd.afterThinking) {
                                    append(" · esfuerzo ")
                                    append(formatSharedThinkingLabel(jd.afterThinking))
                                }
                                if (jd.beforeFast != jd.afterFast) {
                                    val afterFast = (jd.afterFast as? SharedRoute.Same)?.value
                                    append(if (afterFast == true) " · Fast" else " · Estándar")
                                }
                            }
                        Text(
                            text = line,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    diff.orchestratorModeChange?.let { (before, after) ->
                        Text(
                            text = "• Modo orquestador: ${before ?: "Por defecto"} → ${after ?: "Por defecto"}",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    diff.controlledEngineeringChange?.let { (before, after) ->
                        val beforeLbl = if (before == true) "Activo" else "Inactivo"
                        val afterLbl = if (after == true) "Activo" else "Inactivo"
                        Text(
                            text = "• Ingeniería controlada: $beforeLbl → $afterLbl",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        // Footer actions (guarded with FreshInteractionGuard + biometric lock indicator)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (isDirty) {
                TextButton(
                    enabled = !busy,
                    onClick = onDiscard,
                    shape = RpShapes.pill,
                ) {
                    Text("Descartar")
                }
            }
            Button(
                enabled = isDirty && !busy && !stale,
                onClick = {
                    saveGuard.tryAccept {
                        onSave()
                    }
                },
                shape = RpShapes.pill,
            ) {
                Icon(
                    imageVector = Icons.Filled.Lock,
                    contentDescription = "Requiere biometría",
                    modifier = Modifier.size(15.dp),
                )
                Spacer(Modifier.size(6.dp))
                Text("Guardar")
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RouteEditorCard(
    title: String,
    subtitle: String,
    modelLabel: String,
    isMixed: Boolean,
    models: List<AgentModelInfo>,
    selectedThinking: String?,
    supportedLevels: List<String>,
    thinkingEnabled: Boolean,
    thinkingHint: String?,
    fastChecked: Boolean,
    busy: Boolean,
    highlighted: Boolean,
    expandable: Boolean,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onSelectModel: (String?) -> Unit,
    onSelectThinking: (String?) -> Unit,
    onToggleFast: (Boolean) -> Unit,
    expandedContent: (@Composable () -> Unit)? = null,
) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val semantic = MaterialTheme.colorScheme.rpSemantic
    val monoFont = LocalRpMonoFontFamily.current
    var modelMenuOpen by remember { mutableStateOf(false) }

    Surface(
        shape = RpShapes.small,
        color = if (highlighted) surfaces.activeCard else surfaces.idleCard,
        border =
            BorderStroke(
                1.dp,
                if (highlighted) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f) else surfaces.hairline,
            ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .then(if (expandable) Modifier.clickable { onToggleExpand() } else Modifier),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        if (isMixed) {
                            Surface(
                                shape = RpShapes.extraSmall,
                                color = semantic.warning.copy(alpha = 0.16f),
                            ) {
                                Text(
                                    text = "Mixto",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = semantic.warning,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                                )
                            }
                        }
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (expandable) {
                    Icon(
                        imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                        contentDescription = if (expanded) "Contraer agentes" else "Expandir agentes",
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            // Model selector + Fast toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    OutlinedButton(
                        enabled = !busy,
                        onClick = { modelMenuOpen = true },
                        shape = RpShapes.small,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "$modelLabel ▾",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    DropdownMenu(
                        expanded = modelMenuOpen,
                        onDismissRequest = { modelMenuOpen = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text("Heredado / sin modelo propio") },
                            onClick = {
                                modelMenuOpen = false
                                onSelectModel(null)
                            },
                        )
                        for (m in models) {
                            val id = m.canonicalId()
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text(
                                            text = m.name.ifBlank { m.id },
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.Medium,
                                        )
                                        Text(
                                            text = id,
                                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                },
                                onClick = {
                                    modelMenuOpen = false
                                    onSelectModel(id)
                                },
                            )
                        }
                    }
                }
                FilterChip(
                    selected = fastChecked,
                    enabled = !busy,
                    onClick = { onToggleFast(!fastChecked) },
                    shape = RpShapes.pill,
                    label = { Text("Fast") },
                )
            }

            // Clamped thinking level chips
            if (thinkingHint != null) {
                Text(
                    text = thinkingHint,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    for (level in supportedLevels) {
                        FilterChip(
                            selected = selectedThinking == level,
                            enabled = thinkingEnabled,
                            onClick = {
                                val next = if (selectedThinking == level) null else level
                                onSelectThinking(next)
                            },
                            shape = RpShapes.pill,
                            label = { Text(level) },
                        )
                    }
                }
            }

            expandedContent?.invoke()
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun IndividualAgentRouteRow(
    agentName: String,
    route: AgentRoute,
    models: List<AgentModelInfo>,
    supportedLevels: List<String>,
    busy: Boolean,
    onSelectModel: (String?) -> Unit,
    onSelectThinking: (String?) -> Unit,
    onToggleFast: (Boolean) -> Unit,
) {
    val monoFont = LocalRpMonoFontFamily.current
    var menuOpen by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = agentName,
                style = MaterialTheme.typography.labelMedium.copy(fontFamily = monoFont),
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Box {
                TextButton(enabled = !busy, onClick = { menuOpen = true }) {
                    Text(
                        text = "${route.model ?: "Heredado"} ▾",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text("Heredado") },
                        onClick = {
                            menuOpen = false
                            onSelectModel(null)
                        },
                    )
                    for (m in models) {
                        val id = m.canonicalId()
                        DropdownMenuItem(
                            text = { Text(m.name.ifBlank { id }) },
                            onClick = {
                                menuOpen = false
                                onSelectModel(id)
                            },
                        )
                    }
                }
            }
            FilterChip(
                selected = route.fast,
                enabled = !busy,
                onClick = { onToggleFast(!route.fast) },
                shape = RpShapes.pill,
                label = { Text("Fast") },
            )
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            for (level in supportedLevels) {
                FilterChip(
                    selected = route.thinking == level,
                    enabled = !busy,
                    onClick = { onSelectThinking(if (route.thinking == level) null else level) },
                    shape = RpShapes.pill,
                    label = { Text(level) },
                )
            }
        }
    }
}
