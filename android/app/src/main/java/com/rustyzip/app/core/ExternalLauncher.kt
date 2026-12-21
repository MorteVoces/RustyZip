package com.rustyzip.app.core

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import java.io.File
import java.util.Locale

/**
 * Deep module dedicated to FileProvider URI sharing & external app launching.
 * Returns [Result] so UI callers decide how to display errors (no hidden Toast side-effects).
 */
object ExternalLauncher {
    fun getMimeType(file: File): String {
        val ext = file.extension.lowercase(Locale.ROOT)
        if (ext.isNotEmpty()) {
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)?.let { return it }
        }
        return when (ext) {
            "zip", "cbz" -> "application/zip"
            "rar", "cbr" -> "application/vnd.rar"
            "7z" -> "application/x-7z-compressed"
            "tar" -> "application/x-tar"
            "gz", "tgz" -> "application/gzip"
            "bz2", "tbz2" -> "application/x-bzip2"
            "xz", "txz" -> "application/x-xz"
            "pdf" -> "application/pdf"
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "mp4" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "mp3" -> "audio/mpeg"
            "txt", "log", "md", "json", "xml", "csv" -> "text/plain"
            "apk" -> "application/vnd.android.package-archive"
            else -> "*/*"
        }
    }

    fun openFileExternally(context: Context, file: File): Result<Unit> = runCatching {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        val mime = getMimeType(file)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(Intent.createChooser(intent, "Buka ${file.name} dengan..."))
    }

    fun openUriExternally(
        context: Context,
        uri: Uri,
        mimeType: String,
        displayName: String
    ): Result<Unit> = runCatching {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(Intent.createChooser(intent, "Buka $displayName dengan..."))
    }

    fun shareUri(
        context: Context,
        uri: Uri,
        mimeType: String,
        displayName: String
    ): Result<Unit> = runCatching {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri(displayName, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, "Bagikan $displayName").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }

    fun shareFile(context: Context, file: File): Result<Unit> = shareFiles(context, listOf(file))

    fun shareFiles(context: Context, files: List<File>): Result<Unit> = runCatching {
        val shareable = files.filter { it.exists() && it.isFile }
        require(shareable.isNotEmpty()) { "Tidak ada file yang dapat dibagikan (folder harus dikompres dulu)" }

        val authority = "${context.packageName}.fileprovider"
        val uris = ArrayList<Uri>(shareable.size)
        for (f in shareable) {
            uris.add(FileProvider.getUriForFile(context, authority, f))
        }

        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                type = getMimeType(shareable.first())
                putExtra(Intent.EXTRA_STREAM, uris.first())
                clipData = ClipData.newRawUri(shareable.first().name, uris.first())
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } else {
            val mimes = shareable.map { getMimeType(it) }.distinct()
            val commonMime = if (mimes.size == 1) mimes.first() else "*/*"
            val clip = ClipData.newRawUri(shareable.first().name, uris.first()).apply {
                for (i in 1 until uris.size) {
                    addItem(ClipData.Item(uris[i]))
                }
            }
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = commonMime
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                clipData = clip
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }

        val title = if (shareable.size == 1) {
            "Bagikan ${shareable.first().name}"
        } else {
            "Bagikan ${shareable.size} file"
        }
        val chooser = Intent.createChooser(intent, title).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }
}
