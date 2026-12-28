package dev.j3pf.rp.ui.shared

import dev.j3pf.rp.data.db.InMemoryAgentSeenStore
import dev.j3pf.rp.data.db.InMemoryHeldDraftStore
import dev.j3pf.rp.data.net.ConnState
import dev.j3pf.rp.data.ports.BiometricAuthResult
import dev.j3pf.rp.data.ports.BiometricAuthorizer
import dev.j3pf.rp.data.secure.EncryptedKeyValueSecretStore
import dev.j3pf.rp.data.secure.InMemorySecretKeyValueBacking
import dev.j3pf.rp.data.secure.Session
import dev.j3pf.rp.protocol.AgentStatus
import dev.j3pf.rp.protocol.AgentSummary
import dev.j3pf.rp.protocol.Answer
import dev.j3pf.rp.protocol.AppWelcome
import dev.j3pf.rp.protocol.Envelope
import dev.j3pf.rp.protocol.MachineSummary
import dev.j3pf.rp.protocol.MsgType
import dev.j3pf.rp.protocol.Prompt
import dev.j3pf.rp.protocol.PromptAnswerResult
import dev.j3pf.rp.protocol.PromptCategory
import dev.j3pf.rp.protocol.PromptKind
import dev.j3pf.rp.protocol.UserMessage
import dev.j3pf.rp.protocol.UserMessageAck
import dev.j3pf.rp.ui.agents.AgentsUiState
import dev.j3pf.rp.ui.chat.isNearOlderHistoryBoundary
import dev.j3pf.rp.ui.chat.shouldTriggerOlderHistoryAfterSettle
import dev.j3pf.rp.ui.nav.NewAgentRoute
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class Phase2TriageControllerTest {
    private fun createController(
        scope: CoroutineScope,
        sentFrames: MutableList<String> = mutableListOf(),
        biometricResult: BiometricAuthResult = BiometricAuthResult.OK,
        agentSeenStore: InMemoryAgentSeenStore = InMemoryAgentSeenStore(),
        heldDraftStore: InMemoryHeldDraftStore = InMemoryHeldDraftStore(),
    ): SharedAppController {
        val secrets = EncryptedKeyValueSecretStore(InMemorySecretKeyValueBacking())
        secrets.save(
            Session(
                relayId = "r1",
                relayUrl = "https://relay.example.com",
                relayName = "Test",
                deviceId = "d1",
                deviceToken = "tok-1",
                pushKey = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA",
            ),
        )
        val conn = MutableStateFlow<ConnState>(ConnState.Connected)
        lateinit var controller: SharedAppController
        controller =
            SharedAppController(
                scope = scope,
                secrets = secrets,
                biometricAuthorizer =
                    object : BiometricAuthorizer {
                        override suspend fun authenticate(reason: String): BiometricAuthResult = biometricResult
                    },
                isSocketConnected = { true },
                sendSocketText = { raw ->
                    sentFrames.add(raw)
                    val parsed = Envelope.parseOrNull(raw)
                    if (parsed?.t == MsgType.PROMPT_ANSWER && parsed.id != null) {
                        controller.wsClient.onText(
                            Envelope.of(MsgType.PROMPT_ANSWER_RESULT, PromptAnswerResult(ok = true), re = parsed.id).encode(),
                        )
                    } else if (parsed?.t == MsgType.USER_MESSAGE && parsed.id != null) {
                        val clientMsgId = parsed.body<UserMessage>().clientMsgId
                        controller.wsClient.onText(
                            Envelope.of(MsgType.USER_MESSAGE_ACK, UserMessageAck(clientMsgId, "sent"), re = parsed.id).encode(),
                        )
                    }
                    true
                },
                connState = conn,
                agentSeenStore = agentSeenStore,
                heldDraftStore = heldDraftStore,
            )
        return controller
    }

    @Test
    fun homeTriageDeferAutoAdvanceAndDoneUnseenClearOnMarkSeen() {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val seenStore = InMemoryAgentSeenStore()
        val sentFrames = mutableListOf<String>()
        val controller = createController(scope, sentFrames = sentFrames, agentSeenStore = seenStore)

        var latest = AgentsUiState()
        val job = scope.launch { controller.agentsUiState.collect { latest = it } }

        val welcome =
            AppWelcome(
                machines = listOf(MachineSummary("m1", "Devbox", online = true, hostOnline = true)),
                agents =
                    listOf(
                        AgentSummary(
                            agentId = "m1:a1",
                            machineId = "m1",
                            machineName = "Devbox",
                            status = AgentStatus.DONE,
                            online = true,
                            lastSeq = 20L,
                            lastDoneSeq = 20L,
                        ),
                        AgentSummary(
                            agentId = "m1:a2",
                            machineId = "m1",
                            machineName = "Devbox",
                            status = AgentStatus.ERROR,
                            online = true,
                            lastError = "Process exited 1",
                        ),
                        AgentSummary(
                            agentId = "m1:a3",
                            machineId = "m1",
                            machineName = "Devbox",
                            status = AgentStatus.WAITING_INPUT,
                            online = true,
                        ),
                    ),
                openPrompts =
                    listOf(
                        Prompt(promptId = "p2", agentId = "m1:a3", kind = PromptKind.CONFIRM, title = "Second", openedAt = 200L),
                        Prompt(promptId = "p1", agentId = "m1:a3", kind = PromptKind.CONFIRM, title = "First", openedAt = 100L),
                    ),
            )
        controller.wsClient.onText(Envelope.of(MsgType.APP_WELCOME, welcome).encode())

        assertEquals(listOf("p1", "p2"), latest.openPrompts.map { it.promptId })
        assertEquals(setOf("m1:a1"), latest.doneUnseenAgentIds)
        assertEquals(1, latest.failedAgents.size)
        assertEquals("Process exited 1", latest.failedAgents.single().errorText)

        // Defer p1 -> p2 becomes head
        controller.deferPrompt("p1")
        assertEquals(listOf("p2", "p1"), latest.openPrompts.map { it.promptId })

        // Answer p2 -> auto-advances to p1
        controller.answerPrompt("p2", Answer.confirm(true))
        assertEquals(listOf("p1"), latest.openPrompts.map { it.promptId })

        // Marking agent seen clears DoneUnseen badge
        controller.markAgentSeen("m1:a1")
        assertTrue(latest.doneUnseenAgentIds.isEmpty())

        var persistedDoneSeq: Long? = null
        scope.launch { persistedDoneSeq = seenStore.get("r1", "m1:a1")?.lastSeenDoneSeq }
        assertEquals(20L, persistedDoneSeq)
        job.cancel()
    }

    @Test
    fun quickSendHonorsAutoModeBiometricGateAndNewSessionPreservesDraft() {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val sentFrames = mutableListOf<String>()
        val blockedController =
            createController(scope, sentFrames = sentFrames, biometricResult = BiometricAuthResult.FAILED)
        blockedController.wsClient.onText(
            Envelope
                .of(
                    MsgType.APP_WELCOME,
                    AppWelcome(
                        machines = listOf(MachineSummary("m1", "Devbox", online = true, hostOnline = true)),
                        agents =
                            listOf(
                                AgentSummary(
                                    agentId = "m1:auto",
                                    machineId = "m1",
                                    online = true,
                                    gentleMode = "auto",
                                ),
                            ),
                    ),
                ).encode(),
        )

        var blockedOutcome: Boolean? = null
        blockedController.sendQuickMessage("m1:auto", "Deploy now") { blockedOutcome = it }
        assertEquals(false, blockedOutcome)
        assertTrue(sentFrames.none { MsgType.USER_MESSAGE in it })

        // Preserving typed draft text when switching to Nueva sesión
        blockedController.openNewAgentWithPrompt("Investigate memory leak")
        assertEquals(NewAgentRoute, blockedController.currentRoute.value)
        assertEquals("Investigate memory leak", blockedController.newAgentForm.value.initialPrompt)

        // Normal send succeeds without chat subscription
        val okFrames = mutableListOf<String>()
        val okController = createController(scope, sentFrames = okFrames, biometricResult = BiometricAuthResult.OK)
        okController.wsClient.onText(
            Envelope
                .of(
                    MsgType.APP_WELCOME,
                    AppWelcome(
                        machines = listOf(MachineSummary("m1", "Devbox", online = true)),
                        agents = listOf(AgentSummary(agentId = "m1:a1", machineId = "m1", online = true)),
                    ),
                ).encode(),
        )

        var okOutcome: Boolean? = null
        okController.sendQuickMessage("m1:a1", "Check build status") { okOutcome = it }
        assertEquals(true, okOutcome)
        assertTrue(okFrames.any { MsgType.USER_MESSAGE in it && "Check build status" in it })
    }

    @Test
    fun permissionPromptOnTriageRefusesWhenBiometricCancelled() {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val sentFrames = mutableListOf<String>()
        val controller = createController(scope, sentFrames = sentFrames, biometricResult = BiometricAuthResult.FAILED)
        var latest = AgentsUiState()
        val job = scope.launch { controller.agentsUiState.collect { latest = it } }

        val permPrompt =
            Prompt(
                promptId = "p-perm",
                agentId = "m1:a1",
                kind = PromptKind.CONFIRM,
                category = PromptCategory.PERMISSION,
                title = "Run rm -rf build",
            )
        controller.wsClient.onText(
            Envelope
                .of(
                    MsgType.APP_WELCOME,
                    AppWelcome(
                        machines = listOf(MachineSummary("m1", "Devbox", online = true)),
                        agents = listOf(AgentSummary(agentId = "m1:a1", machineId = "m1", online = true)),
                        openPrompts = listOf(permPrompt),
                    ),
                ).encode(),
        )

        controller.answerPrompt("p-perm", Answer.confirm(true))
        assertTrue(sentFrames.none { MsgType.PROMPT_ANSWER in it })
        assertEquals(listOf("p-perm"), latest.openPrompts.map { it.promptId })
        job.cancel()
    }

    @Test
    fun earlierHistoryScrollGateBlocksWhileScrollInProgressAndTriggersAfterSettle() {
        assertTrue(isNearOlderHistoryBoundary(lastVisibleIndex = 8, totalItems = 10))
        assertFalse(isNearOlderHistoryBoundary(lastVisibleIndex = 6, totalItems = 10))

        // Mid-fling momentum must not trigger load
        assertFalse(
            shouldTriggerOlderHistoryAfterSettle(
                nearTop = true,
                isScrollInProgress = true,
                isLoading = false,
                totalItems = 10,
                lastLoadedItemCount = -1,
            ),
        )
        // Once settled and near top, trigger is allowed
        assertTrue(
            shouldTriggerOlderHistoryAfterSettle(
                nearTop = true,
                isScrollInProgress = false,
                isLoading = false,
                totalItems = 10,
                lastLoadedItemCount = -1,
            ),
        )
        // Duplicate trigger for same item count is blocked
        assertFalse(
            shouldTriggerOlderHistoryAfterSettle(
                nearTop = true,
                isScrollInProgress = false,
                isLoading = false,
                totalItems = 10,
                lastLoadedItemCount = 10,
            ),
        )
    }
}
