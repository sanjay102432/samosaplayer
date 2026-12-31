package com.samosa.player.data

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

object PlaylistStore {

    private const val PREFS = "samosa_playlist"
    private const val KEY_PLAYLISTS = "playlists_v2"
    private const val KEY_ITEMS = "items"

    data class Playlist(
        val id: String,
        val name: String,
        val items: List<LocalMedia>,
        val createdAt: Long
    ) {
        val videoCount: Int get() = items.count { it.isVideo }
        val audioCount: Int get() = items.count { !it.isVideo }
    }

    fun playlists(context: Context): List<Playlist> {
        val prefs = prefs(context)
        val raw = prefs.getString(KEY_PLAYLISTS, null)
        if (raw == null) return migrateLegacy(context, prefs)
        val result = ArrayList<Playlist>()
        runCatching {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val json = array.getJSONObject(i)
                val id = json.optString("id")
                if (id.isEmpty()) continue
                val items = ArrayList<LocalMedia>()
                val itemArray = json.optJSONArray("items")
                if (itemArray != null) {
                    for (j in 0 until itemArray.length()) {
                        mediaFromJson(itemArray.getJSONObject(j))?.let(items::add)
                    }
                }
                result.add(
                    Playlist(
                        id = id,
                        name = json.optString("name", "Playlist"),
                        items = items,
                        createdAt = json.optLong("createdAt", 0L)
                    )
                )
            }
        }
        return result
    }

    fun playlist(context: Context, id: String): Playlist? =
        playlists(context).firstOrNull { it.id == id }

    fun createPlaylist(context: Context, name: String): Playlist {
        val playlist = Playlist(
            id = "pl_" + UUID.randomUUID().toString().replace("-", "").take(12),
            name = name.trim().ifEmpty { "New playlist" },
            items = emptyList(),
            createdAt = System.currentTimeMillis()
        )
        save(context, playlists(context) + playlist)
        return playlist
    }

    fun renamePlaylist(context: Context, id: String, name: String): Boolean {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return false
        save(context, playlists(context).map {
            if (it.id == id) it.copy(name = trimmed) else it
        })
        return true
    }

    fun deletePlaylist(context: Context, id: String) {
        save(context, playlists(context).filterNot { it.id == id })
    }

    fun addToPlaylist(context: Context, playlistId: String, media: LocalMedia): Boolean {
        val all = playlists(context).toMutableList()
        val index = all.indexOfFirst { it.id == playlistId }
        if (index < 0) return false
        val playlist = all[index]
        if (playlist.items.any { it.uri == media.uri }) return false
        all[index] = playlist.copy(items = playlist.items + media)
        save(context, all)
        return true
    }

    fun addToPlaylist(context: Context, playlistId: String, media: List<LocalMedia>): Int {
        val all = playlists(context).toMutableList()
        val index = all.indexOfFirst { it.id == playlistId }
        if (index < 0) return 0
        val playlist = all[index]
        val existing = playlist.items.map { it.uri }.toMutableSet()
        val additions = media.filter { existing.add(it.uri) }
        if (additions.isEmpty()) return 0
        all[index] = playlist.copy(items = playlist.items + additions)
        save(context, all)
        return additions.size
    }

    fun removeFromPlaylist(context: Context, playlistId: String, uri: Uri): Boolean {
        val all = playlists(context).toMutableList()
        val index = all.indexOfFirst { it.id == playlistId }
        if (index < 0) return false
        val playlist = all[index]
        val updated = playlist.items.filterNot { it.uri == uri }
        if (updated.size == playlist.items.size) return false
        all[index] = playlist.copy(items = updated)
        save(context, all)
        return true
    }

    fun reorder(context: Context, playlistId: String, items: List<LocalMedia>) {
        val all = playlists(context).toMutableList()
        val index = all.indexOfFirst { it.id == playlistId }
        if (index < 0) return
        all[index] = all[index].copy(items = items)
        save(context, all)
    }

    private fun migrateLegacy(context: Context, prefs: SharedPreferences): List<Playlist> {
        val raw = prefs.getString(KEY_ITEMS, null) ?: return emptyList()
        val items = ArrayList<LocalMedia>()
        runCatching {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                mediaFromJson(array.getJSONObject(i))?.let(items::add)
            }
        }
        if (items.isEmpty()) return emptyList()
        val playlist = Playlist(
            id = "pl_default",
            name = "My playlist",
            items = items,
            createdAt = System.currentTimeMillis()
        )
        save(context, listOf(playlist))
        prefs.edit().remove(KEY_ITEMS).apply()
        return listOf(playlist)
    }

    private fun save(context: Context, list: List<Playlist>) {
        val array = JSONArray()
        list.forEach { playlist ->
            val itemArray = JSONArray()
            playlist.items.forEach { itemArray.put(mediaToJson(it)) }
            array.put(
                JSONObject().apply {
                    put("id", playlist.id)
                    put("name", playlist.name)
                    put("createdAt", playlist.createdAt)
                    put("items", itemArray)
                }
            )
        }
        prefs(context).edit().putString(KEY_PLAYLISTS, array.toString()).apply()
    }

    private fun mediaFromJson(json: JSONObject): LocalMedia? {
        val uri = json.optString("uri")
        if (uri.isEmpty()) return null
        return LocalMedia(
            id = json.optLong("id", 0L),
            uri = Uri.parse(uri),
            title = json.optString("title", "Unknown"),
            durationMs = json.optLong("duration", 0L),
            sizeBytes = json.optLong("size", 0L),
            mimeType = json.optString("mime").takeIf { it.isNotEmpty() },
            isVideo = json.optBoolean("video", true),
            artist = json.optString("artist").takeIf { it.isNotEmpty() },
            album = json.optString("album").takeIf { it.isNotEmpty() },
            albumId = json.optLong("albumId", 0L),
            width = json.optInt("width", 0),
            height = json.optInt("height", 0)
        )
    }

    private fun mediaToJson(media: LocalMedia): JSONObject = JSONObject().apply {
        put("id", media.id)
        put("uri", media.uri.toString())
        put("title", media.title)
        put("duration", media.durationMs)
        put("size", media.sizeBytes)
        put("mime", media.mimeType ?: "")
        put("video", media.isVideo)
        put("artist", media.artist ?: "")
        put("album", media.album ?: "")
        put("albumId", media.albumId)
        put("width", media.width)
        put("height", media.height)
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
