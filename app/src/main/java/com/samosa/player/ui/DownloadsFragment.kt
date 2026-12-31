package com.samosa.player.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.EditText
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.samosa.player.R
import com.samosa.player.databinding.FragmentDownloadsBinding
import com.samosa.player.download.DownloadHelper
import com.samosa.player.download.DownloadItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class DownloadsFragment : Fragment(R.layout.fragment_downloads) {

    companion object {
        private const val TAG = "DownloadsFragment"
    }

    private var _binding: FragmentDownloadsBinding? = null
    private val binding get() = _binding!!

    private val adapter = DownloadAdapter(
        onOpen = { openDownload(it) },
        onCancel = { DownloadHelper.cancel(requireContext(), it.id); refresh() },
        onRetry = { DownloadHelper.retry(requireContext(), it); refresh() },
        onRemove = { DownloadHelper.cancel(requireContext(), it.id); refresh() }
    )

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        _binding = FragmentDownloadsBinding.bind(view)
        binding.recycler.layoutManager = LinearLayoutManager(requireContext())
        binding.recycler.adapter = adapter
        binding.addDownload.setOnClickListener { showAddDialog() }
        refresh()
    }

    override fun onResume() {
        super.onResume()
        if (_binding != null) refresh()
    }

    private fun refresh() {
        val context = requireContext()
        viewLifecycleOwner.lifecycleScope.launch {
            val items = withContext(Dispatchers.IO) { DownloadHelper.list(context) }
            if (_binding == null) return@launch
            adapter.submitList(items)
            binding.empty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        }
    }

    private fun showAddDialog() {
        val input = EditText(requireContext()).apply {
            hint = getString(R.string.url)
            setSingleLine()
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.download_from_link)
            .setView(input)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.start_download) { _, _ ->
                val url = input.text.toString().trim()
                if (url.startsWith("http://") || url.startsWith("https://")) {
                    startDownload(url)
                } else {
                    Toast.makeText(requireContext(), R.string.invalid_url, Toast.LENGTH_SHORT).show()
                }
            }
            .show()
    }

    private fun startDownload(url: String) {
        try {
            DownloadHelper.enqueue(requireContext(), url, null)
            Toast.makeText(requireContext(), R.string.download_started, Toast.LENGTH_SHORT).show()
            refresh()
        } catch (error: Exception) {
            Log.e(TAG, "Could not enqueue direct download", error)
            Toast.makeText(requireContext(), R.string.download_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun openDownload(item: DownloadItem) {
        val uri = item.uri ?: return
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, item.mimeType ?: "*/*")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }

        try {
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(requireContext(), R.string.no_app_to_open, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onDestroyView() {
        binding.recycler.adapter = null
        _binding = null
        super.onDestroyView()
    }
}
