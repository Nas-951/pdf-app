package com.example.pdfapp.audit

import com.tom_roush.pdfbox.contentstream.PDContentStream
import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSNumber
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import com.tom_roush.pdfbox.pdfparser.PDFStreamParser
import com.tom_roush.pdfbox.util.Matrix
import java.io.ByteArrayInputStream
import java.io.InputStream

/**
 * Bounded, read-only PDFBox adapter for text operators in one page content stream.
 * It extracts encoded glyph widths from PDFont directly; it never converts PDF text to String.
 * Vertical and Type 3 fonts are deliberately reported as incomplete in this first adapter.
 */
object PdfBoxTextPositionPageAudit {
    data class Limits(
        val maxDecodedBytes: Long = 8L * 1024L * 1024L,
        val maxTokens: Int = 2_000_000,
        val maxPendingOperands: Int = 64,
        val maxTextBytesPerOperator: Long = 4L * 1024L * 1024L,
        val maxTextArrayItems: Int = 100_000,
        val maxGlyphsPerOperator: Int = 1_000_000,
        val maxTjAdjustmentsPerOperator: Int = 100_000,
        val maxReasons: Int = 32
    )

    enum class Status { COMPLETE, INCOMPLETE, FAILED }
    data class Result(
        val status: Status,
        val decodedBytes: Long,
        val tokensVisited: Int,
        val textOperatorsVisited: Int,
        val positionAudit: PdfTextPositionAudit.Result?,
        val reasons: List<String>
    ) {
        val reconstructionAuthorized: Boolean get() = false
    }

    /** Page entry point retained for existing callers. */
    fun audit(page: PDPage, limits: Limits = Limits()): Result =
        audit(page as PDContentStream, page.resources, limits)

    /**
     * Audits either a page or a Form XObject content stream using that scope's own resources.
     * The caller is responsible for supplying the exact resource dictionary belonging to the
     * scope; inherited page resources must not be substituted for a Form's local resources.
     */
    fun audit(contentStream: PDContentStream, resources: PDResources?, limits: Limits = Limits()): Result {
        if (limits.maxDecodedBytes < 0L || limits.maxTokens <= 0 || limits.maxPendingOperands <= 0 ||
            limits.maxTextBytesPerOperator < 0L || limits.maxTextArrayItems < 0 ||
            limits.maxGlyphsPerOperator < 0 || limits.maxTjAdjustmentsPerOperator < 0 || limits.maxReasons < 0
        ) return result(Status.FAILED, listOf("INVALID_LIMITS"))

        var bounded: PdfAuditBoundedInputStream? = null
        var status = Status.COMPLETE
        var tokensVisited = 0
        var textOperatorsVisited = 0
        val reasons = ArrayList<String>()
        fun mark(code: String, failed: Boolean = false) {
            if (failed) status = Status.FAILED
            else if (status == Status.COMPLETE) status = Status.INCOMPLETE
            if (reasons.size < limits.maxReasons && code !in reasons) reasons += code
        }
        fun finish(): Result = Result(status, bounded?.bytesDelivered ?: 0L, tokensVisited,
            textOperatorsVisited, null, reasons.toList())

        if (resources == null) return result(Status.INCOMPLETE, listOf("SCOPE_RESOURCES_MISSING"))

        val fontCache = HashMap<String, PDFont?>()
        fun resolveFont(name: String): PDFont? {
            if (fontCache.containsKey(name)) return fontCache[name]
            val font = try { resources.getFont(COSName.getPDFName(name)) } catch (_: Exception) { null }
            fontCache[name] = font
            return font
        }

        fun measure(font: PDFont, bytes: ByteArray): PdfTextPositionAuditAdapter.TextMetrics? {
            if (font.isVertical || font is PDType0Font && font.isVertical || font.subType == "Type3") return null
            if (bytes.size.toLong() > limits.maxTextBytesPerOperator) return null
            val input = ByteArrayInputStream(bytes)
            var width = 0.0
            var glyphs = 0
            var spaces = 0
            try {
                while (input.available() > 0) {
                    if (glyphs >= limits.maxGlyphsPerOperator) return null
                    val before = input.available()
                    val code = font.readCode(input)
                    if (code < 0 || input.available() >= before) return null
                    val glyphWidth = font.getWidth(code).toDouble()
                    if (!glyphWidth.isFinite()) return null
                    width += glyphWidth
                    if (!width.isFinite()) return null
                    // PDF word spacing applies to the single-byte SPACE code for simple horizontal fonts.
                    if (font !is PDType0Font && code == 32) spaces++
                    glyphs++
                }
            } catch (_: Exception) {
                return null
            }
            return PdfTextPositionAuditAdapter.TextMetrics(width, glyphs, spaces)
        }

        val fontProvider = object : PdfTextPositionAuditAdapter.FontMetricsProvider {
            override fun isKnownFont(resourceName: String): Boolean = resolveFont(resourceName) != null
            override fun measure(resourceName: String, encodedText: ByteArray): PdfTextPositionAuditAdapter.TextMetrics? {
                val font = resolveFont(resourceName) ?: return null
                return measure(font, encodedText)
            }
        }

        val parser: PDFStreamParser
        try {
            val content = object : PDContentStream {
                override fun getContents(): InputStream {
                    val source = contentStream.contents ?: ByteArrayInputStream(ByteArray(0))
                    return PdfAuditBoundedInputStream(source, limits.maxDecodedBytes).also { bounded = it }
                }
                override fun getResources(): PDResources? = resources
                override fun getBBox(): PDRectangle? = contentStream.bBox
                override fun getMatrix(): Matrix? = contentStream.matrix
            }
            parser = PDFStreamParser(content)
        } catch (_: Exception) {
            mark("PDFBOX_TEXT_PARSER_INIT_FAILED", true)
            try { bounded?.close() } catch (_: Exception) { /* preserve audit result */ }
            return finish()
        }

        var currentFontName: String? = null
        val tokens = sequence {
            val pending = ArrayList<COSBase>(8)
            while (true) {
                val next = try { parser.parseNextToken() } catch (_: PdfAuditBoundedInputStream.LimitExceededException) {
                    mark("DECODED_BYTE_LIMIT"); break
                } catch (_: Exception) {
                    mark("PDFBOX_TEXT_PARSE_FAILED", true); break
                } ?: break
                tokensVisited++
                if (tokensVisited > limits.maxTokens) { mark("TOKEN_LIMIT"); break }
                when (next) {
                    is Operator -> {
                        val name = next.name
                        if (name == null) { mark("OPERATOR_NAME_MISSING"); pending.clear(); continue }
                        if (name == "BI") {
                            // Do not request another token: PDFBox may decode/materialize inline image data.
                            mark("INLINE_IMAGE_NOT_AUDITED")
                            break
                        }
                        val operands = pending.toList()
                        pending.clear()
                        val op = when (name) {
                            "BT" -> PdfTextPositionAuditAdapter.Operator.BT
                            "ET" -> PdfTextPositionAuditAdapter.Operator.ET
                            "Tf" -> PdfTextPositionAuditAdapter.Operator.Tf
                            "Tm" -> PdfTextPositionAuditAdapter.Operator.Tm
                            "Td" -> PdfTextPositionAuditAdapter.Operator.Td
                            "TD" -> PdfTextPositionAuditAdapter.Operator.TD
                            "T*" -> PdfTextPositionAuditAdapter.Operator.Tstar
                            "Tc" -> PdfTextPositionAuditAdapter.Operator.Tc
                            "Tw" -> PdfTextPositionAuditAdapter.Operator.Tw
                            "Tz" -> PdfTextPositionAuditAdapter.Operator.Tz
                            "TL" -> PdfTextPositionAuditAdapter.Operator.TL
                            "Ts" -> PdfTextPositionAuditAdapter.Operator.Ts
                            "Tj" -> PdfTextPositionAuditAdapter.Operator.Tj
                            "TJ" -> PdfTextPositionAuditAdapter.Operator.TJ
                            "'" -> PdfTextPositionAuditAdapter.Operator.Quote
                            "\"" -> PdfTextPositionAuditAdapter.Operator.DoubleQuote
                            else -> PdfTextPositionAuditAdapter.Operator.OTHER
                        }
                        val textOp = op == PdfTextPositionAuditAdapter.Operator.Tj ||
                            op == PdfTextPositionAuditAdapter.Operator.TJ ||
                            op == PdfTextPositionAuditAdapter.Operator.Quote ||
                            op == PdfTextPositionAuditAdapter.Operator.DoubleQuote
                        if (textOp) textOperatorsVisited++
                        val numbers = operands.filterIsInstance<COSNumber>().map { it.doubleValue() }
                        val fontName = if (op == PdfTextPositionAuditAdapter.Operator.Tf)
                            (operands.getOrNull(0) as? COSName)?.name else null
                        var metrics: PdfTextPositionAuditAdapter.TextMetrics? = null
                        var encoded: ByteArray? = null
                        var arrayItems = 0
                        if (op == PdfTextPositionAuditAdapter.Operator.TJ) {
                            val array = operands.singleOrNull() as? COSArray
                            if (array == null) mark("TJ_ARRAY_SHAPE_INVALID")
                            else {
                                arrayItems = array.size()
                                if (arrayItems > limits.maxTextArrayItems) mark("TJ_ARRAY_ITEM_LIMIT")
                                else {
                                    // The active font is tracked from the most recent Tf in this stream.
                                    val resolved = currentFontName?.let(::resolveFont)
                                    if (resolved == null) mark("TEXT_FONT_UNAVAILABLE")
                                    else if (resolved.isVertical || resolved.subType == "Type3") mark("UNSUPPORTED_TEXT_FONT_MODE")
                                    else {
                                        var width = 0.0; var glyphCount = 0; var wordCount = 0
                                        val adjustments = ArrayList<Double>()
                                        var totalBytes = 0L
                                        for (i in 0 until array.size()) {
                                            when (val item = array.getObject(i)) {
                                                is COSString -> {
                                                    val bytes = item.bytes
                                                    totalBytes += bytes.size.toLong()
                                                    if (totalBytes > limits.maxTextBytesPerOperator) { mark("TEXT_BYTE_LIMIT"); break }
                                                    val part = measure(resolved, bytes)
                                                    if (part == null) { mark("TEXT_GLYPH_METRICS_UNAVAILABLE"); break }
                                                    width += part.advanceThousandths
                                                    glyphCount += part.glyphCount
                                                    wordCount += part.wordSpaceCount
                                                    if (glyphCount > limits.maxGlyphsPerOperator) { mark("TEXT_GLYPH_LIMIT"); break }
                                                }
                                                is COSNumber -> {
                                                    if (adjustments.size >= limits.maxTjAdjustmentsPerOperator) { mark("TJ_ADJUSTMENT_LIMIT"); break }
                                                    adjustments += item.doubleValue()
                                                }
                                                else -> { mark("TJ_ITEM_TYPE_UNSUPPORTED"); break }
                                            }
                                        }
                                        if (status == Status.COMPLETE) metrics = PdfTextPositionAuditAdapter.TextMetrics(width, glyphCount, wordCount, adjustments)
                                    }
                                }
                            }
                        } else if (textOp) {
                            val textOperandIndex = if (op == PdfTextPositionAuditAdapter.Operator.DoubleQuote) 2 else 0
                            val string = operands.getOrNull(textOperandIndex) as? COSString
                            if (string == null) mark("TEXT_STRING_OPERAND_INVALID")
                            else {
                                encoded = string.bytes
                                if (encoded!!.size.toLong() > limits.maxTextBytesPerOperator) mark("TEXT_BYTE_LIMIT")
                            }
                        }
                        if (op == PdfTextPositionAuditAdapter.Operator.Tf) {
                            currentFontName = fontName
                            if (fontName == null || resolveFont(fontName) == null) mark("TEXT_FONT_UNRESOLVED")
                            else {
                                val font = resolveFont(fontName)!!
                                if (font.isVertical || font.subType == "Type3") mark("UNSUPPORTED_TEXT_FONT_MODE")
                            }
                        }
                        yield(PdfTextPositionAuditAdapter.Token(
                            operator = op,
                            operandCount = operands.size,
                            numbers = numbers,
                            fontResourceName = fontName,
                            encodedText = encoded,
                            textArrayItemCount = arrayItems,
                            metrics = metrics
                        ))
                    }
                    is COSBase -> {
                        if (pending.size >= limits.maxPendingOperands) { mark("PENDING_OPERAND_LIMIT"); break }
                        pending += next
                    }
                    else -> { mark("UNSUPPORTED_PARSER_TOKEN"); break }
                }
            }
            if (pending.isNotEmpty() && status == Status.COMPLETE) mark("TRAILING_OPERANDS_WITHOUT_OPERATOR")
        }

        val adapterResult = try {
            PdfTextPositionAuditAdapter.adaptAndAudit(
                tokens.asIterable(),
                fontProvider,
                PdfTextPositionAuditAdapter.Limits(
                    maxTokens = limits.maxTokens,
                    maxNumbersPerToken = 16,
                    maxTextBytesPerToken = limits.maxTextBytesPerOperator,
                    maxTextArrayItems = limits.maxTextArrayItems,
                    maxTjAdjustmentsPerToken = limits.maxTjAdjustmentsPerOperator,
                    maxGlyphsPerToken = limits.maxGlyphsPerOperator,
                    maxReasons = limits.maxReasons
                )
            )
        } catch (_: Exception) {
            mark("TEXT_ADAPTER_FAILED", true)
            null
        } finally {
            try { bounded?.close() } catch (_: Exception) { /* preserve audit result */ }
        }
        if (bounded?.limitExceeded == true) mark("DECODED_BYTE_LIMIT")
        if (bounded?.reachedUnderlyingEof != true && status == Status.COMPLETE) mark("STREAM_END_NOT_CONFIRMED")
        if (adapterResult == null) return finish()
        if (adapterResult.status != PdfTextPositionAudit.Status.COMPLETE) {
            adapterResult.reasons.forEach { mark(it, adapterResult.status == PdfTextPositionAudit.Status.FAILED) }
        }
        if (status != Status.COMPLETE || adapterResult.audit == null) return finish()
        return Result(Status.COMPLETE, bounded?.bytesDelivered ?: 0L, tokensVisited,
            textOperatorsVisited, adapterResult.audit, emptyList())
    }

    private fun result(status: Status, reasons: List<String>) = Result(status, 0L, 0, 0, null, reasons)
}
