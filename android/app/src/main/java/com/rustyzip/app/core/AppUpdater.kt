package com.rustyzip.app.core

import android.content.Context
import android.os.Build
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import kotlin.coroutines.coroutineContext

data class CompanionApkAsset(
    val fileName: String,
    val downloadUrl: String,
    val sizeBytes: Long
)

data class CompanionAppUpdate(
    val id: String,
    val name: String,
    val packageName: String,
    val installedVersion: String,
    val latestVersion: String?,
    val hasUpdate: Boolean,
    val downloadUrl: String?,
    val releaseUrl: String,
    val error: String? = null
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

    const val PKG_ARTEMIS = "com.limelight.noir"
    const val PKG_MOONLIGHT_LEGACY = "com.limelight"
    const val PKG_RUSTDESK = "com.carriez.flutter_hbb"
    const val REPO_ARTEMIS = "ClassicOldSong/moonlight-android"
    const val REPO_RUSTDESK = "rustdesk/rustdesk"
    const val URL_ARTEMIS_RELEASES = "https://github.com/ClassicOldSong/moonlight-android/releases/latest"
    const val URL_RUSTDESK_RELEASES = "https://github.com/rustdesk/rustdesk/releases/latest"

    private const val LATEST_RELEASE_API = "https://api.github.com/repos/MorteVoces/RustyZip/releases/latest"
    private const val RELEASES_FALLBACK_URL = "https://github.com/MorteVoces/RustyZip/releases"
    private const val DOWNLOAD_BUF_SIZE = 64 * 1024
    private const val MAX_DOWNLOAD_RETRIES = 8
    private const val MAX_REDIRECTS = 6
    private const val ADDON_CACHE_TTL_MS = 10L * 60L * 1000L

    private val TRUSTED_DOWNLOAD_HOSTS = setOf(
        "github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com"
    )

    private val ADDON_VERSION_REGEX = Regex("""^(?:[a-zA-Z]+[-_ ])*[vV]?(\d+(?:\.\d+)*)""")
    private val X86_TOKEN_REGEX = Regex("""(^|[^a-z0-9])x86([^a-z0-9]|$)""")

    private data class AddonSpec(
        val id: String,
        val name: String,
        val packageName: String,
        val repo: String,
        val releaseUrl: String,
        val picker: (List<CompanionApkAsset>) -> CompanionApkAsset?
    )

    @Volatile
    private var cachedAddonUpdates: List<CompanionAppUpdate>? = null

    @Volatile
    private var cachedAddonTimestampMs: Long = 0L

    @Volatile
    private var cachedAddonKey: String = ""

    /**
     * Strictly allows HTTPS GitHub release & CDN hosts to prevent open-redirect or rogue host downloads.
     */
    fun isTrustedDownloadUrl(url: String): Boolean {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return false
        return runCatching {
            val uri = URI(trimmed)
            val scheme = uri.scheme?.lowercase() ?: return false
            val host = uri.host?.lowercase() ?: return false
            scheme == "https" && uri.userInfo == null && host in TRUSTED_DOWNLOAD_HOSTS
        }.getOrDefault(false)
    }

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

    /**
     * Pure JVM-testable companion add-on version comparison.
     * Handles `v` prefixes, `v1.2.3-artemis`, `artemis-v1.4.0`, and plain semver like `1.3.9`.
     */
    fun isNewerAddonVersion(installed: String, latest: String): Boolean {
        val installedParts = parseAddonVersionSegments(installed)
        val latestParts = parseAddonVersionSegments(latest)
        if (installedParts.isEmpty() || latestParts.isEmpty()) return false
        val maxLen = maxOf(installedParts.size, latestParts.size)
        for (i in 0 until maxLen) {
            val l = latestParts.getOrElse(i) { 0 }
            val cur = installedParts.getOrElse(i) { 0 }
            if (l > cur) return true
            if (l < cur) return false
        }
        return false
    }

    private fun parseAddonVersionSegments(raw: String): List<Int> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return emptyList()
        val match = ADDON_VERSION_REGEX.find(trimmed) ?: return emptyList()
        return match.groupValues[1].split('.').mapNotNull { it.toIntOrNull() }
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
                                val candidateUrl = asset.optString("browser_download_url", "").trim()
                                if (isTrustedDownloadUrl(candidateUrl)) {
                                    apkUrl = candidateUrl
                                    apkSize = asset.optLong("size", 0L)
                                    break
                                }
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
     * (e.g. `ClassicOldSong/moonlight-android`, `rustdesk/rustdesk`) and picks the best APK.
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
                val apkAssets = parseApkAssets(json)
                preferredAssetPicker(apkAssets)
                    ?: throw IllegalStateException("No compatible APK found in $repo latest release")
            } finally {
                conn.disconnect()
            }
        }
    }

    private fun parseApkAssets(json: JSONObject): List<CompanionApkAsset> {
        val assetsArr = json.optJSONArray("assets") ?: return emptyList()
        return buildList {
            for (i in 0 until assetsArr.length()) {
                val o = assetsArr.optJSONObject(i) ?: continue
                val name = o.optString("name", "").trim()
                val url = o.optString("browser_download_url", "").trim()
                val size = o.optLong("size", 0L)
                if (name.endsWith(".apk", ignoreCase = true) && isTrustedDownloadUrl(url)) {
                    add(CompanionApkAsset(name, url, size))
                }
            }
        }
    }

    /**
     * Checks GitHub `/releases/latest` in parallel for installed companion apps (Artemis & RustDesk).
     * Results are cached in memory for 10 minutes unless [force] is true.
     */
    suspend fun checkInstalledAddonUpdates(
        context: Context,
        force: Boolean = false
    ): List<CompanionAppUpdate> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val specs = listOf(
            AddonSpec(
                id = "artemis",
                name = "Artemis",
                packageName = PKG_ARTEMIS,
                repo = REPO_ARTEMIS,
                releaseUrl = URL_ARTEMIS_RELEASES,
                picker = { assets -> selectArtemisApk(assets, Build.SUPPORTED_ABIS.toList()) }
            ),
            AddonSpec(
                id = "rustdesk",
                name = "RustDesk",
                packageName = PKG_RUSTDESK,
                repo = REPO_RUSTDESK,
                releaseUrl = URL_RUSTDESK_RELEASES,
                picker = { assets -> selectRustDeskApk(assets, Build.SUPPORTED_ABIS.toList()) }
            )
        )

        val installed = specs.mapNotNull { spec ->
            val version = runCatching {
                pm.getPackageInfo(spec.packageName, 0).versionName?.trim().orEmpty()
            }.getOrNull()
            if (version.isNullOrEmpty()) null else spec to version
        }
        if (installed.isEmpty()) return@withContext emptyList()

        val cacheKey = installed.joinToString(",") { (spec, ver) -> "${spec.id}:$ver" }
        val now = System.currentTimeMillis()
        val cached = cachedAddonUpdates
        if (!force &&
            cached != null &&
            cachedAddonKey == cacheKey &&
            now - cachedAddonTimestampMs < ADDON_CACHE_TTL_MS
        ) {
            return@withContext cached
        }

        val results = coroutineScope {
            installed.map { (spec, installedVersion) ->
                async {
                    fetchCompanionUpdate(spec, installedVersion)
                }
            }.awaitAll()
        }

        if (results.none { it.error != null }) {
            cachedAddonUpdates = results
            cachedAddonKey = cacheKey
            cachedAddonTimestampMs = System.currentTimeMillis()
        }
        results
    }

    private fun fetchCompanionUpdate(
        spec: AddonSpec,
        installedVersion: String
    ): CompanionAppUpdate {
        val apiUrl = "https://api.github.com/repos/${spec.repo}/releases/latest"
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(apiUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 10_000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "RustyZip-AddonUpdater")
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("HTTP $code")
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(body)
            val tagName = json.optString("tag_name", "").trim()
                .ifBlank { json.optString("name", "").trim() }
            val releaseUrl = json.optString("html_url", spec.releaseUrl)
                .trim()
                .takeIf { it.startsWith("https://") }
                ?: spec.releaseUrl
            val apkAssets = parseApkAssets(json)
            val bestApk = spec.picker(apkAssets)
            val hasUpdate = tagName.isNotEmpty() && isNewerAddonVersion(installedVersion, tagName)

            CompanionAppUpdate(
                id = spec.id,
                name = spec.name,
                packageName = spec.packageName,
                installedVersion = installedVersion,
                latestVersion = tagName.ifEmpty { null },
                hasUpdate = hasUpdate,
                downloadUrl = bestApk?.downloadUrl,
                releaseUrl = releaseUrl,
                error = null
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Throwable) {
            CompanionAppUpdate(
                id = spec.id,
                name = spec.name,
                packageName = spec.packageName,
                installedVersion = installedVersion,
                latestVersion = null,
                hasUpdate = false,
                downloadUrl = null,
                releaseUrl = spec.releaseUrl,
                error = e.message ?: "Error"
            )
        } finally {
            conn?.disconnect()
        }
    }

    private fun isRootOnlyApkName(fileName: String): Boolean {
        val n = fileName.lowercase()
        return n.contains("root") && !n.contains("nonroot") && !n.contains("non-root")
    }

    /**
     * Picks the best Artemis (`ClassicOldSong/moonlight-android`) APK asset, preferring
     * non-root release builds matching the device ABI or universal builds (`arm64-v8a` fallback).
     */
    fun selectArtemisApk(
        assets: List<CompanionApkAsset>,
        supportedAbis: List<String> = emptyList()
    ): CompanionApkAsset? {
        val apkOnly = assets.filter { it.fileName.endsWith(".apk", ignoreCase = true) }
        if (apkOnly.isEmpty()) return null

        val nonRoot = apkOnly.filterNot { isRootOnlyApkName(it.fileName) }
        val rootFiltered = nonRoot.ifEmpty { apkOnly }

        val releaseOnly = rootFiltered.filterNot { it.fileName.contains("debug", ignoreCase = true) }
        val pool = releaseOnly.ifEmpty { rootFiltered }

        val abiTokens = supportedAbis.map { it.lowercase() }
        val knownAbis = listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")

        fun score(asset: CompanionApkAsset): Int {
            val n = asset.fileName.lowercase()
            var s = 0
            if (n.contains("nonroot") || n.contains("non-root")) s += 40
            if (n.contains("artemis")) s += 20
            if (n.contains("release") && !n.contains("pre-release")) s += 10
            if (n.contains("fold")) s -= 10

            val matchedAbi = abiTokens.any { abi ->
                when {
                    abi.contains("arm64") || abi.contains("aarch64") ->
                        n.contains("arm64") || n.contains("aarch64")
                    abi.contains("armeabi-v7a") || abi.contains("armv7") ->
                        n.contains("armeabi-v7a") || n.contains("armv7")
                    abi.contains("x86_64") -> n.contains("x86_64")
                    abi == "x86" -> X86_TOKEN_REGEX.containsMatchIn(n)
                    else -> false
                }
            }
            val hasSpecificAbi = knownAbis.any { abi ->
                if (abi == "x86") X86_TOKEN_REGEX.containsMatchIn(n) else n.contains(abi)
            } || n.contains("aarch64") || n.contains("armv7")

            when {
                matchedAbi -> s += 110
                n.contains("universal") -> s += 100
                !hasSpecificAbi -> s += 95
                n.contains("arm64") || n.contains("aarch64") -> s += if (abiTokens.isEmpty()) 90 else 10
                else -> s -= 50
            }
            return s
        }

        return pool.maxByOrNull { score(it) }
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

    private fun openTrustedConnection(initialUrl: String, existingBytes: Long): HttpURLConnection {
        var currentUrl = initialUrl
        for (hop in 0..MAX_REDIRECTS) {
            if (!isTrustedDownloadUrl(currentUrl)) {
                throw SecurityException("Untrusted download host: $currentUrl")
            }
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = 15_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", "RustyZip-Updater")
                if (existingBytes > 0L) {
                    setRequestProperty("Range", "bytes=$existingBytes-")
                }
            }
            val code = try {
                conn.responseCode
            } catch (e: Throwable) {
                conn.disconnect()
                throw e
            }
            if (code in setOf(301, 302, 303, 307, 308)) {
                val location = conn.getHeaderField("Location")?.trim()
                conn.disconnect()
                if (location.isNullOrEmpty()) {
                    throw IOException("Redirect without Location header (HTTP $code)")
                }
                currentUrl = URL(URL(currentUrl), location).toString()
                continue
            }
            return conn
        }
        throw IOException("Too many redirects")
    }

    suspend fun downloadApkUpdate(
        context: Context,
        url: String,
        fileName: String,
        expectedSizeBytes: Long = 0L,
        onProgress: (Long, Long) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            if (!isTrustedDownloadUrl(url)) {
                throw SecurityException("Untrusted download host: $url")
            }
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

                val conn = openTrustedConnection(url, existingBytes)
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
                } catch (se: SecurityException) {
                    throw se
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
