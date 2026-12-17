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
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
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
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.mutableIntStateOf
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
import com.rustyzip.app.core.ArchiveEngine
import com.rustyzip.app.core.ArchiveItem
import com.rustyzip.app.core.ArchiveSearchMatch
import com.rustyzip.app.core.FolderSortBy
import com.rustyzip.app.core.Formatters
import com.rustyzip.app.core.JniArchiveEngine
import com.rustyzip.app.core.SortBy
import kotlinx.coroutines.delay
import java.io.File
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ArchivesTab(
    archives: List<ArchiveItem>,
    isLoading: Boolean,
    scrollToTopTrigger: Int = 0,
    engine: ArchiveEngine = JniArchiveEngine,
    onRefresh: () -> Unit,
    onOpenArchive: (File) -> Unit,
    onZipFromGallery: () -> Unit,
    onMoveSelected: (List<File>) -> Unit,
    onShareSelected: (List<File>) -> Unit,
    onSendToPc: (List<File>) -> Unit = {},
    onExtractArchives: (List<File>) -> Unit,
    onConvertArchive: (File) -> Unit = {},
    onRenameArchive: (File) -> Unit,
    onDetailsArchive: (File) -> Unit,
    onDeleteSelected: (List<File>) -> Unit,
    onOpenSettings: () -> Unit
) {
    val haptics = LocalHapticFeedback.current
    var groupedByFolder by remember { mutableStateOf(true) }
    var searchQuery by remember { mutableStateOf("") }
    var showSearch by remember { mutableStateOf(false) }
    var searchInsideArchives by remember { mutableStateOf(false) }
    var isSearchingInside by remember { mutableStateOf(false) }
    var insideMatches by remember { mutableStateOf<List<ArchiveSearchMatch>>(emptyList()) }
    var insideScannedCount by remember { mutableIntStateOf(0) }
    var sortBy by remember { mutableStateOf(SortBy.DATE) }
    var folderSortBy by remember { mutableStateOf(FolderSortBy.DATE) }
    var showSortMenu by remember { mutableStateOf(false) }
    var selectedPaths by remember { mutableStateOf<Set<String>>(emptySet()) }

    val groupedListState = rememberLazyListState()
    val flatListState = rememberLazyListState()

    LaunchedEffect(showSearch, searchInsideArchives, searchQuery, archives) {
        val trimmed = searchQuery.trim()
        if (!showSearch || !searchInsideArchives || trimmed.length < 2) {
            insideMatches = emptyList()
            insideScannedCount = 0
            isSearchingInside = false
            return@LaunchedEffect
        }
        isSearchingInside = true
        delay(300L)
        val res = engine.searchInArchives(
            archivePaths = archives.map { it.file.absolutePath },
            query = trimmed,
            maxResults = 200
        )
        insideMatches = if (res.ok) res.matches else emptyList()
        insideScannedCount = res.scannedArchives
        isSearchingInside = false
    }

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
                    it.parentRelPath.lowercase(Locale.ROOT).contains(q)
            }
        }
        when (sortBy) {
            SortBy.NAME -> base.sortedBy { it.name.lowercase(Locale.ROOT) }
            SortBy.DATE -> base.sortedByDescending { it.lastModified }
            SortBy.SIZE -> base.sortedByDescending { it.size }
            SortBy.TYPE -> base.sortedBy { it.extLabel }
        }
    }

    val grouped = remember(filtered, folderSortBy) {
        val raw = filtered.groupBy { it.parentPath }.toList()
        when (folderSortBy) {
            FolderSortBy.COUNT -> raw.sortedByDescending { it.second.size }
            FolderSortBy.DATE -> raw.sortedByDescending { (_, items) ->
                items.maxOfOrNull { it.lastModified } ?: 0L
            }
            FolderSortBy.NAME -> raw.sortedBy { (_, items) ->
                items.first().parentRelPath.lowercase(Locale.ROOT)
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
                searchInsideArchives = false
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
                                filtered.map { it.file.absolutePath }.toSet()
                            }
                        }) {
                            Icon(Icons.Default.SelectAll, contentDescription = stringResource(R.string.action_select_all))
                        }
                        IconButton(onClick = {
                            val chosen = filtered.filter { it.file.absolutePath in selectedPaths }.map { it.file }
                            onMoveSelected(chosen)
                            selectedPaths = emptySet()
                        }) {
                            Icon(
                                Icons.AutoMirrored.Filled.DriveFileMove,
                                contentDescription = stringResource(R.string.action_move)
                            )
                        }
                        IconButton(onClick = {
                            val chosen = filtered.filter { it.file.absolutePath in selectedPaths }.map { it.file }
                            onShareSelected(chosen)
                            selectedPaths = emptySet()
                        }) {
                            Icon(
                                Icons.Default.Share,
                                contentDescription = stringResource(R.string.action_share)
                            )
                        }
                        IconButton(onClick = {
                            val chosen = filtered.filter { it.file.absolutePath in selectedPaths }.map { it.file }
                            if (chosen.isNotEmpty()) onExtractArchives(chosen)
                            selectedPaths = emptySet()
                        }) {
                            Icon(Icons.Default.Unarchive, contentDescription = stringResource(R.string.action_extract))
                        }
                        IconButton(onClick = {
                            val chosen = filtered.filter { it.file.absolutePath in selectedPaths }.map { it.file }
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
                                searchInsideArchives = false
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
                    placeholder = {
                        Text(
                            stringResource(
                                if (searchInsideArchives) R.string.search_inside_hint
                                else R.string.search_archives_hint
                            )
                        )
                    },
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
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilterChip(
                        selected = searchInsideArchives,
                        onClick = { searchInsideArchives = !searchInsideArchives },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.FolderZip,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        label = { Text(stringResource(R.string.search_inside_archives)) }
                    )
                }
            }

            // Segmented Toggle: Folder | Daftar (Folders | List)
            if (!(showSearch && searchInsideArchives)) {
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
                            val chosen = filtered.filter { it.file.absolutePath in selectedPaths }.map { it.file }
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
                            val chosen = filtered.filter { it.file.absolutePath in selectedPaths }.map { it.file }
                            if (chosen.isNotEmpty()) onSendToPc(chosen)
                            selectedPaths = emptySet()
                        },
                        leadingIcon = {
                            Icon(
                                Icons.Rounded.Computer,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        label = { Text(stringResource(R.string.action_send_to_pc)) }
                    )
                    AssistChip(
                        onClick = {
                            selectedPaths = filtered.map { it.file.absolutePath }.toSet()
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

            if (showSearch && searchInsideArchives) {
                val trimmed = searchQuery.trim()
                when {
                    trimmed.length < 2 -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.padding(32.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Search,
                                    contentDescription = null,
                                    modifier = Modifier.size(48.dp),
                                    tint = MaterialTheme.colorScheme.outline
                                )
                                Spacer(Modifier.height(10.dp))
                                Text(
                                    text = stringResource(R.string.search_inside_min_chars),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                    isSearchingInside -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                CircularProgressIndicator()
                                Spacer(Modifier.height(12.dp))
                                Text(stringResource(R.string.search_inside_scanning))
                            }
                        }
                    }
                    insideMatches.isEmpty() -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.padding(32.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Search,
                                    contentDescription = null,
                                    modifier = Modifier.size(56.dp),
                                    tint = MaterialTheme.colorScheme.outline
                                )
                                Spacer(Modifier.height(12.dp))
                                Text(
                                    text = stringResource(R.string.empty_search_results),
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Spacer(Modifier.height(14.dp))
                                Button(onClick = {
                                    searchQuery = ""
                                    searchInsideArchives = false
                                    showSearch = false
                                }) {
                                    Text(stringResource(R.string.action_reset_search))
                                }
                            }
                        }
                    }
                    else -> {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(bottom = 88.dp, start = 12.dp, end = 12.dp, top = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            item(key = "inside_search_header") {
                                Text(
                                    text = stringResource(
                                        R.string.search_inside_results_count,
                                        insideMatches.size,
                                        insideScannedCount
                                    ),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
                                )
                            }
                            items(
                                items = insideMatches,
                                key = { "${it.archivePath}::${it.entryPath}" }
                            ) { match ->
                                ArchiveSearchMatchCard(
                                    match = match,
                                    onClick = { onOpenArchive(File(match.archivePath)) }
                                )
                            }
                        }
                    }
                }
            } else {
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
                            grouped.forEach { (parentPath, folderItems) ->
                                val parentRelPath = folderItems.first().parentRelPath
                                item(key = "header_$parentPath") {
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
                                            text = parentRelPath,
                                            style = MaterialTheme.typography.labelLarge,
                                            color = MaterialTheme.colorScheme.primary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Text(
                                            text = "${folderItems.size}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                items(folderItems, key = { it.file.absolutePath }) { item ->
                                    val file = item.file
                                    val isSelected = file.absolutePath in selectedPaths
                                    ArchiveRowCard(
                                        item = item,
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
                                        onConvert = { onConvertArchive(file) },
                                        onShare = { onShareSelected(listOf(file)) },
                                        onSendToPc = { onSendToPc(listOf(file)) },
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
                            items(filtered, key = { it.file.absolutePath }) { item ->
                                val file = item.file
                                val isSelected = file.absolutePath in selectedPaths
                                ArchiveRowCard(
                                    item = item,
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
                                    onConvert = { onConvertArchive(file) },
                                    onShare = { onShareSelected(listOf(file)) },
                                    onSendToPc = { onSendToPc(listOf(file)) },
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
}

@Composable
private fun ArchiveSearchMatchCard(
    match: ArchiveSearchMatch,
    onClick: () -> Unit
) {
    Card(
        onClick = onClick,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                color = if (match.isDir) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.secondaryContainer
                },
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.size(40.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (match.isDir) {
                            Icons.Default.Folder
                        } else {
                            Icons.AutoMirrored.Filled.InsertDriveFile
                        },
                        contentDescription = null,
                        tint = if (match.isDir) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        }
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = match.entryName.ifEmpty { match.entryPath },
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                val inArchive = stringResource(R.string.search_inside_in_archive, match.archiveName)
                val subtitle = buildString {
                    append(inArchive)
                    if (match.entryPath.isNotBlank()) {
                        append(" • ")
                        append(match.entryPath)
                    }
                    if (!match.isDir) {
                        append(" • ")
                        append(Formatters.formatSize(match.size))
                    }
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ArchiveRowCard(
    item: ArchiveItem,
    selected: Boolean,
    showParentPath: Boolean,
    showOverflowMenu: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onOpen: () -> Unit,
    onExtract: () -> Unit,
    onConvert: () -> Unit = {},
    onShare: () -> Unit,
    onSendToPc: () -> Unit = {},
    onMove: () -> Unit,
    onRename: () -> Unit,
    onDetails: () -> Unit,
    onDelete: () -> Unit
) {
    var menuExpanded by remember(item.file.absolutePath) { mutableStateOf(false) }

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
            val isRzx = item.extLabel == "RZX"
            Surface(
                color = when {
                    selected -> MaterialTheme.colorScheme.primary
                    isRzx -> MaterialTheme.colorScheme.tertiaryContainer
                    else -> MaterialTheme.colorScheme.secondaryContainer
                },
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
                            text = item.extLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (isRzx) {
                                MaterialTheme.colorScheme.onTertiaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            },
                            maxLines = 1
                        )
                    }
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = item.name,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (item.splitPartCount > 1) {
                        Spacer(Modifier.width(6.dp))
                        Surface(
                            color = MaterialTheme.colorScheme.tertiaryContainer,
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.split_parts_badge, item.splitPartCount),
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
                    text = "${Formatters.formatSize(item.size)} • ${Formatters.formatDate(item.lastModified)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
                if (showParentPath && item.parentRelPath.isNotBlank()) {
                    Text(
                        text = item.parentRelPath,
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
                            text = { Text(stringResource(R.string.action_convert_format)) },
                            leadingIcon = { Icon(Icons.Default.SwapHoriz, null) },
                            onClick = {
                                menuExpanded = false
                                onConvert()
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
                            text = { Text(stringResource(R.string.action_send_to_pc)) },
                            leadingIcon = { Icon(Icons.Rounded.Computer, null) },
                            onClick = {
                                menuExpanded = false
                                onSendToPc()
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
