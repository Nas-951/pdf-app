package com.example.pdfapp.audit

/**
 * Bounded, adapter-neutral decoder of PDF text-state operators into per-show snapshots.
 * Encoded PDF strings and font metrics must be decoded by a bounded PDFBox adapter first.
 * This class captures the text matrix and text parameters at each show; it never edits a PDF.
 */
object PdfGlyphTextRunStateDecoder {
    enum class Status { COMPLETE, INCOMPLETE, FAILED }

    data class Record(
        val operator: String,
        val numbers: List<Double> = emptyList(),
        val fontId: String? = null,
        val glyphs: List<PdfGlyphPositionAudit.GlyphInput> = emptyList(),
        val wordSpacing: Double? = null,
        val characterSpacing: Double? = null
    )

    data class Show(
        val textMatrix: PdfFormTextTraversalAudit.Matrix,
        val fontId: String,
        val fontSize: Double,
        val characterSpacing: Double,
        val wordSpacing: Double,
        val horizontalScale: Double,
        val rise: Double,
        val glyphs: List<PdfGlyphPositionAudit.GlyphInput>,
        /** Scope-local graphics CTM at this text-show operation, including cm and q/Q. */
        val graphicsMatrix: PdfFormTextTraversalAudit.Matrix = PdfFormTextTraversalAudit.Matrix.IDENTITY
    )

    data class Limits(
        val maxRecords: Int = 2_000_000,
        val maxShows: Int = 100_000,
        val maxTotalGlyphs: Long = 250_000,
        val maxAbsValue: Double = 1.0e12,
        val maxReasons: Int = 32
    )

    data class Result(
        val status: Status,
        val shows: List<Show>,
        val recordsChecked: Int,
        val glyphsChecked: Long,
        val reasons: List<String>
    ) { val reconstructionAuthorized: Boolean get() = false }

    fun decode(records: List<Record>, limits: Limits = Limits()): Result {
        fun failed(code: String, status: Status = Status.INCOMPLETE) = Result(status, emptyList(), 0, 0L, listOf(code).take(limits.maxReasons.coerceAtLeast(0)))
        if (limits.maxRecords < 0 || limits.maxShows < 0 || limits.maxTotalGlyphs < 0 || limits.maxReasons < 0 ||
            !limits.maxAbsValue.isFinite() || limits.maxAbsValue <= 0.0) return failed("INVALID_LIMITS", Status.FAILED)
        if (records.size > limits.maxRecords) return failed("RECORD_LIMIT")
        fun valid(v: Double) = v.isFinite() && kotlin.math.abs(v) <= limits.maxAbsValue
        var inText = false
        var font: String? = null
        var fontSize = 0.0
        var tc = 0.0; var tw = 0.0; var tz = 1.0; var leading = 0.0; var rise = 0.0
        var la = 1.0; var lb = 0.0; var lc = 0.0; var ld = 1.0; var le = 0.0; var lf = 0.0
        var a = 1.0; var b = 0.0; var c = 0.0; var d = 1.0; var e = 0.0; var f = 0.0
        var glyphTotal = 0L
        data class SavedTextState(val font: String?, val fontSize: Double, val tc: Double, val tw: Double,
                                  val tz: Double, val leading: Double, val rise: Double,
                                  val graphicsMatrix: PdfFormTextTraversalAudit.Matrix)
        val graphicsStack = java.util.ArrayDeque<SavedTextState>()
        var graphicsMatrix = PdfFormTextTraversalAudit.Matrix.IDENTITY
        val shows = ArrayList<Show>()
        fun moveLine(x: Double, y: Double) {
            le += x * la + y * lc; lf += x * lb + y * ld
            a = la; b = lb; c = lc; d = ld; e = le; f = lf
        }
        fun invalid(code: String) = failed(code)
        for (r in records) {
            if (r.numbers.any { !valid(it) } || r.glyphs.any { !valid(it.advanceThousandths) || !valid(it.tjAdjustmentAfterThousandths) }) return invalid("NONFINITE_OR_OUT_OF_RANGE_INPUT")
            when (r.operator) {
                "BT" -> { if (inText || r.numbers.isNotEmpty()) return invalid("INVALID_BT"); inText = true; a=1.0;b=0.0;c=0.0;d=1.0;e=0.0;f=0.0;la=1.0;lb=0.0;lc=0.0;ld=1.0;le=0.0;lf=0.0 }
                "ET" -> { if (!inText || r.numbers.isNotEmpty()) return invalid("INVALID_ET"); inText = false }
                "Tf" -> { if (!inText || r.fontId.isNullOrBlank() || r.numbers.size != 1 || r.numbers[0] <= 0.0) return invalid("INVALID_TF"); font=r.fontId; fontSize=r.numbers[0] }
                "Tm" -> { if (!inText || r.numbers.size != 6) return invalid("INVALID_TM"); la=r.numbers[0];lb=r.numbers[1];lc=r.numbers[2];ld=r.numbers[3];le=r.numbers[4];lf=r.numbers[5];a=la;b=lb;c=lc;d=ld;e=le;f=lf }
                "Td", "TD" -> { if (!inText || r.numbers.size != 2) return invalid("INVALID_TD"); if(r.operator=="TD") leading=-r.numbers[1];moveLine(r.numbers[0],r.numbers[1]) }
                "T*" -> { if (!inText || r.numbers.isNotEmpty()) return invalid("INVALID_TSTAR");moveLine(0.0,-leading) }
                "Tc", "Tw", "Tz", "TL", "Ts" -> { if (!inText || r.numbers.size != 1) return invalid("INVALID_TEXT_PARAMETER"); when(r.operator){"Tc"->tc=r.numbers[0];"Tw"->tw=r.numbers[0];"Tz"->{if(r.numbers[0]<=0.0)return invalid("INVALID_TZ");tz=r.numbers[0]/100.0};"TL"->leading=r.numbers[0];"Ts"->rise=r.numbers[0]} }
                "Tj", "TJ", "'", "\"" -> {
                    if (!inText || font == null || fontSize <= 0.0 ) return invalid("TEXT_SHOW_WITHOUT_VALID_FONT_OR_GLYPHS")
                    if (r.operator == "\"") { val w=r.wordSpacing ?: return invalid("DOUBLE_QUOTE_WORD_SPACING_MISSING"); val ch=r.characterSpacing ?: return invalid("DOUBLE_QUOTE_CHAR_SPACING_MISSING"); if(!valid(w)||!valid(ch))return invalid("DOUBLE_QUOTE_SPACING_INVALID");tw=w;tc=ch }
                    if (r.operator == "'" || r.operator == "\"") moveLine(0.0,-leading)
                    if (shows.size >= limits.maxShows) return invalid("SHOW_LIMIT")
                    if (Long.MAX_VALUE-glyphTotal < r.glyphs.size.toLong()) return failed("GLYPH_COUNT_OVERFLOW",Status.FAILED)
                    glyphTotal += r.glyphs.size
                    if (glyphTotal > limits.maxTotalGlyphs) return invalid("TOTAL_GLYPH_LIMIT")
                    shows += Show(PdfFormTextTraversalAudit.Matrix(a,b,c,d,e,f),font,fontSize,tc,tw,tz,rise,r.glyphs.toList(),graphicsMatrix)
                    var advance = 0.0
                    for (g in r.glyphs) { advance += (g.advanceThousandths*fontSize/1000.0 + tc + (if(g.isWordSpace)tw else 0.0) - g.tjAdjustmentAfterThousandths*fontSize/1000.0)*tz }
                    if (!valid(advance)) return invalid("TEXT_ADVANCE_INVALID")
                    e += advance*a; f += advance*b
                    if (!valid(e)||!valid(f)) return invalid("TEXT_MATRIX_OVERFLOW")
                }
                "q" -> graphicsStack.addLast(SavedTextState(font, fontSize, tc, tw, tz, leading, rise, graphicsMatrix))
                "Q" -> {
                    if (graphicsStack.isEmpty()) return invalid("UNMATCHED_GRAPHICS_STATE_RESTORE")
                    val saved = graphicsStack.removeLast()
                    font = saved.font; fontSize = saved.fontSize; tc = saved.tc; tw = saved.tw
                    tz = saved.tz; leading = saved.leading; rise = saved.rise
                    graphicsMatrix = saved.graphicsMatrix
                }
                "cm" -> {
                    if (r.numbers.size != 6) return invalid("INVALID_CM_OPERANDS")
                    val m = PdfFormTextTraversalAudit.Matrix(r.numbers[0],r.numbers[1],r.numbers[2],r.numbers[3],r.numbers[4],r.numbers[5])
                    val next = graphicsMatrix.compose(m)
                    if (next.values().any { !valid(it) }) return invalid("CM_MATRIX_OVERFLOW")
                    graphicsMatrix = next
                }
                "Q*", "q*", "w", "J", "j", "M", "d", "ri", "i", "gs", "CS", "cs", "SC", "SCN", "sc", "scn", "G", "g", "RG", "rg", "K", "k", "m", "l", "c", "v", "y", "h", "re", "S", "s", "f", "F", "f*", "B", "B*", "b", "b*", "n", "W", "W*", "Do" -> Unit
                else -> return invalid("UNSUPPORTED_OPERATOR_${r.operator.take(24)}")
            }
        }
        if (inText) return invalid("UNCLOSED_TEXT_OBJECT")
        if (graphicsStack.isNotEmpty()) return invalid("UNCLOSED_GRAPHICS_STATE_SAVE")
        return Result(Status.COMPLETE,shows,records.size,glyphTotal,emptyList())
    }
}
