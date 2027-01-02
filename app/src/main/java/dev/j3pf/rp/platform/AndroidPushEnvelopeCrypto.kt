package dev.j3pf.rp.platform

import dev.j3pf.rp.data.crypto.CommonPushEnvelopeCrypto
import dev.j3pf.rp.data.ports.PushEnvelopeCrypto
import dev.j3pf.rp.protocol.PushCrypto
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Android impl of [PushEnvelopeCrypto] delegating to [CommonPushEnvelopeCrypto] so every call
 * enforces fatal UTF-8 decoding, fixed `"rp1"` AAD, and immediate key-byte zeroization without
 * caching raw key material in RAM.
 */
@Singleton
class AndroidPushEnvelopeCrypto
    @Inject
    constructor() : PushEnvelopeCrypto {
        override fun decrypt(
            key: String,
            nonce: String,
            ciphertext: String,
        ): String? = CommonPushEnvelopeCrypto.decrypt(key, nonce, ciphertext)

        /** Encrypts a message with its per-message nonce. */
        fun encrypt(
            key: String,
            nonce: ByteArray,
            plaintext: String,
        ): String = CommonPushEnvelopeCrypto.encrypt(key, nonce, plaintext)

        /** Clears any legacy static cached key in [PushCrypto] on logout/session reset. */
        fun clearCachedKey() {
            PushCrypto.clearCachedKey()
        }
    }
