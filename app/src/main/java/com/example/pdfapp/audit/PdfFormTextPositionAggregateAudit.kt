package com.example.pdfapp.audit

/**
 * Fail-closed aggregation layer for text-position audits produced for each PAGE/FORM visit.
 * It deliberately does not open PDF streams or invoke PDFBox: the caller supplies the
 * per-scope results from PdfBoxTextPositionPageAudit and the validated traversal graph.
 */
object PdfFormTextPositionAggregateAudit {
    enum class Status { COMPLETE, INCOMPLETE, FAILED }

    data class ScopeAudit(
        val visitIndex: Int,
        val scopeId: String,
        val pageAudit: PdfBoxTextPositionPageAudit.Result
    )

    data class Limits(
        val maxScopeAudits: Int = 20_000,
        val maxTotalDecodedBytes: Long = 256L * 1024L * 1024L,
        val maxTotalTokens: Long = 20_000_000L,
        val maxTotalTextOperators: Long = 5_000_000L,
        val maxReasons: Int = 48
    )

    data class VisitResult(
        val visitIndex: Int,
        val scopeId: String,
        val kind: PdfFormTextTraversalAudit.ScopeKind,
        val depth: Int,
        val invocationPath: List<String>,
        val effectiveMatrix: PdfFormTextTraversalAudit.Matrix,
        val positionAudit: PdfTextPositionAudit.Result
    )

    data class Result(
        val status: Status,
        val scopesAudited: Int,
        val totalDecodedBytes: Long,
        val totalTokens: Long,
        val totalTextOperators: Long,
        val visits: List<VisitResult>,
        val reasons: List<String>
    ) {
        val reconstructionAuthorized: Boolean get() = false
    }

    fun aggregate(
        traversal: PdfFormTextTraversalAudit.Result,
        audits: List<ScopeAudit>,
        limits: Limits = Limits()
    ): Result {
        var status = Status.COMPLETE
        val reasons = ArrayList<String>()
        fun mark(code: String, failed: Boolean = false) {
            if (failed) status = Status.FAILED
            else if (status == Status.COMPLETE) status = Status.INCOMPLETE
            if (reasons.size < limits.maxReasons && code !in reasons) reasons += code
        }
        fun emptyResult() = Result(status, 0, 0L, 0L, 0L, emptyList(), reasons.toList())

        if (limits.maxScopeAudits < 0 || limits.maxTotalDecodedBytes < 0L ||
            limits.maxTotalTokens < 0L || limits.maxTotalTextOperators < 0L || limits.maxReasons < 0) {
            mark("INVALID_LIMITS", true)
            return emptyResult()
        }
        if (traversal.status != PdfFormTextTraversalAudit.Status.COMPLETE) {
            mark("FORM_TRAVERSAL_NOT_COMPLETE", traversal.status == PdfFormTextTraversalAudit.Status.FAILED)
            return emptyResult()
        }
        if (audits.size > limits.maxScopeAudits) {
            mark("SCOPE_AUDIT_LIMIT")
            return emptyResult()
        }
        if (audits.size != traversal.visits.size) mark("SCOPE_AUDIT_COVERAGE_MISMATCH")

        val byVisit = HashMap<Int, ScopeAudit>()
        for (audit in audits) {
            if (audit.visitIndex < 0 || audit.visitIndex >= traversal.visits.size) {
                mark("SCOPE_AUDIT_INDEX_INVALID"); continue
            }
            if (byVisit.put(audit.visitIndex, audit) != null) mark("DUPLICATE_SCOPE_AUDIT")
            if (audit.scopeId != traversal.visits.getOrNull(audit.visitIndex)?.scopeId) mark("SCOPE_AUDIT_ID_MISMATCH")
            when (audit.pageAudit.status) {
                PdfBoxTextPositionPageAudit.Status.COMPLETE -> if (audit.pageAudit.positionAudit == null) mark("POSITION_RESULT_MISSING")
                PdfBoxTextPositionPageAudit.Status.INCOMPLETE -> mark("SCOPE_TEXT_AUDIT_INCOMPLETE")
                PdfBoxTextPositionPageAudit.Status.FAILED -> mark("SCOPE_TEXT_AUDIT_FAILED", true)
            }
        }

        var bytes = 0L
        var tokens = 0L
        var operators = 0L
        for (audit in audits) {
            bytes = safeAdd(bytes, audit.pageAudit.decodedBytes) ?: run { mark("DECODED_BYTE_TOTAL_OVERFLOW", true); bytes }
            tokens = safeAdd(tokens, audit.pageAudit.tokensVisited.toLong()) ?: run { mark("TOKEN_TOTAL_OVERFLOW", true); tokens }
            operators = safeAdd(operators, audit.pageAudit.textOperatorsVisited.toLong()) ?: run { mark("TEXT_OPERATOR_TOTAL_OVERFLOW", true); operators }
        }
        if (bytes > limits.maxTotalDecodedBytes) mark("TOTAL_DECODED_BYTE_LIMIT")
        if (tokens > limits.maxTotalTokens) mark("TOTAL_TOKEN_LIMIT")
        if (operators > limits.maxTotalTextOperators) mark("TOTAL_TEXT_OPERATOR_LIMIT")
        if (byVisit.size != traversal.visits.size) mark("SCOPE_AUDIT_COVERAGE_INCOMPLETE")

        if (status != Status.COMPLETE) return emptyResult()

        val results = ArrayList<VisitResult>(traversal.visits.size)
        for (index in traversal.visits.indices) {
            val visit = traversal.visits[index]
            val audit = byVisit[index] ?: run { mark("SCOPE_AUDIT_MISSING"); return emptyResult() }
            val position = audit.pageAudit.positionAudit ?: run { mark("POSITION_RESULT_MISSING"); return emptyResult() }
            results += VisitResult(index, visit.scopeId, visit.kind, visit.depth,
                visit.invocationPath.toList(), visit.effectiveMatrix, position)
        }
        return Result(Status.COMPLETE, results.size, bytes, tokens, operators, results, emptyList())
    }

    private fun safeAdd(a: Long, b: Long): Long? =
        if (a < 0L || b < 0L || Long.MAX_VALUE - a < b) null else a + b
}
