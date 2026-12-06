package com.thiefalertsequre.app

/**
 * FSAA is the fixed alarm presentation. Android 14+ still controls whether
 * the app is allowed to launch it as a full-screen notification.
 */
object AlarmPresentationPolicy {
    const val ALARM_START_COUNTDOWN_MS = 10_000L

    fun shouldUseFullScreenIntent(
        sdkInt: Int,
        systemAccessGranted: Boolean
    ): Boolean = sdkInt < 34 || systemAccessGranted

    fun remainingCountdownMs(alarmStartedAtEpochMs: Long, nowEpochMs: Long): Long {
        if (alarmStartedAtEpochMs <= 0L) return 0L
        if (nowEpochMs < alarmStartedAtEpochMs) return 0L
        val elapsed = nowEpochMs - alarmStartedAtEpochMs
        return (ALARM_START_COUNTDOWN_MS - elapsed).coerceAtLeast(0L)
    }
}
