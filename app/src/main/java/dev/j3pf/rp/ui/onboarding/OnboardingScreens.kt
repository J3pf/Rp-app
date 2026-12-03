package dev.j3pf.rp.ui.onboarding

import javax.inject.Inject
import java.util.concurrent.atomic.AtomicBoolean
import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.j3pf.rp.data.repo.PairResult
import dev.j3pf.rp.data.repo.SessionRepository
import dev.j3pf.rp.data.repo.SettingsRepository
import dev.j3pf.rp.data.secure.Session
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@HiltViewModel
class PairViewModel
    @Inject
    constructor(
        private val session: SessionRepository,
        private val settings: SettingsRepository,
    ) : ViewModel() {
        private val _state = MutableStateFlow(PairUiState())
        val state: StateFlow<PairUiState> = _state

        fun pair(
            url: String,
            code: String,
            endpointKind: String = Session.ENDPOINT_RELAY,
            fingerprint: String? = null,
        ) {
            if (_state.value.busy) return
            _state.update { PairUiState(busy = true) }
            viewModelScope.launch {
                _state.update {
                    when (val r = session.pair(url, code, endpointKind, fingerprint)) {
                        PairResult.Success -> PairUiState(done = true)
                        is PairResult.Failure -> PairUiState(error = r.message)
                    }
                }
            }
        }

        fun pairFromUri(text: String): Boolean {
            val qr = SessionRepository.parsePairingQr(text) ?: return false
            pair(qr.url, qr.code, qr.endpointKind, qr.fingerprint)
            return true
        }

        fun clearError() = _state.update { it.copy(error = null) }

        fun finishOnboarding() {
            viewModelScope.launch { settings.setOnboardingDone(true) }
        }
    }

@Composable
fun OnboardingScreen(onStart: () -> Unit) {
    OnboardingContent(onStart = onStart, step = OnboardingStep.WELCOME)
}

/** Introducir URL + código (o llegar aquí con un deep link `rp://pair?u=…&c=…` ya relleno). */
@Composable
fun PairScreen(
    initialUrl: String?,
    initialCode: String?,
    initialEndpointKind: String = Session.ENDPOINT_RELAY,
    initialFingerprint: String? = null,
    onScan: () -> Unit,
    onPaired: () -> Unit,
    vm: PairViewModel = hiltViewModel(),
) {
    val st by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(st.done) { if (st.done) onPaired() }

    PairContent(
        state = st,
        initialUrl = initialUrl,
        initialCode = initialCode,
        onScan = onScan,
        onPair = { url, code -> vm.pair(url, code, initialEndpointKind, initialFingerprint) },
        onClearError = { vm.clearError() },
        endpointKind = initialEndpointKind,
        fingerprint = initialFingerprint,
        step = st.step,
    )
}

/** QR camera preview; pairing URI parsing and onboarding actions remain in the Android host. */
@Composable
fun ScanScreen(
    onResult: (url: String, code: String, endpointKind: String, fingerprint: String?) -> Unit,
    onManual: () -> Unit,
) {
    val context = LocalContext.current
    var granted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED,
        )
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    LaunchedEffect(Unit) { if (!granted) launcher.launch(Manifest.permission.CAMERA) }
    var invalid by remember { mutableStateOf(false) }

    if (!granted) {
        Column(
            Modifier.fillMaxSize().padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("Paso ${OnboardingStep.SCAN_QR.position} de ${OnboardingStep.ordered.size}: ${OnboardingStep.SCAN_QR.title}")
            Text("Se necesita la cámara para escanear el QR", textAlign = TextAlign.Center)
            Button(
                onClick = { launcher.launch(Manifest.permission.CAMERA) },
                Modifier.fillMaxWidth().padding(top = 16.dp).heightIn(min = 48.dp),
            ) { Text("Conceder permiso") }
            TextButton(onClick = onManual, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Escribir URL y código") }
        }
        return
    }

    val handled = remember { AtomicBoolean(false) }
    Box(Modifier.fillMaxSize()) {
        QrScannerView(
            onResult = { raw ->
                val parsed = SessionRepository.parsePairingQr(raw)
                if (parsed == null) {
                    invalid = true
                } else if (handled.compareAndSet(false, true)) {
                    onResult(parsed.url, parsed.code, parsed.endpointKind, parsed.fingerprint)
                }
            },
            onCancel = onManual,
        )
        Column(Modifier.align(Alignment.BottomCenter).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Paso ${OnboardingStep.SCAN_QR.position} de ${OnboardingStep.ordered.size}: ${OnboardingStep.SCAN_QR.title}")
            if (invalid) {
                Text(
                    "Ese QR no es de RP (rp://pair…)",
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    color = MaterialTheme.colorScheme.error,
                )
            }
            TextButton(onClick = onManual, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Escribir URL y código") }
        }
    }
}

/** Permiso de notificaciones (Android 13+) y exclusión de optimización de batería. */
@SuppressLint("BatteryLife") // Persistent relay WebSocket connection requires foreground battery optimization exemption.
@Composable
fun PermissionsScreen(
    onDone: () -> Unit,
    vm: PairViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    var notifGranted by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT < 33 ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED,
        )
    }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { notifGranted = it }
    val pm = context.getSystemService(PowerManager::class.java)
    var batteryOk by remember { mutableStateOf(pm.isIgnoringBatteryOptimizations(context.packageName)) }
    val batteryLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            batteryOk = pm.isIgnoringBatteryOptimizations(context.packageName)
        }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Paso ${OnboardingStep.PERMISSIONS.position} de ${OnboardingStep.ordered.size}: ${OnboardingStep.PERMISSIONS.title}")
        Text("Notificaciones", style = MaterialTheme.typography.headlineSmall)
        Text(
            "Sin el permiso de notificaciones no podrás recibir preguntas ni autorizaciones con la app cerrada.",
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            "Sin permiso de notificaciones, no se mostrarán cuerpos sellados en las notificaciones push del modo directo.",
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            "En iOS, los cuerpos sellados tampoco se descifran desde la extensión de notificaciones.",
            style = MaterialTheme.typography.bodyMedium,
        )
        Button(onClick = {
            if (Build.VERSION.SDK_INT >=
                33
            ) {
                notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }, enabled = !notifGranted, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(if (notifGranted) "Permiso concedido ✓" else "Permitir notificaciones")
        }
        Text("Batería", style = MaterialTheme.typography.titleLarge)
        Text(
            "El canal directo mantiene una conexión con tu relay. Para máxima fiabilidad en algunos fabricantes, " +
                "excluye RP de la optimización de batería (recomendado; con FCM es solo una sugerencia).",
            style = MaterialTheme.typography.bodyMedium,
        )
        Button(
            onClick = {
                batteryLauncher.launch(
                    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, "package:${context.packageName}".toUri()),
                )
            },
            enabled = !batteryOk,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) { Text(if (batteryOk) "Excluida de la optimización ✓" else "Excluir de la optimización de batería") }
        Button(onClick = {
            vm.finishOnboarding()
            onDone()
        }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Continuar") }
        TextButton(onClick = {
            vm.finishOnboarding()
            onDone()
        }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Ahora no") }
    }
}
