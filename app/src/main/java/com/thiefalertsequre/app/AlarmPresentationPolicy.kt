package com.thiefalertsequre.app

/**
 * The charger-removal grace period is owned by ProtectionEngine.
 * This separate ten-second interval is the visible FSAA presentation window;
 * alarm outputs use the same persisted ALARM_TRIGGERED timestamp as their deadline.
 */
object AlarmPresentationPolicy {
    const val ALARM_START_COUNTDOWN_MS = 10_000L

    fun shouldUseFullScreenIntent(
        sdkInt: Int,
        systemAccessGranted: Boolean
    ): Boolean = sdkInt < 34 || systemAccessGranted

    /** Invalid/future timestamps fail open so a corrupt clock cannot silence the alarm. */
    fun remainingCountdownMs(alarmStartedAtEpochMs: Long, nowEpochMs: Long): Long {
        if (alarmStartedAtEpochMs <= 0L || nowEpochMs < alarmStartedAtEpochMs) return 0L
        val elapsed = nowEpochMs - alarmStartedAtEpochMs
        return (ALARM_START_COUNTDOWN_MS - elapsed).coerceAtLeast(0L)
    }
}
