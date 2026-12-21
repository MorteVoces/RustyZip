package com.rustyzip.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.widget.Toast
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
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
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.rustyzip.app.R
import com.rustyzip.app.core.ArchiveEntry
import com.rustyzip.app.core.ArchiveFormat
import com.rustyzip.app.core.DiscoveredPc
import com.rustyzip.app.core.Formatters
import com.rustyzip.app.core.LinkRouteMode
import com.rustyzip.app.core.LinkTransferItem
import com.rustyzip.app.core.PairedPc
import com.rustyzip.app.core.PcLinkManager
import com.rustyzip.app.core.PcLinkSettings
import com.rustyzip.app.core.RemoteArchive
import com.rustyzip.app.core.StorageModule
import com.rustyzip.app.ui.components.FolderPickerDialog
import kotlinx.coroutines.Dispatchers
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
    onOpenFolder: (File) -> Unit = {}
) {
    val context = LocalContext.current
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
    var networkChangeTick by remember { mutableIntStateOf(0) }
    var isCheckingOnline by remember { mutableStateOf(false) }
    var serverRunning by remember { mutableStateOf(false) }
    var serverPort by remember { mutableIntStateOf(PcLinkManager.DEFAULT_PORT) }
    var knownIncomingCount by remember { mutableIntStateOf(-1) }
    var incomingBanner by remember { mutableStateOf<Pair<String, File>?>(null) }

    var showPairDialog by remember { mutableStateOf(false) }
    var pairPrefillAddr by remember { mutableStateOf("") }
    var showTailscaleDialog by remember { mutableStateOf(false) }
    var showRemotePeekSheet by remember { mutableStateOf(false) }
    var showBackupFolderPicker by remember { mutableStateOf(false) }
    var showSaveDirPicker by remember { mutableStateOf(false) }

    val activePc = remember(pairedPcs, activePcId) {
        pairedPcs.firstOrNull { it.deviceId == activePcId } ?: pairedPcs.firstOrNull()
    }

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
        if (knownIncomingCount < 0) {
            knownIncomingCount = loaded.third.transfers.count { !it.direction.equals("send", ignoreCase = true) }
        }
    }

    // Watch OS network transitions (home Wi-Fi <-> 4G/5G / Tailscale VPN) and trigger silent re-probe
    DisposableEffect(activePc?.deviceId) {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val callback = if (activePc != null && cm != null) {
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    networkChangeTick++
                }

                override fun onLost(network: Network) {
                    networkChangeTick++
                }

                override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                    networkChangeTick++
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

    // Auto-ping active PC silently on open or when active PC / route / network changes
    LaunchedEffect(
        activePc?.deviceId,
        activePc?.tailscaleAddr,
        settings.routeMode,
        settings.allowLan,
        settings.allowUsb,
        settings.allowP2p,
        networkChangeTick
    ) {
        val target = activePc ?: return@LaunchedEffect
        if (networkChangeTick > 0) {
            delay(250L)
        }
        isCheckingOnline = true
        val res = PcLinkManager.pingPc(target, settings, context)
        isCheckingOnline = false
        onlineStatus = res.ok
        if (res.activeRoute.isNotBlank()) activeRoute = res.activeRoute
        if (res.activeAddr.isNotBlank()) activeAddr = res.activeAddr
        if (res.activeRoute == "lan" && res.activeAddr.isNotBlank() && res.activeAddr != target.lastAddr) {
            pairedPcs = withContext(Dispatchers.IO) { PcLinkManager.getPairedPcs(context) }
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
        scope.launch {
            val res = PcLinkManager.startOrStopPhoneReceiver(context, enabled, next)
            serverRunning = res.running
            serverPort = res.port
            if (!res.ok && res.error != null) {
                Toast.makeText(context, res.error, Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun handlePairedPc(pc: PairedPc) {
        scope.launch {
            val nextSettings = if (!settings.receiveServerEnabled) {
                settings.copy(receiveServerEnabled = true).also {
                    withContext(Dispatchers.IO) { PcLinkManager.saveSettings(context, it) }
                }
            } else {
                settings
            }
            settings = nextSettings
            val receiverStatus = withContext(Dispatchers.IO) {
                PcLinkManager.startOrStopPhoneReceiver(context, true, nextSettings)
            }
            val refreshed = withContext(Dispatchers.IO) { PcLinkManager.getPairedPcs(context) }
            pairedPcs = refreshed
            activePcId = pc.deviceId
            onlineStatus = true
            serverRunning = receiverStatus.running
            serverPort = receiverStatus.port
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
                        Toast.makeText(
                            context,
                            res.error ?: context.getString(R.string.pc_qr_invalid),
                            Toast.LENGTH_LONG
                        ).show()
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

    fun pingActivePc(target: PairedPc) {
        scope.launch {
            isCheckingOnline = true
            val res = PcLinkManager.pingPc(target, settings, context)
            isCheckingOnline = false
            onlineStatus = res.ok
            if (res.activeRoute.isNotBlank()) activeRoute = res.activeRoute
            if (res.activeAddr.isNotBlank()) activeAddr = res.activeAddr
            if (res.activeRoute == "lan" && res.activeAddr.isNotBlank() && res.activeAddr != target.lastAddr) {
                pairedPcs = withContext(Dispatchers.IO) { PcLinkManager.getPairedPcs(context) }
            }
            val msg = if (res.ok) {
                context.getString(
                    R.string.pc_ping_ok,
                    res.deviceName.ifBlank { target.deviceName },
                    res.sharedArchiveCount
                )
            } else {
                context.getString(R.string.pc_ping_failed, res.error ?: "Offline")
            }
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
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
                    IconButton(
                        onClick = {
                            if (activePc != null) {
                                pingActivePc(activePc)
                            } else {
                                showPairDialog = true
                            }
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = stringResource(R.string.action_refresh)
                        )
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

            // 0b. PC Link Master Switch (ON/OFF)
            item(key = "pc_master_switch") {
                PcLinkMasterSwitchCard(
                    serverRunning = serverRunning,
                    serverPort = serverPort,
                    onToggle = ::toggleReceiveServer
                )
            }

            // 0c. Compact Control Center Quick Row (Tailscale, Moonlight, RustDesk, Copy TS IP)
            item(key = "pc_control_center_row") {
                ControlCenterQuickRow(
                    activePc = activePc,
                    onOpenTailscale = { launchAppOrPlayStore(context, PKG_TAILSCALE) },
                    onOpenMoonlight = { launchAppOrPlayStore(context, PKG_MOONLIGHT) },
                    onOpenRustDesk = { launchAppOrPlayStore(context, PKG_RUSTDESK) },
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

            // 1. PC Connection & Pairing Card
            item(key = "pc_connection_card") {
                PcConnectionCard(
                    activePc = activePc,
                    settings = settings,
                    onlineStatus = onlineStatus,
                    liveRoute = activeRoute,
                    liveAddr = activeAddr,
                    isCheckingOnline = isCheckingOnline,
                    isDiscovering = isDiscovering,
                    discoveredPcs = discoveredPcs,
                    pairedPcs = pairedPcs,
                    onScanQr = { launchCameraQrScanner() },
                    onOpenPairDialog = { prefill ->
                        pairPrefillAddr = prefill
                        showPairDialog = true
                    },
                    onEditTailscaleIp = { showTailscaleDialog = true },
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
                    onSelectPc = { pc ->
                        activePcId = pc.deviceId
                        onlineStatus = null
                        activeRoute = null
                        activeAddr = null
                        scope.launch(Dispatchers.IO) {
                            PcLinkManager.setActivePcId(context, pc.deviceId)
                        }
                    },
                    onPingPc = { pc -> pingActivePc(pc) },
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
                        }
                    }
                )
            }

            // 2. 1-Tap Quick Actions Row
            item(key = "pc_quick_actions") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.pc_quick_actions_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        PcQuickActionTile(
                            icon = Icons.AutoMirrored.Rounded.Send,
                            title = stringResource(R.string.pc_quick_send),
                            subtitle = stringResource(R.string.pc_quick_send_sub),
                            enabled = activePc != null && activeTransfer == null,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                activePc?.let { onPickFilesToSend(it, settings) }
                            }
                        )
                        PcQuickActionTile(
                            icon = Icons.Default.Visibility,
                            title = stringResource(R.string.pc_quick_peek),
                            subtitle = stringResource(R.string.pc_quick_peek_sub),
                            enabled = activePc != null,
                            modifier = Modifier.weight(1f),
                            onClick = { showRemotePeekSheet = true }
                        )
                        PcQuickActionTile(
                            icon = Icons.Default.Backup,
                            title = stringResource(R.string.pc_quick_backup),
                            subtitle = stringResource(R.string.pc_quick_backup_sub),
                            enabled = activePc != null && activeTransfer == null,
                            modifier = Modifier.weight(1f),
                            onClick = { showBackupFolderPicker = true }
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Button(
                        enabled = activePc != null,
                        onClick = { activePc?.let { onBrowsePcFiles(it, settings) } },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Default.Folder, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.pc_quick_browse_files),
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    FilledTonalButton(
                        enabled = activePc != null,
                        onClick = { activePc?.let { onOpenRemoteControl(it, settings) } },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Default.TouchApp, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.pc_quick_control),
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            // 3. Live Transfer Progress & History Card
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

            // 4. Easy Connection Settings Card
            item(key = "pc_settings_card") {
                ConnectionSettingsCard(
                    settings = settings,
                    serverRunning = serverRunning,
                    serverPort = serverPort,
                    onToggleReceiveServer = ::toggleReceiveServer,
                    onSelectRoute = { mode ->
                        updateSettings(settings.copy(routeMode = mode))
                    },
                    onToggleAllowLan = { v -> updateSettings(settings.copy(allowLan = v)) },
                    onToggleAllowUsb = { v -> updateSettings(settings.copy(allowUsb = v)) },
                    onToggleAllowP2p = { v -> updateSettings(settings.copy(allowP2p = v)) },
                    onToggleAutoPack = { v -> updateSettings(settings.copy(autoPackRzx = v)) },
                    onToggleAutoAccept = { v -> updateSettings(settings.copy(autoAcceptFromPc = v)) },
                    onPickSaveDir = { showSaveDirPicker = true }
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

    if (showRemotePeekSheet && activePc != null) {
        RemotePeekBottomSheet(
            pc = activePc,
            settings = settings,
            onDismiss = { showRemotePeekSheet = false }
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
}

private const val PKG_TAILSCALE = "com.tailscale.ipn"
private const val PKG_MOONLIGHT = "com.limelight"
private const val PKG_RUSTDESK = "com.carriez.flutter_hbb"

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
                    text = stringResource(R.string.pc_master_switch_title),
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
private fun ControlCenterQuickRow(
    activePc: PairedPc?,
    onOpenTailscale: () -> Unit,
    onOpenMoonlight: () -> Unit,
    onOpenRustDesk: () -> Unit,
    onCopyTailscaleIp: (String) -> Unit
) {
    val cleanTsIp = activePc?.tailscaleAddr?.trim()?.substringBefore(':').orEmpty()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        AssistChip(
            onClick = onOpenTailscale,
            leadingIcon = {
                Icon(Icons.Default.Public, contentDescription = null, modifier = Modifier.size(16.dp))
            },
            label = { Text(stringResource(R.string.pc_shortcut_tailscale)) }
        )
        AssistChip(
            onClick = onOpenMoonlight,
            leadingIcon = {
                Icon(Icons.Default.SportsEsports, contentDescription = null, modifier = Modifier.size(16.dp))
            },
            label = { Text(stringResource(R.string.pc_shortcut_moonlight)) }
        )
        AssistChip(
            onClick = onOpenRustDesk,
            leadingIcon = {
                Icon(Icons.Default.DesktopWindows, contentDescription = null, modifier = Modifier.size(16.dp))
            },
            label = { Text(stringResource(R.string.pc_shortcut_rustdesk)) }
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
private fun PcConnectionCard(
    activePc: PairedPc?,
    settings: PcLinkSettings,
    onlineStatus: Boolean?,
    liveRoute: String?,
    liveAddr: String?,
    isCheckingOnline: Boolean,
    isDiscovering: Boolean,
    discoveredPcs: List<DiscoveredPc>,
    pairedPcs: List<PairedPc>,
    onScanQr: () -> Unit,
    onOpenPairDialog: (String) -> Unit,
    onEditTailscaleIp: () -> Unit,
    onDiscover: () -> Unit,
    onSelectPc: (PairedPc) -> Unit,
    onPingPc: (PairedPc) -> Unit,
    onRemovePc: (PairedPc) -> Unit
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
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (activePc == null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.size(48.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Computer,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer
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
            } else {
                val (fallbackAddr, fallbackRoute) = remember(activePc, settings) {
                    PcLinkManager.resolveTargetAddress(activePc, settings)
                }
                val displayedRoute = liveRoute?.takeIf { it.isNotBlank() } ?: fallbackRoute
                val displayedAddr = liveAddr?.takeIf { it.isNotBlank() } ?: fallbackAddr
                val routeBadgeText = when (displayedRoute) {
                    "usb" -> stringResource(R.string.pc_route_pill_usb)
                    "tailscale" -> stringResource(R.string.pc_route_pill_tailscale)
                    "p2p" -> stringResource(R.string.pc_route_badge_p2p)
                    else -> stringResource(R.string.pc_route_pill_lan)
                }
                val routePillBg = when (displayedRoute) {
                    "usb" -> Color(0xFF1565C0).copy(alpha = 0.16f)
                    "tailscale" -> Color(0xFF7B1FA2).copy(alpha = 0.18f)
                    "lan" -> Color(0xFF2E7D32).copy(alpha = 0.16f)
                    else -> MaterialTheme.colorScheme.secondaryContainer
                }
                val routePillFg = when (displayedRoute) {
                    "usb" -> Color(0xFF1E88E5)
                    "tailscale" -> Color(0xFFAB47BC)
                    "lan" -> Color(0xFF43A047)
                    else -> MaterialTheme.colorScheme.onSecondaryContainer
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.size(48.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Computer,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = activePc.deviceName,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            Surface(
                                color = routePillBg,
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Text(
                                    text = routeBadgeText,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = routePillFg,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                )
                            }
                        }
                        Spacer(Modifier.height(2.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = displayedAddr,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val statusLabel = when {
                                isCheckingOnline -> stringResource(R.string.pc_status_checking)
                                onlineStatus == true -> stringResource(R.string.pc_status_online)
                                onlineStatus == false -> stringResource(R.string.pc_status_offline)
                                else -> null
                            }
                            if (statusLabel != null) {
                                Text(
                                    text = "• $statusLabel",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = when (onlineStatus) {
                                        true -> MaterialTheme.colorScheme.primary
                                        false -> MaterialTheme.colorScheme.error
                                        null -> MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }
                        }
                    }
                    IconButton(onClick = { onPingPc(activePc) }) {
                        if (isCheckingOnline) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(
                                imageVector = Icons.Default.NetworkCheck,
                                contentDescription = stringResource(R.string.pc_ping_action),
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
                val tsHost = activePc.tailscaleAddr.trim().substringBefore(':')
                AssistChip(
                    onClick = onEditTailscaleIp,
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.VpnKey,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = {
                        Text(
                            text = if (tsHost.isNotBlank()) {
                                stringResource(R.string.pc_edit_tailscale_ip, tsHost)
                            } else {
                                stringResource(R.string.pc_set_tailscale_ip)
                            },
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = onScanQr,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.QrCode2, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.pc_action_pair), maxLines = 1)
                }
                FilledTonalButton(
                    onClick = onDiscover,
                    enabled = !isDiscovering,
                    modifier = Modifier.weight(1f)
                ) {
                    if (isDiscovering) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Default.Radar, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (isDiscovering) {
                            stringResource(R.string.pc_discovering)
                        } else {
                            stringResource(R.string.pc_action_discover)
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            TextButton(
                onClick = { onOpenPairDialog("") },
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)
            ) {
                Text(
                    text = stringResource(R.string.pc_pair_manual_pin),
                    style = MaterialTheme.typography.labelMedium
                )
            }

            // Discovered Nearby PCs
            if (discoveredPcs.isNotEmpty()) {
                HorizontalDivider()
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
                            .clickable { onOpenPairDialog(fullAddr) }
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
                                modifier = Modifier.size(20.dp)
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

            // Trusted PCs List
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
                                modifier = Modifier.size(20.dp)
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
                                Text(
                                    text = pc.lastAddr,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1
                                )
                            }
                            IconButton(onClick = { onPingPc(pc) }) {
                                Icon(
                                    Icons.Default.NetworkCheck,
                                    contentDescription = stringResource(R.string.pc_ping_action),
                                    modifier = Modifier.size(18.dp)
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
        }
    }
}

@Composable
private fun PcQuickActionTile(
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
        shape = RoundedCornerShape(14.dp),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Surface(
                color = if (enabled) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                },
                shape = RoundedCornerShape(10.dp),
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
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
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

            if (transfers.isEmpty() && activeTransfer == null) {
                Text(
                    text = stringResource(R.string.pc_transfer_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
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
}

@Composable
private fun ConnectionSettingsCard(
    settings: PcLinkSettings,
    serverRunning: Boolean,
    serverPort: Int,
    onToggleReceiveServer: (Boolean) -> Unit,
    onSelectRoute: (LinkRouteMode) -> Unit,
    onToggleAllowLan: (Boolean) -> Unit,
    onToggleAllowUsb: (Boolean) -> Unit,
    onToggleAllowP2p: (Boolean) -> Unit,
    onToggleAutoPack: (Boolean) -> Unit,
    onToggleAutoAccept: (Boolean) -> Unit,
    onPickSaveDir: () -> Unit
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
                text = stringResource(R.string.pc_settings_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )

            // Receive from Windows toggle
            SettingToggleRow(
                title = stringResource(R.string.pc_setting_receive),
                subtitle = if (serverRunning) {
                    stringResource(R.string.pc_setting_receive_running, serverPort)
                } else {
                    stringResource(R.string.pc_setting_receive_sub)
                },
                checked = serverRunning,
                onCheckedChange = onToggleReceiveServer
            )

            HorizontalDivider()

            // Preferred Route chips
            Text(
                text = stringResource(R.string.pc_setting_route),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    LinkRouteMode.AUTO to R.string.pc_route_auto,
                    LinkRouteMode.WIFI_LAN to R.string.pc_route_wifi,
                    LinkRouteMode.USB to R.string.pc_route_usb,
                    LinkRouteMode.REMOTE_P2P to R.string.pc_route_p2p
                ).forEach { (mode, labelRes) ->
                    FilterChip(
                        selected = settings.routeMode == mode,
                        onClick = { onSelectRoute(mode) },
                        label = { Text(stringResource(labelRes)) }
                    )
                }
            }

            // Individual transport toggles
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = settings.allowLan,
                    onClick = { onToggleAllowLan(!settings.allowLan) },
                    label = { Text(stringResource(R.string.pc_setting_allow_lan)) }
                )
                FilterChip(
                    selected = settings.allowUsb,
                    onClick = { onToggleAllowUsb(!settings.allowUsb) },
                    label = { Text(stringResource(R.string.pc_setting_allow_usb)) }
                )
                FilterChip(
                    selected = settings.allowP2p,
                    onClick = { onToggleAllowP2p(!settings.allowP2p) },
                    label = { Text(stringResource(R.string.pc_setting_allow_p2p)) }
                )
            }

            HorizontalDivider()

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
                        val result = if (modeIndex == 0) {
                            val parsed = PcLinkManager.parsePairingQrJson(qrRaw)
                            if (parsed == null) {
                                isPairing = false
                                errorMsg = context.getString(R.string.pc_pair_qr_invalid)
                                return@launch
                            }
                            PcLinkManager.pairFromQr(context, parsed, settings)
                        } else {
                            if (addrText.isBlank() || pinText.isBlank()) {
                                isPairing = false
                                errorMsg = context.getString(R.string.pc_pair_qr_invalid)
                                return@launch
                            }
                            PcLinkManager.pairPc(context, addrText, pinText)
                        }
                        isPairing = false
                        if (result.ok && result.peer != null) {
                            onPaired(result.peer)
                        } else {
                            errorMsg = context.getString(
                                R.string.pc_pair_failed,
                                result.error ?: "Error"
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RemotePeekBottomSheet(
    pc: PairedPc,
    settings: PcLinkSettings,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var isLoadingArchives by remember { mutableStateOf(true) }
    var archives by remember { mutableStateOf<List<RemoteArchive>>(emptyList()) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    var selectedArchive by remember { mutableStateOf<RemoteArchive?>(null) }
    var isLoadingEntries by remember { mutableStateOf(false) }
    var entries by remember { mutableStateOf<List<ArchiveEntry>>(emptyList()) }
    var password by remember { mutableStateOf("") }
    var pullingEntryPath by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(pc.deviceId) {
        isLoadingArchives = true
        errorMsg = null
        val res = PcLinkManager.listRemoteArchives(pc, settings, context)
        isLoadingArchives = false
        if (res.ok) {
            archives = res.archives
        } else {
            errorMsg = res.error
        }
    }

    fun loadEntries(archive: RemoteArchive, pwd: String? = null) {
        selectedArchive = archive
        scope.launch {
            isLoadingEntries = true
            errorMsg = null
            val res = PcLinkManager.peekRemoteArchive(pc, archive.path, pwd, settings, context)
            isLoadingEntries = false
            if (res.ok) {
                entries = res.entries
            } else {
                entries = emptyList()
                errorMsg = res.error
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (selectedArchive != null) {
                    IconButton(onClick = {
                        selectedArchive = null
                        entries = emptyList()
                        errorMsg = null
                    }) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.action_back)
                        )
                    }
                }
                Text(
                    text = selectedArchive?.name ?: stringResource(R.string.pc_peek_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = stringResource(R.string.action_close))
                }
            }

            if (selectedArchive != null) {
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    placeholder = { Text(stringResource(R.string.pc_peek_password_hint)) },
                    singleLine = true,
                    trailingIcon = {
                        IconButton(onClick = { loadEntries(selectedArchive!!, password.ifBlank { null }) }) {
                            Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.action_refresh))
                        }
                    },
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

            when {
                selectedArchive == null && isLoadingArchives -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator()
                            Spacer(Modifier.height(10.dp))
                            Text(stringResource(R.string.pc_peek_loading))
                        }
                    }
                }
                selectedArchive == null && archives.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = stringResource(R.string.pc_peek_empty),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                selectedArchive == null -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(340.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(archives, key = { it.path }) { arch ->
                            Card(
                                onClick = { loadEntries(arch, null) },
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        Icons.Default.FolderZip,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = arch.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${arch.format.uppercase()} • ${Formatters.formatSize(arch.sizeBytes)}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                isLoadingEntries -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator()
                            Spacer(Modifier.height(10.dp))
                            Text(stringResource(R.string.pc_peek_entries_loading))
                        }
                    }
                }
                entries.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = stringResource(R.string.pc_peek_entries_empty),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                else -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(340.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(entries, key = { it.path }) { entry ->
                            val isPullingThis = pullingEntryPath == entry.path
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = if (entry.isDir) {
                                            Icons.Default.Folder
                                        } else {
                                            Icons.AutoMirrored.Filled.InsertDriveFile
                                        },
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = entry.name.ifBlank { entry.path },
                                            style = MaterialTheme.typography.bodyMedium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (!entry.isDir) {
                                            Text(
                                                text = Formatters.formatSize(entry.size),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    if (!entry.isDir) {
                                        FilledTonalButton(
                                            enabled = pullingEntryPath == null,
                                            onClick = {
                                                val targetArch = selectedArchive ?: return@FilledTonalButton
                                                scope.launch {
                                                    pullingEntryPath = entry.path
                                                    val destDir = settings.saveDir
                                                        .ifBlank { PcLinkManager.defaultReceiveDir().absolutePath }
                                                    File(destDir).mkdirs()
                                                    val res = PcLinkManager.pullRemoteEntry(
                                                        pc = pc,
                                                        archivePath = targetArch.path,
                                                        entryPath = entry.path,
                                                        destDir = destDir,
                                                        password = password.ifBlank { null },
                                                        settings = settings,
                                                        context = context
                                                    )
                                                    pullingEntryPath = null
                                                    if (res.ok) {
                                                        Toast.makeText(
                                                            context,
                                                            context.getString(
                                                                R.string.pc_peek_pulled_ok,
                                                                res.savedPath ?: destDir
                                                            ),
                                                            Toast.LENGTH_LONG
                                                        ).show()
                                                    } else {
                                                        errorMsg = res.error
                                                    }
                                                }
                                            }
                                        ) {
                                            if (isPullingThis) {
                                                CircularProgressIndicator(
                                                    modifier = Modifier.size(16.dp),
                                                    strokeWidth = 2.dp
                                                )
                                            } else {
                                                Icon(
                                                    Icons.Default.Download,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Spacer(Modifier.width(4.dp))
                                                Text(stringResource(R.string.pc_peek_pull_action))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
