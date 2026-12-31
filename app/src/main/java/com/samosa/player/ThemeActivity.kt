package com.samosa.player

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.card.MaterialCardView
import com.samosa.player.data.Prefs
import com.samosa.player.databinding.ActivityThemeBinding
import com.samosa.player.util.ThemeManager

class ThemeActivity : AppCompatActivity() {

    companion object {
        fun intent(context: Context): Intent = Intent(context, ThemeActivity::class.java)
    }

    private data class Palette(
        val kind: String,
        val value: String,
        val color: Int,
        val label: String
    )

    private lateinit var binding: ActivityThemeBinding
    private var pendingMode = "system"
    private var pendingAccent = "green"
    private var selectedView: MaterialCardView? = null

    private val palettes = listOf(
        Palette("mode", "system", Color.parseColor("#BDBDBD"), "A"),
        Palette("mode", "white", Color.WHITE, ""),
        Palette("mode", "dark", Color.parseColor("#17171A"), "")
    )

    private val accents = listOf(
        Palette("accent", "green", Color.parseColor("#2ECC71"), ""),
        Palette("accent", "purple", Color.parseColor("#B56CFF"), ""),
        Palette("accent", "teal", Color.parseColor("#1FD1C4"), ""),
        Palette("accent", "pink", Color.parseColor("#FF4F9A"), ""),
        Palette("accent", "orange", Color.parseColor("#FF8A3D"), ""),
        Palette("accent", "blue", Color.parseColor("#4EA1FF"), ""),
        Palette("accent", "classic", Color.parseColor("#2563EB"), ""),
        Palette("accent", "ocean", Color.parseColor("#0EA5E9"), ""),
        Palette("accent", "forest", Color.parseColor("#22C55E"), ""),
        Palette("accent", "sunset", Color.parseColor("#F97316"), ""),
        Palette("accent", "rose", Color.parseColor("#F43F5E"), ""),
        Palette("accent", "mono", Color.parseColor("#9CA3AF"), ""),
        Palette("accent", "violet", Color.parseColor("#8B5CF6"), ""),
        Palette("accent", "custom", Color.parseColor("#64748B"), "+")
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.apply(this)
        super.onCreate(savedInstanceState)
        binding = ActivityThemeBinding.inflate(layoutInflater)
        setContentView(binding.root)

        pendingMode = Prefs.themeMode(this)
        pendingAccent = Prefs.accent(this)

        binding.toolbar.setNavigationOnClickListener { finish() }
        binding.useButton.setOnClickListener { applyTheme() }

        buildPalette()
        updatePreview()
    }

    private fun buildPalette() {
        binding.palette.removeAllViews()
        (palettes + accents).forEach { palette ->
            val card = MaterialCardView(this).apply {
                layoutParams = android.widget.LinearLayout.LayoutParams(dp(50), dp(50)).apply {
                    marginStart = dp(4)
                    marginEnd = dp(4)
                }
                radius = dp(12).toFloat()
                strokeWidth = dp(2)
                setCardBackgroundColor(palette.color)
                cardElevation = 0f
            }
            if (palette.label.isNotEmpty()) {
                val text = TextView(this).apply {
                    text = palette.label
                    gravity = Gravity.CENTER
                    setTextColor(Color.DKGRAY)
                    textSize = 16f
                }
                card.addView(
                    text,
                    android.widget.FrameLayout.LayoutParams(
                        android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                        android.widget.FrameLayout.LayoutParams.MATCH_PARENT
                    )
                )
            }
            card.setOnClickListener {
                if (palette.kind == "mode") {
                    pendingMode = palette.value
                } else if (palette.value == "custom") {
                    showCustomAccentDialog()
                    return@setOnClickListener
                } else {
                    pendingAccent = palette.value
                }
                updateSelection()
                updatePreview()
            }
            binding.palette.addView(card)
        }
        updateSelection()
    }

    private fun updateSelection() {
        var index = 0
        (palettes + accents).forEach { palette ->
            val card = binding.palette.getChildAt(index) as? MaterialCardView
            val isSelected = if (palette.kind == "mode") {
                palette.value == pendingMode
            } else if (palette.value == "custom") {
                pendingAccent.startsWith("#")
            } else {
                palette.value == pendingAccent
            }
            if (palette.kind == "accent" && palette.value == "custom" && pendingAccent.startsWith("#")) {
                val hex = parseHex(pendingAccent)
                if (hex != null) card?.setCardBackgroundColor(hex)
            }
            card?.strokeColor = if (isSelected) {
                ContextCompat.getColor(this, R.color.brand)
            } else {
                Color.parseColor("#33FFFFFF")
            }
            if (isSelected) selectedView = card
            index++
        }
    }

    private fun updatePreview() {
        val light = pendingMode == "white"
        val bg = if (light) Color.WHITE else Color.parseColor("#1B1B1E")
        val text = if (light) Color.parseColor("#111111") else Color.parseColor("#F4F4F5")
        val secondary = if (light) Color.parseColor("#666666") else Color.parseColor("#9B9BA3")
        val accent = accentColor(pendingAccent)

        binding.previewCard.background = GradientDrawable().apply {
            cornerRadius = dp(18).toFloat()
            setColor(bg)
            setStroke(dp(1), Color.parseColor("#33FFFFFF"))
        }
        binding.previewTitle.setTextColor(text)
        binding.previewMode.setTextColor(secondary)
        binding.previewMode.text = when (pendingMode) {
            "white" -> getString(R.string.theme_white)
            "dark" -> getString(R.string.theme_dark)
            else -> getString(R.string.auto_mode)
        }
        listOf(
            binding.previewRow1,
            binding.previewRow2,
            binding.previewRow3,
            binding.previewRow4,
            binding.previewRow5,
            binding.previewRow6
        ).forEach { it.setTextColor(text) }
        listOf(binding.previewThumb1, binding.previewThumb2, binding.previewThumb3).forEach { view ->
            view.background = GradientDrawable().apply {
                cornerRadius = dp(6).toFloat()
                setColor(accent)
                alpha = 120
            }
        }
        binding.toolbar.title = when (pendingMode) {
            "white" -> getString(R.string.theme_white)
            "dark" -> getString(R.string.theme_dark)
            else -> getString(R.string.theme_system_default)
        }
        binding.useButton.text = getString(R.string.use)
    }

    private fun applyTheme() {
        Prefs.edit(this)
            .putString(Prefs.KEY_THEME_MODE, pendingMode)
            .putString(Prefs.KEY_ACCENT, pendingAccent)
            .apply()
        Toast.makeText(this, R.string.theme_applied, Toast.LENGTH_SHORT).show()
        recreate()
    }

    private fun showCustomAccentDialog() {
        val input = android.widget.EditText(this).apply {
            hint = getString(R.string.accent_custom_hint)
            setText(if (pendingAccent.startsWith("#")) pendingAccent else "#2563EB")
            setSelection(text.length)
            setSingleLine(true)
        }
        val container = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), 0)
            addView(input)
        }
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle(R.string.accent_custom)
            .setView(container)
            .setPositiveButton(R.string.ok) { _, _ ->
                val hex = input.text.toString().trim().uppercase()
                val normalized = if (hex.startsWith("#")) hex else "#$hex"
                if (parseHex(normalized) == null) {
                    Toast.makeText(this, R.string.accent_custom_invalid, Toast.LENGTH_SHORT).show()
                } else {
                    pendingAccent = normalized
                    updateSelection()
                    updatePreview()
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun parseHex(value: String): Int? {
        if (!Regex("^#[0-9A-Fa-f]{6}$").matches(value)) return null
        return runCatching { Color.parseColor(value) }.getOrNull()
    }

    private fun accentColor(value: String): Int = when {
        value.startsWith("#") -> parseHex(value) ?: Color.parseColor("#2ECC71")
        value == "purple" || value == "violet" -> Color.parseColor("#B56CFF")
        value == "pink" || value == "rose" -> Color.parseColor("#FF4F9A")
        value == "teal" -> Color.parseColor("#1FD1C4")
        value == "ocean" -> Color.parseColor("#0EA5E9")
        value == "orange" -> Color.parseColor("#FF8A3D")
        value == "sunset" -> Color.parseColor("#F97316")
        value == "blue" -> Color.parseColor("#4EA1FF")
        value == "classic" -> Color.parseColor("#2563EB")
        value == "forest" -> Color.parseColor("#22C55E")
        value == "mono" -> Color.parseColor("#9CA3AF")
        else -> Color.parseColor("#2ECC71")
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
