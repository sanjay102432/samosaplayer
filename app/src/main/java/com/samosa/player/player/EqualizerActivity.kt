package com.samosa.player.player

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.media.audiofx.PresetReverb
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.chip.Chip
import com.samosa.player.R
import com.samosa.player.data.Prefs
import com.samosa.player.databinding.ActivityEqualizerBinding
import com.samosa.player.util.ThemeManager
import java.util.Locale

class EqualizerActivity : AppCompatActivity() {

    companion object {
        fun intent(context: Context): Intent = Intent(context, EqualizerActivity::class.java)
    }

    private lateinit var binding: ActivityEqualizerBinding
    private var attachedHere = false
    private var updating = false
    private var customChip: Chip? = null

    private val reverbPresets = listOf(
        PresetReverb.PRESET_NONE.toInt(),
        PresetReverb.PRESET_SMALLROOM.toInt(),
        PresetReverb.PRESET_MEDIUMROOM.toInt(),
        PresetReverb.PRESET_LARGEROOM.toInt()
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.apply(this)
        super.onCreate(savedInstanceState)
        binding = ActivityEqualizerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.toolbar.setNavigationOnClickListener { finish() }

        attachedHere = !AudioEffectsManager.attached
        if (!AudioEffectsManager.attached) {
            AudioEffectsManager.attach(this, 0)
        }

        binding.enableSwitch.isChecked = AudioEffectsManager.isEnabled()
        binding.enableSwitch.setOnCheckedChangeListener { _, checked ->
            if (!updating) AudioEffectsManager.setEnabled(checked)
        }

        binding.savePreset.setOnClickListener {
            Toast.makeText(this, R.string.equalizer_preset_saved, Toast.LENGTH_SHORT).show()
        }

        buildPresets()
        buildBands()
        buildReverb()
        bindSliders()
    }

    private fun buildPresets() {
        binding.presetGroup.removeAllViews()
        val custom = makeChip(getString(R.string.custom))
        customChip = custom
        custom.setOnClickListener {
            updating = true
            binding.presetGroup.clearCheck()
            custom.isChecked = true
            updating = false
            Prefs.edit(this).putString(Prefs.KEY_EQ_PRESET, "Custom").apply()
        }
        binding.presetGroup.addView(custom)

        val names = AudioEffectsManager.presetNames()
        val fallback = listOf("Normal", "Classical", "Dance", "Flat", "Folk", "Rock", "Jazz", "Pop")
        val list = if (names.isEmpty()) fallback else names
        val selected = Prefs.string(this, Prefs.KEY_EQ_PRESET, "Custom")

        list.forEachIndexed { index, name ->
            val chip = makeChip(name)
            chip.isChecked = name.equals(selected, ignoreCase = true)
            chip.setOnClickListener {
                if (updating) return@setOnClickListener
                AudioEffectsManager.usePreset(index)
                updating = true
                custom.isChecked = false
                updating = false
                buildBands()
            }
            binding.presetGroup.addView(chip)
        }
        if (selected.equals("Custom", ignoreCase = true) || binding.presetGroup.checkedChipId == android.view.View.NO_ID) {
            custom.isChecked = true
        }
    }

    private fun makeChip(label: String): Chip = Chip(this).apply {
        text = label
        isCheckable = true
        isCheckedIconVisible = false
        chipMinHeight = resources.displayMetrics.density * 40f
        chipBackgroundColor = ContextCompat.getColorStateList(this@EqualizerActivity, R.color.chip_bg_selector)
        setTextColor(ContextCompat.getColorStateList(this@EqualizerActivity, R.color.chip_text_selector))
        setChipStrokeWidth(0f)
    }

    private fun buildBands() {
        binding.bandContainer.removeAllViews()
        val count = AudioEffectsManager.bandCount.coerceAtLeast(5)
        val range = AudioEffectsManager.bandRange
        val minLevel = range.first
        val maxLevel = range.second
        val span = (maxLevel - minLevel).coerceAtLeast(1)
        val levels = AudioEffectsManager.bandLevels()

        for (band in 0 until count) {
            val column = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            }

            val db = TextView(this).apply {
                text = "0dB"
                textSize = 12f
                gravity = Gravity.CENTER
                setTextColor(ContextCompat.getColor(this@EqualizerActivity, R.color.text_secondary))
            }
            column.addView(db)

            val frame = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    0,
                    1f
                )
            }
            val seek = SeekBar(this).apply {
                max = span
                val level = levels.getOrNull(band) ?: 0
                progress = (level - minLevel).coerceIn(0, span)
                rotation = 270f
                layoutParams = FrameLayout.LayoutParams(
                    resources.displayMetrics.density.toInt() * 220,
                    resources.displayMetrics.density.toInt() * 40
                ).apply { gravity = Gravity.CENTER }
                progressTintList = ColorStateList.valueOf(ContextCompat.getColor(this@EqualizerActivity, R.color.brand))
                thumbTintList = ColorStateList.valueOf(Color.parseColor("#D8D8D8"))
                progressBackgroundTintList = ColorStateList.valueOf(Color.parseColor("#333333"))
            }
            db.text = String.format(Locale.US, "%ddB", levels.getOrNull(band) ?: 0)
            seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    val level = progress + minLevel
                    AudioEffectsManager.setBandLevel(band, level)
                    db.text = String.format(Locale.US, "%ddB", level / 100)
                    markCustom()
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
            })
            frame.addView(seek)
            column.addView(frame)

            val freq = TextView(this).apply {
                val hz = if (AudioEffectsManager.attached) {
                    AudioEffectsManager.centerFrequency(band)
                } else {
                    listOf(60, 230, 910, 3600, 14000).getOrElse(band) { 0 }
                }
                text = if (hz >= 1000) String.format(Locale.US, "%.1fkHz", hz / 1000f) else "${hz}Hz"
                textSize = 12f
                gravity = Gravity.CENTER
                setTextColor(ContextCompat.getColor(this@EqualizerActivity, R.color.text_secondary))
            }
            column.addView(freq)

            binding.bandContainer.addView(column)
        }
    }

    private fun markCustom() {
        updating = true
        customChip?.isChecked = true
        updating = false
        Prefs.edit(this).putString(Prefs.KEY_EQ_PRESET, "Custom").apply()
    }

    private fun buildReverb() {
        binding.reverbGroup.removeAllViews()
        val labels = listOf(
            R.string.none,
            R.string.small_room,
            R.string.medium_room,
            R.string.large_room
        )
        val current = Prefs.int(this, Prefs.KEY_EQ_REVERB, PresetReverb.PRESET_NONE.toInt())
        labels.forEachIndexed { index, label ->
            val chip = makeChip(getString(label))
            chip.isChecked = reverbPresets[index] == current
            chip.setOnClickListener {
                AudioEffectsManager.setReverb(reverbPresets[index])
                updating = true
                for (i in 0 until binding.reverbGroup.childCount) {
                    (binding.reverbGroup.getChildAt(i) as? Chip)?.isChecked = i == index
                }
                updating = false
            }
            binding.reverbGroup.addView(chip)
        }
    }

    private fun bindSliders() {
        val bass = Prefs.int(this, Prefs.KEY_EQ_BASS, 0)
        binding.bassSeek.progress = bass
        binding.bassSeek.setOnSeekBarChangeListener(simpleListener { value ->
            AudioEffectsManager.setBass(value)
        })

        val virtual = Prefs.int(this, Prefs.KEY_EQ_VIRTUALIZER, 0)
        binding.virtualizerSeek.progress = virtual
        binding.virtualizerSeek.setOnSeekBarChangeListener(simpleListener { value ->
            AudioEffectsManager.setVirtualizer(value)
        })
    }

    private fun simpleListener(onChange: (Int) -> Unit): SeekBar.OnSeekBarChangeListener =
        object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) onChange(progress)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        }

    override fun onDestroy() {
        if (attachedHere) AudioEffectsManager.release()
        super.onDestroy()
    }
}
