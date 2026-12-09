package com.thiefalertsequre.app

import android.Manifest
import android.app.AlarmManager
import android.content.ComponentName
import android.content.Intent
import android.media.MediaPlayer
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.FileProvider
import androidx.documentfile.provider.DocumentFile
import androidx.fragment.app.FragmentActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.File
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

class SettingsActivity : FragmentActivity() {
    private lateinit var root: LinearLayout
    // Keep background work serial and memory-bounded. A rejected submission is
    // surfaced to the owner instead of silently growing an unbounded task queue.
    private val ioExecutor = ThreadPoolExecutor(
        1,
        1,
        0L,
        TimeUnit.MILLISECONDS,
        ArrayBlockingQueue(8),
        { task -> Thread(task, "tas-settings-io").apply { isDaemon = true } },
        { _, _ ->
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    android.widget.Toast.makeText(
                        this,
                        "Background task queue is full. Wait for a current operation and try again.",
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    )
    private var soundSlot = AlarmSoundStore.ALARM
    private var previewPlayer: MediaPlayer? = null
    private val previewToneHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var previewToneController: AlarmToneController? = null
    private var previewToneStopRunnable: Runnable? = null
    private var flashPreviewController: AlarmFlashController? = null
    private var flashPreviewStopRunnable: Runnable? = null
    private var pendingUpdateInstall: AppUpdateResult.Ready? = null
    private var pendingCameraEvidenceExportId: String? = null
    private var cameraEvidenceIntegrityLabel: TextView? = null
    private var cameraEvidenceIntegrityResult: Boolean? = null
    private var cameraEvidenceIntegrityCheckedAt = 0L
    private var cameraEvidenceIntegrityCheckRunning = false
    private var cancelEvidenceLocationRequest: (() -> Unit)? = null
    private var requestedSection: String? = null
    private val sectionAnchors = mutableMapOf<String, View>()
    private val pickSoundFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) validateAndSaveSound(uri, soundSlot, uri)
    }
    private val pickSoundFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { treeUri ->
        if (treeUri != null) searchAudioFolder(treeUri, soundSlot)
    }
    private val exportEvents = registerForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) exportHistory(uri)
    }
    private val exportEvidenceBackup = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri -> if (uri != null) promptEvidenceBackupPassword("Encrypt evidence backup") { password -> writeEvidenceBackup(uri, password) } }
    private val importEvidenceBackup = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) promptEvidenceBackupPassword("Decrypt evidence backup") { password -> restoreEvidenceBackup(uri, password) } }
    private val exportConfigurationBackup = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri -> if (uri != null) promptEvidenceBackupPassword("Encrypt app configuration backup") { password -> writeConfigurationBackup(uri, password) } }
    private val importConfigurationBackup = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) promptEvidenceBackupPassword("Decrypt app configuration backup") { password -> restoreConfigurationBackup(uri, password) } }
    private val requestEvidenceLocation = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        if (grants.values.any { it }) saveLastKnownEvidenceLocation()
        else android.widget.Toast.makeText(this, "Location permission was not granted; no location was saved.", android.widget.Toast.LENGTH_LONG).show()
    }
    private val requestCurrentEvidenceLocation = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        if (grants.values.any { it }) requestFreshEvidenceLocation()
        else android.widget.Toast.makeText(this, "Location permission was not granted; no current location was requested.", android.widget.Toast.LENGTH_LONG).show()
    }
    private val requestCameraEvidencePermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            if (CameraEvidenceCapture.setEnabled(this, true)) {
                LocalTamperHistory.record(this, "camera_evidence_opted_in", "Owner enabled front-camera photo evidence for successful and failed authentication events")
                android.widget.Toast.makeText(this, "Front-camera evidence enabled. Photos may be captured after failed in-app biometric attempts and successful owner authentication.", android.widget.Toast.LENGTH_LONG).show()
            } else {
                CameraEvidenceCapture.setEnabled(this, false)
                android.widget.Toast.makeText(this, "Android permission was granted, but the app could not save the evidence setting. The feature remains OFF.", android.widget.Toast.LENGTH_LONG).show()
            }
        } else {
            CameraEvidenceCapture.setEnabled(this, false)
            LocalTamperHistory.record(this, "camera_evidence_permission_denied", "Front-camera evidence remains disabled because CAMERA permission was not granted")
            android.widget.Toast.makeText(this, "Camera permission was not granted; front-camera evidence remains OFF.", android.widget.Toast.LENGTH_LONG).show()
        }
        render()
    }
    private val exportCameraEvidence = registerForActivityResult(
        ActivityResultContracts.CreateDocument("image/jpeg")
    ) { uri ->
        val id = pendingCameraEvidenceExportId
        pendingCameraEvidenceExportId = null
        if (uri != null && id != null) writeCameraEvidenceExport(uri, id)
    }
    private val notificationPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { renderStatus() }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedSection = intent.getStringExtra(EXTRA_SECTION)
        if (requestedSection == null) {
            startActivity(Intent(this, SettingsDirectoryActivity::class.java))
            finish()
            return
        }
        render()
    }

    private fun render() {
        sectionAnchors.clear()
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(getColor(R.color.tas_background))
        }
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(28), dp(22), dp(32))
        }
        scroll.addView(root)
        root.addView(text("CONTROL CENTER", 11f, R.color.tas_primary, true))
        root.addView(space(8))
        root.addView(text("Settings", 32f, R.color.tas_text, true).markAsPageHeading())
        root.addView(space(8))
        root.addView(text("Manage Android permissions and reliability settings. Android remains in control of system-level access.", 14f, R.color.tas_muted))
        root.addView(space(10))
        root.addView(action("Appearance & 16 themes") { startActivity(Intent(this, ThemeActivity::class.java)) })
        root.addView(space(7))
        root.addView(action("Verified Android setup status") { startActivity(Intent(this, SetupStatusActivity::class.java)) })
        root.addView(space(7))
        root.addView(action("My Permissions • runtime and special access") { startActivity(Intent(this, MyPermissionsActivity::class.java)) })
        root.addView(space(18))

        val statusCard = MaterialCardView(this).apply {
            radius = dp(20).toFloat()
            cardElevation = 0f
            strokeWidth = dp(1)
            strokeColor = getColor(R.color.tas_surface_variant)
            setCardBackgroundColor(getColor(R.color.tas_surface))
        }
        val statusContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        statusContent.addView(text("DEVICE READINESS", 11f, R.color.tas_primary, true))
        statusContent.addView(space(8))
        statusContent.addView(text(statusSummary(), 13f, R.color.tas_text))
        statusCard.addView(statusContent)
        root.addView(statusCard, matchWrap())
        root.addView(space(22))

        val devicesHeading = text("DEVICE CAPABILITY CENTERS", 11f, R.color.tas_primary, true)
        sectionAnchors[SECTION_DEVICES] = devicesHeading
        root.addView(devicesHeading)
        root.addView(space(8))
        root.addView(text(
            "Explore your phone's Bluetooth controller and Android hardware capabilities in dedicated, organized pages. Each page refreshes local device information on demand.",
            13f, R.color.tas_muted
        ))
        root.addView(space(10))
        root.addView(action("Bluetooth capability center") {
            startActivity(Intent(this, BluetoothCenterActivity::class.java))
        })
        root.addView(space(8))
        root.addView(action("Device intelligence") {
            startActivity(Intent(this, DeviceIntelligenceActivity::class.java))
        })
        root.addView(space(22))

        val updatesHeading = text("OFFICIAL APP UPDATES", 11f, R.color.tas_primary, true)
        sectionAnchors[SECTION_UPDATES] = updatesHeading
        root.addView(updatesHeading)
        root.addView(space(8))
        root.addView(text(
            "Check GitHub only when you choose. ThiefAlertSeQure downloads the published release APK, verifies its SHA-256 checksum, application ID, version and pinned signing certificate, then opens Android's installer. Android confirmation is required; a matching official update installs over the existing app and keeps its private app data.",
            13f, R.color.tas_muted
        ))
        root.addView(space(8))
        root.addView(action("Check for official updates") { checkForOfficialUpdate() })
        root.addView(space(22))

        val backgroundHeading = text("MANUFACTURER BACKGROUND PROTECTION", 11f, R.color.tas_primary, true)
        sectionAnchors[SECTION_BACKGROUND] = backgroundHeading
        root.addView(backgroundHeading)
        root.addView(space(8))
        root.addView(text(
            AndroidDeviceCompatibility.backgroundSettingsGuide(Build.MANUFACTURER, Build.BRAND),
            13f, R.color.tas_muted
        ))
        root.addView(space(10))
        renderAppLaunchManagementSection()
        addSystemSettingAction(
            "Open app battery/background settings",
            "Background and auto-start controls",
            AndroidDeviceCompatibility.backgroundSettingsGuide(Build.MANUFACTURER, Build.BRAND)
        ) { openAppBatterySettings() }
        addSystemSettingAction("Battery optimization — allow unrestricted", "Battery optimization", "Choose Unrestricted / Don't optimize for ThiefAlertSeQure if offered. Android 8–10 generally expose the battery-optimization list; Android 11+ may also show per-app battery controls. OEM battery managers can add separate auto-start/background controls. This reduces Doze restrictions but cannot prevent Force stop or guarantee the OEM keeps every process alive.") { requestIgnoreBatteryOptimization() }
        addSystemSettingAction("Lock app in Recent apps — instructions", "Recent-app lock", "Open Recents, find ThiefAlertSeQure, then use the app-card menu or manufacturer-specific swipe gesture to choose Lock / Keep open if available. This is an OEM convenience feature, not a security guarantee.") { showRecentAppsTutorial() }
        root.addView(space(22))

        val alarmPresentationHeading = text("ALARM PRESENTATION", 11f, R.color.tas_primary, true)
        sectionAnchors[SECTION_ALARM_DISPLAY] = alarmPresentationHeading
        root.addView(alarmPresentationHeading)
        root.addView(space(8))
        root.addView(text(
            "Choose whether the original full-screen HTML alarm presentation appears during an active alarm. This setting is independent of automatic device locking, which is managed under SCREEN LOCK & DEVICE ADMIN. Turning FSAA OFF does not disable charger monitoring, the single ten-second unplug grace period, alarm audio, CFA flash, haptics, or owner authentication. Android still controls full-screen notification eligibility.",
            13f, R.color.tas_muted
        ))
        val fullScreenAccessGranted = Build.VERSION.SDK_INT < 34 ||
            getSystemService(android.app.NotificationManager::class.java).canUseFullScreenIntent()
        val fsaaSwitch = Switch(this).apply {
            text = "FSAA lock-screen presentation"
            isChecked = AlarmPresentationSettings.isFsaaEnabled(this@SettingsActivity)
            contentDescription = "FSAA lock-screen presentation ON/OFF"
            var restoring = false
            setOnCheckedChangeListener { _, enabled ->
                if (restoring) return@setOnCheckedChangeListener
                if (!AlarmPresentationSettings.setFsaaEnabled(this@SettingsActivity, enabled)) {
                    restoring = true
                    isChecked = !enabled
                    restoring = false
                    android.widget.Toast.makeText(this@SettingsActivity, "Could not save FSAA presentation setting.", android.widget.Toast.LENGTH_LONG).show()
                } else {
                    if (ProtectionStore(this@SettingsActivity).read().mode == ProtectionMode.ALARM_TRIGGERED) {
                        runCatching {
                            ContextCompat.startForegroundService(
                                this@SettingsActivity,
                                Intent(this@SettingsActivity, AlarmService::class.java).setAction(AlarmService.ACTION_REFRESH_OUTPUTS)
                            )
                        }
                    }
                    render()
                }
            }
        }
        root.addView(fsaaSwitch, matchWrap())
        root.addView(space(6))
        val fsaaEnabled = AlarmPresentationSettings.isFsaaEnabled(this)
        val fsaaStateLabel = when {
            !fsaaEnabled -> "FSAA PRESENTATION: OFF • alarm notification remains available"
            fullScreenAccessGranted -> "FSAA PRESENTATION: ON • Android access available"
            else -> "FSAA PRESENTATION: ON • Android full-screen access required"
        }
        root.addView(text(fsaaStateLabel, 13f, R.color.tas_primary, true))
        root.addView(space(10))
        val soundsFlashHeading = text("ALARM FLASH ALERT", 11f, R.color.tas_primary, true)
        sectionAnchors[SECTION_SOUNDS_FLASH] = soundsFlashHeading
        sectionAnchors[SECTION_FLASH] = soundsFlashHeading
        root.addView(soundsFlashHeading)
        root.addView(space(6))
        root.addView(text(
            "When enabled, the rear camera LED pulses only while the theft alarm is latched, using the selected 1–100% speed and hardware-supported brightness. It uses Android's torch API without CAMERA permission and never captures photos or video. Actual output remains subject to device hardware, Android camera access, and thermal limits; alarm audio and haptics remain independent.",
            13f, R.color.tas_muted
        ))
        val flashEnabled = AlarmFlashSettings.isEnabled(this)
        val flashToggleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(6), dp(12), dp(6))
            addView(text("Camera Flash Alert", 15f, R.color.tas_text, true),
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(Switch(this@SettingsActivity).apply {
                isChecked = flashEnabled
                contentDescription = "Camera Flash Alert master ON/OFF"
                var restoring = false
                setOnCheckedChangeListener { _, enabled ->
                    if (restoring) return@setOnCheckedChangeListener
                    if (!AlarmFlashSettings.setEnabled(this@SettingsActivity, enabled)) {
                        restoring = true
                        isChecked = !enabled
                        restoring = false
                        android.widget.Toast.makeText(this@SettingsActivity, "Could not save CFA state. Previous state was restored.", android.widget.Toast.LENGTH_LONG).show()
                    } else {
                        LocalTamperHistory.record(this@SettingsActivity, "alarm_flash_enabled_changed", "CFA master state set to " + if (enabled) "ON" else "OFF")
                        stopFlashPreview()
                        refreshAlarmFlashSettings()
                    }
                }
            })
        }
        root.addView(flashToggleRow, matchWrap())
        root.addView(text("Persistent master ON/OFF. CFA runs only while the theft alarm is latched. Torch mode does not request camera permission and never captures photos or video.", 13f, R.color.tas_muted))
        root.addView(space(8))
        addFlashPercentControl("Flash speed", AlarmFlashPatternPolicy.speedPercent(this),
            "Left: 1% (slowest)    Right: 100% (fastest). Maximum cadence remains below 3 flashes per second.",
            save = { value ->
                val saved = AlarmFlashPatternPolicy.saveSpeedPercent(this, value)
                if (saved) {
                    LocalTamperHistory.record(this, "alarm_flash_speed_changed", "CFA speed set to " + value + "%")
                    stopFlashPreview()
                    refreshAlarmFlashSettings()
                }
                saved
            })
        root.addView(space(8))
        val flashHardware = AlarmFlashController.hardwareStatus(this)
        val defaultStrengthPercent = AlarmFlashPatternPolicy.percentForTorchStrength(flashHardware.defaultStrength, flashHardware.maximumStrength)
        val savedStrengthPercent = AlarmFlashPatternPolicy.strengthPercent(this, defaultStrengthPercent)
        val brightnessSupported = flashHardware.available && flashHardware.strengthControlSupported
        val brightnessUnavailable = !flashHardware.available
        addFlashPercentControl(
            when {
                brightnessUnavailable -> "Flash brightness (unavailable)"
                brightnessSupported -> "Flash brightness"
                else -> "Flash brightness (not applied)"
            },
            savedStrengthPercent,
            when {
                brightnessUnavailable ->
                    "Left: 1%    Right: 100%. Disabled: no camera LED/torch hardware was detected on this device."
                brightnessSupported ->
                    "Left: 1% (lowest hardware level)    Right: 100% (maximum hardware level)."
                else ->
                    "Left: 1%    Right: 100%. Disabled: this device does not expose adjustable torch strength; actual output remains at the hardware default."
            },
            enabled = brightnessSupported,
            save = { value ->
                val saved = AlarmFlashPatternPolicy.saveStrengthPercent(this, value)
                if (saved) {
                    LocalTamperHistory.record(this, "alarm_flash_strength_changed", "CFA requested hardware torch strength set to " + value + "%")
                    stopFlashPreview()
                    refreshAlarmFlashSettings()
                }
                saved
            }
        )
        if (brightnessUnavailable) {
            root.addView(text(
                "No camera LED/torch hardware was detected. CFA cannot produce a flash alert on this device; alarm audio and haptics remain independent.",
                12f, R.color.tas_muted
            ))
        } else if (!brightnessSupported) {
            root.addView(text(
                "Brightness adjustment is unsupported on this device. The saved percentage is a preference only and is NOT applied; CFA uses the real hardware default. Speed and ON/OFF remain available.",
                12f, R.color.tas_muted
            ))
        }
        root.addView(space(8))
        root.addView(action("Preview configured Camera Flash Alert (5 seconds)") { previewFlashPattern() })
        root.addView(space(6))
        root.addView(action("Check camera flash hardware availability") { checkFlashHardware() })
        root.addView(space(22))

        val moreHeading = text("SYSTEM ACCESS & PERMISSIONS", 11f, R.color.tas_primary, true)
        sectionAnchors[SECTION_MORE] = moreHeading
        sectionAnchors[SECTION_SYSTEM] = moreHeading
        root.addView(moreHeading)
        root.addView(space(10))
        val notificationsHeading = text("NOTIFICATIONS & CHANNELS", 11f, R.color.tas_primary, true)
        sectionAnchors[SECTION_NOTIFICATIONS] = notificationsHeading
        root.addView(notificationsHeading)
        root.addView(space(6))
        addSystemSettingAction("Grant notifications permission", "Notifications", "Android 13 (API 33)+ asks for notification permission at runtime. If denied, open App info → Notifications and enable it. Android 8–12 uses per-app notification controls without this runtime prompt. Verify the Anti-theft alarm channel is enabled and allowed to appear on the lock screen.") { requestNotifications() }
        val alarmAccessHeading = text("ALARM SCHEDULING", 11f, R.color.tas_primary, true)
        sectionAnchors[SECTION_ALARM_ACCESS] = alarmAccessHeading
        root.addView(alarmAccessHeading)
        root.addView(space(6))
        addSystemSettingAction("Alarms & reminders / exact alarm access", "Exact alarms", "Android 12 (API 31)+ exposes special Alarms & reminders access. Allow ThiefAlertSeQure if listed. Android 8–11 does not expose this special access. Without it, countdown delivery may use fallback scheduling and can be delayed.") { openExactAlarmSettings() }
        val appPermissionsHeading = text("APP PERMISSIONS", 11f, R.color.tas_primary, true)
        sectionAnchors[SECTION_APP_PERMISSIONS] = appPermissionsHeading
        root.addView(appPermissionsHeading)
        root.addView(space(6))
        addSystemSettingAction("All app permissions and app information", "App permissions", "Open App info → Permissions and review only permissions requested by this build. The local charger-alarm core does not need contacts, microphone, or SMS. Optional CAMERA permission is requested only after you explicitly enable front-camera photo evidence; photos may be attempted after failed in-app BiometricPrompt matches while the app is visibly resumed and after successful owner authentication; incorrect device PIN/pattern/password attempts are queued through Device Admin watch-login and captured only after the app becomes visible again. Android shows its camera privacy indicator. The optional flashlight uses Android's torch API without opening the camera and does not capture images. Optional coarse/fine location permission is requested only after you explicitly choose a one-shot location snapshot; no background tracking is used. The optional trusted Bluetooth separation alert requests Bluetooth Connect access only when you choose a paired device; it does not scan for nearby devices. Internet access is used only when you manually check for official GitHub updates; the app does not upload protection data. Do not grant unrelated permissions.") { openAppInfo() }
        addSystemSettingAction("App notification channels and settings", "App notifications", "This opens ThiefAlertSeQure's own notification settings. Enable app notifications and the Anti-theft alarm channel. Android 8+ uses channels; Android 13+ also requires app-level notification permission.") { open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)) }
        val backgroundSystemHeading = text("BACKGROUND & DND", 11f, R.color.tas_primary, true)
        sectionAnchors[SECTION_BACKGROUND_SYSTEM] = backgroundSystemHeading
        root.addView(backgroundSystemHeading)
        root.addView(space(6))
        addSystemSettingAction("Battery and background restrictions", "Background activity", "Review ThiefAlertSeQure battery usage and select Unrestricted / Allow background activity where available. Android 8+ applies background execution limits; Android 9+ adds stricter standby behavior; Android 12+ exposes additional battery controls; Android 13–15 may apply OEM restrictions. Keep the persistent protection notification enabled. No setting overrides Force stop.") { openBatterySettings() }
        addSystemSettingAction("Do Not Disturb settings", "Do Not Disturb", "Review DND mode, schedules, and permitted alarm interruptions. The alarm uses Android alarm audio usage, but DND policy, silent mode, and OEM behavior can still affect audible output. Allow alarms during DND if you require alarm audio to remain audible.") { openDndSettings() }
        if (AlarmPresentationSettings.isFsaaEnabled(this)) {
            addSystemSettingAction("Android full-screen intent access (system permission)", "Full-screen intent permission",
                "When FSAA is ON, Android 14+ may require separate full-screen intent access. If Android denies it, the ongoing alarm notification and independently enabled sound/flash still operate; the single countdown and optional device lock remain independent.") { openFullScreenIntentSettings() }
        } else {
            root.addView(text("FSAA is OFF. Full-screen intent access is not required until you enable FSAA in Alarm Display settings.", 12f, getColor(R.color.tas_muted), false))
        }
        val securityHeading = text("SCREEN LOCK & DEVICE ADMIN", 11f, R.color.tas_primary, true)
        sectionAnchors[SECTION_SECURITY] = securityHeading
        root.addView(securityHeading)
        root.addView(space(6))
        addSystemSettingAction("Secure lock screen settings", "Secure device lock",
            "Set a PIN, pattern, or password in Android Security settings. ThiefAlertSeQure can request the keyguard through the optional active Device Administrator, but it cannot create or read your credential. Keep a secure screen lock configured for owner authentication.") { open(Intent(Settings.ACTION_SECURITY_SETTINGS)) }
        addSystemSettingAction("Enable automatic alarm screen lock", "Device Administrator",
            "This opens Android's explicit Device Administrator consent screen. Activate ThiefAlertSeQure only if you want it to call lockNow() when the theft alarm starts. Android may show a warning because the app can lock the screen. You can deactivate it later in Android Security settings. This is not Device Owner enrollment and does not provide kiosk-level control.") { requestDeviceAdministrator() }
        root.addView(space(8))
        root.addView(text("Automatic screen lock", 14f, R.color.tas_text, true))
        root.addView(text("When enabled, the device is locked as the alarm begins. This is separate from FSAA presentation. Android Device Administrator activation is also required.", 13f, R.color.tas_muted))
        val autoLockSwitch = Switch(this).apply {
            text = "Automatic screen lock (Device Admin required)"
            isChecked = AlarmPresentationSettings.isAutomaticScreenLockEnabled(this@SettingsActivity)
            contentDescription = "Automatic screen lock ON/OFF"
            var restoring = false
            setOnCheckedChangeListener { _, enabled ->
                if (restoring) return@setOnCheckedChangeListener
                if (!AlarmPresentationSettings.setAutomaticScreenLockEnabled(this@SettingsActivity, enabled)) {
                    restoring = true
                    isChecked = !enabled
                    restoring = false
                    android.widget.Toast.makeText(this@SettingsActivity, "Could not save automatic screen-lock setting.", android.widget.Toast.LENGTH_LONG).show()
                } else {
                    render()
                }
            }
        }
        root.addView(autoLockSwitch, matchWrap())
        val autoLockEnabled = AlarmPresentationSettings.isAutomaticScreenLockEnabled(this)
        val deviceAdminActive = getSystemService(android.app.admin.DevicePolicyManager::class.java)
            .isAdminActive(ComponentName(this, ThiefAlertAdminReceiver::class.java))
        val autoLockStateLabel = when {
            !autoLockEnabled -> "AUTOMATIC SCREEN LOCK: OFF"
            deviceAdminActive -> "AUTOMATIC SCREEN LOCK: ON"
            else -> "AUTOMATIC SCREEN LOCK: ON • Device Admin activation required"
        }
        root.addView(text(autoLockStateLabel, 13f, R.color.tas_primary, true))
        val audioSettingsHeading = text("ALARM VOLUME", 11f, R.color.tas_primary, true)
        sectionAnchors[SECTION_AUDIO] = audioSettingsHeading
        root.addView(audioSettingsHeading)
        root.addView(space(6))
        addSystemSettingAction("Alarm volume and sound settings", "Alarm volume",
            "Set the device alarm stream to an audible level and review silent/DND policies. During an active theft alarm, the app saves the previous alarm volume and repeatedly requests the maximum alarm-stream level. Android/OEM policy, fixed-volume hardware, Bluetooth routing, and external audio devices can still limit output.") { open(Intent(Settings.ACTION_SOUND_SETTINGS)) }
        root.addView(space(22))

        val soundsHeading = text("BUILT-IN DEFAULT + OPTIONAL CUSTOM ALARM SOUNDS", 11f, R.color.tas_primary, true)
        sectionAnchors[SECTION_SOUNDS] = soundsHeading
        root.addView(soundsHeading)
        root.addView(space(8))
        root.addView(text(
            "The packaged ThiefAlertSeQure alarm is the default and loops while an alarm is active. You can optionally choose a custom main alarm to override it. File access is limited to the file or folder you select.",
            13f, R.color.tas_muted
        ))
        root.addView(space(8))
        val primarySoundSwitch = Switch(this).apply {
            text = "Main alarm sound"
            isChecked = AlarmSoundStore.isAlarmSoundEnabled(this@SettingsActivity)
            contentDescription = "Main alarm sound ON/OFF"
            var restoring = false
            setOnCheckedChangeListener { _, enabled ->
                if (restoring) return@setOnCheckedChangeListener
                if (!AlarmSoundStore.setAlarmSoundEnabled(this@SettingsActivity, enabled)) {
                    restoring = true
                    isChecked = !enabled
                    restoring = false
                    android.widget.Toast.makeText(this@SettingsActivity, "Could not save the main alarm sound setting.", android.widget.Toast.LENGTH_LONG).show()
                } else {
                    if (ProtectionStore(this@SettingsActivity).read().mode == ProtectionMode.ALARM_TRIGGERED) {
                        runCatching {
                            ContextCompat.startForegroundService(
                                this@SettingsActivity,
                                Intent(this@SettingsActivity, AlarmService::class.java).setAction(AlarmService.ACTION_REFRESH_OUTPUTS)
                            )
                        }
                    }
                    render()
                }
            }
        }
        root.addView(primarySoundSwitch, matchWrap())
        root.addView(text("This switch controls only the primary alarm audio. FSAA, CFA flash, haptics, and the optional secondary alert remain independent.", 12f, R.color.tas_muted))
        root.addView(space(6))
        root.addView(text("Built-in alarm tone: " + AlarmSoundStore.selectedBuiltInPreset(this).label, 13f, R.color.tas_text))
        root.addView(action("Change built-in alarm tone (5 presets + packaged default)") {
            val selected = AlarmSoundStore.selectNextBuiltInPreset(this)
            android.widget.Toast.makeText(this, "Built-in alarm tone: " + selected.label + ". Applies to the next alarm.", android.widget.Toast.LENGTH_LONG).show()
            render()
        })
        root.addView(text("A custom main alarm file takes priority over this built-in tone selection. Clear the custom file to use the selected built-in tone.", 12f, R.color.tas_muted))
        root.addView(text("Main alarm: " + AlarmSoundStore.displayName(this, AlarmSoundStore.ALARM), 13f, R.color.tas_text))
        root.addView(action("Use built-in default alarm (clear custom override)") {
            val cleared = AlarmSoundStore.clear(this, AlarmSoundStore.ALARM)
            android.widget.Toast.makeText(
                this,
                if (cleared) "Built-in default alarm selected." else "Could not save the sound reset. The previous selection was retained.",
                android.widget.Toast.LENGTH_LONG
            ).show()
            render()
        })
        root.addView(action("Choose custom main alarm audio file") {
            soundSlot = AlarmSoundStore.ALARM
            pickSoundFile.launch(arrayOf("audio/*"))
        })
        root.addView(action("Search a folder and its subfolders for alarm audio") {
            soundSlot = AlarmSoundStore.ALARM
            pickSoundFolder.launch(null)
        })
        root.addView(action("Preview selected main alarm") { previewSound(AlarmSoundStore.ALARM) })
        root.addView(space(6))
        val secondarySoundHeading = text("SECONDARY ALERT AUDIO", 11f, R.color.tas_primary, true)
        sectionAnchors[SECTION_SECONDARY_SOUND] = secondarySoundHeading
        root.addView(secondarySoundHeading)
        root.addView(space(6))
        root.addView(text("Secondary alert: " + AlarmSoundStore.displayName(this, AlarmSoundStore.ALERT), 13f, R.color.tas_text))
        root.addView(action("Choose secondary alert audio file") {
            soundSlot = AlarmSoundStore.ALERT
            pickSoundFile.launch(arrayOf("audio/*"))
        })
        root.addView(action("Search a folder and its subfolders for alert audio") {
            soundSlot = AlarmSoundStore.ALERT
            pickSoundFolder.launch(null)
        })
        root.addView(action("Preview selected secondary alert") { previewSound(AlarmSoundStore.ALERT) })
        root.addView(action("Stop audio preview") { stopPreview() })
        root.addView(space(6))
        val secondaryEnabled = AlarmSoundStore.isSecondaryAlarmEnabled(this)
        root.addView(action("Persistent secondary theft alarm: ${if (secondaryEnabled) "ON" else "OFF"}") {
            val enable = !AlarmSoundStore.isSecondaryAlarmEnabled(this)
            if (enable && AlarmSoundStore.uri(this, AlarmSoundStore.ALERT) == null) {
                android.widget.Toast.makeText(this, "Choose a secondary alert audio file before enabling the persistent secondary alarm.", android.widget.Toast.LENGTH_LONG).show()
            } else if (AlarmSoundStore.setSecondaryAlarmEnabled(this, enable)) {
                if (ProtectionStore(this).read().mode == ProtectionMode.ALARM_TRIGGERED) {
                    runCatching {
                        ContextCompat.startForegroundService(
                            this, Intent(this, AlarmService::class.java).setAction(AlarmService.ACTION_REFRESH_OUTPUTS)
                        )
                    }
                }
                render()
            } else {
                android.widget.Toast.makeText(this, "Could not save the secondary alarm setting.", android.widget.Toast.LENGTH_LONG).show()
            }
        })
        root.addView(space(6))
        val hapticsHeading = text("HAPTIC FEEDBACK", 11f, R.color.tas_primary, true)
        sectionAnchors[SECTION_HAPTICS] = hapticsHeading
        root.addView(hapticsHeading)
        root.addView(space(6))
        val hapticsEnabled = AlarmHapticsPolicy.isEnabled(this)
        root.addView(action("Independent repeating vibration: ${if (hapticsEnabled) "ON" else "OFF"}") {
            val enabled = !AlarmHapticsPolicy.isEnabled(this)
            if (AlarmHapticsPolicy.setEnabled(this, enabled)) {
                if (ProtectionStore(this).read().mode == ProtectionMode.ALARM_TRIGGERED) {
                    runCatching {
                        ContextCompat.startForegroundService(
                            this, Intent(this, AlarmService::class.java).setAction(AlarmService.ACTION_REFRESH_OUTPUTS)
                        )
                    }
                }
                render()
            }
        })
        root.addView(space(6))
        val hapticPattern = AlarmHapticsPolicy.readPattern(this)
        root.addView(action("Vibration pattern: ${hapticPattern.label} (tap to cycle)") {
            val next = AlarmHapticsPolicy.nextPattern(this)
            if (next != hapticPattern && ProtectionStore(this).read().mode == ProtectionMode.ALARM_TRIGGERED) {
                runCatching {
                    ContextCompat.startForegroundService(
                        this, Intent(this, AlarmService::class.java).setAction(AlarmService.ACTION_REFRESH_OUTPUTS)
                    )
                }
            }
            render()
        })
        root.addView(space(6))
        root.addView(text(
            "The main alarm selection drives the primary theft alarm. When enabled and configured, the secondary selection loops independently until the alarm is stopped. It is also used for the optional battery-threshold alert. Vibration has its own independent enable and pattern controls.",
            12f, R.color.tas_muted
        ))
        root.addView(space(18))
        val monitorHeading = text("BACKGROUND PROTECTION MONITOR", 11f, R.color.tas_primary, true)
        sectionAnchors[SECTION_MONITOR] = monitorHeading
        root.addView(monitorHeading)
        root.addView(space(8))
        root.addView(text(
            "The charger-protection monitor is enabled by default and must remain running to detect plug/unplug events while the app is closed. Its persistent notification stays visible; the independent motion alarm is OFF by default and can trigger while charging if explicitly enabled. Battery-threshold alerts are optional. You can disable monitoring, but automatic charger detection will stop. Android and device manufacturers may still stop it.",
            13f, R.color.tas_muted
        ))
        val monitorPrefs = getSharedPreferences(ProtectionMonitorService.PREFS, MODE_PRIVATE)
        val monitorEnabled = SafePreferences.boolean(monitorPrefs, ProtectionMonitorService.KEY_ENABLED, ProtectionMonitorPolicy.DEFAULT_ENABLED)
        root.addView(action(if (monitorEnabled) "Disable background monitoring" else "Enable background monitoring") {
            val enabled = !SafePreferences.boolean(monitorPrefs, ProtectionMonitorService.KEY_ENABLED, ProtectionMonitorPolicy.DEFAULT_ENABLED)
            if (!monitorPrefs.edit().putBoolean(ProtectionMonitorService.KEY_ENABLED, enabled).commit()) {
                android.widget.Toast.makeText(this, "Android did not confirm the monitoring setting. No service or protection state was changed.", android.widget.Toast.LENGTH_LONG).show()
                render()
                return@action
            }
            val state = ProtectionStore(this).read()
            if (enabled && state.mode != ProtectionMode.ALARM_TRIGGERED) {
                PowerTransitionCoordinator.resetBaselineToCurrentPower(
                    this, "Owner re-enabled background monitoring"
                )
                runCatching {
                    ContextCompat.startForegroundService(this, Intent(this, ProtectionMonitorService::class.java))
                }.onFailure {
                    android.widget.Toast.makeText(this, "Monitor could not start: ${it.message}", android.widget.Toast.LENGTH_LONG).show()
                }
            } else if (!enabled) {
                // The service owns durable disarm, deadline cleanup and latched-alarm preservation.
                // Do not stop it directly: it retries if the protection-state commit fails.
                runCatching {
                    startService(
                        Intent(this, ProtectionMonitorService::class.java)
                            .setAction(ProtectionMonitorService.ACTION_STOP)
                            // The OFF preference was committed above; this lets the service
                            // reject this request if a newer owner action re-enables monitoring.
                            .putExtra(ProtectionMonitorService.EXTRA_STOP_PREFERENCE_COMMITTED, true)
                            .putExtra(ProtectionMonitorService.EXTRA_STOP_PREFERENCE_COMMITTED, true)
                    )
                }.onFailure {
                    android.widget.Toast.makeText(this, "Monitor stop could not be requested: ${it.message}", android.widget.Toast.LENGTH_LONG).show()
                }
            } else {
                android.widget.Toast.makeText(this, "Monitoring will resume after owner authentication.", android.widget.Toast.LENGTH_LONG).show()
            }
            render()
        })
        val motionHeading = text("MOTION ALERT", 11f, R.color.tas_primary, true)
        sectionAnchors[SECTION_MOTION] = motionHeading
        root.addView(motionHeading)
        root.addView(space(6))
        val motionEnabled = SafePreferences.boolean(monitorPrefs, ProtectionMonitorService.KEY_MOTION_ENABLED, ProtectionMonitorPolicy.DEFAULT_MOTION_ENABLED)
        root.addView(action("Independent motion alarm: ${if (motionEnabled) "ON" else "OFF"}") {
            val enabled = !SafePreferences.boolean(monitorPrefs, ProtectionMonitorService.KEY_MOTION_ENABLED, ProtectionMonitorPolicy.DEFAULT_MOTION_ENABLED)
            monitorPrefs.edit().putBoolean(ProtectionMonitorService.KEY_MOTION_ENABLED, enabled).apply()
            sendBroadcast(Intent(ProtectionMonitorService.ACTION_REFRESH).setPackage(packageName))
            render()
        })
        root.addView(text(
            "Motion is a separate alarm source and can trigger while the charger is still connected. Leave it OFF for charger-removal-only protection.",
            12f, R.color.tas_muted
        ))
        root.addView(space(18))
        val sensitivity = MotionSensitivity.fromStored(
            SafePreferences.string(monitorPrefs, ProtectionMonitorService.KEY_SENSITIVITY, MotionSensitivity.MEDIUM.name)
        )
        root.addView(action("Motion sensitivity (when enabled): ${sensitivity.name.lowercase()}") {
            val choices = MotionSensitivity.values().map { it.name.lowercase() }.toTypedArray()
            MaterialAlertDialogBuilder(this)
                .setTitle("Motion sensitivity")
                .setSingleChoiceItems(choices, MotionSensitivity.values().indexOf(sensitivity)) { dialog, which ->
                    monitorPrefs.edit().putString(ProtectionMonitorService.KEY_SENSITIVITY, MotionSensitivity.values()[which].name).apply()
                    dialog.dismiss()
                    render()
                }
                .setNegativeButton("Cancel", null)
                .showThemed(this)
        })
        val batteryHeading = text("BATTERY ALERT", 11f, R.color.tas_primary, true)
        sectionAnchors[SECTION_BATTERY] = batteryHeading
        root.addView(batteryHeading)
        root.addView(space(6))
        val batteryAlertEnabled = SafePreferences.boolean(monitorPrefs, ProtectionMonitorService.KEY_BATTERY_ALERT_ENABLED, false)
        root.addView(action("Battery threshold alert: ${if (batteryAlertEnabled) "ON" else "OFF"}") {
            val enabled = !batteryAlertEnabled
            val batteryAlertEdit = monitorPrefs.edit()
                .putBoolean(ProtectionMonitorService.KEY_BATTERY_ALERT_ENABLED, enabled)
            if (enabled) batteryAlertEdit.putBoolean(ProtectionMonitorService.KEY_ENABLED, true)
            if (!batteryAlertEdit.commit()) {
                android.widget.Toast.makeText(this, "Android did not confirm the battery-alert setting. No service state was changed.", android.widget.Toast.LENGTH_LONG).show()
                render()
                return@action
            }
            if (enabled) {
                if (ProtectionStore(this).read().mode != ProtectionMode.ALARM_TRIGGERED) {
                    PowerTransitionCoordinator.resetBaselineToCurrentPower(
                        this, "Battery threshold alert enabled background monitoring"
                    )
                    runCatching {
                        ContextCompat.startForegroundService(this, Intent(this, ProtectionMonitorService::class.java))
                    }.onFailure {
                        android.widget.Toast.makeText(this, "Battery monitor could not start: ${it.message}", android.widget.Toast.LENGTH_LONG).show()
                    }
                }
            }
            render()
        })
        val threshold = SafePreferences.int(monitorPrefs, ProtectionMonitorService.KEY_BATTERY_THRESHOLD, 80)
        root.addView(action("Battery alert threshold: ${threshold}%") {
            val choices = arrayOf("80%", "85%", "90%", "95%", "100%")
            val values = intArrayOf(80, 85, 90, 95, 100)
            MaterialAlertDialogBuilder(this)
                .setTitle("Battery alert threshold")
                .setSingleChoiceItems(choices, values.indexOf(threshold).coerceAtLeast(0)) { dialog, which ->
                    monitorPrefs.edit().putInt(ProtectionMonitorService.KEY_BATTERY_THRESHOLD, values[which]).apply()
                    dialog.dismiss()
                    render()
                }
                .setNegativeButton("Cancel", null)
                .showThemed(this)
        })
        root.addView(space(22))

        val tamperHeading = text("LOCAL TAMPER HISTORY", 11f, R.color.tas_primary, true)
        sectionAnchors[SECTION_TAMPER_HISTORY] = tamperHeading
        sectionAnchors[SECTION_HISTORY] = tamperHeading
        root.addView(tamperHeading)
        root.addView(space(8))
        val localHistoryCount = if (LocalTamperHistory.verifyIntegrity(this)) LocalTamperHistory.read(this, 100).size else -1
        root.addView(text(
            if (localHistoryCount >= 0) "$localHistoryCount encrypted local events • authentication required to view details"
            else "Encrypted local history integrity check failed • data preserved",
            12f, R.color.tas_muted
        ))
        root.addView(action("Open protected local tamper history") {
            startActivity(Intent(this, LocalTamperHistoryActivity::class.java))
        })
        root.addView(space(10))
        val evidenceHeading = text("ENCRYPTED EVIDENCE VAULT", 11f, R.color.tas_primary, true)
        sectionAnchors[SECTION_EVIDENCE] = evidenceHeading
        root.addView(evidenceHeading)
        root.addView(space(6))
        val cameraEvidenceEnabled = CameraEvidenceCapture.isEnabled(this)
        val cameraPermissionGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        val frontCameraAvailable = packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_FRONT)
        val cameraEvidenceCount = runCatching { CameraEvidenceVault.entries(this).size }.getOrDefault(0)
        val evidenceStatus = text(
            "Front-camera photo evidence: ${when { !frontCameraAvailable -> "UNSUPPORTED"; cameraEvidenceEnabled && cameraPermissionGranted -> "ON"; cameraEvidenceEnabled -> "NEEDS CAMERA PERMISSION"; else -> "OFF" }} • $cameraEvidenceCount encrypted photos • integrity ${cameraEvidenceIntegrityResult?.let { if (it) "VERIFIED" else "FAILED / UNKNOWN" } ?: "CHECKING"}",
            12f, R.color.tas_muted
        )
        cameraEvidenceIntegrityLabel = evidenceStatus
        root.addView(evidenceStatus)
        if (!cameraEvidenceIntegrityCheckRunning &&
            (cameraEvidenceIntegrityResult == null || System.currentTimeMillis() - cameraEvidenceIntegrityCheckedAt > 60_000L)
        ) {
            cameraEvidenceIntegrityCheckRunning = true
            runCatching {
                ioExecutor.execute {
                    val healthy = runCatching { CameraEvidenceVault.verifyIntegrity(this) }.getOrDefault(false)
                    runOnUiThread {
                        cameraEvidenceIntegrityCheckRunning = false
                        cameraEvidenceIntegrityResult = healthy
                        cameraEvidenceIntegrityCheckedAt = System.currentTimeMillis()
                        cameraEvidenceIntegrityLabel?.let { label ->
                            val current = label.text.toString().substringBefore(" • integrity")
                            label.text = "$current • integrity ${if (healthy) "VERIFIED" else "FAILED / UNKNOWN"}"
                        }
                    }
                }
            }.onFailure {
                cameraEvidenceIntegrityCheckRunning = false
            }
        }
        root.addView(action("Front-camera evidence after authentication attempts: ${if (cameraEvidenceEnabled && cameraPermissionGranted) "ON" else "OFF / NEEDS SETUP"}") {
            if (cameraEvidenceEnabled && cameraPermissionGranted) {
                MaterialAlertDialogBuilder(this)
                    .setTitle("Disable front-camera evidence?")
                    .setMessage("No new photos will be captured after failed or successful authentication events. Existing encrypted photos remain until you delete them.")
                    .setNegativeButton("Keep enabled", null)
                    .setPositiveButton("Disable") { _, _ ->
                        if (CameraEvidenceCapture.setEnabled(this, false)) {
                            LocalTamperHistory.record(this, "camera_evidence_opt_out", "Owner disabled front-camera photo evidence")
                        } else {
                            android.widget.Toast.makeText(this, "Could not save the setting; front-camera evidence may still be enabled.", android.widget.Toast.LENGTH_LONG).show()
                        }
                        render()
                    }.showThemed(this)
            } else {
                MaterialAlertDialogBuilder(this)
                    .setTitle("Enable front-camera photo evidence?")
                    .setMessage("After successful owner authentication, ThiefAlertSeQure takes one front-camera still while the app is visible. It also attempts a still after a failed in-app BiometricPrompt match while the authentication Activity remains visibly active. Incorrect Android device PIN/pattern/password attempts are detected through the Device Admin watch-login callback; because Android blocks background camera access while Keyguard owns the screen, that photo is queued and attempted only after the app becomes visible again. Device Admin must be active for device-credential failure callbacks. Cancelled prompts are not treated as failures. Android shows its camera privacy indicator. CAMERA permission is requested only after you choose Enable. The camera selects the largest JPEG output reported by the front camera and applies bounded high-quality compression for local storage. Photos use Android Keystore AES-GCM encryption, stay on this device for up to 30 days (maximum 20 photos, 5 MiB each), and can be viewed, exported or deleted. No background camera service, microphone, or cloud upload is used. If camera access is unavailable, authentication and alarm behavior remain unchanged.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Enable") { _, _ ->
                        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_FRONT)) {
                            android.widget.Toast.makeText(this, "This device does not report front-facing camera hardware; no permission was requested.", android.widget.Toast.LENGTH_LONG).show()
                        } else if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                            if (CameraEvidenceCapture.setEnabled(this, true)) {
                                LocalTamperHistory.record(this, "camera_evidence_opted_in", "Owner enabled front-camera photo evidence")
                            } else {
                                android.widget.Toast.makeText(this, "Could not save the setting; front-camera evidence remains OFF.", android.widget.Toast.LENGTH_LONG).show()
                            }
                            render()
                        } else {
                            requestCameraEvidencePermission.launch(Manifest.permission.CAMERA)
                        }
                    }.showThemed(this)
            }
        })
        root.addView(action("Review / view / export front-camera photos ($cameraEvidenceCount)") {
            showCameraEvidenceArchive()
        })
        root.addView(action("Delete all front-camera photos") {
            if (cameraEvidenceCount == 0) {
                android.widget.Toast.makeText(this, "No front-camera photos are stored.", android.widget.Toast.LENGTH_SHORT).show()
            } else {
                MaterialAlertDialogBuilder(this)
                    .setTitle("Delete all front-camera photos?")
                    .setMessage("This permanently deletes every encrypted front-camera photo stored by ThiefAlertSeQure. It does not change the owner-authentication setting or event metadata.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Delete all") { _, _ ->
                        val deleted = runCatching { CameraEvidenceVault.deleteAll(this) }.getOrDefault(false)
                        LocalEvidenceVault.recordAsync(this, "camera_evidence_deleted", "Owner deleted all front-camera photo evidence; success=$deleted")
                        android.widget.Toast.makeText(this, if (deleted) "Front-camera photos deleted." else "Photo deletion could not be confirmed.", android.widget.Toast.LENGTH_LONG).show()
                        render()
                    }.showThemed(this)
            }
        })
        root.addView(space(8))
        val evidenceEntries = LocalEvidenceVault.read(this, 100)
        root.addView(text(
            "${evidenceEntries.size} encrypted local event records • 30-day retention • no cloud upload",
            12f, R.color.tas_muted
        ))
        root.addView(space(6))
        root.addView(action("Open protected history and integrity details") {
            startActivity(Intent(this, LocalTamperHistoryActivity::class.java))
        })
        val backupHeading = text("BACKUP & RESTORE", 11f, R.color.tas_primary, true)
        sectionAnchors[SECTION_BACKUP] = backupHeading
        root.addView(backupHeading)
        root.addView(space(6))
        root.addView(action("Export encrypted evidence backup") {
            exportEvidenceBackup.launch("ThiefAlertSeQure-evidence-backup.tasbackup")
        })
        root.addView(action("Restore encrypted evidence backup") {
            MaterialAlertDialogBuilder(this)
                .setTitle("Replace local evidence archive?")
                .setMessage("Restore replaces the current encrypted evidence vault with records from the selected backup. The file must be a valid ThiefAlertSeQure backup and you must know its password. Existing local evidence will be replaced only after successful decryption and integrity validation.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Choose backup") { _, _ -> importEvidenceBackup.launch(arrayOf("application/octet-stream", "*/*")) }
                .showThemed(this)
        })
        root.addView(space(14))
        root.addView(text("ENCRYPTED CONFIGURATION BACKUP", 11f, R.color.tas_primary, true))
        root.addView(space(6))
        root.addView(text(
            "Backs up allowlisted owner settings with password-derived AES-GCM encryption. It excludes authentication secrets, protection/alarm state, Device Owner policies, permission grants, Bluetooth identities, custom audio URI grants and the secondary-audio toggle, and the separate evidence vault.",
            12f, R.color.tas_muted
        ))
        root.addView(action("Export encrypted app configuration") {
            exportConfigurationBackup.launch("ThiefAlertSeQure-configuration.tascfg")
        })
        root.addView(action("Restore encrypted app configuration") {
            MaterialAlertDialogBuilder(this)
                .setTitle("Restore owner settings?")
                .setMessage("This restores only supported app preferences. It does not restore authentication secrets, permissions, evidence, custom audio files, Bluetooth device identities, or the active protection/alarm state. Existing settings are retained if validation or a write fails.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Choose backup") { _, _ -> importConfigurationBackup.launch(arrayOf("application/octet-stream", "*/*")) }
                .showThemed(this)
        })
        val locationHeading = text("LOCATION SNAPSHOTS", 11f, R.color.tas_primary, true)
        sectionAnchors[SECTION_LOCATION] = locationHeading
        root.addView(locationHeading)
        root.addView(space(6))
        root.addView(action("Save last-known GPS location (optional, owner-requested)") {
            MaterialAlertDialogBuilder(this)
                .setTitle("Save a location snapshot?")
                .setMessage("Only after you grant location permission, the app reads one cached Android location fix and saves its coordinates, provider, accuracy, and fix age into the encrypted local evidence vault. No background tracking, continuous updates, cloud upload, or automatic location capture occurs. A cached fix may be old or unavailable.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Continue") { _, _ ->
                    if (EvidenceLocationCapture.hasPermission(this)) {
                        saveLastKnownEvidenceLocation()
                    } else {
                        requestEvidenceLocation.launch(arrayOf(
                            Manifest.permission.ACCESS_COARSE_LOCATION,
                            Manifest.permission.ACCESS_FINE_LOCATION
                        ))
                    }
                }.showThemed(this)
        })
        root.addView(action("Request current GPS/network location (one time, owner-requested)") {
            MaterialAlertDialogBuilder(this)
                .setTitle("Request a current location?")
                .setMessage("After you approve, Android is asked for one current GPS or network location fix. The request times out after 20 seconds. The result, its age, accuracy and provider are saved only to the encrypted local evidence vault. This does not enable background tracking or automatic location capture.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Request once") { _, _ ->
                    if (EvidenceLocationCapture.hasPermission(this)) {
                        requestFreshEvidenceLocation()
                    } else {
                        requestCurrentEvidenceLocation.launch(arrayOf(
                            Manifest.permission.ACCESS_COARSE_LOCATION,
                            Manifest.permission.ACCESS_FINE_LOCATION
                        ))
                    }
                }.showThemed(this)
        })
        root.addView(text(
            "The encrypted archive contains app-observed event metadata and only the location snapshots you explicitly request. Optional front-camera photos are stored separately in an AES-GCM encrypted local vault after explicit opt-in; failed in-app BiometricPrompt matches may trigger a still, and failed device credentials are queued for a still after the app becomes visible. No microphone recordings, PINs, passwords, or biometric material are stored.",
            12f, R.color.tas_muted
        ))
        root.addView(space(22))

        addBypassChargingSection()

        val privacyHeading = text("PRIVACY & DATA", 11f, R.color.tas_primary, true)
        sectionAnchors[SECTION_PRIVACY] = privacyHeading
        root.addView(privacyHeading)
        root.addView(space(10))
        root.addView(text(
            "No account, analytics, advertising SDK, or app backend is used. Internet access is used only when you manually check for an official GitHub release and download its APK; protection state and personal data are not uploaded. The optional alarm flashlight uses Android's torch API without opening the camera. Separately, optional front-camera photo evidence requires an explicit Settings opt-in and CAMERA permission; it may capture after failed in-app BiometricPrompt matches while this app is visibly resumed, and after successful owner authentication; failed device PIN/pattern/password attempts are queued through Device Admin watch-login until the app is visible again. It shows Android's camera privacy indicator, encrypts photos locally, and never uploads them. Device credentials and biometric templates are handled by Android and are not read by the app.",
            13f, R.color.tas_muted
        ))
        root.addView(space(10))
        root.addView(action("Review privacy notice") {
            val reset = getSharedPreferences(PolicyAcknowledgementPolicy.PRIVACY_PREFS, MODE_PRIVATE)
                .edit().clear().commit()
            if (reset) {
                startActivity(Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK))
                finish()
            } else {
                android.widget.Toast.makeText(
                    this,
                    "The privacy acknowledgement could not be reset. Please try again.",
                    android.widget.Toast.LENGTH_LONG
                ).show()
            }
        })
        root.addView(space(22))
        root.addView(action("Back to protection dashboard") { finish() })
        val navigationShell = DashboardNavigation.wrap(this, scroll, DashboardNavigation.SETTINGS)
        setContentView(navigationShell)
        AndroidDeviceCompatibility.applySystemBarInsets(navigationShell)
        ThemeRuntime.apply(this, navigationShell)
        requestedSection?.let { section ->
            val target = sectionAnchors[section]
            if (target != null) {
                val startIndex = root.indexOfChild(target)
                val nextSectionIndex = sectionAnchors.values
                    .map { root.indexOfChild(it) }
                    .filter { it > startIndex }
                    .minOrNull() ?: root.childCount
                val selectedContent = (startIndex until nextSectionIndex)
                    .mapNotNull { index -> root.getChildAt(index) }
                root.removeAllViews()
                root.addView(action("‹ All settings categories") { finish() }, matchWrap())
                root.addView(text(section.replace('_', ' ').uppercase(), 20f, R.color.tas_text, true), matchWrap())
                root.addView(space(10))
                selectedContent.forEach { root.addView(it) }
                scroll.scrollTo(0, 0)
            } else {
                android.widget.Toast.makeText(this, "This settings category is unavailable in this build.", android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }


    private fun addBypassChargingSection() {
        // Probe the certified adapter registry every time Settings is rendered.
        // The control never guesses support from an OEM name or a battery metric.
        val device = BypassChargingDevice(Build.MANUFACTURER, Build.BRAND, Build.MODEL, Build.VERSION.SDK_INT, Build.FINGERPRINT)
        val controller = BypassChargingController(BypassChargingAdapterRegistry.forDevice(device))
        val snapshot = controller.inspect()
        val bypassHeading = text("BYPASS CHARGING", 11f, R.color.tas_primary, true)
        sectionAnchors[SECTION_BYPASS] = bypassHeading
        root.addView(bypassHeading)
        root.addView(space(8))

        // Unsupported/uncertified devices get a dark, clearly disabled panel.
        // A certified, authorized adapter with readable state uses the current theme.
        val controlCard = MaterialCardView(this).apply {
            radius = dp(14).toFloat()
            cardElevation = dp(1).toFloat()
            setCardBackgroundColor(getColor(
                if (snapshot.canToggle) R.color.tas_surface else android.R.color.darker_gray
            ))
            setStrokeColor(android.content.res.ColorStateList.valueOf(getColor(
                if (snapshot.canToggle) R.color.tas_primary else android.R.color.darker_gray
            )))
            strokeWidth = dp(1)
            isClickable = false
            isFocusable = false
        }
        val controlContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        val stateText = TextView(this).apply {
            text = "Actual mode: ${snapshot.modeLabel} • ${snapshot.statusLabel}"
            textSize = 13f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(getColor(if (snapshot.canToggle) R.color.tas_text else android.R.color.white))
            contentDescription = "Bypass Charging hardware status: ${snapshot.statusLabel}; actual mode ${snapshot.modeLabel}"
        }
        controlContent.addView(stateText, matchWrap())
        controlContent.addView(space(6))
        val control = Switch(this).apply {
            text = "Bypass Charging ON/OFF"
            isChecked = snapshot.mode == BypassChargingMode.ENABLED
            isEnabled = snapshot.canToggle
            setTextColor(getColor(if (snapshot.canToggle) R.color.tas_text else android.R.color.white))
            contentDescription = if (snapshot.canToggle) {
                "Bypass Charging switch; hardware support, OEM authorization and current state verified"
            } else {
                "Bypass Charging switch disabled; no certified supported and authorized OEM adapter with verified state"
            }
            setOnCheckedChangeListener { _, enabled ->
                val result = controller.setEnabled(enabled)
                LocalTamperHistory.record(this@SettingsActivity,"bypass_charging_control",result.status.name + ": " + result.detail)
                val message = if(result.isVerified) "Bypass Charging ${if(enabled) "ON" else "OFF"} verified by OEM read-back."
                    else result.statusLabel + ". " + result.detail
                android.widget.Toast.makeText(this@SettingsActivity,message,android.widget.Toast.LENGTH_LONG).show()
                render()
            }
        }
        controlContent.addView(control,matchWrap())
        controlContent.addView(space(4))
        val availability = TextView(this).apply {
            text = if (snapshot.canToggle) {
                "Supported OEM control detected. ON/OFF is available; every change requires hardware read-back."
            } else {
                "UNAVAILABLE — this device has no certified, authorized Bypass Charging control adapter. This dark panel is disabled. UNKNOWN does not mean OFF; use the phone manufacturer's own setting if available."
            }
            textSize = 12f
            setTextColor(getColor(if (snapshot.canToggle) R.color.tas_text else android.R.color.white))
            setLineSpacing(dp(3).toFloat(), 1f)
        }
        controlContent.addView(availability,matchWrap())
        controlCard.addView(controlContent,matchWrap())
        root.addView(controlCard, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(8) })

        root.addView(space(8))
        root.addView(text(BypassChargingGuidance.instructions(device),12f,R.color.tas_muted))
        root.addView(space(8))
        root.addView(action("Open Android Settings to search for Bypass Charging") {
            val opened = runCatching {
                startActivity(Intent(Settings.ACTION_SETTINGS))
                true
            }.getOrElse {
                runCatching {
                    startActivity(AndroidDeviceCompatibility.appInfoIntent(packageName))
                    true
                }.getOrDefault(false)
            }
            if (!opened) android.widget.Toast.makeText(
                this,
                "Android Settings could not be opened. Search Settings manually for Bypass Charging or Charge Separation.",
                android.widget.Toast.LENGTH_LONG
            ).show()
        })
        root.addView(space(22))
    }

    private fun isSafeForAppUpdate(): Boolean {
        val state = ProtectionStore(this).read()
        return AppUpdatePolicy.canUpdateWhileProtectionDisarmed(state.mode)
    }

    private fun checkForOfficialUpdate() {
        if (!isSafeForAppUpdate()) {
            MaterialAlertDialogBuilder(this)
                .setTitle("Disable protection before updating")
                .setMessage("For safety, protection must be DISARMED with no countdown or active alarm. If background monitoring was enabled, Android stops the old process during installation and the app attempts to restart the monitor after package replacement.")
                .setPositiveButton("OK", null)
                .showThemed(this)
            return
        }
        android.widget.Toast.makeText(this, "Checking official GitHub release…", android.widget.Toast.LENGTH_SHORT).show()
        AppUpdateManager.checkAndDownload(this, ioExecutor) { result ->
            if (isFinishing || isDestroyed || !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) return@checkAndDownload
            when (result) {
                is AppUpdateResult.Ready -> {
                    val notes = result.releaseNotes.ifBlank { "No release notes were provided." }
                    MaterialAlertDialogBuilder(this)
                        .setTitle("Version \${result.versionName} is available")
                        .setMessage(
                            notes + "\n\nAndroid will ask you to confirm installation. " +
                                "Because the package ID and official signing key match, this is an in-place update; Android preserves app-private data. Any enabled background monitor is restored after package replacement."
                        )
                        .setNegativeButton("Later", null)
                        .setPositiveButton("Install update") { _, _ -> beginUpdateInstall(result) }
                        .showThemed(this)
                }
                AppUpdateResult.UpToDate -> android.widget.Toast.makeText(
                    this, "ThiefAlertSeQure is already up to date.", android.widget.Toast.LENGTH_LONG
                ).show()
                is AppUpdateResult.Failed -> MaterialAlertDialogBuilder(this)
                    .setTitle("Update unavailable")
                    .setMessage(result.reason)
                    .setPositiveButton("OK", null)
                    .showThemed(this)
            }
        }
    }

    private fun beginUpdateInstall(update: AppUpdateResult.Ready) {
        val apkFile = update.apkFile
        if (!isSafeForAppUpdate()) {
            android.widget.Toast.makeText(this, "Update paused: disarm protection and clear any countdown/alarm first.", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        if (!apkFile.isFile || apkFile.length() <= 0L || !AppUpdateManager.isVerifiedCachedApk(this, update)) {
            android.widget.Toast.makeText(this, "The verified official update changed or is no longer available. Check again.", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        if (Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
            pendingUpdateInstall = update
            MaterialAlertDialogBuilder(this)
                .setTitle("Allow Android to install this update")
                .setMessage(
                    "Android requires your approval for installs initiated outside an app store. " +
                        "Allow ThiefAlertSeQure to install this verified official update. You can turn this access off again afterward."
                )
                .setNegativeButton("Cancel") { _, _ -> pendingUpdateInstall = null }
                .setPositiveButton("Open Android setting") { _, _ ->
                    AndroidDeviceCompatibility.open(
                        this,
                        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")),
                        AndroidDeviceCompatibility.appInfoIntent(packageName),
                        Intent(Settings.ACTION_SETTINGS)
                    )
                }
                .showThemed(this)
            return
        }
        launchAndroidInstaller(update)
    }

    private fun launchAndroidInstaller(update: AppUpdateResult.Ready) {
        if (!isSafeForAppUpdate() || !AppUpdateManager.isVerifiedCachedApk(this, update)) {
            android.widget.Toast.makeText(this, "Update verification failed. No APK was handed to Android.", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        val apkFile = update.apkFile
        runCatching {
            val apkUri = FileProvider.getUriForFile(this, "$packageName.updates", apkFile)
            // This handoff is restricted to the app-private cache and revalidated immediately
            // above for SHA-256, production package ID, higher versionCode and the pinned signer.

            // Use only Android's explicit package-installer action. The APK URI is
            // app-private and FileProvider grants read access only for this verified file.
            // Do not fall back to a generic ACTION_VIEW handler for APK installation.
            val installIntent = Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
                setDataAndType(apkUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                putExtra(Intent.EXTRA_RETURN_RESULT, true)
            }
            startActivity(installIntent)
        }.onFailure {
            android.widget.Toast.makeText(
                this, "Android could not open the package installer: \${it.message}", android.widget.Toast.LENGTH_LONG
            ).show()
        }
    }

    override fun onResume() {
        super.onResume()
        PermissionChangeMonitor.check(this)
        // Re-read Android permission, channel, battery and service state after
        // returning from system Settings instead of showing stale readiness.
        if (::root.isInitialized) render()
        val pending = pendingUpdateInstall ?: return
        pendingUpdateInstall = null
        if (Build.VERSION.SDK_INT < 26 || packageManager.canRequestPackageInstalls()) {
            launchAndroidInstaller(pending)
        } else {
            android.widget.Toast.makeText(
                this, "Install permission was not enabled. Tap Check for official updates to try again.", android.widget.Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun validateAndSaveSound(uri: Uri, slot: String, permissionUri: Uri) {
        android.widget.Toast.makeText(this, "Validating selected audio…", android.widget.Toast.LENGTH_SHORT).show()
        ioExecutor.execute {
            val validation = runCatching {
                val player = MediaPlayer()
                try {
                    player.setDataSource(this, uri)
                    player.prepare()
                    check(player.duration > 0) { "Audio duration is zero or unsupported." }
                } finally {
                    player.release()
                }
            }
            val saved = validation.isSuccess && AlarmSoundStore.save(this, slot, uri, permissionUri)
            runOnUiThread {
                if (isFinishing || isDestroyed || !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) return@runOnUiThread
                val message = when {
                    saved -> "Audio validated and saved: " + AlarmSoundStore.displayName(this, slot)
                    validation.isFailure -> "Audio could not be decoded: " + (validation.exceptionOrNull()?.message ?: "unsupported file")
                    else -> "Android did not grant persistent read access. Select the file again."
                }
                android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_LONG).show()
                render()
            }
        }
    }

    private fun searchAudioFolder(treeUri: Uri, slot: String) {
        runCatching {
            contentResolver.takePersistableUriPermission(treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }.onFailure {
            android.widget.Toast.makeText(this, "Folder permission could not be retained: ${it.message}", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        android.widget.Toast.makeText(this, "Searching selected folder and accessible subfolders…", android.widget.Toast.LENGTH_LONG).show()
        ioExecutor.execute {
            val matches = mutableListOf<DocumentFile>()
            var visited = 0
            fun walk(directory: DocumentFile, depth: Int) {
                if (depth > 24 || visited >= 5000) return
                val children = runCatching { directory.listFiles() }.getOrDefault(emptyArray())
                for (child in children) {
                    if (visited++ >= 5000) break
                    if (child.isDirectory) walk(child, depth + 1)
                    else if (child.isFile && isAudioDocument(child)) matches.add(child)
                }
            }
            DocumentFile.fromTreeUri(this, treeUri)?.let { walk(it, 0) }
            runOnUiThread {
                if (isFinishing || isDestroyed || !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) return@runOnUiThread
                if (matches.isEmpty()) {
                    android.widget.Toast.makeText(this, "No supported audio files found in the selected folder.", android.widget.Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                val names = matches.mapIndexed { index, file -> file.name ?: "Audio file ${index + 1}" }.toTypedArray()
                MaterialAlertDialogBuilder(this)
                    .setTitle("Select audio (${matches.size} found${if (visited >= 5000) ", search capped" else ""})")
                    .setItems(names) { _, index ->
                        validateAndSaveSound(matches[index].uri, slot, treeUri)
                    }
                    .setNegativeButton("Cancel", null)
                    .showThemed(this)
            }
        }
    }

    private fun isAudioDocument(file: DocumentFile): Boolean {
        if (file.type.orEmpty().startsWith("audio/")) return true
        val name = file.name.orEmpty().lowercase()
        return listOf(".mp3", ".m4a", ".aac", ".wav", ".ogg", ".opus", ".flac", ".3gp", ".amr")
            .any { name.endsWith(it) }
    }

    private fun promptEvidenceBackupPassword(title: String, onPassword: (CharArray) -> Unit) {
        val field = android.widget.EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            hint = "At least 12 characters"
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setMessage("Use a strong password with at least 12 characters. It is not saved by the app. You will need the same password to restore this backup.")
            .setView(field)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Continue") { _, _ ->
                val password = field.text?.toString().orEmpty()
                field.text?.clear()
                if (password.length < 12) {
                    android.widget.Toast.makeText(this, "Password must contain at least 12 characters.", android.widget.Toast.LENGTH_LONG).show()
                } else {
                    onPassword(password.toCharArray())
                }
            }
            .showThemed(this)
    }

    private fun writeEvidenceBackup(uri: Uri, password: CharArray) {
        ioExecutor.execute {
            val result = runCatching {
                val entries = LocalEvidenceVault.read(this, 100)
                val bytes = EvidenceVaultBackup.encrypt(entries, password)
                contentResolver.openOutputStream(uri)?.use { stream ->
                    stream.write(bytes)
                    stream.flush()
                } ?: error("Android could not open the selected backup destination.")
                bytes.size
            }.also { password.fill('\u0000') }
            runOnUiThread {
                android.widget.Toast.makeText(
                    this,
                    result.fold({ "Encrypted evidence backup exported (${it} bytes)." }, { "Backup export failed: ${it.message}" }),
                    android.widget.Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun restoreEvidenceBackup(uri: Uri, password: CharArray) {
        ioExecutor.execute {
            val result = runCatching {
                val bytes = contentResolver.openInputStream(uri)?.use { input ->
                    val output = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(8_192)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        require(output.size() + count <= 1_000_000) { "Backup file is too large." }
                        output.write(buffer, 0, count)
                    }
                    output.toByteArray()
                } ?: error("Android could not open the selected backup file.")
                val entries = EvidenceVaultBackup.decrypt(bytes, password)
                require(LocalEvidenceVault.replaceAll(this, entries)) { "The validated evidence archive could not be stored." }
                entries.size
            }.also { password.fill('\u0000') }
            runOnUiThread {
                android.widget.Toast.makeText(
                    this,
                    result.fold({ "Evidence backup restored: ${it} records." }, { "Backup restore failed: ${it.message}" }),
                    android.widget.Toast.LENGTH_LONG
                ).show()
                render()
            }
        }
    }

    private fun writeConfigurationBackup(uri: Uri, password: CharArray) {
        ioExecutor.execute {
            val result = runCatching {
                val bytes = ConfigurationBackup.encrypt(this, password)
                contentResolver.openOutputStream(uri)?.use { stream ->
                    stream.write(bytes)
                    stream.flush()
                } ?: error("Android could not open the selected configuration backup destination.")
                bytes.size
            }.also { password.fill('\u0000') }
            runOnUiThread {
                android.widget.Toast.makeText(
                    this,
                    result.fold({ "Encrypted configuration backup exported (${it} bytes)." }, { "Configuration backup export failed: ${it.message}" }),
                    android.widget.Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun restoreConfigurationBackup(uri: Uri, password: CharArray) {
        ioExecutor.execute {
            val result = runCatching {
                val bytes = contentResolver.openInputStream(uri)?.use { input ->
                    val output = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(4_096)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        require(output.size() + count <= 128_000) { "Configuration backup file is too large." }
                        output.write(buffer, 0, count)
                    }
                    output.toByteArray()
                } ?: error("Android could not open the selected configuration backup file.")
                ConfigurationBackup.decryptAndRestore(this, bytes, password)
            }.also { password.fill('\u0000') }
            runOnUiThread {
                result.onSuccess { count ->
                    applyRestoredConfiguration()
                    android.widget.Toast.makeText(
                        this, "Restored $count supported owner settings. Authentication, permissions, evidence, and active protection state were left unchanged.",
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                    render()
                }.onFailure { error ->
                    android.widget.Toast.makeText(
                        this, "Configuration restore failed: ${error.message}",
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    private fun applyRestoredConfiguration() {
        val monitorPrefs = getSharedPreferences(ProtectionMonitorService.PREFS, MODE_PRIVATE)
        val monitorEnabled = SafePreferences.boolean(
            monitorPrefs, ProtectionMonitorService.KEY_ENABLED, ProtectionMonitorPolicy.DEFAULT_ENABLED
        )
        if (monitorEnabled) {
            if (ProtectionStore(this).read().mode != ProtectionMode.ALARM_TRIGGERED) {
                PowerTransitionCoordinator.resetBaselineToCurrentPower(this, "Owner restored configuration backup")
            }
            runCatching {
                ContextCompat.startForegroundService(
                    this, Intent(this, ProtectionMonitorService::class.java).setAction(ProtectionMonitorService.ACTION_REFRESH)
                )
            }
        } else {
            runCatching {
                ContextCompat.startForegroundService(
                    this,
                    Intent(this, ProtectionMonitorService::class.java)
                        .setAction(ProtectionMonitorService.ACTION_STOP)
                        .putExtra(ProtectionMonitorService.EXTRA_STOP_PREFERENCE_COMMITTED, true)
                )
            }
        }
        if (ProtectionStore(this).read().mode == ProtectionMode.ALARM_TRIGGERED) {
            runCatching {
                ContextCompat.startForegroundService(
                    this, Intent(this, AlarmService::class.java).setAction(AlarmService.ACTION_REFRESH_OUTPUTS)
                )
            }
        }
        if (::root.isInitialized) ThemeRuntime.apply(this, window.decorView)
    }

    private fun showCameraEvidenceArchive() {
        startActivity(Intent(this, CameraEvidenceArchiveActivity::class.java))
    }

    private fun writeCameraEvidenceExport(uri: Uri, id: String) {
        ioExecutor.execute {
            val result = runCatching {
                val bytes = runCatching { CameraEvidenceVault.read(this, id) }.getOrNull()
                    ?: throw IllegalStateException("Photo is missing or failed its integrity check.")
                try {
                    contentResolver.openOutputStream(uri)?.use { output ->
                        output.write(bytes)
                        output.flush()
                    } ?: throw IllegalStateException("Android could not open the selected export destination.")
                    bytes.size
                } finally {
                    // Export is owner-requested; clear the decrypted in-memory
                    // image buffer once the selected document stream is closed.
                    bytes.fill(0)
                }
            }
            runOnUiThread {
                android.widget.Toast.makeText(
                    this,
                    result.fold({ "Photo exported as JPEG (${it} bytes)." }, { "Photo export failed: ${it.message}" }),
                    android.widget.Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun requestFreshEvidenceLocation() {
        cancelEvidenceLocationRequest?.invoke()
        cancelEvidenceLocationRequest = null
        android.widget.Toast.makeText(this, "Requesting one current location fix…", android.widget.Toast.LENGTH_SHORT).show()
        val cancel = EvidenceLocationCapture.requestCurrent(this) { snapshot ->
            cancelEvidenceLocationRequest = null
            if (isFinishing || isDestroyed ||
                !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
            ) return@requestCurrent
            if (snapshot == null) {
                android.widget.Toast.makeText(this, "No current location fix was returned within 20 seconds. Nothing was saved.", android.widget.Toast.LENGTH_LONG).show()
                return@requestCurrent
            }
            val saved = LocalEvidenceVault.record(
                this,
                "owner_requested_current_location",
                snapshot.toVaultDetail()
            )
            val ageSeconds = snapshot.fixAgeMs / 1_000L
            android.widget.Toast.makeText(
                this,
                if (saved) "Location result saved (${snapshot.classification}, ${ageSeconds}s old, ±${snapshot.accuracyMeters ?: "?"}m)." else "The encrypted location result could not be saved.",
                android.widget.Toast.LENGTH_LONG
            ).show()
        }
        cancelEvidenceLocationRequest = cancel
        if (isFinishing || isDestroyed ||
            !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
        ) {
            cancelEvidenceLocationRequest?.invoke()
            cancelEvidenceLocationRequest = null
        }
    }

    override fun onStop() {
        cancelEvidenceLocationRequest?.invoke()
        cancelEvidenceLocationRequest = null
        super.onStop()
    }

    private fun saveLastKnownEvidenceLocation() {
        val snapshot = EvidenceLocationCapture.readLastKnown(this)
        if (snapshot == null) {
            android.widget.Toast.makeText(this, "No cached location fix is available. No location was saved.", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        val saved = LocalEvidenceVault.record(
            this,
            "owner_requested_location_snapshot",
            snapshot.toVaultDetail()
        )
        val ageSeconds = snapshot.fixAgeMs / 1_000L
        android.widget.Toast.makeText(
            this,
            if (saved) "Location snapshot saved (${snapshot.classification}, ${ageSeconds}s old, ±${snapshot.accuracyMeters ?: "?"}m)."
            else "The encrypted location snapshot could not be saved.",
            android.widget.Toast.LENGTH_LONG
        ).show()
        if (saved) render()
    }

    private fun exportHistory(uri: Uri) {
        runCatching {
            val output = contentResolver.openOutputStream(uri)
                ?: error("Android could not open the selected export destination.")
            output.bufferedWriter(Charsets.UTF_8).use { writer ->
                fun csv(value: String) = "\"" + value.replace("\"", "\"\"") + "\""
                writer.appendLine("record_type,event,timestamp_epoch_ms,timezone_offset_minutes,detail,integrity_sha256")
                LocalTamperHistory.read(this, 100).asReversed().forEach { event ->
                    writer.appendLine(listOf("event_history", event, "", "", "", "").joinToString(",") { csv(it) })
                }
                LocalEvidenceVault.read(this, 100).asReversed().forEach { entry ->
                    writer.appendLine(listOf(
                        "encrypted_evidence",
                        entry.event,
                        entry.timestampEpochMs.toString(),
                        entry.timezoneOffsetMinutes.toString(),
                        entry.detail,
                        entry.integritySha256
                    ).joinToString(",") { csv(it) })
                }
            }
        }.onSuccess {
            android.widget.Toast.makeText(this, "Event history exported.", android.widget.Toast.LENGTH_LONG).show()
        }.onFailure {
            android.widget.Toast.makeText(this, "Export failed: ${it.message}", android.widget.Toast.LENGTH_LONG).show()
        }
    }

    private fun addFlashPercentControl(
        title: String,
        currentValue: Int,
        rangeDescription: String,
        enabled: Boolean = true,
        save: (Int) -> Boolean
    ) {
        val valueLabel = text("$title: $currentValue%", 14f, R.color.tas_text, true)
        root.addView(valueLabel, matchWrap())
        val seekBar = SeekBar(this).apply {
            isEnabled = enabled
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            max = 99
            progress = currentValue.coerceIn(1, 100) - 1
            contentDescription = "$title percentage, 1 to 100"
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) valueLabel.text = "$title: " + (progress + 1) + "%"
                }
                override fun onStartTrackingTouch(bar: SeekBar?) = Unit
                override fun onStopTrackingTouch(bar: SeekBar?) {
                    val value = (bar?.progress ?: 0) + 1
                    if (!save(value)) {
                        bar?.progress = currentValue.coerceIn(1, 100) - 1
                        android.widget.Toast.makeText(this@SettingsActivity, "Could not save " + title + ". Stored value was not changed.", android.widget.Toast.LENGTH_LONG).show()
                        valueLabel.text = "$title: $currentValue%"
                    } else valueLabel.text = "$title: $value%"
                }
            })
        }
        root.addView(seekBar, matchWrap())
        val range = LinearLayout(this).apply {
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            orientation = LinearLayout.HORIZONTAL
            addView(text("1%", 11f, R.color.tas_muted), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(text("100%", 11f, R.color.tas_muted).apply { gravity = android.view.Gravity.END })
        }
        root.addView(range, matchWrap())
        root.addView(text(rangeDescription, 12f, R.color.tas_muted))
    }

    private fun refreshAlarmFlashSettings() {
        if (ProtectionStore(this).read().mode == ProtectionMode.ALARM_TRIGGERED) {
            // Persisted settings are already authoritative. Switch the old torch
            // off synchronously before asking AlarmService to apply the new state.
            CameraFlashRuntime.stopActive()
            runCatching {
                ContextCompat.startForegroundService(
                    this, Intent(this, AlarmService::class.java).setAction(AlarmService.ACTION_REFRESH_FLASH)
                )
            }.onFailure {
                LocalTamperHistory.record(this, "alarm_flash_refresh_failed", it.javaClass.simpleName)
                android.widget.Toast.makeText(this, "Android could not refresh active CFA. Saved settings will apply on the next alarm.", android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun previewFlashPattern() {
        if (!AlarmFlashSettings.isEnabled(this)) {
            android.widget.Toast.makeText(this, "Camera Flash Alert is OFF. Turn it ON before previewing the configured alert.", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        if (ProtectionStore(this).read().mode == ProtectionMode.ALARM_TRIGGERED) {
            android.widget.Toast.makeText(this, "Flash preview is unavailable during an active alarm; the alarm owns the torch.", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        if (!isCfaPreviewThermallySafe()) {
            android.widget.Toast.makeText(this, "Flash preview is blocked because Android thermal status is severe, unavailable, or could not be verified.", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        stopFlashPreview()
        val controller = AlarmFlashController(this) { _, _ -> }
        if (!controller.hasFlashHardware()) {
            android.widget.Toast.makeText(this, "No compatible flashlight hardware is available on this device.", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        if (!controller.start(allowOutsideAlarm = true)) {
            android.widget.Toast.makeText(this, "Android could not start the flashlight. Another camera app, thermal limit, or OEM policy may be using it.", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        flashPreviewController = controller
        val stop = Runnable { stopFlashPreview() }
        flashPreviewStopRunnable = stop
        previewToneHandler.postDelayed(stop, 5_000L)
    }

    private fun isCfaPreviewThermallySafe(): Boolean {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q) return true
        return runCatching {
            val power = getSystemService(android.os.PowerManager::class.java) ?: return@runCatching false
            power.currentThermalStatus < android.os.PowerManager.THERMAL_STATUS_SEVERE
        }.getOrDefault(false)
    }

    private fun checkFlashHardware() {
        val status = AlarmFlashController.hardwareStatus(this)
        val message = if (!status.available) {
            "Camera flash hardware: NOT DETECTED. CFA is unavailable; alarm audio and haptics remain independent. " + status.detail
        } else {
            "Camera flash hardware: DETECTED. " + status.detail + ". Actual access remains subject to Android camera contention and OEM/thermal policy."
        }
        MaterialAlertDialogBuilder(this).setTitle("CFA hardware check").setMessage(message)
            .setPositiveButton("Close", null).showThemed(this)
    }

    private fun stopFlashPreview() {
        flashPreviewStopRunnable?.let(previewToneHandler::removeCallbacks)
        flashPreviewStopRunnable = null
        flashPreviewController?.stop()
        flashPreviewController = null
    }

    private fun previewSound(slot: String) {
        if (slot == AlarmSoundStore.ALARM && AlarmSoundStore.uri(this, slot) == null) {
            val preset = AlarmSoundStore.selectedBuiltInPreset(this)
            if (preset != AlarmTonePreset.DEFAULT_AUDIO) {
                previewBuiltInAlarmTone(preset)
                return
            }
        }
        val uri = AlarmSoundStore.effectiveUri(this, slot)
        if (uri == null) {
            android.widget.Toast.makeText(this, "No sound is configured for this slot.", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        ioExecutor.execute {
            val candidate = runCatching {
                MediaPlayer().apply {
                    setDataSource(this@SettingsActivity, uri)
                    isLooping = false
                    prepare()
                }
            }.getOrNull()
            runOnUiThread {
                if (isFinishing || isDestroyed ||
                    !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
                ) {
                    runCatching { candidate?.release() }
                    return@runOnUiThread
                }
                if (candidate == null) {
                    android.widget.Toast.makeText(this, "Preview failed. The file may have moved or become inaccessible.", android.widget.Toast.LENGTH_LONG).show()
                } else {
                    stopPreview()
                    previewPlayer = candidate
                    candidate.setOnCompletionListener { stopPreview() }
                    runCatching { candidate.start() }.onFailure {
                        stopPreview()
                        android.widget.Toast.makeText(this, "Could not play preview: ${it.message}", android.widget.Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    private fun previewBuiltInAlarmTone(preset: AlarmTonePreset) {
        stopPreview()
        val controller = AlarmToneController(previewToneHandler, preset) { error ->
            runOnUiThread {
                android.widget.Toast.makeText(
                    this,
                    "Built-in tone preview failed: ${error.message}",
                    android.widget.Toast.LENGTH_LONG
                ).show()
            }
        }
        previewToneController = controller
        if (!controller.start()) {
            previewToneController = null
            android.widget.Toast.makeText(this, "Android could not start this tone. The packaged alarm remains available.", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        val stop = Runnable { stopPreview() }
        previewToneStopRunnable = stop
        previewToneHandler.postDelayed(stop, 5_000L)
    }

    private fun stopPreview() {
        previewToneStopRunnable?.let(previewToneHandler::removeCallbacks)
        previewToneStopRunnable = null
        previewToneController?.stop()
        previewToneController = null
        runCatching { previewPlayer?.stop() }
        runCatching { previewPlayer?.release() }
        previewPlayer = null
    }

    override fun onPause() {
        stopPreview()
        stopFlashPreview()
        super.onPause()
    }

    override fun onDestroy() {
        stopPreview()
        stopFlashPreview()
        ioExecutor.shutdown()
        super.onDestroy()
    }

    private fun renderStatus() {
        if (::root.isInitialized) render()
    }

    private fun statusSummary(): String {
        val alarm = if (Build.VERSION.SDK_INT < 31 ||
            getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
        ) "Exact alarm scheduling: available" else "Exact alarm scheduling: NOT granted — timing may be delayed"
        val runtimeAllowed = Build.VERSION.SDK_INT < 33 ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        val notifications = if (runtimeAllowed && NotificationManagerCompat.from(this).areNotificationsEnabled()) {
            "Notifications: allowed"
        } else {
            "Notifications: disabled in Android settings or permission not granted"
        }
        val batteryUnrestricted = if (Build.VERSION.SDK_INT >= 23) {
            if (getSystemService(android.os.PowerManager::class.java).isIgnoringBatteryOptimizations(packageName))
                "Battery optimization: unrestricted" else "Battery optimization: may restrict background work"
        } else "Battery optimization: not applicable"
        val device = AndroidDeviceCompatibility.deviceSummary(
            Build.MANUFACTURER, Build.BRAND, Build.MODEL, Build.VERSION.RELEASE, Build.VERSION.SDK_INT
        )
        return "$device\n$alarm\n$notifications\n$batteryUnrestricted\nMinimum supported Android: 8.0 (API 26)"
    }


    /**
     * This preference changes only which setup guide is expanded in this app.
     * It never pretends to toggle an OEM's private App launch controls.
     */
    private fun renderAppLaunchManagementSection() {
        val family = AndroidDeviceCompatibility.family(Build.MANUFACTURER, Build.BRAND)
        val card = MaterialCardView(this).apply {
            radius = dp(18).toFloat()
            cardElevation = 0f
            strokeWidth = dp(1)
            strokeColor = getColor(R.color.tas_surface_variant)
            setCardBackgroundColor(getColor(R.color.tas_surface))
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        content.addView(text("DEVICE-SPECIFIC BACKGROUND SETUP", 11f, R.color.tas_primary, true))
        content.addView(space(8))
        content.addView(text(
            AndroidDeviceCompatibility.deviceSummary(
                Build.MANUFACTURER, Build.BRAND, Build.MODEL, Build.VERSION.RELEASE, Build.VERSION.SDK_INT
            ),
            12f, R.color.tas_muted
        ))
        content.addView(space(8))
        content.addView(text(
            "Detected automatically from this phone. The instructions below are selected for this device family and Android version. OEM settings are controlled by Android/the manufacturer, not by this app.",
            13f, R.color.tas_muted
        ))
        content.addView(space(10))
        content.addView(text(
            AndroidDeviceCompatibility.backgroundSettingsGuide(Build.MANUFACTURER, Build.BRAND),
            13f, R.color.tas_text
        ))
        content.addView(space(10))
        content.addView(text(
            when (family) {
                AndroidDeviceCompatibility.Family.HONOR_HUAWEI ->
                    "HONOR/Huawei: open Settings, search for App launch, select ThiefAlertSeQure, turn Manage automatically OFF, enable Auto-launch, Secondary launch, and Run in background, then confirm."
                AndroidDeviceCompatibility.Family.SAMSUNG ->
                    "Samsung: there is no equivalent three-switch panel. The key control is Never sleeping apps. Do not add this app to Sleeping apps or Deep sleeping apps."
                AndroidDeviceCompatibility.Family.XIAOMI ->
                    "Xiaomi/Redmi/POCO: enable Background autostart and choose No restrictions for battery use when those options exist."
                AndroidDeviceCompatibility.Family.OPPO_REALME_ONEPLUS ->
                    "OPPO/realme/OnePlus: enable Auto launch and allow background activity where your software version exposes those controls."
                AndroidDeviceCompatibility.Family.VIVO_IQOO ->
                    "vivo/iQOO: allow background power use and Autostart/Background start where your software version exposes them."
                AndroidDeviceCompatibility.Family.GOOGLE_PIXEL ->
                    "Pixel: use Android's App battery usage controls. There is no separate HONOR-style Auto-launch/Secondary launch panel."
                AndroidDeviceCompatibility.Family.MOTOROLA ->
                    "Motorola: use Android App battery usage controls. A separate OEM auto-start switch may not exist."
                AndroidDeviceCompatibility.Family.ASUS,
                AndroidDeviceCompatibility.Family.SONY,
                AndroidDeviceCompatibility.Family.NOTHING,
                AndroidDeviceCompatibility.Family.TRANSSION,
                AndroidDeviceCompatibility.Family.ZTE,
                AndroidDeviceCompatibility.Family.LENOVO,
                AndroidDeviceCompatibility.Family.OTHER ->
                    "This Android device may use a model-specific battery manager. Use only the background/autostart controls actually provided by this phone. Do not enable unrelated permissions."
            },
            12f, R.color.tas_text
        ))
        content.addView(space(10))
        AndroidDeviceCompatibility.LaunchControl.values().forEach { control ->
            val item = MaterialCardView(this).apply {
                radius = dp(14).toFloat()
                cardElevation = 0f
                strokeWidth = dp(1)
                strokeColor = getColor(R.color.tas_surface_variant)
                setCardBackgroundColor(getColor(R.color.tas_background))
            }
            val itemContent = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(12), dp(12), dp(8))
            }
            itemContent.addView(text(control.title, 15f, R.color.tas_text, true))
            itemContent.addView(space(5))
            itemContent.addView(text(
                AndroidDeviceCompatibility.launchControlGuide(
                    Build.MANUFACTURER, Build.BRAND, control, Build.MODEL,
                    Build.VERSION.RELEASE, Build.VERSION.SDK_INT
                ),
                12f, R.color.tas_muted
            ))
            itemContent.addView(space(6))
            itemContent.addView(action(
                if (family == AndroidDeviceCompatibility.Family.HONOR_HUAWEI)
                    "Open Settings — search App launch"
                else
                    "Open this phone's supported Settings"
            ) {
                openLaunchControlSettings(control)
            })
            item.addView(itemContent)
            content.addView(item, matchWrap())
            content.addView(space(8))
        }
        content.addView(text(
            "OEM switch status: Not readable by ordinary Android apps. These cards are device-specific instructions, not a false ON/OFF status. After changing settings, return and test monitoring with the screen off.",
            11f, R.color.tas_muted
        ))
        card.addView(content)
        root.addView(card, matchWrap())
    }

    private fun openLaunchControlSettings(control: AndroidDeviceCompatibility.LaunchControl) {
        val family = AndroidDeviceCompatibility.family(Build.MANUFACTURER, Build.BRAND)
        val primary = AndroidDeviceCompatibility.launchControlSettingsIntent(
            Build.MANUFACTURER, Build.BRAND, packageName, control
        )
        val opened = AndroidDeviceCompatibility.open(
            this,
            primary,
            AndroidDeviceCompatibility.appInfoIntent(packageName),
            Intent(Settings.ACTION_SETTINGS)
        )
        if (opened) {
            val searchTerm = AndroidDeviceCompatibility.settingsSearchHint(
                Build.MANUFACTURER, Build.BRAND, control
            )
            val nextStep = if (family == AndroidDeviceCompatibility.Family.HONOR_HUAWEI) {
                "In Settings, search App launch → select ThiefAlertSeQure → turn Manage automatically OFF and enable all three switches."
            } else {
                "In Settings, search for " + searchTerm + " and follow the " + control.title + " instructions shown in ThiefAlertSeQure."
            }
            android.widget.Toast.makeText(this, nextStep, android.widget.Toast.LENGTH_LONG).show()
        }
    }

    private fun openAppBatterySettings() {
        AndroidDeviceCompatibility.open(
            this,
            AndroidDeviceCompatibility.appInfoIntent(packageName),
            Intent(Settings.ACTION_SETTINGS)
        )
    }

    private fun requestIgnoreBatteryOptimization() {
        if (Build.VERSION.SDK_INT >= 23) {
            val power = getSystemService(android.os.PowerManager::class.java)
            if (power.isIgnoringBatteryOptimizations(packageName)) {
                android.widget.Toast.makeText(this, "Battery optimization is already unrestricted for ThiefAlertSeQure.", android.widget.Toast.LENGTH_LONG).show()
                return
            }
            AndroidDeviceCompatibility.open(
                this,
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).setData(Uri.parse("package:$packageName")),
                Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
                AndroidDeviceCompatibility.appInfoIntent(packageName)
            )
        } else {
            openBatterySettings()
        }
    }

    private fun openAppInfo() {
        open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }

    private fun requestNotifications() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        else open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
    }

    private fun openExactAlarmSettings() {
        if (Build.VERSION.SDK_INT >= 31) {
            open(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName")))
        } else {
            android.widget.Toast.makeText(this, "Separate exact-alarm access is not required on this Android version.", android.widget.Toast.LENGTH_LONG).show()
        }
    }

    private fun openBatterySettings() {
        open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")),
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
    }

    private fun openDndSettings() {
        open(Intent(Settings.ACTION_ZEN_MODE_PRIORITY_SETTINGS), Intent(Settings.ACTION_SOUND_SETTINGS))
    }

    private fun openFullScreenIntentSettings() {
        if (Build.VERSION.SDK_INT >= 34) {
            open(
                Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT)
                    .setData(Uri.parse("package:$packageName")),
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            )
        } else {
            android.widget.Toast.makeText(this,
                "Android " + Build.VERSION.SDK_INT + " does not have a separate full-screen intent access page.",
                android.widget.Toast.LENGTH_LONG).show()
            open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        }
    }

    private fun requestDeviceAdministrator() {
        val component = android.content.ComponentName(this, ThiefAlertAdminReceiver::class.java)
        val intent = Intent(android.app.admin.DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
            .putExtra(android.app.admin.DevicePolicyManager.EXTRA_DEVICE_ADMIN, component)
            .putExtra(android.app.admin.DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                "Allow ThiefAlertSeQure to lock the screen when its anti-theft alarm is triggered.")
        open(intent, Intent(Settings.ACTION_SECURITY_SETTINGS))
    }

    private fun showRecentAppsTutorial() {
        MaterialAlertDialogBuilder(this).setTitle("Keep ThiefAlertSeQure in Recents")
            .setMessage(androidVersionContext() + "\n\nOpen Recents, locate ThiefAlertSeQure, then use the app-card menu or manufacturer-specific gesture to choose Lock / Keep open if available. Android may still stop the app.")
            .setPositiveButton("OK", null).showThemed(this)
    }

    private fun androidVersionContext(): String {
        val release = Build.VERSION.RELEASE ?: "unknown"
        val name = when (Build.VERSION.SDK_INT) {
            26 -> "Android 8.0"; 27 -> "Android 8.1"; 28 -> "Android 9"; 29 -> "Android 10"
            30 -> "Android 11"; 31 -> "Android 12"; 32 -> "Android 12L"; 33 -> "Android 13"
            34 -> "Android 14"; 35 -> "Android 15"; 36 -> "Android 16"; 37 -> "Android 17"
            else -> "Android API " + Build.VERSION.SDK_INT
        }
        val route = when (Build.VERSION.SDK_INT) {
            26, 27 -> "Typical route: Settings → Apps & notifications → App info → ThiefAlertSeQure. Battery optimization is usually under Settings → Battery. Notification controls are under App info → Notifications."
            28 -> "Typical route: Settings → Apps & notifications → ThiefAlertSeQure → Battery. For optimization, check Settings → Apps & notifications → Special app access → Battery optimization."
            29 -> "Typical route: Settings → Apps → ThiefAlertSeQure → Battery. Check Settings → Apps & notifications → Special app access → Battery optimization for the allowlist."
            30 -> "Typical route: Settings → Apps & notifications → ThiefAlertSeQure → Battery. Review Background restriction and Unrestricted options where present."
            31, 32 -> "Typical route: Settings → Apps → ThiefAlertSeQure → App battery usage. Exact alarms are under Settings → Apps → Special app access → Alarms & reminders."
            33 -> "Typical route: Settings → Apps → ThiefAlertSeQure → Notifications and Battery. Notification permission is runtime-controlled; exact alarms remain under Special app access."
            34 -> "Typical route: Settings → Apps → Special app access → Full-screen notifications, and Settings → Apps → ThiefAlertSeQure → Notifications / Battery."
            35, 36, 37 -> "Typical route: Settings → Apps → Special app access → Full-screen notifications / Alarms & reminders, and App info → ThiefAlertSeQure → Notifications / Battery. Android 17 also requires background audio to run with a qualifying foreground service."
            else -> "Use Settings search for ThiefAlertSeQure, Battery, Notifications, Alarms & reminders, or Full-screen notifications."
        }
        val device = AndroidDeviceCompatibility.deviceSummary(
            Build.MANUFACTURER, Build.BRAND, Build.MODEL, release, Build.VERSION.SDK_INT
        )
        val oemGuide = AndroidDeviceCompatibility.backgroundSettingsGuide(Build.MANUFACTURER, Build.BRAND)
        return "$device\n$route\n\n$oemGuide\n\nManufacturer menus can differ; use Settings search if a label is unavailable."
    }

    private fun addSystemSettingAction(label: String, tutorialTitle: String, tutorial: String, click: () -> Unit) {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
        val launch = action(label, click).apply {
            val statusId = when (tutorialTitle) { "Notifications", "App notifications" -> "notifications"; "Exact alarms" -> "exact"; "Full-screen intent permission" -> "fullscreen"; "Secure device lock" -> "lock"; "Battery optimization", "Background activity" -> "battery"; "Bluetooth permission" -> "bt_permission"; else -> null }
            statusId?.let { id ->
                val p = ThemeStore.get(this@SettingsActivity)
                val state = SetupStatusSnapshot.read(this@SettingsActivity).items.firstOrNull { it.id == id }?.state
                val accent = when (state) { SetupState.VERIFIED -> p.success; SetupState.ACTION_REQUIRED -> p.warning; SetupState.NEUTRAL, SetupState.UNSUPPORTED -> p.muted; SetupState.UNKNOWN -> p.danger; null -> p.primary }
                strokeColor = android.content.res.ColorStateList.valueOf(accent)
                setTextColor(accent)
            }
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) }
        }
        val info = MaterialButton(this).apply {
            text = "i"; isAllCaps = false; minWidth = dp(44); minHeight = dp(48); cornerRadius = dp(14)
            contentDescription = "Tutorial: $tutorialTitle"
            setOnClickListener {
                MaterialAlertDialogBuilder(this@SettingsActivity)
                    .setTitle(tutorialTitle + " • Android " + Build.VERSION.SDK_INT)
                    .setMessage(androidVersionContext() + "\n\n" + tutorial)
                    .setPositiveButton("Got it", null).showThemed(this@SettingsActivity)
            }
        }
        row.addView(launch); row.addView(info, LinearLayout.LayoutParams(dp(48), dp(52)))
        root.addView(row, matchWrap())
    }

    companion object {
        const val EXTRA_SECTION = "com.thiefalertsequre.settings.SECTION"
        const val SECTION_DEVICES = "devices"
        const val SECTION_BACKGROUND = "background"
        const val SECTION_ALARM_DISPLAY = "alarm_display"
        const val SECTION_FLASH = "flash"
        const val SECTION_SOUNDS_FLASH = SECTION_FLASH
        const val SECTION_SYSTEM = "system"
        const val SECTION_MORE = SECTION_SYSTEM
        const val SECTION_SOUNDS = "sounds"
        const val SECTION_SECONDARY_SOUND = "secondary_sound"
        const val SECTION_HAPTICS = "haptics"
        const val SECTION_MONITOR = "monitor"
        const val SECTION_MOTION = "motion"
        const val SECTION_BATTERY = "battery"
        const val SECTION_NOTIFICATIONS = "notifications"
        const val SECTION_ALARM_ACCESS = "alarm_access"
        const val SECTION_APP_PERMISSIONS = "app_permissions"
        const val SECTION_BACKGROUND_SYSTEM = "background_system"
        const val SECTION_SECURITY = "security"
        const val SECTION_AUDIO = "audio"
        const val SECTION_HISTORY = "history"
        const val SECTION_TAMPER_HISTORY = SECTION_HISTORY
        const val SECTION_EVIDENCE = "evidence"
        const val SECTION_BACKUP = "backup"
        const val SECTION_LOCATION = "location"
        const val SECTION_BYPASS = "bypass"
        const val SECTION_UPDATES = "updates"
        const val SECTION_PRIVACY = "privacy"
    }

    private fun open(primary: Intent, fallback: Intent? = null) {
        if (fallback == null) {
            AndroidDeviceCompatibility.open(this, primary)
        } else {
            AndroidDeviceCompatibility.open(this, primary, fallback)
        }
    }

    private fun action(value: String, click: () -> Unit) = MaterialButton(this).apply {
        text = value
        isAllCaps = false
        cornerRadius = dp(15)
        minHeight = dp(52)
        strokeWidth = dp(1)
        strokeColor = android.content.res.ColorStateList.valueOf(getColor(R.color.tas_primary))
        backgroundTintList = android.content.res.ColorStateList.valueOf(getColor(R.color.tas_surface))
        setTextColor(getColor(R.color.tas_text))
        setOnClickListener { click() }
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(8)
        }
    }

    private fun text(value: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(getColor(color))
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        setLineSpacing(dp(3).toFloat(), 1f)
    }

    private fun space(height: Int) = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(1, dp(height))
    }

    private fun matchWrap() = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}
