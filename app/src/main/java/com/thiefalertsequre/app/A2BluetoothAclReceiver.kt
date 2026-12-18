package com.thiefalertsequre.app

import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Dynamically enables the manifest ACL listener only while the owner enabled A2 monitoring. */
internal object A2BluetoothReceiverController {
    /**
     * A disabled manifest receiver is a safety boundary: before re-enabling it,
     * discard any old connection baseline and require a fresh ACL connect event.
     * Boot can force this reset even when the component was previously enabled.
     */
    fun sync(context: Context, requireFreshBaseline: Boolean = false): Boolean =
        A2DisconnectStateLock.withLock {
            val prefs = context.getSharedPreferences(ProtectionMonitorService.PREFS, Context.MODE_PRIVATE)
            val monitorEnabled = SafePreferences.boolean(
                prefs, ProtectionMonitorService.KEY_ENABLED, ProtectionMonitorPolicy.DEFAULT_ENABLED
            )
            val alertEnabled = SafePreferences.boolean(prefs, ProtectionMonitorService.KEY_BT_ALERT_ENABLED, false)
            val permissionGranted = Build.VERSION.SDK_INT < 31 ||
                ContextCompat.checkSelfPermission(context, android.Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED
            val enabled = monitorEnabled && alertEnabled && permissionGranted
            val component = ComponentName(context, A2BluetoothAclReceiver::class.java)
            val currentState = runCatching {
                context.packageManager.getComponentEnabledSetting(component)
            }.getOrElse {
                LocalTamperHistory.record(context, "a2_manifest_receiver_state_read_failed", it.javaClass.simpleName + ": " + it.message)
                return@withLock false
            }

            if (requireFreshBaseline ||
                (enabled && currentState != PackageManager.COMPONENT_ENABLED_STATE_ENABLED)
            ) {
                try {
                    TrustedBluetoothRegistry.clearBaselines(prefs)
                } catch (error: Exception) {
                    runCatching {
                        context.packageManager.setComponentEnabledSetting(
                            component,
                            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                            PackageManager.DONT_KILL_APP
                        )
                    }
                    LocalTamperHistory.record(
                        context, "a2_baseline_reset_blocked_receiver",
                        error.javaClass.simpleName + ": " + error.message + "; ACL listeners remain disabled until a safe reset succeeds"
                    )
                    return@withLock false
                }
            }

            if (requireFreshBaseline || !enabled) {
                A2BluetoothEventQueue.clearEventWatermarks()
            }

            runCatching {
                val expectedState = if (enabled) PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                    else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                context.packageManager.setComponentEnabledSetting(
                    component, expectedState, PackageManager.DONT_KILL_APP
                )
                context.packageManager.getComponentEnabledSetting(component) == expectedState
            }.getOrElse {
                LocalTamperHistory.record(context, "a2_manifest_receiver_sync_failed", it.javaClass.simpleName + ": " + it.message)
                false
            }
        }
}

internal data class A2BluetoothEventReceipt(
    val eventEpochMs: Long,
    val eventElapsedRealtimeMs: Long,
    val eventUptimeMs: Long,
    val bootCount: Int,
    val eventElapsedRealtimeNanos: Long,
    /** Controlled test seam; production callers retain the fixed eight-second policy. */
    val gracePeriodMs: Long = ProtectionMonitorService.BLUETOOTH_DISCONNECT_GRACE_MS
) {
    companion object {
        fun capture(
            context: Context,
            gracePeriodMs: Long = ProtectionMonitorService.BLUETOOTH_DISCONNECT_GRACE_MS
        ): A2BluetoothEventReceipt = A2BluetoothEventReceipt(
            eventEpochMs = System.currentTimeMillis(),
            eventElapsedRealtimeMs = SystemClock.elapsedRealtime(),
            eventUptimeMs = SystemClock.uptimeMillis(),
            bootCount = runCatching { ProtectionClock.bootCount(context.applicationContext) }.getOrDefault(-1),
            eventElapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos(),
            gracePeriodMs = gracePeriodMs
        )
    }
}

internal data class A2BluetoothDisconnectCandidate(
    val pending: A2DisconnectScheduler.Pending,
    val eventUptimeMs: Long
)

internal sealed class A2BluetoothEventResult {
    data class Connected(val address: String) : A2BluetoothEventResult()
    data class Disconnected(val candidate: A2BluetoothDisconnectCandidate) : A2BluetoothEventResult()
    object Ignored : A2BluetoothEventResult()
}

/** One state transition path is shared by the runtime and manifest receivers. */
internal object A2BluetoothAclEventProcessor {
    @Suppress("DEPRECATION", "MissingPermission")
    fun process(
        context: Context,
        intent: Intent,
        receipt: A2BluetoothEventReceipt
    ): A2BluetoothEventResult = A2DisconnectStateLock.withLock {
        val app = context.applicationContext
        processLocked(app, intent.action, receipt) {
            runCatching {
                intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
            }.getOrNull()?.address
        }
    }

    /** Address-based entry point keeps event-policy tests independent of emulator Bluetooth hardware. */
    fun processAddress(
        context: Context,
        action: String?,
        address: String,
        receipt: A2BluetoothEventReceipt
    ): A2BluetoothEventResult = A2DisconnectStateLock.withLock {
        processLocked(context.applicationContext, action, receipt) { address }
    }

    @Suppress("MissingPermission")
    private fun processLocked(
        app: Context,
        action: String?,
        receipt: A2BluetoothEventReceipt,
        addressProvider: () -> String?
    ): A2BluetoothEventResult {
        val prefs = app.getSharedPreferences(ProtectionMonitorService.PREFS, Context.MODE_PRIVATE)
        val monitorEnabled = SafePreferences.boolean(
            prefs, ProtectionMonitorService.KEY_ENABLED, ProtectionMonitorPolicy.DEFAULT_ENABLED
        )
        val alertEnabled = SafePreferences.boolean(prefs, ProtectionMonitorService.KEY_BT_ALERT_ENABLED, false)
        if (!monitorEnabled || !alertEnabled) return A2BluetoothEventResult.Ignored

        if (Build.VERSION.SDK_INT >= 31 &&
            ContextCompat.checkSelfPermission(app, android.Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) {
            A2BluetoothReceiverController.sync(app)
            LocalTamperHistory.record(
                app, "bluetooth_permission_missing",
                "Trusted Bluetooth separation monitoring paused; grant Bluetooth Connect permission"
            )
            return A2BluetoothEventResult.Ignored
        }

        val address = runCatching(addressProvider).getOrNull() ?: return A2BluetoothEventResult.Ignored
        if (!TrustedBluetoothRegistry.isValidAddress(address) ||
            !TrustedBluetoothRegistry.isTrusted(prefs, address)
        ) return A2BluetoothEventResult.Ignored

        if (action != BluetoothDevice.ACTION_ACL_CONNECTED &&
            action != BluetoothDevice.ACTION_ACL_DISCONNECTED
        ) return A2BluetoothEventResult.Ignored
        if (!A2BluetoothEventQueue.acceptIfCurrent(address, receipt)) {
            LocalTamperHistory.record(
                app, "a2_stale_acl_event_rejected",
                "An older ACL event receipt was ignored to preserve the current trusted-device connection state"
            )
            return A2BluetoothEventResult.Ignored
        }

        return when (action) {
            BluetoothDevice.ACTION_ACL_CONNECTED -> {
                val baselineUpdate = TrustedBluetoothRegistry.updateConnectionBaseline(prefs, address, true)
                if (!baselineUpdate.committed) {
                    LocalTamperHistory.record(
                        app, "a2_connect_baseline_persist_failed",
                        "Trusted-device reconnect was not accepted because its encrypted connected baseline could not be committed; the existing deadline was retained"
                    )
                    return A2BluetoothEventResult.Ignored
                }
                A2DisconnectScheduler.cancel(app, address)
                LocalTamperHistory.record(app, "trusted_bluetooth_connected", "A registered trusted Bluetooth device connected")
                A2BluetoothEventResult.Connected(address)
            }
            BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                val baselineUpdate = TrustedBluetoothRegistry.updateConnectionBaseline(prefs, address, false)
                if (!baselineUpdate.committed) {
                    LocalTamperHistory.record(
                        app, "a2_disconnect_baseline_persist_failed",
                        "Trusted-device disconnect was not accepted because its encrypted disconnected baseline could not be committed"
                    )
                    return A2BluetoothEventResult.Ignored
                }
                val hadBaseline = baselineUpdate.hadBaseline
                if (!A2DisconnectPolicy.shouldStartGracePeriod(
                        alertEnabled = alertEnabled,
                        trusted = TrustedBluetoothRegistry.isTrusted(prefs, address),
                        hadConnectionBaseline = hadBaseline,
                        protectionMode = ProtectionStore(app).read().mode
                    )
                ) return A2BluetoothEventResult.Ignored

                val pending = A2DisconnectScheduler.Pending(
                    address = address,
                    eventEpochMs = receipt.eventEpochMs,
                    eventElapsedRealtimeMs = receipt.eventElapsedRealtimeMs,
                    bootCount = receipt.bootCount,
                    monitorRevision = TrustedBluetoothRegistry.revision(prefs),
                    deviceRevision = TrustedBluetoothRegistry.deviceRevision(prefs, address),
                    gracePeriodMs = receipt.gracePeriodMs
                )
                if (A2DisconnectScheduler.schedule(app, pending)) {
                    LocalTamperHistory.record(
                        app, "trusted_bluetooth_disconnected",
                        "Registered trusted device disconnected; durable 8-second grace deadline scheduled"
                    )
                } else {
                    LocalTamperHistory.record(
                        app, "a2_durable_deadline_unavailable",
                        "Trusted-device disconnect was detected, but a durable A2 deadline could not be scheduled; only an active service can provide the in-process timer"
                    )
                }
                A2BluetoothEventResult.Disconnected(A2BluetoothDisconnectCandidate(pending, receipt.eventUptimeMs))
            }
            else -> A2BluetoothEventResult.Ignored
        }
    }
}
/** All ACL sources share one serial queue so a service restart cannot reorder a reconnect. */
internal object A2BluetoothEventQueue {
    private data class EventWatermark(val bootCount: Int, val elapsedRealtimeNanos: Long)

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "A2BluetoothAclEvents").apply { isDaemon = true }
    }
    private val eventWatermarks = mutableMapOf<String, EventWatermark>()

    /**
     * Receivers can be invoked through both the manifest and runtime registrations.
     * Preserve the physical receipt order even if concurrent callbacks submit work
     * to the serial executor in a different order.
     */
    fun acceptIfCurrent(address: String, receipt: A2BluetoothEventReceipt): Boolean =
        synchronized(A2DisconnectStateLock.monitor) {
            val normalized = address.trim().uppercase()
            if (!TrustedBluetoothRegistry.isValidAddress(normalized) ||
                receipt.eventElapsedRealtimeNanos <= 0L || receipt.bootCount < -1
            ) return@synchronized false

            val previous = eventWatermarks[normalized]
            val knownBootChanged = previous != null &&
                previous.bootCount >= 0 && receipt.bootCount >= 0 &&
                previous.bootCount != receipt.bootCount
            if (previous != null && !knownBootChanged &&
                receipt.eventElapsedRealtimeNanos < previous.elapsedRealtimeNanos
            ) return@synchronized false

            val retainedBootCount = if (receipt.bootCount >= 0) receipt.bootCount
                else previous?.bootCount ?: -1
            eventWatermarks[normalized] = EventWatermark(
                retainedBootCount, receipt.eventElapsedRealtimeNanos
            )
            true
        }

    fun clearEventWatermarks() = synchronized(A2DisconnectStateLock.monitor) {
        eventWatermarks.clear()
    }

    fun execute(task: () -> Unit) {
        executor.execute(task)
    }
}

internal fun enqueueA2BluetoothEvent(
    context: Context,
    intent: Intent,
    receipt: A2BluetoothEventReceipt,
    source: String,
    onResult: ((A2BluetoothEventResult) -> Unit)? = null,
    onFinished: () -> Unit
) {
    enqueueA2BluetoothWork(
        context = context,
        source = source,
        processor = { app -> A2BluetoothAclEventProcessor.process(app, intent, receipt) },
        onResult = onResult,
        onFinished = onFinished
    )
}

/** Testable event entry point; production receivers still obtain addresses from platform ACL intents. */
internal fun enqueueA2BluetoothAddressEvent(
    context: Context,
    action: String?,
    address: String,
    receipt: A2BluetoothEventReceipt,
    source: String,
    onResult: ((A2BluetoothEventResult) -> Unit)? = null,
    onFinished: () -> Unit
) {
    enqueueA2BluetoothWork(
        context = context,
        source = source,
        processor = { app -> A2BluetoothAclEventProcessor.processAddress(app, action, address, receipt) },
        onResult = onResult,
        onFinished = onFinished
    )
}

private fun enqueueA2BluetoothWork(
    context: Context,
    source: String,
    processor: (Context) -> A2BluetoothEventResult,
    onResult: ((A2BluetoothEventResult) -> Unit)?,
    onFinished: () -> Unit
) {
    val app = context.applicationContext
    val finished = AtomicBoolean(false)
    fun finishOnce() {
        if (finished.compareAndSet(false, true)) runCatching { onFinished() }
    }
    try {
        A2BluetoothEventQueue.execute {
            try {
                val result = processor(app)
                onResult?.invoke(result)
            } catch (error: Exception) {
                LocalTamperHistory.record(app, "${source}_error", error.javaClass.simpleName + ": " + error.message)
            } finally {
                finishOnce()
            }
        }
    } catch (error: Exception) {
        finishOnce()
        LocalTamperHistory.record(app, "${source}_queue_failed", error.javaClass.simpleName + ": " + error.message)
    }
}
/**
 * Manifest entry point for Android-protected ACL broadcasts. Exported intentionally because
 * the Bluetooth stack may send from a privileged non-system UID. The controller enables this
 * component only while monitoring, A2, and Bluetooth permission are active, preserving ACL
 * coverage when the app process is absent. The runtime receiver may see the same broadcast;
 * both copies enter the same serial queue and the registry baseline makes duplicates idempotent.
 */
class A2BluetoothAclReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val receipt = A2BluetoothEventReceipt.capture(context)
        val pendingResult = goAsync()
        enqueueA2BluetoothEvent(
            context = context,
            intent = intent,
            receipt = receipt,
            source = "a2_manifest_receiver",
            onFinished = { pendingResult.finish() }
        )
    }
}
