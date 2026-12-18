package com.example.pdfapp.audit

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSNumber
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.pdmodel.font.PDFont

/**
 * Bounded adapter from PDFBox text-show operator operands (Tj, TJ, ', ") to
 * normalized per-glyph inputs. It does not interpret text state or calculate positions.
 * All partial glyph lists are discarded on any malformed operand or limit failure.
 */
object PdfBoxGlyphTextShowAdapter {
    enum class Status { COMPLETE, INCOMPLETE, FAILED }
    enum class Operator { Tj, TJ, Quote, DoubleQuote }

    data class Limits(
        val maxArrayItems: Int = 100_000,
        val maxEncodedBytes: Int = 4 * 1024 * 1024,
        val maxGlyphs: Int = 100_000,
        val maxAbsSpacingOperand: Double = 1.0e9,
        val maxReasons: Int = 16
    )

    data class Result(
        val status: Status,
        val glyphs: List<PdfGlyphPositionAudit.GlyphInput>,
        /** Only populated for the PDF double-quote operator; these values update Tw and Tc. */
        val wordSpacing: Double?,
        val characterSpacing: Double?,
        val encodedBytesRead: Long,
        val reasons: List<String>
    ) {
        val reconstructionAuthorized: Boolean get() = false
    }

    fun audit(operator: Operator, operands: List<COSBase>, font: PDFont, limits: Limits = Limits()): Result {
        if (limits.maxArrayItems < 0 || limits.maxEncodedBytes < 0 || limits.maxGlyphs < 0 ||
            limits.maxReasons < 0 || !limits.maxAbsSpacingOperand.isFinite() || limits.maxAbsSpacingOperand <= 0.0)
            return result(Status.FAILED, listOf("INVALID_LIMITS"))
        if (limits.maxArrayItems > 250_000 || limits.maxEncodedBytes > 16 * 1024 * 1024 || limits.maxGlyphs > 250_000)
            return result(Status.FAILED, listOf("HARD_LIMIT_EXCEEDED"))

        val expected = if (operator == Operator.DoubleQuote) 3 else 1
        if (operands.size != expected) return result(Status.INCOMPLETE, listOf("TEXT_SHOW_OPERAND_COUNT_INVALID"))

        var wordSpacing: Double? = null
        var characterSpacing: Double? = null
        if (operator == Operator.DoubleQuote) {
            val word = (operands[0] as? COSNumber)?.doubleValue()
            val char = (operands[1] as? COSNumber)?.doubleValue()
            if (word == null || char == null || !word.isFinite() || !char.isFinite() ||
                kotlin.math.abs(word) > limits.maxAbsSpacingOperand || kotlin.math.abs(char) > limits.maxAbsSpacingOperand)
                return result(Status.INCOMPLETE, listOf("DOUBLE_QUOTE_SPACING_INVALID"))
            wordSpacing = word
            characterSpacing = char
        }

        val textOperand = operands.last()
        val metrics = when (operator) {
            Operator.TJ -> {
                val array = textOperand as? COSArray ?: return result(Status.INCOMPLETE, listOf("TJ_ARRAY_INVALID"))
                if (array.size() > limits.maxArrayItems) return result(Status.INCOMPLETE, listOf("TJ_ARRAY_LIMIT"))
                val items = ArrayList<PdfBoxGlyphMetricsAdapter.TjItem>(minOf(array.size(), 4096))
                for (i in 0 until array.size()) {
                    when (val item = array.getObject(i)) {
                        is COSString -> items += PdfBoxGlyphMetricsAdapter.TjItem.Text(item.bytes)
                        is COSNumber -> items += PdfBoxGlyphMetricsAdapter.TjItem.Adjustment(item.doubleValue())
                        else -> return result(Status.INCOMPLETE, listOf("TJ_ITEM_TYPE_UNSUPPORTED"))
                    }
                }
                PdfBoxGlyphMetricsAdapter.measureTJ(items, PdfBoxGlyphMetricsAdapter.source(font),
                    PdfBoxGlyphMetricsAdapter.Limits(maxEncodedBytes = limits.maxEncodedBytes, maxGlyphs = limits.maxGlyphs,
                        maxTjItems = limits.maxArrayItems))
            }
            else -> {
                val string = textOperand as? COSString ?: return result(Status.INCOMPLETE, listOf("TEXT_STRING_OPERAND_INVALID"))
                PdfBoxGlyphMetricsAdapter.measure(font, string.bytes,
                    PdfBoxGlyphMetricsAdapter.Limits(maxEncodedBytes = limits.maxEncodedBytes, maxGlyphs = limits.maxGlyphs))
            }
        }
        val status = when (metrics.status) {
            PdfBoxGlyphMetricsAdapter.Status.COMPLETE -> Status.COMPLETE
            PdfBoxGlyphMetricsAdapter.Status.INCOMPLETE -> Status.INCOMPLETE
            PdfBoxGlyphMetricsAdapter.Status.FAILED -> Status.FAILED
        }
        return if (status == Status.COMPLETE) Result(status, metrics.glyphs, wordSpacing, characterSpacing,
            metrics.encodedBytesRead, emptyList())
        else Result(status, emptyList(), null, null, metrics.encodedBytesRead, metrics.reasons.take(limits.maxReasons))
    }

    private fun result(status: Status, reasons: List<String>) =
        Result(status, emptyList(), null, null, 0L, reasons)
}
