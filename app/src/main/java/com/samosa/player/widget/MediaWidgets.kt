package com.samosa.player.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.RemoteViews
import com.samosa.player.MainActivity
import com.samosa.player.R
import com.samosa.player.SearchActivity
import com.samosa.player.data.HistoryStore
import com.samosa.player.player.PlayerActivity

/** 4x1 standard widget: shows the last played title and plays it with one tap. */
class StandardWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        appWidgetIds.forEach { id ->
            appWidgetManager.updateAppWidget(id, buildStandardWidget(context, id))
        }
    }
}

/** 4x2 search widget: tapping the fake search field opens the in-app search screen. */
class SearchWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        appWidgetIds.forEach { id ->
            appWidgetManager.updateAppWidget(id, buildSearchWidget(context, id))
        }
    }
}

/** 3x3 library widget: the three most recently played items, each opens the player directly. */
class LibraryWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        appWidgetIds.forEach { id ->
            appWidgetManager.updateAppWidget(id, buildLibraryWidget(context, id))
        }
    }
}

/** Re-renders every widget after history changes. */
object MediaWidgets {
    fun refresh(context: Context) {
        val manager = runCatching { AppWidgetManager.getInstance(context) }.getOrNull() ?: return
        update(context, manager, StandardWidgetProvider::class.java) { buildStandardWidget(context, it) }
        update(context, manager, SearchWidgetProvider::class.java) { buildSearchWidget(context, it) }
        update(context, manager, LibraryWidgetProvider::class.java) { buildLibraryWidget(context, it) }
    }

    private fun update(
        context: Context,
        manager: AppWidgetManager,
        provider: Class<*>,
        builder: (Int) -> RemoteViews
    ) {
        val ids = runCatching { manager.getAppWidgetIds(ComponentName(context, provider)) }
            .getOrDefault(IntArray(0))
        ids.forEach { id ->
            runCatching { manager.updateAppWidget(id, builder(id)) }
        }
    }
}

private const val ACTION_OPEN_FLAGS = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP

private fun pendingIntent(context: Context, requestCode: Int, intent: Intent): PendingIntent =
    PendingIntent.getActivity(
        context,
        requestCode,
        intent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

private fun openAppIntent(context: Context): Intent =
    Intent(context, MainActivity::class.java).addFlags(ACTION_OPEN_FLAGS)

private fun buildStandardWidget(context: Context, widgetId: Int): RemoteViews {
    val views = RemoteViews(context.packageName, R.layout.widget_standard)
    val last = HistoryStore.list(context).firstOrNull()
    val open = openAppIntent(context)
    views.setOnClickPendingIntent(R.id.widget_root, pendingIntent(context, widgetId * 10 + 1, open))
    if (last != null) {
        views.setTextViewText(R.id.widget_subtitle, last.title)
        val play = PlayerActivity.intent(context, Uri.parse(last.uri), last.title, last.video)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        views.setOnClickPendingIntent(R.id.widget_play, pendingIntent(context, widgetId * 10 + 2, play))
    } else {
        views.setTextViewText(R.id.widget_subtitle, context.getString(R.string.widget_tap_play))
        views.setOnClickPendingIntent(R.id.widget_play, pendingIntent(context, widgetId * 10 + 2, open))
    }
    return views
}

private fun buildSearchWidget(context: Context, widgetId: Int): RemoteViews {
    val views = RemoteViews(context.packageName, R.layout.widget_search)
    val search = Intent(context, SearchActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    views.setOnClickPendingIntent(
        R.id.widget_search_root,
        pendingIntent(context, widgetId * 10 + 3, search)
    )
    return views
}

private fun buildLibraryWidget(context: Context, widgetId: Int): RemoteViews {
    val views = RemoteViews(context.packageName, R.layout.widget_library)
    views.setOnClickPendingIntent(
        R.id.widget_header,
        pendingIntent(context, widgetId * 100 + 1, openAppIntent(context))
    )
    val entries = HistoryStore.list(context).take(3)
    val itemIds = intArrayOf(R.id.widget_item_0, R.id.widget_item_1, R.id.widget_item_2)
    views.setViewVisibility(R.id.widget_empty, if (entries.isEmpty()) View.VISIBLE else View.GONE)
    itemIds.forEachIndexed { index, viewId ->
        val entry = entries.getOrNull(index)
        if (entry == null) {
            views.setViewVisibility(viewId, View.GONE)
        } else {
            views.setViewVisibility(viewId, View.VISIBLE)
            views.setTextViewText(viewId, entry.title)
            val play = PlayerActivity.intent(context, Uri.parse(entry.uri), entry.title, entry.video)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            views.setOnClickPendingIntent(
                viewId,
                pendingIntent(context, widgetId * 100 + 10 + index, play)
            )
        }
    }
    return views
}
