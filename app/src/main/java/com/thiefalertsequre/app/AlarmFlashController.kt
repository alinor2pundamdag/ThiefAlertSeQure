package com.thiefalertsequre.app

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import android.os.Handler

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
    private val handler: Handler,
    private val onEvent: (String, String) -> Unit
) {
    private val cameraManager = context.getSystemService(CameraManager::class.java)
    private var cameraId: String? = null
    private var running = false
    private var torchOn = false
    private var expectedTorchOn = false
    private var torchCallbackRegistered = false
    private var speedPercent = 50
    private var strengthPercent = 100

    private val torchCallback = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(changedCameraId: String, enabled: Boolean) {
            if (changedCameraId != cameraId || !running) return
            if (enabled == expectedTorchOn) {
                torchOn = enabled
            } else if (!enabled && expectedTorchOn) {
                report("alarm_flash_external_interruption", "Android reported that the torch was switched off outside the CFA engine")
                stop()
            }
        }

        override fun onTorchModeUnavailable(unavailableCameraId: String) {
            if (unavailableCameraId != cameraId || !running) return
            report("alarm_flash_output_unavailable", "Android camera service reports that the torch is unavailable; audio and haptics continue")
            running = false
            handler.removeCallbacks(pulse)
            torchOn = false
            cameraId = null
            unregisterCallback()
        }
    }

    private val pulse = object : Runnable {
        override fun run() {
            if (!running) return
            val id = cameraId ?: run { stop(); return }
            val nextOn = !torchOn
            try {
                expectedTorchOn = nextOn
                if (nextOn) turnTorchOn(id) else cameraManager.setTorchMode(id, false)
                torchOn = nextOn
                handler.postDelayed(this, AlarmFlashPatternPolicy.delayMs(speedPercent))
            } catch (error: Exception) {
                report("alarm_flash_interrupted", error.javaClass.simpleName + ": " + error.message)
                stop()
            }
        }
    }

    fun start(): Boolean {
        if (running) return true
        val status = hardwareStatus(context)
        val selectedCamera = findFlashCameraId() ?: run {
            report("alarm_flash_unavailable", status.detail)
            return false
        }
        cameraId = selectedCamera
        speedPercent = AlarmFlashPatternPolicy.speedPercent(context)
        strengthPercent = AlarmFlashPatternPolicy.strengthPercent(context)
        return try {
            expectedTorchOn = true
            turnTorchOn(selectedCamera)
            torchOn = true
            running = true
            cameraManager.registerTorchCallback(torchCallback, handler)
            torchCallbackRegistered = true
            handler.postDelayed(pulse, AlarmFlashPatternPolicy.delayMs(speedPercent))
            report("alarm_flash_started", "CFA active; speed=" + speedPercent + "%; brightness=" + strengthPercent + "%; strength-control=" + status.strengthControlSupported)
            true
        } catch (error: Exception) {
            report("alarm_flash_start_failed", error.javaClass.simpleName + ": " + error.message)
            stop()
            false
        }
    }

    private fun turnTorchOn(id: String) {
        val status = hardwareStatus(context)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && status.strengthControlSupported) {
            val level = AlarmFlashPatternPolicy.torchStrengthLevel(strengthPercent, status.maximumStrength)
            @Suppress("NewApi")
            cameraManager.turnOnTorchWithStrengthLevel(id, level)
        } else {
            cameraManager.setTorchMode(id, true)
        }
    }

    fun stop() {
        running = false
        handler.removeCallbacks(pulse)
        val id = cameraId
        if (id != null && torchOn) {
            expectedTorchOn = false
            runCatching { cameraManager.setTorchMode(id, false) }
                .onFailure { report("alarm_flash_stop_failed", it.javaClass.simpleName + ": " + it.message) }
        }
        unregisterCallback()
        val hadState = cameraId != null || torchOn
        torchOn = false
        expectedTorchOn = false
        cameraId = null
        if (hadState) report("alarm_flash_stopped", "CFA torch switched off because its owner stopped")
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
                        @Suppress("NewApi")
                        selected.second.get(CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL) ?: 1
                    } else 1
                    val default = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        @Suppress("NewApi")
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
