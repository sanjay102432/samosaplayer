package com.samosa.player.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.samosa.player.data.LocalMedia
import com.samosa.player.databinding.ItemMediaBinding
import com.samosa.player.util.Formatters
import com.samosa.player.util.ThumbnailLoader

class MediaAdapter(
    private val onClick: (LocalMedia) -> Unit,
    private val onLongClick: ((LocalMedia, View) -> Unit)? = null,
    private val onMenu: ((LocalMedia, View) -> Unit)? = null,
    private val onSelectionChanged: (() -> Unit)? = null
) : RecyclerView.Adapter<MediaAdapter.Holder>() {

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
        val all = items.map { it.id }.toSet()
        val next = all - selected
        selected.clear()
        selected.addAll(next)
        notifyDataSetChanged()
        onSelectionChanged?.invoke()
    }

    fun selectedItems(): List<LocalMedia> = items.filter { selected.contains(it.id) }

    fun selectedCount(): Int = selected.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(ItemMediaBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(items[position])

    override fun getItemCount(): Int = items.size

    inner class Holder(private val binding: ItemMediaBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(media: LocalMedia) {
            binding.title.text = media.title
            binding.duration.text = Formatters.duration(media.durationMs)
            val size = Formatters.size(media.sizeBytes)
            (binding.thumb.parent as View).visibility = if (media.isVideo) View.VISIBLE else View.GONE
            binding.subtitle.text = if (media.isVideo) "" else Formatters.duration(media.durationMs)
            binding.subtitle.visibility = if (media.isVideo) View.GONE else View.VISIBLE
            ThumbnailLoader.load(binding.thumb, media)

            binding.checkbox.visibility = if (selectionMode) View.VISIBLE else View.GONE
            binding.size.visibility = if (selectionMode) View.VISIBLE else View.GONE
            binding.size.text = size
            binding.menu.visibility = if (selectionMode) View.GONE else View.VISIBLE
            binding.checkbox.isChecked = selected.contains(media.id)

            binding.root.setOnClickListener {
                val position = bindingAdapterPosition
                if (position == RecyclerView.NO_POSITION) return@setOnClickListener
                if (selectionMode) toggle(items[position]) else onClick(items[position])
            }
            binding.root.setOnLongClickListener {
                val position = bindingAdapterPosition
                if (position == RecyclerView.NO_POSITION) return@setOnLongClickListener false
                if (selectionMode) {
                    toggle(items[position])
                } else {
                    onLongClick?.invoke(items[position], binding.root)
                }
                true
            }
            binding.checkbox.setOnClickListener {
                val position = bindingAdapterPosition
                if (position != RecyclerView.NO_POSITION) toggle(items[position])
            }
            binding.menu.setOnClickListener { anchor ->
                val position = bindingAdapterPosition
                if (position != RecyclerView.NO_POSITION) onMenu?.invoke(items[position], anchor)
            }
        }
    }
}
