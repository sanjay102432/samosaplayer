package com.samosa.player.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.samosa.player.data.LocalMedia
import com.samosa.player.databinding.ItemMediaGridBinding
import com.samosa.player.util.Formatters
import com.samosa.player.util.ThumbnailLoader

class MediaGridAdapter(
    private val onClick: (LocalMedia) -> Unit,
    private val onLongClick: (LocalMedia, View) -> Unit,
    private val onSelectionChanged: (() -> Unit)? = null
) : RecyclerView.Adapter<MediaGridAdapter.Holder>() {

    private val items = ArrayList<LocalMedia>()
    private val selected = LinkedHashSet<Long>()
    var selectionMode: Boolean = false
        private set

    fun submit(list: List<LocalMedia>) {
        items.clear()
        items.addAll(list)
        selected.retainAll(items.map { it.id }.toSet())
        notifyDataSetChanged()
    }

    fun enterSelection(preselected: LocalMedia? = null) {
        selectionMode = true
        selected.clear()
        preselected?.let { selected.add(it.id) }
        notifyDataSetChanged()
        onSelectionChanged?.invoke()
    }

    fun exitSelection() {
        selectionMode = false
        selected.clear()
        notifyDataSetChanged()
        onSelectionChanged?.invoke()
    }

    fun toggle(media: LocalMedia) {
        if (!selected.add(media.id)) selected.remove(media.id)
        notifyDataSetChanged()
        onSelectionChanged?.invoke()
    }

    fun selectAll() {
        selected.clear()
        selected.addAll(items.map { it.id })
        notifyDataSetChanged()
        onSelectionChanged?.invoke()
    }

    fun invertSelection() {
        val next = items.map { it.id }.toSet() - selected
        selected.clear()
        selected.addAll(next)
        notifyDataSetChanged()
        onSelectionChanged?.invoke()
    }

    fun selectedItems(): List<LocalMedia> = items.filter { selected.contains(it.id) }

    fun selectedCount(): Int = selected.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(ItemMediaGridBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(items[position])

    override fun getItemCount(): Int = items.size

    inner class Holder(private val binding: ItemMediaGridBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(media: LocalMedia) {
            binding.title.text = media.title
            binding.duration.text = Formatters.duration(media.durationMs)
            binding.subtitle.text = Formatters.size(media.sizeBytes)
            ThumbnailLoader.load(binding.thumb, media)
            binding.checkbox.visibility = if (selectionMode) View.VISIBLE else View.GONE
            binding.checkbox.isChecked = selected.contains(media.id)
            binding.root.setOnClickListener {
                val position = bindingAdapterPosition
                if (position == RecyclerView.NO_POSITION) return@setOnClickListener
                if (selectionMode) toggle(items[position]) else onClick(items[position])
            }
            binding.root.setOnLongClickListener {
                val position = bindingAdapterPosition
                if (position == RecyclerView.NO_POSITION) return@setOnLongClickListener false
                if (selectionMode) toggle(items[position]) else onLongClick(items[position], binding.root)
                true
            }
            binding.checkbox.setOnClickListener {
                val position = bindingAdapterPosition
                if (position != RecyclerView.NO_POSITION) toggle(items[position])
            }
        }
    }
}
