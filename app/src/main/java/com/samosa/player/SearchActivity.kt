package com.samosa.player

import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.samosa.player.data.LocalMedia
import com.samosa.player.data.MediaRepository
import com.samosa.player.databinding.ActivitySearchBinding
import com.samosa.player.player.PlayerActivity
import com.samosa.player.ui.ActionSheet
import com.samosa.player.ui.MediaAdapter
import com.samosa.player.ui.PlaylistPicker
import com.samosa.player.util.ThemeManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.widget.Toast

class SearchActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_QUERY = "query"
    }

    private lateinit var binding: ActivitySearchBinding
    private var searchJob: Job? = null

    private val adapter = MediaAdapter(
        onClick = { openPlayer(it) },
        onMenu = { media, _ -> showMenu(media) }
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.apply(this)
        super.onCreate(savedInstanceState)
        binding = ActivitySearchBinding.inflate(layoutInflater)
        setContentView(binding.root)

        WindowCompat.setDecorFitsSystemWindows(window, false)
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.updatePadding(left = bars.left, top = bars.top, right = bars.right)
            insets
        }
        ViewCompat.setOnApplyWindowInsetsListener(binding.recycler) { view, insets ->
            val bottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
            view.updatePadding(bottom = bottom + dp(16))
            insets
        }
        ViewCompat.requestApplyInsets(binding.root)

        binding.toolbar.setNavigationOnClickListener { finish() }
        binding.recycler.layoutManager = LinearLayoutManager(this)
        binding.recycler.adapter = adapter
        binding.emptyContainer.isVisible = false

        binding.searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                runSearch(s?.toString().orEmpty())
            }
        })

        binding.searchInput.requestFocus()

        intent.getStringExtra(EXTRA_QUERY)?.takeIf { it.isNotBlank() }?.let { query ->
            binding.searchInput.setText(query)
            binding.searchInput.setSelection(query.length)
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun runSearch(query: String) {
        searchJob?.cancel()
        val needle = query.trim()
        if (needle.isEmpty()) {
            adapter.submit(emptyList())
            binding.emptyContainer.isVisible = false
            return
        }
        searchJob = lifecycleScope.launch {
            delay(250)
            val items = withContext(Dispatchers.IO) { MediaRepository.search(this@SearchActivity, needle) }
            adapter.submit(items)
            binding.emptyContainer.isVisible = items.isEmpty()
        }
    }

    private fun openPlayer(media: LocalMedia) {
        startActivity(PlayerActivity.intent(this, media.uri, media.title, media.isVideo, listOf(media)))
    }

    private fun showMenu(media: LocalMedia) {
        val actions = listOf(
            ActionSheet.Action(R.drawable.ic_play, getString(R.string.action_play)) {
                openPlayer(media)
            },
            ActionSheet.Action(R.drawable.ic_playlist_add, getString(R.string.add_to_playlist_title)) {
                PlaylistPicker.show(this, supportFragmentManager, listOf(media))
            },
            ActionSheet.Action(R.drawable.ic_share, getString(R.string.share)) {
                share(media)
            }
        )
        ActionSheet.show(supportFragmentManager, media.title, actions)
    }

    private fun share(media: LocalMedia) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = media.mimeType ?: if (media.isVideo) "video/*" else "audio/*"
            putExtra(Intent.EXTRA_STREAM, media.uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { startActivity(Intent.createChooser(intent, getString(R.string.share))) }
            .onFailure { Toast.makeText(this, R.string.no_app, Toast.LENGTH_SHORT).show() }
    }

    override fun onDestroy() {
        searchJob?.cancel()
        super.onDestroy()
    }
}
