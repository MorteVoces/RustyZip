package com.rpr.rustyphonerar.core

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

sealed interface ArchiveJobState {
    data object Idle : ArchiveJobState
    data class Running(
        val title: String,
        val current: Long,
        val total: Long,
        val currentFile: String
    ) : ArchiveJobState

    data class Completed(
        val title: String,
        val message: String,
        val outputFile: File? = null,
        val outputSize: Long = 0L
    ) : ArchiveJobState

    data class Cancelled(val message: String = "Dibatalkan oleh pengguna") : ArchiveJobState
    data class Failed(val error: String) : ArchiveJobState
}

/**
 * Unified deep module for running long-running compress/extract jobs with
 * Foreground Service notification, live [StateFlow] progress, and cancellation.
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

    fun cancelCurrentJob()
    fun clearState()
}

class DefaultArchiveJobRunner(
    private val engine: ArchiveEngine = JniArchiveEngine
) : ArchiveJobRunner {

    private val _state = MutableStateFlow<ArchiveJobState>(ArchiveJobState.Idle)
    override val state: StateFlow<ArchiveJobState> = _state.asStateFlow()

    private val cancelRequested = AtomicBoolean(false)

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
        _state.value = ArchiveJobState.Running(title, 0, inputPaths.size.toLong(), File(outputPath).name)
        context?.let { ArchiveForegroundService.startOrUpdate(it, title, 0, inputPaths.size.toLong(), File(outputPath).name) }

        val res = engine.compress(
            inputPaths = inputPaths,
            outputPath = outputPath,
            format = format,
            mode = mode,
            password = password,
            isCancelled = { cancelRequested.get() }
        ) { cur, tot, name ->
            _state.value = ArchiveJobState.Running(title, cur, tot, name)
            context?.let { ArchiveForegroundService.startOrUpdate(it, title, cur, tot, name) }
        }

        context?.let { ArchiveForegroundService.stop(it) }

        _state.value = when {
            res.ok -> ArchiveJobState.Completed(
                title = title,
                message = "Selesai! ${File(outputPath).name} (${Formatters.formatSize(res.outputSize)})",
                outputFile = File(outputPath),
                outputSize = res.outputSize
            )
            res.cancelled || cancelRequested.get() -> ArchiveJobState.Cancelled()
            else -> ArchiveJobState.Failed(res.error ?: "Gagal mengompres file")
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
        _state.value = ArchiveJobState.Running(title, 0, 0, File(archivePath).name)
        context?.let { ArchiveForegroundService.startOrUpdate(it, title, 0, 0, File(archivePath).name) }

        val res = engine.extractAll(
            archivePath = archivePath,
            destDir = destDir,
            password = password,
            isCancelled = { cancelRequested.get() }
        ) { cur, tot, name ->
            _state.value = ArchiveJobState.Running(title, cur, tot, name)
            context?.let { ArchiveForegroundService.startOrUpdate(it, title, cur, tot, name) }
        }

        context?.let { ArchiveForegroundService.stop(it) }

        _state.value = when {
            res.ok -> ArchiveJobState.Completed(
                title = title,
                message = "Berhasil ekstrak ${res.extractedCount} file ke ${File(destDir).name}",
                outputFile = File(destDir)
            )
            res.cancelled || cancelRequested.get() -> ArchiveJobState.Cancelled()
            else -> ArchiveJobState.Failed(res.error ?: "Gagal mengekstrak arsip")
        }
        return res
    }

    override fun cancelCurrentJob() {
        cancelRequested.set(true)
    }

    override fun clearState() {
        _state.value = ArchiveJobState.Idle
    }
}

/**
 * Shared singleton job runner used by MainActivity, QuickZipActivity, and ArchiveForegroundService.
 */
object AppArchiveJobRunner : ArchiveJobRunner by DefaultArchiveJobRunner(JniArchiveEngine)
