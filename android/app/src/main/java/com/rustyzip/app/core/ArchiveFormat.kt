package com.rustyzip.app.core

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
    TAR_ZST("tar.zst", "TAR.ZST", listOf(".tar.zst", ".tzst"), supportsCompression = true),
    TAR_GZ("tar.gz", "TAR.GZ", listOf(".tar.gz", ".tgz"), supportsCompression = true),
    TAR_BZ2("tar.bz2", "TAR.BZ2", listOf(".tar.bz2", ".tbz2", ".tbz")),
    TAR_XZ("tar.xz", "TAR.XZ", listOf(".tar.xz", ".txz")),
    ZIP("zip", "ZIP", listOf(".zip.001", ".zip", ".cbz", ".jar"), supportsCompression = true),
    RZX("rzx", "RZX", listOf(".rzx"), supportsCompression = true),
    APK("apk", "APK", listOf(".xapk", ".apks", ".apk")),
    SEVEN_Z("7z", "7Z", listOf(".7z.001", ".7z"), supportsCompression = true),
    RAR("rar", "RAR", listOf(".rar", ".cbr", ".r00")),
    ISO("iso", "ISO", listOf(".iso")),
    TAR("tar", "TAR", listOf(".tar")),
    ZST("zst", "ZST", listOf(".zst")),
    GZ("gz", "GZ", listOf(".gz")),
    BZ2("bz2", "BZ2", listOf(".bz2")),
    XZ("xz", "XZ", listOf(".xz"));

    companion object {
        // Ordered longest-suffix-first so `.tar.zst` / `.tar.gz` / `.zip.001` match before single suffixes.
        private val orderedEntries: List<ArchiveFormat> = entries.toList()
        private val numericSplitRegex = Regex("""\.(\d{3,})$""")
        private val partRarRegex = Regex("""\.part(\d+)\.rar$""", RegexOption.IGNORE_CASE)
        private val oldRarSplitRegex = Regex("""\.r(\d{2,})$""", RegexOption.IGNORE_CASE)

        fun detect(fileName: String): ArchiveFormat? {
            val lower = fileName.lowercase(Locale.ROOT)
            return orderedEntries.firstOrNull { fmt ->
                fmt.extensions.any { ext -> lower.endsWith(ext) }
            }
        }

        /**
         * Returns true for secondary split volume parts that should be hidden from the main archive list:
         * `.002`+, `.part2.rar`+, `.r01`+.
         */
        fun isSecondarySplitPart(fileName: String): Boolean {
            val lower = fileName.lowercase(Locale.ROOT)
            numericSplitRegex.find(lower)?.let { m ->
                val num = m.groupValues[1].toIntOrNull() ?: 0
                if (num >= 2) return true
            }
            partRarRegex.find(lower)?.let { m ->
                val num = m.groupValues[1].toIntOrNull() ?: 0
                if (num >= 2) return true
            }
            oldRarSplitRegex.find(lower)?.let { m ->
                val num = m.groupValues[1].toIntOrNull() ?: 0
                if (num >= 1) return true
            }
            return false
        }

        fun isArchiveFile(fileName: String): Boolean = detect(fileName) != null

        fun extensionLabel(fileName: String): String = detect(fileName)?.label ?: "ARSIP"

        fun stripArchiveExtension(fileName: String): String {
            val lower = fileName.lowercase(Locale.ROOT)
            partRarRegex.find(lower)?.let { m ->
                return fileName.substring(0, m.range.first)
            }
            for (fmt in orderedEntries) {
                for (ext in fmt.extensions) {
                    if (lower.endsWith(ext) && fileName.length > ext.length) {
                        return fileName.substring(0, fileName.length - ext.length)
                    }
                }
            }
            val dot = fileName.lastIndexOf('.')
            return if (dot > 0) fileName.substring(0, dot) else fileName
        }
    }
}
