package com.samosa.player.ui

import android.net.Uri
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.samosa.player.R
import com.samosa.player.data.HistoryStore
import com.samosa.player.databinding.ItemContinueWatchingBinding
import com.samosa.player.util.Formatters
import com.samosa.player.util.ThumbnailLoader

/** Single compact "Continue watching" card used as the first row of the videos list. */
class ContinueAdapter(
    private val onClick: (HistoryStore.Entry) -> Unit
) : ListAdapter<HistoryStore.Entry, ContinueAdapter.Holder>(DIFF) {

    fun submit(entry: HistoryStore.Entry?) {
        submitList(if (entry == null) emptyList() else listOf(entry))
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(ItemContinueWatchingBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(getItem(position))

    inner class Holder(private val binding: ItemContinueWatchingBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(entry: HistoryStore.Entry) {
            val ctx = binding.root.context
            binding.resumeTitle.text = entry.title
            val remaining = (entry.durationMs - entry.positionMs).coerceAtLeast(0L)
            binding.resumeMeta.text = ctx.getString(R.string.remaining, Formatters.duration(remaining))
            binding.resumeProgress.progress = if (entry.durationMs > 0L) {
                ((entry.positionMs * 100L) / entry.durationMs).toInt().coerceIn(0, 100)
            } else {
                0
            }
            ThumbnailLoader.load(binding.resumeThumb, Uri.parse(entry.uri), R.drawable.ic_video)
            binding.root.setOnClickListener { onClick(entry) }
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<HistoryStore.Entry>() {
            override fun areItemsTheSame(oldItem: HistoryStore.Entry, newItem: HistoryStore.Entry) =
                oldItem.uri == newItem.uri

            override fun areContentsTheSame(oldItem: HistoryStore.Entry, newItem: HistoryStore.Entry) =
                oldItem == newItem
        }
    }
}
