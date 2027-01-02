package dev.j3pf.rp.data.crypto

import dev.j3pf.rp.protocol.RpJson
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPrivateKeySpec
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalEncodingApi::class)
class E2eVectorJvmTest {
    private val b64u = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)

    @AfterTest
    fun tearDown() {
        E2eContentHub.reset()
    }

    private fun pkcs8FromSecretJwkB64Url(jwkB64Url: String): ByteArray {
        val jwkJson = b64u.decode(jwkB64Url).decodeToString(throwOnInvalidSequence = true)
        val obj = RpJson.parseToJsonElement(jwkJson).jsonObject
        val dBytes = b64u.decode(obj["d"]!!.jsonPrimitive.content)
        val params =
            AlgorithmParameters.getInstance("EC").apply {
                init(ECGenParameterSpec("secp256r1"))
            }
        val ecSpec = params.getParameterSpec(ECParameterSpec::class.java)
        val privSpec = ECPrivateKeySpec(BigInteger(1, dBytes), ecSpec)
        return KeyFactory.getInstance("EC").generatePrivate(privSpec).encoded
    }

    @Test
    fun `canonical e2e-vector json passes EndpointIdentity, P256, PlatformEcdh and SealedContent`() {
        val stream =
            requireNotNull(javaClass.classLoader.getResourceAsStream("fixtures/e2e-vector.json")) {
                "Missing fixtures/e2e-vector.json"
            }
        val root = RpJson.parseToJsonElement(stream.bufferedReader().readText()).jsonObject

        val device = root["device"]!!.jsonObject
        val devicePubkey = device["pubkey"]!!.jsonPrimitive.content
        val deviceKeyId = device["keyId"]!!.jsonPrimitive.content
        val deviceSecretJwk = device["secretJwkB64Url"]!!.jsonPrimitive.content

        val machine = root["machine"]!!.jsonObject
        val machinePubkey = machine["pubkey"]!!.jsonPrimitive.content
        val machineKeyId = machine["keyId"]!!.jsonPrimitive.content
        val machineSecretJwk = machine["secretJwkB64Url"]!!.jsonPrimitive.content

        val type = root["t"]!!.jsonPrimitive.content
        val id = root["id"]!!.jsonPrimitive.content
        val expectedAadB64Url = root["aadB64Url"]!!.jsonPrimitive.content
        val expectedPlaintext = root["plaintext"]!!.jsonPrimitive.content

        val sealedObj = root["sealed"]!!.jsonObject
        val sealedField =
            SealedContent.Field.Sealed(
                keyId = sealedObj["k"]!!.jsonPrimitive.content,
                nonce = sealedObj["n"]!!.jsonPrimitive.content,
                ciphertext = sealedObj["c"]!!.jsonPrimitive.content,
            )

        // 1. EndpointIdentity fingerprints match canonical vector
        assertEquals(deviceKeyId, EndpointIdentity.keyIdOfPubkey(devicePubkey))
        assertEquals(machineKeyId, EndpointIdentity.keyIdOfPubkey(machinePubkey))

        // 2. P256 SPKI <-> uncompressed point round-trip
        val devicePoint = assertNotNull(P256.publicPointFromSpkiBase64Url(devicePubkey))
        val machinePoint = assertNotNull(P256.publicPointFromSpkiBase64Url(machinePubkey))
        assertEquals(devicePubkey, P256.publicPointToSpkiBase64Url(devicePoint))
        assertEquals(machinePubkey, P256.publicPointToSpkiBase64Url(machinePoint))

        // 3. PlatformEcdh derives identical shared secret Z from both sides
        val devicePkcs8 = pkcs8FromSecretJwkB64Url(deviceSecretJwk)
        val machinePkcs8 = pkcs8FromSecretJwkB64Url(machineSecretJwk)
        val zFromDevice = assertNotNull(PlatformEcdh.sharedSecret(devicePkcs8, machinePoint))
        val zFromMachine = assertNotNull(PlatformEcdh.sharedSecret(machinePkcs8, devicePoint))
        assertTrue(zFromDevice.contentEquals(zFromMachine), "ECDH shared secrets must match symmetrically")

        // 4. Canonical AAD matches vector aadB64Url
        val aad = SealedContent.aad(deviceKeyId, type, id)
        assertEquals(expectedAadB64Url, b64u.encode(aad))

        // 5. Derive content key, open sealed vector, and re-seal deterministically
        val keyDevice = SealedContent.deriveContentKey(deviceKeyId, machineKeyId, zFromDevice)
        val keyMachine = SealedContent.deriveContentKey(machineKeyId, deviceKeyId, zFromMachine)
        assertTrue(keyDevice.contentEquals(keyMachine))

        val opened = SealedContent.open(keyMachine, sealedField, type, id)
        assertEquals(expectedPlaintext, opened)

        val resealed =
            SealedContent.seal(
                key = keyDevice,
                keyId = deviceKeyId,
                plaintext = expectedPlaintext,
                type = type,
                id = id,
                nonce = b64u.decode(sealedField.nonce),
            )
        assertEquals(sealedField, resealed)
    }

    @Test
    fun `E2eContentHub install serializes concurrent loadOrCreateDeviceIdentity calls`() {
        val writes = AtomicInteger(0)
        val stored = java.util.concurrent.ConcurrentHashMap<String, String>()
        val slowStore =
            object : DeviceKeyStore {
                override fun readDeviceKey(tag: String): String? {
                    val v = stored[tag]
                    if (v == null) Thread.sleep(30)
                    return v
                }

                override fun writeDeviceKey(
                    tag: String,
                    value: String,
                ) {
                    writes.incrementAndGet()
                    stored[tag] = value
                }
            }

        val pool = Executors.newFixedThreadPool(4)
        val start = CountDownLatch(1)
        val done = CountDownLatch(4)
        val keyIds = java.util.concurrent.ConcurrentLinkedQueue<String>()
        try {
            repeat(4) {
                pool.submit {
                    try {
                        start.await(5, TimeUnit.SECONDS)
                        val installed = E2eContentHub.install(slowStore)
                        assertNotNull(installed)
                        keyIds.add(DeviceKeyRecord.decode(stored.getValue(DEVICE_KEY_TAG))!!.let { identityFrom(it)!!.keyId })
                    } finally {
                        done.countDown()
                    }
                }
            }
            start.countDown()
            assertTrue(done.await(15, TimeUnit.SECONDS))
            assertEquals(1, writes.get(), "Concurrent install() must generate and persist device identity exactly once")
            assertEquals(1, keyIds.toSet().size)
        } finally {
            pool.shutdownNow()
        }
    }
}
