package com.example.pdfapp

import android.app.Application
import android.graphics.Bitmap
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Environment
import android.provider.OpenableColumns
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.compose.runtime.mutableStateMapOf
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.interactive.action.PDActionGoTo
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineNode
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.security.MessageDigest
import android.os.ParcelFileDescriptor

class PdfViewModel(app: Application) : AndroidViewModel(app) {

    private val recentStore = RecentPdfStore(app)
    private val bookmarkStore = BookmarkStore(app)
    private val searchHelper = PdfSearchHelper(app)
    private val pdfIndexStore = PdfIndexStore(app)
    @Volatile private var scanInProgress = false
    @Volatile private var scanGeneration = 0

    private val prefs = app.getSharedPreferences(
        "pdf_explorer_prefs",
        android.content.Context.MODE_PRIVATE
    )

    private val _uiState = MutableStateFlow(PdfUiState())
    val uiState = _uiState.asStateFlow()

    private val _recents = MutableStateFlow<List<RecentPdf>>(emptyList())
    val recents = _recents.asStateFlow()

    private val _bookmarks = MutableStateFlow<List<Int>>(emptyList())
    val bookmarks = _bookmarks.asStateFlow()

    val thumbnails = mutableStateMapOf<String, Bitmap>()
    private val loadingThumbnails = mutableSetOf<String>()

    // Liste des PDF trouvés automatiquement
    private val _folderPdfs =
        MutableStateFlow<List<DocumentFile>>(emptyList())

    val folderPdfs = _folderPdfs.asStateFlow()

    // Tous les PDF détectés sur le téléphone, indépendamment de l'historique de lecture.
    private val _allPdfs = MutableStateFlow<List<File>>(emptyList())
    val allPdfs = _allPdfs.asStateFlow()

    private val _currentFolderUri = MutableStateFlow<String?>(null)
    val currentFolderUri = _currentFolderUri.asStateFlow()

    // État de l'explorateur intégré à Nas PDF.
    private val _explorerState = MutableStateFlow(FileExplorerState())
    val explorerState = _explorerState.asStateFlow()

    init {
        refreshRecents()
        _currentFolderUri.value = prefs.getString("last_folder_uri", null)
        val cacheGeneration = scanGeneration
        viewModelScope.launch {
            val cached = withContext(Dispatchers.IO) {
                pdfIndexStore.getAll().filter { it.isFile }
            }
            // Ne laisse pas une lecture de cache tardive écraser un scan plus récent.
            if (scanGeneration == cacheGeneration && !scanInProgress) {
                _allPdfs.value = cached
                _folderPdfs.value = cached.map { DocumentFile.fromFile(it) }
            }
        }
    }

    fun refreshRecents() {
        viewModelScope.launch {
            val list = withContext(Dispatchers.IO) {
                recentStore.getAll().map { recent ->
                    if (recent.fileModified > 0L && recent.fileSize > 0L) {
                        recent
                    } else {
                        val metadata = getFileMetadata(Uri.parse(recent.uri))
                        recent.copy(
                            fileModified = if (recent.fileModified > 0L) recent.fileModified else metadata.first,
                            fileSize = if (recent.fileSize > 0L) recent.fileSize else metadata.second
                        )
                    }
                }.sortedByDescending { it.lastOpened }
            }
            _recents.value = list
            list.forEach { loadThumbnail(it.uri) }
        }
    }

    // Ajoute plusieurs PDF aux récents sans bloquer l'interface : les vérifications sont en IO.
    fun addPdfsToRecents(files: List<File>) {
        val candidates = files.distinctBy { it.absolutePath }
        if (candidates.isEmpty()) return

        viewModelScope.launch {
            val additions = withContext(Dispatchers.IO) {
                candidates.mapNotNull { file ->
                    try {
                        if (!file.isFile || !file.canRead() || !file.name.endsWith(".pdf", ignoreCase = true)) return@mapNotNull null
                        val pageCount = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                            PdfRenderer(descriptor).use { renderer -> renderer.pageCount }
                        }
                        if (pageCount > 0) RecentPdf(
                            uri = Uri.fromFile(file).toString(),
                            fileName = file.name,
                            lastPage = 0,
                            totalPages = pageCount,
                            lastOpened = System.currentTimeMillis(),
                            fileModified = file.lastModified(),
                            fileSize = file.length()
                        ) else null
                    } catch (_: Exception) { null }
                }
            }
            additions.forEach { recentStore.addOrUpdate(it) }
            refreshRecents()
            additions.forEach { loadThumbnail(it.uri) }
        }
    }

    // Recherche automatique : index immédiat, scan en arrière-plan, cache préservé si scan partiel.
    fun scanAllPdfs() {
        if (scanInProgress) return
        scanInProgress = true
        scanGeneration += 1
        viewModelScope.launch {
            try {
                val scan = withContext(Dispatchers.IO) {
                    val results = linkedMapOf<String, File>()
                    val pending = ArrayDeque<File>()
                    val visited = mutableSetOf<String>()
                    val cached = pdfIndexStore.getAll()
                    var complete = true
                    val root = Environment.getExternalStorageDirectory()
                    if (!root.isDirectory || !root.canRead()) {
                        complete = false
                    } else {
                        pending.add(root)
                    }
                    while (pending.isNotEmpty()) {
                        val directory = pending.removeLast()
                        val path = try { directory.canonicalPath } catch (_: Exception) { complete = false; continue }
                        if (!visited.add(path)) continue
                        val children = try {
                            directory.listFiles()
                        } catch (_: Exception) {
                            complete = false
                            continue
                        }
                        if (children == null) {
                            complete = false
                            continue
                        }
                        for (file in children) {
                            if (file.isDirectory) {
                                val childPath = file.absolutePath
                                if (childPath.contains("/Android/data") || childPath.contains("/Android/obb")) continue
                                if (!file.canRead()) { complete = false; continue }
                                pending.add(file)
                            } else if (file.isFile && file.name.endsWith(".pdf", ignoreCase = true)) {
                                if (file.canRead()) results[file.absolutePath] = file
                                else complete = false
                            }
                        }
                    }
                    if (!complete) {
                        // Un dossier inaccessible ne doit pas faire disparaître ses PDF de l'index.
                        cached.forEach { results.putIfAbsent(it.absolutePath, it) }
                    }
                    val files = results.values.sortedBy { it.name.lowercase() }
                    if (complete) pdfIndexStore.save(files)
                    else if (files.isNotEmpty()) pdfIndexStore.save(files)
                    files
                }
                _allPdfs.value = scan
                _folderPdfs.value = scan.map { DocumentFile.fromFile(it) }
            } finally {
                scanInProgress = false
            }
        }
    }

    // Ouvre l'explorateur intégré à la racine du stockage partagé.
    fun openFileExplorer() {
        navigateExplorerTo(Environment.getExternalStorageDirectory())
    }

    // Affiche les sous-dossiers et les PDF du dossier choisi.
    fun navigateExplorerTo(directory: File) {
        viewModelScope.launch {
            _explorerState.value = _explorerState.value.copy(
                currentDirectory = directory,
                isLoading = true,
                error = null
            )

            val result = withContext(Dispatchers.IO) {
                try {
                    val root = Environment.getExternalStorageDirectory().canonicalFile
                    val target = directory.canonicalFile

                    // Empêche de sortir de l'espace de stockage partagé.
                    if (target.path != root.path && !target.path.startsWith(root.path + File.separator)) {
                        return@withContext Pair(emptyList<File>(), "Accès à ce dossier non autorisé.")
                    }

                    if (!target.exists() || !target.isDirectory || !target.canRead()) {
                        return@withContext Pair(emptyList<File>(), "Impossible de lire ce dossier.")
                    }

                    val entries = target.listFiles()?.filter { file ->
                        if (file.isDirectory) {
                            val path = file.absolutePath
                            !path.contains("/Android/data") && !path.contains("/Android/obb")
                        } else {
                            file.isFile && file.canRead() &&
                                file.name.endsWith(".pdf", ignoreCase = true)
                        }
                    }?.sortedWith(
                        compareBy<File> { !it.isDirectory }
                            .thenBy { it.name.lowercase() }
                    ) ?: emptyList()

                    Pair(entries, null)
                } catch (e: Exception) {
                    Pair(emptyList<File>(), "Erreur lors de la lecture du dossier.")
                }
            }

            val rootPath = Environment.getExternalStorageDirectory().absolutePath
            val currentPath = try {
                directory.canonicalPath
            } catch (e: Exception) {
                directory.absolutePath
            }

            _explorerState.value = FileExplorerState(
                currentDirectory = directory,
                entries = result.first,
                isLoading = false,
                error = result.second,
                canNavigateUp = currentPath != rootPath
            )
        }
    }

    fun navigateExplorerUp() {
        val current = _explorerState.value.currentDirectory
        val root = Environment.getExternalStorageDirectory()
        val parent = current.parentFile ?: return
        val rootPath = try { root.canonicalPath } catch (e: Exception) { root.absolutePath }
        val parentPath = try { parent.canonicalPath } catch (e: Exception) { parent.absolutePath }
        if (parentPath == rootPath || parentPath.startsWith(rootPath + File.separator)) {
            navigateExplorerTo(parent)
        }
    }

    fun refreshExplorer() {
        navigateExplorerTo(_explorerState.value.currentDirectory)
    }

    fun openExplorerPdf(file: File) {
        if (file.isFile && file.canRead() && file.name.endsWith(".pdf", ignoreCase = true)) {
            loadPdf(Uri.fromFile(file))
        }
    }

    // Supprime réellement le PDF sélectionné depuis l'explorateur intégré.
    fun deleteExplorerPdf(file: File) {
        viewModelScope.launch {
            val deleted = withContext(Dispatchers.IO) {
                try {
                    file.isFile && file.exists() && file.delete()
                } catch (_: Exception) {
                    false
                }
            }

            if (deleted) {
                val uri = Uri.fromFile(file).toString()
                recentStore.remove(uri)
                thumbnails.remove(uri)
                refreshRecents()
                scanAllPdfs()
                refreshExplorer()
            } else {
                Toast.makeText(
                    getApplication<Application>(),
                    "Impossible de supprimer ce PDF. Vérifie les autorisations de stockage.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun openPdfInputStream(uri: Uri): InputStream? {
        return if (uri.scheme == "file") {
            val path = uri.path ?: return null
            FileInputStream(File(path))
        } else {
            getApplication<Application>().contentResolver.openInputStream(uri)
        }
    }

    // Ancienne méthode conservée pour compatibilité
    fun saveFolderUri(uri: Uri) {
        prefs.edit()
            .putString("last_folder_uri", uri.toString())
            .apply()

        _currentFolderUri.value = uri.toString()
        loadPdfsFromFolder(uri)
    }

    fun loadPdfsFromFolder(uri: Uri) {
        viewModelScope.launch {

            val files = withContext(Dispatchers.IO) {

                try {
                    val folder =
                        DocumentFile.fromTreeUri(getApplication(), uri)

                    folder?.listFiles()?.filter {
                        it.isFile &&
                        it.name?.endsWith(".pdf", ignoreCase = true) == true
                    }?.sortedBy { it.name } ?: emptyList()

                } catch (e: Exception) {
                    emptyList()
                }
            }

            _folderPdfs.value = files
        }
    }

    fun loadThumbnail(uriStr: String) {
        if (
            thumbnails.containsKey(uriStr) ||
            loadingThumbnails.contains(uriStr)
        ) return

        loadingThumbnails.add(uriStr)

        viewModelScope.launch(Dispatchers.IO) {

            try {
                val uri = Uri.parse(uriStr)

                val pfd = if (uri.scheme == "file") {
                    val path = uri.path ?: throw IllegalArgumentException("Chemin PDF invalide")
                    ParcelFileDescriptor.open(File(path), ParcelFileDescriptor.MODE_READ_ONLY)
                } else {
                    getApplication<Application>().contentResolver.openFileDescriptor(uri, "r")
                }

                if (pfd != null) {

                    val renderer = PdfRenderer(pfd)
                    val page = renderer.openPage(0)

                    val width = 300
                    val height = (
                        width * (page.height.toFloat() /
                        page.width.toFloat())
                    ).toInt()

                    val bitmap = Bitmap.createBitmap(
                        width,
                        height,
                        Bitmap.Config.ARGB_8888
                    )

                    val canvas = android.graphics.Canvas(bitmap)
                    canvas.drawColor(android.graphics.Color.WHITE)

                    page.render(
                        bitmap,
                        null,
                        null,
                        PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY
                    )

                    page.close()
                    renderer.close()
                    pfd.close()

                    withContext(Dispatchers.Main) {
                        thumbnails[uriStr] = bitmap
                    }
                }

            } catch (e: Exception) {

            } finally {
                loadingThumbnails.remove(uriStr)
            }
        }
    }

    private fun refreshBookmarks() {
        val uri = _uiState.value.currentUri

        if (uri == null) {
            _bookmarks.value = emptyList()
            return
        }

        _bookmarks.value = bookmarkStore.getBookmarks(uri)
    }

    fun toggleBookmark() {
        val uri = _uiState.value.currentUri ?: return

        bookmarkStore.toggleBookmark(
            uri,
            _uiState.value.currentPage
        )

        refreshBookmarks()
    }

    fun searchInCurrentPdf(query: String) {
        val uriStr = _uiState.value.currentUri ?: return
        if (query.isBlank()) return

        viewModelScope.launch {

            _uiState.value = _uiState.value.copy(
                isSearching = true,
                searchResults = emptyList(),
                lastSearchQuery = query
            )

            val results = searchHelper.searchInPdf(
                Uri.parse(uriStr),
                query
            )

            _uiState.value = _uiState.value.copy(
                isSearching = false,
                searchResults = results
            )
        }
    }

    fun clearSearch() {
        _uiState.value = _uiState.value.copy(
            searchResults = emptyList(),
            lastSearchQuery = "",
            isSearching = false
        )
    }

    /**
     * Prépare une copie annotée dans le cache privé de l'application.
     * Le sélecteur Android n'est ouvert qu'après validation du PDF temporaire.
     */
    fun prepareHighlightedCopy(
        selectedText: String,
        selectedRects: Map<Int, List<RectF>>,
        onResult: (File?, Int, String) -> Unit
    ) {
        val sourceUriString = _uiState.value.currentUri
        if (sourceUriString.isNullOrBlank()) {
            onResult(null, 0, "Aucun PDF n'est actuellement ouvert.")
            return
        }
        if (selectedText.isBlank()) {
            onResult(null, 0, "Aucun texte n'a été sélectionné.")
            return
        }
        if (selectedRects.isEmpty() || selectedRects.values.all { it.isEmpty() }) {
            onResult(null, 0, "La sélection ne contient aucun rectangle exploitable pour le surlignage.")
            return
        }

        viewModelScope.launch {
            val result: Triple<File?, Int, String> = withContext(Dispatchers.IO) {
                var temporaryFile: File? = null
                try {
                    val sourceStream = openPdfInputStream(Uri.parse(sourceUriString))
                        ?: throw IllegalStateException("Impossible de lire le PDF original.")

                    var annotationCount = 0
                    var expectedTotalHighlightCount = 0
                    var expectedAllAnnotationsForHighlight = 0
                    var expectedHighlightInventory: List<Map<String, Int>> = emptyList()
                    var expectedFormInventory: List<String> = emptyList()
                    var expectedFormAppearanceInventory: List<String> = emptyList()
                    var expectedEmbeddedFileInventory: List<String> = emptyList()
                    var expectedMetadataInventory: List<String> = emptyList()
                    sourceStream.use { input ->
                        PDDocument.load(input).use { document ->
                            check(document.getSignatureFields().isEmpty()) {
                                "Ce PDF contient une signature numérique. Pour éviter de l'invalider, Nas PDF ne modifie pas encore ce document."
                            }
                            val initialAnnotationCount = PdfInkAnnotationWriter.countAllAnnotations(document)
                            val initialHighlightCount = searchHelper.countPermanentHighlights(document)
                            annotationCount = searchHelper.addPermanentHighlights(
                                document,
                                selectedText,
                                selectedRects
                            )
                            expectedTotalHighlightCount = initialHighlightCount + annotationCount
                            val expectedAllAnnotationCount = initialAnnotationCount + annotationCount
                            expectedHighlightInventory = PdfInkAnnotationWriter.annotationInventory(document)
                            expectedFormInventory = PdfInkAnnotationWriter.formFieldInventory(document)
                            expectedFormAppearanceInventory = PdfInkAnnotationWriter.formAppearanceInventory(document)
                            expectedEmbeddedFileInventory = PdfInkAnnotationWriter.embeddedFileInventory(document)
                            expectedMetadataInventory = PdfInkAnnotationWriter.documentMetadataInventory(document)
                            temporaryFile = File(
                                getApplication<Application>().cacheDir,
                                "nas_pdf_highlight_${System.currentTimeMillis()}.pdf"
                            )
                            document.save(temporaryFile!!)
                            // Vérification complète après réouverture effectuée ci-dessous.
                            expectedAllAnnotationsForHighlight = expectedAllAnnotationCount
                        }
                    }

                    val prepared = temporaryFile
                        ?: throw IllegalStateException("Le PDF annoté n'a pas été créé.")
                    if (!prepared.exists() || prepared.length() <= 5L) {
                        throw IllegalStateException("Le PDF préparé est vide ou incomplet.")
                    }

                    // Vérifier le PDF et confirmer que toutes les nouvelles annotations
                    // sont réellement présentes après la sauvegarde.
                    PDDocument.load(prepared).use { savedDocument ->
                        check(savedDocument.numberOfPages > 0) {
                            "Le PDF préparé ne contient aucune page."
                        }
                        val savedHighlightCount = searchHelper.countPermanentHighlights(savedDocument)
                        check(savedHighlightCount == expectedTotalHighlightCount) {
                            "Le PDF a été sauvegardé, mais les annotations de surlignage ne sont pas toutes présentes."
                        }
                        check(PdfInkAnnotationWriter.countAllAnnotations(savedDocument) == expectedAllAnnotationsForHighlight) {
                            "La sauvegarde n'a pas conservé toutes les annotations déjà présentes dans le PDF."
                        }
                        PdfInkAnnotationWriter.checkAnnotationInventoryMatches(
                            expectedHighlightInventory,
                            PdfInkAnnotationWriter.annotationInventory(savedDocument)
                        )
                        PdfInkAnnotationWriter.checkFormFieldInventoryMatches(
                            expectedFormInventory,
                            PdfInkAnnotationWriter.formFieldInventory(savedDocument)
                        )
                        PdfInkAnnotationWriter.checkFormAppearanceInventoryMatches(
                            expectedFormAppearanceInventory,
                            PdfInkAnnotationWriter.formAppearanceInventory(savedDocument)
                        )
                        PdfInkAnnotationWriter.checkEmbeddedFileInventoryMatches(
                            expectedEmbeddedFileInventory,
                            PdfInkAnnotationWriter.embeddedFileInventory(savedDocument)
                        )
                        PdfInkAnnotationWriter.checkDocumentMetadataInventoryMatches(
                            expectedMetadataInventory,
                            PdfInkAnnotationWriter.documentMetadataInventory(savedDocument)
                        )
                    }
                    Triple(prepared, annotationCount, "")
                } catch (error: Exception) {
                    temporaryFile?.delete()
                    Triple(null, 0, error.message ?: "Erreur pendant la préparation du PDF annoté.")
                }
            }

            onResult(result.first, result.second, result.third)
        }
    }

    /** Extrait séparément le texte de chaque page pour détecter toute altération hors cible. */
    private fun extractTextInventoryByPage(document: PDDocument): List<String> {
        return (0 until document.numberOfPages).map { pageIndex ->
            val stripper = PDFTextStripper().apply {
                startPage = pageIndex + 1
                endPage = pageIndex + 1
            }
            stripper.getText(document)
        }
    }

    /** Prépare une copie après plusieurs passages de gomme texte cumulés. */
    fun prepareTextErasePathsCopy(
        paths: List<PdfTextEraserGeometry.ErasePath>,
        selectionRects: List<PdfTextEraserGeometry.EraseRect> = emptyList(),
        onResult: (File?, Int, String) -> Unit
    ) {
        val sourceUriString = _uiState.value.currentUri
        if (sourceUriString.isNullOrBlank()) {
            onResult(null, 0, "Aucun PDF n'est actuellement ouvert.")
            return
        }
        if (paths.isEmpty() && selectionRects.isEmpty()) {
            onResult(null, 0, "Aucune cible de gomme n'a été enregistrée.")
            return
        }

        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                var temporaryFile: File? = null
                try {
                    val sourceStream = openPdfInputStream(Uri.parse(sourceUriString))
                        ?: throw IllegalStateException("Impossible de lire le PDF original.")
                    var removedCount = 0
                    var originalPageCount = 0
                    var expectedPageText: List<String> = emptyList()
                    val targetPages = (paths.map { it.pageIndex } + selectionRects.map { it.pageIndex }).toSet()
                    sourceStream.use { input ->
                        PDDocument.load(input).use { document ->
                            originalPageCount = document.numberOfPages
                            check(originalPageCount > 0) {
                                "Le PDF original ne contient aucune page."
                            }
                            check(targetPages.isNotEmpty() && targetPages.all { it in 0 until originalPageCount }) {
                                "Une cible de gomme ne correspond pas à une page valide. Le PDF original reste inchangé."
                            }
                            check(document.getSignatureFields().isEmpty()) {
                                "Ce PDF contient une signature numérique. Nas PDF PRO refuse de le modifier."
                            }
                            expectedPageText = extractTextInventoryByPage(document)
                            removedCount = PdfTextEraseEngine.erasePaths(document, paths, selectionRects)
                            check(removedCount > 0) {
                                "Aucun caractère pris en charge n'a été touché. Le PDF original reste inchangé."
                            }
                            temporaryFile = File.createTempFile(
                                "nas_pdf_text_erase_", ".pdf",
                                getApplication<Application>().filesDir
                            )
                            document.save(temporaryFile!!)
                        }
                    }
                    val prepared = temporaryFile
                        ?: throw IllegalStateException("La copie PDF modifiée n'a pas été créée.")
                    check(prepared.exists() && prepared.length() > 5L) {
                        "La copie PDF modifiée est vide ou incomplète."
                    }
                    PDDocument.load(prepared).use { saved ->
                        check(saved.numberOfPages == originalPageCount && originalPageCount > 0) {
                            "La copie PDF vérifiée ne conserve pas le nombre de pages du document original."
                        }
                        val savedPageText = extractTextInventoryByPage(saved)
                        check(savedPageText.size == expectedPageText.size) {
                            "Le contrôle page par page a échoué. Le PDF original reste inchangé."
                        }
                        val untouchedPages = (0 until originalPageCount).filterNot { it in targetPages }
                        check(untouchedPages.all { savedPageText[it] == expectedPageText[it] }) {
                            "Une page non ciblée a été modifiée pendant la gomme. Enregistrement annulé pour protéger le document."
                        }
                        check(targetPages.any { savedPageText[it] != expectedPageText[it] }) {
                            "La copie ne montre aucune suppression de texte vérifiable sur les pages ciblées. Le PDF original reste inchangé."
                        }
                    }
                    Triple(prepared, removedCount, "")
                } catch (error: Exception) {
                    temporaryFile?.delete()
                    Triple(null, 0, error.message ?: "Erreur pendant la préparation de la suppression du texte.")
                }
            }
            onResult(result.first, result.second, result.third)
        }
    }

    /** Prépare une copie du PDF contenant les nouveaux tracés libres. */
    fun prepareInkDrawingCopy(
        strokes: List<NormalizedInkStroke>,
        onResult: (File?, Int, String) -> Unit
    ) {
        val sourceUriString = _uiState.value.currentUri
        if (sourceUriString.isNullOrBlank()) {
            onResult(null, 0, "Aucun PDF n'est actuellement ouvert.")
            return
        }
        if (strokes.isEmpty()) {
            onResult(null, 0, "Aucun dessin à enregistrer.")
            return
        }

        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                var temporaryFile: File? = null
                try {
                    val sourceStream = openPdfInputStream(Uri.parse(sourceUriString))
                        ?: throw IllegalStateException("Impossible de lire le PDF original.")
                    var addedCount = 0
                    var expectedTotal = 0
                    var expectedAppearanceTotal = 0
                    var expectedAllAnnotationTotal = 0
                    var expectedInkInventory: List<Map<String, Int>> = emptyList()
                    var expectedFormInventory: List<String> = emptyList()
                    var expectedFormAppearanceInventory: List<String> = emptyList()
                    var expectedEmbeddedFileInventory: List<String> = emptyList()
                    var expectedMetadataInventory: List<String> = emptyList()
                    sourceStream.use { input ->
                        PDDocument.load(input).use { document ->
                            check(document.getSignatureFields().isEmpty()) {
                                "Ce PDF contient une signature numérique. Pour éviter de l'invalider, Nas PDF ne modifie pas encore ce document."
                            }
                            val initialAllAnnotationCount = PdfInkAnnotationWriter.countAllAnnotations(document)
                            val initialCount = searchHelper.countPermanentInkStrokes(document)
                            val initialAppearanceCount =
                                searchHelper.countPermanentInkStrokesWithAppearance(document)
                            addedCount = searchHelper.addPermanentInkStrokes(document, strokes)
                            expectedTotal = initialCount + addedCount
                            expectedAppearanceTotal = initialAppearanceCount + addedCount
                            expectedAllAnnotationTotal = initialAllAnnotationCount + addedCount
                            expectedInkInventory = PdfInkAnnotationWriter.annotationInventory(document)
                            expectedFormInventory = PdfInkAnnotationWriter.formFieldInventory(document)
                            expectedFormAppearanceInventory = PdfInkAnnotationWriter.formAppearanceInventory(document)
                            expectedEmbeddedFileInventory = PdfInkAnnotationWriter.embeddedFileInventory(document)
                            expectedMetadataInventory = PdfInkAnnotationWriter.documentMetadataInventory(document)
                            // Le PDF préparé doit survivre à une purge du cache Android
                            // pendant que le sélecteur de destination est ouvert.
                            temporaryFile = File(
                                getApplication<Application>().filesDir,
                                "nas_pdf_ink_${System.currentTimeMillis()}.pdf"
                            )
                            document.save(temporaryFile!!)
                        }
                    }
                    val prepared = temporaryFile
                        ?: throw IllegalStateException("Le PDF dessiné n'a pas été créé.")
                    check(prepared.exists() && prepared.length() > 5L) {
                        "Le PDF préparé est vide ou incomplet."
                    }
                    PDDocument.load(prepared).use { saved ->
                        check(saved.numberOfPages > 0) { "Le PDF préparé ne contient aucune page." }
                        check(searchHelper.countPermanentInkStrokes(saved) == expectedTotal) {
                            "Le PDF a été sauvegardé, mais tous les dessins ne sont pas présents."
                        }
                        check(searchHelper.countPermanentInkStrokesWithAppearance(saved) == expectedAppearanceTotal) {
                            "Les dessins sont présents, mais leur apparence graphique n'a pas été correctement enregistrée."
                        }
                        check(PdfInkAnnotationWriter.countAllAnnotations(saved) == expectedAllAnnotationTotal) {
                            "La sauvegarde n'a pas conservé toutes les annotations déjà présentes dans le PDF."
                        }
                        PdfInkAnnotationWriter.checkAnnotationInventoryMatches(
                            expectedInkInventory,
                            PdfInkAnnotationWriter.annotationInventory(saved)
                        )
                        PdfInkAnnotationWriter.checkFormFieldInventoryMatches(
                            expectedFormInventory,
                            PdfInkAnnotationWriter.formFieldInventory(saved)
                        )
                        PdfInkAnnotationWriter.checkFormAppearanceInventoryMatches(
                            expectedFormAppearanceInventory,
                            PdfInkAnnotationWriter.formAppearanceInventory(saved)
                        )
                        PdfInkAnnotationWriter.checkEmbeddedFileInventoryMatches(
                            expectedEmbeddedFileInventory,
                            PdfInkAnnotationWriter.embeddedFileInventory(saved)
                        )
                        PdfInkAnnotationWriter.checkDocumentMetadataInventoryMatches(
                            expectedMetadataInventory,
                            PdfInkAnnotationWriter.documentMetadataInventory(saved)
                        )
                    }
                    Triple(prepared, addedCount, "")
                } catch (error: Exception) {
                    temporaryFile?.delete()
                    Triple(null, 0, error.message ?: "Erreur pendant la préparation du PDF dessiné.")
                }
            }
            onResult(result.first, result.second, result.third)
        }
    }

    /**
     * Prépare une copie où les anciens dessins NAS sont remplacés par la liste fournie.
     * Contrairement à prepareInkDrawingCopy(), une liste vide est autorisée : elle efface
     * tous les dessins NAS, mais conserve les annotations Ink des autres applications.
     * Le PDF original n'est jamais modifié pendant cette préparation.
     */
    fun prepareInkDrawingReplacementCopy(
        strokes: List<NormalizedInkStroke>,
        onResult: (File?, Int, String) -> Unit
    ) {
        val sourceUriString = _uiState.value.currentUri
        if (sourceUriString.isNullOrBlank()) {
            onResult(null, 0, "Aucun PDF n'est actuellement ouvert.")
            return
        }

        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                var temporaryFile: File? = null
                try {
                    val sourceStream = openPdfInputStream(Uri.parse(sourceUriString))
                        ?: throw IllegalStateException("Impossible de lire le PDF original.")
                    var addedCount = 0
                    var expectedTotalAnnotations = 0
                    var expectedForeignInkCount = 0
                    var expectedForeignAnnotationInventory: List<Map<String, Int>> = emptyList()
                    var expectedFormInventory: List<String> = emptyList()
                    var expectedFormAppearanceInventory: List<String> = emptyList()
                    var expectedEmbeddedFileInventory: List<String> = emptyList()
                    var expectedMetadataInventory: List<String> = emptyList()

                    sourceStream.use { input ->
                        PDDocument.load(input).use { document ->
                            check(document.getSignatureFields().isEmpty()) {
                                "Ce PDF contient une signature numérique. Pour éviter de l'invalider, NAS PDF PRO ne le modifie pas."
                            }
                            val initialAnnotationCount = PdfInkAnnotationWriter.countAllAnnotations(document)
                            val removedNasCount = searchHelper.removeNasOwnedInkAnnotations(document)
                            expectedForeignInkCount = searchHelper.countForeignInkAnnotations(document)
                            expectedForeignAnnotationInventory = PdfInkAnnotationWriter.foreignAnnotationInventory(document)
                            addedCount = searchHelper.addPermanentInkStrokes(document, strokes)
                            expectedTotalAnnotations = initialAnnotationCount - removedNasCount + addedCount
                            expectedFormInventory = PdfInkAnnotationWriter.formFieldInventory(document)
                            expectedFormAppearanceInventory = PdfInkAnnotationWriter.formAppearanceInventory(document)
                            expectedEmbeddedFileInventory = PdfInkAnnotationWriter.embeddedFileInventory(document)
                            expectedMetadataInventory = PdfInkAnnotationWriter.documentMetadataInventory(document)

                            temporaryFile = File(
                                getApplication<Application>().filesDir,
                                "nas_pdf_ink_replace_${System.currentTimeMillis()}.pdf"
                            )
                            document.save(temporaryFile!!)
                        }
                    }

                    val prepared = temporaryFile
                        ?: throw IllegalStateException("Le PDF préparé n'a pas été créé.")
                    check(prepared.exists() && prepared.length() > 5L) {
                        "Le PDF préparé est vide ou incomplet."
                    }
                    PDDocument.load(prepared).use { saved ->
                        check(saved.numberOfPages > 0) { "Le PDF préparé ne contient aucune page." }
                        check(searchHelper.countNasOwnedInkAnnotations(saved) == addedCount) {
                            "Les nouveaux dessins NAS ne sont pas tous présents après sauvegarde."
                        }
                        check(searchHelper.countForeignInkAnnotations(saved) == expectedForeignInkCount) {
                            "Une annotation Ink provenant d'une autre application a été modifiée."
                        }
                        PdfInkAnnotationWriter.checkAnnotationInventoryMatches(
                            expectedForeignAnnotationInventory,
                            PdfInkAnnotationWriter.foreignAnnotationInventory(saved)
                        )
                        check(PdfInkAnnotationWriter.countAllAnnotations(saved) == expectedTotalAnnotations) {
                            "Le nombre total d'annotations après remplacement est incohérent."
                        }
                        PdfInkAnnotationWriter.checkFormFieldInventoryMatches(
                            expectedFormInventory, PdfInkAnnotationWriter.formFieldInventory(saved)
                        )
                        PdfInkAnnotationWriter.checkFormAppearanceInventoryMatches(
                            expectedFormAppearanceInventory, PdfInkAnnotationWriter.formAppearanceInventory(saved)
                        )
                        PdfInkAnnotationWriter.checkEmbeddedFileInventoryMatches(
                            expectedEmbeddedFileInventory, PdfInkAnnotationWriter.embeddedFileInventory(saved)
                        )
                        PdfInkAnnotationWriter.checkDocumentMetadataInventoryMatches(
                            expectedMetadataInventory, PdfInkAnnotationWriter.documentMetadataInventory(saved)
                        )
                    }
                    Triple(prepared, addedCount, "")
                } catch (error: Exception) {
                    temporaryFile?.delete()
                    Triple(null, 0, error.message ?: "Erreur pendant le remplacement des dessins.")
                }
            }
            onResult(result.first, result.second, result.third)
        }
    }

    private fun sha256(input: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (count > 0) digest.update(buffer, 0, count)
        }
        return digest.digest().joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }
    }

    /** Copie la version PDF dont le texte a été réellement réécrit, puis la recharge au besoin. */
    fun copyPreparedTextErase(
        preparedFile: File,
        destinationUri: Uri,
        sourceUriString: String,
        onResult: (Boolean, String) -> Unit
    ) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    check(sourceUriString.isNotBlank()) {
                        "Le PDF source n'est plus identifié. Relance la gomme depuis le document ouvert."
                    }
                    check(destinationUri.toString() != sourceUriString) {
                        "Choisis un nouveau fichier de destination : le PDF original ne doit jamais être écrasé."
                    }
                    check(preparedFile.exists() && preparedFile.length() > 5L) {
                        "Le PDF temporaire n'est plus disponible."
                    }
                    val preparedPageCount = PDDocument.load(preparedFile).use { prepared ->
                        check(prepared.numberOfPages > 0) { "Le PDF temporaire ne contient aucune page." }
                        prepared.numberOfPages
                    }
                    val expectedLength = preparedFile.length()
                    val expectedHash = preparedFile.inputStream().use { sha256(it) }
                    val output = getApplication<Application>().contentResolver
                        .openOutputStream(destinationUri, "w")
                        ?: throw IllegalStateException("Impossible d'écrire dans le fichier choisi.")
                    val copied = output.use { destination ->
                        preparedFile.inputStream().use { source -> source.copyTo(destination) }
                    }
                    check(copied == expectedLength) {
                        "La copie enregistrée est incomplète. Ne supprime pas le PDF original."
                    }
                    val input = getApplication<Application>().contentResolver.openInputStream(destinationUri)
                        ?: throw IllegalStateException("Impossible de vérifier le PDF enregistré.")
                    input.use { stream ->
                        val actualHash = sha256(stream)
                        check(actualHash == expectedHash) {
                            "Le fichier enregistré ne correspond pas exactement à la copie vérifiée. Le PDF original reste intact."
                        }
                    }
                    val verifyInput = getApplication<Application>().contentResolver.openInputStream(destinationUri)
                        ?: throw IllegalStateException("Impossible de relire le PDF enregistré.")
                    verifyInput.use { stream ->
                        PDDocument.load(stream).use { saved ->
                            check(saved.numberOfPages == preparedPageCount) {
                                "Le PDF enregistré ne conserve pas le nombre de pages vérifié."
                            }
                        }
                    }
                    true to "Copie PDF avec suppression du texte enregistrée et vérifiée."
                } catch (error: Exception) {
                    false to (error.message ?: "Erreur pendant l'enregistrement du PDF modifié.")
                }
            }
            onResult(result.first, result.second)
        }
    }

    /** Copie le PDF dessiné validé vers la destination choisie, puis vérifie les annotations. */
    fun copyPreparedInkDrawing(
        preparedFile: File,
        annotationCount: Int,
        destinationUri: Uri,
        recordRecentAfterSave: Boolean = true,
        onResult: (Boolean, String) -> Unit
    ) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    check(preparedFile.exists() && preparedFile.length() > 5L) {
                        "Le PDF temporaire n'est plus disponible."
                    }
                    val preparedCounts = PDDocument.load(preparedFile).use { prepared ->
                        Triple(
                            Triple(
                                searchHelper.countPermanentInkStrokes(prepared),
                                searchHelper.countPermanentInkStrokesWithAppearance(prepared),
                                PdfInkAnnotationWriter.countAllAnnotations(prepared)
                            ),
                            PdfInkAnnotationWriter.annotationInventory(prepared),
                            Pair(
                                Pair(
                                    Pair(
                                        PdfInkAnnotationWriter.formFieldInventory(prepared),
                                        PdfInkAnnotationWriter.formAppearanceInventory(prepared)
                                    ),
                                    PdfInkAnnotationWriter.embeddedFileInventory(prepared)
                                ),
                                PdfInkAnnotationWriter.documentMetadataInventory(prepared)
                            )
                        )
                    }
                    val expectedCount = preparedCounts.first.first
                    val expectedAppearanceCount = preparedCounts.first.second
                    val expectedAllAnnotationCount = preparedCounts.first.third
                    val expectedInkInventory = preparedCounts.second
                    val expectedFormInventory = preparedCounts.third.first.first.first
                    val expectedFormAppearanceInventory = preparedCounts.third.first.first.second
                    val expectedEmbeddedFileInventory = preparedCounts.third.first.second
                    val expectedMetadataInventory = preparedCounts.third.second
                    check(expectedCount >= annotationCount) {
                        "Le PDF temporaire ne contient pas tous les dessins attendus."
                    }
                    val output = getApplication<Application>().contentResolver
                        .openOutputStream(destinationUri, "w")
                        ?: throw IllegalStateException("Impossible d'écrire dans le fichier choisi.")
                    var copiedBytes = 0L
                    output.use { destination ->
                        preparedFile.inputStream().use { source -> copiedBytes = source.copyTo(destination) }
                        destination.flush()
                    }
                    check(copiedBytes > 5L) { "La copie du PDF est vide." }
                    val verification = getApplication<Application>().contentResolver
                        .openInputStream(destinationUri)
                        ?: throw IllegalStateException("Impossible de vérifier le PDF enregistré.")
                    verification.use { input ->
                        PDDocument.load(input).use { saved ->
                            check(searchHelper.countPermanentInkStrokes(saved) == expectedCount) {
                                "Le fichier a été copié, mais tous les dessins ne sont pas présents."
                            }
                            check(searchHelper.countPermanentInkStrokesWithAppearance(saved) == expectedAppearanceCount) {
                                "Le fichier a été copié, mais l'apparence graphique de certains dessins manque."
                            }
                            check(PdfInkAnnotationWriter.countAllAnnotations(saved) == expectedAllAnnotationCount) {
                                "Le fichier copié ne contient plus toutes les annotations du PDF préparé."
                            }
                            PdfInkAnnotationWriter.checkAnnotationInventoryMatches(
                                expectedInkInventory,
                                PdfInkAnnotationWriter.annotationInventory(saved)
                            )
                            PdfInkAnnotationWriter.checkFormFieldInventoryMatches(
                                expectedFormInventory,
                                PdfInkAnnotationWriter.formFieldInventory(saved)
                            )
                            PdfInkAnnotationWriter.checkFormAppearanceInventoryMatches(
                                expectedFormAppearanceInventory,
                                PdfInkAnnotationWriter.formAppearanceInventory(saved)
                            )
                            PdfInkAnnotationWriter.checkEmbeddedFileInventoryMatches(
                                expectedEmbeddedFileInventory,
                                PdfInkAnnotationWriter.embeddedFileInventory(saved)
                            )
                            PdfInkAnnotationWriter.checkDocumentMetadataInventoryMatches(
                                expectedMetadataInventory,
                                PdfInkAnnotationWriter.documentMetadataInventory(saved)
                            )
                        }
                    }
                    preparedFile.delete()
                    Pair(true, "$annotationCount dessin(s) permanent(s) enregistré(s).")
                } catch (error: Exception) {
                    Pair(false, error.message ?: "Erreur pendant l'enregistrement des dessins.")
                }
            }
            if (result.first) loadPdf(destinationUri, recordRecent = recordRecentAfterSave)
            onResult(result.first, result.second)
        }
    }

    /** Copie le PDF temporaire déjà validé vers l'emplacement choisi par l'utilisateur. */
    fun copyPreparedHighlight(
        preparedFile: File,
        annotationCount: Int,
        destinationUri: Uri,
        recordRecentAfterSave: Boolean = true,
        onResult: (Boolean, String) -> Unit
    ) {
        viewModelScope.launch {
            val result: Pair<Boolean, String> = withContext(Dispatchers.IO) {
                try {
                    check(preparedFile.exists() && preparedFile.length() > 5L) {
                        "Le PDF temporaire n'est plus disponible."
                    }
                    val preparedCounts = PDDocument.load(preparedFile).use { prepared ->
                        Triple(
                            Pair(
                                searchHelper.countPermanentHighlights(prepared),
                                PdfInkAnnotationWriter.countAllAnnotations(prepared)
                            ),
                            PdfInkAnnotationWriter.annotationInventory(prepared),
                            Pair(
                                Pair(
                                    Pair(
                                        PdfInkAnnotationWriter.formFieldInventory(prepared),
                                        PdfInkAnnotationWriter.formAppearanceInventory(prepared)
                                    ),
                                    PdfInkAnnotationWriter.embeddedFileInventory(prepared)
                                ),
                                PdfInkAnnotationWriter.documentMetadataInventory(prepared)
                            )
                        )
                    }
                    val expectedSavedHighlightCount = preparedCounts.first.first
                    val expectedAllAnnotationCount = preparedCounts.first.second
                    val expectedHighlightInventory = preparedCounts.second
                    val expectedFormInventory = preparedCounts.third.first.first.first
                    val expectedFormAppearanceInventory = preparedCounts.third.first.first.second
                    val expectedEmbeddedFileInventory = preparedCounts.third.first.second
                    val expectedMetadataInventory = preparedCounts.third.second
                    check(expectedSavedHighlightCount >= annotationCount) {
                        "Le PDF temporaire ne contient pas tous les surlignages attendus."
                    }
                    val output = getApplication<Application>().contentResolver
                        .openOutputStream(destinationUri, "w")
                        ?: throw IllegalStateException("Impossible d'écrire dans le fichier choisi.")

                    var copiedBytes = 0L
                    output.use { destination ->
                        preparedFile.inputStream().use { source ->
                            copiedBytes = source.copyTo(destination)
                        }
                        destination.flush()
                    }
                    check(copiedBytes > 5L) { "La copie du PDF est vide." }

                    val verificationStream = getApplication<Application>().contentResolver
                        .openInputStream(destinationUri)
                        ?: throw IllegalStateException("Impossible de vérifier le PDF enregistré.")
                    verificationStream.use { input ->
                        PDDocument.load(input).use { savedDocument ->
                            check(savedDocument.numberOfPages > 0) {
                                "Le fichier enregistré ne contient aucune page."
                            }
                            val copiedHighlightCount = searchHelper.countPermanentHighlights(savedDocument)
                            check(copiedHighlightCount == expectedSavedHighlightCount) {
                                "Le fichier a été copié, mais les annotations de surlignage ne sont pas toutes présentes."
                            }
                            check(PdfInkAnnotationWriter.countAllAnnotations(savedDocument) == expectedAllAnnotationCount) {
                                "Le fichier copié ne contient plus toutes les annotations du PDF préparé."
                            }
                            PdfInkAnnotationWriter.checkAnnotationInventoryMatches(
                                expectedHighlightInventory,
                                PdfInkAnnotationWriter.annotationInventory(savedDocument)
                            )
                            PdfInkAnnotationWriter.checkFormFieldInventoryMatches(
                                expectedFormInventory,
                                PdfInkAnnotationWriter.formFieldInventory(savedDocument)
                            )
                            PdfInkAnnotationWriter.checkFormAppearanceInventoryMatches(
                                expectedFormAppearanceInventory,
                                PdfInkAnnotationWriter.formAppearanceInventory(savedDocument)
                            )
                            PdfInkAnnotationWriter.checkEmbeddedFileInventoryMatches(
                                expectedEmbeddedFileInventory,
                                PdfInkAnnotationWriter.embeddedFileInventory(savedDocument)
                            )
                            PdfInkAnnotationWriter.checkDocumentMetadataInventoryMatches(
                                expectedMetadataInventory,
                                PdfInkAnnotationWriter.documentMetadataInventory(savedDocument)
                            )
                        }
                    }
                    preparedFile.delete()
                    Pair(true, "$annotationCount surlignage(s) permanent(s) ajouté(s).")
                } catch (error: Exception) {
                    // Ne pas supprimer automatiquement le fichier choisi par l'utilisateur
                    // ni le PDF temporaire : ils peuvent être utiles pour récupérer le travail.
                    Pair(false, error.message ?: "Erreur pendant l'enregistrement du PDF.")
                }
            }

            if (result.first) {
                loadPdf(destinationUri, recordRecent = recordRecentAfterSave)
            }
            onResult(result.first, result.second)
        }
    }

    fun extractTextForCurrentPage(onResult: (String) -> Unit) {
        val uriStr = _uiState.value.currentUri ?: return
        val page = _uiState.value.currentPage

        viewModelScope.launch {

            val text = withContext(Dispatchers.IO) {

                try {
                    val inputStream = openPdfInputStream(Uri.parse(uriStr)) ?: return@withContext ""

                    val doc = PDDocument.load(inputStream)

                    val stripper = PDFTextStripper()
                    stripper.startPage = page + 1
                    stripper.endPage = page + 1

                    val extractedText = stripper.getText(doc)

                    doc.close()
                    inputStream?.close()

                    extractedText.trim()

                } catch (e: Exception) {
                    ""
                }
            }

            onResult(text)
        }
    }

    fun loadToc() {
        val uriStr = _uiState.value.currentUri ?: return

        viewModelScope.launch {

            val toc = withContext(Dispatchers.IO) {

                val items = mutableListOf<TocItem>()

                try {
                    val inputStream = openPdfInputStream(Uri.parse(uriStr)) ?: return@withContext items

                    val doc = PDDocument.load(inputStream)

                    val outline = doc.documentCatalog.documentOutline

                    if (outline != null) {
                        extractOutlineItems(outline, items, doc, 0)
                    }

                    doc.close()
                    inputStream?.close()

                } catch (e: Exception) {

                }

                items
            }

            _uiState.value = _uiState.value.copy(
                tocItems = toc
            )
        }
    }

    private fun extractOutlineItems(
        node: PDOutlineNode,
        items: MutableList<TocItem>,
        doc: PDDocument,
        level: Int
    ) {
        var current = node.firstChild

        while (current != null) {

            val title = current.title ?: "Sans titre"
            var pageIndex = -1

            val dest = current.destination

            if (dest is PDPageDestination) {

                pageIndex = doc.pages.indexOf(dest.page)

            } else {

                val action = current.action

                if (
                    action is PDActionGoTo &&
                    action.destination is PDPageDestination
                ) {
                    pageIndex = doc.pages.indexOf(
                        (action.destination as PDPageDestination).page
                    )
                }
            }

            if (pageIndex >= 0) {
                items.add(TocItem(title, pageIndex, level))
            }

            extractOutlineItems(
                current,
                items,
                doc,
                level + 1
            )

            current = current.nextSibling
        }
    }

    fun loadPdf(uri: Uri, startPage: Int = 0, recordRecent: Boolean = true) {
        viewModelScope.launch {

            _uiState.value = PdfUiState(isLoading = true)

            val name = withContext(Dispatchers.IO) {
                try { getFileName(uri) } catch (_: Exception) { "Document.pdf" }
            }

            val total = withContext(Dispatchers.IO) {

                try {
                    val inputStream = openPdfInputStream(uri) ?: return@withContext 0

                    val doc = PDDocument.load(inputStream)
                    val count = doc.numberOfPages

                    doc.close()
                    inputStream?.close()

                    count

                } catch (e: Exception) {
                    0
                }
            }

            if (total == 0) {
                _uiState.value = PdfUiState(
                    error = "Impossible d'ouvrir ce PDF"
                )
                return@launch
            }

            val page = startPage.coerceIn(
                0,
                (total - 1).coerceAtLeast(0)
            )

            val uriStr = uri.toString()

            val metadata = withContext(Dispatchers.IO) {
                try { getFileMetadata(uri) } catch (_: Exception) { 0L to 0L }
            }
            if (recordRecent) {
                recentStore.addOrUpdate(
                    RecentPdf(
                        uri = uriStr,
                        fileName = name,
                        lastPage = page,
                        totalPages = total,
                        lastOpened = System.currentTimeMillis(),
                        fileModified = metadata.first,
                        fileSize = metadata.second
                    )
                )
                refreshRecents()
            }

            _uiState.value = PdfUiState(
                isLoading = false,
                fileName = name,
                currentPage = page,
                totalPages = total,
                currentUri = uriStr
            )

            refreshBookmarks()
            loadToc()
        }
    }

    fun setCurrentPage(index: Int) {
        val state = _uiState.value

        if (index < 0 || index >= state.totalPages) return
        if (state.currentPage == index) return

        _uiState.value = state.copy(currentPage = index)

        state.currentUri?.let {
            recentStore.updateProgress(it, index)
        }

        refreshRecents()
    }

    fun resumeRecent(recent: RecentPdf) {
        loadPdf(
            Uri.parse(recent.uri),
            recent.lastPage
        )
    }

    fun removeRecent(recent: RecentPdf) {
        recentStore.remove(recent.uri)
        thumbnails.remove(recent.uri)
        refreshRecents()
    }

    fun reset() {
        _uiState.value = PdfUiState()
        _bookmarks.value = emptyList()
        refreshRecents()
    }

    // Retourne la date de modification et la taille du document.
    // Les anciennes entrées de l'historique sont compatibles : leurs métadonnées
    // sont récupérées à la volée lorsqu'elles ne sont pas encore enregistrées.
    private fun getFileMetadata(uri: Uri): Pair<Long, Long> {
        if (uri.scheme == "file") {
            val file = uri.path?.let { File(it) } ?: return 0L to 0L
            return file.lastModified() to file.length()
        }

        var modified = 0L
        var size = 0L
        try {
            getApplication<Application>().contentResolver.query(
                uri,
                arrayOf(OpenableColumns.SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                    val modifiedIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                    if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) size = cursor.getLong(sizeIndex)
                    if (modifiedIndex >= 0 && !cursor.isNull(modifiedIndex)) modified = cursor.getLong(modifiedIndex)
                }
            }
        } catch (_: Exception) {
            // Certains fournisseurs de documents ne donnent pas la date de modification.
        }
        return modified to size
    }

    private fun getFileName(uri: Uri): String {
        if (uri.scheme == "file") {
            return uri.path?.let { File(it).name }?.takeIf { it.isNotBlank() } ?: "Document.pdf"
        }

        var name = "Document.pdf"

        try {
            getApplication<Application>().contentResolver
                .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0 && cursor.moveToFirst()) {
                        name = cursor.getString(idx)?.takeIf { it.isNotBlank() } ?: name
                    }
                }
        } catch (_: Exception) {
            // Un fournisseur peut refuser temporairement l'accès à ses métadonnées.
        }
        return name
    }
}
