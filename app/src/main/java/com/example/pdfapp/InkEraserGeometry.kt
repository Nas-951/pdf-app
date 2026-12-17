package com.example.pdfapp

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

/** Exact (up to Float precision) eraser geometry in rendered-page pixel space. */
object InkEraserGeometry {
    data class Result(val strokes: List<NormalizedInkStroke>, val removedStrokeCount: Int, val createdFragmentCount: Int)
    private data class Interval(val start: Double, val end: Double)
    private data class V(val x: Double, val y: Double) {
        operator fun plus(o: V) = V(x + o.x, y + o.y)
        operator fun minus(o: V) = V(x - o.x, y - o.y)
        operator fun times(s: Double) = V(x * s, y * s)
        fun dot(o: V) = x * o.x + y * o.y
        fun length() = hypot(x, y)
    }

    fun eraseWholeStrokes(strokes: List<NormalizedInkStroke>, pageIndex: Int,
        eraserPath: List<Pair<Float, Float>>, pageWidthPx: Float, pageHeightPx: Float, eraserRadiusPx: Float): Result {
        if (!valid(pageIndex, eraserPath, pageWidthPx, pageHeightPx, eraserRadiusPx)) return Result(strokes, 0, 0)
        val path = eraserPath.map { V((it.first * pageWidthPx).toDouble(), (it.second * pageHeightPx).toDouble()) }
        val kept = strokes.filterNot { s ->
            if (s.pageIndex != pageIndex) false
            else {
                // The eraser removes the visible ink surface, not only the path centreline.
                // Expand its circular footprint by half the rendered stroke thickness.
                val effectiveRadius = eraserRadiusPx.toDouble() + visibleStrokeHalfWidthPx(s, pageWidthPx)
                touches(s.points, path, pageWidthPx, pageHeightPx, effectiveRadius)
            }
        }
        return Result(kept, strokes.size - kept.size, 0)
    }

    fun erasePartialStrokes(strokes: List<NormalizedInkStroke>, pageIndex: Int,
        eraserPath: List<Pair<Float, Float>>, pageWidthPx: Float, pageHeightPx: Float, eraserRadiusPx: Float): Result {
        if (!valid(pageIndex, eraserPath, pageWidthPx, pageHeightPx, eraserRadiusPx)) return Result(strokes, 0, 0)
        val eraser = eraserPath.map { V((it.first * pageWidthPx).toDouble(), (it.second * pageHeightPx).toDouble()) }
        val output = ArrayList<NormalizedInkStroke>()
        var removed = 0
        var fragments = 0
        for (stroke in strokes) {
            if (stroke.pageIndex != pageIndex || stroke.points.isEmpty()) { output += stroke; continue }
            val source = stroke.points.map { V((it.first * pageWidthPx).toDouble(), (it.second * pageHeightPx).toDouble()) }
            if (source.size == 1) {
                val effectiveRadius = eraserRadiusPx.toDouble() + visibleStrokeHalfWidthPx(stroke, pageWidthPx)
                if (!insidePath(source[0], eraser, effectiveRadius)) output += stroke else removed++
                continue
            }
            val pieces = ArrayList<MutableList<V>>()
            var current: MutableList<V>? = null
            var touched = false
            // A circular eraser overlaps the full visible stroke width. Expanding
            // the swept circle by the stroke's half-width gives the exact centreline
            // interval that must be removed while preserving the untouched ink.
            val effectiveRadius = eraserRadiusPx.toDouble() + visibleStrokeHalfWidthPx(stroke, pageWidthPx)
            for (i in 0 until source.lastIndex) {
                val a = source[i]; val b = source[i + 1]
                val cuts = erasedIntervals(a, b, eraser, effectiveRadius)
                if (cuts.isNotEmpty()) touched = true
                val kept = complement(cuts)
                for (interval in kept) {
                    if (interval.end - interval.start <= 1e-8) continue
                    val p0 = a + (b - a) * interval.start
                    val p1 = a + (b - a) * interval.end
                    if (current == null) current = mutableListOf(p0)
                    else if ((current!!.last() - p0).length() > 0.02) {
                        if (current!!.size >= 2) pieces += current!!
                        current = mutableListOf(p0)
                    }
                    if ((current!!.last() - p1).length() > 1e-5) current!!.add(p1)
                    // A removed interval separates the visible portions on either side.
                    if (cuts.any { abs(it.start - interval.end) < 1e-7 || abs(it.end - interval.start) < 1e-7 }) {
                        if (current!!.size >= 2) pieces += current!!
                        current = null
                    }
                }
                if (cuts.isNotEmpty() && kept.isEmpty()) {
                    if (current != null && current!!.size >= 2) pieces += current!!
                    current = null
                }
            }
            if (current != null && current!!.size >= 2) pieces += current!!
            if (!touched) { output += stroke; continue }
            removed++
            // Avoid zero-length and microscopic fragments generated at tangent contacts.
            val validPieces = pieces.filter { piece ->
                piece.size >= 2 && piece.zipWithNext().sumOf { (x, y) -> (y - x).length() } > 0.5
            }
            for (piece in validPieces) {
                val normalized = piece.map { (it.x / pageWidthPx).toFloat() to (it.y / pageHeightPx).toFloat() }
                output += stroke.copy(points = normalized)
                fragments++
            }
        }
        return Result(output, removed, fragments)
    }


    private fun visibleStrokeHalfWidthPx(stroke: NormalizedInkStroke, pageWidthPx: Float): Double {
        val diameter = if (stroke.toolType == "AIRBRUSH") {
            (pageWidthPx * stroke.airbrushSizeFraction.coerceIn(0.002f, 0.15f))
                .coerceAtLeast(2f)
                .coerceAtMost((pageWidthPx * 0.2f).coerceAtLeast(2f))
        } else if (stroke.widthFraction > 0f && stroke.widthFraction.isFinite()) {
            pageWidthPx * stroke.widthFraction
        } else {
            // Matches DrawingPDFView's default Paint.strokeWidth for legacy strokes.
            3.5f
        }
        return (diameter.coerceAtLeast(0.5f) / 2f).toDouble()
    }

    private fun erasedIntervals(a: V, b: V, path: List<V>, r: Double): List<Interval> {
        val d = b - a
        if (d.length() < 1e-10) return if (insidePath(a, path, r)) listOf(Interval(0.0, 1.0)) else emptyList()
        val candidates = mutableListOf(0.0, 1.0)
        for (i in path.indices) {
            val c = path[i]
            addCircleRoots(a, d, c, r, candidates)
            if (i < path.lastIndex) {
                val e = path[i + 1] - c
                val len = e.length()
                if (len > 1e-10) {
                    val u = e * (1.0 / len)
                    val n = V(-u.y, u.x)
                    val signed0 = (a - c).dot(n)
                    val signedD = d.dot(n)
                    if (abs(signedD) > 1e-12) {
                        addRoot((-r - signed0) / signedD, candidates)
                        addRoot((r - signed0) / signedD, candidates)
                    }
                    val along0 = (a - c).dot(u)
                    val alongD = d.dot(u)
                    if (abs(alongD) > 1e-12) {
                        addRoot(-along0 / alongD, candidates)
                        addRoot((len - along0) / alongD, candidates)
                    }
                }
            }
        }
        val sorted = candidates.distinct().sorted()
        val result = mutableListOf<Interval>()
        for (j in 0 until sorted.lastIndex) {
            val lo = sorted[j]; val hi = sorted[j + 1]
            if (hi - lo < 1e-10) continue
            if (insidePath(a + d * ((lo + hi) / 2.0), path, r)) {
                if (result.isNotEmpty() && abs(result.last().end - lo) < 1e-8) {
                    val last = result.removeAt(result.lastIndex); result += Interval(last.start, hi)
                } else result += Interval(lo, hi)
            }
        }
        if (sorted.size == 1 && insidePath(a, path, r)) result += Interval(0.0, 1.0)
        return result
    }

    private fun addCircleRoots(a: V, d: V, center: V, r: Double, out: MutableList<Double>) {
        val f = a - center
        val aa = d.dot(d); val bb = 2.0 * f.dot(d); val cc = f.dot(f) - r * r
        val disc = bb * bb - 4.0 * aa * cc
        if (disc < 0.0 || aa < 1e-15) return
        val root = sqrt(maxOf(0.0, disc))
        addRoot((-bb - root) / (2.0 * aa), out)
        addRoot((-bb + root) / (2.0 * aa), out)
    }
    private fun addRoot(t: Double, out: MutableList<Double>) { if (t > 0.0 && t < 1.0 && t.isFinite()) out += t }
    private fun complement(inside: List<Interval>): List<Interval> {
        if (inside.isEmpty()) return listOf(Interval(0.0, 1.0))
        val out = mutableListOf<Interval>(); var cursor = 0.0
        for (v in inside) { if (v.start > cursor + 1e-9) out += Interval(cursor, v.start); cursor = maxOf(cursor, v.end) }
        if (cursor < 1.0 - 1e-9) out += Interval(cursor, 1.0)
        return out
    }
    private fun touches(points: List<Pair<Float, Float>>, path: List<V>, w: Float, h: Float, r: Double): Boolean {
        if (points.isEmpty()) return false
        val p = points.map { V((it.first * w).toDouble(), (it.second * h).toDouble()) }
        if (p.size == 1) return insidePath(p[0], path, r)
        for (i in 0 until p.lastIndex) {
            val a = p[i]
            val b = p[i + 1]
            if (path.size == 1) {
                if (pointSegmentDistance(path[0], a, b) <= r) return true
            } else {
                for (j in 0 until path.lastIndex) {
                    if (segmentSegmentDistance(a, b, path[j], path[j + 1]) <= r) return true
                }
            }
        }
        return false
    }
    private fun segmentSegmentDistance(a: V, b: V, c: V, d: V): Double {
        fun cross(u: V, v: V) = u.x * v.y - u.y * v.x
        val ab = b - a
        val cd = d - c
        val ac = c - a
        val o1 = cross(ab, ac)
        val o2 = cross(ab, d - a)
        val o3 = cross(cd, a - c)
        val o4 = cross(cd, b - c)
        val scale = maxOf(1.0, ab.length(), cd.length())
        val epsilon = 1e-10 * scale * scale
        val intersects =
            ((o1 > epsilon && o2 < -epsilon) || (o1 < -epsilon && o2 > epsilon) ||
             (abs(o1) <= epsilon && pointSegmentDistance(c, a, b) <= 1e-8) ||
             (abs(o2) <= epsilon && pointSegmentDistance(d, a, b) <= 1e-8)) &&
            ((o3 > epsilon && o4 < -epsilon) || (o3 < -epsilon && o4 > epsilon) ||
             (abs(o3) <= epsilon && pointSegmentDistance(a, c, d) <= 1e-8) ||
             (abs(o4) <= epsilon && pointSegmentDistance(b, c, d) <= 1e-8))
        if (intersects) return 0.0
        return minOf(
            pointSegmentDistance(a, c, d),
            pointSegmentDistance(b, c, d),
            pointSegmentDistance(c, a, b),
            pointSegmentDistance(d, a, b)
        )
    }
    private fun insidePath(p: V, path: List<V>, r: Double): Boolean {
        if (path.size == 1) return (p - path[0]).length() <= r
        for (i in 0 until path.lastIndex) if (pointSegmentDistance(p, path[i], path[i + 1]) <= r) return true
        return false
    }
    private fun pointSegmentDistance(p: V, a: V, b: V): Double {
        val d = b - a; val l2 = d.dot(d)
        val t = if (l2 <= 1e-15) 0.0 else ((p - a).dot(d) / l2).coerceIn(0.0, 1.0)
        return (p - (a + d * t)).length()
    }
    private fun valid(page: Int, path: List<Pair<Float, Float>>, w: Float, h: Float, r: Float) =
        page >= 0 && path.isNotEmpty() && w.isFinite() && h.isFinite() && w > 0f && h > 0f && r.isFinite() && r > 0f
}
