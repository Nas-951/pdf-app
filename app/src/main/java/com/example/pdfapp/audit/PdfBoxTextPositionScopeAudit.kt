package com.example.pdfapp.audit

import com.tom_roush.pdfbox.contentstream.PDContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources

/**
 * Scope-aware entry point for the shared PDFBox text-position parser.
 * A caller may pass a page or a Form XObject, but must pass that exact scope's resources.
 * Results are shaped for PdfFormTextPositionAggregateAudit.ScopeAudit.
 */
object PdfBoxTextPositionScopeAudit {
    enum class Kind { PAGE, FORM }

    data class Result(
        val scopeId: String,
        val kind: Kind,
        val audit: PdfBoxTextPositionPageAudit.Result
    ) {
        val reconstructionAuthorized: Boolean get() = false
    }

    fun audit(
        scopeId: String,
        kind: Kind,
        contentStream: PDContentStream,
        resources: PDResources?,
        limits: PdfBoxTextPositionPageAudit.Limits = PdfBoxTextPositionPageAudit.Limits()
    ): Result {
        if (scopeId.isBlank() || scopeId.length > 256) {
            return Result(
                scopeId = scopeId.take(256),
                kind = kind,
                audit = PdfBoxTextPositionPageAudit.Result(
                    PdfBoxTextPositionPageAudit.Status.FAILED,
                    0L, 0, 0, null, listOf("SCOPE_ID_INVALID")
                )
            )
        }
        return Result(
            scopeId,
            kind,
            PdfBoxTextPositionPageAudit.audit(contentStream, resources, limits)
        )
    }
}
