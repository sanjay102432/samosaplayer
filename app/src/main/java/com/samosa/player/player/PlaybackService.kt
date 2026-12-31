package com.samosa.player.player

import android.content.Intent
import android.net.Uri
import androidx.media3.common.MediaItem
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import android.content.Context
import android.os.Bundle
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.effect.Brightness
import androidx.media3.effect.Contrast
import androidx.media3.effect.HslAdjustment
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionCommands
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

class PlaybackService : MediaSessionService() {
    companion object {
        @Volatile var separation = -1
            private set
        private val separationLock = Mutex()
        var currentMix = MixMode.ORIGINAL
            private set
    }

    private var mediaSession: MediaSession? = null
    private var exoPlayer: ExoPlayer? = null
    private val vocalReductionProcessor = CenterChannelVocalReductionAudioProcessor()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var work: Job? = null
    private var original: MediaItem? = null
    private var prepared: Pair<File, File>? = null
    private var playingStem = MixMode.ORIGINAL
    private var trackId: String? = null

    private fun resetTrack(item: MediaItem?) {
        if (item?.mediaId == trackId) return
        work?.cancel()
        work = null
        val old = original
        original = null
        trackId = item?.mediaId
        currentMix = MixMode.ORIGINAL
        playingStem = MixMode.ORIGINAL
        vocalReductionProcessor.mode = MixMode.ORIGINAL
        separation = -1
        prepared = null
        val player = exoPlayer ?: return
        if (old != null) {
            for (i in 0 until player.mediaItemCount) {
                val entry = player.getMediaItemAt(i)
                if (entry.mediaId == old.mediaId && entry.localConfiguration?.uri != old.localConfiguration?.uri)
                    player.replaceMediaItem(i, old)
            }
        }
    }

    private fun selectMix(mode: MixMode) {
        val player = exoPlayer ?: return
        val item = player.currentMediaItem ?: return
        if (!item.mediaId.startsWith("music:")) return
        val source = original ?: item
        val uri = source.localConfiguration?.uri ?: return
        original = source
        currentMix = mode
        val files = prepared
        if (mode == MixMode.ORIGINAL || files != null) {
            vocalReductionProcessor.mode = MixMode.ORIGINAL
            if (mode == MixMode.ORIGINAL && work?.isActive == true) {
                work?.cancel()
                work = null
                separation = -1
            }
            if (playingStem == mode) return
            val target = if (mode == MixMode.ORIGINAL) source else {
                val stem = if (mode == MixMode.MUTE_VOCALS) files!!.second else files!!.first
                source.buildUpon().setUri(Uri.fromFile(stem)).setMimeType("audio/wav").build()
            }
            val index = player.currentMediaItemIndex
            val position = player.currentPosition
            playingStem = mode
            player.replaceMediaItem(index, target)
            player.seekTo(index, position)
            return
        }
        vocalReductionProcessor.mode = mode
        if (work?.isActive == true) return
        separation = 0
        work = scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    separationLock.withLock {
                        StemSeparator(applicationContext).split(uri) { percent ->
                            separation = percent.coerceAtMost(99)
                        }
                    }
                }
                prepared = result
                separation = 100
                selectMix(currentMix)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.e("StemSeparator", "Separation failed", e)
                separation = -2
            }
        }
    }

    private val playbackPrefs by lazy { com.samosa.player.data.Prefs.get(this) }
    private val autoNextListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == com.samosa.player.data.Prefs.KEY_AUTO_NEXT) updateAutoNext()
    }

    private fun updateAutoNext() {
        val player = exoPlayer ?: return
        player.pauseAtEndOfMediaItems = player.currentMediaItem?.mediaId?.startsWith("video:") == true &&
            !playbackPrefs.getBoolean(com.samosa.player.data.Prefs.KEY_AUTO_NEXT, true)
    }

    @UnstableApi
    override fun onCreate() {
        super.onCreate()

        val renderersFactory = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioOutputPlaybackParameters: Boolean
            ): AudioSink =
                DefaultAudioSink.Builder(context)
                    .setAudioProcessors(arrayOf(vocalReductionProcessor))
                    .setEnableFloatOutput(false)
                    .setEnableAudioOutputPlaybackParameters(enableAudioOutputPlaybackParameters)
                    .build()
        }
        runCatching { renderersFactory.setMediaCodecSelector(buildCodecSelector()) }
        val player = ExoPlayer.Builder(this, renderersFactory)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .setUsage(C.USAGE_MEDIA)
                    .build(),
                true
            )
            .setHandleAudioBecomingNoisy(true)
            .build()
        exoPlayer = player
        playbackPrefs.registerOnSharedPreferenceChangeListener(autoNextListener)

        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                resetTrack(mediaItem)
                updateAutoNext()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) attachEffects()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) attachEffects()
            }
        })

        mediaSession = MediaSession.Builder(this, player)
            .setCallback(object : MediaSession.Callback {

                override fun onConnect(
                    session: MediaSession,
                    controller: MediaSession.ControllerInfo
                ): MediaSession.ConnectionResult {
                    val commands = SessionCommands.Builder()
                        .add(SessionCommand(PlayerCommands.ACTION_AUDIO_SESSION_ID, Bundle.EMPTY))
                        .add(SessionCommand(PlayerCommands.ACTION_SET_VISUAL_EFFECTS, Bundle.EMPTY))
                        .add(SessionCommand(PlayerCommands.ACTION_SET_MIX, Bundle.EMPTY))
                        .build()

                    return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                        .setAvailableSessionCommands(commands)
                        .build()
                }

                override fun onCustomCommand(
                    session: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    customCommand: SessionCommand,
                    args: Bundle
                ): ListenableFuture<SessionResult> {
                    if (customCommand.customAction == PlayerCommands.ACTION_AUDIO_SESSION_ID) {
                        val audioSessionId = session.player.audioSessionId
                        val extras = Bundle().apply {
                            putInt(PlayerCommands.KEY_AUDIO_SESSION_ID, audioSessionId)
                        }
                        return Futures.immediateFuture(
                            SessionResult(SessionResult.RESULT_SUCCESS, extras)
                        )
                    }
                    if (customCommand.customAction == PlayerCommands.ACTION_SET_VISUAL_EFFECTS) {
                        applyVisualEffects(args)
                        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                    }
                    if (customCommand.customAction == PlayerCommands.ACTION_SET_MIX) {
                        val mode = MixMode.entries.firstOrNull { it.name == args.getString(PlayerCommands.KEY_MIX) }
                            ?: return Futures.immediateFuture(SessionResult(SessionError.ERROR_BAD_VALUE))
                        selectMix(mode)
                        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                    }
                    return Futures.immediateFuture(
                        SessionResult(SessionError.ERROR_NOT_SUPPORTED)
                    )
                }
            })
            .build()
    }

    /**
     * Honour the Decoder preference: "sw" prefers software decoders, "hw" prefers hardware
     * decoders and "default" leaves the platform order untouched. Falls back to the full list
     * when the requested class has no codec for a mime type.
     */
    @UnstableApi
    private fun buildCodecSelector(): androidx.media3.exoplayer.mediacodec.MediaCodecSelector {
        val mode = com.samosa.player.data.Prefs.string(this, com.samosa.player.data.Prefs.KEY_DECODER, "default")
        if (mode != "sw" && mode != "hw") return androidx.media3.exoplayer.mediacodec.MediaCodecSelector.DEFAULT
        return androidx.media3.exoplayer.mediacodec.MediaCodecSelector { mimeType, requiresSecureDecoder, requiresTunnelingDecoder ->
            val all = androidx.media3.exoplayer.mediacodec.MediaCodecSelector.DEFAULT
                .getDecoderInfos(mimeType, requiresSecureDecoder, requiresTunnelingDecoder)
            val preferred = all.filter {
                if (mode == "sw") it.softwareOnly else it.hardwareAccelerated
            }
            preferred.ifEmpty { all }
        }
    }

    private fun attachEffects() {
        val id = exoPlayer?.audioSessionId ?: 0
        if (id != 0) AudioEffectsManager.attach(this, id)
    }

    @UnstableApi
    private fun applyVisualEffects(args: Bundle) {
        val player = exoPlayer ?: return
        val enabled = args.getBoolean(PlayerCommands.KEY_VE_ENABLED, false)
        // Brightness and contrast are in [-1, 1] (0 = unchanged); saturation in [-100, 100].
        val brightness = args.getFloat(PlayerCommands.KEY_VE_BRIGHTNESS, 0f).coerceIn(-1f, 1f)
        val contrast = args.getFloat(PlayerCommands.KEY_VE_CONTRAST, 0f).coerceIn(-1f, 1f)
        val saturation = args.getFloat(PlayerCommands.KEY_VE_SATURATION, 0f).coerceIn(-100f, 100f)
        val hue = args.getFloat(PlayerCommands.KEY_VE_HUE, 0f).coerceIn(-180f, 180f)
        val filter = args.getInt(PlayerCommands.KEY_VE_FILTER, 0)

        // Color filter and visual enhancer are mutually exclusive, matching the reference UX.
        val effects: List<androidx.media3.common.Effect> = when {
            filter != 0 -> listOf(ColorFilterEffect(filter))
            !enabled -> emptyList()
            else -> listOf(
                Brightness(brightness),
                Contrast(contrast),
                HslAdjustment.Builder().adjustSaturation(saturation).adjustHue(hue).build()
            )
        }

        runCatching {
            player.setVideoEffects(effects)
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        mediaSession

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        scope.cancel()
        separation = -1
        playbackPrefs.unregisterOnSharedPreferenceChangeListener(autoNextListener)
        AudioEffectsManager.release()
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        exoPlayer = null
        currentMix = MixMode.ORIGINAL
        super.onDestroy()
    }
}

/**
 * Color-blindness correction filters implemented as a 4x4 RGB matrix (column-major, as expected
 * by Media3's RgbMatrix/OpenGL pipeline). Mode: 1 = red-green, 2 = green-red, 3 = blue-yellow.
 */
@UnstableApi
private class ColorFilterEffect(private val mode: Int) : androidx.media3.effect.RgbMatrix {
    override fun getMatrix(presentationTimeUs: Long, isHdr: Boolean): FloatArray =
        if (isHdr) IDENTITY.copyOf() else matrixFor(mode).copyOf()

    private companion object {
        val IDENTITY = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 0f, 0f, 1f
        )

        /** Rows are [r', g', b'] each as [coefR, coefG, coefB, offset]. */
        fun fromRows(r: FloatArray, g: FloatArray, b: FloatArray): FloatArray = floatArrayOf(
            r[0], g[0], b[0], 0f,
            r[1], g[1], b[1], 0f,
            r[2], g[2], b[2], 0f,
            r[3], g[3], b[3], 1f
        )

        fun matrixFor(mode: Int): FloatArray = when (mode) {
            1 -> fromRows(
                floatArrayOf(0.625f, 0.375f, 0f, 0f),
                floatArrayOf(0.70f, 0.30f, 0f, 0f),
                floatArrayOf(0f, 0.30f, 0.70f, 0f)
            )
            2 -> fromRows(
                floatArrayOf(0.30f, 0.70f, 0f, 0f),
                floatArrayOf(0.375f, 0.625f, 0f, 0f),
                floatArrayOf(0.30f, 0f, 0.70f, 0f)
            )
            3 -> fromRows(
                floatArrayOf(0.95f, 0f, 0.05f, 0f),
                floatArrayOf(0f, 0.4333f, 0.5667f, 0f),
                floatArrayOf(0f, 0.475f, 0.525f, 0f)
            )
            else -> IDENTITY
        }
    }
}
