package dev.j3pf.rp.data.crypto

import dev.j3pf.rp.protocol.MsgType
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * La capacidad que la app anuncia en `app.hello` depende de que el directorio permita resolver un
 * agente a la clave pública de su máquina. El directorio es aditivo: updates vacíos no olvidan claves.
 */
class E2eContentHubCapsTest {
    private val machinePubkey = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEBpNgzSIKWvYRmsv643aOPjva7-nOoWjHenfLsHUrqpOas6QhTKYc9wcUCLmzxyvIP-cIEKyV5nSuPWiNLc-tMw"
    private val keys = mutableMapOf<String, String>()

    private val store =
        object : DeviceKeyStore {
            override fun readDeviceKey(tag: String): String? = keys[tag]

            override fun writeDeviceKey(
                tag: String,
                value: String,
            ) {
                keys[tag] = value
            }
        }

    @AfterTest
    fun tearDown() {
        E2eContentHub.onDirectoryUsable = null
        E2eContentHub.reset()
    }

    @Test
    fun `advertises enc1 immediately when identity is installed and announces directory usability when machine key arrives`() {
        E2eContentHub.reset()
        assertNull(E2eContentHub.advertisedCaps(), "no identity installed means no capability to announce")

        val installed = E2eContentHub.install(store)
        assertNotNull(installed, "installing with a writable store must create the device identity")
        var announcements = 0
        E2eContentHub.onDirectoryUsable = { announcements++ }
        assertTrue(installed.canSeal(), "valid device identity enables enc1 negotiation on cold start")
        assertEquals(listOf(E2eContentHub.CAP_ENC), E2eContentHub.advertisedCaps(), "cold-start app.hello must negotiate enc1")
        assertEquals(0, announcements, "directory callback waits until a peer machine key is observed")

        val machine =
            buildJsonObject {
                put("machineId", JsonPrimitive("m1"))
                put("pubkey", JsonPrimitive(machinePubkey))
            }
        E2eContentHub.observe(
            MsgType.MACHINES_UPDATE,
            buildJsonObject { put("upsert", buildJsonArray { add(machine) }) },
        )
        assertTrue(installed.hasUsableDirectory(), "a valid machine pubkey makes the peer directory usable even with zero agents")
        assertEquals(listOf(E2eContentHub.CAP_ENC), E2eContentHub.advertisedCaps())
        assertEquals(1, announcements, "the usable transition announces once")

        val agent =
            buildJsonObject {
                put("agentId", JsonPrimitive("a1"))
                put("machineId", JsonPrimitive("m1"))
            }
        E2eContentHub.observe(
            MsgType.AGENTS_UPDATE,
            buildJsonObject { put("upsert", buildJsonArray { add(agent) }) },
        )
        assertEquals(listOf(E2eContentHub.CAP_ENC), E2eContentHub.advertisedCaps())
        assertEquals(1, announcements, "later updates do not repeat the announcement")

        E2eContentHub.observe(MsgType.MACHINES_UPDATE, buildJsonObject { put("upsert", buildJsonArray {}) })
        E2eContentHub.observe(MsgType.AGENTS_UPDATE, buildJsonObject { put("upsert", buildJsonArray {}) })
        assertEquals(listOf(E2eContentHub.CAP_ENC), E2eContentHub.advertisedCaps(), "empty updates retain learned keys")
        assertEquals(1, announcements, "later updates do not repeat the announcement")

        E2eContentHub.reset()
        assertNull(E2eContentHub.advertisedCaps(), "reset clears the codec")
        E2eContentHub.install(store)
        E2eContentHub.observe(
            MsgType.MACHINES_UPDATE,
            buildJsonObject { put("upsert", buildJsonArray { add(machine) }) },
        )
        assertEquals(2, announcements, "reset permits a new usable-directory announcement")
    }

    @Test
    fun `reinstalling over the same identity keeps enc1 capability and reuses persisted identity`() {
        E2eContentHub.install(store)
        val firstCaps = E2eContentHub.advertisedCaps()

        E2eContentHub.install(store)

        assertEquals(listOf(E2eContentHub.CAP_ENC), firstCaps)
        assertEquals(firstCaps, E2eContentHub.advertisedCaps())
        assertEquals(1, keys.size, "re-installing must reuse the persisted identity, not create a second one")
    }

    @Test
    fun `a sealed body from an unknown machine is left untouched instead of crashing`() {
        E2eContentHub.install(store)
        val sealedBody =
            buildJsonObject {
                put("title", JsonPrimitive("prompt sellado por una máquina que no conocemos"))
                put(
                    "message",
                    buildJsonObject {
                        put("k", JsonPrimitive("no-such-machine-key"))
                        put("n", JsonPrimitive("AAAAAAAAAAAAAAAA"))
                        put("c", JsonPrimitive("AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"))
                    },
                )
            }

        val resolved = E2eContentHub.resolve("prompt.opened", sealedBody, "p1")

        // The content stays as it arrived: no exception, nothing invented, nothing dropped.
        assertEquals(sealedBody, resolved)
    }

    @Test
    fun `addDirectoryUsableListener notifies multiple listeners alongside primary callback and supports unregister`() {
        E2eContentHub.install(store)
        var primaryCount = 0
        var directServiceCount = 0
        var removedCount = 0

        E2eContentHub.onDirectoryUsable = { primaryCount++ }
        val unregisterDirect = E2eContentHub.addDirectoryUsableListener { directServiceCount++ }
        val unregisterRemoved = E2eContentHub.addDirectoryUsableListener { removedCount++ }
        unregisterRemoved()

        try {
            E2eContentHub.observe(
                MsgType.APP_WELCOME,
                buildJsonObject {
                    put(
                        "machines",
                        buildJsonArray {
                            add(buildJsonObject { put("machineId", JsonPrimitive("m1")); put("pubkey", JsonPrimitive(machinePubkey)) })
                        },
                    )
                    put(
                        "agents",
                        buildJsonArray {
                            add(buildJsonObject { put("agentId", JsonPrimitive("a1")); put("machineId", JsonPrimitive("m1")) })
                        },
                    )
                },
            )
            assertEquals(1, primaryCount)
            assertEquals(1, directServiceCount)
            assertEquals(0, removedCount)
        } finally {
            unregisterDirect()
        }
    }

    @Test
    fun `hub sealForAgentChecked refuses when reset and requiresEncryption is true`() {
        E2eContentHub.reset()
        assertEquals(
            SealResult.Refused(SealRefusalReason.MISSING_KEY),
            E2eContentHub.sealForAgentChecked("a1", "secret", MsgType.USER_MESSAGE, "c1", requiresEncryption = true),
        )
        assertTrue(
            E2eContentHub.sealForAgentChecked("a1", "clear", MsgType.USER_MESSAGE, "c1", requiresEncryption = false) is SealResult.Clear,
        )
    }

    @Test
    fun `hub sealForAgentChecked refuses with MISSING_KEY when codec installed and requiresEncryption is true`() {
        val installed = E2eContentHub.install(store) { null }
        assertNotNull(installed, "codec must be installed (active != null)")

        // Register a legacy/non-enc1 machine & agent (no pubkey, no enc1 cap, no pinned fingerprint).
        E2eContentHub.observe(
            MsgType.APP_WELCOME,
            buildJsonObject {
                put(
                    "machines",
                    buildJsonArray {
                        add(buildJsonObject { put("machineId", JsonPrimitive("m-legacy")) })
                    },
                )
                put(
                    "agents",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("agentId", JsonPrimitive("a-legacy"))
                                put("machineId", JsonPrimitive("m-legacy"))
                            },
                        )
                    },
                )
            },
        )

        assertEquals(
            SealResult.Refused(SealRefusalReason.MISSING_KEY),
            E2eContentHub.sealForAgentChecked("a-legacy", "secret", MsgType.USER_MESSAGE, "c1", requiresEncryption = true),
        )
        assertTrue(
            E2eContentHub.sealForAgentChecked(
                "a-legacy",
                "clear",
                MsgType.USER_MESSAGE,
                "c1",
                requiresEncryption = false,
            ) is SealResult.Clear,
        )
    }

    @Test
    fun `unsealFailuresFlow mirrors unseal failures on resolve and resets cleanly`() {
        E2eContentHub.install(store)
        assertEquals(0, E2eContentHub.unsealFailuresFlow.value)

        val undecryptablePrompt =
            buildJsonObject {
                put("promptId", JsonPrimitive("p1"))
                put(
                    "title",
                    buildJsonObject {
                        put("s", JsonPrimitive("1"))
                        put("k", JsonPrimitive("unknown-machine-key"))
                        put("n", JsonPrimitive("AAAAAAAAAAAAAAAA"))
                        put("c", JsonPrimitive("AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"))
                    },
                )
            }
        E2eContentHub.resolve(MsgType.PROMPT_OPENED, undecryptablePrompt, "p1")
        assertEquals(1, E2eContentHub.unsealFailures)
        assertEquals(1, E2eContentHub.unsealFailuresFlow.value)

        E2eContentHub.reset()
        assertEquals(0, E2eContentHub.unsealFailuresFlow.value)
    }

    @Test
    fun `resolve does not overwrite unsealFailuresFlow when reset or reinstall races during unseal`() {
        val undecryptablePrompt =
            buildJsonObject {
                put("promptId", JsonPrimitive("p-race"))
                put(
                    "title",
                    buildJsonObject {
                        put("s", JsonPrimitive("1"))
                        put("k", JsonPrimitive("unknown-machine-key"))
                        put("n", JsonPrimitive("AAAAAAAAAAAAAAAA"))
                        put("c", JsonPrimitive("AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"))
                    },
                )
            }

        val identity = assertNotNull(loadOrCreateDeviceIdentity(store))

        // Case 1: concurrent reset() while active.unsealEnvelope() is in flight
        val codecForReset =
            E2eContent(
                identity = identity,
                pinnedFingerprint = {
                    E2eContentHub.reset()
                    "different-fingerprint"
                },
            )
        E2eContentHub.installForTest(codecForReset)
        E2eContentHub.resolve(MsgType.PROMPT_OPENED, undecryptablePrompt, "p-race")
        assertEquals(1, codecForReset.unsealFailures, "Old codec recorded its own failure")
        assertEquals(0, E2eContentHub.unsealFailuresFlow.value, "Stale resolve must not overwrite 0 after reset")

        // Case 2: concurrent install of a new session codec while old resolve() is in flight
        val freshCodec = E2eContent(identity = identity)
        val codecForReinstall =
            E2eContent(
                identity = identity,
                pinnedFingerprint = {
                    E2eContentHub.installForTest(freshCodec)
                    "different-fingerprint"
                },
            )
        E2eContentHub.installForTest(codecForReinstall)
        E2eContentHub.resolve(MsgType.PROMPT_OPENED, undecryptablePrompt, "p-race")
        assertEquals(1, codecForReinstall.unsealFailures)
        assertEquals(0, E2eContentHub.unsealFailuresFlow.value, "Stale resolve must not overwrite new session's 0")
    }

    @Test
    fun `install persists learned machine pubkeys to MachineKeyCache and preloads them on cold start`() {
        val persisted = mutableMapOf<String, String>()
        val cache =
            object : MachineKeyCache {
                override fun loadMachinePubkeys(): Map<String, String> = persisted.toMap()

                override fun saveMachinePubkeys(pubkeys: Map<String, String>) {
                    persisted.clear()
                    persisted.putAll(pubkeys)
                }

                override fun clearMachinePubkeys() {
                    persisted.clear()
                }
            }

        val machineKeyId = assertNotNull(EndpointIdentity.keyIdOfPubkey(machinePubkey))

        E2eContentHub.install(store, machineKeyCache = cache)
        E2eContentHub.observe(
            MsgType.MACHINES_UPDATE,
            buildJsonObject {
                put(
                    "upsert",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("machineId", JsonPrimitive("m1"))
                                put("pubkey", JsonPrimitive(machinePubkey))
                            },
                        )
                    },
                )
            },
        )
        assertEquals(mapOf("m1" to machinePubkey), persisted)

        // Simulate cold process restart: reset RAM codec, then reinstall with cache only (no WS frames).
        E2eContentHub.reset()
        val coldCodec = assertNotNull(E2eContentHub.install(store, machineKeyCache = cache))
        assertTrue(machineKeyId in coldCodec.knownKeyIds())
        assertNotNull(coldCodec.contentKey(machineKeyId))
    }
}
