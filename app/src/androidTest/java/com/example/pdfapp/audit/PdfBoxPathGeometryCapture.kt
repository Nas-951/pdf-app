package com.example.pdfapp.audit

import com.tom_roush.pdfbox.contentstream.PDContentStream
import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.cos.COSArray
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
 * Read-only PDFBox adapter that captures painted vector paths in page space.
 * It deliberately fails closed for text, images, shadings, inline images and
 * graphics-state features whose clipping/appearance is not yet modelled.
 * Capturing geometry is not permission to erase or reconstruct PDF content.
 */
object PdfBoxPathGeometryCapture {
    enum class Status { COMPLETE, INCOMPLETE, FAILED }
    data class Limits(
        val maxPages: Int = 500,
        val maxStreams: Int = 20_000,
        val maxDepth: Int = 32,
        val maxDecodedBytesPerStream: Long = 8L * 1024L * 1024L,
        val maxTokensPerStream: Int = 2_000_000,
        val maxTotalTokens: Long = 10_000_000L,
        val maxPendingOperands: Int = 64,
        val maxDashElements: Int = 4096,
        val maxCoordinateMagnitude: Double = 1.0e9
    )
    data class Result(
        val status: Status,
        val paths: List<PdfPathGeometryCapture.PaintedPath>,
        val pagesScanned: Int,
        val streamsScanned: Int,
        val operatorsScanned: Long,
        val reasons: List<String>
    ) {
        val reconstructionAuthorized: Boolean get() = false
    }

    fun capture(document: PDDocument, limits: Limits = Limits()): Result {
        val geometry = ArrayList<PdfPathGeometryCapture.PaintedPath>()
        val reasons = ArrayList<String>()
        val activeForms = IdentityHashMap<COSStream, Boolean>()
        var status = Status.COMPLETE
        var pagesScanned = 0
        var streamsScanned = 0
        var totalTokens = 0L
        var operatorsScanned = 0L
        var currentSourceStreamId = ""
        var capture = PdfPathGeometryCapture(0)

        fun mark(code: String, failed: Boolean = false) {
            if (failed) status = Status.FAILED
            else if (status == Status.COMPLETE) status = Status.INCOMPLETE
            if (reasons.size < 96 && code !in reasons) reasons += code
            capture.markUnsupported(code)
        }
        fun valid(v: Double): Boolean = v.isFinite() && kotlin.math.abs(v) <= limits.maxCoordinateMagnitude
        fun matrixOf(value: Matrix?): PdfPathGeometryCapture.Matrix? = value?.let {
            PdfPathGeometryCapture.Matrix(it.scaleX.toDouble(), it.shearY.toDouble(),
                it.shearX.toDouble(), it.scaleY.toDouble(), it.translateX.toDouble(), it.translateY.toDouble())
        }

        fun scan(stream: PDContentStream, scope: String, pageIndex: Int,
                 inheritedResources: PDResources?, occurrence: List<String>, depth: Int) {
            if (depth > limits.maxDepth) { mark("FORM_DEPTH_LIMIT:$scope"); return }
            if (streamsScanned >= limits.maxStreams) { mark("STREAM_LIMIT:$scope"); return }
            val resources = stream.resources ?: inheritedResources
            if (resources == null) { mark("RESOURCES_MISSING:$scope"); return }
            streamsScanned++
            val previousSourceStreamId = currentSourceStreamId
            currentSourceStreamId = scope
            capture.setOccurrencePath(occurrence)
            capture.setSourceStreamId(scope)
            var bounded: PdfAuditBoundedInputStream? = null
            try {
                val content = object : PDContentStream {
                    override fun getContents(): InputStream {
                        val src = stream.contents ?: ByteArrayInputStream(ByteArray(0))
                        return PdfAuditBoundedInputStream(src, limits.maxDecodedBytesPerStream).also { bounded = it }
                    }
                    override fun getResources(): PDResources = resources
                    override fun getBBox(): PDRectangle? = stream.bBox
                    override fun getMatrix(): Matrix? = stream.matrix
                }
                val parser = PDFStreamParser(content)
                val operands = ArrayList<COSBase>(8)
                var tokenCount = 0
                var opIndex = 0L
                var localGraphicsDepth = 0
                while (true) {
                    val token = parser.parseNextToken() ?: break
                    tokenCount++
                    totalTokens++
                    if (tokenCount > limits.maxTokensPerStream || totalTokens > limits.maxTotalTokens) {
                        mark("TOKEN_LIMIT:$scope"); break
                    }
                    if (token !is Operator) {
                        if (token is COSBase && operands.size < limits.maxPendingOperands) operands += token
                        else { mark("PENDING_OPERAND_LIMIT:$scope"); operands.clear() }
                        continue
                    }
                    opIndex++
                    operatorsScanned++
                    capture.setCurrentOperatorIndex(opIndex)
                    val op = token.name
                    if (op == "BI") { mark("INLINE_IMAGE_NOT_AUDITED:$scope"); break }
                    fun nums(n: Int): List<Double>? {
                        if (operands.size != n) return null
                        val out = operands.map { (it as? COSNumber)?.doubleValue() ?: return null }
                        return if (out.all(::valid)) out else null
                    }
                    fun needNums(n: Int, action: (List<Double>) -> Unit) {
                        val values = nums(n)
                        if (values == null) mark("OPERANDS_INVALID:$scope:$op") else action(values)
                    }
                    when (op) {
                        "q" -> if (operands.isEmpty()) { capture.save(); localGraphicsDepth++ } else mark("Q_OPERANDS_INVALID:$scope")
                        "Q" -> if (operands.isEmpty() && localGraphicsDepth > 0) { capture.restore(); localGraphicsDepth-- }
                               else mark("Q_WITHOUT_LOCAL_q:$scope")
                        "cm" -> needNums(6) { capture.concat(PdfPathGeometryCapture.Matrix(it[0],it[1],it[2],it[3],it[4],it[5])) }
                        "w" -> needNums(1) { capture.setStrokeStyle(currentStyle(capture, width=it[0])) }
                        "J" -> needNums(1) { if (it[0] % 1.0 != 0.0) mark("LINE_CAP_INVALID:$scope") else capture.setStrokeStyle(currentStyle(capture, cap=it[0].toInt())) }
                        "j" -> needNums(1) { if (it[0] % 1.0 != 0.0) mark("LINE_JOIN_INVALID:$scope") else capture.setStrokeStyle(currentStyle(capture, join=it[0].toInt())) }
                        "M" -> needNums(1) { capture.setStrokeStyle(currentStyle(capture, miter=it[0])) }
                        "d" -> {
                            val phase = operands.lastOrNull() as? COSNumber
                            val dash = operands.firstOrNull() as? COSArray
                            val values = if (dash != null && dash.size() <= limits.maxDashElements) {
                                (0 until dash.size()).mapNotNull { (dash.getObject(it) as? COSNumber)?.doubleValue() }.takeIf { it.size == dash.size() }
                            } else null
                            if (operands.size != 2 || phase == null || values == null || !valid(phase.doubleValue())) mark("DASH_PATTERN_INVALID:$scope")
                            else capture.setStrokeStyle(currentStyle(capture, dash=values, phase=phase.doubleValue()))
                        }
                        "m" -> needNums(2) { capture.moveTo(it[0],it[1]) }
                        "l" -> needNums(2) { capture.lineTo(it[0],it[1]) }
                        "c" -> needNums(6) { capture.curveTo(it[0],it[1],it[2],it[3],it[4],it[5]) }
                        "v" -> needNums(4) { capture.curveV(it[0],it[1],it[2],it[3]) }
                        "y" -> needNums(4) { capture.curveY(it[0],it[1],it[2],it[3]) }
                        "h" -> if (operands.isEmpty()) capture.closePath() else mark("H_OPERANDS_INVALID:$scope")
                        "re" -> needNums(4) { capture.rectangle(it[0],it[1],it[2],it[3]) }
                        "W" -> if (operands.isEmpty()) capture.clip(false) else mark("W_OPERANDS_INVALID:$scope")
                        "W*" -> if (operands.isEmpty()) capture.clip(true) else mark("WSTAR_OPERANDS_INVALID:$scope")
                        "S" -> if (operands.isEmpty()) capture.paint(PdfPathGeometryCapture.Paint.STROKE) else mark("S_OPERANDS_INVALID:$scope")
                        "s" -> if (operands.isEmpty()) { capture.closePath(); capture.paint(PdfPathGeometryCapture.Paint.STROKE) } else mark("S_OPERANDS_INVALID:$scope")
                        "f", "F" -> if (operands.isEmpty()) capture.paint(PdfPathGeometryCapture.Paint.FILL_NONZERO) else mark("F_OPERANDS_INVALID:$scope")
                        "f*" -> if (operands.isEmpty()) capture.paint(PdfPathGeometryCapture.Paint.FILL_EVENODD) else mark("FSTAR_OPERANDS_INVALID:$scope")
                        "B" -> if (operands.isEmpty()) capture.paint(PdfPathGeometryCapture.Paint.FILL_STROKE_NONZERO) else mark("B_OPERANDS_INVALID:$scope")
                        "B*" -> if (operands.isEmpty()) capture.paint(PdfPathGeometryCapture.Paint.FILL_STROKE_EVENODD) else mark("BSTAR_OPERANDS_INVALID:$scope")
                        "b" -> if (operands.isEmpty()) { capture.closePath(); capture.paint(PdfPathGeometryCapture.Paint.FILL_STROKE_NONZERO) } else mark("B_OPERANDS_INVALID:$scope")
                        "b*" -> if (operands.isEmpty()) { capture.closePath(); capture.paint(PdfPathGeometryCapture.Paint.FILL_STROKE_EVENODD) } else mark("BSTAR_OPERANDS_INVALID:$scope")
                        "n" -> if (operands.isEmpty()) capture.paint(PdfPathGeometryCapture.Paint.END_PATH) else mark("N_OPERANDS_INVALID:$scope")
                        "Do" -> {
                            val name = (operands.singleOrNull() as? COSName)?.name
                            if (name.isNullOrBlank()) mark("DO_OPERAND_INVALID:$scope") else {
                                val target = try { resources.getXObject(COSName.getPDFName(name)) } catch (_: Exception) { null }
                                when (target) {
                                    is PDFormXObject -> {
                                        val formStream = target.cosObject
                                        if (activeForms.containsKey(formStream)) mark("FORM_RECURSION:$scope")
                                        else {
                                            val fm = matrixOf(target.matrix)
                                            if (fm == null) mark("FORM_MATRIX_INVALID:$scope") else {
                                                // Form content has its own current path. q/Q do not save it.
                                                val callerPath = capture.suspendCurrentPath()
                                                capture.save()
                                                capture.concat(fm)
                                                val bbox = target.bBox
                                                if (bbox == null) mark("FORM_BBOX_MISSING:$scope") else {
                                                    capture.rectangle(bbox.lowerLeftX.toDouble(), bbox.lowerLeftY.toDouble(), bbox.width.toDouble(), bbox.height.toDouble())
                                                    capture.clip(false)
                                                    capture.paint(PdfPathGeometryCapture.Paint.END_PATH)
                                                }
                                                activeForms[formStream] = true
                                                try { scan(target, "$scope/$name", pageIndex, target.resources ?: resources,
                                                    occurrence + "$scope:$name@$opIndex", depth + 1) }
                                                finally {
                                                    activeForms.remove(formStream)
                                                    capture.setOccurrencePath(occurrence)
                                                    // Discard any unfinished Form path, restore invocation graphics,
                                                    // then reinstate the caller's current path exactly.
                                                    capture.suspendCurrentPath()
                                                    capture.restore()
                                                    capture.restoreCurrentPath(callerPath)
                                                }
                                            }
                                        }
                                    }
                                    is PDImageXObject -> mark("IMAGE_DO_NOT_GEOMETRICALLY_CAPTURED:$scope:$name")
                                    else -> mark("DO_TARGET_UNSUPPORTED:$scope:$name")
                                }
                            }
                        }
                        else -> mark("UNSUPPORTED_OPERATOR:$scope:$op")
                    }
                    operands.clear()
                }
                if (operands.isNotEmpty()) mark("TRAILING_OPERANDS:$scope")
                if (localGraphicsDepth > 0) {
                    mark("UNCLOSED_LOCAL_GRAPHICS_STATE:$scope")
                    while (localGraphicsDepth > 0) { capture.restore(); localGraphicsDepth-- }
                }
                if (bounded?.limitExceeded == true) mark("DECODED_BYTE_LIMIT:$scope")
                if (bounded?.reachedUnderlyingEof != true) mark("STREAM_END_UNCONFIRMED:$scope")
            } catch (_: Exception) { mark("PATH_CAPTURE_FAILED:$scope", true) }
            finally {
                try { bounded?.close() } catch (_: Exception) { }
                currentSourceStreamId = previousSourceStreamId
                capture.setSourceStreamId(previousSourceStreamId)
            }
        }

        try {
            val iterator = document.pages.iterator()
            while (iterator.hasNext()) {
                if (pagesScanned >= limits.maxPages) { mark("PAGE_LIMIT"); break }
                val page: PDPage = iterator.next()
                val pageStream = object : PDContentStream {
                    override fun getContents(): InputStream = page.contents ?: ByteArrayInputStream(ByteArray(0))
                    override fun getResources(): PDResources? = page.resources
                    override fun getBBox(): PDRectangle? = null
                    override fun getMatrix(): Matrix? = null
                }
                capture = PdfPathGeometryCapture(pagesScanned)
                scan(pageStream, "P$pagesScanned", pagesScanned, page.resources, emptyList(), 0)
                geometry += capture.results()
                capture.incompleteReasons().forEach { if (it !in reasons && reasons.size < 96) reasons += it }
                if (!capture.isComplete() && status == Status.COMPLETE) status = Status.INCOMPLETE
                pagesScanned++
            }
        } catch (_: Exception) { mark("DOCUMENT_SCAN_FAILED", true) }
        return Result(status, geometry, pagesScanned, streamsScanned, operatorsScanned, reasons.toList())
    }

    // Stroke style is read-modify-write; this accessor is deliberately provided by
    // the capture model rather than duplicating PDF graphics state in the adapter.
    private fun currentStyle(capture: PdfPathGeometryCapture, width: Double? = null, cap: Int? = null,
        join: Int? = null, miter: Double? = null, dash: List<Double>? = null, phase: Double? = null) =
        capture.strokeStyle().let { old -> PdfPathGeometryCapture.StrokeStyle(
            width ?: old.width, cap ?: old.cap, join ?: old.join, miter ?: old.miterLimit,
            dash ?: old.dash, phase ?: old.dashPhase) }
}
