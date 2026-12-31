package com.samosa.player.player

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.util.TypedValue
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.SeekBar
import android.widget.TextView
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.SubtitleView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.samosa.player.R
import com.samosa.player.data.Prefs
import kotlin.math.roundToInt

/**
 * Subtitle appearance: text size, colour, outline/background style and bottom position.
 * Stored in [Prefs] so the choice follows the user across videos and can be edited either from
 * the player or from Settings > Subtitles.
 */
object SubtitleStyle {
    const val COLOR_WHITE = 0
    const val COLOR_YELLOW = 1
    const val COLOR_CYAN = 2
    const val COLOR_GREEN = 3

    const val MODE_OUTLINE = "outline"
    const val MODE_BACKGROUND = "background"
    const val MODE_PLAIN = "plain"

    const val MIN_TEXT_SIZE = 0.030f
    const val MAX_TEXT_SIZE = 0.110f
    const val MAX_BOTTOM = 0.32f

    val COLORS = intArrayOf(
        Color.WHITE,
        Color.YELLOW,
        Color.CYAN,
        Color.rgb(102, 255, 102)
    )

    data class Config(
        val textSize: Float,
        val colorIndex: Int,
        val bottom: Float,
        val mode: String
    )

    fun load(context: Context): Config = Config(
        textSize = Prefs.float(context, Prefs.KEY_SUBTITLE_TEXT_SIZE, 0.055f)
            .coerceIn(MIN_TEXT_SIZE, MAX_TEXT_SIZE),
        colorIndex = Prefs.int(context, Prefs.KEY_SUBTITLE_STYLE_COLOR, COLOR_WHITE)
            .coerceIn(0, COLORS.size - 1),
        bottom = Prefs.float(context, Prefs.KEY_SUBTITLE_STYLE_BOTTOM, 0.08f)
            .coerceIn(0f, MAX_BOTTOM),
        mode = Prefs.string(context, Prefs.KEY_SUBTITLE_STYLE_MODE, MODE_OUTLINE)
    )

    fun save(context: Context, config: Config) {
        Prefs.edit(context)
            .putFloat(Prefs.KEY_SUBTITLE_TEXT_SIZE, config.textSize.coerceIn(MIN_TEXT_SIZE, MAX_TEXT_SIZE))
            .putInt(Prefs.KEY_SUBTITLE_STYLE_COLOR, config.colorIndex.coerceIn(0, COLORS.size - 1))
            .putFloat(Prefs.KEY_SUBTITLE_STYLE_BOTTOM, config.bottom.coerceIn(0f, MAX_BOTTOM))
            .putString(Prefs.KEY_SUBTITLE_STYLE_MODE, config.mode)
            .apply()
    }

    @UnstableApi
    fun apply(view: SubtitleView, config: Config) {
        val fg = COLORS[config.colorIndex.coerceIn(0, COLORS.size - 1)]
        val background: Int
        val edgeType: Int
        val edgeColor: Int
        when (config.mode) {
            MODE_BACKGROUND -> {
                background = 0xB3000000.toInt()
                edgeType = CaptionStyleCompat.EDGE_TYPE_NONE
                edgeColor = Color.TRANSPARENT
            }
            MODE_PLAIN -> {
                background = Color.TRANSPARENT
                edgeType = CaptionStyleCompat.EDGE_TYPE_NONE
                edgeColor = Color.TRANSPARENT
            }
            else -> {
                background = Color.TRANSPARENT
                edgeType = CaptionStyleCompat.EDGE_TYPE_OUTLINE
                edgeColor = Color.BLACK
            }
        }
        runCatching {
            view.setStyle(
                CaptionStyleCompat(
                    fg,
                    background,
                    Color.TRANSPARENT,
                    edgeType,
                    edgeColor,
                    Typeface.DEFAULT_BOLD
                )
            )
            view.setFixedTextSize(
                TypedValue.COMPLEX_UNIT_FRACTION,
                config.textSize.coerceIn(MIN_TEXT_SIZE, MAX_TEXT_SIZE)
            )
            view.setBottomPaddingFraction(config.bottom.coerceIn(0f, MAX_BOTTOM))
        }
    }

    /** Shows the style editor. [onChanged] fires live on every adjustment. */
    fun showDialog(activity: Activity, onChanged: (Config) -> Unit = {}) {
        val density = activity.resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val onSurface = themeColor(activity, com.google.android.material.R.attr.colorOnSurface)
        val primary = themeColor(activity, androidx.appcompat.R.attr.colorPrimary)
        var config = load(activity)

        fun commit(updated: Config) {
            config = updated
            save(activity, updated)
            onChanged(updated)
        }

        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
        }

        fun label(text: String): TextView = TextView(activity).apply {
            this.text = text
            setTextColor(onSurface)
            textSize = 14f
            setPadding(0, dp(12), 0, dp(2))
        }

        fun bar(max: Int, initial: Int, onChange: (Int) -> Unit): SeekBar = SeekBar(activity).apply {
            this.max = max
            progress = initial.coerceIn(0, max)
            progressTintList = android.content.res.ColorStateList.valueOf(primary)
            thumbTintList = android.content.res.ColorStateList.valueOf(primary)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, p: Int, fromUser: Boolean) {
                    onChange(p)
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) {}

                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }

        container.addView(label(activity.getString(R.string.subtitle_text_size)))
        val initialSize = ((config.textSize - MIN_TEXT_SIZE) / (MAX_TEXT_SIZE - MIN_TEXT_SIZE) * 100f)
            .roundToInt().coerceIn(0, 100)
        container.addView(bar(100, initialSize) { progress ->
            val size = MIN_TEXT_SIZE + (MAX_TEXT_SIZE - MIN_TEXT_SIZE) * (progress / 100f)
            commit(config.copy(textSize = size))
        })

        container.addView(label(activity.getString(R.string.subtitle_position)))
        val initialBottom = (config.bottom / MAX_BOTTOM * 100f).roundToInt().coerceIn(0, 100)
        container.addView(bar(100, initialBottom) { progress ->
            commit(config.copy(bottom = MAX_BOTTOM * (progress / 100f)))
        })

        container.addView(label(activity.getString(R.string.subtitle_color)))
        val colorGroup = RadioGroup(activity).apply { orientation = RadioGroup.HORIZONTAL }
        val colorNames = arrayOf(
            R.string.subtitle_color_white,
            R.string.subtitle_color_yellow,
            R.string.subtitle_color_cyan,
            R.string.subtitle_color_green
        )
        COLORS.forEachIndexed { index, color ->
            val button = RadioButton(activity).apply {
                id = ViewGroup.generateViewId()
                text = activity.getString(colorNames[index])
                textSize = 13f
                setTextColor(color)
                isChecked = index == config.colorIndex
                layoutParams = RadioGroup.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            colorGroup.addView(button)
        }
        colorGroup.setOnCheckedChangeListener { group, checkedId ->
            val index = (0 until group.childCount).firstOrNull { group.getChildAt(it).id == checkedId }
            if (index != null) commit(config.copy(colorIndex = index))
        }
        container.addView(colorGroup)

        container.addView(label(activity.getString(R.string.subtitle_style)))
        val styleGroup = RadioGroup(activity).apply { orientation = RadioGroup.HORIZONTAL }
        val styleModes = arrayOf(MODE_OUTLINE, MODE_BACKGROUND, MODE_PLAIN)
        val styleNames = arrayOf(
            R.string.subtitle_style_outline,
            R.string.subtitle_style_background,
            R.string.subtitle_style_plain
        )
        styleModes.forEachIndexed { index, mode ->
            val button = RadioButton(activity).apply {
                id = ViewGroup.generateViewId()
                text = activity.getString(styleNames[index])
                textSize = 13f
                setTextColor(onSurface)
                isChecked = mode == config.mode
                layoutParams = RadioGroup.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            styleGroup.addView(button)
        }
        styleGroup.setOnCheckedChangeListener { group, checkedId ->
            val index = (0 until group.childCount).firstOrNull { group.getChildAt(it).id == checkedId }
            if (index != null) commit(config.copy(mode = styleModes[index]))
        }
        container.addView(styleGroup)

        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.subtitle_style)
            .setView(container)
            .setPositiveButton(R.string.done, null)
            .setNeutralButton(R.string.reset) { _, _ ->
                commit(Config(0.055f, COLOR_WHITE, 0.08f, MODE_OUTLINE))
            }
            .show()
    }

    private fun themeColor(activity: Activity, attr: Int): Int {
        val tv = TypedValue()
        activity.theme.resolveAttribute(attr, tv, true)
        return if (tv.resourceId != 0) androidx.core.content.ContextCompat.getColor(activity, tv.resourceId) else tv.data
    }
}
