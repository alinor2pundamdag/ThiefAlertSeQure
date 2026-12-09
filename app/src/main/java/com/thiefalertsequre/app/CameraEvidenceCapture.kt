package com.thiefalertsequre.app

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.Surface
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean

/** One opt-in front-camera still after successful authentication or a reported failed authentication, only while an Activity is visibly resumed. */
internal object CameraEvidenceCapture {
    private const val SETTINGS = "camera_evidence_settings"
    private const val KEY_ENABLED = "capture_after_owner_authentication"
    private const val CAPTURE_TIMEOUT_MS = 15_000L
    private const val MAX_OUTPUT_WIDTH = 3072
    private const val MAX_OUTPUT_HEIGHT = 2304
    private const val PENDING_PREFS = "camera_evidence_settings"
    private const val KEY_PENDING_FAILURE_SOURCE = "pending_failed_auth_source"
    private const val KEY_PENDING_FAILURE_AT = "pending_failed_auth_at"
    private const val KEY_PENDING_FAILURE_COUNT = "pending_failed_auth_count"
    private val inFlight = AtomicBoolean(false)

    fun isEnabled(context: Context): Boolean = runCatching {
        SafePreferences.boolean(
            context.getSharedPreferences(SETTINGS, Context.MODE_PRIVATE),
            KEY_ENABLED,
            false
        )
    }.getOrDefault(false)

    fun setEnabled(context: Context, enabled: Boolean): Boolean = runCatching {
        context.getSharedPreferences(SETTINGS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ENABLED, enabled).commit()
    }.getOrDefault(false)

    fun captureAfterSuccessfulAuthentication(activity: Activity) =
        capture(activity, "successful_owner_authentication", authenticationSucceeded = true)

    fun captureAfterFailedAuthentication(activity: Activity, source: String, onComplete: (() -> Unit)? = null) {
        capture(
            activity,
            "failed_" + source.take(40),
            authenticationSucceeded = false,
            onComplete = onComplete,
            onResult = { saved ->
                if (!saved) queueFailedAuthenticationCapture(activity, source, 1)
            }
        )
    }

    fun queueFailedDeviceCredentialCapture(context: Context, failedAttempts: Int) =
        queueFailedAuthenticationCapture(context, "device_credential", failedAttempts)

    private fun queueFailedAuthenticationCapture(context: Context, source: String, failedAttempts: Int) {
        if (!isEnabled(context) ||
            !context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_FRONT) ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED ||
            ProtectionStore(context).read().mode != ProtectionMode.ALARM_TRIGGERED
        ) return
        val prefs = context.getSharedPreferences(PENDING_PREFS, Context.MODE_PRIVATE)
        val nextCount = maxOf(
            SafePreferences.int(prefs, KEY_PENDING_FAILURE_COUNT, 0) + 1,
            failedAttempts.coerceAtLeast(1)
        )
        val saved = prefs.edit()
            .putString(KEY_PENDING_FAILURE_SOURCE, source.take(40))
            .putLong(KEY_PENDING_FAILURE_AT, System.currentTimeMillis())
            .putInt(KEY_PENDING_FAILURE_COUNT, nextCount)
            .commit()
        if (!saved) {
            recordFailure(context.applicationContext, "camera_evidence_pending_failure_queue_failed", "Could not persist a failed authentication event for a later visible camera retry")
        }
    }

    fun hasPendingFailedAuthentication(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PENDING_PREFS, Context.MODE_PRIVATE)
        return SafePreferences.string(prefs, KEY_PENDING_FAILURE_SOURCE, null) != null
    }

    fun capturePendingFailedAuthentication(activity: Activity, onComplete: () -> Unit) {
        val prefs = activity.getSharedPreferences(PENDING_PREFS, Context.MODE_PRIVATE)
        val source = SafePreferences.string(prefs, KEY_PENDING_FAILURE_SOURCE, null)
        if (source == null || inFlight.get()) { onComplete(); return }
        val pendingAt = SafePreferences.long(prefs, KEY_PENDING_FAILURE_AT, 0L)
        val now = System.currentTimeMillis()
        if (pendingAt <= 0L || now < pendingAt || now - pendingAt > 10L * 60L * 1000L) {
            prefs.edit().remove(KEY_PENDING_FAILURE_SOURCE).remove(KEY_PENDING_FAILURE_AT)
                .remove(KEY_PENDING_FAILURE_COUNT).commit()
            recordFailure(activity.applicationContext, "camera_evidence_pending_failure_expired", "Queued device-credential failure evidence expired before the app became visible")
            onComplete()
            return
        }
        val failureCount = SafePreferences.int(prefs, KEY_PENDING_FAILURE_COUNT, 1).coerceAtLeast(1)
        // Keep the durable queue until an encrypted photo is actually committed.
        // A newer failure arriving during capture must not be erased by the older save.
        val retryNewerPending = AtomicBoolean(false)
        capture(
            activity,
            "failed_" + source + "_attempts_" + failureCount,
            authenticationSucceeded = false,
            isPendingRetry = true,
            onComplete = {
                if (retryNewerPending.get() &&
                    hasPendingFailedAuthentication(activity) &&
                    isActivityVisible(activity)
                ) {
                    capturePendingFailedAuthentication(activity) {}
                }
                onComplete()
            },
            onResult = { saved ->
                if (saved) {
                    val latestSource = SafePreferences.string(prefs, KEY_PENDING_FAILURE_SOURCE, null)
                    val latestAt = SafePreferences.long(prefs, KEY_PENDING_FAILURE_AT, 0L)
                    val latestCount = SafePreferences.int(prefs, KEY_PENDING_FAILURE_COUNT, 0)
                    if (latestSource == source && latestAt == pendingAt && latestCount == failureCount) {
                        if (!prefs.edit().remove(KEY_PENDING_FAILURE_SOURCE).remove(KEY_PENDING_FAILURE_AT)
                                .remove(KEY_PENDING_FAILURE_COUNT).commit()
                        ) {
                            recordFailure(activity.applicationContext, "camera_evidence_pending_failure_clear_failed", "Photo was saved, but the pending failure marker could not be cleared")
                        }
                    } else if (latestSource != null) {
                        retryNewerPending.set(true)
                        recordFailure(activity.applicationContext, "camera_evidence_pending_failure_updated_during_capture", "A newer failed authentication event arrived during capture and remains queued")
                    }
                } else {
                    recordFailure(activity.applicationContext, "camera_evidence_pending_failure_retained", "No encrypted photo was committed; the pending native-credential failure remains queued for a later visible retry")
                }
            }
        )
    }

    private fun capture(
        activity: Activity,
        trigger: String,
        authenticationSucceeded: Boolean,
        onComplete: (() -> Unit)? = null,
        onResult: ((Boolean) -> Unit)? = null,
        isPendingRetry: Boolean = false
    ) {
        val app = activity.applicationContext
        fun completeWithoutCapture() {
            runCatching { onResult?.invoke(false) }
            if (!isPendingRetry && hasPendingFailedAuthentication(app) && isActivityVisible(activity)) {
                runCatching { capturePendingFailedAuthentication(activity) {} }
            }
            runCatching { onComplete?.invoke() }
        }
        if (!isEnabled(app)) { completeWithoutCapture(); return }
        val permissionGranted = ContextCompat.checkSelfPermission(
            activity, Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        val visible = isActivityVisible(activity)
        if (!CameraEvidencePolicy.shouldCapture(true, permissionGranted, authenticationSucceeded, visible, authenticationFailed = !authenticationSucceeded)) {
            recordFailure(app, if (!permissionGranted) "camera_evidence_permission_missing"
                else "camera_evidence_activity_not_visible",
                "Front-camera evidence was skipped; authentication state was not changed")
            completeWithoutCapture()
            return
        }
        if (!inFlight.compareAndSet(false, true)) {
            recordFailure(app, "camera_evidence_capture_busy", "A previous front-camera evidence capture is still completing")
            completeWithoutCapture()
            return
        }

        val manager = app.getSystemService(CameraManager::class.java) ?: run {
            inFlight.set(false)
            recordFailure(app, "camera_evidence_camera_service_missing", "Android did not expose the camera system service")
            completeWithoutCapture()
            return
        }
        // If the device exposes multiple front cameras, choose the one with
        // the largest advertised JPEG output instead of trusting camera ID order.
        val cameraId = runCatching {
            manager.cameraIdList
                .filter { id ->
                    manager.getCameraCharacteristics(id)
                        .get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT
                }
                .maxByOrNull { id ->
                    val map = manager.getCameraCharacteristics(id)
                        .get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                    map?.getOutputSizes(ImageFormat.JPEG)
                        ?.maxOfOrNull { size -> size.width.toLong() * size.height.toLong() } ?: 0L
                }
        }.getOrNull()
        if (cameraId == null) {
            inFlight.set(false)
            recordFailure(app, "camera_evidence_front_camera_unavailable", "No front-facing camera was reported by Android")
            completeWithoutCapture()
            return
        }

        val characteristics = runCatching { manager.getCameraCharacteristics(cameraId) }.getOrNull()
        if (characteristics == null) {
            inFlight.set(false)
            recordFailure(app, "camera_evidence_characteristics_unavailable", "Android did not return front-camera characteristics")
            completeWithoutCapture()
            return
        }
        val map = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val sizes = runCatching { map?.getOutputSizes(ImageFormat.JPEG) }.getOrNull()
        // Select the largest JPEG stream advertised by this front camera.
        // The vault encoder applies a bounded high-quality reduction only if needed.
        val size = sizes?.maxByOrNull { it.width.toLong() * it.height.toLong() }
        if (size == null) {
            inFlight.set(false)
            recordFailure(app, "camera_evidence_jpeg_unavailable", "Front camera does not expose a JPEG output size")
            completeWithoutCapture()
            return
        }

        val thread = HandlerThread("tas-camera-evidence").apply { start() }
        val handler = Handler(thread.looper)
        val reader = runCatching { ImageReader.newInstance(size.width, size.height, ImageFormat.JPEG, 1) }
            .getOrNull()
        if (reader == null) {
            inFlight.set(false)
            thread.quitSafely()
            recordFailure(app, "camera_evidence_reader_failed", "Android could not create a bounded JPEG image reader")
            completeWithoutCapture()
            return
        }

        // Pause the rear CFA torch only for the short camera hand-off. If the
        // alarm is still latched when capture ends, restore the same controller.
        val suspendedFlash = CameraFlashRuntime.stopBeforeCameraCapture()
        fun resumeFlashIfAlarmStillLatched() {
            if (suspendedFlash != null &&
                ProtectionStore(app).read().mode == ProtectionMode.ALARM_TRIGGERED
            ) runCatching { suspendedFlash.start() }
        }

        val finished = AtomicBoolean(false)
        val activityVisible = AtomicBoolean(visible)
        val lifecycle = (activity as LifecycleOwner).lifecycle
        var lifecycleObserver: LifecycleEventObserver? = null
        var camera: CameraDevice? = null
        var session: CameraCaptureSession? = null

        fun finish(event: String? = null, detail: String = "") {
            if (!finished.compareAndSet(false, true)) return
            handler.removeCallbacksAndMessages(null)
            runCatching { session?.close() }
            runCatching { camera?.close() }
            runCatching { reader.close() }
            lifecycleObserver?.let { observer ->
                Handler(Looper.getMainLooper()).post {
                    runCatching { lifecycle.removeObserver(observer) }
                }
            }
            if (event != null) recordFailure(app, event, detail)
            thread.quitSafely()
            resumeFlashIfAlarmStillLatched()
            Handler(Looper.getMainLooper()).post {
                runCatching { onResult?.invoke(event == null) }
                inFlight.set(false)
                if (!isPendingRetry && hasPendingFailedAuthentication(app) && isActivityVisible(activity)) {
                    runCatching { capturePendingFailedAuthentication(activity) {} }
                }
                runCatching { onComplete?.invoke() }
            }
        }

        lifecycleObserver = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP || event == Lifecycle.Event.ON_DESTROY) {
                activityVisible.set(false)
                handler.post {
                    finish(
                        "camera_evidence_activity_not_visible",
                        "App left the visible state before the front-camera evidence photo was saved"
                    )
                }
            }
        }
        lifecycle.addObserver(lifecycleObserver!!)

        handler.postDelayed({
            finish("camera_evidence_capture_timeout", "Front-camera still capture did not complete within 15 seconds")
        }, CAPTURE_TIMEOUT_MS)

        reader.setOnImageAvailableListener({ source ->
            val image = runCatching { source.acquireLatestImage() }.getOrNull() ?: return@setOnImageAvailableListener
            val jpeg = try {
                val buffer = image.planes.firstOrNull()?.buffer
                    ?: throw IllegalStateException("Camera returned no JPEG plane")
                val byteCount = buffer.remaining()
                require(CameraEvidencePolicy.isValidSourceImageSize(byteCount)) {
                    "Camera JPEG exceeds the bounded source-image limit"
                }
                ByteArray(byteCount).also { buffer.get(it) }
            } catch (error: Exception) {
                image.close()
                finish("camera_evidence_image_read_failed", error.javaClass.simpleName)
                return@setOnImageAvailableListener
            }
            image.close()
            val boundedJpeg = try {
                boundJpeg(jpeg)
            } catch (error: Exception) {
                null
            }
            if (boundedJpeg == null) {
                jpeg.fill(0)
                finish("camera_evidence_image_rejected", "JPEG could not be safely decoded and compressed below the 5 MiB evidence size limit")
                return@setOnImageAvailableListener
            }
            // Avoid retaining the original camera buffer after producing a
            // separate bounded image. If the source already met the vault
            // limit, it is the same array and is cleared after encryption.
            if (boundedJpeg !== jpeg) jpeg.fill(0)
            if (finished.get() || !activityVisible.get() || !isActivityVisible(activity)) {
                boundedJpeg.fill(0)
                finish(
                    "camera_evidence_activity_not_visible",
                    "Front-camera evidence was discarded because the Activity stopped before encrypted commit"
                )
                return@setOnImageAvailableListener
            }
            val entry = try {
                runCatching { CameraEvidenceVault.save(app, boundedJpeg, trigger) }.getOrNull()
            } finally {
                boundedJpeg.fill(0)
            }
            if (entry == null) {
                finish("camera_evidence_storage_failed", "Encrypted front-camera evidence could not be committed to local storage")
            } else {
                runCatching {
                    LocalEvidenceVault.recordAsync(
                        app,
                        "front_camera_evidence_saved",
                        "id=${entry.id}; sha256=${entry.sha256}; bytes=${entry.sizeBytes}; trigger=$trigger"
                    )
                }
                runCatching {
                    LocalTamperHistory.record(
                        app,
                        "front_camera_evidence_saved",
                        "Encrypted front-camera photo saved; trigger=$trigger; id=${entry.id}; sha256=${entry.sha256}"
                    )
                }
                notifyOwner(app, "Front-camera evidence saved securely.")
                finish()
            }
        }, handler)

        try {
            manager.openCamera(cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(device: CameraDevice) {
                    camera = device
                    if (finished.get()) {
                        device.close()
                        return
                    }
                    if (!activityVisible.get()) {
                        finish("camera_evidence_activity_not_visible", "App left the visible state before the front-camera device opened")
                        return
                    }
                    try {
                        device.createCaptureSession(
                            listOf(reader.surface),
                            object : CameraCaptureSession.StateCallback() {
                                override fun onConfigured(configured: CameraCaptureSession) {
                                    session = configured
                                    if (finished.get()) {
                                        configured.close()
                                        return
                                    }
                                    if (!isActivityVisible(activity)) {
                                        finish("camera_evidence_activity_not_visible", "App left the visible state before the front-camera photo was captured")
                                        return
                                    }
                                    try {
                                        val request = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                                            addTarget(reader.surface)
                                            set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                                            val afModes = characteristics.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)
                                            val selectedAfMode = when {
                                                afModes?.contains(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE) == true ->
                                                    CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
                                                afModes?.contains(CaptureRequest.CONTROL_AF_MODE_AUTO) == true ->
                                                    CaptureRequest.CONTROL_AF_MODE_AUTO
                                                afModes?.contains(CaptureRequest.CONTROL_AF_MODE_EDOF) == true ->
                                                    CaptureRequest.CONTROL_AF_MODE_EDOF
                                                else -> CaptureRequest.CONTROL_AF_MODE_OFF
                                            }
                                            set(CaptureRequest.CONTROL_AF_MODE, selectedAfMode)
                                            if (selectedAfMode == CaptureRequest.CONTROL_AF_MODE_AUTO) {
                                                set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_START)
                                            }
                                            set(CaptureRequest.CONTROL_CAPTURE_INTENT, CaptureRequest.CONTROL_CAPTURE_INTENT_STILL_CAPTURE)
                                            val aeModes = characteristics.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES)
                                            if (aeModes?.contains(CaptureRequest.CONTROL_AE_MODE_ON) == true) {
                                                set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                                            }
                                            val awbModes = characteristics.get(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES)
                                            if (awbModes?.contains(CaptureRequest.CONTROL_AWB_MODE_AUTO) == true) {
                                                set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO)
                                            }
                                            val noiseModes = characteristics.get(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES)
                                            if (noiseModes?.contains(CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY) == true) {
                                                set(CaptureRequest.NOISE_REDUCTION_MODE, CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY)
                                            }
                                            val edgeModes = characteristics.get(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES)
                                            if (edgeModes?.contains(CaptureRequest.EDGE_MODE_HIGH_QUALITY) == true) {
                                                set(CaptureRequest.EDGE_MODE, CaptureRequest.EDGE_MODE_HIGH_QUALITY)
                                            }
                                            val hotPixelModes = characteristics.get(CameraCharacteristics.HOT_PIXEL_AVAILABLE_HOT_PIXEL_MODES)
                                            if (hotPixelModes?.contains(CaptureRequest.HOT_PIXEL_MODE_HIGH_QUALITY) == true) {
                                                set(CaptureRequest.HOT_PIXEL_MODE, CaptureRequest.HOT_PIXEL_MODE_HIGH_QUALITY)
                                            }
                                            val stabilizationModes = characteristics.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)
                                            if (stabilizationModes?.contains(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON) == true) {
                                                set(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON)
                                            }
                                            set(CaptureRequest.JPEG_QUALITY, 95.toByte())
                                            val sensorOrientation = characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0
                                            val rotation = when (activity.windowManager.defaultDisplay.rotation) {
                                                Surface.ROTATION_90 -> 90
                                                Surface.ROTATION_180 -> 180
                                                Surface.ROTATION_270 -> 270
                                                else -> 0
                                            }
                                            set(CaptureRequest.JPEG_ORIENTATION, (sensorOrientation - rotation + 360) % 360)
                                        }.build()
                                        configured.capture(request, object : CameraCaptureSession.CaptureCallback() {
                                            override fun onCaptureFailed(
                                                session: CameraCaptureSession,
                                                request: CaptureRequest,
                                                failure: android.hardware.camera2.CaptureFailure
                                            ) {
                                                finish("camera_evidence_capture_failed", "Android camera capture failed with reason ${failure.reason}")
                                            }
                                        }, handler)
                                    } catch (error: Exception) {
                                        finish("camera_evidence_capture_failed", error.javaClass.simpleName + ": " + error.message)
                                    }
                                }

                                override fun onConfigureFailed(configured: CameraCaptureSession) {
                                    finish("camera_evidence_session_failed", "Android could not configure the front-camera JPEG capture session")
                                }
                            },
                            handler
                        )
                    } catch (error: Exception) {
                        finish("camera_evidence_session_failed", error.javaClass.simpleName + ": " + error.message)
                    }
                }

                override fun onDisconnected(device: CameraDevice) {
                    device.close()
                    finish("camera_evidence_camera_disconnected", "Front camera disconnected before the evidence photo was saved")
                }

                override fun onError(device: CameraDevice, error: Int) {
                    device.close()
                    finish("camera_evidence_camera_error", "Android camera error code $error")
                }
            }, handler)
        } catch (error: SecurityException) {
            finish("camera_evidence_permission_error", "Android denied front-camera access after permission was granted")
        } catch (error: CameraAccessException) {
            finish("camera_evidence_access_error", "Android camera access failed: ${error.reason}")
        } catch (error: Exception) {
            finish("camera_evidence_start_failed", error.javaClass.simpleName + ": " + error.message)
        }
    }

    private fun boundJpeg(source: ByteArray): ByteArray? {
        if (!CameraEvidencePolicy.isValidSourceImageSize(source.size)) return null
        if (CameraEvidencePolicy.isValidImageSize(source.size)) return source
        // Inspect dimensions first, then decode with a power-of-two sample size.
        // This prevents a large OEM JPEG from expanding into an unbounded bitmap
        // on a low-memory device before the final 3072x2304 resize.
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(source, 0, source.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val sampleSize = CameraEvidencePolicy.decodeSampleSize(
            bounds.outWidth, bounds.outHeight, MAX_OUTPUT_WIDTH, MAX_OUTPUT_HEIGHT
        )
        val decodeOptions = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val bitmap = runCatching {
            BitmapFactory.decodeByteArray(source, 0, source.size, decodeOptions)
        }.getOrNull() ?: return null
        return try {
            val scale = minOf(
                1f,
                MAX_OUTPUT_WIDTH.toFloat() / bitmap.width.coerceAtLeast(1),
                MAX_OUTPUT_HEIGHT.toFloat() / bitmap.height.coerceAtLeast(1)
            )
            val resized = if (scale < 1f) {
                Bitmap.createScaledBitmap(
                    bitmap,
                    (bitmap.width * scale).toInt().coerceAtLeast(1),
                    (bitmap.height * scale).toInt().coerceAtLeast(1),
                    true
                )
            } else bitmap
            try {
                for (quality in listOf(95, 90, 85, 80, 75)) {
                    val output = ByteArrayOutputStream()
                    if (!resized.compress(Bitmap.CompressFormat.JPEG, quality, output)) continue
                    val bytes = output.toByteArray()
                    if (CameraEvidencePolicy.isValidImageSize(bytes.size)) return bytes
                }
                null
            } finally {
                if (resized !== bitmap) resized.recycle()
            }
        } finally {
            bitmap.recycle()
        }
    }

    private fun isActivityVisible(activity: Activity): Boolean =
        activity is androidx.lifecycle.LifecycleOwner &&
            (activity as androidx.lifecycle.LifecycleOwner).lifecycle.currentState
                .isAtLeast(Lifecycle.State.RESUMED) &&
            !activity.isFinishing &&
            (android.os.Build.VERSION.SDK_INT < 17 || !activity.isDestroyed)

    private fun recordFailure(context: Context, event: String, detail: String) {
        runCatching { LocalEvidenceVault.recordAsync(context, event, detail) }
        runCatching { LocalTamperHistory.record(context, event, detail) }
        notifyOwner(context, "Front-camera evidence was not saved. Owner authentication and alarm state were not changed.")
    }

    private fun notifyOwner(context: Context, message: String) {
        Handler(Looper.getMainLooper()).post {
            runCatching {
                Toast.makeText(context.applicationContext, message, Toast.LENGTH_LONG).show()
            }
        }
    }
}
