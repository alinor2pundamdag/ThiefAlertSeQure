package com.thiefalertsequre.app

/** Consent, authentication-event, retention and size rules for local photo evidence. */
internal object CameraEvidencePolicy {
    const val MAX_IMAGES = 20
    const val MAX_IMAGE_BYTES = 5 * 1024 * 1024
    const val MAX_SOURCE_IMAGE_BYTES = 48 * 1024 * 1024
    const val MAX_ENCRYPTED_FILE_OVERHEAD_BYTES = 64
    const val MAX_STAGING_FILES = MAX_IMAGES + 1
    const val MAX_TOTAL_STORAGE_BYTES = MAX_STAGING_FILES.toLong() *
        (MAX_IMAGE_BYTES + MAX_ENCRYPTED_FILE_OVERHEAD_BYTES).toLong()
    const val RETENTION_MS = 30L * 24L * 60L * 60L * 1000L

    fun shouldCapture(
        ownerEnabled: Boolean,
        cameraPermissionGranted: Boolean,
        authenticationSucceeded: Boolean,
        activityVisible: Boolean,
        authenticationFailed: Boolean = false
    ): Boolean = ownerEnabled && cameraPermissionGranted &&
        (authenticationSucceeded || authenticationFailed) && activityVisible

    fun isRetained(timestampEpochMs: Long, nowEpochMs: Long): Boolean =
        timestampEpochMs > 0L && nowEpochMs >= timestampEpochMs &&
            nowEpochMs - timestampEpochMs <= RETENTION_MS

    fun isValidImageSize(sizeBytes: Int): Boolean = sizeBytes in 1..MAX_IMAGE_BYTES
    fun isValidSourceImageSize(sizeBytes: Int): Boolean = sizeBytes in 1..MAX_SOURCE_IMAGE_BYTES

    fun decodeSampleSize(width: Int, height: Int, maxWidth: Int, maxHeight: Int): Int {
        if (width <= 0 || height <= 0 || maxWidth <= 0 || maxHeight <= 0) return 1
        val shrinkRatio = maxOf(width.toDouble() / maxWidth, height.toDouble() / maxHeight)
        var sampleSize = 1
        while (sampleSize < (1 shl 15) && sampleSize * 2 <= shrinkRatio) sampleSize *= 2
        if (sampleSize < (1 shl 15) && shrinkRatio / sampleSize >= 1.5) sampleSize *= 2
        return sampleSize
    }

    fun isWithinStorageBudget(fileCount: Int, totalBytes: Long): Boolean =
        fileCount in 0..MAX_STAGING_FILES && totalBytes in 0L..MAX_TOTAL_STORAGE_BYTES
}
