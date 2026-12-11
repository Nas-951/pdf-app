package com.example.pdfapp

import android.app.Application
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.compose.runtime.mutableStateMapOf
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

data class TocItem(
    val title: String,
    val pageIndex: Int,
    val level: Int
)

data class PdfUiState(
    val isLoading: Boolean = false,
    val error: String? = null,
    val fileName: String? = null,
    val currentPage: Int = 0,
    val totalPages: Int = 0,
    val currentUri: String? = null,
    val isSearching: Boolean = false,
    val searchResults: List<SearchResult> = emptyList(),
    val lastSearchQuery: String = "",
    val tocItems: List<TocItem> = emptyList()
)

class PdfViewModel(app: Application) : AndroidViewModel(app) {
    private val recentStore = RecentPdfStore(app)
    private val bookmarkStore = BookmarkStore(app)
    private val searchHelper = PdfSearchHelper(app)

    private val _uiState = MutableStateFlow(PdfUiState())
    val uiState = _uiState.asStateFlow()

    private val _recents = MutableStateFlow<List<RecentPdf>>(emptyList())
    val recents = _recents.asStateFlow()

    private val _bookmarks = MutableStateFlow<List<Int>>(emptyList())
    val bookmarks = _bookmarks.asStateFlow()

    // ✅ CACHE POUR LES VIGNETTES (Miniatures des PDF)
    val thumbnails = mutableStateMapOf<String, Bitmap>()
    private val loadingThumbnails = mutableSetOf<String>()

    init {
        refreshRecents()
    }

    fun refreshRecents() {
        val list = recentStore.getAll()
        _recents.value = list
        // On lance la génération des vignettes en arrière-plan
        list.forEach { loadThumbnail(it.uri) }
    }

    // ✅ FONCTION POUR GÉNÉRER LA MINIATURE
    fun loadThumbnail(uriStr: String) {
        if (thumbnails.containsKey(uriStr) || loadingThumbnails.contains(uriStr)) return
        
        loadingThumbnails.add(uriStr)
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val uri = Uri.parse(uriStr)
                val pfd = getApplication<Application>().contentResolver.openFileDescriptor(uri, "r")
                if (pfd != null) {
                    val renderer = PdfRenderer(pfd)
                    val page = renderer.openPage(0)
                    // On crée un petit bitmap (largeur 300px pour être net sur mobile)
                    val width = 300
                    val height = (width * (page.height.toFloat() / page.width.toFloat())).toInt()
                    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    
                    // Fond blanc pour éviter la transparence
                    val canvas = android.graphics.Canvas(bitmap)
                    canvas.drawColor(android.graphics.Color.WHITE)
                    
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    page.close()
                    renderer.close()
                    pfd.close()
                    
                    withContext(Dispatchers.Main) {
                        thumbnails[uriStr] = bitmap
                    }
                }
            } catch (e: Exception) {
                // Si erreur, on ne fait rien (l'icône par défaut restera)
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
        val page = _uiState.value.currentPage
        bookmarkStore.toggleBookmark(uri, page)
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
            val results = searchHelper.searchInPdf(Uri.parse(uriStr), query)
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

    fun extractTextForCurrentPage(onResult: (String) -> Unit) {
        val uriStr = _uiState.value.currentUri ?: return
        val page = _uiState.value.currentPage
        
        viewModelScope.launch {
            val text = withContext(Dispatchers.IO) {
                try {
                    val inputStream = getApplication<Application>().contentResolver.openInputStream(Uri.parse(uriStr))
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
                    val inputStream = getApplication<Application>().contentResolver.openInputStream(Uri.parse(uriStr))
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
            _uiState.value = _uiState.value.copy(tocItems = toc)
        }
    }

    private fun extractOutlineItems(node: PDOutlineNode, items: MutableList<TocItem>, doc: PDDocument, level: Int) {
        var current = node.firstChild
        while (current != null) {
            val title = current.title ?: "Sans titre"
            var pageIndex = -1

            val dest = current.destination
            if (dest is PDPageDestination) {
                pageIndex = doc.pages.indexOf(dest.page)
            } else {
                val action = current.action
                if (action is PDActionGoTo && action.destination is PDPageDestination) {
                    pageIndex = doc.pages.indexOf((action.destination as PDPageDestination).page)
                }
            }

            if (pageIndex >= 0) {
                items.add(TocItem(title, pageIndex, level))
            }

            extractOutlineItems(current, items, doc, level + 1)
            current = current.nextSibling
        }
    }

    fun loadPdf(uri: Uri, startPage: Int = 0) {
        viewModelScope.launch {
            _uiState.value = PdfUiState(isLoading = true)
            val name = getFileName(uri)
            
            val total = withContext(Dispatchers.IO) {
                try {
                    val inputStream = getApplication<Application>().contentResolver.openInputStream(uri)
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
                _uiState.value = PdfUiState(error = "Impossible d'ouvrir ce PDF")
                return@launch
            }

            val page = startPage.coerceIn(0, (total - 1).coerceAtLeast(0))
            val uriStr = uri.toString()

            recentStore.addOrUpdate(
                RecentPdf(
                    uri = uriStr,
                    fileName = name,
                    lastPage = page,
                    totalPages = total,
                    lastOpened = System.currentTimeMillis()
                )
            )
            refreshRecents()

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
        state.currentUri?.let { recentStore.updateProgress(it, index) }
        refreshRecents()
    }

    fun resumeRecent(recent: RecentPdf) {
        loadPdf(Uri.parse(recent.uri), recent.lastPage)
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

    private fun getFileName(uri: Uri): String {
        var name = "Document.pdf"
        getApplication<Application>().contentResolver.query(
            uri, null, null, null, null
        )?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) {
                name = cursor.getString(idx)
            }
        }
        return name
    }
}
