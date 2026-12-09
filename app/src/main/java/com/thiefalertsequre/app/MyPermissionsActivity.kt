package com.thiefalertsequre.app

import android.Manifest
import android.app.AlarmManager
import android.app.KeyguardManager
import android.app.NotificationManager
import android.hardware.SensorPrivacyManager
import android.location.LocationManager
import android.bluetooth.BluetoothAdapter
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView

/**
 * Live permission and special-access inventory. Every status is read from Android
 * on resume; the wizard only opens a system request/settings surface after an
 * explicit tap and never tries to grant access itself.
 */
class MyPermissionsActivity : FragmentActivity() {
    private data class AccessRow(
        val id: String,
        val title: String,
        val permissionName: String,
        val feature: String,
        val status: String,
        val detail: String,
        val actionLabel: String?
    )

    private val notificationRequest = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { render() }
    private val cameraRequest = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { render() }
    private val locationRequest = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { render() }
    private val bluetoothRequest = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { render() }

    private val wizardPrefs get() = getSharedPreferences(PREFS, MODE_PRIVATE)
    private val monitorPrefs get() = getSharedPreferences(ProtectionMonitorService.PREFS, MODE_PRIVATE)
    private val monitorEnabled get() = SafePreferences.boolean(
        monitorPrefs, ProtectionMonitorService.KEY_ENABLED, ProtectionMonitorPolicy.DEFAULT_ENABLED
    )
    private val fsaaEnabled get() = AlarmPresentationSettings.isFsaaEnabled(this)
    private val autoLockEnabled get() = AlarmPresentationSettings.isAutomaticScreenLockEnabled(this)
    private val cameraEvidenceEnabled get() = CameraEvidenceCapture.isEnabled(this)
    private val a2Enabled get() = SafePreferences.boolean(
        monitorPrefs, ProtectionMonitorService.KEY_BT_ALERT_ENABLED, false
    )

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        AlarmService.ensureNotificationChannel(this)
        if (intent.getBooleanExtra(EXTRA_START_WIZARD, false)) {
            wizardPrefs.edit().putBoolean(KEY_WIZARD_ACTIVE, true).commit()
        }
        render()
    }

    override fun onResume() {
        super.onResume()
        PermissionChangeMonitor.check(this)
        render()
    }

    private fun render() {
        val palette = ThemeStore.get(this)
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(palette.background)
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(30))
        }
        scroll.addView(root)
        root.addView(text("SETTINGS • ACCESS CONTROL", 11f, palette.primary, true))
        root.addView(space(6))
        root.addView(text("My Permissions", 28f, palette.text, true).markAsPageHeading())
        root.addView(space(6))
        root.addView(text(
            "Live Android permission and special-access status. Android controls every grant. Optional features remain off until you enable and authorize them.",
            13f, palette.muted
        ))
        root.addView(space(14))

        val rows = buildRows()
        val requiredProblems = rows.filter {
            it.status.startsWith("DENIED") || it.status.startsWith("RESTRICTED")
        }
        if (requiredProblems.isNotEmpty()) {
            root.addView(card(palette) {
                addView(text("ACCESS NEEDS ATTENTION", 11f, palette.warning, true))
                addView(space(5))
                addView(text(
                    requiredProblems.joinToString("\n") { "• ${it.title}: ${it.status}" },
                    13f, palette.text
                ))
            })
            root.addView(space(10))
        }

        renderWizard(root, palette)
        root.addView(space(12))
        root.addView(text("RUNTIME PERMISSIONS, SPECIAL ACCESS & PLATFORM CAPABILITIES", 11f, palette.primary, true))
        root.addView(space(8))
        val accessSections = listOf(
            "ALARM & NOTIFICATION ACCESS" to setOf("notifications", "alarm_channel", "exact", "fullscreen", "wake_lock", "screen_wake", "oem_wake", "dnd_access", "notification_access"),
            "DEVICE AUTHENTICATION & LOCK" to setOf("secure_lock", "admin"),
            "OPTIONAL EVIDENCE & CONNECTIVITY" to setOf("camera", "camera_privacy", "location", "bluetooth"),
            "BACKGROUND & APP INSTALLATION" to setOf("battery", "oem_background", "install"),
            "PLATFORM LIMITATIONS" to setOf("system_biometric_failures")
        )
        accessSections.forEach { (heading, ids) ->
            val sectionRows = rows.filter { it.id in ids }
            if (sectionRows.isNotEmpty()) {
                root.addView(text(heading, 11f, palette.primary, true))
                root.addView(space(7))
                sectionRows.forEach { row ->
                    root.addView(card(palette) {
                        addView(text(row.title, 16f, palette.text, true))
                        addView(space(4))
                        addView(text(row.status, 11f, statusColor(row.status, palette), true))
                        addView(space(5))
                        addView(text("Android permission / access: ${row.permissionName}", 11f, palette.muted))
                        addView(space(4))
                        addView(text("Feature dependency: ${row.feature}", 12f, palette.text))
                        addView(space(4))
                        addView(text(row.detail, 12f, palette.muted))
                        row.actionLabel?.let { label ->
                            addView(space(8))
                            addView(button(label, palette) { performAction(row.id) })
                        }
                    })
                    root.addView(space(8))
                }
            }
        }

        root.addView(card(palette) {
            addView(text("GOOGLE PLAY PROTECT", 11f, palette.primary, true))
            addView(space(5))
            addView(text(
                "Status: NOT VERIFIABLE from an ordinary third-party app. Check Google Play Store → profile → Play Protect → Scan. Keep Play Protect enabled; this app does not suppress, bypass, or alter its verdict.",
                12f, palette.muted
            ))
        })
        root.addView(space(8))
        root.addView(card(palette) {
            addView(text("NOT REQUESTED BY THIS APP", 11f, palette.primary, true))
            addView(space(5))
            addView(text(
                "Do Not Disturb policy access, Notification Access (notification listener), Accessibility Service, Display over other apps, Contacts, SMS, microphone, call logs, and broad storage access are not required by the current protection features. Do not grant these unrelated accesses.",
                12f, palette.muted
            ))
        })

        val navigationShell = DashboardNavigation.wrap(this, scroll, DashboardNavigation.SETTINGS)
        setContentView(navigationShell)
        AndroidDeviceCompatibility.applySystemBarInsets(navigationShell)
        ThemeRuntime.apply(this, navigationShell)
    }

    private fun renderWizard(root: LinearLayout, palette: ThemePalette) {
        if (!wizardPrefs.getBoolean(KEY_WIZARD_ACTIVE, false) ||
            wizardPrefs.getBoolean(KEY_WIZARD_COMPLETED, false)
        ) return

        val skipped = wizardPrefs.getStringSet(KEY_WIZARD_SKIPPED, emptySet()).orEmpty()
        val pending = wizardSteps(skipped)
        if (pending.isEmpty()) {
            wizardPrefs.edit().putBoolean(KEY_WIZARD_COMPLETED, true).commit()
            root.addView(card(palette) {
                addView(text("FIRST-RUN ACCESS SETUP COMPLETE", 11f, palette.success, true))
                addView(space(5))
                addView(text(
                    "All required steps were granted or explicitly skipped. You can review and change every access item below at any time.",
                    13f, palette.muted
                ))
            })
            return
        }

        val current = pending.first()
        val title = wizardTitle(current)
        root.addView(card(palette) {
            addView(text("FIRST-RUN ACCESS WIZARD", 11f, palette.primary, true))
            addView(space(5))
            addView(text("Next required step • $title", 17f, palette.text, true))
            addView(space(5))
            addView(text("${pending.size} required access step(s) remaining.", 11f, palette.primary, true))
            addView(space(5))
            addView(text(wizardExplanation(current), 13f, palette.muted))
            addView(space(9))
            addView(button(wizardActionLabel(current), palette) { performAction(current) })
            addView(space(5))
            addView(button("Skip this step for now", palette, outlined = true) {
                val next = skipped.toMutableSet().apply { add(current) }
                wizardPrefs.edit().putStringSet(KEY_WIZARD_SKIPPED, next).commit()
                render()
            })
        })
    }

    private fun wizardSteps(skipped: Set<String>): List<String> {
        val notificationsGranted = notificationsAllowed()
        val alarmChannelImportance = if (Build.VERSION.SDK_INT >= 26) runCatching {
            getSystemService(NotificationManager::class.java)?.getNotificationChannel(AlarmService.CHANNEL_ID)?.importance
        }.getOrNull() else NotificationManager.IMPORTANCE_HIGH
        val alarmChannelReady = Build.VERSION.SDK_INT < 26 ||
            (alarmChannelImportance != null && alarmChannelImportance >= NotificationManager.IMPORTANCE_HIGH)
        val exactSupported = Build.VERSION.SDK_INT >= 31
        val exactGranted = !exactSupported || runCatching {
            getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
        }.getOrDefault(false)
        val fullScreenRequired = Build.VERSION.SDK_INT >= 34 && fsaaEnabled
        val fullScreenGranted = !fullScreenRequired || runCatching {
            getSystemService(NotificationManager::class.java).canUseFullScreenIntent()
        }.getOrDefault(false)
        val secureLockReady = runCatching {
            getSystemService(KeyguardManager::class.java).isDeviceSecure
        }.getOrDefault(false)
        val cameraAvailable = packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_FRONT)
        val bluetoothSupported = packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH) ||
            packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)
        val bluetoothGranted = Build.VERSION.SDK_INT < 31 ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        val adminRequired = autoLockEnabled || (cameraEvidenceEnabled && cameraAvailable)
        val adminActive = isDeviceAdminActive()
        val ordered = PermissionWizardPolicy.requiredSteps(
            notificationsGranted = notificationsGranted,
            alarmChannelReady = alarmChannelReady,
            exactAlarmSupported = exactSupported && monitorEnabled,
            exactAlarmGranted = exactGranted,
            fullScreenAccessRequired = fullScreenRequired,
            fullScreenAccessGranted = fullScreenGranted,
            secureDeviceLockReady = secureLockReady,
            deviceAdminRequired = adminRequired,
            deviceAdminActive = adminActive,
            cameraEvidenceEnabled = cameraEvidenceEnabled,
            cameraAvailable = cameraAvailable,
            cameraPermissionGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED,
            a2Enabled = a2Enabled,
            bluetoothConnectSupported = Build.VERSION.SDK_INT >= 31 && bluetoothSupported,
            bluetoothConnectGranted = bluetoothGranted,
            skipped = skipped
        )
        return ordered
    }

    private fun isStepSatisfied(id: String): Boolean = when (id) {
        "notifications" -> notificationsAllowed()
        "alarm_channel" -> Build.VERSION.SDK_INT < 26 || runCatching {
            val importance = getSystemService(NotificationManager::class.java)
                ?.getNotificationChannel(AlarmService.CHANNEL_ID)?.importance
            importance != null && importance >= NotificationManager.IMPORTANCE_HIGH
        }.getOrDefault(false)
        "exact" -> Build.VERSION.SDK_INT < 31 || !monitorEnabled ||
            runCatching { getSystemService(AlarmManager::class.java).canScheduleExactAlarms() }.getOrDefault(false)
        "fullscreen" -> Build.VERSION.SDK_INT < 34 || !fsaaEnabled ||
            runCatching { getSystemService(NotificationManager::class.java).canUseFullScreenIntent() }.getOrDefault(false)
        "secure_lock" -> runCatching { getSystemService(KeyguardManager::class.java).isDeviceSecure }.getOrDefault(false)
        "admin" -> !(autoLockEnabled || (cameraEvidenceEnabled && packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_FRONT))) || isDeviceAdminActive()
        "camera" -> !cameraEvidenceEnabled ||
            !packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_FRONT) ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        "bluetooth" -> !a2Enabled || Build.VERSION.SDK_INT < 31 ||
            !(packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH) ||
                packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)) ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        else -> true
    }

    private fun buildRows(): List<AccessRow> {
        val exactSupported = Build.VERSION.SDK_INT >= 31
        val exact = !exactSupported || runCatching {
            getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
        }.getOrDefault(false)
        val fullScreenSupported = Build.VERSION.SDK_INT >= 34
        val fullScreen = !fullScreenSupported || runCatching {
            getSystemService(NotificationManager::class.java).canUseFullScreenIntent()
        }.getOrDefault(false)
        val dndPolicyAccess: Boolean? = runCatching {
            getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted
        }.getOrNull()
        val notificationListenerAccess: Boolean? = runCatching {
            packageName in NotificationManagerCompat.getEnabledListenerPackages(this)
        }.getOrNull()
        val secureLock = runCatching { getSystemService(KeyguardManager::class.java).isDeviceSecure }.getOrDefault(false)
        val wakeLockGranted = ContextCompat.checkSelfPermission(
            this, Manifest.permission.WAKE_LOCK
        ) == PackageManager.PERMISSION_GRANTED
        val admin = isDeviceAdminActive()
        val batteryExempt = Build.VERSION.SDK_INT < 23 || runCatching {
            getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
        }.getOrDefault(false)
        val frontCamera = packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_FRONT)
        val cameraGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        val cameraToggleSupported = Build.VERSION.SDK_INT >= 31 && runCatching {
            getSystemService(SensorPrivacyManager::class.java).supportsSensorToggle(SensorPrivacyManager.Sensors.CAMERA)
        }.getOrDefault(false)
        val locationServicesEnabled: Boolean? = if (Build.VERSION.SDK_INT >= 28) runCatching {
            getSystemService(LocationManager::class.java).isLocationEnabled
        }.getOrNull() else null
        val locationCoarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val locationFine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val locationGranted = locationCoarse || locationFine
        val bluetoothSupported = packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH) ||
            packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)
        val bluetoothGranted = Build.VERSION.SDK_INT < 31 ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        val bluetoothRadioEnabled = runCatching {
            BluetoothAdapter.getDefaultAdapter()?.isEnabled ?: false
        }.getOrDefault(false)
        val installSupported = Build.VERSION.SDK_INT >= 26
        val installAllowed = !installSupported || runCatching { packageManager.canRequestPackageInstalls() }.getOrDefault(false)
        val oemBackground = OemBackgroundSetupPolicy.evaluate(Build.MANUFACTURER, Build.BRAND)
        val oemBackgroundStatus = if (oemBackground?.state == SetupState.NEUTRAL) {
            "NOT REQUIRED — standard Android background controls"
        } else {
            "NOT VERIFIABLE — OEM background controls are private vendor state"
        }
        val alarmChannelImportance = runCatching {
            getSystemService(NotificationManager::class.java).getNotificationChannel(AlarmService.CHANNEL_ID)?.importance
        }.getOrNull()
        val alarmChannelStatus = when {
            alarmChannelImportance == null -> "UNKNOWN — Android did not return the channel after the app's creation check"
            alarmChannelImportance == NotificationManager.IMPORTANCE_NONE -> "DENIED — alarm channel blocked"
            alarmChannelImportance != null && alarmChannelImportance < NotificationManager.IMPORTANCE_HIGH -> "RESTRICTED — channel importance is below HIGH; Android may suppress heads-up/full-screen presentation"
            else -> "GRANTED — alarm channel importance is HIGH or above"
        }
        val cameraStatus = when {
            !frontCamera -> "UNAVAILABLE — no front camera reported"
            cameraGranted -> if (cameraEvidenceEnabled) "GRANTED" else "GRANTED — feature currently OFF"
            !cameraEvidenceEnabled -> "NOT REQUIRED — photo evidence feature OFF"
            else -> runtimeDeniedStatus(Manifest.permission.CAMERA, "camera")
        }
        val locationStatus = when {
            !locationGranted && locationServicesEnabled == false -> "NOT REQUIRED — no location permission granted; Android Location services are OFF"
            !locationGranted -> "NOT REQUIRED — only for an owner-requested one-shot snapshot"
            locationServicesEnabled == false -> "RESTRICTED — Android Location services are OFF"
            locationServicesEnabled == null -> "GRANTED — permission present; system Location toggle not verifiable on this Android version"
            locationFine -> "GRANTED — precise location; Location services ON"
            else -> "GRANTED — approximate location; Location services ON"
        }
        val bluetoothStatus = when {
            !bluetoothSupported -> "UNAVAILABLE — no Bluetooth hardware reported"
            a2Enabled && !bluetoothGranted -> runtimeDeniedStatus(Manifest.permission.BLUETOOTH_CONNECT, "bluetooth")
            a2Enabled && !bluetoothRadioEnabled -> "RESTRICTED — Bluetooth radio is OFF"
            a2Enabled -> "GRANTED — permission and Bluetooth radio ON"
            bluetoothGranted && !bluetoothRadioEnabled -> "GRANTED — permission present; Bluetooth radio OFF; A2 feature currently OFF"
            Build.VERSION.SDK_INT < 31 -> "GRANTED — legacy install-time Bluetooth permission"
            bluetoothGranted -> "GRANTED — A2 feature currently OFF"
            else -> "NOT REQUIRED — trusted Bluetooth feature OFF"
        }
        val adminStatus = when {
            admin -> "GRANTED"
            autoLockEnabled || (cameraEvidenceEnabled && frontCamera) -> "DENIED — required by enabled feature"
            else -> "NOT REQUIRED — automatic lock and available front-camera evidence are OFF"
        }
        val fullscreenStatus = when {
            !fsaaEnabled -> "NOT REQUIRED — FSAA feature OFF"
            !fullScreen -> "DENIED — Android Full-screen intent access is not granted"
            alarmChannelImportance == null -> "UNKNOWN — alarm notification channel could not be read"
            alarmChannelImportance == NotificationManager.IMPORTANCE_NONE -> "DENIED — alarm notification channel is blocked"
            alarmChannelImportance < NotificationManager.IMPORTANCE_HIGH -> "RESTRICTED — alarm channel is below HIGH; Android will not launch the full-screen intent"
            !NotificationManagerCompat.from(this).areNotificationsEnabled() -> "RESTRICTED — app notifications are disabled in Android Settings"
            else -> "READY — Android Full-screen intent and HIGH-channel checks pass; OEM/device launch policy still applies"
        }
        val exactStatus = when {
            !exactSupported -> "UNAVAILABLE — no separate exact-alarm access gate"
            !monitorEnabled -> "NOT REQUIRED — charger monitor OFF"
            exact -> "GRANTED"
            else -> "DENIED — alarm deadline may use delayed fallback"
        }
        val notificationPermissionGranted = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        val appNotificationsEnabled = runCatching {
            NotificationManagerCompat.from(this).areNotificationsEnabled()
        }.getOrDefault(false)
        val notifications = notificationPermissionGranted && appNotificationsEnabled
        val notificationStatus = when {
            !notificationPermissionGranted -> runtimeDeniedStatus(Manifest.permission.POST_NOTIFICATIONS, "notifications")
            !appNotificationsEnabled -> "DENIED — app notifications disabled in Android settings"
            else -> "GRANTED"
        }
        val batteryStatus = when {
            Build.VERSION.SDK_INT < 23 -> "UNAVAILABLE — not applicable"
            batteryExempt -> "GRANTED — battery optimization exemption active"
            else -> "OPTIONAL — Android may restrict background work"
        }
        val installStatus = when {
            !installSupported -> "UNAVAILABLE — Android 7.1 and earlier"
            installAllowed -> "GRANTED"
            else -> "NOT REQUIRED — only for owner-initiated official APK updates"
        }

        return listOf(
            AccessRow("notifications", "App notifications", if (Build.VERSION.SDK_INT >= 33) "android.permission.POST_NOTIFICATIONS" else "Android app notification setting", "Foreground protection status and alarm notifications", notificationStatus, "Required for visible monitor/alarm notifications. Android 13+ uses a runtime permission; earlier versions use app notification settings.", if (notifications) null else "Enable notifications"),
            AccessRow("alarm_channel", "Anti-theft alarm notification channel", "Android notification-channel setting", "Alarm and recovery notification visibility", alarmChannelStatus, "Android can block or lower notification channels independently from the app-level notification permission. Full-screen notification eligibility also depends on channel importance.", if (alarmChannelStatus.startsWith("DENIED") || alarmChannelStatus.startsWith("RESTRICTED") || alarmChannelStatus.startsWith("UNKNOWN")) "Open alarm notification channel" else null),
            AccessRow("exact", "Alarms & reminders", "android.permission.SCHEDULE_EXACT_ALARM", "Precise charger-removal countdown and deadline recovery", exactStatus, "Android 12+ controls exact-alarm special access. If denied, the scheduler uses a fallback that can be delayed.", if (exactStatus.startsWith("DENIED")) "Open exact-alarm access" else null),
            AccessRow("fullscreen", "Full-screen intent access", "android.permission.USE_FULL_SCREEN_INTENT", "FSAA HTML lock-screen presentation", fullscreenStatus, "Android 14+ controls full-screen intent access separately. The app checks actual access and keeps alarm audio/flash independent.", if (fullscreenStatus.startsWith("DENIED")) "Open full-screen access" else null),
            AccessRow("wake_lock", "CPU wake lock", "android.permission.WAKE_LOCK", "Keep alarm processing active while the display is off", if (wakeLockGranted) "GRANTED — normal install-time permission" else "DENIED — alarm background processing may be interrupted", "WAKE_LOCK is a normal Android permission declared in the manifest; Android grants it at install time. It keeps CPU processing awake and is separate from the Activity screen-wake APIs.", null),
            AccessRow("screen_wake", "Lock-screen display & screen wake", "Activity.setShowWhenLocked(true) + Activity.setTurnScreenOn(true) / android:turnScreenOn", "Show FSAA over Keyguard and wake the display", "DECLARED — Activity flags and runtime APIs configured; actual device wake behavior not yet verified", "The FSAA Activity declares showWhenLocked and turnScreenOn in the manifest and reapplies the public Activity APIs at runtime. On supported HONOR devices, also check Settings > Notifications & status bar > Wake screen (sometimes searchable as Notifications turn on screen). This is an OEM/system notification-wake setting, not an Android Special Access permission, and the app cannot read its state through a public API. Android/OEM policy can still prevent the full-screen notification from launching the Activity.", null),
            AccessRow("oem_wake", "HONOR notification wake-screen setting", "OEM/system setting — Notifications turn on screen / Wake screen", "Allow notification arrival to wake the display on supported HONOR devices", "NOT VERIFIABLE — check manually in HONOR Settings", "HONOR documents this as Settings > Notifications & status bar > Wake screen; menu wording and availability vary by model and MagicOS version. This setting is separate from Full-screen intent access and the app cannot inspect its current value.", null),
            AccessRow("dnd_access", "Do Not Disturb policy access", "NotificationManager.isNotificationPolicyAccessGranted()", "Not used — the app does not modify Android DND policy", when (dndPolicyAccess) { true -> "NOT REQUIRED — currently granted but unused"; false -> "NOT REQUIRED — not granted"; null -> "NOT VERIFIABLE — Android did not return the DND access state" }, "The alarm uses Android alarm audio attributes and does not change DND settings or claim DND policy access. Configure Android's allowed alarms if you want alarm audio to pass through DND; this app does not override your choice.", null),
            AccessRow("notification_access", "Notification Access (notification listener)", "NotificationManagerCompat.getEnabledListenerPackages()", "Not used — the app does not read other apps' notifications", when (notificationListenerAccess) { true -> "NOT REQUIRED — currently enabled but unused"; false -> "NOT REQUIRED — not enabled"; null -> "NOT VERIFIABLE — Android did not return the listener state" }, "The app does not register a NotificationListenerService and does not need to inspect notifications from other apps.", null),
            AccessRow("secure_lock", "Secure device lock", "Android Keyguard credential (PIN / pattern / password)", "Native owner authentication and recovery", if (secureLock) "GRANTED" else "DENIED — configure a secure Android lock", "Android verifies the credential. ThiefAlertSeQure never reads or stores the PIN, pattern, password, or biometric template.", if (secureLock) null else "Open Android screen-lock settings"),
            AccessRow("admin", "Device Administrator", "DeviceAdminReceiver policies: force-lock, watch-login", "Automatic Screen Lock and failed device-credential event detection", adminStatus, "Owner activation is required. This is not Device Owner enrollment and does not grant kiosk privileges.", if (adminStatus.startsWith("DENIED")) "Activate Device Administrator" else null),
            AccessRow("camera", "Camera permission", "android.permission.CAMERA", "Optional encrypted front-camera evidence after authentication events", cameraStatus, "Only requested after you enable front-camera evidence. The CFA torch uses Android's torch API and does not need CAMERA permission.", if (!frontCamera || cameraGranted) null else if (cameraEvidenceEnabled) "Grant camera permission" else "Open photo-evidence settings"),
            AccessRow("camera_privacy", "Device-wide camera privacy toggle", "Android SensorPrivacyManager camera toggle", "System privacy control that can block all camera access", if (cameraToggleSupported) "NOT VERIFIABLE — Android reports the toggle exists but does not expose its current state to ordinary apps" else "UNAVAILABLE — no public camera privacy toggle reported", "If a capture is blocked despite CAMERA permission being granted, check Quick Settings → Camera access. Android may block camera access when the device-wide toggle is OFF. Check Quick Settings → Camera access.", if (cameraToggleSupported) "Open Android privacy settings" else null),
            AccessRow("location", "Location permission", "android.permission.ACCESS_COARSE_LOCATION / ACCESS_FINE_LOCATION", "Optional owner-requested one-shot evidence location", locationStatus, "No background location or tracking. The app requests a single bounded location fix only after you explicitly ask for it.", when { locationServicesEnabled == false -> "Open Location settings"; !locationGranted -> "Grant one-shot location access"; else -> null }),
            AccessRow("oem_background", "Manufacturer background restrictions", "OEM App launch / battery manager setting", "Background monitor reliability on OEM firmware", oemBackgroundStatus, oemBackground?.detail ?: AndroidDeviceCompatibility.backgroundSettingsGuide(Build.MANUFACTURER, Build.BRAND), if (oemBackground?.state == SetupState.NEUTRAL) null else "Open manufacturer background settings"),
            AccessRow("bluetooth", "Nearby devices / Bluetooth Connect", "android.permission.BLUETOOTH_CONNECT", "Optional trusted Bluetooth separation alert", bluetoothStatus, "Android 12+ requires Connect at runtime when you select a paired accessory. This feature does not request Bluetooth Scan; optional location access is handled separately.", when { !bluetoothSupported -> null; a2Enabled && bluetoothGranted && !bluetoothRadioEnabled -> "Open Bluetooth settings"; bluetoothGranted -> null; a2Enabled -> "Grant Bluetooth Connect"; else -> "Open Bluetooth feature settings" }),
            AccessRow("battery", "Battery optimization exemption", "android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS", "Optional background reliability recommendation", batteryStatus, "This is optional and may increase battery use. It cannot override Force stop or manufacturer-specific power controls.", if (Build.VERSION.SDK_INT < 23 || batteryExempt) null else "Review battery optimization"),
            AccessRow("install", "Install unknown apps", "android.permission.REQUEST_INSTALL_PACKAGES", "Manual owner-initiated official GitHub APK update", installStatus, "Only needed when you choose to install an update from this app. It does not install silently; Android's package installer still requires owner confirmation.", if (!installSupported || installAllowed) null else "Open install-source access"),
            AccessRow("system_biometric_failures", "System lock-screen biometric failure events", "Android platform capability", "Failed fingerprint/face attempts on native Keyguard", "PLATFORM LIMITATION — Android does not expose a public callback to ordinary apps for failed system Keyguard biometric attempts. In-app BiometricPrompt failures and Device Admin watch-login failed PIN/pattern/password attempts are supported.", "This is an Android API boundary, not a missing permission. No app setting can grant access to these system-only events.", null)
        )
    }

    private fun notificationsAllowed(): Boolean {
        val runtime = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        return runtime && runCatching { NotificationManagerCompat.from(this).areNotificationsEnabled() }.getOrDefault(false)
    }

    private fun runtimeDeniedStatus(permission: String, key: String): String {
        val restricted = wizardPrefs.getBoolean("requested_$key", false) &&
            !shouldShowRequestPermissionRationale(permission)
        return if (restricted) "RESTRICTED — Android may require App info to re-enable" else "DENIED — permission not granted"
    }

    private fun locationServicesAreOff(): Boolean = Build.VERSION.SDK_INT >= 28 &&
        runCatching { !getSystemService(LocationManager::class.java).isLocationEnabled }.getOrDefault(false)

    private fun isDeviceAdminActive(): Boolean = runCatching {
        getSystemService(DevicePolicyManager::class.java)
            .isAdminActive(ComponentName(this, ThiefAlertAdminReceiver::class.java))
    }.getOrDefault(false)

    private fun performAction(id: String) {
        when (id) {
            "notifications" -> {
                val permissionMissing = Build.VERSION.SDK_INT >= 33 &&
                    ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                val requestedBefore = wizardPrefs.getBoolean("requested_notifications", false)
                if (permissionMissing && requestedBefore &&
                    !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)
                ) {
                    openAppInfo()
                } else if (permissionMissing) {
                    wizardPrefs.edit().putBoolean("requested_notifications", true).commit()
                    notificationRequest.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
                }
            }
            "exact" -> open(
                Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName")),
                AndroidDeviceCompatibility.appInfoIntent(packageName)
            )
            "fullscreen" -> if (Build.VERSION.SDK_INT >= 34) open(
                Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:$packageName")),
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            )
            "secure_lock" -> open(Intent(Settings.ACTION_SECURITY_SETTINGS))
            "admin" -> {
                val component = ComponentName(this, ThiefAlertAdminReceiver::class.java)
                val request = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
                    .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, component)
                    .putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, "Allow ThiefAlertSeQure to lock the screen when the anti-theft alarm is activated and observe failed device-credential attempts while the alarm is active.")
                open(request, Intent(Settings.ACTION_SECURITY_SETTINGS))
            }
            "camera" -> if (cameraEvidenceEnabled) {
                if (wizardPrefs.getBoolean("requested_camera", false) &&
                    !shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)
                ) openAppInfo() else {
                    wizardPrefs.edit().putBoolean("requested_camera", true).commit()
                    cameraRequest.launch(Manifest.permission.CAMERA)
                }
            } else startActivity(Intent(this, SettingsActivity::class.java).putExtra(SettingsActivity.EXTRA_SECTION, SettingsActivity.SECTION_EVIDENCE))
            "camera_privacy" -> open(Intent(Settings.ACTION_PRIVACY_SETTINGS), Intent(Settings.ACTION_SETTINGS))
            "oem_background" -> open(
                AndroidDeviceCompatibility.launchControlSettingsIntent(
                    Build.MANUFACTURER, Build.BRAND, packageName,
                    AndroidDeviceCompatibility.LaunchControl.RUN_IN_BACKGROUND
                ),
                Intent(Settings.ACTION_SETTINGS)
            )
            "location" -> {
                if (locationServicesAreOff()) {
                    open(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS), Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                } else {
                val requestedBefore = wizardPrefs.getBoolean("requested_location", false)
                val permanentlyDenied = requestedBefore &&
                    !shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_COARSE_LOCATION) &&
                    !shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION)
                if (permanentlyDenied) openAppInfo() else {
                    wizardPrefs.edit().putBoolean("requested_location", true).commit()
                    locationRequest.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION))
                }
                }
            }
            "bluetooth" -> {
                val connectGranted = Build.VERSION.SDK_INT < 31 ||
                    ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
                when {
                    !a2Enabled -> startActivity(Intent(this, BluetoothCenterActivity::class.java))
                    !connectGranted && wizardPrefs.getBoolean("requested_bluetooth", false) &&
                        !shouldShowRequestPermissionRationale(Manifest.permission.BLUETOOTH_CONNECT) -> openAppInfo()
                    !connectGranted -> {
                        wizardPrefs.edit().putBoolean("requested_bluetooth", true).commit()
                        bluetoothRequest.launch(Manifest.permission.BLUETOOTH_CONNECT)
                    }
                    else -> open(Intent(Settings.ACTION_BLUETOOTH_SETTINGS), Intent(Settings.ACTION_SETTINGS))
                }
            }
            "battery" -> if (Build.VERSION.SDK_INT >= 23) open(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")),
                Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
            )
            "install" -> if (Build.VERSION.SDK_INT >= 26) open(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")),
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
            )
            "alarm_channel" -> open(
                Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                    .putExtra(Settings.EXTRA_CHANNEL_ID, AlarmService.CHANNEL_ID),
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            )
        }
        render()
    }

    private fun open(primary: Intent, fallback: Intent? = null) {
        if (fallback != null) {
            AndroidDeviceCompatibility.open(this, primary, fallback)
        } else {
            AndroidDeviceCompatibility.open(this, primary)
        }
    }

    private fun openAppInfo() = open(AndroidDeviceCompatibility.appInfoIntent(packageName))

    private fun wizardTitle(id: String): String = when (id) {
        "notifications" -> "App notifications"
        "alarm_channel" -> "High-importance alarm channel"
        "exact" -> "Alarms & reminders"
        "fullscreen" -> "Full-screen alarm presentation"
        "secure_lock" -> "Secure Android lock screen"
        "admin" -> "Device Administrator"
        "camera" -> "Front-camera evidence permission"
        "bluetooth" -> "Nearby devices / Bluetooth Connect"
        else -> "Android access"
    }

    private fun wizardExplanation(id: String): String = when (id) {
        "notifications" -> "Allow notifications so Android can show the persistent protection status and active-alarm recovery controls. The app does not read other apps' notifications."
        "alarm_channel" -> "Keep the Anti-theft alarm notification channel at HIGH importance so Android can present the active alarm notification. If FSAA is enabled, high importance also supports full-screen alarm presentation. Android owns this setting; the app will not override a lower importance chosen by you."
        "exact" -> "Allow Alarms & reminders so the single 10-second charger-removal countdown and its deadline recovery can be scheduled accurately. Android may delay fallback alarms if this access is denied."
        "fullscreen" -> "Allow full-screen intent access so the original FSAA HTML presentation can open when the alarm activates. Audio and flash remain independent if Android denies this access."
        "secure_lock" -> "Set a device PIN, pattern, or password in Android. The app relies on Android's own Keyguard and never receives the credential."
        "admin" -> "Activate Device Administrator only if you want Automatic Screen Lock or failed device-credential event detection. Android displays the policy disclosure and you can deactivate it later."
        "camera" -> "You enabled encrypted front-camera evidence. Grant CAMERA so the app can capture a still after authentication events while its Activity is visible. No background camera service is used."
        "bluetooth" -> "You enabled trusted Bluetooth separation alerts. Grant Nearby devices / Bluetooth Connect so the app can read the selected paired accessory state. This feature does not request Bluetooth Scan; optional location access is handled separately."
        else -> "Review the exact Android access required by this feature."
    }

    private fun wizardActionLabel(id: String): String = when (id) {
        "notifications" -> "Grant / open notification settings"
        "alarm_channel" -> "Open alarm channel settings"
        "exact" -> "Open Alarms & reminders"
        "fullscreen" -> "Open full-screen intent access"
        "secure_lock" -> "Open Android screen-lock settings"
        "admin" -> "Activate Device Administrator"
        "camera" -> "Grant camera permission"
        "bluetooth" -> "Grant Bluetooth Connect"
        else -> "Open Android settings"
    }

    private fun statusColor(status: String, palette: ThemePalette): Int = when {
        status.startsWith("GRANTED") || status.startsWith("READY") -> palette.success
        status.startsWith("DENIED") || status.startsWith("RESTRICTED") -> palette.warning
        status.startsWith("UNAVAILABLE") || status.startsWith("NOT REQUIRED") || status.startsWith("OPTIONAL") -> palette.muted
        else -> palette.primary
    }

    private fun card(palette: ThemePalette, content: LinearLayout.() -> Unit): MaterialCardView {
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
            content()
        }
        return MaterialCardView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            radius = dp(16).toFloat()
            cardElevation = 0f
            strokeWidth = dp(1)
            strokeColor = palette.variant
            setCardBackgroundColor(palette.surface)
            addView(body)
        }
    }

    private fun button(
        label: String,
        palette: ThemePalette,
        outlined: Boolean = false,
        click: () -> Unit
    ) = MaterialButton(this).apply {
        text = label
        isAllCaps = false
        minHeight = dp(48)
        cornerRadius = dp(13)
        backgroundTintList = android.content.res.ColorStateList.valueOf(
            if (outlined) palette.surface else palette.primary
        )
        setTextColor(if (outlined) palette.text else palette.onPrimary)
        strokeWidth = if (outlined) dp(1) else 0
        strokeColor = android.content.res.ColorStateList.valueOf(palette.variant)
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        setOnClickListener { click() }
    }

    private fun text(value: String, size: Float, color: Int, bold: Boolean = false) =
        TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
            setLineSpacing(dp(2).toFloat(), 1f)
        }

    private fun space(height: Int) = android.view.View(this).apply {
        layoutParams = LinearLayout.LayoutParams(1, dp(height))
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val PREFS = "my_permissions_wizard_v1"
        private const val KEY_WIZARD_ACTIVE = "wizard_active"
        private const val KEY_WIZARD_COMPLETED = "wizard_completed"
        private const val KEY_WIZARD_SKIPPED = "wizard_skipped"
        const val EXTRA_START_WIZARD = "start_my_permissions_wizard"

        fun shouldLaunchFirstRunWizard(context: android.content.Context): Boolean =
            !context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
                .getBoolean("first_run_shown", false)

        fun markFirstRunWizardLaunched(context: android.content.Context) {
            context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).edit()
                .putBoolean("first_run_shown", true)
                .putBoolean(KEY_WIZARD_ACTIVE, true)
                .commit()
        }
    }
}
