package dev.j3pf.rp.data.crypto

import dev.j3pf.rp.client.ws.RelayLock
import dev.j3pf.rp.data.ports.SecureCrypto
import dev.j3pf.rp.data.secure.SecretKeyValueBacking
import dev.j3pf.rp.data.secure.SecretReadResult
import dev.j3pf.rp.data.secure.TransientSecretStoreException
import dev.j3pf.rp.protocol.Answer
import dev.j3pf.rp.protocol.MsgType
import dev.j3pf.rp.protocol.TextOrSealed
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.concurrent.Volatile

/**
 * Guarda el par E2E del dispositivo en el almacén cifrado del propio dispositivo.
 *
 * El blob va cifrado con la misma clave maestra (Keystore / Keychain) que protege el token del dispositivo:
 * si ese almacén se pierde, se pierde el par y hay que re-emparejar, exactamente como el histórico cifrado.
 */
class EncryptedDeviceKeyStore(
    private val backing: SecretKeyValueBacking,
    private val crypto: SecureCrypto,
) : DeviceKeyStore {
    override fun readDeviceKey(tag: String): String? =
        when (val res = backing.read(tag)) {
            SecretReadResult.NotFound -> null
            is SecretReadResult.TransientError ->
                throw TransientSecretStoreException("Transient error reading device key", res.cause)
            is SecretReadResult.Found -> {
                val decrypted =
                    try {
                        crypto.decrypt(tag, res.value)
                    } catch (err: TransientSecretStoreException) {
                        throw err
                    } catch (err: Throwable) {
                        throw TransientSecretStoreException("Failed to decrypt persisted device key", err)
                    }
                decrypted ?: throw TransientSecretStoreException("Failed to decrypt persisted device key")
            }
        }

    override fun writeDeviceKey(
        tag: String,
        value: String,
    ) {
        backing.putString(tag, crypto.encrypt(tag, value))
    }
}

/**
 * Punto de instalación del cifrado de contenido en la app.
 *
 * El protocolo parsea sobres y no puede conocer claves, así que aquí se registra el resolutor: a partir
 * de este momento los campos sellados llegan a los repositorios ya descifrados, y el contenido que no se
 * puede abrir (sin clave del par, AAD que no cuadra) se queda como vino.
 *
 * Es idempotente y silencioso: sin par de claves la app sigue funcionando en claro.
 */
object E2eContentHub {
    private val lock = RelayLock()
    private val installLock = RelayLock()

    @Volatile
    private var codec: E2eContent? = null

    @Volatile
    var onDirectoryUsable: (() -> Unit)? = null

    private val directoryUsableListeners = mutableListOf<() -> Unit>()

    private var announced = false

    private val mutableUnsealFailures = MutableStateFlow(0)

    /** Reactive mirror of [unsealFailures], updated on resolve, install, and reset. */
    val unsealFailuresFlow: StateFlow<Int> = mutableUnsealFailures.asStateFlow()

    fun current(): E2eContent? = lock.withLock { codec }

    /** Campos sellados que no se pudieron abrir desde el último `install`/`reset`. */
    val unsealFailures: Int
        get() = current()?.unsealFailures ?: 0

    /** Inyección para pruebas: fija el códec sin pasar por el almacén del dispositivo. */
    internal fun installForTest(content: E2eContent?) {
        lock.withLock {
            codec = content
            announced = false
            mutableUnsealFailures.value = content?.unsealFailures ?: 0
        }
    }

    /**
     * Registers an additional listener notified when the peer key directory becomes usable.
     * Returns an unregister callback so scoped components (such as `DirectPushService`) clean up on teardown.
     */
    fun addDirectoryUsableListener(listener: () -> Unit): () -> Unit {
        lock.withLock {
            directoryUsableListeners.add(listener)
        }
        return {
            lock.withLock {
                directoryUsableListeners.remove(listener)
            }
        }
    }

    /** Capacidades que la app puede anunciar en `app.hello` siempre que exista una identidad E2E válida. */
    fun advertisedCaps(): List<String>? = if (current()?.canSeal() == true) listOf(CAP_ENC) else null

    /** Records an external unseal or fail-closed inbound E2E failure (e.g., from PushRouter) into [unsealFailuresFlow]. */
    fun recordUnsealFailure() {
        lock.withLock {
            val active = codec
            if (active != null) {
                mutableUnsealFailures.value = active.recordUnsealFailure()
            } else {
                mutableUnsealFailures.value = mutableUnsealFailures.value + 1
            }
        }
    }

    /** Capacidad que habilita el contenido sellado (PROTOCOLO-V2 §6). */
    const val CAP_ENC = "enc1"

    fun install(
        store: DeviceKeyStore,
        machineKeyCache: MachineKeyCache? = store as? MachineKeyCache,
        machinePinStore: MachinePinStore? = store as? MachinePinStore,
        pinnedFingerprint: () -> String? = { null },
    ): E2eContent? =
        installLock.withLock {
            val identity = loadOrCreateDeviceIdentity(store) ?: return@withLock null
            val installed =
                E2eContent(
                    identity = identity,
                    pinnedFingerprint = pinnedFingerprint,
                    onMachinePubkeysChanged =
                        machineKeyCache?.let { cache ->
                            { pubkeys -> runCatching { cache.saveMachinePubkeys(pubkeys) } }
                        },
                    machinePinStore = machinePinStore ?: InMemoryMachinePinStore(),
                )
            machineKeyCache?.let { cache ->
                runCatching { cache.loadMachinePubkeys() }.getOrNull()?.let { cached ->
                    installed.preloadMachinePubkeys(cached)
                }
            }
            val previous =
                lock.withLock {
                    val prev = codec
                    codec = installed
                    announced = false
                    mutableUnsealFailures.value = 0
                    prev
                }
            if (previous != null && previous !== installed) {
                previous.reset()
            }
            installed
        }

    /** Current TOFU machine pins (`machineId -> keyId`). */
    fun pinnedMachineKeys(): Map<String, String> = current()?.pinnedMachineKeys().orEmpty()

    /** True when the active codec's persistent pin store failed to load and has not yet recovered. */
    val isPinStoreUnavailable: Boolean
        get() = current()?.isPinStoreUnavailable == true

    /** True when [machineId] has a TOFU pin or is currently flagged as mismatched. */
    fun isMachinePinned(machineId: String?): Boolean {
        val id = machineId?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        return current()?.isMachinePinned(id) == true
    }

    /**
     * Unseals a push `enc` payload (`AAD = ("push", null)`) with strict `s == 1`, fail-closed
     * pin-store checks, and cross-machine TOFU key binding, updating [unsealFailuresFlow] on failure.
     */
    fun openSealedPush(enc: kotlinx.serialization.json.JsonObject): kotlinx.serialization.json.JsonObject? {
        val active = current()
        if (active == null) {
            recordUnsealFailure()
            return null
        }
        val opened = active.openSealedPush(enc)
        lock.withLock {
            if (codec === active) {
                mutableUnsealFailures.value = active.unsealFailures
            }
        }
        return opened
    }

    /** Derives symmetric push keys (`keyId -> base64(32B key)`) for the iOS NSE mirror. */
    fun exportDerivedPushKeys(): Map<String, String> = current()?.exportDerivedPushKeys().orEmpty()

    /** Machines currently blocked due to a detected TOFU key swap attempt. */
    fun mismatchedMachineIds(): Set<String> = current()?.mismatchedMachineIds().orEmpty()

    /** Explicitly clears the TOFU pin and mismatch state for [machineId]. */
    fun resetMachinePin(machineId: String): Boolean = current()?.resetMachinePin(machineId) ?: false

    /** Clears all persisted TOFU machine pins (e.g. on logout). */
    fun clearMachinePins() {
        current()?.clearMachinePins()
    }

    /**
     * Fail-closed outbound sealing helper shared by all senders.
     * Refuses when [requiresEncryption] is true (e.g., Direct Mode / pinned session) and the hub has
     * no installed identity, or when [E2eContent.sealForAgentChecked] refuses.
     */
    fun sealForAgentChecked(
        agentId: String,
        plain: String,
        type: String,
        id: String? = null,
        requiresEncryption: Boolean = false,
        machineId: String? = null,
    ): SealResult {
        val active = current()
        if (active == null) {
            return if (requiresEncryption) {
                SealResult.Refused(SealRefusalReason.MISSING_KEY)
            } else {
                SealResult.Clear(TextOrSealed.Clear(plain))
            }
        }
        return active.sealForAgentChecked(agentId, plain, type, id, requiresEncryption, machineId)
    }

    /**
     * Fail-closed outbound sealing helper for `prompt.answer` free-text fields (`Answer.text` and
     * `QuestionAnswer.text`) using canonical AAD `("prompt.answer", promptId)`.
     * Leaves structured `optionIds` / `confirmed` / `cancelled` answers and already-sealed fields untouched.
     */
    fun sealPromptAnswer(
        agentId: String,
        promptId: String,
        answer: Answer,
        requiresEncryption: Boolean = false,
        machineId: String? = null,
    ): PromptAnswerSealResult =
        sealPromptAnswerWith(answer) { plain ->
            sealForAgentChecked(
                agentId = agentId,
                plain = plain,
                type = MsgType.PROMPT_ANSWER,
                id = promptId,
                requiresEncryption = requiresEncryption,
                machineId = machineId,
            )
        }

    /**
     * Observa un cuerpo y descifra sus campos. La misma llamada alimenta el directorio de claves de las
     * máquinas (los resúmenes traen su `pubkey`), así que no hace falta una segunda pasada ni un almacén
     * aparte: el primer `machines.update` habilita el descifrado siguiente.
     */
    fun observe(
        type: String,
        body: kotlinx.serialization.json.JsonObject,
    ) {
        val active = current() ?: return
        observeActive(active, type, body)
    }

    private fun observeActive(
        active: E2eContent,
        type: String,
        body: kotlinx.serialization.json.JsonObject,
    ) {
        active.observe(type, body)
        val failures = active.unsealFailures
        val needsUsabilityCheck =
            lock.withLock {
                if (codec === active) {
                    mutableUnsealFailures.value = failures
                    !announced
                } else {
                    false
                }
            }
        val shouldNotify =
            if (needsUsabilityCheck && active.hasUsableDirectory()) {
                lock.withLock {
                    if (codec === active && !announced) {
                        announced = true
                        true
                    } else {
                        false
                    }
                }
            } else {
                false
            }
        if (shouldNotify) {
            notifyDirectoryUsable()
        }
    }

    private fun notifyDirectoryUsable() {
        val (primary, extras) =
            lock.withLock {
                onDirectoryUsable to directoryUsableListeners.toList()
            }
        primary?.invoke()
        extras.forEach { it.invoke() }
    }

    fun resolve(
        type: String,
        body: kotlinx.serialization.json.JsonObject,
        id: String? = null,
    ): kotlinx.serialization.json.JsonObject {
        val active = current() ?: return body
        observeActive(active, type, body)
        val result = active.unsealEnvelope(type, body, id)
        lock.withLock {
            if (codec === active) {
                mutableUnsealFailures.value = active.unsealFailures
            }
        }
        return result
    }

    fun reset() {
        val previous =
            lock.withLock {
                val prev = codec
                codec = null
                announced = false
                mutableUnsealFailures.value = 0
                prev
            }
        previous?.reset()
    }
}
