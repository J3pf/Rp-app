package dev.j3pf.rp.protocol

import dev.j3pf.rp.chat.AssistantMsg
import dev.j3pf.rp.chat.Block
import dev.j3pf.rp.chat.ChatReducer
import dev.j3pf.rp.chat.ChatState
import dev.j3pf.rp.chat.ChecklistItem
import dev.j3pf.rp.chat.FormField
import dev.j3pf.rp.chat.GentleUiSpec
import dev.j3pf.rp.chat.GentleUiSurface
import dev.j3pf.rp.chat.SubagentCardItem
import dev.j3pf.rp.chat.TerminalWaitInfo
import dev.j3pf.rp.chat.ToolRun
import dev.j3pf.rp.chat.ToolStatus
import dev.j3pf.rp.chat.buildChecklistToggleEvent
import dev.j3pf.rp.chat.buildFormSubmitEvent
import dev.j3pf.rp.chat.buildReviewDecisionsEvent
import dev.j3pf.rp.chat.parseGentleUiSurface
import dev.j3pf.rp.chat.summary
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.util.Base64
import java.util.logging.Handler
import java.util.logging.LogRecord
import java.util.logging.Logger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ForjaT41ProtocolFoundationTest {
    private val validKeyId = "qLNV4haRjb3tLsm-JOmlOP"
    private val validNonce = "c69doD8UT9YLwPid"
    private val validCipher = "TXbsXcn2ZbJ_g03e_pjYxrShu_52QJts2a1cFi-qP13USGGIOCw"

    @Test
    fun `TextOrSealedSerializer fails closed on invalid version, non-string fields, bad lengths, and non-strings`() {
        val badInputs =
            listOf(
                """123""",
                """true""",
                """[]""",
                """{"s":2,"k":"$validKeyId","n":"$validNonce","c":"$validCipher"}""",
                """{"s":"1","k":"$validKeyId","n":"$validNonce","c":"$validCipher"}""",
                """{"k":"$validKeyId","n":"$validNonce","c":"$validCipher"}""",
                """{"s":1,"k":1234567890123456789012,"n":"$validNonce","c":"$validCipher"}""",
                """{"s":1,"k":"short","n":"$validNonce","c":"$validCipher"}""",
                """{"s":1,"k":"$validKeyId","n":"short","c":"$validCipher"}""",
                """{"s":1,"k":"$validKeyId","n":"$validNonce","c":"short"}""",
                """{"s":1,"k":"$validKeyId","n":"$validNonce","c":"bad+slash/padded=="}""",
            )
        for (raw in badInputs) {
            assertFailsWith<SerializationException>("Expected failure for $raw") {
                RpJson.decodeFromString(TextOrSealed.serializer(), raw)
            }
        }

        val ok = RpJson.decodeFromString(TextOrSealed.serializer(), """{"s":1,"k":"$validKeyId","n":"$validNonce","c":"$validCipher"}""")
        assertEquals(TextOrSealed.Sealed(validKeyId, validNonce, validCipher), ok)
    }

    @Test
    fun `DecodeLogging logs only structural metadata and never leaks secret values`() {
        val secret = "SUPER_SECRET_E2E_PLAINTEXT_TOKEN_98765"
        val logger = Logger.getLogger("RpProtocol")
        val records = mutableListOf<String>()
        val handler =
            object : Handler() {
                override fun publish(record: LogRecord) {
                    records += record.message.orEmpty()
                }

                override fun flush() = Unit

                override fun close() = Unit
            }
        logger.addHandler(handler)
        try {
            val badWelcome =
                """{"openPrompts":[{"missingId":true,"title":"$secret","message":"$secret"}],"agents":"not-an-array"}"""
            val decoded = RpJson.decodeFromString(AppWelcome.serializer(), badWelcome)
            assertTrue(decoded.openPrompts.isEmpty())
            assertTrue(decoded.agents.isEmpty())
            assertTrue(records.size >= 2, "Expected failure logs for bad item and non-array")
            for (msg in records) {
                assertFalse(secret in msg, "Log leaked raw payload: $msg")
            }
        } finally {
            logger.removeHandler(handler)
        }
    }

    @Test
    fun `isManagedWorktreePath rejects relative paths, traversal, drive roots, and control chars`() {
        assertTrue(isManagedWorktreePath("/home/user/repo/.rp-worktrees/feat-1"))
        assertTrue(isManagedWorktreePath("""C:\dev\repo\.rp-worktrees\feat-1"""))

        assertFalse(isManagedWorktreePath("foo/.rp-worktrees/bar"))
        assertFalse(isManagedWorktreePath("../.rp-worktrees/bar"))
        assertFalse(isManagedWorktreePath("/home/user/../.rp-worktrees/bar"))
        assertFalse(isManagedWorktreePath("/home/user/./.rp-worktrees/bar"))
        assertFalse(isManagedWorktreePath("""C:\.rp-worktrees\feat-1"""))
        assertFalse(isManagedWorktreePath("é:/dev/repo/.rp-worktrees/feat-1"))
        assertFalse(isManagedWorktreePath("/home/user/repo/.rp-worktrees/feat\u0000x"))
        assertFalse(isManagedWorktreePath("/home/user/repo/.rp-worktrees/feat\nx"))
    }

    @Test
    fun `PushCrypto encrypt requires 12-byte nonce`() {
        val keyB64 = Base64.getEncoder().encodeToString(ByteArray(32) { it.toByte() })
        assertFailsWith<IllegalArgumentException> {
            PushCrypto.encrypt(keyB64, ByteArray(16), "hello")
        }
        assertFailsWith<IllegalArgumentException> {
            PushCrypto.encrypt(keyB64, ByteArray(8), "hello")
        }
        val cipher = PushCrypto.encrypt(keyB64, ByteArray(12) { 1 }, "hello")
        assertEquals("hello", PushCrypto.decrypt(keyB64, Base64.getEncoder().encodeToString(ByteArray(12) { 1 }), cipher))
    }

    @Test
    fun `Envelope parse enforces frame size and header bounds and decodes ErrorBody reason`() {
        val huge = """{"v":1,"t":"ack","d":{"pad":"${"a".repeat(MAX_FRAME_BYTES)}"}}"""
        assertFailsWith<SerializationException> { Envelope.parse(huge) }
        assertFailsWith<SerializationException> { Envelope.parse("""{"v":0,"t":"ack"}""") }
        assertFailsWith<SerializationException> { Envelope.parse("""{"v":1,"t":""}""") }
        assertFailsWith<SerializationException> { Envelope.parse("""{"v":1,"t":"${"x".repeat(65)}"}""") }
        assertFailsWith<SerializationException> { Envelope.parse("""{"v":1,"t":"ack","id":"${"x".repeat(129)}"}""") }
        assertFailsWith<SerializationException> { Envelope.parse("""{"v":1,"t":"ack","re":""}""") }

        val errEnv = Envelope.parse("""{"v":1,"t":"error","d":{"code":"conflict","message":"already resolved","reason":"already_resolved"}}""")
        val err = errEnv.body<ErrorBody>()
        assertEquals("conflict", err.code)
        assertEquals("already_resolved", err.reason)
    }

    @Test
    fun `resolvePreviewUrl handles uppercase schemes, unsafe loopback url paths, and IPv6 default ports`() {
        val upperLoopback =
            HostPreviewOpened(
                url = "HTTP://127.0.0.1:8787/preview/abc/",
                path = "/preview/abc/",
                port = 5173,
            )
        assertEquals("https://relay.example.com/preview/abc/", resolvePreviewUrl(upperLoopback, "https://relay.example.com"))

        val unsafeLoopback =
            HostPreviewOpened(
                url = "http://127.0.0.1:8787/v1/admin",
                path = "/preview/abc/",
                port = 5173,
            )
        assertNull(resolvePreviewUrl(unsafeLoopback, "https://relay.example.com"))

        val ipv6DefaultPort =
            HostPreviewOpened(
                url = "http://[::1]:80/preview/abc/",
                path = "/preview/abc/",
                port = 5173,
            )
        assertEquals("http://[::1]:80/preview/abc/", resolvePreviewUrl(ipv6DefaultPort, "http://[::1]"))
    }

    @Test
    fun `fractional JS wire timestamps and sizes decode cleanly via LenientLongSerializer`() {
        val artifact =
            RpJson.decodeFromString(
                HostAgyArtifact.serializer(),
                """{"name":"plan.md","path":"/tmp/plan.md","size":1024.0,"mtimeMs":1712345678901.734,"kind":"markdown"}""",
            )
        assertEquals(1024L, artifact.size)
        assertEquals(1712345678902L, artifact.mtimeMs)

        val session =
            RpJson.decodeFromString(
                HostGentleSessionItem.serializer(),
                """{"id":"s1","since":1712345678901.2}""",
            )
        assertEquals(1712345678901L, session.since)

        val reply =
            RpJson.decodeFromString(
                HostGentleBotReply.serializer(),
                """{"id":"r1","text":"hi","createdAt":1712345678901.6}""",
            )
        assertEquals(1712345678902L, reply.createdAt)

        val job =
            RpJson.decodeFromString(
                GentleJobItem.serializer(),
                """{"id":"j1","startedAt":1000.2,"elapsedMs":50.8,"finishedAt":1051.0}""",
            )
        assertEquals(1000L, job.startedAt)
        assertEquals(51L, job.elapsedMs)
        assertEquals(1051L, job.finishedAt)

        val export =
            RpJson.decodeFromString(
                HostFileExportResult.serializer(),
                """{"blobId":"b1","name":"a.bin","mime":"application/octet-stream","size":4096.0,"sha256":"abc"}""",
            )
        assertEquals(4096L, export.size)
    }

    @Test
    fun `canonical contract bounds reject invalid QuietHours, Answer, HostGentleSessionsRequest, and AgyControlState`() {
        assertFailsWith<IllegalArgumentException> { QuietHours("25:00", "08:00") }
        assertFailsWith<IllegalArgumentException> { QuietHours("22:00", "08:99") }
        assertFailsWith<IllegalArgumentException> { QuietHours("22:00", "08:00", tz = "x".repeat(65)) }
        assertEquals("22:00", QuietHours("22:00", "08:00", "America/Bogota").from)

        assertFailsWith<IllegalArgumentException> { QuestionAnswer(questionIndex = -1, text = "x") }
        assertFailsWith<IllegalArgumentException> { Answer(answers = emptyList()) }
        assertFailsWith<IllegalArgumentException> { Answer(optionIds = List(65) { "o$it" }) }
        assertFailsWith<IllegalArgumentException> { HostGentleSessionsRequest(machineId = "m1", action = "rm_rf") }
        assertFailsWith<IllegalArgumentException> { HostGentleSessionsRequest(machineId = "m1", action = "undo", undoSeconds = 0) }
        assertFailsWith<IllegalArgumentException> { HostGentleSessionsRequest(machineId = "m1", action = "set_close_asleep", seconds = 604_801) }
        assertFailsWith<IllegalArgumentException> { AgyControlState(availableEfforts = listOf("low", "turbo")) }
    }

    @Test
    fun `ChatReducer resets metadata on epoch change, preserves earlier cursor, caps rawArgs, fixes durationMs and working`() {
        // Epoch change resets stale model/context/items
        val seeded =
            ChatState(
                epoch = "ep-1",
                model = "old-model",
                contextTokens = 500,
                contextWindow = 1000,
                contextPercent = 50,
                terminalWait = TerminalWaitInfo("editor", "waiting"),
                items = listOf(AssistantMsg(key = "a1")),
            )
        val afterEpochEvent =
            ChatReducer.reduce(
                seeded,
                AgentEvent(agentId = "m:a", epoch = "ep-2", seq = 1, e = buildJsonObject { put("type", "agent_start") }),
            )
        assertNull(afterEpochEvent.model)
        assertNull(afterEpochEvent.contextTokens)
        assertNull(afterEpochEvent.terminalWait)
        assertEquals(seeded.items, afterEpochEvent.items)

        val afterEpochEntries = ChatReducer.applyEntries(seeded, emptyList(), epoch = "ep-2")
        assertNull(afterEpochEntries.model)
        assertNull(afterEpochEntries.contextTokens)
        assertNull(afterEpochEntries.terminalWait)

        // rawArgs stops growing past MAX_PARTIAL_PARSE_LEN
        var streaming = ChatState(epoch = "ep-1")
        val chunk = "x".repeat(2048)
        repeat(6) {
            streaming =
                ChatReducer.reduce(
                    streaming,
                    AgentEvent(
                        agentId = "m:a",
                        epoch = "ep-1",
                        seq = (it + 1).toLong(),
                        e =
                            buildJsonObject {
                                put("type", "message_delta")
                                put("kind", "toolcall")
                                put("contentIndex", 0)
                                put("toolCallId", "tc-1")
                                put("name", "write")
                                put("delta", chunk)
                            },
                    ),
                )
        }
        val tcBlock = streaming.streaming!!.blocks[0] as Block.ToolCall
        assertTrue(tcBlock.rawArgs.length <= 6144, "rawArgs grew unbounded: ${tcBlock.rawArgs.length}")

        // Subagent running update does not freeze durationMs; terminal update computes endedAt - startedAt
        var subState = ChatState(epoch = "ep-1", hasMoreOlder = true)
        subState =
            ChatReducer.reduce(
                subState,
                AgentEvent(
                    agentId = "m:a",
                    epoch = "ep-1",
                    seq = 1,
                    e =
                        buildJsonObject {
                            put("type", "subagent_update")
                            put("taskId", "t1")
                            put("agent", "explorer")
                            put("status", "running")
                            put("startedAt", 1000L)
                        },
                ),
                now = 1500L,
            )
        assertNull(subState.subagents["t1"]?.durationMs)
        subState =
            ChatReducer.reduce(
                subState,
                AgentEvent(
                    agentId = "m:a",
                    epoch = "ep-1",
                    seq = 2,
                    e =
                        buildJsonObject {
                            put("type", "subagent_update")
                            put("taskId", "t1")
                            put("agent", "explorer")
                            put("status", "done")
                            put("startedAt", 1000L)
                            put("endedAt", 4200L)
                        },
                ),
                now = 0L,
            )
        assertEquals(3200L, subState.subagents["t1"]?.durationMs)

        // Prepending final SQLite page preserves earlier-history cursor and materializes deferred subagent
        val withCursor = subState.copy(hasEarlierHistory = true, historyBefore = "off:1024:e0")
        val finalLocalPage =
            AgentHistoryPage(
                agentId = "m:a",
                epoch = "ep-1",
                entries = emptyList(),
                events = emptyList(),
                hasMoreOlder = false,
            )
        val afterPage = ChatReducer.prependOlderHistory(withCursor, finalLocalPage)
        assertTrue(afterPage.hasEarlierHistory)
        assertEquals("off:1024:e0", afterPage.historyBefore)
        assertTrue(afterPage.items.any { it is SubagentCardItem && it.info.taskId == "t1" })

        // Failed follow-up does not clobber working=true while a tool is RUNNING
        val busy =
            ChatReducer.markLocalSent(
                ChatState(tools = mapOf("tc" to ToolRun("tc", "bash", status = ToolStatus.RUNNING)), working = true),
                text = "follow up",
                clientMsgId = "c-1",
            )
        val afterFail = ChatReducer.markLocalFailed(busy, "c-1")
        assertTrue(afterFail.working)
    }

    @Test
    fun `GentleUiModels, ChatFormat, and Ulid edge cases are handled safely`() {
        // Multi-file review without explicit hunk IDs gets distinct IDs per file
        val details =
            buildJsonObject {
                put("id", "rev-1")
                put("kind", "review")
                put("title", "Review")
                put(
                    "spec",
                    buildJsonObject {
                        put(
                            "files",
                            buildJsonArray {
                                add(
                                    buildJsonObject {
                                        put("path", "a.kt")
                                        put("hunks", buildJsonArray { add(buildJsonObject { put("lines", buildJsonArray { add(JsonPrimitive("+a")) }) }) })
                                    },
                                )
                                add(
                                    buildJsonObject {
                                        put("path", "b.kt")
                                        put("hunks", buildJsonArray { add(buildJsonObject { put("lines", buildJsonArray { add(JsonPrimitive("+b")) }) }) })
                                    },
                                )
                            },
                        )
                    },
                )
            }
        val surface = parseGentleUiSurface(details)!!
        val revSpec = surface.spec as GentleUiSpec.Review
        val idA = revSpec.files[0].hunks[0].id
        val idB = revSpec.files[1].hunks[0].id
        assertNotEquals(idA, idB)
        val ev = buildReviewDecisionsEvent(surface, revSpec, mapOf(idB to "accepted"))
        assertTrue(idB in ev)

        // Multi-file review using before/after fallback also gets distinct per-file hunk IDs
        val beforeAfterDetails =
            buildJsonObject {
                put("id", "rev-2")
                put("kind", "review")
                put("title", "Review 2")
                put(
                    "spec",
                    buildJsonObject {
                        put(
                            "files",
                            buildJsonArray {
                                add(buildJsonObject { put("path", "x.kt"); put("before", "oldX"); put("after", "newX") })
                                add(buildJsonObject { put("path", "y.kt"); put("before", "oldY"); put("after", "newY") })
                            },
                        )
                    },
                )
            }
        val baSpec = parseGentleUiSurface(beforeAfterDetails)!!.spec as GentleUiSpec.Review
        assertNotEquals(baSpec.files[0].hunks[0].id, baSpec.files[1].hunks[0].id)

        // Nested checklist children preserved under "items" when rawSpec == null and round-trip cleanly
        val nestedSurface = GentleUiSurface(id = "cl-1", kind = "checklist", title = "Plan", rawSpec = null)
        val child = ChecklistItem(id = "c1", label = "Substep", status = "pending")
        val parent = ChecklistItem(id = "p1", label = "Step", status = "pending", children = listOf(child))
        val toggleCmd = buildChecklistToggleEvent(nestedSurface, listOf(parent), mapOf("c1" to true))
        val togglePayload = RpJson.parseToJsonElement(toggleCmd.substringAfter("/gentle-ui:event ")).jsonObject
        val reparsedChecklist =
            parseGentleUiSurface(
                buildJsonObject {
                    put("id", "cl-1")
                    put("kind", "checklist")
                    put("title", "Plan")
                    put("spec", togglePayload["spec"]!!)
                },
            )!!.spec as GentleUiSpec.Checklist
        assertEquals(1, reparsedChecklist.items.single().children.size)
        assertEquals("c1", reparsedChecklist.items.single().children.single().id)
        assertEquals("done", reparsedChecklist.items.single().children.single().status)

        // Non-finite numbers in form submit stay JSON strings (valid JSON, no NaN/Infinity literal)
        val formSurface = GentleUiSurface(id = "f-1", kind = "form", title = "Form")
        val formCmd =
            buildFormSubmitEvent(
                formSurface,
                listOf(FormField(id = "n", label = "Num", type = "number")),
                mapOf("n" to "NaN"),
            )
        val payloadJson = formCmd.substringAfter("/gentle-ui:event ")
        val parsedPayload = RpJson.parseToJsonElement(payloadJson).jsonObject
        assertEquals(JsonPrimitive("NaN"), parsedPayload["spec"]!!.jsonObject["values"]!!.jsonObject["n"])

        // ToolRun.summary handles maxLen <= 0 and ignores non-string args
        val tool =
            ToolRun(
                toolCallId = "t1",
                name = "custom_tool",
                args = buildJsonObject { put("timeout", 5000); put("query", "hello") },
            )
        assertEquals("", tool.summary(0))
        assertEquals("", tool.summary(-5))
        assertEquals("h", tool.summary(1))
        assertEquals("hello", tool.summary(120))

        // Ulid clamps negative time and rejects overflow first char (> '7')
        val ulidNeg = Ulid.new(-100L)
        assertTrue(Ulid.isValid(ulidNeg))
        assertTrue(ulidNeg.startsWith("0000000000"))
        assertFalse(Ulid.isValid("8" + "0".repeat(25)))
    }
}
