package com.example.pdfapp.audit

/**
 * Bounded, adapter-neutral simulation of PDF text positioning state.
 * Widths and TJ adjustments are normalized inputs supplied by a future bounded parser.
 * This class never decodes PDF strings, reads streams, renders glyphs, or authorizes reconstruction.
 */
object PdfTextPositionAudit {
    enum class Status { COMPLETE, INCOMPLETE, FAILED }
    enum class Op { BT, ET, Tf, Tm, Td, TD, Tstar, Tc, Tw, Tz, TL, Ts, Tj, TJ, Quote, DoubleQuote, OTHER }

    data class Record(
        val op: Op,
        val operandCount: Int = 0,
        val numbers: List<Double> = emptyList(),
        val fontId: String? = null,
        val glyphAdvanceThousandths: Double = 0.0,
        val glyphCount: Int = 0,
        val wordSpaceCount: Int = 0,
        val tjAdjustmentsThousandths: List<Double> = emptyList()
    )

    data class Limits(
        val maxRecords: Int = 2_000_000,
        val maxNumbersPerRecord: Int = 16,
        val maxTjAdjustmentsPerRecord: Int = 1_000_000,
        val maxGlyphsPerRecord: Int = 1_000_000,
        val maxReasons: Int = 32,
        val maxAbsCoordinate: Double = 1.0e12
    )

    data class Position(val x: Double, val y: Double)
    data class Result(
        val status: Status,
        val recordsChecked: Int,
        val textObjects: Int,
        val shownStrings: Int,
        val finalPosition: Position?,
        val reasons: List<String>
    ) {
        val reconstructionAuthorized: Boolean get() = false
    }

    fun audit(records: List<Record>, knownFontIds: Set<String>, limits: Limits = Limits()): Result {
        if (limits.maxRecords < 0 || limits.maxNumbersPerRecord < 0 ||
            limits.maxTjAdjustmentsPerRecord < 0 || limits.maxGlyphsPerRecord < 0 ||
            limits.maxReasons < 0 || !limits.maxAbsCoordinate.isFinite() || limits.maxAbsCoordinate <= 0.0
        ) return result(Status.FAILED, listOf("INVALID_LIMITS"))
        if (records.size > limits.maxRecords) return result(Status.INCOMPLETE, listOf("RECORD_LIMIT"))

        var status = Status.COMPLETE
        val reasons = ArrayList<String>()
        fun mark(code: String, failed: Boolean = false) {
            if (failed) status = Status.FAILED else if (status == Status.COMPLETE) status = Status.INCOMPLETE
            if (reasons.size < limits.maxReasons && code !in reasons) reasons += code
        }
        fun validNumber(v: Double) = v.isFinite()
        fun bounded(v: Double): Boolean = validNumber(v) && kotlin.math.abs(v) <= limits.maxAbsCoordinate

        var inText = false
        var objects = 0
        var shown = 0
        var fontId: String? = null
        var fontSize = 0.0
        var charSpace = 0.0
        var wordSpace = 0.0
        var horizontalScale = 1.0
        var leading = 0.0
        var rise = 0.0
        var a = 1.0; var b = 0.0; var c = 0.0; var d = 1.0; var e = 0.0; var f = 0.0
        var la = 1.0; var lb = 0.0; var lc = 0.0; var ld = 1.0; var le = 0.0; var lf = 0.0

        fun moveLine(tx: Double, ty: Double) {
            le += tx * la + ty * lc
            lf += tx * lb + ty * ld
            a = la; b = lb; c = lc; d = ld; e = le; f = lf
        }
        fun showAdvance(widthThousandths: Double, glyphs: Int, spaces: Int, tj: List<Double>): Double? {
            if (!widthThousandths.isFinite() || glyphs < 0 || spaces < 0 ||
                glyphs > limits.maxGlyphsPerRecord || tj.size > limits.maxTjAdjustmentsPerRecord ||
                tj.any { !it.isFinite() }
            ) return null
            var advance = widthThousandths * fontSize / 1000.0
            advance += glyphs * charSpace
            advance += spaces * wordSpace
            for (adjustment in tj) advance -= adjustment * fontSize / 1000.0
            advance *= horizontalScale
            return advance.takeIf { bounded(it) }
        }

        for (r in records) {
            if (r.operandCount < 0 || r.numbers.size > limits.maxNumbersPerRecord ||
                r.numbers.any { !validNumber(it) } || r.tjAdjustmentsThousandths.size > limits.maxTjAdjustmentsPerRecord ||
                r.glyphCount < 0 || r.wordSpaceCount < 0 || r.glyphCount > limits.maxGlyphsPerRecord
            ) mark("RECORD_DATA_LIMIT")
            when (r.op) {
                Op.BT -> {
                    if (r.operandCount != 0 || inText) mark("INVALID_BT_SEQUENCE")
                    inText = true; objects++
                    // PDF text-state parameters persist across BT/ET; only the text matrices reset.
                    a = 1.0; b = 0.0; c = 0.0; d = 1.0; e = 0.0; f = 0.0
                    la = 1.0; lb = 0.0; lc = 0.0; ld = 1.0; le = 0.0; lf = 0.0
                }
                Op.ET -> { if (r.operandCount != 0 || !inText) mark("INVALID_ET_SEQUENCE"); inText = false }
                Op.Tf -> {
                    if (!inText || r.operandCount != 2 || r.fontId.isNullOrBlank() || r.fontId !in knownFontIds || r.numbers.size != 1) mark("INVALID_FONT_STATE")
                    else { fontId = r.fontId; fontSize = r.numbers[0]; if (fontSize <= 0.0) mark("INVALID_FONT_SIZE") }
                }
                Op.Tm -> {
                    if (!inText || r.operandCount != 6 || r.numbers.size != 6) mark("INVALID_TEXT_MATRIX")
                    else {
                        if (r.numbers.any { !bounded(it) }) mark("TEXT_MATRIX_OUT_OF_BOUNDS")
                        la = r.numbers[0]; lb = r.numbers[1]; lc = r.numbers[2]; ld = r.numbers[3]; le = r.numbers[4]; lf = r.numbers[5]
                        a = la; b = lb; c = lc; d = ld; e = le; f = lf
                    }
                }
                Op.Td, Op.TD -> {
                    if (!inText || r.operandCount != 2 || r.numbers.size != 2) mark("INVALID_TEXT_MOVE")
                    else { if (r.op == Op.TD) leading = -r.numbers[1]; moveLine(r.numbers[0], r.numbers[1]) }
                }
                Op.Tstar -> { if (!inText || r.operandCount != 0) mark("INVALID_NEXT_LINE"); else moveLine(0.0, -leading) }
                Op.Tc, Op.Tw, Op.Tz, Op.TL, Op.Ts -> {
                    if (!inText || r.operandCount != 1 || r.numbers.size != 1) mark("INVALID_TEXT_PARAMETER")
                    else when (r.op) {
                        Op.Tc -> charSpace = r.numbers[0]
                        Op.Tw -> wordSpace = r.numbers[0]
                        Op.Tz -> { if (r.numbers[0] <= 0.0) mark("INVALID_HORIZONTAL_SCALE") else horizontalScale = r.numbers[0] / 100.0 }
                        Op.TL -> leading = r.numbers[0]
                        Op.Ts -> rise = r.numbers[0]
                        else -> Unit
                    }
                }
                Op.Tj, Op.TJ, Op.Quote, Op.DoubleQuote -> {
                    if (!inText || fontId == null || fontSize <= 0.0) mark("TEXT_SHOW_WITHOUT_FONT")
                    else {
                        val expected = when (r.op) { Op.DoubleQuote -> 3; else -> 1 }
                        if (r.operandCount != expected) mark("INVALID_TEXT_SHOW_OPERANDS")
                        if (r.op == Op.DoubleQuote) {
                            if (r.numbers.size != 2) mark("INVALID_DOUBLE_QUOTE_SPACING")
                            else { wordSpace = r.numbers[0]; charSpace = r.numbers[1] }
                        }
                        if (r.op == Op.Quote || r.op == Op.DoubleQuote) moveLine(0.0, -leading)
                        val adjustmentList = if (r.op == Op.TJ) r.tjAdjustmentsThousandths else emptyList()
                        val advance = showAdvance(r.glyphAdvanceThousandths, r.glyphCount, r.wordSpaceCount, adjustmentList)
                        if (advance == null) mark("TEXT_ADVANCE_INVALID")
                        else {
                            e += advance * a
                            f += advance * b
                            shown++
                            if (!bounded(e) || !bounded(f)) mark("TEXT_POSITION_OUT_OF_BOUNDS")
                        }
                    }
                }
                Op.OTHER -> Unit
            }
        }
        if (inText) mark("UNCLOSED_TEXT_OBJECT")
        if (!bounded(e + c * rise) || !bounded(f + d * rise)) mark("FINAL_TEXT_POSITION_OUT_OF_BOUNDS")
        val complete = status == Status.COMPLETE
        return Result(status, if (complete) records.size else 0, if (complete) objects else 0,
            if (complete) shown else 0, if (complete) Position(e + c * rise, f + d * rise) else null, reasons.toList())
    }

    private fun result(status: Status, reasons: List<String>) = Result(status, 0, 0, 0, null, reasons)
}
