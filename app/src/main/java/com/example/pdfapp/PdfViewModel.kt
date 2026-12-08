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

data class PdfUiState(
    val isLoading: Boolean = false,
    val error: String? = null,
    val fileName: String? = null,
    val currentPage: Int = 0,
    val totalPages: Int = 0,
    val bitmap: Bitmap? = null,
    val currentUri: String? = null
)

class PdfViewModel(app: Application) : AndroidViewModel(app) {
    private val renderer = PdfRendererHelper(app)
    private val recentStore = RecentPdfStore(app)

    private val _uiState = MutableStateFlow(PdfUiState())
    val uiState = _uiState.asStateFlow()

    private val _recents = MutableStateFlow<List<RecentPdf>>(emptyList())
    val recents = _recents.asStateFlow()

    init {
        refreshRecents()
    }

    fun refreshRecents() {
        _recents.value = recentStore.getAll()
    }

    private fun getTargetWidth(): Int {
        val width = getApplication<Application>().resources.displayMetrics.widthPixels
        return (width * 2).coerceAtLeast(1080) // 2x la largeur de l'écran pour la netteté
    }

    fun loadPdf(uri: Uri, startPage: Int = 0) {
        viewModelScope.launch {
            _uiState.value = PdfUiState(isLoading = true)
            val name = getFileName(uri)
            val ok = renderer.open(uri)
            if (!ok) {
                _uiState.value = PdfUiState(error = "Impossible d'ouvrir ce PDF")
                return@launch
            }
            val total = renderer.pageCount
            val page = startPage.coerceIn(0, (total - 1).coerceAtLeast(0))
            
            // Utilisation de la haute résolution
            val bmp = renderer.renderPage(page, getTargetWidth())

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
                currentUri = uriStr
            )
        }
    }

    fun resumeRecent(recent: RecentPdf) {
        val uri = Uri.parse(recent.uri)
        loadPdf(uri, recent.lastPage)
    }

    fun removeRecent(recent: RecentPdf) {
        recentStore.remove(recent.uri)
        refreshRecents()
    }

    fun goToPage(index: Int) {
        val state = _uiState.value
        if (index < 0 || index >= state.totalPages) return
        viewModelScope.launch {
            _uiState.value = state.copy(isLoading = true)
            
            // Utilisation de la haute résolution
            val bmp = renderer.renderPage(index, getTargetWidth())
            
            _uiState.value = state.copy(
                isLoading = false,
                currentPage = index,
                bitmap = bmp
            )
            state.currentUri?.let { recentStore.updateProgress(it, index) }
            refreshRecents()
        }
    }

    fun nextPage() = goToPage(_uiState.value.currentPage + 1)
    fun prevPage() = goToPage(_uiState.value.currentPage - 1)

    fun reset() {
        renderer.close()
        _uiState.value = PdfUiState()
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

    override fun onCleared() {
        super.onCleared()
        renderer.close()
    }
}
