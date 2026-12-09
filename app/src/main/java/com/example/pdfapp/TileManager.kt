package com.example.pdfapp

import android.graphics.Bitmap

class TileManager(private val renderer: PdfiumRendererHelper) {
    // Taille d'une tuile en pixels
    private val tileSize = 512

    // Cache LRU simple pour garder 20 tuiles maximum en mémoire
    private val cache = object : LinkedHashMap<String, Bitmap>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?): Boolean {
            return size > 20
        }
    }

    // Verrou simple (pas besoin de suspend pour des opérations aussi rapides)
    private val cacheLock = Any()

    suspend fun getTile(
        pageIndex: Int,
        tileX: Int,
        tileY: Int,
        zoomLevel: Int
    ): Bitmap? {
        val key = "${pageIndex}_${tileX}_${tileY}_$zoomLevel"

        // Étape 1 : vérifier le cache
        synchronized(cacheLock) {
            cache[key]?.let { return it }
        }

        // Étape 2 : rendre la tuile si absente du cache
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
            synchronized(cacheLock) {
                cache[key] = bitmap
            }
            return bitmap
        }
        return null
    }

    fun clearCache() {
        synchronized(cacheLock) {
            cache.clear()
        }
    }
}
