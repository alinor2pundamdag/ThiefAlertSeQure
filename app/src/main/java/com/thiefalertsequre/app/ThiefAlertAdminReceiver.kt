package com.thiefalertsequre.app

import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.Intent
import android.os.UserHandle

class ThiefAlertAdminReceiver : DeviceAdminReceiver() {
    override fun onPasswordFailed(context: Context, intent: Intent, user: UserHandle) {
        super.onPasswordFailed(context, intent, user)
        if (ProtectionStore(context).read().mode != ProtectionMode.ALARM_TRIGGERED) return
        val attempts = runCatching {
            context.getSystemService(DevicePolicyManager::class.java).currentFailedPasswordAttempts
        }.getOrDefault(-1)
        LocalEvidenceVault.recordAsync(
            context,
            "owner_device_credential_failed",
            "Android reported an incorrect device credential; failedAttempts=$attempts"
        )
        LocalTamperHistory.record(
            context,
            "owner_device_credential_failed",
            "Android reported an incorrect device credential; failedAttempts=$attempts"
        )
        // Keyguard owns the screen during this callback. Queue the opted-in photo
        // and attempt it only after the app is visibly resumed; never launch camera
        // access from this background device-admin callback.
        CameraEvidenceCapture.queueFailedDeviceCredentialCapture(context, attempts)
    }
}
