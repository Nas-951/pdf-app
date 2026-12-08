package com.example.pdfapp

import android.app.Activity
import android.content.Intent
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.pdfapp.ui.theme.PdfAppTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
            onPrev = viewModel::prevPage,
            onNext = viewModel::nextPage,
            onClose = viewModel::reset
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
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit
) {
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
                        modifier = Modifier.padding(end = 16.dp)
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
            ZoomablePdfPage(
                state = state,
                onPrev = onPrev,
                onNext = onNext,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            )

            Text(
                text = "Glissez vers le haut = page suivante  •  vers le bas = page précédente  •  2 doigts = zoom",
                fontSize = 11.sp,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.5f),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            )
        }
    }
}

@Composable
fun ZoomablePdfPage(
    state: PdfUiState,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier
) {
    var scale by remember(state.currentPage) { mutableFloatStateOf(1f) }
    var offset by remember(state.currentPage) { mutableStateOf(Offset.Zero) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .clipToBounds()
            .pointerInput(state.currentPage, state.totalPages) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var pointerCount = 1
                    var maxPointers = 1
                    var totalDragY = 0f

                    do {
                        val event = awaitPointerEvent()
                        pointerCount = event.changes.count { it.pressed }
                        maxPointers = maxOf(maxPointers, pointerCount)

                        if (pointerCount > 1) {
                            // --- LOGIQUE DU ZOOM ---
                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()
                            val newScale = (scale * zoomChange).coerceIn(1f, 8f)
                            
                            if (newScale != scale) {
                                val centroid = event.calculateCentroid(useCurrent = true)
                                val actualZoom = newScale / scale
                                val centerX = size.width / 2f
                                val centerY = size.height / 2f
                                
                                // Mathématique pour que le zoom se fasse sous les doigts
                                offset = Offset(
                                    x = (offset.x + centroid.x - centerX) * actualZoom - (centroid.x - centerX) + panChange.x,
                                    y = (offset.y + centroid.y - centerY) * actualZoom - (centroid.y - centerY) + panChange.y
                                )
                                scale = newScale
                            } else {
                                offset += panChange
                            }
                            
                            // Empêche de sortir de l'image quand on est zoomé
                            if (scale > 1f) {
                                val maxX = (scale - 1) * size.width / 2f
                                val maxY = (scale - 1) * size.height / 2f
                                offset = Offset(
                                    x = offset.x.coerceIn(-maxX, maxX),
                                    y = offset.y.coerceIn(-maxY, maxY)
                                )
                            } else {
                                offset = Offset.Zero
                            }
                            event.changes.forEach { it.consume() }
                        } else if (event.changes.isNotEmpty()) {
                            // --- LOGIQUE DU DÉPLACEMENT A 1 DOIGT ---
                            val drag = event.changes[0].positionChange()
                            if (scale > 1.05f) {
                                offset += drag
                                val maxX = (scale - 1) * size.width / 2f
                                val maxY = (scale - 1) * size.height / 2f
                                offset = Offset(
                                    x = offset.x.coerceIn(-maxX, maxX),
                                    y = offset.y.coerceIn(-maxY, maxY)
                                )
                                event.changes.forEach { it.consume() }
                            } else {
                                totalDragY += drag.y
                            }
                        }
                    } while (event.changes.any { it.pressed })

                    // Détection du glissé pour changer de page (uniquement si non zoomé)
                    if (maxPointers == 1 && scale <= 1.05f) {
                        when {
                            totalDragY < -120f -> onNext()
                            totalDragY > 120f -> onPrev()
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
                        translationX = offset.x,
                        translationY = offset.y
                    ),
                contentScale = ContentScale.Fit
            )
        }
        if (state.isLoading) {
            CircularProgressIndicator()
        }
    }
}
