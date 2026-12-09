package com.thiefalertsequre.app

import org.junit.Assert.assertEquals
import org.junit.Test

class PermissionWizardPolicyTest {
    @Test fun requiredAccessIsPresentedInSafeDependencyOrder() {
        assertEquals(
            listOf("notifications", "exact", "fullscreen", "secure_lock", "admin"),
            PermissionWizardPolicy.requiredSteps(
                notificationsGranted = false,
                exactAlarmSupported = true,
                exactAlarmGranted = false,
                fullScreenAccessRequired = true,
                fullScreenAccessGranted = false,
                secureDeviceLockReady = false,
                deviceAdminRequired = true,
                deviceAdminActive = false
            )
        )
    }

    @Test fun lowAlarmChannelImportanceIsIncludedInFirstRunWizard() {
        assertEquals(
            listOf("alarm_channel"),
            PermissionWizardPolicy.requiredSteps(
                notificationsGranted = true,
                alarmChannelReady = false,
                exactAlarmSupported = false,
                exactAlarmGranted = false,
                fullScreenAccessRequired = false,
                fullScreenAccessGranted = false,
                secureDeviceLockReady = true,
                deviceAdminRequired = false,
                deviceAdminActive = false
            )
        )
    }

    @Test fun enabledOptionalFeaturesRequestOnlyTheirOwnPermissions() {
        assertEquals(
            listOf("camera", "bluetooth"),
            PermissionWizardPolicy.requiredSteps(
                notificationsGranted = true,
                exactAlarmSupported = true,
                exactAlarmGranted = true,
                fullScreenAccessRequired = false,
                fullScreenAccessGranted = false,
                secureDeviceLockReady = true,
                deviceAdminRequired = true,
                deviceAdminActive = true,
                cameraEvidenceEnabled = true,
                cameraAvailable = true,
                cameraPermissionGranted = false,
                a2Enabled = true,
                bluetoothConnectSupported = true,
                bluetoothConnectGranted = false
            )
        )
    }

    @Test fun optionalFeaturesOffDoNotForceCameraOrBluetoothPermission() {
        assertEquals(
            listOf("notifications", "secure_lock"),
            PermissionWizardPolicy.requiredSteps(
                notificationsGranted = false,
                exactAlarmSupported = false,
                exactAlarmGranted = false,
                fullScreenAccessRequired = false,
                fullScreenAccessGranted = false,
                secureDeviceLockReady = false,
                deviceAdminRequired = false,
                deviceAdminActive = false,
                cameraEvidenceEnabled = false,
                cameraPermissionGranted = false,
                a2Enabled = false,
                bluetoothConnectSupported = true,
                bluetoothConnectGranted = false
            )
        )
    }

    @Test fun unsupportedOptionalHardwareDoesNotCreateWizardSteps() {
        assertEquals(
            emptyList<String>(),
            PermissionWizardPolicy.requiredSteps(
                notificationsGranted = true,
                exactAlarmSupported = false,
                exactAlarmGranted = false,
                fullScreenAccessRequired = false,
                fullScreenAccessGranted = false,
                secureDeviceLockReady = true,
                deviceAdminRequired = false,
                deviceAdminActive = false,
                cameraEvidenceEnabled = true,
                cameraAvailable = false,
                cameraPermissionGranted = false,
                a2Enabled = true,
                bluetoothConnectSupported = false,
                bluetoothConnectGranted = false
            )
        )
    }

    @Test fun skippedStepDoesNotBlockTheRemainingSequence() {
        assertEquals(
            listOf("fullscreen", "secure_lock"),
            PermissionWizardPolicy.requiredSteps(
                notificationsGranted = false,
                exactAlarmSupported = true,
                exactAlarmGranted = true,
                fullScreenAccessRequired = true,
                fullScreenAccessGranted = false,
                secureDeviceLockReady = false,
                deviceAdminRequired = false,
                deviceAdminActive = false,
                skipped = setOf("notifications")
            )
        )
    }

    @Test fun completedPermissionsProduceNoWizardSteps() {
        assertEquals(
            emptyList<String>(),
            PermissionWizardPolicy.requiredSteps(
                notificationsGranted = true,
                exactAlarmSupported = true,
                exactAlarmGranted = true,
                fullScreenAccessRequired = true,
                fullScreenAccessGranted = true,
                secureDeviceLockReady = true,
                deviceAdminRequired = true,
                deviceAdminActive = true
            )
        )
    }
}
