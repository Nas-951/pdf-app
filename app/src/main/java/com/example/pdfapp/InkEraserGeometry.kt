package com.example.pdfapp

import kotlin.math.hypot

/** Geometry engine for the two drawing-only erasers. All stroke points are normalized to 0..1. */
object InkEraserGeometry {
    data class Result(
        val strokes: List<NormalizedInkStroke>,
        val removedStrokeCount: Int,
        val createdFragmentCount: Int
    )

    fun eraseWholeStrokes(
        strokes: List<NormalizedInkStroke>, pageIndex: Int,
        eraserPath: List<Pair<Float, Float>>, pageWidthPx: Float,
        pageHeightPx: Float, eraserRadiusPx: Float
    ): Result {
        if (!valid(pageIndex, eraserPath, pageWidthPx, pageHeightPx, eraserRadiusPx))
            return Result(strokes, 0, 0)
        val kept = strokes.filterNot { stroke ->
            stroke.pageIndex == pageIndex && strokeTouchesEraser(
                stroke.points, eraserPath, pageWidthPx, pageHeightPx, eraserRadiusPx
            )
        }
        return Result(kept, strokes.size - kept.size, 0)
    }

    fun erasePartialStrokes(
        strokes: List<NormalizedInkStroke>, pageIndex: Int,
        eraserPath: List<Pair<Float, Float>>, pageWidthPx: Float,
        pageHeightPx: Float, eraserRadiusPx: Float
    ): Result {
        if (!valid(pageIndex, eraserPath, pageWidthPx, pageHeightPx, eraserRadiusPx))
            return Result(strokes, 0, 0)
        val output = mutableListOf<NormalizedInkStroke>()
        var removed = 0
        var fragments = 0
        strokes.forEach { stroke ->
            if (stroke.pageIndex != pageIndex || stroke.points.isEmpty()) {
                output += stroke
                return@forEach
            }
            val points = stroke.points
            if (points.size == 1) {
                if (pointPathDistance(points[0], eraserPath, pageWidthPx, pageHeightPx) > eraserRadiusPx)
                    output += stroke
                else removed++
                return@forEach
            }
            var current = mutableListOf<Pair<Float, Float>>()
            val keptPieces = mutableListOf<List<Pair<Float, Float>>>()
            var touched = false
            fun flushPiece() {
                if (current.isNotEmpty()) {
                    keptPieces += current.toList()
                    current = mutableListOf()
                }
            }
            // Subdivide long segments so intersections are not missed between recorded touch samples.
            for (i in 0 until points.lastIndex) {
                val a = points[i]; val b = points[i + 1]
                val dx = (b.first - a.first) * pageWidthPx
                val dy = (b.second - a.second) * pageHeightPx
                val steps = (hypot(dx, dy) / maxOf(1f, eraserRadiusPx * 0.35f)).toInt().coerceIn(1, 512)
                for (s in 0..steps) {
                    val t = s.toFloat() / steps
                    val p = (a.first + (b.first - a.first) * t) to (a.second + (b.second - a.second) * t)
                    val inside = pointPathDistance(p, eraserPath, pageWidthPx, pageHeightPx) <= eraserRadiusPx
                    if (inside) {
                        touched = true
                        flushPiece()
                    } else if (current.isEmpty() || current.last() != p) {
                        current += p
                    }
                }
            }
            if (touched) {
                flushPiece()
                removed++
                keptPieces.forEach { piece ->
                    if (piece.isNotEmpty()) {
                        output += stroke.copy(points = piece)
                        fragments++
                    }
                }
            } else {
                // Keep the original object unchanged; do not emit sampled copies.
                output += stroke
            }
        }
        return Result(output, removed, fragments)
    }


    private fun strokeTouchesEraser(
        points: List<Pair<Float, Float>>, eraserPath: List<Pair<Float, Float>>,
        w: Float, h: Float, radius: Float
    ): Boolean {
        if (points.isEmpty()) return false
        if (points.size == 1) return pointPathDistance(points[0], eraserPath, w, h) <= radius
        for (i in 0 until points.lastIndex) {
            val a = points[i]; val b = points[i + 1]
            val length = hypot((b.first - a.first) * w, (b.second - a.second) * h)
            val steps = (length / maxOf(1f, radius * 0.3f)).toInt().coerceIn(1, 1024)
            for (step in 0..steps) {
                val t = step.toFloat() / steps
                val p = (a.first + (b.first - a.first) * t) to (a.second + (b.second - a.second) * t)
                if (pointPathDistance(p, eraserPath, w, h) <= radius) return true
            }
        }
        return false
    }

    private fun valid(page: Int, path: List<Pair<Float, Float>>, w: Float, h: Float, r: Float) =
        page >= 0 && path.isNotEmpty() && w.isFinite() && h.isFinite() && w > 0f && h > 0f && r.isFinite() && r > 0f

    private fun pointPathDistance(p: Pair<Float, Float>, path: List<Pair<Float, Float>>, w: Float, h: Float): Float {
        if (path.size == 1) return pixelDistance(p, path[0], w, h)
        var best = Float.POSITIVE_INFINITY
        for (i in 0 until path.lastIndex) best = minOf(best, pointSegmentDistance(p, path[i], path[i + 1], w, h))
        return best
    }

    private fun pixelDistance(a: Pair<Float, Float>, b: Pair<Float, Float>, w: Float, h: Float): Float =
        hypot((a.first - b.first) * w, (a.second - b.second) * h)

    private fun pointSegmentDistance(p: Pair<Float, Float>, a: Pair<Float, Float>, b: Pair<Float, Float>, w: Float, h: Float): Float {
        val px = p.first * w; val py = p.second * h
        val ax = a.first * w; val ay = a.second * h
        val dx = (b.first - a.first) * w; val dy = (b.second - a.second) * h
        val length2 = dx * dx + dy * dy
        val t = if (length2 <= 0f) 0f else (((px - ax) * dx + (py - ay) * dy) / length2).coerceIn(0f, 1f)
        return hypot(px - (ax + t * dx), py - (ay + t * dy))
    }
}
