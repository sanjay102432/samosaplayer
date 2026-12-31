package com.samosa.player.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

enum class MixMode { ORIGINAL, MUTE_VOCALS, MUTE_INSTRUMENTAL }

@UnstableApi
class CenterChannelVocalReductionAudioProcessor : BaseAudioProcessor() {
    @Volatile var mode = MixMode.ORIGINAL
    @Volatile var processedMode = MixMode.ORIGINAL
        private set
    private val filter = StereoFilter()
    private var pending = 0
    private var active = false
    private val floating get() = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat =
        if (inputAudioFormat.channelCount == 2 &&
            inputAudioFormat.encoding in intArrayOf(C.ENCODING_PCM_16BIT, C.ENCODING_PCM_FLOAT))
            inputAudioFormat else AudioFormat.NOT_SET

    override fun onFlush() {
        pending = 0
        active = false
        filter.reset()
        processedMode = MixMode.ORIGINAL
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return
        val selected = mode
        val output = replaceOutputBuffer(inputBuffer.remaining() + pending * inputAudioFormat.bytesPerFrame)
            .order(ByteOrder.LITTLE_ENDIAN)
        if (!active && selected == MixMode.ORIGINAL) {
            output.put(inputBuffer)
        } else {
            active = true
            inputBuffer.order(ByteOrder.LITTLE_ENDIAN)
            while (inputBuffer.remaining() >= inputAudioFormat.bytesPerFrame) {
                val l = if (floating) inputBuffer.float else inputBuffer.short / 32768f
                val r = if (floating) inputBuffer.float else inputBuffer.short / 32768f
                pending++
                process(l, r, selected, output)
            }
        }
        output.flip()
        processedMode = selected
    }

    private fun process(l: Float, r: Float, selected: MixMode, output: ByteBuffer) {
        if (!filter.push(l, r, inputAudioFormat.sampleRate)) return
        val count = min(pending, StereoFilter.HOP)
        for (i in 0 until count) {
            val voice = filter.voice[i]
            when (selected) {
                MixMode.ORIGINAL -> write(output, filter.left[i], filter.right[i])
                MixMode.MUTE_VOCALS -> write(output, filter.left[i] - voice, filter.right[i] - voice)
                MixMode.MUTE_INSTRUMENTAL -> write(output, voice, voice)
            }
        }
        pending -= count
    }

    private fun write(out: ByteBuffer, l: Float, r: Float) {
        if (floating) {
            out.putFloat(l.coerceIn(-1f, 1f))
            out.putFloat(r.coerceIn(-1f, 1f))
        } else {
            out.putShort((l * 32768).roundToInt().coerceIn(-32768, 32767).toShort())
            out.putShort((r * 32768).roundToInt().coerceIn(-32768, 32767).toShort())
        }
    }

    override fun onQueueEndOfStream() {
        if (pending == 0) return
        val out = replaceOutputBuffer(pending * inputAudioFormat.bytesPerFrame).order(ByteOrder.LITTLE_ENDIAN)
        while (pending > 0) process(0f, 0f, mode, out)
        out.flip()
    }
}

// Overlap-add with a sine window. Estimate centered voice-band energy in
// each frequency bin and subtract the same estimate from both channels.
private class StereoFilter {
    companion object { const val HOP = 512; const val N = HOP * 2 }
    val left = FloatArray(N)
    val right = FloatArray(N)
    val voice = FloatArray(HOP)
    private val tail = FloatArray(HOP)
    private val real = FloatArray(N)
    private val imag = FloatArray(N)
    private val window = FloatArray(N) { sin(PI * (it + 0.5) / N).toFloat() }
    private val cosine = FloatArray(HOP) { cos(2 * PI * it / N).toFloat() }
    private val sine = FloatArray(HOP) { sin(2 * PI * it / N).toFloat() }
    private var offset = N
    private var primed = false

    fun reset() {
        left.fill(0f)
        right.fill(0f)
        tail.fill(0f)
        offset = N
        primed = false
    }

    fun push(l: Float, r: Float, rate: Int): Boolean {
        if (offset == N) {
            left.copyInto(left, 0, HOP, N)
            right.copyInto(right, 0, HOP, N)
            offset = HOP
        }
        left[offset] = l
        right[offset++] = r
        if (offset < N) return false
        for (i in 0 until N) {
            real[i] = (left[i] + right[i]) * window[i] * 0.5f
            imag[i] = (left[i] - right[i]) * window[i] * 0.5f
        }
        fft(false)
        // Unpack two real transforms from one complex transform.
        real[0] = 0f
        imag[0] = 0f
        real[HOP] = 0f
        imag[HOP] = 0f
        for (i in 1 until HOP) {
            val j = N - i
            val mr = (real[i] + real[j]) * 0.5f
            val mi = (imag[i] - imag[j]) * 0.5f
            val sr = (imag[i] + imag[j]) * 0.5f
            val si = (real[j] - real[i]) * 0.5f
            val mid = mr * mr + mi * mi
            val side = sr * sr + si * si
            val hz = i * rate.toFloat() / N
            val band = min((hz - 65f) / 80f, (10000f - hz) / 2500f).coerceIn(0f, 1f)
            val gain = band * max(0f, mid - side) / (mid + 3f * side + 1e-12f)
            real[i] = mr * gain
            imag[i] = mi * gain
            real[j] = real[i]
            imag[j] = -imag[i]
        }
        fft(true)
        for (i in 0 until HOP) {
            voice[i] = tail[i] + real[i] * window[i] / N
            tail[i] = real[i + HOP] * window[i + HOP] / N
        }
        val ready = primed
        primed = true
        return ready
    }

    private fun fft(inverse: Boolean) {
        for (i in 0 until N) {
            val j = Integer.reverse(i) ushr 22
            if (j <= i) continue
            val a = real[i]
            val b = imag[i]
            real[i] = real[j]
            imag[i] = imag[j]
            real[j] = a
            imag[j] = b
        }
        var step = 1
        while (step < N) {
            for (k in 0 until step) {
                val index = k * HOP / step
                val c = cosine[index]
                val s = if (inverse) sine[index] else -sine[index]
                var i = k
                while (i < N) {
                    val j = i + step
                    val x = real[j] * c - imag[j] * s
                    val y = imag[j] * c + real[j] * s
                    real[j] = real[i] - x
                    imag[j] = imag[i] - y
                    real[i] += x
                    imag[i] += y
                    i += 2 * step
                }
            }
            step *= 2
        }
    }
}
