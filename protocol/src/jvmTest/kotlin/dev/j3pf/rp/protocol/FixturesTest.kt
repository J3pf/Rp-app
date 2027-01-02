package dev.j3pf.rp.protocol

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Contrato: todos los fixtures de `fixtures/` (copiados de rp-relay con scripts/sync-fixtures.sh) deben parsear. */
class FixturesTest {
    private fun fixture(name: String): String = checkNotNull(javaClass.getResource("/fixtures/$name")) { "falta fixture $name" }.readText()

    /**
     * Forma canónica para comparar cuerpos: `RpJson` usa `explicitNulls = false` (el protocolo no emite nulos
     * explícitos), así que una entrada `null` del fixture y su ausencia en el re-encoding son la misma cosa.
     * Todo valor no nulo se compara tal cual: la igualdad del contrato no se relaja.
     */
    private fun canonical(el: JsonElement?): JsonElement? =
        when (el) {
            null, is kotlinx.serialization.json.JsonNull -> null
            is JsonObject -> JsonObject(el.mapNotNull { (k, v) -> canonical(v)?.let { k to it } }.toMap())
            is JsonArray -> JsonArray(el.mapNotNull { canonical(it) })
            else -> el
        }

    @Test
    fun `todos los fixtures JSON son JSON valido`() {
        val dir = File(checkNotNull(javaClass.getResource("/fixtures")).toURI())
        val files = dir.walkTopDown().filter { it.isFile && it.extension == "json" }.toList()
        assertTrue(files.isNotEmpty())
        for (f in files) RpJson.parseToJsonElement(f.readText())
    }

    /**
     * Contrato con rp-relay: cada fixture sincronizado (`scripts/sync-fixtures.sh`) con sobre `{v,t,d}` y un tipo
     * que la app recibe debe decodificarse con los tipos Kotlin. Sin fixtures sincronizados no hace nada.
     */
    @Test
    fun `fixtures sincronizados desde rp-relay se decodifican`() {
        val url =
            assertNotNull(
                javaClass.getResource("/fixtures/relay"),
                "Missing /fixtures/relay test resources; run scripts/sync-fixtures.sh",
            )
        val files = File(url.toURI()).listFiles { f -> f.name.endsWith(".valid.json") }.orEmpty()
        assertTrue(files.isNotEmpty(), "Expected at least one .valid.json fixture in /fixtures/relay")
        for (f in files) {
            val el = RpJson.parseToJsonElement(f.readText())
            val envs =
                if (el is JsonArray) {
                    el.map { RpJson.decodeFromJsonElement(Envelope.serializer(), it) }
                } else {
                    listOf(RpJson.decodeFromJsonElement(Envelope.serializer(), el))
                }
            for (env in envs) {
                when (env.t) {
                    MsgType.APP_WELCOME -> env.body<AppWelcome>()
                    MsgType.MACHINES_UPDATE -> env.body<MachinesUpdate>()
                    MsgType.AGENTS_UPDATE -> env.body<AgentsUpdate>()
                    MsgType.AGENT_HISTORY -> env.body<AgentHistory>()
                    MsgType.AGENT_HISTORY_PAGE -> env.body<AgentHistoryPage>()
                    MsgType.AGENT_EVENT -> env.body<AgentEvent>()
                    MsgType.PROMPT_OPENED -> {
                        val bodyObj = env.d as? JsonObject
                        if (bodyObj?.get("title") is JsonObject) {
                            env.body<PromptOpen>()
                        } else {
                            env.body<Prompt>()
                        }
                    }
                    "prompt.open" -> env.body<PromptOpen>()
                    MsgType.PROMPT_RESOLVED -> env.body<PromptResolved>()
                    MsgType.PROMPT_ANSWER_RESULT -> env.body<PromptAnswerResult>()
                    MsgType.USER_MESSAGE_ACK -> env.body<UserMessageAck>()
                    MsgType.AGENT_CONTROL_RESULT -> env.body<AgentControlResult>()
                    MsgType.PUSH_NOTIFY -> env.body<PushNotify>()
                    MsgType.HOSTS_UPDATE -> env.body<HostsUpdate>()
                    MsgType.HOST_DIRS -> env.body<HostDirs>()
                    MsgType.HOST_FILE_EXPORT_RESULT -> env.body<HostFileExportResult>()
                    MsgType.HOST_FILES_LIST_RESULT -> env.body<HostFilesListResult>()
                    MsgType.HOST_FILE_READ_RESULT -> env.body<HostFileReadResult>()
                    MsgType.HOST_TERM_SNAPSHOT_RESULT -> env.body<HostTermSnapshotResult>()
                    MsgType.HOST_TERM_INPUT_RESULT -> env.body<HostTermInputResult>()
                    MsgType.HOST_PREVIEW_OPENED -> env.body<HostPreviewOpened>()
                    MsgType.HOST_WORKTREE_REMOVE_RESULT -> env.body<HostWorktreeRemoveResult>()
                    MsgType.HOST_MEMORY_RESULT -> env.body<HostMemoryResult>()
                    MsgType.HOST_GENTLE_SESSIONS_RESULT -> env.body<HostGentleSessionsResult>()
                    MsgType.HOST_GENTLE_BOTS_RESULT -> env.body<HostGentleBotsResult>()
                    MsgType.HOST_AGY_CATALOG_RESULT -> env.body<HostAgyCatalogResult>()
                    MsgType.HOST_AGY_ARTIFACTS_RESULT -> env.body<HostAgyArtifactsResult>()
                    MsgType.AGENT_ARCHIVED_LIST -> env.body<AgentArchivedList>()
                    MsgType.ERROR -> env.body<ErrorBody>()
                    MsgType.HOST_GIT_DIFF_RESULT -> env.body<HostGitDiffResult>()
                    MsgType.HOST_GIT_DISCARD_RESULT -> env.body<HostGitDiscardResult>()
                    MsgType.HOST_HERDR_LAYOUT_RESULT -> env.body<HerdrLayout>()
                    MsgType.HOST_SPAWNED -> env.body<HostSpawned>()
                    MsgType.TERMINAL_WAIT -> env.body<TerminalWait>()
                    MsgType.MESH_SNAPSHOT, MsgType.MESH_UPDATE -> env.body<MeshSnapshot>()
                    MsgType.MESH_COMM -> env.body<MeshCommEvent>()
                    else -> Unit // mensajes del lado plugin/host que la app no consume
                }
            }
        }
    }

    @Test
    fun `todos los fixtures appUp validos se decodifican y re-codifican exactamente iguales al fixture JSON`() {
        val url =
            assertNotNull(
                javaClass.getResource("/fixtures/relay"),
                "Missing /fixtures/relay test resources; run scripts/sync-fixtures.sh",
            )
        val files =
            File(url.toURI())
                .listFiles { f -> f.name.startsWith("appUp__") && f.name.endsWith(".valid.json") }
                .orEmpty()
                .sortedBy { it.name }
        assertTrue(files.isNotEmpty())

        for (f in files) {
            val originalJson = RpJson.parseToJsonElement(f.readText())
            val env = RpJson.decodeFromJsonElement(Envelope.serializer(), originalJson)

            val reEncodedBody: JsonElement =
                when (env.t) {
                    MsgType.APP_HELLO -> {
                        RpJson.encodeToJsonElement(AppHello.serializer(), env.body<AppHello>())
                    }

                    MsgType.APP_STATE -> {
                        RpJson.encodeToJsonElement(AppState.serializer(), env.body<AppState>())
                    }

                    MsgType.AGENT_SUBSCRIBE -> {
                        RpJson.encodeToJsonElement(AgentSubscribe.serializer(), env.body<AgentSubscribe>())
                    }

                    MsgType.AGENT_HISTORY_OLDER -> {
                        RpJson.encodeToJsonElement(AgentHistoryOlder.serializer(), env.body<AgentHistoryOlder>())
                    }

                    MsgType.AGENT_UNSUBSCRIBE, MsgType.AGENT_ABORT, MsgType.AGENT_FORGET, MsgType.AGENT_CLOSE, MsgType.AGENT_PURGE -> {
                        RpJson.encodeToJsonElement(AgentRef.serializer(), env.body<AgentRef>())
                    }

                    MsgType.AGENT_ARCHIVED -> {
                        RpJson.encodeToJsonElement(AgentArchivedRequest.serializer(), env.body<AgentArchivedRequest>())
                    }

                    MsgType.HOST_GIT_DIFF -> {
                        RpJson.encodeToJsonElement(HostGitDiff.serializer(), env.body<HostGitDiff>())
                    }

                    MsgType.HOST_GIT_DISCARD -> {
                        RpJson.encodeToJsonElement(HostGitDiscard.serializer(), env.body<HostGitDiscard>())
                    }

                    MsgType.HOST_FILE_EXPORT -> {
                        RpJson.encodeToJsonElement(HostFileExport.serializer(), env.body<HostFileExport>())
                    }

                    MsgType.HOST_FILES_LIST -> {
                        RpJson.encodeToJsonElement(HostFilesList.serializer(), env.body<HostFilesList>())
                    }

                    MsgType.HOST_FILE_READ -> {
                        RpJson.encodeToJsonElement(HostFileRead.serializer(), env.body<HostFileRead>())
                    }

                    MsgType.HOST_TERM_SNAPSHOT -> {
                        RpJson.encodeToJsonElement(HostTermSnapshot.serializer(), env.body<HostTermSnapshot>())
                    }

                    MsgType.HOST_TERM_INPUT -> {
                        RpJson.encodeToJsonElement(HostTermInput.serializer(), env.body<HostTermInput>())
                    }

                    MsgType.HOST_PREVIEW_OPEN -> {
                        RpJson.encodeToJsonElement(HostPreviewOpen.serializer(), env.body<HostPreviewOpen>())
                    }

                    MsgType.HOST_WORKTREE_REMOVE -> {
                        RpJson.encodeToJsonElement(HostWorktreeRemove.serializer(), env.body<HostWorktreeRemove>())
                    }

                    MsgType.HOST_MEMORY_QUERY -> {
                        RpJson.encodeToJsonElement(HostMemoryQuery.serializer(), env.body<HostMemoryQuery>())
                    }

                    MsgType.HOST_GENTLE_SESSIONS -> {
                        RpJson.encodeToJsonElement(
                            HostGentleSessionsRequest.serializer(),
                            env.body<HostGentleSessionsRequest>(),
                        )
                    }

                    MsgType.HOST_GENTLE_BOTS -> {
                        RpJson.encodeToJsonElement(HostGentleBotsRequest.serializer(), env.body<HostGentleBotsRequest>())
                    }

                    MsgType.HOST_AGY_CATALOG -> {
                        RpJson.encodeToJsonElement(HostAgyCatalogRequest.serializer(), env.body<HostAgyCatalogRequest>())
                    }

                    MsgType.HOST_AGY_ARTIFACTS -> {
                        RpJson.encodeToJsonElement(HostAgyArtifactsRequest.serializer(), env.body<HostAgyArtifactsRequest>())
                    }

                    MsgType.USER_MESSAGE -> {
                        RpJson.encodeToJsonElement(UserMessage.serializer(), env.body<UserMessage>())
                    }

                    MsgType.AGENT_CONTROL -> {
                        RpJson.encodeToJsonElement(AgentControlRequest.serializer(), env.body<AgentControlRequest>())
                    }

                    MsgType.PROMPT_ANSWER -> {
                        RpJson.encodeToJsonElement(PromptAnswerRequest.serializer(), env.body<PromptAnswerRequest>())
                    }

                    MsgType.PUSH_ACK -> {
                        RpJson.encodeToJsonElement(PushAck.serializer(), env.body<PushAck>())
                    }

                    MsgType.HOST_LIST_DIRS -> {
                        RpJson.encodeToJsonElement(HostListDirs.serializer(), env.body<HostListDirs>())
                    }

                    MsgType.HOST_HERDR_LAYOUT -> {
                        RpJson.encodeToJsonElement(HostMachineRef.serializer(), env.body<HostMachineRef>())
                    }

                    MsgType.HOST_SPAWN -> {
                        RpJson.encodeToJsonElement(HostSpawn.serializer(), env.body<HostSpawn>())
                    }

                    MsgType.HOST_KILL -> {
                        RpJson.encodeToJsonElement(HostKill.serializer(), env.body<HostKill>())
                    }

                    MsgType.MESH_SUBSCRIBE -> {
                        RpJson.encodeToJsonElement(MeshSubscribe.serializer(), env.body<MeshSubscribe>())
                    }

                    MsgType.MESH_UNSUBSCRIBE -> {
                        RpJson.encodeToJsonElement(MeshUnsubscribe.serializer(), env.body<MeshUnsubscribe>())
                    }

                    else -> {
                        error("Tipo appUp no manejado: ${env.t} en ${f.name}")
                    }
                }

            val expectedBody = canonical((originalJson as JsonObject)["d"])
            val actualBody = canonical(reEncodedBody)
            if (env.t == MsgType.USER_MESSAGE && expectedBody is JsonObject && actualBody is JsonObject) {
                val userMsgDefaults =
                    mapOf(
                        "attachments" to JsonArray(emptyList()),
                        "delivery" to kotlinx.serialization.json.JsonPrimitive(Delivery.AUTO),
                        "method" to kotlinx.serialization.json.JsonPrimitive(DeliveryMethod.AUTO),
                        "asCommand" to kotlinx.serialization.json.JsonPrimitive(false),
                    )
                for ((k, v) in expectedBody) {
                    assertEquals(v, actualBody[k], "Key '$k' in ${f.name} must match fixture")
                }
                for ((k, v) in actualBody) {
                    if (k !in expectedBody) {
                        assertEquals(
                            userMsgDefaults[k],
                            v,
                            "Extra re-encoded key '$k' in ${f.name} must equal canonical default",
                        )
                    }
                }
            } else {
                assertEquals(
                    expectedBody,
                    actualBody,
                    "El cuerpo re-codificado de ${f.name} debe coincidir exactamente con el fixture original",
                )
            }
        }
    }

    @Test
    fun `app welcome`() {
        val env = Envelope.parse(fixture("app.welcome.json"))
        assertEquals(MsgType.APP_WELCOME, env.t)
        val w = env.body<AppWelcome>()
        assertEquals(2, w.machines.size)
        assertEquals("work", w.machines[1].context)
        assertEquals("#1565C0", w.machines[1].color)
        val a = w.agents.single()
        assertEquals("waiting_input", a.status)
        assertEquals("p3", a.herdr?.paneId)
        assertEquals("auto", a.gentleMode)
        assertEquals("claude-sonnet", a.model?.label)
        val p = w.openPrompts.single()
        assertEquals(PromptCategory.PERMISSION, p.category)
        assertEquals("high", p.danger)
        assertEquals("bash", p.tool?.name)
        assertEquals(3, p.options.size)
        assertNull(p.placeholder)
    }

    @Test
    fun `questionnaire`() {
        val p = Envelope.parse(fixture("prompt.questionnaire.json")).body<Prompt>()
        assertEquals(PromptKind.QUESTIONNAIRE, p.kind)
        val qs = checkNotNull(p.questions)
        assertEquals(2, qs.size)
        assertTrue(qs[1].multiSelect)
        assertEquals("# SQLite\nsimple", qs[0].options[0].preview)
        assertTrue(p.source!!.subagent)
        assertEquals(1760349999000, p.expiresAt)
    }

    @Test
    fun `host file export result fixture decodes cleanly`() {
        val raw =
            FixturesTest::class.java
                .getResourceAsStream("/fixtures/relay/appDown__host.file_export.result__basico.valid.json")
                ?.bufferedReader()
                ?.readText()
                ?: error("Missing host.file_export.result fixture")
        val env = Envelope.parse(raw)
        assertEquals(MsgType.HOST_FILE_EXPORT_RESULT, env.t)
        val result = env.body<HostFileExportResult>()
        assertEquals("01JA00000000000000000000B1", result.blobId)
        assertEquals("report.pdf", result.name)
        assertEquals("application/pdf", result.mime)
        assertEquals(4096L, result.size)
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", result.sha256)
    }

    @Test
    fun `history`() {
        val h = Envelope.parse(fixture("agent.history.json")).body<AgentHistory>()
        assertEquals(3, h.entries.size)
        assertEquals(EntryKind.TOOL_RESULT, h.entries[2].kind)
        assertEquals(4, h.liveFromSeq)
        assertEquals(4, h.events.single().seq)
    }

    @Test
    fun `ack y push`() {
        val ack = Envelope.parse(fixture("user.message.ack.json")).body<UserMessageAck>()
        assertEquals("typed", ack.disposition)
        assertEquals("interactive", ack.method)
        assertNull(ack.error)
        assertFalse(ack.isFailure)
        val n = Envelope.parse(fixture("push.notify.json")).body<PushNotify>()
        assertEquals(PushKind.PROMPT, n.k)
        val body = RpJson.decodeFromJsonElement(PushPromptBody.serializer(), n.body)
        assertEquals("api-gateway", body.agentLabel)
        assertEquals(2, body.options.size)
    }

    @Test
    fun `envelope roundtrip omite nulos`() {
        val msg = UserMessage(agentId = "m:s", clientMsgId = Ulid.new(), text = TextOrSealed.Clear("hola"))
        val env = Envelope.of(MsgType.USER_MESSAGE, msg, id = Ulid.new())
        val json = env.encode()
        assertTrue(""""v":1""" in json)
        assertFalse("null" in json)
        val back = Envelope.parse(json).body<UserMessage>()
        assertEquals(msg, back)
    }

    @Test
    fun `answer serializa solo el campo usado`() {
        assertEquals("""{"optionIds":["1"]}""", RpJson.encodeToString(Answer.serializer(), Answer.option("1")))
        assertEquals("""{"confirmed":true}""", RpJson.encodeToString(Answer.serializer(), Answer.confirm(true)))
        assertEquals("""{"cancelled":true}""", RpJson.encodeToString(Answer.serializer(), Answer.Cancelled))
        val q = Answer.questionnaire(listOf(QuestionAnswer(0, optionIds = listOf("1")), QuestionAnswer(1, text = "x")))
        assertEquals(
            """{"answers":[{"questionIndex":0,"optionIds":["1"]},{"questionIndex":1,"text":"x"}]}""",
            RpJson.encodeToString(Answer.serializer(), q),
        )
    }

    @Test
    fun `parseOrNull tolera basura y campos desconocidos`() {
        assertNull(Envelope.parseOrNull("no es json"))
        val env = assertNotNull(Envelope.parseOrNull("""{"t":"x","extra":1}"""))
        assertEquals(1, env.v)
        assertTrue(env.d is JsonObject)
    }

    @Test
    fun `ulid valido y ordenable`() {
        val a = Ulid.new(1_000_000)
        val b = Ulid.new(2_000_000)
        assertTrue(Ulid.isValid(a))
        assertTrue(a < b)
    }

    @Test
    fun `codigos de cierre fatales`() {
        assertTrue(CloseCodes.isFatal(4001))
        assertTrue(CloseCodes.isFatal(4002))
        assertFalse(CloseCodes.isFatal(1012))
        assertFalse(CloseCodes.isFatal(4003))
    }

    @Test
    fun `events stream es un array`() {
        val arr = RpJson.parseToJsonElement(fixture("events.stream.json"))
        assertTrue(arr is JsonArray)
        arr.forEach { e -> RpJson.decodeFromJsonElement(AgentEvent.serializer(), e) }
        check(arr[0].jsonObject.containsKey("e"))
    }

    @Test
    fun `AppWelcome y AgentHistory descartan elementos corruptos y aceptan seq decimales`() {
        val welcomeJson =
            """
            {
                "machines": [
                    {"machineId": "m1", "name": "DevBox", "online": true},
                    {"invalid": true}
                ],
                "agents": [
                    {"agentId": "a1", "machineId": "m1", "name": "Agent 1"},
                    {"badAgent": 123}
                ],
                "openPrompts": [
                    {"promptId": "p1", "agentId": "a1", "title": "Confirm?"},
                    {"missingPromptId": "nope"}
                ]
            }
            """.trimIndent()
        val welcome = RpJson.decodeFromString(AppWelcome.serializer(), welcomeJson)
        assertEquals(1, welcome.machines.size)
        assertEquals("m1", welcome.machines.single().machineId)
        assertEquals(1, welcome.agents.size)
        assertEquals("a1", welcome.agents.single().agentId)
        assertEquals(1, welcome.openPrompts.size)
        assertEquals("p1", welcome.openPrompts.single().promptId)

        val historyJson =
            """
            {
                "agentId": "a1",
                "epoch": "E1",
                "liveFromSeq": 12.0,
                "entries": [
                    {"eid": "e1", "kind": "user", "at": 100.4},
                    {"missingEid": true}
                ],
                "events": [
                    {"agentId": "a1", "seq": 11.0, "e": {"type": "agent_start"}},
                    {"agentId": "a1", "seq": "not-a-number", "e": {"type": "agent_settled"}}
                ]
            }
            """.trimIndent()
        val history = RpJson.decodeFromString(AgentHistory.serializer(), historyJson)
        assertEquals(12L, history.liveFromSeq)
        assertEquals(1, history.entries.size)
        assertEquals(100L, history.entries.single().at)
        assertEquals(1, history.events.size)
        assertEquals(11L, history.events.single().seq)
    }

    @Test
    fun `NotifyPrefs serializa criticalAlways en nivel superior`() {
        val prefs =
            NotifyPrefs(
                categories = mapOf("permission" to true, "error" to false),
                criticalAlways = true,
            )
        val encoded = RpJson.encodeToString(NotifyPrefs.serializer(), prefs)
        assertTrue(""""criticalAlways":true""" in encoded, "Expected top-level criticalAlways in $encoded")
        val decoded = RpJson.decodeFromString(NotifyPrefs.serializer(), encoded)
        assertEquals(prefs, decoded)
    }

    @Test
    fun `PushErrorBody PushKind TEST y flag redacted decodifican correctamente`() {
        assertEquals("test", PushKind.TEST)

        val err =
            RpJson.decodeFromString(
                PushErrorBody.serializer(),
                """{"agentId":"m1:a1","agentLabel":"api","detail":"rate limit exceeded","redacted":true}""",
            )
        assertEquals("m1:a1", err.agentId)
        assertEquals("rate limit exceeded", err.detail)
        assertTrue(err.redacted)

        val prompt =
            RpJson.decodeFromString(
                PushPromptBody.serializer(),
                """{"promptId":"p1","agentId":"m1:a1","redacted":true}""",
            )
        assertTrue(prompt.redacted)

        val settled =
            RpJson.decodeFromString(
                PushSettledBody.serializer(),
                """{"agentId":"m1:a1","redacted":true}""",
            )
        assertTrue(settled.redacted)
    }

    @Test
    fun `Prompt decodifica createdAt y openedAt en openedAt`() {
        val fromCreatedAt =
            RpJson.decodeFromString(
                Prompt.serializer(),
                """{"promptId":"p1","agentId":"a1","createdAt":1760342400000}""",
            )
        assertEquals(1760342400000L, fromCreatedAt.openedAt)

        val fromOpenedAt =
            RpJson.decodeFromString(
                Prompt.serializer(),
                """{"promptId":"p2","agentId":"a1","openedAt":1760342500000}""",
            )
        assertEquals(1760342500000L, fromOpenedAt.openedAt)

        val relayFixture = Envelope.parse(fixture("relay/appDown__prompt.opened__basico.valid.json")).body<Prompt>()
        assertEquals(1760342400000L, relayFixture.openedAt)
    }

    @Test
    fun `triage agent summary, sealed prompt context, earlier history, and unlimited quota fixtures decode all fields`() {
        val triage = Envelope.parse(fixture("relay/appDown__agents.update__triage.valid.json")).body<AgentsUpdate>()
        val agent = triage.upsert.single()
        assertEquals("SQLITE_CONSTRAINT: UNIQUE constraint failed", agent.lastError)
        assertEquals(42L, agent.lastSeq)
        assertEquals(38L, agent.lastDoneSeq)
        assertEquals(2, agent.subagentSummaries.size)
        assertEquals("verifier", agent.subagentSummaries[0].agent)
        assertEquals("running", agent.subagentSummaries[0].status)
        assertEquals("explorer", agent.subagentSummaries[1].agent)
        assertEquals(1760342200000L, agent.subagentSummaries[1].endedAt)

        val sealedPrompt = Envelope.parse(fixture("relay/appDown__prompt.opened__sealed-context.valid.json")).body<PromptOpen>()
        assertTrue(sealedPrompt.title is TextOrSealed.Sealed)
        val ctx = assertNotNull(sealedPrompt.context)
        assertTrue(ctx.happening is TextOrSealed.Sealed)
        assertTrue(ctx.risk is TextOrSealed.Sealed)
        assertNull(ctx.recommendation)
        assertTrue(ctx.hasSealedFields())
        assertFalse(ctx.hasClearContent())

        val earlierPage = Envelope.parse(fixture("relay/appDown__agent.history.page__earlier-history.valid.json")).body<AgentHistoryPage>()
        assertFalse(earlierPage.hasMoreOlder)
        assertTrue(earlierPage.hasEarlierHistory)
        assertEquals("entry-0000", earlierPage.historyBefore)

        val olderReq = Envelope.parse(fixture("relay/appUp__agent.history.older__before-cursor.valid.json")).body<AgentHistoryOlder>()
        assertEquals("entry-0001", olderReq.beforeCursor)
        assertEquals(50, olderReq.limit)

        val quotasJson = RpJson.parseToJsonElement(fixture("relay/hostUp__host.quotas__unlimited.valid.json"))
        val quotasEnv = RpJson.decodeFromJsonElement(Envelope.serializer(), quotasJson)
        val quotasArr = (quotasEnv.d as JsonObject)["quotas"] as JsonArray
        val quota = RpJson.decodeFromJsonElement(MachineQuota.serializer(), quotasArr.single())
        assertTrue(quota.windows.single().unlimited)

        // Omitted usedPercent when unlimited=true defaults cleanly to 0.0
        val omittedUsed =
            RpJson.decodeFromString(
                QuotaWindow.serializer(),
                """{"id":"5h","unlimited":true}""",
            )
        assertTrue(omittedUsed.unlimited)
        assertEquals(0.0, omittedUsed.usedPercent)
    }

    @Test
    fun `negative invalid fixtures reject bad AGY effort, mode, progress bounds, and swarm subagent`() {
        val badProgressEnv = Envelope.parse(fixture("relay/appDown__agents.update__progress-invalido.invalid.json"))
        val badProgressAgentJson = (badProgressEnv.d as JsonObject)["upsert"]!!.jsonArray.single()
        assertFailsWith<IllegalArgumentException> {
            RpJson.decodeFromJsonElement(AgentSummary.serializer(), badProgressAgentJson)
        }
        assertTrue(badProgressEnv.body<AgentsUpdate>().upsert.isEmpty())

        val badSwarmEnv = Envelope.parse(fixture("relay/appDown__mesh.snapshot__subagent-swarm-invalido.invalid.json"))
        val badSubagentJson =
            (badSwarmEnv.d as JsonObject)["nodes"]!!
                .jsonArray
                .single()
                .jsonObject["subagents"]!!
                .jsonArray
                .single()
        assertFailsWith<SerializationException> {
            RpJson.decodeFromJsonElement(MeshSubagent.serializer(), badSubagentJson)
        }
        assertTrue(badSwarmEnv.body<MeshSnapshot>().nodes.single().subagents.isEmpty())

        assertFailsWith<IllegalArgumentException> {
            Envelope.parse(fixture("relay/appUp__agent.control__agy-bad-effort.invalid.json")).body<AgentControlRequest>()
        }
        assertFailsWith<IllegalArgumentException> {
            Envelope.parse(fixture("relay/appUp__agent.control__agy-bad-mode.invalid.json")).body<AgentControlRequest>()
        }
        assertFailsWith<IllegalArgumentException> {
            Envelope.parse(fixture("relay/appUp__host.spawn__agy-effort-invalido.invalid.json")).body<HostSpawn>()
        }
        assertFailsWith<IllegalArgumentException> {
            Envelope.parse(fixture("relay/appUp__host.spawn__agy-mode-invalido.invalid.json")).body<HostSpawn>()
        }
        assertFailsWith<IllegalArgumentException> {
            Envelope.parse(fixture("relay/up__agent.control.result__agy-bad-mode.invalid.json")).body<AgentControlResult>()
        }
        assertFailsWith<SerializationException> {
            Envelope.parse(fixture("relay/appDown__prompt.opened__leaked-push.invalid.json")).body<Prompt>()
        }
        assertFailsWith<SerializationException> {
            Envelope.parse(fixture("relay/appDown__prompt.opened__leaked-sealed-views.invalid.json")).body<Prompt>()
        }
        assertFailsWith<IllegalArgumentException> {
            Envelope.parse(fixture("relay/up__agent.control.result__profile-save-bad-status.invalid.json")).body<AgentControlResult>()
        }
        val badPortEnv = Envelope.parse(fixture("relay/appDown__agents.update__dev_ports-invalido.invalid.json"))
        val badPortAgentJson = (badPortEnv.d as JsonObject)["upsert"]!!.jsonArray.single()
        assertFailsWith<IllegalArgumentException> {
            RpJson.decodeFromJsonElement(AgentSummary.serializer(), badPortAgentJson)
        }
        assertTrue(badPortEnv.body<AgentsUpdate>().upsert.isEmpty())

        // Verify synced push-vector.json against JVM PushCrypto
        val pushVector = RpJson.parseToJsonElement(fixture("relay/push-vector.json")).jsonObject
        val decrypted =
            PushCrypto.decrypt(
                pushKeyB64 = pushVector["key"]!!.let { (it as kotlinx.serialization.json.JsonPrimitive).content },
                nonceB64 = pushVector["nonce"]!!.let { (it as kotlinx.serialization.json.JsonPrimitive).content },
                cipherB64 = pushVector["ciphertext"]!!.let { (it as kotlinx.serialization.json.JsonPrimitive).content },
            )
        assertEquals(
            pushVector["plaintext"]!!.let { (it as kotlinx.serialization.json.JsonPrimitive).content },
            decrypted,
        )
    }

    @Test
    fun `new canonical wire fields, lenient TodoItem id, and error or close codes decode cleanly`() {
        val welcome =
            RpJson.decodeFromString(
                AppWelcome.serializer(),
                """
                {
                    "relayId": "rel-1",
                    "relayName": "Home Relay",
                    "serverTime": 1760342400000.0,
                    "caps": ["enc1"],
                    "machines": [{"machineId": "m1", "name": "Dev", "relayId": "rel-1"}],
                    "agents": [{"agentId": "m1:a1", "machineId": "m1", "kind": "agy"}]
                }
                """.trimIndent(),
            )
        assertEquals("rel-1", welcome.relayId)
        assertEquals("Home Relay", welcome.relayName)
        assertEquals(1760342400000L, welcome.serverTime)
        assertEquals(listOf("enc1"), welcome.caps)
        assertEquals("rel-1", welcome.machines.single().relayId)
        assertEquals("agy", welcome.agents.single().kind)

        val pair =
            RpJson.decodeFromString(
                PairDeviceResponse.serializer(),
                """{"deviceId":"d1","deviceToken":"t1","pushKey":"k1","relayName":"R","relayId":"rel-1"}""",
            )
        assertEquals("rel-1", pair.relayId)

        val subagent =
            RpJson.decodeFromString(
                MeshSubagent.serializer(),
                """{"taskId":"t1","agent":"worker","status":"running","swarmRole":"executor","workflowPhase":"implement"}""",
            )
        assertEquals("executor", subagent.swarmRole)
        assertEquals("implement", subagent.workflowPhase)

        val conv =
            RpJson.decodeFromString(
                MeshConversationResponse.serializer(),
                """{"items":[],"nextBefore":1234,"nextBeforeCommId":"comm-99"}""",
            )
        assertEquals("comm-99", conv.nextBeforeCommId)

        val numericTodo = RpJson.decodeFromString(TodoItem.serializer(), """{"id":1,"title":"A"}""")
        val stringTodo = RpJson.decodeFromString(TodoItem.serializer(), """{"id":"task-2","title":"B"}""")
        assertEquals("1", numericTodo.id)
        assertEquals("task-2", stringTodo.id)
        assertEquals("7", TodoItem(id = 7, title = "Compat").id)

        assertEquals("agent_timeout", ErrorCodes.AGENT_TIMEOUT)
        assertEquals("host_offline", ErrorCodes.HOST_OFFLINE)
        assertEquals("timeout", ErrorCodes.TIMEOUT)
        assertEquals(1000, CloseCodes.NORMAL)
        assertEquals(1013, CloseCodes.TRY_AGAIN_LATER)
        assertFalse(CloseCodes.isFatal(CloseCodes.NORMAL))
        assertFalse(CloseCodes.isFatal(CloseCodes.TRY_AGAIN_LATER))
    }
}
