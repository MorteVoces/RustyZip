package com.rustyzip.app.ui.screens

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ThumbnailUtils
import android.os.Build
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Deselect
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rustyzip.app.R
import com.rustyzip.app.core.Formatters
import com.rustyzip.app.core.GalleryMediaItem
import com.rustyzip.app.core.StorageModule
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

private enum class GalleryMediaFilter { ALL, PHOTOS, VIDEOS }

@OptIn(ExperimentalCoroutinesApi::class)
private val GalleryThumbDispatcher = Dispatchers.IO.limitedParallelism(4)

private object GalleryThumbCache {
    private val cache: LruCache<String, Bitmap> by lazy {
        val maxKb = (Runtime.getRuntime().maxMemory() / 1024L).toInt()
        val cacheKb = (maxKb / 8).coerceIn(8 * 1024, 32 * 1024)
        object : LruCache<String, Bitmap>(cacheKb) {
            override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
        }
    }

    fun get(key: String): Bitmap? = cache.get(key)
    fun put(key: String, bmp: Bitmap) {
        cache.put(key, bmp)
    }
}

private suspend fun loadGalleryThumbnail(context: Context, item: GalleryMediaItem): Bitmap? {
    val key = "${item.file.absolutePath}:${item.lastModified}"
    GalleryThumbCache.get(key)?.let { return it }

    return withContext(GalleryThumbDispatcher) {
        val bmp = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && item.id > 0L) {
                val baseUri = if (item.isVideo) {
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                } else {
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                }
                val uri = ContentUris.withAppendedId(baseUri, item.id)
                context.contentResolver.loadThumbnail(uri, Size(240, 240), null)
            } else if (item.isVideo) {
                @Suppress("DEPRECATION")
                ThumbnailUtils.createVideoThumbnail(
                    item.file.absolutePath,
                    MediaStore.Images.Thumbnails.MINI_KIND
                )
            } else {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(item.file.absolutePath, bounds)
                var sample = 1
                while (bounds.outWidth / sample > 480 || bounds.outHeight / sample > 480) {
                    sample *= 2
                }
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                BitmapFactory.decodeFile(item.file.absolutePath, opts)
            }
        }.getOrNull()

        if (bmp != null) {
            GalleryThumbCache.put(key, bmp)
        }
        bmp
    }
}

private fun formatDuration(durationMs: Long): String {
    val totalSec = (durationMs / 1000L).coerceAtLeast(0L)
    val hrs = totalSec / 3600L
    val mins = (totalSec % 3600L) / 60L
    val secs = totalSec % 60L
    return if (hrs > 0L) {
        String.format(Locale.ROOT, "%d:%02d:%02d", hrs, mins, secs)
    } else {
        String.format(Locale.ROOT, "%d:%02d", mins, secs)
    }
}

private fun LazyGridState.itemIndexAtOffset(offset: Offset): Int? {
    val x = offset.x.toInt()
    val y = offset.y.toInt()
    return layoutInfo.visibleItemsInfo.firstOrNull { info ->
        x >= info.offset.x &&
            x <= info.offset.x + info.size.width &&
            y >= info.offset.y &&
            y <= info.offset.y + info.size.height
    }?.index
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GalleryTab(
    scrollToTopTrigger: Int,
    defaultDestDir: File,
    onCompressSelected: (List<File>, File) -> Unit,
    onSendToPc: (List<File>) -> Unit,
    onOpenRegularFile: (File) -> Unit
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val gridState = rememberLazyGridState()

    var allItems by remember { mutableStateOf(StorageModule.getCachedGalleryMedia() ?: emptyList()) }
    var isLoading by remember { mutableStateOf(allItems.isEmpty()) }
    var reloadNonce by remember { mutableIntStateOf(0) }

    var mediaFilter by remember { mutableStateOf(GalleryMediaFilter.ALL) }
    var selectedAlbum by remember { mutableStateOf<String?>(null) }

    var isSelectingExplicit by remember { mutableStateOf(false) }
    var selectedPaths by remember { mutableStateOf<Set<String>>(emptySet()) }
    var lastSelectedPath by remember { mutableStateOf<String?>(null) }
    var previewImagesState by remember { mutableStateOf<Pair<List<File>, Int>?>(null) }

    val isSelectionMode = isSelectingExplicit || selectedPaths.isNotEmpty()

    LaunchedEffect(reloadNonce) {
        val force = reloadNonce > 0
        if (allItems.isEmpty() || force) {
            isLoading = true
        }
        allItems = StorageModule.queryGalleryMediaFast(context, forceRefresh = force)
        isLoading = false
    }

    LaunchedEffect(scrollToTopTrigger) {
        if (scrollToTopTrigger > 0) {
            gridState.animateScrollToItem(0)
        }
    }

    val typeFiltered = remember(allItems, mediaFilter) {
        when (mediaFilter) {
            GalleryMediaFilter.ALL -> allItems
            GalleryMediaFilter.PHOTOS -> allItems.filter { !it.isVideo }
            GalleryMediaFilter.VIDEOS -> allItems.filter { it.isVideo }
        }
    }

    val albums = remember(typeFiltered) {
        val counts = LinkedHashMap<String, Int>()
        for (item in typeFiltered) {
            counts[item.bucketName] = (counts[item.bucketName] ?: 0) + 1
        }
        counts.entries.sortedByDescending { it.value }.map { it.key to it.value }
    }

    LaunchedEffect(albums, selectedAlbum) {
        if (selectedAlbum != null && albums.none { it.first == selectedAlbum }) {
            selectedAlbum = null
        }
    }

    val visibleItems = remember(typeFiltered, selectedAlbum) {
        val album = selectedAlbum
        if (album == null) typeFiltered else typeFiltered.filter { it.bucketName == album }
    }

    val visibleImageFiles = remember(visibleItems) {
        visibleItems.asSequence().filter { !it.isVideo }.map { it.file }.toList()
    }

    val selectedTotalBytes = remember(allItems, selectedPaths) {
        if (selectedPaths.isEmpty()) 0L
        else allItems.asSequence().filter { it.file.absolutePath in selectedPaths }.sumOf { it.size }
    }

    val allVisibleSelected = remember(visibleItems, selectedPaths) {
        visibleItems.isNotEmpty() && visibleItems.all { it.file.absolutePath in selectedPaths }
    }

    fun exitSelectionMode() {
        isSelectingExplicit = false
        selectedPaths = emptySet()
        lastSelectedPath = null
    }

    fun togglePath(path: String) {
        if (path in selectedPaths) {
            selectedPaths = selectedPaths - path
            if (lastSelectedPath == path) lastSelectedPath = null
        } else {
            selectedPaths = selectedPaths + path
            lastSelectedPath = path
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    fun applyRange(startIdx: Int, endIdx: Int, select: Boolean) {
        val lo = minOf(startIdx, endIdx).coerceAtLeast(0)
        val hi = maxOf(startIdx, endIdx).coerceAtMost(visibleItems.lastIndex)
        if (lo > hi) return
        val rangePaths = (lo..hi).map { visibleItems[it].file.absolutePath }
        selectedPaths = if (select) selectedPaths + rangePaths else selectedPaths - rangePaths.toSet()
        lastSelectedPath = visibleItems[endIdx.coerceIn(0, visibleItems.lastIndex)].file.absolutePath
    }

    BackHandler(enabled = isSelectionMode) {
        exitSelectionMode()
    }

    Scaffold(
        topBar = {
            if (isSelectionMode) {
                TopAppBar(
                    navigationIcon = {
                        IconButton(onClick = ::exitSelectionMode) {
                            Icon(Icons.Default.Close, contentDescription = null)
                        }
                    },
                    title = {
                        Column {
                            Text(
                                text = stringResource(R.string.gallery_selected_count, selectedPaths.size),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = Formatters.formatSize(selectedTotalBytes),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    },
                    actions = {
                        IconButton(onClick = {
                            if (allVisibleSelected) {
                                val visibleSet = visibleItems.map { it.file.absolutePath }.toSet()
                                selectedPaths = selectedPaths - visibleSet
                                val last = lastSelectedPath
                                if (last != null && last in visibleSet) lastSelectedPath = null
                            } else {
                                selectedPaths = selectedPaths + visibleItems.map { it.file.absolutePath }
                                lastSelectedPath = visibleItems.lastOrNull()?.file?.absolutePath
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            }
                        }) {
                            Icon(
                                imageVector = if (allVisibleSelected) Icons.Default.Deselect else Icons.Default.SelectAll,
                                contentDescription = stringResource(R.string.gallery_select_all)
                            )
                        }
                    }
                )
            } else {
                TopAppBar(
                    title = {
                        Column {
                            Text(
                                text = stringResource(R.string.tab_gallery),
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = stringResource(R.string.gallery_subtitle, visibleItems.size),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    },
                    actions = {
                        if (visibleItems.isNotEmpty()) {
                            TextButton(onClick = { isSelectingExplicit = true }) {
                                Text(stringResource(R.string.gallery_select), fontWeight = FontWeight.SemiBold)
                            }
                        }
                        IconButton(onClick = { reloadNonce++ }) {
                            Icon(Icons.Default.Refresh, contentDescription = null)
                        }
                    }
                )
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = innerPadding.calculateTopPadding())
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Media Type Filter Row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = mediaFilter == GalleryMediaFilter.ALL,
                        onClick = { mediaFilter = GalleryMediaFilter.ALL },
                        label = { Text(stringResource(R.string.gallery_filter_all)) }
                    )
                    FilterChip(
                        selected = mediaFilter == GalleryMediaFilter.PHOTOS,
                        onClick = { mediaFilter = GalleryMediaFilter.PHOTOS },
                        label = { Text(stringResource(R.string.filter_photos)) }
                    )
                    FilterChip(
                        selected = mediaFilter == GalleryMediaFilter.VIDEOS,
                        onClick = { mediaFilter = GalleryMediaFilter.VIDEOS },
                        label = { Text(stringResource(R.string.filter_videos)) }
                    )
                }

                // Album / Folder Chips Row
                if (albums.isNotEmpty()) {
                    LazyRow(
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        item(key = "__all__") {
                            FilterChip(
                                selected = selectedAlbum == null,
                                onClick = { selectedAlbum = null },
                                label = { Text("${stringResource(R.string.gallery_all_albums)} (${typeFiltered.size})") }
                            )
                        }
                        items(albums, key = { it.first }) { (albumName, count) ->
                            FilterChip(
                                selected = selectedAlbum == albumName,
                                onClick = { selectedAlbum = albumName },
                                label = { Text("$albumName ($count)", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                            )
                        }
                    }
                }

                Spacer(Modifier.height(4.dp))

                if (isLoading && allItems.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                } else if (visibleItems.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                imageVector = Icons.Default.PhotoLibrary,
                                contentDescription = null,
                                modifier = Modifier.size(48.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = stringResource(R.string.gallery_empty),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(4),
                        state = gridState,
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(visibleItems) {
                                var dragStartIdx = -1
                                var dragLastIdx = -1
                                var dragSelectValue = true
                                var dragMoved = false
                                var dragPointerPos = Offset.Zero

                                detectDragGesturesAfterLongPress(
                                    onDragStart = { startOffset ->
                                        dragPointerPos = startOffset
                                        dragMoved = false
                                        val idx = gridState.itemIndexAtOffset(startOffset) ?: return@detectDragGesturesAfterLongPress
                                        if (idx !in visibleItems.indices) return@detectDragGesturesAfterLongPress
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        val path = visibleItems[idx].file.absolutePath
                                        dragStartIdx = idx
                                        dragLastIdx = idx
                                        isSelectingExplicit = true
                                        val prevAnchor = lastSelectedPath
                                        val prevAnchorIdx = if (prevAnchor != null && selectedPaths.isNotEmpty()) {
                                            visibleItems.indexOfFirst { it.file.absolutePath == prevAnchor }
                                        } else -1
                                        if (prevAnchorIdx >= 0 && path !in selectedPaths) {
                                            dragSelectValue = true
                                            applyRange(prevAnchorIdx, idx, select = true)
                                        } else {
                                            dragSelectValue = path !in selectedPaths
                                            selectedPaths = if (dragSelectValue) selectedPaths + path else selectedPaths - path
                                            lastSelectedPath = path
                                        }
                                    },
                                    onDrag = { change, dragAmount ->
                                        if (dragStartIdx < 0) return@detectDragGesturesAfterLongPress
                                        change.consume()
                                        dragMoved = true
                                        dragPointerPos += dragAmount
                                        val idx = gridState.itemIndexAtOffset(dragPointerPos) ?: return@detectDragGesturesAfterLongPress
                                        if (idx != dragLastIdx && idx in visibleItems.indices) {
                                            dragLastIdx = idx
                                            applyRange(dragStartIdx, idx, select = dragSelectValue)
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        }
                                    },
                                    onDragEnd = {
                                        dragStartIdx = -1
                                        dragLastIdx = -1
                                        dragMoved = false
                                    },
                                    onDragCancel = {
                                        dragStartIdx = -1
                                        dragLastIdx = -1
                                        dragMoved = false
                                    }
                                )
                            },
                        contentPadding = PaddingValues(
                            start = 2.dp,
                            end = 2.dp,
                            top = 2.dp,
                            bottom = if (selectedPaths.isNotEmpty()) 88.dp else 12.dp
                        ),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        itemsIndexed(
                            items = visibleItems,
                            key = { _, item -> item.file.absolutePath }
                        ) { _, item ->
                            val isSelected = item.file.absolutePath in selectedPaths
                            GalleryMediaTile(
                                item = item,
                                isSelectionMode = isSelectionMode,
                                isSelected = isSelected,
                                onToggleSelect = {
                                    isSelectingExplicit = true
                                    togglePath(item.file.absolutePath)
                                },
                                onClick = {
                                    if (isSelectionMode) {
                                        togglePath(item.file.absolutePath)
                                    } else if (!item.isVideo) {
                                        val idx = visibleImageFiles.indexOfFirst {
                                            it.absolutePath == item.file.absolutePath
                                        }.coerceAtLeast(0)
                                        previewImagesState = visibleImageFiles to idx
                                    } else {
                                        onOpenRegularFile(item.file)
                                    }
                                }
                            )
                        }
                    }
                }
            }

            // Floating Bottom Action Bar when items are selected
            if (selectedPaths.isNotEmpty()) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    shape = RoundedCornerShape(16.dp),
                    tonalElevation = 6.dp,
                    shadowElevation = 6.dp
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            modifier = Modifier.weight(1f),
                            onClick = {
                                val chosen = allItems
                                    .asSequence()
                                    .filter { it.file.absolutePath in selectedPaths && it.file.exists() }
                                    .map { it.file }
                                    .toList()
                                if (chosen.isNotEmpty()) {
                                    onCompressSelected(chosen, defaultDestDir)
                                    exitSelectionMode()
                                }
                            }
                        ) {
                            Icon(Icons.Default.FolderZip, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.action_compress_count, selectedPaths.size),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                val chosen = allItems
                                    .asSequence()
                                    .filter { it.file.absolutePath in selectedPaths && it.file.exists() }
                                    .map { it.file }
                                    .toList()
                                if (chosen.isNotEmpty()) {
                                    onSendToPc(chosen)
                                    exitSelectionMode()
                                }
                            }
                        ) {
                            Icon(Icons.Rounded.Computer, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.gallery_send_pc), maxLines = 1)
                        }
                    }
                }
            }
        }
    }

    previewImagesState?.let { (imgs, idx) ->
        LocalImageGalleryDialog(
            imageFiles = imgs,
            initialIndex = idx,
            onDismiss = { previewImagesState = null }
        )
    }
}

@Composable
private fun GalleryMediaTile(
    item: GalleryMediaItem,
    isSelectionMode: Boolean,
    isSelected: Boolean,
    onToggleSelect: () -> Unit,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    var bitmap by remember(item.file.absolutePath) {
        mutableStateOf(GalleryThumbCache.get("${item.file.absolutePath}:${item.lastModified}"))
    }

    LaunchedEffect(item.file.absolutePath, item.lastModified) {
        if (bitmap == null) {
            bitmap = loadGalleryThumbnail(context, item)
        }
    }

    val primaryColor = MaterialTheme.colorScheme.primary
    Box(
        modifier = Modifier
            .aspectRatio(1f)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClick = onClick)
    ) {
        val bmp = bitmap
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = item.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (isSelected) {
                            Modifier
                                .padding(4.dp)
                                .clip(RoundedCornerShape(6.dp))
                        } else Modifier
                    )
            )
        }

        if (isSelected) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(primaryColor.copy(alpha = 0.22f))
                    .border(2.dp, primaryColor)
            )
        }

        if (item.isVideo) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(4.dp)
                    .background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 4.dp, vertical = 1.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(12.dp)
                )
                if (item.durationMs > 0L) {
                    Text(
                        text = formatDuration(item.durationMs),
                        color = Color.White,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }

        // Always-reachable corner checkbox (1-tap toggles selection without opening preview)
        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .size(34.dp)
                .clickable(onClick = onToggleSelect)
                .padding(6.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(
                        when {
                            isSelected -> primaryColor
                            isSelectionMode -> Color.Black.copy(alpha = 0.45f)
                            else -> Color.Black.copy(alpha = 0.25f)
                        }
                    )
                    .border(
                        width = 1.5.dp,
                        color = if (isSelected || isSelectionMode) Color.White else Color.White.copy(alpha = 0.7f),
                        shape = CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (isSelected) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        }
    }
}
