package dev.j3pf.rp.data.net

import android.app.Application
import android.util.Log
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import dev.j3pf.rp.FakeSecretStore
import dev.j3pf.rp.client.http.RelayHttpRequest
import dev.j3pf.rp.data.repo.AttachmentsRepository
import dev.j3pf.rp.di.AppModule
import dev.j3pf.rp.testClient
import dev.j3pf.rp.testSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ForjaT45NetworkAndAttachmentsHardeningTest {
    private lateinit var ctx: Application
    private lateinit var server: MockWebServer
    private lateinit var scope: CoroutineScope

    @Before
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        server = MockWebServer().also { it.start() }
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }

    @After
    fun tearDown() {
        scope.cancel()
        runBlocking { withTimeout(10_000) { scope.coroutineContext[Job]?.join() } }
        runCatching { server.shutdown() }
    }

    @Test
    fun `RelayConnection handles malformed relayUrl without throwing uncaught exception`() =
        runBlocking {
            val badSession = testSession("not-a-valid-url://bad host")
            val secrets = FakeSecretStore(ctx, badSession)
            val bus = MessageBus()
            val conn = RelayConnection(secrets, bus, testClient(), scope)

            // Starting with a malformed URL must not crash
            conn.start()
            kotlinx.coroutines.delay(150)
            assertEquals(ConnState.Disconnected, conn.state.value)
            conn.stop()
        }

    @Test
    fun `OkHttpRelayTransport disables redirects defensively even when passed a default OkHttpClient`() =
        runBlocking {
            server.enqueue(
                MockResponse()
                    .setResponseCode(302)
                    .addHeader("Location", server.url("/leaked").toString()),
            )
            val defaultClient = OkHttpClient() // followRedirects = true by default
            assertTrue(defaultClient.followRedirects)

            val transport = OkHttpRelayTransport(defaultClient)
            val result =
                transport.execute(
                    RelayHttpRequest(
                        method = "GET",
                        url = server.url("/v1/machines").toString(),
                        authorization = "Bearer secret-token",
                    ),
                )

            assertIs<ApiResult.Ok<*>>(result)
            assertEquals(302, (result as ApiResult.Ok).value.code)
            assertEquals(1, server.requestCount, "Transport must not follow redirects")
        }

    @Test
    fun `OkHttpSocketDriver disables redirects defensively even when passed a default OkHttpClient`() {
        val defaultClient = OkHttpClient()
        assertTrue(defaultClient.followRedirects)

        val driver = OkHttpSocketDriver(defaultClient)
        assertFalse(driver.effectiveClient.followRedirects)
        assertFalse(driver.effectiveClient.followSslRedirects)
    }

    @Test
    fun `OkHttpRelayTransport and RelayApi cancel underlying OkHttp call promptly when cancelled mid-body after headers arrive`() =
        runBlocking {
            suspend fun assertCancelsMidBody(
                label: String,
                runRequest: suspend (OkHttpClient) -> Unit,
            ) {
                val headersReceived = CountDownLatch(1)
                val bodyStarted = CountDownLatch(1)
                val callCanceled = CountDownLatch(1)
                val client =
                    testClient()
                        .newBuilder()
                        .readTimeout(30, TimeUnit.SECONDS)
                        .callTimeout(60, TimeUnit.SECONDS)
                        .eventListener(
                            object : EventListener() {
                                override fun responseHeadersEnd(
                                    call: Call,
                                    response: okhttp3.Response,
                                ) {
                                    headersReceived.countDown()
                                }

                                override fun responseBodyStart(call: Call) {
                                    bodyStarted.countDown()
                                }

                                override fun canceled(call: Call) {
                                    callCanceled.countDown()
                                }
                            },
                        ).build()

                // Headers arrive immediately; body trickles 1 byte per 30s so input.read() blocks well past our 3s cancel window
                server.enqueue(
                    MockResponse()
                        .setResponseCode(200)
                        .setBody("x".repeat(64))
                        .throttleBody(1, 30, TimeUnit.SECONDS),
                )
                var caughtCancellation = false
                val job =
                    launch(start = CoroutineStart.UNDISPATCHED) {
                        try {
                            runRequest(client)
                        } catch (_: CancellationException) {
                            caughtCancellation = true
                        }
                    }
                assertTrue(headersReceived.await(3, TimeUnit.SECONDS), "$label: expected response headers to arrive before cancel")
                assertTrue(bodyStarted.await(3, TimeUnit.SECONDS), "$label: expected body read to start before cancel")
                kotlinx.coroutines.delay(50)
                withTimeout(3_000) {
                    job.cancelAndJoin()
                }
                assertTrue(callCanceled.await(3, TimeUnit.SECONDS), "$label: underlying OkHttp Call must cancel promptly mid-body")
                assertTrue(caughtCancellation, "$label: coroutine must observe CancellationException")
            }

            assertCancelsMidBody("execute") { client ->
                OkHttpRelayTransport(client).execute(
                    RelayHttpRequest(method = "GET", url = server.url("/json").toString()),
                )
            }
            assertCancelsMidBody("executeBinary") { client ->
                OkHttpRelayTransport(client).executeBinary(
                    RelayHttpRequest(method = "GET", url = server.url("/bin").toString()),
                    maxBytes = 1024L * 1024L,
                )
            }
            assertCancelsMidBody("downloadBlob") { client ->
                val secrets = FakeSecretStore(ctx, testSession(server.url("/").toString()))
                val api = RelayApi(client, secrets)
                val target = File(ctx.cacheDir, "cancel-mid-body-blob.bin")
                try {
                    api.downloadBlob("01JA00000000000000000000B1", target, maxBytes = 1024L * 1024L)
                } finally {
                    target.delete()
                }
            }
        }

    @Test
    fun `RelayApi downloadBlob enforces bounded callTimeout instead of unlimited timeout`() {
        val secrets = FakeSecretStore(ctx, testSession(server.url("/").toString()))
        val api = RelayApi(testClient(), secrets)
        assertTrue(api.downloadCallTimeoutMillis > 0, "downloadClient must enforce a bounded callTimeout")
        assertEquals(RelayApi.DOWNLOAD_CALL_TIMEOUT_SECONDS * 1000L, api.downloadCallTimeoutMillis)
    }

    @Test
    fun `AppModule database logs warning on destructive migration`() {
        ShadowLog.clear()
        val prodDbName = "rp.db"
        ctx.deleteDatabase(prodDbName)
        val helper =
            FrameworkSQLiteOpenHelperFactory()
                .create(
                    SupportSQLiteOpenHelper.Configuration
                        .builder(ctx)
                        .name(prodDbName)
                        .callback(
                            object : SupportSQLiteOpenHelper.Callback(99) {
                                override fun onCreate(db: SupportSQLiteDatabase) = Unit

                                override fun onUpgrade(
                                    db: SupportSQLiteDatabase,
                                    oldVersion: Int,
                                    newVersion: Int,
                                ) = Unit
                            },
                        ).build(),
                )
        helper.writableDatabase.close()
        helper.close()

        val opened = AppModule.database(ctx)
        try {
            opened.openHelper.writableDatabase.query("SELECT 1").use { it.moveToFirst() }
            val warnings =
                ShadowLog.getLogsForTag(AppModule.DATABASE_LOG_TAG).filter {
                    it.type >= Log.WARN && it.msg.contains("destructive", ignoreCase = true)
                }
            assertTrue(warnings.isNotEmpty(), "Expected a warning log when destructive migration triggers")
        } finally {
            opened.close()
            ctx.deleteDatabase(prodDbName)
        }
    }

    @Test
    fun `AttachmentsRepository prunes sentDir and attachments dir by total byte cap oldest first`() {
        val sentDir = File(ctx.cacheDir, "test-sent-cap-${System.nanoTime()}").apply { mkdirs() }
        val attachDir = File(ctx.cacheDir, "test-attach-cap-${System.nanoTime()}").apply { mkdirs() }
        try {
            val s1 = File(sentDir, "a.jpg").apply { writeBytes(ByteArray(60)); setLastModified(1000L) }
            val s2 = File(sentDir, "b.jpg").apply { writeBytes(ByteArray(60)); setLastModified(2000L) }
            val s3 = File(sentDir, "c.jpg").apply { writeBytes(ByteArray(60)); setLastModified(3000L) }
            AttachmentsRepository.pruneSentCacheDir(sentDir, maxBytes = 120L, maxFiles = 80)
            assertFalse(s1.exists(), "Oldest sent file must be pruned to respect byte cap")
            assertTrue(s2.exists())
            assertTrue(s3.exists())

            val a1 = File(attachDir, "old.bin").apply { writeBytes(ByteArray(70)); setLastModified(1000L) }
            val a2 = File(attachDir, "mid.bin").apply { writeBytes(ByteArray(70)); setLastModified(2000L) }
            val a3 = File(attachDir, "new.bin").apply { writeBytes(ByteArray(70)); setLastModified(3000L) }
            AttachmentsRepository.pruneAttachmentsCacheDir(attachDir, maxBytes = 140L, excludeFile = a3)
            assertFalse(a1.exists(), "Oldest staged attachment must be pruned to respect byte cap")
            assertTrue(a2.exists())
            assertTrue(a3.exists())
        } finally {
            sentDir.deleteRecursively()
            attachDir.deleteRecursively()
        }
    }
}
