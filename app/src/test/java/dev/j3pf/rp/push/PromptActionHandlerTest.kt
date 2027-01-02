package dev.j3pf.rp.push

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.testing.WorkManagerTestInitHelper
import dev.j3pf.rp.FakeSecretStore
import dev.j3pf.rp.R
import dev.j3pf.rp.data.net.RelayApi
import dev.j3pf.rp.data.repo.SettingsRepository
import dev.j3pf.rp.inMemoryDb
import dev.j3pf.rp.protocol.PromptKind
import dev.j3pf.rp.protocol.PromptOption
import dev.j3pf.rp.protocol.PushPromptBody
import dev.j3pf.rp.protocol.PushSettledBody
import dev.j3pf.rp.testClient
import dev.j3pf.rp.testSession
import dev.j3pf.rp.util.stableId
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** El receiver llama a la API; ok / 409 retiran la notificación, sin red la dejan y encolan WorkManager. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PromptActionHandlerTest {
    private lateinit var ctx: Application
    private lateinit var server: MockWebServer
    private lateinit var nm: NotificationManager
    private lateinit var factory: NotificationFactory
    private lateinit var handler: PromptActionHandler
    private val notifId = NotificationFactory.notificationId("01PROMPT")

    @Before
    fun setUp() {
        runBlocking {
            ctx = ApplicationProvider.getApplicationContext()
            WorkManagerTestInitHelper.initializeTestWorkManager(ctx, Configuration.Builder().build())
            shadowOf(ctx).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
            server = MockWebServer().also { it.start() }
            nm = ctx.getSystemService(NotificationManager::class.java)
            val secrets = FakeSecretStore(ctx, testSession(server.url("/").toString()))
            val db = inMemoryDb(ctx)
            factory = NotificationFactory(ctx, NotificationChannels(ctx), SettingsRepository(ctx), NotificationDeduper(db.dedup()))
            handler = PromptActionHandler(RelayApi(testClient(), secrets), factory, db.prompts(), db.outbox(), secrets)
            factory.showPrompt(
                PushPromptBody(
                    promptId = "01PROMPT",
                    agentId = "m:s",
                    agentLabel = "api",
                    machineId = "M1",
                    machineName = "PC",
                    kind = PromptKind.CONFIRM,
                    title = "¿Permitir?",
                    options = listOf(PromptOption("0", "Permitir"), PromptOption("2", "Denegar")),
                ),
            )
        }
    }

    @After
    fun tearDown() = server.shutdown()

    private fun intent(
        kind: String,
        option: String? = null,
    ) = Intent(PromptActionReceiver.ACTION_ANSWER).apply {
        putExtra(PromptActionReceiver.EXTRA_PROMPT_ID, "01PROMPT")
        putExtra(PromptActionReceiver.EXTRA_NOTIF_ID, notifId)
        putExtra(PromptActionReceiver.EXTRA_AGENT_LABEL, "api")
        putExtra(PromptActionReceiver.EXTRA_ANSWER_KIND, kind)
        option?.let { putExtra(PromptActionReceiver.EXTRA_OPTION_ID, it) }
    }

    private fun current() = shadowOf(nm).getNotification(NotificationFactory.PROMPT_TAG, notifId)

    @Test
    fun `permitir envia la respuesta y retira la notificacion`() {
        runBlocking {
            server.enqueue(MockResponse().setBody("""{"ok":true}"""))
            assertNotNull(current())
            handler.handle(ctx, intent(PromptActionReceiver.ANSWER_OPTION, "0"))
            val req = server.takeRequest()
            assertEquals("/v1/prompts/01PROMPT/answer", req.path)
            assertEquals("""{"answer":{"optionIds":["0"]}}""", req.body.readUtf8())
            assertNull(current())
        }
    }

    @Test
    fun `confirm yes envia confirmed true`() {
        runBlocking {
            server.enqueue(MockResponse().setBody("""{"ok":true}"""))
            handler.handle(ctx, intent(PromptActionReceiver.ANSWER_CONFIRM_YES))
            assertEquals("""{"answer":{"confirmed":true}}""", server.takeRequest().body.readUtf8())
        }
    }

    @Test
    fun `409 tambien retira la notificacion`() {
        runBlocking {
            server.enqueue(MockResponse().setResponseCode(409))
            handler.handle(ctx, intent(PromptActionReceiver.ANSWER_CONFIRM_NO))
            assertNull(current())
        }
    }

    @Test
    fun `404 fallo no reintentable retira la notificacion sin encolar WorkManager`() {
        runBlocking {
            server.enqueue(MockResponse().setResponseCode(404).setBody("""{"error":"not_found"}"""))
            handler.handle(ctx, intent(PromptActionReceiver.ANSWER_CONFIRM_NO))
            assertNull(current())
            val infos =
                androidx.work.WorkManager
                    .getInstance(ctx)
                    .getWorkInfosForUniqueWork("answer-01PROMPT")
                    .get()
            assertEquals(0, infos.size)
        }
    }

    @Test
    fun `400 AnswerOutcome Failed muestra error en la notificacion sin encolar WorkManager`() {
        runBlocking {
            server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":"bad_request"}"""))
            handler.handle(ctx, intent(PromptActionReceiver.ANSWER_CONFIRM_NO))
            val n = current()
            assertNotNull(n)
            assertEquals("No se pudo enviar la respuesta", n.extras.getString(android.app.Notification.EXTRA_TEXT))
            val infos =
                androidx.work.WorkManager
                    .getInstance(ctx)
                    .getWorkInfosForUniqueWork("answer-01PROMPT")
                    .get()
            assertEquals(0, infos.size)
        }
    }

    @Test
    fun `429 muestra reintento y encola WorkManager`() {
        runBlocking {
            server.enqueue(MockResponse().setResponseCode(429).setBody("""{"error":"too_many_attempts"}"""))
            handler.handle(ctx, intent(PromptActionReceiver.ANSWER_CONFIRM_YES))
            val n = current()
            assertNotNull(n) // 429 → Queued: la notificación pasa a "Sin conexión · se reintentará"
            assertEquals(ctx.getString(dev.j3pf.rp.R.string.notif_retrying), n.extras.getString(android.app.Notification.EXTRA_TEXT))
            val infos =
                androidx.work.WorkManager
                    .getInstance(ctx)
                    .getWorkInfosForUniqueWork("answer-01PROMPT")
                    .get()
            assertEquals(1, infos.size, "429 encola el reintento por WorkManager")
        }
    }

    @Test
    fun `sin red muestra reintento y encola WorkManager`() {
        runBlocking {
            server.shutdown()
            handler.handle(ctx, intent(PromptActionReceiver.ANSWER_CONFIRM_YES))
            val n = current()
            assertNotNull(n) // la notificación se queda, ahora como "se reintentará"
            assertEquals(ctx.getString(dev.j3pf.rp.R.string.notif_retrying), n.extras.getString(android.app.Notification.EXTRA_TEXT))
            val infos =
                androidx.work.WorkManager
                    .getInstance(ctx)
                    .getWorkInfosForUniqueWork("answer-01PROMPT")
                    .get()
            assertEquals(1, infos.size)
        }
    }

    @Test
    fun `responder agente con 401 conserva el mensaje en outbox y encola reintento`() {
        runBlocking {
            val db = inMemoryDb(ctx)
            val secrets = FakeSecretStore(ctx, testSession(server.url("/").toString()))
            val localHandler = PromptActionHandler(RelayApi(testClient(), secrets), factory, db.prompts(), db.outbox(), secrets)
            server.enqueue(MockResponse().setResponseCode(401))

            val replyIntent =
                Intent(PromptActionReceiver.ACTION_REPLY_AGENT).apply {
                    putExtra(PromptActionReceiver.EXTRA_AGENT_ID, "m:s")
                    putExtra(PromptActionReceiver.EXTRA_NOTIF_ID, 42)
                }
            val results = android.os.Bundle().apply { putCharSequence(PromptActionReceiver.KEY_TEXT, "hola desde notif") }
            androidx.core.app.RemoteInput.addResultsToIntent(
                arrayOf(
                    androidx.core.app.RemoteInput
                        .Builder(PromptActionReceiver.KEY_TEXT)
                        .build(),
                ),
                replyIntent,
                results,
            )

            localHandler.handle(ctx, replyIntent)
            val pending = db.outbox().all("r1")
            assertEquals(1, pending.size)
        }
    }

    @Test
    fun `mark as read retira la notificacion sin llamar al relay e ignora tags no permitidos`() {
        runBlocking {
            assertNotNull(shadowOf(nm).getNotification(NotificationFactory.PROMPT_TAG, notifId))

            val bogusIntent =
                Intent(PromptActionReceiver.ACTION_MARK_READ).apply {
                    putExtra(PromptActionReceiver.EXTRA_NOTIF_TAG, "arbitrary_tag")
                    putExtra(PromptActionReceiver.EXTRA_NOTIF_ID, notifId)
                }
            handler.handle(ctx, bogusIntent)
            assertNotNull(shadowOf(nm).getNotification(NotificationFactory.PROMPT_TAG, notifId))
            assertEquals(0, server.requestCount)

            val validIntent =
                Intent(PromptActionReceiver.ACTION_MARK_READ).apply {
                    putExtra(PromptActionReceiver.EXTRA_NOTIF_TAG, NotificationFactory.PROMPT_TAG)
                    putExtra(PromptActionReceiver.EXTRA_NOTIF_ID, notifId)
                }
            handler.handle(ctx, validIntent)
            assertNull(shadowOf(nm).getNotification(NotificationFactory.PROMPT_TAG, notifId))
            assertEquals(0, server.requestCount)
        }
    }

    @Test
    fun `mark as read on prompt dismisses prompt and prunes orphan group summary`() {
        runBlocking {
            val summaryId = stableId("summary:m:s")
            assertNotNull(shadowOf(nm).getNotification(NotificationFactory.PROMPT_TAG, notifId))
            assertNotNull(shadowOf(nm).getNotification(NotificationFactory.SUMMARY_TAG, summaryId))

            val markReadIntent =
                Intent(PromptActionReceiver.ACTION_MARK_READ).apply {
                    putExtra(PromptActionReceiver.EXTRA_NOTIF_TAG, NotificationFactory.PROMPT_TAG)
                    putExtra(PromptActionReceiver.EXTRA_NOTIF_ID, notifId)
                }
            handler.handle(ctx, markReadIntent)

            assertNull(shadowOf(nm).getNotification(NotificationFactory.PROMPT_TAG, notifId))
            assertNull(shadowOf(nm).getNotification(NotificationFactory.SUMMARY_TAG, summaryId))
            assertEquals(0, server.requestCount)
        }
    }

    @Test
    fun `mark as read on grouped settled notifications cancels summary once fewer than 2 children remain`() {
        runBlocking {
            factory.showSettled(
                PushSettledBody(
                    agentId = "m:a1",
                    agentLabel = "agent-1",
                    preview = "Done 1",
                    machineId = "M1",
                    machineName = "PC",
                ),
            )
            factory.showSettled(
                PushSettledBody(
                    agentId = "m:a2",
                    agentLabel = "agent-2",
                    preview = "Done 2",
                    machineId = "M1",
                    machineName = "PC",
                ),
            )

            val id1 = stableId("settled:m:a1")
            val id2 = stableId("settled:m:a2")
            val summaryId = stableId("summary:settled")
            assertNotNull(shadowOf(nm).getNotification(NotificationFactory.SETTLED_TAG, id1))
            assertNotNull(shadowOf(nm).getNotification(NotificationFactory.SETTLED_TAG, id2))
            assertNotNull(shadowOf(nm).getNotification(NotificationFactory.SUMMARY_TAG, summaryId))

            val firstMarkRead =
                Intent(PromptActionReceiver.ACTION_MARK_READ).apply {
                    putExtra(PromptActionReceiver.EXTRA_NOTIF_TAG, NotificationFactory.SETTLED_TAG)
                    putExtra(PromptActionReceiver.EXTRA_NOTIF_ID, id1)
                }
            handler.handle(ctx, firstMarkRead)

            assertNull(shadowOf(nm).getNotification(NotificationFactory.SETTLED_TAG, id1))
            assertNotNull(shadowOf(nm).getNotification(NotificationFactory.SETTLED_TAG, id2))
            assertNull(shadowOf(nm).getNotification(NotificationFactory.SUMMARY_TAG, summaryId))

            val secondMarkRead =
                Intent(PromptActionReceiver.ACTION_MARK_READ).apply {
                    putExtra(PromptActionReceiver.EXTRA_NOTIF_TAG, NotificationFactory.SETTLED_TAG)
                    putExtra(PromptActionReceiver.EXTRA_NOTIF_ID, id2)
                }
            handler.handle(ctx, secondMarkRead)

            assertNull(shadowOf(nm).getNotification(NotificationFactory.SETTLED_TAG, id2))
            assertNull(shadowOf(nm).getNotification(NotificationFactory.SUMMARY_TAG, summaryId))
            assertEquals(0, server.requestCount)
        }
    }

    @Test
    fun `mark as read dismisses notification with id 0 and ignores missing or negative id`() {
        runBlocking {
            NotificationChannels(ctx).ensureServiceChannel()
            val zeroNotif =
                NotificationCompat
                    .Builder(ctx, NotificationChannels.SERVICE_CHANNEL)
                    .setSmallIcon(R.drawable.ic_stat_rp)
                    .setContentTitle("PC · zero")
                    .setContentText("Done")
                    .build()
            nm.notify(NotificationFactory.SETTLED_TAG, 0, zeroNotif)
            assertNotNull(shadowOf(nm).getNotification(NotificationFactory.SETTLED_TAG, 0))

            val missingIdIntent =
                Intent(PromptActionReceiver.ACTION_MARK_READ).apply {
                    putExtra(PromptActionReceiver.EXTRA_NOTIF_TAG, NotificationFactory.SETTLED_TAG)
                }
            handler.handle(ctx, missingIdIntent)
            assertNotNull(shadowOf(nm).getNotification(NotificationFactory.SETTLED_TAG, 0))

            val negativeIdIntent =
                Intent(PromptActionReceiver.ACTION_MARK_READ).apply {
                    putExtra(PromptActionReceiver.EXTRA_NOTIF_TAG, NotificationFactory.SETTLED_TAG)
                    putExtra(PromptActionReceiver.EXTRA_NOTIF_ID, -1)
                }
            handler.handle(ctx, negativeIdIntent)
            assertNotNull(shadowOf(nm).getNotification(NotificationFactory.SETTLED_TAG, 0))

            val zeroIdIntent =
                Intent(PromptActionReceiver.ACTION_MARK_READ).apply {
                    putExtra(PromptActionReceiver.EXTRA_NOTIF_TAG, NotificationFactory.SETTLED_TAG)
                    putExtra(PromptActionReceiver.EXTRA_NOTIF_ID, 0)
                }
            handler.handle(ctx, zeroIdIntent)
            assertNull(shadowOf(nm).getNotification(NotificationFactory.SETTLED_TAG, 0))
            assertEquals(0, server.requestCount)
        }
    }

    @Test
    fun `responder agente en modo directo rechaza envio sin clave o con huella distinta sin encolar ni enviar`() {
        runBlocking {
            val db = inMemoryDb(ctx)
            val pinnedFingerprint = "qLNV4haRjb3tLsm-JOmlOP"
            val directSecrets =
                FakeSecretStore(
                    ctx,
                    testSession(server.url("/").toString()).copy(
                        endpointKind = dev.j3pf.rp.data.secure.Session.ENDPOINT_DIRECT,
                        fingerprint = pinnedFingerprint,
                    ),
                )
            val localHandler = PromptActionHandler(RelayApi(testClient(), directSecrets), factory, db.prompts(), db.outbox(), directSecrets)

            fun replyIntent(text: String) =
                Intent(PromptActionReceiver.ACTION_REPLY_AGENT).apply {
                    putExtra(PromptActionReceiver.EXTRA_AGENT_ID, "m:s")
                    putExtra(PromptActionReceiver.EXTRA_NOTIF_ID, 42)
                }.also { intent ->
                    val results = android.os.Bundle().apply { putCharSequence(PromptActionReceiver.KEY_TEXT, text) }
                    androidx.core.app.RemoteInput.addResultsToIntent(
                        arrayOf(
                            androidx.core.app.RemoteInput
                                .Builder(PromptActionReceiver.KEY_TEXT)
                                .build(),
                        ),
                        intent,
                        results,
                    )
                }

            try {
                // Missing key on pinned session -> refuse
                dev.j3pf.rp.data.crypto.E2eContentHub.install(directSecrets) { directSecrets.current()?.fingerprint }
                localHandler.handle(ctx, replyIntent("secret without key"))
                assertEquals(0, db.outbox().all("r1").size, "Refused reply must not persist plaintext in outbox")
                assertEquals(0, server.requestCount, "Refused reply must not send HTTP request")

                // Pin mismatch -> refuse
                val wrongPubkey =
                    "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEdSiuop9zlQ75KkgLJGa9BxJg-1cQZNWzDgGBS-cgW5qOkAXT6SYq0aQliM9YN-NobvqUEkzQE_Kfj0fKWxRMxw"
                dev.j3pf.rp.data.crypto.E2eContentHub.observe(
                    dev.j3pf.rp.protocol.MsgType.AGENTS_UPDATE,
                    dev.j3pf.rp.protocol.RpJson.parseToJsonElement(
                        """{"upsert":[{"agentId":"m:s","machineId":"m","pubkey":"$wrongPubkey"}]}""",
                    ) as kotlinx.serialization.json.JsonObject,
                )
                localHandler.handle(ctx, replyIntent("secret with wrong key"))
                assertEquals(0, db.outbox().all("r1").size, "Pin mismatch reply must not persist plaintext in outbox")
                assertEquals(0, server.requestCount, "Pin mismatch reply must not send HTTP request")
            } finally {
                dev.j3pf.rp.data.crypto.E2eContentHub.reset()
            }
        }
    }

    @Test
    fun `remote input prompt answer in direct mode seals with prompt answer AAD and refuses when key missing`() {
        runBlocking {
            val db = inMemoryDb(ctx)
            val machinePair = dev.j3pf.rp.data.crypto.PlatformEcdh.generate()!!
            val machinePubkey = dev.j3pf.rp.data.crypto.P256.publicPointToSpkiBase64Url(machinePair.publicPoint)!!
            val machineKeyId = dev.j3pf.rp.data.crypto.EndpointIdentity.keyIdOfPubkey(machinePubkey)!!
            val directSecrets =
                FakeSecretStore(
                    ctx,
                    testSession(server.url("/").toString()).copy(
                        endpointKind = dev.j3pf.rp.data.secure.Session.ENDPOINT_DIRECT,
                        fingerprint = machineKeyId,
                    ),
                )
            val localHandler =
                PromptActionHandler(RelayApi(testClient(), directSecrets), factory, db.prompts(), db.outbox(), directSecrets, db.agents())

            fun textAnswerIntent(text: String) =
                Intent(PromptActionReceiver.ACTION_ANSWER).apply {
                    putExtra(PromptActionReceiver.EXTRA_PROMPT_ID, "01PROMPT")
                    putExtra(PromptActionReceiver.EXTRA_AGENT_ID, "m:s")
                    putExtra(PromptActionReceiver.EXTRA_MACHINE_ID, "M1")
                    putExtra(PromptActionReceiver.EXTRA_NOTIF_ID, notifId)
                    putExtra(PromptActionReceiver.EXTRA_AGENT_LABEL, "api")
                    putExtra(PromptActionReceiver.EXTRA_ANSWER_KIND, PromptActionReceiver.ANSWER_TEXT)
                }.also { intent ->
                    val results = android.os.Bundle().apply { putCharSequence(PromptActionReceiver.KEY_TEXT, text) }
                    androidx.core.app.RemoteInput.addResultsToIntent(
                        arrayOf(
                            androidx.core.app.RemoteInput
                                .Builder(PromptActionReceiver.KEY_TEXT)
                                .build(),
                        ),
                        intent,
                        results,
                    )
                }

            try {
                dev.j3pf.rp.data.crypto.E2eContentHub.install(directSecrets, machineKeyCache = directSecrets) {
                    directSecrets.current()?.fingerprint
                }

                // Missing machine key -> refused, updates notification with refusal status, zero HTTP calls, zero WorkManager jobs.
                localHandler.handle(ctx, textAnswerIntent("secret remote input"))
                assertEquals(0, server.requestCount)
                val refusedNotif = current()
                assertNotNull(refusedNotif)
                assertEquals(
                    dev.j3pf.rp.data.crypto.SealRefusalReason.MISSING_KEY.let {
                        with(dev.j3pf.rp.data.crypto.SealRefusalReason.MISSING_KEY) {
                            "No se puede enviar: falta la clave cifrada del equipo"
                        }
                    },
                    refusedNotif.extras.getString(android.app.Notification.EXTRA_TEXT),
                )
                assertEquals(
                    0,
                    androidx.work.WorkManager.getInstance(ctx).getWorkInfosForUniqueWork("answer-01PROMPT").get().size,
                )

                // Observe machine key -> seals RemoteInput text with ("prompt.answer", "01PROMPT").
                dev.j3pf.rp.data.crypto.E2eContentHub.observe(
                    dev.j3pf.rp.protocol.MsgType.MACHINES_UPDATE,
                    dev.j3pf.rp.protocol.RpJson.parseToJsonElement(
                        """{"upsert":[{"machineId":"M1","pubkey":"$machinePubkey"}]}""",
                    ) as kotlinx.serialization.json.JsonObject,
                )
                server.enqueue(MockResponse().setBody("""{"ok":true}"""))
                localHandler.handle(ctx, textAnswerIntent("solo rama staging"))

                val req = server.takeRequest()
                val decoded =
                    dev.j3pf.rp.protocol.RpJson.decodeFromString(
                        dev.j3pf.rp.protocol.AnswerPromptRequest.serializer(),
                        req.body.readUtf8(),
                    )
                val sealed = decoded.answer.text as? dev.j3pf.rp.protocol.TextOrSealed.Sealed
                assertNotNull(sealed)

                val deviceIdentity = dev.j3pf.rp.data.crypto.loadOrCreateDeviceIdentity(directSecrets)!!
                val shared = dev.j3pf.rp.data.crypto.PlatformEcdh.sharedSecret(machinePair.privateBlob, deviceIdentity.publicPoint)!!
                val machineKey = dev.j3pf.rp.data.crypto.SealedContent.deriveContentKey(machineKeyId, deviceIdentity.keyId, shared)
                assertEquals(
                    "solo rama staging",
                    dev.j3pf.rp.data.crypto.SealedContent.open(
                        machineKey,
                        dev.j3pf.rp.data.crypto.SealedContent.Field.Sealed(sealed.keyId, sealed.nonce, sealed.ciphertext),
                        dev.j3pf.rp.protocol.MsgType.PROMPT_ANSWER,
                        "01PROMPT",
                    ),
                )
                assertNull(current())
            } finally {
                dev.j3pf.rp.data.crypto.E2eContentHub.reset()
            }
        }
    }
}
