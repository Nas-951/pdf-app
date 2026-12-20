package com.example.pdfapp

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.pdfapp.audit.PdfBoxFormTextTraversalAudit
import com.example.pdfapp.audit.PdfFormTextTraversalAudit
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.util.Matrix
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import kotlin.math.abs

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

            val text = PDFTextStripper().getText(document)
            val textOccurrences = Regex("INNER NESTED FORM TEXT").findAll(text).count()
            assertEquals(
                "The corpus has one original nested text occurrence; three appended calls make four",
                4,
                textOccurrences
            )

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
                "One original visit plus three appended visits should reach the nested Form",
                4,
                innerVisits.size
            )

            // Visit order: original corpus invocation, appended baseline,
            // transformed invocation inside q/Q, then baseline after Q.
            val baselineBeforeQ = innerVisits[1].effectiveMatrix
            val transformedInsideQ = innerVisits[2].effectiveMatrix
            val baselineAfterQ = innerVisits[3].effectiveMatrix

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
            assertTrue(
                "Two cm operations inside q must produce a distinct effective Y scale",
                abs(transformedInsideQ.d - baselineBeforeQ.d) > 0.1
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
