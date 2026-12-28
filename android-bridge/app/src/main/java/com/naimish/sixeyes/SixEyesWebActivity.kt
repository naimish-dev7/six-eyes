package com.naimish.sixeyes

import android.annotation.SuppressLint
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.appcompat.app.AppCompatActivity

/**
 * Full-screen offline WebView hosting the Breathing Six Eyes + laptop-style
 * tracking cursor & flick-to-click HUD (`file:///android_asset/web/index.html`),
 * wired to `window.AndroidBridge` (haptics, OpenUltron launch, Niso bridge, HOME).
 */
class SixEyesWebActivity : AppCompatActivity() {

    private var webView: WebView? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val bg = Color.parseColor("#030712")
        window.statusBarColor = bg
        window.navigationBarColor = bg
        window.decorView.setBackgroundColor(bg)

        val wv = WebView(this).apply {
            setBackgroundColor(bg)
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER

            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                allowFileAccess = true
                useWideViewPort = true
                loadWithOverviewMode = true
                mediaPlaybackRequiresUserGesture = false
                mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                cacheMode = WebSettings.LOAD_NO_CACHE
            }

            webChromeClient = WebChromeClient()
            webViewClient = WebViewClient()
            addJavascriptInterface(
                GestureActionBridge(applicationContext),
                GestureActionBridge.JS_NAME
            )
            loadUrl(ASSET_URL)
        }

        webView = wv
        setContentView(wv)
    }

    override fun onResume() {
        super.onResume()
        webView?.onResume()
    }

    override fun onPause() {
        webView?.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        webView?.apply {
            stopLoading()
            removeJavascriptInterface(GestureActionBridge.JS_NAME)
            destroy()
        }
        webView = null
        super.onDestroy()
    }

    companion object {
        private const val ASSET_URL = "file:///android_asset/web/index.html"
    }
}
