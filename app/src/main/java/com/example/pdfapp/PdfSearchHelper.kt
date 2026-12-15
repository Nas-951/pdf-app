package com.example.pdfapp

import android.content.Context
import android.graphics.RectF
import android.graphics.Color
import android.net.Uri
import java.io.File
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDColor
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationTextMarkup
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationMarkup
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSNumber
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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

    /**
     * Crée une copie de travail destinée uniquement à l'affichage dans PDFView.
     * Seules les annotations Ink identifiées comme appartenant à NAS PDF PRO
     * (y compris les deux anciennes étiquettes historiques) sont retirées.
     * Le PDF source n'est jamais modifié.
     */
    suspend fun createDisplayCopyWithoutNasInk(uri: Uri): File? =
        withContext(Dispatchers.IO) {
            var output: File? = null
            try {
                val input = context.contentResolver.openInputStream(uri)
                    ?: return@withContext null
                input.use { stream ->
                    PDDocument.load(stream).use { document ->
                        for (page in document.pages) {
                            val annotations = page.annotations
                            val nasInk = annotations.filter { annotation ->
                                if (annotation.cosObject.getNameAsString(COSName.SUBTYPE) != "Ink") {
                                    false
                                } else {
                                    val dictionary = annotation.cosObject
                                    val owner = dictionary.getString(COSName.getPDFName("NasOwner"))
                                    val contents = (annotation as? PDAnnotationMarkup)?.contents.orEmpty()
                                    owner == "NAS_PDF_PRO" ||
                                        contents == "Dessin Nas PDF" ||
                                        contents == "Dessin Nas PDF - Aérographe"
                                }
                            }
                            // Remove only the exact NAS-owned annotation objects.
                            annotations.removeAll(nasInk.toSet())
                        }
                        output = File(context.cacheDir, "nas_pdf_display_${System.nanoTime()}.pdf")
                        document.save(output!!)
                    }
                }
                output?.takeIf { it.exists() && it.length() > 5L }
            } catch (_: Exception) {
                output?.delete()
                null
            }
        }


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
     * Ajoute les annotations à partir des rectangles exacts fournis par le lecteur.
     * Les clés de la map sont les index des pages du document PDF d'origine.
     * Les rectangles sont en coordonnées PDFium (espace utilisateur PDF), et non
     * en coordonnées écran ou en proportions relatives.
     */
    fun addPermanentHighlights(
        document: PDDocument,
        selectedText: String,
        selectedRects: Map<Int, List<RectF>>
    ): Int {
        val contents = selectedText.trim()
        require(contents.isNotBlank()) { "Aucun texte n'a été sélectionné." }
        require(selectedRects.isNotEmpty()) {
            "La sélection a été reçue, mais le lecteur n'a fourni aucun rectangle de surlignage."
        }

        var annotationCount = 0

        for ((pageIndex, rectangles) in selectedRects.toSortedMap()) {
            require(pageIndex in 0 until document.numberOfPages) {
                "La sélection référence une page PDF invalide (${pageIndex + 1})."
            }
            if (rectangles.isEmpty()) continue

            val page = document.getPage(pageIndex)
            require(page.rotation % 360 == 0) {
                "Le PDF contient une page tournée (page ${pageIndex + 1}). Pour éviter un surlignage mal placé, cette copie n'a pas été créée."
            }
            for (rect in rectangles) {
                // PDFium renvoie les coordonnées PDF avec l'axe Y orienté vers le haut:
                // top est donc supérieur à bottom, contrairement à un RectF écran.
                val left = minOf(rect.left, rect.right)
                val right = maxOf(rect.left, rect.right)
                val top = maxOf(rect.top, rect.bottom)
                val bottom = minOf(rect.top, rect.bottom)

                if (!left.isFinite() || !right.isFinite() ||
                    !top.isFinite() || !bottom.isFinite() ||
                    right <= left || top <= bottom
                ) {
                    continue
                }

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
                annotation.contents = contents
                page.annotations.add(annotation)
                annotationCount++
            }
        }

        check(annotationCount > 0) {
            "La sélection a été transmise, mais aucun rectangle valide n'a permis de créer le surlignage."
        }
        return annotationCount
    }

    /**
     * Retourne les pages dont la rotation PDF n'est pas nulle.
     * null signifie que les métadonnées n'ont pas pu être lues : dans ce cas,
     * le lecteur doit refuser le dessin plutôt que risquer un mauvais placement.
     */
    suspend fun loadRotatedPageIndices(uri: Uri): Set<Int>? =
        withContext(Dispatchers.IO) {
            try {
                val input = context.contentResolver.openInputStream(uri)
                    ?: return@withContext null
                input.use { stream ->
                    PDDocument.load(stream).use { document ->
                        (0 until document.numberOfPages).filterTo(mutableSetOf()) { index ->
                            document.getPage(index).rotation % 360 != 0
                        }
                    }
                }
            } catch (_: Exception) {
                null
            }
        }

    /** Compte les annotations NAS dans le PDF source pour valider le chargement graphique. */
    suspend fun countNasOwnedInkAnnotations(uri: Uri): Int? =
        withContext(Dispatchers.IO) {
            try {
                val input = context.contentResolver.openInputStream(uri) ?: return@withContext null
                input.use { stream ->
                    PDDocument.load(stream).use { document ->
                        document.pages.sumOf { page -> page.annotations.count { isNasOwnedInk(it) } }
                    }
                }
            } catch (_: Exception) {
                null
            }
        }

    /**
     * Recharge les dessins permanents depuis les annotations Ink du PDF.
     * Les points sont reconvertis en proportions de page (origine en haut à gauche).
     */
    suspend fun loadPermanentInkStrokes(uri: Uri): List<NormalizedInkStroke> =
        withContext(Dispatchers.IO) {
            val loaded = mutableListOf<NormalizedInkStroke>()
            try {
                val input = context.contentResolver.openInputStream(uri)
                    ?: return@withContext emptyList()
                input.use { stream ->
                    PDDocument.load(stream).use { document ->
                        for (pageIndex in 0 until document.numberOfPages) {
                            val page = document.getPage(pageIndex)
                            val rotation = ((page.rotation % 360) + 360) % 360
                            // Le chargement sait convertir les quatre rotations PDF usuelles.
                            // Les rotations atypiques sont ignorées plutôt que mal affichées.
                            if (rotation !in setOf(0, 90, 180, 270)) continue
                            val crop = page.cropBox
                            val width = crop.width
                            val height = crop.height
                            if (width <= 0f || height <= 0f) continue
                            for ((annotationIndex, annotation) in page.annotations.withIndex()) {
                                if (annotation.cosObject.getNameAsString(COSName.SUBTYPE) != "Ink") continue
                                val markup = annotation as? PDAnnotationMarkup ?: continue
                                // Les fichiers historiques n'avaient pas NasOwner : leurs
                                // anciennes étiquettes Contents servent de compatibilité.
                                val dictionary = markup.cosObject
                                val owner = dictionary.getString(COSName.getPDFName("NasOwner"))
                                val contents = markup.contents.orEmpty()
                                val isNasInk = owner == "NAS_PDF_PRO" ||
                                    contents == "Dessin Nas PDF" ||
                                    contents == "Dessin Nas PDF - Aérographe"
                                if (!isNasInk) continue
                                val annotationId = dictionary.getString(COSName.getPDFName("NasId"))
                                    ?: dictionary.getString(COSName.getPDFName("NM"))
                                    ?: "legacy-page-${pageIndex + 1}-annotation-$annotationIndex"
                                val toolType = dictionary.getNameAsString(COSName.getPDFName("NasTool"))
                                    ?: if (contents.endsWith("Aérographe")) "AIRBRUSH" else "PENCIL"
                                val airbrushSize = (dictionary.getDictionaryObject(COSName.getPDFName("NasAirbrushSize")) as? COSNumber)
                                    ?.floatValue()?.takeIf { it.isFinite() } ?: 0.025f
                                val airbrushIntensity = (dictionary.getDictionaryObject(COSName.getPDFName("NasAirbrushIntensity")) as? COSNumber)
                                    ?.floatValue()?.takeIf { it.isFinite() }?.coerceIn(0.1f, 1f) ?: 0.55f
                                val inkPaths = markup.inkList ?: continue
                                for ((pathIndex, path) in inkPaths.withIndex()) {
                                    if (path.size < 2) continue
                                    val points = mutableListOf<Pair<Float, Float>>()
                                    var i = 0
                                    while (i + 1 < path.size) {
                                        // Coordonnées normalisées dans la page PDF non tournée,
                                        // origine en haut à gauche.
                                        val pdfX = (path[i] - crop.lowerLeftX) / width
                                        val pdfY = (crop.upperRightY - path[i + 1]) / height
                                        // Conversion vers l'orientation effectivement affichée
                                        // par PDFView (rotation PDF dans le sens horaire).
                                        val displayed = when (rotation) {
                                            0 -> pdfX to pdfY
                                            90 -> (1f - pdfY) to pdfX
                                            180 -> (1f - pdfX) to (1f - pdfY)
                                            270 -> pdfY to (1f - pdfX)
                                            else -> continue
                                        }
                                        val x = displayed.first
                                        val y = displayed.second
                                        if (x.isFinite() && y.isFinite() && x in 0f..1f && y in 0f..1f) {
                                            points += x to y
                                        }
                                        i += 2
                                    }
                                    if (points.isNotEmpty()) {
                                        val color = readInkColor(markup.cosObject)
                                        val opacityValue = (markup.cosObject.getDictionaryObject(COSName.getPDFName("CA")) as? COSNumber)
                                            ?.floatValue()?.coerceIn(0f, 1f) ?: 1f
                                        val styledColor = Color.argb(
                                            (Color.alpha(color) * opacityValue).toInt().coerceIn(0, 255),
                                            Color.red(color), Color.green(color), Color.blue(color)
                                        )
                                        val borderWidth = readInkBorderWidth(markup.cosObject)
                                        val displayedPageWidth = if (rotation == 90 || rotation == 270) height else width
                                        loaded += NormalizedInkStroke(
                                            pageIndex,
                                            points,
                                            styledColor,
                                            (borderWidth / displayedPageWidth).coerceIn(0f, 0.05f),
                                            toolType,
                                            airbrushSize,
                                            airbrushIntensity,
                                            annotationId,
                                            pathIndex
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            } catch (_: Exception) {
                // Un PDF dont les annotations ne sont pas lisibles reste ouvrable.
            }
            loaded
        }

    /** Lit la couleur standard /C d'une annotation Ink (gris, RGB ou CMYK). */
    private fun readInkColor(dictionary: COSDictionary): Int {
        // PDF default for an annotation without /C is black.
        val components = dictionary.getDictionaryObject(COSName.getPDFName("C")) as? COSArray
            ?: return Color.BLACK
        // Do not compact malformed arrays: that could shift RGB/CMYK components.
        val values = (0 until components.size()).map { index ->
            val number = components.getObject(index) as? COSNumber ?: return Color.BLACK
            val value = number.floatValue()
            if (!value.isFinite()) return Color.BLACK
            value.coerceIn(0f, 1f)
        }
        return when (values.size) {
            1 -> {
                val gray = (values[0] * 255f).toInt()
                Color.rgb(gray, gray, gray)
            }
            3 -> Color.rgb(
                (values[0] * 255f).toInt(),
                (values[1] * 255f).toInt(),
                (values[2] * 255f).toInt()
            )
            4 -> {
                val c = values[0]; val m = values[1]; val y = values[2]; val k = values[3]
                Color.rgb(
                    ((1f - c) * (1f - k) * 255f).toInt(),
                    ((1f - m) * (1f - k) * 255f).toInt(),
                    ((1f - y) * (1f - k) * 255f).toInt()
                )
            }
            else -> Color.BLACK
        }
    }

    /** Lit /BS /W, puis l'ancien tableau /Border, avec la largeur PDF standard en repli. */
    private fun readInkBorderWidth(dictionary: COSDictionary): Float {
        val borderStyle = dictionary.getDictionaryObject(COSName.getPDFName("BS")) as? COSDictionary
        val styleWidth = (borderStyle?.getDictionaryObject(COSName.getPDFName("W")) as? COSNumber)
            ?.floatValue()
        if (styleWidth != null && styleWidth.isFinite() && styleWidth > 0f) return styleWidth
        val border = dictionary.getDictionaryObject(COSName.getPDFName("Border")) as? COSArray
        val legacyWidth = (border?.takeIf { it.size() >= 3 }?.getObject(2) as? COSNumber)
            ?.floatValue()
        return legacyWidth?.takeIf { it.isFinite() && it > 0f } ?: 1f
    }

    /** Identifie exclusivement les annotations Ink appartenant à NAS PDF PRO. */
    fun isNasOwnedInk(annotation: com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotation): Boolean {
        if (annotation.cosObject.getNameAsString(COSName.SUBTYPE) != "Ink") return false
        val owner = annotation.cosObject.getString(COSName.getPDFName("NasOwner"))
        val contents = (annotation as? PDAnnotationMarkup)?.contents.orEmpty()
        return owner == "NAS_PDF_PRO" ||
            contents == "Dessin Nas PDF" ||
            contents == "Dessin Nas PDF - Aérographe"
    }

    /** Supprime uniquement les Ink NAS identifiés, sans toucher aux Ink étrangers. */
    fun removeNasOwnedInkAnnotations(document: PDDocument): Int {
        var removed = 0
        for (pageIndex in 0 until document.numberOfPages) {
            val annotations = document.getPage(pageIndex).annotations
            val owned = annotations.filter { isNasOwnedInk(it) }
            if (owned.isNotEmpty()) {
                annotations.removeAll(owned.toSet())
                removed += owned.size
            }
        }
        return removed
    }

    fun countNasOwnedInkAnnotations(document: PDDocument): Int {
        var count = 0
        for (pageIndex in 0 until document.numberOfPages) {
            count += document.getPage(pageIndex).annotations.count { isNasOwnedInk(it) }
        }
        return count
    }

    fun countForeignInkAnnotations(document: PDDocument): Int {
        var count = 0
        for (pageIndex in 0 until document.numberOfPages) {
            count += document.getPage(pageIndex).annotations.count {
                it.cosObject.getNameAsString(COSName.SUBTYPE) == "Ink" && !isNasOwnedInk(it)
            }
        }
        return count
    }

    /** Ajoute des tracés libres comme annotations PDF Ink avec une apparence explicite. */
    fun addPermanentInkStrokes(
        document: PDDocument,
        strokes: List<NormalizedInkStroke>
    ): Int = PdfInkAnnotationWriter.addInkStrokes(document, strokes)

    /** Compte les annotations PDF Ink, y compris après rechargement du document. */
    fun countPermanentInkStrokes(document: PDDocument): Int =
        PdfInkAnnotationWriter.countInkAnnotations(document)

    /** Vérifie que chaque dessin Ink possède un flux d'apparence PDF. */
    fun countPermanentInkStrokesWithAppearance(document: PDDocument): Int =
        PdfInkAnnotationWriter.countInkAnnotationsWithAppearance(document)

    /** Compte uniquement les annotations PDF standard de type surlignage. */
    fun countPermanentHighlights(document: PDDocument): Int {
        var count = 0
        for (pageIndex in 0 until document.numberOfPages) {
            for (annotation in document.getPage(pageIndex).annotations) {
                if (annotation is PDAnnotationTextMarkup &&
                    annotation.subtype == PDAnnotationTextMarkup.SUB_TYPE_HIGHLIGHT
                ) {
                    count++
                }
            }
        }
        return count
    }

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
