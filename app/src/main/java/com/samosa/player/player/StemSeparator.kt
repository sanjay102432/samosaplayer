package com.samosa.player.player

import ai.onnxruntime.*
import android.content.Context
import android.media.*
import android.net.Uri
import java.io.*
import java.nio.*
import kotlin.math.*
import kotlinx.coroutines.*

/** Offline Spleeter inference. Only one decoded block and one track's results are cached. */
internal class StemSeparator(private val context: Context) {
    private val dir = File(context.cacheDir, "spleeter").apply { mkdirs() }
    private val rate = 44100
    private val hop = 1024
    private val n = 4096
    private val chunk = 512 * hop
    private val window = FloatArray(n) { (0.5 - 0.5 * cos(2 * PI * it / n)).toFloat() }
    private val re = FloatArray(n)
    private val im = FloatArray(n)
    private val cosine = FloatArray(n/2) { cos(2 * PI * it / n).toFloat() }
    private val sine = FloatArray(n/2) { sin(2 * PI * it / n).toFloat() }

    suspend fun split(uri: Uri, progress: (Int) -> Unit): Pair<File, File> {
        val raw = File(dir, "source.pcm")
        val voice = File(dir, "voice.wav")
        val backing = File(dir, "backing.wav")
        val env = OrtEnvironment.getEnvironment()
        try {
            voice.delete()
            backing.delete()
            decode(uri, raw)
            val count = (raw.length()/4).toInt()
            require(count > 0 && dir.usableSpace > raw.length()*2 + 16000000L)
            val job = currentCoroutineContext().job
            OrtSession.SessionOptions().use { opts ->
                opts.setIntraOpNumThreads(3)
                opts.setInterOpNumThreads(1)
                opts.setCPUArenaAllocator(false)
                fun model(name: String): OrtSession {
                    val bytes = context.assets.open("spleeter/$name.fp16.onnx").use { it.readBytes() }
                    return env.createSession(bytes, opts)
                }
                model("vocals").use { vocals ->
                    model("accompaniment").use { music ->
                        RandomAccessFile(raw, "r").use { input ->
                            voice.outputStream().buffered().use { v ->
                                backing.outputStream().buffered().use { b ->
                                    val header = header(count)
                                    v.write(header)
                                    b.write(header)
                                    val block = ByteArray((chunk + n)*4)
                                    val samples = ByteBuffer.wrap(block).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                                    val magnitude = FloatArray(2*chunk)
                                    val overlap = Array(2) { FloatArray(n) }
                                    val musicOverlap = Array(2) { FloatArray(n) }
                                    val original = ByteBuffer.allocate(hop*4).order(ByteOrder.LITTLE_ENDIAN)
                                    val isolated = ByteBuffer.allocate(hop*4).order(ByteOrder.LITTLE_ENDIAN)
                                    for (start in 0 until count + 3*hop step chunk) {
                                        job.ensureActive()
                                        block.fill(0)
                                        val first = start - 3*hop
                                        val skip = max(0, -first)
                                        val from = max(0, first)
                                        input.seek(from * 4L)
                                        input.readFully(block, skip*4, min(chunk+n-skip, count-from)*4)
                                        val frames = min(512, (count + 4*hop - 1 - start)/hop)
                                        magnitude.fill(0f)
                                        for (t in 0 until frames) {
                                            job.ensureActive()
                                            for (c in 0..1) {
                                                analyze(samples, t, c)
                                                for (i in 0 until hop) {
                                                    magnitude[c*chunk+t*hop+i] = sqrt(re[i]*re[i]+im[i]*im[i])
                                                }
                                            }
                                        }
                                        val mask = OnnxTensor.createTensor(env, FloatBuffer.wrap(magnitude),
                                            longArrayOf(2,1,512,1024)).use { tensor ->
                                            val a = predict(vocals, tensor)
                                            job.ensureActive()
                                            val m = predict(music, tensor)
                                            for (i in a.indices) {
                                                val x = a[i]*a[i]
                                                val y = m[i]*m[i]
                                                a[i] = x / (x+y+1e-10f)
                                            }
                                            a
                                        }
                                        for (t in 0 until frames) {
                                            job.ensureActive()
                                            val pos = first + t*hop
                                            for (c in 0..1) {
                                                analyze(samples,t,c)
                                                isolate(mask, c*chunk+t*hop)
                                                fft(true)
                                                val acc = overlap[c]
                                                val musicAcc = musicOverlap[c]
                                                for (i in 0 until n) {
                                                    val scale = window[i]/(1.5f*n)
                                                    acc[i] += re[i]*scale
                                                    musicAcc[i] += im[i]*scale
                                                }
                                                if (pos >= 0) {
                                                    for (i in 0 until min(hop,count-pos)) {
                                                        val index = 2*i+c
                                                        val instrumental = (musicAcc[i]*32768).roundToInt()
                                                        val vocal = (acc[i]*32768).roundToInt()
                                                        isolated.putShort(index*2, vocal.clip())
                                                        original.putShort(index*2, instrumental.clip())
                                                    }
                                                }
                                                acc.copyInto(acc,0,hop,n)
                                                acc.fill(0f,n-hop)
                                                musicAcc.copyInto(musicAcc,0,hop,n)
                                                musicAcc.fill(0f,n-hop)
                                            }
                                            if (pos >= 0) {
                                                val bytes = min(hop,count-pos)*4
                                                v.write(isolated.array(),0,bytes)
                                                b.write(original.array(),0,bytes)
                                            }
                                        }
                                        progress(min(100, ((start+chunk)*100L/count).toInt()))
                                    }
                                }
                            }
                        }
                    }
                }
            }
            check(voice.length() == 44L+raw.length() && backing.length() == voice.length())
            return voice to backing
        } finally {
            raw.delete()
        }
    }

    // Suppress uncertain bins in BOTH outputs. Preserve bins that the network
    // classifies confidently, and keep the original mix available separately.
    private fun clean(p: Float): Float = p*p*sqrt(p)

    private fun isolate(mask: FloatArray, offset: Int) {
        // Pack voice + i*backing into one inverse FFT. Both masks are real
        // and symmetric, so the resulting time signals share no imaginary part.
        for (i in 0 until n) {
            val bin = min(i, n-i)
            val p = if (bin < hop) mask[offset+bin] else 0f
            val v = clean(p)
            val b = clean(1f-p)
            val r = re[i]
            val j = im[i]
            re[i] = r*v - j*b
            im[i] = j*v + r*b
        }
    }

    private fun Int.clip() = coerceIn(-32768,32767).toShort()

    private fun predict(session: OrtSession, tensor: OnnxTensor): FloatArray =
        session.run(mapOf(session.inputNames.first() to tensor)).use {
            val result = FloatArray(2*chunk)
            (it[0] as OnnxTensor).floatBuffer.get(result)
            result
        }

    private fun header(samples: Int): ByteArray = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        .put("RIFF".toByteArray()).putInt(36+samples*4).put("WAVEfmt ".toByteArray())
        .putInt(16).putShort(1).putShort(2).putInt(rate).putInt(rate*4).putShort(4).putShort(16)
        .put("data".toByteArray()).putInt(samples*4).array()

    private suspend fun decode(uri: Uri, file: File) {
        require(uri.scheme == "content" || uri.scheme == "file")
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            val index = (0 until extractor.trackCount).first {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            }
            extractor.selectTrack(index)
            val format = extractor.getTrackFormat(index)
            val mime = requireNotNull(format.getString(MediaFormat.KEY_MIME))
            val codec = MediaCodec.createDecoderByType(mime)
            try {
                codec.configure(format, null, null, 0)
                codec.start()
                val info = MediaCodec.BufferInfo()
                var sentEnd = false
                var inputRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                var phase = 0
                var lastL = 0
                var lastR = 0
                val bytes = ByteBuffer.allocate(65536).order(ByteOrder.LITTLE_ENDIAN)
                val job = currentCoroutineContext().job
                file.outputStream().buffered().use { out ->
                    while (true) {
                        job.ensureActive()
                        if (!sentEnd) {
                            val slot = codec.dequeueInputBuffer(5000)
                            if (slot >= 0) {
                                val size = extractor.readSampleData(codec.getInputBuffer(slot)!!,0)
                                sentEnd = size < 0
                                codec.queueInputBuffer(slot,0,max(0,size),max(0L,extractor.sampleTime),
                                    if (sentEnd) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                                if (!sentEnd) extractor.advance()
                            }
                        }
                        val slot = codec.dequeueOutputBuffer(info,5000)
                        if (slot == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                            val f = codec.outputFormat
                            inputRate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            require(channels in 1..2 && inputRate > 0)
                            require(!f.containsKey(MediaFormat.KEY_PCM_ENCODING) ||
                                f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_16BIT)
                        }
                        if (slot < 0) continue
                        val pcm = codec.getOutputBuffer(slot)!!.order(ByteOrder.LITTLE_ENDIAN)
                        while (pcm.remaining() >= channels*2) {
                            val l = pcm.short.toInt()
                            val r = if (channels == 1) l else pcm.short.toInt()
                            phase += rate
                            while (phase >= inputRate) {
                                phase -= inputRate
                                val w = phase.toFloat()/rate
                                bytes.putShort((l+(lastL-l)*w).roundToInt().clip())
                                bytes.putShort((r+(lastR-r)*w).roundToInt().clip())
                                if (!bytes.hasRemaining()) {
                                    out.write(bytes.array())
                                    bytes.clear()
                                }
                            }
                            lastL = l
                            lastR = r
                        }
                        codec.releaseOutputBuffer(slot,false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    }
                    out.write(bytes.array(),0,bytes.position())
                }
            } finally { codec.release() }
        } finally { extractor.release() }
    }

    private fun analyze(samples: ShortBuffer, t: Int, c: Int) {
        for (i in 0 until n) {
            re[i] = samples[(t*hop+i)*2+c] * window[i] / 32768f
            im[i] = 0f
        }
        fft(false)
    }

    private fun fft(inverse: Boolean) {
        for (i in 0 until n) {
            val j = Integer.reverse(i) ushr 20
            if (j <= i) continue
            val a = re[i]
            val b = im[i]
            re[i] = re[j]
            im[i] = im[j]
            re[j] = a
            im[j] = b
        }
        var step = 1
        while (step < n) {
            for (k in 0 until step) {
                val index = k*n/(2*step)
                val c = cosine[index]
                val s = if (inverse) sine[index] else -sine[index]
                var i = k
                while (i < n) {
                    val j = i+step
                    val x = re[j]*c-im[j]*s
                    val y = im[j]*c+re[j]*s
                    re[j] = re[i]-x
                    im[j] = im[i]-y
                    re[i] += x
                    im[i] += y
                    i += 2*step
                }
            }
            step *= 2
        }
    }
}
