package com.rustyzip.app.core

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.rustyzip.app.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.util.Locale
import java.util.zip.ZipFile

/**
 * Zero-disk-extract direct-streaming APK / Split-APK installer supporting `.apk`, `.apks`, `.xapk`,
 * `.zip`, and fallback extraction for encrypted/non-ZIP archives (`.rar`, `.7z`).
 */
object ApkInstaller {

    private const val IO_BUF_SIZE = 256 * 1024
    private val installableExtensions = setOf("apk", "apks", "xapk")
    private val unsafeSessionChars = Regex("""[^A-Za-z0-9._-]""")

    fun canInstallPackages(context: Context): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            context.packageManager.canRequestPackageInstalls()
    }

    fun openInstallPermissionSettings(context: Context) {
        val opened = runCatching {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }.isSuccess
        if (!opened) {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_SECURITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
    }

    fun isInstallablePackageFile(file: File): Boolean {
        return file.extension.lowercase(Locale.ROOT) in installableExtensions
    }

    /**
     * Pure JVM-testable helper that identifies valid `.apk` archive entries while ignoring
     * macOS metadata entries (`__MACOSX/...` and `._*`).
     */
    fun isApkEntryName(path: String): Boolean {
        val normalized = path.replace('\\', '/').trimStart('/')
        if (normalized.isEmpty()) return false
        if (normalized.startsWith("__MACOSX/", ignoreCase = true) ||
            normalized.contains("/__MACOSX/", ignoreCase = true)
        ) {
            return false
        }
        val fileName = normalized.substringAfterLast('/')
        if (fileName.isEmpty() || fileName.startsWith("._")) return false
        return fileName.lowercase(Locale.ROOT).endsWith(".apk")
    }

    /**
     * Streams `.apk` / `.apks` / `.xapk` / `.zip` (or fallback-extracted `.rar` / `.7z`) directly
     * into an Android [PackageInstaller.Session] and commits it for user confirmation.
     */
    suspend fun installFromArchive(
        context: Context,
        archiveFile: File,
        engine: ArchiveEngine = JniArchiveEngine,
        password: String? = null,
        onProgress: ((String) -> Unit)? = null
    ): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            if (!archiveFile.exists() || !archiveFile.isFile) {
                throw IllegalArgumentException("File tidak ditemukan: ${archiveFile.name}")
            }

            // Fast Path 1: Plain .apk file -> zero disk copy, direct stream into PackageInstaller
            if (archiveFile.extension.equals("apk", ignoreCase = true)) {
                return@runCatching installPlainApk(context, archiveFile, onProgress)
            }

            // Fast Path 2: Unencrypted .zip / .apks / .xapk -> zero disk extract via ZipFile streaming
            if (password.isNullOrEmpty()) {
                val fastPathResult = runCatching {
                    installFromZipStream(context, archiveFile, onProgress)
                }
                if (fastPathResult.isSuccess) {
                    return@runCatching fastPathResult.getOrThrow()
                }
            }

            // Fallback Path: Encrypted ZIP, .rar, .7z, etc. -> extract only .apk entries to temp cache
            installViaTempExtraction(context, archiveFile, engine, password, onProgress)
        }
    }

    private fun installPlainApk(
        context: Context,
        apkFile: File,
        onProgress: ((String) -> Unit)?
    ): Int {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        val size = apkFile.length()
        if (size > 0L) params.setSize(size)

        val sessionId = installer.createSession(params)
        val session = installer.openSession(sessionId)
        try {
            onProgress?.invoke(context.getString(R.string.apk_install_streaming, apkFile.name))
            FileInputStream(apkFile).use { input ->
                streamToSession(session, "base.apk", size.takeIf { it > 0L } ?: -1L, input)
            }
            commitSession(context, session, sessionId)
            return sessionId
        } catch (e: Throwable) {
            runCatching { session.abandon() }
            throw e
        } finally {
            runCatching { session.close() }
        }
    }

    private fun installFromZipStream(
        context: Context,
        archiveFile: File,
        onProgress: ((String) -> Unit)?
    ): Int {
        ZipFile(archiveFile).use { zipFile ->
            val apkEntries = zipFile.entries().asSequence()
                .filter { !it.isDirectory && isApkEntryName(it.name) }
                .toList()

            if (apkEntries.isEmpty()) {
                throw IllegalStateException(context.getString(R.string.apk_install_no_apk))
            }

            val installer = context.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            val totalKnownSize = apkEntries.sumOf { if (it.size > 0L) it.size else 0L }
            if (totalKnownSize > 0L) params.setSize(totalKnownSize)

            val sessionId = installer.createSession(params)
            val session = installer.openSession(sessionId)
            try {
                val usedNames = HashSet<String>(apkEntries.size)
                apkEntries.forEachIndexed { idx, entry ->
                    val displayName = entry.name.substringAfterLast('/')
                    onProgress?.invoke(context.getString(R.string.apk_install_streaming, displayName))
                    val safeName = uniqueSafeSessionEntryName(displayName, idx, usedNames)
                    val entrySize = if (entry.size > 0L) entry.size else -1L
                    zipFile.getInputStream(entry).use { input ->
                        streamToSession(session, safeName, entrySize, input)
                    }
                }
                commitSession(context, session, sessionId)
                return sessionId
            } catch (e: Throwable) {
                runCatching { session.abandon() }
                throw e
            } finally {
                runCatching { session.close() }
            }
        }
    }

    private suspend fun installViaTempExtraction(
        context: Context,
        archiveFile: File,
        engine: ArchiveEngine,
        password: String?,
        onProgress: ((String) -> Unit)?
    ): Int {
        val listed = engine.listArchive(archiveFile.absolutePath, password)
        if (!listed.ok) {
            throw IllegalStateException(listed.error ?: "Gagal membaca arsip")
        }
        val apkEntries = listed.entries.filter { !it.isDir && isApkEntryName(it.path) }
        if (apkEntries.isEmpty()) {
            throw IllegalStateException(context.getString(R.string.apk_install_no_apk))
        }

        val tempDir = File(context.cacheDir, "apk_install_${System.currentTimeMillis()}").apply { mkdirs() }
        try {
            val extractedFiles = ArrayList<File>(apkEntries.size)
            for (entry in apkEntries) {
                onProgress?.invoke(context.getString(R.string.apk_install_streaming, entry.name))
                val res = engine.extractEntry(
                    archivePath = archiveFile.absolutePath,
                    entryPath = entry.path,
                    destDir = tempDir.absolutePath,
                    password = password
                )
                if (!res.ok || res.extractedPath.isNullOrBlank()) {
                    throw IllegalStateException(res.error ?: "Gagal mengekstrak ${entry.name}")
                }
                val extracted = File(res.extractedPath)
                if (extracted.exists() && extracted.isFile) {
                    extractedFiles.add(extracted)
                }
            }
            if (extractedFiles.isEmpty()) {
                throw IllegalStateException(context.getString(R.string.apk_install_no_apk))
            }

            val installer = context.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            val totalSize = extractedFiles.sumOf { it.length() }
            if (totalSize > 0L) params.setSize(totalSize)

            val sessionId = installer.createSession(params)
            val session = installer.openSession(sessionId)
            try {
                val usedNames = HashSet<String>(extractedFiles.size)
                extractedFiles.forEachIndexed { idx, apk ->
                    onProgress?.invoke(context.getString(R.string.apk_install_streaming, apk.name))
                    val safeName = uniqueSafeSessionEntryName(apk.name, idx, usedNames)
                    val apkSize = apk.length().takeIf { it > 0L } ?: -1L
                    FileInputStream(apk).use { input ->
                        streamToSession(session, safeName, apkSize, input)
                    }
                }
                commitSession(context, session, sessionId)
                return sessionId
            } catch (e: Throwable) {
                runCatching { session.abandon() }
                throw e
            } finally {
                runCatching { session.close() }
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    private fun streamToSession(
        session: PackageInstaller.Session,
        safeApkName: String,
        sizeBytes: Long,
        input: InputStream
    ) {
        val buffer = ByteArray(IO_BUF_SIZE)
        session.openWrite(safeApkName, 0L, sizeBytes).use { out ->
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                out.write(buffer, 0, read)
            }
            session.fsync(out)
        }
    }

    private fun commitSession(
        context: Context,
        session: PackageInstaller.Session,
        sessionId: Int
    ) {
        val callbackIntent = Intent(context.applicationContext, ApkInstallReceiver::class.java)
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val pendingIntent = PendingIntent.getBroadcast(
            context.applicationContext,
            sessionId,
            callbackIntent,
            flags
        )
        session.commit(pendingIntent.intentSender)
    }

    private fun uniqueSafeSessionEntryName(
        rawName: String,
        index: Int,
        usedNames: MutableSet<String>
    ): String {
        val cleaned = unsafeSessionChars.replace(rawName, "_")
            .trim('_')
            .ifEmpty { "split_$index.apk" }
        val base = if (cleaned.lowercase(Locale.ROOT).endsWith(".apk")) cleaned else "$cleaned.apk"
        if (usedNames.add(base)) return base
        val prefixed = "${index}_$base"
        usedNames.add(prefixed)
        return prefixed
    }
}
