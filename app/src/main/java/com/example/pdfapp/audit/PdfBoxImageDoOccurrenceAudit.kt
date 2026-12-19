package com.example.pdfapp.audit

import com.tom_roush.pdfbox.contentstream.PDContentStream
import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSNumber
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.pdfparser.PDFStreamParser
import com.tom_roush.pdfbox.util.Matrix
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.util.IdentityHashMap

/**
 * Read-only mapping of image Do operators to their effective page-space matrices.
 * Each Form invocation is walked independently so repeated Forms produce distinct
 * image occurrences. Inline images (BI/ID/EI) are deliberately reported as incomplete.
 * This audit does not edit content or authorize reconstruction.
 */
object PdfBoxImageDoOccurrenceAudit {
    enum class Status { COMPLETE, INCOMPLETE, FAILED }

    data class ImageOccurrence(
        val imageId: String,
        val pageIndex: Int,
        val scopeId: String,
        val resourceName: String,
        val operatorIndex: Long,
        val invocationPath: List<String>,
        /** Image unit-square to page user-space affine matrix, in a,b,c,d,e,f order. */
        val matrix: PdfFormTextTraversalAudit.Matrix,
        val pixelWidth: Int,
        val pixelHeight: Int
    )

    data class Result(
        val status: Status,
        val occurrences: List<ImageOccurrence>,
        val pagesScanned: Int,
        val streamsScanned: Int,
        val operatorsScanned: Long,
        val reasons: List<String>
    ) {
        val reconstructionAuthorized: Boolean get() = false
    }

    data class Limits(
        val maxPages: Int = 20_000,
        val maxDepth: Int = 64,
        val maxStreams: Int = 100_000,
        val maxOccurrences: Int = 200_000,
        val maxDecodedBytesPerStream: Long = 8L * 1024L * 1024L,
        val maxTokensPerStream: Int = 2_000_000,
        val maxTotalTokens: Long = 20_000_000L,
        val maxPendingOperands: Int = 64,
        val maxGraphicsStateDepth: Int = 256,
        val maxResourceNameCharacters: Int = 256,
        val maxMatrixMagnitude: Double = 1.0e12,
        val maxComposedMatrixMagnitude: Double = 1.0e15
    )

    fun audit(document: PDDocument, limits: Limits = Limits()): Result {
        if (limits.maxPages <= 0 || limits.maxDepth < 0 || limits.maxStreams <= 0 ||
            limits.maxOccurrences <= 0 || limits.maxDecodedBytesPerStream < 0L ||
            limits.maxTokensPerStream <= 0 || limits.maxTotalTokens <= 0L ||
            limits.maxPendingOperands <= 0 || limits.maxGraphicsStateDepth <= 0 ||
            limits.maxResourceNameCharacters <= 0 || !limits.maxMatrixMagnitude.isFinite() ||
            limits.maxMatrixMagnitude <= 0.0 || !limits.maxComposedMatrixMagnitude.isFinite() ||
            limits.maxComposedMatrixMagnitude <= 0.0) {
            return Result(Status.FAILED, emptyList(), 0, 0, 0L, listOf("INVALID_LIMITS"))
        }

        var status = Status.COMPLETE
        var pagesScanned = 0
        var streamsScanned = 0
        var totalTokens = 0L
        var operatorsScanned = 0L
        val reasons = ArrayList<String>()
        val occurrences = ArrayList<ImageOccurrence>()

        // A PDF resource can be wrapped by multiple PDImageXObject instances.
        // Use the underlying COSStream identity to identify the actual image resource.
        val imageIds = IdentityHashMap<COSStream, String>()

        val activeForms = IdentityHashMap<PDFormXObject, Boolean>()
        var nextImageId = 0

        fun mark(code: String, failed: Boolean = false) {
            if (failed) status = Status.FAILED
            else if (status == Status.COMPLETE) status = Status.INCOMPLETE
            if (reasons.size < 48 && code !in reasons) reasons += code
        }

        fun matrixOf(value: Matrix?): PdfFormTextTraversalAudit.Matrix? = value?.let {
            PdfFormTextTraversalAudit.Matrix(
                it.scaleX.toDouble(),
                it.shearY.toDouble(),
                it.shearX.toDouble(),
                it.scaleY.toDouble(),
                it.translateX.toDouble(),
                it.translateY.toDouble()
            )
        }

        fun valid(matrix: PdfFormTextTraversalAudit.Matrix): Boolean =
            matrix.values().all {
                it.isFinite() &&
                    kotlin.math.abs(it) <= limits.maxComposedMatrixMagnitude
            }

        fun scan(
            stream: PDContentStream,
            scopeId: String,
            pageIndex: Int,
            inheritedResources: PDResources?,
            baseMatrix: PdfFormTextTraversalAudit.Matrix,
            path: List<String>,
            depth: Int
        ) {
            if (depth > limits.maxDepth) {
                mark("FORM_DEPTH_LIMIT")
                return
            }
            if (streamsScanned >= limits.maxStreams) {
                mark("STREAM_LIMIT")
                return
            }

            val resources = stream.resources ?: inheritedResources
            if (resources == null) {
                mark("RESOURCES_MISSING:$scopeId")
                return
            }

            streamsScanned++
            var bounded: PdfAuditBoundedInputStream? = null

            try {
                val content = object : PDContentStream {
                    override fun getContents(): InputStream {
                        val source = stream.contents
                            ?: ByteArrayInputStream(ByteArray(0))
                        return PdfAuditBoundedInputStream(
                            source,
                            limits.maxDecodedBytesPerStream
                        ).also { bounded = it }
                    }

                    override fun getResources(): PDResources? = resources
                    override fun getBBox(): PDRectangle? = stream.bBox
                    override fun getMatrix(): Matrix? = stream.matrix
                }

                val parser = PDFStreamParser(content)
                val pending = ArrayList<COSBase>(8)
                var ctm = baseMatrix
                val stack = java.util.ArrayDeque<PdfFormTextTraversalAudit.Matrix>()
                var tokenCount = 0
                var operatorIndex = 0L

                fun numbers(count: Int): List<Double>? {
                    if (pending.size != count) return null
                    val out = ArrayList<Double>(count)

                    for (operand in pending) {
                        val n = operand as? COSNumber ?: return null
                        val v = n.doubleValue()

                        if (!v.isFinite() ||
                            kotlin.math.abs(v) > limits.maxMatrixMagnitude
                        ) return null

                        out += v
                    }

                    return out
                }

                while (true) {
                    val token = try {
                        parser.parseNextToken()
                    } catch (_: PdfAuditBoundedInputStream.LimitExceededException) {
                        mark("DECODED_BYTE_LIMIT:$scopeId")
                        break
                    } catch (_: Exception) {
                        mark("CONTENT_PARSE_FAILED:$scopeId", true)
                        break
                    } ?: break

                    tokenCount++
                    totalTokens++

                    if (tokenCount > limits.maxTokensPerStream ||
                        totalTokens > limits.maxTotalTokens
                    ) {
                        mark("TOKEN_LIMIT:$scopeId")
                        break
                    }

                    if (token !is Operator) {
                        if (token is COSBase) {
                            if (pending.size >= limits.maxPendingOperands) {
                                mark("PENDING_OPERAND_LIMIT:$scopeId")
                                pending.clear()
                            } else {
                                pending += token
                            }
                        } else {
                            mark("UNSUPPORTED_TOKEN:$scopeId")
                        }
                        continue
                    }

                    operatorIndex++
                    operatorsScanned++
                    val op = token.name

                    if (op == "BI") {
                        mark("INLINE_IMAGE_NOT_AUDITED:$scopeId")
                        break
                    }

                    when (op) {
                        "q" -> {
                            if (pending.isEmpty() &&
                                stack.size < limits.maxGraphicsStateDepth
                            ) {
                                stack.addLast(ctm)
                            } else {
                                mark("GRAPHICS_STATE_SAVE_INVALID:$scopeId")
                            }
                        }

                        "Q" -> {
                            if (pending.isEmpty() && stack.isNotEmpty()) {
                                ctm = stack.removeLast()
                            } else {
                                mark("GRAPHICS_STATE_RESTORE_INVALID:$scopeId")
                            }
                        }

                        "cm" -> {
                            val v = numbers(6)

                            if (v == null) {
                                mark("CM_OPERANDS_INVALID:$scopeId")
                            } else {
                                val local = PdfFormTextTraversalAudit.Matrix(
                                    v[0], v[1], v[2], v[3], v[4], v[5]
                                )
                                val composed = ctm.compose(local)

                                if (valid(composed)) {
                                    ctm = composed
                                } else {
                                    mark("MATRIX_LIMIT:$scopeId")
                                }
                            }
                        }

                        "Do" -> {
                            val name =
                                (pending.singleOrNull() as? COSName)?.name

                            if (name.isNullOrBlank() ||
                                name.length > limits.maxResourceNameCharacters
                            ) {
                                mark("DO_RESOURCE_NAME_INVALID:$scopeId")
                            } else {
                                val xObject = try {
                                    resources.getXObject(COSName.getPDFName(name))
                                } catch (_: Exception) {
                                    null
                                }

                                when (xObject) {
                                    is PDImageXObject -> {
                                        if (occurrences.size >= limits.maxOccurrences) {
                                            mark("OCCURRENCE_LIMIT")
                                        } else {
                                            // The same COSStream may be wrapped by
                                            // different PDImageXObject instances.
                                            // Resource identity must therefore use
                                            // the underlying COSStream, not xObject.
                                            val imageStream: COSStream =
                                                xObject.cosObject

                                            val id = imageIds[imageStream]
                                                ?: "I${nextImageId++}".also {
                                                    imageIds[imageStream] = it
                                                }

                                            val imageMatrix = ctm

                                            if (!valid(imageMatrix)) {
                                                mark("IMAGE_MATRIX_INVALID:$scopeId")
                                            } else {
                                                occurrences += ImageOccurrence(
                                                    id,
                                                    pageIndex,
                                                    scopeId,
                                                    name,
                                                    operatorIndex,
                                                    path.toList(),
                                                    imageMatrix,
                                                    xObject.width,
                                                    xObject.height
                                                )
                                            }
                                        }
                                    }

                                    is PDFormXObject -> {
                                        if (activeForms.containsKey(xObject)) {
                                            mark("FORM_RECURSION:$scopeId")
                                        } else if (depth >= limits.maxDepth) {
                                            mark("FORM_DEPTH_LIMIT")
                                        } else {
                                            val formMatrix = try {
                                                matrixOf(xObject.matrix)
                                            } catch (_: Exception) {
                                                null
                                            }

                                            if (formMatrix == null) {
                                                mark("FORM_MATRIX_UNAVAILABLE:$scopeId")
                                            } else {
                                                val childBase = ctm.compose(formMatrix)

                                                if (!valid(childBase)) {
                                                    mark("FORM_MATRIX_LIMIT:$scopeId")
                                                } else {
                                                    activeForms[xObject] = true

                                                    try {
                                                        scan(
                                                            xObject,
                                                            "${scopeId}/$name",
                                                            pageIndex,
                                                            xObject.resources ?: resources,
                                                            childBase,
                                                            path + "$scopeId:$name@$operatorIndex",
                                                            depth + 1
                                                        )
                                                    } finally {
                                                        activeForms.remove(xObject)
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    null -> mark("DO_TARGET_UNRESOLVED:$scopeId:$name")
                                    else -> Unit
                                }
                            }
                        }
                    }

                    pending.clear()
                }

                if (pending.isNotEmpty()) {
                    mark("TRAILING_OPERANDS:$scopeId")
                }

                if (stack.isNotEmpty()) {
                    mark("UNCLOSED_GRAPHICS_STATE:$scopeId")
                }

                if (bounded?.limitExceeded == true) {
                    mark("DECODED_BYTE_LIMIT:$scopeId")
                }

                if (bounded?.reachedUnderlyingEof != true &&
                    status == Status.COMPLETE
                ) {
                    mark("STREAM_END_UNCONFIRMED:$scopeId")
                }
            } catch (_: Exception) {
                mark("IMAGE_OCCURRENCE_SCAN_FAILED:$scopeId", true)
            } finally {
                try {
                    bounded?.close()
                } catch (_: Exception) {
                }
            }
        }

        try {
            val iterator = document.pages.iterator()

            while (iterator.hasNext()) {
                if (pagesScanned >= limits.maxPages) {
                    mark("PAGE_LIMIT")
                    break
                }

                val page: PDPage = iterator.next()

                val pageStream = object : PDContentStream {
                    override fun getContents(): InputStream =
                        page.contents ?: ByteArrayInputStream(ByteArray(0))

                    override fun getResources(): PDResources? = page.resources
                    override fun getBBox(): PDRectangle? = null
                    override fun getMatrix(): Matrix? = null
                }

                scan(
                    pageStream,
                    "P$pagesScanned",
                    pagesScanned,
                    page.resources,
                    PdfFormTextTraversalAudit.Matrix.IDENTITY,
                    emptyList(),
                    0
                )

                pagesScanned++
            }
        } catch (_: Exception) {
            mark("DOCUMENT_IMAGE_OCCURRENCE_SCAN_FAILED", true)
        }

        return Result(
            status,
            occurrences.toList(),
            pagesScanned,
            streamsScanned,
            operatorsScanned,
            reasons.toList()
        )
    }
}
