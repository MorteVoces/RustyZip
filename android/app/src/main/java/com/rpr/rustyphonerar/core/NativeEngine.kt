package com.rpr.rustyphonerar.core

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
    val error: String? = null
)

data class CompressResult(
    val ok: Boolean,
    val cancelled: Boolean = false,
    val outputPath: String? = null,
    val fileCount: Int = 0,
    val outputSize: Long = 0,
    val error: String? = null
)

data class TestResult(
    val ok: Boolean,
    val valid: Boolean = false,
    val checkedFiles: Int = 0,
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
}
