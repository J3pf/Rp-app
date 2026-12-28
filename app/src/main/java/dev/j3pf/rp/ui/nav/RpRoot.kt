package dev.j3pf.rp.ui.nav

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.j3pf.rp.data.repo.PromptsRepository
import dev.j3pf.rp.ui.MainViewModel
import dev.j3pf.rp.ui.NavTarget
import dev.j3pf.rp.ui.agents.AgentsScreen
import dev.j3pf.rp.ui.agents.ArchivedScreen
import dev.j3pf.rp.ui.chat.ChatScreen
import dev.j3pf.rp.ui.mesh.MeshScreen
import dev.j3pf.rp.ui.newagent.NewAgentScreen
import dev.j3pf.rp.ui.onboarding.OnboardingScreen
import dev.j3pf.rp.ui.onboarding.PairScreen
import dev.j3pf.rp.ui.onboarding.PermissionsScreen
import dev.j3pf.rp.ui.onboarding.ScanScreen
import dev.j3pf.rp.ui.pending.PendingScreen
import dev.j3pf.rp.ui.promptsheet.PromptSheet
import dev.j3pf.rp.ui.settings.AboutScreen
import dev.j3pf.rp.ui.settings.AddMachineScreen
import dev.j3pf.rp.ui.settings.BatteryScreen
import dev.j3pf.rp.ui.settings.DevicesScreen
import dev.j3pf.rp.ui.settings.MachinesScreen
import dev.j3pf.rp.ui.settings.NotificationSettingsScreen
import dev.j3pf.rp.ui.settings.SecuritySettingsScreen
import dev.j3pf.rp.ui.settings.SettingsDest
import dev.j3pf.rp.ui.settings.SettingsScreen
import dev.j3pf.rp.ui.theme.LocalReducedMotion
import dev.j3pf.rp.ui.theme.RpMotion
import dev.j3pf.rp.ui.theme.rememberIsReducedMotion
import dev.j3pf.rp.ui.theme.rpSurfaces
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

@HiltViewModel
class BadgeViewModel
    @Inject
    constructor(
        prompts: PromptsRepository,
    ) : ViewModel() {
        val pending: StateFlow<Int> = prompts.open.map { it.size }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)
    }

/** Raíz de la UI: navegación tipada, barra inferior [Agentes][Pendientes (badge)][Ajustes] y hoja de respuesta global. */
@Composable
fun RpRoot(
    mainVm: MainViewModel,
    badgeVm: BadgeViewModel = hiltViewModel(),
) {
    val session by mainVm.session.collectAsStateWithLifecycle()
    val settings by mainVm.settings.collectAsStateWithLifecycle()
    val sheetPrompt by mainVm.sheetPrompt.collectAsStateWithLifecycle()
    val target by mainVm.target.collectAsStateWithLifecycle()
    val pendingCount by badgeVm.pending.collectAsStateWithLifecycle()
    val nav = rememberNavController()
    var pendingPairTarget by remember { mutableStateOf<NavTarget.Pair?>(null) }

    // Esperamos a que carguen los ajustes para no parpadear entre onboarding y agentes.
    val loaded = settings ?: return

    val start: Any =
        when {
            session == null -> OnboardingRoute
            !loaded.onboardingDone -> PermissionsRoute
            else -> AgentsRoute
        }

    var selectedSplitAgentId by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedSplitReadOnly by rememberSaveable { mutableStateOf(false) }
    var pendingNewAgentPrompt by rememberSaveable { mutableStateOf<String?>(null) }

    // Si se pierde o reemplaza la sesión (cerrar sesión / revocación / re-emparejamiento) limpiamos el panel split.
    val sessionKey = session?.let { "${it.relayId}:${it.deviceId}" }
    var lastSessionKey by rememberSaveable { mutableStateOf(sessionKey) }
    var hadSession by remember { mutableStateOf(session != null) }
    LaunchedEffect(sessionKey) {
        if (shouldClearSplitSelectionForSession(lastSessionKey, sessionKey)) {
            selectedSplitAgentId = null
            selectedSplitReadOnly = false
        }
        lastSessionKey = sessionKey
        if (sessionKey != null) {
            hadSession = true
        } else if (hadSession) {
            hadSession = false
            nav.navigate(OnboardingRoute) { popUpTo(nav.graph.findStartDestination().id) { inclusive = true } }
        }
    }

    val backStack by nav.currentBackStackEntryAsState()
    val dest = backStack?.destination
    val showBar =
        dest?.hasRoute<AgentsRoute>() == true ||
            dest?.hasRoute<MeshRoute>() == true ||
            dest?.hasRoute<PendingRoute>() == true ||
            dest?.hasRoute<SettingsRoute>() == true

    val reducedMotion = rememberIsReducedMotion()

    fun isBottomTab(d: androidx.navigation.NavDestination?): Boolean =
        d?.hasRoute<AgentsRoute>() == true ||
            d?.hasRoute<MeshRoute>() == true ||
            d?.hasRoute<PendingRoute>() == true ||
            d?.hasRoute<SettingsRoute>() == true

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isExpanded = isMasterDetailWidth(maxWidth.value)
        var wasExpanded by rememberSaveable { mutableStateOf(isExpanded) }

        // Migrar el chat activo entre compacto (< 840dp) y split (>= 840dp) al rotar o plegar la pantalla.
        LaunchedEffect(isExpanded, backStack) {
            val entry = backStack ?: return@LaunchedEffect
            val transition =
                resolveMasterDetailTransition(
                    wasExpanded = wasExpanded,
                    isExpanded = isExpanded,
                    isOnAgentsRoute = entry.destination.hasRoute<AgentsRoute>(),
                    chatRoute =
                        if (entry.destination.hasRoute<ChatRoute>()) {
                            runCatching { entry.toRoute<ChatRoute>() }.getOrNull()
                        } else {
                            null
                        },
                    selectedSplitAgentId = selectedSplitAgentId,
                    selectedSplitReadOnly = selectedSplitReadOnly,
                )
            wasExpanded = isExpanded
            when (transition) {
                is MasterDetailTransition.EnterSplit -> {
                    selectedSplitAgentId = transition.agentId
                    selectedSplitReadOnly = transition.readOnly
                    nav.navigate(AgentsRoute) {
                        popUpTo<ChatRoute> { inclusive = true }
                        launchSingleTop = true
                    }
                }

                is MasterDetailTransition.ExitSplitToChat -> {
                    nav.navigate(ChatRoute(transition.agentId, readOnly = transition.readOnly)) {
                        launchSingleTop = true
                    }
                }

                MasterDetailTransition.None -> Unit
            }
        }

        // Destinos pedidos desde notificaciones / deep links.
        LaunchedEffect(target, session, isExpanded) {
            val t = target ?: return@LaunchedEffect
            when (t) {
                is NavTarget.Pair -> {
                    if (session == null) {
                        nav.navigate(PairRoute(t.url, t.code, t.endpointKind, t.fingerprint))
                    } else {
                        pendingPairTarget = t
                    }
                    mainVm.consumeTarget()
                }

                is NavTarget.Agent -> {
                    if (session != null) {
                        if (isExpanded) {
                            selectedSplitAgentId = t.agentId
                            selectedSplitReadOnly = false
                            nav.navigate(AgentsRoute) {
                                popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        } else {
                            nav.navigate(ChatRoute(t.agentId)) {
                                popUpTo<ChatRoute> { inclusive = true }
                                launchSingleTop = true
                            }
                        }
                        mainVm.consumeTarget()
                    }
                }

                is NavTarget.Prompt -> {
                    if (session != null) {
                        t.agentId?.let { id ->
                            if (isExpanded) {
                                selectedSplitAgentId = id
                                selectedSplitReadOnly = false
                                nav.navigate(AgentsRoute) {
                                    popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            } else {
                                nav.navigate(ChatRoute(id)) {
                                    popUpTo<ChatRoute> { inclusive = true }
                                    launchSingleTop = true
                                }
                            }
                        }
                        mainVm.openPrompt(t.promptId)
                        mainVm.consumeTarget()
                    }
                }
            }
        }

        CompositionLocalProvider(LocalReducedMotion provides reducedMotion) {
            Scaffold(
                bottomBar = {
                    AnimatedVisibility(
                        visible = showBar && !isExpanded,
                        enter =
                            slideInVertically(
                                initialOffsetY = { it },
                                animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing),
                            ) + fadeIn(animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing)),
                        exit =
                            slideOutVertically(
                                targetOffsetY = { it },
                                animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing),
                            ) + fadeOut(animationSpec = tween(durationMillis = 160, easing = FastOutSlowInEasing)),
                    ) {
                        BottomBar(nav, pendingCount)
                    }
                },
            ) { padding ->
                Row(
                    modifier =
                        Modifier
                            .padding(padding)
                            .consumeWindowInsets(padding)
                            .fillMaxSize(),
                ) {
                    if (showBar && isExpanded) {
                        val activeTab =
                            when {
                                dest.hasRoute<AgentsRoute>() -> AppTab.AGENTS
                                dest.hasRoute<MeshRoute>() -> AppTab.MESH
                                dest.hasRoute<PendingRoute>() -> AppTab.PENDING
                                dest.hasRoute<SettingsRoute>() -> AppTab.SETTINGS
                                else -> AppTab.AGENTS
                            }
                        AppNavigationRail(
                            selectedTab = activeTab,
                            pending = pendingCount,
                            onSelectTab = { tab ->
                                nav.navigate(tab.route) {
                                    popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                        )
                    }
                    NavHost(
                        navController = nav,
                        startDestination = start,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        enterTransition = {
                            if (reducedMotion) {
                                EnterTransition.None
                            } else if (isBottomTab(initialState.destination) && isBottomTab(targetState.destination)) {
                                RpMotion.tabEnter
                            } else {
                                RpMotion.detailEnter
                            }
                        },
                        exitTransition = {
                            if (reducedMotion) {
                                ExitTransition.None
                            } else if (isBottomTab(initialState.destination) && isBottomTab(targetState.destination)) {
                                RpMotion.tabExit
                            } else {
                                RpMotion.detailExit
                            }
                        },
                        popEnterTransition = {
                            if (reducedMotion) {
                                EnterTransition.None
                            } else if (isBottomTab(initialState.destination) && isBottomTab(targetState.destination)) {
                                RpMotion.tabEnter
                            } else {
                                RpMotion.detailPopEnter
                            }
                        },
                        popExitTransition = {
                            if (reducedMotion) {
                                ExitTransition.None
                            } else if (isBottomTab(initialState.destination) && isBottomTab(targetState.destination)) {
                                RpMotion.tabExit
                            } else {
                                RpMotion.detailPopExit
                            }
                        },
                    ) {
                        composable<OnboardingRoute> { OnboardingScreen(onStart = { nav.navigate(ScanRoute) }) }
                        composable<ScanRoute> {
                            ScanScreen(
                                onResult = { u, c, kind, fp ->
                                    nav.navigate(PairRoute(u, c, kind, fp)) { popUpTo<ScanRoute> { inclusive = true } }
                                },
                                onManual = { nav.navigate(PairRoute()) { popUpTo<ScanRoute> { inclusive = true } } },
                            )
                        }
                        composable<PairRoute> { e ->
                            val r = e.toRoute<PairRoute>()
                            PairScreen(
                                initialUrl = r.url,
                                initialCode = r.code,
                                initialEndpointKind = r.endpointKind,
                                initialFingerprint = r.fingerprint,
                                onScan = { nav.navigate(ScanRoute) },
                                onPaired = {
                                    selectedSplitAgentId = null
                                    selectedSplitReadOnly = false
                                    val next = if (loaded.onboardingDone) AgentsRoute else PermissionsRoute
                                    nav.navigate(next) {
                                        popUpTo(nav.graph.findStartDestination().id) { inclusive = true }
                                    }
                                },
                            )
                        }
                        composable<PermissionsRoute> {
                            PermissionsScreen(onDone = { nav.navigate(AgentsRoute) { popUpTo(nav.graph.id) { inclusive = true } } })
                        }
                        composable<AgentsRoute> {
                            if (isExpanded) {
                                SplitAgentsPane(
                                    selectedAgentId = selectedSplitAgentId,
                                    selectedReadOnly = selectedSplitReadOnly,
                                    onSelectAgent = { id, ro ->
                                        selectedSplitAgentId = id
                                        selectedSplitReadOnly = ro
                                    },
                                    onClearSelection = {
                                        selectedSplitAgentId = null
                                        selectedSplitReadOnly = false
                                    },
                                    onAgentForgotten = { forgottenId ->
                                        if (selectedSplitAgentId == forgottenId) {
                                            selectedSplitAgentId = null
                                            selectedSplitReadOnly = false
                                        }
                                    },
                                    onNewAgent = {
                                        pendingNewAgentPrompt = null
                                        nav.navigate(NewAgentRoute)
                                    },
                                    onNewAgentWithDraft = { draft ->
                                        pendingNewAgentPrompt = draft.takeIf { it.isNotBlank() }
                                        nav.navigate(NewAgentRoute)
                                    },
                                    onOpenArchived = { nav.navigate(ArchivedAgentsRoute) },
                                    onOpenPrompt = mainVm::openPrompt,
                                    onRepair = { nav.navigate(ScanRoute) },
                                    mainVm = mainVm,
                                )
                            } else {
                                AgentsScreen(
                                    onOpenChat = { nav.navigate(ChatRoute(it)) },
                                    onNewAgent = {
                                        pendingNewAgentPrompt = null
                                        nav.navigate(NewAgentRoute)
                                    },
                                    onNewAgentWithDraft = { draft ->
                                        pendingNewAgentPrompt = draft.takeIf { it.isNotBlank() }
                                        nav.navigate(NewAgentRoute)
                                    },
                                    onOpenArchived = { nav.navigate(ArchivedAgentsRoute) },
                                    onAgentForgotten = { forgottenId ->
                                        if (selectedSplitAgentId == forgottenId) {
                                            selectedSplitAgentId = null
                                            selectedSplitReadOnly = false
                                        }
                                    },
                                    onRepair = { nav.navigate(ScanRoute) },
                                    mainVm = mainVm,
                                )
                            }
                        }
                        composable<ArchivedAgentsRoute> {
                            ArchivedScreen(
                                onBack = { nav.popBackStack() },
                                onOpenChat = { agentId ->
                                    if (isExpanded) {
                                        selectedSplitAgentId = agentId
                                        selectedSplitReadOnly = true
                                        nav.navigate(AgentsRoute) {
                                            popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                            launchSingleTop = true
                                            restoreState = true
                                        }
                                    } else {
                                        nav.navigate(ChatRoute(agentId, readOnly = true))
                                    }
                                },
                            )
                        }
                        composable<MeshRoute> {
                            MeshScreen(
                                onOpenChat = { agentId ->
                                    if (isExpanded) {
                                        selectedSplitAgentId = agentId
                                        selectedSplitReadOnly = false
                                        nav.navigate(AgentsRoute) {
                                            popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                            launchSingleTop = true
                                            restoreState = true
                                        }
                                    } else {
                                        nav.navigate(ChatRoute(agentId))
                                    }
                                },
                            )
                        }
                        composable<PendingRoute> { PendingScreen(onOpenPrompt = mainVm::openPrompt) }
                        composable<SettingsRoute> {
                            SettingsScreen(
                                nav = { d ->
                                    nav.navigate(
                                        when (d) {
                                            SettingsDest.Devices -> DevicesRoute
                                            SettingsDest.Machines -> MachinesRoute
                                            SettingsDest.AddMachine -> AddMachineRoute
                                            SettingsDest.Notifications -> NotificationSettingsRoute
                                            SettingsDest.Security -> SecuritySettingsRoute
                                            SettingsDest.Battery -> BatteryRoute
                                            SettingsDest.About -> AboutRoute
                                        },
                                    )
                                },
                                onLoggedOut = {},
                                onRepair = { nav.navigate(ScanRoute) },
                            )
                        }
                        composable<ChatRoute> { entry ->
                            val route = entry.toRoute<ChatRoute>()
                            val agentId = route.agentId
                            val expiredQuickTunnel by mainVm.isLikelyExpiredQuickTunnel.collectAsStateWithLifecycle()
                            ChatScreen(
                                onBack = { nav.popBackStack() },
                                onSwitchAgent = { targetId ->
                                    if (targetId != agentId) {
                                        nav.navigate(ChatRoute(targetId)) {
                                            popUpTo<ChatRoute> { inclusive = true }
                                            launchSingleTop = true
                                        }
                                    }
                                },
                                onOpenPrompt = mainVm::openPrompt,
                                readOnly = route.readOnly,
                                expiredQuickTunnel = expiredQuickTunnel,
                                onRepair = { nav.navigate(ScanRoute) },
                            )
                        }
                        composable<NewAgentRoute> {
                            NewAgentScreen(
                                initialPrompt = pendingNewAgentPrompt,
                                onBack = {
                                    pendingNewAgentPrompt = null
                                    nav.popBackStack()
                                },
                                onCreated = {
                                    pendingNewAgentPrompt = null
                                    nav.popBackStack()
                                },
                            )
                        }
                        composable<DevicesRoute> { DevicesScreen(onBack = { nav.popBackStack() }) }
                        composable<MachinesRoute> { MachinesScreen(onBack = { nav.popBackStack() }) }
                        composable<AddMachineRoute> { AddMachineScreen(onBack = { nav.popBackStack() }) }
                        composable<NotificationSettingsRoute> { NotificationSettingsScreen(onBack = { nav.popBackStack() }) }
                        composable<SecuritySettingsRoute> { SecuritySettingsScreen(onBack = { nav.popBackStack() }) }
                        composable<BatteryRoute> { BatteryScreen(onBack = { nav.popBackStack() }) }
                        composable<AboutRoute> { AboutScreen(onBack = { nav.popBackStack() }) }
                    }
                }
            }
        }
    }

    sheetPrompt?.let { id -> PromptSheet(promptId = id, onDismiss = mainVm::closePrompt) }

    pendingPairTarget?.let { pending ->
        AlertDialog(
            onDismissRequest = { pendingPairTarget = null },
            title = { Text("Reemplazar sesión actual") },
            text = {
                Text(
                    "Ya tienes una sesión activa. ¿Quieres reemplazarla y vincular este dispositivo con ${pending.url}?",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingPairTarget = null
                        nav.navigate(PairRoute(pending.url, pending.code, pending.endpointKind, pending.fingerprint))
                    },
                ) {
                    Text("Continuar")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingPairTarget = null }) {
                    Text("Cancelar")
                }
            },
        )
    }
}

@Composable
internal fun BottomBar(
    nav: NavHostController,
    pending: Int,
) {
    val entry by nav.currentBackStackEntryAsState()
    val dest = entry?.destination
    val activeTab =
        when {
            dest?.hasRoute<AgentsRoute>() == true -> AppTab.AGENTS
            dest?.hasRoute<MeshRoute>() == true -> AppTab.MESH
            dest?.hasRoute<PendingRoute>() == true -> AppTab.PENDING
            dest?.hasRoute<SettingsRoute>() == true -> AppTab.SETTINGS
            else -> AppTab.AGENTS
        }
    AppBottomBar(
        selectedTab = activeTab,
        pending = pending,
        onSelectTab = { tab ->
            nav.navigate(tab.route) {
                popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                launchSingleTop = true
                restoreState = true
            }
        },
    )
}

internal fun shouldClearSplitSelectionForSession(
    previousSessionKey: String?,
    currentSessionKey: String?,
): Boolean = currentSessionKey == null || currentSessionKey != previousSessionKey

@Composable
private fun SplitAgentsPane(
    selectedAgentId: String?,
    selectedReadOnly: Boolean,
    onSelectAgent: (String, Boolean) -> Unit,
    onClearSelection: () -> Unit,
    onAgentForgotten: ((String) -> Unit)? = null,
    onNewAgent: () -> Unit,
    onNewAgentWithDraft: ((String) -> Unit)? = null,
    onOpenArchived: () -> Unit,
    onOpenPrompt: (String) -> Unit,
    onRepair: (() -> Unit)? = null,
    mainVm: MainViewModel,
) {
    val detailNav = rememberNavController()
    val detailBackStack by detailNav.currentBackStackEntryAsState()

    LaunchedEffect(selectedAgentId, selectedReadOnly) {
        if (selectedAgentId == null) {
            if (detailBackStack?.destination?.hasRoute<DetailEmptyRoute>() != true) {
                detailNav.popBackStack<DetailEmptyRoute>(inclusive = false)
            }
        } else {
            val currentChat =
                if (detailBackStack?.destination?.hasRoute<ChatRoute>() == true) {
                    runCatching { detailBackStack?.toRoute<ChatRoute>() }.getOrNull()
                } else {
                    null
                }
            if (currentChat == null || currentChat.agentId != selectedAgentId || currentChat.readOnly != selectedReadOnly) {
                detailNav.navigate(ChatRoute(selectedAgentId, readOnly = selectedReadOnly)) {
                    popUpTo<DetailEmptyRoute> { inclusive = false }
                    launchSingleTop = true
                }
            }
        }
    }

    Row(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier =
                Modifier
                    .width(MASTER_LIST_WIDTH_DP)
                    .fillMaxHeight(),
        ) {
            AgentsScreen(
                onOpenChat = { id -> onSelectAgent(id, false) },
                onNewAgent = onNewAgent,
                onNewAgentWithDraft = onNewAgentWithDraft,
                onOpenArchived = onOpenArchived,
                selectedAgentId = selectedAgentId,
                onAgentForgotten = onAgentForgotten,
                onRepair = onRepair,
                mainVm = mainVm,
            )
        }
        VerticalDivider(color = MaterialTheme.colorScheme.rpSurfaces.hairline)
        Box(
            modifier =
                Modifier
                    .weight(1f)
                    .fillMaxHeight(),
        ) {
            NavHost(
                navController = detailNav,
                startDestination = DetailEmptyRoute,
                modifier = Modifier.fillMaxSize(),
                enterTransition = { EnterTransition.None },
                exitTransition = { ExitTransition.None },
                popEnterTransition = { EnterTransition.None },
                popExitTransition = { ExitTransition.None },
            ) {
                composable<DetailEmptyRoute> {
                    MasterDetailEmptyPane(onNewAgent = onNewAgent)
                }
                composable<ChatRoute> { entry ->
                    val route = entry.toRoute<ChatRoute>()
                    val expiredQuickTunnel by mainVm.isLikelyExpiredQuickTunnel.collectAsStateWithLifecycle()
                    ChatScreen(
                        onBack = onClearSelection,
                        onSwitchAgent = { targetId -> onSelectAgent(targetId, false) },
                        onOpenPrompt = onOpenPrompt,
                        readOnly = route.readOnly,
                        showBackButton = false,
                        expiredQuickTunnel = expiredQuickTunnel,
                        onRepair = onRepair,
                    )
                }
            }
        }
    }
}
