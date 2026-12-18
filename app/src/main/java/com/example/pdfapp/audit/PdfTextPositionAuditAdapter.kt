package com.example.pdfapp.audit

/**
 * Bounded bridge from a future PDFBox token/font reader to PdfTextPositionAudit.
 * It deliberately accepts already-classified operator tokens and opaque string metrics;
 * it does not parse streams, decode PDF strings, or retain text bytes.
 */
object PdfTextPositionAuditAdapter {
    enum class Operator {
        BT, ET, Tf, Tm, Td, TD, Tstar, Tc, Tw, Tz, TL, Ts,
        Tj, TJ, Quote, DoubleQuote, OTHER
    }

    data class TextMetrics(
        val advanceThousandths: Double,
        val glyphCount: Int,
        val wordSpaceCount: Int,
        val tjAdjustmentsThousandths: List<Double> = emptyList()
    )

    /** A single token-group emitted by a bounded PDF content-stream tokenizer. */
    data class Token(
        val operator: Operator,
        val operandCount: Int,
        val numbers: List<Double> = emptyList(),
        val fontResourceName: String? = null,
        val encodedText: ByteArray? = null,
        val textArrayItemCount: Int = 0,
        val metrics: TextMetrics? = null
    )

    /** Implementations resolve a page resource name and measure bytes without returning text. */
    interface FontMetricsProvider {
        fun isKnownFont(resourceName: String): Boolean
        fun measure(resourceName: String, encodedText: ByteArray): TextMetrics?
    }

    data class Limits(
        val maxTokens: Int = 2_000_000,
        val maxNumbersPerToken: Int = 16,
        val maxTextBytesPerToken: Long = 16L * 1024 * 1024,
        val maxTextArrayItems: Int = 1_000_000,
        val maxTjAdjustmentsPerToken: Int = 1_000_000,
        val maxGlyphsPerToken: Int = 1_000_000,
        val maxReasons: Int = 32
    )

    data class Result(
        val status: PdfTextPositionAudit.Status,
        val tokensAdapted: Int,
        val audit: PdfTextPositionAudit.Result?,
        val reasons: List<String>
    ) {
        val reconstructionAuthorized: Boolean get() = false
    }

    fun adaptAndAudit(
        tokens: Iterable<Token>,
        fonts: FontMetricsProvider,
        limits: Limits = Limits(),
        auditLimits: PdfTextPositionAudit.Limits = PdfTextPositionAudit.Limits()
    ): Result {
        if (limits.maxTokens < 0 || limits.maxNumbersPerToken < 0 ||
            limits.maxTextBytesPerToken < 0 || limits.maxTextArrayItems < 0 ||
            limits.maxTjAdjustmentsPerToken < 0 || limits.maxGlyphsPerToken < 0 || limits.maxReasons < 0
        ) return failed("INVALID_ADAPTER_LIMITS")

        val records = ArrayList<PdfTextPositionAudit.Record>()
        val knownFonts = LinkedHashSet<String>()
        val reasons = ArrayList<String>()
        var seen = 0
        var activeFont: String? = null
        var status = PdfTextPositionAudit.Status.COMPLETE
        fun mark(code: String, failed: Boolean = false) {
            if (failed) status = PdfTextPositionAudit.Status.FAILED
            else if (status == PdfTextPositionAudit.Status.COMPLETE) status = PdfTextPositionAudit.Status.INCOMPLETE
            if (reasons.size < limits.maxReasons && code !in reasons) reasons += code
        }

        for (token in tokens) {
            if (seen >= limits.maxTokens) {
                mark("TOKEN_LIMIT")
                break
            }
            seen++
            if (token.operandCount < 0 || token.numbers.size > limits.maxNumbersPerToken ||
                (token.encodedText?.size?.toLong() ?: 0L) > limits.maxTextBytesPerToken ||
                token.textArrayItemCount < 0 || token.textArrayItemCount > limits.maxTextArrayItems
            ) {
                mark("TOKEN_DATA_LIMIT")
                continue
            }
            val op = when (token.operator) {
                Operator.BT -> PdfTextPositionAudit.Op.BT
                Operator.ET -> PdfTextPositionAudit.Op.ET
                Operator.Tf -> PdfTextPositionAudit.Op.Tf
                Operator.Tm -> PdfTextPositionAudit.Op.Tm
                Operator.Td -> PdfTextPositionAudit.Op.Td
                Operator.TD -> PdfTextPositionAudit.Op.TD
                Operator.Tstar -> PdfTextPositionAudit.Op.Tstar
                Operator.Tc -> PdfTextPositionAudit.Op.Tc
                Operator.Tw -> PdfTextPositionAudit.Op.Tw
                Operator.Tz -> PdfTextPositionAudit.Op.Tz
                Operator.TL -> PdfTextPositionAudit.Op.TL
                Operator.Ts -> PdfTextPositionAudit.Op.Ts
                Operator.Tj -> PdfTextPositionAudit.Op.Tj
                Operator.TJ -> PdfTextPositionAudit.Op.TJ
                Operator.Quote -> PdfTextPositionAudit.Op.Quote
                Operator.DoubleQuote -> PdfTextPositionAudit.Op.DoubleQuote
                Operator.OTHER -> PdfTextPositionAudit.Op.OTHER
            }

            val fontId = token.fontResourceName
            if (op == PdfTextPositionAudit.Op.Tf) {
                activeFont = fontId
                if (!fontId.isNullOrBlank() && fonts.isKnownFont(fontId)) knownFonts += fontId
            }
            val measured = when (op) {
                PdfTextPositionAudit.Op.Tj, PdfTextPositionAudit.Op.TJ,
                PdfTextPositionAudit.Op.Quote, PdfTextPositionAudit.Op.DoubleQuote -> {
                    val name = activeFont
                    if (token.metrics != null) token.metrics
                    else if (op != PdfTextPositionAudit.Op.TJ && !name.isNullOrBlank() && token.encodedText != null) fonts.measure(name, token.encodedText)
                    else null
                }
                else -> token.metrics
            }
            if ((op == PdfTextPositionAudit.Op.Tj || op == PdfTextPositionAudit.Op.TJ ||
                    op == PdfTextPositionAudit.Op.Quote || op == PdfTextPositionAudit.Op.DoubleQuote) && measured == null) {
                mark("TEXT_METRICS_UNAVAILABLE")
            }
            if (measured != null && (measured.glyphCount < 0 || measured.glyphCount > limits.maxGlyphsPerToken ||
                    measured.tjAdjustmentsThousandths.size > limits.maxTjAdjustmentsPerToken ||
                    measured.tjAdjustmentsThousandths.any { !it.isFinite() } || !measured.advanceThousandths.isFinite())) {
                mark("TEXT_METRICS_LIMIT")
                continue
            }
            records += PdfTextPositionAudit.Record(
                op = op,
                operandCount = token.operandCount,
                numbers = token.numbers,
                fontId = fontId,
                glyphAdvanceThousandths = measured?.advanceThousandths ?: 0.0,
                glyphCount = measured?.glyphCount ?: 0,
                wordSpaceCount = measured?.wordSpaceCount ?: 0,
                tjAdjustmentsThousandths = measured?.tjAdjustmentsThousandths ?: emptyList()
            )
        }

        if (status != PdfTextPositionAudit.Status.COMPLETE) return Result(status, 0, null, reasons.toList())
        val audited = PdfTextPositionAudit.audit(records, knownFonts, auditLimits)
        if (audited.status != PdfTextPositionAudit.Status.COMPLETE) {
            return Result(audited.status, 0, null, audited.reasons)
        }
        return Result(PdfTextPositionAudit.Status.COMPLETE, seen, audited, emptyList())
    }

    private fun failed(reason: String) = Result(PdfTextPositionAudit.Status.FAILED, 0, null, listOf(reason))
}
