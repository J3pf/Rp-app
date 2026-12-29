package dev.j3pf.rp.push

import android.util.Log
import dev.j3pf.rp.data.crypto.E2eContentHub
import dev.j3pf.rp.data.crypto.SealedContent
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
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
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

        /** FCM data: `{v,k,n,c}`. Falla de descifrado → se ignora (PLAN-APP §5.2.1). */
        suspend fun handleFcm(data: Map<String, String>): Boolean {
            val k = data["k"] ?: return false
            val key = secrets.current()?.pushKey ?: return false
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
            val sealed = body["enc"] as? JsonObject
            if (sealed != null) {
                val opened = openSealedPushWithFallback(sealed)
                if (opened == null) {
                    E2eContentHub.recordUnsealFailure()
                    return false
                }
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
            val sealed = enc ?: (body["enc"] as? JsonObject)
            if (sealed != null) {
                val opened = openSealedPushWithFallback(sealed)
                if (opened == null) {
                    E2eContentHub.recordUnsealFailure()
                    return false
                }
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
            val session = secrets.current() ?: return false
            val strictE2e = !session.fingerprint.isNullOrBlank()
            if (!strictE2e) return false
            val isRedacted = (body["redacted"] as? JsonPrimitive)?.contentOrNull == "true"
            if (!isRedacted) return true
            return hasForbiddenRedactedPromptPushContent(body)
        }

        private fun hasForbiddenRedactedPromptPushContent(body: JsonObject): Boolean {
            val message = body["message"]
            val hasMessage =
                message != null &&
                    message !is JsonNull &&
                    !(message is JsonPrimitive && message.isString && message.content.isEmpty())
            val options = body["options"] as? JsonArray
            val questions = body["questions"] as? JsonArray
            val allowFreeText = (body["allowFreeText"] as? JsonPrimitive)?.contentOrNull == "true"
            return hasMessage ||
                (options != null && options.isNotEmpty()) ||
                (questions != null && questions.isNotEmpty()) ||
                allowFreeText
        }

        /**
         * Opens a sealed push payload; if the sender's machine key is not in RAM yet (e.g. a new
         * machine paired while the app process was dead) and a session + API are available, fetches
         * `/v1/machines` once, feeds it into [E2eContentHub], and retries once.
         */
        private suspend fun openSealedPushWithFallback(enc: JsonObject): JsonObject? {
            val keyId = enc.str("k") ?: return null
            val hub = E2eContentHub.current() ?: return null
            if (hub.contentKey(keyId) == null && secrets.current() != null && fetchMachines != null) {
                refreshMachinePubkeysOnce()
            }
            return openSealedPush(enc)
        }

        private suspend fun refreshMachinePubkeysOnce() {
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

        /** Abre el cuerpo de push sellado, o `null` si no hay clave del par o la autenticación falla. */
        private fun openSealedPush(enc: JsonObject): JsonObject? {
            val keyId = enc.str("k") ?: return null
            val nonce = enc.str("n") ?: return null
            val ciphertext = enc.str("c") ?: return null
            val key = E2eContentHub.current()?.contentKey(keyId) ?: return null
            val plain =
                SealedContent.open(
                    key,
                    SealedContent.Field.Sealed(keyId, nonce, ciphertext),
                    "push",
                ) ?: return null
            return runCatching { RpJson.parseToJsonElement(plain) as JsonObject }.getOrNull()
        }

        private suspend fun handle(
            k: String,
            body: JsonObject,
            pushId: String?,
        ): Boolean {
            return when (k) {
                PushKind.PROMPT -> {
                    val p = decode(PushPromptBody.serializer(), body) ?: return false
                    // Un replay de un prompt ya respondido no puede volver a la bandeja: ni si lo respondió
                    // este dispositivo (marca del deduper) ni si el relay lo cerró (fila resuelta).
                    if (deduper.answeredRecently(p.promptId)) return true
                    val relayId = secrets.current()?.relayId
                    if (relayId != null && promptDao.recentlyResolved(relayId, p.promptId, System.currentTimeMillis())) return true
                    if (!deduper.firstSeen(NotificationDeduper.promptKey(p.promptId))) return true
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
                    // pushId o agentId+preview: un mismo "terminó" sólo se avisa una vez.
                    val key = "settled:${pushId ?: (s.agentId + ":" + (s.preview ?: "").hashCode())}"
                    if (!deduper.firstSeen(key)) return true
                    if (s.agentId in settings.current().mutedAgents) return true
                    factory.showSettled(s)
                    true
                }

                PushKind.ERROR, PushKind.TERMINAL_WAIT -> {
                    val agentId = body.str("agentId") ?: return false
                    if (k == PushKind.ERROR) {
                        factory.cancelWorking(agentId)
                    }
                    val detailOrText = body.str("detail") ?: body.str("message") ?: body.str("title") ?: ""
                    val key = "$k:${pushId ?: (agentId + ":" + detailOrText.hashCode())}"
                    if (!deduper.firstSeen(key)) return true
                    if (agentId in settings.current().mutedAgents) return true
                    factory.showSimple(k, body)
                    true
                }

                PushKind.TEST -> {
                    val dedupId = pushId ?: body.str("pushId") ?: body.str("id")
                    if (dedupId != null && !deduper.firstSeen("test:$dedupId")) return true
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

        private companion object {
            const val TAG = "PushRouter"
        }
    }
