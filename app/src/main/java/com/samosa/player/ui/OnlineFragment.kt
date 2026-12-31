package com.samosa.player.ui

import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.Toast
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.samosa.player.DownloaderActivity
import com.samosa.player.R
import com.samosa.player.databinding.FragmentOnlineBinding
import com.samosa.player.databinding.ItemStreamBinding
import com.samosa.player.download.DownloadHelper
import com.samosa.player.download.DownloadItem
import com.samosa.player.player.PlayerActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray

class OnlineFragment : Fragment(R.layout.fragment_online), ReloadableTab {

    companion object {
        private const val STREAM_PREFS = "samosa_online_streams"
        private const val KEY_RECENT = "recent_streams"
        private const val MAX_RECENT = 8
        private val AUDIO_EXTENSIONS = listOf(
            ".mp3", ".m4a", ".aac", ".wav", ".flac", ".ogg", ".opus", ".wma"
        )
        private val MIME_BY_EXTENSION = mapOf(
            ".mp4" to "video/mp4",
            ".m4v" to "video/mp4",
            ".webm" to "video/webm",
            ".mkv" to "video/x-matroska",
            ".mov" to "video/quicktime",
            ".avi" to "video/x-msvideo",
            ".ts" to "video/mp2t",
            ".m3u8" to "application/x-mpegURL",
            ".mpd" to "application/dash+xml",
            ".mp3" to "audio/mpeg",
            ".m4a" to "audio/mp4",
            ".aac" to "audio/aac",
            ".wav" to "audio/wav",
            ".flac" to "audio/flac",
            ".ogg" to "audio/ogg",
            ".opus" to "audio/opus"
        )
    }

    private var _binding: FragmentOnlineBinding? = null
    private val binding get() = _binding!!
    private var pollJob: Job? = null
    private var recentStreams: List<String> = emptyList()

    private val downloadsAdapter = DownloadAdapter(
        onOpen = { openDownload(it) },
        onCancel = { cancelDownload(it) },
        onRetry = { retryDownload(it) },
        onRemove = { removeDownload(it) }
    )

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        _binding = FragmentOnlineBinding.bind(view)

        binding.downloadsRecycler.layoutManager = LinearLayoutManager(requireContext())
        binding.downloadsRecycler.adapter = downloadsAdapter
        binding.downloadsRecycler.itemAnimator = null

        binding.pasteButton.setOnClickListener { pasteFromClipboard() }
        binding.playButton.setOnClickListener { playUrl(binding.streamInput.text?.toString().orEmpty()) }
        binding.downloadButton.setOnClickListener { downloadUrl(binding.streamInput.text?.toString().orEmpty()) }
        binding.streamInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE) {
                playUrl(binding.streamInput.text?.toString().orEmpty())
                true
            } else {
                false
            }
        }

        recentStreams = readRecent()
        renderStreams()
    }

    override fun onResume() {
        super.onResume()
        if (_binding == null) return
        refreshDownloads()
        pollJob?.cancel()
        pollJob = viewLifecycleOwner.lifecycleScope.launch {
            while (isActive) {
                delay(1000)
                refreshDownloads()
            }
        }
    }

    override fun onPause() {
        pollJob?.cancel()
        pollJob = null
        super.onPause()
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (!hidden && _binding != null) {
            recentStreams = readRecent()
            renderStreams()
            refreshDownloads()
        }
    }

    override fun reload() {
        recentStreams = readRecent()
        renderStreams()
        refreshDownloads()
    }

    override fun onDestroyView() {
        pollJob?.cancel()
        pollJob = null
        binding.downloadsRecycler.adapter = null
        _binding = null
        super.onDestroyView()
    }

    // ------------------------------------------------------------------ downloads

    private fun refreshDownloads() {
        val ctx = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val items = withContext(Dispatchers.IO) { DownloadHelper.list(ctx) }
            val b = _binding ?: return@launch
            downloadsAdapter.submitList(items)
            b.downloadsEmpty.isVisible = items.isEmpty()
            b.downloadsRecycler.isVisible = items.isNotEmpty()
        }
    }

    private fun openDownload(item: DownloadItem) {
        val uri = item.uri
        if (uri == null) {
            Toast.makeText(requireContext(), R.string.downloaded_file_missing, Toast.LENGTH_SHORT).show()
            return
        }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, item.mimeType ?: "*/*")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(requireContext(), R.string.no_app_to_open, Toast.LENGTH_SHORT).show()
        }
    }

    private fun cancelDownload(item: DownloadItem) {
        val app = requireContext().applicationContext
        DownloadHelper.cancel(app, item.id)
        Toast.makeText(app, R.string.download_removed, Toast.LENGTH_SHORT).show()
        refreshDownloads()
    }

    private fun retryDownload(item: DownloadItem) {
        val app = requireContext().applicationContext
        val newId = DownloadHelper.retry(app, item)
        Toast.makeText(
            app,
            if (newId != null) R.string.download_started else R.string.download_failed,
            Toast.LENGTH_SHORT
        ).show()
        refreshDownloads()
    }

    private fun removeDownload(item: DownloadItem) {
        val app = requireContext().applicationContext
        DownloadHelper.cancel(app, item.id)
        Toast.makeText(app, R.string.download_removed, Toast.LENGTH_SHORT).show()
        refreshDownloads()
    }

    // ------------------------------------------------------------------ stream actions

    private fun pasteFromClipboard() {
        val clipboard = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val text = clipboard.primaryClip?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)?.coerceToText(requireContext())?.toString()?.trim().orEmpty()
        if (text.isNotEmpty()) {
            binding.streamInput.setText(text)
            binding.streamInput.setSelection(text.length)
        }
    }

    private fun playUrl(raw: String) {
        val uri = parseUrl(raw)
        if (uri == null) {
            Toast.makeText(requireContext(), R.string.stream_invalid, Toast.LENGTH_SHORT).show()
            return
        }
        val url = uri.toString()
        saveRecent(url)
        startActivity(
            PlayerActivity.intent(
                requireContext(),
                uri,
                titleFor(uri),
                !isAudioLink(uri)
            )
        )
    }

    private fun downloadUrl(raw: String) {
        val uri = parseUrl(raw)
        val scheme = uri?.scheme?.lowercase()
        if (uri == null || (scheme != "http" && scheme != "https")) {
            Toast.makeText(requireContext(), R.string.invalid_url, Toast.LENGTH_SHORT).show()
            return
        }
        val app = requireContext().applicationContext
        runCatching {
            DownloadHelper.enqueue(app, uri.toString(), null, guessMime(uri))
        }.onSuccess {
            saveRecent(uri.toString())
            Toast.makeText(app, R.string.stream_download_started, Toast.LENGTH_SHORT).show()
            refreshDownloads()
        }.onFailure {
            Toast.makeText(app, R.string.download_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun parseUrl(raw: String): Uri? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        val uri = runCatching { Uri.parse(text) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https" && scheme != "rtsp" && scheme != "rtmp") return null
        if (uri.host.isNullOrBlank()) return null
        return uri
    }

    private fun isAudioLink(uri: Uri): Boolean {
        val path = uri.path?.lowercase().orEmpty()
        return AUDIO_EXTENSIONS.any { path.endsWith(it) }
    }

    private fun guessMime(uri: Uri): String? {
        val path = uri.path?.lowercase().orEmpty()
        return MIME_BY_EXTENSION.entries.firstOrNull { (ext, _) -> path.endsWith(ext) }?.value
    }

    private fun titleFor(uri: Uri): String {
        val segment = uri.lastPathSegment
            ?.substringAfterLast('/')
            ?.let { runCatching { Uri.decode(it) }.getOrDefault(it) }
            ?.takeIf { it.isNotBlank() }
        if (segment != null && segment != "downloadfile") return segment
        return uri.host ?: uri.toString()
    }

    private fun saveRecent(url: String) {
        val updated = (listOf(url) + recentStreams.filterNot { it == url }).take(MAX_RECENT)
        recentStreams = updated
        val array = JSONArray()
        updated.forEach { array.put(it) }
        prefs().edit().putString(KEY_RECENT, array.toString()).apply()
        renderStreams()
    }

    private fun removeRecent(url: String) {
        val updated = recentStreams.filterNot { it == url }
        recentStreams = updated
        val array = JSONArray()
        updated.forEach { array.put(it) }
        prefs().edit().putString(KEY_RECENT, array.toString()).apply()
        renderStreams()
    }

    private fun readRecent(): List<String> {
        val raw = prefs().getString(KEY_RECENT, null) ?: return emptyList()
        val result = ArrayList<String>()
        runCatching {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val value = array.optString(i)
                if (value.isNotBlank()) result.add(value)
            }
        }
        return result
    }

    private fun prefs() =
        requireContext().applicationContext.getSharedPreferences(STREAM_PREFS, Context.MODE_PRIVATE)

    private fun renderStreams() {
        val b = _binding ?: return
        b.streamsContainer.removeAllViews()
        b.streamsEmpty.isVisible = recentStreams.isEmpty()
        val inflater = LayoutInflater.from(requireContext())
        recentStreams.forEach { url ->
            val row = ItemStreamBinding.inflate(inflater, b.streamsContainer, false)
            row.url.text = url
            row.root.setOnClickListener {
                b.streamInput.setText(url)
                b.streamInput.setSelection(url.length)
            }
            row.menu.setOnClickListener { showStreamMenu(url) }
            b.streamsContainer.addView(row.root)
        }
    }

    private fun showStreamMenu(url: String) {
        val uri = parseUrl(url)
        val isHttp = uri != null && (uri.scheme.equals("http", true) || uri.scheme.equals("https", true))
        val actions = ArrayList<ActionSheet.Action>()
        actions.add(
            ActionSheet.Action(R.drawable.ic_play, getString(R.string.play_stream)) {
                binding.streamInput.setText(url)
                playUrl(url)
            }
        )
        if (isHttp) {
            actions.add(
                ActionSheet.Action(R.drawable.ic_download, getString(R.string.download_stream)) {
                    binding.streamInput.setText(url)
                    downloadUrl(url)
                }
            )
            actions.add(
                ActionSheet.Action(R.drawable.ic_open_in_new, getString(R.string.open_in_browser)) {
                    openInBrowser(url)
                }
            )
        }
        actions.add(
            ActionSheet.Action(R.drawable.ic_close, getString(R.string.remove), destructive = true) {
                removeRecent(url)
            }
        )
        ActionSheet.show(parentFragmentManager, null, actions)
    }

    private fun openInBrowser(url: String) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
        }
        runCatching { startActivity(intent) }.onFailure {
            // Fall back to the in-app browser when no browser handles the link.
            startActivity(DownloaderActivity.intent(requireContext()))
        }
    }

        private val AUDIO_EXTENSIONS = listOf(
            ".mp3", ".m4a", ".aac", ".wav", ".flac", ".ogg", ".opus", ".wma"
        )
        private val MIME_BY_EXTENSION = mapOf(
            ".mp4" to "video/mp4",
            ".m4v" to "video/mp4",
            ".webm" to "video/webm",
            ".mkv" to "video/x-matroska",
            ".mov" to "video/quicktime",
            ".avi" to "video/x-msvideo",
            ".ts" to "video/mp2t",
            ".m3u8" to "application/x-mpegURL",
            ".mpd" to "application/dash+xml",
            ".mp3" to "audio/mpeg",
            ".m4a" to "audio/mp4",
            ".aac" to "audio/aac",
            ".wav" to "audio/wav",
            ".flac" to "audio/flac",
            ".ogg" to "audio/ogg",
            ".opus" to "audio/opus"
        )
}
