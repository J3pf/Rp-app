package dev.j3pf.rp.data.crypto

import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Extremo a extremo en la JVM: ECDH de plataforma + forma del cable + derivación + AEAD.
 *
 * El vector es el de la máquina (PROTOCOLO-V2 §2-§3): con la privada del dispositivo de referencia y la
 * clave pública publicada de la máquina, la app tiene que derivar la misma `K` y abrir el `Sealed` que
 * selló la máquina. Si el ECDH, la cabecera SPKI, la sal o el AAD cambian, este test falla.
 */
class DeviceIdentityJvmTest {
    private val machinePubkey =
        "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEBpNgzSIKWvYRmsv643aOPjva7-nOoWjHenfLsHUrqpOas6QhTKYc9wcUCLmzxyvIP-cIEKyV5nSuPWiNLc-tMw"
    private val machineKeyId = "qLNV4haRjb3tLsm-JOmlOP"
    private val devicePubkey =
        "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEdSiuop9zlQ75KkgLJGa9BxJg-1cQZNWzDgGBS-cgW5qOkAXT6SYq0aQliM9YN-NobvqUEkzQE_Kfj0fKWxRMxw"
    private val deviceKeyId = "2nFPGhCFHJBUbpKjPh-31K"
    private val devicePkcs8Pem = """-----BEGIN PRIVATE KEY-----
MIGHAgEAMBMGByqGSM49AgEGCCqGSM49AwEHBG0wawIBAQQgNXa3S2krWhTIE6fr
bmLjqwpp9n+Djl9CPpQfxpg9542hRANCAAR1KK6in3OVDvkqSAskZr0HEmD7VxBk
1bMOAYFL5yBbmo6QBdPpJirRpCWIz1g342hu+pQSTNAT8p+PR8pbFEzH
-----END PRIVATE KEY-----
"""
    private val sealed =
        SealedContent.Field.Sealed(
            keyId = machineKeyId,
            nonce = "c69doD8UT9YLwPid",
            ciphertext = "TXbsXcn2ZbJ_g03e_pjYxrShu_52QJts2a1cFi-qP13USGGIOCw",
        )

    private fun pkcs8(pem: String): ByteArray =
        Base64.getMimeDecoder().decode(pem.replace(Regex("-----[^-]+-----"), "").replace("\n", ""))

    private fun fixtureIdentity(): DeviceIdentity {
        val point = assertNotNull(P256.publicPointFromSpkiBase64Url(devicePubkey))
        return assertNotNull(identityFrom(DeviceKeyRecord(pkcs8(devicePkcs8Pem), point)))
    }

    @Test
    fun `the wire format reproduces the published keys`() {
        assertEquals(deviceKeyId, fixtureIdentity().keyId)
        assertEquals(devicePubkey, fixtureIdentity().pubkeyBase64Url)
        val machinePoint = assertNotNull(P256.publicPointFromSpkiBase64Url(machinePubkey))
        assertEquals(machinePubkey, P256.publicPointToSpkiBase64Url(machinePoint))
        assertEquals(machineKeyId, EndpointIdentity.keyIdOfPubkey(machinePubkey))
    }

    @Test
    fun `platform ecdh opens the payload the machine sealed`() {
        val identity = fixtureIdentity()
        val shared = assertNotNull(identity.sharedSecret(machinePubkey))
        val key = SealedContent.deriveContentKey(identity.keyId, machineKeyId, shared)
        assertEquals("Hola desde la máquina", SealedContent.open(key, sealed, "prompt.open", "PROMPT1"))
        assertNull(SealedContent.open(key, sealed, "prompt.settled", "PROMPT1"))
    }

    @Test
    fun `two fresh identities derive the same key from both sides`() {
        val a = assertNotNull(identityFrom(PlatformEcdh.generate()?.let { DeviceKeyRecord(it.privateBlob, it.publicPoint) }))
        val b = assertNotNull(identityFrom(PlatformEcdh.generate()?.let { DeviceKeyRecord(it.privateBlob, it.publicPoint) }))

        val keyA = SealedContent.deriveContentKey(a.keyId, b.keyId, assertNotNull(a.sharedSecret(b.pubkeyBase64Url)))
        val keyB = SealedContent.deriveContentKey(b.keyId, a.keyId, assertNotNull(b.sharedSecret(a.pubkeyBase64Url)))
        assertTrue(keyA.contentEquals(keyB))

        val sealedText = SealedContent.seal(keyA, a.keyId, "hola", "prompt.open", "P1")
        assertEquals("hola", SealedContent.open(keyB, sealedText, "prompt.open", "P1"))
        assertNull(SealedContent.open(keyB, sealedText, "prompt.open", "P2"))
    }

    @Test
    fun `a generated key is a valid p256 pair`() {
        val pair = assertNotNull(PlatformEcdh.generate())
        assertEquals(P256.POINT_BYTES, pair.publicPoint.size)
        assertEquals(0x04.toByte(), pair.publicPoint[0])
        val identity = assertNotNull(identityFrom(DeviceKeyRecord(pair.privateBlob, pair.publicPoint)))
        assertEquals(22, identity.keyId.length)
        assertEquals(identity.keyId, EndpointIdentity.keyIdOfPubkey(identity.pubkeyBase64Url))
    }

    @Test
    fun `the identity is created once and reloaded with the same fingerprint`() {
        val stored = mutableMapOf<String, String>()
        val store =
            object : DeviceKeyStore {
                override fun readDeviceKey(tag: String): String? = stored[tag]

                override fun writeDeviceKey(
                    tag: String,
                    value: String,
                ) {
                    stored[tag] = value
                }
            }

        val first = assertNotNull(loadOrCreateDeviceIdentity(store))
        val second = assertNotNull(loadOrCreateDeviceIdentity(store))
        assertEquals(first.keyId, second.keyId)
        assertEquals(first.pubkeyBase64Url, second.pubkeyBase64Url)
        assertEquals(1, stored.size)
        assertEquals(first.keyId, assertNotNull(DeviceKeyRecord.decode(stored.getValue(DEVICE_KEY_TAG))).let { assertNotNull(identityFrom(it)) }.keyId)
    }

    @Test
    fun `a corrupt stored key is replaced instead of breaking the app`() {
        val stored = mutableMapOf(DEVICE_KEY_TAG to "not-a-key")
        val store =
            object : DeviceKeyStore {
                override fun readDeviceKey(tag: String): String? = stored[tag]

                override fun writeDeviceKey(
                    tag: String,
                    value: String,
                ) {
                    stored[tag] = value
                }
            }
        assertNotNull(loadOrCreateDeviceIdentity(store))
        assertTrue(stored.getValue(DEVICE_KEY_TAG).contains('.'))
    }

    @Test
    fun `E2eContent handles concurrent observe, contentKey, sealForAgentChecked and reset without races`() {
        val content = E2eContent(fixtureIdentity(), pinnedFingerprint = { machineKeyId })
        val errors = java.util.concurrent.ConcurrentLinkedQueue<Throwable>()
        val pool = java.util.concurrent.Executors.newFixedThreadPool(4)
        val latch = java.util.concurrent.CountDownLatch(4)
        val agentsBody =
            kotlinx.serialization.json.buildJsonObject {
                put(
                    "upsert",
                    kotlinx.serialization.json.buildJsonArray {
                        add(
                            kotlinx.serialization.json.buildJsonObject {
                                put("agentId", kotlinx.serialization.json.JsonPrimitive("m:s"))
                                put("machineId", kotlinx.serialization.json.JsonPrimitive("m"))
                                put("pubkey", kotlinx.serialization.json.JsonPrimitive(machinePubkey))
                            },
                        )
                    },
                )
            }
        try {
            repeat(4) { worker ->
                pool.submit {
                    try {
                        repeat(150) { i ->
                            when ((worker + i) % 4) {
                                0 -> content.observe(dev.j3pf.rp.protocol.MsgType.AGENTS_UPDATE, agentsBody)
                                1 -> content.sealForAgentChecked("m:s", "msg-$i", dev.j3pf.rp.protocol.MsgType.USER_MESSAGE, "c-$worker-$i")
                                2 -> {
                                    content.contentKey(machineKeyId)
                                    content.canSeal()
                                    content.knownKeyIds()
                                }
                                else -> content.reset()
                            }
                        }
                    } catch (t: Throwable) {
                        errors.add(t)
                    } finally {
                        latch.countDown()
                    }
                }
            }
            assertTrue(latch.await(15, java.util.concurrent.TimeUnit.SECONDS))
            assertTrue(errors.isEmpty(), "Unexpected concurrency errors: $errors")
        } finally {
            pool.shutdownNow()
        }
    }
}
