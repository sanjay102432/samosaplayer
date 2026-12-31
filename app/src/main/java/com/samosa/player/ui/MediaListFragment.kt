package com.samosa.player.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import com.samosa.player.R
import com.samosa.player.data.LocalMedia
import com.samosa.player.data.MediaRepository
import com.samosa.player.data.Prefs
import com.samosa.player.databinding.FragmentListBinding
import com.samosa.player.player.PlayerActivity
import com.samosa.player.util.MediaPermissions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

/** Video browser for a single folder, opened from the Folders tab. */
class MediaListFragment : Fragment(R.layout.fragment_list) {

    companion object {
        private const val ARG_FOLDER_ID = "folder_id"
        private const val ARG_FOLDER_NAME = "folder_name"

        fun newFolderInstance(bucketId: Long, name: String?): MediaListFragment =
            MediaListFragment().apply {
                arguments = Bundle().apply {
                    putLong(ARG_FOLDER_ID, bucketId)
                    putString(ARG_FOLDER_NAME, name)
                }
            }

        fun newInstance(isVideo: Boolean): MediaListFragment = MediaListFragment()
    }

    private var _binding: FragmentListBinding? = null
    private val binding get() = _binding!!

    private var folderId = -1L
    private var folderName: String? = null
    private var loaded = false
    private var loadJob: Job? = null
    private var items: List<LocalMedia> = emptyList()

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { load(showSpinner = true) }

    private val listAdapter by lazy {
        VideoListAdapter(
            resumeLookup = { resumeFor(it) },
            onClick = { media, _ -> openPlayer(media) },
            onLongClick = { media, _ -> showItemMenu(media) },
            onMenu = { media, _ -> showItemMenu(media) }
        )
    }

    private val gridAdapter by lazy {
        VideoGridAdapter(
            resumeLookup = { resumeFor(it) },
            onClick = { media, _ -> openPlayer(media) },
            onLongClick = { media, _ -> showItemMenu(media) }
        )
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        _binding = FragmentListBinding.bind(view)
        val args = requireArguments()
        folderId = args.getLong(ARG_FOLDER_ID, -1L)
        folderName = args.getString(ARG_FOLDER_NAME)

        binding.sortButton.setOnClickListener { showSortSheet() }
        binding.viewToggle.setOnClickListener {
            val grid = !Prefs.homeGrid(requireContext())
            Prefs.edit(requireContext()).putBoolean(Prefs.KEY_HOME_GRID, grid).apply()
            updateViewToggle()
            render()
        }
        binding.stateSecondary.setOnClickListener { openAppSettings() }
        binding.recycler.itemAnimator = null
        binding.recycler.setHasFixedSize(false)
        updateViewToggle()
    }

    override fun onResume() {
        super.onResume()
        if (_binding != null) load(showSpinner = !loaded)
    }

    override fun onDestroyView() {
        loadJob?.cancel()
        binding.recycler.adapter = null
        _binding = null
        super.onDestroyView()
    }

    private fun resumeFor(media: LocalMedia): Long {
        val ctx = context?.applicationContext ?: return 0L
        return Prefs.get(ctx).getLong("resume_" + abs(media.uri.toString().hashCode()), 0L)
    }

    private fun load(showSpinner: Boolean) {
        val ctx = requireContext().applicationContext
        if (!MediaPermissions.canReadVideos(ctx)) {
            loaded = false
            items = emptyList()
            render()
            return
        }
        loadJob?.cancel()
        if (showSpinner && !loaded) render()
        loadJob = viewLifecycleOwner.lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                if (folderId >= 0L) MediaRepository.videos(ctx, folderId)
                else MediaRepository.videos(ctx)
            }
            if (_binding == null) return@launch
            items = result
            loaded = true
            render()
        }
    }

    private fun sorted(source: List<LocalMedia>): List<LocalMedia> = when (Prefs.homeSort(requireContext())) {
        "name" -> source.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.title })
        "size" -> source.sortedByDescending { it.sizeBytes }
        "duration" -> source.sortedByDescending { it.durationMs }
        else -> source.sortedByDescending { it.dateAdded }
    }

    private fun updateViewToggle() {
        val grid = Prefs.homeGrid(requireContext())
        binding.viewToggle.setImageResource(if (grid) R.drawable.ic_list else R.drawable.ic_grid)
        binding.viewToggle.contentDescription =
            getString(if (grid) R.string.view_list else R.string.view_grid)
    }

    private fun render() {
        val b = _binding ?: return
        val ctx = context ?: return

        if (!MediaPermissions.canReadVideos(ctx)) {
            showState(
                icon = R.drawable.ic_shield,
                title = getString(R.string.permission_title),
                desc = getString(R.string.permission_library_desc),
                action = getString(R.string.grant),
                secondary = true
            ) { requestPermission() }
            return
        }

        if (!loaded) {
            b.controlsRow.isVisible = false
            b.recycler.isVisible = false
            b.stateContainer.isVisible = false
            b.loading.isVisible = true
            return
        }

        val videos = sorted(items)
        if (videos.isEmpty()) {
            showState(
                icon = R.drawable.ic_folder,
                title = getString(R.string.empty_folder),
                desc = folderName ?: getString(R.string.title_videos),
                action = null,
                secondary = false
            ) {}
            return
        }

        b.loading.isVisible = false
        b.stateContainer.isVisible = false
        b.recycler.isVisible = true
        b.controlsRow.isVisible = true
        b.count.text = resources.getQuantityString(R.plurals.videos_total, videos.size, videos.size)

        listAdapter.submitList(videos)
        gridAdapter.submitList(videos)
        if (Prefs.homeGrid(ctx)) {
            b.recycler.layoutManager = GridLayoutManager(ctx, 2)
            b.recycler.adapter = gridAdapter
            b.recycler.updatePadding(left = dp(8), right = dp(8))
        } else {
            b.recycler.layoutManager = LinearLayoutManager(ctx)
            b.recycler.adapter = listAdapter
            b.recycler.updatePadding(left = 0, right = 0)
        }
    }

    private fun showState(
        icon: Int,
        title: String,
        desc: String,
        action: String?,
        secondary: Boolean,
        onAction: (() -> Unit)?
    ) {
        val b = _binding ?: return
        b.loading.isVisible = false
        b.recycler.isVisible = false
        b.controlsRow.isVisible = false
        b.stateContainer.isVisible = true
        b.stateIcon.setImageResource(icon)
        b.stateTitle.text = title
        b.stateDesc.text = desc
        if (action != null && onAction != null) {
            b.stateAction.isVisible = true
            b.stateAction.text = action
            b.stateAction.setOnClickListener { onAction() }
        } else {
            b.stateAction.isVisible = false
            b.stateAction.setOnClickListener(null)
        }
        b.stateSecondary.isVisible = secondary
    }

    private fun requestPermission() {
        val permission = if (Build.VERSION.SDK_INT >= 33) {
            Manifest.permission.READ_MEDIA_VIDEO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
        permissionLauncher.launch(arrayOf(permission))
    }

    private fun openAppSettings() {
        runCatching {
            startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:${requireContext().packageName}")
                )
            )
        }
    }

    private fun openPlayer(media: LocalMedia) {
        val queue = sorted(items).ifEmpty { listOf(media) }
        startActivity(PlayerActivity.intent(requireContext(), media.uri, media.title, true, queue))
    }

    private fun showItemMenu(media: LocalMedia) {
        MediaActions.show(this, media) {
            loaded = false
            load(showSpinner = false)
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

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
