package dev.j3pf.rp.data.crypto

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.CoreFoundation.CFDataCreate
import platform.CoreFoundation.CFDataGetBytePtr
import platform.CoreFoundation.CFDataGetLength
import platform.CoreFoundation.CFDataRef
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFDictionaryRef
import platform.CoreFoundation.CFDictionarySetValue
import platform.CoreFoundation.CFNumberCreate
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFTypeRef
import platform.CoreFoundation.kCFAllocatorDefault
import platform.CoreFoundation.kCFNumberIntType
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
import platform.Security.kSecAttrKeySizeInBits
import platform.Security.kSecAttrKeyType
import platform.Security.kSecAttrKeyTypeECSECPrimeRandom
import platform.Security.kSecKeyAlgorithmECDHKeyExchangeStandard

/**
 * ECDH P-256 con `Security.framework`.
 *
 * El par vive como blob x9.63 (`0x04 || X || Y || d`, 97 bytes) en el Keychain; aquí sólo se crea, se
 * deriva `Z` y se lee el punto público. Cualquier fallo devuelve `null`, así que sin Keychain disponible
 * la app sigue funcionando en claro en vez de romperse.
 */
@OptIn(ExperimentalForeignApi::class)
actual object PlatformEcdh {
    private const val X963_PRIVATE_BYTES = 97
    private const val P256_KEY_SIZE_BITS = 256

    actual fun generate(): PlatformKeyPair? {
        val attributes = keyAttributes(kSecAttrKeyClassPrivate, includeKeySize = true) ?: return null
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
        if (blob == null || blob.size != X963_PRIVATE_BYTES || blob[0] != 0x04.toByte()) return null
        return PlatformKeyPair(blob, blob.copyOfRange(0, P256.POINT_BYTES))
    }

    actual fun sharedSecret(
        privateBlob: ByteArray,
        peerPublicPoint: ByteArray,
    ): ByteArray? {
        if (
            privateBlob.size != X963_PRIVATE_BYTES ||
            privateBlob[0] != 0x04.toByte() ||
            peerPublicPoint.size != P256.POINT_BYTES ||
            peerPublicPoint[0] != 0x04.toByte()
        ) {
            return null
        }
        val privateKey = createKey(privateBlob, kSecAttrKeyClassPrivate) ?: return null
        try {
            val peerKey = createKey(peerPublicPoint, kSecAttrKeyClassPublic) ?: return null
            try {
                val exchangeParams = emptyDictionary() ?: return null
                try {
                    val secret =
                        SecKeyCopyKeyExchangeResult(
                            privateKey,
                            kSecKeyAlgorithmECDHKeyExchangeStandard,
                            peerKey,
                            exchangeParams,
                            null,
                        ) ?: return null
                    try {
                        return secret.toByteArray()?.takeIf { it.size == 32 }
                    } finally {
                        CFRelease(secret)
                    }
                } finally {
                    CFRelease(exchangeParams)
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
        val attributes = keyAttributes(keyClass, includeKeySize = false)
        if (attributes == null) {
            CFRelease(data)
            return null
        }
        val key = SecKeyCreateWithData(data, attributes, null)
        CFRelease(data)
        CFRelease(attributes)
        return key
    }

    private fun emptyDictionary(): CFDictionaryRef? =
        CFDictionaryCreateMutable(
            kCFAllocatorDefault,
            0,
            kCFTypeDictionaryKeyCallBacks.ptr,
            kCFTypeDictionaryValueCallBacks.ptr,
        )

    private fun keyAttributes(
        keyClass: CFTypeRef?,
        includeKeySize: Boolean,
    ): CFDictionaryRef? {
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
        if (includeKeySize) {
            val keySize =
                memScoped {
                    val bits = alloc<IntVar>()
                    bits.value = P256_KEY_SIZE_BITS
                    CFNumberCreate(kCFAllocatorDefault, kCFNumberIntType, bits.ptr)
                }
            if (keySize == null) {
                CFRelease(dictionary)
                return null
            }
            CFDictionarySetValue(dictionary, kSecAttrKeySizeInBits, keySize)
            CFRelease(keySize)
        }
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
