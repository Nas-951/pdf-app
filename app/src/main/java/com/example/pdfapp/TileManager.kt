package com.example.pdfapp

import android.graphics.Bitmap
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class TileManager(private val renderer: PdfiumRendererHelper) {
    // Taille d'une tuile en pixels
    private val tileSize = 512

    // Cache LRU simple pour garder 20 tuiles maximum en mémoire
    private val cache = object : LinkedHashMap<String, Bitmap>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?): Boolean {
            return size > 20
        }
    }
    private val cacheMutex = Mutex()

    suspend fun getTile(
        pageIndex: Int,
        tileX: Int,
        tileY: Int,
        zoomLevel: Int
    ): Bitmap? {
        val key = "${pageIndex}_${tileX}_${tileY}_$zoomLevel"

        // ✅ Étape 1 : vérifier le cache sans return imbriqué
        var cachedBitmap: Bitmap? = null
        cacheMutex.withLock {
            cachedBitmap = cache[key]
        }
        cachedBitmap?.let { return it }

        // ✅ Étape 2 : rendre la tuile si absente du cache
        val startX = tileX * tileSize
        val startY = tileY * tileSize
        val drawSize = tileSize

        val bitmap = Bitmap.createBitmap(drawSize, drawSize, Bitmap.Config.RGB_565)
        val success = renderer.renderTile(
            pageIndex = pageIndex,
            bitmap = bitmap,
            startX = startX,
            startY = startY,
            drawSizeX = drawSize,
            drawSizeY = drawSize
        )

        if (success) {
            cacheMutex.withLock {
                cache[key] = bitmap
            }
            return bitmap
        }
        return null
    }

    fun clearCache() {
        cacheMutex.withLock {
            cache.clear()
        }
    }
}
