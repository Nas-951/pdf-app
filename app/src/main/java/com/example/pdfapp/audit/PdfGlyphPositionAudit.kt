package com.example.pdfapp.audit

/**
 * Bounded, adapter-neutral glyph geometry audit for horizontal PDF text.
 * Inputs are normalized glyph widths supplied by a future bounded PDFBox adapter; this class
 * does not decode PDF strings, read streams, render glyphs, or authorize PDF reconstruction.
 * Coordinates are baseline points in page user space, before CropBox/Rotate display transforms.
 */
object PdfGlyphPositionAudit {
    enum class Status { COMPLETE, INCOMPLETE, FAILED }

    data class GlyphInput(
        /** PDF font width in thousandths of text space. */
        val advanceThousandths: Double,
        val isWordSpace: Boolean = false,
        /** PDF TJ adjustment following this glyph/string segment, in thousandths. */
        val tjAdjustmentAfterThousandths: Double = 0.0
    )

    data class TextRun(
        val visitIndex: Int,
        val scopeId: String,
        val kind: PdfFormTextTraversalAudit.ScopeKind,
        val depth: Int,
        val invocationPath: List<String>,
        /** PAGE/FORM local text matrix at the beginning of this run. */
        val textMatrix: PdfFormTextTraversalAudit.Matrix,
        /** PAGE->page-user-space or FORM->page-user-space effective matrix. */
        val effectiveMatrix: PdfFormTextTraversalAudit.Matrix,
        val fontSize: Double,
        val characterSpacing: Double = 0.0,
        val wordSpacing: Double = 0.0,
        /** Tz expressed as a multiplier (100% = 1.0). */
        val horizontalScale: Double = 1.0,
        val rise: Double = 0.0,
        val glyphs: List<GlyphInput>
    )

    data class GlyphPosition(
        val visitIndex: Int,
        val scopeId: String,
        val glyphIndexInRun: Int,
        val localOrigin: PdfTextPositionAudit.Position,
        /** End after glyph width and Tc/Tw, before the following TJ adjustment. */
        val localGlyphEnd: PdfTextPositionAudit.Position,
        /** Cursor for the next glyph after the following TJ adjustment. */
        val localNextOrigin: PdfTextPositionAudit.Position,
        val pageOrigin: PdfTextPositionAudit.Position,
        val pageGlyphEnd: PdfTextPositionAudit.Position,
        val pageNextOrigin: PdfTextPositionAudit.Position
    )

    data class Limits(
        val maxRuns: Int = 20_000,
        val maxTotalGlyphs: Long = 100_000L,
        val maxGlyphsPerRun: Int = 100_000,
        val maxAbsCoordinate: Double = 1.0e12,
        val maxReasons: Int = 48
    )

    data class Result(
        val status: Status,
        val runsChecked: Int,
        val glyphsChecked: Long,
        val positions: List<GlyphPosition>,
        val reasons: List<String>
    ) {
        val reconstructionAuthorized: Boolean get() = false
    }

    private const val HARD_MAX_RUNS = 20_000
    private const val HARD_MAX_TOTAL_GLYPHS = 250_000L

    fun audit(runs: List<TextRun>, limits: Limits = Limits()): Result {
        var status = Status.COMPLETE
        val reasons = ArrayList<String>()
        fun mark(code: String, failed: Boolean = false) {
            if (failed) status = Status.FAILED
            else if (status == Status.COMPLETE) status = Status.INCOMPLETE
            if (reasons.size < limits.maxReasons && code !in reasons) reasons += code
        }
        fun empty(glyphCount: Long = 0L) = Result(status, 0, glyphCount, emptyList(), reasons.toList())
        if (limits.maxRuns < 0 || limits.maxRuns > HARD_MAX_RUNS ||
            limits.maxTotalGlyphs < 0L || limits.maxTotalGlyphs > HARD_MAX_TOTAL_GLYPHS ||
            limits.maxGlyphsPerRun < 0 || limits.maxGlyphsPerRun > HARD_MAX_TOTAL_GLYPHS ||
            limits.maxReasons < 0 || !limits.maxAbsCoordinate.isFinite() || limits.maxAbsCoordinate <= 0.0) {
            mark("INVALID_LIMITS", true)
            return empty()
        }
        if (runs.size > limits.maxRuns) {
            mark("RUN_LIMIT")
            return empty()
        }

        var total = 0L
        for (run in runs) {
            if (run.glyphs.size > limits.maxGlyphsPerRun) mark("GLYPH_PER_RUN_LIMIT")
            if (Long.MAX_VALUE - total < run.glyphs.size.toLong()) {
                mark("GLYPH_TOTAL_OVERFLOW", true)
                return empty()
            }
            total += run.glyphs.size.toLong()
            if (total > limits.maxTotalGlyphs) mark("TOTAL_GLYPH_LIMIT")
        }
        if (status != Status.COMPLETE) return empty(total)

        fun validMatrix(m: PdfFormTextTraversalAudit.Matrix): Boolean =
            m.values().all { it.isFinite() && kotlin.math.abs(it) <= limits.maxAbsCoordinate }
        fun bounded(v: Double) = v.isFinite() && kotlin.math.abs(v) <= limits.maxAbsCoordinate
        fun transform(m: PdfFormTextTraversalAudit.Matrix, p: PdfTextPositionAudit.Position): PdfTextPositionAudit.Position? {
            val x = m.a * p.x + m.c * p.y + m.e
            val y = m.b * p.x + m.d * p.y + m.f
            return if (bounded(x) && bounded(y)) PdfTextPositionAudit.Position(x, y) else null
        }

        // Avoid a large eager allocation; the hard cap above keeps growth bounded on phones.
        val output = ArrayList<GlyphPosition>(minOf(total, 4_096L).toInt())
        for (run in runs) {
            if (run.visitIndex < 0 || run.scopeId.isBlank() || run.scopeId.length > 256 || run.depth < 0 ||
                run.invocationPath.size > 256 || run.invocationPath.any { it.isBlank() || it.length > 256 }) {
                mark("RUN_IDENTITY_INVALID")
                return empty(total)
            }
            if (!validMatrix(run.textMatrix) || !validMatrix(run.effectiveMatrix) ||
                !bounded(run.fontSize) || run.fontSize <= 0.0 ||
                !bounded(run.characterSpacing) || !bounded(run.wordSpacing) ||
                !bounded(run.horizontalScale) || run.horizontalScale <= 0.0 || !bounded(run.rise)) {
                mark("RUN_TEXT_STATE_INVALID")
                return empty(total)
            }
            var cursorX = run.textMatrix.e
            var cursorY = run.textMatrix.f
            for ((glyphIndex, glyph) in run.glyphs.withIndex()) {
                if (!bounded(glyph.advanceThousandths) || !bounded(glyph.tjAdjustmentAfterThousandths)) {
                    mark("GLYPH_METRIC_INVALID")
                    return empty(total)
                }
                val origin = PdfTextPositionAudit.Position(
                    cursorX + run.textMatrix.c * run.rise,
                    cursorY + run.textMatrix.d * run.rise
                )
                val rawAdvance = glyph.advanceThousandths * run.fontSize / 1000.0 +
                    run.characterSpacing + if (glyph.isWordSpace) run.wordSpacing else 0.0
                val advance = rawAdvance * run.horizontalScale
                val endX = cursorX + advance * run.textMatrix.a
                val endY = cursorY + advance * run.textMatrix.b
                val tjMove = -glyph.tjAdjustmentAfterThousandths * run.fontSize / 1000.0 * run.horizontalScale
                val nextX = endX + tjMove * run.textMatrix.a
                val nextY = endY + tjMove * run.textMatrix.b
                val end = PdfTextPositionAudit.Position(endX + run.textMatrix.c * run.rise,
                    endY + run.textMatrix.d * run.rise)
                val next = PdfTextPositionAudit.Position(nextX + run.textMatrix.c * run.rise,
                    nextY + run.textMatrix.d * run.rise)
                if (listOf(origin.x, origin.y, end.x, end.y, next.x, next.y).any { !bounded(it) }) {
                    mark("LOCAL_GLYPH_POSITION_OUT_OF_BOUNDS")
                    return empty(total)
                }
                val pageOrigin = transform(run.effectiveMatrix, origin)
                val pageEnd = transform(run.effectiveMatrix, end)
                val pageNext = transform(run.effectiveMatrix, next)
                if (pageOrigin == null || pageEnd == null || pageNext == null) {
                    mark("PAGE_GLYPH_POSITION_OUT_OF_BOUNDS")
                    return empty(total)
                }
                output += GlyphPosition(run.visitIndex, run.scopeId, glyphIndex,
                    origin, end, next, pageOrigin, pageEnd, pageNext)
                cursorX = nextX
                cursorY = nextY
            }
        }
        return Result(Status.COMPLETE, runs.size, total, output, emptyList())
    }
}
