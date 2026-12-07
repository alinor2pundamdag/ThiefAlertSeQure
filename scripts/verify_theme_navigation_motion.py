#!/usr/bin/env python3
"""Static contract for app-wide zoom navigation and persisted theme propagation."""
from pathlib import Path
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
manifest = ET.parse(ROOT / "app/src/main/AndroidManifest.xml").getroot()
application = manifest.find("application")
assert application is not None
android_name = "{http://schemas.android.com/apk/res/android}name"
assert application.get(android_name) == ".ThiefAlertSeQureApplication", (
    "Application-wide theme lifecycle callback is not registered"
)

theme_xml = ET.parse(ROOT / "app/src/main/res/values/themes.xml").getroot()
app_theme = next(node for node in theme_xml.findall("style")
                 if node.get("name") == "Theme.ThiefAlertSeQure")
items = {item.get("name"): item.text for item in app_theme.findall("item")}
assert items.get("android:windowAnimationStyle") == "@style/ThiefAlertSeQureActivityAnimation"

animation_style = next(node for node in theme_xml.findall("style")
                       if node.get("name") == "ThiefAlertSeQureActivityAnimation")
animation_items = {item.get("name"): item.text for item in animation_style.findall("item")}
expected = {
    "android:activityOpenEnterAnimation": "@anim/activity_zoom_open_enter",
    "android:activityOpenExitAnimation": "@anim/activity_zoom_open_exit",
    "android:activityCloseEnterAnimation": "@anim/activity_zoom_close_enter",
    "android:activityCloseExitAnimation": "@anim/activity_zoom_close_exit",
}
assert animation_items == expected, f"Activity transition contract mismatch: {animation_items}"

for name in expected.values():
    path = ROOT / "app/src/main/res" / ("anim/" + name.split("/", 1)[1] + ".xml")
    assert path.is_file(), f"Missing animation resource: {path}"
    root = ET.parse(path).getroot()
    assert root.tag == "set"
    assert root.find("scale") is not None and root.find("alpha") is not None
    assert root.get("{http://schemas.android.com/apk/res/android}duration") is not None

app_source = (ROOT / "app/src/main/java/com/thiefalertsequre/app/ThiefAlertSeQureApplication.kt").read_text()
assert "registerActivityLifecycleCallbacks(this)" in app_source
assert "ThemeRuntime.apply(activity, activity.window.decorView)" in app_source
assert "activity is ThemeActivity" in app_source, "Theme preview must remain isolated until Apply"

# Window transitions do not animate page changes implemented by changing child visibility.
# Require the same short zoom motion to be wired into every in-Activity page selector.
motion_source = (ROOT / "app/src/main/java/com/thiefalertsequre/app/NavigationMotion.kt").read_text()
assert "view.scaleX = 0.88f" in motion_source and "view.scaleY = 0.88f" in motion_source
assert "scaleX(1f)" in motion_source and "scaleY(1f)" in motion_source
assert "setDuration(170L)" in motion_source
assert "DecelerateInterpolator" in motion_source
assert motion_source.index("changePage()") < motion_source.index("setDuration(170L)")
assert "withEndAction" not in motion_source, "Navigation must never wait for animation completion before changing page content"
assert "AppearanceStudioStore.reduceMotion" in motion_source

dashboard_navigation = (ROOT / "app/src/main/java/com/thiefalertsequre/app/DashboardNavigation.kt").read_text()
assert "val palette = ThemeStore.get(bar.context)" in dashboard_navigation
assert "overridePendingTransition(R.anim.activity_zoom_open_enter, R.anim.activity_zoom_open_exit)" in dashboard_navigation
assert "activity.finish()" not in dashboard_navigation
assert "palette.primary" in dashboard_navigation and "palette.variant" in dashboard_navigation

main_activity = (ROOT / "app/src/main/java/com/thiefalertsequre/app/MainActivity.kt").read_text()
assert "NavigationMotion.zoom(scroll, applyPage)" in main_activity
assert "animate = true" in main_activity

device_intelligence = (ROOT / "app/src/main/java/com/thiefalertsequre/app/DeviceIntelligenceActivity.kt").read_text()
assert "NavigationMotion.zoom(host)" in device_intelligence
assert "hasCompletedFirstResume" in device_intelligence
assert "if (::root.isInitialized && hasCompletedFirstResume) render()" in device_intelligence
assert "val palette = ThemeStore.get(this)" in device_intelligence

settings_directory = (ROOT / "app/src/main/java/com/thiefalertsequre/app/SettingsDirectoryActivity.kt").read_text()
assert "NavigationMotion.zoom(grid)" in settings_directory
assert "private val palette: ThemePalette get() = ThemeStore.get(this)" in settings_directory

theme_store = (ROOT / "app/src/main/java/com/thiefalertsequre/app/ThemeStore.kt").read_text()
theme_activity = (ROOT / "app/src/main/java/com/thiefalertsequre/app/ThemeActivity.kt").read_text()
assert "fun selected(c:Context)" in theme_store
assert "APPEARANCE_FIXED" in theme_store and "APPEARANCE_SYSTEM" in theme_store
assert "KEY_APPEARANCE_MODE" in theme_store and "Configuration.UI_MODE_NIGHT_MASK" in theme_store
assert "System Auto" in theme_activity and "ThemeStore.save(this@ThemeActivity, previewId, appearanceMode)" in theme_activity
assert 'if((appearanceModeOverride?:appearanceMode(c))!=APPEARANCE_SYSTEM) return base' in theme_store, (
    "A manually selected theme must remain unchanged when Android dark/light mode changes"
)
assert 'putString(KEY,id).putString(KEY_APPEARANCE_MODE,appearanceMode)' in theme_store, (
    "Theme identity and appearance mode must be persisted together"
)
assert "System Auto" in theme_activity and "APPEARANCE_SYSTEM" in theme_activity
assert "val appliedPalette=v.getTag(R.id.theme_palette_applied) as? ThemePalette" in theme_store
print("Verified app-wide theme lifecycle, isolated theme preview, and zoom-in/zoom-out Activity animation contracts.")
