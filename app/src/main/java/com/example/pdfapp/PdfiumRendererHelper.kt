package com.example.pdfapp

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.shockwave.pdfium.PdfDocument
import com.shockwave.pdfium.PdfiumCore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class PdfiumRendererHelper(private val context: Context) {
    private val pdfiumCore = PdfiumCore(context)
    private var pdfDocument: PdfDocument? = null

    val pageCount: Int get() = pdfDocument?.let { pdfiumCore.getPageCount(it) } ?: 0

    suspend fun open(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        try {
            close()
            val fileDescriptor = context.contentResolver.openFileDescriptor(uri, "r")
                ?: return@withContext false
            pdfDocument = pdfiumCore.newDocument(fileDescriptor)
            true
        } catch (e: Exception) {
            false
        }
    }

    suspend fun renderTile(
        pageIndex: Int,
        bitmap: Bitmap,
        startX: Int,
        startY: Int,
        drawSizeX: Int,
        drawSizeY: Int
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            val doc = pdfDocument ?: return@withContext false
            pdfiumCore.openPage(doc, pageIndex)
            pdfiumCore.renderPageBitmap(
                doc,
                bitmap,
                pageIndex,
                startX,
                startY,
                drawSizeX,
                drawSizeY,
                true
            )
            // Pas d'appel à closePage : renderPageBitmap gère la fermeture
            true
        } catch (e: Exception) {
            false
        }
    }

    fun close() {
        try { pdfDocument?.let { pdfiumCore.closeDocument(it) } } catch (_: Exception) {}
        pdfDocument = null
    }
}
