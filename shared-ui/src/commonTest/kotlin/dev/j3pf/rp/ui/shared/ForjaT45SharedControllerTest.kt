package dev.j3pf.rp.ui.shared

import dev.j3pf.rp.client.http.RelayHttpRequest
import dev.j3pf.rp.client.http.RelayHttpResponse
import dev.j3pf.rp.client.http.RelayHttpTransport
import dev.j3pf.rp.data.crypto.E2eContentHub
import dev.j3pf.rp.data.net.ApiResult
import dev.j3pf.rp.data.ports.HeldDraftRecord
import dev.j3pf.rp.data.secure.EncryptedKeyValueSecretStore
import dev.j3pf.rp.data.secure.InMemorySecretKeyValueBacking
import dev.j3pf.rp.data.secure.Session
import dev.j3pf.rp.protocol.AgentSummary
import dev.j3pf.rp.protocol.Answer
import dev.j3pf.rp.protocol.AppWelcome
import dev.j3pf.rp.protocol.ContentCodec
import dev.j3pf.rp.protocol.Envelope
import dev.j3pf.rp.protocol.MsgType
import dev.j3pf.rp.protocol.Prompt
import dev.j3pf.rp.protocol.PromptKind
import dev.j3pf.rp.ui.chat.DeliveryChoice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ForjaT45SharedControllerTest {
    @Test
    fun `direct mode without fingerprint still enforces requiresEncryption for chat send and prompt answer`() =
        runBlocking {
            val previousResolver = ContentCodec.unseal
            val previousCallback = E2eContentHub.onDirectoryUsable
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val secrets = EncryptedKeyValueSecretStore(InMemorySecretKeyValueBacking())
            secrets.save(
                Session(
                    relayId = "r1",
                    relayUrl = "https://direct.example",
                    relayName = "Direct",
                    deviceId = "d1",
                    deviceToken = "tok",
                    pushKey = "pk",
                    endpointKind = Session.ENDPOINT_DIRECT,
                    fingerprint = null,
                ),
            )
            val sentFrames = mutableListOf<String>()
            val httpRequests = mutableListOf<RelayHttpRequest>()
            val transport =
                object : RelayHttpTransport {
                    override suspend fun execute(request: RelayHttpRequest): ApiResult<RelayHttpResponse> {
                        httpRequests += request
                        return ApiResult.Ok(RelayHttpResponse(200, """{"ok":true}"""))
                    }
                }
            val controller =
                SharedAppController(
                    scope = scope,
                    secrets = secrets,
                    httpTransport = transport,
                    biometricAuthorizer = PermissiveBiometricAuthorizer,
                    isSocketConnected = { true },
                    sendSocketText = { frame ->
                        sentFrames += frame
                        true
                    },
                )
            try {
                // Inject welcome with an agent & prompt, but no machine pubkey
                controller.wsClient.onText(
                    Envelope
                        .of(
                            MsgType.APP_WELCOME,
                            AppWelcome(
                                machines = emptyList(),
                                agents = listOf(AgentSummary(agentId = "m1:a1", machineId = "m1", online = true)),
                                openPrompts = listOf(Prompt("p1", "m1:a1", PromptKind.INPUT, "Secret?")),
                            ),
                        ).encode(),
                )

                // Ignore any startup GET refresh requests; only POST/send/answer traffic matters below.
                httpRequests.clear()
                sentFrames.clear()

                val chatSession = controller.chatSessions.open("m1:a1")
                controller.sendChatMessage(chatSession, "top secret", DeliveryChoice.AUTO, workingDelivery = "auto", working = false)
                controller.answerPrompt("p1", Answer.text("secret answer"))

                assertTrue(
                    sentFrames.none { it.contains("top secret") || it.contains("secret answer") },
                    "Direct mode without fingerprint must refuse plaintext over WS",
                )
                val summary = httpRequests.map { "${it.method} ${it.url} body=${it.body}" }
                assertTrue(
                    httpRequests.isEmpty(),
                    "Direct mode without fingerprint must refuse plaintext over HTTP, got: $summary",
                )
            } finally {
                controller.dispose()
                scope.cancel()
                ContentCodec.unseal = previousResolver
                E2eContentHub.onDirectoryUsable = previousCallback
            }
        }

    @Test
    fun `explicit agent close, forget, and purge clear per-agent persisted orphans`() =
        runBlocking {
            val previousResolver = ContentCodec.unseal
            val previousCallback = E2eContentHub.onDirectoryUsable
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val secrets = EncryptedKeyValueSecretStore(InMemorySecretKeyValueBacking())
            secrets.save(
                Session(
                    relayId = "r1",
                    relayUrl = "https://relay.example",
                    relayName = "Relay",
                    deviceId = "d1",
                    deviceToken = "tok",
                    pushKey = "pk",
                ),
            )
            lateinit var controller: SharedAppController
            controller =
                SharedAppController(
                    scope = scope,
                    secrets = secrets,
                    biometricAuthorizer = PermissiveBiometricAuthorizer,
                    isSocketConnected = { true },
                    sendSocketText = { frame ->
                        val env = Envelope.parse(frame)
                        if (env.t in setOf(MsgType.AGENT_CLOSE, MsgType.AGENT_FORGET, MsgType.AGENT_PURGE)) {
                            controller.wsClient.onText(
                                Envelope(t = "ack", re = env.id).encode(),
                            )
                        }
                        true
                    },
                )
            try {
                suspend fun seed(agentId: String) {
                    controller.draftStore.put("r1", agentId, "draft-$agentId", 10L)
                    controller.heldDraftStore.put(HeldDraftRecord("r1", agentId, "msg-$agentId", "held", 0, 10L))
                    controller.agentSeenStore.markSeen("r1", agentId, 5L, 5L, 10L)
                    controller.chatQueueStore.replace("r1", agentId, listOf("queued"), 10L)
                    controller.setDraft(agentId, "draft-$agentId")
                }

                suspend fun assertCleaned(agentId: String) {
                    assertNull(controller.draftStore.get("r1", agentId), "draftStore must be cleared for $agentId")
                    assertTrue(controller.heldDraftStore.list("r1", agentId).isEmpty(), "heldDraftStore must be cleared for $agentId")
                    assertNull(controller.agentSeenStore.get("r1", agentId), "agentSeenStore must be cleared for $agentId")
                    assertTrue(controller.chatQueueStore.list("r1", agentId).isEmpty(), "chatQueueStore must be cleared for $agentId")
                    assertEquals("", controller.getDraft(agentId))
                }

                controller.draftPersistDebounceMs = 0L
                seed("m1:close")
                seed("m1:purge")
                seed("m1:keep")

                controller.closeOrQuitAgent("m1:close")
                assertCleaned("m1:close")

                controller.purgeArchived("m1:purge")
                assertCleaned("m1:purge")

                assertNotNull(controller.draftStore.get("r1", "m1:keep"))
                assertEquals(1, controller.heldDraftStore.list("r1", "m1:keep").size)
                assertNotNull(controller.agentSeenStore.get("r1", "m1:keep"))
                assertEquals(listOf("queued"), controller.chatQueueStore.list("r1", "m1:keep"))
            } finally {
                controller.dispose()
                scope.cancel()
                ContentCodec.unseal = previousResolver
                E2eContentHub.onDirectoryUsable = previousCallback
            }
        }
}
