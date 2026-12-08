package com.example.pdfapp

import android.content.Context
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class PdfRendererHelper(private val context: Context) {
    private var renderer: PdfRenderer? = null
    private var pfd: ParcelFileDescriptor? = null

    val pageCount: Int get() = renderer?.pageCount ?: 0

    suspend fun open(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        try {
            close()
            pfd = context.contentResolver.openFileDescriptor(uri, "r")
                ?: return@withContext false
            renderer = PdfRenderer(pfd!!)
            true
        } catch (e: Exception) {
            false
        }
    }

    suspend fun renderPage(index: Int, targetWidth: Int): Bitmap? =
        withContext(Dispatchers.IO) {
            try {
                val r = renderer ?: return@withContext null
                if (index < 0 || index >= r.pageCount) return@withContext null
                val page = r.openPage(index)
                val ratio = page.height.toFloat() / page.width.toFloat()
                
                // Création du bitmap avec protection contre l'OutOfMemory
                val bitmap = try {
                    Bitmap.createBitmap(
                        targetWidth,
                        (targetWidth * ratio).toInt(),
                        Bitmap.Config.ARGB_8888
                    )
                } catch (e: OutOfMemoryError) {
                    // Si la mémoire est insuffisante, on réduit à 1080px de large
                    val fallbackWidth = 1080
                    Bitmap.createBitmap(
                        fallbackWidth,
                        (fallbackWidth * ratio).toInt(),
                        Bitmap.Config.ARGB_8888
                    )
                }
                
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                page.close()
                bitmap
            } catch (e: Exception) {
                null
            }
        }

    fun close() {
        try { renderer?.close() } catch (_: Exception) {}
        try { pfd?.close() } catch (_: Exception) {}
        renderer = null
        pfd = null
    }
}
