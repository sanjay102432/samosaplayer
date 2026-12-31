package com.samosa.player.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

object TrashStore {

    private const val PREFS = "samosa_trash"
    private const val KEY_ITEMS = "items"
    private const val RETENTION_MS = 30L * 24L * 60L * 60L * 1000L

    data class Item(
        val id: String,
        val name: String,
        val path: String,
        val size: Long,
        val mime: String?,
        val video: Boolean,
        val deletedAt: Long
    ) {
        val expiresAt: Long get() = deletedAt + RETENTION_MS
        val daysLeft: Int get() = ((expiresAt - System.currentTimeMillis()) / 86_400_000L).toInt().coerceAtLeast(0)
    }

    fun list(context: Context): List<Item> {
        purge(context)
        val raw = prefs(context).getString(KEY_ITEMS, null) ?: return emptyList()
        val result = ArrayList<Item>()
        runCatching {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val json = array.getJSONObject(i)
                val path = json.optString("path")
                if (path.isEmpty() || !File(path).exists()) continue
                result.add(
                    Item(
                        id = json.optString("id"),
                        name = json.optString("name", "Unknown"),
                        path = path,
                        size = json.optLong("size", 0L),
                        mime = json.optString("mime").takeIf { it.isNotEmpty() },
                        video = json.optBoolean("video", true),
                        deletedAt = json.optLong("deletedAt", 0L)
                    )
                )
            }
        }
        return result.sortedByDescending { it.deletedAt }
    }

    fun moveToTrash(context: Context, media: LocalMedia): Boolean {
        val dir = File(context.filesDir, "trash").apply { mkdirs() }
        val safeName = media.title.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80)
        val file = File(dir, "${System.currentTimeMillis()}_$safeName")
        val copied = runCatching {
            context.contentResolver.openInputStream(media.uri)?.use { input ->
                file.outputStream().use { output -> input.copyTo(output) }
            } != null
        }.getOrDefault(false)
        if (!copied) return false

        val current = list(context).toMutableList()
        current.add(
            Item(
                id = UUID.randomUUID().toString(),
                name = media.title,
                path = file.absolutePath,
                size = file.length(),
                mime = media.mimeType,
                video = media.isVideo,
                deletedAt = System.currentTimeMillis()
            )
        )
        save(context, current)
        deleteOriginal(context, media.uri, media.isVideo)
        return true
    }

    fun restore(context: Context, item: Item): Boolean {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, item.name)
            put(MediaStore.MediaColumns.MIME_TYPE, item.mime ?: if (item.video) "video/mp4" else "audio/mpeg")
            put(MediaStore.MediaColumns.RELATIVE_PATH, if (item.video) "Movies/Samosa" else "Music/Samosa")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val collection = if (item.video) {
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        } else {
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        }
        val uri = runCatching { context.contentResolver.insert(collection, values) }.getOrNull()
            ?: return false
        val ok = runCatching {
            context.contentResolver.openOutputStream(uri)?.use { output ->
                File(item.path).inputStream().use { input -> input.copyTo(output) }
            } != null
        }.getOrDefault(false)
        if (!ok) {
            runCatching { context.contentResolver.delete(uri, null, null) }
            return false
        }
        values.clear()
        values.put(MediaStore.MediaColumns.IS_PENDING, 0)
        runCatching { context.contentResolver.update(uri, values, null, null) }
        File(item.path).delete()
        save(context, list(context).filterNot { it.id == item.id })
        return true
    }

    fun deletePermanently(context: Context, item: Item) {
        File(item.path).delete()
        save(context, list(context).filterNot { it.id == item.id })
    }

    fun empty(context: Context) {
        list(context).forEach { File(it.path).delete() }
        save(context, emptyList())
    }

    fun count(context: Context): Int = list(context).size

    fun purge(context: Context) {
        val now = System.currentTimeMillis()
        val current = listWithoutPurge(context)
        val (expired, alive) = current.partition { now - it.deletedAt > RETENTION_MS }
        if (expired.isEmpty()) return
        expired.forEach { runCatching { File(it.path).delete() } }
        save(context, alive)
    }

    private fun listWithoutPurge(context: Context): List<Item> {
        val raw = prefs(context).getString(KEY_ITEMS, null) ?: return emptyList()
        val result = ArrayList<Item>()
        runCatching {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val json = array.getJSONObject(i)
                result.add(
                    Item(
                        id = json.optString("id"),
                        name = json.optString("name", "Unknown"),
                        path = json.optString("path"),
                        size = json.optLong("size", 0L),
                        mime = json.optString("mime").takeIf { it.isNotEmpty() },
                        video = json.optBoolean("video", true),
                        deletedAt = json.optLong("deletedAt", 0L)
                    )
                )
            }
        }
        return result
    }

    private fun deleteOriginal(context: Context, uri: Uri, video: Boolean) {
        runCatching {
            if (uri.scheme == "content") {
                context.contentResolver.delete(uri, null, null)
            }
        }
    }

    private fun save(context: Context, items: List<Item>) {
        val array = JSONArray()
        items.forEach { item ->
            array.put(JSONObject().apply {
                put("id", item.id)
                put("name", item.name)
                put("path", item.path)
                put("size", item.size)
                put("mime", item.mime ?: "")
                put("video", item.video)
                put("deletedAt", item.deletedAt)
            })
        }
        prefs(context).edit().putString(KEY_ITEMS, array.toString()).apply()
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
