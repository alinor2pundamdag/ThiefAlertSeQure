package com.thiefalertsequre.app

/**
 * OEM launch-manager and battery controls are private vendor state. Android
 * exposes no public API to inspect them, so vendor-managed controls remain
 * UNKNOWN until the owner checks them manually. Pixel/Motorola use Android's
 * standard per-app battery controls and do not require a separate OEM switch.
 */
internal object OemBackgroundSetupPolicy {
    fun evaluate(manufacturer: String, brand: String): SetupItem {
        val family = AndroidDeviceCompatibility.family(manufacturer, brand)
        val standardAndroid = family == AndroidDeviceCompatibility.Family.GOOGLE_PIXEL ||
            family == AndroidDeviceCompatibility.Family.MOTOROLA
        val familyName = AndroidDeviceCompatibility.familyLabel(manufacturer, brand)
        val detail = if (standardAndroid) {
            "$familyName generally uses Android's standard App info → App battery usage controls rather than a separate OEM auto-start allowlist. Review background usage and choose Unrestricted only if available and needed. This status is not remotely verifiable."
        } else {
            AndroidDeviceCompatibility.backgroundSettingsGuide(manufacturer, brand) +
                "\n\nManual check required: Android does not expose these vendor controls to ordinary apps, so ThiefAlertSeQure never marks them VERIFIED automatically."
        }
        return SetupItem(
            id = "oem_background",
            title = "$familyName background & battery controls",
            state = if (standardAndroid) SetupState.NEUTRAL else SetupState.UNKNOWN,
            detail = detail
        )
    }
}
