package dev.j3pf.rp

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import dagger.hilt.android.AndroidEntryPoint
import dev.j3pf.rp.data.crypto.E2eContentHub
import dev.j3pf.rp.data.net.RelayConnection
import dev.j3pf.rp.data.repo.SettingsRepository
import dev.j3pf.rp.data.secure.SecretStore
import dev.j3pf.rp.push.DirectPushService
import dev.j3pf.rp.ui.MainViewModel
import dev.j3pf.rp.ui.NavTarget
import dev.j3pf.rp.ui.nav.LockScreen
import dev.j3pf.rp.ui.nav.RpRoot
import dev.j3pf.rp.ui.theme.RpTheme
import dev.j3pf.rp.ui.theme.RpThemeChoice
import dev.j3pf.rp.ui.theme.resolveThemeChoice
import dev.j3pf.rp.util.AuthResult
import dev.j3pf.rp.util.BiometricGate
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject
import dev.j3pf.rp.data.pairing.PairingQrParser

@AndroidEntryPoint
class MainActivity : FragmentActivity() {
    private val vm: MainViewModel by viewModels()

    @Inject lateinit var gate: BiometricGate

    @Inject lateinit var secrets: SecretStore

    @Inject lateinit var settings: SettingsRepository

    @Inject lateinit var connection: RelayConnection

    private val activeThemeFlow: StateFlow<RpThemeChoice> by lazy {
        combine(vm.settings, vm.machines, vm.agents) { s, machines, agents ->
            resolveThemeChoice(s?.appTheme ?: "auto", machines, agents)
        }.distinctUntilChanged()
            .stateIn(
                scope = lifecycleScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = resolveThemeChoice(vm.settings.value?.appTheme ?: "auto", vm.machines.value, vm.agents.value),
            )
    }

    private val appLockEnabledFlow: StateFlow<Boolean> by lazy {
        vm.settings
            .map { it?.appLock == true }
            .distinctUntilChanged()
            .stateIn(
                scope = lifecycleScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = vm.settings.value?.appLock == true,
            )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIntent(intent)

        // FLAG_SECURE opcional (fase 4): sin capturas ni vista previa en recientes.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.CREATED) {
                settings.settings.collectLatest { s ->
                    if (s.flagSecure) {
                        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
                    } else {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    }
                }
            }
        }

        setContent {
            val activeTheme by activeThemeFlow.collectAsStateWithLifecycle()

            RpTheme(themeChoice = activeTheme) {
                val appLockEnabled by appLockEnabledFlow.collectAsStateWithLifecycle()
                val locked by vm.locked.collectAsStateWithLifecycle()
                val scope = rememberCoroutineScope()
                var lockMessage by remember { mutableStateOf<String?>(null) }
                val mustLock = appLockEnabled && locked && secrets.current() != null

                fun unlock() {
                    scope.launch {
                        when (
                            gate.authenticate(
                                this@MainActivity,
                                "Desbloquear RP",
                                force = true,
                                recordAuthTimestamp = false,
                            )
                        ) {
                            AuthResult.OK -> {
                                lockMessage = null
                                vm.unlock()
                            }

                            AuthResult.FAILED -> {
                                lockMessage = "Desbloqueo cancelado"
                            }

                            AuthResult.UNAVAILABLE -> {
                                lockMessage = "Configura un bloqueo de pantalla para usar el bloqueo de la app"
                            }
                        }
                    }
                }
                LaunchedEffect(mustLock) { if (mustLock) unlock() }

                if (mustLock) {
                    LockScreen(onUnlock = ::unlock, message = lockMessage)
                } else {
                    RpRoot(vm)
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        secrets.reloadIfNeeded()
        if (E2eContentHub.current() == null) {
            runCatching {
                E2eContentHub.install(secrets, machineKeyCache = secrets) { secrets.current()?.fingerprint }
            }
        }
        vm.onAppStarted()
        // Canal directo: se (re)arranca al abrir la app (el arranque desde segundo plano puede rechazarse).
        lifecycleScope.launch {
            if (secrets.current() != null && settings.current().directPush) DirectPushService.start(this@MainActivity)
        }
        connection.retryNow()
    }

    override fun onStop() {
        vm.onAppStopped()
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        intent ?: return
        when {
            intent.action == ACTION_OPEN -> {
                val promptId = intent.getStringExtra(EXTRA_PROMPT_ID)
                val agentId = intent.getStringExtra(EXTRA_AGENT_ID)
                when {
                    promptId != null -> vm.post(NavTarget.Prompt(promptId, agentId))
                    agentId != null -> vm.post(NavTarget.Agent(agentId))
                }
            }

            intent.action == Intent.ACTION_VIEW && intent.data?.scheme == "rp" -> {
                // El deep link es el mismo QR v2: se parsea con el parser compartido para no perder k/f.
                val qr = intent.dataString?.let { PairingQrParser.parse(it) }
                if (qr != null) vm.post(NavTarget.Pair(qr.url, qr.code, qr.endpointKind, qr.fingerprint))
            }
        }
    }

    companion object {
        const val ACTION_OPEN = "dev.j3pf.rp.action.OPEN"
        const val EXTRA_PROMPT_ID = "promptId"
        const val EXTRA_AGENT_ID = "agentId"
    }
}
