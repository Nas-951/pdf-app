package com.example.pdfapp

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ModeNight
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FabPosition
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.pdfapp.ui.theme.PdfAppTheme
import com.github.barteksc.pdfviewer.PDFView
import com.github.barteksc.pdfviewer.scroll.DefaultScrollHandle
import com.github.barteksc.pdfviewer.util.FitPolicy
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            navigationBarStyle = SystemBarStyle.dark(Color.BLACK)
        )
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

    if (state.currentUri == null) {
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
            onClose = viewModel::reset,
            onToggleBookmark = viewModel::toggleBookmark,
            onJumpToPage = viewModel::setCurrentPage,
            onSearch = viewModel::searchInCurrentPdf,
            onClearSearch = viewModel::clearSearch,
            onExtractText = viewModel::extractTextForCurrentPage
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    isLoading: Boolean,
    error: String?,
    recents: List<RecentPdf>,
    onOpenPdf: () -> Unit,
    onResumeRecent: (RecentPdf) -> Unit,
    onRemoveRecent: (RecentPdf) -> Unit
) {
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    val view = LocalView.current
    val window = (view.context as Activity).window

    DisposableEffect(Unit) {
        val insetsController = WindowCompat.getInsetsController(window, view)
        insetsController.isAppearanceLightNavigationBars = false
        onDispose { }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = if (selectedTab == 0) "Nas PDF" else if (selectedTab == 1) "Favoris" else "Outils",
                        fontWeight = FontWeight.Bold,
                        fontSize = 24.sp,
                        color = if (selectedTab == 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onBackground
                    )
                },
                actions = {
                    if (selectedTab == 0) {
                        IconButton(onClick = { /* Future fonction recherche */ }) {
                            Icon(Icons.Default.Search, contentDescription = "Rechercher", tint = MaterialTheme.colorScheme.onBackground)
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                modifier = Modifier.statusBarsPadding()
            )
        },
        bottomBar = {
            NavigationBar(
                containerColor = MaterialTheme.colorScheme.surface,
                modifier = Modifier.navigationBarsPadding()
            ) {
                NavigationBarItem(
                    icon = { Icon(Icons.Default.Folder, contentDescription = "Fichiers") },
                    label = { Text("Fichiers") },
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 }
                )
                NavigationBarItem(
                    icon = { Icon(Icons.Default.Star, contentDescription = "Favoris") },
                    label = { Text("Favoris") },
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 }
                )
                NavigationBarItem(
                    icon = { Icon(Icons.Default.Build, contentDescription = "Outils") },
                    label = { Text("Outils") },
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 }
                )
            }
        },
        floatingActionButton = {
            if (selectedTab == 0) {
                FloatingActionButton(
                    onClick = onOpenPdf,
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(64.dp)
                ) {
                    Icon(Icons.Default.Add, contentDescription = "Ouvrir un PDF", modifier = Modifier.size(32.dp))
                }
            }
        },
        floatingActionButtonPosition = FabPosition.Center,
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (selectedTab) {
                0 -> TabFichiers(recents, onOpenPdf, onResumeRecent, onRemoveRecent, isLoading)
                1 -> TabFavoris(recents, onResumeRecent)
                2 -> TabOutils()
            }
        }

        if (isLoading) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.5f)),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            }
        }

        error?.let {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.BottomCenter
            ) {
                Text(
                    text = it,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier
                        .padding(16.dp)
                        .background(androidx.compose.ui.graphics.Color.Black, RoundedCornerShape(8.dp))
                        .padding(8.dp)
                )
            }
        }
    }
}

@Composable
fun TabFichiers(
    recents: List<RecentPdf>,
    onOpenPdf: () -> Unit,
    onResumeRecent: (RecentPdf) -> Unit,
    onRemoveRecent: (RecentPdf) -> Unit,
    isLoading: Boolean
) {
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item {
            Text(
                text = "Choisi pour vous",
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
            )
        }
        item {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item { ActionCard("Afficher", Icons.Default.Description) { onOpenPdf() } }
                item { ActionCard("Signets", Icons.Default.Star) { } }
                item { ActionCard("Mode Nuit", Icons.Default.ModeNight) { } }
            }
            Spacer(Modifier.height(24.dp))
        }
        item {
            Text(
                text = "PDF récents",
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            )
        }
        if (recents.isEmpty() && !isLoading) {
            item {
                Text(
                    "Aucun fichier récent.",
                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.5f),
                    modifier = Modifier.padding(16.dp)
                )
            }
        }
        items(recents, key = { it.uri }) { recent ->
            RecentItemRow(
                recent = recent,
                onClick = { onResumeRecent(recent) },
                onRemove = { onRemoveRecent(recent) }
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.1f))
        }
        item { Spacer(Modifier.height(100.dp)) }
    }
}

@Composable
fun TabFavoris(
    recents: List<RecentPdf>,
    onResumeRecent: (RecentPdf) -> Unit
) {
    val favoris = recents.filter { it.lastPage > 0 }

    if (favoris.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("Aucun favori pour le moment.", color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.5f))
        }
    } else {
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            items(favoris, key = { it.uri }) { recent ->
                RecentItemRow(
                    recent = recent,
                    onClick = { onResumeRecent(recent) },
                    onRemove = { }
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.1f))
            }
        }
    }
}

@Composable
fun TabOutils() {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                Icons.Default.Build,
                contentDescription = null,
                modifier = Modifier.size(64.dp),
                tint = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.height(16.dp))
            Text("Boîte à outils", fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text("Fusion, division, compression...", color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.5f))
            Spacer(Modifier.height(8.dp))
            Text("(Bientôt disponible)", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
fun ActionCard(title: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    Card(
        modifier = Modifier
            .size(width = 120.dp, height = 120.dp)
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondary),
        shape = RoundedCornerShape(12.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = icon,
                contentDescription = title,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(36.dp)
            )
            Spacer(Modifier.height(12.dp))
            Text(
                text = title,
                color = MaterialTheme.colorScheme.onSecondary,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

@Composable
fun RecentItemRow(recent: RecentPdf, onClick: () -> Unit, onRemove: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .background(MaterialTheme.colorScheme.secondary, RoundedCornerShape(8.dp)),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Default.Description, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        }
        Spacer(Modifier.width(16.dp))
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
        IconButton(onClick = onRemove) {
            Text("×", fontSize = 24.sp, color = MaterialTheme.colorScheme.tertiary)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PdfViewerScreen(
    state: PdfUiState,
    bookmarks: List<Int>,
    onClose: () -> Unit,
    onToggleBookmark: () -> Unit,
    onJumpToPage: (Int) -> Unit,
    onSearch: (String) -> Unit,
    onClearSearch: () -> Unit,
    onExtractText: ((String) -> Unit) -> Unit
) {
    var isNightMode by rememberSaveable { mutableStateOf(false) }
    var showBookmarksDialog by rememberSaveable { mutableStateOf(false) }
    var showSearchDialog by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    val isCurrentBookmarked = state.currentPage in bookmarks
    var pdfView by remember { mutableStateOf<PDFView?>(null) }

    val context = LocalContext.current
    val view = LocalView.current
    val window = (view.context as Activity).window

    val ttsHelper = remember { TtsHelper(context) }
    var isSpeaking by remember { mutableStateOf(false) }

    LaunchedEffect(state.currentPage) {
        if (isSpeaking) {
            ttsHelper.stop()
            isSpeaking = false
        }
    }

    DisposableEffect(ttsHelper) {
        onDispose {
            ttsHelper.shutdown()
        }
    }

    DisposableEffect(isNightMode) {
        val insetsController = WindowCompat.getInsetsController(window, view)
        insetsController.isAppearanceLightNavigationBars = !isNightMode
        onDispose {
            insetsController.isAppearanceLightNavigationBars = false
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = state.fileName ?: "Document PDF",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                },
                navigationIcon = {
                    TextButton(onClick = { ttsHelper.stop(); onClose() }) {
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
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                modifier = Modifier.statusBarsPadding()
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .navigationBarsPadding()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // ✅ BOUTON NUIT PERSONNALISÉ (Surface pour garantir le fond coloré)
                Surface(
                    onClick = { isNightMode = !isNightMode },
                    shape = RoundedCornerShape(20.dp),
                    color = if (isNightMode) MaterialTheme.colorScheme.primary else androidx.compose.ui.graphics.Color.Transparent,
                    contentColor = if (isNightMode) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onBackground,
                    border = if (isNightMode) null else BorderStroke(1.dp, MaterialTheme.colorScheme.onBackground.copy(alpha = 0.3f))
                ) {
                    Text(
                        text = if (isNightMode) "☀️ Jour" else "🌙 Nuit",
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                // ✅ BOUTON SIGNET PERSONNALISÉ
                Surface(
                    onClick = onToggleBookmark,
                    shape = RoundedCornerShape(20.dp),
                    color = if (isCurrentBookmarked) MaterialTheme.colorScheme.tertiary.copy(alpha = 0.2f) else androidx.compose.ui.graphics.Color.Transparent,
                    contentColor = if (isCurrentBookmarked) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onBackground,
                    border = if (isCurrentBookmarked) null else BorderStroke(1.dp, MaterialTheme.colorScheme.onBackground.copy(alpha = 0.3f))
                ) {
                    Text(
                        text = if (isCurrentBookmarked) "★ Page" else "☆ Page",
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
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
                    Text(text = "🔍", fontSize = 16.sp)
                }
            }

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                // ✅ LA CLÉ FORCE LA RECRÉATION DE LA VUE POUR APPLIQUER LE MODE NUIT
                androidx.compose.runtime.key(isNightMode) {
                    PdfAndroidView(
                        uri = state.currentUri!!,
                        currentPage = state.currentPage,
                        isNightMode = isNightMode,
                        onPageChanged = { page -> onJumpToPage(page) },
                        onViewCreated = { pdfView = it }
                    )
                }

                Surface(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 16.dp),
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
                    tonalElevation = 8.dp
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        
                        IconButton(onClick = {
                            if (isSpeaking) {
                                ttsHelper.stop()
                                isSpeaking = false
                            } else {
                                onExtractText { text ->
                                    if (text.isNotBlank()) {
                                        ttsHelper.speak(text)
                                        isSpeaking = true
                                    }
                                }
                            }
                        }) {
                            Icon(
                                imageVector = if (isSpeaking) Icons.Default.Stop else Icons.Default.PlayArrow,
                                contentDescription = "Écouter la page",
                                tint = if (isSpeaking) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurface
                            )
                        }
                        
                        Box(modifier = Modifier.width(1.dp).height(24.dp).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.2f)))

                        IconButton(onClick = {
                            val currentZoom = pdfView?.zoom ?: 1f
                            val newZoom = (currentZoom / 1.5f).coerceAtLeast(1f)
                            pdfView?.zoomWithAnimation(newZoom)
                        }) {
                            Icon(Icons.Default.Remove, contentDescription = "Zoom arrière", tint = MaterialTheme.colorScheme.onSurface)
                        }

                        IconButton(onClick = {
                            val currentZoom = pdfView?.zoom ?: 1f
                            val newZoom = (currentZoom * 1.5f).coerceAtMost(5f)
                            pdfView?.zoomWithAnimation(newZoom)
                        }) {
                            Icon(Icons.Default.Add, contentDescription = "Zoom avant", tint = MaterialTheme.colorScheme.primary)
                        }

                        Box(modifier = Modifier.width(1.dp).height(24.dp).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.2f)))

                        IconButton(onClick = {
                            val prev = state.currentPage - 1
                            if (prev >= 0) pdfView?.jumpTo(prev, true)
                        }) {
                            Icon(Icons.Default.KeyboardArrowLeft, contentDescription = "Page précédente", tint = MaterialTheme.colorScheme.onSurface)
                        }

                        IconButton(onClick = {
                            val next = state.currentPage + 1
                            if (next < state.totalPages) pdfView?.jumpTo(next, true)
                        }) {
                            Icon(Icons.Default.KeyboardArrowRight, contentDescription = "Page suivante", tint = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
            }
        }
    }

    if (showBookmarksDialog) {
        AlertDialog(
            onDismissRequest = { showBookmarksDialog = false },
            title = { Text("Signets") },
            text = {
                if (bookmarks.isEmpty()) {
                    Text("Aucun signet pour ce PDF.\n\nTape sur ☆ Page pour ajouter la page actuelle.", color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f))
                } else {
                    Column(modifier = Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) {
                        bookmarks.forEach { page ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        onJumpToPage(page)
                                        pdfView?.jumpTo(page, true)
                                        showBookmarksDialog = false
                                    }
                                    .padding(vertical = 14.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("★", fontSize = 18.sp, color = MaterialTheme.colorScheme.tertiary, modifier = Modifier.padding(end = 12.dp))
                                Text("Page ${page + 1}", fontSize = 16.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onBackground)
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.1f))
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showBookmarksDialog = false }) { Text("Fermer") } }
        )
    }

    if (showSearchDialog) {
        AlertDialog(
            onDismissRequest = { showSearchDialog = false; onClearSearch() },
            title = { Text("Rechercher dans le PDF") },
            text = {
                Column {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        label = { Text("Mot à chercher") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { onSearch(searchQuery) }),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(12.dp))
                    if (state.isSearching) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                            CircularProgressIndicator()
                        }
                        Spacer(Modifier.height(8.dp))
                        Text("Recherche en cours...", fontSize = 13.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f))
                    } else if (state.searchResults.isNotEmpty()) {
                        Text("${state.searchResults.sumOf { it.occurrences }} résultat(s) sur ${state.searchResults.size} page(s)", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.height(8.dp))
                        Column(modifier = Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState())) {
                            state.searchResults.forEach { result ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            onJumpToPage(result.pageIndex)
                                            pdfView?.jumpTo(result.pageIndex, true)
                                            showSearchDialog = false
                                            onClearSearch()
                                        }
                                        .padding(vertical = 12.dp, horizontal = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("Page ${result.pageIndex + 1}", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onBackground, modifier = Modifier.weight(1f))
                                    Text("${result.occurrences}×", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.tertiary)
                                }
                                HorizontalDivider(color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.1f))
                            }
                        }
                    } else if (state.lastSearchQuery.isNotBlank()) {
                        Text("Aucun résultat pour « ${state.lastSearchQuery} »", fontSize = 14.sp, color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { onSearch(searchQuery) }, enabled = !state.isSearching && searchQuery.isNotBlank()) { Text("Rechercher") }
            },
            dismissButton = {
                TextButton(onClick = { showSearchDialog = false; onClearSearch() }) { Text("Fermer") }
            }
        )
    }
}

@Composable
fun PdfAndroidView(
    uri: String,
    currentPage: Int,
    isNightMode: Boolean,
    onPageChanged: (Int) -> Unit,
    onViewCreated: (PDFView) -> Unit
) {
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { context ->
            PDFView(context, null).apply {
                // ✅ ON APPLIQUE LE MODE NUIT AVANT DE CHARGER LE PDF
                setNightMode(isNightMode) 
                fromUri(Uri.parse(uri))
                    .defaultPage(currentPage)
                    .enableSwipe(true)
                    .swipeHorizontal(false)
                    .enableDoubletap(true)
                    .pageFitPolicy(FitPolicy.WIDTH)
                    .pageSnap(false)
                    .pageFling(false)
                    .scrollHandle(DefaultScrollHandle(context))
                    .onPageChange { page, _ -> onPageChanged(page) }
                    .load()
                onViewCreated(this)
            }
        },
        update = { view ->
            view.setNightMode(isNightMode)
            view.invalidate()
            if (view.currentPage != currentPage) {
                view.jumpTo(currentPage, true)
            }
        }
    )
}
