package com.thiefalertsequre.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AlarmPresentationPolicyTest {
    @Test fun preAndroid14AllowsAlarmFullScreenIntent() {
        assertTrue(AlarmPresentationPolicy.shouldUseFullScreenIntent(26, false))
        assertTrue(AlarmPresentationPolicy.shouldUseFullScreenIntent(33, false))
    }

    @Test fun Android14AndLaterRequireSystemFullScreenAccess() {
        assertFalse(AlarmPresentationPolicy.shouldUseFullScreenIntent(34, false))
        assertFalse(AlarmPresentationPolicy.shouldUseFullScreenIntent(36, false))
        assertTrue(AlarmPresentationPolicy.shouldUseFullScreenIntent(34, true))
        assertTrue(AlarmPresentationPolicy.shouldUseFullScreenIntent(37, true))
    }

    @Test fun fsaaAddsNoCountdownAfterProtectionHasTriggered() {
        assertEquals(0L, AlarmPresentationPolicy.ALARM_START_COUNTDOWN_MS)
        assertEquals(0L, AlarmPresentationPolicy.remainingCountdownMs(1_000L, 1_000L))
        assertEquals(0L, AlarmPresentationPolicy.remainingCountdownMs(1_000L, 6_000L))
        assertEquals(0L, AlarmPresentationPolicy.remainingCountdownMs(1_000L, 11_000L))
    }

    @Test fun invalidOrFutureAlarmTimestampCannotDelayAlarmOutputs() {
        assertEquals(0L, AlarmPresentationPolicy.remainingCountdownMs(0L, 10_000L))
        assertEquals(0L, AlarmPresentationPolicy.remainingCountdownMs(10_000L, 9_000L))
    }
}
