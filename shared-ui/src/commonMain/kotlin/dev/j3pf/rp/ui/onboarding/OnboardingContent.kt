package dev.j3pf.rp.ui.onboarding

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.j3pf.rp.data.secure.Session
import dev.j3pf.rp.ui.components.SurfaceCard
import dev.j3pf.rp.ui.theme.LocalRpMonoFontFamily
import dev.j3pf.rp.ui.theme.RpShapes
import dev.j3pf.rp.ui.theme.rpSemantic
import dev.j3pf.rp.ui.theme.rpSurfaces

@Composable
fun OnboardingContent(
    onStart: () -> Unit,
    modifier: Modifier = Modifier,
    step: OnboardingStep = OnboardingStep.WELCOME,
) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val primaryGlow = MaterialTheme.colorScheme.primary
    val monoFont = LocalRpMonoFontFamily.current

    Box(
        modifier =
            modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .drawBehind {
                    if (size.minDimension <= 0f) return@drawBehind
                    drawRect(
                        brush =
                            Brush.radialGradient(
                                colors =
                                    listOf(
                                        primaryGlow.copy(alpha = 0.20f),
                                        Color.Transparent,
                                    ),
                                center = Offset(size.width * 0.5f, size.height * 0.14f),
                                radius = (size.width * 0.95f).coerceAtLeast(1f),
                            ),
                    )
                },
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Surface(
                shape = RpShapes.pill,
                color = surfaces.insetBlock,
                border = BorderStroke(1.dp, surfaces.hairline),
            ) {
                Text(
                    text = "Paso ${step.position} de ${OnboardingStep.ordered.size}: ${step.title}",
                    style = MaterialTheme.typography.labelLarge,
                    fontFamily = monoFont,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                )
            }
            SurfaceCard(
                shape = RpShapes.large,
                color = surfaces.activeCard,
                modifier = Modifier.fillMaxWidth().padding(top = 20.dp),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = "RP",
                        style = MaterialTheme.typography.displayLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text =
                            "Ve y controla todos tus agentes Pi desde el móvil.\n" +
                                "Recibe preguntas y autorizaciones y respóndelas desde la propia notificación.",
                        modifier = Modifier.padding(vertical = 20.dp),
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(
                        onClick = onStart,
                        shape = RpShapes.pill,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
                    ) {
                        Text("Emparejar con mi relay", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

/** Introducir URL + código (o llegar aquí con un deep link `rp://pair?u=…&c=…` ya relleno). */
@Composable
fun PairContent(
    state: PairUiState,
    initialUrl: String?,
    initialCode: String?,
    onScan: () -> Unit,
    onPair: (url: String, code: String) -> Unit,
    onClearError: () -> Unit,
    modifier: Modifier = Modifier,
    endpointKind: String = Session.ENDPOINT_RELAY,
    fingerprint: String? = null,
    step: OnboardingStep = state.step,
) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val semantic = MaterialTheme.colorScheme.rpSemantic
    val primaryGlow = MaterialTheme.colorScheme.primary
    val monoFont = LocalRpMonoFontFamily.current
    var url by rememberSaveable { mutableStateOf(initialUrl.orEmpty()) }
    var code by rememberSaveable { mutableStateOf(initialCode.orEmpty()) }

    LaunchedEffect(initialUrl, initialCode) {
        if (!initialUrl.isNullOrBlank()) url = initialUrl
        if (!initialCode.isNullOrBlank()) code = initialCode
    }

    Box(
        modifier =
            modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .drawBehind {
                    if (size.minDimension <= 0f) return@drawBehind
                    drawRect(
                        brush =
                            Brush.radialGradient(
                                colors =
                                    listOf(
                                        primaryGlow.copy(alpha = 0.16f),
                                        Color.Transparent,
                                    ),
                                center = Offset(size.width * 0.28f, 0f),
                                radius = (size.width * 0.90f).coerceAtLeast(1f),
                            ),
                    )
                },
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                shape = RpShapes.pill,
                color = surfaces.insetBlock,
                border = BorderStroke(1.dp, surfaces.hairline),
            ) {
                Text(
                    text = "Paso ${step.position} de ${OnboardingStep.ordered.size}: ${step.title}",
                    style = MaterialTheme.typography.labelLarge,
                    fontFamily = monoFont,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                )
            }
            Text(
                text = "Emparejar dispositivo",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            SurfaceCard(
                shape = RpShapes.card,
                color = surfaces.idleCard,
                border = BorderStroke(1.dp, surfaces.hairline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "Tipo de conexión: ${pairingEndpointLabel(endpointKind)}",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text =
                            fingerprint?.takeIf { it.isNotBlank() }?.let { "Huella que se fijará: $it" }
                                ?: "Huella de máquina no incluida.",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = monoFont,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Text(
                text = "En el servidor ejecuta `rp-relay pair device` y escanea el QR, o escribe la URL y el código.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(
                onClick = onScan,
                shape = RpShapes.pill,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                enabled = !state.busy,
            ) {
                Text("Escanear código QR", fontWeight = FontWeight.SemiBold)
            }
            SurfaceCard(
                shape = RpShapes.card,
                color = surfaces.activeCard,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedTextField(
                        value = url,
                        onValueChange = {
                            url = it
                            onClearError()
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RpShapes.small,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = monoFont),
                        label = { Text("URL del relay (https://…)") },
                        singleLine = true,
                        enabled = !state.busy,
                    )
                    OutlinedTextField(
                        value = code,
                        onValueChange = {
                            code = it.uppercase()
                            onClearError()
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RpShapes.small,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = monoFont),
                        label = { Text("Código de emparejamiento") },
                        singleLine = true,
                        enabled = !state.busy,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                    )
                    state.error?.let {
                        Text(
                            text = it,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            color = semantic.danger,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    val pairEnabled = !state.busy && url.isNotBlank() && code.isNotBlank()
                    OutlinedButton(
                        onClick = { onPair(url, code) },
                        shape = RpShapes.pill,
                        border =
                            BorderStroke(
                                width = 1.dp,
                                color =
                                    if (pairEnabled) {
                                        MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                                    } else {
                                        surfaces.hairline
                                    },
                            ),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        enabled = pairEnabled,
                    ) {
                        if (state.busy) {
                            CircularProgressIndicator(
                                modifier = Modifier.padding(end = 8.dp).size(18.dp),
                                strokeWidth = 2.dp,
                            )
                        }
                        Text("Emparejar", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}
