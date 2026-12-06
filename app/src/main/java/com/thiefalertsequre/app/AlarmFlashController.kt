package com.thiefalertsequre.app

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread

internal data class FlashHardwareStatus(
    val available: Boolean,
    val strengthControlSupported: Boolean,
    val maximumStrength: Int,
    val defaultStrength: Int,
    val detail: String
)

/** Single torch owner for alarm and bounded settings preview. Never opens the camera. */
internal class AlarmFlashController(
    private val context: Context,
    private val onEvent: (String, String) -> Unit
) {
    private val torchLock = Any()
    private var pulseThread: HandlerThread? = null
    private var pulseHandler: Handler? = null

    private fun ensurePulseHandler(): Handler {
        pulseHandler?.let { return it }
        val thread = HandlerThread("tas-cfa-torch").apply { start() }
        pulseThread = thread
        return Handler(thread.looper).also { pulseHandler = it }
    }

    private fun stopPulseThread() {
        pulseHandler = null
        pulseThread?.quitSafely()
        pulseThread = null
    }
    private val cameraManager = context.getSystemService(CameraManager::class.java)
    private var cameraId: String? = null
    private var running = false
    private var startGeneration = 0L
    private var torchOn = false
    private var torchCallbackRegistered = false
    private var speedPercent = 50
    private var strengthPercent = 100
    private var maximumTorchStrength = 1
    private var strengthControlSupported = false

    private val torchCallback = object : CameraManager.TorchCallback() {
        override fun onTorchModeUnavailable(unavailableCameraId: String) {
            synchronized(torchLock) {
                if (unavailableCameraId != cameraId || !running) return
                report("alarm_flash_output_unavailable", "Android camera service reports that the torch is unavailable; audio and haptics continue")
                running = false
                startGeneration++
                pulseHandler?.removeCallbacks(pulse)
                torchOn = false
                cameraId = null
                unregisterCallback()
                stopPulseThread()
                CameraFlashRuntime.release(this@AlarmFlashController)
            }
        }
    }

    private val pulse = object : Runnable {
        override fun run() {
            synchronized(torchLock) {
                if (!running) return
                val id = cameraId ?: run { stop(); return }
                val nextOn = !torchOn
                try {
                    if (nextOn) turnTorchOn(id) else cameraManager.setTorchMode(id, false)
                    torchOn = nextOn
                    pulseHandler?.postDelayed(this, AlarmFlashPatternPolicy.delayMs(speedPercent))
                } catch (error: Exception) {
                    report("alarm_flash_interrupted", error.javaClass.simpleName + ": " + error.message)
                    stop()
                }
            }
        }
    }

    private val startLock = Any()

    fun start(allowOutsideAlarm: Boolean = false): Boolean = synchronized(startLock) {
        if (!mayStart(allowOutsideAlarm)) {
            // Also close an already-running output if its authoritative state
            // changed before this synchronization request arrived.
            stop()
            report("alarm_flash_start_blocked", "CFA master switch is OFF or the protection state does not permit this torch operation")
            return@synchronized false
        }
        val stateSnapshot = synchronized(torchLock) { running to startGeneration }
        if (stateSnapshot.first) return@synchronized true
        val generation = stateSnapshot.second
        val status = hardwareStatus(context)
        val selectedCamera = findFlashCameraId() ?: run {
            report("alarm_flash_unavailable", status.detail)
            return@synchronized false
        }
        val mayClaim = synchronized(torchLock) {
            if (startGeneration != generation) false
            else {
                cameraId = selectedCamera
                true
            }
        }
        if (!mayClaim) return@synchronized false
        // Claim outside torchLock: the previous owner's stop() also needs its
        // own torchLock, so holding ours here could deadlock two concurrent starts.
        if (!CameraFlashRuntime.claim(this)) {
            synchronized(torchLock) { if (cameraId == selectedCamera) cameraId = null }
            report("alarm_flash_owner_busy", "Another in-app CFA/torch operation acquired the flash unit first")
            return@synchronized false
        }
        synchronized(torchLock) {
            // A concurrent stop may have cancelled this start while ownership
            // was being transferred. Do not switch the LED back on afterward.
            if (startGeneration != generation || cameraId != selectedCamera ||
                !CameraFlashRuntime.isOwner(this) || !mayStart(allowOutsideAlarm)
            ) {
                if (CameraFlashRuntime.isOwner(this)) CameraFlashRuntime.release(this)
                if (cameraId == selectedCamera) cameraId = null
                return@synchronized false
            }
            speedPercent = AlarmFlashPatternPolicy.speedPercent(context)
            val defaultPercent = AlarmFlashPatternPolicy.percentForTorchStrength(status.defaultStrength, status.maximumStrength)
            strengthPercent = AlarmFlashPatternPolicy.strengthPercent(context, defaultPercent)
            maximumTorchStrength = status.maximumStrength
            strengthControlSupported = status.strengthControlSupported
            try {
                val callbackHandler = ensurePulseHandler()
                turnTorchOn(selectedCamera)
                torchOn = true
                running = true
                cameraManager.registerTorchCallback(torchCallback, callbackHandler)
                torchCallbackRegistered = true
                callbackHandler.postDelayed(pulse, AlarmFlashPatternPolicy.delayMs(speedPercent))
                report("alarm_flash_started", "CFA active; speed=" + speedPercent + "%; requested-brightness=" + strengthPercent + "%; strength-control=" + status.strengthControlSupported)
                true
            } catch (error: Exception) {
                report("alarm_flash_start_failed", error.javaClass.simpleName + ": " + error.message)
                stop()
                false
            }
        }
    }

    private fun mayStart(allowOutsideAlarm: Boolean): Boolean {
        if (!AlarmFlashSettings.isEnabled(context)) return false
        val alarmLatched = AlarmFlashSettings.shouldRun(ProtectionStore(context).read().mode)
        return if (allowOutsideAlarm) !alarmLatched else alarmLatched
    }

    @Suppress("NewApi")
    private fun turnTorchOn(id: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && strengthControlSupported) {
            val level = AlarmFlashPatternPolicy.torchStrengthLevel(strengthPercent, maximumTorchStrength)
            cameraManager.turnOnTorchWithStrengthLevel(id, level)
        } else {
            cameraManager.setTorchMode(id, true)
        }
    }

    fun stop() {
        synchronized(torchLock) {
            startGeneration++
            running = false
            pulseHandler?.removeCallbacks(pulse)
            val id = cameraId
            if (id != null) {
                // Always issue OFF when an owner stops. A torch-on request can
                // fail after the camera service has partially applied it, before
                // torchOn is updated from the successful return path.
                runCatching { cameraManager.setTorchMode(id, false) }
                    .onFailure { report("alarm_flash_stop_failed", it.javaClass.simpleName + ": " + it.message) }
            }
            unregisterCallback()
            val hadState = cameraId != null || torchOn
            torchOn = false
            cameraId = null
            stopPulseThread()
            CameraFlashRuntime.release(this)
            if (hadState) report("alarm_flash_stopped", "CFA torch switched off because its owner stopped")
        }
    }

    private fun unregisterCallback() {
        if (torchCallbackRegistered) {
            runCatching { cameraManager.unregisterTorchCallback(torchCallback) }
            torchCallbackRegistered = false
        }
    }

    fun hasFlashHardware(): Boolean = hardwareStatus(context).available

    private fun findFlashCameraId(): String? = runCatching {
        val candidates = cameraManager.cameraIdList.mapNotNull { id ->
            val characteristics = runCatching { cameraManager.getCameraCharacteristics(id) }.getOrNull()
                ?: return@mapNotNull null
            if (characteristics.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true) id to characteristics.get(CameraCharacteristics.LENS_FACING) else null
        }
        candidates.firstOrNull { it.second == CameraCharacteristics.LENS_FACING_BACK }?.first
            ?: candidates.firstOrNull()?.first
    }.getOrNull()

    private fun report(event: String, detail: String) { runCatching { onEvent(event, detail) } }

    companion object {
        @Suppress("NewApi")
        fun hardwareStatus(context: Context): FlashHardwareStatus {
            val manager = context.getSystemService(CameraManager::class.java)
            return runCatching {
                val candidates = manager.cameraIdList.mapNotNull { id ->
                    val chars = runCatching { manager.getCameraCharacteristics(id) }.getOrNull() ?: return@mapNotNull null
                    if (chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true) id to chars else null
                }
                val selected = candidates.firstOrNull {
                    it.second.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
                } ?: candidates.firstOrNull()
                if (selected == null) {
                    FlashHardwareStatus(false, false, 1, 1, "No camera LED/torch hardware was detected")
                } else {
                    val max = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        selected.second.get(CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL) ?: 1
                    } else 1
                    val default = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        selected.second.get(CameraCharacteristics.FLASH_INFO_STRENGTH_DEFAULT_LEVEL) ?: 1
                    } else 1
                    val adjustable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && max > 1
                    FlashHardwareStatus(
                        true, adjustable, max.coerceAtLeast(1), default.coerceIn(1, max.coerceAtLeast(1)),
                        if (adjustable) "Torch detected; hardware brightness adjustment supported (1.." + max + ")"
                        else "Torch detected; brightness adjustment unsupported; Android default brightness will be used"
                    )
                }
            }.getOrElse {
                FlashHardwareStatus(false, false, 1, 1, "Android camera service could not enumerate flash hardware: " + it.javaClass.simpleName)
            }
        }
    }
}

/** Persistent CFA master switch. */
internal object AlarmFlashSettings {
    const val PREFS_NAME = "alarm_flash_settings_v1"
    const val KEY_ENABLED = "enabled"
    fun isEnabled(context: Context): Boolean = SafePreferences.boolean(
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE), KEY_ENABLED, true
    )
    fun setEnabled(context: Context, enabled: Boolean): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, enabled).commit()
    fun shouldRun(mode: ProtectionMode): Boolean = mode == ProtectionMode.ALARM_TRIGGERED
}


/** Serializes all in-app torch ownership and releases CFA before front-camera evidence capture. */
internal object CameraFlashRuntime {
    private var activeController: AlarmFlashController? = null

    fun claim(controller: AlarmFlashController): Boolean {
        val previous = synchronized(this) {
            if (activeController === controller) return true
            val old = activeController
            activeController = controller
            old
        }
        // Stop outside the runtime monitor to avoid lock inversion with the pulse thread.
        previous?.stop()
        // A concurrent claimant may have superseded this controller while the
        // previous owner was stopping. Never let a superseded owner turn on torch.
        return synchronized(this) { activeController === controller }
    }

    @Synchronized
    fun isOwner(controller: AlarmFlashController): Boolean = activeController === controller

    @Synchronized
    fun release(controller: AlarmFlashController) {
        if (activeController === controller) activeController = null
    }

    fun stopActive() {
        val controller = synchronized(this) { activeController }
        controller?.stop()
    }

    fun suspendForCameraCapture(): AlarmFlashController? {
        val controller = synchronized(this) { activeController }
        controller?.stop()
        return controller
    }

    fun stopBeforeCameraCapture(): AlarmFlashController? = suspendForCameraCapture()
}
