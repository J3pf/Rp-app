package dev.j3pf.rp.push

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import dev.j3pf.rp.FakeSecretStore
import dev.j3pf.rp.data.crypto.DeviceIdentity
import dev.j3pf.rp.data.crypto.DeviceKeyStore
import dev.j3pf.rp.data.crypto.E2eContentHub
import dev.j3pf.rp.data.crypto.EndpointIdentity
import dev.j3pf.rp.data.crypto.P256
import dev.j3pf.rp.data.crypto.PlatformEcdh
import dev.j3pf.rp.data.crypto.SealedContent
import dev.j3pf.rp.data.crypto.loadOrCreateDeviceIdentity
import dev.j3pf.rp.data.db.RpDatabase
import dev.j3pf.rp.data.repo.SettingsRepository
import dev.j3pf.rp.inMemoryDb
import dev.j3pf.rp.platform.AndroidPushEnvelopeCrypto
import dev.j3pf.rp.protocol.Danger
import dev.j3pf.rp.protocol.PromptCategory
import dev.j3pf.rp.protocol.PromptKind
import dev.j3pf.rp.protocol.PushKind
import dev.j3pf.rp.protocol.PushPromptBody
import dev.j3pf.rp.protocol.RpJson
import dev.j3pf.rp.testSession
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Push sellado por dispositivo (PROTOCOLO-V2 §10): la máquina sella el cuerpo para este teléfono y el
 * router lo abre antes de publicar la notificación.
 *
 * El circuito se prueba de verdad con dos pares P-256 de plataforma y el mismo AAD del contrato, no con
 * un cuerpo prefabricado: si el ECDH, la derivación o el AAD cambian, esto falla.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SealedPushRouterTest {
    private lateinit var ctx: Application
    private lateinit var nm: NotificationManager
    private lateinit var router: PushRouter
    private lateinit var device: DeviceIdentity

    private val agentId = "m:s"
    private val promptId = "01SEALED"
    private val machineId = "M1"

    private fun inMemoryKeyStore(): DeviceKeyStore {
        val map = mutableMapOf<String, String>()
        return object : DeviceKeyStore {
            override fun readDeviceKey(tag: String): String? = map[tag]

            override fun writeDeviceKey(
                tag: String,
                value: String,
            ) {
                map[tag] = value
            }
        }
    }

    @Before
    fun setUp() {
        runBlocking {
            ctx = ApplicationProvider.getApplicationContext()
            val cleanSettings = SettingsRepository(ctx)
            cleanSettings.setAgentMuted(agentId, muted = false)
            cleanSettings.setCriticalAlways(false)
            shadowOf(ctx).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
            nm = ctx.getSystemService(NotificationManager::class.java)

            val server = okhttp3.mockwebserver.MockWebServer().also { it.start() }
            val db: RpDatabase = inMemoryDb(ctx)
            val creds = FakeSecretStore(ctx, testSession(server.url("/").toString()))
            val settings = SettingsRepository(ctx)
            val factory = NotificationFactory(ctx, NotificationChannels(ctx), settings, NotificationDeduper(db.dedup()))
            router = PushRouter(factory, NotificationDeduper(db.dedup()), AndroidPushEnvelopeCrypto(), creds, settings, db.prompts())

            val keyStore = inMemoryKeyStore()
            E2eContentHub.install(keyStore)
            device = loadOrCreateDeviceIdentity(keyStore)!!
        }
    }

    @After
    fun tearDown() {
        E2eContentHub.reset()
    }

    /** Par de la "máquina": su blob privado de plataforma y su clave pública en SPKI base64url. */
    private fun machineKeyPair(): Pair<ByteArray, String> {
        val pair = PlatformEcdh.generate()!!
        return pair.privateBlob to P256.publicPointToSpkiBase64Url(pair.publicPoint)!!
    }

    private fun publishMachine(pubkey: String) {
        E2eContentHub.current()!!.observe(
            "agents.update",
            RpJson.parseToJsonElement(
                """{"upsert":[{"agentId":"$agentId","machineId":"$machineId","pubkey":"$pubkey"}]}""",
            ) as JsonObject,
        )
    }

    private fun sealedPush(machinePrivate: ByteArray, machinePubkey: String): JsonObject {
        val machineKeyId = EndpointIdentity.keyIdOfPubkey(machinePubkey)!!
        val body =
            PushPromptBody(
                promptId = promptId,
                agentId = agentId,
                agentLabel = "api",
                machineId = machineId,
                machineName = "PC",
                kind = PromptKind.CONFIRM,
                category = PromptCategory.PERMISSION,
                title = "¿Permitir rm -rf?",
                danger = Danger.LOW,
            )
        val plain = RpJson.encodeToString(PushPromptBody.serializer(), body)
        val shared = PlatformEcdh.sharedSecret(machinePrivate, device.publicPoint)!!
        val key = SealedContent.deriveContentKey(machineKeyId, device.keyId, shared)
        val sealed = SealedContent.seal(key, machineKeyId, plain, "push")
        return RpJson.parseToJsonElement(
            """{"s":1,"k":"${sealed.keyId}","n":"${sealed.nonce}","c":"${sealed.ciphertext}"}""",
        ) as JsonObject
    }

    private fun posted() = shadowOf(nm).getNotification(NotificationFactory.PROMPT_TAG, NotificationFactory.notificationId(promptId))

    @Test
    fun `abre el cuerpo sellado y publica la notificacion con su titulo`() {
        runBlocking {
            val (machinePrivate, machinePubkey) = machineKeyPair()
            publishMachine(machinePubkey)
            val enc = sealedPush(machinePrivate, machinePubkey)

            assertTrue(router.handleDirect(PushKind.PROMPT, JsonObject(emptyMap()), pushId = "01PUSH", enc = enc))
            // El título de la notificación es máquina · agente; el texto es el título del prompt sellado.
            val notification = posted()
            assertTrue(notification.extras.getString("android.title")!!.endsWith("PC · api"))
            assertEquals("¿Permitir rm -rf?", notification.extras.getCharSequence("android.text").toString())
        }
    }

    @Test
    fun `un cuerpo sellado que no se puede abrir se descarta en silencio`() {
        runBlocking {
            val enc = RpJson.parseToJsonElement("""{"s":1,"k":"AAAAAAAAAAAAAAAAAAAAAA","n":"AAAA","c":"AAAA"}""") as JsonObject
            assertFalse(router.handleDirect(PushKind.PROMPT, JsonObject(emptyMap()), pushId = "01PUSH", enc = enc))
            assertEquals(null, posted())
        }
    }

    @Test
    fun `handleFcm abre el campo enc sellado y publica la notificacion con su titulo`() {
        runBlocking {
            val (machinePrivate, machinePubkey) = machineKeyPair()
            publishMachine(machinePubkey)
            val enc = sealedPush(machinePrivate, machinePubkey)
            val innerJson = """{"pushId":"01FCM","enc":$enc}"""
            val pushKey = testSession("https://relay.example").pushKey
            val nonceBytes = ByteArray(12) { (it + 1).toByte() }
            val nonceB64 = android.util.Base64.encodeToString(nonceBytes, android.util.Base64.NO_WRAP)
            val cipherB64 = AndroidPushEnvelopeCrypto().encrypt(pushKey, nonceBytes, innerJson)

            val ok =
                router.handleFcm(
                    mapOf(
                        "v" to "1",
                        "k" to PushKind.PROMPT,
                        "n" to nonceB64,
                        "c" to cipherB64,
                    ),
                )

            assertTrue(ok)
            val notification = posted()
            assertTrue(notification.extras.getString("android.title")!!.endsWith("PC · api"))
            assertEquals("¿Permitir rm -rf?", notification.extras.getCharSequence("android.text").toString())
        }
    }

    @Test
    fun `handleFcm descarta en silencio cuando body enc no se puede abrir`() {
        runBlocking {
            val innerJson = """{"pushId":"01FCMBAD","enc":{"s":1,"k":"AAAAAAAAAAAAAAAAAAAAAA","n":"AAAA","c":"AAAA"}}"""
            val pushKey = testSession("https://relay.example").pushKey
            val nonceBytes = ByteArray(12) { (it + 2).toByte() }
            val nonceB64 = android.util.Base64.encodeToString(nonceBytes, android.util.Base64.NO_WRAP)
            val cipherB64 = AndroidPushEnvelopeCrypto().encrypt(pushKey, nonceBytes, innerJson)

            val ok =
                router.handleFcm(
                    mapOf(
                        "v" to "1",
                        "k" to PushKind.PROMPT,
                        "n" to nonceB64,
                        "c" to cipherB64,
                    ),
                )

            assertFalse(ok)
            assertEquals(null, posted())
        }
    }

    @Test
    fun `handleDirect tambien abre enc anidado dentro de body como lo emite el relay`() {
        runBlocking {
            val (machinePrivate, machinePubkey) = machineKeyPair()
            publishMachine(machinePubkey)
            val enc = sealedPush(machinePrivate, machinePubkey)
            val bodyWithEnc = RpJson.parseToJsonElement("""{"pushId":"01DIR","enc":$enc}""") as JsonObject

            assertTrue(router.handleDirect(PushKind.PROMPT, bodyWithEnc, pushId = "01DIR", enc = null))
            val notification = posted()
            assertTrue(notification.extras.getString("android.title")!!.endsWith("PC · api"))
            assertEquals("¿Permitir rm -rf?", notification.extras.getCharSequence("android.text").toString())
        }
    }
}
