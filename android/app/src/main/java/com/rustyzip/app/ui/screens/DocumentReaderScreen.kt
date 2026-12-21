package com.rustyzip.app.ui.screens

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.LruCache
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rustyzip.app.R
import com.rustyzip.app.core.DocBlock
import com.rustyzip.app.core.DocSheet
import com.rustyzip.app.core.DocSlide
import com.rustyzip.app.core.DocumentContent
import com.rustyzip.app.core.NativeEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Source descriptor for [DocumentReaderScreen]: either a direct local [File] or an entry inside an archive.
 */
sealed class DocumentSource {
    abstract val displayName: String

    data class LocalFile(val file: File) : DocumentSource() {
        override val displayName: String get() = file.name
    }

    data class ArchiveEntrySource(
        val archivePath: String,
        val entryPath: String,
        val entryName: String = entryPath.substringAfterLast('/'),
        val password: String? = null
    ) : DocumentSource() {
        override val displayName: String get() = entryName.ifBlank { entryPath.substringAfterLast('/') }
    }
}

private val PDF_ZOOM_STEPS = listOf(1.0f, 1.5f, 2.0f, 3.0f)

private class PdfSession(
    val pfd: ParcelFileDescriptor,
    val renderer: PdfRenderer,
    val pageCount: Int
) {
    @Volatile
    var closed: Boolean = false
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalCoroutinesApi::class)
@Composable
fun DocumentReaderScreen(
    source: DocumentSource,
    onClose: () -> Unit,
    onOpenExternally: (File) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isPdf = remember(source.displayName) { NativeEngine.isPdfName(source.displayName) }

    var showSearch by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }

    // Extracted temp file & directory (for archive sources or on-demand external open)
    var extractedTempDir by remember(source) { mutableStateOf<File?>(null) }
    var externalReadyFile by remember(source) {
        mutableStateOf((source as? DocumentSource.LocalFile)?.file)
    }

    // PDF state
    val pdfRenderDispatcher = remember { Dispatchers.IO.limitedParallelism(1) }
    val pdfRenderMutex = remember { Mutex() }
    val pdfPageCache = remember(source) {
        object : LruCache<Int, Bitmap>(5) {
            override fun sizeOf(key: Int, value: Bitmap): Int = 1
        }
    }
    var pdfSession by remember(source) { mutableStateOf<PdfSession?>(null) }
    var pdfZoomScale by remember(source) { mutableFloatStateOf(1.0f) }
    var showJumpDialog by remember { mutableStateOf(false) }

    // Office / Markdown state
    var docContent by remember(source) { mutableStateOf<DocumentContent?>(null) }

    // Common loading & error state
    var isLoading by remember(source) { mutableStateOf(true) }
    var loadingMessage by remember(source) { mutableStateOf("") }
    var errorMessage by remember(source) { mutableStateOf<String?>(null) }

    // Clear LRU cache whenever zoom changes so pages re-render crisply at the new scale
    LaunchedEffect(pdfZoomScale) {
        pdfPageCache.evictAll()
    }

    // Load document (PDF via PdfRenderer or Office/Markdown via Rust JNI)
    LaunchedEffect(source) {
        isLoading = true
        errorMessage = null
        docContent = null
        pdfSession = null

        if (isPdf) {
            val targetFile: File? = when (source) {
                is DocumentSource.LocalFile -> {
                    loadingMessage = context.getString(R.string.doc_reader_loading)
                    source.file
                }
                is DocumentSource.ArchiveEntrySource -> {
                    loadingMessage = context.getString(R.string.doc_reader_extracting_from_archive)
                    val tempDir = File(
                        context.cacheDir,
                        "doc_preview/${System.currentTimeMillis()}_${source.archivePath.hashCode()}"
                    ).apply { mkdirs() }
                    extractedTempDir = tempDir
                    val res = NativeEngine.extractSingleEntry(
                        archivePath = source.archivePath,
                        entryPath = source.entryPath,
                        destDir = tempDir.absolutePath,
                        password = source.password
                    )
                    if (res.ok && !res.extractedPath.isNullOrBlank()) {
                        File(res.extractedPath).also { externalReadyFile = it }
                    } else {
                        errorMessage = res.error ?: context.getString(R.string.doc_reader_open_failed)
                        null
                    }
                }
            }

            if (targetFile != null) {
                val opened = withContext(pdfRenderDispatcher) {
                    pdfRenderMutex.withLock {
                        runCatching {
                            val pfd = ParcelFileDescriptor.open(targetFile, ParcelFileDescriptor.MODE_READ_ONLY)
                            try {
                                val renderer = PdfRenderer(pfd)
                                PdfSession(pfd = pfd, renderer = renderer, pageCount = renderer.pageCount)
                            } catch (t: Throwable) {
                                runCatching { pfd.close() }
                                throw t
                            }
                        }
                    }
                }
                opened.onSuccess { session ->
                    pdfSession = session
                }.onFailure { err ->
                    errorMessage = if (err is SecurityException) {
                        context.getString(R.string.doc_reader_pdf_protected_error)
                    } else {
                        context.getString(
                            R.string.doc_reader_pdf_open_error,
                            err.message ?: context.getString(R.string.doc_reader_open_failed)
                        )
                    }
                }
            }
            isLoading = false
        } else {
            loadingMessage = context.getString(R.string.doc_reader_loading)
            val parsed = when (source) {
                is DocumentSource.LocalFile -> NativeEngine.parseDocument(source.file.absolutePath)
                is DocumentSource.ArchiveEntrySource -> NativeEngine.parseArchiveDocument(
                    archivePath = source.archivePath,
                    entryPath = source.entryPath,
                    password = source.password
                )
            }
            if (parsed.ok) {
                docContent = parsed
            } else {
                errorMessage = parsed.error ?: context.getString(R.string.doc_reader_open_failed)
            }
            isLoading = false
        }
    }

    // Strict cleanup on dispose: close PdfRenderer + PFD under mutex, evict LRU cache, delete temp dir
    DisposableEffect(source) {
        onDispose {
            val sessionToClose = pdfSession
            val dirToDelete = extractedTempDir
            pdfPageCache.evictAll()
            CoroutineScope(SupervisorJob() + pdfRenderDispatcher).launch {
                pdfRenderMutex.withLock {
                    if (sessionToClose != null && !sessionToClose.closed) {
                        sessionToClose.closed = true
                        runCatching { sessionToClose.renderer.close() }
                        runCatching { sessionToClose.pfd.close() }
                    }
                }
                runCatching { dirToDelete?.deleteRecursively() }
            }
        }
    }

    fun triggerOpenExternally() {
        val ready = externalReadyFile
        if (ready != null && ready.exists()) {
            onOpenExternally(ready)
            return
        }
        val arch = source as? DocumentSource.ArchiveEntrySource ?: return
        scope.launch {
            val tempDir = extractedTempDir ?: File(
                context.cacheDir,
                "doc_preview/${System.currentTimeMillis()}_${arch.archivePath.hashCode()}"
            ).apply {
                mkdirs()
                extractedTempDir = this
            }
            val res = NativeEngine.extractSingleEntry(
                archivePath = arch.archivePath,
                entryPath = arch.entryPath,
                destDir = tempDir.absolutePath,
                password = arch.password
            )
            val extracted = res.extractedPath?.let(::File)
            if (res.ok && extracted != null && extracted.exists()) {
                externalReadyFile = extracted
                onOpenExternally(extracted)
            } else {
                Toast.makeText(
                    context,
                    res.error ?: context.getString(R.string.doc_reader_open_failed),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    BackHandler {
        if (showSearch) {
            showSearch = false
            searchQuery = ""
        } else {
            onClose()
        }
    }

    val titleText = docContent?.title?.takeIf { it.isNotBlank() } ?: source.displayName
    val subtitleText = remember(source, docContent, pdfSession) {
        when {
            isPdf && pdfSession != null -> "${pdfSession!!.pageCount} PDF"
            docContent != null -> docContent!!.kind.uppercase(Locale.ROOT)
            else -> source.displayName.substringAfterLast('.', "").uppercase(Locale.ROOT)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = titleText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontWeight = FontWeight.Bold
                        )
                        if (subtitleText.isNotBlank()) {
                            Text(
                                text = subtitleText,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.action_back)
                        )
                    }
                },
                actions = {
                    if (!isPdf && docContent != null) {
                        IconButton(onClick = {
                            if (showSearch) {
                                showSearch = false
                                searchQuery = ""
                            } else {
                                showSearch = true
                            }
                        }) {
                            Icon(
                                imageVector = if (showSearch) Icons.Default.Close else Icons.Default.Search,
                                contentDescription = stringResource(R.string.action_search)
                            )
                        }
                    }
                    IconButton(onClick = ::triggerOpenExternally) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = stringResource(R.string.doc_reader_open_external)
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when {
                isLoading -> {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator()
                            Text(
                                text = loadingMessage.ifBlank { stringResource(R.string.doc_reader_loading) },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                errorMessage != null -> {
                    DocumentErrorState(
                        message = errorMessage!!,
                        onOpenExternally = ::triggerOpenExternally
                    )
                }
                isPdf && pdfSession != null -> {
                    HeavyPdfViewer(
                        session = pdfSession!!,
                        pageCache = pdfPageCache,
                        renderDispatcher = pdfRenderDispatcher,
                        renderMutex = pdfRenderMutex,
                        zoomScale = pdfZoomScale,
                        onZoomScaleChange = { pdfZoomScale = it },
                        showJumpDialog = showJumpDialog,
                        onShowJumpDialogChange = { showJumpDialog = it }
                    )
                }
                docContent != null -> {
                    Column(modifier = Modifier.fillMaxSize()) {
                        if (showSearch) {
                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                placeholder = { Text(stringResource(R.string.doc_reader_search_hint)) },
                                singleLine = true,
                                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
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
                        OfficeAndMarkdownBody(
                            content = docContent!!,
                            searchQuery = searchQuery.trim()
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DocumentErrorState(
    message: String,
    onOpenExternally: () -> Unit
) {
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
            Icon(
                imageVector = Icons.Default.ErrorOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(48.dp)
            )
            Text(
                text = stringResource(R.string.doc_reader_error_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(4.dp))
            Button(onClick = onOpenExternally) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.doc_reader_open_external))
            }
        }
    }
}

// =================================================================================================
// Heavy-PDF Virtualized Engine (Zero-OOM, RGB_565, 5-Page LruCache, Auto-Cancel Offscreen Renders)
// =================================================================================================

@Composable
private fun HeavyPdfViewer(
    session: PdfSession,
    pageCache: LruCache<Int, Bitmap>,
    renderDispatcher: kotlinx.coroutines.CoroutineDispatcher,
    renderMutex: Mutex,
    zoomScale: Float,
    onZoomScaleChange: (Float) -> Unit,
    showJumpDialog: Boolean,
    onShowJumpDialogChange: (Boolean) -> Unit
) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current

    val screenWidthPx = remember(configuration.screenWidthDp, density) {
        with(density) { configuration.screenWidthDp.dp.toPx().roundToInt() }
    }
    val baseRenderWidth = remember(screenWidthPx) {
        screenWidthPx.coerceIn(720, 1440)
    }
    val pageAspectRatios = remember(session) { mutableStateMapOf<Int, Float>() }

    val currentPageIndex by remember {
        derivedStateOf {
            val first = listState.firstVisibleItemIndex
            first.coerceIn(0, (session.pageCount - 1).coerceAtLeast(0))
        }
    }

    if (session.pageCount <= 0) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                text = stringResource(R.string.doc_reader_empty_document),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        return
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surfaceContainerLowest)
            .pointerInput(zoomScale) {
                // 2-finger pinch-to-zoom without interfering with 1-finger LazyColumn scrolling
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var accumulatedZoom = 1f
                    do {
                        val event = awaitPointerEvent()
                        val activePointers = event.changes.count { it.pressed }
                        if (activePointers >= 2) {
                            val zoomChange = event.calculateZoom()
                            if (zoomChange != 1f) {
                                accumulatedZoom *= zoomChange
                                event.changes.forEach { it.consume() }
                                if (accumulatedZoom > 1.25f) {
                                    val next = PDF_ZOOM_STEPS.firstOrNull { it > zoomScale + 0.05f }
                                        ?: PDF_ZOOM_STEPS.last()
                                    onZoomScaleChange(next)
                                    accumulatedZoom = 1f
                                } else if (accumulatedZoom < 0.8f) {
                                    val prev = PDF_ZOOM_STEPS.lastOrNull { it < zoomScale - 0.05f }
                                        ?: PDF_ZOOM_STEPS.first()
                                    onZoomScaleChange(prev)
                                    accumulatedZoom = 1f
                                }
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 10.dp, end = 10.dp, top = 10.dp, bottom = 92.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(count = session.pageCount, key = { it }) { pageIndex ->
                PdfPageCard(
                    session = session,
                    pageIndex = pageIndex,
                    pageCache = pageCache,
                    renderDispatcher = renderDispatcher,
                    renderMutex = renderMutex,
                    baseRenderWidth = baseRenderWidth,
                    zoomScale = zoomScale,
                    cachedAspectRatio = pageAspectRatios[pageIndex] ?: 0.707f,
                    onAspectRatioMeasured = { ratio ->
                        pageAspectRatios[pageIndex] = ratio
                    }
                )
            }
        }

        // Floating Page Indicator & Zoom Controls Pill
        Surface(
            shape = RoundedCornerShape(28.dp),
            tonalElevation = 6.dp,
            shadowElevation = 8.dp,
            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 14.dp)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.clickable { onShowJumpDialogChange(true) }
                ) {
                    Text(
                        text = stringResource(
                            R.string.doc_reader_page_indicator,
                            currentPageIndex + 1,
                            session.pageCount
                        ),
                        style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                }

                IconButton(
                    enabled = zoomScale > PDF_ZOOM_STEPS.first(),
                    onClick = {
                        val prev = PDF_ZOOM_STEPS.lastOrNull { it < zoomScale - 0.05f }
                            ?: PDF_ZOOM_STEPS.first()
                        onZoomScaleChange(prev)
                    },
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Remove,
                        contentDescription = stringResource(R.string.doc_reader_zoom_out),
                        modifier = Modifier.size(18.dp)
                    )
                }

                val zoomLabel = if (zoomScale % 1f == 0f) {
                    "${zoomScale.toInt()}×"
                } else {
                    "${zoomScale}×"
                }
                Text(
                    text = zoomLabel,
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onZoomScaleChange(1.0f) }
                        .padding(horizontal = 6.dp, vertical = 4.dp)
                )

                IconButton(
                    enabled = zoomScale < PDF_ZOOM_STEPS.last(),
                    onClick = {
                        val next = PDF_ZOOM_STEPS.firstOrNull { it > zoomScale + 0.05f }
                            ?: PDF_ZOOM_STEPS.last()
                        onZoomScaleChange(next)
                    },
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = stringResource(R.string.doc_reader_zoom_in),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }

    if (showJumpDialog) {
        PdfJumpToPageDialog(
            currentPage = currentPageIndex + 1,
            pageCount = session.pageCount,
            onDismiss = { onShowJumpDialogChange(false) },
            onJump = { targetPage1Based ->
                onShowJumpDialogChange(false)
                val targetIndex = (targetPage1Based - 1).coerceIn(0, session.pageCount - 1)
                scope.launch {
                    listState.scrollToItem(targetIndex)
                }
            }
        )
    }
}

@Composable
private fun PdfPageCard(
    session: PdfSession,
    pageIndex: Int,
    pageCache: LruCache<Int, Bitmap>,
    renderDispatcher: kotlinx.coroutines.CoroutineDispatcher,
    renderMutex: Mutex,
    baseRenderWidth: Int,
    zoomScale: Float,
    cachedAspectRatio: Float,
    onAspectRatioMeasured: (Float) -> Unit
) {
    var bitmap by remember(pageIndex, zoomScale) {
        mutableStateOf(pageCache.get(pageIndex))
    }

    // Auto-cancels immediately when item scrolls offscreen during fast fling
    LaunchedEffect(pageIndex, zoomScale) {
        val existing = pageCache.get(pageIndex)
        if (existing != null && !existing.isRecycled) {
            bitmap = existing
            return@LaunchedEffect
        }
        val rendered: Pair<Bitmap, Float?>? = withContext(renderDispatcher) {
            ensureActive()
            renderMutex.withLock {
                ensureActive()
                if (session.closed) return@withLock null
                val again = pageCache.get(pageIndex)
                if (again != null && !again.isRecycled) return@withLock (again to null)

                runCatching {
                    val page = session.renderer.openPage(pageIndex)
                    try {
                        val pw = page.width.coerceAtLeast(1)
                        val ph = page.height.coerceAtLeast(1)
                        val ratio = pw.toFloat() / ph.toFloat()
                        val targetW = (baseRenderWidth * zoomScale).roundToInt().coerceIn(480, 2880)
                        val targetH = (targetW / ratio).roundToInt().coerceIn(320, 4096)

                        val bmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.RGB_565)
                        val canvas = Canvas(bmp)
                        canvas.drawColor(AndroidColor.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        pageCache.put(pageIndex, bmp)
                        bmp to ratio
                    } finally {
                        page.close()
                    }
                }.getOrNull()
            }
        }
        if (rendered != null) {
            rendered.second?.let(onAspectRatioMeasured)
            bitmap = rendered.first
        }
    }

    val screenWidthDp = LocalConfiguration.current.screenWidthDp.dp
    val zoomedWidth = (screenWidthDp - 20.dp) * zoomScale

    Card(
        shape = RoundedCornerShape(8.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        modifier = Modifier.fillMaxWidth()
    ) {
        val activeBmp = bitmap
        if (activeBmp != null && !activeBmp.isRecycled) {
            val hScroll = rememberScrollState()
            Box(
                modifier = if (zoomScale > 1.01f) {
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(hScroll)
                } else {
                    Modifier.fillMaxWidth()
                }
            ) {
                Image(
                    bitmap = activeBmp.asImageBitmap(),
                    contentDescription = "Page ${pageIndex + 1}",
                    contentScale = ContentScale.FillWidth,
                    modifier = if (zoomScale > 1.01f) {
                        Modifier.width(zoomedWidth)
                    } else {
                        Modifier.fillMaxWidth()
                    }
                )
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(cachedAspectRatio.coerceIn(0.45f, 2.2f))
                    .background(Color.White),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                    Text(
                        text = "${pageIndex + 1}",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.Gray
                    )
                }
            }
        }
    }
}

@Composable
private fun PdfJumpToPageDialog(
    currentPage: Int,
    pageCount: Int,
    onDismiss: () -> Unit,
    onJump: (Int) -> Unit
) {
    var sliderPage by remember(currentPage) { mutableFloatStateOf(currentPage.toFloat()) }
    var textInput by remember(currentPage) { mutableStateOf(currentPage.toString()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.doc_reader_jump_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = textInput,
                    onValueChange = { raw ->
                        val digits = raw.filter { it.isDigit() }
                        textInput = digits
                        digits.toIntOrNull()?.let { num ->
                            sliderPage = num.coerceIn(1, pageCount).toFloat()
                        }
                    },
                    label = { Text(stringResource(R.string.doc_reader_jump_hint, pageCount)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (pageCount > 1) {
                    Slider(
                        value = sliderPage.coerceIn(1f, pageCount.toFloat()),
                        onValueChange = { v ->
                            val rounded = v.roundToInt().coerceIn(1, pageCount)
                            sliderPage = rounded.toFloat()
                            textInput = rounded.toString()
                        },
                        valueRange = 1f..pageCount.toFloat()
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val target = textInput.toIntOrNull()?.coerceIn(1, pageCount)
                        ?: sliderPage.roundToInt().coerceIn(1, pageCount)
                    onJump(target)
                }
            ) {
                Text(stringResource(R.string.doc_reader_jump_go))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}

// =================================================================================================
// Office & Markdown Renderer (DOCX, Spreadsheet, PPTX, Markdown / Text)
// =================================================================================================

@Composable
private fun OfficeAndMarkdownBody(
    content: DocumentContent,
    searchQuery: String
) {
    when (content.kind.lowercase(Locale.ROOT)) {
        "docx" -> DocxDocumentView(blocks = content.blocks, searchQuery = searchQuery)
        "spreadsheet" -> SpreadsheetDocumentView(sheets = content.sheets, searchQuery = searchQuery)
        "pptx" -> PptxDocumentView(slides = content.slides, searchQuery = searchQuery)
        "markdown" -> MarkdownDocumentView(
            markdown = content.text.orEmpty(),
            fallbackBlocks = content.blocks,
            searchQuery = searchQuery
        )
        else -> {
            if (content.blocks.isNotEmpty()) {
                DocxDocumentView(blocks = content.blocks, searchQuery = searchQuery)
            } else if (content.sheets.isNotEmpty()) {
                SpreadsheetDocumentView(sheets = content.sheets, searchQuery = searchQuery)
            } else if (content.slides.isNotEmpty()) {
                PptxDocumentView(slides = content.slides, searchQuery = searchQuery)
            } else {
                MarkdownDocumentView(
                    markdown = content.text.orEmpty(),
                    fallbackBlocks = emptyList(),
                    searchQuery = searchQuery
                )
            }
        }
    }
}

@Composable
private fun DocxDocumentView(
    blocks: List<DocBlock>,
    searchQuery: String
) {
    val highlightBg = MaterialTheme.colorScheme.tertiaryContainer
    val highlightFg = MaterialTheme.colorScheme.onTertiaryContainer

    val filtered = remember(blocks, searchQuery) {
        if (searchQuery.isEmpty()) blocks
        else blocks.filter { block ->
            val textHit = block.text?.contains(searchQuery, ignoreCase = true) == true
            val tableHit = block.rows.any { row -> row.any { it.contains(searchQuery, ignoreCase = true) } }
            textHit || tableHit
        }
    }

    if (blocks.isEmpty()) {
        EmptyDocPlaceholder(stringResource(R.string.doc_reader_empty_document))
        return
    }
    if (filtered.isEmpty()) {
        EmptyDocPlaceholder(stringResource(R.string.doc_reader_no_matches))
        return
    }

    SelectionContainer {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (searchQuery.isNotEmpty()) {
                item(key = "match_banner") {
                    SearchMatchBadge(count = filtered.size)
                }
            }
            itemsIndexed(filtered, key = { idx, _ -> "blk_$idx" }) { _, block ->
                when (block.kind.lowercase(Locale.ROOT)) {
                    "h1" -> Text(
                        text = highlightQuery(block.text.orEmpty(), searchQuery, highlightBg, highlightFg),
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(top = 8.dp, bottom = 2.dp)
                    )
                    "h2" -> Text(
                        text = highlightQuery(block.text.orEmpty(), searchQuery, highlightBg, highlightFg),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(top = 6.dp, bottom = 2.dp)
                    )
                    "h3" -> Text(
                        text = highlightQuery(block.text.orEmpty(), searchQuery, highlightBg, highlightFg),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                    "bullet" -> Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "•",
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = highlightQuery(block.text.orEmpty(), searchQuery, highlightBg, highlightFg),
                            style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 24.sp),
                            modifier = Modifier.weight(1f)
                        )
                    }
                    "table" -> DocxTableBlock(
                        rows = block.rows,
                        searchQuery = searchQuery,
                        highlightBg = highlightBg,
                        highlightFg = highlightFg
                    )
                    else -> Text(
                        text = highlightQuery(block.text.orEmpty(), searchQuery, highlightBg, highlightFg),
                        style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 24.sp)
                    )
                }
            }
        }
    }
}

@Composable
private fun DocxTableBlock(
    rows: List<List<String>>,
    searchQuery: String,
    highlightBg: Color,
    highlightFg: Color
) {
    if (rows.isEmpty()) return
    val colCount = remember(rows) { rows.maxOfOrNull { it.size } ?: 0 }
    if (colCount == 0) return
    val borderColor = MaterialTheme.colorScheme.outlineVariant

    Surface(
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, borderColor),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
    ) {
        Column(modifier = Modifier.horizontalScroll(rememberScrollState())) {
            rows.forEachIndexed { rowIdx, row ->
                val isHeader = rowIdx == 0
                Row(
                    modifier = Modifier
                        .background(
                            when {
                                isHeader -> MaterialTheme.colorScheme.surfaceContainerHighest
                                rowIdx % 2 == 0 -> MaterialTheme.colorScheme.surfaceContainerLowest
                                else -> MaterialTheme.colorScheme.surface
                            }
                        )
                ) {
                    for (c in 0 until colCount) {
                        val cell = row.getOrElse(c) { "" }
                        Box(
                            modifier = Modifier
                                .widthIn(min = 110.dp, max = 260.dp)
                                .border(0.5.dp, borderColor)
                                .padding(horizontal = 10.dp, vertical = 8.dp)
                        ) {
                            Text(
                                text = highlightQuery(cell, searchQuery, highlightBg, highlightFg),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (isHeader) FontWeight.SemiBold else FontWeight.Normal
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SpreadsheetDocumentView(
    sheets: List<DocSheet>,
    searchQuery: String
) {
    if (sheets.isEmpty()) {
        EmptyDocPlaceholder(stringResource(R.string.doc_reader_empty_document))
        return
    }

    var selectedTabIndex by remember(sheets) { mutableIntStateOf(0) }
    val safeTab = selectedTabIndex.coerceIn(0, sheets.lastIndex)
    val sheet = sheets[safeTab]

    val highlightBg = MaterialTheme.colorScheme.tertiaryContainer
    val highlightFg = MaterialTheme.colorScheme.onTertiaryContainer

    val headerRow = sheet.rows.firstOrNull().orEmpty()
    val dataRows = remember(sheet.rows) {
        if (sheet.rows.size > 1) sheet.rows.drop(1) else emptyList()
    }
    val filteredRows = remember(dataRows, searchQuery) {
        if (searchQuery.isEmpty()) dataRows
        else dataRows.filter { row -> row.any { it.contains(searchQuery, ignoreCase = true) } }
    }
    val colCount = remember(sheet.rows) {
        sheet.rows.maxOfOrNull { it.size } ?: 0
    }
    val sharedHScroll = rememberScrollState()
    val borderColor = MaterialTheme.colorScheme.outlineVariant

    Column(modifier = Modifier.fillMaxSize()) {
        if (sheets.size > 1) {
            ScrollableTabRow(
                selectedTabIndex = safeTab,
                edgePadding = 12.dp
            ) {
                sheets.forEachIndexed { idx, s ->
                    Tab(
                        selected = idx == safeTab,
                        onClick = { selectedTabIndex = idx },
                        text = {
                            Text(
                                text = s.name.ifBlank { "Sheet ${idx + 1}" },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    )
                }
            }
        }

        // Row count & truncation metadata bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val rowBadge = if (sheet.truncated) {
                stringResource(R.string.doc_reader_sheet_truncated, sheet.rows.size, sheet.totalRows)
            } else {
                stringResource(R.string.doc_reader_sheet_rows, sheet.totalRows.coerceAtLeast(sheet.rows.size))
            }
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = if (sheet.truncated) {
                    MaterialTheme.colorScheme.tertiaryContainer
                } else {
                    MaterialTheme.colorScheme.secondaryContainer
                }
            ) {
                Text(
                    text = rowBadge,
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    color = if (sheet.truncated) {
                        MaterialTheme.colorScheme.onTertiaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    },
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
            if (searchQuery.isNotEmpty()) {
                SearchMatchBadge(count = filteredRows.size)
            }
        }
        HorizontalDivider()

        if (sheet.rows.isEmpty() || colCount == 0) {
            EmptyDocPlaceholder(stringResource(R.string.doc_reader_empty_sheet))
            return
        }

        // Pinned Header Row (synchronized horizontal scroll)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                .horizontalScroll(sharedHScroll)
        ) {
            for (c in 0 until colCount) {
                val cell = headerRow.getOrElse(c) { "" }
                Box(
                    modifier = Modifier
                        .width(136.dp)
                        .border(0.5.dp, borderColor)
                        .padding(horizontal = 10.dp, vertical = 10.dp)
                ) {
                    Text(
                        text = highlightQuery(cell, searchQuery, highlightBg, highlightFg),
                        style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        if (filteredRows.isEmpty() && searchQuery.isNotEmpty()) {
            EmptyDocPlaceholder(stringResource(R.string.doc_reader_no_matches))
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 24.dp)
            ) {
                itemsIndexed(filteredRows, key = { idx, _ -> "r_${safeTab}_$idx" }) { rowIdx, row ->
                    val bg = if (rowIdx % 2 == 0) {
                        MaterialTheme.colorScheme.surface
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerLowest
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(bg)
                            .horizontalScroll(sharedHScroll)
                    ) {
                        for (c in 0 until colCount) {
                            val cell = row.getOrElse(c) { "" }
                            Box(
                                modifier = Modifier
                                    .width(136.dp)
                                    .border(0.5.dp, borderColor)
                                    .padding(horizontal = 10.dp, vertical = 8.dp)
                            ) {
                                Text(
                                    text = highlightQuery(cell, searchQuery, highlightBg, highlightFg),
                                    style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PptxDocumentView(
    slides: List<DocSlide>,
    searchQuery: String
) {
    val highlightBg = MaterialTheme.colorScheme.tertiaryContainer
    val highlightFg = MaterialTheme.colorScheme.onTertiaryContainer

    val filtered = remember(slides, searchQuery) {
        if (searchQuery.isEmpty()) slides
        else slides.filter { sl ->
            sl.title.contains(searchQuery, ignoreCase = true) ||
                sl.lines.any { it.contains(searchQuery, ignoreCase = true) }
        }
    }

    if (slides.isEmpty()) {
        EmptyDocPlaceholder(stringResource(R.string.doc_reader_empty_document))
        return
    }
    if (filtered.isEmpty()) {
        EmptyDocPlaceholder(stringResource(R.string.doc_reader_no_matches))
        return
    }

    SelectionContainer {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (searchQuery.isNotEmpty()) {
                item(key = "slide_matches") {
                    SearchMatchBadge(count = filtered.size)
                }
            }
            items(filtered, key = { it.number }) { slide ->
                ElevatedCard(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.elevatedCardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Text(
                                text = stringResource(R.string.doc_reader_slide_label, slide.number),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                        if (slide.title.isNotBlank()) {
                            Text(
                                text = highlightQuery(slide.title, searchQuery, highlightBg, highlightFg),
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        if (slide.lines.isNotEmpty()) {
                            HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
                            slide.lines.forEach { line ->
                                if (line.isNotBlank()) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text(
                                            text = "•",
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                        Text(
                                            text = highlightQuery(line, searchQuery, highlightBg, highlightFg),
                                            style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 23.sp),
                                            modifier = Modifier.weight(1f)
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
}

private sealed class MarkdownElement {
    data class Heading(val level: Int, val text: String) : MarkdownElement()
    data class Bullet(val text: String) : MarkdownElement()
    data class Quote(val text: String) : MarkdownElement()
    data class CodeBlock(val code: String) : MarkdownElement()
    data class Paragraph(val text: String) : MarkdownElement()
}

private fun parseMarkdownElements(raw: String): List<MarkdownElement> {
    if (raw.isBlank()) return emptyList()
    val elements = mutableListOf<MarkdownElement>()
    val lines = raw.lines()
    var i = 0
    while (i < lines.size) {
        val line = lines[i]
        val trimmed = line.trim()
        when {
            trimmed.isEmpty() -> i++
            trimmed.startsWith("```") -> {
                i++
                val codeLines = mutableListOf<String>()
                while (i < lines.size && !lines[i].trim().startsWith("```")) {
                    codeLines.add(lines[i])
                    i++
                }
                if (i < lines.size) i++
                elements.add(MarkdownElement.CodeBlock(codeLines.joinToString("\n")))
            }
            trimmed.startsWith("### ") -> {
                elements.add(MarkdownElement.Heading(3, trimmed.removePrefix("### ").trim()))
                i++
            }
            trimmed.startsWith("## ") -> {
                elements.add(MarkdownElement.Heading(2, trimmed.removePrefix("## ").trim()))
                i++
            }
            trimmed.startsWith("# ") -> {
                elements.add(MarkdownElement.Heading(1, trimmed.removePrefix("# ").trim()))
                i++
            }
            trimmed.startsWith("- ") || trimmed.startsWith("* ") -> {
                elements.add(MarkdownElement.Bullet(trimmed.substring(2).trim()))
                i++
            }
            trimmed.startsWith("> ") -> {
                elements.add(MarkdownElement.Quote(trimmed.removePrefix("> ").trim()))
                i++
            }
            else -> {
                elements.add(MarkdownElement.Paragraph(trimmed))
                i++
            }
        }
    }
    return elements
}

@Composable
private fun MarkdownDocumentView(
    markdown: String,
    fallbackBlocks: List<DocBlock>,
    searchQuery: String
) {
    if (markdown.isBlank() && fallbackBlocks.isNotEmpty()) {
        DocxDocumentView(blocks = fallbackBlocks, searchQuery = searchQuery)
        return
    }
    val highlightBg = MaterialTheme.colorScheme.tertiaryContainer
    val highlightFg = MaterialTheme.colorScheme.onTertiaryContainer

    val elements = remember(markdown) { parseMarkdownElements(markdown) }
    val filtered = remember(elements, searchQuery) {
        if (searchQuery.isEmpty()) elements
        else elements.filter { el ->
            val t = when (el) {
                is MarkdownElement.Heading -> el.text
                is MarkdownElement.Bullet -> el.text
                is MarkdownElement.Quote -> el.text
                is MarkdownElement.CodeBlock -> el.code
                is MarkdownElement.Paragraph -> el.text
            }
            t.contains(searchQuery, ignoreCase = true)
        }
    }

    if (elements.isEmpty()) {
        EmptyDocPlaceholder(stringResource(R.string.doc_reader_empty_document))
        return
    }
    if (filtered.isEmpty()) {
        EmptyDocPlaceholder(stringResource(R.string.doc_reader_no_matches))
        return
    }

    SelectionContainer {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (searchQuery.isNotEmpty()) {
                item(key = "md_matches") {
                    SearchMatchBadge(count = filtered.size)
                }
            }
            itemsIndexed(filtered, key = { idx, _ -> "md_$idx" }) { _, el ->
                when (el) {
                    is MarkdownElement.Heading -> {
                        val style = when (el.level) {
                            1 -> MaterialTheme.typography.headlineMedium
                            2 -> MaterialTheme.typography.titleLarge
                            else -> MaterialTheme.typography.titleMedium
                        }
                        Text(
                            text = highlightQuery(el.text, searchQuery, highlightBg, highlightFg),
                            style = style,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(top = 6.dp)
                        )
                    }
                    is MarkdownElement.Bullet -> Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "•",
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = highlightQuery(el.text, searchQuery, highlightBg, highlightFg),
                            style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 24.sp),
                            modifier = Modifier.weight(1f)
                        )
                    }
                    is MarkdownElement.Quote -> Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(6.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerLow)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .height(22.dp)
                                .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(2.dp))
                        )
                        Text(
                            text = highlightQuery(el.text, searchQuery, highlightBg, highlightFg),
                            style = MaterialTheme.typography.bodyMedium,
                            fontStyle = FontStyle.Italic,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    is MarkdownElement.CodeBlock -> Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Box(
                            modifier = Modifier
                                .horizontalScroll(rememberScrollState())
                                .padding(12.dp)
                        ) {
                            Text(
                                text = highlightQuery(el.code, searchQuery, highlightBg, highlightFg),
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = FontFamily.Monospace,
                                    lineHeight = 19.sp
                                )
                            )
                        }
                    }
                    is MarkdownElement.Paragraph -> Text(
                        text = highlightQuery(el.text, searchQuery, highlightBg, highlightFg),
                        style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 24.sp)
                    )
                }
            }
        }
    }
}

@Composable
private fun SearchMatchBadge(count: Int) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.primaryContainer
    ) {
        Text(
            text = stringResource(R.string.doc_reader_search_matches, count),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun EmptyDocPlaceholder(message: String) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

private fun highlightQuery(
    text: String,
    query: String,
    highlightBg: Color,
    highlightFg: Color
): AnnotatedString {
    if (query.isEmpty() || text.isEmpty()) return AnnotatedString(text)
    return buildAnnotatedString {
        append(text)
        val lowerText = text.lowercase(Locale.ROOT)
        val lowerQuery = query.lowercase(Locale.ROOT)
        var startIdx = lowerText.indexOf(lowerQuery, 0)
        while (startIdx >= 0) {
            val endIdx = startIdx + lowerQuery.length
            addStyle(
                style = SpanStyle(
                    background = highlightBg,
                    color = highlightFg,
                    fontWeight = FontWeight.SemiBold
                ),
                start = startIdx,
                end = endIdx
            )
            startIdx = lowerText.indexOf(lowerQuery, endIdx)
        }
    }
}
