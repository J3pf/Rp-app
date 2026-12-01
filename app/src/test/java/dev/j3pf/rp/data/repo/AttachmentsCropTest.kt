package dev.j3pf.rp.data.repo

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import dev.j3pf.rp.FakeSecretStore
import dev.j3pf.rp.data.net.RelayApi
import dev.j3pf.rp.testClient
import dev.j3pf.rp.testSession
import dev.j3pf.rp.ui.chat.NormalizedCropRect
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.security.MessageDigest
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AttachmentsCropTest {
    private fun writeTestPng(
        file: File,
        width: Int,
        height: Int,
    ) {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            file.outputStream().use { out ->
                bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
        } finally {
            bmp.recycle()
        }
    }

    @Test
    fun prepareWithCropRectProducesCroppedJpegDimensions() =
        runTest {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val repo = AttachmentsRepository(context, RelayApi(testClient(), FakeSecretStore(context, null)))
            val src = File(context.cacheDir, "crop-source.png")
            writeTestPng(src, width = 400, height = 200)

            val res =
                repo.prepare(
                    uri = Uri.fromFile(src),
                    compressImages = true,
                    cropRect = NormalizedCropRect(0.25f, 0.25f, 0.75f, 0.75f),
                )
            assertTrue(res.isSuccess)
            val staged = res.getOrThrow()
            assertEquals("image/jpeg", staged.mime)
            assertTrue(staged.file.exists())

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(staged.file.path, bounds)
            assertEquals(200, bounds.outWidth)
            assertEquals(100, bounds.outHeight)

            // Re-cropping with displayName preserves the clean filename without ULID stacking
            val res2 =
                repo.prepare(
                    uri = Uri.fromFile(staged.file),
                    compressImages = true,
                    cropRect = NormalizedCropRect(0f, 0f, 0.5f, 1f),
                    displayName = staged.name,
                )
            assertTrue(res2.isSuccess)
            val staged2 = res2.getOrThrow()
            assertEquals("crop-source.jpg", staged2.name)
            BitmapFactory.decodeFile(staged2.file.path, bounds)
            assertEquals(100, bounds.outWidth)
            assertEquals(100, bounds.outHeight)
        }

    @Test
    fun decodePreviewBitmapAndDiscardTempCameraUriWorkSafely() =
        runTest {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val repo = AttachmentsRepository(context, RelayApi(testClient(), FakeSecretStore(context, null)))
            val camDir = File(context.cacheDir, "camera").apply { mkdirs() }
            val camFile = File(camDir, "IMG_test.jpg")
            writeTestPng(camFile, width = 300, height = 150)

            val preview = repo.decodePreviewBitmap(Uri.fromFile(camFile), maxDim = 200)
            assertNotNull(preview)
            assertTrue(preview.width <= 200 && preview.height <= 200)
            preview.recycle()

            assertTrue(camFile.exists())
            repo.discardTempCameraUri(Uri.fromFile(camFile))
            assertFalse(camFile.exists())
        }

    @Test
    fun prepareWithRotation90AndCropProducesExpectedDimensions() =
        runTest {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val repo = AttachmentsRepository(context, RelayApi(testClient(), FakeSecretStore(context, null)))
            val src = File(context.cacheDir, "rotate-source.png")
            writeTestPng(src, width = 400, height = 200)

            // 90° clockwise swaps 400x200 -> 200x400, then crop 50% width x 50% height -> 100x200
            val res =
                repo.prepare(
                    uri = Uri.fromFile(src),
                    compressImages = true,
                    cropRect = NormalizedCropRect(0f, 0f, 0.5f, 0.5f),
                    rotationDegrees = 90,
                )
            assertTrue(res.isSuccess)
            val staged = res.getOrThrow()
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(staged.file.path, bounds)
            assertEquals(100, bounds.outWidth)
            assertEquals(200, bounds.outHeight)
        }

    @Test
    fun sentBlobCacheAndRelayDownloadFallbackWorkAndRejectTraversalIds() =
        runTest {
            val context = ApplicationProvider.getApplicationContext<Context>()
            AttachmentsRepository.clearCache(context)
            val server = MockWebServer().apply { start() }
            try {
                val repo =
                    AttachmentsRepository(
                        context,
                        RelayApi(testClient(), FakeSecretStore(context, testSession(server.url("/").toString().trimEnd('/')))),
                    )
                val imgFile = File(context.cacheDir, "sent-img.png")
                writeTestPng(imgFile, width = 180, height = 120)

                // Traversal blobId rejected
                assertNull(repo.loadSentBlobBitmap("../secret", maxDim = 200))

                // Local sent-blobs cache hit (zero HTTP calls)
                repo.cacheSentImage("01JBLOBLOCAL1234", imgFile)
                val localBmp = repo.loadSentBlobBitmap("01JBLOBLOCAL1234", maxDim = 200)
                assertNotNull(localBmp)
                assertEquals(180, localBmp.width)
                localBmp.recycle()
                assertEquals(0, server.requestCount)

                // Relay GET /v1/blobs/{id} fallback when not in local cache
                val bytes = imgFile.readBytes()
                server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(bytes)))
                val remoteBmp = repo.loadSentBlobBitmap("01JBLOBREMOTE567", maxDim = 200)
                assertNotNull(remoteBmp)
                assertEquals(180, remoteBmp.width)
                remoteBmp.recycle()
                assertEquals(1, server.requestCount)
                assertTrue(File(context.cacheDir, "sent-blobs/01JBLOBREMOTE567.jpg").exists())

                // Oversized chunked download returns 413 and leaves zero temp files behind
                val sentDir = File(context.cacheDir, "sent-blobs")
                val target = File(sentDir, "01JBLOBTOOBIG999.jpg")
                val api = RelayApi(testClient(), FakeSecretStore(context, testSession(server.url("/").toString().trimEnd('/'))))
                server.enqueue(MockResponse().setResponseCode(200).setChunkedBody("x".repeat(512), 64))
                val tooBig = api.downloadBlob("01JBLOBTOOBIG999", target, maxBytes = 100L)
                assertTrue(tooBig is dev.j3pf.rp.data.net.ApiResult.Http && tooBig.code == 413)
                assertFalse(target.exists())
                val leftoverTmps = sentDir.listFiles()?.filter { it.name.contains(".tmp-") }.orEmpty()
                assertEquals(0, leftoverTmps.size)
            } finally {
                server.shutdown()
                AttachmentsRepository.clearCache(context)
            }
        }

    @Test
    fun downloadExportedBlobValidatesBlobIdSanitizesFilenameAndDownloads() =
        runTest {
            val context = ApplicationProvider.getApplicationContext<Context>()
            AttachmentsRepository.clearCache(context)
            val server = MockWebServer().apply { start() }
            try {
                val repo =
                    AttachmentsRepository(
                        context,
                        RelayApi(testClient(), FakeSecretStore(context, testSession(server.url("/").toString().trimEnd('/')))),
                    )
                // Traversal blobId rejected without hitting the network
                val badId = repo.downloadExportedBlob("../secret", "report.pdf")
                assertTrue(badId is dev.j3pf.rp.data.net.ApiResult.Http && badId.code == 400)
                assertEquals(0, server.requestCount)

                // Happy path with traversal-like filename is sanitized inside cacheDir/attachments
                val payload = "hello exported world".toByteArray()
                val expectedSha =
                    MessageDigest
                        .getInstance("SHA-256")
                        .digest(payload)
                        .joinToString("") { "%02x".format(it) }
                server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(payload)))
                val ok =
                    repo.downloadExportedBlob(
                        blobId = "01JEXPORTBLOB0001",
                        fileName = "../../nested/report.txt",
                        expectedSize = payload.size.toLong(),
                        expectedSha256 = expectedSha,
                    )
                assertTrue(ok is dev.j3pf.rp.data.net.ApiResult.Ok)
                val file = (ok as dev.j3pf.rp.data.net.ApiResult.Ok).value
                assertTrue(file.exists())
                assertEquals("hello exported world", file.readText())
                assertEquals(File(context.cacheDir, "attachments").canonicalFile, file.canonicalFile.parentFile)
                assertFalse(file.name.contains(".."))
                val req = server.takeRequest()
                assertEquals("/v1/blobs/01JEXPORTBLOB0001", req.path)

                // SHA-256 mismatch must delete the cached file and return an HTTP 422 integrity error
                server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(payload)))
                val badSha =
                    repo.downloadExportedBlob(
                        blobId = "01JEXPORTBADSHA01",
                        fileName = "tampered.txt",
                        expectedSize = payload.size.toLong(),
                        expectedSha256 = "0".repeat(64),
                    )
                assertTrue(badSha is dev.j3pf.rp.data.net.ApiResult.Http && badSha.code == 422)
                val tamperedFile = File(File(context.cacheDir, "attachments"), "export-BADSHA01-tampered.txt")
                assertFalse(tamperedFile.exists())

                // Size mismatch must also delete the cached file and return an HTTP 422 integrity error
                server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(payload)))
                val badSize =
                    repo.downloadExportedBlob(
                        blobId = "01JEXPORTBADSIZ01",
                        fileName = "truncated.txt",
                        expectedSize = payload.size.toLong() + 10L,
                        expectedSha256 = expectedSha,
                    )
                assertTrue(badSize is dev.j3pf.rp.data.net.ApiResult.Http && badSize.code == 422)
                val truncatedFile = File(File(context.cacheDir, "attachments"), "export-BADSIZ01-truncated.txt")
                assertFalse(truncatedFile.exists())
            } finally {
                server.shutdown()
                AttachmentsRepository.clearCache(context)
            }
        }
}
