package dev.j3pf.rp.data.db

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import dev.j3pf.rp.data.ports.HeldDraftRecord
import dev.j3pf.rp.data.secure.InMemorySecretKeyValueBacking
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ForjaT43DbHardeningTest {
    private lateinit var db: RpDatabase

    @BeforeTest
    fun setUp() {
        db =
            Room
                .inMemoryDatabaseBuilder<RpDatabase>()
                .setDriver(BundledSQLiteDriver())
                .build()
    }

    @AfterTest
    fun tearDown() {
        db.close()
    }

    private fun prompt(
        id: String,
        relayId: String = "r1",
        state: String = PromptState.OPEN,
        openedAt: Long = 0L,
        resolvedBy: String? = null,
        resolvedAt: Long? = null,
    ) = PromptEntity(
        relayId = relayId,
        promptId = id,
        agentId = "a1",
        json = """{"promptId":"$id","agentId":"a1","kind":"confirm"}""",
        state = state,
        dangerRank = 1,
        openedAt = openedAt,
        resolvedBy = resolvedBy,
        resolvedAt = resolvedAt,
    )

    private fun chatRecord(
        relayId: String = "r1",
        agentId: String = "a1",
        kind: String,
        epoch: String? = "e1",
        seq: Long,
    ) = ChatRecordEntity(
        relayId = relayId,
        agentId = agentId,
        kind = kind,
        epoch = epoch,
        seq = seq,
        json = """{"seq":$seq}""",
    )

    @Test
    fun dedupFirstSeenDeletesExpiredKeyEvenWhenPeriodicPurgeIsSkipped() =
        runTest {
            val dao = db.dedup()
            val t0 = 10_000_000L
            assertTrue(dao.firstSeen("k1", t0))

            // Trigger global purge 1 minute before k1 expires so lastPurgeAt is fresh.
            val tAlmost = t0 + DEDUP_WINDOW_MS - 60_000L
            assertTrue(dao.firstSeen("k2", tAlmost))

            // 2 minutes later, k1 is expired (> 24h old), yet periodic purge is skipped (< 1h since tAlmost).
            val tExpired = t0 + DEDUP_WINDOW_MS + 60_000L
            assertTrue(
                dao.firstSeen("k1", tExpired),
                "Expired dedup key must be evicted before INSERT OR IGNORE even between periodic global purges",
            )
            // Immediately after re-inserting at tExpired, duplicate must be suppressed again.
            assertFalse(dao.firstSeen("k1", tExpired + 1_000L))
        }

    @Test
    fun promptDaoFutureResolvedAtCannotLockOutReopenOrRecentlyResolved() =
        runTest {
            val dao = db.prompts()
            val now = 1_000_000L
            // Simulate NTP backward jump: row was marked resolved with a timestamp 1 hour in the future.
            dao.upsert(
                listOf(
                    prompt(
                        id = "p-skew",
                        state = PromptState.RESOLVED,
                        openedAt = now,
                        resolvedBy = "user",
                        resolvedAt = now + 3_600_000L,
                    ),
                ),
            )

            assertFalse(
                dao.recentlyResolved("r1", "p-skew", now = now),
                "Future resolvedAt > now must not lock promptId out via recentlyResolved",
            )

            dao.upsertOpen("r1", listOf(prompt("p-skew", openedAt = now)), now = now)
            assertEquals(
                PromptState.OPEN,
                dao.get("r1", "p-skew")?.state,
                "Future resolvedAt > now must not suppress upsertOpen",
            )
        }

    @Test
    fun chatDaoReplaceHistoryTrimsWhenOnlyEntryRowsAreInserted() =
        runTest {
            val dao = db.chat()
            val entries = (1..10).map { chatRecord(kind = RecordKind.ENTRY, seq = it.toLong()) }
            dao.replaceHistory(
                relayId = "r1",
                agentId = "a1",
                epoch = "e1",
                epochChanged = true,
                entryRows = entries,
                liveFromSeq = null,
                eventRows = emptyList(),
                keep = 4,
            )
            val remaining = dao.records("r1", "a1")
            assertEquals(4, remaining.size)
            assertEquals(listOf(7L, 8L, 9L, 10L), remaining.map { it.seq })
        }

    @Test
    fun persistenceStoresEnforceTextSizeAndPerAgentCaps() =
        runTest {
            val huge = "x".repeat(80_000)
            val backing = InMemorySecretKeyValueBacking()

            val roomDrafts = RoomDraftStore(db.agentDrafts())
            val kvDrafts = KeyValueDraftStore(backing)
            roomDrafts.put("r1", "a1", huge, 1L)
            kvDrafts.put("r1", "a1", huge, 1L)
            assertEquals(65_536, roomDrafts.get("r1", "a1")!!.text.length)
            assertEquals(65_536, kvDrafts.get("r1", "a1")!!.text.length)

            val roomHeld = RoomHeldDraftStore(db.heldDrafts())
            val kvHeld = KeyValueHeldDraftStore(backing)
            for (i in 1..40) {
                val rec =
                    HeldDraftRecord(
                        relayId = "r1",
                        agentId = "a1",
                        clientMsgId = "cm-$i",
                        text = if (i == 40) huge else "msg-$i",
                        baselineUserMsgCount = 0,
                        createdAt = i.toLong(),
                        lost = false,
                    )
                roomHeld.put(rec)
                kvHeld.put(rec)
            }
            val roomHeldList = roomHeld.list("r1", "a1")
            val kvHeldList = kvHeld.list("r1", "a1")
            assertEquals(32, roomHeldList.size)
            assertEquals(32, kvHeldList.size)
            assertEquals(65_536, roomHeldList.last().text.length)
            assertEquals(65_536, kvHeldList.last().text.length)
            assertEquals("cm-9", roomHeldList.first().clientMsgId)
            assertEquals("cm-9", kvHeldList.first().clientMsgId)

            val roomQueue = RoomChatQueueStore(db.agentQueuedMessages())
            val kvQueue = KeyValueChatQueueStore(backing)
            val oversizedQueue = (1..60).map { if (it == 1) huge else "q-$it" }
            roomQueue.replace("r1", "a1", oversizedQueue, 100L)
            kvQueue.replace("r1", "a1", oversizedQueue, 100L)
            val roomQueueList = roomQueue.list("r1", "a1")
            val kvQueueList = kvQueue.list("r1", "a1")
            assertEquals(50, roomQueueList.size)
            assertEquals(50, kvQueueList.size)
            assertEquals(65_536, roomQueueList.first().length)
            assertEquals(65_536, kvQueueList.first().length)
            assertEquals("q-50", roomQueueList.last())
            assertEquals("q-50", kvQueueList.last())

            // Surrogate pair straddling MAX_PERSISTED_TEXT_CHARS must not leave a lone high surrogate.
            val emoji = "\uD83D\uDE80"
            val straddling = "a".repeat(MAX_PERSISTED_TEXT_CHARS - 1) + emoji
            val bounded = boundPersistedText(straddling)
            assertEquals(MAX_PERSISTED_TEXT_CHARS - 1, bounded.length)
            assertFalse(bounded.last().isHighSurrogate())
        }

    @Test
    fun clearAllWipesRowsAcrossMultipleRelaysUnconditionally() =
        runTest {
            db.machines().upsert(listOf(machine("m1", "r1"), machine("m2", "r2")))
            db.agents().upsert(listOf(agent("a1", "r1"), agent("a2", "r2")))
            db.prompts().upsert(listOf(prompt("p1", "r1"), prompt("p2", "r2")))
            db.chat().insert(
                listOf(
                    chatRecord(relayId = "r1", kind = RecordKind.EVENT, seq = 1L),
                    chatRecord(relayId = "r2", kind = RecordKind.EVENT, seq = 1L),
                ),
            )

            db.machines().clearAll()
            db.agents().clearAll()
            db.prompts().clearAll()
            db.chat().clearAll()

            assertTrue(db.machines().all("r1").isEmpty())
            assertTrue(db.machines().all("r2").isEmpty())
            assertNull(db.agents().get("r1", "a1"))
            assertNull(db.agents().get("r2", "a2"))
            assertNull(db.prompts().get("r1", "p1"))
            assertNull(db.prompts().get("r2", "p2"))
            assertTrue(db.chat().records("r1", "a1").isEmpty())
            assertTrue(db.chat().records("r2", "a1").isEmpty())
        }

    @Test
    fun chunkedInAndNotInOperationsHandleOver1000IdsAndEmptyKeepLists() =
        runTest {
            val count = 1_200
            val machines = (1..count).map { machine("m-$it", "r1") }
            db.machines().upsert(machines)
            db.machines().syncWelcome("r1", items = listOf(machine("m-1", "r1")), keep = listOf("m-1"))
            assertEquals(listOf("m-1"), db.machines().all("r1").map { it.machineId })

            db.machines().upsert(machines)
            db.machines().syncWelcome("r1", items = emptyList(), keep = emptyList())
            assertTrue(db.machines().all("r1").isEmpty())

            val agents = (1..count).map { agent("a-$it", "r1") }
            db.agents().upsert(agents)
            assertEquals(count, db.agents().getByIds("r1", agents.map { it.agentId }).size)
            db.agents().delete("r1", (2..count).map { "a-$it" })
            assertEquals(listOf("a-1"), db.agents().listIds("r1"))
            db.agents().syncWelcome("r1", items = emptyList(), keep = emptyList())
            assertTrue(db.agents().listIds("r1").isEmpty())

            val prompts = (1..count).map { prompt("p-$it", "r1", openedAt = it.toLong()) }
            db.prompts().upsert(prompts)
            db.prompts().resolveMissing("r1", openIds = listOf("p-1"), at = 500L)
            assertEquals(listOf("p-1"), db.prompts().listOpenIds("r1"))
            assertEquals(PromptState.RESOLVED, db.prompts().get("r1", "p-1200")?.state)

            db.prompts().resolveMissing("r1", openIds = emptyList(), at = 600L)
            assertTrue(db.prompts().listOpenIds("r1").isEmpty())
            assertEquals(PromptState.RESOLVED, db.prompts().get("r1", "p-1")?.state)
        }

    @Test
    fun promptDaoPurgeResolvedClampsFutureTimestampsWhenNowIsProvided() =
        runTest {
            val dao = db.prompts()
            val now = 100_000L
            dao.upsert(
                listOf(
                    prompt("p-old", state = PromptState.RESOLVED, resolvedAt = now - 50_000L),
                    prompt("p-fresh", state = PromptState.RESOLVED, resolvedAt = now - 1_000L),
                    prompt("p-future", state = PromptState.RESOLVED, resolvedAt = now + 60_000L),
                    prompt("p-open", state = PromptState.OPEN, openedAt = now),
                ),
            )
            dao.purgeResolved(before = now - 10_000L, now = now)
            assertNull(dao.get("r1", "p-old"))
            assertNull(dao.get("r1", "p-future"))
            assertEquals("p-fresh", dao.get("r1", "p-fresh")?.promptId)
            assertEquals("p-open", dao.get("r1", "p-open")?.promptId)
        }

    @Test
    fun chatDaoRecentAndTrimPreserveEventOverEntryPriorityAndPaginationMeta() =
        runTest {
            val dao = db.chat()
            dao.insert(
                listOf(
                    chatRecord(kind = RecordKind.ENTRY, seq = 1L),
                    chatRecord(kind = RecordKind.ENTRY, seq = 2L),
                    chatRecord(kind = RecordKind.ENTRY, seq = 3L),
                    chatRecord(kind = RecordKind.EVENT, seq = 10L),
                    chatRecord(kind = RecordKind.EVENT, seq = 11L),
                    chatRecord(kind = RecordKind.PAGINATION, seq = 0L),
                ),
            )

            // recent(limit = 3) must take the 2 events + newest entry (seq 3), ordered entry -> event ascending.
            val recent = dao.recent("r1", "a1", limit = 3)
            assertEquals(
                listOf(RecordKind.ENTRY to 3L, RecordKind.EVENT to 10L, RecordKind.EVENT to 11L),
                recent.map { it.kind to it.seq },
            )

            // trim(keep = 3) must retain the exact same 3 rows and keep pagination meta intact.
            dao.trim("r1", "a1", keep = 3)
            assertEquals(
                listOf(RecordKind.ENTRY to 3L, RecordKind.EVENT to 10L, RecordKind.EVENT to 11L),
                dao.records("r1", "a1").map { it.kind to it.seq },
            )
            assertEquals(RecordKind.PAGINATION, dao.paginationMeta("r1", "a1")?.kind)
        }

    @Test
    fun outboxDaoListClientMsgIdsScopesByRelayAndAgent() =
        runTest {
            val dao = db.outbox()
            dao.put(OutboxEntity("c1", "r1", "a1", "{}", createdAt = 1L))
            dao.put(OutboxEntity("c2", "r1", "a1", "{}", createdAt = 2L))
            dao.put(OutboxEntity("c3", "r1", "a2", "{}", createdAt = 3L))
            dao.put(OutboxEntity("c4", "r2", "a1", "{}", createdAt = 4L))

            assertEquals(setOf("c1", "c2"), dao.listClientMsgIds("r1", "a1").toSet())
            assertEquals(listOf("c3"), dao.listClientMsgIds("r1", "a2"))
            assertEquals(listOf("c4"), dao.listClientMsgIds("r2", "a1"))
        }

    private fun machine(
        id: String,
        relayId: String,
    ) = MachineEntity(
        relayId = relayId,
        machineId = id,
        name = id,
        context = "ctx",
        color = "#112233",
        icon = null,
        online = true,
        agentCount = 0,
        openPromptCount = 0,
        hostOnline = true,
        quotasJson = null,
    )

    private fun agent(
        id: String,
        relayId: String,
    ) = AgentEntity(
        relayId = relayId,
        agentId = id,
        machineId = "m1",
        machineName = "machine",
        machineContext = "ctx",
        machineColor = "#112233",
        sessionName = null,
        cwd = "/tmp",
        gitBranch = null,
        model = null,
        status = "idle",
        online = true,
        lastSeenAt = 1L,
        lastMessagePreview = null,
        launcher = null,
        herdrPaneId = null,
        herdrTabId = null,
        herdrWorkspaceId = null,
        gentleMode = null,
        redacted = false,
        spawnedByHost = false,
    )
}
