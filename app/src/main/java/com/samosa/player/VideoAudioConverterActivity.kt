package com.samosa.player

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Log
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.samosa.player.databinding.ActivityVideoAudioConverterBinding
import com.samosa.player.util.ThemeManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.IOException
import java.io.InputStreamReader
import java.util.UUID

class VideoAudioConverterActivity : AppCompatActivity() {

    companion object {
        private const val TAG = "VideoAudioConverter"
        private const val FFMPEG_DIR = "youtubedl-android/packages/ffmpeg"
        private const val MP3_BITRATE = "192k"
        private val TIME_PATTERN = Regex("time=(\\d+):(\\d+):(\\d+(?:\\.\\d+)?)")

        fun intent(context: Context): Intent =
            Intent(context, VideoAudioConverterActivity::class.java)
    }

    private data class SavedAudio(val name: String, val location: String)

    private lateinit var binding: ActivityVideoAudioConverterBinding
    private var selectedVideo: Uri? = null
    private var conversionJob: Job? = null

    @Volatile
    private var ffmpegProcess: Process? = null

    private val videoPicker =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                selectedVideo = uri
                binding.selectedVideo.text = displayName(uri)
                binding.convertButton.isEnabled = conversionJob == null
                binding.result.visibility = View.GONE
            }
        }

    private val writePermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) startConversion()
            else Toast.makeText(this, R.string.conversion_write_permission, Toast.LENGTH_LONG).show()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.apply(this)
        super.onCreate(savedInstanceState)
        binding = ActivityVideoAudioConverterBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.toolbar.setNavigationOnClickListener { finish() }
        binding.chooseVideo.setOnClickListener { videoPicker.launch(arrayOf("video/*")) }
        binding.convertButton.setOnClickListener {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
                ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE
                ) != android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                writePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            } else {
                startConversion()
            }
        }
        binding.cancelButton.setOnClickListener {
            ffmpegProcess?.destroy()
            conversionJob?.cancel()
        }
    }

    override fun onDestroy() {
        ffmpegProcess?.destroy()
        super.onDestroy()
    }

    private fun startConversion() {
        val source = selectedVideo ?: return
        if (binding.formatMp3.isChecked) convertToMp3(source) else extractToM4a(source)
    }

    private fun setBusy(busy: Boolean, horizontalProgress: Boolean = false) {
        binding.chooseVideo.isEnabled = !busy
        binding.convertButton.isEnabled = !busy && selectedVideo != null
        binding.formatGroup.isEnabled = !busy
        binding.formatM4a.isEnabled = !busy
        binding.formatMp3.isEnabled = !busy
        binding.progress.visibility = if (busy) View.VISIBLE else View.GONE
        binding.progress.isIndeterminate = !horizontalProgress
        binding.progressText.visibility = if (busy && horizontalProgress) View.VISIBLE else View.GONE
        binding.cancelButton.visibility = if (busy && horizontalProgress) View.VISIBLE else View.GONE
    }

    // ------------------------------------------------------------------ M4A (fast track copy)

    private fun extractToM4a(source: Uri) {
        setBusy(true, horizontalProgress = false)
        binding.result.visibility = View.GONE
        conversionJob = lifecycleScope.launch {
            try {
                val saved = withContext(Dispatchers.IO) { extractAndSave(source) }
                binding.result.text = getString(R.string.conversion_saved, saved.name) +
                    "\n${saved.location}"
                binding.result.visibility = View.VISIBLE
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                Log.e(TAG, "Audio extraction failed", error)
                val message = if (error is NoAudioTrackException) {
                    getString(R.string.conversion_no_audio)
                } else {
                    getString(
                        R.string.conversion_failed,
                        error.localizedMessage ?: error.javaClass.simpleName
                    )
                }
                binding.result.text = message
                binding.result.visibility = View.VISIBLE
                Toast.makeText(this@VideoAudioConverterActivity, message, Toast.LENGTH_LONG).show()
            } finally {
                conversionJob = null
                setBusy(false)
            }
        }
    }

    private fun extractAndSave(source: Uri): SavedAudio {
        val outputName = "${outputBaseName(source)}.m4a"
        val tempFile = File(cacheDir, "audio_${UUID.randomUUID()}.m4a")

        try {
            extractTrack(source, tempFile)
            return publishAudio(tempFile, outputName, "audio/mp4")
        } finally {
            tempFile.delete()
        }
    }

    private fun outputBaseName(source: Uri): String =
        displayName(source)
            .substringBeforeLast('.', missingDelimiterValue = getString(R.string.conversion_output_name))
            .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            .ifBlank { getString(R.string.conversion_output_name) }

    private fun extractTrack(source: Uri, output: File) {
        val extractor = MediaExtractor()
        var sourceDescriptor: ParcelFileDescriptor? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        try {
            sourceDescriptor = contentResolver.openFileDescriptor(source, "r")
                ?: throw IOException("Cannot open the selected video")
            extractor.setDataSource(sourceDescriptor.fileDescriptor)

            var inputTrack = -1
            var inputFormat: MediaFormat? = null
            for (index in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(index)
                if (format.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) {
                    inputTrack = index
                    inputFormat = format
                    break
                }
            }
            if (inputTrack < 0 || inputFormat == null) throw NoAudioTrackException()

            muxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val outputTrack = muxer.addTrack(inputFormat)
            muxer.start()
            muxerStarted = true
            extractor.selectTrack(inputTrack)

            val formatBufferSize = if (inputFormat.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                inputFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE)
            } else {
                256 * 1024
            }
            var buffer = java.nio.ByteBuffer.allocateDirect(formatBufferSize.coerceAtLeast(64 * 1024))
            val info = MediaCodec.BufferInfo()
            var wroteSample = false

            while (true) {
                val sampleSize = extractor.sampleSize
                if (sampleSize < 0L) break
                if (sampleSize > Int.MAX_VALUE) throw IOException("Audio sample is too large")
                if (sampleSize > buffer.capacity()) {
                    buffer = java.nio.ByteBuffer.allocateDirect(sampleSize.toInt())
                }
                buffer.clear()
                val bytesRead = extractor.readSampleData(buffer, 0)
                if (bytesRead < 0) break
                info.set(0, bytesRead, extractor.sampleTime, extractor.sampleFlags)
                buffer.position(0)
                buffer.limit(bytesRead)
                muxer.writeSampleData(outputTrack, buffer, info)
                wroteSample = true
                extractor.advance()
            }
            if (!wroteSample) throw IOException("No audio samples could be read from this video")
        } finally {
            try {
                if (muxerStarted) muxer?.stop()
            } finally {
                muxer?.release()
                extractor.release()
                sourceDescriptor?.close()
            }
        }
    }

    // ------------------------------------------------------------------ MP3 (FFmpeg)

    private fun convertToMp3(source: Uri) {
        setBusy(true, horizontalProgress = true)
        binding.progress.progress = 0
        binding.progressText.text = getString(R.string.mp3_preparing)
        binding.result.visibility = View.GONE
        conversionJob = lifecycleScope.launch {
            try {
                val saved = withContext(Dispatchers.IO) {
                    val outputName = "${outputBaseName(source)}.mp3"
                    val inputFile = File(cacheDir, "convert_in_${UUID.randomUUID()}")
                    val outputFile = File(cacheDir, "convert_out_${UUID.randomUUID()}.mp3")
                    try {
                        contentResolver.openInputStream(source)?.use { input ->
                            inputFile.outputStream().use { output -> input.copyTo(output) }
                        } ?: throw IOException("Cannot open the selected video")
                        currentCoroutineContext().ensureActive()

                        val durationMs = readDurationMs(source)
                        val binary = prepareFfmpeg()
                        currentCoroutineContext().ensureActive()

                        runFfmpeg(binary, inputFile, outputFile, durationMs) { percent ->
                            launch(Dispatchers.Main) {
                                binding.progress.isIndeterminate = false
                                binding.progress.progress = percent
                                binding.progressText.text =
                                    getString(R.string.mp3_converting_percent, percent)
                            }
                        }
                        currentCoroutineContext().ensureActive()
                        publishAudio(outputFile, outputName, "audio/mpeg")
                    } finally {
                        inputFile.delete()
                        outputFile.delete()
                    }
                }
                binding.result.text = getString(R.string.conversion_saved, saved.name) +
                    "\n${saved.location}"
                binding.result.visibility = View.VISIBLE
                Toast.makeText(this@VideoAudioConverterActivity, R.string.mp3_saved, Toast.LENGTH_SHORT).show()
            } catch (cancel: CancellationException) {
                binding.result.text = getString(R.string.mp3_cancelled)
                binding.result.visibility = View.VISIBLE
                Toast.makeText(this@VideoAudioConverterActivity, R.string.mp3_cancelled, Toast.LENGTH_SHORT).show()
            } catch (error: Exception) {
                Log.e(TAG, "MP3 conversion failed", error)
                val message = getString(
                    R.string.conversion_failed,
                    error.localizedMessage ?: error.javaClass.simpleName
                )
                binding.result.text = message
                binding.result.visibility = View.VISIBLE
                Toast.makeText(this@VideoAudioConverterActivity, message, Toast.LENGTH_LONG).show()
            } finally {
                ffmpegProcess = null
                conversionJob = null
                setBusy(false)
            }
        }
    }

    private fun readDurationMs(source: Uri): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(this, source)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
        } catch (_: Exception) {
            0L
        } finally {
            runCatching { retriever.release() }
        }
    }

    /**
     * Unpacks libffmpeg.zip.so (shared libraries under usr/lib) into noBackupFilesDir using the
     * youtubedl-android helper and returns the executable binary that ships as libffmpeg.so in
     * nativeLibraryDir.
     */
    private fun prepareFfmpeg(): File {
        com.yausername.ffmpeg.FFmpeg.getInstance().init(applicationContext)
        val binary = File(applicationInfo.nativeLibraryDir, "libffmpeg.so")
        if (!binary.exists()) throw IOException("FFmpeg binary is missing for this device ABI")
        if (!binary.canExecute()) binary.setExecutable(true)
        return binary
    }

    private suspend fun runFfmpeg(
        binary: File,
        input: File,
        output: File,
        durationMs: Long,
        onProgress: (Int) -> Unit
    ) {
        val libDir = File(noBackupFilesDir, "$FFMPEG_DIR/usr/lib")
        var percent = 0
        val command = listOf(
            binary.absolutePath,
            "-y",
            "-hide_banner",
            "-i", input.absolutePath,
            "-vn",
            "-map", "0:a:0",
            "-c:a", "libmp3lame",
            "-b:a", MP3_BITRATE,
            "-id3v2_version", "3",
            output.absolutePath
        )
        val builder = ProcessBuilder(command).redirectErrorStream(true)
        builder.environment()["LD_LIBRARY_PATH"] =
            libDir.absolutePath + ":" + applicationInfo.nativeLibraryDir
        builder.environment()["TMPDIR"] = cacheDir.absolutePath

        val process = builder.start()
        ffmpegProcess = process
        runCatching { process.outputStream.close() }

        val tail = ArrayDeque<String>()
        try {
            BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val line = reader.readLine() ?: break
                    tail.addLast(line)
                    if (tail.size > 12) tail.removeFirst()
                    if (durationMs > 0) {
                        val match = TIME_PATTERN.find(line)
                        if (match != null) {
                            val seconds = match.groupValues[1].toLong() * 3600L +
                                match.groupValues[2].toLong() * 60L +
                                match.groupValues[3].toDouble()
                            val value = ((seconds * 1000.0 * 100.0) / durationMs)
                                .toInt().coerceIn(0, 99)
                            if (value != percent) {
                                percent = value
                                onProgress(value)
                            }
                        }
                    }
                }
            }
            val exit = process.waitFor()
            currentCoroutineContext().ensureActive()
            if (exit != 0 || !output.exists() || output.length() == 0L) {
                val detail = tail.lastOrNull { it.isNotBlank() } ?: "FFmpeg exited with code $exit"
                throw IOException(detail.take(180))
            }
            onProgress(100)
        } finally {
            if (process.isAlive) process.destroy()
            ffmpegProcess = null
        }
    }

    // ------------------------------------------------------------------ publishing

    private fun publishAudio(source: File, outputName: String, mimeType: String): SavedAudio {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, outputName)
                put(MediaStore.Audio.Media.MIME_TYPE, mimeType)
                put(
                    MediaStore.Audio.Media.RELATIVE_PATH,
                    "${Environment.DIRECTORY_MUSIC}/SamosaPlayer"
                )
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }
            val uri = contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException(getString(R.string.conversion_destination_error))
            try {
                contentResolver.openOutputStream(uri, "w")?.use { output ->
                    source.inputStream().use { input -> input.copyTo(output) }
                } ?: throw IOException(getString(R.string.conversion_destination_error))
                val ready = ContentValues().apply {
                    put(MediaStore.Audio.Media.IS_PENDING, 0)
                }
                contentResolver.update(uri, ready, null, null)
                return SavedAudio(outputName, "Music/SamosaPlayer")
            } catch (error: Exception) {
                contentResolver.delete(uri, null, null)
                throw error
            }
        }

        val directory = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC),
            "SamosaPlayer"
        )
        if (!directory.exists() && !directory.mkdirs()) {
            throw IOException(getString(R.string.conversion_destination_error))
        }
        val output = uniqueFile(directory, outputName)
        source.copyTo(output, overwrite = false)
        MediaScannerConnection.scanFile(this, arrayOf(output.absolutePath), arrayOf(mimeType), null)
        return SavedAudio(output.name, output.absolutePath)
    }

    private fun uniqueFile(directory: File, name: String): File {
        val base = name.substringBeforeLast('.')
        val extension = name.substringAfterLast('.', "")
        var candidate = File(directory, name)
        var suffix = 1
        while (candidate.exists()) {
            candidate = File(directory, "$base ($suffix).$extension")
            suffix++
        }
        return candidate
    }

    private fun displayName(uri: Uri): String {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) {
                val index = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0) return it.getString(index)
            }
        }
        return getString(R.string.conversion_output_name)
    }

    private class NoAudioTrackException : IOException()
}
