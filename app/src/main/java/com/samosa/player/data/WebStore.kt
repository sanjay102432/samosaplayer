package com.samosa.player.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Persistent storage for the in-app browser: bookmarks (with titles), browsing history and
 * IPTV M3U playlists. Stored as JSON in the legacy "samosa_web" preferences file.
 */
object WebStore {

    private const val PREFS = "samosa_web"
    private const val KEY_BOOKMARKS = "bookmarks"
    private const val KEY_BOOKMARKS_JSON = "bookmarks_json"
    private const val KEY_HISTORY = "web_history"
    private const val KEY_IPTV = "iptv_playlists"
    private const val MAX_HISTORY = 200

    data class Bookmark(val title: String, val url: String)
    data class HistoryEntry(val title: String, val url: String, val time: Long)
    data class IptvChannel(val name: String, val url: String, val logo: String, val group: String)
    data class IptvPlaylist(
        val name: String,
        val source: String,
        val channels: List<IptvChannel>
    )

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // ------------------------------------------------------------------ bookmarks

    fun bookmarks(context: Context): List<Bookmark> {
        val p = prefs(context)
        val raw = p.getString(KEY_BOOKMARKS_JSON, null)
        if (raw == null) {
            // Migrate the legacy StringSet of plain URLs.
            val legacy = p.getStringSet(KEY_BOOKMARKS, emptySet()).orEmpty().filter { it.isNotBlank() }
            if (legacy.isEmpty()) return emptyList()
            val migrated = legacy.map { Bookmark(titleForUrl(it), it) }
            saveBookmarks(context, migrated)
            p.edit().remove(KEY_BOOKMARKS).apply()
            return migrated
        }
        val result = ArrayList<Bookmark>()
        runCatching {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val json = array.getJSONObject(i)
                val url = json.optString("url")
                if (url.isNotBlank()) {
                    result.add(Bookmark(json.optString("title", titleForUrl(url)), url))
                }
            }
        }
        return result
    }

    fun saveBookmarks(context: Context, items: List<Bookmark>) {
        val array = JSONArray()
        items.forEach { item ->
            array.put(JSONObject().apply {
                put("title", item.title)
                put("url", item.url)
            })
        }
        prefs(context).edit().putString(KEY_BOOKMARKS_JSON, array.toString()).apply()
    }

    fun addBookmark(context: Context, title: String, url: String): Boolean {
        val current = bookmarks(context).toMutableList()
        if (current.any { it.url == url }) return false
        current.add(0, Bookmark(title.ifBlank { titleForUrl(url) }, url))
        saveBookmarks(context, current)
        return true
    }

    fun updateBookmark(context: Context, index: Int, title: String, url: String) {
        val current = bookmarks(context).toMutableList()
        if (index !in current.indices) return
        current[index] = Bookmark(title.ifBlank { titleForUrl(url) }, url)
        saveBookmarks(context, current)
    }

    fun deleteBookmark(context: Context, index: Int) {
        val current = bookmarks(context).toMutableList()
        if (index !in current.indices) return
        current.removeAt(index)
        saveBookmarks(context, current)
    }

    private fun titleForUrl(url: String): String {
        val host = runCatching { android.net.Uri.parse(url).host }.getOrNull().orEmpty()
        return host.removePrefix("www.").ifBlank { url }
    }

    // ------------------------------------------------------------------ history

    fun history(context: Context): List<HistoryEntry> {
        val raw = prefs(context).getString(KEY_HISTORY, null) ?: return emptyList()
        val result = ArrayList<HistoryEntry>()
        runCatching {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val json = array.getJSONObject(i)
                val url = json.optString("url")
                if (url.isNotBlank()) {
                    result.add(
                        HistoryEntry(
                            title = json.optString("title").ifBlank { titleForUrl(url) },
                            url = url,
                            time = json.optLong("time", 0L)
                        )
                    )
                }
            }
        }
        return result
    }

    fun addHistory(context: Context, title: String?, url: String) {
        if (url.isBlank() || url == "about:blank") return
        val entry = HistoryEntry(title?.takeIf { it.isNotBlank() } ?: titleForUrl(url), url, System.currentTimeMillis())
        val updated = listOf(entry) + history(context).filterNot { it.url == url }
        saveHistory(context, updated.take(MAX_HISTORY))
    }

    fun removeHistory(context: Context, url: String) {
        saveHistory(context, history(context).filterNot { it.url == url })
    }

    fun clearHistory(context: Context) {
        prefs(context).edit().remove(KEY_HISTORY).apply()
    }

    private fun saveHistory(context: Context, items: List<HistoryEntry>) {
        val array = JSONArray()
        items.forEach { item ->
            array.put(JSONObject().apply {
                put("title", item.title)
                put("url", item.url)
                put("time", item.time)
            })
        }
        prefs(context).edit().putString(KEY_HISTORY, array.toString()).apply()
    }

    // ------------------------------------------------------------------ IPTV playlists

    fun playlists(context: Context): List<IptvPlaylist> {
        val raw = prefs(context).getString(KEY_IPTV, null) ?: return emptyList()
        val result = ArrayList<IptvPlaylist>()
        runCatching {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val json = array.getJSONObject(i)
                val channelsJson = json.optJSONArray("channels") ?: JSONArray()
                val channels = ArrayList<IptvChannel>()
                for (c in 0 until channelsJson.length()) {
                    val ch = channelsJson.getJSONObject(c)
                    val url = ch.optString("url")
                    if (url.isNotBlank()) {
                        channels.add(
                            IptvChannel(
                                name = ch.optString("name").ifBlank { "Channel ${c + 1}" },
                                url = url,
                                logo = ch.optString("logo"),
                                group = ch.optString("group")
                            )
                        )
                    }
                }
                result.add(
                    IptvPlaylist(
                        name = json.optString("name").ifBlank { "IPTV" },
                        source = json.optString("source"),
                        channels = channels
                    )
                )
            }
        }
        return result
    }

    fun savePlaylists(context: Context, items: List<IptvPlaylist>) {
        val array = JSONArray()
        items.forEach { playlist ->
            val channels = JSONArray()
            playlist.channels.forEach { ch ->
                channels.put(JSONObject().apply {
                    put("name", ch.name)
                    put("url", ch.url)
                    put("logo", ch.logo)
                    put("group", ch.group)
                })
            }
            array.put(JSONObject().apply {
                put("name", playlist.name)
                put("source", playlist.source)
                put("channels", channels)
            })
        }
        prefs(context).edit().putString(KEY_IPTV, array.toString()).apply()
    }

    /** Adds or replaces (by source URL) a playlist and returns the stored list. */
    fun upsertPlaylist(context: Context, playlist: IptvPlaylist): List<IptvPlaylist> {
        val current = playlists(context).filterNot { it.source == playlist.source }.toMutableList()
        current.add(0, playlist)
        savePlaylists(context, current)
        return current
    }

    // ------------------------------------------------------------------ M3U parsing

    fun parseM3u(text: String): List<IptvChannel> {
        val channels = ArrayList<IptvChannel>()
        var pendingName = ""
        var pendingLogo = ""
        var pendingGroup = ""
        text.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty()) return@forEach
            when {
                line.startsWith("#EXTINF", ignoreCase = true) -> {
                    pendingLogo = attr(line, "tvg-logo")
                    pendingGroup = attr(line, "group-title")
                    pendingName = line.substringAfterLast(',', "").trim()
                }
                line.startsWith("#EXTGRP:", ignoreCase = true) -> {
                    if (pendingGroup.isBlank()) pendingGroup = line.substringAfter(':').trim()
                }
                line.startsWith("#") -> Unit
                else -> {
                    val name = pendingName.ifBlank { "Channel ${channels.size + 1}" }
                    channels.add(IptvChannel(name, line, pendingLogo, pendingGroup))
                    pendingName = ""
                    pendingLogo = ""
                    pendingGroup = ""
                }
            }
        }
        return channels
    }

    private fun attr(line: String, key: String): String {
        val regex = Regex("$key=\"([^\"]*)\"", RegexOption.IGNORE_CASE)
        return regex.find(line)?.groupValues?.getOrNull(1).orEmpty()
    }
}
