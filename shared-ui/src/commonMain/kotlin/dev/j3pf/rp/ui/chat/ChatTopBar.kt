package dev.j3pf.rp.ui.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import dev.j3pf.rp.protocol.AgentStatus
import dev.j3pf.rp.protocol.AgentSummary
import dev.j3pf.rp.protocol.formatCompactTokens
import dev.j3pf.rp.protocol.parseHerdrTabMeta
import dev.j3pf.rp.ui.components.StatusChip
import dev.j3pf.rp.ui.theme.LocalRpMonoFontFamily
import dev.j3pf.rp.ui.theme.rpSemantic
import dev.j3pf.rp.ui.theme.rpSurfaces
import dev.j3pf.rp.ui.util.agentTitle
import dev.j3pf.rp.ui.util.lastSegment

internal data class ChatHeaderTitleParts(
    val project: String?,
    val topic: String?,
    val fallback: String,
)

internal fun resolveChatHeaderTitle(
    rawTitle: String,
    folder: String,
): ChatHeaderTitleParts {
    val cleanRaw = rawTitle.trim()
    val cleanFolder = folder.trim()
    if (cleanFolder.isEmpty()) {
        return ChatHeaderTitleParts(project = null, topic = null, fallback = cleanRaw.ifEmpty { "Agente" })
    }
    if (cleanRaw == cleanFolder || cleanRaw.startsWith("$cleanFolder (") || cleanRaw == "[redacted]") {
        return ChatHeaderTitleParts(project = null, topic = null, fallback = cleanRaw)
    }
    if (cleanRaw.startsWith("$cleanFolder · ")) {
        val topic = cleanRaw.removePrefix("$cleanFolder · ").trim()
        return if (topic.isNotEmpty()) {
            ChatHeaderTitleParts(project = cleanFolder, topic = topic, fallback = cleanRaw)
        } else {
            ChatHeaderTitleParts(project = null, topic = null, fallback = cleanFolder)
        }
    }
    return ChatHeaderTitleParts(project = cleanFolder, topic = cleanRaw, fallback = "$cleanFolder · $cleanRaw")
}

@Immutable
data class ChatTopBarState(
    val agent: AgentSummary?,
    val sessionName: String?,
    val model: String?,
    val thinkingLevel: String?,
    val working: Boolean,
    val diffFileCount: Int,
    val chatFontScale: Float,
    val chatMessageSpacing: String,
    val muted: Boolean,
    val readOnly: Boolean,
    val searchQuery: String = "",
    val searchMatchCount: Int = 0,
    val activeSearchMatchIndex: Int = 0,
    val hideToolCalls: Boolean = false,
    val otherActiveAgents: List<AgentSummary> = emptyList(),
    val showQuickShortcuts: Boolean = false,
    val showBackButton: Boolean = true,
    val handsFreeVoice: Boolean = false,
    val isSpeaking: Boolean = false,
    val activeProfileName: String? = null,
)

@Immutable
data class ChatTopBarActions(
    val onBack: () -> Unit,
    val onOpenDiff: () -> Unit,
    val onFontScaleChange: (Float) -> Unit,
    val onMessageSpacingChange: (String) -> Unit,
    val onInfo: () -> Unit,
    val onToggleMute: () -> Unit,
    val onQuit: () -> Unit,
    val onForget: () -> Unit,
    val onSearchQueryChange: (String) -> Unit = {},
    val onPrevSearchMatch: (() -> Unit)? = null,
    val onNextSearchMatch: (() -> Unit)? = null,
    val onToggleHideToolCalls: () -> Unit = {},
    val onSendTerminalCommand: ((String) -> Unit)? = null,
    val onSwitchAgent: (String) -> Unit = {},
    val onToggleQuickShortcuts: (() -> Unit)? = null,
    val onOpenMultitaskSwitcher: (() -> Unit)? = null,
    val onDownloadFile: ((String) -> Unit)? = null,
    val onBrowseFiles: (() -> Unit)? = null,
    val onBrowseMemory: (() -> Unit)? = null,
    val onOpenGentleControl: (() -> Unit)? = null,
    val onOpenProfileQuickSwitch: (() -> Unit)? = null,
    val onOpenAgyControl: (() -> Unit)? = null,
    val onOpenModelPicker: (() -> Unit)? = null,
    val onToggleHandsFreeVoice: (() -> Unit)? = null,
    val onStopSpeaking: (() -> Unit)? = null,
    val onOpenLiveTerminal: (() -> Unit)? = null,
    val onOpenDevPort: ((Int) -> Unit)? = null,
    val onCleanWorktree: (() -> Unit)? = null,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatTopBar(
    state: ChatTopBarState,
    actions: ChatTopBarActions,
) {
    val agent = state.agent
    val sessionName = state.sessionName
    val model = state.model
    val thinkingLevel = state.thinkingLevel
    val working = state.working
    val diffFileCount = state.diffFileCount
    val chatFontScale = state.chatFontScale
    val chatMessageSpacing = state.chatMessageSpacing
    val muted = state.muted
    val readOnly = state.readOnly
    val searchQuery = state.searchQuery
    val hideToolCalls = state.hideToolCalls
    val otherActiveAgents = state.otherActiveAgents
    val showQuickShortcuts = state.showQuickShortcuts
    val onBack = actions.onBack
    val onOpenDiff = actions.onOpenDiff
    val onFontScaleChange = actions.onFontScaleChange
    val onMessageSpacingChange = actions.onMessageSpacingChange
    val onInfo = actions.onInfo
    val onToggleMute = actions.onToggleMute
    val onQuit = actions.onQuit
    val onForget = actions.onForget
    val onSearchQueryChange = actions.onSearchQueryChange
    val onToggleHideToolCalls = actions.onToggleHideToolCalls
    val onSendTerminalCommand = actions.onSendTerminalCommand
    val onSwitchAgent = actions.onSwitchAgent
    val onToggleQuickShortcuts = actions.onToggleQuickShortcuts
    val onOpenMultitaskSwitcher = actions.onOpenMultitaskSwitcher
    val onDownloadFile = actions.onDownloadFile
    val onBrowseFiles = actions.onBrowseFiles
    val onBrowseMemory = actions.onBrowseMemory
    val onOpenGentleControl = actions.onOpenGentleControl
    val onOpenProfileQuickSwitch = actions.onOpenProfileQuickSwitch
    val onOpenAgyControl = actions.onOpenAgyControl
    val onOpenModelPicker = actions.onOpenModelPicker
    val activeProfileName = state.activeProfileName
    val handsFreeVoice = state.handsFreeVoice
    val isSpeaking = state.isSpeaking
    val onToggleHandsFreeVoice = actions.onToggleHandsFreeVoice
    val onStopSpeaking = actions.onStopSpeaking
    val onOpenLiveTerminal = actions.onOpenLiveTerminal
    val onOpenDevPort = actions.onOpenDevPort
    val onCleanWorktree = actions.onCleanWorktree

    var showQuitDialog by remember { mutableStateOf(false) }
    var showCleanWorktreeDialog by remember { mutableStateOf(false) }
    var showDownloadFileDialog by remember { mutableStateOf(false) }
    var downloadFilePathInput by remember { mutableStateOf("") }
    var showSearchBar by remember { mutableStateOf(false) }
    var showTerminalBar by remember { mutableStateOf(false) }
    var showToolsSheet by remember { mutableStateOf(false) }
    val catalog =
        remember(agent?.launcher, agent?.model?.id, agent?.model?.provider) {
            SlashCommandCatalogs.resolve(agent)
        }
    val canPeekTerminal =
        !readOnly &&
            onSendTerminalCommand != null &&
            supportsQuickTerminalBar(agent)

    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val semantic = MaterialTheme.colorScheme.rpSemantic
    val monoFont = LocalRpMonoFontFamily.current
    val headerGlowColor =
        when {
            agent?.online != true -> MaterialTheme.colorScheme.outline
            agent.openPromptCount > 0 || agent.status == AgentStatus.WAITING_INPUT -> semantic.warning
            working || agent.status == AgentStatus.WORKING || agent.status == AgentStatus.COMPACTING -> semantic.working
            agent.status == AgentStatus.DONE -> semantic.success
            else -> MaterialTheme.colorScheme.primary
        }

    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.background)
                .drawBehind {
                    if (size.minDimension <= 0f) return@drawBehind
                    drawRect(
                        brush =
                            Brush.radialGradient(
                                colors =
                                    listOf(
                                        headerGlowColor.copy(alpha = 0.16f),
                                        headerGlowColor.copy(alpha = 0.04f),
                                        Color.Transparent,
                                    ),
                                center = Offset(size.width * 0.25f, 0f),
                                radius = (size.width * 0.85f).coerceAtLeast(1f),
                            ),
                    )
                },
    ) {
        TopAppBar(
            colors =
                TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Transparent,
                    scrolledContainerColor = Color.Transparent,
                ),
            windowInsets =
                androidx.compose.foundation.layout
                    .WindowInsets(0, 0, 0, 0),
            title = {
                val isRedacted = agent?.redacted == true
                val rawTitle =
                    if (isRedacted) {
                        "[redacted]"
                    } else {
                        agent?.let { agentTitle(it.sessionName, it.cwd, it.agentId) } ?: sessionName ?: "Agente"
                    }
                val folder = if (isRedacted) "" else agent?.cwd?.let { lastSegment(it) }.orEmpty()
                val headerParts = resolveChatHeaderTitle(rawTitle = rawTitle, folder = folder)
                val headerText =
                    if (headerParts.project != null && headerParts.topic != null) {
                        buildAnnotatedString {
                            withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)) {
                                append(headerParts.project)
                            }
                            withStyle(SpanStyle(fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurfaceVariant)) {
                                append(" · ${headerParts.topic}")
                            }
                        }
                    } else {
                        AnnotatedString(headerParts.fallback)
                    }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = headerText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    if (agent != null) {
                        val effectiveAgent =
                            if (working && agent.online && (agent.status == "idle" || agent.status == "done")) {
                                agent.copy(
                                    status = "working",
                                    herdr =
                                        agent.herdr?.copy(
                                            tabId =
                                                agent.herdr
                                                    ?.tabId
                                                    ?.replace("|done=1", "")
                                                    ?.replace("~done", ""),
                                        ),
                                )
                            } else {
                                agent
                            }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            StatusChip(effectiveAgent)
                            if (!readOnly && onOpenGentleControl != null && supportsGentleControl(agent)) {
                                val modeRaw =
                                    agent.gentleMode
                                        ?.trim()
                                        ?.lowercase()
                                        ?.takeIf { it.isNotBlank() && it != "unknown" }
                                val isElevated = modeRaw == "yolo" || modeRaw == "super-yolo"
                                val badgeLabel = modeRaw?.uppercase() ?: "GENTLE"
                                val warningAccent = MaterialTheme.colorScheme.rpSemantic.warning
                                Surface(
                                    shape = RoundedCornerShape(4.dp),
                                    color =
                                        if (isElevated) {
                                            warningAccent.copy(alpha = 0.22f)
                                        } else {
                                            MaterialTheme.colorScheme.secondaryContainer
                                        },
                                    modifier = Modifier.clickable { onOpenGentleControl() },
                                ) {
                                    Text(
                                        text = badgeLabel,
                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = monoFont,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
                                        color =
                                            if (isElevated) {
                                                warningAccent
                                            } else {
                                                MaterialTheme.colorScheme.onSecondaryContainer
                                            },
                                    )
                                }
                            }
                            if (!readOnly && onOpenProfileQuickSwitch != null && supportsGentleControl(agent)) {
                                val profileLabel =
                                    activeProfileName?.trim()?.takeIf { it.isNotEmpty() } ?: "Perfil"
                                Surface(
                                    shape = RoundedCornerShape(4.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
                                    modifier = Modifier.clickable { onOpenProfileQuickSwitch() },
                                ) {
                                    Text(
                                        text = "$profileLabel ▾",
                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = monoFont,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    )
                                }
                            }
                            val rawBranch = if (isRedacted) null else agent.gitBranch
                            val branchBadge = formatGitBranchBadge(rawBranch, diffFileCount)
                            if (branchBadge != null) {
                                val (branchLabel, hasChanges) = branchBadge
                                Surface(
                                    shape = RoundedCornerShape(4.dp),
                                    color =
                                        if (hasChanges) {
                                            MaterialTheme.colorScheme.tertiaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.surfaceVariant
                                        },
                                    modifier = Modifier.weight(1f, fill = false).clickable { onOpenDiff() },
                                ) {
                                    Text(
                                        branchLabel,
                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                                        color =
                                            if (hasChanges) {
                                                MaterialTheme.colorScheme.onTertiaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            if (!isRedacted &&
                                dev.j3pf.rp.protocol
                                    .isManagedWorktreePath(agent.cwd)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(4.dp),
                                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                                ) {
                                    Text(
                                        text = "wt",
                                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = monoFont,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        softWrap = false,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    )
                                }
                            }
                            val tabMeta = parseHerdrTabMeta(agent.herdr?.tabId)
                            val hasCtxTelemetry =
                                (agent.contextPercent ?: tabMeta.contextPercent) != null ||
                                    (agent.contextTokens ?: tabMeta.contextTokens) != null
                            val activeTaskText =
                                if (working && !isRedacted && agent.todoTotal <= 0 && branchBadge == null) {
                                    agent.activeTask?.takeIf { it.isNotBlank() }
                                } else {
                                    null
                                }
                            val modelText = if (!hasCtxTelemetry) (model ?: agent.model?.label)?.takeIf { it.isNotBlank() } else null
                            val thinkingText = if (!hasCtxTelemetry) thinkingLevel?.takeIf { it.isNotBlank() } else null
                            val canPickModelFromSubtitle =
                                !hasCtxTelemetry && !readOnly && onOpenModelPicker != null && supportsModelPicker(agent)
                            val subtitle =
                                listOfNotNull(
                                    activeTaskText,
                                    modelText?.let { if (canPickModelFromSubtitle) "$it ▾" else it },
                                    thinkingText,
                                ).joinToString(" · ")
                            if (subtitle.isNotBlank()) {
                                Text(
                                    subtitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color =
                                        if (canPickModelFromSubtitle && modelText != null) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier =
                                        Modifier
                                            .weight(1f, fill = false)
                                            .then(
                                                if (canPickModelFromSubtitle) {
                                                    Modifier.clickable { onOpenModelPicker() }
                                                } else {
                                                    Modifier
                                                },
                                            ),
                                )
                            } else if (canPickModelFromSubtitle) {
                                Text(
                                    text = "Modelo ▾",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    modifier = Modifier.clickable { onOpenModelPicker() },
                                )
                            }
                        }
                    }
                }
            },
            navigationIcon = {
                if (state.showBackButton) {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Atrás") }
                }
            },
            actions = {
                if (shouldShowVoiceHeaderAction(onToggleHandsFreeVoice != null, handsFreeVoice, isSpeaking)) {
                    IconButton(
                        onClick = {
                            if (isSpeaking && onStopSpeaking != null) {
                                onStopSpeaking()
                            } else {
                                onToggleHandsFreeVoice?.invoke()
                            }
                        },
                    ) {
                        if (isSpeaking) {
                            SpeakingWaveBars(
                                color = MaterialTheme.colorScheme.tertiary,
                                maxHeight = 16.dp,
                                modifier = Modifier.semantics { contentDescription = "Detener lectura en voz alta" },
                            )
                        } else {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                                contentDescription = "Desactivar modo manos libres (voz)",
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
                if (onOpenMultitaskSwitcher != null) {
                    IconButton(onClick = onOpenMultitaskSwitcher) {
                        Icon(
                            Icons.Filled.GridView,
                            contentDescription = "Multitask (2×2)",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                IconButton(onClick = { showToolsSheet = true }) {
                    Icon(
                        Icons.Filled.MoreVert,
                        contentDescription = "Herramientas del chat",
                        tint =
                            if (showSearchBar || searchQuery.isNotBlank() || hideToolCalls) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                    )
                }
            },
        )

        val topBarMeta = parseHerdrTabMeta(agent?.herdr?.tabId)
        val topBarCtxPct = agent?.contextPercent ?: topBarMeta.contextPercent
        val topBarCtxTokens = agent?.contextTokens ?: topBarMeta.contextTokens
        val topBarCtxWindow = agent?.contextWindow ?: topBarMeta.contextWindow
        val topBarModelText = (model ?: agent?.model?.label)?.takeIf { it.isNotBlank() && it != "default" }
        val topBarThinking = thinkingLevel?.takeIf { it.isNotBlank() }
        val hasTelemetryRow = topBarCtxPct != null || topBarCtxTokens != null
        if (hasTelemetryRow) {
            val pct = (topBarCtxPct ?: 0).coerceIn(0, 100)
            val barColor =
                when {
                    pct >= 85 -> semantic.danger
                    pct >= 60 -> semantic.warning
                    working -> semantic.working
                    else -> semantic.success
                }
            Surface(
                color = surfaces.idleCard,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .clickable { showToolsSheet = true },
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    HorizontalDivider(color = surfaces.hairline)
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val launcherTag = agent?.launcher?.takeIf { it.isNotBlank() }
                        val canPickModelFromBar = !readOnly && onOpenModelPicker != null && supportsModelPicker(agent)
                        val leftLabel =
                            buildString {
                                if (topBarModelText != null) {
                                    append("✦ ")
                                    append(topBarModelText)
                                    if (topBarThinking != null) {
                                        append(" · ")
                                        append(topBarThinking)
                                    }
                                    if (canPickModelFromBar) append(" ▾")
                                } else if (launcherTag != null) {
                                    append("✦ ")
                                    append(launcherTag)
                                    if (canPickModelFromBar) append(" ▾")
                                }
                            }
                        Text(
                            text = leftLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color =
                                if (canPickModelFromBar) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier =
                                Modifier
                                    .weight(1f, fill = false)
                                    .then(
                                        if (canPickModelFromBar) {
                                            Modifier.clickable { onOpenModelPicker() }
                                        } else {
                                            Modifier
                                        },
                                    ),
                        )
                        if (topBarCtxPct != null || topBarCtxTokens != null) {
                            Spacer(modifier = Modifier.width(8.dp))
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                val tokensLabel =
                                    when {
                                        topBarCtxTokens != null && topBarCtxWindow != null ->
                                            "${formatCompactTokens(topBarCtxTokens)} / ${formatCompactTokens(topBarCtxWindow)}"
                                        topBarCtxTokens != null -> formatCompactTokens(topBarCtxTokens)
                                        else -> "Contexto"
                                    }
                                Text(
                                    text = tokensLabel,
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                                if (topBarCtxPct != null) {
                                    Text(
                                        text = "$topBarCtxPct%",
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                                        color = barColor,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                    if (topBarCtxPct != null && topBarCtxPct > 0) {
                        LinearProgressIndicator(
                            progress = { pct / 100f },
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .height(1.5.dp),
                            color = barColor.copy(alpha = 0.85f),
                            trackColor = surfaces.hairline,
                        )
                    } else {
                        HorizontalDivider(color = surfaces.hairline)
                    }
                }
            }
        } else {
            HorizontalDivider(color = surfaces.hairline)
        }

        val liveDevPorts =
            if (agent?.online == true && !agent.redacted) {
                agent.devPorts
            } else {
                emptyList()
            }
        if (liveDevPorts.isNotEmpty()) {
            val portsScroll = rememberScrollState()
            val clipboard = LocalClipboardManager.current
            val uriHandler = LocalUriHandler.current
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(portsScroll)
                            .padding(horizontal = 12.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Puertos:",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    liveDevPorts.forEach { devPort ->
                        var portMenuExpanded by remember(devPort.port) { mutableStateOf(false) }
                        val localUrl = devPortLocalUrl(devPort.port)
                        Box {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.85f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.40f)),
                                modifier =
                                    Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .clickable { portMenuExpanded = true },
                            ) {
                                Text(
                                    text = "🌐 ${formatDevPortChipLabel(devPort)}",
                                    style =
                                        MaterialTheme.typography.labelSmall.copy(
                                            fontFamily = monoFont,
                                            fontWeight = FontWeight.Medium,
                                        ),
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                )
                            }
                            DropdownMenu(
                                expanded = portMenuExpanded,
                                onDismissRequest = { portMenuExpanded = false },
                            ) {
                                if (onOpenDevPort != null) {
                                    DropdownMenuItem(
                                        text = { Text("Abrir preview remoto (túnel)") },
                                        onClick = {
                                            portMenuExpanded = false
                                            onOpenDevPort(devPort.port)
                                        },
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text("Copiar $localUrl") },
                                    onClick = {
                                        portMenuExpanded = false
                                        clipboard.setText(AnnotatedString(localUrl))
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("Abrir $localUrl") },
                                    onClick = {
                                        portMenuExpanded = false
                                        runCatching { uriHandler.openUri(localUrl) }
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }

        if (otherActiveAgents.isNotEmpty()) {
            val activeScroll = rememberScrollState()
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(activeScroll)
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Activos:",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    otherActiveAgents.forEach { sibling ->
                        val isWaiting = sibling.status == AgentStatus.WAITING_INPUT
                        val siblingTitle =
                            if (sibling.redacted) {
                                "[redacted]"
                            } else {
                                agentTitle(sibling.sessionName, sibling.cwd, sibling.agentId)
                            }
                        val badgePrefix = if (isWaiting) "⏳ " else "● "
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color =
                                if (isWaiting) {
                                    MaterialTheme.colorScheme.tertiaryContainer
                                } else {
                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.75f)
                                },
                            border =
                                BorderStroke(
                                    1.dp,
                                    if (isWaiting) {
                                        MaterialTheme.colorScheme.tertiary
                                    } else {
                                        MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                                    },
                                ),
                            modifier =
                                Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable { onSwitchAgent(sibling.agentId) },
                        ) {
                            Text(
                                text = "$badgePrefix$siblingTitle",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                                color =
                                    if (isWaiting) {
                                        MaterialTheme.colorScheme.onTertiaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
            }
        }

        if (showSearchBar || searchQuery.isNotBlank() || hideToolCalls) {
            Surface(
                color = surfaces.idleCard,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (showSearchBar || searchQuery.isNotBlank()) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = surfaces.elevatedDeck,
                                border = BorderStroke(1.dp, surfaces.hairline),
                                modifier =
                                    Modifier
                                        .weight(1f)
                                        .heightIn(min = 38.dp),
                            ) {
                                Row(
                                    modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Search,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Box(
                                        modifier = Modifier.weight(1f),
                                        contentAlignment = Alignment.CenterStart,
                                    ) {
                                        BasicTextField(
                                            value = searchQuery,
                                            onValueChange = onSearchQueryChange,
                                            singleLine = true,
                                            textStyle =
                                                MaterialTheme.typography.bodySmall.copy(
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                ),
                                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                            modifier = Modifier.fillMaxWidth(),
                                            decorationBox = { innerTextField ->
                                                if (searchQuery.isEmpty()) {
                                                    Text(
                                                        text = "Buscar en este chat…",
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                }
                                                innerTextField()
                                            },
                                        )
                                    }
                                    if (searchQuery.isNotEmpty()) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            if (actions.onPrevSearchMatch != null && actions.onNextSearchMatch != null) {
                                                val countText =
                                                    if (state.searchMatchCount == 0) {
                                                        "0/0"
                                                    } else {
                                                        "${state.activeSearchMatchIndex + 1}/${state.searchMatchCount}"
                                                    }
                                                Text(
                                                    text = countText,
                                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                                                    color =
                                                        if (state.searchMatchCount == 0) {
                                                            MaterialTheme.colorScheme.error
                                                        } else {
                                                            MaterialTheme.colorScheme.onSurfaceVariant
                                                        },
                                                    modifier = Modifier.padding(end = 2.dp),
                                                )
                                                IconButton(
                                                    onClick = actions.onPrevSearchMatch,
                                                    enabled = state.searchMatchCount > 0,
                                                    modifier = Modifier.size(28.dp),
                                                ) {
                                                    Icon(
                                                        Icons.Filled.KeyboardArrowUp,
                                                        contentDescription = "Coincidencia anterior",
                                                        modifier = Modifier.size(18.dp),
                                                    )
                                                }
                                                IconButton(
                                                    onClick = actions.onNextSearchMatch,
                                                    enabled = state.searchMatchCount > 0,
                                                    modifier = Modifier.size(28.dp),
                                                ) {
                                                    Icon(
                                                        Icons.Filled.KeyboardArrowDown,
                                                        contentDescription = "Siguiente coincidencia",
                                                        modifier = Modifier.size(18.dp),
                                                    )
                                                }
                                            }
                                            IconButton(
                                                onClick = { onSearchQueryChange("") },
                                                modifier = Modifier.size(28.dp),
                                            ) {
                                                Icon(Icons.Filled.Close, "Limpiar búsqueda", modifier = Modifier.size(16.dp))
                                            }
                                        }
                                    } else {
                                        IconButton(
                                            onClick = { showSearchBar = false },
                                            modifier = Modifier.size(28.dp),
                                        ) {
                                            Icon(Icons.Filled.Close, "Cerrar búsqueda", modifier = Modifier.size(16.dp))
                                        }
                                    }
                                }
                            }
                        }
                        FilterChip(
                            selected = hideToolCalls,
                            onClick = onToggleHideToolCalls,
                            label = { Text("Solo mensajes", style = MaterialTheme.typography.labelSmall) },
                            shape = RoundedCornerShape(999.dp),
                        )
                    }
                    HorizontalDivider(color = surfaces.hairline)
                }
            }
        }

        if (showTerminalBar && canPeekTerminal) {
            val termScroll = rememberScrollState()
            Surface(
                color = surfaces.idleCard,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .horizontalScroll(termScroll)
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TERMINAL_QUICK_ACTIONS.forEach { action ->
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color =
                                    if (action.isDestructive) {
                                        semantic.danger.copy(alpha = 0.14f)
                                    } else {
                                        surfaces.elevatedDeck
                                    },
                                border =
                                    BorderStroke(
                                        1.dp,
                                        if (action.isDestructive) {
                                            semantic.danger.copy(alpha = 0.42f)
                                        } else {
                                            surfaces.hairline
                                        },
                                    ),
                                modifier =
                                    Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .clickable { onSendTerminalCommand(action.command) },
                            ) {
                                Text(
                                    text = action.label,
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                                    color =
                                        if (action.isDestructive) {
                                            semantic.danger
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        },
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                )
                            }
                        }
                        IconButton(
                            onClick = { showTerminalBar = false },
                            modifier = Modifier.size(28.dp),
                        ) {
                            Icon(Icons.Filled.Close, "Cerrar barra de terminal", modifier = Modifier.size(16.dp))
                        }
                    }
                    HorizontalDivider(color = surfaces.hairline)
                }
            }
        }
    }

    if (showToolsSheet) {
        ChatToolsSheet(
            agent = agent,
            readOnly = readOnly,
            diffFileCount = diffFileCount,
            handsFreeVoice = handsFreeVoice,
            hideToolCalls = hideToolCalls,
            showQuickShortcuts = showQuickShortcuts,
            hasQuickShortcuts = catalog.quickShortcuts.isNotEmpty(),
            muted = muted,
            chatFontScale = chatFontScale,
            chatMessageSpacing = chatMessageSpacing,
            hasBrowseFiles = onBrowseFiles != null,
            hasLiveTerminal = onOpenLiveTerminal != null,
            hasBrowseMemory = onBrowseMemory != null,
            hasGentleControl = onOpenGentleControl != null,
            hasDownloadFile = onDownloadFile != null,
            canPeekTerminal = canPeekTerminal,
            hasCleanWorktree = onCleanWorktree != null,
            hasModelPicker = onOpenModelPicker != null,
            hasAgyControl = onOpenAgyControl != null,
            hasHandsFreeVoice = onToggleHandsFreeVoice != null,
            hasToggleQuickShortcuts = onToggleQuickShortcuts != null,
            onDismiss = { showToolsSheet = false },
            onAction = { actionId ->
                when (actionId) {
                    ChatToolActionId.DIFF -> onOpenDiff()
                    ChatToolActionId.FILES -> onBrowseFiles?.invoke()
                    ChatToolActionId.LIVE_TERMINAL -> onOpenLiveTerminal?.invoke()
                    ChatToolActionId.MEMORY -> onBrowseMemory?.invoke()
                    ChatToolActionId.GENTLE_CONTROL -> onOpenGentleControl?.invoke()
                    ChatToolActionId.AGY_CONTROL -> onOpenAgyControl?.invoke()
                    ChatToolActionId.MODEL_PICKER -> onOpenModelPicker?.invoke()
                    ChatToolActionId.SEARCH -> {
                        showSearchBar = !showSearchBar
                        if (!showSearchBar && searchQuery.isNotEmpty()) {
                            onSearchQueryChange("")
                        }
                    }
                    ChatToolActionId.DOWNLOAD -> showDownloadFileDialog = true
                    ChatToolActionId.SNAPSHOT_TERM -> {
                        showTerminalBar = true
                        onSendTerminalCommand?.invoke("/term")
                    }
                    ChatToolActionId.CLEAN_WORKTREE -> showCleanWorktreeDialog = true
                    ChatToolActionId.INFO -> onInfo()
                }
            },
            onToggleHandsFreeVoice = { onToggleHandsFreeVoice?.invoke() },
            onToggleHideToolCalls = onToggleHideToolCalls,
            onToggleQuickShortcuts = { onToggleQuickShortcuts?.invoke() },
            onToggleMute = onToggleMute,
            onFontScaleChange = onFontScaleChange,
            onMessageSpacingChange = onMessageSpacingChange,
            onRequestQuit = { showQuitDialog = true },
            onForget = onForget,
        )
    }

    if (showQuitDialog) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showQuitDialog = false },
            title = { Text("Cerrar sesión de Pi") },
            text = { Text("¿Deseas enviar /quit al agente para cerrar su proceso en la terminal de la PC?") },
            confirmButton = {
                TextButton(onClick = {
                    showQuitDialog = false
                    onQuit()
                }) {
                    Text("Cerrar agente", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showQuitDialog = false }) { Text("Cancelar") }
            },
        )
    }

    if (showCleanWorktreeDialog && onCleanWorktree != null) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showCleanWorktreeDialog = false },
            title = { Text("Limpiar worktree") },
            text = {
                Text(
                    "¿Eliminar el worktree aislado de este agente en la PC? Si tiene cambios sin commitear, RemotePi lo conservará.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showCleanWorktreeDialog = false
                    onCleanWorktree()
                }) {
                    Text("Eliminar", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showCleanWorktreeDialog = false }) { Text("Cancelar") }
            },
        )
    }

    if (showDownloadFileDialog && onDownloadFile != null) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showDownloadFileDialog = false },
            title = { Text("Descargar archivo de la PC") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Ruta relativa al proyecto del agente (máx. 25 MiB; los archivos de secretos están bloqueados).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = downloadFilePathInput,
                        onValueChange = { downloadFilePathInput = it },
                        placeholder = { Text("ej. dist/report.pdf") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = downloadFilePathInput.trim().isNotEmpty(),
                    onClick = {
                        val requested = downloadFilePathInput.trim()
                        showDownloadFileDialog = false
                        downloadFilePathInput = ""
                        onDownloadFile(requested)
                    },
                ) {
                    Text("Descargar")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDownloadFileDialog = false }) { Text("Cancelar") }
            },
        )
    }
}
