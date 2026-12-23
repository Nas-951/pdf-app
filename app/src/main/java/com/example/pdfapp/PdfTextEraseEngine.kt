package com.example.pdfapp

import com.tom_roush.pdfbox.pdmodel.PDDocument

/** Moteur conservateur de suppression réelle des glyphes texte d'une page. */
internal object PdfTextEraseEngine {

    /**
     * Supprime en une seule opération tous les glyphes traversés par plusieurs
     * passages de gomme. Toutes les cibles sont planifiées avant la première
     * réécriture ; une cible non prise en charge annule donc la copie entière.
     */
    fun erasePaths(
        document: PDDocument,
        paths: List<PdfTextEraserGeometry.ErasePath>,
        selectionRects: List<PdfTextEraserGeometry.EraseRect> = emptyList()
    ): Int {
        require(paths.isNotEmpty() || selectionRects.isNotEmpty()) {
            "Aucun passage de gomme ni rectangle de sélection n'a été fourni."
        }
        require(paths.all { it.pageIndex in 0 until document.numberOfPages && it.points.isNotEmpty() }) {
            "Un passage de gomme cible une page invalide ou ne contient aucun point."
        }
        require(paths.all { it.radiusX.isFinite() && it.radiusY.isFinite() && it.radiusX > 0f && it.radiusY > 0f }) {
            "La taille d'un passage de gomme est invalide."
        }
        require(selectionRects.all {
            it.pageIndex in 0 until document.numberOfPages &&
                it.left.isFinite() && it.bottom.isFinite() && it.right.isFinite() && it.top.isFinite() &&
                it.right > it.left && it.top > it.bottom
        }) {
            "Un rectangle de sélection native est invalide ou cible une page inexistante."
        }

        data class PlannedOperator(
            val pageIndex: Int,
            val operatorIndex: Int,
            val plan: PdfTextRewritePlanner.Plan,
            val glyphCount: Int
        )

        val planned = mutableListOf<PlannedOperator>()
        val pathsByPage = paths.groupBy { it.pageIndex }
        val rectsByPage = selectionRects.groupBy { it.pageIndex }
        val targetPages = (pathsByPage.keys + rectsByPage.keys).distinct().sorted()
        for (pageIndex in targetPages) {
            val pagePaths = pathsByPage[pageIndex].orEmpty()
            val pageRects = rectsByPage[pageIndex].orEmpty()
            val page = document.getPage(pageIndex)
            check(page.rotation == 0) {
                "Les pages PDF tournées ne sont pas encore prises en charge."
            }
            val mediaBox = page.mediaBox
            val cropBox = page.cropBox
            check(
                cropBox.lowerLeftX >= mediaBox.lowerLeftX - 0.01f &&
                    cropBox.lowerLeftY >= mediaBox.lowerLeftY - 0.01f &&
                    cropBox.upperRightX <= mediaBox.upperRightX + 0.01f &&
                    cropBox.upperRightY <= mediaBox.upperRightY + 0.01f
            ) {
                "La zone de recadrage de cette page sort de son format PDF. La gomme texte refuse cette géométrie."
            }
            // Le traceur refuse les Form XObjects qui contiennent réellement du texte,
            // mais ne bloque pas une page uniquement parce qu'elle contient une image
            // ou un formulaire purement graphique.
            val traced = PdfTextOperatorTrace.tracePage(document, pageIndex)
            for (operator in traced) {
                if (operator.glyphs.isEmpty()) continue
                val hitGlyphs = linkedSetOf<Int>()
                for (path in pagePaths) {
                    hitGlyphs += PdfTextEraserGeometry.findIntersectedGlyphs(
                        operator, path.points, path.radiusX, path.radiusY
                    )
                }
                if (pageRects.isNotEmpty()) {
                    val firstGlyph = operator.glyphs.first()
                    val pageWidth = firstGlyph.pageWidth
                    val pageHeight = firstGlyph.pageHeight
                    if (pageWidth.isFinite() && pageHeight.isFinite() && pageWidth > 0f && pageHeight > 0f) {
                        val normalizedRects = pageRects.map { rect ->
                            PdfTextEraserGeometry.NormalizedRect(
                                left = (rect.left / pageWidth).coerceIn(0f, 1f),
                                top = (1f - rect.top / pageHeight).coerceIn(0f, 1f),
                                right = (rect.right / pageWidth).coerceIn(0f, 1f),
                                bottom = (1f - rect.bottom / pageHeight).coerceIn(0f, 1f)
                            )
                        }
                        hitGlyphs += PdfTextEraserGeometry.findIntersectedGlyphsByRects(operator, normalizedRects)
                    }
                }
                if (hitGlyphs.isEmpty()) continue
                val plan = PdfTextRewritePlanner.plan(operator, hitGlyphs)
                    ?: throw IllegalStateException(
                        "Un caractère touché utilise une structure de texte non prise en charge. Aucune suppression n'a été appliquée."
                    )
                planned += PlannedOperator(pageIndex, operator.operatorIndex, plan, plan.removedGlyphCount)
            }
        }

        if (planned.isEmpty()) return 0
        // Les indices sont stables à l'intérieur d'une page car chaque opérateur
        // est remplacé par un seul opérateur TJ. On traite chaque page à rebours.
        var removed = 0
        for ((pageIndex, pagePlans) in planned.groupBy { it.pageIndex }) {
            val page = document.getPage(pageIndex)
            for (entry in pagePlans.sortedByDescending { it.operatorIndex }) {
                check(PdfTextContentRewriter.rewriteOperator(
                    document, page, entry.operatorIndex, entry.plan
                )) {
                    "Cette page contient une structure PDF non prise en charge. Aucune copie modifiée ne sera conservée."
                }
                removed += entry.glyphCount
            }
        }
        return removed
    }

    /** Compatibilité interne pour les appels unitaires et tests géométriques. */
    fun erasePath(
        document: PDDocument,
        pageIndex: Int,
        path: List<PdfTextEraserGeometry.NormalizedPoint>,
        radiusX: Float,
        radiusY: Float
    ): Int = erasePaths(document, listOf(
        PdfTextEraserGeometry.ErasePath(pageIndex, path, radiusX, radiusY)
    ))
}
