package com.samosa.player.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.samosa.player.R
import com.samosa.player.data.MediaFolder
import com.samosa.player.databinding.ItemFolderBinding
import com.samosa.player.util.ThumbnailLoader

class FolderAdapter(
    private val onClick: (MediaFolder) -> Unit
) : ListAdapter<MediaFolder, FolderAdapter.Holder>(DIFF) {

    fun submit(list: List<MediaFolder>) = submitList(list)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(ItemFolderBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(getItem(position))

    inner class Holder(private val binding: ItemFolderBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(folder: MediaFolder) {
            val ctx = binding.root.context
            binding.name.text = folder.name
            binding.meta.text = ctx.resources.getQuantityString(R.plurals.videos_total, folder.count, folder.count)
            if (folder.cover.toString().isNotEmpty()) {
                ThumbnailLoader.load(binding.cover, folder.cover, R.drawable.ic_folder)
            }
            binding.root.setOnClickListener {
                val pos = bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) onClick(getItem(pos))
            }
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<MediaFolder>() {
            override fun areItemsTheSame(oldItem: MediaFolder, newItem: MediaFolder) =
                oldItem.bucketId == newItem.bucketId

            override fun areContentsTheSame(oldItem: MediaFolder, newItem: MediaFolder) =
                oldItem.bucketId == newItem.bucketId &&
                    oldItem.name == newItem.name &&
                    oldItem.count == newItem.count &&
                    oldItem.cover == newItem.cover
        }
    }
}
