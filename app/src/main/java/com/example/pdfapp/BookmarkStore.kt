package com.example.pdfapp

import android.content.Context
import org.json.JSONArray

class BookmarkStore(context: Context) {
    private val prefs =
        context.applicationContext.getSharedPreferences("pdf_bookmarks", Context.MODE_PRIVATE)

    private fun key(uri: String) = "bm_${uri.hashCode()}"

    fun getBookmarks(uri: String): List<Int> {
        val raw = prefs.getString(key(uri), null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { arr.getInt(it) }.sorted()
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun toggleBookmark(uri: String, page: Int): Boolean {
        val current = getBookmarks(uri).toMutableList()
        return if (page in current) {
            current.remove(page)
            save(uri, current)
            false
        } else {
            current.add(page)
            save(uri, current.sorted())
            true
        }
    }

    private fun save(uri: String, pages: List<Int>) {
        val arr = JSONArray()
        pages.forEach { arr.put(it) }
        prefs.edit().putString(key(uri), arr.toString()).apply()
    }
}
