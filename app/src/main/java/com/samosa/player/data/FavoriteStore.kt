package com.samosa.player.data

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

object FavoriteStore {
    private const val PREFS = "samosa_favorites"
    private const val KEY = "items"

    fun list(context: Context): List<LocalMedia> = read(context)

    fun isFavorite(context: Context, uri: Uri): Boolean =
        read(context).any { it.uri == uri }

    fun toggle(context: Context, media: LocalMedia): Boolean {
        val items = read(context).toMutableList()
        val existing = items.firstOrNull { it.uri == media.uri }
        return if (existing != null) {
            items.remove(existing)
            save(context, items)
            false
        } else {
            items.add(media)
            save(context, items)
            true
        }
    }

    private fun read(context: Context): List<LocalMedia> {
        val raw = prefs(context).getString(KEY, null) ?: return emptyList()
        val result = ArrayList<LocalMedia>()
        runCatching {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val json = array.getJSONObject(i)
                val uri = json.optString("uri")
                if (uri.isEmpty()) continue
                result.add(
                    LocalMedia(
                        id = 0L,
                        uri = Uri.parse(uri),
                        title = json.optString("title", "Unknown"),
                        durationMs = json.optLong("duration", 0L),
                        sizeBytes = json.optLong("size", 0L),
                        mimeType = json.optString("mime").takeIf { it.isNotEmpty() },
                        isVideo = json.optBoolean("video", true)
                    )
                )
            }
        }
        return result
    }

    private fun save(context: Context, items: List<LocalMedia>) {
        val array = JSONArray()
        items.forEach { media ->
            array.put(JSONObject().apply {
                put("uri", media.uri.toString())
                put("title", media.title)
                put("duration", media.durationMs)
                put("size", media.sizeBytes)
                put("mime", media.mimeType ?: "")
                put("video", media.isVideo)
            })
        }
        prefs(context).edit().putString(KEY, array.toString()).apply()
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
