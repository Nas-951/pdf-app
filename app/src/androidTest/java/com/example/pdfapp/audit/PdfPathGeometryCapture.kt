package com.example.pdfapp.audit

/** Pure Kotlin, read-only capture model for PDF path construction and painting. */
class PdfPathGeometryCapture(private val pageIndex: Int) {

    data class Point(val x: Double, val y: Double)

    data class Matrix(
        val a: Double = 1.0, val b: Double = 0.0,
        val c: Double = 0.0, val d: Double = 1.0,
        val e: Double = 0.0, val f: Double = 0.0
    ) {
        fun map(p: Point) =
            Point(a * p.x + c * p.y + e, b * p.x + d * p.y + f)

        fun compose(child: Matrix) = Matrix(
            a * child.a + c * child.b,
            b * child.a + d * child.b,
            a * child.c + c * child.d,
            b * child.c + d * child.d,
            a * child.e + c * child.f + e,
            b * child.e + d * child.f + f
        )

        fun isFinite() = listOf(a, b, c, d, e, f).all { it.isFinite() }
    }

    sealed class Segment {
        data class Move(val to: Point) : Segment()
        data class Line(val to: Point) : Segment()
        data class Cubic(val c1: Point, val c2: Point, val to: Point) : Segment()
        data object Close : Segment()
    }

    data class StrokeStyle(
        val width: Double = 1.0,
        val cap: Int = 0,
        val join: Int = 0,
        val miterLimit: Double = 10.0,
        val dash: List<Double> = emptyList(),
        val dashPhase: Double = 0.0
    )

    data class Clip(val segments: List<Segment>, val evenOdd: Boolean)

    data class PaintedPath(
        val pageIndex: Int,
        val segments: List<Segment>,
        val paint: Paint,
        val evenOdd: Boolean,
        val stroke: StrokeStyle,
        val clip: List<Clip>,
        val occurrencePath: List<String>,
        val complete: Boolean,
        val reasons: List<String>,
        val sourceStreamId: String = "",
        val pathStartOperatorIndex: Long = 0L,
        val paintOperatorIndex: Long = 0L
    )

    enum class Paint {
        STROKE,
        FILL_NONZERO,
        FILL_EVENODD,
        FILL_STROKE_NONZERO,
        FILL_STROKE_EVENODD,
        END_PATH
    }

    private data class Graphics(
        var ctm: Matrix = Matrix(),
        var stroke: StrokeStyle = StrokeStyle(),
        var clips: List<Clip> = emptyList()
    )

    private val stack = ArrayDeque<Graphics>()
    private var graphics = Graphics()
    private val path = mutableListOf<Segment>()
    private val output = mutableListOf<PaintedPath>()
    private val reasons = mutableListOf<String>()

    private var pendingClip: Boolean? = null
    private var currentPoint: Point? = null
    private var subpathStart: Point? = null
    private var occurrence: List<String> = emptyList()

    // Identity of the stream currently being parsed.
    private var sourceStreamId: String = ""

    // Logical operator index in the current source stream.
    private var currentOperatorIndex: Long = 0L

    // Identity captured when the current path receives its first segment.
    private var pathSourceStreamId: String = ""
    private var pathStartOperatorIndex: Long = 0L

    fun setOccurrencePath(path: List<String>) {
        occurrence = path.toList()
    }

    fun setSourceStreamId(id: String) {
        sourceStreamId = id
    }

    fun setCurrentOperatorIndex(index: Long) {
        currentOperatorIndex = index
    }

    private fun beginPathSegment() {
        if (path.isEmpty()) {
            pathSourceStreamId = sourceStreamId
            pathStartOperatorIndex = currentOperatorIndex
        }
    }

    fun strokeStyle(): StrokeStyle =
        graphics.stroke.copy(dash = graphics.stroke.dash.toList())

    fun save() {
        stack.add(graphics.copy(clips = graphics.clips.toList()))
    }

    fun restore() {
        if (stack.isEmpty()) {
            fail("Q without matching q")
        } else {
            graphics = stack.removeLast()
        }
    }

    fun concat(matrix: Matrix) {
        if (!matrix.isFinite()) {
            fail("Non-finite cm matrix")
        } else {
            graphics.ctm = graphics.ctm.compose(matrix)
        }
    }

    fun setStrokeStyle(style: StrokeStyle) {
        if (!style.width.isFinite() || style.width < 0 ||
            !style.miterLimit.isFinite() ||
            !style.dashPhase.isFinite() ||
            style.cap !in 0..2 ||
            style.join !in 0..2 ||
            style.dash.any { !it.isFinite() || it < 0 }
        ) {
            fail("Invalid stroke style")
        } else {
            graphics.stroke = style.copy(dash = style.dash.toList())
        }
    }

    fun moveTo(x: Double, y: Double) {
        val p = point(x, y)
        if (p != null) {
            beginPathSegment()
            path += Segment.Move(p)
            currentPoint = p
            subpathStart = p
        }
    }

    fun lineTo(x: Double, y: Double) {
        val p = point(x, y)
        if (p != null) {
            if (currentPoint == null) {
                fail("l without current point")
            } else {
                beginPathSegment()
                path += Segment.Line(p)
                currentPoint = p
            }
        }
    }

    fun curveTo(
        x1: Double, y1: Double,
        x2: Double, y2: Double,
        x3: Double, y3: Double
    ) {
        val p1 = point(x1, y1)
        val p2 = point(x2, y2)
        val p3 = point(x3, y3)

        if (p1 != null && p2 != null && p3 != null) {
            if (currentPoint == null) {
                fail("c without current point")
            } else {
                beginPathSegment()
                path += Segment.Cubic(p1, p2, p3)
                currentPoint = p3
            }
        }
    }

    fun curveV(x2: Double, y2: Double, x3: Double, y3: Double) {
        val current = currentPoint
        if (current == null) {
            fail("v without current point")
        } else {
            curveTo(current.x, current.y, x2, y2, x3, y3)
        }
    }

    fun curveY(x1: Double, y1: Double, x3: Double, y3: Double) {
        val end = point(x3, y3) ?: return
        val current = currentPoint

        if (current == null) {
            fail("y without current point")
        } else {
            val control = point(x1, y1)
            if (control != null) {
                beginPathSegment()
                path += Segment.Cubic(control, end, end)
                currentPoint = end
            }
        }
    }

    fun closePath() {
        val start = subpathStart

        if (currentPoint == null || start == null) {
            fail("h without current subpath")
        } else {
            beginPathSegment()
            path += Segment.Close
            currentPoint = start
        }
    }

    fun rectangle(x: Double, y: Double, width: Double, height: Double) {
        moveTo(x, y)
        lineTo(x + width, y)
        lineTo(x + width, y + height)
        lineTo(x, y + height)
        closePath()
    }

    fun clip(evenOdd: Boolean) {
        pendingClip = evenOdd
    }

    fun paint(paint: Paint) {
        if (path.isEmpty()) {
            if (pendingClip != null) fail("Empty clipping path")
            return
        }

        val snapshot = path.toList()

        if (paint != Paint.END_PATH) {
            output += PaintedPath(
                pageIndex = pageIndex,
                segments = snapshot,
                paint = paint,
                evenOdd = paint == Paint.FILL_EVENODD ||
                    paint == Paint.FILL_STROKE_EVENODD,
                stroke = graphics.stroke.copy(
                    dash = graphics.stroke.dash.toList()
                ),
                clip = graphics.clips.toList(),
                occurrencePath = occurrence.toList(),
                complete = reasons.isEmpty(),
                reasons = reasons.distinct(),
                sourceStreamId = pathSourceStreamId,
                pathStartOperatorIndex = pathStartOperatorIndex,
                paintOperatorIndex = currentOperatorIndex
            )
        }

        if (pendingClip != null) {
            graphics.clips = graphics.clips +
                Clip(snapshot, pendingClip!!)
        }

        clearCurrentPath()
    }

    private fun clearCurrentPath() {
        path.clear()
        currentPoint = null
        subpathStart = null
        pendingClip = null
        pathSourceStreamId = ""
        pathStartOperatorIndex = 0L
    }

    fun markUnsupported(operator: String) {
        fail("Unsupported operator: $operator")
    }

    fun results(): List<PaintedPath> = output.toList()

    fun isComplete(): Boolean =
        reasons.isEmpty() && stack.isEmpty()

    fun incompleteReasons(): List<String> =
        (reasons +
            if (stack.isNotEmpty()) listOf("Unbalanced q/Q")
            else emptyList()
        ).distinct()

    private fun point(x: Double, y: Double): Point? {
        if (!x.isFinite() || !y.isFinite() || !graphics.ctm.isFinite()) {
            fail("Non-finite path coordinate or CTM")
            return null
        }
        return graphics.ctm.map(Point(x, y))
    }

    private fun fail(reason: String) {
        reasons += reason
    }

    /**
     * q/Q save graphics state, but the current path is not part of that state.
     * Suspend the caller path while traversing a Form XObject.
     */
    data class CurrentPathSnapshot internal constructor(
        internal val segments: List<Segment>,
        internal val currentPoint: Point?,
        internal val subpathStart: Point?,
        internal val pendingClip: Boolean?,
        internal val sourceStreamId: String,
        internal val pathStartOperatorIndex: Long
    )

    fun suspendCurrentPath(): CurrentPathSnapshot {
        val snapshot = CurrentPathSnapshot(
            segments = path.toList(),
            currentPoint = currentPoint,
            subpathStart = subpathStart,
            pendingClip = pendingClip,
            sourceStreamId = pathSourceStreamId,
            pathStartOperatorIndex = pathStartOperatorIndex
        )

        clearCurrentPath()
        return snapshot
    }

    fun restoreCurrentPath(snapshot: CurrentPathSnapshot) {
        if (path.isNotEmpty() || currentPoint != null || pendingClip != null) {
            fail("Cannot restore suspended path over an active nested path")
            return
        }

        path.addAll(snapshot.segments)
        currentPoint = snapshot.currentPoint
        subpathStart = snapshot.subpathStart
        pendingClip = snapshot.pendingClip
        pathSourceStreamId = snapshot.sourceStreamId
        pathStartOperatorIndex = snapshot.pathStartOperatorIndex
    }
}
