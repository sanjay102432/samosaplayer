package com.samosa.player.data

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore

object MediaRepository {

    fun videos(context: Context, bucketId: Long? = null): List<LocalMedia> {
        val projection = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.DURATION,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.MIME_TYPE,
            MediaStore.Video.Media.BUCKET_ID,
            MediaStore.Video.Media.BUCKET_DISPLAY_NAME,
            MediaStore.Video.Media.WIDTH,
            MediaStore.Video.Media.HEIGHT,
            MediaStore.MediaColumns.DATE_ADDED
        )
        val selection = StringBuilder("${MediaStore.Video.Media.DURATION} > 0")
        val args = mutableListOf<String>()
        if (bucketId != null) {
            selection.append(" AND ${MediaStore.Video.Media.BUCKET_ID} = ?")
            args.add(bucketId.toString())
        }
        val items = query(
            context = context,
            collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            projection = projection,
            selection = selection.toString(),
            selectionArgs = args.toTypedArray(),
            isVideo = true
        )
        if (bucketId != null) return items
        val excluded = Prefs.excludedBuckets(context)
        return if (excluded.isEmpty()) items else items.filterNot { excluded.contains(it.bucketId) }
    }

    fun audio(context: Context): List<LocalMedia> {
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.SIZE,
            MediaStore.Audio.Media.MIME_TYPE,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM_ID,
            MediaStore.Audio.Media.DATA,
            MediaStore.MediaColumns.DATE_ADDED
        )
        val minDurationSec = Prefs.int(context, Prefs.KEY_MUSIC_MIN_DURATION, 0).coerceAtLeast(0)
        val skipVoiceNotes = Prefs.bool(context, Prefs.KEY_SKIP_VOICE_NOTES, false)
        val items = query(
            context = context,
            collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            projection = projection,
            selection = "${MediaStore.Audio.Media.DURATION} > 0",
            selectionArgs = null,
            isVideo = false
        )
        if (minDurationSec <= 0 && !skipVoiceNotes) return items
        return items.filter { item ->
            if (minDurationSec > 0 && item.durationMs < minDurationSec * 1000L) return@filter false
            if (skipVoiceNotes && isVoiceNote(item)) return@filter false
            true
        }
    }

    /**
     * Heuristic for WhatsApp voice notes: files recorded by WhatsApp are named ptt-*.opus / aud-*,
     * or live inside a "Voice Notes" folder.
     */
    private fun isVoiceNote(item: LocalMedia): Boolean {
        val title = item.title.lowercase()
        val folder = item.bucketName.orEmpty().lowercase()
        if (folder.contains("voice note")) return true
        val named = title.startsWith("ptt-") || title.startsWith("aud-") ||
            title.startsWith("audio-") || title.contains("voice note")
        return named && item.durationMs <= 10 * 60_000L
    }

    fun videoFolders(context: Context): List<MediaFolder> {
        val groups = LinkedHashMap<Long, MutableList<LocalMedia>>()
        videos(context).forEach { media ->
            groups.getOrPut(media.bucketId) { mutableListOf() }.add(media)
        }
        return groups.map { (bucketId, items) ->
            MediaFolder(
                bucketId = bucketId,
                name = items.firstOrNull()?.bucketName?.takeIf { it.isNotBlank() }
                    ?: "Unknown folder",
                count = items.size,
                cover = items.first().uri
            )
        }.sortedWith(compareByDescending<MediaFolder> { it.count }.thenBy { it.name })
    }

    fun search(context: Context, query: String): List<LocalMedia> {
        val needle = query.trim().lowercase()
        if (needle.isEmpty()) return emptyList()
        return (videos(context) + audio(context))
            .filter { it.title.lowercase().contains(needle) }
            .sortedBy { it.title.lowercase() }
    }

    private fun query(
        context: Context,
        collection: Uri,
        projection: Array<String>,
        selection: String,
        selectionArgs: Array<String>?,
        isVideo: Boolean
    ): List<LocalMedia> {
        val result = ArrayList<LocalMedia>()

        runCatching {
            context.contentResolver.query(
                collection,
                projection,
                selection,
                selectionArgs,
                "${MediaStore.MediaColumns.DATE_ADDED} DESC"
            )?.use { cursor ->
                val idIndex = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val nameIndex = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val durationIndex = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
                val sizeIndex = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                val mimeIndex = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
                val dateAddedIndex = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
                val bucketIdIndex = cursor.getColumnIndex(MediaStore.Video.Media.BUCKET_ID)
                val bucketNameIndex = cursor.getColumnIndex(MediaStore.Video.Media.BUCKET_DISPLAY_NAME)
                val widthIndex = cursor.getColumnIndex(MediaStore.Video.Media.WIDTH)
                val heightIndex = cursor.getColumnIndex(MediaStore.Video.Media.HEIGHT)
                val albumIndex = cursor.getColumnIndex(MediaStore.Audio.Media.ALBUM)
                val artistIndex = cursor.getColumnIndex(MediaStore.Audio.Media.ARTIST)
                val albumIdIndex = cursor.getColumnIndex(MediaStore.Audio.Media.ALBUM_ID)
                val pathIndex = cursor.getColumnIndex(MediaStore.Audio.Media.DATA)

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idIndex)
                    result.add(
                        LocalMedia(
                            id = id,
                            uri = ContentUris.withAppendedId(collection, id),
                            title = cursor.getString(nameIndex) ?: "Unknown",
                            durationMs = cursor.getLong(durationIndex),
                            sizeBytes = cursor.getLong(sizeIndex),
                            mimeType = cursor.getString(mimeIndex),
                            isVideo = isVideo,
                            bucketId = if (isVideo && bucketIdIndex >= 0) cursor.getLong(bucketIdIndex) else 0L,
                            bucketName = if (isVideo && bucketNameIndex >= 0) {
                                cursor.getString(bucketNameIndex)
                            } else if (pathIndex >= 0) {
                                cursor.getString(pathIndex)?.substringBeforeLast('/')
                            } else {
                                null
                            },
                            album = if (!isVideo && albumIndex >= 0) cursor.getString(albumIndex) else null,
                            artist = if (!isVideo && artistIndex >= 0) cursor.getString(artistIndex) else null,
                            width = if (isVideo && widthIndex >= 0) cursor.getInt(widthIndex) else 0,
                            height = if (isVideo && heightIndex >= 0) cursor.getInt(heightIndex) else 0,
                            albumId = if (!isVideo && albumIdIndex >= 0) cursor.getLong(albumIdIndex) else 0L,
                            dateAdded = cursor.getLong(dateAddedIndex)
                        )
                    )
                }
            }
        }

        return result
    }
}
