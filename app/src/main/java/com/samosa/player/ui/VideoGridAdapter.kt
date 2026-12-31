package com.samosa.player.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.samosa.player.data.LocalMedia
import com.samosa.player.databinding.ItemVideoGridBinding
import com.samosa.player.util.Formatters
import com.samosa.player.util.ThumbnailLoader

/** Two-column grid card: 16:9 thumbnail with duration badge, title and metadata. */
class VideoGridAdapter(
    private val resumeLookup: (LocalMedia) -> Long,
    private val onClick: (LocalMedia, View) -> Unit,
    private val onLongClick: (LocalMedia, View) -> Unit
) : ListAdapter<LocalMedia, VideoGridAdapter.Holder>(VideoListAdapter.DIFF) {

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
        Holder(ItemVideoGridBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(getItem(position))

    inner class Holder(private val binding: ItemVideoGridBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(media: LocalMedia) {
            val ctx = binding.root.context
            val dm = ctx.resources.displayMetrics
            val thumbWidth = ((dm.widthPixels - 48f * dm.density) / 2f).toInt().coerceAtLeast(1)
            val lp = binding.thumbContainer.layoutParams
            val targetHeight = (thumbWidth * 9 / 16)
            if (lp.height != targetHeight) {
                lp.height = targetHeight
                binding.thumbContainer.layoutParams = lp
            }
            binding.title.text = media.title
            binding.meta.text = VideoListAdapter.metadata(ctx, media)
            binding.duration.text = Formatters.duration(media.durationMs)
            ThumbnailLoader.load(binding.thumb, media)
            val resume = resumeLookup(media)
            if (resume > 0L && media.durationMs > 0L) {
                binding.progress.visibility = View.VISIBLE
                binding.progress.progress = ((resume * 100L) / media.durationMs).toInt().coerceIn(0, 100)
            } else {
                binding.progress.visibility = View.GONE
            }
            val selected = selectionMode && selectedUris.contains(media.uri.toString())
            binding.root.isActivated = selected
            binding.check.visibility = if (selected) View.VISIBLE else View.GONE
            binding.root.setOnClickListener {
                val pos = bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) onClick(getItem(pos), binding.root)
            }
            binding.root.setOnLongClickListener {
                val pos = bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) onLongClick(getItem(pos), binding.root)
                true
            }
        }
    }
}
