package com.thiefalertsequre.app

import android.app.Activity
import android.app.KeyguardManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient

/**
 * Persistent, read-only alarm dashboard shown above Android Keyguard.
 * It never collects credentials or replaces the system authentication UI.
 */
class FsaaAlarmActivity : Activity() {
    private var keyguardObserved = false
    private var authHandoffStarted = false
    private var dashboardWebView: WebView? = null
    private var keyguardDismissInFlight = false
    private val presentationHandler = Handler(Looper.getMainLooper())
    private var countdownLabel: TextView? = null
    private var blackoutView: View? = null
    private var presentationDeadlineElapsedMs = 0L
    private val presentationCountdown = object : Runnable {
        override fun run() {
            if (!isAlarmActive() || !AlarmPresentationSettings.isFsaaEnabled(this@FsaaAlarmActivity)) {
                finish()
                return
            }
            val remaining = (presentationDeadlineElapsedMs - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
            if (remaining == 0L) {
                countdownLabel?.visibility = View.GONE
                blackoutView?.visibility = View.VISIBLE
                LocalTamperHistory.record(
                    this@FsaaAlarmActivity, "fsaa_presentation_blackout",
                    "Visible ten-second FSAA presentation interval elapsed; black screen is now shown"
                )
                return
            }
            val seconds = (remaining + 999L) / 1_000L
            countdownLabel?.text = "ALARM IN $seconds"
            presentationHandler.postDelayed(this, 100L)
        }
    }

    private val authGestureDetector by lazy {
        GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onFling(
                e1: MotionEvent?,
                e2: MotionEvent,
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
            }        })
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        authGestureDetector.onTouchEvent(event)
        return super.dispatchTouchEvent(event)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!isAlarmActive() || !AlarmPresentationSettings.isFsaaEnabled(this)) {
            finish()
            return
        }
        applyAlarmPresentationWindow()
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
        val presentation = FrameLayout(this).apply {
            setBackgroundColor(android.graphics.Color.BLACK)
            addView(webView, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            ))
        }
        countdownLabel = TextView(this).apply {
            setTextColor(android.graphics.Color.WHITE)
            textSize = 22f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            text = "ALARM IN 10"
            setPadding(dp(18), dp(10), dp(18), dp(10))
            setBackgroundColor(android.graphics.Color.argb(190, 0, 0, 0))
            contentDescription = "Ten-second alarm presentation countdown"
        }
        presentation.addView(
            countdownLabel,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL
            ).apply { topMargin = dp(28) }
        )
        blackoutView = View(this).apply {
            setBackgroundColor(android.graphics.Color.BLACK)
            visibility = View.GONE
        }
        presentation.addView(
            blackoutView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        setContentView(presentation)
        val html = assets.open("fsaa_alarm_dashboard.html")
            .bufferedReader(Charsets.UTF_8).use { it.readText() }
        webView.loadDataWithBaseURL(
            "file:///android_asset/", html, "text/html", "UTF-8", null
        )
        keyguardObserved = getSystemService(KeyguardManager::class.java).isKeyguardLocked
        LocalTamperHistory.record(
            this,
            "fsaa_presentation_shown",
            "Persistent FSAA dashboard shown immediately for the active alarm; screen is kept on and system authentication remains protected"
        )
    }

    override fun onResume() {
        super.onResume()
        if (!isAlarmActive() || !AlarmPresentationSettings.isFsaaEnabled(this)) {
            finish()
            return
        }
        applyAlarmPresentationWindow()
        startPresentationCountdown()
        if (getSystemService(KeyguardManager::class.java).isKeyguardLocked) {
            keyguardObserved = true
        }
    }

    private fun startPresentationCountdown() {
        presentationHandler.removeCallbacks(presentationCountdown)
        val alarmStartedAt = ProtectionStore(this).read().changedAtEpochMs
        val remaining = AlarmPresentationPolicy.remainingCountdownMs(
            alarmStartedAt, System.currentTimeMillis()
        )
        // Recreate the UI deadline from the persisted alarm timestamp; Activity
        // recreation/resume must never restart the ten-second countdown.
        presentationDeadlineElapsedMs = SystemClock.elapsedRealtime() + remaining
        blackoutView?.visibility = View.GONE
        countdownLabel?.visibility = View.VISIBLE
        countdownLabel?.text = "ALARM IN 10"
        presentationCountdown.run()
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private fun applyAlarmPresentationWindow() {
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
        // FSAA must remain visible and the display must remain awake for the
        // entire active alarm. Android Keyguard is still the only credential UI.
        window.addFlags(
            WindowManager.LayoutParams.FLAG_FULLSCREEN or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        )
        // Use a window-scoped override only: never change the user's system
        // brightness preference. The override disappears with this Activity.
        val brightness = window.attributes
        if (brightness.screenBrightness != 1.0f) {
            brightness.screenBrightness = 1.0f
            window.attributes = brightness
        }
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
        applyAlarmPresentationWindow()
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (keyguard.isKeyguardLocked) {
            keyguardObserved = true
            return
        }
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
                LocalTamperHistory.record(
                    this@FsaaAlarmActivity, "fsaa_system_auth_cancelled",
                    "Owner cancelled Android Keyguard authentication; alarm dashboard remains active"
                )
            }

            override fun onDismissError() {
                keyguardDismissInFlight = false
                LocalTamperHistory.record(
                    this@FsaaAlarmActivity, "fsaa_system_auth_error",
                    "Android could not present or complete Keyguard authentication; alarm remains active"
                )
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

    override fun onPause() {
        presentationHandler.removeCallbacks(presentationCountdown)
        super.onPause()
    }

    override fun onDestroy() {
        presentationHandler.removeCallbacks(presentationCountdown)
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
