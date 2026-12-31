package com.samosa.player.ui

import android.app.Activity
import android.content.Context
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast
import androidx.fragment.app.FragmentManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.samosa.player.R
import com.samosa.player.data.LocalMedia
import com.samosa.player.data.PlaylistStore

object PlaylistPicker {

    /**
     * Lets the user add one or more media items to an existing playlist or create a new one.
     */
    fun show(
        activity: Activity,
        manager: FragmentManager,
        media: List<LocalMedia>,
        onDone: ((String) -> Unit)? = null
    ) {
        if (media.isEmpty()) return
        val app = activity.applicationContext
        val actions = ArrayList<ActionSheet.Action>()
        PlaylistStore.playlists(app).forEach { playlist ->
            actions.add(
                ActionSheet.Action(
                    icon = R.drawable.ic_playlist,
                    title = playlist.name,
                    subtitle = itemCountLabel(activity, playlist.items.size)
                ) {
                    val added = PlaylistStore.addToPlaylist(app, playlist.id, media)
                    if (added > 0) {
                        val msg = if (media.size == 1) {
                            activity.getString(R.string.added_to_named_playlist, playlist.name)
                        } else {
                            activity.getString(R.string.playlist_added_count, added)
                        }
                        Toast.makeText(app, msg, Toast.LENGTH_SHORT).show()
                        onDone?.invoke(playlist.name)
                    } else {
                        Toast.makeText(
                            app,
                            activity.getString(R.string.already_in_named_playlist, playlist.name),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            )
        }
        actions.add(
            ActionSheet.Action(
                icon = R.drawable.ic_playlist_add,
                title = activity.getString(R.string.new_playlist)
            ) {
                promptNewPlaylist(activity, media, onDone)
            }
        )
        ActionSheet.show(manager, activity.getString(R.string.add_to_playlist_title), actions)
    }

    private fun promptNewPlaylist(
        activity: Activity,
        media: List<LocalMedia>,
        onDone: ((String) -> Unit)?
    ) {
        val density = activity.resources.displayMetrics.density
        val pad = (20 * density).toInt()
        val input = EditText(activity).apply {
            hint = activity.getString(R.string.playlist_name_hint)
            isSingleLine = true
            setPadding(pad / 2, pad / 2, pad / 2, pad / 2)
        }
        val container = FrameLayout(activity).apply {
            setPadding(pad / 2, pad / 4, pad / 2, 0)
            addView(
                input,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.new_playlist)
            .setView(container)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.create) { _, _ ->
                val name = input.text?.toString()?.trim().orEmpty()
                if (name.isEmpty()) {
                    Toast.makeText(activity, R.string.playlist_name_hint, Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val app = activity.applicationContext
                val playlist = PlaylistStore.createPlaylist(app, name)
                PlaylistStore.addToPlaylist(app, playlist.id, media)
                Toast.makeText(
                    app,
                    activity.getString(R.string.added_to_named_playlist, playlist.name),
                    Toast.LENGTH_SHORT
                ).show()
                onDone?.invoke(playlist.name)
            }
            .show()
    }

    fun itemCountLabel(context: Context, count: Int): String =
        if (count == 1) context.getString(R.string.item_count_one)
        else context.getString(R.string.item_count, count)
}
