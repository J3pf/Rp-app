package dev.j3pf.rp.data.crypto

import dev.j3pf.rp.protocol.Answer
import dev.j3pf.rp.protocol.MsgType
import dev.j3pf.rp.protocol.QuestionAnswer
import dev.j3pf.rp.protocol.TextOrSealed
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
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalEncodingApi::class)
class T42CryptoHardeningTest {
    private val b64u = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
    private val machine1Pubkey =
        "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEBpNgzSIKWvYRmsv643aOPjva7-nOoWjHenfLsHUrqpOas6QhTKYc9wcUCLmzxyvIP-cIEKyV5nSuPWiNLc-tMw"
    private val machine1KeyId = "qLNV4haRjb3tLsm-JOmlOP"
    private val machine2Pubkey =
        "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEdgWJ1ZqCsF42UnNdXU5hOT1A3RPsgsv8tuSRa1jn3dOCiAsWQHlJPgMJgaRQ9A8D42EM6w208d1uRU81KLa3pg"
    private val machine2KeyId = "7vJ2uBhyGe42fMFhu0OFqu"
    private val devicePubkey =
        "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEdSiuop9zlQ75KkgLJGa9BxJg-1cQZNWzDgGBS-cgW5qOkAXT6SYq0aQliM9YN-NobvqUEkzQE_Kfj0fKWxRMxw"
    private val deviceKeyId = "2nFPGhCFHJBUbpKjPh-31K"
    private val shared1 = b64u.decode("Yh0UVPoOR88k_sUooghsYIE1mdtiJqXaoVfmSWtKKVg")
    private val shared2 = ByteArray(32) { (it + 7).toByte() }

    @AfterTest
    fun tearDown() {
        E2eContentHub.reset()
    }

    private fun multiMachineIdentity(onSharedReturned: ((ByteArray) -> Unit)? = null): DeviceIdentity =
        object : DeviceIdentity {
            override val publicPoint: ByteArray = assertNotNull(P256.publicPointFromSpkiBase64Url(devicePubkey))
            override val pubkeyBase64Url: String = devicePubkey
            override val keyId: String = deviceKeyId

            override fun sharedSecret(peerPubkeyBase64Url: String): ByteArray? {
                val secret =
                    when (peerPubkeyBase64Url) {
                        machine1Pubkey -> shared1.copyOf()
                        machine2Pubkey -> shared2.copyOf()
                        else -> return null
                    }
                onSharedReturned?.invoke(secret)
                return secret
            }
        }

    private fun sealedJson(
        keyId: String,
        shared: ByteArray,
        type: String,
        id: String?,
        plain: String,
    ): JsonObject {
        val key = SealedContent.deriveContentKey(deviceKeyId, keyId, shared)
        val sealed = SealedContent.seal(key, keyId, plain, type, id)
        return buildJsonObject {
            put("s", JsonPrimitive(1))
            put("k", JsonPrimitive(sealed.keyId))
            put("n", JsonPrimitive(sealed.nonce))
            put("c", JsonPrimitive(sealed.ciphertext))
        }
    }

    @Test
    fun `inbound TOFU pin isolation rejects cross-machine sealed prompts in PROMPT_OPENED and APP_WELCOME`() {
        val pinStore = InMemoryMachinePinStore()
        val codec = E2eContent(multiMachineIdentity(), machinePinStore = pinStore)

        // Pin both M1 -> machine1KeyId and M2 -> machine2KeyId.
        codec.observe(
            MsgType.APP_WELCOME,
            buildJsonObject {
                put(
                    "machines",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("machineId", JsonPrimitive("M1"))
                                put("pubkey", JsonPrimitive(machine1Pubkey))
                                put("online", JsonPrimitive(true))
                                put("caps", buildJsonArray { add(JsonPrimitive(E2eContentHub.CAP_ENC)) })
                            },
                        )
                        add(
                            buildJsonObject {
                                put("machineId", JsonPrimitive("M2"))
                                put("pubkey", JsonPrimitive(machine2Pubkey))
                                put("online", JsonPrimitive(true))
                                put("caps", buildJsonArray { add(JsonPrimitive(E2eContentHub.CAP_ENC)) })
                            },
                        )
                    },
                )
                put(
                    "agents",
                    buildJsonArray {
                        add(buildJsonObject { put("agentId", JsonPrimitive("M1:a")); put("machineId", JsonPrimitive("M1")) })
                        add(buildJsonObject { put("agentId", JsonPrimitive("M2:b")); put("machineId", JsonPrimitive("M2")) })
                    },
                )
            },
        )
        assertEquals(0, codec.unsealFailures)

        // Forged PROMPT_OPENED claiming to be from M1:a, but sealed with M2's key -> must fail closed!
        val spoofedPrompt =
            buildJsonObject {
                put("promptId", JsonPrimitive("P-CROSS"))
                put("agentId", JsonPrimitive("M1:a"))
                put("title", sealedJson(machine2KeyId, shared2, "prompt.open", "P-CROSS", "Spoofed from M2"))
            }
        val opened = codec.unsealEnvelope(MsgType.PROMPT_OPENED, spoofedPrompt)
        assertTrue(opened["title"] is JsonObject, "Cross-machine sealed field must stay sealed (fail-closed)")
        assertEquals(1, codec.unsealFailures)

        // Same cross-machine spoof inside APP_WELCOME.openPrompts
        val welcomeWithSpoof =
            buildJsonObject {
                put(
                    "machines",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("machineId", JsonPrimitive("M1"))
                                put("pubkey", JsonPrimitive(machine1Pubkey))
                                put("online", JsonPrimitive(true))
                                put("caps", buildJsonArray { add(JsonPrimitive(E2eContentHub.CAP_ENC)) })
                            },
                        )
                    },
                )
                put("openPrompts", buildJsonArray { add(spoofedPrompt) })
            }
        val openedWelcome = codec.unsealEnvelope(MsgType.APP_WELCOME, welcomeWithSpoof)
        assertTrue(openedWelcome["openPrompts"]!!.jsonArray[0].jsonObject["title"] is JsonObject)
        assertEquals(2, codec.unsealFailures)

        // Legitimate PROMPT_OPENED for M1 sealed with M1's key still opens cleanly.
        val legitPrompt =
            buildJsonObject {
                put("promptId", JsonPrimitive("P-LEGIT"))
                put("agentId", JsonPrimitive("M1:a"))
                put("title", sealedJson(machine1KeyId, shared1, "prompt.open", "P-LEGIT", "Legit M1"))
            }
        assertEquals("Legit M1", codec.unsealEnvelope(MsgType.PROMPT_OPENED, legitPrompt)["title"]!!.jsonPrimitive.content)
        assertEquals(2, codec.unsealFailures)
    }

    @Test
    fun `non-enc1 online machine pubkey is not inserted into keys directory`() {
        val codec = E2eContent(multiMachineIdentity())
        codec.observe(
            MsgType.MACHINES_UPDATE,
            buildJsonObject {
                put(
                    "upsert",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("machineId", JsonPrimitive("M-CLEAR"))
                                put("pubkey", JsonPrimitive(machine2Pubkey))
                                put("online", JsonPrimitive(true))
                            },
                        )
                    },
                )
            },
        )
        assertFalse(machine2KeyId in codec.knownKeyIds(), "Non-enc1 online machine pubkey must not enter keys[]")
    }

    @Test
    fun `TOFU pin poisoning rejects invalid SPKI pubkeys and whitespace in EndpointIdentity and E2eContent`() {
        // Short arbitrary base64url bytes (not 91-byte P-256 SPKI DER)
        val junkBase64Url = b64u.encode("arbitrary-bytes-not-spki".encodeToByteArray())
        assertNull(EndpointIdentity.keyIdOfPubkey(junkBase64Url))
        // 91 bytes with wrong ASN.1 SPKI prefix
        val wrongPrefix = b64u.encode(ByteArray(91) { 0x04 })
        assertNull(EndpointIdentity.keyIdOfPubkey(wrongPrefix))
        // Valid SPKI with leading/trailing/internal whitespace or padding
        assertNull(EndpointIdentity.keyIdOfPubkey(" $machine1Pubkey"))
        assertNull(EndpointIdentity.keyIdOfPubkey("$machine1Pubkey "))
        assertNull(EndpointIdentity.keyIdOfPubkey(machine1Pubkey.substring(0, 10) + "\n" + machine1Pubkey.substring(10)))
        assertNull(EndpointIdentity.keyIdOfPubkey("$machine1Pubkey=="))

        // E2eContent must refuse to pin or store poisoned pubkeys via observe or preloadMachinePubkeys
        val pinStore = InMemoryMachinePinStore()
        val codec = E2eContent(multiMachineIdentity(), machinePinStore = pinStore)
        codec.observe(
            MsgType.MACHINES_UPDATE,
            buildJsonObject {
                put(
                    "upsert",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("machineId", JsonPrimitive("M-POISON"))
                                put("pubkey", JsonPrimitive(junkBase64Url))
                                put("online", JsonPrimitive(true))
                                put("caps", buildJsonArray { add(JsonPrimitive(E2eContentHub.CAP_ENC)) })
                            },
                        )
                    },
                )
            },
        )
        assertFalse(codec.isMachinePinned("M-POISON"))
        assertTrue(pinStore.loadMachinePins().isEmpty())
        assertTrue(codec.knownKeyIds().isEmpty())

        codec.preloadMachinePubkeys(mapOf("M-POISON" to junkBase64Url, "M-WS" to " $machine1Pubkey"))
        assertTrue(codec.knownKeyIds().isEmpty())
    }

    @Test
    fun `transient pin store failure fails closed on outbound sealing and refuses pin writes until recovery`() {
        var throwOnLoad = true
        var saveCalls = 0
        val backingPins = mutableMapOf("M1" to machine1KeyId)
        val flakyPinStore =
            object : MachinePinStore {
                override fun loadMachinePins(): Map<String, String> {
                    if (throwOnLoad) throw IllegalStateException("Keystore locked")
                    return backingPins.toMap()
                }

                override fun saveMachinePins(pins: Map<String, String>) {
                    saveCalls++
                    backingPins.clear()
                    backingPins.putAll(pins)
                }

                override fun clearMachinePins() {
                    backingPins.clear()
                }
            }

        val codec = E2eContent(multiMachineIdentity(), machinePinStore = flakyPinStore)
        // Observe another machine while pin store is unavailable -> must NOT overwrite persisted pins!
        codec.observe(
            MsgType.MACHINES_UPDATE,
            buildJsonObject {
                put(
                    "upsert",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("machineId", JsonPrimitive("M2"))
                                put("pubkey", JsonPrimitive(machine2Pubkey))
                                put("online", JsonPrimitive(true))
                                put("caps", buildJsonArray { add(JsonPrimitive(E2eContentHub.CAP_ENC)) })
                            },
                        )
                    },
                )
            },
        )
        assertEquals(0, saveCalls, "Must never overwrite persisted pins while pinStoreUnavailable")
        assertEquals(
            SealResult.Refused(SealRefusalReason.MISSING_KEY),
            codec.sealForAgentChecked("M2:s", "secret", MsgType.USER_MESSAGE, "c1", machineId = "M2"),
        )
        // Even an unpinned-looking agent must fail closed while pin store is unavailable
        assertEquals(
            SealResult.Refused(SealRefusalReason.MISSING_KEY),
            codec.sealForAgentChecked("M1:s", "secret", MsgType.USER_MESSAGE, "c2", machineId = "M1"),
        )

        // Pin store recovers -> loads M1 pin and resumes normal fail-closed sealing
        throwOnLoad = false
        assertTrue(
            codec.sealForAgentChecked("M2:s", "secret", MsgType.USER_MESSAGE, "c3", machineId = "M2") is SealResult.Sealed,
        )
        assertTrue(codec.isMachinePinned("M1"), "Recovered pin store must load persisted M1 pin")
    }

    @Test
    fun `fatal UTF-8 rejects invalid UTF-8 plaintext in SealedContent, CommonPushEnvelopeCrypto and AesGcmSecureCrypto`() {
        val key = ByteArray(32) { (it + 1).toByte() }
        val nonce = ByteArray(12) { (it + 2).toByte() }
        val invalidUtf8 = byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x80.toByte())

        // 1. SealedContent.open
        val aad = SealedContent.aad(machine1KeyId, "prompt.open", "P1")
        val cipher = Aes256Gcm.encrypt(key, nonce, invalidUtf8, aad)
        val field = SealedContent.Field.Sealed(machine1KeyId, b64u.encode(nonce), b64u.encode(cipher))
        assertNull(SealedContent.open(key, field, "prompt.open", "P1"))

        // 2. CommonPushEnvelopeCrypto.decrypt
        val pushCipher = Aes256Gcm.encrypt(key, nonce, invalidUtf8, "rp1".encodeToByteArray())
        assertNull(
            CommonPushEnvelopeCrypto.decrypt(
                key = Base64.encode(key),
                nonce = Base64.encode(nonce),
                ciphertext = Base64.encode(pushCipher),
            ),
        )

        // 3. AesGcmSecureCrypto.decrypt
        val fieldCipher = Aes256Gcm.encrypt(key, nonce, invalidUtf8, "f1".encodeToByteArray())
        val combined = ByteArray(nonce.size + fieldCipher.size)
        nonce.copyInto(combined, 0)
        fieldCipher.copyInto(combined, nonce.size)
        val secureCrypto = AesGcmSecureCrypto(key)
        assertNull(secureCrypto.decrypt("f1", Base64.encode(combined)))
    }

    @Test
    fun `strict JSON primitives and requireSealed reject string s=1, string booleans, plaintext tool placeholder option metadata and malformed sealed objects`() {
        val codec =
            E2eContent(
                multiMachineIdentity(),
                peerPubkeys = { mapOf(machine1KeyId to machine1Pubkey) },
                pinnedFingerprint = { machine1KeyId },
            )

        // 1. String "s": "1" is NOT a valid v1 sealed object -> rejected under requireSealed
        val stringVersion =
            buildJsonObject {
                put("promptId", JsonPrimitive("P-STR-S"))
                put(
                    "title",
                    buildJsonObject {
                        put("s", JsonPrimitive("1"))
                        put("k", JsonPrimitive(machine1KeyId))
                        put("n", JsonPrimitive("AAAAAAAAAAAAAAAA"))
                        put("c", JsonPrimitive("AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"))
                    },
                )
            }
        val outStrS = codec.unsealEnvelope(MsgType.PROMPT_OPENED, stringVersion)
        assertEquals("true", outStrS["redacted"]?.jsonPrimitive?.content)
        assertEquals(1, codec.unsealFailures)

        // 2. Non-v1 sealed object ("s": 2) rejected under requireSealed
        val v2Sealed =
            buildJsonObject {
                put("promptId", JsonPrimitive("P-V2"))
                put(
                    "title",
                    buildJsonObject {
                        put("s", JsonPrimitive(2))
                        put("k", JsonPrimitive(machine1KeyId))
                        put("n", JsonPrimitive("AAAAAAAAAAAAAAAA"))
                        put("c", JsonPrimitive("AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"))
                    },
                )
            }
        val outV2 = codec.unsealEnvelope(MsgType.PROMPT_OPENED, v2Sealed)
        assertEquals("true", outV2["redacted"]?.jsonPrimitive?.content)
        assertEquals(2, codec.unsealFailures)

        // 3. String "redacted": "true" must NOT bypass requireSealed plaintext check
        val fakeRedacted =
            buildJsonObject {
                put("promptId", JsonPrimitive("P-FAKE-RED"))
                put("title", JsonPrimitive("Spoofed plaintext title"))
                put("redacted", JsonPrimitive("true"))
            }
        val outFakeRed = codec.unsealEnvelope(MsgType.PROMPT_OPENED, fakeRedacted)
        assertEquals("Contenido protegido (sin cifrar)", outFakeRed["title"]?.jsonPrimitive?.content)
        assertEquals(3, codec.unsealFailures)

        // 4. Plaintext tool, placeholder, options[].description, options[].preview rejected under requireSealed
        val validTitle = sealedJson(machine1KeyId, shared1, "prompt.open", "P-META", "Legit")
        val validLabel = sealedJson(machine1KeyId, shared1, "prompt.open", "P-META", "Allow")
        val metaVectors =
            listOf(
                buildJsonObject {
                    put("promptId", JsonPrimitive("P-META"))
                    put("title", validTitle)
                    put("tool", buildJsonObject { put("name", JsonPrimitive("bash")) })
                },
                buildJsonObject {
                    put("promptId", JsonPrimitive("P-META"))
                    put("title", validTitle)
                    put("placeholder", JsonPrimitive("Enter API key"))
                },
                buildJsonObject {
                    put("promptId", JsonPrimitive("P-META"))
                    put("title", validTitle)
                    put(
                        "options",
                        buildJsonArray {
                            add(
                                buildJsonObject {
                                    put("id", JsonPrimitive("yes"))
                                    put("label", validLabel)
                                    put("description", JsonPrimitive("Leaked option description"))
                                },
                            )
                        },
                    )
                },
                buildJsonObject {
                    put("promptId", JsonPrimitive("P-META"))
                    put("title", validTitle)
                    put(
                        "options",
                        buildJsonArray {
                            add(
                                buildJsonObject {
                                    put("id", JsonPrimitive("yes"))
                                    put("label", validLabel)
                                    put("preview", JsonPrimitive("Leaked option preview"))
                                },
                            )
                        },
                    )
                },
            )
        metaVectors.forEachIndexed { i, vec ->
            val out = codec.unsealEnvelope(MsgType.PROMPT_OPENED, vec)
            assertEquals("Contenido protegido (sin cifrar)", out["title"]?.jsonPrimitive?.content)
            assertEquals(4 + i, codec.unsealFailures)
        }
    }

    @Test
    fun `unseals PROMPT_RESOLVED answer text and answers items when k equals identity keyId`() {
        val codec = E2eContent(multiMachineIdentity())
        codec.observe(
            MsgType.APP_WELCOME,
            buildJsonObject {
                put(
                    "machines",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("machineId", JsonPrimitive("M1"))
                                put("pubkey", JsonPrimitive(machine1Pubkey))
                                put("online", JsonPrimitive(true))
                                put("caps", buildJsonArray { add(JsonPrimitive(E2eContentHub.CAP_ENC)) })
                            },
                        )
                    },
                )
                put(
                    "agents",
                    buildJsonArray {
                        add(buildJsonObject { put("agentId", JsonPrimitive("M1:a")); put("machineId", JsonPrimitive("M1")) })
                    },
                )
            },
        )

        val sealedAnswer =
            (codec.sealPromptAnswer(
                agentId = "M1:a",
                promptId = "P-ANS",
                answer =
                    Answer(
                        text = "Top level answer",
                        answers =
                            listOf(
                                QuestionAnswer(0, text = "Question zero text"),
                                QuestionAnswer(1, optionIds = listOf("opt1")),
                            ),
                    ),
                requiresEncryption = true,
            ) as PromptAnswerSealResult.Ready).answer

        val topSealed = sealedAnswer.text as TextOrSealed.Sealed
        val q0Sealed = sealedAnswer.answers!![0].text as TextOrSealed.Sealed

        val resolvedBody =
            buildJsonObject {
                put("promptId", JsonPrimitive("P-ANS"))
                put("by", JsonPrimitive("remote"))
                put(
                    "answer",
                    buildJsonObject {
                        put(
                            "text",
                            buildJsonObject {
                                put("s", JsonPrimitive(1))
                                put("k", JsonPrimitive(topSealed.keyId))
                                put("n", JsonPrimitive(topSealed.nonce))
                                put("c", JsonPrimitive(topSealed.ciphertext))
                            },
                        )
                        put(
                            "answers",
                            buildJsonArray {
                                add(
                                    buildJsonObject {
                                        put("questionIndex", JsonPrimitive(0))
                                        put(
                                            "text",
                                            buildJsonObject {
                                                put("s", JsonPrimitive(1))
                                                put("k", JsonPrimitive(q0Sealed.keyId))
                                                put("n", JsonPrimitive(q0Sealed.nonce))
                                                put("c", JsonPrimitive(q0Sealed.ciphertext))
                                            },
                                        )
                                    },
                                )
                                add(
                                    buildJsonObject {
                                        put("questionIndex", JsonPrimitive(1))
                                        put("optionIds", buildJsonArray { add(JsonPrimitive("opt1")) })
                                    },
                                )
                            },
                        )
                    },
                )
            }

        val opened = codec.unsealEnvelope(MsgType.PROMPT_RESOLVED, resolvedBody)
        val openedAnswer = opened["answer"]!!.jsonObject
        assertEquals("Top level answer", openedAnswer["text"]!!.jsonPrimitive.content)
        assertEquals("Question zero text", openedAnswer["answers"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content)
        assertEquals(0, codec.unsealFailures)

        // Another device's sealed answer (k != identity.keyId) stays sealed and does not increment unsealFailures
        val otherDeviceResolved =
            buildJsonObject {
                put("promptId", JsonPrimitive("P-OTHER-DEV"))
                put(
                    "answer",
                    buildJsonObject {
                        put(
                            "text",
                            buildJsonObject {
                                put("s", JsonPrimitive(1))
                                put("k", JsonPrimitive("OTHERDEVICEKEYID123456"))
                                put("n", JsonPrimitive(topSealed.nonce))
                                put("c", JsonPrimitive(topSealed.ciphertext))
                            },
                        )
                    },
                )
            }
        val openedOther = codec.unsealEnvelope(MsgType.PROMPT_RESOLVED, otherDeviceResolved)
        assertTrue(openedOther["answer"]!!.jsonObject["text"] is JsonObject)
        assertEquals(0, codec.unsealFailures)
    }

    @Test
    fun `E2eContentHub observeActive updates unsealFailuresFlow on TOFU key swap`() {
        val pinStore = InMemoryMachinePinStore(mapOf("M1" to machine1KeyId))
        val codec = E2eContent(multiMachineIdentity(), machinePinStore = pinStore)
        E2eContentHub.installForTest(codec)
        assertEquals(0, E2eContentHub.unsealFailuresFlow.value)

        E2eContentHub.observe(
            MsgType.MACHINES_UPDATE,
            buildJsonObject {
                put(
                    "upsert",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("machineId", JsonPrimitive("M1"))
                                put("pubkey", JsonPrimitive(machine2Pubkey))
                                put("online", JsonPrimitive(true))
                                put("caps", buildJsonArray { add(JsonPrimitive(E2eContentHub.CAP_ENC)) })
                            },
                        )
                    },
                )
            },
        )
        assertEquals(1, codec.unsealFailures)
        assertEquals(1, E2eContentHub.unsealFailuresFlow.value)
    }

    @Test
    fun `zeroizes derived shared secrets and purges old keyIds on resetMachinePin and clearMachinePins`() {
        val returnedSecrets = mutableListOf<ByteArray>()
        val pinStore = InMemoryMachinePinStore()
        val codec = E2eContent(multiMachineIdentity { returnedSecrets.add(it) }, machinePinStore = pinStore)
        codec.observe(
            MsgType.MACHINES_UPDATE,
            buildJsonObject {
                put(
                    "upsert",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("machineId", JsonPrimitive("M1"))
                                put("pubkey", JsonPrimitive(machine1Pubkey))
                                put("online", JsonPrimitive(true))
                                put("caps", buildJsonArray { add(JsonPrimitive(E2eContentHub.CAP_ENC)) })
                            },
                        )
                    },
                )
            },
        )

        val derived = assertNotNull(codec.contentKey(machine1KeyId))
        assertEquals(32, derived.size)
        assertEquals(1, returnedSecrets.size)
        assertTrue(returnedSecrets.single().all { it == 0.toByte() }, "Derived ECDH shared secret must be zeroized after HKDF")

        // Cached key is reused before reset(), and reset() evicts + zeroizes it so contentKey() re-derives.
        assertNotNull(codec.contentKey(machine1KeyId))
        assertEquals(1, returnedSecrets.size)
        codec.reset()
        assertNotNull(codec.contentKey(machine1KeyId))
        assertEquals(2, returnedSecrets.size, "reset() must clear cached keys and force re-derivation")
        assertTrue(returnedSecrets[1].all { it == 0.toByte() })

        // resetMachinePin purges the unreferenced keyId from knownKeyIds()
        assertTrue(machine1KeyId in codec.knownKeyIds())
        assertTrue(codec.resetMachinePin("M1"))
        assertFalse(machine1KeyId in codec.knownKeyIds(), "resetMachinePin must purge unreferenced keyId")

        // Re-pin M1, then clearMachinePins purges it too
        codec.observe(
            MsgType.MACHINES_UPDATE,
            buildJsonObject {
                put(
                    "upsert",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("machineId", JsonPrimitive("M1"))
                                put("pubkey", JsonPrimitive(machine1Pubkey))
                                put("online", JsonPrimitive(true))
                                put("caps", buildJsonArray { add(JsonPrimitive(E2eContentHub.CAP_ENC)) })
                            },
                        )
                    },
                )
            },
        )
        assertTrue(machine1KeyId in codec.knownKeyIds())
        codec.clearMachinePins()
        assertFalse(machine1KeyId in codec.knownKeyIds(), "clearMachinePins must purge pinned keyIds")
    }

    @Test
    fun `branchless Aes256Gcm matches known NIST vector and round-trips across sizes`() {
        // NIST SP 800-38D Test Case 15 (AES-256-GCM, 12B IV, empty AAD, 64B plaintext)
        val key = ByteArray(32) { 0 }
        val iv = ByteArray(12) { 0 }
        val pt = ByteArray(16) { 0 }
        val ctAndTag = Aes256Gcm.encrypt(key, iv, pt, ByteArray(0))
        val expectedHex = "cea7403d4d606b6e074ec5d3baf39d18d0d1c8a799996bf0265b98b5d48ab919"
        assertEquals(expectedHex, ctAndTag.joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') })

        for (len in listOf(0, 1, 15, 16, 17, 31, 32, 64, 129)) {
            val data = ByteArray(len) { ((it * 37) and 0xFF).toByte() }
            val aad = ByteArray(len % 23) { ((it * 13) and 0xFF).toByte() }
            val enc = Aes256Gcm.encrypt(key, iv, data, aad)
            val dec = Aes256Gcm.decrypt(key, iv, enc, aad)
            assertNotNull(dec)
            assertTrue(data.contentEquals(dec))
        }
    }
}
