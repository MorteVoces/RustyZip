package com.rustyzip.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.rustyzip.app.R
import com.rustyzip.app.core.ArchiveEngine
import com.rustyzip.app.core.ArchiveEntry
import com.rustyzip.app.core.CacheManager
import com.rustyzip.app.core.ExternalLauncher
import com.rustyzip.app.core.Formatters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

object PreviewHelper {
    private val imageExts = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp")
    private val textExts = setOf(
        "txt", "json", "log", "md", "xml", "csv", "kt", "rs", "py", "js", "ts",
        "html", "htm", "css", "yaml", "yml", "toml", "ini", "sh", "gradle", "properties"
    )

    fun isImageEntry(name: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return ext in imageExts
    }

    fun isTextEntry(name: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return ext in textExts
    }
}

private suspend fun decodeSampledBitmap(file: File, maxDim: Int = 2048): Bitmap? =
    withContext(Dispatchers.IO) {
        runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            val width = bounds.outWidth
            val height = bounds.outHeight
            if (width <= 0 || height <= 0) return@runCatching null

            var sampleSize = 1
            while (width / sampleSize > maxDim || height / sampleSize > maxDim) {
                sampleSize *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            BitmapFactory.decodeFile(file.absolutePath, opts)
        }.getOrNull()
    }

private val thumbnailCache = LruCache<String, Bitmap>(160)

suspend fun loadLocalThumbnail(file: File, maxDim: Int = 160): Bitmap? {
    val key = "${file.absolutePath}_${file.lastModified()}_$maxDim"
    thumbnailCache.get(key)?.let { return it }
    val bmp = decodeSampledBitmap(file, maxDim)
    if (bmp != null) {
        thumbnailCache.put(key, bmp)
    }
    return bmp
}

@Composable
fun LocalImageGalleryDialog(
    imageFiles: List<File>,
    initialIndex: Int,
    onDismiss: () -> Unit
) {
    if (imageFiles.isEmpty()) {
        onDismiss()
        return
    }
    val context = LocalContext.current
    val safeInitial = initialIndex.coerceIn(0, (imageFiles.size - 1).coerceAtLeast(0))
    val pagerState = rememberPagerState(initialPage = safeInitial, pageCount = { imageFiles.size })
    val loadedBitmaps = remember { mutableStateMapOf<String, Bitmap?>() }
    val loadingKeys = remember { mutableStateMapOf<String, Boolean>() }
    val currentFile = imageFiles.getOrNull(pagerState.currentPage)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF0E0E10))
        ) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize()
            ) { page ->
                val file = imageFiles[page]
                LaunchedEffect(file.absolutePath) {
                    if (loadedBitmaps[file.absolutePath] == null && loadingKeys[file.absolutePath] != true) {
                        loadingKeys[file.absolutePath] = true
                        loadedBitmaps[file.absolutePath] = decodeSampledBitmap(file, maxDim = 2048)
                        loadingKeys[file.absolutePath] = false
                    }
                }
                val bmp = loadedBitmaps[file.absolutePath]
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    when {
                        bmp != null -> {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = file.name,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                        loadingKeys[file.absolutePath] == true -> {
                            CircularProgressIndicator(color = Color.White)
                        }
                        else -> {
                            Text(
                                text = "Gagal memuat gambar",
                                color = Color.White.copy(alpha = 0.7f)
                            )
                        }
                    }
                }
            }

            // Top overlay bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.55f))
                    .padding(horizontal = 8.dp, vertical = 12.dp)
                    .align(Alignment.TopCenter),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = stringResource(R.string.action_close), tint = Color.White)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = currentFile?.name ?: "",
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${pagerState.currentPage + 1} / ${imageFiles.size} • ${Formatters.formatSize(currentFile?.length() ?: 0L)}",
                        color = Color.White.copy(alpha = 0.75f),
                        style = MaterialTheme.typography.labelSmall
                    )
                }
                if (currentFile != null) {
                    IconButton(onClick = {
                        ExternalLauncher.shareFile(context, currentFile).onFailure {
                            Toast.makeText(context, it.message ?: "Gagal membagikan", Toast.LENGTH_SHORT).show()
                        }
                    }) {
                        Icon(Icons.Default.Share, contentDescription = stringResource(R.string.action_share), tint = Color.White)
                    }
                    IconButton(onClick = {
                        ExternalLauncher.openFileExternally(context, currentFile).onFailure {
                            Toast.makeText(context, "Tidak ada aplikasi untuk membuka ${currentFile.name}", Toast.LENGTH_SHORT).show()
                        }
                    }) {
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = stringResource(R.string.action_open), tint = Color.White)
                    }
                }
            }
        }
    }
}

@Composable
fun InAppImageGalleryDialog(
    archiveFile: File,
    imageEntries: List<ArchiveEntry>,
    initialIndex: Int,
    password: String?,
    engine: ArchiveEngine,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val safeInitial = initialIndex.coerceIn(0, (imageEntries.size - 1).coerceAtLeast(0))
    val pagerState = rememberPagerState(initialPage = safeInitial, pageCount = { imageEntries.size })

    val previewDir = remember(archiveFile.absolutePath, archiveFile.lastModified()) {
        File(CacheManager.previewRoot(context), "${archiveFile.name.hashCode()}_${archiveFile.lastModified()}")
    }
    val extractedFiles = remember { mutableStateMapOf<String, File>() }
    val loadedBitmaps = remember { mutableStateMapOf<String, Bitmap?>() }
    val loadingKeys = remember { mutableStateMapOf<String, Boolean>() }

    suspend fun ensureExtracted(entry: ArchiveEntry): File? {
        extractedFiles[entry.path]?.let { if (it.exists()) return it }
        val cached = File(previewDir, entry.path.trimStart('/'))
        if (cached.exists() && cached.isFile && (cached.length() == entry.size || entry.size == 0L)) {
            CacheManager.touchAndEnforceLruLimit(context, cached)
            extractedFiles[entry.path] = cached
            return cached
        }
        val res = engine.extractEntry(
            archivePath = archiveFile.absolutePath,
            entryPath = entry.path,
            destDir = previewDir.absolutePath,
            password = password
        )
        if (res.ok && res.extractedPath != null) {
            val f = File(res.extractedPath)
            if (f.exists() && f.isFile) {
                CacheManager.touchAndEnforceLruLimit(context, f)
                extractedFiles[entry.path] = f
                return f
            }
        }
        return null
    }

    val currentEntry = imageEntries.getOrNull(pagerState.currentPage)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF0E0E10))
        ) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize()
            ) { page ->
                val entry = imageEntries[page]
                LaunchedEffect(entry.path) {
                    if (loadedBitmaps[entry.path] == null && loadingKeys[entry.path] != true) {
                        loadingKeys[entry.path] = true
                        val file = ensureExtracted(entry)
                        if (file != null) {
                            loadedBitmaps[entry.path] = decodeSampledBitmap(file)
                        }
                        loadingKeys[entry.path] = false
                    }
                }

                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    val bmp = loadedBitmaps[entry.path]
                    when {
                        bmp != null -> {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = entry.name,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                        loadingKeys[entry.path] == true -> {
                            CircularProgressIndicator(color = Color.White)
                        }
                        else -> {
                            Text(
                                text = "Tidak dapat menampilkan ${entry.name}",
                                color = Color.White.copy(alpha = 0.75f),
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                }
            }

            // Top overlay bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.55f))
                    .padding(horizontal = 8.dp, vertical = 10.dp)
                    .align(Alignment.TopCenter),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = stringResource(R.string.action_close), tint = Color.White)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = currentEntry?.name ?: "",
                        color = Color.White,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (currentEntry != null) {
                        Text(
                            text = "${pagerState.currentPage + 1} / ${imageEntries.size} • ${Formatters.formatSize(currentEntry.size)}",
                            color = Color.White.copy(alpha = 0.75f),
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
            }

            // Bottom action bar: Buka di App Lain & Bagikan
            if (currentEntry != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color.Black.copy(alpha = 0.6f))
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                        .align(Alignment.BottomCenter),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                val file = ensureExtracted(currentEntry)
                                if (file != null) {
                                    ExternalLauncher.openFileExternally(context, file).onFailure {
                                        Toast.makeText(context, "Tidak ada aplikasi untuk membuka ${file.name}", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                        },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.preview_open_external), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                val file = ensureExtracted(currentEntry)
                                if (file != null) {
                                    ExternalLauncher.shareFile(context, file).onFailure {
                                        Toast.makeText(context, it.message ?: "Gagal membagikan", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                        },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Share, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.action_share))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InAppTextPreviewDialog(
    archiveFile: File,
    entry: ArchiveEntry,
    password: String?,
    engine: ArchiveEngine,
    onOpenExternal: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var isLoading by remember { mutableStateOf(true) }
    var textContent by remember { mutableStateOf("") }
    var truncated by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(archiveFile.absolutePath, entry.path, password) {
        isLoading = true
        errorMsg = null
        val res = engine.readEntryText(
            archivePath = archiveFile.absolutePath,
            entryPath = entry.path,
            password = password,
            maxBytes = 256L * 1024L
        )
        isLoading = false
        if (res.ok) {
            textContent = res.text
            truncated = res.truncated
        } else {
            errorMsg = res.error ?: "Gagal membaca file teks"
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text(
                                text = entry.name,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                fontWeight = FontWeight.SemiBold,
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = Formatters.formatSize(entry.size),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Default.Close, contentDescription = stringResource(R.string.action_close))
                        }
                    },
                    actions = {
                        if (textContent.isNotEmpty()) {
                            IconButton(onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText(entry.name, textContent))
                                Toast.makeText(context, context.getString(R.string.preview_copied), Toast.LENGTH_SHORT).show()
                            }) {
                                Icon(Icons.Default.ContentCopy, contentDescription = stringResource(R.string.preview_copy_text))
                            }
                        }
                        IconButton(onClick = {
                            onDismiss()
                            onOpenExternal()
                        }) {
                            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = stringResource(R.string.preview_open_external))
                        }
                    }
                )
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (truncated) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = stringResource(R.string.preview_truncated),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                        )
                    }
                }
                when {
                    isLoading -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    }
                    errorMsg != null -> {
                        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(errorMsg!!, color = MaterialTheme.colorScheme.error)
                                Spacer(Modifier.height(12.dp))
                                OutlinedButton(onClick = {
                                    onDismiss()
                                    onOpenExternal()
                                }) {
                                    Text(stringResource(R.string.preview_open_external))
                                }
                            }
                        }
                    }
                    else -> {
                        SelectionContainer {
                            Text(
                                text = textContent,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 13.sp,
                                lineHeight = 19.sp,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState())
                                    .horizontalScroll(rememberScrollState())
                                    .padding(14.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
