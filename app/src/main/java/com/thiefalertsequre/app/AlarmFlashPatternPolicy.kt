package com.thiefalertsequre.app

import android.content.Context
import kotlin.math.roundToInt

/** One authoritative percentage model shared by settings, preview, and AlarmService. */
object AlarmFlashPatternPolicy {
    private const val PREFS = AlarmFlashSettings.PREFS_NAME
    private const val KEY_SPEED_PERCENT = "speed_percent_v2"
    private const val KEY_STRENGTH_PERCENT = "strength_percent_v1"

    fun speedPercent(context: Context): Int {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.contains(KEY_SPEED_PERCENT)) {
            return SafePreferences.int(prefs, KEY_SPEED_PERCENT, 50).coerceIn(1, 100)
        }
        // Migrate the previous 50..200 multiplier to the new 1..100 control once.
        val legacy = SafePreferences.int(prefs, "speed_percent", 100).coerceIn(50, 200)
        val migrated = migrateLegacySpeedPercent(legacy)
        prefs.edit().putInt(KEY_SPEED_PERCENT, migrated)
            .remove("speed_percent").remove("pattern").remove("custom_on_ms").remove("custom_off_ms").commit()
        return migrated
    }

    fun migrateLegacySpeedPercent(legacyValue: Int): Int =
        (legacyValue.coerceIn(50, 200) / 2).coerceIn(1, 100)

    fun saveSpeedPercent(context: Context, value: Int): Boolean {
        require(value in 1..100)
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt(KEY_SPEED_PERCENT, value).remove("speed_percent").remove("pattern")
            .remove("custom_on_ms").remove("custom_off_ms").commit()
    }

    fun strengthPercent(context: Context, defaultPercent: Int = 100): Int =
        SafePreferences.int(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE), KEY_STRENGTH_PERCENT, defaultPercent).coerceIn(1, 100)

    fun saveStrengthPercent(context: Context, value: Int): Boolean {
        require(value in 1..100)
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_STRENGTH_PERCENT, value).commit()
    }

    /** 1%=2,000ms ON/OFF; 100%=170ms ON/OFF, keeping the cycle below 3Hz. */
    fun delayMs(speedPercent: Int): Long {
        val p = speedPercent.coerceIn(1, 100)
        return (2_000.0 - ((p - 1) * (1_830.0 / 99.0))).roundToInt().toLong().coerceIn(170L, 2_000L)
    }

    fun percentForTorchStrength(defaultStrength: Int, maximumStrength: Int): Int {
        val maximum = maximumStrength.coerceAtLeast(1)
        if (maximum == 1) return 100
        return (1.0 + ((defaultStrength.coerceIn(1, maximum) - 1) * 99.0 / (maximum - 1))).roundToInt().coerceIn(1, 100)
    }

    fun percentForTorchStrength(defaultStrength: Int, maximumStrength: Int): Int {
        val maximum = maximumStrength.coerceAtLeast(1)
        if (maximum == 1) return 100
        return (1.0 + ((defaultStrength.coerceIn(1, maximum) - 1) * 99.0 / (maximum - 1))).roundToInt().coerceIn(1, 100)
    }

    fun torchStrengthLevel(strengthPercent: Int, maximumStrength: Int): Int {
        val maximum = maximumStrength.coerceAtLeast(1)
        if (maximum == 1) return 1
        return (1.0 + ((strengthPercent.coerceIn(1, 100) - 1) * (maximum - 1) / 99.0))
            .roundToInt().coerceIn(1, maximum)
    }

    fun nextTorchState(currentOn: Boolean): Boolean = !currentOn
}
