package com.samosa.player.util

import java.util.concurrent.ConcurrentHashMap

data class SniffedMedia(
    val url: String,
    val kind: String,
    val mimeType: String?
)

class MediaSniffer {

    private val found = ConcurrentHashMap<String, SniffedMedia>()

    fun offer(url: String?, mime: String?) {
        val raw = url?.trim().orEmpty()
        if (raw.isEmpty() || raw.startsWith("data:") || raw.startsWith("blob:")) return

        val clean = raw.substringBefore('#')
        val lower = clean.lowercase()

        val kind = when {
            lower.contains(".m3u8") || mime?.contains("mpegurl", true) == true -> "HLS"
            lower.contains(".mpd") || mime?.contains("dash", true) == true -> "DASH"
            mime?.startsWith("video/", true) == true -> "VIDEO"
            mime?.startsWith("audio/", true) == true -> "AUDIO"
            lower.endsWith(".mp4") || lower.contains(".mp4?") -> "VIDEO"
            lower.endsWith(".webm") || lower.contains(".webm?") -> "VIDEO"
            lower.endsWith(".mkv") || lower.contains(".mkv?") -> "VIDEO"
            lower.endsWith(".m3u") -> "HLS"
            lower.endsWith(".mp3") || lower.contains(".mp3?") -> "AUDIO"
            lower.endsWith(".m4a") || lower.contains(".m4a?") -> "AUDIO"
            lower.endsWith(".aac") || lower.contains(".aac?") -> "AUDIO"
            else -> return
        }

        if (found.size < 100 || found.containsKey(clean)) {
            val detectedMime = mime?.substringBefore(';')?.trim()?.takeIf {
                it.startsWith("video/", true) ||
                    it.startsWith("audio/", true) ||
                    it.contains("mpegurl", true) ||
                    it.contains("dash", true)
            }
            found[clean] = SniffedMedia(clean, kind, detectedMime)
        }
    }

    fun snapshot(): List<SniffedMedia> =
        found.values.toList()

    fun clear() = found.clear()
}
