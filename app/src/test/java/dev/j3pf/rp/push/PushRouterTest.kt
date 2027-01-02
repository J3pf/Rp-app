package dev.j3pf.rp.push

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import dev.j3pf.rp.FakeSecretStore
import dev.j3pf.rp.data.crypto.E2eContentHub
import dev.j3pf.rp.data.crypto.EndpointIdentity
import dev.j3pf.rp.data.crypto.PlatformEcdh
import dev.j3pf.rp.data.crypto.P256
import dev.j3pf.rp.data.crypto.SealedContent
import dev.j3pf.rp.data.crypto.loadOrCreateDeviceIdentity
import dev.j3pf.rp.data.db.RpDatabase
import dev.j3pf.rp.data.net.RelayApi
import dev.j3pf.rp.data.repo.SettingsRepository
import dev.j3pf.rp.data.secure.Session
import dev.j3pf.rp.inMemoryDb
import dev.j3pf.rp.platform.AndroidPushEnvelopeCrypto
import dev.j3pf.rp.protocol.Danger
import dev.j3pf.rp.protocol.PromptCategory
import dev.j3pf.rp.protocol.PromptKind
import dev.j3pf.rp.protocol.PushKind
import dev.j3pf.rp.protocol.PushPromptBody
import dev.j3pf.rp.protocol.RpJson
import dev.j3pf.rp.testClient
import dev.j3pf.rp.testSession
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import okhttp3.mockwebserver.MockResponse
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Caracterización del filtro único de pushes [PushRouter] (canal directo y FCM se deduplican aquí).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PushRouterTest {
    private lateinit var ctx: Application
    private lateinit var nm: NotificationManager
    private lateinit var server: okhttp3.mockwebserver.MockWebServer
    private lateinit var db: RpDatabase
    private lateinit var secrets: FakeSecretStore
    private lateinit var settings: SettingsRepository
    private lateinit var factory: NotificationFactory
    private lateinit var router: PushRouter

    private val agentId = "m:s"

    @Before
    fun setUp() {
        runBlocking {
            ctx = ApplicationProvider.getApplicationContext()
            // DataStore global: deja un estado limpio para cada test (los tests anteriores
            // pueden haber dejado silencio/criticalAlways activados).
            val cleanSettings = SettingsRepository(ctx)
            cleanSettings.setAgentMuted(agentId, muted = false)
            cleanSettings.setCriticalAlways(false)
            shadowOf(ctx).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
            nm = ctx.getSystemService(NotificationManager::class.java)
            server = okhttp3.mockwebserver.MockWebServer().also { it.start() }
            db = inMemoryDb(ctx)
            secrets = FakeSecretStore(ctx, testSession(server.url("/").toString()))
            settings = SettingsRepository(ctx)
            factory =
                NotificationFactory(ctx, NotificationChannels(ctx), settings, NotificationDeduper(db.dedup()))
            router = PushRouter(factory, NotificationDeduper(db.dedup()), AndroidPushEnvelopeCrypto(), secrets, settings, db.prompts())
        }
    }

    @After
    fun tearDown() {
        E2eContentHub.reset()
        if (::db.isInitialized) db.close()
        if (::server.isInitialized) runCatching { server.shutdown() }
    }

    private fun promptBody(danger: String = Danger.LOW) =
        PushPromptBody(
            promptId = "01PROMPT",
            agentId = agentId,
            agentLabel = "api",
            machineId = "M1",
            machineName = "PC",
            kind = PromptKind.CONFIRM,
            category = PromptCategory.PERMISSION,
            title = "¿Permitir?",
            danger = danger,
        )

    private fun promptJson(danger: String = Danger.LOW): JsonObject =
        RpJson.encodeToJsonElement(PushPromptBody.serializer(), promptBody(danger)) as JsonObject

    private fun posted() = shadowOf(nm).getNotification(NotificationFactory.PROMPT_TAG, NotificationFactory.notificationId("01PROMPT"))

    @Test
    fun `agente silenciado no publica salvo autorizacion critica`() {
        runBlocking {
            settings.setAgentMuted(agentId, muted = true)
            settings.setCriticalAlways(false)
            // PushRouter devuelve true (push consumido, silenciado a proposito) cuando suprime por silencio.
            // Caracterización: la clave de dedupe se registra ANTES del filtro de silencio, así que un
            // replay del mismo promptId sigue suprimido aunque el usuario deje de silenciar (ventana 24 h).
            assertTrue(router.handleDirect(PushKind.PROMPT, promptJson(danger = Danger.LOW), pushId = null))
            assertEquals(null, posted(), "agente silenciado sin autorizacion critica no publica")

            // Un prompt nuevo (otro promptId) con danger alto y criticalAlways=true salta el silencio.
            settings.setCriticalAlways(true)
            val critico = RpJson.encodeToJsonElement(
                PushPromptBody.serializer(),
                promptBody(danger = Danger.HIGH).copy(promptId = "01CRITICO"),
            ) as JsonObject
            assertTrue(router.handleDirect(PushKind.PROMPT, critico, pushId = null))
            assertTrue(
                shadowOf(nm).getNotification(
                    NotificationFactory.PROMPT_TAG,
                    NotificationFactory.notificationId("01CRITICO"),
                ) != null,
                "la autorización crítica debe publicarse",
            )
        }
    }

    @Test
    fun `replay tras dejar de silenciar sigue suprimido por la clave de dedupe`() {
        runBlocking {
            settings.setAgentMuted(agentId, muted = true)
            assertTrue(router.handleDirect(PushKind.PROMPT, promptJson(), pushId = null))
            assertEquals(null, posted(), "silenciado no publica")

            // El usuario deja de silenciar el agente y el relay reenvía el MISMO prompt: sigue
            // suprimido porque la clave "prompt:<id>" se registró antes del filtro de silencio.
            settings.setAgentMuted(agentId, muted = false)
            assertTrue(router.handleDirect(PushKind.PROMPT, promptJson(), pushId = null))
            assertEquals(null, posted(), "replay del mismo prompt tras desmutear no puede publicar")
            assertTrue(db.dedup().seenAt(NotificationDeduper.promptKey(promptBody().promptId)) != null, "la fila de dedupe existe")

            // Un prompt NUEVO (otro promptId) del agente ya desmuteado sí se publica.
            val nuevo = RpJson.encodeToJsonElement(
                PushPromptBody.serializer(),
                promptBody().copy(promptId = "01NUEVO"),
            ) as JsonObject
            assertTrue(router.handleDirect(PushKind.PROMPT, nuevo, pushId = null))
            assertTrue(
                shadowOf(nm).getNotification(
                    NotificationFactory.PROMPT_TAG,
                    NotificationFactory.notificationId("01NUEVO"),
                ) != null,
                "prompt nuevo del agente desmuteado se publica",
            )
            settings.setAgentMuted(agentId, muted = false)
        }
    }

    @Test
    fun `el bypass critico exige danger alto y criticalAlways activo`() {
        runBlocking {
            settings.setAgentMuted(agentId, muted = true)

            // danger alto SIN criticalAlways: el silencio manda (el push no publica).
            settings.setCriticalAlways(false)
            val alto = RpJson.encodeToJsonElement(PushPromptBody.serializer(), promptBody(Danger.HIGH).copy(promptId = "01ALTO")) as JsonObject
            assertTrue(router.handleDirect(PushKind.PROMPT, alto, pushId = null), "alto sin criticalAlways se consume en silencio")
            assertEquals(null, shadowOf(nm).getNotification(NotificationFactory.PROMPT_TAG, NotificationFactory.notificationId("01ALTO")))

            // criticalAlways con danger bajo: también silenciado.
            settings.setCriticalAlways(true)
            val bajo = RpJson.encodeToJsonElement(PushPromptBody.serializer(), promptBody(Danger.LOW).copy(promptId = "01BAJO")) as JsonObject
            assertTrue(router.handleDirect(PushKind.PROMPT, bajo, pushId = null), "bajo con criticalAlways se consume en silencio")
            assertEquals(null, shadowOf(nm).getNotification(NotificationFactory.PROMPT_TAG, NotificationFactory.notificationId("01BAJO")))

            // Limpia el estado global de DataStore para los tests siguientes.
            settings.setAgentMuted(agentId, muted = false)
            settings.setCriticalAlways(false)
        }
    }

    @Test
    fun `un push repetido del mismo promptId publica una sola vez`() {
        runBlocking {
            assertTrue(router.handleDirect(PushKind.PROMPT, promptJson(), pushId = null))
            assertTrue(router.handleDirect(PushKind.PROMPT, promptJson(), pushId = null))
            assertTrue(posted() != null)
        }
    }

    @Test
    fun `cancel retira la notificacion del prompt`() {
        runBlocking {
            assertTrue(router.handleDirect(PushKind.PROMPT, promptJson(), pushId = null))
            assertTrue(router.handleDirect(PushKind.CANCEL, RpJson.encodeToJsonElement(dev.j3pf.rp.protocol.PushCancelBody.serializer(), dev.j3pf.rp.protocol.PushCancelBody("01PROMPT")) as JsonObject, pushId = null))
            assertEquals(null, posted(), "tras cancel la notificación no puede existir")
        }
    }

    @Test
    fun `settled marca dedupe por pushId y no reavisa al repetirse`() {
        runBlocking {
            val settled =
                RpJson.encodeToJsonElement(
                    dev.j3pf.rp.protocol.PushSettledBody.serializer(),
                    dev.j3pf.rp.protocol.PushSettledBody(agentId = agentId, agentLabel = "api", preview = "Listo", machineId = "M1", machineName = "PC"),
                ) as JsonObject
            assertTrue(router.handleDirect(PushKind.SETTLED, settled, pushId = "push-1"))
            assertTrue(router.handleDirect(PushKind.SETTLED, settled, pushId = "push-1"), "repetido se consume sin volver a publicar")
            // La clave de dedupe por pushId quedó registrada; otro pushId tiene su propia clave.
            assertTrue(db.dedup().seenAt("settled:push-1") != null, "la clave settled:<pushId> se marca en el deduper")
            assertTrue(router.handleDirect(PushKind.SETTLED, settled, pushId = "push-2"))
            assertTrue(db.dedup().seenAt("settled:push-2") != null)
        }
    }

    @Test
    fun `error repetido con la misma clave no se publica dos veces`() {
        runBlocking {
            val err = JsonObject(mapOf("agentId" to JsonPrimitive(agentId), "title" to JsonPrimitive("Falló el spawn")))
            assertTrue(router.handleDirect(PushKind.ERROR, err, pushId = null))
            assertTrue(router.handleDirect(PushKind.ERROR, err, pushId = null), "repetido se consume sin volver a publicar")
            assertTrue(db.dedup().seenAt("error:m:s:" + "Falló el spawn".hashCode()) != null, "la clave de error se marca en el deduper")
        }
    }

    @Test
    fun `fcm con payload indescifrable se ignora sin tocar la bandeja`() {
        val bad = mapOf("k" to PushKind.PROMPT, "n" to "no-es-nonce", "c" to "no-es-ciphertext")
        val r = kotlinx.coroutines.runBlocking { router.handleFcm(bad) }
        assertFalse(r, "payload malformado -> false")
    }

    @Test
    fun `two distinct FCM error detail payloads for same agent are not deduped under empty hash`() {
        runBlocking {
            val err1 = JsonObject(mapOf("agentId" to JsonPrimitive(agentId), "detail" to JsonPrimitive("OOM killed")))
            val err2 = JsonObject(mapOf("agentId" to JsonPrimitive(agentId), "detail" to JsonPrimitive("Disk full")))
            val notifId = dev.j3pf.rp.util.stableId("${PushKind.ERROR}:$agentId")

            assertTrue(router.handleDirect(PushKind.ERROR, err1, pushId = null))
            val n1 = shadowOf(nm).getNotification(NotificationFactory.SIMPLE_TAG, notifId)
            assertNotNull(n1)
            assertEquals("OOM killed", n1.extras.getString(android.app.Notification.EXTRA_TEXT))

            assertTrue(router.handleDirect(PushKind.ERROR, err2, pushId = null))
            val n2 = shadowOf(nm).getNotification(NotificationFactory.SIMPLE_TAG, notifId)
            assertNotNull(n2)
            assertEquals("Disk full", n2.extras.getString(android.app.Notification.EXTRA_TEXT))
            assertTrue(db.dedup().seenAt("error:$agentId:" + "OOM killed".hashCode()) != null)
            assertTrue(db.dedup().seenAt("error:$agentId:" + "Disk full".hashCode()) != null)
        }
    }

    @Test
    fun `PushKind TEST is handled and posts a notification`() {
        runBlocking {
            val body = JsonObject(mapOf("title" to JsonPrimitive("RemotePi"), "message" to JsonPrimitive("Test OK")))
            assertTrue(router.handleDirect(PushKind.TEST, body, pushId = "test-1"))
            val posted = shadowOf(nm).allNotifications.firstOrNull {
                it.extras.getString(android.app.Notification.EXTRA_TEXT) == "Test OK"
            }
            assertNotNull(posted, "PushKind.TEST must post a notification")
        }
    }

    @Test
    fun `handleDirect unseals enc1 push via MachineKeyCache and falls back to v1 machines on cold start`() {
        runBlocking {
            val machinePair = PlatformEcdh.generate()!!
            val machinePubkey = P256.publicPointToSpkiBase64Url(machinePair.publicPoint)!!
            val machineKeyId = EndpointIdentity.keyIdOfPubkey(machinePubkey)!!

            secrets.save(
                testSession(server.url("/").toString()).copy(
                    endpointKind = Session.ENDPOINT_DIRECT,
                    fingerprint = machineKeyId,
                ),
            )
            E2eContentHub.install(secrets, machineKeyCache = secrets) { secrets.current()?.fingerprint }
            val deviceIdentity = loadOrCreateDeviceIdentity(secrets)!!
            val shared = PlatformEcdh.sharedSecret(machinePair.privateBlob, deviceIdentity.publicPoint)!!
            val contentKey = SealedContent.deriveContentKey(deviceIdentity.keyId, machineKeyId, shared)

            fun sealPush(body: PushPromptBody): JsonObject {
                val plain = RpJson.encodeToString(PushPromptBody.serializer(), body)
                val sealed = SealedContent.seal(contentKey, machineKeyId, plain, "push")
                return buildJsonObject {
                    put("s", JsonPrimitive(1))
                    put("k", JsonPrimitive(sealed.keyId))
                    put("n", JsonPrimitive(sealed.nonce))
                    put("c", JsonPrimitive(sealed.ciphertext))
                }
            }

            // 1. Cold start without cached machine key: handleDirect uses /v1/machines fallback (C-06).
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody("""{"machines":[{"machineId":"M1","name":"PC","pubkey":"$machinePubkey"}]}"""),
            )
            val api = RelayApi(testClient(), secrets)
            val routerWithApi =
                PushRouter(factory, NotificationDeduper(db.dedup()), AndroidPushEnvelopeCrypto(), secrets, settings, db.prompts(), api)

            val enc1 = sealPush(promptBody().copy(promptId = "01ENC-FALLBACK", agentId = "M1:s", title = "Sealed via fallback"))
            assertTrue(routerWithApi.handleDirect(PushKind.PROMPT, JsonObject(emptyMap()), pushId = "p-fb", enc = enc1))
            val n1 = shadowOf(nm).getNotification(NotificationFactory.PROMPT_TAG, NotificationFactory.notificationId("01ENC-FALLBACK"))
            assertNotNull(n1)
            assertEquals("Sealed via fallback", n1.extras.getString(android.app.Notification.EXTRA_TEXT))
            assertEquals(1, server.requestCount)

            // 2. Simulate process restart: reset RAM hub and reinstall from persisted MachineKeyCache (no HTTP call).
            E2eContentHub.reset()
            E2eContentHub.install(secrets, machineKeyCache = secrets) { secrets.current()?.fingerprint }
            val enc2 = sealPush(promptBody().copy(promptId = "01ENC-CACHE", agentId = "M1:s", title = "Sealed via cache"))
            assertTrue(routerWithApi.handleDirect(PushKind.PROMPT, JsonObject(emptyMap()), pushId = "p-cache", enc = enc2))
            val n2 = shadowOf(nm).getNotification(NotificationFactory.PROMPT_TAG, NotificationFactory.notificationId("01ENC-CACHE"))
            assertNotNull(n2)
            assertEquals("Sealed via cache", n2.extras.getString(android.app.Notification.EXTRA_TEXT))
            assertEquals(1, server.requestCount, "Cached machine key must avoid a second /v1/machines call")
        }
    }

    @Test
    fun `direct pinned session refuses unsealed plaintext prompt push and increments unsealFailures while allowing redacted and settled`() {
        runBlocking {
            secrets.save(
                testSession(server.url("/").toString()).copy(
                    endpointKind = Session.ENDPOINT_DIRECT,
                    fingerprint = "qLNV4haRjb3tLsm-JOmlOP",
                ),
            )
            E2eContentHub.install(secrets, machineKeyCache = secrets) { secrets.current()?.fingerprint }
            assertEquals(0, E2eContentHub.unsealFailuresFlow.value)

            // Unsealed plaintext PROMPT downgrade -> refused (false) & unsealFailures incremented (C-01).
            val plaintextPrompt = promptJson()
            assertFalse(router.handleDirect(PushKind.PROMPT, plaintextPrompt, pushId = "p-downgrade"))
            assertEquals(null, posted())
            assertEquals(1, E2eContentHub.unsealFailuresFlow.value)

            // Relay-redacted PROMPT (redacted=true) -> allowed.
            val redactedPrompt =
                RpJson.encodeToJsonElement(
                    PushPromptBody.serializer(),
                    promptBody().copy(promptId = "01REDACTED", title = "PC · api", redacted = true),
                ) as JsonObject
            assertTrue(router.handleDirect(PushKind.PROMPT, redactedPrompt, pushId = "p-redacted"))
            assertEquals(1, E2eContentHub.unsealFailuresFlow.value)

            // Relay-originated SETTLED push -> still allowed.
            val settled =
                RpJson.encodeToJsonElement(
                    dev.j3pf.rp.protocol.PushSettledBody.serializer(),
                    dev.j3pf.rp.protocol.PushSettledBody(agentId = agentId, agentLabel = "api", preview = "Listo", machineId = "M1", machineName = "PC"),
                ) as JsonObject
            assertTrue(router.handleDirect(PushKind.SETTLED, settled, pushId = "p-settled"))

            // Undecryptable sealed enc1 push -> returns false & increments unsealFailures (C-06).
            val badEnc =
                buildJsonObject {
                    put("s", JsonPrimitive(1))
                    put("k", JsonPrimitive("unknown-key-id-0000000"))
                    put("n", JsonPrimitive("AAAAAAAAAAAAAAAA"))
                    put("c", JsonPrimitive("AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"))
                }
            assertFalse(router.handleDirect(PushKind.PROMPT, JsonObject(emptyMap()), pushId = "p-bad", enc = badEnc))
            assertEquals(2, E2eContentHub.unsealFailuresFlow.value)
        }
    }

    @Test
    fun `strict E2E rejects redacted true prompt push carrying message options questions or allowFreeText on direct and fcm`() {
        runBlocking {
            val pushKey = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8="
            secrets.save(
                testSession(server.url("/").toString()).copy(
                    pushKey = pushKey,
                    endpointKind = Session.ENDPOINT_DIRECT,
                    fingerprint = "qLNV4haRjb3tLsm-JOmlOP",
                ),
            )
            E2eContentHub.install(secrets, machineKeyCache = secrets) { secrets.current()?.fingerprint }
            assertEquals(0, E2eContentHub.unsealFailuresFlow.value)

            val spoofedWithMessage =
                RpJson.encodeToJsonElement(
                    PushPromptBody.serializer(),
                    promptBody().copy(promptId = "01SPOOF-MSG", message = "Spoofed message", redacted = true),
                ) as JsonObject
            val spoofedWithOptions =
                RpJson.encodeToJsonElement(
                    PushPromptBody.serializer(),
                    promptBody().copy(
                        promptId = "01SPOOF-OPT",
                        kind = PromptKind.SELECT,
                        options = listOf(dev.j3pf.rp.protocol.PromptOption("yes", "Allow")),
                        redacted = true,
                    ),
                ) as JsonObject
            val spoofedWithFreeText =
                RpJson.encodeToJsonElement(
                    PushPromptBody.serializer(),
                    promptBody().copy(promptId = "01SPOOF-FREE", allowFreeText = true, redacted = true),
                ) as JsonObject
            val spoofedWithQuestions =
                buildJsonObject {
                    put("promptId", JsonPrimitive("01SPOOF-Q"))
                    put("agentId", JsonPrimitive(agentId))
                    put("kind", JsonPrimitive(PromptKind.QUESTIONNAIRE))
                    put("title", JsonPrimitive("PC · api"))
                    put("redacted", JsonPrimitive(true))
                    put(
                        "questions",
                        kotlinx.serialization.json.buildJsonArray {
                            add(buildJsonObject { put("question", JsonPrimitive("Secret?")) })
                        },
                    )
                }

            assertFalse(router.handleDirect(PushKind.PROMPT, spoofedWithMessage, pushId = "s-1"))
            assertFalse(router.handleDirect(PushKind.PROMPT, spoofedWithOptions, pushId = "s-2"))
            assertFalse(router.handleDirect(PushKind.PROMPT, spoofedWithFreeText, pushId = "s-3"))
            assertFalse(router.handleDirect(PushKind.PROMPT, spoofedWithQuestions, pushId = "s-4"))
            assertEquals(4, E2eContentHub.unsealFailuresFlow.value)
            assertTrue(shadowOf(nm).allNotifications.isEmpty())

            // Same vector via encrypted FCM outer envelope (unsealed inner payload with redacted=true + options)
            val nonce = ByteArray(12) { (it + 1).toByte() }
            val fcmCipher =
                AndroidPushEnvelopeCrypto().encrypt(
                    pushKey,
                    nonce,
                    RpJson.encodeToString(JsonObject.serializer(), spoofedWithOptions),
                )
            assertFalse(
                router.handleFcm(
                    mapOf(
                        "k" to PushKind.PROMPT,
                        "n" to java.util.Base64.getEncoder().encodeToString(nonce),
                        "c" to fcmCipher,
                    ),
                ),
            )
            assertEquals(5, E2eContentHub.unsealFailuresFlow.value)
            assertTrue(shadowOf(nm).allNotifications.isEmpty())
        }
    }
}
