package dev.j3pf.rp.data.crypto

import dev.j3pf.rp.protocol.MsgType
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalEncodingApi::class)
class E2eChannelSeamTest {
    private val machinePubkey =
        "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEBpNgzSIKWvYRmsv643aOPjva7-nOoWjHenfLsHUrqpOas6QhTKYc9wcUCLmzxyvIP-cIEKyV5nSuPWiNLc-tMw"
    private val machineKeyId = "qLNV4haRjb3tLsm-JOmlOP"
    private val deviceKeyId = "2nFPGhCFHJBUbpKjPh-31K"
    private val devicePoint =
        "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEdSiuop9zlQ75KkgLJGa9BxJg-1cQZNWzDgGBS-cgW5qOkAXT6SYq0aQliM9YN-NobvqUEkzQE_Kfj0fKWxRMxw"
    private val sharedSecret =
        Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).decode("Yh0UVPoOR88k_sUooghsYIE1mdtiJqXaoVfmSWtKKVg")

    private fun content() =
        E2eContent(
            identity =
                object : DeviceIdentity {
                    override val publicPoint: ByteArray = assertNotNull(P256.publicPointFromSpkiBase64Url(devicePoint))
                    override val pubkeyBase64Url: String = devicePoint
                    override val keyId: String = deviceKeyId

                    override fun sharedSecret(peerPubkeyBase64Url: String): ByteArray? =
                        if (peerPubkeyBase64Url == machinePubkey) sharedSecret else null
                },
            peerPubkeys = { mapOf(machineKeyId to machinePubkey) },
        )

    private fun machineDirectory() =
        buildJsonObject {
            put(
                "upsert",
                buildJsonArray {
                    add(buildJsonObject { put("machineId", JsonPrimitive("machine-1")); put("pubkey", JsonPrimitive(machinePubkey)) })
                },
            )
        }

    private fun observeDirectory(): E2eContent {
        val active = content()
        E2eContentHub.installForTest(active)
        E2eContentHub.resolve(MsgType.MACHINES_UPDATE, machineDirectory())
        return active
    }

    private fun sealedField(
        type: String,
        id: String?,
        plain: String,
        keyId: String = machineKeyId,
    ): JsonObject {
        val key = SealedContent.deriveContentKey(deviceKeyId, keyId, sharedSecret)
        val sealed = SealedContent.seal(key, keyId, plain, type, id)
        return buildJsonObject {
            put("s", JsonPrimitive(1))
            put("k", JsonPrimitive(sealed.keyId))
            put("n", JsonPrimitive(sealed.nonce))
            put("c", JsonPrimitive(sealed.ciphertext))
        }
    }

    @AfterTest
    fun resetHub() {
        E2eContentHub.reset()
    }

    @Test
    fun `hub observes machine directory before opening prompt content`() {
        val active = observeDirectory()
        assertEquals(setOf(machineKeyId), active.knownKeyIds())

        val opened =
            E2eContentHub.resolve(
                MsgType.PROMPT_OPENED,
                buildJsonObject {
                    put("promptId", JsonPrimitive("P1"))
                    put("title", sealedField(MsgType.PROMPT_OPENED, "P1", "Allow deployment?"))
                },
            )
        assertEquals("Allow deployment?", opened["title"]!!.jsonPrimitive.content)
    }

    @Test
    fun `hub opens prompt opened and resolved fields with their prompt ids`() {
        observeDirectory()
        val promptId = "P-prompt"

        val opened =
            E2eContentHub.resolve(
                MsgType.PROMPT_OPENED,
                buildJsonObject {
                    put("promptId", JsonPrimitive(promptId))
                    put("kind", JsonPrimitive("confirm"))
                    put("title", sealedField(MsgType.PROMPT_OPENED, promptId, "Confirm"))
                    put("message", sealedField(MsgType.PROMPT_OPENED, promptId, "Proceed?"))
                    put(
                        "options",
                        buildJsonArray {
                            add(buildJsonObject { put("id", JsonPrimitive("yes")); put("label", sealedField(MsgType.PROMPT_OPENED, promptId, "Continue")) })
                        },
                    )
                    put(
                        "questions",
                        buildJsonArray {
                            add(
                                buildJsonObject {
                                    put("question", sealedField(MsgType.PROMPT_OPENED, promptId, "Why deploy now?"))
                                    put("header", sealedField(MsgType.PROMPT_OPENED, promptId, "Reason"))
                                    put(
                                        "options",
                                        buildJsonArray {
                                            add(
                                                buildJsonObject {
                                                    put("id", JsonPrimitive("hotfix"))
                                                    put("label", sealedField(MsgType.PROMPT_OPENED, promptId, "Urgent hotfix"))
                                                },
                                            )
                                        },
                                    )
                                },
                            )
                        },
                    )
                },
            )
        assertEquals("Confirm", opened["title"]!!.jsonPrimitive.content)
        assertEquals("Proceed?", opened["message"]!!.jsonPrimitive.content)
        assertEquals("Continue", opened["options"]!!.jsonArray.first().jsonObject["label"]!!.jsonPrimitive.content)
        val firstQuestion = opened["questions"]!!.jsonArray.first().jsonObject
        assertEquals("Why deploy now?", firstQuestion["question"]!!.jsonPrimitive.content)
        assertEquals("Reason", firstQuestion["header"]!!.jsonPrimitive.content)
        assertEquals("Urgent hotfix", firstQuestion["options"]!!.jsonArray.first().jsonObject["label"]!!.jsonPrimitive.content)
        assertEquals("confirm", opened["kind"]!!.jsonPrimitive.content)

        val resolved =
            E2eContentHub.resolve(
                MsgType.PROMPT_RESOLVED,
                buildJsonObject {
                    put("promptId", JsonPrimitive(promptId))
                    put("preview", sealedField(MsgType.PROMPT_RESOLVED, promptId, "Finished"))
                },
            )
        assertEquals("Finished", resolved["preview"]!!.jsonPrimitive.content)
    }

    @Test
    fun `hub opens history previews for both history message types`() {
        observeDirectory()
        for (type in listOf(MsgType.AGENT_HISTORY, MsgType.AGENT_HISTORY_PAGE)) {
            val body =
                buildJsonObject {
                    put(
                        "messages",
                        buildJsonArray {
                            add(buildJsonObject { put("seq", JsonPrimitive(7)); put("lastPreview", sealedField(type, "7", "History preview")) })
                        },
                    )
                }
            val opened = E2eContentHub.resolve(type, body)
            assertEquals("History preview", opened["messages"]!!.jsonArray.first().jsonObject["lastPreview"]!!.jsonPrimitive.content)
        }
    }

    @Test
    fun `hub opens agent event text preview and detail`() {
        observeDirectory()
        val opened =
            E2eContentHub.resolve(
                MsgType.AGENT_EVENT,
                buildJsonObject {
                    put("seq", JsonPrimitive(9))
                    put("kind", JsonPrimitive("text"))
                    put("text", sealedField(MsgType.AGENT_EVENT, null, "full text"))
                    put("preview", sealedField(MsgType.AGENT_EVENT, null, "preview"))
                    put("detail", sealedField(MsgType.AGENT_EVENT, null, "detail"))
                },
            )
        assertEquals("full text", opened["text"]!!.jsonPrimitive.content)
        assertEquals("preview", opened["preview"]!!.jsonPrimitive.content)
        assertEquals("detail", opened["detail"]!!.jsonPrimitive.content)
        assertEquals(9, opened["seq"]!!.jsonPrimitive.content.toInt())
    }

    @Test
    fun `hub counts each failed sealed field and leaves it unchanged`() {
        observeDirectory()
        val unknownKeyBody =
            buildJsonObject {
                put("promptId", JsonPrimitive("P1"))
                put("title", sealedField(MsgType.PROMPT_OPENED, "P1", "unknown sender", keyId = "unknown-key"))
            }
        assertEquals(unknownKeyBody, E2eContentHub.resolve(MsgType.PROMPT_OPENED, unknownKeyBody))
        assertEquals(1, E2eContentHub.unsealFailures)

        val mismatchedAadBody =
            buildJsonObject {
                put("promptId", JsonPrimitive("P2"))
                put("title", sealedField(MsgType.PROMPT_OPENED, "P1", "wrong prompt"))
            }
        assertEquals(mismatchedAadBody, E2eContentHub.resolve(MsgType.PROMPT_OPENED, mismatchedAadBody))
        assertEquals(2, E2eContentHub.unsealFailures)

        val successfulBody =
            buildJsonObject {
                put("promptId", JsonPrimitive("P3"))
                put("title", sealedField(MsgType.PROMPT_OPENED, "P3", "opened"))
            }
        assertEquals("opened", E2eContentHub.resolve(MsgType.PROMPT_OPENED, successfulBody)["title"]!!.jsonPrimitive.content)
        assertEquals(2, E2eContentHub.unsealFailures)

        val clearBody = buildJsonObject { put("title", JsonPrimitive("already clear")) }
        assertEquals(clearBody, E2eContentHub.resolve(MsgType.PROMPT_OPENED, clearBody))
        assertEquals(2, E2eContentHub.unsealFailures)
        assertTrue(E2eContentHub.current() != null)
    }
}
