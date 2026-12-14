package com.example.pdfapp

import android.os.Environment
import java.io.File

/** UI state models shared by the reader screen and its ViewModel. */
data class FileExplorerState(
    val currentDirectory: File = Environment.getExternalStorageDirectory(),
    val entries: List<File> = emptyList(),
    val isLoading: Boolean = false,
    val error: String? = null,
    val canNavigateUp: Boolean = false
)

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
