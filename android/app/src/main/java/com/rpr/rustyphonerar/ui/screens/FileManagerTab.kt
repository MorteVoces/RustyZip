package com.rpr.rustyphonerar.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.automirrored.filled.Sort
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
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rpr.rustyphonerar.R
import com.rpr.rustyphonerar.core.ArchiveFormat
import com.rpr.rustyphonerar.core.Formatters
import com.rpr.rustyphonerar.core.SortBy
import com.rpr.rustyphonerar.core.StorageModule
import java.io.File
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun FileManagerTab(
    currentDir: File,
    refreshKey: Int,
    onNavigateDir: (File) -> Unit,
    onOpenArchive: (File) -> Unit,
    onOpenRegularFile: (File) -> Unit,
    onCompressSelected: (List<File>, File) -> Unit,
    onMoveSelected: (List<File>) -> Unit,
    onCopySelected: (List<File>) -> Unit,
    onShareSelected: (List<File>) -> Unit,
    onRenameFile: (File) -> Unit,
    onDeleteSelected: (List<File>) -> Unit,
    onNewFolder: (File) -> Unit
) {
    var files by remember { mutableStateOf<List<File>>(emptyList()) }
    var searchQuery by remember { mutableStateOf("") }
    var showSearch by remember { mutableStateOf(false) }
    var sortBy by remember { mutableStateOf(SortBy.NAME) }
    var showSortMenu by remember { mutableStateOf(false) }
    var selectedPaths by remember { mutableStateOf<Set<String>>(emptySet()) }

    LaunchedEffect(currentDir, sortBy, refreshKey) {
        files = StorageModule.listDirectory(currentDir, sortBy)
        selectedPaths = emptySet()
    }

    val isMultiSelect = selectedPaths.isNotEmpty()
    val canGoUp = currentDir.absolutePath != StorageModule.storageRoot.absolutePath && currentDir.parentFile != null

    BackHandler(enabled = isMultiSelect || canGoUp) {
        if (isMultiSelect) {
            selectedPaths = emptySet()
        } else if (canGoUp) {
            onNavigateDir(currentDir.parentFile!!)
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
                            Icon(Icons.AutoMirrored.Filled.DriveFileMove, contentDescription = "Pindah")
                        }
                        IconButton(onClick = {
                            val chosen = filtered.filter { it.absolutePath in selectedPaths }
                            onCopySelected(chosen)
                            selectedPaths = emptySet()
                        }) {
                            Icon(Icons.Default.ContentCopy, contentDescription = "Salin")
                        }
                        IconButton(onClick = {
                            val chosen = filtered.filter { it.absolutePath in selectedPaths }
                            onShareSelected(chosen)
                            selectedPaths = emptySet()
                        }) {
                            Icon(Icons.Default.Share, contentDescription = "Bagikan")
                        }
                        if (selectedPaths.size == 1) {
                            IconButton(onClick = {
                                val target = filtered.firstOrNull { it.absolutePath in selectedPaths }
                                if (target != null) onRenameFile(target)
                                selectedPaths = emptySet()
                            }) {
                                Icon(Icons.Default.DriveFileRenameOutline, contentDescription = "Ubah Nama")
                            }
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
                    title = { Text(stringResource(R.string.file_manager_title), fontWeight = FontWeight.Bold) },
                    actions = {
                        IconButton(onClick = { showSearch = !showSearch }) {
                            Icon(Icons.Default.Search, contentDescription = "Cari")
                        }
                        IconButton(onClick = { onNewFolder(currentDir) }) {
                            Icon(Icons.Default.CreateNewFolder, contentDescription = "Folder Baru")
                        }
                        Box {
                            IconButton(onClick = { showSortMenu = true }) {
                                Icon(Icons.AutoMirrored.Filled.Sort, contentDescription = "Urutkan")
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
        },
        floatingActionButton = {
            if (isMultiSelect) {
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
                                Icon(Icons.Default.Close, contentDescription = "Hapus")
                            }
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                )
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
                        label = { Text("Kompres") }
                    )
                    AssistChip(
                        onClick = {
                            selectedPaths = filtered.map { it.absolutePath }.toSet()
                        },
                        leadingIcon = { Icon(Icons.Default.SelectAll, null, Modifier.size(18.dp)) },
                        label = { Text("Pilih Semua") }
                    )
                }
            }

            if (filtered.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = "Folder kosong",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(bottom = 88.dp, start = 12.dp, end = 12.dp, top = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(filtered, key = { it.absolutePath }) { file ->
                        val isSelected = file.absolutePath in selectedPaths
                        FileRowCard(
                            file = file,
                            selected = isSelected,
                            onClick = {
                                if (isMultiSelect) {
                                    selectedPaths = if (isSelected) {
                                        selectedPaths - file.absolutePath
                                    } else {
                                        selectedPaths + file.absolutePath
                                    }
                                } else {
                                    when {
                                        file.isDirectory -> onNavigateDir(file)
                                        ArchiveFormat.isArchiveFile(file.name) -> onOpenArchive(file)
                                        else -> onOpenRegularFile(file)
                                    }
                                }
                            },
                            onLongClick = {
                                selectedPaths = selectedPaths + file.absolutePath
                            }
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileRowCard(
    file: File,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val icon: ImageVector = when {
        file.isDirectory -> Icons.Default.Folder
        ArchiveFormat.isArchiveFile(file.name) -> Icons.Default.FolderZip
        file.extension.lowercase(Locale.ROOT) in setOf("jpg", "jpeg", "png", "webp", "gif", "heic") -> Icons.Default.Image
        file.extension.lowercase(Locale.ROOT) in setOf("mp4", "mkv", "mov", "avi", "webm") -> Icons.Default.VideoFile
        file.extension.lowercase(Locale.ROOT) in setOf("mp3", "aac", "m4a", "flac", "ogg", "wav") -> Icons.Default.AudioFile
        else -> Icons.AutoMirrored.Filled.InsertDriveFile
    }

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
                color = if (selected) MaterialTheme.colorScheme.primary
                else if (file.isDirectory) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.size(42.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (selected) Icons.Default.CheckCircle else icon,
                        contentDescription = null,
                        tint = if (selected) MaterialTheme.colorScheme.onPrimary
                        else if (file.isDirectory) MaterialTheme.colorScheme.onPrimaryContainer
                        else MaterialTheme.colorScheme.onSecondaryContainer
                    )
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
        }
    }
}
