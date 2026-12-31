package com.samosa.player.player

import android.annotation.SuppressLint
import android.app.PictureInPictureParams
import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.provider.Settings
import android.text.InputType
import android.util.Rational
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.view.WindowManager
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import androidx.media3.ui.AspectRatioFrameLayout
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.common.util.concurrent.ListenableFuture
import com.samosa.player.R
import com.samosa.player.data.BookmarkStore
import com.samosa.player.data.FavoriteStore
import com.samosa.player.data.HistoryStore
import com.samosa.player.data.LocalMedia
import com.samosa.player.data.Prefs
import com.samosa.player.data.TrashStore
import com.samosa.player.databinding.ActivityPlayerBinding
import com.samosa.player.ui.ActionSheet
import com.samosa.player.ui.CastDialog
import com.samosa.player.util.ThumbnailLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.IdentityHashMap
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

class PlayerActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_URI = "extra_uri"
        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_IS_VIDEO = "extra_is_video"

        private const val KEY_VISUAL_ENABLED = "visual_enabled"
        private const val KEY_VISUAL_BRIGHTNESS = "visual_brightness"
        private const val KEY_VISUAL_CONTRAST = "visual_contrast"
        private const val KEY_VISUAL_SATURATION = "visual_saturation"
        private const val KEY_VISUAL_HUE = "visual_hue"
        private const val CONTROLS_TIMEOUT = 4_000L

        // Visual enhancer presets: [brightness, contrast, saturation, hue]
        private val VISUAL_PRESETS = arrayOf(
            floatArrayOf(0f, 0f, 0f, 0f),
            floatArrayOf(-0.03f, 0.14f, -6f, 0f),
            floatArrayOf(0.02f, 0.10f, 28f, 0f),
            floatArrayOf(0.04f, -0.08f, -14f, 0f)
        )

        // Keep large library lists out of Binder transactions. A restored process can play the URI alone.
        fun queueItem(media: LocalMedia): MediaItem = MediaItem.Builder()
            .setUri(media.uri)
            .setMediaId((if (media.isVideo) "video:" else "music:") + media.uri)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(media.title)
                    .setArtist(media.artist?.takeIf { it.isNotBlank() && it != "<unknown>" })
                    .setAlbumTitle(media.album?.takeIf { it.isNotBlank() })
                    .build()
            )
            .build()

        private var pendingQueue: List<LocalMedia> = emptyList()

        fun intent(
            context: Context,
            uri: Uri,
            title: String?,
            isVideo: Boolean,
            songs: List<LocalMedia> = emptyList()
        ): Intent = Intent(context, PlayerActivity::class.java).apply {
            pendingQueue = songs
            putExtra(EXTRA_URI, uri.toString())
            putExtra(EXTRA_TITLE, title)
            putExtra(EXTRA_IS_VIDEO, isVideo)
        }
    }

    private lateinit var binding: ActivityPlayerBinding
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null

    private var isVideo = true
    private var currentUri: String? = null
    private var currentTitle: String? = null
    private var currentMime: String? = null
    private var currentMedia: LocalMedia? = null

    private var backgroundPlay = true
    private var locked = false
    private var nightMode = false
    private var mirrored = false
    private var isFullscreen = false
    private var isSeeking = false
    private var isMuted = false
    private var autoNext = true
    private var gesturesEnabled = true

    private var abA: Long = -1L
    private var abB: Long = -1L

    private var visualEnabled = false
    private var visualBrightness = 0f
    private var visualContrast = 0f
    private var visualSaturation = 0f
    private var visualHue = 0f
    private var visualPreset = 0
    private var colorFilter = 0

    private var cuePlayer: CueDelayPlayer? = null
    private var subtitleDelayMs = 0L
    private var pendingSubtitleId: String? = null
    private var endOfVideoTimer = false
    private var externalSubtitleCount = 0

    private val subtitlePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) attachExternalSubtitle(uri)
    }

    private var sleepRunnable: Runnable? = null
    private var speedBeforeHold = 1f
    private var holdingSpeed = false

    private val handler = Handler(Looper.getMainLooper())
    private val hideControlsRunnable = Runnable { hideControls() }

    private val progressRunnable = object : Runnable {
        override fun run() {
            updateProgress()
            handler.postDelayed(this, if (controller?.isPlaying == true && binding.controlsRoot.isShown) 100L else 500L)
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            updatePlayPause()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            updatePlayPause()
            if (playbackState == Player.STATE_ENDED) onPlaybackEnded()
        }

        override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
            updateSpeedUi()
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (mediaItem == null) return
            if (!mediaItem.mediaId.startsWith("music:") && !mediaItem.mediaId.startsWith("video:")) return
            val video = mediaItem.mediaId.startsWith("video:")
            if (video != isVideo) {
                isVideo = video
                updateModeUi()
            }
            val uri = mediaItem.mediaId.substringAfter(':')
            val title = mediaItem.mediaMetadata.title?.toString().orEmpty().ifEmpty { getString(R.string.unknown) }
            controller?.let { applySubtitlePreference(it) }
            applyItem(
                uri = uri,
                title = title,
                artist = mediaItem.mediaMetadata.artist?.toString(),
                album = mediaItem.mediaMetadata.albumTitle?.toString()
            )
        }

        override fun onTracksChanged(tracks: Tracks) {
            val pending = pendingSubtitleId ?: return
            val c = controller ?: return
            for (group in tracks.groups) {
                if (group.type != C.TRACK_TYPE_TEXT) continue
                for (i in 0 until group.length) {
                    if (group.getTrackFormat(i).id == pending) {
                        pendingSubtitleId = null
                        val builder = c.trackSelectionParameters.buildUpon()
                            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, i))
                        c.trackSelectionParameters = builder.build()
                        return
                    }
                }
            }
        }

        override fun onEvents(player: Player, events: Player.Events) {
            updateProgress()
        }
    }

    // Gesture state
    private var downX = 0f
    private var downY = 0f
    private var downPosition = 0L
    private var gestureMode = 0 // 0 none, 1 brightness, 2 volume, 3 seek
    private var startBrightness = 0.5f
    private var startVolume = 0
    private var lastVolume = 0
    private val touchSlop by lazy { android.view.ViewConfiguration.get(this).scaledTouchSlop }
    private val maxVolume by lazy { audioManager().getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1) }

    @UnstableApi
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPlayerBinding.inflate(layoutInflater)
        setContentView(binding.root)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setTurnScreenOn(true)
            setShowWhenLocked(true)
        }

        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, binding.root).apply {
            show(WindowInsetsCompat.Type.statusBars())
            hide(WindowInsetsCompat.Type.navigationBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        ViewCompat.setOnApplyWindowInsetsListener(binding.topBar) { view, insets ->
            val statusTop = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top
            val basePadding = (2 * resources.displayMetrics.density).toInt()
            view.setPadding(
                view.paddingLeft,
                statusTop + basePadding,
                view.paddingRight,
                view.paddingBottom
            )
            insets
        }
        ViewCompat.requestApplyInsets(binding.root)
        binding.playerRoot.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
            if (r - l != or - ol || b - t != ob - ot) positionAudioPanel()
        }

        val prefs = Prefs.get(this)
        autoNext = prefs.getBoolean(Prefs.KEY_AUTO_NEXT, true)
        backgroundPlay = prefs.getBoolean(Prefs.KEY_PLAYER_BACKGROUND, true)
        gesturesEnabled = prefs.getBoolean(Prefs.KEY_GESTURE, true)
        if (prefs.getBoolean(Prefs.KEY_REMEMBER_RATIO, false)) {
            binding.playerView.resizeMode = when (prefs.getInt(Prefs.KEY_PLAYER_RATIO, 0)) {
                1 -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                2 -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
            }
        }
        visualEnabled = prefs.getBoolean(KEY_VISUAL_ENABLED, false)
        visualBrightness = prefs.getFloat(KEY_VISUAL_BRIGHTNESS, 0f).coerceIn(-1f, 1f)
        visualContrast = prefs.getFloat(KEY_VISUAL_CONTRAST, 0f).coerceIn(-1f, 1f)
        visualSaturation = prefs.getFloat(KEY_VISUAL_SATURATION, 0f).coerceIn(-100f, 100f)
        visualHue = prefs.getFloat(KEY_VISUAL_HUE, 0f).coerceIn(-180f, 180f)
        visualPreset = prefs.getInt(Prefs.KEY_VISUAL_PRESET, 0)
        colorFilter = prefs.getInt(Prefs.KEY_COLOR_FILTER, 0).coerceIn(0, 3)

        val savedBrightness = prefs.getFloat(Prefs.KEY_PLAYER_BRIGHTNESS, -1f)
        if (savedBrightness >= 0f) setWindowBrightness(savedBrightness)

        isVideo = intent.getBooleanExtra(
            EXTRA_IS_VIDEO,
            intent.type?.startsWith("audio/") != true
        )

        bindUi()
        setupGestures()
        setupBackHandling()
        binding.playerView.subtitleView?.let { SubtitleStyle.apply(it, SubtitleStyle.load(this)) }

        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        controllerFuture = future
        future.addListener({
            try {
                val connected = future.get()
                controller = connected
                connected.addListener(playerListener)
                // PlayerView receives cue events through a small forwarding wrapper so the
                // subtitle delay can shift them without touching the real player state.
                val delayed = CueDelayPlayer(connected)
                cuePlayer = delayed
                binding.playerView.player = delayed
                handleIntent(intent, connected)
                updateSpeedUi()
                handler.post(progressRunnable)
                handler.postDelayed({
                    if (!isFinishing && (visualEnabled || colorFilter != 0)) applyVisualEffects(false)
                }, 1_200L)
            } catch (t: Throwable) {
                Toast.makeText(this, R.string.player_error, Toast.LENGTH_SHORT).show()
                finish()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun bindUi() {
        binding.backButton.setOnClickListener { finish() }
        binding.castButton.setOnClickListener { openCast() }
        binding.moreButton.setOnClickListener { showMoreMenu() }

        binding.lockButton.setOnClickListener { setLocked(true) }
        binding.lockOnly.setOnClickListener { setLocked(false) }
        binding.rewindButton.setOnClickListener {
            seekBy(-Prefs.seekInterval(this))
        }
        binding.forwardButton.setOnClickListener {
            seekBy(Prefs.seekInterval(this))
        }
        binding.prevButton.setOnClickListener {
            val c = controller ?: return@setOnClickListener
            if (c.hasPreviousMediaItem()) c.seekToPrevious() else c.seekTo(0)
            showQuickHint(getString(R.string.action_previous))
        }
        binding.playButton.setOnClickListener { togglePlayPause() }
        binding.nextButton.setOnClickListener {
            val c = controller ?: return@setOnClickListener
            if (c.hasNextMediaItem()) c.seekToNext() else showQuickHint(getString(R.string.action_next))
        }

        binding.speedButton.setOnClickListener { showSpeedDialog() }
        binding.subtitleButton.setOnClickListener { showTracksDialog(true) }
        binding.audioTrackButton.setOnClickListener { showTracksDialog(false) }
        binding.aspectButton.setOnClickListener { showAspectDialog() }
        binding.rotateButton.setOnClickListener { showOrientationDialog() }

        binding.seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser && isSeeking) {
                    val duration = controller?.duration ?: 0L
                    if (duration > 0) {
                        binding.currentTime.text = formatTime(duration * progress / 1000)
                    }
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                isSeeking = true
                handler.removeCallbacks(hideControlsRunnable)
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                isSeeking = false
                val c = controller
                if (c != null && seekBar != null) {
                    val duration = c.duration
                    if (duration > 0) {
                        c.seekTo(duration * seekBar.progress / 1000)
                        if (c.isPlaying) scheduleHideControls()
                    }
                }
            }
        })

        binding.playerView.setOnTouchListener { _, event ->
            handleTouch(event)
            true
        }

        updateModeUi()
        showControls()
    }

    private fun updateModeUi() {
        binding.audioPanel.visibility = if (isVideo) View.GONE else View.VISIBLE
        binding.subtitleButton.visibility = if (isVideo) View.VISIBLE else View.GONE
        binding.aspectButton.visibility = if (isVideo) View.VISIBLE else View.GONE
        binding.rotateButton.visibility = if (isVideo) View.VISIBLE else View.GONE
        binding.audioPanel.post { positionAudioPanel() }
    }

    /** In audio mode keep artwork/title clear of the central transport row. */
    private fun positionAudioPanel() {
        val panel = binding.audioPanel
        if (panel.visibility != View.VISIBLE) {
            panel.translationY = 0f
            return
        }
        val rootH = binding.playerRoot.height
        val panelH = panel.height
        val centerH = binding.centerControls.height
        val topBarH = binding.topBar.height
        val bottomH = binding.bottomBar.height
        if (rootH <= 0 || panelH <= 0 || centerH <= 0) return
        val density = resources.displayMetrics.density
        val gap = 12f * density
        val centerTop = topBarH + (rootH - topBarH - bottomH - centerH) / 2f
        val minTop = topBarH + 8f * density
        val maxTop = centerTop - gap - panelH
        val originalTop = (rootH - panelH) / 2f
        panel.translationY = if (maxTop >= minTop) maxTop - originalTop else 0f
    }

    private fun setupBackHandling() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (locked) setLocked(false) else finish()
            }
        })
    }

    private fun handleIntent(intent: Intent, connected: MediaController) {
        val uri = intent.dataString
            ?: intent.getStringExtra(EXTRA_URI)
            ?: return
        val title = intent.getStringExtra(EXTRA_TITLE)
            ?: Uri.parse(uri).lastPathSegment
            ?: getString(R.string.app_name)

        currentUri = uri
        currentTitle = title
        currentMime = intent.type ?: guessMime(uri)
        binding.title.text = title
        binding.audioTitle.text = title
        updateModeUi()

        currentMedia = LocalMedia(
            id = 0L,
            uri = Uri.parse(uri),
            title = title,
            durationMs = 0L,
            sizeBytes = 0L,
            mimeType = currentMime,
            isVideo = isVideo
        )

        val reopening = intent.getBooleanExtra("resume_session", false) &&
            connected.currentMediaItem?.mediaId == (if (isVideo) "video:" else "music:") + uri
        if (reopening) {
            applyItem(uri, title, null, null)
            updatePlayPause()
            updateSpeedUi()
            return
        }

        val itemBuilder = MediaItem.Builder()
            .setUri(uri)
            .setMediaMetadata(MediaMetadata.Builder().setTitle(title).build())
        currentMime?.let { itemBuilder.setMimeType(it) }

        applyItem(uri, title, null, null)

        val songs = pendingQueue
        pendingQueue = emptyList()
        val index = songs.indexOfFirst { it.uri.toString() == uri }
        if (index >= 0) {
            val queue = songs.map { queueItem(it) }
            connected.setMediaItems(queue, index, 0L)
        } else {
            itemBuilder.setMediaId(if (isVideo) "video:$uri" else "music:$uri")
            connected.setMediaItem(itemBuilder.build())
        }
        connected.prepare()
        applySubtitlePreference(connected)
        connected.repeatMode = Prefs.get(this).getInt(
            Prefs.KEY_PLAYER_REPEAT,
            Player.REPEAT_MODE_ALL
        )
        connected.shuffleModeEnabled =
            Prefs.get(this).getBoolean("player_shuffle", false)
        connected.play()

        if (Prefs.get(this).getBoolean(Prefs.KEY_REMEMBER_SPEED, false)) {
            val speed = Prefs.get(this).getFloat(Prefs.KEY_PLAYER_SPEED, 1f)
            connected.setPlaybackSpeed(speed)
        }

        val resumeKey = resumeKey(uri)
        val saved = Prefs.get(this).getLong(resumeKey, 0L)
        if (saved > 3_000L) {
            handler.postDelayed({
                if (controller === connected && currentUri == uri && connected.duration > saved) {
                    connected.seekTo(saved)
                }
            }, 700L)
        }
    }

    private fun applySubtitlePreference(c: MediaController) {
        val enabled = Prefs.bool(this, Prefs.KEY_SUBTITLE_ENABLED, true)
        val language = Prefs.string(this, Prefs.KEY_SUBTITLE_LANGUAGE, "auto")
        val audioLanguage = Prefs.string(this, Prefs.KEY_AUDIO_LANGUAGE, "auto")
        val builder = c.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !enabled)
        if (enabled) {
            when (language) {
                "english" -> builder.setPreferredTextLanguage("en")
                "hindi" -> builder.setPreferredTextLanguage("hi")
            }
        }
        when (audioLanguage) {
            "english" -> builder.setPreferredAudioLanguage("en")
            "hindi" -> builder.setPreferredAudioLanguage("hi")
        }
        c.trackSelectionParameters = builder.build()
        binding.playerView.subtitleView?.let { SubtitleStyle.apply(it, SubtitleStyle.load(this)) }
    }

    // ------------------------------------------------------------------ subtitles (external / style / delay)

    private fun guessSubtitleMime(uri: Uri, name: String): String {
        val probe = name.lowercase().ifEmpty { uri.toString().substringBefore('?').lowercase() }
        return when {
            probe.endsWith(".vtt") -> "text/vtt"
            probe.endsWith(".ass") || probe.endsWith(".ssa") -> "text/x-ssa"
            probe.endsWith(".ttml") || probe.endsWith(".xml") -> "application/ttml+xml"
            probe.endsWith(".srt") -> "application/x-subrip"
            else -> "application/x-subrip"
        }
    }

    private fun queryDisplayName(uri: Uri): String? = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment

    private fun attachExternalSubtitle(uri: Uri) {
        val c = controller ?: return
        val item = c.currentMediaItem ?: return
        runCatching {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val name = queryDisplayName(uri) ?: "subtitle.srt"
        val mime = guessSubtitleMime(uri, name)
        val id = "external-subtitle-" + (++externalSubtitleCount) + "-" + System.currentTimeMillis()
        val configuration = MediaItem.SubtitleConfiguration.Builder(uri)
            .setId(id)
            .setMimeType(mime)
            .setLanguage("und")
            .setLabel(name)
            .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
            .build()
        val existing = item.localConfiguration?.subtitleConfigurations.orEmpty()
        val updated = item.buildUpon()
            .setSubtitleConfigurations(existing + configuration)
            .build()
        val index = c.currentMediaItemIndex
        val position = c.currentPosition.coerceAtLeast(0L)
        val wasPlaying = c.playWhenReady
        pendingSubtitleId = id
        c.replaceMediaItem(index, updated)
        c.seekTo(index, position)
        c.prepare()
        if (wasPlaying) c.play()
        Toast.makeText(this, getString(R.string.subtitle_loaded, name), Toast.LENGTH_SHORT).show()
    }

    private fun showSubtitleDelayDialog() {
        val options = arrayOf("Off", "0.5 s", "1 s", "1.5 s", "2 s", "3 s", "5 s")
        val values = longArrayOf(0L, 500L, 1000L, 1500L, 2000L, 3000L, 5000L)
        val checked = values.indexOfFirst { it == subtitleDelayMs }.coerceAtLeast(0)
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.subtitle_delay)
            .setSingleChoiceItems(options, checked) { dialog, which ->
                subtitleDelayMs = values[which]
                cuePlayer?.delayMs = subtitleDelayMs
                if (subtitleDelayMs == 0L) {
                    Toast.makeText(this, R.string.subtitle_delay_off, Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(
                        this,
                        getString(R.string.subtitle_delay_set, (subtitleDelayMs / 1000).toInt()),
                        Toast.LENGTH_SHORT
                    ).show()
                }
                dialog.dismiss()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun applyItem(uri: String, title: String, artist: String?, album: String?) {
        currentUri = uri
        currentTitle = title
        currentMime = guessMime(uri)
        val cleanArtist = artist?.takeIf { it.isNotBlank() && it != "<unknown>" }
        val cleanAlbum = album?.takeIf { it.isNotBlank() }
        currentMedia = LocalMedia(
            id = 0L,
            uri = Uri.parse(uri),
            title = title,
            durationMs = 0L,
            sizeBytes = 0L,
            mimeType = currentMime,
            isVideo = isVideo,
            artist = cleanArtist,
            album = cleanAlbum
        )
        binding.title.text = title
        binding.audioTitle.text = title
        val subtitle = listOfNotNull(cleanArtist, cleanAlbum).joinToString(" · ")
        binding.audioSubtitle.text = subtitle
        binding.audioSubtitle.visibility = if (subtitle.isEmpty()) View.GONE else View.VISIBLE
        updateAudioArt(Uri.parse(uri))
        abA = -1L
        abB = -1L
    }

    private fun updateAudioArt(uri: Uri) {
        val scheme = uri.scheme?.lowercase()
        if (scheme == "content" || scheme == "file") {
            ThumbnailLoader.loadAudio(binding.audioArt, uri)
        } else {
            binding.audioArt.scaleType = ImageView.ScaleType.CENTER
            binding.audioArt.colorFilter = PorterDuffColorFilter(
                ContextCompat.getColor(this, R.color.color_primary),
                PorterDuff.Mode.SRC_IN
            )
            binding.audioArt.setImageResource(R.drawable.ic_music)
        }
    }

    private fun resumeKey(uri: String): String = "resume_" + abs(uri.hashCode())

    // ------------------------------------------------------------------ playback UI

    private fun updatePlayPause() {
        val playing = controller?.isPlaying == true
        binding.playButton.setImageResource(
            if (playing) R.drawable.ic_pause else R.drawable.ic_play
        )
        binding.playButton.contentDescription =
            getString(if (playing) R.string.pause else R.string.play)
    }

    private fun updateSpeedUi() {
        val speed = controller?.playbackParameters?.speed ?: 1f
        val pill = if (speed % 1f == 0f) {
            "${speed.toInt()}X"
        } else {
            String.format(Locale.US, "%.2f", speed).trimEnd('0').trimEnd('.') + "X"
        }
        binding.speedButton.text = pill
        binding.speedButton.contentDescription = getString(R.string.speed) + " " + pill
    }

    private fun formatTime(ms: Long): String {
        if (ms <= 0) return "00:00"
        val total = ms / 1000
        val hours = total / 3600
        val minutes = (total % 3600) / 60
        val seconds = total % 60
        return if (hours > 0) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, seconds)
        }
    }

    private fun updateProgress() {
        val c = controller ?: return
        val duration = c.duration.takeIf { it > 0 && it != C.TIME_UNSET } ?: 0L
        if (endOfVideoTimer && duration > 0L && c.isPlaying && c.currentPosition >= duration - 400L) {
            endOfVideoTimer = false
            c.pause()
            Toast.makeText(this, R.string.sleep_timer_off, Toast.LENGTH_SHORT).show()
        }
        if (!binding.controlsRoot.isShown) {
            checkAbRepeat(c)
            return
        }
        if (binding.duration.tag != duration) {
            binding.duration.tag = duration
            binding.duration.text = formatTime(duration)
        }
        if (!isSeeking && gestureMode != 3) {
            binding.currentTime.text = formatTime(c.currentPosition)
            binding.seekBar.progress =
                if (duration > 0) ((c.currentPosition * 1000L) / duration).toInt() else 0
        }
        checkAbRepeat(c)
    }

    private fun checkAbRepeat(c: MediaController) {
        if (abA >= 0 && abB > abA && c.currentPosition >= abB - 60 && c.isPlaying) {
            c.seekTo(abA)
        }
    }

    private fun togglePlayPause() {
        val c = controller ?: return
        if (c.isPlaying) c.pause() else c.play()
        showControls()
    }

    private fun seekBy(delta: Long) {
        val c = controller ?: return
        val duration = c.duration
        val target = (c.currentPosition + delta)
            .coerceIn(0L, if (duration > 0) duration else Long.MAX_VALUE)
        c.seekTo(target)
        val seconds = (abs(delta) / 1000).toInt()
        showQuickHint(
            getString(
                if (delta >= 0) R.string.seek_forward else R.string.seek_backward,
                seconds
            )
        )
    }

    private fun onPlaybackEnded() {
        updatePlayPause()
        val c = controller ?: return
        if (autoNext && c.hasNextMediaItem()) {
            c.seekToNext()
            c.play()
        } else {
            showControls()
        }
    }

    // ------------------------------------------------------------------ show / hide

    private fun showControls() {
        if (locked) return
        binding.controlsRoot.apply {
            animate().cancel()
            if (visibility != View.VISIBLE) alpha = 0f
            visibility = View.VISIBLE
            animate().alpha(1f).setDuration(180).start()
        }
        scheduleHideControls()
    }

    private fun scheduleHideControls() {
        handler.removeCallbacks(hideControlsRunnable)
        if (!isVideo || isSeeking) return
        handler.postDelayed(hideControlsRunnable, CONTROLS_TIMEOUT)
    }

    private fun hideControls() {
        if (locked) return
        binding.controlsRoot.apply {
            animate().alpha(0f).setDuration(180).withEndAction {
                visibility = View.GONE
                alpha = 1f
            }.start()
        }
    }

    private fun toggleControls() {
        if (locked || !isVideo) return
        if (binding.controlsRoot.visibility == View.VISIBLE && binding.controlsRoot.alpha == 1f) {
            hideControls()
        } else {
            showControls()
        }
    }

    private fun showQuickHint(text: String) {
        binding.seekHint.text = text
        binding.seekHint.visibility = View.VISIBLE
        handler.removeCallbacks(hideHintRunnable)
        handler.postDelayed(hideHintRunnable, 900L)
    }

    private val hideHintRunnable = Runnable { binding.seekHint.visibility = View.GONE }

    private fun setLocked(value: Boolean) {
        locked = value
        binding.lockOnly.visibility = if (value) View.VISIBLE else View.GONE
        if (value) {
            binding.controlsRoot.visibility = View.GONE
            handler.removeCallbacks(hideControlsRunnable)
            showQuickHint(getString(R.string.locked_hint))
        } else {
            showControls()
        }
    }

    // ------------------------------------------------------------------ overflow menu

    private fun onOff(value: Boolean): String = getString(if (value) R.string.on else R.string.off)

    private fun repeatLabel(): String {
        val c = controller
        return when {
            c?.shuffleModeEnabled == true -> getString(R.string.shuffle)
            c?.repeatMode == Player.REPEAT_MODE_ONE -> getString(R.string.repeat_one)
            c?.repeatMode == Player.REPEAT_MODE_ALL -> getString(R.string.repeat_all)
            else -> getString(R.string.repeat_off)
        }
    }

    private fun showMoreMenu() {
        val actions = ArrayList<ActionSheet.Action>()
        actions.add(
            ActionSheet.Action(R.drawable.ic_queue, getString(R.string.queue)) {
                showQueueDialog()
            }
        )
        if (isVideo) {
            actions.add(
                ActionSheet.Action(R.drawable.ic_pip, getString(R.string.picture_in_picture)) {
                    enterPip()
                }
            )
            actions.add(
                ActionSheet.Action(
                    R.drawable.ic_fullscreen,
                    getString(if (isFullscreen) R.string.exit_fullscreen else R.string.fullscreen)
                ) {
                    toggleFullscreen()
                }
            )
            actions.add(
                ActionSheet.Action(
                    R.drawable.ic_night,
                    getString(R.string.night_mode),
                    subtitle = onOff(nightMode)
                ) {
                    toggleNightMode()
                }
            )
            actions.add(
                ActionSheet.Action(
                    R.drawable.ic_mirror,
                    getString(R.string.mirror),
                    subtitle = onOff(mirrored)
                ) {
                    toggleMirror()
                }
            )
            actions.add(
                ActionSheet.Action(
                    R.drawable.ic_tune,
                    getString(R.string.visual_enhancer),
                    subtitle = onOff(visualEnabled && colorFilter == 0)
                ) {
                    showVisualDialog()
                }
            )
            actions.add(
                ActionSheet.Action(
                    R.drawable.ic_filter,
                    getString(R.string.color_filter),
                    subtitle = colorFilterLabel(colorFilter)
                ) {
                    showColorFilterDialog()
                }
            )
            actions.add(
                ActionSheet.Action(R.drawable.ic_screenshot, getString(R.string.screenshot)) {
                    captureScreenshot()
                }
            )
            actions.add(
                ActionSheet.Action(
                    R.drawable.ic_subtitle,
                    getString(R.string.add_subtitle),
                    subtitle = if (subtitleDelayMs > 0) getString(R.string.subtitle_delay) + ": " + (subtitleDelayMs / 1000) + " s" else null
                ) {
                    subtitlePicker.launch(arrayOf("*/*"))
                }
            )
            actions.add(
                ActionSheet.Action(R.drawable.ic_cc, getString(R.string.subtitle_style)) {
                    SubtitleStyle.showDialog(this) { config ->
                        binding.playerView.subtitleView?.let { SubtitleStyle.apply(it, config) }
                    }
                }
            )
            actions.add(
                ActionSheet.Action(R.drawable.ic_timer, getString(R.string.subtitle_delay)) {
                    showSubtitleDelayDialog()
                }
            )
        }
        actions.add(
            ActionSheet.Action(
                if (isMuted) R.drawable.ic_volume else R.drawable.ic_volume_off,
                getString(if (isMuted) R.string.unmute else R.string.mute)
            ) {
                toggleMute()
            }
        )
        actions.add(
            ActionSheet.Action(
                R.drawable.ic_headphones,
                getString(R.string.background_play),
                subtitle = onOff(backgroundPlay)
            ) {
                toggleBackgroundPlay()
            }
        )
        actions.add(
            ActionSheet.Action(R.drawable.ic_equalizer, getString(R.string.equalizer)) {
                openEqualizer()
            }
        )
        actions.add(
            ActionSheet.Action(R.drawable.ic_ab_repeat, getString(R.string.ab_repeat)) {
                showAbDialog()
            }
        )
        actions.add(
            ActionSheet.Action(R.drawable.ic_timer, getString(R.string.sleep_timer)) {
                showTimerDialog()
            }
        )
        actions.add(
            ActionSheet.Action(
                R.drawable.ic_repeat,
                getString(R.string.repeat_mode),
                subtitle = repeatLabel()
            ) {
                showRepeatDialog()
            }
        )
        actions.add(
            ActionSheet.Action(
                R.drawable.ic_next,
                getString(R.string.auto_play_next),
                subtitle = onOff(autoNext)
            ) {
                toggleAutoNext()
            }
        )
        actions.add(
            ActionSheet.Action(R.drawable.ic_bookmark, getString(R.string.bookmarks)) {
                showBookmarksDialog()
            }
        )
        val uri = currentUri?.let { Uri.parse(it) }
        val favorite = uri != null && FavoriteStore.isFavorite(this, uri)
        actions.add(
            ActionSheet.Action(
                R.drawable.ic_favorite,
                getString(if (favorite) R.string.remove_favorite else R.string.favorite)
            ) {
                toggleFavorite()
            }
        )
        actions.add(
            ActionSheet.Action(R.drawable.ic_info, getString(R.string.properties)) {
                showPropertiesDialog()
            }
        )
        actions.add(
            ActionSheet.Action(R.drawable.ic_feedback, getString(R.string.playback_issue)) {
                showPlaybackIssueDialog()
            }
        )
        val scheme = uri?.scheme?.lowercase()
        val isRemote = scheme == "http" || scheme == "https" || scheme == "rtsp" || scheme == "rtmp"
        if (!isRemote) {
            actions.add(
                ActionSheet.Action(
                    R.drawable.ic_trash,
                    getString(R.string.delete),
                    destructive = true
                ) {
                    confirmDelete()
                }
            )
        }
        ActionSheet.show(supportFragmentManager, null, actions)
    }

    private fun showRepeatDialog() {
        val labels = arrayOf(
            getString(R.string.repeat_off),
            getString(R.string.repeat_all),
            getString(R.string.repeat_one),
            getString(R.string.shuffle)
        )
        val c = controller
        val checked = when {
            c?.shuffleModeEnabled == true -> 3
            c?.repeatMode == Player.REPEAT_MODE_ONE -> 2
            c?.repeatMode == Player.REPEAT_MODE_ALL -> 1
            else -> 0
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.repeat_mode)
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                val player = controller
                if (player != null) {
                    when (which) {
                        0 -> {
                            player.shuffleModeEnabled = false
                            player.repeatMode = Player.REPEAT_MODE_OFF
                        }
                        1 -> {
                            player.shuffleModeEnabled = false
                            player.repeatMode = Player.REPEAT_MODE_ALL
                        }
                        2 -> {
                            player.shuffleModeEnabled = false
                            player.repeatMode = Player.REPEAT_MODE_ONE
                        }
                        else -> {
                            player.shuffleModeEnabled = true
                            player.repeatMode = Player.REPEAT_MODE_ALL
                        }
                    }
                }
                Prefs.edit(this)
                    .putInt(Prefs.KEY_PLAYER_REPEAT, player?.repeatMode ?: Player.REPEAT_MODE_OFF)
                    .putBoolean("player_shuffle", which == 3)
                    .apply()
                showQuickHint(labels[which])
                dialog.dismiss()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun toggleAutoNext() {
        autoNext = !autoNext
        Prefs.edit(this).putBoolean(Prefs.KEY_AUTO_NEXT, autoNext).apply()
        showQuickHint(getString(R.string.auto_play_next) + ": " + onOff(autoNext))
    }

    // ------------------------------------------------------------------ gestures

    @SuppressLint("ClickableViewAccessibility")
    private fun setupGestures() {
        val detector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                toggleControls()
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (locked || !Prefs.bool(applicationContext, Prefs.KEY_DOUBLE_TAP, true)) return true
                val forward = e.x >= binding.playerView.width / 2f
                seekBy(
                    if (forward) Prefs.seekInterval(applicationContext)
                    else -Prefs.seekInterval(applicationContext)
                )
                return true
            }

            override fun onLongPress(e: MotionEvent) {
                if (locked) return
                if (Prefs.bool(applicationContext, Prefs.KEY_LONG_PRESS_SPEED, true)) {
                    val c = controller ?: return
                    speedBeforeHold = c.playbackParameters.speed
                    holdingSpeed = true
                    val speed = Prefs.string(applicationContext, Prefs.KEY_LONG_PRESS_VALUE, "2").toFloatOrNull() ?: 2f
                    if (Prefs.bool(applicationContext, Prefs.KEY_VIBRATION, true)) {
                        binding.playerView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    }
                    c.setPlaybackSpeed(speed)
                    showQuickHint("${speed}x")
                }
            }
        })

        gestureDetector = detector
    }

    private var gestureDetector: GestureDetector? = null

    @SuppressLint("ClickableViewAccessibility")
    private fun handleTouch(event: MotionEvent) {
        gestureDetector?.onTouchEvent(event)
        if (locked || !gesturesEnabled) return
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                downPosition = controller?.currentPosition ?: 0L
                gestureMode = 0
                startBrightness = currentWindowBrightness()
                startVolume = audioManager().getStreamVolume(AudioManager.STREAM_MUSIC)
                lastVolume = startVolume
            }

            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - downX
                val dy = event.y - downY
                if (holdingSpeed) return
                val slop = touchSlop
                if (gestureMode == 0 && max(abs(dx), abs(dy)) > slop) {
                    gestureMode = when {
                        abs(dx) > abs(dy) -> 3
                        downX < binding.playerView.width / 2f -> 1
                        else -> 2
                    }
                }
                when (gestureMode) {
                    1 -> {
                        val ratio = -dy / binding.playerView.height
                        val brightness = (startBrightness + ratio).coerceIn(0.05f, 1f)
                        setWindowBrightness(brightness)
                        showQuickHint(
                            getString(R.string.brightness_value, (brightness * 100).toInt())
                        )
                    }
                    2 -> {
                        val manager = audioManager()

                        val ratio = -dy / binding.playerView.height
                        val target = (startVolume + ratio * maxVolume + 0.5f)
                            .toInt()
                            .coerceIn(0, maxVolume)
                        if (lastVolume == target) return
                        lastVolume = target
                        manager.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
                        showQuickHint(
                            getString(
                                R.string.volume_value,
                                (target * 100f / maxVolume).toInt()
                            )
                        )
                    }
                    3 -> {
                        val duration = controller?.duration ?: 0L
                        if (duration > 0) {
                            val target = (downPosition + (dx / binding.playerView.width) * minOf(duration, 120_000L))
                                .toLong()
                                .coerceIn(0L, duration)
                            binding.seekBar.progress = (target * 1000 / duration).toInt()
                            binding.currentTime.text = formatTime(target)
                            showQuickHint(
                                formatTime(target) + " / " + formatTime(duration)
                            )
                        }
                    }
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (holdingSpeed) {
                    holdingSpeed = false
                    controller?.setPlaybackSpeed(speedBeforeHold)
                }
                if (gestureMode == 3 && event.actionMasked == MotionEvent.ACTION_UP) {
                    val duration = controller?.duration ?: 0L
                    if (duration > 0) {
                        val dx = event.x - downX
                        val target = (downPosition + (dx / binding.playerView.width) * minOf(duration, 120_000L))
                            .toLong()
                            .coerceIn(0L, duration)
                        controller?.seekTo(target)
                    }
                }
                if (gestureMode == 1) saveWindowBrightness()
                gestureMode = 0
            }
        }
    }

    // ------------------------------------------------------------------ brightness / volume

    private fun currentWindowBrightness(): Float {
        val value = window.attributes.screenBrightness
        if (value >= 0f) return value
        val system = runCatching {
            Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS)
        }.getOrDefault(128)
        return (system / 255f).coerceIn(0.05f, 1f)
    }

    private fun setWindowBrightness(value: Float) {
        window.attributes = window.attributes.apply {
            screenBrightness = value.coerceIn(0.05f, 1f)
        }
    }

    private fun saveWindowBrightness() {
        if (Prefs.bool(this, Prefs.KEY_REMEMBER_BRIGHTNESS, false)) {
            Prefs.edit(this)
                .putFloat(Prefs.KEY_PLAYER_BRIGHTNESS, window.attributes.screenBrightness)
                .apply()
        }
    }

    private fun audioManager(): AudioManager =
        getSystemService(Context.AUDIO_SERVICE) as AudioManager

    // ------------------------------------------------------------------ quick actions

    private fun toggleNightMode() {
        nightMode = !nightMode
        binding.brightnessDim.alpha = if (nightMode) 0.35f else 0f
        showQuickHint(getString(R.string.night_mode) + ": " + onOff(nightMode))
    }

    private fun toggleMirror() {
        mirrored = !mirrored
        binding.playerView.scaleX = if (mirrored) -1f else 1f
        showQuickHint(getString(R.string.mirror) + ": " + onOff(mirrored))
    }

    private fun toggleMute() {
        val manager = audioManager()
        isMuted = !isMuted
        manager.adjustStreamVolume(
            AudioManager.STREAM_MUSIC,
            if (isMuted) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE,
            0
        )
        showQuickHint(getString(if (isMuted) R.string.unmute else R.string.mute))
    }

    private fun toggleBackgroundPlay() {
        backgroundPlay = !backgroundPlay
        Prefs.edit(this).putBoolean(Prefs.KEY_PLAYER_BACKGROUND, backgroundPlay).apply()
        Toast.makeText(
            this,
            if (backgroundPlay) R.string.background_play_on else R.string.background_play_off,
            Toast.LENGTH_SHORT
        ).show()
        showQuickHint(getString(R.string.background_play) + ": " + onOff(backgroundPlay))
    }

    private fun showOrientationDialog() {
        val labels = arrayOf(
            getString(R.string.rotate_landscape),
            getString(R.string.rotate_portrait),
            getString(R.string.rotate_sensor)
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.screen_orientation)
            .setItems(labels) { _, which ->
                requestedOrientation = when (which) {
                    0 -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                    1 -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                    else -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR
                }
                showQuickHint(labels[which])
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun toggleFullscreen() {
        isFullscreen = !isFullscreen
        val bars = WindowInsetsControllerCompat(window, binding.root)
        if (isFullscreen) {
            requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            bars.hide(WindowInsetsCompat.Type.statusBars())
            bars.hide(WindowInsetsCompat.Type.navigationBars())
        } else {
            requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            bars.show(WindowInsetsCompat.Type.statusBars())
            bars.hide(WindowInsetsCompat.Type.navigationBars())
        }
        showQuickHint(getString(if (isFullscreen) R.string.exit_fullscreen else R.string.fullscreen))
    }

    // ------------------------------------------------------------------ dialogs

    private fun showSpeedDialog() {
        val speeds = floatArrayOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f, 4f)
        val labels = speeds.map { speedLabel(it) }.toTypedArray()
        val current = controller?.playbackParameters?.speed ?: 1f
        val checked = speeds.indexOfFirst { abs(it - current) < 0.01f }.coerceAtLeast(3)
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.speed)
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                controller?.setPlaybackSpeed(speeds[which])
                Prefs.edit(this).putFloat(Prefs.KEY_PLAYER_SPEED, speeds[which]).apply()
                updateSpeedUi()
                dialog.dismiss()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun speedLabel(speed: Float): String =
        if (speed % 1f == 0f) "${speed.toInt()}x"
        else String.format(Locale.US, "%.2f", speed).trimEnd('0').trimEnd('.') + "x"

    @UnstableApi
    private fun showAspectDialog() {
        val labels = arrayOf(
            getString(R.string.aspect_fit),
            getString(R.string.aspect_stretch),
            getString(R.string.aspect_crop)
        )
        val currentMode = binding.playerView.resizeMode
        val checked = when (currentMode) {
            AspectRatioFrameLayout.RESIZE_MODE_FILL -> 1
            AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> 2
            else -> 0
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.aspect_ratio)
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                applyAspectMode(which)
                if (Prefs.bool(this, Prefs.KEY_REMEMBER_RATIO, false)) {
                    Prefs.edit(this).putInt(Prefs.KEY_PLAYER_RATIO, which).apply()
                }
                showQuickHint(labels[which])
                dialog.dismiss()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun applyAspectMode(mode: Int) {
        binding.playerView.resizeMode = when (mode) {
            1 -> AspectRatioFrameLayout.RESIZE_MODE_FILL
            2 -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
        }
    }

    private fun showTracksDialog(text: Boolean) {
        val c = controller ?: return
        val type = if (text) C.TRACK_TYPE_TEXT else C.TRACK_TYPE_AUDIO
        val labels = ArrayList<String>()
        val actions = ArrayList<() -> Unit>()

        if (text) {
            labels.add(getString(R.string.subtitle_off))
            actions.add { setTrackTypeEnabled(false, C.TRACK_TYPE_TEXT) }
        }

        c.currentTracks.groups.forEach { group ->
            if (group.type != type) return@forEach
            for (i in 0 until group.length) {
                if (!group.isTrackSupported(i)) continue
                val format = group.getTrackFormat(i)
                val label = format.label
                    ?: format.language
                    ?: (if (text) getString(R.string.subtitle) else getString(R.string.audio_track)) +
                    " " + (labels.size + 1)
                labels.add(
                    if (group.isSelected) "✓ $label" else label
                )
                actions.add {
                    val builder = c.trackSelectionParameters.buildUpon()
                    if (text) builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                    builder.setOverrideForType(
                        TrackSelectionOverride(group.mediaTrackGroup, i)
                    )
                    c.trackSelectionParameters = builder.build()
                    showQuickHint(label)
                }
            }
        }

        if (labels.isEmpty()) {
            Toast.makeText(
                this,
                if (text) R.string.no_subtitles else R.string.no_audio_tracks,
                Toast.LENGTH_SHORT
            ).show()
            return
        }

        MaterialAlertDialogBuilder(this)
            .setTitle(if (text) R.string.subtitle else R.string.audio_track)
            .setItems(labels.toTypedArray()) { _, which -> actions[which].invoke() }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun setTrackTypeEnabled(enabled: Boolean, type: Int) {
        val c = controller ?: return
        val builder = c.trackSelectionParameters.buildUpon()
        builder.setTrackTypeDisabled(type, !enabled)
        if (!enabled) builder.clearOverridesOfType(type)
        c.trackSelectionParameters = builder.build()
        showQuickHint(getString(if (enabled) R.string.subtitle_on else R.string.subtitle_off))
    }

    private fun showQueueDialog() {
        val c = controller ?: return
        val count = c.mediaItemCount
        if (count == 0) {
            Toast.makeText(this, R.string.queue_empty, Toast.LENGTH_SHORT).show()
            return
        }
        val labels = ArrayList<String>()
        for (i in 0 until count) {
            val title = c.getMediaItemAt(i).mediaMetadata.title?.toString()
                ?: getString(R.string.unknown)
            labels.add(title)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.queue)
            .setItems(labels.toTypedArray()) { _, which ->
                c.seekToDefaultPosition(which)
                c.play()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showTimerDialog() {
        // 0 = off, 1 = end of video, 2.. = minutes
        val labels = arrayOf(
            getString(R.string.timer_off),
            getString(R.string.sleep_timer_end_of_video),
            getString(R.string.minutes, 10),
            getString(R.string.minutes, 20),
            getString(R.string.minutes, 30),
            getString(R.string.minutes, 60),
            getString(R.string.custom_minutes)
        )
        val minutes = intArrayOf(0, -1, 10, 20, 30, 60, -2)
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.sleep_timer)
            .setItems(labels) { _, which ->
                clearSleepTimer()
                when (val value = minutes[which]) {
                    0 -> Toast.makeText(this, R.string.sleep_timer_off, Toast.LENGTH_SHORT).show()
                    -1 -> {
                        if (isVideo) {
                            endOfVideoTimer = true
                            Toast.makeText(this, R.string.sleep_timer_end_set, Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(this, R.string.sleep_timer_end_set, Toast.LENGTH_SHORT).show()
                        }
                    }
                    -2 -> showCustomTimerDialog()
                    else -> {
                        val runnable = Runnable {
                            controller?.pause()
                            Toast.makeText(this, R.string.sleep_timer_off, Toast.LENGTH_SHORT).show()
                        }
                        sleepRunnable = runnable
                        handler.postDelayed(runnable, value * 60_000L)
                        Toast.makeText(
                            this,
                            getString(R.string.sleep_timer_set, value),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun clearSleepTimer() {
        sleepRunnable?.let { handler.removeCallbacks(it) }
        sleepRunnable = null
        endOfVideoTimer = false
    }

    private fun showCustomTimerDialog() {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = getString(R.string.custom_minutes_hint)
            setSingleLine(true)
        }
        val pad = (20 * resources.displayMetrics.density).toInt()
        val container = android.widget.FrameLayout(this).apply {
            setPadding(pad, pad / 2, pad, 0)
            addView(input)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.custom_minutes)
            .setView(container)
            .setPositiveButton(R.string.apply) { _, _ ->
                val value = input.text.toString().trim().toIntOrNull()
                if (value == null || value !in 1..600) {
                    Toast.makeText(this, R.string.custom_minutes_invalid, Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val runnable = Runnable {
                    controller?.pause()
                    Toast.makeText(this, R.string.sleep_timer_off, Toast.LENGTH_SHORT).show()
                }
                sleepRunnable = runnable
                handler.postDelayed(runnable, value * 60_000L)
                Toast.makeText(this, getString(R.string.sleep_timer_set, value), Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showAbDialog() {
        val c = controller ?: return
        val options = arrayOf(
            getString(R.string.set_a),
            getString(R.string.set_b),
            getString(R.string.ab_clear)
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.ab_repeat)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> {
                        abA = c.currentPosition
                        if (abB <= abA) abB = -1L
                        Toast.makeText(
                            this,
                            getString(R.string.ab_a_set, formatTime(abA)),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    1 -> {
                        abB = c.currentPosition
                        if (abA < 0 || abB <= abA) {
                            abA = 0L
                        }
                        Toast.makeText(
                            this,
                            getString(R.string.ab_b_set, formatTime(abB)),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    else -> {
                        abA = -1L
                        abB = -1L
                        Toast.makeText(this, R.string.ab_clear, Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun themeColor(attr: Int): Int {
        val tv = android.util.TypedValue()
        theme.resolveAttribute(attr, tv, true)
        return if (tv.resourceId != 0) ContextCompat.getColor(this, tv.resourceId) else tv.data
    }

    private fun showVisualDialog() {
        val density = resources.displayMetrics.density
        val pad = (20 * density).toInt()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
        }

        val onSurface = themeColor(com.google.android.material.R.attr.colorOnSurface)
        val primary = themeColor(androidx.appcompat.R.attr.colorPrimary)
        lateinit var brightnessBar: SeekBar
        lateinit var contrastBar: SeekBar
        lateinit var saturationBar: SeekBar
        lateinit var hueBar: SeekBar
        val presetButtons = ArrayList<android.widget.Button>()

        fun refreshPresetButtons() {
            presetButtons.forEachIndexed { index, button ->
                button.setTextColor(if (index == visualPreset) primary else onSurface)
            }
        }

        val enabled = CheckBox(this).apply {
            text = getString(R.string.visual_enhancer)
            isChecked = visualEnabled && colorFilter == 0
            setTextColor(onSurface)
            setOnCheckedChangeListener { _, checked ->
                visualEnabled = checked
                if (checked && colorFilter != 0) {
                    colorFilter = 0
                    Prefs.edit(this@PlayerActivity).putInt(Prefs.KEY_COLOR_FILTER, 0).apply()
                }
                applyVisualEffects(true)
            }
        }
        container.addView(enabled)

        val presetRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, (8 * density).toInt(), 0, 0)
        }
        val presetLabels = intArrayOf(
            R.string.preset_custom, R.string.preset_cinema, R.string.preset_vivid, R.string.preset_soft
        )
        for (i in presetLabels.indices) {
            val button = android.widget.Button(
                this,
                null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle
            ).apply {
                text = getString(presetLabels[i])
                textSize = 12f
                isAllCaps = false
                minWidth = 0
                minimumWidth = 0
                setPadding(0, 0, 0, 0)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = if (i < presetLabels.lastIndex) (4 * density).toInt() else 0
                }
                setOnClickListener {
                    selectVisualPreset(i)
                    brightnessBar.progress = ((visualBrightness + 1f) / 2f * 100f).toInt().coerceIn(0, 100)
                    contrastBar.progress = ((visualContrast + 1f) / 2f * 100f).toInt().coerceIn(0, 100)
                    saturationBar.progress = (visualSaturation + 100f).toInt().coerceIn(0, 200)
                    hueBar.progress = (visualHue + 180f).toInt().coerceIn(0, 360)
                    refreshPresetButtons()
                }
            }
            presetButtons.add(button)
            presetRow.addView(button)
        }
        container.addView(presetRow)
        refreshPresetButtons()

        fun markCustom() {
            if (visualPreset != 0) {
                visualPreset = 0
                refreshPresetButtons()
            }
        }

        brightnessBar = addSlider(
            container,
            getString(R.string.brightness),
            0,
            100,
            ((visualBrightness + 1f) / 2f * 100f).toInt().coerceIn(0, 100),
            onStop = { applyVisualEffects(false) }
        ) { progress ->
            visualBrightness = (progress - 50) / 50f
            markCustom()
        }

        contrastBar = addSlider(
            container,
            getString(R.string.contrast),
            0,
            100,
            ((visualContrast + 1f) / 2f * 100f).toInt().coerceIn(0, 100),
            onStop = { applyVisualEffects(false) }
        ) { progress ->
            visualContrast = (progress - 50) / 50f
            markCustom()
        }

        saturationBar = addSlider(
            container,
            getString(R.string.saturation),
            0,
            200,
            (visualSaturation + 100f).toInt().coerceIn(0, 200),
            onStop = { applyVisualEffects(false) }
        ) { progress ->
            visualSaturation = progress - 100f
            markCustom()
        }

        hueBar = addSlider(
            container,
            getString(R.string.visual_hue),
            0,
            360,
            (visualHue + 180f).toInt().coerceIn(0, 360),
            onStop = { applyVisualEffects(false) }
        ) { progress ->
            visualHue = (progress - 180f).toFloat()
            markCustom()
        }

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.visual_enhancer_title)
            .setView(container)
            .setPositiveButton(R.string.apply) { _, _ ->
                applyVisualEffects(true)
            }
            .setNeutralButton(R.string.reset) { _, _ ->
                visualEnabled = true
                colorFilter = 0
                visualPreset = 0
                visualBrightness = 0f
                visualContrast = 0f
                visualSaturation = 0f
                visualHue = 0f
                brightnessBar.progress = 50
                contrastBar.progress = 50
                saturationBar.progress = 100
                hueBar.progress = 180
                refreshPresetButtons()
                applyVisualEffects(true)
            }
            .setNegativeButton(R.string.close, null)
            .create()

        dialog.setOnDismissListener {
            Prefs.edit(this)
                .putBoolean(KEY_VISUAL_ENABLED, visualEnabled)
                .putFloat(KEY_VISUAL_BRIGHTNESS, visualBrightness)
                .putFloat(KEY_VISUAL_CONTRAST, visualContrast)
                .putFloat(KEY_VISUAL_SATURATION, visualSaturation)
                .putFloat(KEY_VISUAL_HUE, visualHue)
                .putInt(Prefs.KEY_VISUAL_PRESET, visualPreset)
                .putInt(Prefs.KEY_COLOR_FILTER, colorFilter)
                .apply()
        }
        dialog.show()
    }

    private fun selectVisualPreset(index: Int) {
        visualPreset = index.coerceIn(0, VISUAL_PRESETS.size - 1)
        val preset = VISUAL_PRESETS[visualPreset]
        visualBrightness = preset[0]
        visualContrast = preset[1]
        visualSaturation = preset[2]
        visualHue = preset[3]
        applyVisualEffects(false)
    }

    private fun addSlider(
        parent: LinearLayout,
        label: String,
        min: Int,
        max: Int,
        initial: Int,
        onStop: (() -> Unit)? = null,
        onChange: (Int) -> Unit
    ): SeekBar {
        val onSurface = themeColor(com.google.android.material.R.attr.colorOnSurface)
        val primary = themeColor(androidx.appcompat.R.attr.colorPrimary)
        val title = TextView(this).apply {
            text = label
            setTextColor(onSurface)
            textSize = 14f
            setPadding(0, (14 * resources.displayMetrics.density).toInt(), 0, 0)
        }
        val bar = SeekBar(this).apply {
            this.max = max - min
            progress = (initial - min).coerceIn(0, max - min)
            progressTintList = android.content.res.ColorStateList.valueOf(primary)
            thumbTintList = android.content.res.ColorStateList.valueOf(primary)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) onChange(progress + min)
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    onStop?.invoke()
                }
            })
        }
        parent.addView(title)
        parent.addView(bar)
        return bar
    }

    private fun applyVisualEffects(toast: Boolean) {
        prefsPersistVisual()
        val c = controller ?: return
        visualBrightness = visualBrightness.coerceIn(-1f, 1f)
        visualContrast = visualContrast.coerceIn(-1f, 1f)
        visualSaturation = visualSaturation.coerceIn(-100f, 100f)
        visualHue = visualHue.coerceIn(-180f, 180f)
        val args = Bundle().apply {
            putBoolean(PlayerCommands.KEY_VE_ENABLED, visualEnabled)
            putFloat(PlayerCommands.KEY_VE_BRIGHTNESS, visualBrightness)
            putFloat(PlayerCommands.KEY_VE_CONTRAST, visualContrast)
            putFloat(PlayerCommands.KEY_VE_SATURATION, visualSaturation)
            putFloat(PlayerCommands.KEY_VE_HUE, visualHue)
            putInt(PlayerCommands.KEY_VE_FILTER, colorFilter)
        }
        runCatching {
            c.sendCustomCommand(
                SessionCommand(PlayerCommands.ACTION_SET_VISUAL_EFFECTS, Bundle.EMPTY),
                args
            )
        }
        if (toast) {
            val message = when {
                colorFilter != 0 -> getString(R.string.color_filter_turned_on, colorFilterLabel(colorFilter))
                visualEnabled -> getString(
                    R.string.visual_enhancer_applied
                ) + " · " + getString(
                    when (visualPreset) {
                        1 -> R.string.preset_cinema
                        2 -> R.string.preset_vivid
                        3 -> R.string.preset_soft
                        else -> R.string.preset_custom
                    }
                )
                else -> getString(R.string.visual_enhancer_off)
            }
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        }
    }

    private fun prefsPersistVisual() {
        Prefs.edit(this)
            .putBoolean(KEY_VISUAL_ENABLED, visualEnabled)
            .putFloat(KEY_VISUAL_BRIGHTNESS, visualBrightness)
            .putFloat(KEY_VISUAL_CONTRAST, visualContrast)
            .putFloat(KEY_VISUAL_SATURATION, visualSaturation)
            .putFloat(KEY_VISUAL_HUE, visualHue)
            .putInt(Prefs.KEY_VISUAL_PRESET, visualPreset)
            .putInt(Prefs.KEY_COLOR_FILTER, colorFilter)
            .apply()
    }

    private fun colorFilterLabel(mode: Int): String = when (mode) {
        1 -> getString(R.string.color_filter_rg)
        2 -> getString(R.string.color_filter_gr)
        3 -> getString(R.string.color_filter_by)
        else -> getString(R.string.timer_off)
    }

    private fun showColorFilterDialog() {
        val labels = arrayOf(
            getString(R.string.timer_off),
            getString(R.string.color_filter_rg),
            getString(R.string.color_filter_gr),
            getString(R.string.color_filter_by)
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.color_filter)
            .setMessage(R.string.color_filter_desc)
            .setSingleChoiceItems(labels, colorFilter) { dialog, which ->
                colorFilter = which
                if (which != 0) {
                    if (visualEnabled) {
                        visualEnabled = false
                        Toast.makeText(this, R.string.color_filter_conflict, Toast.LENGTH_SHORT).show()
                    }
                }
                applyVisualEffects(true)
                dialog.dismiss()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    // ------------------------------------------------------------------ screenshot

    private fun captureScreenshot() {
        if (!isVideo) {
            Toast.makeText(this, R.string.screenshot_failed, Toast.LENGTH_SHORT).show()
            return
        }
        val surface = binding.playerView.videoSurfaceView
        val width = surface?.width ?: 0
        val height = surface?.height ?: 0
        if (surface == null || width <= 0 || height <= 0) {
            Toast.makeText(this, R.string.screenshot_failed, Toast.LENGTH_SHORT).show()
            return
        }
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val handler = Handler(Looper.getMainLooper())
        when (surface) {
            is SurfaceView -> {
                runCatching {
                    PixelCopy.request(
                        surface,
                        bitmap,
                        { result ->
                            if (result == PixelCopy.SUCCESS) saveScreenshot(bitmap)
                            else Toast.makeText(this, R.string.screenshot_failed, Toast.LENGTH_SHORT).show()
                        },
                        handler
                    )
                }.onFailure {
                    Toast.makeText(this, R.string.screenshot_failed, Toast.LENGTH_SHORT).show()
                }
            }
            is TextureView -> {
                surface.bitmap?.let { saveScreenshot(it) }
                    ?: Toast.makeText(this, R.string.screenshot_failed, Toast.LENGTH_SHORT).show()
            }
            else -> Toast.makeText(this, R.string.screenshot_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun saveScreenshot(bitmap: Bitmap) {
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val name = "Samosa_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".png"
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        val values = ContentValues().apply {
                            put(MediaStore.Images.Media.DISPLAY_NAME, name)
                            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/SamosaPlayer")
                            put(MediaStore.Images.Media.IS_PENDING, 1)
                        }
                        val resolver = contentResolver
                        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                            ?: return@runCatching false
                        resolver.openOutputStream(uri)?.use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                        values.clear()
                        values.put(MediaStore.Images.Media.IS_PENDING, 0)
                        resolver.update(uri, values, null, null)
                        true
                    } else {
                        val dir = java.io.File(
                            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                            "SamosaPlayer"
                        )
                        if (!dir.exists()) dir.mkdirs()
                        val file = java.io.File(dir, name)
                        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                        MediaStore.Images.Media.insertImage(contentResolver, file.absolutePath, name, null)
                        true
                    }
                }.getOrDefault(false)
            }
            Toast.makeText(
                this@PlayerActivity,
                if (ok) R.string.screenshot_saved else R.string.screenshot_failed,
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    // ------------------------------------------------------------------ bookmarks

    private fun showBookmarksDialog() {
        val uri = currentUri ?: return
        val c = controller ?: return
        val bookmarks = BookmarkStore.list(this).filter { it.uri == uri }
        val labels = ArrayList<String>()
        labels.add("+ " + getString(R.string.add_bookmark))
        bookmarks.forEach { labels.add(getString(R.string.bookmark_at_time, formatTime(it.positionMs))) }
        if (bookmarks.isNotEmpty()) labels.add(getString(R.string.action_delete_all_bookmarks))
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.bookmarks)
            .setItems(labels.toTypedArray()) { dialog, which ->
                when {
                    which == 0 -> {
                        addBookmark()
                        dialog.dismiss()
                    }
                    which <= bookmarks.size -> {
                        c.seekTo(bookmarks[which - 1].positionMs)
                        showQuickHint(formatTime(bookmarks[which - 1].positionMs))
                        dialog.dismiss()
                    }
                    else -> {
                        showDeleteAllBookmarksDialog()
                        dialog.dismiss()
                    }
                }
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun showDeleteAllBookmarksDialog() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.action_delete_all_bookmarks)
            .setMessage(R.string.action_delete_all_bookmarks)
            .setPositiveButton(R.string.delete) { _, _ ->
                BookmarkStore.clear(this)
                Toast.makeText(this, R.string.bookmark_removed, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    // ------------------------------------------------------------------ properties / issue report

    private fun showPropertiesDialog() {
        val c = controller
        val uriString = currentUri
        val uri = uriString?.let { Uri.parse(it) }
        val lines = ArrayList<String>()
        lines.add(getString(R.string.property_file) + ": " + (currentTitle ?: getString(R.string.unknown)))
        if (uri != null) {
            val scheme = uri.scheme?.lowercase()
            if (scheme == "http" || scheme == "https" || scheme == "rtsp" || scheme == "rtmp") {
                lines.add(getString(R.string.property_location) + ": " + uriString)
                lines.add(getString(R.string.property_format) + ": " + (currentMime ?: getString(R.string.unknown)))
            } else {
                lifecycleScope.launch {
                    val info = withContext(Dispatchers.IO) { queryFileInfo(uri) }
                    val message = buildString {
                        lines.forEach { appendLine(it) }
                        if (info != null) {
                            appendLine(getString(R.string.property_location) + ": " + info.path)
                            appendLine(getString(R.string.property_size) + ": " + com.samosa.player.util.Formatters.size(info.size))
                            appendLine(getString(R.string.property_date) + ": " + info.date)
                        }
                        appendTrackDetails(this, c)
                    }.trim()
                    MaterialAlertDialogBuilder(this@PlayerActivity)
                        .setTitle(R.string.properties)
                        .setMessage(message)
                        .setPositiveButton(R.string.ok, null)
                        .show()
                }
                return
            }
        }
        val message = buildString {
            lines.forEach { appendLine(it) }
            appendTrackDetails(this, c)
        }.trim()
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.properties)
            .setMessage(message)
            .setPositiveButton(R.string.ok, null)
            .show()
    }

    private data class FileInfo(val path: String, val size: Long, val date: String)

    private fun queryFileInfo(uri: Uri): FileInfo? {
        var name: String? = null
        var size = 0L
        var modified = 0L
        runCatching {
            contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    name = cursor.getString(0)
                    if (!cursor.isNull(1)) size = cursor.getLong(1)
                }
            }
        }
        if (uri.scheme == "file") {
            val file = uri.path?.let { java.io.File(it) }
            if (file != null) {
                if (name == null) name = file.name
                if (size == 0L) size = file.length()
                modified = file.lastModified()
            }
        }
        if (modified == 0L) {
            runCatching {
                contentResolver.query(uri, arrayOf(android.provider.MediaStore.MediaColumns.DATE_MODIFIED), null, null, null)
                    ?.use { cursor ->
                        if (cursor.moveToFirst() && !cursor.isNull(0)) {
                            val value = cursor.getLong(0)
                            modified = if (value < 10_000_000_000L) value * 1000L else value
                        }
                    }
            }
        }
        val path = when {
            uri.scheme == "file" -> uri.path ?: uri.toString()
            else -> Uri.decode(uri.toString().substringAfter("document/", uri.toString()))
        }
        val date = if (modified > 0) SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(modified)) else "-"
        return FileInfo(path, size, date)
    }

    private fun appendTrackDetails(sb: StringBuilder, c: MediaController?) {
        val duration = c?.duration ?: 0L
        if (duration > 0L && duration != C.TIME_UNSET) {
            sb.appendLine(getString(R.string.property_length) + ": " + formatTime(duration))
        }
        c?.currentTracks?.groups?.forEach { group ->
            for (i in 0 until group.length) {
                val format = group.getTrackFormat(i)
                when (group.type) {
                    C.TRACK_TYPE_VIDEO -> {
                        if (format.width > 0 && format.height > 0) {
                            sb.appendLine(getString(R.string.property_resolution) + ": ${format.width} x ${format.height}")
                        }
                        format.codecs?.let { sb.appendLine(getString(R.string.property_video_codec) + ": " + it) }
                        if (format.bitrate > 0) {
                            sb.appendLine(getString(R.string.property_bitrate) + ": " + (format.bitrate / 1000) + " kbps")
                        }
                    }
                    C.TRACK_TYPE_AUDIO -> {
                        format.codecs?.let { sb.appendLine(getString(R.string.property_audio_codec) + ": " + it) }
                        format.sampleMimeType?.let {
                            if (format.codecs == null) sb.appendLine(getString(R.string.property_audio_codec) + ": " + it)
                        }
                        format.language?.let { sb.appendLine(getString(R.string.preferred_audio_language) + ": " + it) }
                    }
                }
            }
        }
    }

    private fun showPlaybackIssueDialog() {
        val labels = arrayOf(
            getString(R.string.playback_issue_no_sound),
            getString(R.string.playback_issue_black_screen),
            getString(R.string.playback_issue_video_lagging),
            getString(R.string.playback_issue_av_out_of_sync),
            getString(R.string.playback_issue_subtitle)
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.playback_issue)
            .setMessage(R.string.playback_issue_desc)
            .setItems(labels) { _, which ->
                sendIssueReport(labels[which])
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun sendIssueReport(issue: String) {
        val c = controller
        val details = buildString {
            appendLine("Issue: $issue")
            appendLine("File: ${currentTitle ?: getString(R.string.unknown)}")
            appendLine("Uri: ${currentUri ?: "-"}")
            appendLine("Mime: ${currentMime ?: "-"}")
            val position = c?.currentPosition ?: 0L
            val duration = c?.duration ?: 0L
            appendLine("Position: ${formatTime(position)} / ${formatTime(duration.coerceAtLeast(0L))}")
            appendLine("Size: ${binding.playerView.width}x${binding.playerView.height}")
            appendLine("Decoder: ${Prefs.string(this@PlayerActivity, Prefs.KEY_DECODER, "default")}")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE})")
            appendLine("Player: ${getString(R.string.app_name)}")
        }
        val intent = Intent(Intent.ACTION_SENDTO).apply {
            data = Uri.parse("mailto:")
            putExtra(Intent.EXTRA_SUBJECT, getString(R.string.playback_issue_subject) + ": " + issue)
            putExtra(Intent.EXTRA_TEXT, details)
        }
        runCatching { startActivity(intent) }.onFailure {
            val copyIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, getString(R.string.playback_issue_subject))
                putExtra(Intent.EXTRA_TEXT, details)
            }
            runCatching { startActivity(Intent.createChooser(copyIntent, getString(R.string.playback_issue))) }
                .onFailure { Toast.makeText(this, R.string.no_app, Toast.LENGTH_SHORT).show() }
        }
    }

    // ------------------------------------------------------------------ media actions

    private fun openCast() {
        val uri = currentUri
        if (uri == null) {
            Toast.makeText(this, R.string.cast_no_media, Toast.LENGTH_SHORT).show()
            return
        }
        CastDialog.show(supportFragmentManager, uri, currentTitle, currentMime)
    }

    private fun openEqualizer() {
        val connected = controller ?: return
        val command = SessionCommand(PlayerCommands.ACTION_AUDIO_SESSION_ID, Bundle.EMPTY)
        val resultFuture = connected.sendCustomCommand(command, Bundle.EMPTY)
        resultFuture.addListener({
            try {
                val result = resultFuture.get()
                val sessionId = result.extras.getInt(PlayerCommands.KEY_AUDIO_SESSION_ID, 0)
                if (sessionId == 0) {
                    Toast.makeText(this, R.string.equalizer_unavailable, Toast.LENGTH_SHORT).show()
                } else {
                    EqualizerDialog.show(this, sessionId)
                }
            } catch (t: Throwable) {
                Toast.makeText(this, R.string.equalizer_unavailable, Toast.LENGTH_SHORT).show()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun addBookmark() {
        val uri = currentUri ?: return
        val c = controller ?: return
        BookmarkStore.add(
            this,
            Uri.parse(uri),
            currentTitle ?: getString(R.string.unknown),
            c.currentPosition,
            c.duration.coerceAtLeast(0L)
        )
        Toast.makeText(this, R.string.bookmark_added, Toast.LENGTH_SHORT).show()
    }

    private fun toggleFavorite() {
        val media = currentMedia ?: return
        val added = FavoriteStore.toggle(this, media)
        Toast.makeText(
            this,
            if (added) R.string.favorite_added else R.string.favorite_removed,
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun confirmDelete() {
        val media = currentMedia ?: return
        if (media.uri.scheme == "http" || media.uri.scheme == "https") {
            Toast.makeText(this, R.string.cast_no_media, Toast.LENGTH_SHORT).show()
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.delete_confirm)
            .setMessage(R.string.delete_confirm_desc)
            .setPositiveButton(R.string.delete) { _, _ ->
                controller?.pause()
                lifecycleScope.launch {
                    val ok = withContext(Dispatchers.IO) {
                        TrashStore.moveToTrash(this@PlayerActivity, media)
                    }
                    if (ok) {
                        Toast.makeText(
                            this@PlayerActivity,
                            R.string.deleted_successfully,
                            Toast.LENGTH_SHORT
                        ).show()
                        finish()
                    } else {
                        Toast.makeText(
                            this@PlayerActivity,
                            R.string.error,
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    // ------------------------------------------------------------------ PiP / lifecycle

    private fun enterPip() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
        ) {
            val params = PictureInPictureParams.Builder()
                .setAspectRatio(Rational(16, 9))
                .build()
            runCatching { enterPictureInPictureMode(params) }
                .onFailure {
                    Toast.makeText(this, R.string.pip_unavailable, Toast.LENGTH_SHORT).show()
                }
        } else {
            Toast.makeText(this, R.string.pip_unavailable, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (isInPictureInPictureMode) {
            binding.controlsRoot.visibility = View.GONE
            binding.audioPanel.visibility = View.GONE
        } else {
            updateModeUi()
            showControls()
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (isVideo && Prefs.bool(this, Prefs.KEY_AUTO_MINI, true)) enterPip()
    }

    private fun guessMime(uri: String): String {
        val clean = uri.substringBefore('?').lowercase()
        return when {
            clean.endsWith(".m3u8") -> "application/vnd.apple.mpegurl"
            clean.endsWith(".mpd") -> "application/dash+xml"
            clean.endsWith(".mkv") -> "video/x-matroska"
            clean.endsWith(".webm") -> "video/webm"
            clean.endsWith(".mp3") -> "audio/mpeg"
            clean.endsWith(".m4a") || clean.endsWith(".aac") -> "audio/mp4"
            clean.endsWith(".rtsp") -> "video/mp4"
            else -> if (isVideo) "video/mp4" else "audio/mpeg"
        }
    }

    private fun saveResumePosition() {
        val c = controller ?: return
        val uri = currentUri ?: return
        val duration = c.duration.takeIf { it > 0L && it != C.TIME_UNSET } ?: return
        val position = c.currentPosition
        if (position <= 1_000L) return
        HistoryStore.save(
            applicationContext,
            Uri.parse(uri),
            currentTitle ?: getString(R.string.unknown),
            position,
            duration,
            !isVideo
        )
        if (position < duration - 3_000L) {
            Prefs.edit(this).putLong(resumeKey(uri), position).apply()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        isVideo = intent.getBooleanExtra(
            EXTRA_IS_VIDEO,
            intent.type?.startsWith("audio/") != true
        )
        updateModeUi()
        controller?.let { handleIntent(intent, it) }
    }

    override fun onStop() {
        super.onStop()
        saveResumePosition()
        if (isFinishing && !backgroundPlay) controller?.pause()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        saveResumePosition()
        binding.playerView.player = null
        cuePlayer?.dispose()
        cuePlayer = null
        controller?.removeListener(playerListener)
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        controller = null
        super.onDestroy()
    }
}

/**
 * Forwards a [Player] to [androidx.media3.ui.PlayerView] and lets us shift subtitle cue events in
 * time. PlayerView registers its own listener; wrapping that listener means the delay applies to
 * rendering only and never affects the real playback clock.
 */
private class CueDelayPlayer(player: Player) : ForwardingPlayer(player) {
    var delayMs: Long = 0L
        set(value) {
            if (field == value) return
            field = value
            generation++
            handler.removeCallbacksAndMessages(null)
            pending.clear()
        }

    private var generation = 0
    private val handler = Handler(Looper.getMainLooper())
    private val pending = ArrayList<Runnable>()
    private val wrappers = IdentityHashMap<Player.Listener, Player.Listener>()

    override fun addListener(listener: Player.Listener) {
        val wrapped = wrappers[listener] ?: wrap(listener).also { wrappers[listener] = it }
        super.addListener(wrapped)
    }

    override fun removeListener(listener: Player.Listener) {
        val wrapped = wrappers.remove(listener) ?: listener
        try {
            super.removeListener(wrapped)
        } catch (_: IllegalArgumentException) {
            // The listener was wrapped by a previous wrapper instance; nothing to detach.
        }
    }

    fun dispose() {
        generation++
        handler.removeCallbacksAndMessages(null)
        pending.clear()
        wrappers.clear()
    }

    private fun wrap(delegate: Player.Listener): Player.Listener =
        java.lang.reflect.Proxy.newProxyInstance(
            Player.Listener::class.java.classLoader,
            arrayOf(Player.Listener::class.java)
        ) { _, method, args ->
            if (method.name == "onCues" && args != null && args.size == 1) {
                val arg = args[0]
                if (arg != null && delayMs > 0L) {
                    val gen = generation
                    lateinit var task: Runnable
                    task = Runnable {
                        pending.remove(task)
                        if (gen == generation) deliverCues(delegate, arg)
                    }
                    pending.add(task)
                    handler.postDelayed(task, delayMs)
                    return@newProxyInstance null
                }
            }
            try {
                method.invoke(delegate, *(args ?: emptyArray()))
            } catch (e: java.lang.reflect.InvocationTargetException) {
                throw e.targetException
            }
        } as Player.Listener

    private fun deliverCues(delegate: Player.Listener, arg: Any) {
        when (arg) {
            is CueGroup -> delegate.onCues(arg)
            is List<*> -> {
                @Suppress("UNCHECKED_CAST")
                delegate.onCues(arg as List<Cue>)
            }
        }
    }
}
