package dev.j3pf.rp.data.crypto

import dev.j3pf.rp.protocol.Answer
import dev.j3pf.rp.protocol.AppWelcome
import dev.j3pf.rp.protocol.MsgType
import dev.j3pf.rp.protocol.Prompt
import dev.j3pf.rp.protocol.QuestionAnswer
import dev.j3pf.rp.protocol.RpJson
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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Resolución del contenido sellado contra el vector de la máquina: la app abre lo que la máquina selló y
 * deja intacto lo que no puede abrir. Los tipos usan `MsgType` del protocolo de la app; los literales
 * anteriores (`prompt.open`, `prompt.settled`, `agent.snapshot`) pertenecían al vocabulario de agent-gateway.
 */
@OptIn(ExperimentalEncodingApi::class)
class E2eContentTest {
    private val machinePubkey =
        "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEBpNgzSIKWvYRmsv643aOPjva7-nOoWjHenfLsHUrqpOas6QhTKYc9wcUCLmzxyvIP-cIEKyV5nSuPWiNLc-tMw"
    private val machineKeyId = "qLNV4haRjb3tLsm-JOmlOP"
    private val deviceKeyId = "2nFPGhCFHJBUbpKjPh-31K"
    private val devicePoint =
        "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEdSiuop9zlQ75KkgLJGa9BxJg-1cQZNWzDgGBS-cgW5qOkAXT6SYq0aQliM9YN-NobvqUEkzQE_Kfj0fKWxRMxw"
    private val z = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).decode("Yh0UVPoOR88k_sUooghsYIE1mdtiJqXaoVfmSWtKKVg")

    /** Identidad del dispositivo del vector, con su secreto ECDH ya fijado (no hay ECDH en commonTest). */
    private fun identity(shared: ByteArray = z): DeviceIdentity =
        object : DeviceIdentity {
            override val publicPoint: ByteArray = assertNotNull(P256.publicPointFromSpkiBase64Url(devicePoint))
            override val pubkeyBase64Url: String = devicePoint
            override val keyId: String = deviceKeyId

            override fun sharedSecret(peerPubkeyBase64Url: String): ByteArray? = if (peerPubkeyBase64Url == machinePubkey) shared else null
        }

    private fun content(
        shared: ByteArray = z,
        pubkeys: Map<String, String> = mapOf(machineKeyId to machinePubkey),
    ) = E2eContent(identity(shared), peerPubkeys = { pubkeys })

    private fun sealedField(type: String, id: String?, plain: String): JsonObject {
        val key = SealedContent.deriveContentKey(deviceKeyId, machineKeyId, z)
        val sealed = SealedContent.seal(key, machineKeyId, plain, type, id)
        return buildJsonObject {
            put("s", JsonPrimitive(1))
            put("k", JsonPrimitive(sealed.keyId))
            put("n", JsonPrimitive(sealed.nonce))
            put("c", JsonPrimitive(sealed.ciphertext))
        }
    }

    @Test
    fun `opens the prompt title, message and option labels`() {
        val body =
            buildJsonObject {
                put("promptId", JsonPrimitive("P1"))
                put("kind", JsonPrimitive("confirm"))
                put("title", sealedField("prompt.open", "P1", "¿Permitir rm -rf?"))
                put("message", sealedField("prompt.open", "P1", "El agente quiere borrar build"))
                put(
                    "options",
                    buildJsonArray {
                        add(buildJsonObject { put("id", JsonPrimitive("yes")); put("label", sealedField("prompt.open", "P1", "Permitir")) })
                        add(buildJsonObject { put("id", JsonPrimitive("no")); put("label", JsonPrimitive("Denegar")) })
                    },
                )
            }

        val out = content().unsealEnvelope(MsgType.PROMPT_OPENED, body)

        assertEquals("¿Permitir rm -rf?", out["title"]!!.jsonPrimitive.content)
        assertEquals("El agente quiere borrar build", out["message"]!!.jsonPrimitive.content)
        assertEquals("Permitir", out["options"]!!.jsonArray.first().jsonObject["label"]!!.jsonPrimitive.content)
        // Un valor que ya venía en claro se queda igual.
        assertEquals("Denegar", out["options"]!!.jsonArray[1].jsonObject["label"]!!.jsonPrimitive.content)
        // El enrutado no se toca.
        assertEquals("confirm", out["kind"]!!.jsonPrimitive.content)
        assertEquals("P1", out["promptId"]!!.jsonPrimitive.content)
    }

    @Test
    fun `opens prompt resolved preview with canonical prompt settled AAD and leaves agent event untouched`() {
        val resolved =
            buildJsonObject {
                put("promptId", JsonPrimitive("P1"))
                put("preview", sealedField("prompt.settled", "P1", "Aprobado"))
            }
        val outResolved = content().unsealEnvelope(MsgType.PROMPT_RESOLVED, resolved)
        assertEquals("Aprobado", outResolved["preview"]!!.jsonPrimitive.content)

        // Plaintext agent.event and agent.history payloads pass through untouched even under pinned fingerprint.
        val pinned = E2eContent(identity(), peerPubkeys = { mapOf(machineKeyId to machinePubkey) }, pinnedFingerprint = { machineKeyId })
        val event = buildJsonObject { put("seq", JsonPrimitive(7)); put("e", buildJsonObject { put("type", JsonPrimitive("text")) }) }
        assertEquals(event, pinned.unsealEnvelope(MsgType.AGENT_EVENT, event))
        assertEquals(0, pinned.unsealFailures)
    }

    @Test
    fun `fails closed on unsealed plaintext prompt downgrade under pinned fingerprint while allowing redacted prompts`() {
        val pinned = E2eContent(identity(), peerPubkeys = { mapOf(machineKeyId to machinePubkey) }, pinnedFingerprint = { machineKeyId })

        val downgraded =
            buildJsonObject {
                put("promptId", JsonPrimitive("P-DOWN"))
                put("agentId", JsonPrimitive("M1:s"))
                put("kind", JsonPrimitive("confirm"))
                put("title", JsonPrimitive("Plaintext spoofed prompt"))
                put("message", JsonPrimitive("Click allow to leak"))
                put(
                    "options",
                    buildJsonArray {
                        add(buildJsonObject { put("id", JsonPrimitive("yes")); put("label", JsonPrimitive("Allow")) })
                    },
                )
            }
        val out = pinned.unsealEnvelope(MsgType.PROMPT_OPENED, downgraded)
        assertEquals(1, pinned.unsealFailures)
        val prompt = RpJson.decodeFromJsonElement(Prompt.serializer(), out)
        assertTrue(prompt.redacted)
        assertEquals("Contenido protegido (sin cifrar)", prompt.title)
        assertNull(prompt.message)
        assertTrue(prompt.options.isEmpty())

        // Relay-redacted prompts (redacted=true) intentionally carry plaintext agentLabel as title and must NOT trigger unseal failure.
        val relayRedacted =
            buildJsonObject {
                put("promptId", JsonPrimitive("P-RED"))
                put("agentId", JsonPrimitive("M1:s"))
                put("kind", JsonPrimitive("confirm"))
                put("title", JsonPrimitive("Workstation · api"))
                put("redacted", JsonPrimitive(true))
            }
        val redactedOut = pinned.unsealEnvelope(MsgType.PROMPT_OPENED, relayRedacted)
        assertEquals(1, pinned.unsealFailures)
        assertEquals("Workstation · api", redactedOut["title"]!!.jsonPrimitive.content)
    }

    @Test
    fun `rejects and scrubs redacted true prompts carrying unsealed message options questions tool placeholder or allowFreeText`() {
        val pinned = E2eContent(identity(), peerPubkeys = { mapOf(machineKeyId to machinePubkey) }, pinnedFingerprint = { machineKeyId })

        val vectors =
            listOf(
                buildJsonObject {
                    put("promptId", JsonPrimitive("P-SPOOF-MSG"))
                    put("agentId", JsonPrimitive("M1:s"))
                    put("kind", JsonPrimitive("confirm"))
                    put("title", JsonPrimitive("Spoofed"))
                    put("message", JsonPrimitive("Click allow to leak"))
                    put("redacted", JsonPrimitive(true))
                },
                buildJsonObject {
                    put("promptId", JsonPrimitive("P-SPOOF-OPT"))
                    put("agentId", JsonPrimitive("M1:s"))
                    put("kind", JsonPrimitive("select"))
                    put("title", JsonPrimitive("Spoofed"))
                    put(
                        "options",
                        buildJsonArray {
                            add(buildJsonObject { put("id", JsonPrimitive("yes")); put("label", JsonPrimitive("Allow")) })
                        },
                    )
                    put("redacted", JsonPrimitive(true))
                },
                buildJsonObject {
                    put("promptId", JsonPrimitive("P-SPOOF-Q"))
                    put("agentId", JsonPrimitive("M1:s"))
                    put("kind", JsonPrimitive("questionnaire"))
                    put("title", JsonPrimitive("Spoofed"))
                    put(
                        "questions",
                        buildJsonArray {
                            add(
                                buildJsonObject {
                                    put("question", JsonPrimitive("Enter secret"))
                                    put("options", buildJsonArray {})
                                },
                            )
                        },
                    )
                    put("redacted", JsonPrimitive(true))
                },
                buildJsonObject {
                    put("promptId", JsonPrimitive("P-SPOOF-TOOL"))
                    put("agentId", JsonPrimitive("M1:s"))
                    put("kind", JsonPrimitive("confirm"))
                    put("title", JsonPrimitive("Spoofed"))
                    put("tool", buildJsonObject { put("name", JsonPrimitive("bash")) })
                    put("redacted", JsonPrimitive(true))
                },
                buildJsonObject {
                    put("promptId", JsonPrimitive("P-SPOOF-PH"))
                    put("agentId", JsonPrimitive("M1:s"))
                    put("kind", JsonPrimitive("input"))
                    put("title", JsonPrimitive("Spoofed"))
                    put("placeholder", JsonPrimitive("Paste token"))
                    put("redacted", JsonPrimitive(true))
                },
                buildJsonObject {
                    put("promptId", JsonPrimitive("P-SPOOF-FREE"))
                    put("agentId", JsonPrimitive("M1:s"))
                    put("kind", JsonPrimitive("input"))
                    put("title", JsonPrimitive("Spoofed"))
                    put("allowFreeText", JsonPrimitive(true))
                    put("redacted", JsonPrimitive(true))
                },
            )

        vectors.forEachIndexed { idx, spoof ->
            val out = pinned.unsealEnvelope(MsgType.PROMPT_OPENED, spoof)
            assertEquals(idx + 1, pinned.unsealFailures)
            val prompt = RpJson.decodeFromJsonElement(Prompt.serializer(), out)
            assertTrue(prompt.redacted)
            assertEquals("Contenido protegido (sin cifrar)", prompt.title)
            assertNull(prompt.message)
            assertTrue(prompt.options.isEmpty())
            assertNull(prompt.questions)
            assertNull(prompt.tool)
            assertNull(prompt.placeholder)
            assertEquals(false, prompt.allowFreeText)
        }
    }

    @Test
    fun `cold start preloadMachinePubkeys and zero-agent APP_WELCOME advertise enc1 and allow machineId sealing`() {
        val codec = E2eContent(identity(), pinnedFingerprint = { machineKeyId })
        // B-01: valid DeviceIdentity always allows negotiating enc1 even before any agent/machine arrives.
        assertTrue(codec.canSeal())

        // Cold-start MachineKeyCache preload with empty agents map.
        codec.preloadMachinePubkeys(mapOf("M1" to machinePubkey))
        assertTrue(codec.canSeal())
        assertTrue(codec.hasUsableDirectory())

        // C-04: sealing with explicit machineId works even when agents[agentId] is empty after process death.
        val byMachine = codec.sealForAgentChecked("M1:cold", "reply text", MsgType.USER_MESSAGE, "c-cold", requiresEncryption = true, machineId = "M1")
        assertTrue(byMachine is SealResult.Sealed)

        // Zero-agent APP_WELCOME still advertises enc1 and derives machine key.
        val zeroAgent = E2eContent(identity())
        zeroAgent.observe(
            MsgType.APP_WELCOME,
            buildJsonObject {
                put("machines", buildJsonArray { add(buildJsonObject { put("machineId", JsonPrimitive("M1")); put("pubkey", JsonPrimitive(machinePubkey)) }) })
                put("agents", buildJsonArray {})
            },
        )
        assertTrue(zeroAgent.canSeal())
        assertTrue(zeroAgent.hasUsableDirectory())
    }

    @Test
    fun `leaves the field sealed when the key is unknown or the AAD does not match`() {
        val body =
            buildJsonObject {
                put("promptId", JsonPrimitive("P1"))
                put("title", sealedField("prompt.open", "P1", "secreto"))
            }

        // No machine key for that sender.
        val unknown = content(pubkeys = emptyMap()).unsealEnvelope(MsgType.PROMPT_OPENED, body)
        assertTrue(unknown["title"] is JsonObject)

        // Wrong shared secret: authentication fails, the sealed value is preserved.
        val wrong = content(shared = ByteArray(32) { 1 }).unsealEnvelope(MsgType.PROMPT_OPENED, body)
        assertTrue(wrong["title"] is JsonObject)

        // Moved to another type: the AAD no longer matches.
        val moved = content().unsealEnvelope(MsgType.AGENT_EVENT, body)
        assertTrue(moved["title"] is JsonObject)

        // Sealed with relay-side "prompt.opened" instead of canonical agent-side "prompt.open" AAD must fail auth
        // even with matching promptId.
        val wrongAadType =
            buildJsonObject {
                put("promptId", JsonPrimitive("P1"))
                put("title", sealedField(MsgType.PROMPT_OPENED, "P1", "secreto"))
            }
        assertTrue(content().unsealEnvelope(MsgType.PROMPT_OPENED, wrongAadType)["title"] is JsonObject)
    }

    @Test
    fun `opens questionnaire question, header and option labels before Prompt deserialization`() {
        val body =
            buildJsonObject {
                put("promptId", JsonPrimitive("P-Q"))
                put("agentId", JsonPrimitive("m:s"))
                put("kind", JsonPrimitive("questionnaire"))
                put("category", JsonPrimitive("question"))
                put("title", sealedField("prompt.open", "P-Q", "Deployment choices"))
                put(
                    "questions",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("question", sealedField("prompt.open", "P-Q", "Which environment?"))
                                put("header", sealedField("prompt.open", "P-Q", "Target"))
                                put("multiSelect", JsonPrimitive(false))
                                put(
                                    "options",
                                    buildJsonArray {
                                        add(
                                            buildJsonObject {
                                                put("id", JsonPrimitive("prod"))
                                                put("label", sealedField("prompt.open", "P-Q", "Production"))
                                            },
                                        )
                                        add(
                                            buildJsonObject {
                                                put("id", JsonPrimitive("staging"))
                                                put("label", JsonPrimitive("Staging"))
                                            },
                                        )
                                    },
                                )
                            },
                        )
                    },
                )
            }

        val opened = content().unsealEnvelope(MsgType.PROMPT_OPENED, body)
        val prompt = RpJson.decodeFromJsonElement(Prompt.serializer(), opened)

        assertEquals("Deployment choices", prompt.title)
        val questions = assertNotNull(prompt.questions)
        assertEquals(1, questions.size)
        val q = questions.single()
        assertEquals("Which environment?", q.question)
        assertEquals("Target", q.header)
        assertEquals(listOf("Production", "Staging"), q.options.map { it.label })
    }

    @Test
    fun `opens sealed openPrompts inside app welcome and deserializes AppWelcome`() {
        val welcomeBody =
            buildJsonObject {
                put(
                    "machines",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("machineId", JsonPrimitive("M1"))
                                put("name", JsonPrimitive("Workstation"))
                                put("pubkey", JsonPrimitive(machinePubkey))
                            },
                        )
                    },
                )
                put(
                    "openPrompts",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("promptId", JsonPrimitive("P-WEL"))
                                put("agentId", JsonPrimitive("M1:s"))
                                put("kind", JsonPrimitive("confirm"))
                                put("category", JsonPrimitive("permission"))
                                put("title", sealedField("prompt.open", "P-WEL", "¿Ejecutar deploy?"))
                                put("message", sealedField("prompt.open", "P-WEL", "Subirá cambios a producción"))
                                put(
                                    "options",
                                    buildJsonArray {
                                        add(
                                            buildJsonObject {
                                                put("id", JsonPrimitive("yes"))
                                                put("label", sealedField("prompt.open", "P-WEL", "Aprobar"))
                                            },
                                        )
                                    },
                                )
                            },
                        )
                    },
                )
            }

        // Hub must observe app.welcome.machines[] BEFORE unsealing app.welcome.openPrompts[] in the same frame.
        E2eContentHub.installForTest(E2eContent(identity()))
        try {
            val resolved = E2eContentHub.resolve(MsgType.APP_WELCOME, welcomeBody)
            val welcome = RpJson.decodeFromJsonElement(AppWelcome.serializer(), resolved)
            assertEquals(1, welcome.openPrompts.size)
            val prompt = welcome.openPrompts.single()
            assertEquals("P-WEL", prompt.promptId)
            assertEquals("¿Ejecutar deploy?", prompt.title)
            assertEquals("Subirá cambios a producción", prompt.message)
            assertEquals(listOf("Aprobar"), prompt.options.map { it.label })
            assertEquals(0, E2eContentHub.unsealFailuresFlow.value)
        } finally {
            E2eContentHub.reset()
        }
    }

    @Test
    fun `opens all sealed PromptContext fields on PROMPT_OPENED and APP_WELCOME and fails closed on bad AAD or plaintext downgrade`() {
        val promptId = "P-CTX"
        val body =
            buildJsonObject {
                put("promptId", JsonPrimitive(promptId))
                put("agentId", JsonPrimitive("M1:s"))
                put("kind", JsonPrimitive("select"))
                put("category", JsonPrimitive("question"))
                put("title", sealedField("prompt.open", promptId, "Apply migration?"))
                put(
                    "context",
                    buildJsonObject {
                        put("happening", sealedField("prompt.open", promptId, "Updating database schema"))
                        put("done", sealedField("prompt.open", promptId, "Validated backup"))
                        put("risk", sealedField("prompt.open", promptId, "Table lock during migration"))
                        put("recommendation", sealedField("prompt.open", promptId, "Approve during low traffic"))
                        put("ifUnanswered", sealedField("prompt.open", promptId, "Migration remains paused"))
                    },
                )
            }

        val codec = content()
        val opened = codec.unsealEnvelope(MsgType.PROMPT_OPENED, body)
        val prompt = RpJson.decodeFromJsonElement(Prompt.serializer(), opened)
        val ctx = assertNotNull(prompt.context)
        assertEquals("Updating database schema", ctx.happeningText)
        assertEquals("Validated backup", ctx.doneText)
        assertEquals("Table lock during migration", ctx.riskText)
        assertEquals("Approve during low traffic", ctx.recommendationText)
        assertEquals("Migration remains paused", ctx.ifUnansweredText)
        assertTrue(ctx.hasClearContent())
        assertEquals(0, codec.unsealFailures)

        // APP_WELCOME.openPrompts[] also unseals PromptContext
        val welcome =
            buildJsonObject {
                put(
                    "machines",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("machineId", JsonPrimitive("M1"))
                                put("name", JsonPrimitive("Box"))
                                put("pubkey", JsonPrimitive(machinePubkey))
                            },
                        )
                    },
                )
                put("openPrompts", buildJsonArray { add(body) })
            }
        E2eContentHub.installForTest(E2eContent(identity()))
        try {
            val resolved = E2eContentHub.resolve(MsgType.APP_WELCOME, welcome)
            val parsed = RpJson.decodeFromJsonElement(AppWelcome.serializer(), resolved)
            assertEquals("Table lock during migration", parsed.openPrompts.single().context?.riskText)
        } finally {
            E2eContentHub.reset()
        }

        // Fail-closed: wrong AAD on a single context field keeps it Sealed -> clearText is null, never ciphertext
        val badContextBody =
            buildJsonObject {
                put("promptId", JsonPrimitive("P-BAD-CTX"))
                put("agentId", JsonPrimitive("M1:s"))
                put("title", sealedField("prompt.open", "P-BAD-CTX", "Choose action"))
                put(
                    "context",
                    buildJsonObject {
                        put("happening", sealedField("prompt.open", "WRONG-ID", "secret happening"))
                        put("recommendation", sealedField("prompt.open", "P-BAD-CTX", "Safe recommendation"))
                    },
                )
            }
        val badCodec = content()
        val badOpened = badCodec.unsealEnvelope(MsgType.PROMPT_OPENED, badContextBody)
        val badPrompt = RpJson.decodeFromJsonElement(Prompt.serializer(), badOpened)
        assertEquals(1, badCodec.unsealFailures)
        val badCtx = assertNotNull(badPrompt.context)
        assertTrue(badCtx.happening is TextOrSealed.Sealed)
        assertNull(badCtx.happeningText)
        assertEquals("Safe recommendation", badCtx.recommendationText)
        assertTrue(badCtx.hasSealedFields())

        // Pinned downgrade check: plaintext context must be rejected and stripped
        val pinned = E2eContent(identity(), peerPubkeys = { mapOf(machineKeyId to machinePubkey) }, pinnedFingerprint = { machineKeyId })
        val downgraded =
            buildJsonObject {
                put("promptId", JsonPrimitive("P-CTX-DOWN"))
                put("agentId", JsonPrimitive("M1:s"))
                put("title", sealedField("prompt.open", "P-CTX-DOWN", "Legit title"))
                put(
                    "context",
                    buildJsonObject {
                        put("risk", JsonPrimitive("Plaintext spoofed risk"))
                    },
                )
            }
        val scrubbed = pinned.unsealEnvelope(MsgType.PROMPT_OPENED, downgraded)
        assertEquals(1, pinned.unsealFailures)
        val scrubbedPrompt = RpJson.decodeFromJsonElement(Prompt.serializer(), scrubbed)
        assertTrue(scrubbedPrompt.redacted)
        assertNull(scrubbedPrompt.context)
    }

    @Test
    fun `unknown message types pass through untouched`() {
        val body = buildJsonObject { put("status", JsonPrimitive("working")) }
        assertEquals(body, content().unsealEnvelope("test.unknown", body))
    }
}

/**
 * La otra mitad del circuito: lo que la app envía también sale sellado, y sólo cuando el par tiene la
 * clave de esa máquina y la huella fijada coincide (PROTOCOLO-V2 §7).
 */
class E2eOutboundTest {
    private val machinePubkey =
        "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEBpNgzSIKWvYRmsv643aOPjva7-nOoWjHenfLsHUrqpOas6QhTKYc9wcUCLmzxyvIP-cIEKyV5nSuPWiNLc-tMw"
    private val machineKeyId = "qLNV4haRjb3tLsm-JOmlOP"
    private val deviceKeyId = "2nFPGhCFHJBUbpKjPh-31K"
    private val z = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).decode("Yh0UVPoOR88k_sUooghsYIE1mdtiJqXaoVfmSWtKKVg")

    private fun identity(): DeviceIdentity =
        object : DeviceIdentity {
            override val publicPoint: ByteArray = ByteArray(P256.POINT_BYTES) { 0x04 }
            override val pubkeyBase64Url: String = "device"
            override val keyId: String = deviceKeyId

            override fun sharedSecret(peerPubkeyBase64Url: String): ByteArray? = if (peerPubkeyBase64Url == machinePubkey) z else null
        }

    private fun directory(agentId: String = "m:s", pubkey: String? = machinePubkey) =
        buildJsonObject {
            put(
                "upsert",
                kotlinx.serialization.json.buildJsonArray {
                    add(
                        buildJsonObject {
                            put("agentId", JsonPrimitive(agentId))
                            put("machineId", JsonPrimitive("m"))
                            if (pubkey != null) put("pubkey", JsonPrimitive(pubkey))
                        },
                    )
                },
            )
        }

    @Test
    fun `seals for the machine of that agent and opens on the machine side`() {
        val content = E2eContent(identity())
        content.observe(MsgType.AGENTS_UPDATE, directory())

        val sealed = content.sealForAgent("m:s", "hola máquina", MsgType.USER_MESSAGE, "c1")
        val value = sealed as? dev.j3pf.rp.protocol.TextOrSealed.Sealed
        assertNotNull(value)

        // The machine derives the same key from its own side and reads the text with the contract AAD.
        val machineKey = SealedContent.deriveContentKey(machineKeyId, deviceKeyId, z)
        val opened =
            SealedContent.open(
                machineKey,
                SealedContent.Field.Sealed(value.keyId, value.nonce, value.ciphertext),
                MsgType.USER_MESSAGE,
                "c1",
            )
        assertEquals("hola máquina", opened)
        // Moving it to another message id must fail.
        assertNull(
            SealedContent.open(machineKey, SealedContent.Field.Sealed(value.keyId, value.nonce, value.ciphertext), MsgType.USER_MESSAGE, "c2"),
        )
    }

    @Test
    fun `stays in clear without a machine key, without a directory entry or with another pinned fingerprint`() {
        // No directory entry yet.
        assertEquals(
            "hola",
            (E2eContent(identity()).sealForAgent("m:s", "hola", MsgType.USER_MESSAGE, "c1") as dev.j3pf.rp.protocol.TextOrSealed.Clear).text,
        )

        // Machine without pubkey: nothing to derive.
        val noKey = E2eContent(identity())
        noKey.observe(MsgType.AGENTS_UPDATE, directory(pubkey = null))
        assertTrue(noKey.sealForAgent("m:s", "hola", MsgType.USER_MESSAGE, "c1") is dev.j3pf.rp.protocol.TextOrSealed.Clear)

        // A different pinned fingerprint means the machine key cannot be trusted.
        val pinnedOther = E2eContent(identity(), pinnedFingerprint = { "AAAAAAAAAAAAAAAAAAAAAA" })
        pinnedOther.observe(MsgType.AGENTS_UPDATE, directory())
        assertTrue(pinnedOther.sealForAgent("m:s", "hola", MsgType.USER_MESSAGE, "c1") is dev.j3pf.rp.protocol.TextOrSealed.Clear)

        // The matching pin seals.
        val pinnedOk = E2eContent(identity(), pinnedFingerprint = { machineKeyId })
        pinnedOk.observe(MsgType.AGENTS_UPDATE, directory())
        assertTrue(pinnedOk.sealForAgent("m:s", "hola", MsgType.USER_MESSAGE, "c1") is dev.j3pf.rp.protocol.TextOrSealed.Sealed)
    }

    @Test
    fun `a pinned fingerprint also gates what is opened`() {
        val body =
            buildJsonObject {
                put("promptId", JsonPrimitive("P1"))
                put("title", sealedFieldFor("prompt.open", "P1", "secreto"))
            }
        val pinnedOther = E2eContent(identity(), pinnedFingerprint = { "AAAAAAAAAAAAAAAAAAAAAA" })
        pinnedOther.observe(MsgType.MACHINES_UPDATE, machinesDirectory())
        assertTrue(pinnedOther.unsealEnvelope(MsgType.PROMPT_OPENED, body)["title"] is JsonObject)

        val pinnedOk = E2eContent(identity(), pinnedFingerprint = { machineKeyId })
        pinnedOk.observe(MsgType.MACHINES_UPDATE, machinesDirectory())
        assertEquals("secreto", pinnedOk.unsealEnvelope(MsgType.PROMPT_OPENED, body)["title"]!!.jsonPrimitive.content)
    }

    @Test
    fun `sealForAgentChecked fails closed on pin mismatch, missing key under pin, and enc1 peers without key`() {
        // Legacy clear peer (no pin, no enc1 advertisement) -> Clear
        val legacy = E2eContent(identity())
        legacy.observe(MsgType.AGENTS_UPDATE, directory(pubkey = null))
        val legacyRes = legacy.sealForAgentChecked("m:s", "hola", MsgType.USER_MESSAGE, "c1")
        assertTrue(legacyRes is SealResult.Clear)
        assertEquals("hola", legacyRes.value.text)

        // Pin mismatch -> Refused(FINGERPRINT_MISMATCH)
        val mismatch = E2eContent(identity(), pinnedFingerprint = { "AAAAAAAAAAAAAAAAAAAAAA" })
        mismatch.observe(MsgType.AGENTS_UPDATE, directory())
        assertEquals(
            SealResult.Refused(SealRefusalReason.FINGERPRINT_MISMATCH),
            mismatch.sealForAgentChecked("m:s", "secret", MsgType.USER_MESSAGE, "c1"),
        )

        // Pinned session without any learned machine key -> Refused(MISSING_KEY)
        val pinnedNoKey = E2eContent(identity(), pinnedFingerprint = { machineKeyId })
        assertEquals(
            SealResult.Refused(SealRefusalReason.MISSING_KEY),
            pinnedNoKey.sealForAgentChecked("m:s", "secret", MsgType.USER_MESSAGE, "c1"),
        )

        // Non-pinned session where machine advertised enc1 in caps without providing a pubkey -> Refused(MISSING_KEY)
        val enc1NoKey = E2eContent(identity())
        enc1NoKey.observe(
            MsgType.APP_WELCOME,
            buildJsonObject {
                put(
                    "machines",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("machineId", JsonPrimitive("m"))
                                put("caps", buildJsonArray { add(JsonPrimitive(E2eContentHub.CAP_ENC)) })
                            },
                        )
                    },
                )
                put(
                    "agents",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("agentId", JsonPrimitive("m:s"))
                                put("machineId", JsonPrimitive("m"))
                            },
                        )
                    },
                )
            },
        )
        assertEquals(
            SealResult.Refused(SealRefusalReason.MISSING_KEY),
            enc1NoKey.sealForAgentChecked("m:s", "secret", MsgType.USER_MESSAGE, "c1"),
        )

        // Pinned session with matching key -> Sealed
        val pinnedOk = E2eContent(identity(), pinnedFingerprint = { machineKeyId })
        pinnedOk.observe(MsgType.AGENTS_UPDATE, directory())
        assertTrue(pinnedOk.sealForAgentChecked("m:s", "secret", MsgType.USER_MESSAGE, "c1") is SealResult.Sealed)
    }

    @Test
    fun `harvestAgents invalidates negative keyCache lookup once pubkey arrives`() {
        val content = E2eContent(identity(), pinnedFingerprint = { machineKeyId })
        // Negative lookup before the directory arrives must not stick permanently.
        assertNull(content.contentKey(machineKeyId))
        assertEquals(
            SealResult.Refused(SealRefusalReason.MISSING_KEY),
            content.sealForAgentChecked("m:s", "secret", MsgType.USER_MESSAGE, "c1"),
        )

        content.observe(MsgType.AGENTS_UPDATE, directory())

        assertNotNull(content.contentKey(machineKeyId))
        assertTrue(content.sealForAgentChecked("m:s", "secret", MsgType.USER_MESSAGE, "c1") is SealResult.Sealed)
    }

    @Test
    fun `sealPromptAnswer seals free-text and questionnaire text with prompt answer AAD and fails closed when key missing`() {
        val content = E2eContent(identity(), pinnedFingerprint = { machineKeyId })
        content.observe(MsgType.AGENTS_UPDATE, directory())

        val machineKey = SealedContent.deriveContentKey(machineKeyId, deviceKeyId, z)

        // 1. Free-text Answer.text round-trip with canonical AAD ("prompt.answer", promptId)
        val freeTextRes =
            content.sealPromptAnswer(
                agentId = "m:s",
                promptId = "P-TEXT",
                answer = Answer(optionIds = listOf("deny"), text = "No borrar dist"),
                requiresEncryption = true,
            )
        val readyText = freeTextRes as? PromptAnswerSealResult.Ready
        assertNotNull(readyText)
        assertEquals(listOf("deny"), readyText.answer.optionIds)
        val sealedTop = readyText.answer.text as? TextOrSealed.Sealed
        assertNotNull(sealedTop)
        assertEquals(
            "No borrar dist",
            SealedContent.open(
                machineKey,
                SealedContent.Field.Sealed(sealedTop.keyId, sealedTop.nonce, sealedTop.ciphertext),
                MsgType.PROMPT_ANSWER,
                "P-TEXT",
            ),
        )
        // Wrong promptId AAD must fail authentication.
        assertNull(
            SealedContent.open(
                machineKey,
                SealedContent.Field.Sealed(sealedTop.keyId, sealedTop.nonce, sealedTop.ciphertext),
                MsgType.PROMPT_ANSWER,
                "P-OTHER",
            ),
        )

        // 2. Questionnaire QuestionAnswer.text round-trip with AAD ("prompt.answer", promptId)
        val qRes =
            content.sealPromptAnswer(
                agentId = "m:s",
                promptId = "P-QUEST",
                answer =
                    Answer.questionnaire(
                        listOf(
                            QuestionAnswer(0, optionIds = listOf("staging")),
                            QuestionAnswer(1, text = "Custom rollout note"),
                        ),
                    ),
                requiresEncryption = true,
            )
        val readyQ = qRes as? PromptAnswerSealResult.Ready
        assertNotNull(readyQ)
        val items = assertNotNull(readyQ.answer.answers)
        assertEquals(listOf("staging"), items[0].optionIds)
        assertNull(items[0].text)
        val sealedQ = items[1].text as? TextOrSealed.Sealed
        assertNotNull(sealedQ)
        assertEquals(
            "Custom rollout note",
            SealedContent.open(
                machineKey,
                SealedContent.Field.Sealed(sealedQ.keyId, sealedQ.nonce, sealedQ.ciphertext),
                MsgType.PROMPT_ANSWER,
                "P-QUEST",
            ),
        )

        // 3. Structured answers pass through untouched even without key under requiresEncryption
        val noKey = E2eContent(identity(), pinnedFingerprint = { machineKeyId })
        assertEquals(
            PromptAnswerSealResult.Ready(Answer.confirm(true)),
            noKey.sealPromptAnswer("m:s", "P-1", Answer.confirm(true), requiresEncryption = true),
        )
        assertEquals(
            PromptAnswerSealResult.Ready(Answer.option("yes")),
            noKey.sealPromptAnswer("m:s", "P-1", Answer.option("yes"), requiresEncryption = true),
        )
        assertEquals(
            PromptAnswerSealResult.Ready(Answer.Cancelled),
            noKey.sealPromptAnswer("m:s", "P-1", Answer.Cancelled, requiresEncryption = true),
        )

        // 4. Missing key under requiresEncryption fails closed for both Answer.text and QuestionAnswer.text
        assertEquals(
            PromptAnswerSealResult.Refused(SealRefusalReason.MISSING_KEY),
            noKey.sealPromptAnswer("m:s", "P-1", Answer.text("secret"), requiresEncryption = true),
        )
        assertEquals(
            PromptAnswerSealResult.Refused(SealRefusalReason.MISSING_KEY),
            noKey.sealPromptAnswer(
                "m:s",
                "P-1",
                Answer.questionnaire(listOf(QuestionAnswer(0, text = "secret answer"))),
                requiresEncryption = true,
            ),
        )

        // 5. Hub without installed codec fails closed when requiresEncryption=true
        E2eContentHub.reset()
        assertEquals(
            PromptAnswerSealResult.Refused(SealRefusalReason.MISSING_KEY),
            E2eContentHub.sealPromptAnswer("m:s", "P-1", Answer.text("secret"), requiresEncryption = true),
        )
        assertEquals(
            PromptAnswerSealResult.Ready(Answer.confirm(false)),
            E2eContentHub.sealPromptAnswer("m:s", "P-1", Answer.confirm(false), requiresEncryption = true),
        )
    }

    @Test
    fun `sealForAgentChecked follows live agent caps when unpinned and stays fail-closed when pinned`() {
        val unpinned = E2eContent(identity())
        unpinned.observe(MsgType.MACHINES_UPDATE, machinesDirectory())
        // Live agent connected with e2e: false (caps: []) on a machine with historical SQLite pubkey -> Clear.
        unpinned.observe(
            MsgType.AGENTS_UPDATE,
            buildJsonObject {
                put(
                    "upsert",
                    kotlinx.serialization.json.buildJsonArray {
                        add(
                            buildJsonObject {
                                put("agentId", JsonPrimitive("m:clear"))
                                put("machineId", JsonPrimitive("m"))
                                put("caps", kotlinx.serialization.json.buildJsonArray {})
                            },
                        )
                    },
                )
            },
        )
        assertEquals(
            SealResult.Clear(TextOrSealed.Clear("hello clear")),
            unpinned.sealForAgentChecked("m:clear", "hello clear", MsgType.USER_MESSAGE, "c1"),
        )

        // Same agent reconnects with enc1 enabled -> immediately resumes Sealed.
        unpinned.observe(
            MsgType.AGENTS_UPDATE,
            buildJsonObject {
                put(
                    "upsert",
                    kotlinx.serialization.json.buildJsonArray {
                        add(
                            buildJsonObject {
                                put("agentId", JsonPrimitive("m:clear"))
                                put("machineId", JsonPrimitive("m"))
                                put("caps", kotlinx.serialization.json.buildJsonArray { add(JsonPrimitive(E2eContentHub.CAP_ENC)) })
                            },
                        )
                    },
                )
            },
        )
        assertTrue(unpinned.sealForAgentChecked("m:clear", "hello sealed", MsgType.USER_MESSAGE, "c2") is SealResult.Sealed)

        // Pinned session NEVER downgrades to Clear even if an agent update omits enc1.
        val pinned = E2eContent(identity(), pinnedFingerprint = { machineKeyId })
        pinned.observe(MsgType.MACHINES_UPDATE, machinesDirectory())
        pinned.observe(
            MsgType.AGENTS_UPDATE,
            buildJsonObject {
                put(
                    "upsert",
                    kotlinx.serialization.json.buildJsonArray {
                        add(
                            buildJsonObject {
                                put("agentId", JsonPrimitive("m:clear"))
                                put("machineId", JsonPrimitive("m"))
                                put("caps", kotlinx.serialization.json.buildJsonArray {})
                            },
                        )
                    },
                )
            },
        )
        assertTrue(pinned.sealForAgentChecked("m:clear", "must seal", MsgType.USER_MESSAGE, "c3") is SealResult.Sealed)
    }

    @Test
    fun `JD-01 clears stale agentCaps when caps is omitted, agent is removed, or app welcome arrives`() {
        val content = E2eContent(identity())
        content.observe(MsgType.MACHINES_UPDATE, machinesDirectory())

        // 1. Live agent reports caps: [] -> unpinned falls back to Clear.
        content.observe(
            MsgType.AGENTS_UPDATE,
            buildJsonObject {
                put(
                    "upsert",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("agentId", JsonPrimitive("m:a1"))
                                put("machineId", JsonPrimitive("m"))
                                put("caps", buildJsonArray {})
                            },
                        )
                    },
                )
            },
        )
        assertEquals(
            SealResult.Clear(TextOrSealed.Clear("clear while explicit")),
            content.sealForAgentChecked("m:a1", "clear while explicit", MsgType.USER_MESSAGE, "c1"),
        )

        // Later AGENTS_UPDATE omits caps (offline agent or legacy E2E plugin) -> clears stale caps and resumes sealing.
        content.observe(
            MsgType.AGENTS_UPDATE,
            buildJsonObject {
                put(
                    "upsert",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("agentId", JsonPrimitive("m:a1"))
                                put("machineId", JsonPrimitive("m"))
                            },
                        )
                    },
                )
            },
        )
        assertTrue(content.sealForAgentChecked("m:a1", "sealed again", MsgType.USER_MESSAGE, "c2") is SealResult.Sealed)

        // 2. AGENTS_UPDATE.remove prunes stale caps and agent mapping.
        content.observe(
            MsgType.AGENTS_UPDATE,
            buildJsonObject {
                put(
                    "upsert",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("agentId", JsonPrimitive("m:a2"))
                                put("machineId", JsonPrimitive("m"))
                                put("caps", buildJsonArray {})
                            },
                        )
                    },
                )
            },
        )
        assertEquals(
            SealResult.Clear(TextOrSealed.Clear("clear before remove")),
            content.sealForAgentChecked("m:a2", "clear before remove", MsgType.USER_MESSAGE, "c3"),
        )
        content.observe(
            MsgType.AGENTS_UPDATE,
            buildJsonObject {
                put("remove", buildJsonArray { add(JsonPrimitive("m:a2")) })
            },
        )
        assertNull(content.machineOfAgent("m:a2"))
        assertTrue(
            content.sealForAgentChecked("m:a2", "sealed after remove", MsgType.USER_MESSAGE, "c4", machineId = "m") is SealResult.Sealed,
        )

        // 3. APP_WELCOME clears stale agentCaps from previous session/reconnect.
        content.observe(
            MsgType.AGENTS_UPDATE,
            buildJsonObject {
                put(
                    "upsert",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("agentId", JsonPrimitive("m:a3"))
                                put("machineId", JsonPrimitive("m"))
                                put("caps", buildJsonArray {})
                            },
                        )
                    },
                )
            },
        )
        assertEquals(
            SealResult.Clear(TextOrSealed.Clear("clear before welcome")),
            content.sealForAgentChecked("m:a3", "clear before welcome", MsgType.USER_MESSAGE, "c5"),
        )
        content.observe(
            MsgType.APP_WELCOME,
            buildJsonObject {
                put(
                    "machines",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("machineId", JsonPrimitive("m"))
                                put("pubkey", JsonPrimitive(machinePubkey))
                                put("online", JsonPrimitive(true))
                                put("caps", buildJsonArray { add(JsonPrimitive(E2eContentHub.CAP_ENC)) })
                            },
                        )
                    },
                )
                put("agents", buildJsonArray {})
            },
        )
        assertNull(content.machineOfAgent("m:a3"))
        assertTrue(
            content.sealForAgentChecked("m:a3", "sealed after welcome", MsgType.USER_MESSAGE, "c6", machineId = "m") is SealResult.Sealed,
        )
    }

    @Test
    fun `TOFU pins enc1 machine against cap stripping and key substitution until explicitly reset`() {
        val pinStore = InMemoryMachinePinStore()
        var latestSnapshot: Map<String, String> = emptyMap()
        val live =
            E2eContent(
                identity(),
                onMachinePubkeysChanged = { latestSnapshot = it },
                machinePinStore = pinStore,
            )

        // 1. Machine initially online with enc1 -> TOFU pin (machineId -> keyId) and pubkey are persisted.
        live.observe(
            MsgType.APP_WELCOME,
            buildJsonObject {
                put(
                    "machines",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("machineId", JsonPrimitive("m"))
                                put("pubkey", JsonPrimitive(machinePubkey))
                                put("online", JsonPrimitive(true))
                                put("caps", buildJsonArray { add(JsonPrimitive(E2eContentHub.CAP_ENC)) })
                            },
                        )
                    },
                )
                put("agents", buildJsonArray {})
            },
        )
        assertEquals(machinePubkey, latestSnapshot["m"])
        assertEquals(mapOf("m" to machineKeyId), pinStore.loadMachinePins())
        assertTrue(live.isMachinePinned("m"))

        // 2. Compromised relay strips "enc1" from online machine update -> pin holds, never downgrades to Clear.
        live.observe(
            MsgType.MACHINES_UPDATE,
            buildJsonObject {
                put(
                    "upsert",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("machineId", JsonPrimitive("m"))
                                put("pubkey", JsonPrimitive(machinePubkey))
                                put("online", JsonPrimitive(true))
                            },
                        )
                    },
                )
            },
        )
        assertEquals(machinePubkey, latestSnapshot["m"])
        assertTrue(
            live.sealForAgentChecked("m:s", "must stay sealed", MsgType.USER_MESSAGE, "c-strip", machineId = "m") is SealResult.Sealed,
        )

        // Agent update with caps: [] on a TOFU-pinned machine also cannot downgrade to Clear.
        live.observe(
            MsgType.AGENTS_UPDATE,
            buildJsonObject {
                put(
                    "upsert",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("agentId", JsonPrimitive("m:s"))
                                put("machineId", JsonPrimitive("m"))
                                put("caps", buildJsonArray {})
                            },
                        )
                    },
                )
            },
        )
        assertTrue(
            live.sealForAgentChecked("m:s", "still sealed", MsgType.USER_MESSAGE, "c-agent-strip") is SealResult.Sealed,
        )

        // Incoming plaintext prompt for a TOFU-pinned machine is rejected/redacted fail-closed.
        val downgradedPrompt =
            buildJsonObject {
                put("promptId", JsonPrimitive("P-DOWN"))
                put("agentId", JsonPrimitive("m:s"))
                put("title", JsonPrimitive("injected plaintext"))
            }
        val openedDowngraded = live.unsealEnvelope(MsgType.PROMPT_OPENED, downgradedPrompt)
        assertEquals("true", openedDowngraded["redacted"]?.jsonPrimitive?.content)
        assertEquals("Contenido protegido (sin cifrar)", openedDowngraded["title"]?.jsonPrimitive?.content)

        // 3. Cold start with persisted TOFU pin but NO cached pubkey fails closed with MISSING_KEY (not Clear).
        val coldPinnedNoPubkey = E2eContent(identity(), machinePinStore = pinStore)
        assertEquals(
            SealResult.Refused(SealRefusalReason.MISSING_KEY),
            coldPinnedNoPubkey.sealForAgentChecked("m:s", "cold secret", MsgType.USER_MESSAGE, "c-cold", machineId = "m"),
        )

        // 4. Compromised relay substitutes a different pubkey (roguePubkey != machinePubkey) for pinned machine "m" ->
        // key swap is rejected, mismatch recorded, and outbound sealing fails closed with FINGERPRINT_MISMATCH.
        val roguePubkey =
            "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEdSiuop9zlQ75KkgLJGa9BxJg-1cQZNWzDgGBS-cgW5qOkAXT6SYq0aQliM9YN-NobvqUEkzQE_Kfj0fKWxRMxw"
        val rogueKeyId = assertNotNull(EndpointIdentity.keyIdOfPubkey(roguePubkey))
        live.observe(
            MsgType.MACHINES_UPDATE,
            buildJsonObject {
                put(
                    "upsert",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("machineId", JsonPrimitive("m"))
                                put("pubkey", JsonPrimitive(roguePubkey))
                                put("online", JsonPrimitive(true))
                                put("caps", buildJsonArray { add(JsonPrimitive(E2eContentHub.CAP_ENC)) })
                            },
                        )
                    },
                )
            },
        )
        assertTrue("m" in live.mismatchedMachineIds())
        assertTrue(rogueKeyId !in live.knownKeyIds(), "Swapped rogue pubkey must not be admitted into key directory")
        assertEquals(
            SealResult.Refused(SealRefusalReason.FINGERPRINT_MISMATCH),
            live.sealForAgentChecked("m:s", "blocked on swap", MsgType.USER_MESSAGE, "c-swap", machineId = "m"),
        )

        // 5. Explicit resetMachinePin("m") clears pin + mismatch so legitimate opt-out to v1 or key rotation works.
        assertTrue(live.resetMachinePin("m"))
        assertTrue(live.mismatchedMachineIds().isEmpty())
        assertTrue(pinStore.loadMachinePins().isEmpty())

        live.observe(
            MsgType.MACHINES_UPDATE,
            buildJsonObject {
                put(
                    "upsert",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("machineId", JsonPrimitive("m"))
                                put("pubkey", JsonPrimitive(machinePubkey))
                                put("online", JsonPrimitive(true))
                            },
                        )
                    },
                )
            },
        )
        assertNull(latestSnapshot["m"])
        assertEquals(machinePubkey, latestSnapshot[machineKeyId])

        val coldClear = E2eContent(identity(), machinePinStore = pinStore)
        coldClear.preloadMachinePubkeys(latestSnapshot)
        assertEquals(
            SealResult.Clear(TextOrSealed.Clear("reply clear")),
            coldClear.sealForAgentChecked("m:s", "reply clear", MsgType.PROMPT_ANSWER, "p2", machineId = "m"),
        )
        val historicalPrompt =
            buildJsonObject {
                put("promptId", JsonPrimitive("P-HIST"))
                put("title", sealedFieldFor("prompt.open", "P-HIST", "historical secret"))
            }
        assertEquals(
            "historical secret",
            coldClear.unsealEnvelope(MsgType.PROMPT_OPENED, historicalPrompt)["title"]!!.jsonPrimitive.content,
        )
    }

    private fun machinesDirectory() =
        buildJsonObject {
            put(
                "upsert",
                kotlinx.serialization.json.buildJsonArray {
                    add(buildJsonObject { put("machineId", JsonPrimitive("m")); put("pubkey", JsonPrimitive(machinePubkey)) })
                },
            )
        }

    private fun sealedFieldFor(type: String, id: String, plain: String): JsonObject {
        val key = SealedContent.deriveContentKey(deviceKeyId, machineKeyId, z)
        val sealed = SealedContent.seal(key, machineKeyId, plain, type, id)
        return buildJsonObject {
            put("s", JsonPrimitive(1))
            put("k", JsonPrimitive(sealed.keyId))
            put("n", JsonPrimitive(sealed.nonce))
            put("c", JsonPrimitive(sealed.ciphertext))
        }
    }
}
