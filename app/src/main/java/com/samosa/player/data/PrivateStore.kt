package com.samosa.player.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

object PrivateStore {

    private const val PREFS = "samosa_private"
    private const val KEY_ITEMS = "items"
    private const val KEY_PIN = "pin"
    private const val KEY_BIOMETRIC = "biometric"

    data class Item(
        val id: String,
        val name: String,
        val path: String,
        val size: Long,
        val mime: String?,
        val video: Boolean,
        val addedAt: Long
    )

    fun hasPin(context: Context): Boolean =
        prefs(context).getString(KEY_PIN, null)?.isNotEmpty() == true

    fun setPin(context: Context, pin: String) {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val hash = hash(pin, salt)
        prefs(context).edit()
            .putString(KEY_PIN, Base64.encodeToString(salt, Base64.NO_WRAP) + ":" + Base64.encodeToString(hash, Base64.NO_WRAP))
            .apply()
    }

    fun checkPin(context: Context, pin: String): Boolean {
        val raw = prefs(context).getString(KEY_PIN, null) ?: return false
        val parts = raw.split(":")
        if (parts.size != 2) return false
        val salt = runCatching { Base64.decode(parts[0], Base64.NO_WRAP) }.getOrNull() ?: return false
        val expected = runCatching { Base64.decode(parts[1], Base64.NO_WRAP) }.getOrNull() ?: return false
        return hash(pin, salt).contentEquals(expected)
    }

    fun biometricEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_BIOMETRIC, false)

    fun setBiometric(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_BIOMETRIC, enabled).apply()
    }

    fun list(context: Context): List<Item> {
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
                        addedAt = json.optLong("addedAt", 0L)
                    )
                )
            }
        }
        return result.sortedByDescending { it.addedAt }
    }

    fun count(context: Context): Int = list(context).size

    fun moveToPrivate(context: Context, media: LocalMedia): Boolean {
        val dir = File(context.filesDir, "vault").apply { mkdirs() }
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
                addedAt = System.currentTimeMillis()
            )
        )
        save(context, current)
        runCatching {
            if (media.uri.scheme == "content") context.contentResolver.delete(media.uri, null, null)
        }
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

    fun delete(context: Context, item: Item) {
        File(item.path).delete()
        save(context, list(context).filterNot { it.id == item.id })
    }

    fun clear(context: Context) {
        list(context).forEach { File(it.path).delete() }
        save(context, emptyList())
    }

    private fun hash(pin: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, 120_000, 256)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1")
            .generateSecret(spec)
            .encoded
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
                put("addedAt", item.addedAt)
            })
        }
        prefs(context).edit().putString(KEY_ITEMS, array.toString()).apply()
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
