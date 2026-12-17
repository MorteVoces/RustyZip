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
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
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
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

private enum class GalleryMediaFilter { ALL, PHOTOS, VIDEOS }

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

    return withContext(Dispatchers.IO) {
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
    val gridState = rememberLazyGridState()

    var allItems by remember { mutableStateOf<List<GalleryMediaItem>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var reloadNonce by remember { mutableIntStateOf(0) }

    var mediaFilter by remember { mutableStateOf(GalleryMediaFilter.ALL) }
    var selectedAlbum by remember { mutableStateOf<String?>(null) }

    var selectedPaths by remember { mutableStateOf<Set<String>>(emptySet()) }
    var lastSelectedPath by remember { mutableStateOf<String?>(null) }
    var previewImagesState by remember { mutableStateOf<Pair<List<File>, Int>?>(null) }

    val isSelectionMode = selectedPaths.isNotEmpty()

    LaunchedEffect(reloadNonce) {
        isLoading = true
        allItems = StorageModule.queryGalleryMediaFast(context)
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

    // Reset album filter if the previously selected album has no items under the new type filter
    LaunchedEffect(albums, selectedAlbum) {
        if (selectedAlbum != null && albums.none { it.first == selectedAlbum }) {
            selectedAlbum = null
        }
    }

    val visibleItems = remember(typeFiltered, selectedAlbum) {
        val album = selectedAlbum
        if (album == null) typeFiltered else typeFiltered.filter { it.bucketName == album }
    }

    val selectedTotalBytes = remember(allItems, selectedPaths) {
        if (selectedPaths.isEmpty()) 0L
        else allItems.asSequence().filter { it.file.absolutePath in selectedPaths }.sumOf { it.size }
    }

    val allVisibleSelected = remember(visibleItems, selectedPaths) {
        visibleItems.isNotEmpty() && visibleItems.all { it.file.absolutePath in selectedPaths }
    }

    BackHandler(enabled = isSelectionMode) {
        selectedPaths = emptySet()
        lastSelectedPath = null
    }

    fun selectRangeTo(targetIndex: Int) {
        val anchor = lastSelectedPath
        val anchorIndex = if (anchor != null) {
            visibleItems.indexOfFirst { it.file.absolutePath == anchor }
        } else -1
        if (anchorIndex < 0) {
            val path = visibleItems[targetIndex].file.absolutePath
            selectedPaths = selectedPaths + path
            lastSelectedPath = path
            return
        }
        val start = minOf(anchorIndex, targetIndex)
        val end = maxOf(anchorIndex, targetIndex)
        val rangePaths = (start..end).map { visibleItems[it].file.absolutePath }
        selectedPaths = selectedPaths + rangePaths
        lastSelectedPath = visibleItems[targetIndex].file.absolutePath
    }

    Scaffold(
        topBar = {
            if (isSelectionMode) {
                TopAppBar(
                    navigationIcon = {
                        IconButton(onClick = {
                            selectedPaths = emptySet()
                            lastSelectedPath = null
                        }) {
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
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    },
                    actions = {
                        if (visibleItems.isNotEmpty()) {
                            IconButton(onClick = {
                                selectedPaths = visibleItems.map { it.file.absolutePath }.toSet()
                                lastSelectedPath = visibleItems.lastOrNull()?.file?.absolutePath
                            }) {
                                Icon(
                                    Icons.Default.SelectAll,
                                    contentDescription = stringResource(R.string.gallery_select_all)
                                )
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
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = 2.dp,
                            end = 2.dp,
                            top = 2.dp,
                            bottom = if (isSelectionMode) 88.dp else 12.dp
                        ),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        itemsIndexed(
                            items = visibleItems,
                            key = { _, item -> item.file.absolutePath }
                        ) { index, item ->
                            val isSelected = item.file.absolutePath in selectedPaths
                            GalleryMediaTile(
                                item = item,
                                isSelectionMode = isSelectionMode,
                                isSelected = isSelected,
                                onClick = {
                                    if (isSelectionMode) {
                                        val p = item.file.absolutePath
                                        if (isSelected) {
                                            selectedPaths = selectedPaths - p
                                            if (lastSelectedPath == p) lastSelectedPath = null
                                        } else {
                                            selectedPaths = selectedPaths + p
                                            lastSelectedPath = p
                                        }
                                    } else if (!item.isVideo) {
                                        val imgs = visibleItems.filter { !it.isVideo }.map { it.file }
                                        val idx = imgs.indexOfFirst { it.absolutePath == item.file.absolutePath }
                                            .coerceAtLeast(0)
                                        previewImagesState = imgs to idx
                                    } else {
                                        onOpenRegularFile(item.file)
                                    }
                                },
                                onLongClick = {
                                    if (!isSelectionMode) {
                                        val p = item.file.absolutePath
                                        selectedPaths = setOf(p)
                                        lastSelectedPath = p
                                    } else {
                                        // Long-press a second item to select the entire range between them
                                        selectRangeTo(index)
                                    }
                                }
                            )
                        }
                    }
                }
            }

            // Floating Bottom Action Bar when items are selected
            if (isSelectionMode) {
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
                                    .filter { it.file.absolutePath in selectedPaths }
                                    .map { it.file }
                                if (chosen.isNotEmpty()) {
                                    onCompressSelected(chosen, defaultDestDir)
                                    selectedPaths = emptySet()
                                    lastSelectedPath = null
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
                                    .filter { it.file.absolutePath in selectedPaths }
                                    .map { it.file }
                                if (chosen.isNotEmpty()) {
                                    onSendToPc(chosen)
                                    selectedPaths = emptySet()
                                    lastSelectedPath = null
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GalleryMediaTile(
    item: GalleryMediaItem,
    isSelectionMode: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit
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
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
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

        if (isSelectionMode) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp)
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(
                        if (isSelected) primaryColor else Color.Black.copy(alpha = 0.45f)
                    )
                    .border(1.5.dp, Color.White, CircleShape),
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
