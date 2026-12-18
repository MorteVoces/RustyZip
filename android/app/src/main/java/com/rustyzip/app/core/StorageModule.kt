package com.rustyzip.app.core

import android.content.Context
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

data class ArchiveItem(
    val file: File,
    val name: String,
    val size: Long,
    val lastModified: Long,
    val parentPath: String,
    val parentRelPath: String,
    val extLabel: String,
    val splitPartCount: Int
)

data class FileItem(
    val file: File,
    val name: String,
    val isDir: Boolean,
    val size: Long,
    val lastModified: Long,
    val childCount: Int
)

enum class FileCategory { ALL, PHOTOS, VIDEOS, APK, DOCS }

data class GalleryMediaItem(
    val id: Long,
    val file: File,
    val name: String,
    val size: Long,
    val lastModified: Long,
    val isVideo: Boolean,
    val durationMs: Long,
    val bucketName: String
)

data class StorageStats(
    val usedBytes: Long,
    val totalBytes: Long,
    val freeBytes: Long
) {
    val usedFraction: Float
        get() = if (totalBytes > 0L) (usedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
}

enum class SortBy(val label: String) {
    DATE("Terbaru"),
    NAME("Nama A–Z"),
    SIZE("Ukuran Terbesar"),
    TYPE("Tipe / Ekstensi")
}

enum class FolderSortBy(val label: String) {
    COUNT("Jumlah Arsip"),
    DATE("Terbaru"),
    NAME("Nama Folder")
}

data class MoveResult(
    val moved: Int,
    val renamed: Int,
    val failed: Int
)

data class CopyResult(
    val copied: Int,
    val failed: Int
)

/**
 * Deep module for device storage scanning, directory browsing, sorting, and file mutations.
 * Contains no Android UI / Toast side-effects.
 */
object StorageModule {
    val storageRoot: File
        get() = Environment.getExternalStorageDirectory()

    private val skippedDirs = setOf("Android/data", "Android/obb", ".thumbnails")

    private val archiveSqlExtensions = listOf(
        ".rzx", ".rar", ".zip", ".7z", ".tar", ".gz", ".tgz", ".bz2", ".xz", ".zst",
        ".iso", ".apk", ".xapk", ".apks", ".cbz", ".cbr", ".001", ".r00"
    )

    private val categorySqlExtensions: Map<FileCategory, List<String>> = mapOf(
        FileCategory.PHOTOS to listOf(".jpg", ".jpeg", ".png", ".webp", ".gif", ".heic", ".bmp"),
        FileCategory.VIDEOS to listOf(".mp4", ".mkv", ".mov", ".avi", ".webm"),
        FileCategory.APK to listOf(".apk", ".apks", ".xapk"),
        FileCategory.DOCS to listOf(
            ".pdf", ".doc", ".docx", ".xls", ".xlsx", ".ppt", ".pptx",
            ".txt", ".md", ".csv", ".json", ".xml"
        )
    )

    private fun isSkippedPath(absPath: String, rootPath: String): Boolean {
        val rel = absPath.removePrefix(rootPath).replace('\\', '/').trimStart('/')
        if (skippedDirs.any { rel.startsWith(it, ignoreCase = true) || rel.contains("/$it/", ignoreCase = true) }) {
            return true
        }
        return rel.split('/').any { seg -> seg.startsWith(".") }
    }

    private fun buildArchiveItem(
        file: File,
        root: File,
        sizeOverride: Long = -1L,
        modifiedOverride: Long = -1L
    ): ArchiveItem {
        val name = file.name
        val parent = file.parentFile
        val parentPath = parent?.absolutePath ?: ""
        val parentRelPath = if (parent != null) relativePath(parent, root) else relativePath(root, root)
        val size = if (sizeOverride >= 0L) sizeOverride else file.length()
        val modified = if (modifiedOverride > 0L) modifiedOverride else file.lastModified()
        val extLabel = ArchiveFormat.extensionLabel(name)
        val lower = name.lowercase(Locale.ROOT)
        val mightBeSplit = lower.endsWith(".001") || lower.endsWith(".rar") || lower.endsWith(".r00")
        val splitCount = if (mightBeSplit) findSplitParts(file).size else 1
        return ArchiveItem(
            file = file,
            name = name,
            size = size,
            lastModified = modified,
            parentPath = parentPath,
            parentRelPath = parentRelPath,
            extLabel = extLabel,
            splitPartCount = splitCount
        )
    }

    /**
     * Ultra-fast archive scanner backed by Android's indexed `MediaStore.Files` SQLite table,
     * pre-computing all metadata (`size`, `lastModified`, `parentRelPath`, `extLabel`, `splitPartCount`)
     * 100% on [Dispatchers.IO]. Falls back cleanly to [scanAllArchives] if MediaStore returns empty or throws.
     */
    suspend fun scanArchiveItemsFast(
        context: Context,
        root: File = storageRoot
    ): List<ArchiveItem> = withContext(Dispatchers.IO) {
        val rootPath = root.absolutePath
        val mediaStoreResults = runCatching {
            @Suppress("DEPRECATION")
            val dataCol = MediaStore.Files.FileColumns.DATA
            val sizeCol = MediaStore.Files.FileColumns.SIZE
            val dateCol = MediaStore.Files.FileColumns.DATE_MODIFIED
            val projection = arrayOf(dataCol, sizeCol, dateCol)
            val selection = archiveSqlExtensions.joinToString(" OR ") { "LOWER($dataCol) LIKE ?" }
            val selectionArgs = archiveSqlExtensions.map { "%$it" }.toTypedArray()

            val items = mutableListOf<ArchiveItem>()
            val seenPaths = HashSet<String>()
            context.contentResolver.query(
                MediaStore.Files.getContentUri("external"),
                projection,
                selection,
                selectionArgs,
                "$dateCol DESC"
            )?.use { cursor ->
                val dataIdx = cursor.getColumnIndex(dataCol)
                val sizeIdx = cursor.getColumnIndex(sizeCol)
                val dateIdx = cursor.getColumnIndex(dateCol)
                if (dataIdx < 0) return@use

                while (cursor.moveToNext()) {
                    val path = cursor.getString(dataIdx) ?: continue
                    if (path.isBlank() || !seenPaths.add(path)) continue
                    if (isSkippedPath(path, rootPath)) continue

                    val file = File(path)
                    val name = file.name
                    if (name.startsWith(".")) continue
                    if (!ArchiveFormat.isArchiveFile(name) || ArchiveFormat.isSecondarySplitPart(name)) continue
                    if (!file.exists() || !file.isFile) continue

                    if (name.endsWith(".r00", ignoreCase = true)) {
                        val rarSibling = File(file.parentFile, name.dropLast(4) + ".rar")
                        if (rarSibling.exists()) continue
                    }

                    val msSize = if (sizeIdx >= 0) cursor.getLong(sizeIdx) else -1L
                    val msDateSec = if (dateIdx >= 0) cursor.getLong(dateIdx) else 0L
                    val modifiedMs = if (msDateSec > 0L) msDateSec * 1000L else file.lastModified()
                    val size = if (msSize > 0L) msSize else file.length()
                    items.add(buildArchiveItem(file, root, sizeOverride = size, modifiedOverride = modifiedMs))
                }
            }
            items
        }.getOrDefault(emptyList())

        if (mediaStoreResults.isNotEmpty()) {
            return@withContext mediaStoreResults.sortedByDescending { it.lastModified }
        }

        // Fallback to direct filesystem scan
        scanAllArchives(root).map { file ->
            buildArchiveItem(file, root)
        }.sortedByDescending { it.lastModified }
    }

    /**
     * Lists directory entries and pre-computes `isDir`, `size`, `lastModified`, and `childCount`
     * strictly on [Dispatchers.IO] so UI composables perform zero Main-Thread disk I/O.
     */
    suspend fun listDirectoryItems(dir: File, sortBy: SortBy = SortBy.NAME): List<FileItem> =
        withContext(Dispatchers.IO) {
            val rawFiles = dir.listFiles()?.filter { !it.name.startsWith(".") } ?: emptyList()
            val items = rawFiles.map { f ->
                val isDir = f.isDirectory
                val count = if (isDir) f.list()?.count { !it.startsWith(".") } ?: 0 else 0
                FileItem(
                    file = f,
                    name = f.name,
                    isDir = isDir,
                    size = if (isDir) 0L else f.length(),
                    lastModified = f.lastModified(),
                    childCount = count
                )
            }
            sortFileItems(items, sortBy)
        }

    /**
     * Instant `< 50 ms` `MediaStore.Files` query for quick File Manager category filters
     * (`PHOTOS`, `VIDEOS`, `APK`, `DOCS`), pre-computing [FileItem] metadata on [Dispatchers.IO].
     */
    suspend fun queryCategoryItemsFast(
        context: Context,
        category: FileCategory,
        sortBy: SortBy = SortBy.DATE
    ): List<FileItem> = withContext(Dispatchers.IO) {
        val exts = categorySqlExtensions[category] ?: return@withContext emptyList()
        val rootPath = storageRoot.absolutePath
        val items = runCatching {
            @Suppress("DEPRECATION")
            val dataCol = MediaStore.Files.FileColumns.DATA
            val sizeCol = MediaStore.Files.FileColumns.SIZE
            val dateCol = MediaStore.Files.FileColumns.DATE_MODIFIED
            val projection = arrayOf(dataCol, sizeCol, dateCol)
            val selection = exts.joinToString(" OR ") { "LOWER($dataCol) LIKE ?" }
            val selectionArgs = exts.map { "%$it" }.toTypedArray()

            val result = mutableListOf<FileItem>()
            val seenPaths = HashSet<String>()
            context.contentResolver.query(
                MediaStore.Files.getContentUri("external"),
                projection,
                selection,
                selectionArgs,
                "$dateCol DESC"
            )?.use { cursor ->
                val dataIdx = cursor.getColumnIndex(dataCol)
                val sizeIdx = cursor.getColumnIndex(sizeCol)
                val dateIdx = cursor.getColumnIndex(dateCol)
                if (dataIdx < 0) return@use

                while (cursor.moveToNext()) {
                    val path = cursor.getString(dataIdx) ?: continue
                    if (path.isBlank() || !seenPaths.add(path)) continue
                    if (isSkippedPath(path, rootPath)) continue

                    val file = File(path)
                    if (!file.exists() || !file.isFile) continue

                    val msSize = if (sizeIdx >= 0) cursor.getLong(sizeIdx) else 0L
                    val msDateSec = if (dateIdx >= 0) cursor.getLong(dateIdx) else 0L
                    result.add(
                        FileItem(
                            file = file,
                            name = file.name,
                            isDir = false,
                            size = if (msSize > 0L) msSize else file.length(),
                            lastModified = if (msDateSec > 0L) msDateSec * 1000L else file.lastModified(),
                            childCount = 0
                        )
                    )
                }
            }
            result
        }.getOrDefault(emptyList())

        sortFileItems(items, sortBy)
    }

    @Volatile
    private var cachedGalleryMedia: List<GalleryMediaItem>? = null

    fun getCachedGalleryMedia(): List<GalleryMediaItem>? = cachedGalleryMedia

    /**
     * Ultra-fast `MediaStore.Images` + `MediaStore.Video` query returning all photos and videos
     * sorted newest-first, with zero per-file FUSE `File.exists()` syscalls and an in-memory cache
     * so switching tabs is instant.
     */
    suspend fun queryGalleryMediaFast(
        context: Context,
        forceRefresh: Boolean = false
    ): List<GalleryMediaItem> =
        withContext(Dispatchers.IO) {
            if (!forceRefresh) {
                cachedGalleryMedia?.let { return@withContext it }
            }
            val rootPath = storageRoot.absolutePath
            val result = ArrayList<GalleryMediaItem>(1024)
            val seenPaths = HashSet<String>(1024)

            fun queryTable(uri: android.net.Uri, isVideo: Boolean) {
                runCatching {
                    val idCol = MediaStore.MediaColumns._ID
                    @Suppress("DEPRECATION")
                    val dataCol = MediaStore.MediaColumns.DATA
                    val sizeCol = MediaStore.MediaColumns.SIZE
                    val dateCol = MediaStore.MediaColumns.DATE_MODIFIED
                    val nameCol = MediaStore.MediaColumns.DISPLAY_NAME
                    val bucketCol = "bucket_display_name"
                    val durationCol = "duration"

                    val projection = if (isVideo) {
                        arrayOf(idCol, dataCol, sizeCol, dateCol, nameCol, bucketCol, durationCol)
                    } else {
                        arrayOf(idCol, dataCol, sizeCol, dateCol, nameCol, bucketCol)
                    }
                    val selection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        "$sizeCol > 0 AND ${MediaStore.MediaColumns.IS_PENDING} = 0"
                    } else {
                        "$sizeCol > 0"
                    }

                    context.contentResolver.query(
                        uri,
                        projection,
                        selection,
                        null,
                        "$dateCol DESC"
                    )?.use { cursor ->
                        val idIdx = cursor.getColumnIndex(idCol)
                        val dataIdx = cursor.getColumnIndex(dataCol)
                        val sizeIdx = cursor.getColumnIndex(sizeCol)
                        val dateIdx = cursor.getColumnIndex(dateCol)
                        val nameIdx = cursor.getColumnIndex(nameCol)
                        val bucketIdx = cursor.getColumnIndex(bucketCol)
                        val durationIdx = if (isVideo) cursor.getColumnIndex(durationCol) else -1
                        if (dataIdx < 0) return@use

                        while (cursor.moveToNext()) {
                            val path = cursor.getString(dataIdx) ?: continue
                            if (path.isBlank() || !seenPaths.add(path)) continue
                            if (isSkippedPath(path, rootPath)) continue

                            val id = if (idIdx >= 0) cursor.getLong(idIdx) else 0L
                            val msSize = if (sizeIdx >= 0) cursor.getLong(sizeIdx) else 0L
                            if (msSize <= 0L) continue
                            val msDateSec = if (dateIdx >= 0) cursor.getLong(dateIdx) else 0L
                            val durationMs = if (durationIdx >= 0) {
                                cursor.getLong(durationIdx).coerceAtLeast(0L)
                            } else {
                                0L
                            }
                            val file = File(path)
                            val displayName = (if (nameIdx >= 0) cursor.getString(nameIdx) else null)
                                ?.takeIf { it.isNotBlank() } ?: file.name
                            val rawBucket = if (bucketIdx >= 0) cursor.getString(bucketIdx) else null
                            val bucketName = rawBucket?.takeIf { it.isNotBlank() }
                                ?: path.substringBeforeLast('/').substringAfterLast('/').ifBlank { "Other" }

                            result.add(
                                GalleryMediaItem(
                                    id = id,
                                    file = file,
                                    name = displayName,
                                    size = msSize,
                                    lastModified = msDateSec * 1000L,
                                    isVideo = isVideo,
                                    durationMs = durationMs,
                                    bucketName = bucketName
                                )
                            )
                        }
                    }
                }
            }

            queryTable(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, isVideo = false)
            queryTable(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, isVideo = true)

            result.sortByDescending { it.lastModified }
            cachedGalleryMedia = result
            result
        }

    private fun sortFileItems(items: List<FileItem>, sortBy: SortBy): List<FileItem> {
        val comparator = when (sortBy) {
            SortBy.NAME -> compareBy<FileItem>({ !it.isDir }, { it.name.lowercase(Locale.ROOT) })
            SortBy.DATE -> compareBy<FileItem>({ !it.isDir }, { -it.lastModified })
            SortBy.SIZE -> compareBy<FileItem>({ !it.isDir }, { -it.size })
            SortBy.TYPE -> compareBy<FileItem>(
                { !it.isDir },
                { it.file.extension.lowercase(Locale.ROOT) },
                { it.name.lowercase(Locale.ROOT) }
            )
        }
        return items.sortedWith(comparator)
    }

    fun relativePath(file: File, root: File = storageRoot): String {
        val rootPath = root.absolutePath
        val path = file.absolutePath
        return when {
            path == rootPath -> "Penyimpanan Internal"
            path.startsWith("$rootPath/") -> path.removePrefix("$rootPath/")
            path.startsWith("$rootPath\\") -> path.removePrefix("$rootPath\\").replace('\\', '/')
            else -> path
        }
    }

    suspend fun scanAllArchives(root: File = storageRoot): List<File> = withContext(Dispatchers.IO) {
        val results = mutableListOf<File>()

        fun walk(dir: File, depth: Int) {
            if (depth > 8) return
            val children = dir.listFiles() ?: return
            for (child in children) {
                val name = child.name
                if (name.startsWith(".")) continue
                if (child.isDirectory) {
                    val rel = child.absolutePath
                        .removePrefix(root.absolutePath)
                        .replace('\\', '/')
                        .trimStart('/')
                    if (skippedDirs.any { rel.startsWith(it, ignoreCase = true) }) continue
                    walk(child, depth + 1)
                } else if (child.isFile && ArchiveFormat.isArchiveFile(name) && !ArchiveFormat.isSecondarySplitPart(name)) {
                    // Also hide `.r00` if a matching `.rar` primary file exists in the same folder
                    if (name.endsWith(".r00", ignoreCase = true)) {
                        val rarSibling = File(dir, name.dropLast(4) + ".rar")
                        if (rarSibling.exists()) continue
                    }
                    results.add(child)
                }
            }
        }

        if (root.exists() && root.canRead()) {
            walk(root, 0)
        }
        results.sortedByDescending { it.lastModified() }
    }

    suspend fun listDirectory(dir: File, sortBy: SortBy = SortBy.NAME): List<File> =
        withContext(Dispatchers.IO) {
            val files = dir.listFiles()?.filter { !it.name.startsWith(".") } ?: emptyList()
            val comparator = when (sortBy) {
                SortBy.NAME -> compareBy<File>({ !it.isDirectory }, { it.name.lowercase(Locale.ROOT) })
                SortBy.DATE -> compareBy<File>({ !it.isDirectory }, { -it.lastModified() })
                SortBy.SIZE -> compareBy<File>({ !it.isDirectory }, { -it.length() })
                SortBy.TYPE -> compareBy<File>(
                    { !it.isDirectory },
                    { it.extension.lowercase(Locale.ROOT) },
                    { it.name.lowercase(Locale.ROOT) }
                )
            }
            files.sortedWith(comparator)
        }

    fun uniqueTarget(dir: File, name: String): File {
        var candidate = File(dir, name)
        if (!candidate.exists()) return candidate
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var idx = 1
        while (candidate.exists()) {
            candidate = File(dir, "$base ($idx)$ext")
            idx++
        }
        return candidate
    }

    suspend fun moveFiles(
        files: List<File>,
        destDir: File,
        overwrite: Boolean = false
    ): MoveResult = withContext(Dispatchers.IO) {
        if (!destDir.exists()) destDir.mkdirs()
        var moved = 0
        var renamed = 0
        var failed = 0

        for (src in files) {
            val defaultTarget = File(destDir, src.name)
            if (src.absolutePath == defaultTarget.absolutePath) continue

            val target = if (overwrite) {
                defaultTarget
            } else {
                uniqueTarget(destDir, src.name)
            }
            val wasRenamed = !overwrite && target.name != src.name

            if (overwrite && target.exists()) {
                target.deleteRecursively()
            }

            val ok = if (src.renameTo(target)) {
                true
            } else {
                val copied = copyRecursive(src, target)
                if (copied) {
                    src.deleteRecursively()
                    true
                } else {
                    false
                }
            }

            if (ok) {
                moved++
                if (wasRenamed) renamed++
            } else {
                failed++
            }
        }
        MoveResult(moved = moved, renamed = renamed, failed = failed)
    }

    suspend fun copyFiles(files: List<File>, destDir: File): CopyResult = withContext(Dispatchers.IO) {
        if (!destDir.exists()) destDir.mkdirs()
        var copiedCount = 0
        var failedCount = 0
        for (src in files) {
            val target = uniqueTarget(destDir, src.name)
            if (copyRecursive(src, target)) copiedCount++ else failedCount++
        }
        CopyResult(copied = copiedCount, failed = failedCount)
    }

    private fun copyRecursive(src: File, dst: File): Boolean {
        return try {
            if (src.isDirectory) {
                dst.mkdirs()
                src.listFiles()?.forEach { child ->
                    copyRecursive(child, File(dst, child.name))
                }
                true
            } else {
                src.copyTo(dst, overwrite = true)
                true
            }
        } catch (_: Exception) {
            false
        }
    }

    suspend fun deleteFiles(files: List<File>): Int = withContext(Dispatchers.IO) {
        var count = 0
        for (f in files) {
            if (f.deleteRecursively()) count++
        }
        count
    }

    fun renameFile(file: File, newName: String): Boolean {
        val parent = file.parentFile ?: return false
        val target = File(parent, newName.trim())
        if (target.exists()) return false
        return file.renameTo(target)
    }

    fun createFolder(parent: File, name: String): File? {
        val folder = File(parent, name.trim())
        return if (folder.exists() || folder.mkdirs()) folder else null
    }

    fun getStorageStats(root: File = storageRoot): StorageStats {
        return runCatching {
            val stat = StatFs(root.absolutePath)
            val total = stat.totalBytes
            val free = stat.availableBytes
            val used = (total - free).coerceAtLeast(0L)
            StorageStats(usedBytes = used, totalBytes = total, freeBytes = free)
        }.getOrElse {
            StorageStats(usedBytes = 0L, totalBytes = 0L, freeBytes = 0L)
        }
    }

    /**
     * Pre-flight free space check with a 20 MB safety buffer.
     */
    fun hasEnoughFreeSpace(destDir: File, requiredBytes: Long): Boolean {
        if (requiredBytes <= 0L) return true
        val target = if (destDir.exists()) destDir else storageRoot
        val stats = getStorageStats(target)
        if (stats.totalBytes <= 0L) return true
        val safetyBuffer = 20L * 1024L * 1024L
        return stats.freeBytes > (requiredBytes + safetyBuffer)
    }

    /**
     * Smart Extract target resolution:
     * - If the archive contains a single top-level folder (all entries start with `<folder>/`),
     *   extract directly into [destDir] so we don't create a redundant double folder.
     * - Otherwise, wrap extracted files inside `File(destDir, archiveFile.nameWithoutExtension)`.
     */
    fun smartExtractTargetDir(
        archiveFile: File,
        entries: List<ArchiveEntry>,
        destDir: File
    ): File {
        val nonEmpty = entries.mapNotNull { it.path.trimStart('/').takeIf { p -> p.isNotEmpty() } }
        if (nonEmpty.isEmpty()) return File(destDir, archiveFile.nameWithoutExtension)

        val topSegments = nonEmpty.map { path ->
            val slash = path.indexOf('/')
            if (slash >= 0) path.substring(0, slash) to true else path to false
        }
        val uniqueRoots = topSegments.map { it.first }.toSet()
        val allInsideSingleFolder = uniqueRoots.size == 1 && topSegments.all { it.second || entries.any { e -> e.isDir && e.path.trimEnd('/') == it.first } }
        return if (allInsideSingleFolder) {
            destDir
        } else {
            File(destDir, ArchiveFormat.stripArchiveExtension(archiveFile.name))
        }
    }

    private val numeric001Regex = Regex("""^(.+)\.(\d{3,})$""")
    private val part1RarRegex = Regex("""^(.+)\.part0*1\.rar$""", RegexOption.IGNORE_CASE)

    /**
     * Finds all sequential split volume files belonging to [primaryFile] in its parent directory.
     * Supports `.001/.002/...`, `.part1.rar/.part2.rar/...`, and `.rar/.r00/.r01/...`.
     */
    fun findSplitParts(primaryFile: File): List<File> {
        val parent = primaryFile.parentFile ?: return listOf(primaryFile)
        val siblings = parent.listFiles()?.filter { it.isFile } ?: return listOf(primaryFile)
        val name = primaryFile.name

        numeric001Regex.matchEntire(name)?.let { match ->
            val base = match.groupValues[1]
            val partRegex = Regex("""^${Regex.escape(base)}\.(\d{3,})$""", RegexOption.IGNORE_CASE)
            val matched = siblings.mapNotNull { f ->
                partRegex.matchEntire(f.name)?.groupValues?.get(1)?.toIntOrNull()?.let { num -> num to f }
            }.sortedBy { it.first }.map { it.second }
            if (matched.isNotEmpty()) return matched
        }

        part1RarRegex.matchEntire(name)?.let { match ->
            val base = match.groupValues[1]
            val partRegex = Regex("""^${Regex.escape(base)}\.part(\d+)\.rar$""", RegexOption.IGNORE_CASE)
            val matched = siblings.mapNotNull { f ->
                partRegex.matchEntire(f.name)?.groupValues?.get(1)?.toIntOrNull()?.let { num -> num to f }
            }.sortedBy { it.first }.map { it.second }
            if (matched.isNotEmpty()) return matched
        }

        if (name.endsWith(".rar", ignoreCase = true) || name.endsWith(".r00", ignoreCase = true)) {
            val base = name.substring(0, name.length - 4)
            val oldRegex = Regex("""^${Regex.escape(base)}\.r(\d{2,})$""", RegexOption.IGNORE_CASE)
            val oldParts = siblings.mapNotNull { f ->
                oldRegex.matchEntire(f.name)?.groupValues?.get(1)?.toIntOrNull()?.let { num -> num to f }
            }.sortedBy { it.first }.map { it.second }
            if (oldParts.isNotEmpty()) {
                val primaryRar = siblings.firstOrNull { it.name.equals("$base.rar", ignoreCase = true) }
                return if (primaryRar != null) listOf(primaryRar) + oldParts else oldParts
            }
        }

        return listOf(primaryFile)
    }

    /**
     * Expands a list of archives so any split archive includes all its sequential parts for sharing.
     */
    fun expandSplitPartsForShare(files: List<File>): List<File> {
        val result = linkedSetOf<File>()
        for (f in files) {
            result.addAll(findSplitParts(f))
        }
        return result.toList()
    }

    /**
     * Notify Android MediaStore so extracted/compressed/moved media appears immediately in Gallery.
     */
    fun scanMediaFiles(context: Context, paths: List<String>) {
        if (paths.isEmpty()) return
        runCatching {
            MediaScannerConnection.scanFile(context.applicationContext, paths.toTypedArray(), null, null)
        }
    }
}
