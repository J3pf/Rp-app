package dev.j3pf.rp.ui.chat

import dev.j3pf.rp.protocol.Delivery
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MessageQueueHelperTest {
    @Test
    fun queuesLocallyOnlyForPlainFollowUpWhileWorking() {
        assertTrue(MessageQueueHelper.shouldQueueLocally(true, Delivery.FOLLOW_UP, "después corré tests", false))
        assertFalse(MessageQueueHelper.shouldQueueLocally(false, Delivery.FOLLOW_UP, "hola", false))
        assertFalse(MessageQueueHelper.shouldQueueLocally(true, Delivery.STEER, "frená", false))
        assertFalse(MessageQueueHelper.shouldQueueLocally(true, Delivery.FOLLOW_UP, "/model", false))
        assertFalse(MessageQueueHelper.shouldQueueLocally(true, Delivery.FOLLOW_UP, "con foto", true))
    }

    @Test
    fun popAndPutAheadOfDraftPreserveOrderAndExistingDraft() {
        val q = MessageQueueHelper.enqueue(MessageQueueHelper.enqueue(emptyList(), "primero"), "segundo")
        val (picked, rest) = MessageQueueHelper.popAt(q, 0)
        assertEquals("primero", picked)
        assertEquals(listOf("segundo"), rest)
        assertEquals("primero", MessageQueueHelper.putAheadOfDraft(picked!!, ""))
        assertEquals("primero\n\nborrador", MessageQueueHelper.putAheadOfDraft(picked, "borrador"))
    }
}
