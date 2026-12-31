package com.samosa.player.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.samosa.player.R
import com.samosa.player.databinding.ItemDownloadBinding
import com.samosa.player.download.DownloadItem

/** Download row: filename, live progress/status and the actions valid for the current state. */
class DownloadAdapter(
    private val onOpen: (DownloadItem) -> Unit,
    private val onCancel: (DownloadItem) -> Unit,
    private val onRetry: (DownloadItem) -> Unit,
    private val onRemove: (DownloadItem) -> Unit
) : ListAdapter<DownloadItem, DownloadAdapter.Holder>(DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(ItemDownloadBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(getItem(position))

    inner class Holder(private val binding: ItemDownloadBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(item: DownloadItem) {
            val ctx = binding.root.context
            binding.title.text = item.title
            binding.status.text = item.statusText
            val statusColor = when {
                item.isComplete -> R.color.color_success
                item.isFailed -> R.color.color_error
                else -> 0
            }
            binding.status.setTextColor(
                if (statusColor != 0) ContextCompat.getColor(ctx, statusColor)
                else resolveAttrColor(ctx, com.google.android.material.R.attr.colorOnSurfaceVariant)
            )

            if (item.isActive) {
                binding.progress.visibility = View.VISIBLE
                if (item.state == android.app.DownloadManager.STATUS_RUNNING && item.total > 0L) {
                    binding.progress.isIndeterminate = false
                    binding.progress.progress = item.progress
                } else {
                    binding.progress.isIndeterminate = true
                }
            } else {
                binding.progress.visibility = View.GONE
                binding.progress.isIndeterminate = false
            }

            binding.root.setOnClickListener {
                val pos = bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) {
                    val current = getItem(pos)
                    if (current.isComplete) onOpen(current)
                }
            }

            when {
                item.isComplete -> {
                    setupAction(R.drawable.ic_play, R.string.download_action_open) { onOpen(item) }
                    binding.remove.visibility = View.VISIBLE
                    binding.remove.setOnClickListener { onRemove(item) }
                }
                item.isActive -> {
                    setupAction(R.drawable.ic_close, R.string.cancel) { onCancel(item) }
                    binding.remove.visibility = View.GONE
                    binding.remove.setOnClickListener(null)
                }
                item.isFailed -> {
                    if (!item.url.isNullOrBlank()) {
                        setupAction(R.drawable.ic_refresh, R.string.download_retry) { onRetry(item) }
                    } else {
                        binding.actionButton.visibility = View.GONE
                        binding.actionButton.setOnClickListener(null)
                    }
                    binding.remove.visibility = View.VISIBLE
                    binding.remove.setOnClickListener { onRemove(item) }
                }
                else -> {
                    binding.actionButton.visibility = View.GONE
                    binding.actionButton.setOnClickListener(null)
                    binding.remove.visibility = View.VISIBLE
                    binding.remove.setOnClickListener { onRemove(item) }
                }
            }
        }

        private fun setupAction(icon: Int, description: Int, onClick: () -> Unit) {
            binding.actionButton.visibility = View.VISIBLE
            binding.actionButton.setImageResource(icon)
            binding.actionButton.contentDescription = binding.root.context.getString(description)
            binding.actionButton.setOnClickListener { onClick() }
        }

        private fun resolveAttrColor(ctx: android.content.Context, attr: Int): Int {
            val tv = android.util.TypedValue()
            ctx.theme.resolveAttribute(attr, tv, true)
            return if (tv.resourceId != 0) ContextCompat.getColor(ctx, tv.resourceId) else tv.data
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<DownloadItem>() {
            override fun areItemsTheSame(oldItem: DownloadItem, newItem: DownloadItem) =
                oldItem.id == newItem.id

            override fun areContentsTheSame(oldItem: DownloadItem, newItem: DownloadItem) =
                oldItem == newItem
        }
    }
}
