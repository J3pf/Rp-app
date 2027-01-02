package dev.j3pf.rp.push

import android.util.Log
import dev.j3pf.rp.data.crypto.E2eContent
import dev.j3pf.rp.data.crypto.E2eContentHub
import dev.j3pf.rp.data.db.PromptDao
import dev.j3pf.rp.data.net.ApiResult
import dev.j3pf.rp.data.net.RelayApi
import dev.j3pf.rp.data.ports.PushEnvelopeCrypto
import dev.j3pf.rp.data.repo.SettingsRepository
import dev.j3pf.rp.data.secure.SecretStore
import dev.j3pf.rp.protocol.Danger
import dev.j3pf.rp.protocol.MachineSummary
import dev.j3pf.rp.protocol.MachinesUpdate
import dev.j3pf.rp.protocol.MsgType
import dev.j3pf.rp.protocol.PushCancelBody
import dev.j3pf.rp.protocol.PushKind
import dev.j3pf.rp.protocol.PushPromptBody
import dev.j3pf.rp.protocol.PushSettledBody
import dev.j3pf.rp.protocol.RpJson
import dev.j3pf.rp.protocol.str
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Punto único de entrada de los pushes (canal directo y FCM). Descifra FCM, deduplica y delega en
 * [NotificationFactory].
 */
@Singleton
class PushRouter
    internal constructor(
        private val factory: NotificationFactory,
        private val deduper: NotificationDeduper,
        private val pushEnvelopeCrypto: PushEnvelopeCrypto,
        private val secrets: SecretStore,
        private val settings: SettingsRepository,
        private val promptDao: PromptDao,
        private val fetchMachines: (suspend () -> ApiResult<List<MachineSummary>>)?,
        private val nowMs: () -> Long = System::currentTimeMillis,
        private val machinesRefreshCooldownMs: Long = MACHINES_REFRESH_COOLDOWN_MS,
    ) {
        @Inject
        constructor(
            factory: NotificationFactory,
            deduper: NotificationDeduper,
            pushEnvelopeCrypto: PushEnvelopeCrypto,
            secrets: SecretStore,
            settings: SettingsRepository,
            promptDao: PromptDao,
            api: RelayApi,
        ) : this(factory, deduper, pushEnvelopeCrypto, secrets, settings, promptDao, api::machines)

        internal constructor(
            factory: NotificationFactory,
            deduper: NotificationDeduper,
            pushEnvelopeCrypto: PushEnvelopeCrypto,
            secrets: SecretStore,
            settings: SettingsRepository,
            promptDao: PromptDao,
        ) : this(factory, deduper, pushEnvelopeCrypto, secrets, settings, promptDao, fetchMachines = null)

        private val machinesRefreshMutex = Mutex()

        @Volatile
        private var lastMachinesRefreshAttemptMs: Long = Long.MIN_VALUE

        /** FCM data: `{v,k,n,c}`. Falla de descifrado → se ignora (PLAN-APP §5.2.1). */
        suspend fun handleFcm(data: Map<String, String>): Boolean {
            val k = data["k"] ?: return false
            val recovery = ensureSessionAndE2eReady(secrets) as? SessionRecoveryResult.Ready ?: return false
            if (!recovery.e2eReady && k == PushKind.PROMPT) {
                E2eContentHub.recordUnsealFailure()
                Log.w(TAG, "Refusing prompt push: E2eContentHub unavailable after recovery (fcm)")
                return false
            }
            val session = recovery.session
            val key = session.pushKey
            val nonce = data["n"] ?: return false
            val cipher = data["c"] ?: return false
            val plain = pushEnvelopeCrypto.decrypt(key, nonce, cipher)
            if (plain == null) {
                Log.w(TAG, "FCM decrypt failed for kind=$k")
                return false
            }
            val body =
                runCatching { RpJson.parseToJsonElement(plain) as JsonObject }
                    .onFailure { Log.w(TAG, "FCM payload JSON parse failed for kind=$k", it) }
                    .getOrNull() ?: return false
            if (!session.isDirect) {
                DirectPushService.markFcmActive(session.relayId)
            }
            val sealed = body["enc"] as? JsonObject
            if (sealed != null) {
                val opened = openSealedPushWithFallback(sealed) ?: return false
                return handle(k, opened, pushId = body.str("pushId"))
            }
            if (isDisallowedUnsealedPromptPush(k, body)) {
                E2eContentHub.recordUnsealFailure()
                Log.w(TAG, "Refusing unsealed plaintext prompt push under strict E2E (fcm)")
                return false
            }
            return handle(k, body, pushId = body.str("pushId"))
        }

        /**
         * `push.notify {k, pushId?, body|enc}` del canal directo.
         *
         * Con `enc1` el cuerpo llega sellado por la máquina para este dispositivo: se abre aquí con la
         * clave del par (AAD `push`, sin id: PROTOCOLO-V2 §3) y el resto del camino es idéntico. Si no se
         * puede abrir se descarta: una notificación cifrada no se muestra a medias.
         */
        suspend fun handleDirect(
            k: String,
            body: JsonObject,
            pushId: String?,
            enc: JsonObject? = null,
        ): Boolean {
            when (val recovery = ensureSessionAndE2eReady(secrets)) {
                is SessionRecoveryResult.Ready -> {
                    if (!recovery.e2eReady && k == PushKind.PROMPT) {
                        E2eContentHub.recordUnsealFailure()
                        Log.w(TAG, "Refusing prompt push: E2eContentHub unavailable after recovery (direct)")
                        return false
                    }
                }
                is SessionRecoveryResult.TransientError -> {
                    Log.w(TAG, "Dropping direct push during transient Keystore error (k=$k)", recovery.cause)
                    return false
                }
                SessionRecoveryResult.LoggedOut -> {
                    Log.w(TAG, "Dropping direct push while logged out (k=$k)")
                    return false
                }
            }
            val sealed = enc ?: (body["enc"] as? JsonObject)
            if (sealed != null) {
                val opened = openSealedPushWithFallback(sealed) ?: return false
                return handle(k, opened, pushId ?: body.str("pushId"))
            }
            if (isDisallowedUnsealedPromptPush(k, body)) {
                E2eContentHub.recordUnsealFailure()
                Log.w(TAG, "Refusing unsealed plaintext prompt push under strict E2E (direct)")
                return false
            }
            return handle(k, body, pushId)
        }

        private fun isDisallowedUnsealedPromptPush(
            k: String,
            body: JsonObject,
        ): Boolean {
            if (k != PushKind.PROMPT) return false
            val session = secrets.current()
            val explicitMachineId = body.str("machineId")?.trim()?.takeIf { it.isNotEmpty() }
            val agentId = body.str("agentId")?.trim()?.takeIf { it.isNotEmpty() }
            val agentMachineId =
                agentId?.let { id ->
                    E2eContentHub.current()?.machineOfAgent(id)
                        ?: id.substringBefore(':', missingDelimiterValue = "").trim().takeIf { it.isNotEmpty() }
                }
            val explicitPinned = explicitMachineId != null && E2eContentHub.isMachinePinned(explicitMachineId)
            val agentPinned = agentMachineId != null && E2eContentHub.isMachinePinned(agentMachineId)
            val strictE2e =
                (session?.requiresStrictE2e == true) ||
                    explicitPinned ||
                    agentPinned ||
                    E2eContentHub.isPinStoreUnavailable
            if (!strictE2e) return false
            if (!isStrictJsonTrue(body["redacted"])) return true
            return E2eContent.hasForbiddenRedactedPromptPushContent(body)
        }

        private fun isStrictJsonTrue(element: JsonElement?): Boolean =
            (element as? JsonPrimitive)?.let { !it.isString && it.content == "true" } == true

        /**
         * Opens a sealed push payload via [E2eContentHub.openSealedPush]; if the sender's machine
         * key is not in RAM yet (e.g. a new machine paired while the app process was dead) and a
         * session + API are available, fetches `/v1/machines` once under a single-flight mutex and
         * cooldown gate, short-circuiting immediately on Direct Mode fingerprint mismatch.
         */
        private suspend fun openSealedPushWithFallback(enc: JsonObject): JsonObject? {
            val keyId = (enc["k"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            val hub = E2eContentHub.current()
            val session = secrets.current()
            if (keyId != null && hub != null && session != null && fetchMachines != null) {
                val pinnedFingerprint = session.fingerprint?.trim().orEmpty()
                val fingerprintMismatch = pinnedFingerprint.isNotEmpty() && pinnedFingerprint != keyId
                if (!fingerprintMismatch && !hasContentKey(hub, keyId)) {
                    refreshMachinePubkeysOnce(hub, keyId)
                }
            }
            return E2eContentHub.openSealedPush(enc)
        }

        private fun hasContentKey(
            hub: E2eContent,
            keyId: String,
        ): Boolean {
            val derived = hub.contentKey(keyId) ?: return false
            derived.fill(0)
            return true
        }

        private suspend fun refreshMachinePubkeysOnce(
            hub: E2eContent,
            keyId: String,
        ) {
            machinesRefreshMutex.withLock {
                if (hasContentKey(hub, keyId)) return
                val now = nowMs()
                val lastAttempt = lastMachinesRefreshAttemptMs
                if (lastAttempt != Long.MIN_VALUE && now - lastAttempt in 0L until machinesRefreshCooldownMs) {
                    return
                }
                lastMachinesRefreshAttemptMs = now
                val res =
                    try {
                        fetchMachines?.invoke()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    } ?: return
                if (res is ApiResult.Ok && res.value.isNotEmpty()) {
                    runCatching {
                        val body =
                            RpJson
                                .encodeToJsonElement(
                                    MachinesUpdate.serializer(),
                                    MachinesUpdate(upsert = res.value),
                                ).jsonObject
                        E2eContentHub.observe(MsgType.MACHINES_UPDATE, body)
                    }
                }
            }
        }

        private suspend fun handle(
            k: String,
            body: JsonObject,
            pushId: String?,
        ): Boolean {
            return when (k) {
                PushKind.PROMPT -> {
                    val p = decode(PushPromptBody.serializer(), body) ?: return false
                    val now = nowMs()
                    val expiresAt = p.expiresAt
                    if (expiresAt != null && expiresAt <= now) return true
                    // Un replay de un prompt ya respondido no puede volver a la bandeja: ni si lo respondió
                    // este dispositivo (marca del deduper) ni si el relay lo cerró (fila resuelta).
                    if (deduper.answeredRecently(p.promptId, now)) return true
                    val relayId = secrets.current()?.relayId
                    if (relayId != null && promptDao.recentlyResolved(relayId, p.promptId, now)) return true
                    if (!deduper.firstSeen(NotificationDeduper.promptKey(p.promptId), now)) return true
                    // Silencio por agente (local); las autorizaciones críticas pueden saltárselo si el ajuste está activo.
                    val s = settings.current()
                    val critical = s.criticalAlways && p.danger == Danger.HIGH
                    if (p.agentId in s.mutedAgents && !critical) return true
                    factory.showPrompt(p)
                    true
                }

                PushKind.CANCEL -> {
                    val c = decode(PushCancelBody.serializer(), body) ?: return false
                    factory.cancelPrompt(c.promptId)
                    true
                }

                PushKind.SETTLED -> {
                    val s = decode(PushSettledBody.serializer(), body) ?: return false
                    factory.cancelWorking(s.agentId)
                    // Avoid collapsing distinct redacted pushes lacking pushId into hashCode("") == 0 for 24h.
                    if (pushId != null || !s.redacted) {
                        val content = s.preview ?: s.message ?: ""
                        val key = "settled:${pushId ?: (s.agentId + ":" + content.hashCode())}"
                        if (!deduper.firstSeen(key, nowMs())) return true
                    }
                    if (s.agentId in settings.current().mutedAgents) return true
                    factory.showSettled(s)
                    true
                }

                PushKind.ERROR, PushKind.TERMINAL_WAIT -> {
                    val agentId = body.str("agentId") ?: return false
                    if (k == PushKind.ERROR) {
                        factory.cancelWorking(agentId)
                    }
                    val isRedacted = isStrictJsonTrue(body["redacted"])
                    if (pushId != null || !isRedacted) {
                        val detailOrText = body.str("detail") ?: body.str("message") ?: body.str("title") ?: ""
                        val key = "$k:${pushId ?: (agentId + ":" + detailOrText.hashCode())}"
                        if (!deduper.firstSeen(key, nowMs())) return true
                    }
                    if (agentId in settings.current().mutedAgents) return true
                    factory.showSimple(k, body)
                    true
                }

                PushKind.TEST -> {
                    val dedupId = pushId ?: body.str("pushId") ?: body.str("id")
                    if (dedupId != null && !deduper.firstSeen("test:$dedupId", nowMs())) return true
                    factory.showTest(body)
                    true
                }

                else -> {
                    Log.w(TAG, "Ignoring unknown push kind=$k")
                    false
                }
            }
        }

        private fun <T> decode(
            s: kotlinx.serialization.KSerializer<T>,
            body: JsonObject,
        ): T? =
            runCatching { RpJson.decodeFromJsonElement(s, body) }
                .onFailure { Log.w(TAG, "Push body decode failed for ${s.descriptor.serialName}", it) }
                .getOrNull()

        internal companion object {
            const val TAG = "PushRouter"
            const val MACHINES_REFRESH_COOLDOWN_MS = 30_000L
        }
    }
