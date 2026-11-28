package dev.j3pf.rp.ui.chat

import dev.j3pf.rp.protocol.AgentSummary
import dev.j3pf.rp.protocol.HerdrInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ChatModelsTest {
    @Test
    fun deliveryChoiceLabels() {
        assertEquals("Automático", DeliveryChoice.AUTO.label)
        assertEquals("Como tecleado 🔒", DeliveryChoice.TYPED.label)
        assertEquals("Mensaje de extensión", DeliveryChoice.EXTENSION.label)
        assertEquals("Comando /…", DeliveryChoice.COMMAND.label)
    }

    @Test
    fun attachmentUploadStateEntries() {
        assertEquals(
            listOf(
                AttachmentUploadState.PREPARING,
                AttachmentUploadState.READY,
                AttachmentUploadState.UPLOADING,
                AttachmentUploadState.DONE,
                AttachmentUploadState.ERROR,
            ),
            AttachmentUploadState.entries,
        )
    }

    @Test
    fun infoDialogRowsLabelsRexAndHerdrAgents() {
        val rexAgent =
            AgentSummary(
                agentId = "m1:rex:pane-block:b1",
                machineId = "m1",
                herdr = HerdrInfo(workspaceId = "session:s1", tabId = "window:w1", paneId = "block:b1"),
            )
        val herdrAgent =
            AgentSummary(
                agentId = "m1:herdr:pane-w1:p1",
                machineId = "m1",
                herdr = HerdrInfo(workspaceId = "w1", tabId = "t1", paneId = "w1:p1"),
            )
        val rexRows = infoDialogRows(rexAgent).toMap()
        val herdrRows = infoDialogRows(herdrAgent).toMap()
        assertTrue("rex" in rexRows)
        assertEquals("session:s1 / window:w1 / block:b1", rexRows["rex"])
        assertTrue("herdr" in herdrRows)
        assertEquals("w1 / t1 / w1:p1", herdrRows["herdr"])
    }
}
