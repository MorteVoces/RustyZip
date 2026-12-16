package com.rpr.rustyphonerar

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.FragmentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Home
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.rpr.rustyphonerar.R
import com.rpr.rustyphonerar.ui.theme.AppThemeOption
import com.rpr.rustyphonerar.core.AppArchiveJobRunner
import com.rpr.rustyphonerar.core.ArchiveFormat
import com.rpr.rustyphonerar.core.ArchiveJobState
import com.rpr.rustyphonerar.core.BiometricAuthHelper
import com.rpr.rustyphonerar.core.CacheManager
import com.rpr.rustyphonerar.core.ExternalLauncher
import com.rpr.rustyphonerar.core.Formatters
import com.rpr.rustyphonerar.core.JniArchiveEngine
import com.rpr.rustyphonerar.core.RprPrefs
import com.rpr.rustyphonerar.core.StorageModule
import com.rpr.rustyphonerar.ui.components.CompressBottomSheet
import com.rpr.rustyphonerar.ui.components.ConfirmDeleteDialog
import com.rpr.rustyphonerar.ui.components.DuplicateArchivesDialog
import com.rpr.rustyphonerar.ui.components.ExtractOptionsDialog
import com.rpr.rustyphonerar.ui.components.FolderPickerDialog
import com.rpr.rustyphonerar.ui.components.JobResultSummaryDialog
import com.rpr.rustyphonerar.ui.components.MiniProgressBanner
import com.rpr.rustyphonerar.ui.components.NewFolderDialog
import com.rpr.rustyphonerar.ui.components.PasswordVaultDialog
import com.rpr.rustyphonerar.ui.components.ProgressDialog
import com.rpr.rustyphonerar.ui.components.RenameDialog
import com.rpr.rustyphonerar.ui.components.SettingsDialog
import com.rpr.rustyphonerar.ui.screens.ArchiveViewerScreen
import com.rpr.rustyphonerar.ui.screens.ArchivesTab
import com.rpr.rustyphonerar.ui.screens.FileManagerTab
import com.rpr.rustyphonerar.ui.screens.HomeTab
import com.rpr.rustyphonerar.ui.screens.PermissionScreen
import com.rpr.rustyphonerar.ui.theme.RustyPhoneRarTheme
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : FragmentActivity() {

    private var hasStoragePermission by mutableStateOf(false)
    private var openedArchiveFile by mutableStateOf<File?>(null)
    private var pendingGalleryStage by mutableStateOf<Pair<File?, List<File>>?>(null)
    private var currentTheme by mutableStateOf(AppThemeOption.RUSTY_COPPER)

    private val legacyPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        hasStoragePermission = checkStoragePermission()
    }

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {}

    private val photoPickerLauncher = registerForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(100)
    ) { uris ->
        if (uris.isNotEmpty()) {
            lifecycleScope.launch {
                val staged = CacheManager.resolveUrisForCompress(this@MainActivity, uris)
                if (staged.second.isNotEmpty()) {
                    pendingGalleryStage = staged
                } else {
                    Toast.makeText(this@MainActivity, "Gagal membaca media terpilih", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        currentTheme = RprPrefs.getTheme(this)
        hasStoragePermission = checkStoragePermission()
        requestNotificationPermissionIfNeeded()
        handleIncomingIntent(intent)

        setContent {
            RustyPhoneRarTheme(themeOption = currentTheme) {
                MainAppContent()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        hasStoragePermission = checkStoragePermission()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        val extraPath = intent.getStringExtra("open_archive_path")
        if (!extraPath.isNullOrBlank()) {
            val f = File(extraPath)
            if (f.exists()) {
                openedArchiveFile = f
                return
            }
        }
        if (intent.action == Intent.ACTION_VIEW) {
            val uri: Uri = intent.data ?: return
            lifecycleScope.launch {
                val resolved = CacheManager.resolveArchiveUriToFile(this@MainActivity, uri)
                if (resolved != null) {
                    openedArchiveFile = resolved
                } else {
                    Toast.makeText(this@MainActivity, "Tidak dapat membuka arsip", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun checkStoragePermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            val readOk = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.READ_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
            val writeOk = if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.Q) {
                ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE
                ) == PackageManager.PERMISSION_GRANTED
            } else true
            readOk && writeOk
        }
    }

    private fun requestStoragePermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                    data = Uri.parse("package:$packageName")
                }
                startActivity(intent)
            } catch (_: Exception) {
                startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
        } else {
            val perms = mutableListOf(Manifest.permission.READ_EXTERNAL_STORAGE)
            if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.Q) {
                perms.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
            legacyPermissionLauncher.launch(perms.toTypedArray())
        }
    }

    @Composable
    private fun MainAppContent() {
        if (!hasStoragePermission && openedArchiveFile == null) {
            PermissionScreen(onRequestPermission = ::requestStoragePermission)
            return
        }

        val scope = rememberCoroutineScope()
        val jobState by AppArchiveJobRunner.state.collectAsState()

        var selectedTab by remember { mutableIntStateOf(0) }
        var archives by remember { mutableStateOf<List<File>>(emptyList()) }
        var storageStats by remember { mutableStateOf(StorageModule.getStorageStats()) }
        var isScanningArchives by remember { mutableStateOf(false) }
        var currentFileDir by remember { mutableStateOf(StorageModule.storageRoot) }
        var fileRefreshKey by remember { mutableIntStateOf(0) }

        // Dialog & Sheet states
        var pendingMoveFiles by remember { mutableStateOf<List<File>?>(null) }
        var pendingCopyFiles by remember { mutableStateOf<List<File>?>(null) }
        var pendingDeleteFiles by remember { mutableStateOf<List<File>?>(null) }
        var pendingRenameFile by remember { mutableStateOf<File?>(null) }
        var pendingNewFolderParent by remember { mutableStateOf<File?>(null) }
        var pendingCompressInputs by remember { mutableStateOf<Pair<List<File>, File>?>(null) }
        var pendingExtractArchives by remember { mutableStateOf<List<File>?>(null) }

        var showSettings by remember { mutableStateOf(false) }
        var showDefaultDirPicker by remember { mutableStateOf(false) }
        var showPasswordVault by remember { mutableStateOf(false) }
        var showDuplicateFinder by remember { mutableStateOf(false) }
        var cacheSizeBytes by remember { mutableStateOf(0L) }
        var defaultDestDir by remember { mutableStateOf(RprPrefs.getLastDestDir(this@MainActivity)) }

        fun refreshArchives() {
            scope.launch {
                isScanningArchives = true
                storageStats = StorageModule.getStorageStats()
                archives = StorageModule.scanAllArchives()
                isScanningArchives = false
            }
        }

        fun refreshAll() {
            fileRefreshKey++
            refreshArchives()
        }

        LaunchedEffect(hasStoragePermission) {
            if (hasStoragePermission) {
                refreshArchives()
            }
        }

        // Full-screen Archive Viewer overlay
        val activeArchive = openedArchiveFile
        if (activeArchive != null) {
            ArchiveViewerScreen(
                archiveFile = activeArchive,
                onClose = { openedArchiveFile = null },
                onExtracted = { refreshAll() }
            )
            return
        }

        Scaffold(
            bottomBar = {
                Column {
                    val bgJob = jobState as? ArchiveJobState.Running
                    if (bgJob != null && bgJob.minimized) {
                        MiniProgressBanner(
                            job = bgJob,
                            onRestore = { AppArchiveJobRunner.restoreDialog() },
                            onCancel = { AppArchiveJobRunner.cancelCurrentJob() }
                        )
                    }
                    NavigationBar {
                        NavigationBarItem(
                            selected = selectedTab == 0,
                            onClick = { selectedTab = 0 },
                            icon = { Icon(Icons.Default.Home, contentDescription = null) },
                            label = { Text(stringResource(R.string.tab_home)) }
                        )
                        NavigationBarItem(
                            selected = selectedTab == 1,
                            onClick = { selectedTab = 1 },
                            icon = { Icon(Icons.Default.FolderZip, contentDescription = null) },
                            label = { Text(stringResource(R.string.tab_archives)) }
                        )
                        NavigationBarItem(
                            selected = selectedTab == 2,
                            onClick = { selectedTab = 2 },
                            icon = { Icon(Icons.Default.Folder, contentDescription = null) },
                            label = { Text(stringResource(R.string.tab_files)) }
                        )
                    }
                }
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = innerPadding.calculateBottomPadding())
            ) {
                when (selectedTab) {
                    0 -> {
                        HomeTab(
                            storageStats = storageStats,
                            archives = archives,
                            onRefresh = ::refreshArchives,
                            onOpenSettings = {
                                scope.launch {
                                    cacheSizeBytes = CacheManager.getCacheSizeBytes(this@MainActivity)
                                    defaultDestDir = RprPrefs.getLastDestDir(this@MainActivity)
                                    showSettings = true
                                }
                            },
                            onZipFromGallery = {
                                photoPickerLauncher.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                                )
                            },
                            onGoToCompressFiles = { selectedTab = 2 },
                            onGoToAllArchives = { selectedTab = 1 },
                            onGoToFileManager = { selectedTab = 2 },
                            onOpenArchive = { openedArchiveFile = it },
                            onShareArchive = { file ->
                                val parts = StorageModule.expandSplitPartsForShare(listOf(file))
                                ExternalLauncher.shareFiles(this@MainActivity, parts).onFailure {
                                    Toast.makeText(
                                        this@MainActivity,
                                        it.message ?: "Gagal membagikan file",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        )
                    }
                    1 -> {
                        ArchivesTab(
                            archives = archives,
                            isLoading = isScanningArchives,
                            onRefresh = ::refreshArchives,
                            onOpenArchive = { openedArchiveFile = it },
                            onZipFromGallery = {
                                photoPickerLauncher.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                                )
                            },
                            onMoveSelected = { pendingMoveFiles = it },
                            onShareSelected = { files ->
                                val parts = StorageModule.expandSplitPartsForShare(files)
                                ExternalLauncher.shareFiles(this@MainActivity, parts).onFailure {
                                    Toast.makeText(
                                        this@MainActivity,
                                        it.message ?: "Gagal membagikan file",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            },
                            onExtractArchives = { pendingExtractArchives = it },
                            onDeleteSelected = { pendingDeleteFiles = it },
                            onOpenSettings = {
                                scope.launch {
                                    cacheSizeBytes = CacheManager.getCacheSizeBytes(this@MainActivity)
                                    defaultDestDir = RprPrefs.getLastDestDir(this@MainActivity)
                                    showSettings = true
                                }
                            }
                        )
                    }
                    else -> {
                        FileManagerTab(
                            currentDir = currentFileDir,
                            refreshKey = fileRefreshKey,
                            onNavigateDir = { currentFileDir = it },
                            onOpenArchive = { openedArchiveFile = it },
                            onOpenRegularFile = { file ->
                                ExternalLauncher.openFileExternally(this@MainActivity, file).onFailure {
                                    Toast.makeText(
                                        this@MainActivity,
                                        "Tidak ada aplikasi yang dapat membuka ${file.name}",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            },
                            onCompressSelected = { files, dir ->
                                pendingCompressInputs = files to dir
                            },
                            onMoveSelected = { pendingMoveFiles = it },
                            onCopySelected = { pendingCopyFiles = it },
                            onShareSelected = { files ->
                                ExternalLauncher.shareFiles(this@MainActivity, files).onFailure {
                                    Toast.makeText(
                                        this@MainActivity,
                                        it.message ?: "Gagal membagikan file",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            },
                            onRenameFile = { pendingRenameFile = it },
                            onDeleteSelected = { pendingDeleteFiles = it },
                            onNewFolder = { pendingNewFolderParent = it }
                        )
                    }
                }
            }
        }

        // Move files to 1 folder (with Auto-Rename default + optional Overwrite toggle)
        pendingMoveFiles?.let { files ->
            FolderPickerDialog(
                title = "Pindah ${files.size} Item ke 1 Folder",
                initialDir = RprPrefs.getLastDestDir(this@MainActivity),
                confirmLabel = "Pindah ke Sini",
                showOverwriteToggle = true,
                onDismiss = { pendingMoveFiles = null },
                onConfirm = {},
                onConfirmWithOverwrite = { dest, overwrite ->
                    pendingMoveFiles = null
                    RprPrefs.setLastDestDir(this@MainActivity, dest)
                    scope.launch {
                        val res = StorageModule.moveFiles(files, dest, overwrite = overwrite)
                        val msg = buildString {
                            append("${res.moved} item dipindahkan ke ${dest.name}")
                            if (res.renamed > 0) append(" (${res.renamed} auto-rename)")
                            if (res.failed > 0) append(", ${res.failed} gagal")
                        }
                        Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                        refreshAll()
                    }
                }
            )
        }

        // Copy files
        pendingCopyFiles?.let { files ->
            FolderPickerDialog(
                title = "Salin ${files.size} Item ke Folder",
                initialDir = currentFileDir,
                confirmLabel = "Salin ke Sini",
                onDismiss = { pendingCopyFiles = null },
                onConfirm = { dest ->
                    pendingCopyFiles = null
                    scope.launch {
                        val res = StorageModule.copyFiles(files, dest)
                        val msg = if (res.failed > 0) {
                            "${res.copied} item disalin, ${res.failed} gagal"
                        } else {
                            "${res.copied} item disalin ke ${dest.name}"
                        }
                        Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                        refreshAll()
                    }
                }
            )
        }

        // Extract single or batch archives from ArchivesTab via ExtractOptionsDialog + ArchiveJobRunner
        pendingExtractArchives?.let { targetArchives ->
            val first = targetArchives.first()
            val dialogTitle = if (targetArchives.size == 1) {
                "Ekstrak ${first.name}"
            } else {
                stringResource(R.string.extract_batch_title, targetArchives.size)
            }
            ExtractOptionsDialog(
                title = dialogTitle,
                initialDir = first.parentFile ?: RprPrefs.getLastDestDir(this@MainActivity),
                confirmLabel = stringResource(R.string.action_extract),
                onDismiss = { pendingExtractArchives = null },
                onConfirm = { cfg ->
                    pendingExtractArchives = null
                    scope.launch {
                        if (targetArchives.size == 1) {
                            val targetDir = if (cfg.smartExtract) {
                                val listed = JniArchiveEngine.listArchive(first.absolutePath, null)
                                if (listed.ok) {
                                    StorageModule.smartExtractTargetDir(first, listed.entries, cfg.destDir)
                                } else {
                                    File(cfg.destDir, ArchiveFormat.stripArchiveExtension(first.name))
                                }
                            } else {
                                File(cfg.destDir, ArchiveFormat.stripArchiveExtension(first.name))
                            }
                            val res = AppArchiveJobRunner.runExtractAllPro(
                                context = this@MainActivity,
                                title = "Mengekstrak ${first.name}",
                                archivePath = first.absolutePath,
                                destDir = targetDir.absolutePath,
                                autoHeal = cfg.autoHeal,
                                overwrite = cfg.overwrite
                            )
                            when {
                                res.ok -> refreshAll()
                                res.cancelled -> {
                                    AppArchiveJobRunner.clearState()
                                    Toast.makeText(this@MainActivity, "Ekstraksi dibatalkan", Toast.LENGTH_SHORT).show()
                                }
                                else -> {
                                    AppArchiveJobRunner.clearState()
                                    Toast.makeText(
                                        this@MainActivity,
                                        res.error ?: "Gagal mengekstrak",
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                            }
                        } else {
                            val batchRes = AppArchiveJobRunner.runBatchExtract(
                                context = this@MainActivity,
                                archives = targetArchives,
                                destDir = cfg.destDir,
                                smartExtract = cfg.smartExtract,
                                autoHeal = cfg.autoHeal,
                                overwrite = cfg.overwrite
                            )
                            if (batchRes.cancelled) {
                                AppArchiveJobRunner.clearState()
                                Toast.makeText(this@MainActivity, "Batch ekstraksi dibatalkan", Toast.LENGTH_SHORT).show()
                            } else {
                                refreshAll()
                            }
                        }
                    }
                }
            )
        }

        // Delete confirmation
        pendingDeleteFiles?.let { files ->
            ConfirmDeleteDialog(
                itemCount = files.size,
                onDismiss = { pendingDeleteFiles = null },
                onConfirm = {
                    pendingDeleteFiles = null
                    scope.launch {
                        val deleted = StorageModule.deleteFiles(files)
                        Toast.makeText(this@MainActivity, "$deleted item dihapus", Toast.LENGTH_SHORT).show()
                        refreshAll()
                    }
                }
            )
        }

        // Rename dialog
        pendingRenameFile?.let { file ->
            RenameDialog(
                currentName = file.name,
                onDismiss = { pendingRenameFile = null },
                onConfirm = { newName ->
                    pendingRenameFile = null
                    val ok = StorageModule.renameFile(file, newName)
                    if (!ok) {
                        Toast.makeText(this@MainActivity, "Gagal mengubah nama", Toast.LENGTH_SHORT).show()
                    }
                    refreshAll()
                }
            )
        }

        // New folder dialog
        pendingNewFolderParent?.let { parent ->
            NewFolderDialog(
                onDismiss = { pendingNewFolderParent = null },
                onCreate = { name ->
                    pendingNewFolderParent = null
                    StorageModule.createFolder(parent, name)
                    refreshAll()
                }
            )
        }

        // Compress from FileManagerTab via ArchiveJobRunner
        pendingCompressInputs?.let { (files, _) ->
            val defaultName = if (files.size == 1) {
                files.first().nameWithoutExtension
            } else {
                "Arsip_${SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())}"
            }
            CompressBottomSheet(
                itemCount = files.size,
                defaultName = defaultName,
                defaultDestDir = RprPrefs.getLastDestDir(this@MainActivity),
                onDismiss = { pendingCompressInputs = null },
                onStartCompress = { cfg ->
                    pendingCompressInputs = null
                    RprPrefs.setLastDestDir(this@MainActivity, cfg.destDir)
                    scope.launch {
                        val targetParent = if (cfg.splitSizeBytes > 0L && cfg.autoSubfolderOnSplit) {
                            File(cfg.destDir, cfg.archiveName).apply { mkdirs() }
                        } else {
                            cfg.destDir
                        }
                        val outFile = StorageModule.uniqueTarget(targetParent, "${cfg.archiveName}.${cfg.format}")
                        val res = AppArchiveJobRunner.runCompressPro(
                            context = this@MainActivity,
                            title = "Mengompres (${cfg.format.uppercase()})...",
                            inputPaths = files.map { it.absolutePath },
                            outputPath = outFile.absolutePath,
                            format = cfg.format,
                            mode = cfg.mode,
                            password = cfg.password,
                            splitSizeBytes = cfg.splitSizeBytes,
                            recoveryPercent = cfg.recoveryPercent,
                            autoVerify = cfg.autoVerify,
                            deleteSourceAfterVerified = cfg.deleteSourceAfterVerified
                        )
                        when {
                            res.ok -> refreshAll()
                            res.cancelled -> {
                                AppArchiveJobRunner.clearState()
                                Toast.makeText(this@MainActivity, "Kompresi dibatalkan", Toast.LENGTH_SHORT).show()
                            }
                            else -> {
                                AppArchiveJobRunner.clearState()
                                Toast.makeText(
                                    this@MainActivity,
                                    res.error ?: "Gagal mengompres",
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                    }
                }
            )
        }

        // Compress from "Zip dari Galeri" Photo Picker via ArchiveJobRunner (Zero-Copy when possible)
        pendingGalleryStage?.let { (stageDir, stagedFiles) ->
            val defaultName = "Galeri_${SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())}"
            CompressBottomSheet(
                itemCount = stagedFiles.size,
                defaultName = defaultName,
                defaultDestDir = RprPrefs.getLastDestDir(this@MainActivity),
                onDismiss = {
                    pendingGalleryStage = null
                    stageDir?.deleteRecursively()
                },
                onStartCompress = { cfg ->
                    pendingGalleryStage = null
                    RprPrefs.setLastDestDir(this@MainActivity, cfg.destDir)
                    scope.launch {
                        val targetParent = if (cfg.splitSizeBytes > 0L && cfg.autoSubfolderOnSplit) {
                            File(cfg.destDir, cfg.archiveName).apply { mkdirs() }
                        } else {
                            cfg.destDir
                        }
                        val outFile = StorageModule.uniqueTarget(targetParent, "${cfg.archiveName}.${cfg.format}")
                        val res = AppArchiveJobRunner.runCompressPro(
                            context = this@MainActivity,
                            title = "Mengompres Media Galeri...",
                            inputPaths = stagedFiles.map { it.absolutePath },
                            outputPath = outFile.absolutePath,
                            format = cfg.format,
                            mode = cfg.mode,
                            password = cfg.password,
                            splitSizeBytes = cfg.splitSizeBytes,
                            recoveryPercent = cfg.recoveryPercent,
                            autoVerify = cfg.autoVerify,
                            deleteSourceAfterVerified = cfg.deleteSourceAfterVerified
                        )
                        stageDir?.deleteRecursively()
                        when {
                            res.ok -> refreshAll()
                            res.cancelled -> {
                                AppArchiveJobRunner.clearState()
                                Toast.makeText(this@MainActivity, "Kompresi dibatalkan", Toast.LENGTH_SHORT).show()
                            }
                            else -> {
                                AppArchiveJobRunner.clearState()
                                Toast.makeText(
                                    this@MainActivity,
                                    res.error ?: "Gagal mengompres media",
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                    }
                }
            )
        }

        // Settings dialog (5 Themes + Unified Cache + Default Output Folder + Advanced Pro Tools + About App)
        if (showSettings) {
            SettingsDialog(
                cacheSizeBytes = cacheSizeBytes,
                defaultDestDir = defaultDestDir,
                currentTheme = currentTheme,
                onSelectTheme = { chosen ->
                    currentTheme = chosen
                    RprPrefs.setTheme(this@MainActivity, chosen)
                },
                onClearCache = {
                    scope.launch {
                        val freed = CacheManager.clearAllCaches(this@MainActivity)
                        cacheSizeBytes = 0L
                        Toast.makeText(
                            this@MainActivity,
                            "Cache dibersihkan (${Formatters.formatSize(freed)})",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                },
                onChangeDefaultDir = {
                    showSettings = false
                    showDefaultDirPicker = true
                },
                onOpenPasswordVault = {
                    showSettings = false
                    BiometricAuthHelper.authenticateOrFallback(
                        context = this@MainActivity,
                        title = getString(R.string.vault_biometric_title),
                        subtitle = getString(R.string.vault_biometric_subtitle),
                        onAuthenticated = { showPasswordVault = true },
                        onError = { err ->
                            Toast.makeText(this@MainActivity, err, Toast.LENGTH_SHORT).show()
                        }
                    )
                },
                onOpenDuplicateFinder = {
                    showSettings = false
                    showDuplicateFinder = true
                },
                onDismiss = { showSettings = false }
            )
        }

        if (showPasswordVault) {
            PasswordVaultDialog(onDismiss = { showPasswordVault = false })
        }

        if (showDuplicateFinder) {
            DuplicateArchivesDialog(
                archives = archives,
                onDeleteDuplicates = { toDelete ->
                    showDuplicateFinder = false
                    scope.launch {
                        val deleted = StorageModule.deleteFiles(toDelete)
                        Toast.makeText(this@MainActivity, "$deleted arsip duplikat dihapus", Toast.LENGTH_SHORT).show()
                        refreshAll()
                    }
                },
                onDismiss = { showDuplicateFinder = false }
            )
        }

        if (showDefaultDirPicker) {
            FolderPickerDialog(
                title = "Folder Output Default",
                initialDir = defaultDestDir,
                confirmLabel = "Simpan Default",
                onDismiss = { showDefaultDirPicker = false },
                onConfirm = { picked ->
                    RprPrefs.setLastDestDir(this@MainActivity, picked)
                    defaultDestDir = picked
                    showDefaultDirPicker = false
                    Toast.makeText(
                        this@MainActivity,
                        "Folder default: ${StorageModule.relativePath(picked)}",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            )
        }

        // Live progress dialog driven by ArchiveJobRunner StateFlow (with Background & Cancel)
        val runningJob = jobState as? ArchiveJobState.Running
        if (runningJob != null && !runningJob.minimized) {
            ProgressDialog(
                title = runningJob.title,
                current = runningJob.current,
                total = runningJob.total,
                currentFile = runningJob.currentFile,
                onCancel = { AppArchiveJobRunner.cancelCurrentJob() },
                onBackground = { AppArchiveJobRunner.minimizeToBackground() }
            )
        }

        // Result Summary Dialog (Original -> Result • Hemat X% + Buka & Bagikan)
        val completedJob = jobState as? ArchiveJobState.Completed
        if (completedJob != null) {
            val outFile = completedJob.outputFile
            JobResultSummaryDialog(
                result = completedJob,
                onOpen = {
                    AppArchiveJobRunner.clearState()
                    if (outFile != null && outFile.exists()) {
                        if (outFile.isFile) {
                            openedArchiveFile = outFile
                        } else if (outFile.isDirectory) {
                            currentFileDir = outFile
                            selectedTab = 2
                        }
                    }
                },
                onShare = if (outFile != null && outFile.isFile) {
                    {
                        val parts = StorageModule.expandSplitPartsForShare(listOf(outFile))
                        ExternalLauncher.shareFiles(this@MainActivity, parts).onFailure {
                            Toast.makeText(
                                this@MainActivity,
                                it.message ?: "Gagal membagikan file",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                } else null,
                onDismiss = { AppArchiveJobRunner.clearState() }
            )
        }
    }
}
