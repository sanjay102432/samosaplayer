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
import com.samosa.player.ui.MediaListFragment
import com.samosa.player.util.ThemeManager

class FolderActivity : AppCompatActivity() {

    companion object {
        private const val EXTRA_BUCKET_ID = "bucket_id"
        private const val EXTRA_NAME = "name"

        fun intent(context: Context, bucketId: Long, name: String?): Intent =
            Intent(context, FolderActivity::class.java).apply {
                putExtra(EXTRA_BUCKET_ID, bucketId)
                putExtra(EXTRA_NAME, name)
            }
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

        val name = getIntent().getStringExtra(EXTRA_NAME)
        binding.toolbar.title = name ?: getString(R.string.title_videos)
        binding.toolbar.setNavigationOnClickListener { finish() }

        if (savedInstanceState == null) {
            val bucketId = getIntent().getLongExtra(EXTRA_BUCKET_ID, -1L)
            supportFragmentManager.beginTransaction()
                .replace(R.id.container, MediaListFragment.newFolderInstance(bucketId, name))
                .commit()
        }
    }
}
