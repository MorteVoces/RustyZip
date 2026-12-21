package com.rustyzip.app

import com.rustyzip.app.core.ApkInstaller
import com.rustyzip.app.core.AppBackupManager
import com.rustyzip.app.core.AppUpdater
import com.rustyzip.app.core.ArchiveEngine
import com.rustyzip.app.core.ArchiveEntry
import com.rustyzip.app.core.ArchiveFormat
import com.rustyzip.app.core.ArchiveJobState
import com.rustyzip.app.core.BatchCompressPack
import com.rustyzip.app.core.CacheManager
import com.rustyzip.app.core.CompanionApkAsset
import com.rustyzip.app.core.CompressResult
import com.rustyzip.app.core.CompressionMode
import com.rustyzip.app.core.DefaultArchiveJobRunner
import com.rustyzip.app.core.DiscoveredPc
import com.rustyzip.app.core.FakeArchiveEngine
import com.rustyzip.app.core.Formatters
import com.rustyzip.app.core.LinkPingResult
import com.rustyzip.app.core.LinkRouteMode
import com.rustyzip.app.core.NativeEngine
import com.rustyzip.app.core.NetworkState
import com.rustyzip.app.core.PairedPc
import com.rustyzip.app.core.PcLinkManager
import com.rustyzip.app.core.PcLinkSettings
import com.rustyzip.app.core.SortBy
import com.rustyzip.app.core.StorageModule
import com.rustyzip.app.core.VaultCodec
import com.rustyzip.app.ui.screens.ArchiveEntryTreeHelper
import com.rustyzip.app.ui.screens.ArchiveViewerSortBy
import com.rustyzip.app.ui.screens.PdfMarkupHelper
import com.rustyzip.app.ui.screens.PdfMarkupTool
import com.rustyzip.app.ui.screens.PdfStroke
import com.rustyzip.app.ui.screens.PdfStrokePoint
import com.rustyzip.app.ui.screens.PdfStrokeThickness
import com.rustyzip.app.ui.screens.PdfViewportHelper
import com.rustyzip.app.ui.screens.RemotePcPathHelper
import com.rustyzip.app.ui.theme.AppThemeOption
import com.rustyzip.app.ui.theme.SurfaceMode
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

    @Test
    fun storageModule_smartExtractAvoidsDoubleFolder() {
        val dest = tempFolder.newFolder("extract_dest")
        val archive = File(dest, "my_photos.zip")

        // Single root folder -> extract directly into dest
        val singleRootEntries = listOf(
            ArchiveEntry("holiday/a.jpg", "a.jpg", false, 100, 100, false, 0),
            ArchiveEntry("holiday/b.jpg", "b.jpg", false, 200, 200, false, 0)
        )
        assertEquals(dest, StorageModule.smartExtractTargetDir(archive, singleRootEntries, dest))

        // Multiple root items -> wrap in `dest/my_photos`
        val multiRootEntries = listOf(
            ArchiveEntry("a.jpg", "a.jpg", false, 100, 100, false, 0),
            ArchiveEntry("b.jpg", "b.jpg", false, 200, 200, false, 0)
        )
        assertEquals(
            File(dest, "my_photos"),
            StorageModule.smartExtractTargetDir(archive, multiRootEntries, dest)
        )
    }

    @Test
    fun archiveFormat_detectsNewProFormatsAndSplitParts() {
        assertEquals(ArchiveFormat.TAR_ZST, ArchiveFormat.detect("backup.tar.zst"))
        assertEquals(ArchiveFormat.TAR_ZST, ArchiveFormat.detect("backup.tzst"))
        assertEquals(ArchiveFormat.ZST, ArchiveFormat.detect("single.zst"))
        assertEquals(ArchiveFormat.ISO, ArchiveFormat.detect("ubuntu.iso"))
        assertEquals(ArchiveFormat.APK, ArchiveFormat.detect("app.apk"))
        assertEquals(ArchiveFormat.APK, ArchiveFormat.detect("game.xapk"))
        assertEquals(ArchiveFormat.APK, ArchiveFormat.detect("bundle.apks"))
        assertEquals(ArchiveFormat.ZIP, ArchiveFormat.detect("split.zip.001"))
        assertEquals(ArchiveFormat.SEVEN_Z, ArchiveFormat.detect("split.7z.001"))
        assertEquals(ArchiveFormat.RAR, ArchiveFormat.detect("legacy.r00"))

        assertFalse(ArchiveFormat.isSecondarySplitPart("split.zip.001"))
        assertTrue(ArchiveFormat.isSecondarySplitPart("split.zip.002"))
        assertTrue(ArchiveFormat.isSecondarySplitPart("split.7z.003"))
        assertFalse(ArchiveFormat.isSecondarySplitPart("movie.part1.rar"))
        assertTrue(ArchiveFormat.isSecondarySplitPart("movie.part2.rar"))
        assertTrue(ArchiveFormat.isSecondarySplitPart("movie.part02.rar"))
        assertFalse(ArchiveFormat.isSecondarySplitPart("old.r00"))
        assertTrue(ArchiveFormat.isSecondarySplitPart("old.r01"))

        assertEquals("backup", ArchiveFormat.stripArchiveExtension("backup.tar.zst"))
        assertEquals("split", ArchiveFormat.stripArchiveExtension("split.zip.001"))
        assertEquals("movie", ArchiveFormat.stripArchiveExtension("movie.part1.rar"))
    }

    @Test
    fun storageModule_hidesSecondarySplitPartsAndExpandsForShare() = runTest {
        val root = tempFolder.newFolder("split_storage")
        val dl = File(root, "Download").apply { mkdirs() }

        val p1 = File(dl, "video.zip.001").apply { writeText("part1") }
        val p2 = File(dl, "video.zip.002").apply { writeText("part2") }
        val p3 = File(dl, "video.zip.003").apply { writeText("part3") }

        val r1 = File(dl, "pack.part1.rar").apply { writeText("r1") }
        val r2 = File(dl, "pack.part2.rar").apply { writeText("r2") }

        val scanned = StorageModule.scanAllArchives(root)
        assertEquals(setOf("video.zip.001", "pack.part1.rar"), scanned.map { it.name }.toSet())

        val zipParts = StorageModule.findSplitParts(p1)
        assertEquals(listOf(p1, p2, p3), zipParts)

        val rarParts = StorageModule.findSplitParts(r1)
        assertEquals(listOf(r1, r2), rarParts)

        val expanded = StorageModule.expandSplitPartsForShare(listOf(p1))
        assertEquals(3, expanded.size)
    }

    @Test
    fun fakeArchiveEngine_proMethodsAndBatchExtractAndDeleteSourceSafety() = runTest {
        val fake = FakeArchiveEngine()
        val runner = DefaultArchiveJobRunner(fake)

        val srcDir = tempFolder.newFolder("pro_src")
        val f1 = File(srcDir, "notes.txt").apply { writeText("hello world") }
        val f2 = File(srcDir, "copy.txt").apply { writeText("hello world") }
        val outZip = File(srcDir, "archive.zip")

        // compressPro with autoVerify=false must NOT delete source even if deleteSourceAfterVerified=true
        val compUnverified = runner.runCompressPro(
            context = null,
            title = "Pro Unverified",
            inputPaths = listOf(f1.absolutePath),
            outputPath = outZip.absolutePath,
            format = "zip",
            mode = CompressionMode.FAST_SMART,
            splitSizeBytes = 256L,
            recoveryPercent = 5,
            autoVerify = false,
            deleteSourceAfterVerified = true
        )
        assertTrue(compUnverified.ok)
        assertFalse(compUnverified.verified)
        assertTrue(f1.exists())

        // compressPro with autoVerify=true deletes source after verified
        val compVerified = runner.runCompressPro(
            context = null,
            title = "Pro Verified",
            inputPaths = listOf(f1.absolutePath),
            outputPath = outZip.absolutePath,
            format = "zip",
            mode = CompressionMode.FAST_SMART,
            splitSizeBytes = 256L,
            recoveryPercent = 5,
            autoVerify = true,
            deleteSourceAfterVerified = true
        )
        assertTrue(compVerified.ok)
        assertTrue(compVerified.verified)
        assertEquals(2, compVerified.splitCount)
        assertFalse(f1.exists())

        // modifyZip: add, rename, delete
        val modRes = fake.modifyZip(
            archivePath = outZip.absolutePath,
            addPaths = listOf("/tmp/extra.md"),
            renameMap = mapOf("notes.txt" to "readme.txt"),
            deleteEntries = listOf("extra.md")
        )
        assertTrue(modRes.ok)
        assertTrue(fake.listArchive(outZip.absolutePath).entries.any { it.path == "readme.txt" })

        // readEntryText with truncation
        fake.registerEntryText(outZip.absolutePath, "readme.txt", "0123456789ABCDEF")
        val textRes = fake.readEntryText(outZip.absolutePath, "readme.txt", maxBytes = 8L)
        assertTrue(textRes.ok)
        assertTrue(textRes.truncated)
        assertEquals("01234567", textRes.text)

        // hashFile identical content -> identical hash
        val f2Clone = File(srcDir, "copy2.txt").apply { writeText("hello world") }
        val h1 = fake.hashFile(f2.absolutePath)
        val h2 = fake.hashFile(f2Clone.absolutePath)
        assertTrue(h1.ok && h2.ok)
        assertEquals(h1.hash, h2.hash)

        // extractAllPro with autoHeal on damaged archive
        val damagedFile = File(srcDir, "damaged.rar")
        fake.registerArchive(damagedFile.absolutePath, listOf(ArchiveEntry("a.txt", "a.txt", false, 10, 10, false, 0)))
        val healRes = fake.extractAllPro(damagedFile.absolutePath, srcDir.absolutePath, autoHeal = true, overwrite = true)
        assertTrue(healRes.ok)
        assertTrue(healRes.healed)

        // Batch extract queue
        val batchRes = runner.runBatchExtract(
            context = null,
            archives = listOf(damagedFile, outZip),
            destDir = srcDir,
            smartExtract = true,
            autoHeal = true,
            overwrite = false
        )
        assertFalse(batchRes.cancelled)
        assertEquals(2, batchRes.succeededCount)
        assertEquals(0, batchRes.failedCount)
    }

    @Test
    fun passwordVaultCodec_roundTripsSpecialCharactersAndUpsertsCleanly() {
        val initial = VaultCodec.upsert(emptyList(), "Kerja\t2026", "p@ss\\w\nrd!")
        val added = VaultCodec.upsert(initial, "Pribadi", "secret123")
        // Upserting exact same label+password should not duplicate
        val deduped = VaultCodec.upsert(added, "Pribadi", "secret123")
        assertEquals(2, deduped.size)

        val encoded = VaultCodec.encode(deduped)
        val decoded = VaultCodec.decode(encoded)
        assertEquals(2, decoded.size)
        assertEquals("Pribadi", decoded[0].label)
        assertEquals("secret123", decoded[0].password)
        assertEquals("Kerja\t2026", decoded[1].label)
        assertEquals("p@ss\\w\nrd!", decoded[1].password)

        val afterRemove = VaultCodec.removeById(decoded, decoded[0].id)
        assertEquals(1, afterRemove.size)
    }

    @Test
    fun batchCompressPro_sequentialMultiPackAndCancellation() = runTest {
        val fake = FakeArchiveEngine()
        val runner = DefaultArchiveJobRunner(fake)

        val folderA = tempFolder.newFolder("batch_folder_a")
        val folderB = tempFolder.newFolder("batch_folder_b")
        val destDir = tempFolder.newFolder("batch_dest")

        val f1 = File(folderA, "photo1.jpg").apply { writeBytes(ByteArray(1200)) }
        val f2 = File(folderB, "doc1.pdf").apply { writeBytes(ByteArray(2400)) }
        val f3 = File(folderB, "video1.mp4").apply { writeBytes(ByteArray(3600)) }

        val packs = listOf(
            BatchCompressPack(archiveName = "Foto_Bali", inputPaths = listOf(f1.absolutePath)),
            BatchCompressPack(archiveName = "Dokumen_Kerja", inputPaths = listOf(f2.absolutePath, f3.absolutePath))
        )

        val res = runner.runBatchCompressPro(
            context = null,
            packs = packs,
            destDir = destDir,
            format = "zip",
            mode = CompressionMode.FAST_SMART,
            autoVerify = true,
            deleteSourceAfterVerified = false
        )

        assertFalse(res.cancelled)
        assertEquals(2, res.succeededCount)
        assertEquals(0, res.failedCount)
        assertEquals(2, res.createdFiles.size)
        assertEquals("Foto_Bali.zip", res.createdFiles[0].name)
        assertEquals("Dokumen_Kerja.zip", res.createdFiles[1].name)
        assertTrue(runner.state.value is ArchiveJobState.Completed)

        // Verify both archives were created in FakeArchiveEngine with expected entries
        val listed1 = fake.listArchive(res.createdFiles[0].absolutePath)
        val listed2 = fake.listArchive(res.createdFiles[1].absolutePath)
        assertTrue(listed1.ok && listed2.ok)
        assertEquals(1, listed1.entries.size)
        assertEquals(2, listed2.entries.size)

        // Verify mid-batch cancellation after pack 1
        lateinit var cancellingRunner: DefaultArchiveJobRunner
        val cancellingEngine = object : ArchiveEngine by FakeArchiveEngine() {
            var calls = 0
            override suspend fun compressPro(
                inputPaths: List<String>,
                outputPath: String,
                format: String,
                mode: CompressionMode,
                password: String?,
                splitSizeBytes: Long,
                recoveryPercent: Int,
                autoVerify: Boolean,
                isCancelled: () -> Boolean,
                onProgress: ((Long, Long, String) -> Unit)?
            ): CompressResult {
                calls++
                if (calls == 2) {
                    cancellingRunner.cancelCurrentJob()
                }
                return FakeArchiveEngine().compressPro(
                    inputPaths, outputPath, format, mode, password,
                    splitSizeBytes, recoveryPercent, autoVerify, isCancelled, onProgress
                )
            }
        }
        cancellingRunner = DefaultArchiveJobRunner(cancellingEngine)
        val cancelRes = cancellingRunner.runBatchCompressPro(
            context = null,
            packs = packs,
            destDir = destDir,
            format = "zip",
            mode = CompressionMode.FAST_SMART
        )
        assertTrue(cancelRes.cancelled)
        assertEquals(1, cancelRes.succeededCount)
        assertEquals(1, cancelRes.createdFiles.size)
        assertTrue(cancellingRunner.state.value is ArchiveJobState.Cancelled)
    }

    @Test
    fun appBackupManager_sanitizeAppArchiveName_producesCleanFilenames() {
        assertEquals("WhatsApp_v2.26.1", AppBackupManager.sanitizeAppArchiveName("WhatsApp", "2.26.1"))
        assertEquals("WhatsApp_v2.26.1", AppBackupManager.sanitizeAppArchiveName("WhatsApp", "v2.26.1"))
        assertEquals("My_App_Pro_Max_v1.0.0", AppBackupManager.sanitizeAppArchiveName("  My App: Pro/Max* ", "V1.0.0"))
        assertEquals("RustyZip", AppBackupManager.sanitizeAppArchiveName("RustyZip", ""))
        assertEquals("App_v3.2", AppBackupManager.sanitizeAppArchiveName("   ", "3.2"))
    }

    @Test
    fun apkInstaller_isApkEntryName_filtersValidApksAndIgnoresMacOsMetadata() {
        assertTrue(ApkInstaller.isApkEntryName("base.apk"))
        assertTrue(ApkInstaller.isApkEntryName("splits/config.arm64_v8a.APK"))
        assertTrue(ApkInstaller.isApkEntryName("nested\\split_config.en.apk"))
        assertFalse(ApkInstaller.isApkEntryName("__MACOSX/base.apk"))
        assertFalse(ApkInstaller.isApkEntryName("folder/__MACOSX/split.apk"))
        assertFalse(ApkInstaller.isApkEntryName("._base.apk"))
        assertFalse(ApkInstaller.isApkEntryName("manifest.json"))
        assertFalse(ApkInstaller.isApkEntryName(""))
    }

    @Test
    fun appUpdater_isNewerVersion_comparesSemanticVersionsAccurately() {
        assertTrue(AppUpdater.isNewerVersion("1.2.0", "1.1.0"))
        assertTrue(AppUpdater.isNewerVersion("v2.0.0", "1.9.9"))
        assertTrue(AppUpdater.isNewerVersion("V1.1.1", "v1.1.0"))
        assertTrue(AppUpdater.isNewerVersion("1.1.0.1", "1.1.0"))
        assertFalse(AppUpdater.isNewerVersion("1.1.0", "1.1.0"))
        assertFalse(AppUpdater.isNewerVersion("v1.1.0", "1.1.0"))
        assertFalse(AppUpdater.isNewerVersion("1.0.9", "1.1.0"))
        assertFalse(AppUpdater.isNewerVersion("1.1.0-beta", "1.1.0"))
        assertFalse(AppUpdater.isNewerVersion("", "1.1.0"))
    }

    @Test
    fun storageModule_listDirectoryItems_precomputesMetadataAndSortsDirsFirst() = runTest {
        val dir = tempFolder.newFolder("list_items_dir")
        val sub = File(dir, "BetaFolder").apply { mkdirs() }
        File(sub, "inside1.txt").writeText("a")
        File(sub, "inside2.txt").writeText("b")
        File(sub, ".hidden_inside").writeText("h")
        File(dir, ".dotfile").writeText("ignored")
        File(dir, "alpha.txt").apply { writeBytes(ByteArray(256)) }
        File(dir, "zeta.zip").apply { writeBytes(ByteArray(1024)) }

        val byName = StorageModule.listDirectoryItems(dir, SortBy.NAME)
        assertEquals(3, byName.size)
        assertTrue(byName[0].isDir)
        assertEquals("BetaFolder", byName[0].name)
        assertEquals(2, byName[0].childCount)
        assertEquals("alpha.txt", byName[1].name)
        assertEquals(256L, byName[1].size)
        assertEquals("zeta.zip", byName[2].name)
        assertEquals(1024L, byName[2].size)

        val bySize = StorageModule.listDirectoryItems(dir, SortBy.SIZE)
        assertEquals("BetaFolder", bySize[0].name)
        assertEquals("zeta.zip", bySize[1].name)
        assertEquals("alpha.txt", bySize[2].name)
    }

    @Test
    fun fakeArchiveEngine_searchShredAndOptimizeMedia() = runTest {
        val fake = FakeArchiveEngine()

        // 1. searchInArchives across multiple archives
        fake.registerArchive(
            "/storage/emulated/0/Download/work.zip",
            listOf(
                ArchiveEntry("docs/invoice_2026.pdf", "invoice_2026.pdf", false, 4096, 2048, false, 0),
                ArchiveEntry("docs/notes.txt", "notes.txt", false, 512, 256, false, 0)
            )
        )
        fake.registerArchive(
            "/storage/emulated/0/Download/backup.7z",
            listOf(
                ArchiveEntry("finance/INVOICE_jan.xlsx", "INVOICE_jan.xlsx", false, 8192, 3000, false, 0),
                ArchiveEntry("photos/beach.jpg", "beach.jpg", false, 12000, 12000, false, 0)
            )
        )

        val searchRes = fake.searchInArchives(
            archivePaths = listOf(
                "/storage/emulated/0/Download/work.zip",
                "/storage/emulated/0/Download/backup.7z"
            ),
            query = "invoice",
            maxResults = 10
        )
        assertTrue(searchRes.ok)
        assertEquals(2, searchRes.scannedArchives)
        assertEquals(2, searchRes.matches.size)
        assertEquals("work.zip", searchRes.matches[0].archiveName)
        assertEquals("invoice_2026.pdf", searchRes.matches[0].entryName)
        assertEquals("backup.7z", searchRes.matches[1].archiveName)

        val limitedRes = fake.searchInArchives(
            archivePaths = listOf(
                "/storage/emulated/0/Download/work.zip",
                "/storage/emulated/0/Download/backup.7z"
            ),
            query = "invoice",
            maxResults = 1
        )
        assertTrue(limitedRes.ok)
        assertEquals(1, limitedRes.matches.size)

        // 2. optimizeAndStripMedia
        val workDir = tempFolder.newFolder("media_opt_test")
        val jpgIn = File(workDir, "camera.jpg").apply { writeBytes(ByteArray(128) { it.toByte() }) }
        val jpgOut = File(workDir, "camera_clean.jpg")
        val optRes = fake.optimizeAndStripMedia(
            inputPath = jpgIn.absolutePath,
            outputPath = jpgOut.absolutePath,
            stripExif = true,
            optimizePng = false
        )
        assertTrue(optRes.ok)
        assertTrue(optRes.modified)
        assertTrue(jpgOut.exists())
        assertTrue(optRes.optimizedSize < optRes.originalSize)

        // 3. shredFiles
        val secretFile = File(workDir, "secret.pdf").apply { writeText("top-secret") }
        val shredRes = fake.shredFiles(listOf(secretFile.absolutePath))
        assertTrue(shredRes.ok)
        assertEquals(1, shredRes.shreddedCount)
        assertEquals(0, shredRes.failedCount)
        assertFalse(secretFile.exists())
        assertTrue(secretFile.absolutePath in fake.shreddedPaths)
    }

    @Test
    fun archiveJobRunner_stripExifOptimizePngAndShredSourceAfterVerified() = runTest {
        val fake = FakeArchiveEngine()
        val runner = DefaultArchiveJobRunner(fake)

        val srcDir = tempFolder.newFolder("superpowers_src")
        val destDir = tempFolder.newFolder("superpowers_dest")
        val photoJpg = File(srcDir, "vacation.jpg").apply { writeBytes(ByteArray(256) { 1 }) }
        val iconPng = File(srcDir, "logo.png").apply { writeBytes(ByteArray(256) { 2 }) }
        val docTxt = File(srcDir, "readme.txt").apply { writeText("plain text") }
        val outZip = File(destDir, "clean_pack.zip")

        val compRes = runner.runCompressPro(
            context = null,
            title = "Superpowers Compress",
            inputPaths = listOf(photoJpg.absolutePath, iconPng.absolutePath, docTxt.absolutePath),
            outputPath = outZip.absolutePath,
            format = "zip",
            mode = CompressionMode.FAST_SMART,
            autoVerify = true,
            deleteSourceAfterVerified = true,
            stripExifMetadata = true,
            optimizePngLossless = true,
            shredSourceAfterVerified = true
        )

        assertTrue(compRes.ok)
        assertTrue(compRes.verified)
        assertEquals(3, compRes.fileCount)
        // Only jpg and png should have been processed through optimizeAndStripMedia
        assertTrue(photoJpg.absolutePath in fake.optimizedInputs)
        assertTrue(iconPng.absolutePath in fake.optimizedInputs)
        assertFalse(docTxt.absolutePath in fake.optimizedInputs)
        // Original sources should be shredded via engine.shredFiles
        assertFalse(photoJpg.exists())
        assertFalse(iconPng.exists())
        assertFalse(docTxt.exists())
        assertEquals(
            setOf(photoJpg.absolutePath, iconPng.absolutePath, docTxt.absolutePath),
            fake.shreddedPaths.toSet()
        )

        // Batch compress with stripExif + shredSourceAfterVerified
        val batchPhoto = File(srcDir, "batch.jpg").apply { writeBytes(ByteArray(128) { 3 }) }
        val batchRes = runner.runBatchCompressPro(
            context = null,
            packs = listOf(BatchCompressPack("BatchClean", listOf(batchPhoto.absolutePath))),
            destDir = destDir,
            format = "zip",
            mode = CompressionMode.FAST_SMART,
            autoVerify = true,
            deleteSourceAfterVerified = true,
            stripExifMetadata = true,
            optimizePngLossless = false,
            shredSourceAfterVerified = true
        )
        assertTrue(batchRes.succeededCount == 1)
        assertTrue(batchPhoto.absolutePath in fake.optimizedInputs)
        assertFalse(batchPhoto.exists())
        assertTrue(batchPhoto.absolutePath in fake.shreddedPaths)
    }

    @Test
    fun archiveFormat_detectsRzxAndStorageModuleScansRzx() = runTest {
        assertEquals(ArchiveFormat.RZX, ArchiveFormat.detect("backup.rzx"))
        assertEquals(ArchiveFormat.RZX, ArchiveFormat.detect("PROJECT_VAULT.RZX"))
        assertEquals("rzx", ArchiveFormat.RZX.id)
        assertEquals("RZX", ArchiveFormat.extensionLabel("backup.rzx"))
        assertTrue(ArchiveFormat.RZX.supportsCompression)
        assertTrue(ArchiveFormat.isArchiveFile("backup.rzx"))
        assertEquals("backup", ArchiveFormat.stripArchiveExtension("backup.rzx"))

        val root = tempFolder.newFolder("rzx_storage")
        val docs = File(root, "Documents").apply { mkdirs() }
        val rzxFile = File(docs, "photos.rzx").apply { writeText("RZX1") }
        val scanned = StorageModule.scanAllArchives(root)
        assertEquals(listOf(rzxFile), scanned)
    }

    @Test
    fun rzxCompressResult_andJobRunner_propagatesDedupSavedBytes() = runTest {
        // Default dedupSavedBytes is 0L for backward compatibility
        assertEquals(0L, CompressResult(ok = true).dedupSavedBytes)
        assertEquals(262_144L, CompressResult(ok = true, dedupSavedBytes = 262_144L).dedupSavedBytes)

        val fake = FakeArchiveEngine().apply {
            simulatedDedupSavedBytes = 524_288L
        }
        val runner = DefaultArchiveJobRunner(fake)

        val srcDir = tempFolder.newFolder("rzx_src")
        val destDir = tempFolder.newFolder("rzx_dest")
        val f1 = File(srcDir, "a.bin").apply { writeBytes(ByteArray(1024) { 7 }) }
        val f2 = File(srcDir, "b.bin").apply { writeBytes(ByteArray(1024) { 7 }) }

        // Single RZX compress propagates dedupSavedBytes into ArchiveJobState.Completed
        val rzxOut = File(destDir, "dedup_pack.rzx")
        val rzxRes = runner.runCompressPro(
            context = null,
            title = "Kompres RZX",
            inputPaths = listOf(f1.absolutePath, f2.absolutePath),
            outputPath = rzxOut.absolutePath,
            format = "rzx",
            mode = CompressionMode.BALANCED,
            password = "xchacha-secret",
            recoveryPercent = 5,
            autoVerify = true
        )
        assertTrue(rzxRes.ok)
        assertEquals(524_288L, rzxRes.dedupSavedBytes)
        val completedSingle = runner.state.value as ArchiveJobState.Completed
        assertEquals(524_288L, completedSingle.dedupSavedBytes)

        // Non-RZX format keeps dedupSavedBytes = 0L
        val zipOut = File(destDir, "plain.zip")
        val zipRes = runner.runCompressPro(
            context = null,
            title = "Kompres ZIP",
            inputPaths = listOf(f1.absolutePath),
            outputPath = zipOut.absolutePath,
            format = "zip",
            mode = CompressionMode.FAST_SMART
        )
        assertTrue(zipRes.ok)
        assertEquals(0L, zipRes.dedupSavedBytes)
        val completedZip = runner.state.value as ArchiveJobState.Completed
        assertEquals(0L, completedZip.dedupSavedBytes)

        // Batch RZX compress sums dedupSavedBytes across all packs
        val batchRes = runner.runBatchCompressPro(
            context = null,
            packs = listOf(
                BatchCompressPack("PackOne", listOf(f1.absolutePath)),
                BatchCompressPack("PackTwo", listOf(f2.absolutePath))
            ),
            destDir = destDir,
            format = "rzx",
            mode = CompressionMode.BALANCED
        )
        assertEquals(2, batchRes.succeededCount)
        assertEquals(1_048_576L, batchRes.totalDedupSavedBytes)
        assertEquals("PackOne.rzx", batchRes.createdFiles[0].name)
        assertEquals("PackTwo.rzx", batchRes.createdFiles[1].name)
        val completedBatch = runner.state.value as ArchiveJobState.Completed
        assertEquals(1_048_576L, completedBatch.dedupSavedBytes)
    }

    @Test
    fun pcLinkManager_parsePairingQrJson_parsesValidAndRejectsInvalid() {
        val validJson = """
            {
              "version": 1,
              "deviceId": "win-pc-01",
              "deviceName": "Workstation \"Pro\"",
              "lanAddrs": ["192.168.1.42:47821", "10.0.0.5:47821"],
              "usbAddr": "127.0.0.1:47823",
              "port": 47821,
              "pin": "482910",
              "secretHex": "0123456789abcdef0123456789abcdef",
              "p2pEnabled": true
            }
        """.trimIndent()

        val parsed = PcLinkManager.parsePairingQrJson(validJson)
        assertTrue(parsed != null)
        assertEquals(1, parsed!!.version)
        assertEquals("win-pc-01", parsed.deviceId)
        assertEquals("Workstation \"Pro\"", parsed.deviceName)
        assertEquals(listOf("192.168.1.42:47821", "10.0.0.5:47821"), parsed.lanAddrs)
        assertEquals("127.0.0.1:47823", parsed.usbAddr)
        assertEquals(47821, parsed.port)
        assertEquals("482910", parsed.pin)
        assertEquals("0123456789abcdef0123456789abcdef", parsed.secretHex)
        assertTrue(parsed.p2pEnabled)

        // Legacy QR with usbAddr pointing to phone receiver port 47821 upgrades automatically to 47823
        val legacyQr = PcLinkManager.parsePairingQrJson(
            """{"deviceId":"pc-old","deviceName":"Old PC","lanAddrs":["192.168.1.7"],"usbAddr":"127.0.0.1:47821","port":47821,"pin":"111222","secretHex":"aa"}"""
        )!!
        assertEquals(PcLinkManager.DEFAULT_USB_ADDR, legacyQr.usbAddr)

        // Invalid / incomplete payloads return null
        assertNull(PcLinkManager.parsePairingQrJson(""))
        assertNull(PcLinkManager.parsePairingQrJson("not json"))
        assertNull(PcLinkManager.parsePairingQrJson("""{"deviceId":"pc1","port":47821}"""))
        assertNull(PcLinkManager.parsePairingQrJson("""{"deviceId":"pc1","pin":"123456","port":99999}"""))
    }

    @Test
    fun pcLinkSettings_defaultsAndLinkRouteModeSelection() {
        val defaults = PcLinkSettings()
        assertEquals(LinkRouteMode.AUTO, defaults.routeMode)
        assertTrue(defaults.allowLan)
        assertTrue(defaults.allowUsb)
        assertFalse(defaults.allowP2p)
        assertTrue(defaults.autoPackRzx)
        assertTrue(defaults.autoAcceptFromPc)
        assertTrue(defaults.receiveServerEnabled)
        assertTrue(defaults.autoBackupDirs.isEmpty())

        assertEquals(LinkRouteMode.AUTO, LinkRouteMode.fromId("auto"))
        assertEquals(LinkRouteMode.WIFI_LAN, LinkRouteMode.fromId("lan"))
        assertEquals(LinkRouteMode.USB, LinkRouteMode.fromId("USB"))
        assertEquals(LinkRouteMode.REMOTE_P2P, LinkRouteMode.fromId("p2p"))
        assertEquals(LinkRouteMode.AUTO, LinkRouteMode.fromId("unknown"))
        assertEquals(LinkRouteMode.AUTO, LinkRouteMode.fromId(null))

        val pc = PairedPc(
            deviceId = "win-1",
            deviceName = "My Windows PC",
            lastAddr = "192.168.1.20:47821",
            usbAddr = PcLinkManager.DEFAULT_USB_ADDR,
            lastRoute = "lan",
            secretHex = "aabbcc"
        )

        assertEquals(47823, PcLinkManager.DEFAULT_USB_PORT)
        assertEquals("127.0.0.1:47823", PcLinkManager.DEFAULT_USB_ADDR)

        assertEquals(
            "192.168.1.20:47821" to "lan",
            PcLinkManager.resolveTargetAddress(pc, defaults)
        )
        assertEquals(
            "127.0.0.1:47823" to "usb",
            PcLinkManager.resolveTargetAddress(pc, defaults.copy(routeMode = LinkRouteMode.USB))
        )
        assertEquals(
            "192.168.1.20:47821" to "p2p",
            PcLinkManager.resolveTargetAddress(pc, defaults.copy(routeMode = LinkRouteMode.REMOTE_P2P))
        )
        // AUTO falls back to USB when LAN is disabled
        assertEquals(
            "127.0.0.1:47823" to "usb",
            PcLinkManager.resolveTargetAddress(pc, defaults.copy(allowLan = false, allowUsb = true))
        )

        // Pairing QR route resolution
        val qr = PcLinkManager.parsePairingQrJson(
            """{"deviceId":"win-1","deviceName":"PC","lanAddrs":["192.168.1.99"],"usbAddr":"127.0.0.1:47823","port":47821,"pin":"111222","secretHex":"ff"}"""
        )!!
        assertEquals("192.168.1.99:47821" to "lan", PcLinkManager.resolvePairingAddress(qr, LinkRouteMode.AUTO))
        assertEquals("127.0.0.1:47823" to "usb", PcLinkManager.resolvePairingAddress(qr, LinkRouteMode.USB))
    }

    @Test
    fun fakeArchiveEngine_extractSelected_andConvertArchive() = runTest {
        val fake = FakeArchiveEngine().apply {
            simulatedDedupSavedBytes = 65_536L
        }
        val workDir = tempFolder.newFolder("convert_select_test")
        val srcZip = File(workDir, "project.zip").apply { writeText("dummy-zip") }
        val dstRzx = File(workDir, "project.rzx")
        val extractDir = File(workDir, "out").apply { mkdirs() }

        fake.registerArchive(
            srcZip.absolutePath,
            listOf(
                ArchiveEntry("src/Main.kt", "Main.kt", false, 2048, 1024, false, 0),
                ArchiveEntry("src/ui/App.kt", "App.kt", false, 4096, 2048, false, 0),
                ArchiveEntry("README.md", "README.md", false, 512, 256, false, 0)
            )
        )

        // 1. extractSelected with explicit file + virtual folder prefix
        val selRes = fake.extractSelected(
            archivePath = srcZip.absolutePath,
            entryPaths = listOf("src/ui/", "README.md"),
            destDir = extractDir.absolutePath,
            overwrite = true
        )
        assertTrue(selRes.ok)
        assertEquals(2, selRes.count)
        assertEquals(2, selRes.extractedPaths.size)
        assertTrue(selRes.extractedPaths.any { it.endsWith("App.kt") })
        assertTrue(selRes.extractedPaths.any { it.endsWith("README.md") })

        // Missing archive fails cleanly
        val missingRes = fake.extractSelected("/nonexistent.zip", listOf("a.txt"), extractDir.absolutePath)
        assertFalse(missingRes.ok)

        // 2. convertArchive to RZX with progress, password, recovery & deleteSourceAfterVerify
        val progressEvents = mutableListOf<String>()
        val convRes = fake.convertArchive(
            srcPath = srcZip.absolutePath,
            destPath = dstRzx.absolutePath,
            targetFormat = "rzx",
            mode = CompressionMode.BALANCED,
            dstPassword = "rzx-password",
            recoveryPercent = 5,
            deleteSourceAfterVerify = true,
            onProgress = { _, _, file -> progressEvents.add(file) }
        )
        assertTrue(convRes.ok)
        assertTrue(convRes.verified)
        assertEquals(3, convRes.fileCount)
        assertEquals(dstRzx.absolutePath, convRes.outputPath)
        assertEquals("${dstRzx.absolutePath}.rprrec", convRes.recoveryPath)
        assertEquals(65_536L, convRes.dedupSavedBytes)
        assertEquals(3, progressEvents.size)
        assertFalse(srcZip.exists())

        val convertedList = fake.listArchive(dstRzx.absolutePath)
        assertTrue(convertedList.ok)
        assertEquals(3, convertedList.entries.size)
        assertTrue(convertedList.info?.encrypted == true)

        // 3. Cancelled conversion
        val cancelConv = fake.convertArchive(
            srcPath = dstRzx.absolutePath,
            destPath = File(workDir, "cancelled.7z").absolutePath,
            targetFormat = "7z",
            isCancelled = { true }
        )
        assertFalse(cancelConv.ok)
        assertTrue(cancelConv.cancelled)
    }

    @Test
    fun archiveEntryTreeHelper_groupsVirtualFoldersSortsSearchesAndStepsUp() {
        val entries = listOf(
            ArchiveEntry("src/ui/Home.kt", "Home.kt", false, 4096, 1200, false, 0),
            ArchiveEntry("src/ui/Theme.kt", "Theme.kt", false, 1024, 400, false, 0),
            ArchiveEntry("src/Core.kt", "Core.kt", false, 8192, 2400, false, 0),
            ArchiveEntry("assets/logo.png", "logo.png", false, 16384, 15000, false, 0),
            ArchiveEntry("README.md", "README.md", false, 512, 256, false, 0),
            ArchiveEntry("LICENSE", "LICENSE", false, 2048, 1000, false, 0)
        )

        // Root folder view: folders first (assets, src), then files sorted by name (LICENSE, README.md)
        val rootNodes = ArchiveEntryTreeHelper.buildVisibleNodes(entries, currentSubPath = "")
        assertEquals(listOf("assets", "src", "LICENSE", "README.md"), rootNodes.map { it.name })
        assertTrue(rootNodes[0].isDir && rootNodes[0].childCount == 1)
        assertTrue(rootNodes[1].isDir && rootNodes[1].childCount == 3)
        assertFalse(rootNodes[2].isDir)

        // Subfolder view at "src/"
        val srcNodes = ArchiveEntryTreeHelper.buildVisibleNodes(entries, currentSubPath = "src/")
        assertEquals(listOf("ui", "Core.kt"), srcNodes.map { it.name })
        assertTrue(srcNodes[0].isDir && srcNodes[0].fullPath == "src/ui/")
        assertEquals(2, srcNodes[0].childCount)

        // Flat view sorted by SIZE descending
        val flatBySize = ArchiveEntryTreeHelper.buildVisibleNodes(
            entries = entries,
            currentSubPath = "",
            flatView = true,
            sortBy = ArchiveViewerSortBy.SIZE
        )
        assertEquals(6, flatBySize.size)
        assertEquals("logo.png", flatBySize.first().name)
        assertEquals("README.md", flatBySize.last().name)

        // Search query filters across nested paths
        val searchNodes = ArchiveEntryTreeHelper.buildVisibleNodes(
            entries = entries,
            currentSubPath = "",
            searchQuery = "kt"
        )
        assertEquals(listOf("Core.kt", "Home.kt", "Theme.kt"), searchNodes.map { it.name })

        // Step up subfolder path
        assertEquals("src/", ArchiveEntryTreeHelper.stepUpSubPath("src/ui/"))
        assertEquals("", ArchiveEntryTreeHelper.stepUpSubPath("src/"))
        assertEquals("", ArchiveEntryTreeHelper.stepUpSubPath(""))

        // Expand selected folder + file into concrete entry paths
        val expanded = ArchiveEntryTreeHelper.expandSelectedPaths(
            selectedPaths = setOf("src/ui/", "README.md"),
            allEntries = entries
        )
        assertEquals(
            setOf("src/ui/Home.kt", "src/ui/Theme.kt", "README.md"),
            expanded.toSet()
        )
    }

    @Test
    fun pcLinkManager_tailscaleQrParsing_ipDetection_andMultiAddressAutoSwitch() {
        // 1. QR JSON with optional tailscaleIp
        val qrWithTs = PcLinkManager.parsePairingQrJson(
            """
            {
              "version": 1,
              "deviceId": "win-home-01",
              "deviceName": "Home Desktop",
              "lanAddrs": ["192.168.1.50:47821"],
              "usbAddr": "127.0.0.1:47821",
              "tailscaleIp": "100.88.12.34",
              "port": 47821,
              "pin": "654321",
              "secretHex": "abcdef0123456789"
            }
            """.trimIndent()
        )
        assertTrue(qrWithTs != null)
        assertEquals("100.88.12.34", qrWithTs!!.tailscaleIp)
        assertEquals("192.168.1.50:47821" to "lan", PcLinkManager.resolvePairingAddress(qrWithTs, LinkRouteMode.AUTO))
        assertEquals("100.88.12.34:47821" to "tailscale", PcLinkManager.resolvePairingAddress(qrWithTs, LinkRouteMode.REMOTE_P2P))

        // QR without LAN falls back to Tailscale in AUTO
        val qrTsOnly = PcLinkManager.parsePairingQrJson(
            """{"deviceId":"win-remote","deviceName":"Office PC","lanAddrs":[],"tailscaleIp":"100.100.2.3","port":47821,"pin":"111222","secretHex":"aa"}"""
        )!!
        assertEquals("100.100.2.3:47821" to "tailscale", PcLinkManager.resolvePairingAddress(qrTsOnly, LinkRouteMode.AUTO))

        // Backwards compatibility: QR without tailscaleIp defaults to ""
        val qrLegacy = PcLinkManager.parsePairingQrJson(
            """{"deviceId":"win-old","deviceName":"Legacy PC","lanAddrs":["192.168.1.9"],"port":47821,"pin":"999000","secretHex":"bb"}"""
        )!!
        assertEquals("", qrLegacy.tailscaleIp)

        // 2. isTailscaleIp (CGNAT 100.64.0.0/10 = 100.64.0.0 .. 100.127.255.255)
        assertTrue(PcLinkManager.isTailscaleIp("100.64.0.1"))
        assertTrue(PcLinkManager.isTailscaleIp("100.100.55.12:47821"))
        assertTrue(PcLinkManager.isTailscaleIp("100.127.255.254"))
        assertFalse(PcLinkManager.isTailscaleIp("100.63.255.255"))
        assertFalse(PcLinkManager.isTailscaleIp("100.128.0.0"))
        assertFalse(PcLinkManager.isTailscaleIp("192.168.1.10:47821"))
        assertFalse(PcLinkManager.isTailscaleIp("127.0.0.1:47821"))
        assertFalse(PcLinkManager.isTailscaleIp("100.100.100.300"))
        assertFalse(PcLinkManager.isTailscaleIp(""))

        // 3. resolveTargetAddress with Tailscale
        val pc = PairedPc(
            deviceId = "win-home-01",
            deviceName = "Home Desktop",
            lastAddr = "192.168.1.50:47821",
            usbAddr = PcLinkManager.DEFAULT_USB_ADDR,
            lastRoute = "lan",
            secretHex = "abcdef",
            tailscaleAddr = "100.88.12.34:47821"
        )
        val autoSettings = PcLinkSettings(routeMode = LinkRouteMode.AUTO, allowLan = true, allowUsb = true)
        assertEquals("100.88.12.34:47821" to "tailscale", PcLinkManager.resolveTargetAddress(pc, autoSettings.copy(routeMode = LinkRouteMode.REMOTE_P2P)))
        assertEquals("100.88.12.34:47821" to "tailscale", PcLinkManager.resolveTargetAddress(pc, autoSettings.copy(allowLan = false)))

        // 4. probeCandidateRoutes priority order: USB (250ms) -> LAN (450ms) -> UDP rediscovery -> Tailscale (1200ms, VPN only)
        val vpnOnWifi = NetworkState(hasInternet = true, onWifi = true, onCellular = false, hasVpn = true)
        val probedOrder = mutableListOf<Pair<String, Int>>()
        val tsWinner = PcLinkManager.probeCandidateRoutes(
            pc = pc,
            settings = autoSettings,
            tcpProbe = { addr, timeoutMs ->
                probedOrder.add(addr to timeoutMs)
                addr == "100.88.12.34:47821"
            },
            lanRediscover = { null },
            networkState = vpnOnWifi
        )
        assertEquals("100.88.12.34:47821" to "tailscale", tsWinner)
        assertEquals(
            listOf(
                "127.0.0.1:47823" to 250,
                "192.168.1.50:47821" to 450,
                "100.88.12.34:47821" to 1200
            ),
            probedOrder
        )

        // USB wins immediately when reachable
        val usbWinner = PcLinkManager.probeCandidateRoutes(
            pc = pc,
            settings = autoSettings,
            tcpProbe = { addr, _ -> addr == "127.0.0.1:47823" },
            networkState = vpnOnWifi
        )
        assertEquals("127.0.0.1:47823" to "usb", usbWinner)

        // LAN wins when USB fails and LAN succeeds
        val lanWinner = PcLinkManager.probeCandidateRoutes(
            pc = pc,
            settings = autoSettings,
            tcpProbe = { addr, _ -> addr == "192.168.1.50:47821" },
            networkState = vpnOnWifi
        )
        assertEquals("192.168.1.50:47821" to "lan", lanWinner)

        // UDP LAN rediscovery wins when stale LAN IP fails and PC replies with new DHCP IP
        val rediscoveredWinner = PcLinkManager.probeCandidateRoutes(
            pc = pc,
            settings = autoSettings,
            tcpProbe = { addr, _ -> addr == "100.88.12.34:47821" },
            lanRediscover = { "192.168.1.99:47821" },
            networkState = vpnOnWifi
        )
        assertEquals("192.168.1.99:47821" to "lan", rediscoveredWinner)
    }

    @Test
    fun pcLinkManager_multiLanBackwardsCompat_loopbackProtection_parallelVerify_andFriendlyErrors() = runTest {
        // 1. DEFAULT_USB_PORT / DEFAULT_USB_ADDR must never collide with phone receiver port 47821
        assertEquals(47823, PcLinkManager.DEFAULT_USB_PORT)
        assertEquals("127.0.0.1:47823", PcLinkManager.DEFAULT_USB_ADDR)

        // 2. Legacy JSON backwards compatibility: missing lanAddrs + legacy usbAddr 127.0.0.1:47821
        val legacyJson = """
            [
              {
                "deviceId": "win-legacy",
                "deviceName": "Legacy Desktop",
                "lastAddr": "192.168.1.44:47821",
                "usbAddr": "127.0.0.1:47821",
                "lastRoute": "lan",
                "secretHex": "deadbeef"
              },
              {
                "deviceId": "win-ts-only",
                "deviceName": "Remote Desktop",
                "lastAddr": "100.80.1.2:47821",
                "secretHex": "cafebabe",
                "tailscaleAddr": "100.80.1.2:47821"
              },
              {
                "deviceId": "win-multi",
                "deviceName": "Multi NIC PC",
                "lastAddr": "192.168.1.10:47821",
                "usbAddr": "127.0.0.1:47823",
                "secretHex": "112233",
                "lanAddrs": ["192.168.1.10", "10.0.0.25:47821", "127.0.0.1:47821", "100.88.1.9:47821", "192.168.1.10:47821"]
              }
            ]
        """.trimIndent()
        val parsedList = PcLinkManager.parsePairedPcsJson(legacyJson)
        assertEquals(3, parsedList.size)
        // Legacy LAN PC gets lanAddrs populated from lastAddr and usbAddr upgraded to 47823
        assertEquals(listOf("192.168.1.44:47821"), parsedList[0].lanAddrs)
        assertEquals("127.0.0.1:47823", parsedList[0].usbAddr)
        // Tailscale-only PC does not pollute lanAddrs with Tailscale IP
        assertTrue(parsedList[1].lanAddrs.isEmpty())
        // Multi-LAN PC normalizes, deduplicates, and filters loopback/Tailscale
        assertEquals(listOf("192.168.1.10:47821", "10.0.0.25:47821"), parsedList[2].lanAddrs)

        // 3. Self-loopback port 47821 protection
        assertEquals(
            "127.0.0.1:47823",
            PcLinkManager.normalizeUsbAddr("127.0.0.1:47821", localServerPort = 47821, localServerRunning = true)
        )
        assertNull(
            PcLinkManager.normalizeUsbAddr("127.0.0.1:47823", localServerPort = 47823, localServerRunning = true)
        )
        val candidatesWithLocalServer = PcLinkManager.buildRouteCandidates(
            pc = parsedList[0].copy(
                lanAddrs = listOf("192.168.1.44:47821", "192.168.0.55:47821"),
                tailscaleAddr = "100.90.10.1:47821"
            ),
            localServerPort = 47821,
            localServerRunning = true,
            networkState = NetworkState(hasInternet = true, onWifi = true, onCellular = false, hasVpn = true)
        )
        assertFalse(candidatesWithLocalServer.any { it.addr == "127.0.0.1:47821" })
        assertEquals(
            listOf("127.0.0.1:47823", "192.168.1.44:47821", "192.168.0.55:47821", "100.90.10.1:47821"),
            candidatesWithLocalServer.map { it.addr }
        )
        assertEquals(listOf(250, 450, 450, 1200), candidatesWithLocalServer.map { it.timeoutMs })

        // 4. Parallel verified probing: skips candidate failing linkPing / deviceId mismatch and picks next verified route
        val multiPc = PairedPc(
            deviceId = "pc-expected",
            deviceName = "Work PC",
            lastAddr = "192.168.1.10:47821",
            usbAddr = "127.0.0.1:47821", // legacy port — auto-upgraded to 47823
            secretHex = "secret",
            tailscaleAddr = "100.77.88.99:47821",
            lanAddrs = listOf("192.168.1.10:47821", "10.0.0.25:47821")
        )
        val pingedAddrs = mutableListOf<String>()
        val verifiedFallback = PcLinkManager.probeAndVerifyRoutes(
            pc = multiPc,
            localServerPort = 47821,
            localServerRunning = true,
            tcpProbe = { addr, _ ->
                // Simulate USB (wrong server_nonce), LAN1 (wrong deviceId), LAN2 (valid PC), Tailscale (reachable)
                addr in setOf(
                    "127.0.0.1:47823",
                    "192.168.1.10:47821",
                    "10.0.0.25:47821",
                    "100.77.88.99:47821"
                )
            },
            verifyPing = { addr ->
                pingedAddrs.add(addr)
                when (addr) {
                    "127.0.0.1:47823" -> LinkPingResult(ok = false, error = "missing field `server_nonce`")
                    "192.168.1.10:47821" -> LinkPingResult(ok = true, deviceId = "wrong-pc-id")
                    "10.0.0.25:47821" -> LinkPingResult(ok = true, deviceId = "pc-expected", deviceName = "Work PC")
                    else -> LinkPingResult(ok = true, deviceId = "pc-expected", deviceName = "Work PC")
                }
            },
            elapsedMsSince = { 7L }
        )
        assertTrue(verifiedFallback.ping.ok)
        assertEquals("10.0.0.25:47821", verifiedFallback.addr)
        assertEquals("lan", verifiedFallback.route)
        assertEquals(7L, verifiedFallback.ping.latencyMs)
        assertEquals(
            listOf("127.0.0.1:47823", "192.168.1.10:47821", "10.0.0.25:47821"),
            pingedAddrs
        )

        // UDP rediscovery catches changed router IP and surfaces rediscoveredLan
        val rediscovered = PcLinkManager.probeAndVerifyRoutes(
            pc = multiPc,
            tcpProbe = { addr, _ -> addr == "100.77.88.99:47821" },
            verifyPing = { addr ->
                LinkPingResult(ok = true, deviceId = "pc-expected", deviceName = "Work PC", activeAddr = addr)
            },
            lanRediscover = {
                listOf(
                    DiscoveredPc(
                        deviceId = "pc-expected",
                        deviceName = "Work PC",
                        addr = "192.168.1.200",
                        port = 47821,
                        route = "lan"
                    )
                )
            },
            elapsedMsSince = { 4L }
        )
        assertTrue(rediscovered.ping.ok)
        assertEquals("192.168.1.200:47821", rediscovered.addr)
        assertEquals("192.168.1.200:47821", rediscovered.rediscoveredLan)
        assertEquals("lan", rediscovered.route)
        assertEquals(4L, rediscovered.ping.latencyMs)

        // All probes fail -> returns friendlyReason
        val offline = PcLinkManager.probeAndVerifyRoutes(
            pc = multiPc,
            tcpProbe = { _, _ -> false },
            verifyPing = { LinkPingResult(ok = false) },
            lastProbeError = { "os error 10061: actively refused" }
        )
        assertFalse(offline.ping.ok)
        assertEquals(-1L, offline.ping.latencyMs)
        assertTrue(offline.ping.friendlyReason!!.contains("PC Link Server is off", ignoreCase = true))

        // 5. friendlyConnectionError translations
        assertTrue(PcLinkManager.friendlyConnectionError("os error 10061", false).contains("PC Link Server is off", ignoreCase = true))
        assertTrue(PcLinkManager.friendlyConnectionError("actively refused it", true).contains("PC Link Server is off", ignoreCase = true))
        assertTrue(PcLinkManager.friendlyConnectionError("missing field `server_nonce`", false).contains("re-scan QR", ignoreCase = true))
        assertTrue(PcLinkManager.friendlyConnectionError("connect timed out", true).contains("Tailscale", ignoreCase = true))
        assertTrue(PcLinkManager.friendlyConnectionError("connect timed out", false).contains("same Wi-Fi", ignoreCase = true))
        assertTrue(PcLinkManager.friendlyConnectionError("Network is unreachable", true).contains("Tailscale", ignoreCase = true))
        assertTrue(PcLinkManager.friendlyConnectionError("failed to connect to host", false).contains("RustyZip Desktop", ignoreCase = true))
        assertEquals("server_nonce", PcLinkManager.friendlyConnectionErrorKind("missing field server_nonce"))
        assertEquals("refused", PcLinkManager.friendlyConnectionErrorKind("Connection refused (10061)"))
        assertEquals("timeout", PcLinkManager.friendlyConnectionErrorKind("Socket timeout"))
        assertEquals("unreachable", PcLinkManager.friendlyConnectionErrorKind("Host unreachable"))
        assertEquals("connect_failed", PcLinkManager.friendlyConnectionErrorKind("failed to connect"))
    }

    @Test
    fun themeAndSurfaceMode_backwardsCompatibleParsingAndAllPalettes() {
        // 4 SurfaceModes
        assertEquals(4, SurfaceMode.entries.size)
        assertEquals(SurfaceMode.SYSTEM, SurfaceMode.fromId(null))
        assertEquals(SurfaceMode.SYSTEM, SurfaceMode.fromId("unknown"))
        assertEquals(SurfaceMode.LIGHT, SurfaceMode.fromId("light"))
        assertEquals(SurfaceMode.DARK, SurfaceMode.fromId("DARK"))
        assertEquals(SurfaceMode.AMOLED, SurfaceMode.fromId("amoled"))
        assertEquals(SurfaceMode.AMOLED, SurfaceMode.fromId("AMOLED_BLACK"))

        // 8 curated AppThemeOptions
        assertEquals(8, AppThemeOption.entries.size)
        assertEquals(AppThemeOption.RUSTY_COPPER, AppThemeOption.fromId(null))
        assertEquals(AppThemeOption.RUSTY_COPPER, AppThemeOption.fromId("nonexistent"))
        assertEquals(AppThemeOption.WARM_AMBER, AppThemeOption.fromId("warm_amber"))
        assertEquals(AppThemeOption.STEEL_CYAN, AppThemeOption.fromId("steel_cyan"))
        assertEquals(AppThemeOption.ROSE_QUARTZ, AppThemeOption.fromId("ROSE_QUARTZ"))
        assertEquals(AppThemeOption.SLATE_MONO, AppThemeOption.fromId("slate_mono"))
        assertEquals(AppThemeOption.MATERIAL_YOU, AppThemeOption.fromId("material_you"))

        // Legacy saved enum IDs remain backwards compatible
        assertEquals(AppThemeOption.STEEL_CYAN, AppThemeOption.fromId("midnight_ocean"))
        assertEquals(AppThemeOption.STEEL_CYAN, AppThemeOption.fromId("MIDNIGHT_OCEAN"))
        assertEquals(AppThemeOption.MATERIAL_YOU, AppThemeOption.fromId("dynamic"))
        assertEquals(AppThemeOption.MATERIAL_YOU, AppThemeOption.fromId("DYNAMIC"))
    }

    @Test
    fun remotePcPathHelper_breadcrumbsParentPathAndJoin() {
        // Windows nested path breadcrumbs
        val winCrumbs = RemotePcPathHelper.parseBreadcrumbs("C:\\Users\\Putra\\Downloads")
        assertEquals(listOf("C:", "Users", "Putra", "Downloads"), winCrumbs.map { it.label })
        assertEquals(
            listOf("C:\\", "C:\\Users", "C:\\Users\\Putra", "C:\\Users\\Putra\\Downloads"),
            winCrumbs.map { it.path }
        )

        // Stepping up parent path -> drive root -> null (back to PC drives root)
        assertEquals("C:\\Users\\Putra", RemotePcPathHelper.parentPath("C:\\Users\\Putra\\Downloads"))
        assertEquals("C:\\Users", RemotePcPathHelper.parentPath("C:\\Users\\Putra"))
        assertEquals("C:\\", RemotePcPathHelper.parentPath("C:\\Users"))
        assertNull(RemotePcPathHelper.parentPath("C:\\"))
        assertNull(RemotePcPathHelper.parentPath("D:"))

        // Join child path respects Windows vs Unix separators
        assertEquals("C:\\archive.rzx", RemotePcPathHelper.joinChildPath("C:\\", "archive.rzx"))
        assertEquals("C:\\Users\\Putra\\notes.zip", RemotePcPathHelper.joinChildPath("C:\\Users\\Putra", "notes.zip"))
        assertEquals("/home/user/data.rzx", RemotePcPathHelper.joinChildPath("/home/user", "data.rzx"))

        // Unix breadcrumbs & parent
        val unixCrumbs = RemotePcPathHelper.parseBreadcrumbs("/home/putra/docs")
        assertEquals(listOf("/", "home", "putra", "docs"), unixCrumbs.map { it.label })
        assertEquals("/home/putra", RemotePcPathHelper.parentPath("/home/putra/docs"))
        assertNull(RemotePcPathHelper.parentPath("/"))
    }

    @Test
    fun documentReader_detectsSupportedDocumentsAndPdfNames() {
        val supported = listOf(
            "manual.pdf", "REPORT.PDF", "docs/contract.docx", "C:\\Work\\budget.xlsx",
            "legacy.xls", "macros.xlsm", "binary.xlsb", "calc.ods", "export.csv",
            "data.tsv", "slides.pptx", "README.md", "notes.markdown"
        )
        supported.forEach { name ->
            assertTrue("Expected supported: $name", NativeEngine.isSupportedDocumentName(name))
        }

        val unsupported = listOf(
            "archive.zip", "vault.rzx", "photo.jpg", "video.mp4", "app.apk",
            "no_extension", ".hidden", "trailing."
        )
        unsupported.forEach { name ->
            assertFalse("Expected unsupported: $name", NativeEngine.isSupportedDocumentName(name))
        }

        assertTrue(NativeEngine.isPdfName("book.pdf"))
        assertTrue(NativeEngine.isPdfName("folder/SCAN_2026.PDF"))
        assertFalse(NativeEngine.isPdfName("book.docx"))
        assertFalse(NativeEngine.isPdfName("pdf"))
    }

    @Test
    fun documentReader_parseDocumentJson_handlesDocxSpreadsheetPptxMarkdownAndErrors() {
        // 1. DOCX with headings, paragraph, bullet, and table
        val docxJson = """
            {
              "ok": true,
              "kind": "docx",
              "title": "Q4 Proposal",
              "blocks": [
                {"kind": "h1", "text": "Executive Summary"},
                {"kind": "p", "text": "Revenue grew 42% year over year."},
                {"kind": "bullet", "text": "Zero-OOM PDF engine"},
                {"kind": "table", "rows": [["Metric", "Value"], ["Users", "120K"]]}
              ]
            }
        """.trimIndent()
        val docx = NativeEngine.parseDocumentJson(docxJson)
        assertTrue(docx.ok)
        assertEquals("docx", docx.kind)
        assertEquals("Q4 Proposal", docx.title)
        assertEquals(4, docx.blocks.size)
        assertEquals("h1", docx.blocks[0].kind)
        assertEquals("Executive Summary", docx.blocks[0].text)
        assertEquals("table", docx.blocks[3].kind)
        assertEquals(listOf(listOf("Metric", "Value"), listOf("Users", "120K")), docx.blocks[3].rows)

        // 2. Spreadsheet with multiple sheets & truncation flag
        val sheetJson = """
            {
              "ok": true,
              "kind": "spreadsheet",
              "title": "Finance.xlsx",
              "sheets": [
                {"name": "Summary", "rows": [["Item", "Cost"], ["Cloud", "150"]], "totalRows": 2, "truncated": false},
                {"name": "RawLog", "rows": [["ID"], ["1"]], "totalRows": 50000, "truncated": true}
              ]
            }
        """.trimIndent()
        val sheet = NativeEngine.parseDocumentJson(sheetJson)
        assertTrue(sheet.ok)
        assertEquals("spreadsheet", sheet.kind)
        assertEquals(2, sheet.sheets.size)
        assertEquals("Summary", sheet.sheets[0].name)
        assertFalse(sheet.sheets[0].truncated)
        assertEquals("RawLog", sheet.sheets[1].name)
        assertEquals(50000, sheet.sheets[1].totalRows)
        assertTrue(sheet.sheets[1].truncated)

        // 3. PPTX slides
        val pptxJson = """
            {
              "ok": true,
              "kind": "pptx",
              "title": "Deck.pptx",
              "slides": [
                {"number": 1, "title": "Welcome", "lines": ["RustyZip v2.7.0", "Universal Reader"]},
                {"number": 2, "title": "Roadmap", "lines": ["Fast", "Offline"]}
              ]
            }
        """.trimIndent()
        val pptx = NativeEngine.parseDocumentJson(pptxJson)
        assertTrue(pptx.ok)
        assertEquals("pptx", pptx.kind)
        assertEquals(2, pptx.slides.size)
        assertEquals(1, pptx.slides[0].number)
        assertEquals("Welcome", pptx.slides[0].title)
        assertEquals(listOf("RustyZip v2.7.0", "Universal Reader"), pptx.slides[0].lines)

        // 4. Markdown
        val mdJson = """
            {
              "ok": true,
              "kind": "markdown",
              "title": "README.md",
              "text": "# Hello\n\n- Item 1\n- Item 2"
            }
        """.trimIndent()
        val md = NativeEngine.parseDocumentJson(mdJson)
        assertTrue(md.ok)
        assertEquals("markdown", md.kind)
        assertEquals("README.md", md.title)
        assertEquals("# Hello\n\n- Item 1\n- Item 2", md.text)

        // 5. Error & malformed JSON
        val errDoc = NativeEngine.parseDocumentJson("""{"ok": false, "error": "Encrypted workbook"}""")
        assertFalse(errDoc.ok)
        assertEquals("Encrypted workbook", errDoc.error)

        val badJson = NativeEngine.parseDocumentJson("not-valid-json")
        assertFalse(badJson.ok)
        assertTrue(!badJson.error.isNullOrBlank())
    }

    @Test
    fun pdfViewportHelper_zoomClampingPanBoundsAndTileMatrixMath() {
        // Zoom clamping & double-tap toggle
        assertEquals(1.0f, PdfViewportHelper.clampZoom(0.2f), 0.001f)
        assertEquals(8.0f, PdfViewportHelper.clampZoom(15.0f), 0.001f)
        assertEquals(1.0f, PdfViewportHelper.clampZoom(Float.NaN), 0.001f)
        assertEquals(2.5f, PdfViewportHelper.toggleDoubleTapZoom(1.0f), 0.001f)
        assertEquals(1.0f, PdfViewportHelper.toggleDoubleTapZoom(2.5f), 0.001f)

        // Pan clamping: zero overflow at 1x, exact half-overflow at 3x
        assertEquals(0f, PdfViewportHelper.maxPanOffset(1080f, 1080f, 1.0f), 0.001f)
        assertEquals(0f, PdfViewportHelper.clampPanOffset(250f, 1080f, 1080f, 1.0f), 0.001f)
        assertEquals(1080f, PdfViewportHelper.maxPanOffset(1080f, 1080f, 3.0f), 0.001f)
        assertEquals(1080f, PdfViewportHelper.clampPanOffset(2000f, 1080f, 1080f, 3.0f), 0.001f)
        assertEquals(-1080f, PdfViewportHelper.clampPanOffset(-2000f, 1080f, 1080f, 3.0f), 0.001f)

        // Tile Matrix math: 600x800pt PDF zoomed to 3600x4800px inside 1080x1920px viewport
        // Centered page starts at (-1260, -1440)
        val spec = PdfViewportHelper.computeTileSpec(
            pageWidthPts = 600,
            pageHeightPts = 800,
            pageDisplayLeftPx = -1260f,
            pageDisplayTopPx = -1440f,
            pageDisplayWidthPx = 3600f,
            pageDisplayHeightPx = 4800f,
            viewportWidthPx = 1080f,
            viewportHeightPx = 1920f,
            maxTileWidth = 1440,
            maxTileHeight = 2160
        )!!
        assertEquals(1080, spec.tileWidth)
        assertEquals(1920, spec.tileHeight)
        assertEquals(6.0f, spec.scaleX, 0.001f)
        assertEquals(6.0f, spec.scaleY, 0.001f)
        assertEquals(-1260f, spec.translateX, 0.01f)
        assertEquals(-1440f, spec.translateY, 0.01f)
        assertEquals(1260f / 3600f, spec.normLeft, 0.001f)
        assertEquals(1440f / 4800f, spec.normTop, 0.001f)
        assertEquals(2340f / 3600f, spec.normRight, 0.001f)
        assertEquals(3360f / 4800f, spec.normBottom, 0.001f)

        // Huge zoomed visible region is downscaled cleanly to stay within maxTile bounds
        val capped = PdfViewportHelper.computeTileSpec(
            pageWidthPts = 600,
            pageHeightPts = 800,
            pageDisplayLeftPx = 0f,
            pageDisplayTopPx = 0f,
            pageDisplayWidthPx = 4000f,
            pageDisplayHeightPx = 6000f,
            viewportWidthPx = 2880f,
            viewportHeightPx = 4320f,
            maxTileWidth = 1440,
            maxTileHeight = 2160
        )!!
        assertTrue(capped.tileWidth <= 1440)
        assertTrue(capped.tileHeight <= 2160)

        // Off-screen page returns null
        assertNull(
            PdfViewportHelper.computeTileSpec(
                pageWidthPts = 600,
                pageHeightPts = 800,
                pageDisplayLeftPx = 2000f,
                pageDisplayTopPx = 0f,
                pageDisplayWidthPx = 1000f,
                pageDisplayHeightPx = 1400f,
                viewportWidthPx = 1080f,
                viewportHeightPx = 1920f
            )
        )

        // Export page selection: <=25 exports all, >25 exports annotated pages only
        assertEquals(listOf(0, 1, 2, 3, 4), PdfViewportHelper.selectPagesForExport(5, listOf(2)))
        assertEquals(listOf(3, 19, 412), PdfViewportHelper.selectPagesForExport(500, listOf(412, 3, 19, 3, 999)))
        assertTrue(PdfViewportHelper.selectPagesForExport(500, emptyList()).isEmpty())
    }

    @Test
    fun pdfMarkupHelper_strokeHitTestingEraserPressureAndLaserFade() {
        // Pressure clamping
        assertEquals(1.0f, PdfMarkupHelper.clampPressure(0f), 0.001f)
        assertEquals(1.0f, PdfMarkupHelper.clampPressure(Float.NaN), 0.001f)
        assertEquals(0.3f, PdfMarkupHelper.clampPressure(0.05f), 0.001f)
        assertEquals(1.5f, PdfMarkupHelper.clampPressure(2.4f), 0.001f)
        assertEquals(0.85f, PdfMarkupHelper.clampPressure(0.85f), 0.001f)

        // Point-to-segment distance
        assertEquals(0.0f, PdfMarkupHelper.pointToSegmentDistance(0.5f, 0.5f, 0.0f, 0.5f, 1.0f, 0.5f), 0.0001f)
        assertEquals(0.1f, PdfMarkupHelper.pointToSegmentDistance(0.5f, 0.6f, 0.0f, 0.5f, 1.0f, 0.5f), 0.0001f)
        assertEquals(0.5f, PdfMarkupHelper.pointToSegmentDistance(0.0f, 0.0f, 0.5f, 0.0f, 1.0f, 0.0f), 0.0001f)

        val horizontalPen = PdfStroke(
            id = 1L,
            tool = PdfMarkupTool.PEN,
            colorArgb = PdfMarkupHelper.PALETTE_ARGB[0],
            thickness = PdfStrokeThickness.MEDIUM,
            points = listOf(PdfStrokePoint(0.2f, 0.3f, 1.0f), PdfStrokePoint(0.8f, 0.3f, 1.0f))
        )
        val singleDot = PdfStroke(
            id = 2L,
            tool = PdfMarkupTool.PEN,
            colorArgb = PdfMarkupHelper.PALETTE_ARGB[2],
            thickness = PdfStrokeThickness.THICK,
            points = listOf(PdfStrokePoint(0.5f, 0.8f, 1.0f))
        )
        val highlighter = PdfStroke(
            id = 3L,
            tool = PdfMarkupTool.HIGHLIGHTER,
            colorArgb = PdfMarkupHelper.PALETTE_ARGB[1],
            thickness = PdfStrokeThickness.MEDIUM,
            points = listOf(PdfStrokePoint(0.1f, 0.1f), PdfStrokePoint(0.4f, 0.1f))
        )

        // Hit-testing accurately hits near stroke & misses far points
        assertTrue(PdfMarkupHelper.hitTestStroke(horizontalPen, 0.5f, 0.305f))
        assertFalse(PdfMarkupHelper.hitTestStroke(horizontalPen, 0.5f, 0.45f))
        assertTrue(PdfMarkupHelper.hitTestStroke(singleDot, 0.505f, 0.805f))
        assertFalse(PdfMarkupHelper.hitTestStroke(singleDot, 0.2f, 0.8f))

        // Eraser removes only hit strokes
        val all = listOf(horizontalPen, singleDot, highlighter)
        val afterErasePen = PdfMarkupHelper.eraseAt(all, 0.5f, 0.302f)
        assertEquals(listOf(2L, 3L), afterErasePen.map { it.id })

        val afterEraseHighlight = PdfMarkupHelper.eraseAt(afterErasePen, 0.25f, 0.11f)
        assertEquals(listOf(2L), afterEraseHighlight.map { it.id })

        val afterMiss = PdfMarkupHelper.eraseAt(afterEraseHighlight, 0.9f, 0.1f)
        assertEquals(listOf(2L), afterMiss.map { it.id })

        // Laser fade curve over 2 seconds
        assertEquals(1.0f, PdfMarkupHelper.laserFadeAlpha(1000L, 1000L), 0.001f)
        assertEquals(0.5f, PdfMarkupHelper.laserFadeAlpha(1000L, 2000L), 0.001f)
        assertEquals(0.0f, PdfMarkupHelper.laserFadeAlpha(1000L, 3000L), 0.001f)
        assertEquals(0.0f, PdfMarkupHelper.laserFadeAlpha(1000L, 4500L), 0.001f)
    }

    @Test
    fun pcLinkManager_v3P2pFormatting_qrAndPairedPcBackwardsCompat() {
        val nodeId = "a1b2c3d4e5f60718293a4b5c6d7e8f90a1b2c3d4e5f60718293a4b5c6d7e8f90"
        val relay = "https://usw1-1.relay.n0.iroh.link./"

        // formatP2pAddr / isP2pAddr
        assertEquals("", PcLinkManager.formatP2pAddr(""))
        assertEquals("", PcLinkManager.formatP2pAddr("   ", relay))
        assertEquals("p2p://$nodeId", PcLinkManager.formatP2pAddr(" $nodeId ", "  "))
        val encoded = PcLinkManager.formatP2pAddr(nodeId, relay)
        assertEquals(
            "p2p://$nodeId?relay=https%3A%2F%2Fusw1-1.relay.n0.iroh.link.%2F",
            encoded
        )
        assertTrue(PcLinkManager.isP2pAddr(encoded))
        assertTrue(PcLinkManager.isP2pAddr("P2P://$nodeId"))
        assertFalse(PcLinkManager.isP2pAddr("192.168.1.10:47821"))
        assertFalse(PcLinkManager.isLoopbackAddr(encoded))
        assertEquals(encoded, PcLinkManager.normalizeHostPort(encoded))

        // QR parsing with p2pNodeId + p2pRelayUrl
        val qrV3 = PcLinkManager.parsePairingQrJson(
            """
            {
              "version": 3,
              "deviceId": "win-p2p-01",
              "deviceName": "Home Workstation",
              "lanAddrs": ["192.168.1.50:47821"],
              "usbAddr": "127.0.0.1:47823",
              "tailscaleIp": "100.88.12.34",
              "port": 47821,
              "pin": "123456",
              "secretHex": "0011223344556677",
              "p2pEnabled": true,
              "p2pNodeId": "$nodeId",
              "p2pRelayUrl": "$relay"
            }
            """.trimIndent()
        )!!
        assertEquals(nodeId, qrV3.p2pNodeId)
        assertEquals(relay, qrV3.p2pRelayUrl)
        assertTrue(qrV3.p2pEnabled)

        // Pre-v3.0 QR without p2pNodeId / p2pRelayUrl defaults to ""
        val qrLegacy = PcLinkManager.parsePairingQrJson(
            """{"deviceId":"win-old","deviceName":"Old PC","lanAddrs":["192.168.1.9"],"port":47821,"pin":"111222","secretHex":"aa"}"""
        )!!
        assertEquals("", qrLegacy.p2pNodeId)
        assertEquals("", qrLegacy.p2pRelayUrl)

        // PairedPc JSON: v3.0 preserves P2P fields, excludes p2p:// from lanAddrs, pre-v3.0 defaults to ""
        val parsed = PcLinkManager.parsePairedPcsJson(
            """
            [
              {
                "deviceId": "pc-legacy",
                "deviceName": "Legacy PC",
                "lastAddr": "192.168.1.20:47821",
                "secretHex": "deadbeef"
              },
              {
                "deviceId": "pc-v3",
                "deviceName": "P2P PC",
                "lastAddr": "192.168.1.50:47821",
                "secretHex": "cafebabe",
                "lanAddrs": ["192.168.1.50:47821", "$encoded"],
                "p2pNodeId": "$nodeId",
                "p2pRelayUrl": "$relay"
              }
            ]
            """.trimIndent()
        )
        assertEquals(2, parsed.size)
        assertEquals("", parsed[0].p2pNodeId)
        assertEquals("", parsed[0].p2pRelayUrl)
        assertEquals(nodeId, parsed[1].p2pNodeId)
        assertEquals(relay, parsed[1].p2pRelayUrl)
        assertEquals(listOf("192.168.1.50:47821"), parsed[1].lanAddrs)

        // Pairing attempts on Cellular skip stale LAN & skip Tailscale when VPN is OFF
        val cellularState = NetworkState(hasInternet = true, onWifi = false, onCellular = true, hasVpn = false)
        assertEquals(
            listOf(encoded to "p2p"),
            PcLinkManager.buildPairingAttempts(qrV3, cellularState, usbSafeForProbe = "127.0.0.1:47823", usbReachable = false)
        )
        // Legacy QR on Cellular with no VPN & no USB has empty attempts (so pairFromQr emits p2p_needs_rescan)
        assertTrue(
            PcLinkManager.buildPairingAttempts(qrLegacy, cellularState, usbSafeForProbe = "127.0.0.1:47823", usbReachable = false).isEmpty()
        )
        // Airplane mode with USB cable plugged in still pairs via USB
        val airplaneState = NetworkState(hasInternet = false, onWifi = false, onCellular = false, hasVpn = false)
        assertEquals(
            listOf("127.0.0.1:47823" to "usb"),
            PcLinkManager.buildPairingAttempts(qrV3, airplaneState, usbSafeForProbe = "127.0.0.1:47823", usbReachable = true)
        )
        assertTrue(
            PcLinkManager.buildPairingAttempts(qrV3, airplaneState, usbSafeForProbe = "127.0.0.1:47823", usbReachable = false).isEmpty()
        )
    }

    @Test
    fun pcLinkManager_v3SmartAutoSwitchAndPrecisionOfflineDiagnostics() = runTest {
        val nodeId = "f0e1d2c3b4a5968778695a4b3c2d1e0ff0e1d2c3b4a5968778695a4b3c2d1e0f"
        val relay = "https://usw1-1.relay.n0.iroh.link./"
        val p2pAddr = PcLinkManager.formatP2pAddr(nodeId, relay)
        val pc = PairedPc(
            deviceId = "win-smart-01",
            deviceName = "Studio PC",
            lastAddr = "192.168.1.50:47821",
            usbAddr = PcLinkManager.DEFAULT_USB_ADDR,
            lastRoute = "p2p", // Simulate returning home after using P2P on cellular!
            secretHex = "abcdef01",
            tailscaleAddr = "100.88.12.34:47821",
            lanAddrs = listOf("192.168.1.50:47821"),
            p2pNodeId = nodeId,
            p2pRelayUrl = relay
        )
        val legacyPc = pc.copy(p2pNodeId = "", p2pRelayUrl = "", lastRoute = "lan")

        // 1. At home on Wi-Fi (VPN OFF): Wi-Fi LAN wins over P2P even when lastRoute == "p2p" (anti-stick!)
        val homeWifi = NetworkState(hasInternet = true, onWifi = true, onCellular = false, hasVpn = false)
        val homeTcpProbed = mutableListOf<String>()
        val homePinged = mutableListOf<String>()
        val homeRes = PcLinkManager.probeAndVerifyRoutes(
            pc = pc,
            networkState = homeWifi,
            tcpProbe = { addr, _ ->
                homeTcpProbed.add(addr)
                addr == "192.168.1.50:47821"
            },
            verifyPing = { addr ->
                homePinged.add(addr)
                LinkPingResult(ok = true, deviceId = "win-smart-01", deviceName = "Studio PC")
            },
            elapsedMsSince = { 3L }
        )
        assertTrue(homeRes.ping.ok)
        assertEquals("lan", homeRes.route)
        assertEquals("192.168.1.50:47821", homeRes.addr)
        assertEquals(3L, homeRes.ping.latencyMs)
        assertFalse(homeTcpProbed.contains("100.88.12.34:47821")) // Tailscale skipped (VPN off)
        assertFalse(homeTcpProbed.any { PcLinkManager.isP2pAddr(it) }) // Never TCP-probe P2P
        assertEquals(listOf("192.168.1.50:47821"), homePinged) // P2P never touched!

        // 2. Outside on pure Cellular (VPN OFF): skips LAN, UDP rediscovery, and Tailscale; connects directly to P2P
        val cellularNoVpn = NetworkState(hasInternet = true, onWifi = false, onCellular = true, hasVpn = false)
        val cellTcpProbed = mutableListOf<String>()
        val cellPinged = mutableListOf<String>()
        var cellUdpCalled = false
        val cellRes = PcLinkManager.probeAndVerifyRoutes(
            pc = pc,
            networkState = cellularNoVpn,
            tcpProbe = { addr, _ ->
                cellTcpProbed.add(addr)
                false
            },
            verifyPing = { addr ->
                cellPinged.add(addr)
                LinkPingResult(ok = addr == p2pAddr, deviceId = "win-smart-01", deviceName = "Studio PC")
            },
            lanRediscover = {
                cellUdpCalled = true
                emptyList()
            },
            elapsedMsSince = { 42L }
        )
        assertTrue(cellRes.ping.ok)
        assertEquals("p2p", cellRes.route)
        assertEquals(p2pAddr, cellRes.addr)
        assertEquals(42L, cellRes.ping.latencyMs)
        assertEquals(listOf("127.0.0.1:47823"), cellTcpProbed) // Only USB TCP-probed; LAN, Tailscale, P2P skipped!
        assertFalse(cellUdpCalled) // UDP rediscovery skipped on cellular!
        assertEquals(listOf(p2pAddr), cellPinged)

        // 3. Airplane mode / no internet: returns "no_internet" immediately when USB misses
        val noInternet = NetworkState(hasInternet = false, onWifi = false, onCellular = false, hasVpn = false)
        val offlineTcpProbed = mutableListOf<String>()
        val offlinePinged = mutableListOf<String>()
        var offlineUdpCalled = false
        val noNetRes = PcLinkManager.probeAndVerifyRoutes(
            pc = pc,
            networkState = noInternet,
            tcpProbe = { addr, _ ->
                offlineTcpProbed.add(addr)
                false
            },
            verifyPing = { addr ->
                offlinePinged.add(addr)
                LinkPingResult(ok = false)
            },
            lanRediscover = {
                offlineUdpCalled = true
                emptyList()
            }
        )
        assertFalse(noNetRes.ping.ok)
        assertEquals("no_internet", noNetRes.ping.error)
        assertEquals("no_internet", PcLinkManager.friendlyConnectionErrorKind(noNetRes.ping.error))
        assertTrue(noNetRes.ping.friendlyReason!!.contains("No internet", ignoreCase = true))
        assertEquals(listOf("127.0.0.1:47823"), offlineTcpProbed)
        assertTrue(offlinePinged.isEmpty())
        assertFalse(offlineUdpCalled)

        // 3b. Airplane mode WITH USB cable plugged in still connects via USB Direct
        val usbInAirplane = PcLinkManager.probeAndVerifyRoutes(
            pc = pc,
            networkState = noInternet,
            tcpProbe = { addr, _ -> addr == "127.0.0.1:47823" },
            verifyPing = { LinkPingResult(ok = true, deviceId = "win-smart-01", deviceName = "Studio PC") },
            elapsedMsSince = { 1L }
        )
        assertTrue(usbInAirplane.ping.ok)
        assertEquals("usb", usbInAirplane.route)

        // 4. Legacy PC without p2pNodeId on Cellular (VPN OFF) -> "p2p_needs_rescan"
        val rescanRes = PcLinkManager.probeAndVerifyRoutes(
            pc = legacyPc,
            networkState = cellularNoVpn,
            tcpProbe = { _, _ -> false },
            verifyPing = { LinkPingResult(ok = false) }
        )
        assertFalse(rescanRes.ping.ok)
        assertEquals("p2p_needs_rescan", rescanRes.ping.error)
        assertEquals("p2p_needs_rescan", PcLinkManager.friendlyConnectionErrorKind(rescanRes.ping.error))
        assertTrue(rescanRes.ping.friendlyReason!!.contains("Re-scan QR", ignoreCase = true))

        // 5. PC with p2pNodeId on Cellular where P2P fails -> "p2p_pc_offline"
        val p2pOfflineRes = PcLinkManager.probeAndVerifyRoutes(
            pc = pc,
            networkState = cellularNoVpn,
            tcpProbe = { _, _ -> false },
            verifyPing = { LinkPingResult(ok = false, error = "relay unreachable") }
        )
        assertFalse(p2pOfflineRes.ping.ok)
        assertEquals("p2p_pc_offline", p2pOfflineRes.ping.error)
        assertEquals("p2p_pc_offline", PcLinkManager.friendlyConnectionErrorKind(p2pOfflineRes.ping.error))
        assertTrue(p2pOfflineRes.ping.friendlyReason!!.contains("Remote Hub / P2P", ignoreCase = true))

        // 6. Wi-Fi LAN unreachable without explicit refusal -> "lan_pc_offline"
        val lanOfflineRes = PcLinkManager.probeAndVerifyRoutes(
            pc = legacyPc,
            networkState = homeWifi,
            tcpProbe = { _, _ -> false },
            verifyPing = { LinkPingResult(ok = false) },
            lastProbeError = { "failed to connect to /192.168.1.50:47821" }
        )
        assertFalse(lanOfflineRes.ping.ok)
        assertEquals("lan_pc_offline", lanOfflineRes.ping.error)
        assertEquals("lan_pc_offline", PcLinkManager.friendlyConnectionErrorKind(lanOfflineRes.ping.error))
        assertTrue(lanOfflineRes.ping.friendlyReason!!.contains("RustyZip Desktop on PC is off", ignoreCase = true))
    }

    @Test
    fun pcLinkManager_v31IsExecutableOrScriptPath_classifiesCorrectly() {
        // Executables & scripts (case-insensitive, Windows & Unix paths, spaces & special chars)
        assertTrue(PcLinkManager.isExecutableOrScriptPath("C:\\Downloads\\installer.exe"))
        assertTrue(PcLinkManager.isExecutableOrScriptPath("C:\\Tools\\My Scripts\\build script.BAT"))
        assertTrue(PcLinkManager.isExecutableOrScriptPath("C:\\temp\\fix_it.cmd"))
        assertTrue(PcLinkManager.isExecutableOrScriptPath("/home/user/setup (1).ps1"))
        assertTrue(PcLinkManager.isExecutableOrScriptPath("D:\\Apps\\Setup v2.1.MSI"))
        assertTrue(PcLinkManager.isExecutableOrScriptPath("helper.vbs"))
        assertTrue(PcLinkManager.isExecutableOrScriptPath("screensaver.scr"))
        assertTrue(PcLinkManager.isExecutableOrScriptPath("legacy_tool.COM"))

        // Normal documents, CAD, 3D, media & archives
        assertFalse(PcLinkManager.isExecutableOrScriptPath("D:\\CAD\\House Plan [Rev 2].dwg"))
        assertFalse(PcLinkManager.isExecutableOrScriptPath("C:\\Docs\\Report 2026.pdf"))
        assertFalse(PcLinkManager.isExecutableOrScriptPath("C:\\Docs\\Contract Draft.docx"))
        assertFalse(PcLinkManager.isExecutableOrScriptPath("C:\\Sheets\\Budget.xlsx"))
        assertFalse(PcLinkManager.isExecutableOrScriptPath("photo final.jpg"))
        assertFalse(PcLinkManager.isExecutableOrScriptPath("C:\\Blender\\Scene v3.blend"))
        assertFalse(PcLinkManager.isExecutableOrScriptPath("archive.rzx"))
        assertFalse(PcLinkManager.isExecutableOrScriptPath("backup.exe.zip"))

        // Edge cases
        assertFalse(PcLinkManager.isExecutableOrScriptPath(""))
        assertFalse(PcLinkManager.isExecutableOrScriptPath("README"))
        assertFalse(PcLinkManager.isExecutableOrScriptPath("C:\\folder\\file."))
        assertFalse(PcLinkManager.isExecutableOrScriptPath(".exe"))
    }

    @Test
    fun nativeEngine_v31DisplayModeAndOpenFileJsonParsing() {
        val desktopJson = """
            {
              "ok": true,
              "status": {
                "supported": true,
                "phoneMode": false,
                "current": { "width": 1920, "height": 1080, "refreshHz": 100, "bitsPerPel": 32 },
                "original": null,
                "presetWidth": 1280,
                "presetHeight": 720,
                "message": "Desktop mode active"
              }
            }
        """.trimIndent()
        val desktopRes = NativeEngine.parseDisplayModeResultJson(desktopJson)
        assertTrue(desktopRes.ok)
        assertNull(desktopRes.error)
        val ds = desktopRes.status!!
        assertTrue(ds.supported)
        assertFalse(ds.phoneMode)
        assertEquals(1920, ds.current!!.width)
        assertEquals(1080, ds.current!!.height)
        assertEquals(100, ds.current!!.refreshHz)
        assertEquals(32, ds.current!!.bitsPerPel)
        assertNull(ds.original)
        assertEquals(1280, ds.presetWidth)
        assertEquals(720, ds.presetHeight)
        assertEquals("Desktop mode active", ds.message)

        val phoneJson = """
            {
              "ok": true,
              "status": {
                "supported": true,
                "phoneMode": true,
                "current": { "width": 1280, "height": 720, "refreshHz": 60, "bitsPerPel": 32 },
                "original": { "width": 2560, "height": 1440, "refreshHz": 144, "bitsPerPel": 32 },
                "presetWidth": 1280,
                "presetHeight": 720,
                "message": "Phone mode enabled"
              }
            }
        """.trimIndent()
        val phoneRes = NativeEngine.parseDisplayModeResultJson(phoneJson)
        assertTrue(phoneRes.ok)
        assertTrue(phoneRes.status!!.phoneMode)
        assertEquals(2560, phoneRes.status!!.original!!.width)
        assertEquals(1440, phoneRes.status!!.original!!.height)
        assertEquals(144, phoneRes.status!!.original!!.refreshHz)

        val errJson = """{"ok":false,"error":"Display switching unsupported"}"""
        val errRes = NativeEngine.parseDisplayModeResultJson(errJson)
        assertFalse(errRes.ok)
        assertNull(errRes.status)
        assertEquals("Display switching unsupported", errRes.error)

        val badJson = NativeEngine.parseDisplayModeResultJson("{not-json")
        assertFalse(badJson.ok)
        assertTrue(badJson.error!!.isNotBlank())

        val openOk = NativeEngine.parseOpenFileResultJson(
            """{"ok":true,"path":"D:\\CAD\\plan.dwg","message":"Opened on Windows"}"""
        )
        assertTrue(openOk.ok)
        assertEquals("D:\\CAD\\plan.dwg", openOk.path)
        assertEquals("Opened on Windows", openOk.message)

        val openErr = NativeEngine.parseOpenFileResultJson("""{"ok":false,"error":"File not found"}""")
        assertFalse(openErr.ok)
        assertEquals("File not found", openErr.error)
    }

    @Test
    fun nativeEngine_v32PowerActionJsonParsing() {
        val shutdownOk = NativeEngine.parsePowerActionResultJson(
            """{"ok":true,"action":"shutdown","message":"Shutdown PC dijadwalkan dalam 5 detik"}"""
        )
        assertTrue(shutdownOk.ok)
        assertEquals("shutdown", shutdownOk.action)
        assertEquals("Shutdown PC dijadwalkan dalam 5 detik", shutdownOk.message)
        assertNull(shutdownOk.error)

        val restartOk = NativeEngine.parsePowerActionResultJson(
            """{"ok":true,"action":"restart","message":"Restart PC dijadwalkan dalam 5 detik"}"""
        )
        assertTrue(restartOk.ok)
        assertEquals("restart", restartOk.action)
        assertEquals("Restart PC dijadwalkan dalam 5 detik", restartOk.message)
        assertNull(restartOk.error)

        val errRes = NativeEngine.parsePowerActionResultJson(
            """{"ok":false,"error":"Unsupported power action"}"""
        )
        assertFalse(errRes.ok)
        assertEquals("Unsupported power action", errRes.error)

        val badJson = NativeEngine.parsePowerActionResultJson("{invalid")
        assertFalse(badJson.ok)
        assertTrue(badJson.error!!.isNotBlank())
    }

    @Test
    fun appUpdater_isNewerAddonVersion_handlesPrefixesAndArtemisTags() {
        assertTrue(AppUpdater.isNewerAddonVersion("1.3.9", "1.3.10"))
        assertTrue(AppUpdater.isNewerAddonVersion("1.2.3", "v1.2.4-artemis"))
        assertTrue(AppUpdater.isNewerAddonVersion("v1.2.3-artemis", "v1.3.0-artemis"))
        assertTrue(AppUpdater.isNewerAddonVersion("1.2.3-artemis", "V1.2.4"))
        assertTrue(AppUpdater.isNewerAddonVersion("1.3", "1.3.1"))
        assertTrue(AppUpdater.isNewerAddonVersion("12.0", "artemis-v12.1.0"))

        assertFalse(AppUpdater.isNewerAddonVersion("1.3.9", "1.3.9"))
        assertFalse(AppUpdater.isNewerAddonVersion("1.2.3", "v1.2.3-artemis"))
        assertFalse(AppUpdater.isNewerAddonVersion("v1.2.3-artemis", "1.2.3"))
        assertFalse(AppUpdater.isNewerAddonVersion("1.3.10", "1.3.9"))
        assertFalse(AppUpdater.isNewerAddonVersion("1.3.0", "1.3"))
        assertFalse(AppUpdater.isNewerAddonVersion("v2.0.0-artemis", "v1.9.9-artemis"))
        assertFalse(AppUpdater.isNewerAddonVersion("", "1.0.0"))
        assertFalse(AppUpdater.isNewerAddonVersion("1.0.0", ""))
        assertFalse(AppUpdater.isNewerAddonVersion("dev", "1.0.0"))
    }

    @Test
    fun appUpdater_selectArtemisApk_prefersNonRootReleaseUniversalOrArm64() {
        val base = "https://github.com/ClassicOldSong/moonlight-android/releases/download/v1.0"
        fun asset(name: String) = CompanionApkAsset(name, "$base/$name", 10_000_000L)

        // Excludes root-only and debug builds
        val mixed = listOf(
            asset("app-root-release.apk"),
            asset("artemis-nonRoot-debug.apk"),
            asset("artemis-nonRoot-release.apk")
        )
        assertEquals("artemis-nonRoot-release.apk", AppUpdater.selectArtemisApk(mixed)?.fileName)

        // Prefers matching device ABI (arm64-v8a) over wrong ABIs
        val perAbi = listOf(
            asset("app-root-release.apk"),
            asset("app-nonRoot-armeabi-v7a-release.apk"),
            asset("app-nonRoot-arm64-v8a-release.apk"),
            asset("app-nonRoot-x86_64-release.apk")
        )
        assertEquals(
            "app-nonRoot-arm64-v8a-release.apk",
            AppUpdater.selectArtemisApk(perAbi, listOf("arm64-v8a"))?.fileName
        )

        // Picks universal cleanly when device ABI doesn't have an exact match
        val universalVsWrongAbi = listOf(
            asset("app-nonRoot-x86_64-release.apk"),
            asset("artemis-nonRoot-universal-release.apk")
        )
        assertEquals(
            "artemis-nonRoot-universal-release.apk",
            AppUpdater.selectArtemisApk(universalVsWrongAbi, listOf("arm64-v8a"))?.fileName
        )

        // Falls back to arm64-v8a when supportedAbis is empty
        val arm64VsArmv7 = listOf(
            asset("artemis-armeabi-v7a-release.apk"),
            asset("artemis-arm64-v8a-release.apk")
        )
        assertEquals("artemis-arm64-v8a-release.apk", AppUpdater.selectArtemisApk(arm64VsArmv7)?.fileName)

        // Handles Artemis game flavor naming and ignores root_game
        val gameFlavor = listOf(
            asset("app-root_game-release.apk"),
            asset("app-nonRoot_game-release.apk")
        )
        assertEquals("app-nonRoot_game-release.apk", AppUpdater.selectArtemisApk(gameFlavor)?.fileName)

        // Ignores non-APK files and returns null when none exist
        assertNull(AppUpdater.selectArtemisApk(listOf(asset("checksums.txt"))))
        assertNull(AppUpdater.selectArtemisApk(emptyList()))
    }

    @Test
    fun appUpdater_isTrustedDownloadUrl_enforcesStrictAllowlist() {
        assertTrue(AppUpdater.isTrustedDownloadUrl("https://github.com/ClassicOldSong/moonlight-android/releases/download/v1/artemis.apk"))
        assertTrue(AppUpdater.isTrustedDownloadUrl("https://objects.githubusercontent.com/github-production-release-asset/123.apk"))
        assertTrue(AppUpdater.isTrustedDownloadUrl("https://release-assets.githubusercontent.com/asset.apk"))

        assertFalse(AppUpdater.isTrustedDownloadUrl("http://github.com/org/repo/releases/download/v1/app.apk"))
        assertFalse(AppUpdater.isTrustedDownloadUrl("https://github.com.evil.com/app.apk"))
        assertFalse(AppUpdater.isTrustedDownloadUrl("https://evil.example.com/app.apk"))
        assertFalse(AppUpdater.isTrustedDownloadUrl("https://github.com@evil.com/app.apk"))
        assertFalse(AppUpdater.isTrustedDownloadUrl(""))
    }
}
