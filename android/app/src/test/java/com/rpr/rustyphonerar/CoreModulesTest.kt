package com.rpr.rustyphonerar

import com.rpr.rustyphonerar.core.ArchiveEntry
import com.rpr.rustyphonerar.core.ArchiveFormat
import com.rpr.rustyphonerar.core.ArchiveJobState
import com.rpr.rustyphonerar.core.CacheManager
import com.rpr.rustyphonerar.core.CompressionMode
import com.rpr.rustyphonerar.core.DefaultArchiveJobRunner
import com.rpr.rustyphonerar.core.FakeArchiveEngine
import com.rpr.rustyphonerar.core.Formatters
import com.rpr.rustyphonerar.core.StorageModule
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CoreModulesTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun archiveFormat_detectsAllSupportedFormatsAndLongestSuffixFirst() {
        assertEquals(ArchiveFormat.TAR_GZ, ArchiveFormat.detect("backup.tar.gz"))
        assertEquals(ArchiveFormat.TAR_GZ, ArchiveFormat.detect("backup.TGZ"))
        assertEquals(ArchiveFormat.GZ, ArchiveFormat.detect("single.gz"))
        assertEquals(ArchiveFormat.RAR, ArchiveFormat.detect("comic.cbr"))
        assertEquals(ArchiveFormat.SEVEN_Z, ArchiveFormat.detect("ultra.7z"))
        assertEquals(ArchiveFormat.ZIP, ArchiveFormat.detect("photos.zip"))
        assertNull(ArchiveFormat.detect("photo.jpg"))
        assertFalse(ArchiveFormat.isArchiveFile("notes.txt"))
        assertTrue(ArchiveFormat.isArchiveFile("archive.rar"))
    }

    @Test
    fun fakeArchiveEngine_andJobRunner_compressListExtractAndCancel() = runTest {
        val fake = FakeArchiveEngine()
        val runner = DefaultArchiveJobRunner(fake)

        val comp = runner.runCompress(
            context = null,
            title = "Kompres Test",
            inputPaths = listOf("/tmp/a.jpg", "/tmp/b.pdf"),
            outputPath = "/tmp/out.zip",
            format = "zip",
            mode = CompressionMode.FAST_SMART,
            password = "secret"
        )
        assertTrue(comp.ok)
        assertEquals(2, comp.fileCount)
        assertTrue(runner.state.value is ArchiveJobState.Completed)

        val listed = fake.listArchive("/tmp/out.zip")
        assertTrue(listed.ok)
        assertEquals(2, listed.entries.size)
        assertTrue(listed.info?.encrypted == true)

        // Verify cancellation
        val cancelled = fake.extractAll(
            archivePath = "/tmp/out.zip",
            destDir = "/tmp/dest",
            isCancelled = { true }
        )
        assertFalse(cancelled.ok)
        assertTrue(cancelled.cancelled)
    }

    @Test
    fun storageModule_scanSkipsSystemDirsAndMoveAutoRenamesByDefault() = runTest {
        val root = tempFolder.newFolder("storage")
        val downloads = File(root, "Download").apply { mkdirs() }
        val hiddenThumb = File(root, ".thumbnails").apply { mkdirs() }
        val androidData = File(root, "Android/data/pkg").apply { mkdirs() }

        val rar1 = File(downloads, "doc.rar").apply { writeText("rar-content") }
        File(hiddenThumb, "ignored.zip").writeText("ignored")
        File(androidData, "ignored2.7z").writeText("ignored")

        val scanned = StorageModule.scanAllArchives(root)
        assertEquals(1, scanned.size)
        assertEquals("doc.rar", scanned.first().name)

        // Move with conflict: default auto-rename produces `doc (1).rar`
        val dest = File(root, "ArsipGabungan").apply { mkdirs() }
        File(dest, "doc.rar").writeText("existing")

        val moveRes = StorageModule.moveFiles(listOf(rar1), dest, overwrite = false)
        assertEquals(1, moveRes.moved)
        assertEquals(1, moveRes.renamed)
        assertEquals(0, moveRes.failed)
        assertTrue(File(dest, "doc.rar").exists())
        assertTrue(File(dest, "doc (1).rar").exists())
        assertEquals("existing", File(dest, "doc.rar").readText())
        assertEquals("rar-content", File(dest, "doc (1).rar").readText())
    }

    @Test
    fun cacheManager_enforcesLruEvictionOverMaxBytes() {
        val cacheRoot = tempFolder.newFolder("preview_cache")
        val oldest = File(cacheRoot, "old.bin").apply {
            writeBytes(ByteArray(600))
            setLastModified(1_000L)
        }
        val middle = File(cacheRoot, "mid.bin").apply {
            writeBytes(ByteArray(600))
            setLastModified(2_000L)
        }
        val newest = File(cacheRoot, "new.bin").apply {
            writeBytes(ByteArray(600))
            setLastModified(3_000L)
        }

        val evicted = CacheManager.enforceLruLimit(
            rootDir = cacheRoot,
            maxBytes = 1_000L,
            recentFile = newest
        )
        assertEquals(2, evicted)
        assertFalse(oldest.exists())
        assertFalse(middle.exists())
        assertTrue(newest.exists())
    }

    @Test
    fun formatters_formatsHumanReadableSizes() {
        assertEquals("512 B", Formatters.formatSize(512))
        assertEquals("1 KB", Formatters.formatSize(1024))
        assertEquals("1 MB", Formatters.formatSize(1024 * 1024))
    }
}
