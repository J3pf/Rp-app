package dev.j3pf.rp.ui.shared

import dev.j3pf.rp.client.http.RelayHttpRequest
import dev.j3pf.rp.client.http.RelayHttpResponse
import dev.j3pf.rp.client.http.RelayHttpTransport
import dev.j3pf.rp.data.crypto.E2eContentHub
import dev.j3pf.rp.data.crypto.loadOrCreateDeviceIdentity
import dev.j3pf.rp.data.net.ApiResult
import dev.j3pf.rp.data.repo.PairResult
import dev.j3pf.rp.data.repo.SendResult
import dev.j3pf.rp.data.secure.EncryptedKeyValueSecretStore
import dev.j3pf.rp.data.secure.InMemorySecretKeyValueBacking
import dev.j3pf.rp.data.secure.Session
import dev.j3pf.rp.protocol.ContentCodec
import dev.j3pf.rp.protocol.Envelope
import dev.j3pf.rp.protocol.MsgType
import dev.j3pf.rp.protocol.RpJson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SharedAppControllerE2eTest {
    @Test
    fun `controller registers unseal and websocket preserves content sealed for an unknown key`() {
        val previousResolver = ContentCodec.unseal
        val previousDirectoryCallback = E2eContentHub.onDirectoryUsable
        E2eContentHub.onDirectoryUsable = null
        ContentCodec.unseal = null
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var controller: SharedAppController? = null

        try {
            val active = createInMemorySocketController(scope)
            controller = active
            assertNotNull(ContentCodec.unseal)
            assertNotNull(E2eContentHub.onDirectoryUsable, "directory usability must trigger a fresh app.hello")

            val body =
                buildJsonObject {
                    put(
                        "messages",
                        buildJsonArray {
                            add(
                                buildJsonObject {
                                    put("seq", JsonPrimitive(3))
                                    put(
                                        "lastPreview",
                                        buildJsonObject {
                                            put("s", JsonPrimitive(1))
                                            put("k", JsonPrimitive("unknown-controller-wiring-key"))
                                            put("n", JsonPrimitive("nonce"))
                                            put("c", JsonPrimitive("ciphertext"))
                                        },
                                    )
                                },
                            )
                        },
                    )
                }
            var received: Envelope? = null
            val collector =
                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    active.wsClient.messages
                        .take(1)
                        .collect { received = it }
                }

            val inbound = Envelope(t = MsgType.AGENT_HISTORY, d = body).encode()
            active.wsClient.onText(inbound)

            val delivered = assertNotNull(received)
            assertEquals(body, delivered.d)
            assertTrue(collector.isCompleted)
        } finally {
            controller?.dispose()
            scope.cancel()
            ContentCodec.unseal = previousResolver
            E2eContentHub.onDirectoryUsable = previousDirectoryCallback
        }
    }

    @Test
    fun `shared controller sends pubkey on pair, resets hub on logout, and refuses plaintext on pinned mismatch`() {
        val previousResolver = ContentCodec.unseal
        val previousDirectoryCallback = E2eContentHub.onDirectoryUsable
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val capturedRequests = mutableListOf<RelayHttpRequest>()
        val transport =
            RelayHttpTransport { req ->
                capturedRequests += req
                when {
                    req.url.endsWith("/healthz") -> ApiResult.Ok(RelayHttpResponse(200, """{"ok":true}"""))
                    req.url.endsWith("/v1/pair/device") ->
                        ApiResult.Ok(
                            RelayHttpResponse(
                                200,
                                """{"deviceId":"dev-1","deviceToken":"tok-1","pushKey":"AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8="}""",
                            ),
                        )
                    else -> ApiResult.Ok(RelayHttpResponse(200, """{"ok":true}"""))
                }
            }
        val secrets = EncryptedKeyValueSecretStore(InMemorySecretKeyValueBacking())
        var controller: SharedAppController? = null

        try {
            val active = createInMemorySocketController(scope, secrets = secrets, httpTransport = transport)
            controller = active
            var completed = false
            var failure: Throwable? = null

            val job =
                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    try {
                        val expectedPubkey = assertNotNull(loadOrCreateDeviceIdentity(secrets)).pubkeyBase64Url
                        val fingerprint = "qLNV4haRjb3tLsm-JOmlOP"
                        val pairRes = active.sessionPolicy.pair("https://direct.example", "ABCDEF", Session.ENDPOINT_DIRECT, fingerprint)
                        assertEquals(PairResult.Success, pairRes)

                        val pairReq = capturedRequests.first { it.url.endsWith("/v1/pair/device") }
                        val pairBody = RpJson.parseToJsonElement(assertNotNull(pairReq.body)) as JsonObject
                        assertEquals(expectedPubkey, pairBody["pubkey"]?.jsonPrimitive?.contentOrNull)

                        // Fail-closed: pinned Direct Mode session without matching machine key must refuse send.
                        val sendCountBefore = capturedRequests.size
                        val session = active.chatSessions.open("m:s")
                        val refused = session.send("do not leak")
                        assertIs<SendResult.Failed>(refused)
                        assertEquals(sendCountBefore, capturedRequests.size, "Refused send must not make any HTTP call")

                        // Logout resets E2eContentHub and wipes stored keypair.
                        active.sessionPolicy.logout()
                        assertNull(E2eContentHub.current())
                        assertNull(E2eContentHub.advertisedCaps())

                        // Re-pairing after logout generates a fresh device identity and sends the new pubkey.
                        val rePairRes = active.sessionPolicy.pair("https://direct2.example", "GHIJKL", Session.ENDPOINT_DIRECT, fingerprint)
                        assertEquals(PairResult.Success, rePairRes)
                        val secondPairReq = capturedRequests.last { it.url.endsWith("/v1/pair/device") }
                        val secondPairBody = RpJson.parseToJsonElement(assertNotNull(secondPairReq.body)) as JsonObject
                        val secondPubkey = secondPairBody["pubkey"]?.jsonPrimitive?.contentOrNull
                        assertNotNull(secondPubkey)
                        assertNotEquals(expectedPubkey, secondPubkey, "Post-logout pairing must send the newly generated device pubkey")
                        assertNotNull(E2eContentHub.current(), "Re-pairing must reinstall E2eContentHub cleanly")
                        completed = true
                    } catch (t: Throwable) {
                        failure = t
                    }
                }
            failure?.let { throw it }
            assertTrue(job.isCompleted && completed, "Coroutine test body must run to completion synchronously")
        } finally {
            controller?.dispose()
            scope.cancel()
            E2eContentHub.reset()
            ContentCodec.unseal = previousResolver
            E2eContentHub.onDirectoryUsable = previousDirectoryCallback
        }
    }
}
