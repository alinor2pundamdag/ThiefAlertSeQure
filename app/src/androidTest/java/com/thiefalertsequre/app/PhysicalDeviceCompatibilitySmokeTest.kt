package com.thiefalertsequre.app

import android.app.KeyguardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.biometric.BiometricManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Read-only physical-device smoke coverage.
 *
 * This suite deliberately skips Android emulators and never launches an alarm,
 * changes permissions, edits owner preferences, changes volume, or starts/stops
 * protection services. Run only on an owner-authorized physical test device.
 */
@RunWith(AndroidJUnit4::class)
class PhysicalDeviceCompatibilitySmokeTest {
    private val context: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Before
    fun requirePhysicalDevice() {
        assumeFalse("GitHub/Android emulators are not part of this project test plan.", isEmulator())
    }

    @Test
    fun physicalDeviceAndSupportedApiAreIdentified() {
        assertTrue("Minimum supported Android API is 26.", Build.VERSION.SDK_INT >= 26)
        assertTrue("Build fingerprint must be available.", Build.FINGERPRINT.isNotBlank())
        // Blank OEM fields are valid; the app must fall back to generic Android guidance.
    }

    @Test
    fun manufacturerCompatibilityGuidanceIsConstructible() {
        val families = listOf(
            "samsung", "HONOR", "Huawei", "Xiaomi", "OPPO", "realme",
            "OnePlus", "vivo", "Google", "Motorola", "ASUS", "Sony",
            "Nothing", "TECNO", "Infinix", "ZTE", "Lenovo", "unknown"
        )
        families.forEach { manufacturer ->
            assertNotNull(AndroidDeviceCompatibility.family(manufacturer, manufacturer))
            assertTrue(
                AndroidDeviceCompatibility.backgroundSettingsGuide(manufacturer, manufacturer).isNotBlank()
            )
            assertNotNull(
                AndroidDeviceCompatibility.launchControlSettingsIntent(
                    manufacturer,
                    manufacturer,
                    context.packageName,
                    AndroidDeviceCompatibility.LaunchControl.RUN_IN_BACKGROUND
                )
            )
        }
    }

    @Test
    fun currentDeviceCapabilitySnapshotIsReadable() {
        val report = BluetoothCompatibility.inspect(context)
        assertEquals(Build.VERSION.SDK_INT, report.apiLevel)
        assertTrue(report.androidVersion.isNotBlank())
        assertNotNull(report.adapterStatus)
    }

    @Test
    fun setupPermissionSnapshotIsReadableWithoutChangingSettings() {
        val snapshot = SetupStatusSnapshot.read(context)
        assertTrue("Setup snapshot must contain readiness items.", snapshot.items.isNotEmpty())
        listOf("exact", "notifications", "alarm_channel", "fullscreen", "battery", "lock", "monitor", "bt", "a2")
            .forEach { id ->
                assertTrue("Missing setup status item: $id", snapshot.items.any { it.id == id })
            }
    }

    @Test
    fun authenticationPolicyUsesOnlyCapabilitiesReportedByAndroid() {
        val deviceCredentialAvailable = context.getSystemService(KeyguardManager::class.java).isDeviceSecure
        val strongBiometricAvailable = deviceCredentialAvailable &&
            BiometricManager.from(context).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) ==
            BiometricManager.BIOMETRIC_SUCCESS

        val selected = OwnerAuthenticationPolicy.select(
            strongBiometricAvailable = strongBiometricAvailable,
            deviceCredentialAvailable = deviceCredentialAvailable
        )
        val expected = when {
            strongBiometricAvailable -> OwnerAuthenticationMethod.BIOMETRIC
            deviceCredentialAvailable -> OwnerAuthenticationMethod.DEVICE_CREDENTIAL
            else -> OwnerAuthenticationMethod.UNAVAILABLE
        }
        assertEquals(expected, selected)
    }

    @Test
    fun optionalPermissionWizardDoesNotRequestDisabledFeatures() {
        val steps = PermissionWizardPolicy.requiredSteps(
            notificationsGranted = true,
            exactAlarmSupported = false,
            exactAlarmGranted = false,
            fullScreenAccessRequired = false,
            fullScreenAccessGranted = false,
            secureDeviceLockReady = true,
            deviceAdminRequired = false,
            deviceAdminActive = false,
            cameraEvidenceEnabled = false,
            cameraAvailable = true,
            cameraPermissionGranted = false,
            a2Enabled = false,
            bluetoothConnectSupported = true,
            bluetoothConnectGranted = false
        )
        assertTrue("Disabled optional features must not request camera/Bluetooth permission.", steps.isEmpty())
    }

    @Test
    fun updaterRejectsCleartextAndUntrustedHosts() {
        assertTrue(
            AppUpdatePolicy.isAllowedHttpsUrl(
                "https://github.com/alinor2pundamdag/ThiefAlertSeQure/releases/latest"
            )
        )
        assertFalse(
            AppUpdatePolicy.isAllowedHttpsUrl(
                "http://github.com/alinor2pundamdag/ThiefAlertSeQure/releases/latest"
            )
        )
        assertFalse(AppUpdatePolicy.isAllowedHttpsUrl("https://example.com/app.apk"))
    }

    @Suppress("DEPRECATION")
    @Test
    fun exportedComponentsKeepTheirAndroidPermissionBoundaries() {
        val info = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.GET_ACTIVITIES or PackageManager.GET_RECEIVERS or
                PackageManager.GET_SERVICES or PackageManager.GET_PROVIDERS
        )
        val main = info.activities.orEmpty().single { it.name.endsWith(".MainActivity") }
        val permissions = info.activities.orEmpty().single { it.name.endsWith(".MyPermissionsActivity") }
        val alarm = info.services.orEmpty().single { it.name.endsWith(".AlarmService") }
        val boot = info.receivers.orEmpty().single { it.name.endsWith(".BootReceiver") }
        val admin = info.receivers.orEmpty().single { it.name.endsWith(".ThiefAlertAdminReceiver") }
        val provider = info.providers.orEmpty().single { it.authority == "${context.packageName}.updates" }

        assertTrue("Launcher Activity must remain exported.", main.exported)
        assertFalse("My Permissions must remain private.", permissions.exported)
        assertFalse("Alarm service must remain private.", alarm.exported)
        assertFalse("Boot receiver must remain private.", boot.exported)
        assertTrue("Device Admin receiver must retain its platform binding permission.", admin.exported)
        assertEquals("android.permission.BIND_DEVICE_ADMIN", admin.permission)
        assertFalse("APK FileProvider must remain private.", provider.exported)
        assertTrue("APK FileProvider must grant URI permissions explicitly.", provider.grantUriPermissions)
    }

    private fun isEmulator(): Boolean {
        val fingerprint = Build.FINGERPRINT.lowercase()
        val model = Build.MODEL.lowercase()
        val manufacturer = Build.MANUFACTURER.lowercase()
        val brand = Build.BRAND.lowercase()
        val device = Build.DEVICE.lowercase()
        val product = Build.PRODUCT.lowercase()
        val hardware = Build.HARDWARE.lowercase()
        return fingerprint.startsWith("generic") ||
            fingerprint.contains("/generic") ||
            model.contains("emulator") ||
            model.contains("android sdk built for") ||
            manufacturer.contains("genymotion") ||
            hardware in setOf("goldfish", "ranchu", "vbox86", "vbox86p") ||
            product.startsWith("sdk_") ||
            product.contains("sdk_gphone") ||
            (brand.startsWith("generic") && device.startsWith("generic"))
    }
}
