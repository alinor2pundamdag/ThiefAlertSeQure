package com.thiefalertsequre.app

/**
 * The only ten-second countdown is ProtectionEngine's charger-removal grace
 * period. Once ALARM_TRIGGERED is persisted, FSAA and enabled alarm outputs
 * start immediately; this policy only gates Android full-screen-intent access.
 */
object AlarmPresentationPolicy {
    fun shouldUseFullScreenIntent(
        sdkInt: Int,
        systemAccessGranted: Boolean
    ): Boolean = sdkInt < 34 || systemAccessGranted
}
