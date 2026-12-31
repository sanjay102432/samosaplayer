package com.samosa.player.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.samosa.player.data.LocalMedia
import com.samosa.player.databinding.ItemRecentBinding
import com.samosa.player.util.Formatters
import com.samosa.player.util.ThumbnailLoader

class RecentAdapter(
    private val onClick: (LocalMedia) -> Unit,
    private val onLongClick: (LocalMedia, View) -> Unit
) : RecyclerView.Adapter<RecentAdapter.Holder>() {

    private val items = ArrayList<LocalMedia>()

    fun submit(list: List<LocalMedia>) {
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(ItemRecentBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(items[position])

    override fun getItemCount(): Int = items.size

    inner class Holder(private val binding: ItemRecentBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(media: LocalMedia) {
            ThumbnailLoader.load(binding.thumb, media)
            binding.duration.text = Formatters.duration(media.durationMs)
            binding.progress.progress = 0
            binding.root.setOnClickListener {
                val position = bindingAdapterPosition
                if (position != RecyclerView.NO_POSITION) onClick(items[position])
            }
            binding.root.setOnLongClickListener {
                val position = bindingAdapterPosition
                if (position != RecyclerView.NO_POSITION) onLongClick(items[position], binding.root)
                true
            }
        }
    }
}
