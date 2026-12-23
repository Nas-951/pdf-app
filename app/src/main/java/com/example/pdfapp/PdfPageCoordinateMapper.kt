package com.example.pdfapp

import android.graphics.Matrix
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.sqrt

/**
 * Converts PDFView-local screen coordinates into normalized coordinates
 * (0..1) inside the corresponding rendered page.
 *
 * The forward matrix is captured from the Canvas inside onDrawAll, after
 * PDFView has applied its scroll and per-page translations.
 */

/** A completed or in-progress freehand path in normalized page coordinates. */
data class NormalizedInkStroke(
    val pageIndex: Int,
    val points: List<Pair<Float, Float>>,
    /** RGB/ARGB color read from the annotation; new Nas PDF strokes remain red. */
    val color: Int = android.graphics.Color.RED,
    /** Stroke width as a fraction of the displayed page width; zero uses the live-drawing default. */
    val widthFraction: Float = 0f,
    /** PENCIL or AIRBRUSH. Defaults preserve compatibility with existing saved strokes. */
    val toolType: String = "PENCIL",
    /** Airbrush diameter as a fraction of page width. */
    val airbrushSizeFraction: Float = 0.025f,
    /** Airbrush particle density/opacity control in the 0..1 range. */
    val airbrushIntensity: Float = 0.55f,
    /** Identifies the source PDF annotation and path for safe editing. */
    val sourceAnnotationId: String? = null,
    val sourcePathIndex: Int? = null
)

class PdfPageCoordinateMapper {

    data class PageTransform internal constructor(
        val pageWidth: Float,
        val pageHeight: Float,
        val screenToPage: Matrix,
        val generation: Long
    )

    data class PagePoint(
        val pageIndex: Int,
        val x: Float,
        val y: Float
    )

    private val transforms = ConcurrentHashMap<Int, PageTransform>()
    // Chaque transformation reçoit un numéro croissant : les anciennes pages
    // encore en mémoire ne doivent jamais prendre le dessus sur une page
    // qui vient d'être redessinée à l'écran.
    private val transformGeneration = AtomicLong(0L)

    /** Store the inverse of the Canvas matrix for a rendered page. */
    fun recordPageTransform(
        pageIndex: Int,
        pageWidth: Float,
        pageHeight: Float,
        pageToScreen: Matrix
    ) {
        if (pageIndex < 0 || pageWidth <= 0f || pageHeight <= 0f ||
            !pageWidth.isFinite() || !pageHeight.isFinite()) {
            return
        }

        val inverse = Matrix()
        if (!pageToScreen.invert(inverse)) {
            transforms.remove(pageIndex)
            return
        }

        transforms[pageIndex] = PageTransform(
            pageWidth,
            pageHeight,
            inverse,
            transformGeneration.incrementAndGet()
        )
    }

    /**
     * Map a point expressed in PDFView's local pixel coordinates to a page.
     * Returns null if no rendered page contains the point.
     */
    fun mapViewPoint(viewX: Float, viewY: Float): PagePoint? {
        if (!viewX.isFinite() || !viewY.isFinite()) return null

        // Plusieurs pages peuvent rester en mémoire après un défilement.
        // On ne retient que les transformations qui contiennent réellement
        // le doigt, puis la plus récemment dessinée : une ancienne position
        // de page ne peut ainsi pas détourner le trait vers une autre page.
        var bestPoint: PagePoint? = null
        var bestGeneration = Long.MIN_VALUE
        for ((pageIndex, transform) in transforms) {
            val point = floatArrayOf(viewX, viewY)
            transform.screenToPage.mapPoints(point)
            val pageX = point[0]
            val pageY = point[1]
            if (pageX >= 0f && pageY >= 0f &&
                pageX <= transform.pageWidth && pageY <= transform.pageHeight &&
                transform.generation > bestGeneration) {
                bestGeneration = transform.generation
                bestPoint = PagePoint(
                    pageIndex = pageIndex,
                    x = (pageX / transform.pageWidth).coerceIn(0f, 1f),
                    y = (pageY / transform.pageHeight).coerceIn(0f, 1f)
                )
            }
        }
        return bestPoint
    }

    /**
     * Converts a radius measured in PDFView screen pixels (dp * density) into
     * the page-coordinate pixel units used by the eraser geometry. The inverse
     * Canvas matrix includes the current zoom, so the eraser keeps the same
     * physical size on screen at every zoom level.
     */
    fun mapViewRadiusToPagePixels(
        pageIndex: Int,
        viewX: Float,
        viewY: Float,
        screenRadiusPx: Float
    ): Float? {
        val transform = transforms[pageIndex] ?: return null
        if (!viewX.isFinite() || !viewY.isFinite() ||
            !screenRadiusPx.isFinite() || screenRadiusPx <= 0f) return null

        // Use only the linear part of the inverse matrix. Mapping (x + radius)
        // and subtracting the mapped centre loses Float precision when a page is
        // heavily zoomed and its translation terms become very large. That loss
        // can collapse the eraser radius to zero at maximum zoom.
        val values = FloatArray(9)
        transform.screenToPage.getValues(values)
        val scaleX = values[Matrix.MSCALE_X]
        val skewX = values[Matrix.MSKEW_X]
        val skewY = values[Matrix.MSKEW_Y]
        val scaleY = values[Matrix.MSCALE_Y]
        // Largest singular value of the 2x2 linear part. For normal PDF zoom
        // (uniform scale + rotation) this is simply the inverse zoom factor;
        // it also remains safe if the renderer introduces a slight skew.
        val sumSquares = scaleX * scaleX + skewX * skewX + skewY * skewY + scaleY * scaleY
        val determinant = scaleX * scaleY - skewX * skewY
        val discriminant = (sumSquares * sumSquares - 4f * determinant * determinant).coerceAtLeast(0f)
        val maxLinearScale = sqrt((sumSquares + sqrt(discriminant)) / 2f)
        val radius = screenRadiusPx * maxLinearScale
        return radius.takeIf { it.isFinite() && it > 0f }
    }

    /** Rendered dimensions in pixels for a page whose transform is currently known. */
    fun renderedPageWidth(pageIndex: Int): Float? = transforms[pageIndex]?.pageWidth
    fun renderedPageHeight(pageIndex: Int): Float? = transforms[pageIndex]?.pageHeight

    fun clear() {
        transforms.clear()
    }
}
