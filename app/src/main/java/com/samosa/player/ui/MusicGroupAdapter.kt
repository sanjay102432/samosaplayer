package com.samosa.player.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.samosa.player.R
import com.samosa.player.data.LocalMedia
import com.samosa.player.databinding.ItemMusicGroupBinding
import com.samosa.player.util.ThumbnailLoader

/** An album, artist or folder grouping of songs. */
data class MusicGroup(
    val key: String,
    val title: String,
    val subtitle: String?,
    val kind: Kind,
    val songs: List<LocalMedia>
) {
    enum class Kind(val placeholder: Int) {
        ALBUM(R.drawable.ic_album),
        ARTIST(R.drawable.ic_person),
        FOLDER(R.drawable.ic_folder)
    }
}

class MusicGroupAdapter(
    private val onClick: (MusicGroup) -> Unit
) : ListAdapter<MusicGroup, MusicGroupAdapter.Holder>(DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(ItemMusicGroupBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(getItem(position))

    inner class Holder(private val binding: ItemMusicGroupBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(group: MusicGroup) {
            val ctx = binding.root.context
            binding.title.text = group.title
            binding.subtitle.text = group.subtitle ?: ctx.resources.getQuantityString(
                R.plurals.songs_total, group.songs.size, group.songs.size
            )
            val first = group.songs.firstOrNull()
            if (first != null) {
                if (group.kind == MusicGroup.Kind.ALBUM && first.albumId > 0L) {
                    ThumbnailLoader.loadAlbum(binding.art, first.albumId, group.title)
                } else {
                    ThumbnailLoader.loadAudio(binding.art, first, group.kind.placeholder)
                }
            } else {
                binding.art.setImageResource(group.kind.placeholder)
            }
            binding.root.setOnClickListener {
                val pos = bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) onClick(getItem(pos))
            }
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<MusicGroup>() {
            override fun areItemsTheSame(oldItem: MusicGroup, newItem: MusicGroup) =
                oldItem.key == newItem.key && oldItem.kind == newItem.kind

            override fun areContentsTheSame(oldItem: MusicGroup, newItem: MusicGroup) =
                oldItem == newItem
        }
    }
}
