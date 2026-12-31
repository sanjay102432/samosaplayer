package com.samosa.player.util

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import android.widget.ImageView
import com.samosa.player.R
import com.samosa.player.data.LocalMedia
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

object ThumbnailLoader {

    private val cache = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 10).coerceAtMost(48L * 1024 * 1024).toInt()
    ) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }
    private val workers = Dispatchers.IO.limitedParallelism(4)
    private val requests = java.util.WeakHashMap<ImageView, kotlinx.coroutines.Job>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    fun load(view: ImageView, media: LocalMedia) {
        val key = (if (media.isVideo) "v:" else "a:") + media.uri
        bind(view, key, if (media.isVideo) R.drawable.ic_video else R.drawable.ic_music) {
            if (media.isVideo) loadVideoBitmap(view.context.applicationContext, media.uri)
            else loadArtwork(view.context.applicationContext, media.uri, media.albumId)
        }
    }

    fun load(view: ImageView, uri: Uri, placeholder: Int = R.drawable.ic_folder) {
        bind(view, "v:$uri", placeholder) {
            loadVideoBitmap(view.context.applicationContext, uri)
        }
    }

    /** Loads artwork for an audio URI (embedded picture / MediaStore artwork). */
    fun loadAudio(view: ImageView, uri: Uri) {
        bind(view, "a:$uri", R.drawable.ic_music) {
            loadArtwork(view.context.applicationContext, uri, 0L)
        }
    }

    fun loadAudio(view: ImageView, media: LocalMedia, placeholder: Int = R.drawable.ic_music) {
        bind(view, "a:${media.uri}", placeholder) {
            loadArtwork(view.context.applicationContext, media.uri, media.albumId)
        }
    }

    /** Loads embedded album art for a MediaStore album id. */
    fun loadAlbum(view: ImageView, albumId: Long, albumName: String?) {
        val key = "album:$albumId:${albumName.orEmpty()}"
        bind(view, key, R.drawable.ic_album) {
            loadArtwork(view.context.applicationContext, null, albumId)
        }
    }

    fun cached(key: String): Bitmap? = cache.get(key)

    private fun bind(view: ImageView, key: String, placeholder: Int, loader: suspend () -> Bitmap?) {
        requests.remove(view)?.cancel()
        view.tag = key
        cache.get(key)?.let {
            view.colorFilter = null
            view.scaleType = ImageView.ScaleType.CENTER_CROP
            view.setImageBitmap(it)
            return
        }
        view.scaleType = ImageView.ScaleType.CENTER
        view.colorFilter = android.graphics.PorterDuffColorFilter(
            androidx.core.content.ContextCompat.getColor(view.context, R.color.color_primary),
            android.graphics.PorterDuff.Mode.SRC_IN
        )
        view.setImageResource(placeholder)
        requests[view] = scope.launch {
            val bitmap = withContext(workers) { loader() }
            if (bitmap != null) {
                cache.put(key, bitmap)
                if (view.tag == key) {
                    view.colorFilter = null
                    view.scaleType = ImageView.ScaleType.CENTER_CROP
                    view.setImageBitmap(bitmap)
                }
            }
        }
    }

    private fun loadVideoBitmap(context: Context, uri: Uri): Bitmap? {
        val resolver = context.contentResolver
        return runCatching {
            if (uri.scheme == "file") {
                frameFromRetriever(context, uri)
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                resolver.loadThumbnail(uri, Size(480, 270), null)
            } else {
                @Suppress("DEPRECATION")
                MediaStore.Video.Thumbnails.getThumbnail(
                    resolver,
                    ContentUris.parseId(uri),
                    MediaStore.Video.Thumbnails.MINI_KIND,
                    null
                )
            }
        }.getOrNull() ?: frameFromRetriever(context, uri)
    }

    /**
     * Audio artwork: MediaStore album art first, then embedded picture / loadThumbnail.
     * Returns null when the track has no artwork so the caller keeps the placeholder.
     */
    private fun loadArtwork(context: Context, uri: Uri?, albumId: Long): Bitmap? {
        val resolver = context.contentResolver
        if (albumId > 0L) {
            val albumUri = ContentUris.withAppendedId(
                Uri.parse("content://media/external/audio/albumart"),
                albumId
            )
            runCatching {
                resolver.openInputStream(albumUri)?.use { stream ->
                    BitmapFactory.decodeStream(stream)
                }
            }.getOrNull()?.let { return it }
        }
        if (uri != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                runCatching { resolver.loadThumbnail(uri, Size(480, 480), null) }
                    .getOrNull()?.let { return it }
            }
            val retriever = android.media.MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                retriever.embeddedPicture?.let { bytes ->
                    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                }
            } catch (_: Throwable) {
            } finally {
                runCatching { retriever.release() }
            }
        }
        return null
    }

    private fun frameFromRetriever(context: Context, uri: Uri): Bitmap? {
        val retriever = android.media.MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            if (Build.VERSION.SDK_INT >= 27) {
                retriever.getScaledFrameAtTime(
                    1_000_000L, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 480, 270
                )
            } else {
                retriever.getFrameAtTime(
                    1_000_000L,
                    android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC
                )
            }
        } catch (t: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }
}
