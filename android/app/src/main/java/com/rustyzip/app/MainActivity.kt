package com.rustyzip.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.OpenableColumns
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.fragment.app.FragmentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.InstallMobile
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.rustyzip.app.R
import com.rustyzip.app.ui.theme.AppThemeOption
import com.rustyzip.app.core.ApkInstaller
import com.rustyzip.app.core.AppArchiveJobRunner
import com.rustyzip.app.core.ArchiveFormat
import com.rustyzip.app.core.ArchiveItem
import com.rustyzip.app.core.ArchiveJobState
import com.rustyzip.app.core.BatchCompressPack
import com.rustyzip.app.core.BiometricAuthHelper
import com.rustyzip.app.core.CacheManager
import com.rustyzip.app.core.ExternalLauncher
import com.rustyzip.app.core.FileCategory
import com.rustyzip.app.core.FileItem
import com.rustyzip.app.core.Formatters
import com.rustyzip.app.core.JniArchiveEngine
import com.rustyzip.app.core.NativeEngine
import com.rustyzip.app.core.PairedPc
import com.rustyzip.app.core.PcLinkManager
import com.rustyzip.app.core.PcLinkSettings
import com.rustyzip.app.core.RprPrefs
import com.rustyzip.app.core.SortBy
import com.rustyzip.app.core.ShareLinkRequest
import com.rustyzip.app.core.ShareLinkSession
import com.rustyzip.app.core.StorageModule
import com.rustyzip.app.core.canShareAsLink
import com.rustyzip.app.ui.components.BatchCompressConfirmSheet
import com.rustyzip.app.ui.components.BatchPackDraft
import com.rustyzip.app.ui.components.CompressBottomSheet
import com.rustyzip.app.ui.components.ConfirmDeleteDialog
import com.rustyzip.app.ui.components.ConvertArchiveDialog
import com.rustyzip.app.ui.components.DuplicateArchivesDialog
import com.rustyzip.app.ui.components.ExtractOptionsDialog
import com.rustyzip.app.ui.components.FileDetailsDialog
import com.rustyzip.app.ui.components.FolderPickerDialog
import com.rustyzip.app.ui.components.JobResultSummaryDialog
import com.rustyzip.app.ui.components.MiniProgressBanner
import com.rustyzip.app.ui.components.NewFolderDialog
import com.rustyzip.app.ui.components.PasswordVaultDialog
import com.rustyzip.app.ui.components.ProgressDialog
import com.rustyzip.app.ui.components.RenameDialog
import com.rustyzip.app.ui.components.ShareLinkDialog
import com.rustyzip.app.ui.screens.ActivePcTransferState
import com.rustyzip.app.ui.screens.AppBackupScreen
import com.rustyzip.app.ui.screens.ArchiveViewerScreen
import com.rustyzip.app.ui.screens.ArchivesTab
import com.rustyzip.app.ui.screens.ComputerTab
import com.rustyzip.app.ui.screens.DocumentReaderScreen
import com.rustyzip.app.ui.screens.DocumentSource
import com.rustyzip.app.ui.screens.FileManagerTab
import com.rustyzip.app.ui.screens.GalleryTab
import com.rustyzip.app.ui.screens.HomeTab
import com.rustyzip.app.ui.screens.PermissionScreen
import com.rustyzip.app.ui.screens.RemotePcBrowserScreen
import com.rustyzip.app.ui.screens.RemotePcScreen
import com.rustyzip.app.ui.screens.SettingsScreen
import com.rustyzip.app.ui.theme.RustyZipTheme
import com.rustyzip.app.ui.theme.SurfaceMode
import com.rustyzip.app.core.ArchiveForegroundService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : FragmentActivity() {

    private var hasStoragePermission by mutableStateOf(false)
    private var openedArchiveFile by mutableStateOf<File?>(null)
    private var openedDocumentSource by mutableStateOf<DocumentSource?>(null)
    private var pendingGalleryStage by mutableStateOf<Pair<File?, List<File>>?>(null)
    private var pendingDirectInstallFile by mutableStateOf<File?>(null)
    private var pendingOpenTab by mutableStateOf<Int?>(null)
    private var pendingPcSendStage by mutableStateOf<Triple<File?, List<File>, Triple<PairedPc, PcLinkSettings, String?>>?>(null)
    private var pendingPcSendTarget: Triple<PairedPc, PcLinkSettings, String?>? = null
    private var currentTheme by mutableStateOf(AppThemeOption.RUSTY_COPPER)
    private var currentSurfaceMode by mutableStateOf(SurfaceMode.SYSTEM)

    private val legacyPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        hasStoragePermission = checkStoragePermission()
    }

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {}

    private val galleryChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@registerForActivityResult
        val data = result.data ?: return@registerForActivityResult
        val uris = buildList {
            val clip = data.clipData
            if (clip != null) {
                for (i in 0 until clip.itemCount) {
                    clip.getItemAt(i)?.uri?.let { add(it) }
                }
            } else {
                data.data?.let { add(it) }
            }
        }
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

    private fun launchGalleryChooser() {
        val pickIntent = Intent(Intent.ACTION_GET_CONTENT).apply {
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "video/*"))
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            addCategory(Intent.CATEGORY_OPENABLE)
        }
        galleryChooserLauncher.launch(
            Intent.createChooser(pickIntent, getString(R.string.choose_gallery_app))
        )
    }

    private val apkArchivePickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@registerForActivityResult
        val uri = result.data?.data ?: return@registerForActivityResult
        lifecycleScope.launch {
            val resolved = CacheManager.resolveArchiveUriToFile(this@MainActivity, uri)
            if (resolved != null) {
                pendingDirectInstallFile = resolved
            } else {
                Toast.makeText(
                    this@MainActivity,
                    getString(R.string.apk_install_failed, "File tidak dapat dibaca"),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun launchApkArchivePicker() {
        val pickIntent = Intent(Intent.ACTION_GET_CONTENT).apply {
            type = "*/*"
            putExtra(
                Intent.EXTRA_MIME_TYPES,
                arrayOf(
                    "application/zip",
                    "application/x-zip-compressed",
                    "application/vnd.android.package-archive",
                    "application/octet-stream"
                )
            )
            addCategory(Intent.CATEGORY_OPENABLE)
        }
        apkArchivePickerLauncher.launch(
            Intent.createChooser(pickIntent, getString(R.string.choose_apk_archive))
        )
    }

    private val pcFilePickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@registerForActivityResult
        val data = result.data ?: return@registerForActivityResult
        val target = pendingPcSendTarget ?: return@registerForActivityResult
        val uris = buildList {
            val clip = data.clipData
            if (clip != null) {
                for (i in 0 until clip.itemCount) {
                    clip.getItemAt(i)?.uri?.let { add(it) }
                }
            } else {
                data.data?.let { add(it) }
            }
        }
        if (uris.isNotEmpty()) {
            lifecycleScope.launch {
                val staged = CacheManager.resolveUrisForCompress(this@MainActivity, uris)
                if (staged.second.isNotEmpty()) {
                    pendingPcSendStage = Triple(staged.first, staged.second, target)
                } else {
                    Toast.makeText(this@MainActivity, "Gagal membaca file terpilih", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun launchPcFilePicker(pc: PairedPc, settings: PcLinkSettings, destDir: String? = null) {
        pendingPcSendTarget = Triple(pc, settings, destDir)
        val pickIntent = Intent(Intent.ACTION_GET_CONTENT).apply {
            type = "*/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            addCategory(Intent.CATEGORY_OPENABLE)
        }
        pcFilePickerLauncher.launch(
            Intent.createChooser(pickIntent, getString(R.string.send_to_pc_choose_files))
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        currentTheme = RprPrefs.getTheme(this)
        currentSurfaceMode = RprPrefs.getSurfaceMode(this)
        hasStoragePermission = checkStoragePermission()
        requestNotificationPermissionIfNeeded()
        handleIncomingIntent(intent)
        lifecycleScope.launch(Dispatchers.IO) {
            PcLinkManager.ensurePhoneReceiverAutoStarted(applicationContext)
        }

        setContent {
            RustyZipTheme(themeOption = currentTheme, surfaceMode = currentSurfaceMode) {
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
        val requestedTab = intent.getIntExtra("open_tab", -1)
        if (requestedTab in 0..3) {
            pendingOpenTab = requestedTab
        }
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
            val intentMime = intent.type?.lowercase(Locale.ROOT)
            if (uri.scheme == "content") {
                val displayName = runCatching {
                    contentResolver.query(
                        uri,
                        arrayOf(OpenableColumns.DISPLAY_NAME),
                        null,
                        null,
                        null
                    )?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            if (idx >= 0) cursor.getString(idx)?.takeIf { it.isNotBlank() } else null
                        } else null
                    }
                }.getOrNull()
                    ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
                    ?: if (intentMime == "application/pdf") "document.pdf" else "document"

                val isPdf = intentMime == "application/pdf" || NativeEngine.isPdfName(displayName)
                if (isPdf) {
                    val normalizedName = if (NativeEngine.isPdfName(displayName)) displayName else "$displayName.pdf"
                    openedDocumentSource = DocumentSource.ContentUri(uri = uri, displayName = normalizedName)
                    return
                }
            }
            lifecycleScope.launch {
                val resolved = CacheManager.resolveArchiveUriToFile(this@MainActivity, uri)
                if (resolved != null) {
                    if (NativeEngine.isSupportedDocumentName(resolved.name)) {
                        openedDocumentSource = DocumentSource.LocalFile(resolved)
                    } else {
                        openedArchiveFile = resolved
                    }
                } else {
                    Toast.makeText(
                        this@MainActivity,
                        getString(R.string.doc_reader_open_failed),
                        Toast.LENGTH_SHORT
                    ).show()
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
        if (!hasStoragePermission && openedArchiveFile == null && openedDocumentSource == null) {
            PermissionScreen(onRequestPermission = ::requestStoragePermission)
            return
        }

        val scope = rememberCoroutineScope()
        val jobState by AppArchiveJobRunner.state.collectAsState()

        var selectedTab by remember { mutableIntStateOf(0) }
        var homeScrollTrigger by remember { mutableIntStateOf(0) }
        var archivesScrollTrigger by remember { mutableIntStateOf(0) }
        var filesScrollTrigger by remember { mutableIntStateOf(0) }
        var galleryScrollTrigger by remember { mutableIntStateOf(0) }
        var computerScrollTrigger by remember { mutableIntStateOf(0) }
        var lastBackPressMs by remember { mutableLongStateOf(0L) }

        var activePcTransfer by remember { mutableStateOf<ActivePcTransferState?>(null) }
        var pcTransferHistoryVersion by remember { mutableIntStateOf(0) }
        val pcTransferCancelFlag = remember { AtomicBoolean(false) }

        LaunchedEffect(pendingOpenTab) {
            val tab = pendingOpenTab ?: return@LaunchedEffect
            pendingOpenTab = null
            selectedTab = tab
        }

        var archiveItems by remember { mutableStateOf<List<ArchiveItem>>(emptyList()) }
        var storageStats by remember { mutableStateOf(StorageModule.getStorageStats()) }
        var isScanningArchives by remember { mutableStateOf(false) }

        // Hoisted File Manager state so switching tabs NEVER triggers disk I/O or destroys cached items
        var currentFileDir by remember { mutableStateOf(StorageModule.storageRoot) }
        var fileCategory by remember { mutableStateOf(FileCategory.ALL) }
        var fileSortBy by remember { mutableStateOf(SortBy.NAME) }
        var currentDirItems by remember { mutableStateOf<List<FileItem>>(emptyList()) }
        var isLoadingFiles by remember { mutableStateOf(false) }
        var fileRefreshKey by remember { mutableIntStateOf(0) }

        // Multi-Zip Batch state hoisted here so cross-folder navigation preserves all packs
        var isMultiZipMode by remember { mutableStateOf(false) }
        var multiZipPacks by remember { mutableStateOf<List<List<File>>>(listOf(emptyList())) }
        var activePackIndex by remember { mutableIntStateOf(0) }
        var showBatchCompressSheet by remember { mutableStateOf(false) }

        // Dialog & Sheet states
        var pendingMoveFiles by remember { mutableStateOf<List<File>?>(null) }
        var pendingSaveCopy by remember { mutableStateOf<Triple<Uri?, File?, String>?>(null) }
        var pendingCopyFiles by remember { mutableStateOf<List<File>?>(null) }
        var pendingDeleteFiles by remember { mutableStateOf<List<File>?>(null) }
        var pendingDeleteInitialShred by remember { mutableStateOf(false) }
        var pendingRenameFile by remember { mutableStateOf<File?>(null) }
        var pendingDetailsFile by remember { mutableStateOf<File?>(null) }
        var pendingNewFolderParent by remember { mutableStateOf<File?>(null) }
        var pendingCompressInputs by remember { mutableStateOf<Pair<List<File>, File>?>(null) }
        var pendingExtractArchives by remember { mutableStateOf<List<File>?>(null) }
        var pendingConvertArchive by remember { mutableStateOf<File?>(null) }
        var convertProgressTitle by remember { mutableStateOf<String?>(null) }
        var convertProgressCurrent by remember { mutableLongStateOf(0L) }
        var convertProgressTotal by remember { mutableLongStateOf(0L) }
        var convertProgressFile by remember { mutableStateOf("") }
        val convertCancelFlag = remember { AtomicBoolean(false) }

        var showSettings by remember { mutableStateOf(false) }
        var showDefaultDirPicker by remember { mutableStateOf(false) }
        var showPasswordVault by remember { mutableStateOf(false) }
        var showDuplicateFinder by remember { mutableStateOf(false) }
        var showAppBackupScreen by remember { mutableStateOf(false) }
        var remoteControlTarget by remember { mutableStateOf<Pair<PairedPc, PcLinkSettings>?>(null) }
        var remoteBrowserTarget by remember { mutableStateOf<Pair<PairedPc, PcLinkSettings>?>(null) }
        var remoteBrowserRefreshTick by remember { mutableIntStateOf(0) }
        var pendingInstallPackageFile by remember { mutableStateOf<File?>(null) }
        var apkInstallStatus by remember { mutableStateOf<String?>(null) }
        var cacheSizeBytes by remember { mutableStateOf(0L) }
        var defaultDestDir by remember { mutableStateOf(RprPrefs.getLastDestDir(this@MainActivity)) }

        var lastViewedArchive by remember { mutableStateOf<File?>(null) }
        LaunchedEffect(openedArchiveFile) {
            if (openedArchiveFile != null) {
                lastViewedArchive = openedArchiveFile
            }
        }

        var lastViewedDocument by remember { mutableStateOf<DocumentSource?>(null) }
        LaunchedEffect(openedDocumentSource) {
            if (openedDocumentSource != null) {
                lastViewedDocument = openedDocumentSource
            }
        }

        fun openExternallyWithToast(file: File) {
            ExternalLauncher.openFileExternally(this@MainActivity, file).onFailure {
                Toast.makeText(
                    this@MainActivity,
                    "Tidak ada aplikasi yang dapat membuka ${file.name}",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }

        fun openRegularOrDocumentFile(file: File) {
            if (NativeEngine.isSupportedDocumentName(file.name)) {
                openedDocumentSource = DocumentSource.LocalFile(file)
            } else {
                openExternallyWithToast(file)
            }
        }

        fun refreshArchives() {
            scope.launch {
                isScanningArchives = true
                storageStats = StorageModule.getStorageStats()
                archiveItems = StorageModule.scanArchiveItemsFast(this@MainActivity)
                isScanningArchives = false
            }
        }

        fun refreshFiles() {
            fileRefreshKey++
        }

        fun refreshAll() {
            fileRefreshKey++
            refreshArchives()
        }

        fun triggerDirectApkInstall(pkgFile: File) {
            if (!ApkInstaller.canInstallPackages(this@MainActivity)) {
                Toast.makeText(
                    this@MainActivity,
                    getString(R.string.apk_install_permission_needed),
                    Toast.LENGTH_LONG
                ).show()
                ApkInstaller.openInstallPermissionSettings(this@MainActivity)
                return
            }
            scope.launch {
                apkInstallStatus = pkgFile.name
                val res = ApkInstaller.installFromArchive(
                    context = this@MainActivity,
                    archiveFile = pkgFile,
                    onProgress = { msg -> apkInstallStatus = msg }
                )
                apkInstallStatus = null
                res.onFailure { err ->
                    Toast.makeText(
                        this@MainActivity,
                        getString(R.string.apk_install_failed, err.message ?: "Error"),
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }

        LaunchedEffect(pendingDirectInstallFile) {
            val picked = pendingDirectInstallFile ?: return@LaunchedEffect
            pendingDirectInstallFile = null
            triggerDirectApkInstall(picked)
        }

        LaunchedEffect(hasStoragePermission, currentFileDir, fileCategory, fileSortBy, fileRefreshKey) {
            if (!hasStoragePermission) return@LaunchedEffect
            isLoadingFiles = true
            currentDirItems = if (fileCategory == FileCategory.ALL) {
                StorageModule.listDirectoryItems(currentFileDir, fileSortBy)
            } else {
                StorageModule.queryCategoryItemsFast(this@MainActivity, fileCategory, fileSortBy)
            }
            isLoadingFiles = false
        }

        fun shareFilesWithToast(files: List<File>, expandSplit: Boolean = false) {
            val targets = if (expandSplit) StorageModule.expandSplitPartsForShare(files) else files
            ExternalLauncher.shareFiles(this@MainActivity, targets).onFailure {
                Toast.makeText(
                    this@MainActivity,
                    it.message ?: "Gagal membagikan file",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }

        fun startSendPathsToPc(
            pc: PairedPc,
            paths: List<String>,
            autoPackRzx: Boolean?,
            settings: PcLinkSettings,
            destDir: String? = null,
            stageDirToClean: File? = null
        ) {
            if (paths.isEmpty()) return
            val appCtx = applicationContext
            pcTransferCancelFlag.set(false)
            ArchiveForegroundService.activeTransferCancelFlag = pcTransferCancelFlag
            val startMs = System.currentTimeMillis()
            val firstName = File(paths.first()).name
            val notifTitle = "Sending to ${pc.deviceName}"
            activePcTransfer = ActivePcTransferState(
                peerName = pc.deviceName,
                currentFile = firstName
            )
            ArchiveForegroundService.startOrUpdate(appCtx, notifTitle, 0L, 1L, firstName)

            val transferScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            transferScope.launch {
                var lastNotifMs = 0L
                val res = try {
                    PcLinkManager.sendFilesToPc(
                        context = appCtx,
                        pc = pc,
                        inputPaths = paths,
                        autoPackRzx = autoPackRzx,
                        settings = settings,
                        destDir = destDir,
                        isCancelled = { pcTransferCancelFlag.get() },
                        onProgress = { cur, tot, name ->
                            val now = System.currentTimeMillis()
                            val elapsedSec = ((now - startMs).coerceAtLeast(200L)) / 1000.0
                            val speed = if (cur > 0L) (cur / elapsedSec).toLong() else 0L
                            if (now - lastNotifMs >= 400L || (tot > 0L && cur >= tot)) {
                                lastNotifMs = now
                                ArchiveForegroundService.startOrUpdate(appCtx, notifTitle, cur, tot, name)
                            }
                            activePcTransfer = ActivePcTransferState(
                                peerName = pc.deviceName,
                                currentBytes = cur,
                                totalBytes = tot,
                                currentFile = name,
                                speedBytesPerSec = speed
                            )
                        }
                    )
                } finally {
                    ArchiveForegroundService.activeTransferCancelFlag = null
                }

                if (res.ok || res.cancelled) {
                    stageDirToClean?.deleteRecursively()
                }
                val toastMsg = when {
                    res.ok -> appCtx.getString(R.string.pc_transfer_sent_ok, paths.size, pc.deviceName)
                    res.cancelled -> appCtx.getString(R.string.pc_transfer_cancelled)
                    else -> appCtx.getString(R.string.pc_transfer_failed, res.error ?: "Error")
                }
                if (res.ok) {
                    ArchiveForegroundService.notifyComplete(appCtx, notifTitle, toastMsg)
                } else {
                    ArchiveForegroundService.stop(appCtx)
                }
                withContext(Dispatchers.Main) {
                    activePcTransfer = null
                    pcTransferHistoryVersion++
                    if (res.ok && !destDir.isNullOrBlank()) {
                        remoteBrowserRefreshTick++
                    }
                    Toast.makeText(appCtx, toastMsg, Toast.LENGTH_LONG).show()
                }
            }
        }

        fun sendFilesToActivePc(files: List<File>, forceAutoPackRzx: Boolean? = null) {
            if (files.isEmpty()) return
            scope.launch {
                val pair = withContext(Dispatchers.IO) {
                    val active = PcLinkManager.getActivePc(this@MainActivity)
                    val cfg = PcLinkManager.getSettings(this@MainActivity)
                    active to cfg
                }
                val activePc = pair.first
                if (activePc == null) {
                    selectedTab = 3
                    Toast.makeText(
                        this@MainActivity,
                        getString(R.string.send_to_pc_no_paired),
                        Toast.LENGTH_LONG
                    ).show()
                    return@launch
                }
                selectedTab = 3
                startSendPathsToPc(
                    pc = activePc,
                    paths = files.map { it.absolutePath },
                    autoPackRzx = forceAutoPackRzx,
                    settings = pair.second
                )
            }
        }

        fun shareFilesViaLink(files: List<File>) {
            if (!canShareAsLink(files)) return
            scope.launch {
                val (pc, cfg) = withContext(Dispatchers.IO) {
                    PcLinkManager.getActivePc(this@MainActivity) to
                        PcLinkManager.getSettings(this@MainActivity)
                }
                if (pc == null) {
                    selectedTab = 3
                    Toast.makeText(
                        this@MainActivity,
                        getString(R.string.send_to_pc_no_paired),
                        Toast.LENGTH_LONG
                    ).show()
                    return@launch
                }
                ShareLinkSession.open(
                    ShareLinkRequest(
                        pc = pc,
                        settings = cfg,
                        names = files.map { it.name },
                        phonePaths = files.map { it.absolutePath }
                    )
                )
            }
        }

        LaunchedEffect(pendingPcSendStage) {
            val staged = pendingPcSendStage ?: return@LaunchedEffect
            pendingPcSendStage = null
            val (stageDir, files, target) = staged
            val (pc, cfg, destDir) = target
            startSendPathsToPc(
                pc = pc,
                paths = files.map { it.absolutePath },
                autoPackRzx = if (!destDir.isNullOrBlank()) false else cfg.autoPackRzx,
                settings = cfg,
                destDir = destDir,
                stageDirToClean = stageDir
            )
        }

        fun toggleFileInActivePack(file: File) {
            val safeIdx = activePackIndex.coerceIn(0, (multiZipPacks.size - 1).coerceAtLeast(0))
            val currentPack = multiZipPacks.getOrElse(safeIdx) { emptyList() }
            val alreadyInCurrent = currentPack.any { it.absolutePath == file.absolutePath }
            multiZipPacks = multiZipPacks.mapIndexed { idx, list ->
                val withoutFile = list.filterNot { it.absolutePath == file.absolutePath }
                if (idx == safeIdx && !alreadyInCurrent) {
                    withoutFile + file
                } else {
                    withoutFile
                }
            }
        }

        LaunchedEffect(hasStoragePermission) {
            if (hasStoragePermission) {
                refreshArchives()
            }
        }

        // Natural Back Button Hierarchy:
        // Child screens (ArchiveViewerScreen, AppBackupScreen, SettingsScreen, FileManagerTab, ArchivesTab) handle inner states first.
        // Here: Tab 1/2 -> Tab 0 (Home), Tab 0 -> Double-Back within 2s to exit.
        BackHandler(enabled = openedDocumentSource == null && openedArchiveFile == null && !showAppBackupScreen && !showSettings && remoteControlTarget == null && remoteBrowserTarget == null) {
            if (selectedTab != 0) {
                selectedTab = 0
            } else {
                val now = System.currentTimeMillis()
                if (now - lastBackPressMs < 2000L) {
                    finish()
                } else {
                    lastBackPressMs = now
                    Toast.makeText(
                        this@MainActivity,
                        getString(R.string.exit_press_back_again),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }

        Box(modifier = Modifier.fillMaxSize()) {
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
                                onClick = {
                                    if (selectedTab == 0) homeScrollTrigger++ else selectedTab = 0
                                },
                                icon = { Icon(Icons.Default.Home, contentDescription = null) },
                                label = { Text(stringResource(R.string.tab_home)) }
                            )
                            NavigationBarItem(
                                selected = selectedTab == 1,
                                onClick = {
                                    if (selectedTab == 1) archivesScrollTrigger++ else selectedTab = 1
                                },
                                icon = { Icon(Icons.Default.FolderZip, contentDescription = null) },
                                label = { Text(stringResource(R.string.tab_archives)) }
                            )
                            NavigationBarItem(
                                selected = selectedTab == 2,
                                onClick = {
                                    if (selectedTab == 2) filesScrollTrigger++ else selectedTab = 2
                                },
                                icon = { Icon(Icons.Default.Folder, contentDescription = null) },
                                label = { Text(stringResource(R.string.tab_files)) }
                            )
                            NavigationBarItem(
                                selected = selectedTab == 4,
                                onClick = {
                                    if (selectedTab == 4) galleryScrollTrigger++ else selectedTab = 4
                                },
                                icon = { Icon(Icons.Default.PhotoLibrary, contentDescription = null) },
                                label = { Text(stringResource(R.string.tab_gallery)) }
                            )
                            NavigationBarItem(
                                selected = selectedTab == 3,
                                onClick = {
                                    if (selectedTab == 3) computerScrollTrigger++ else selectedTab = 3
                                },
                                icon = { Icon(Icons.Rounded.Computer, contentDescription = null) },
                                label = { Text(stringResource(R.string.tab_computer)) }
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
                    Crossfade(
                        targetState = selectedTab,
                        animationSpec = tween(200),
                        label = "tab_crossfade"
                    ) { tab ->
                        when (tab) {
                            0 -> {
                                HomeTab(
                                    storageStats = storageStats,
                                    archives = archiveItems,
                                    isRefreshing = isScanningArchives,
                                    scrollToTopTrigger = homeScrollTrigger,
                                    onRefresh = ::refreshArchives,
                                    onOpenSettings = {
                                        scope.launch {
                                            cacheSizeBytes = CacheManager.getCacheSizeBytes(this@MainActivity)
                                            defaultDestDir = RprPrefs.getLastDestDir(this@MainActivity)
                                            showSettings = true
                                        }
                                    },
                                    onZipFromGallery = { selectedTab = 4 },
                                    onGoToCompressFiles = { selectedTab = 2 },
                                    onGoToAllArchives = { selectedTab = 1 },
                                    onGoToFileManager = { selectedTab = 2 },
                                    onOpenAppBackup = { showAppBackupScreen = true },
                                    onInstallApkFromZip = ::launchApkArchivePicker,
                                    onOpenArchive = { openedArchiveFile = it },
                                    onExtractArchive = { pendingExtractArchives = listOf(it) },
                                    onShareArchive = { file -> shareFilesWithToast(listOf(file), expandSplit = true) },
                                    onMoveArchive = { pendingMoveFiles = listOf(it) },
                                    onRenameArchive = { pendingRenameFile = it },
                                    onDetailsArchive = { pendingDetailsFile = it },
                                    onDeleteArchive = { pendingDeleteFiles = listOf(it) }
                                )
                            }
                            1 -> {
                                ArchivesTab(
                                    archives = archiveItems,
                                    isLoading = isScanningArchives,
                                    scrollToTopTrigger = archivesScrollTrigger,
                                    onRefresh = ::refreshArchives,
                                    onOpenArchive = { openedArchiveFile = it },
                                    onZipFromGallery = { selectedTab = 4 },
                                    onMoveSelected = { pendingMoveFiles = it },
                                    onShareSelected = { files -> shareFilesWithToast(files, expandSplit = true) },
                                    onSendToPc = { files -> sendFilesToActivePc(files) },
                                    onExtractArchives = { pendingExtractArchives = it },
                                    onConvertArchive = { pendingConvertArchive = it },
                                    onRenameArchive = { pendingRenameFile = it },
                                    onDetailsArchive = { pendingDetailsFile = it },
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
                            2 -> {
                                FileManagerTab(
                                    currentDir = currentFileDir,
                                    items = currentDirItems,
                                    isLoading = isLoadingFiles,
                                    selectedCategory = fileCategory,
                                    sortBy = fileSortBy,
                                    scrollToTopTrigger = filesScrollTrigger,
                                    isMultiZipMode = isMultiZipMode,
                                    multiZipPacks = multiZipPacks,
                                    activePackIndex = activePackIndex,
                                    onSelectCategory = { cat ->
                                        fileCategory = cat
                                        if (cat != FileCategory.ALL && fileSortBy == SortBy.NAME) {
                                            fileSortBy = SortBy.DATE
                                        }
                                    },
                                    onSelectSortBy = { fileSortBy = it },
                                    onRefresh = ::refreshFiles,
                                    onEnterMultiZipMode = {
                                        isMultiZipMode = true
                                        if (multiZipPacks.isEmpty()) {
                                            multiZipPacks = listOf(emptyList())
                                        }
                                        activePackIndex = 0
                                    },
                                    onExitMultiZipMode = {
                                        isMultiZipMode = false
                                        multiZipPacks = listOf(emptyList())
                                        activePackIndex = 0
                                    },
                                    onSelectPack = { idx -> activePackIndex = idx },
                                    onAddPack = {
                                        multiZipPacks = multiZipPacks + listOf(emptyList())
                                        activePackIndex = multiZipPacks.lastIndex
                                    },
                                    onToggleFileInActivePack = ::toggleFileInActivePack,
                                    onOpenBatchCompressSheet = {
                                        if (multiZipPacks.any { it.isNotEmpty() }) {
                                            showBatchCompressSheet = true
                                        }
                                    },
                                    onNavigateDir = { currentFileDir = it },
                                    onOpenArchive = { file ->
                                        if (ApkInstaller.isInstallablePackageFile(file)) {
                                            pendingInstallPackageFile = file
                                        } else {
                                            openedArchiveFile = file
                                        }
                                    },
                                    onOpenRegularFile = { file ->
                                        openRegularOrDocumentFile(file)
                                    },
                                    onCompressSelected = { files, dir ->
                                        pendingCompressInputs = files to dir
                                    },
                                    onMoveSelected = { pendingMoveFiles = it },
                                    onCopySelected = { pendingCopyFiles = it },
                                    onShareSelected = { files -> shareFilesWithToast(files, expandSplit = false) },
                                    onSendToPc = { files -> sendFilesToActivePc(files) },
                                    onShareLink = ::shareFilesViaLink,
                                    onRenameFile = { pendingRenameFile = it },
                                    onDetailsFile = { pendingDetailsFile = it },
                                    onDeleteSelected = {
                                        pendingDeleteInitialShred = false
                                        pendingDeleteFiles = it
                                    },
                                    onShredSelected = {
                                        pendingDeleteInitialShred = true
                                        pendingDeleteFiles = it
                                    },
                                    onNewFolder = { pendingNewFolderParent = it }
                                )
                            }
                            4 -> {
                                GalleryTab(
                                    scrollToTopTrigger = galleryScrollTrigger,
                                    defaultDestDir = defaultDestDir,
                                    onCompressSelected = { files, dir ->
                                        pendingCompressInputs = files to dir
                                    },
                                    onSendToPc = { files -> sendFilesToActivePc(files) },
                                    onOpenRegularFile = { file ->
                                        ExternalLauncher.openFileExternally(this@MainActivity, file).onFailure {
                                            Toast.makeText(
                                                this@MainActivity,
                                                "Tidak ada aplikasi yang dapat membuka ${file.name}",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    }
                                )
                            }
                            else -> {
                                ComputerTab(
                                    scrollToTopTrigger = computerScrollTrigger,
                                    activeTransfer = activePcTransfer,
                                    transferHistoryVersion = pcTransferHistoryVersion,
                                    onCancelTransfer = { pcTransferCancelFlag.set(true) },
                                    onPickFilesToSend = { pc, cfg -> launchPcFilePicker(pc, cfg) },
                                    onSendPathsToPc = { pc, paths, packRzx, cfg ->
                                        startSendPathsToPc(pc, paths, packRzx, cfg)
                                    },
                                    onBrowsePcFiles = { pc, cfg ->
                                        remoteBrowserTarget = pc to cfg
                                    },
                                    onOpenRemoteControl = { pc, cfg ->
                                        remoteControlTarget = pc to cfg
                                    },
                                    onOpenArchive = { file ->
                                        openedArchiveFile = file
                                    },
                                    onOpenFile = { file ->
                                        openRegularOrDocumentFile(file)
                                    },
                                    onOpenFolder = { dir ->
                                        currentFileDir = dir
                                        fileCategory = FileCategory.ALL
                                        selectedTab = 2
                                    },
                                    onInstallApk = { apkFile ->
                                        triggerDirectApkInstall(apkFile)
                                    }
                                )
                            }
                        }
                    }
                }
            }

            // Full-screen Settings overlay with smooth fade + slide transition
            AnimatedVisibility(
                visible = showSettings,
                enter = fadeIn(tween(200)) + slideInVertically(tween(220)) { it / 12 },
                exit = fadeOut(tween(180)) + slideOutVertically(tween(180)) { it / 12 }
            ) {
                SettingsScreen(
                    cacheSizeBytes = cacheSizeBytes,
                    defaultDestDir = defaultDestDir,
                    currentTheme = currentTheme,
                    currentSurfaceMode = currentSurfaceMode,
                    onSelectTheme = { chosen ->
                        currentTheme = chosen
                        RprPrefs.setTheme(this@MainActivity, chosen)
                    },
                    onSelectSurfaceMode = { chosenMode ->
                        currentSurfaceMode = chosenMode
                        RprPrefs.setSurfaceMode(this@MainActivity, chosenMode)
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
                        showDefaultDirPicker = true
                    },
                    onOpenPasswordVault = {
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
                        showDuplicateFinder = true
                    },
                    onOpenAppBackup = {
                        showSettings = false
                        showAppBackupScreen = true
                    },
                    onInstallUpdateApk = { apkFile ->
                        triggerDirectApkInstall(apkFile)
                    },
                    onClose = { showSettings = false }
                )
            }

            // Full-screen App Backup overlay with smooth fade + slide transition
            AnimatedVisibility(
                visible = showAppBackupScreen,
                enter = fadeIn(tween(200)) + slideInVertically(tween(220)) { it / 12 },
                exit = fadeOut(tween(180)) + slideOutVertically(tween(180)) { it / 12 }
            ) {
                AppBackupScreen(
                    onClose = { showAppBackupScreen = false },
                    onBackupCompleted = { refreshAll() }
                )
            }

            AnimatedVisibility(
                visible = remoteControlTarget != null,
                enter = fadeIn(tween(200)) + slideInVertically(tween(220)) { it / 12 },
                exit = fadeOut(tween(180)) + slideOutVertically(tween(180)) { it / 12 }
            ) {
                remoteControlTarget?.let { (pc, cfg) ->
                    RemotePcScreen(
                        pc = pc,
                        settings = cfg,
                        onInstallApk = { apkFile ->
                            triggerDirectApkInstall(apkFile)
                        },
                        onClose = { remoteControlTarget = null }
                    )
                }
            }

            ShareLinkDialog()

            // Full-screen Remote PC File Explorer overlay
            AnimatedVisibility(
                visible = remoteBrowserTarget != null,
                enter = fadeIn(tween(200)) + slideInVertically(tween(220)) { it / 12 },
                exit = fadeOut(tween(180)) + slideOutVertically(tween(180)) { it / 12 }
            ) {
                remoteBrowserTarget?.let { (pc, cfg) ->
                    RemotePcBrowserScreen(
                        pc = pc,
                        settings = cfg,
                        refreshTrigger = remoteBrowserRefreshTick,
                        onUploadHere = { destPcDir ->
                            launchPcFilePicker(pc, cfg, destDir = destPcDir)
                        },
                        onOpenDownloadedFile = { file ->
                            remoteBrowserTarget = null
                            if (ArchiveFormat.isArchiveFile(file.name)) {
                                openedArchiveFile = file
                            } else {
                                openRegularOrDocumentFile(file)
                            }
                        },
                        onOpenFolder = { dir ->
                            remoteBrowserTarget = null
                            currentFileDir = dir
                            fileCategory = FileCategory.ALL
                            selectedTab = 2
                        },
                        onTransferCompleted = {
                            pcTransferHistoryVersion++
                        },
                        onShareLink = { entries ->
                            ShareLinkSession.open(
                                ShareLinkRequest(
                                    pc = pc,
                                    settings = cfg,
                                    names = entries.map { it.name },
                                    pcPaths = entries.map { it.path }
                                )
                            )
                        },
                        onClose = { remoteBrowserTarget = null }
                    )
                }
            }

            // Full-screen Archive Viewer overlay with smooth fade + slide transition
            AnimatedVisibility(
                visible = openedArchiveFile != null,
                enter = fadeIn(tween(200)) + slideInVertically(tween(220)) { it / 12 },
                exit = fadeOut(tween(180)) + slideOutVertically(tween(180)) { it / 12 }
            ) {
                val viewerFile = openedArchiveFile ?: lastViewedArchive
                if (viewerFile != null) {
                    ArchiveViewerScreen(
                        archiveFile = viewerFile,
                        onClose = { openedArchiveFile = null },
                        onExtracted = { refreshAll() },
                        onOpenDocument = { docSource -> openedDocumentSource = docSource }
                    )
                }
            }

            // Full-screen Heavy-PDF & Universal Office Document Reader overlay (v2.8.0)
            AnimatedVisibility(
                visible = openedDocumentSource != null,
                enter = fadeIn(tween(200)) + slideInVertically(tween(220)) { it / 12 },
                exit = fadeOut(tween(180)) + slideOutVertically(tween(180)) { it / 12 }
            ) {
                val docSource = openedDocumentSource ?: lastViewedDocument
                if (docSource != null) {
                    DocumentReaderScreen(
                        source = docSource,
                        onClose = { openedDocumentSource = null },
                        onOpenExternally = ::openExternallyWithToast,
                        onSendToPc = { file ->
                            openedDocumentSource = null
                            sendFilesToActivePc(listOf(file))
                        },
                        onCompressDocument = { file ->
                            val destParent = file.parentFile ?: RprPrefs.getLastDestDir(this@MainActivity)
                            pendingCompressInputs = listOf(file) to destParent
                        },
                        onMoveFile = { file ->
                            pendingMoveFiles = listOf(file)
                        },
                        onSaveCopy = { uri, file, name ->
                            pendingSaveCopy = Triple(uri, file, name)
                        }
                    )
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
                        val openLocal = (openedDocumentSource as? DocumentSource.LocalFile)?.file
                        if (res.moved > 0 && openLocal != null && files.any { it.absolutePath == openLocal.absolutePath }) {
                            openedDocumentSource = null
                        }
                        refreshAll()
                    }
                }
            )
        }

        // Save copy of ContentUri or ArchiveEntrySource document to chosen folder
        pendingSaveCopy?.let { (srcUri, srcFile, displayName) ->
            FolderPickerDialog(
                title = stringResource(R.string.doc_reader_save_copy_title),
                initialDir = RprPrefs.getLastDestDir(this@MainActivity),
                confirmLabel = stringResource(R.string.doc_reader_save_copy_confirm),
                onDismiss = { pendingSaveCopy = null },
                onConfirm = { dest ->
                    pendingSaveCopy = null
                    RprPrefs.setLastDestDir(this@MainActivity, dest)
                    scope.launch {
                        val saved = withContext(Dispatchers.IO) {
                            runCatching {
                                dest.mkdirs()
                                val target = StorageModule.uniqueTarget(dest, displayName)
                                when {
                                    srcUri != null -> {
                                        contentResolver.openInputStream(srcUri)?.use { input ->
                                            FileOutputStream(target).use { output -> input.copyTo(output) }
                                        } ?: error("Cannot open stream")
                                    }
                                    srcFile != null && srcFile.exists() -> {
                                        srcFile.copyTo(target, overwrite = true)
                                    }
                                    else -> error("Source unavailable")
                                }
                                StorageModule.scanMediaFiles(this@MainActivity, listOf(target.absolutePath))
                                target
                            }.getOrNull()
                        }
                        val msg = if (saved != null) {
                            getString(R.string.doc_reader_save_copy_success, saved.name, dest.name)
                        } else {
                            getString(R.string.doc_reader_save_copy_failed)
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

        // Delete / Shred confirmation
        pendingDeleteFiles?.let { files ->
            ConfirmDeleteDialog(
                itemCount = files.size,
                showShredOption = true,
                initialShred = pendingDeleteInitialShred,
                onDismiss = {
                    pendingDeleteFiles = null
                    pendingDeleteInitialShred = false
                },
                onConfirmWithShred = { shred ->
                    pendingDeleteFiles = null
                    pendingDeleteInitialShred = false
                    scope.launch {
                        val paths = files.map { it.absolutePath }
                        if (shred) {
                            val res = JniArchiveEngine.shredFiles(paths)
                            StorageModule.scanMediaFiles(this@MainActivity, paths)
                            val msg = if (res.ok || res.shreddedCount > 0) {
                                getString(R.string.shred_success_toast, res.shreddedCount)
                            } else {
                                res.error ?: getString(R.string.shred_failed_toast)
                            }
                            Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                        } else {
                            val deleted = StorageModule.deleteFiles(files)
                            StorageModule.scanMediaFiles(this@MainActivity, paths)
                            Toast.makeText(this@MainActivity, "$deleted item dihapus", Toast.LENGTH_SHORT).show()
                        }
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

        // File / Archive details dialog
        pendingDetailsFile?.let { file ->
            FileDetailsDialog(
                file = file,
                onDismiss = { pendingDetailsFile = null }
            )
        }

        // Multi-Zip Batch Confirm Sheet
        if (showBatchCompressSheet) {
            val initialDrafts = remember(multiZipPacks) {
                multiZipPacks.mapIndexedNotNull { idx, packFiles ->
                    if (packFiles.isEmpty()) null
                    else {
                        val smartName = if (packFiles.size == 1) {
                            packFiles.first().nameWithoutExtension.ifBlank { "Paket_${idx + 1}" }
                        } else {
                            "Paket_${idx + 1}"
                        }
                        BatchPackDraft(id = idx, name = smartName, files = packFiles)
                    }
                }
            }
            BatchCompressConfirmSheet(
                initialPacks = initialDrafts,
                defaultDestDir = RprPrefs.getLastDestDir(this@MainActivity),
                onDismiss = { showBatchCompressSheet = false },
                onStartBatchCompress = { cfg ->
                    showBatchCompressSheet = false
                    isMultiZipMode = false
                    multiZipPacks = listOf(emptyList())
                    activePackIndex = 0
                    RprPrefs.setLastDestDir(this@MainActivity, cfg.destDir)
                    scope.launch {
                        val batchRes = AppArchiveJobRunner.runBatchCompressPro(
                            context = this@MainActivity,
                            packs = cfg.packs.map { draft ->
                                BatchCompressPack(
                                    archiveName = draft.name,
                                    inputPaths = draft.files.map { it.absolutePath }
                                )
                            },
                            destDir = cfg.destDir,
                            format = cfg.format,
                            mode = cfg.mode,
                            password = cfg.password,
                            splitSizeBytes = cfg.splitSizeBytes,
                            autoSubfolderOnSplit = cfg.autoSubfolderOnSplit,
                            recoveryPercent = cfg.recoveryPercent,
                            autoVerify = cfg.autoVerify,
                            deleteSourceAfterVerified = cfg.deleteSourceAfterVerified,
                            stripExifMetadata = cfg.stripExifMetadata,
                            optimizePngLossless = cfg.optimizePngLossless,
                            shredSourceAfterVerified = cfg.shredSourceAfterVerified
                        )
                        if (batchRes.cancelled) {
                            AppArchiveJobRunner.clearState()
                            Toast.makeText(this@MainActivity, "Batch kompresi dibatalkan", Toast.LENGTH_SHORT).show()
                        } else {
                            refreshAll()
                        }
                    }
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
                            deleteSourceAfterVerified = cfg.deleteSourceAfterVerified,
                            stripExifMetadata = cfg.stripExifMetadata,
                            optimizePngLossless = cfg.optimizePngLossless,
                            shredSourceAfterVerified = cfg.shredSourceAfterVerified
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
                            deleteSourceAfterVerified = cfg.deleteSourceAfterVerified,
                            stripExifMetadata = cfg.stripExifMetadata,
                            optimizePngLossless = cfg.optimizePngLossless,
                            shredSourceAfterVerified = cfg.shredSourceAfterVerified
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

        if (showPasswordVault) {
            PasswordVaultDialog(onDismiss = { showPasswordVault = false })
        }

        if (showDuplicateFinder) {
            DuplicateArchivesDialog(
                archives = archiveItems.map { it.file },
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

        // Direct-streaming APK/APKS/XAPK install prompt when tapped in File Manager
        pendingInstallPackageFile?.let { pkgFile ->
            AlertDialog(
                onDismissRequest = { pendingInstallPackageFile = null },
                icon = { Icon(Icons.Default.InstallMobile, contentDescription = null) },
                title = { Text(stringResource(R.string.apk_install_dialog_title)) },
                text = { Text(stringResource(R.string.apk_install_dialog_message, pkgFile.name)) },
                confirmButton = {
                    Button(
                        onClick = {
                            pendingInstallPackageFile = null
                            triggerDirectApkInstall(pkgFile)
                        }
                    ) {
                        Text(stringResource(R.string.apk_install_action))
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = {
                            pendingInstallPackageFile = null
                            openedArchiveFile = pkgFile
                        }
                    ) {
                        Text(stringResource(R.string.apk_install_inspect))
                    }
                }
            )
        }

        apkInstallStatus?.let { statusText ->
            ProgressDialog(
                title = stringResource(R.string.apk_install_preparing),
                current = 0L,
                total = 0L,
                currentFile = statusText
            )
        }

        // Universal Format Converter Dialog
        pendingConvertArchive?.let { srcArchive ->
            ConvertArchiveDialog(
                archiveFile = srcArchive,
                onDismiss = { pendingConvertArchive = null },
                onConfirm = { cfg ->
                    pendingConvertArchive = null
                    convertCancelFlag.set(false)
                    val destParent = srcArchive.parentFile ?: StorageModule.storageRoot
                    val baseName = ArchiveFormat.stripArchiveExtension(srcArchive.name)
                    val outFile = StorageModule.uniqueTarget(destParent, "$baseName.${cfg.targetFormat}")
                    convertProgressTitle = getString(R.string.convert_progress_title, cfg.targetFormat.uppercase(Locale.ROOT))
                    convertProgressCurrent = 0L
                    convertProgressTotal = 0L
                    convertProgressFile = srcArchive.name
                    scope.launch {
                        val res = withContext(Dispatchers.IO) {
                            JniArchiveEngine.convertArchive(
                                srcPath = srcArchive.absolutePath,
                                destPath = outFile.absolutePath,
                                targetFormat = cfg.targetFormat,
                                mode = cfg.mode,
                                srcPassword = cfg.srcPassword,
                                dstPassword = cfg.dstPassword,
                                recoveryPercent = cfg.recoveryPercent,
                                deleteSourceAfterVerify = cfg.deleteSourceAfterVerify,
                                isCancelled = { convertCancelFlag.get() },
                                onProgress = { cur, tot, name ->
                                    convertProgressCurrent = cur
                                    convertProgressTotal = tot
                                    convertProgressFile = name
                                }
                            )
                        }
                        convertProgressTitle = null
                        when {
                            res.ok -> {
                                Toast.makeText(
                                    this@MainActivity,
                                    getString(R.string.convert_success_toast, outFile.name),
                                    Toast.LENGTH_LONG
                                ).show()
                                refreshAll()
                            }
                            res.cancelled -> {
                                Toast.makeText(
                                    this@MainActivity,
                                    getString(R.string.convert_cancelled_toast),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                            else -> {
                                Toast.makeText(
                                    this@MainActivity,
                                    res.error ?: getString(R.string.convert_failed_toast),
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                    }
                }
            )
        }

        convertProgressTitle?.let { title ->
            ProgressDialog(
                title = title,
                current = convertProgressCurrent,
                total = convertProgressTotal,
                currentFile = convertProgressFile,
                onCancel = { convertCancelFlag.set(true) }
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
