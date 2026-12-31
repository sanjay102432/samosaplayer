package com.samosa.player.download

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.webkit.URLUtil
import com.samosa.player.R

data class DownloadItem(
    val id: Long,
    val title: String,
    val statusText: String,
    val mimeType: String?,
    val uri: Uri?,
    val state: Int = DownloadManager.STATUS_PENDING,
    val downloaded: Long = 0L,
    val total: Long = 0L,
    val reason: Int = 0,
    val url: String? = null
) {
    val progress: Int
        get() = if (total > 0L) ((downloaded * 100L) / total).toInt().coerceIn(0, 100) else 0
    val isActive: Boolean
        get() = state == DownloadManager.STATUS_RUNNING || state == DownloadManager.STATUS_PENDING
    val isComplete: Boolean
        get() = state == DownloadManager.STATUS_SUCCESSFUL
    val isFailed: Boolean
        get() = state == DownloadManager.STATUS_FAILED
}

object DownloadHelper {

    private const val URL_PREFS = "samosa_download_urls"

    fun enqueue(
        context: Context,
        url: String,
        suggestedName: String?,
        mimeType: String? = null
    ): Long {
        val uri = Uri.parse(url)
        require(uri.scheme.equals("http", true) || uri.scheme.equals("https", true)) {
            "Only direct HTTP(S) media URLs can be downloaded"
        }
        require(!uri.host.isNullOrBlank()) { "The download URL must include a host" }

        val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val fileName = sanitize(suggestedName ?: URLUtil.guessFileName(url, null, mimeType))
        val request = DownloadManager.Request(uri)
            .setTitle(fileName)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
            .setAllowedOverMetered(true)
            .setAllowedOverRoaming(true)
        mimeType?.substringBefore(';')?.takeIf { it.contains('/') }?.let(request::setMimeType)
        return manager.enqueue(request).also { id ->
            check(id > 0L) { "Android DownloadManager rejected the request" }
            urlPrefs(context).edit().putString(id.toString(), url).apply()
        }
    }

    fun list(context: Context): List<DownloadItem> {
        val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val urls = urlPrefs(context).all
        val result = ArrayList<DownloadItem>()

        runCatching {
            manager.query(DownloadManager.Query())?.use { cursor ->
                val idIndex = cursor.getColumnIndex(DownloadManager.COLUMN_ID)
                val titleIndex = cursor.getColumnIndex(DownloadManager.COLUMN_TITLE)
                val statusIndex = cursor.getColumnIndex(DownloadManager.COLUMN_STATUS)
                val mimeIndex = cursor.getColumnIndex(DownloadManager.COLUMN_MEDIA_TYPE)
                val reasonIndex = cursor.getColumnIndex(DownloadManager.COLUMN_REASON)
                val bytesIndex = cursor.getColumnIndex(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
                val totalIndex = cursor.getColumnIndex(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idIndex)
                    val status = cursor.getInt(statusIndex)
                    val mime = if (mimeIndex >= 0) cursor.getString(mimeIndex) else null
                    val downloaded = if (bytesIndex >= 0) cursor.getLong(bytesIndex) else 0L
                    val total = if (totalIndex >= 0) cursor.getLong(totalIndex) else -1L
                    val reason = if (reasonIndex >= 0) cursor.getInt(reasonIndex) else 0
                    val localUri = if (status == DownloadManager.STATUS_SUCCESSFUL) {
                        runCatching { manager.getUriForDownloadedFile(id) }.getOrNull()
                    } else {
                        null
                    }
                    result.add(
                        DownloadItem(
                            id = id,
                            title = cursor.getString(titleIndex) ?: "Download $id",
                            statusText = buildStatusText(context, status, downloaded, total, reason),
                            mimeType = mime,
                            uri = localUri,
                            state = status,
                            downloaded = downloaded.coerceAtLeast(0L),
                            total = total.coerceAtLeast(0L),
                            reason = reason,
                            url = urls[id.toString()] as? String
                        )
                    )
                }
            }
        }

        return result.sortedByDescending { it.id }
    }

    fun cancel(context: Context, id: Long) {
        val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        runCatching { manager.remove(id) }
        urlPrefs(context).edit().remove(id.toString()).apply()
    }

    fun retry(context: Context, item: DownloadItem): Long? {
        val url = item.url ?: return null
        cancel(context, item.id)
        return runCatching { enqueue(context, url, item.title, item.mimeType) }.getOrNull()
    }

    private fun buildStatusText(
        ctx: Context,
        status: Int,
        downloaded: Long,
        total: Long,
        reason: Int
    ): String = when (status) {
        DownloadManager.STATUS_PENDING -> ctx.getString(R.string.download_pending)
        DownloadManager.STATUS_RUNNING -> {
            val percent = if (total > 0) (downloaded * 100 / total) else 0
            ctx.getString(R.string.downloading_percent, percent)
        }
        DownloadManager.STATUS_PAUSED -> ctx.getString(R.string.download_paused)
        DownloadManager.STATUS_SUCCESSFUL -> ctx.getString(R.string.completed)
        DownloadManager.STATUS_FAILED -> ctx.getString(R.string.download_failed_reason, reason)
        else -> ctx.getString(R.string.download_unknown)
    }

    private fun urlPrefs(context: Context) =
        context.applicationContext.getSharedPreferences(URL_PREFS, Context.MODE_PRIVATE)

    private fun sanitize(name: String): String {
        val cleaned = name.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim()
        return if (cleaned.isEmpty()) "download_${System.currentTimeMillis()}" else cleaned
    }
}
