package com.samosa.player.util

import android.app.Activity
import android.graphics.Color
import androidx.appcompat.app.AppCompatDelegate
import com.samosa.player.R
import com.samosa.player.data.Prefs

object ThemeManager {

    private val accentStyles = mapOf(
        "green" to R.style.ThemeOverlay_Samosa_Accent_Green,
        "purple" to R.style.ThemeOverlay_Samosa_Accent_Purple,
        "violet" to R.style.ThemeOverlay_Samosa_Accent_Violet,
        "teal" to R.style.ThemeOverlay_Samosa_Accent_Teal,
        "pink" to R.style.ThemeOverlay_Samosa_Accent_Pink,
        "rose" to R.style.ThemeOverlay_Samosa_Accent_Rose,
        "orange" to R.style.ThemeOverlay_Samosa_Accent_Orange,
        "sunset" to R.style.ThemeOverlay_Samosa_Accent_Sunset,
        "blue" to R.style.ThemeOverlay_Samosa_Accent_Blue,
        "classic" to R.style.ThemeOverlay_Samosa_Accent_Classic,
        "ocean" to R.style.ThemeOverlay_Samosa_Accent_Ocean,
        "forest" to R.style.ThemeOverlay_Samosa_Accent_Forest,
        "mono" to R.style.ThemeOverlay_Samosa_Accent_Mono
    )

    private val accentHex = mapOf(
        "#2ECC71" to "green",
        "#B56CFF" to "purple",
        "#1FD1C4" to "teal",
        "#FF4F9A" to "pink",
        "#FF8A3D" to "orange",
        "#4EA1FF" to "blue",
        "#2563EB" to "classic",
        "#0EA5E9" to "ocean",
        "#22C55E" to "forest",
        "#F97316" to "sunset",
        "#F43F5E" to "rose",
        "#9CA3AF" to "mono",
        "#8B5CF6" to "violet"
    )

    fun apply(activity: Activity) {
        val mode = Prefs.themeMode(activity)
        AppCompatDelegate.setDefaultNightMode(
            when (mode) {
                "light", "white" -> AppCompatDelegate.MODE_NIGHT_NO
                "dark" -> AppCompatDelegate.MODE_NIGHT_YES
                else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            }
        )
        activity.setTheme(R.style.Theme_SamosaPlayer)
        val accentStyle = accentStyleFor(Prefs.accent(activity))
        if (accentStyle != 0) {
            activity.theme.applyStyle(accentStyle, true)
        }
    }

    private fun accentStyleFor(value: String): Int {
        val key = if (value.startsWith("#")) nearestAccent(value) else value
        return accentStyles[key] ?: 0
    }

    /** Custom hex colors are applied through the closest named palette overlay. */
    private fun nearestAccent(hex: String): String? {
        val color = runCatching { Color.parseColor(hex) }.getOrNull() ?: return null
        val exact = "#%06X".format(0xFFFFFF and color)
        accentHex[exact]?.let { return it }
        return accentHex.minByOrNull { (candidate, _) ->
            val other = Color.parseColor(candidate)
            val dr = Color.red(color) - Color.red(other)
            val dg = Color.green(color) - Color.green(other)
            val db = Color.blue(color) - Color.blue(other)
            dr * dr + dg * dg + db * db
        }?.value
    }
}
