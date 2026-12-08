package com.thiefalertsequre.app

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.biometric.BiometricManager
import androidx.core.content.ContextCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Exercises the actual alarm owner-authentication path, not a test-only biometric
 * substitute. The host driver injects an unknown fingerprint and then the enrolled
 * fingerprint through the Android Emulator console.
 */
@RunWith(AndroidJUnit4::class)
class BiometricPromptIntegrationTest {
    private val promptTitle = "Verify ThiefAlertSeQure owner"

    @Test
    fun unknownFingerprintDoesNotDisarmAndEnrolledFingerprintDisarmsThroughOwnerFlow() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val strongStatus = BiometricManager.from(context)
            .canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG)
        assertEquals(
            "CI emulator must have an enrolled strong virtual fingerprint",
            BiometricManager.BIOMETRIC_SUCCESS,
            strongStatus
        )
        assertTrue(
            "CI emulator must have a secure device credential before biometric enrollment",
            context.getSystemService(KeyguardManager::class.java).isDeviceSecure
        )

        val snapshots = prepareAlarmOwnerAuthentication(context)
        val ready = File(context.filesDir, "biometric-prompt-ready")
        val failedTouchSent = File(context.filesDir, "biometric-failed-touch-sent")
        val successRequested = File(context.filesDir, "biometric-success-touch-requested")
        listOf(ready, failedTouchSent, successRequested).forEach { it.delete() }

        try {
            val device = UiDevice.getInstance(instrumentation)
            ActivityScenario.launch(MainActivity::class.java).use {
                assertTrue(
                    "MainActivity must present its real owner BiometricPrompt while the alarm is latched",
                    device.wait(Until.hasObject(By.text(promptTitle)), 20_000)
                )
                assertTrue("Could not publish the emulator fingerprint handshake", ready.createNewFile())

                assertTrue(
                    "The host must inject an unrecognized fingerprint before the successful scan",
                    waitUntil(20_000) { failedTouchSent.exists() }
                )
                assertTrue(
                    "The unrecognized fingerprint must leave the owner prompt available for retry",
                    device.wait(Until.hasObject(By.text(promptTitle)), 5_000)
                )
                assertTrue(
                    "A failed biometric match must increment the app's persisted failure counter",
                    waitUntil(5_000) {
                        authenticationFailures(context) == 1 &&
                            ProtectionStore(context).read().mode == ProtectionMode.ALARM_TRIGGERED
                    }
                )

                assertTrue("Could not request the enrolled fingerprint touch", successRequested.createNewFile())
                assertTrue(
                    "The enrolled fingerprint must complete MainActivity's Keystore-backed owner proof and disarm",
                    waitUntil(20_000) {
                        ProtectionStore(context).read().mode != ProtectionMode.ALARM_TRIGGERED
                    }
                )
                assertEquals(
                    "Successful owner authentication must reset biometric failures",
                    0,
                    authenticationFailures(context)
                )
                assertTrue(
                    "The system biometric prompt must close after successful owner authentication",
                    device.wait(Until.gone(By.text(promptTitle)), 5_000)
                )
            }
        } finally {
            listOf(ready, failedTouchSent, successRequested).forEach { it.delete() }
            restoreOwnerAuthenticationState(context, snapshots)
        }
    }

    @Test
    fun cancellingOwnerBiometricPromptLeavesAlarmActive() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val snapshots = prepareAlarmOwnerAuthentication(context)
        try {
            val device = UiDevice.getInstance(instrumentation)
            ActivityScenario.launch(MainActivity::class.java).use {
                assertTrue(
                    "MainActivity must present its real owner BiometricPrompt before cancellation",
                    device.wait(Until.hasObject(By.text(promptTitle)), 20_000)
                )
                device.pressBack()
                assertTrue(
                    "Cancelling the biometric prompt must close it without clearing the alarm",
                    device.wait(Until.gone(By.text(promptTitle)), 5_000)
                )
                assertEquals(
                    "A cancelled biometric prompt must not disarm the alarm",
                    ProtectionMode.ALARM_TRIGGERED,
                    ProtectionStore(context).read().mode
                )
            }
        } finally {
            restoreOwnerAuthenticationState(context, snapshots)
        }
    }

    private fun prepareAlarmOwnerAuthentication(context: Context): TestState {
        val names = listOf(
            "protection_state_v1",
            "protection_state_corrupt_backup_v1",
            ProtectionMonitorService.PREFS,
            PolicyAcknowledgementPolicy.PRIVACY_PREFS,
            PolicyAcknowledgementPolicy.TERMS_PREFS,
            "batch_three_intro_v1",
            "camera_evidence_settings",
            "alarm_volume_restore_v1",
            "alarm_scheduler_v1",
            "charger_transition_v2",
            "local_tamper_history_v1",
            "alarm_presentation_settings_v1",
            "alarm_haptics_v1",
            "alarm_flash_settings_v1",
            "user_alarm_sounds_v1"
        )
        val snapshots = names.map { SharedPreferencesSnapshot(context, it) }
        val monitorPrefs = context.getSharedPreferences(ProtectionMonitorService.PREFS, Context.MODE_PRIVATE)
        val monitorWasEnabled = SafePreferences.boolean(
            monitorPrefs, ProtectionMonitorService.KEY_ENABLED, ProtectionMonitorPolicy.DEFAULT_ENABLED
        )
        val monitorWasRunning = ProtectionMonitorService.isRunning

        check(monitorPrefs.edit().putBoolean(ProtectionMonitorService.KEY_ENABLED, false).commit())
        check(context.getSharedPreferences(PolicyAcknowledgementPolicy.PRIVACY_PREFS, Context.MODE_PRIVATE)
            .edit().putString("decision", "acknowledged")
            .putInt("version", PolicyAcknowledgementPolicy.PRIVACY_VERSION).commit())
        check(context.getSharedPreferences(PolicyAcknowledgementPolicy.TERMS_PREFS, Context.MODE_PRIVATE)
            .edit().putString("decision", "acknowledged")
            .putInt("version", PolicyAcknowledgementPolicy.TERMS_VERSION).commit())
        check(context.getSharedPreferences("batch_three_intro_v1", Context.MODE_PRIVATE)
            .edit().putBoolean("completed", true).commit())
        check(CameraEvidenceCapture.setEnabled(context, false))
        check(AlarmPresentationSettings.setFsaaEnabled(context, false))
        check(AlarmPresentationSettings.setAutomaticScreenLockEnabled(context, false))
        check(AlarmHapticsPolicy.setEnabled(context, false))
        check(AlarmFlashSettings.setEnabled(context, false))
        check(AlarmSoundStore.setSecondaryAlarmEnabled(context, false))

        val store = ProtectionStore(context)
        check(store.write(ProtectionState(
            mode = ProtectionMode.ALARM_TRIGGERED,
            changedAtEpochMs = System.currentTimeMillis()
        ))) { "Could not seed the isolated alarm state for biometric integration testing" }
        check(store.resetAuthenticationFailures()) { "Could not reset the isolated biometric failure counter" }
        return TestState(snapshots, monitorWasEnabled, monitorWasRunning)
    }

    private fun restoreOwnerAuthenticationState(context: Context, state: TestState) {
        // The app legitimately restores the alarm service when MainActivity sees a latched alarm.
        // Stop that disposable test service before restoring the pre-test state and preferences.
        context.stopService(Intent(context, AlarmService::class.java))
        state.snapshots.asReversed().forEach { it.restore() }
        val monitorPrefs = context.getSharedPreferences(ProtectionMonitorService.PREFS, Context.MODE_PRIVATE)
        if (state.monitorWasRunning && state.monitorWasEnabled && !ProtectionMonitorService.isRunning) {
            runCatching {
                ContextCompat.startForegroundService(
                    context, Intent(context, ProtectionMonitorService::class.java)
                )
            }
        } else if (!state.monitorWasRunning) {
            context.stopService(Intent(context, ProtectionMonitorService::class.java))
        }
    }

    private fun authenticationFailures(context: Context): Int {
        val now = System.currentTimeMillis()
        return ProtectionStore(context).readAuthenticationThrottle(
            now, ProtectionClock.elapsedRealtime(), ProtectionClock.bootCount(context)
        ).failedAttempts
    }

    private fun waitUntil(timeoutMs: Long, condition: () -> Boolean): Boolean {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < deadline) {
            if (condition()) return true
            SystemClock.sleep(100)
        }
        return condition()
    }

    private data class TestState(
        val snapshots: List<SharedPreferencesSnapshot>,
        val monitorWasEnabled: Boolean,
        val monitorWasRunning: Boolean
    )
}
