package com.rustyzip.app.core

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

data class InstalledAppInfo(
    val appName: String,
    val packageName: String,
    val versionName: String,
    val totalSizeBytes: Long,
    val isSystemApp: Boolean,
    val apkFiles: List<File>
) {
    val isSplitApk: Boolean
        get() = apkFiles.size > 1
}

/**
 * Fast installed app scanner and lazy LRU icon cache for App Backup (Zip Installed Apps).
 */
object AppBackupManager {

    private val iconCache = LruCache<String, Drawable>(120)
    private val illegalCharsRegex = Regex("""[\\/:*?"<>|\s]+""")
    private val multiUnderscoreRegex = Regex("""_+""")

    val defaultBackupDir: File
        get() = File(StorageModule.storageRoot, "Download/RustyZip/Apps")

    /**
     * Scans installed applications on [Dispatchers.IO], collecting base + split APKs,
     * computing total APK size, reading versionName, and sorting alphabetically by app name.
     */
    suspend fun loadInstalledApps(context: Context): List<InstalledAppInfo> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val apps = getInstalledApplicationsCompat(pm)
        val result = ArrayList<InstalledAppInfo>(apps.size)

        for (appInfo in apps) {
            val apkFiles = collectReadableApkFiles(appInfo)
            if (apkFiles.isEmpty()) continue

            val totalSize = apkFiles.sumOf { it.length() }
            val label = runCatching {
                pm.getApplicationLabel(appInfo).toString().trim()
            }.getOrDefault("").ifEmpty { appInfo.packageName }

            val versionName = runCatching {
                getPackageVersionNameCompat(pm, appInfo.packageName)
            }.getOrDefault("")

            val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0

            result.add(
                InstalledAppInfo(
                    appName = label,
                    packageName = appInfo.packageName,
                    versionName = versionName,
                    totalSizeBytes = totalSize,
                    isSystemApp = isSystem,
                    apkFiles = apkFiles
                )
            )
        }

        result.sortWith(compareBy { it.appName.lowercase(Locale.ROOT) })
        result
    }

    /**
     * Returns the app icon from a 120-entry [LruCache], loading from [PackageManager] on cache miss.
     * Safe to invoke from [Dispatchers.IO] for smooth 60fps scrolling across 300+ apps.
     */
    fun loadIconCached(context: Context, packageName: String): Drawable? {
        synchronized(iconCache) {
            iconCache.get(packageName)?.let { return it }
        }
        val loaded = runCatching {
            context.packageManager.getApplicationIcon(packageName)
        }.getOrNull() ?: return null
        synchronized(iconCache) {
            iconCache.put(packageName, loaded)
        }
        return loaded
    }

    /**
     * Pure JVM-testable helper producing a clean archive base filename such as `WhatsApp_v2.26.1`.
     */
    fun sanitizeAppArchiveName(appName: String, versionName: String): String {
        val cleanApp = illegalCharsRegex.replace(appName.trim(), "_")
            .let { multiUnderscoreRegex.replace(it, "_") }
            .trim('_', '.')
            .ifEmpty { "App" }

        val rawVersion = versionName.trim()
            .removePrefix("v")
            .removePrefix("V")
            .trim()
        val cleanVersion = illegalCharsRegex.replace(rawVersion, "_")
            .let { multiUnderscoreRegex.replace(it, "_") }
            .trim('_', '.')

        return if (cleanVersion.isNotEmpty()) {
            "${cleanApp}_v$cleanVersion"
        } else {
            cleanApp
        }
    }

    private fun collectReadableApkFiles(appInfo: ApplicationInfo): List<File> {
        val paths = LinkedHashSet<String>()
        appInfo.publicSourceDir?.takeIf { it.isNotBlank() }?.let { paths.add(it) }
        appInfo.splitPublicSourceDirs?.forEach { splitPath ->
            if (!splitPath.isNullOrBlank()) {
                paths.add(splitPath)
            }
        }
        return paths.mapNotNull { path ->
            val file = File(path)
            if (file.exists() && file.isFile && file.canRead()) file else null
        }
    }

    private fun getInstalledApplicationsCompat(pm: PackageManager): List<ApplicationInfo> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.getInstalledApplications(0)
        }
    }

    private fun getPackageVersionNameCompat(pm: PackageManager, packageName: String): String {
        val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(packageName, 0)
        }
        return pkgInfo.versionName ?: ""
    }
}
