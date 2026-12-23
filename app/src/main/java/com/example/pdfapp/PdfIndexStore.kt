package com.example.pdfapp

import android.content.Context
import android.system.Os
import org.json.JSONArray
import java.io.File

/** Petit index local des chemins PDF : indépendant des favoris et de l'historique. */
internal class PdfIndexStore(context: Context) {
    private val indexFile = File(context.filesDir, "pdf_local_index_v1.json")

    fun getAll(): List<File> {
        return try {
            if (!indexFile.isFile) return emptyList()
            val json = JSONArray(indexFile.readText(Charsets.UTF_8))
            buildList {
                for (index in 0 until json.length()) {
                    val path = json.optString(index).takeIf { it.isNotBlank() } ?: continue
                    add(File(path))
                }
            }.distinctBy { it.absolutePath }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun save(files: List<File>) {
        val temporary = File(indexFile.parentFile, indexFile.name + ".tmp")
        try {
            val json = JSONArray()
            files.distinctBy { it.absolutePath }.forEach { json.put(it.absolutePath) }
            temporary.writeText(json.toString(), Charsets.UTF_8)
            Os.rename(temporary.absolutePath, indexFile.absolutePath)
        } catch (_: Exception) {
            temporary.delete()
        }
    }
}
