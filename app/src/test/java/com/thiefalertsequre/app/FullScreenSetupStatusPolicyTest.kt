package com.thiefalertsequre.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FullScreenSetupStatusPolicyTest {
    @Test fun preAndroid14HasNoSeparateFullScreenAccessGate() {
        val item = FullScreenSetupStatusPolicy.evaluate(33, false)
        assertEquals(SetupState.VERIFIED, item.state)
        assertTrue(item.detail.contains("fixed ON"))
    }

    @Test fun Android14AndLaterWithAccessIsVerified() {
        assertEquals(SetupState.VERIFIED, FullScreenSetupStatusPolicy.evaluate(34, true).state)
    }

    @Test fun fixedFsaaWithoutAndroidAccessRequiresActionAndKeepsNotificationFallback() {
        val item = FullScreenSetupStatusPolicy.evaluate(34, false)
        assertEquals(SetupState.ACTION_REQUIRED, item.state)
        assertTrue(item.detail.contains("ongoing alarm notification and alarm outputs remain the fallback"))
    }
}
