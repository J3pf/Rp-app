package dev.j3pf.rp.data.repo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AttachmentsMediaCacheTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun pruneMediaDiskCacheEvictsLeastRecentlyUsedFilesUntilUnderByteCap() {
        val dir = tempFolder.newFolder("rp_media_cache")
        val f1 =
            File(dir, "01OLDEST000000000000000001.bin").apply {
                writeBytes(ByteArray(400))
                setLastModified(1_000L)
            }
        val f2 =
            File(dir, "01MIDDLE000000000000000002.bin").apply {
                writeBytes(ByteArray(400))
                setLastModified(2_000L)
            }
        val f3 =
            File(dir, "01NEWEST000000000000000003.bin").apply {
                writeBytes(ByteArray(400))
                setLastModified(3_000L)
            }
        val tmp =
            File(dir, "01INFLIGHT0000000000000004.tmp-12345").apply {
                writeBytes(ByteArray(500))
                setLastModified(500L)
            }

        // Cap at 850 bytes: f1 (oldest) must be evicted, f2 + f3 (800 bytes) stay, in-flight .tmp untouched
        AttachmentsRepository.pruneMediaDiskCache(dir, maxBytes = 850L, maxFiles = 10)

        assertFalse(f1.exists())
        assertTrue(f2.exists())
        assertTrue(f3.exists())
        assertTrue(tmp.exists())
    }

    @Test
    fun pruneMediaDiskCacheEnforcesMaxFilesCap() {
        val dir = tempFolder.newFolder("rp_media_cache_count")
        val files =
            (1..5).map { i ->
                File(dir, "01FILE0000000000000000000$i.bin").apply {
                    writeBytes(ByteArray(10))
                    setLastModified(i * 1_000L)
                }
            }

        AttachmentsRepository.pruneMediaDiskCache(dir, maxBytes = 10_000L, maxFiles = 3)

        val remaining =
            dir
                .listFiles()
                ?.map { it.name }
                ?.sorted()
                .orEmpty()
        assertEquals(3, remaining.size)
        assertFalse(files[0].exists())
        assertFalse(files[1].exists())
        assertTrue(files[2].exists())
        assertTrue(files[3].exists())
        assertTrue(files[4].exists())
    }
}
