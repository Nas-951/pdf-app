package com.example.pdfapp

import com.tom_roush.pdfbox.cos.COSNumber
import com.tom_roush.pdfbox.contentstream.operator.Operator

/**
 * Construit un plan de remplacement d'un opérateur de texte sans toucher au PDF.
 * Les compensations sont calculées à partir de l'avance réelle de la police PDF.
 * Les octets source et les ajustements TJ déjà présents sont conservés.
 */
internal object PdfTextRewritePlanner {

    sealed class Token {
        data class Bytes(val value: ByteArray) : Token()
        data class Adjustment(val value: Float) : Token()
        data class OriginalNumber(val number: COSNumber) : Token()
    }

    data class Plan(
        val originalOperator: String,
        val replacementOperator: String,
        val tokens: List<Token>,
        val removedGlyphCount: Int,
        /** Operators required to preserve the semantics of quote-show operators. */
        val leadingTokens: List<Any> = emptyList()
    )

    /** Calcule les compensations directement depuis les avances de la police PDF. */
    fun plan(
        operator: PdfTextOperatorTrace.TextOperator,
        erasedGlyphIndexes: Set<Int>
    ): Plan? {
        if (erasedGlyphIndexes.isEmpty() || erasedGlyphIndexes.any { it !in operator.glyphs.indices }) return null
        val compensation = linkedMapOf<Int, Float>()
        for (index in erasedGlyphIndexes) {
            val advance = operator.glyphs[index].advanceTextUnits ?: return null
            if (!advance.isFinite()) return null
            compensation[index] = -advance
        }
        return plan(operator, erasedGlyphIndexes, compensation)
    }

    /**
     * @param erasedGlyphIndexes indices dans operator.glyphs
     * @param compensationByGlyph ajustement TJ signé à appliquer pour
     * conserver la position du texte suivant, exprimé en unités TJ PDF.
     * Une avance de glyphe positive nécessite un ajustement TJ négatif.
     * Retourne null dès que la correspondance octet/glyphe est incertaine.
     */
    fun plan(
        operator: PdfTextOperatorTrace.TextOperator,
        erasedGlyphIndexes: Set<Int>,
        compensationByGlyph: Map<Int, Float>
    ): Plan? {
        if (erasedGlyphIndexes.isEmpty()) return null
        if (operator.operatorName !in setOf("Tj", "TJ", "'", "\"")) return null
        if (!operator.operandsValid || !operator.safeForAdvanceCompensation) return null
        if (erasedGlyphIndexes.any { it !in operator.glyphs.indices }) return null

        val mapping = PdfTextOperatorTrace.mapSimpleGlyphBytes(operator) ?: return null
        if (mapping.size != operator.glyphs.size) return null
        if (erasedGlyphIndexes.any { compensationByGlyph[it]?.isFinite() != true }) return null
        if (erasedGlyphIndexes.any { operator.glyphs[it].advanceTextUnits?.isFinite() != true }) return null
        // The compensation must match the font's encoded advance. Reject caller-supplied
        // guesses or stale geometry-derived values.
        if (erasedGlyphIndexes.any { index ->
                val supplied = compensationByGlyph[index] ?: return@any true
                val expected = operator.glyphs[index].advanceTextUnits ?: return@any true
                kotlin.math.abs(supplied + expected) > 0.01f
            }) return null

        if (operator.operatorName == "Tj" &&
            (operator.operands.size != 1 || operator.operands.single() !is PdfTextOperatorTrace.OperandToken.EncodedString)
        ) return null

        val removedByString = mapping.filter { it.glyphIndex in erasedGlyphIndexes }
            .groupBy { it.stringOperandIndex }
        val tokens = mutableListOf<Token>()
        var stringIndex = 0
        var numericOperandIndex = 0
        for (operand in operator.operands) {
            when (operand) {
                is PdfTextOperatorTrace.OperandToken.EncodedString -> {
                    val removed = removedByString[stringIndex].orEmpty().sortedBy { it.byteOffset }
                    val bytes = operand.bytes
                    var segmentStart = 0
                    for (sourceGlyph in removed) {
                        val byteOffset = sourceGlyph.byteOffset
                        val byteEnd = byteOffset + sourceGlyph.byteLength
                        // Refuser toute plage incohérente ou chevauchante : une
                        // suppression partielle d'un code composite corromprait
                        // les caractères suivants dans le flux PDF.
                        if (sourceGlyph.byteLength <= 0 || byteOffset < segmentStart || byteEnd > bytes.size) {
                            return null
                        }
                        if (byteOffset > segmentStart) {
                            tokens += Token.Bytes(bytes.copyOfRange(segmentStart, byteOffset))
                        }
                        val compensation = compensationByGlyph[sourceGlyph.glyphIndex] ?: return null
                        if (compensation != 0f) tokens += Token.Adjustment(compensation)
                        segmentStart = byteEnd
                    }
                    if (segmentStart < bytes.size) {
                        tokens += Token.Bytes(bytes.copyOfRange(segmentStart, bytes.size))
                    }
                    stringIndex++
                }
                is PdfTextOperatorTrace.OperandToken.NumericAdjustment -> {
                    if (operator.operatorName == "\"" && numericOperandIndex < 2) {
                        // Les deux nombres de l'opérateur quote double sont Tw et Tc,
                        // pas des ajustements TJ ; ils seront réémis avant T*.
                        numericOperandIndex++
                    } else {
                        if (operator.operatorName != "TJ" || !operand.number.floatValue().isFinite()) return null
                        // Conserve l'objet COSNumber d'origine : aucun arrondi Float
                        // supplémentaire sur les ajustements TJ déjà présents.
                        tokens += Token.OriginalNumber(operand.number)
                    }
                }
            }
        }
        if (tokens.none { it is Token.Bytes }) tokens += Token.Bytes(byteArrayOf())

        val leading = mutableListOf<Any>()
        if (operator.operatorName == "\"") {
            val spacing = operator.operands.filterIsInstance<PdfTextOperatorTrace.OperandToken.NumericAdjustment>()
            if (spacing.size < 2) return null
            leading += spacing[0].number
            leading += Operator.getOperator("Tw")
            leading += spacing[1].number
            leading += Operator.getOperator("Tc")
        }
        if (operator.operatorName == "'" || operator.operatorName == "\"") {
            leading += Operator.getOperator("T*")
        }
        return Plan(
            originalOperator = operator.operatorName,
            replacementOperator = "TJ",
            tokens = tokens,
            removedGlyphCount = erasedGlyphIndexes.size,
            leadingTokens = leading
        )
    }
}
