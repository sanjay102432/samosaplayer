package com.samosa.player.player

import android.content.Context
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.media.audiofx.PresetReverb
import android.media.audiofx.Virtualizer
import com.samosa.player.data.Prefs

object AudioEffectsManager {

    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var virtualizer: Virtualizer? = null
    private var reverb: PresetReverb? = null
    private var appContext: Context? = null

    var sessionId: Int = -1
        private set

    val attached: Boolean get() = equalizer != null
    val bandCount: Int get() = runCatching { equalizer?.numberOfBands?.toInt() ?: 0 }.getOrDefault(0)
    val bandRange: Pair<Int, Int>
        get() = runCatching {
            val range = equalizer?.bandLevelRange ?: return Pair(-1500, 1500)
            Pair(range[0].toInt(), range[1].toInt())
        }.getOrDefault(Pair(-1500, 1500))

    fun attach(context: Context, audioSessionId: Int) {
        if (attached && sessionId == audioSessionId) return
        release()
        appContext = context.applicationContext
        sessionId = audioSessionId
        runCatching { equalizer = Equalizer(0, audioSessionId) }
        runCatching { bassBoost = BassBoost(0, audioSessionId) }
        runCatching { virtualizer = Virtualizer(0, audioSessionId) }
        runCatching { reverb = PresetReverb(0, audioSessionId) }
        applyPersisted()
    }

    fun release() {
        runCatching { equalizer?.release() }
        runCatching { bassBoost?.release() }
        runCatching { virtualizer?.release() }
        runCatching { reverb?.release() }
        equalizer = null
        bassBoost = null
        virtualizer = null
        reverb = null
        sessionId = -1
    }

    fun setEnabled(enabled: Boolean) {
        runCatching { equalizer?.enabled = enabled }
        runCatching { bassBoost?.enabled = enabled }
        runCatching { virtualizer?.enabled = enabled }
        runCatching { reverb?.enabled = enabled }
        context()?.let { Prefs.edit(it).putBoolean(Prefs.KEY_EQ_ENABLED, enabled).apply() }
    }

    fun isEnabled(): Boolean = runCatching {
        equalizer?.enabled == true
    }.getOrDefault(
        context()?.let { Prefs.bool(it, Prefs.KEY_EQ_ENABLED, false) } ?: false
    )

    fun bandLevels(): IntArray {
        val count = bandCount
        val result = IntArray(count)
        for (band in 0 until count) {
            result[band] = runCatching {
                equalizer?.getBandLevel(band.toShort())?.toInt() ?: 0
            }.getOrDefault(0)
        }
        return result
    }

    fun centerFrequency(band: Int): Int =
        runCatching { (equalizer?.getCenterFreq(band.toShort()) ?: 0) / 1000 }.getOrDefault(0)

    fun setBandLevel(band: Int, level: Int) {
        runCatching { equalizer?.setBandLevel(band.toShort(), level.toShort()) }
        context()?.let {
            Prefs.edit(it).putInt(Prefs.KEY_EQ_BAND_PREFIX + band, level).apply()
        }
    }

    fun presetNames(): List<String> {
        val eq = equalizer ?: return emptyList()
        val count = runCatching { eq.numberOfPresets.toInt() }.getOrDefault(0)
        val names = ArrayList<String>(count)
        for (index in 0 until count) {
            runCatching { names.add(eq.getPresetName(index.toShort())) }
        }
        return names
    }

    fun usePreset(index: Int) {
        val eq = equalizer ?: return
        runCatching { eq.usePreset(index.toShort()) }
        context()?.let {
            Prefs.edit(it).putString(Prefs.KEY_EQ_PRESET, presetNames().getOrNull(index) ?: "Custom").apply()
        }
    }

    fun currentPresetName(): String? {
        val eq = equalizer ?: return null
        val index = runCatching { eq.currentPreset.toInt() }.getOrDefault(-1)
        return runCatching { eq.getPresetName(index.toShort()) }.getOrNull()
    }

    fun setBass(strength: Int) {
        runCatching {
            bassBoost?.setStrength(strength.toShort())
            bassBoost?.enabled = strength > 0
        }
        context()?.let { Prefs.edit(it).putInt(Prefs.KEY_EQ_BASS, strength).apply() }
    }

    fun setVirtualizer(strength: Int) {
        runCatching {
            virtualizer?.setStrength(strength.toShort())
            virtualizer?.enabled = strength > 0
        }
        context()?.let { Prefs.edit(it).putInt(Prefs.KEY_EQ_VIRTUALIZER, strength).apply() }
    }

    fun setReverb(preset: Int) {
        runCatching {
            reverb?.preset = preset.toShort()
            reverb?.enabled = preset != PresetReverb.PRESET_NONE.toInt()
        }
        context()?.let { Prefs.edit(it).putInt(Prefs.KEY_EQ_REVERB, preset).apply() }
    }

    private fun applyPersisted() {
        val context = context() ?: return
        val enabled = Prefs.bool(context, Prefs.KEY_EQ_ENABLED, false)
        runCatching { equalizer?.enabled = enabled }
        runCatching { bassBoost?.enabled = enabled }
        runCatching { virtualizer?.enabled = enabled }
        runCatching { reverb?.enabled = enabled }

        val bands = bandCount
        for (band in 0 until bands) {
            val level = Prefs.int(context, Prefs.KEY_EQ_BAND_PREFIX + band, 0)
            runCatching { equalizer?.setBandLevel(band.toShort(), level.toShort()) }
        }

        val presetName = Prefs.string(context, Prefs.KEY_EQ_PRESET, "Custom")
        val presetIndex = presetNames().indexOfFirst { it.equals(presetName, ignoreCase = true) }
        if (presetIndex >= 0) {
            runCatching { equalizer?.usePreset(presetIndex.toShort()) }
        }

        val bass = Prefs.int(context, Prefs.KEY_EQ_BASS, 0)
        runCatching { bassBoost?.setStrength(bass.toShort()) }
        val virtual = Prefs.int(context, Prefs.KEY_EQ_VIRTUALIZER, 0)
        runCatching { virtualizer?.setStrength(virtual.toShort()) }
        val reverbPreset = Prefs.int(context, Prefs.KEY_EQ_REVERB, PresetReverb.PRESET_NONE.toInt())
        runCatching { reverb?.preset = reverbPreset.toShort() }
    }

    private fun context(): Context? = appContext
}
