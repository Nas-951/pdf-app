package com.example.pdfapp

/** Détection des glyphes traversés par le trajet normalisé de la gomme. */
object PdfTextEraserGeometry {

    data class NormalizedPoint(val x: Float, val y: Float)

    /** Un passage de gomme texte sur une page, en coordonnées normalisées. */
    data class ErasePath(
        val pageIndex: Int,
        val points: List<NormalizedPoint>,
        val radiusX: Float,
        val radiusY: Float,
        /** Cible explicitement tous les glyphes de la page (page entière/document entier). */
        val fullPage: Boolean = false
    )

    /** Rectangle de sélection renvoyé en coordonnées PDFium (espace utilisateur PDF). */
    data class EraseRect(
        val pageIndex: Int,
        val left: Float,
        val bottom: Float,
        val right: Float,
        val top: Float
    )

    internal data class NormalizedRect(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float
    )

    internal fun findIntersectedGlyphsByRects(
        operator: PdfTextOperatorTrace.TextOperator,
        normalizedRects: List<NormalizedRect>
    ): Set<Int> {
        if (normalizedRects.isEmpty()) return emptySet()
        return operator.glyphs.mapIndexedNotNull { index, glyph ->
            if (!glyph.x.isFinite() || !glyph.y.isFinite() ||
                !glyph.width.isFinite() || !glyph.height.isFinite() ||
                !glyph.pageWidth.isFinite() || !glyph.pageHeight.isFinite() ||
                glyph.width <= 0f || glyph.height <= 0f ||
                glyph.pageWidth <= 0f || glyph.pageHeight <= 0f
            ) return@mapIndexedNotNull null
            val left = glyph.x / glyph.pageWidth
            val top = glyph.y / glyph.pageHeight
            val right = (glyph.x + glyph.width) / glyph.pageWidth
            val bottom = (glyph.y + glyph.height) / glyph.pageHeight
            if (normalizedRects.any { rect ->
                right > rect.left && left < rect.right && bottom > rect.top && top < rect.bottom
            }) index else null
        }.toSet()
    }

    internal fun findIntersectedGlyphs(
        operator: PdfTextOperatorTrace.TextOperator,
        path: List<NormalizedPoint>,
        radiusX: Float,
        radiusY: Float
    ): Set<Int> {
        if (path.isEmpty() || path.any { !it.x.isFinite() || !it.y.isFinite() || it.x !in 0f..1f || it.y !in 0f..1f } ||
            !radiusX.isFinite() || !radiusY.isFinite() || radiusX < 0f || radiusY < 0f
        ) return emptySet()

        return operator.glyphs.mapIndexedNotNull { index, glyph ->
            if (!glyph.x.isFinite() || !glyph.y.isFinite() ||
                !glyph.width.isFinite() || !glyph.height.isFinite() ||
                !glyph.pageWidth.isFinite() || !glyph.pageHeight.isFinite() ||
                glyph.pageWidth <= 0f || glyph.pageHeight <= 0f ||
                glyph.width <= 0f || glyph.height <= 0f
            ) return@mapIndexedNotNull null

            val left = (glyph.x / glyph.pageWidth - radiusX).coerceAtLeast(0f)
            val top = (glyph.y / glyph.pageHeight - radiusY).coerceAtLeast(0f)
            val right = ( (glyph.x + glyph.width) / glyph.pageWidth + radiusX).coerceAtMost(1f)
            val bottom = ( (glyph.y + glyph.height) / glyph.pageHeight + radiusY).coerceAtMost(1f)
            if (right <= left || bottom <= top) return@mapIndexedNotNull null

            val touched = if (path.size == 1) {
                pointInside(path.first(), left, top, right, bottom)
            } else {
                path.zipWithNext().any { (a, b) -> segmentIntersectsRect(a, b, left, top, right, bottom) }
            }
            if (touched) index else null
        }.toSet()
    }

    private fun pointInside(p: NormalizedPoint, l: Float, t: Float, r: Float, b: Float): Boolean =
        p.x in l..r && p.y in t..b

    /** Liang-Barsky : intersection segment/rectangle, sans allocation graphique. */
    private fun segmentIntersectsRect(
        a: NormalizedPoint,
        b: NormalizedPoint,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float
    ): Boolean {
        val dx = b.x - a.x
        val dy = b.y - a.y
        var t0 = 0f
        var t1 = 1f
        val p = floatArrayOf(-dx, dx, -dy, dy)
        val q = floatArrayOf(a.x - left, right - a.x, a.y - top, bottom - a.y)
        for (i in 0..3) {
            if (p[i] == 0f) {
                if (q[i] < 0f) return false
            } else {
                val ratio = q[i] / p[i]
                if (p[i] < 0f) t0 = maxOf(t0, ratio) else t1 = minOf(t1, ratio)
                if (t0 > t1) return false
            }
        }
        return true
    }
}
