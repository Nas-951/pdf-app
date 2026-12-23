package com.example.pdfapp

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Matrix
import android.graphics.RectF
import android.net.Uri
import android.provider.Settings
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import android.os.Environment
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.BlurOn
import androidx.compose.material.icons.filled.Backspace
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FormatListBulleted
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Checkbox
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FabPosition
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.pdfapp.ui.theme.PdfAppTheme
import com.infomaniak.lib.pdfview.PDFView
import com.infomaniak.lib.pdfview.scroll.DefaultScrollHandle
import com.infomaniak.lib.pdfview.util.FitPolicy
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader


/** Résultat de création : conserve aussi les droits réellement accordés par le fournisseur. */
data class CreatedPdfDocument(val uri: Uri, val grantedFlags: Int)

class PersistablePdfCreateDocument(private val mimeType: String) : ActivityResultContract<String, CreatedPdfDocument?>() {
    override fun createIntent(context: Context, input: String): Intent {
        return Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = mimeType
            putExtra(Intent.EXTRA_TITLE, input)
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
            )
        }
    }

    override fun parseResult(resultCode: Int, intent: Intent?): CreatedPdfDocument? {
        if (resultCode != Activity.RESULT_OK || intent?.data == null) return null
        return CreatedPdfDocument(intent.data!!, intent.flags)
    }
}

/** Persiste uniquement les droits de lecture/écriture effectivement retournés par Android. */
private fun persistCreatedPdfAccess(context: Context, result: CreatedPdfDocument): Boolean {
    val flags = result.grantedFlags
    val readWriteFlags = flags and (
        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    )
    if (flags and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION == 0) return false
    if (readWriteFlags and Intent.FLAG_GRANT_READ_URI_PERMISSION == 0) return false
    return try {
        context.contentResolver.takePersistableUriPermission(result.uri, readWriteFlags)
        context.contentResolver.persistedUriPermissions.any { permission ->
            permission.uri == result.uri && permission.isReadPermission
        }
    } catch (_: Exception) {
        false
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(navigationBarStyle = SystemBarStyle.dark(Color.BLACK))
        PDFBoxResourceLoader.init(applicationContext)
        setContent {
            PdfAppTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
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
    val allPdfs by viewModel.allPdfs.collectAsState()
    val bookmarks by viewModel.bookmarks.collectAsState()
    val explorerState by viewModel.explorerState.collectAsState()
    val context = LocalContext.current

    // Retour depuis les paramètres Android (autorisation "Tous les fichiers").
    val settingsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            Environment.isExternalStorageManager()
        ) {
            viewModel.scanAllPdfs()
        }
    }

    // Autorisations de lecture et d'écriture pour les anciennes versions Android.
    // L'autorisation WRITE est nécessaire pour supprimer des fichiers sur Android 7 à 9.
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        if (permissions[Manifest.permission.READ_EXTERNAL_STORAGE] == true) {
            viewModel.scanAllPdfs()
        }
    }

    // Demande l'autorisation puis lance automatiquement la recherche des PDF.
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (Environment.isExternalStorageManager()) {
                viewModel.scanAllPdfs()
            } else {
                // Ouvre la page système qui liste les applications.
                // L'utilisateur doit choisir Nas PDF puis activer l'accès.
                try {
                    settingsLauncher.launch(
                        Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
                    )
                } catch (_: Exception) {
                    // Si les paramètres ne peuvent pas être ouverts,
                    // l'utilisateur pourra toujours ouvrir un PDF manuellement.
                }
            }
        } else {
            if (
                context.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) ==
                PackageManager.PERMISSION_GRANTED
            ) {
                viewModel.scanAllPdfs()
            } else {
                val requestedPermissions = mutableListOf(Manifest.permission.READ_EXTERNAL_STORAGE)
                if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.Q) {
                    requestedPermissions.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                }
                permissionLauncher.launch(requestedPermissions.toTypedArray())
            }
        }
    }

    // Sélecteur pour ouvrir manuellement un PDF.
    val fileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            result.data?.data?.let { uri ->
                try {
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                } catch (_: Exception) {
                }
                viewModel.loadPdf(uri)
            }
        }
    }

    var pendingPreparedHighlight by remember { mutableStateOf<File?>(null) }
    var pendingHighlightCount by remember { mutableIntStateOf(0) }
    val createHighlightedPdfLauncher = rememberLauncherForActivityResult(
        PersistablePdfCreateDocument("application/pdf")
    ) { createdDocument ->
        val destinationUri = createdDocument?.uri
        val canKeepAccess = createdDocument?.let { persistCreatedPdfAccess(context, it) } == true
        val preparedFile = pendingPreparedHighlight
        val annotationCount = pendingHighlightCount
        pendingPreparedHighlight = null
        pendingHighlightCount = 0

        if (destinationUri != null && preparedFile != null) {
            viewModel.copyPreparedHighlight(
                preparedFile,
                annotationCount,
                destinationUri,
                recordRecentAfterSave = canKeepAccess
            ) { success, message ->
                val accessMessage = if (success && !canKeepAccess) " Le fichier est enregistré et ouvert, mais Android n'a pas accordé l'accès persistant : il ne sera pas conservé dans les récents et devra être rouvert depuis son emplacement après redémarrage." else ""
                Toast.makeText(context, message + accessMessage, Toast.LENGTH_LONG).show()
            }
        } else {
            preparedFile?.delete()
        }
    }

    var pendingPreparedInk by remember { mutableStateOf<File?>(null) }
    var pendingInkCount by remember { mutableIntStateOf(0) }
    val createInkPdfLauncher = rememberLauncherForActivityResult(
        PersistablePdfCreateDocument("application/pdf")
    ) { createdDocument ->
        val destinationUri = createdDocument?.uri
        val canKeepAccess = createdDocument?.let { persistCreatedPdfAccess(context, it) } == true
        val preparedFile = pendingPreparedInk
        val annotationCount = pendingInkCount
        if (destinationUri != null && preparedFile != null) {
            viewModel.copyPreparedInkDrawing(preparedFile, annotationCount, destinationUri, recordRecentAfterSave = canKeepAccess) { success, message ->
                if (success && pendingPreparedInk == preparedFile) {
                    pendingPreparedInk = null
                    pendingInkCount = 0
                }
                val accessMessage = if (success && !canKeepAccess) " Le fichier est enregistré et ouvert, mais Android n'a pas accordé l'accès persistant : il ne sera pas conservé dans les récents et devra être rouvert depuis son emplacement après redémarrage." else ""
                Toast.makeText(context, message + accessMessage, Toast.LENGTH_LONG).show()
            }
        }
        // Si l'utilisateur annule le sélecteur Android, on conserve le PDF préparé.
        // Les traits restent aussi dans le lecteur : il peut relancer l'enregistrement.
    }

    var pendingPreparedTextErase by remember { mutableStateOf<File?>(null) }
    var pendingTextEraseSourceUri by remember { mutableStateOf<String?>(null) }
    var pendingTextEraseRestorePage by remember { mutableIntStateOf(0) }
    val createTextErasePdfLauncher = rememberLauncherForActivityResult(
        PersistablePdfCreateDocument("application/pdf")
    ) { createdDocument ->
        val destinationUri = createdDocument?.uri
        val canKeepAccess = createdDocument?.let { persistCreatedPdfAccess(context, it) } == true
        val preparedFile = pendingPreparedTextErase
        val sourceUriString = pendingTextEraseSourceUri.orEmpty()
        val restorePage = pendingTextEraseRestorePage
        pendingPreparedTextErase = null
        pendingTextEraseSourceUri = null
        if (destinationUri != null && preparedFile != null) {
            viewModel.copyPreparedTextErase(preparedFile, destinationUri, sourceUriString) { success, message ->
                val accessMessage = if (success && !canKeepAccess) " Le fichier est enregistré et ouvert, mais Android n'a pas accordé l'accès persistant : il ne sera pas conservé dans les récents et devra être rouvert depuis son emplacement après redémarrage." else ""
                Toast.makeText(context, message + accessMessage, Toast.LENGTH_LONG).show()
                if (success && state.currentUri == sourceUriString) {
                    viewModel.loadPdf(destinationUri, restorePage, recordRecent = canKeepAccess)
                }
                preparedFile.delete()
            }
        } else {
            preparedFile?.delete()
        }
    }

    if (state.currentUri == null) {
        HomeScreen(
            isLoading = state.isLoading,
            error = state.error,
            recents = recents,
            allPdfs = allPdfs,
            thumbnails = viewModel.thumbnails,
            explorerState = explorerState,
            onOpenPdf = {
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "application/pdf"
                    addFlags(
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or
                            Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                    )
                }
                fileLauncher.launch(intent)
            },
            onOpenExplorer = viewModel::openFileExplorer,
            onNavigateExplorer = viewModel::navigateExplorerTo,
            onNavigateExplorerUp = viewModel::navigateExplorerUp,
            onRefreshExplorer = viewModel::refreshExplorer,
            onOpenExplorerPdf = viewModel::openExplorerPdf,
            onDeleteExplorerPdf = viewModel::deleteExplorerPdf,
            onLoadThumbnail = viewModel::loadThumbnail,
            onAddPdfsToRecents = viewModel::addPdfsToRecents,
            onResumeRecent = viewModel::resumeRecent,
            onOpenScannedPdf = { file -> viewModel.loadPdf(Uri.fromFile(file)) },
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
            onExtractText = viewModel::extractTextForCurrentPage,
            onHighlightSelected = { selectedText, selectedRects ->
                viewModel.prepareHighlightedCopy(selectedText, selectedRects) { preparedFile, annotationCount, error ->
                    if (preparedFile == null) {
                        Toast.makeText(context, error, Toast.LENGTH_LONG).show()
                    } else {
                        pendingPreparedHighlight = preparedFile
                        pendingHighlightCount = annotationCount
                        val baseName = (state.fileName ?: "document.pdf").substringBeforeLast(".")
                        createHighlightedPdfLauncher.launch("${baseName}_surligne.pdf")
                    }
                }
            },
            onSaveDrawing = { strokes ->
                viewModel.prepareInkDrawingCopy(strokes) { preparedFile, annotationCount, error ->
                    if (preparedFile == null) {
                        Toast.makeText(context, error, Toast.LENGTH_LONG).show()
                    } else {
                        pendingPreparedInk?.takeIf { it != preparedFile }?.delete()
                        pendingPreparedInk = preparedFile
                        pendingInkCount = annotationCount
                        val baseName = (state.fileName ?: "document.pdf").substringBeforeLast(".")
                        createInkPdfLauncher.launch("${baseName}_dessin.pdf")
                    }
                }
            },
            onApplyTextErasePaths = { paths, selectionRects ->
                val sourceUriForErase = state.currentUri.orEmpty()
                val restorePageAfterErase = state.currentPage
                viewModel.prepareTextErasePathsCopy(paths, selectionRects) { preparedFile, removedCount, error ->
                    if (preparedFile == null) {
                        Toast.makeText(context, error, Toast.LENGTH_LONG).show()
                    } else {
                        pendingPreparedTextErase?.takeIf { it != preparedFile }?.delete()
                        pendingPreparedTextErase = preparedFile
                        pendingTextEraseSourceUri = sourceUriForErase
                        pendingTextEraseRestorePage = restorePageAfterErase
                        val baseName = (state.fileName ?: "document.pdf").substringBeforeLast(".")
                        createTextErasePdfLauncher.launch("${baseName}_texte_corrige.pdf")
                        Toast.makeText(context, "$removedCount caractère(s) supprimé(s) dans la copie préparée.", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    isLoading: Boolean, 
    error: String?, 
    recents: List<RecentPdf>,
    allPdfs: List<File>,
    thumbnails: Map<String, android.graphics.Bitmap>,
    explorerState: FileExplorerState,
    onOpenPdf: () -> Unit,
    onOpenExplorer: () -> Unit,
    onNavigateExplorer: (File) -> Unit,
    onNavigateExplorerUp: () -> Unit,
    onRefreshExplorer: () -> Unit,
    onOpenExplorerPdf: (File) -> Unit,
    onDeleteExplorerPdf: (File) -> Unit,
    onLoadThumbnail: (String) -> Unit,
    onAddPdfsToRecents: (List<File>) -> Unit,
    onResumeRecent: (RecentPdf) -> Unit,
    onOpenScannedPdf: (File) -> Unit,
    onRemoveRecent: (RecentPdf) -> Unit
) {
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var showFolderDialog by rememberSaveable { mutableStateOf(false) }
    var explorerSearchQuery by rememberSaveable { mutableStateOf("") }
    var selectedPdfPaths by rememberSaveable { mutableStateOf(setOf<String>()) }
    var filePendingDelete by remember { mutableStateOf<File?>(null) }
    val view = LocalView.current
    val window = (view.context as Activity).window

    DisposableEffect(Unit) {
        WindowCompat.getInsetsController(window, view).isAppearanceLightNavigationBars = false
        onDispose { }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { 
                    Text(
                        text = if (selectedTab == 0) "NAS PDF PRO" else if (selectedTab == 1) "Favoris" else "Outils", 
                        fontWeight = FontWeight.Bold, 
                        fontSize = 21.sp, 
                        color = if (selectedTab == 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onBackground
                    ) 
                },
                actions = { 
                    if (selectedTab == 0) {
                        // Accès unique et harmonisé à l'explorateur interne.
                        IconButton(onClick = { onOpenExplorer(); showFolderDialog = true }) {
                            Icon(Icons.Outlined.FolderOpen, contentDescription = "Parcourir les dossiers", tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                modifier = Modifier.statusBarsPadding()
            )
        },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface, modifier = Modifier.navigationBarsPadding()) {
                val navColors = NavigationBarItemDefaults.colors(
                    selectedIconColor = MaterialTheme.colorScheme.primary,
                    selectedTextColor = MaterialTheme.colorScheme.primary,
                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                )
                NavigationBarItem(
                    icon = { Icon(Icons.Outlined.FolderOpen, contentDescription = "Fichiers") },
                    label = { Text("Fichiers") },
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    colors = navColors
                )
                NavigationBarItem(
                    icon = { Icon(Icons.Outlined.StarBorder, contentDescription = "Favoris") },
                    label = { Text("Favoris") },
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    colors = navColors
                )
                NavigationBarItem(
                    icon = { Icon(Icons.Outlined.Build, contentDescription = "Outils") },
                    label = { Text("Outils") },
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    colors = navColors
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
        Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            when (selectedTab) {
                0 -> TabFichiers(recents, allPdfs, thumbnails, onOpenPdf, onResumeRecent, onOpenScannedPdf, onLoadThumbnail, onAddPdfsToRecents, onRemoveRecent, isLoading, onGoToFavoris = { selectedTab = 1 })
                1 -> TabFavoris(recents, thumbnails, onResumeRecent)
                2 -> TabOutils()
            }
        }
        if (isLoading) {
            Box(modifier = Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.5f)), contentAlignment = Alignment.Center) { 
                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary) 
            }
        }
        error?.let { 
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) { 
                Text(text = it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp).background(androidx.compose.ui.graphics.Color.Black, RoundedCornerShape(8.dp)).padding(8.dp)) 
            } 
        }
    }

    // Explorateur de fichiers intégré : aucune ouverture du sélecteur Android.
    BackHandler(enabled = showFolderDialog) {
        if (explorerState.canNavigateUp) {
            onNavigateExplorerUp()
        } else {
            showFolderDialog = false
        }
    }

    if (showFolderDialog) {
        Dialog(
            onDismissRequest = { showFolderDialog = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.background
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .padding(16.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = {
                                if (explorerState.canNavigateUp) onNavigateExplorerUp()
                                else showFolderDialog = false
                            }
                        ) {
                            Icon(
                                if (explorerState.canNavigateUp) Icons.Default.ArrowBack else Icons.Outlined.FolderOpen,
                                contentDescription = if (explorerState.canNavigateUp) "Dossier parent" else "Fermer"
                            )
                        }

                        Text(
                            "Explorateur de fichiers",
                            modifier = Modifier.weight(1f),
                            fontSize = 19.sp,
                            fontWeight = FontWeight.Bold
                        )

                        TextButton(onClick = onRefreshExplorer) { Text("Actualiser") }
                        TextButton(onClick = { showFolderDialog = false }) { Text("Fermer") }
                    }

                    val visiblePdfs = if (explorerSearchQuery.isBlank()) {
                        explorerState.entries.filter { it.isFile && it.extension.equals("pdf", ignoreCase = true) }
                    } else {
                        allPdfs.filter {
                            it.name.contains(explorerSearchQuery.trim(), ignoreCase = true)
                        }
                    }
                    val displayedEntries = if (explorerSearchQuery.isBlank()) explorerState.entries else visiblePdfs

                    OutlinedTextField(
                        value = explorerSearchQuery,
                        onValueChange = { explorerSearchQuery = it },
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                        singleLine = true,
                        label = { Text("Rechercher un PDF sur le téléphone") },
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = "Rechercher") }
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("${selectedPdfPaths.size} PDF sélectionné(s)", modifier = Modifier.weight(1f), fontSize = 13.sp)
                        TextButton(onClick = {
                            selectedPdfPaths = if (visiblePdfs.isNotEmpty() && visiblePdfs.all { it.absolutePath in selectedPdfPaths }) {
                                selectedPdfPaths - visiblePdfs.map { it.absolutePath }.toSet()
                            } else {
                                selectedPdfPaths + visiblePdfs.map { it.absolutePath }
                            }
                        }) { Text(if (visiblePdfs.isNotEmpty() && visiblePdfs.all { it.absolutePath in selectedPdfPaths }) "Tout désélectionner" else "Tout sélectionner") }
                    }
                    Button(
                        onClick = {
                            val selectedFiles = selectedPdfPaths
                                .map { File(it) }
                                .filter { it.isFile && it.name.endsWith(".pdf", ignoreCase = true) }
                            onAddPdfsToRecents(selectedFiles)
                            selectedPdfPaths = emptySet()
                            showFolderDialog = false
                        },
                        enabled = selectedPdfPaths.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Ajouter ${selectedPdfPaths.size} PDF aux récents")
                    }

                    Text(
                        text = if (explorerSearchQuery.isBlank()) explorerState.currentDirectory.absolutePath else "Résultats de recherche sur le téléphone",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.65f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 8.dp, bottom = 12.dp)
                    )

                    HorizontalDivider()

                    when {
                        explorerState.isLoading -> {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator()
                            }
                        }
                        explorerState.error != null -> {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text(
                                    explorerState.error,
                                    color = MaterialTheme.colorScheme.error,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                        displayedEntries.isEmpty() -> {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text(
                                    if (explorerSearchQuery.isBlank()) "Aucun sous-dossier ni PDF dans ce dossier." else "Aucun PDF correspondant à cette recherche.",
                                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.65f),
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                        else -> {
                            LazyColumn(modifier = Modifier.fillMaxSize()) {
                                items(
                                    items = displayedEntries,
                                    key = { it.absolutePath }
                                ) { entry ->
                                    if (entry.isFile) {
                                        val entryUri = Uri.fromFile(entry).toString()
                                        LaunchedEffect(entry.absolutePath) { onLoadThumbnail(entryUri) }
                                    }
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                if (entry.isDirectory) {
                                                    onNavigateExplorer(entry)
                                                } else {
                                                    onOpenExplorerPdf(entry)
                                                    showFolderDialog = false
                                                }
                                            }
                                            .padding(horizontal = 8.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        if (entry.isFile) {
                                            Checkbox(
                                                checked = entry.absolutePath in selectedPdfPaths,
                                                onCheckedChange = { checked ->
                                                    selectedPdfPaths = if (checked) selectedPdfPaths + entry.absolutePath else selectedPdfPaths - entry.absolutePath
                                                }
                                            )
                                        } else {
                                            Spacer(Modifier.width(48.dp))
                                        }
                                        if (entry.isDirectory) {
                                            Icon(
                                                imageVector = Icons.Outlined.FolderOpen,
                                                contentDescription = "Dossier",
                                                tint = MaterialTheme.colorScheme.tertiary,
                                                modifier = Modifier.size(34.dp)
                                            )
                                        } else {
                                            val preview = thumbnails[Uri.fromFile(entry).toString()]
                                            if (preview != null) {
                                                Image(
                                                    bitmap = preview.asImageBitmap(),
                                                    contentDescription = "Aperçu de ${entry.name}",
                                                    modifier = Modifier.width(48.dp).height(64.dp),
                                                    contentScale = ContentScale.Crop
                                                )
                                            } else {
                                                Box(
                                                    modifier = Modifier.width(48.dp).height(64.dp).background(MaterialTheme.colorScheme.secondary, RoundedCornerShape(4.dp)),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Icon(Icons.Outlined.Description, contentDescription = "PDF", tint = MaterialTheme.colorScheme.primary)
                                                }
                                            }
                                        }
                                        Spacer(Modifier.width(14.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                entry.name,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                fontWeight = if (entry.isDirectory) FontWeight.SemiBold else FontWeight.Normal
                                            )
                                            if (entry.isDirectory) {
                                                Text(
                                                    "Dossier",
                                                    fontSize = 11.sp,
                                                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.55f)
                                                )
                                            } else {
                                                Text(
                                                    "Modifié : ${formatNasPdfDate(entry.lastModified())} · ${formatNasPdfSize(entry.length())}",
                                                    fontSize = 11.sp,
                                                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.60f),
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                        if (entry.isFile) {
                                            IconButton(
                                                onClick = { filePendingDelete = entry },
                                                modifier = Modifier.size(40.dp)
                                            ) {
                                                Icon(
                                                    Icons.Default.Delete,
                                                    contentDescription = "Supprimer ${entry.name}",
                                                    tint = MaterialTheme.colorScheme.error
                                                )
                                            }
                                        }
                                    }
                                    HorizontalDivider(
                                        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.08f)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    filePendingDelete?.let { file ->
        AlertDialog(
            onDismissRequest = { filePendingDelete = null },
            title = { Text("Supprimer ce PDF ?") },
            text = { Text("Le fichier « ${file.name} » sera définitivement supprimé du téléphone. Cette action est irréversible.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteExplorerPdf(file)
                        selectedPdfPaths = selectedPdfPaths - file.absolutePath
                        filePendingDelete = null
                    }
                ) { Text("Supprimer", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { filePendingDelete = null }) { Text("Annuler") }
            }
        )
    }
}

@Composable
fun TabFichiers(
    recents: List<RecentPdf>,
    allPdfs: List<File>,
    thumbnails: Map<String, android.graphics.Bitmap>,
    onOpenPdf: () -> Unit,
    onResumeRecent: (RecentPdf) -> Unit,
    onOpenScannedPdf: (File) -> Unit,
    onLoadThumbnail: (String) -> Unit,
    onAddPdfsToRecents: (List<File>) -> Unit,
    onRemoveRecent: (RecentPdf) -> Unit,
    isLoading: Boolean,
    onGoToFavoris: () -> Unit
) {
    var selectedAllPdfPaths by rememberSaveable { mutableStateOf(setOf<String>()) }
    val visibleAllPdfs = allPdfs
    val orderedRecents = recents.sortedByDescending { it.lastOpened }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 140.dp),
        contentPadding = PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Text(text = "ACCÈS RAPIDE", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 10.dp, bottom = 8.dp))
        }
        
        item(span = { GridItemSpan(maxLineSpan) }) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                item { ActionCard("Reprendre", Icons.Outlined.History) { 
                    orderedRecents.firstOrNull()?.let { onResumeRecent(it) } ?: onOpenPdf()
                } }
            }
            Spacer(Modifier.height(16.dp))
        }

        item(span = { GridItemSpan(maxLineSpan) }) {
            Text(text = "Récemment ouverts", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onBackground, modifier = Modifier.padding(vertical = 8.dp))
        }

        if (recents.isEmpty() && !isLoading) {
            item(span = { GridItemSpan(maxLineSpan) }) { 
                Text("Aucun fichier récent.", color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.5f), modifier = Modifier.padding(16.dp)) 
            }
        }

        items(orderedRecents, key = { it.uri }) { recent ->
            PdfGridItem(
                recent = recent,
                thumbnail = thumbnails[recent.uri],
                onClick = { onResumeRecent(recent) },
                onRemove = { onRemoveRecent(recent) }
            )
        }

        item(span = { GridItemSpan(maxLineSpan) }) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Tous les PDF · ${visibleAllPdfs.size}", modifier = Modifier.weight(1f), fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                TextButton(onClick = {
                    selectedAllPdfPaths = if (visibleAllPdfs.isNotEmpty() && visibleAllPdfs.all { it.absolutePath in selectedAllPdfPaths }) emptySet() else visibleAllPdfs.map { it.absolutePath }.toSet()
                }) {
                    Text(if (visibleAllPdfs.isNotEmpty() && visibleAllPdfs.all { it.absolutePath in selectedAllPdfPaths }) "Tout désélectionner" else "Tout sélectionner")
                }
            }
        }

        item(span = { GridItemSpan(maxLineSpan) }) {
            Column {
                Text("${selectedAllPdfPaths.size} PDF sélectionné(s).", fontSize = 12.sp, color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.65f))
                Button(
                    onClick = {
                        val selectedFiles = visibleAllPdfs.filter { it.absolutePath in selectedAllPdfPaths }
                        onAddPdfsToRecents(selectedFiles)
                        selectedAllPdfPaths = emptySet()
                    },
                    enabled = visibleAllPdfs.any { it.absolutePath in selectedAllPdfPaths },
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
                ) {
                    Text("Ajouter ${selectedAllPdfPaths.size} PDF aux récents")
                }
            }
        }

        items(visibleAllPdfs, key = { it.absolutePath }) { file ->
            LaunchedEffect(file.absolutePath) { onLoadThumbnail(Uri.fromFile(file).toString()) }
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondary),
                shape = RoundedCornerShape(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val preview = thumbnails[Uri.fromFile(file).toString()]
                    if (preview != null) {
                        Image(
                            bitmap = preview.asImageBitmap(),
                            contentDescription = "Aperçu de ${file.name}",
                            modifier = Modifier.width(54.dp).height(72.dp),
                            contentScale = ContentScale.Crop
                        )
                    } else {
                        Box(
                            modifier = Modifier.width(54.dp).height(72.dp).background(MaterialTheme.colorScheme.background.copy(alpha = 0.3f), RoundedCornerShape(4.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Outlined.Description, contentDescription = "PDF", tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                    Checkbox(
                        checked = file.absolutePath in selectedAllPdfPaths,
                        onCheckedChange = { checked ->
                            selectedAllPdfPaths = if (checked) selectedAllPdfPaths + file.absolutePath else selectedAllPdfPaths - file.absolutePath
                        }
                    )
                    Column(
                        modifier = Modifier.weight(1f).clickable { onOpenScannedPdf(file) }.padding(vertical = 8.dp)
                    ) {
                        Text(file.name, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSecondary)
                        Text("${file.parentFile?.name ?: "Stockage"} · ${formatNasPdfSize(file.length())}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSecondary.copy(alpha = 0.65f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("Modifié : ${formatNasPdfDate(file.lastModified())}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSecondary.copy(alpha = 0.55f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }

        item(span = { GridItemSpan(maxLineSpan) }) {
            Spacer(Modifier.height(100.dp))
        }
    }
}

@Composable
fun PdfGridItem(
    recent: RecentPdf, 
    thumbnail: android.graphics.Bitmap?,
    onClick: () -> Unit, 
    onRemove: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondary),
        shape = RoundedCornerShape(12.dp)
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            if (thumbnail != null) {
                Image(
                    bitmap = thumbnail.asImageBitmap(),
                    contentDescription = recent.fileName,
                    modifier = Modifier.fillMaxWidth().aspectRatio(0.75f),
                    contentScale = ContentScale.Crop
                )
            } else {
                Box(modifier = Modifier.fillMaxWidth().aspectRatio(0.75f).background(MaterialTheme.colorScheme.background.copy(alpha = 0.3f)), contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.Description, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(48.dp))
                }
            }
            IconButton(
                onClick = onRemove,
                modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).size(28.dp).background(MaterialTheme.colorScheme.background.copy(alpha = 0.7f), RoundedCornerShape(50))
            ) {
                Text("×", fontSize = 18.sp, color = MaterialTheme.colorScheme.tertiary, fontWeight = FontWeight.Bold)
            }
        }
        Column(modifier = Modifier.padding(12.dp)) {
            Text(text = recent.fileName, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(text = "Page ${recent.lastPage + 1} / ${recent.totalPages}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSecondary.copy(alpha = 0.6f))
            Text(text = "Ouvert : ${formatNasPdfDate(recent.lastOpened)}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSecondary.copy(alpha = 0.6f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(text = formatNasPdfSize(recent.fileSize), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSecondary.copy(alpha = 0.6f))
        }
    }
}

private fun formatNasPdfDate(timestamp: Long): String {
    if (timestamp <= 0L) return "Date inconnue"
    return try {
        SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault()).format(Date(timestamp))
    } catch (_: Exception) {
        "Date inconnue"
    }
}

private fun formatNasPdfSize(bytes: Long): String {
    if (bytes <= 0L) return "Taille inconnue"
    val kb = 1024.0
    val mb = kb * 1024.0
    val gb = mb * 1024.0
    return when {
        bytes >= gb -> String.format(Locale.getDefault(), "%.2f Go", bytes / gb)
        bytes >= mb -> String.format(Locale.getDefault(), "%.2f Mo", bytes / mb)
        bytes >= kb -> String.format(Locale.getDefault(), "%.1f Ko", bytes / kb)
        else -> "$bytes octets"
    }
}

@Composable
fun TabFavoris(recents: List<RecentPdf>, thumbnails: Map<String, android.graphics.Bitmap>, onResumeRecent: (RecentPdf) -> Unit) {
    val favoris = recents.filter { it.lastPage > 0 }
    if (favoris.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { 
            Text("Aucun favori pour le moment.", color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.5f)) 
        }
    } else {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 140.dp),
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            items(favoris, key = { it.uri }) { recent ->
                PdfGridItem(recent, thumbnails[recent.uri], onClick = { onResumeRecent(recent) }, onRemove = { })
            }
        }
    }
}

@Composable
fun TabOutils() {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Default.Build, contentDescription = null, modifier = Modifier.size(64.dp), tint = MaterialTheme.colorScheme.primary)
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
        modifier = Modifier.size(width = 110.dp, height = 110.dp).clickable(onClick = onClick), 
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondary), 
        shape = RoundedCornerShape(18.dp)
    ) {
        Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(imageVector = icon, contentDescription = title, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(30.dp))
            Spacer(Modifier.height(8.dp))
            Text(text = title, color = MaterialTheme.colorScheme.onSecondary, fontWeight = FontWeight.Medium, fontSize = 13.sp)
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
    onExtractText: ((String) -> Unit) -> Unit,
    onHighlightSelected: (String, Map<Int, List<RectF>>) -> Unit,
    onSaveDrawing: (List<NormalizedInkStroke>) -> Unit,
    onApplyTextErasePaths: (List<PdfTextEraserGeometry.ErasePath>, List<PdfTextEraserGeometry.EraseRect>) -> Unit
) {
    var isNightMode by rememberSaveable { mutableStateOf(false) }
    var showBookmarksDialog by rememberSaveable { mutableStateOf(false) }
    var showSearchDialog by rememberSaveable { mutableStateOf(false) }
    var showTocDialog by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var showMenu by remember { mutableStateOf(false) }
    var showAnnotationMenu by rememberSaveable { mutableStateOf(false) }
    var showCustomColorDialog by rememberSaveable { mutableStateOf(false) }
    var customColorHex by rememberSaveable { mutableStateOf("#FF0000") }
    var isDrawingMode by rememberSaveable { mutableStateOf(false) }
    var isEditingMode by rememberSaveable { mutableStateOf(false) }
    var selectedEditorCategory by rememberSaveable { mutableStateOf("Dessin") }
    var showEditorTools by rememberSaveable { mutableStateOf(false) }
    var isPipetteMode by rememberSaveable { mutableStateOf(false) }
    var selectedDrawingColor by rememberSaveable { mutableIntStateOf(Color.RED) }
    var drawingStrokeWidthDp by rememberSaveable { mutableStateOf(2.5f) }
    var selectedDrawingTool by rememberSaveable { mutableStateOf("PENCIL") }
    var isEraserSelected by rememberSaveable { mutableStateOf(false) }
    // Réglages de gomme conservés même lorsque le panneau d'édition est fermé.
    var eraserMode by rememberSaveable { mutableStateOf("PARTIAL") }
    var eraserSizeDp by rememberSaveable { mutableStateOf(18f) }
    var isTextEraserSelected by rememberSaveable { mutableStateOf(false) }
    var textEraserSizeDp by rememberSaveable { mutableStateOf(18f) }
    var pendingTextErasePaths by remember { mutableStateOf<List<PdfTextEraserGeometry.ErasePath>>(emptyList()) }
    val collectTextErasePath: (Int, List<PdfTextEraserGeometry.NormalizedPoint>, Float, Float) -> Unit =
        { page, path, radiusX, radiusY ->
            pendingTextErasePaths = pendingTextErasePaths + PdfTextEraserGeometry.ErasePath(
                page, path, radiusX, radiusY
            )
        }
    var airbrushSizeDp by rememberSaveable { mutableStateOf(24f) }
    var airbrushIntensity by rememberSaveable { mutableStateOf(0.55f) }
    val drawingPalette = listOf(
        Color.RED, Color.BLACK, Color.BLUE, Color.GREEN,
        Color.MAGENTA, Color.rgb(255, 140, 0), Color.rgb(128, 0, 128)
    )
    var selectedText by remember { mutableStateOf("") }
    var selectedTextRects by remember { mutableStateOf<Map<Int, List<RectF>>>(emptyMap()) }
    var showSelectionDialog by remember { mutableStateOf(false) }
    var showErasePagePicker by remember { mutableStateOf(false) }
    var erasePageNumbers by rememberSaveable { mutableStateOf("") }
    val isCurrentBookmarked = state.currentPage in bookmarks
    var pdfView by remember { mutableStateOf<PDFView?>(null) }
    var controlsVisible by rememberSaveable { mutableStateOf(true) }
    var showExitDrawingDialog by rememberSaveable { mutableStateOf(false) }
    var exitDialogDestination by rememberSaveable { mutableStateOf("HOME") }
    var controlsActivity by remember { mutableIntStateOf(0) }
    val context = LocalContext.current
    fun revealReaderControls() {
        controlsVisible = true
        controlsActivity++
    }


    // Les rectangles natifs de PDFium sont conservés tels quels (origine bas-gauche).
    // Le moteur les convertit dans le repère normalisé des glyphes (origine haut-gauche).
    fun selectedTextEraseRects(): List<PdfTextEraserGeometry.EraseRect> {
        val reader = pdfView ?: return emptyList()
        return selectedTextRects.flatMap { (pageIndex, rects) ->
            val pageSize = reader.getPageSize(pageIndex)
            if (pageSize.width <= 0f || pageSize.height <= 0f) return@flatMap emptyList()
            rects.mapNotNull { rect ->
                val left = minOf(rect.left, rect.right)
                val right = maxOf(rect.left, rect.right)
                val bottom = minOf(rect.top, rect.bottom)
                val top = maxOf(rect.top, rect.bottom)
                if (!left.isFinite() || !right.isFinite() || !top.isFinite() || !bottom.isFinite() ||
                    right <= left || top <= bottom) return@mapNotNull null
                PdfTextEraserGeometry.EraseRect(pageIndex, left, bottom, right, top)
            }
        }
    }

    fun fullPageErasePaths(pageIndexes: List<Int>): List<PdfTextEraserGeometry.ErasePath> =
        pageIndexes.distinct().filter { it in 0 until state.totalPages }.map { pageIndex ->
            PdfTextEraserGeometry.ErasePath(
                pageIndex,
                listOf(PdfTextEraserGeometry.NormalizedPoint(0.5f, 0.5f)),
                0.5f,
                0.5f
            )
        }

    fun submitTextErase(
        paths: List<PdfTextEraserGeometry.ErasePath>,
        selectionRects: List<PdfTextEraserGeometry.EraseRect> = emptyList()
    ) {
        if (paths.isEmpty() && selectionRects.isEmpty()) {
            Toast.makeText(context, "Aucune zone de texte exploitable n'a été trouvée.", Toast.LENGTH_LONG).show()
            return
        }
        showSelectionDialog = false
        showErasePagePicker = false
        pdfView?.clearTextSelection()
        onApplyTextErasePaths(paths, selectionRects)
    }

    val view = LocalView.current
    val window = (view.context as Activity).window

    val ttsHelper = remember { TtsHelper(context) }
    var isSpeaking by remember { mutableStateOf(false) }

    LaunchedEffect(state.currentPage) {
        if (isSpeaking) { ttsHelper.stop(); isSpeaking = false }
    }

    // Applique le réglage au composant courant ; seuls les prochains traits sont concernés.
    LaunchedEffect(pdfView, drawingStrokeWidthDp, selectedDrawingTool, airbrushSizeDp, airbrushIntensity) {
        (pdfView as? DrawingPDFView)?.apply {
            setDrawingStrokeWidthDp(drawingStrokeWidthDp)
            setDrawingToolType(selectedDrawingTool)
            setAirbrushSizeDp(airbrushSizeDp)
            setAirbrushIntensity(airbrushIntensity)
        }
    }

    LaunchedEffect(controlsVisible, controlsActivity, showMenu, showAnnotationMenu, showBookmarksDialog, showSearchDialog, showTocDialog, showCustomColorDialog, showSelectionDialog, showErasePagePicker) {
        val hasOpenPanel = showMenu || showAnnotationMenu || showBookmarksDialog || showSearchDialog || showTocDialog || showCustomColorDialog || showSelectionDialog || showErasePagePicker
        if (controlsVisible && !hasOpenPanel) {
            delay(4500)
            controlsVisible = false
        }
    }

    DisposableEffect(ttsHelper) { onDispose { ttsHelper.shutdown() } }

    DisposableEffect(isNightMode) {
        val insetsController = WindowCompat.getInsetsController(window, view)
        insetsController.isAppearanceLightNavigationBars = !isNightMode
        onDispose { insetsController.isAppearanceLightNavigationBars = false }
    }

    Scaffold(
        topBar = {
            // En lecture, la barre disparaît avec les commandes. En édition, elle reste accessible.
            if (isEditingMode || controlsVisible) Surface(
                color = MaterialTheme.colorScheme.background,
                tonalElevation = 2.dp
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .height(52.dp)
                        .padding(horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = {
                            val drawingView = pdfView as? DrawingPDFView
                            if (drawingView?.hasUnsavedDrawingChanges() == true) {
                                exitDialogDestination = "HOME"
                                showExitDrawingDialog = true
                            } else {
                                isDrawingMode = false
                                ttsHelper.stop()
                                onClose()
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 5.dp, vertical = 6.dp)
                    ) {
                        Icon(Icons.Default.ArrowBack, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(3.dp))
                        Text("Accueil", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                    TextButton(
                        onClick = {
                            if (isEditingMode) {
                                // Ce bouton affiche/masque uniquement les réglages.
                                // Il ne quitte jamais la session et ne sauvegarde rien.
                                showAnnotationMenu = !showAnnotationMenu
                            } else {
                                isEditingMode = true
                                selectedEditorCategory = "Dessin"
                                showEditorTools = false
                                showAnnotationMenu = true
                                revealReaderControls()
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 5.dp, vertical = 6.dp)
                    ) {
                        Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(17.dp), tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(3.dp))
                        Text(if (isEditingMode) "Outils" else "Édition", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                    }
                    Box(
                        modifier = Modifier.weight(1f).fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "${state.currentPage + 1} / ${state.totalPages}",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1
                        )
                    }
                    IconButton(
                        onClick = { isNightMode = !isNightMode },
                        modifier = Modifier.size(44.dp)
                    ) {
                        Text(
                            text = if (isNightMode) "☀" else "☾",
                            fontSize = 22.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize().padding(innerPadding).navigationBarsPadding()) {
            PdfAndroidView(
                uri = state.currentUri!!,
                currentPage = state.currentPage,
                isNightMode = isNightMode,
                isDrawingMode = isDrawingMode,
                selectedEditorCategory = selectedEditorCategory,
                drawingColor = selectedDrawingColor,
                isPipetteMode = isPipetteMode,
                onTextErasePath = collectTextErasePath,
                pendingTextErasePaths = pendingTextErasePaths,
                textEraserSizeDp = textEraserSizeDp,
                isTextEraserEnabled = isTextEraserSelected,
                onColorPicked = { color ->
                    selectedDrawingColor = color
                    isPipetteMode = false
                },
                searchResults = state.searchResults,
                onPageChanged = { page -> onJumpToPage(page); revealReaderControls() },
                onPdfTap = { revealReaderControls() },
                onViewCreated = { pdfView = it },
                onTextSelected = { text, rects ->
                    selectedText = text
                    selectedTextRects = rects
                    showSelectionDialog = text.isNotBlank()
                }
            )

            if (controlsVisible) Surface(
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp, start = 12.dp, end = 12.dp).fillMaxWidth(0.94f),
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
                tonalElevation = 8.dp
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        IconButton(onClick = { val z = pdfView?.zoom ?: 1f; pdfView?.zoomWithAnimation((z / 1.5f).coerceAtLeast(1f)) }) { 
                            Icon(Icons.Default.Remove, contentDescription = "Zoom arrière", tint = MaterialTheme.colorScheme.onSurface) 
                        }
                        IconButton(onClick = { val z = pdfView?.zoom ?: 1f; pdfView?.zoomWithAnimation((z * 1.5f).coerceAtMost(5f)) }) { 
                            Icon(Icons.Default.Add, contentDescription = "Zoom avant", tint = MaterialTheme.colorScheme.primary) 
                        }
                    }

                    IconButton(onClick = { controlsVisible = false }) {
                        Icon(Icons.Default.VisibilityOff, contentDescription = "Masquer les commandes", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }

                    IconButton(onClick = { showMenu = true }) {
                        Icon(Icons.Default.MoreVert, contentDescription = "Ouvrir les fonctions de lecture", tint = MaterialTheme.colorScheme.onSurface)
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        IconButton(onClick = { val p = state.currentPage - 1; if (p >= 0) pdfView?.jumpTo(p, true) }) { 
                            Icon(Icons.Default.KeyboardArrowLeft, contentDescription = "Page précédente", tint = MaterialTheme.colorScheme.onSurface) 
                        }
                        IconButton(onClick = { val n = state.currentPage + 1; if (n < state.totalPages) pdfView?.jumpTo(n, true) }) { 
                            Icon(Icons.Default.KeyboardArrowRight, contentDescription = "Page suivante", tint = MaterialTheme.colorScheme.onSurface) 
                        }
                    }
                }
            }
        }
    }

    if (showExitDrawingDialog) {
        AlertDialog(
            onDismissRequest = { showExitDrawingDialog = false },
            title = { Text("Modifications en cours") },
            text = { Text("Veux-tu enregistrer les changements de ta session d’édition avant de la quitter ?") },
            confirmButton = {
                Column(horizontalAlignment = Alignment.End) {
                    TextButton(
                        onClick = {
                            val drawingView = pdfView as? DrawingPDFView
                            val strokes = drawingView?.snapshotAllStrokes().orEmpty()
                            val destination = exitDialogDestination
                            showExitDrawingDialog = false
                            drawingView?.setDrawingEraserMode("NONE")
                            drawingView?.setDrawingEnabled(false)
                            isDrawingMode = false
                            if (strokes.isNotEmpty()) {
                                onSaveDrawing(strokes)
                            } else {
                                Toast.makeText(context, "Aucun trait restant à enregistrer.", Toast.LENGTH_SHORT).show()
                            }
                            when (destination) {
                                "HOME" -> {
                                    isEditingMode = false
                                    ttsHelper.stop()
                                    onClose()
                                }
                                "EDITOR_BACK" -> {
                                    showEditorTools = false
                                    showAnnotationMenu = true
                                }
                                else -> {
                                    // Sortie réelle de l'espace d'édition : retour au lecteur.
                                    isEditingMode = false
                                    showEditorTools = false
                                    showAnnotationMenu = false
                                }
                            }
                        }
                    ) { Text("Enregistrer") }
                    TextButton(
                        onClick = {
                            val drawingView = pdfView as? DrawingPDFView
                            val destination = exitDialogDestination
                            showExitDrawingDialog = false
                            drawingView?.discardUnsavedChanges()
                            drawingView?.setDrawingEraserMode("NONE")
                            drawingView?.setDrawingEnabled(false)
                            isDrawingMode = false
                            when (destination) {
                                "HOME" -> {
                                    isEditingMode = false
                                    ttsHelper.stop()
                                    onClose()
                                }
                                "EDITOR_BACK" -> {
                                    showEditorTools = false
                                    showAnnotationMenu = true
                                }
                                else -> {
                                    // Sortie réelle de l'espace d'édition : retour au lecteur.
                                    isEditingMode = false
                                    showEditorTools = false
                                    showAnnotationMenu = false
                                }
                            }
                        }
                    ) { Text("Ne pas enregistrer") }
                    TextButton(onClick = { showExitDrawingDialog = false }) {
                        Text("Continuer")
                    }
                }
            }
        )
    }

    if (showMenu) {
        ModalBottomSheet(
            onDismissRequest = { showMenu = false },
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 24.dp)
            ) {
                Text("Fonctions de lecture", fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                Text("Accédez aux outils sans encombrer la page PDF.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp, bottom = 16.dp))

                Text("NAVIGATION", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(bottom = 4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { showMenu = false; showTocDialog = true }.padding(vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.FormatListBulleted, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
                    Column(modifier = Modifier.weight(1f).padding(start = 16.dp)) {
                        Text("Sommaire", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        Text("Accéder directement à un chapitre", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { showMenu = false; showSearchDialog = true }.padding(vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.Search, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(24.dp))
                    Column(modifier = Modifier.weight(1f).padding(start = 16.dp)) {
                        Text("Rechercher dans le PDF", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        Text("Retrouver un mot ou une expression", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f), modifier = Modifier.padding(vertical = 10.dp))
                Text("REPÈRES", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(bottom = 4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { showMenu = false; onToggleBookmark() }.padding(vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.Star, contentDescription = null, tint = if (isCurrentBookmarked) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(24.dp))
                    Column(modifier = Modifier.weight(1f).padding(start = 16.dp)) {
                        Text(if (isCurrentBookmarked) "Retirer le signet de cette page" else "Ajouter un signet", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        Text("Mémoriser la page actuelle", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { showMenu = false; showBookmarksDialog = true }.padding(vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.Menu, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(24.dp))
                    Column(modifier = Modifier.weight(1f).padding(start = 16.dp)) {
                        Text("Mes signets", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        Text("${bookmarks.size} page(s) enregistrée(s)", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f), modifier = Modifier.padding(vertical = 10.dp))
                Text("ÉCOUTE", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(bottom = 4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().clickable {
                        showMenu = false
                        if (isSpeaking) { ttsHelper.stop(); isSpeaking = false }
                        else { onExtractText { text -> if (text.isNotBlank()) { ttsHelper.speak(text); isSpeaking = true } } }
                    }.padding(vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(if (isSpeaking) Icons.Default.Stop else Icons.Default.PlayArrow, contentDescription = null, tint = if (isSpeaking) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(24.dp))
                    Column(modifier = Modifier.weight(1f).padding(start = 16.dp)) {
                        Text(if (isSpeaking) "Arrêter la lecture vocale" else "Écouter cette page", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        Text("Lecture du texte à voix haute", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }

    // Masquer les outils ne termine pas la session : le dessin ou la gomme
    // restent actifs sur le PDF. Le bouton Outils permet de rouvrir ce panneau.
    fun closeEditorPanelForReading() {
        showAnnotationMenu = false
        // Ne pas modifier isDrawingMode, ni le mode de gomme, ni la catégorie.
    }

    if (showAnnotationMenu) {
        Dialog(
            onDismissRequest = { closeEditorPanelForReading() },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth(0.94f).heightIn(max = 620.dp),
                shape = RoundedCornerShape(28.dp),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 8.dp
            ) {
                Column(
                    modifier = Modifier.padding(20.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Espace d’édition", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                            Text("Choisis une catégorie pour afficher ses outils.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TextButton(onClick = { closeEditorPanelForReading() }) { Text("Fermer") }
                    }

                    if (!showEditorTools) {
                        Text("Choisir une catégorie", fontWeight = FontWeight.SemiBold)
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(
                                listOf("Dessin", "Texte"),
                                listOf("Marquage", "Formes"),
                                listOf("Signature")
                            ).forEach { categoryRow ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    categoryRow.forEach { category ->
                                        val enabled = category == "Dessin" || category == "Texte"
                                        androidx.compose.material3.FilterChip(
                                            modifier = Modifier.weight(1f),
                                            selected = false,
                                            onClick = {
                                                if (enabled) {
                                                    selectedEditorCategory = category
                                                    showEditorTools = true
                                                    isEraserSelected = false
                                                    isTextEraserSelected = category == "Texte"
                                                    isDrawingMode = category == "Dessin"
                                                    (pdfView as? DrawingPDFView)?.apply {
                                                        // Un seul mode tactile à la fois : dessin OU sélection native.
                                                        setDrawingEnabled(category == "Dessin")
                                                        if (category == "Texte") {
                                                            enableTextSelection(true)
                                                            setSwipeEnabled(true)
                                                        }
                                                        setDrawingEraserMode("NONE")
                                                        // La gomme texte utilise la sélection native PDFium, jamais un geste au doigt.
                                                        setTextEraserEnabled(false, null)
                                                        setTextEraserSizeDp(textEraserSizeDp)
                                                        setDrawingColor(selectedDrawingColor)
                                                        setDrawingToolType(selectedDrawingTool)
                                                        setDrawingStrokeWidthDp(drawingStrokeWidthDp)
                                                    }
                                                }
                                            },
                                            enabled = enabled,
                                            label = { Text(category, maxLines = 1) }
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = {
                                // Retour change uniquement de catégorie. La session reste en mémoire.
                                showEditorTools = false
                            }) {
                                Icon(Icons.Default.ArrowBack, contentDescription = null)
                                Spacer(Modifier.width(4.dp))
                                Text("Retour")
                            }
                            Text(
                                selectedEditorCategory,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    if (showEditorTools && selectedEditorCategory == "Texte") {
                        Text("Gomme du texte original", fontWeight = FontWeight.SemiBold)
                        Text(
                            "La gomme texte fonctionne par sélection native : fais un appui long sur le texte, ajuste les deux poignées rondes, puis touche « Action » dans la petite barre de sélection.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            "La fenêtre Action permettra d'effacer la sélection, la page entière, tout le PDF ou les pages de ton choix. Aucun tracé au doigt n'est utilisé pour sélectionner le texte.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    if (showEditorTools && selectedEditorCategory == "Dessin" && isEraserSelected) {
                        Text("Mode de gomme", fontWeight = FontWeight.SemiBold)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            androidx.compose.material3.FilterChip(
                                selected = eraserMode == "PARTIAL",
                                onClick = {
                                    eraserMode = "PARTIAL"
                                    (pdfView as? DrawingPDFView)?.apply {
                                        setDrawingEnabled(true)
                                        setDrawingEraserMode("PARTIAL")
                                        setPartialEraserSizeDp(eraserSizeDp)
                                    }
                                },
                                label = { Text("Partielle") }
                            )
                            androidx.compose.material3.FilterChip(
                                selected = eraserMode == "WHOLE",
                                onClick = {
                                    eraserMode = "WHOLE"
                                    (pdfView as? DrawingPDFView)?.apply {
                                        setDrawingEnabled(true)
                                        setDrawingEraserMode("WHOLE")
                                        setWholeEraserSizeDp(eraserSizeDp)
                                    }
                                },
                                label = { Text("Trait entier") }
                            )
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Taille de la gomme", fontWeight = FontWeight.SemiBold)
                            Text("${eraserSizeDp.toInt()} dp", color = MaterialTheme.colorScheme.primary)
                        }
                        androidx.compose.material3.Slider(
                            value = eraserSizeDp,
                            onValueChange = { value ->
                                eraserSizeDp = value.coerceIn(4f, 80f)
                                (pdfView as? DrawingPDFView)?.apply {
                                    if (eraserMode == "PARTIAL") setPartialEraserSizeDp(eraserSizeDp)
                                    else setWholeEraserSizeDp(eraserSizeDp)
                                }
                            },
                            valueRange = 4f..80f
                        )
                        Text(
                            "La gomme fait partie des outils de dessin. Masque ce panneau avec Outils pour travailler sur le PDF ; le mode et le diamètre restent actifs. Cette version efface les traits de la session, pas encore les anciens dessins déjà enregistrés dans le PDF.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        HorizontalDivider()
                    }

                    if (showEditorTools && selectedEditorCategory == "Dessin") {
                        Text("Outils de dessin", fontWeight = FontWeight.SemiBold)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            @Composable
                            fun DrawingToolTile(
                                label: String,
                                icon: androidx.compose.ui.graphics.vector.ImageVector,
                                selected: Boolean,
                                enabled: Boolean = true,
                                modifier: Modifier,
                                onClick: () -> Unit
                            ) {
                                Surface(
                                    modifier = modifier.height(76.dp).clickable(enabled = enabled, onClick = onClick),
                                    shape = RoundedCornerShape(14.dp),
                                    color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                                    contentColor = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                    tonalElevation = if (selected) 3.dp else 0.dp
                                ) {
                                    Column(
                                        modifier = Modifier.fillMaxSize().padding(5.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.Center
                                    ) {
                                        Icon(icon, contentDescription = label, modifier = Modifier.size(25.dp))
                                        Spacer(Modifier.height(4.dp))
                                        Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                                    }
                                }
                            }
                            DrawingToolTile("Crayon", Icons.Default.Edit, !isEraserSelected && selectedDrawingTool == "PENCIL", modifier = Modifier.weight(1f)) {
                                isEraserSelected = false
                                selectedDrawingTool = "PENCIL"
                                (pdfView as? DrawingPDFView)?.apply { setDrawingEraserMode("NONE"); setDrawingToolType("PENCIL"); setDrawingEnabled(true) }
                                isDrawingMode = true
                            }
                            DrawingToolTile("Aérographe", Icons.Default.BlurOn, !isEraserSelected && selectedDrawingTool == "AIRBRUSH", modifier = Modifier.weight(1f)) {
                                isEraserSelected = false
                                selectedDrawingTool = "AIRBRUSH"
                                (pdfView as? DrawingPDFView)?.apply { setDrawingEraserMode("NONE"); setDrawingToolType("AIRBRUSH"); setDrawingEnabled(true) }
                                isDrawingMode = true
                            }
                            DrawingToolTile("À venir", Icons.Default.Add, false, enabled = false, modifier = Modifier.weight(1f)) { }
                            DrawingToolTile("Gomme", Icons.Default.Backspace, isEraserSelected, modifier = Modifier.weight(1f)) {
                                isEraserSelected = true
                                isDrawingMode = true
                                (pdfView as? DrawingPDFView)?.apply {
                                    setDrawingEnabled(true)
                                    setDrawingEraserMode(eraserMode)
                                    if (eraserMode == "PARTIAL") setPartialEraserSizeDp(eraserSizeDp)
                                    else setWholeEraserSizeDp(eraserSizeDp)
                                }
                            }
                        }
                        if (!isEraserSelected) {
                        if (selectedDrawingTool == "PENCIL") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Épaisseur du trait", fontWeight = FontWeight.SemiBold)
                            Text(
                                "${String.format(java.util.Locale.FRANCE, "%.1f", drawingStrokeWidthDp)} dp",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        androidx.compose.material3.Slider(
                            value = drawingStrokeWidthDp,
                            onValueChange = { value ->
                                drawingStrokeWidthDp = value.coerceIn(1f, 30f)
                                (pdfView as? DrawingPDFView)?.setDrawingStrokeWidthDp(drawingStrokeWidthDp)
                            },
                            valueRange = 1f..30f
                        )
                        Text(
                            "Aperçu du trait",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Box(
                            modifier = Modifier.fillMaxWidth().height(16.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(0.72f)
                                    .height(drawingStrokeWidthDp.dp.coerceIn(1.dp, 30.dp))
                                    .background(androidx.compose.ui.graphics.Color(selectedDrawingColor), CircleShape)
                            )
                        }
                        } else {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Diamètre de pulvérisation", fontWeight = FontWeight.SemiBold)
                                Text("${airbrushSizeDp.toInt()} dp", color = MaterialTheme.colorScheme.primary)
                            }
                            androidx.compose.material3.Slider(
                                value = airbrushSizeDp,
                                onValueChange = { value ->
                                    airbrushSizeDp = value.coerceIn(4f, 80f)
                                    (pdfView as? DrawingPDFView)?.setAirbrushSizeDp(airbrushSizeDp)
                                },
                                valueRange = 4f..80f
                            )
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Intensité", fontWeight = FontWeight.SemiBold)
                                Text("${(airbrushIntensity * 100).toInt()} %", color = MaterialTheme.colorScheme.primary)
                            }
                            androidx.compose.material3.Slider(
                                value = airbrushIntensity,
                                onValueChange = { value ->
                                    airbrushIntensity = value.coerceIn(0.1f, 1f)
                                    (pdfView as? DrawingPDFView)?.setAirbrushIntensity(airbrushIntensity)
                                },
                                valueRange = 0.1f..1f
                            )
                            Text("L’aérographe diffuse de petites particules autour du geste.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        HorizontalDivider()
                        Text("Couleur du dessin", fontWeight = FontWeight.SemiBold)
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            listOf(drawingPalette.take(4), drawingPalette.drop(4)).forEach { colorRow ->
                                Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                    colorRow.forEach { color ->
                                        Surface(
                                            modifier = Modifier.size(34.dp).clickable {
                                                selectedDrawingColor = color
                                                (pdfView as? DrawingPDFView)?.setDrawingColor(color)
                                            },
                                            shape = CircleShape,
                                            color = androidx.compose.ui.graphics.Color(color),
                                            tonalElevation = if (selectedDrawingColor == color) 6.dp else 0.dp,
                                            border = if (selectedDrawingColor == color)
                                                androidx.compose.foundation.BorderStroke(2.dp, MaterialTheme.colorScheme.onSurface)
                                            else null
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                if (selectedDrawingColor == color) Text("✓", color = androidx.compose.ui.graphics.Color.White, fontWeight = FontWeight.Bold)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = {
                                isPipetteMode = true
                                (pdfView as? DrawingPDFView)?.setPipetteEnabled(true) { color ->
                                    selectedDrawingColor = color
                                    isPipetteMode = false
                                }
                                showAnnotationMenu = false
                                Toast.makeText(context, "Touche une couleur dans le PDF pour la prélever.", Toast.LENGTH_LONG).show()
                            }) { Text("Pipette") }
                            TextButton(onClick = {
                                customColorHex = String.format("#%06X", 0xFFFFFF and selectedDrawingColor)
                                showAnnotationMenu = false
                                showCustomColorDialog = true
                            }) { Text("＋ Couleur personnalisée") }
                        }
                        }
                    }
                    if (!showEditorTools) {
                        Text(
                            "Les autres catégories seront activées au fur et à mesure de leur développement.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }

    if (showCustomColorDialog) {
        val parsedCustomColor = try {
            Color.parseColor(if (customColorHex.startsWith("#")) customColorHex else "#$customColorHex")
        } catch (_: IllegalArgumentException) {
            null
        }
        AlertDialog(
            onDismissRequest = { showCustomColorDialog = false },
            title = { Text("Couleur personnalisée") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Saisis une couleur au format hexadécimal (RVB). Exemple : #3366CC.")
                    OutlinedTextField(
                        value = customColorHex,
                        onValueChange = { value ->
                            customColorHex = value.filter { it == '#' || it in "0123456789abcdefABCDEF" }.take(7)
                        },
                        label = { Text("Code couleur") },
                        singleLine = true,
                        isError = parsedCustomColor == null
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Surface(
                            modifier = Modifier.size(36.dp),
                            shape = CircleShape,
                            color = parsedCustomColor?.let { androidx.compose.ui.graphics.Color(it) } ?: MaterialTheme.colorScheme.surfaceVariant
                        ) {}
                        Text(if (parsedCustomColor != null) "Aperçu de la couleur" else "Code invalide")
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = parsedCustomColor != null,
                    onClick = {
                        parsedCustomColor?.let { color ->
                            selectedDrawingColor = color
                            (pdfView as? DrawingPDFView)?.setDrawingColor(color)
                        }
                        showCustomColorDialog = false
                    }
                ) { Text("Appliquer") }
            },
            dismissButton = {
                TextButton(onClick = { showCustomColorDialog = false }) { Text("Annuler") }
            }
        )
    }

    if (showSelectionDialog) {
        AlertDialog(
            onDismissRequest = { showSelectionDialog = false },
            title = { Text("Action") },
            text = {
                Column(
                    modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Sélection : ${selectedText.take(180)}${if (selectedText.length > 180) "…" else ""}")
                    Text("Que veux-tu effacer ?", fontWeight = FontWeight.SemiBold)
                    Button(
                        onClick = { submitTextErase(emptyList(), selectedTextEraseRects()) },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Effacer la sélection") }
                    Button(
                        onClick = {
                            val selectedPages = selectedTextRects.keys.toList().ifEmpty { listOf(state.currentPage) }
                            submitTextErase(fullPageErasePaths(selectedPages))
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (selectedTextRects.keys.size > 1) "Effacer les pages de la sélection" else "Effacer cette page entière")
                    }
                    Button(
                        onClick = { submitTextErase(fullPageErasePaths((0 until state.totalPages).toList())) },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Effacer tout le PDF") }
                    Button(
                        onClick = {
                            erasePageNumbers = ""
                            showErasePagePicker = true
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Choisir une ou plusieurs pages") }
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("Texte sélectionné", selectedText))
                        showSelectionDialog = false
                        Toast.makeText(context, "Texte copié", Toast.LENGTH_SHORT).show()
                    }) { Text("Copier") }
                    TextButton(onClick = {
                        showSelectionDialog = false
                        onHighlightSelected(selectedText, selectedTextRects)
                    }) { Text("Surligner") }
                }
            },
            dismissButton = {
                TextButton(onClick = { showSelectionDialog = false }) { Text("Annuler") }
            }
        )
    }

    if (showErasePagePicker) {
        AlertDialog(
            onDismissRequest = { showErasePagePicker = false },
            title = { Text("Choisir les pages") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Entre les numéros de pages, séparés par des virgules. Les intervalles sont acceptés : 1, 3-5, 8.")
                    OutlinedTextField(
                        value = erasePageNumbers,
                        onValueChange = { erasePageNumbers = it },
                        label = { Text("Pages à effacer") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text("Document : ${state.totalPages} page(s)", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val parsed = mutableListOf<Int>()
                    var valid = erasePageNumbers.isNotBlank()
                    for (part in erasePageNumbers.split(',')) {
                        val token = part.trim()
                        if (token.isEmpty()) { valid = false; break }
                        val range = token.split('-').map { it.trim() }
                        if (range.size == 1) {
                            val page = range[0].toIntOrNull()
                            if (page == null || page !in 1..state.totalPages) { valid = false; break }
                            parsed += page - 1
                        } else if (range.size == 2) {
                            val first = range[0].toIntOrNull()
                            val last = range[1].toIntOrNull()
                            if (first == null || last == null || first !in 1..state.totalPages || last !in first..state.totalPages) {
                                valid = false; break
                            }
                            parsed += (first..last).map { it - 1 }
                        } else { valid = false; break }
                    }
                    if (valid && parsed.isNotEmpty()) {
                        submitTextErase(fullPageErasePaths(parsed))
                    } else {
                        Toast.makeText(context, "Numéros invalides. Utilise par exemple 1, 3-5, 8.", Toast.LENGTH_LONG).show()
                    }
                }) { Text("Effacer les pages") }
            },
            dismissButton = {
                TextButton(onClick = { showErasePagePicker = false }) { Text("Retour") }
            }
        )
    }

    if (showTocDialog) {
        AlertDialog(
            onDismissRequest = { showTocDialog = false },
            title = { Text("Sommaire") },
            text = {
                if (state.tocItems.isEmpty()) {
                    Text("Aucun sommaire disponible pour ce PDF.", color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f))
                } else {
                    Column(modifier = Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) {
                        state.tocItems.forEach { item ->
                            Row(
                                modifier = Modifier.fillMaxWidth().clickable {
                                    onJumpToPage(item.pageIndex)
                                    pdfView?.jumpTo(item.pageIndex, true)
                                    showTocDialog = false
                                }.padding(vertical = 12.dp, horizontal = (item.level * 16).dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(item.title, fontSize = if (item.level == 0) 16.sp else 14.sp, fontWeight = if (item.level == 0) FontWeight.Bold else FontWeight.Normal, color = if (item.level == 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onBackground, modifier = Modifier.weight(1f))
                                Text("p. ${item.pageIndex + 1}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.5f))
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.05f))
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showTocDialog = false }) { Text("Fermer") } }
        )
    }

    if (showBookmarksDialog) {
        AlertDialog(
            onDismissRequest = { showBookmarksDialog = false }, 
            title = { Text("Signets") }, 
            text = {
                if (bookmarks.isEmpty()) {
                    Text("Aucun signet.", color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f))
                } else {
                    Column(modifier = Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) {
                        bookmarks.forEach { page ->
                            Row(modifier = Modifier.fillMaxWidth().clickable { onJumpToPage(page); pdfView?.jumpTo(page, true); showBookmarksDialog = false }.padding(vertical = 14.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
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
            title = { Text("Rechercher") }, 
            text = {
                Column {
                    OutlinedTextField(
                        value = searchQuery, 
                        onValueChange = { searchQuery = it }, 
                        label = { Text("Mot") }, 
                        singleLine = true, 
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), 
                        keyboardActions = KeyboardActions(onSearch = { onSearch(searchQuery) }), 
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(12.dp))
                    if (state.isSearching) { 
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) { CircularProgressIndicator() } 
                    } else if (state.searchResults.isNotEmpty()) {
                        Text("${state.searchResults.sumOf { it.occurrences }} résultat(s)", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.height(8.dp))
                        Column(modifier = Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState())) {
                            state.searchResults.forEach { result ->
                                Row(modifier = Modifier.fillMaxWidth().clickable { onJumpToPage(result.pageIndex); pdfView?.jumpTo(result.pageIndex, true); showSearchDialog = false }.padding(vertical = 12.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text("Page ${result.pageIndex + 1}", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onBackground, modifier = Modifier.weight(1f))
                                    Text("${result.occurrences}×", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.tertiary)
                                }
                                HorizontalDivider(color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.1f))
                            }
                        }
                    } else if (state.lastSearchQuery.isNotBlank()) {
                        Text("Aucun résultat", fontSize = 14.sp, color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f))
                    }
                }
            }, 
            confirmButton = { TextButton(onClick = { onSearch(searchQuery) }, enabled = !state.isSearching && searchQuery.isNotBlank()) { Text("OK") } }, 
            dismissButton = { TextButton(onClick = { showSearchDialog = false; onClearSearch() }) { Text("Fermer") } }
        )
    }
}

@Composable
fun PdfAndroidView(
    uri: String,
    currentPage: Int,
    isNightMode: Boolean,
    isDrawingMode: Boolean,
    selectedEditorCategory: String,
    drawingColor: Int,
    isPipetteMode: Boolean,
    isTextEraserEnabled: Boolean,
    pendingTextErasePaths: List<PdfTextEraserGeometry.ErasePath>,
    textEraserSizeDp: Float,
    onTextErasePath: (Int, List<PdfTextEraserGeometry.NormalizedPoint>, Float, Float) -> Unit,
    onColorPicked: (Int) -> Unit,
    searchResults: List<SearchResult>,
    onPageChanged: (Int) -> Unit,
    onPdfTap: () -> Unit,
    onViewCreated: (PDFView) -> Unit,
    onTextSelected: (String, Map<Int, List<RectF>>) -> Unit
) {
    val latestSearchResults by rememberUpdatedState(searchResults)
    val latestOnTextSelected by rememberUpdatedState(onTextSelected)
    val latestOnColorPicked by rememberUpdatedState(onColorPicked)
    val latestOnTextErasePath by rememberUpdatedState(onTextErasePath)
    val context = LocalContext.current
    val pageCoordinateMapper = remember(uri) { PdfPageCoordinateMapper() }
    // PDFium restitue directement les apparences des annotations PDF natives.
    // On ne reconstruit donc plus les anciennes annotations avec des approximations.
    var rotatedPageIndices by remember(uri) { mutableStateOf<Set<Int>?>(null) }

    LaunchedEffect(uri) {
        rotatedPageIndices = PdfSearchHelper(context).loadRotatedPageIndices(Uri.parse(uri))
    }

    val searchHighlightPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(105, 255, 220, 0)
            style = Paint.Style.FILL
        }
    }

    key(uri) {
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { context ->
            val drawingView = DrawingPDFView(context, pageCoordinateMapper)
            val selectionView = drawingView
            val parsedUri = Uri.parse(uri)
            val configurator = if (parsedUri.scheme == "file") {
                drawingView.fromFile(File(parsedUri.path ?: throw IllegalArgumentException("Chemin PDF invalide")))
            } else {
                drawingView.fromUri(parsedUri)
            }
            drawingView.apply {

                configurator
                    .defaultPage(currentPage)
                    .enableSwipe(true)
                    .swipeHorizontal(false)
                    .enableDoubletap(true)
                    // Laisser PDFium dessiner les apparences natives des annotations PDF.
                    .enableAnnotationRendering(true)
                    .pageFitPolicy(FitPolicy.WIDTH)
                    .pageSnap(false)
                    .pageFling(false)
                    .scrollHandle(DefaultScrollHandle(context))
                    .onPageChange { page, _ -> onPageChanged(page) }
                    .onTap { _ ->
                        onPdfTap()
                        true
                    }
                    // Mémoriser la transformation réelle de chaque page rendue.
                    // Elle servira ensuite à convertir les gestes tactiles en coordonnées de page.
                    .onDrawAll { canvas, pageWidth, pageHeight, displayedPage ->
                        pageCoordinateMapper.recordPageTransform(
                            displayedPage,
                            pageWidth,
                            pageHeight,
                            Matrix(canvas.matrix)
                        )
                        // Les annotations permanentes (Ink, surlignages, etc.) sont rendues
                        // directement par PDFium via enableAnnotationRendering(true).
                        // Seuls les traits non enregistrés restent dessinés par DrawingPDFView.
                        drawingView.drawStrokesOnPage(canvas, pageWidth, pageHeight, displayedPage)
                    }
                    // Surlignage des occurrences trouvées dans la page affichée.
                    .onDraw { canvas, pageWidth, pageHeight, displayedPage ->
                        // Afficher ensuite les occurrences temporaires de la recherche.
                        val pageResult = latestSearchResults.firstOrNull {
                            it.pageIndex == displayedPage
                        }
                        pageResult?.highlights?.forEach { highlight ->
                            canvas.drawRect(
                                highlight.left * pageWidth,
                                highlight.top * pageHeight,
                                highlight.right * pageWidth,
                                highlight.bottom * pageHeight,
                                searchHighlightPaint
                            )
                        }
                    }
                    // Sélection du texte par appui long, avec poignées ajustables.
                    .enableTextSelection(true)
                    .selectionPopupEnabled(true)
                    .selectionPopupText("Action")
                    .selectionHighlightColor(Color.argb(75, 255, 190, 40))
                    .onSelectionAction { selectedText ->
                        if (selectedText.isNotBlank()) {
                            // Capture the exact PDFium geometry while the selection is still active.
                            val selectedRects = selectionView.getSelectedTextRects().mapValues { (_, rects) ->
                                rects.map { RectF(it) }
                            }
                            latestOnTextSelected(selectedText.trim(), selectedRects)
                        }
                    }
                    .load()
                setRotatedPageIndices(rotatedPageIndices)
                setDrawingColor(drawingColor)
                setDrawingEnabled(isDrawingMode && selectedEditorCategory == "Dessin")
                if (selectedEditorCategory == "Texte") {
                    enableTextSelection(true)
                    setSwipeEnabled(true)
                }
                setPipetteEnabled(isPipetteMode) { color -> latestOnColorPicked(color) }
                setTextEraserEnabled(false, null)
                setTextEraserSizeDp(textEraserSizeDp)
                setTextErasePreviewPaths(pendingTextErasePaths)
                onViewCreated(this)
                setNightMode(isNightMode)
            }
        },
        update = { view ->
            view.setNightMode(isNightMode)
            (view as? DrawingPDFView)?.apply {
                setRotatedPageIndices(rotatedPageIndices)
                setDrawingColor(drawingColor)
                setDrawingEnabled(isDrawingMode && selectedEditorCategory == "Dessin")
                if (selectedEditorCategory == "Texte") {
                    enableTextSelection(true)
                    setSwipeEnabled(true)
                }
                setPipetteEnabled(isPipetteMode) { color -> latestOnColorPicked(color) }
                setTextEraserEnabled(false, null)
                setTextEraserSizeDp(textEraserSizeDp)
                setTextErasePreviewPaths(pendingTextErasePaths)
            }
            view.invalidate()
            if (view.currentPage != currentPage) {
                view.jumpTo(currentPage, true)
            }
        }
    )
}
}