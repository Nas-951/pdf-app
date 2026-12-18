package com.example.pdfapp

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream

@RunWith(AndroidJUnit4::class)
class PdfBoxRealCorpusInstrumentedTest {

    private val appContext
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    private val testContext
        get() = InstrumentationRegistry.getInstrumentation().context

    @Before
    fun initializePdfBox() {
        PDFBoxResourceLoader.init(appContext)
    }

    private fun openCorpus(): PDDocument {
        // Les assets placés dans src/androidTest sont accessibles depuis le contexte
        // d'instrumentation, et non depuis le contexte de l'application testée.
        val bytes = testContext.assets.open("naspdfpro_validation.pdf").use { input ->
            ByteArrayOutputStream().use { output ->
                input.copyTo(output)
                output.toByteArray()
            }
        }
        return PDDocument.load(bytes)
    }

    @Test
    fun opensFourPagesAndExtractsExpectedText() {
        openCorpus().use { document ->
            assertEquals(4, document.numberOfPages)
            val text = PDFTextStripper().getText(document)
            assertTrue(text.contains("PAGE1 HELVETICA"))
            assertTrue(text.contains("PAGE1 TIMES ROMAN"))
            assertTrue(text.contains("PAGE1 COURIER"))
            assertTrue(text.contains("Bonjour PDFBox"))
            assertTrue(text.contains("PAGE2 AFTER Q RESTORED"))
            assertTrue(text.contains("PAGE3 REFERENCE TEXT"))
            assertTrue(text.contains("FORM XObject reutilisable"))
        }
    }

    @Test
    fun pageOneContainsStandardAndEmbeddedFontResources() {
        openCorpus().use { document ->
            val resources = document.getPage(0).resources
            val fonts = resources.fontNames.mapNotNull { name ->
                runCatching { resources.getFont(name) }.getOrNull()
            }
            assertTrue("Expected several font resources, found ${fonts.size}", fonts.size >= 3)
            val hasEmbeddedFont = fonts.any { font ->
                val descriptor = font.fontDescriptor
                descriptor != null && (
                    descriptor.fontFile != null ||
                    descriptor.fontFile2 != null ||
                    descriptor.fontFile3 != null
                )
            }
            assertTrue("Expected at least one embedded font on page 1", hasEmbeddedFont)
        }
    }

    @Test
    fun formXObjectIsPresentAndItsTextIsExtractedTwice() {
        openCorpus().use { document ->
            val resources = document.getPage(3).resources
            val forms = resources.xObjectNames.mapNotNull { name ->
                runCatching { resources.getXObject(name) }.getOrNull()
            }.filterIsInstance<PDFormXObject>()
            assertTrue("Expected a Form XObject on page 4", forms.isNotEmpty())

            val text = PDFTextStripper().getText(document)
            val occurrences = Regex("FORM XObject reutilisable").findAll(text).count()
            assertEquals("The reusable form should be extracted twice", 2, occurrences)
        }
    }

    @Test
    fun extractedTextPositionsAreFiniteAndNonEmpty() {
        openCorpus().use { document ->
            val positions = mutableListOf<TextPosition>()
            val stripper = object : PDFTextStripper() {
                override fun processTextPosition(text: TextPosition) {
                    positions.add(text)
                    super.processTextPosition(text)
                }
            }
            stripper.startPage = 2
            stripper.endPage = 2
            stripper.getText(document)

            assertFalse("Expected text positions on page 2", positions.isEmpty())
            positions.forEach { position ->
                assertTrue(position.x.isFinite())
                assertTrue(position.y.isFinite())
                assertTrue(position.width.isFinite())
                assertTrue(position.height.isFinite())
            }
        }
    }
}
