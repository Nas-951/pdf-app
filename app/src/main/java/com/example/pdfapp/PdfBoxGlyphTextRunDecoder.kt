package com.example.pdfapp.audit

import com.tom_roush.pdfbox.contentstream.PDContentStream
import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSNumber
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdfparser.PDFStreamParser
import com.tom_roush.pdfbox.util.Matrix
import java.io.ByteArrayInputStream
import java.io.InputStream

/**
 * End-to-end, read-only PAGE/FORM text-run producer. It parses each unique PDFBox scope once,
 * decodes text-show operands with PDFBox font metrics, simulates text state, then expands the
 * scope-local shows over the validated traversal visits. All budgets are per scope plus global.
 * Unsupported/ambiguous streams fail closed; this class never authorizes reconstruction.
 */
object PdfBoxGlyphTextRunDecoder {
    enum class Status { COMPLETE, INCOMPLETE, FAILED }

    data class Limits(
        val maxDecodedBytesPerScope: Long = 8L * 1024L * 1024L,
        val maxTokensPerScope: Int = 2_000_000,
        val maxPendingOperands: Int = 64,
        val maxRecordsPerScope: Int = 1_000_000,
        val maxTotalRecords: Long = 10_000_000L,
        val maxShows: Int = 100_000,
        val maxTotalGlyphs: Long = 250_000,
        val maxEncodedBytesPerShow: Int = 4 * 1024 * 1024,
        val maxGlyphsPerShow: Int = 100_000,
        val maxReasons: Int = 32
    )

    data class Result(
        val status: Status,
        val runs: List<PdfGlyphPositionAudit.TextRun>,
        val scopesDecoded: Int,
        val visitsExpanded: Int,
        val tokensVisited: Long,
        val encodedBytesRead: Long,
        val glyphsDecoded: Long,
        val reasons: List<String>
    ) { val reconstructionAuthorized: Boolean get() = false }

    private data class ScopeDecode(
        val records: List<PdfGlyphTextRunStateDecoder.Record>,
        val tokens: Int,
        val bytes: Long
    )

    fun decode(
        traversal: PdfBoxFormTextTraversalAudit.Result,
        limits: Limits = Limits()
    ): Result {
        var status = Status.COMPLETE
        val reasons = ArrayList<String>()
        fun mark(code: String, failed: Boolean = false) {
            if (failed) status = Status.FAILED else if (status == Status.COMPLETE) status = Status.INCOMPLETE
            if (reasons.size < limits.maxReasons.coerceAtLeast(0) && code !in reasons) reasons += code
        }
        fun finish(runs: List<PdfGlyphPositionAudit.TextRun> = emptyList(), scopes: Int = 0,
                   visits: Int = 0, tokens: Long = 0L, bytes: Long = 0L, glyphs: Long = 0L) =
            Result(status, if (status == Status.COMPLETE) runs else emptyList(),
                if (status == Status.COMPLETE) scopes else 0, if (status == Status.COMPLETE) visits else 0,
                if (status == Status.COMPLETE) tokens else 0L, if (status == Status.COMPLETE) bytes else 0L,
                if (status == Status.COMPLETE) glyphs else 0L, reasons.toList())

        if (limits.maxDecodedBytesPerScope < 0L || limits.maxTokensPerScope <= 0 || limits.maxPendingOperands <= 0 ||
            limits.maxRecordsPerScope < 0 || limits.maxTotalRecords < 0L || limits.maxShows < 0 ||
            limits.maxTotalGlyphs < 0L || limits.maxEncodedBytesPerShow < 0 || limits.maxGlyphsPerShow < 0 ||
            limits.maxReasons < 0) {
            mark("INVALID_LIMITS", true); return finish()
        }
        if (traversal.status != PdfBoxFormTextTraversalAudit.Status.COMPLETE || traversal.traversal == null) {
            mark("FORM_TEXT_TRAVERSAL_NOT_COMPLETE", traversal.status == PdfBoxFormTextTraversalAudit.Status.FAILED)
            return finish()
        }
        val walk = traversal.traversal
        val visits = walk.visits
        if (visits.isEmpty()) { mark("TRAVERSAL_HAS_NO_VISITS"); return finish() }

        val cache = HashMap<String, PdfGlyphTextRunStateDecoder.Result>()
        var tokensTotal = 0L
        var bytesTotal = 0L
        var glyphsTotal = 0L
        var cachedGlyphsTotal = 0L
        var recordsTotal = 0L
        var scopesDecoded = 0
        val expanded = ArrayList<PdfGlyphTextRunBuilder.ShowRecord>()

        fun decodeScope(scopeId: String): PdfGlyphTextRunStateDecoder.Result? {
            cache[scopeId]?.let { return it }
            val source = traversal.scopeSources[scopeId]
            if (source == null) { mark("SCOPE_SOURCE_MISSING:$scopeId"); return null }
            val parsed = parseScope(source.contentStream, source.resources, limits)
            if (parsed.status != Status.COMPLETE) {
                parsed.reasons.forEach { mark("$scopeId:$it", parsed.status == Status.FAILED) }
                return null
            }
            if (Long.MAX_VALUE - recordsTotal < parsed.records.size.toLong()) { mark("GLOBAL_RECORD_COUNT_OVERFLOW", true); return null }
            recordsTotal += parsed.records.size.toLong()
            if (recordsTotal > limits.maxTotalRecords) { mark("GLOBAL_RECORD_LIMIT"); return null }
            if (Long.MAX_VALUE - tokensTotal < parsed.tokens.toLong() || Long.MAX_VALUE - bytesTotal < parsed.bytes) {
                mark("GLOBAL_PARSE_COUNTER_OVERFLOW", true); return null
            }
            tokensTotal += parsed.tokens.toLong(); bytesTotal += parsed.bytes
            val decoded = PdfGlyphTextRunStateDecoder.decode(parsed.records,
                PdfGlyphTextRunStateDecoder.Limits(maxRecords = limits.maxRecordsPerScope,
                    maxShows = limits.maxShows, maxTotalGlyphs = limits.maxTotalGlyphs, maxReasons = limits.maxReasons))
            if (decoded.status != PdfGlyphTextRunStateDecoder.Status.COMPLETE) {
                decoded.reasons.forEach { mark("$scopeId:$it", decoded.status == PdfGlyphTextRunStateDecoder.Status.FAILED) }
                return null
            }
            if (Long.MAX_VALUE - cachedGlyphsTotal < decoded.glyphsChecked) {
                mark("CACHED_GLYPH_COUNT_OVERFLOW", true); return null
            }
            cachedGlyphsTotal += decoded.glyphsChecked
            if (cachedGlyphsTotal > limits.maxTotalGlyphs) {
                mark("GLOBAL_CACHED_GLYPH_LIMIT"); return null
            }
            scopesDecoded++
            cache[scopeId] = decoded
            return decoded
        }

        for ((visitIndex, visit) in visits.withIndex()) {
            val decoded = decodeScope(visit.scopeId) ?: return finish(scopes = scopesDecoded, tokens = tokensTotal, bytes = bytesTotal)
            for (show in decoded.shows) {
                if (expanded.size >= limits.maxShows) { mark("GLOBAL_SHOW_LIMIT"); return finish(scopes = scopesDecoded, tokens = tokensTotal, bytes = bytesTotal) }
                if (Long.MAX_VALUE - glyphsTotal < show.glyphs.size.toLong()) { mark("GLOBAL_GLYPH_COUNT_OVERFLOW", true); return finish() }
                glyphsTotal += show.glyphs.size.toLong()
                if (glyphsTotal > limits.maxTotalGlyphs) { mark("GLOBAL_GLYPH_LIMIT"); return finish() }
                expanded += PdfGlyphTextRunBuilder.ShowRecord(
                    visitIndex = visitIndex,
                    textMatrix = show.textMatrix,
                    fontSize = show.fontSize,
                    characterSpacing = show.characterSpacing,
                    wordSpacing = show.wordSpacing,
                    horizontalScale = show.horizontalScale,
                    rise = show.rise,
                    glyphs = show.glyphs,
                    graphicsMatrix = show.graphicsMatrix
                )
            }
        }
        val built = PdfGlyphTextRunBuilder.build(walk, expanded,
            PdfGlyphTextRunBuilder.Limits(maxShows = limits.maxShows, maxTotalGlyphs = limits.maxTotalGlyphs,
                maxGlyphsPerShow = limits.maxGlyphsPerShow, maxReasons = limits.maxReasons))
        if (built.status != PdfGlyphTextRunBuilder.Status.COMPLETE) {
            built.reasons.forEach { mark(it, built.status == PdfGlyphTextRunBuilder.Status.FAILED) }
            return finish(scopes = scopesDecoded, tokens = tokensTotal, bytes = bytesTotal, glyphs = glyphsTotal)
        }
        return finish(built.runs, scopesDecoded, visits.size, tokensTotal, bytesTotal, glyphsTotal)
    }

    private fun parseScope(stream: PDContentStream, resources: PDResources?, limits: Limits): ParseResult {
        if (resources == null) return ParseResult(Status.INCOMPLETE, emptyList(), 0, 0L, listOf("SCOPE_RESOURCES_MISSING"))
        val boundedHolder = arrayOfNulls<PdfAuditBoundedInputStream>(1)
        val parser: PDFStreamParser = try {
            val wrapper = object : PDContentStream {
                override fun getContents(): InputStream {
                    val raw = stream.getContents() ?: ByteArrayInputStream(ByteArray(0))
                    return PdfAuditBoundedInputStream(raw, limits.maxDecodedBytesPerScope).also { boundedHolder[0] = it }
                }
                override fun getResources(): PDResources? = resources
                override fun getBBox(): PDRectangle? = stream.getBBox()
                override fun getMatrix(): Matrix? = stream.getMatrix()
            }
            PDFStreamParser(wrapper)
        } catch (_: Exception) {
            return ParseResult(Status.FAILED, emptyList(), 0, 0L, listOf("PDFBOX_PARSER_INIT_FAILED"))
        }
        var status = Status.COMPLETE
        val reasons = ArrayList<String>()
        fun mark(code: String, failed: Boolean = false) {
            if (failed) status = Status.FAILED else if (status == Status.COMPLETE) status = Status.INCOMPLETE
            if (reasons.size < limits.maxReasons && code !in reasons) reasons += code
        }
        val records = ArrayList<PdfGlyphTextRunStateDecoder.Record>()
        val pending = ArrayList<COSBase>()
        var tokens = 0
        var currentFontName: String? = null
        var currentFont: PDFont? = null
        // PDF q/Q save and restore the complete graphics state, including text-state
        // parameters. Keep the resolved PDFont object in sync with the adapter-neutral
        // font resource name emitted to PdfGlyphTextRunStateDecoder.
        data class SavedFontState(val name: String?, val font: PDFont?)
        val fontStack = java.util.ArrayDeque<SavedFontState>()
        try {
            while (true) {
                val token = try { parser.parseNextToken() } catch (_: PdfAuditBoundedInputStream.LimitExceededException) {
                    mark("DECODED_BYTE_LIMIT"); break
                } catch (_: Exception) { mark("PDFBOX_PARSE_FAILED", true); break } ?: break
                tokens++
                if (tokens > limits.maxTokensPerScope) { mark("TOKEN_LIMIT"); break }
                if (token !is Operator) {
                    if (token !is COSBase) { mark("UNSUPPORTED_TOKEN"); break }
                    if (pending.size >= limits.maxPendingOperands) { mark("PENDING_OPERAND_LIMIT"); break }
                    pending += token
                    continue
                }
                val name = token.name
                if (name == "BI") { mark("INLINE_IMAGE_NOT_AUDITED"); break }
                val operands = pending.toList(); pending.clear()
                if (name == null) { mark("OPERATOR_NAME_MISSING"); break }
                fun num(i: Int): Double? = (operands.getOrNull(i) as? COSNumber)?.doubleValue()?.takeIf { it.isFinite() }
                fun nums(expected: Int): List<Double>? {
                    if (operands.size != expected) return null
                    val out = ArrayList<Double>(expected)
                    for (i in 0 until expected) out += num(i) ?: return null
                    return out
                }
                when (name) {
                    "BT", "ET", "T*" -> {
                        if (operands.isNotEmpty()) mark("${name}_OPERANDS_INVALID")
                        else records += PdfGlyphTextRunStateDecoder.Record(name)
                    }
                    "q" -> {
                        if (operands.isNotEmpty()) mark("q_OPERANDS_INVALID")
                        else {
                            fontStack.addLast(SavedFontState(currentFontName, currentFont))
                            records += PdfGlyphTextRunStateDecoder.Record("q")
                        }
                    }
                    "Q" -> {
                        if (operands.isNotEmpty()) mark("Q_OPERANDS_INVALID")
                        else if (fontStack.isEmpty()) mark("UNMATCHED_GRAPHICS_STATE_RESTORE")
                        else {
                            val saved = fontStack.removeLast()
                            currentFontName = saved.name
                            currentFont = saved.font
                            records += PdfGlyphTextRunStateDecoder.Record("Q")
                        }
                    }
                    "Tf" -> {
                        val fontName = (operands.getOrNull(0) as? COSName)?.name
                        val size = num(1)
                        if (operands.size != 2 || fontName.isNullOrBlank() || size == null) mark("TF_OPERANDS_INVALID")
                        else {
                            currentFontName = fontName
                            currentFont = try { resources.getFont(COSName.getPDFName(fontName)) } catch (_: Exception) { null }
                            if (currentFont == null || currentFont!!.isVertical || currentFont!!.subType == "Type3") mark("UNSUPPORTED_OR_MISSING_FONT")
                            else records += PdfGlyphTextRunStateDecoder.Record("Tf", listOf(size), fontId = currentFontName)
                        }
                    }
                    "Tm", "cm" -> nums(6)?.let { records += PdfGlyphTextRunStateDecoder.Record(name, it) } ?: mark("${name.uppercase()}_OPERANDS_INVALID")
                    "Td", "TD" -> nums(2)?.let { records += PdfGlyphTextRunStateDecoder.Record(name, it) } ?: mark("${name}_OPERANDS_INVALID")
                    "Tc", "Tw", "Tz", "TL", "Ts" -> nums(1)?.let { records += PdfGlyphTextRunStateDecoder.Record(name, it) } ?: mark("${name}_OPERANDS_INVALID")
                    "Tj", "TJ", "'", "\"" -> {
                        val font = currentFont
                        if (font == null || currentFontName == null) { mark("TEXT_SHOW_WITHOUT_FONT"); continue }
                        val op = when (name) { "Tj" -> PdfBoxGlyphTextShowAdapter.Operator.Tj; "TJ" -> PdfBoxGlyphTextShowAdapter.Operator.TJ; "'" -> PdfBoxGlyphTextShowAdapter.Operator.Quote; else -> PdfBoxGlyphTextShowAdapter.Operator.DoubleQuote }
                        val show = PdfBoxGlyphTextShowAdapter.audit(op, operands, font,
                            PdfBoxGlyphTextShowAdapter.Limits(maxEncodedBytes = limits.maxEncodedBytesPerShow, maxGlyphs = limits.maxGlyphsPerShow, maxReasons = limits.maxReasons))
                        if (show.status != PdfBoxGlyphTextShowAdapter.Status.COMPLETE) {
                            show.reasons.forEach { mark("TEXT_SHOW_$it", show.status == PdfBoxGlyphTextShowAdapter.Status.FAILED) }
                        } else records += PdfGlyphTextRunStateDecoder.Record(name, fontId = currentFontName,
                            glyphs = show.glyphs, wordSpacing = show.wordSpacing, characterSpacing = show.characterSpacing)
                    }
                    // Explicitly recognized operators that do not alter the text state tracked
                    // here. Their geometry, resources, images and paint semantics are handled by
                    // independent audits. ExtGState (gs) is deliberately NOT whitelisted because
                    // an ExtGState can alter the active font/text state. Never silently discard an
                    // unknown operator: it may change text interpretation or invalidate assumptions.
                    "w", "J", "j", "M", "d", "ri", "i",
                    "CS", "cs", "SC", "SCN", "sc", "scn", "G", "g", "RG", "rg",
                    "K", "k", "m", "l", "c", "v", "y", "h", "re", "S", "s",
                    "f", "F", "f*", "B", "B*", "b", "b*", "n", "W", "W*", "Do",
                    "sh", "BMC", "BDC", "EMC", "MP", "DP", "BX", "EX" -> Unit
                    else -> mark("UNSUPPORTED_OPERATOR_${name.take(24)}")
                }
                if (records.size > limits.maxRecordsPerScope) { mark("RECORD_LIMIT"); break }
            }
            if (pending.isNotEmpty() && status == Status.COMPLETE) mark("TRAILING_OPERANDS_WITHOUT_OPERATOR")
            if (fontStack.isNotEmpty() && status == Status.COMPLETE) mark("UNCLOSED_GRAPHICS_STATE_SAVE")
        } finally {
            try { boundedHolder[0]?.close() } catch (_: Exception) { }
        }
        val bounded = boundedHolder[0]
        if (bounded?.limitExceeded == true) mark("DECODED_BYTE_LIMIT")
        if (bounded?.reachedUnderlyingEof != true && status == Status.COMPLETE) mark("STREAM_END_NOT_CONFIRMED")
        return if (status == Status.COMPLETE) ParseResult(status, records.toList(), tokens, bounded?.bytesDelivered ?: 0L, emptyList())
        else ParseResult(status, emptyList(), tokens, bounded?.bytesDelivered ?: 0L, reasons.toList())
    }

    private data class ParseResult(val status: Status, val records: List<PdfGlyphTextRunStateDecoder.Record>,
                                   val tokens: Int, val bytes: Long, val reasons: List<String>)
}
