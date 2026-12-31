package com.samosa.player

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.samosa.player.data.Prefs
import com.samosa.player.data.WebStore
import com.samosa.player.databinding.ActivityDownloaderBinding
import com.samosa.player.download.DownloadHelper
import com.samosa.player.player.PlayerActivity
import com.samosa.player.util.MediaSniffer
import com.samosa.player.util.ThemeManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

class DownloaderActivity : AppCompatActivity() {

    companion object {
        private const val TAG = "DownloaderActivity"
        private const val HOME_URL = "https://www.google.com"
        private const val BRIDGE_NAME = "SamosaBridge"
        private const val UA_DESKTOP = "desktop"
        private const val KEY_TAB_COUNT = "tab_count"
        private const val KEY_CURRENT_TAB = "current_tab"

        fun intent(context: Context): Intent = Intent(context, DownloaderActivity::class.java)
    }

    private fun desktopUserAgent(mobile: String): String =
        mobile.replaceFirst(Regex("\\([^)]*\\)"), "(X11; Linux x86_64)")
            .replace(" Mobile", "")

    private lateinit var binding: ActivityDownloaderBinding
    private val sniffer = MediaSniffer()
    private val tabs = mutableListOf<WebView>()
    private var webView: WebView? = null
    private var mobileUserAgent: String? = null
    private var desktopSite = false
    private var incognito = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.apply(this)
        super.onCreate(savedInstanceState)
        binding = ActivityDownloaderBinding.inflate(layoutInflater)
        setContentView(binding.root)

        incognito = Prefs.bool(this, Prefs.KEY_BROWSER_INCOGNITO, false)
        desktopSite = Prefs.string(this, Prefs.KEY_BROWSER_UA, "") == UA_DESKTOP

        val initialTab = binding.webView
        tabs.add(initialTab)
        webView = initialTab
        configureWebView(initialTab)

        binding.back.setOnClickListener { finish() }
        binding.help.setOnClickListener { showHelp() }
        binding.howToDownload.setOnClickListener { showHelp() }
        binding.settings.setOnClickListener { startActivity(SettingsActivity.intent(this)) }
        binding.webBack.setOnClickListener { webView?.let { if (it.canGoBack()) it.goBack() } }
        binding.webForward.setOnClickListener { webView?.let { if (it.canGoForward()) it.goForward() } }
        binding.navBack.setOnClickListener { webView?.let { if (it.canGoBack()) it.goBack() } }
        binding.navForward.setOnClickListener { webView?.let { if (it.canGoForward()) it.goForward() } }
        binding.navHome.setOnClickListener { load(homeUrl()) }
        binding.navDownloads.setOnClickListener { showDetected() }
        binding.navTabs.setOnClickListener { showTabs() }
        binding.overflow.setOnClickListener { showOverflow() }

        binding.urlBar.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO) {
                load(binding.urlBar.text.toString())
                true
            } else {
                false
            }
        }

        binding.siteVimeo.setOnClickListener { load("https://vimeo.com") }
        binding.siteDailymotion.setOnClickListener { load("https://www.dailymotion.com") }
        binding.siteX.setOnClickListener { load("https://x.com") }
        binding.siteFc2.setOnClickListener { load("https://fc2.com") }

        if (savedInstanceState == null) {
            load(homeUrl())
        } else {
            restoreTabs(savedInstanceState)
        }
        updateNav()
    }

    private fun homeUrl(): String {
        val custom = Prefs.string(this, Prefs.KEY_BROWSER_HOME, "").trim()
        if (custom.isEmpty()) return HOME_URL
        return when {
            custom.startsWith("http://") || custom.startsWith("https://") -> custom
            custom.contains(".") && !custom.contains(" ") -> "https://$custom"
            else -> HOME_URL
        }
    }

    private fun configuredUserAgent(mobile: String): String {
        val pref = Prefs.string(this, Prefs.KEY_BROWSER_UA, "")
        return when {
            desktopSite || pref == UA_DESKTOP -> desktopUserAgent(mobile)
            pref.isNotBlank() -> pref
            else -> mobile
        }
    }

    @Suppress("DEPRECATION")
    private fun applyPrivacySettings(web: WebView) {
        web.settings.setSaveFormData(!incognito)
        web.settings.cacheMode =
            if (incognito) WebSettings.LOAD_NO_CACHE else WebSettings.LOAD_DEFAULT
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView(web: WebView) {
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            loadWithOverviewMode = true
            useWideViewPort = true
            mediaPlaybackRequiresUserGesture = false
            javaScriptCanOpenWindowsAutomatically = false
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
        }
        if (mobileUserAgent == null) mobileUserAgent = web.settings.userAgentString
        web.settings.userAgentString = configuredUserAgent(mobileUserAgent.orEmpty())
        applyPrivacySettings(web)
        web.addJavascriptInterface(Bridge(), BRIDGE_NAME)

        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? {
                request?.let { sniffer.offer(it.url.toString(), it.requestHeaders["Accept"]) }
                return super.shouldInterceptRequest(view, request)
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                if (view === webView) {
                    if (!url.isNullOrEmpty()) binding.urlBar.setText(url)
                    updateNav()
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                if (!url.isNullOrEmpty() && !url.startsWith("about:")) {
                    binding.urlBar.setText(url)
                }
                if (!incognito && !url.isNullOrEmpty() &&
                    (url.startsWith("http://") || url.startsWith("https://"))
                ) {
                    val title = view?.title ?: url
                    runCatching { WebStore.addHistory(this@DownloaderActivity, title, url) }
                }
                scanPage(web)
                updateNav()
            }
        }

        web.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                if (view === webView) {
                    binding.progress.progress = newProgress
                    binding.progress.visibility =
                        if (newProgress in 1..99) View.VISIBLE else View.GONE
                }
            }
        }

        web.setDownloadListener { url, _, _, mimeType, _ ->
            sniffer.offer(url, mimeType)
            showMediaOptions(url, mimeType, null)
        }
    }

    private fun createTab(): WebView {
        val web = WebView(this)
        binding.webContainer.addView(
            web,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        tabs.add(web)
        configureWebView(web)
        return web
    }

    private fun selectTab(index: Int) {
        if (index !in tabs.indices) return
        tabs.forEachIndexed { tabIndex, tab ->
            tab.visibility = if (tabIndex == index) View.VISIBLE else View.GONE
        }
        webView = tabs[index]
        webView?.url?.let(binding.urlBar::setText)
        updateNav()
    }

    private fun openNewTab() {
        val web = createTab()
        selectTab(tabs.lastIndex)
        web.loadUrl(homeUrl())
    }

    private fun restoreTabs(state: Bundle) {
        val count = state.getInt(KEY_TAB_COUNT, 0).coerceAtLeast(1)
        for (index in 0 until count) {
            val web = if (index == 0) tabs.first() else createTab()
            val saved = state.getBundle("tab_state_$index")
            if (saved == null || web.restoreState(saved) == null) {
                state.getString("tab_url_$index")?.let(web::loadUrl)
            }
        }
        selectTab(state.getInt(KEY_CURRENT_TAB, 0).coerceIn(tabs.indices))
    }

    private fun load(input: String) {
        val text = input.trim()
        if (text.isEmpty()) return
        val url = when {
            text.startsWith("http://") || text.startsWith("https://") -> text
            text.contains(" ") || !text.contains(".") ->
                getString(R.string.search_engine) + Uri.encode(text)
            else -> "https://$text"
        }
        webView?.loadUrl(url)
        binding.urlBar.clearFocus()
    }

    private fun updateNav() {
        val web = webView ?: return
        binding.webBack.alpha = if (web.canGoBack()) 1f else 0.35f
        binding.webForward.alpha = if (web.canGoForward()) 1f else 0.35f
        binding.navBack.alpha = binding.webBack.alpha
        binding.navForward.alpha = binding.webForward.alpha
    }

    private fun scanPage(web: WebView) {
        val js = """
            (function() {
              var media = [];
              try {
                document.querySelectorAll('video,audio,source').forEach(function(e) {
                  var mime = e.getAttribute('type') || '';
                  [e.currentSrc, e.src, e.getAttribute('src')].forEach(function(url) {
                    if (url) media.push({url: url, mime: mime});
                  });
                });
                document.querySelectorAll('a[href]').forEach(function(a) {
                  var h = a.href || '';
                  if (/\.(m3u8|mpd|mp4|webm|mkv|mp3|m4a|aac)(\?|${'$'})/i.test(h)) {
                    media.push({url: h, mime: ''});
                  }
                });
              } catch (e) {}
              if (window.$BRIDGE_NAME && window.$BRIDGE_NAME.found) {
                window.$BRIDGE_NAME.found(JSON.stringify(media));
              }
            })();
        """.trimIndent()
        web.evaluateJavascript(js, null)
    }

    private fun showDetected() {
        val items = sniffer.snapshot()
        if (items.isEmpty()) {
            Toast.makeText(this, R.string.no_media_detected, Toast.LENGTH_SHORT).show()
            return
        }
        val labels = items.map { "${it.kind}   ${it.url.take(90)}" }.toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.detected_media_title)
            .setItems(labels) { _, which ->
                val item = items[which]
                showMediaOptions(item.url, item.mimeType, item.kind)
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun showMediaOptions(url: String, mime: String?, kind: String?) {
        val isStream = kind == "HLS" || kind == "DASH" ||
            url.contains(".m3u8", true) || url.contains(".mpd", true)
        val actions = if (isStream) {
            listOf(0, 2)
        } else {
            listOf(0, 1, 2)
        }
        val labels = actions.map {
            when (it) {
                0 -> getString(R.string.play)
                1 -> getString(R.string.download)
                else -> getString(R.string.copy_link)
            }
        }.toTypedArray()

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.media_found)
            .setItems(labels) { _, which ->
                when (actions[which]) {
                    0 -> startActivity(PlayerActivity.intent(this, Uri.parse(url), null, true))
                    1 -> {
                        try {
                            DownloadHelper.enqueue(this, url, null, mime)
                            Toast.makeText(this, R.string.download_started, Toast.LENGTH_SHORT).show()
                        } catch (error: Exception) {
                            Log.e(TAG, "Could not enqueue direct media URL", error)
                            Toast.makeText(this, R.string.download_failed, Toast.LENGTH_SHORT).show()
                        }
                    }
                    else -> copyToClipboard(url)
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun copyToClipboard(text: String) {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("url", text))
        Toast.makeText(this, R.string.link_copied, Toast.LENGTH_SHORT).show()
    }

    private fun showHelp() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.how_to_download)
            .setMessage(R.string.downloader_help)
            .setPositiveButton(R.string.ok, null)
            .show()
    }

    private fun showTabs() {
        val labels = tabs.mapIndexed { index, tab ->
            val marker = if (index == tabs.indexOf(webView)) "● " else ""
            marker + (tab.title ?: tab.url ?: getString(R.string.new_tab))
        } + getString(R.string.new_tab)
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.tabs)
            .setItems(labels.toTypedArray()) { _, which ->
                if (which == tabs.size) openNewTab() else selectTab(which)
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun showOverflow() {
        val popup = PopupMenu(this, binding.overflow)
        popup.menu.add(0, 1, 0, R.string.new_tab)
        popup.menu.add(0, 2, 1, R.string.tabs)
        popup.menu.add(0, 3, 2, R.string.history)
        popup.menu.add(0, 4, 3, R.string.bookmarks)
        popup.menu.add(0, 5, 4, R.string.find_in_page)
        popup.menu.add(0, 6, 5, R.string.desktop_site)
        popup.menu.add(0, 7, 6, R.string.open_in_browser)
        popup.menu.add(0, 8, 7, R.string.downloads)
        popup.menu.add(0, 9, 8, if (incognito) "● ${getString(R.string.incognito)}" else getString(R.string.incognito))
        popup.menu.add(0, 10, 9, R.string.browser_homepage)
        popup.menu.add(0, 11, 10, R.string.browser_user_agent)
        popup.menu.add(0, 12, 11, R.string.iptv_manager)
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> {
                    openNewTab()
                    true
                }
                2 -> {
                    showTabs()
                    true
                }
                3 -> {
                    showHistory()
                    true
                }
                4 -> {
                    showBookmarks()
                    true
                }
                5 -> {
                    webView?.showFindDialog(null, true)
                    true
                }
                6 -> {
                    setDesktopSite(!desktopSite)
                    true
                }
                7 -> {
                    val url = webView?.url ?: return@setOnMenuItemClickListener false
                    runCatching {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    }.onFailure {
                        Toast.makeText(this, R.string.no_app, Toast.LENGTH_SHORT).show()
                    }
                    true
                }
                8 -> {
                    startActivity(HostActivity.intent(this, HostActivity.TYPE_DOWNLOADS))
                    true
                }
                9 -> {
                    toggleIncognito()
                    true
                }
                10 -> {
                    showHomepageDialog()
                    true
                }
                11 -> {
                    showUserAgentDialog()
                    true
                }
                12 -> {
                    showIptvManager()
                    true
                }
                else -> false
            }
        }
        popup.show()
    }

    // ------------------------------------------------------------------ incognito / UA / homepage

    private fun setDesktopSite(enabled: Boolean) {
        desktopSite = enabled
        val pref = Prefs.string(this, Prefs.KEY_BROWSER_UA, "")
        // A custom UA string overrides the desktop toggle; only rewrite the pref when not custom.
        if (pref == UA_DESKTOP || pref.isBlank()) {
            Prefs.edit(this).putString(Prefs.KEY_BROWSER_UA, if (enabled) UA_DESKTOP else "").apply()
        }
        val mobile = mobileUserAgent.orEmpty()
        tabs.forEach { web ->
            web.settings.userAgentString = configuredUserAgent(mobile)
            web.reload()
        }
    }

    private fun toggleIncognito() {
        incognito = !incognito
        Prefs.edit(this).putBoolean(Prefs.KEY_BROWSER_INCOGNITO, incognito).apply()
        if (incognito) {
            tabs.forEach { web ->
                applyPrivacySettings(web)
                web.clearHistory()
                web.clearFormData()
                web.clearCache(true)
            }
        } else {
            tabs.forEach { web -> applyPrivacySettings(web) }
            clearIncognitoData()
        }
        Toast.makeText(
            this,
            if (incognito) R.string.incognito_on else R.string.incognito_off,
            Toast.LENGTH_LONG
        ).show()
    }

    private fun clearIncognitoData() {
        runCatching {
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
        }
        tabs.forEach { web ->
            web.clearHistory()
            web.clearFormData()
            web.clearCache(true)
        }
    }

    private fun editText(hint: String, value: String, inputType: Int = InputType.TYPE_CLASS_TEXT): EditText =
        EditText(this).apply {
            this.hint = hint
            setText(value)
            this.inputType = inputType
            setSelection(text.length)
            setSingleLine(true)
        }

    private fun showHomepageDialog() {
        val current = Prefs.string(this, Prefs.KEY_BROWSER_HOME, "")
        val input = editText(getString(R.string.browser_homepage_hint), current, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), 0)
            addView(input)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.browser_homepage)
            .setView(container)
            .setPositiveButton(R.string.save) { _, _ ->
                Prefs.edit(this).putString(Prefs.KEY_BROWSER_HOME, input.text.toString().trim()).apply()
                Toast.makeText(this, R.string.browser_homepage_set, Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton(R.string.reset) { _, _ ->
                Prefs.edit(this).remove(Prefs.KEY_BROWSER_HOME).apply()
                Toast.makeText(this, R.string.browser_homepage_set, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showUserAgentDialog() {
        val current = Prefs.string(this, Prefs.KEY_BROWSER_UA, "")
        val options = arrayOf(
            getString(R.string.auto),
            getString(R.string.desktop_site),
            getString(R.string.browser_custom_ua)
        )
        val checked = when {
            current == UA_DESKTOP -> 1
            current.isNotBlank() -> 2
            else -> 0
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.browser_user_agent)
            .setSingleChoiceItems(options, checked) { dialog, which ->
                when (which) {
                    0 -> {
                        Prefs.edit(this).putString(Prefs.KEY_BROWSER_UA, "").apply()
                        desktopSite = false
                        applyUserAgentToTabs()
                    }
                    1 -> {
                        Prefs.edit(this).putString(Prefs.KEY_BROWSER_UA, UA_DESKTOP).apply()
                        desktopSite = true
                        applyUserAgentToTabs()
                    }
                    2 -> {
                        dialog.dismiss()
                        showCustomUaDialog(current.takeIf { it != UA_DESKTOP }.orEmpty())
                        return@setSingleChoiceItems
                    }
                }
                dialog.dismiss()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showCustomUaDialog(current: String) {
        val input = editText(getString(R.string.browser_user_agent), current)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), 0)
            addView(input)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.browser_custom_ua)
            .setView(container)
            .setPositiveButton(R.string.save) { _, _ ->
                val value = input.text.toString().trim()
                Prefs.edit(this).putString(Prefs.KEY_BROWSER_UA, value).apply()
                desktopSite = false
                applyUserAgentToTabs()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun applyUserAgentToTabs() {
        val mobile = mobileUserAgent.orEmpty()
        tabs.forEach { web ->
            web.settings.userAgentString = configuredUserAgent(mobile)
            web.reload()
        }
    }

    // ------------------------------------------------------------------ history

    private fun showHistory() {
        val entries = WebStore.history(this)
        if (entries.isEmpty()) {
            if (incognito) {
                Toast.makeText(this, R.string.history_not_saved_incognito, Toast.LENGTH_LONG).show()
            } else {
                Toast.makeText(this, R.string.history_empty, Toast.LENGTH_SHORT).show()
            }
            return
        }
        val labels = entries.map { "${it.title}\n${it.url.take(80)}" }.toTypedArray()
        val builder = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.history)
            .setItems(labels) { _, which -> load(entries[which].url) }
            .setNegativeButton(R.string.close, null)
        if (!incognito) {
            builder.setPositiveButton(R.string.clear_history) { _, _ ->
                WebStore.clearHistory(this)
                Toast.makeText(this, R.string.history_cleared, Toast.LENGTH_SHORT).show()
            }
        }
        builder.show()
    }

    // ------------------------------------------------------------------ bookmarks

    private fun showBookmarks() {
        val saved = WebStore.bookmarks(this)
        val labels = ArrayList<String>()
        labels.add("+ " + getString(R.string.add_bookmark))
        labels.addAll(saved.map { "${it.title}\n${it.url.take(80)}" })
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.bookmarks)
            .setItems(labels.toTypedArray()) { _, which ->
                if (which == 0) {
                    showAddBookmarkDialog()
                } else {
                    showBookmarkActions(which - 1)
                }
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun showAddBookmarkDialog() {
        val web = webView
        val url = web?.url ?: return
        if (!url.startsWith("http://") && !url.startsWith("https://")) return
        val defaultTitle = web.title?.takeIf { it.isNotBlank() } ?: url
        val titleInput = editText(getString(R.string.bookmark_title), defaultTitle)
        val urlInput = editText(getString(R.string.bookmark_url), url, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), 0)
            addView(titleInput)
            addView(urlInput)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.add_bookmark)
            .setView(container)
            .setPositiveButton(R.string.save) { _, _ ->
                val added = WebStore.addBookmark(this, titleInput.text.toString().trim(), urlInput.text.toString().trim())
                Toast.makeText(
                    this,
                    if (added) R.string.bookmark_added else R.string.bookmark_updated,
                    Toast.LENGTH_SHORT
                ).show()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showBookmarkActions(index: Int) {
        val saved = WebStore.bookmarks(this)
        val bookmark = saved.getOrNull(index) ?: return
        val options = arrayOf(
            getString(R.string.open),
            getString(R.string.bookmark_edit),
            getString(R.string.delete)
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(bookmark.title)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> load(bookmark.url)
                    1 -> showEditBookmarkDialog(index, bookmark)
                    else -> {
                        WebStore.deleteBookmark(this, index)
                        Toast.makeText(this, R.string.bookmark_deleted, Toast.LENGTH_SHORT).show()
                        showBookmarks()
                    }
                }
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun showEditBookmarkDialog(index: Int, bookmark: WebStore.Bookmark) {
        val titleInput = editText(getString(R.string.bookmark_title), bookmark.title)
        val urlInput = editText(getString(R.string.bookmark_url), bookmark.url, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), 0)
            addView(titleInput)
            addView(urlInput)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.bookmark_edit)
            .setView(container)
            .setPositiveButton(R.string.save) { _, _ ->
                WebStore.updateBookmark(
                    this,
                    index,
                    titleInput.text.toString().trim(),
                    urlInput.text.toString().trim()
                )
                Toast.makeText(this, R.string.bookmark_updated, Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton(R.string.delete) { _, _ ->
                WebStore.deleteBookmark(this, index)
                Toast.makeText(this, R.string.bookmark_deleted, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    // ------------------------------------------------------------------ IPTV playlists

    private fun showIptvManager() {
        val playlists = WebStore.playlists(this)
        if (playlists.isEmpty()) {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.iptv_manager)
                .setMessage(R.string.iptv_no_playlists)
                .setPositiveButton(R.string.iptv_add_playlist) { _, _ -> showAddIptvDialog() }
                .setNegativeButton(R.string.close, null)
                .show()
            return
        }
        val labels = playlists.map {
            "${it.name}\n${getString(R.string.iptv_channel_count, it.channels.size)}"
        } + "+ ${getString(R.string.iptv_add_playlist)}"
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.iptv_manager)
            .setItems(labels.toTypedArray()) { _, which ->
                if (which == playlists.size) showAddIptvDialog()
                else showIptvPlaylist(playlists[which])
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun showIptvPlaylist(playlist: WebStore.IptvPlaylist) {
        if (playlist.channels.isEmpty()) {
            Toast.makeText(this, R.string.iptv_empty, Toast.LENGTH_SHORT).show()
            return
        }
        val labels = playlist.channels.map { ch ->
            if (ch.group.isNotBlank()) "[${ch.group}] ${ch.name}" else ch.name
        }.toTypedArray()
        val builder = MaterialAlertDialogBuilder(this)
            .setTitle(playlist.name)
            .setItems(labels) { _, which -> showIptvChannel(playlist.channels[which]) }
            .setPositiveButton(R.string.iptv_refresh) { _, _ -> refreshPlaylist(playlist) }
            .setNeutralButton(R.string.iptv_remove_playlist) { _, _ -> confirmRemovePlaylist(playlist) }
            .setNegativeButton(R.string.close, null)
        builder.show()
    }

    private fun showIptvChannel(channel: WebStore.IptvChannel) {
        val options = arrayOf(
            getString(R.string.iptv_stream_play),
            getString(R.string.iptv_stream_copy)
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(channel.name)
            .setItems(options) { _, which ->
                if (which == 0) {
                    startActivity(PlayerActivity.intent(this, Uri.parse(channel.url), channel.name, true))
                } else {
                    copyToClipboard(channel.url)
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showAddIptvDialog() {
        val nameInput = editText(getString(R.string.iptv_playlist_name), "")
        val urlInput = editText(
            getString(R.string.iptv_playlist_url),
            "",
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        )
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), 0)
            addView(nameInput)
            addView(urlInput)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.iptv_add_playlist)
            .setView(container)
            .setPositiveButton(R.string.add) { _, _ ->
                val name = nameInput.text.toString().trim()
                val url = urlInput.text.toString().trim()
                if (name.isEmpty() || url.isEmpty()) {
                    Toast.makeText(this, R.string.iptv_name_required, Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                loadPlaylist(name, url)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun refreshPlaylist(playlist: WebStore.IptvPlaylist) {
        if (playlist.source.isBlank()) {
            Toast.makeText(this, R.string.iptv_invalid, Toast.LENGTH_SHORT).show()
            return
        }
        loadPlaylist(playlist.name, playlist.source)
    }

    private fun confirmRemovePlaylist(playlist: WebStore.IptvPlaylist) {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.iptv_remove_playlist)
            .setMessage(R.string.iptv_remove_confirm)
            .setPositiveButton(R.string.delete) { _, _ ->
                val remaining = WebStore.playlists(this).filterNot {
                    it.source == playlist.source && it.name == playlist.name
                }
                WebStore.savePlaylists(this, remaining)
                showIptvManager()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun loadPlaylist(name: String, url: String) {
        Toast.makeText(this, R.string.iptv_loading, Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val channels = withContext(Dispatchers.IO) {
                runCatching {
                    val text = if (url.startsWith("/") || url.startsWith("file://")) {
                        File(url.removePrefix("file://")).readText()
                    } else {
                        fetchText(url)
                    }
                    WebStore.parseM3u(text)
                }.getOrNull()
            }
            if (isFinishing || isDestroyed) return@launch
            if (channels.isNullOrEmpty()) {
                Toast.makeText(this@DownloaderActivity, R.string.iptv_invalid, Toast.LENGTH_LONG).show()
                return@launch
            }
            WebStore.upsertPlaylist(
                this@DownloaderActivity,
                WebStore.IptvPlaylist(name = name, source = url, channels = channels)
            )
            Toast.makeText(
                this@DownloaderActivity,
                getString(R.string.iptv_added, channels.size),
                Toast.LENGTH_SHORT
            ).show()
            showIptvManager()
        }
    }

    private fun fetchText(url: String): String {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 25_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "VLC/3.0.20 LibVLC/3.0.20")
            setRequestProperty("Accept", "*/*")
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw java.io.IOException("HTTP $code")
            return connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_TAB_COUNT, tabs.size)
        outState.putInt(KEY_CURRENT_TAB, tabs.indexOf(webView).coerceAtLeast(0))
        tabs.forEachIndexed { index, web ->
            val state = Bundle()
            web.saveState(state)
            outState.putBundle("tab_state_$index", state)
            outState.putString("tab_url_$index", web.url)
        }
    }

    override fun onDestroy() {
        if (incognito) clearIncognitoData()
        tabs.forEach { web ->
            web.webViewClient = WebViewClient()
            web.webChromeClient = WebChromeClient()
            web.stopLoading()
            web.clearHistory()
            web.removeJavascriptInterface(BRIDGE_NAME)
            web.destroy()
        }
        tabs.clear()
        webView = null
        super.onDestroy()
    }

    private inner class Bridge {
        @JavascriptInterface
        fun found(json: String) {
            try {
                val array = JSONArray(json)
                for (i in 0 until array.length()) {
                    val item = array.opt(i)
                    if (item is JSONObject) {
                        sniffer.offer(item.optString("url"), item.optString("mime"))
                    } else {
                        sniffer.offer(array.optString(i), null)
                    }
                }
            } catch (error: Exception) {
                Log.w(TAG, "Could not parse detected media from the current page", error)
            }
        }
    }
}
