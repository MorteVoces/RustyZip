package com.rustyzip.app.core

import java.io.File

/**
 * Seam interface for archive operations.
 * Production uses [JniArchiveEngine] backed by Rust `librpr_core.so`.
 * JVM unit tests and previews use [FakeArchiveEngine].
 */
interface ArchiveEngine {
    suspend fun listArchive(archivePath: String, password: String? = null): ListResult

    suspend fun extractAll(
        archivePath: String,
        destDir: String,
        password: String? = null,
        isCancelled: () -> Boolean = { false },
        onProgress: ((Long, Long, String) -> Unit)? = null
    ): ExtractResult

    suspend fun extractEntry(
        archivePath: String,
        entryPath: String,
        destDir: String,
        password: String? = null
    ): ExtractResult

    suspend fun compress(
        inputPaths: List<String>,
        outputPath: String,
        format: String,
        mode: CompressionMode,
        password: String? = null,
        isCancelled: () -> Boolean = { false },
        onProgress: ((Long, Long, String) -> Unit)? = null
    ): CompressResult

    suspend fun testArchive(archivePath: String, password: String? = null): TestResult

    suspend fun compressPro(
        inputPaths: List<String>,
        outputPath: String,
        format: String,
        mode: CompressionMode,
        password: String? = null,
        splitSizeBytes: Long = 0L,
        recoveryPercent: Int = 0,
        autoVerify: Boolean = true,
        isCancelled: () -> Boolean = { false },
        onProgress: ((Long, Long, String) -> Unit)? = null
    ): CompressResult

    suspend fun extractAllPro(
        archivePath: String,
        destDir: String,
        password: String? = null,
        autoHeal: Boolean = true,
        overwrite: Boolean = false,
        isCancelled: () -> Boolean = { false },
        onProgress: ((Long, Long, String) -> Unit)? = null
    ): ExtractResult

    suspend fun modifyZip(
        archivePath: String,
        addPaths: List<String>? = null,
        deleteEntries: List<String>? = null,
        renameMap: Map<String, String>? = null,
        password: String? = null
    ): ModifyZipResult

    suspend fun extractSelected(
        archivePath: String,
        entryPaths: List<String>,
        destDir: String,
        password: String? = null,
        overwrite: Boolean = true
    ): ExtractSelectedResult

    suspend fun convertArchive(
        srcPath: String,
        destPath: String,
        targetFormat: String,
        mode: CompressionMode = CompressionMode.FAST_SMART,
        srcPassword: String? = null,
        dstPassword: String? = null,
        recoveryPercent: Int = 0,
        deleteSourceAfterVerify: Boolean = false,
        isCancelled: () -> Boolean = { false },
        onProgress: ((Long, Long, String) -> Unit)? = null
    ): CompressResult

    suspend fun readEntryText(
        archivePath: String,
        entryPath: String,
        password: String? = null,
        maxBytes: Long = 256L * 1024L
    ): ReadTextResult

    suspend fun hashFile(filePath: String): HashFileResult

    suspend fun searchInArchives(
        archivePaths: List<String>,
        query: String,
        maxResults: Int = 200
    ): ArchiveSearchResult

    suspend fun shredFiles(paths: List<String>): ShredResult

    suspend fun optimizeAndStripMedia(
        inputPath: String,
        outputPath: String,
        stripExif: Boolean,
        optimizePng: Boolean
    ): MediaOptResult
}

/**
 * Production adapter delegating to Rust JNI [NativeEngine].
 */
object JniArchiveEngine : ArchiveEngine {
    override suspend fun listArchive(archivePath: String, password: String?): ListResult =
        NativeEngine.listArchive(archivePath, password)

    override suspend fun extractAll(
        archivePath: String,
        destDir: String,
        password: String?,
        isCancelled: () -> Boolean,
        onProgress: ((Long, Long, String) -> Unit)?
    ): ExtractResult = NativeEngine.extractAll(archivePath, destDir, password, isCancelled, onProgress)

    override suspend fun extractEntry(
        archivePath: String,
        entryPath: String,
        destDir: String,
        password: String?
    ): ExtractResult = NativeEngine.extractEntry(archivePath, entryPath, destDir, password)

    override suspend fun compress(
        inputPaths: List<String>,
        outputPath: String,
        format: String,
        mode: CompressionMode,
        password: String?,
        isCancelled: () -> Boolean,
        onProgress: ((Long, Long, String) -> Unit)?
    ): CompressResult = NativeEngine.compress(
        inputPaths,
        outputPath,
        format,
        mode,
        password,
        isCancelled,
        onProgress
    )

    override suspend fun testArchive(archivePath: String, password: String?): TestResult =
        NativeEngine.testArchive(archivePath, password)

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
    ): CompressResult = NativeEngine.compressPro(
        inputPaths = inputPaths,
        outputPath = outputPath,
        format = format,
        mode = mode,
        password = password,
        splitSizeBytes = splitSizeBytes,
        recoveryPercent = recoveryPercent,
        autoVerify = autoVerify,
        isCancelled = isCancelled,
        onProgress = onProgress
    )

    override suspend fun extractAllPro(
        archivePath: String,
        destDir: String,
        password: String?,
        autoHeal: Boolean,
        overwrite: Boolean,
        isCancelled: () -> Boolean,
        onProgress: ((Long, Long, String) -> Unit)?
    ): ExtractResult = NativeEngine.extractAllPro(
        archivePath = archivePath,
        destDir = destDir,
        password = password,
        autoHeal = autoHeal,
        overwrite = overwrite,
        isCancelled = isCancelled,
        onProgress = onProgress
    )

    override suspend fun modifyZip(
        archivePath: String,
        addPaths: List<String>?,
        deleteEntries: List<String>?,
        renameMap: Map<String, String>?,
        password: String?
    ): ModifyZipResult = NativeEngine.modifyZip(
        archivePath = archivePath,
        addPaths = addPaths,
        deleteEntries = deleteEntries,
        renameMap = renameMap,
        password = password
    )

    override suspend fun extractSelected(
        archivePath: String,
        entryPaths: List<String>,
        destDir: String,
        password: String?,
        overwrite: Boolean
    ): ExtractSelectedResult = NativeEngine.extractSelected(
        archivePath = archivePath,
        entryPaths = entryPaths,
        destDir = destDir,
        password = password,
        overwrite = overwrite
    )

    override suspend fun convertArchive(
        srcPath: String,
        destPath: String,
        targetFormat: String,
        mode: CompressionMode,
        srcPassword: String?,
        dstPassword: String?,
        recoveryPercent: Int,
        deleteSourceAfterVerify: Boolean,
        isCancelled: () -> Boolean,
        onProgress: ((Long, Long, String) -> Unit)?
    ): CompressResult = NativeEngine.convertArchive(
        srcPath = srcPath,
        destPath = destPath,
        targetFormat = targetFormat,
        mode = mode,
        srcPassword = srcPassword,
        dstPassword = dstPassword,
        recoveryPercent = recoveryPercent,
        deleteSourceAfterVerify = deleteSourceAfterVerify,
        isCancelled = isCancelled,
        onProgress = onProgress
    )

    override suspend fun readEntryText(
        archivePath: String,
        entryPath: String,
        password: String?,
        maxBytes: Long
    ): ReadTextResult = NativeEngine.readEntryText(archivePath, entryPath, password, maxBytes)

    override suspend fun hashFile(filePath: String): HashFileResult =
        NativeEngine.hashFile(filePath)

    override suspend fun searchInArchives(
        archivePaths: List<String>,
        query: String,
        maxResults: Int
    ): ArchiveSearchResult = NativeEngine.searchInArchives(archivePaths, query, maxResults)

    override suspend fun shredFiles(paths: List<String>): ShredResult =
        NativeEngine.shredFiles(paths)

    override suspend fun optimizeAndStripMedia(
        inputPath: String,
        outputPath: String,
        stripExif: Boolean,
        optimizePng: Boolean
    ): MediaOptResult = NativeEngine.optimizeAndStripMedia(inputPath, outputPath, stripExif, optimizePng)
}

/**
 * In-memory fake adapter for JVM unit tests and UI previews without JNI.
 */
class FakeArchiveEngine(
    private val entriesByArchive: MutableMap<String, List<ArchiveEntry>> = mutableMapOf(),
    private val entryTexts: MutableMap<Pair<String, String>, String> = mutableMapOf(),
    private val fileHashes: MutableMap<String, String> = mutableMapOf()
) : ArchiveEngine {

    val shreddedPaths: MutableList<String> = mutableListOf()
    val optimizedInputs: MutableList<String> = mutableListOf()
    var simulatedDedupSavedBytes: Long = 0L

    fun registerArchive(archivePath: String, entries: List<ArchiveEntry>) {
        entriesByArchive[archivePath] = entries
    }

    fun registerEntryText(archivePath: String, entryPath: String, text: String) {
        entryTexts[archivePath to entryPath] = text
    }

    fun registerFileHash(filePath: String, hash: String) {
        fileHashes[filePath] = hash
    }

    override suspend fun listArchive(archivePath: String, password: String?): ListResult {
        val entries = entriesByArchive[archivePath]
            ?: return ListResult(ok = false, error = "Arsip tidak ditemukan: $archivePath")
        val files = entries.filter { !it.isDir }
        val info = ArchiveInfo(
            format = ArchiveFormat.extensionLabel(archivePath),
            fileCount = files.size,
            dirCount = entries.count { it.isDir },
            totalSize = files.sumOf { it.size },
            compressedSize = files.sumOf { it.compressedSize },
            encrypted = entries.any { it.encrypted }
        )
        return ListResult(ok = true, info = info, entries = entries)
    }

    override suspend fun extractAll(
        archivePath: String,
        destDir: String,
        password: String?,
        isCancelled: () -> Boolean,
        onProgress: ((Long, Long, String) -> Unit)?
    ): ExtractResult {
        val entries = entriesByArchive[archivePath]
            ?: return ExtractResult(ok = false, error = "Arsip tidak ditemukan")
        val total = entries.size.toLong()
        var extracted = 0
        entries.forEachIndexed { idx, entry ->
            if (isCancelled()) {
                return ExtractResult(ok = false, cancelled = true, error = "Dibatalkan oleh pengguna")
            }
            if (!entry.isDir) extracted++
            onProgress?.invoke((idx + 1).toLong(), total, entry.path)
        }
        return ExtractResult(ok = true, extractedCount = extracted, extractedPath = destDir)
    }

    override suspend fun extractEntry(
        archivePath: String,
        entryPath: String,
        destDir: String,
        password: String?
    ): ExtractResult {
        val entries = entriesByArchive[archivePath]
            ?: return ExtractResult(ok = false, error = "Arsip tidak ditemukan")
        val entry = entries.firstOrNull { it.path == entryPath }
            ?: return ExtractResult(ok = false, error = "Entri tidak ditemukan: $entryPath")
        val out = File(destDir, entry.path)
        return ExtractResult(ok = true, extractedCount = 1, extractedPath = out.absolutePath)
    }

    override suspend fun compress(
        inputPaths: List<String>,
        outputPath: String,
        format: String,
        mode: CompressionMode,
        password: String?,
        isCancelled: () -> Boolean,
        onProgress: ((Long, Long, String) -> Unit)?
    ): CompressResult {
        val total = inputPaths.size.toLong()
        val fakeEntries = mutableListOf<ArchiveEntry>()
        inputPaths.forEachIndexed { idx, path ->
            if (isCancelled()) {
                return CompressResult(ok = false, cancelled = true, error = "Dibatalkan oleh pengguna")
            }
            val name = File(path).name
            fakeEntries.add(
                ArchiveEntry(
                    path = name,
                    name = name,
                    isDir = false,
                    size = 1024L,
                    compressedSize = 512L,
                    encrypted = !password.isNullOrEmpty(),
                    modified = 0L
                )
            )
            onProgress?.invoke((idx + 1).toLong(), total.coerceAtLeast(1L), name)
        }
        entriesByArchive[outputPath] = fakeEntries
        return CompressResult(
            ok = true,
            outputPath = outputPath,
            fileCount = fakeEntries.size,
            outputSize = fakeEntries.sumOf { it.compressedSize }
        )
    }

    override suspend fun testArchive(archivePath: String, password: String?): TestResult {
        val entries = entriesByArchive[archivePath]
            ?: return TestResult(ok = false, valid = false, error = "Arsip tidak ditemukan")
        return TestResult(ok = true, valid = true, checkedFiles = entries.count { !it.isDir })
    }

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
        val base = compress(inputPaths, outputPath, format, mode, password, isCancelled, onProgress)
        if (!base.ok) return base
        val splitCount = if (splitSizeBytes > 0L) {
            ((base.outputSize + splitSizeBytes - 1L) / splitSizeBytes).coerceAtLeast(1L).toInt()
        } else 1
        val recPath = if (recoveryPercent != 0) "$outputPath.rprrec" else null
        val dedupSaved = if (format.equals("rzx", ignoreCase = true)) simulatedDedupSavedBytes else 0L
        return base.copy(
            splitCount = splitCount,
            recoveryPath = recPath,
            verified = autoVerify,
            dedupSavedBytes = dedupSaved
        )
    }

    override suspend fun extractAllPro(
        archivePath: String,
        destDir: String,
        password: String?,
        autoHeal: Boolean,
        overwrite: Boolean,
        isCancelled: () -> Boolean,
        onProgress: ((Long, Long, String) -> Unit)?
    ): ExtractResult {
        val base = extractAll(archivePath, destDir, password, isCancelled, onProgress)
        return if (base.ok && autoHeal && archivePath.contains("damaged", ignoreCase = true)) {
            base.copy(healed = true, healMessage = "Diperbaiki otomatis dengan Reed-Solomon")
        } else {
            base
        }
    }

    override suspend fun modifyZip(
        archivePath: String,
        addPaths: List<String>?,
        deleteEntries: List<String>?,
        renameMap: Map<String, String>?,
        password: String?
    ): ModifyZipResult {
        val existing = entriesByArchive[archivePath]?.toMutableList()
            ?: return ModifyZipResult(ok = false, error = "Arsip tidak ditemukan")
        var count = 0
        deleteEntries?.forEach { del ->
            if (existing.removeAll { it.path == del }) count++
        }
        renameMap?.forEach { (oldPath, newPath) ->
            val idx = existing.indexOfFirst { it.path == oldPath }
            if (idx >= 0) {
                val old = existing[idx]
                existing[idx] = old.copy(path = newPath, name = File(newPath).name)
                count++
            }
        }
        addPaths?.forEach { p ->
            val name = File(p).name
            existing.add(ArchiveEntry(name, name, false, 512L, 256L, !password.isNullOrEmpty(), 0L))
            count++
        }
        entriesByArchive[archivePath] = existing
        return ModifyZipResult(ok = true, modifiedCount = count)
    }

    override suspend fun extractSelected(
        archivePath: String,
        entryPaths: List<String>,
        destDir: String,
        password: String?,
        overwrite: Boolean
    ): ExtractSelectedResult {
        val entries = entriesByArchive[archivePath]
            ?: return ExtractSelectedResult(ok = false, error = "Arsip tidak ditemukan")
        if (entryPaths.isEmpty()) {
            return ExtractSelectedResult(ok = true, extractedPaths = emptyList(), count = 0)
        }
        val matched = entries.filter { entry ->
            !entry.isDir && entryPaths.any { sel ->
                entry.path == sel || (sel.endsWith("/") && entry.path.startsWith(sel))
            }
        }
        val outPaths = matched.map { File(destDir, it.path).absolutePath }
        return ExtractSelectedResult(
            ok = true,
            extractedPaths = outPaths,
            count = outPaths.size
        )
    }

    override suspend fun convertArchive(
        srcPath: String,
        destPath: String,
        targetFormat: String,
        mode: CompressionMode,
        srcPassword: String?,
        dstPassword: String?,
        recoveryPercent: Int,
        deleteSourceAfterVerify: Boolean,
        isCancelled: () -> Boolean,
        onProgress: ((Long, Long, String) -> Unit)?
    ): CompressResult {
        val entries = entriesByArchive[srcPath]
            ?: return CompressResult(ok = false, error = "Arsip sumber tidak ditemukan: $srcPath")
        val total = entries.size.toLong().coerceAtLeast(1L)
        val converted = mutableListOf<ArchiveEntry>()
        entries.forEachIndexed { idx, entry ->
            if (isCancelled()) {
                return CompressResult(ok = false, cancelled = true, error = "Dibatalkan oleh pengguna")
            }
            converted.add(entry.copy(encrypted = !dstPassword.isNullOrEmpty()))
            onProgress?.invoke((idx + 1).toLong(), total, entry.path)
        }
        entriesByArchive[destPath] = converted
        if (deleteSourceAfterVerify) {
            entriesByArchive.remove(srcPath)
            val srcFile = File(srcPath)
            if (srcFile.exists()) srcFile.delete()
        }
        val files = converted.filter { !it.isDir }
        val recPath = if (recoveryPercent > 0) "$destPath.rprrec" else null
        val dedupSaved = if (targetFormat.equals("rzx", ignoreCase = true)) simulatedDedupSavedBytes else 0L
        return CompressResult(
            ok = true,
            outputPath = destPath,
            fileCount = files.size,
            outputSize = files.sumOf { it.compressedSize },
            recoveryPath = recPath,
            verified = true,
            dedupSavedBytes = dedupSaved
        )
    }

    override suspend fun readEntryText(
        archivePath: String,
        entryPath: String,
        password: String?,
        maxBytes: Long
    ): ReadTextResult {
        val text = entryTexts[archivePath to entryPath]
            ?: return ReadTextResult(ok = false, error = "Entri teks tidak ditemukan")
        val bytes = text.toByteArray(Charsets.UTF_8)
        return if (bytes.size > maxBytes) {
            ReadTextResult(
                ok = true,
                text = String(bytes, 0, maxBytes.toInt(), Charsets.UTF_8),
                truncated = true
            )
        } else {
            ReadTextResult(ok = true, text = text, truncated = false)
        }
    }

    override suspend fun hashFile(filePath: String): HashFileResult {
        val f = File(filePath)
        val registered = fileHashes[filePath]
        if (registered != null) {
            return HashFileResult(ok = true, hash = registered, size = if (f.exists()) f.length() else 1024L)
        }
        if (!f.exists() || !f.isFile) {
            return HashFileResult(ok = false, error = "File tidak ditemukan")
        }
        val contentHash = f.readBytes().contentHashCode().toUInt().toString(16).padStart(8, '0')
        return HashFileResult(ok = true, hash = "fake_blake3_$contentHash", size = f.length())
    }

    override suspend fun searchInArchives(
        archivePaths: List<String>,
        query: String,
        maxResults: Int
    ): ArchiveSearchResult {
        val q = query.trim()
        if (q.isEmpty()) return ArchiveSearchResult(ok = true, matches = emptyList(), scannedArchives = 0)
        val matches = mutableListOf<ArchiveSearchMatch>()
        var scanned = 0
        for (path in archivePaths) {
            val entries = entriesByArchive[path] ?: continue
            scanned++
            val archiveName = File(path).name
            for (entry in entries) {
                if (entry.name.contains(q, ignoreCase = true) || entry.path.contains(q, ignoreCase = true)) {
                    matches.add(
                        ArchiveSearchMatch(
                            archivePath = path,
                            archiveName = archiveName,
                            entryPath = entry.path,
                            entryName = entry.name,
                            size = entry.size,
                            isDir = entry.isDir
                        )
                    )
                    if (matches.size >= maxResults) {
                        return ArchiveSearchResult(ok = true, matches = matches, scannedArchives = scanned)
                    }
                }
            }
        }
        return ArchiveSearchResult(ok = true, matches = matches, scannedArchives = scanned)
    }

    override suspend fun shredFiles(paths: List<String>): ShredResult {
        var shredded = 0
        var failed = 0
        paths.forEach { p ->
            val f = File(p)
            if (f.exists() && f.deleteRecursively()) {
                shredded++
                shreddedPaths.add(p)
            } else {
                failed++
            }
        }
        return ShredResult(
            ok = failed == 0,
            shreddedCount = shredded,
            failedCount = failed,
            error = if (failed > 0) "$failed file gagal di-shred" else null
        )
    }

    override suspend fun optimizeAndStripMedia(
        inputPath: String,
        outputPath: String,
        stripExif: Boolean,
        optimizePng: Boolean
    ): MediaOptResult {
        val inFile = File(inputPath)
        if (!inFile.exists() || !inFile.isFile) {
            return MediaOptResult(ok = false, error = "File tidak ditemukan: $inputPath")
        }
        val origBytes = inFile.readBytes()
        val outFile = File(outputPath)
        outFile.parentFile?.mkdirs()
        val ext = inFile.extension.lowercase()
        val shouldModify = (stripExif && (ext == "jpg" || ext == "jpeg" || ext == "png")) ||
            (optimizePng && ext == "png")
        val outBytes = if (shouldModify && origBytes.size > 8) {
            origBytes.copyOf(origBytes.size - 4)
        } else {
            origBytes
        }
        outFile.writeBytes(outBytes)
        optimizedInputs.add(inputPath)
        return MediaOptResult(
            ok = true,
            originalSize = origBytes.size.toLong(),
            optimizedSize = outBytes.size.toLong(),
            modified = shouldModify
        )
    }
}
