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
                // Ouverture sécurisée du document
                val inputStream = context.contentResolver.openInputStream(uri)
                if (inputStream != null) {
                    document = PDDocument.load(inputStream)
                    inputStream.close()
                }

                if (document != null) {
                    val stripper = PDFTextStripper()
                    val totalPages = document.numberOfPages

                    for (p in 1..totalPages) {
                        try {
                            stripper.startPage = p
                            stripper.endPage = p
                            val pageText = stripper.getText(document)
                            
                            if (pageText.isNotBlank()) {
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
                        } catch (e: Exception) {
                            // Si une page plante, on l'ignore et on continue avec la suivante
                        }
                    }
                }
            } catch (e: Exception) {
                // Erreur globale silencieuse
            } finally {
                try { document?.close() } catch (_: Exception) {}
            }

            results
        }
}
