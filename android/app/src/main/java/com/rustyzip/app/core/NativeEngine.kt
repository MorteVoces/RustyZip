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

data class ExtractSelectedResult(
    val ok: Boolean,
    val extractedPaths: List<String> = emptyList(),
    val count: Int = 0,
    val error: String? = null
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
    val verified: Boolean = false,
    val dedupSavedBytes: Long = 0L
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

data class DocBlock(
    val kind: String,
    val text: String? = null,
    val rows: List<List<String>> = emptyList()
)

data class DocSheet(
    val name: String,
    val rows: List<List<String>> = emptyList(),
    val totalRows: Int = 0,
    val truncated: Boolean = false
)

data class DocSlide(
    val number: Int,
    val title: String = "",
    val lines: List<String> = emptyList()
)

data class DocumentContent(
    val ok: Boolean,
    val kind: String = "",
    val title: String = "",
    val blocks: List<DocBlock> = emptyList(),
    val sheets: List<DocSheet> = emptyList(),
    val slides: List<DocSlide> = emptyList(),
    val text: String? = null,
    val error: String? = null
)

data class DisplayModeSpec(
    val width: Int,
    val height: Int,
    val refreshHz: Int,
    val bitsPerPel: Int
)

data class DisplayModeStatus(
    val supported: Boolean = false,
    val phoneMode: Boolean = false,
    val current: DisplayModeSpec? = null,
    val original: DisplayModeSpec? = null,
    val presetWidth: Int = 1280,
    val presetHeight: Int = 720,
    val message: String? = null
)

/** This device's screen in physical pixels; the PC uses it to shape its Touch Profile. */
data class TouchDeviceInfo(
    val width: Int,
    val height: Int,
    val tablet: Boolean
)

data class LinkDisplayModeResult(
    val ok: Boolean,
    val status: DisplayModeStatus? = null,
    val error: String? = null
)

data class LinkOpenFileResult(
    val ok: Boolean,
    val path: String? = null,
    val message: String? = null,
    val error: String? = null
)

data class LinkPowerActionResult(
    val ok: Boolean,
    val action: String = "",
    val message: String = "",
    val error: String? = null
)

/**
 * Low-level JNI bridge to Rust `librpr_core.so`.
 * Prefer using the [ArchiveEngine] interface ([JniArchiveEngine]) in app code.
 */
object NativeEngine {
    init {
        try {
            System.loadLibrary("rpr_core")
        } catch (_: UnsatisfiedLinkError) {
            // Allows pure-Kotlin helpers & JSON parsers to be exercised in local JVM unit tests.
        }
    }

    private val SUPPORTED_DOCUMENT_EXTENSIONS = setOf(
        "pdf", "docx", "xlsx", "xls", "xlsm", "xlsb", "ods", "csv", "tsv", "pptx", "md", "markdown"
    )

    fun isSupportedDocumentName(name: String): Boolean {
        val base = name.substringAfterLast('/').substringAfterLast('\\')
        val dot = base.lastIndexOf('.')
        if (dot <= 0 || dot == base.lastIndex) return false
        val ext = base.substring(dot + 1).lowercase(java.util.Locale.ROOT)
        return ext in SUPPORTED_DOCUMENT_EXTENSIONS
    }

    fun isPdfName(name: String): Boolean {
        val base = name.substringAfterLast('/').substringAfterLast('\\')
        val dot = base.lastIndexOf('.')
        if (dot <= 0 || dot == base.lastIndex) return false
        return base.substring(dot + 1).equals("pdf", ignoreCase = true)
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

    private external fun nativeExtractSelected(requestJson: String): String

    private external fun nativeConvertArchive(
        requestJson: String,
        listener: ProgressCallback?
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

    private external fun nativeLinkDiscover(timeoutMs: Long): String
    private external fun nativeLinkPair(requestJson: String): String
    private external fun nativeLinkPing(addr: String, secretHex: String): String
    private external fun nativeLinkResetP2pClient(): String
    private external fun nativeLinkSendRemoteInput(
        addr: String,
        secretHex: String,
        kind: String,
        dx: Int,
        dy: Int,
        button: String,
        text: String,
        key: String
    ): Boolean
    private external fun nativeLinkCloseRemoteInput()
    private external fun nativeLinkSendFiles(requestJson: String, listener: ProgressCallback?): String
    private external fun nativeLinkListRemoteArchives(addr: String, secretHex: String): String
    private external fun nativeLinkPeekRemoteArchive(
        addr: String,
        secretHex: String,
        archivePath: String,
        password: String?
    ): String
    private external fun nativeLinkPullRemoteEntry(
        addr: String,
        secretHex: String,
        archivePath: String,
        entryPath: String,
        destDir: String,
        password: String?
    ): String
    private external fun nativeLinkStartServer(configJson: String): String
    private external fun nativeLinkStopServer(): String
    private external fun nativeLinkServerStatus(): String
    private external fun nativeLinkListRemoteDrives(addr: String, secretHex: String): String
    private external fun nativeLinkListRemoteDir(addr: String, secretHex: String, path: String): String
    private external fun nativeLinkDownloadRemoteFile(requestJson: String, listener: ProgressCallback?): String
    private external fun nativeLinkRemoteFsOp(requestJson: String): String
    private external fun nativeLinkGetDisplayMode(addr: String, secretHex: String): String
    private external fun nativeLinkSetPhoneDisplayMode(requestJson: String): String
    private external fun nativeLinkOpenFileOnPc(requestJson: String): String
    private external fun nativeLinkPowerAction(requestJson: String): String
    private external fun nativeParseDocument(path: String): String
    private external fun nativeParseArchiveDocument(archivePath: String, entryPath: String, password: String?): String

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

    suspend fun extractSingleEntry(
        archivePath: String,
        entryPath: String,
        destDir: String,
        password: String? = null
    ): ExtractResult = extractEntry(archivePath, entryPath, destDir, password)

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
                error = obj.optString("error", "").ifEmpty { null },
                dedupSavedBytes = obj.optLong("dedupSavedBytes", 0L)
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
                verified = obj.optBoolean("verified", false),
                dedupSavedBytes = obj.optLong("dedupSavedBytes", 0L)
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
            ModifyZipResult(ok = false, error = it.message ?: "Gagal mengubah arsip")
        }
    }

    suspend fun extractSelected(
        archivePath: String,
        entryPaths: List<String>,
        destDir: String,
        password: String? = null,
        overwrite: Boolean = true
    ): ExtractSelectedResult = withContext(Dispatchers.IO) {
        runCatching {
            val req = JSONObject().apply {
                put("archivePath", archivePath)
                put("entryPaths", JSONArray().apply { entryPaths.forEach { put(it) } })
                put("destDir", destDir)
                put("password", password?.ifEmpty { null } ?: JSONObject.NULL)
                put("overwrite", overwrite)
            }
            val raw = nativeExtractSelected(req.toString())
            val obj = JSONObject(raw)
            val arr = obj.optJSONArray("extractedPaths") ?: JSONArray()
            val paths = buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val p = arr.optString(i, "")
                    if (p.isNotEmpty()) add(p)
                }
            }
            ExtractSelectedResult(
                ok = obj.optBoolean("ok", false),
                extractedPaths = paths,
                count = obj.optInt("count", paths.size),
                error = obj.optString("error", "").ifEmpty { null }
            )
        }.getOrElse {
            ExtractSelectedResult(ok = false, error = it.message ?: "Gagal mengekstrak entri terpilih")
        }
    }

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
    ): CompressResult = withContext(Dispatchers.IO) {
        runCatching {
            val req = JSONObject().apply {
                put("srcPath", srcPath)
                put("destPath", destPath)
                put("targetFormat", targetFormat)
                put("mode", mode.code)
                put("srcPassword", srcPassword?.ifEmpty { null } ?: JSONObject.NULL)
                put("dstPassword", dstPassword?.ifEmpty { null } ?: JSONObject.NULL)
                put("recoveryPercent", recoveryPercent)
                put("deleteSourceAfterVerify", deleteSourceAfterVerify)
            }
            val cb = object : ProgressCallback {
                override fun onProgress(current: Long, total: Long, currentFile: String) {
                    onProgress?.invoke(current, total, currentFile)
                }

                override fun isCancelled(): Boolean = isCancelled()
            }
            val raw = nativeConvertArchive(req.toString(), cb)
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
                verified = obj.optBoolean("verified", false),
                dedupSavedBytes = obj.optLong("dedupSavedBytes", 0L)
            )
        }.getOrElse {
            CompressResult(ok = false, error = it.message ?: "Gagal mengonversi arsip")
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

    // ---- RustyZip Link (PC Link Engine) ----

    suspend fun linkDiscover(timeoutMs: Long = 1500L): List<DiscoveredPc> =
        withContext(Dispatchers.IO) {
            runCatching {
                val raw = nativeLinkDiscover(timeoutMs)
                val arr = JSONArray(raw)
                buildList(arr.length()) {
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        val addr = o.optString("addr", "")
                        if (addr.isNotBlank()) {
                            add(
                                DiscoveredPc(
                                    deviceId = o.optString("deviceId", addr),
                                    deviceName = o.optString("deviceName", addr),
                                    addr = addr,
                                    port = o.optInt("port", PcLinkManager.DEFAULT_PORT),
                                    route = o.optString("route", "lan")
                                )
                            )
                        }
                    }
                }
            }.getOrDefault(emptyList())
        }

    suspend fun linkPair(
        addr: String,
        pin: String,
        secretHex: String = "",
        myDeviceId: String = "",
        myDeviceName: String = ""
    ): LinkPairResult = withContext(Dispatchers.IO) {
        runCatching {
            val req = JSONObject().apply {
                put("addr", addr)
                put("pin", pin)
                put("secretHex", secretHex)
                put("myDeviceId", myDeviceId)
                put("myDeviceName", myDeviceName)
            }
            val raw = nativeLinkPair(req.toString())
            val obj = JSONObject(raw)
            val ok = obj.optBoolean("ok", false)
            val returnedSecret = obj.optString("secretHex", "").ifEmpty { secretHex.ifEmpty { null } }
            val peerObj = obj.optJSONObject("peer")
            val peer = peerObj?.let { p ->
                PairedPc(
                    deviceId = p.optString("deviceId", ""),
                    deviceName = p.optString("deviceName", "PC"),
                    lastAddr = p.optString("lastAddr", addr),
                    lastRoute = p.optString("lastRoute", "lan"),
                    secretHex = returnedSecret.orEmpty(),
                    pairedAtMs = p.optLong("pairedAtMs", System.currentTimeMillis()),
                    p2pNodeId = p.optString("p2pNodeId", ""),
                    p2pRelayUrl = p.optString("p2pRelayUrl", "")
                )
            }
            LinkPairResult(
                ok = ok,
                peer = peer,
                secretHex = returnedSecret,
                error = obj.optString("error", "").ifEmpty { null }
            )
        }.getOrElse {
            LinkPairResult(ok = false, error = it.message ?: "Gagal pairing dengan PC")
        }
    }

    fun linkResetP2pClient() {
        runCatching { nativeLinkResetP2pClient() }
    }

    suspend fun linkPing(addr: String, secretHex: String): LinkPingResult =
        withContext(Dispatchers.IO) {
            runCatching {
                val raw = nativeLinkPing(addr, secretHex)
                val obj = JSONObject(raw)
                LinkPingResult(
                    ok = obj.optBoolean("ok", false),
                    deviceName = obj.optString("deviceName", ""),
                    deviceId = obj.optString("deviceId", ""),
                    version = obj.optInt("version", 1),
                    sharedArchiveCount = obj.optInt("sharedArchiveCount", 0),
                    error = obj.optString("error", "").ifEmpty { null }
                )
            }.getOrElse {
                LinkPingResult(ok = false, error = it.message ?: "PC tidak dapat dijangkau")
            }
        }

    suspend fun linkSendFiles(
        addr: String,
        secretHex: String,
        myDeviceName: String,
        inputPaths: List<String>,
        autoPackRzx: Boolean,
        route: String,
        destDir: String? = null,
        isCancelled: () -> Boolean = { false },
        onProgress: ((Long, Long, String) -> Unit)? = null
    ): LinkSendResult = withContext(Dispatchers.IO) {
        runCatching {
            val req = JSONObject().apply {
                put("addr", addr)
                put("secretHex", secretHex)
                put("myDeviceName", myDeviceName)
                put("inputPaths", JSONArray().apply { inputPaths.forEach { put(it) } })
                put("autoPackRzx", autoPackRzx)
                put("route", route)
                if (!destDir.isNullOrBlank()) {
                    put("destDir", destDir)
                }
            }
            val cb = if (onProgress != null) {
                object : ProgressCallback {
                    override fun onProgress(current: Long, total: Long, currentFile: String) {
                        onProgress.invoke(current, total, currentFile)
                    }

                    override fun isCancelled(): Boolean = isCancelled()
                }
            } else {
                null
            }
            val raw = nativeLinkSendFiles(req.toString(), cb)
            val obj = JSONObject(raw)
            LinkSendResult(
                ok = obj.optBoolean("ok", false),
                cancelled = obj.optBoolean("cancelled", false),
                transfers = parseTransferRecords(obj.optJSONArray("transfers")),
                error = obj.optString("error", "").ifEmpty { null }
            )
        }.getOrElse {
            LinkSendResult(ok = false, error = it.message ?: "Gagal mengirim file ke PC")
        }
    }

    suspend fun linkListRemoteArchives(addr: String, secretHex: String): LinkRemoteArchivesResult =
        withContext(Dispatchers.IO) {
            runCatching {
                val raw = nativeLinkListRemoteArchives(addr, secretHex)
                val obj = JSONObject(raw)
                val ok = obj.optBoolean("ok", false)
                if (!ok) {
                    return@runCatching LinkRemoteArchivesResult(
                        ok = false,
                        error = obj.optString("error", "Gagal memuat daftar arsip PC")
                    )
                }
                val arr = obj.optJSONArray("archives") ?: JSONArray()
                val archives = buildList(arr.length()) {
                    for (i in 0 until arr.length()) {
                        val a = arr.getJSONObject(i)
                        add(
                            RemoteArchive(
                                name = a.optString("name", ""),
                                path = a.optString("path", ""),
                                sizeBytes = a.optLong("sizeBytes", 0L),
                                format = a.optString("format", ""),
                                modifiedMs = a.optLong("modifiedMs", 0L)
                            )
                        )
                    }
                }
                LinkRemoteArchivesResult(ok = true, archives = archives)
            }.getOrElse {
                LinkRemoteArchivesResult(ok = false, error = it.message ?: "Gagal memuat arsip PC")
            }
        }

    suspend fun linkPeekRemoteArchive(
        addr: String,
        secretHex: String,
        archivePath: String,
        password: String? = null
    ): LinkPeekResult = withContext(Dispatchers.IO) {
        runCatching {
            val raw = nativeLinkPeekRemoteArchive(addr, secretHex, archivePath, password?.ifEmpty { null })
            val obj = JSONObject(raw)
            val ok = obj.optBoolean("ok", false)
            if (!ok) {
                return@runCatching LinkPeekResult(
                    ok = false,
                    error = obj.optString("error", "Gagal mengintip isi arsip PC")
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
            LinkPeekResult(ok = true, entries = entries)
        }.getOrElse {
            LinkPeekResult(ok = false, error = it.message ?: "Gagal mengintip isi arsip PC")
        }
    }

    suspend fun linkPullRemoteEntry(
        addr: String,
        secretHex: String,
        archivePath: String,
        entryPath: String,
        destDir: String,
        password: String? = null
    ): LinkPullResult = withContext(Dispatchers.IO) {
        runCatching {
            val raw = nativeLinkPullRemoteEntry(
                addr,
                secretHex,
                archivePath,
                entryPath,
                destDir,
                password?.ifEmpty { null }
            )
            val obj = JSONObject(raw)
            LinkPullResult(
                ok = obj.optBoolean("ok", false),
                savedPath = obj.optString("savedPath", "").ifEmpty { null },
                error = obj.optString("error", "").ifEmpty { null }
            )
        }.getOrElse {
            LinkPullResult(ok = false, error = it.message ?: "Gagal menarik file dari arsip PC")
        }
    }

    suspend fun linkStartServer(
        deviceName: String,
        saveDir: String,
        sharedArchiveDirs: List<String>,
        autoAccept: Boolean,
        autoPackRzx: Boolean,
        allowLan: Boolean,
        allowUsb: Boolean,
        allowP2p: Boolean,
        secretHex: String = "",
        port: Int = PcLinkManager.DEFAULT_PORT
    ): LinkServerStatusResult = withContext(Dispatchers.IO) {
        runCatching {
            val req = JSONObject().apply {
                put("deviceName", deviceName)
                put("saveDir", saveDir)
                put("sharedArchiveDirs", JSONArray().apply { sharedArchiveDirs.forEach { put(it) } })
                put("autoAccept", autoAccept)
                put("autoPackRzx", autoPackRzx)
                put("allowLan", allowLan)
                put("allowUsb", allowUsb)
                put("allowP2p", allowP2p)
                put("pin", "")
                put("secretHex", secretHex)
                put("port", port)
            }
            parseServerStatusResponse(nativeLinkStartServer(req.toString()))
        }.getOrElse {
            LinkServerStatusResult(ok = false, error = it.message ?: "Gagal menyalakan server terima PC")
        }
    }

    suspend fun linkStopServer(): LinkServerStatusResult = withContext(Dispatchers.IO) {
        runCatching {
            val raw = nativeLinkStopServer()
            val obj = JSONObject(raw)
            LinkServerStatusResult(
                ok = obj.optBoolean("ok", true),
                running = false,
                error = obj.optString("error", "").ifEmpty { null }
            )
        }.getOrElse {
            LinkServerStatusResult(ok = false, running = false, error = it.message)
        }
    }

    suspend fun linkServerStatus(): LinkServerStatusResult = withContext(Dispatchers.IO) {
        runCatching {
            parseServerStatusResponse(nativeLinkServerStatus())
        }.getOrElse {
            LinkServerStatusResult(ok = false, running = false, error = it.message)
        }
    }

    private fun parseServerStatusResponse(raw: String): LinkServerStatusResult {
        val obj = JSONObject(raw)
        val ok = obj.optBoolean("ok", false)
        val pairingObj = obj.optJSONObject("pairingInfo")
        val pairing = pairingObj?.let { p ->
            val lanArr = p.optJSONArray("lanAddrs")
            val lanAddrs = buildList {
                if (lanArr != null) {
                    for (i in 0 until lanArr.length()) {
                        lanArr.optString(i).takeIf { it.isNotBlank() }?.let { add(it) }
                    }
                }
            }
            PairingQrPayload(
                version = p.optInt("version", 1),
                deviceId = p.optString("deviceId", ""),
                deviceName = p.optString("deviceName", ""),
                lanAddrs = lanAddrs,
                usbAddr = p.optString("usbAddr", PcLinkManager.DEFAULT_USB_ADDR),
                port = p.optInt("port", PcLinkManager.DEFAULT_PORT),
                pin = p.optString("pin", ""),
                secretHex = p.optString("secretHex", ""),
                p2pEnabled = p.optBoolean("p2pEnabled", false),
                tailscaleIp = p.optString("tailscaleIp", ""),
                p2pNodeId = p.optString("p2pNodeId", ""),
                p2pRelayUrl = p.optString("p2pRelayUrl", "")
            )
        }
        val peersArr = obj.optJSONArray("trustedPeers")
        val peers = buildList {
            if (peersArr != null) {
                for (i in 0 until peersArr.length()) {
                    val p = peersArr.getJSONObject(i)
                    add(
                        PairedPc(
                            deviceId = p.optString("deviceId", ""),
                            deviceName = p.optString("deviceName", ""),
                            lastAddr = p.optString("lastAddr", ""),
                            lastRoute = p.optString("lastRoute", "lan"),
                            secretHex = "",
                            pairedAtMs = p.optLong("pairedAtMs", 0L)
                        )
                    )
                }
            }
        }
        return LinkServerStatusResult(
            ok = ok,
            running = obj.optBoolean("running", false),
            port = obj.optInt("port", PcLinkManager.DEFAULT_PORT),
            pairingInfo = pairing,
            trustedPeers = peers,
            transfers = parseTransferRecords(obj.optJSONArray("transfers")),
            error = obj.optString("error", "").ifEmpty { null }
        )
    }

    private fun parseTransferRecords(arr: JSONArray?): List<LinkTransferItem> {
        if (arr == null) return emptyList()
        return buildList(arr.length()) {
            for (i in 0 until arr.length()) {
                val t = arr.getJSONObject(i)
                add(
                    LinkTransferItem(
                        id = t.optString("id", ""),
                        direction = t.optString("direction", "send"),
                        peerName = t.optString("peerName", ""),
                        fileName = t.optString("fileName", ""),
                        savedPath = t.optString("savedPath", "").ifEmpty { null },
                        totalBytes = t.optLong("totalBytes", 0L),
                        transferredBytes = t.optLong("transferredBytes", 0L),
                        speedBytesPerSec = t.optLong("speedBytesPerSec", 0L),
                        status = t.optString("status", "done"),
                        route = t.optString("route", "lan"),
                        timestampMs = t.optLong("timestampMs", 0L),
                        error = t.optString("error", "").ifEmpty { null }
                    )
                )
            }
        }
    }

    fun linkSendRemoteInput(
        addr: String,
        secretHex: String,
        kind: String,
        dx: Int = 0,
        dy: Int = 0,
        button: String = "",
        text: String = "",
        key: String = ""
    ): Boolean = runCatching {
        nativeLinkSendRemoteInput(addr, secretHex, kind, dx, dy, button, text, key)
    }.getOrDefault(false)

    fun linkCloseRemoteInput() {
        runCatching { nativeLinkCloseRemoteInput() }
    }

    suspend fun linkListRemoteDrives(addr: String, secretHex: String): LinkRemoteDrivesResult =
        withContext(Dispatchers.IO) {
            runCatching {
                val raw = nativeLinkListRemoteDrives(addr, secretHex)
                val obj = JSONObject(raw)
                val ok = obj.optBoolean("ok", false)
                if (!ok) {
                    return@runCatching LinkRemoteDrivesResult(
                        ok = false,
                        error = obj.optString("error", "Gagal memuat drive PC").ifEmpty { null }
                    )
                }
                val arr = obj.optJSONArray("drives") ?: JSONArray()
                val drives = buildList(arr.length()) {
                    for (i in 0 until arr.length()) {
                        val d = arr.getJSONObject(i)
                        val p = d.optString("path", "")
                        if (p.isNotBlank()) {
                            add(
                                RemoteDriveItem(
                                    name = d.optString("name", p),
                                    path = p,
                                    kind = d.optString("kind", "drive")
                                )
                            )
                        }
                    }
                }
                LinkRemoteDrivesResult(ok = true, drives = drives)
            }.getOrElse {
                LinkRemoteDrivesResult(ok = false, error = it.message ?: "Gagal memuat drive PC")
            }
        }

    suspend fun linkListRemoteDir(
        addr: String,
        secretHex: String,
        path: String
    ): LinkRemoteDirResult = withContext(Dispatchers.IO) {
        runCatching {
            val raw = nativeLinkListRemoteDir(addr, secretHex, path)
            val obj = JSONObject(raw)
            val ok = obj.optBoolean("ok", false)
            if (!ok) {
                return@runCatching LinkRemoteDirResult(
                    ok = false,
                    error = obj.optString("error", "Gagal membaca folder PC").ifEmpty { null }
                )
            }
            val arr = obj.optJSONArray("entries") ?: JSONArray()
            val entries = buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val e = arr.getJSONObject(i)
                    val p = e.optString("path", "")
                    if (p.isNotBlank()) {
                        add(
                            RemoteFsEntry(
                                name = e.optString("name", p),
                                path = p,
                                isDir = e.optBoolean("isDir", false),
                                sizeBytes = e.optLong("sizeBytes", 0L),
                                modifiedMs = e.optLong("modifiedMs", 0L),
                                isArchive = e.optBoolean("isArchive", false)
                            )
                        )
                    }
                }
            }
            LinkRemoteDirResult(ok = true, entries = entries)
        }.getOrElse {
            LinkRemoteDirResult(ok = false, error = it.message ?: "Gagal membaca folder PC")
        }
    }

    suspend fun linkDownloadRemoteFile(
        addr: String,
        secretHex: String,
        remotePath: String,
        destDir: String,
        isCancelled: () -> Boolean = { false },
        onProgress: ((Long, Long, String) -> Unit)? = null
    ): LinkDownloadResult = withContext(Dispatchers.IO) {
        runCatching {
            val req = JSONObject().apply {
                put("addr", addr)
                put("secretHex", secretHex)
                put("remotePath", remotePath)
                put("destDir", destDir)
            }
            val cb = object : ProgressCallback {
                override fun onProgress(current: Long, total: Long, currentFile: String) {
                    onProgress?.invoke(current, total, currentFile)
                }

                override fun isCancelled(): Boolean = isCancelled()
            }
            val raw = nativeLinkDownloadRemoteFile(req.toString(), cb)
            val obj = JSONObject(raw)
            LinkDownloadResult(
                ok = obj.optBoolean("ok", false),
                cancelled = obj.optBoolean("cancelled", false),
                savedPath = obj.optString("savedPath", "").ifEmpty { null },
                error = obj.optString("error", "").ifEmpty { null }
            )
        }.getOrElse {
            LinkDownloadResult(ok = false, error = it.message ?: "Gagal mengunduh file dari PC")
        }
    }

    suspend fun linkRemoteFsOp(
        addr: String,
        secretHex: String,
        op: String,
        path: String? = null,
        parentDir: String? = null,
        name: String? = null,
        newName: String? = null,
        paths: List<String>? = null,
        outputPath: String? = null,
        format: String? = null,
        mode: Int? = null,
        expiresInSecs: Long? = null,
        password: String? = null
    ): LinkRemoteFsOpResult = withContext(Dispatchers.IO) {
        runCatching {
            val req = JSONObject().apply {
                put("addr", addr)
                put("secretHex", secretHex)
                put("op", op)
                if (!path.isNullOrBlank()) put("path", path)
                if (!parentDir.isNullOrBlank()) put("parentDir", parentDir)
                if (!name.isNullOrBlank()) put("name", name)
                if (!newName.isNullOrBlank()) put("newName", newName)
                if (!paths.isNullOrEmpty()) {
                    put("paths", JSONArray().apply { paths.forEach { put(it) } })
                }
                if (!outputPath.isNullOrBlank()) put("outputPath", outputPath)
                if (!format.isNullOrBlank()) put("format", format)
                if (mode != null) put("mode", mode)
                if (expiresInSecs != null) put("expiresInSecs", expiresInSecs)
                if (!password.isNullOrEmpty()) put("password", password)
            }
            val raw = nativeLinkRemoteFsOp(req.toString())
            val obj = JSONObject(raw)
            LinkRemoteFsOpResult(
                ok = obj.optBoolean("ok", false),
                resultPath = obj.optString("resultPath", "").ifEmpty { null },
                message = obj.optString("message", "").ifEmpty { null },
                error = obj.optString("error", "").ifEmpty { null }
            )
        }.getOrElse {
            LinkRemoteFsOpResult(ok = false, error = it.message ?: "Operasi file PC gagal")
        }
    }

    // ---- v3.1.0 Seamless Phone Mode Toggle & Open on PC ----

    private fun parseDisplayModeSpec(raw: Any?): DisplayModeSpec? {
        val m = raw as? Map<*, *> ?: return null
        val width = (m["width"] as? Number)?.toInt() ?: return null
        val height = (m["height"] as? Number)?.toInt() ?: return null
        return DisplayModeSpec(
            width = width,
            height = height,
            refreshHz = (m["refreshHz"] as? Number)?.toInt() ?: 0,
            bitsPerPel = (m["bitsPerPel"] as? Number)?.toInt() ?: 32
        )
    }

    /**
     * Pure-Kotlin JSON parser for `nativeLinkGetDisplayMode` / `nativeLinkSetPhoneDisplayMode`.
     * Works identically on Android runtime and local JVM unit tests without Robolectric.
     */
    fun parseDisplayModeResultJson(raw: String): LinkDisplayModeResult {
        val map = SimpleJsonParser(raw.trim()).parseObjectOrNull()
            ?: return LinkDisplayModeResult(ok = false, error = "Invalid display mode response")
        val ok = (map["ok"] as? Boolean) ?: false
        val error = (map["error"] as? String)?.ifBlank { null }
        if (!ok) {
            return LinkDisplayModeResult(ok = false, error = error ?: "Failed to query display mode")
        }
        val statusMap = map["status"] as? Map<*, *>
            ?: return LinkDisplayModeResult(ok = false, error = "Missing display mode status")
        val status = DisplayModeStatus(
            supported = (statusMap["supported"] as? Boolean) ?: false,
            phoneMode = (statusMap["phoneMode"] as? Boolean) ?: false,
            current = parseDisplayModeSpec(statusMap["current"]),
            original = parseDisplayModeSpec(statusMap["original"]),
            presetWidth = (statusMap["presetWidth"] as? Number)?.toInt() ?: 1280,
            presetHeight = (statusMap["presetHeight"] as? Number)?.toInt() ?: 720,
            message = (statusMap["message"] as? String)?.ifBlank { null }
        )
        return LinkDisplayModeResult(ok = true, status = status)
    }

    /**
     * Pure-Kotlin JSON parser for `nativeLinkOpenFileOnPc`.
     * Works identically on Android runtime and local JVM unit tests without Robolectric.
     */
    fun parseOpenFileResultJson(raw: String): LinkOpenFileResult {
        val map = SimpleJsonParser(raw.trim()).parseObjectOrNull()
            ?: return LinkOpenFileResult(ok = false, error = "Invalid open file response")
        val ok = (map["ok"] as? Boolean) ?: false
        val error = (map["error"] as? String)?.ifBlank { null }
        if (!ok) {
            return LinkOpenFileResult(ok = false, error = error ?: "Failed to open file on PC")
        }
        return LinkOpenFileResult(
            ok = true,
            path = (map["path"] as? String)?.ifBlank { null },
            message = (map["message"] as? String)?.ifBlank { null }
        )
    }

    suspend fun linkGetDisplayMode(
        addr: String,
        secretHex: String
    ): LinkDisplayModeResult = withContext(Dispatchers.IO) {
        runCatching {
            parseDisplayModeResultJson(nativeLinkGetDisplayMode(addr, secretHex))
        }.getOrElse {
            LinkDisplayModeResult(ok = false, error = it.message ?: "Failed to get PC display mode")
        }
    }

    suspend fun linkSetPhoneDisplayMode(
        addr: String,
        secretHex: String,
        enabled: Boolean,
        width: Int = 1280,
        height: Int = 720,
        device: TouchDeviceInfo? = null
    ): LinkDisplayModeResult = withContext(Dispatchers.IO) {
        runCatching {
            val req = JSONObject().apply {
                put("addr", addr)
                put("secretHex", secretHex)
                put("enabled", enabled)
                put("width", width)
                put("height", height)
                if (device != null) {
                    put("device", JSONObject().apply {
                        put("width", device.width)
                        put("height", device.height)
                        put("tablet", device.tablet)
                    })
                }
            }
            parseDisplayModeResultJson(nativeLinkSetPhoneDisplayMode(req.toString()))
        }.getOrElse {
            LinkDisplayModeResult(ok = false, error = it.message ?: "Failed to switch PC display mode")
        }
    }

    suspend fun linkOpenFileOnPc(
        addr: String,
        secretHex: String,
        path: String
    ): LinkOpenFileResult = withContext(Dispatchers.IO) {
        runCatching {
            val req = JSONObject().apply {
                put("addr", addr)
                put("secretHex", secretHex)
                put("path", path)
            }
            parseOpenFileResultJson(nativeLinkOpenFileOnPc(req.toString()))
        }.getOrElse {
            LinkOpenFileResult(ok = false, error = it.message ?: "Failed to open file on PC")
        }
    }

    /**
     * Pure-Kotlin JSON parser for `nativeLinkPowerAction`.
     * Works identically on Android runtime and local JVM unit tests without Robolectric.
     */
    fun parsePowerActionResultJson(raw: String): LinkPowerActionResult {
        val map = SimpleJsonParser(raw.trim()).parseObjectOrNull()
            ?: return LinkPowerActionResult(ok = false, error = "Invalid power action response")
        val ok = (map["ok"] as? Boolean) ?: false
        val error = (map["error"] as? String)?.ifBlank { null }
        if (!ok) {
            return LinkPowerActionResult(
                ok = false,
                action = (map["action"] as? String).orEmpty(),
                message = (map["message"] as? String).orEmpty(),
                error = error ?: "Failed to execute PC power action"
            )
        }
        return LinkPowerActionResult(
            ok = true,
            action = (map["action"] as? String).orEmpty(),
            message = (map["message"] as? String).orEmpty()
        )
    }

    suspend fun linkPowerAction(
        addr: String,
        secretHex: String,
        action: String
    ): LinkPowerActionResult = withContext(Dispatchers.IO) {
        runCatching {
            val req = JSONObject().apply {
                put("addr", addr)
                put("secretHex", secretHex)
                put("action", action)
            }
            parsePowerActionResultJson(nativeLinkPowerAction(req.toString()))
        }.getOrElse {
            LinkPowerActionResult(ok = false, error = it.message ?: "Failed to execute PC power action")
        }
    }

    // ---- Universal Office & Markdown Document Reader (v2.7.0) ----

    /**
     * Pure-Kotlin JSON parser for `nativeParseDocument` / `nativeParseArchiveDocument` payloads.
     * Works identically on Android runtime and local JVM unit tests without Robolectric.
     */
    fun parseDocumentJson(raw: String): DocumentContent {
        val map = SimpleJsonParser(raw.trim()).parseObjectOrNull()
            ?: return DocumentContent(ok = false, error = "Invalid document response")

        val ok = (map["ok"] as? Boolean) ?: false
        val error = (map["error"] as? String)?.ifBlank { null }
        if (!ok) {
            return DocumentContent(
                ok = false,
                error = error ?: "Failed to parse document"
            )
        }

        val kind = (map["kind"] as? String).orEmpty()
        val title = (map["title"] as? String).orEmpty()
        val text = map["text"] as? String

        val blocks = (map["blocks"] as? List<*>)?.mapNotNull { item ->
            val b = item as? Map<*, *> ?: return@mapNotNull null
            val bKind = (b["kind"] as? String).orEmpty()
            val bText = b["text"] as? String
            val bRows = parseStringMatrix(b["rows"])
            DocBlock(kind = bKind, text = bText, rows = bRows)
        }.orEmpty()

        val sheets = (map["sheets"] as? List<*>)?.mapNotNull { item ->
            val s = item as? Map<*, *> ?: return@mapNotNull null
            val name = (s["name"] as? String).orEmpty()
            val rows = parseStringMatrix(s["rows"])
            val totalRows = (s["totalRows"] as? Number)?.toInt() ?: rows.size
            val truncated = (s["truncated"] as? Boolean) ?: false
            DocSheet(name = name, rows = rows, totalRows = totalRows, truncated = truncated)
        }.orEmpty()

        val slides = (map["slides"] as? List<*>)?.mapNotNull { item ->
            val sl = item as? Map<*, *> ?: return@mapNotNull null
            val number = (sl["number"] as? Number)?.toInt() ?: 0
            val slTitle = (sl["title"] as? String).orEmpty()
            val lines = (sl["lines"] as? List<*>)?.mapNotNull { it?.toString() }.orEmpty()
            DocSlide(number = number, title = slTitle, lines = lines)
        }.orEmpty()

        return DocumentContent(
            ok = true,
            kind = kind,
            title = title,
            blocks = blocks,
            sheets = sheets,
            slides = slides,
            text = text,
            error = error
        )
    }

    private fun parseStringMatrix(raw: Any?): List<List<String>> {
        val outer = raw as? List<*> ?: return emptyList()
        return outer.mapNotNull { row ->
            val cells = row as? List<*> ?: return@mapNotNull null
            cells.map { it?.toString().orEmpty() }
        }
    }

    suspend fun parseDocument(path: String): DocumentContent = withContext(Dispatchers.IO) {
        runCatching {
            parseDocumentJson(nativeParseDocument(path))
        }.getOrElse {
            DocumentContent(ok = false, error = it.message ?: "Failed to parse document")
        }
    }

    suspend fun parseArchiveDocument(
        archivePath: String,
        entryPath: String,
        password: String? = null
    ): DocumentContent = withContext(Dispatchers.IO) {
        runCatching {
            parseDocumentJson(
                nativeParseArchiveDocument(archivePath, entryPath, password?.ifEmpty { null })
            )
        }.getOrElse {
            DocumentContent(ok = false, error = it.message ?: "Failed to parse archive document")
        }
    }
}
