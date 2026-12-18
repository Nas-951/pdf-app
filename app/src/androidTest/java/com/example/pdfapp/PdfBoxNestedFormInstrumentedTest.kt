package com.example.pdfapp

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.pdfapp.audit.PdfBoxFormTextPositionAudit
import com.example.pdfapp.audit.PdfBoxFormTextTraversalAudit
import com.example.pdfapp.audit.PdfFormTextTraversalAudit
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import kotlin.math.abs

/**
 * Real PDFBox Android regression tests for nested Form XObjects and composed matrices.
 * This is deliberately separate from the already-passing four-test base corpus.
 */
@RunWith(AndroidJUnit4::class)
class PdfBoxNestedFormInstrumentedTest {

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
    fun nestedFormTextIsExtractedForBothPageInvocations() {
        openNestedCorpus().use { document ->
            assertEquals(1, document.numberOfPages)
            val text = PDFTextStripper().getText(document)
            val occurrences = Regex("INNER NESTED FORM TEXT").findAll(text).count()
            assertEquals(
                "Nested Form text should appear for both invocations",
                2,
                occurrences
            )
        }
    }

    @Test
    fun nestedFormTraversalComposesPageAndFormMatricesPerInvocation() {
        openNestedCorpus().use { document ->
            val result = PdfBoxFormTextTraversalAudit.audit(document)
            assertEquals(
                "PDFBox Form traversal should complete: ${result.reasons}",
                PdfBoxFormTextTraversalAudit.Status.COMPLETE,
                result.status
            )

            val traversal = requireNotNull(result.traversal) {
                "Expected a complete Form traversal result"
            }
            assertEquals(
                PdfFormTextTraversalAudit.Status.COMPLETE,
                traversal.status
            )
            assertEquals(
                "Expected page -> outer form -> inner form",
                2,
                traversal.maximumDepth
            )

            val innerVisits = traversal.visits.filter {
                it.kind == PdfFormTextTraversalAudit.ScopeKind.FORM &&
                    it.depth == 2
            }

            assertEquals(
                "The nested Form must be visited once per outer invocation",
                2,
                innerVisits.size
            )

            val first = innerVisits[0].effectiveMatrix
            val second = innerVisits[1].effectiveMatrix

            assertTrue(
                "First invocation should include the page scale",
                abs(first.a - 2.5) < 0.02
            )
            assertTrue(
                "First invocation should include the page/form Y scale",
                abs(first.d - 1.2) < 0.02
            )
            assertTrue(
                "First invocation should include composed X translation",
                abs(first.e - 54.0) < 0.05
            )
            assertTrue(
                "First invocation should include composed Y translation",
                abs(first.f - 116.5) < 0.05
            )
            assertTrue(
                "Second invocation must retain its distinct rotation/translation",
                first != second
            )
            assertTrue(
                "Second invocation X translation should differ",
                abs(second.e - first.e) > 10.0
            )
            assertTrue(
                "Second invocation Y translation should differ",
                abs(second.f - first.f) > 10.0
            )
        }
    }

    @Test
    fun nestedFormTextPositionAuditCoversBothInnerFormVisits() {
        openNestedCorpus().use { document ->
            val result = PdfBoxFormTextPositionAudit.audit(document)
            assertEquals(
                "PDFBox PAGE/FORM text-position audit should complete: ${result.reasons}",
                PdfBoxFormTextPositionAudit.Status.COMPLETE,
                result.status
            )

            val aggregate = requireNotNull(result.aggregate) {
                "Expected aggregated text-position results"
            }

            assertEquals(
                2,
                aggregate.visits.count {
                    it.kind == PdfFormTextTraversalAudit.ScopeKind.FORM &&
                        it.depth == 2
                }
            )
        }
    }
}
