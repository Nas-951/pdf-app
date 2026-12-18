package com.example.pdfapp.audit

import com.tom_roush.pdfbox.contentstream.PDContentStream
import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdfparser.PDFStreamParser
import com.tom_roush.pdfbox.util.Matrix
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.util.IdentityHashMap

/**
 * Read-only PDFBox adapter that discovers page -> Form XObject Do calls and feeds
 * their resource graph and invocation matrices to PdfFormTextTraversalAudit.
 * It does not decode text or authorize reconstruction.
 */
object PdfBoxFormTextTraversalAudit {
    data class Limits(
        val maxPages: Int = 20_000,
        val maxScopes: Int = 20_000,
        val maxFormInvocations: Int = 100_000,
        val maxDecodedBytesPerStream: Long = 8L * 1024L * 1024L,
        val maxTokensPerStream: Int = 2_000_000,
        val maxTotalTokens: Long = 20_000_000L,
        val maxPendingOperands: Int = 64,
        val maxDepth: Int = 64,
        val maxResourceNameCharacters: Int = 256,
        val maxMatrixMagnitude: Double = 1.0e12,
        val maxComposedMatrixMagnitude: Double = 1.0e15,
        val maxGraphicsStateDepth: Int = 256
    )

    enum class Status { COMPLETE, INCOMPLETE, FAILED }

    /** Exact PDFBox stream/resources retained for the later text-position pass. */
    data class ScopeSource(
        val scopeId: String,
        val kind: PdfFormTextTraversalAudit.ScopeKind,
        val contentStream: PDContentStream,
        val resources: PDResources?
    )

    data class Result(
        val status: Status,
        val pagesParsed: Int,
        val formsParsed: Int,
        val tokensParsed: Long,
        val doOperatorsParsed: Long,
        val formInvocationsFound: Long,
        val traversal: PdfFormTextTraversalAudit.Result?,
        val reasons: List<String>,
        val scopeSources: Map<String, ScopeSource> = emptyMap()
    ) {
        val reconstructionAuthorized: Boolean get() = false
    }

    private data class Work(
        val id: String,
        val stream: PDContentStream,
        val resources: PDResources?,
        val kind: PdfFormTextTraversalAudit.ScopeKind,
        val matrix: PdfFormTextTraversalAudit.Matrix
    )

    fun audit(document: PDDocument, limits: Limits = Limits()): Result {
        if (limits.maxPages <= 0 || limits.maxScopes <= 0 || limits.maxFormInvocations <= 0 ||
            limits.maxDecodedBytesPerStream < 0L || limits.maxTokensPerStream <= 0 ||
            limits.maxTotalTokens <= 0L || limits.maxPendingOperands <= 0 || limits.maxDepth < 0 ||
            limits.maxResourceNameCharacters <= 0 || limits.maxGraphicsStateDepth <= 0 || !limits.maxMatrixMagnitude.isFinite() ||
            limits.maxMatrixMagnitude <= 0.0 || !limits.maxComposedMatrixMagnitude.isFinite() ||
            limits.maxComposedMatrixMagnitude <= 0.0
        ) return result(Status.FAILED, listOf("INVALID_LIMITS"))

        var status = Status.COMPLETE
        var pagesParsed = 0
        var formsParsed = 0
        var totalTokens = 0L
        var doOperators = 0L
        var formInvocations = 0L
        val reasons = ArrayList<String>()
        val scopes = ArrayList<PdfFormTextTraversalAudit.Scope>()
        val scopeSources = LinkedHashMap<String, ScopeSource>()
        val roots = ArrayList<String>()
        val queue = java.util.ArrayDeque<Work>()
        val formIds = IdentityHashMap<PDFormXObject, String>()

        fun mark(code: String, failed: Boolean = false) {
            if (failed) status = Status.FAILED
            else if (status == Status.COMPLETE) status = Status.INCOMPLETE
            if (reasons.size < 32 && code !in reasons) reasons += code
        }

        fun matrixOf(value: Matrix?): PdfFormTextTraversalAudit.Matrix? {
            if (value == null) return null
            return PdfFormTextTraversalAudit.Matrix(
                value.scaleX.toDouble(), value.shearY.toDouble(),
                value.shearX.toDouble(), value.scaleY.toDouble(),
                value.translateX.toDouble(), value.translateY.toDouble()
            )
        }

        fun addForm(form: PDFormXObject): String? {
            formIds[form]?.let { return it }
            if (scopes.size + queue.size >= limits.maxScopes) {
                mark("FORM_SCOPE_LIMIT")
                return null
            }
            val id = "F${formIds.size}"
            formIds[form] = id
            val matrix = try { matrixOf(form.matrix) } catch (_: Exception) { null }
            if (matrix == null) {
                mark("FORM_MATRIX_UNAVAILABLE")
                return null
            }
            queue.add(Work(id, form, form.resources, PdfFormTextTraversalAudit.ScopeKind.FORM, matrix))
            return id
        }

        fun parse(work: Work): PdfFormTextTraversalAudit.Scope {
            val invocations = ArrayList<PdfFormTextTraversalAudit.Invocation>()
            val resources = work.resources
            if (resources == null) {
                mark(if (work.kind == PdfFormTextTraversalAudit.ScopeKind.PAGE) "PAGE_RESOURCES_MISSING" else "FORM_RESOURCES_MISSING")
                return PdfFormTextTraversalAudit.Scope(work.id, work.kind,
                    PdfFormTextTraversalAudit.StreamStatus.INCOMPLETE, emptyList())
            }

            var bounded: PdfAuditBoundedInputStream? = null
            var streamStatus = PdfFormTextTraversalAudit.StreamStatus.COMPLETE
            fun streamMark(code: String, failed: Boolean = false) {
                mark(code, failed)
                streamStatus = if (failed) PdfFormTextTraversalAudit.StreamStatus.FAILED
                    else if (streamStatus == PdfFormTextTraversalAudit.StreamStatus.COMPLETE)
                        PdfFormTextTraversalAudit.StreamStatus.INCOMPLETE else streamStatus
            }

            try {
                val content = object : PDContentStream {
                    override fun getContents(): InputStream {
                        val source = work.stream.contents ?: ByteArrayInputStream(ByteArray(0))
                        return PdfAuditBoundedInputStream(source, limits.maxDecodedBytesPerStream).also { bounded = it }
                    }
                    override fun getResources(): PDResources? = resources
                    override fun getBBox(): PDRectangle? = work.stream.bBox
                    override fun getMatrix(): Matrix? = work.stream.matrix
                }
                val parser = PDFStreamParser(content)
                val pending = ArrayList<COSBase>(8)
                var streamTokens = 0
                // Track the caller's CTM at every Do. A Form's /Matrix is applied
                // after the CTM active at the invocation point. q/Q save and restore
                // that CTM exactly as they do in the page/Form graphics state.
                var graphicsMatrix = PdfFormTextTraversalAudit.Matrix.IDENTITY
                val graphicsStack = java.util.ArrayDeque<PdfFormTextTraversalAudit.Matrix>()

                fun readNumbers(expected: Int): List<Double>? {
                    if (pending.size != expected) return null
                    val values = ArrayList<Double>(expected)
                    for (operand in pending) {
                        val number = operand as? com.tom_roush.pdfbox.cos.COSNumber ?: return null
                        val value = number.doubleValue()
                        if (!value.isFinite() || kotlin.math.abs(value) > limits.maxMatrixMagnitude) return null
                        values += value
                    }
                    return values
                }

                fun validComposed(matrix: PdfFormTextTraversalAudit.Matrix): Boolean =
                    matrix.values().all { it.isFinite() && kotlin.math.abs(it) <= limits.maxComposedMatrixMagnitude }
                while (true) {
                    val token = try { parser.parseNextToken() } catch (_: PdfAuditBoundedInputStream.LimitExceededException) {
                        streamMark("DECODED_BYTE_LIMIT")
                        break
                    } catch (_: Exception) {
                        streamMark("FORM_STREAM_PARSE_FAILED", true)
                        break
                    } ?: break

                    streamTokens++
                    totalTokens++
                    if (streamTokens > limits.maxTokensPerStream || totalTokens > limits.maxTotalTokens) {
                        streamMark("FORM_TOKEN_LIMIT")
                        break
                    }
                    when (token) {
                        is Operator -> {
                            val operatorName = token.name
                            if (operatorName == null) {
                                streamMark("FORM_OPERATOR_NAME_MISSING")
                                pending.clear()
                                continue
                            }
                            if (operatorName == "BI") {
                                // Do not request the next token: PDFBox may materialize inline image data.
                                streamMark("INLINE_IMAGE_NOT_AUDITED")
                                break
                            }
                            when (operatorName) {
                                "q" -> {
                                    if (pending.isNotEmpty()) streamMark("GRAPHICS_STATE_OPERANDS_INVALID")
                                    else if (graphicsStack.size >= limits.maxGraphicsStateDepth) streamMark("GRAPHICS_STATE_DEPTH_LIMIT")
                                    else graphicsStack.addLast(graphicsMatrix)
                                }
                                "Q" -> {
                                    if (pending.isNotEmpty()) streamMark("GRAPHICS_STATE_OPERANDS_INVALID")
                                    else if (graphicsStack.isEmpty()) streamMark("UNMATCHED_GRAPHICS_STATE_RESTORE")
                                    else graphicsMatrix = graphicsStack.removeLast()
                                }
                                "cm" -> {
                                    val values = readNumbers(6)
                                    if (values == null) {
                                        streamMark("CM_OPERANDS_INVALID")
                                    } else {
                                        val local = PdfFormTextTraversalAudit.Matrix(
                                            values[0], values[1], values[2], values[3], values[4], values[5]
                                        )
                                        val composed = graphicsMatrix.compose(local)
                                        if (!validComposed(composed)) streamMark("GRAPHICS_MATRIX_LIMIT")
                                        else graphicsMatrix = composed
                                    }
                                }
                            }
                            if (operatorName == "Do") {
                                doOperators++
                                val resourceName = (pending.singleOrNull() as? COSName)?.name
                                if (resourceName == null) {
                                    streamMark("DO_OPERAND_SHAPE_INVALID")
                                } else if (resourceName.length > limits.maxResourceNameCharacters) {
                                    streamMark("DO_RESOURCE_NAME_TOO_LONG")
                                } else {
                                    val xObject = try { resources.getXObject(COSName.getPDFName(resourceName)) }
                                    catch (_: Exception) { null }
                                    if (xObject == null) {
                                        streamMark("DO_TARGET_UNRESOLVED")
                                    } else if (xObject is PDFormXObject) {
                                        val targetId = addForm(xObject)
                                        if (targetId != null) {
                                            formInvocations++
                                            if (formInvocations > limits.maxFormInvocations) {
                                                streamMark("FORM_INVOCATION_LIMIT")
                                            } else {
                                                val formMatrix = matrixOf(xObject.matrix)
                                                if (formMatrix == null) {
                                                    streamMark("FORM_MATRIX_UNAVAILABLE")
                                                } else {
                                                    // Form invocation matrix = caller CTM at Do × Form /Matrix.
                                                    val invocationMatrix = graphicsMatrix.compose(formMatrix)
                                                    if (!validComposed(invocationMatrix) || invocationMatrix.values().any {
                                                            kotlin.math.abs(it) > limits.maxMatrixMagnitude
                                                        }) {
                                                        streamMark("FORM_INVOCATION_MATRIX_LIMIT")
                                                    } else invocations += PdfFormTextTraversalAudit.Invocation(
                                                        resourceName, targetId, invocationMatrix
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    // Image and other non-Form XObjects do not contain a nested Form stream.
                                }
                            }
                            pending.clear()
                        }
                        is COSBase -> {
                            if (pending.size >= limits.maxPendingOperands) {
                                streamMark("PENDING_OPERAND_LIMIT")
                                pending.clear()
                            } else pending += token
                        }
                        else -> streamMark("UNSUPPORTED_PARSER_TOKEN")
                    }
                }
                if (pending.isNotEmpty()) streamMark("TRAILING_OPERANDS_WITHOUT_OPERATOR")
                if (graphicsStack.isNotEmpty()) streamMark("UNCLOSED_GRAPHICS_STATE_SAVE")
                if (bounded?.limitExceeded == true) streamMark("DECODED_BYTE_LIMIT")
                if (bounded?.reachedUnderlyingEof != true && streamStatus == PdfFormTextTraversalAudit.StreamStatus.COMPLETE) {
                    streamMark("STREAM_END_NOT_CONFIRMED")
                }
            } catch (_: Exception) {
                streamMark("FORM_STREAM_ADAPTER_FAILED", true)
            } finally {
                try { bounded?.close() } catch (_: Exception) { /* preserve audit result */ }
            }
            return PdfFormTextTraversalAudit.Scope(work.id, work.kind, streamStatus, invocations)
        }

        try {
            val iterator = document.pages.iterator()
            while (iterator.hasNext()) {
                if (pagesParsed >= limits.maxPages) {
                    mark("PAGE_LIMIT")
                    break
                }
                if (scopes.size + queue.size >= limits.maxScopes) {
                    mark("FORM_SCOPE_LIMIT")
                    break
                }
                val page: PDPage = iterator.next()
                val id = "P$pagesParsed"
                roots += id
                val pageStream = object : PDContentStream {
                    override fun getContents(): InputStream = page.contents ?: ByteArrayInputStream(ByteArray(0))
                    override fun getResources(): PDResources? = page.resources
                    override fun getBBox(): PDRectangle? = null
                    override fun getMatrix(): Matrix? = null
                }
                val pageWork = Work(id, pageStream, page.resources,
                    PdfFormTextTraversalAudit.ScopeKind.PAGE, PdfFormTextTraversalAudit.Matrix.IDENTITY)
                scopes += parse(pageWork)
                scopeSources[id] = ScopeSource(id, PdfFormTextTraversalAudit.ScopeKind.PAGE, pageStream, page.resources)
                pagesParsed++
                while (queue.isNotEmpty()) {
                    if (scopes.size >= limits.maxScopes) {
                        mark("FORM_SCOPE_LIMIT")
                        queue.clear()
                        break
                    }
                    val formWork = queue.removeFirst()
                    scopes += parse(formWork)
                    scopeSources[formWork.id] = ScopeSource(formWork.id, formWork.kind, formWork.stream, formWork.resources)
                    formsParsed++
                }
            }
        } catch (_: Exception) {
            mark("DOCUMENT_FORM_TRAVERSAL_FAILED", true)
        }

        val traversal = try {
            PdfFormTextTraversalAudit.audit(
                roots, scopes,
                PdfFormTextTraversalAudit.Limits(
                    maxScopes = limits.maxScopes,
                    maxInvocations = limits.maxFormInvocations,
                    maxDepth = limits.maxDepth,
                    maxMatrixMagnitude = limits.maxMatrixMagnitude,
                    maxComposedMatrixMagnitude = limits.maxComposedMatrixMagnitude
                )
            )
        } catch (_: Exception) {
            mark("FORM_GRAPH_AUDIT_FAILED", true)
            null
        }
        if (traversal == null || traversal.status != PdfFormTextTraversalAudit.Status.COMPLETE) {
            traversal?.reasons?.forEach { mark(it, traversal.status == PdfFormTextTraversalAudit.Status.FAILED) }
        }
        if (status == Status.FAILED || traversal?.status == PdfFormTextTraversalAudit.Status.FAILED) status = Status.FAILED
        else if (status == Status.INCOMPLETE || traversal?.status == PdfFormTextTraversalAudit.Status.INCOMPLETE) status = Status.INCOMPLETE

        val exposedSources = if (status == Status.COMPLETE && traversal?.status == PdfFormTextTraversalAudit.Status.COMPLETE)
            scopeSources.toMap() else emptyMap()
        return Result(status, pagesParsed, formsParsed, totalTokens, doOperators,
            formInvocations, traversal, reasons.toList(), exposedSources)
    }

    private fun result(status: Status, reasons: List<String>) = Result(status, 0, 0, 0L, 0L, 0L, null, reasons, emptyMap())
}
