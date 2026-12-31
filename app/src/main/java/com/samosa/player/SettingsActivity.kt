package com.samosa.player

import android.content.Context
import android.content.Intent
import android.graphics.PorterDuff
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.samosa.player.data.HistoryStore
import com.samosa.player.data.MediaRepository
import com.samosa.player.data.Prefs
import com.samosa.player.databinding.ActivitySettingsBinding
import com.samosa.player.databinding.ItemSettingsRowBinding
import com.samosa.player.player.EqualizerActivity
import com.samosa.player.player.SubtitleStyle
import com.samosa.player.util.MediaPermissions
import com.samosa.player.util.ThemeManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SettingsActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_SCREEN = "settings_screen"
        const val SCREEN_MAIN = "main"
        const val SCREEN_GENERAL = "general"
        const val SCREEN_VIDEO = "video"
        const val SCREEN_MUSIC = "music"
        const val SCREEN_SUBTITLE = "subtitle"
        const val SCREEN_SCAN_LIST = "scan_list"

        const val SCREEN_APPEARANCE = "appearance"
        const val SCREEN_PLAYBACK = "playback"
        const val SCREEN_AUDIO = "audio"
        const val SCREEN_SUBTITLES = "subtitles"
        const val SCREEN_STORAGE = "storage"
        const val SCREEN_PRIVACY = "privacy"
        const val SCREEN_ABOUT = "about"

        fun intent(context: Context, screen: String = SCREEN_MAIN): Intent =
            Intent(context, SettingsActivity::class.java).putExtra(EXTRA_SCREEN, screen)
    }

    private lateinit var binding: ActivitySettingsBinding
    private var screen = SCREEN_MAIN
    private var currentContainer: LinearLayout? = null
    private var rowsInGroup = 0
    private var scanJob: Job? = null
    private val screenStack = ArrayDeque<String>()

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.apply(this)
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        WindowCompat.setDecorFitsSystemWindows(window, false)
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.updatePadding(left = bars.left, top = bars.top, right = bars.right)
            insets
        }
        ViewCompat.setOnApplyWindowInsetsListener(binding.scroll) { view, insets ->
            val bottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
            view.updatePadding(bottom = bottom)
            insets
        }
        ViewCompat.requestApplyInsets(binding.root)

        screen = resolvedScreen()
        binding.toolbar.setNavigationOnClickListener { navigateBack() }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = navigateBack()
        })
        rebuildCurrent()
    }

    private fun navigateBack() {
        if (screenStack.isNotEmpty() && screen != SCREEN_MAIN) {
            screen = screenStack.removeLast()
            binding.scroll.scrollTo(0, 0)
            rebuildCurrent()
        } else {
            finish()
        }
    }

    override fun onDestroy() {
        scanJob?.cancel()
        super.onDestroy()
    }

    private fun resolvedScreen(): String = when (screen) {
        SCREEN_GENERAL -> SCREEN_APPEARANCE
        SCREEN_VIDEO -> SCREEN_PLAYBACK
        SCREEN_MUSIC -> SCREEN_AUDIO
        SCREEN_SUBTITLE -> SCREEN_SUBTITLES
        else -> screen
    }

    private fun titleFor(key: String): String = when (key) {
        SCREEN_APPEARANCE -> getString(R.string.section_appearance)
        SCREEN_PLAYBACK -> getString(R.string.section_playback)
        SCREEN_AUDIO -> getString(R.string.section_audio)
        SCREEN_SUBTITLES -> getString(R.string.section_subtitles)
        SCREEN_STORAGE -> getString(R.string.section_storage)
        SCREEN_PRIVACY -> getString(R.string.section_privacy)
        SCREEN_ABOUT -> getString(R.string.section_about)
        SCREEN_SCAN_LIST -> getString(R.string.scan_list_title)
        else -> getString(R.string.settings)
    }

    private fun rebuildCurrent() {
        val key = resolvedScreen()
        screen = key
        binding.toolbar.title = titleFor(key)
        binding.settingsContainer.removeAllViews()
        currentContainer = null
        rowsInGroup = 0
        scanJob?.cancel()
        scanJob = null
        when (key) {
            SCREEN_APPEARANCE -> buildAppearance()
            SCREEN_PLAYBACK -> buildPlayback()
            SCREEN_AUDIO -> buildAudio()
            SCREEN_SUBTITLES -> buildSubtitles()
            SCREEN_STORAGE -> buildStorage()
            SCREEN_PRIVACY -> buildPrivacy()
            SCREEN_ABOUT -> buildAbout()
            SCREEN_SCAN_LIST -> buildScanList()
            else -> buildMain()
        }
    }

    // ------------------------------------------------------------------ sections

    private fun buildMain() {
        addSection()
        addRow(
            icon = R.drawable.ic_theme,
            title = getString(R.string.section_appearance),
            subtitle = getString(R.string.section_appearance_desc)
        ) { open(SCREEN_APPEARANCE) }
        addRow(
            icon = R.drawable.ic_play,
            title = getString(R.string.section_playback),
            subtitle = getString(R.string.section_playback_desc)
        ) { open(SCREEN_PLAYBACK) }
        addRow(
            icon = R.drawable.ic_headphones,
            title = getString(R.string.section_audio),
            subtitle = getString(R.string.section_audio_desc)
        ) { open(SCREEN_AUDIO) }
        addRow(
            icon = R.drawable.ic_subtitle,
            title = getString(R.string.section_subtitles),
            subtitle = getString(R.string.section_subtitles_desc)
        ) { open(SCREEN_SUBTITLES) }
        addRow(
            icon = R.drawable.ic_storage,
            title = getString(R.string.section_storage),
            subtitle = getString(R.string.section_storage_desc)
        ) { open(SCREEN_STORAGE) }
        addRow(
            icon = R.drawable.ic_privacy,
            title = getString(R.string.section_privacy),
            subtitle = getString(R.string.section_privacy_desc)
        ) { open(SCREEN_PRIVACY) }
        addRow(
            icon = R.drawable.ic_info,
            title = getString(R.string.section_about),
            subtitle = getString(R.string.section_about_desc)
        ) { open(SCREEN_ABOUT) }
    }

    private fun open(target: String) {
        screenStack.addLast(SCREEN_MAIN)
        screen = target
        binding.scroll.scrollTo(0, 0)
        rebuildCurrent()
    }

    private fun buildAppearance() {
        addSection()
        addRow(
            icon = R.drawable.ic_theme,
            title = getString(R.string.appearance_theme),
            subtitle = themeLabel()
        ) { showThemeDialog() }
        addRow(
            icon = R.drawable.ic_theme,
            title = getString(R.string.theme_palette),
            subtitle = accentLabel(Prefs.accent(this))
        ) { startActivity(ThemeActivity.intent(this)) }
        addRow(
            icon = R.drawable.ic_public,
            title = getString(R.string.appearance_language),
            subtitle = languageLabel(Prefs.string(this, Prefs.KEY_LANGUAGE, "system"))
        ) { showLanguageDialog() }
    }

    private fun buildPlayback() {
        val interval = Prefs.string(this, Prefs.KEY_SEEK_INTERVAL, "10")
        val longPress = Prefs.string(this, Prefs.KEY_LONG_PRESS_VALUE, "2")
        addSection()
        addToggle(
            title = getString(R.string.auto_play_next),
            subtitle = getString(R.string.auto_play_next_desc),
            key = Prefs.KEY_AUTO_NEXT,
            default = true
        )
        addToggle(
            title = getString(R.string.auto_miniplayer),
            subtitle = getString(R.string.auto_miniplayer_desc),
            key = Prefs.KEY_AUTO_MINI,
            default = true
        )
        addToggle(
            title = getString(R.string.gesture_control),
            key = Prefs.KEY_GESTURE,
            default = true
        )
        addToggle(
            title = getString(R.string.double_tap_ff),
            key = Prefs.KEY_DOUBLE_TAP,
            default = true
        )
        addChoice(
            title = getString(R.string.fast_forward_interval),
            current = "${interval}s",
            options = arrayOf("5s", "10s", "15s", "20s", "30s")
        ) { index ->
            val values = arrayOf("5", "10", "15", "20", "30")
            Prefs.edit(this).putString(Prefs.KEY_SEEK_INTERVAL, values[index]).apply()
        }
        addToggle(
            title = getString(R.string.long_press_speed),
            key = Prefs.KEY_LONG_PRESS_SPEED,
            default = true
        )
        addChoice(
            title = getString(R.string.long_press_speed_value),
            current = "${longPress}x",
            options = arrayOf("1.5x", "2x", "2.5x", "3x")
        ) { index ->
            val values = arrayOf("1.5", "2", "2.5", "3")
            Prefs.edit(this).putString(Prefs.KEY_LONG_PRESS_VALUE, values[index]).apply()
        }
        addToggle(
            title = getString(R.string.long_press_vibration),
            key = Prefs.KEY_VIBRATION,
            default = true
        )
        addSection(getString(R.string.memory))
        addToggle(
            title = getString(R.string.remember_speed),
            key = Prefs.KEY_REMEMBER_SPEED,
            default = false
        )
        addToggle(
            title = getString(R.string.remember_ratio),
            key = Prefs.KEY_REMEMBER_RATIO,
            default = false
        )
        addToggle(
            title = getString(R.string.remember_brightness),
            key = Prefs.KEY_REMEMBER_BRIGHTNESS,
            default = true
        )
        addSection(getString(R.string.decoder))
        addChoice(
            icon = R.drawable.ic_settings,
            title = getString(R.string.decoder),
            subtitle = getString(R.string.decoder_restart_hint),
            current = decoderLabel(),
            options = arrayOf(
                getString(R.string.decoder_default),
                getString(R.string.decoder_hw),
                getString(R.string.decoder_sw)
            )
        ) { index ->
            val value = when (index) {
                1 -> "hw"
                2 -> "sw"
                else -> "default"
            }
            Prefs.edit(this).putString(Prefs.KEY_DECODER, value).apply()
            Toast.makeText(this, R.string.decoder_restart_hint, Toast.LENGTH_SHORT).show()
        }
    }

    private fun buildAudio() {
        addSection()
        addRow(
            icon = R.drawable.ic_equalizer,
            title = getString(R.string.equalizer),
            subtitle = getString(R.string.equalizer_enabled)
        ) { startActivity(EqualizerActivity.intent(this)) }
        addToggle(
            icon = R.drawable.ic_headphones,
            title = getString(R.string.background_play),
            key = Prefs.KEY_PLAYER_BACKGROUND,
            default = true
        )
        val audioLanguage = Prefs.string(this, Prefs.KEY_AUDIO_LANGUAGE, "auto")
        addChoice(
            icon = R.drawable.ic_volume,
            title = getString(R.string.preferred_audio_language),
            subtitle = getString(R.string.preferred_audio_language_desc),
            current = audioLanguageLabel(audioLanguage),
            options = arrayOf(
                getString(R.string.auto),
                getString(R.string.language_english),
                getString(R.string.language_hindi)
            )
        ) { index ->
            Prefs.edit(this).putString(
                Prefs.KEY_AUDIO_LANGUAGE,
                when (index) {
                    1 -> "english"
                    2 -> "hindi"
                    else -> "auto"
                }
            ).apply()
        }
        addSection(getString(R.string.music_scan_filters))
        val minDuration = Prefs.int(this, Prefs.KEY_MUSIC_MIN_DURATION, 0)
        addChoice(
            icon = R.drawable.ic_timer,
            title = getString(R.string.music_min_duration),
            current = if (minDuration <= 0) getString(R.string.timer_off) else getString(R.string.seconds_value, minDuration),
            options = arrayOf(
                getString(R.string.timer_off),
                getString(R.string.seconds_value, 15),
                getString(R.string.seconds_value, 30),
                getString(R.string.seconds_value, 45),
                getString(R.string.seconds_value, 60)
            )
        ) { index ->
            val values = intArrayOf(0, 15, 30, 45, 60)
            Prefs.edit(this).putInt(Prefs.KEY_MUSIC_MIN_DURATION, values[index]).apply()
        }
        addToggle(
            icon = R.drawable.ic_volume,
            title = getString(R.string.skip_voice_notes),
            subtitle = getString(R.string.skip_voice_notes_desc),
            key = Prefs.KEY_SKIP_VOICE_NOTES,
            default = false
        )
    }

    private fun buildSubtitles() {
        val language = Prefs.string(this, Prefs.KEY_SUBTITLE_LANGUAGE, "auto")
        addSection()
        addToggle(
            icon = R.drawable.ic_subtitle,
            title = getString(R.string.subtitle_enabled),
            subtitle = getString(R.string.subtitle_enabled_desc),
            key = Prefs.KEY_SUBTITLE_ENABLED,
            default = true
        )
        addChoice(
            icon = R.drawable.ic_cc,
            title = getString(R.string.subtitle_track_language),
            subtitle = getString(R.string.subtitle_track_language_desc),
            current = languageLabel(language),
            options = arrayOf(
                getString(R.string.auto),
                getString(R.string.language_english),
                getString(R.string.language_hindi)
            )
        ) { index ->
            Prefs.edit(this).putString(
                Prefs.KEY_SUBTITLE_LANGUAGE,
                when (index) {
                    1 -> "english"
                    2 -> "hindi"
                    else -> "auto"
                }
            ).apply()
        }
        val style = SubtitleStyle.load(this)
        addRow(
            icon = R.drawable.ic_tune,
            title = getString(R.string.subtitle_style),
            subtitle = subtitleStyleLabel(style)
        ) { SubtitleStyle.showDialog(this) { rebuildCurrent() } }
    }

    private fun subtitleStyleLabel(style: SubtitleStyle.Config): String {
        val colorNames = arrayOf(
            R.string.subtitle_color_white,
            R.string.subtitle_color_yellow,
            R.string.subtitle_color_cyan,
            R.string.subtitle_color_green
        )
        val color = getString(colorNames[style.colorIndex.coerceIn(0, colorNames.lastIndex)])
        val mode = when (style.mode) {
            SubtitleStyle.MODE_BACKGROUND -> getString(R.string.subtitle_style_background)
            SubtitleStyle.MODE_PLAIN -> getString(R.string.subtitle_style_plain)
            else -> getString(R.string.subtitle_style_outline)
        }
        return "$color · $mode"
    }

    private fun buildStorage() {
        addSection()
        addRow(
            icon = R.drawable.ic_scan,
            title = getString(R.string.manage_scan_list),
            subtitle = getString(R.string.scan_list_desc)
        ) { open(SCREEN_SCAN_LIST) }
        addRow(
            icon = R.drawable.ic_lock,
            title = getString(R.string.private_videos)
        ) { startActivity(PrivateActivity.intent(this)) }
        addRow(
            icon = R.drawable.ic_trash,
            title = getString(R.string.trash)
        ) { startActivity(TrashActivity.intent(this)) }
        addRow(
            icon = R.drawable.ic_cleaner,
            title = getString(R.string.cleaner)
        ) { startActivity(CleanerActivity.intent(this)) }
        addRow(
            icon = R.drawable.ic_music,
            title = getString(R.string.video_to_audio),
            subtitle = getString(R.string.convert_audio_description)
        ) { startActivity(VideoAudioConverterActivity.intent(this)) }
        addRow(
            icon = R.drawable.ic_photo,
            title = getString(R.string.status_saver),
            subtitle = getString(R.string.status_saver_desc)
        ) { startActivity(StatusSaverActivity.intent(this)) }
        addRow(
            icon = R.drawable.ic_widgets,
            title = getString(R.string.widgets),
            subtitle = getString(R.string.widgets_desc)
        ) { startActivity(WidgetsActivity.intent(this)) }
    }

    private fun buildPrivacy() {
        addSection()
        addToggle(
            icon = R.drawable.ic_history,
            title = getString(R.string.show_history),
            key = Prefs.KEY_SHOW_HISTORY,
            default = true
        )
        addRow(
            icon = R.drawable.ic_trash,
            title = getString(R.string.clear_history),
            destructive = true
        ) {
            HistoryStore.clear(this)
            Toast.makeText(this, R.string.history_cleared, Toast.LENGTH_SHORT).show()
        }
        addSection(getString(R.string.legal))
        addRow(
            icon = R.drawable.ic_shield,
            title = getString(R.string.privacy_policy)
        ) { showText(getString(R.string.privacy_policy), getString(R.string.privacy_content)) }
        addRow(
            icon = R.drawable.ic_legal,
            title = getString(R.string.legal)
        ) { showText(getString(R.string.legal), getString(R.string.legal_content)) }
    }

    private fun buildAbout() {
        addSection()
        addRow(
            icon = R.drawable.ic_info,
            title = getString(R.string.app_name),
            subtitle = getString(R.string.version, versionName())
        ) {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.app_name)
                .setMessage(
                    getString(R.string.version, versionName()) + "\n\n" +
                        getString(R.string.settings_about_tagline)
                )
                .setPositiveButton(R.string.ok, null)
                .show()
        }
        addRow(
            icon = R.drawable.ic_feedback,
            title = getString(R.string.faq),
            subtitle = getString(R.string.faq_desc)
        ) { showText(getString(R.string.faq), getString(R.string.faq_content)) }
        addRow(
            icon = R.drawable.ic_share,
            title = getString(R.string.feedback),
            subtitle = getString(R.string.feedback_desc)
        ) { sendFeedback() }
        addRow(
            icon = R.drawable.ic_star,
            title = getString(R.string.rate_us)
        ) { rateUs() }
        addRow(
            icon = R.drawable.ic_favorite,
            title = getString(R.string.thank_you),
            subtitle = getString(R.string.thank_you_desc)
        ) { showText(getString(R.string.thank_you), getString(R.string.thank_you_content)) }
    }

    private fun buildScanList() {
        addDescription(getString(R.string.scan_list_desc))
        addSection()
        addRow(
            icon = R.drawable.ic_check,
            title = getString(R.string.select_all_folders)
        ) { updateAllFolders(excluded = false) }
        addRow(
            icon = R.drawable.ic_close,
            title = getString(R.string.clear_all_folders)
        ) { updateAllFolders(excluded = true) }

        if (!MediaPermissions.canReadVideos(this)) {
            addSection()
            addRow(
                icon = R.drawable.ic_shield,
                title = getString(R.string.permission_title),
                subtitle = getString(R.string.permission_needed)
            ) { openAppSettings() }
            return
        }

        addSection()
        scanJob = lifecycleScope.launch {
            val folders = withContext(Dispatchers.IO) {
                runCatching { MediaRepository.videoFolders(this@SettingsActivity) }.getOrDefault(emptyList())
            }
            if (isFinishing || isDestroyed) return@launch
            val excluded = Prefs.excludedBuckets(this@SettingsActivity)
            if (folders.isEmpty()) {
                addRow(icon = R.drawable.ic_folder, title = getString(R.string.empty_folder))
                return@launch
            }
            folders.forEach { folder ->
                addRow(
                    icon = R.drawable.ic_folder,
                    title = folder.name,
                    subtitle = resources.getQuantityString(R.plurals.videos_total, folder.count, folder.count),
                    switchState = !excluded.contains(folder.bucketId),
                    onToggle = { checked ->
                        Prefs.setBucketExcluded(this@SettingsActivity, folder.bucketId, !checked)
                    }
                )
            }
        }
    }

    private fun updateAllFolders(excluded: Boolean) {
        if (!MediaPermissions.canReadVideos(this)) return
        lifecycleScope.launch {
            val folders = withContext(Dispatchers.IO) {
                runCatching { MediaRepository.videoFolders(this@SettingsActivity) }.getOrDefault(emptyList())
            }
            folders.forEach { Prefs.setBucketExcluded(this@SettingsActivity, it.bucketId, excluded) }
            if (!isFinishing && !isDestroyed) rebuildCurrent()
        }
    }

    private fun openAppSettings() {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:$packageName")
        )
        runCatching { startActivity(intent) }
    }

    // ------------------------------------------------------------------ dialogs

    private fun themeLabel(): String = when (Prefs.themeMode(this)) {
        "light" -> getString(R.string.theme_light)
        "dark" -> getString(R.string.theme_dark)
        else -> getString(R.string.theme_system)
    }

    private fun languageLabel(value: String): String = when (value) {
        "english" -> getString(R.string.language_english)
        "hindi" -> getString(R.string.language_hindi)
        else -> getString(R.string.language_system)
    }

    private fun audioLanguageLabel(value: String): String = when (value) {
        "english" -> getString(R.string.language_english)
        "hindi" -> getString(R.string.language_hindi)
        else -> getString(R.string.auto)
    }

    private fun decoderLabel(): String = when (Prefs.string(this, Prefs.KEY_DECODER, "default")) {
        "hw" -> getString(R.string.decoder_hw)
        "sw" -> getString(R.string.decoder_sw)
        else -> getString(R.string.decoder_default)
    }

    private fun accentLabel(value: String): String = when {
        value.startsWith("#") -> value
        else -> when (value) {
            "green" -> getString(R.string.accent_green)
            "purple", "violet" -> getString(R.string.accent_purple)
            "teal", "ocean" -> getString(R.string.accent_teal)
            "pink", "rose" -> getString(R.string.accent_pink)
            "orange", "sunset" -> getString(R.string.accent_orange)
            "blue", "classic" -> getString(R.string.accent_blue)
            "forest" -> getString(R.string.theme_forest)
            "mono" -> getString(R.string.theme_mono)
            else -> value
        }
    }

    private fun showThemeDialog() {
        val modes = arrayOf("system", "light", "dark")
        val labels = arrayOf(
            getString(R.string.theme_system),
            getString(R.string.theme_light),
            getString(R.string.theme_dark)
        )
        val checked = modes.indexOf(Prefs.themeMode(this)).coerceAtLeast(0)
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.appearance_theme)
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                dialog.dismiss()
                val selected = modes[which]
                if (selected != Prefs.themeMode(this)) {
                    Prefs.edit(this).putString(Prefs.KEY_THEME_MODE, selected).apply()
                    Toast.makeText(this, R.string.theme_changed, Toast.LENGTH_SHORT).show()
                    Prefs.applyTheme(this)
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showLanguageDialog() {
        val values = arrayOf("system", "english", "hindi")
        val labels = arrayOf(
            getString(R.string.language_system),
            getString(R.string.language_english),
            getString(R.string.language_hindi)
        )
        val current = Prefs.string(this, Prefs.KEY_LANGUAGE, "system")
        val checked = values.indexOf(current).coerceAtLeast(0)
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.appearance_language)
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                dialog.dismiss()
                Prefs.edit(this).putString(Prefs.KEY_LANGUAGE, values[which]).apply()
                rebuildCurrent()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showText(title: String, message: String) {
        MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton(R.string.ok, null)
            .show()
    }

    private fun sendFeedback() {
        val intent = Intent(Intent.ACTION_SENDTO).apply {
            data = Uri.parse("mailto:")
            putExtra(Intent.EXTRA_SUBJECT, getString(R.string.feedback_subject))
            putExtra(Intent.EXTRA_TEXT, getString(R.string.version, versionName()))
        }
        runCatching { startActivity(intent) }.onFailure {
            Toast.makeText(this, R.string.no_app, Toast.LENGTH_SHORT).show()
        }
    }

    private fun rateUs() {
        val market = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$packageName"))
        runCatching { startActivity(market) }.onFailure {
            val web = Intent(
                Intent.ACTION_VIEW,
                Uri.parse("https://play.google.com/store/apps/details?id=$packageName")
            )
            runCatching { startActivity(web) }.onFailure {
                Toast.makeText(this, R.string.rate_unavailable, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun versionName(): String = runCatching {
        packageManager.getPackageInfo(packageName, 0).versionName ?: "1.0"
    }.getOrDefault("1.0")

    // ------------------------------------------------------------------ builders

    private fun addDescription(text: String) {
        val view = TextView(this).apply {
            this.text = text
            setTextColor(ContextCompat.getColor(context, R.color.color_on_surface_variant))
            textSize = 14f
            setLineSpacing(dp(2).toFloat(), 1f)
            setPadding(dp(4), dp(8), dp(4), dp(4))
        }
        binding.settingsContainer.addView(view)
    }

    private fun addSection(title: String? = null) {
        val parent = binding.settingsContainer
        if (title != null) {
            val header = TextView(this).apply {
                text = title
                setTextAppearance(R.style.TextAppearance_Samosa_Overline)
                setPadding(dp(4), dp(20), dp(4), dp(8))
            }
            parent.addView(header)
        } else if (parent.childCount > 0) {
            parent.addView(
                View(this),
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(12)
                )
            )
        }
        val card = MaterialCardView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            radius = dp(12).toFloat()
            strokeWidth = dp(1)
            strokeColor = ContextCompat.getColor(context, R.color.color_outline)
            setCardBackgroundColor(ContextCompat.getColor(context, R.color.color_surface))
            cardElevation = 0f
            isClickable = false
            isFocusable = false
        }
        val inner = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        card.addView(
            inner,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        )
        parent.addView(card)
        currentContainer = inner
        rowsInGroup = 0
    }

    private fun addRow(
        icon: Int? = null,
        title: String,
        subtitle: String? = null,
        destructive: Boolean = false,
        switchState: Boolean? = null,
        onToggle: ((Boolean) -> Unit)? = null,
        onClick: (() -> Unit)? = null
    ): ItemSettingsRowBinding {
        val parent = currentContainer ?: binding.settingsContainer
        if (rowsInGroup > 0) {
            parent.addView(
                View(this).apply {
                    setBackgroundColor(ContextCompat.getColor(context, R.color.color_outline))
                },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1))
            )
        }
        rowsInGroup++
        val row = ItemSettingsRowBinding.inflate(layoutInflater, parent, false)
        row.title.text = title
        if (destructive) {
            row.title.setTextColor(ContextCompat.getColor(this, R.color.color_error))
        }
        if (icon != null) {
            row.icon.visibility = View.VISIBLE
            row.icon.setImageResource(icon)
            if (destructive) {
                row.icon.setColorFilter(ContextCompat.getColor(this, R.color.color_error), PorterDuff.Mode.SRC_IN)
            }
        }
        if (!subtitle.isNullOrEmpty()) {
            row.subtitle.visibility = View.VISIBLE
            row.subtitle.text = subtitle
        }
        if (switchState != null) {
            row.switchView.visibility = View.VISIBLE
            row.switchView.isChecked = switchState
            row.switchView.setOnCheckedChangeListener { _, checked -> onToggle?.invoke(checked) }
            row.row.setOnClickListener { row.switchView.toggle() }
        } else if (onClick != null) {
            row.chevron.visibility = View.VISIBLE
            row.row.setOnClickListener { onClick() }
        } else {
            row.row.isClickable = false
        }
        parent.addView(row.root)
        return row
    }

    private fun addToggle(
        title: String,
        subtitle: String? = null,
        key: String,
        default: Boolean,
        icon: Int? = null
    ) {
        val current = Prefs.bool(this, key, default)
        addRow(
            icon = icon,
            title = title,
            subtitle = subtitle,
            switchState = current,
            onToggle = { checked -> Prefs.edit(this).putBoolean(key, checked).apply() }
        )
    }

    private fun addChoice(
        title: String,
        subtitle: String? = null,
        current: String? = null,
        options: Array<String>,
        icon: Int? = null,
        onSelect: (Int) -> Unit
    ) {
        addRow(
            icon = icon,
            title = title,
            subtitle = subtitle ?: current,
            onClick = {
                MaterialAlertDialogBuilder(this)
                    .setTitle(title)
                    .setSingleChoiceItems(options, -1) { dialog, which ->
                        onSelect(which)
                        dialog.dismiss()
                        rebuildCurrent()
                    }
                    .setNegativeButton(R.string.cancel, null)
                    .show()
            }
        )
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
