package com.thiefalertsequre.app

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.app.KeyguardManager
import android.app.admin.DevicePolicyManager
import android.location.LocationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

/**
 * Detects permission and special-access changes when the owner returns to the app.
 * Android does not provide one universal reliable callback for every OEM access toggle.
 */
internal object PermissionChangeMonitor {
    private const val PREFS = "permission_change_snapshot_v1"
    private val lock = Any()

    fun check(context: Context) = synchronized(lock) {
        val current = linkedMapOf<String, Boolean>()
        if (Build.VERSION.SDK_INT >= 33) {
            current["post_notifications"] =
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        }
        if (Build.VERSION.SDK_INT < 31) {
            current["bluetooth_radio_enabled"] =
                runCatching { android.bluetooth.BluetoothAdapter.getDefaultAdapter()?.isEnabled ?: false }.getOrDefault(false)
        }
        if (Build.VERSION.SDK_INT >= 31) {
            val bluetoothConnectGranted =
                context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
            current["bluetooth_connect"] = bluetoothConnectGranted
            if (bluetoothConnectGranted) {
                current["bluetooth_radio_enabled"] =
                    runCatching { android.bluetooth.BluetoothAdapter.getDefaultAdapter()?.isEnabled ?: false }.getOrDefault(false)
            }
            current["exact_alarms"] =
                runCatching { context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms() }.getOrDefault(false)
        }
        if (Build.VERSION.SDK_INT >= 34) {
            current["full_screen_intent"] =
                runCatching { context.getSystemService(NotificationManager::class.java).canUseFullScreenIntent() }.getOrDefault(false)
        }
        current["coarse_location"] =
            context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        current["fine_location"] =
            context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        current["camera_permission"] =
            context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        if (Build.VERSION.SDK_INT >= 28) {
            current["location_services_enabled"] =
                runCatching { context.getSystemService(LocationManager::class.java).isLocationEnabled }.getOrDefault(false)
        }
        current["secure_device_lock"] =
            runCatching { context.getSystemService(KeyguardManager::class.java).isDeviceSecure }.getOrDefault(false)
        current["device_admin"] =
            runCatching {
                context.getSystemService(DevicePolicyManager::class.java)
                    .isAdminActive(ComponentName(context, ThiefAlertAdminReceiver::class.java))
            }.getOrDefault(false)
        if (Build.VERSION.SDK_INT >= 26) {
            current["install_unknown_apps"] =
                runCatching { context.packageManager.canRequestPackageInstalls() }.getOrDefault(false)
        }
        current["notifications_enabled"] =
            runCatching { NotificationManagerCompat.from(context).areNotificationsEnabled() }.getOrDefault(false)
        runCatching {
            context.getSystemService(NotificationManager::class.java)
                .getNotificationChannel(AlarmService.CHANNEL_ID)?.let { channel ->
                    current["alarm_channel_high"] = channel.importance >= NotificationManager.IMPORTANCE_HIGH
                }
        }
        if (Build.VERSION.SDK_INT >= 23) {
            current["battery_optimization_exemption"] =
                runCatching { context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName) }
                    .getOrDefault(false)
        }

        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val editor = prefs.edit()
        var fsaaNotificationGateChanged = false
        current.forEach { (key, granted) ->
            if (prefs.contains(key)) {
                when (val previous = SafePreferences.readBoolean(prefs, key, granted)) {
                    is PreferenceRead.Value -> if (previous.value != granted) {
                        if (key in setOf(
                                "post_notifications",
                                "notifications_enabled",
                                "full_screen_intent",
                                "alarm_channel_high"
                            )
                        ) fsaaNotificationGateChanged = true
                        LocalTamperHistory.record(
                            context,
                            "android_access_changed",
                            "$key changed from ${previous.value} to $granted while the app was away"
                        )
                    }
                    is PreferenceRead.Corrupt -> LocalTamperHistory.record(
                        context, "permission_snapshot_corrupt", "Stored permission snapshot '$key' has an invalid type"
                    )
                }
            }
            editor.putBoolean(key, granted)
        }
        if (!editor.commit()) {
            LocalTamperHistory.record(context, "permission_snapshot_commit_failed", "Could not persist the latest Android access snapshot")
            return@synchronized
        }
        if (fsaaNotificationGateChanged &&
            ProtectionStore(context).read().mode == ProtectionMode.ALARM_TRIGGERED &&
            AlarmPresentationSettings.isFsaaEnabled(context)
        ) {
            runCatching {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, AlarmService::class.java)
                        .setAction(AlarmService.ACTION_REFRESH_OUTPUTS)
                )
            }.onFailure {
                LocalTamperHistory.record(
                    context,
                    "fsaa_permission_refresh_dispatch_failed",
                    "Android FSAA permission/channel changed but active alarm refresh could not be dispatched: " +
                        it.javaClass.simpleName + ": " + it.message
                )
            }
        }
    }
}
