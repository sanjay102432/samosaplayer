package com.samosa.player.ui

import android.app.Activity
import android.text.InputType
import android.widget.EditText
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.samosa.player.R
import com.samosa.player.download.DownloadHelper

object NetworkDialog {

    fun show(activity: Activity, onPlay: (String) -> Unit, onDownload: ((String) -> Unit)? = null) {
        val input = EditText(activity).apply {
            hint = activity.getString(R.string.network_url_hint)
            setSingleLine()
            inputType = InputType.TYPE_TEXT_VARIATION_URI
            setText("https://")
            setSelection(text.length)
        }
        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.enter_network_url)
            .setView(input)
            .setMessage(R.string.network_url_help)
            .setNegativeButton(R.string.cancel, null)
            .setNeutralButton(R.string.download_upper) { _, _ ->
                val url = input.text.toString().trim()
                if (!valid(url)) {
                    Toast.makeText(activity, R.string.network_invalid, Toast.LENGTH_SHORT).show()
                    return@setNeutralButton
                }
                if (onDownload != null) {
                    onDownload(url)
                } else {
                    val id = DownloadHelper.enqueue(activity, url, null)
                    Toast.makeText(
                        activity,
                        if (id == -1L) R.string.download_failed else R.string.download_started,
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
            .setPositiveButton(R.string.play_upper) { _, _ ->
                val url = input.text.toString().trim()
                if (!valid(url)) {
                    Toast.makeText(activity, R.string.network_invalid, Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                onPlay(url)
            }
            .create()
        dialog.setOnShowListener {
            input.requestFocus()
            dialog.window?.setSoftInputMode(
                android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
            )
        }
        dialog.show()
    }

    private fun valid(url: String): Boolean =
        url.startsWith("http://") || url.startsWith("https://")
}
