package dev.j3pf.rp

import android.app.Application
import android.util.Log
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import dagger.hilt.android.HiltAndroidApp
import dev.j3pf.rp.data.crypto.E2eContentHub
import dev.j3pf.rp.data.net.RelayConnection
import dev.j3pf.rp.data.ports.BiometricAuthorizer
import dev.j3pf.rp.data.ports.HeldDraftStore
import dev.j3pf.rp.data.repo.AgentsRepository
import dev.j3pf.rp.data.repo.AttachmentsRepository
import dev.j3pf.rp.data.repo.HostRepository
import dev.j3pf.rp.data.repo.MachinesRepository
import dev.j3pf.rp.data.repo.PromptsRepository
import dev.j3pf.rp.data.secure.SecretStore
import dev.j3pf.rp.di.AppScope
import dev.j3pf.rp.protocol.AppHello
import dev.j3pf.rp.protocol.AppInfo
import dev.j3pf.rp.protocol.ContentCodec
import dev.j3pf.rp.protocol.Envelope
import dev.j3pf.rp.protocol.MsgType
import dev.j3pf.rp.push.NotificationChannels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltAndroidApp
class RpApp :
    Application(),
    Configuration.Provider {
    @Inject lateinit var workerFactory: HiltWorkerFactory

    @Inject lateinit var connection: RelayConnection

    @Inject lateinit var machines: MachinesRepository

    @Inject lateinit var agents: AgentsRepository

    @Inject lateinit var prompts: PromptsRepository

    @Inject lateinit var hosts: HostRepository

    @Inject lateinit var attachments: AttachmentsRepository

    @Inject lateinit var channels: NotificationChannels

    @Inject lateinit var biometricAuthorizer: BiometricAuthorizer

    @Inject lateinit var secrets: SecretStore

    @Inject lateinit var heldDraftStore: HeldDraftStore

    @Inject
    @AppScope
    lateinit var appScope: CoroutineScope

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(workerFactory).build()

    override fun onCreate() {
        super.onCreate()
        channels.ensureServiceChannel()
        // Direct Mode & E2E: preload cached machine pubkeys so cold-start FCM wake-ups can derive
        // content keys immediately before any WebSocket app.welcome frame arrives. Guard against
        // transient Android Keystore errors so Application.onCreate() never crash-loops.
        runCatching {
            E2eContentHub.install(
                store = secrets,
                machineKeyCache = secrets,
                machinePinStore = secrets,
            ) { secrets.current()?.fingerprint }
        }.onFailure { err ->
            Log.w("RpApp", "Deferred E2E install after transient Keystore error", err)
        }
        // Un solo punto de enganche: `Envelope.parse` pasa cada cuerpo por aquí antes de que lo vea
        // ningún consumidor, así que esto alimenta el directorio de claves (`app.welcome`,
        // `machines.update`, `agents.update`) y descifra el contenido en la misma pasada.
        //
        // Debe asignarse SIEMPRE, fuera de cualquier rama de éxito: si un mensaje no se puede abrir,
        // el directorio tiene que seguir aprendiendo las claves que lo arreglarían en el siguiente.
        // Si alguien mueve esto dentro de un `if (ok)`, el canal deja de auto-repararse y vuelve a caer
        // en silencio al modo claro.
        ContentCodec.unseal = E2eContentHub::resolve
        E2eContentHub.onDirectoryUsable = hello@{
            val session = secrets.current() ?: return@hello
            if (!connection.isConnected) return@hello
            connection.send(
                Envelope.of(
                    MsgType.APP_HELLO,
                    AppHello(session.deviceId, AppInfo(BuildConfig.VERSION_NAME), caps = E2eContentHub.advertisedCaps()),
                ),
            )
        }
        // Los repositorios escuchan el bus de mensajes del relay y mantienen Room al día.
        machines.start()
        agents.start()
        prompts.start()
        hosts.start()
        connection.attach()
        appScope.launch(Dispatchers.IO) {
            val relayId = secrets.current()?.relayId
            if (relayId != null) {
                heldDraftStore.markAllLostForRelay(relayId)
            }
            attachments.cleanup()
        }
    }
}
