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
    val bitmap: Bitmap? = null
)

class PdfViewModel(app: Application) : AndroidViewModel(app) {
    private val renderer = PdfRendererHelper(app)

    private val _uiState = MutableStateFlow(PdfUiState())
    val uiState = _uiState.asStateFlow()

    fun loadPdf(uri: Uri) {
        viewModelScope.launch {
            _uiState.value = PdfUiState(isLoading = true)
            val name = getFileName(uri)
            val ok = renderer.open(uri)
            if (!ok) {
                _uiState.value = PdfUiState(error = "Impossible d'ouvrir ce PDF")
                return@launch
            }
            val total = renderer.pageCount
            val bmp = renderer.renderPage(0, 1080)
            _uiState.value = PdfUiState(
                isLoading = false,
                fileName = name,
                currentPage = 0,
                totalPages = total,
                bitmap = bmp
            )
        }
    }

    fun goToPage(index: Int) {
        val state = _uiState.value
        if (index < 0 || index >= state.totalPages) return
        viewModelScope.launch {
            _uiState.value = state.copy(isLoading = true)
            val bmp = renderer.renderPage(index, 1080)
            _uiState.value = state.copy(
                isLoading = false,
                currentPage = index,
                bitmap = bmp
            )
        }
    }

    fun nextPage() = goToPage(_uiState.value.currentPage + 1)
    fun prevPage() = goToPage(_uiState.value.currentPage - 1)

    fun reset() {
        renderer.close()
        _uiState.value = PdfUiState()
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
