package com.samosa.player

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.samosa.player.databinding.ActivityHostBinding
import com.samosa.player.ui.BrowserFragment
import com.samosa.player.ui.DownloadsFragment
import com.samosa.player.util.ThemeManager

class HostActivity : AppCompatActivity() {

    companion object {
        const val TYPE_DOWNLOADS = "downloads"
        const val TYPE_BROWSER = "browser"

        private const val EXTRA_TYPE = "type"

        fun intent(context: Context, type: String): Intent =
            Intent(context, HostActivity::class.java).putExtra(EXTRA_TYPE, type)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.apply(this)
        super.onCreate(savedInstanceState)
        val binding = ActivityHostBinding.inflate(layoutInflater)
        setContentView(binding.root)

        WindowCompat.setDecorFitsSystemWindows(window, false)
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.updatePadding(left = bars.left, top = bars.top, right = bars.right)
            insets
        }
        ViewCompat.setOnApplyWindowInsetsListener(binding.container) { view, insets ->
            view.updatePadding(bottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom)
            insets
        }
        ViewCompat.requestApplyInsets(binding.root)

        val type = getIntent().getStringExtra(EXTRA_TYPE) ?: TYPE_DOWNLOADS
        binding.toolbar.title = getString(
            if (type == TYPE_BROWSER) R.string.title_browser else R.string.title_downloads
        )
        binding.toolbar.setNavigationOnClickListener { finish() }

        if (savedInstanceState == null) {
            val fragment = if (type == TYPE_BROWSER) BrowserFragment() else DownloadsFragment()
            supportFragmentManager.beginTransaction()
                .replace(R.id.container, fragment)
                .commit()
        }
    }
}
