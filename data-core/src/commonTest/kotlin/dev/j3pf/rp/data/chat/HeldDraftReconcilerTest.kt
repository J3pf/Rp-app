package dev.j3pf.rp.data.chat

import dev.j3pf.rp.chat.UserMsg
import dev.j3pf.rp.data.db.InMemoryAgentSeenStore
import dev.j3pf.rp.data.db.InMemoryHeldDraftStore
import dev.j3pf.rp.data.db.KeyValueAgentSeenStore
import dev.j3pf.rp.data.db.KeyValueChatQueueStore
import dev.j3pf.rp.data.db.KeyValueDraftStore
import dev.j3pf.rp.data.db.KeyValueHeldDraftStore
import dev.j3pf.rp.data.ports.HeldDraftRecord
import dev.j3pf.rp.data.repo.SendResult
import dev.j3pf.rp.data.secure.InMemorySecretKeyValueBacking
import dev.j3pf.rp.protocol.UserMessageAck
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HeldDraftReconcilerTest {
    @Test
    fun syncFailureRemovesHeldRecordAndRestoresTextWithDeliveryFailedNotice() =
        runTest {
            val store = InMemoryHeldDraftStore()
            val reconciler = HeldDraftReconciler(store)

            reconciler.holdBeforeSend(
                relayId = "r1",
                agentId = "m1:a1",
                clientMsgId = "cm-1",
                text = "Deploy staging",
                visibleItems = emptyList(),
                now = 100L,
            )
            assertEquals(1, store.list("r1", "m1:a1").size)

            val res = reconciler.onSendResult("cm-1", SendResult.Failed("network_error"))
            assertEquals(listOf("Deploy staging"), res.restoredTexts)
            assertEquals(HeldDraftNotices.DELIVERY_FAILED, res.notice)
            assertTrue(store.list("r1", "m1:a1").isEmpty())
        }

    @Test
    fun syncDeliveredAcceptedClearsHeldRecordSilently() =
        runTest {
            val store = InMemoryHeldDraftStore()
            val reconciler = HeldDraftReconciler(store)

            reconciler.holdBeforeSend("r1", "m1:a1", "cm-ok", "Run tests", emptyList(), 100L)
            val res =
                reconciler.onSendResult(
                    "cm-ok",
                    SendResult.Delivered(UserMessageAck(clientMsgId = "cm-ok", disposition = "delivered")),
                )
            assertFalse(res.hasRestored)
            assertNull(res.notice)
            assertTrue(store.list("r1", "m1:a1").isEmpty())
        }

    @Test
    fun asyncRejectedAckRemovesHeldRecordAndRestoresDraftWithoutAutoResend() =
        runTest {
            val store = InMemoryHeldDraftStore()
            val reconciler = HeldDraftReconciler(store)

            reconciler.holdBeforeSend("r1", "m1:a1", "cm-rej", "Apply patch", emptyList(), 100L)
            val res = reconciler.onAsyncAck(UserMessageAck(clientMsgId = "cm-rej", disposition = "rejected", error = "agent_busy"))
            assertEquals(listOf("Apply patch"), res.restoredTexts)
            assertEquals(HeldDraftNotices.DELIVERY_FAILED, res.notice)
            assertNull(store.get("cm-rej"))
        }

    @Test
    fun queuedDropReconcilesAgainstPostReconnectSnapshotArrivedVsMissing() =
        runTest {
            val store = InMemoryHeldDraftStore()
            val reconciler = HeldDraftReconciler(store)
            val existingHistory =
                listOf(
                    UserMsg(key = "entry:0", text = "continue", at = 1L),
                    UserMsg(key = "local:optimistic", text = "continue", at = 2L),
                )

            // Baseline counts only server-confirmed user messages (1), ignoring optimistic local: bubble.
            val held = reconciler.holdBeforeSend("r1", "m1:a1", "cm-1", "continue", existingHistory, 100L)
            assertEquals(1, held?.baselineUserMsgCount)

            val queuedRes = reconciler.onSendResult("cm-1", SendResult.Queued)
            assertFalse(queuedRes.hasRestored)
            assertTrue(store.get("cm-1")?.lost == true)

            // Case A: Snapshot after reconnect still has only 1 confirmed "continue" -> restore with unconfirmed notice.
            val missingRes =
                reconciler.reconcileOnHistorySnapshot(
                    relayId = "r1",
                    agentId = "m1:a1",
                    snapshotItems = listOf(UserMsg(key = "entry:0", text = "continue", at = 1L)),
                )
            assertEquals(listOf("continue"), missingRes.restoredTexts)
            assertEquals(HeldDraftNotices.UNCONFIRMED_RESTORED, missingRes.notice)
            assertTrue(store.list("r1", "m1:a1").isEmpty())

            // Case B: Hold again, mark lost via transport drop, snapshot now has 2 confirmed "continue" -> drop silently.
            reconciler.holdBeforeSend(
                relayId = "r1",
                agentId = "m1:a1",
                clientMsgId = "cm-2",
                text = "continue",
                visibleItems = listOf(UserMsg(key = "entry:0", text = "continue", at = 1L)),
                now = 200L,
            )
            reconciler.markTransportDropped("r1", "m1:a1")
            val arrivedRes =
                reconciler.reconcileOnHistorySnapshot(
                    relayId = "r1",
                    agentId = "m1:a1",
                    snapshotItems =
                        listOf(
                            UserMsg(key = "entry:0", text = "continue", at = 1L),
                            UserMsg(key = "ev:12", text = "continue", at = 205L),
                        ),
                )
            assertFalse(arrivedRes.hasRestored)
            assertNull(arrivedRes.notice)
            assertTrue(store.list("r1", "m1:a1").isEmpty())

            // Case C: Still queued in outbox on reconnect -> defer restore instead of causing duplicate send.
            reconciler.holdBeforeSend(
                relayId = "r1",
                agentId = "m1:a1",
                clientMsgId = "cm-3",
                text = "queued msg",
                visibleItems = listOf(UserMsg(key = "entry:0", text = "continue", at = 1L)),
                now = 300L,
            )
            reconciler.onSendResult("cm-3", SendResult.Queued)
            val deferredRes =
                reconciler.reconcileOnHistorySnapshot(
                    relayId = "r1",
                    agentId = "m1:a1",
                    snapshotItems = listOf(UserMsg(key = "entry:0", text = "continue", at = 1L)),
                    pendingOutboxClientMsgIds = setOf("cm-3"),
                )
            assertFalse(deferredRes.hasRestored)
            assertTrue(store.get("cm-3")?.lost == true)

            // Once removed from outbox without appearing in history, next snapshot restores it cleanly.
            val restoredAfterDrop =
                reconciler.reconcileOnHistorySnapshot(
                    relayId = "r1",
                    agentId = "m1:a1",
                    snapshotItems = listOf(UserMsg(key = "entry:0", text = "continue", at = 1L)),
                    pendingOutboxClientMsgIds = emptySet(),
                )
            assertEquals(listOf("queued msg"), restoredAfterDrop.restoredTexts)
            assertEquals(HeldDraftNotices.UNCONFIRMED_RESTORED, restoredAfterDrop.notice)
            assertTrue(store.get("cm-3") == null)
        }

    @Test
    fun prependRestoredToDraftPlacesAheadOfCurrentDraftWithoutDuplication() {
        assertEquals("lost msg", HeldDraftReconciler.prependRestoredToDraft(listOf("lost msg"), ""))
        assertEquals("lost msg\n\nnew draft", HeldDraftReconciler.prependRestoredToDraft(listOf("lost msg"), "new draft"))
        assertEquals(
            "first\n\nsecond\n\ncurrent",
            HeldDraftReconciler.prependRestoredToDraft(listOf("first", "second"), "current"),
        )
        assertEquals("lost msg", HeldDraftReconciler.prependRestoredToDraft(listOf("lost msg"), "lost msg"))
    }

    @Test
    fun keyValuePersistenceStoresSurviveRestartAndClearOnLogout() =
        runTest {
            val backing = InMemorySecretKeyValueBacking()

            val drafts1 = KeyValueDraftStore(backing)
            drafts1.put("r1", "a1", "unsent draft", 10L)

            val held1 = KeyValueHeldDraftStore(backing)
            held1.put(HeldDraftRecord("r1", "a1", "cm1", "in-flight", 2, 20L, lost = false))
            held1.markLost("cm1", true)

            val seen1 = KeyValueAgentSeenStore(backing)
            seen1.markSeen("r1", "a1", lastSeenSeq = 42L, lastSeenDoneSeq = 40L, lastSeenAt = 30L)

            val queues1 = KeyValueChatQueueStore(backing)
            queues1.replace("r1", "a1", listOf("first", "second"), 40L)

            // Simulate app restart with fresh store instances over the same backing.
            val drafts2 = KeyValueDraftStore(backing)
            val held2 = KeyValueHeldDraftStore(backing)
            val seen2 = KeyValueAgentSeenStore(backing)
            val queues2 = KeyValueChatQueueStore(backing)

            assertEquals("unsent draft", drafts2.get("r1", "a1")?.text)
            assertEquals(true, held2.get("cm1")?.lost)
            assertEquals(2, held2.get("cm1")?.baselineUserMsgCount)
            assertEquals(40L, seen2.get("r1", "a1")?.lastSeenDoneSeq)
            assertEquals(listOf("first", "second"), queues2.list("r1", "a1"))
            assertEquals(listOf("first", "second"), queues2.observe("r1", "a1").first())

            // Logout wipe clears every persisted table.
            drafts2.clearAll()
            held2.clearAll()
            seen2.clearAll()
            queues2.clearAll()

            assertNull(KeyValueDraftStore(backing).get("r1", "a1"))
            assertTrue(KeyValueHeldDraftStore(backing).list("r1", "a1").isEmpty())
            assertNull(KeyValueAgentSeenStore(backing).get("r1", "a1"))
            assertTrue(KeyValueChatQueueStore(backing).list("r1", "a1").isEmpty())
        }

    @Test
    fun coldStartupMarkAllLostForRelayMarksOrphanedInFlightDraftsWithoutTouchingOtherRelays() =
        runTest {
            val memStore = InMemoryHeldDraftStore()
            val kvBacking = InMemorySecretKeyValueBacking()
            val kvStore = KeyValueHeldDraftStore(kvBacking)

            for (store in listOf(memStore, kvStore)) {
                val reconciler = HeldDraftReconciler(store)
                reconciler.holdBeforeSend("r1", "m1:a1", "cm-r1-a1", "orphaned 1", emptyList(), 10L)
                reconciler.holdBeforeSend("r1", "m1:a2", "cm-r1-a2", "orphaned 2", emptyList(), 20L)
                reconciler.holdBeforeSend("r2", "m2:a1", "cm-r2-a1", "other relay", emptyList(), 30L)

                assertFalse(store.get("cm-r1-a1")!!.lost)
                assertFalse(store.get("cm-r1-a2")!!.lost)
                assertFalse(store.get("cm-r2-a1")!!.lost)

                reconciler.markAllLostForRelay("r1")
                assertTrue(store.get("cm-r1-a1")!!.lost)
                assertTrue(store.get("cm-r1-a2")!!.lost)
                assertFalse(store.get("cm-r2-a1")!!.lost)

                // Next history snapshot now reconciles the crash-orphaned draft.
                val res = reconciler.reconcileOnHistorySnapshot("r1", "m1:a1", emptyList())
                assertEquals(listOf("orphaned 1"), res.restoredTexts)
                assertEquals(HeldDraftNotices.UNCONFIRMED_RESTORED, res.notice)

                // Global markAllLost() marks remaining relays as well.
                reconciler.markAllLost()
                assertTrue(store.get("cm-r2-a1")!!.lost)
            }

            // KeyValueHeldDraftStore persisted the lost=true transition across restart.
            assertTrue(KeyValueHeldDraftStore(kvBacking).get("cm-r2-a1")!!.lost)
        }

    @Test
    fun agentSeenStoresNeverRegressWatermarksMonotonically() =
        runTest {
            val mem = InMemoryAgentSeenStore()
            val kvBacking = InMemorySecretKeyValueBacking()
            val kv = KeyValueAgentSeenStore(kvBacking)

            for (store in listOf(mem, kv)) {
                store.markSeen("r1", "a1", lastSeenSeq = 100L, lastSeenDoneSeq = 90L, lastSeenAt = 5000L)
                // Out-of-order / stale update with lower values must NOT regress any column.
                store.markSeen("r1", "a1", lastSeenSeq = 40L, lastSeenDoneSeq = 10L, lastSeenAt = 2000L)
                val afterStale = store.get("r1", "a1")!!
                assertEquals(100L, afterStale.lastSeenSeq)
                assertEquals(90L, afterStale.lastSeenDoneSeq)
                assertEquals(5000L, afterStale.lastSeenAt)

                // Mixed update advances only the columns that increased.
                store.markSeen("r1", "a1", lastSeenSeq = 80L, lastSeenDoneSeq = 95L, lastSeenAt = 4000L)
                val afterMixed = store.get("r1", "a1")!!
                assertEquals(100L, afterMixed.lastSeenSeq)
                assertEquals(95L, afterMixed.lastSeenDoneSeq)
                assertEquals(5000L, afterMixed.lastSeenAt)
            }

            val reloaded = KeyValueAgentSeenStore(kvBacking).get("r1", "a1")!!
            assertEquals(100L, reloaded.lastSeenSeq)
            assertEquals(95L, reloaded.lastSeenDoneSeq)
            assertEquals(5000L, reloaded.lastSeenAt)
        }

    @Test
    fun reconcileDefersPendingOutboxIdsBeforeCountMatching() =
        runTest {
            val store = InMemoryHeldDraftStore()
            val reconciler = HeldDraftReconciler(store)

            reconciler.holdBeforeSend("r1", "m1:a1", "cm-pending", "continue", emptyList(), 100L)
            reconciler.onSendResult("cm-pending", SendResult.Queued)

            // Even though confirmedCount (1) > baseline (0), cm-pending is still queued in outbox
            // and MUST NOT be deleted prematurely before outbox flush completes.
            val res =
                reconciler.reconcileOnHistorySnapshot(
                    relayId = "r1",
                    agentId = "m1:a1",
                    snapshotItems = listOf(UserMsg(key = "ev:1", text = "continue", at = 50L)),
                    pendingOutboxClientMsgIds = setOf("cm-pending"),
                )
            assertFalse(res.hasRestored)
            assertTrue(
                store.get("cm-pending") != null,
                "Pending outbox record must not be deleted by count matching while still in outbox",
            )
        }

    @Test
    fun holdBeforeSendExcludesLostRecordsAndReanchorsWhenEarlierDraftFails() =
        runTest {
            val store = InMemoryHeldDraftStore()
            val reconciler = HeldDraftReconciler(store)

            // Part A: An already-lost record must not inflate the baseline of a subsequent send.
            reconciler.holdBeforeSend("r1", "m1:a1", "cm-lost", "ping", emptyList(), 10L)
            reconciler.onSendResult("cm-lost", SendResult.Queued)
            val second = reconciler.holdBeforeSend("r1", "m1:a1", "cm-new", "ping", emptyList(), 20L)
            assertEquals(0, second?.baselineUserMsgCount, "Already-lost records must be excluded from baseline")

            // Part B: Two concurrent in-flight sends with identical text; first fails synchronously,
            // so second must be re-anchored down from 1 to 0.
            store.clearAll()
            reconciler.holdBeforeSend("r1", "m1:a1", "cm-1", "go", emptyList(), 100L)
            val held2 = reconciler.holdBeforeSend("r1", "m1:a1", "cm-2", "go", emptyList(), 110L)
            assertEquals(1, held2?.baselineUserMsgCount)

            val failRes = reconciler.onSendResult("cm-1", SendResult.Failed("network_error"))
            assertEquals(listOf("go"), failRes.restoredTexts)
            assertEquals(
                0,
                store.get("cm-2")?.baselineUserMsgCount,
                "Remaining held draft baseline must re-anchor when an earlier in-flight draft fails",
            )

            // If cm-2 then drops and actually reached server (1 confirmed "go"), it drops silently.
            reconciler.markTransportDropped("r1", "m1:a1")
            val reconcileRes =
                reconciler.reconcileOnHistorySnapshot(
                    relayId = "r1",
                    agentId = "m1:a1",
                    snapshotItems = listOf(UserMsg(key = "ev:9", text = "go", at = 120L)),
                )
            assertFalse(reconcileRes.hasRestored)
            assertNull(store.get("cm-2"))

            // Part C: Async rejected ack also re-anchors subsequent matching held draft baseline.
            reconciler.holdBeforeSend("r1", "m1:a1", "cm-a1", "retry", emptyList(), 200L)
            reconciler.holdBeforeSend("r1", "m1:a1", "cm-a2", "retry", emptyList(), 200L)
            assertEquals(1, store.get("cm-a2")?.baselineUserMsgCount)
            val asyncRej = reconciler.onAsyncAck(UserMessageAck(clientMsgId = "cm-a1", disposition = "rejected"))
            assertEquals(listOf("retry"), asyncRej.restoredTexts)
            assertEquals(0, store.get("cm-a2")?.baselineUserMsgCount)
        }
}
