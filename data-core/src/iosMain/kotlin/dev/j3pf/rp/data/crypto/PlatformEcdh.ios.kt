package dev.j3pf.rp.data.crypto

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import platform.CoreFoundation.CFDataCreate
import platform.CoreFoundation.CFDataGetBytePtr
import platform.CoreFoundation.CFDataGetLength
import platform.CoreFoundation.CFDataRef
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFDictionarySetValue
import platform.CoreFoundation.CFDictionaryRef
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFTypeRef
import platform.CoreFoundation.kCFAllocatorDefault
import platform.CoreFoundation.kCFTypeDictionaryKeyCallBacks
import platform.CoreFoundation.kCFTypeDictionaryValueCallBacks
import platform.Security.SecKeyCopyExternalRepresentation
import platform.Security.SecKeyCopyKeyExchangeResult
import platform.Security.SecKeyCreateRandomKey
import platform.Security.SecKeyCreateWithData
import platform.Security.SecKeyRef
import platform.Security.kSecAttrKeyClass
import platform.Security.kSecAttrKeyClassPrivate
import platform.Security.kSecAttrKeyClassPublic
import platform.Security.kSecAttrKeyType
import platform.Security.kSecAttrKeyTypeECSECPrimeRandom
import platform.Security.kSecKeyAlgorithmECDHKeyExchangeStandard

/**
 * ECDH P-256 con `Security.framework`.
 *
 * El par vive como blob x9.63 (`0x04 || X || Y || d`, 97 bytes) en el Keychain; aquí sólo se crea, se
 * deriva `Z` y se lee el punto público. Cualquier fallo devuelve `null`, así que sin Keychain disponible
 * la app sigue funcionando en claro en vez de romperse.
 *
 * `kSecAttrKeyTypeECSECPrimeRandom` ya fija la curva, así que no hace falta pasar el tamaño de clave: los
 * atributos son sólo tipo y clase.
 */
@OptIn(ExperimentalForeignApi::class)
actual object PlatformEcdh {
    private const val X963_PRIVATE_BYTES = 97

    actual fun generate(): PlatformKeyPair? {
        val attributes = keyAttributes(kSecAttrKeyClassPrivate) ?: return null
        val key =
            try {
                SecKeyCreateRandomKey(attributes, null)
            } finally {
                CFRelease(attributes)
            } ?: return null
        val blob =
            try {
                val exported = SecKeyCopyExternalRepresentation(key, null) ?: return null
                try {
                    exported.toByteArray()
                } finally {
                    CFRelease(exported)
                }
            } finally {
                CFRelease(key)
            }
        if (blob == null || blob.size != X963_PRIVATE_BYTES) return null
        return PlatformKeyPair(blob, blob.copyOfRange(0, P256.POINT_BYTES))
    }

    actual fun sharedSecret(
        privateBlob: ByteArray,
        peerPublicPoint: ByteArray,
    ): ByteArray? {
        if (privateBlob.size != X963_PRIVATE_BYTES || peerPublicPoint.size != P256.POINT_BYTES) return null
        val privateKey = createKey(privateBlob, kSecAttrKeyClassPrivate) ?: return null
        try {
            val peerKey = createKey(peerPublicPoint, kSecAttrKeyClassPublic) ?: return null
            try {
                val secret = SecKeyCopyKeyExchangeResult(privateKey, kSecKeyAlgorithmECDHKeyExchangeStandard, peerKey, null, null) ?: return null
                try {
                    return secret.toByteArray()?.takeIf { it.size == 32 }
                } finally {
                    CFRelease(secret)
                }
            } finally {
                CFRelease(peerKey)
            }
        } finally {
            CFRelease(privateKey)
        }
    }

    /** `SecKey` a partir de una representación x9.63: par completo para la privada, punto para la pública. */
    private fun createKey(
        representation: ByteArray,
        keyClass: CFTypeRef?,
    ): SecKeyRef? {
        val data = representation.toCFData() ?: return null
        val attributes = keyAttributes(keyClass)
        if (attributes == null) {
            CFRelease(data)
            return null
        }
        val key = SecKeyCreateWithData(data, attributes, null)
        CFRelease(data)
        CFRelease(attributes)
        return key
    }

    private fun keyAttributes(keyClass: CFTypeRef?): CFDictionaryRef? {
        if (keyClass == null) return null
        val dictionary =
            CFDictionaryCreateMutable(
                kCFAllocatorDefault,
                0,
                kCFTypeDictionaryKeyCallBacks.ptr,
                kCFTypeDictionaryValueCallBacks.ptr,
            ) ?: return null
        CFDictionarySetValue(dictionary, kSecAttrKeyType, kSecAttrKeyTypeECSECPrimeRandom)
        CFDictionarySetValue(dictionary, kSecAttrKeyClass, keyClass)
        return dictionary
    }
}

@OptIn(ExperimentalForeignApi::class)
private fun ByteArray.toCFData(): CFDataRef? {
    if (isEmpty()) return CFDataCreate(kCFAllocatorDefault, null, 0)
    return usePinned { pinned ->
        CFDataCreate(kCFAllocatorDefault, pinned.addressOf(0).reinterpret<UByteVar>(), size.toLong())
    }
}

@OptIn(ExperimentalForeignApi::class)
private fun CFDataRef.toByteArray(): ByteArray? {
    val length = CFDataGetLength(this).toInt()
    if (length < 0) return null
    if (length == 0) return ByteArray(0)
    val pointer = CFDataGetBytePtr(this)?.reinterpret<ByteVar>() ?: return null
    return pointer.readBytes(length)
}
