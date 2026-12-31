package com.samosa.player.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.samosa.player.R
import com.samosa.player.data.LocalMedia
import com.samosa.player.databinding.ItemSongBinding
import com.samosa.player.util.Formatters
import com.samosa.player.util.ThumbnailLoader

class SongAdapter(
    private val onClick: (LocalMedia, View) -> Unit,
    private val onLongClick: (LocalMedia, View) -> Unit,
    private val onMenu: (LocalMedia, View) -> Unit
) : ListAdapter<LocalMedia, SongAdapter.Holder>(DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(ItemSongBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(getItem(position))

    inner class Holder(private val binding: ItemSongBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(media: LocalMedia) {
            val ctx = binding.root.context
            binding.title.text = media.title
            val artist = media.artist?.takeIf { it.isNotBlank() && it != "<unknown>" }
            binding.artist.text = artist ?: ctx.getString(R.string.unknown_artist_label)
            binding.duration.text = Formatters.duration(media.durationMs)
            ThumbnailLoader.loadAudio(binding.art, media, R.drawable.ic_music)
            binding.root.setOnClickListener {
                val pos = bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) onClick(getItem(pos), binding.root)
            }
            binding.root.setOnLongClickListener {
                val pos = bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) onLongClick(getItem(pos), binding.root)
                true
            }
            binding.menu.setOnClickListener {
                val pos = bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) onMenu(getItem(pos), binding.menu)
            }
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<LocalMedia>() {
            override fun areItemsTheSame(oldItem: LocalMedia, newItem: LocalMedia) =
                oldItem.id == newItem.id && oldItem.uri == newItem.uri

            override fun areContentsTheSame(oldItem: LocalMedia, newItem: LocalMedia) =
                oldItem == newItem
        }
    }
}
