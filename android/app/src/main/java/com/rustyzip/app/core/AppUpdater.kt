package com.rustyzip.app.core

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class ReleaseInfo(
    val tagName: String,
    val versionName: String,
    val releaseNotes: String,
    val apkDownloadUrl: String?,
    val apkSizeBytes: Long,
    val htmlUrl: String
)

sealed class UpdateCheckResult {
    data class UpdateAvailable(val release: ReleaseInfo) : UpdateCheckResult()
    data class UpToDate(val currentVersion: String) : UpdateCheckResult()
}

/**
 * Lightweight GitHub Releases self-updater using standard [HttpURLConnection] (zero extra dependencies).
 */
object AppUpdater {

    private const val LATEST_RELEASE_API = "https://api.github.com/repos/MorteVoces/RustyZip/releases/latest"
    private const val RELEASES_FALLBACK_URL = "https://github.com/MorteVoces/RustyZip/releases"
    private const val DOWNLOAD_BUF_SIZE = 64 * 1024

    /**
     * Pure JVM-testable semantic version comparison (e.g., `"v1.2.0"` > `"1.1.0"`).
     * Strips leading `v`/`V` and ignores any pre-release/build suffix (`-rc1`, `+build`).
     */
    fun isNewerVersion(remoteVersion: String, currentVersion: String): Boolean {
        val remoteParts = parseVersionSegments(remoteVersion)
        val currentParts = parseVersionSegments(currentVersion)
        if (remoteParts.isEmpty() || currentParts.isEmpty()) return false
        val maxLen = maxOf(remoteParts.size, currentParts.size)
        for (i in 0 until maxLen) {
            val r = remoteParts.getOrElse(i) { 0 }
            val c = currentParts.getOrElse(i) { 0 }
            if (r > c) return true
            if (r < c) return false
        }
        return false
    }

    private fun parseVersionSegments(raw: String): List<Int> {
        val cleaned = raw.trim()
            .removePrefix("v")
            .removePrefix("V")
            .substringBefore('-')
            .substringBefore('+')
        if (cleaned.isEmpty()) return emptyList()
        return cleaned.split('.').mapNotNull { seg -> seg.trim().toIntOrNull() }
    }

    suspend fun checkLatestRelease(currentVersion: String): Result<UpdateCheckResult> =
        withContext(Dispatchers.IO) {
            runCatching {
                val conn = (URL(LATEST_RELEASE_API).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 10_000
                    readTimeout = 10_000
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("User-Agent", "RustyZip/$currentVersion")
                }
                try {
                    val code = conn.responseCode
                    if (code !in 200..299) {
                        throw IllegalStateException("HTTP $code")
                    }
                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                    val json = JSONObject(body)
                    val tagName = json.optString("tag_name", "").trim()
                    val versionName = tagName.removePrefix("v").removePrefix("V")
                    val releaseNotes = json.optString("body", "").trim()
                    val htmlUrl = json.optString("html_url", RELEASES_FALLBACK_URL)
                        .ifBlank { RELEASES_FALLBACK_URL }

                    var apkUrl: String? = null
                    var apkSize = 0L
                    val assets = json.optJSONArray("assets")
                    if (assets != null) {
                        for (i in 0 until assets.length()) {
                            val asset = assets.optJSONObject(i) ?: continue
                            val assetName = asset.optString("name", "")
                            if (assetName.endsWith(".apk", ignoreCase = true)) {
                                apkUrl = asset.optString("browser_download_url", "").ifBlank { null }
                                apkSize = asset.optLong("size", 0L)
                                break
                            }
                        }
                    }

                    if (isNewerVersion(versionName, currentVersion)) {
                        UpdateCheckResult.UpdateAvailable(
                            ReleaseInfo(
                                tagName = tagName,
                                versionName = versionName,
                                releaseNotes = releaseNotes,
                                apkDownloadUrl = apkUrl,
                                apkSizeBytes = apkSize,
                                htmlUrl = htmlUrl
                            )
                        )
                    } else {
                        UpdateCheckResult.UpToDate(currentVersion)
                    }
                } finally {
                    conn.disconnect()
                }
            }
        }

    suspend fun downloadApkUpdate(
        context: Context,
        url: String,
        fileName: String,
        onProgress: (Long, Long) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
            val safeName = fileName.ifBlank { "RustyZip-update.apk" }
            val tempFile = File(updatesDir, "$safeName.tmp")
            val finalFile = File(updatesDir, safeName)
            if (tempFile.exists()) tempFile.delete()

            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = true
                connectTimeout = 15_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", "RustyZip-Updater")
            }
            try {
                val code = conn.responseCode
                if (code !in 200..299) {
                    throw IllegalStateException("HTTP $code")
                }
                val totalBytes = conn.contentLengthLong.coerceAtLeast(0L)
                var downloaded = 0L
                val buffer = ByteArray(DOWNLOAD_BUF_SIZE)

                conn.inputStream.use { input ->
                    FileOutputStream(tempFile).use { output ->
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            onProgress(downloaded, totalBytes)
                        }
                        output.flush()
                    }
                }

                if (finalFile.exists()) finalFile.delete()
                if (!tempFile.renameTo(finalFile)) {
                    tempFile.copyTo(finalFile, overwrite = true)
                    tempFile.delete()
                }
                finalFile
            } catch (e: Throwable) {
                tempFile.delete()
                throw e
            } finally {
                conn.disconnect()
            }
        }
    }
}
