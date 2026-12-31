package com.samosa.player.data

import android.net.Uri

data class LocalMedia(
    val id: Long,
    val uri: Uri,
    val title: String,
    val durationMs: Long,
    val sizeBytes: Long,
    val mimeType: String?,
    val isVideo: Boolean,
    val bucketId: Long = 0L,
    val bucketName: String? = null,
    val dateAdded: Long = 0L,
    val album: String? = null,
    val artist: String? = null,
    val width: Int = 0,
    val height: Int = 0,
    val albumId: Long = 0L
)

data class MediaFolder(
    val bucketId: Long,
    val name: String,
    val count: Int,
    val cover: Uri,
    val subtitle: String? = null,
    val isPrivate: Boolean = false,
    val isRecent: Boolean = false,
    val isDirectories: Boolean = false
)
