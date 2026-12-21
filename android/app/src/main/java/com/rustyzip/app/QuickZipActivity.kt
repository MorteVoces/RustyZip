package com.rustyzip.app

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.fragment.app.FragmentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.rustyzip.app.core.AppArchiveJobRunner
import com.rustyzip.app.core.ArchiveJobState
import com.rustyzip.app.core.CacheManager
import com.rustyzip.app.core.ExternalLauncher
import com.rustyzip.app.core.Formatters
import com.rustyzip.app.core.RprPrefs
import com.rustyzip.app.core.StorageModule
import com.rustyzip.app.ui.components.CompressSheetContent
import com.rustyzip.app.ui.theme.RustyZipTheme
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Translucent Share Sheet receiver (ACTION_SEND / ACTION_SEND_MULTIPLE).
 * Uses the shared [AppArchiveJobRunner] for background Foreground Service progress + cancellation.
 */
class QuickZipActivity : FragmentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val sharedUris = extractSharedUris(intent)
        if (sharedUris.isEmpty()) {
            Toast.makeText(this, "Tidak ada file yang dibagikan", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        setContent {
            val themeOption = remember { RprPrefs.getTheme(this@QuickZipActivity) }
            val surfaceMode = remember { RprPrefs.getSurfaceMode(this@QuickZipActivity) }
            RustyZipTheme(themeOption = themeOption, surfaceMode = surfaceMode) {
                QuickZipSheetHost(uris = sharedUris)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun extractSharedUris(intent: Intent?): List<Uri> {
        if (intent == null) return emptyList()
        return when (intent.action) {
            Intent.ACTION_SEND -> {
                val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                listOfNotNull(uri)
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val uris = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
                }
                uris ?: emptyList()
            }
            else -> emptyList()
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun QuickZipSheetHost(uris: List<Uri>) {
        val scope = rememberCoroutineScope()
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        val jobState by AppArchiveJobRunner.state.collectAsState()

        var isStaging by remember { mutableStateOf(true) }
        var stageDir by remember { mutableStateOf<File?>(null) }
        var stagedFiles by remember { mutableStateOf<List<File>>(emptyList()) }

        var completedArchive by remember { mutableStateOf<File?>(null) }
        var completedSize by remember { mutableStateOf(0L) }
        var completedDedupSavedBytes by remember { mutableStateOf(0L) }
        var errorMessage by remember { mutableStateOf<String?>(null) }

        LaunchedEffect(uris) {
            val (dir, files) = CacheManager.resolveUrisForCompress(this@QuickZipActivity, uris)
            stageDir = dir
            stagedFiles = files
            isStaging = false
            if (files.isEmpty()) {
                errorMessage = "Gagal membaca file yang dibagikan"
            }
        }

        fun cleanupAndFinish() {
            stageDir?.deleteRecursively()
            AppArchiveJobRunner.clearState()
            finish()
        }

        val runningJob = jobState as? ArchiveJobState.Running

        Box(modifier = Modifier.fillMaxSize()) {
            ModalBottomSheet(
                onDismissRequest = { if (runningJob == null) cleanupAndFinish() },
                sheetState = sheetState
            ) {
                when {
                    isStaging -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(32.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            CircularProgressIndicator()
                            Spacer(Modifier.height(12.dp))
                            Text("Menyiapkan ${uris.size} file...")
                        }
                    }
                    runningJob != null -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = runningJob.title,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(Modifier.height(14.dp))
                            if (runningJob.total > 0) {
                                LinearProgressIndicator(
                                    progress = {
                                        (runningJob.current.toFloat() / runningJob.total.toFloat()).coerceIn(0f, 1f)
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Spacer(Modifier.height(8.dp))
                                Text("${runningJob.current} / ${runningJob.total} file")
                            } else {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = runningJob.currentFile,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.height(12.dp))
                            TextButton(onClick = { AppArchiveJobRunner.cancelCurrentJob() }) {
                                Text("Batal")
                            }
                        }
                    }
                    completedArchive != null -> {
                        val archive = completedArchive!!
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp)
                                .padding(bottom = 28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(56.dp)
                            )
                            Spacer(Modifier.height(12.dp))
                            Text(
                                text = "Arsip Berhasil Dibuat!",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "${archive.name}\n${Formatters.formatSize(completedSize)} • ${StorageModule.relativePath(archive.parentFile ?: StorageModule.storageRoot)}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                            if (completedDedupSavedBytes > 0L) {
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = stringResource(
                                        R.string.result_dedup_saved,
                                        Formatters.formatSize(completedDedupSavedBytes)
                                    ),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            Spacer(Modifier.height(20.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        val parts = StorageModule.expandSplitPartsForShare(listOf(archive))
                                        ExternalLauncher.shareFiles(this@QuickZipActivity, parts).onFailure {
                                            Toast.makeText(
                                                this@QuickZipActivity,
                                                "Gagal membagikan file",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.Share, null, Modifier.size(18.dp))
                                    Spacer(Modifier.size(6.dp))
                                    Text("Bagikan")
                                }
                                Button(
                                    onClick = {
                                        val openIntent = Intent(this@QuickZipActivity, MainActivity::class.java).apply {
                                            putExtra("open_archive_path", archive.absolutePath)
                                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        }
                                        startActivity(openIntent)
                                        cleanupAndFinish()
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("Buka")
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(
                                onClick = ::cleanupAndFinish,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Selesai")
                            }
                        }
                    }
                    errorMessage != null -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = errorMessage ?: "Terjadi kesalahan",
                                color = MaterialTheme.colorScheme.error
                            )
                            Spacer(Modifier.height(16.dp))
                            Button(onClick = ::cleanupAndFinish) { Text("Tutup") }
                        }
                    }
                    else -> {
                        val defaultName = if (stagedFiles.size == 1) {
                            stagedFiles.first().nameWithoutExtension
                        } else {
                            "Arsip_${SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())}"
                        }
                        CompressSheetContent(
                            itemCount = stagedFiles.size,
                            defaultName = defaultName,
                            defaultDestDir = RprPrefs.getLastDestDir(this@QuickZipActivity),
                            onDismiss = ::cleanupAndFinish,
                            onStartCompress = { cfg ->
                                RprPrefs.setLastDestDir(this@QuickZipActivity, cfg.destDir)
                                scope.launch {
                                    val targetParent = if (cfg.splitSizeBytes > 0L && cfg.autoSubfolderOnSplit) {
                                        File(cfg.destDir, cfg.archiveName).apply { mkdirs() }
                                    } else {
                                        cfg.destDir
                                    }
                                    val outFile = StorageModule.uniqueTarget(targetParent, "${cfg.archiveName}.${cfg.format}")
                                    val res = AppArchiveJobRunner.runCompressPro(
                                        context = this@QuickZipActivity,
                                        title = "Mengompres (${cfg.format.uppercase()})...",
                                        inputPaths = stagedFiles.map { it.absolutePath },
                                        outputPath = outFile.absolutePath,
                                        format = cfg.format,
                                        mode = cfg.mode,
                                        password = cfg.password,
                                        splitSizeBytes = cfg.splitSizeBytes,
                                        recoveryPercent = cfg.recoveryPercent,
                                        autoVerify = cfg.autoVerify,
                                        deleteSourceAfterVerified = cfg.deleteSourceAfterVerified,
                                        stripExifMetadata = cfg.stripExifMetadata,
                                        optimizePngLossless = cfg.optimizePngLossless,
                                        shredSourceAfterVerified = cfg.shredSourceAfterVerified
                                    )
                                    stageDir?.deleteRecursively()
                                    AppArchiveJobRunner.clearState()
                                    when {
                                        res.ok -> {
                                            completedArchive = res.outputPath?.let { File(it) } ?: outFile
                                            completedSize = res.outputSize
                                            completedDedupSavedBytes = res.dedupSavedBytes
                                        }
                                        res.cancelled -> {
                                            Toast.makeText(
                                                this@QuickZipActivity,
                                                "Kompresi dibatalkan",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                            cleanupAndFinish()
                                        }
                                        else -> {
                                            errorMessage = res.error ?: "Gagal mengompres file"
                                        }
                                    }
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}
