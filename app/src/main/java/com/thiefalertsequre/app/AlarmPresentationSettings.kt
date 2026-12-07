package com.thiefalertsequre.app

import android.content.Context

/** Owner-controlled presentation and automatic-lock switches. */
object AlarmPresentationSettings {
    private const val PREFS = "alarm_presentation_settings_v1"
    private const val KEY_FSAA_ENABLED = "fsaa_enabled"
    private const val KEY_AUTO_LOCK_ENABLED = "automatic_screen_lock_enabled"

    // Preserve the prior active behavior on upgrade while allowing the owner to
    // switch either capability off independently at any time.
    fun isFsaaEnabled(context: Context): Boolean =
        SafePreferences.boolean(
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE),
            KEY_FSAA_ENABLED,
            true
        )

    fun setFsaaEnabled(context: Context, enabled: Boolean): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_FSAA_ENABLED, enabled).commit()

    fun isAutomaticScreenLockEnabled(context: Context): Boolean =
        SafePreferences.boolean(
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE),
            KEY_AUTO_LOCK_ENABLED,
            true
        )

    fun setAutomaticScreenLockEnabled(context: Context, enabled: Boolean): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_AUTO_LOCK_ENABLED, enabled).commit()
}
