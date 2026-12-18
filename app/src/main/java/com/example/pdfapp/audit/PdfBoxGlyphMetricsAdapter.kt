package com.example.pdfapp.audit

import com.tom_roush.pdfbox.pdmodel.font.PDFont
import java.io.ByteArrayInputStream

/**
 * Bounded, read-only bridge from PDFBox encoded character codes to the normalized glyph
 * metrics consumed by PdfGlyphPositionAudit. It never converts PDF strings to text and
 * never retains encoded bytes or character codes in its result.
 *
 * This adapter deliberately supports horizontal non-Type3 fonts only. A TJ adjustment
 * is attached to the preceding glyph; an adjustment before the first glyph is rejected
 * because PdfGlyphPositionAudit.TextRun has no initial-cursor adjustment field.
 */
object PdfBoxGlyphMetricsAdapter {
    enum class Status { COMPLETE, INCOMPLETE, FAILED }

    interface GlyphCodeSource {
        val isVertical: Boolean
        val subType: String?
        fun readCode(input: ByteArrayInputStream): Int
        fun widthThousandths(code: Int): Double
        fun isWordSpace(code: Int): Boolean
    }

    sealed class TjItem {
        data class Text(val encodedBytes: ByteArray) : TjItem()
        data class Adjustment(val thousandths: Double) : TjItem()
    }

    data class Limits(
        val maxEncodedBytes: Int = 4 * 1024 * 1024,
        val maxGlyphs: Int = 100_000,
        val maxTjItems: Int = 100_000,
        val maxAbsWidthThousandths: Double = 1.0e9,
        val maxAbsAdjustmentThousandths: Double = 1.0e9,
        val maxReasons: Int = 24
    )

    data class Result(
        val status: Status,
        val glyphs: List<PdfGlyphPositionAudit.GlyphInput>,
        val encodedBytesRead: Long,
        val reasons: List<String>
    ) {
        val reconstructionAuthorized: Boolean get() = false
    }

    /** Adapter for the PDFBox font object. Exceptions are handled by [measure]. */
    fun source(font: PDFont): GlyphCodeSource = object : GlyphCodeSource {
        override val isVertical: Boolean get() = font.isVertical
        override val subType: String? get() = font.subType
        override fun readCode(input: ByteArrayInputStream): Int = font.readCode(input)
        override fun widthThousandths(code: Int): Double = font.getWidth(code).toDouble()
        override fun isWordSpace(code: Int): Boolean = font !is com.tom_roush.pdfbox.pdmodel.font.PDType0Font && code == 32
    }

    fun measure(font: PDFont, encodedBytes: ByteArray, limits: Limits = Limits()): Result =
        measure(source(font), encodedBytes, limits)

    fun measure(source: GlyphCodeSource, encodedBytes: ByteArray, limits: Limits = Limits()): Result {
        val invalid = validateLimits(limits)
        if (invalid != null) return result(Status.FAILED, emptyList(), 0L, invalid)
        if (source.isVertical || source.subType == "Type3")
            return result(Status.INCOMPLETE, emptyList(), 0L, listOf("UNSUPPORTED_FONT_MODE"))
        if (encodedBytes.size > limits.maxEncodedBytes)
            return result(Status.INCOMPLETE, emptyList(), 0L, listOf("ENCODED_BYTE_LIMIT"))
        val output = ArrayList<PdfGlyphPositionAudit.GlyphInput>(minOf(encodedBytes.size, 4096))
        val input = ByteArrayInputStream(encodedBytes)
        try {
            while (input.available() > 0) {
                if (output.size >= limits.maxGlyphs)
                    return result(Status.INCOMPLETE, emptyList(), encodedBytes.size.toLong(), listOf("GLYPH_LIMIT"))
                val before = input.available()
                val code = source.readCode(input)
                if (code < 0 || input.available() >= before)
                    return result(Status.INCOMPLETE, emptyList(), encodedBytes.size.toLong(), listOf("CHAR_CODE_DECODE_FAILED"))
                val width = source.widthThousandths(code)
                if (!width.isFinite() || kotlin.math.abs(width) > limits.maxAbsWidthThousandths)
                    return result(Status.INCOMPLETE, emptyList(), encodedBytes.size.toLong(), listOf("GLYPH_WIDTH_INVALID"))
                output += PdfGlyphPositionAudit.GlyphInput(width, source.isWordSpace(code))
            }
        } catch (_: Exception) {
            return result(Status.FAILED, emptyList(), encodedBytes.size.toLong(), listOf("PDFBOX_GLYPH_DECODE_FAILED"))
        }
        return result(Status.COMPLETE, output, encodedBytes.size.toLong(), emptyList())
    }

    /**
     * Measures a TJ array. Numeric adjustments are associated with the immediately
     * preceding decoded glyph. Leading adjustments, malformed sequences, or any limit
     * failure return no glyph list, preventing an incomplete position stream being used.
     */
    fun measureTJ(items: List<TjItem>, source: GlyphCodeSource, limits: Limits = Limits()): Result {
        val invalid = validateLimits(limits)
        if (invalid != null) return result(Status.FAILED, emptyList(), 0L, invalid)
        if (items.size > limits.maxTjItems)
            return result(Status.INCOMPLETE, emptyList(), 0L, listOf("TJ_ITEM_LIMIT"))
        if (source.isVertical || source.subType == "Type3")
            return result(Status.INCOMPLETE, emptyList(), 0L, listOf("UNSUPPORTED_FONT_MODE"))

        val glyphs = ArrayList<PdfGlyphPositionAudit.GlyphInput>()
        var totalBytes = 0L
        for (item in items) {
            when (item) {
                is TjItem.Text -> {
                    if (Long.MAX_VALUE - totalBytes < item.encodedBytes.size.toLong())
                        return result(Status.FAILED, emptyList(), totalBytes, listOf("BYTE_COUNT_OVERFLOW"))
                    totalBytes += item.encodedBytes.size.toLong()
                    if (totalBytes > limits.maxEncodedBytes)
                        return result(Status.INCOMPLETE, emptyList(), totalBytes, listOf("ENCODED_BYTE_LIMIT"))
                    val measured = measure(source, item.encodedBytes, limits.copy(maxEncodedBytes = limits.maxEncodedBytes,
                        maxGlyphs = (limits.maxGlyphs - glyphs.size).coerceAtLeast(0)))
                    if (measured.status != Status.COMPLETE)
                        return result(measured.status, emptyList(), totalBytes, measured.reasons)
                    glyphs.addAll(measured.glyphs)
                }
                is TjItem.Adjustment -> {
                    val adjustment = item.thousandths
                    if (!adjustment.isFinite() || kotlin.math.abs(adjustment) > limits.maxAbsAdjustmentThousandths)
                        return result(Status.INCOMPLETE, emptyList(), totalBytes, listOf("TJ_ADJUSTMENT_INVALID"))
                    if (glyphs.isEmpty())
                        return result(Status.INCOMPLETE, emptyList(), totalBytes, listOf("LEADING_TJ_ADJUSTMENT_UNSUPPORTED"))
                    val last = glyphs.last()
                    val combined = last.tjAdjustmentAfterThousandths + adjustment
                    if (!combined.isFinite() || kotlin.math.abs(combined) > limits.maxAbsAdjustmentThousandths)
                        return result(Status.INCOMPLETE, emptyList(), totalBytes, listOf("TJ_ADJUSTMENT_OVERFLOW"))
                    glyphs[glyphs.lastIndex] = last.copy(tjAdjustmentAfterThousandths = combined)
                }
            }
            if (glyphs.size > limits.maxGlyphs)
                return result(Status.INCOMPLETE, emptyList(), totalBytes, listOf("GLYPH_LIMIT"))
        }
        return result(Status.COMPLETE, glyphs, totalBytes, emptyList())
    }

    private fun validateLimits(l: Limits): List<String>? {
        if (l.maxEncodedBytes < 0 || l.maxGlyphs < 0 || l.maxTjItems < 0 || l.maxReasons < 0 ||
            !l.maxAbsWidthThousandths.isFinite() || l.maxAbsWidthThousandths <= 0.0 ||
            !l.maxAbsAdjustmentThousandths.isFinite() || l.maxAbsAdjustmentThousandths <= 0.0) return listOf("INVALID_LIMITS")
        if (l.maxEncodedBytes > 16 * 1024 * 1024 || l.maxGlyphs > 250_000 || l.maxTjItems > 250_000)
            return listOf("HARD_LIMIT_EXCEEDED")
        return null
    }

    private fun result(status: Status, glyphs: List<PdfGlyphPositionAudit.GlyphInput>, bytes: Long, reasons: List<String>) =
        Result(status, glyphs, bytes, reasons)
}
