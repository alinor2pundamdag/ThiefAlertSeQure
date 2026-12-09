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

    @Test fun chargerRemovalGracePeriodIsTheOnlyTenSecondCountdown() {
        assertEquals(10_000L, COUNTDOWN_MS)
    }
}
