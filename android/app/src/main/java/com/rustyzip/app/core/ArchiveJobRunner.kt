package com.rustyzip.app.core

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

sealed interface ArchiveJobState {
    data object Idle : ArchiveJobState
    data class Running(
        val title: String,
        val current: Long,
        val total: Long,
        val currentFile: String,
        val minimized: Boolean = false
    ) : ArchiveJobState {
        val percent: Int
            get() = if (total > 0L) ((current * 100L) / total).coerceIn(0L, 100L).toInt() else -1
    }

    data class Completed(
        val title: String,
        val message: String,
        val outputFile: File? = null,
        val originalSize: Long = 0L,
        val outputSize: Long = 0L,
        val isCompress: Boolean = true,
        val extraNote: String? = null,
        val dedupSavedBytes: Long = 0L
    ) : ArchiveJobState

    data class Cancelled(val message: String = "Dibatalkan oleh pengguna") : ArchiveJobState
    data class Failed(val error: String) : ArchiveJobState
}

data class BatchExtractResult(
    val succeededCount: Int,
    val failedCount: Int,
    val totalFilesExtracted: Int,
    val cancelled: Boolean = false
)

data class BatchCompressPack(
    val archiveName: String,
    val inputPaths: List<String>
)

data class BatchCompressResult(
    val succeededCount: Int,
    val failedCount: Int,
    val createdFiles: List<File>,
    val totalOriginalBytes: Long,
    val totalOutputBytes: Long,
    val cancelled: Boolean = false,
    val totalDedupSavedBytes: Long = 0L
)

/**
 * Unified deep module for running long-running compress/extract jobs with
 * Foreground Service notification, WakeLock, live [StateFlow] progress,
 * Background minimize mode, and cancellation.
 */
interface ArchiveJobRunner {
    val state: StateFlow<ArchiveJobState>

    suspend fun runCompress(
        context: Context?,
        title: String,
        inputPaths: List<String>,
        outputPath: String,
        format: String,
        mode: CompressionMode,
        password: String? = null
    ): CompressResult

    suspend fun runExtractAll(
        context: Context?,
        title: String,
        archivePath: String,
        destDir: String,
        password: String? = null
    ): ExtractResult

    suspend fun runCompressPro(
        context: Context?,
        title: String,
        inputPaths: List<String>,
        outputPath: String,
        format: String,
        mode: CompressionMode,
        password: String? = null,
        splitSizeBytes: Long = 0L,
        recoveryPercent: Int = 0,
        autoVerify: Boolean = true,
        deleteSourceAfterVerified: Boolean = false,
        stripExifMetadata: Boolean = false,
        optimizePngLossless: Boolean = false,
        shredSourceAfterVerified: Boolean = false
    ): CompressResult

    suspend fun runExtractAllPro(
        context: Context?,
        title: String,
        archivePath: String,
        destDir: String,
        password: String? = null,
        autoHeal: Boolean = true,
        overwrite: Boolean = false
    ): ExtractResult

    suspend fun runBatchExtract(
        context: Context?,
        archives: List<File>,
        destDir: File,
        smartExtract: Boolean = true,
        autoHeal: Boolean = true,
        overwrite: Boolean = false
    ): BatchExtractResult

    suspend fun runBatchCompressPro(
        context: Context?,
        packs: List<BatchCompressPack>,
        destDir: File,
        format: String,
        mode: CompressionMode,
        password: String? = null,
        splitSizeBytes: Long = 0L,
        autoSubfolderOnSplit: Boolean = true,
        recoveryPercent: Int = 0,
        autoVerify: Boolean = true,
        deleteSourceAfterVerified: Boolean = false,
        stripExifMetadata: Boolean = false,
        optimizePngLossless: Boolean = false,
        shredSourceAfterVerified: Boolean = false
    ): BatchCompressResult

    fun minimizeToBackground()
    fun restoreDialog()
    fun cancelCurrentJob()
    fun clearState()
}

class DefaultArchiveJobRunner(
    private val engine: ArchiveEngine = JniArchiveEngine
) : ArchiveJobRunner {

    private val _state = MutableStateFlow<ArchiveJobState>(ArchiveJobState.Idle)
    override val state: StateFlow<ArchiveJobState> = _state.asStateFlow()

    private val cancelRequested = AtomicBoolean(false)
    private val minimizedFlag = AtomicBoolean(false)

    private fun totalInputBytes(paths: List<String>): Long {
        var total = 0L
        paths.forEach { p ->
            val f = File(p)
            if (f.isFile) {
                total += f.length()
            } else if (f.isDirectory) {
                f.walkTopDown().filter { it.isFile }.forEach { total += it.length() }
            }
        }
        return total
    }

    override suspend fun runCompress(
        context: Context?,
        title: String,
        inputPaths: List<String>,
        outputPath: String,
        format: String,
        mode: CompressionMode,
        password: String?
    ): CompressResult {
        cancelRequested.set(false)
        minimizedFlag.set(false)
        val origBytes = totalInputBytes(inputPaths)
        val outFile = File(outputPath)

        _state.value = ArchiveJobState.Running(title, 0, inputPaths.size.toLong(), outFile.name, minimized = false)
        context?.let { ArchiveForegroundService.startOrUpdate(it, title, 0, inputPaths.size.toLong(), outFile.name) }

        val res = engine.compress(
            inputPaths = inputPaths,
            outputPath = outputPath,
            format = format,
            mode = mode,
            password = password,
            isCancelled = { cancelRequested.get() }
        ) { cur, tot, name ->
            _state.value = ArchiveJobState.Running(title, cur, tot, name, minimized = minimizedFlag.get())
            context?.let { ArchiveForegroundService.startOrUpdate(it, title, cur, tot, name) }
        }

        if (res.ok) {
            val summary = "${outFile.name} (${Formatters.formatSize(res.outputSize)})"
            context?.let {
                StorageModule.scanMediaFiles(it, listOf(outFile.absolutePath))
                ArchiveForegroundService.notifyComplete(
                    it,
                    title = "Kompresi Selesai",
                    message = summary,
                    openArchivePath = outFile.absolutePath
                )
            }
            _state.value = ArchiveJobState.Completed(
                title = "Kompresi Selesai",
                message = summary,
                outputFile = outFile,
                originalSize = origBytes,
                outputSize = res.outputSize,
                isCompress = true
            )
        } else {
            context?.let { ArchiveForegroundService.stop(it) }
            _state.value = if (res.cancelled || cancelRequested.get()) {
                ArchiveJobState.Cancelled()
            } else {
                ArchiveJobState.Failed(res.error ?: "Gagal mengompres file")
            }
        }
        return res
    }

    override suspend fun runExtractAll(
        context: Context?,
        title: String,
        archivePath: String,
        destDir: String,
        password: String?
    ): ExtractResult {
        cancelRequested.set(false)
        minimizedFlag.set(false)
        val archiveFile = File(archivePath)
        val origBytes = archiveFile.length()

        _state.value = ArchiveJobState.Running(title, 0, 0, archiveFile.name, minimized = false)
        context?.let { ArchiveForegroundService.startOrUpdate(it, title, 0, 0, archiveFile.name) }

        val res = engine.extractAll(
            archivePath = archivePath,
            destDir = destDir,
            password = password,
            isCancelled = { cancelRequested.get() }
        ) { cur, tot, name ->
            _state.value = ArchiveJobState.Running(title, cur, tot, name, minimized = minimizedFlag.get())
            context?.let { ArchiveForegroundService.startOrUpdate(it, title, cur, tot, name) }
        }

        if (res.ok) {
            val dest = File(destDir)
            val extractedSize = CacheManager.calculateDirSize(dest)
            val summary = "Berhasil ekstrak ${res.extractedCount} file ke ${dest.name}"
            context?.let {
                val mediaPaths = dest.walkTopDown().filter { f -> f.isFile }.take(50).map { f -> f.absolutePath }.toList()
                StorageModule.scanMediaFiles(it, mediaPaths)
                ArchiveForegroundService.notifyComplete(
                    it,
                    title = "Ekstraksi Selesai",
                    message = summary,
                    openArchivePath = null
                )
            }
            _state.value = ArchiveJobState.Completed(
                title = "Ekstraksi Selesai",
                message = summary,
                outputFile = dest,
                originalSize = origBytes,
                outputSize = extractedSize,
                isCompress = false
            )
        } else {
            context?.let { ArchiveForegroundService.stop(it) }
            _state.value = if (res.cancelled || cancelRequested.get()) {
                ArchiveJobState.Cancelled()
            } else {
                ArchiveJobState.Failed(res.error ?: "Gagal mengekstrak arsip")
            }
        }
        return res
    }

    private fun shouldProcessMediaFile(
        file: File,
        stripExifMetadata: Boolean,
        optimizePngLossless: Boolean
    ): Boolean {
        if (!file.isFile) return false
        val ext = file.extension.lowercase(Locale.ROOT)
        val isJpg = ext == "jpg" || ext == "jpeg"
        val isPng = ext == "png"
        return (stripExifMetadata && (isJpg || isPng)) || (optimizePngLossless && isPng)
    }

    private suspend fun stageOptimizedMediaIfNeeded(
        context: Context?,
        inputPaths: List<String>,
        stripExifMetadata: Boolean,
        optimizePngLossless: Boolean,
        onStageFile: (String) -> Unit
    ): Pair<File?, List<String>> {
        if (!stripExifMetadata && !optimizePngLossless) return null to inputPaths

        var stageDir: File? = null
        fun ensureStageDir(): File {
            return stageDir ?: run {
                val base = context?.cacheDir ?: File(System.getProperty("java.io.tmpdir") ?: ".")
                File(base, "rz_media_opt_${System.nanoTime()}").apply { mkdirs() }.also { stageDir = it }
            }
        }

        val resolvedPaths = mutableListOf<String>()
        val usedTopNames = mutableSetOf<String>()

        inputPaths.forEachIndexed { idx, rawPath ->
            if (cancelRequested.get()) {
                resolvedPaths.add(rawPath)
                return@forEachIndexed
            }
            val src = File(rawPath)
            when {
                src.isFile && shouldProcessMediaFile(src, stripExifMetadata, optimizePngLossless) -> {
                    onStageFile(src.name)
                    val root = ensureStageDir()
                    val outFile = if (usedTopNames.add(src.name)) {
                        File(root, src.name)
                    } else {
                        File(File(root, "f_$idx").apply { mkdirs() }, src.name)
                    }
                    val opt = engine.optimizeAndStripMedia(
                        inputPath = src.absolutePath,
                        outputPath = outFile.absolutePath,
                        stripExif = stripExifMetadata,
                        optimizePng = optimizePngLossless
                    )
                    if (opt.ok && outFile.exists()) {
                        resolvedPaths.add(outFile.absolutePath)
                    } else {
                        resolvedPaths.add(rawPath)
                    }
                }
                src.isDirectory -> {
                    val hasMatchingMedia = src.walkTopDown().any {
                        shouldProcessMediaFile(it, stripExifMetadata, optimizePngLossless)
                    }
                    if (!hasMatchingMedia) {
                        resolvedPaths.add(rawPath)
                    } else {
                        val root = ensureStageDir()
                        val stagedSubDir = if (usedTopNames.add(src.name)) {
                            File(root, src.name)
                        } else {
                            File(File(root, "d_$idx").apply { mkdirs() }, src.name)
                        }
                        stagedSubDir.mkdirs()
                        src.walkTopDown().forEach { child ->
                            if (cancelRequested.get()) return@forEach
                            val rel = child.relativeTo(src).path
                            if (rel.isEmpty()) return@forEach
                            val target = File(stagedSubDir, rel)
                            if (child.isDirectory) {
                                target.mkdirs()
                            } else if (shouldProcessMediaFile(child, stripExifMetadata, optimizePngLossless)) {
                                onStageFile(child.name)
                                target.parentFile?.mkdirs()
                                val opt = engine.optimizeAndStripMedia(
                                    inputPath = child.absolutePath,
                                    outputPath = target.absolutePath,
                                    stripExif = stripExifMetadata,
                                    optimizePng = optimizePngLossless
                                )
                                if (!opt.ok || !target.exists()) {
                                    child.copyTo(target, overwrite = true)
                                }
                            } else {
                                target.parentFile?.mkdirs()
                                child.copyTo(target, overwrite = true)
                            }
                        }
                        resolvedPaths.add(stagedSubDir.absolutePath)
                    }
                }
                else -> resolvedPaths.add(rawPath)
            }
        }

        return stageDir to resolvedPaths
    }

    override suspend fun runCompressPro(
        context: Context?,
        title: String,
        inputPaths: List<String>,
        outputPath: String,
        format: String,
        mode: CompressionMode,
        password: String?,
        splitSizeBytes: Long,
        recoveryPercent: Int,
        autoVerify: Boolean,
        deleteSourceAfterVerified: Boolean,
        stripExifMetadata: Boolean,
        optimizePngLossless: Boolean,
        shredSourceAfterVerified: Boolean
    ): CompressResult {
        cancelRequested.set(false)
        minimizedFlag.set(false)
        val origBytes = totalInputBytes(inputPaths)
        val outFile = File(outputPath)
        outFile.parentFile?.mkdirs()

        _state.value = ArchiveJobState.Running(title, 0, inputPaths.size.toLong(), outFile.name, minimized = false)
        context?.let { ArchiveForegroundService.startOrUpdate(it, title, 0, inputPaths.size.toLong(), outFile.name) }

        var stageDir: File? = null
        val res = try {
            val (dir, effectiveInputs) = stageOptimizedMediaIfNeeded(
                context = context,
                inputPaths = inputPaths,
                stripExifMetadata = stripExifMetadata,
                optimizePngLossless = optimizePngLossless
            ) { name ->
                val label = "Optimasi media: $name"
                _state.value = ArchiveJobState.Running(title, 0, inputPaths.size.toLong(), label, minimized = minimizedFlag.get())
                context?.let { ArchiveForegroundService.startOrUpdate(it, title, 0, inputPaths.size.toLong(), label) }
            }
            stageDir = dir

            engine.compressPro(
                inputPaths = effectiveInputs,
                outputPath = outputPath,
                format = format,
                mode = mode,
                password = password,
                splitSizeBytes = splitSizeBytes,
                recoveryPercent = recoveryPercent,
                autoVerify = autoVerify,
                isCancelled = { cancelRequested.get() }
            ) { cur, tot, name ->
                _state.value = ArchiveJobState.Running(title, cur, tot, name, minimized = minimizedFlag.get())
                context?.let { ArchiveForegroundService.startOrUpdate(it, title, cur, tot, name) }
            }
        } finally {
            stageDir?.deleteRecursively()
        }

        if (res.ok) {
            val actualOut = res.outputPath?.let { File(it) } ?: outFile
            var deletedSources = 0
            if (deleteSourceAfterVerified && res.verified && !res.cancelled) {
                deletedSources = if (shredSourceAfterVerified) {
                    engine.shredFiles(inputPaths).shreddedCount
                } else {
                    StorageModule.deleteFiles(inputPaths.map { File(it) })
                }
                context?.let { StorageModule.scanMediaFiles(it, inputPaths) }
            }

            val notes = buildList {
                if (res.verified) add("Terverifikasi ✓")
                if (res.splitCount > 1) add("${res.splitCount} part")
                if (!res.recoveryPath.isNullOrBlank()) add("Recovery ✓")
                if (deletedSources > 0) {
                    add(
                        if (shredSourceAfterVerified) "$deletedSources file asli di-shred"
                        else "$deletedSources file asli dihapus"
                    )
                }
            }
            val extraNote = notes.takeIf { it.isNotEmpty() }?.joinToString(" • ")
            val summary = "${actualOut.name} (${Formatters.formatSize(res.outputSize)})"

            context?.let {
                val scanTargets = StorageModule.findSplitParts(actualOut).map { f -> f.absolutePath }
                StorageModule.scanMediaFiles(it, scanTargets)
                ArchiveForegroundService.notifyComplete(
                    it,
                    title = "Kompresi Selesai",
                    message = if (extraNote != null) "$summary • $extraNote" else summary,
                    openArchivePath = actualOut.absolutePath
                )
            }
            _state.value = ArchiveJobState.Completed(
                title = "Kompresi Selesai",
                message = summary,
                outputFile = actualOut,
                originalSize = origBytes,
                outputSize = res.outputSize,
                isCompress = true,
                extraNote = extraNote,
                dedupSavedBytes = res.dedupSavedBytes
            )
        } else {
            context?.let { ArchiveForegroundService.stop(it) }
            _state.value = if (res.cancelled || cancelRequested.get()) {
                ArchiveJobState.Cancelled()
            } else {
                ArchiveJobState.Failed(res.error ?: "Gagal mengompres file")
            }
        }
        return res
    }

    override suspend fun runExtractAllPro(
        context: Context?,
        title: String,
        archivePath: String,
        destDir: String,
        password: String?,
        autoHeal: Boolean,
        overwrite: Boolean
    ): ExtractResult {
        cancelRequested.set(false)
        minimizedFlag.set(false)
        val archiveFile = File(archivePath)
        val origBytes = archiveFile.length()

        _state.value = ArchiveJobState.Running(title, 0, 0, archiveFile.name, minimized = false)
        context?.let { ArchiveForegroundService.startOrUpdate(it, title, 0, 0, archiveFile.name) }

        val res = engine.extractAllPro(
            archivePath = archivePath,
            destDir = destDir,
            password = password,
            autoHeal = autoHeal,
            overwrite = overwrite,
            isCancelled = { cancelRequested.get() }
        ) { cur, tot, name ->
            _state.value = ArchiveJobState.Running(title, cur, tot, name, minimized = minimizedFlag.get())
            context?.let { ArchiveForegroundService.startOrUpdate(it, title, cur, tot, name) }
        }

        if (res.ok) {
            val dest = File(destDir)
            val extractedSize = CacheManager.calculateDirSize(dest)
            val summary = "Berhasil ekstrak ${res.extractedCount} file ke ${dest.name}"
            val extraNote = if (res.healed) (res.healMessage ?: "Arsip diperbaiki otomatis ✓") else null
            context?.let {
                val mediaPaths = dest.walkTopDown().filter { f -> f.isFile }.take(50).map { f -> f.absolutePath }.toList()
                StorageModule.scanMediaFiles(it, mediaPaths)
                ArchiveForegroundService.notifyComplete(
                    it,
                    title = "Ekstraksi Selesai",
                    message = if (extraNote != null) "$summary • $extraNote" else summary,
                    openArchivePath = null
                )
            }
            _state.value = ArchiveJobState.Completed(
                title = "Ekstraksi Selesai",
                message = summary,
                outputFile = dest,
                originalSize = origBytes,
                outputSize = extractedSize,
                isCompress = false,
                extraNote = extraNote
            )
        } else {
            context?.let { ArchiveForegroundService.stop(it) }
            _state.value = if (res.cancelled || cancelRequested.get()) {
                ArchiveJobState.Cancelled()
            } else {
                ArchiveJobState.Failed(res.error ?: "Gagal mengekstrak arsip")
            }
        }
        return res
    }

    override suspend fun runBatchExtract(
        context: Context?,
        archives: List<File>,
        destDir: File,
        smartExtract: Boolean,
        autoHeal: Boolean,
        overwrite: Boolean
    ): BatchExtractResult {
        cancelRequested.set(false)
        minimizedFlag.set(false)
        val totalArchives = archives.size
        var succeeded = 0
        var failed = 0
        var totalFilesExtracted = 0
        var healedCount = 0

        for ((idx, archive) in archives.withIndex()) {
            if (cancelRequested.get()) {
                context?.let { ArchiveForegroundService.stop(it) }
                _state.value = ArchiveJobState.Cancelled()
                return BatchExtractResult(succeeded, failed, totalFilesExtracted, cancelled = true)
            }

            val batchTitle = "Ekstrak ${idx + 1}/$totalArchives: ${archive.name}"
            _state.value = ArchiveJobState.Running(
                title = batchTitle,
                current = idx.toLong(),
                total = totalArchives.toLong(),
                currentFile = archive.name,
                minimized = minimizedFlag.get()
            )
            context?.let {
                ArchiveForegroundService.startOrUpdate(it, batchTitle, idx.toLong(), totalArchives.toLong(), archive.name)
            }

            val targetDir = if (smartExtract) {
                val listed = engine.listArchive(archive.absolutePath, null)
                if (listed.ok) {
                    StorageModule.smartExtractTargetDir(archive, listed.entries, destDir)
                } else {
                    File(destDir, ArchiveFormat.stripArchiveExtension(archive.name))
                }
            } else {
                File(destDir, ArchiveFormat.stripArchiveExtension(archive.name))
            }

            val res = engine.extractAllPro(
                archivePath = archive.absolutePath,
                destDir = targetDir.absolutePath,
                password = null,
                autoHeal = autoHeal,
                overwrite = overwrite,
                isCancelled = { cancelRequested.get() }
            ) { cur, tot, name ->
                val curFileLabel = if (tot > 0L) "$name ($cur/$tot)" else name
                _state.value = ArchiveJobState.Running(
                    title = batchTitle,
                    current = idx.toLong(),
                    total = totalArchives.toLong(),
                    currentFile = curFileLabel,
                    minimized = minimizedFlag.get()
                )
                context?.let {
                    ArchiveForegroundService.startOrUpdate(it, batchTitle, idx.toLong(), totalArchives.toLong(), curFileLabel)
                }
            }

            if (res.cancelled || cancelRequested.get()) {
                context?.let { ArchiveForegroundService.stop(it) }
                _state.value = ArchiveJobState.Cancelled()
                return BatchExtractResult(succeeded, failed, totalFilesExtracted, cancelled = true)
            }
            if (res.ok) {
                succeeded++
                totalFilesExtracted += res.extractedCount
                if (res.healed) healedCount++
            } else {
                failed++
            }
        }

        val summary = buildString {
            append("$succeeded/$totalArchives arsip diekstrak ($totalFilesExtracted file)")
            if (failed > 0) append(" • $failed gagal")
        }
        val extraNote = if (healedCount > 0) "$healedCount arsip diperbaiki otomatis ✓" else null
        context?.let {
            ArchiveForegroundService.notifyComplete(
                it,
                title = "Batch Ekstraksi Selesai",
                message = summary,
                openArchivePath = null
            )
        }
        _state.value = ArchiveJobState.Completed(
            title = "Batch Ekstraksi Selesai",
            message = summary,
            outputFile = destDir,
            originalSize = 0L,
            outputSize = 0L,
            isCompress = false,
            extraNote = extraNote
        )
        return BatchExtractResult(succeeded, failed, totalFilesExtracted, cancelled = false)
    }

    override suspend fun runBatchCompressPro(
        context: Context?,
        packs: List<BatchCompressPack>,
        destDir: File,
        format: String,
        mode: CompressionMode,
        password: String?,
        splitSizeBytes: Long,
        autoSubfolderOnSplit: Boolean,
        recoveryPercent: Int,
        autoVerify: Boolean,
        deleteSourceAfterVerified: Boolean,
        stripExifMetadata: Boolean,
        optimizePngLossless: Boolean,
        shredSourceAfterVerified: Boolean
    ): BatchCompressResult {
        cancelRequested.set(false)
        minimizedFlag.set(false)
        val nonEmptyPacks = packs.filter { it.inputPaths.isNotEmpty() }
        val totalPacks = nonEmptyPacks.size
        var succeeded = 0
        var failed = 0
        var totalOrigBytes = 0L
        var totalOutBytes = 0L
        var totalDedupSavedBytes = 0L
        var deletedSourcesTotal = 0
        val createdFiles = mutableListOf<File>()
        val scanTargets = mutableListOf<String>()

        for ((idx, pack) in nonEmptyPacks.withIndex()) {
            if (cancelRequested.get()) {
                context?.let { ArchiveForegroundService.stop(it) }
                _state.value = ArchiveJobState.Cancelled()
                return BatchCompressResult(
                    succeededCount = succeeded,
                    failedCount = failed,
                    createdFiles = createdFiles,
                    totalOriginalBytes = totalOrigBytes,
                    totalOutputBytes = totalOutBytes,
                    cancelled = true
                )
            }

            val cleanName = pack.archiveName.trim().ifEmpty { "Paket_${idx + 1}" }
            val targetParent = if (splitSizeBytes > 0L && autoSubfolderOnSplit) {
                File(destDir, cleanName).apply { mkdirs() }
            } else {
                destDir.apply { mkdirs() }
            }
            val outFile = StorageModule.uniqueTarget(targetParent, "$cleanName.$format")
            val packOrigBytes = totalInputBytes(pack.inputPaths)

            val batchTitle = "Kompres ${idx + 1}/$totalPacks: ${outFile.name}"
            _state.value = ArchiveJobState.Running(
                title = batchTitle,
                current = idx.toLong(),
                total = totalPacks.toLong(),
                currentFile = outFile.name,
                minimized = minimizedFlag.get()
            )
            context?.let {
                ArchiveForegroundService.startOrUpdate(it, batchTitle, idx.toLong(), totalPacks.toLong(), outFile.name)
            }

            val engineFormat = if (format.equals("apks", ignoreCase = true)) "zip" else format
            var stageDir: File? = null
            val res = try {
                val (dir, effectiveInputs) = stageOptimizedMediaIfNeeded(
                    context = context,
                    inputPaths = pack.inputPaths,
                    stripExifMetadata = stripExifMetadata,
                    optimizePngLossless = optimizePngLossless
                ) { name ->
                    val label = "Optimasi media: $name"
                    _state.value = ArchiveJobState.Running(
                        title = batchTitle,
                        current = idx.toLong(),
                        total = totalPacks.toLong(),
                        currentFile = label,
                        minimized = minimizedFlag.get()
                    )
                    context?.let {
                        ArchiveForegroundService.startOrUpdate(it, batchTitle, idx.toLong(), totalPacks.toLong(), label)
                    }
                }
                stageDir = dir

                engine.compressPro(
                    inputPaths = effectiveInputs,
                    outputPath = outFile.absolutePath,
                    format = engineFormat,
                    mode = mode,
                    password = password,
                    splitSizeBytes = splitSizeBytes,
                    recoveryPercent = recoveryPercent,
                    autoVerify = autoVerify,
                    isCancelled = { cancelRequested.get() }
                ) { cur, tot, name ->
                    val curFileLabel = if (tot > 0L) "$name ($cur/$tot)" else name
                    _state.value = ArchiveJobState.Running(
                        title = batchTitle,
                        current = idx.toLong(),
                        total = totalPacks.toLong(),
                        currentFile = curFileLabel,
                        minimized = minimizedFlag.get()
                    )
                    context?.let {
                        ArchiveForegroundService.startOrUpdate(it, batchTitle, idx.toLong(), totalPacks.toLong(), curFileLabel)
                    }
                }
            } finally {
                stageDir?.deleteRecursively()
            }

            if (res.cancelled || cancelRequested.get()) {
                context?.let { ArchiveForegroundService.stop(it) }
                _state.value = ArchiveJobState.Cancelled()
                return BatchCompressResult(
                    succeededCount = succeeded,
                    failedCount = failed,
                    createdFiles = createdFiles,
                    totalOriginalBytes = totalOrigBytes,
                    totalOutputBytes = totalOutBytes,
                    cancelled = true
                )
            }

            if (res.ok) {
                succeeded++
                val actualOut = res.outputPath?.let { File(it) } ?: outFile
                createdFiles.add(actualOut)
                totalOrigBytes += packOrigBytes
                totalOutBytes += res.outputSize
                totalDedupSavedBytes += res.dedupSavedBytes
                if (deleteSourceAfterVerified && res.verified && !res.cancelled) {
                    deletedSourcesTotal += if (shredSourceAfterVerified) {
                        engine.shredFiles(pack.inputPaths).shreddedCount
                    } else {
                        StorageModule.deleteFiles(pack.inputPaths.map { File(it) })
                    }
                    context?.let { StorageModule.scanMediaFiles(it, pack.inputPaths) }
                }
                scanTargets.addAll(StorageModule.findSplitParts(actualOut).map { f -> f.absolutePath })
            } else {
                failed++
            }
        }

        val summary = buildString {
            append("$succeeded/$totalPacks paket dikompres (${Formatters.formatSize(totalOutBytes)})")
            if (failed > 0) append(" • $failed gagal")
        }
        val extraNote = if (deletedSourcesTotal > 0) {
            if (shredSourceAfterVerified) "$deletedSourcesTotal file asli di-shred"
            else "$deletedSourcesTotal file asli dihapus"
        } else null
        context?.let {
            if (scanTargets.isNotEmpty()) {
                StorageModule.scanMediaFiles(it, scanTargets)
            }
            ArchiveForegroundService.notifyComplete(
                it,
                title = "Batch Kompresi Selesai",
                message = if (extraNote != null) "$summary • $extraNote" else summary,
                openArchivePath = createdFiles.singleOrNull()?.absolutePath
            )
        }
        _state.value = ArchiveJobState.Completed(
            title = "Batch Kompresi Selesai",
            message = summary,
            outputFile = createdFiles.singleOrNull() ?: destDir,
            originalSize = totalOrigBytes,
            outputSize = totalOutBytes,
            isCompress = true,
            extraNote = extraNote,
            dedupSavedBytes = totalDedupSavedBytes
        )
        return BatchCompressResult(
            succeededCount = succeeded,
            failedCount = failed,
            createdFiles = createdFiles,
            totalOriginalBytes = totalOrigBytes,
            totalOutputBytes = totalOutBytes,
            cancelled = false,
            totalDedupSavedBytes = totalDedupSavedBytes
        )
    }

    override fun minimizeToBackground() {
        minimizedFlag.set(true)
        val cur = _state.value
        if (cur is ArchiveJobState.Running) {
            _state.value = cur.copy(minimized = true)
        }
    }

    override fun restoreDialog() {
        minimizedFlag.set(false)
        val cur = _state.value
        if (cur is ArchiveJobState.Running) {
            _state.value = cur.copy(minimized = false)
        }
    }

    override fun cancelCurrentJob() {
        cancelRequested.set(true)
    }

    override fun clearState() {
        minimizedFlag.set(false)
        _state.value = ArchiveJobState.Idle
    }
}

/**
 * Shared singleton job runner used by MainActivity, QuickZipActivity, and ArchiveForegroundService.
 */
object AppArchiveJobRunner : ArchiveJobRunner by DefaultArchiveJobRunner(JniArchiveEngine)
