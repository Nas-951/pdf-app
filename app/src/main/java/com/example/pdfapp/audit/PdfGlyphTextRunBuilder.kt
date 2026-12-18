package com.example.pdfapp.audit

/**
 * Bounded bridge that turns already decoded text-show metrics plus a validated PAGE/FORM
 * traversal into complete glyph TextRun records. It does not tokenize PDF streams itself.
 * Any missing scope, invalid text state, or budget breach masks every produced run.
 */
object PdfGlyphTextRunBuilder {
    enum class Status { COMPLETE, INCOMPLETE, FAILED }

    data class ShowRecord(
        val visitIndex: Int,
        val textMatrix: PdfFormTextTraversalAudit.Matrix,
        val fontSize: Double,
        val characterSpacing: Double,
        val wordSpacing: Double,
        val horizontalScale: Double,
        val rise: Double,
        val glyphs: List<PdfGlyphPositionAudit.GlyphInput>,
        val graphicsMatrix: PdfFormTextTraversalAudit.Matrix = PdfFormTextTraversalAudit.Matrix.IDENTITY
    )

    data class Limits(
        val maxShows: Int = 100_000,
        val maxTotalGlyphs: Long = 250_000,
        val maxGlyphsPerShow: Int = 100_000,
        val maxInvocationPath: Int = 65,
        val maxAbsValue: Double = 1.0e12,
        val maxReasons: Int = 32
    )

    data class Result(
        val status: Status,
        val runs: List<PdfGlyphPositionAudit.TextRun>,
        val showsChecked: Int,
        val glyphsChecked: Long,
        val reasons: List<String>
    ) {
        val reconstructionAuthorized: Boolean get() = false
    }

    fun build(
        traversal: PdfFormTextTraversalAudit.Result,
        shows: List<ShowRecord>,
        limits: Limits = Limits()
    ): Result {
        var status = Status.COMPLETE
        val reasons = ArrayList<String>()
        fun mark(code: String, failed: Boolean = false) {
            if (failed) status = Status.FAILED
            else if (status == Status.COMPLETE) status = Status.INCOMPLETE
            if (reasons.size < limits.maxReasons && code !in reasons) reasons += code
        }
        fun empty(glyphs: Long = 0L) = Result(status, emptyList(), 0, glyphs, reasons.toList())
        if (limits.maxShows < 0 || limits.maxTotalGlyphs < 0 || limits.maxGlyphsPerShow < 0 ||
            limits.maxInvocationPath < 0 || !limits.maxAbsValue.isFinite() || limits.maxAbsValue <= 0.0 || limits.maxReasons < 0) {
            mark("INVALID_LIMITS", true); return empty()
        }
        if (traversal.status != PdfFormTextTraversalAudit.Status.COMPLETE) {
            mark("TRAVERSAL_NOT_COMPLETE", traversal.status == PdfFormTextTraversalAudit.Status.FAILED)
            return empty()
        }
        if (shows.size > limits.maxShows) { mark("SHOW_LIMIT"); return empty() }
        var total = 0L
        for (show in shows) {
            if (show.visitIndex !in traversal.visits.indices) mark("VISIT_INDEX_UNRESOLVED")
            if (show.glyphs.size > limits.maxGlyphsPerShow) mark("GLYPH_PER_SHOW_LIMIT")
            if (Long.MAX_VALUE - total < show.glyphs.size.toLong()) mark("GLYPH_COUNT_OVERFLOW", true)
            else total += show.glyphs.size.toLong()
            if (total > limits.maxTotalGlyphs) mark("TOTAL_GLYPH_LIMIT")
        }
        if (status != Status.COMPLETE) return empty(total)

        fun validMatrix(m: PdfFormTextTraversalAudit.Matrix): Boolean =
            m.values().all { it.isFinite() && kotlin.math.abs(it) <= limits.maxAbsValue }
        fun valid(v: Double) = v.isFinite() && kotlin.math.abs(v) <= limits.maxAbsValue
        val output = ArrayList<PdfGlyphPositionAudit.TextRun>(minOf(shows.size, 4096))
        for (show in shows) {
            val visit = traversal.visits[show.visitIndex]
            if (visit.scopeId.isBlank() || visit.depth < 0 || visit.invocationPath.size > limits.maxInvocationPath ||
                visit.invocationPath.any { it.isBlank() } || !validMatrix(visit.effectiveMatrix) || !validMatrix(show.textMatrix) || !validMatrix(show.graphicsMatrix)) {
                mark("SCOPE_OR_MATRIX_INVALID"); return empty(total)
            }
            if (!valid(show.fontSize) || show.fontSize <= 0.0 || !valid(show.characterSpacing) ||
                !valid(show.wordSpacing) || !valid(show.horizontalScale) || show.horizontalScale <= 0.0 || !valid(show.rise)) {
                mark("TEXT_STATE_INVALID"); return empty(total)
            }
            if (show.glyphs.any { !valid(it.advanceThousandths) || !valid(it.tjAdjustmentAfterThousandths) }) {
                mark("GLYPH_METRIC_INVALID"); return empty(total)
            }
            output += PdfGlyphPositionAudit.TextRun(
                visitIndex = show.visitIndex,
                scopeId = visit.scopeId,
                kind = visit.kind,
                depth = visit.depth,
                invocationPath = visit.invocationPath.toList(),
                textMatrix = show.textMatrix,
                effectiveMatrix = visit.effectiveMatrix.compose(show.graphicsMatrix),
                fontSize = show.fontSize,
                characterSpacing = show.characterSpacing,
                wordSpacing = show.wordSpacing,
                horizontalScale = show.horizontalScale,
                rise = show.rise,
                glyphs = show.glyphs.toList()
            )
        }
        return Result(Status.COMPLETE, output, shows.size, total, emptyList())
    }
}
