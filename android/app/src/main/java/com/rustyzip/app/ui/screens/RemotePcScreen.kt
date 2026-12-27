package com.rustyzip.app.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Gamepad
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Monitor
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rustyzip.app.R
import com.rustyzip.app.core.AppUpdater
import com.rustyzip.app.core.CompanionApkAsset
import com.rustyzip.app.core.Formatters
import com.rustyzip.app.core.NativeEngine
import com.rustyzip.app.core.PairedPc
import com.rustyzip.app.core.PcLinkManager
import com.rustyzip.app.core.PcLinkSettings
import com.rustyzip.app.core.RprPrefs
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.hypot
import kotlin.math.roundToInt

@OptIn(ExperimentalCoroutinesApi::class)
private val RemoteInputDispatcher = Dispatchers.IO.limitedParallelism(1)

private fun isPackageInstalled(context: Context, pkg: String): Boolean =
    runCatching { context.packageManager.getLaunchIntentForPackage(pkg) != null }.getOrDefault(false)

private fun launchPackage(context: Context, pkg: String): Boolean =
    runCatching {
        val intent = context.packageManager.getLaunchIntentForPackage(pkg) ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        true
    }.getOrDefault(false)

private fun openUrl(context: Context, url: String) {
    runCatching {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}

private data class CompanionDownloadState(
    val appId: String,
    val fetching: Boolean = true,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val error: String? = null
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemotePcScreen(
    pc: PairedPc,
    settings: PcLinkSettings,
    onInstallApk: (File) -> Unit = {},
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    var companionDl by remember { mutableStateOf<CompanionDownloadState?>(null) }
    var companionDlJob by remember { mutableStateOf<Job?>(null) }

    fun cancelCompanionDownload() {
        companionDlJob?.cancel()
        companionDlJob = null
        companionDl = null
    }

    fun startCompanionDownload(
        appId: String,
        repo: String,
        picker: (List<CompanionApkAsset>) -> CompanionApkAsset?
    ) {
        companionDlJob?.cancel()
        companionDl = CompanionDownloadState(appId = appId, fetching = true)
        companionDlJob = scope.launch {
            try {
                val asset = AppUpdater.fetchLatestRepoApk(repo, picker).getOrThrow()
                companionDl = CompanionDownloadState(
                    appId = appId,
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
                        companionDl = CompanionDownloadState(
                            appId = appId,
                            fetching = false,
                            downloadedBytes = cur,
                            totalBytes = if (tot > 0L) tot else asset.sizeBytes
                        )
                    }
                ).getOrThrow()
                companionDl = null
                companionDlJob = null
                onInstallApk(apkFile)
            } catch (_: CancellationException) {
                companionDl = null
            } catch (e: Throwable) {
                companionDl = CompanionDownloadState(
                    appId = appId,
                    fetching = false,
                    error = e.message ?: "Download failed"
                )
            }
        }
    }

    val targetAddr = remember(pc, settings) {
        PcLinkManager.resolveTargetAddress(pc, settings).first
    }

    var sensitivity by remember { mutableFloatStateOf(1.6f) }
    var showSensitivity by remember { mutableStateOf(false) }
    var showKeyboardBar by remember { mutableStateOf(false) }
    var textDraft by remember { mutableStateOf("") }
    var showLiveScreenSheet by remember { mutableStateOf(false) }

    fun emitInput(
        kind: String,
        dx: Int = 0,
        dy: Int = 0,
        button: String = "",
        text: String = "",
        key: String = ""
    ) {
        scope.launch(RemoteInputDispatcher) {
            NativeEngine.linkSendRemoteInput(targetAddr, pc.secretHex, kind, dx, dy, button, text, key)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            scope.launch(RemoteInputDispatcher) {
                NativeEngine.linkCloseRemoteInput()
            }
        }
    }

    // Live Screen: switch the PC to Phone Mode (resolution + Touch Profile) while the stream
    // app is in front, and switch it back when the user returns here. Only undoes a Phone Mode
    // that this screen turned on, never one the user enabled by hand.
    var autoPhoneMode by remember { mutableStateOf(RprPrefs.getAutoPhoneModeOnLiveScreen(context)) }
    var phoneModeAutoEnabled by rememberSaveable { mutableStateOf(false) }

    fun launchStreamApp(pkg: String) {
        if (autoPhoneMode && !phoneModeAutoEnabled) {
            scope.launch {
                val current = PcLinkManager.getRemoteDisplayMode(context, pc, settings)
                if (current.ok && current.status?.supported == true && !current.status.phoneMode) {
                    val res = PcLinkManager.setRemotePhoneDisplayMode(
                        context = context,
                        pc = pc,
                        enabled = true,
                        settings = settings
                    )
                    if (res.ok) phoneModeAutoEnabled = true
                }
            }
        }
        launchPackage(context, pkg)
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && phoneModeAutoEnabled) {
                phoneModeAutoEnabled = false
                scope.launch {
                    PcLinkManager.setRemotePhoneDisplayMode(
                        context = context,
                        pc = pc,
                        enabled = false,
                        settings = settings
                    )
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    BackHandler(onBack = onClose)

    val shortcuts = remember {
        listOf(
            "Esc" to "esc",
            "Win" to "win",
            "Alt+Tab" to "alt_tab",
            "Tab" to "tab",
            "⌫" to "backspace",
            "↵" to "enter",
            "Copy" to "copy",
            "Paste" to "paste",
            "Undo" to "undo",
            "←" to "left",
            "↑" to "up",
            "↓" to "down",
            "→" to "right"
        )
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .imePadding(),
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                    }
                },
                title = {
                    Column {
                        Text(
                            text = pc.deviceName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = stringResource(R.string.remote_pc_subtitle),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    FilledTonalButton(
                        onClick = {
                            val hasArtemis = isPackageInstalled(context, AppUpdater.PKG_ARTEMIS)
                            val hasLegacyMoonlight = isPackageInstalled(context, AppUpdater.PKG_MOONLIGHT_LEGACY)
                            val streamPkg = when {
                                hasArtemis -> AppUpdater.PKG_ARTEMIS
                                hasLegacyMoonlight -> AppUpdater.PKG_MOONLIGHT_LEGACY
                                else -> null
                            }
                            val hasRustDesk = isPackageInstalled(context, AppUpdater.PKG_RUSTDESK)
                            if (streamPkg != null && !hasRustDesk) {
                                launchStreamApp(streamPkg)
                            } else if (hasRustDesk && streamPkg == null) {
                                launchStreamApp(AppUpdater.PKG_RUSTDESK)
                            } else {
                                showLiveScreenSheet = true
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Icon(Icons.Default.Cast, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.remote_pc_live_screen), style = MaterialTheme.typography.labelMedium)
                    }
                    IconButton(onClick = { showSensitivity = !showSensitivity }) {
                        Icon(Icons.Default.Tune, contentDescription = null)
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .navigationBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (showSensitivity) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    tonalElevation = 2.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                  Column {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.remote_pc_auto_phone_mode),
                                style = MaterialTheme.typography.labelMedium
                            )
                            Text(
                                text = stringResource(R.string.remote_pc_auto_phone_mode_desc),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = autoPhoneMode,
                            onCheckedChange = {
                                autoPhoneMode = it
                                RprPrefs.setAutoPhoneModeOnLiveScreen(context, it)
                            }
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.remote_pc_speed),
                            style = MaterialTheme.typography.labelMedium
                        )
                        Slider(
                            value = sensitivity,
                            onValueChange = { sensitivity = it },
                            valueRange = 0.6f..3.5f,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = String.format("%.1fx", sensitivity),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                  }
                }
            }

            // Media & Keyboard quick row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    tonalElevation = 2.dp,
                    modifier = Modifier.weight(1f)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        IconButton(onClick = { emitInput("key", key = "prev") }) {
                            Icon(Icons.Default.SkipPrevious, contentDescription = null)
                        }
                        IconButton(onClick = { emitInput("key", key = "play_pause") }) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null)
                        }
                        IconButton(onClick = { emitInput("key", key = "next") }) {
                            Icon(Icons.Default.SkipNext, contentDescription = null)
                        }
                        IconButton(onClick = { emitInput("key", key = "vol_down") }) {
                            Icon(Icons.AutoMirrored.Filled.VolumeDown, contentDescription = null)
                        }
                        IconButton(onClick = { emitInput("key", key = "vol_up") }) {
                            Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = null)
                        }
                    }
                }
                FilledTonalButton(
                    onClick = { showKeyboardBar = !showKeyboardBar },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.height(48.dp)
                ) {
                    Icon(Icons.Default.Keyboard, contentDescription = null)
                }
            }

            // Shortcut strip
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(shortcuts, key = { it.second }) { (label, keyName) ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        tonalElevation = 2.dp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                emitInput("key", key = keyName)
                            }
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }
            }

            // Inline Keyboard Input Bar
            if (showKeyboardBar) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = textDraft,
                        onValueChange = { textDraft = it },
                        placeholder = { Text(stringResource(R.string.remote_pc_type_hint)) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(
                            onSend = {
                                if (textDraft.isNotEmpty()) {
                                    emitInput("text", text = textDraft)
                                    textDraft = ""
                                } else {
                                    emitInput("key", key = "enter")
                                }
                            }
                        )
                    )
                    Button(
                        onClick = {
                            if (textDraft.isNotEmpty()) {
                                emitInput("text", text = textDraft)
                                textDraft = ""
                            } else {
                                emitInput("key", key = "enter")
                            }
                        },
                        modifier = Modifier.height(54.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null)
                    }
                }
            }

            // Main Trackpad Surface (1-finger move/tap, 2-finger tap=right click, 2-finger drag=scroll)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(RoundedCornerShape(22.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .border(
                        width = 1.dp,
                        color = MaterialTheme.colorScheme.outlineVariant,
                        shape = RoundedCornerShape(22.dp)
                    )
                    .pointerInput(sensitivity, targetAddr) {
                        awaitEachGesture {
                            val first = awaitFirstDown(requireUnconsumed = false)
                            val downTime = System.currentTimeMillis()
                            var maxPointers = 1
                            var totalDist = 0f
                            var scrollAccumY = 0f
                            var scrollAccumX = 0f
                            var moveAccumX = 0f
                            var moveAccumY = 0f
                            var lastCentroid: Offset? = null

                            while (true) {
                                val event = awaitPointerEvent()
                                val pressed = event.changes.filter { it.pressed }
                                if (pressed.size > maxPointers) maxPointers = pressed.size

                                if (pressed.isEmpty()) {
                                    val elapsed = System.currentTimeMillis() - downTime
                                    if (elapsed < 260L && totalDist < 18f) {
                                        if (maxPointers >= 2) {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            emitInput("click", button = "right")
                                        } else {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            emitInput("click", button = "left")
                                        }
                                    }
                                    break
                                }

                                if (pressed.size >= 2) {
                                    var cx = 0f
                                    var cy = 0f
                                    for (c in pressed) {
                                        cx += c.position.x
                                        cy += c.position.y
                                        c.consume()
                                    }
                                    val centroid = Offset(cx / pressed.size, cy / pressed.size)
                                    val prev = lastCentroid
                                    if (prev != null) {
                                        val d = centroid - prev
                                        totalDist += hypot(d.x, d.y)
                                        scrollAccumY += d.y
                                        scrollAccumX += d.x
                                        val stepY = (scrollAccumY / 10f).toInt()
                                        val stepX = (scrollAccumX / 10f).toInt()
                                        if (stepY != 0 || stepX != 0) {
                                            scrollAccumY -= stepY * 10f
                                            scrollAccumX -= stepX * 10f
                                            // Windows wheel delta: 120 per notch
                                            emitInput("scroll", dx = -stepX * 30, dy = stepY * 30)
                                        }
                                    }
                                    lastCentroid = centroid
                                } else {
                                    lastCentroid = null
                                    val c = pressed[0]
                                    val delta = c.positionChange()
                                    if (delta != Offset.Zero) {
                                        c.consume()
                                        totalDist += hypot(delta.x, delta.y)
                                        moveAccumX += delta.x * sensitivity
                                        moveAccumY += delta.y * sensitivity
                                        val ix = moveAccumX.roundToInt()
                                        val iy = moveAccumY.roundToInt()
                                        if (ix != 0 || iy != 0) {
                                            moveAccumX -= ix
                                            moveAccumY -= iy
                                            emitInput("move", dx = ix, dy = iy)
                                        }
                                    }
                                }
                            }
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.TouchApp,
                        contentDescription = null,
                        modifier = Modifier.size(32.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                    )
                    Text(
                        text = stringResource(R.string.remote_pc_pad_hint),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                    )
                }
            }

            // Dedicated Left & Right Click Buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                FilledTonalButton(
                    modifier = Modifier
                        .weight(1f)
                        .height(54.dp),
                    shape = RoundedCornerShape(14.dp),
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        emitInput("click", button = "left")
                    }
                ) {
                    Text(stringResource(R.string.remote_pc_left_click), fontWeight = FontWeight.Medium)
                }
                FilledTonalButton(
                    modifier = Modifier
                        .weight(1f)
                        .height(54.dp),
                    shape = RoundedCornerShape(14.dp),
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        emitInput("click", button = "right")
                    }
                ) {
                    Text(stringResource(R.string.remote_pc_right_click), fontWeight = FontWeight.Medium)
                }
            }
        }
    }

    if (showLiveScreenSheet) {
        val hasArtemis = isPackageInstalled(context, AppUpdater.PKG_ARTEMIS)
        val hasLegacyMoonlight = isPackageInstalled(context, AppUpdater.PKG_MOONLIGHT_LEGACY)
        val showLegacyFallback = !hasArtemis && hasLegacyMoonlight
        val hasRustDesk = isPackageInstalled(context, AppUpdater.PKG_RUSTDESK)
        ModalBottomSheet(
            onDismissRequest = { showLiveScreenSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = stringResource(R.string.remote_pc_live_sheet_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = stringResource(R.string.remote_pc_live_sheet_sub),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                // Artemis (primary GPU streaming client) with legacy Moonlight fallback
                val artemisDl = companionDl?.takeIf { it.appId == "artemis" }
                OutlinedCard(shape = RoundedCornerShape(16.dp)) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Gamepad,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(28.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = if (showLegacyFallback) "Moonlight" else "Artemis",
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    if (showLegacyFallback) {
                                        Surface(
                                            color = MaterialTheme.colorScheme.secondaryContainer,
                                            shape = RoundedCornerShape(6.dp)
                                        ) {
                                            Text(
                                                text = stringResource(R.string.remote_pc_moonlight_legacy_badge),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                    if (hasArtemis || showLegacyFallback) {
                                        Icon(Icons.Default.CheckCircle, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                                    }
                                }
                                Text(
                                    text = stringResource(
                                        if (showLegacyFallback) R.string.remote_pc_moonlight_desc
                                        else R.string.remote_pc_artemis_desc
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (hasArtemis || showLegacyFallback) {
                                Button(onClick = {
                                    showLiveScreenSheet = false
                                    launchStreamApp(
                                        if (hasArtemis) AppUpdater.PKG_ARTEMIS else AppUpdater.PKG_MOONLIGHT_LEGACY
                                    )
                                }) {
                                    Icon(Icons.AutoMirrored.Filled.OpenInNew, null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(stringResource(R.string.remote_pc_open))
                                }
                            } else if (artemisDl != null && artemisDl.error == null) {
                                IconButton(onClick = { cancelCompanionDownload() }) {
                                    Icon(Icons.Default.Close, contentDescription = stringResource(R.string.action_cancel))
                                }
                            } else {
                                OutlinedButton(
                                    enabled = companionDl == null || companionDl?.error != null,
                                    onClick = {
                                        startCompanionDownload("artemis", AppUpdater.REPO_ARTEMIS) { assets ->
                                            AppUpdater.selectArtemisApk(assets, Build.SUPPORTED_ABIS.toList())
                                        }
                                    }
                                ) {
                                    Icon(Icons.Default.Download, null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(stringResource(R.string.remote_pc_download))
                                }
                            }
                        }
                        if (showLegacyFallback && (artemisDl == null || artemisDl.error != null)) {
                            TextButton(
                                enabled = companionDl == null || companionDl?.error != null,
                                onClick = {
                                    startCompanionDownload("artemis", AppUpdater.REPO_ARTEMIS) { assets ->
                                        AppUpdater.selectArtemisApk(assets, Build.SUPPORTED_ABIS.toList())
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Icon(Icons.Default.Download, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(stringResource(R.string.remote_pc_get_artemis))
                            }
                        }
                        if (artemisDl != null && artemisDl.error == null) {
                            if (artemisDl.fetching || artemisDl.totalBytes <= 0L) {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            } else {
                                LinearProgressIndicator(
                                    progress = { (artemisDl.downloadedBytes.toFloat() / artemisDl.totalBytes.toFloat()).coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            val pct = if (artemisDl.totalBytes > 0L) ((artemisDl.downloadedBytes * 100) / artemisDl.totalBytes).toInt() else 0
                            Text(
                                text = if (artemisDl.fetching) {
                                    stringResource(R.string.remote_pc_fetching_release)
                                } else {
                                    "${Formatters.formatSize(artemisDl.downloadedBytes)} / ${Formatters.formatSize(artemisDl.totalBytes)} ($pct%)"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else if (artemisDl?.error != null) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = artemisDl.error,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(onClick = { openUrl(context, AppUpdater.URL_ARTEMIS_RELEASES) }) {
                                    Text("GitHub")
                                }
                            }
                        }
                    }
                }

                // RustDesk
                val rdDl = companionDl?.takeIf { it.appId == "rustdesk" }
                OutlinedCard(shape = RoundedCornerShape(16.dp)) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Monitor,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(28.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text("RustDesk", fontWeight = FontWeight.SemiBold)
                                    if (hasRustDesk) {
                                        Icon(Icons.Default.CheckCircle, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                                    }
                                }
                                Text(
                                    text = stringResource(R.string.remote_pc_rustdesk_desc),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (hasRustDesk) {
                                Button(onClick = {
                                    showLiveScreenSheet = false
                                    launchStreamApp(AppUpdater.PKG_RUSTDESK)
                                }) {
                                    Icon(Icons.AutoMirrored.Filled.OpenInNew, null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(stringResource(R.string.remote_pc_open))
                                }
                            } else if (rdDl != null && rdDl.error == null) {
                                IconButton(onClick = { cancelCompanionDownload() }) {
                                    Icon(Icons.Default.Close, contentDescription = stringResource(R.string.action_cancel))
                                }
                            } else {
                                OutlinedButton(
                                    enabled = companionDl == null || companionDl?.error != null,
                                    onClick = {
                                        startCompanionDownload("rustdesk", AppUpdater.REPO_RUSTDESK) { assets ->
                                            AppUpdater.selectRustDeskApk(assets, Build.SUPPORTED_ABIS.toList())
                                        }
                                    }
                                ) {
                                    Icon(Icons.Default.Download, null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(stringResource(R.string.remote_pc_download))
                                }
                            }
                        }
                        if (rdDl != null && rdDl.error == null) {
                            if (rdDl.fetching || rdDl.totalBytes <= 0L) {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            } else {
                                LinearProgressIndicator(
                                    progress = { (rdDl.downloadedBytes.toFloat() / rdDl.totalBytes.toFloat()).coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            val pct = if (rdDl.totalBytes > 0L) ((rdDl.downloadedBytes * 100) / rdDl.totalBytes).toInt() else 0
                            Text(
                                text = if (rdDl.fetching) {
                                    stringResource(R.string.remote_pc_fetching_release)
                                } else {
                                    "${Formatters.formatSize(rdDl.downloadedBytes)} / ${Formatters.formatSize(rdDl.totalBytes)} ($pct%)"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else if (rdDl?.error != null) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = rdDl.error,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(onClick = { openUrl(context, AppUpdater.URL_RUSTDESK_RELEASES) }) {
                                    Text("GitHub")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
