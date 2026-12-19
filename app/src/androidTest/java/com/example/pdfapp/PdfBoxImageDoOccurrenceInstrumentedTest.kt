package com.example.pdfapp

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.pdfapp.audit.PdfBoxImageDoOccurrenceAudit
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.util.Matrix
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import kotlin.math.abs

/** Focused Android/PDFBox integration tests for locating native image Do occurrences. */
@RunWith(AndroidJUnit4::class)
class PdfBoxImageDoOccurrenceInstrumentedTest {

    @Before
    fun initializePdfBox() {
        PDFBoxResourceLoader.init(InstrumentationRegistry.getInstrumentation().targetContext)
    }

    private fun createTestImage(document: PDDocument): PDImageXObject {
        val bitmap = Bitmap.createBitmap(3, 2, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.MAGENTA)
        val png = ByteArrayOutputStream().use { output ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
            output.toByteArray()
        }
        bitmap.recycle()
        return PDImageXObject.createFromByteArray(document, png, "occurrence-test")
    }

    @Test
    fun findsEachDirectImageDoAndKeepsItsEffectiveMatrix() {
        PDDocument().use { document ->
            val page = PDPage()
            document.addPage(page)
            val image = createTestImage(document)

            PDPageContentStream(document, page).use { content ->
                content.drawImage(image, 10f, 20f, 30f, 40f)
                content.saveGraphicsState()
                // Compose translation then scale. The PDFBox Android Matrix API
                // exposes these two factories; getScaleTranslateInstance is absent.
                content.transform(Matrix.getTranslateInstance(100f, 200f))
                content.transform(Matrix.getScaleInstance(2f, 3f))
                content.drawImage(image, 5f, 7f, 8f, 9f)
                content.restoreGraphicsState()
                content.drawImage(image, 1f, 2f, 4f, 5f)
            }

            val result = PdfBoxImageDoOccurrenceAudit.audit(document)
            assertEquals("Image occurrence audit incomplete: ${result.reasons}",
                PdfBoxImageDoOccurrenceAudit.Status.COMPLETE, result.status)
            assertEquals(1, result.pagesScanned)
            assertEquals(1, result.streamsScanned)
            assertEquals(3, result.occurrences.size)
            assertEquals(1, result.occurrences.map { it.imageId }.distinct().size)
            assertTrue(result.occurrences.all { it.pixelWidth == 3 && it.pixelHeight == 2 })

            val first = result.occurrences[0].matrix
            assertTrue(abs(first.a - 30.0) < 0.001)
            assertTrue(abs(first.d - 40.0) < 0.001)
            assertTrue(abs(first.e - 10.0) < 0.001)
            assertTrue(abs(first.f - 20.0) < 0.001)

            val second = result.occurrences[1].matrix
            assertTrue(abs(second.a - 16.0) < 0.001)
            assertTrue(abs(second.d - 27.0) < 0.001)
            assertTrue(abs(second.e - 110.0) < 0.001)
            assertTrue(abs(second.f - 221.0) < 0.001)

            val third = result.occurrences[2].matrix
            assertTrue(abs(third.a - 4.0) < 0.001)
            assertTrue(abs(third.d - 5.0) < 0.001)
            assertTrue(abs(third.e - 1.0) < 0.001)
            assertTrue(abs(third.f - 2.0) < 0.001)
        }
    }
}
