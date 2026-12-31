package com.samosa.player.data

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

object BookmarkStore {
    private const val PREFS = "samosa_bookmarks"
    private const val KEY = "items"

    data class Bookmark(
        val uri: String,
        val title: String,
        val positionMs: Long,
        val durationMs: Long,
        val createdAt: Long
    )

    fun list(context: Context): List<Bookmark> {
        val raw = prefs(context).getString(KEY, null) ?: return emptyList()
        val result = ArrayList<Bookmark>()
        runCatching {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val json = array.getJSONObject(i)
                result.add(
                    Bookmark(
                        uri = json.optString("uri"),
                        title = json.optString("title", "Unknown"),
                        positionMs = json.optLong("position", 0L),
                        durationMs = json.optLong("duration", 0L),
                        createdAt = json.optLong("createdAt", 0L)
                    )
                )
            }
        }
        return result.sortedByDescending { it.createdAt }
    }

    fun add(context: Context, uri: Uri, title: String, positionMs: Long, durationMs: Long) {
        val items = list(context).toMutableList()
        items.removeAll { it.uri == uri.toString() }
        items.add(Bookmark(uri.toString(), title, positionMs, durationMs, System.currentTimeMillis()))
        save(context, items)
    }

    fun remove(context: Context, uri: String) {
        save(context, list(context).filterNot { it.uri == uri })
    }

    fun clear(context: Context) {
        save(context, emptyList())
    }

    private fun save(context: Context, items: List<Bookmark>) {
        val array = JSONArray()
        items.forEach {
            array.put(JSONObject().apply {
                put("uri", it.uri)
                put("title", it.title)
                put("position", it.positionMs)
                put("duration", it.durationMs)
                put("createdAt", it.createdAt)
            })
        }
        prefs(context).edit().putString(KEY, array.toString()).apply()
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
