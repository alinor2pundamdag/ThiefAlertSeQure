package com.thiefalertsequre.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AlarmFlashPatternPolicyTest {
    @Test fun speedIsMonotonicAndBoundedBelowThreeFlashesPerSecond() {
        assertEquals(2_000L, AlarmFlashPatternPolicy.delayMs(1))
        assertEquals(170L, AlarmFlashPatternPolicy.delayMs(100))
        (1..100).forEach { p ->
            val delay = AlarmFlashPatternPolicy.delayMs(p)
            assertTrue(delay in 170L..2_000L)
            if (p < 100) assertTrue(delay >= AlarmFlashPatternPolicy.delayMs(p + 1))
        }
        assertTrue(1_000.0 / (AlarmFlashPatternPolicy.delayMs(100) * 2) < 3.0)
    }
    @Test fun legacySpeedSettingsMigrateIntoTheNewPercentageRange() {
        assertEquals(25, AlarmFlashPatternPolicy.migrateLegacySpeedPercent(50))
        assertEquals(50, AlarmFlashPatternPolicy.migrateLegacySpeedPercent(100))
        assertEquals(100, AlarmFlashPatternPolicy.migrateLegacySpeedPercent(200))
    }
    @Test fun brightnessMapsToRealTorchHardwareRange() {
        assertEquals(1, AlarmFlashPatternPolicy.torchStrengthLevel(1, 8))
        assertEquals(8, AlarmFlashPatternPolicy.torchStrengthLevel(100, 8))
        assertEquals(51, AlarmFlashPatternPolicy.percentForTorchStrength(4, 7))
        assertEquals(100, AlarmFlashPatternPolicy.percentForTorchStrength(1, 1))
        assertEquals(1, AlarmFlashPatternPolicy.torchStrengthLevel(100, 1))
        (1..100).forEach { percent ->
            val level = AlarmFlashPatternPolicy.torchStrengthLevel(percent, 8)
            assertTrue(level in 1..8)
            if (percent < 100) {
                assertTrue(level <= AlarmFlashPatternPolicy.torchStrengthLevel(percent + 1, 8))
            }
        }
        assertEquals(4, AlarmFlashPatternPolicy.torchStrengthLevel(50, 8))
    }
    @Test fun torchStateAlternates() {
        assertEquals(false, AlarmFlashPatternPolicy.nextTorchState(true))
        assertEquals(true, AlarmFlashPatternPolicy.nextTorchState(false))
    }
}
