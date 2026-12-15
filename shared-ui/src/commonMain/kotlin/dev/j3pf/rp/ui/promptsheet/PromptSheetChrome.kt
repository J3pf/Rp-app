package dev.j3pf.rp.ui.promptsheet

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.j3pf.rp.ui.components.RpModalBottomSheet
import dev.j3pf.rp.ui.components.SurfaceCard
import dev.j3pf.rp.ui.theme.RpShapes
import dev.j3pf.rp.ui.theme.rpSemantic
import dev.j3pf.rp.ui.theme.rpSurfaces

sealed interface PromptSheetChromeState {
    data object Content : PromptSheetChromeState

    data object AlreadyResolved : PromptSheetChromeState

    data class Queued(
        val message: String,
    ) : PromptSheetChromeState

    data object PromptMissing : PromptSheetChromeState
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PromptSheetChrome(
    state: PromptSheetChromeState,
    onDismissRequest: () -> Unit,
    errorMessage: String? = null,
    authMessage: String? = null,
    content: @Composable () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val semantic = MaterialTheme.colorScheme.rpSemantic

    RpModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
                .navigationBarsPadding(),
        ) {
            when (state) {
                PromptSheetChromeState.AlreadyResolved -> {
                    PromptSheetStatusCard(
                        message = "Ya respondido en otro lugar",
                        containerColor = surfaces.idleCard,
                        borderColor = surfaces.hairline,
                    )
                }

                PromptSheetChromeState.Content -> {
                    content()
                    errorMessage?.let {
                        PromptSheetNoticeBanner(
                            message = it,
                            accentColor = semantic.danger,
                        )
                    }
                    authMessage?.let {
                        PromptSheetNoticeBanner(
                            message = it,
                            accentColor = semantic.danger,
                        )
                    }
                }

                is PromptSheetChromeState.Queued -> {
                    PromptSheetStatusCard(
                        message = state.message,
                        containerColor = surfaces.idleCard,
                        borderColor = surfaces.hairline,
                    )
                }

                PromptSheetChromeState.PromptMissing -> {
                    PromptSheetStatusCard(
                        message = "Esta pregunta ya no está abierta",
                        containerColor = surfaces.idleCard,
                        borderColor = surfaces.hairline,
                    )
                }
            }
        }
    }
}

@Composable
private fun PromptSheetStatusCard(
    message: String,
    containerColor: Color,
    borderColor: Color,
) {
    SurfaceCard(
        shape = RpShapes.card,
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(16.dp),
        )
    }
}

@Composable
private fun PromptSheetNoticeBanner(
    message: String,
    accentColor: Color,
) {
    Surface(
        shape = RpShapes.small,
        color = accentColor.copy(alpha = 0.10f),
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.28f)),
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
    ) {
        Text(
            text = message,
            color = accentColor,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
        )
    }
}
