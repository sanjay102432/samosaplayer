package com.samosa.player.ui

import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.samosa.player.MainActivity
import com.samosa.player.R
import com.samosa.player.data.LocalMedia
import com.samosa.player.data.PlaylistStore
import com.samosa.player.databinding.FragmentPlaylistBinding
import com.samosa.player.player.PlayerActivity

class PlaylistFragment : Fragment(R.layout.fragment_playlist), ReloadableTab {

    private var _binding: FragmentPlaylistBinding? = null
    private val binding get() = _binding!!

    private var playlists: List<PlaylistStore.Playlist> = emptyList()
    private var openId: String? = null

    private val playlistAdapter = PlaylistAdapter(
        onClick = { openPlaylist(it.id) },
        onMenu = { playlist, anchor -> showPlaylistMenu(playlist) }
    )

    private val detailAdapter = PlaylistMediaAdapter(
        onClick = { media -> playFrom(media) },
        onRemove = { media -> removeItem(media) },
        onMenu = { media, _ -> showItemMenu(media) }
    )

    private val backCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            closeDetail()
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        _binding = FragmentPlaylistBinding.bind(view)
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, backCallback)

        binding.playlistRecycler.layoutManager = LinearLayoutManager(requireContext())
        binding.playlistRecycler.adapter = playlistAdapter
        binding.playlistRecycler.itemAnimator = null

        binding.detailRecycler.layoutManager = LinearLayoutManager(requireContext())
        binding.detailRecycler.adapter = detailAdapter
        binding.detailRecycler.itemAnimator = null
        attachDragReorder()

        binding.fab.setOnClickListener { promptCreate() }
        binding.stateAction.setOnClickListener { promptCreate() }
        binding.detailBack.setOnClickListener { closeDetail() }
        binding.playAll.setOnClickListener { playAll() }
        binding.detailMore.setOnClickListener { currentPlaylist()?.let { showPlaylistMenu(it) } }

        load()
    }

    override fun onResume() {
        super.onResume()
        if (_binding != null) load()
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (!hidden && _binding != null) load()
    }

    override fun reload() {
        load()
    }

    override fun onDestroyView() {
        binding.playlistRecycler.adapter = null
        binding.detailRecycler.adapter = null
        _binding = null
        super.onDestroyView()
    }

    // ------------------------------------------------------------------ state

    private fun currentPlaylist(): PlaylistStore.Playlist? =
        openId?.let { id -> playlists.firstOrNull { it.id == id } }

    private fun load() {
        val b = _binding ?: return
        val app = requireContext().applicationContext
        playlists = PlaylistStore.playlists(app)
        if (openId != null && playlists.none { it.id == openId }) openId = null
        render()
    }

    private fun render() {
        val b = _binding ?: return
        val open = currentPlaylist()
        if (open == null) {
            openId = null
            backCallback.isEnabled = false
            (activity as? MainActivity)?.setAppBarActionsVisible(true)
            b.detailView.isVisible = false
            val empty = playlists.isEmpty()
            b.stateContainer.isVisible = empty
            b.listView.isVisible = !empty
            b.fab.isVisible = !empty
            playlistAdapter.submitList(playlists)
            return
        }
        backCallback.isEnabled = true
        (activity as? MainActivity)?.setAppBarActionsVisible(false)
        b.stateContainer.isVisible = false
        b.fab.isVisible = false
        b.listView.isVisible = false
        b.detailView.isVisible = true
        b.detailTitle.text = open.name
        b.detailCount.text = PlaylistPicker.itemCountLabel(requireContext(), open.items.size)
        b.playAll.isEnabled = open.items.isNotEmpty()
        b.playAll.alpha = if (open.items.isNotEmpty()) 1f else 0.4f
        detailAdapter.submit(open.items)
    }

    private fun openPlaylist(id: String) {
        openId = id
        render()
        binding.detailRecycler.scrollToPosition(0)
    }

    private fun closeDetail() {
        if (openId == null) return
        openId = null
        render()
    }

    // ------------------------------------------------------------------ drag reorder

    private fun attachDragReorder() {
        val callback = object : ItemTouchHelper.SimpleCallback(
            ItemTouchHelper.UP or ItemTouchHelper.DOWN,
            0
        ) {
            override fun onMove(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder
            ): Boolean {
                val from = viewHolder.bindingAdapterPosition
                val to = target.bindingAdapterPosition
                if (from == RecyclerView.NO_POSITION || to == RecyclerView.NO_POSITION) return false
                detailAdapter.move(from, to)
                return true
            }

            override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) = Unit

            override fun isLongPressDragEnabled(): Boolean = false

            override fun onSelectedChanged(viewHolder: RecyclerView.ViewHolder?, actionState: Int) {
                super.onSelectedChanged(viewHolder, actionState)
                if (actionState == ItemTouchHelper.ACTION_STATE_DRAG) {
                    viewHolder?.itemView?.alpha = 0.6f
                }
            }

            override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
                super.clearView(recyclerView, viewHolder)
                viewHolder.itemView.alpha = 1f
                persistOrder()
            }
        }
        val helper = ItemTouchHelper(callback)
        helper.attachToRecyclerView(binding.detailRecycler)
        detailAdapter.dragListener = { holder -> helper.startDrag(holder) }
    }

    private fun persistOrder() {
        val id = openId ?: return
        PlaylistStore.reorder(requireContext().applicationContext, id, detailAdapter.currentItems())
        playlists = PlaylistStore.playlists(requireContext().applicationContext)
    }

    // ------------------------------------------------------------------ actions

    private fun playFrom(media: LocalMedia) {
        val playlist = currentPlaylist() ?: return
        startActivity(
            PlayerActivity.intent(
                requireContext(),
                media.uri,
                media.title,
                media.isVideo,
                playlist.items
            )
        )
    }

    private fun playAll() {
        val playlist = currentPlaylist() ?: return
        val first = playlist.items.firstOrNull() ?: return
        playFrom(first)
    }

    private fun removeItem(media: LocalMedia) {
        val id = openId ?: return
        val app = requireContext().applicationContext
        if (PlaylistStore.removeFromPlaylist(app, id, media.uri)) {
            detailAdapter.remove(media)
            playlists = PlaylistStore.playlists(app)
            val playlist = currentPlaylist()
            binding.detailCount.text =
                PlaylistPicker.itemCountLabel(requireContext(), playlist?.items?.size ?: 0)
            Toast.makeText(app, R.string.removed_from_named_playlist, Toast.LENGTH_SHORT).show()
        }
    }

    private fun showItemMenu(media: LocalMedia) {
        val actions = listOf(
            ActionSheet.Action(R.drawable.ic_play, getString(R.string.action_play)) {
                playFrom(media)
            },
            ActionSheet.Action(
                R.drawable.ic_playlist_add,
                getString(R.string.add_to_playlist_title)
            ) {
                PlaylistPicker.show(requireActivity(), parentFragmentManager, listOf(media)) {
                    load()
                }
            },
            ActionSheet.Action(
                R.drawable.ic_close,
                getString(R.string.remove_from_playlist),
                destructive = true
            ) {
                removeItem(media)
            }
        )
        ActionSheet.show(parentFragmentManager, media.title, actions)
    }

    private fun showPlaylistMenu(playlist: PlaylistStore.Playlist) {
        val actions = listOf(
            ActionSheet.Action(R.drawable.ic_play, getString(R.string.action_play)) {
                val first = playlist.items.firstOrNull()
                if (first != null) {
                    startActivity(
                        PlayerActivity.intent(
                            requireContext(),
                            first.uri,
                            first.title,
                            first.isVideo,
                            playlist.items
                        )
                    )
                } else {
                    Toast.makeText(requireContext(), R.string.playlist_empty_title, Toast.LENGTH_SHORT)
                        .show()
                }
            },
            ActionSheet.Action(R.drawable.ic_edit, getString(R.string.rename_playlist)) {
                promptRename(playlist)
            },
            ActionSheet.Action(
                R.drawable.ic_trash,
                getString(R.string.delete_playlist),
                destructive = true
            ) {
                confirmDelete(playlist)
            }
        )
        ActionSheet.show(parentFragmentManager, playlist.name, actions)
    }

    // ------------------------------------------------------------------ dialogs

    private fun nameInput(prefill: String): EditText {
        val density = resources.displayMetrics.density
        return EditText(requireContext()).apply {
            hint = getString(R.string.playlist_name_hint)
            isSingleLine = true
            setText(prefill)
            setSelection(prefill.length)
            setBackgroundResource(R.drawable.bg_input)
            setPadding((14 * density).toInt(), (12 * density).toInt(), (14 * density).toInt(), (12 * density).toInt())
            setTextColor(ContextCompat.getColor(requireContext(), R.color.color_on_surface))
            setHintTextColor(ContextCompat.getColor(requireContext(), R.color.color_on_surface_variant))
            textSize = 16f
        }
    }

    private fun wrapInput(input: EditText): FrameLayout {
        val density = resources.displayMetrics.density
        return FrameLayout(requireContext()).apply {
            setPadding((20 * density).toInt(), (8 * density).toInt(), (20 * density).toInt(), 0)
            addView(
                input,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }
    }

    private fun promptCreate() {
        val input = nameInput("")
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.new_playlist)
            .setView(wrapInput(input))
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.create) { _, _ ->
                val name = input.text?.toString()?.trim().orEmpty()
                if (name.isEmpty()) {
                    Toast.makeText(requireContext(), R.string.playlist_name_hint, Toast.LENGTH_SHORT)
                        .show()
                    return@setPositiveButton
                }
                val app = requireContext().applicationContext
                val playlist = PlaylistStore.createPlaylist(app, name)
                Toast.makeText(app, R.string.playlist_created, Toast.LENGTH_SHORT).show()
                playlists = PlaylistStore.playlists(app)
                openPlaylist(playlist.id)
            }
            .show()
    }

    private fun promptRename(playlist: PlaylistStore.Playlist) {
        val input = nameInput(playlist.name)
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.rename_playlist)
            .setView(wrapInput(input))
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.save, null)
            .show()
            .also { dialog ->
                // Override positive click so an empty name does not close the dialog.
                dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE)?.setOnClickListener {
                    val name = input.text?.toString()?.trim().orEmpty()
                    if (name.isEmpty()) {
                        Toast.makeText(requireContext(), R.string.playlist_name_hint, Toast.LENGTH_SHORT)
                            .show()
                        return@setOnClickListener
                    }
                    val app = requireContext().applicationContext
                    if (PlaylistStore.renamePlaylist(app, playlist.id, name)) {
                        Toast.makeText(app, R.string.playlist_renamed, Toast.LENGTH_SHORT).show()
                        dialog.dismiss()
                        load()
                    }
                }
            }
    }

    private fun confirmDelete(playlist: PlaylistStore.Playlist) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.delete_playlist_title)
            .setMessage(getString(R.string.delete_playlist_confirm, playlist.name))
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.delete) { _, _ ->
                val app = requireContext().applicationContext
                PlaylistStore.deletePlaylist(app, playlist.id)
                if (openId == playlist.id) openId = null
                Toast.makeText(app, R.string.playlist_deleted, Toast.LENGTH_SHORT).show()
                load()
            }
            .show()
    }
}
