package com.thiefalertsequre.app

import android.app.Notification
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

class AlarmService : Service() {
    private var player: MediaPlayer? = null
    private var secondaryPlayer: MediaPlayer? = null
    private var toneController: AlarmToneController? = null
    private var audioManager: AudioManager? = null
    private var audioFocusRequest: AudioFocusRequest? = null
    private var vibrator: Vibrator? = null
    private var hapticsActive = false
    private var activeHapticPattern: AlarmHapticPattern? = null
    private var flashController: AlarmFlashController? = null
    private var thermalFlashSuppressed = false
    private var thermalFlashController: ThermalFlashController? = null
    private var fsaaIntentPublishedForAlarmAt = 0L
    private var foregroundNotificationStarted = false
    private var activeAlarmWakeLock: PowerManager.WakeLock? = null
    private val audioFocusListener = AudioManager.OnAudioFocusChangeListener { change ->
        val label = when (change) {
            AudioManager.AUDIOFOCUS_GAIN -> "GAIN"
            AudioManager.AUDIOFOCUS_LOSS -> "LOSS"
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> "LOSS_TRANSIENT"
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> "LOSS_TRANSIENT_CAN_DUCK"
            else -> "UNKNOWN($change)"
        }
        LocalTamperHistory.record(this, "alarm_audio_focus_changed", "Android reported audio focus $label; alarm output remains independently managed")
    }
    private val channelId = CHANNEL_ID
    private val volumeHandler = Handler(Looper.getMainLooper())
    private val volumeEnforcement = object : Runnable {
        override fun run() {
            if (ProtectionStore(this@AlarmService).read().mode != ProtectionMode.ALARM_TRIGGERED) return
            if (!hasAnyAlarmAudioEnabled()) {
                restoreAlarmVolumeIfNeeded()
                return
            }
            AlarmVolumeController.enforceMaximum(getSystemService(AudioManager::class.java))
            volumeHandler.postDelayed(this, VOLUME_ENFORCEMENT_INTERVAL_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 29) {
            thermalFlashController = runCatching {
                ThermalFlashController(this) { suppressFlash ->
                    thermalFlashSuppressed = suppressFlash
                    if (suppressFlash) {
                        flashController?.stop()
                        flashController = null
                        LocalTamperHistory.record(this, "alarm_flash_thermal_suppressed", "Android thermal status is severe or higher; audio alarm continues")
                    } else {
                        LocalTamperHistory.record(this, "alarm_flash_thermal_resumed", "Android thermal status returned below severe; optional flash may resume")
                        syncAlarmFlash()
                    }
                }.also { thermalFlashSuppressed = it.start() }
            }.getOrNull()
        }
        ensureNotificationChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val currentMode = ProtectionStore(this).read().mode
        if (intent?.action == ACTION_STOP_IF_AUTHENTICATED &&
            currentMode != ProtectionMode.ALARM_TRIGGERED
        ) {
            LocalTamperHistory.record(this, "alarm_authenticated_stop_command_accepted", "Persisted protection state is no longer ALARM_TRIGGERED; cancelling all alarm outputs")
            stopAlarm()
            if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE)
            else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_STOP_IF_AUTHENTICATED &&
            currentMode == ProtectionMode.ALARM_TRIGGERED
        ) {
            LocalTamperHistory.record(this, "alarm_authenticated_stop_command_rejected", "Alarm remains latched; no alarm output was stopped")
        }
        if (currentMode != ProtectionMode.ALARM_TRIGGERED) {
            LocalTamperHistory.record(this, "alarm_service_rejected", "Protection state was not ALARM_TRIGGERED")
            stopAlarm()
            if (Build.VERSION.SDK_INT >= 24) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            // Promote immediately before locking the device; lockNow() may
            // turn the display off and must not delay the FGS startup deadline.
            if (!foregroundNotificationStarted) {
                startForeground(NOTIFICATION_ID, notification())
                foregroundNotificationStarted = true
            }
            if (hasAnyEnabledAlarmOutput()) acquireActiveAlarmWakeLock() else releaseActiveAlarmWakeLock()
            BatchThreeUiBridge.refresh(this)
            AlarmRecoveryCoordinator.onServiceStarted(this)
            // ProtectionEngine owns the only ten-second countdown. Once the
            // state reaches ALARM_TRIGGERED, request the optional device lock and
            // launch every enabled alarm output immediately in this same event.
            val alarmStartedAt = ProtectionStore(this).read().changedAtEpochMs
            lockDeviceIfAdminEnabled(alarmStartedAt)
            LocalTamperHistory.record(this, "alarm_service_started", "Foreground alarm active; the single charger-removal countdown has expired")
        } catch (error: Exception) {
            LocalTamperHistory.record(this, "alarm_service_start_failed", error.javaClass.simpleName + ": " + error.message)
            AlarmRecoveryCoordinator.onStartFailure(
                this, "Android refused to keep the alarm foreground service running"
            )
            releaseActiveAlarmWakeLock()
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_REFRESH_FLASH) {
            flashController?.stop()
            flashController = null
        }
        startAlarmOutputsImmediately()
        return START_STICKY
    }

    /**
     * Start FSAA and all independently enabled alarm outputs immediately after
     * the single ProtectionEngine charger-removal countdown has latched the alarm.
     */
    private fun acquireActiveAlarmWakeLock() {
        val powerManager = getSystemService(PowerManager::class.java)
        val lock = activeAlarmWakeLock ?: runCatching {
            powerManager.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "$packageName:ActiveAlarmOutputs"
            ).apply { setReferenceCounted(false) }
        }.getOrElse { error ->
            LocalTamperHistory.record(
                this, "alarm_wake_lock_create_failed",
                error.javaClass.simpleName + ": " + error.message
            )
            return
        }.also { activeAlarmWakeLock = it }
        if (!lock.isHeld) {
            runCatching { lock.acquire() }.onFailure { error ->
                LocalTamperHistory.record(
                    this, "alarm_wake_lock_acquire_failed",
                    error.javaClass.simpleName + ": " + error.message
                )
            }
        }
    }

    private fun releaseActiveAlarmWakeLock() {
        val lock = activeAlarmWakeLock ?: return
        if (lock.isHeld) {
            runCatching { lock.release() }.onFailure { error ->
                LocalTamperHistory.record(
                    this, "alarm_wake_lock_release_failed",
                    error.javaClass.simpleName + ": " + error.message
                )
            }
        }
        activeAlarmWakeLock = null
    }

    private fun startAlarmOutputsImmediately() {
        val state = ProtectionStore(this).read()
        if (state.mode != ProtectionMode.ALARM_TRIGGERED) {
            releaseActiveAlarmWakeLock()
            return
        }
        if (hasAnyEnabledAlarmOutput()) acquireActiveAlarmWakeLock() else releaseActiveAlarmWakeLock()

        // Remove the separate FSAA notification left by earlier app builds.
        // Current builds use the single foreground notification (ID 42) for both
        // monitoring and the optional full-screen presentation.
        runCatching {
            getSystemService(NotificationManager::class.java).cancel(LEGACY_FSAA_NOTIFICATION_ID)
        }.onFailure {
            LocalTamperHistory.record(
                this, "fsaa_legacy_notification_cleanup_failed",
                it.javaClass.simpleName + ": " + it.message
            )
        }

        if (AlarmPresentationSettings.isFsaaEnabled(this)) {
            if (fsaaIntentPublishedForAlarmAt != state.changedAtEpochMs) {
                // Upgrade the existing foreground-service notification in place.
                // A second notification creates a duplicate lock-screen alert and
                // remains visible when Android denies Full-Screen Intent access.
                // Keeping one stable ID preserves the FGS while allowing Android
                // to evaluate the FSAA PendingIntent after the optional device lock.
                runCatching {
                    val fsiEligible = isFsaaNotificationEligible()
                    startForeground(NOTIFICATION_ID, notification(launchFsaa = true))
                    if (fsiEligible) {
                        fsaaIntentPublishedForAlarmAt = state.changedAtEpochMs
                        getSharedPreferences(FsaaAlarmActivity.DIAGNOSTICS_PREFS, MODE_PRIVATE).edit()
                            .putLong(FsaaAlarmActivity.KEY_LAST_NOTIFICATION_POSTED_ALARM_AT, state.changedAtEpochMs)
                            .remove(FsaaAlarmActivity.KEY_LAST_NOTIFICATION_FAILED_ALARM_AT)
                            .remove(FsaaAlarmActivity.KEY_LAST_LAUNCH_NOT_OBSERVED_ALARM_AT)
                            .commit()
                        LocalTamperHistory.record(
                            this, "fsaa_full_screen_notification_published",
                            "Eligible full-screen alarm notification posted immediately at alarm activation"
                        )
                        scheduleFsaaLaunchWatchdog(state.changedAtEpochMs)
                    } else {
                        // Do not mark a gated notification as published. If the owner
                        // grants access or restores channel importance while the alarm
                        // is active, PermissionChangeMonitor can retry the FSI update.
                        fsaaIntentPublishedForAlarmAt = 0L
                        getSharedPreferences(FsaaAlarmActivity.DIAGNOSTICS_PREFS, MODE_PRIVATE).edit()
                            .remove(FsaaAlarmActivity.KEY_LAST_NOTIFICATION_POSTED_ALARM_AT)
                            .remove(FsaaAlarmActivity.KEY_LAST_LAUNCH_NOT_OBSERVED_ALARM_AT)
                            .commit()
                        LocalTamperHistory.record(
                            this, "fsaa_full_screen_notification_gated",
                            "FSAA is ON but Android full-screen access, app notifications, or HIGH alarm-channel eligibility is not satisfied"
                        )
                    }
                }.onFailure {
                    getSharedPreferences(FsaaAlarmActivity.DIAGNOSTICS_PREFS, MODE_PRIVATE).edit()
                        .putLong(FsaaAlarmActivity.KEY_LAST_NOTIFICATION_FAILED_ALARM_AT, state.changedAtEpochMs)
                        .commit()
                    LocalTamperHistory.record(
                        this, "fsaa_full_screen_notification_failed",
                        it.javaClass.simpleName + ": " + it.message
                    )
                }
            }
        } else {
            // Close an already-visible FSAA Activity immediately when the owner
            // switches the presentation OFF during an active alarm. The broadcast
            // is package-scoped and received only by this app's non-exported Activity.
            runCatching {
                sendBroadcast(
                    Intent(FsaaAlarmActivity.ACTION_DISABLE_PRESENTATION)
                        .setPackage(packageName)
                )
                LocalTamperHistory.record(
                    this, "fsaa_presentation_disable_dispatched",
                    "Owner disabled FSAA during an active alarm; close signal sent to any visible FSAA Activity"
                )
            }.onFailure {
                LocalTamperHistory.record(
                    this, "fsaa_presentation_disable_dispatch_failed",
                    it.javaClass.simpleName + ": " + it.message
                )
            }
            // Keep the one persistent FGS notification; do not create or cancel
            // a separate FSAA notification when the owner turns presentation OFF.
            if (foregroundNotificationStarted) {
                runCatching { startForeground(NOTIFICATION_ID, notification()) }
            }
            fsaaIntentPublishedForAlarmAt = 0L
        }
        syncPrimaryAlarm()
        syncAlarmFlash()
        syncSecondaryAlarm()
        syncAlarmHaptics()
        syncVolumeEnforcement()
        LocalTamperHistory.record(
            this, "fsaa_alarm_outputs_started",
            "All owner-enabled FSAA, primary/secondary audio, CFA flash, and haptic outputs were synchronized immediately; disabled outputs remained off"
        )
    }

    private fun isFsaaNotificationEligible(): Boolean {
        if (!AlarmPresentationSettings.isFsaaEnabled(this)) return false
        val manager = getSystemService(NotificationManager::class.java)
        val fullScreenAccess = Build.VERSION.SDK_INT < 34 ||
            runCatching { manager.canUseFullScreenIntent() }.getOrDefault(false)
        val channelImportance = runCatching {
            manager.getNotificationChannel(channelId)?.importance
        }.getOrNull()
        val appNotificationsEnabled = androidx.core.app.NotificationManagerCompat
            .from(this).areNotificationsEnabled()
        return fullScreenAccess && appNotificationsEnabled &&
            channelImportance != null &&
            channelImportance >= NotificationManager.IMPORTANCE_HIGH
    }

    /**
     * Distinguish a posted Full-Screen Intent from an Activity launch actually
     * received by the app. Only flag a miss while Android is locked or the
     * display is off, where FSI is expected to launch rather than show a HUN.
     */
    private fun scheduleFsaaLaunchWatchdog(alarmStartedAt: Long) {
        volumeHandler.postDelayed({
            val current = ProtectionStore(this).read()
            if (current.mode != ProtectionMode.ALARM_TRIGGERED ||
                current.changedAtEpochMs != alarmStartedAt ||
                !AlarmPresentationSettings.isFsaaEnabled(this)
            ) return@postDelayed

            val keyguardLocked = runCatching {
                getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked
            }.getOrDefault(false)
            val displayInteractive = runCatching {
                getSystemService(PowerManager::class.java).isInteractive
            }.getOrDefault(true)
            if (!keyguardLocked && displayInteractive) return@postDelayed

            val observedAlarmAt = getSharedPreferences(
                FsaaAlarmActivity.DIAGNOSTICS_PREFS, MODE_PRIVATE
            ).getLong(FsaaAlarmActivity.KEY_LAST_LAUNCH_ALARM_AT, 0L)
            if (observedAlarmAt != alarmStartedAt) {
                getSharedPreferences(FsaaAlarmActivity.DIAGNOSTICS_PREFS, MODE_PRIVATE).edit()
                    .putLong(FsaaAlarmActivity.KEY_LAST_LAUNCH_NOT_OBSERVED_ALARM_AT, alarmStartedAt)
                    .commit()
                val notificationManager = getSystemService(NotificationManager::class.java)
                val fullScreenAccess = Build.VERSION.SDK_INT < 34 ||
                    runCatching { notificationManager.canUseFullScreenIntent() }.getOrDefault(false)
                val channelImportance = runCatching {
                    notificationManager.getNotificationChannel(channelId)?.importance
                }.getOrNull()
                LocalTamperHistory.record(
                    this,
                    "fsaa_activity_launch_not_observed",
                    "Android did not deliver FSAA Activity within 4 seconds while keyguardLocked=" +
                        keyguardLocked + "; displayInteractive=" + displayInteractive +
                        "; fullScreenAccess=" + fullScreenAccess +
                        "; alarmChannelImportance=" + (channelImportance?.toString() ?: "unknown")
                )
            }
        }, FSAA_LAUNCH_WATCHDOG_DELAY_MS)
    }

    /**
     * The torch is an independent visual alarm output. It starts only after the
     * persisted state has been verified as ALARM_TRIGGERED in onStartCommand.
     * Failure to access a flash unit never blocks or stops alarm audio.
     */
    private fun syncAlarmFlash() {
        val state = ProtectionStore(this).read()
        val alarmActive = state.mode == ProtectionMode.ALARM_TRIGGERED
        if (alarmActive && !thermalFlashSuppressed && AlarmFlashSettings.isEnabled(this) && AlarmFlashSettings.shouldRun(state.mode)) {
            val controller = flashController ?: AlarmFlashController(this) { event, detail ->
                LocalTamperHistory.record(this, event, detail)
            }.also { flashController = it }
            controller.start()
        } else {
            flashController?.stop()
            flashController = null
        }
    }

    private fun syncPrimaryAlarm() {
        val shouldRun = ProtectionStore(this).read().mode == ProtectionMode.ALARM_TRIGGERED &&
            AlarmSoundStore.isAlarmSoundEnabled(this)
        if (!shouldRun) {
            stopPrimaryAlarmAudio()
            return
        }
        if (player == null && toneController == null) startAlarmAudio()
    }

    private fun stopPrimaryAlarmAudio() {
        runCatching { toneController?.stop() }
        toneController = null
        runCatching { player?.stop() }
        runCatching { player?.release() }
        player = null
        releaseAudioFocusIfNoAlarmAudio()
    }

    private fun requestSecondaryAlarmAudioFocusAndVolume() {
        val audio = getSystemService(AudioManager::class.java)
        audioManager = audio
        if (!AlarmVolumeController.raiseToMaximum(this, audio)) {
            LocalTamperHistory.record(this, "secondary_alarm_volume_raise_unconfirmed", "Secondary alarm startup continued, but maximum alarm-stream volume was not confirmed")
        }
        requestAlarmAudioFocus(AudioAttributes.CONTENT_TYPE_SONIFICATION)
    }

    private fun requestAlarmAudioFocus(contentType: Int) {
        val audio = getSystemService(AudioManager::class.java)
        audioManager = audio
        if (Build.VERSION.SDK_INT >= 26) {
            if (audioFocusRequest != null) return
            val attributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(contentType)
                .build()
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attributes)
                .setOnAudioFocusChangeListener(audioFocusListener)
                .setWillPauseWhenDucked(false)
                .build()
            audioFocusRequest = request
            runCatching { audio.requestAudioFocus(request) }.onFailure {
                LocalTamperHistory.record(this, "alarm_audio_focus_request_failed", it.javaClass.simpleName + ": " + it.message)
            }
        } else {
            @Suppress("DEPRECATION")
            runCatching {
                audio.requestAudioFocus(audioFocusListener, AudioManager.STREAM_ALARM, AudioManager.AUDIOFOCUS_GAIN)
            }.onFailure {
                LocalTamperHistory.record(this, "alarm_audio_focus_request_failed", it.javaClass.simpleName + ": " + it.message)
            }
        }
    }

    private fun releaseAudioFocusIfNoAlarmAudio() {
        if (hasAnyAlarmAudioEnabled()) return
        audioManager?.let { manager ->
            if (Build.VERSION.SDK_INT >= 26) {
                audioFocusRequest?.let { request -> runCatching { manager.abandonAudioFocusRequest(request) } }
            } else {
                @Suppress("DEPRECATION")
                runCatching { manager.abandonAudioFocus(audioFocusListener) }
            }
        }
        audioFocusRequest = null
        audioManager = null
    }

    private fun hasAnyAlarmAudioEnabled(): Boolean =
        AlarmSoundStore.isAlarmSoundEnabled(this) || secondaryPlayer != null

    private fun hasAnyEnabledAlarmOutput(): Boolean =
        AlarmPresentationSettings.isFsaaEnabled(this) ||
            AlarmSoundStore.isAlarmSoundEnabled(this) ||
            AlarmFlashSettings.isEnabled(this) ||
            AlarmHapticsPolicy.isEnabled(this)

    private fun syncVolumeEnforcement() {
        volumeHandler.removeCallbacks(volumeEnforcement)
        if (ProtectionStore(this).read().mode == ProtectionMode.ALARM_TRIGGERED && hasAnyAlarmAudioEnabled()) {
            volumeHandler.post(volumeEnforcement)
        } else if (ProtectionStore(this).read().mode == ProtectionMode.ALARM_TRIGGERED) {
            restoreAlarmVolumeIfNeeded()
        }
    }

    private fun restoreAlarmVolumeIfNeeded() {
        val restored = runCatching {
            AlarmVolumeController.restore(this, getSystemService(AudioManager::class.java))
        }.getOrElse { error ->
            LocalTamperHistory.record(this, "alarm_volume_restore_exception", error.javaClass.simpleName + ": " + error.message)
            false
        }
        if (!restored) {
            LocalTamperHistory.record(this, "alarm_volume_restore_unconfirmed", "Alarm audio is OFF, but Android did not confirm restoration of the saved alarm volume")
        }
    }

    /** Optional looping secondary alarm; it never replaces or gates the primary alarm. */
    private fun syncSecondaryAlarm() {
        val state = ProtectionStore(this).read()
        val shouldRun = state.mode == ProtectionMode.ALARM_TRIGGERED &&
            AlarmSoundStore.isSecondaryAlarmEnabled(this)
        if (!shouldRun) {
            stopSecondaryAlarm()
            return
        }
        if (secondaryPlayer != null) return
        val uri = AlarmSoundStore.uri(this, AlarmSoundStore.ALERT)
        if (uri == null || !AlarmSoundStore.isReadable(this, AlarmSoundStore.ALERT)) {
            LocalTamperHistory.record(this, "secondary_alarm_unavailable", "Secondary alarm is enabled but its owner-selected alert sound is missing or unreadable")
            releaseAudioFocusIfNoAlarmAudio()
            return
        }
        requestSecondaryAlarmAudioFocusAndVolume()
        val media = MediaPlayer()
        secondaryPlayer = media
        try {
            media.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            media.setDataSource(this, uri)
            media.setWakeMode(this, android.os.PowerManager.PARTIAL_WAKE_LOCK)
            media.isLooping = true
            media.setOnPreparedListener { prepared ->
                if (secondaryPlayer === prepared &&
                    ProtectionStore(this).read().mode == ProtectionMode.ALARM_TRIGGERED &&
                    AlarmSoundStore.isSecondaryAlarmEnabled(this)
                ) {
                    runCatching {
                        prepared.start()
                        LocalTamperHistory.record(this, "secondary_alarm_started", "Owner-enabled secondary alarm is looping independently")
                    }.onFailure {
                        LocalTamperHistory.record(this, "secondary_alarm_start_failed", it.javaClass.simpleName + ": " + it.message)
                        stopSecondaryAlarm()
                    }
                } else if (secondaryPlayer === prepared) {
                    stopSecondaryAlarm()
                } else {
                    runCatching { prepared.release() }
                }
            }
            media.setOnErrorListener { failed, what, extra ->
                LocalTamperHistory.record(this, "secondary_alarm_playback_failed", "Secondary MediaPlayer error $what/$extra; primary alarm remains active")
                if (secondaryPlayer === failed) secondaryPlayer = null
                runCatching { failed.release() }
                releaseAudioFocusIfNoAlarmAudio()
                syncVolumeEnforcement()
                true
            }
            media.prepareAsync()
            LocalTamperHistory.record(this, "secondary_alarm_preparing", "Preparing independent owner-selected secondary alarm")
        } catch (error: Exception) {
            LocalTamperHistory.record(this, "secondary_alarm_open_failed", error.javaClass.simpleName + ": " + error.message)
            stopSecondaryAlarm()
        }
    }

    private fun stopSecondaryAlarm() {
        val active = secondaryPlayer
        secondaryPlayer = null
        runCatching { active?.stop() }
        runCatching { active?.release() }
        releaseAudioFocusIfNoAlarmAudio()
    }

    private fun requestToneAudioFocus() {
        val audio = getSystemService(AudioManager::class.java)
        audioManager = audio
        if (!AlarmVolumeController.raiseToMaximum(this, audio)) {
            LocalTamperHistory.record(this, "alarm_volume_raise_unconfirmed", "Built-in tone startup continued, but maximum alarm-stream volume was not confirmed")
        }
        requestAlarmAudioFocus(AudioAttributes.CONTENT_TYPE_SONIFICATION)
    }

    private fun handleTonePresetFailure(error: Throwable) {
        LocalTamperHistory.record(this, "alarm_tone_preset_failed", error.javaClass.simpleName + ": " + error.message)
        volumeHandler.post {
            toneController?.stop()
            toneController = null
            if (ProtectionStore(this).read().mode == ProtectionMode.ALARM_TRIGGERED &&
                AlarmSoundStore.isAlarmSoundEnabled(this) && player == null
            ) {
                val defaultUri = Uri.parse("android.resource://$packageName/${R.raw.default_alarm}")
                startAlarmAudio(defaultUri, true, defaultUri)
            }
        }
    }

    private fun startAlarmAudio() {
        if (!AlarmSoundStore.isAlarmSoundEnabled(this) ||
            ProtectionStore(this).read().mode != ProtectionMode.ALARM_TRIGGERED
        ) return
        val defaultUri = Uri.parse("android.resource://$packageName/${R.raw.default_alarm}")
        val selectedUri = AlarmSoundStore.uri(this, AlarmSoundStore.ALARM)
        if (selectedUri == null) {
            val preset = AlarmSoundStore.selectedBuiltInPreset(this)
            if (preset != AlarmTonePreset.DEFAULT_AUDIO) {
                val controller = AlarmToneController(volumeHandler, preset) { error ->
                    handleTonePresetFailure(error)
                }
                requestToneAudioFocus()
                toneController = controller
                if (controller.start()) {
                    LocalTamperHistory.record(this, "alarm_tone_preset_started", "Built-in alarm tone preset active: ${preset.name}")
                    return
                }
                toneController = null
            }
        }
        startAlarmAudio(selectedUri ?: defaultUri, selectedUri == null, defaultUri)
    }

    private fun startAlarmAudio(soundUri: Uri, usingDefault: Boolean, defaultUri: Uri) {
        if (!AlarmSoundStore.isAlarmSoundEnabled(this) ||
            ProtectionStore(this).read().mode != ProtectionMode.ALARM_TRIGGERED
        ) return
        val audio = getSystemService(AudioManager::class.java)
        audioManager = audio
        if (!AlarmVolumeController.raiseToMaximum(this, audio)) {
            LocalTamperHistory.record(this, "alarm_volume_raise_unconfirmed", "Alarm audio startup continued, but maximum alarm-stream volume was not confirmed")
        }
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        requestAlarmAudioFocus(AudioAttributes.CONTENT_TYPE_SONIFICATION)

        val media = MediaPlayer()
        player = media
        try {
            media.setAudioAttributes(attributes)
            media.setDataSource(this, soundUri)
            media.setWakeMode(this, android.os.PowerManager.PARTIAL_WAKE_LOCK)
            media.isLooping = true
            media.setOnPreparedListener { prepared ->
                if (player === prepared &&
                    ProtectionStore(this).read().mode == ProtectionMode.ALARM_TRIGGERED &&
                    AlarmSoundStore.isAlarmSoundEnabled(this)
                ) {
                    runCatching {
                        prepared.start()
                        LocalTamperHistory.record(
                            this,
                            "alarm_audio_playing",
                            if (usingDefault) "Built-in default alarm started and looping" else "Owner-selected alarm started and looping"
                        )
                    }.onFailure {
                        LocalTamperHistory.record(this, "alarm_audio_start_failed", it.javaClass.simpleName + ": " + it.message)
                        if (player === prepared) player = null
                        runCatching { prepared.release() }
                        if (AlarmSoundStore.isAlarmSoundEnabled(this)) {
                            if (!usingDefault) startAlarmAudio(defaultUri, true, defaultUri)
                            else startVibrationFallback()
                        }
                    }
                } else {
                    if (player === prepared) player = null
                    runCatching { prepared.release() }
                }
            }
            media.setOnErrorListener { failed, what, extra ->
                LocalTamperHistory.record(this, "alarm_audio_decode_failed", "MediaPlayer error $what/$extra")
                if (player === failed) player = null
                runCatching { failed.release() }
                if (ProtectionStore(this).read().mode == ProtectionMode.ALARM_TRIGGERED &&
                    AlarmSoundStore.isAlarmSoundEnabled(this) && !usingDefault
                ) {
                    startAlarmAudio(defaultUri, true, defaultUri)
                } else if (ProtectionStore(this).read().mode == ProtectionMode.ALARM_TRIGGERED &&
                    AlarmSoundStore.isAlarmSoundEnabled(this)
                ) {
                    startVibrationFallback()
                }
                true
            }
            media.prepareAsync()
            LocalTamperHistory.record(
                this,
                "alarm_audio_preparing",
                if (usingDefault) "Preparing built-in default alarm" else "Preparing owner-selected alarm override"
            )
        } catch (error: Exception) {
            if (player === media) player = null
            runCatching { media.release() }
            LocalTamperHistory.record(this, "alarm_audio_open_failed", error.javaClass.simpleName + ": " + error.message)
            if (AlarmSoundStore.isAlarmSoundEnabled(this)) {
                if (!usingDefault) startAlarmAudio(defaultUri, true, defaultUri) else startVibrationFallback()
            }
        }
    }

    private fun syncAlarmHaptics() {
        val state = ProtectionStore(this).read()
        val shouldRun = state.mode == ProtectionMode.ALARM_TRIGGERED &&
            AlarmHapticsPolicy.isEnabled(this)
        if (!shouldRun) {
            runCatching { vibrator?.cancel() }
            vibrator = null
            hapticsActive = false
            activeHapticPattern = null
            return
        }
        val selectedPattern = AlarmHapticsPolicy.readPattern(this)
        if (hapticsActive && activeHapticPattern == selectedPattern) return
        runCatching { vibrator?.cancel() }
        val deviceVibrator = getSystemService(Vibrator::class.java)
        if (deviceVibrator == null || !deviceVibrator.hasVibrator()) {
            LocalTamperHistory.record(this, "alarm_haptics_unavailable", "Selected vibration output is not available; audio alarm remains active")
            vibrator = null
            hapticsActive = false
            activeHapticPattern = null
            return
        }
        runCatching {
            deviceVibrator.vibrate(VibrationEffect.createWaveform(AlarmHapticsPolicy.waveform(selectedPattern), 0))
            vibrator = deviceVibrator
            hapticsActive = true
            activeHapticPattern = selectedPattern
            LocalTamperHistory.record(this, "alarm_haptics_started", "Independent repeating haptic pattern active: ${selectedPattern.name}")
        }.onFailure {
            vibrator = null
            hapticsActive = false
            activeHapticPattern = null
            LocalTamperHistory.record(this, "alarm_haptics_failed", it.javaClass.simpleName + ": " + it.message)
        }
    }

    private fun startVibrationFallback() {
        if (!AlarmHapticsPolicy.isEnabled(this)) {
            LocalTamperHistory.record(this, "alarm_haptics_disabled", "Audio fallback vibration is disabled by the owner")
            return
        }
        syncAlarmHaptics()
        if (!hapticsActive) {
            LocalTamperHistory.record(this, "alarm_no_output_available", "Selected audio failed and no usable vibration output was confirmed")
        }
    }

    private fun notification(launchFsaa: Boolean = false): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val contentIntent = PendingIntent.getActivity(
            this, 42, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notificationManager = getSystemService(NotificationManager::class.java)
        val fullScreenAccessGranted = Build.VERSION.SDK_INT < 34 ||
            runCatching { notificationManager.canUseFullScreenIntent() }.getOrDefault(false)
        val alarmChannelImportance = if (Build.VERSION.SDK_INT >= 26) {
            runCatching { notificationManager.getNotificationChannel(channelId)?.importance }.getOrNull()
        } else {
            NotificationManager.IMPORTANCE_HIGH
        }
        val fsaaEnabled = AlarmPresentationSettings.isFsaaEnabled(this)
        val appNotificationsEnabled = androidx.core.app.NotificationManagerCompat
            .from(this).areNotificationsEnabled()
        val fullScreenIntentEligible = launchFsaa && fsaaEnabled &&
            fullScreenAccessGranted && appNotificationsEnabled &&
            (Build.VERSION.SDK_INT < 26 ||
                (alarmChannelImportance != null && alarmChannelImportance >= NotificationManager.IMPORTANCE_HIGH))
        if (launchFsaa) {
            LocalTamperHistory.record(
                this,
                "fsaa_full_screen_intent_preflight",
                "FSAA enabled=" + fsaaEnabled + "; Android API=" + Build.VERSION.SDK_INT +
                    "; full-screen access=" + fullScreenAccessGranted +
                    "; app notifications enabled=" + appNotificationsEnabled +
                    "; alarm channel importance=" + (alarmChannelImportance?.toString() ?: "unknown") +
                    "; FSI eligible=" + fullScreenIntentEligible
            )
        }
        val fsaaIntent = Intent(this, FsaaAlarmActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val fsaaPendingIntent = PendingIntent.getActivity(
            this, 43, fsaaIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = NotificationCompat.Builder(this, channelId)
            .setSmallIcon(R.drawable.ic_notification_shield)
            .setLargeIcon(android.graphics.BitmapFactory.decodeResource(resources, R.drawable.app_logo))
            .setContentTitle("ThiefAlertSeQure — Alarm active")
            .setContentText("Open to authenticate with your device lock or supported biometric.")
            .setStyle(NotificationCompat.BigTextStyle().bigText(
                "The theft alarm is latched. Verify with the existing Android device credential or an enrolled supported strong biometric. Notification actions cannot disarm the alarm."
            ))
            .setContentIntent(contentIntent)
            .setColor(ThemeStore.get(this).danger)
            .addAction(android.R.drawable.ic_menu_view, "Open owner verification", contentIntent)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setOngoing(true)
            .setAutoCancel(false)
            // The monitor's foreground notification already exists before alarm activation.
            // Do not mark the FSAA transition as "only alert once": SystemUI must
            // evaluate its Full-Screen Intent when the alarm state is first latched.
            // The alarm channel itself is created without notification sound.
            .setOnlyAlertOnce(!launchFsaa)
            .setVisibility(
                if (AlarmPresentationSettings.isFsaaEnabled(this)) {
                    NotificationCompat.VISIBILITY_SECRET
                } else {
                    NotificationCompat.VISIBILITY_PUBLIC
                }
            )
        if (fullScreenIntentEligible &&
            AlarmPresentationPolicy.shouldUseFullScreenIntent(Build.VERSION.SDK_INT, fullScreenAccessGranted)
        ) {
            // The original FSAA HTML presentation is separate from the app dashboard and owner-auth flow.
            // Android 14+ may deny full-screen access; the ongoing alarm notification remains fallback.
            builder.setFullScreenIntent(fsaaPendingIntent, true)
        }
        return builder.build()
    }

    /** Request the optional device lock once per latched alarm; never start another countdown. */
    private fun lockDeviceIfAdminEnabled(alarmStartedAtEpochMs: Long) {
        val lockPrefs = getSharedPreferences("alarm_service_lock_v1", MODE_PRIVATE)
        val previouslyRequested = runCatching {
            SafePreferences.long(lockPrefs, KEY_LOCK_REQUESTED_FOR_ALARM_AT, 0L)
        }.getOrDefault(0L)
        if (alarmStartedAtEpochMs > 0L && previouslyRequested == alarmStartedAtEpochMs) return
        if (!AlarmPresentationSettings.isAutomaticScreenLockEnabled(this)) {
            LocalTamperHistory.record(this, "automatic_screen_lock_disabled", "Owner disabled automatic screen locking; other enabled alarm outputs continue")
            return
        }
        try {
            val manager = getSystemService(DevicePolicyManager::class.java)
            val keyguard = getSystemService(android.app.KeyguardManager::class.java)
            val admin = ComponentName(this, ThiefAlertAdminReceiver::class.java)
            if (!keyguard.isDeviceSecure) {
                LocalTamperHistory.record(this, "automatic_screen_lock_unavailable", "No secure device PIN, pattern or password is configured")
                return
            }
            if (!manager.isAdminActive(admin)) {
                LocalTamperHistory.record(this, "automatic_screen_lock_unavailable", "Device administrator has not been activated")
                return
            }
            manager.lockNow()
            if (alarmStartedAtEpochMs > 0L && !lockPrefs.edit()
                    .putLong(KEY_LOCK_REQUESTED_FOR_ALARM_AT, alarmStartedAtEpochMs)
                    .commit()
            ) {
                LocalTamperHistory.record(this, "automatic_screen_lock_state_not_saved", "Device lock requested, but the per-alarm duplicate-lock guard could not be persisted")
            }
            LocalTamperHistory.record(this, "automatic_screen_lock_requested", "Screen lock requested once at alarm activation; no additional countdown follows")
        } catch (error: Exception) {
            LocalTamperHistory.record(this, "automatic_screen_lock_failed", error.javaClass.simpleName + ": " + error.message)
        }
    }

    private fun stopAlarm() {
        volumeHandler.removeCallbacks(volumeEnforcement)
        releaseActiveAlarmWakeLock()
        stopSecondaryAlarm()
        flashController?.stop()
        flashController = null
        // ToneGenerator is independent of MediaPlayer. It must be stopped and
        // released explicitly or a selected built-in tone can outlive the FGS.
        runCatching { toneController?.stop() }
        toneController = null
        runCatching { player?.stop() }
        runCatching { player?.release() }
        player = null
        runCatching { vibrator?.cancel() }
        vibrator = null
        hapticsActive = false
        activeHapticPattern = null
        audioManager?.let { manager ->
            if (Build.VERSION.SDK_INT >= 26) {
                audioFocusRequest?.let { request -> runCatching { manager.abandonAudioFocusRequest(request) } }
            } else {
                @Suppress("DEPRECATION")
                runCatching { manager.abandonAudioFocus(audioFocusListener) }
            }
        }
        audioFocusRequest = null
        audioManager = null
        if (ProtectionStore(this).read().mode != ProtectionMode.ALARM_TRIGGERED) {
            val restored = runCatching {
                AlarmVolumeController.restore(this, getSystemService(AudioManager::class.java))
            }.getOrElse { error ->
                LocalTamperHistory.record(
                    this, "alarm_volume_restore_exception",
                    error.javaClass.simpleName + ": " + error.message
                )
                false
            }
            if (!restored) {
                LocalTamperHistory.record(this, "alarm_volume_restore_unconfirmed", "Alarm service stopped without confirming full alarm-volume restoration and snapshot cleanup")
            }
        }
    }

    override fun onDestroy() {
        releaseActiveAlarmWakeLock()
        volumeHandler.removeCallbacks(volumeEnforcement)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            thermalFlashController?.stop()
        }
        thermalFlashController = null
        stopAlarm()
        BatchThreeUiBridge.refresh(this)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        /** Create the owner-configurable alarm channel without overwriting existing user choices. */
        fun ensureNotificationChannel(context: android.content.Context) {
            if (Build.VERSION.SDK_INT < 26) return
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            if (manager.getNotificationChannel(CHANNEL_ID) != null) return
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Anti-theft alarm", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Active ThiefAlertSeQure alarm"
                    setSound(null, null)
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                }
            )
        }

        /** Deliver an authenticated stop to the service-owned output cleanup path. */
        fun stopAfterAuthenticatedDisarm(context: android.content.Context) {
            val stopIntent = Intent(context, AlarmService::class.java)
                .setAction(ACTION_STOP_IF_AUTHENTICATED)
            runCatching { context.startService(stopIntent) }
                .onFailure {
                    LocalTamperHistory.record(
                        context, "alarm_authenticated_stop_dispatch_failed",
                        it.javaClass.simpleName + ": " + it.message
                    )
                    context.stopService(stopIntent)
                }
        }

        private const val NOTIFICATION_ID = 42
        // Retained only to clear the duplicate FSAA notification created by
        // pre-single-notification builds. Never post new notifications with it.
        private const val LEGACY_FSAA_NOTIFICATION_ID = 43
        const val CHANNEL_ID = "anti_theft_alarm"
        const val ACTION_START = "com.thiefalertsequre.START"
        const val ACTION_STOP_IF_AUTHENTICATED = "com.thiefalertsequre.STOP_AUTH"
        const val ACTION_REFRESH_FLASH = "com.thiefalertsequre.REFRESH_ALARM_FLASH"
        const val ACTION_REFRESH_OUTPUTS = "com.thiefalertsequre.REFRESH_ALARM_OUTPUTS"
        private const val VOLUME_ENFORCEMENT_INTERVAL_MS = 500L
        private const val FSAA_LAUNCH_WATCHDOG_DELAY_MS = 4_000L
        private const val KEY_LOCK_REQUESTED_FOR_ALARM_AT = "lock_requested_for_alarm_started_at"
    }
}