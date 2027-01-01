package com.babymechanical.quiettube

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.io.ByteArrayInputStream

/** The QuietTube web app in its own window, with ads filtered out. */
class MainActivity : Activity() {
    private lateinit var root: FrameLayout
    private lateinit var page: FrameLayout
    private lateinit var web: WebView
    private var fullscreen: View? = null
    private var fullscreenDone: WebChromeClient.CustomViewCallback? = null
    private var resumed = false
    // Expire the flag if a player frame disappears without a final media event.
    private val playbackExpired = Runnable { setScreenAwake(false) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        web = WebView(this)
        page = FrameLayout(this).apply { addView(web, MATCH_PARENT, MATCH_PARENT) }
        root = FrameLayout(this).apply { addView(page, MATCH_PARENT, MATCH_PARENT) }
        setContentView(root)
        // Keep the page clear of the status bar, navigation bar and keyboard.
        page.setOnApplyWindowInsetsListener { view, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                view.setPadding(i.left, i.top, i.right, i.bottom)
            }
            insets
        }

        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.mediaPlaybackRequiresUserGesture = false
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(
                web,
                assets.open("adblock.js").bufferedReader().use { it.readText() },
                setOf("https://www.youtube.com", "https://www.youtube-nocookie.com"),
            )
        }
        installPlaybackMonitor()
        web.webViewClient = client
        web.webChromeClient = chrome

        if (savedInstanceState == null || web.restoreState(savedInstanceState) == null) {
            if (!openIncomingLink(intent)) web.loadUrl(HOME)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        leaveFullscreen()
        setIntent(intent)
        openIncomingLink(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        web.saveState(outState)
    }

    override fun onPause() {
        resumed = false
        stopKeepingScreenAwake()
        super.onPause()
        web.onPause()
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        web.onResume()
    }

    override fun onDestroy() {
        stopKeepingScreenAwake()
        web.destroy()
        super.onDestroy()
    }

    /** Back leaves full screen, then presses the page's own back button, then leaves the app. */
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (fullscreen != null) {
            leaveFullscreen()
            return
        }
        web.evaluateJavascript(PRESS_BACK) { pressed -> if (pressed != "true") moveTaskToBack(true) }
    }

    private fun installPlaybackMonitor() {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) ||
            !WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)
        ) return

        val origins = setOf("https://www.youtube.com", "https://www.youtube-nocookie.com")
        WebViewCompat.addWebMessageListener(web, "QuietTubePlayback", origins) { _, message, _, isMainFrame, _ ->
            if (!resumed || isMainFrame) return@addWebMessageListener
            when (message.data) {
                "playing" -> {
                    setScreenAwake(true)
                    root.removeCallbacks(playbackExpired)
                    root.postDelayed(playbackExpired, 8_000L)
                }
                "idle" -> stopKeepingScreenAwake()
            }
        }
        WebViewCompat.addDocumentStartJavaScript(
            web,
            assets.open("keep-screen-on.js").bufferedReader().use { it.readText() },
            origins,
        )
    }

    private fun setScreenAwake(awake: Boolean) {
        if (((window.attributes.flags and FLAG_KEEP_SCREEN_ON) != 0) == awake) return
        if (awake) window.addFlags(FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(FLAG_KEEP_SCREEN_ON)
    }

    private fun stopKeepingScreenAwake() {
        root.removeCallbacks(playbackExpired)
        setScreenAwake(false)
    }

    private val client = object : WebViewClient() {
        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            stopKeepingScreenAwake()
        }

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
            if (AdFilter.isAd(request.url)) {
                WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
            } else {
                null
            }

        // QuietTube and playable YouTube links stay here; other links open outside.
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            if (!request.isForMainFrame || isQuietTube(request.url)) return false
            if (isYouTube(request.url)) {
                val link = youtubeLink(request.url)
                if (link != null) view.loadUrl(link) else openInBrowser(request.url)
                return true
            }
            try {
                startActivity(Intent(Intent.ACTION_VIEW, request.url).addCategory(Intent.CATEGORY_BROWSABLE))
            } catch (e: ActivityNotFoundException) {
                // Nothing handles it; the page says so for the Save button.
            }
            return true
        }

        override fun onPageFinished(view: WebView, url: String) = matchPageColour()
    }

    private val chrome = object : WebChromeClient() {
        override fun onShowCustomView(view: View, callback: CustomViewCallback) {
            fullscreen = view
            fullscreenDone = callback
            root.addView(view, MATCH_PARENT, MATCH_PARENT)
            page.visibility = View.INVISIBLE
            showSystemBars(false)
        }

        override fun onHideCustomView() = leaveFullscreen()
    }

    private fun leaveFullscreen() {
        val view = fullscreen ?: return
        fullscreen = null
        root.removeView(view)
        page.visibility = View.VISIBLE
        showSystemBars(true)
        fullscreenDone?.onCustomViewHidden()
        fullscreenDone = null
    }

    private fun showSystemBars(show: Boolean) {
        if (Build.VERSION.SDK_INT < 30) return
        window.insetsController?.apply {
            systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (show) show(WindowInsets.Type.systemBars()) else hide(WindowInsets.Type.systemBars())
        }
    }

    /** Colours the area behind the system bars like the page, light or dark. */
    private fun matchPageColour() {
        web.evaluateJavascript("getComputedStyle(document.body).backgroundColor") { value ->
            val parts = Regex("\\d+").findAll(value).map { it.value.toInt() }.toList()
            if (parts.size < 3) return@evaluateJavascript
            val colour = Color.rgb(parts[0], parts[1], parts[2])
            root.setBackgroundColor(colour)
            if (Build.VERSION.SDK_INT >= 30) {
                val light = Color.luminance(colour) > 0.5f
                val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                    WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                window.insetsController?.setSystemBarsAppearance(if (light) mask else 0, mask)
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        web.postDelayed({ matchPageColour() }, 300)
    }

    private fun isQuietTube(url: Uri) =
        url.scheme == "https" && url.host == "jos-jason.github.io" && url.path.orEmpty().startsWith("/quietube")

    private fun isYouTube(url: Uri): Boolean =
        url.isHierarchical && (url.scheme == "https" || url.scheme == "http") && url.userInfo == null &&
            url.host in setOf("youtube.com", "www.youtube.com", "m.youtube.com", "youtu.be")

    private fun youtubeLink(url: Uri): String? {
        val out = Uri.parse(HOME).buildUpon()
        val parts = url.pathSegments
        val id = when {
            url.host == "youtu.be" -> parts.singleOrNull()
            url.path == "/watch" -> url.getQueryParameter("v")
            parts.size == 2 && parts[0] in setOf("shorts", "live", "embed") -> parts[1]
            else -> null
        }
        if (id != null && id.matches(Regex("[A-Za-z0-9_-]{11}"))) {
            out.appendQueryParameter("v", id)
            val start = listOf("t", "time_continue", "start")
                .firstNotNullOfOrNull { url.getQueryParameter(it)?.takeIf(String::isNotBlank) }
            if (start != null) out.appendQueryParameter("t", start)
            return out.build().toString()
        }
        if (url.host != "youtu.be" && url.path == "/results") {
            val query = url.getQueryParameter("search_query")?.takeIf(String::isNotBlank) ?: return null
            return out.appendQueryParameter("search_query", query).build().toString()
        }
        return null
    }

    private fun openIncomingLink(intent: Intent?): Boolean {
        val url = intent?.takeIf { it.action == Intent.ACTION_VIEW }?.data ?: return false
        if (isQuietTube(url)) {
            web.loadUrl(url.toString())
            return true
        }
        if (!isYouTube(url)) return false
        val mapped = youtubeLink(url)
        if (mapped != null) {
            web.loadUrl(mapped)
            return true
        }
        openInBrowser(url)
        return false
    }

    private fun openInBrowser(url: Uri) {
        val probe = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com/"))
            .addCategory(Intent.CATEGORY_BROWSABLE)
        val browser = probe.resolveActivity(packageManager)?.packageName
        if (browser != null && browser != packageName && browser != "android") {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, url)
                    .addCategory(Intent.CATEGORY_BROWSABLE).setPackage(browser))
                return
            } catch (_: ActivityNotFoundException) {
                // The selected browser is unavailable.
            }
        }
        Toast.makeText(this, "This YouTube link isn’t playable in QuietTube.", Toast.LENGTH_SHORT).show()
    }

    private companion object {
        const val HOME = "https://jos-jason.github.io/quietube/"
        const val PRESS_BACK = """(function () {
          var b = ['player-back-btn', 'playlist-back-btn', 'channel-back-btn']
            .map(function (id) { return document.getElementById(id); })
            .filter(function (e) { return e && e.offsetParent !== null; })[0];
          if (b) b.click();
          return !!b;
        })()"""
    }
}
