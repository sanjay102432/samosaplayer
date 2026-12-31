package com.samosa.player

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.View
import android.widget.PopupMenu
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.samosa.player.data.LocalMedia
import com.samosa.player.data.PrivateStore
import com.samosa.player.databinding.ActivityPrivateBinding
import com.samosa.player.player.PlayerActivity
import com.samosa.player.ui.MediaAdapter
import com.samosa.player.util.ThemeManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class PrivateActivity : AppCompatActivity() {

    companion object {
        private const val MODE_UNLOCK = 0
        private const val MODE_CREATE = 1
        private const val MODE_CONFIRM = 2

        fun intent(context: Context): Intent = Intent(context, PrivateActivity::class.java)
    }

    private lateinit var binding: ActivityPrivateBinding
    private var mode = MODE_UNLOCK
    private var firstPin = ""
    private val entered = StringBuilder()

    private val adapter = MediaAdapter(
        onClick = { openMedia(it) },
        onMenu = { media, anchor -> showMediaMenu(media, anchor) }
    )

    private val addVideos = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNullOrEmpty()) return@registerForActivityResult
        importVideos(uris)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.apply(this)
        super.onCreate(savedInstanceState)
        binding = ActivityPrivateBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.toolbar.setNavigationOnClickListener { finish() }

        binding.vaultRecycler.layoutManager = LinearLayoutManager(this)
        binding.vaultRecycler.adapter = adapter

        binding.addVideos.setOnClickListener {
            addVideos.launch(arrayOf("video/*"))
        }
        binding.lockNow.setOnClickListener {
            entered.clear()
            mode = MODE_UNLOCK
            binding.vaultContainer.visibility = View.GONE
            binding.lockContainer.visibility = View.VISIBLE
            binding.lockTitle.setText(R.string.enter_pin)
            updateDots()
        }

        setupKeypad()
        setupFingerprint()

        if (PrivateStore.hasPin(this)) {
            mode = MODE_UNLOCK
            binding.lockTitle.setText(R.string.enter_pin)
        } else {
            mode = MODE_CREATE
            binding.lockTitle.setText(R.string.create_pin)
        }
        updateDots()
        binding.vaultCount.text = getString(R.string.video_count, PrivateStore.count(this))
    }

    private fun setupKeypad() {
        val keys = mapOf(
            binding.key0 to "0",
            binding.key1 to "1",
            binding.key2 to "2",
            binding.key3 to "3",
            binding.key4 to "4",
            binding.key5 to "5",
            binding.key6 to "6",
            binding.key7 to "7",
            binding.key8 to "8",
            binding.key9 to "9"
        )
        keys.forEach { (view, digit) ->
            view.setOnClickListener { appendDigit(digit) }
        }
        binding.keyBackspace.setOnClickListener {
            if (entered.isNotEmpty()) {
                entered.deleteCharAt(entered.length - 1)
                updateDots()
            }
        }
    }

    private fun appendDigit(digit: String) {
        if (entered.length >= 4) return
        entered.append(digit)
        binding.pinError.visibility = View.GONE
        updateDots()
        if (entered.length == 4) verify()
    }

    private fun updateDots() {
        val dots = listOf(binding.dot1, binding.dot2, binding.dot3, binding.dot4)
        dots.forEachIndexed { index, view ->
            view.setBackgroundResource(
                if (index < entered.length) R.drawable.bg_dot_filled else R.drawable.bg_dot_empty
            )
        }
    }

    private fun verify() {
        val pin = entered.toString()
        when (mode) {
            MODE_CREATE -> {
                firstPin = pin
                entered.clear()
                updateDots()
                mode = MODE_CONFIRM
                binding.lockTitle.setText(R.string.confirm_pin)
            }
            MODE_CONFIRM -> {
                if (pin == firstPin) {
                    PrivateStore.setPin(this, pin)
                    Toast.makeText(this, R.string.pin_created, Toast.LENGTH_SHORT).show()
                    showVault()
                } else {
                    fail(getString(R.string.pin_mismatch))
                    firstPin = ""
                    mode = MODE_CREATE
                    binding.lockTitle.setText(R.string.create_pin)
                }
            }
            else -> {
                if (PrivateStore.checkPin(this, pin)) {
                    showVault()
                } else {
                    fail(getString(R.string.wrong_pin))
                }
            }
        }
    }

    private fun fail(message: String) {
        entered.clear()
        updateDots()
        binding.pinError.text = message
        binding.pinError.visibility = View.VISIBLE
        binding.dots.animate().translationX(12f).setDuration(50).withEndAction {
            binding.dots.animate().translationX(-12f).setDuration(50).withEndAction {
                binding.dots.animate().translationX(0f).setDuration(50).start()
            }.start()
        }.start()
    }

    private fun showVault() {
        entered.clear()
        updateDots()
        binding.pinError.visibility = View.GONE
        binding.lockContainer.visibility = View.GONE
        binding.vaultContainer.visibility = View.VISIBLE
        refreshVault()
    }

    private fun refreshVault() {
        val items = PrivateStore.list(this)
        adapter.submit(items.map { it.toMedia() })
        binding.vaultEmpty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        binding.vaultCount.text = getString(R.string.video_count, items.size)
    }

    private fun PrivateStore.Item.toMedia(): LocalMedia = LocalMedia(
        id = id.hashCode().toLong(),
        uri = Uri.fromFile(java.io.File(path)),
        title = name,
        durationMs = 0L,
        sizeBytes = size,
        mimeType = mime,
        isVideo = video
    )

    private fun openMedia(media: LocalMedia) {
        startActivity(PlayerActivity.intent(this, media.uri, media.title, media.isVideo))
    }

    private fun showMediaMenu(media: LocalMedia, anchor: View) {
        val item = PrivateStore.list(this).firstOrNull { it.path == media.uri.path } ?: return
        val popup = PopupMenu(this, anchor)
        popup.menu.add(0, 1, 0, R.string.restore)
        popup.menu.add(0, 2, 1, R.string.delete)
        popup.setOnMenuItemClickListener { menuItem ->
            when (menuItem.itemId) {
                1 -> {
                    lifecycleScope.launch {
                        val ok = withContext(Dispatchers.IO) { PrivateStore.restore(this@PrivateActivity, item) }
                        Toast.makeText(
                            this@PrivateActivity,
                            if (ok) R.string.item_restored else R.string.error,
                            Toast.LENGTH_SHORT
                        ).show()
                        refreshVault()
                    }
                    true
                }
                2 -> {
                    MaterialAlertDialogBuilder(this)
                        .setTitle(R.string.delete)
                        .setMessage(R.string.delete_forever_confirm)
                        .setNegativeButton(R.string.cancel, null)
                        .setPositiveButton(R.string.delete) { _, _ ->
                            PrivateStore.delete(this, item)
                            refreshVault()
                        }
                        .show()
                    true
                }
                else -> false
            }
        }
        popup.show()
    }

    private fun importVideos(uris: List<Uri>) {
        lifecycleScope.launch {
            val moved = withContext(Dispatchers.IO) {
                var count = 0
                uris.forEach { uri ->
                    val media = uriToMedia(uri) ?: return@forEach
                    if (PrivateStore.moveToPrivate(this@PrivateActivity, media)) count++
                }
                count
            }
            if (moved > 0) {
                Toast.makeText(
                    this@PrivateActivity,
                    getString(R.string.videos_moved, moved),
                    Toast.LENGTH_SHORT
                ).show()
            } else {
                Toast.makeText(this@PrivateActivity, R.string.error, Toast.LENGTH_SHORT).show()
            }
            refreshVault()
        }
    }

    private fun uriToMedia(uri: Uri): LocalMedia? {
        var name = uri.lastPathSegment ?: "video"
        var size = 0L
        runCatching {
            contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIndex >= 0) name = cursor.getString(nameIndex) ?: name
                    if (sizeIndex >= 0) size = cursor.getLong(sizeIndex)
                }
            }
        }
        val mime = contentResolver.getType(uri)
        return LocalMedia(
            id = uri.hashCode().toLong(),
            uri = uri,
            title = name,
            durationMs = 0L,
            sizeBytes = size,
            mimeType = mime,
            isVideo = mime?.startsWith("video") != false
        )
    }

    private fun setupFingerprint() {
        binding.fingerprint.setOnClickListener {
            val manager = BiometricManager.from(this)
            val result = manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK)
            if (result != BiometricManager.BIOMETRIC_SUCCESS) {
                Toast.makeText(this, R.string.biometric_unlock, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val prompt = BiometricPrompt(
                this,
                ContextCompat.getMainExecutor(this),
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                        if (PrivateStore.hasPin(this@PrivateActivity)) showVault()
                    }
                }
            )
            val info = BiometricPrompt.PromptInfo.Builder()
                .setTitle(getString(R.string.private_videos))
                .setSubtitle(getString(R.string.private_hint))
                .setNegativeButtonText(getString(R.string.cancel))
                .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK)
                .build()
            prompt.authenticate(info)
        }
    }

    override fun onResume() {
        super.onResume()
        if (binding.vaultContainer.visibility == View.VISIBLE) refreshVault()
    }
}
