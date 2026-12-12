package com.example.pdfapp

import android.content.Context
import android.net.Uri
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDColor
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationTextMarkup
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.Normalizer

/**
 * Rectangle de surlignage exprimé en coordonnées relatives à la page (0f à 1f).
 * Ces coordonnées restent valides lorsque le lecteur effectue un zoom.
 */
data class SearchHighlightRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
)

data class SearchResult(
    val pageIndex: Int,
    val occurrences: Int,
    val highlights: List<SearchHighlightRect> = emptyList()
)

class PdfSearchHelper(private val context: Context) {

    suspend fun searchInPdf(uri: Uri, query: String): List<SearchResult> =
        withContext(Dispatchers.IO) {
            val searchedText = query.trim()
            if (searchedText.isBlank()) return@withContext emptyList()

            val results = mutableListOf<SearchResult>()

            try {
                // Garder le même mode d'ouverture que la version précédente,
                // qui fonctionnait avec les URI content:// utilisées par Android.
                val input = context.contentResolver.openInputStream(uri)
                    ?: return@withContext emptyList()

                input.use { stream ->
                    PDDocument.load(stream).use { document ->
                        for (pageNumber in 1..document.numberOfPages) {
                            try {
                                val stripper = PositionTrackingStripper()
                                stripper.startPage = pageNumber
                                stripper.endPage = pageNumber

                                val pageText = stripper.getText(document)
                                if (pageText.isBlank()) continue

                                var count = 0
                                val rectangles = mutableListOf<SearchHighlightRect>()
                                var matchIndex = pageText.indexOf(searchedText, ignoreCase = true)

                                while (matchIndex >= 0) {
                                    count++
                                    rectangles += stripper.rectanglesForMatch(
                                        matchIndex,
                                        searchedText.length
                                    )
                                    matchIndex = pageText.indexOf(
                                        searchedText,
                                        matchIndex + 1,
                                        ignoreCase = true
                                    )
                                }

                                if (count > 0) {
                                    results += SearchResult(
                                        pageIndex = pageNumber - 1,
                                        occurrences = count,
                                        highlights = rectangles.distinct()
                                    )
                                }
                            } catch (_: Exception) {
                                // Une page illisible ne bloque pas la recherche dans les autres pages.
                            }
                        }
                    }
                }
            } catch (_: Exception) {
                // Une erreur d'ouverture renvoie une liste vide, comme dans la version précédente.
            }

            results
        }

    /**
     * Lit les annotations permanentes de surlignage déjà enregistrées dans le PDF.
     * Les rectangles sont convertis en coordonnées relatives à la page (0f à 1f)
     * afin que le lecteur puisse les redessiner quel que soit le niveau de zoom.
     */
    suspend fun loadPermanentHighlights(uri: Uri): Map<Int, List<SearchHighlightRect>> =
        withContext(Dispatchers.IO) {
            val highlightsByPage = linkedMapOf<Int, MutableList<SearchHighlightRect>>()

            try {
                val input = context.contentResolver.openInputStream(uri)
                    ?: return@withContext emptyMap()

                input.use { stream ->
                    PDDocument.load(stream).use { document ->
                        for (pageIndex in 0 until document.numberOfPages) {
                            val page = document.getPage(pageIndex)
                            val cropBox = page.cropBox
                            val pageWidth = cropBox.width
                            val pageHeight = cropBox.height

                            if (pageWidth <= 0f || pageHeight <= 0f) continue

                            for (annotation in page.annotations) {
                                if (annotation !is PDAnnotationTextMarkup ||
                                    annotation.subtype != PDAnnotationTextMarkup.SUB_TYPE_HIGHLIGHT
                                ) {
                                    continue
                                }

                                val bounds = annotation.rectangle ?: continue
                                val left = ((bounds.lowerLeftX - cropBox.lowerLeftX) / pageWidth)
                                    .coerceIn(0f, 1f)
                                val right = ((bounds.upperRightX - cropBox.lowerLeftX) / pageWidth)
                                    .coerceIn(0f, 1f)
                                val top = ((cropBox.upperRightY - bounds.upperRightY) / pageHeight)
                                    .coerceIn(0f, 1f)
                                val bottom = ((cropBox.upperRightY - bounds.lowerLeftY) / pageHeight)
                                    .coerceIn(0f, 1f)

                                if (right > left && bottom > top) {
                                    highlightsByPage.getOrPut(pageIndex) { mutableListOf() } +=
                                        SearchHighlightRect(left, top, right, bottom)
                                }
                            }
                        }
                    }
                }
            } catch (_: Exception) {
                // Un PDF sans annotations lisibles reste affiché normalement.
            }

            highlightsByPage.mapValues { it.value.toList() }
        }

    /**
     * Ajoute dans le PDF des annotations PDF standard de type surlignage.
     * Toutes les occurrences du texte sélectionné sont traitées, page par page.
     * Le document fourni est modifié en mémoire ; l'appelant décide où enregistrer la copie.
     *
     * Pour éviter un surlignage mal placé, cette première version refuse les pages
     * qui ont une rotation PDF non nulle. Les pages non tournées sont converties
     * depuis les coordonnées relatives utilisées par le lecteur vers le repère PDF.
     */
    fun addPermanentHighlights(document: PDDocument, selectedText: String): Int {
        val query = selectedText.trim()
        require(query.isNotBlank()) { "Aucun texte n'a été sélectionné." }

        val normalizedQuery = normalizeForMatching(query).text
        require(normalizedQuery.isNotBlank()) { "Aucun texte exploitable n'a été sélectionné." }

        var annotationCount = 0
        var textMatchCount = 0

        for (pageNumber in 1..document.numberOfPages) {
            val stripper = PositionTrackingStripper()
            stripper.startPage = pageNumber
            stripper.endPage = pageNumber
            val pageText = stripper.getText(document)
            if (pageText.isBlank()) continue

            // On normalise uniquement les espaces pour tolérer les retours à la ligne,
            // tabulations et espaces multiples ajoutés par l'extraction PDF.
            // Chaque caractère normalisé garde son index dans le texte original.
            val normalizedPage = normalizeForMatching(pageText)
            var matchIndex = normalizedPage.text.indexOf(normalizedQuery, ignoreCase = true)

            while (matchIndex >= 0) {
                textMatchCount++
                val originalStart = normalizedPage.originalIndices[matchIndex]
                val lastNormalizedIndex = matchIndex + normalizedQuery.length - 1
                val originalEnd = normalizedPage.originalIndices[lastNormalizedIndex] + 1
                val rectangles = stripper.rectanglesForMatch(
                    originalStart,
                    originalEnd - originalStart
                )

                if (rectangles.isNotEmpty()) {
                    val page = document.getPage(pageNumber - 1)
                    require(page.rotation % 360 == 0) {
                        "Le PDF contient une page tournée (page ${pageNumber}). Pour éviter un surlignage mal placé, cette copie n'a pas été créée."
                    }

                    val cropBox = page.cropBox
                    val pageWidth = cropBox.width
                    val pageHeight = cropBox.height
                    require(pageWidth > 0f && pageHeight > 0f) {
                        "Dimensions de page invalides à la page ${pageNumber}."
                    }

                    rectangles.forEach { rect ->
                        val left = cropBox.lowerLeftX + rect.left * pageWidth
                        val right = cropBox.lowerLeftX + rect.right * pageWidth
                        val top = cropBox.upperRightY - rect.top * pageHeight
                        val bottom = cropBox.upperRightY - rect.bottom * pageHeight

                        if (right > left && top > bottom) {
                            val annotation = PDAnnotationTextMarkup(
                                PDAnnotationTextMarkup.SUB_TYPE_HIGHLIGHT
                            )
                            annotation.setRectangle(
                                PDRectangle(left, bottom, right - left, top - bottom)
                            )
                            annotation.setQuadPoints(
                                floatArrayOf(left, top, right, top, left, bottom, right, bottom)
                            )
                            annotation.setColor(PDColor(floatArrayOf(1f, 1f, 0f), PDDeviceRGB.INSTANCE))
                            annotation.setConstantOpacity(0.35f)
                            annotation.contents = query
                            page.annotations.add(annotation)
                            annotationCount++
                        }
                    }
                }

                matchIndex = normalizedPage.text.indexOf(
                    normalizedQuery,
                    matchIndex + 1,
                    ignoreCase = true
                )
            }
        }

        check(annotationCount > 0) {
            if (textMatchCount == 0) {
                "Le texte sélectionné n'a pas été retrouvé dans le PDF. Vérifie que le texte est bien sélectionnable."
            } else {
                "Le texte a été retrouvé ($textMatchCount occurrence(s)), mais ses positions n'ont pas pu être déterminées."
            }
        }
        return annotationCount
    }

    private data class NormalizedText(
        val text: String,
        val originalIndices: IntArray
    )

    /**
     * Normalise le texte sans perdre le lien avec les caractères d'origine.
     * Cela tolère notamment les espaces insécables, les retours à la ligne,
     * les caractères Unicode de présentation et les ligatures courantes des PDF.
     */
    private fun normalizeForMatching(value: String): NormalizedText {
        val normalized = StringBuilder()
        val indices = mutableListOf<Int>()
        var pendingSpaceIndex = -1
        var index = 0

        while (index < value.length) {
            val codePoint = Character.codePointAt(value, index)
            val originalLength = Character.charCount(codePoint)
            val originalCharacter = String(Character.toChars(codePoint))
            val compatible = Normalizer.normalize(originalCharacter, Normalizer.Form.NFKC)
            val isInvisible = codePoint == 0x00AD || codePoint == 0x200B ||
                codePoint == 0xFEFF || codePoint == 0x2060

            if (!isInvisible) {
                compatible.forEach { character ->
                    val isSpace = character.isWhitespace() || Character.isSpaceChar(character)
                    if (isSpace) {
                        if (normalized.isNotEmpty() && pendingSpaceIndex < 0) {
                            pendingSpaceIndex = index
                        }
                    } else {
                        if (pendingSpaceIndex >= 0) {
                            normalized.append(' ')
                            indices += pendingSpaceIndex
                            pendingSpaceIndex = -1
                        }
                        normalized.append(character)
                        // Une ligature peut produire plusieurs caractères normalisés :
                        // chacun pointe vers le même caractère du PDF d'origine.
                        indices += index
                    }
                }
            }
            index += originalLength
        }

        return NormalizedText(normalized.toString(), indices.toIntArray())
    }

    /**
     * Récupère les TextPosition fournies par PDFBox pour chaque ligne extraite.
     * Les espaces ajoutés par PDFTextStripper sont conservés dans le texte, mais
     * ne possèdent pas de position graphique propre.
     */
    private class PositionTrackingStripper : PDFTextStripper() {
        private val positionsByCharacter = mutableListOf<TextPosition?>()
        private val lineByCharacter = mutableListOf<Int>()
        private var lineNumber = 0

        init {
            sortByPosition = false
        }

        override fun writeString(text: String, textPositions: MutableList<TextPosition>) {
            // Important : conserver l'ecriture du texte dans le flux de PDFTextStripper.
            // Sans cet appel, getText(document) renvoie un texte vide et la recherche ne trouve rien.
            super.writeString(text, textPositions)

            val mapping = arrayOfNulls<TextPosition>(text.length)
            var cursor = 0

            for (position in textPositions) {
                val glyph = position.unicode ?: continue
                if (glyph.isEmpty()) continue

                var found = text.indexOf(glyph, startIndex = cursor)
                if (found < 0) {
                    found = text.indexOf(glyph)
                }

                if (found >= 0) {
                    for (offset in glyph.indices) {
                        val target = found + offset
                        if (target in mapping.indices) {
                            mapping[target] = position
                        }
                    }
                    cursor = found + glyph.length
                }
            }

            for (index in text.indices) {
                positionsByCharacter += mapping[index]
                lineByCharacter += lineNumber
            }

        }

        override fun writeWordSeparator() {
            super.writeWordSeparator()
            positionsByCharacter += null
            lineByCharacter += lineNumber
        }

        override fun writeLineSeparator() {
            super.writeLineSeparator()
            positionsByCharacter += null
            lineByCharacter += lineNumber
            lineNumber++
        }

        fun rectanglesForMatch(start: Int, length: Int): List<SearchHighlightRect> {
            if (length <= 0 || start < 0 || start + length > positionsByCharacter.size) {
                return emptyList()
            }

            val positionsByLine = linkedMapOf<Int, MutableList<TextPosition>>()

            for (index in start until (start + length)) {
                val position = positionsByCharacter[index] ?: continue
                val line = lineByCharacter[index]
                val linePositions = positionsByLine.getOrPut(line) { mutableListOf() }

                if (linePositions.none { it === position }) {
                    linePositions += position
                }
            }

            return positionsByLine.values.mapNotNull { linePositions ->
                if (linePositions.isEmpty()) return@mapNotNull null

                val left = linePositions.minOf { it.xDirAdj }
                val top = linePositions.minOf { it.yDirAdj }
                val right = linePositions.maxOf { it.xDirAdj + it.widthDirAdj }
                val bottom = linePositions.maxOf { it.yDirAdj + it.heightDir }

                val first = linePositions.first()
                val rotated = first.rotation == 90 || first.rotation == 270
                val pageWidth = if (rotated) first.pageHeight else first.pageWidth
                val pageHeight = if (rotated) first.pageWidth else first.pageHeight

                if (pageWidth <= 0f || pageHeight <= 0f || right <= left || bottom <= top) {
                    return@mapNotNull null
                }

                SearchHighlightRect(
                    left = (left / pageWidth).coerceIn(0f, 1f),
                    top = (top / pageHeight).coerceIn(0f, 1f),
                    right = (right / pageWidth).coerceIn(0f, 1f),
                    bottom = (bottom / pageHeight).coerceIn(0f, 1f)
                )
            }
        }
    }
}
