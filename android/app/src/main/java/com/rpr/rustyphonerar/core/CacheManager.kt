package com.rpr.rustyphonerar.core

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * Unified single-entry-point manager for ALL app caches:
 * - `archive_preview_cache`: extracted single files for instant Open-With re-opening
 * - `opened_archives`: content:// archives copied for viewing
 * - `stage_*`: temporary staging folders for Photo Picker & Share Sheet compression
 *
 * Enforces automatic 200 MB LRU eviction on preview cache.
 */
object CacheManager {
    const val DEFAULT_MAX_PREVIEW_BYTES: Long = 200L * 1024L * 1024L // 200 MB
    private const val PREVIEW_DIR_NAME = "archive_preview_cache"
    private const val OPENED_DIR_NAME = "opened_archives"
    private const val STAGE_PREFIX = "stage_"

    fun previewRoot(context: Context): File =
        File(context.cacheDir, PREVIEW_DIR_NAME).apply { mkdirs() }

    fun openedArchivesRoot(context: Context): File =
        File(context.cacheDir, OPENED_DIR_NAME).apply { mkdirs() }

    fun calculateDirSize(dir: File): Long {
        if (!dir.exists()) return 0L
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    suspend fun getCacheSizeBytes(context: Context): Long = withContext(Dispatchers.IO) {
        var total = 0L
        total += calculateDirSize(File(context.cacheDir, PREVIEW_DIR_NAME))
        total += calculateDirSize(File(context.cacheDir, OPENED_DIR_NAME))
        context.cacheDir.listFiles()
            ?.filter { it.isDirectory && it.name.startsWith(STAGE_PREFIX) }
            ?.forEach { total += calculateDirSize(it) }
        total
    }

    suspend fun clearAllCaches(context: Context): Long = withContext(Dispatchers.IO) {
        val before = getCacheSizeBytes(context)
        File(context.cacheDir, PREVIEW_DIR_NAME).deleteRecursively()
        File(context.cacheDir, OPENED_DIR_NAME).deleteRecursively()
        context.cacheDir.listFiles()
            ?.filter { it.isDirectory && it.name.startsWith(STAGE_PREFIX) }
            ?.forEach { it.deleteRecursively() }
        previewRoot(context)
        before
    }

    /**
     * Pure JVM-testable LRU eviction: updates [recentFile] timestamp and evicts oldest files
     * inside [rootDir] until total size <= [maxBytes].
     */
    fun enforceLruLimit(
        rootDir: File,
        maxBytes: Long = DEFAULT_MAX_PREVIEW_BYTES,
        recentFile: File? = null
    ): Int {
        if (!rootDir.exists()) return 0
        recentFile?.let {
            if (it.exists()) it.setLastModified(System.currentTimeMillis())
        }
        val allFiles = rootDir.walkTopDown().filter { it.isFile }.toList()
        var total = allFiles.sumOf { it.length() }
        if (total <= maxBytes) return 0

        var evicted = 0
        val oldestFirst = allFiles.sortedBy { it.lastModified() }
        for (f in oldestFirst) {
            if (total <= maxBytes) break
            if (recentFile != null && f.absolutePath == recentFile.absolutePath) continue
            val len = f.length()
            if (f.delete()) {
                total -= len
                evicted++
            }
        }
        rootDir.walkBottomUp()
            .filter { it.isDirectory && it != rootDir }
            .forEach { dir ->
                if (dir.list().isNullOrEmpty()) dir.delete()
            }
        return evicted
    }

    suspend fun touchAndEnforceLruLimit(
        context: Context,
        recentFile: File?,
        maxBytes: Long = DEFAULT_MAX_PREVIEW_BYTES
    ) = withContext(Dispatchers.IO) {
        enforceLruLimit(previewRoot(context), maxBytes, recentFile)
    }

    fun getDisplayName(context: Context, uri: Uri): String {
        if (uri.scheme == "file") {
            return File(uri.path ?: "file").name
        }
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        cursor.getString(idx)?.let { if (it.isNotBlank()) return it }
                    }
                }
            }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "file_${System.currentTimeMillis()}"
    }

    suspend fun stageUrisToTempDir(context: Context, uris: List<Uri>): Pair<File, List<File>> =
        withContext(Dispatchers.IO) {
            val stageDir = File(context.cacheDir, "$STAGE_PREFIX${System.currentTimeMillis()}")
            stageDir.mkdirs()
            val stagedFiles = mutableListOf<File>()
            for (uri in uris) {
                val name = getDisplayName(context, uri)
                val target = StorageModule.uniqueTarget(stageDir, name)
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        FileOutputStream(target).use { output ->
                            input.copyTo(output)
                        }
                    }
                    if (target.exists()) stagedFiles.add(target)
                }
            }
            stageDir to stagedFiles
        }

    suspend fun resolveArchiveUriToFile(context: Context, uri: Uri): File? =
        withContext(Dispatchers.IO) {
            if (uri.scheme == "file") {
                val f = File(uri.path ?: return@withContext null)
                if (f.exists() && f.canRead()) return@withContext f
            }
            val name = getDisplayName(context, uri)
            val target = File(openedArchivesRoot(context), name)
            runCatching {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(target).use { output ->
                        input.copyTo(output)
                    }
                }
                if (target.exists()) target else null
            }.getOrNull()
        }
}
