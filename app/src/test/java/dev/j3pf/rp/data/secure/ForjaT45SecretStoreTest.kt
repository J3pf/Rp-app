package dev.j3pf.rp.data.secure

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.crypto.tink.Aead
import dev.j3pf.rp.data.crypto.E2eContentHub
import dev.j3pf.rp.data.crypto.SealRefusalReason
import dev.j3pf.rp.data.crypto.SealResult
import dev.j3pf.rp.protocol.MsgType
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.security.KeyStoreException
import javax.crypto.AEADBadTagException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ForjaT45SecretStoreTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        E2eContentHub.reset()
    }

    @After
    fun tearDown() {
        E2eContentHub.reset()
    }

    @Test
    fun loadMachinePinsRethrowsTransientKeystoreErrorAsTransientSecretStoreException() {
        val writer = SecretStore(context)
        writer.saveMachinePins(mapOf("m-1" to "keyId-1"))

        val failingStore =
            object : SecretStore(context) {
                override fun buildAead(): Aead =
                    object : Aead {
                        override fun encrypt(
                            plaintext: ByteArray,
                            associatedData: ByteArray?,
                        ): ByteArray = throw KeyStoreException("Keystore IPC temporarily unavailable")

                        override fun decrypt(
                            ciphertext: ByteArray,
                            associatedData: ByteArray?,
                        ): ByteArray = throw KeyStoreException("Keystore IPC temporarily unavailable")
                    }
            }

        try {
            failingStore.loadMachinePins()
            fail("Expected TransientSecretStoreException on transient KeyStoreException")
        } catch (e: TransientSecretStoreException) {
            assertTrue(e.cause is KeyStoreException)
        }
    }

    @Test
    fun loadMachinePinsRethrowsTransientIoErrorAndMakesE2eHubFailClosed() {
        val writer = SecretStore(context)
        writer.saveMachinePins(mapOf("m-1" to "keyId-1"))

        val transientStore =
            object : SecretStore(context) {
                private val delegate: Aead = super.buildAead()

                override fun buildAead(): Aead =
                    object : Aead {
                        override fun encrypt(
                            plaintext: ByteArray,
                            associatedData: ByteArray?,
                        ): ByteArray = delegate.encrypt(plaintext, associatedData)

                        override fun decrypt(
                            ciphertext: ByteArray,
                            associatedData: ByteArray?,
                        ): ByteArray {
                            val aad = associatedData?.toString(Charsets.UTF_8)
                            if (aad == SecretStore.K_MACHINE_PINS) {
                                throw IOException("Transient keystore I/O glitch")
                            }
                            return delegate.decrypt(ciphertext, associatedData)
                        }
                    }
            }

        E2eContentHub.install(
            store = transientStore,
            machineKeyCache = transientStore,
            machinePinStore = transientStore,
        ) { null }

        val result =
            E2eContentHub.sealForAgentChecked(
                agentId = "m-1:s-1",
                plain = "hello",
                type = MsgType.USER_MESSAGE,
                id = "01TEST",
                requiresEncryption = false,
                machineId = "m-1",
            )
        assertTrue("Expected Refused when pin store had transient error, got $result", result is SealResult.Refused)
        assertEquals(SealRefusalReason.MISSING_KEY, (result as SealResult.Refused).reason)
    }

    @Test
    fun loadMachinePinsReturnsEmptyMapOnPermanentAeadCorruption() {
        val writer = SecretStore(context)
        writer.saveMachinePins(mapOf("m-1" to "keyId-1"))

        val corruptedStore =
            object : SecretStore(context) {
                override fun buildAead(): Aead =
                    object : Aead {
                        override fun encrypt(
                            plaintext: ByteArray,
                            associatedData: ByteArray?,
                        ): ByteArray = throw AEADBadTagException("corrupted keyset")

                        override fun decrypt(
                            ciphertext: ByteArray,
                            associatedData: ByteArray?,
                        ): ByteArray = throw AEADBadTagException("corrupted keyset")
                    }
            }

        assertEquals(emptyMap<String, String>(), corruptedStore.loadMachinePins())
    }
}
