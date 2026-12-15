package com.example.pdfapp

import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSObject
import java.util.Collections
import java.util.IdentityHashMap
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDDocumentInformation
import com.tom_roush.pdfbox.pdmodel.PDDocumentNameDictionary
import com.tom_roush.pdfbox.pdmodel.PDEmbeddedFilesNameTreeNode
import com.tom_roush.pdfbox.pdmodel.common.PDNameTreeNode
import com.tom_roush.pdfbox.pdmodel.common.filespecification.PDComplexFileSpecification
import com.tom_roush.pdfbox.pdmodel.common.filespecification.PDFileSpecification
import com.tom_roush.pdfbox.pdmodel.common.filespecification.PDEmbeddedFile
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationFileAttachment
import com.tom_roush.pdfbox.pdmodel.PDAppearanceContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDColor
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationMarkup
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceDictionary
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceStream
import java.security.MessageDigest
import kotlin.math.max
import kotlin.math.min

/** Converts normalized, top-left-origin strokes from PDFView into persistent PDF Ink annotations. */
object PdfInkAnnotationWriter {
    private const val DEFAULT_STROKE_WIDTH_PT = 2.4f
    private const val BOUNDS_PADDING_PT = 2.0f

    fun addInkStrokes(document: PDDocument, strokes: List<NormalizedInkStroke>): Int {
        if (strokes.isEmpty()) return 0
        var created = 0

        strokes.groupBy { it.pageIndex }.toSortedMap().forEach { (pageIndex, pageStrokes) ->
            require(pageIndex in 0 until document.numberOfPages) {
                "Le dessin référence une page PDF invalide (${pageIndex + 1})."
            }
            val page = document.getPage(pageIndex)
            require(page.rotation % 360 == 0) {
                "La page ${pageIndex + 1} est tournée. L'enregistrement du dessin est suspendu pour éviter un décalage."
            }
            val crop = page.cropBox
            val pageWidth = crop.width
            val pageHeight = crop.height
            require(pageWidth > 0f && pageHeight > 0f) { "Dimensions PDF invalides sur la page ${pageIndex + 1}." }

            pageStrokes.forEach { stroke ->
                val validPoints = stroke.points.filter { (x, y) ->
                    x.isFinite() && y.isFinite() && x in 0f..1f && y in 0f..1f
                }
                if (validPoints.isEmpty()) return@forEach

                // PDFView coordinates start at the top-left; PDF user space starts at bottom-left.
                val pdfPoints = validPoints.map { (normalizedX, normalizedY) ->
                    val x = crop.lowerLeftX + normalizedX * pageWidth
                    val y = crop.upperRightY - normalizedY * pageHeight
                    x to y
                }

                val minX = pdfPoints.minOf { it.first }
                val maxX = pdfPoints.maxOf { it.first }
                val minY = pdfPoints.minOf { it.second }
                val maxY = pdfPoints.maxOf { it.second }
                val strokeWidthPt = if (stroke.widthFraction > 0f && stroke.widthFraction.isFinite()) {
                    (stroke.widthFraction * pageWidth).coerceIn(0.5f, 36f)
                } else DEFAULT_STROKE_WIDTH_PT
                val airbrushRadiusPt = if (stroke.toolType == "AIRBRUSH" && stroke.airbrushSizeFraction.isFinite()) {
                    (stroke.airbrushSizeFraction * pageWidth / 2f).coerceIn(1f, pageWidth * 0.1f)
                } else 0f
                val pad = max(BOUNDS_PADDING_PT, max(strokeWidthPt, airbrushRadiusPt * 1.05f))
                val rectLeft = max(crop.lowerLeftX, minX - pad)
                val rectBottom = max(crop.lowerLeftY, minY - pad)
                val rectRight = min(crop.upperRightX, maxX + pad)
                val rectTop = min(crop.upperRightY, maxY + pad)
                val rectWidth = (rectRight - rectLeft).coerceAtLeast(0.5f)
                val rectHeight = (rectTop - rectBottom).coerceAtLeast(0.5f)

                val annotation = PDAnnotationMarkup()
                annotation.cosObject.setName(COSName.SUBTYPE, "Ink")
                annotation.rectangle = PDRectangle(rectLeft, rectBottom, rectWidth, rectHeight)
                val red = android.graphics.Color.red(stroke.color) / 255f
                val green = android.graphics.Color.green(stroke.color) / 255f
                val blue = android.graphics.Color.blue(stroke.color) / 255f
                annotation.color = PDColor(floatArrayOf(red, green, blue), PDDeviceRGB.INSTANCE)
                annotation.constantOpacity = 1f
                annotation.contents = if (stroke.toolType == "AIRBRUSH") "Dessin Nas PDF - Aérographe" else "Dessin Nas PDF"
                // Marqueur propriétaire explicite : ne jamais confondre nos traits avec
                // les annotations Ink créées par une autre application.
                annotation.cosObject.setString(COSName.getPDFName("NasOwner"), "NAS_PDF_PRO")
                annotation.cosObject.setString(COSName.getPDFName("NasId"), java.util.UUID.randomUUID().toString())
                if (stroke.toolType == "AIRBRUSH") {
                    annotation.cosObject.setName(COSName.getPDFName("NasTool"), "AIRBRUSH")
                    annotation.cosObject.setFloat(COSName.getPDFName("NasAirbrushSize"), stroke.airbrushSizeFraction)
                    annotation.cosObject.setFloat(COSName.getPDFName("NasAirbrushIntensity"), stroke.airbrushIntensity.coerceIn(0.1f, 1f))
                }
                annotation.setInkList(arrayOf(
                    pdfPoints.flatMap { (x, y) -> listOf(x, y) }.toFloatArray()
                ))

                // Explicit normal appearance: some PDF viewers do not synthesize Ink appearances.
                val appearanceStream = PDAppearanceStream(document)
                appearanceStream.bBox = PDRectangle(rectWidth, rectHeight)
                val appearance = PDAppearanceDictionary()
                appearance.setNormalAppearance(appearanceStream)
                annotation.setAppearance(appearance)

                PDAppearanceContentStream(appearanceStream).use { content ->
                    if (stroke.toolType == "AIRBRUSH") {
                        // Match the live three-layer paint-gun spray: continuous paths, soft edge, dense centre.
                        val intensity = stroke.airbrushIntensity.coerceIn(0.1f, 1f)
                        val diameter = (airbrushRadiusPt * 2f).coerceAtLeast(1f)
                        fun softenedChannel(channel: Int, whiteMix: Float): Float =
                            (channel * (1f - whiteMix.coerceIn(0f, 1f)) + 255f * whiteMix.coerceIn(0f, 1f)) / 255f
                        fun drawSprayLayer(width: Float, whiteMix: Float) {
                            content.setStrokingColor(floatArrayOf(
                                softenedChannel(android.graphics.Color.red(stroke.color), whiteMix),
                                softenedChannel(android.graphics.Color.green(stroke.color), whiteMix),
                                softenedChannel(android.graphics.Color.blue(stroke.color), whiteMix)
                            ))
                            content.setLineWidth(width.coerceAtLeast(0.5f))
                            content.setLineCapStyle(1)
                            content.setLineJoinStyle(1)
                            pdfPoints.forEachIndexed { index, (x, y) ->
                                val localX = x - rectLeft
                                val localY = y - rectBottom
                                if (index == 0) content.moveTo(localX, localY)
                                else content.lineTo(localX, localY)
                            }
                            if (pdfPoints.size == 1) {
                                content.lineTo(pdfPoints.first().first - rectLeft + 0.02f, pdfPoints.first().second - rectBottom + 0.02f)
                            }
                            content.stroke()
                        }
                        drawSprayLayer(diameter, 0.78f - intensity * 0.12f)
                        drawSprayLayer(diameter * 0.70f, 0.48f - intensity * 0.18f)
                        drawSprayLayer(diameter * 0.38f, 0.18f - intensity * 0.12f)
                    } else {
                        content.setStrokingColor(floatArrayOf(red, green, blue))
                        content.setLineWidth(strokeWidthPt)
                        content.setLineCapStyle(1)
                        content.setLineJoinStyle(1)
                        pdfPoints.forEachIndexed { index, (x, y) ->
                            val localX = x - rectLeft
                            val localY = y - rectBottom
                            if (index == 0) content.moveTo(localX, localY)
                            else content.lineTo(localX, localY)
                        }
                        if (pdfPoints.size == 1) {
                            val (x, y) = pdfPoints.first()
                            content.moveTo(x - rectLeft, y - rectBottom)
                            content.lineTo(x - rectLeft + 0.1f, y - rectBottom + 0.1f)
                        }
                        content.stroke()
                    }
                }

                page.annotations.add(annotation)
                created++
            }
        }

        check(created > 0) { "Aucun tracé valide n'a pu être converti en annotation PDF." }
        return created
    }

    /**
     * Inventory stable, user-visible annotation fields page by page.
     * This is intentionally a limited fingerprint, not a byte-for-byte identity check:
     * subtype, contents and rectangle are compared as a multiset on each page.
     */
    fun annotationInventory(document: PDDocument): List<Map<String, Int>> {
        return (0 until document.numberOfPages).map { pageIndex ->
            val pageInventory = mutableMapOf<String, Int>()
            for (annotation in document.getPage(pageIndex).annotations) {
                val rectangle = annotation.rectangle
                val rectangleKey = if (rectangle == null) {
                    "no-rect"
                } else {
                    listOf(
                        rectangle.lowerLeftX,
                        rectangle.lowerLeftY,
                        rectangle.upperRightX,
                        rectangle.upperRightY
                    ).joinToString(",") { String.format(java.util.Locale.US, "%.3f", it) }
                }
                val subtype = annotation.subtype ?: ""
                val contents = annotation.contents ?: ""
                // Record whether a normal appearance exists. A PDF viewer may rely on
                // /AP /N instead of synthesizing the annotation from its other fields.
                val appearance = annotation.cosObject.getDictionaryObject(COSName.AP) as? COSDictionary
                val normalAppearance = appearance?.getDictionaryObject(COSName.N)
                val hasNormalAppearance = normalAppearance is COSStream || normalAppearance is COSDictionary
                val signature = "$subtype#${contents.length}:$contents#$rectangleKey#normalAppearance=$hasNormalAppearance"
                pageInventory[signature] = (pageInventory[signature] ?: 0) + 1
            }
            pageInventory.toSortedMap()
        }
    }

    /**
     * Inventory of annotations not owned by NAS PDF PRO. This lets replacement
     * validate foreign annotations by page, subtype, contents, rectangle and
     * normal-appearance presence, rather than relying on a global count only.
     */
    fun foreignAnnotationInventory(document: PDDocument): List<Map<String, Int>> {
        return (0 until document.numberOfPages).map { pageIndex ->
            val pageInventory = mutableMapOf<String, Int>()
            for (annotation in document.getPage(pageIndex).annotations) {
                if (isNasOwnedInkAnnotation(annotation)) continue
                val rectangle = annotation.rectangle
                val rectangleKey = if (rectangle == null) "no-rect" else listOf(
                    rectangle.lowerLeftX, rectangle.lowerLeftY,
                    rectangle.upperRightX, rectangle.upperRightY
                ).joinToString(",") { String.format(java.util.Locale.US, "%.3f", it) }
                val subtype = annotation.subtype ?: ""
                val contents = annotation.contents ?: ""
                val appearance = annotation.cosObject.getDictionaryObject(COSName.AP) as? COSDictionary
                val normalAppearance = appearance?.getDictionaryObject(COSName.N)
                val hasNormalAppearance = normalAppearance is COSStream || normalAppearance is COSDictionary
                val signature = "$subtype#${contents.length}:$contents#$rectangleKey#normalAppearance=$hasNormalAppearance"
                pageInventory[signature] = (pageInventory[signature] ?: 0) + 1
            }
            pageInventory.toSortedMap()
        }
    }

    private fun isNasOwnedInkAnnotation(annotation: com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotation): Boolean {
        if (annotation.cosObject.getNameAsString(COSName.SUBTYPE) != "Ink") return false
        val owner = annotation.cosObject.getString(COSName.getPDFName("NasOwner"))
        val contents = annotation.contents ?: ""
        return owner == "NAS_PDF_PRO" || contents == "Dessin Nas PDF" ||
            contents == "Dessin Nas PDF - Aérographe"
    }

    /** Requires the same annotation fingerprints, with the same multiplicity, on every page. */
    fun checkAnnotationInventoryMatches(expected: List<Map<String, Int>>, actual: List<Map<String, Int>>) {
        check(expected == actual) {
            "Les annotations du PDF ne correspondent plus à celles vérifiées avant l'enregistrement."
        }
    }

    /**
     * Limited semantic inventory of AcroForm fields. It compares field names, types,
     * values and common field flags without changing the form or regenerating appearances.
     * Signature fields are also represented here; editing them remains blocked separately.
     */
    fun formFieldInventory(document: PDDocument): List<String> {
        val acroForm = document.documentCatalog.getAcroForm(null) ?: return listOf("acroForm=absent")
        val entries = mutableListOf<String>()
        entries += "acroForm=present"
        entries += "needAppearances=${acroForm.needAppearances}"
        entries += "signaturesExist=${acroForm.isSignaturesExist()}"
        entries += "appendOnly=${acroForm.isAppendOnly()}"
        entries += "defaultAppearance=${acroForm.defaultAppearance ?: ""}"
        entries += "quadding=${acroForm.q}"
        entries += "hasXFA=${acroForm.hasXFA()}"
        entries += "xfaIsDynamic=${acroForm.xfaIsDynamic()}"
        for (field in acroForm.fieldTree) {
            val name = field.fullyQualifiedName ?: ""
            val type = field.fieldType ?: ""
            val value = field.valueAsString ?: ""
            val alternateName = field.alternateFieldName ?: ""
            val mappingName = field.mappingName ?: ""
            val flags = field.fieldFlags
            entries += buildString {
                append("field#")
                append(name.length).append(':').append(name)
                append("#type=").append(type)
                append("#value=").append(value.length).append(':').append(value)
                append("#alternate=").append(alternateName.length).append(':').append(alternateName)
                append("#mapping=").append(mappingName.length).append(':').append(mappingName)
                append("#flags=").append(flags)
            }
        }
        return entries.sorted()
    }

    fun checkFormFieldInventoryMatches(expected: List<String>, actual: List<String>) {
        check(expected == actual) {
            "Les champs du formulaire PDF ne correspondent plus à ceux vérifiés avant l'enregistrement."
        }
    }

    /**
     * Fingerprints AcroForm resources/XFA, widget visuals, and interactive behavior.
     * This includes calculation order, document/page/field/widget actions, and JavaScript
     * name-tree entries. Action dictionaries and script streams are recursively fingerprinted.
     */
    fun formAppearanceInventory(document: PDDocument): List<String> {
        val entries = mutableListOf<String>()
        val catalog = document.documentCatalog.cosObject
        // Preserve document navigation: outlines/bookmarks, explicit and named
        // destinations, and page-label definitions must survive a full PDF rewrite.
        for (key in listOf(
            "OpenAction", "AA", "Outlines", "Dests", "PageLabels",
            // Tagged-PDF structure, document language, viewing preferences and layers.
            "StructTreeRoot", "MarkInfo", "Lang", "ViewerPreferences",
            "PageMode", "PageLayout", "Threads", "OCProperties",
            // Additional catalog-level structures that may affect document behavior.
            "Perms", "Requirements", "Collection"
        )) {
            entries += "catalog/$key=${cosFingerprint(catalog.getDictionaryObject(COSName.getPDFName(key)))}"
        }
        val namesDictionary = catalog.getDictionaryObject(COSName.getPDFName("Names")) as? COSDictionary
        val javascriptTree = namesDictionary?.getDictionaryObject(COSName.getPDFName("JavaScript"))
        val destinationsTree = namesDictionary?.getDictionaryObject(COSName.getPDFName("Dests"))
        entries += "catalog/Names/JavaScript=${cosFingerprint(javascriptTree)}"
        entries += "catalog/Names/Dests=${cosFingerprint(destinationsTree)}"

        val acroForm = document.documentCatalog.getAcroForm(null)
        if (acroForm == null) {
            entries += "acroFormAppearance=absent"
        } else {
            entries += "acroFormAppearance=present"
            val formDictionary = acroForm.cosObject
            for (key in listOf("DR", "DA", "XFA", "CO")) {
                val value = formDictionary.getDictionaryObject(COSName.getPDFName(key))
                entries += "acroForm/$key=${cosFingerprint(value)}"
            }
            for (field in acroForm.fieldTree) {
                val fieldDictionary = field.cosObject
                val fieldName = field.fullyQualifiedName ?: ""
                for (key in listOf("A", "AA")) {
                    entries += "field#${fieldName.length}:$fieldName/$key=${cosFingerprint(fieldDictionary.getDictionaryObject(COSName.getPDFName(key)))}"
                }
            }
        }

        for (pageIndex in 0 until document.numberOfPages) {
            val page = document.getPage(pageIndex)
            // Preserve page-level structure, presentation geometry, transitions and layers.
            for (key in listOf(
                "AA", "StructParents", "Tabs", "UserUnit", "BleedBox", "TrimBox",
                "ArtBox", "Group", "PieceInfo", "Dur", "Trans"
            )) {
                entries += "page=${pageIndex + 1}/$key=${cosFingerprint(page.cosObject.getDictionaryObject(COSName.getPDFName(key)))}"
            }
            // Page content and effective resources are essential to the visible document.
            // /Resources may be inherited from a parent /Pages node, so use PDFBox's
            // resolved page.resources rather than looking only at the page dictionary.
            entries += "page=${pageIndex + 1}/Contents=${cosFingerprint(page.cosObject.getDictionaryObject(COSName.getPDFName("Contents")))}"
            entries += "page=${pageIndex + 1}/EffectiveResources=${cosFingerprint(page.resources?.cosObject)}"
            fun rectangleFingerprint(rectangle: PDRectangle?): String {
                if (rectangle == null) return "absent"
                return listOf(
                    rectangle.lowerLeftX, rectangle.lowerLeftY,
                    rectangle.upperRightX, rectangle.upperRightY
                ).joinToString(",") { String.format(java.util.Locale.US, "%.4f", it) }
            }
            // These properties can be inherited; compare their effective values after
            // reopening, not just optional entries physically stored on the page.
            entries += "page=${pageIndex + 1}/EffectiveMediaBox=${rectangleFingerprint(page.mediaBox)}"
            entries += "page=${pageIndex + 1}/EffectiveCropBox=${rectangleFingerprint(page.cropBox)}"
            entries += "page=${pageIndex + 1}/EffectiveRotation=${page.rotation}"
            for ((annotationIndex, annotation) in page.annotations.withIndex()) {
                val dictionary = annotation.cosObject
                // /A and /AA may carry JavaScript or other actions on any annotation,
                // not only widgets, so inventory them before the widget-only visual data.
                for (key in listOf(
                    "A", "AA", "Dest", "QuadPoints", "InkList", "C", "CA", "M",
                    "T", "NM", "F", "BS", "Border", "StructParent", "OC",
                    "Popup", "IRT", "RT"
                )) {
                    entries += "page=${pageIndex + 1}#annotation=$annotationIndex/$key=${cosFingerprint(dictionary.getDictionaryObject(COSName.getPDFName(key)))}"
                }
                if (annotation.subtype != "Widget") continue
                val parts = mutableListOf<String>()
                for (key in listOf("AP", "AS", "Rect", "MK", "BS", "Border", "DA", "DR", "F")) {
                    val value = dictionary.getDictionaryObject(COSName.getPDFName(key))
                    parts += "$key=${cosFingerprint(value)}"
                }
                // DA/DR and several field attributes may be inherited from parent fields.
                var parent = dictionary.getDictionaryObject(COSName.getPDFName("Parent")) as? COSDictionary
                var parentDepth = 0
                while (parent != null && parentDepth < 16) {
                    val parentDictionary = parent
                    val inherited = listOf("DA", "DR", "Q", "FT", "Ff", "V", "Opt", "MaxLen", "TI")
                        .joinToString(";") { key ->
                            "$key=${cosFingerprint(parentDictionary.getDictionaryObject(COSName.getPDFName(key)))}"
                        }
                    parts += "parent$parentDepth={$inherited}"
                    parent = parentDictionary.getDictionaryObject(COSName.getPDFName("Parent")) as? COSDictionary
                    parentDepth++
                }
                check(parent == null) { "Arbre de champs PDF trop profond ou cyclique pour le widget de la page ${pageIndex + 1}." }
                entries += "widget#page=${pageIndex + 1}#annotation=$annotationIndex#${parts.joinToString("#")}"
            }
        }
        return entries.sorted()
    }

    fun checkFormAppearanceInventoryMatches(expected: List<String>, actual: List<String>) {
        check(expected == actual) {
            "Les apparences ou ressources des champs de formulaire PDF ont changé pendant l'enregistrement."
        }
    }

    /** Stable recursive representation for the COS structures used by form appearances. */
    private fun cosFingerprint(value: COSBase?): String {
        if (value == null) return "absent"
        val visited = Collections.newSetFromMap(IdentityHashMap<COSBase, Boolean>())
        return cosFingerprint(value, visited, 0)
    }

    private fun cosFingerprint(
        original: COSBase,
        visited: MutableSet<COSBase>,
        depth: Int
    ): String {
        check(depth <= 48) { "Structure PDF trop profonde pendant le contrôle des formulaires." }
        val value = if (original is COSObject) original.`object` ?: return "null-object"
                    else original
        if (!visited.add(value)) return "cycle"
        try {
            return when (value) {
                is COSStream -> {
                    val digest = MessageDigest.getInstance("SHA-256")
                    value.createInputStream().use { input ->
                        val buffer = ByteArray(8192)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            if (count > 0) digest.update(buffer, 0, count)
                        }
                    }
                    val streamHash = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
                    val dictionary = value.entrySet()
                        .filterNot { it.key.name == "Length" }
                        .sortedBy { it.key.name }
                        .joinToString(";") {
                            "${it.key.name}=${cosFingerprint(it.value, visited, depth + 1)}"
                        }
                    "stream#$streamHash#dict{$dictionary}"
                }
                is COSDictionary -> {
                    val body = value.entrySet().sortedBy { it.key.name }.joinToString(";") {
                        "${it.key.name}=${cosFingerprint(it.value, visited, depth + 1)}"
                    }
                    "dict{$body}"
                }
                is COSArray -> {
                    val body = (0 until value.size()).joinToString(",") {
                        cosFingerprint(value.get(it), visited, depth + 1)
                    }
                    "array[$body]"
                }
                else -> value.toString()
            }
        } finally {
            visited.remove(value)
        }
    }

    /**
     * Inventory of embedded files in the document name tree, file-attachment annotations,
     * and associated-file arrays (/AF) on the catalog, pages and annotations. Payloads are
     * streamed through SHA-256 without loading whole attachments into memory.
     */
    fun embeddedFileInventory(document: PDDocument): List<String> {
        val entries = mutableListOf<String>()
        val names = PDDocumentNameDictionary(document.documentCatalog).embeddedFiles
        if (names == null) {
            entries += "embeddedFilesNameTree=absent"
        } else {
            entries += "embeddedFilesNameTree=present"
            collectEmbeddedFileTree(names, "nameTree", entries)
        }

        // Associated files (/AF) may be attached to the catalog, pages or annotations
        // without appearing in the EmbeddedFiles name tree or as FileAttachment annotations.
        collectAssociatedFiles(document.documentCatalog.cosObject, "catalog/AF", entries)

        for (pageIndex in 0 until document.numberOfPages) {
            val page = document.getPage(pageIndex)
            collectAssociatedFiles(page.cosObject, "page=${pageIndex + 1}/AF", entries)
            for ((annotationIndex, annotation) in page.annotations.withIndex()) {
                collectAssociatedFiles(
                    annotation.cosObject,
                    "page=${pageIndex + 1}#annotation=$annotationIndex/AF",
                    entries
                )
                if (annotation is PDAnnotationFileAttachment) {
                    val fileSpec = annotation.file
                    if (fileSpec == null) {
                        error("La spécification du fichier joint de la page ${pageIndex + 1} est illisible.")
                    } else {
                        entries += fileSpecificationFingerprint(
                            "page=${pageIndex + 1}#annotation=$annotationIndex",
                            fileSpec
                        )
                    }
                }
            }
        }
        return entries.sorted()
    }

    private fun collectEmbeddedFileTree(
        node: PDNameTreeNode<PDComplexFileSpecification>,
        path: String,
        output: MutableList<String>
    ) {
        val values = node.names
        if (values != null) {
            for ((treeName, fileSpec) in values) {
                output += fileSpecificationFingerprint("$path#$treeName", fileSpec)
            }
        }
        val kids = node.kids
        if (kids != null) {
            kids.forEachIndexed { index, child ->
                collectEmbeddedFileTree(child, "$path/kid$index", output)
            }
        }
    }

    private fun collectAssociatedFiles(
        dictionary: COSDictionary,
        location: String,
        output: MutableList<String>
    ) {
        val afKey = COSName.getPDFName("AF")
        val rawAssociated = dictionary.getDictionaryObject(afKey) ?: return
        val associated = rawAssociated as? COSArray
            ?: error("L'entrée /AF de $location n'est pas un tableau PDF valide.")
        output += "$location#count=${associated.size()}"
        for (index in 0 until associated.size()) {
            val base = associated.getObject(index)
                ?: error("Entrée /AF vide ou illisible à $location#$index.")
            // Do not swallow parser/IO errors: an incomplete inventory must stop the save.
            val fileSpec = PDFileSpecification.createFS(base)
                ?: error("Spécification de fichier /AF non interprétable à $location#$index.")
            output += fileSpecificationFingerprint("$location#$index", fileSpec)
        }
    }

    private fun fileSpecificationFingerprint(
        location: String,
        fileSpec: PDFileSpecification
    ): String {
        val complexFileSpec = fileSpec as? PDComplexFileSpecification
        val fileName = complexFileSpec?.filename ?: fileSpec.file ?: ""
        val description = complexFileSpec?.fileDescription ?: ""
        val embeddedFile = complexFileSpec?.let {
            it.embeddedFile
                ?: it.embeddedFileUnicode
                ?: it.embeddedFileDos
                ?: it.embeddedFileMac
                ?: it.embeddedFileUnix
        }
        val embeddedFingerprint = if (embeddedFile == null) {
            "embedded=absent"
        } else {
            val payloadDigest = MessageDigest.getInstance("SHA-256")
            embeddedFile.createInputStream().use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (count > 0) payloadDigest.update(buffer, 0, count)
                }
            }
            val payloadHash = payloadDigest.digest().joinToString("") {
                "%02x".format(it.toInt() and 0xff)
            }
            "embedded=present#size=${embeddedFile.size}#mime=${embeddedFile.subtype ?: ""}" +
                "#checksum=${embeddedFile.checkSum ?: ""}#payloadSha256=$payloadHash"
        }
        return "$location#name=${fileName.length}:$fileName#description=${description.length}:$description#$embeddedFingerprint"
    }

    fun checkEmbeddedFileInventoryMatches(expected: List<String>, actual: List<String>) {
        check(expected == actual) {
            "Les pièces jointes intégrées au PDF ne correspondent plus à celles vérifiées avant l'enregistrement."
        }
    }

    /**
     * Limited inventory of the classic document information dictionary and raw XMP packet.
     * XMP is hashed as bytes so namespaces, properties and packet content are all covered.
     */
    fun documentMetadataInventory(document: PDDocument): List<String> {
        val entries = mutableListOf<String>()
        // Read /Info directly from the trailer. PDDocument.getDocumentInformation()
        // creates an empty /Info dictionary when absent, which would mutate the source.
        val infoDictionary = document.document.trailer.getDictionaryObject(COSName.INFO) as? COSDictionary
        if (infoDictionary == null) {
            entries += "infoDictionary=absent"
        } else {
            val info = PDDocumentInformation(infoDictionary)
            entries += "infoDictionary=present"
            entries += "infoTitle=${info.title ?: ""}"
            entries += "infoAuthor=${info.author ?: ""}"
            entries += "infoSubject=${info.subject ?: ""}"
            entries += "infoKeywords=${info.keywords ?: ""}"
            entries += "infoCreator=${info.creator ?: ""}"
            entries += "infoProducer=${info.producer ?: ""}"
            entries += "infoCreationDate=${info.creationDate?.timeInMillis ?: "null"}"
            entries += "infoModificationDate=${info.modificationDate?.timeInMillis ?: "null"}"
            entries += "infoTrapped=${info.trapped ?: ""}"
            for (key in info.metadataKeys.sorted()) {
                val value = info.getCustomMetadataValue(key) ?: ""
                entries += "infoEntry#${key.length}:$key#${value.length}:$value"
            }
        }

        val xmp = document.documentCatalog.metadata
        if (xmp == null) {
            entries += "xmp=absent"
        } else {
            val digest = MessageDigest.getInstance("SHA-256")
            xmp.exportXMPMetadata().use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (count > 0) digest.update(buffer, 0, count)
                }
            }
            entries += "xmp=present#sha256=" + digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
        }
        return entries.sorted()
    }

    fun checkDocumentMetadataInventoryMatches(expected: List<String>, actual: List<String>) {
        check(expected == actual) {
            "Les métadonnées du PDF ne correspondent plus à celles vérifiées avant l'enregistrement."
        }
    }

    /** Counts every page annotation, not only Ink, to detect loss of pre-existing comments, stamps, highlights, etc. */
    fun countAllAnnotations(document: PDDocument): Int {
        var count = 0
        for (pageIndex in 0 until document.numberOfPages) {
            count += document.getPage(pageIndex).annotations.size
        }
        return count
    }

    fun countInkAnnotations(document: PDDocument): Int {
        var count = 0
        for (pageIndex in 0 until document.numberOfPages) {
            for (annotation in document.getPage(pageIndex).annotations) {
                if (annotation.cosObject.getNameAsString(COSName.SUBTYPE) == "Ink") count++
            }
        }
        return count
    }

    /** Compte les annotations Ink possédant une apparence normale PDF (/AP /N),
     * qu'elle soit un flux direct ou un dictionnaire d'états d'apparence.
     */
    fun countInkAnnotationsWithAppearance(document: PDDocument): Int {
        var count = 0
        for (pageIndex in 0 until document.numberOfPages) {
            for (annotation in document.getPage(pageIndex).annotations) {
                if (annotation.cosObject.getNameAsString(COSName.SUBTYPE) != "Ink") continue
                val appearance = annotation.cosObject.getDictionaryObject(COSName.AP) as? COSDictionary
                    ?: continue
                val normalAppearance = appearance.getDictionaryObject(COSName.N)
                if (normalAppearance is COSStream || normalAppearance is COSDictionary) count++
            }
        }
        return count
    }
}
