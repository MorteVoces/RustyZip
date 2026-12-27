package com.rustyzip.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Monitor
import androidx.compose.material.icons.filled.Pin
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.rustyzip.app.R
import com.rustyzip.app.core.AppUpdater
import com.rustyzip.app.core.ArchiveFormat
import com.rustyzip.app.core.CompanionApkAsset
import com.rustyzip.app.core.DiscoveredPc
import com.rustyzip.app.core.Formatters
import com.rustyzip.app.core.LinkRouteMode
import com.rustyzip.app.core.LinkTransferItem
import com.rustyzip.app.core.NativeEngine
import com.rustyzip.app.core.NetworkState
import com.rustyzip.app.core.PairedPc
import com.rustyzip.app.core.PcLinkManager
import com.rustyzip.app.core.PcLinkSettings
import com.rustyzip.app.core.StorageModule
import com.rustyzip.app.ui.components.FolderPickerDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class ActivePcTransferState(
    val peerName: String,
    val currentBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val currentFile: String = "",
    val speedBytesPerSec: Long = 0L
)

private data class QuickCompanionDownloadState(
    val appId: String,
    val displayName: String,
    val repo: String,
    val fallbackUrl: String,
    val fetching: Boolean = false,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val error: String? = null
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ComputerTab(
    scrollToTopTrigger: Int = 0,
    activeTransfer: ActivePcTransferState? = null,
    transferHistoryVersion: Int = 0,
    onCancelTransfer: () -> Unit = {},
    onPickFilesToSend: (PairedPc, PcLinkSettings) -> Unit,
    onSendPathsToPc: (PairedPc, List<String>, Boolean, PcLinkSettings) -> Unit,
    onBrowsePcFiles: (PairedPc, PcLinkSettings) -> Unit = { _, _ -> },
    onOpenRemoteControl: (PairedPc, PcLinkSettings) -> Unit = { _, _ -> },
    onOpenArchive: (File) -> Unit = {},
    onOpenFile: (File) -> Unit = {},
    onOpenFolder: (File) -> Unit = {},
    onInstallApk: (File) -> Unit = {}
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    var pairedPcs by remember { mutableStateOf<List<PairedPc>>(emptyList()) }
    var activePcId by remember { mutableStateOf<String?>(null) }
    var settings by remember { mutableStateOf(PcLinkSettings()) }
    var transfers by remember { mutableStateOf<List<LinkTransferItem>>(emptyList()) }
    var discoveredPcs by remember { mutableStateOf<List<DiscoveredPc>>(emptyList()) }

    var isDiscovering by remember { mutableStateOf(false) }
    var onlineStatus by remember { mutableStateOf<Boolean?>(null) }
    var activeRoute by remember { mutableStateOf<String?>(null) }
    var activeAddr by remember { mutableStateOf<String?>(null) }
    var activeLatencyMs by remember { mutableLongStateOf(-1L) }
    var offlineRawError by remember { mutableStateOf<String?>(null) }
    var networkChangeTick by remember { mutableIntStateOf(0) }
    var resumeRefreshTick by remember { mutableIntStateOf(0) }
    var isCheckingOnline by remember { mutableStateOf(false) }
    var prefsLoaded by remember { mutableStateOf(false) }
    var pendingP2pReset by remember { mutableStateOf(false) }
    var serverRunning by remember { mutableStateOf(false) }
    var serverPort by remember { mutableIntStateOf(PcLinkManager.DEFAULT_PORT) }
    var knownIncomingCount by remember { mutableIntStateOf(-1) }
    var incomingBanner by remember { mutableStateOf<Pair<String, File>?>(null) }

    var advancedExpanded by remember { mutableStateOf(false) }
    var showPairDialog by remember { mutableStateOf(false) }
    var pairPrefillAddr by remember { mutableStateOf("") }
    var showTailscaleDialog by remember { mutableStateOf(false) }
    var showBackupFolderPicker by remember { mutableStateOf(false) }
    var showSaveDirPicker by remember { mutableStateOf(false) }
    var pendingPowerAction by remember { mutableStateOf<String?>(null) }
    var isSendingPowerAction by remember { mutableStateOf(false) }

    var quickCompanionDl by remember { mutableStateOf<QuickCompanionDownloadState?>(null) }
    var quickCompanionDlJob by remember { mutableStateOf<Job?>(null) }

    fun cancelQuickCompanionDownload() {
        quickCompanionDlJob?.cancel()
        quickCompanionDlJob = null
        quickCompanionDl = null
    }

    fun startQuickCompanionDownload(
        appId: String,
        displayName: String,
        repo: String,
        fallbackUrl: String,
        picker: (List<CompanionApkAsset>) -> CompanionApkAsset?
    ) {
        quickCompanionDlJob?.cancel()
        quickCompanionDl = QuickCompanionDownloadState(
            appId = appId,
            displayName = displayName,
            repo = repo,
            fallbackUrl = fallbackUrl,
            fetching = true
        )
        quickCompanionDlJob = scope.launch {
            try {
                val asset = AppUpdater.fetchLatestRepoApk(repo, picker).getOrThrow()
                quickCompanionDl = QuickCompanionDownloadState(
                    appId = appId,
                    displayName = displayName,
                    repo = repo,
                    fallbackUrl = fallbackUrl,
                    fetching = false,
                    downloadedBytes = 0L,
                    totalBytes = asset.sizeBytes
                )
                val apkFile = AppUpdater.downloadApkUpdate(
                    context = context,
                    url = asset.downloadUrl,
                    fileName = "${appId}-${asset.fileName}",
                    expectedSizeBytes = asset.sizeBytes,
                    onProgress = { cur, tot ->
                        quickCompanionDl = QuickCompanionDownloadState(
                            appId = appId,
                            displayName = displayName,
                            repo = repo,
                            fallbackUrl = fallbackUrl,
                            fetching = false,
                            downloadedBytes = cur,
                            totalBytes = if (tot > 0L) tot else asset.sizeBytes
                        )
                    }
                ).getOrThrow()
                quickCompanionDl = null
                quickCompanionDlJob = null
                onInstallApk(apkFile)
            } catch (_: CancellationException) {
                quickCompanionDl = null
            } catch (e: Throwable) {
                quickCompanionDl = QuickCompanionDownloadState(
                    appId = appId,
                    displayName = displayName,
                    repo = repo,
                    fallbackUrl = fallbackUrl,
                    fetching = false,
                    error = e.message ?: "Download failed"
                )
            }
        }
    }

    val activePc = remember(pairedPcs, activePcId) {
        pairedPcs.firstOrNull { it.deviceId == activePcId } ?: pairedPcs.firstOrNull()
    }

    var phoneModeActive by remember(activePc?.deviceId) { mutableStateOf(false) }
    var isSwitchingDisplayMode by remember(activePc?.deviceId) { mutableStateOf(false) }
    var displayModeSupported by remember(activePc?.deviceId) { mutableStateOf(true) }

    LaunchedEffect(scrollToTopTrigger) {
        if (scrollToTopTrigger > 0) {
            listState.animateScrollToItem(0)
        }
    }

    // Load persisted PC Link state on Dispatchers.IO so tab switch is instant
    LaunchedEffect(transferHistoryVersion) {
        val loaded = withContext(Dispatchers.IO) {
            val pcs = PcLinkManager.getPairedPcs(context)
            val active = PcLinkManager.getActivePcId(context)
            val cfg = PcLinkManager.getSettings(context)
            val hist = PcLinkManager.getTransferHistory(context)
            val status = PcLinkManager.ensurePhoneReceiverAutoStarted(context)
            val mergedHist = if (status.transfers.isNotEmpty()) {
                PcLinkManager.appendTransferHistory(context, status.transfers)
            } else {
                hist
            }
            Triple(pcs to active, cfg to mergedHist, status)
        }
        pairedPcs = loaded.first.first
        activePcId = loaded.first.second
        settings = loaded.second.first
        transfers = loaded.second.second
        serverRunning = loaded.third.running
        serverPort = loaded.third.port
        prefsLoaded = true
        if (knownIncomingCount < 0) {
            knownIncomingCount = loaded.third.transfers.count { !it.direction.equals("send", ignoreCase = true) }
        }
    }

    // Auto-refresh silently on ON_RESUME (e.g. returning from Tailscale or WhatsApp)
    DisposableEffect(lifecycleOwner) {
        var pausedOnce = false
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> pausedOnce = true
                Lifecycle.Event.ON_RESUME -> {
                    if (pausedOnce) {
                        pausedOnce = false
                        resumeRefreshTick++
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    // Watch OS network transitions (home Wi-Fi <-> cellular <-> Tailscale VPN),
    // reset the iroh P2P QUIC endpoint, and trigger a silent re-probe from Priority #0.
    // Never auto-connects when the user explicitly turned PC Link OFF.
    DisposableEffect(activePc?.deviceId, settings.receiveServerEnabled, prefsLoaded) {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val shouldWatch = prefsLoaded && settings.receiveServerEnabled && activePc != null && cm != null
        var lastNetState: NetworkState? = if (shouldWatch) PcLinkManager.currentNetworkState(context) else null
        var lastNetHandle: Long? = if (shouldWatch) runCatching { cm?.activeNetwork?.networkHandle }.getOrNull() else null
        val callback = if (shouldWatch) {
            object : ConnectivityManager.NetworkCallback() {
                private fun notifyIfChanged(network: Network?, forceCheckHandle: Boolean) {
                    val nextState = PcLinkManager.currentNetworkState(context)
                    val nextHandle = network?.let { runCatching { it.networkHandle }.getOrNull() }
                    val stateChanged = nextState != lastNetState
                    val handleChanged = forceCheckHandle && nextHandle != null && nextHandle != lastNetHandle
                    if (stateChanged || handleChanged) {
                        lastNetState = nextState
                        if (nextHandle != null) lastNetHandle = nextHandle
                        pendingP2pReset = true
                        networkChangeTick++
                    }
                }

                override fun onAvailable(network: Network) {
                    notifyIfChanged(network, forceCheckHandle = true)
                }

                override fun onLost(network: Network) {
                    val nextState = PcLinkManager.currentNetworkState(context)
                    val lostHandle = runCatching { network.networkHandle }.getOrNull()
                    if (nextState != lastNetState || lostHandle == lastNetHandle) {
                        lastNetState = nextState
                        lastNetHandle = runCatching { cm?.activeNetwork?.networkHandle }.getOrNull()
                        pendingP2pReset = true
                        networkChangeTick++
                    }
                }

                override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                    notifyIfChanged(network, forceCheckHandle = false)
                }
            }
        } else {
            null
        }
        if (cm != null && callback != null) {
            runCatching { cm.registerDefaultNetworkCallback(callback) }
        }
        onDispose {
            if (cm != null && callback != null) {
                runCatching { cm.unregisterNetworkCallback(callback) }
            }
        }
    }

    // Auto-probe active PC silently on open, PC switch, endpoint update, network change, or ON_RESUME.
    // Strictly respects the PC Link OFF toggle (never auto-connects while disabled).
    LaunchedEffect(
        prefsLoaded,
        settings.receiveServerEnabled,
        activePc?.deviceId,
        activePc?.tailscaleAddr,
        activePc?.lanAddrs,
        activePc?.p2pNodeId,
        activePc?.p2pRelayUrl,
        networkChangeTick,
        resumeRefreshTick
    ) {
        if (!prefsLoaded || !settings.receiveServerEnabled) {
            isCheckingOnline = false
            return@LaunchedEffect
        }
        val target = activePc ?: return@LaunchedEffect
        if (networkChangeTick > 0) {
            delay(250L)
        }
        if (pendingP2pReset) {
            pendingP2pReset = false
            withContext(Dispatchers.IO) { NativeEngine.linkResetP2pClient() }
        }
        isCheckingOnline = true
        val res = PcLinkManager.pingPc(target, settings, context)
        isCheckingOnline = false
        onlineStatus = res.ok
        activeLatencyMs = if (res.ok) res.latencyMs else -1L
        offlineRawError = if (res.ok) null else res.error
        if (res.activeRoute.isNotBlank()) activeRoute = res.activeRoute
        if (res.activeAddr.isNotBlank()) activeAddr = res.activeAddr
        if (res.ok && res.activeRoute == "lan" && res.activeAddr.isNotBlank() && res.activeAddr != target.lastAddr) {
            pairedPcs = withContext(Dispatchers.IO) { PcLinkManager.getPairedPcs(context) }
        }
    }

    // Silently sync active PC's Phone/Desktop display mode whenever connected
    LaunchedEffect(activePc?.deviceId, onlineStatus, settings.receiveServerEnabled) {
        val target = activePc ?: return@LaunchedEffect
        if (!settings.receiveServerEnabled || onlineStatus != true) return@LaunchedEffect
        val res = PcLinkManager.getRemoteDisplayMode(context, target, settings)
        if (res.ok && res.status != null) {
            phoneModeActive = res.status.phoneMode
            displayModeSupported = res.status.supported
        }
    }

    // Watch phone receiver status for newly arrived files from Windows
    LaunchedEffect(serverRunning) {
        if (!serverRunning) return@LaunchedEffect
        while (isActive) {
            delay(3000L)
            val status = PcLinkManager.getPhoneReceiverStatus()
            serverRunning = status.running
            serverPort = status.port
            val incoming = status.transfers.filter { !it.direction.equals("send", ignoreCase = true) }
            if (knownIncomingCount < 0) {
                knownIncomingCount = incoming.size
            } else if (incoming.size > knownIncomingCount) {
                knownIncomingCount = incoming.size
                val latest = incoming.last()
                val targetFolder = latest.savedPath
                    ?.takeIf { it.isNotBlank() }
                    ?.let { p -> File(p).let { f -> if (f.isDirectory) f else f.parentFile } }
                    ?: File(settings.saveDir.ifBlank { PcLinkManager.defaultReceiveDir().absolutePath })
                incomingBanner = latest.fileName.ifBlank { "File" } to targetFolder
                val merged = withContext(Dispatchers.IO) {
                    PcLinkManager.appendTransferHistory(context, status.transfers)
                }
                transfers = merged
                Toast.makeText(
                    context,
                    context.getString(R.string.pc_incoming_file_toast, latest.fileName),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    fun updateSettings(newSettings: PcLinkSettings) {
        settings = newSettings
        scope.launch(Dispatchers.IO) {
            PcLinkManager.saveSettings(context, newSettings)
        }
    }

    fun toggleReceiveServer(enabled: Boolean) {
        val next = settings.copy(receiveServerEnabled = enabled)
        updateSettings(next)
        if (!enabled) {
            isCheckingOnline = false
            onlineStatus = false
            activeRoute = null
            activeAddr = null
            activeLatencyMs = -1L
            offlineRawError = null
        }
        scope.launch {
            if (!enabled) {
                withContext(Dispatchers.IO) { NativeEngine.linkResetP2pClient() }
            }
            val res = PcLinkManager.startOrStopPhoneReceiver(context, enabled, next)
            serverRunning = res.running
            serverPort = res.port
            if (!res.ok && res.error != null) {
                Toast.makeText(context, res.error, Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun togglePhoneDisplayMode(target: PairedPc) {
        if (isSwitchingDisplayMode) return
        val desired = !phoneModeActive
        scope.launch {
            isSwitchingDisplayMode = true
            val res = PcLinkManager.setRemotePhoneDisplayMode(
                context = context,
                pc = target,
                enabled = desired,
                settings = settings
            )
            isSwitchingDisplayMode = false
            if (res.ok && res.status != null) {
                phoneModeActive = res.status.phoneMode
                displayModeSupported = res.status.supported
                val toastRes = if (res.status.phoneMode) {
                    R.string.pc_display_mode_switched_phone
                } else {
                    R.string.pc_display_mode_switched_desktop
                }
                Toast.makeText(context, context.getString(toastRes), Toast.LENGTH_SHORT).show()
            } else {
                val msg = formatRemoteActionError(
                    context = context,
                    rawError = res.error,
                    hasTailscale = target.tailscaleAddr.isNotBlank(),
                    fallbackResId = R.string.pc_display_mode_failed
                )
                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            }
        }
    }

    fun executeRemotePowerAction(target: PairedPc, action: String) {
        if (isSendingPowerAction) return
        scope.launch {
            isSendingPowerAction = true
            val res = PcLinkManager.triggerRemotePowerAction(
                context = context,
                pc = target,
                action = action,
                settings = settings
            )
            isSendingPowerAction = false
            if (res.ok) {
                val fallbackRes = if (action == "shutdown") {
                    R.string.pc_power_shutdown_scheduled
                } else {
                    R.string.pc_power_restart_scheduled
                }
                val msg = res.message.ifBlank { context.getString(fallbackRes) }
                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            } else {
                val msg = formatRemoteActionError(
                    context = context,
                    rawError = res.error,
                    hasTailscale = target.tailscaleAddr.isNotBlank(),
                    fallbackResId = R.string.pc_power_action_failed
                )
                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            }
        }
    }

    fun refreshActivePc(target: PairedPc, showToast: Boolean = false) {
        if (isCheckingOnline) return
        scope.launch {
            isCheckingOnline = true
            val res = PcLinkManager.pingPc(target, settings, context)
            isCheckingOnline = false
            onlineStatus = res.ok
            activeLatencyMs = if (res.ok) res.latencyMs else -1L
            offlineRawError = if (res.ok) null else res.error
            if (res.activeRoute.isNotBlank()) activeRoute = res.activeRoute
            if (res.activeAddr.isNotBlank()) activeAddr = res.activeAddr
            if (res.ok && res.activeRoute == "lan" && res.activeAddr.isNotBlank() && res.activeAddr != target.lastAddr) {
                pairedPcs = withContext(Dispatchers.IO) { PcLinkManager.getPairedPcs(context) }
            }
            if (showToast) {
                val msg = if (res.ok) {
                    context.getString(
                        R.string.pc_ping_ok,
                        res.deviceName.ifBlank { target.deviceName },
                        res.sharedArchiveCount
                    )
                } else {
                    formatLocalizedOfflineReason(context, res.error, target.tailscaleAddr.isNotBlank())
                }
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun handlePairedPc(pc: PairedPc) {
        scope.launch {
            val nextSettings = settings.copy(
                routeMode = LinkRouteMode.AUTO,
                allowLan = true,
                allowUsb = true,
                receiveServerEnabled = true
            )
            withContext(Dispatchers.IO) { PcLinkManager.saveSettings(context, nextSettings) }
            settings = nextSettings
            val receiverStatus = withContext(Dispatchers.IO) {
                PcLinkManager.startOrStopPhoneReceiver(context, true, nextSettings)
            }
            val refreshed = withContext(Dispatchers.IO) { PcLinkManager.getPairedPcs(context) }
            pairedPcs = refreshed
            activePcId = pc.deviceId
            onlineStatus = true
            activeRoute = pc.lastRoute
            activeAddr = pc.lastAddr
            offlineRawError = null
            serverRunning = receiverStatus.running
            serverPort = receiverStatus.port
            refreshActivePc(pc, showToast = false)
        }
        Toast.makeText(
            context,
            context.getString(R.string.pc_pair_success, pc.deviceName),
            Toast.LENGTH_SHORT
        ).show()
    }

    fun launchCameraQrScanner() {
        val options = GmsBarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
            .enableAutoZoom()
            .build()
        GmsBarcodeScanning.getClient(context, options)
            .startScan()
            .addOnSuccessListener { barcode ->
                val raw = barcode.rawValue.orEmpty()
                val parsed = PcLinkManager.parsePairingQrJson(raw)
                if (parsed == null) {
                    Toast.makeText(
                        context,
                        context.getString(R.string.pc_qr_invalid),
                        Toast.LENGTH_SHORT
                    ).show()
                    return@addOnSuccessListener
                }
                scope.launch {
                    val res = PcLinkManager.pairFromQr(context, parsed, settings)
                    if (res.ok && res.peer != null) {
                        handlePairedPc(res.peer)
                    } else {
                        val friendly = formatLocalizedOfflineReason(
                            context,
                            res.error,
                            parsed.tailscaleIp.isNotBlank()
                        )
                        Toast.makeText(context, friendly, Toast.LENGTH_LONG).show()
                    }
                }
            }
            .addOnFailureListener {
                Toast.makeText(
                    context,
                    context.getString(R.string.pc_qr_scanner_fallback),
                    Toast.LENGTH_SHORT
                ).show()
                pairPrefillAddr = ""
                showPairDialog = true
            }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = stringResource(R.string.computer_title),
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = stringResource(R.string.computer_subtitle),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    if (activePc != null) {
                        IconButton(
                            enabled = !isCheckingOnline,
                            onClick = { refreshActivePc(activePc, showToast = true) }
                        ) {
                            if (isCheckingOnline) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = stringResource(R.string.action_refresh)
                                )
                            }
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 0. Incoming File Notification Banner (when new file arrives from Windows)
            incomingBanner?.let { (fileName, targetDir) ->
                item(key = "pc_incoming_banner") {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.tertiaryContainer
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.Download,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.size(24.dp)
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.pc_incoming_banner_title),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer
                                )
                                Text(
                                    text = fileName,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.9f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(Modifier.width(6.dp))
                            Button(
                                onClick = {
                                    incomingBanner = null
                                    onOpenFolder(targetDir)
                                },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.pc_incoming_open_folder),
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }
                            IconButton(
                                onClick = { incomingBanner = null },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = stringResource(R.string.action_close),
                                    tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }

            // 1. Master Switch: PC Link ON / OFF
            item(key = "pc_master_switch") {
                PcLinkMasterSwitchCard(
                    serverRunning = serverRunning,
                    serverPort = serverPort,
                    onToggle = ::toggleReceiveServer
                )
            }

            // 2. Single Clean PC Status Hero Card (1-Step Camera QR Pairing)
            item(key = "pc_hero_card") {
                PcStatusHeroCard(
                    activePc = activePc,
                    onlineStatus = onlineStatus,
                    liveRoute = activeRoute,
                    latencyMs = activeLatencyMs,
                    offlineRawError = offlineRawError,
                    isCheckingOnline = isCheckingOnline,
                    pcLinkEnabled = settings.receiveServerEnabled,
                    onScanQr = ::launchCameraQrScanner,
                    onRefreshStatus = { activePc?.let { refreshActivePc(it, showToast = false) } }
                )
            }

            // 3. 4 Clean Main Action Tiles (2x2 Grid)
            item(key = "pc_quick_actions") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        PcActionTile(
                            icon = Icons.Default.Folder,
                            title = stringResource(R.string.pc_quick_browse_files),
                            subtitle = stringResource(R.string.pc_quick_browse_files_sub),
                            enabled = activePc != null,
                            modifier = Modifier.weight(1f),
                            onClick = { activePc?.let { onBrowsePcFiles(it, settings) } }
                        )
                        PcActionTile(
                            icon = Icons.AutoMirrored.Rounded.Send,
                            title = stringResource(R.string.pc_quick_send),
                            subtitle = stringResource(R.string.pc_quick_send_sub),
                            enabled = activePc != null && activeTransfer == null,
                            modifier = Modifier.weight(1f),
                            onClick = { activePc?.let { onPickFilesToSend(it, settings) } }
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        PcActionTile(
                            icon = Icons.Default.TouchApp,
                            title = stringResource(R.string.pc_quick_remote),
                            subtitle = stringResource(R.string.pc_quick_remote_sub),
                            enabled = activePc != null,
                            modifier = Modifier.weight(1f),
                            onClick = { activePc?.let { onOpenRemoteControl(it, settings) } }
                        )
                        PcActionTile(
                            icon = Icons.Default.Backup,
                            title = stringResource(R.string.pc_quick_backup),
                            subtitle = stringResource(R.string.pc_quick_backup_sub),
                            enabled = activePc != null && activeTransfer == null,
                            modifier = Modifier.weight(1f),
                            onClick = { showBackupFolderPicker = true }
                        )
                    }
                }
            }

            // 4. Compact 1-Tap Quick Row: Tailscale / Artemis (or legacy Moonlight) / RustDesk / Phone Mode Pill
            item(key = "pc_control_center_row") {
                val hasArtemis = remember(resumeRefreshTick) {
                    isPackageInstalled(context, AppUpdater.PKG_ARTEMIS)
                }
                val hasLegacyMoonlight = remember(resumeRefreshTick) {
                    isPackageInstalled(context, AppUpdater.PKG_MOONLIGHT_LEGACY)
                }
                val showLegacyMoonlight = !hasArtemis && hasLegacyMoonlight
                val displayModeEnabled = activePc != null &&
                    settings.receiveServerEnabled &&
                    onlineStatus == true &&
                    displayModeSupported
                ControlCenterQuickRow(
                    activePc = activePc,
                    phoneModeActive = phoneModeActive,
                    displayModeEnabled = displayModeEnabled,
                    isSwitchingDisplayMode = isSwitchingDisplayMode,
                    streamLabelRes = if (showLegacyMoonlight) R.string.pc_shortcut_moonlight else R.string.pc_shortcut_artemis,
                    onToggleDisplayMode = { activePc?.let(::togglePhoneDisplayMode) },
                    onOpenTailscale = { launchAppOrPlayStore(context, PKG_TAILSCALE) },
                    onOpenStreamClient = {
                        when {
                            isPackageInstalled(context, AppUpdater.PKG_ARTEMIS) ->
                                launchPackageOrUrl(context, AppUpdater.PKG_ARTEMIS, AppUpdater.URL_ARTEMIS_RELEASES)
                            isPackageInstalled(context, AppUpdater.PKG_MOONLIGHT_LEGACY) ->
                                launchPackageOrUrl(context, AppUpdater.PKG_MOONLIGHT_LEGACY, AppUpdater.URL_ARTEMIS_RELEASES)
                            else ->
                                startQuickCompanionDownload(
                                    appId = "artemis",
                                    displayName = "Artemis",
                                    repo = AppUpdater.REPO_ARTEMIS,
                                    fallbackUrl = AppUpdater.URL_ARTEMIS_RELEASES
                                ) { assets ->
                                    AppUpdater.selectArtemisApk(assets, Build.SUPPORTED_ABIS.toList())
                                }
                        }
                    },
                    onOpenRustDesk = {
                        if (isPackageInstalled(context, AppUpdater.PKG_RUSTDESK)) {
                            launchPackageOrUrl(context, AppUpdater.PKG_RUSTDESK, AppUpdater.URL_RUSTDESK_RELEASES)
                        } else {
                            startQuickCompanionDownload(
                                appId = "rustdesk",
                                displayName = "RustDesk",
                                repo = AppUpdater.REPO_RUSTDESK,
                                fallbackUrl = AppUpdater.URL_RUSTDESK_RELEASES
                            ) { assets ->
                                AppUpdater.selectRustDeskApk(assets, Build.SUPPORTED_ABIS.toList())
                            }
                        }
                    },
                    onCopyTailscaleIp = { tsIp ->
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("Tailscale IP", tsIp))
                        Toast.makeText(
                            context,
                            context.getString(R.string.pc_ts_ip_copied, tsIp),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                )
            }

            // 5. Transfer Progress & Recent History Card
            if (activeTransfer != null || transfers.isNotEmpty()) {
                item(key = "pc_transfers_card") {
                    TransferHistoryCard(
                        activeTransfer = activeTransfer,
                        transfers = transfers,
                        onCancelTransfer = onCancelTransfer,
                        onOpenArchive = onOpenArchive,
                        onOpenFile = onOpenFile,
                        onOpenFolder = onOpenFolder
                    )
                }
            }

            // 6. Collapsible Advanced Accordion (collapsed by default)
            item(key = "pc_advanced_accordion") {
                AdvancedSectionCard(
                    expanded = advancedExpanded,
                    onToggleExpanded = { advancedExpanded = !advancedExpanded },
                    activePc = activePc,
                    pairedPcs = pairedPcs,
                    discoveredPcs = discoveredPcs,
                    isDiscovering = isDiscovering,
                    settings = settings,
                    onOpenManualPair = { prefill ->
                        pairPrefillAddr = prefill
                        showPairDialog = true
                    },
                    onDiscover = {
                        scope.launch {
                            isDiscovering = true
                            val found = PcLinkManager.discoverPcs(1600L)
                            discoveredPcs = found
                            isDiscovering = false
                            if (found.isEmpty()) {
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.pc_discovered_none),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    },
                    onEditTailscaleIp = { showTailscaleDialog = true },
                    onSelectPc = { pc ->
                        activePcId = pc.deviceId
                        onlineStatus = null
                        activeRoute = null
                        activeAddr = null
                        activeLatencyMs = -1L
                        offlineRawError = null
                        scope.launch(Dispatchers.IO) {
                            PcLinkManager.setActivePcId(context, pc.deviceId)
                        }
                    },
                    onRemovePc = { pc ->
                        scope.launch {
                            val updated = withContext(Dispatchers.IO) {
                                PcLinkManager.removePairedPc(context, pc.deviceId)
                            }
                            pairedPcs = updated
                            activePcId = updated.firstOrNull()?.deviceId
                            onlineStatus = null
                            activeRoute = null
                            activeAddr = null
                            activeLatencyMs = -1L
                            offlineRawError = null
                        }
                    },
                    onToggleAutoPack = { v -> updateSettings(settings.copy(autoPackRzx = v)) },
                    onToggleAutoAccept = { v -> updateSettings(settings.copy(autoAcceptFromPc = v)) },
                    onPickSaveDir = { showSaveDirPicker = true },
                    isSendingPowerAction = isSendingPowerAction,
                    onRequestPowerAction = { action -> pendingPowerAction = action }
                )
            }
        }
    }

    if (showTailscaleDialog && activePc != null) {
        SetTailscaleIpDialog(
            pc = activePc,
            onDismiss = { showTailscaleDialog = false },
            onSave = { rawInput ->
                showTailscaleDialog = false
                scope.launch {
                    val updated = withContext(Dispatchers.IO) {
                        PcLinkManager.updatePcTailscaleAddr(context, activePc.deviceId, rawInput)
                    }
                    pairedPcs = updated
                    Toast.makeText(
                        context,
                        context.getString(
                            if (rawInput.isBlank()) R.string.pc_tailscale_cleared_toast
                            else R.string.pc_tailscale_saved_toast
                        ),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        )
    }

    if (showPairDialog) {
        PairPcDialog(
            initialAddr = pairPrefillAddr,
            settings = settings,
            onDismiss = { showPairDialog = false },
            onPaired = { pc ->
                showPairDialog = false
                handlePairedPc(pc)
            }
        )
    }

    if (showBackupFolderPicker && activePc != null) {
        FolderPickerDialog(
            title = stringResource(R.string.pc_backup_pick_folder),
            initialDir = StorageModule.storageRoot,
            confirmLabel = stringResource(R.string.pc_quick_backup),
            onDismiss = { showBackupFolderPicker = false },
            onConfirm = { pickedDir ->
                showBackupFolderPicker = false
                onSendPathsToPc(activePc, listOf(pickedDir.absolutePath), true, settings)
            }
        )
    }

    if (showSaveDirPicker) {
        val currentSave = File(settings.saveDir.ifBlank { PcLinkManager.defaultReceiveDir().absolutePath })
        FolderPickerDialog(
            title = stringResource(R.string.pc_setting_savedir),
            initialDir = if (currentSave.exists()) currentSave else StorageModule.storageRoot,
            confirmLabel = stringResource(R.string.action_done),
            onDismiss = { showSaveDirPicker = false },
            onConfirm = { picked ->
                showSaveDirPicker = false
                updateSettings(settings.copy(saveDir = picked.absolutePath))
            }
        )
    }

    val powerActionToConfirm = pendingPowerAction
    if (powerActionToConfirm != null && activePc != null) {
        val isShutdown = powerActionToConfirm == "shutdown"
        AlertDialog(
            onDismissRequest = { pendingPowerAction = null },
            icon = {
                Icon(
                    imageVector = if (isShutdown) Icons.Default.PowerSettingsNew else Icons.Default.Refresh,
                    contentDescription = null,
                    tint = if (isShutdown) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                )
            },
            title = {
                Text(
                    text = stringResource(
                        if (isShutdown) R.string.pc_power_shutdown_confirm_title
                        else R.string.pc_power_restart_confirm_title,
                        activePc.deviceName
                    )
                )
            },
            text = {
                Text(
                    text = stringResource(
                        if (isShutdown) R.string.pc_power_shutdown_confirm_message
                        else R.string.pc_power_restart_confirm_message
                    )
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        pendingPowerAction = null
                        executeRemotePowerAction(activePc, powerActionToConfirm)
                    },
                    colors = if (isShutdown) {
                        ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError
                        )
                    } else {
                        ButtonDefaults.buttonColors()
                    }
                ) {
                    Text(
                        stringResource(
                            if (isShutdown) R.string.pc_power_shutdown_confirm_btn
                            else R.string.pc_power_restart_confirm_btn
                        )
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingPowerAction = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    val companionDl = quickCompanionDl
    if (companionDl != null) {
        AlertDialog(
            onDismissRequest = {
                if (companionDl.error != null) cancelQuickCompanionDownload()
            },
            icon = {
                Icon(
                    imageVector = Icons.Default.Download,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
            },
            title = {
                Text(
                    text = if (companionDl.error != null) {
                        "${companionDl.displayName} — ${stringResource(R.string.remote_pc_download)}"
                    } else {
                        "${stringResource(R.string.remote_pc_download)} ${companionDl.displayName}"
                    }
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (companionDl.error == null) {
                        if (companionDl.fetching || companionDl.totalBytes <= 0L) {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        } else {
                            LinearProgressIndicator(
                                progress = {
                                    (companionDl.downloadedBytes.toFloat() / companionDl.totalBytes.toFloat())
                                        .coerceIn(0f, 1f)
                                },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        val pct = if (companionDl.totalBytes > 0L) {
                            ((companionDl.downloadedBytes * 100L) / companionDl.totalBytes).coerceIn(0L, 100L)
                        } else 0L
                        Text(
                            text = if (companionDl.fetching) {
                                stringResource(R.string.remote_pc_fetching_release)
                            } else {
                                "${Formatters.formatSize(companionDl.downloadedBytes)} / ${Formatters.formatSize(companionDl.totalBytes)} ($pct%)"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Text(
                            text = companionDl.error,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            },
            confirmButton = {
                if (companionDl.error != null) {
                    Button(
                        onClick = {
                            val picker: (List<CompanionApkAsset>) -> CompanionApkAsset? =
                                if (companionDl.appId == "artemis") {
                                    { assets -> AppUpdater.selectArtemisApk(assets, Build.SUPPORTED_ABIS.toList()) }
                                } else {
                                    { assets -> AppUpdater.selectRustDeskApk(assets, Build.SUPPORTED_ABIS.toList()) }
                                }
                            startQuickCompanionDownload(
                                appId = companionDl.appId,
                                displayName = companionDl.displayName,
                                repo = companionDl.repo,
                                fallbackUrl = companionDl.fallbackUrl,
                                picker = picker
                            )
                        }
                    ) {
                        Text(stringResource(R.string.remote_pc_download))
                    }
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (companionDl.error != null) {
                        TextButton(
                            onClick = {
                                val fallback = companionDl.fallbackUrl
                                cancelQuickCompanionDownload()
                                val webIntent = Intent(Intent.ACTION_VIEW, Uri.parse(fallback)).apply {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                                runCatching { context.startActivity(webIntent) }
                            }
                        ) {
                            Text("GitHub")
                        }
                    }
                    TextButton(onClick = { cancelQuickCompanionDownload() }) {
                        Text(stringResource(R.string.action_cancel))
                    }
                }
            }
        )
    }
}

private const val PKG_TAILSCALE = "com.tailscale.ipn"

private fun formatLatency(ms: Long): String = if (ms <= 0L) "<1 ms" else "$ms ms"

internal fun offlineReasonResId(rawError: String?, hasTailscale: Boolean): Int {
    return when (PcLinkManager.friendlyConnectionErrorKind(rawError)) {
        "no_internet" -> R.string.pc_err_no_internet
        "p2p_needs_rescan" -> R.string.pc_err_p2p_needs_rescan
        "p2p_pc_offline" -> R.string.pc_err_p2p_pc_offline
        "lan_pc_offline" -> R.string.pc_err_lan_pc_offline
        "server_nonce" -> R.string.pc_err_server_nonce
        "refused" -> R.string.pc_err_refused
        "timeout" -> if (hasTailscale) R.string.pc_err_timeout_ts else R.string.pc_err_timeout_no_ts
        "unreachable" -> if (hasTailscale) R.string.pc_err_unreachable_ts else R.string.pc_err_unreachable_no_ts
        "key_mismatch" -> R.string.pc_err_key_mismatch
        "connect_failed" -> if (hasTailscale) R.string.pc_err_connect_failed_ts else R.string.pc_err_connect_failed_no_ts
        else -> if (hasTailscale) R.string.pc_err_generic_ts else R.string.pc_err_generic_no_ts
    }
}

internal fun formatLocalizedOfflineReason(
    context: Context,
    rawError: String?,
    hasTailscale: Boolean
): String = context.getString(offlineReasonResId(rawError, hasTailscale))

internal fun formatRemoteActionError(
    context: Context,
    rawError: String?,
    hasTailscale: Boolean,
    fallbackResId: Int
): String {
    val kind = PcLinkManager.friendlyConnectionErrorKind(rawError)
    return if (kind != "generic") {
        formatLocalizedOfflineReason(context, rawError, hasTailscale)
    } else {
        context.getString(
            fallbackResId,
            rawError?.takeIf { it.isNotBlank() } ?: context.getString(R.string.pc_status_offline)
        )
    }
}

private fun isPackageInstalled(context: Context, packageName: String): Boolean =
    runCatching { context.packageManager.getLaunchIntentForPackage(packageName) != null }.getOrDefault(false)

private fun launchPackageOrUrl(context: Context, packageName: String, fallbackUrl: String) {
    val launchIntent = context.packageManager.getLaunchIntentForPackage(packageName)
    if (launchIntent != null) {
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(launchIntent) }
        return
    }
    val webIntent = Intent(Intent.ACTION_VIEW, Uri.parse(fallbackUrl)).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(webIntent) }
}

private fun launchAppOrPlayStore(context: Context, packageName: String) {
    val launchIntent = context.packageManager.getLaunchIntentForPackage(packageName)
    if (launchIntent != null) {
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(launchIntent) }
        return
    }
    val marketIntent = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$packageName")).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    val openedMarket = runCatching { context.startActivity(marketIntent) }.isSuccess
    if (!openedMarket) {
        val webIntent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://play.google.com/store/apps/details?id=$packageName")
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(webIntent) }
    }
}

@Composable
private fun PcLinkMasterSwitchCard(
    serverRunning: Boolean,
    serverPort: Int,
    onToggle: (Boolean) -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (serverRunning) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            }
        ),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                color = if (serverRunning) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                },
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.size(38.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.PowerSettingsNew,
                        contentDescription = null,
                        tint = if (serverRunning) {
                            MaterialTheme.colorScheme.onPrimary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (serverRunning) {
                        stringResource(R.string.pc_master_on_title)
                    } else {
                        stringResource(R.string.pc_master_off_title)
                    },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = if (serverRunning) {
                        stringResource(R.string.pc_master_switch_on, serverPort)
                    } else {
                        stringResource(R.string.pc_master_switch_off)
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(8.dp))
            val haptic = LocalHapticFeedback.current
            Switch(
                checked = serverRunning,
                onCheckedChange = { enabled ->
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onToggle(enabled)
                }
            )
        }
    }
}

@Composable
private fun PcStatusHeroCard(
    activePc: PairedPc?,
    onlineStatus: Boolean?,
    liveRoute: String?,
    latencyMs: Long,
    offlineRawError: String?,
    isCheckingOnline: Boolean,
    pcLinkEnabled: Boolean,
    onScanQr: () -> Unit,
    onRefreshStatus: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (activePc == null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.size(50.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Computer,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.pc_no_active_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = stringResource(R.string.pc_no_active_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Button(
                    onClick = onScanQr,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.QrCodeScanner,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.pc_action_scan_qr),
                        fontWeight = FontWeight.SemiBold
                    )
                }
            } else {
                val hasTailscale = activePc.tailscaleAddr.isNotBlank()
                val route = liveRoute?.takeIf { it.isNotBlank() } ?: activePc.lastRoute
                val dotColor: Color
                val pillBg: Color
                val pillFg: Color
                val pillText: String

                when {
                    !pcLinkEnabled -> {
                        dotColor = Color(0xFFD32F2F)
                        pillBg = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f)
                        pillFg = MaterialTheme.colorScheme.error
                        pillText = stringResource(R.string.pc_status_offline_pill)
                    }
                    isCheckingOnline || onlineStatus == null -> {
                        dotColor = MaterialTheme.colorScheme.onSurfaceVariant
                        pillBg = MaterialTheme.colorScheme.surfaceContainerHigh
                        pillFg = MaterialTheme.colorScheme.onSurfaceVariant
                        pillText = stringResource(R.string.pc_status_checking)
                    }
                    onlineStatus && route.equals("usb", ignoreCase = true) -> {
                        dotColor = Color(0xFF1E88E5)
                        pillBg = Color(0xFF1565C0).copy(alpha = 0.14f)
                        pillFg = Color(0xFF1565C0)
                        pillText = stringResource(R.string.pc_connected_usb)
                    }
                    onlineStatus && route.equals("tailscale", ignoreCase = true) -> {
                        dotColor = Color(0xFF9C27B0)
                        pillBg = Color(0xFF7B1FA2).copy(alpha = 0.15f)
                        pillFg = Color(0xFF8E24AA)
                        pillText = stringResource(R.string.pc_connected_tailscale, formatLatency(latencyMs))
                    }
                    onlineStatus && route.equals("p2p", ignoreCase = true) -> {
                        dotColor = Color(0xFF00897B)
                        pillBg = Color(0xFF00897B).copy(alpha = 0.15f)
                        pillFg = Color(0xFF00796B)
                        pillText = stringResource(R.string.pc_connected_p2p, formatLatency(latencyMs))
                    }
                    onlineStatus -> {
                        dotColor = Color(0xFF2E7D32)
                        pillBg = Color(0xFF2E7D32).copy(alpha = 0.14f)
                        pillFg = Color(0xFF2E7D32)
                        pillText = stringResource(R.string.pc_connected_lan, formatLatency(latencyMs))
                    }
                    else -> {
                        dotColor = Color(0xFFD32F2F)
                        pillBg = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f)
                        pillFg = MaterialTheme.colorScheme.error
                        pillText = stringResource(R.string.pc_status_offline_pill)
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.size(50.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Computer,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = activePc.deviceName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Surface(
                            color = pillBg,
                            shape = RoundedCornerShape(20.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(20.dp))
                                .clickable(enabled = !isCheckingOnline, onClick = onRefreshStatus)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                if (pcLinkEnabled && (isCheckingOnline || onlineStatus == null)) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(11.dp),
                                        strokeWidth = 1.6.dp,
                                        color = pillFg
                                    )
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(dotColor)
                                    )
                                }
                                Text(
                                    text = pillText,
                                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                    fontWeight = FontWeight.SemiBold,
                                    color = pillFg,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                    FilledTonalIconButton(onClick = onScanQr) {
                        Icon(
                            imageVector = Icons.Default.QrCodeScanner,
                            contentDescription = stringResource(R.string.pc_action_scan_qr),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                if (!pcLinkEnabled) {
                    Text(
                        text = stringResource(R.string.pc_master_switch_off),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                } else if (onlineStatus == false && !isCheckingOnline) {
                    Text(
                        text = stringResource(offlineReasonResId(offlineRawError, hasTailscale)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun PcActionTile(
    icon: ImageVector,
    title: String,
    subtitle: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Card(
        onClick = onClick,
        enabled = enabled,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.45f)
        ),
        shape = RoundedCornerShape(16.dp),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                color = if (enabled) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                },
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.size(40.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = if (enabled) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                        },
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun ControlCenterQuickRow(
    activePc: PairedPc?,
    phoneModeActive: Boolean,
    displayModeEnabled: Boolean,
    isSwitchingDisplayMode: Boolean,
    streamLabelRes: Int,
    onToggleDisplayMode: () -> Unit,
    onOpenTailscale: () -> Unit,
    onOpenStreamClient: () -> Unit,
    onOpenRustDesk: () -> Unit,
    onCopyTailscaleIp: (String) -> Unit
) {
    val cleanTsIp = activePc?.tailscaleAddr?.trim()?.substringBefore(':').orEmpty()
    val haptic = LocalHapticFeedback.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AssistChip(
            onClick = onOpenTailscale,
            leadingIcon = {
                Icon(Icons.Default.Public, contentDescription = null, modifier = Modifier.size(16.dp))
            },
            label = { Text(stringResource(R.string.pc_shortcut_tailscale)) }
        )
        AssistChip(
            onClick = onOpenStreamClient,
            leadingIcon = {
                Icon(Icons.Default.SportsEsports, contentDescription = null, modifier = Modifier.size(16.dp))
            },
            label = { Text(stringResource(streamLabelRes)) }
        )
        AssistChip(
            onClick = onOpenRustDesk,
            leadingIcon = {
                Icon(Icons.Default.DesktopWindows, contentDescription = null, modifier = Modifier.size(16.dp))
            },
            label = { Text(stringResource(R.string.pc_shortcut_rustdesk)) }
        )
        FilterChip(
            selected = phoneModeActive && displayModeEnabled,
            enabled = displayModeEnabled && !isSwitchingDisplayMode,
            onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onToggleDisplayMode()
            },
            shape = CircleShape,
            colors = FilterChipDefaults.filterChipColors(
                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimaryContainer
            ),
            leadingIcon = {
                if (isSwitchingDisplayMode) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp
                    )
                } else {
                    Icon(
                        imageVector = if (phoneModeActive) Icons.Default.Smartphone else Icons.Default.Monitor,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                }
            },
            label = {
                Text(
                    text = stringResource(
                        if (phoneModeActive) R.string.pc_display_mode_phone
                        else R.string.pc_display_mode_desktop
                    ),
                    maxLines = 1
                )
            }
        )
        if (cleanTsIp.isNotBlank()) {
            AssistChip(
                onClick = { onCopyTailscaleIp(cleanTsIp) },
                leadingIcon = {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                },
                label = { Text(stringResource(R.string.pc_shortcut_copy_ts_ip)) }
            )
        }
    }
}

@Composable
private fun AdvancedSectionCard(
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    activePc: PairedPc?,
    pairedPcs: List<PairedPc>,
    discoveredPcs: List<DiscoveredPc>,
    isDiscovering: Boolean,
    settings: PcLinkSettings,
    onOpenManualPair: (String) -> Unit,
    onDiscover: () -> Unit,
    onEditTailscaleIp: () -> Unit,
    onSelectPc: (PairedPc) -> Unit,
    onRemovePc: (PairedPc) -> Unit,
    onToggleAutoPack: (Boolean) -> Unit,
    onToggleAutoAccept: (Boolean) -> Unit,
    onPickSaveDir: () -> Unit,
    isSendingPowerAction: Boolean,
    onRequestPowerAction: (String) -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleExpanded)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Tune,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.pc_advanced_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = stringResource(R.string.pc_advanced_subtitle),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    HorizontalDivider()

                    // Manual IP & PIN + Discover Nearby PC
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { onOpenManualPair("") },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                        ) {
                            Icon(Icons.Default.Pin, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.pc_pair_manual_pin),
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        FilledTonalButton(
                            onClick = onDiscover,
                            enabled = !isDiscovering,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                        ) {
                            if (isDiscovering) {
                                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Default.Radar, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (isDiscovering) {
                                    stringResource(R.string.pc_discovering)
                                } else {
                                    stringResource(R.string.pc_action_discover)
                                },
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    // Discovered Nearby PCs
                    if (discoveredPcs.isNotEmpty()) {
                        Text(
                            text = stringResource(R.string.pc_discovered_title),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold
                        )
                        discoveredPcs.forEach { d ->
                            val fullAddr = if (d.addr.contains(':')) d.addr else "${d.addr}:${d.port}"
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onOpenManualPair(fullAddr) }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        Icons.Default.Link,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = d.deviceName,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium
                                        )
                                        Text(
                                            text = "$fullAddr • ${d.route.uppercase()}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Text(
                                        text = stringResource(R.string.pc_pair_connect),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                    }

                    // Edit Tailscale IP (only when a PC is paired)
                    if (activePc != null) {
                        val tsHost = activePc.tailscaleAddr.trim().substringBefore(':')
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(onClick = onEditTailscaleIp)
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Default.VpnKey,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (tsHost.isNotBlank()) {
                                        stringResource(R.string.pc_edit_tailscale_ip, tsHost)
                                    } else {
                                        stringResource(R.string.pc_set_tailscale_ip)
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = stringResource(R.string.pc_tailscale_dialog_hint),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    // Trusted PCs management
                    if (pairedPcs.isNotEmpty()) {
                        HorizontalDivider()
                        Text(
                            text = stringResource(R.string.pc_trusted_title),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = FontWeight.SemiBold
                        )
                        pairedPcs.forEach { pc ->
                            val isActive = pc.deviceId == activePc?.deviceId
                            Surface(
                                color = if (isActive) {
                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHigh
                                },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSelectPc(pc) }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = if (isActive) Icons.Default.CheckCircle else Icons.Rounded.Computer,
                                        contentDescription = null,
                                        tint = if (isActive) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text(
                                                text = pc.deviceName,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            if (isActive) {
                                                Text(
                                                    text = stringResource(R.string.pc_active_badge),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.primary,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                        }
                                        val lanSummary = PcLinkManager.allCandidateLanAddrs(pc).firstOrNull() ?: pc.lastAddr
                                        Text(
                                            text = lanSummary,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1
                                        )
                                    }
                                    IconButton(onClick = { onRemovePc(pc) }) {
                                        Icon(
                                            Icons.Default.Delete,
                                            contentDescription = stringResource(R.string.pc_remove_action),
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    HorizontalDivider()

                    // Auto-Pack .rzx, Auto-Accept, Save Folder
                    SettingToggleRow(
                        title = stringResource(R.string.pc_setting_autopack),
                        subtitle = stringResource(R.string.pc_setting_autopack_sub),
                        checked = settings.autoPackRzx,
                        onCheckedChange = onToggleAutoPack
                    )

                    SettingToggleRow(
                        title = stringResource(R.string.pc_setting_autoaccept),
                        subtitle = stringResource(R.string.pc_setting_autoaccept_sub),
                        checked = settings.autoAcceptFromPc,
                        onCheckedChange = onToggleAutoAccept
                    )

                    HorizontalDivider()

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(onClick = onPickSaveDir)
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.Folder,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.pc_setting_savedir),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = StorageModule.relativePath(
                                    File(settings.saveDir.ifBlank { PcLinkManager.defaultReceiveDir().absolutePath })
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    // PC Power (Smart Plug) — only when a PC is paired
                    if (activePc != null) {
                        HorizontalDivider()
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Column {
                                Text(
                                    text = stringResource(R.string.pc_power_section_title),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = stringResource(R.string.pc_power_section_subtitle),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { onRequestPowerAction("restart") },
                                    enabled = !isSendingPowerAction,
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(10.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Refresh,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = stringResource(R.string.pc_power_restart),
                                        style = MaterialTheme.typography.labelMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                OutlinedButton(
                                    onClick = { onRequestPowerAction("shutdown") },
                                    enabled = !isSendingPowerAction,
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(10.dp),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        contentColor = MaterialTheme.colorScheme.error
                                    ),
                                    border = BorderStroke(
                                        1.dp,
                                        MaterialTheme.colorScheme.error.copy(alpha = 0.6f)
                                    ),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.PowerSettingsNew,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = stringResource(R.string.pc_power_shutdown),
                                        style = MaterialTheme.typography.labelMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SetTailscaleIpDialog(
    pc: PairedPc,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit
) {
    var tsInput by remember(pc.deviceId, pc.tailscaleAddr) {
        mutableStateOf(pc.tailscaleAddr.substringBefore(':'))
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.pc_tailscale_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(R.string.pc_tailscale_dialog_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = tsInput,
                    onValueChange = { tsInput = it },
                    label = { Text(stringResource(R.string.pc_tailscale_dialog_hint)) },
                    placeholder = { Text("100.64.0.1") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(onClick = { onSave(tsInput.trim()) }) {
                Text(stringResource(R.string.pc_tailscale_dialog_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}

@Composable
private fun TransferHistoryCard(
    activeTransfer: ActivePcTransferState?,
    transfers: List<LinkTransferItem>,
    onCancelTransfer: () -> Unit,
    onOpenArchive: (File) -> Unit,
    onOpenFile: (File) -> Unit,
    onOpenFolder: (File) -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = stringResource(R.string.pc_transfers_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )

            if (activeTransfer != null) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = stringResource(R.string.pc_transfer_sending, activeTransfer.peerName),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = onCancelTransfer) {
                                Text(stringResource(R.string.action_cancel))
                            }
                        }
                        if (activeTransfer.totalBytes > 0L) {
                            LinearProgressIndicator(
                                progress = {
                                    (activeTransfer.currentBytes.toFloat() / activeTransfer.totalBytes.toFloat())
                                        .coerceIn(0f, 1f)
                                },
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = activeTransfer.currentFile.ifBlank { "…" },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            if (activeTransfer.speedBytesPerSec > 0L) {
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "${Formatters.formatSize(activeTransfer.speedBytesPerSec)}/s",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }

            transfers.take(8).forEach { t ->
                val isSend = t.direction.equals("send", ignoreCase = true)
                val localFile = remember(t.savedPath) {
                    t.savedPath?.takeIf { it.isNotBlank() }?.let { File(it) }?.takeIf { it.exists() }
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            color = if (isSend) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.secondaryContainer
                            },
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.size(34.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = if (isSend) Icons.Default.Upload else Icons.Default.Download,
                                    contentDescription = null,
                                    tint = if (isSend) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSecondaryContainer
                                    },
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = t.fileName.ifBlank { "Transfer" },
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val dirLabel = if (isSend) {
                                stringResource(R.string.pc_direction_send)
                            } else {
                                stringResource(R.string.pc_direction_recv)
                            }
                            val speedPart = if (t.speedBytesPerSec > 0L) {
                                " • ${Formatters.formatSize(t.speedBytesPerSec)}/s"
                            } else {
                                ""
                            }
                            Text(
                                text = "$dirLabel • ${Formatters.formatSize(t.totalBytes)}$speedPart • ${t.route.uppercase()}",
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    if (localFile != null) {
                        Row(
                            modifier = Modifier.padding(start = 44.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            AssistChip(
                                onClick = {
                                    when {
                                        localFile.isDirectory -> onOpenFolder(localFile)
                                        ArchiveFormat.isArchiveFile(localFile.name) -> onOpenArchive(localFile)
                                        else -> onOpenFile(localFile)
                                    }
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = if (ArchiveFormat.isArchiveFile(localFile.name)) {
                                            Icons.Default.FolderZip
                                        } else {
                                            Icons.AutoMirrored.Filled.InsertDriveFile
                                        },
                                        contentDescription = null,
                                        modifier = Modifier.size(15.dp)
                                    )
                                },
                                label = {
                                    Text(
                                        text = stringResource(R.string.pc_transfer_open_in_app),
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                            )
                            val parentDir = if (localFile.isDirectory) localFile else localFile.parentFile
                            if (parentDir != null && parentDir.exists()) {
                                AssistChip(
                                    onClick = { onOpenFolder(parentDir) },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Default.Folder,
                                            contentDescription = null,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    },
                                    label = {
                                        Text(
                                            text = stringResource(R.string.pc_transfer_open_folder),
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.width(10.dp))
        val haptic = LocalHapticFeedback.current
        Switch(
            checked = checked,
            onCheckedChange = { next ->
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onCheckedChange(next)
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PairPcDialog(
    initialAddr: String,
    settings: PcLinkSettings,
    onDismiss: () -> Unit,
    onPaired: (PairedPc) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var modeIndex by remember { mutableIntStateOf(if (initialAddr.isNotBlank()) 1 else 0) }
    var qrRaw by remember { mutableStateOf("") }
    var addrText by remember { mutableStateOf(initialAddr) }
    var pinText by remember { mutableStateOf("") }
    var isPairing by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!isPairing) onDismiss() },
        title = { Text(stringResource(R.string.pc_pair_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    SegmentedButton(
                        selected = modeIndex == 0,
                        onClick = {
                            modeIndex = 0
                            errorMsg = null
                        },
                        shape = SegmentedButtonDefaults.itemShape(0, 2)
                    ) {
                        Text(stringResource(R.string.pc_pair_tab_qr))
                    }
                    SegmentedButton(
                        selected = modeIndex == 1,
                        onClick = {
                            modeIndex = 1
                            errorMsg = null
                        },
                        shape = SegmentedButtonDefaults.itemShape(1, 2)
                    ) {
                        Text(stringResource(R.string.pc_pair_tab_pin))
                    }
                }

                if (modeIndex == 0) {
                    OutlinedTextField(
                        value = qrRaw,
                        onValueChange = {
                            qrRaw = it
                            errorMsg = null
                        },
                        placeholder = { Text(stringResource(R.string.pc_pair_qr_hint)) },
                        minLines = 3,
                        maxLines = 5,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedButton(
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            val clip = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
                            if (!clip.isNullOrBlank()) {
                                qrRaw = clip
                                errorMsg = null
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.ContentPaste, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.pc_pair_paste_clipboard))
                    }
                } else {
                    OutlinedTextField(
                        value = addrText,
                        onValueChange = {
                            addrText = it
                            errorMsg = null
                        },
                        label = { Text(stringResource(R.string.pc_pair_addr_label)) },
                        placeholder = { Text("192.168.1.10:47821") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = pinText,
                        onValueChange = {
                            pinText = it
                            errorMsg = null
                        },
                        label = { Text(stringResource(R.string.pc_pair_pin_label)) },
                        placeholder = { Text("123456") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                if (errorMsg != null) {
                    Text(
                        text = errorMsg!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !isPairing,
                onClick = {
                    scope.launch {
                        errorMsg = null
                        isPairing = true
                        var hasTs = false
                        val result = if (modeIndex == 0) {
                            val parsed = PcLinkManager.parsePairingQrJson(qrRaw)
                            if (parsed == null) {
                                isPairing = false
                                errorMsg = context.getString(R.string.pc_pair_qr_invalid)
                                return@launch
                            }
                            hasTs = parsed.tailscaleIp.isNotBlank()
                            PcLinkManager.pairFromQr(context, parsed, settings)
                        } else {
                            if (addrText.isBlank() || pinText.isBlank()) {
                                isPairing = false
                                errorMsg = context.getString(R.string.pc_pair_qr_invalid)
                                return@launch
                            }
                            hasTs = PcLinkManager.isTailscaleIp(addrText)
                            PcLinkManager.pairPc(context, addrText, pinText)
                        }
                        isPairing = false
                        if (result.ok && result.peer != null) {
                            onPaired(result.peer)
                        } else {
                            errorMsg = context.getString(
                                R.string.pc_pair_failed,
                                formatLocalizedOfflineReason(context, result.error, hasTs)
                            )
                        }
                    }
                }
            ) {
                if (isPairing) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.pc_pair_pairing))
                } else {
                    Text(stringResource(R.string.pc_pair_connect))
                }
            }
        },
        dismissButton = {
            TextButton(enabled = !isPairing, onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}
