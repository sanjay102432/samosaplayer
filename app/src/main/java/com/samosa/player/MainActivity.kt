package com.samosa.player

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.common.util.concurrent.ListenableFuture
import com.samosa.player.data.LocalMedia
import com.samosa.player.data.MediaRepository
import com.samosa.player.data.Prefs
import com.samosa.player.databinding.ActivityMainBinding
import com.samosa.player.player.EqualizerActivity
import com.samosa.player.player.PlaybackService
import com.samosa.player.player.PlayerActivity
import com.samosa.player.ui.ActionSheet
import com.samosa.player.ui.CastDialog
import com.samosa.player.ui.MusicFragment
import com.samosa.player.ui.OnlineFragment
import com.samosa.player.ui.PermissionAware
import com.samosa.player.ui.PlaylistFragment
import com.samosa.player.ui.PlaylistPicker
import com.samosa.player.ui.ReloadableTab
import com.samosa.player.ui.SelectionController
import com.samosa.player.ui.SelectionHost
import com.samosa.player.ui.VideosFragment
import com.samosa.player.util.Formatters
import com.samosa.player.util.ThemeManager
import com.samosa.player.util.ThumbnailLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_SCREEN = "screen"
        const val EXTRA_QUERY = "query"
        const val EXTRA_BUCKET_ID = "bucket_id"
        const val EXTRA_FOLDER_NAME = "folder_name"
        const val SCREEN_SEARCH = "search"
        const val SCREEN_DOWNLOADS = "downloads"
        const val SCREEN_BROWSER = "browser"
        const val SCREEN_MUSIC = "music"
        const val SCREEN_PLAYLIST = "playlist"
        const val SCREEN_FOLDER = "folder"
        const val SCREEN_CAST = "cast"
        const val SCREEN_SETTINGS = "settings"
        const val SCREEN_THEME = "theme"
        const val SCREEN_WIDGETS = "widgets"
        const val SCREEN_EQUALIZER = "equalizer"
        const val SCREEN_PRIVATE = "private"
        const val SCREEN_TRASH = "trash"
        const val SCREEN_CLEANER = "cleaner"
        const val SCREEN_DOWNLOADER = "downloader"
        const val EXTRA_CAST_URI = "cast_uri"

        private const val TAG_VIDEOS = "tab_videos"
        private const val TAG_MUSIC = "tab_music"
        private const val TAG_PLAYLIST = "tab_playlist"
        private const val TAG_ONLINE = "tab_online"

        private data class Tab(val navId: Int, val tag: String, val titleRes: Int, val index: Int)

        private val TABS = listOf(
            Tab(R.id.nav_videos, TAG_VIDEOS, R.string.title_videos, 0),
            Tab(R.id.nav_music, TAG_MUSIC, R.string.title_music, 1),
            Tab(R.id.nav_playlist, TAG_PLAYLIST, R.string.title_playlist, 2),
            Tab(R.id.nav_online, TAG_ONLINE, R.string.title_online, 3)
        )
    }

    private lateinit var binding: ActivityMainBinding
    private var selectionController: SelectionController? = null
    private var miniFuture: ListenableFuture<MediaController>? = null
    private var miniArtKey: String? = null

    private val miniListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = renderMini(player)
    }

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            supportFragmentManager.fragments.forEach { fragment ->
                if (fragment is PermissionAware) fragment.onPermissionsChanged()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.apply(this)
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        WindowCompat.setDecorFitsSystemWindows(window, false)
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            binding.appBarContainer.updatePadding(top = bars.top)
            binding.bottomNavContainer.updatePadding(bottom = bars.bottom)
            insets
        }

        binding.toolbar.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_cast -> {
                    openCast()
                    true
                }
                R.id.action_search -> {
                    startActivity(Intent(this, SearchActivity::class.java))
                    true
                }
                R.id.action_more -> {
                    showMoreMenu()
                    true
                }
                else -> false
            }
        }

        binding.bottomNav.setOnItemSelectedListener { item ->
            if (selectionController != null) exitSelection()
            showTab(item.itemId)
            true
        }

        binding.selectionClose.setOnClickListener { selectionController?.exitSelection() }
        binding.selectionLock.setOnClickListener { selectionController?.privateSelected() }
        binding.selectionTrash.setOnClickListener { selectionController?.trashSelected() }
        binding.selectionMore.setOnClickListener { showSelectionMenu() }

        if (savedInstanceState == null) {
            val startScreen = intent.getStringExtra(EXTRA_SCREEN)
            val startId = when (startScreen) {
                SCREEN_MUSIC -> R.id.nav_music
                SCREEN_PLAYLIST -> R.id.nav_playlist
                SCREEN_DOWNLOADS, SCREEN_BROWSER, SCREEN_DOWNLOADER -> R.id.nav_online
                SCREEN_SEARCH -> null
                else -> null
            }
            if (startId != null) {
                binding.bottomNav.selectedItemId = startId
            } else if (startScreen == null) {
                binding.bottomNav.selectedItemId = TABS[Prefs.lastTab(this).coerceIn(0, TABS.size - 1)].navId
            }
            requestMediaPermissions()
            handleStartScreen(startScreen)
        } else {
            updateChrome(binding.bottomNav.selectedItemId)
        }
    }

    private fun handleStartScreen(startScreen: String?) {
        when (startScreen) {
            SCREEN_SEARCH -> startActivity(
                Intent(this, SearchActivity::class.java)
                    .putExtra(SearchActivity.EXTRA_QUERY, intent.getStringExtra(EXTRA_QUERY))
            )
            SCREEN_BROWSER, SCREEN_DOWNLOADER -> startActivity(DownloaderActivity.intent(this))
            SCREEN_FOLDER -> {
                val bucketId = intent.getLongExtra(EXTRA_BUCKET_ID, -1L)
                if (bucketId != -1L) {
                    startActivity(
                        FolderActivity.intent(this, bucketId, intent.getStringExtra(EXTRA_FOLDER_NAME))
                    )
                }
            }
            SCREEN_CAST -> CastDialog.show(
                supportFragmentManager,
                intent.getStringExtra(EXTRA_CAST_URI),
                getString(R.string.app_name),
                "video/mp4"
            )
            SCREEN_SETTINGS -> startActivity(SettingsActivity.intent(this))
            SCREEN_THEME -> startActivity(SettingsActivity.intent(this))
            SCREEN_WIDGETS -> startActivity(WidgetsActivity.intent(this))
            SCREEN_EQUALIZER -> startActivity(EqualizerActivity.intent(this))
            SCREEN_PRIVATE -> startActivity(PrivateActivity.intent(this))
            SCREEN_TRASH -> startActivity(TrashActivity.intent(this))
            SCREEN_CLEANER -> startActivity(CleanerActivity.intent(this))
        }
    }

    private fun currentTab(): Tab =
        TABS.firstOrNull { it.navId == binding.bottomNav.selectedItemId } ?: TABS[0]

    private fun showTab(id: Int) {
        val entry = TABS.firstOrNull { it.navId == id } ?: return
        val manager = supportFragmentManager
        val transaction = manager.beginTransaction()
        TABS.forEach { tab ->
            val existing = manager.findFragmentByTag(tab.tag)
            if (existing != null && tab.tag != entry.tag && !existing.isHidden) {
                transaction.hide(existing)
            }
        }
        val target = manager.findFragmentByTag(entry.tag)
        if (target == null) {
            transaction.add(R.id.container, createFragment(entry.navId), entry.tag)
        } else if (target.isHidden) {
            transaction.show(target)
        }
        transaction.commit()
        updateChrome(id)
        Prefs.edit(this).putInt(Prefs.KEY_LAST_TAB, entry.index).apply()
    }

    private fun updateChrome(id: Int) {
        val entry = TABS.firstOrNull { it.navId == id } ?: return
        binding.toolbar.title = getString(entry.titleRes)
        binding.toolbar.menu.findItem(R.id.action_cast)?.isVisible = entry.navId == R.id.nav_videos
        binding.toolbar.menu.findItem(R.id.action_search)?.isVisible = true
        binding.toolbar.menu.findItem(R.id.action_more)?.isVisible = true
    }

    /** Tabs with an in-tab detail view hide the host search/overflow actions while it is open. */
    fun setAppBarActionsVisible(visible: Boolean) {
        binding.toolbar.menu.findItem(R.id.action_search)?.isVisible = visible
        binding.toolbar.menu.findItem(R.id.action_more)?.isVisible = visible
        binding.toolbar.menu.findItem(R.id.action_cast)?.isVisible =
            visible && binding.bottomNav.selectedItemId == R.id.nav_videos
    }

    private fun createFragment(id: Int): Fragment = when (id) {
        R.id.nav_music -> MusicFragment()
        R.id.nav_playlist -> PlaylistFragment()
        R.id.nav_online -> OnlineFragment()
        else -> VideosFragment()
    }

    private fun currentFragment(): Fragment? = supportFragmentManager.findFragmentByTag(currentTab().tag)

    // ------------------------------------------------------------------ selection

    fun beginSelection(controller: SelectionController) {
        selectionController = controller
        binding.toolbar.visibility = View.GONE
        binding.selectionBar.visibility = View.VISIBLE
        updateSelectionCount(controller.selectedItems().size)
    }

    fun updateSelectionCount(count: Int) {
        binding.selectionCount.text = getString(R.string.selected_count, count)
    }

    fun endSelection() {
        selectionController = null
        binding.selectionBar.visibility = View.GONE
        binding.toolbar.visibility = View.VISIBLE
    }

    private fun exitSelection() {
        selectionController?.exitSelection()
    }

    private fun showSelectionMenu() {
        val controller = selectionController ?: return
        val selected = controller.selectedItems()
        val actions = listOf(
            ActionSheet.Action(R.drawable.ic_check, getString(R.string.select_all)) {
                controller.selectAll()
            },
            ActionSheet.Action(R.drawable.ic_refresh, getString(R.string.invert_selection)) {
                controller.invertSelection()
            },
            ActionSheet.Action(R.drawable.ic_playlist_add, getString(R.string.add_to_playlist_title)) {
                PlaylistPicker.show(this, supportFragmentManager, selected)
            },
            ActionSheet.Action(R.drawable.ic_share, getString(R.string.share)) {
                shareSelected(selected)
            },
            ActionSheet.Action(R.drawable.ic_info, getString(R.string.details)) {
                showSelectionDetails(selected)
            }
        )
        ActionSheet.show(supportFragmentManager, getString(R.string.selected_count, selected.size), actions)
    }

    private fun shareSelected(items: List<LocalMedia>) {
        if (items.isEmpty()) return
        val uris = ArrayList(items.map { it.uri })
        val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = if (items.all { it.isVideo }) "video/*" else "*/*"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { startActivity(Intent.createChooser(intent, getString(R.string.share))) }
            .onFailure { Toast.makeText(this, R.string.no_app, Toast.LENGTH_SHORT).show() }
    }

    private fun showSelectionDetails(items: List<LocalMedia>) {
        val total = items.sumOf { it.sizeBytes }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.details)
            .setMessage(
                getString(R.string.selected_count, items.size) + "\n" +
                    getString(R.string.size) + ": " + Formatters.size(total)
            )
            .setPositiveButton(R.string.ok, null)
            .show()
    }

    // ------------------------------------------------------------------ overflow menu

    private fun showMoreMenu() {
        val fragment = currentFragment()
        val actions = ArrayList<ActionSheet.Action>()
        if (fragment is SelectionHost) {
            actions.add(
                ActionSheet.Action(R.drawable.ic_check, getString(R.string.select)) {
                    fragment.startSelection()
                }
            )
        }
        actions.add(
            ActionSheet.Action(R.drawable.ic_refresh, getString(R.string.refresh)) {
                reloadCurrentTab()
                Toast.makeText(this, R.string.rescan_done, Toast.LENGTH_SHORT).show()
            }
        )
        actions.add(
            ActionSheet.Action(R.drawable.ic_lock, getString(R.string.private_videos)) {
                startActivity(PrivateActivity.intent(this))
            }
        )
        actions.add(
            ActionSheet.Action(R.drawable.ic_trash, getString(R.string.trash)) {
                startActivity(TrashActivity.intent(this))
            }
        )
        actions.add(
            ActionSheet.Action(R.drawable.ic_cleaner, getString(R.string.cleaner)) {
                startActivity(CleanerActivity.intent(this))
            }
        )
        actions.add(
            ActionSheet.Action(R.drawable.ic_audio, getString(R.string.video_to_audio)) {
                startActivity(VideoAudioConverterActivity.intent(this))
            }
        )
        actions.add(
            ActionSheet.Action(R.drawable.ic_equalizer, getString(R.string.equalizer)) {
                startActivity(EqualizerActivity.intent(this))
            }
        )
        actions.add(
            ActionSheet.Action(R.drawable.ic_widgets, getString(R.string.widgets)) {
                startActivity(WidgetsActivity.intent(this))
            }
        )
        actions.add(
            ActionSheet.Action(R.drawable.ic_settings, getString(R.string.settings)) {
                startActivity(SettingsActivity.intent(this))
            }
        )
        ActionSheet.show(supportFragmentManager, null, actions)
    }

    private fun reloadCurrentTab() {
        (currentFragment() as? ReloadableTab)?.reload()
    }

    private fun openCast() {
        lifecycleScope.launch {
            val videos = withContext(Dispatchers.IO) { MediaRepository.videos(this@MainActivity) }
            if (videos.isEmpty()) {
                CastDialog.show(supportFragmentManager, null, null, null)
                return@launch
            }
            val choices = videos.take(30)
            val labels = choices.map { it.title }.toTypedArray()
            MaterialAlertDialogBuilder(this@MainActivity)
                .setTitle(R.string.cast_choose)
                .setItems(labels) { _, which ->
                    val media = choices[which]
                    CastDialog.show(
                        supportFragmentManager,
                        media.uri.toString(),
                        media.title,
                        media.mimeType
                    )
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }
    }

    // ------------------------------------------------------------------ permissions

    fun requestMediaPermissions() {
        val missing = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= 33) {
            addIfMissing(missing, Manifest.permission.READ_MEDIA_VIDEO)
            addIfMissing(missing, Manifest.permission.READ_MEDIA_AUDIO)
            addIfMissing(missing, Manifest.permission.POST_NOTIFICATIONS)
        } else {
            addIfMissing(missing, Manifest.permission.READ_EXTERNAL_STORAGE)
            if (Build.VERSION.SDK_INT <= 28) {
                addIfMissing(missing, Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
        }
        if (missing.isNotEmpty()) {
            runCatching { permissionLauncher.launch(missing.toTypedArray()) }
        }
    }

    fun openAppSettings() {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", packageName, null)
        )
        runCatching { startActivity(intent) }
    }

    private fun addIfMissing(out: MutableList<String>, permission: String) {
        if (ContextCompat.checkSelfPermission(this, permission) != PackageManager.PERMISSION_GRANTED) {
            out.add(permission)
        }
    }

    // ------------------------------------------------------------------ mini player

    override fun onStart() {
        super.onStart()
        val token = SessionToken(this, android.content.ComponentName(this, PlaybackService::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        miniFuture = future
        future.addListener({
            if (miniFuture !== future) return@addListener
            val player = runCatching { future.get() }.getOrNull() ?: return@addListener
            player.addListener(miniListener)
            renderMini(player)
        }, ContextCompat.getMainExecutor(this))
    }

    override fun onStop() {
        val future = miniFuture
        miniFuture = null
        if (future != null) {
            if (future.isDone) runCatching { future.get().removeListener(miniListener) }
            MediaController.releaseFuture(future)
        }
        binding.miniPlayerContainer.visibility = View.GONE
        super.onStop()
    }

    private fun renderMini(player: Player) {
        val item = player.currentMediaItem
        val active = player.playbackState != Player.STATE_IDLE && player.playbackState != Player.STATE_ENDED
        if (item == null || !item.mediaId.startsWith("music:") || !active) {
            binding.miniPlayerContainer.visibility = View.GONE
            return
        }
        binding.miniPlayerContainer.visibility = View.VISIBLE
        val uriString = item.mediaId.removePrefix("music:")
        val title = item.mediaMetadata.title?.toString().orEmpty().ifEmpty { getString(R.string.unknown) }
        val subtitle = item.mediaMetadata.artist?.toString()?.takeIf { it.isNotBlank() }
            ?: item.mediaMetadata.albumTitle?.toString()?.takeIf { it.isNotBlank() }
            ?: getString(R.string.mini_player_desc)
        binding.miniTitle.text = title
        binding.miniSubtitle.text = subtitle
        if (miniArtKey != uriString) {
            miniArtKey = uriString
            ThumbnailLoader.loadAudio(binding.miniArt, Uri.parse(uriString))
        }
        binding.miniText.setOnClickListener {
            startActivity(
                PlayerActivity.intent(this, Uri.parse(uriString), title, false)
                    .putExtra("resume_session", true)
            )
        }
        binding.miniArt.setOnClickListener {
            startActivity(
                PlayerActivity.intent(this, Uri.parse(uriString), title, false)
                    .putExtra("resume_session", true)
            )
        }
        val playing = player.playWhenReady && player.playbackState != Player.STATE_ENDED
        binding.miniToggle.setImageResource(if (player.isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
        binding.miniToggle.contentDescription = getString(if (player.isPlaying) R.string.pause else R.string.play)
        binding.miniToggle.setOnClickListener {
            if (player.isPlaying) player.pause() else player.play()
        }
        val hasNext = player.hasNextMediaItem()
        binding.miniNext.isEnabled = hasNext
        binding.miniNext.alpha = if (hasNext) 1f else 0.4f
        binding.miniNext.setOnClickListener {
            if (player.hasNextMediaItem()) {
                player.seekToNextMediaItem()
                player.play()
            }
        }
        if (playing && !player.isPlaying) {
            // buffering; keep play icon state driven by isPlaying
        }
    }

    override fun onBackPressed() {
        val controller = selectionController
        if (controller != null) {
            controller.exitSelection()
            return
        }
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }
}
