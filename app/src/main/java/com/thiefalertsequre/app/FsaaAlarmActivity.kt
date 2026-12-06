package com.thiefalertsequre.app

import android.app.Activity
import android.app.KeyguardManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient

/**
 * Dedicated, read-only alarm presentation. It never replaces Android Keyguard,
 * collects credentials, or keeps the display awake. The display may sleep
 * normally; when the user wakes it, this Activity remains the lock-screen UI.
 */
class FsaaAlarmActivity : Activity() {
    private var keyguardObserved = false
    private var authHandoffStarted = false
    private var dashboardWebView: WebView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!isAlarmActive()) {
            finish()
            return
        }
        applyLockScreenPresentation()
        val webView = WebView(this).apply {
            settings.javaScriptEnabled = false
            settings.domStorageEnabled = false
            settings.databaseEnabled = false
            settings.allowFileAccess = true
            settings.allowContentAccess = false
            settings.allowFileAccessFromFileURLs = false
            settings.allowUniversalAccessFromFileURLs = false
            settings.setSupportZoom(false)
            settings.builtInZoomControls = false
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean = true
            }
        }
        dashboardWebView = webView
        setContentView(webView)
        val html = assets.open("fsaa_alarm_dashboard.html").bufferedReader(Charsets.UTF_8).use { it.readText() }
        webView.loadDataWithBaseURL(
            "file:///android_asset/",
            html,
            "text/html",
            "UTF-8",
            null
        )
        keyguardObserved = getSystemService(KeyguardManager::class.java).isKeyguardLocked
        LocalTamperHistory.record(
            this,
            "fsaa_presentation_shown",
            "Dedicated local FSAA alarm presentation opened; JavaScript and external navigation are disabled"
        )
    }

    override fun onResume() {
        super.onResume()
        if (!isAlarmActive()) {
            finish()
            return
        }
        applyLockScreenPresentation()
        if (getSystemService(KeyguardManager::class.java).isKeyguardLocked) {
            keyguardObserved = true
        }
    }

    private fun applyLockScreenPresentation() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
        // Pass touch input through to Android Keyguard so its swipe, under-display
        // fingerprint, and PIN/pattern/password UI remain usable. The FSAA surface
        // itself has no tap, double-tap, swipe-to-dismiss, or credential handler.
        window.addFlags(
            WindowManager.LayoutParams.FLAG_FULLSCREEN or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        )
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            )
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus || authHandoffStarted || !isAlarmActive()) return
        applyLockScreenPresentation()
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (keyguard.isKeyguardLocked) {
            keyguardObserved = true
            return
        }
        // Once Android has successfully unlocked the device, hand control to
        // the existing MainActivity owner-authentication flow. The dashboard
        // itself has no dismiss gesture, tap target, or credential input.
        if (keyguardObserved) {
            authHandoffStarted = true
            startActivity(
                Intent(this, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
            )
        }
    }

    private fun isAlarmActive(): Boolean =
        ProtectionStore(this).read().mode == ProtectionMode.ALARM_TRIGGERED

    @Deprecated("Back cannot dismiss an active anti-theft alarm presentation")
    override fun onBackPressed() {
        if (!isAlarmActive()) super.onBackPressed()
    }

    override fun onDestroy() {
        dashboardWebView?.apply {
            stopLoading()
            webViewClient = WebViewClient()
            loadUrl("about:blank")
            destroy()
        }
        dashboardWebView = null
        super.onDestroy()
    }
}
