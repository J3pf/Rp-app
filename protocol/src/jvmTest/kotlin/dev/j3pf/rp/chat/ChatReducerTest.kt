package dev.j3pf.rp.chat

import dev.j3pf.rp.protocol.AgentEvent
import dev.j3pf.rp.protocol.AgentHistory
import dev.j3pf.rp.protocol.AgentHistoryPage
import dev.j3pf.rp.protocol.Answer
import dev.j3pf.rp.protocol.Entry
import dev.j3pf.rp.protocol.EntryKind
import dev.j3pf.rp.protocol.Envelope
import dev.j3pf.rp.protocol.Prompt
import dev.j3pf.rp.protocol.PromptResolved
import dev.j3pf.rp.protocol.RpJson
import dev.j3pf.rp.protocol.UserMessageAck
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChatReducerTest {
    private fun events(): List<AgentEvent> =
        RpJson.decodeFromString(
            ListSerializer(AgentEvent.serializer()),
            checkNotNull(javaClass.getResource("/fixtures/events.stream.json")).readText(),
        )

    private fun ev(
        seq: Long,
        json: String,
        epoch: String = "E1",
    ) = AgentEvent("a", epoch, seq, RpJson.parseToJsonElement(json) as JsonObject)

    @Test
    fun `reproduce un turno completo con streaming y herramienta`() {
        var s = ChatState()
        val all = events()
        s = ChatReducer.reduce(s, all[0], now = 100)
        assertTrue(s.working)
        s = ChatReducer.reduce(s, all[1], now = 100)
        s = ChatReducer.reduce(s, all[2], now = 100)
        s = ChatReducer.reduce(s, all[3], now = 100)
        assertEquals("Hola mundo", (s.streaming!!.blocks[0] as Block.Text).text)
        assertTrue(s.items.isEmpty()) // nada persistido hasta message_end
        s = ChatReducer.reduce(s, all[4], now = 100)
        assertNull(s.streaming)
        val msg = s.items.single() as AssistantMsg
        assertEquals("Hola mundo", msg.plainText)
        assertEquals("t9", s.tools["t9"]?.toolCallId)
        s = ChatReducer.reduce(s, all[5], now = 1000)
        assertEquals(ToolStatus.RUNNING, s.tools["t9"]!!.status)
        s = ChatReducer.reduce(s, all[6], now = 1100)
        assertEquals("h", s.tools["t9"]!!.partial)
        s = ChatReducer.reduce(s, all[7], now = 1500)
        val t = s.tools.getValue("t9")
        assertEquals(ToolStatus.OK, t.status)
        assertEquals("hi", t.result)
        assertEquals(500, t.durationMs)
        assertNull(t.partial)
        s = ChatReducer.reduce(s, all[8])
        assertFalse(s.working)
        assertFalse(s.needsResync)
        assertEquals(9, s.lastSeq)
    }

    @Test
    fun `duplicados y seq antiguos se ignoran`() {
        var s = ChatState()
        val d = ev(1, """{"type":"message_delta","contentIndex":0,"kind":"text","delta":"a"}""")
        s = ChatReducer.reduce(s, d)
        s = ChatReducer.reduce(s, d)
        s = ChatReducer.reduce(s, ev(2, """{"type":"message_delta","contentIndex":0,"kind":"text","delta":"b"}"""))
        s = ChatReducer.reduce(s, ev(1, """{"type":"message_delta","contentIndex":0,"kind":"text","delta":"X"}"""))
        assertEquals("ab", (s.streaming!!.blocks[0] as Block.Text).text)
    }

    @Test
    fun `un hueco de seq pide resync`() {
        var s = ChatReducer.reduce(ChatState(), ev(1, """{"type":"agent_start"}"""))
        s = ChatReducer.reduce(s, ev(5, """{"type":"agent_settled"}"""))
        assertTrue(s.needsResync)
    }

    @Test
    fun `delta sin message_start crea streaming y deltas de varios indices`() {
        var s = ChatReducer.reduce(ChatState(), ev(1, """{"type":"message_delta","contentIndex":1,"kind":"text","delta":"B"}"""))
        s = ChatReducer.reduce(s, ev(2, """{"type":"message_delta","contentIndex":0,"kind":"thinking","delta":"pienso"}"""))
        val b = s.streaming!!.blocks
        assertEquals(Block.Thinking("pienso"), b[0])
        assertEquals(Block.Text("B"), b[1])
    }

    @Test
    fun `contentIndex negativo o excesivo en message_delta se ignora`() {
        var s = ChatReducer.reduce(ChatState(), ev(1, """{"type":"message_delta","contentIndex":-1,"kind":"text","delta":"mal"}"""))
        assertNull(s.streaming)
        s = ChatReducer.reduce(s, ev(2, """{"type":"message_delta","contentIndex":100000,"kind":"text","delta":"mal"}"""))
        assertNull(s.streaming)
        s = ChatReducer.reduce(s, ev(3, """{"type":"message_delta","contentIndex":0,"kind":"text","delta":"ok"}"""))
        assertEquals(1, s.streaming!!.blocks.size)
        assertEquals(Block.Text("ok"), s.streaming.blocks[0])
    }

    @Test
    fun `toolcall parcial se completa`() {
        var s =
            ChatReducer.reduce(
                ChatState(),
                ev(1, """{"type":"message_delta","contentIndex":0,"kind":"toolcall","delta":"{\"command\":\"ls -"}"""),
            )
        val c1 = s.streaming!!.blocks[0] as Block.ToolCall
        assertNotNull(c1.args)
        s = ChatReducer.reduce(s, ev(2, """{"type":"message_delta","contentIndex":0,"kind":"toolcall","delta":"la\"}"}"""))
        val c2 = s.streaming!!.blocks[0] as Block.ToolCall
        assertEquals("{\"command\":\"ls -la\"}", c2.rawArgs)
    }

    @Test
    fun `aborto cierra streaming y marca herramientas`() {
        var s = ChatReducer.reduce(ChatState(), ev(1, """{"type":"message_delta","contentIndex":0,"kind":"text","delta":"par"}"""))
        s =
            ChatReducer.reduce(
                s,
                ev(2, """{"type":"tool_execution_start","toolCallId":"x","toolName":"bash","args":{"command":"sleep 9"}}"""),
            )
        s = ChatReducer.reduce(s, ev(3, """{"type":"agent_settled","aborted":true}"""))
        assertNull(s.streaming)
        assertEquals("aborted", (s.items.single() as AssistantMsg).stopReason)
        assertEquals(ToolStatus.ERROR, s.tools["x"]!!.status)
    }

    @Test
    fun `reconexion con sinceSeq no duplica`() {
        val all = events()
        var s = ChatState()
        for (e in all.take(5)) s = ChatReducer.reduce(s, e)
        val before = s.items
        // El relay reenvía desde 3 (solapamiento)
        for (e in all.drop(2)) s = ChatReducer.reduce(s, e)
        assertEquals(before, s.items)
        assertEquals(9, s.lastSeq)
    }

    @Test
    fun `epoch nuevo reinicia contador`() {
        var s = ChatReducer.reduce(ChatState(), ev(10, """{"type":"agent_start"}"""))
        s = ChatReducer.reduce(s, ev(1, """{"type":"agent_settled"}""", epoch = "E2"))
        assertEquals("E2", s.epoch)
        assertEquals(1, s.lastSeq)
        assertFalse(s.working)
    }

    @Test
    fun `historial reconstruye mensajes y herramientas, y los eventos posteriores se aplican`() {
        val h = Envelope.parse(checkNotNull(javaClass.getResource("/fixtures/agent.history.json")).readText()).body<AgentHistory>()
        val s = ChatReducer.applyHistory(ChatState(), h)
        val kinds = s.items.map { it::class.simpleName }
        assertEquals(listOf("UserMsg", "AssistantMsg", "AssistantMsg"), kinds)
        assertEquals("hola", (s.items[0] as UserMsg).text)
        val call = (s.items[1] as AssistantMsg).blocks.filterIsInstance<Block.ToolCall>().single()
        assertEquals("tc1", call.toolCallId)
        assertEquals("a.txt\nb.txt", s.tools["tc1"]!!.result)
        assertEquals("ls", s.tools["tc1"]!!.summary())
        assertEquals("Hay dos archivos", (s.items[2] as AssistantMsg).plainText)
        assertEquals(4, s.lastSeq)
        assertEquals("E1", s.epoch)
    }

    @Test
    fun `eventos en history con seq menor a liveFromSeq no se descartan`() {
        // Reproduce el bug donde liveFromSeq inflaba lastSeq antes de procesar h.events
        val h =
            AgentHistory(
                agentId = "a",
                epoch = "E1",
                liveFromSeq = 10L,
                entries = emptyList(),
                events =
                    listOf(
                        AgentEvent("a", "E1", 8L, RpJson.parseToJsonElement("""{"type":"agent_start"}""") as JsonObject),
                        AgentEvent(
                            "a",
                            "E1",
                            9L,
                            RpJson.parseToJsonElement(
                                """{"type":"message_end","message":{"role":"assistant","timestamp":2000,"content":[{"type":"text","text":"Respuesta lista"}]}}""",
                            ) as JsonObject,
                        ),
                        AgentEvent("a", "E1", 10L, RpJson.parseToJsonElement("""{"type":"agent_settled","aborted":false}""") as JsonObject),
                    ),
            )
        val s = ChatReducer.applyHistory(ChatState(), h)
        assertEquals(1, s.items.size)
        val msg = s.items.single() as AssistantMsg
        assertEquals("Respuesta lista", msg.plainText)
        assertEquals(10L, s.lastSeq)
        assertFalse(s.working)
    }

    @Test
    fun `historial y evento solapados se desduplican por clave`() {
        val e =
            Entry(
                "a2",
                "assistant",
                1300,
                RpJson.parseToJsonElement(
                    """{"role":"assistant","timestamp":1300,"content":[{"type":"text","text":"Hay dos archivos"}]}""",
                ) as JsonObject,
            )
        var s = ChatReducer.applyEntries(ChatState(), listOf(e), "E1")
        s =
            ChatReducer.reduce(
                s,
                ev(
                    1,
                    """{"type":"message_end","message":{"role":"assistant","timestamp":1300,"content":[{"type":"text","text":"Hay dos archivos"}]}}""",
                ),
            )
        assertEquals(1, s.items.size)
    }

    @Test
    fun `mensaje enviado desde el movil se marca`() {
        var s = ChatReducer.markLocalSent(ChatState(), "  haz X ", clientMsgId = "local-1")
        s = ChatReducer.reduce(s, ev(1, """{"type":"message_end","message":{"role":"user","timestamp":5,"content":"haz X"}}"""))
        val u = s.items.single() as UserMsg
        assertTrue(u.fromMobile)
        assertTrue(s.localSent.isEmpty())
        val other =
            ChatReducer.reduce(
                ChatState(),
                ev(1, """{"type":"message_end","message":{"role":"user","timestamp":6,"content":"terminal"}}"""),
            )
        assertFalse((other.items.single() as UserMsg).fromMobile)
    }

    @Test
    fun `imagenes del usuario se cuentan`() {
        val s =
            ChatReducer.reduce(
                ChatState(),
                ev(
                    1,
                    """{"type":"message_end","message":{"role":"user","timestamp":5,"content":[{"type":"text","text":"mira"},{"type":"image_ref","mimeType":"image/png","bytes":10}]}}""",
                ),
            )
        val u = s.items.single() as UserMsg
        assertEquals("mira", u.text)
        assertEquals(1, u.imageCount)
    }

    @Test
    fun `terminal_wait activa y desactiva`() {
        var s = ChatReducer.reduce(ChatState(), ev(1, """{"type":"terminal_wait","kind":"custom","title":"Panel","active":true}"""))
        assertEquals("Panel", s.terminalWait?.title)
        s = ChatReducer.reduce(s, ev(2, """{"type":"terminal_wait","kind":"custom","active":false}"""))
        assertNull(s.terminalWait)
    }

    @Test
    fun `notas de sistema`() {
        var s = ChatReducer.reduce(ChatState(), ev(1, """{"type":"model_select","model":{"provider":"x","id":"m1"}}"""))
        s = ChatReducer.reduce(s, ev(2, """{"type":"session_info_changed","name":"nuevo"}"""))
        s = ChatReducer.reduce(s, ev(3, """{"type":"session_compact","summary":"resumen"}"""))
        assertEquals(listOf(NoteKind.MODEL_CHANGE, NoteKind.SESSION_RENAMED, NoteKind.COMPACTION), s.items.map { (it as SystemNote).kind })
        assertEquals("m1", s.model)
        assertEquals("nuevo", s.sessionName)
    }

    @Test
    fun `tarjetas de prompt`() {
        val p = Prompt(promptId = "P", agentId = "a", title = "t")
        var s = ChatReducer.applyPromptOpened(ChatState(), p)
        s = ChatReducer.applyPromptOpened(s, p)
        assertEquals(1, s.items.size)
        s = ChatReducer.applyPromptResolved(s, PromptResolved("P", "remote", Answer.confirm(true)))
        val c = s.items.single() as PromptCard
        assertTrue(c.resolved)
        assertEquals("remote", c.resolvedBy)
    }

    @Test
    fun `applyHistory preserves open PromptCard hydrated before history arrives and keeps it at the end`() {
        val p = Prompt(promptId = "P-ask", agentId = "a", title = "Ask Question")
        val initial = ChatReducer.applyPromptOpened(ChatState(), p)
        val history =
            AgentHistory(
                agentId = "a",
                epoch = "E1",
                entries =
                    listOf(
                        Entry(
                            eid = "e1",
                            kind = "assistant",
                            at = 1000L,
                            msg =
                                RpJson.parseToJsonElement(
                                    """{"role":"assistant","timestamp":1000,"content":[{"type":"text","text":"Definamos el estilo"}]}""",
                                ) as JsonObject,
                        ),
                    ),
                events =
                    listOf(
                        AgentEvent(
                            "a",
                            "E1",
                            2L,
                            RpJson.parseToJsonElement(
                                """{"type":"message_end","message":{"role":"assistant","timestamp":2000,"content":[{"type":"text","text":"¿Cuál prefieres?"}]}}""",
                            ) as JsonObject,
                        ),
                    ),
            )
        val after = ChatReducer.applyHistory(initial, history)
        val cards = after.items.filterIsInstance<PromptCard>()
        assertEquals(1, cards.size)
        assertEquals("P-ask", cards.single().prompt.promptId)
        assertEquals("prompt:P-ask", after.items.last().key)
    }

    @Test
    fun `resumen y diff de herramientas`() {
        val edit = ToolRun("1", "edit", RpJson.parseToJsonElement("""{"path":"a.kt","oldText":"x\ny\nz","newText":"x\nQ\nz"}"""))
        assertEquals("a.kt", edit.summary())
        val (o, n) = edit.editDiff()!!
        val d = simpleDiff(o, n)
        assertEquals(listOf(DiffKind.SAME, DiffKind.REMOVED, DiffKind.ADDED, DiffKind.SAME), d.map { it.kind })
        val bash = ToolRun("2", "bash", RpJson.parseToJsonElement("""{"command":"npm test\nfoo"}"""))
        assertEquals("npm test foo", bash.summary())
    }

    @Test
    fun `todo_update actualiza la lista de tareas en ChatState`() {
        val json =
            """
            {
                "type": "todo_update",
                "tasks": [
                    { "id": 1, "title": "Diseñar contrato", "status": "done", "note": "aprobado" },
                    { "id": 2, "title": "Implementar UI", "status": "in_progress", "note": "en curso" },
                    { "id": 3, "title": "Escribir tests", "status": "pending" }
                ]
            }
            """.trimIndent()
        val s = ChatReducer.reduce(ChatState(), ev(1, json))
        assertEquals(3, s.todos.size)
        assertEquals("1", s.todos[0].id)
        assertEquals("done", s.todos[0].status)
        assertEquals("Implementar UI", s.todos[1].title)
        assertEquals("in_progress", s.todos[1].status)
        assertEquals("Escribir tests", s.todos[2].title)
        assertEquals("pending", s.todos[2].status)
    }

    @Test
    fun `todo_update accepts both numeric and string task ids`() {
        val json =
            """
            {
                "type": "todo_update",
                "tasks": [
                    { "id": 1, "title": "Numeric task", "status": "done" },
                    { "id": "task-2", "title": "String task", "status": "in_progress" }
                ]
            }
            """.trimIndent()
        val s = ChatReducer.reduce(ChatState(), ev(1, json))
        assertEquals(listOf("1", "task-2"), s.todos.map { it.id })
    }

    @Test
    fun `subagent_update registra subagente en subagents e items y enriquece tools`() {
        var s = ChatState()
        s = s.copy(tools = mapOf("task-123" to ToolRun(toolCallId = "task-123", name = "subagent_run")))

        val json =
            """
            {
                "type": "subagent_update",
                "taskId": "task-123",
                "agent": "sdd-explore",
                "label": "Mapear dependencias",
                "status": "running",
                "model": "claude-3-5-sonnet",
                "thinking": "Explorando módulos del sistema...",
                "startedAt": 1000,
                "turns": 2,
                "toolCalls": 5,
                "tokens": {
                    "input": 1500,
                    "output": 350,
                    "cacheRead": 200,
                    "cacheWrite": 0,
                    "total": 2050,
                    "cost": 0.012
                },
                "tools": ["read", "grep"]
            }
            """.trimIndent()

        s = ChatReducer.reduce(s, ev(1, json), now = 1500)

        val sub = s.subagents["task-123"]
        assertNotNull(sub)
        assertEquals("sdd-explore", sub.agent)
        assertEquals("Mapear dependencias", sub.label)
        assertEquals("claude-3-5-sonnet", sub.model)
        assertEquals("Explorando módulos del sistema...", sub.thinking)
        assertEquals(2050L, sub.tokens?.total)
        assertEquals(listOf("read", "grep"), sub.tools)

        assertEquals(sub, s.tools["task-123"]?.subagent)

        val item = s.items.firstOrNull { it.key == "subagent:task-123" } as? SubagentCardItem
        assertNotNull(item)
        assertEquals(sub, item.info)
    }

    @Test
    fun `settle marca subagentes activos como completados o abortados`() {
        var s = ChatState(tools = mapOf("task-1" to ToolRun(toolCallId = "task-1", name = "subagent_run")))
        val json = """{"type":"subagent_update","taskId":"task-1","agent":"worker","status":"running"}"""
        s = ChatReducer.reduce(s, ev(1, json))
        assertEquals("running", s.subagents["task-1"]?.status)
        assertEquals("running", s.tools["task-1"]?.subagent?.status)
        assertEquals("running", (s.items.single() as SubagentCardItem).info.status)

        s = ChatReducer.reduce(s, ev(2, """{"type":"agent_settled","aborted":false}"""))
        assertEquals("done", s.subagents["task-1"]?.status)
        assertEquals("done", s.tools["task-1"]?.subagent?.status)
        assertEquals("done", (s.items.single() as SubagentCardItem).info.status)

        s = ChatReducer.reduce(s, ev(3, json))
        s = ChatReducer.reduce(s, ev(4, """{"type":"agent_settled","aborted":true}"""))
        assertEquals("aborted", s.subagents["task-1"]?.status)
        assertEquals("aborted", s.tools["task-1"]?.subagent?.status)
        assertEquals("aborted", (s.items.single() as SubagentCardItem).info.status)
    }

    @Test
    fun `markLocalSent reconciles by clientMsgId even with text modification or image sends`() {
        var s = ChatState()
        // Optimistic send with clientMsgId
        s = ChatReducer.markLocalSent(s, text = "Original prompt", at = 1000L, imageCount = 1, clientMsgId = "client-msg-123")
        assertEquals(1, s.items.size)
        assertTrue(s.working)
        val opt = s.items.single() as UserMsg
        assertEquals("client-msg-123", opt.clientMsgId)
        assertEquals("Original prompt", opt.text)

        // Remote message comes with trimmed/rewritten text but matching clientMsgId
        val json =
            """{"type":"message_end","message":{"role":"user","content":[{"type":"text","text":"Rewritten prompt"}],"clientMsgId":"client-msg-123"}}"""
        s = ChatReducer.reduce(s, ev(1, json))

        // Reconciled into a single message without duplicates
        assertEquals(1, s.items.size)
        val reconciled = s.items.single() as UserMsg
        assertEquals("Rewritten prompt", reconciled.text)
        assertTrue(reconciled.fromMobile)
    }

    @Test
    fun `markLocalFailed marks optimistic bubble as failed and clears working state`() {
        var s = ChatState()
        s = ChatReducer.markLocalSent(s, text = "Test", clientMsgId = "fail-123")
        assertTrue(s.working)

        s = ChatReducer.markLocalFailed(s, "fail-123")
        val item = s.items.single() as UserMsg
        assertTrue(item.failed)
        assertFalse(s.working)
    }

    @Test
    fun `applyUserMessageAck reconciles plugin ack with typed or rejected disposition`() {
        var s = ChatState()
        s = ChatReducer.markLocalSent(s, text = "Prompt", clientMsgId = "ack-1")
        assertTrue(s.working)

        // Success ack (typed)
        val ackSuccess = UserMessageAck(clientMsgId = "ack-1", disposition = "typed")
        s = ChatReducer.applyUserMessageAck(s, ackSuccess)
        val itemSuccess = s.items.single() as UserMsg
        assertFalse(itemSuccess.failed)
        assertTrue(s.working)

        // Rejected ack
        var s2 = ChatState()
        s2 = ChatReducer.markLocalSent(s2, text = "Failing", clientMsgId = "ack-fail")
        val ackFail =
            UserMessageAck(
                clientMsgId = "ack-fail",
                disposition = "rejected",
                error = "agent_blocked",
            )
        s2 = ChatReducer.applyUserMessageAck(s2, ackFail)
        val itemFail = s2.items.single() as UserMsg
        assertTrue(itemFail.failed)
        assertFalse(s2.working)
    }

    @Test
    fun `expireOptimisticSends expires stale pending messages after timeout`() {
        var s = ChatState()
        s = ChatReducer.markLocalSent(s, text = "Old message", at = 1000L, clientMsgId = "stale-1")
        assertTrue(s.working)

        // After 31 seconds, message has timed out
        s = ChatReducer.expireOptimisticSends(s, now = 32_000L, timeoutMs = 30_000L)
        val item = s.items.single() as UserMsg
        assertTrue(item.failed)
        assertFalse(s.working)
    }

    @Test
    fun `removeLocal removes optimistic message by clientMsgId`() {
        var s = ChatState()
        s = ChatReducer.markLocalSent(s, text = "To remove", clientMsgId = "rem-1")
        assertEquals(1, s.items.size)
        assertTrue(s.working)

        s = ChatReducer.removeLocal(s, "rem-1")
        assertTrue(s.items.isEmpty())
        assertFalse(s.working)
    }

    @Test
    fun `applyUserMessageAck with duplicate, command, typed_after_dialog does not mark as failed`() {
        var s = ChatState()
        s = ChatReducer.markLocalSent(s, text = "Command or dialog", clientMsgId = "ack-disp")
        assertTrue(s.working)

        // typed_after_dialog ack
        s = ChatReducer.applyUserMessageAck(s, UserMessageAck(clientMsgId = "ack-disp", disposition = "typed_after_dialog"))
        val item = s.items.single() as UserMsg
        assertFalse(item.failed)
        assertTrue(s.working)

        // command ack
        var s2 = ChatReducer.markLocalSent(ChatState(), text = "/model", clientMsgId = "ack-cmd")
        s2 = ChatReducer.applyUserMessageAck(s2, UserMessageAck(clientMsgId = "ack-cmd", disposition = "command"))
        val itemCmd = s2.items.single() as UserMsg
        assertFalse(itemCmd.failed)
        assertTrue(s2.working)

        // duplicate ack
        var s3 = ChatReducer.markLocalSent(ChatState(), text = "Dup", clientMsgId = "ack-dup")
        s3 = ChatReducer.applyUserMessageAck(s3, UserMessageAck(clientMsgId = "ack-dup", disposition = "duplicate"))
        val itemDup = s3.items.single() as UserMsg
        assertFalse(itemDup.failed)
        assertTrue(s3.working)
    }

    @Test
    fun `cambio de epoch limpia todos y subagents`() {
        var s = ChatState()
        s = ChatReducer.reduce(s, ev(1, """{"type":"todo_update","tasks":[{"id":1,"title":"T","status":"done"}]}""", epoch = "E1"))
        s = ChatReducer.reduce(s, ev(2, """{"type":"subagent_update","taskId":"t1","agent":"w","status":"running"}""", epoch = "E1"))
        assertEquals(1, s.todos.size)
        assertEquals(1, s.subagents.size)

        s = ChatReducer.reduce(s, ev(1, """{"type":"agent_start"}""", epoch = "E2"))
        assertTrue(s.todos.isEmpty())
        assertTrue(s.subagents.isEmpty())
    }

    @Test
    fun `subagent_update y message_end toleran metricas y timestamps con decimales`() {
        var s = ChatState()
        val subJson =
            """
            {
                "type": "subagent_update",
                "taskId": "task-dec",
                "agent": "worker",
                "status": "done",
                "startedAt": 1000.4,
                "endedAt": 1500.6,
                "durationMs": 500.2,
                "tokens": {
                    "input": 100.4,
                    "output": 50.6,
                    "cacheRead": 10.0,
                    "cacheWrite": 5.2,
                    "total": 166.2
                }
            }
            """.trimIndent()
        s = ChatReducer.reduce(s, ev(1, subJson), now = 1500)
        val sub = checkNotNull(s.subagents["task-dec"])
        assertEquals(1000L, sub.startedAt)
        assertEquals(1501L, sub.endedAt)
        assertEquals(500L, sub.durationMs)
        assertEquals(100L, sub.tokens?.input)
        assertEquals(51L, sub.tokens?.output)
        assertEquals(166L, sub.tokens?.total)

        val msgJson =
            """{"type":"message_end","message":{"role":"assistant","timestamp":2000.4,"content":[{"type":"text","text":"Listo"}]}}"""
        s = ChatReducer.reduce(s, ev(2, msgJson))
        val assistant = s.items.filterIsInstance<AssistantMsg>().single()
        assertEquals("assistant:2000", assistant.key)
        assertEquals(2000L, assistant.at)
    }

    @Test
    fun `markLocalSent con imagen adjunta reconcilia contra el texto de inbox de Herdr sin duplicar burbuja`() {
        var s = ChatState()
        s = ChatReducer.markLocalSent(s, text = "me sale esto", at = 1000L, imageCount = 1, clientMsgId = "img-msg-1")
        assertEquals(1, s.items.size)

        val transcriptText =
            "me sale esto\\n\\n[Archivo adjunto desde el móvil: /home/luisc/.config/rp/inbox/sess/20261109-img.jpg (image/jpeg, 23.8 KB)]"
        val json =
            """{"type":"message_end","message":{"role":"user","timestamp":1005,"content":[{"type":"text","text":"$transcriptText"}]}}"""
        s = ChatReducer.reduce(s, ev(1, json))

        assertEquals(1, s.items.size)
        val reconciled = s.items.single() as UserMsg
        assertFalse(reconciled.key.startsWith("local:"))
        assertEquals("me sale esto", reconciled.text)
        assertEquals(1, reconciled.imageCount)
        assertTrue(reconciled.fromMobile)
        assertTrue(s.localSent.isEmpty())
    }

    @Test
    fun `activeTaskLabel y conteo de todos reflejan tarea en progreso y herramienta corriendo`() {
        var s = ChatState()
        s =
            ChatReducer.reduce(
                s,
                ev(
                    1,
                    """{"type":"todo_update","tasks":[{"id":1,"title":"Analizar repo","status":"done"},{"id":2,"title":"Escribir tests","status":"in_progress"}]}""",
                ),
            )
        assertEquals(1, s.todoCompletedCount)
        assertEquals(2, s.todoTotalCount)
        assertEquals("Escribir tests", s.activeTaskLabel())

        s =
            ChatReducer.reduce(
                s,
                ev(
                    2,
                    """{"type":"tool_execution_start","toolCallId":"tc-1","toolName":"edit","args":{"path":"/workspace/src/App.kt","summary":"Update App.kt"}}""",
                ),
            )
        assertEquals("Edit: App.kt", s.activeTaskLabel())

        s =
            ChatReducer.reduce(
                s,
                ev(
                    3,
                    """{"type":"tool_execution_start","toolCallId":"tc-2","toolName":"bash","args":{"command":"./gradlew test","toolSummary":"Run unit tests"}}""",
                ),
            )
        assertEquals("Run unit tests", s.activeTaskLabel())
    }

    @Test
    fun `acked optimistic message does not expire into failed state after 30s and reconciles with PC prefix text`() {
        var s = ChatState()
        s = ChatReducer.markLocalSent(s, text = "hola", at = 1_000L, clientMsgId = "msg-hola")
        s = ChatReducer.applyUserMessageAck(s, UserMessageAck(clientMsgId = "msg-hola", disposition = "typed"))

        // Even after 35s without a transcript echo yet, an already-ACKed message must NOT turn into failed=true
        s = ChatReducer.expireOptimisticSends(s, now = 36_000L, timeoutMs = 30_000L)
        val afterTimeout = s.items.single() as UserMsg
        assertFalse(afterTimeout.failed)
        assertEquals("ack:msg-hola", afterTimeout.key)

        // When the PC terminal had a draft prefix ("mira que me sali... envie ") and submitted "hola",
        // the incoming user message from the transcript replaces the optimistic/ACKed "hola" bubble in-place
        val combinedText = "mira que me sali en mi celu s25 de mired, estoy con datos envie hola"
        val json =
            """{"type":"message_end","message":{"role":"user","timestamp":1050,"content":[{"type":"text","text":"$combinedText"}]}}"""
        s = ChatReducer.reduce(s, ev(1, json))

        assertEquals(1, s.items.size)
        val reconciled = s.items.single() as UserMsg
        assertEquals(combinedText, reconciled.text)
        assertTrue(reconciled.fromMobile)
        assertFalse(reconciled.failed)
        assertTrue(s.localSent.isEmpty())
    }

    @Test
    fun `applyEntries preserves pending local and acked bubbles and reconciles them when snapshot includes the echo`() {
        var s = ChatState(epoch = "E1")
        s = ChatReducer.markLocalSent(s, text = "hola desde movil", at = 1_000L, clientMsgId = "m1")
        s = ChatReducer.applyUserMessageAck(s, UserMessageAck(clientMsgId = "m1", disposition = "typed"))
        s = ChatReducer.markLocalSent(s, text = "segundo pendiente", at = 1_100L, clientMsgId = "m2")

        // Snapshot before m1 or m2 is written to the transcript: both remain at the tail
        val preEntries =
            listOf(
                Entry(
                    "e1",
                    "assistant",
                    900L,
                    RpJson.parseToJsonElement(
                        """{"role":"assistant","timestamp":900,"content":[{"type":"text","text":"Listo"}]}""",
                    ) as JsonObject,
                ),
            )
        s = ChatReducer.applyEntries(s, preEntries, epoch = "E1")
        assertEquals(3, s.items.size)
        assertEquals("ack:m1", s.items[1].key)
        assertEquals("local:m2", s.items[2].key)

        // Snapshot once m1 is in the transcript (with PC prefix), while m2 is still pending
        val postEntries =
            preEntries +
                Entry(
                    "e2",
                    "user",
                    1_020L,
                    RpJson.parseToJsonElement(
                        """{"role":"user","timestamp":1020,"content":[{"type":"text","text":"borrador pc hola desde movil"}]}""",
                    ) as JsonObject,
                )
        s = ChatReducer.applyEntries(s, postEntries, epoch = "E1")
        assertEquals(3, s.items.size)
        val reconciledM1 = s.items[1] as UserMsg
        assertEquals("user:1020", reconciledM1.key)
        assertTrue(reconciledM1.fromMobile)
        assertEquals("m1", reconciledM1.clientMsgId)
        assertEquals("local:m2", s.items[2].key)
    }

    @Test
    fun `short or mid-word suffix does not false-match unrelated PC user message`() {
        var s = ChatState()
        s = ChatReducer.markLocalSent(s, text = "ola", at = 1_000L, clientMsgId = "m-ola")
        val pcMsg =
            """{"type":"message_end","message":{"role":"user","timestamp":1010,"content":[{"type":"text","text":"revisa la consola"}]}}"""
        s = ChatReducer.reduce(s, ev(1, pcMsg))
        // "consola" ends with "ola" mid-word, so it must NOT consume the pending "ola" mobile bubble
        assertEquals(2, s.items.size)
        val pending = s.items[0] as UserMsg
        val pc = s.items[1] as UserMsg
        assertEquals("local:m-ola", pending.key)
        assertFalse(pc.fromMobile)
    }

    @Test
    fun `consecutive aborted streaming turns followed by new delta produce distinct display keys`() {
        var s = ChatState()
        // Turn 1: stream then abort
        s = ChatReducer.reduce(s, ev(1, """{"type":"message_delta","contentIndex":0,"kind":"text","delta":"first partial"}""", epoch = "E1"))
        s = ChatReducer.reduce(s, ev(2, """{"type":"agent_settled","aborted":true}""", epoch = "E1"))
        // Turn 2: stream then abort
        s = ChatReducer.reduce(s, ev(3, """{"type":"message_delta","contentIndex":0,"kind":"text","delta":"second partial"}""", epoch = "E1"))
        s = ChatReducer.reduce(s, ev(4, """{"type":"agent_settled","aborted":true}""", epoch = "E1"))
        // Turn 3: epoch reset with same seq=2 & at=0 to exercise key collision disambiguation
        s = ChatReducer.reduce(s, ev(1, """{"type":"message_delta","contentIndex":0,"kind":"text","delta":"third partial"}""", epoch = "E2"))
        s = ChatReducer.reduce(s, ev(2, """{"type":"agent_settled","aborted":true}""", epoch = "E2"))
        // Turn 4: new live streaming delta
        s = ChatReducer.reduce(s, ev(3, """{"type":"message_delta","contentIndex":0,"kind":"text","delta":"live now"}""", epoch = "E2"))

        assertEquals(3, s.items.size)
        assertTrue(s.items.none { it.key == "stream" }, "Settled streaming items must not retain key \"stream\"")
        val allItems = s.display
        assertEquals(4, allItems.size)
        assertEquals(
            allItems.size,
            allItems.map { it.key }.distinct().size,
            "All display keys must be distinct to prevent LazyColumn duplicate-key crash: ${allItems.map { it.key }}",
        )
        assertEquals("stream", s.streaming?.key)
    }

    @Test
    fun `applyHistory con entries en el mismo epoch resetea lastSeq para no descartar eventos del hueco`() {
        var s =
            ChatState(
                epoch = "E1",
                lastSeq = 211L,
                needsResync = true,
                items =
                    listOf(
                        AssistantMsg(key = "old", blocks = listOf(Block.Text("Ronda 2 en verde")), at = 1000L),
                        UserMsg(key = "postgap", text = "si adelante", at = 3000L),
                    ),
            )
        val snapEntry =
            Entry(
                eid = "e1",
                kind = "assistant",
                at = 1000L,
                msg =
                    RpJson.parseToJsonElement(
                        """{"role":"assistant","timestamp":1000,"content":[{"type":"text","text":"Ronda 2 en verde"}]}""",
                    ) as JsonObject,
            )
        val h =
            AgentHistory(
                agentId = "a",
                epoch = "E1",
                entries = listOf(snapEntry),
                events =
                    listOf(
                        ev(
                            205,
                            """{"type":"message_end","message":{"role":"assistant","timestamp":2000,"content":[{"type":"text","text":"Cerró la Oleada 1 completa"}]}}""",
                            epoch = "E1",
                        ),
                        ev(
                            211,
                            """{"type":"message_end","message":{"role":"user","timestamp":3000,"content":"si adelante"}}""",
                            epoch = "E1",
                        ),
                    ),
                liveFromSeq = 211L,
            )

        s = ChatReducer.applyHistory(s, h)

        val texts =
            s.items.map {
                when (it) {
                    is AssistantMsg -> it.plainText
                    is UserMsg -> it.text
                    else -> ""
                }
            }
        assertEquals(listOf("Ronda 2 en verde", "Cerró la Oleada 1 completa", "si adelante"), texts)
        assertEquals(211L, s.lastSeq)
        assertFalse(s.needsResync)
    }

    @Test
    fun `applyHistory con needsResync true y sin entries reconstruye eventos en orden sin descartar el hueco`() {
        var s =
            ChatState(
                epoch = "E1",
                lastSeq = 211L,
                needsResync = true,
                items =
                    listOf(
                        AssistantMsg(key = "assistant:1000", blocks = listOf(Block.Text("Ronda 2 en verde")), at = 1000L),
                        UserMsg(key = "user:3000", text = "si adelante", at = 3000L),
                    ),
            )
        val h =
            AgentHistory(
                agentId = "a",
                epoch = "E1",
                entries = emptyList(),
                events =
                    listOf(
                        ev(
                            1,
                            """{"type":"message_end","message":{"role":"assistant","timestamp":1000,"content":[{"type":"text","text":"Ronda 2 en verde"}]}}""",
                            epoch = "E1",
                        ),
                        ev(
                            205,
                            """{"type":"message_end","message":{"role":"assistant","timestamp":2000,"content":[{"type":"text","text":"Cerró la Oleada 1 completa"}]}}""",
                            epoch = "E1",
                        ),
                        ev(
                            211,
                            """{"type":"message_end","message":{"role":"user","timestamp":3000,"content":"si adelante"}}""",
                            epoch = "E1",
                        ),
                    ),
                liveFromSeq = 211L,
            )

        s = ChatReducer.applyHistory(s, h)

        val texts =
            s.items.map {
                when (it) {
                    is AssistantMsg -> it.plainText
                    is UserMsg -> it.text
                    else -> ""
                }
            }
        assertEquals(listOf("Ronda 2 en verde", "Cerró la Oleada 1 completa", "si adelante"), texts)
        assertEquals(211L, s.lastSeq)
        assertFalse(s.needsResync)
    }

    @Test
    fun `paginated history hides completed subagents from unloaded pages and hydrates them on prependOlderHistory`() {
        val tailHistory =
            AgentHistory(
                agentId = "a",
                epoch = "E1",
                entries =
                    listOf(
                        Entry(
                            eid = "u20",
                            kind = EntryKind.USER,
                            at = 5000L,
                            msg = RpJson.parseToJsonElement("""{"role":"user","timestamp":5000,"content":"seguimos"}""") as JsonObject,
                        ),
                        Entry(
                            eid = "a21",
                            kind = EntryKind.ASSISTANT,
                            at = 6000L,
                            msg =
                                RpJson.parseToJsonElement(
                                    """{"role":"assistant","timestamp":6000,"content":[{"type":"text","text":"Listo final"}]}""",
                                ) as JsonObject,
                        ),
                    ),
                events =
                    listOf(
                        // Completed subagent from an earlier unloaded page (should NOT be dumped at bottom!)
                        ev(
                            50,
                            """{"type":"subagent_update","taskId":"agy:tc-old-1","agent":"research","label":"Old subagent","status":"done","startedAt":1500}""",
                            epoch = "E1",
                        ),
                        // Still-running subagent from an earlier unloaded page (SHOULD remain visible!)
                        ev(
                            51,
                            """{"type":"subagent_update","taskId":"agy:tc-live-2","agent":"worker","label":"Live subagent","status":"running","startedAt":2500}""",
                            epoch = "E1",
                        ),
                    ),
                hasMoreOlder = true,
                oldestEntryIndex = 20,
                liveFromSeq = 51L,
            )

        var s = ChatReducer.applyHistory(ChatState(), tailHistory)

        // Cached in s.subagents even though its card is hidden until its page loads
        assertNotNull(s.subagents["agy:tc-old-1"])
        assertNotNull(s.subagents["agy:tc-live-2"])
        assertEquals(null, s.items.firstOrNull { it.key == "subagent:agy:tc-old-1" })
        assertNotNull(s.items.firstOrNull { it.key == "subagent:agy:tc-live-2" })

        // Now user scrolls up and loads the older page containing agy:tc-old-1's AssistantMsg + ToolCall
        val olderPage =
            AgentHistoryPage(
                agentId = "a",
                epoch = "E1",
                entries =
                    listOf(
                        Entry(
                            eid = "a10",
                            kind = EntryKind.ASSISTANT,
                            at = 1400L,
                            msg =
                                RpJson.parseToJsonElement(
                                    """{"role":"assistant","timestamp":1400,"content":[{"type":"toolCall","id":"agy:tc-old-1","name":"invoke_subagent","arguments":{}}]}""",
                                ) as JsonObject,
                        ),
                    ),
                hasMoreOlder = false,
                oldestEntryIndex = 0,
            )
        s = ChatReducer.prependOlderHistory(s, olderPage)

        // Older ToolRun is enriched with cached SubagentInfo and sits in chronological order (first item)
        assertEquals("Old subagent", s.tools["agy:tc-old-1"]?.subagent?.label)
        assertEquals("done", s.tools["agy:tc-old-1"]?.subagent?.status)
        assertTrue(s.items.first() is AssistantMsg)
        assertEquals(1400L, (s.items.first() as AssistantMsg).at)
    }

    @Test
    fun `standalone subagent_update replayed after later messages is inserted chronologically by startedAt`() {
        val h =
            AgentHistory(
                agentId = "a",
                epoch = "E1",
                entries =
                    listOf(
                        Entry(
                            eid = "u1",
                            kind = EntryKind.USER,
                            at = 1000L,
                            msg = RpJson.parseToJsonElement("""{"role":"user","timestamp":1000,"content":"primero"}""") as JsonObject,
                        ),
                        Entry(
                            eid = "a2",
                            kind = EntryKind.ASSISTANT,
                            at = 3000L,
                            msg =
                                RpJson.parseToJsonElement(
                                    """{"role":"assistant","timestamp":3000,"content":[{"type":"text","text":"respuesta final"}]}""",
                                ) as JsonObject,
                        ),
                    ),
                events =
                    listOf(
                        ev(
                            10,
                            """{"type":"subagent_update","taskId":"sub-mid","agent":"research","label":"Mid task","status":"done","startedAt":2000}""",
                            epoch = "E1",
                        ),
                    ),
                hasMoreOlder = false,
                liveFromSeq = 10L,
            )

        val s = ChatReducer.applyHistory(ChatState(), h)
        assertEquals(3, s.items.size)
        assertTrue(s.items[0] is UserMsg)
        assertTrue(s.items[1] is SubagentCardItem)
        assertEquals("subagent:sub-mid", s.items[1].key)
        assertTrue(s.items[2] is AssistantMsg)
    }

    @Test
    fun `applyEntries and repeated seq 0 system notes never emit duplicate ChatItem keys`() {
        val entries =
            listOf(
                Entry(eid = "", kind = EntryKind.COMPACTION, at = 1L, msg = RpJson.parseToJsonElement("""{"summary":"one"}""") as JsonObject),
                Entry(eid = "", kind = EntryKind.COMPACTION, at = 2L, msg = RpJson.parseToJsonElement("""{"summary":"two"}""") as JsonObject),
                Entry(eid = "dup", kind = EntryKind.BASH, at = 3L, msg = RpJson.parseToJsonElement("""{"command":"ls"}""") as JsonObject),
                Entry(eid = "dup", kind = EntryKind.BASH, at = 4L, msg = RpJson.parseToJsonElement("""{"command":"pwd"}""") as JsonObject),
            )
        var s = ChatReducer.applyEntries(ChatState(), entries, epoch = "E1")
        s = ChatReducer.reduce(s, ev(0, """{"type":"session_compact","summary":"c1"}""", epoch = "E1"))
        s = ChatReducer.reduce(s, ev(0, """{"type":"session_compact","summary":"c2"}""", epoch = "E1"))
        s = ChatReducer.reduce(s, ev(0, """{"type":"model_select","model":"claude-sonnet"}""", epoch = "E1"))
        s = ChatReducer.reduce(s, ev(0, """{"type":"model_select","model":"claude-opus"}""", epoch = "E1"))

        val keys = s.display.map { it.key }
        assertEquals(keys.size, keys.distinct().size, "Duplicate ChatItem keys would crash LazyColumn: $keys")
    }

    @Test
    fun `prependOlderHistory ignores stale page from previous epoch without wiping current pagination`() {
        val currentState =
            ChatState(
                epoch = "E2",
                items = listOf(UserMsg(key = "entry:10", text = "current epoch msg", at = 2000L)),
                hasMoreOlder = true,
                oldestSeq = 50L,
                oldestEntryIndex = 10,
                hasEarlierHistory = true,
                historyBefore = "off:1024:e10",
            )
        val stalePage =
            AgentHistoryPage(
                agentId = "a",
                epoch = "E1",
                entries =
                    listOf(
                        Entry(
                            eid = "old-1",
                            kind = EntryKind.USER,
                            at = 1000L,
                            msg = RpJson.parseToJsonElement("""{"role":"user","timestamp":1000,"content":"stale"}""") as JsonObject,
                        ),
                    ),
                hasMoreOlder = false,
                hasEarlierHistory = false,
                historyBefore = null,
            )

        val result = ChatReducer.prependOlderHistory(currentState, stalePage, now = 3000L)
        assertEquals(currentState, result)
        assertTrue(result.hasMoreOlder)
        assertTrue(result.hasEarlierHistory)
        assertEquals("off:1024:e10", result.historyBefore)
        assertEquals(50L, result.oldestSeq)
        assertEquals(10, result.oldestEntryIndex)
        assertEquals(1, result.items.size)
    }
}
