package com.samosa.player.ui

import android.annotation.SuppressLint
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.samosa.player.R
import com.samosa.player.data.LocalMedia
import com.samosa.player.data.PlaylistStore
import com.samosa.player.databinding.ItemPlaylistBinding
import com.samosa.player.databinding.ItemPlaylistMediaBinding
import com.samosa.player.util.Formatters
import com.samosa.player.util.ThumbnailLoader

/** Row in the playlists overview: artwork, name and media count. */
class PlaylistAdapter(
    private val onClick: (PlaylistStore.Playlist) -> Unit,
    private val onMenu: (PlaylistStore.Playlist, View) -> Unit
) : ListAdapter<PlaylistStore.Playlist, PlaylistAdapter.Holder>(DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(ItemPlaylistBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(getItem(position))

    inner class Holder(private val binding: ItemPlaylistBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(playlist: PlaylistStore.Playlist) {
            val ctx = binding.root.context
            binding.name.text = playlist.name
            binding.count.text = PlaylistPicker.itemCountLabel(ctx, playlist.items.size)
            val cover = playlist.items.firstOrNull()
            if (cover == null) {
                binding.art.setImageResource(R.drawable.ic_playlist)
            } else if (cover.isVideo) {
                ThumbnailLoader.load(binding.art, cover)
            } else {
                ThumbnailLoader.loadAudio(binding.art, cover, R.drawable.ic_music)
            }
            binding.root.setOnClickListener {
                val pos = bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) onClick(getItem(pos))
            }
            binding.root.setOnLongClickListener {
                val pos = bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) onMenu(getItem(pos), binding.menu)
                true
            }
            binding.menu.setOnClickListener {
                val pos = bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) onMenu(getItem(pos), binding.menu)
            }
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<PlaylistStore.Playlist>() {
            override fun areItemsTheSame(
                oldItem: PlaylistStore.Playlist,
                newItem: PlaylistStore.Playlist
            ) = oldItem.id == newItem.id

            override fun areContentsTheSame(
                oldItem: PlaylistStore.Playlist,
                newItem: PlaylistStore.Playlist
            ) = oldItem.name == newItem.name &&
                oldItem.items.size == newItem.items.size &&
                oldItem.items.firstOrNull()?.uri == newItem.items.firstOrNull()?.uri
        }
    }
}

/** Reorderable media row inside a playlist. */
class PlaylistMediaAdapter(
    private val onClick: (LocalMedia) -> Unit,
    private val onRemove: (LocalMedia) -> Unit,
    private val onMenu: (LocalMedia, View) -> Unit
) : RecyclerView.Adapter<PlaylistMediaAdapter.Holder>() {

    private val items = ArrayList<LocalMedia>()
    var dragListener: ((RecyclerView.ViewHolder) -> Unit)? = null

    fun submit(list: List<LocalMedia>) {
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }

    fun currentItems(): List<LocalMedia> = ArrayList(items)

    fun move(from: Int, to: Int) {
        if (from !in items.indices || to !in items.indices) return
        val moved = items.removeAt(from)
        items.add(to, moved)
        notifyItemMoved(from, to)
    }

    fun remove(media: LocalMedia) {
        val index = items.indexOfFirst { it.uri == media.uri }
        if (index < 0) return
        items.removeAt(index)
        notifyItemRemoved(index)
    }

    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(ItemPlaylistMediaBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(items[position])

    inner class Holder(private val binding: ItemPlaylistMediaBinding) :
        RecyclerView.ViewHolder(binding.root) {

        @SuppressLint("ClickableViewAccessibility")
        fun bind(media: LocalMedia) {
            val ctx = binding.root.context
            binding.title.text = media.title
            binding.meta.text = meta(ctx, media)
            binding.duration.text = Formatters.duration(media.durationMs)
            if (media.isVideo) {
                ThumbnailLoader.load(binding.thumb, media)
            } else {
                ThumbnailLoader.loadAudio(binding.thumb, media, R.drawable.ic_music)
            }
            binding.root.setOnClickListener {
                val pos = bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) onClick(items[pos])
            }
            binding.root.setOnLongClickListener {
                val pos = bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) onMenu(items[pos], binding.remove)
                true
            }
            binding.remove.setOnClickListener {
                val pos = bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) onRemove(items[pos])
            }
            binding.dragHandle.setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN) dragListener?.invoke(this)
                false
            }
        }

        private fun meta(ctx: android.content.Context, media: LocalMedia): String {
            if (!media.isVideo) {
                val artist = media.artist?.takeIf { it.isNotBlank() && it != "<unknown>" }
                if (artist != null) return artist
                return ctx.getString(R.string.unknown_artist_label)
            }
            return VideoListAdapter.metadata(ctx, media)
        }
    }
}
