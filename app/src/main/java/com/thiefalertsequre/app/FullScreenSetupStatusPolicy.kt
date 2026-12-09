package com.thiefalertsequre.app

/** Android full-screen-intent access status for the owner-toggleable FSAA feature. */
object FullScreenSetupStatusPolicy {
    fun evaluate(
        sdkInt: Int,
        systemAccessGranted: Boolean,
        fsaaEnabled: Boolean = true
    ): SetupItem {
        val stateAndDetail = when {
            !fsaaEnabled -> SetupState.NEUTRAL to
                "FSAA is OFF. Full-screen intent access is not required until the owner enables FSAA."
            sdkInt < 34 -> SetupState.VERIFIED to
                "FSAA follows the owner setting. This Android version has no separate full-screen access gate."
            systemAccessGranted -> SetupState.VERIFIED to
                "FSAA is owner-enabled and Android full-screen notification access is available."
            else -> SetupState.ACTION_REQUIRED to
                "FSAA is owner-enabled, but Android has not granted full-screen notification access. The ongoing alarm notification and enabled alarm outputs remain the fallback."
        }
        return SetupItem("fullscreen", "Full-screen alarm presentation access", stateAndDetail.first, stateAndDetail.second)
    }
}
