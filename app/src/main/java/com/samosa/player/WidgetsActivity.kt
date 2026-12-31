package com.samosa.player

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.samosa.player.databinding.ActivityWidgetsBinding
import com.samosa.player.databinding.ItemWidgetCardBinding
import com.samosa.player.util.ThemeManager
import com.samosa.player.widget.LibraryWidgetProvider
import com.samosa.player.widget.MiniWidgetProvider
import com.samosa.player.widget.SearchWidgetProvider
import com.samosa.player.widget.StandardWidgetProvider

class WidgetsActivity : AppCompatActivity() {

    companion object {
        fun intent(context: Context): Intent = Intent(context, WidgetsActivity::class.java)
    }

    private data class WidgetInfo(
        val name: String,
        val size: String,
        val icon: Int,
        val preview: String,
        val provider: Class<*>
    )

    private lateinit var binding: ActivityWidgetsBinding

    private val widgets = listOf(
        WidgetInfo("Mini", "2*1 cells", R.drawable.ic_play, "Samosa Music", MiniWidgetProvider::class.java),
        WidgetInfo("Standard", "4*1 cells", R.drawable.ic_music, "Samosa Music", StandardWidgetProvider::class.java),
        WidgetInfo("Search", "4*2 cells", R.drawable.ic_search, "Search Videos & Music", SearchWidgetProvider::class.java),
        WidgetInfo("Library", "3*3 cells", R.drawable.ic_widgets, "Recent Media", LibraryWidgetProvider::class.java)
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.apply(this)
        super.onCreate(savedInstanceState)
        binding = ActivityWidgetsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.toolbar.setNavigationOnClickListener { finish() }
        buildCards()
    }

    private fun buildCards() {
        binding.widgetContainer.removeAllViews()
        widgets.forEach { info ->
            val row = ItemWidgetCardBinding.inflate(
                LayoutInflater.from(this),
                binding.widgetContainer,
                false
            )
            row.widgetName.text = info.name
            row.widgetSize.text = getString(
                R.string.widget_size_label,
                info.size
            )
            row.widgetIcon.setImageResource(info.icon)
            row.widgetPreviewTitle.text = info.preview
            row.widgetAdd.setOnClickListener { addWidget(info) }
            binding.widgetContainer.addView(row.root)
        }
    }

    private fun addWidget(info: WidgetInfo) {
        val manager = AppWidgetManager.getInstance(this)
        val component = ComponentName(this, info.provider)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && manager.isRequestPinAppWidgetSupported) {
            val requested = runCatching {
                manager.requestPinAppWidget(component, null, null)
            }.getOrDefault(false)
            if (requested) {
                Toast.makeText(this, getString(R.string.widget_pin_requested, info.name), Toast.LENGTH_SHORT).show()
                return
            }
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(info.name)
            .setMessage(R.string.add_widget_instructions)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.open) { _, _ -> openPicker() }
            .show()
    }

    private fun openPicker() {
        // ACTION_APPWIDGET_PICK normally needs the system to allocate a widget id; it is not part
        // of the public SDK, so just try opening the picker and fall back to the hint toast.
        val intent = Intent(AppWidgetManager.ACTION_APPWIDGET_PICK)
        runCatching { startActivity(intent) }.onFailure {
            Toast.makeText(this, R.string.widget_picker_unavailable, Toast.LENGTH_LONG).show()
        }
    }
}
