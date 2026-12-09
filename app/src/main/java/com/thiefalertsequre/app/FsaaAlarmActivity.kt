package com.thiefalertsequre.app

import android.app.Activity
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.core.content.ContextCompat
import android.webkit.WebResourceRequest
import android.webkit.WebResourceError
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
    private var disableReceiverRegistered = false
    private val disablePresentationReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != ACTION_DISABLE_PRESENTATION) return
            LocalTamperHistory.record(
                this@FsaaAlarmActivity,
                "fsaa_presentation_disabled_live",
                "Owner switched FSAA OFF while the alarm was active; closing the HTML presentation immediately"
            )
            finish()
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
        val alarmActive = isAlarmActive()
        val fsaaEnabled = AlarmPresentationSettings.isFsaaEnabled(this)
        val keyguardLocked = runCatching {
            getSystemService(KeyguardManager::class.java).isKeyguardLocked
        }.getOrDefault(false)
        LocalTamperHistory.record(
            this,
            "fsaa_activity_launch_received",
            "Fullscreen Activity launch received; alarm active=" + alarmActive +
                "; FSAA enabled=" + fsaaEnabled + "; Keyguard locked=" + keyguardLocked
        )
        if (!alarmActive || !fsaaEnabled) {
            LocalTamperHistory.record(
                this,
                "fsaa_activity_launch_rejected",
                "Fullscreen Activity closed because alarmActive=" + alarmActive + " and fsaaEnabled=" + fsaaEnabled
            )
            finish()
            return
        }
        val alarmStartedAt = ProtectionStore(this).read().changedAtEpochMs
        getSharedPreferences(DIAGNOSTICS_PREFS, MODE_PRIVATE).edit()
            .putLong(KEY_LAST_LAUNCH_ALARM_AT, alarmStartedAt)
            .remove(KEY_LAST_HTML_LOADED_ALARM_AT)
            .remove(KEY_LAST_HTML_LOAD_FAILED_ALARM_AT)
            .commit()
        ContextCompat.registerReceiver(
            this,
            disablePresentationReceiver,
            IntentFilter(ACTION_DISABLE_PRESENTATION),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        disableReceiverRegistered = true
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

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    getSharedPreferences(DIAGNOSTICS_PREFS, MODE_PRIVATE).edit()
                        .putLong(KEY_LAST_HTML_LOADED_ALARM_AT, alarmStartedAt)
                        .remove(KEY_LAST_HTML_LOAD_FAILED_ALARM_AT)
                        .commit()
                    LocalTamperHistory.record(
                        this@FsaaAlarmActivity,
                        "fsaa_html_page_loaded",
                        "Local FSAA HTML finished loading in WebView"
                    )
                }

                override fun onReceivedError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    error: WebResourceError?
                ) {
                    super.onReceivedError(view, request, error)
                    if (request?.isForMainFrame == true) {
                        getSharedPreferences(DIAGNOSTICS_PREFS, MODE_PRIVATE).edit()
                            .putLong(KEY_LAST_HTML_LOAD_FAILED_ALARM_AT, alarmStartedAt)
                            .commit()
                        LocalTamperHistory.record(
                            this@FsaaAlarmActivity,
                            "fsaa_html_load_failed",
                            "Local FSAA HTML WebView load failed; code=" +
                                (error?.errorCode?.toString() ?: "unknown") +
                                "; description=" + (error?.description?.toString() ?: "unknown")
                        )
                    }
                }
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
        setContentView(presentation)
        val html = assets.open("fsaa_alarm_dashboard.html")
            .bufferedReader(Charsets.UTF_8).use { it.readText() }
        webView.loadDataWithBaseURL(
            "file:///android_asset/", html, "text/html", "UTF-8", null
        )
        keyguardObserved = getSystemService(KeyguardManager::class.java).isKeyguardLocked
        LocalTamperHistory.record(
            this,
            "fsaa_html_load_requested",
            "Local full-screen HTML FSAA dashboard load requested; WebView completion is tracked separately"
        )
    }

    override fun onResume() {
        super.onResume()
        if (!isAlarmActive() || !AlarmPresentationSettings.isFsaaEnabled(this)) {
            finish()
            return
        }
        applyAlarmPresentationWindow()
        if (CameraEvidenceCapture.hasPendingFailedAuthentication(this)) {
            CameraEvidenceCapture.capturePendingFailedAuthentication(this) {}
        }
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (keyguard.isKeyguardLocked) {
            keyguardObserved = true
        } else if (keyguardObserved) {
            completeObservedKeyguardUnlock()
        }
    }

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
        if (!AlarmPresentationSettings.isFsaaEnabled(this)) {
            finish()
            return
        }
        applyAlarmPresentationWindow()
        if (CameraEvidenceCapture.hasPendingFailedAuthentication(this)) {
            CameraEvidenceCapture.capturePendingFailedAuthentication(this) {}
        }
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (keyguard.isKeyguardLocked) {
            keyguardObserved = true
            return
        }
        if (keyguardObserved) completeObservedKeyguardUnlock()
    }

    /**
     * If the owner unlocks Android Keyguard directly (rather than through this
     * Activity's requestDismissKeyguard callback), accept only the observed
     * locked-to-unlocked transition on a device with a secure credential.
     */
    private fun completeObservedKeyguardUnlock() {
        if (keyguardDismissInFlight || authHandoffStarted || !keyguardObserved || !isAlarmActive()) return
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (keyguard.isKeyguardLocked) return
        val proof = OwnerAuthenticationProof.fromObservedKeyguardUnlock(this, keyguardObserved)
        if (proof == null) {
            handoffToOwnerAuthentication()
            return
        }
        val disarmedState = OwnerAuthenticationCoordinator.complete(this, proof)
        if (disarmedState == null) {
            if (!isAlarmActive()) {
                authHandoffStarted = true
                finish()
                return
            }
            LocalTamperHistory.record(
                this,
                "fsaa_observed_keyguard_unlock_proof_rejected",
                "Android Keyguard was observed unlocked after being locked, but the native-unlock proof was not accepted; alarm remains active"
            )
            handoffToOwnerAuthentication()
            return
        }
        authHandoffStarted = true
        startActivity(
            Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
        )
        finish()
    }

    private fun requestSystemAuthentication() {
        if (keyguardDismissInFlight || authHandoffStarted || !isAlarmActive()) return
        if (!AlarmPresentationSettings.isFsaaEnabled(this)) {
            finish()
            return
        }
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (!keyguard.isKeyguardLocked) {
            if (keyguardObserved) completeObservedKeyguardUnlock()
            else handoffToOwnerAuthentication()
            return
        }
        if (!keyguard.isDeviceSecure) {
            LocalTamperHistory.record(
                this, "fsaa_keyguard_dismissal_blocked_no_secure_credential",
                "A swipe-only Keyguard is not accepted as owner authentication; configure a device PIN, pattern, or password first"
            )
            android.widget.Toast.makeText(
                this,
                "Set a secure device PIN, pattern, or password in Android settings before disarming.",
                android.widget.Toast.LENGTH_LONG
            ).show()
            return
        }
        keyguardDismissInFlight = true
        keyguard.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() {
                keyguardDismissInFlight = false
                if (!isAlarmActive()) {
                    finish()
                    return
                }
                val proof = OwnerAuthenticationProof.fromKeyguardDismissSuccess(this@FsaaAlarmActivity)
                val disarmedState = OwnerAuthenticationCoordinator.complete(this@FsaaAlarmActivity, proof)
                if (disarmedState == null) {
                    authHandoffStarted = false
                    LocalTamperHistory.record(
                        this@FsaaAlarmActivity,
                        "fsaa_keyguard_dismissal_proof_rejected",
                        "Android dismissed Keyguard, but the fresh native-authentication proof was not accepted; alarm remains active"
                    )
                    return
                }
                authHandoffStarted = true
                startActivity(
                    Intent(this@FsaaAlarmActivity, MainActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    }
                )
                finish()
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

    companion object {
        const val ACTION_DISABLE_PRESENTATION = "com.thiefalertsequre.action.DISABLE_FSAA_PRESENTATION"
        const val DIAGNOSTICS_PREFS = "fsaa_runtime_diagnostics_v1"
        const val KEY_LAST_LAUNCH_ALARM_AT = "last_activity_launch_alarm_at"
        const val KEY_LAST_HTML_LOADED_ALARM_AT = "last_html_loaded_alarm_at"
        const val KEY_LAST_HTML_LOAD_FAILED_ALARM_AT = "last_html_load_failed_alarm_at"
        const val KEY_LAST_NOTIFICATION_POSTED_ALARM_AT = "last_notification_posted_alarm_at"
        const val KEY_LAST_NOTIFICATION_FAILED_ALARM_AT = "last_notification_failed_alarm_at"
        const val KEY_LAST_LAUNCH_NOT_OBSERVED_ALARM_AT = "last_launch_not_observed_alarm_at"
    }

    @Deprecated("Back cannot dismiss an active anti-theft alarm presentation")
    override fun onBackPressed() {
        if (!isAlarmActive()) super.onBackPressed()
    }

    override fun onPause() {
        super.onPause()
    }

    override fun onDestroy() {
        if (disableReceiverRegistered) {
            runCatching { unregisterReceiver(disablePresentationReceiver) }
            disableReceiverRegistered = false
        }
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
