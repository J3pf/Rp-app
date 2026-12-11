package dev.j3pf.rp.ui.shared

import dev.j3pf.rp.client.http.RelayHttpRequest
import dev.j3pf.rp.client.http.RelayHttpResponse
import dev.j3pf.rp.client.http.RelayHttpTransport
import dev.j3pf.rp.data.crypto.E2eContentHub
import dev.j3pf.rp.data.crypto.EndpointIdentity
import dev.j3pf.rp.data.crypto.P256
import dev.j3pf.rp.data.crypto.PlatformEcdh
import dev.j3pf.rp.data.crypto.SealedContent
import dev.j3pf.rp.data.crypto.loadOrCreateDeviceIdentity
import dev.j3pf.rp.data.net.ApiResult
import dev.j3pf.rp.data.net.ConnState
import dev.j3pf.rp.data.repo.PairResult
import dev.j3pf.rp.data.repo.SendResult
import dev.j3pf.rp.data.secure.EncryptedKeyValueSecretStore
import dev.j3pf.rp.data.secure.InMemorySecretKeyValueBacking
import dev.j3pf.rp.data.secure.Session
import dev.j3pf.rp.protocol.Answer
import dev.j3pf.rp.protocol.AnswerPromptRequest
import dev.j3pf.rp.protocol.ContentCodec
import dev.j3pf.rp.protocol.Envelope
import dev.j3pf.rp.protocol.MsgType
import dev.j3pf.rp.protocol.Prompt
import dev.j3pf.rp.protocol.PromptKind
import dev.j3pf.rp.protocol.RpJson
import dev.j3pf.rp.protocol.TextOrSealed
import dev.j3pf.rp.ui.nav.ScanRoute
import dev.j3pf.rp.ui.nav.SettingsRoute
import dev.j3pf.rp.ui.settings.SettingsUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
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

    @Test
    fun `shared controller surfaces direct mode expired tunnel state and navigates to scanner on repair without logout`() {
        val previousResolver = ContentCodec.unseal
        val previousDirectoryCallback = E2eContentHub.onDirectoryUsable
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val secrets = EncryptedKeyValueSecretStore(InMemorySecretKeyValueBacking())
        val connState = MutableStateFlow<ConnState>(ConnState.Disconnected)
        val failures = MutableStateFlow(0)
        var controller: SharedAppController? = null

        try {
            val directSession =
                Session(
                    relayId = "r-direct",
                    relayUrl = "https://amber-tiger-42.trycloudflare.com",
                    relayName = "Direct PC",
                    deviceId = "dev-1",
                    deviceToken = "tok-1",
                    pushKey = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=",
                    endpointKind = Session.ENDPOINT_DIRECT,
                    fingerprint = "qLNV4haRjb3tLsm-JOmlOP",
                )
            secrets.save(directSession)

            val active =
                SharedAppController(
                    scope = scope,
                    secrets = secrets,
                    connState = connState,
                    consecutiveFailures = failures,
                )
            controller = active

            var latestSettings: SettingsUiState? = null
            val collector =
                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    active.settingsUiState.collect { latestSettings = it }
                }

            assertEquals(false, assertNotNull(latestSettings).isLikelyExpiredQuickTunnel)

            failures.value = 3
            val expiredState = assertNotNull(latestSettings)
            assertEquals(3, expiredState.consecutiveFailures)
            assertEquals(true, expiredState.isLikelyExpiredQuickTunnel)
            assertEquals(directSession.fingerprint, expiredState.session?.fingerprint)

            // Trigger an E2E unseal failure and verify SettingsUiState updates reactively.
            E2eContentHub.resolve(
                MsgType.PROMPT_OPENED,
                buildJsonObject {
                    put("promptId", JsonPrimitive("p1"))
                    put(
                        "title",
                        buildJsonObject {
                            put("s", JsonPrimitive("1"))
                            put("k", JsonPrimitive("unknown-key"))
                            put("n", JsonPrimitive("AAAAAAAAAAAAAAAA"))
                            put("c", JsonPrimitive("AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"))
                        },
                    )
                },
                "p1",
            )
            assertEquals(1, assertNotNull(latestSettings).unsealFailures)

            // openRepairScanner opens ScanRoute directly while keeping the active session intact.
            active.navigateTo(SettingsRoute)
            active.openRepairScanner()
            assertEquals(ScanRoute, active.currentRoute.value)
            assertEquals(directSession, secrets.current())
            assertTrue(active.navigateBack())
            assertEquals(SettingsRoute, active.currentRoute.value)

            collector.cancel()
        } finally {
            controller?.dispose()
            scope.cancel()
            E2eContentHub.reset()
            ContentCodec.unseal = previousResolver
            E2eContentHub.onDirectoryUsable = previousDirectoryCallback
        }
    }

    @Test
    fun `shared controller answerPrompt seals free text with prompt answer AAD and refuses when key missing`() {
        val previousResolver = ContentCodec.unseal
        val previousDirectoryCallback = E2eContentHub.onDirectoryUsable
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val capturedRequests = mutableListOf<RelayHttpRequest>()
        val transport =
            RelayHttpTransport { req ->
                capturedRequests += req
                ApiResult.Ok(RelayHttpResponse(200, """{"ok":true}"""))
            }
        val secrets = EncryptedKeyValueSecretStore(InMemorySecretKeyValueBacking())
        var controller: SharedAppController? = null

        try {
            val machinePair = assertNotNull(PlatformEcdh.generate())
            val machinePubkey = assertNotNull(P256.publicPointToSpkiBase64Url(machinePair.publicPoint))
            val machineKeyId = assertNotNull(EndpointIdentity.keyIdOfPubkey(machinePubkey))

            secrets.save(
                Session(
                    relayId = "r-direct",
                    relayUrl = "https://direct.example",
                    relayName = "Direct PC",
                    deviceId = "dev-1",
                    deviceToken = "tok-1",
                    pushKey = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=",
                    endpointKind = Session.ENDPOINT_DIRECT,
                    fingerprint = machineKeyId,
                ),
            )
            val active = createInMemorySocketController(scope, secrets = secrets, httpTransport = transport)
            controller = active

            // Publish an open prompt so controller resolves agentId="m:s"
            active.bus.publish(
                Envelope.of(
                    MsgType.PROMPT_OPENED,
                    Prompt(promptId = "P-IOS", agentId = "m:s", kind = PromptKind.INPUT, title = "Input"),
                ),
            )

            // 1. Missing key under pinned Direct Mode -> refuses without sending HTTP request.
            val reqCountBefore = capturedRequests.size
            active.answerPrompt("P-IOS", Answer.text("do not leak"))
            assertEquals(reqCountBefore, capturedRequests.size)
            assertTrue(capturedRequests.none { it.url.endsWith("/answer") })
            assertNotNull(active.actionMessage.value)

            // 2. Observe machine pubkey -> seals Answer.text with AAD ("prompt.answer", "P-IOS").
            E2eContentHub.observe(
                MsgType.AGENTS_UPDATE,
                buildJsonObject {
                    put(
                        "upsert",
                        buildJsonArray {
                            add(
                                buildJsonObject {
                                    put("agentId", JsonPrimitive("m:s"))
                                    put("machineId", JsonPrimitive("M1"))
                                    put("pubkey", JsonPrimitive(machinePubkey))
                                },
                            )
                        },
                    )
                },
            )
            active.answerPrompt("P-IOS", Answer.text("confirmado desde iOS"))
            val answerReq = capturedRequests.single { it.url.endsWith("/v1/prompts/P-IOS/answer") }
            val decoded = RpJson.decodeFromString(AnswerPromptRequest.serializer(), assertNotNull(answerReq.body))
            val sealed = assertIs<TextOrSealed.Sealed>(decoded.answer.text)

            val deviceIdentity = assertNotNull(loadOrCreateDeviceIdentity(secrets))
            val shared = assertNotNull(PlatformEcdh.sharedSecret(machinePair.privateBlob, deviceIdentity.publicPoint))
            val machineKey = SealedContent.deriveContentKey(machineKeyId, deviceIdentity.keyId, shared)
            assertEquals(
                "confirmado desde iOS",
                SealedContent.open(
                    machineKey,
                    SealedContent.Field.Sealed(sealed.keyId, sealed.nonce, sealed.ciphertext),
                    MsgType.PROMPT_ANSWER,
                    "P-IOS",
                ),
            )
        } finally {
            controller?.dispose()
            scope.cancel()
            E2eContentHub.reset()
            ContentCodec.unseal = previousResolver
            E2eContentHub.onDirectoryUsable = previousDirectoryCallback
        }
    }
}
