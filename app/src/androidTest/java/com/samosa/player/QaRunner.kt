package com.samosa.player

import android.app.Activity
import android.app.Application
import android.app.Instrumentation
import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import androidx.activity.OnBackPressedDispatcherOwner
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.io.File

/**
 * QA driver that exercises the real activities on a device and stores screenshots
 * in /sdcard/Android/data/com.samosa.player/files/qa.
 *
 * Touch events are dispatched in-process (activity root / dialog root) because the
 * test device blocks shell/adb input injection.
 */
class QaRunner : Instrumentation() {

    private lateinit var device: UiDevice
    private lateinit var outDir: File
    private val pkg = "com.samosa.player"
    private val log = StringBuilder()
    private var args: Bundle? = null
    private var resumed: Activity? = null

    override fun onCreate(arguments: Bundle?) {
        args = arguments
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        var ok = false
        var message = ""
        try {
            device = UiDevice.getInstance(this)
            outDir = File(targetContext.getExternalFilesDir(null), "qa").apply { mkdirs() }
            val app = targetContext.applicationContext as Application
            runOnMainSync {
                app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
                    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
                    override fun onActivityStarted(activity: Activity) = Unit
                    override fun onActivityResumed(activity: Activity) { resumed = activity }
                    override fun onActivityPaused(activity: Activity) { if (resumed === activity) resumed = null }
                    override fun onActivityStopped(activity: Activity) = Unit
                    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
                    override fun onActivityDestroyed(activity: Activity) = Unit
                })
            }
            val scenario = args?.getString("scenario") ?: "smoke"
            log.append("scenario=$scenario\n")
            scenarios()[scenario]?.invoke() ?: error("unknown scenario $scenario")
            ok = true
        } catch (t: Throwable) {
            Log.e("QA", "FAILED", t)
            message = t.stackTraceToString().take(2500)
            log.append("ERROR: $t\n")
            if (::device.isInitialized && ::outDir.isInitialized) runCatching { shot("error") }
        }
        Log.i("QA", "RESULT ok=$ok $message\n$log")
        finish(if (ok) 0 else 1, Bundle().apply { putString("stream", log.toString()) })
    }

    private fun scenarios(): Map<String, () -> Unit> = mapOf(
        "smoke" to { smoke() },
        "videos" to { videos() },
        "folder" to { folderFlow() },
        "player" to { player() },
        "music" to { music() },
        "playlists" to { playlistFlow() },
        "online" to { online() },
        "settings" to { settings() },
        "light" to { light() }
    )

    // ------------------------------------------------------------------ selectors

    private sealed interface Sel {
        data class Id(val name: String) : Sel
        data class Txt(val text: String, val contains: Boolean = false) : Sel
        data class Desc(val desc: String) : Sel
        data class Cls(val name: String) : Sel
        object ImageButton : Sel
        object Img : Sel
    }

    private fun resId(name: String): Int =
        targetContext.resources.getIdentifier(name, "id", pkg)

    private fun matches(view: View, sel: Sel): Boolean {
        if (!view.isShown) return false
        return when (sel) {
            is Sel.Id -> view.id == resId(sel.name)
            is Sel.Txt -> view is TextView && view.text?.toString()?.let {
                if (sel.contains) it.contains(sel.text, ignoreCase = true) else it == sel.text
            } == true
            is Sel.Desc -> view.contentDescription?.toString()?.let {
                sel.desc == it || sel.desc == it.replace(" ", "_")
            } == true
            is Sel.Cls -> view.javaClass.name == sel.name ||
                (sel.name == "EditText" && view is EditText) ||
                (sel.name == "TextView" && view.javaClass == TextView::class.java)
            is Sel.ImageButton -> view is android.widget.ImageButton
            is Sel.Img -> view is android.widget.ImageView
        }
    }

    private fun collect(view: View, sel: Sel, out: MutableList<View>) {
        if (view.visibility != View.VISIBLE) return
        if (matches(view, sel)) out.add(view)
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) collect(view.getChildAt(i), sel, out)
        }
    }

    private fun globalWindowViews(): List<View> {
        val wmg = Class.forName("android.view.WindowManagerGlobal")
        val instance = wmg.getMethod("getInstance").invoke(null)
        val field = wmg.getDeclaredField("mViews")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val views = field.get(instance) as List<View>
        return synchronized(views) { ArrayList(views) }
    }

    /** Root views ordered topmost first. */
    private fun topRoots(): List<View> = runOnMainSyncGet {
        globalWindowViews().filter { it.isShown && it.width > 0 && it.height > 0 }.reversed()
    }

    private data class Target(val root: View, val view: View, val x: Float, val y: Float)

    private fun locate(sel: Sel, rootOnly: View? = null): Target? {
        val roots = if (rootOnly != null) listOf(rootOnly) else topRoots()
        for (root in roots) {
            val found = ArrayList<View>()
            runOnMainSync { collect(root, sel, found) }
            val view = found.firstOrNull() ?: continue
            val loc = IntArray(2)
            runOnMainSync { view.getLocationInWindow(loc) }
            val x = loc[0] + view.width / 2f
            val y = loc[1] + view.height / 2f
            return Target(root, view, x, y)
        }
        return null
    }

    private fun tapToolbarOverflow() {
        val end = SystemClock.uptimeMillis() + 8000
        while (SystemClock.uptimeMillis() < end) {
            for (root in topRoots()) {
                val found = ArrayList<View>()
                runOnMainSync { collect(root, Sel.Desc("More"), found) }
                val target = found.firstOrNull { v ->
                    val loc = IntArray(2)
                    runOnMainSync { v.getLocationInWindow(loc) }
                    loc[1] < 320
                }?.let { v ->
                    val loc = IntArray(2)
                    runOnMainSync { v.getLocationInWindow(loc) }
                    Target(root, v, loc[0] + v.width / 2f, loc[1] + v.height / 2f)
                }
                if (target != null) {
                    dispatchTap(target)
                    SystemClock.sleep(500)
                    return
                }
            }
            SystemClock.sleep(100)
        }
        error("toolbar overflow not found")
    }

    private fun waitFor(sel: Sel, timeout: Long = 8000): Target {
        val end = SystemClock.uptimeMillis() + timeout
        while (SystemClock.uptimeMillis() < end) {
            val t = locate(sel)
            if (t != null) return t
            SystemClock.sleep(80)
        }
        error("Not found: $sel")
    }

    private fun exists(sel: Sel, timeout: Long = 1000): Boolean {
        val end = SystemClock.uptimeMillis() + timeout
        while (SystemClock.uptimeMillis() < end) {
            if (locate(sel) != null) return true
            SystemClock.sleep(80)
        }
        return false
    }

    // ------------------------------------------------------------------ touch

    private fun dispatchTap(target: Target, holdMs: Long = 40) {
        val downTime = SystemClock.uptimeMillis()
        runOnMainSync {
            val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, target.x, target.y, 0)
            target.root.dispatchTouchEvent(down)
            down.recycle()
        }
        if (holdMs > 100) SystemClock.sleep(holdMs)
        else SystemClock.sleep(holdMs)
        val upTime = SystemClock.uptimeMillis()
        runOnMainSync {
            val up = MotionEvent.obtain(downTime, upTime, MotionEvent.ACTION_UP, target.x, target.y, 0)
            target.root.dispatchTouchEvent(up)
            up.recycle()
        }
        SystemClock.sleep(120)
    }

    private fun tap(sel: Sel, timeout: Long = 8000) {
        val target = waitFor(sel, timeout)
        dispatchTap(target)
        SystemClock.sleep(400)
    }

    private fun longPress(sel: Sel, timeout: Long = 6000) {
        val target = waitFor(sel, timeout)
        dispatchTap(target, 850)
        SystemClock.sleep(500)
    }

    private fun tapRaw(root: View, x: Float, y: Float) {
        val downTime = SystemClock.uptimeMillis()
        runOnMainSync {
            val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, x, y, 0)
            root.dispatchTouchEvent(down)
            down.recycle()
        }
        SystemClock.sleep(50)
        runOnMainSync {
            val up = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, x, y, 0)
            root.dispatchTouchEvent(up)
            up.recycle()
        }
        SystemClock.sleep(150)
    }

    private fun swipeTop(x1: Float, y1: Float, x2: Float, y2: Float, steps: Int = 18, durationMs: Long = 280) {
        val root = topRoots().firstOrNull() ?: return
        val downTime = SystemClock.uptimeMillis()
        runOnMainSync {
            val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, x1, y1, 0)
            root.dispatchTouchEvent(down)
            down.recycle()
        }
        val stepSleep = durationMs / steps
        for (i in 1..steps) {
            SystemClock.sleep(stepSleep)
            val f = i / steps.toFloat()
            val x = x1 + (x2 - x1) * f
            val y = y1 + (y2 - y1) * f
            runOnMainSync {
                val move = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE, x, y, 0)
                root.dispatchTouchEvent(move)
                move.recycle()
            }
        }
        SystemClock.sleep(60)
        runOnMainSync {
            val up = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, x2, y2, 0)
            root.dispatchTouchEvent(up)
            up.recycle()
        }
        SystemClock.sleep(250)
    }

    private fun setText(sel: Sel, value: String) {
        val target = waitFor(sel)
        runOnMainSync {
            val v = target.view
            if (v is EditText) {
                v.requestFocus()
                v.setText(value)
                v.setSelection(v.text.length)
            } else if (v is TextView) {
                v.text = value
            }
        }
        SystemClock.sleep(300)
    }

    private fun pressBack() {
        // Try the topmost window's decor first (handles dialogs and bottom sheets).
        val roots = topRoots()
        val top = roots.firstOrNull()
        if (top != null) {
            val downTime = SystemClock.uptimeMillis()
            runOnMainSync {
                val down = KeyEvent(downTime, downTime, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK, 0)
                top.dispatchKeyEvent(down)
                val up = KeyEvent(downTime, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK, 0)
                top.dispatchKeyEvent(up)
            }
            SystemClock.sleep(500)
            if (topRoots().size == roots.size) {
                // fall back to activity dispatcher
                runOnMainSync { (resumed as? OnBackPressedDispatcherOwner)?.onBackPressedDispatcher?.onBackPressed() }
                SystemClock.sleep(500)
            }
        } else {
            runOnMainSync { (resumed as? OnBackPressedDispatcherOwner)?.onBackPressedDispatcher?.onBackPressed() }
            SystemClock.sleep(500)
        }
    }

    private inline fun <T> runOnMainSyncGet(crossinline block: () -> T): T {
        var result: T? = null
        runOnMainSync { result = block() }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }

    // ------------------------------------------------------------------ misc

    private fun shot(name: String) {
        SystemClock.sleep(350)
        val file = File(outDir, "$name.png")
        val ok = device.takeScreenshot(file)
        log.append("shot $name ok=$ok\n")
    }

    private fun shell(command: String) {
        val out = device.executeShellCommand(command)
        log.append("shell: $command -> ${out.lineSequence().firstOrNull()}\n")
    }

    private fun launchMain(screen: String? = null) {
        val extra = if (screen != null) " --es screen $screen" else ""
        shell("am start -f 0x10008000 -n $pkg/.MainActivity$extra")
        SystemClock.sleep(1400)
        device.wait(Until.hasObject(androidx.test.uiautomator.By.pkg(pkg)), 8000)
        SystemClock.sleep(300)
    }

    private fun launchSettings(screen: String) {
        shell("am start -f 0x10000000 -n $pkg/.SettingsActivity --es settings_screen $screen")
        SystemClock.sleep(1400)
    }

    private fun firstVisible(sel: Sel, name: String): Target {
        val roots = topRoots()
        for (root in roots) {
            val found = ArrayList<View>()
            runOnMainSync { collect(root, sel, found) }
            val view = found.firstOrNull { it.visibleBoundsHeight() > 0 } ?: continue
            val loc = IntArray(2)
            runOnMainSync { view.getLocationInWindow(loc) }
            log.append("firstVisible $name -> ${view.javaClass.simpleName} ${view.width}x${view.height}\n")
            return Target(root, view, loc[0] + view.width / 2f, loc[1] + view.height / 2f)
        }
        error("no visible $name for $sel")
    }

    private fun View.visibleBoundsHeight(): Int = height

    private fun scrollTo(sel: Sel, timeout: Long = 8000): Target {
        val end = SystemClock.uptimeMillis() + timeout
        while (SystemClock.uptimeMillis() < end) {
            val t = locate(sel)
            if (t != null) {
                if (t.y in 250f..(topRoots().firstOrNull()?.height ?: 2400) - 250f) return t
            }
            swipeTop(540f, 1900f, 540f, 800f)
        }
        return waitFor(sel, 1000)
    }

    // ------------------------------------------------------------------ scenarios

    private fun smoke() {
        launchMain()
        shot("smoke_01_videos")
        tap(Sel.Desc("Music"))
        SystemClock.sleep(1200)
        shot("smoke_02_music")
        tap(Sel.Desc("Playlists"))
        SystemClock.sleep(800)
        shot("smoke_03_playlists")
        tap(Sel.Desc("Online"))
        SystemClock.sleep(900)
        shot("smoke_04_online")
    }

    private fun videos() {
        launchMain()
        tap(Sel.Desc("Videos"))
        waitFor(Sel.Id("count"))
        SystemClock.sleep(800)
        shot("videos_01_grid_dark")
        tap(Sel.Id("view_toggle"))
        SystemClock.sleep(500)
        shot("videos_02_list_dark")

        // item three-dot menu -> action sheet
        val menus = firstVisible(Sel.Id("menu"), "video menu")
        dispatchTap(menus)
        SystemClock.sleep(600)
        shot("videos_03_action_sheet")
        pressBack()
        SystemClock.sleep(400)

        // sort sheet
        tap(Sel.Id("sort_button"))
        SystemClock.sleep(600)
        shot("videos_04_sort_sheet")
        tap(Sel.Txt("Name"))
        SystemClock.sleep(700)
        shot("videos_05_sorted_name")
        tap(Sel.Id("sort_button"))
        SystemClock.sleep(500)
        tap(Sel.Txt("Recently added"))
        SystemClock.sleep(600)

        // Folders tab
        tap(Sel.Txt("Folders"))
        SystemClock.sleep(800)
        shot("videos_06_folders")
        tap(Sel.Txt("SamosaTest"))
        SystemClock.sleep(1500)
        shot("videos_07_folder_browser")
        pressBack()
        SystemClock.sleep(800)

        // Recent tab
        tap(Sel.Txt("Recent"))
        SystemClock.sleep(900)
        shot("videos_08_recent")
    }

    private fun folderFlow() {
        launchMain()
        tap(Sel.Desc("Videos"))
        waitFor(Sel.Id("count"))
        SystemClock.sleep(500)
        tap(Sel.Txt("Folders"))
        SystemClock.sleep(900)
        shot("folder_00_folders")
        tap(Sel.Txt("SamosaTest"))
        SystemClock.sleep(250)
        shot("folder_01_250ms")
        SystemClock.sleep(1000)
        shot("folder_02_1250ms")
        SystemClock.sleep(1500)
        shot("folder_03_2750ms")
        val info = runOnMainSyncGet {
            val a = resumed
            val root = a?.window?.decorView
            val loc = IntArray(2)
            root?.getLocationOnScreen(loc)
            val bars = a?.window?.decorView?.rootWindowInsets
            "activity=${a?.javaClass?.simpleName} decor=${root?.width}x${root?.height} loc=(${loc[0]},${loc[1]}) " +
                "statusTop=${bars?.systemWindowInsetTop} fits=${a?.window?.decorView?.fitsSystemWindows}"
        }
        log.append("folder info: $info\n")
        val bounds = runOnMainSyncGet {
            val a = resumed ?: return@runOnMainSyncGet "no activity"
            val sb = StringBuilder()
            fun dump(v: View, depth: Int) {
                if (depth > 12) return
                val loc = IntArray(2)
                v.getLocationOnScreen(loc)
                val idName = if (v.id != View.NO_ID) runCatching { v.resources.getResourceEntryName(v.id) }.getOrDefault("?") else "-"
                val isToolbar = v.javaClass.simpleName.contains("Toolbar")
                sb.append("  ".repeat(depth)).append("${v.javaClass.simpleName}#$idName screen=(${loc[0]},${loc[1]}) size=${v.width}x${v.height} padT=${v.paddingTop} vis=${v.visibility}\n")
                if (v is TextView && v.text.isNotEmpty()) {
                    sb.append("  ".repeat(depth + 1)).append("text='${v.text}' screen=(${loc[0]},${loc[1]}) size=${v.width}x${v.height}\n")
                }
                if (v is ViewGroup) for (i in 0 until v.childCount) dump(v.getChildAt(i), depth + 1)
            }
            dump(a.window.decorView, 0)
            sb.toString()
        }
        log.append(bounds)
        // list items visible?
        val texts = ArrayList<String>()
        runOnMainSync {
            val a = resumed
            fun walk(v: View) {
                if (v is TextView && v.isShown && v.text.isNotBlank()) texts.add(v.text.toString())
                if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
            }
            a?.window?.decorView?.let { walk(it) }
            log.append("folder texts: $texts\n")
        }
        pressBack()
        SystemClock.sleep(1000)
        shot("folder_04_back")
    }

    private fun player() {
        launchMain()
        tap(Sel.Desc("Videos"))
        waitFor(Sel.Id("count"))
        SystemClock.sleep(900)
        tap(Sel.Id("view_toggle"))
        SystemClock.sleep(500)
        tap(Sel.Txt("Beach_Trip_2026.mp4"))
        SystemClock.sleep(2400)
        shot("player_01_video_controls_dark")
        tap(Sel.Desc("More options"))
        SystemClock.sleep(700)
        shot("player_02_overflow_dark")
        swipeTop(540f, 1700f, 540f, 800f)
        SystemClock.sleep(600)
        shot("player_03_overflow_more")
        pressBack()
        SystemClock.sleep(500)
        // tap centre hides/shows controls
        val root = topRoots().firstOrNull() ?: error("no root")
        tapRaw(root, 540f, 1200f)
        SystemClock.sleep(600)
        shot("player_04_controls_toggled")
        tapRaw(root, 540f, 1200f)
        SystemClock.sleep(500)
        tap(Sel.Desc("Back"))
        SystemClock.sleep(1200)
        shot("player_05_after_back")
    }

    private fun music() {
        launchMain()
        tap(Sel.Desc("Music"))
        SystemClock.sleep(1800)
        waitFor(Sel.Id("count"))
        shot("music_01_songs_dark")
        tap(Sel.Txt("Albums"))
        SystemClock.sleep(800)
        shot("music_02_albums_dark")
        tap(Sel.Txt("Artists"))
        SystemClock.sleep(800)
        shot("music_03_artists_dark")
        tap(Sel.Txt("Folders"))
        SystemClock.sleep(800)
        shot("music_04_folders_dark")
        tap(Sel.Txt("Songs"))
        SystemClock.sleep(900)
        // play first song
        val firstTitle = firstVisible(Sel.Id("title"), "song title")
        dispatchTap(firstTitle)
        SystemClock.sleep(2800)
        shot("music_05_player_dark")
        tap(Sel.Desc("Back"))
        SystemClock.sleep(1300)
        shot("music_06_miniplayer_dark")
        tap(Sel.Id("mini_toggle"))
        SystemClock.sleep(700)
        shot("music_07_miniplayer_paused")
        tap(Sel.Id("mini_next"))
        SystemClock.sleep(1100)
        shot("music_08_miniplayer_next")
        tap(Sel.Id("mini_title"))
        SystemClock.sleep(1800)
        shot("music_09_player_again")
        tap(Sel.Desc("Back"))
        SystemClock.sleep(900)
    }

    private fun playlistFlow() {
        launchMain()
        tap(Sel.Desc("Playlists"))
        SystemClock.sleep(900)
        // Remove leftovers from earlier QA runs through the real UI (delete action).
        repeat(3) {
            val row = locate(Sel.Txt("My Favorites")) ?: return@repeat
            dispatchTap(row, 900)
            SystemClock.sleep(700)
            if (!exists(Sel.Txt("Delete playlist"), 1200)) {
                pressBack()
                SystemClock.sleep(500)
                return@repeat
            }
            tap(Sel.Txt("Delete playlist"))
            SystemClock.sleep(700)
            locate(Sel.Txt("Delete"))?.let {
                dispatchTap(it)
                SystemClock.sleep(900)
            }
        }
        SystemClock.sleep(500)
        shot("playlists_01_empty_dark")
        tap(Sel.Txt("Create playlist"))
        SystemClock.sleep(800)
        shot("playlists_02_create_dialog")
        setText(Sel.Cls("EditText"), "My Favorites")
        SystemClock.sleep(400)
        shot("playlists_03_create_dialog_filled")
        tap(Sel.Txt("Create"))
        SystemClock.sleep(1100)
        shot("playlists_04_detail_after_create")
        tap(Sel.Id("detail_back"))
        SystemClock.sleep(700)
        shot("playlists_05_overview_one")
        tap(Sel.Txt("My Favorites"))
        SystemClock.sleep(1000)
        shot("playlists_05b_detail_empty")

        // add a video via Videos tab (grid has no per-item menu; switch to list)
        tap(Sel.Desc("Videos"))
        SystemClock.sleep(1000)
        tap(Sel.Id("view_toggle"))
        SystemClock.sleep(700)
        val menu = firstVisible(Sel.Id("menu"), "video menu")
        dispatchTap(menu)
        SystemClock.sleep(700)
        shot("playlists_06_video_menu")
        tap(Sel.Txt("Add to playlist", contains = true))
        SystemClock.sleep(1000)
        shot("playlists_06b_picker_sheet")
        tap(Sel.Txt("My Favorites"))
        SystemClock.sleep(1000)
        shot("playlists_07_after_add_picker")

        // add a song via Music tab
        tap(Sel.Desc("Music"))
        SystemClock.sleep(1900)
        val songMenu = firstVisible(Sel.Id("menu"), "song menu")
        dispatchTap(songMenu)
        SystemClock.sleep(700)
        tap(Sel.Txt("Add to playlist", contains = true))
        SystemClock.sleep(1000)
        shot("playlists_07b_picker_sheet_music")
        tap(Sel.Txt("My Favorites"))
        SystemClock.sleep(1000)

        tap(Sel.Desc("Playlists"))
        SystemClock.sleep(1000)
        shot("playlists_08_detail_with_items")
        tap(Sel.Id("detail_back"))
        SystemClock.sleep(700)
        shot("playlists_09_overview_with_items")
        tap(Sel.Txt("My Favorites"))
        SystemClock.sleep(1100)
        shot("playlists_10_detail_items")
        // item long press -> item action sheet
        val rowTitle = firstVisible(Sel.Id("title"), "playlist item title")
        dispatchTap(rowTitle, 900)
        SystemClock.sleep(800)
        shot("playlists_11_item_menu")
        pressBack()
        SystemClock.sleep(500)
        shot("playlists_12_detail_after_back")
    }

    private fun online() {
        launchMain()
        tap(Sel.Desc("Online"))
        SystemClock.sleep(1100)
        shot("online_01_dark")
        // invalid link validation
        setText(Sel.Id("stream_input"), "not a link")
        SystemClock.sleep(300)
        tap(Sel.Txt("Play stream"))
        SystemClock.sleep(900)
        shot("online_02_invalid_link")
        // download a tiny public sample
        setText(Sel.Id("stream_input"), "https://download.samplelib.com/mp3/sample-3s.mp3")
        SystemClock.sleep(300)
        shot("online_02b_link_entered")
        tap(Sel.Txt("Download"))
        SystemClock.sleep(3500)
        shot("online_03_download_started")
        SystemClock.sleep(4000)
        shot("online_04_download_later")
        swipeTop(540f, 1800f, 540f, 700f)
        SystemClock.sleep(800)
        shot("online_05_scrolled")
    }

    private fun settings() {
        launchMain()
        tapToolbarOverflow()
        SystemClock.sleep(700)
        shot("settings_00_main_overflow")
        tap(Sel.Txt("Settings"))
        SystemClock.sleep(1300)
        shot("settings_01_main_dark")

        tap(Sel.Txt("Appearance"))
        SystemClock.sleep(800)
        shot("settings_02_appearance")
        tap(Sel.Txt("Theme"))
        SystemClock.sleep(800)
        shot("settings_03_theme_dialog")
        tap(Sel.Txt("Cancel"))
        SystemClock.sleep(500)

        // internal back to the settings list
        tap(Sel.Desc("Back"))
        SystemClock.sleep(800)
        shot("settings_04_back_to_main")

        val sections = listOf(
            "Playback" to "playback",
            "Audio" to "audio",
            "Subtitles" to "subtitles",
            "Storage" to "storage",
            "Privacy" to "privacy",
            "About" to "about"
        )
        for ((label, prefix) in sections) {
            tap(Sel.Txt(label))
            SystemClock.sleep(900)
            shot("settings_05_${prefix}_dark")
            if (label == "Storage") {
                tap(Sel.Txt("Manage scan list"))
                SystemClock.sleep(1600)
                shot("settings_06_scan_list_dark")
                tap(Sel.Desc("Back"))
                SystemClock.sleep(800)
            }
            if (label == "Playback") {
                // toggle auto next off and back on
                val firstSwitch = firstVisible(Sel.Cls("android.widget.Switch"), "switch")
                log.append("switch class=${firstSwitch.view.javaClass.name}\n")
            }
            tap(Sel.Desc("Back"))
            SystemClock.sleep(800)
        }

        // Language dialog
        tap(Sel.Txt("Appearance"))
        SystemClock.sleep(700)
        tap(Sel.Txt("Language"))
        SystemClock.sleep(800)
        shot("settings_07_language_dialog")
        tap(Sel.Txt("Cancel"))
        SystemClock.sleep(500)
    }

    private fun light() {
        launchMain()
        tapToolbarOverflow()
        SystemClock.sleep(700)
        tap(Sel.Txt("Settings"))
        SystemClock.sleep(1300)
        tap(Sel.Txt("Appearance"))
        SystemClock.sleep(800)
        tap(Sel.Txt("Theme"))
        SystemClock.sleep(800)
        tap(Sel.Txt("Light"))
        SystemClock.sleep(1600)
        shot("light_01_settings_after_theme")
        pressBack()
        SystemClock.sleep(800)
        shot("light_02_settings_main")

        launchMain()
        tap(Sel.Desc("Videos"))
        SystemClock.sleep(900)
        shot("light_03_videos_grid")
        tap(Sel.Id("view_toggle"))
        SystemClock.sleep(500)
        shot("light_04_videos_list")
        val menu = firstVisible(Sel.Id("menu"), "video menu")
        dispatchTap(menu)
        SystemClock.sleep(700)
        shot("light_05_action_sheet")
        pressBack()
        SystemClock.sleep(500)
        tap(Sel.Id("sort_button"))
        SystemClock.sleep(700)
        shot("light_06_sort_sheet")
        pressBack()
        SystemClock.sleep(500)
        tap(Sel.Txt("Folders"))
        SystemClock.sleep(900)
        shot("light_07_folders")

        tap(Sel.Desc("Music"))
        SystemClock.sleep(2000)
        shot("light_08_music")
        tap(Sel.Desc("Playlists"))
        SystemClock.sleep(900)
        shot("light_09_playlists")
        tap(Sel.Desc("Online"))
        SystemClock.sleep(1100)
        shot("light_10_online")

        launchSettings(SettingsActivity.SCREEN_PLAYBACK)
        SystemClock.sleep(700)
        shot("light_11_settings_playback")

        // back to dark
        launchSettings(SettingsActivity.SCREEN_APPEARANCE)
        SystemClock.sleep(700)
        tap(Sel.Txt("Theme"))
        SystemClock.sleep(700)
        tap(Sel.Txt("Dark"))
        SystemClock.sleep(1200)
    }
}
