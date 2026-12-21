package com.rustyzip.app

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import com.rustyzip.app.core.CacheManager
import com.rustyzip.app.core.Formatters
import com.rustyzip.app.core.PairedPc
import com.rustyzip.app.core.PcLinkManager
import com.rustyzip.app.core.PcLinkSettings
import com.rustyzip.app.core.RprPrefs
import com.rustyzip.app.ui.theme.RustyZipTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Translucent Share Sheet receiver ("Send to PC" / "Kirim ke PC") for ACTION_SEND & ACTION_SEND_MULTIPLE.
 * Resolves shared URIs using the same zero-copy helper pattern as [QuickZipActivity], auto-selects the
 * last active paired PC, and streams encrypted directly to Windows via [PcLinkManager].
 */
class SendToPcActivity : FragmentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val sharedUris = extractSharedUris(intent)
        if (sharedUris.isEmpty()) {
            Toast.makeText(this, "Tidak ada file yang dibagikan", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        setContent {
            val themeOption = remember { RprPrefs.getTheme(this@SendToPcActivity) }
            val surfaceMode = remember { RprPrefs.getSurfaceMode(this@SendToPcActivity) }
            RustyZipTheme(themeOption = themeOption, surfaceMode = surfaceMode) {
                SendToPcSheetHost(uris = sharedUris)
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
    private fun SendToPcSheetHost(uris: List<Uri>) {
        val scope = rememberCoroutineScope()
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

        var isStaging by remember { mutableStateOf(true) }
        var stageDir by remember { mutableStateOf<File?>(null) }
        var stagedFiles by remember { mutableStateOf<List<File>>(emptyList()) }
        var pairedPcs by remember { mutableStateOf<List<PairedPc>>(emptyList()) }
        var selectedPc by remember { mutableStateOf<PairedPc?>(null) }
        var settings by remember { mutableStateOf(PcLinkSettings()) }
        var autoPackRzx by remember { mutableStateOf(true) }

        var isSending by remember { mutableStateOf(false) }
        var currentBytes by remember { mutableLongStateOf(0L) }
        var totalBytes by remember { mutableLongStateOf(0L) }
        var currentFile by remember { mutableStateOf("") }
        val cancelFlag = remember { AtomicBoolean(false) }

        var sentSuccessPeer by remember { mutableStateOf<String?>(null) }
        var errorMessage by remember { mutableStateOf<String?>(null) }

        LaunchedEffect(uris) {
            val loaded = withContext(Dispatchers.IO) {
                val pcs = PcLinkManager.getPairedPcs(this@SendToPcActivity)
                val active = PcLinkManager.getActivePc(this@SendToPcActivity)
                val cfg = PcLinkManager.getSettings(this@SendToPcActivity)
                Triple(pcs, active, cfg)
            }
            pairedPcs = loaded.first
            selectedPc = loaded.second ?: loaded.first.firstOrNull()
            settings = loaded.third
            autoPackRzx = loaded.third.autoPackRzx

            val (dir, files) = CacheManager.resolveUrisForCompress(this@SendToPcActivity, uris)
            stageDir = dir
            stagedFiles = files
            isStaging = false
            if (files.isEmpty()) {
                errorMessage = "Gagal membaca file yang dibagikan"
            }
        }

        fun cleanupAndFinish() {
            stageDir?.deleteRecursively()
            finish()
        }

        Box(modifier = Modifier.fillMaxSize()) {
            ModalBottomSheet(
                onDismissRequest = { if (!isSending) cleanupAndFinish() },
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
                            Text(stringResource(R.string.send_to_pc_preparing, uris.size))
                        }
                    }
                    isSending -> {
                        val targetName = selectedPc?.deviceName ?: "PC"
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = stringResource(R.string.pc_transfer_sending, targetName),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(Modifier.height(14.dp))
                            if (totalBytes > 0L) {
                                LinearProgressIndicator(
                                    progress = {
                                        (currentBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    text = "${Formatters.formatSize(currentBytes)} / ${Formatters.formatSize(totalBytes)}",
                                    style = MaterialTheme.typography.labelMedium
                                )
                            } else {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            }
                            if (currentFile.isNotBlank()) {
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = currentFile,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(Modifier.height(12.dp))
                            TextButton(onClick = { cancelFlag.set(true) }) {
                                Text(stringResource(R.string.action_cancel))
                            }
                        }
                    }
                    sentSuccessPeer != null -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp)
                                .padding(bottom = 28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(56.dp)
                            )
                            Spacer(Modifier.height(12.dp))
                            Text(
                                text = stringResource(R.string.send_to_pc_success_title),
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = stringResource(
                                    R.string.pc_transfer_sent_ok,
                                    stagedFiles.size,
                                    sentSuccessPeer!!
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                            Spacer(Modifier.height(20.dp))
                            Button(
                                onClick = ::cleanupAndFinish,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(stringResource(R.string.action_done))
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
                                text = errorMessage!!,
                                color = MaterialTheme.colorScheme.error,
                                textAlign = TextAlign.Center
                            )
                            Spacer(Modifier.height(16.dp))
                            Button(onClick = ::cleanupAndFinish) {
                                Text(stringResource(R.string.action_close))
                            }
                        }
                    }
                    pairedPcs.isEmpty() -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp)
                                .padding(bottom = 28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Computer,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(48.dp)
                            )
                            Spacer(Modifier.height(12.dp))
                            Text(
                                text = stringResource(R.string.pc_no_active_title),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = stringResource(R.string.send_to_pc_no_paired),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                            Spacer(Modifier.height(18.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                OutlinedButton(
                                    onClick = ::cleanupAndFinish,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(stringResource(R.string.action_close))
                                }
                                Button(
                                    onClick = {
                                        val openIntent = Intent(this@SendToPcActivity, MainActivity::class.java).apply {
                                            putExtra("open_tab", 3)
                                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        }
                                        startActivity(openIntent)
                                        cleanupAndFinish()
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(stringResource(R.string.send_to_pc_open_app))
                                }
                            }
                        }
                    }
                    else -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp)
                                .padding(bottom = 24.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Rounded.Computer,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(28.dp)
                                )
                                Spacer(Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.send_to_pc_title),
                                        style = MaterialTheme.typography.titleLarge,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = stringResource(R.string.send_to_pc_items_summary, stagedFiles.size),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            Text(
                                text = stringResource(R.string.send_to_pc_target_label),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                pairedPcs.forEach { pc ->
                                    FilterChip(
                                        selected = selectedPc?.deviceId == pc.deviceId,
                                        onClick = {
                                            selectedPc = pc
                                            scope.launch(Dispatchers.IO) {
                                                PcLinkManager.setActivePcId(this@SendToPcActivity, pc.deviceId)
                                            }
                                        },
                                        leadingIcon = {
                                            Icon(
                                                Icons.Rounded.Computer,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        },
                                        label = { Text(pc.deviceName) }
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.pc_setting_autopack),
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Text(
                                        text = stringResource(R.string.pc_setting_autopack_sub),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                Switch(checked = autoPackRzx, onCheckedChange = { autoPackRzx = it })
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                OutlinedButton(
                                    onClick = ::cleanupAndFinish,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(stringResource(R.string.action_cancel))
                                }
                                Button(
                                    enabled = selectedPc != null && stagedFiles.isNotEmpty(),
                                    onClick = {
                                        val targetPc = selectedPc ?: return@Button
                                        cancelFlag.set(false)
                                        isSending = true
                                        currentBytes = 0L
                                        totalBytes = stagedFiles.sumOf { it.length() }
                                        currentFile = stagedFiles.firstOrNull()?.name.orEmpty()
                                        scope.launch {
                                            val res = PcLinkManager.sendFilesToPc(
                                                context = this@SendToPcActivity,
                                                pc = targetPc,
                                                inputPaths = stagedFiles.map { it.absolutePath },
                                                autoPackRzx = autoPackRzx,
                                                settings = settings,
                                                isCancelled = { cancelFlag.get() },
                                                onProgress = { cur, tot, name ->
                                                    currentBytes = cur
                                                    if (tot > 0L) totalBytes = tot
                                                    currentFile = name
                                                }
                                            )
                                            stageDir?.deleteRecursively()
                                            isSending = false
                                            when {
                                                res.ok -> sentSuccessPeer = targetPc.deviceName
                                                res.cancelled -> {
                                                    Toast.makeText(
                                                        this@SendToPcActivity,
                                                        getString(R.string.pc_transfer_cancelled),
                                                        Toast.LENGTH_SHORT
                                                    ).show()
                                                    cleanupAndFinish()
                                                }
                                                else -> {
                                                    errorMessage = getString(
                                                        R.string.pc_transfer_failed,
                                                        res.error ?: "Error"
                                                    )
                                                }
                                            }
                                        }
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        Icons.AutoMirrored.Rounded.Send,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(stringResource(R.string.send_to_pc_start))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
