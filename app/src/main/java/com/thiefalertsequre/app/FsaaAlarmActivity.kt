package com.thiefalertsequre.app

import android.app.Activity
import android.app.KeyguardManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient

/**
 * Dedicated, read-only alarm presentation. It never replaces Android Keyguard,
 * collects credentials, wakes the display, or keeps it awake. The display
 * remains off after lock; when the owner wakes it, this Activity is the UI.
 */
class FsaaAlarmActivity : Activity() {
    private var keyguardObserved = false
    private var authHandoffStarted = false
    private var dashboardWebView: WebView? = null
    private var keyguardDismissInFlight = false

    private val authGestureDetector by lazy {
        GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent?): Boolean {
                requestSystemAuthentication()
                return true
            }

            override fun onFling(
                e1: MotionEvent?,
                e2: MotionEvent?,
                velocityX: Float,
                velocityY: Float
            ): Boolean {
                if (e1 != null && e2 != null &&
                    e1.y - e2.y >= 72f * resources.displayMetrics.density &&
                    kotlin.math.abs(velocityY) >= 350f
                ) {
                    requestSystemAuthentication()
                    return true
                }
                return false
            }
        })
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        authGestureDetector.onTouchEvent(event)
        return super.dispatchTouchEvent(event)
    }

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
            settings.blockNetworkLoads = true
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
        webView.setBackgroundColor(android.graphics.Color.BLACK)
        webView.setOnLongClickListener { true }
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
            setTurnScreenOn(false)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
            )
        }
        // Keep the presentation visible and touch-aware only for explicit
        // system-auth gestures. No touch can dismiss the alarm or close this Activity.
        window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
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
        if (keyguardObserved) handoffToOwnerAuthentication()
    }

    private fun requestSystemAuthentication() {
        if (keyguardDismissInFlight || authHandoffStarted || !isAlarmActive()) return
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (!keyguard.isKeyguardLocked) {
            handoffToOwnerAuthentication()
            return
        }
        keyguardDismissInFlight = true
        keyguard.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() {
                keyguardDismissInFlight = false
                handoffToOwnerAuthentication()
            }

            override fun onDismissCancelled() {
                keyguardDismissInFlight = false
                LocalTamperHistory.record(this@FsaaAlarmActivity, "fsaa_system_auth_cancelled", "Owner cancelled Android Keyguard authentication; alarm presentation remains active")
            }

            override fun onDismissError() {
                keyguardDismissInFlight = false
                LocalTamperHistory.record(this@FsaaAlarmActivity, "fsaa_system_auth_error", "Android could not present or complete Keyguard authentication; alarm remains active")
            }
        })
    }

    private fun handoffToOwnerAuthentication() {
        if (authHandoffStarted || !isAlarmActive()) return
        authHandoffStarted = true
        startActivity(
            Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
        )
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
