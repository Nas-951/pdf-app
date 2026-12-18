package com.example.pdfapp.audit

import com.tom_roush.pdfbox.pdmodel.PDDocument

/**
 * Bounded orchestration for PAGE/FORM text-position auditing.
 * It first requires a complete Form traversal, then resolves every traversal visit to the
 * exact PDFBox content stream and resource dictionary captured by the traversal adapter.
 * A Form stream is parsed once per unique scope and its immutable result is reused for
 * repeated invocations; the aggregate still accounts for every visit. No partial result is
 * exposed and this class never authorizes reconstruction.
 */
object PdfBoxFormTextPositionAudit {
    enum class Status { COMPLETE, INCOMPLETE, FAILED }

    data class Limits(
        val traversal: PdfBoxFormTextTraversalAudit.Limits = PdfBoxFormTextTraversalAudit.Limits(),
        val text: PdfBoxTextPositionPageAudit.Limits = PdfBoxTextPositionPageAudit.Limits(),
        val aggregate: PdfFormTextPositionAggregateAudit.Limits = PdfFormTextPositionAggregateAudit.Limits(),
        val maxUniqueScopeAudits: Int = 20_000
    )

    data class Result(
        val status: Status,
        val traversal: PdfBoxFormTextTraversalAudit.Result?,
        val aggregate: PdfFormTextPositionAggregateAudit.Result?,
        val uniqueScopesAudited: Int,
        val reasons: List<String>
    ) {
        val reconstructionAuthorized: Boolean get() = false
    }

    fun audit(document: PDDocument, limits: Limits = Limits()): Result {
        if (limits.maxUniqueScopeAudits < 0 || limits.aggregate.maxScopeAudits < 0) {
            return result(Status.FAILED, null, null, 0, listOf("INVALID_LIMITS"))
        }

        val traversalResult = try {
            PdfBoxFormTextTraversalAudit.audit(document, limits.traversal)
        } catch (_: Exception) {
            return result(Status.FAILED, null, null, 0, listOf("FORM_TRAVERSAL_EXCEPTION"))
        }
        val traversal = traversalResult.traversal
        if (traversalResult.status != PdfBoxFormTextTraversalAudit.Status.COMPLETE ||
            traversal == null || traversal.status != PdfFormTextTraversalAudit.Status.COMPLETE) {
            val failed = traversalResult.status == PdfBoxFormTextTraversalAudit.Status.FAILED ||
                traversal?.status == PdfFormTextTraversalAudit.Status.FAILED
            val reasons = (traversalResult.reasons + (traversal?.reasons ?: emptyList()) + "FORM_TRAVERSAL_NOT_COMPLETE").distinct()
            return result(if (failed) Status.FAILED else Status.INCOMPLETE, traversalResult, null, 0, reasons)
        }

        if (traversal.visits.size > limits.aggregate.maxScopeAudits) {
            return result(Status.INCOMPLETE, traversalResult, null, 0, listOf("SCOPE_AUDIT_LIMIT"))
        }
        val uniqueIds = LinkedHashSet<String>()
        for (visit in traversal.visits) uniqueIds += visit.scopeId
        if (uniqueIds.size > limits.maxUniqueScopeAudits) {
            return result(Status.INCOMPLETE, traversalResult, null, 0, listOf("UNIQUE_SCOPE_AUDIT_LIMIT"))
        }

        val sources = traversalResult.scopeSources
        if (sources.isEmpty() || uniqueIds.any { it !in sources }) {
            return result(Status.INCOMPLETE, traversalResult, null, 0, listOf("SCOPE_SOURCE_COVERAGE_INCOMPLETE"))
        }

        val cache = HashMap<String, PdfBoxTextPositionPageAudit.Result>()
        val audits = ArrayList<PdfFormTextPositionAggregateAudit.ScopeAudit>(traversal.visits.size)
        try {
            traversal.visits.forEachIndexed { index, visit ->
                val source = sources[visit.scopeId]
                    ?: return result(Status.INCOMPLETE, traversalResult, null, cache.size,
                        listOf("SCOPE_SOURCE_MISSING"))
                if (source.scopeId != visit.scopeId || source.kind != visit.kind) {
                    return result(Status.INCOMPLETE, traversalResult, null, cache.size,
                        listOf("SCOPE_SOURCE_ID_OR_KIND_MISMATCH"))
                }
                val pageAudit = cache.getOrPut(visit.scopeId) {
                    val kind = when (visit.kind) {
                        PdfFormTextTraversalAudit.ScopeKind.PAGE -> PdfBoxTextPositionScopeAudit.Kind.PAGE
                        PdfFormTextTraversalAudit.ScopeKind.FORM -> PdfBoxTextPositionScopeAudit.Kind.FORM
                    }
                    PdfBoxTextPositionScopeAudit.audit(
                        visit.scopeId, kind, source.contentStream, source.resources, limits.text
                    ).audit
                }
                audits += PdfFormTextPositionAggregateAudit.ScopeAudit(index, visit.scopeId, pageAudit)
            }
        } catch (_: Exception) {
            return result(Status.FAILED, traversalResult, null, cache.size, listOf("TEXT_POSITION_ORCHESTRATION_FAILED"))
        }

        val aggregate = try {
            PdfFormTextPositionAggregateAudit.aggregate(traversal, audits, limits.aggregate)
        } catch (_: Exception) {
            return result(Status.FAILED, traversalResult, null, cache.size, listOf("TEXT_POSITION_AGGREGATION_FAILED"))
        }
        val status = when (aggregate.status) {
            PdfFormTextPositionAggregateAudit.Status.COMPLETE -> Status.COMPLETE
            PdfFormTextPositionAggregateAudit.Status.INCOMPLETE -> Status.INCOMPLETE
            PdfFormTextPositionAggregateAudit.Status.FAILED -> Status.FAILED
        }
        return result(status, traversalResult, aggregate, cache.size, aggregate.reasons)
    }

    private fun result(
        status: Status,
        traversal: PdfBoxFormTextTraversalAudit.Result?,
        aggregate: PdfFormTextPositionAggregateAudit.Result?,
        uniqueScopesAudited: Int,
        reasons: List<String>
    ) = Result(status, traversal, aggregate, uniqueScopesAudited, reasons.take(48))
}
