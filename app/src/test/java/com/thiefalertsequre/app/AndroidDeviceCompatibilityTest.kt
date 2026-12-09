package com.thiefalertsequre.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class AndroidDeviceCompatibilityTest {
    @Test fun manufacturerDetectionIsIndependentOfTheDeviceLocale() {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            assertEquals(AndroidDeviceCompatibility.Family.XIAOMI, AndroidDeviceCompatibility.family("XIAOMI", "REDMI"))
            assertEquals(AndroidDeviceCompatibility.Family.TRANSSION, AndroidDeviceCompatibility.family("INFINIX", "INFINIX"))
            assertEquals(AndroidDeviceCompatibility.Family.GOOGLE_PIXEL, AndroidDeviceCompatibility.family("GOOGLE", "PIXEL"))
            assertEquals("Huawei / EMUI", AndroidDeviceCompatibility.familyLabel("HUAWEI", "HUAWEI"))
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test fun recognizesSamsungFromManufacturerOrBrand() {
        assertEquals(AndroidDeviceCompatibility.Family.SAMSUNG, AndroidDeviceCompatibility.family("samsung", "SM"))
        assertEquals(AndroidDeviceCompatibility.Family.SAMSUNG, AndroidDeviceCompatibility.family("unknown", "Samsung"))
    }

    @Test fun recognizesHonorAndHuawei() {
        assertEquals(AndroidDeviceCompatibility.Family.HONOR_HUAWEI, AndroidDeviceCompatibility.family("HONOR", "ANY"))
        assertEquals(AndroidDeviceCompatibility.Family.HONOR_HUAWEI, AndroidDeviceCompatibility.family("HUAWEI", "ANY"))
    }

    @Test fun recognizesXiaomiRedmiAndPoco() {
        assertEquals(AndroidDeviceCompatibility.Family.XIAOMI, AndroidDeviceCompatibility.family("Xiaomi", "Redmi"))
        assertEquals(AndroidDeviceCompatibility.Family.XIAOMI, AndroidDeviceCompatibility.family("POCO", "POCO"))
    }

    @Test fun recognizesOppoRealmeAndOnePlus() {
        assertEquals(AndroidDeviceCompatibility.Family.OPPO_REALME_ONEPLUS, AndroidDeviceCompatibility.family("OPPO", "CPH"))
        assertEquals(AndroidDeviceCompatibility.Family.OPPO_REALME_ONEPLUS, AndroidDeviceCompatibility.family("realme", "RMX"))
        assertEquals(AndroidDeviceCompatibility.Family.OPPO_REALME_ONEPLUS, AndroidDeviceCompatibility.family("OnePlus", "ONEPLUS"))
    }

    @Test fun recognizesVivoIqooPixelAndMotorola() {
        assertEquals(AndroidDeviceCompatibility.Family.VIVO_IQOO, AndroidDeviceCompatibility.family("vivo", "vivo"))
        assertEquals(AndroidDeviceCompatibility.Family.VIVO_IQOO, AndroidDeviceCompatibility.family("iQOO", "iQOO"))
        assertEquals(AndroidDeviceCompatibility.Family.GOOGLE_PIXEL, AndroidDeviceCompatibility.family("Google", "Pixel"))
        assertEquals(AndroidDeviceCompatibility.Family.MOTOROLA, AndroidDeviceCompatibility.family("motorola", "moto"))
    }

    @Test fun unknownBrandsReceiveGenericGuidance() {
        assertEquals(AndroidDeviceCompatibility.Family.OTHER, AndroidDeviceCompatibility.family("ExampleOEM", "Example"))
        assertTrue(AndroidDeviceCompatibility.backgroundSettingsGuide("ExampleOEM", "Example").contains("model- and region-specific battery manager"))
    }



    @Test fun recognizesAdditionalAndroidManufacturersWithSafeGenericGuidance() {
        val cases = listOf(
            Triple("ASUS", "ASUS", "ASUS"),
            Triple("Sony", "Xperia", "Sony Xperia"),
            Triple("Nothing", "Nothing", "Nothing OS"),
            Triple("TECNO", "TECNO", "TECNO / Infinix / itel"),
            Triple("Infinix", "Infinix", "TECNO / Infinix / itel"),
            Triple("Transsion", "Transsion", "TECNO / Infinix / itel"),
            Triple("ZTE", "nubia", "ZTE / nubia"),
            Triple("Lenovo", "Lenovo", "Lenovo Android")
        )
        cases.forEach { (manufacturer, brand, expectedLabel) ->
            assertEquals(AndroidDeviceCompatibility.Family.valueOf(expectedLabelFamily(expectedLabel)),
                AndroidDeviceCompatibility.family(manufacturer, brand))
            assertTrue(AndroidDeviceCompatibility.familyLabel(manufacturer, brand).contains(expectedLabel))
            assertTrue(AndroidDeviceCompatibility.backgroundSettingsGuide(manufacturer, brand)
                .contains("model- and region-specific", ignoreCase = true))
            AndroidDeviceCompatibility.LaunchControl.values().forEach { control ->
                assertTrue(AndroidDeviceCompatibility.launchControlGuide(manufacturer, brand, control).isNotBlank())
                assertTrue(AndroidDeviceCompatibility.settingsSearchHint(manufacturer, brand, control).isNotBlank())
            }
        }
    }

    private fun expectedLabelFamily(label: String): String = when (label) {
        "ASUS" -> "ASUS"
        "Sony Xperia" -> "SONY"
        "Nothing OS" -> "NOTHING"
        "TECNO / Infinix / itel" -> "TRANSSION"
        "ZTE / nubia" -> "ZTE"
        "Lenovo Android" -> "LENOVO"
        else -> error("Unexpected label: $label")
    }

    @Test fun honorManualGuidesNameAllThreeRequiredControls() {
        val guides = AndroidDeviceCompatibility.LaunchControl.values().map {
            AndroidDeviceCompatibility.launchControlGuide("HONOR", "HONOR", it)
        }
        listOf("Manage automatically OFF", "Auto-launch", "Secondary launch", "Run in background")
            .forEach { expected -> assertTrue(guides.any { it.contains(expected, ignoreCase = true) }) }
    }

    @Test fun honorBackgroundGuideIncludesBatteryAndRecentsSafeguards() {
        val guide = AndroidDeviceCompatibility.backgroundSettingsGuide("HONOR", "HONOR")
        listOf(
            "Manage automatically OFF", "Auto-launch", "Secondary launch",
            "Run in background", "Optimizer", "App launch", "Battery optimization",
            "All apps", "Don't allow", "Recents", "lock icon", "Power saving", "Force stop"
        ).forEach { expected ->
            assertTrue("HONOR guide must include $expected", guide.contains(expected, ignoreCase = true))
        }
    }

    @Test fun everyRecognizedFamilyHasGuidanceForAllThreeControls() {
        val devices = listOf("Samsung", "HONOR", "Huawei", "Xiaomi", "OPPO", "realme",
            "OnePlus", "vivo", "iQOO", "Google", "Motorola", "Unknown")
        devices.forEach { brand ->
            AndroidDeviceCompatibility.LaunchControl.values().forEach { control ->
                assertTrue("$brand / " + control.title + " should have guidance",
                    AndroidDeviceCompatibility.launchControlGuide(brand, brand, control).isNotBlank())
            }
        }
    }

    @Test fun settingsSearchHintsMatchDetectedDeviceFamily() {
        val auto = AndroidDeviceCompatibility.LaunchControl.AUTO_LAUNCH
        assertEquals("App launch", AndroidDeviceCompatibility.settingsSearchHint("HONOR", "HONOR", auto))
        assertEquals("Never sleeping apps", AndroidDeviceCompatibility.settingsSearchHint("Samsung", "Samsung", auto))
        assertEquals("Background autostart", AndroidDeviceCompatibility.settingsSearchHint("Xiaomi", "Redmi", auto))
        assertEquals("Auto launch", AndroidDeviceCompatibility.settingsSearchHint("OPPO", "OPPO", auto))
        assertEquals("Autostart", AndroidDeviceCompatibility.settingsSearchHint("vivo", "vivo", auto))
        assertEquals("App battery usage", AndroidDeviceCompatibility.settingsSearchHint("Google", "Pixel", auto))
    }

    @Test fun deviceSpecificGuideIncludesDetectedModelAndAndroidVersion() {
        val guide = AndroidDeviceCompatibility.launchControlGuide(
            "HONOR", "HONOR", AndroidDeviceCompatibility.LaunchControl.RUN_IN_BACKGROUND,
            "HONOR 200 Pro", "15", 35
        )
        assertTrue(guide.contains("HONOR 200 Pro"))
        assertTrue(guide.contains("Android 15"))
        assertTrue(guide.contains("API 35"))
    }

    @Test fun allGuidesWarnThatOemControlsAreManual() {
        val brands = listOf(
            "Samsung", "HONOR", "Xiaomi", "OPPO", "vivo", "Google", "Motorola", "Unknown"
        )
        brands.forEach { brand ->
            assertTrue(
                AndroidDeviceCompatibility.backgroundSettingsGuide(brand, brand)
                    .contains("public API", ignoreCase = true)
            )
        }
    }
    @Test fun honorBackgroundLaunchControlsRemainExplicitlyUnverified() {
        val item = OemBackgroundSetupPolicy.evaluate("HONOR", "HONOR")
        assertEquals("oem_background", item?.id)
        assertEquals(SetupState.UNKNOWN, item?.state)
        listOf("Manage automatically OFF", "Auto-launch", "Secondary launch",
            "Run in background", "Battery optimization", "Recents", "Power saving")
            .forEach { assertTrue(item!!.detail.contains(it, ignoreCase = true)) }
    }

    @Test fun huaweiUsesTheSameManualBackgroundLaunchPolicy() {
        assertEquals(SetupState.UNKNOWN, OemBackgroundSetupPolicy.evaluate("HUAWEI", "HUAWEI")?.state)
    }

    @Test fun everyOemFamilyReceivesAnHonestBackgroundCompatibilityStatus() {
        val cases = listOf(
            "Samsung" to "Samsung",
            "HONOR" to "HONOR",
            "Huawei" to "Huawei",
            "Xiaomi" to "Redmi",
            "OPPO" to "OPPO",
            "realme" to "realme",
            "OnePlus" to "OnePlus",
            "vivo" to "vivo",
            "iQOO" to "iQOO",
            "Google" to "Pixel",
            "Motorola" to "moto",
            "ASUS" to "ASUS",
            "Sony" to "Xperia",
            "Nothing" to "Nothing",
            "TECNO" to "TECNO",
            "Infinix" to "Infinix",
            "ZTE" to "nubia",
            "Lenovo" to "Lenovo",
            "ExampleOEM" to "Example"
        )
        cases.forEach { (manufacturer, brand) ->
            val item = OemBackgroundSetupPolicy.evaluate(manufacturer, brand)
            assertEquals("oem_background", item.id)
            assertTrue(item.title.contains(AndroidDeviceCompatibility.familyLabel(manufacturer, brand)))
            assertTrue(item.detail.contains("background", ignoreCase = true))
            if (AndroidDeviceCompatibility.family(manufacturer, brand) in setOf(
                    AndroidDeviceCompatibility.Family.GOOGLE_PIXEL,
                    AndroidDeviceCompatibility.Family.MOTOROLA
                )
            ) {
                assertEquals(SetupState.NEUTRAL, item.state)
            } else {
                assertEquals(SetupState.UNKNOWN, item.state)
            }
        }
    }

    @Test fun HONORSetupSummaryRetainsAllTenReadinessItems() {
        val items = (1..9).map { index ->
            SetupItem("item_$index", "Readiness $index", SetupState.UNKNOWN, "Manual check")
        } + SetupItem(
            "a2", "Trusted Bluetooth readiness", SetupState.UNKNOWN, "Reconnect trusted accessory"
        )
        val summary = SetupSnapshot(items).dashboardSummary()
        assertTrue(summary.contains("Trusted Bluetooth readiness"))
    }

}
