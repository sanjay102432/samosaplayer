package com.samosa.player.ui

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.samosa.player.R
import com.samosa.player.data.FavoriteStore
import com.samosa.player.data.LocalMedia
import com.samosa.player.data.PrivateStore
import com.samosa.player.data.TrashStore
import com.samosa.player.player.PlayerActivity
import com.samosa.player.util.Formatters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Shared contextual menu for a single video or song item.
 * Uses the same bottom sheet everywhere (Videos, Music, folder, search and playlist screens).
 */
object MediaActions {

    fun show(fragment: Fragment, media: LocalMedia, onChanged: () -> Unit = {}) {
        val activity = fragment.requireActivity()
        val app = activity.applicationContext
        val favorite = FavoriteStore.isFavorite(app, media.uri)
        val actions = listOf(
            ActionSheet.Action(R.drawable.ic_play, activity.getString(R.string.action_play)) {
                fragment.startActivity(
                    PlayerActivity.intent(
                        activity,
                        media.uri,
                        media.title,
                        media.isVideo,
                        listOf(media)
                    )
                )
            },
            ActionSheet.Action(
                R.drawable.ic_playlist_add,
                activity.getString(R.string.add_to_playlist_title)
            ) {
                PlaylistPicker.show(activity, fragment.parentFragmentManager, listOf(media)) { onChanged() }
            },
            ActionSheet.Action(
                R.drawable.ic_favorite,
                activity.getString(if (favorite) R.string.remove_favorite else R.string.favorite)
            ) {
                val added = FavoriteStore.toggle(app, media)
                Toast.makeText(
                    app,
                    if (added) R.string.favorite_added else R.string.favorite_removed,
                    Toast.LENGTH_SHORT
                ).show()
                onChanged()
            },
            ActionSheet.Action(R.drawable.ic_share, activity.getString(R.string.share)) {
                share(activity, media)
            },
            ActionSheet.Action(R.drawable.ic_info, activity.getString(R.string.details)) {
                details(activity, media)
            },
            ActionSheet.Action(R.drawable.ic_lock, activity.getString(R.string.move_to_private)) {
                fragment.lifecycleScope.launch {
                    val ok = withContext(Dispatchers.IO) { PrivateStore.moveToPrivate(app, media) }
                    Toast.makeText(
                        app,
                        if (ok) R.string.moved_to_private else R.string.move_failed,
                        Toast.LENGTH_SHORT
                    ).show()
                    if (ok) onChanged()
                }
            },
            ActionSheet.Action(
                R.drawable.ic_trash,
                activity.getString(R.string.move_to_trash),
                destructive = true
            ) {
                confirmTrash(fragment, media, onChanged)
            }
        )
        ActionSheet.show(fragment.parentFragmentManager, media.title, actions)
    }

    private fun share(activity: android.app.Activity, media: LocalMedia) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = media.mimeType ?: if (media.isVideo) "video/*" else "audio/*"
            putExtra(Intent.EXTRA_STREAM, media.uri)
            putExtra(Intent.EXTRA_SUBJECT, media.title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { activity.startActivity(Intent.createChooser(intent, activity.getString(R.string.share))) }
            .onFailure { Toast.makeText(activity, R.string.no_app, Toast.LENGTH_SHORT).show() }
    }

    private fun details(activity: android.app.Activity, media: LocalMedia) {
        val lines = ArrayList<String>()
        lines.add(media.title)
        lines.add(activity.getString(R.string.duration_label) + ": " + Formatters.duration(media.durationMs))
        val size = Formatters.size(media.sizeBytes)
        if (size.isNotEmpty()) lines.add(activity.getString(R.string.file_size_label) + ": " + size)
        if (media.isVideo && media.width > 0 && media.height > 0) {
            lines.add(
                activity.getString(R.string.resolution_label) + ": " +
                    media.width + " × " + media.height
            )
        }
        if (!media.artist.isNullOrBlank() && media.artist != "<unknown>") {
            lines.add(activity.getString(R.string.artist) + ": " + media.artist)
        }
        if (!media.album.isNullOrBlank()) {
            lines.add(activity.getString(R.string.album) + ": " + media.album)
        }
        val location = if (media.uri.scheme == "file") media.uri.path else media.uri.toString()
        if (!location.isNullOrBlank()) lines.add(activity.getString(R.string.location_label) + ": " + location)
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.details)
            .setMessage(lines.joinToString("\n"))
            .setPositiveButton(R.string.ok, null)
            .show()
    }

    private fun confirmTrash(fragment: Fragment, media: LocalMedia, onChanged: () -> Unit) {
        val activity = fragment.requireActivity()
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.delete_confirm)
            .setMessage(R.string.delete_confirm_desc)
            .setPositiveButton(R.string.delete) { _, _ ->
                fragment.lifecycleScope.launch {
                    val ok = withContext(Dispatchers.IO) {
                        TrashStore.moveToTrash(activity.applicationContext, media)
                    }
                    Toast.makeText(
                        activity.applicationContext,
                        if (ok) R.string.deleted_successfully else R.string.move_failed,
                        Toast.LENGTH_SHORT
                    ).show()
                    if (ok) onChanged()
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    fun openFolder(fragment: Fragment, bucketId: Long, name: String?) {
        fragment.startActivity(
            com.samosa.player.FolderActivity.intent(fragment.requireContext(), bucketId, name)
        )
    }

    fun uriInfo(uri: Uri): String = uri.toString()
}
