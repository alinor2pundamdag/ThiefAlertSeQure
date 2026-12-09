package com.thiefalertsequre.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FullScreenSetupStatusPolicyTest {
    @Test fun preAndroid14HasNoSeparateFullScreenAccessGate() {
        val item = FullScreenSetupStatusPolicy.evaluate(33, false)
        assertEquals(SetupState.VERIFIED, item.state)
        assertTrue(item.detail.contains("no separate full-screen access gate"))
    }

    @Test fun Android14AndLaterWithAccessIsVerifiedWhenFsaaIsEnabled() {
        assertEquals(SetupState.VERIFIED, FullScreenSetupStatusPolicy.evaluate(34, true, true).state)
    }

    @Test fun deniedAccessRequiresActionOnlyWhenFsaaIsEnabled() {
        val item = FullScreenSetupStatusPolicy.evaluate(34, false, true)
        assertEquals(SetupState.ACTION_REQUIRED, item.state)
        assertTrue(item.detail.contains("ongoing alarm notification and enabled alarm outputs remain the fallback"))
    }

    @Test fun fsaaOffDoesNotDemandFullScreenPermission() {
        val item = FullScreenSetupStatusPolicy.evaluate(34, false, false)
        assertEquals(SetupState.NEUTRAL, item.state)
        assertTrue(item.detail.contains("not required"))
    }
}
