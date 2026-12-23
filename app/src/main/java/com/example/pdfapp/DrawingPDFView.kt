package com.example.pdfapp

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import android.widget.Toast
import com.infomaniak.lib.pdfview.PDFView

/**
 * PDFView that captures touch gestures only while freehand drawing is active.
 * Strokes are currently kept in memory and rendered through onDrawAll.
 */
class DrawingPDFView(
    context: Context,
    private val coordinateMapper: PdfPageCoordinateMapper
) : PDFView(context, null) {

    private data class Stroke(
        val pageIndex: Int,
        val color: Int,
        val widthFraction: Float,
        val points: MutableList<Pair<Float, Float>>,
        val toolType: String = "PENCIL",
        val airbrushSizeFraction: Float = 0.025f,
        val airbrushIntensity: Float = 0.55f
    )

    private val strokeLock = Any()
    private val strokes = mutableListOf<Stroke>()
    private var permanentStrokes: List<NormalizedInkStroke> = emptyList()
    private var activeStroke: Stroke? = null
    private var ignoreMultiTouchGesture = false
    /** True after a second pointer joins: the complete gesture is delegated to PDFView. */
    private var forwardingMultiTouchGesture = false
    private var firstPointerDownX = 0f
    private var firstPointerDownY = 0f
    private var firstPointerDownTime = 0L
    private var drawingEnabled = false
    private var drawingColor: Int = android.graphics.Color.RED
    private var drawingStrokeWidthDp: Float = 2.5f
    private var drawingToolType: String = "PENCIL"
    private var airbrushSizeDp: Float = 24f
    private var airbrushIntensity: Float = 0.55f
    private var pipetteEnabled = false
    private var pipetteGestureActive = false
    private var onPipetteColorPicked: ((Int) -> Unit)? = null
    private var rotatedPageIndices: Set<Int>? = null
    private var eraserMode: String = "NONE"
    private var partialEraserSizeDp: Float = 18f
    private var wholeEraserSizeDp: Float = 18f
    private var activeEraserPage: Int? = null
    private val activeEraserPath = mutableListOf<Pair<Float, Float>>()
    // Radius is captured at ACTION_DOWN in page-pixel coordinates and kept
    // for the whole gesture, so a changing/stale view matrix cannot resize it.
    private var activeEraserRadiusPx: Float? = null
    private var activeEraserCursorPoint: Pair<Float, Float>? = null
    private var hasEraserChanges = false
    private var textEraserEnabled = false
    private var textEraserSizeDp = 18f
    private var onTextErasePath: ((Int, List<PdfTextEraserGeometry.NormalizedPoint>, Float, Float) -> Unit)? = null
    private var activeTextErasePage: Int? = null
    private val activeTextErasePath = mutableListOf<PdfTextEraserGeometry.NormalizedPoint>()
    private var activeTextEraseRadiusPx: Float? = null
    /** Passages en attente affichés en aperçu jusqu’à leur application ou annulation. */
    private var pendingTextErasePreviews: List<PdfTextEraserGeometry.ErasePath> = emptyList()

    /** null means orientation metadata could not be checked; drawing is refused safely. */
    fun setRotatedPageIndices(indices: Set<Int>?) {
        rotatedPageIndices = indices?.toSet()
    }

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.RED
        style = Paint.Style.STROKE
        strokeWidth = 3.5f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    /** Select a drawing-only eraser: NONE, PARTIAL or WHOLE. */
    fun setDrawingEraserMode(mode: String) {
        eraserMode = when (mode.uppercase()) {
            "PARTIAL" -> "PARTIAL"
            "WHOLE" -> "WHOLE"
            else -> "NONE"
        }
        synchronized(strokeLock) {
            activeEraserPage = null
            activeEraserPath.clear()
            activeEraserRadiusPx = null
            activeEraserCursorPoint = null
        }
        invalidate()
    }

    fun setPartialEraserSizeDp(sizeDp: Float) {
        if (sizeDp.isFinite()) partialEraserSizeDp = sizeDp.coerceIn(4f, 80f)
    }

    fun setWholeEraserSizeDp(sizeDp: Float) {
        if (sizeDp.isFinite()) wholeEraserSizeDp = sizeDp.coerceIn(4f, 80f)
    }

    /** Active un mode distinct de gomme du texte PDF original. */
    fun setTextEraserEnabled(
        enabled: Boolean,
        onErasePath: ((Int, List<PdfTextEraserGeometry.NormalizedPoint>, Float, Float) -> Unit)?
    ) {
        val changed = textEraserEnabled != enabled
        textEraserEnabled = enabled
        onTextErasePath = onErasePath
        if (enabled) setDrawingEraserMode("NONE")
        if (changed) synchronized(strokeLock) {
            activeTextErasePage = null
            activeTextErasePath.clear()
            activeTextEraseRadiusPx = null
        }
        invalidate()
    }

    fun setTextEraserSizeDp(sizeDp: Float) {
        if (sizeDp.isFinite()) textEraserSizeDp = sizeDp.coerceIn(4f, 80f)
    }

    /** Synchronise l’aperçu avec les passages réellement en attente de confirmation. */
    fun setTextErasePreviewPaths(paths: List<PdfTextEraserGeometry.ErasePath>) {
        synchronized(strokeLock) {
            pendingTextErasePreviews = paths.toList()
        }
        invalidate()
    }

    /** True when new strokes or eraser edits have not yet been saved. */
    fun hasUnsavedDrawingChanges(): Boolean = synchronized(strokeLock) {
        strokes.isNotEmpty() || hasEraserChanges || pendingTextErasePreviews.isNotEmpty()
    }

    /** Set the thickness in dp for strokes started after this call. */
    fun setDrawingStrokeWidthDp(widthDp: Float) {
        if (widthDp.isFinite()) drawingStrokeWidthDp = widthDp.coerceIn(1f, 30f)
    }

    /** Selects the drawing tool for strokes started after this call. */
    fun setDrawingToolType(toolType: String) {
        drawingToolType = if (toolType == "AIRBRUSH") "AIRBRUSH" else "PENCIL"
    }

    fun setAirbrushSizeDp(sizeDp: Float) {
        if (sizeDp.isFinite()) airbrushSizeDp = sizeDp.coerceIn(4f, 80f)
    }

    fun setAirbrushIntensity(intensity: Float) {
        if (intensity.isFinite()) airbrushIntensity = intensity.coerceIn(0.1f, 1f)
    }

    /** Change the color used by strokes started after this call. */
    fun setDrawingColor(color: Int) {
        if (drawingColor == color) return
        drawingColor = color
    }

    /** Configure one-shot color sampling from the currently rendered PDF view. */
    fun setPipetteEnabled(enabled: Boolean, onColorPicked: ((Int) -> Unit)?) {
        pipetteEnabled = enabled
        onPipetteColorPicked = onColorPicked
    }

    /** Sample the exact displayed pixel without allocating a full-page screenshot. */
    private fun sampleDisplayedColor(x: Float, y: Float): Int? {
        if (width <= 0 || height <= 0 || x < 0f || y < 0f || x >= width || y >= height) return null
        val pixel = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        return try {
            val canvas = Canvas(pixel)
            canvas.translate(-x, -y)
            // The one-pixel bitmap clips drawing to the sampled screen coordinate.
            draw(canvas)
            val sampled = pixel.getPixel(0, 0)
            val alpha = android.graphics.Color.alpha(sampled)
            if (alpha == 0) null else if (alpha == 255) {
                android.graphics.Color.rgb(
                    android.graphics.Color.red(sampled),
                    android.graphics.Color.green(sampled),
                    android.graphics.Color.blue(sampled)
                )
            } else {
                // The PDF page is displayed over the reader's light page background.
                val background = android.graphics.Color.WHITE
                val inverse = 255 - alpha
                android.graphics.Color.rgb(
                    (android.graphics.Color.red(sampled) * alpha + android.graphics.Color.red(background) * inverse) / 255,
                    (android.graphics.Color.green(sampled) * alpha + android.graphics.Color.green(background) * inverse) / 255,
                    (android.graphics.Color.blue(sampled) * alpha + android.graphics.Color.blue(background) * inverse) / 255
                )
            }
        } catch (_: RuntimeException) {
            null
        } finally {
            pixel.recycle()
        }
    }

    /** Enable or disable freehand mode without changing the normal reader behavior. */
    fun setDrawingEnabled(enabled: Boolean) {
        if (drawingEnabled == enabled) return
        drawingEnabled = enabled
        if (enabled) {
            setSwipeEnabled(false)
            enableTextSelection(false)
        } else {
            synchronized(strokeLock) {
                activeStroke?.let(strokes::remove)
                activeStroke = null
            }
            ignoreMultiTouchGesture = false
            forwardingMultiTouchGesture = false
            synchronized(strokeLock) {
                activeEraserPage = null
                activeEraserPath.clear()
            }
            setSwipeEnabled(true)
            enableTextSelection(true)
        }
        invalidate()
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        // A pipette gesture is a one-shot tap and never enters the drawing/zoom handlers.
        if (pipetteGestureActive) {
            if (event.actionMasked == MotionEvent.ACTION_UP ||
                event.actionMasked == MotionEvent.ACTION_CANCEL) {
                pipetteGestureActive = false
            }
            return true
        }
        if (pipetteEnabled && event.actionMasked == MotionEvent.ACTION_DOWN) {
            pipetteGestureActive = true
            pipetteEnabled = false
            val pagePoint = coordinateMapper.mapViewPoint(event.x, event.y)
            val sampledColor = if (pagePoint != null) sampleDisplayedColor(event.x, event.y) else null
            if (sampledColor != null) {
                drawingColor = sampledColor
                onPipetteColorPicked?.invoke(sampledColor)
                Toast.makeText(context, "Couleur prélevée", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, "Impossible de prélever cette couleur. Réessaie sur la page PDF.", Toast.LENGTH_SHORT).show()
            }
            return true
        }
        if (!drawingEnabled) return super.dispatchTouchEvent(event)

        // Once a second finger joins, let the library's own ScaleGestureDetector and
        // GestureDetector handle the whole multi-touch stream, including in text-eraser
        // mode. Do not resume a one-finger eraser stroke until the gesture has ended.
        if (forwardingMultiTouchGesture) {
            val handled = super.dispatchTouchEvent(event)
            if (event.actionMasked == MotionEvent.ACTION_UP ||
                event.actionMasked == MotionEvent.ACTION_CANCEL) {
                forwardingMultiTouchGesture = false
                ignoreMultiTouchGesture = false
            }
            return handled
        }

        if (textEraserEnabled) return dispatchTextEraserTouch(event)

        if (eraserMode != "NONE") {
            return dispatchEraserTouch(event)
        }

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                ignoreMultiTouchGesture = false
                firstPointerDownX = event.x
                firstPointerDownY = event.y
                firstPointerDownTime = event.downTime
                val pagePoint = coordinateMapper.mapViewPoint(event.x, event.y)
                val knownRotatedPages = rotatedPageIndices
                if (pagePoint != null && knownRotatedPages == null) {
                    Toast.makeText(
                        context,
                        "Orientation du PDF non vérifiée : dessin indisponible pour le moment.",
                        Toast.LENGTH_SHORT
                    ).show()
                } else if (pagePoint != null && pagePoint.pageIndex in knownRotatedPages.orEmpty()) {
                    Toast.makeText(
                        context,
                        "Cette page est tournée. Le dessin y est temporairement désactivé.",
                        Toast.LENGTH_SHORT
                    ).show()
                }
                synchronized(strokeLock) {
                    activeStroke = if (pagePoint != null && knownRotatedPages != null &&
                        pagePoint.pageIndex !in knownRotatedPages) {
                        val renderedPageWidth = coordinateMapper.renderedPageWidth(pagePoint.pageIndex)
                        val strokeWidthPx = drawingStrokeWidthDp * resources.displayMetrics.density
                        val widthFraction = if (renderedPageWidth != null && renderedPageWidth > 0f) {
                            (strokeWidthPx / renderedPageWidth).coerceIn(0.0001f, 0.05f)
                        } else 0f
                        val airbrushSizeFraction = if (renderedPageWidth != null && renderedPageWidth > 0f) {
                            (airbrushSizeDp * resources.displayMetrics.density / renderedPageWidth).coerceIn(0.002f, 0.15f)
                        } else 0.025f
                        Stroke(
                            pagePoint.pageIndex, drawingColor, widthFraction,
                            mutableListOf(pagePoint.x to pagePoint.y), drawingToolType,
                            airbrushSizeFraction, airbrushIntensity
                        ).also(strokes::add)
                    } else null
                }
                invalidate()
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                // Cancel the unfinished ink stroke. PDFView's touch detectors need an
                // ACTION_DOWN before ACTION_POINTER_DOWN, but the original first DOWN
                // was intentionally consumed by drawing mode. Replay that initial DOWN
                // to the superclass, then forward this event and the rest of the stream.
                synchronized(strokeLock) {
                    activeStroke?.let(strokes::remove)
                    activeStroke = null
                }
                ignoreMultiTouchGesture = true
                forwardingMultiTouchGesture = true
                val firstPointerDown = MotionEvent.obtain(
                    firstPointerDownTime,
                    firstPointerDownTime,
                    MotionEvent.ACTION_DOWN,
                    firstPointerDownX,
                    firstPointerDownY,
                    event.metaState
                )
                try {
                    super.dispatchTouchEvent(firstPointerDown)
                } finally {
                    firstPointerDown.recycle()
                }
                invalidate()
                return super.dispatchTouchEvent(event)
            }

            MotionEvent.ACTION_MOVE -> {
                if (ignoreMultiTouchGesture || event.pointerCount > 1) return true
                val point = coordinateMapper.mapViewPoint(event.x, event.y)
                synchronized(strokeLock) {
                    val stroke = activeStroke
                    if (stroke != null && point != null && point.pageIndex == stroke.pageIndex) {
                        val last = stroke.points.lastOrNull()
                        if (last == null || distanceSquared(last.first, last.second, point.x, point.y) >= 0.0000025f) {
                            stroke.points.add(point.x to point.y)
                        }
                    }
                }
                invalidate()
            }

            MotionEvent.ACTION_UP -> {
                if (ignoreMultiTouchGesture) {
                    ignoreMultiTouchGesture = false
                    return true
                }
                val point = coordinateMapper.mapViewPoint(event.x, event.y)
                synchronized(strokeLock) {
                    val stroke = activeStroke
                    if (stroke != null && point != null && point.pageIndex == stroke.pageIndex) {
                        stroke.points.add(point.x to point.y)
                    }
                    activeStroke = null
                }
                invalidate()
            }

            MotionEvent.ACTION_CANCEL -> {
                synchronized(strokeLock) {
                    activeStroke?.let(strokes::remove)
                    activeStroke = null
                }
                ignoreMultiTouchGesture = false
                invalidate()
            }
        }
        // A single-pointer stroke remains exclusively owned by this view.
        return true
    }

    private fun dispatchTextEraserTouch(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                firstPointerDownX = event.x
                firstPointerDownY = event.y
                firstPointerDownTime = event.downTime
                val point = coordinateMapper.mapViewPoint(event.x, event.y)
                val rotated = rotatedPageIndices
                val radiusPx = point?.let {
                    coordinateMapper.mapViewRadiusToPagePixels(
                        it.pageIndex, event.x, event.y,
                        textEraserSizeDp * resources.displayMetrics.density / 2f
                    )
                }
                synchronized(strokeLock) {
                    activeTextErasePath.clear()
                    activeTextErasePage = if (point != null && rotated != null &&
                        point.pageIndex !in rotated && radiusPx != null) {
                        activeTextErasePath.add(PdfTextEraserGeometry.NormalizedPoint(point.x, point.y))
                        activeTextEraseRadiusPx = radiusPx
                        point.pageIndex
                    } else {
                        activeTextEraseRadiusPx = null
                        null
                    }
                }
                if (point != null && (rotated == null || point.pageIndex in rotated || radiusPx == null)) {
                    Toast.makeText(context, "Gomme texte indisponible : orientation ou échelle de page non vérifiée.", Toast.LENGTH_SHORT).show()
                }
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                synchronized(strokeLock) {
                    activeTextErasePage = null
                    activeTextErasePath.clear()
                    activeTextEraseRadiusPx = null
                }
                forwardingMultiTouchGesture = true
                val replay = MotionEvent.obtain(
                    firstPointerDownTime, firstPointerDownTime, MotionEvent.ACTION_DOWN,
                    firstPointerDownX, firstPointerDownY, event.metaState
                )
                try { super.dispatchTouchEvent(replay) } finally { replay.recycle() }
                return super.dispatchTouchEvent(event)
            }
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                for (historyIndex in 0 until event.historySize) {
                    appendTextEraseSample(event.getHistoricalX(0, historyIndex), event.getHistoricalY(0, historyIndex))
                }
                appendTextEraseSample(event.x, event.y)
                if (event.actionMasked == MotionEvent.ACTION_UP) {
                    val payload = synchronized(strokeLock) {
                        val page = activeTextErasePage
                        val path = activeTextErasePath.toList()
                        val radius = activeTextEraseRadiusPx
                        val width = page?.let(coordinateMapper::renderedPageWidth)
                        val height = page?.let(coordinateMapper::renderedPageHeight)
                        activeTextErasePage = null
                        activeTextErasePath.clear()
                        activeTextEraseRadiusPx = null
                        if (page != null && path.isNotEmpty() && radius != null &&
                            width != null && height != null && width > 0f && height > 0f) {
                            Triple(page, path, radius / width to radius / height)
                        } else null
                    }
                    payload?.let { (page, path, radii) ->
                        onTextErasePath?.invoke(page, path, radii.first, radii.second)
                    }
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                synchronized(strokeLock) {
                    activeTextErasePage = null
                    activeTextErasePath.clear()
                    activeTextEraseRadiusPx = null
                }
                return true
            }
        }
        return true
    }

    private fun appendTextEraseSample(viewX: Float, viewY: Float) {
        val point = coordinateMapper.mapViewPoint(viewX, viewY) ?: return
        synchronized(strokeLock) {
            if (point.pageIndex == activeTextErasePage) {
                val next = PdfTextEraserGeometry.NormalizedPoint(point.x, point.y)
                if (activeTextErasePath.lastOrNull() != next) activeTextErasePath.add(next)
            }
        }
    }

    private fun appendEraserSample(viewX: Float, viewY: Float, updateCursor: Boolean) {
        val point = coordinateMapper.mapViewPoint(viewX, viewY) ?: return
        synchronized(strokeLock) {
            if (point.pageIndex == activeEraserPage) {
                val next = point.x to point.y
                if (activeEraserPath.lastOrNull() != next) activeEraserPath.add(next)
                if (updateCursor) activeEraserCursorPoint = next
            }
        }
    }

    private fun dispatchEraserTouch(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                firstPointerDownX = event.x
                firstPointerDownY = event.y
                firstPointerDownTime = event.downTime
                val point = coordinateMapper.mapViewPoint(event.x, event.y)
                val knownRotatedPages = rotatedPageIndices
                val selectedSizeDp = if (eraserMode == "PARTIAL") partialEraserSizeDp else wholeEraserSizeDp
                val screenRadiusPx = selectedSizeDp * resources.displayMetrics.density / 2f
                val capturedRadius = if (point != null) {
                    coordinateMapper.mapViewRadiusToPagePixels(
                        point.pageIndex, event.x, event.y, screenRadiusPx
                    )
                } else null
                synchronized(strokeLock) {
                    activeEraserPath.clear()
                    activeEraserPage = if (point != null && knownRotatedPages != null &&
                        point.pageIndex !in knownRotatedPages && capturedRadius != null) {
                        activeEraserPath.add(point.x to point.y)
                        activeEraserRadiusPx = capturedRadius
                        activeEraserCursorPoint = point.x to point.y
                        point.pageIndex
                    } else {
                        activeEraserRadiusPx = null
                        activeEraserCursorPoint = null
                        null
                    }
                }
                if (point != null && knownRotatedPages == null) {
                    Toast.makeText(context, "Orientation du PDF non vérifiée : gomme indisponible sur cette page.", Toast.LENGTH_SHORT).show()
                } else if (point != null && point.pageIndex in knownRotatedPages.orEmpty()) {
                    Toast.makeText(context, "Cette page est tournée. La gomme y est temporairement désactivée.", Toast.LENGTH_SHORT).show()
                } else if (point != null && capturedRadius == null) {
                    Toast.makeText(context, "Échelle de gomme indisponible : réessaie après actualisation de la page.", Toast.LENGTH_SHORT).show()
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                synchronized(strokeLock) {
                    activeEraserPage = null
                    activeEraserPath.clear()
                    activeEraserRadiusPx = null
                    activeEraserCursorPoint = null
                }
                ignoreMultiTouchGesture = true
                forwardingMultiTouchGesture = true
                val replay = MotionEvent.obtain(
                    firstPointerDownTime, firstPointerDownTime, MotionEvent.ACTION_DOWN,
                    firstPointerDownX, firstPointerDownY, event.metaState
                )
                try { super.dispatchTouchEvent(replay) } finally { replay.recycle() }
                invalidate()
                return super.dispatchTouchEvent(event)
            }
            MotionEvent.ACTION_MOVE -> {
                if (event.pointerCount > 1) return true
                // Keep Android's historical samples so fast curved eraser gestures
                // do not become coarse straight chords between distant touch events.
                for (historyIndex in 0 until event.historySize) {
                    appendEraserSample(
                        event.getHistoricalX(0, historyIndex),
                        event.getHistoricalY(0, historyIndex),
                        updateCursor = false
                    )
                }
                appendEraserSample(event.x, event.y, updateCursor = true)
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP -> {
                for (historyIndex in 0 until event.historySize) {
                    appendEraserSample(
                        event.getHistoricalX(0, historyIndex),
                        event.getHistoricalY(0, historyIndex),
                        updateCursor = false
                    )
                }
                appendEraserSample(event.x, event.y, updateCursor = true)
                synchronized(strokeLock) {
                    val page = activeEraserPage
                    val path = activeEraserPath.toList()
                    val radiusPx = activeEraserRadiusPx
                    activeEraserPage = null
                    activeEraserPath.clear()
                    activeEraserRadiusPx = null
                    activeEraserCursorPoint = null
                    if (page != null && path.isNotEmpty() && radiusPx != null) {
                        val pageWidth = coordinateMapper.renderedPageWidth(page)
                        val pageHeight = coordinateMapper.renderedPageHeight(page)
                        if (pageWidth != null && pageHeight != null && pageWidth > 0f && pageHeight > 0f) {
                            val all = permanentStrokes + strokes.map { stroke ->
                                NormalizedInkStroke(
                                    stroke.pageIndex, stroke.points.toList(), stroke.color, stroke.widthFraction,
                                    stroke.toolType, stroke.airbrushSizeFraction, stroke.airbrushIntensity
                                )
                            }
                            val result = if (eraserMode == "PARTIAL") {
                                InkEraserGeometry.erasePartialStrokes(all, page, path, pageWidth, pageHeight, radiusPx)
                            } else {
                                InkEraserGeometry.eraseWholeStrokes(all, page, path, pageWidth, pageHeight, radiusPx)
                            }
                            if (result.removedStrokeCount > 0) {
                                permanentStrokes = result.strokes.map { it.copy(points = it.points.toList()) }
                                strokes.clear()
                                activeStroke = null
                                hasEraserChanges = true
                            }
                        } else {
                            Toast.makeText(context, "Dimensions de page indisponibles : aucune modification effectuée.", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                synchronized(strokeLock) {
                    activeEraserPage = null
                    activeEraserPath.clear()
                    activeEraserRadiusPx = null
                    activeEraserCursorPoint = null
                }
                invalidate()
                return true
            }
        }
        return true
    }

    /** Replace the strokes reloaded from the PDF without changing new unsaved strokes. */
    fun setPermanentStrokes(loaded: List<NormalizedInkStroke>) {
        synchronized(strokeLock) {
            if (permanentStrokes == loaded) return
            permanentStrokes = loaded.map { it.copy(points = it.points.toList()) }
        }
        invalidate()
    }

    /** Discard only in-memory, unsaved edits. The source PDF is never modified. */
    fun discardUnsavedChanges() {
        synchronized(strokeLock) {
            strokes.clear()
            permanentStrokes = emptyList()
            activeStroke = null
            activeEraserPage = null
            activeEraserPath.clear()
            activeEraserRadiusPx = null
            activeEraserCursorPoint = null
            hasEraserChanges = false
        }
        invalidate()
    }

    /** Return only newly drawn strokes; used to detect unsaved work on exit. */
    fun snapshotStrokes(): List<NormalizedInkStroke> = synchronized(strokeLock) {
        strokes.map { stroke ->
            NormalizedInkStroke(stroke.pageIndex, stroke.points.toList(), stroke.color, stroke.widthFraction,
                stroke.toolType, stroke.airbrushSizeFraction, stroke.airbrushIntensity)
        }
    }

    /** Return the complete editable NAS drawing set: loaded strokes plus new strokes. */
    fun snapshotAllStrokes(): List<NormalizedInkStroke> = synchronized(strokeLock) {
        val saved = permanentStrokes.map { stroke ->
            stroke.copy(points = stroke.points.toList())
        }
        val added = strokes.map { stroke ->
            NormalizedInkStroke(
                stroke.pageIndex, stroke.points.toList(), stroke.color, stroke.widthFraction,
                stroke.toolType, stroke.airbrushSizeFraction, stroke.airbrushIntensity
            )
        }
        saved + added
    }

    /** Called from PDFView's onDrawAll callback, where the canvas is page-local. */
    fun drawStrokesOnPage(canvas: Canvas, pageWidth: Float, pageHeight: Float, pageIndex: Int) {
        val pageStrokes = synchronized(strokeLock) {
            val saved = permanentStrokes.filter { it.pageIndex == pageIndex }
            val unsaved = strokes.filter { it.pageIndex == pageIndex }.map { stroke ->
                NormalizedInkStroke(stroke.pageIndex, stroke.points.toList(), stroke.color, stroke.widthFraction,
                stroke.toolType, stroke.airbrushSizeFraction, stroke.airbrushIntensity)
            }
            saved + unsaved
        }
        pageStrokes.forEach { stroke ->
            val points = stroke.points
            if (points.isEmpty()) return@forEach
            if (stroke.toolType == "AIRBRUSH") {
                // Continuous paint-gun spray: three smooth, rounded layers instead of visible droplets.
                val diameter = (pageWidth * stroke.airbrushSizeFraction).coerceIn(2f, pageWidth * 0.2f)
                val intensity = stroke.airbrushIntensity.coerceIn(0.1f, 1f)
                val path = Path().apply {
                    moveTo(points.first().first * pageWidth, points.first().second * pageHeight)
                    if (points.size == 1) {
                        lineTo(points.first().first * pageWidth + 0.02f, points.first().second * pageHeight + 0.02f)
                    } else {
                        points.drop(1).forEach { (x, y) -> lineTo(x * pageWidth, y * pageHeight) }
                    }
                }
                fun softenedColor(color: Int, whiteMix: Float): Int {
                    val mix = whiteMix.coerceIn(0f, 1f)
                    val red = (android.graphics.Color.red(color) * (1f - mix) + 255f * mix).toInt()
                    val green = (android.graphics.Color.green(color) * (1f - mix) + 255f * mix).toInt()
                    val blue = (android.graphics.Color.blue(color) * (1f - mix) + 255f * mix).toInt()
                    return android.graphics.Color.rgb(red, green, blue)
                }
                val layers = listOf(
                    diameter to softenedColor(stroke.color, 0.78f - intensity * 0.12f),
                    diameter * 0.70f to softenedColor(stroke.color, 0.48f - intensity * 0.18f),
                    diameter * 0.38f to softenedColor(stroke.color, 0.18f - intensity * 0.12f)
                )
                layers.forEach { (width, color) ->
                    val sprayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        this.color = color
                        style = Paint.Style.STROKE
                        strokeWidth = width.coerceAtLeast(1f)
                        strokeCap = Paint.Cap.ROUND
                        strokeJoin = Paint.Join.ROUND
                    }
                    canvas.drawPath(path, sprayPaint)
                }
            } else {
                val path = Path().apply {
                    moveTo(points.first().first * pageWidth, points.first().second * pageHeight)
                    if (points.size == 1) {
                        lineTo(points.first().first * pageWidth + 0.1f, points.first().second * pageHeight + 0.1f)
                    } else {
                        points.drop(1).forEach { (x, y) -> lineTo(x * pageWidth, y * pageHeight) }
                    }
                }
                val paint = Paint(strokePaint).apply {
                    color = stroke.color
                    if (stroke.widthFraction > 0f && stroke.widthFraction.isFinite()) {
                        strokeWidth = (pageWidth * stroke.widthFraction).coerceAtLeast(0.5f)
                    }
                }
                canvas.drawPath(path, paint)
            }
        }
        // Aperçu visible des zones que la gomme texte va traiter. La teinte bleue
        // est volontairement distincte du contenu PDF : elle ne modifie pas le document.
        val textPreviews = synchronized(strokeLock) {
            pendingTextErasePreviews.filter { it.pageIndex == pageIndex } +
                if (activeTextErasePage == pageIndex && activeTextErasePath.isNotEmpty()) {
                    val radius = activeTextEraseRadiusPx
                    if (radius != null && pageWidth > 0f && pageHeight > 0f) {
                        listOf(PdfTextEraserGeometry.ErasePath(
                            pageIndex,
                            activeTextErasePath.toList(),
                            radius / pageWidth,
                            radius / pageHeight
                        ))
                    } else emptyList()
                } else emptyList()
        }
        textPreviews.forEach { preview ->
            if (preview.fullPage) {
                val fullPagePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = android.graphics.Color.argb(72, 33, 150, 243)
                    style = Paint.Style.FILL
                }
                canvas.drawRect(0f, 0f, pageWidth, pageHeight, fullPagePaint)
                val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = android.graphics.Color.argb(210, 13, 71, 161)
                    style = Paint.Style.STROKE
                    strokeWidth = (pageWidth * 0.003f).coerceIn(2f, 5f)
                }
                canvas.drawRect(0f, 0f, pageWidth, pageHeight, borderPaint)
                return@forEach
            }
            if (preview.points.isEmpty()) return@forEach
            if (preview.points.size == 1) {
                val point = preview.points.first()
                val centerX = point.x * pageWidth
                val centerY = point.y * pageHeight
                val oval = RectF(
                    centerX - preview.radiusX * pageWidth,
                    centerY - preview.radiusY * pageHeight,
                    centerX + preview.radiusX * pageWidth,
                    centerY + preview.radiusY * pageHeight
                )
                val ovalFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = android.graphics.Color.argb(78, 33, 150, 243)
                    style = Paint.Style.FILL
                }
                val ovalEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = android.graphics.Color.argb(190, 13, 71, 161)
                    style = Paint.Style.STROKE
                    strokeWidth = (pageWidth * 0.0015f).coerceIn(1f, 3f)
                }
                canvas.drawOval(oval, ovalFill)
                canvas.drawOval(oval, ovalEdge)
                return@forEach
            }
            val path = Path().apply {
                moveTo(preview.points.first().x * pageWidth, preview.points.first().y * pageHeight)
                if (preview.points.size == 1) {
                    lineTo(preview.points.first().x * pageWidth + 0.1f, preview.points.first().y * pageHeight + 0.1f)
                } else {
                    preview.points.drop(1).forEach { point -> lineTo(point.x * pageWidth, point.y * pageHeight) }
                }
            }
            val diameter = (preview.radiusX * pageWidth * 2f).coerceIn(2f, pageWidth * 0.25f)
            val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.argb(78, 33, 150, 243)
                style = Paint.Style.STROKE
                strokeWidth = diameter
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
            val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.argb(190, 13, 71, 161)
                style = Paint.Style.STROKE
                strokeWidth = (pageWidth * 0.0015f).coerceIn(1f, 3f)
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
            canvas.drawPath(path, fill)
            canvas.drawPath(path, edge)
        }

        // Show the actual circular eraser footprint while the finger is down.
        // This is drawn in the same page-local coordinate system as the ink.
        val cursor = synchronized(strokeLock) {
            if (activeEraserPage == pageIndex) activeEraserCursorPoint to activeEraserRadiusPx
            else null
        }
        val cursorPoint = cursor?.first
        val cursorRadius = cursor?.second
        if (cursorPoint != null && cursorRadius != null && cursorRadius.isFinite() && cursorRadius > 0f) {
            val cx = cursorPoint.first * pageWidth
            val cy = cursorPoint.second * pageHeight
            val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.argb(38, 21, 101, 192)
                style = Paint.Style.FILL
            }
            val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.rgb(21, 101, 192)
                style = Paint.Style.STROKE
                strokeWidth = (pageWidth * 0.0012f).coerceIn(1f, 3f)
            }
            canvas.drawCircle(cx, cy, cursorRadius, fill)
            canvas.drawCircle(cx, cy, cursorRadius, outline)
        }
    }

    private fun distanceSquared(x1: Float, y1: Float, x2: Float, y2: Float): Float {
        val dx = x2 - x1
        val dy = y2 - y1
        return dx * dx + dy * dy
    }
}
