package com.samosa.player.data

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

object HistoryStore {
    private const val PREFS = "samosa_history"
    private const val KEY = "items"

    data class Entry(
        val uri: String,
        val title: String,
        val positionMs: Long,
        val durationMs: Long,
        val lastPlayed: Long,
        val video: Boolean
    )

    fun list(context: Context): List<Entry> {
        val raw = prefs(context).getString(KEY, null) ?: return emptyList()
        val result = ArrayList<Entry>()
        runCatching {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val json = array.getJSONObject(i)
                result.add(
                    Entry(
                        uri = json.optString("uri"),
                        title = json.optString("title", "Unknown"),
                        positionMs = json.optLong("position", 0L),
                        durationMs = json.optLong("duration", 0L),
                        lastPlayed = json.optLong("lastPlayed", 0L),
                        video = json.optBoolean("video", true)
                    )
                )
            }
        }
        return result.sortedByDescending { it.lastPlayed }
    }

    fun save(context: Context, uri: Uri, title: String, positionMs: Long, durationMs: Long, video: Boolean) {
        if (!Prefs.bool(context, Prefs.KEY_SHOW_HISTORY, true)) return
        val items = list(context).toMutableList()
        items.removeAll { it.uri == uri.toString() }
        val finished = durationMs > 0L && positionMs >= durationMs - 5_000L
        if (!finished && positionMs >= 3_000L) {
            items.add(0, Entry(uri.toString(), title, positionMs, durationMs, System.currentTimeMillis(), video))
        }
        write(context, items)
    }

    fun remove(context: Context, uri: Uri) {
        val items = list(context).filterNot { it.uri == uri.toString() }
        write(context, items)
    }

    /** Most recent unfinished video, if any. */
    fun continueWatching(context: Context): Entry? =
        list(context).firstOrNull {
            it.video &&
                it.durationMs > 0L &&
                it.positionMs >= 10_000L &&
                it.positionMs < it.durationMs - 15_000L
        }

    fun positionFor(context: Context, uri: Uri): Long =
        list(context).firstOrNull { it.uri == uri.toString() }?.positionMs ?: 0L

    fun clear(context: Context) {
        prefs(context).edit().remove(KEY).apply()
        refreshWidgets(context)
    }

    private fun write(context: Context, items: List<Entry>) {
        val array = JSONArray()
        items.take(100).forEach {
            array.put(JSONObject().apply {
                put("uri", it.uri)
                put("title", it.title)
                put("position", it.positionMs)
                put("duration", it.durationMs)
                put("lastPlayed", it.lastPlayed)
                put("video", it.video)
            })
        }
        prefs(context).edit().putString(KEY, array.toString()).apply()
        refreshWidgets(context)
    }

    private fun refreshWidgets(context: Context) {
        runCatching { com.samosa.player.widget.MediaWidgets.refresh(context.applicationContext) }
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
