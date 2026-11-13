package dev.j3pf.rp.data.crypto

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
import kotlin.test.assertTrue

/**
 * Resolución del contenido sellado contra el vector de la máquina: la app abre lo que la máquina selló y
 * deja intacto lo que no puede abrir.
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
    ) = E2eContent(identity(shared)) { pubkeys }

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

        val out = content().unsealEnvelope("prompt.open", body)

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
    fun `opens streaming text, previews and snapshots`() {
        val event =
            buildJsonObject {
                put("seq", JsonPrimitive(7))
                put("kind", JsonPrimitive("text"))
                put("text", sealedField("agent.event", null, "hola"))
                put("preview", sealedField("agent.event", null, "hol"))
            }
        val outEvent = content().unsealEnvelope("agent.event", event)
        assertEquals("hola", outEvent["text"]!!.jsonPrimitive.content)
        assertEquals("hol", outEvent["preview"]!!.jsonPrimitive.content)
        assertEquals(7, outEvent["seq"]!!.jsonPrimitive.content.toInt())

        val snapshot =
            buildJsonObject {
                put(
                    "messages",
                    buildJsonArray {
                        add(buildJsonObject { put("seq", JsonPrimitive(1)); put("lastPreview", sealedField("agent.snapshot", "1", "uno")) })
                    },
                )
            }
        val outSnapshot = content().unsealEnvelope("agent.snapshot", snapshot)
        assertEquals("uno", outSnapshot["messages"]!!.jsonArray.first().jsonObject["lastPreview"]!!.jsonPrimitive.content)
    }

    @Test
    fun `leaves the field sealed when the key is unknown or the AAD does not match`() {
        val body = buildJsonObject { put("title", sealedField("prompt.open", "P1", "secreto")) }

        // No machine key for that sender.
        val unknown = content(pubkeys = emptyMap()).unsealEnvelope("prompt.open", body)
        assertTrue(unknown["title"] is JsonObject)

        // Wrong shared secret: authentication fails, the sealed value is preserved.
        val wrong = content(shared = ByteArray(32) { 1 }).unsealEnvelope("prompt.open", body)
        assertTrue(wrong["title"] is JsonObject)

        // Moved to another type: the AAD no longer matches.
        val moved = content().unsealEnvelope("agent.event", body)
        assertTrue(moved["title"] is JsonObject)
    }

    @Test
    fun `unknown message types pass through untouched`() {
        val body = buildJsonObject { put("status", JsonPrimitive("working")) }
        assertEquals(body, content().unsealEnvelope("agent.status", body))
    }
}
