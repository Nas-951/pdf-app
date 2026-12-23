package com.example.pdfapp

import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.pdfparser.PDFStreamParser
import com.tom_roush.pdfbox.cos.COSNumber
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import java.io.StringWriter
import java.io.ByteArrayInputStream

/**
 * Trace non destructive des glyphes vers l'operateur de contenu qui les a emis.
 * Cette classe n'ecrit et ne modifie aucun flux PDF.
 *
 * Le traceur est volontairement conservateur : il conserve les octets des chaines
 * de l'operateur, les codes internes des glyphes et leur geometrie. La reecriture
 * sera faite dans une etape distincte apres validation de cette correspondance.
 */
internal object PdfTextOperatorTrace {

    data class Glyph(
        val unicode: String,
        val characterCodes: List<Int>,
        val x: Float,
        val y: Float,
        val width: Float,
        val height: Float,
        val pageWidth: Float,
        val pageHeight: Float,
        val font: PDFont?,
        val fontSize: Float,
        val rotation: Int,
        val direction: Float,
        /** Advance PDF normalisé en unités TJ (1/1000), avec Tc/Tw suivis. */
        val advanceTextUnits: Float?
    )

    sealed class OperandToken {
        data class EncodedString(val bytes: ByteArray) : OperandToken()
        data class NumericAdjustment(val number: COSNumber) : OperandToken()
    }

    data class TextOperator(
        val pageIndex: Int,
        val operatorIndex: Int,
        val operatorName: String,
        /** Preserve l'ordre des chaines et nombres d'un operateur TJ / quote. */
        val operands: List<OperandToken>,
        val operandsValid: Boolean,
        val glyphs: List<Glyph>,
        /** Faux si l'état de texte ne permet pas une compensation exacte. */
        val safeForAdvanceCompensation: Boolean
    )

    data class GlyphSource(
        val glyphIndex: Int,
        val stringOperandIndex: Int,
        val byteOffset: Int,
        /** Longueur exacte du code de caractère dans la chaîne PDF. */
        val byteLength: Int,
        val characterCode: Int
    )

    /**
     * Associe chaque glyphe au code source réellement décodé par la police PDF.
     * Les codes composites multi-octets sont acceptés uniquement si la séquence
     * décodée correspond exactement aux codes remontés par PDFTextStripper.
     */
    fun mapSimpleGlyphBytes(operator: TextOperator): List<GlyphSource>? {
        if (operator.operatorName !in setOf("Tj", "TJ", "'", "\"")) return null
        if (!operator.operandsValid || operator.glyphs.isEmpty()) return null
        val font = operator.glyphs.firstOrNull()?.font ?: return null
        if (operator.glyphs.any {
                it.font == null || it.font !== font || it.font.isVertical() || it.characterCodes.size != 1
            }) return null

        data class SourceCode(val stringIndex: Int, val byteOffset: Int, val byteLength: Int, val code: Int)
        val sourceCodes = mutableListOf<SourceCode>()
        var stringIndex = 0
        for (token in operator.operands) {
            when (token) {
                is OperandToken.EncodedString -> {
                    val input = ByteArrayInputStream(token.bytes)
                    while (input.available() > 0) {
                        val byteOffset = token.bytes.size - input.available()
                        val before = input.available()
                        val code = try {
                            font.readCode(input)
                        } catch (_: Exception) {
                            return null
                        }
                        val consumed = before - input.available()
                        if (consumed <= 0 || code < 0) return null
                        sourceCodes += SourceCode(stringIndex, byteOffset, consumed, code)
                    }
                    stringIndex++
                }
                is OperandToken.NumericAdjustment -> Unit
            }
        }
        if (sourceCodes.size != operator.glyphs.size) return null

        val mapped = ArrayList<GlyphSource>(operator.glyphs.size)
        for ((glyphIndex, glyph) in operator.glyphs.withIndex()) {
            if (glyph.rotation != 0 || glyph.direction != 0f) return null
            if (!glyph.pageWidth.isFinite() || !glyph.pageHeight.isFinite() ||
                !glyph.fontSize.isFinite() || glyph.fontSize <= 0f ||
                glyph.pageWidth <= 0f || glyph.pageHeight <= 0f
            ) return null
            val code = glyph.characterCodes.single()
            val source = sourceCodes[glyphIndex]
            // Correspondance stricte : chaque glyphe doit correspondre au code
            // réellement décodé depuis les octets de l'opérateur PDF.
            if (source.code != code) return null
            mapped += GlyphSource(glyphIndex, source.stringIndex, source.byteOffset, source.byteLength, code)
        }
        return mapped
    }


    /** Extrait une page sans modifier le document source. */
    @Throws(Exception::class)
    fun tracePage(document: PDDocument, pageIndex: Int): List<TextOperator> {
        require(pageIndex in 0 until document.numberOfPages) { "Page PDF invalide." }
        // Compte indépendamment les opérateurs du seul flux de page. Les Form
        // XObjects sont inspectés puis ignorés pendant le traçage racine afin de
        // conserver des index strictement alignés avec le flux réécrit. On refuse alors.
        val pageParser = PDFStreamParser(document.getPage(pageIndex))
        pageParser.parse()
        val pageOperatorNames = pageParser.tokens.filterIsInstance<Operator>().map { it.name }
        // Ne pas garder en mémoire les gros blocs d'images inline pendant l'extraction.
        pageParser.tokens.clear()

        val stripper = OperatorTrackingStripper(pageIndex)
        stripper.startPage = pageIndex + 1
        stripper.endPage = pageIndex + 1
        stripper.sortByPosition = false
        stripper.suppressDuplicateOverlappingText = false
        stripper.writeText(document, StringWriter())
        check(stripper.processedOperatorNames == pageOperatorNames) {
            "Cette page contient une séquence d'opérateurs non alignée. La gomme texte refuse cette structure pour éviter de modifier le mauvais opérateur."
        }
        check(!stripper.containsTextInFormXObject) {
            "Cette page contient du texte dans un formulaire PDF imbriqué. Sa réécriture n'est pas encore prise en charge ; le document original n'a pas été modifié."
        }
        check(!stripper.containsOptionalContent) {
            "Cette page contient des calques PDF optionnels. La gomme texte refuse de modifier un calque dont la visibilité peut varier."
        }
        return stripper.completed.toList()
    }

    private class MutableOperator(
        val pageIndex: Int,
        val operatorIndex: Int,
        val name: String,
        val operands: List<OperandToken>,
        val operandsValid: Boolean,
        val safeForAdvanceCompensation: Boolean
    ) {
        val glyphs = mutableListOf<Glyph>()
    }

    private class OperatorTrackingStripper(private val pageIndex: Int) : PDFTextStripper() {
        val completed = mutableListOf<TextOperator>()
        private var nextOperatorIndex = 0
        val processedOperatorNames = mutableListOf<String>()
        var containsOptionalContent = false
            private set
        var containsTextInFormXObject = false
            private set
        private var active: MutableOperator? = null
        private data class TrackedTextState(
            val characterSpacing: Float,
            val wordSpacing: Float,
            val renderingMode: Int,
            val fontSelected: Boolean,
            val horizontalScaling: Float,
            val spacingStateReliable: Boolean
        )
        private var characterSpacing = 0f
        private var wordSpacing = 0f
        private var renderingMode = 0
        private var fontSelected = false
        private var horizontalScaling = 100f
        private val spacingStack = mutableListOf<TrackedTextState>()
        private var spacingStateReliable = true

        override fun processOperator(operator: Operator, operands: MutableList<COSBase>) {
            val name = operator.name
            // Garde la séquence réellement visitée afin de la comparer au flux
            // direct de la page, sans mélanger les opérateurs des formulaires.
            processedOperatorNames += name
            // PDFTextStripper recurse normalement dans les Form XObjects. Cela
            // mélange les indices du flux de page et ceux des formulaires. On
            // garde le Do dans la séquence racine mais on n'entre pas dans le flux
            // imbriqué ; les formulaires qui contiennent du texte sont refusés
            // explicitement plus bas, sans bloquer les formulaires purement graphiques.
            var skipFormExecution = false
            if (name == "Do") {
                val xobjectName = operands.firstOrNull() as? COSName
                val xobject = if (xobjectName != null) {
                    try { getResources()?.getXObject(xobjectName) } catch (_: Exception) { null }
                } else null
                if (xobject is PDFormXObject) {
                    skipFormExecution = true
                    containsTextInFormXObject = containsTextInFormXObject || formContainsText(xobject, 0)
                }
            }
            when (name) {
                "q" -> {
                    if (operands.isNotEmpty()) spacingStateReliable = false
                    spacingStack.add(TrackedTextState(
                        characterSpacing, wordSpacing, renderingMode, fontSelected,
                        horizontalScaling, spacingStateReliable
                    ))
                }
                "Q" -> {
                    val validOperands = operands.isEmpty()
                    val restored = spacingStack.removeLastOrNull()
                    if (restored == null || !validOperands) {
                        spacingStateReliable = false
                    } else {
                        characterSpacing = restored.characterSpacing
                        wordSpacing = restored.wordSpacing
                        renderingMode = restored.renderingMode
                        fontSelected = restored.fontSelected
                        horizontalScaling = restored.horizontalScaling
                        spacingStateReliable = restored.spacingStateReliable
                    }
                }
                "Tc" -> {
                    val value = operands.singleOrNull() as? COSNumber
                    if (value == null || !value.floatValue().isFinite()) spacingStateReliable = false
                    else characterSpacing = value.floatValue()
                }
                "Tw" -> {
                    val value = operands.singleOrNull() as? COSNumber
                    if (value == null || !value.floatValue().isFinite()) spacingStateReliable = false
                    else wordSpacing = value.floatValue()
                }
                // Un ExtGState peut définir une police via /Font. On ne rend
                // pas toutes les opérations suivantes inexploitables : on résout
                // ce paramètre précis et on garde la correspondance fiable si
                // le dictionnaire ne change pas la police.
                "gs" -> {
                    val stateName = operands.singleOrNull() as? COSName
                    val extendedState = if (stateName != null) {
                        try { getResources()?.getExtGState(stateName) } catch (_: Exception) { null }
                    } else null
                    if (extendedState == null) {
                        spacingStateReliable = false
                        fontSelected = false
                    } else {
                        val fontSetting = extendedState.fontSetting
                        if (fontSetting != null) {
                            val font = fontSetting.font
                            val size = fontSetting.fontSize
                            fontSelected = font != null && size.isFinite() && size > 0f
                            if (!fontSelected) spacingStateReliable = false
                        }
                    }
                }
                "Tz" -> {
                    val value = operands.singleOrNull() as? COSNumber
                    if (value == null || !value.floatValue().isFinite() || value.floatValue() == 0f) {
                        spacingStateReliable = false
                    } else horizontalScaling = value.floatValue()
                }
                "Tf" -> {
                    val fontName = operands.getOrNull(0) as? COSName
                    val fontSize = operands.getOrNull(1) as? COSNumber
                    val resolvedFont = if (fontName != null) {
                        try { getResources()?.getFont(fontName) } catch (_: Exception) { null }
                    } else null
                    fontSelected = operands.size == 2 && resolvedFont != null &&
                        fontSize != null && fontSize.floatValue().isFinite() && fontSize.floatValue() > 0f
                    if (!fontSelected) spacingStateReliable = false
                }
                "Tr" -> {
                    val value = operands.singleOrNull() as? COSNumber
                    if (value == null) {
                        spacingStateReliable = false
                    } else {
                        val mode = value.intValue()
                        if (mode !in 0..7 || value.floatValue() != mode.toFloat()) {
                            spacingStateReliable = false
                        } else renderingMode = mode
                    }
                }
                "\"" -> {
                    if (operands.size == 3) {
                        val word = operands[0] as? COSNumber
                        val character = operands[1] as? COSNumber
                        if (word == null || character == null ||
                            !word.floatValue().isFinite() || !character.floatValue().isFinite()
                        ) spacingStateReliable = false
                        else {
                            wordSpacing = word.floatValue()
                            characterSpacing = character.floatValue()
                        }
                    } else spacingStateReliable = false
                }
            }

            val previous = active
            val index = nextOperatorIndex++
            val capturedOperands = collectTextOperands(operands)
            val current = MutableOperator(
                pageIndex, index, name, capturedOperands, areTextOperandsValid(name, operands),
                spacingStateReliable && fontSelected && horizontalScaling.isFinite() &&
                    horizontalScaling != 0f && renderingMode in 0..2
            )
            active = current
            try {
                if (!skipFormExecution) super.processOperator(operator, operands)
            } finally {
                if (current.glyphs.isNotEmpty()) {
                    completed += TextOperator(
                        current.pageIndex,
                        current.operatorIndex,
                        current.name,
                        current.operands,
                        current.operandsValid,
                        current.glyphs.toList(),
                        current.safeForAdvanceCompensation
                    )
                }
                active = previous
            }
        }

        private fun formContainsText(form: PDFormXObject, depth: Int): Boolean {
            if (depth > 8) return true
            return try {
                val parser = PDFStreamParser(form)
                parser.parse()
                val pending = mutableListOf<COSBase>()
                var containsText = false
                for (token in parser.tokens) {
                    if (token is Operator) {
                        if (token.name in setOf("BT", "Tj", "TJ", "'", "\"")) {
                            containsText = true
                            break
                        }
                        if (token.name == "Do") {
                            val name = pending.lastOrNull() as? COSName
                            val nested = if (name != null) form.resources?.getXObject(name) else null
                            if (nested == null) {
                                containsText = true
                                break
                            }
                            if (nested is PDFormXObject && formContainsText(nested, depth + 1)) {
                                containsText = true
                                break
                            }
                        }
                        pending.clear()
                    } else if (token is COSBase) {
                        pending += token
                    }
                }
                parser.tokens.clear()
                containsText
            } catch (_: Exception) {
                true
            }
        }

        override fun processTextPosition(text: TextPosition) {
            val codes = text.characterCodes?.map { it } ?: emptyList()
            val advance = if (codes.size == 1 && text.fontSize.isFinite() && text.fontSize > 0f) {
                try {
                    val font = text.font
                    val fontAdvance = font?.getDisplacement(codes.single())?.x?.times(1000f)
                    val ambiguousCompositeSpace = codes.single() == 32 &&
                        font?.subType == "Type0" && wordSpacing != 0f
                    if (fontAdvance == null || !fontAdvance.isFinite() || ambiguousCompositeSpace) null else {
                        val word = if (codes.single() == 32 && font?.subType != "Type0") wordSpacing else 0f
                        fontAdvance + ((characterSpacing + word) * 1000f / text.fontSize)
                    }
                } catch (_: Exception) {
                    null
                }
            } else null
            val unicode = text.unicode ?: ""
            val textMatrix = text.textMatrix
            val matrixScale = maxOf(kotlin.math.abs(textMatrix.scaleX), kotlin.math.abs(textMatrix.scaleY))
            val matrixTolerance = (matrixScale * 0.001f).coerceAtLeast(0.0001f)
            val matrixIsFinite = textMatrix.scaleX.isFinite() && textMatrix.scaleY.isFinite() &&
                textMatrix.shearX.isFinite() && textMatrix.shearY.isFinite()
            val baselineIsHorizontal = matrixIsFinite && textMatrix.scaleX > 0f && textMatrix.scaleY > 0f &&
                kotlin.math.abs(textMatrix.shearY) <= matrixTolerance &&
                kotlin.math.abs(textMatrix.shearX) <= matrixTolerance
            val rawWidth = kotlin.math.abs(text.widthDirAdj)
            val rawHeight = kotlin.math.abs(text.heightDir)
            val glyphHeight = if (rawHeight > 0.01f) rawHeight else kotlin.math.abs(textMatrix.scaleY) * 0.5f
            // Certains signes combinatoires visibles ont une avance PDF nulle.
            // PDFTextStripper leur donne alors une largeur nulle : on leur attribue
            // une petite zone de toucher centrée sur leur origine, sans changer
            // l'avance de texte utilisée pour la compensation TJ.
            val fallbackWidth = if (
                rawWidth <= 0.01f && unicode.isNotBlank() && codes.singleOrNull() != 32 &&
                glyphHeight > 0f && glyphHeight.isFinite()
            ) (glyphHeight * 0.35f).coerceAtMost(glyphHeight * 0.6f) else 0f
            val glyphWidth = if (rawWidth > 0.01f) rawWidth else fallbackWidth
            val glyphX = if (rawWidth > 0.01f) text.xDirAdj else text.xDirAdj - fallbackWidth / 2f
            active?.glyphs?.add(
                Glyph(
                    unicode = unicode,
                    characterCodes = codes,
                    x = glyphX,
                    // PDFTextStripper fournit yDirAdj sur la ligne de base ;
                    // la boîte du glyphe commence au-dessus de cette ligne.
                    y = text.yDirAdj - glyphHeight,
                    width = glyphWidth,
                    height = glyphHeight,
                    pageWidth = text.pageWidth,
                    pageHeight = text.pageHeight,
                    font = text.font,
                    fontSize = text.fontSize,
                    rotation = text.rotation,
                    direction = if (baselineIsHorizontal) text.dir else 90f,
                    advanceTextUnits = advance
                )
            )
            super.processTextPosition(text)
        }

        private fun areTextOperandsValid(name: String, operands: List<COSBase>): Boolean {
            return when (name) {
                "Tj", "'" -> operands.size == 1 && operands[0] is COSString
                "TJ" -> operands.size == 1 && (operands[0] as? COSArray)?.all {
                    it is COSString || (it is COSNumber && it.floatValue().isFinite())
                } == true
                "\"" -> operands.size == 3 &&
                    (operands[0] as? COSNumber)?.floatValue()?.isFinite() == true &&
                    (operands[1] as? COSNumber)?.floatValue()?.isFinite() == true &&
                    operands[2] is COSString
                else -> true
            }
        }

        private fun collectTextOperands(operands: List<COSBase>): List<OperandToken> {
            val result = mutableListOf<OperandToken>()
            for (operand in operands) {
                when (operand) {
                    is COSString -> result += OperandToken.EncodedString(operand.bytes.copyOf())
                    is COSNumber -> result += OperandToken.NumericAdjustment(operand)
                    is COSArray -> {
                        for (item in operand) {
                            when (item) {
                                is COSString -> result += OperandToken.EncodedString(item.bytes.copyOf())
                                is COSNumber -> result += OperandToken.NumericAdjustment(item)
                            }
                        }
                    }
                }
            }
            return result
        }
    }
}
