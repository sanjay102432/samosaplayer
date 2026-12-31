package com.samosa.player.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.tabs.TabLayout
import com.samosa.player.FolderActivity
import com.samosa.player.MainActivity
import com.samosa.player.R
import com.samosa.player.data.HistoryStore
import com.samosa.player.data.LocalMedia
import com.samosa.player.data.MediaFolder
import com.samosa.player.data.MediaRepository
import com.samosa.player.data.Prefs
import com.samosa.player.data.PrivateStore
import com.samosa.player.data.TrashStore
import com.samosa.player.databinding.FragmentVideosBinding
import com.samosa.player.player.PlayerActivity
import com.samosa.player.util.MediaPermissions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

class VideosFragment : Fragment(R.layout.fragment_videos), PermissionAware, ReloadableTab,
    SelectionHost, SelectionController {

    private var _binding: FragmentVideosBinding? = null
    private val binding get() = _binding!!

    private var allVideos: List<LocalMedia> = emptyList()
    private var folders: List<MediaFolder> = emptyList()
    private var continueEntry: HistoryStore.Entry? = null
    private var currentTab = 0
    private var loaded = false
    private var loadJob: Job? = null

    private val selectedUris = LinkedHashSet<String>()
    private var selectionMode = false

    private val headerAdapter = ContinueAdapter { entry -> openContinue(entry) }

    private val listAdapter by lazy {
        VideoListAdapter(
            resumeLookup = { resumeFor(it) },
            onClick = { media, _ -> onItemClick(media) },
            onLongClick = { media, _ -> onItemLongClick(media) },
            onMenu = { media, _ -> onItemMenu(media) }
        )
    }

    private val gridAdapter by lazy {
        VideoGridAdapter(
            resumeLookup = { resumeFor(it) },
            onClick = { media, _ -> onItemClick(media) },
            onLongClick = { media, _ -> onItemLongClick(media) }
        )
    }

    private val folderAdapter = FolderAdapter { folder -> openFolder(folder) }

    private val openDocument =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            uri?.let { openPickedFile(it) }
        }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        _binding = FragmentVideosBinding.bind(view)

        binding.tabs.addTab(binding.tabs.newTab().setText(R.string.tab_all_videos))
        binding.tabs.addTab(binding.tabs.newTab().setText(R.string.folders))
        binding.tabs.addTab(binding.tabs.newTab().setText(R.string.tab_recent))
        binding.tabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                currentTab = tab.position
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

        binding.sortButton.setOnClickListener { showSortSheet() }
        binding.viewToggle.setOnClickListener {
            val grid = !Prefs.homeGrid(requireContext())
            Prefs.edit(requireContext()).putBoolean(Prefs.KEY_HOME_GRID, grid).apply()
            updateViewToggle()
            render()
        }
        binding.stateSecondary.setOnClickListener { (activity as? MainActivity)?.openAppSettings() }
        binding.recycler.setHasFixedSize(false)
        binding.recycler.itemAnimator = null
        updateViewToggle()
        render()
    }

    override fun onResume() {
        super.onResume()
        if (_binding != null) load(showSpinner = !loaded && allVideos.isEmpty())
    }

    override fun reload() {
        load(showSpinner = false)
    }

    override fun onPermissionsChanged() {
        if (_binding == null) return
        if (MediaPermissions.canReadVideos(requireContext())) {
            load(showSpinner = true)
        } else {
            loaded = false
            allVideos = emptyList()
            folders = emptyList()
            continueEntry = null
            render()
        }
    }

    override fun onDestroyView() {
        loadJob?.cancel()
        headerAdapter.submit(null)
        binding.recycler.adapter = null
        _binding = null
        super.onDestroyView()
    }

    private fun resumeFor(media: LocalMedia): Long {
        val ctx = context?.applicationContext ?: return 0L
        return Prefs.get(ctx).getLong("resume_" + abs(media.uri.toString().hashCode()), 0L)
    }

    // ------------------------------------------------------------------ loading

    private fun load(showSpinner: Boolean) {
        val ctx = requireContext().applicationContext
        if (!MediaPermissions.canReadVideos(ctx)) {
            loaded = false
            render()
            return
        }
        loadJob?.cancel()
        if (showSpinner && !loaded) {
            render()
        }
        loadJob = viewLifecycleOwner.lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                val videos = MediaRepository.videos(ctx)
                val groups = LinkedHashMap<Long, MutableList<LocalMedia>>()
                videos.forEach { media ->
                    groups.getOrPut(media.bucketId) { mutableListOf() }.add(media)
                }
                val folderList = groups.map { (bucketId, items) ->
                    MediaFolder(
                        bucketId = bucketId,
                        name = items.firstOrNull()?.bucketName?.takeIf { it.isNotBlank() }
                            ?: ctx.getString(R.string.fallback_folder),
                        count = items.size,
                        cover = items.first().uri
                    )
                }.sortedWith(compareByDescending<MediaFolder> { it.count }.thenBy { it.name.lowercase() })
                Triple(videos, folderList, HistoryStore.continueWatching(ctx))
            }
            if (_binding == null) return@launch
            allVideos = result.first
            folders = result.second
            // Only surface a resume card when the unfinished item is still in the video library.
            continueEntry = result.third?.takeIf { entry ->
                result.first.any { it.uri.toString() == entry.uri }
            }
            loaded = true
            render()
        }
    }

    // ------------------------------------------------------------------ rendering

    private fun updateViewToggle() {
        val grid = Prefs.homeGrid(requireContext())
        binding.viewToggle.setImageResource(if (grid) R.drawable.ic_list else R.drawable.ic_grid)
        binding.viewToggle.contentDescription =
            getString(if (grid) R.string.view_list else R.string.view_grid)
    }

    private fun sorted(videos: List<LocalMedia>): List<LocalMedia> = when (Prefs.homeSort(requireContext())) {
        "name" -> videos.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.title })
        "size" -> videos.sortedByDescending { it.sizeBytes }
        "duration" -> videos.sortedByDescending { it.durationMs }
        else -> videos.sortedByDescending { it.dateAdded }
    }

    private fun displayedVideos(): List<LocalMedia> = when (currentTab) {
        0 -> sorted(allVideos)
        2 -> sorted(allVideos.sortedByDescending { it.dateAdded }.take(30))
        else -> emptyList()
    }

    private fun render() {
        val b = _binding ?: return
        val ctx = context ?: return

        if (!MediaPermissions.canReadVideos(ctx)) {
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

        if (currentTab == 1) {
            renderFolders()
            return
        }

        val videos = displayedVideos()
        if (allVideos.isEmpty()) {
            b.controlsRow.isVisible = false
            b.recycler.adapter = null
            binding.recycler.visibility = View.GONE
            showState(
                icon = R.drawable.ic_video,
                title = getString(R.string.empty_library_title),
                desc = getString(R.string.empty_library_desc),
                actionText = getString(R.string.browse_files),
                secondary = false
            ) { openDocument.launch(arrayOf("video/*")) }
            return
        }
        if (videos.isEmpty()) {
            b.controlsRow.isVisible = false
            b.recycler.adapter = null
            binding.recycler.visibility = View.GONE
            showState(
                icon = R.drawable.ic_history,
                title = getString(R.string.empty_videos_filtered),
                desc = getString(R.string.empty_recent_desc),
                actionText = null,
                secondary = false,
                onAction = null
            )
            return
        }

        b.loading.isVisible = false
        b.stateContainer.isVisible = false
        b.recycler.isVisible = true
        b.controlsRow.isVisible = true
        b.count.text = resources.getQuantityString(R.plurals.videos_total, videos.size, videos.size)
        b.sortButton.isVisible = true
        b.viewToggle.isVisible = true

        val grid = Prefs.homeGrid(ctx)
        listAdapter.setSelection(selectionMode, selectedUris)
        gridAdapter.setSelection(selectionMode, selectedUris)
        listAdapter.submitList(videos)
        gridAdapter.submitList(videos)
        val showHeader = currentTab == 0 && continueEntry != null
        headerAdapter.submit(if (showHeader) continueEntry else null)

        if (grid) {
            val glm = GridLayoutManager(ctx, 2)
            glm.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
                override fun getSpanSize(position: Int): Int =
                    if (headerAdapter.itemCount > 0 && position == 0) 2 else 1
            }
            b.recycler.layoutManager = glm
            b.recycler.adapter = ConcatAdapter(headerAdapter, gridAdapter)
            b.recycler.updatePadding(left = dp(8), right = dp(8))
        } else {
            b.recycler.layoutManager = LinearLayoutManager(ctx)
            b.recycler.adapter = ConcatAdapter(headerAdapter, listAdapter)
            b.recycler.updatePadding(left = 0, right = 0)
        }
    }

    private fun renderFolders() {
        val b = _binding ?: return
        if (folders.isEmpty()) {
            if (allVideos.isEmpty()) {
                b.controlsRow.isVisible = false
                b.recycler.adapter = null
                b.recycler.isVisible = false
                showState(
                    icon = R.drawable.ic_video,
                    title = getString(R.string.empty_library_title),
                    desc = getString(R.string.empty_library_desc),
                    actionText = getString(R.string.browse_files),
                    secondary = false
                ) { openDocument.launch(arrayOf("video/*")) }
            } else {
                b.controlsRow.isVisible = false
                b.recycler.adapter = null
                b.recycler.isVisible = false
                showState(
                    icon = R.drawable.ic_folder,
                    title = getString(R.string.empty_videos_filtered),
                    desc = getString(R.string.tab_all_videos),
                    actionText = null,
                    secondary = false,
                    onAction = null
                )
            }
            return
        }
        b.loading.isVisible = false
        b.stateContainer.isVisible = false
        b.recycler.isVisible = true
        b.controlsRow.isVisible = true
        b.count.text = resources.getQuantityString(R.plurals.folders_total, folders.size, folders.size)
        b.sortButton.isVisible = false
        b.viewToggle.isVisible = false
        folderAdapter.submit(folders)
        b.recycler.layoutManager = LinearLayoutManager(requireContext())
        b.recycler.updatePadding(left = 0, right = 0)
        b.recycler.adapter = folderAdapter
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

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    // ------------------------------------------------------------------ clicks

    private fun openPlayer(media: LocalMedia) {
        val queue = displayedVideos().ifEmpty { listOf(media) }
        startActivity(
            PlayerActivity.intent(requireContext(), media.uri, media.title, true, queue)
        )
    }

    private fun openContinue(entry: HistoryStore.Entry) {
        startActivity(
            PlayerActivity.intent(requireContext(), Uri.parse(entry.uri), entry.title, true)
        )
    }

    private fun openFolder(folder: MediaFolder) {
        startActivity(FolderActivity.intent(requireContext(), folder.bucketId, folder.name))
    }

    private fun openPickedFile(uri: Uri) {
        runCatching {
            requireContext().contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
        val title = uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: getString(R.string.title_videos)
        startActivity(PlayerActivity.intent(requireContext(), uri, title, true))
    }

    private fun onItemClick(media: LocalMedia) {
        if (selectionMode) toggleSelection(media) else openPlayer(media)
    }

    private fun onItemLongClick(media: LocalMedia) {
        if (selectionMode) {
            toggleSelection(media)
        } else {
            MediaActions.show(this, media) { reload() }
        }
    }

    private fun onItemMenu(media: LocalMedia) {
        if (selectionMode) {
            toggleSelection(media)
        } else {
            MediaActions.show(this, media) { reload() }
        }
    }

    private fun showSortSheet() {
        val ctx = requireContext()
        val current = Prefs.homeSort(ctx)
        val options = listOf(
            "date" to R.string.sort_recent,
            "name" to R.string.sort_name,
            "size" to R.string.sort_size,
            "duration" to R.string.sort_duration
        )
        val icons = mapOf(
            "date" to R.drawable.ic_history,
            "name" to R.drawable.ic_sort,
            "size" to R.drawable.ic_storage,
            "duration" to R.drawable.ic_timer
        )
        val actions = options.map { (key, label) ->
            ActionSheet.Action(
                icon = icons[key] ?: R.drawable.ic_sort,
                title = getString(label),
                selected = key == current
            ) {
                Prefs.edit(ctx).putString(Prefs.KEY_HOME_SORT, key).apply()
                render()
            }
        }
        ActionSheet.show(parentFragmentManager, getString(R.string.sort_by), actions)
    }

    // ------------------------------------------------------------------ selection

    override fun startSelection() {
        if (selectionMode) return
        if (currentTab == 1) {
            binding.tabs.getTabAt(0)?.select()
        }
        selectionMode = true
        selectedUris.clear()
        syncSelection()
        (activity as? MainActivity)?.beginSelection(this)
        (activity as? MainActivity)?.updateSelectionCount(0)
    }

    private fun toggleSelection(media: LocalMedia) {
        val key = media.uri.toString()
        if (!selectedUris.add(key)) selectedUris.remove(key)
        syncSelection()
        (activity as? MainActivity)?.updateSelectionCount(selectedUris.size)
    }

    private fun syncSelection() {
        listAdapter.setSelection(selectionMode, selectedUris)
        gridAdapter.setSelection(selectionMode, selectedUris)
    }

    override fun selectedItems(): List<LocalMedia> =
        displayedVideos().filter { selectedUris.contains(it.uri.toString()) }

    override fun selectAll() {
        val source = displayedVideos()
        selectedUris.clear()
        selectedUris.addAll(source.map { it.uri.toString() })
        syncSelection()
        (activity as? MainActivity)?.updateSelectionCount(selectedUris.size)
    }

    override fun invertSelection() {
        val source = displayedVideos()
        val all = source.map { it.uri.toString() }.toSet()
        val invert = all.filterNot { selectedUris.contains(it) }
        selectedUris.clear()
        selectedUris.addAll(invert)
        syncSelection()
        (activity as? MainActivity)?.updateSelectionCount(selectedUris.size)
    }

    override fun trashSelected() {
        val items = selectedItems()
        if (items.isEmpty()) return
        val activity = activity ?: return
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.delete_confirm)
            .setMessage(R.string.delete_confirm_desc)
            .setPositiveButton(R.string.delete) { _, _ ->
                val app = activity.applicationContext
                lifecycleScope.launch {
                    val moved = withContext(Dispatchers.IO) {
                        items.count { TrashStore.moveToTrash(app, it) }
                    }
                    Toast.makeText(
                        app,
                        if (moved > 0) getString(R.string.item_deleted) else getString(R.string.move_failed),
                        Toast.LENGTH_SHORT
                    ).show()
                    exitSelection()
                    reload()
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    override fun privateSelected() {
        val items = selectedItems()
        if (items.isEmpty()) return
        val app = requireContext().applicationContext
        lifecycleScope.launch {
            val moved = withContext(Dispatchers.IO) {
                items.count { PrivateStore.moveToPrivate(app, it) }
            }
            Toast.makeText(
                app,
                if (moved > 0) getString(R.string.moved_to_private) else getString(R.string.move_failed),
                Toast.LENGTH_SHORT
            ).show()
            exitSelection()
            reload()
        }
    }

    override fun exitSelection() {
        if (!selectionMode && selectedUris.isEmpty()) return
        selectionMode = false
        selectedUris.clear()
        syncSelection()
        (activity as? MainActivity)?.endSelection()
    }

    override fun selectionAnchor(): View? = null
}
