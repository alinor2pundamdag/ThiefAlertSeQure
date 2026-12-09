#!/usr/bin/env python3
"""Cross-file contract checks for the implemented Batch 2 foundations."""
from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parents[1]
APP = ROOT / "app/src/main/java/com/thiefalertsequre/app"
monitor = (APP / "ProtectionMonitorService.kt").read_text(encoding="utf-8")
managed = (APP / "ManagedProtectionController.kt").read_text(encoding="utf-8")
flash = (APP / "AlarmFlashPatternPolicy.kt").read_text(encoding="utf-8")
flash_controller = (APP / "AlarmFlashController.kt").read_text(encoding="utf-8")
thermal = (APP / "ThermalFlashController.kt").read_text(encoding="utf-8")
alarm = (APP / "AlarmService.kt").read_text(encoding="utf-8")
vault = (APP / "LocalEvidenceVault.kt").read_text(encoding="utf-8")
location = (APP / "EvidenceLocationCapture.kt").read_text(encoding="utf-8")
diagnostics = (APP / "DeviceIntelligenceActivity.kt").read_text(encoding="utf-8")
score = (APP / "ReadinessScorePolicy.kt").read_text(encoding="utf-8")
dashboard = (APP / "MainActivity.kt").read_text(encoding="utf-8")
engine = (APP / "ProtectionEngine.kt").read_text(encoding="utf-8")
camera_capture = (APP / "CameraEvidenceCapture.kt").read_text(encoding="utf-8")
camera_vault = (APP / "CameraEvidenceVault.kt").read_text(encoding="utf-8")
camera_policy = (APP / "CameraEvidencePolicy.kt").read_text(encoding="utf-8")
settings = (APP / "SettingsActivity.kt").read_text(encoding="utf-8")

checks = {
    "orderly shutdown is observed only through the dynamically registered system receiver":
        "Intent.ACTION_SHUTDOWN" in monitor and "ContextCompat.registerReceiver(this, systemReceiver" in monitor,
    "shutdown event is diagnostic and does not claim to block system shutdown":
        "orderly_shutdown_observed" in monitor and "cannot block shutdown" in monitor,
    "managed shutdown hardening remains Device Owner gated":
        "isDeviceOwner(activity)" in managed and "setLockTaskFeatures" in managed,
    "managed restriction API 34 scope excludes unsupported global DISALLOW_ADD_USER":
        "ManagedRestrictionPolicy.useGlobalRestriction" in managed
        and "key != UserManager.DISALLOW_ADD_USER" in managed
        and "ManagedRestrictionPolicyTest" in (ROOT / "app/src/test/java/com/thiefalertsequre/app/ManagedRestrictionPolicyTest.kt").read_text(encoding="utf-8"),
    "managed lockdown reads back all restrictions before reporting configured":
        "managedRestrictions.all { key -> isRestrictionApplied(dpm, admin, key) }" in managed
        and "Android did not confirm every managed user restriction" in managed,
    "managed rollback verifies exact saved policies and emergency navigation by readback":
        "snapshotReadbackMatches" in managed and "emergencyReadbackMatches" in managed,
    "managed lockdown preserves Keyguard and verifies full emergency navigation restoration":
        "getLockTaskFeatures(admin) == DevicePolicyManager.LOCK_TASK_FEATURE_KEYGUARD" in managed
        and "dpm.getLockTaskFeatures(admin) == emergencyFeatures" in managed,
    "CFA speed and strength use one persistent 1..100 percent policy":
        "coerceIn(1, 100)" in flash and "saveSpeedPercent" in flash
        and "saveStrengthPercent" in flash and "delayMs(speedPercent)" in flash_controller
        and "torchStrengthLevel(strengthPercent, maximumTorchStrength)" in flash_controller
        and "customTimings" not in flash_controller and "AlarmFlashPattern." not in flash_controller,
    "legacy pattern and custom-timing preferences are removed during speed migration":
        '.remove("pattern")' in flash and '.remove("custom_on_ms")' in flash
        and '.remove("custom_off_ms")' in flash and "migrateLegacySpeedPercent" in flash,
    "flash preview is time-bounded and hardware availability is checked":
        "previewFlashPattern" in settings and "postDelayed(stop, 5_000L)" in settings
        and "hardwareStatus(this)" in settings and "hasFlashHardware" in flash_controller,
    "CFA master switch is persisted and active alarm settings refresh immediately":
        "AlarmFlashSettings.setEnabled" in settings and "ACTION_REFRESH_FLASH" in settings
        and "intent?.action == ACTION_REFRESH_FLASH" in alarm
        and "flashController?.stop()" in alarm,
    "secondary alarm loops independently with an owner-controlled toggle":
        "media.isLooping = true" in (APP / "AlarmService.kt").read_text(encoding="utf-8")
        and "syncSecondaryAlarm" in (APP / "AlarmService.kt").read_text(encoding="utf-8")
        and "isSecondaryAlarmEnabled" in (APP / "AlarmSoundStore.kt").read_text(encoding="utf-8"),
    "independent repeating haptics have selectable patterns and owner controls":
        "AlarmHapticsPolicy.waveform" in (APP / "AlarmService.kt").read_text(encoding="utf-8")
        and "Independent repeating vibration" in (APP / "SettingsActivity.kt").read_text(encoding="utf-8")
        and "AlarmHapticPattern.entries" in (APP / "AlarmHapticsPolicy.kt").read_text(encoding="utf-8"),
    "one CFA controller applies speed and hardware-backed brightness":
        "AlarmFlashPatternPolicy.delayMs(speedPercent)" in flash_controller
        and "turnOnTorchWithStrengthLevel" in flash_controller
        and "FLASH_INFO_STRENGTH_MAXIMUM_LEVEL" in flash_controller
        and "Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU" in flash_controller,
    "torch output callback handles unavailable hardware without mutating pulse state":
        "CameraManager.TorchCallback" in flash_controller
        and "onTorchModeUnavailable" in flash_controller
        and "alarm_flash_output_unavailable" in flash_controller
        and "stopPulseThread()" in flash_controller,
    "CFA pulse cadence is isolated from the UI/audio handler and stop is serialized":
        'HandlerThread("tas-cfa-torch")' in flash_controller
        and "pulseHandler?.postDelayed" in flash_controller
        and "synchronized(torchLock)" in flash_controller
        and "quitSafely()" in flash_controller,
    "CFA percentage controls are explicitly left-to-right":
        "layoutDirection = View.LAYOUT_DIRECTION_LTR" in settings,
    "brightness remains visible but truthfully disabled when hardware cannot adjust it":
        '"Flash brightness (not applied)"' in settings
        and "enabled = brightnessSupported" in settings
        and "isEnabled = enabled" in settings
        and "saved percentage is a preference only and is NOT applied" in settings
        and "brightnessUnavailable = !flashHardware.available" in settings
        and "CFA cannot produce a flash alert on this device" in settings,
    "preview checks real Android thermal state before switching the torch":
        "isCfaPreviewThermallySafe()" in settings
        and "currentThermalStatus < android.os.PowerManager.THERMAL_STATUS_SEVERE" in settings,
    "torch ownership rejects superseded claims and stale starts":
        "return synchronized(this) { activeController === controller }" in flash_controller
        and "CameraFlashRuntime.isOwner(this)" in flash_controller
        and "startGeneration != generation" in flash_controller
        and "startGeneration++" in flash_controller
        and "private val startLock = Any()" in flash_controller
        and "private fun mayStart(allowOutsideAlarm: Boolean)" in flash_controller
        and "if (!mayStart(allowOutsideAlarm))" in flash_controller
        and "CameraFlashRuntime.stopActive()" in settings
        and "controller.start(allowOutsideAlarm = true)" in settings,
    "CFA OFF and active-setting changes synchronously release the previous torch owner":
        "CameraFlashRuntime.stopActive()" in settings
        and "fun stopActive()" in flash_controller
        and "stopBeforeCameraCapture() = stopActive()" in flash_controller,
    "CFA shutdown requests hardware OFF even when torch activation partially failed":
        "if (id != null)" in flash_controller
        and "cameraManager.setTorchMode(id, false)" in flash_controller
        and "if (id != null && torchOn)" not in flash_controller,
    "optional flash failure remains independent of audio alarm":
        "Failure to access a flash unit never blocks or stops alarm audio" in alarm,
    "severe thermal status suppresses flash while preserving alarm audio":
        "THERMAL_STATUS_SEVERE" in thermal and "ThermalFlashController" in alarm and "alarm_flash_thermal_suppressed" in alarm and "audio alarm continues" in alarm,
    "flash fails closed when thermal monitoring or initial status is unavailable":
        "ThermalFlashPolicy.shouldSuppress" in thermal
        and "!listenerRegistered || thermalStatus == null || thermalStatus >= severeThreshold" in thermal
        and "ThermalFlashPolicyTest" in (ROOT / "app/src/test/java/com/thiefalertsequre/app/ThermalFlashPolicyTest.kt").read_text(encoding="utf-8"),
    "built-in alarm tone preview is owner-initiated and time-bounded":
        "previewBuiltInAlarmTone" in (APP / "SettingsActivity.kt").read_text(encoding="utf-8") and "postDelayed(stop, 5_000L)" in (APP / "SettingsActivity.kt").read_text(encoding="utf-8"),
    "encrypted evidence vault uses Android Keystore AES-GCM and bounded retention":
        "LocalPreferenceCipher.encrypt(PURPOSE" in vault and "MAX_RECORDS = 100" in vault and "RETENTION_MS" in vault,
    "event evidence writes are bounded asynchronous work":
        "recordAsync(context, safeEvent, safeDetail)" in (APP / "LocalTamperHistory.kt").read_text(encoding="utf-8") and "ArrayBlockingQueue(64)" in vault and "generation.incrementAndGet()" in vault,
    "cached and bounded current location evidence are owner-requested":
        "getLastKnownLocation" in location and "getCurrentLocation" in location and "requestSingleUpdate" in location and "CURRENT_LOCATION_TIMEOUT_MS = 20_000L" in location,
    "current location tries every enabled GPS/network provider with bounded completion":
        "enabledProviders(" in location and "pendingProviders" in location
        and "EvidenceLocationCapture.enabledProviders" in (ROOT / "app/src/test/java/com/thiefalertsequre/app/EvidenceLocationCaptureTest.kt").read_text(encoding="utf-8"),
    "five built-in alarm tone presets are selectable and integrated":
        "val builtIns = listOf(SIREN, PULSE, DOUBLE, URGENT, CONTINUOUS)" in (APP / "AlarmTonePreset.kt").read_text(encoding="utf-8")
        and "AlarmToneController" in alarm and "selectNextBuiltInPreset" in (APP / "SettingsActivity.kt").read_text(encoding="utf-8"),
    "portable evidence backup uses password-derived AES-GCM":
        "PBKDF2WithHmacSHA256" in (APP / "EvidenceVaultBackup.kt").read_text(encoding="utf-8")
        and "AES/GCM/NoPadding" in (APP / "EvidenceVaultBackup.kt").read_text(encoding="utf-8")
        and "fun replaceAll(context" in vault,
    "diagnostics export is user initiated":
        "Export redacted diagnostics report (JSON)" in diagnostics and "CreateDocument" in diagnostics,
    "redacted diagnostics export only event codes, never free-form event details":
        "eventCodeFromLine" in diagnostics
        and "eventCodeFromLine" in (APP / "LocalTamperHistoryPolicy.kt").read_text(encoding="utf-8"),
    "readiness score labels itself as non-guarantee":
        "not a security/integrity guarantee" in score and "PROTECTION READINESS SCORE" in diagnostics,
    "device intelligence reports OEM/background restriction, Doze, and standby bucket states":
        "OEM AND BACKGROUND EXECUTION" in diagnostics and "isBackgroundRestricted" in diagnostics
        and "isDeviceIdleMode" in diagnostics and "appStandbyBucket" in diagnostics,
    "encrypted configuration backup uses PBKDF2 AES-GCM and excludes authentication secrets":
        "PBKDF2WithHmacSHA256" in (APP / "ConfigurationBackup.kt").read_text(encoding="utf-8")
        and "AES/GCM/NoPadding" in (APP / "ConfigurationBackup.kt").read_text(encoding="utf-8")
        and "authentication secrets" in (APP / "ConfigurationBackup.kt").read_text(encoding="utf-8")
        and "ProtectionMode.ALARM_TRIGGERED" in (APP / "ConfigurationBackup.kt").read_text(encoding="utf-8")
        and "Export encrypted app configuration" in (APP / "SettingsActivity.kt").read_text(encoding="utf-8"),
    "permission changes are detected on primary screens and recorded locally":
        "PermissionChangeMonitor.check(this)" in (APP / "MainActivity.kt").read_text(encoding="utf-8")
        and "PermissionChangeMonitor.check(this)" in (APP / "SettingsActivity.kt").read_text(encoding="utf-8")
        and "LocalTamperHistory.record" in (APP / "PermissionChangeMonitor.kt").read_text(encoding="utf-8"),
    "alarm output diagnostics record focus and expose recent output events":
        "alarm_audio_focus_changed" in (APP / "AlarmService.kt").read_text(encoding="utf-8")
        and "ALARM OUTPUT MONITOR" in diagnostics and "recentAlarmOutputEvents" in diagnostics,
    "protection integrity score uses verified stores and evidence integrity":
        "ProtectionIntegrityPolicy.calculate" in diagnostics
        and "integritySnapshot()" in diagnostics and "verifyIntegrity(this)" in diagnostics,
    "dependency map and emergency recovery guide are available":
        "FEATURE DEPENDENCY MAP" in diagnostics and "showEmergencyRecoveryGuide" in diagnostics,
    "front-camera evidence gates success and failure events, restores CFA and requires a resumed Activity":
        ("CameraEvidenceCapture.captureAfterSuccessfulAuthentication(this)" in dashboard
         or "CameraEvidenceCapture.captureAfterSuccessfulAuthentication(this@MainActivity)" in dashboard)
        and "OwnerAuthenticationCoordinator.complete(this, proof)" in dashboard
        and dashboard.index("OwnerAuthenticationCoordinator.complete(this, proof)") < dashboard.index("CameraEvidenceCapture.captureAfterSuccessfulAuthentication(this@MainActivity)")
        and "CameraEvidenceCapture.captureAfterFailedAuthentication" in dashboard
        and "CameraEvidenceCapture.capturePendingFailedAuthentication" in dashboard
        and "CameraFlashRuntime.stopBeforeCameraCapture()" in camera_capture
        and "resumeFlashIfAlarmStillLatched" in camera_capture
        and "CameraFlashRuntime.claim(this)" in flash_controller
        and "Lifecycle.State.RESUMED" in camera_capture
        and "LifecycleEventObserver" in camera_capture and "Lifecycle.Event.ON_PAUSE" in camera_capture
        and "activityVisible.get()" in camera_capture,
    "successful owner authentication and biometric failures enter encrypted evidence":
        "LocalEvidenceVault.recordAsync" in (APP / "OwnerAuthenticationCoordinator.kt").read_text(encoding="utf-8")
        and "owner_authenticated_alarm_stopped" in (APP / "OwnerAuthenticationCoordinator.kt").read_text(encoding="utf-8")
        and "owner_biometric_failed" in dashboard
        and "AuthenticationThrottle.remainingMs" in dashboard,
    "front-camera capture is explicitly owner-enabled and permission-gated through the single permission center":
        "Enable front-camera photo evidence?" in settings
        and "Intent(this, MyPermissionsActivity::class.java)" in settings
        and "requestCameraEvidencePermission" not in settings
        and "cameraRequest.launch(Manifest.permission.CAMERA)" in (APP / "MyPermissionsActivity.kt").read_text(encoding="utf-8")
        and "CameraEvidencePolicy.shouldCapture(true, permissionGranted, authenticationSucceeded, visible, authenticationFailed = !authenticationSucceeded)" in camera_capture,
    "camera photo files are encrypted and integrity checked with bounded retention":
        "AES/GCM/NoPadding" in camera_vault and "AndroidKeyStore" in camera_vault
        and "sha256(plaintext) != entry.sha256" in camera_vault
        and "MAX_IMAGES = 20" in camera_policy and "RETENTION_MS = 30L" in camera_policy,
    "front-camera photos have a dedicated list/detail back stack and owner export/delete controls":
        "showCameraEvidenceArchive" in settings
        and "CameraEvidenceArchiveActivity" in settings
        and "OnBackPressedCallback" in (APP / "CameraEvidenceArchiveActivity.kt").read_text(encoding="utf-8")
        and "exportPhoto.launch" in (APP / "CameraEvidenceArchiveActivity.kt").read_text(encoding="utf-8")
        and "CameraEvidenceVault.delete(this, entry.id)" in (APP / "CameraEvidenceArchiveActivity.kt").read_text(encoding="utf-8")
        and "CameraEvidenceVault.deleteAll(this)" in settings
        and "CameraEvidenceVault.verifyIntegrity(this)" in settings,
    "emergency recovery guide explains camera evidence failure boundaries":
        "front-camera evidence is not saved" in diagnostics
        and "camera failure never reverses alarm disarm" in diagnostics,
    "dashboard keeps the enlarged shield above a fixed shared bottom navigation bar":
        "dp(136), dp(136)" in dashboard and "DashboardNavigation.createBar" in dashboard
        and dashboard.index("LIVE PROTECTION STATUS") < dashboard.index("bottomNavigation = DashboardNavigation.createBar")
        and "shell.addView(bottomNavigation" in dashboard and "showDashboardPage" in dashboard
        and "Color.rgb(64, 177, 224)" in (APP / "ProtectionShieldView.kt").read_text(encoding="utf-8"),
    "five primary dashboard destinations are wired through the shared navigation host":
        all(token in (APP / "DashboardNavigation.kt").read_text(encoding="utf-8") for token in (
            'HOME to "Home"', 'PROTECT to "Protect"', 'DEVICES to "Devices"',
            'RECORDS to "Records"', 'SETTINGS to "Settings"'
        ))
        and "Intent(activity, DeviceIntelligenceActivity::class.java)" in (APP / "DashboardNavigation.kt").read_text(encoding="utf-8")
        and "Intent(activity, LocalTamperHistoryActivity::class.java)" in (APP / "DashboardNavigation.kt").read_text(encoding="utf-8")
        and "Intent(activity, SettingsDirectoryActivity::class.java)" in (APP / "DashboardNavigation.kt").read_text(encoding="utf-8"),
    "Home and Protect use separate visible content ranges":
        "val homeContentEnd = root.childCount" in dashboard
        and "val isHomeContent = index < homeContentEnd" in dashboard
        and "if (isHomeContent == !protectPage)" in dashboard,
    "settings directory deep-links into isolated settings category screens":
        "SettingsActivity.EXTRA_SECTION" in (APP / "SettingsDirectoryActivity.kt").read_text(encoding="utf-8")
        and "root.removeAllViews()" in settings
        and "selectedContent.forEach { root.addView(it) }" in settings
        and "scroll.smoothScrollTo(0, target.top)" not in settings,
    "About screen exposes app identity and privacy destinations":
        "class AboutActivity" in (APP / "AboutActivity.kt").read_text(encoding="utf-8")
        and "Privacy & Data" in (APP / "AboutActivity.kt").read_text(encoding="utf-8")
        and "SECTION_PRIVACY" in (APP / "AboutActivity.kt").read_text(encoding="utf-8"),
    "About screen exposes developer identity, version history, terms and feature catalog":
        "DEVELOPER SIGNATURE" in (APP / "AboutActivity.kt").read_text(encoding="utf-8")
        and "Developed by Alinor Pundamdag" in (APP / "AboutActivity.kt").read_text(encoding="utf-8")
        and "startSignatureAnimation" in (APP / "AboutActivity.kt").read_text(encoding="utf-8")
        and "repeatCount = ValueAnimator.INFINITE" in (APP / "AboutActivity.kt").read_text(encoding="utf-8")
        and "VERSION HISTORY" in (APP / "AboutActivity.kt").read_text(encoding="utf-8")
        and "Terms of Use & Platform Limitations" in (APP / "AboutActivity.kt").read_text(encoding="utf-8")
        and "FEATURE CATALOG" in (APP / "AboutActivity.kt").read_text(encoding="utf-8"),
    "About exposes Android App Info, signer authenticity and open-source license acknowledgements":
        "AndroidDeviceCompatibility.appInfoIntent(packageName)" in (APP / "AboutActivity.kt").read_text(encoding="utf-8")
        and "AppUpdateManager.installedSignerSha256(this)" in (APP / "AboutActivity.kt").read_text(encoding="utf-8")
        and "Open-source license acknowledgements" in (APP / "AboutActivity.kt").read_text(encoding="utf-8")
        and 'assets.open("licenses/Apache-2.0.txt")' in (APP / "AboutActivity.kt").read_text(encoding="utf-8"),
    "Privacy Notice and Terms acknowledgements are versioned and timestamped":
        "PolicyAcknowledgementPolicy.isCurrent" in dashboard
        and "PolicyAcknowledgementPolicy.PRIVACY_VERSION" in dashboard
        and "PolicyAcknowledgementPolicy.TERMS_VERSION" in dashboard
        and "decision_at" in dashboard
        and '.commit()' in dashboard
        and 'acknowledgeLabel = "I acknowledge"' in (APP / "AboutActivity.kt").read_text(encoding="utf-8")
        and "setPositiveButton(acknowledgeLabel)" in (APP / "LegalDocumentViewer.kt").read_text(encoding="utf-8"),
    "policy acknowledgement versions are centralized and stale acknowledgements are rejected":
        "PRIVACY_VERSION" in (APP / "PolicyAcknowledgementPolicy.kt").read_text(encoding="utf-8")
        and "TERMS_VERSION" in (APP / "PolicyAcknowledgementPolicy.kt").read_text(encoding="utf-8")
        and "storedVersion == requiredVersion" in (APP / "PolicyAcknowledgementPolicy.kt").read_text(encoding="utf-8"),
    "Terms acknowledgement is durably committed before reporting success":
        "PolicyAcknowledgementPolicy.TERMS_PREFS" in (APP / "AboutActivity.kt").read_text(encoding="utf-8")
        and ".commit()" in (APP / "AboutActivity.kt").read_text(encoding="utf-8"),
    "settings directory exposes grouped searchable destinations":
        'listOf("Protection", "Device", "Privacy")' in (APP / "SettingsDirectoryActivity.kt").read_text(encoding="utf-8")
        and "Search settings" in (APP / "SettingsDirectoryActivity.kt").read_text(encoding="utf-8")
        and "renderDestinations" in (APP / "SettingsDirectoryActivity.kt").read_text(encoding="utf-8"),
    "authentication and tamper evidence remain reachable from the owner-authentication section":
        "Review authentication & tamper evidence" in dashboard and "Intent(this, LocalTamperHistoryActivity::class.java)" in dashboard,
    "local tamper history is routed to its protected viewer":
        "Intent(this, LocalTamperHistoryActivity::class.java)" in dashboard
        and "Open protected local tamper history" in (APP / "SettingsActivity.kt").read_text(encoding="utf-8"),
    "charger countdown remains exactly ten seconds":
        "const val COUNTDOWN_MS = 10_000L" in engine,
}
for description, passed in checks.items():
    if not passed:
        raise SystemExit("Batch 2 contract failed: " + description)

power_recovery = (APP / "PowerTransitionRecoveryPolicy.kt").read_text(encoding="utf-8")
power_coordinator = (APP / "PowerTransitionCoordinator.kt").read_text(encoding="utf-8")
alarm_scheduler = (APP / "AlarmScheduler.kt").read_text(encoding="utf-8")
deadline_receiver = (APP / "AlarmDeadlineReceiver.kt").read_text(encoding="utf-8")
assert "nextUnknownRetryDelayMs" in power_recovery, "Inconclusive unplug revalidation must have bounded backoff"
assert "retainPendingDisconnectForRetry" in power_coordinator and "PENDING_RETRY_COUNT" in power_coordinator, "Unknown power samples must retain known-same-boot unplug provenance"
assert "schedulePowerReconciliationRetry" in alarm_scheduler and "power-reconcile" in deadline_receiver, "Pending unplug recovery must have an explicit receiver path"
assert "ELAPSED_REALTIME_WAKEUP" in alarm_scheduler and "SafePreferences.readInt(prefs, PENDING_RETRY_COUNT" in power_coordinator, "Power retry must use monotonic time and fail-safe backoff on corrupted counters"

print("Verified Batch 2 cross-file shutdown, managed-mode, flash, evidence, diagnostics, readiness, dashboard, and core-timing contracts.")
