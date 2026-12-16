package com.rustyzip.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rustyzip.app.R
import com.rustyzip.app.core.ArchiveFormat
import com.rustyzip.app.core.FolderSortBy
import com.rustyzip.app.core.Formatters
import com.rustyzip.app.core.SortBy
import com.rustyzip.app.core.StorageModule
import java.io.File
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ArchivesTab(
    archives: List<File>,
    isLoading: Boolean,
    scrollToTopTrigger: Int = 0,
    onRefresh: () -> Unit,
    onOpenArchive: (File) -> Unit,
    onZipFromGallery: () -> Unit,
    onMoveSelected: (List<File>) -> Unit,
    onShareSelected: (List<File>) -> Unit,
    onExtractArchives: (List<File>) -> Unit,
    onRenameArchive: (File) -> Unit,
    onDetailsArchive: (File) -> Unit,
    onDeleteSelected: (List<File>) -> Unit,
    onOpenSettings: () -> Unit
) {
    val haptics = LocalHapticFeedback.current
    var groupedByFolder by remember { mutableStateOf(true) }
    var searchQuery by remember { mutableStateOf("") }
    var showSearch by remember { mutableStateOf(false) }
    var sortBy by remember { mutableStateOf(SortBy.DATE) }
    var folderSortBy by remember { mutableStateOf(FolderSortBy.DATE) }
    var showSortMenu by remember { mutableStateOf(false) }
    var selectedPaths by remember { mutableStateOf<Set<String>>(emptySet()) }

    val groupedListState = rememberLazyListState()
    val flatListState = rememberLazyListState()

    LaunchedEffect(scrollToTopTrigger) {
        if (scrollToTopTrigger > 0) {
            if (groupedByFolder) {
                groupedListState.animateScrollToItem(0)
            } else {
                flatListState.animateScrollToItem(0)
            }
        }
    }

    val filtered = remember(archives, searchQuery, sortBy) {
        val base = if (searchQuery.isBlank()) {
            archives
        } else {
            val q = searchQuery.lowercase(Locale.ROOT)
            archives.filter {
                it.name.lowercase(Locale.ROOT).contains(q) ||
                    (it.parentFile?.name?.lowercase(Locale.ROOT)?.contains(q) == true)
            }
        }
        when (sortBy) {
            SortBy.NAME -> base.sortedBy { it.name.lowercase(Locale.ROOT) }
            SortBy.DATE -> base.sortedByDescending { it.lastModified() }
            SortBy.SIZE -> base.sortedByDescending { it.length() }
            SortBy.TYPE -> base.sortedBy { ArchiveFormat.extensionLabel(it.name) }
        }
    }

    val grouped = remember(filtered, folderSortBy) {
        val raw = filtered.groupBy { it.parentFile?.absolutePath ?: "" }.toList()
        when (folderSortBy) {
            FolderSortBy.COUNT -> raw.sortedByDescending { it.second.size }
            FolderSortBy.DATE -> raw.sortedByDescending { (_, files) ->
                files.maxOfOrNull { it.lastModified() } ?: 0L
            }
            FolderSortBy.NAME -> raw.sortedBy { (_, files) ->
                StorageModule.relativePath(files.first().parentFile ?: StorageModule.storageRoot).lowercase(Locale.ROOT)
            }
        }
    }

    val isMultiSelect = selectedPaths.isNotEmpty()

    BackHandler(enabled = isMultiSelect || showSearch) {
        when {
            isMultiSelect -> selectedPaths = emptySet()
            showSearch -> {
                showSearch = false
                searchQuery = ""
            }
        }
    }

    Scaffold(
        topBar = {
            if (isMultiSelect) {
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
                            Icon(
                                Icons.AutoMirrored.Filled.DriveFileMove,
                                contentDescription = stringResource(R.string.action_move)
                            )
                        }
                        IconButton(onClick = {
                            val chosen = filtered.filter { it.absolutePath in selectedPaths }
                            onShareSelected(chosen)
                            selectedPaths = emptySet()
                        }) {
                            Icon(
                                Icons.Default.Share,
                                contentDescription = stringResource(R.string.action_share)
                            )
                        }
                        IconButton(onClick = {
                            val chosen = filtered.filter { it.absolutePath in selectedPaths }
                            if (chosen.isNotEmpty()) onExtractArchives(chosen)
                            selectedPaths = emptySet()
                        }) {
                            Icon(Icons.Default.Unarchive, contentDescription = stringResource(R.string.action_extract))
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
            } else {
                TopAppBar(
                    title = {
                        Column {
                            Text(stringResource(R.string.app_name), fontWeight = FontWeight.Bold)
                            Text(
                                text = stringResource(R.string.archives_count, filtered.size),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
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
                        Box {
                            IconButton(onClick = { showSortMenu = true }) {
                                Icon(Icons.AutoMirrored.Filled.Sort, contentDescription = stringResource(R.string.action_sort))
                            }
                            DropdownMenu(
                                expanded = showSortMenu,
                                onDismissRequest = { showSortMenu = false }
                            ) {
                                if (groupedByFolder) {
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                stringResource(R.string.sort_folders_header),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        },
                                        onClick = {},
                                        enabled = false
                                    )
                                    FolderSortBy.entries.forEach { option ->
                                        val label = when (option) {
                                            FolderSortBy.COUNT -> stringResource(R.string.sort_folder_count)
                                            FolderSortBy.DATE -> stringResource(R.string.sort_date)
                                            FolderSortBy.NAME -> stringResource(R.string.sort_folder_name)
                                        }
                                        DropdownMenuItem(
                                            text = {
                                                Text(if (option == folderSortBy) "✓ $label" else label)
                                            },
                                            onClick = {
                                                folderSortBy = option
                                                showSortMenu = false
                                            }
                                        )
                                    }
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                stringResource(R.string.sort_archives_header),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        },
                                        onClick = {},
                                        enabled = false
                                    )
                                }
                                SortBy.entries.forEach { option ->
                                    val label = when (option) {
                                        SortBy.DATE -> stringResource(R.string.sort_date)
                                        SortBy.NAME -> stringResource(R.string.sort_name)
                                        SortBy.SIZE -> stringResource(R.string.sort_size)
                                        SortBy.TYPE -> stringResource(R.string.sort_type)
                                    }
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = if (option == sortBy) "✓ $label" else label
                                            )
                                        },
                                        onClick = {
                                            sortBy = option
                                            showSortMenu = false
                                        }
                                    )
                                }
                            }
                        }
                        IconButton(onClick = onRefresh) {
                            Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.action_refresh))
                        }
                        IconButton(onClick = onOpenSettings) {
                            Icon(Icons.Default.Settings, contentDescription = stringResource(R.string.action_settings))
                        }
                    }
                )
            }
        },
        floatingActionButton = {
            if (!isMultiSelect) {
                ExtendedFloatingActionButton(
                    onClick = onZipFromGallery,
                    icon = { Icon(Icons.Default.PhotoLibrary, contentDescription = null) },
                    text = { Text(stringResource(R.string.zip_from_gallery)) }
                )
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
                    placeholder = { Text(stringResource(R.string.search_archives_hint)) },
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
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                )
            }

            // Segmented Toggle: Folder | Daftar (Folders | List)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    SegmentedButton(
                        selected = groupedByFolder,
                        onClick = { groupedByFolder = true },
                        shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2)
                    ) {
                        Text(stringResource(R.string.view_folders))
                    }
                    SegmentedButton(
                        selected = !groupedByFolder,
                        onClick = { groupedByFolder = false },
                        shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2)
                    ) {
                        Text(stringResource(R.string.view_list))
                    }
                }
            }

            if (isMultiSelect) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AssistChip(
                        onClick = {
                            val chosen = filtered.filter { it.absolutePath in selectedPaths }
                            onMoveSelected(chosen)
                            selectedPaths = emptySet()
                        },
                        leadingIcon = {
                            Icon(
                                Icons.AutoMirrored.Filled.DriveFileMove,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        label = { Text(stringResource(R.string.action_move)) }
                    )
                    AssistChip(
                        onClick = {
                            selectedPaths = filtered.map { it.absolutePath }.toSet()
                        },
                        leadingIcon = {
                            Icon(
                                Icons.Default.SelectAll,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        label = { Text(stringResource(R.string.action_select_all)) }
                    )
                }
            }

            PullToRefreshBox(
                isRefreshing = isLoading,
                onRefresh = onRefresh,
                modifier = Modifier.fillMaxSize()
            ) {
                when {
                    isLoading && archives.isEmpty() -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                CircularProgressIndicator()
                                Spacer(Modifier.height(12.dp))
                                Text(stringResource(R.string.scanning_archives))
                            }
                        }
                    }
                    filtered.isEmpty() -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.padding(32.dp)
                            ) {
                                Icon(
                                    imageVector = if (searchQuery.isNotBlank()) Icons.Default.Search else Icons.Default.FolderZip,
                                    contentDescription = null,
                                    modifier = Modifier.size(56.dp),
                                    tint = MaterialTheme.colorScheme.outline
                                )
                                Spacer(Modifier.height(12.dp))
                                Text(
                                    text = if (searchQuery.isNotBlank()) {
                                        stringResource(R.string.empty_search_results)
                                    } else {
                                        stringResource(R.string.empty_archives)
                                    },
                                    style = MaterialTheme.typography.titleMedium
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
                                    Button(onClick = onZipFromGallery) {
                                        Icon(
                                            imageVector = Icons.Default.PhotoLibrary,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(stringResource(R.string.zip_from_gallery))
                                    }
                                }
                            }
                        }
                    }
                    groupedByFolder -> {
                        LazyColumn(
                            state = groupedListState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(bottom = 88.dp, start = 12.dp, end = 12.dp, top = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            grouped.forEach { (_, folderFiles) ->
                                val parentDir = folderFiles.first().parentFile ?: StorageModule.storageRoot
                                item(key = "header_${parentDir.absolutePath}") {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = 10.dp, bottom = 4.dp, start = 4.dp, end = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            Icons.Default.Folder,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            text = StorageModule.relativePath(parentDir),
                                            style = MaterialTheme.typography.labelLarge,
                                            color = MaterialTheme.colorScheme.primary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Text(
                                            text = "${folderFiles.size}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                items(folderFiles, key = { it.absolutePath }) { file ->
                                    val isSelected = file.absolutePath in selectedPaths
                                    ArchiveRowCard(
                                        file = file,
                                        selected = isSelected,
                                        showParentPath = false,
                                        showOverflowMenu = !isMultiSelect,
                                        onClick = {
                                            if (isMultiSelect) {
                                                selectedPaths = if (isSelected) {
                                                    selectedPaths - file.absolutePath
                                                } else {
                                                    selectedPaths + file.absolutePath
                                                }
                                            } else {
                                                onOpenArchive(file)
                                            }
                                        },
                                        onLongClick = {
                                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                            selectedPaths = selectedPaths + file.absolutePath
                                        },
                                        onOpen = { onOpenArchive(file) },
                                        onExtract = { onExtractArchives(listOf(file)) },
                                        onShare = { onShareSelected(listOf(file)) },
                                        onMove = { onMoveSelected(listOf(file)) },
                                        onRename = { onRenameArchive(file) },
                                        onDetails = { onDetailsArchive(file) },
                                        onDelete = { onDeleteSelected(listOf(file)) }
                                    )
                                }
                            }
                        }
                    }
                    else -> {
                        LazyColumn(
                            state = flatListState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(bottom = 88.dp, start = 12.dp, end = 12.dp, top = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            items(filtered, key = { it.absolutePath }) { file ->
                                val isSelected = file.absolutePath in selectedPaths
                                ArchiveRowCard(
                                    file = file,
                                    selected = isSelected,
                                    showParentPath = true,
                                    showOverflowMenu = !isMultiSelect,
                                    onClick = {
                                        if (isMultiSelect) {
                                            selectedPaths = if (isSelected) {
                                                selectedPaths - file.absolutePath
                                            } else {
                                                selectedPaths + file.absolutePath
                                            }
                                        } else {
                                            onOpenArchive(file)
                                        }
                                    },
                                    onLongClick = {
                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                        selectedPaths = selectedPaths + file.absolutePath
                                    },
                                    onOpen = { onOpenArchive(file) },
                                    onExtract = { onExtractArchives(listOf(file)) },
                                    onShare = { onShareSelected(listOf(file)) },
                                    onMove = { onMoveSelected(listOf(file)) },
                                    onRename = { onRenameArchive(file) },
                                    onDetails = { onDetailsArchive(file) },
                                    onDelete = { onDeleteSelected(listOf(file)) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ArchiveRowCard(
    file: File,
    selected: Boolean,
    showParentPath: Boolean,
    showOverflowMenu: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onOpen: () -> Unit,
    onExtract: () -> Unit,
    onShare: () -> Unit,
    onMove: () -> Unit,
    onRename: () -> Unit,
    onDetails: () -> Unit,
    onDelete: () -> Unit
) {
    val extLabel = remember(file.name) { ArchiveFormat.extensionLabel(file.name) }
    val splitCount = remember(file.absolutePath) { StorageModule.findSplitParts(file).size }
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
                .padding(start = 12.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.size(44.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (selected) {
                        Icon(
                            Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimary
                        )
                    } else {
                        Text(
                            text = extLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            maxLines = 1
                        )
                    }
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = file.name,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (splitCount > 1) {
                        Spacer(Modifier.width(6.dp))
                        Surface(
                            color = MaterialTheme.colorScheme.tertiaryContainer,
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.split_parts_badge, splitCount),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "${Formatters.formatSize(file.length())} • ${Formatters.formatDate(file.lastModified())}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
                if (showParentPath && file.parentFile != null) {
                    Text(
                        text = StorageModule.relativePath(file.parentFile!!),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (showOverflowMenu) {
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
                            text = { Text(stringResource(R.string.action_extract)) },
                            leadingIcon = { Icon(Icons.Default.Unarchive, null) },
                            onClick = {
                                menuExpanded = false
                                onExtract()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_share)) },
                            leadingIcon = { Icon(Icons.Default.Share, null) },
                            onClick = {
                                menuExpanded = false
                                onShare()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_move)) },
                            leadingIcon = { Icon(Icons.AutoMirrored.Filled.DriveFileMove, null) },
                            onClick = {
                                menuExpanded = false
                                onMove()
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
