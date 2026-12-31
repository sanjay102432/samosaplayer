package com.samosa.player.ui

import android.app.Dialog
import android.os.Bundle
import android.view.View
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.samosa.player.R
import com.samosa.player.util.DlnaCaster
import com.samosa.player.util.DlnaDevice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class CastDialog : DialogFragment() {

    companion object {
        private const val ARG_URI = "uri"
        private const val ARG_TITLE = "title"
        private const val ARG_MIME = "mime"

        fun show(
            manager: FragmentManager,
            uri: String?,
            title: String?,
            mime: String?
        ) {
            CastDialog().apply {
                arguments = Bundle().apply {
                    putString(ARG_URI, uri)
                    putString(ARG_TITLE, title)
                    putString(ARG_MIME, mime)
                }
            }.show(manager, "cast_dialog")
        }
    }

    private val mediaUri: String? get() = arguments?.getString(ARG_URI)
    private val mediaTitle: String? get() = arguments?.getString(ARG_TITLE)
    private val mediaMime: String? get() = arguments?.getString(ARG_MIME)

    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private lateinit var list: ListView
    private var devices: List<DlnaDevice> = emptyList()

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val context = requireContext()
        val density = resources.displayMetrics.density
        val padding = (20 * density).toInt()

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding / 2, padding, 0)
        }

        status = TextView(context).apply {
            text = getString(
                if (mediaUri == null) R.string.cast_no_media else R.string.cast_scanning
            )
        }
        progress = ProgressBar(context).apply {
            isIndeterminate = true
            visibility = if (mediaUri == null) View.GONE else View.VISIBLE
        }
        list = ListView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0
            )
        }

        root.addView(status)
        root.addView(progress)
        root.addView(list)

        list.setOnItemClickListener { _, _, position, _ ->
            devices.getOrNull(position)?.let { cast(it) }
        }

        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.cast_title)
            .setView(root)
            .setNegativeButton(R.string.close, null)
            .create()

        if (mediaUri != null && savedInstanceState == null) {
            scan()
        }
        return dialog
    }

    private fun scan() {
        progress.visibility = View.VISIBLE
        status.text = getString(R.string.cast_scanning)
        lifecycleScope.launch {
            val found = DlnaCaster.discover(requireContext().applicationContext)
            if (!isAdded) return@launch
            devices = found
            progress.visibility = View.GONE
            if (found.isEmpty()) {
                status.text = getString(R.string.cast_none)
                list.adapter = null
            } else {
                status.text = getString(R.string.cast_choose)
                list.adapter = ArrayAdapter(
                    requireContext(),
                    android.R.layout.simple_list_item_1,
                    found.map { it.name }
                )
                val density = resources.displayMetrics.density
                list.layoutParams = list.layoutParams.apply {
                    height = (minOf(found.size, 5) * 64 * density).toInt()
                }
            }
        }
    }

    private fun cast(device: DlnaDevice) {
        val uri = mediaUri ?: return
        progress.visibility = View.VISIBLE
        status.text = getString(R.string.cast_connecting)
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                DlnaCaster.cast(
                    requireContext().applicationContext,
                    device,
                    uri,
                    mediaTitle,
                    mediaMime
                )
            }
            if (!isAdded) return@launch
            progress.visibility = View.GONE
            if (result.isSuccess) {
                Toast.makeText(
                    requireContext(),
                    getString(R.string.cast_sent, device.name),
                    Toast.LENGTH_SHORT
                ).show()
                dismissAllowingStateLoss()
            } else {
                status.text = getString(R.string.cast_failed)
            }
        }
    }
}
