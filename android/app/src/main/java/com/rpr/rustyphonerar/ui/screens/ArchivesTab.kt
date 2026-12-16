package com.rpr.rustyphonerar.ui.screens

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material3.AssistChip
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rpr.rustyphonerar.R
import com.rpr.rustyphonerar.core.ArchiveFormat
import com.rpr.rustyphonerar.core.FolderSortBy
import com.rpr.rustyphonerar.core.Formatters
import com.rpr.rustyphonerar.core.SortBy
import com.rpr.rustyphonerar.core.StorageModule
import java.io.File
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ArchivesTab(
    archives: List<File>,
    isLoading: Boolean,
    onRefresh: () -> Unit,
    onOpenArchive: (File) -> Unit,
    onZipFromGallery: () -> Unit,
    onMoveSelected: (List<File>) -> Unit,
    onShareSelected: (List<File>) -> Unit,
    onExtractArchives: (List<File>) -> Unit,
    onDeleteSelected: (List<File>) -> Unit,
    onOpenSettings: () -> Unit
) {
    var groupedByFolder by remember { mutableStateOf(true) }
    var searchQuery by remember { mutableStateOf("") }
    var showSearch by remember { mutableStateOf(false) }
    var sortBy by remember { mutableStateOf(SortBy.DATE) }
    var folderSortBy by remember { mutableStateOf(FolderSortBy.DATE) }
    var showSortMenu by remember { mutableStateOf(false) }
    var selectedPaths by remember { mutableStateOf<Set<String>>(emptySet()) }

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

    Scaffold(
        topBar = {
            if (isMultiSelect) {
                TopAppBar(
                    title = { Text(stringResource(R.string.selected_count, selectedPaths.size)) },
                    navigationIcon = {
                        IconButton(onClick = { selectedPaths = emptySet() }) {
                            Icon(Icons.Default.Close, contentDescription = "Batal")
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
                            Icon(Icons.Default.SelectAll, contentDescription = "Pilih Semua")
                        }
                        IconButton(onClick = {
                            val chosen = filtered.filter { it.absolutePath in selectedPaths }
                            onMoveSelected(chosen)
                            selectedPaths = emptySet()
                        }) {
                            Icon(
                                Icons.AutoMirrored.Filled.DriveFileMove,
                                contentDescription = "Pindah ke 1 Folder"
                            )
                        }
                        IconButton(onClick = {
                            val chosen = filtered.filter { it.absolutePath in selectedPaths }
                            onShareSelected(chosen)
                            selectedPaths = emptySet()
                        }) {
                            Icon(
                                Icons.Default.Share,
                                contentDescription = "Bagikan"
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
                            Icon(Icons.Default.Delete, contentDescription = "Hapus")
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
                        IconButton(onClick = { showSearch = !showSearch }) {
                            Icon(Icons.Default.Search, contentDescription = "Cari")
                        }
                        Box {
                            IconButton(onClick = { showSortMenu = true }) {
                                Icon(Icons.AutoMirrored.Filled.Sort, contentDescription = "Urutkan")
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
                            Icon(Icons.Default.Refresh, contentDescription = "Pindai Ulang")
                        }
                        IconButton(onClick = onOpenSettings) {
                            Icon(Icons.Default.Settings, contentDescription = "Pengaturan")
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
                                Icon(Icons.Default.Close, contentDescription = "Hapus")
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
                        label = { Text("Pilih Semua") }
                    )
                }
            }

            when {
                isLoading -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator()
                            Spacer(Modifier.height(12.dp))
                            Text("Memindai arsip di perangkat...")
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
                                Icons.Default.FolderZip,
                                contentDescription = null,
                                modifier = Modifier.size(56.dp),
                                tint = MaterialTheme.colorScheme.outline
                            )
                            Spacer(Modifier.height(12.dp))
                            Text(
                                "Belum ada file arsip ditemukan",
                                style = MaterialTheme.typography.titleMedium
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "Gunakan \"Zip dari Galeri\" atau tab File untuk membuat arsip baru.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                groupedByFolder -> {
                    LazyColumn(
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
                                        selectedPaths = selectedPaths + file.absolutePath
                                    },
                                    onShareClick = if (!isMultiSelect) ({ onShareSelected(listOf(file)) }) else null
                                )
                            }
                        }
                    }
                }
                else -> {
                    LazyColumn(
                        contentPadding = PaddingValues(bottom = 88.dp, start = 12.dp, end = 12.dp, top = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(filtered, key = { it.absolutePath }) { file ->
                            val isSelected = file.absolutePath in selectedPaths
                            ArchiveRowCard(
                                file = file,
                                selected = isSelected,
                                showParentPath = true,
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
                                    selectedPaths = selectedPaths + file.absolutePath
                                },
                                onShareClick = if (!isMultiSelect) ({ onShareSelected(listOf(file)) }) else null
                            )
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
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onShareClick: (() -> Unit)? = null
) {
    val extLabel = remember(file.name) { ArchiveFormat.extensionLabel(file.name) }
    val splitCount = remember(file.absolutePath) { StorageModule.findSplitParts(file).size }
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
                .padding(12.dp),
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
            if (onShareClick != null) {
                IconButton(onClick = onShareClick) {
                    Icon(
                        Icons.Default.Share,
                        contentDescription = "Bagikan",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}
