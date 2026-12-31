package com.samosa.player

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.samosa.player.data.LocalMedia
import com.samosa.player.data.MediaRepository
import com.samosa.player.data.TrashStore
import com.samosa.player.databinding.ActivityCleanerBinding
import com.samosa.player.databinding.ItemCleanerCategoryBinding
import com.samosa.player.util.Formatters
import com.samosa.player.util.ThemeManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class CleanerActivity : AppCompatActivity() {

    companion object {
        fun intent(context: Context): Intent = Intent(context, CleanerActivity::class.java)
    }

    private data class Category(
        val key: String,
        val title: String,
        val description: String,
        val size: Long,
        val clean: () -> Long
    )

    private lateinit var binding: ActivityCleanerBinding
    private val categories = ArrayList<Category>()
    private val selected = HashSet<String>()

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.apply(this)
        super.onCreate(savedInstanceState)
        binding = ActivityCleanerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.toolbar.setNavigationOnClickListener { finish() }
        binding.cleanButton.setOnClickListener { cleanSelected() }
        scan()
    }

    private fun scan() {
        lifecycleScope.launch {
            binding.cleanButton.isEnabled = false
            binding.emptyContainer.visibility = View.GONE
            binding.scroll.visibility = View.VISIBLE
            val found = withContext(Dispatchers.IO) { buildCategories() }
            categories.clear()
            categories.addAll(found)
            selected.clear()
            selected.addAll(found.map { it.key })
            render()
        }
    }

    private fun buildCategories(): List<Category> {
        val result = ArrayList<Category>()

        val cacheSize = dirSize(cacheDir)
        if (cacheSize > 0) {
            result.add(
                Category(
                    key = "cache",
                    title = getString(R.string.cleaner_cache),
                    description = getString(R.string.cleaner_cache_desc),
                    size = cacheSize,
                    clean = {
                        val before = dirSize(cacheDir)
                        cacheDir.listFiles()?.forEach { it.deleteRecursively() }
                        before - dirSize(cacheDir)
                    }
                )
            )
        }

        val emptyDirs = findEmptyDirs()
        if (emptyDirs.isNotEmpty()) {
            result.add(
                Category(
                    key = "empty",
                    title = getString(R.string.cleaner_empty_folders),
                    description = getString(R.string.cleaner_empty_desc),
                    size = emptyDirs.size.toLong(),
                    clean = {
                        emptyDirs.forEach { it.delete() }
                        emptyDirs.size.toLong()
                    }
                )
            )
        }

        val videos = MediaRepository.videos(this)
        val large = videos.filter { it.sizeBytes > 100L * 1024L * 1024L }
        if (large.isNotEmpty()) {
            result.add(
                Category(
                    key = "large",
                    title = getString(R.string.cleaner_large_files),
                    description = getString(R.string.cleaner_large_desc),
                    size = large.sumOf { it.sizeBytes },
                    clean = { moveToTrash(large) }
                )
            )
        }

        val duplicates = videos
            .groupBy { it.title.lowercase() to it.sizeBytes }
            .values
            .filter { it.size > 1 }
            .flatMap { it.drop(1) }
        if (duplicates.isNotEmpty()) {
            result.add(
                Category(
                    key = "duplicates",
                    title = getString(R.string.cleaner_duplicates),
                    description = getString(R.string.cleaner_duplicate_desc),
                    size = duplicates.sumOf { it.sizeBytes },
                    clean = { moveToTrash(duplicates) }
                )
            )
        }

        val watchedUris = com.samosa.player.data.HistoryStore.list(this)
            .filter { it.video }
            .map { it.uri }
            .toHashSet()
        val watched = videos.filter { it.uri.toString() in watchedUris }
        if (watched.isNotEmpty()) {
            result.add(
                Category(
                    key = "watched",
                    title = getString(R.string.cleaner_watched),
                    description = getString(R.string.cleaner_watched_desc),
                    size = watched.size.toLong(),
                    clean = { moveToTrash(watched) }
                )
            )
        }

        return result
    }

    private fun moveToTrash(items: List<LocalMedia>): Long {
        var freed = 0L
        items.forEach { media ->
            if (TrashStore.moveToTrash(this, media)) freed += media.sizeBytes
        }
        return freed
    }

    private fun render() {
        binding.categoryContainer.removeAllViews()
        val hasItems = categories.isNotEmpty()
        binding.scroll.visibility = if (hasItems) View.VISIBLE else View.GONE
        binding.emptyContainer.visibility = if (hasItems) View.GONE else View.VISIBLE
        binding.cleanButton.isEnabled = hasItems

        var total = 0L
        categories.forEach { category ->
            // "empty" and "watched" store an item count rather than bytes, so don't add them to
            // the size total shown under the list.
            if (selected.contains(category.key) &&
                category.key != "empty" && category.key != "watched"
            ) {
                total += category.size
            }
            val row = ItemCleanerCategoryBinding.inflate(
                LayoutInflater.from(this),
                binding.categoryContainer,
                false
            )
            row.title.text = category.title
            row.subtitle.text = category.description
            row.size.text = if (category.key == "empty" || category.key == "watched") {
                getString(R.string.items_count, category.size.toInt())
            } else {
                Formatters.size(category.size)
            }
            row.icon.setImageResource(
                when (category.key) {
                    "cache" -> R.drawable.ic_cleaner
                    "empty" -> R.drawable.ic_folder
                    "large" -> R.drawable.ic_video
                    "watched" -> R.drawable.ic_play_circle
                    else -> R.drawable.ic_playlist
                }
            )
            row.check.isChecked = selected.contains(category.key)
            row.root.setOnClickListener {
                if (selected.contains(category.key)) {
                    selected.remove(category.key)
                } else {
                    selected.add(category.key)
                }
                render()
            }
            binding.categoryContainer.addView(row.root)
        }

        binding.cleanerTotal.text = if (hasItems) {
            getString(R.string.cleaner_found, Formatters.size(total))
        } else {
            getString(R.string.cleaner_none_found)
        }
        binding.cleanButton.text = if (selected.isEmpty()) {
            getString(R.string.cleaner_nothing_selected)
        } else {
            getString(R.string.cleaner_clean)
        }
    }

    private fun cleanSelected() {
        if (selected.isEmpty()) return
        lifecycleScope.launch {
            binding.cleanButton.isEnabled = false
            val freed = withContext(Dispatchers.IO) {
                var total = 0L
                categories.filter { selected.contains(it.key) }.forEach { total += it.clean() }
                total
            }
            Toast.makeText(
                this@CleanerActivity,
                getString(R.string.cleaner_done, Formatters.size(freed)),
                Toast.LENGTH_SHORT
            ).show()
            scan()
        }
    }

    private fun dirSize(dir: File): Long {
        if (!dir.exists()) return 0L
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    private fun findEmptyDirs(): List<File> {
        val roots = listOfNotNull(
            cacheDir,
            filesDir,
            getExternalFilesDir(null)
        )
        val result = ArrayList<File>()
        roots.forEach { root ->
            root.walkTopDown()
                .filter { it.isDirectory && it != root }
                .forEach { dir ->
                    val children = dir.listFiles()
                    if (children != null && children.isEmpty()) result.add(dir)
                }
        }
        return result
    }
}
