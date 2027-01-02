package com.rustyzip.app.ui.screens

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rustyzip.app.R
import com.rustyzip.app.core.ArchiveEntry
import com.rustyzip.app.core.ArchiveFormat
import com.rustyzip.app.core.CompressionMode
import com.rustyzip.app.core.Formatters
import com.rustyzip.app.core.PairedPc
import com.rustyzip.app.core.PcLinkManager
import com.rustyzip.app.core.PcLinkSettings
import com.rustyzip.app.core.RemoteDriveItem
import com.rustyzip.app.core.RemoteFsEntry
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

data class RemoteBreadcrumbSegment(
    val label: String,
    val path: String
)

enum class RemoteSortMode {
    NAME,
    SIZE,
    DATE
}

/**
 * Pure-Kotlin Windows/Unix remote path & breadcrumb helper (JVM unit-testable).
 */
object RemotePcPathHelper {
    private val windowsDriveRegex = Regex("^([A-Za-z]:)(?:[\\\\/].*)?$")

    fun isWindowsPath(path: String): Boolean {
        val trimmed = path.trim()
        return windowsDriveRegex.matches(trimmed) || trimmed.contains('\\')
    }

    fun parseBreadcrumbs(path: String): List<RemoteBreadcrumbSegment> {
        val raw = path.trim()
        if (raw.isEmpty()) return emptyList()

        val driveMatch = windowsDriveRegex.matchEntire(raw)
        if (driveMatch != null) {
            val drive = driveMatch.groupValues[1].uppercase()
            val rootPath = "$drive\\"
            val rest = raw.substring(drive.length).trim('\\', '/')
            val segments = mutableListOf(RemoteBreadcrumbSegment(label = drive, path = rootPath))
            if (rest.isNotEmpty()) {
                val parts = rest.split('\\', '/').filter { it.isNotBlank() }
                var acc = drive
                for (part in parts) {
                    acc = "$acc\\$part"
                    segments.add(RemoteBreadcrumbSegment(label = part, path = acc))
                }
            }
            return segments
        }

        // Unix / generic fallback
        val normalized = raw.replace('\\', '/')
        val isAbs = normalized.startsWith("/")
        val parts = normalized.split('/').filter { it.isNotBlank() }
        if (parts.isEmpty()) {
            return if (isAbs) listOf(RemoteBreadcrumbSegment("/", "/")) else emptyList()
        }
        val segments = mutableListOf<RemoteBreadcrumbSegment>()
        if (isAbs) {
            segments.add(RemoteBreadcrumbSegment("/", "/"))
        }
        var acc = if (isAbs) "" else ""
        for (part in parts) {
            acc = if (isAbs) "$acc/$part" else if (acc.isEmpty()) part else "$acc/$part"
            segments.add(RemoteBreadcrumbSegment(label = part, path = acc))
        }
        return segments
    }

    /**
     * Steps up one parent directory. Returns `null` when already at a drive root (e.g. `C:\`)
     * so the browser transitions back to the root Drives & Shortcuts screen.
     */
    fun parentPath(path: String): String? {
        val crumbs = parseBreadcrumbs(path)
        if (crumbs.size <= 1) return null
        return crumbs[crumbs.size - 2].path
    }

    fun joinChildPath(parentDir: String, childName: String): String {
        val cleanParent = parentDir.trim()
        val cleanChild = childName.trim().trim('\\', '/')
        if (cleanParent.isEmpty()) return cleanChild
        if (cleanChild.isEmpty()) return cleanParent
        val sep = if (isWindowsPath(cleanParent)) '\\' else '/'
        return if (cleanParent.endsWith('\\') || cleanParent.endsWith('/')) {
            "$cleanParent$cleanChild"
        } else {
            "$cleanParent$sep$cleanChild"
        }
    }
}

private data class ActiveRemoteDownload(
    val title: String,
    val currentFile: String,
    val currentBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val index: Int = 1,
    val count: Int = 1
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun RemotePcBrowserScreen(
    pc: PairedPc,
    settings: PcLinkSettings,
    refreshTrigger: Int = 0,
    onUploadHere: (String) -> Unit,
    onOpenDownloadedFile: (File) -> Unit,
    onOpenFolder: (File) -> Unit,
    onTransferCompleted: () -> Unit = {},
    onShareLink: (List<RemoteFsEntry>) -> Unit = {},
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current

    var currentPath by remember { mutableStateOf<String?>(null) }
    var drives by remember { mutableStateOf<List<RemoteDriveItem>>(emptyList()) }
    var entries by remember { mutableStateOf<List<RemoteFsEntry>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var localRefreshKey by remember { mutableIntStateOf(0) }

    var searchActive by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var sortMode by remember { mutableStateOf(RemoteSortMode.NAME) }
    var showSortMenu by remember { mutableStateOf(false) }

    var selectedPaths by remember { mutableStateOf<Set<String>>(emptySet()) }
    var activeEntrySheet by remember { mutableStateOf<RemoteFsEntry?>(null) }
    var peekArchiveEntry by remember { mutableStateOf<RemoteFsEntry?>(null) }

    var showNewFolderDialog by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<RemoteFsEntry?>(null) }
    var deleteTarget by remember { mutableStateOf<RemoteFsEntry?>(null) }
    var openOnPcConfirmTarget by remember { mutableStateOf<RemoteFsEntry?>(null) }
    var isOpeningOnPc by remember { mutableStateOf(false) }
    var showCompressDialog by remember { mutableStateOf(false) }
    var isCompressingOnPc by remember { mutableStateOf(false) }

    var activeDownload by remember { mutableStateOf<ActiveRemoteDownload?>(null) }
    val downloadCancelFlag = remember { AtomicBoolean(false) }
    var completedDownloadFile by remember { mutableStateOf<File?>(null) }

    // Load drives or directory entries whenever path or refresh trigger changes
    LaunchedEffect(pc.deviceId, currentPath, localRefreshKey, refreshTrigger) {
        isLoading = true
        errorMsg = null
        val path = currentPath
        if (path == null) {
            val res = PcLinkManager.listRemoteDrives(pc, settings, context)
            isLoading = false
            if (res.ok) {
                drives = res.drives
            } else {
                errorMsg = res.error ?: "Offline"
            }
        } else {
            val res = PcLinkManager.listRemoteDir(pc, path, settings, context)
            isLoading = false
            if (res.ok) {
                entries = res.entries
            } else {
                errorMsg = res.error ?: "Error"
            }
        }
    }

    val displayedEntries = remember(entries, searchQuery, sortMode) {
        val q = searchQuery.trim()
        val filtered = if (q.isEmpty()) {
            entries
        } else {
            entries.filter { it.name.contains(q, ignoreCase = true) }
        }
        val comparator = when (sortMode) {
            RemoteSortMode.NAME -> compareBy<RemoteFsEntry>({ !it.isDir }, { it.name.lowercase() })
            RemoteSortMode.SIZE -> compareBy<RemoteFsEntry>({ !it.isDir }, { -it.sizeBytes }, { it.name.lowercase() })
            RemoteSortMode.DATE -> compareBy<RemoteFsEntry>({ !it.isDir }, { -it.modifiedMs }, { it.name.lowercase() })
        }
        filtered.sortedWith(comparator)
    }

    fun navigateTo(path: String?) {
        selectedPaths = emptySet()
        searchQuery = ""
        searchActive = false
        currentPath = path
    }

    fun executeOpenOnPc(entry: RemoteFsEntry) {
        if (isOpeningOnPc) return
        isOpeningOnPc = true
        scope.launch {
            val res = PcLinkManager.openRemoteFileOnPc(context, pc, entry.path, settings)
            isOpeningOnPc = false
            if (res.ok) {
                Toast.makeText(
                    context,
                    context.getString(R.string.remote_browser_opened_on_pc, entry.name),
                    Toast.LENGTH_SHORT
                ).show()
            } else {
                val msg = formatRemoteActionError(
                    context = context,
                    rawError = res.error,
                    hasTailscale = pc.tailscaleAddr.isNotBlank(),
                    fallbackResId = R.string.remote_browser_open_on_pc_failed
                )
                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            }
        }
    }

    fun requestOpenOnPc(entry: RemoteFsEntry) {
        if (entry.isDir) return
        if (PcLinkManager.isExecutableOrScriptPath(entry.path)) {
            openOnPcConfirmTarget = entry
        } else {
            executeOpenOnPc(entry)
        }
    }

    fun startDownloadFiles(targets: List<RemoteFsEntry>) {
        val filesOnly = targets.filter { !it.isDir }
        if (filesOnly.isEmpty()) return
        downloadCancelFlag.set(false)
        scope.launch {
            val destDir = settings.saveDir.ifBlank { PcLinkManager.defaultReceiveDir().absolutePath }
            var lastSaved: File? = null
            var succeeded = 0
            var cancelled = false
            var lastError: String? = null

            for ((idx, entry) in filesOnly.withIndex()) {
                if (downloadCancelFlag.get()) {
                    cancelled = true
                    break
                }
                val startMs = System.currentTimeMillis()
                val title = if (filesOnly.size == 1) {
                    context.getString(R.string.remote_browser_downloading, entry.name)
                } else {
                    context.getString(
                        R.string.remote_browser_downloading_batch,
                        idx + 1,
                        filesOnly.size,
                        entry.name
                    )
                }
                activeDownload = ActiveRemoteDownload(
                    title = title,
                    currentFile = entry.name,
                    totalBytes = entry.sizeBytes,
                    index = idx + 1,
                    count = filesOnly.size
                )
                val res = PcLinkManager.downloadRemoteFile(
                    context = context,
                    pc = pc,
                    remotePath = entry.path,
                    destDir = destDir,
                    settings = settings,
                    isCancelled = { downloadCancelFlag.get() },
                    onProgress = { cur, tot, name ->
                        val elapsedSec = ((System.currentTimeMillis() - startMs).coerceAtLeast(150L)) / 1000.0
                        val speed = if (cur > 0L) (cur / elapsedSec).toLong() else 0L
                        activeDownload = ActiveRemoteDownload(
                            title = title,
                            currentFile = name.ifBlank { entry.name },
                            currentBytes = cur,
                            totalBytes = if (tot > 0L) tot else entry.sizeBytes,
                            speedBytesPerSec = speed,
                            index = idx + 1,
                            count = filesOnly.size
                        )
                    }
                )
                when {
                    res.ok -> {
                        succeeded++
                        res.savedPath?.let { lastSaved = File(it) }
                    }
                    res.cancelled -> {
                        cancelled = true
                        break
                    }
                    else -> {
                        lastError = res.error
                    }
                }
            }

            activeDownload = null
            selectedPaths = emptySet()
            if (succeeded > 0) {
                onTransferCompleted()
            }
            when {
                cancelled -> {
                    Toast.makeText(
                        context,
                        context.getString(R.string.remote_browser_download_cancelled),
                        Toast.LENGTH_SHORT
                    ).show()
                }
                succeeded == 1 && lastSaved != null && filesOnly.size == 1 -> {
                    completedDownloadFile = lastSaved
                }
                succeeded > 0 -> {
                    Toast.makeText(
                        context,
                        context.getString(R.string.remote_browser_download_done_batch, succeeded),
                        Toast.LENGTH_LONG
                    ).show()
                }
                else -> {
                    Toast.makeText(
                        context,
                        context.getString(R.string.remote_browser_download_failed, lastError ?: "Error"),
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    // Smart BackHandler: search -> selection -> parent folder -> root drives -> close
    BackHandler {
        when {
            searchActive -> {
                searchActive = false
                searchQuery = ""
            }
            selectedPaths.isNotEmpty() -> {
                selectedPaths = emptySet()
            }
            currentPath != null -> {
                navigateTo(RemotePcPathHelper.parentPath(currentPath!!))
            }
            else -> onClose()
        }
    }

    val isSelectionMode = selectedPaths.isNotEmpty()
    val crumbs = remember(currentPath) {
        currentPath?.let { RemotePcPathHelper.parseBreadcrumbs(it) }.orEmpty()
    }

    Scaffold(
        topBar = {
            if (isSelectionMode) {
                TopAppBar(
                    title = {
                        Text(
                            text = stringResource(R.string.selected_count, selectedPaths.size),
                            fontWeight = FontWeight.Bold
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = { selectedPaths = emptySet() }) {
                            Icon(Icons.Default.Close, contentDescription = stringResource(R.string.action_close))
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = {
                                selectedPaths = if (selectedPaths.size == displayedEntries.size) {
                                    emptySet()
                                } else {
                                    displayedEntries.map { it.path }.toSet()
                                }
                            }
                        ) {
                            Icon(Icons.Default.SelectAll, contentDescription = stringResource(R.string.action_select_all))
                        }
                    }
                )
            } else {
                TopAppBar(
                    title = {
                        Column {
                            Text(
                                text = crumbs.lastOrNull()?.label ?: pc.deviceName,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = currentPath ?: stringResource(R.string.remote_browser_title),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(
                            onClick = {
                                if (currentPath != null) {
                                    navigateTo(RemotePcPathHelper.parentPath(currentPath!!))
                                } else {
                                    onClose()
                                }
                            }
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.action_back)
                            )
                        }
                    },
                    actions = {
                        if (currentPath != null) {
                            IconButton(
                                onClick = {
                                    searchActive = !searchActive
                                    if (!searchActive) searchQuery = ""
                                }
                            ) {
                                Icon(
                                    imageVector = if (searchActive) Icons.Default.Close else Icons.Default.Search,
                                    contentDescription = stringResource(R.string.action_search)
                                )
                            }
                            Box {
                                IconButton(onClick = { showSortMenu = true }) {
                                    Icon(Icons.AutoMirrored.Filled.Sort, contentDescription = stringResource(R.string.action_sort))
                                }
                                DropdownMenu(
                                    expanded = showSortMenu,
                                    onDismissRequest = { showSortMenu = false }
                                ) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.remote_browser_sort_name)) },
                                        trailingIcon = if (sortMode == RemoteSortMode.NAME) {
                                            { Icon(Icons.Default.CheckCircle, null, Modifier.size(16.dp)) }
                                        } else null,
                                        onClick = {
                                            sortMode = RemoteSortMode.NAME
                                            showSortMenu = false
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.remote_browser_sort_size)) },
                                        trailingIcon = if (sortMode == RemoteSortMode.SIZE) {
                                            { Icon(Icons.Default.CheckCircle, null, Modifier.size(16.dp)) }
                                        } else null,
                                        onClick = {
                                            sortMode = RemoteSortMode.SIZE
                                            showSortMenu = false
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.remote_browser_sort_date)) },
                                        trailingIcon = if (sortMode == RemoteSortMode.DATE) {
                                            { Icon(Icons.Default.CheckCircle, null, Modifier.size(16.dp)) }
                                        } else null,
                                        onClick = {
                                            sortMode = RemoteSortMode.DATE
                                            showSortMenu = false
                                        }
                                    )
                                }
                            }
                        }
                        IconButton(onClick = { localRefreshKey++ }) {
                            Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.action_refresh))
                        }
                    }
                )
            }
        },
        bottomBar = {
            if (isSelectionMode) {
                val selectedEntries = displayedEntries.filter { it.path in selectedPaths }
                val downloadableCount = selectedEntries.count { !it.isDir }
                Surface(
                    tonalElevation = 3.dp,
                    shadowElevation = 6.dp
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Button(
                                enabled = downloadableCount > 0 && activeDownload == null,
                                onClick = { startDownloadFiles(selectedEntries) },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = stringResource(R.string.remote_browser_download_selected, downloadableCount),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            FilledTonalButton(
                                enabled = selectedPaths.isNotEmpty() && !isCompressingOnPc,
                                onClick = { showCompressDialog = true },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.Archive, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = stringResource(R.string.remote_browser_compress_on_pc),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        FilledTonalButton(
                            enabled = downloadableCount > 0 && downloadableCount == selectedPaths.size,
                            onClick = {
                                onShareLink(selectedEntries)
                                selectedPaths = emptySet()
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Link, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.action_share_link))
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (currentPath != null) {
                // Clickable Breadcrumb Bar
                val breadcrumbScroll = rememberScrollState()
                LaunchedEffect(crumbs.size) {
                    breadcrumbScroll.animateScrollTo(breadcrumbScroll.maxValue)
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(breadcrumbScroll)
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AssistChip(
                        onClick = { navigateTo(null) },
                        leadingIcon = {
                            Icon(Icons.Rounded.Computer, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                        label = { Text(stringResource(R.string.remote_browser_root_label)) }
                    )
                    crumbs.forEachIndexed { idx, seg ->
                        Icon(
                            imageVector = Icons.Default.ChevronRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                        val isLast = idx == crumbs.lastIndex
                        FilterChip(
                            selected = isLast,
                            onClick = { if (!isLast) navigateTo(seg.path) },
                            label = { Text(seg.label, maxLines = 1) }
                        )
                    }
                }

                // Quick Folder Actions: Upload Here & New Folder
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    FilledTonalButton(
                        onClick = { currentPath?.let(onUploadHere) },
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Upload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.remote_browser_upload_here),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    OutlinedButton(
                        onClick = { showNewFolderDialog = true },
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.CreateNewFolder, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.remote_browser_new_folder),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                // Instant search filter bar
                if (searchActive) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text(stringResource(R.string.remote_browser_search_hint)) },
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                        trailingIcon = if (searchQuery.isNotEmpty()) {
                            {
                                IconButton(onClick = { searchQuery = "" }) {
                                    Icon(Icons.Default.Close, contentDescription = null)
                                }
                            }
                        } else null,
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp)
                    )
                }
            }

            // Content Area
            when {
                isLoading -> {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator()
                            Spacer(Modifier.height(12.dp))
                            Text(
                                text = stringResource(R.string.remote_browser_loading),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                errorMsg != null -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = errorMsg!!,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error
                            )
                            Button(onClick = { localRefreshKey++ }) {
                                Text(stringResource(R.string.remote_browser_retry))
                            }
                        }
                    }
                }
                currentPath == null -> {
                    // Root View: Shortcuts & PC Drives
                    val shortcuts = remember(drives) {
                        drives.filter { it.kind.equals("shortcut", ignoreCase = true) }
                    }
                    val diskDrives = remember(drives) {
                        drives.filter { !it.kind.equals("shortcut", ignoreCase = true) }
                    }
                    if (drives.isEmpty()) {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = stringResource(R.string.remote_browser_empty_drives),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (shortcuts.isNotEmpty()) {
                                item(key = "hdr_shortcuts") {
                                    Text(
                                        text = stringResource(R.string.remote_browser_shortcuts),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                items(shortcuts, key = { "sc:${it.path}" }) { item ->
                                    RemoteDriveRow(
                                        item = item,
                                        isShortcut = true,
                                        onClick = { navigateTo(item.path) }
                                    )
                                }
                            }
                            if (diskDrives.isNotEmpty()) {
                                item(key = "hdr_drives") {
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = stringResource(R.string.remote_browser_drives),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                items(diskDrives, key = { "drv:${it.path}" }) { item ->
                                    RemoteDriveRow(
                                        item = item,
                                        isShortcut = false,
                                        onClick = { navigateTo(item.path) }
                                    )
                                }
                            }
                        }
                    }
                }
                displayedEntries.isEmpty() -> {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (searchQuery.isNotBlank()) {
                                stringResource(R.string.empty_search_results)
                            } else {
                                stringResource(R.string.remote_browser_empty_folder)
                            },
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                else -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(displayedEntries, key = { it.path }) { entry ->
                            val isSelected = entry.path in selectedPaths
                            RemoteFsEntryRow(
                                entry = entry,
                                selected = isSelected,
                                showOverflowMenu = !isSelectionMode && !entry.isDir,
                                onClick = {
                                    if (isSelectionMode) {
                                        selectedPaths = if (isSelected) {
                                            selectedPaths - entry.path
                                        } else {
                                            selectedPaths + entry.path
                                        }
                                    } else if (entry.isDir) {
                                        navigateTo(entry.path)
                                    } else {
                                        activeEntrySheet = entry
                                    }
                                },
                                onLongClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    selectedPaths = if (isSelected) {
                                        selectedPaths - entry.path
                                    } else {
                                        selectedPaths + entry.path
                                    }
                                },
                                onOpenOnPc = { requestOpenOnPc(entry) },
                                onPeekArchive = { peekArchiveEntry = entry },
                                onDownload = { startDownloadFiles(listOf(entry)) },
                                onShareLink = { onShareLink(listOf(entry)) },
                                onRename = { renameTarget = entry },
                                onDelete = { deleteTarget = entry }
                            )
                        }
                    }
                }
            }
        }
    }

    // File / Archive Quick Options Sheet
    activeEntrySheet?.let { entry ->
        val isArch = entry.isArchive || ArchiveFormat.isArchiveFile(entry.name)
        ModalBottomSheet(
            onDismissRequest = { activeEntrySheet = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 24.dp)
            ) {
                Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                    Text(
                        text = entry.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = Formatters.formatSize(entry.sizeBytes),
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
                if (!entry.isDir) {
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.remote_browser_open_on_pc)) },
                        leadingContent = {
                            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        },
                        modifier = Modifier.combinedClickable(
                            onClick = {
                                activeEntrySheet = null
                                requestOpenOnPc(entry)
                            }
                        )
                    )
                }
                if (isArch) {
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.remote_browser_peek_inside)) },
                        leadingContent = {
                            Icon(Icons.Default.Visibility, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        },
                        modifier = Modifier.combinedClickable(
                            onClick = {
                                activeEntrySheet = null
                                peekArchiveEntry = entry
                            }
                        )
                    )
                }
                ListItem(
                    headlineContent = {
                        Text(
                            stringResource(
                                if (isArch) R.string.remote_browser_download_archive
                                else R.string.remote_browser_download
                            )
                        )
                    },
                    leadingContent = {
                        Icon(Icons.Default.Download, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    },
                    modifier = Modifier.combinedClickable(
                        onClick = {
                            activeEntrySheet = null
                            startDownloadFiles(listOf(entry))
                        }
                    )
                )
                ListItem(
                    headlineContent = { Text(stringResource(R.string.action_share_link)) },
                    leadingContent = { Icon(Icons.Default.Link, contentDescription = null) },
                    modifier = Modifier.combinedClickable(
                        onClick = {
                            activeEntrySheet = null
                            onShareLink(listOf(entry))
                        }
                    )
                )
                ListItem(
                    headlineContent = { Text(stringResource(R.string.action_rename)) },
                    leadingContent = { Icon(Icons.Default.DriveFileRenameOutline, contentDescription = null) },
                    modifier = Modifier.combinedClickable(
                        onClick = {
                            activeEntrySheet = null
                            renameTarget = entry
                        }
                    )
                )
                ListItem(
                    headlineContent = {
                        Text(
                            text = stringResource(R.string.action_delete),
                            color = MaterialTheme.colorScheme.error
                        )
                    },
                    leadingContent = {
                        Icon(Icons.Default.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                    },
                    modifier = Modifier.combinedClickable(
                        onClick = {
                            activeEntrySheet = null
                            deleteTarget = entry
                        }
                    )
                )
            }
        }
    }

    // Remote Peek Archive Sheet (Pull 1 file from any archive on PC!)
    peekArchiveEntry?.let { archiveEntry ->
        RemoteArchivePeekSheet(
            pc = pc,
            settings = settings,
            archiveName = archiveEntry.name,
            archivePath = archiveEntry.path,
            onDismiss = { peekArchiveEntry = null },
            onPulledFile = { saved ->
                onTransferCompleted()
                completedDownloadFile = saved
            }
        )
    }

    // Live Download Progress Dialog
    activeDownload?.let { dl ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text(dl.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (dl.totalBytes > 0L) {
                        LinearProgressIndicator(
                            progress = { (dl.currentBytes.toFloat() / dl.totalBytes.toFloat()).coerceIn(0f, 1f) },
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
                            text = if (dl.totalBytes > 0L) {
                                "${Formatters.formatSize(dl.currentBytes)} / ${Formatters.formatSize(dl.totalBytes)}"
                            } else {
                                Formatters.formatSize(dl.currentBytes)
                            },
                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (dl.speedBytesPerSec > 0L) {
                            Text(
                                text = "${Formatters.formatSize(dl.speedBytesPerSec)}/s",
                                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { downloadCancelFlag.set(true) }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    // 1-Tap Open Dialog when a single file finishes downloading
    completedDownloadFile?.let { savedFile ->
        AlertDialog(
            onDismissRequest = { completedDownloadFile = null },
            icon = {
                Icon(
                    Icons.Default.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
            },
            title = { Text(stringResource(R.string.remote_browser_download_done, savedFile.name)) },
            text = {
                Text(
                    text = savedFile.parent ?: savedFile.absolutePath,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        completedDownloadFile = null
                        onOpenDownloadedFile(savedFile)
                    }
                ) {
                    Text(stringResource(R.string.action_open))
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    savedFile.parentFile?.let { parent ->
                        TextButton(
                            onClick = {
                                completedDownloadFile = null
                                onOpenFolder(parent)
                            }
                        ) {
                            Text(stringResource(R.string.pc_transfer_open_folder))
                        }
                    }
                    TextButton(onClick = { completedDownloadFile = null }) {
                        Text(stringResource(R.string.action_close))
                    }
                }
            }
        )
    }

    // New Folder on PC Dialog
    if (showNewFolderDialog && currentPath != null) {
        var folderName by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showNewFolderDialog = false },
            title = { Text(stringResource(R.string.remote_browser_new_folder_title)) },
            text = {
                OutlinedTextField(
                    value = folderName,
                    onValueChange = { folderName = it },
                    label = { Text(stringResource(R.string.remote_browser_new_folder_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    enabled = folderName.trim().isNotEmpty(),
                    onClick = {
                        val name = folderName.trim()
                        val parent = currentPath ?: return@Button
                        showNewFolderDialog = false
                        scope.launch {
                            val res = PcLinkManager.remoteFsMkdir(pc, parent, name, settings, context)
                            if (res.ok) {
                                localRefreshKey++
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.remote_browser_op_success, name),
                                    Toast.LENGTH_SHORT
                                ).show()
                            } else {
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.remote_browser_op_failed, res.error ?: "Error"),
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                    }
                ) {
                    Text(stringResource(R.string.remote_browser_create))
                }
            },
            dismissButton = {
                TextButton(onClick = { showNewFolderDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    // Rename on PC Dialog
    renameTarget?.let { target ->
        var newName by remember(target.path) { mutableStateOf(target.name) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text(stringResource(R.string.remote_browser_rename_title)) },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    label = { Text(stringResource(R.string.remote_browser_rename_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    enabled = newName.trim().isNotEmpty() && newName.trim() != target.name,
                    onClick = {
                        val trimmed = newName.trim()
                        renameTarget = null
                        scope.launch {
                            val res = PcLinkManager.remoteFsRename(pc, target.path, trimmed, settings, context)
                            if (res.ok) {
                                localRefreshKey++
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.remote_browser_op_success, trimmed),
                                    Toast.LENGTH_SHORT
                                ).show()
                            } else {
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.remote_browser_op_failed, res.error ?: "Error"),
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                    }
                ) {
                    Text(stringResource(R.string.action_rename))
                }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    // Delete on PC Confirmation Dialog
    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(stringResource(R.string.remote_browser_delete_title)) },
            text = { Text(stringResource(R.string.remote_browser_delete_message, target.name)) },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    onClick = {
                        deleteTarget = null
                        scope.launch {
                            val res = PcLinkManager.remoteFsDelete(pc, target.path, settings, context)
                            if (res.ok) {
                                localRefreshKey++
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.remote_browser_op_success, target.name),
                                    Toast.LENGTH_SHORT
                                ).show()
                            } else {
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.remote_browser_op_failed, res.error ?: "Disabled on PC"),
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                    }
                ) {
                    Text(stringResource(R.string.action_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    // Executable/Script Confirmation Dialog for Open on PC
    openOnPcConfirmTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { openOnPcConfirmTarget = null },
            title = { Text(stringResource(R.string.remote_browser_run_exec_title)) },
            text = { Text(stringResource(R.string.remote_browser_run_exec_message, target.name)) },
            confirmButton = {
                Button(
                    onClick = {
                        openOnPcConfirmTarget = null
                        executeOpenOnPc(target)
                    }
                ) {
                    Text(stringResource(R.string.remote_browser_open_on_pc))
                }
            },
            dismissButton = {
                TextButton(onClick = { openOnPcConfirmTarget = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    // Compress Selected on PC Dialog (.rzx / .zip)
    if (showCompressDialog && currentPath != null) {
        val selectedList = selectedPaths.toList()
        var archiveName by remember { mutableStateOf("Archive_${System.currentTimeMillis() % 10000}") }
        var format by remember { mutableStateOf("rzx") }

        AlertDialog(
            onDismissRequest = { showCompressDialog = false },
            title = { Text(stringResource(R.string.remote_browser_compress_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = archiveName,
                        onValueChange = { archiveName = it },
                        label = { Text(stringResource(R.string.remote_browser_compress_name_hint)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        text = stringResource(R.string.remote_browser_compress_format),
                        style = MaterialTheme.typography.labelLarge
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("rzx", "zip").forEach { fmt ->
                            FilterChip(
                                selected = format == fmt,
                                onClick = { format = fmt },
                                label = { Text(".${fmt.uppercase()}") }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = archiveName.trim().isNotEmpty(),
                    onClick = {
                        val base = archiveName.trim().removeSuffix(".$format")
                        val outPath = RemotePcPathHelper.joinChildPath(currentPath!!, "$base.$format")
                        showCompressDialog = false
                        isCompressingOnPc = true
                        scope.launch {
                            val res = PcLinkManager.remoteFsCompress(
                                pc = pc,
                                paths = selectedList,
                                outputPath = outPath,
                                format = format,
                                mode = CompressionMode.FAST_SMART.code,
                                settings = settings,
                                context = context
                            )
                            isCompressingOnPc = false
                            selectedPaths = emptySet()
                            if (res.ok) {
                                localRefreshKey++
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.remote_browser_op_success, "$base.$format"),
                                    Toast.LENGTH_LONG
                                ).show()
                            } else {
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.remote_browser_op_failed, res.error ?: "Error"),
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                    }
                ) {
                    Text(stringResource(R.string.remote_browser_compress_start))
                }
            },
            dismissButton = {
                TextButton(onClick = { showCompressDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    if (isCompressingOnPc) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.remote_browser_compressing)) },
            text = { LinearProgressIndicator(modifier = Modifier.fillMaxWidth()) },
            confirmButton = {}
        )
    }
}

@Composable
private fun RemoteDriveRow(
    item: RemoteDriveItem,
    isShortcut: Boolean,
    onClick: () -> Unit
) {
    Card(
        onClick = onClick,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.size(40.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (isShortcut) Icons.Default.Folder else Icons.Default.Storage,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = item.path,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                imageVector = Icons.Default.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RemoteFsEntryRow(
    entry: RemoteFsEntry,
    selected: Boolean,
    showOverflowMenu: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onOpenOnPc: () -> Unit,
    onPeekArchive: () -> Unit,
    onDownload: () -> Unit,
    onShareLink: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit
) {
    val isArch = !entry.isDir && (entry.isArchive || ArchiveFormat.isArchiveFile(entry.name))
    var menuExpanded by remember { mutableStateOf(false) }
    Surface(
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = if (showOverflowMenu) 4.dp else 12.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                color = when {
                    selected -> MaterialTheme.colorScheme.primary
                    entry.isDir -> MaterialTheme.colorScheme.primaryContainer
                    isArch -> MaterialTheme.colorScheme.tertiaryContainer
                    else -> MaterialTheme.colorScheme.surfaceContainerHigh
                },
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.size(38.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = when {
                            selected -> Icons.Default.CheckCircle
                            entry.isDir -> Icons.Default.Folder
                            isArch -> Icons.Default.FolderZip
                            else -> Icons.AutoMirrored.Filled.InsertDriveFile
                        },
                        contentDescription = null,
                        tint = when {
                            selected -> MaterialTheme.colorScheme.onPrimary
                            entry.isDir -> MaterialTheme.colorScheme.onPrimaryContainer
                            isArch -> MaterialTheme.colorScheme.onTertiaryContainer
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (entry.isDir || isArch) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!entry.isDir) {
                    Text(
                        text = Formatters.formatSize(entry.sizeBytes),
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (entry.isDir) {
                Icon(
                    imageVector = Icons.Default.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            } else if (showOverflowMenu) {
                Box {
                    IconButton(onClick = { menuExpanded = true }) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = stringResource(R.string.action_more),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.remote_browser_open_on_pc)) },
                            leadingIcon = { Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onOpenOnPc()
                            }
                        )
                        if (isArch) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.remote_browser_peek_inside)) },
                                leadingIcon = { Icon(Icons.Default.Visibility, contentDescription = null) },
                                onClick = {
                                    menuExpanded = false
                                    onPeekArchive()
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = {
                                Text(
                                    stringResource(
                                        if (isArch) R.string.remote_browser_download_archive
                                        else R.string.remote_browser_download
                                    )
                                )
                            },
                            leadingIcon = { Icon(Icons.Default.Download, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onDownload()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_share_link)) },
                            leadingIcon = { Icon(Icons.Default.Link, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onShareLink()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_rename)) },
                            leadingIcon = { Icon(Icons.Default.DriveFileRenameOutline, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onRename()
                            }
                        )
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = stringResource(R.string.action_delete),
                                    color = MaterialTheme.colorScheme.error
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    Icons.Default.Delete,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onDelete()
                            }
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RemoteArchivePeekSheet(
    pc: PairedPc,
    settings: PcLinkSettings,
    archiveName: String,
    archivePath: String,
    onDismiss: () -> Unit,
    onPulledFile: (File) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var isLoading by remember { mutableStateOf(true) }
    var entries by remember { mutableStateOf<List<ArchiveEntry>>(emptyList()) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var password by remember { mutableStateOf("") }
    var pullingPath by remember { mutableStateOf<String?>(null) }

    fun load(pwd: String? = null) {
        scope.launch {
            isLoading = true
            errorMsg = null
            val res = PcLinkManager.peekRemoteArchive(pc, archivePath, pwd, settings, context)
            isLoading = false
            if (res.ok) {
                entries = res.entries
            } else {
                entries = emptyList()
                errorMsg = res.error
            }
        }
    }

    LaunchedEffect(archivePath) {
        load(null)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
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
                Icon(Icons.Default.FolderZip, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = archiveName,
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

            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                placeholder = { Text(stringResource(R.string.pc_peek_password_hint)) },
                singleLine = true,
                trailingIcon = {
                    IconButton(onClick = { load(password.ifBlank { null }) }) {
                        Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.action_refresh))
                    }
                },
                modifier = Modifier.fillMaxWidth()
            )

            if (errorMsg != null) {
                Text(
                    text = errorMsg!!,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            when {
                isLoading -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(28.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator()
                    }
                }
                entries.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(28.dp),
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
                            val isPullingThis = pullingPath == entry.path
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
                                        imageVector = if (entry.isDir) Icons.Default.Folder else Icons.AutoMirrored.Filled.InsertDriveFile,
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
                                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    if (!entry.isDir) {
                                        FilledTonalButton(
                                            enabled = pullingPath == null,
                                            onClick = {
                                                scope.launch {
                                                    pullingPath = entry.path
                                                    val destDir = settings.saveDir
                                                        .ifBlank { PcLinkManager.defaultReceiveDir().absolutePath }
                                                    File(destDir).mkdirs()
                                                    val res = PcLinkManager.pullRemoteEntry(
                                                        pc = pc,
                                                        archivePath = archivePath,
                                                        entryPath = entry.path,
                                                        destDir = destDir,
                                                        password = password.ifBlank { null },
                                                        settings = settings,
                                                        context = context
                                                    )
                                                    pullingPath = null
                                                    if (res.ok && !res.savedPath.isNullOrBlank()) {
                                                        onDismiss()
                                                        onPulledFile(File(res.savedPath))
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
                                                Icon(Icons.Default.Download, null, Modifier.size(16.dp))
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
