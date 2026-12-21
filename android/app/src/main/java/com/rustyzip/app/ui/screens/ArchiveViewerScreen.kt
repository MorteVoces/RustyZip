package com.rustyzip.app.ui.screens

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.automirrored.filled.NoteAdd
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.InstallMobile
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import com.rustyzip.app.core.ApkInstaller
import com.rustyzip.app.core.AppArchiveJobRunner
import com.rustyzip.app.core.ArchiveEngine
import com.rustyzip.app.core.ArchiveEntry
import com.rustyzip.app.core.ArchiveFormat
import com.rustyzip.app.core.ArchiveInfo
import com.rustyzip.app.core.ArchiveJobRunner
import com.rustyzip.app.core.ArchiveJobState
import com.rustyzip.app.core.CacheManager
import com.rustyzip.app.core.ExternalLauncher
import com.rustyzip.app.core.Formatters
import com.rustyzip.app.core.JniArchiveEngine
import com.rustyzip.app.core.NativeEngine
import com.rustyzip.app.core.StorageModule
import com.rustyzip.app.ui.components.ConfirmDeleteDialog
import com.rustyzip.app.ui.components.ExtractConfig
import com.rustyzip.app.ui.components.ExtractOptionsDialog
import com.rustyzip.app.ui.components.PasswordDialog
import com.rustyzip.app.ui.components.ProgressDialog
import com.rustyzip.app.ui.components.RenameDialog
import kotlinx.coroutines.launch
import java.io.File

enum class ArchiveViewerSortBy {
    NAME,
    SIZE
}

data class VirtualNode(
    val name: String,
    val fullPath: String,
    val isDir: Boolean,
    val entry: ArchiveEntry? = null,
    val childCount: Int = 0
)

object ArchiveEntryTreeHelper {
    fun stepUpSubPath(currentSubPath: String): String {
        val trimmed = currentSubPath.trimEnd('/')
        if (trimmed.isEmpty()) return ""
        val lastSlash = trimmed.lastIndexOf('/')
        return if (lastSlash >= 0) trimmed.substring(0, lastSlash + 1) else ""
    }

    fun buildVisibleNodes(
        entries: List<ArchiveEntry>,
        currentSubPath: String,
        flatView: Boolean = false,
        searchQuery: String = "",
        sortBy: ArchiveViewerSortBy = ArchiveViewerSortBy.NAME
    ): List<VirtualNode> {
        val q = searchQuery.trim().lowercase()
        val effectiveFlat = flatView || q.isNotEmpty()
        if (effectiveFlat) {
            val matchedFiles = entries
                .filter { !it.isDir }
                .filter { entry ->
                    q.isEmpty() ||
                        entry.name.lowercase().contains(q) ||
                        entry.path.lowercase().contains(q)
                }
                .map { entry ->
                    VirtualNode(
                        name = entry.name.ifEmpty { entry.path.substringAfterLast('/') },
                        fullPath = entry.path,
                        isDir = false,
                        entry = entry
                    )
                }
            return when (sortBy) {
                ArchiveViewerSortBy.NAME -> matchedFiles.sortedBy { it.name.lowercase() }
                ArchiveViewerSortBy.SIZE -> matchedFiles.sortedByDescending { it.entry?.size ?: 0L }
            }
        }

        val dirs = linkedMapOf<String, VirtualNode>()
        val dirChildCounts = mutableMapOf<String, Int>()
        val files = mutableListOf<VirtualNode>()

        for (entry in entries) {
            val clean = entry.path.trimEnd('/')
            if (clean.isEmpty()) continue
            if (currentSubPath.isNotEmpty() && !clean.startsWith(currentSubPath)) continue
            val remainder = if (currentSubPath.isEmpty()) clean else clean.removePrefix(currentSubPath)
            if (remainder.isEmpty()) continue

            val slashIdx = remainder.indexOf('/')
            if (slashIdx >= 0) {
                val dirName = remainder.substring(0, slashIdx)
                val fullDirPath = "$currentSubPath$dirName/"
                dirs.putIfAbsent(dirName, VirtualNode(dirName, fullDirPath, isDir = true))
                if (!entry.isDir) {
                    dirChildCounts[dirName] = (dirChildCounts[dirName] ?: 0) + 1
                }
            } else if (entry.isDir) {
                val fullDirPath = "$currentSubPath$remainder/"
                dirs.putIfAbsent(remainder, VirtualNode(remainder, fullDirPath, isDir = true, entry = entry))
            } else {
                files.add(VirtualNode(remainder, entry.path, isDir = false, entry = entry))
            }
        }

        val dirNodes = dirs.entries.map { (k, v) -> v.copy(childCount = dirChildCounts[k] ?: 0) }
        val sortedDirs = dirNodes.sortedBy { it.name.lowercase() }
        val sortedFiles = when (sortBy) {
            ArchiveViewerSortBy.NAME -> files.sortedBy { it.name.lowercase() }
            ArchiveViewerSortBy.SIZE -> files.sortedByDescending { it.entry?.size ?: 0L }
        }
        return sortedDirs + sortedFiles
    }

    fun expandSelectedPaths(
        selectedPaths: Set<String>,
        allEntries: List<ArchiveEntry>
    ): List<String> {
        val result = linkedSetOf<String>()
        for (sel in selectedPaths) {
            if (sel.endsWith("/")) {
                allEntries
                    .filter { !it.isDir && it.path.startsWith(sel) }
                    .forEach { result.add(it.path) }
            } else {
                result.add(sel)
            }
        }
        return result.toList()
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ArchiveViewerScreen(
    archiveFile: File,
    engine: ArchiveEngine = JniArchiveEngine,
    jobRunner: ArchiveJobRunner = AppArchiveJobRunner,
    onClose: () -> Unit,
    onExtracted: () -> Unit,
    onOpenDocument: ((DocumentSource) -> Unit)? = null
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val jobState by jobRunner.state.collectAsState()

    var isLoading by remember { mutableStateOf(true) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf<ArchiveInfo?>(null) }
    var allEntries by remember { mutableStateOf<List<ArchiveEntry>>(emptyList()) }
    var currentSubPath by remember { mutableStateOf("") }
    var flatView by remember { mutableStateOf(false) }
    var showSearch by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var sortBy by remember { mutableStateOf(ArchiveViewerSortBy.NAME) }
    var password by remember { mutableStateOf<String?>(null) }
    var showPasswordDialog by remember { mutableStateOf(false) }
    var pendingActionAfterPassword by remember { mutableStateOf<(() -> Unit)?>(null) }
    var selectedEntryPaths by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showExtractFolderPicker by remember { mutableStateOf(false) }
    var extractSelectedOnly by remember { mutableStateOf(false) }

    // In-app preview state
    var previewImageEntry by remember { mutableStateOf<ArchiveEntry?>(null) }
    var previewTextEntry by remember { mutableStateOf<ArchiveEntry?>(null) }
    var previewDocumentEntry by remember { mutableStateOf<ArchiveEntry?>(null) }

    // In-place ZIP & RZX editing state
    val isEditableArchive = remember(archiveFile.name) {
        archiveFile.extension.equals("zip", ignoreCase = true) ||
            archiveFile.extension.equals("rzx", ignoreCase = true)
    }
    val hasInstallableApk = remember(archiveFile.name, allEntries) {
        archiveFile.extension.equals("apk", ignoreCase = true) ||
            allEntries.any { !it.isDir && ApkInstaller.isApkEntryName(it.path) }
    }
    var pendingZipRenamePath by remember { mutableStateOf<String?>(null) }
    var showZipDeleteConfirm by remember { mutableStateOf(false) }

    var progressTitle by remember { mutableStateOf<String?>(null) }
    var progressCurrent by remember { mutableStateOf(0L) }
    var progressTotal by remember { mutableStateOf(0L) }
    var progressFile by remember { mutableStateOf("") }

    fun loadArchive(pw: String? = password) {
        scope.launch {
            isLoading = true
            errorMsg = null
            val res = engine.listArchive(archiveFile.absolutePath, pw)
            isLoading = false
            if (res.ok) {
                info = res.info
                allEntries = res.entries
            } else {
                val err = res.error ?: "Gagal membuka arsip"
                errorMsg = err
                if (err.contains("password", ignoreCase = true) ||
                    err.contains("encrypt", ignoreCase = true) ||
                    err.contains("dekripsi", ignoreCase = true)
                ) {
                    pendingActionAfterPassword = { loadArchive(password) }
                    showPasswordDialog = true
                }
            }
        }
    }

    LaunchedEffect(archiveFile.absolutePath) {
        loadArchive(null)
    }

    val addFilesToZipLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            scope.launch {
                progressTitle = context.getString(R.string.archive_adding_files)
                progressCurrent = 0
                progressTotal = 0
                progressFile = archiveFile.name
                val (stageDir, files) = CacheManager.resolveUrisForCompress(context, uris)
                val res = if (files.isNotEmpty()) {
                    engine.modifyZip(
                        archivePath = archiveFile.absolutePath,
                        addPaths = files.map { it.absolutePath },
                        password = password
                    )
                } else {
                    null
                }
                stageDir?.deleteRecursively()
                progressTitle = null
                if (res != null && res.ok) {
                    Toast.makeText(
                        context,
                        context.getString(R.string.zip_modified_success, res.modifiedCount),
                        Toast.LENGTH_SHORT
                    ).show()
                    loadArchive(password)
                    onExtracted()
                } else {
                    Toast.makeText(
                        context,
                        res?.error ?: context.getString(R.string.archive_modify_failed),
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    BackHandler {
        when {
            selectedEntryPaths.isNotEmpty() -> selectedEntryPaths = emptySet()
            showSearch -> {
                showSearch = false
                searchQuery = ""
            }
            !flatView && currentSubPath.isNotEmpty() -> {
                currentSubPath = ArchiveEntryTreeHelper.stepUpSubPath(currentSubPath)
            }
            else -> onClose()
        }
    }

    val visibleNodes = remember(allEntries, currentSubPath, flatView, searchQuery, sortBy) {
        ArchiveEntryTreeHelper.buildVisibleNodes(
            entries = allEntries,
            currentSubPath = currentSubPath,
            flatView = flatView,
            searchQuery = searchQuery,
            sortBy = sortBy
        )
    }

    fun openSingleEntryExternally(entry: ArchiveEntry, pw: String? = password) {
        if (entry.encrypted && pw.isNullOrEmpty()) {
            pendingActionAfterPassword = { openSingleEntryExternally(entry, password) }
            showPasswordDialog = true
            return
        }
        scope.launch {
            val previewDir = File(CacheManager.previewRoot(context), "${archiveFile.name.hashCode()}_${archiveFile.lastModified()}")
            val cachedCandidate = File(previewDir, entry.path.trimStart('/'))
            if (cachedCandidate.exists() && cachedCandidate.isFile && cachedCandidate.length() == entry.size && entry.size > 0) {
                CacheManager.touchAndEnforceLruLimit(context, cachedCandidate)
                ExternalLauncher.openFileExternally(context, cachedCandidate).onFailure {
                    Toast.makeText(context, "Tidak ada aplikasi untuk membuka ${cachedCandidate.name}", Toast.LENGTH_SHORT).show()
                }
                return@launch
            }

            progressTitle = "Menyiapkan File..."
            progressCurrent = 0
            progressTotal = 0
            progressFile = entry.name

            val res = engine.extractEntry(
                archivePath = archiveFile.absolutePath,
                entryPath = entry.path,
                destDir = previewDir.absolutePath,
                password = pw
            )
            progressTitle = null

            if (res.ok && res.extractedPath != null) {
                val extractedFile = File(res.extractedPath)
                CacheManager.touchAndEnforceLruLimit(context, extractedFile)
                ExternalLauncher.openFileExternally(context, extractedFile).onFailure {
                    Toast.makeText(context, "Tidak ada aplikasi untuk membuka ${extractedFile.name}", Toast.LENGTH_SHORT).show()
                }
            } else {
                val err = res.error ?: "Gagal mengekstrak file"
                if (err.contains("password", ignoreCase = true) ||
                    err.contains("encrypt", ignoreCase = true) ||
                    err.contains("dekripsi", ignoreCase = true)
                ) {
                    pendingActionAfterPassword = { openSingleEntryExternally(entry, password) }
                    showPasswordDialog = true
                } else {
                    Toast.makeText(context, err, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    fun handleEntryTap(entry: ArchiveEntry) {
        if (entry.encrypted && password.isNullOrEmpty()) {
            pendingActionAfterPassword = { handleEntryTap(entry) }
            showPasswordDialog = true
            return
        }
        when {
            PreviewHelper.isImageEntry(entry.name) -> previewImageEntry = entry
            NativeEngine.isSupportedDocumentName(entry.name) -> {
                val docSource = DocumentSource.ArchiveEntrySource(
                    archivePath = archiveFile.absolutePath,
                    entryPath = entry.path,
                    entryName = entry.name,
                    password = password
                )
                if (onOpenDocument != null) {
                    onOpenDocument(docSource)
                } else {
                    previewDocumentEntry = entry
                }
            }
            PreviewHelper.isTextEntry(entry.name) -> previewTextEntry = entry
            else -> openSingleEntryExternally(entry)
        }
    }

    fun runExtract(cfg: ExtractConfig, onlySelected: Boolean) {
        scope.launch {
            val targetDir = if (onlySelected) {
                File(cfg.destDir, ArchiveFormat.stripArchiveExtension(archiveFile.name))
            } else if (cfg.smartExtract) {
                StorageModule.smartExtractTargetDir(archiveFile, allEntries, cfg.destDir)
            } else {
                File(cfg.destDir, ArchiveFormat.stripArchiveExtension(archiveFile.name))
            }

            if (onlySelected) {
                val targets = ArchiveEntryTreeHelper.expandSelectedPaths(selectedEntryPaths, allEntries)
                if (targets.isEmpty()) {
                    selectedEntryPaths = emptySet()
                    return@launch
                }
                progressTitle = context.getString(R.string.archive_extracting_selected)
                progressCurrent = 0
                progressTotal = 0
                progressFile = "${targets.size} file"
                val res = engine.extractSelected(
                    archivePath = archiveFile.absolutePath,
                    entryPaths = targets,
                    destDir = targetDir.absolutePath,
                    password = password,
                    overwrite = cfg.overwrite
                )
                progressTitle = null
                selectedEntryPaths = emptySet()
                if (res.ok) {
                    Toast.makeText(
                        context,
                        context.getString(R.string.archive_extracted_selected_ok, res.count, targetDir.name),
                        Toast.LENGTH_LONG
                    ).show()
                    onExtracted()
                } else {
                    val err = res.error ?: "Gagal ekstrak"
                    if (err.contains("password", ignoreCase = true) ||
                        err.contains("encrypt", ignoreCase = true) ||
                        err.contains("dekripsi", ignoreCase = true)
                    ) {
                        pendingActionAfterPassword = { runExtract(cfg, true) }
                        showPasswordDialog = true
                    } else {
                        Toast.makeText(context, err, Toast.LENGTH_LONG).show()
                    }
                }
            } else {
                val res = jobRunner.runExtractAllPro(
                    context = context,
                    title = "Mengekstrak ${archiveFile.name}",
                    archivePath = archiveFile.absolutePath,
                    destDir = targetDir.absolutePath,
                    password = password,
                    autoHeal = cfg.autoHeal,
                    overwrite = cfg.overwrite
                )
                jobRunner.clearState()
                if (res.ok) {
                    val healSuffix = if (res.healed) " (${res.healMessage ?: "Auto-Heal ✓"})" else ""
                    Toast.makeText(
                        context,
                        "Berhasil mengekstrak ${res.extractedCount} file ke ${targetDir.name}$healSuffix",
                        Toast.LENGTH_LONG
                    ).show()
                    onExtracted()
                } else if (res.cancelled) {
                    Toast.makeText(context, "Ekstraksi dibatalkan", Toast.LENGTH_SHORT).show()
                } else {
                    val err = res.error ?: "Gagal mengekstrak"
                    if (err.contains("password", ignoreCase = true) ||
                        err.contains("encrypt", ignoreCase = true) ||
                        err.contains("dekripsi", ignoreCase = true)
                    ) {
                        pendingActionAfterPassword = { runExtract(cfg, false) }
                        showPasswordDialog = true
                    } else {
                        Toast.makeText(context, err, Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    val isMultiSelect = selectedEntryPaths.isNotEmpty()
    val singleSelectedFile = remember(selectedEntryPaths) {
        if (selectedEntryPaths.size == 1) {
            selectedEntryPaths.first().takeUnless { it.endsWith("/") }
        } else {
            null
        }
    }

    Scaffold(
        topBar = {
            if (isMultiSelect) {
                TopAppBar(
                    title = { Text(stringResource(R.string.selected_count, selectedEntryPaths.size)) },
                    navigationIcon = {
                        IconButton(onClick = { selectedEntryPaths = emptySet() }) {
                            Icon(Icons.Default.Close, contentDescription = stringResource(R.string.action_cancel))
                        }
                    },
                    actions = {
                        IconButton(onClick = {
                            val allVisibleKeys = visibleNodes.map { it.fullPath }.toSet()
                            selectedEntryPaths = if (selectedEntryPaths.containsAll(allVisibleKeys) && allVisibleKeys.isNotEmpty()) {
                                emptySet()
                            } else {
                                allVisibleKeys
                            }
                        }) {
                            Icon(Icons.Default.SelectAll, contentDescription = stringResource(R.string.action_select_all))
                        }
                        if (isEditableArchive && singleSelectedFile != null) {
                            IconButton(onClick = { pendingZipRenamePath = singleSelectedFile }) {
                                Icon(
                                    Icons.Default.DriveFileRenameOutline,
                                    contentDescription = stringResource(R.string.action_rename)
                                )
                            }
                        }
                        if (isEditableArchive) {
                            IconButton(onClick = { showZipDeleteConfirm = true }) {
                                Icon(
                                    Icons.Default.Delete,
                                    contentDescription = stringResource(R.string.action_delete)
                                )
                            }
                        }
                        IconButton(onClick = {
                            scope.launch {
                                val previewDir = File(
                                    CacheManager.previewRoot(context),
                                    "${archiveFile.name.hashCode()}_${archiveFile.lastModified()}"
                                )
                                val targets = ArchiveEntryTreeHelper.expandSelectedPaths(selectedEntryPaths, allEntries)
                                progressTitle = "Menyiapkan File untuk Dibagikan..."
                                progressCurrent = 0
                                progressTotal = 0
                                progressFile = "${targets.size} file"
                                val res = engine.extractSelected(
                                    archivePath = archiveFile.absolutePath,
                                    entryPaths = targets,
                                    destDir = previewDir.absolutePath,
                                    password = password,
                                    overwrite = true
                                )
                                progressTitle = null
                                selectedEntryPaths = emptySet()
                                val extracted = res.extractedPaths.map(::File).filter { it.exists() && it.isFile }
                                extracted.forEach { CacheManager.touchAndEnforceLruLimit(context, it) }
                                if (extracted.isNotEmpty()) {
                                    ExternalLauncher.shareFiles(context, extracted).onFailure {
                                        Toast.makeText(context, it.message ?: "Gagal membagikan file", Toast.LENGTH_SHORT).show()
                                    }
                                } else {
                                    Toast.makeText(context, "Gagal menyiapkan file untuk dibagikan", Toast.LENGTH_SHORT).show()
                                }
                            }
                        }) {
                            Icon(
                                Icons.Default.Share,
                                contentDescription = stringResource(R.string.action_share)
                            )
                        }
                    }
                )
            } else {
                TopAppBar(
                    title = {
                        Column {
                            Text(
                                text = archiveFile.name,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                fontWeight = FontWeight.Bold
                            )
                            info?.let {
                                Text(
                                    text = "${it.format} • ${it.fileCount} file • ${Formatters.formatSize(it.totalSize)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = {
                            if (!flatView && currentSubPath.isNotEmpty()) {
                                currentSubPath = ArchiveEntryTreeHelper.stepUpSubPath(currentSubPath)
                            } else {
                                onClose()
                            }
                        }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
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
                        if (isEditableArchive) {
                            IconButton(onClick = { addFilesToZipLauncher.launch(arrayOf("*/*")) }) {
                                Icon(
                                    Icons.AutoMirrored.Filled.NoteAdd,
                                    contentDescription = stringResource(R.string.zip_add_files)
                                )
                            }
                        }
                        IconButton(onClick = {
                            val parts = StorageModule.expandSplitPartsForShare(listOf(archiveFile))
                            ExternalLauncher.shareFiles(context, parts).onFailure {
                                Toast.makeText(context, it.message ?: "Gagal membagikan arsip", Toast.LENGTH_SHORT).show()
                            }
                        }) {
                            Icon(
                                Icons.Default.Share,
                                contentDescription = stringResource(R.string.action_share)
                            )
                        }
                        IconButton(onClick = {
                            scope.launch {
                                progressTitle = "Menguji Integritas Arsip..."
                                progressTotal = 0
                                progressFile = archiveFile.name
                                val res = engine.testArchive(archiveFile.absolutePath, password)
                                progressTitle = null
                                if (res.ok && res.valid) {
                                    Toast.makeText(
                                        context,
                                        "Arsip valid! (${res.checkedFiles} file diperiksa)",
                                        Toast.LENGTH_LONG
                                    ).show()
                                } else {
                                    Toast.makeText(
                                        context,
                                        "Uji integritas gagal: ${res.error}",
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                            }
                        }) {
                            Icon(Icons.Default.Verified, contentDescription = stringResource(R.string.action_verify))
                        }
                        if (info?.encrypted == true) {
                            IconButton(onClick = { showPasswordDialog = true }) {
                                Icon(Icons.Default.Lock, contentDescription = stringResource(R.string.action_password))
                            }
                        }
                    }
                )
            }
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = {
                    extractSelectedOnly = selectedEntryPaths.isNotEmpty()
                    showExtractFolderPicker = true
                },
                icon = { Icon(Icons.Default.Unarchive, contentDescription = null) },
                text = {
                    Text(
                        if (selectedEntryPaths.isNotEmpty()) {
                            stringResource(R.string.action_extract_count, selectedEntryPaths.size)
                        } else {
                            stringResource(R.string.action_extract_all)
                        }
                    )
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            // In-archive search bar
            if (showSearch) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text(stringResource(R.string.archive_search_hint)) },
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
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }

            // Virtual path breadcrumb + Sort & Folder/Flat View toggles
            val segments = remember(currentSubPath) {
                currentSubPath.trimEnd('/').split('/').filter { it.isNotEmpty() }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (flatView || searchQuery.isNotBlank()) {
                        Text(
                            text = if (searchQuery.isNotBlank()) {
                                stringResource(R.string.archive_search_count, visibleNodes.size)
                            } else {
                                stringResource(R.string.archive_flat_view_count, visibleNodes.size)
                            },
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
                        )
                    } else {
                        Text(
                            text = archiveFile.name,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (segments.isEmpty()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = if (segments.isEmpty()) FontWeight.Bold else FontWeight.Normal,
                            maxLines = 1,
                            modifier = Modifier
                                .clickable { currentSubPath = "" }
                                .padding(horizontal = 6.dp, vertical = 4.dp)
                        )
                        var built = ""
                        segments.forEachIndexed { idx, seg ->
                            built += "$seg/"
                            val targetPrefix = built
                            Icon(
                                Icons.Default.ChevronRight,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = seg,
                                style = MaterialTheme.typography.labelLarge,
                                color = if (idx == segments.lastIndex) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                fontWeight = if (idx == segments.lastIndex) FontWeight.Bold else FontWeight.Normal,
                                modifier = Modifier
                                    .clickable { currentSubPath = targetPrefix }
                                    .padding(horizontal = 6.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
                // Compact Sort toggle (Name / Size)
                AssistChip(
                    onClick = {
                        sortBy = if (sortBy == ArchiveViewerSortBy.NAME) {
                            ArchiveViewerSortBy.SIZE
                        } else {
                            ArchiveViewerSortBy.NAME
                        }
                    },
                    leadingIcon = {
                        Icon(
                            Icons.AutoMirrored.Filled.Sort,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = {
                        Text(
                            text = stringResource(
                                if (sortBy == ArchiveViewerSortBy.NAME) R.string.archive_sort_name
                                else R.string.archive_sort_size
                            ),
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                )
                Spacer(Modifier.width(4.dp))
                // Compact Folder View / Flat View toggle
                IconButton(
                    onClick = { flatView = !flatView },
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = if (flatView) Icons.Default.AccountTree else Icons.AutoMirrored.Filled.FormatListBulleted,
                        contentDescription = stringResource(
                            if (flatView) R.string.archive_view_folders else R.string.archive_view_flat
                        ),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            HorizontalDivider()

            // Selection action bar when multi-selecting inside archive
            if (isMultiSelect) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AssistChip(
                        onClick = {
                            val allVisibleKeys = visibleNodes.map { it.fullPath }.toSet()
                            selectedEntryPaths = if (selectedEntryPaths.containsAll(allVisibleKeys) && allVisibleKeys.isNotEmpty()) {
                                emptySet()
                            } else {
                                allVisibleKeys
                            }
                        },
                        leadingIcon = { Icon(Icons.Default.SelectAll, null, Modifier.size(18.dp)) },
                        label = { Text(stringResource(R.string.action_select_all)) }
                    )
                    AssistChip(
                        onClick = {
                            extractSelectedOnly = true
                            showExtractFolderPicker = true
                        },
                        leadingIcon = { Icon(Icons.Default.Unarchive, null, Modifier.size(18.dp)) },
                        label = { Text(stringResource(R.string.archive_extract_selected)) }
                    )
                    if (isEditableArchive) {
                        AssistChip(
                            onClick = { showZipDeleteConfirm = true },
                            leadingIcon = {
                                Icon(
                                    Icons.Default.Delete,
                                    null,
                                    Modifier.size(18.dp),
                                    tint = MaterialTheme.colorScheme.error
                                )
                            },
                            label = {
                                Text(
                                    stringResource(R.string.archive_delete_selected),
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        )
                    }
                }
            }

            if (!isLoading && hasInstallableApk) {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.InstallMobile,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(28.dp)
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.apk_install_banner_title),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Text(
                                text = stringResource(R.string.apk_install_banner_sub),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Button(
                            onClick = {
                                if (!ApkInstaller.canInstallPackages(context)) {
                                    Toast.makeText(
                                        context,
                                        context.getString(R.string.apk_install_permission_needed),
                                        Toast.LENGTH_LONG
                                    ).show()
                                    ApkInstaller.openInstallPermissionSettings(context)
                                    return@Button
                                }
                                scope.launch {
                                    progressTitle = context.getString(R.string.apk_install_preparing)
                                    progressCurrent = 0
                                    progressTotal = 0
                                    progressFile = archiveFile.name
                                    val result = ApkInstaller.installFromArchive(
                                        context = context,
                                        archiveFile = archiveFile,
                                        engine = engine,
                                        password = password,
                                        onProgress = { msg -> progressFile = msg }
                                    )
                                    progressTitle = null
                                    result.onFailure { err ->
                                        val msg = err.message ?: "Error"
                                        if (msg.contains("password", ignoreCase = true) ||
                                            msg.contains("encrypt", ignoreCase = true) ||
                                            msg.contains("dekripsi", ignoreCase = true)
                                        ) {
                                            showPasswordDialog = true
                                        } else {
                                            Toast.makeText(
                                                context,
                                                context.getString(R.string.apk_install_failed, msg),
                                                Toast.LENGTH_LONG
                                            ).show()
                                        }
                                    }
                                }
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Default.InstallMobile,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.apk_install_action))
                        }
                    }
                }
            }

            when {
                isLoading -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator()
                            Spacer(Modifier.height(12.dp))
                            Text(stringResource(R.string.reading_archive))
                        }
                    }
                }
                errorMsg != null -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.padding(24.dp)
                        ) {
                            Text(
                                text = errorMsg ?: "Gagal membaca arsip",
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Spacer(Modifier.height(12.dp))
                            AssistChip(
                                onClick = {
                                    pendingActionAfterPassword = { loadArchive(password) }
                                    showPasswordDialog = true
                                },
                                leadingIcon = { Icon(Icons.Default.Lock, null, Modifier.size(18.dp)) },
                                label = { Text(stringResource(R.string.action_enter_password)) }
                            )
                        }
                    }
                }
                visibleNodes.isEmpty() -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(stringResource(R.string.empty_archive), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                else -> {
                    LazyColumn(
                        contentPadding = PaddingValues(bottom = 88.dp, start = 12.dp, end = 12.dp, top = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(visibleNodes, key = { it.fullPath }) { node ->
                            val isSelected = node.fullPath in selectedEntryPaths
                            Card(
                                colors = CardDefaults.cardColors(
                                    containerColor = if (isSelected) {
                                        MaterialTheme.colorScheme.primaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerLow
                                    }
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .combinedClickable(
                                        onClick = {
                                            if (selectedEntryPaths.isNotEmpty()) {
                                                selectedEntryPaths = if (isSelected) {
                                                    selectedEntryPaths - node.fullPath
                                                } else {
                                                    selectedEntryPaths + node.fullPath
                                                }
                                            } else if (node.isDir) {
                                                currentSubPath = node.fullPath
                                            } else {
                                                node.entry?.let { handleEntryTap(it) }
                                            }
                                        },
                                        onLongClick = {
                                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                            selectedEntryPaths = if (isSelected) {
                                                selectedEntryPaths - node.fullPath
                                            } else {
                                                selectedEntryPaths + node.fullPath
                                            }
                                        }
                                    )
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Surface(
                                        color = if (isSelected) MaterialTheme.colorScheme.primary
                                        else if (node.isDir) MaterialTheme.colorScheme.primaryContainer
                                        else MaterialTheme.colorScheme.secondaryContainer,
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.size(40.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = when {
                                                    isSelected -> Icons.Default.CheckCircle
                                                    node.isDir -> Icons.Default.Folder
                                                    else -> Icons.AutoMirrored.Filled.InsertDriveFile
                                                },
                                                contentDescription = null,
                                                tint = if (isSelected) MaterialTheme.colorScheme.onPrimary
                                                else MaterialTheme.colorScheme.onSecondaryContainer
                                            )
                                        }
                                    }
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = node.name,
                                            style = MaterialTheme.typography.bodyLarge,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (node.isDir) {
                                            Text(
                                                text = stringResource(R.string.details_items_count, node.childCount),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        } else if (node.entry != null) {
                                            val subPathHint = if (flatView || searchQuery.isNotBlank()) {
                                                val parent = node.entry.path.substringBeforeLast('/', "")
                                                if (parent.isNotEmpty()) "$parent • " else ""
                                            } else {
                                                ""
                                            }
                                            Text(
                                                text = "${subPathHint}${Formatters.formatSize(node.entry.size)}",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    if (node.entry?.encrypted == true) {
                                        Icon(
                                            Icons.Default.Lock,
                                            contentDescription = "Terenkripsi",
                                            modifier = Modifier.size(18.dp),
                                            tint = MaterialTheme.colorScheme.primary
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

    if (showPasswordDialog) {
        PasswordDialog(
            suggestedLabel = archiveFile.nameWithoutExtension,
            onDismiss = {
                showPasswordDialog = false
                pendingActionAfterPassword = null
            },
            onConfirm = { pw ->
                password = pw
                showPasswordDialog = false
                val action = pendingActionAfterPassword
                pendingActionAfterPassword = null
                if (action != null) action() else loadArchive(pw)
            }
        )
    }

    if (showExtractFolderPicker) {
        val defaultDest = archiveFile.parentFile ?: StorageModule.storageRoot
        ExtractOptionsDialog(
            title = "Ekstrak ke Folder",
            initialDir = defaultDest,
            confirmLabel = stringResource(R.string.action_extract),
            onDismiss = { showExtractFolderPicker = false },
            onConfirm = { cfg ->
                showExtractFolderPicker = false
                val neededBytes = info?.totalSize ?: archiveFile.length()
                if (!StorageModule.hasEnoughFreeSpace(cfg.destDir, neededBytes)) {
                    Toast.makeText(
                        context,
                        "Ruang penyimpanan tidak cukup untuk mengekstrak (${Formatters.formatSize(neededBytes)} dibutuhkan)",
                        Toast.LENGTH_LONG
                    ).show()
                    return@ExtractOptionsDialog
                }
                runExtract(cfg, extractSelectedOnly)
            }
        )
    }

    // In-App Swipe Image Gallery Preview
    previewImageEntry?.let { activeImg ->
        val folderImages = remember(visibleNodes) {
            visibleNodes.mapNotNull { it.entry }.filter { !it.isDir && PreviewHelper.isImageEntry(it.name) }
        }
        val startIdx = folderImages.indexOfFirst { it.path == activeImg.path }.coerceAtLeast(0)
        if (folderImages.isNotEmpty()) {
            InAppImageGalleryDialog(
                archiveFile = archiveFile,
                imageEntries = folderImages,
                initialIndex = startIdx,
                password = password,
                engine = engine,
                onDismiss = { previewImageEntry = null }
            )
        }
    }

    // In-App Text / Code / JSON / Log Preview
    previewTextEntry?.let { activeText ->
        InAppTextPreviewDialog(
            archiveFile = archiveFile,
            entry = activeText,
            password = password,
            engine = engine,
            onOpenExternal = { openSingleEntryExternally(activeText) },
            onDismiss = { previewTextEntry = null }
        )
    }

    // Fallback In-App Document Reader dialog when caller does not host top-level overlay
    previewDocumentEntry?.let { activeDoc ->
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { previewDocumentEntry = null },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
        ) {
            DocumentReaderScreen(
                source = DocumentSource.ArchiveEntrySource(
                    archivePath = archiveFile.absolutePath,
                    entryPath = activeDoc.path,
                    entryName = activeDoc.name,
                    password = password
                ),
                onClose = { previewDocumentEntry = null },
                onOpenExternally = { file ->
                    ExternalLauncher.openFileExternally(context, file).onFailure {
                        Toast.makeText(context, "Tidak ada aplikasi untuk membuka ${file.name}", Toast.LENGTH_SHORT).show()
                    }
                }
            )
        }
    }

    // In-Place ZIP / RZX Entry Rename Dialog
    pendingZipRenamePath?.let { oldPath ->
        val currentName = oldPath.substringAfterLast('/')
        val dirPrefix = oldPath.substringBeforeLast('/', "")
        RenameDialog(
            currentName = currentName,
            onDismiss = { pendingZipRenamePath = null },
            onConfirm = { newName ->
                pendingZipRenamePath = null
                val newPath = if (dirPrefix.isEmpty()) newName else "$dirPrefix/$newName"
                scope.launch {
                    progressTitle = context.getString(R.string.archive_renaming_entry)
                    progressTotal = 0
                    progressFile = newName
                    val res = engine.modifyZip(
                        archivePath = archiveFile.absolutePath,
                        renameMap = mapOf(oldPath to newPath),
                        password = password
                    )
                    progressTitle = null
                    selectedEntryPaths = emptySet()
                    if (res.ok) {
                        Toast.makeText(
                            context,
                            context.getString(R.string.zip_modified_success, res.modifiedCount),
                            Toast.LENGTH_SHORT
                        ).show()
                        loadArchive(password)
                        onExtracted()
                    } else {
                        Toast.makeText(context, res.error ?: "Gagal mengubah nama", Toast.LENGTH_LONG).show()
                    }
                }
            }
        )
    }

    // In-Place ZIP / RZX Entry Delete Confirmation
    if (showZipDeleteConfirm && selectedEntryPaths.isNotEmpty()) {
        val expandedDeleteTargets = remember(selectedEntryPaths, allEntries) {
            ArchiveEntryTreeHelper.expandSelectedPaths(selectedEntryPaths, allEntries)
        }
        ConfirmDeleteDialog(
            itemCount = expandedDeleteTargets.size.coerceAtLeast(selectedEntryPaths.size),
            onDismiss = { showZipDeleteConfirm = false },
            onConfirm = {
                val toDelete = expandedDeleteTargets
                showZipDeleteConfirm = false
                if (toDelete.isEmpty()) {
                    selectedEntryPaths = emptySet()
                    return@ConfirmDeleteDialog
                }
                scope.launch {
                    progressTitle = context.getString(R.string.archive_deleting_entries)
                    progressTotal = 0
                    progressFile = "${toDelete.size} item"
                    val res = engine.modifyZip(
                        archivePath = archiveFile.absolutePath,
                        deleteEntries = toDelete,
                        password = password
                    )
                    progressTitle = null
                    selectedEntryPaths = emptySet()
                    if (res.ok) {
                        Toast.makeText(
                            context,
                            context.getString(R.string.zip_modified_success, res.modifiedCount),
                            Toast.LENGTH_SHORT
                        ).show()
                        loadArchive(password)
                        onExtracted()
                    } else {
                        Toast.makeText(context, res.error ?: "Gagal menghapus entri", Toast.LENGTH_LONG).show()
                    }
                }
            }
        )
    }

    val runningJob = jobState as? ArchiveJobState.Running
    if (runningJob != null && !runningJob.minimized) {
        ProgressDialog(
            title = runningJob.title,
            current = runningJob.current,
            total = runningJob.total,
            currentFile = runningJob.currentFile,
            onCancel = { jobRunner.cancelCurrentJob() },
            onBackground = { jobRunner.minimizeToBackground() }
        )
    } else if (runningJob == null) {
        progressTitle?.let { title ->
            ProgressDialog(
                title = title,
                current = progressCurrent,
                total = progressTotal,
                currentFile = progressFile
            )
        }
    }
}
