package com.example.pdfapp

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.pdfapp.ui.theme.PdfAppTheme
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        
        // --- LIGNE MAGIQUE POUR PDFBOX (indispensable pour éviter le crash) ---
        PDFBoxResourceLoader.init(applicationContext)
        
        setContent {
            PdfAppTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    AppRoot()
                }
            }
        }
    }
}

@Composable
fun AppRoot(viewModel: PdfViewModel = viewModel()) {
    val state by viewModel.uiState.collectAsState()
    val recents by viewModel.recents.collectAsState()
    val bookmarks by viewModel.bookmarks.collectAsState()
    val context = LocalContext.current

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            result.data?.data?.let { uri ->
                try {
                    context.contentResolver.takePersistableUriPermission(
                        uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                } catch (_: Exception) {}
                viewModel.loadPdf(uri)
            }
        }
    }

    if (state.bitmap == null) {
        HomeScreen(
            isLoading = state.isLoading,
            error = state.error,
            recents = recents,
            onOpenPdf = {
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "application/pdf"
                    addFlags(
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                    )
                }
                launcher.launch(intent)
            },
            onResumeRecent = viewModel::resumeRecent,
            onRemoveRecent = viewModel::removeRecent
        )
    } else {
        PdfViewerScreen(
            state = state,
            bookmarks = bookmarks,
            onPrev = viewModel::prevPage,
            onNext = viewModel::nextPage,
            onClose = viewModel::reset,
            onRequestHighQuality = viewModel::requestHighQuality,
            onToggleBookmark = viewModel::toggleBookmark,
            onJumpToBookmark = viewModel::goToPage,
            onSearch = viewModel::searchInCurrentPdf,
            onClearSearch = viewModel::clearSearch
        )
    }
}

@Composable
fun HomeScreen(
    isLoading: Boolean,
    error: String?,
    recents: List<RecentPdf>,
    onOpenPdf: () -> Unit,
    onResumeRecent: (RecentPdf) -> Unit,
    onRemoveRecent: (RecentPdf) -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(horizontal = 20.dp)
    ) {
        item {
            Spacer(Modifier.height(40.dp))
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "PDF App",
                    fontSize = 34.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.height(24.dp))
                if (isLoading) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                } else {
                    Button(
                        onClick = onOpenPdf,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.tertiary
                        )
                    ) {
                        Text("Ouvrir un PDF", fontSize = 18.sp)
                    }
                }
                error?.let {
                    Spacer(Modifier.height(12.dp))
                    Text(it, color = MaterialTheme.colorScheme.error)
                }
                Spacer(Modifier.height(32.dp))
            }
        }

        if (recents.isNotEmpty()) {
            item {
                Text(
                    text = "PDF récents",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
            }
            items(recents, key = { it.uri }) { recent ->
                RecentItemRow(
                    recent = recent,
                    onClick = { onResumeRecent(recent) },
                    onRemove = { onRemoveRecent(recent) }
                )
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.1f)
                )
            }
        }

        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
fun RecentItemRow(
    recent: RecentPdf,
    onClick: () -> Unit,
    onRemove: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = recent.fileName,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "Page ${recent.lastPage + 1} / ${recent.totalPages}",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f)
            )
        }
        TextButton(onClick = onRemove) {
            Text(
                text = "×",
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.tertiary
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PdfViewerScreen(
    state: PdfUiState,
    bookmarks: List<Int>,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit,
    onRequestHighQuality: () -> Unit,
    onToggleBookmark: () -> Unit,
    onJumpToBookmark: (Int) -> Unit,
    onSearch: (String) -> Unit,
    onClearSearch: () -> Unit
) {
    var isNightMode by rememberSaveable { mutableStateOf(false) }
    var showBookmarksDialog by rememberSaveable { mutableStateOf(false) }
    var showSearchDialog by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    val isCurrentBookmarked = state.currentPage in bookmarks

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = state.fileName ?: "",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                },
                navigationIcon = {
                    TextButton(onClick = onClose) {
                        Text("Fermer", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    }
                },
                actions = {
                    Text(
                        text = "${state.currentPage + 1} / ${state.totalPages}",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(end = 12.dp)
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
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = { isNightMode = !isNightMode }) {
                    Text(
                        text = if (isNightMode) "☀️ Jour" else "🌙 Nuit",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                TextButton(onClick = onToggleBookmark) {
                    Text(
                        text = if (isCurrentBookmarked) "★ Page" else "☆ Page",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isCurrentBookmarked) MaterialTheme.colorScheme.tertiary
                        else MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f)
                    )
                }
                TextButton(onClick = { showBookmarksDialog = true }) {
                    Text(
                        text = "Signets (${bookmarks.size})",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                TextButton(onClick = { showSearchDialog = true }) {
                    Text(
                        text = "🔍",
                        fontSize = 16.sp
                    )
                }
            }

            ZoomablePdfPage(
                state = state,
                onPrev = onPrev,
                onNext = onNext,
                onRequestHighQuality = onRequestHighQuality,
                isNightMode = isNightMode,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            )

            Text(
                text = "Glissez haut/bas = page  •  2 doigts = zoom  •  double-tap = zoom rapide",
                fontSize = 11.sp,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.5f),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            )
        }
    }

    if (showBookmarksDialog) {
        AlertDialog(
            onDismissRequest = { showBookmarksDialog = false },
            title = { Text("Signets") },
            text = {
                if (bookmarks.isEmpty()) {
                    Text(
                        "Aucun signet pour ce PDF.\n\nTape sur ☆ Page pour ajouter la page actuelle.",
                        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f)
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .heightIn(max = 400.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        bookmarks.forEach { page ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        onJumpToBookmark(page)
                                        showBookmarksDialog = false
                                    }
                                    .padding(vertical = 14.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "★",
                                    fontSize = 18.sp,
                                    color = MaterialTheme.colorScheme.tertiary,
                                    modifier = Modifier.padding(end = 12.dp)
                                )
                                Text(
                                    text = "Page ${page + 1}",
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onBackground
                                )
                            }
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.1f)
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showBookmarksDialog = false }) {
                    Text("Fermer")
                }
            }
        )
    }

    if (showSearchDialog) {
        AlertDialog(
            onDismissRequest = {
                showSearchDialog = false
                onClearSearch()
            },
            title = { Text("Rechercher dans le PDF") },
            text = {
                Column {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        label = { Text("Mot à chercher") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(
                            onSearch = {
                                onSearch(searchQuery)
                            }
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(12.dp))
                    if (state.isSearching) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.Center
                        ) {
                            CircularProgressIndicator()
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Recherche en cours...",
                            fontSize = 13.sp,
                            modifier = Modifier.fillMaxWidth(),
                            textAlign = TextAlign.Center,
                            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f)
                        )
                    } else if (state.searchResults.isNotEmpty()) {
                        Text(
                            "${state.searchResults.sumOf { it.occurrences }} résultat(s) sur ${state.searchResults.size} page(s)",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.height(8.dp))
                        Column(
                            modifier = Modifier
                                .heightIn(max = 300.dp)
                                .verticalScroll(rememberScrollState())
                        ) {
                            state.searchResults.forEach { result ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            onJumpToBookmark(result.pageIndex)
                                            showSearchDialog = false
                                            onClearSearch()
                                        }
                                        .padding(vertical = 12.dp, horizontal = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Page ${result.pageIndex + 1}",
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onBackground,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = "${result.occurrences}×",
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.tertiary
                                    )
                                }
                                HorizontalDivider(
                                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.1f)
                                )
                            }
                        }
                    } else if (state.lastSearchQuery.isNotBlank()) {
                        Text(
                            "Aucun résultat pour « ${state.lastSearchQuery} »",
                            fontSize = 14.sp,
                            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f)
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onSearch(searchQuery)
                    },
                    enabled = !state.isSearching && searchQuery.isNotBlank()
                ) {
                    Text("Rechercher")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showSearchDialog = false
                        onClearSearch()
                    }
                ) {
                    Text("Fermer")
                }
            }
        )
    }
}

private fun computeFitSize(bitmap: Bitmap?, containerSize: IntSize): Pair<Float, Float> {
    val cw = containerSize.width.toFloat()
    val ch = containerSize.height.toFloat()
    if (bitmap == null || bitmap.width == 0 || bitmap.height == 0) return cw to ch
    val imgRatio = bitmap.width.toFloat() / bitmap.height.toFloat()
    val containerRatio = cw / ch
    return if (containerRatio > imgRatio) {
        (ch * imgRatio) to ch
    } else {
        cw to (cw / imgRatio)
    }
}

private val NightModeColorMatrix = ColorMatrix(
    floatArrayOf(
        -1f, 0f, 0f, 0f, 255f,
        0f, -1f, 0f, 0f, 255f,
        0f, 0f, -1f, 0f, 255f,
        0f, 0f, 0f, 1f, 0f
    )
)

@Composable
fun ZoomablePdfPage(
    state: PdfUiState,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onRequestHighQuality: () -> Unit,
    isNightMode: Boolean,
    modifier: Modifier = Modifier
) {
    var scale by remember(state.currentPage) { mutableFloatStateOf(1f) }
    var translation by remember(state.currentPage) { mutableStateOf(Offset.Zero) }

    LaunchedEffect(scale) {
        if (scale > 1.5f) {
            delay(180)
            onRequestHighQuality()
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .clipToBounds()
            .pointerInput(state.currentPage, state.totalPages, state.bitmap) {
                var lastTapTime = 0L

                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val downTime = System.currentTimeMillis()
                    val downPos = down.position

                    var maxPointers = 1
                    var totalDragX = 0f
                    var totalDragY = 0f

                    do {
                        val event = awaitPointerEvent()
                        val pointerCount = event.changes.count { it.pressed }
                        maxPointers = maxOf(maxPointers, pointerCount)

                        if (pointerCount > 1) {
                            val zoom = event.calculateZoom()
                            val pan = event.calculatePan()
                            val centroid = event.calculateCentroid(useCurrent = true)

                            val newScale = (scale * zoom).coerceIn(1f, 8f)
                            val ratio = newScale / scale
                            val cx = size.width / 2f
                            val cy = size.height / 2f

                            var newTranslation = Offset(
                                x = translation.x * ratio + (centroid.x - cx) * (1f - ratio) + pan.x * ratio,
                                y = translation.y * ratio + (centroid.y - cy) * (1f - ratio) + pan.y * ratio
                            )

                            if (newScale > 1f) {
                                val (fitW, fitH) = computeFitSize(state.bitmap, size)
                                val maxX = ((fitW * newScale - size.width) / 2f).coerceAtLeast(0f)
                                val maxY = ((fitH * newScale - size.height) / 2f).coerceAtLeast(0f)
                                newTranslation = Offset(
                                    x = newTranslation.x.coerceIn(-maxX, maxX),
                                    y = newTranslation.y.coerceIn(-maxY, maxY)
                                )
                            } else {
                                newTranslation = Offset.Zero
                            }

                            translation = newTranslation
                            scale = newScale
                            event.changes.forEach { it.consume() }
                        } else if (event.changes.isNotEmpty()) {
                            val drag = event.changes[0].positionChange()
                            totalDragX += drag.x
                            totalDragY += drag.y

                            if (scale > 1.05f) {
                                var newTranslation = translation + drag
                                val (fitW, fitH) = computeFitSize(state.bitmap, size)
                                val maxX = ((fitW * scale - size.width) / 2f).coerceAtLeast(0f)
                                val maxY = ((fitH * scale - size.height) / 2f).coerceAtLeast(0f)
                                newTranslation = Offset(
                                    x = newTranslation.x.coerceIn(-maxX, maxX),
                                    y = newTranslation.y.coerceIn(-maxY, maxY)
                                )
                                translation = newTranslation
                                event.changes.forEach { it.consume() }
                            }
                        }
                    } while (event.changes.any { it.pressed })

                    val upTime = System.currentTimeMillis()
                    val duration = upTime - downTime
                    val totalDistance = Offset(totalDragX, totalDragY).getDistance()

                    if (maxPointers == 1 && scale <= 1.05f && duration > 100) {
                        if (totalDragY < -120f) {
                            onNext()
                            lastTapTime = 0L
                            return@awaitEachGesture
                        } else if (totalDragY > 120f) {
                            onPrev()
                            lastTapTime = 0L
                            return@awaitEachGesture
                        }
                    }

                    if (maxPointers == 1 && duration < 300 && totalDistance < 40f) {
                        if (upTime - lastTapTime < 350) {
                            val cx = size.width / 2f
                            val cy = size.height / 2f
                            if (scale > 1.05f) {
                                scale = 1f
                                translation = Offset.Zero
                            } else {
                                val targetScale = 2.5f
                                val ratio = targetScale / scale
                                var newTranslation = Offset(
                                    x = translation.x * ratio + (downPos.x - cx) * (1f - ratio),
                                    y = translation.y * ratio + (downPos.y - cy) * (1f - ratio)
                                )
                                val (fitW, fitH) = computeFitSize(state.bitmap, size)
                                val maxX = ((fitW * targetScale - size.width) / 2f).coerceAtLeast(0f)
                                val maxY = ((fitH * targetScale - size.height) / 2f).coerceAtLeast(0f)
                                newTranslation = Offset(
                                    x = newTranslation.x.coerceIn(-maxX, maxX),
                                    y = newTranslation.y.coerceIn(-maxY, maxY)
                                )
                                translation = newTranslation
                                scale = targetScale
                            }
                            lastTapTime = 0L
                        } else {
                            lastTapTime = upTime
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        state.bitmap?.let { bmp ->
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = "Page ${state.currentPage + 1}",
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer(
                        scaleX = scale,
                        scaleY = scale,
                        translationX = translation.x,
                        translationY = translation.y
                    ),
                contentScale = ContentScale.Fit,
                colorFilter = if (isNightMode) {
                    ColorFilter.colorMatrix(NightModeColorMatrix)
                } else null
            )
        }
        if (state.isLoading) {
            CircularProgressIndicator()
        }
    }
}
