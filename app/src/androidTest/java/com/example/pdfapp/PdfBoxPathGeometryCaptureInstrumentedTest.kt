package com.example.pdfapp

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.pdfapp.audit.PdfBoxPathGeometryCapture
import com.example.pdfapp.audit.PdfPathGeometryCapture
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import kotlin.math.abs

/**
 * Real PDFBox Android integration test for current-path isolation across nested Forms.
 * The fixture is assembled as a small valid PDF in memory, so no extra binary asset is needed.
 */
@RunWith(AndroidJUnit4::class)
class PdfBoxPathGeometryCaptureInstrumentedTest {

    @Before
    fun initializePdfBox() {
        PDFBoxResourceLoader.init(InstrumentationRegistry.getInstrumentation().targetContext)
    }

    @Test
    fun nestedFormsKeepTheirPathsSeparateAndRestoreBothCallers() {
        PDDocument.load(buildNestedFormPdf()).use { document ->
            val result = PdfBoxPathGeometryCapture.capture(document)

            assertEquals(
                "A vector-only page with supported Form operators should be complete: ${result.reasons}",
                PdfBoxPathGeometryCapture.Status.COMPLETE,
                result.status
            )
            assertFalse("At least one painted path must be captured", result.paths.isEmpty())
            assertFalse("Geometry capture must never authorize reconstruction", result.reconstructionAuthorized)

            val innerPaths = result.paths.filter { it.occurrencePath.size == 2 }
            val outerPaths = result.paths.filter { it.occurrencePath.size == 1 }
            val pagePaths = result.paths.filter { it.occurrencePath.isEmpty() }

            assertEquals("The nested Form is invoked twice", 2, innerPaths.size)
            assertEquals("The outer Form is invoked twice", 2, outerPaths.size)
            assertEquals("The page caller path is painted once after its first Form call", 1, pagePaths.size)

            // First invocation: page -> Outer (+100) -> Inner (+200).
            assertPoint(firstPoint(innerPaths[0]), 301.0, 1.0)
            assertPoint(firstPoint(outerPaths[0]), 130.0, 30.0)
            assertPoint(firstPoint(pagePaths.single()), 10.0, 10.0)

            // The outer Form's path must resume after its nested Inner Form call.
            assertPoint(lastPoint(outerPaths[0]), 140.0, 40.0)
            // The page path must resume after returning from the first Outer Form.
            assertPoint(lastPoint(pagePaths.single()), 20.0, 20.0)

            // Second invocation adds a page translation of +50; occurrence identities remain distinct.
            assertPoint(firstPoint(innerPaths[1]), 351.0, 1.0)
            assertPoint(firstPoint(outerPaths[1]), 180.0, 30.0)
            assertTrue(innerPaths[0].occurrencePath != innerPaths[1].occurrencePath)
            assertTrue(outerPaths[0].occurrencePath != outerPaths[1].occurrencePath)
        }
    }

    private fun firstPoint(path: PdfPathGeometryCapture.PaintedPath): PdfPathGeometryCapture.Point {
        val move = path.segments.firstOrNull() as? PdfPathGeometryCapture.Segment.Move
            ?: error("Expected a Move segment in captured path: ${path.segments}")
        return move.to
    }

    private fun lastPoint(path: PdfPathGeometryCapture.PaintedPath): PdfPathGeometryCapture.Point {
        return when (val segment = path.segments.lastOrNull()) {
            is PdfPathGeometryCapture.Segment.Move -> segment.to
            is PdfPathGeometryCapture.Segment.Line -> segment.to
            is PdfPathGeometryCapture.Segment.Cubic -> segment.to
            else -> error("Expected a terminal point in captured path: ${path.segments}")
        }
    }

    private fun assertPoint(
        actual: PdfPathGeometryCapture.Point,
        expectedX: Double,
        expectedY: Double
    ) {
        assertTrue("X expected $expectedX but was ${actual.x}", abs(actual.x - expectedX) < 0.02)
        assertTrue("Y expected $expectedY but was ${actual.y}", abs(actual.y - expectedY) < 0.02)
    }

    private fun buildNestedFormPdf(): ByteArray {
        val pageContent = """
            10 10 m
            20 10 l
            /Outer Do
            20 20 l
            S
            q
            1 0 0 1 50 0 cm
            /Outer Do
            Q
        """.trimIndent()

        val outerContent = """
            30 30 m
            40 30 l
            /Inner Do
            40 40 l
            S
        """.trimIndent()

        val innerContent = """
            1 1 m
            5 1 l
            S
        """.trimIndent()

        val objects = listOf(
            ascii("<< /Type /Catalog /Pages 2 0 R >>"),
            ascii("<< /Type /Pages /Kids [3 0 R] /Count 1 >>"),
            ascii("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 500 500] " +
                "/Resources << /XObject << /Outer 5 0 R >> >> /Contents 4 0 R >>"),
            streamObject("<<", pageContent),
            streamObject(
                "<< /Type /XObject /Subtype /Form /FormType 1 /BBox [0 0 60 60] " +
                    "/Matrix [1 0 0 1 100 0] " +
                    "/Resources << /XObject << /Inner 6 0 R >> >>",
                outerContent
            ),
            streamObject(
                "<< /Type /XObject /Subtype /Form /FormType 1 /BBox [0 0 10 10] " +
                    "/Matrix [1 0 0 1 200 0] /Resources << >>",
                innerContent
            )
        )

        val output = ByteArrayOutputStream()
        write(output, "%PDF-1.4\n%\u00e2\u00e3\u00cf\u00d3\n")
        val offsets = ArrayList<Int>(objects.size + 1)
        offsets += 0
        objects.forEachIndexed { index, body ->
            offsets += output.size()
            write(output, "${index + 1} 0 obj\n")
            output.write(body)
            write(output, "\nendobj\n")
        }

        val xrefOffset = output.size()
        write(output, "xref\n0 ${objects.size + 1}\n")
        write(output, "0000000000 65535 f \n")
        offsets.drop(1).forEach { offset ->
            write(output, String.format(java.util.Locale.US, "%010d 00000 n \n", offset))
        }
        write(output, "trailer\n<< /Size ${objects.size + 1} /Root 1 0 R >>\n")
        write(output, "startxref\n$xrefOffset\n%%EOF\n")
        return output.toByteArray()
    }

    private fun streamObject(dictionary: String, content: String): ByteArray {
        val data = ascii(content)
        val header = ascii("$dictionary /Length ${data.size} >>\nstream\n")
        val footer = ascii("\nendstream")
        return ByteArrayOutputStream().apply {
            write(header)
            write(data)
            write(footer)
        }.toByteArray()
    }

    private fun ascii(value: String): ByteArray = value.toByteArray(StandardCharsets.ISO_8859_1)

    private fun write(output: ByteArrayOutputStream, value: String) {
        output.write(value.toByteArray(StandardCharsets.ISO_8859_1))
    }
}
