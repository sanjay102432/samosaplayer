package com.samosa.player.ui

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.fragment.app.Fragment
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.samosa.player.R
import com.samosa.player.data.Prefs
import com.samosa.player.data.WebStore
import com.samosa.player.databinding.FragmentBrowserBinding
import com.samosa.player.download.DownloadHelper
import com.samosa.player.player.PlayerActivity
import com.samosa.player.util.MediaSniffer
import com.samosa.player.util.SniffedMedia
import org.json.JSONArray

class BrowserFragment : Fragment(R.layout.fragment_browser) {

    companion object {
        private const val HOME_URL = "https://www.google.com"
        private const val BRIDGE_NAME = "SamosaBridge"

        private const val ACTION_PLAY = 0
        private const val ACTION_DOWNLOAD = 1
        private const val ACTION_COPY = 2
    }

    private var _binding: FragmentBrowserBinding? = null
    private val binding get() = _binding!!

    private val sniffer = MediaSniffer()
    private var webView: WebView? = null
    private var incognito = false
    private var mobileUserAgent: String? = null

    private fun homeUrl(): String {
        val custom = Prefs.string(requireContext(), Prefs.KEY_BROWSER_HOME, "").trim()
        if (custom.isEmpty()) return HOME_URL
        return when {
            custom.startsWith("http://") || custom.startsWith("https://") -> custom
            custom.contains(".") && !custom.contains(" ") -> "https://$custom"
            else -> HOME_URL
        }
    }

    private fun configureBrowser(web: WebView) {
        val context = requireContext()
        val uaPref = Prefs.string(context, Prefs.KEY_BROWSER_UA, "")
        val mobile = web.settings.userAgentString
        mobileUserAgent = mobile
        web.settings.userAgentString = when {
            uaPref == "desktop" -> mobile
                .replaceFirst(Regex("\\([^)]*\\)"), "(X11; Linux x86_64)")
                .replace(" Mobile", "")
            uaPref.isNotBlank() -> uaPref
            else -> mobile
        }
        @Suppress("DEPRECATION")
        web.settings.setSaveFormData(!incognito)
        web.settings.cacheMode = if (incognito) android.webkit.WebSettings.LOAD_NO_CACHE
        else android.webkit.WebSettings.LOAD_DEFAULT
        if (incognito) {
            web.clearCache(true)
            web.clearHistory()
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        _binding = FragmentBrowserBinding.bind(view)

        val web = binding.webView
        webView = web
        incognito = Prefs.bool(requireContext(), Prefs.KEY_BROWSER_INCOGNITO, false)
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            loadWithOverviewMode = true
            useWideViewPort = true
            mediaPlaybackRequiresUserGesture = false
            javaScriptCanOpenWindowsAutomatically = false
        }
        configureBrowser(web)
        web.addJavascriptInterface(Bridge(), BRIDGE_NAME)

        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? {
                request?.let {
                    sniffer.offer(it.url?.toString(), it.requestHeaders?.get("Accept"))
                }
                return super.shouldInterceptRequest(view, request)
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                val b = _binding ?: return
                b.progress.visibility = View.VISIBLE
                b.urlBar.setText(url.orEmpty())
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                val b = _binding ?: return
                b.progress.visibility = View.GONE
                if (!url.isNullOrEmpty()) b.urlBar.setText(url)
                if (!incognito && !url.isNullOrEmpty() &&
                    (url.startsWith("http://") || url.startsWith("https://"))
                ) {
                    val ctx = context ?: return
                    runCatching { WebStore.addHistory(ctx, view?.title ?: url, url) }
                }
                scanPage()
                updateDetectedLabel()
            }
        }

        web.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                val b = _binding ?: return
                b.progress.progress = newProgress
                b.progress.visibility = if (newProgress in 1..99) View.VISIBLE else View.GONE
            }
        }

        web.setDownloadListener { url, _, _, mimeType, _ ->
            sniffer.offer(url, mimeType)
            updateDetectedLabel()
            showMediaOptions(url, mimeType, null)
        }

        binding.goButton.setOnClickListener { load(binding.urlBar.text.toString()) }
        binding.detectedButton.setOnClickListener { showDetected() }

        if (savedInstanceState == null) {
            load(homeUrl())
        } else {
            web.restoreState(savedInstanceState)
        }
    }

    private fun load(input: String) {
        val text = input.trim()
        if (text.isEmpty()) return
        val url = when {
            text.startsWith("http://") || text.startsWith("https://") -> text
            text.contains(" ") || !text.contains(".") ->
                "https://www.google.com/search?q=" + Uri.encode(text)
            else -> "https://$text"
        }
        binding.webView.loadUrl(url)
    }

    private fun scanPage() {
        val web = webView ?: return
        val js = """
            (function() {
              var urls = [];
              try {
                document.querySelectorAll('video,audio,source').forEach(function(e) {
                  if (e.src) urls.push(e.src);
                  if (e.currentSrc) urls.push(e.currentSrc);
                });
                document.querySelectorAll('a[href]').forEach(function(a) {
                  var h = a.href || '';
                  if (/\.(m3u8|mpd|mp4|webm|mkv|mp3|m4a|aac)(\?|${'$'})/i.test(h)) urls.push(h);
                });
              } catch (e) {}
              if (window.$BRIDGE_NAME && window.$BRIDGE_NAME.found) {
                window.$BRIDGE_NAME.found(JSON.stringify(urls));
              }
            })();
        """.trimIndent()
        web.evaluateJavascript(js, null)
    }

    private fun updateDetectedLabel() {
        if (_binding == null) return
        binding.detectedButton.text =
            getString(R.string.detected_media, sniffer.snapshot().size)
    }

    private fun showDetected() {
        val items = sniffer.snapshot()
        if (items.isEmpty()) {
            Toast.makeText(requireContext(), R.string.no_media_detected, Toast.LENGTH_SHORT).show()
            return
        }
        val labels = items.map { "${it.kind}   ${it.url.take(90)}" }.toTypedArray()
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.detected_media_title)
            .setItems(labels) { _, which ->
                val item = items[which]
                showMediaOptions(item.url, null, item.kind)
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun showMediaOptions(url: String, mime: String?, kind: String?) {
        val isStream = kind == "HLS" || kind == "DASH" ||
            url.contains(".m3u8", true) || url.contains(".mpd", true)

        val actions = if (isStream) {
            listOf(ACTION_PLAY, ACTION_COPY)
        } else {
            listOf(ACTION_PLAY, ACTION_DOWNLOAD, ACTION_COPY)
        }
        val labels = actions.map {
            when (it) {
                ACTION_PLAY -> getString(R.string.play)
                ACTION_DOWNLOAD -> getString(R.string.download)
                else -> getString(R.string.copy_link)
            }
        }.toTypedArray()

        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.media_found)
            .setItems(labels) { _, which ->
                when (actions[which]) {
                    ACTION_PLAY -> openPlayer(url)
                    ACTION_DOWNLOAD -> download(url, mime)
                    else -> copyLink(url)
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun openPlayer(url: String) {
        startActivity(PlayerActivity.intent(requireContext(), Uri.parse(url), null, true))
    }

    private fun download(url: String, mime: String?) {
        val id = DownloadHelper.enqueue(requireContext(), url, null)
        val message = if (id == -1L) R.string.download_failed else R.string.download_started
        Toast.makeText(requireContext(), message, Toast.LENGTH_SHORT).show()
    }

    private fun copyLink(url: String) {
        val clipboard = requireContext()
            .getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("url", url))
        Toast.makeText(requireContext(), R.string.link_copied, Toast.LENGTH_SHORT).show()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        webView?.saveState(outState)
    }

    override fun onDestroyView() {
        if (incognito) {
            runCatching {
                android.webkit.CookieManager.getInstance().removeAllCookies(null)
                android.webkit.CookieManager.getInstance().flush()
            }
            webView?.clearCache(true)
            webView?.clearHistory()
            webView?.clearFormData()
        }
        webView?.let { web ->
            web.webViewClient = WebViewClient()
            web.webChromeClient = WebChromeClient()
            web.stopLoading()
            web.clearHistory()
            web.removeJavascriptInterface(BRIDGE_NAME)
            web.destroy()
        }
        webView = null
        _binding = null
        super.onDestroyView()
    }

    private inner class Bridge {
        @JavascriptInterface
        fun found(json: String) {
            try {
                val array = JSONArray(json)
                for (i in 0 until array.length()) {
                    sniffer.offer(array.optString(i), null)
                }
            } catch (_: Exception) {
            }
            activity?.runOnUiThread { updateDetectedLabel() }
        }
    }
}
