#!/usr/bin/env python3
"""Guard Batch 3 notification, widget, Quick Settings and appearance boundaries."""
from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parents[1]
APP = ROOT / "app/src/main/java/com/thiefalertsequre/app"
monitor = (APP / "ProtectionMonitorService.kt").read_text(encoding="utf-8")
alarm = (APP / "AlarmService.kt").read_text(encoding="utf-8")
tile = (APP / "ProtectionQuickSettingsTile.kt").read_text(encoding="utf-8")
widgets = (APP / "BatchThreeWidgets.kt").read_text(encoding="utf-8")
theme = (APP / "ThemeStore.kt").read_text(encoding="utf-8")
appearance = (APP / "AppearanceStudioStore.kt").read_text(encoding="utf-8")
presentation = (APP / "AlarmPresentationSettings.kt").read_text(encoding="utf-8")
presentation_policy = (APP / "AlarmPresentationPolicy.kt").read_text(encoding="utf-8")
protection_engine = (APP / "ProtectionEngine.kt").read_text(encoding="utf-8")
settings = (APP / "SettingsActivity.kt").read_text(encoding="utf-8")
fsaa = (APP / "FsaaAlarmActivity.kt").read_text(encoding="utf-8")
manifest = (ROOT / "app/src/main/AndroidManifest.xml").read_text(encoding="utf-8")
permissions_page = (APP / "MyPermissionsActivity.kt").read_text(encoding="utf-8")
permission_monitor = (APP / "PermissionChangeMonitor.kt").read_text(encoding="utf-8")
owner_auth = (APP / "OwnerAuthenticationCoordinator.kt").read_text(encoding="utf-8")
camera_capture = (APP / "CameraEvidenceCapture.kt").read_text(encoding="utf-8")
evidence_vault = (APP / "LocalEvidenceVault.kt").read_text(encoding="utf-8")
sound_store = (APP / "AlarmSoundStore.kt").read_text(encoding="utf-8")
settings_activity = (APP / "SettingsActivity.kt").read_text(encoding="utf-8")

checks = {
    "monitor notification derives its state from the authoritative persisted store":
        "val mode = ProtectionStore(this).read().mode" in monitor,
    "monitor notification status accents follow the active theme palette":
        all(f"ThemeStore.get(this).{tone}" in monitor for tone in ("muted", "success", "warning", "danger")),
    "alarm notification action only opens owner verification":
        '"Open owner verification", contentIntent' in alarm
        and "Notification actions cannot disarm the alarm" in alarm,
    "alarm notification remains ongoing and cannot be dismissed as an ordinary alert":
        ".setOngoing(true)" in alarm and ".setAutoCancel(false)" in alarm,
    "Quick Settings tile is a read-only persisted-state projection":
        "ProtectionStore(this).read().mode" in tile
        and "ProtectionStore(this).update" not in tile
        and "updatePersisted" not in tile,
    "Quick Settings tile opens the app rather than changing protection":
        "startActivityAndCollapse(pending)" in tile
        and "startActivityAndCollapse(launch)" in tile,
    "Android 14+ Quick Settings launch uses the PendingIntent overload":
        "Build.VERSION.SDK_INT >= 34" in tile and "startActivityAndCollapse(pending)" in tile,
    "widgets read the authoritative protection state and never mutate it":
        "val store = ProtectionStore(context)" in widgets
        and "val state = store.read()" in widgets
        and "ProtectionStore(context).update" not in widgets
        and "updatePersisted" not in widgets,
    "widget taps only open the application":
        "views.setOnClickPendingIntent(R.id.widget_root, pending)" in widgets
        and "Intent(context, MainActivity::class.java)" in widgets,
    "all seven documented widget providers are registered in the shared refresh path":
        all(name in widgets for name in (
            "ProtectionWidgetCompact", "ProtectionWidgetStatus", "ProtectionWidgetShield",
            "ProtectionWidgetWide", "ProtectionWidgetCountdown", "ProtectionWidgetAlarm",
            "ProtectionWidgetMonitor"
        )),
    "widget and Quick Settings refresh bridge updates both projections":
        "BaseProtectionWidgetProvider.refreshAll(context.applicationContext)" in widgets
        and "TileService.requestListeningState" in widgets,
    "appearance choices use validated indexes and durable local commits":
        "index in icons.indices" in appearance
        and "index in backgrounds.indices" in appearance
        and "index in animations.indices" in appearance
        and "prefs(context).edit().putInt(KEY_ICON, index).commit()" in appearance,
    "reduced-motion preference suppresses touch animations":
        "if (reduceMotion(context)) return@setOnTouchListener false" in appearance,
    "theme catalog contains curated and generated palettes":
        "val all = base + generatedPalettes()" in theme
        and "(0 until 104)" in theme,
    "FSAA control exists only in Alarm Display and automatic lock control exists only in Security":
        "setFsaaEnabled" in presentation and "setAutomaticScreenLockEnabled" in presentation
        and "FSAA lock-screen presentation" in settings
        and "Automatic screen lock (Device Admin required)" in settings
        and settings.index("val alarmPresentationHeading") < settings.index("val soundsFlashHeading")
        and "Automatic screen lock (Device Admin required)" not in settings.split("val alarmPresentationHeading", 1)[1].split("val soundsFlashHeading", 1)[0]
        and "Automatic screen lock (Device Admin required)" in settings.split('val securityHeading', 1)[1].split('val audioSettingsHeading', 1)[0]
        and "AUTOMATIC SCREEN LOCK:" not in settings.split("val alarmPresentationHeading", 1)[1].split("val soundsFlashHeading", 1)[0],
    "FSAA presentation is suppressed when the owner disables it":
        "AlarmPresentationSettings.isFsaaEnabled(this)" in alarm
        and "AlarmPresentationSettings.isFsaaEnabled(this)" in fsaa
        and "cancel(LEGACY_FSAA_NOTIFICATION_ID)" in alarm
        and "private const val LEGACY_FSAA_NOTIFICATION_ID = 43" in alarm
        and "setVisibility(" in alarm
        and "NotificationCompat.VISIBILITY_SECRET" in alarm
        and "finish()" in fsaa.split("override fun onResume()", 1)[1].split("private fun applyAlarmPresentationWindow", 1)[0],
    "native Keyguard dismissal through either FSAA callback or external system unlock disarms without a second prompt":
        "OwnerAuthenticationProof.fromKeyguardDismissSuccess(this@FsaaAlarmActivity)" in fsaa
        and "OwnerAuthenticationCoordinator.complete(this@FsaaAlarmActivity, proof)" in fsaa
        and "fsaa_keyguard_dismissal_blocked_no_secure_credential" in fsaa
        and "keyguard.requestDismissKeyguard" in fsaa
        and "completeObservedKeyguardUnlock()" in fsaa
        and "OwnerAuthenticationProof.fromObservedKeyguardUnlock(this, keyguardObserved)" in fsaa
        and "OwnerAuthenticationProofPolicy.SOURCE_KEYGUARD_DISMISS_SUCCESS" in (APP / "OwnerAuthenticationProof.kt").read_text(encoding="utf-8")
        and "OwnerAuthenticationProofPolicy.SOURCE_KEYGUARD_UNLOCK_OBSERVED" in (APP / "OwnerAuthenticationProof.kt").read_text(encoding="utf-8")
        and "isObservedKeyguardUnlockEligible" in (APP / "OwnerAuthenticationProof.kt").read_text(encoding="utf-8"),
    "ProtectionEngine owns the only ten-second countdown; alarm outputs have no second delay":
        "const val COUNTDOWN_MS = 10_000L" in protection_engine
        and "remainingOutputDelayMs" not in alarm
        and "remainingCountdownMs" not in alarm
        and "ALARM_START_COUNTDOWN_MS" not in presentation_policy
        and "KEY_PRESENTATION_START_AT_EPOCH_MS" not in alarm
        and "startAlarmOutputsImmediately()" in alarm
        and "startForeground(NOTIFICATION_ID, notification(launchFsaa = true))" in alarm
        and "private const val NOTIFICATION_ID = 42" in alarm
        and "private const val LEGACY_FSAA_NOTIFICATION_ID = 43" in alarm
        and "cancel(LEGACY_FSAA_NOTIFICATION_ID)" in alarm
        and "notify(FSAA_NOTIFICATION_ID" not in alarm
        and "setOnlyAlertOnce(!launchFsaa)" in alarm
        and ".setSilent(launchFsaa)" not in alarm
        and "fsaa_full_screen_intent_preflight" in alarm
        and "scheduleFsaaLaunchWatchdog(state.changedAtEpochMs)" in alarm
        and "fsaa_activity_launch_not_observed" in alarm
        and "isFsaaNotificationEligible()" in alarm
        and "appNotificationsEnabled" in alarm
        and "if (fsiEligible)" in alarm
        and "fsaa_full_screen_notification_gated" in alarm
        and "fsaaIntentPublishedForAlarmAt = 0L" in alarm
        and "fsaaNotificationGateChanged" in permission_monitor
        and "fsaa_permission_refresh_dispatch_failed" in permission_monitor
        and "AlarmService.ACTION_REFRESH_OUTPUTS" in permission_monitor
        and "if (!keyguardLocked && displayInteractive) return@postDelayed" in alarm
        and "fsaa_html_page_loaded" in fsaa
        and "fsaa_html_load_failed" in fsaa
        and "fsaa_html_load_requested" in fsaa
        and "KEY_LAST_HTML_LOADED_ALARM_AT" in fsaa
        and "KEY_LAST_LAUNCH_ALARM_AT" in fsaa
        and "sendBroadcast(" in alarm
        and "FsaaAlarmActivity.ACTION_DISABLE_PRESENTATION" in alarm
        and "ACTION_DISABLE_PRESENTATION" in fsaa
        and "ContextCompat.registerReceiver(" in fsaa
        and "ContextCompat.RECEIVER_NOT_EXPORTED" in fsaa
        and "fsaa_presentation_disabled_live" in fsaa
        and alarm.index("lockDeviceIfAdminEnabled(alarmStartedAt)") < alarm.index("startAlarmOutputsImmediately()", alarm.index("lockDeviceIfAdminEnabled(alarmStartedAt)"))
        and "loadDataWithBaseURL(" in fsaa
        and "FLAG_KEEP_SCREEN_ON" in fsaa
        and "FLAG_FULLSCREEN" in fsaa
        and "brightness.screenBrightness = 1.0f" in fsaa
        and 'assets.open("fsaa_alarm_dashboard.html")' in fsaa,
    "FSAA manifest declares lock-screen visibility and screen wake before Activity resume":
        'android:showWhenLocked="true"' in manifest
        and 'android:turnScreenOn="true"' in manifest
        and "setTurnScreenOn(true)" in fsaa,
    "FSAA toggle reports actual runtime state and surfaces dispatch failures":
        "fsaaRuntimeReady" in settings_activity
        and "FSAA PRESENTATION: ARMED" in settings_activity
        and "FSAA PRESENTATION: ACTIVE" in settings_activity
        and "FSAA PRESENTATION: FAILED" in settings_activity
        and "FSAA PRESENTATION: POSTED" in settings_activity
        and "FSAA PRESENTATION: NOT DISPATCHED" in settings_activity
        and "fsaa_setting_refresh_failed" in settings_activity
        and "setting rollback=" in settings_activity
        and "KEY_LAST_NOTIFICATION_POSTED_ALARM_AT" in settings_activity
        and "KEY_LAST_HTML_LOADED_ALARM_AT" in settings_activity
        and "alarmChannelImportance >= android.app.NotificationManager.IMPORTANCE_HIGH" in settings_activity
        and "READY — Android Full-screen intent and HIGH-channel checks pass" in permissions_page,
    "Permission Center does not request unrelated DND, notification-listener, or accessibility access":
        "Do Not Disturb policy access" in permissions_page
        and "Notification Access (notification listener)" in permissions_page
        and "Accessibility Service" in permissions_page
        and "isNotificationPolicyAccessGranted" in permissions_page
        and "getEnabledListenerPackages" in permissions_page
        and "HONOR notification wake-screen setting" in permissions_page
        and '"oem_wake"' in permissions_page
        and "NOT VERIFIABLE — check manually in HONOR Settings" in permissions_page
        and "DECLARED — Activity flags and runtime APIs configured; actual device wake behavior not yet verified" in permissions_page
        and "android.permission.WAKE_LOCK" in permissions_page
        and "wake_lock" in permissions_page
        and '"wake_lock"' in permissions_page,
    "successful owner authentication dispatches an explicit authenticated alarm-stop command":
        "AlarmService.stopAfterAuthenticatedDisarm(appContext)" in owner_auth
        and "ACTION_STOP_IF_AUTHENTICATED" in alarm
        and "alarm_authenticated_stop_command_accepted" in alarm,
    "alarm shutdown releases every independent output controller":
        "private fun stopAlarm()" in alarm
        and "toneController?.stop()" in alarm.split("private fun stopAlarm()", 1)[1].split("override fun onDestroy", 1)[0]
        and "vibrator?.cancel()" in alarm.split("private fun stopAlarm()", 1)[1].split("override fun onDestroy", 1)[0]
        and "flashController?.stop()" in alarm.split("private fun stopAlarm()", 1)[1].split("override fun onDestroy", 1)[0],
    "failed native-auth camera evidence remains queued until encrypted photo commit":
        "onResult = { saved ->" in camera_capture
        and "if (saved)" in camera_capture
        and "camera_evidence_pending_failure_retained" in camera_capture
        and "if (!saved) queueFailedAuthenticationCapture" in camera_capture
        and camera_capture.index("if (saved)") < camera_capture.index("remove(KEY_PENDING_FAILURE_SOURCE)", camera_capture.index("if (saved)"))
        and "fun completeWithoutCapture()" in camera_capture
        and "runCatching { onComplete?.invoke() }" in camera_capture
        and "runCatching { completeWithoutCapture() }" not in camera_capture
        and "camera_evidence_pending_failure_updated_during_capture" in camera_capture
        and "isPendingRetry = true" in camera_capture,
    "encrypted evidence metadata queue does not silently discard rejected writes":
        "ThreadPoolExecutor.AbortPolicy()" in evidence_vault
        and "droppedAsyncWriteCount()" in evidence_vault
        and "Encrypted evidence metadata queue is full" in evidence_vault,
    "primary alarm sound has one owner-controlled ON/OFF setting":
        "KEY_PRIMARY_ENABLED" in sound_store
        and "fun isAlarmSoundEnabled(context: Context)" in sound_store
        and "fun setAlarmSoundEnabled(context: Context, enabled: Boolean)" in sound_store
        and settings_activity.count("contentDescription = \"Main alarm sound ON/OFF\"") == 1
        and "text = \"Main alarm sound\"" in settings_activity
        and "syncPrimaryAlarm()" in alarm
        and "if (!AlarmSoundStore.isAlarmSoundEnabled(this)" in alarm,
    "alarm audio volume enforcement respects independent sound toggles":
        "hasAnyAlarmAudioEnabled()" in alarm
        and "syncVolumeEnforcement()" in alarm
        and "restoreAlarmVolumeIfNeeded()" in alarm
        and "AlarmSoundStore.isSecondaryAlarmEnabled(this)" in alarm,
    "CPU wake lock is held only while an owner-enabled alarm output is active":
        "PowerManager.PARTIAL_WAKE_LOCK" in alarm
        and "hasAnyEnabledAlarmOutput()" in alarm
        and "acquireActiveAlarmWakeLock()" in alarm
        and "releaseActiveAlarmWakeLock()" in alarm,
}
failed = [name for name, passed in checks.items() if not passed]
for name, passed in checks.items():
    print(("PASS" if passed else "FAIL") + ": " + name)
if failed:
    sys.exit("Batch 3 integration contract failed: " + "; ".join(failed))
print(f"Verified {len(checks)} Batch 3 notification, widget, tile and appearance contracts.")
