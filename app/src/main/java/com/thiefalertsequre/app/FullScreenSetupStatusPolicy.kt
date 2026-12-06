package com.thiefalertsequre.app

/**
 * FSAA is fixed ON while an alarm is active. Android 14+ controls the
 * separate full-screen-intent permission; the alarm notification remains
 * the fallback when Android does not grant that presentation capability.
 */
object FullScreenSetupStatusPolicy {
    fun evaluate(sdkInt: Int, systemAccessGranted: Boolean): SetupItem {
        val stateAndDetail = when {
            sdkInt < 34 -> SetupState.VERIFIED to
                "FSAA presentation is fixed ON. This Android version has no separate full-screen access gate."
            systemAccessGranted -> SetupState.VERIFIED to
                "FSAA presentation is fixed ON and Android full-screen notification access is available."
            else -> SetupState.ACTION_REQUIRED to
                "FSAA presentation is fixed ON, but Android has not granted full-screen notification access. The ongoing alarm notification and alarm outputs remain the fallback."
        }
        return SetupItem("fullscreen", "Full-screen alarm presentation access", stateAndDetail.first, stateAndDetail.second)
    }
}
