package com.example.pdfapp

import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSFloat
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.pdfparser.PDFStreamParser
import com.tom_roush.pdfbox.pdfwriter.ContentStreamWriter
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDStream
import java.io.ByteArrayOutputStream

/**
 * Réécrit un unique opérateur de texte d'une page après préparation et validation
 * d'un PdfTextRewritePlanner.Plan. La page n'est remplacée qu'après sérialisation
 * complète du nouveau flux.
 *
 * Le traceur compare le nombre d'opérateurs réellement visités avec le flux de
 * page parsé seul. Les flux imbriqués sont donc refusés avant toute réécriture.
 */
internal object PdfTextContentRewriter {

    fun rewriteOperator(
        document: PDDocument,
        page: PDPage,
        targetOperatorIndex: Int,
        plan: PdfTextRewritePlanner.Plan
    ): Boolean {
        if (targetOperatorIndex < 0 || page.rotation != 0) return false

        val parser = PDFStreamParser(page)
        parser.parse()
        val parsed = parser.tokens
        val outputTokens = ArrayList<Any>(parsed.size + 4)
        val pendingOperands = mutableListOf<COSBase>()
        var operatorIndex = 0
        var replaced = false

        for (token in parsed) {
            if (token is Operator) {
                val name = token.name
                // ContentStreamWriter sait sérialiser les images inline, mais
                // refuse un opérateur BI dont les données ont été perdues au parsing.
                if (name == "BI" && (token.imageData == null || token.imageParameters == null)) return false

                if (operatorIndex == targetOperatorIndex) {
                    if (replaced || name != plan.originalOperator) return false
                    outputTokens.addAll(plan.leadingTokens)
                    val replacementArray = COSArray()
                    for (planned in plan.tokens) {
                        when (planned) {
                            is PdfTextRewritePlanner.Token.Bytes ->
                                replacementArray.add(COSString(planned.value))
                            is PdfTextRewritePlanner.Token.Adjustment -> {
                                if (!planned.value.isFinite()) return false
                                replacementArray.add(COSFloat(planned.value))
                            }
                            is PdfTextRewritePlanner.Token.OriginalNumber ->
                                replacementArray.add(planned.number)
                        }
                    }
                    outputTokens.add(replacementArray)
                    outputTokens.add(Operator.getOperator(plan.replacementOperator))
                    replaced = true
                } else {
                    outputTokens.addAll(pendingOperands)
                    outputTokens += token
                }
                pendingOperands.clear()
                operatorIndex++
            } else if (token is COSBase) {
                pendingOperands += token
            } else {
                // Cas de token spécial non pris en charge (notamment données
                // inline-image) : ne pas réécrire le flux.
                return false
            }
        }

        if (!replaced || operatorIndex <= targetOperatorIndex) return false
        outputTokens.addAll(pendingOperands)

        val serialized = ByteArrayOutputStream()
        ContentStreamWriter(serialized).writeTokens(outputTokens)
        if (serialized.size() == 0) return false

        val replacementStream = PDStream(document)
        replacementStream.createOutputStream(COSName.FLATE_DECODE).use { stream ->
            serialized.writeTo(stream)
        }
        page.setContents(replacementStream)
        parser.tokens.clear()
        return true
    }
}
