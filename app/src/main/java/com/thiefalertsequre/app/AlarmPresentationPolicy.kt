package com.thiefalertsequre.app

/**
 * FSAA is the fixed alarm presentation. Android 14+ still controls whether
 * the app is allowed to launch it as a full-screen notification.
 */
object AlarmPresentationPolicy {
    fun shouldUseFullScreenIntent(
        sdkInt: Int,
        systemAccessGranted: Boolean
    ): Boolean = sdkInt < 34 || systemAccessGranted
}
