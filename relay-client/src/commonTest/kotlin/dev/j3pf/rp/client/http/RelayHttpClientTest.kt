package dev.j3pf.rp.client.http

import dev.j3pf.rp.data.net.AnswerOutcome
import dev.j3pf.rp.data.net.ApiResult
import dev.j3pf.rp.protocol.Answer
import dev.j3pf.rp.protocol.ContentCodec
import dev.j3pf.rp.protocol.DeviceInfo
import dev.j3pf.rp.protocol.HealthResponse
import dev.j3pf.rp.protocol.MachinePatch
import dev.j3pf.rp.protocol.MachineSummary
import dev.j3pf.rp.protocol.MeshConversationResponse
import dev.j3pf.rp.protocol.MeshSnapshot
import dev.j3pf.rp.protocol.MsgType
import dev.j3pf.rp.protocol.NotifyPrefs
import dev.j3pf.rp.protocol.PairDeviceResponse
import dev.j3pf.rp.protocol.Prompt
import dev.j3pf.rp.protocol.TextOrSealed
import dev.j3pf.rp.protocol.UserMessage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject

class RelayHttpClientTest {
    private var session: RelayCredentials? = RelayCredentials("https://first/", "first-token")
    private val requests = mutableListOf<RelayHttpRequest>()
    private var reply = RelayHttpResponse(200, "{}")
    private var credentialReads = 0
    private val client =
        RelayHttpClient(
            transport = { request ->
                requests += request
                ApiResult.Ok(reply)
            },
            credentials = {
                credentialReads++
                session
            },
            encodeQueryComponent = { it.replace(" ", "+").replace("/", "%2F") },
            invalidResponse = { IllegalStateException(it) },
        )

    @Test
    fun credentialsAreReadForEachRequestAndMissingSessionDoesNotSend() =
        runTest {
            client.pushTest()
            session = RelayCredentials("https://second///", "second-token")
            client.pushTest()
            session = null
            assertEquals(ApiResult.Http(401, "sin sesión"), client.pushTest())
            assertEquals(3, credentialReads)
            assertEquals(listOf("https://first/v1/devices/me/push-test", "https://second/v1/devices/me/push-test"), requests.map { it.url })
            assertEquals(listOf("Bearer first-token", "Bearer second-token"), requests.map { it.authorization })
            assertFalse(requests.first().toString().contains("first-token"))
            assertFalse(RelayCredentials("url", "secret-token").toString().contains("secret-token"))
        }

    @Test
    fun allAuthenticatedMethodsRefuseToSendWithoutSession() =
        runTest {
            session = null
            val results =
                listOf(
                    client.putPush(null, true),
                    client.pushTest(),
                    client.putPrefs(NotifyPrefs()),
                    client.devices(),
                    client.revokeDevice("d"),
                    client.machines(),
                    client.patchMachine("m", MachinePatch()),
                    client.revokeMachine("m"),
                    client.createMachineCode(),
                    client.getMesh(),
                    client.getMeshConversation("a", "b"),
                    client.getMeshAgentComms("a"),
                    client.openPrompts(),
                    client.sendMessage(UserMessage(agentId = "a", clientMsgId = "c", text = TextOrSealed.Clear("hi"))),
                )
            results.forEach { assertEquals(ApiResult.Http(401, "sin sesión"), it) }
            assertEquals(AnswerOutcome.Failed("HTTP 401"), client.answerPrompt("p", Answer.confirm(true)))
            assertTrue(requests.isEmpty())
        }

    @Test
    fun publicPairingRequestsNeverReadOrSendOldCredentials() =
        runTest {
            reply = RelayHttpResponse(200, """{"ok":true,"version":"v","uptime":1.5}""")
            assertEquals("v", assertIs<ApiResult.Ok<HealthResponse>>(client.healthz("https://new///")).value.version)
            reply = RelayHttpResponse(200, """{"deviceId":"D","deviceToken":"T","pushKey":"K"}""")
            assertEquals(
                "T",
                assertIs<ApiResult.Ok<PairDeviceResponse>>(
                    client.pairDevice("https://new", "CODE", "Phone", null),
                ).value.deviceToken,
            )
            assertEquals(0, credentialReads)
            assertEquals(listOf("https://new/healthz", "https://new/v1/pair/device"), requests.map { it.url })
            assertTrue(requests.all { it.authorization == null && it.timeout == RelayHttpTimeout.DEFAULT })
            assertEquals("GET", requests[0].method)
            assertEquals(null, requests[0].body)
            assertEquals("POST", requests[1].method)
            assertEquals("""{"code":"CODE","name":"Phone"}""", requests[1].body)
        }

    @Test
    fun pairDeviceIncludesPubkeyInJsonBodyWhenProvided() =
        runTest {
            reply = RelayHttpResponse(200, """{"deviceId":"D","deviceToken":"T","pushKey":"K"}""")
            val pubkey = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEdSiuop9zlQ75KkgLJGa9BxJg-1cQZNWzDgGBS-cgW5qOkAXT6SYq0aQliM9YN-NobvqUEkzQE_Kfj0fKWxRMxw"
            assertIs<ApiResult.Ok<PairDeviceResponse>>(
                client.pairDevice("https://new", "CODE", "Phone", "fcm-1", pubkey),
            )
            val request = requests.single()
            assertEquals("POST", request.method)
            assertEquals("https://new/v1/pair/device", request.url)
            assertEquals(
                """{"code":"CODE","name":"Phone","fcmToken":"fcm-1","pubkey":"$pubkey"}""",
                request.body,
            )
        }

    @Test
    fun endpointMethodsBodiesAndTimeoutsRemainUnchanged() =
        runTest {
            client.putPush("fcm", false)
            client.pushTest()
            client.putPrefs(NotifyPrefs(categories = mapOf("ask" to false)))
            client.revokeDevice("d:1")
            client.patchMachine("m:1", MachinePatch(name = "Desk"))
            client.revokeMachine("m:1")
            reply = RelayHttpResponse(200, """{"code":"CODE"}""")
            client.createMachineCode()
            reply = RelayHttpResponse(200, "{}")
            client.answerPrompt("p:1", Answer.option("yes"))
            client.sendMessage(UserMessage(agentId = "m:s", clientMsgId = "stable", text = TextOrSealed.Clear("hola")))
            assertEquals(
                listOf(
                    "PUT /v1/devices/me/push",
                    "POST /v1/devices/me/push-test",
                    "PUT /v1/devices/me/prefs",
                    "DELETE /v1/devices/d:1",
                    "PATCH /v1/machines/m:1",
                    "DELETE /v1/machines/m:1",
                    "POST /v1/pair/codes",
                    "POST /v1/prompts/p:1/answer",
                    "POST /v1/agents/m:s/messages",
                ),
                requests.map { "${it.method} ${it.url.removePrefix("https://first")}" },
            )
            assertEquals(
                listOf(
                    """{"fcmToken":"fcm","direct":false}""",
                    "{}",
                    """{"categories":{"ask":false},"machines":{}}""",
                    null,
                    """{"name":"Desk"}""",
                    null,
                    "{}",
                    """{"answer":{"optionIds":["yes"]}}""",
                    """{"agentId":"m:s","clientMsgId":"stable","text":"hola","attachments":[],"delivery":"auto","method":"auto","asCommand":false}""",
                ),
                requests.map { it.body },
            )
            assertEquals(
                listOf(
                    RelayHttpTimeout.DEFAULT,
                    RelayHttpTimeout.DEFAULT,
                    RelayHttpTimeout.DEFAULT,
                    RelayHttpTimeout.QUICK,
                    RelayHttpTimeout.DEFAULT,
                    RelayHttpTimeout.DEFAULT,
                    RelayHttpTimeout.DEFAULT,
                    RelayHttpTimeout.QUICK,
                    RelayHttpTimeout.QUICK,
                ),
                requests.map { it.timeout },
            )
        }

    @Test
    fun iosPushRegistrationCarriesPlatformTokenAndEnvironment() =
        runTest {
            client.putPush(
                fcmToken = null,
                direct = true,
                platform = "ios",
                apnsToken = "apns-token",
                apnsEnvironment = "production",
            )

            assertEquals(
                """{"direct":true,"platform":"ios","apnsToken":"apns-token","apnsEnvironment":"production"}""",
                requests.single().body,
            )
        }

    @Test
    fun iosPushRegistrationCanKeepOrClearApnsFields() =
        runTest {
            client.putPush(null, true, platform = "ios")
            assertEquals("""{"direct":true,"platform":"ios"}""", requests.single().body)

            requests.clear()
            // Empty apnsToken is the clear sentinel (the relay maps "" to null and drops both APNs fields);
            // apnsEnvironment:"" would be rejected (schema only allows sandbox|production), so it is never sent.
            client.putPush(null, true, platform = "ios", apnsToken = "")
            assertEquals(
                """{"direct":true,"platform":"ios","apnsToken":""}""",
                requests.single().body,
            )

            // Token without environment: the relay keeps/propagates the per-device env column on its own.
            requests.clear()
            client.putPush(null, true, platform = "ios", apnsToken = "t2")
            assertEquals(
                """{"direct":true,"platform":"ios","apnsToken":"t2"}""",
                requests.single().body,
            )
        }

    @Test
    fun wrappersFiltersAndMeshQueriesUseProtocolDecoding() =
        runTest {
            reply = RelayHttpResponse(200, """{"devices":[{"deviceId":"live","unknown":1},{"deviceId":"old","revoked":true}]}""")
            assertEquals(
                listOf("live"),
                assertIs<ApiResult.Ok<List<DeviceInfo>>>(client.devices()).value.map { it.deviceId },
            )
            reply = RelayHttpResponse(200, """{"machines":[{"machineId":"m","name":"Desk"}]}""")
            assertEquals("m", assertIs<ApiResult.Ok<List<MachineSummary>>>(client.machines()).value.single().machineId)
            reply = RelayHttpResponse(200, """{"prompts":[{"promptId":"p","agentId":"a","title":"Ask"}]}""")
            assertEquals("p", assertIs<ApiResult.Ok<List<Prompt>>>(client.openPrompts()).value.single().promptId)
            reply = RelayHttpResponse(200, """{"generatedAt":123,"unknown":true}""")
            assertEquals(123L, assertIs<ApiResult.Ok<MeshSnapshot>>(client.getMesh("one two")).value.generatedAt)
            client.getMesh()
            reply = RelayHttpResponse(200, """{"items":[],"nextBefore":88}""")
            assertEquals(
                88L,
                assertIs<ApiResult.Ok<MeshConversationResponse>>(
                    client.getMeshConversation("agent a", "agent/b", 100, 12),
                ).value.nextBefore,
            )
            client.getMeshConversation("a", "b")
            client.getMeshConversation("a", "b", before = 55L, limit = 25, beforeCommId = "comm 1/2")
            client.getMeshConversation("a", "b", before = 55L, limit = 25, beforeCommId = "   ")
            client.getMeshAgentComms("agent a/b", 7)
            assertEquals(
                listOf(
                    "/v1/devices",
                    "/v1/machines",
                    "/v1/prompts?state=open",
                    "/v1/mesh?machineId=one+two",
                    "/v1/mesh",
                    "/v1/mesh/conversation?a=agent+a&b=agent%2Fb&before=100&limit=12",
                    "/v1/mesh/conversation?a=a&b=b&limit=50",
                    "/v1/mesh/conversation?a=a&b=b&before=55&limit=25&beforeCommId=comm+1%2F2",
                    "/v1/mesh/conversation?a=a&b=b&before=55&limit=25",
                    "/v1/mesh/agents/agent%20a%2Fb/comms?limit=7",
                ),
                requests.map { it.url.removePrefix("https://first") },
            )
        }

    @Test
    fun unsuccessfulBodiesBlankSuccessMalformedJsonAndAnswerPolicy() =
        runTest {
            reply = RelayHttpResponse(503, "  not json\n")
            assertEquals(ApiResult.Http(503, "  not json\n"), client.devices())
            reply = RelayHttpResponse(204, " \n")
            assertIs<ApiResult.Ok<*>>(client.pushTest())
            reply = RelayHttpResponse(200, "{invalid")
            val error = assertIs<ApiResult.Network>(client.pushTest()).error
            assertIs<IllegalStateException>(error)
            assertTrue(error.message!!.startsWith("Respuesta inválida: "))
            for ((code, expected) in listOf(
                200 to AnswerOutcome.Sent,
                404 to AnswerOutcome.AlreadyResolved,
                408 to AnswerOutcome.Queued,
                409 to AnswerOutcome.AlreadyResolved,
                429 to AnswerOutcome.Queued,
                500 to AnswerOutcome.Queued,
                403 to AnswerOutcome.Failed("HTTP 403"),
            )) {
                reply = RelayHttpResponse(code, "{}")
                assertEquals(expected, client.answerPrompt("p", Answer.confirm(true)))
            }
        }

    @Test
    fun networkFailuresAreReturnedAndCancellationEscapes() =
        runTest {
            val failure = ApiResult.Network(IllegalStateException("offline"))
            val offline = RelayHttpClient({ failure }, { session }, { it }, { IllegalStateException(it) })
            assertEquals(failure, offline.machines())
            assertEquals(AnswerOutcome.Queued, offline.answerPrompt("p", Answer.confirm(true)))
            val cancelled =
                RelayHttpClient({ throw CancellationException("cancelled") }, { session }, { it }, { IllegalStateException(it) })
            assertFailsWith<CancellationException> { cancelled.machines() }
        }

    @Test
    fun pathSegmentsEncodeSlashesSpacesAndDotSegmentsWhilePreservingColons() =
        runTest {
            client.revokeDevice("dev 1/2")
            client.patchMachine("..", MachinePatch(name = "Desk"))
            client.revokeMachine("m:1/sub")
            client.answerPrompt("p 1/2", Answer.confirm(true))
            client.sendMessage(UserMessage(agentId = "m:s/extra", clientMsgId = "c1", text = TextOrSealed.Clear("hi")))
            assertEquals(
                listOf(
                    "DELETE /v1/devices/dev%201%2F2",
                    "PATCH /v1/machines/%2E%2E",
                    "DELETE /v1/machines/m:1%2Fsub",
                    "POST /v1/prompts/p%201%2F2/answer",
                    "POST /v1/agents/m:s%2Fextra/messages",
                ),
                requests.map { "${it.method} ${it.url.removePrefix("https://first")}" },
            )
        }

    @Test
    fun downloadBlobValidatesIdAttachesBearerAndEnforcesMaxBytes() =
        runTest {
            // Traversal / malformed blobId rejected with zero network calls
            val bad = client.downloadBlob("../secret")
            assertEquals(ApiResult.Http(400, "blobId inválido"), bad)
            assertTrue(requests.isEmpty())

            // Missing credentials returns 401
            session = null
            assertEquals(ApiResult.Http(401, "sin sesión"), client.downloadBlob("01JBLOBVALID1234"))
            assertTrue(requests.isEmpty())

            // Binary download attaches Bearer token and returns exact bytes
            session = RelayCredentials("https://first", "dev-tok-1")
            val binaryRequests = mutableListOf<RelayHttpRequest>()
            val payload = byteArrayOf(0x25, 0x50, 0x44, 0x46, 0x00, 0x7F)
            val binaryTransport =
                object : RelayHttpTransport {
                    override suspend fun execute(request: RelayHttpRequest): ApiResult<RelayHttpResponse> =
                        ApiResult.Ok(RelayHttpResponse(200, "{}"))

                    override suspend fun executeBinary(
                        request: RelayHttpRequest,
                        maxBytes: Long,
                    ): ApiResult<RelayHttpBinaryResponse> {
                        binaryRequests += request
                        return if (payload.size.toLong() > maxBytes) {
                            ApiResult.Http(413, "Archivo demasiado grande")
                        } else {
                            ApiResult.Ok(RelayHttpBinaryResponse(200, payload, "application/pdf"))
                        }
                    }
                }
            val binaryClient = RelayHttpClient(binaryTransport, { session }, { it }, { IllegalStateException(it) })

            val ok = assertIs<ApiResult.Ok<ByteArray>>(binaryClient.downloadBlob("01JBLOBVALID1234", maxBytes = 1024L))
            assertTrue(ok.value.contentEquals(payload))
            assertEquals("GET", binaryRequests.single().method)
            assertEquals("https://first/v1/blobs/01JBLOBVALID1234", binaryRequests.single().url)
            assertEquals("Bearer dev-tok-1", binaryRequests.single().authorization)

            // Oversized download returns 413
            val tooBig = binaryClient.downloadBlob("01JBLOBVALID1234", maxBytes = 2L)
            assertEquals(ApiResult.Http(413, "Archivo demasiado grande"), tooBig)
        }

    @Test
    fun openPromptsResolvesEachPromptThroughContentCodecBeforeDecoding() =
        runTest {
            val previousUnseal = ContentCodec.unseal
            val observedTypes = mutableListOf<String>()
            try {
                ContentCodec.unseal = { type, body, _ ->
                    observedTypes += type
                    val title = body["title"]
                    if (title is JsonObject && title["s"] == JsonPrimitive(1)) {
                        buildJsonObject {
                            body.forEach { (k, v) -> if (k != "title" && k != "message" && k != "options") put(k, v) }
                            put("title", JsonPrimitive("Unsealed HTTP title"))
                            put("message", JsonPrimitive("Unsealed HTTP message"))
                            put(
                                "options",
                                buildJsonArray {
                                    add(
                                        buildJsonObject {
                                            put("id", JsonPrimitive("yes"))
                                            put("label", JsonPrimitive("Allow"))
                                        },
                                    )
                                },
                            )
                        }
                    } else {
                        // Simulate inbound E2E downgrade guard redacting unsealed prompt
                        buildJsonObject {
                            body.forEach { (k, v) -> if (k != "title" && k != "message" && k != "options") put(k, v) }
                            put("title", JsonPrimitive("Contenido protegido (sin cifrar)"))
                            put("options", JsonArray(emptyList()))
                            put("allowFreeText", JsonPrimitive(false))
                            put("redacted", JsonPrimitive(true))
                        }
                    }
                }

                reply =
                    RelayHttpResponse(
                        200,
                        """
                        {
                          "prompts": [
                            {
                              "promptId": "p-sealed",
                              "agentId": "m:s",
                              "title": {"s":1,"k":"key1","n":"nonce1","c":"cipher1"},
                              "message": {"s":1,"k":"key1","n":"nonce2","c":"cipher2"},
                              "options": [{"id":"yes","label":{"s":1,"k":"key1","n":"nonce3","c":"cipher3"}}]
                            },
                            {
                              "promptId": "p-downgraded",
                              "agentId": "m:s",
                              "title": "Spoofed plaintext",
                              "message": "Click allow"
                            }
                          ]
                        }
                        """.trimIndent(),
                    )

                val prompts = assertIs<ApiResult.Ok<List<Prompt>>>(client.openPrompts()).value
                assertEquals(listOf(MsgType.PROMPT_OPENED, MsgType.PROMPT_OPENED), observedTypes)
                assertEquals(2, prompts.size)

                val sealed = prompts[0]
                assertEquals("p-sealed", sealed.promptId)
                assertEquals("Unsealed HTTP title", sealed.title)
                assertEquals("Unsealed HTTP message", sealed.message)
                assertEquals(listOf("Allow"), sealed.options.map { it.label })
                assertFalse(sealed.redacted)

                val downgraded = prompts[1]
                assertEquals("p-downgraded", downgraded.promptId)
                assertEquals("Contenido protegido (sin cifrar)", downgraded.title)
                assertEquals(null, downgraded.message)
                assertTrue(downgraded.options.isEmpty())
                assertTrue(downgraded.redacted)
            } finally {
                ContentCodec.unseal = previousUnseal
            }
        }

    @Test
    fun defaultRelayHttpTransportExecuteBinaryFailsClosedInsteadOfLossyUtf8() =
        runTest {
            val textOnlyTransport =
                RelayHttpTransport {
                    ApiResult.Ok(RelayHttpResponse(200, "binary-corrupted"))
                }
            assertFailsWith<UnsupportedOperationException> {
                textOnlyTransport.executeBinary(RelayHttpRequest("https://first/v1/blobs/x", "GET"), 1024L)
            }
        }
}
