package dev.j3pf.rp.chat

import dev.j3pf.rp.protocol.AgentEvent
import dev.j3pf.rp.protocol.Entry
import dev.j3pf.rp.protocol.EntryKind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ChatReducerImageTest {
    private fun obj(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test
    fun assistantEntryParsesImageRefBlocksWithDimensionsAndMetadata() {
        val entry =
            Entry(
                eid = "agy:10",
                kind = EntryKind.ASSISTANT,
                at = 1_700_000_000_000L,
                msg =
                    obj(
                        """
                        {
                          "role": "assistant",
                          "timestamp": 1700000000000,
                          "content": [
                            {"type": "text", "text": "Here is the chart:"},
                            {
                              "type": "image_ref",
                              "blobId": "01AGENTIMG0000000000000001",
                              "mimeType": "image/webp",
                              "bytes": 42000,
                              "filename": "chart.webp",
                              "width": 1200,
                              "height": 800,
                              "sha256": "deadbeef"
                            }
                          ]
                        }
                        """.trimIndent(),
                    ),
            )

        val state = ChatReducer.applyEntries(ChatState(), listOf(entry), epoch = "e1")
        assertEquals(1, state.items.size)
        val msg = assertIs<AssistantMsg>(state.items[0])
        assertEquals(2, msg.blocks.size)
        val text = assertIs<Block.Text>(msg.blocks[0])
        assertEquals("Here is the chart:", text.text)
        val img = assertIs<Block.Image>(msg.blocks[1])
        assertEquals("01AGENTIMG0000000000000001", img.blobId)
        assertEquals("image/webp", img.mimeType)
        assertEquals(42000L, img.bytes)
        assertEquals("chart.webp", img.filename)
        assertEquals(1200, img.width)
        assertEquals(800, img.height)
        assertEquals("deadbeef", img.sha256)
    }

    @Test
    fun userEntryRestoresPersistentSentAttachmentFromImageRefAndStripsRawMobileTag() {
        val entry =
            Entry(
                eid = "agy:1",
                kind = EntryKind.USER,
                at = 1_700_000_000_000L,
                msg =
                    obj(
                        """
                        {
                          "role": "user",
                          "timestamp": 1700000000000,
                          "content": [
                            {
                              "type": "text",
                              "text": "Mira esto\n\n[Archivo adjunto desde el móvil: /home/u/.config/rp/inbox/s1/shot.jpg (image/jpeg, 120.0 KB)]"
                            },
                            {
                              "type": "image_ref",
                              "blobId": "01USERIMG00000000000000001",
                              "mimeType": "image/jpeg",
                              "bytes": 122880,
                              "filename": "shot.jpg",
                              "width": 800,
                              "height": 600,
                              "sha256": "cafebabe"
                            }
                          ]
                        }
                        """.trimIndent(),
                    ),
            )

        val state = ChatReducer.applyEntries(ChatState(), listOf(entry), epoch = "e1")
        assertEquals(1, state.items.size)
        val user = assertIs<UserMsg>(state.items[0])
        assertEquals("Mira esto", user.text)
        assertTrue(user.fromMobile)
        assertEquals(1, user.imageCount)
        assertEquals(1, user.attachments.size)
        assertEquals("01USERIMG00000000000000001", user.attachments[0].blobId)
        assertEquals("shot.jpg", user.attachments[0].name)
        assertEquals("image/jpeg", user.attachments[0].mime)
        assertEquals("cafebabe", user.attachments[0].sha256)
    }

    @Test
    fun userEntryRestoresNonImageMobileDocumentAttachmentsFromHistoryTags() {
        val entry =
            Entry(
                eid = "agy:2",
                kind = EntryKind.USER,
                at = 1_700_000_000_500L,
                msg =
                    obj(
                        """
                        {
                          "role": "user",
                          "timestamp": 1700000000500,
                          "content": [
                            {
                              "type": "text",
                              "text": "llegó nuevo\n\n[Archivo adjunto desde el móvil: /home/u/.config/rp/inbox/s1/20261230-145636-reporte_q4.pdf (application/pdf, 174.4 KB)]\n[Archivo adjunto desde el móvil: /home/u/.config/rp/inbox/s1/20261230-145636-datos.csv (text/csv, 2.5 MB)]"
                            }
                          ]
                        }
                        """.trimIndent(),
                    ),
            )

        val state = ChatReducer.applyEntries(ChatState(), listOf(entry), epoch = "e1")
        assertEquals(1, state.items.size)
        val user = assertIs<UserMsg>(state.items[0])
        assertEquals("llegó nuevo", user.text)
        assertTrue(user.fromMobile)
        assertEquals(0, user.imageCount)
        assertEquals(2, user.attachments.size)
        assertEquals("reporte_q4.pdf", user.attachments[0].name)
        assertEquals("application/pdf", user.attachments[0].mime)
        assertTrue(user.attachments[0].size in 178_500L..178_700L)
        assertEquals("datos.csv", user.attachments[1].name)
        assertEquals("text/csv", user.attachments[1].mime)
        assertTrue(user.attachments[1].size in 2_621_000L..2_622_000L)
    }

    @Test
    fun userEntryPreservesBothImageRefAndDocumentAttachmentInMixedMessage() {
        val entry =
            Entry(
                eid = "agy:3",
                kind = EntryKind.USER,
                at = 1_700_000_001_000L,
                msg =
                    obj(
                        """
                        {
                          "role": "user",
                          "timestamp": 1700000001000,
                          "content": [
                            {
                              "type": "text",
                              "text": "revisa ambos\n\n[Archivo adjunto desde el móvil: /home/u/.config/rp/inbox/s1/20261230-145636-shot.jpg (image/jpeg, 120.0 KB)]\n[Archivo adjunto desde el móvil: /home/u/.config/rp/inbox/s1/20261230-145636-spec.md (text/markdown, 4.0 KB)]"
                            },
                            {
                              "type": "image_ref",
                              "blobId": "01USERIMG00000000000000002",
                              "mimeType": "image/jpeg",
                              "bytes": 122880,
                              "filename": "shot.jpg"
                            }
                          ]
                        }
                        """.trimIndent(),
                    ),
            )

        val state = ChatReducer.applyEntries(ChatState(), listOf(entry), epoch = "e1")
        val user = assertIs<UserMsg>(state.items[0])
        assertEquals("revisa ambos", user.text)
        assertEquals(1, user.imageCount)
        assertEquals(2, user.attachments.size)
        assertEquals("shot.jpg", user.attachments[0].name)
        assertEquals("01USERIMG00000000000000002", user.attachments[0].blobId)
        assertEquals("spec.md", user.attachments[1].name)
        assertEquals("text/markdown", user.attachments[1].mime)
    }

    @Test
    fun toolExecutionEndAndToolResultExtractImagesIntoToolRun() {
        val startEv =
            AgentEvent(
                epoch = "e1",
                seq = 1,
                e = obj("""{"type":"tool_execution_start","toolCallId":"tc1","toolName":"browser_take_screenshot"}"""),
            )
        val endEv =
            AgentEvent(
                epoch = "e1",
                seq = 2,
                e =
                    obj(
                        """
                        {
                          "type": "tool_execution_end",
                          "toolCallId": "tc1",
                          "toolName": "browser_take_screenshot",
                          "isError": false,
                          "result": {
                            "content": [
                              {"type": "text", "text": "Captured viewport"},
                              {
                                "type": "image_ref",
                                "blobId": "01TOOLIMG00000000000000001",
                                "mimeType": "image/png",
                                "bytes": 15000,
                                "filename": "viewport.png",
                                "width": 1024,
                                "height": 768
                              }
                            ]
                          }
                        }
                        """.trimIndent(),
                    ),
            )

        val s1 = ChatReducer.reduce(ChatState(), startEv, now = 100L)
        val s2 = ChatReducer.reduce(s1, endEv, now = 250L)
        val run = s2.tools["tc1"]!!
        assertEquals(ToolStatus.OK, run.status)
        assertEquals("Captured viewport", run.result)
        assertEquals(1, run.images.size)
        assertEquals("01TOOLIMG00000000000000001", run.images[0].blobId)
        assertEquals(1024, run.images[0].width)
        assertEquals(768, run.images[0].height)
    }
}
