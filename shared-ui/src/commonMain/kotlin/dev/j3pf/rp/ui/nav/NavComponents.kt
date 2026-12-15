package dev.j3pf.rp.ui.nav

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.j3pf.rp.ui.theme.RpShapes
import dev.j3pf.rp.ui.theme.rpSemantic
import dev.j3pf.rp.ui.theme.rpSurfaces

val MASTER_DETAIL_BREAKPOINT_DP: Dp = 840.dp
val MASTER_LIST_WIDTH_DP: Dp = 360.dp

fun isMasterDetailWidth(widthDp: Float): Boolean = widthDp >= MASTER_DETAIL_BREAKPOINT_DP.value

sealed interface MasterDetailTransition {
    data object None : MasterDetailTransition

    data class EnterSplit(
        val agentId: String,
        val readOnly: Boolean,
    ) : MasterDetailTransition

    data class ExitSplitToChat(
        val agentId: String,
        val readOnly: Boolean,
    ) : MasterDetailTransition
}

fun resolveMasterDetailTransition(
    wasExpanded: Boolean,
    isExpanded: Boolean,
    isOnAgentsRoute: Boolean,
    chatRoute: ChatRoute?,
    selectedSplitAgentId: String?,
    selectedSplitReadOnly: Boolean,
): MasterDetailTransition =
    when {
        isExpanded && chatRoute != null ->
            MasterDetailTransition.EnterSplit(
                agentId = chatRoute.agentId,
                readOnly = chatRoute.readOnly,
            )

        wasExpanded && !isExpanded && isOnAgentsRoute && selectedSplitAgentId != null ->
            MasterDetailTransition.ExitSplitToChat(
                agentId = selectedSplitAgentId,
                readOnly = selectedSplitReadOnly,
            )

        else -> MasterDetailTransition.None
    }

enum class AppTab(
    val route: Any,
    val label: String,
) {
    AGENTS(AgentsRoute, "Agentes"),
    MESH(MeshRoute, "Red"),
    PENDING(PendingRoute, "Pendientes"),
    SETTINGS(SettingsRoute, "Ajustes"),
}

@Composable
fun AppBottomBar(
    selectedTab: AppTab,
    modifier: Modifier = Modifier,
    pending: Int = 0,
    onSelectTab: (AppTab) -> Unit = {},
) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val strokeColor = surfaces.hairline
    val primaryColor = MaterialTheme.colorScheme.primary
    val selectedIndex = AppTab.entries.indexOf(selectedTab).coerceAtLeast(0)
    val tabCount = AppTab.entries.size

    Surface(
        modifier =
            modifier.drawWithContent {
                drawContent()
                if (size.minDimension <= 0f) return@drawWithContent
                drawLine(
                    color = strokeColor,
                    start = Offset(0f, 0f),
                    end = Offset(size.width, 0f),
                    strokeWidth = 1.dp.toPx(),
                )
                if (tabCount > 0) {
                    val slotWidth = size.width / tabCount
                    val barWidth = (slotWidth * 0.42f).coerceAtMost(44.dp.toPx())
                    val left = selectedIndex * slotWidth + (slotWidth - barWidth) / 2f
                    val barHeight = 2.dp.toPx()
                    drawRoundRect(
                        color = primaryColor,
                        topLeft = Offset(left, 0f),
                        size = Size(barWidth, barHeight),
                        cornerRadius = CornerRadius(barHeight, barHeight),
                    )
                }
            },
        color = MaterialTheme.colorScheme.background,
        tonalElevation = 0.dp,
    ) {
        NavigationBar(
            containerColor = Color.Transparent,
            tonalElevation = 0.dp,
        ) {
            AppTab.entries.forEach { tab ->
                val selected = tab == selectedTab
                NavigationBarItem(
                    selected = selected,
                    alwaysShowLabel = true,
                    onClick = { onSelectTab(tab) },
                    icon = { AppTabIcon(tab = tab, pending = pending) },
                    label = {
                        Text(
                            text = tab.label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        )
                    },
                    colors =
                        NavigationBarItemDefaults.colors(
                            selectedIconColor = MaterialTheme.colorScheme.onSurface,
                            selectedTextColor = MaterialTheme.colorScheme.onSurface,
                            indicatorColor = Color.Transparent,
                            unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                            unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                        ),
                )
            }
        }
    }
}

@Composable
fun AppNavigationRail(
    selectedTab: AppTab,
    modifier: Modifier = Modifier,
    pending: Int = 0,
    onSelectTab: (AppTab) -> Unit = {},
) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val strokeColor = surfaces.hairline
    Surface(
        modifier =
            modifier
                .fillMaxHeight()
                .drawBehind {
                    drawLine(
                        color = strokeColor,
                        start = Offset(size.width, 0f),
                        end = Offset(size.width, size.height),
                        strokeWidth = 1.dp.toPx(),
                    )
                },
        color = surfaces.elevatedDeck,
        tonalElevation = 2.dp,
    ) {
        NavigationRail(
            containerColor = Color.Transparent,
            windowInsets = WindowInsets(0, 0, 0, 0),
            modifier = Modifier.padding(vertical = 8.dp),
        ) {
            AppTab.entries.forEach { tab ->
                val selected = tab == selectedTab
                NavigationRailItem(
                    selected = selected,
                    alwaysShowLabel = true,
                    onClick = { onSelectTab(tab) },
                    icon = { AppTabIcon(tab = tab, pending = pending) },
                    label = {
                        Text(
                            text = tab.label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.Medium,
                        )
                    },
                    colors =
                        NavigationRailItemDefaults.colors(
                            selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            selectedTextColor = MaterialTheme.colorScheme.primary,
                            indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                            unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        ),
                )
            }
        }
    }
}

@Composable
private fun AppTabIcon(
    tab: AppTab,
    pending: Int,
) {
    val semantic = MaterialTheme.colorScheme.rpSemantic
    when (tab) {
        AppTab.PENDING -> {
            BadgedBox(
                badge = {
                    if (pending > 0) {
                        Badge(containerColor = semantic.warning) {
                            Text("$pending", color = semantic.onWarning)
                        }
                    }
                },
            ) {
                Icon(Icons.Filled.Inbox, contentDescription = tab.label)
            }
        }

        AppTab.AGENTS -> {
            Icon(Icons.Filled.SmartToy, contentDescription = tab.label)
        }

        AppTab.MESH -> {
            Icon(Icons.Filled.Hub, contentDescription = tab.label)
        }

        AppTab.SETTINGS -> {
            Icon(Icons.Filled.Settings, contentDescription = tab.label)
        }
    }
}

@Composable
fun MasterDetailEmptyPane(
    modifier: Modifier = Modifier,
    onNewAgent: (() -> Unit)? = null,
) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Box(
            modifier = Modifier.fillMaxSize().padding(32.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Surface(
                    shape = RpShapes.large,
                    color = surfaces.elevatedDeck,
                    tonalElevation = 1.dp,
                ) {
                    Icon(
                        imageVector = Icons.Filled.SmartToy,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(18.dp).size(32.dp),
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Selecciona un agente",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = "Elige una sesión de la lista para ver su chat y herramientas en tiempo real aquí.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                if (onNewAgent != null) {
                    Spacer(Modifier.height(4.dp))
                    FilledTonalButton(onClick = onNewAgent) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("Nuevo agente")
                    }
                }
            }
        }
    }
}

/** Pantalla de bloqueo biométrico de la app (fase 4). */
@Composable
fun LockScreen(
    onUnlock: () -> Unit,
    message: String? = null,
) {
    Surface(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("RP bloqueada", style = MaterialTheme.typography.headlineMedium)
                message?.let { Text(it, Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.error) }
                Button(onClick = onUnlock, Modifier.padding(top = 24.dp)) { Text("Desbloquear") }
            }
        }
    }
}
