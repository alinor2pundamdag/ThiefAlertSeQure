package com.thiefalertsequre.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AlarmFlashPolicyTest {
    @Test fun flashRunsOnlyForLatchedAlarmState() {
        assertTrue(AlarmFlashSettings.shouldRun(ProtectionMode.ALARM_TRIGGERED))
        assertFalse(AlarmFlashSettings.shouldRun(ProtectionMode.ARMED))
        assertFalse(AlarmFlashSettings.shouldRun(ProtectionMode.DISARMED))
    }
    @Test fun persistentMasterSwitchUsesStablePreferenceIdentity() {
        assertTrue(AlarmFlashSettings.KEY_ENABLED == "enabled")
        assertTrue(AlarmFlashSettings.PREFS_NAME == "alarm_flash_settings_v1")
    }
}
