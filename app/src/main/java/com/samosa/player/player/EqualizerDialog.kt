package com.samosa.player.player

import android.media.audiofx.Equalizer
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.samosa.player.R
import java.util.Locale

object EqualizerDialog {

    fun show(activity: AppCompatActivity, audioSessionId: Int) {
        val equalizer = try {
            Equalizer(0, audioSessionId)
        } catch (t: Throwable) {
            Toast.makeText(activity, R.string.equalizer_unavailable, Toast.LENGTH_SHORT).show()
            return
        }

        runCatching { equalizer.enabled = true }

        val density = activity.resources.displayMetrics.density
        val padding = (20 * density).toInt()

        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding, padding, 0)
        }

        val enabled = CheckBox(activity).apply {
            text = activity.getString(R.string.equalizer_enabled)
            isChecked = runCatching { equalizer.enabled }.getOrDefault(true)
            setOnCheckedChangeListener { _, checked ->
                runCatching { equalizer.enabled = checked }
            }
        }
        container.addView(enabled)

        val bandCount = runCatching { equalizer.numberOfBands.toInt() }.getOrDefault(0)
        val range = runCatching { equalizer.bandLevelRange }.getOrNull()

        if (bandCount > 0 && range != null) {
            val min = range[0].toInt()
            val max = range[1].toInt()
            val span = (max - min).coerceAtLeast(1)

            for (band in 0 until bandCount) {
                val level = runCatching {
                    equalizer.getBandLevel(band.toShort()).toInt()
                }.getOrDefault(0)
                val frequency = runCatching {
                    equalizer.getCenterFreq(band.toShort()) / 1000
                }.getOrDefault(0)

                val label = TextView(activity).apply {
                    text = String.format(Locale.US, "%d Hz", frequency)
                    setPadding(0, padding / 2, 0, 0)
                }

                val slider = SeekBar(activity).apply {
                    this.max = span
                    progress = (level - min).coerceIn(0, span)
                    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(
                            seekBar: SeekBar?,
                            progress: Int,
                            fromUser: Boolean
                        ) {
                            if (fromUser) {
                                runCatching {
                                    equalizer.setBandLevel(
                                        band.toShort(),
                                        (progress + min).toShort()
                                    )
                                }
                            }
                        }

                        override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit

                        override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
                    })
                }

                container.addView(label)
                container.addView(
                    slider,
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                )
            }
        }

        val scroll = ScrollView(activity).apply {
            addView(
                container,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }

        var released = false
        fun release() {
            if (!released) {
                released = true
                runCatching { equalizer.release() }
            }
        }

        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.equalizer)
            .setView(scroll)
            .setPositiveButton(R.string.close) { _, _ -> release() }
            .setOnDismissListener { release() }
            .show()
    }
}
