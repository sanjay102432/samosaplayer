package com.samosa.player.data

import android.content.Context
import android.content.SharedPreferences
import androidx.appcompat.app.AppCompatDelegate

object Prefs {
    const val NAME = "samosa_prefs"

    const val KEY_THEME_MODE = "theme_mode"
    const val KEY_ACCENT = "accent"
    const val KEY_LANGUAGE = "language"
    const val KEY_SCAN_EXCLUDED = "scan_excluded"
    const val KEY_SHOW_HISTORY = "show_history"
    const val KEY_SHOW_MUSIC = "show_music"
    const val KEY_HOME_MODE = "home_mode"
    const val KEY_HOME_SORT = "home_sort"
    const val KEY_HOME_GRID = "home_grid"
    const val KEY_VIDEO_STATUS_BAR = "video_status_bar"
    const val KEY_ORIENTATION = "video_orientation"
    const val KEY_RESUME = "video_resume"
    const val KEY_AUTO_MINI = "video_auto_mini"
    const val KEY_AUTO_NEXT = "video_auto_next"
    const val KEY_GESTURE = "video_gesture"
    const val KEY_SEEK_INTERVAL = "video_seek_interval"
    const val KEY_DOUBLE_TAP = "video_double_tap"
    const val KEY_LONG_PRESS_SPEED = "video_long_press_speed"
    const val KEY_LONG_PRESS_VALUE = "video_long_press_value"
    const val KEY_VIBRATION = "video_vibration"
    const val KEY_TAP_RATIO = "video_tap_ratio"
    const val KEY_REMEMBER_BACKGROUND = "remember_background"
    const val KEY_REMEMBER_RATIO = "remember_ratio"
    const val KEY_REMEMBER_SPEED = "remember_speed"
    const val KEY_REMEMBER_BRIGHTNESS = "remember_brightness"
    const val KEY_DECODER = "decoder"
    const val KEY_VISUAL_SCOPE = "visual_scope"
    const val KEY_AUDIO_LANGUAGE = "audio_language"
    const val KEY_SUBTITLE_ENABLED = "subtitle_enabled"
    const val KEY_SUBTITLE_RENDER = "subtitle_render"
    const val KEY_REMEMBER_SUBTITLE = "remember_subtitle"
    const val KEY_SUBTITLE_LANGUAGE = "subtitle_language"
    const val KEY_SUBTITLE_SIZE = "subtitle_size"
    const val KEY_SUBTITLE_COLOR = "subtitle_color"
    const val KEY_SUBTITLE_BOTTOM = "subtitle_bottom"
    const val KEY_EQ_ENABLED = "eq_enabled"
    const val KEY_EQ_PRESET = "eq_preset"
    const val KEY_EQ_BAND_PREFIX = "eq_band_"
    const val KEY_EQ_REVERB = "eq_reverb"
    const val KEY_EQ_BASS = "eq_bass"
    const val KEY_EQ_VIRTUALIZER = "eq_virtualizer"
    const val KEY_PIN_HASH = "pin_hash"
    const val KEY_BIOMETRIC = "biometric"
    const val KEY_LAST_TAB = "last_tab"
    const val KEY_MUSIC_SORT = "music_sort"
    const val KEY_PLAYER_SPEED = "player_speed"
    const val KEY_PLAYER_RATIO = "player_ratio"
    const val KEY_PLAYER_REPEAT = "player_repeat_mode"
    const val KEY_PLAYER_BRIGHTNESS = "player_brightness"
    const val KEY_PLAYER_BACKGROUND = "player_background"
    const val KEY_VISUAL_PRESET = "visual_preset"
    const val KEY_COLOR_FILTER = "player_color_filter"

    // Subtitle appearance (persisted by the subtitle style dialog).
    const val KEY_SUBTITLE_TEXT_SIZE = "subtitle_style_size"
    const val KEY_SUBTITLE_STYLE_COLOR = "subtitle_style_color"
    const val KEY_SUBTITLE_STYLE_BOTTOM = "subtitle_style_bottom"
    const val KEY_SUBTITLE_STYLE_MODE = "subtitle_style_mode"

    // Converter / downloader / filter preferences.
    const val KEY_FFMPEG_READY = "ffmpeg_ready"
    const val KEY_BROWSER_HOME = "browser_home"
    const val KEY_BROWSER_UA = "browser_ua"
    const val KEY_BROWSER_INCOGNITO = "browser_incognito"
    const val KEY_MUSIC_MIN_DURATION = "music_min_duration"
    const val KEY_SKIP_VOICE_NOTES = "skip_voice_notes"

    fun get(context: Context): SharedPreferences =
        context.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    fun themeMode(context: Context): String =
        get(context).getString(KEY_THEME_MODE, "system") ?: "system"

    fun accent(context: Context): String =
        get(context).getString(KEY_ACCENT, "blue") ?: "blue"

    fun homeMode(context: Context): String =
        get(context).getString(KEY_HOME_MODE, "all") ?: "all"

    fun homeSort(context: Context): String =
        get(context).getString(KEY_HOME_SORT, "date") ?: "date"

    fun homeGrid(context: Context): Boolean =
        get(context).getBoolean(KEY_HOME_GRID, true)

    fun lastTab(context: Context): Int =
        get(context).getInt(KEY_LAST_TAB, 0)

    fun musicSort(context: Context): String =
        get(context).getString(KEY_MUSIC_SORT, "name") ?: "name"

    fun seekInterval(context: Context): Long =
        get(context).getString(KEY_SEEK_INTERVAL, "10")?.toLongOrNull()?.times(1000L) ?: 10_000L

    fun bool(context: Context, key: String, default: Boolean): Boolean =
        get(context).getBoolean(key, default)

    fun string(context: Context, key: String, default: String): String =
        get(context).getString(key, default) ?: default

    fun int(context: Context, key: String, default: Int): Int =
        get(context).getInt(key, default)

    fun float(context: Context, key: String, default: Float): Float =
        get(context).getFloat(key, default)

    fun edit(context: Context): SharedPreferences.Editor = get(context).edit()

    fun excludedBuckets(context: Context): Set<Long> {
        val raw = get(context).getString(KEY_SCAN_EXCLUDED, null) ?: return emptySet()
        return raw.split(',').mapNotNull { it.trim().toLongOrNull() }.toSet()
    }

    fun setBucketExcluded(context: Context, bucketId: Long, excluded: Boolean) {
        val current = excludedBuckets(context).toMutableSet()
        if (excluded) current.add(bucketId) else current.remove(bucketId)
        get(context).edit()
            .putString(KEY_SCAN_EXCLUDED, current.joinToString(","))
            .apply()
    }

    fun applyTheme(context: Context) {
        val mode = themeMode(context)
        AppCompatDelegate.setDefaultNightMode(
            when (mode) {
                "light", "white" -> AppCompatDelegate.MODE_NIGHT_NO
                "dark" -> AppCompatDelegate.MODE_NIGHT_YES
                else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            }
        )
    }
}
