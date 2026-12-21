package com.rustyzip.app.ui.screens

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.OpenableColumns
import android.util.LruCache
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoFixNormal
import androidx.compose.material.icons.filled.BorderColor
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Create
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.RadioButtonChecked
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rustyzip.app.R
import com.rustyzip.app.core.DocBlock
import com.rustyzip.app.core.DocSheet
import com.rustyzip.app.core.DocSlide
import com.rustyzip.app.core.DocumentContent
import com.rustyzip.app.core.ExternalLauncher
import com.rustyzip.app.core.Formatters
import com.rustyzip.app.core.NativeEngine
import com.rustyzip.app.core.StorageModule
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Source descriptor for [DocumentReaderScreen]:
 * - [LocalFile]: direct local file on storage (0-copy)
 * - [ContentUri]: `content://` PDF opened directly into `PdfRenderer` via `ParcelFileDescriptor` (0-copy!)
 * - [ArchiveEntrySource]: entry extracted on-demand from an archive
 */
sealed class DocumentSource {
    abstract val displayName: String

    data class LocalFile(val file: File) : DocumentSource() {
        override val displayName: String get() = file.name
    }

    data class ContentUri(
        val uri: Uri,
        override val displayName: String
    ) : DocumentSource()

    data class ArchiveEntrySource(
        val archivePath: String,
        val entryPath: String,
        val entryName: String = entryPath.substringAfterLast('/'),
        val password: String? = null
    ) : DocumentSource() {
        override val displayName: String get() = entryName.ifBlank { entryPath.substringAfterLast('/') }
    }
}

// =================================================================================================
// Pure-Kotlin Testable Helpers: Viewport Tile Matrix Clamping & Markup Stroke Hit-Testing
// =================================================================================================

data class PdfTileSpec(
    val tileWidth: Int,
    val tileHeight: Int,
    val scaleX: Float,
    val scaleY: Float,
    val translateX: Float,
    val translateY: Float,
    val normLeft: Float,
    val normTop: Float,
    val normRight: Float,
    val normBottom: Float
)

object PdfViewportHelper {
    const val MIN_ZOOM = 1.0f
    const val MAX_ZOOM = 8.0f
    const val DOUBLE_TAP_ZOOM = 2.5f
    const val TILE_THRESHOLD_ZOOM = 1.35f
    const val MAX_TILE_WIDTH = 1440
    const val MAX_TILE_HEIGHT = 2160

    fun clampZoom(scale: Float): Float =
        if (scale.isNaN() || scale.isInfinite()) MIN_ZOOM else scale.coerceIn(MIN_ZOOM, MAX_ZOOM)

    fun toggleDoubleTapZoom(currentScale: Float): Float =
        if (currentScale > 1.25f) MIN_ZOOM else DOUBLE_TAP_ZOOM

    fun maxPanOffset(viewportSize: Float, contentSize: Float, scale: Float): Float {
        if (viewportSize <= 0f || contentSize <= 0f || scale <= 1.0f) return 0f
        return ((contentSize * scale) - viewportSize).coerceAtLeast(0f) / 2f
    }

    fun clampPanOffset(offset: Float, viewportSize: Float, contentSize: Float, scale: Float): Float {
        val max = maxPanOffset(viewportSize, contentSize, scale)
        return if (offset.isNaN() || offset.isInfinite()) 0f else offset.coerceIn(-max, max)
    }

    /**
     * Computes `Matrix` scale/translation parameters to render ONLY the visible viewport slice
     * of a zoomed PDF page into a bitmap capped at `[maxTileWidth] x [maxTileHeight]`.
     */
    fun computeTileSpec(
        pageWidthPts: Int,
        pageHeightPts: Int,
        pageDisplayLeftPx: Float,
        pageDisplayTopPx: Float,
        pageDisplayWidthPx: Float,
        pageDisplayHeightPx: Float,
        viewportWidthPx: Float,
        viewportHeightPx: Float,
        maxTileWidth: Int = MAX_TILE_WIDTH,
        maxTileHeight: Int = MAX_TILE_HEIGHT
    ): PdfTileSpec? {
        if (pageWidthPts <= 0 || pageHeightPts <= 0) return null
        if (pageDisplayWidthPx <= 1f || pageDisplayHeightPx <= 1f) return null
        if (viewportWidthPx <= 1f || viewportHeightPx <= 1f) return null
        if (maxTileWidth <= 0 || maxTileHeight <= 0) return null

        val visLeft = pageDisplayLeftPx.coerceAtLeast(0f)
        val visTop = pageDisplayTopPx.coerceAtLeast(0f)
        val visRight = (pageDisplayLeftPx + pageDisplayWidthPx).coerceAtMost(viewportWidthPx)
        val visBottom = (pageDisplayTopPx + pageDisplayHeightPx).coerceAtMost(viewportHeightPx)

        val visW = visRight - visLeft
        val visH = visBottom - visTop
        if (visW < 4f || visH < 4f) return null

        val fitScale = minOf(
            1f,
            maxTileWidth.toFloat() / visW,
            maxTileHeight.toFloat() / visH
        )
        val tileW = (visW * fitScale).roundToInt().coerceIn(1, maxTileWidth)
        val tileH = (visH * fitScale).roundToInt().coerceIn(1, maxTileHeight)

        val sx = (pageDisplayWidthPx / pageWidthPts.toFloat()) * fitScale
        val sy = (pageDisplayHeightPx / pageHeightPts.toFloat()) * fitScale
        val tx = (pageDisplayLeftPx - visLeft) * fitScale
        val ty = (pageDisplayTopPx - visTop) * fitScale

        val normLeft = ((visLeft - pageDisplayLeftPx) / pageDisplayWidthPx).coerceIn(0f, 1f)
        val normTop = ((visTop - pageDisplayTopPx) / pageDisplayHeightPx).coerceIn(0f, 1f)
        val normRight = ((visRight - pageDisplayLeftPx) / pageDisplayWidthPx).coerceIn(normLeft, 1f)
        val normBottom = ((visBottom - pageDisplayTopPx) / pageDisplayHeightPx).coerceIn(normTop, 1f)

        return PdfTileSpec(
            tileWidth = tileW,
            tileHeight = tileH,
            scaleX = sx,
            scaleY = sy,
            translateX = tx,
            translateY = ty,
            normLeft = normLeft,
            normTop = normTop,
            normRight = normRight,
            normBottom = normBottom
        )
    }

    /**
     * Pure-Kotlin helper that decides which PDF pages to include when exporting annotated copy:
     * all pages when `totalPages <= maxFullExportPages`, otherwise annotated pages only.
     */
    fun selectPagesForExport(
        totalPages: Int,
        annotatedPageIndices: Collection<Int>,
        maxFullExportPages: Int = 25
    ): List<Int> {
        if (totalPages <= 0) return emptyList()
        return if (totalPages <= maxFullExportPages) {
            (0 until totalPages).toList()
        } else {
            annotatedPageIndices
                .filter { it in 0 until totalPages }
                .distinct()
                .sorted()
        }
    }
}

enum class PdfMarkupTool { PEN, HIGHLIGHTER, LASER, ERASER }

enum class PdfStrokeThickness(val baseNormalizedWidth: Float) {
    THIN(0.0035f),
    MEDIUM(0.0065f),
    THICK(0.012f)
}

data class PdfStrokePoint(
    val x: Float,
    val y: Float,
    val pressure: Float = 1.0f
)

data class PdfStroke(
    val id: Long,
    val tool: PdfMarkupTool,
    val colorArgb: Int,
    val thickness: PdfStrokeThickness,
    val points: List<PdfStrokePoint>
)

object PdfMarkupHelper {
    const val HIGHLIGHTER_ALPHA = 0.35f
    const val LASER_COLOR_ARGB = 0xFFEF4444.toInt()
    const val LASER_FADE_MS = 2000L

    val PALETTE_ARGB: List<Int> = listOf(
        0xFFEF4444.toInt(), // Red
        0xFFFACC15.toInt(), // Yellow
        0xFF3B82F6.toInt(), // Blue
        0xFF22C55E.toInt(), // Green
        0xFF111827.toInt()  // Black
    )

    fun clampPressure(rawPressure: Float): Float =
        if (rawPressure.isNaN() || rawPressure.isInfinite() || rawPressure <= 0f) {
            1.0f
        } else {
            rawPressure.coerceIn(0.3f, 1.5f)
        }

    fun strokeBaseWidthPx(
        tool: PdfMarkupTool,
        thickness: PdfStrokeThickness,
        pageWidthPx: Float
    ): Float {
        val multiplier = when (tool) {
            PdfMarkupTool.HIGHLIGHTER -> 3.2f
            PdfMarkupTool.LASER -> 1.4f
            else -> 1.0f
        }
        return (thickness.baseNormalizedWidth * multiplier * pageWidthPx).coerceAtLeast(1f)
    }

    fun pointToSegmentDistance(
        px: Float,
        py: Float,
        ax: Float,
        ay: Float,
        bx: Float,
        by: Float
    ): Float {
        val dx = bx - ax
        val dy = by - ay
        val lenSq = dx * dx + dy * dy
        if (lenSq <= 1e-12f) {
            return hypot(px - ax, py - ay)
        }
        val t = (((px - ax) * dx + (py - ay) * dy) / lenSq).coerceIn(0f, 1f)
        val projX = ax + t * dx
        val projY = ay + t * dy
        return hypot(px - projX, py - projY)
    }

    fun hitTestStroke(
        stroke: PdfStroke,
        nx: Float,
        ny: Float,
        hitRadiusNorm: Float = 0.025f,
        heightOverWidth: Float = 1.414f
    ): Boolean {
        if (stroke.points.isEmpty()) return false
        val extra = when (stroke.tool) {
            PdfMarkupTool.HIGHLIGHTER -> stroke.thickness.baseNormalizedWidth * 1.6f
            else -> stroke.thickness.baseNormalizedWidth * 0.6f
        }
        val threshold = hitRadiusNorm + extra
        val sy = heightOverWidth.coerceAtLeast(0.1f)
        val qx = nx
        val qy = ny * sy
        if (stroke.points.size == 1) {
            val p = stroke.points[0]
            return hypot(qx - p.x, qy - p.y * sy) <= threshold
        }
        for (i in 0 until stroke.points.lastIndex) {
            val a = stroke.points[i]
            val b = stroke.points[i + 1]
            if (pointToSegmentDistance(qx, qy, a.x, a.y * sy, b.x, b.y * sy) <= threshold) {
                return true
            }
        }
        return false
    }

    fun eraseAt(
        strokes: List<PdfStroke>,
        nx: Float,
        ny: Float,
        hitRadiusNorm: Float = 0.025f,
        heightOverWidth: Float = 1.414f
    ): List<PdfStroke> = strokes.filterNot {
        hitTestStroke(it, nx, ny, hitRadiusNorm, heightOverWidth)
    }

    fun laserFadeAlpha(createdAtMs: Long, nowMs: Long, durationMs: Long = LASER_FADE_MS): Float {
        if (durationMs <= 0L) return 0f
        val age = (nowMs - createdAtMs).coerceAtLeast(0L)
        if (age >= durationMs) return 0f
        return (1f - age.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    }
}

// =================================================================================================
// Last-Read Page Persistence (SharedPreferences LRU, max 60 entries)
// =================================================================================================

private object DocReaderPrefs {
    private const val PREFS_NAME = "rustyzip_doc_reader_prefs"
    private const val KEY_ORDER = "_lru_order"
    private const val KEY_PREFIX = "page_"
    private const val MAX_ENTRIES = 60

    private fun entryKey(displayName: String, pageCount: Int): String = "${displayName}_$pageCount"

    fun loadLastPage(context: Context, displayName: String, pageCount: Int): Int {
        if (pageCount <= 1) return 0
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val saved = prefs.getInt(KEY_PREFIX + entryKey(displayName, pageCount), 0)
        return saved.coerceIn(0, pageCount - 1)
    }

    fun saveLastPage(context: Context, displayName: String, pageCount: Int, pageIndex: Int) {
        if (pageCount <= 1) return
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val k = entryKey(displayName, pageCount)
        val existingOrder = prefs.getString(KEY_ORDER, "")
            .orEmpty()
            .split('\n')
            .filter { it.isNotEmpty() && it != k }
            .toMutableList()
        existingOrder.add(k)
        val editor = prefs.edit()
        while (existingOrder.size > MAX_ENTRIES) {
            val oldest = existingOrder.removeAt(0)
            editor.remove(KEY_PREFIX + oldest)
        }
        editor.putInt(KEY_PREFIX + k, pageIndex.coerceIn(0, pageCount - 1))
        editor.putString(KEY_ORDER, existingOrder.joinToString("\n"))
        editor.apply()
    }
}

// =================================================================================================
// Internal PDF Engine Models & Safe Bitmap Rendering
// =================================================================================================

private class PdfSession(
    val pfd: ParcelFileDescriptor,
    val renderer: PdfRenderer,
    val pageCount: Int,
    val sizeBytes: Long
) {
    @Volatile
    var closed: Boolean = false
}

private data class PdfPageUnscaledBounds(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float
)

private data class PdfRenderedTile(
    val pageIndex: Int,
    val bitmap: Bitmap,
    val normLeft: Float,
    val normTop: Float,
    val normRight: Float,
    val normBottom: Float
)

private data class LaserStrokeEntry(
    val stroke: PdfStroke,
    val createdAtMs: Long
)

private const val PASS1_PREVIEW_WIDTH = 540

private fun renderPdfPageToBitmap(
    page: PdfRenderer.Page,
    width: Int,
    height: Int,
    matrix: Matrix? = null
): Bitmap {
    val safeW = width.coerceAtLeast(1)
    val safeH = height.coerceAtLeast(1)
    return try {
        val bmp = Bitmap.createBitmap(safeW, safeH, Bitmap.Config.RGB_565)
        Canvas(bmp).drawColor(AndroidColor.WHITE)
        page.render(bmp, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        bmp
    } catch (_: IllegalArgumentException) {
        val bmp = Bitmap.createBitmap(safeW, safeH, Bitmap.Config.ARGB_8888)
        Canvas(bmp).drawColor(AndroidColor.WHITE)
        page.render(bmp, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        bmp
    }
}

private fun buildNightInvertColorFilter(): ColorFilter {
    // Maps white (255,255,255) -> gentle dark #16171A (22,23,26) and black -> soft off-white (230,231,234)
    val scale = -208f / 255f
    return ColorFilter.colorMatrix(
        ColorMatrix(
            floatArrayOf(
                scale, 0f, 0f, 0f, 230f,
                0f, scale, 0f, 0f, 231f,
                0f, 0f, scale, 0f, 234f,
                0f, 0f, 0f, 1f, 0f
            )
        )
    )
}

private fun queryUriSize(context: Context, uri: Uri): Long {
    return runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (idx >= 0 && !cursor.isNull(idx)) cursor.getLong(idx) else 0L
            } else 0L
        } ?: 0L
    }.getOrDefault(0L)
}

// =================================================================================================
// Main DocumentReaderScreen Composable
// =================================================================================================

@OptIn(ExperimentalMaterial3Api::class, ExperimentalCoroutinesApi::class)
@Composable
fun DocumentReaderScreen(
    source: DocumentSource,
    onClose: () -> Unit,
    onOpenExternally: (File) -> Unit,
    onSendToPc: ((File) -> Unit)? = null,
    onCompressDocument: ((File) -> Unit)? = null,
    onMoveFile: ((File) -> Unit)? = null,
    onSaveCopy: ((sourceUri: Uri?, sourceFile: File?, displayName: String) -> Unit)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val isPdf = remember(source.displayName) { NativeEngine.isPdfName(source.displayName) }

    var showSearch by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var showInfoDialog by remember { mutableStateOf(false) }
    var isChromeVisible by remember(source) { mutableStateOf(true) }
    var isNightMode by remember(source) { mutableStateOf(false) }
    var isMarkupMode by remember(source) { mutableStateOf(false) }
    var isExporting by remember { mutableStateOf(false) }
    var isPreparingAction by remember { mutableStateOf(false) }

    // Extracted temp file & directory (for archive sources or on-demand ContentUri staging)
    var extractedTempDir by remember(source) { mutableStateOf<File?>(null) }
    var externalReadyFile by remember(source) {
        mutableStateOf((source as? DocumentSource.LocalFile)?.file)
    }
    var knownSizeBytes by remember(source) {
        mutableLongStateOf((source as? DocumentSource.LocalFile)?.file?.length() ?: 0L)
    }

    // PDF state (cache is NOT evicted on zoom — only on dispose!)
    val pdfRenderDispatcher = remember { Dispatchers.IO.limitedParallelism(1) }
    val pdfRenderMutex = remember { Mutex() }
    val pdfPageCache = remember(source) {
        object : LruCache<Int, Bitmap>(5) {
            override fun sizeOf(key: Int, value: Bitmap): Int = 1
        }
    }
    var pdfSession by remember(source) { mutableStateOf<PdfSession?>(null) }
    var showJumpDialog by remember { mutableStateOf(false) }

    // Office / Markdown state
    var docContent by remember(source) { mutableStateOf<DocumentContent?>(null) }

    // Common loading & error state
    var isLoading by remember(source) { mutableStateOf(true) }
    var loadingMessage by remember(source) { mutableStateOf("") }
    var errorMessage by remember(source) { mutableStateOf<String?>(null) }

    var exportedFileBanner by remember { mutableStateOf<Pair<File, Int?>?>(null) }

    // Ensure chrome stays visible while drawing in Markup mode
    LaunchedEffect(isMarkupMode) {
        if (isMarkupMode) {
            isChromeVisible = true
        }
    }

    // Load document (zero-copy ContentUri PDF, LocalFile PDF, ArchiveEntrySource, or Office/Markdown)
    LaunchedEffect(source) {
        isLoading = true
        errorMessage = null
        docContent = null
        pdfSession = null

        if (isPdf) {
            loadingMessage = if (source is DocumentSource.ArchiveEntrySource) {
                context.getString(R.string.doc_reader_extracting_from_archive)
            } else {
                context.getString(R.string.doc_reader_loading)
            }

            val opened: Result<PdfSession>? = when (source) {
                is DocumentSource.ContentUri -> {
                    // ZERO-COPY direct open into PdfRenderer — 0 bytes copied!
                    withContext(pdfRenderDispatcher) {
                        pdfRenderMutex.withLock {
                            runCatching {
                                val pfd = context.contentResolver.openFileDescriptor(source.uri, "r")
                                    ?: throw IllegalStateException("Cannot open file descriptor for URI")
                                try {
                                    val size = pfd.statSize.takeIf { it > 0L }
                                        ?: queryUriSize(context, source.uri)
                                    val renderer = PdfRenderer(pfd)
                                    PdfSession(
                                        pfd = pfd,
                                        renderer = renderer,
                                        pageCount = renderer.pageCount,
                                        sizeBytes = size
                                    )
                                } catch (t: Throwable) {
                                    runCatching { pfd.close() }
                                    throw t
                                }
                            }
                        }
                    }
                }
                is DocumentSource.LocalFile -> {
                    withContext(pdfRenderDispatcher) {
                        pdfRenderMutex.withLock {
                            runCatching {
                                val pfd = ParcelFileDescriptor.open(source.file, ParcelFileDescriptor.MODE_READ_ONLY)
                                try {
                                    val renderer = PdfRenderer(pfd)
                                    PdfSession(
                                        pfd = pfd,
                                        renderer = renderer,
                                        pageCount = renderer.pageCount,
                                        sizeBytes = source.file.length()
                                    )
                                } catch (t: Throwable) {
                                    runCatching { pfd.close() }
                                    throw t
                                }
                            }
                        }
                    }
                }
                is DocumentSource.ArchiveEntrySource -> {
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
                        val extracted = File(res.extractedPath)
                        externalReadyFile = extracted
                        knownSizeBytes = extracted.length()
                        withContext(pdfRenderDispatcher) {
                            pdfRenderMutex.withLock {
                                runCatching {
                                    val pfd = ParcelFileDescriptor.open(extracted, ParcelFileDescriptor.MODE_READ_ONLY)
                                    try {
                                        val renderer = PdfRenderer(pfd)
                                        PdfSession(
                                            pfd = pfd,
                                            renderer = renderer,
                                            pageCount = renderer.pageCount,
                                            sizeBytes = extracted.length()
                                        )
                                    } catch (t: Throwable) {
                                        runCatching { pfd.close() }
                                        throw t
                                    }
                                }
                            }
                        }
                    } else {
                        errorMessage = res.error ?: context.getString(R.string.doc_reader_open_failed)
                        null
                    }
                }
            }

            opened?.onSuccess { session ->
                pdfSession = session
                if (session.sizeBytes > 0L) knownSizeBytes = session.sizeBytes
            }?.onFailure { err ->
                errorMessage = if (err is SecurityException) {
                    context.getString(R.string.doc_reader_pdf_protected_error)
                } else {
                    context.getString(
                        R.string.doc_reader_pdf_open_error,
                        err.message ?: context.getString(R.string.doc_reader_open_failed)
                    )
                }
            }
            isLoading = false
        } else {
            loadingMessage = context.getString(R.string.doc_reader_loading)
            val parsed = when (source) {
                is DocumentSource.LocalFile -> {
                    knownSizeBytes = source.file.length()
                    NativeEngine.parseDocument(source.file.absolutePath)
                }
                is DocumentSource.ArchiveEntrySource -> NativeEngine.parseArchiveDocument(
                    archivePath = source.archivePath,
                    entryPath = source.entryPath,
                    password = source.password
                )
                is DocumentSource.ContentUri -> {
                    val staged = withContext(Dispatchers.IO) {
                        val tempDir = File(
                            context.cacheDir,
                            "doc_preview/${System.currentTimeMillis()}_${source.uri.hashCode()}"
                        ).apply { mkdirs() }
                        extractedTempDir = tempDir
                        val target = StorageModule.uniqueTarget(tempDir, source.displayName)
                        runCatching {
                            context.contentResolver.openInputStream(source.uri)?.use { input ->
                                FileOutputStream(target).use { output -> input.copyTo(output) }
                            }
                            if (target.exists()) target else null
                        }.getOrNull()
                    }
                    if (staged != null) {
                        externalReadyFile = staged
                        knownSizeBytes = staged.length()
                        NativeEngine.parseDocument(staged.absolutePath)
                    } else {
                        DocumentContent(ok = false, error = context.getString(R.string.doc_reader_open_failed))
                    }
                }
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

    suspend fun resolveWorkingFileForAction(): File? {
        val ready = externalReadyFile
        if (ready != null && ready.exists()) return ready

        return when (source) {
            is DocumentSource.LocalFile -> source.file.takeIf { it.exists() }
            is DocumentSource.ArchiveEntrySource -> {
                isPreparingAction = true
                try {
                    val tempDir = extractedTempDir ?: File(
                        context.cacheDir,
                        "doc_preview/${System.currentTimeMillis()}_${source.archivePath.hashCode()}"
                    ).apply {
                        mkdirs()
                        extractedTempDir = this
                    }
                    val res = NativeEngine.extractSingleEntry(
                        archivePath = source.archivePath,
                        entryPath = source.entryPath,
                        destDir = tempDir.absolutePath,
                        password = source.password
                    )
                    val extracted = res.extractedPath?.let(::File)
                    if (res.ok && extracted != null && extracted.exists()) {
                        externalReadyFile = extracted
                        if (knownSizeBytes <= 0L) knownSizeBytes = extracted.length()
                        extracted
                    } else {
                        Toast.makeText(
                            context,
                            res.error ?: context.getString(R.string.doc_reader_open_failed),
                            Toast.LENGTH_SHORT
                        ).show()
                        null
                    }
                } finally {
                    isPreparingAction = false
                }
            }
            is DocumentSource.ContentUri -> {
                isPreparingAction = true
                try {
                    val staged = withContext(Dispatchers.IO) {
                        val tempDir = extractedTempDir ?: File(
                            context.cacheDir,
                            "doc_preview/${System.currentTimeMillis()}_${source.uri.hashCode()}"
                        ).apply {
                            mkdirs()
                            extractedTempDir = this
                        }
                        val target = StorageModule.uniqueTarget(tempDir, source.displayName)
                        runCatching {
                            context.contentResolver.openInputStream(source.uri)?.use { input ->
                                FileOutputStream(target).use { output -> input.copyTo(output) }
                            }
                            if (target.exists() && target.length() > 0L) target else null
                        }.getOrNull()
                    }
                    if (staged != null) {
                        externalReadyFile = staged
                        if (knownSizeBytes <= 0L) knownSizeBytes = staged.length()
                    } else {
                        Toast.makeText(
                            context,
                            context.getString(R.string.doc_reader_open_failed),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    staged
                } finally {
                    isPreparingAction = false
                }
            }
        }
    }

    fun triggerOpenExternally() {
        if (source is DocumentSource.ContentUri) {
            val mime = if (isPdf) "application/pdf" else "*/*"
            ExternalLauncher.openUriExternally(context, source.uri, mime, source.displayName)
                .onFailure {
                    Toast.makeText(
                        context,
                        context.getString(R.string.doc_reader_open_failed),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            return
        }
        scope.launch {
            val file = resolveWorkingFileForAction() ?: return@launch
            onOpenExternally(file)
        }
    }

    fun triggerShare() {
        if (source is DocumentSource.ContentUri) {
            val mime = if (isPdf) "application/pdf" else "*/*"
            ExternalLauncher.shareUri(context, source.uri, mime, source.displayName)
                .onFailure {
                    Toast.makeText(
                        context,
                        it.message ?: context.getString(R.string.doc_reader_open_failed),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            return
        }
        scope.launch {
            val file = resolveWorkingFileForAction() ?: return@launch
            ExternalLauncher.shareFile(context, file).onFailure {
                Toast.makeText(
                    context,
                    it.message ?: context.getString(R.string.doc_reader_open_failed),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    BackHandler {
        when {
            showOverflowMenu -> showOverflowMenu = false
            showInfoDialog -> showInfoDialog = false
            isMarkupMode -> isMarkupMode = false
            showSearch -> {
                showSearch = false
                searchQuery = ""
            }
            else -> onClose()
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

    val topBarContent: @Composable () -> Unit = {
        TopAppBar(
            colors = if (isPdf && isNightMode) {
                TopAppBarDefaults.topAppBarColors(
                    containerColor = Color(0xEE111215),
                    titleContentColor = Color(0xFFE6E7EA),
                    navigationIconContentColor = Color(0xFFE6E7EA),
                    actionIconContentColor = Color(0xFFE6E7EA)
                )
            } else {
                TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f)
                )
            },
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
                            color = if (isPdf && isNightMode) Color(0xFF9EA3AE)
                            else MaterialTheme.colorScheme.onSurfaceVariant,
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
                if (isPdf && pdfSession != null) {
                    IconButton(onClick = { isNightMode = !isNightMode }) {
                        Icon(
                            imageVector = if (isNightMode) Icons.Default.LightMode else Icons.Outlined.DarkMode,
                            contentDescription = stringResource(R.string.doc_reader_night_mode)
                        )
                    }
                    IconButton(onClick = { isMarkupMode = !isMarkupMode }) {
                        Icon(
                            imageVector = if (isMarkupMode) Icons.Default.Edit else Icons.Outlined.Edit,
                            contentDescription = stringResource(R.string.doc_reader_markup),
                            tint = if (isMarkupMode) MaterialTheme.colorScheme.primary
                            else if (isPdf && isNightMode) Color(0xFFE6E7EA)
                            else MaterialTheme.colorScheme.onSurface
                        )
                    }
                } else if (!isPdf && docContent != null) {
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

                Box {
                    IconButton(onClick = { showOverflowMenu = true }) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = stringResource(R.string.action_more)
                        )
                    }
                    DropdownMenu(
                        expanded = showOverflowMenu,
                        onDismissRequest = { showOverflowMenu = false }
                    ) {
                        if (onSendToPc != null) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.doc_reader_menu_send_to_pc)) },
                                leadingIcon = { Icon(Icons.Rounded.Computer, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    scope.launch {
                                        val file = resolveWorkingFileForAction() ?: return@launch
                                        onSendToPc(file)
                                    }
                                }
                            )
                        }
                        if (onCompressDocument != null) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.doc_reader_menu_compress)) },
                                leadingIcon = { Icon(Icons.Default.FolderZip, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    scope.launch {
                                        val file = resolveWorkingFileForAction() ?: return@launch
                                        onCompressDocument(file)
                                    }
                                }
                            )
                        }
                        if (source is DocumentSource.LocalFile && onMoveFile != null) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.doc_reader_menu_move_to_folder)) },
                                leadingIcon = { Icon(Icons.AutoMirrored.Filled.DriveFileMove, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    onMoveFile(source.file)
                                }
                            )
                        } else if (source !is DocumentSource.LocalFile && onSaveCopy != null) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.doc_reader_menu_save_copy)) },
                                leadingIcon = { Icon(Icons.Default.SaveAlt, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    when (source) {
                                        is DocumentSource.ContentUri -> {
                                            onSaveCopy(source.uri, null, source.displayName)
                                        }
                                        is DocumentSource.ArchiveEntrySource -> {
                                            scope.launch {
                                                val file = resolveWorkingFileForAction() ?: return@launch
                                                onSaveCopy(null, file, source.displayName)
                                            }
                                        }
                                        else -> Unit
                                    }
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.doc_reader_menu_share)) },
                            leadingIcon = { Icon(Icons.Default.Share, contentDescription = null) },
                            onClick = {
                                showOverflowMenu = false
                                triggerShare()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.doc_reader_open_external)) },
                            leadingIcon = { Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null) },
                            onClick = {
                                showOverflowMenu = false
                                triggerOpenExternally()
                            }
                        )
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.doc_reader_menu_info)) },
                            leadingIcon = { Icon(Icons.Outlined.Info, contentDescription = null) },
                            onClick = {
                                showOverflowMenu = false
                                showInfoDialog = true
                            }
                        )
                    }
                }
            }
        )
    }

    if (isPdf && !isLoading && errorMessage == null && pdfSession != null) {
        // Full-bleed immersive PDF layout (TopAppBar overlays content so tap-to-hide has zero reflow!)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(if (isNightMode) Color(0xFF0D0E10) else MaterialTheme.colorScheme.surfaceContainerLowest)
        ) {
            HeavyPdfViewer(
                source = source,
                session = pdfSession!!,
                pageCache = pdfPageCache,
                renderDispatcher = pdfRenderDispatcher,
                renderMutex = pdfRenderMutex,
                isNightMode = isNightMode,
                isChromeVisible = isChromeVisible,
                onToggleChrome = {
                    if (!isMarkupMode) {
                        isChromeVisible = !isChromeVisible
                    }
                },
                isMarkupMode = isMarkupMode,
                isExporting = isExporting,
                onExportStateChange = { isExporting = it },
                onExportResult = { outFile, annotatedOnlyCount ->
                    val msg = if (annotatedOnlyCount != null) {
                        context.getString(R.string.doc_reader_markup_export_annotated_only, outFile.name, annotatedOnlyCount)
                    } else {
                        context.getString(R.string.doc_reader_markup_export_saved, outFile.name)
                    }
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                    exportedFileBanner = outFile to annotatedOnlyCount
                },
                showJumpDialog = showJumpDialog,
                onShowJumpDialogChange = { showJumpDialog = it }
            )

            // Auto-dismiss exported PDF banner after 8s
            LaunchedEffect(exportedFileBanner) {
                if (exportedFileBanner != null) {
                    delay(8000L)
                    exportedFileBanner = null
                }
            }

            // Sleek toast-style banner with BOTH Open and Share actions for exported annotated PDF
            AnimatedVisibility(
                visible = exportedFileBanner != null,
                enter = slideInVertically(tween(200)) { -it } + fadeIn(tween(160)),
                exit = slideOutVertically(tween(160)) { -it } + fadeOut(tween(140)),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = if (isChromeVisible) 68.dp else 14.dp, start = 14.dp, end = 14.dp)
            ) {
                exportedFileBanner?.let { (outFile, annotatedOnlyCount) ->
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        tonalElevation = 8.dp,
                        shadowElevation = 8.dp,
                        color = MaterialTheme.colorScheme.inverseSurface
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = if (annotatedOnlyCount != null) {
                                    stringResource(R.string.doc_reader_markup_export_annotated_only, outFile.name, annotatedOnlyCount)
                                } else {
                                    stringResource(R.string.doc_reader_markup_export_saved, outFile.name)
                                },
                                color = MaterialTheme.colorScheme.inverseOnSurface,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            TextButton(
                                onClick = {
                                    exportedFileBanner = null
                                    onOpenExternally(outFile)
                                }
                            ) {
                                Text(
                                    text = stringResource(R.string.action_open),
                                    color = MaterialTheme.colorScheme.inversePrimary
                                )
                            }
                            TextButton(
                                onClick = {
                                    exportedFileBanner = null
                                    ExternalLauncher.shareFile(context, outFile).onFailure {
                                        Toast.makeText(
                                            context,
                                            it.message ?: context.getString(R.string.doc_reader_open_failed),
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                            ) {
                                Text(
                                    text = stringResource(R.string.action_share),
                                    color = MaterialTheme.colorScheme.inversePrimary
                                )
                            }
                            IconButton(
                                onClick = { exportedFileBanner = null },
                                modifier = Modifier.size(30.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = stringResource(R.string.action_close),
                                    tint = MaterialTheme.colorScheme.inverseOnSurface,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = isChromeVisible,
                enter = slideInVertically(tween(220)) { -it } + fadeIn(tween(180)),
                exit = slideOutVertically(tween(180)) { -it } + fadeOut(tween(150)),
                modifier = Modifier.align(Alignment.TopCenter)
            ) {
                Surface(
                    shadowElevation = 2.dp,
                    color = if (isNightMode) Color(0xEE111215) else MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                    modifier = Modifier.statusBarsPadding()
                ) {
                    topBarContent()
                }
            }

            if (isPreparingAction || isExporting) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.25f)),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        tonalElevation = 6.dp
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            Text(
                                text = stringResource(
                                    if (isExporting) R.string.doc_reader_markup_exporting
                                    else R.string.doc_reader_preparing_file
                                ),
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                }
            }
        }
    } else {
        Scaffold(
            topBar = topBarContent,
            snackbarHost = { SnackbarHost(snackbarHostState) }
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
                if (isPreparingAction) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.25f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            tonalElevation = 6.dp
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                Text(
                                    text = stringResource(R.string.doc_reader_preparing_file),
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showInfoDialog) {
        DocumentInfoDialog(
            source = source,
            titleText = titleText,
            sizeBytes = knownSizeBytes,
            pdfPageCount = pdfSession?.pageCount,
            docContent = docContent,
            onDismiss = { showInfoDialog = false }
        )
    }
}

@Composable
private fun DocumentInfoDialog(
    source: DocumentSource,
    titleText: String,
    sizeBytes: Long,
    pdfPageCount: Int?,
    docContent: DocumentContent?,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val sourceLabel = remember(source) {
        when (source) {
            is DocumentSource.LocalFile -> StorageModule.relativePath(source.file)
            is DocumentSource.ContentUri -> context.getString(
                R.string.doc_reader_info_source_content,
                source.uri.authority ?: "content"
            )
            is DocumentSource.ArchiveEntrySource -> context.getString(
                R.string.doc_reader_info_source_archive,
                File(source.archivePath).name
            )
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Outlined.Info, contentDescription = null) },
        title = { Text(stringResource(R.string.doc_reader_info_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DocInfoRow(stringResource(R.string.doc_reader_info_name), titleText)
                if (sizeBytes > 0L) {
                    DocInfoRow(stringResource(R.string.doc_reader_info_size), Formatters.formatSize(sizeBytes))
                }
                if (pdfPageCount != null) {
                    DocInfoRow(stringResource(R.string.doc_reader_info_pages), pdfPageCount.toString())
                } else if (docContent != null) {
                    when {
                        docContent.sheets.isNotEmpty() -> {
                            DocInfoRow(stringResource(R.string.doc_reader_info_sheets), docContent.sheets.size.toString())
                        }
                        docContent.slides.isNotEmpty() -> {
                            DocInfoRow(stringResource(R.string.doc_reader_info_slides), docContent.slides.size.toString())
                        }
                    }
                }
                DocInfoRow(stringResource(R.string.doc_reader_info_source), sourceLabel)
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_close))
            }
        }
    )
}

@Composable
private fun DocInfoRow(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium
        )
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
// Ultra-Fast PDF Engine: Continuous 1×–8× Zoom, 2-Pass Progressive, Matrix Tile HD, Night Mode & Markup
// =================================================================================================

@Composable
private fun HeavyPdfViewer(
    source: DocumentSource,
    session: PdfSession,
    pageCache: LruCache<Int, Bitmap>,
    renderDispatcher: CoroutineDispatcher,
    renderMutex: Mutex,
    isNightMode: Boolean,
    isChromeVisible: Boolean,
    onToggleChrome: () -> Unit,
    isMarkupMode: Boolean,
    isExporting: Boolean,
    onExportStateChange: (Boolean) -> Unit,
    onExportResult: (File, Int?) -> Unit,
    showJumpDialog: Boolean,
    onShowJumpDialogChange: (Boolean) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val viewConfig = LocalViewConfiguration.current

    // Restore last read page for this document (max 60 entries LRU in SharedPreferences)
    val initialPage = remember(source.displayName, session.pageCount) {
        DocReaderPrefs.loadLastPage(context, source.displayName, session.pageCount)
    }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = initialPage)

    val screenWidthPx = remember(configuration.screenWidthDp, density) {
        with(density) { configuration.screenWidthDp.dp.toPx().roundToInt() }
    }
    val baseRenderWidth = remember(screenWidthPx) {
        screenWidthPx.coerceIn(1080, 1440)
    }
    val horizontalPadPx = remember(density) { with(density) { 10.dp.toPx() } }
    val doubleTapSlopPx = remember(density) { with(density) { 48.dp.toPx() } }
    val touchSlopPx = viewConfig.touchSlop

    val pageAspectRatios = remember(session) { mutableStateMapOf<Int, Float>() }
    val pageBoundsMap = remember(session) { mutableStateMapOf<Int, PdfPageUnscaledBounds>() }

    // Continuous smooth GPU zoom & pan state (1.0f .. 8.0f)
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    var visualScale by remember(session) { mutableFloatStateOf(1.0f) }
    var panX by remember(session) { mutableFloatStateOf(0f) }
    var panY by remember(session) { mutableFloatStateOf(0f) }
    var zoomAnimJob by remember { mutableStateOf<Job?>(null) }
    var singleTapJob by remember { mutableStateOf<Job?>(null) }
    var lastTapTimeMs by remember { mutableLongStateOf(0L) }
    var lastTapPos by remember { mutableStateOf(Offset.Zero) }

    // HD Viewport Tile state (vector re-rendered via Matrix 150ms after settling when scale > 1.35f)
    var activeTile by remember(session) { mutableStateOf<PdfRenderedTile?>(null) }

    // Smart Night Mode GPU ColorMatrix (zero CPU overhead!)
    val nightColorFilter = remember(isNightMode) {
        if (isNightMode) buildNightInvertColorFilter() else null
    }

    // Markup & Stylus state
    var activeTool by remember { mutableStateOf(PdfMarkupTool.PEN) }
    var activeColorArgb by remember { mutableIntStateOf(PdfMarkupHelper.PALETTE_ARGB.first()) }
    var activeThickness by remember { mutableStateOf(PdfStrokeThickness.MEDIUM) }
    var stylusOnlyMode by remember { mutableStateOf(false) }
    var hasAutoEnabledStylus by remember { mutableStateOf(false) }
    var nextStrokeId by remember { mutableLongStateOf(1L) }

    val strokesByPage = remember(session) { mutableStateMapOf<Int, List<PdfStroke>>() }
    val undoStacks = remember(session) { mutableStateMapOf<Int, List<List<PdfStroke>>>() }
    val redoStacks = remember(session) { mutableStateMapOf<Int, List<List<PdfStroke>>>() }
    val laserByPage = remember(session) { mutableStateMapOf<Int, List<LaserStrokeEntry>>() }
    var laserNowMs by remember { mutableLongStateOf(SystemClock.uptimeMillis()) }

    val currentPageIndex by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex.coerceIn(0, (session.pageCount - 1).coerceAtLeast(0))
        }
    }

    // Auto-save last read page (debounced + onDispose)
    LaunchedEffect(currentPageIndex, source.displayName, session.pageCount) {
        delay(300L)
        DocReaderPrefs.saveLastPage(context, source.displayName, session.pageCount, currentPageIndex)
    }
    DisposableEffect(source.displayName, session.pageCount) {
        onDispose {
            DocReaderPrefs.saveLastPage(context, source.displayName, session.pageCount, currentPageIndex)
        }
    }

    // Coroutine timer fading out laser pointer strokes smoothly over ~2s
    val hasActiveLaser by remember {
        derivedStateOf { laserByPage.values.any { it.isNotEmpty() } }
    }
    LaunchedEffect(hasActiveLaser) {
        if (!hasActiveLaser) return@LaunchedEffect
        while (true) {
            val now = SystemClock.uptimeMillis()
            laserNowMs = now
            var anyRemaining = false
            val expiredPages = mutableListOf<Int>()
            for ((pg, entries) in laserByPage.entries) {
                val kept = entries.filter { now - it.createdAtMs < PdfMarkupHelper.LASER_FADE_MS }
                if (kept.size != entries.size) {
                    if (kept.isEmpty()) expiredPages.add(pg) else laserByPage[pg] = kept
                }
                if (kept.isNotEmpty()) anyRemaining = true
            }
            expiredPages.forEach { laserByPage.remove(it) }
            if (!anyRemaining) break
            delay(32L)
        }
    }

    // Smoothly animate zoom/pan (for double-tap toggle and +/- buttons)
    fun animateZoomTo(targetScale: Float, focusViewportPos: Offset? = null) {
        zoomAnimJob?.cancel()
        val startScale = visualScale
        val startPanX = panX
        val startPanY = panY
        val clampedTarget = PdfViewportHelper.clampZoom(targetScale)
        val vw = viewportSize.width.toFloat()
        val vh = viewportSize.height.toFloat()
        val endPanX: Float
        val endPanY: Float
        if (clampedTarget <= 1.02f || vw <= 0f || vh <= 0f) {
            endPanX = 0f
            endPanY = 0f
        } else {
            val focus = focusViewportPos ?: Offset(vw / 2f, vh / 2f)
            val ratio = clampedTarget / startScale.coerceAtLeast(0.01f)
            val cx = vw / 2f
            val cy = vh / 2f
            val rawX = (startPanX - (focus.x - cx)) * ratio + (focus.x - cx)
            val rawY = (startPanY - (focus.y - cy)) * ratio + (focus.y - cy)
            endPanX = PdfViewportHelper.clampPanOffset(rawX, vw, vw, clampedTarget)
            endPanY = PdfViewportHelper.clampPanOffset(rawY, vh, vh, clampedTarget)
        }
        zoomAnimJob = scope.launch {
            animate(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing)
            ) { t, _ ->
                visualScale = startScale + (clampedTarget - startScale) * t
                panX = startPanX + (endPanX - startPanX) * t
                panY = startPanY + (endPanY - startPanY) * t
            }
            if (clampedTarget <= 1.02f) {
                visualScale = 1.0f
                panX = 0f
                panY = 0f
            }
        }
    }

    // Debounced HD Viewport Tile Vector Re-Rendering (150ms after gesture settles when visualScale > 1.35f)
    LaunchedEffect(
        session,
        visualScale,
        panX,
        panY,
        listState.firstVisibleItemIndex,
        listState.firstVisibleItemScrollOffset,
        viewportSize
    ) {
        // Immediately drop stale tile so base page stays sharply visible (zero blank flash!)
        activeTile = null
        val vw = viewportSize.width.toFloat()
        val vh = viewportSize.height.toFloat()
        if (visualScale <= PdfViewportHelper.TILE_THRESHOLD_ZOOM || vw <= 1f || vh <= 1f) {
            return@LaunchedEffect
        }
        delay(150L)

        val visibleItems = listState.layoutInfo.visibleItemsInfo
        if (visibleItems.isEmpty()) return@LaunchedEffect
        val cx = vw / 2f
        val cy = vh / 2f
        val s = visualScale
        val pX = panX
        val pY = panY
        val vpStart = listState.layoutInfo.viewportStartOffset

        // Pick visible page with largest intersection area in screen viewport
        var bestPageIndex = -1
        var bestArea = 0f
        var bestDisplayLeft = 0f
        var bestDisplayTop = 0f
        var bestDisplayW = 0f
        var bestDisplayH = 0f

        for (item in visibleItems) {
            val idx = item.index
            val unscaled = pageBoundsMap[idx] ?: PdfPageUnscaledBounds(
                left = horizontalPadPx,
                top = (item.offset - vpStart).toFloat(),
                width = (vw - horizontalPadPx * 2f).coerceAtLeast(1f),
                height = item.size.toFloat().coerceAtLeast(1f)
            )
            val dLeft = (unscaled.left - cx) * s + cx + pX
            val dTop = (unscaled.top - cy) * s + cy + pY
            val dW = unscaled.width * s
            val dH = unscaled.height * s
            val visW = (minOf(dLeft + dW, vw) - maxOf(dLeft, 0f)).coerceAtLeast(0f)
            val visH = (minOf(dTop + dH, vh) - maxOf(dTop, 0f)).coerceAtLeast(0f)
            val area = visW * visH
            if (area > bestArea) {
                bestArea = area
                bestPageIndex = idx
                bestDisplayLeft = dLeft
                bestDisplayTop = dTop
                bestDisplayW = dW
                bestDisplayH = dH
            }
        }

        if (bestPageIndex < 0 || bestArea < 16f) return@LaunchedEffect

        val tile = withContext(renderDispatcher) {
            ensureActive()
            renderMutex.withLock {
                ensureActive()
                if (session.closed) return@withLock null
                runCatching {
                    val page = session.renderer.openPage(bestPageIndex)
                    try {
                        val spec = PdfViewportHelper.computeTileSpec(
                            pageWidthPts = page.width,
                            pageHeightPts = page.height,
                            pageDisplayLeftPx = bestDisplayLeft,
                            pageDisplayTopPx = bestDisplayTop,
                            pageDisplayWidthPx = bestDisplayW,
                            pageDisplayHeightPx = bestDisplayH,
                            viewportWidthPx = vw,
                            viewportHeightPx = vh,
                            maxTileWidth = PdfViewportHelper.MAX_TILE_WIDTH,
                            maxTileHeight = PdfViewportHelper.MAX_TILE_HEIGHT
                        ) ?: return@runCatching null

                        val matrix = Matrix().apply {
                            postScale(spec.scaleX, spec.scaleY)
                            postTranslate(spec.translateX, spec.translateY)
                        }
                        val bmp = renderPdfPageToBitmap(page, spec.tileWidth, spec.tileHeight, matrix)
                        PdfRenderedTile(
                            pageIndex = bestPageIndex,
                            bitmap = bmp,
                            normLeft = spec.normLeft,
                            normTop = spec.normTop,
                            normRight = spec.normRight,
                            normBottom = spec.normBottom
                        )
                    } finally {
                        page.close()
                    }
                }.getOrNull()
            }
        }
        if (tile != null) {
            activeTile = tile
        }
    }

    // Export annotated PDF copy via android.graphics.pdf.PdfDocument
    fun exportAnnotatedPdf() {
        if (isExporting) return
        val annotatedIndices = strokesByPage.filterValues { it.isNotEmpty() }.keys
        val targetPages = PdfViewportHelper.selectPagesForExport(
            totalPages = session.pageCount,
            annotatedPageIndices = annotatedIndices,
            maxFullExportPages = 25
        )
        if (targetPages.isEmpty()) {
            Toast.makeText(
                context,
                context.getString(R.string.doc_reader_markup_export_empty),
                Toast.LENGTH_SHORT
            ).show()
            return
        }
        val exportAnnotatedOnly = if (session.pageCount > 25) targetPages.size else null
        val snapshotStrokes = strokesByPage.mapValues { it.value.toList() }
        val stem = source.displayName.substringBeforeLast('.').ifBlank { "document" }

        onExportStateChange(true)
        scope.launch {
            val result = withContext(renderDispatcher) {
                renderMutex.withLock {
                    runCatching {
                        if (session.closed) throw IllegalStateException("PDF session closed")
                        val outDir = File(StorageModule.storageRoot, "Download/RustyZip").apply { mkdirs() }
                        val outFile = StorageModule.uniqueTarget(outDir, "${stem}_annotated.pdf")
                        val pdfDoc = PdfDocument()
                        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            style = Paint.Style.STROKE
                            strokeCap = Paint.Cap.ROUND
                            strokeJoin = Paint.Join.ROUND
                        }
                        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            style = Paint.Style.FILL
                        }
                        try {
                            targetPages.forEachIndexed { outIdx, pageIndex ->
                                val page = session.renderer.openPage(pageIndex)
                                val pw = page.width.coerceAtLeast(1)
                                val ph = page.height.coerceAtLeast(1)
                                val maxDim = maxOf(pw, ph)
                                val renderScale = (1600f / maxDim.toFloat()).coerceIn(0.5f, 2.5f)
                                val rw = (pw * renderScale).roundToInt().coerceIn(240, 1800)
                                val rh = (ph * renderScale).roundToInt().coerceIn(240, 2400)
                                val pageBmp = try {
                                    renderPdfPageToBitmap(page, rw, rh)
                                } finally {
                                    page.close()
                                }

                                val pageInfo = PdfDocument.PageInfo.Builder(pw, ph, outIdx + 1).create()
                                val outPage = pdfDoc.startPage(pageInfo)
                                val canvas = outPage.canvas
                                canvas.drawBitmap(pageBmp, null, RectF(0f, 0f, pw.toFloat(), ph.toFloat()), null)

                                // Render vector strokes on top (Pen & Highlighter only — never Laser!)
                                val pageStrokes = snapshotStrokes[pageIndex].orEmpty()
                                for (stroke in pageStrokes) {
                                    if (stroke.tool == PdfMarkupTool.LASER || stroke.tool == PdfMarkupTool.ERASER) continue
                                    if (stroke.points.isEmpty()) continue
                                    val baseW = PdfMarkupHelper.strokeBaseWidthPx(stroke.tool, stroke.thickness, pw.toFloat())
                                    val alphaInt = if (stroke.tool == PdfMarkupTool.HIGHLIGHTER) {
                                        (PdfMarkupHelper.HIGHLIGHTER_ALPHA * 255).roundToInt()
                                    } else 255
                                    paint.color = stroke.colorArgb
                                    paint.alpha = alphaInt
                                    paint.strokeCap = if (stroke.tool == PdfMarkupTool.HIGHLIGHTER) Paint.Cap.SQUARE else Paint.Cap.ROUND
                                    fillPaint.color = stroke.colorArgb
                                    fillPaint.alpha = alphaInt

                                    if (stroke.points.size == 1) {
                                        val p = stroke.points[0]
                                        val radius = (baseW * p.pressure) / 2f
                                        canvas.drawCircle(p.x * pw, p.y * ph, radius, fillPaint)
                                    } else {
                                        for (i in 0 until stroke.points.lastIndex) {
                                            val a = stroke.points[i]
                                            val b = stroke.points[i + 1]
                                            val w = if (stroke.tool == PdfMarkupTool.PEN) {
                                                baseW * ((a.pressure + b.pressure) * 0.5f)
                                            } else baseW
                                            paint.strokeWidth = w
                                            canvas.drawLine(a.x * pw, a.y * ph, b.x * pw, b.y * ph, paint)
                                        }
                                    }
                                }
                                pdfDoc.finishPage(outPage)
                                pageBmp.recycle()
                            }
                            FileOutputStream(outFile).use { fos -> pdfDoc.writeTo(fos) }
                            StorageModule.scanMediaFiles(context, listOf(outFile.absolutePath))
                            outFile
                        } finally {
                            pdfDoc.close()
                        }
                    }
                }
            }
            onExportStateChange(false)
            result.onSuccess { outFile ->
                onExportResult(outFile, exportAnnotatedOnly)
            }.onFailure { err ->
                Toast.makeText(
                    context,
                    context.getString(R.string.doc_reader_markup_export_failed, err.message ?: "Error"),
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    if (session.pageCount <= 0) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                text = stringResource(R.string.doc_reader_empty_document),
                color = if (isNightMode) Color(0xFF9EA3AE) else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        return
    }

    val currentVisualScale by rememberUpdatedState(visualScale)
    val currentPanX by rememberUpdatedState(panX)
    val currentPanY by rememberUpdatedState(panY)
    val currentIsMarkupMode by rememberUpdatedState(isMarkupMode)
    val currentStylusOnly by rememberUpdatedState(stylusOnlyMode)
    val currentOnToggleChrome by rememberUpdatedState(onToggleChrome)

    val topContentPad = 68.dp

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { viewportSize = it }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    // When stylus-only palm rejection is active, ignore stylus/eraser in viewport gesture layer
                    if (currentIsMarkupMode && currentStylusOnly && down.type != PointerType.Touch) {
                        return@awaitEachGesture
                    }
                    // When drawing with fingers, only intercept if a 2nd finger joins for pinch-zoom
                    val downPos = down.position
                    val downTime = down.uptimeMillis
                    var hasMultiTouch = false
                    var hasDragged = false
                    var prevSinglePos = downPos

                    do {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.filter { it.pressed }
                        val activeCount = pressed.size

                        if (activeCount >= 2) {
                            hasMultiTouch = true
                            zoomAnimJob?.cancel()
                            singleTapJob?.cancel()
                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()
                            val centroid = event.calculateCentroid(useCurrent = true)
                            if (zoomChange != 1f || panChange != Offset.Zero) {
                                val oldScale = currentVisualScale
                                val newScale = PdfViewportHelper.clampZoom(oldScale * zoomChange)
                                val ratio = if (oldScale > 0f) newScale / oldScale else 1f
                                val vw = size.width.toFloat()
                                val vh = size.height.toFloat()
                                val cx = vw / 2f
                                val cy = vh / 2f
                                val focusX = centroid.x - cx
                                val focusY = centroid.y - cy
                                val nextPanX = (currentPanX - focusX) * ratio + focusX + panChange.x
                                val nextPanY = (currentPanY - focusY) * ratio + focusY + panChange.y

                                visualScale = newScale
                                if (newScale <= 1.02f) {
                                    panX = 0f
                                    panY = 0f
                                } else {
                                    panX = PdfViewportHelper.clampPanOffset(nextPanX, vw, vw, newScale)
                                    panY = PdfViewportHelper.clampPanOffset(nextPanY, vh, vh, newScale)
                                }
                                event.changes.forEach { it.consume() }
                            }
                        } else if (activeCount == 1 && !hasMultiTouch) {
                            val change = pressed.first()
                            val movedFromDown = (change.position - downPos).getDistance()
                            if (movedFromDown > touchSlopPx) {
                                hasDragged = true
                            }
                            val canFingerPan = currentVisualScale > 1.02f &&
                                change.type == PointerType.Touch &&
                                (!currentIsMarkupMode || currentStylusOnly)
                            if (canFingerPan && hasDragged) {
                                zoomAnimJob?.cancel()
                                val delta = change.position - prevSinglePos
                                prevSinglePos = change.position
                                val vw = size.width.toFloat()
                                val vh = size.height.toFloat()
                                val s = currentVisualScale
                                panX = PdfViewportHelper.clampPanOffset(currentPanX + delta.x, vw, vw, s)
                                val desiredPanY = currentPanY + delta.y
                                val clampedPanY = PdfViewportHelper.clampPanOffset(desiredPanY, vh, vh, s)
                                panY = clampedPanY
                                val excessY = desiredPanY - clampedPanY
                                if (abs(excessY) > 0.25f) {
                                    listState.dispatchRawDelta(-excessY / s)
                                }
                                change.consume()
                            } else {
                                prevSinglePos = change.position
                            }
                        }
                    } while (event.changes.any { it.pressed })

                    // Snap tiny residual zoom cleanly back to 1.0f
                    if (hasMultiTouch && currentVisualScale in 1.0f..1.03f) {
                        visualScale = 1.0f
                        panX = 0f
                        panY = 0f
                    }

                    // Distinguish single-tap (immersive chrome toggle) vs double-tap (1x <-> 2.5x zoom)
                    val elapsed = SystemClock.uptimeMillis() - downTime
                    val canTouchTap = !currentIsMarkupMode || currentStylusOnly
                    if (canTouchTap && !hasMultiTouch && !hasDragged && down.type == PointerType.Touch && elapsed < 350L) {
                        val now = SystemClock.uptimeMillis()
                        val isDoubleTap = (now - lastTapTimeMs < 280L) &&
                            (downPos - lastTapPos).getDistance() < doubleTapSlopPx
                        if (isDoubleTap) {
                            singleTapJob?.cancel()
                            lastTapTimeMs = 0L
                            val target = PdfViewportHelper.toggleDoubleTapZoom(currentVisualScale)
                            animateZoomTo(target, focusViewportPos = downPos)
                        } else {
                            lastTapTimeMs = now
                            lastTapPos = downPos
                            if (!currentIsMarkupMode) {
                                singleTapJob?.cancel()
                                singleTapJob = scope.launch {
                                    delay(280L)
                                    currentOnToggleChrome()
                                }
                            }
                        }
                    }
                }
            }
    ) {
        LazyColumn(
            state = listState,
            userScrollEnabled = visualScale <= 1.02f && (!isMarkupMode || stylusOnlyMode),
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = visualScale
                    scaleY = visualScale
                    translationX = panX
                    translationY = panY
                    transformOrigin = TransformOrigin.Center
                },
            contentPadding = PaddingValues(
                start = 10.dp,
                end = 10.dp,
                top = topContentPad,
                bottom = 116.dp
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(count = session.pageCount, key = { it }) { pageIndex ->
                val pageStrokes = strokesByPage[pageIndex].orEmpty()
                val pageLasers = laserByPage[pageIndex].orEmpty()
                val pageTile = activeTile?.takeIf { it.pageIndex == pageIndex }

                PdfPageCard(
                    session = session,
                    pageIndex = pageIndex,
                    pageCache = pageCache,
                    renderDispatcher = renderDispatcher,
                    renderMutex = renderMutex,
                    baseRenderWidth = baseRenderWidth,
                    cachedAspectRatio = pageAspectRatios[pageIndex] ?: 0.707f,
                    onAspectRatioMeasured = { ratio -> pageAspectRatios[pageIndex] = ratio },
                    onBoundsChanged = { bounds -> pageBoundsMap[pageIndex] = bounds },
                    tile = pageTile,
                    isNightMode = isNightMode,
                    nightColorFilter = nightColorFilter,
                    isMarkupMode = isMarkupMode,
                    activeTool = activeTool,
                    activeColorArgb = activeColorArgb,
                    activeThickness = activeThickness,
                    stylusOnlyMode = stylusOnlyMode,
                    onStylusDetected = {
                        if (!hasAutoEnabledStylus) {
                            hasAutoEnabledStylus = true
                            if (!stylusOnlyMode) {
                                stylusOnlyMode = true
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.doc_reader_markup_stylus_enabled),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    },
                    strokes = pageStrokes,
                    laserEntries = pageLasers,
                    laserNowMs = laserNowMs,
                    onCommitStroke = { tool, colorArgb, thickness, points ->
                        val stroke = PdfStroke(
                            id = nextStrokeId++,
                            tool = tool,
                            colorArgb = colorArgb,
                            thickness = thickness,
                            points = points
                        )
                        if (tool == PdfMarkupTool.LASER) {
                            val existing = laserByPage[pageIndex].orEmpty()
                            laserByPage[pageIndex] = existing + LaserStrokeEntry(stroke, SystemClock.uptimeMillis())
                            laserNowMs = SystemClock.uptimeMillis()
                        } else {
                            val prev = strokesByPage[pageIndex].orEmpty()
                            undoStacks[pageIndex] = (undoStacks[pageIndex].orEmpty() + listOf(prev)).takeLast(40)
                            redoStacks.remove(pageIndex)
                            strokesByPage[pageIndex] = prev + stroke
                        }
                    },
                    onErasePoints = { beforeSnapshot, updatedList ->
                        undoStacks[pageIndex] = (undoStacks[pageIndex].orEmpty() + listOf(beforeSnapshot)).takeLast(40)
                        redoStacks.remove(pageIndex)
                        if (updatedList.isEmpty()) {
                            strokesByPage.remove(pageIndex)
                        } else {
                            strokesByPage[pageIndex] = updatedList
                        }
                    }
                )
            }
        }

        // Floating Mini-Toolbar (when Markup mode is active)
        AnimatedVisibility(
            visible = isMarkupMode,
            enter = slideInVertically(tween(200)) { it } + fadeIn(tween(160)),
            exit = slideOutVertically(tween(160)) { it } + fadeOut(tween(140)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 12.dp, vertical = 12.dp)
        ) {
            val curPageUndo = undoStacks[currentPageIndex].orEmpty()
            val curPageRedo = redoStacks[currentPageIndex].orEmpty()
            val curPageHasStrokes = strokesByPage[currentPageIndex].orEmpty().isNotEmpty()

            PdfMarkupMiniToolbar(
                activeTool = activeTool,
                activeColorArgb = activeColorArgb,
                activeThickness = activeThickness,
                stylusOnlyMode = stylusOnlyMode,
                canUndo = curPageUndo.isNotEmpty(),
                canRedo = curPageRedo.isNotEmpty(),
                canClear = curPageHasStrokes,
                isExporting = isExporting,
                onSelectTool = { activeTool = it },
                onSelectColor = { activeColorArgb = it },
                onSelectThickness = { activeThickness = it },
                onToggleStylusOnly = { stylusOnlyMode = !stylusOnlyMode },
                onUndo = {
                    val stack = undoStacks[currentPageIndex].orEmpty()
                    if (stack.isNotEmpty()) {
                        val current = strokesByPage[currentPageIndex].orEmpty()
                        val previous = stack.last()
                        undoStacks[currentPageIndex] = stack.dropLast(1)
                        redoStacks[currentPageIndex] = (redoStacks[currentPageIndex].orEmpty() + listOf(current)).takeLast(40)
                        if (previous.isEmpty()) strokesByPage.remove(currentPageIndex)
                        else strokesByPage[currentPageIndex] = previous
                    }
                },
                onRedo = {
                    val stack = redoStacks[currentPageIndex].orEmpty()
                    if (stack.isNotEmpty()) {
                        val current = strokesByPage[currentPageIndex].orEmpty()
                        val next = stack.last()
                        redoStacks[currentPageIndex] = stack.dropLast(1)
                        undoStacks[currentPageIndex] = (undoStacks[currentPageIndex].orEmpty() + listOf(current)).takeLast(40)
                        if (next.isEmpty()) strokesByPage.remove(currentPageIndex)
                        else strokesByPage[currentPageIndex] = next
                    }
                },
                onClearPage = {
                    val prev = strokesByPage[currentPageIndex].orEmpty()
                    if (prev.isNotEmpty()) {
                        undoStacks[currentPageIndex] = (undoStacks[currentPageIndex].orEmpty() + listOf(prev)).takeLast(40)
                        redoStacks.remove(currentPageIndex)
                        strokesByPage.remove(currentPageIndex)
                    }
                },
                onExport = ::exportAnnotatedPdf
            )
        }

        // Floating Page Indicator & Zoom Controls Pill (hidden in immersive mode or Markup mode)
        AnimatedVisibility(
            visible = isChromeVisible && !isMarkupMode,
            enter = slideInVertically(tween(220)) { it } + fadeIn(tween(180)),
            exit = slideOutVertically(tween(180)) { it } + fadeOut(tween(150)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 14.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(28.dp),
                tonalElevation = 6.dp,
                shadowElevation = 8.dp,
                color = if (isNightMode) Color(0xEE1E2025)
                else MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f)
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
                        enabled = visualScale > 1.05f,
                        onClick = { animateZoomTo((visualScale - 0.75f).coerceAtLeast(1.0f)) },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Remove,
                            contentDescription = stringResource(R.string.doc_reader_zoom_out),
                            tint = if (isNightMode && visualScale > 1.05f) Color(0xFFE6E7EA)
                            else MaterialTheme.colorScheme.onSurface.copy(alpha = if (visualScale > 1.05f) 1f else 0.38f),
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    val zoomLabel = remember(visualScale) {
                        if (abs(visualScale - visualScale.roundToInt()) < 0.05f) {
                            "${visualScale.roundToInt()}×"
                        } else {
                            String.format(Locale.US, "%.1f×", visualScale)
                        }
                    }
                    Text(
                        text = zoomLabel,
                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.SemiBold,
                        color = if (isNightMode) Color(0xFFE6E7EA) else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { animateZoomTo(1.0f) }
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                    )

                    IconButton(
                        enabled = visualScale < PdfViewportHelper.MAX_ZOOM - 0.05f,
                        onClick = { animateZoomTo((visualScale + 0.75f).coerceAtMost(PdfViewportHelper.MAX_ZOOM)) },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = stringResource(R.string.doc_reader_zoom_in),
                            tint = if (isNightMode && visualScale < PdfViewportHelper.MAX_ZOOM - 0.05f) Color(0xFFE6E7EA)
                            else MaterialTheme.colorScheme.onSurface.copy(
                                alpha = if (visualScale < PdfViewportHelper.MAX_ZOOM - 0.05f) 1f else 0.38f
                            ),
                            modifier = Modifier.size(18.dp)
                        )
                    }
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
    renderDispatcher: CoroutineDispatcher,
    renderMutex: Mutex,
    baseRenderWidth: Int,
    cachedAspectRatio: Float,
    onAspectRatioMeasured: (Float) -> Unit,
    onBoundsChanged: (PdfPageUnscaledBounds) -> Unit,
    tile: PdfRenderedTile?,
    isNightMode: Boolean,
    nightColorFilter: ColorFilter?,
    isMarkupMode: Boolean,
    activeTool: PdfMarkupTool,
    activeColorArgb: Int,
    activeThickness: PdfStrokeThickness,
    stylusOnlyMode: Boolean,
    onStylusDetected: () -> Unit,
    strokes: List<PdfStroke>,
    laserEntries: List<LaserStrokeEntry>,
    laserNowMs: Long,
    onCommitStroke: (PdfMarkupTool, Int, PdfStrokeThickness, List<PdfStrokePoint>) -> Unit,
    onErasePoints: (List<PdfStroke>, List<PdfStroke>) -> Unit
) {
    var previewBitmap by remember(session, pageIndex) { mutableStateOf<Bitmap?>(null) }
    var fullBitmap by remember(session, pageIndex) { mutableStateOf(pageCache.get(pageIndex)) }
    var liveStroke by remember(session, pageIndex) { mutableStateOf<PdfStroke?>(null) }

    // Progressive 2-Pass Base Page Rendering (Pass 1 instant 540px -> Pass 2 crisp 1080-1440px)
    LaunchedEffect(session, pageIndex, baseRenderWidth) {
        val cached = pageCache.get(pageIndex)
        if (cached != null && !cached.isRecycled) {
            fullBitmap = cached
            return@LaunchedEffect
        }

        // Pass 1: Fast preview at 540px width (RGB_565)
        var measuredRatio = cachedAspectRatio
        val pass1Result = withContext(renderDispatcher) {
            ensureActive()
            renderMutex.withLock {
                ensureActive()
                if (session.closed) return@withLock null
                val again = pageCache.get(pageIndex)
                if (again != null && !again.isRecycled) return@withLock Triple(again, null as Float?, true)
                runCatching {
                    val page = session.renderer.openPage(pageIndex)
                    try {
                        val pw = page.width.coerceAtLeast(1)
                        val ph = page.height.coerceAtLeast(1)
                        val ratio = pw.toFloat() / ph.toFloat()
                        val targetW = PASS1_PREVIEW_WIDTH
                        val targetH = (targetW / ratio).roundToInt().coerceIn(240, 2048)
                        val bmp = renderPdfPageToBitmap(page, targetW, targetH)
                        Triple(bmp, ratio as Float?, false)
                    } finally {
                        page.close()
                    }
                }.getOrNull()
            }
        }
        if (pass1Result != null) {
            val (bmp, ratio, alreadyFull) = pass1Result
            if (ratio != null) {
                measuredRatio = ratio
                onAspectRatioMeasured(ratio)
            }
            if (alreadyFull) {
                fullBitmap = bmp
                previewBitmap = null
                return@LaunchedEffect
            } else {
                previewBitmap = bmp
            }
        }

        // Yield so other visible pages complete Pass 1 before upgrading to Pass 2
        yield()

        // Pass 2: Crisp full-width upgrade (1080–1440px, RGB_565) cached in 5-page LruCache
        val pass2Result = withContext(renderDispatcher) {
            ensureActive()
            renderMutex.withLock {
                ensureActive()
                if (session.closed) return@withLock null
                val again = pageCache.get(pageIndex)
                if (again != null && !again.isRecycled) return@withLock again
                runCatching {
                    val page = session.renderer.openPage(pageIndex)
                    try {
                        val pw = page.width.coerceAtLeast(1)
                        val ph = page.height.coerceAtLeast(1)
                        val ratio = pw.toFloat() / ph.toFloat()
                        val targetW = baseRenderWidth.coerceIn(720, 1440)
                        val targetH = (targetW / ratio).roundToInt().coerceIn(320, 4096)
                        val bmp = renderPdfPageToBitmap(page, targetW, targetH)
                        pageCache.put(pageIndex, bmp)
                        bmp
                    } finally {
                        page.close()
                    }
                }.getOrNull()
            }
        }
        if (pass2Result != null) {
            fullBitmap = pass2Result
            previewBitmap = null
        }
    }

    val activeBmp = fullBitmap?.takeIf { !it.isRecycled } ?: previewBitmap?.takeIf { !it.isRecycled }
    val currentTool by rememberUpdatedState(activeTool)
    val currentColor by rememberUpdatedState(activeColorArgb)
    val currentThickness by rememberUpdatedState(activeThickness)
    val currentStylusOnly by rememberUpdatedState(stylusOnlyMode)
    val currentStrokes by rememberUpdatedState(strokes)
    val currentRatio by rememberUpdatedState(cachedAspectRatio)
    val currentOnStylusDetected by rememberUpdatedState(onStylusDetected)
    val currentOnCommit by rememberUpdatedState(onCommitStroke)
    val currentOnErase by rememberUpdatedState(onErasePoints)

    Card(
        shape = RoundedCornerShape(8.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isNightMode) Color(0xFF16171A) else Color.White
        ),
        modifier = Modifier
            .fillMaxWidth()
            .onGloballyPositioned { coords ->
                val p = coords.positionInParent()
                onBoundsChanged(
                    PdfPageUnscaledBounds(
                        left = p.x,
                        top = p.y,
                        width = coords.size.width.toFloat(),
                        height = coords.size.height.toFloat()
                    )
                )
            }
    ) {
        if (activeBmp != null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio((activeBmp.width.toFloat() / activeBmp.height.coerceAtLeast(1).toFloat()).coerceIn(0.4f, 2.5f))
            ) {
                // Base PDF bitmap (Pass 1 preview seamlessly upgraded to Pass 2 crisp bitmap)
                Image(
                    bitmap = activeBmp.asImageBitmap(),
                    contentDescription = "Page ${pageIndex + 1}",
                    contentScale = ContentScale.FillBounds,
                    colorFilter = nightColorFilter,
                    modifier = Modifier.fillMaxSize()
                )

                // HD Viewport Vector Tile Overlay (renders directly between base bitmap & ink strokes)
                if (tile != null && !tile.bitmap.isRecycled) {
                    val imgBmp = remember(tile.bitmap) { tile.bitmap.asImageBitmap() }
                    ComposeCanvas(modifier = Modifier.fillMaxSize()) {
                        val leftPx = (tile.normLeft * size.width).roundToInt()
                        val topPx = (tile.normTop * size.height).roundToInt()
                        val dstW = ((tile.normRight - tile.normLeft) * size.width).roundToInt().coerceAtLeast(1)
                        val dstH = ((tile.normBottom - tile.normTop) * size.height).roundToInt().coerceAtLeast(1)
                        drawImage(
                            image = imgBmp,
                            dstOffset = IntOffset(leftPx, topPx),
                            dstSize = IntSize(dstW, dstH),
                            colorFilter = nightColorFilter,
                            filterQuality = FilterQuality.High
                        )
                    }
                }

                // Vector Markup & Laser Pointer Canvas Overlay (normalized 0..1 coordinates!)
                val drawingModifier = if (isMarkupMode) {
                    Modifier
                        .fillMaxSize()
                        .pointerInput(pageIndex) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val isStylus = down.type == PointerType.Stylus
                                val isStylusEraser = down.type == PointerType.Eraser
                                if (isStylus || isStylusEraser) {
                                    currentOnStylusDetected()
                                }
                                // Palm rejection: when Stylus-Only is enabled, touch remains free for scroll/pinch
                                if (down.type == PointerType.Touch && currentStylusOnly) {
                                    return@awaitEachGesture
                                }

                                val effectiveTool = if (isStylusEraser) PdfMarkupTool.ERASER else currentTool
                                val w = size.width.toFloat().coerceAtLeast(1f)
                                val h = size.height.toFloat().coerceAtLeast(1f)
                                val hOverW = (h / w).coerceAtLeast(0.1f)

                                if (effectiveTool == PdfMarkupTool.ERASER) {
                                    val beforeSnapshot = currentStrokes
                                    var working = beforeSnapshot
                                    var erasedAny = false
                                    fun eraseAtPos(pos: Offset) {
                                        val nx = (pos.x / w).coerceIn(0f, 1f)
                                        val ny = (pos.y / h).coerceIn(0f, 1f)
                                        val next = PdfMarkupHelper.eraseAt(
                                            strokes = working,
                                            nx = nx,
                                            ny = ny,
                                            heightOverWidth = hOverW
                                        )
                                        if (next.size != working.size) {
                                            working = next
                                            erasedAny = true
                                        }
                                    }
                                    down.consume()
                                    eraseAtPos(down.position)
                                    do {
                                        val event = awaitPointerEvent()
                                        if (event.changes.count { it.pressed } >= 2 && down.type == PointerType.Touch) {
                                            break
                                        }
                                        event.changes.forEach { change ->
                                            if (change.pressed) {
                                                eraseAtPos(change.position)
                                                change.consume()
                                            }
                                        }
                                    } while (event.changes.any { it.pressed })

                                    if (erasedAny) {
                                        currentOnErase(beforeSnapshot, working)
                                    }
                                } else {
                                    val drawColor = if (effectiveTool == PdfMarkupTool.LASER) {
                                        PdfMarkupHelper.LASER_COLOR_ARGB
                                    } else currentColor
                                    val drawThickness = currentThickness
                                    val pts = mutableListOf(
                                        PdfStrokePoint(
                                            x = (down.position.x / w).coerceIn(0f, 1f),
                                            y = (down.position.y / h).coerceIn(0f, 1f),
                                            pressure = PdfMarkupHelper.clampPressure(down.pressure)
                                        )
                                    )
                                    down.consume()
                                    liveStroke = PdfStroke(-1L, effectiveTool, drawColor, drawThickness, pts.toList())
                                    var cancelledForPinch = false
                                    do {
                                        val event = awaitPointerEvent()
                                        if (event.changes.count { it.pressed } >= 2 && down.type == PointerType.Touch) {
                                            cancelledForPinch = true
                                            liveStroke = null
                                            break
                                        }
                                        val activeChange = event.changes.firstOrNull { it.id == down.id }
                                            ?: event.changes.firstOrNull { it.pressed }
                                        if (activeChange != null && activeChange.pressed) {
                                            val pt = PdfStrokePoint(
                                                x = (activeChange.position.x / w).coerceIn(0f, 1f),
                                                y = (activeChange.position.y / h).coerceIn(0f, 1f),
                                                pressure = PdfMarkupHelper.clampPressure(activeChange.pressure)
                                            )
                                            val last = pts.last()
                                            if (hypot(pt.x - last.x, pt.y - last.y) >= 0.0015f) {
                                                pts.add(pt)
                                                liveStroke = PdfStroke(-1L, effectiveTool, drawColor, drawThickness, pts.toList())
                                            }
                                            activeChange.consume()
                                        }
                                    } while (event.changes.any { it.pressed })

                                    liveStroke = null
                                    if (!cancelledForPinch && pts.isNotEmpty()) {
                                        currentOnCommit(effectiveTool, drawColor, drawThickness, pts.toList())
                                    }
                                }
                            }
                        }
                } else {
                    Modifier.fillMaxSize()
                }

                if (strokes.isNotEmpty() || laserEntries.isNotEmpty() || liveStroke != null || isMarkupMode) {
                    ComposeCanvas(modifier = drawingModifier) {
                        val w = size.width
                        val h = size.height
                        fun drawStroke(stroke: PdfStroke, fadeAlpha: Float = 1f) {
                            if (stroke.points.isEmpty()) return
                            val baseW = PdfMarkupHelper.strokeBaseWidthPx(stroke.tool, stroke.thickness, w)
                            when (stroke.tool) {
                                PdfMarkupTool.LASER -> {
                                    val glowColor = Color(PdfMarkupHelper.LASER_COLOR_ARGB).copy(alpha = 0.35f * fadeAlpha)
                                    val coreColor = Color(0xFFFFE4E6).copy(alpha = 0.95f * fadeAlpha)
                                    if (stroke.points.size == 1) {
                                        val p = Offset(stroke.points[0].x * w, stroke.points[0].y * h)
                                        drawCircle(glowColor, radius = baseW * 1.9f, center = p)
                                        drawCircle(coreColor, radius = baseW * 0.7f, center = p)
                                    } else {
                                        for (i in 0 until stroke.points.lastIndex) {
                                            val a = stroke.points[i]
                                            val b = stroke.points[i + 1]
                                            val s = Offset(a.x * w, a.y * h)
                                            val e = Offset(b.x * w, b.y * h)
                                            drawLine(glowColor, s, e, strokeWidth = baseW * 2.8f, cap = StrokeCap.Round)
                                            drawLine(coreColor, s, e, strokeWidth = baseW * 0.9f, cap = StrokeCap.Round)
                                        }
                                    }
                                }
                                PdfMarkupTool.HIGHLIGHTER -> {
                                    val col = Color(stroke.colorArgb).copy(alpha = PdfMarkupHelper.HIGHLIGHTER_ALPHA * fadeAlpha)
                                    if (stroke.points.size == 1) {
                                        val p = Offset(stroke.points[0].x * w, stroke.points[0].y * h)
                                        drawCircle(col, radius = baseW / 2f, center = p)
                                    } else {
                                        for (i in 0 until stroke.points.lastIndex) {
                                            val a = stroke.points[i]
                                            val b = stroke.points[i + 1]
                                            drawLine(
                                                col,
                                                Offset(a.x * w, a.y * h),
                                                Offset(b.x * w, b.y * h),
                                                strokeWidth = baseW,
                                                cap = StrokeCap.Square
                                            )
                                        }
                                    }
                                }
                                PdfMarkupTool.PEN -> {
                                    val col = Color(stroke.colorArgb).copy(alpha = fadeAlpha)
                                    if (stroke.points.size == 1) {
                                        val p = stroke.points[0]
                                        drawCircle(
                                            col,
                                            radius = (baseW * p.pressure) / 2f,
                                            center = Offset(p.x * w, p.y * h)
                                        )
                                    } else {
                                        for (i in 0 until stroke.points.lastIndex) {
                                            val a = stroke.points[i]
                                            val b = stroke.points[i + 1]
                                            val segW = baseW * ((a.pressure + b.pressure) * 0.5f)
                                            drawLine(
                                                col,
                                                Offset(a.x * w, a.y * h),
                                                Offset(b.x * w, b.y * h),
                                                strokeWidth = segW,
                                                cap = StrokeCap.Round
                                            )
                                        }
                                    }
                                }
                                PdfMarkupTool.ERASER -> Unit
                            }
                        }

                        strokes.forEach { drawStroke(it) }
                        laserEntries.forEach { entry ->
                            val alpha = PdfMarkupHelper.laserFadeAlpha(entry.createdAtMs, laserNowMs)
                            if (alpha > 0f) drawStroke(entry.stroke, alpha)
                        }
                        liveStroke?.let { drawStroke(it) }
                    }
                }
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(cachedAspectRatio.coerceIn(0.45f, 2.2f))
                    .background(if (isNightMode) Color(0xFF16171A) else Color.White),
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
                        color = if (isNightMode) Color(0xFF9EA3AE) else Color.Gray
                    )
                }
            }
        }
    }
}

@Composable
private fun PdfMarkupMiniToolbar(
    activeTool: PdfMarkupTool,
    activeColorArgb: Int,
    activeThickness: PdfStrokeThickness,
    stylusOnlyMode: Boolean,
    canUndo: Boolean,
    canRedo: Boolean,
    canClear: Boolean,
    isExporting: Boolean,
    onSelectTool: (PdfMarkupTool) -> Unit,
    onSelectColor: (Int) -> Unit,
    onSelectThickness: (PdfStrokeThickness) -> Unit,
    onToggleStylusOnly: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onClearPage: () -> Unit,
    onExport: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        tonalElevation = 8.dp,
        shadowElevation = 10.dp,
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.97f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Row 1: 4 Tools + Undo / Redo / Clear / Export
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                MarkupToolButton(
                    selected = activeTool == PdfMarkupTool.PEN,
                    icon = Icons.Default.Create,
                    contentDescription = stringResource(R.string.doc_reader_markup_pen),
                    onClick = { onSelectTool(PdfMarkupTool.PEN) }
                )
                MarkupToolButton(
                    selected = activeTool == PdfMarkupTool.HIGHLIGHTER,
                    icon = Icons.Default.BorderColor,
                    contentDescription = stringResource(R.string.doc_reader_markup_highlighter),
                    onClick = { onSelectTool(PdfMarkupTool.HIGHLIGHTER) }
                )
                MarkupToolButton(
                    selected = activeTool == PdfMarkupTool.LASER,
                    icon = Icons.Default.RadioButtonChecked,
                    contentDescription = stringResource(R.string.doc_reader_markup_laser),
                    activeTint = Color(PdfMarkupHelper.LASER_COLOR_ARGB),
                    onClick = { onSelectTool(PdfMarkupTool.LASER) }
                )
                MarkupToolButton(
                    selected = activeTool == PdfMarkupTool.ERASER,
                    icon = Icons.Default.AutoFixNormal,
                    contentDescription = stringResource(R.string.doc_reader_markup_eraser),
                    onClick = { onSelectTool(PdfMarkupTool.ERASER) }
                )
                Box(
                    modifier = Modifier
                        .padding(horizontal = 4.dp)
                        .width(1.dp)
                        .height(22.dp)
                        .background(MaterialTheme.colorScheme.outlineVariant)
                )
                IconButton(enabled = canUndo, onClick = onUndo, modifier = Modifier.size(34.dp)) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Undo,
                        contentDescription = stringResource(R.string.doc_reader_markup_undo),
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(enabled = canRedo, onClick = onRedo, modifier = Modifier.size(34.dp)) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Redo,
                        contentDescription = stringResource(R.string.doc_reader_markup_redo),
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(enabled = canClear, onClick = onClearPage, modifier = Modifier.size(34.dp)) {
                    Icon(
                        imageVector = Icons.Default.DeleteSweep,
                        contentDescription = stringResource(R.string.doc_reader_markup_clear_page),
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(enabled = !isExporting, onClick = onExport, modifier = Modifier.size(34.dp)) {
                    Icon(
                        imageVector = Icons.Default.Save,
                        contentDescription = stringResource(R.string.doc_reader_markup_export),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }

            // Row 2: 5 Colors + 3 Thicknesses + Stylus-Only Palm Rejection Chip
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    PdfMarkupHelper.PALETTE_ARGB.forEach { argb ->
                        val selected = argb == activeColorArgb && activeTool != PdfMarkupTool.LASER
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(Color(argb))
                                .border(
                                    width = if (selected) 2.5.dp else 1.dp,
                                    color = if (selected) MaterialTheme.colorScheme.primary
                                    else Color.White.copy(alpha = 0.6f),
                                    shape = CircleShape
                                )
                                .clickable { onSelectColor(argb) }
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .height(18.dp)
                        .background(MaterialTheme.colorScheme.outlineVariant)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    val sizes = listOf(
                        PdfStrokeThickness.THIN to 6.dp,
                        PdfStrokeThickness.MEDIUM to 10.dp,
                        PdfStrokeThickness.THICK to 15.dp
                    )
                    sizes.forEach { (thick, dotDp) ->
                        val selected = thick == activeThickness
                        Box(
                            modifier = Modifier
                                .size(26.dp)
                                .clip(CircleShape)
                                .background(
                                    if (selected) MaterialTheme.colorScheme.primaryContainer
                                    else Color.Transparent
                                )
                                .clickable { onSelectThickness(thick) },
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(dotDp)
                                    .clip(CircleShape)
                                    .background(
                                        if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                                        else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                            )
                        }
                    }
                }
                FilterChip(
                    selected = stylusOnlyMode,
                    onClick = onToggleStylusOnly,
                    label = {
                        Text(
                            text = stringResource(R.string.doc_reader_markup_stylus_only),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1
                        )
                    },
                    modifier = Modifier.height(28.dp)
                )
            }
        }
    }
}

@Composable
private fun MarkupToolButton(
    selected: Boolean,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    activeTint: Color = MaterialTheme.colorScheme.onPrimaryContainer,
    onClick: () -> Unit
) {
    Surface(
        shape = CircleShape,
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
        modifier = Modifier
            .size(34.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = if (selected) activeTint else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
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

        SelectionContainer {
            Column(modifier = Modifier.fillMaxSize()) {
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
