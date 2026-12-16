package com.rustyzip.app.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

interface ProgressCallback {
    fun onProgress(current: Long, total: Long, currentFile: String)
    fun isCancelled(): Boolean = false
}

enum class CompressionMode(val code: Int, val label: String, val description: String) {
    STORE(0, "Tanpa Kompresi", "Tercepat, 100% tanpa kompresi (Store)"),
    FAST_SMART(1, "Smart Lossless", "Otomatis Store foto/video, kompres file lain"),
    BALANCED(2, "Seimbang", "Kecepatan dan ukuran seimbang (Lossless)"),
    MAX(3, "Maksimal Lossless", "Ukuran sekecil mungkin, 100% Lossless")
}

data class ArchiveEntry(
    val path: String,
    val name: String,
    val isDir: Boolean,
    val size: Long,
    val compressedSize: Long,
    val encrypted: Boolean,
    val modified: Long
)

data class ArchiveInfo(
    val format: String,
    val fileCount: Int,
    val dirCount: Int,
    val totalSize: Long,
    val compressedSize: Long,
    val encrypted: Boolean
)

data class ListResult(
    val ok: Boolean,
    val info: ArchiveInfo? = null,
    val entries: List<ArchiveEntry> = emptyList(),
    val error: String? = null
)

data class ExtractResult(
    val ok: Boolean,
    val cancelled: Boolean = false,
    val extractedCount: Int = 0,
    val extractedPath: String? = null,
    val error: String? = null,
    val healed: Boolean = false,
    val healMessage: String? = null
)

data class CompressResult(
    val ok: Boolean,
    val cancelled: Boolean = false,
    val outputPath: String? = null,
    val fileCount: Int = 0,
    val outputSize: Long = 0,
    val error: String? = null,
    val splitCount: Int = 1,
    val recoveryPath: String? = null,
    val verified: Boolean = false
)

data class TestResult(
    val ok: Boolean,
    val valid: Boolean = false,
    val checkedFiles: Int = 0,
    val error: String? = null
)

data class ModifyZipResult(
    val ok: Boolean,
    val modifiedCount: Int = 0,
    val error: String? = null
)

data class ReadTextResult(
    val ok: Boolean,
    val text: String = "",
    val truncated: Boolean = false,
    val error: String? = null
)

data class HashFileResult(
    val ok: Boolean,
    val hash: String? = null,
    val size: Long = 0L,
    val error: String? = null
)

data class ArchiveSearchMatch(
    val archivePath: String,
    val archiveName: String,
    val entryPath: String,
    val entryName: String,
    val size: Long,
    val isDir: Boolean
)

data class ArchiveSearchResult(
    val ok: Boolean,
    val matches: List<ArchiveSearchMatch> = emptyList(),
    val scannedArchives: Int = 0,
    val error: String? = null
)

data class ShredResult(
    val ok: Boolean,
    val shreddedCount: Int = 0,
    val failedCount: Int = 0,
    val error: String? = null
)

data class MediaOptResult(
    val ok: Boolean,
    val originalSize: Long = 0L,
    val optimizedSize: Long = 0L,
    val modified: Boolean = false,
    val error: String? = null
)

/**
 * Low-level JNI bridge to Rust `librpr_core.so`.
 * Prefer using the [ArchiveEngine] interface ([JniArchiveEngine]) in app code.
 */
object NativeEngine {
    init {
        System.loadLibrary("rpr_core")
    }

    private external fun nativeListArchive(archivePath: String, password: String?): String
    private external fun nativeExtractAll(
        archivePath: String,
        destDir: String,
        password: String?,
        callback: ProgressCallback?
    ): String
    private external fun nativeExtractEntry(
        archivePath: String,
        entryPath: String,
        destDir: String,
        password: String?
    ): String
    private external fun nativeCompress(
        inputPathsJson: String,
        outputPath: String,
        format: String,
        mode: Int,
        password: String?,
        callback: ProgressCallback?
    ): String
    private external fun nativeTestArchive(archivePath: String, password: String?): String

    private external fun nativeCompressPro(
        inputPathsJson: String,
        outputPath: String,
        format: String,
        mode: Int,
        password: String?,
        splitSizeBytes: Long,
        recoveryPercent: Int,
        autoVerify: Boolean,
        callback: ProgressCallback?
    ): String

    private external fun nativeExtractAllPro(
        archivePath: String,
        destDir: String,
        password: String?,
        autoHeal: Boolean,
        overwrite: Boolean,
        callback: ProgressCallback?
    ): String

    private external fun nativeModifyZip(
        archivePath: String,
        addPathsJson: String?,
        deleteEntriesJson: String?,
        renameMapJson: String?,
        password: String?
    ): String

    private external fun nativeReadEntryText(
        archivePath: String,
        entryPath: String,
        password: String?,
        maxBytes: Long
    ): String

    private external fun nativeHashFile(filePath: String): String

    private external fun nativeSearchInArchives(
        archivePathsJson: String,
        query: String,
        maxResults: Int
    ): String

    private external fun nativeShredFiles(pathsJson: String): String

    private external fun nativeOptimizeAndStripMedia(
        inputPath: String,
        outputPath: String,
        stripExif: Boolean,
        optimizePng: Boolean
    ): String

    suspend fun listArchive(archivePath: String, password: String? = null): ListResult =
        withContext(Dispatchers.IO) {
            runCatching {
                val raw = nativeListArchive(archivePath, password)
                val obj = JSONObject(raw)
                val ok = obj.optBoolean("ok", false)
                if (!ok) {
                    return@runCatching ListResult(
                        ok = false,
                        error = obj.optString("error", "Gagal membaca arsip")
                    )
                }
                val infoObj = obj.optJSONObject("info")
                val info = infoObj?.let {
                    ArchiveInfo(
                        format = it.optString("format", ""),
                        fileCount = it.optInt("fileCount", 0),
                        dirCount = it.optInt("dirCount", 0),
                        totalSize = it.optLong("totalSize", 0L),
                        compressedSize = it.optLong("compressedSize", 0L),
                        encrypted = it.optBoolean("encrypted", false)
                    )
                }
                val arr = obj.optJSONArray("entries") ?: JSONArray()
                val entries = buildList(arr.length()) {
                    for (i in 0 until arr.length()) {
                        val e = arr.getJSONObject(i)
                        add(
                            ArchiveEntry(
                                path = e.optString("path", ""),
                                name = e.optString("name", ""),
                                isDir = e.optBoolean("isDir", false),
                                size = e.optLong("size", 0L),
                                compressedSize = e.optLong("compressedSize", 0L),
                                encrypted = e.optBoolean("encrypted", false),
                                modified = e.optLong("modified", 0L)
                            )
                        )
                    }
                }
                ListResult(ok = true, info = info, entries = entries)
            }.getOrElse {
                ListResult(ok = false, error = it.message ?: "Kesalahan tidak diketahui")
            }
        }

    suspend fun extractAll(
        archivePath: String,
        destDir: String,
        password: String? = null,
        isCancelled: () -> Boolean = { false },
        onProgress: ((Long, Long, String) -> Unit)? = null
    ): ExtractResult = withContext(Dispatchers.IO) {
        runCatching {
            val cb = object : ProgressCallback {
                override fun onProgress(current: Long, total: Long, currentFile: String) {
                    onProgress?.invoke(current, total, currentFile)
                }

                override fun isCancelled(): Boolean = isCancelled()
            }
            val raw = nativeExtractAll(archivePath, destDir, password, cb)
            val obj = JSONObject(raw)
            ExtractResult(
                ok = obj.optBoolean("ok", false),
                cancelled = obj.optBoolean("cancelled", false),
                extractedCount = obj.optInt("extractedCount", 0),
                extractedPath = obj.optString("extractedPath", "").ifEmpty { null },
                error = obj.optString("error", "").ifEmpty { null }
            )
        }.getOrElse {
            ExtractResult(ok = false, error = it.message ?: "Gagal mengekstrak arsip")
        }
    }

    suspend fun extractEntry(
        archivePath: String,
        entryPath: String,
        destDir: String,
        password: String? = null
    ): ExtractResult = withContext(Dispatchers.IO) {
        runCatching {
            val raw = nativeExtractEntry(archivePath, entryPath, destDir, password)
            val obj = JSONObject(raw)
            ExtractResult(
                ok = obj.optBoolean("ok", false),
                cancelled = obj.optBoolean("cancelled", false),
                extractedCount = obj.optInt("extractedCount", 0),
                extractedPath = obj.optString("extractedPath", "").ifEmpty { null },
                error = obj.optString("error", "").ifEmpty { null }
            )
        }.getOrElse {
            ExtractResult(ok = false, error = it.message ?: "Gagal mengekstrak file")
        }
    }

    suspend fun compress(
        inputPaths: List<String>,
        outputPath: String,
        format: String,
        mode: CompressionMode,
        password: String? = null,
        isCancelled: () -> Boolean = { false },
        onProgress: ((Long, Long, String) -> Unit)? = null
    ): CompressResult = withContext(Dispatchers.IO) {
        runCatching {
            val jsonArr = JSONArray()
            inputPaths.forEach { jsonArr.put(it) }
            val cb = object : ProgressCallback {
                override fun onProgress(current: Long, total: Long, currentFile: String) {
                    onProgress?.invoke(current, total, currentFile)
                }

                override fun isCancelled(): Boolean = isCancelled()
            }
            val raw = nativeCompress(
                jsonArr.toString(),
                outputPath,
                format,
                mode.code,
                password?.ifEmpty { null },
                cb
            )
            val obj = JSONObject(raw)
            CompressResult(
                ok = obj.optBoolean("ok", false),
                cancelled = obj.optBoolean("cancelled", false),
                outputPath = obj.optString("outputPath", "").ifEmpty { null },
                fileCount = obj.optInt("fileCount", 0),
                outputSize = obj.optLong("outputSize", 0L),
                error = obj.optString("error", "").ifEmpty { null }
            )
        }.getOrElse {
            CompressResult(ok = false, error = it.message ?: "Gagal mengompres file")
        }
    }

    suspend fun testArchive(archivePath: String, password: String? = null): TestResult =
        withContext(Dispatchers.IO) {
            runCatching {
                val raw = nativeTestArchive(archivePath, password)
                val obj = JSONObject(raw)
                TestResult(
                    ok = obj.optBoolean("ok", false),
                    valid = obj.optBoolean("valid", false),
                    checkedFiles = obj.optInt("checkedFiles", 0),
                    error = obj.optString("error", "").ifEmpty { null }
                )
            }.getOrElse {
                TestResult(ok = false, valid = false, error = it.message)
            }
        }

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
    ): CompressResult = withContext(Dispatchers.IO) {
        runCatching {
            val jsonArr = JSONArray()
            inputPaths.forEach { jsonArr.put(it) }
            val cb = object : ProgressCallback {
                override fun onProgress(current: Long, total: Long, currentFile: String) {
                    onProgress?.invoke(current, total, currentFile)
                }

                override fun isCancelled(): Boolean = isCancelled()
            }
            val raw = nativeCompressPro(
                jsonArr.toString(),
                outputPath,
                format,
                mode.code,
                password?.ifEmpty { null },
                splitSizeBytes,
                recoveryPercent,
                autoVerify,
                cb
            )
            val obj = JSONObject(raw)
            CompressResult(
                ok = obj.optBoolean("ok", false),
                cancelled = obj.optBoolean("cancelled", false),
                outputPath = obj.optString("outputPath", "").ifEmpty { null },
                fileCount = obj.optInt("fileCount", 0),
                outputSize = obj.optLong("outputSize", 0L),
                error = obj.optString("error", "").ifEmpty { null },
                splitCount = obj.optInt("splitCount", 1),
                recoveryPath = obj.optString("recoveryPath", "").ifEmpty { null },
                verified = obj.optBoolean("verified", false)
            )
        }.getOrElse {
            CompressResult(ok = false, error = it.message ?: "Gagal mengompres file")
        }
    }

    suspend fun extractAllPro(
        archivePath: String,
        destDir: String,
        password: String? = null,
        autoHeal: Boolean = true,
        overwrite: Boolean = false,
        isCancelled: () -> Boolean = { false },
        onProgress: ((Long, Long, String) -> Unit)? = null
    ): ExtractResult = withContext(Dispatchers.IO) {
        runCatching {
            val cb = object : ProgressCallback {
                override fun onProgress(current: Long, total: Long, currentFile: String) {
                    onProgress?.invoke(current, total, currentFile)
                }

                override fun isCancelled(): Boolean = isCancelled()
            }
            val raw = nativeExtractAllPro(
                archivePath,
                destDir,
                password?.ifEmpty { null },
                autoHeal,
                overwrite,
                cb
            )
            val obj = JSONObject(raw)
            ExtractResult(
                ok = obj.optBoolean("ok", false),
                cancelled = obj.optBoolean("cancelled", false),
                extractedCount = obj.optInt("extractedCount", 0),
                extractedPath = obj.optString("extractedPath", "").ifEmpty { null },
                error = obj.optString("error", "").ifEmpty { null },
                healed = obj.optBoolean("healed", false),
                healMessage = obj.optString("healMessage", "").ifEmpty { null }
            )
        }.getOrElse {
            ExtractResult(ok = false, error = it.message ?: "Gagal mengekstrak arsip")
        }
    }

    suspend fun modifyZip(
        archivePath: String,
        addPaths: List<String>? = null,
        deleteEntries: List<String>? = null,
        renameMap: Map<String, String>? = null,
        password: String? = null
    ): ModifyZipResult = withContext(Dispatchers.IO) {
        runCatching {
            val addJson = addPaths?.takeIf { it.isNotEmpty() }?.let { list ->
                JSONArray().apply { list.forEach { put(it) } }.toString()
            }
            val delJson = deleteEntries?.takeIf { it.isNotEmpty() }?.let { list ->
                JSONArray().apply { list.forEach { put(it) } }.toString()
            }
            val renJson = renameMap?.takeIf { it.isNotEmpty() }?.let { map ->
                JSONObject().apply { map.forEach { (k, v) -> put(k, v) } }.toString()
            }
            val raw = nativeModifyZip(
                archivePath,
                addJson,
                delJson,
                renJson,
                password?.ifEmpty { null }
            )
            val obj = JSONObject(raw)
            ModifyZipResult(
                ok = obj.optBoolean("ok", false),
                modifiedCount = obj.optInt("modifiedCount", 0),
                error = obj.optString("error", "").ifEmpty { null }
            )
        }.getOrElse {
            ModifyZipResult(ok = false, error = it.message ?: "Gagal mengubah arsip ZIP")
        }
    }

    suspend fun readEntryText(
        archivePath: String,
        entryPath: String,
        password: String? = null,
        maxBytes: Long = 256L * 1024L
    ): ReadTextResult = withContext(Dispatchers.IO) {
        runCatching {
            val raw = nativeReadEntryText(
                archivePath,
                entryPath,
                password?.ifEmpty { null },
                maxBytes
            )
            val obj = JSONObject(raw)
            ReadTextResult(
                ok = obj.optBoolean("ok", false),
                text = obj.optString("text", ""),
                truncated = obj.optBoolean("truncated", false),
                error = obj.optString("error", "").ifEmpty { null }
            )
        }.getOrElse {
            ReadTextResult(ok = false, error = it.message ?: "Gagal membaca teks entri")
        }
    }

    suspend fun hashFile(filePath: String): HashFileResult = withContext(Dispatchers.IO) {
        runCatching {
            val raw = nativeHashFile(filePath)
            val obj = JSONObject(raw)
            HashFileResult(
                ok = obj.optBoolean("ok", false),
                hash = obj.optString("hash", "").ifEmpty { null },
                size = obj.optLong("size", 0L),
                error = obj.optString("error", "").ifEmpty { null }
            )
        }.getOrElse {
            HashFileResult(ok = false, error = it.message ?: "Gagal menghitung hash file")
        }
    }

    suspend fun searchInArchives(
        archivePaths: List<String>,
        query: String,
        maxResults: Int = 200
    ): ArchiveSearchResult = withContext(Dispatchers.IO) {
        runCatching {
            val jsonArr = JSONArray()
            archivePaths.forEach { jsonArr.put(it) }
            val raw = nativeSearchInArchives(jsonArr.toString(), query, maxResults)
            val obj = JSONObject(raw)
            val ok = obj.optBoolean("ok", false)
            if (!ok) {
                return@runCatching ArchiveSearchResult(
                    ok = false,
                    scannedArchives = obj.optInt("scannedArchives", 0),
                    error = obj.optString("error", "Gagal mencari di dalam arsip").ifEmpty { null }
                )
            }
            val arr = obj.optJSONArray("matches") ?: JSONArray()
            val matches = buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val m = arr.getJSONObject(i)
                    add(
                        ArchiveSearchMatch(
                            archivePath = m.optString("archivePath", ""),
                            archiveName = m.optString("archiveName", ""),
                            entryPath = m.optString("entryPath", ""),
                            entryName = m.optString("entryName", ""),
                            size = m.optLong("size", 0L),
                            isDir = m.optBoolean("isDir", false)
                        )
                    )
                }
            }
            ArchiveSearchResult(
                ok = true,
                matches = matches,
                scannedArchives = obj.optInt("scannedArchives", 0)
            )
        }.getOrElse {
            ArchiveSearchResult(ok = false, error = it.message ?: "Gagal mencari di dalam arsip")
        }
    }

    suspend fun shredFiles(paths: List<String>): ShredResult = withContext(Dispatchers.IO) {
        runCatching {
            val jsonArr = JSONArray()
            paths.forEach { jsonArr.put(it) }
            val raw = nativeShredFiles(jsonArr.toString())
            val obj = JSONObject(raw)
            ShredResult(
                ok = obj.optBoolean("ok", false),
                shreddedCount = obj.optInt("shreddedCount", 0),
                failedCount = obj.optInt("failedCount", 0),
                error = obj.optString("error", "").ifEmpty { null }
            )
        }.getOrElse {
            ShredResult(ok = false, failedCount = paths.size, error = it.message ?: "Gagal menghapus permanen file")
        }
    }

    suspend fun optimizeAndStripMedia(
        inputPath: String,
        outputPath: String,
        stripExif: Boolean,
        optimizePng: Boolean
    ): MediaOptResult = withContext(Dispatchers.IO) {
        runCatching {
            val raw = nativeOptimizeAndStripMedia(inputPath, outputPath, stripExif, optimizePng)
            val obj = JSONObject(raw)
            MediaOptResult(
                ok = obj.optBoolean("ok", false),
                originalSize = obj.optLong("originalSize", 0L),
                optimizedSize = obj.optLong("optimizedSize", 0L),
                modified = obj.optBoolean("modified", false),
                error = obj.optString("error", "").ifEmpty { null }
            )
        }.getOrElse {
            MediaOptResult(ok = false, error = it.message ?: "Gagal mengoptimasi media")
        }
    }
}
