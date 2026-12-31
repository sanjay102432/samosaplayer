package com.samosa.player

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ThumbnailUtils
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import android.util.LruCache
import android.util.Size
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.tabs.TabLayout
import com.samosa.player.databinding.ActivityStatusSaverBinding
import com.samosa.player.player.PlayerActivity
import com.samosa.player.util.ThemeManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Lists WhatsApp / WhatsApp Business status images and videos before WhatsApp deletes them after
 * 24 hours, and lets the user save them to the gallery or share them.
 */
class StatusSaverActivity : AppCompatActivity() {

    companion object {
        fun intent(context: Context): Intent = Intent(context, StatusSaverActivity::class.java)

        private const val FILTER_ALL = 0
        private const val FILTER_IMAGES = 1
        private const val FILTER_VIDEOS = 2
    }

    private data class StatusItem(
        val file: File,
        val isVideo: Boolean,
        val source: String,
        val modified: Long
    )

    private lateinit var binding: ActivityStatusSaverBinding
    private var allItems: List<StatusItem> = emptyList()
    private var filter = FILTER_ALL
    private var loadJob: Job? = null
    private val thumbCache = LruCache<String, Bitmap>(80)
    private val adapter = StatusAdapter()

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { load() }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.apply(this)
        super.onCreate(savedInstanceState)
        binding = ActivityStatusSaverBinding.inflate(layoutInflater)
        setContentView(binding.root)

        WindowCompat.setDecorFitsSystemWindows(window, false)
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.updatePadding(left = bars.left, top = bars.top, right = bars.right, bottom = bars.bottom)
            insets
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = finish()
        })

        binding.toolbar.setNavigationOnClickListener { finish() }
        binding.tabs.addTab(binding.tabs.newTab().setText(R.string.status_tab_all))
        binding.tabs.addTab(binding.tabs.newTab().setText(R.string.status_tab_images))
        binding.tabs.addTab(binding.tabs.newTab().setText(R.string.status_tab_videos))
        binding.tabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                filter = tab.position
                render()
            }

            override fun onTabUnselected(tab: TabLayout.Tab) = Unit
            override fun onTabReselected(tab: TabLayout.Tab) = Unit
        })
        binding.refreshButton.setOnClickListener { load() }
        binding.recycler.layoutManager = GridLayoutManager(this, 3)
        binding.recycler.adapter = adapter
    }

    override fun onResume() {
        super.onResume()
        load()
    }

    override fun onDestroy() {
        loadJob?.cancel()
        super.onDestroy()
    }

    private fun hasAccess(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) ==
                PackageManager.PERMISSION_GRANTED
        }

    private fun load() {
        loadJob?.cancel()
        if (!hasAccess()) {
            allItems = emptyList()
            render()
            return
        }
        loadJob = lifecycleScope.launch {
            val items = withContext(Dispatchers.IO) { scan() }
            if (isFinishing || isDestroyed) return@launch
            allItems = items
            render()
        }
    }

    private fun statusDirs(): List<Pair<File, String>> {
        val root = Environment.getExternalStorageDirectory()
        return listOf(
            File(root, "WhatsApp/Media/.Statuses") to getString(R.string.status_source_whatsapp),
            File(root, "Android/media/com.whatsapp/WhatsApp/Media/.Statuses") to getString(R.string.status_source_whatsapp),
            File(root, "WhatsApp Business/Media/.Statuses") to getString(R.string.status_source_business),
            File(root, "Android/media/com.whatsapp.w4b/WhatsApp Business/Media/.Statuses") to getString(R.string.status_source_business)
        )
    }

    private fun scan(): List<StatusItem> {
        val result = ArrayList<StatusItem>()
        val seen = HashSet<String>()
        for ((dir, source) in statusDirs()) {
            val files = dir.listFiles() ?: continue
            for (file in files) {
                if (!file.isFile || file.length() <= 0L) continue
                val lower = file.name.lowercase(Locale.US)
                val isImage = lower.endsWith(".jpg") || lower.endsWith(".jpeg") ||
                    lower.endsWith(".png") || lower.endsWith(".webp")
                val isVideo = lower.endsWith(".mp4") || lower.endsWith(".mkv") ||
                    lower.endsWith(".3gp") || lower.endsWith(".webm")
                if (!isImage && !isVideo) continue
                val key = file.name + ":" + file.length()
                if (!seen.add(key)) continue
                result.add(StatusItem(file, isVideo, source, file.lastModified()))
            }
        }
        return result.sortedByDescending { it.modified }
    }

    private fun visibleItems(): List<StatusItem> = when (filter) {
        FILTER_IMAGES -> allItems.filter { !it.isVideo }
        FILTER_VIDEOS -> allItems.filter { it.isVideo }
        else -> allItems
    }

    private fun render() {
        if (!hasAccess()) {
            binding.recycler.visibility = View.GONE
            binding.count.text = ""
            showState(
                icon = R.drawable.ic_shield,
                title = getString(R.string.status_storage_title),
                desc = getString(R.string.status_grant_desc),
                action = getString(R.string.status_grant),
                secondary = getString(R.string.status_open_wa)
            ) { openAllFilesSettings() }
            return
        }
        val items = visibleItems()
        binding.count.text = getString(R.string.items_count, items.size)
        if (items.isEmpty()) {
            binding.recycler.visibility = View.GONE
            showState(
                icon = R.drawable.ic_photo,
                title = getString(R.string.status_empty_title),
                desc = getString(R.string.status_empty_desc),
                action = getString(R.string.status_open_wa),
                secondary = getString(R.string.status_grant)
            ) { openWhatsApp() }
        } else {
            binding.stateContainer.visibility = View.GONE
            binding.recycler.visibility = View.VISIBLE
            binding.recycler.scrollToPosition(0)
            adapter.submit(items)
        }
    }

    private fun showState(
        icon: Int,
        title: String,
        desc: String,
        action: String,
        secondary: String,
        onAction: () -> Unit
    ) {
        binding.stateContainer.visibility = View.VISIBLE
        binding.stateIcon.setImageResource(icon)
        binding.stateTitle.text = title
        binding.stateDesc.text = desc
        binding.stateAction.visibility = View.VISIBLE
        binding.stateAction.text = action
        binding.stateAction.setOnClickListener { onAction() }
        binding.refreshButton.text = secondary
        binding.refreshButton.setOnClickListener {
            if (!hasAccess()) openWhatsApp() else load()
        }
    }

    private fun openAllFilesSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val intent = Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:$packageName")
            )
            runCatching { startActivity(intent) }.onFailure {
                runCatching { startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
                    .onFailure { Toast.makeText(this, R.string.status_save_failed, Toast.LENGTH_SHORT).show() }
            }
        } else {
            permissionLauncher.launch(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
    }

    private fun openWhatsApp() {
        val wa = packageManager.getLaunchIntentForPackage("com.whatsapp")
        val business = packageManager.getLaunchIntentForPackage("com.whatsapp.w4b")
        val target = wa ?: business
        if (target != null) {
            runCatching { startActivity(target) }.onFailure {
                Toast.makeText(this, R.string.no_app, Toast.LENGTH_SHORT).show()
            }
        } else {
            Toast.makeText(this, R.string.no_app, Toast.LENGTH_SHORT).show()
        }
    }

    // ------------------------------------------------------------------ item actions

    private fun mimeOf(item: StatusItem): String {
        val lower = item.file.name.lowercase(Locale.US)
        return when {
            lower.endsWith(".mp4") -> "video/mp4"
            lower.endsWith(".mkv") -> "video/x-matroska"
            lower.endsWith(".3gp") -> "video/3gpp"
            lower.endsWith(".webm") -> "video/webm"
            lower.endsWith(".png") -> "image/png"
            lower.endsWith(".webp") -> "image/webp"
            else -> "image/jpeg"
        }
    }

    private fun openItem(item: StatusItem) {
        if (item.isVideo) {
            startActivity(PlayerActivity.intent(this, Uri.fromFile(item.file), item.file.name, true))
            return
        }
        runCatching {
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", item.file)
            val intent = Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, mimeOf(item))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(intent)
        }.onFailure { showActions(item) }
    }

    private fun showActions(item: StatusItem) {
        val options = arrayOf(
            getString(R.string.status_save),
            getString(R.string.status_share),
            getString(if (item.isVideo) R.string.status_play else R.string.open)
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(item.file.name)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> saveItem(item)
                    1 -> shareItem(item)
                    else -> openItem(item)
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun shareItem(item: StatusItem) {
        runCatching {
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", item.file)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = mimeOf(item)
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(send, getString(R.string.status_share)))
        }.onFailure {
            Toast.makeText(this, R.string.status_save_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun saveItem(item: StatusItem) {
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) { copyToGallery(item) }
            Toast.makeText(
                this@StatusSaverActivity,
                if (ok) R.string.status_saved else R.string.status_save_failed,
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun copyToGallery(item: StatusItem): Boolean = runCatching {
        val mime = mimeOf(item)
        val ext = item.file.extension.ifEmpty { if (item.isVideo) "mp4" else "jpg" }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
            .format(Date(item.modified.takeIf { it > 0L } ?: System.currentTimeMillis()))
        val name = "Status_${stamp}.$ext"
        val folder = if (item.isVideo) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES
        val collection = if (item.isVideo) {
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        } else {
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "$folder/SamosaPlayer")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = contentResolver.insert(collection, values) ?: return false
            contentResolver.openOutputStream(uri)?.use { out ->
                item.file.inputStream().use { input -> input.copyTo(out) }
            } ?: return false
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            contentResolver.update(uri, values, null, null)
            true
        } else {
            val dir = File(Environment.getExternalStoragePublicDirectory(folder), "SamosaPlayer")
            if (!dir.exists()) dir.mkdirs()
            val target = File(dir, name)
            item.file.inputStream().use { input ->
                target.outputStream().use { out -> input.copyTo(out) }
            }
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DATA, target.absolutePath)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            }
            contentResolver.insert(collection, values) != null
        }
    }.getOrDefault(false)

    // ------------------------------------------------------------------ thumbnails

    private fun decodeThumb(item: StatusItem): Bitmap? = runCatching {
        if (item.isVideo) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ThumbnailUtils.createVideoThumbnail(item.file, Size(360, 360), null)
            } else {
                ThumbnailUtils.createVideoThumbnail(
                    item.file.absolutePath,
                    MediaStore.Video.Thumbnails.MINI_KIND
                )
            }
        } else {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(item.file.absolutePath, bounds)
            var sample = 1
            val target = 360
            while (bounds.outWidth / (sample * 2) >= target && bounds.outHeight / (sample * 2) >= target) {
                sample *= 2
            }
            BitmapFactory.decodeFile(
                item.file.absolutePath,
                BitmapFactory.Options().apply { inSampleSize = sample }
            )
        }
    }.getOrNull()

    private fun loadThumb(view: ImageView, item: StatusItem) {
        val path = item.file.absolutePath
        val cached = thumbCache.get(path)
        if (cached != null) {
            view.setImageBitmap(cached)
            return
        }
        view.tag = path
        lifecycleScope.launch {
            val bitmap = withContext(Dispatchers.IO) { decodeThumb(item) }
            if (bitmap != null) {
                thumbCache.put(path, bitmap)
                if (view.tag == path) view.setImageBitmap(bitmap)
            }
        }
    }

    // ------------------------------------------------------------------ adapter

    private inner class StatusAdapter : RecyclerView.Adapter<StatusAdapter.Holder>() {
        private var items: List<StatusItem> = emptyList()

        fun submit(list: List<StatusItem>) {
            items = list
            @Suppress("NotifyDataSetChanged")
            notifyDataSetChanged()
        }

        inner class Holder(view: View) : RecyclerView.ViewHolder(view) {
            val card: MaterialCardView = view.findViewById(R.id.card)
            val thumb: ImageView = view.findViewById(R.id.thumb)
            val playBadge: ImageView = view.findViewById(R.id.playBadge)
            val sourceBadge: TextView = view.findViewById(R.id.sourceBadge)
            val name: TextView = view.findViewById(R.id.name)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
            Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_status, parent, false))

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val item = items[position]
            holder.playBadge.visibility = if (item.isVideo) View.VISIBLE else View.GONE
            holder.sourceBadge.text = item.source
            holder.name.text = item.file.name
            holder.thumb.setImageResource(if (item.isVideo) R.drawable.ic_video else R.drawable.ic_photo)
            holder.thumb.scaleType = if (item.isVideo) ImageView.ScaleType.CENTER_CROP else ImageView.ScaleType.CENTER_CROP
            loadThumb(holder.thumb, item)
            holder.card.setOnClickListener { openItem(item) }
            holder.card.setOnLongClickListener {
                showActions(item)
                true
            }
        }
    }
}
