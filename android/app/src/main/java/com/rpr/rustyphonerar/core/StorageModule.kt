package com.rpr.rustyphonerar.core

import android.os.Environment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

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
                } else if (child.isFile && ArchiveFormat.isArchiveFile(name)) {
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
}
