package com.thiefalertsequre.app

import android.app.KeyguardManager
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.biometric.BiometricManager
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Exercises the real Android BiometricPrompt + Android Keystore path on the
 * disposable CI emulator. The host-side driver injects an unknown fingerprint
 * first, then the enrolled fingerprint, using the emulator console.
 */
@RunWith(AndroidJUnit4::class)
class BiometricPromptIntegrationTest {
    @Test
    fun unrecognizedFingerprintKeepsHistoryLockedAndEnrolledFingerprintUnlocksAfterCryptoProof() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val strongStatus = BiometricManager.from(context)
            .canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG)
        assertTrue(
            "CI emulator must have an enrolled strong virtual fingerprint; status=$strongStatus",
            strongStatus == BiometricManager.BIOMETRIC_SUCCESS
        )
        assertTrue(
            "CI emulator must have a secure device credential before biometric enrollment",
            context.getSystemService(KeyguardManager::class.java).isDeviceSecure
        )

        val ready = marker(context.filesDir, "biometric-prompt-ready")
        val failedTouchSent = marker(context.filesDir, "biometric-failed-touch-sent")
        val successRequested = marker(context.filesDir, "biometric-success-touch-requested")
        listOf(ready, failedTouchSent, successRequested).forEach { it.delete() }

        val device = UiDevice.getInstance(instrumentation)
        ActivityScenario.launch(LocalTamperHistoryActivity::class.java).use { scenario ->
            assertTrue(
                "The real biometric prompt must appear",
                device.wait(Until.hasObject(By.text("Unlock local protection history")), 15_000)
            )
            assertTrue("Could not publish the emulator fingerprint handshake", ready.createNewFile())

            assertTrue(
                "The host must inject an unrecognized fingerprint before the successful scan",
                waitUntil(15_000) { failedTouchSent.exists() }
            )
            assertTrue(
                "The app must report the failed fingerprint attempt",
                device.wait(
                    Until.hasObject(By.text("Biometric not recognized. Try again or use the device credential.")),
                    5_000
                )
            )
            assertTrue("An unrecognized fingerprint must not unlock private history", device.hasObject(By.text("Unlock local protection history")))
            assertTrue("Private history must remain locked after a failed scan", activityContains(scenario, "Owner verification required"))
            assertFalse("Private event content must not be exposed after a failed scan", activityContains(scenario, "PROTECTION EVENT TIMELINE"))

            assertTrue("Could not request the enrolled fingerprint touch", successRequested.createNewFile())
            assertTrue(
                "The enrolled fingerprint must complete the real Keystore-backed authentication flow",
                device.wait(Until.hasObject(By.text("PROTECTION EVENT TIMELINE")), 20_000)
            )
            assertFalse("The biometric prompt should close after successful authentication", device.hasObject(By.text("Unlock local protection history")))
            assertTrue("The authenticated history screen must be visible", activityContains(scenario, "PROTECTION EVENT TIMELINE"))
        }
        listOf(ready, failedTouchSent, successRequested).forEach { it.delete() }
    }

    @Test
    fun cancellingBiometricPromptLeavesHistoryLocked() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        ActivityScenario.launch(LocalTamperHistoryActivity::class.java).use { scenario ->
            assertTrue(
                "The real biometric prompt must appear before cancellation",
                device.wait(Until.hasObject(By.text("Unlock local protection history")), 15_000)
            )
            device.pressBack()
            assertTrue(
                "Cancelling authentication must return to the locked state",
                device.wait(Until.hasObject(By.textContains("Authentication was not completed.")), 5_000)
            )
            assertTrue("Private history must remain locked after cancellation", activityContains(scenario, "Owner verification required"))
            assertFalse("Cancellation must never expose private event content", activityContains(scenario, "PROTECTION EVENT TIMELINE"))
        }
    }

    private fun marker(directory: File, name: String) = File(directory, name)

    private fun waitUntil(timeoutMs: Long, condition: () -> Boolean): Boolean {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < deadline) {
            if (condition()) return true
            SystemClock.sleep(100)
        }
        return condition()
    }

    private fun activityContains(scenario: ActivityScenario<LocalTamperHistoryActivity>, expected: String): Boolean {
        var found = false
        scenario.onActivity { activity ->
            found = containsText(activity.window.decorView, expected)
        }
        return found
    }

    private fun containsText(view: View, expected: String): Boolean {
        if (view is TextView && view.text?.toString()?.contains(expected, ignoreCase = true) == true) return true
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                if (containsText(view.getChildAt(index), expected)) return true
            }
        }
        return false
    }
}
