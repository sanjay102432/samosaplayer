package com.samosa.player.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.samosa.player.data.LocalMedia
import com.samosa.player.databinding.ItemVideoBinding
import com.samosa.player.util.Formatters
import com.samosa.player.util.ThumbnailLoader

/** Dense list row: 16:9 thumbnail, duration, filename, metadata, resume progress and three-dot menu. */
class VideoListAdapter(
    private val resumeLookup: (LocalMedia) -> Long,
    private val onClick: (LocalMedia, View) -> Unit,
    private val onLongClick: (LocalMedia, View) -> Unit,
    private val onMenu: (LocalMedia, View) -> Unit
) : ListAdapter<LocalMedia, VideoListAdapter.Holder>(DIFF) {

    var selectionMode: Boolean = false
        private set
    private var selectedUris: Set<String> = emptySet()

    fun setSelection(mode: Boolean, selected: Set<String>) {
        if (selectionMode == mode && selectedUris == selected) return
        selectionMode = mode
        selectedUris = selected
        notifyItemRangeChanged(0, itemCount)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(ItemVideoBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(getItem(position))

    inner class Holder(private val binding: ItemVideoBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(media: LocalMedia) {
            val ctx = binding.root.context
            binding.title.text = media.title
            binding.meta.text = metadata(ctx, media)
            binding.duration.text = Formatters.duration(media.durationMs)
            ThumbnailLoader.load(binding.thumb, media)
            val resume = resumeLookup(media)
            if (resume > 0L && media.durationMs > 0L) {
                binding.progress.visibility = View.VISIBLE
                binding.progress.progress = ((resume * 100L) / media.durationMs).toInt().coerceIn(0, 100)
            } else {
                binding.progress.visibility = View.GONE
            }
            binding.root.isActivated = selectionMode && selectedUris.contains(media.uri.toString())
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
        val DIFF = object : DiffUtil.ItemCallback<LocalMedia>() {
            override fun areItemsTheSame(oldItem: LocalMedia, newItem: LocalMedia) =
                oldItem.id == newItem.id && oldItem.uri == newItem.uri

            override fun areContentsTheSame(oldItem: LocalMedia, newItem: LocalMedia) =
                oldItem == newItem
        }

        fun metadata(ctx: android.content.Context, media: LocalMedia): String {
            val parts = ArrayList<String>()
            if (media.width > 0 && media.height > 0) parts.add("${media.width}×${media.height}")
            val size = Formatters.size(media.sizeBytes)
            if (size.isNotEmpty()) parts.add(size)
            return parts.joinToString(" · ")
        }
    }
}
