package com.thiefalertsequre.app

/**
 * FSAA does not add a second countdown after protection has already triggered.
 * The existing protection countdown owns the alarm trigger deadline.
 */
object AlarmPresentationPolicy {
    const val ALARM_START_COUNTDOWN_MS = 0L

    fun shouldUseFullScreenIntent(
        sdkInt: Int,
        systemAccessGranted: Boolean
    ): Boolean = sdkInt < 34 || systemAccessGranted

    /** Alarm outputs are due immediately once protection enters ALARM_TRIGGERED. */
    fun remainingCountdownMs(alarmStartedAtEpochMs: Long, nowEpochMs: Long): Long = 0L
}
