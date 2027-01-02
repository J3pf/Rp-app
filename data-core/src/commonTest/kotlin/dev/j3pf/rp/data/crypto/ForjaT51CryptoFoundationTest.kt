package dev.j3pf.rp.data.crypto

import dev.j3pf.rp.data.db.DedupEntity
import dev.j3pf.rp.data.db.RpDatabase
import dev.j3pf.rp.data.secure.Session
import dev.j3pf.rp.data.secure.TransientSecretStoreException
import dev.j3pf.rp.protocol.MsgType
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalEncodingApi::class)
class ForjaT51CryptoFoundationTest {
    private val b64u = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
    private val pubA =
        "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEBpNgzSIKWvYRmsv643aOPjva7-nOoWjHenfLsHUrqpOas6QhTKYc9wcUCLmzxyvIP-cIEKyV5nSuPWiNLc-tMw"
    private val keyA = "qLNV4haRjb3tLsm-JOmlOP"
    private val pubB =
        "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEdgWJ1ZqCsF42UnNdXU5hOT1A3RPsgsv8tuSRa1jn3dOCiAsWQHlJPgMJgaRQ9A8D42EM6w208d1uRU81KLa3pg"
    private val keyB = "7vJ2uBhyGe42fMFhu0OFqu"
    private val devicePubkey =
        "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEdSiuop9zlQ75KkgLJGa9BxJg-1cQZNWzDgGBS-cgW5qOkAXT6SYq0aQliM9YN-NobvqUEkzQE_Kfj0fKWxRMxw"
    private val deviceKeyId = "2nFPGhCFHJBUbpKjPh-31K"
    private val sharedA = b64u.decode("Yh0UVPoOR88k_sUooghsYIE1mdtiJqXaoVfmSWtKKVg")
    private val sharedB = ByteArray(32) { (it + 7).toByte() }

    private fun testDeviceIdentity(): DeviceIdentity =
        object : DeviceIdentity {
            override val keyId: String = deviceKeyId
            override val pubkeyBase64Url: String = devicePubkey
            override val publicPoint: ByteArray = P256.publicPointFromSpkiBase64Url(devicePubkey)!!

            override fun sharedSecret(peerPubkeyBase64Url: String): ByteArray? =
                when (peerPubkeyBase64Url) {
                    pubA -> sharedA.copyOf()
                    pubB -> sharedB.copyOf()
                    else -> null
                }
        }

    private fun sealPushObject(
        shared: ByteArray,
        senderKeyId: String,
        plainJson: String,
        schemaField: JsonPrimitive = JsonPrimitive(1),
    ) = run {
        val key = SealedContent.deriveContentKey(deviceKeyId, senderKeyId, shared)
        val sealed = SealedContent.seal(key, senderKeyId, plainJson, "push", null)
        buildJsonObject {
            put("s", schemaField)
            put("k", sealed.keyId)
            put("n", sealed.nonce)
            put("c", sealed.ciphertext)
        }
    }

    @Test
    fun `Session requiresStrictE2e is true for Direct Mode even without fingerprint and for pinned relay`() {
        val directNoFp =
            Session(
                relayId = "r1",
                relayUrl = "https://d.example",
                relayName = "Direct",
                deviceId = "d1",
                deviceToken = "tok",
                pushKey = "pk",
                endpointKind = Session.ENDPOINT_DIRECT,
                fingerprint = null,
            )
        assertTrue(directNoFp.requiresStrictE2e)

        val relayPinned = directNoFp.copy(endpointKind = Session.ENDPOINT_RELAY, fingerprint = "qLNV4haRjb3tLsm-JOmlOP")
        assertTrue(relayPinned.requiresStrictE2e)

        val relayUnpinned = directNoFp.copy(endpointKind = Session.ENDPOINT_RELAY, fingerprint = null)
        assertFalse(relayUnpinned.requiresStrictE2e)
    }

    @Test
    fun `openSealedPush enforces cross-machine TOFU key binding, s==1, pinStoreUnavailable, and exports derived keys`() {
        val devId = testDeviceIdentity()
        val pinStore = InMemoryMachinePinStore()
        val codec = E2eContent(identity = devId, machinePinStore = pinStore)
        codec.observe(
            MsgType.MACHINES_UPDATE,
            buildJsonObject {
                put(
                    "upsert",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("machineId", "M1")
                                put("pubkey", pubA)
                                put("caps", buildJsonArray { add(JsonPrimitive("enc1")) })
                            },
                        )
                        add(
                            buildJsonObject {
                                put("machineId", "M2")
                                put("pubkey", pubB)
                                put("caps", buildJsonArray { add(JsonPrimitive("enc1")) })
                            },
                        )
                    },
                )
            },
        )
        assertTrue(codec.isMachinePinned("M1"))
        assertTrue(codec.isMachinePinned("M2"))
        assertFalse(codec.isMachinePinned("M-unknown"))

        // Legitimate push from M1 sealed by M1 succeeds
        val legit =
            sealPushObject(
                sharedA,
                keyA,
                """{"promptId":"p1","agentId":"M1:a1","machineId":"M1","title":"OK"}""",
            )
        val opened = codec.openSealedPush(legit)
        assertNotNull(opened)
        assertEquals("p1", (opened["promptId"] as JsonPrimitive).content)

        // Cross-machine impersonation: M2 seals a push claiming machineId="M1" -> REJECTED!
        val forgedByMachineId =
            sealPushObject(
                sharedB,
                keyB,
                """{"promptId":"p2","agentId":"M2:a1","machineId":"M1","title":"Forged"}""",
            )
        assertNull(codec.openSealedPush(forgedByMachineId))
        assertTrue(codec.unsealFailures >= 1)

        // Cross-machine impersonation via agentId prefix M1:a1 with omitted machineId -> REJECTED!
        val forgedByAgentId =
            sealPushObject(
                sharedB,
                keyB,
                """{"promptId":"p3","agentId":"M1:a1","title":"Forged"}""",
            )
        assertNull(codec.openSealedPush(forgedByAgentId))

        // Split impersonation: M2 seals agentId="M1:a1" + machineId="M2" (or unpinned "M-other") -> REJECTED!
        val forgedSplitPinned =
            sealPushObject(
                sharedB,
                keyB,
                """{"promptId":"p3b","agentId":"M1:a1","machineId":"M2","title":"Forged Split"}""",
            )
        assertNull(codec.openSealedPush(forgedSplitPinned))
        val forgedSplitUnpinned =
            sealPushObject(
                sharedB,
                keyB,
                """{"promptId":"p3c","agentId":"M1:a1","machineId":"M-unpinned","title":"Forged Split"}""",
            )
        assertNull(codec.openSealedPush(forgedSplitUnpinned))

        // E2eContentHub.openSealedPush updates unsealFailuresFlow reactively on rejection
        E2eContentHub.installForTest(codec)
        try {
            val beforeHubFailures = E2eContentHub.unsealFailuresFlow.value
            assertNotNull(E2eContentHub.openSealedPush(legit))
            assertNull(E2eContentHub.openSealedPush(forgedSplitPinned))
            assertEquals(beforeHubFailures + 1, E2eContentHub.unsealFailuresFlow.value)
        } finally {
            E2eContentHub.reset()
        }

        // Non-integer s:"1" -> REJECTED!
        val stringSchema =
            sealPushObject(
                sharedA,
                keyA,
                """{"promptId":"p4","agentId":"M1:a1","machineId":"M1","title":"Bad"}""",
                schemaField = JsonPrimitive("1"),
            )
        assertNull(codec.openSealedPush(stringSchema))

        // exportDerivedPushKeys exports valid 32-byte Base64 symmetric keys for M1 and M2
        val exported = codec.exportDerivedPushKeys()
        assertEquals(setOf(keyA, keyB), exported.keys)
        assertEquals(32, Base64.decode(exported.getValue(keyA)).size)

        // pinStoreUnavailable fails closed on openSealedPush
        val failingPinStore =
            object : MachinePinStore {
                override fun loadMachinePins(): Map<String, String> = throw TransientSecretStoreException("locked")

                override fun saveMachinePins(pins: Map<String, String>) = Unit

                override fun clearMachinePins() = Unit
            }
        val lockedCodec = E2eContent(identity = devId, machinePinStore = failingPinStore)
        assertTrue(lockedCodec.isPinStoreUnavailable)
        assertNull(lockedCodec.openSealedPush(legit))
        assertTrue(lockedCodec.exportDerivedPushKeys().isEmpty())
    }

    @Test
    fun `hasForbiddenRedactedPromptPushContent rejects context, tool, placeholder, non-array options or questions, and strict allowFreeText`() {
        assertFalse(
            E2eContent.hasForbiddenRedactedPromptPushContent(
                buildJsonObject {
                    put("promptId", "p1")
                    put("redacted", true)
                    put("options", buildJsonArray {})
                },
            ),
        )
        assertTrue(E2eContent.hasForbiddenRedactedPromptPushContent(buildJsonObject { put("message", "secret") }))
        assertTrue(E2eContent.hasForbiddenRedactedPromptPushContent(buildJsonObject { put("placeholder", "hint") }))
        assertTrue(E2eContent.hasForbiddenRedactedPromptPushContent(buildJsonObject { put("tool", buildJsonObject { put("name", "bash") }) }))
        assertTrue(E2eContent.hasForbiddenRedactedPromptPushContent(buildJsonObject { put("context", buildJsonObject { put("risk", "high") }) }))
        assertTrue(E2eContent.hasForbiddenRedactedPromptPushContent(buildJsonObject { put("options", "not-an-array") }))
        assertTrue(E2eContent.hasForbiddenRedactedPromptPushContent(buildJsonObject { put("questions", 123) }))
        assertTrue(E2eContent.hasForbiddenRedactedPromptPushContent(buildJsonObject { put("allowFreeText", true) }))
        assertFalse(E2eContent.hasForbiddenRedactedPromptPushContent(buildJsonObject { put("allowFreeText", "true") }))
    }

    @Test
    fun `DedupDao seenSince rejects future timestamps caused by backward clock skew`() =
        runTest {
            val db =
                androidx.room.Room
                    .inMemoryDatabaseBuilder<RpDatabase>()
                    .setDriver(androidx.sqlite.driver.bundled.BundledSQLiteDriver())
                    .build()
            try {
                val dao = db.dedup()
                dao.insert(DedupEntity("prompt:p1", seenAt = 5_000L))
                assertTrue(dao.seenSince("prompt:p1", windowMs = 1_000L, now = 5_500L))
                assertFalse(dao.seenSince("prompt:p1", windowMs = 1_000L, now = 4_000L))
            } finally {
                db.close()
            }
        }
}
