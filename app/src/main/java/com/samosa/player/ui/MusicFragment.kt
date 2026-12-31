package com.samosa.player.ui

import android.os.Bundle
import android.view.View
import androidx.activity.OnBackPressedCallback
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.tabs.TabLayout
import com.samosa.player.MainActivity
import com.samosa.player.R
import com.samosa.player.data.LocalMedia
import com.samosa.player.data.MediaRepository
import com.samosa.player.data.Prefs
import com.samosa.player.databinding.FragmentMusicBinding
import com.samosa.player.player.PlayerActivity
import com.samosa.player.util.MediaPermissions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

class MusicFragment : Fragment(R.layout.fragment_music), PermissionAware, ReloadableTab {

    private var _binding: FragmentMusicBinding? = null
    private val binding get() = _binding!!

    private var songs: List<LocalMedia> = emptyList()
    private var albums: List<MusicGroup> = emptyList()
    private var artists: List<MusicGroup> = emptyList()
    private var folders: List<MusicGroup> = emptyList()
    private var currentTab = 0
    private var loaded = false
    private var loadJob: Job? = null

    private var openGroup: MusicGroup? = null
    private var detailSongs: List<LocalMedia> = emptyList()

    private val songAdapter = SongAdapter(
        onClick = { media, _ -> playSong(media) },
        onLongClick = { media, _ -> MediaActions.show(this, media) { reload() } },
        onMenu = { media, _ -> MediaActions.show(this, media) { reload() } }
    )

    private val groupAdapter = MusicGroupAdapter { group -> openDetail(group) }

    private val backCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            closeDetail()
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        _binding = FragmentMusicBinding.bind(view)
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, backCallback)

        binding.tabs.addTab(binding.tabs.newTab().setText(R.string.tab_songs))
        binding.tabs.addTab(binding.tabs.newTab().setText(R.string.tab_albums))
        binding.tabs.addTab(binding.tabs.newTab().setText(R.string.tab_artists))
        binding.tabs.addTab(binding.tabs.newTab().setText(R.string.folders))
        binding.tabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                currentTab = tab.position
                if (openGroup != null) closeDetail()
                if (loaded) {
                    render()
                    binding.recycler.scrollToPosition(0)
                }
            }

            override fun onTabUnselected(tab: TabLayout.Tab) = Unit
            override fun onTabReselected(tab: TabLayout.Tab) {
                binding.recycler.scrollToPosition(0)
            }
        })

        binding.detailBack.setOnClickListener { closeDetail() }
        binding.playAll.setOnClickListener { playAll() }
        binding.sortButton.setOnClickListener { showSortSheet() }
        binding.stateSecondary.setOnClickListener { (activity as? MainActivity)?.openAppSettings() }
        binding.recycler.itemAnimator = null
        binding.recycler.layoutManager = LinearLayoutManager(requireContext())
        render()
    }

    override fun onResume() {
        super.onResume()
        if (_binding != null) load(showSpinner = !loaded && songs.isEmpty())
    }

    override fun reload() {
        load(showSpinner = false)
    }

    override fun onPermissionsChanged() {
        if (_binding == null) return
        if (MediaPermissions.canReadAudio(requireContext())) {
            load(showSpinner = true)
        } else {
            loaded = false
            songs = emptyList()
            albums = emptyList()
            artists = emptyList()
            folders = emptyList()
            closeDetail()
            render()
        }
    }

    override fun onDestroyView() {
        loadJob?.cancel()
        binding.recycler.adapter = null
        _binding = null
        super.onDestroyView()
    }

    // ------------------------------------------------------------------ loading

    private fun load(showSpinner: Boolean) {
        val ctx = requireContext().applicationContext
        if (!MediaPermissions.canReadAudio(ctx)) {
            loaded = false
            render()
            return
        }
        loadJob?.cancel()
        if (showSpinner && !loaded) render()
        loadJob = viewLifecycleOwner.lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                val audio = MediaRepository.audio(ctx)
                val unknownAlbum = ctx.getString(R.string.unknown_album_label)
                val unknownArtist = ctx.getString(R.string.unknown_artist_label)
                val unknownFolder = ctx.getString(R.string.fallback_folder)
                fun clean(value: String?): String? =
                    value?.trim()?.takeIf { it.isNotEmpty() && it != "<unknown>" }

                val albumGroups = audio.groupBy { clean(it.album) ?: unknownAlbum }
                    .map { (name, list) ->
                        MusicGroup(
                            key = "album:$name",
                            title = name,
                            subtitle = null,
                            kind = MusicGroup.Kind.ALBUM,
                            songs = list.sortedBy { it.title.lowercase(Locale.getDefault()) }
                        )
                    }.sortedBy { it.title.lowercase(Locale.getDefault()) }

                val artistGroups = audio.groupBy { clean(it.artist) ?: unknownArtist }
                    .map { (name, list) ->
                        MusicGroup(
                            key = "artist:$name",
                            title = name,
                            subtitle = null,
                            kind = MusicGroup.Kind.ARTIST,
                            songs = list.sortedBy { it.title.lowercase(Locale.getDefault()) }
                        )
                    }.sortedBy { it.title.lowercase(Locale.getDefault()) }

                val folderGroups = audio.groupBy { item ->
                    item.bucketName?.trim()?.takeIf { it.isNotEmpty() }
                        ?.substringAfterLast('/')?.takeIf { it.isNotEmpty() } ?: unknownFolder
                }.map { (name, list) ->
                    MusicGroup(
                        key = "folder:$name",
                        title = name,
                        subtitle = null,
                        kind = MusicGroup.Kind.FOLDER,
                        songs = list.sortedBy { it.title.lowercase(Locale.getDefault()) }
                    )
                }.sortedBy { it.title.lowercase(Locale.getDefault()) }

                ArrayList<Any>().apply {
                    add(audio)
                    add(albumGroups)
                    add(artistGroups)
                    add(folderGroups)
                }
            }
            if (_binding == null) return@launch
            @Suppress("UNCHECKED_CAST")
            songs = result[0] as List<LocalMedia>
            @Suppress("UNCHECKED_CAST")
            albums = result[1] as List<MusicGroup>
            @Suppress("UNCHECKED_CAST")
            artists = result[2] as List<MusicGroup>
            @Suppress("UNCHECKED_CAST")
            folders = result[3] as List<MusicGroup>
            loaded = true
            render()
        }
    }

    // ------------------------------------------------------------------ rendering

    private fun sortedSongs(list: List<LocalMedia>): List<LocalMedia> = when (Prefs.musicSort(requireContext())) {
        "date" -> list.sortedByDescending { it.dateAdded }
        "duration" -> list.sortedByDescending { it.durationMs }
        else -> list.sortedBy { it.title.lowercase(Locale.getDefault()) }
    }

    private fun render() {
        val b = _binding ?: return
        val ctx = context ?: return

        if (!MediaPermissions.canReadAudio(ctx)) {
            showState(
                icon = R.drawable.ic_shield,
                title = getString(R.string.permission_title),
                desc = getString(R.string.permission_library_desc),
                actionText = getString(R.string.grant),
                secondary = true
            ) { (activity as? MainActivity)?.requestMediaPermissions() }
            return
        }
        if (!loaded) {
            b.controlsRow.isVisible = false
            b.stateContainer.isVisible = false
            b.recycler.isVisible = false
            b.loading.isVisible = true
            return
        }
        if (songs.isEmpty()) {
            b.detailHeader.isVisible = false
            b.controlsRow.isVisible = false
            b.recycler.isVisible = false
            showState(
                icon = R.drawable.ic_music,
                title = getString(R.string.empty_music_title),
                desc = getString(R.string.empty_music_desc),
                actionText = null,
                secondary = false,
                onAction = null
            )
            return
        }

        val group = openGroup
        if (group != null) {
            renderDetail(group)
            return
        }

        b.loading.isVisible = false
        b.stateContainer.isVisible = false
        b.detailHeader.isVisible = false
        b.tabs.isVisible = true
        b.recycler.isVisible = true
        b.controlsRow.isVisible = true
        b.sortButton.isVisible = currentTab == 0

        when (currentTab) {
            0 -> {
                val list = sortedSongs(songs)
                b.count.text = resources.getQuantityString(R.plurals.songs_total, list.size, list.size)
                songAdapter.submitList(list)
                b.recycler.adapter = songAdapter
            }
            1 -> {
                b.count.text = getString(R.string.tab_albums) + " · " + albums.size
                groupAdapter.submitList(albums)
                b.recycler.adapter = groupAdapter
            }
            2 -> {
                b.count.text = getString(R.string.tab_artists) + " · " + artists.size
                groupAdapter.submitList(artists)
                b.recycler.adapter = groupAdapter
            }
            else -> {
                b.count.text = resources.getQuantityString(R.plurals.folders_total, folders.size, folders.size)
                groupAdapter.submitList(folders)
                b.recycler.adapter = groupAdapter
            }
        }
    }

    private fun renderDetail(group: MusicGroup) {
        val b = _binding ?: return
        b.loading.isVisible = false
        b.stateContainer.isVisible = false
        b.recycler.isVisible = true
        b.tabs.isVisible = false
        b.detailHeader.isVisible = true
        b.detailTitle.text = group.title
        b.controlsRow.isVisible = true
        b.sortButton.isVisible = false
        b.count.text = resources.getQuantityString(R.plurals.songs_total, detailSongs.size, detailSongs.size)
        songAdapter.submitList(detailSongs)
        b.recycler.adapter = songAdapter
    }

    private fun showState(
        icon: Int,
        title: String,
        desc: String,
        actionText: String?,
        secondary: Boolean,
        onAction: (() -> Unit)? = null
    ) {
        val b = _binding ?: return
        b.loading.isVisible = false
        b.recycler.isVisible = false
        b.stateContainer.isVisible = true
        b.stateIcon.setImageResource(icon)
        b.stateTitle.text = title
        b.stateDesc.text = desc
        if (actionText != null && onAction != null) {
            b.stateAction.isVisible = true
            b.stateAction.text = actionText
            b.stateAction.setOnClickListener { onAction() }
        } else {
            b.stateAction.isVisible = false
            b.stateAction.setOnClickListener(null)
        }
        b.stateSecondary.isVisible = secondary
    }

    // ------------------------------------------------------------------ actions

    private fun playSong(media: LocalMedia) {
        val queue = if (openGroup != null) detailSongs else sortedSongs(songs)
        startActivity(PlayerActivity.intent(requireContext(), media.uri, media.title, false, queue))
        // Rebind the mini player as soon as the user returns.
    }

    private fun playAll() {
        val group = openGroup ?: return
        val queue = if (group.kind == MusicGroup.Kind.ALBUM) group.songs else detailSongs
        val first = queue.firstOrNull() ?: return
        startActivity(PlayerActivity.intent(requireContext(), first.uri, first.title, false, queue))
    }

    private fun openDetail(group: MusicGroup) {
        openGroup = group
        detailSongs = sortedSongs(group.songs)
        backCallback.isEnabled = true
        binding.recycler.scrollToPosition(0)
        renderDetail(group)
    }

    private fun closeDetail() {
        if (openGroup == null) return
        openGroup = null
        detailSongs = emptyList()
        backCallback.isEnabled = false
        render()
    }

    private fun showSortSheet() {
        val ctx = requireContext()
        val current = Prefs.musicSort(ctx)
        val options = listOf(
            Triple("name", R.string.sort_name, R.drawable.ic_sort),
            Triple("date", R.string.sort_recent, R.drawable.ic_history),
            Triple("duration", R.string.sort_duration, R.drawable.ic_timer)
        )
        val actions = options.map { (key, label, icon) ->
            ActionSheet.Action(icon, getString(label), selected = key == current) {
                Prefs.edit(ctx).putString(Prefs.KEY_MUSIC_SORT, key).apply()
                render()
            }
        }
        ActionSheet.show(parentFragmentManager, getString(R.string.sort_by), actions)
    }
}
