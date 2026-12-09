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

data class PdfUiState(
    val isLoading: Boolean = false,
    val error: String? = null,
    val fileName: String? = null,
    val currentPage: Int = 0,
    val totalPages: Int = 0,
    val bitmap: Bitmap? = null,
    val currentUri: String? = null,
    val renderedWidth: Int = 0,
    val isSearching: Boolean = false,
    val searchResults: List<SearchResult> = emptyList(),
    val lastSearchQuery: String = ""
)

class PdfViewModel(app: Application) : AndroidViewModel(app) {
    private val renderer = PdfRendererHelper(app)
    private val recentStore = RecentPdfStore(app)
    private val bookmarkStore = BookmarkStore(app)
    private val searchHelper = PdfSearchHelper(app)
    private val renderMutex = Mutex()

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
        return (w * 2).coerceIn(1080, 2200)
    }

    private fun getHighQualityWidth(): Int {
        val w = getApplication<Application>().resources.displayMetrics.widthPixels
        return (w * 3.2f).toInt().coerceIn(2000, 3500)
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
                val targetWidth = getBaseWidth()
                val bmp = renderer.renderPage(page, targetWidth)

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
                    bitmap = bmp,
                    currentUri = uriStr,
                    renderedWidth = targetWidth
                )
                refreshBookmarks()
            }
        }
    }

    fun requestHighQuality() {
        val snapshot = _uiState.value
        if (snapshot.bitmap == null) return
        val targetWidth = getHighQualityWidth()
        if (snapshot.renderedWidth >= targetWidth * 0.85) return

        viewModelScope.launch {
            renderMutex.withLock {
                val current = _uiState.value
                if (current.bitmap == null) return@withLock
                if (current.currentPage != snapshot.currentPage) return@withLock
                if (current.renderedWidth >= targetWidth * 0.85) return@withLock

                val bmp = renderer.renderPage(snapshot.currentPage, targetWidth)
                if (bmp != null) {
                    _uiState.value = _uiState.value.copy(
                        bitmap = bmp,
                        renderedWidth = targetWidth
                    )
                }
            }
        }
    }

    fun resumeRecent(recent: RecentPdf) {
        loadPdf(Uri.parse(recent.uri), recent.lastPage)
    }

    fun removeRecent(recent: RecentPdf) {
        recentStore.remove(recent.uri)
        refreshRecents()
    }

    fun goToPage(index: Int) {
        val state = _uiState.value
        if (index < 0 || index >= state.totalPages) return
        viewModelScope.launch {
            renderMutex.withLock {
                _uiState.value = _uiState.value.copy(isLoading = true)
                val targetWidth = getBaseWidth()
                val bmp = renderer.renderPage(index, targetWidth)
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    currentPage = index,
                    bitmap = bmp,
                    renderedWidth = targetWidth
                )
                state.currentUri?.let { recentStore.updateProgress(it, index) }
                refreshRecents()
            }
        }
    }

    fun nextPage() = goToPage(_uiState.value.currentPage + 1)
    fun prevPage() = goToPage(_uiState.value.currentPage - 1)

    fun reset() {
        viewModelScope.launch {
            renderMutex.withLock {
                renderer.close()
                _uiState.value = PdfUiState()
                _bookmarks.value = emptyList()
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
