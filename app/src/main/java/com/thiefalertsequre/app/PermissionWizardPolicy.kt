package com.thiefalertsequre.app

/** Pure ordering policy for the one-time first-run access wizard. */
internal object PermissionWizardPolicy {
    fun requiredSteps(
        notificationsGranted: Boolean,
        exactAlarmSupported: Boolean,
        exactAlarmGranted: Boolean,
        fullScreenAccessRequired: Boolean,
        fullScreenAccessGranted: Boolean,
        secureDeviceLockReady: Boolean,
        deviceAdminRequired: Boolean,
        deviceAdminActive: Boolean,
        skipped: Set<String> = emptySet()
    ): List<String> = buildList {
        if (!notificationsGranted) add("notifications")
        if (exactAlarmSupported && !exactAlarmGranted) add("exact")
        if (fullScreenAccessRequired && !fullScreenAccessGranted) add("fullscreen")
        if (!secureDeviceLockReady) add("secure_lock")
        if (deviceAdminRequired && !deviceAdminActive) add("admin")
    }.filterNot(skipped::contains)
}
