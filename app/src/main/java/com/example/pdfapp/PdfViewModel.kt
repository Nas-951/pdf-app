package com.example.pdfapp

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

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
    val pageCache: Map<Int, Bitmap> = emptyMap(),
    val hqPageCache: Map<Int, Bitmap> = emptyMap()
)

class PdfViewModel(app: Application) : AndroidViewModel(app) {
    // ✅ Changement : PdfiumRendererHelper au lieu de PdfRendererHelper
    private val renderer = PdfiumRendererHelper(app)
    private val recentStore = RecentPdfStore(app)
    private val bookmarkStore = BookmarkStore(app)
    private val searchHelper = PdfSearchHelper(app)
    private val renderMutex = Mutex()
    private val pageLoading = ConcurrentHashMap<Int, Boolean>()
    private val hqLoading = ConcurrentHashMap<Int, Boolean>()
    private var currentBaseWidth: Int = 1080
    private var currentHqWidth: Int = 2160

    companion object {
        private const val MAX_PAGE_CACHE = 10
        private const val MAX_HQ_CACHE = 2
    }

    private val _uiState = MutableStateFlow(PdfUiState())
    val uiState = _uiState.asStateFlow()

    private val _recents = MutableStateFlow<List<RecentPdf>>(emptyList())
    val recents = _recents.asStateFlow()

    private val _bookmarks = MutableStateFlow<List<Int>>(emptyList())
    val bookmarks = _bookmarks.asStateFlow()

    init {
        refreshRecents()
    }

    fun refreshRecents() {
        _recents.value = recentStore.getAll()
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

    private fun getBaseWidth(): Int {
        val w = getApplication<Application>().resources.displayMetrics.widthPixels
        return w.coerceIn(900, 1500)
    }

    private fun getHqWidth(): Int {
        val w = getApplication<Application>().resources.displayMetrics.widthPixels
        return (w * 2.0f).toInt().coerceIn(1800, 2600)
    }

    /**
     * Rend une page entière avec Pdfium.
     * Pdfium attend des coordonnées et tailles en pixels (comme PdfRenderer pour cette sous-étape).
     */
    private suspend fun renderFullPage(pageIndex: Int, targetWidth: Int): Bitmap? {
        return try {
            // Pour Pdfium, la taille de la page doit être lue à partir du document
            // On utilise une approximation : on demande la même taille que PdfRenderer demandait
            // (largeur cible x hauteur calculée au prorata)
            // Pour cette sous-étape, on reste simple : on rend la page à la taille demandée
            val bitmap = Bitmap.createBitmap(targetWidth, targetWidth * 1.414f.toInt(), Bitmap.Config.RGB_565)
            // On doit connaître la vraie hauteur, donc on va demander à Pdfium
            val success = renderer.renderTile(
                pageIndex = pageIndex,
                bitmap = bitmap,
                startX = 0,
                startY = 0,
                drawSizeX = targetWidth,
                drawSizeY = bitmap.height
            )
            if (success) bitmap else null
        } catch (e: Exception) {
            null
        }
    }

    fun loadPdf(uri: Uri, startPage: Int = 0) {
        viewModelScope.launch {
            renderMutex.withLock {
                _uiState.value = PdfUiState(isLoading = true)
                val name = getFileName(uri)
                val ok = renderer.open(uri)
                if (!ok) {
                    _uiState.value = PdfUiState(error = "Impossible d'ouvrir ce PDF")
                    return@withLock
                }
                val total = renderer.pageCount
                val page = startPage.coerceIn(0, (total - 1).coerceAtLeast(0))
                currentBaseWidth = getBaseWidth()
                currentHqWidth = getHqWidth()
                pageLoading.clear()
                hqLoading.clear()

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
            }
        }
    }

    fun loadPageIfNeeded(index: Int) {
        val state = _uiState.value
        if (state.currentUri == null) return
        if (index < 0 || index >= state.totalPages) return
        if (state.pageCache.containsKey(index)) return
        if (pageLoading.containsKey(index)) return

        pageLoading[index] = true
        viewModelScope.launch {
            try {
                val bmp = renderFullPage(index, currentBaseWidth)
                if (bmp != null) {
                    val newCache = _uiState.value.pageCache.toMutableMap()
                    if (newCache.size >= MAX_PAGE_CACHE) {
                        val toRemove = newCache.keys.firstOrNull {
                            it != _uiState.value.currentPage
                        }
                        if (toRemove != null) newCache.remove(toRemove)
                    }
                    newCache[index] = bmp
                    _uiState.value = _uiState.value.copy(pageCache = newCache)
                }
            } finally {
                pageLoading.remove(index)
            }
        }
    }

    fun requestHighQuality(pageIndex: Int) {
        val state = _uiState.value
        if (state.currentUri == null) return
        if (pageIndex < 0 || pageIndex >= state.totalPages) return
        if (state.hqPageCache.containsKey(pageIndex)) return
        if (hqLoading.containsKey(pageIndex)) return

        hqLoading[pageIndex] = true
        viewModelScope.launch {
            try {
                val bmp = renderFullPage(pageIndex, currentHqWidth)
                if (bmp != null) {
                    val newCache = _uiState.value.hqPageCache.toMutableMap()
                    if (newCache.size >= MAX_HQ_CACHE) {
                        val oldest = newCache.keys.firstOrNull { it != pageIndex }
                        if (oldest != null) newCache.remove(oldest)
                    }
                    newCache[pageIndex] = bmp
                    _uiState.value = _uiState.value.copy(hqPageCache = newCache)
                }
            } finally {
                hqLoading.remove(pageIndex)
            }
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
        refreshRecents()
    }

    fun goToPage(index: Int) {
        setCurrentPage(index)
    }

    fun reset() {
        viewModelScope.launch {
            renderMutex.withLock {
                renderer.close()
                _uiState.value = PdfUiState()
                _bookmarks.value = emptyList()
                pageLoading.clear()
                hqLoading.clear()
                refreshRecents()
            }
        }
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

    override fun onCleared() {
        super.onCleared()
        renderer.close()
    }
}
