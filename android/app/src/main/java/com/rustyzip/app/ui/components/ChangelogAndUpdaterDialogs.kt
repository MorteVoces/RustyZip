package com.rustyzip.app.ui.components

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.rustyzip.app.R
import com.rustyzip.app.core.AppUpdater
import com.rustyzip.app.core.Formatters
import com.rustyzip.app.core.ReleaseInfo
import kotlinx.coroutines.launch
import java.io.File

data class ChangelogRelease(
    val version: String,
    val date: String,
    val items: List<String>
)

private val releaseHeaderRegex = Regex("""^##\s+\[?([^\]\s]+)\]?(?:\s*-\s*(.+))?$""")
private val markdownBoldRegex = Regex("""\*\*(.+?)\*\*""")
private val markdownCodeRegex = Regex("""`([^`]+)`""")

fun parseChangelogMarkdown(markdown: String): List<ChangelogRelease> {
    val releases = mutableListOf<ChangelogRelease>()
    var currentVersion: String? = null
    var currentDate = ""
    var currentItems = mutableListOf<String>()

    fun flush() {
        val ver = currentVersion ?: return
        releases.add(ChangelogRelease(version = ver, date = currentDate, items = currentItems.toList()))
    }

    for (rawLine in markdown.lineSequence()) {
        val line = rawLine.trim()
        if (line.startsWith("## ")) {
            val match = releaseHeaderRegex.matchEntire(line)
            if (match != null) {
                flush()
                currentVersion = match.groupValues[1].trim()
                currentDate = match.groupValues.getOrElse(2) { "" }.trim()
                currentItems = mutableListOf()
                continue
            }
        }
        if (currentVersion != null && (line.startsWith("- ") || line.startsWith("* "))) {
            val cleaned = line.drop(2)
                .replace(markdownBoldRegex, "$1")
                .replace(markdownCodeRegex, "$1")
                .trim()
            if (cleaned.isNotEmpty()) {
                currentItems.add(cleaned)
            }
        }
    }
    flush()
    return releases
}

@Composable
fun ChangelogDialog(
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val releases = remember {
        val raw = runCatching {
            context.assets.open("changelog.md").bufferedReader().use { it.readText() }
        }.getOrNull()
        if (!raw.isNullOrBlank()) {
            parseChangelogMarkdown(raw)
        } else {
            listOf(
                ChangelogRelease(
                    version = "1.1.0",
                    date = "2026-12-16",
                    items = listOf(
                        "Instant tab switching (< 16 ms) with zero Main-Thread disk I/O.",
                        "Ultra-fast MediaStore.Files archive scanner & File Manager category filters.",
                        "App Backup & direct-streaming APK/APKS/XAPK/ZIP installer.",
                        "Dedicated full-screen Settings, in-app Changelog, and GitHub Releases self-updater."
                    )
                )
            )
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Default.History,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = { Text(stringResource(R.string.changelog_title), fontWeight = FontWeight.Bold) },
        text = {
            if (releases.isEmpty()) {
                Text(
                    text = stringResource(R.string.changelog_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(releases, key = { "${it.version}_${it.date}" }) { rel ->
                        OutlinedCard(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.primaryContainer,
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Text(
                                            text = "v${rel.version}",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                        )
                                    }
                                    if (rel.date.isNotBlank()) {
                                        Text(
                                            text = rel.date,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                    rel.items.forEach { bullet ->
                                        Row(modifier = Modifier.fillMaxWidth()) {
                                            Text(
                                                text = "• ",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.primary,
                                                fontWeight = FontWeight.Bold
                                            )
                                            Text(
                                                text = bullet,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) {
                Text(stringResource(R.string.action_close))
            }
        }
    )
}

@Composable
fun UpdateAvailableDialog(
    release: ReleaseInfo,
    onInstallApk: (File) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var isDownloading by remember { mutableStateOf(false) }
    var downloadedBytes by remember { mutableLongStateOf(0L) }
    var totalBytes by remember { mutableLongStateOf(release.apkSizeBytes) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val cleanedNotes = remember(release.releaseNotes) {
        release.releaseNotes
            .replace(markdownBoldRegex, "$1")
            .replace(markdownCodeRegex, "$1")
            .trim()
    }

    AlertDialog(
        onDismissRequest = { if (!isDownloading) onDismiss() },
        icon = {
            Icon(
                imageVector = Icons.Default.SystemUpdate,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = { Text(stringResource(R.string.update_available_title), fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.update_new_version, release.versionName),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                    if (release.apkSizeBytes > 0L) {
                        Text(
                            text = Formatters.formatSize(release.apkSizeBytes),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (cleanedNotes.isNotBlank()) {
                    OutlinedCard(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 220.dp)
                                .verticalScroll(rememberScrollState())
                                .padding(12.dp)
                        ) {
                            Text(
                                text = cleanedNotes,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }

                if (isDownloading) {
                    val effectiveTotal = totalBytes.coerceAtLeast(release.apkSizeBytes)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (effectiveTotal > 0L) {
                            val progress = (downloadedBytes.toFloat() / effectiveTotal.toFloat()).coerceIn(0f, 1f)
                            LinearProgressIndicator(
                                progress = { progress },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp),
                                strokeCap = StrokeCap.Round
                            )
                            Text(
                                text = stringResource(
                                    R.string.update_downloading,
                                    Formatters.formatSize(downloadedBytes),
                                    Formatters.formatSize(effectiveTotal)
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp),
                                strokeCap = StrokeCap.Round
                            )
                        }
                    }
                }

                if (errorMessage != null) {
                    Text(
                        text = stringResource(R.string.update_download_failed, errorMessage!!),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            val downloadUrl = release.apkDownloadUrl
            if (!downloadUrl.isNullOrBlank()) {
                Button(
                    enabled = !isDownloading,
                    onClick = {
                        errorMessage = null
                        isDownloading = true
                        downloadedBytes = 0L
                        scope.launch {
                            val fileName = "RustyZip-v${release.versionName}.apk"
                            val res = AppUpdater.downloadApkUpdate(
                                context = context,
                                url = downloadUrl,
                                fileName = fileName,
                                expectedSizeBytes = release.apkSizeBytes,
                                onProgress = { cur, tot ->
                                    downloadedBytes = cur
                                    if (tot > 0L) totalBytes = tot
                                }
                            )
                            isDownloading = false
                            res.onSuccess { apkFile ->
                                onInstallApk(apkFile)
                            }.onFailure { err ->
                                errorMessage = err.message ?: "Error"
                            }
                        }
                    }
                ) {
                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.update_download_install))
                }
            } else {
                Button(
                    onClick = {
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(release.htmlUrl)))
                        }
                        onDismiss()
                    }
                ) {
                    Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.update_open_github))
                }
            }
        },
        dismissButton = {
            if (!isDownloading) {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.action_close))
                }
            }
        }
    )
}
