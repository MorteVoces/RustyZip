package com.rustyzip.app.ui.screens

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LibraryAdd
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rustyzip.app.R
import com.rustyzip.app.core.ArchiveFormat
import com.rustyzip.app.core.Formatters
import com.rustyzip.app.core.SortBy
import com.rustyzip.app.core.StorageModule
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun FileManagerTab(
    currentDir: File,
    refreshKey: Int,
    scrollToTopTrigger: Int = 0,
    isMultiZipMode: Boolean,
    multiZipPacks: List<List<File>>,
    activePackIndex: Int,
    onEnterMultiZipMode: () -> Unit,
    onExitMultiZipMode: () -> Unit,
    onSelectPack: (Int) -> Unit,
    onAddPack: () -> Unit,
    onToggleFileInActivePack: (File) -> Unit,
    onOpenBatchCompressSheet: () -> Unit,
    onNavigateDir: (File) -> Unit,
    onOpenArchive: (File) -> Unit,
    onOpenRegularFile: (File) -> Unit,
    onCompressSelected: (List<File>, File) -> Unit,
    onMoveSelected: (List<File>) -> Unit,
    onCopySelected: (List<File>) -> Unit,
    onShareSelected: (List<File>) -> Unit,
    onRenameFile: (File) -> Unit,
    onDetailsFile: (File) -> Unit,
    onDeleteSelected: (List<File>) -> Unit,
    onNewFolder: (File) -> Unit
) {
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    var files by remember { mutableStateOf<List<File>>(emptyList()) }
    var isRefreshing by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var showSearch by remember { mutableStateOf(false) }
    var sortBy by remember { mutableStateOf(SortBy.NAME) }
    var showSortMenu by remember { mutableStateOf(false) }
    var selectedPaths by remember { mutableStateOf<Set<String>>(emptySet()) }
    var previewImagesState by remember { mutableStateOf<Pair<List<File>, Int>?>(null) }

    LaunchedEffect(scrollToTopTrigger) {
        if (scrollToTopTrigger > 0) {
            listState.animateScrollToItem(0)
        }
    }

    LaunchedEffect(currentDir, sortBy, refreshKey) {
        files = StorageModule.listDirectory(currentDir, sortBy)
        selectedPaths = emptySet()
    }

    fun reloadDirectory() {
        scope.launch {
            isRefreshing = true
            files = StorageModule.listDirectory(currentDir, sortBy)
            isRefreshing = false
        }
    }

    val isMultiSelect = selectedPaths.isNotEmpty() && !isMultiZipMode
    val canGoUp = currentDir.absolutePath != StorageModule.storageRoot.absolutePath && currentDir.parentFile != null

    val nonEmptyPackCount = remember(multiZipPacks) {
        multiZipPacks.count { it.isNotEmpty() }
    }
    val totalMultiZipItems = remember(multiZipPacks) {
        multiZipPacks.sumOf { it.size }
    }

    // Lookup map: file absolutePath -> 1-based pack number (P1, P2, ...)
    val filePackNumberMap = remember(multiZipPacks) {
        buildMap {
            multiZipPacks.forEachIndexed { idx, packFiles ->
                packFiles.forEach { f ->
                    put(f.absolutePath, idx + 1)
                }
            }
        }
    }

    BackHandler(enabled = showSearch || isMultiSelect || isMultiZipMode || canGoUp) {
        when {
            showSearch -> {
                showSearch = false
                searchQuery = ""
            }
            isMultiSelect -> selectedPaths = emptySet()
            isMultiZipMode -> onExitMultiZipMode()
            canGoUp -> onNavigateDir(currentDir.parentFile!!)
        }
    }

    val filtered = remember(files, searchQuery) {
        if (searchQuery.isBlank()) files
        else {
            val q = searchQuery.lowercase(Locale.ROOT)
            files.filter { it.name.lowercase(Locale.ROOT).contains(q) }
        }
    }

    val breadcrumbs = remember(currentDir) {
        val rootPath = StorageModule.storageRoot.absolutePath
        val list = mutableListOf(StorageModule.storageRoot to "Internal")
        if (currentDir.absolutePath.startsWith("$rootPath/")) {
            val rel = currentDir.absolutePath.removePrefix("$rootPath/")
            var acc = StorageModule.storageRoot
            rel.split('/').filter { it.isNotEmpty() }.forEach { seg ->
                acc = File(acc, seg)
                list.add(acc to seg)
            }
        }
        list
    }

    Scaffold(
        topBar = {
            when {
                isMultiZipMode -> {
                    TopAppBar(
                        title = {
                            Column {
                                Text(
                                    text = stringResource(R.string.multizip_mode_title),
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = stringResource(R.string.selected_count, totalMultiZipItems),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        },
                        navigationIcon = {
                            IconButton(onClick = onExitMultiZipMode) {
                                Icon(Icons.Default.Close, contentDescription = stringResource(R.string.action_close))
                            }
                        },
                        actions = {
                            IconButton(onClick = {
                                if (showSearch) {
                                    showSearch = false
                                    searchQuery = ""
                                } else {
                                    showSearch = true
                                }
                            }) {
                                Icon(Icons.Default.Search, contentDescription = stringResource(R.string.action_search))
                            }
                        }
                    )
                }
                isMultiSelect -> {
                    TopAppBar(
                        title = { Text(stringResource(R.string.selected_count, selectedPaths.size)) },
                        navigationIcon = {
                            IconButton(onClick = { selectedPaths = emptySet() }) {
                                Icon(Icons.Default.Close, contentDescription = stringResource(R.string.action_cancel))
                            }
                        },
                        actions = {
                            IconButton(onClick = {
                                selectedPaths = if (selectedPaths.size == filtered.size) {
                                    emptySet()
                                } else {
                                    filtered.map { it.absolutePath }.toSet()
                                }
                            }) {
                                Icon(Icons.Default.SelectAll, contentDescription = stringResource(R.string.action_select_all))
                            }
                            IconButton(onClick = {
                                val chosen = filtered.filter { it.absolutePath in selectedPaths }
                                onMoveSelected(chosen)
                                selectedPaths = emptySet()
                            }) {
                                Icon(Icons.AutoMirrored.Filled.DriveFileMove, contentDescription = stringResource(R.string.action_move))
                            }
                            IconButton(onClick = {
                                val chosen = filtered.filter { it.absolutePath in selectedPaths }
                                onCopySelected(chosen)
                                selectedPaths = emptySet()
                            }) {
                                Icon(Icons.Default.ContentCopy, contentDescription = stringResource(R.string.action_copy))
                            }
                            IconButton(onClick = {
                                val chosen = filtered.filter { it.absolutePath in selectedPaths }
                                onShareSelected(chosen)
                                selectedPaths = emptySet()
                            }) {
                                Icon(Icons.Default.Share, contentDescription = stringResource(R.string.action_share))
                            }
                            if (selectedPaths.size == 1) {
                                IconButton(onClick = {
                                    val target = filtered.firstOrNull { it.absolutePath in selectedPaths }
                                    if (target != null) onRenameFile(target)
                                    selectedPaths = emptySet()
                                }) {
                                    Icon(Icons.Default.DriveFileRenameOutline, contentDescription = stringResource(R.string.action_rename))
                                }
                            }
                            IconButton(onClick = {
                                val chosen = filtered.filter { it.absolutePath in selectedPaths }
                                onDeleteSelected(chosen)
                                selectedPaths = emptySet()
                            }) {
                                Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.action_delete))
                            }
                        }
                    )
                }
                else -> {
                    TopAppBar(
                        title = { Text(stringResource(R.string.file_manager_title), fontWeight = FontWeight.Bold) },
                        actions = {
                            IconButton(onClick = {
                                if (showSearch) {
                                    showSearch = false
                                    searchQuery = ""
                                } else {
                                    showSearch = true
                                }
                            }) {
                                Icon(Icons.Default.Search, contentDescription = stringResource(R.string.action_search))
                            }
                            IconButton(onClick = {
                                selectedPaths = emptySet()
                                onEnterMultiZipMode()
                            }) {
                                Icon(Icons.Default.LibraryAdd, contentDescription = stringResource(R.string.multizip_enter))
                            }
                            IconButton(onClick = { onNewFolder(currentDir) }) {
                                Icon(Icons.Default.CreateNewFolder, contentDescription = stringResource(R.string.action_new_folder))
                            }
                            Box {
                                IconButton(onClick = { showSortMenu = true }) {
                                    Icon(Icons.AutoMirrored.Filled.Sort, contentDescription = stringResource(R.string.action_sort))
                                }
                                DropdownMenu(
                                    expanded = showSortMenu,
                                    onDismissRequest = { showSortMenu = false }
                                ) {
                                    SortBy.entries.forEach { option ->
                                        val label = when (option) {
                                            SortBy.DATE -> stringResource(R.string.sort_date)
                                            SortBy.NAME -> stringResource(R.string.sort_name)
                                            SortBy.SIZE -> stringResource(R.string.sort_size)
                                            SortBy.TYPE -> stringResource(R.string.sort_type)
                                        }
                                        DropdownMenuItem(
                                            text = {
                                                Text(if (option == sortBy) "✓ $label" else label)
                                            },
                                            onClick = {
                                                sortBy = option
                                                showSortMenu = false
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    )
                }
            }
        },
        floatingActionButton = {
            when {
                isMultiZipMode && nonEmptyPackCount > 0 -> {
                    ExtendedFloatingActionButton(
                        onClick = onOpenBatchCompressSheet,
                        icon = { Icon(Icons.Default.FolderZip, contentDescription = null) },
                        text = { Text(stringResource(R.string.multizip_compress_all, nonEmptyPackCount)) }
                    )
                }
                isMultiSelect -> {
                    ExtendedFloatingActionButton(
                        onClick = {
                            val chosen = filtered.filter { it.absolutePath in selectedPaths }
                            onCompressSelected(chosen, currentDir)
                            selectedPaths = emptySet()
                        },
                        icon = { Icon(Icons.Default.FolderZip, contentDescription = null) },
                        text = { Text(stringResource(R.string.action_compress_count, selectedPaths.size)) }
                    )
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (showSearch) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text(stringResource(R.string.search_folder_hint)) },
                    singleLine = true,
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(Icons.Default.Close, contentDescription = stringResource(R.string.action_close))
                            }
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                )
            }

            // Animated Multi-Zip horizontal pack chip bar
            AnimatedVisibility(visible = isMultiZipMode) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        multiZipPacks.forEachIndexed { idx, packFiles ->
                            FilterChip(
                                selected = idx == activePackIndex,
                                onClick = { onSelectPack(idx) },
                                label = {
                                    Text(
                                        text = stringResource(R.string.multizip_pack_chip, idx + 1, packFiles.size),
                                        fontWeight = if (idx == activePackIndex) FontWeight.SemiBold else FontWeight.Normal
                                    )
                                }
                            )
                        }
                        AssistChip(
                            onClick = onAddPack,
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Add,
                                    contentDescription = stringResource(R.string.multizip_add_pack),
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            label = { Text("+") }
                        )
                    }
                    if (totalMultiZipItems == 0) {
                        Text(
                            text = stringResource(R.string.multizip_empty_hint),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
                        )
                    }
                    HorizontalDivider()
                }
            }

            // Breadcrumbs bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                breadcrumbs.forEachIndexed { idx, (dir, label) ->
                    if (idx > 0) {
                        Icon(
                            Icons.Default.ChevronRight,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (idx == breadcrumbs.lastIndex) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        fontWeight = if (idx == breadcrumbs.lastIndex) FontWeight.Bold else FontWeight.Normal,
                        modifier = Modifier
                            .clickable { onNavigateDir(dir) }
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                    )
                }
            }
            HorizontalDivider()

            if (isMultiSelect) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AssistChip(
                        onClick = {
                            val chosen = filtered.filter { it.absolutePath in selectedPaths }
                            onCompressSelected(chosen, currentDir)
                            selectedPaths = emptySet()
                        },
                        leadingIcon = { Icon(Icons.Default.FolderZip, null, Modifier.size(18.dp)) },
                        label = { Text(stringResource(R.string.action_compress)) }
                    )
                    AssistChip(
                        onClick = {
                            selectedPaths = filtered.map { it.absolutePath }.toSet()
                        },
                        leadingIcon = { Icon(Icons.Default.SelectAll, null, Modifier.size(18.dp)) },
                        label = { Text(stringResource(R.string.action_select_all)) }
                    )
                }
            }

            PullToRefreshBox(
                isRefreshing = isRefreshing,
                onRefresh = ::reloadDirectory,
                modifier = Modifier.fillMaxSize()
            ) {
                if (filtered.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.padding(32.dp)
                        ) {
                            Icon(
                                imageVector = if (searchQuery.isNotBlank()) Icons.Default.Search else Icons.Default.Folder,
                                contentDescription = null,
                                modifier = Modifier.size(56.dp),
                                tint = MaterialTheme.colorScheme.outline
                            )
                            Spacer(Modifier.height(12.dp))
                            Text(
                                text = if (searchQuery.isNotBlank()) {
                                    stringResource(R.string.empty_search_results)
                                } else {
                                    stringResource(R.string.empty_folder)
                                },
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.height(14.dp))
                            if (searchQuery.isNotBlank()) {
                                Button(onClick = {
                                    searchQuery = ""
                                    showSearch = false
                                }) {
                                    Text(stringResource(R.string.action_reset_search))
                                }
                            } else {
                                Button(onClick = { onNewFolder(currentDir) }) {
                                    Icon(
                                        imageVector = Icons.Default.CreateNewFolder,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(stringResource(R.string.action_new_folder))
                                }
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 88.dp, start = 12.dp, end = 12.dp, top = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(filtered, key = { it.absolutePath }) { file ->
                            val isSelected = file.absolutePath in selectedPaths
                            val assignedPackNum = if (isMultiZipMode) filePackNumberMap[file.absolutePath] else null
                            FileRowCard(
                                file = file,
                                selected = isSelected || assignedPackNum != null,
                                isMultiZipMode = isMultiZipMode,
                                assignedPackNumber = assignedPackNum,
                                activePackNumber = activePackIndex + 1,
                                showOverflowMenu = !isMultiSelect && !isMultiZipMode,
                                onClick = {
                                    when {
                                        isMultiZipMode -> {
                                            if (file.isDirectory) {
                                                onNavigateDir(file)
                                            } else {
                                                onToggleFileInActivePack(file)
                                            }
                                        }
                                        isMultiSelect -> {
                                            selectedPaths = if (isSelected) {
                                                selectedPaths - file.absolutePath
                                            } else {
                                                selectedPaths + file.absolutePath
                                            }
                                        }
                                        else -> {
                                            when {
                                                file.isDirectory -> onNavigateDir(file)
                                                ArchiveFormat.isArchiveFile(file.name) -> onOpenArchive(file)
                                                PreviewHelper.isImageEntry(file.name) -> {
                                                    val imgs = filtered.filter { it.isFile && PreviewHelper.isImageEntry(it.name) }
                                                    val idx = imgs.indexOfFirst { it.absolutePath == file.absolutePath }.coerceAtLeast(0)
                                                    previewImagesState = imgs to idx
                                                }
                                                else -> onOpenRegularFile(file)
                                            }
                                        }
                                    }
                                },
                                onThumbnailClick = if (!file.isDirectory && PreviewHelper.isImageEntry(file.name)) {
                                    {
                                        val imgs = filtered.filter { it.isFile && PreviewHelper.isImageEntry(it.name) }
                                        val idx = imgs.indexOfFirst { it.absolutePath == file.absolutePath }.coerceAtLeast(0)
                                        previewImagesState = imgs to idx
                                    }
                                } else null,
                                onLongClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    if (isMultiZipMode) {
                                        onToggleFileInActivePack(file)
                                    } else {
                                        selectedPaths = selectedPaths + file.absolutePath
                                    }
                                },
                                onTogglePackBadge = {
                                    onToggleFileInActivePack(file)
                                },
                                onOpen = {
                                    when {
                                        file.isDirectory -> onNavigateDir(file)
                                        ArchiveFormat.isArchiveFile(file.name) -> onOpenArchive(file)
                                        else -> onOpenRegularFile(file)
                                    }
                                },
                                onCompress = { onCompressSelected(listOf(file), currentDir) },
                                onShare = { onShareSelected(listOf(file)) },
                                onMove = { onMoveSelected(listOf(file)) },
                                onCopy = { onCopySelected(listOf(file)) },
                                onRename = { onRenameFile(file) },
                                onDetails = { onDetailsFile(file) },
                                onDelete = { onDeleteSelected(listOf(file)) }
                            )
                        }
                    }
                }
            }
        }
    }

    previewImagesState?.let { (imgs, idx) ->
        LocalImageGalleryDialog(
            imageFiles = imgs,
            initialIndex = idx,
            onDismiss = { previewImagesState = null }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileRowCard(
    file: File,
    selected: Boolean,
    isMultiZipMode: Boolean,
    assignedPackNumber: Int?,
    activePackNumber: Int,
    showOverflowMenu: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onThumbnailClick: (() -> Unit)? = null,
    onTogglePackBadge: () -> Unit,
    onOpen: () -> Unit,
    onCompress: () -> Unit,
    onShare: () -> Unit,
    onMove: () -> Unit,
    onCopy: () -> Unit,
    onRename: () -> Unit,
    onDetails: () -> Unit,
    onDelete: () -> Unit
) {
    val icon: ImageVector = when {
        file.isDirectory -> Icons.Default.Folder
        ArchiveFormat.isArchiveFile(file.name) -> Icons.Default.FolderZip
        file.extension.lowercase(Locale.ROOT) in setOf("jpg", "jpeg", "png", "webp", "gif", "heic") -> Icons.Default.Image
        file.extension.lowercase(Locale.ROOT) in setOf("mp4", "mkv", "mov", "avi", "webm") -> Icons.Default.VideoFile
        file.extension.lowercase(Locale.ROOT) in setOf("mp3", "aac", "m4a", "flac", "ogg", "wav") -> Icons.Default.AudioFile
        else -> Icons.AutoMirrored.Filled.InsertDriveFile
    }
    var menuExpanded by remember(file.absolutePath) { mutableStateOf(false) }

    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (selected) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            }
        ),
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, top = 10.dp, bottom = 10.dp, end = if (showOverflowMenu) 4.dp else 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val isImage = !file.isDirectory && PreviewHelper.isImageEntry(file.name)
            val thumbnail by produceState<Bitmap?>(initialValue = null, key1 = file.absolutePath, key2 = file.lastModified()) {
                value = if (isImage) loadLocalThumbnail(file, maxDim = 160) else null
            }
            Surface(
                color = if (selected) MaterialTheme.colorScheme.primary
                else if (file.isDirectory) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .size(44.dp)
                    .then(if (onThumbnailClick != null) Modifier.clickable(onClick = onThumbnailClick) else Modifier)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (thumbnail != null) {
                        Image(
                            bitmap = thumbnail!!.asImageBitmap(),
                            contentDescription = file.name,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                        if (selected && !isMultiZipMode) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimary
                                )
                            }
                        }
                    } else {
                        Icon(
                            imageVector = if (selected && !isMultiZipMode) Icons.Default.CheckCircle else icon,
                            contentDescription = null,
                            tint = if (selected) MaterialTheme.colorScheme.onPrimary
                            else if (file.isDirectory) MaterialTheme.colorScheme.onPrimaryContainer
                            else MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = file.name,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                val subtitle = if (file.isDirectory) {
                    val count = file.list()?.size ?: 0
                    "$count item • ${Formatters.formatDate(file.lastModified())}"
                } else {
                    "${Formatters.formatSize(file.length())} • ${Formatters.formatDate(file.lastModified())}"
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }

            if (isMultiZipMode) {
                if (assignedPackNumber != null) {
                    val isCurrentPack = assignedPackNumber == activePackNumber
                    Surface(
                        color = if (isCurrentPack) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary,
                        shape = RoundedCornerShape(50),
                        modifier = Modifier
                            .padding(start = 8.dp)
                            .clickable(onClick = onTogglePackBadge)
                    ) {
                        Text(
                            text = "P$assignedPackNumber",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = if (isCurrentPack) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onTertiary,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                } else if (file.isDirectory) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = RoundedCornerShape(50),
                        modifier = Modifier
                            .padding(start = 8.dp)
                            .clickable(onClick = onTogglePackBadge)
                    ) {
                        Text(
                            text = "+P$activePackNumber",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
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
                            text = { Text(stringResource(R.string.action_open)) },
                            leadingIcon = { Icon(Icons.AutoMirrored.Filled.OpenInNew, null) },
                            onClick = {
                                menuExpanded = false
                                onOpen()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_compress)) },
                            leadingIcon = { Icon(Icons.Default.FolderZip, null) },
                            onClick = {
                                menuExpanded = false
                                onCompress()
                            }
                        )
                        if (!file.isDirectory) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.action_share)) },
                                leadingIcon = { Icon(Icons.Default.Share, null) },
                                onClick = {
                                    menuExpanded = false
                                    onShare()
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_move)) },
                            leadingIcon = { Icon(Icons.AutoMirrored.Filled.DriveFileMove, null) },
                            onClick = {
                                menuExpanded = false
                                onMove()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_copy)) },
                            leadingIcon = { Icon(Icons.Default.ContentCopy, null) },
                            onClick = {
                                menuExpanded = false
                                onCopy()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_rename)) },
                            leadingIcon = { Icon(Icons.Default.DriveFileRenameOutline, null) },
                            onClick = {
                                menuExpanded = false
                                onRename()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_details)) },
                            leadingIcon = { Icon(Icons.Default.Info, null) },
                            onClick = {
                                menuExpanded = false
                                onDetails()
                            }
                        )
                        DropdownMenuItem(
                            text = {
                                Text(
                                    stringResource(R.string.action_delete),
                                    color = MaterialTheme.colorScheme.error
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    Icons.Default.Delete,
                                    null,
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
