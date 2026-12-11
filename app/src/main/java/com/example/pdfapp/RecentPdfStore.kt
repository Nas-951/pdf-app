package com.example.pdfapp

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class RecentPdf(
    val uri: String,
    val fileName: String,
    val lastPage: Int,
    val totalPages: Int,
    val lastOpened: Long
)

class RecentPdfStore(context: Context) {
    private val prefs =
        context.applicationContext.getSharedPreferences("recent_pdfs", Context.MODE_PRIVATE)

    fun getAll(): List<RecentPdf> {
        val raw = prefs.getString("list", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                RecentPdf(
                    uri = o.getString("uri"),
                    fileName = o.getString("fileName"),
                    lastPage = o.optInt("lastPage", 0),
                    totalPages = o.optInt("totalPages", 0),
                    lastOpened = o.optLong("lastOpened", 0L)
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun addOrUpdate(entry: RecentPdf) {
        val current = getAll().toMutableList()
        current.removeAll { it.uri == entry.uri }
        current.add(0, entry)
        save(current.take(100))
    }

    fun updateProgress(uri: String, lastPage: Int) {
        val current = getAll().toMutableList()
        val idx = current.indexOfFirst { it.uri == uri }
        if (idx >= 0) {
            current[idx] = current[idx].copy(
                lastPage = lastPage,
                lastOpened = System.currentTimeMillis()
            )
            save(current)
        }
    }

    fun remove(uri: String) {
        save(getAll().filterNot { it.uri == uri })
    }

    private fun save(list: List<RecentPdf>) {
        val arr = JSONArray()
        list.forEach { r ->
            arr.put(JSONObject().apply {
                put("uri", r.uri)
                put("fileName", r.fileName)
                put("lastPage", r.lastPage)
                put("totalPages", r.totalPages)
                put("lastOpened", r.lastOpened)
            })
        }
        prefs.edit().putString("list", arr.toString()).apply()
    }
}
