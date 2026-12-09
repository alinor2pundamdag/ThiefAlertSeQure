package com.thiefalertsequre.app

/** Pure ordering policy for the one-time first-run access wizard. */
internal object PermissionWizardPolicy {
    fun requiredSteps(
        notificationsGranted: Boolean,
        alarmChannelReady: Boolean = true,
        exactAlarmSupported: Boolean,
        exactAlarmGranted: Boolean,
        fullScreenAccessRequired: Boolean,
        fullScreenAccessGranted: Boolean,
        secureDeviceLockReady: Boolean,
        deviceAdminRequired: Boolean,
        deviceAdminActive: Boolean,
        cameraEvidenceEnabled: Boolean = false,
        cameraAvailable: Boolean = true,
        cameraPermissionGranted: Boolean = true,
        a2Enabled: Boolean = false,
        bluetoothConnectSupported: Boolean = false,
        bluetoothConnectGranted: Boolean = true,
        skipped: Set<String> = emptySet()
    ): List<String> = buildList {
        if (!notificationsGranted) add("notifications")
        if (!alarmChannelReady) add("alarm_channel")
        if (exactAlarmSupported && !exactAlarmGranted) add("exact")
        if (fullScreenAccessRequired && !fullScreenAccessGranted) add("fullscreen")
        if (!secureDeviceLockReady) add("secure_lock")
        if (deviceAdminRequired && !deviceAdminActive) add("admin")
        if (cameraEvidenceEnabled && cameraAvailable && !cameraPermissionGranted) add("camera")
        if (a2Enabled && bluetoothConnectSupported && !bluetoothConnectGranted) add("bluetooth")
    }.filterNot(skipped::contains)
}
