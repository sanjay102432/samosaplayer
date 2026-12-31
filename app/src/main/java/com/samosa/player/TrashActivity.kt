package com.samosa.player

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.PopupMenu
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.samosa.player.data.TrashStore
import com.samosa.player.databinding.ActivityTrashBinding
import com.samosa.player.databinding.ItemTrashBinding
import com.samosa.player.util.Formatters
import com.samosa.player.util.ThemeManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class TrashActivity : AppCompatActivity() {

    companion object {
        fun intent(context: Context): Intent = Intent(context, TrashActivity::class.java)
    }

    private lateinit var binding: ActivityTrashBinding
    private val adapter = TrashAdapter { item, anchor -> showMenu(item, anchor) }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.apply(this)
        super.onCreate(savedInstanceState)
        binding = ActivityTrashBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.toolbar.setNavigationOnClickListener { finish() }
        binding.recycler.layoutManager = LinearLayoutManager(this)
        binding.recycler.adapter = adapter

        binding.emptyTrash.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.empty_trash_action)
                .setMessage(R.string.empty_trash_confirm)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.delete) { _, _ ->
                    lifecycleScope.launch {
                        withContext(Dispatchers.IO) { TrashStore.empty(this@TrashActivity) }
                        refresh()
                    }
                }
                .show()
        }

        refresh()
    }

    override fun onResume() {
        super.onResume()
        if (::binding.isInitialized) refresh()
    }

    private fun refresh() {
        lifecycleScope.launch {
            val items = withContext(Dispatchers.IO) { TrashStore.list(this@TrashActivity) }
            adapter.submit(items)
            val empty = items.isEmpty()
            binding.emptyContainer.visibility = if (empty) View.VISIBLE else View.GONE
            binding.bottomBar.visibility = if (empty) View.GONE else View.VISIBLE
            val total = items.sumOf { it.size }
            binding.trashMeta.text = getString(R.string.items_count, items.size) +
                "  •  " + Formatters.size(total)
        }
    }

    private fun showMenu(item: TrashStore.Item, anchor: View) {
        val popup = PopupMenu(this, anchor)
        popup.menu.add(0, 1, 0, R.string.restore)
        popup.menu.add(0, 2, 1, R.string.delete_permanently)
        popup.setOnMenuItemClickListener { menuItem ->
            when (menuItem.itemId) {
                1 -> {
                    lifecycleScope.launch {
                        val ok = withContext(Dispatchers.IO) {
                            TrashStore.restore(this@TrashActivity, item)
                        }
                        Toast.makeText(
                            this@TrashActivity,
                            if (ok) R.string.item_restored else R.string.error,
                            Toast.LENGTH_SHORT
                        ).show()
                        refresh()
                    }
                    true
                }
                2 -> {
                    MaterialAlertDialogBuilder(this)
                        .setTitle(R.string.delete_permanently)
                        .setMessage(R.string.delete_forever_confirm)
                        .setNegativeButton(R.string.cancel, null)
                        .setPositiveButton(R.string.delete) { _, _ ->
                            TrashStore.deletePermanently(this, item)
                            refresh()
                        }
                        .show()
                    true
                }
                else -> false
            }
        }
        popup.show()
    }

    private class TrashAdapter(
        private val onMenu: (TrashStore.Item, View) -> Unit
    ) : RecyclerView.Adapter<TrashAdapter.Holder>() {

        private val items = ArrayList<TrashStore.Item>()

        fun submit(list: List<TrashStore.Item>) {
            items.clear()
            items.addAll(list)
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
            Holder(ItemTrashBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(items[position])

        override fun getItemCount(): Int = items.size

        inner class Holder(private val binding: ItemTrashBinding) :
            RecyclerView.ViewHolder(binding.root) {

            fun bind(item: TrashStore.Item) {
                binding.name.text = item.name
                val days = if (item.daysLeft <= 0) {
                    binding.root.context.getString(R.string.trash_expires_today)
                } else {
                    binding.root.context.getString(R.string.trash_days_left, item.daysLeft)
                }
                binding.meta.text = Formatters.size(item.size) + "  •  " + days
                binding.icon.setImageResource(if (item.video) R.drawable.ic_video else R.drawable.ic_music)
                binding.menu.setOnClickListener { anchor ->
                    val position = bindingAdapterPosition
                    if (position != RecyclerView.NO_POSITION) onMenu(items[position], anchor)
                }
            }
        }
    }
}
