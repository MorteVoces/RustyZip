package com.rpr.rustyphonerar.core

import java.util.Locale

/**
 * Single source of truth for supported archive formats, synchronized with `rust-core/src/format.rs`.
 */
enum class ArchiveFormat(
    val id: String,
    val label: String,
    val extensions: List<String>,
    val supportsCompression: Boolean = false
) {
    TAR_GZ("tar.gz", "TAR.GZ", listOf(".tar.gz", ".tgz"), supportsCompression = true),
    TAR_BZ2("tar.bz2", "TAR.BZ2", listOf(".tar.bz2", ".tbz2", ".tbz")),
    TAR_XZ("tar.xz", "TAR.XZ", listOf(".tar.xz", ".txz")),
    ZIP("zip", "ZIP", listOf(".zip", ".cbz", ".jar"), supportsCompression = true),
    SEVEN_Z("7z", "7Z", listOf(".7z"), supportsCompression = true),
    RAR("rar", "RAR", listOf(".rar", ".cbr")),
    TAR("tar", "TAR", listOf(".tar")),
    GZ("gz", "GZ", listOf(".gz")),
    BZ2("bz2", "BZ2", listOf(".bz2")),
    XZ("xz", "XZ", listOf(".xz"));

    companion object {
        // Ordered longest-suffix-first so `.tar.gz` matches before `.gz`.
        private val orderedEntries: List<ArchiveFormat> = entries.toList()

        fun detect(fileName: String): ArchiveFormat? {
            val lower = fileName.lowercase(Locale.ROOT)
            return orderedEntries.firstOrNull { fmt ->
                fmt.extensions.any { ext -> lower.endsWith(ext) }
            }
        }

        fun isArchiveFile(fileName: String): Boolean = detect(fileName) != null

        fun extensionLabel(fileName: String): String = detect(fileName)?.label ?: "ARSIP"
    }
}
