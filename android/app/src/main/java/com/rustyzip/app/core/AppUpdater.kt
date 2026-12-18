package com.rustyzip.app.core

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.coroutineContext

data class CompanionApkAsset(
    val fileName: String,
    val downloadUrl: String,
    val sizeBytes: Long
)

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
    private const val MAX_DOWNLOAD_RETRIES = 8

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

    /**
     * Queries GitHub Releases latest endpoint for any third-party companion repo
     * (e.g. `moonlight-stream/moonlight-android`, `rustdesk/rustdesk`) and picks the best APK.
     */
    suspend fun fetchLatestRepoApk(
        repo: String,
        preferredAssetPicker: (List<CompanionApkAsset>) -> CompanionApkAsset?
    ): Result<CompanionApkAsset> = withContext(Dispatchers.IO) {
        runCatching {
            val apiUrl = "https://api.github.com/repos/$repo/releases/latest"
            val conn = (URL(apiUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 10_000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "RustyZip-CompanionDownloader")
            }
            try {
                val code = conn.responseCode
                if (code !in 200..299) {
                    throw IllegalStateException("HTTP $code")
                }
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val json = JSONObject(body)
                val assetsArr = json.optJSONArray("assets")
                val apkAssets = buildList {
                    if (assetsArr != null) {
                        for (i in 0 until assetsArr.length()) {
                            val o = assetsArr.optJSONObject(i) ?: continue
                            val name = o.optString("name", "").trim()
                            val url = o.optString("browser_download_url", "").trim()
                            val size = o.optLong("size", 0L)
                            if (name.endsWith(".apk", ignoreCase = true) && url.startsWith("https://")) {
                                add(CompanionApkAsset(name, url, size))
                            }
                        }
                    }
                }
                preferredAssetPicker(apkAssets)
                    ?: throw IllegalStateException("No compatible APK found in $repo latest release")
            } finally {
                conn.disconnect()
            }
        }
    }

    fun selectMoonlightApk(assets: List<CompanionApkAsset>): CompanionApkAsset? {
        return assets.firstOrNull { it.fileName.equals("app-nonRoot-release.apk", ignoreCase = true) }
            ?: assets.firstOrNull {
                val n = it.fileName.lowercase()
                n.contains("nonroot") || !n.contains("root")
            }
            ?: assets.firstOrNull()
    }

    fun selectRustDeskApk(
        assets: List<CompanionApkAsset>,
        supportedAbis: List<String>
    ): CompanionApkAsset? {
        val abiTokens = supportedAbis.mapNotNull { abi ->
            when {
                abi.contains("arm64", ignoreCase = true) || abi.contains("aarch64", ignoreCase = true) -> "aarch64"
                abi.contains("armeabi-v7a", ignoreCase = true) || abi.contains("armv7", ignoreCase = true) -> "armv7"
                abi.contains("x86_64", ignoreCase = true) -> "x86_64"
                else -> null
            }
        }.distinct()

        for (token in abiTokens) {
            val signed = assets.firstOrNull {
                val n = it.fileName.lowercase()
                n.contains(token) && n.contains("signed")
            }
            if (signed != null) return signed
            val any = assets.firstOrNull { it.fileName.lowercase().contains(token) }
            if (any != null) return any
        }
        return assets.firstOrNull { it.fileName.lowercase().contains("universal") }
            ?: assets.firstOrNull()
    }

    suspend fun downloadApkUpdate(
        context: Context,
        url: String,
        fileName: String,
        expectedSizeBytes: Long = 0L,
        onProgress: (Long, Long) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
            val safeName = fileName.ifBlank { "RustyZip-update.apk" }
            val partFile = File(updatesDir, "$safeName.part")
            val finalFile = File(updatesDir, safeName)

            // Reuse already completed download if size matches
            if (finalFile.exists() && expectedSizeBytes > 0L && finalFile.length() == expectedSizeBytes) {
                onProgress(expectedSizeBytes, expectedSizeBytes)
                return@runCatching finalFile
            }
            // Discard corrupted/oversized partial file
            if (partFile.exists() && expectedSizeBytes > 0L && partFile.length() > expectedSizeBytes) {
                partFile.delete()
            }

            var lastError: Throwable? = null
            var lastEmitMs = 0L
            fun emitProgress(cur: Long, tot: Long, force: Boolean = false) {
                val now = System.currentTimeMillis()
                if (force || now - lastEmitMs >= 80L) {
                    lastEmitMs = now
                    onProgress(cur, tot)
                }
            }

            for (attempt in 0..MAX_DOWNLOAD_RETRIES) {
                coroutineContext.ensureActive()
                val existingBytes = if (partFile.exists()) partFile.length() else 0L
                if (expectedSizeBytes > 0L && existingBytes == expectedSizeBytes) {
                    break
                }
                emitProgress(existingBytes, expectedSizeBytes, force = true)

                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    instanceFollowRedirects = true
                    connectTimeout = 15_000
                    readTimeout = 30_000
                    setRequestProperty("User-Agent", "RustyZip-Updater")
                    if (existingBytes > 0L) {
                        setRequestProperty("Range", "bytes=$existingBytes-")
                    }
                }
                try {
                    val code = conn.responseCode
                    if (code == 416) {
                        partFile.delete()
                        continue
                    }
                    if (code !in 200..299) {
                        if (code in 500..599 || code == 429) {
                            throw IOException("HTTP $code")
                        }
                        if (code == 404) partFile.delete()
                        throw IllegalStateException("HTTP $code")
                    }

                    val isPartial = code == HttpURLConnection.HTTP_PARTIAL && existingBytes > 0L
                    val contentLen = conn.contentLengthLong.coerceAtLeast(0L)
                    val totalFromRange = conn.getHeaderField("Content-Range")
                        ?.substringAfter('/', "")
                        ?.trim()
                        ?.toLongOrNull()
                        ?.takeIf { it > 0L }
                    val totalBytes = when {
                        totalFromRange != null -> totalFromRange
                        isPartial && contentLen > 0L -> existingBytes + contentLen
                        contentLen > 0L -> contentLen
                        expectedSizeBytes > 0L -> expectedSizeBytes
                        else -> 0L
                    }

                    var downloaded = if (isPartial) existingBytes else 0L
                    val buffer = ByteArray(DOWNLOAD_BUF_SIZE)
                    conn.inputStream.use { input ->
                        FileOutputStream(partFile, isPartial).use { output ->
                            while (true) {
                                coroutineContext.ensureActive()
                                val read = input.read(buffer)
                                if (read <= 0) break
                                output.write(buffer, 0, read)
                                downloaded += read
                                emitProgress(downloaded, totalBytes)
                            }
                            output.flush()
                        }
                    }

                    if (totalBytes > 0L && downloaded < totalBytes) {
                        throw IOException("Connection interrupted ($downloaded / $totalBytes bytes)")
                    }
                    if (expectedSizeBytes > 0L && downloaded != expectedSizeBytes) {
                        throw IOException("Incomplete download ($downloaded / $expectedSizeBytes bytes)")
                    }

                    emitProgress(downloaded, totalBytes.coerceAtLeast(downloaded), force = true)
                    lastError = null
                    break
                } catch (ce: CancellationException) {
                    throw ce
                } catch (ise: IllegalStateException) {
                    throw ise
                } catch (e: Throwable) {
                    lastError = e
                    if (attempt < MAX_DOWNLOAD_RETRIES) {
                        val backoffMs = (1000L shl attempt.coerceAtMost(3)).coerceAtMost(8000L)
                        delay(backoffMs)
                    }
                } finally {
                    conn.disconnect()
                }
            }

            if (lastError != null) {
                throw lastError
            }
            if (!partFile.exists() || partFile.length() == 0L) {
                throw IOException("Downloaded APK is empty")
            }

            if (finalFile.exists()) finalFile.delete()
            if (!partFile.renameTo(finalFile)) {
                partFile.copyTo(finalFile, overwrite = true)
                partFile.delete()
            }
            finalFile
        }
    }
}
