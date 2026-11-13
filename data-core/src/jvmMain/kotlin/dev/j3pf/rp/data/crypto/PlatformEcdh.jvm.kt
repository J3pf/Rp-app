package dev.j3pf.rp.data.crypto

import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint as JcaPoint
import java.security.spec.ECPublicKeySpec
import javax.crypto.KeyAgreement

/**
 * ECDH P-256 con JCA: el mismo código sirve para Android (Keystore/JCA) y para los tests de JVM.
 *
 * La privada se guarda como PKCS8 DER y el punto público en su forma sin comprimir, para que el par se
 * pueda reconstruir en otro proceso sin volver a derivar la clave pública.
 */
actual object PlatformEcdh {
    private const val CURVE = "secp256r1"

    actual fun generate(): PlatformKeyPair? =
        runCatching {
            val generator = KeyPairGenerator.getInstance("EC")
            generator.initialize(ECGenParameterSpec(CURVE))
            val pair = generator.generateKeyPair()
            val privateBlob = pair.private.encoded
            val publicKey = pair.public as ECPublicKey
            PlatformKeyPair(privateBlob, uncompressed(publicKey))
        }.getOrNull()

    actual fun sharedSecret(
        privateBlob: ByteArray,
        peerPublicPoint: ByteArray,
    ): ByteArray? =
        runCatching {
            val keyFactory = KeyFactory.getInstance("EC")
            val privateKey = keyFactory.generatePrivate(java.security.spec.PKCS8EncodedKeySpec(privateBlob))
            val parameters = (privateKey as java.security.interfaces.ECPrivateKey).params
            val peer = keyFactory.generatePublic(ECPublicKeySpec(toJcaPoint(peerPublicPoint, parameters), parameters))
            val agreement = KeyAgreement.getInstance("ECDH")
            agreement.init(privateKey)
            agreement.doPhase(peer, true)
            // X coordinate of the shared point: exactly the Z of the protocol.
            agreement.generateSecret()
        }.getOrNull()?.takeIf { it.size == 32 }

    private fun uncompressed(key: ECPublicKey): ByteArray {
        val x = fixedLength(key.w.affineX.toByteArray(), 32)
        val y = fixedLength(key.w.affineY.toByteArray(), 32)
        return byteArrayOf(0x04) + x + y
    }

    private fun toJcaPoint(
        point: ByteArray,
        parameters: ECParameterSpec,
    ): JcaPoint {
        require(point.size == P256.POINT_BYTES && point[0] == 0x04.toByte()) { "not an uncompressed P-256 point" }
        val x = java.math.BigInteger(1, point.copyOfRange(1, 33))
        val y = java.math.BigInteger(1, point.copyOfRange(33, 65))
        require(parameters.curve.field.let { x < (it as java.security.spec.ECFieldFp).p && y < it.p }) { "point out of range" }
        return JcaPoint(x, y)
    }

    private fun fixedLength(value: ByteArray, size: Int): ByteArray {
        if (value.size == size) return value
        if (value.size > size) return value.copyOfRange(value.size - size, value.size)
        return ByteArray(size - value.size) + value
    }
}
