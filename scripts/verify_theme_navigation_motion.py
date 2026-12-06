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
    path = ROOT / "app/src/main/res" / ( "anim/" + name.split("/", 1)[1] + ".xml")
    assert path.is_file(), f"Missing animation resource: {path}"
    root = ET.parse(path).getroot()
    assert root.tag == "set"
    assert root.find("scale") is not None and root.find("alpha") is not None
    assert root.get("{http://schemas.android.com/apk/res/android}duration") is not None

app_source = (ROOT / "app/src/main/java/com/thiefalertsequre/app/ThiefAlertSeQureApplication.kt").read_text()
assert "registerActivityLifecycleCallbacks(this)" in app_source
assert "ThemeRuntime.apply(activity, activity.window.decorView)" in app_source
assert "activity is ThemeActivity" in app_source, "Theme preview must remain isolated until Apply"

theme_store = (ROOT / "app/src/main/java/com/thiefalertsequre/app/ThemeStore.kt").read_text()
assert "fun selected(c:Context)" in theme_store
assert "ThemeStore.selected(a)" in theme_store
print("Verified app-wide theme lifecycle, isolated theme preview, and zoom-in/zoom-out Activity animation contracts.")
