package dev.j3pf.rp.data.repo

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.j3pf.rp.FakeSecretStore
import dev.j3pf.rp.data.crypto.DeviceKeyStore
import dev.j3pf.rp.data.crypto.E2eContentHub
import dev.j3pf.rp.data.crypto.EndpointIdentity
import dev.j3pf.rp.data.crypto.P256
import dev.j3pf.rp.data.crypto.PlatformEcdh
import dev.j3pf.rp.data.net.MessageBus
import dev.j3pf.rp.data.net.RelayApi
import dev.j3pf.rp.push.NotificationChannels
import dev.j3pf.rp.testClient
import dev.j3pf.rp.testSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MachinesRepositoryE2eTest {
    private lateinit var server: MockWebServer
    private lateinit var database: dev.j3pf.rp.data.db.RpDatabase
    private lateinit var scope: CoroutineScope

    @Before
    fun setUp() {
        server = MockWebServer().also { it.start() }
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = dev.j3pf.rp.inMemoryDb(context)
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        E2eContentHub.reset()
    }

    @After
    fun tearDown() {
        E2eContentHub.reset()
        scope.cancel()
        database.close()
        server.shutdown()
    }

    @Test
    fun `successful machine refresh feeds public keys into the E2E directory`() = runBlocking {
        val pair = requireNotNull(PlatformEcdh.generate())
        val publicKey = requireNotNull(P256.publicPointToSpkiBase64Url(pair.publicPoint))
        server.enqueue(
            MockResponse().setBody(
                """{"machines":[{"machineId":"m1","name":"Workstation","pubkey":"$publicKey"}]}""",
            ),
        )
        val context = ApplicationProvider.getApplicationContext<Context>()
        val secrets = FakeSecretStore(context, testSession(server.url("/").toString()))
        val repository =
            MachinesRepository(
                dao = database.machines(),
                secrets = secrets,
                bus = MessageBus(),
                api = RelayApi(testClient(), secrets),
                channels = NotificationChannels(context),
                scope = scope,
            )
        val content = E2eContentHub.install(MemoryDeviceKeyStore())
        val expectedKeyId = requireNotNull(EndpointIdentity.keyIdOfPubkey(publicKey))

        repository.refresh()

        assertEquals(setOf(expectedKeyId), content?.knownKeyIds())
        assertEquals("/v1/machines", server.takeRequest().path)
    }

    private class MemoryDeviceKeyStore : DeviceKeyStore {
        private val values = mutableMapOf<String, String>()

        override fun readDeviceKey(tag: String): String? = values[tag]

        override fun writeDeviceKey(
            tag: String,
            value: String,
        ) {
            values[tag] = value
        }
    }
}
