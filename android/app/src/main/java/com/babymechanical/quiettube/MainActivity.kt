package com.babymechanical.quiettube

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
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
        web.webViewClient = client
        web.webChromeClient = chrome

        if (savedInstanceState == null || web.restoreState(savedInstanceState) == null) {
            web.loadUrl(quietTubeLink(intent) ?: HOME)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        leaveFullscreen()
        quietTubeLink(intent)?.let { web.loadUrl(it) }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        web.saveState(outState)
    }

    override fun onPause() {
        super.onPause()
        web.onPause()
    }

    override fun onResume() {
        super.onResume()
        web.onResume()
    }

    override fun onDestroy() {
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

    private val client = object : WebViewClient() {
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
            if (AdFilter.isAd(request.url)) {
                WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
            } else {
                null
            }

        // QuietTube stays here. Everything else (YouTube links, the Save button) opens outside.
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            if (!request.isForMainFrame || isQuietTube(request.url)) return false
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

    private fun quietTubeLink(intent: Intent?): String? =
        intent?.takeIf { it.action == Intent.ACTION_VIEW }?.data?.takeIf(::isQuietTube)?.toString()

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
