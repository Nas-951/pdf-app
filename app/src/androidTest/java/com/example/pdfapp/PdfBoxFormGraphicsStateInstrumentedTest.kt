package com.example.pdfapp

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.pdfapp.audit.PdfBoxFormTextTraversalAudit
import com.example.pdfapp.audit.PdfFormTextTraversalAudit
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.util.Matrix
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Regression test for PAGE -> Form -> nested Form traversal.
 *
 * It adds three real invocations of the existing outer Form:
 * 1) an untransformed baseline invocation,
 * 2) an invocation inside q/Q with two successive cm transformations,
 * 3) an untransformed invocation after Q.
 *
 * The final two baseline matrices must match, proving that Q restores the
 * caller CTM. The transformed visit must retain the composed matrix.
 */
@RunWith(AndroidJUnit4::class)
class PdfBoxFormGraphicsStateInstrumentedTest {

    private val appContext
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    private val testContext
        get() = InstrumentationRegistry.getInstrumentation().context

    @Before
    fun initializePdfBox() {
        PDFBoxResourceLoader.init(appContext)
    }

    private fun openNestedCorpus(): PDDocument {
        val bytes = testContext.assets
            .open("naspdfpro_nested_form_validation.pdf")
            .use { input ->
                ByteArrayOutputStream().use { output ->
                    input.copyTo(output)
                    output.toByteArray()
                }
            }
        return PDDocument.load(bytes)
    }

    @Test
    fun nestedFormVisitsKeepComposedCmAndRestoreCtmAfterQ() {
        openNestedCorpus().use { document ->
            val page = document.getPage(0)
            val resources = requireNotNull(page.resources) {
                "Nested Form corpus page must have resources"
            }
            val outerForm = resources.xObjectNames
                .mapNotNull { name -> runCatching { resources.getXObject(name) }.getOrNull() }
                .filterIsInstance<PDFormXObject>()
                .firstOrNull()
                ?: throw AssertionError("Expected an outer Form XObject on the test page")

            // Capture the traversal baseline before appending anything. This
            // regression targets Form traversal and effective CTM composition;
            // PDFTextStripper extraction counts are deliberately not used here.
            val baselineResult = PdfBoxFormTextTraversalAudit.audit(document)
            assertEquals(
                "Baseline Form traversal must complete: ${baselineResult.reasons}",
                PdfBoxFormTextTraversalAudit.Status.COMPLETE,
                baselineResult.status
            )
            val baselineTraversal = requireNotNull(baselineResult.traversal) {
                "Expected complete baseline Form traversal"
            }
            val baselineInnerVisitCount = baselineTraversal.visits.count {
                it.kind == PdfFormTextTraversalAudit.ScopeKind.FORM && it.depth == 2
            }
            assertTrue("The nested corpus must contain inner Form visits", baselineInnerVisitCount > 0)

            PDPageContentStream(
                document,
                page,
                PDPageContentStream.AppendMode.APPEND,
                true,
                true
            ).use { content ->
                // Control visit before q: the page CTM is unchanged.
                content.drawForm(outerForm)

                // Two successive cm operations must compose inside this saved state.
                content.saveGraphicsState()
                content.transform(Matrix(2.0f, 0.0f, 0.0f, 1.5f, 30.0f, 40.0f))
                content.transform(Matrix(1.25f, 0.0f, 0.0f, 0.75f, 7.0f, 9.0f))
                content.drawForm(outerForm)
                content.restoreGraphicsState()

                // This visit must have the same effective matrix as the control.
                content.drawForm(outerForm)
            }

            val result = PdfBoxFormTextTraversalAudit.audit(document)
            assertEquals(
                "Form traversal must complete after q/Q and successive cm: ${result.reasons}",
                PdfBoxFormTextTraversalAudit.Status.COMPLETE,
                result.status
            )

            val traversal = requireNotNull(result.traversal) {
                "Expected complete Form traversal"
            }
            assertEquals(PdfFormTextTraversalAudit.Status.COMPLETE, traversal.status)

            val innerVisits = traversal.visits.filter {
                it.kind == PdfFormTextTraversalAudit.ScopeKind.FORM && it.depth == 2
            }
            assertEquals(
                "Three appended outer-Form calls should add three inner-Form visits",
                baselineInnerVisitCount + 3,
                innerVisits.size
            )

            // The baseline can contain more than one inner visit. The three
            // appended calls follow it in stream order: baseline, transformed,
            // then baseline after Q.
            val appendedStart = baselineInnerVisitCount
            val baselineBeforeQ = innerVisits[appendedStart].effectiveMatrix
            val transformedInsideQ = innerVisits[appendedStart + 1].effectiveMatrix
            val baselineAfterQ = innerVisits[appendedStart + 2].effectiveMatrix

            fun assertMatrixClose(
                expected: PdfFormTextTraversalAudit.Matrix,
                actual: PdfFormTextTraversalAudit.Matrix,
                message: String
            ) {
                assertTrue("$message (a)", abs(expected.a - actual.a) < 0.0001)
                assertTrue("$message (b)", abs(expected.b - actual.b) < 0.0001)
                assertTrue("$message (c)", abs(expected.c - actual.c) < 0.0001)
                assertTrue("$message (d)", abs(expected.d - actual.d) < 0.0001)
                assertTrue("$message (e)", abs(expected.e - actual.e) < 0.0001)
                assertTrue("$message (f)", abs(expected.f - actual.f) < 0.0001)
            }

            assertMatrixClose(
                baselineBeforeQ,
                baselineAfterQ,
                "Q must restore the exact page CTM after the transformed invocation"
            )

            assertTrue(
                "Two cm operations inside q must produce a distinct effective X scale",
                abs(transformedInsideQ.a - baselineBeforeQ.a) > 0.1
            )
            // Do not compare only matrix.d: a nested Form may rotate or skew
            // its local axes, making d zero (or unchanged) even when the caller
            // CTM's Y scale was correctly composed. The transformed Y basis is
            // the vector (c, d), so compare its Euclidean length instead.
            fun yBasisScale(matrix: PdfFormTextTraversalAudit.Matrix): Double =
                sqrt(matrix.c * matrix.c + matrix.d * matrix.d)

            val baselineYScale = yBasisScale(baselineBeforeQ)
            val transformedYScale = yBasisScale(transformedInsideQ)
            assertTrue(
                "Two cm operations inside q must change the effective Y-axis scale " +
                    "(baseline=$baselineYScale, transformed=$transformedYScale, " +
                    "baselineMatrix=$baselineBeforeQ, transformedMatrix=$transformedInsideQ)",
                abs(transformedYScale - baselineYScale) > 0.05
            )
            assertTrue(
                "The composed cm operations must affect effective X translation",
                abs(transformedInsideQ.e - baselineBeforeQ.e) > 1.0
            )
            assertTrue(
                "The composed cm operations must affect effective Y translation",
                abs(transformedInsideQ.f - baselineBeforeQ.f) > 1.0
            )
        }
    }
}
