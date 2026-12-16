package com.rpr.rustyphonerar.core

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
}

/**
 * In-memory fake adapter for JVM unit tests and UI previews without JNI.
 */
class FakeArchiveEngine(
    private val entriesByArchive: MutableMap<String, List<ArchiveEntry>> = mutableMapOf()
) : ArchiveEngine {

    fun registerArchive(archivePath: String, entries: List<ArchiveEntry>) {
        entriesByArchive[archivePath] = entries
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
}
