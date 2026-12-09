package com.example.pdfapp

import android.content.Context
import android.net.Uri
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class SearchResult(
    val pageIndex: Int,
    val occurrences: Int
)

class PdfSearchHelper(private val context: Context) {

    suspend fun searchInPdf(uri: Uri, query: String): List<SearchResult> =
        withContext(Dispatchers.IO) {
            if (query.isBlank()) return@withContext emptyList()

            val results = mutableListOf<SearchResult>()
            var document: PDDocument? = null

            try {
                document = context.contentResolver.openInputStream(uri)?.use { input ->
                    PDDocument.load(input)
                } ?: return@withContext emptyList()

                val stripper = PDFTextStripper()
                val totalPages = document.numberOfPages

                for (p in 1..totalPages) {
                    stripper.startPage = p
                    stripper.endPage = p
                    val pageText = stripper.getText(document)
                    
                    if (pageText.isNotBlank()) {
                        // Compte les occurrences (insensible à la casse)
                        var count = 0
                        var idx = pageText.indexOf(query, ignoreCase = true)
                        while (idx >= 0) {
                            count++
                            idx = pageText.indexOf(query, idx + 1, ignoreCase = true)
                        }
                        if (count > 0) {
                            results.add(SearchResult(pageIndex = p - 1, occurrences = count))
                        }
                    }
                }
            } catch (e: Exception) {
                // Erreur silencieuse (PDF corrompu, protégé, etc.)
            } finally {
                try { document?.close() } catch (_: Exception) {}
            }

            results
        }
}
