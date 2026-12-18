
package com.example.pdfapp

import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.apache.pdfbox.android.PDFBoxResourceLoader
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject
import org.apache.pdfbox.text.PDFTextStripper
import org.apache.pdfbox.text.TextPosition
import java.io.IOException

@RunWith(AndroidJUnit4::class)
class PdfBoxRealCorpusInstrumentedTest {

    @Before
    fun setUp() {
        PDFBoxResourceLoader.init(
            InstrumentationRegistry.getInstrumentation().targetContext
        )
    }

    private fun openCorpus(): PDDocument {
        // Les assets androidTest doivent être lus avec le contexte
        // de l'application de test, et non targetContext.
        val testContext =
            InstrumentationRegistry.getInstrumentation().context

        val bytes = testContext.assets
            .open("naspdfpro_validation.pdf")
            .use { it.readBytes() }

        return PDDocument.load(bytes)
    }

    @Test
    fun opensFourPagesAndExtractsExpectedText() {
        openCorpus().use { document ->
            assertEquals(4, document.numberOfPages)

            val stripper = PDFTextStripper()
            val extractedText = stripper.getText(document)

            val expectedTexts = listOf(
                "PAGE1 HELVETICA",
                "PAGE1 TIMES ROMAN",
                "PAGE1 COURIER",
                "Bonjour PDFBox",
                "PAGE2 AFTER Q RESTORED",
                "PAGE3 REFERENCE TEXT",
                "FORM XObject reutilisable"
            )

            for (expected in expectedTexts) {
                assertTrue(
                    "Texte absent du PDF : $expected",
                    extractedText.contains(expected)
                )
            }
        }
    }

    @Test
    fun pageOneContainsStandardAndEmbeddedFontResources() {
        openCorpus().use { document ->
            val page = document.getPage(0)
            val resources = page.resources

            assertNotNull(resources)

            val fontNames = resources.fontNames
            assertTrue(
                "La page 1 ne contient pas au moins trois polices",
                fontNames.count() >= 3
            )

            var hasEmbeddedFont = false

            for (fontName in fontNames) {
                val font = resources.getFont(fontName)
                val descriptor = font.fontDescriptor

                if (descriptor != null) {
                    if (
                        descriptor.fontFile != null ||
                        descriptor.fontFile2 != null ||
                        descriptor.fontFile3 != null
                    ) {
                        hasEmbeddedFont = true
                    }
                }
            }

            assertTrue(
                "Aucune police intégrée détectée sur la page 1",
                hasEmbeddedFont
            )
        }
    }

    @Test
    fun formXObjectIsPresentAndItsTextIsExtractedTwice() {
        openCorpus().use { document ->
            val page = document.getPage(3)
            val resources = page.resources

            assertNotNull(resources)

            var formCount = 0

            for (name in resources.xObjectNames) {
                val xObject = resources.getXObject(name)

                if (xObject is PDFormXObject) {
                    formCount++
                }
            }

            assertTrue(
                "Aucun Form XObject trouvé sur la page 4",
                formCount >= 1
            )

            val stripper = PDFTextStripper()
            val extractedText = stripper.getText(document)

            val occurrences = extractedText
                .split("FORM XObject reutilisable")
                .size - 1

            assertEquals(
                "Le texte du Form XObject doit être extrait deux fois",
                2,
                occurrences
            )
        }
    }

    @Test
    fun extractedTextPositionsAreFiniteAndNonEmpty() {
        openCorpus().use { document ->

            val positions = mutableListOf<TextPosition>()

            val stripper = object : PDFTextStripper() {
                override fun processTextPosition(
                    text: TextPosition
                ) {
                    positions.add(text)
                    super.processTextPosition(text)
                }
            }

            stripper.startPage = 2
            stripper.endPage = 2

            stripper.getText(document)

            assertTrue(
                "Aucune position de texte extraite sur la page 2",
                positions.isNotEmpty()
            )

            for (position in positions) {
                assertTrue(
                    "Coordonnée X non finie",
                    position.x.isFinite()
                )

                assertTrue(
                    "Coordonnée Y non finie",
                    position.y.isFinite()
                )

                assertTrue(
                    "Largeur non finie",
                    position.width.isFinite()
                )

                assertTrue(
                    "Hauteur non finie",
                    position.height.isFinite()
                )
            }
        }
    }
}
