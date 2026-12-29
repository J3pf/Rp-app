package dev.j3pf.rp.ui.shared

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.j3pf.rp.data.net.ConnState
import dev.j3pf.rp.protocol.AgentStatus
import dev.j3pf.rp.protocol.ArchivedAgentSummary
import dev.j3pf.rp.protocol.AttachmentRef
import dev.j3pf.rp.protocol.Delivery
import dev.j3pf.rp.protocol.HostFileEntry
import dev.j3pf.rp.protocol.isManagedWorktreePath
import dev.j3pf.rp.protocol.parseHerdrTabMeta
import dev.j3pf.rp.ui.agents.AgentsContent
import dev.j3pf.rp.ui.agents.AgentsUiState
import dev.j3pf.rp.ui.agents.GentleServerSheet
import dev.j3pf.rp.ui.agents.indexOpenPromptsByAgent
import dev.j3pf.rp.ui.chat.AgyControlSheet
import dev.j3pf.rp.ui.chat.AutoDeliveryBanner
import dev.j3pf.rp.ui.chat.ChatComposer
import dev.j3pf.rp.ui.chat.ChatComposerActions
import dev.j3pf.rp.ui.chat.ChatComposerState
import dev.j3pf.rp.ui.chat.ChatTopBar
import dev.j3pf.rp.ui.chat.ChatTopBarActions
import dev.j3pf.rp.ui.chat.ChatTopBarState
import dev.j3pf.rp.ui.chat.DeliveryChoice
import dev.j3pf.rp.ui.chat.FileBrowserSheet
import dev.j3pf.rp.ui.chat.FileViewerSheet
import dev.j3pf.rp.ui.chat.GentleControlSheet
import dev.j3pf.rp.ui.chat.HandsFreeControlBar
import dev.j3pf.rp.ui.chat.HandsFreeVoiceEffect
import dev.j3pf.rp.ui.chat.ImagePreviewCropDialog
import dev.j3pf.rp.ui.chat.InfoDialog
import dev.j3pf.rp.ui.chat.LiveTerminalSheet
import dev.j3pf.rp.ui.chat.LocalGentleUiActionHandler
import dev.j3pf.rp.ui.chat.MemoryBrowserSheet
import dev.j3pf.rp.ui.chat.MessageList
import dev.j3pf.rp.ui.chat.MessageQueueHelper
import dev.j3pf.rp.ui.chat.ModelPickerSheet
import dev.j3pf.rp.ui.chat.MultitaskGroupingMode
import dev.j3pf.rp.ui.chat.MultitaskSwitcherOverlay
import dev.j3pf.rp.ui.chat.ProfileQuickSwitchSheet
import dev.j3pf.rp.ui.chat.PromptSnippetsSheet
import dev.j3pf.rp.ui.chat.TodoBanner
import dev.j3pf.rp.ui.chat.applyAtMention
import dev.j3pf.rp.ui.chat.decodeChatImageBitmap
import dev.j3pf.rp.ui.chat.extractAtMentionQuery
import dev.j3pf.rp.ui.chat.nextHandsFreeSpeechRate
import dev.j3pf.rp.ui.chat.rememberPlatformTtsSpeaker
import dev.j3pf.rp.ui.chat.resolveLiveTerminalTarget
import dev.j3pf.rp.ui.chat.supportsAgyControl
import dev.j3pf.rp.ui.chat.supportsGentleControl
import dev.j3pf.rp.ui.chat.supportsModelPicker
import dev.j3pf.rp.ui.components.ConnectionBanner
import dev.j3pf.rp.ui.components.ConnectionComposerHint
import dev.j3pf.rp.ui.components.LocalFileLinkHandler
import dev.j3pf.rp.ui.components.ParsedFileLink
import dev.j3pf.rp.ui.components.SyncingBanner
import dev.j3pf.rp.ui.diff.DiffSheet
import dev.j3pf.rp.ui.mesh.MeshScreenContent
import dev.j3pf.rp.ui.nav.AboutRoute
import dev.j3pf.rp.ui.nav.AddMachineRoute
import dev.j3pf.rp.ui.nav.AgentsRoute
import dev.j3pf.rp.ui.nav.AppBottomBar
import dev.j3pf.rp.ui.nav.AppNavigationRail
import dev.j3pf.rp.ui.nav.AppTab
import dev.j3pf.rp.ui.nav.ArchivedAgentsRoute
import dev.j3pf.rp.ui.nav.BatteryRoute
import dev.j3pf.rp.ui.nav.ChatRoute
import dev.j3pf.rp.ui.nav.DevicesRoute
import dev.j3pf.rp.ui.nav.LockScreen
import dev.j3pf.rp.ui.nav.MASTER_LIST_WIDTH_DP
import dev.j3pf.rp.ui.nav.MachinesRoute
import dev.j3pf.rp.ui.nav.MasterDetailEmptyPane
import dev.j3pf.rp.ui.nav.MasterDetailTransition
import dev.j3pf.rp.ui.nav.MeshRoute
import dev.j3pf.rp.ui.nav.NewAgentRoute
import dev.j3pf.rp.ui.nav.NotificationSettingsRoute
import dev.j3pf.rp.ui.nav.OnboardingRoute
import dev.j3pf.rp.ui.nav.PairRoute
import dev.j3pf.rp.ui.nav.PendingRoute
import dev.j3pf.rp.ui.nav.ScanRoute
import dev.j3pf.rp.ui.nav.SecuritySettingsRoute
import dev.j3pf.rp.ui.nav.SettingsRoute
import dev.j3pf.rp.ui.nav.isMasterDetailWidth
import dev.j3pf.rp.ui.nav.resolveMasterDetailTransition
import dev.j3pf.rp.ui.newagent.HerdrPlacementSection
import dev.j3pf.rp.ui.newagent.NewAgentContent
import dev.j3pf.rp.ui.newagent.NewAgentUi
import dev.j3pf.rp.ui.onboarding.OnboardingContent
import dev.j3pf.rp.ui.onboarding.PairContent
import dev.j3pf.rp.ui.onboarding.QrScannerView
import dev.j3pf.rp.ui.pending.PendingContent
import dev.j3pf.rp.ui.pending.PendingUiState
import dev.j3pf.rp.ui.promptsheet.PromptContent
import dev.j3pf.rp.ui.promptsheet.PromptSheetChrome
import dev.j3pf.rp.ui.settings.AboutContent
import dev.j3pf.rp.ui.settings.AddMachineContent
import dev.j3pf.rp.ui.settings.BatteryContent
import dev.j3pf.rp.ui.settings.DevicesContent
import dev.j3pf.rp.ui.settings.HealthState
import dev.j3pf.rp.ui.settings.MachinesContent
import dev.j3pf.rp.ui.settings.NotificationSettingsContent
import dev.j3pf.rp.ui.settings.SecurityContent
import dev.j3pf.rp.ui.settings.SettingsContent
import dev.j3pf.rp.ui.settings.SettingsUiState
import dev.j3pf.rp.ui.theme.LocalReducedMotion
import dev.j3pf.rp.ui.theme.RpTheme
import dev.j3pf.rp.ui.theme.rememberIsReducedMotion
import dev.j3pf.rp.ui.theme.resolveThemeChoice
import dev.j3pf.rp.ui.theme.rpSurfaces
import dev.j3pf.rp.ui.util.agentTitle
import dev.j3pf.rp.ui.util.relativeTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun RemotePiApp(controller: SharedAppController? = null) {
    val scope = rememberCoroutineScope()
    val ownsController = controller == null
    val appController = controller ?: remember(scope) { createPlatformAppController(scope) }
    if (ownsController) {
        DisposableEffect(appController) {
            onDispose { appController.dispose() }
        }
    }

    val route by appController.currentRoute.collectAsState()
    val themeChoiceFlow =
        remember(appController) {
            combine(
                appController.settings,
                appController.machines,
                appController.agents,
            ) { s, machines, agents ->
                resolveThemeChoice(s.appTheme, machines, agents)
            }.distinctUntilChanged()
        }
    val themeChoice by themeChoiceFlow.collectAsState(
        initial =
            resolveThemeChoice(
                appController.settings.value.appTheme,
                appController.machines.value,
                appController.agents.value,
            ),
    )
    val lockedFlow =
        remember(appController) {
            combine(
                appController.settings,
                appController.isAppLocked,
                appController.settingsUiState,
            ) { s, isLocked, st ->
                s.appLock && isLocked && st.session != null
            }.distinctUntilChanged()
        }
    val initialLocked =
        appController.settings.value.appLock &&
            appController.isAppLocked.value &&
            appController.secrets.current() != null
    val locked by lockedFlow.collectAsState(initial = initialLocked)

    val snackbarHostState = remember { SnackbarHostState() }
    ActionSnackbarEffect(appController = appController, snackbarHostState = snackbarHostState)

    val reducedMotion = rememberIsReducedMotion()

    LaunchedEffect(locked) {
        if (locked) {
            appController.unlockApp()
        }
    }

    CompositionLocalProvider(LocalReducedMotion provides reducedMotion) {
        RpTheme(themeChoice = themeChoice) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.background,
            ) {
                BoxWithConstraints(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .statusBarsPadding(),
                ) {
                    val isExpanded = isMasterDetailWidth(maxWidth.value)
                    var wasExpanded by rememberSaveable { mutableStateOf(isExpanded) }
                    var selectedSplitAgentId by rememberSaveable { mutableStateOf<String?>(null) }
                    var selectedSplitReadOnly by rememberSaveable { mutableStateOf(false) }
                    val session by appController.secrets.session.collectAsState()
                    val sessionKey = session?.let { "${it.relayId}:${it.deviceId}" }
                    var lastSessionKey by rememberSaveable { mutableStateOf(sessionKey) }

                    LaunchedEffect(sessionKey) {
                        if (sessionKey == null || sessionKey != lastSessionKey) {
                            selectedSplitAgentId = null
                            selectedSplitReadOnly = false
                        }
                        lastSessionKey = sessionKey
                    }

                    LaunchedEffect(route, isExpanded) {
                        val currentRoute = route
                        if (currentRoute is OnboardingRoute || currentRoute is PairRoute) {
                            selectedSplitAgentId = null
                            selectedSplitReadOnly = false
                        }
                        val transition =
                            resolveMasterDetailTransition(
                                wasExpanded = wasExpanded,
                                isExpanded = isExpanded,
                                isOnAgentsRoute = currentRoute is AgentsRoute,
                                chatRoute = currentRoute as? ChatRoute,
                                selectedSplitAgentId = selectedSplitAgentId,
                                selectedSplitReadOnly = selectedSplitReadOnly,
                            )
                        wasExpanded = isExpanded
                        when (transition) {
                            is MasterDetailTransition.EnterSplit -> {
                                selectedSplitAgentId = transition.agentId
                                selectedSplitReadOnly = transition.readOnly
                                appController.selectTab(AppTab.AGENTS)
                            }

                            is MasterDetailTransition.ExitSplitToChat -> {
                                appController.navigateTo(ChatRoute(transition.agentId, readOnly = transition.readOnly))
                            }

                            MasterDetailTransition.None -> {
                                if (currentRoute is ChatRoute) {
                                    selectedSplitAgentId = currentRoute.agentId
                                    selectedSplitReadOnly = currentRoute.readOnly
                                }
                            }
                        }
                    }

                    if (locked) {
                        val appLockMessage by appController.appLockMessage.collectAsState()
                        LockScreen(
                            onUnlock = appController::unlockApp,
                            message = appLockMessage,
                        )
                    } else {
                        when (val current = route) {
                            is OnboardingRoute -> {
                                OnboardingContent(
                                    onStart = { appController.navigateTo(PairRoute()) },
                                )
                            }

                            is PairRoute -> {
                                val pairState by appController.pairState.collectAsState()
                                PairContent(
                                    state = pairState,
                                    initialUrl = current.url,
                                    initialCode = current.code,
                                    onScan = { appController.navigateTo(ScanRoute) },
                                    onPair = { url, code ->
                                        appController.pair(url, code, current.endpointKind, current.fingerprint)
                                    },
                                    onClearError = appController::clearPairError,
                                    endpointKind = current.endpointKind,
                                    fingerprint = current.fingerprint,
                                )
                            }

                            is ScanRoute -> {
                                QrScannerView(
                                    onResult = appController::onQrScanned,
                                    onCancel = { appController.navigateBack() },
                                )
                            }

                            is ChatRoute -> {
                                if (isExpanded) {
                                    SharedExpandedTabShell(
                                        selectedTab = AppTab.AGENTS,
                                        selectedAgentId = current.agentId,
                                        selectedReadOnly = current.readOnly,
                                        onSelectAgent = { id, readOnly ->
                                            selectedSplitAgentId = id
                                            selectedSplitReadOnly = readOnly
                                            appController.selectTab(AppTab.AGENTS)
                                        },
                                        appController = appController,
                                        snackbarHostState = snackbarHostState,
                                    )
                                } else {
                                    SharedChatScreen(
                                        agentId = current.agentId,
                                        readOnly = current.readOnly,
                                        appController = appController,
                                        snackbarHostState = snackbarHostState,
                                    )
                                }
                            }

                            is ArchivedAgentsRoute -> {
                                val archivedAgents by appController.archivedAgents.collectAsState()
                                val archivedLoading by appController.archivedLoading.collectAsState()
                                val archivedError by appController.archivedError.collectAsState()
                                val archivedNextBefore by appController.archivedNextBefore.collectAsState()
                                SharedArchivedScreen(
                                    agents = archivedAgents,
                                    loading = archivedLoading,
                                    error = archivedError,
                                    nextBefore = archivedNextBefore,
                                    onBack = { appController.navigateBack() },
                                    onOpenChat = { id -> appController.navigateTo(ChatRoute(id, readOnly = true)) },
                                    onPurge = appController::purgeArchived,
                                    onRetry = { appController.loadArchived() },
                                    onLoadMore = appController::loadMoreArchived,
                                )
                            }

                            is NewAgentRoute -> {
                                val newAgentUi by appController.newAgentUiState.collectAsState(initial = NewAgentUi())
                                val canGoUp =
                                    remember(newAgentUi.form.path, newAgentUi.host) {
                                        val p = newAgentUi.form.path.trimEnd('/', '\\')
                                        val roots = newAgentUi.host?.roots.orEmpty()
                                        p.isNotBlank() &&
                                            roots.none { it.trimEnd('/', '\\') == p } &&
                                            (p.contains('/') || p.contains('\\'))
                                    }
                                NewAgentContent(
                                    ui = newAgentUi,
                                    onBack = { appController.navigateBack() },
                                    onPickMachine = appController::pickNewAgentMachine,
                                    onOpenDir = appController::openNewAgentDir,
                                    onEnterDir = appController::enterNewAgentSubDir,
                                    onUpDir = appController::upNewAgentDir,
                                    canGoUp = canGoUp,
                                    onSetLauncher = { l ->
                                        val isAgy =
                                            l.equals("agy", ignoreCase = true) ||
                                                l.equals("antigravity", ignoreCase = true)
                                        appController.updateNewAgentForm {
                                            it.copy(
                                                launcher = l,
                                                backend = if (!isAgy && it.backend == "acp") null else it.backend,
                                            )
                                        }
                                        if (isAgy) appController.loadNewAgentAgyCatalog()
                                    },
                                    onSetBackend = { b -> appController.updateNewAgentForm { it.copy(backend = b) } },
                                    onSetName = { n -> appController.updateNewAgentForm { it.copy(name = n) } },
                                    onSetPrompt = { p -> appController.updateNewAgentForm { it.copy(initialPrompt = p) } },
                                    onCreate = appController::createNewAgent,
                                    onSetContinueLast = { on ->
                                        appController.updateNewAgentForm {
                                            it.copy(
                                                continueLast = on,
                                                useWorktree = if (on) false else it.useWorktree,
                                            )
                                        }
                                    },
                                    onSetUseWorktree = { on ->
                                        appController.updateNewAgentForm {
                                            it.copy(
                                                useWorktree = on,
                                                continueLast = if (on) false else it.continueLast,
                                                agyResumeConversationId = if (on) null else it.agyResumeConversationId,
                                            )
                                        }
                                    },
                                    onSetWorktreeBranch = { b -> appController.updateNewAgentForm { it.copy(worktreeBranch = b) } },
                                    onSetWorktreeBaseRef = { r -> appController.updateNewAgentForm { it.copy(worktreeBaseRef = r) } },
                                    onSetAgyModel = { m -> appController.updateNewAgentForm { it.copy(agyModel = m) } },
                                    onSetAgyEffort = { e -> appController.updateNewAgentForm { it.copy(agyEffort = e) } },
                                    onSetAgyMode = { m -> appController.updateNewAgentForm { it.copy(agyMode = m) } },
                                    onSetAgySandbox = { on -> appController.updateNewAgentForm { it.copy(agySandbox = on) } },
                                    onSetAgyAgent = { a -> appController.updateNewAgentForm { it.copy(agyAgent = a) } },
                                    onSetAgyResumeConversation = { cid ->
                                        appController.updateNewAgentForm {
                                            it.copy(
                                                agyResumeConversationId = cid,
                                                continueLast = if (cid != null) false else it.continueLast,
                                                useWorktree = if (cid != null) false else it.useWorktree,
                                            )
                                        }
                                    },
                                    onRefreshAgyCatalog = { appController.loadNewAgentAgyCatalog(refresh = true) },
                                    herdrSection = {
                                        HerdrPlacementSection(
                                            ui = newAgentUi,
                                            onSetPlacement = appController::setNewAgentPlacement,
                                            onSetWorkspace = { id -> appController.updateNewAgentForm { it.copy(workspaceId = id) } },
                                            onSetPane = { id -> appController.updateNewAgentForm { it.copy(paneId = id) } },
                                            onSetDirection = { d -> appController.updateNewAgentForm { it.copy(direction = d) } },
                                            onRefreshLayout = appController::loadNewAgentHerdrLayout,
                                        )
                                    },
                                    snackbarHostState = snackbarHostState,
                                )
                            }

                            is DevicesRoute -> {
                                val devices by appController.devices.collectAsState()
                                DevicesContent(
                                    devices = devices,
                                    onBack = { appController.navigateBack() },
                                    onRevoke = appController::revokeDevice,
                                )
                            }

                            is MachinesRoute -> {
                                val machines by appController.machines.collectAsState()
                                MachinesContent(
                                    machines = machines,
                                    onBack = { appController.navigateBack() },
                                    onEditMachine = appController::editMachine,
                                    onRevokeMachine = appController::revokeMachine,
                                )
                            }

                            is AddMachineRoute -> {
                                val settingsState by appController.settingsUiState.collectAsState(initial = SettingsUiState())
                                val pairCode by appController.pairCode.collectAsState()
                                val clipboard = LocalClipboardManager.current
                                AddMachineContent(
                                    relayUrl = settingsState.session?.relayUrl.orEmpty(),
                                    pairCode = pairCode,
                                    onBack = { appController.navigateBack() },
                                    onCopyCommand = { cmd -> clipboard.setText(AnnotatedString(cmd)) },
                                    onNewCode = appController::generatePairCode,
                                )
                            }

                            is NotificationSettingsRoute -> {
                                val settings by appController.settings.collectAsState()
                                val machines by appController.machines.collectAsState()
                                val agents by appController.agents.collectAsState()
                                NotificationSettingsContent(
                                    health = HealthState(),
                                    settings = settings,
                                    machines = machines,
                                    agents = agents,
                                    onBack = { appController.navigateBack() },
                                    onOpenSystemSettings = appController::openSystemSettings,
                                    onSendTestNotification = appController::sendTestNotification,
                                    onSetDirectPush = appController::setDirectPush,
                                    onSetCategory = appController::setCategoryEnabled,
                                    onSetCriticalAlways = appController::setCriticalAlways,
                                    onUnmuteAgent = { id -> appController.setAgentMuted(id, false) },
                                    onSetMachineMute = appController::setMachineMute,
                                    onSetQuietHours = appController::setMachineQuietHours,
                                    onSetMachineCategory = appController::setMachineCategory,
                                )
                            }

                            is SecuritySettingsRoute -> {
                                val settings by appController.settings.collectAsState()
                                SecurityContent(
                                    settings = settings,
                                    onBack = { appController.navigateBack() },
                                    onSetRequireUnlock = appController::setRequireUnlock,
                                    onSetAppLock = appController::setAppLock,
                                    onSetFlagSecure = appController::setFlagSecure,
                                )
                            }

                            is BatteryRoute -> {
                                BatteryContent(
                                    batteryExcluded = true,
                                    onBack = { appController.navigateBack() },
                                    onRequestIgnoreBatteryOptimizations = {},
                                    onOpenBatterySettings = {},
                                )
                            }

                            is AboutRoute -> {
                                AboutContent(
                                    versionName = appController.appVersion,
                                    versionCode = "1",
                                    flavor = "APNs",
                                    onBack = { appController.navigateBack() },
                                )
                            }

                            else -> {
                                val selectedTab =
                                    when (current) {
                                        is MeshRoute -> AppTab.MESH
                                        is PendingRoute -> AppTab.PENDING
                                        is SettingsRoute -> AppTab.SETTINGS
                                        else -> AppTab.AGENTS
                                    }
                                if (isExpanded) {
                                    SharedExpandedTabShell(
                                        selectedTab = selectedTab,
                                        selectedAgentId = selectedSplitAgentId,
                                        selectedReadOnly = selectedSplitReadOnly,
                                        onSelectAgent = { id, readOnly ->
                                            selectedSplitAgentId = id
                                            selectedSplitReadOnly = readOnly
                                            if (selectedTab != AppTab.AGENTS) {
                                                appController.selectTab(AppTab.AGENTS)
                                            }
                                        },
                                        appController = appController,
                                        snackbarHostState = snackbarHostState,
                                    )
                                } else {
                                    val pendingCountFlow =
                                        remember(appController) {
                                            appController.openPrompts.map { it.size }.distinctUntilChanged()
                                        }
                                    val pendingCount by pendingCountFlow.collectAsState(initial = appController.openPrompts.value.size)
                                    Scaffold(
                                        contentWindowInsets = WindowInsets(0, 0, 0, 0),
                                        snackbarHost = { SnackbarHost(snackbarHostState) },
                                        bottomBar = {
                                            AppBottomBar(
                                                selectedTab = selectedTab,
                                                pending = pendingCount,
                                                onSelectTab = appController::selectTab,
                                            )
                                        },
                                    ) { innerPadding ->
                                        Box(
                                            modifier =
                                                Modifier
                                                    .fillMaxSize()
                                                    .padding(innerPadding),
                                        ) {
                                            SharedTabBody(
                                                selectedTab = selectedTab,
                                                selectedAgentId = null,
                                                onOpenChat = { id -> appController.navigateTo(ChatRoute(id)) },
                                                appController = appController,
                                                snackbarHostState = snackbarHostState,
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        ForgetAgentDialogHost(
                            appController = appController,
                            onAgentForgotten = { forgottenId ->
                                if (selectedSplitAgentId == forgottenId) {
                                    selectedSplitAgentId = null
                                    selectedSplitReadOnly = false
                                }
                            },
                        )
                        PromptSheetHost(appController = appController)
                    }
                }
            }
        }
    }
}

@Composable
private fun ActionSnackbarEffect(
    appController: SharedAppController,
    snackbarHostState: SnackbarHostState,
) {
    val actionMessage by appController.actionMessage.collectAsState()
    LaunchedEffect(actionMessage) {
        val msg = actionMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        appController.consumeActionMessage()
    }
}

@Composable
private fun SharedExpandedTabShell(
    selectedTab: AppTab,
    selectedAgentId: String?,
    selectedReadOnly: Boolean,
    onSelectAgent: (String, Boolean) -> Unit,
    appController: SharedAppController,
    snackbarHostState: SnackbarHostState,
) {
    val pendingCountFlow =
        remember(appController) {
            appController.openPrompts.map { it.size }.distinctUntilChanged()
        }
    val pendingCount by pendingCountFlow.collectAsState(initial = appController.openPrompts.value.size)

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        Row(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
        ) {
            AppNavigationRail(
                selectedTab = selectedTab,
                pending = pendingCount,
                onSelectTab = appController::selectTab,
            )
            if (selectedTab == AppTab.AGENTS) {
                Row(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    Column(
                        modifier =
                            Modifier
                                .width(MASTER_LIST_WIDTH_DP)
                                .fillMaxHeight(),
                    ) {
                        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            SharedTabBody(
                                selectedTab = AppTab.AGENTS,
                                selectedAgentId = selectedAgentId,
                                onOpenChat = { id -> onSelectAgent(id, false) },
                                appController = appController,
                                snackbarHostState = snackbarHostState,
                            )
                        }
                    }
                    VerticalDivider(color = MaterialTheme.colorScheme.rpSurfaces.hairline)
                    Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                        if (selectedAgentId != null) {
                            SharedChatScreen(
                                agentId = selectedAgentId,
                                readOnly = selectedReadOnly,
                                showBackButton = false,
                                onSwitchAgent = { targetId -> onSelectAgent(targetId, false) },
                                appController = appController,
                                snackbarHostState = snackbarHostState,
                            )
                        } else {
                            MasterDetailEmptyPane(
                                onNewAgent = { appController.navigateTo(NewAgentRoute) },
                            )
                        }
                    }
                }
            } else {
                Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    SharedTabBody(
                        selectedTab = selectedTab,
                        selectedAgentId = selectedAgentId,
                        onOpenChat = { id -> onSelectAgent(id, false) },
                        appController = appController,
                        snackbarHostState = snackbarHostState,
                    )
                }
            }
        }
    }
}

@Composable
private fun SharedTabBody(
    selectedTab: AppTab,
    selectedAgentId: String?,
    onOpenChat: (String) -> Unit,
    appController: SharedAppController,
    snackbarHostState: SnackbarHostState,
) {
    when (selectedTab) {
        AppTab.AGENTS -> {
            val agentsState by appController.agentsUiState.collectAsState(initial = AgentsUiState())
            val conn by appController.connState.collectAsState()
            val expiredQuickTunnel by appController.isLikelyExpiredQuickTunnel.collectAsState(initial = false)
            val busyPromptId by appController.busyPromptId.collectAsState()
            val quickSendBusy by appController.quickSendBusy.collectAsState()
            var showGentleServer by remember { mutableStateOf(false) }
            AgentsContent(
                state = agentsState,
                conn = conn,
                snackbarHostState = snackbarHostState,
                bottomBar = {},
                onOpenChat = onOpenChat,
                onNewAgent = { appController.navigateTo(NewAgentRoute) },
                onSelect = appController::selectContext,
                onRefresh = appController::refreshAll,
                onResume = { agent, _ -> appController.resumeAgent(agent) },
                onForget = appController::requestForgetAgent,
                onOpenPrompt = appController::openPromptSheet,
                onOpenArchived = { appController.navigateTo(ArchivedAgentsRoute) },
                selectedAgentId = selectedAgentId,
                onToggleViewMode = appController::toggleAgentsViewMode,
                onToggleGroupByProject = appController::toggleAgentsGroupByProject,
                onTogglePin = appController::togglePinAgent,
                onOpenGentleServer = { showGentleServer = true },
                expiredQuickTunnel = expiredQuickTunnel,
                onRepair = appController::openRepairScanner,
                busyPromptId = busyPromptId,
                onQuickAnswerPrompt = { p, ans -> appController.answerPrompt(p.promptId, ans) },
                onDeferPrompt = appController::deferPrompt,
                quickSendBusy = quickSendBusy,
                onQuickSend = appController::sendQuickMessage,
                onNewAgentWithDraft = appController::openNewAgentWithPrompt,
            )
            if (showGentleServer) {
                GentleServerSheet(
                    machines = agentsState.machines,
                    agents = agentsState.allAgents,
                    onGentleSessions = appController::gentleSessions,
                    onGentleBots = appController::gentleBots,
                    onRefreshAgents = appController::refreshAll,
                    onOpenChat = { id ->
                        showGentleServer = false
                        onOpenChat(id)
                    },
                    onDismiss = { showGentleServer = false },
                )
            }
        }

        AppTab.MESH -> {
            val meshState by appController.meshState.collectAsState()
            val conn by appController.connState.collectAsState()
            MeshScreenContent(
                uiState = meshState.copy(isConnected = conn == ConnState.Connected),
                onOpenChat = onOpenChat,
                onToggleListView = appController::toggleMeshListView,
                onSelectMachine = appController::selectMeshMachine,
                onSelectGroup = appController::selectMeshGroup,
                onNodeClick = appController::selectMeshNode,
                onEdgeClick = appController::onMeshEdgeClick,
                onViewportSizeChanged = appController::onMeshViewportSizeChanged,
                onCardHeightsChanged = appController::onMeshCardHeightsChanged,
                onDismissNodeDetail = appController::dismissMeshNodeDetail,
                onViewConversation = appController::openMeshConversation,
                onDismissConversation = appController::dismissMeshConversation,
                onLoadMoreConversation = appController::loadMoreMeshConversation,
                onRetry = { appController.refreshMesh() },
            )
        }

        AppTab.PENDING -> {
            val pendingState by appController.pendingUiState.collectAsState(initial = PendingUiState())
            val busyPromptId by appController.busyPromptId.collectAsState()
            PendingContent(
                state = pendingState,
                onOpenPrompt = appController::openPromptSheet,
                onSelect = appController::selectContext,
                busyPromptId = busyPromptId,
                onQuickAnswer = { p, ans -> appController.answerPrompt(p.promptId, ans) },
            )
        }

        AppTab.SETTINGS -> {
            val settingsState by appController.settingsUiState.collectAsState(
                initial = SettingsUiState(),
            )
            SettingsContent(
                state = settingsState,
                onNav = appController::navigateSettingsDest,
                onSelectTheme = appController::setTheme,
                onLogout = appController::logout,
                onSelectFontScale = appController::setChatFontScale,
                onSelectMessageSpacing = appController::setChatMessageSpacing,
                onSelectMultitaskGrouping = appController::setMultitaskGrouping,
                onToggleShowThinkingByDefault = appController::setShowThinkingByDefault,
                versionName = appController.appVersion,
                onRepair = appController::openRepairScanner,
                showBatterySettings = appController.showBatterySettings,
            )
        }
    }
}

@Composable
private fun ForgetAgentDialogHost(
    appController: SharedAppController,
    onAgentForgotten: (String) -> Unit = {},
) {
    val pendingForgetAgentId by appController.pendingForgetAgentId.collectAsState()
    val agents by appController.agents.collectAsState()
    val targetAgentId = pendingForgetAgentId
    if (targetAgentId != null) {
        val targetAgent = agents.firstOrNull { it.agentId == targetAgentId }
        SharedAgentCloseConfirmationDialog(
            isWorktree = isManagedWorktreePath(targetAgent?.cwd),
            onConfirm = { removeWorktree ->
                val closingChatAgent = (appController.currentRoute.value as? ChatRoute)?.agentId == targetAgentId
                appController.confirmForgetAgent(removeWorktree = removeWorktree) {
                    onAgentForgotten(targetAgentId)
                    if (closingChatAgent) {
                        appController.navigateBack()
                    }
                }
            },
            onDismiss = appController::cancelForgetAgent,
        )
    }
}

@Composable
private fun PromptSheetHost(appController: SharedAppController) {
    val promptId by appController.activePromptId.collectAsState()
    if (promptId != null) {
        val openPrompts by appController.openPrompts.collectAsState()
        val promptSheetState by appController.promptSheetState.collectAsState()
        val promptSheetError by appController.promptSheetError.collectAsState()
        val promptSheetAuthMessage by appController.promptSheetAuthMessage.collectAsState()
        val busyPromptId by appController.busyPromptId.collectAsState()
        val activePrompt = openPrompts.firstOrNull { it.promptId == promptId }
        PromptSheetChrome(
            state = promptSheetState,
            onDismissRequest = appController::dismissPromptSheet,
            errorMessage = promptSheetError,
            authMessage = promptSheetAuthMessage,
        ) {
            if (activePrompt != null) {
                PromptContent(
                    prompt = activePrompt,
                    busy = busyPromptId == activePrompt.promptId,
                    onAnswer = { ans -> appController.answerPrompt(activePrompt.promptId, ans) },
                )
            }
        }
    }
}

@Composable
private fun SharedAgentCloseConfirmationDialog(
    isWorktree: Boolean = false,
    onConfirm: (removeWorktree: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var removeWorktree by remember(isWorktree) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Cerrar agente") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("¿Quieres cerrar este agente o archivar su historial si ya no tiene una ventana activa?")
                if (isWorktree) {
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .clickable { removeWorktree = !removeWorktree }
                                .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Checkbox(
                            checked = removeWorktree,
                            onCheckedChange = { removeWorktree = it },
                        )
                        Column {
                            Text(
                                text = "Eliminar git worktree del disco",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                text = "Solo se borra si no tiene cambios sin commitear",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(isWorktree && removeWorktree) }) {
                Text("Cerrar", color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancelar")
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SharedArchivedScreen(
    agents: List<ArchivedAgentSummary>,
    loading: Boolean,
    error: String?,
    nextBefore: Long?,
    onBack: () -> Unit,
    onOpenChat: (String) -> Unit,
    onPurge: (String) -> Unit,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
) {
    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                windowInsets = WindowInsets(0, 0, 0, 0),
                title = { Text("Agentes archivados") },
                navigationIcon = {
                    TextButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Atrás",
                        )
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier =
                Modifier
                    .padding(padding)
                    .fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (error != null) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = onRetry) { Text("Reintentar") }
                }
            }
            when {
                loading && agents.isEmpty() -> CircularProgressIndicator(Modifier.padding(24.dp))
                agents.isEmpty() && error == null -> Text("No hay agentes archivados.", Modifier.padding(24.dp))
                else ->
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        items(agents, key = { it.agentId }) { archived ->
                            SharedArchivedAgentRow(archived, onOpenChat, onPurge)
                        }
                    }
            }
            if (nextBefore != null && error == null) {
                TextButton(onClick = onLoadMore, enabled = !loading) {
                    Text("Cargar más")
                }
            }
        }
    }
}

@Composable
private fun SharedArchivedAgentRow(
    archived: ArchivedAgentSummary,
    onOpenChat: (String) -> Unit,
    onPurge: (String) -> Unit,
) {
    val name = agentTitle(archived.sessionName, archived.cwd, archived.agentId)
    var confirmPurge by remember { mutableStateOf(false) }
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp)
                .clickable { onOpenChat(archived.agentId) },
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text("PC: ${archived.machineName}", style = MaterialTheme.typography.bodySmall)
            Text("Última actividad: ${relativeTime(archived.lastSeenAt)}", style = MaterialTheme.typography.bodySmall)
            Text("${archived.messageCount} mensajes", style = MaterialTheme.typography.bodySmall)
            archived.lastMessagePreview?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, maxLines = 2)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { confirmPurge = true }) {
                    Text("Eliminar permanentemente", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
    if (confirmPurge) {
        AlertDialog(
            onDismissRequest = { confirmPurge = false },
            title = { Text("Eliminar $name") },
            text = { Text("¿Eliminar permanentemente el historial archivado de $name?") },
            confirmButton = {
                TextButton(onClick = { confirmPurge = false }) { Text("Conservar") }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        confirmPurge = false
                        onPurge(archived.agentId)
                    },
                ) {
                    Text("Eliminar", color = MaterialTheme.colorScheme.error)
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SharedChatScreen(
    agentId: String,
    readOnly: Boolean = false,
    showBackButton: Boolean = true,
    onSwitchAgent: ((String) -> Unit)? = null,
    appController: SharedAppController,
    snackbarHostState: SnackbarHostState,
) {
    val chatSession = remember(agentId) { appController.chatSessions.open(agentId) }
    DisposableEffect(agentId) {
        onDispose {
            appController.chatSessions.release(agentId)
        }
    }

    val chatState by chatSession.state.collectAsState()
    val syncing by chatSession.syncing.collectAsState()
    val switchingSessionAgents by appController.switchingSessionAgents.collectAsState()
    val switchingSession = agentId in switchingSessionAgents
    val loadingOlder by chatSession.loadingOlder.collectAsState()
    val agents by appController.agents.collectAsState()
    val doneUnseenAgentIds by appController.doneUnseenAgentIds.collectAsState(initial = emptySet())
    val openPrompts by appController.openPrompts.collectAsState()
    val openPromptsByAgent = remember(openPrompts) { indexOpenPromptsByAgent(openPrompts) }
    val settings by appController.settings.collectAsState()
    val conn by appController.connState.collectAsState()
    val busyPromptId by appController.busyPromptId.collectAsState()
    val showDiff by appController.showDiffSheet.collectAsState()
    val diffResult by appController.diffResult.collectAsState()
    val selectedDiffFile by appController.selectedDiffFile.collectAsState()
    val diffLoading by appController.diffLoading.collectAsState()
    val downloadingFile by appController.downloadingFile.collectAsState()
    val interactiveUnavailable by appController.interactiveUnavailable.collectAsState()

    val rawAgent = agents.firstOrNull { it.agentId == agentId }
    val latestChatSeq by rememberUpdatedState(chatState.lastSeq)
    val latestAgentDoneSeq by rememberUpdatedState(rawAgent?.lastDoneSeq)
    LaunchedEffect(agentId, chatState.lastSeq, rawAgent?.lastSeq, rawAgent?.lastDoneSeq, rawAgent?.status) {
        appController.markAgentSeen(
            agentId = agentId,
            lastSeq = maxOf(chatState.lastSeq, rawAgent?.lastSeq ?: 0L),
            lastDoneSeq = rawAgent?.lastDoneSeq,
        )
    }
    DisposableEffect(agentId) {
        onDispose {
            appController.markAgentSeen(
                agentId = agentId,
                lastSeq = latestChatSeq,
                lastDoneSeq = latestAgentDoneSeq,
            )
        }
    }
    val hasHistoryEpoch = chatState.epoch != null
    val agent =
        rawAgent?.copy(
            todoCompleted = if (hasHistoryEpoch) chatState.todoCompletedCount else rawAgent.todoCompleted,
            todoTotal = if (hasHistoryEpoch) chatState.todoTotalCount else rawAgent.todoTotal,
            activeTask = chatState.activeTaskLabel() ?: rawAgent.activeTask,
            contextTokens = chatState.contextTokens ?: rawAgent.contextTokens,
            contextWindow = chatState.contextWindow ?: rawAgent.contextWindow,
            contextPercent = chatState.contextPercent ?: rawAgent.contextPercent,
        )
    val otherActiveAgents =
        remember(agents, agentId) {
            agents
                .filter {
                    it.agentId != agentId &&
                        it.online &&
                        (it.status == "waiting_input" || it.status == "working" || it.status == "compacting")
                }.sortedBy { if (it.status == "waiting_input") 0 else 1 }
        }
    val persistedDraft by appController.observeDraft(agentId).collectAsState()
    var text by rememberSaveable(agentId) { mutableStateOf(persistedDraft) }
    LaunchedEffect(persistedDraft) {
        if (persistedDraft != text) {
            text = persistedDraft
        }
    }
    var choice by rememberSaveable(agentId) { mutableStateOf(DeliveryChoice.AUTO) }
    var workingDelivery by rememberSaveable(agentId) { mutableStateOf(Delivery.FOLLOW_UP) }
    var showInfo by remember { mutableStateOf(false) }
    var showMultitaskSwitcher by remember(agentId) { mutableStateOf(false) }
    var searchQuery by rememberSaveable(agentId) { mutableStateOf("") }
    var searchMatchCount by remember(agentId) { mutableStateOf(0) }
    var activeSearchMatchIndex by remember(agentId) { mutableStateOf(0) }
    var hideToolCalls by rememberSaveable(agentId) { mutableStateOf(false) }
    var showQuickShortcuts by remember(agentId) { mutableStateOf(false) }
    var showFileBrowser by remember(agentId) { mutableStateOf(false) }
    var openedFileLink by remember(agentId) { mutableStateOf<ParsedFileLink?>(null) }
    var showMemoryBrowser by remember(agentId) { mutableStateOf(false) }
    var showGentleControl by remember(agentId) { mutableStateOf(false) }
    var focusGentleProfiles by remember(agentId) { mutableStateOf(false) }
    var showProfileQuickSwitch by remember(agentId) { mutableStateOf(false) }
    var activeProfileName by remember(agentId) { mutableStateOf<String?>(null) }
    val parkedProfileDrafts by appController.parkedProfileDrafts.collectAsState()
    var showAgyControl by remember(agentId) { mutableStateOf(false) }
    var showModelPicker by remember(agentId) { mutableStateOf(false) }
    var showPromptSnippets by remember(agentId) { mutableStateOf(false) }
    var showLiveTerminal by remember(agentId) { mutableStateOf(false) }
    val liveTerminalTarget = remember(agent) { resolveLiveTerminalTarget(agent) }
    var fileSuggestions by remember(agentId) { mutableStateOf<List<HostFileEntry>>(emptyList()) }
    var handsFreeVoice by rememberSaveable(agentId) { mutableStateOf(false) }
    val ttsSpeaker = rememberPlatformTtsSpeaker()
    val isSpeaking by ttsSpeaker.isSpeaking.collectAsState()
    var handsFreeSpeechRate by rememberSaveable(agentId) { mutableFloatStateOf(1.0f) }
    var refreshing by remember { mutableStateOf(false) }
    var viewingMediaBlob by remember(agentId) { mutableStateOf<AttachmentRef?>(null) }
    var viewingImageFilePath by remember(agentId) { mutableStateOf<String?>(null) }
    val uriHandler = LocalUriHandler.current
    val mediaScope = rememberCoroutineScope()
    val mediaThumbnailCache = remember(agentId) { mutableStateMapOf<String, ImageBitmap>() }
    val mediaThumbnailOrder = remember(agentId) { ArrayDeque<String>() }
    val mediaInFlight = remember(agentId) { mutableSetOf<String>() }
    val memoryWarningTick by appController.memoryWarningTick.collectAsState()
    LaunchedEffect(memoryWarningTick) {
        if (memoryWarningTick > 0) {
            mediaThumbnailCache.clear()
            mediaThumbnailOrder.clear()
        }
    }
    val putCachedMedia: (String, ImageBitmap) -> Unit =
        remember(agentId) {
            { blobId, bmp ->
                mediaThumbnailCache[blobId] = bmp
                mediaThumbnailOrder.remove(blobId)
                mediaThumbnailOrder.addLast(blobId)
                while (mediaThumbnailOrder.size > 24) {
                    mediaThumbnailCache.remove(mediaThumbnailOrder.removeFirst())
                }
            }
        }
    val requestBlobThumbnail: (String, String?) -> Unit =
        remember(agentId, appController) {
            { blobId, sha256 ->
                if (blobId !in mediaThumbnailCache && mediaInFlight.add(blobId)) {
                    mediaScope.launch {
                        try {
                            val bytes = appController.downloadChatImageBytes(blobId, sha256)
                            val bmp = bytes?.let { withContext(Dispatchers.Default) { decodeChatImageBitmap(it, maxDim = 720) } }
                            if (bmp != null) {
                                putCachedMedia(blobId, bmp)
                            }
                        } finally {
                            mediaInFlight.remove(blobId)
                        }
                    }
                }
            }
        }

    val hasPendingLocalMessage =
        chatState.items.any {
            it is dev.j3pf.rp.chat.UserMsg &&
                (it.key.startsWith("local:") || it.key.startsWith("ack:")) &&
                !it.failed
        }
    val isAgentSettled =
        agent != null &&
            (
                agent.status == AgentStatus.DONE ||
                    agent.status == AgentStatus.IDLE ||
                    agent.status == AgentStatus.WAITING_INPUT ||
                    agent.status == AgentStatus.ERROR ||
                    parseHerdrTabMeta(agent.herdr?.tabId).isDone
            ) &&
            !hasPendingLocalMessage
    val working = agent?.status == AgentStatus.WORKING || (!isAgentSettled && chatState.working)
    HandsFreeVoiceEffect(
        agentId = agentId,
        enabled = handsFreeVoice,
        working = working,
        items = chatState.items,
        speaker = ttsSpeaker,
        speechRate = handsFreeSpeechRate,
    )
    val effectiveReadOnly = readOnly || agent?.online == false
    val canBrowseFiles = !effectiveReadOnly && agent?.online == true && !agent.redacted && !agent.cwd.isNullOrBlank()
    val mentionQuery = extractAtMentionQuery(text)
    LaunchedEffect(mentionQuery, canBrowseFiles, agent?.agentId) {
        if (!canBrowseFiles || mentionQuery == null || agent == null) {
            fileSuggestions = emptyList()
            return@LaunchedEffect
        }
        delay(180)
        fileSuggestions =
            appController
                .listAgentFiles(agent, mentionQuery)
                .getOrNull()
                .orEmpty()
    }
    val muted = agentId in settings.mutedAgents
    val sendTerminalCommand: (String) -> Unit = { cmd ->
        appController.sendChatMessage(
            session = chatSession,
            text = cmd,
            choice = DeliveryChoice.COMMAND,
            workingDelivery = workingDelivery,
            working = working,
            agent = agent,
            onSent = {},
        )
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            Column(modifier = Modifier.fillMaxWidth()) {
                ChatTopBar(
                    state =
                        ChatTopBarState(
                            agent = agent,
                            sessionName = chatState.sessionName ?: agent?.sessionName,
                            model = chatState.model ?: agent?.model?.label,
                            thinkingLevel = chatState.thinkingLevel,
                            working = working,
                            diffFileCount = diffResult?.files?.size ?: 0,
                            chatFontScale = settings.chatFontScale,
                            chatMessageSpacing = settings.chatMessageSpacing,
                            muted = muted,
                            readOnly = effectiveReadOnly,
                            searchQuery = searchQuery,
                            searchMatchCount = searchMatchCount,
                            activeSearchMatchIndex = activeSearchMatchIndex,
                            hideToolCalls = hideToolCalls,
                            otherActiveAgents = otherActiveAgents,
                            showQuickShortcuts = showQuickShortcuts,
                            showBackButton = showBackButton,
                            handsFreeVoice = handsFreeVoice,
                            isSpeaking = isSpeaking,
                            activeProfileName = activeProfileName,
                        ),
                    actions =
                        ChatTopBarActions(
                            onBack = { appController.navigateBack() },
                            onOpenDiff = { appController.openDiffSheet(agent) },
                            onFontScaleChange = appController::setChatFontScale,
                            onMessageSpacingChange = appController::setChatMessageSpacing,
                            onInfo = { showInfo = true },
                            onToggleMute = { appController.setAgentMuted(agentId, !muted) },
                            onQuit = { appController.quitAgent(chatSession) },
                            onForget = { appController.requestForgetAgent(agentId) },
                            onSearchQueryChange = {
                                searchQuery = it
                                activeSearchMatchIndex = 0
                            },
                            onPrevSearchMatch = {
                                if (searchMatchCount > 0) {
                                    activeSearchMatchIndex = (activeSearchMatchIndex + 1) % searchMatchCount
                                }
                            },
                            onNextSearchMatch = {
                                if (searchMatchCount > 0) {
                                    activeSearchMatchIndex = (activeSearchMatchIndex - 1 + searchMatchCount) % searchMatchCount
                                }
                            },
                            onToggleHideToolCalls = { hideToolCalls = !hideToolCalls },
                            onSendTerminalCommand = sendTerminalCommand,
                            onSwitchAgent = { targetId ->
                                onSwitchAgent?.invoke(targetId) ?: appController.navigateTo(ChatRoute(targetId))
                            },
                            onToggleQuickShortcuts = { showQuickShortcuts = !showQuickShortcuts },
                            onOpenMultitaskSwitcher =
                                if (agents.isNotEmpty()) {
                                    { showMultitaskSwitcher = true }
                                } else {
                                    null
                                },
                            onDownloadFile =
                                if (!effectiveReadOnly && agent?.online == true && !agent.redacted) {
                                    { path -> appController.exportFile(agent, path) }
                                } else {
                                    null
                                },
                            onBrowseFiles =
                                if (canBrowseFiles) {
                                    { showFileBrowser = true }
                                } else {
                                    null
                                },
                            onBrowseMemory =
                                if (!effectiveReadOnly && agent?.online == true && !agent.redacted) {
                                    { showMemoryBrowser = true }
                                } else {
                                    null
                                },
                            onOpenGentleControl =
                                if (!effectiveReadOnly && supportsGentleControl(agent)) {
                                    {
                                        focusGentleProfiles = false
                                        showGentleControl = true
                                    }
                                } else {
                                    null
                                },
                            onOpenProfileQuickSwitch =
                                if (!effectiveReadOnly && supportsGentleControl(agent)) {
                                    { showProfileQuickSwitch = true }
                                } else {
                                    null
                                },
                            onOpenModelPicker =
                                if (!effectiveReadOnly && supportsModelPicker(agent)) {
                                    { showModelPicker = true }
                                } else {
                                    null
                                },
                            onOpenAgyControl =
                                if (!effectiveReadOnly && supportsAgyControl(agent)) {
                                    { showAgyControl = true }
                                } else {
                                    null
                                },
                            onToggleHandsFreeVoice =
                                if (ttsSpeaker.isAvailable) {
                                    {
                                        handsFreeVoice = !handsFreeVoice
                                        if (!handsFreeVoice) ttsSpeaker.stop()
                                    }
                                } else {
                                    null
                                },
                            onStopSpeaking = { ttsSpeaker.stop() },
                            onOpenLiveTerminal =
                                if (!effectiveReadOnly && liveTerminalTarget != null) {
                                    { showLiveTerminal = true }
                                } else {
                                    null
                                },
                            onOpenDevPort =
                                if (!effectiveReadOnly && agent?.online == true && !agent.redacted) {
                                    { port ->
                                        mediaScope.launch {
                                            appController
                                                .openDevPortPreview(agent, port)
                                                .onSuccess { url ->
                                                    runCatching { uriHandler.openUri(url) }
                                                        .onFailure {
                                                            snackbarHostState.showSnackbar("No se pudo abrir el preview remoto")
                                                        }
                                                }.onFailure { err ->
                                                    snackbarHostState.showSnackbar(
                                                        err.message ?: "No se pudo abrir preview del puerto $port",
                                                    )
                                                }
                                        }
                                    }
                                } else {
                                    null
                                },
                            onCleanWorktree =
                                if (!effectiveReadOnly && agent != null && !agent.redacted) {
                                    { appController.cleanWorktree(agent) }
                                } else {
                                    null
                                },
                        ),
                )
                if (handsFreeVoice) {
                    HandsFreeControlBar(
                        speechRate = handsFreeSpeechRate,
                        onCycleSpeechRate = { handsFreeSpeechRate = nextHandsFreeSpeechRate(handsFreeSpeechRate) },
                        isSpeaking = isSpeaking,
                        onStopSpeaking = { ttsSpeaker.stop() },
                    )
                }
            }
        },
        bottomBar = {
            if (effectiveReadOnly) {
                Surface(color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "Modo lectura — este agente está archivado o desconectado.",
                        modifier = Modifier.padding(16.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                val queuedMessages by appController.observeQueuedMessages(agentId).collectAsState()
                LaunchedEffect(agent?.status, agent?.online, queuedMessages.size, switchingSession) {
                    if (
                        !switchingSession &&
                        queuedMessages.isNotEmpty() &&
                        agent?.online == true &&
                        agent.status != "working" &&
                        agent.status != "compacting"
                    ) {
                        appController.flushNextQueuedIfIdle(
                            session = chatSession,
                            choice = choice,
                            agent = agent,
                        )
                    }
                }
                val bottomExpiredQuickTunnel by appController.isLikelyExpiredQuickTunnel.collectAsState(initial = false)
                Column(modifier = Modifier.fillMaxWidth()) {
                    ConnectionComposerHint(
                        state = conn,
                        expiredQuickTunnel = bottomExpiredQuickTunnel,
                    )
                    ChatComposer(
                        state =
                            ChatComposerState(
                                agent = agent,
                                working = working,
                                text = text,
                                attachments = emptyList(),
                                canSend = !switchingSession && text.isNotBlank(),
                                sending = false,
                                choice = choice,
                                workingDelivery = workingDelivery,
                                isVoiceAvailable = false,
                                isListening = false,
                                voiceListeningText = "",
                                voiceInputDescription = "Entrada de voz",
                                showShortcuts = showQuickShortcuts,
                                fileSuggestions = fileSuggestions,
                                queuedMessages = queuedMessages,
                            ),
                        actions =
                            ChatComposerActions(
                                onTextChange = {
                                    text = it
                                    appController.setDraft(agentId, it)
                                },
                                onChoice = { choice = it },
                                onWorkingDelivery = { workingDelivery = it },
                                onPickDocuments = {},
                                onPickImages = {},
                                onCameraCapture = {},
                                onRemoveAttachment = {},
                                onRetryAttachment = {},
                                onSend = {
                                    if (!switchingSession) {
                                        ttsSpeaker.stop()
                                        val msg = text
                                        if (MessageQueueHelper.shouldQueueLocally(working, workingDelivery, msg, false)) {
                                            appController.enqueueChatMessage(agentId, msg)
                                            text = ""
                                            appController.setDraft(agentId, "")
                                        } else {
                                            appController.sendChatMessage(
                                                session = chatSession,
                                                text = msg,
                                                choice = choice,
                                                workingDelivery = workingDelivery,
                                                working = working,
                                                agent = agent,
                                                onSent = {
                                                    if (text == msg) {
                                                        text = ""
                                                        appController.setDraft(agentId, "")
                                                    }
                                                },
                                                onRestoreDraft = { restored ->
                                                    text = restored
                                                },
                                            )
                                        }
                                    }
                                },
                                onVoiceToggle = {},
                                onVoiceStop = {},
                                onAbort = { appController.safeStopChat(chatSession) },
                                onDismissShortcuts = { showQuickShortcuts = false },
                                onToggleQuickShortcuts = { showQuickShortcuts = !showQuickShortcuts },
                                onOpenPromptSnippets = { showPromptSnippets = true },
                                onSendTerminalCommand = sendTerminalCommand,
                                onSelectFileSuggestion = { path ->
                                    val next = applyAtMention(text, path)
                                    text = next
                                    appController.setDraft(agentId, next)
                                    fileSuggestions = emptyList()
                                },
                                onEditQueuedMessage = { idx ->
                                    appController.editQueuedMessage(agentId, idx)
                                },
                                onSendQueuedNow = { idx ->
                                    appController.sendQueuedMessageNow(
                                        session = chatSession,
                                        index = idx,
                                        choice = choice,
                                        agent = agent,
                                    )
                                },
                                onRemoveQueuedMessage = { idx ->
                                    appController.removeQueuedMessage(agentId, idx)
                                },
                            ),
                    )
                }
            }
        },
    ) { padding ->
        Column(
            modifier =
                Modifier
                    .padding(padding)
                    .fillMaxSize(),
        ) {
            val expiredQuickTunnel by appController.isLikelyExpiredQuickTunnel.collectAsState(initial = false)
            ConnectionBanner(
                state = conn,
                expiredQuickTunnel = expiredQuickTunnel,
                onRepair = appController::openRepairScanner,
                onRetry = { chatSession.refresh() },
            )
            SyncingBanner(
                syncing = switchingSession || (conn == ConnState.Connected && syncing && chatState.items.isNotEmpty()),
                text = if (switchingSession) "Cargando conversación…" else "Sincronizando mensajes…",
                delayMs = if (switchingSession) 0L else 220L,
            )
            chatState.terminalWait?.let { w ->
                Surface(color = MaterialTheme.colorScheme.tertiaryContainer, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        "Esperando en la terminal (diálogo no remoto)" + (w.title?.let { ": $it" } ?: ""),
                        Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            if (agent?.gentleMode == "auto") {
                AutoDeliveryBanner()
            }
            if (interactiveUnavailable) {
                Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.padding(start = 16.dp, end = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "En Auto este mensaje no autoriza acciones",
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        TextButton(onClick = { appController.switchToNormal(chatSession) }) {
                            Text("Pasar a Normal")
                        }
                    }
                }
            }
            if (chatState.todos.isNotEmpty()) {
                TodoBanner(todos = chatState.todos)
            }
            PullToRefreshBox(
                isRefreshing = refreshing,
                onRefresh = {
                    refreshing = true
                    chatSession.refresh()
                    appController.scope.launch {
                        delay(800)
                        refreshing = false
                    }
                },
                modifier = Modifier.weight(1f),
            ) {
                val gentleUiActionHandler: ((String) -> Unit)? =
                    if (!effectiveReadOnly) {
                        { formattedReply ->
                            appController.sendChatMessage(
                                session = chatSession,
                                text = formattedReply,
                                choice = choice,
                                workingDelivery = workingDelivery,
                                working = working,
                                agent = agent,
                                onSent = {},
                                asCommandOverride = false,
                                holdDraft = false,
                            )
                        }
                    } else {
                        null
                    }
                val fileLinkHandler: ((ParsedFileLink) -> Unit)? =
                    if (agent != null) {
                        { link -> openedFileLink = link }
                    } else {
                        null
                    }
                androidx.compose.runtime.CompositionLocalProvider(
                    LocalGentleUiActionHandler provides gentleUiActionHandler,
                    LocalFileLinkHandler provides fileLinkHandler,
                ) {
                    MessageList(
                        displayItems = chatState.items,
                        tools = chatState.tools,
                        sending = false,
                        isWorking = working && (chatState.streaming == null || chatState.streaming!!.blocks.isEmpty()),
                        syncingHistory = syncing || switchingSession,
                        refreshing = refreshing,
                        conn = conn,
                        chatFontScale = settings.chatFontScale,
                        chatMessageSpacing = settings.chatMessageSpacing,
                        busyPromptId = busyPromptId,
                        searchQuery = searchQuery,
                        activeSearchMatchIndex = activeSearchMatchIndex,
                        onSearchMatchCountChanged = { count ->
                            searchMatchCount = count
                            if (count == 0) {
                                activeSearchMatchIndex = 0
                            } else if (activeSearchMatchIndex >= count) {
                                activeSearchMatchIndex = count - 1
                            }
                        },
                        hideToolCalls = hideToolCalls,
                        onAnswerPrompt = { prompt, answer -> appController.answerPrompt(prompt.promptId, answer) },
                        onRetryUserMessage = { userMsg ->
                            val cId = userMsg.clientMsgId ?: userMsg.key.removePrefix("local:")
                            appController.scope.launch { chatSession.retry(cId) }
                        },
                        modifier = Modifier.fillMaxSize(),
                        streaming = chatState.streaming,
                        resolveAttachmentThumbnail = { blobId -> mediaThumbnailCache[blobId] },
                        onOpenAttachmentImage = { ref -> viewingMediaBlob = ref },
                        onRequestBlobThumbnail = requestBlobThumbnail,
                        hasMoreOlder = chatState.hasMoreOlder,
                        hasEarlierHistory = chatState.hasEarlierHistory && !chatState.historyBefore.isNullOrBlank(),
                        loadingOlder = loadingOlder,
                        onLoadOlder = { chatSession.requestLoadOlder() },
                        showThinkingByDefault = settings.showThinkingByDefault,
                    )
                }
            }
        }
    }

    val activeMediaBlob = viewingMediaBlob
    if (activeMediaBlob != null) {
        val loadedMedia by produceState<Pair<Boolean, ImageBitmap?>>(
            initialValue = true to mediaThumbnailCache[activeMediaBlob.blobId],
            key1 = activeMediaBlob.blobId,
        ) {
            val cached = mediaThumbnailCache[activeMediaBlob.blobId]
            if (cached != null) {
                value = false to cached
            } else {
                value = true to null
                val bytes = appController.downloadChatImageBytes(activeMediaBlob.blobId, activeMediaBlob.sha256)
                val decoded = bytes?.let { withContext(Dispatchers.Default) { decodeChatImageBitmap(it, maxDim = 2048) } }
                if (decoded != null) putCachedMedia(activeMediaBlob.blobId, decoded)
                value = false to decoded
            }
        }
        ImagePreviewCropDialog(
            image = loadedMedia.second,
            loading = loadedMedia.first,
            error = if (!loadedMedia.first && loadedMedia.second == null) "No se pudo cargar la imagen" else null,
            isNewAttachment = false,
            canCrop = false,
            onDismiss = { viewingMediaBlob = null },
            onConfirm = { viewingMediaBlob = null },
        )
    }

    val activeImageFilePath = viewingImageFilePath
    if (activeImageFilePath != null && agent != null) {
        val loadedFileImg by produceState<Triple<Boolean, ImageBitmap?, String?>>(
            initialValue = Triple(true, null, null),
            key1 = activeImageFilePath,
            key2 = agent.agentId,
        ) {
            value = Triple(true, null, null)
            val exported = appController.exportAgentFileForPreview(agent, activeImageFilePath)
            val ref = exported.getOrNull()
            if (ref == null) {
                value = Triple(false, null, exported.exceptionOrNull()?.message ?: "No se pudo cargar la imagen")
                return@produceState
            }
            val cached = mediaThumbnailCache[ref.blobId]
            if (cached != null) {
                value = Triple(false, cached, null)
                return@produceState
            }
            val bytes = appController.downloadChatImageBytes(ref.blobId, ref.sha256)
            val decoded = bytes?.let { withContext(Dispatchers.Default) { decodeChatImageBitmap(it, maxDim = 2048) } }
            if (decoded != null) {
                putCachedMedia(ref.blobId, decoded)
                value = Triple(false, decoded, null)
            } else {
                value = Triple(false, null, "No se pudo decodificar la imagen")
            }
        }
        ImagePreviewCropDialog(
            image = loadedFileImg.second,
            loading = loadedFileImg.first,
            error = loadedFileImg.third,
            isNewAttachment = false,
            canCrop = false,
            onDismiss = { viewingImageFilePath = null },
            onConfirm = { viewingImageFilePath = null },
        )
    }

    if (showInfo && agent != null) {
        InfoDialog(
            agent = agent,
            liveModel = chatState.model,
            liveThinking = chatState.thinkingLevel,
            onDismiss = { showInfo = false },
        )
    }

    if (showMultitaskSwitcher) {
        MultitaskSwitcherOverlay(
            agents = agents,
            currentAgentId = agentId,
            openPromptsByAgent = openPromptsByAgent,
            groupingMode = MultitaskGroupingMode.fromId(settings.multitaskGrouping),
            onGroupingModeChange = { appController.setMultitaskGrouping(it.id) },
            onSelectAgent = { targetId ->
                onSwitchAgent?.invoke(targetId) ?: appController.navigateTo(ChatRoute(targetId))
            },
            onOpenPrompt = appController::openPromptSheet,
            pinnedAgentIds = settings.pinnedAgents,
            doneUnseenAgentIds = doneUnseenAgentIds,
            onDismiss = { showMultitaskSwitcher = false },
        )
    }

    if (showLiveTerminal && liveTerminalTarget != null && agent != null) {
        LiveTerminalSheet(
            paneId = liveTerminalTarget.paneId,
            onSnapshot = { etag ->
                appController.termSnapshot(agent, liveTerminalTarget.paneId, liveTerminalTarget.backend, ifNoneMatch = etag)
            },
            onInput = {
                inputText,
                keys,
                ->
                appController.termInput(agent, liveTerminalTarget.paneId, liveTerminalTarget.backend, inputText, keys)
            },
            onDismiss = {
                appController.clearTermUnlock()
                showLiveTerminal = false
            },
            onClearUnlock = appController::clearTermUnlock,
            connected = conn == ConnState.Connected,
        )
    }

    if (showFileBrowser && agent != null) {
        FileBrowserSheet(
            cwd = agent.cwd ?: "",
            onListFiles = { query -> appController.listAgentFiles(agent, query) },
            onReadFile = { path -> appController.readAgentFile(agent, path) },
            onMentionFile = { path ->
                val next = applyAtMention(text, path)
                text = next
                appController.setDraft(agentId, next)
                showFileBrowser = false
            },
            onDownloadFile = { path -> appController.exportFile(agent, path) },
            fontScale = settings.fileViewerFontScale,
            onFontScaleChange = appController::setFileViewerFontScale,
            onDismiss = { showFileBrowser = false },
        )
    }

    val activeFileLink = openedFileLink
    if (activeFileLink != null && agent != null) {
        FileViewerSheet(
            initialLink = activeFileLink,
            onReadFile = { path -> appController.readAgentFile(agent, path) },
            onMentionFile =
                if (!effectiveReadOnly) {
                    { path ->
                        val next = applyAtMention(text, path)
                        text = next
                        appController.setDraft(agentId, next)
                    }
                } else {
                    null
                },
            onDownloadFile = { path -> appController.exportFile(agent, path) },
            fontScale = settings.fileViewerFontScale,
            onFontScaleChange = appController::setFileViewerFontScale,
            onDismiss = { openedFileLink = null },
        )
    }

    if (showMemoryBrowser && agent != null) {
        MemoryBrowserSheet(
            cwd = agent.cwd ?: "",
            onQueryMemory = { q, all, lim -> appController.queryAgentMemory(agent, q, all, lim) },
            onCiteInChat = { obs ->
                val citation =
                    buildString {
                        append("[Memoria #${obs.id}")
                        obs.topicKey?.takeIf { it.isNotBlank() }?.let { append(" ($it)") }
                        append("] ${obs.title}\n${obs.content}")
                    }
                val next = if (text.isBlank()) citation else "$text\n\n$citation"
                text = next
                appController.setDraft(agentId, next)
                showMemoryBrowser = false
            },
            onDismiss = { showMemoryBrowser = false },
        )
    }

    if (showGentleControl && agent != null) {
        GentleControlSheet(
            onLoadState = { appController.getGentleControlState(agent) },
            onSetPermissionMode = { mode -> appController.setGentlePermissionMode(agent, mode) },
            onSetReviewMode = { enabled, scope -> appController.setGentleReviewMode(agent, enabled, scope) },
            onCancelSubagent = { taskId -> appController.cancelGentleSubagent(agent, taskId) },
            onApplyProfile = { prof, mode, conf -> appController.applyGentleProfile(agent, prof, mode, conf) },
            onClearProfile = { appController.clearGentleProfile(agent) },
            onSwitchSession = { sessId -> appController.switchGentleSession(agent, sessId) },
            onControlAction = { req -> appController.runGentleControlAction(agent, req) },
            parkedProfileDrafts = parkedProfileDrafts,
            onParkProfileDraft = appController::parkProfileDraft,
            onMarkProfileDraftStale = appController::markProfileDraftStale,
            onRebaseProfileDraft = appController::rebaseProfileDraft,
            onDiscardProfileDraft = appController::discardProfileDraft,
            onProfileChanged = { activeProfileName = it },
            initialFocusProfiles = focusGentleProfiles,
            onDismiss = {
                showGentleControl = false
                focusGentleProfiles = false
            },
        )
    }

    if (showProfileQuickSwitch && agent != null) {
        ProfileQuickSwitchSheet(
            onLoadEditor = { appController.getGentleProfileEditor(agent) },
            onLoadFallbackState = { appController.getGentleControlState(agent) },
            onApplyProfileSession = { profile, confirmation ->
                appController.applyGentleProfile(agent, profile, profileMode = "session", confirmation = confirmation)
            },
            unsavedProfileNames = parkedProfileDrafts.keys,
            onProfileApplied = { activeProfileName = it },
            onOpenFullEditor = {
                showProfileQuickSwitch = false
                focusGentleProfiles = true
                showGentleControl = true
            },
            onDismiss = { showProfileQuickSwitch = false },
        )
    }

    if (showAgyControl && agent != null) {
        AgyControlSheet(
            agent = agent,
            onControlAction = { req -> appController.runGentleControlAction(agent, req) },
            onLoadArtifacts = { cid -> appController.agyArtifacts(agent.machineId, cid) },
            onOpenArtifactPath = { art ->
                showAgyControl = false
                if (art.kind == "image") {
                    viewingImageFilePath = art.path
                } else if (art.kind == "markdown") {
                    openedFileLink = ParsedFileLink(path = art.path)
                }
            },
            onDismiss = { showAgyControl = false },
        )
    }

    if (showModelPicker && agent != null) {
        ModelPickerSheet(
            onLoadModels = {
                appController.runGentleControlAction(
                    agent,
                    dev.j3pf.rp.protocol.AgentControlRequest(
                        agentId = agent.agentId,
                        action = "list_models",
                    ),
                )
            },
            onSelectModel = { provider, modelId ->
                appController.runGentleControlAction(
                    agent,
                    dev.j3pf.rp.protocol.AgentControlRequest(
                        agentId = agent.agentId,
                        action = "set_model",
                        provider = provider,
                        modelId = modelId,
                    ),
                )
            },
            currentModelLabel = chatState.model ?: agent.model?.label,
            onDismiss = { showModelPicker = false },
        )
    }

    if (showPromptSnippets) {
        PromptSnippetsSheet(
            snippets = settings.promptSnippets,
            onSelectSnippet = { snippet ->
                val next = if (text.isBlank()) snippet else "$text\n$snippet"
                text = next
                appController.setDraft(agentId, next)
            },
            onUpdateSnippets = appController::setPromptSnippets,
            onDismiss = { showPromptSnippets = false },
        )
    }

    if (showDiff) {
        DiffSheet(
            diff = diffResult,
            selectedFile = selectedDiffFile,
            isLoading = diffLoading,
            onSelectFile = appController::selectDiffFile,
            onDiscardFile = { path -> appController.discardDiffFile(agent, path) },
            onRequestAdjustment = { filePath ->
                val prefix = if (text.isBlank()) "Ajusta en $filePath: " else "$text\nAjusta en $filePath: "
                text = prefix
                appController.setDraft(agentId, prefix)
                appController.dismissDiffSheet()
            },
            onDismiss = appController::dismissDiffSheet,
            onQuickPrompt = { quickText ->
                text = quickText
                appController.setDraft(agentId, quickText)
                appController.dismissDiffSheet()
            },
            onCommentHunk = { _, prefix ->
                val next = if (text.isBlank()) prefix else "$text\n$prefix"
                text = next
                appController.setDraft(agentId, next)
                appController.dismissDiffSheet()
            },
            onDownloadFile =
                if (!effectiveReadOnly && agent?.online == true && !agent.redacted) {
                    { filePath -> appController.exportFile(agent, filePath) }
                } else {
                    null
                },
            downloadingFile = downloadingFile,
        )
    }
}
