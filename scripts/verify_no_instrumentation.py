#!/usr/bin/env python3
"""Allow only the reviewed Android emulator instrumentation path; reject ad-hoc device wiring."""
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]
APP_GRADLE = ROOT / "app/build.gradle.kts"
EMULATOR_WORKFLOW = ROOT / ".github/workflows/android-emulator.yml"

gradle_files = sorted(
    path
    for pattern in ("*.gradle", "*.gradle.kts", "*.toml")
    for path in ROOT.rglob(pattern)
    if not any(part in {".git", ".gradle", "build"} for part in path.relative_to(ROOT).parts)
)
if not gradle_files:
    raise SystemExit("No Gradle configuration files were found to audit.")

workflows = sorted((ROOT / ".github/workflows").glob("*.yml"))
allowed_gradle_tokens = {"testInstrumentationRunner", "androidTestImplementation"}
forbidden_gradle = (
    "androidTestApi",
    "androidTestUtil",
    "androidTestCompile",
    "connectedCheck",
    "managedDeviceCheck",
    "instrumentationTestBuild",
    "compileDebugAndroidTest",
    "compileReleaseAndroidTest",
    "assembleAndroidTest",
    "assembleDebugAndroidTest",
    "assembleReleaseAndroidTest",
    "connectedAndroidTest",
    "connectedReleaseAndroidTest",
    "signReleaseForTests",
)

for path in gradle_files:
    source = path.read_text(encoding="utf-8")
    for token in forbidden_gradle:
        if token in source:
            raise SystemExit(
                f"Unapproved instrumentation build wiring is forbidden: {path.relative_to(ROOT)}: {token}"
            )
    for token in allowed_gradle_tokens:
        if token in source and path != APP_GRADLE:
            raise SystemExit(
                f"Approved instrumentation token is restricted to app/build.gradle.kts: {path.relative_to(ROOT)}: {token}"
            )

app_source = APP_GRADLE.read_text(encoding="utf-8")
if 'testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"' not in app_source:
    raise SystemExit("The app module must use the approved AndroidJUnitRunner.")
if 'testBuildType = "debug"' not in app_source:
    raise SystemExit("Instrumentation must target the isolated debug application ID, not the production release APK.")
expected_android_test_dependencies = {
    "androidx.test:runner:1.6.2",
    "androidx.test:core:1.6.1",
    "androidx.test.ext:junit:1.2.1",
    "androidx.test.uiautomator:uiautomator:2.3.0",
}
actual_android_test_dependencies = set(
    re.findall(r'androidTestImplementation\("([^"]+)"\)', app_source)
)
if actual_android_test_dependencies != expected_android_test_dependencies:
    raise SystemExit(
        "Android instrumentation dependencies differ from the reviewed allowlist: "
        f"{sorted(actual_android_test_dependencies)}"
    )

obsolete_helpers = (
    ROOT / ".github/scripts/run-android-instrumentation.sh",
    ROOT / ".github/scripts/prepare-adb-readiness-wrapper.sh",
    ROOT / ".github/scripts/verify-in-place-upgrade.sh",
)
for helper in obsolete_helpers:
    if helper.exists():
        raise SystemExit(f"Obsolete instrumentation/emulator helper must be removed: {helper.relative_to(ROOT)}")

for workflow in workflows:
    source = workflow.read_text(encoding="utf-8")
    if workflow == EMULATOR_WORKFLOW:
        if source.count("reactivecircus/android-emulator-runner@a421e43855164a8197daf9d8d40fe71c6996bb0d") != 1:
            raise SystemExit("The emulator workflow must use the reviewed, SHA-pinned Android Emulator Runner.")
        if source.count("connectedDebugAndroidTest") != 0:
            raise SystemExit("The emulator task must remain encapsulated in scripts/run_android_emulator_tests.sh.")
        if "scripts/run_android_emulator_tests.sh" not in source:
            raise SystemExit("The emulator workflow must call the reviewed emulator test script.")
    else:
        for token in ("android-emulator-runner", "connectedDebugAndroidTest", "am instrument"):
            if token in source:
                raise SystemExit(f"Emulator/instrumentation wiring is restricted to android-emulator.yml: {workflow}: {token}")

    forbidden_workflow = (
        "connectedCheck",
        "managedDeviceCheck",
        "am instrument",
        "assembleReleaseAndroidTest",
        "compileDebugAndroidTest",
        "compileReleaseAndroidTest",
        "assembleDebugAndroidTest",
        "connectedAndroidTest",
        "connectedReleaseAndroidTest",
        "run-android-instrumentation.sh",
        "verify-in-place-upgrade.sh",
    )
    for token in forbidden_workflow:
        if token in source:
            raise SystemExit(f"Unapproved instrumentation/emulator workflow wiring is forbidden: {workflow}: {token}")

print(
    "Verified: instrumentation is enabled only for the isolated debug app through the "
    "SHA-pinned Android 16 emulator workflow; all other Gradle/workflow device wiring remains blocked."
)
