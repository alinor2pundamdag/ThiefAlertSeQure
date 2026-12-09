#!/usr/bin/env python3
"""Enforce the project decision to use no Android emulator or instrumentation workflow."""
from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parents[1]
gradle_files = sorted(
    path
    for pattern in ("*.gradle", "*.gradle.kts", "*.toml")
    for path in ROOT.rglob(pattern)
    if not any(part in {".git", ".gradle", "build"} for part in path.relative_to(ROOT).parts)
)
if not gradle_files:
    raise SystemExit("No Gradle configuration files were found to audit.")

for path in gradle_files:
    source = path.read_text(encoding="utf-8")
    for token in ("testInstrumentationRunner", "androidTestImplementation", "androidTestApi",
                  "androidTestUtil", "connectedCheck", "managedDeviceCheck",
                  "connectedAndroidTest", "connectedDebugAndroidTest", "compileDebugAndroidTest"):
        if token in source:
            raise SystemExit(f"Android instrumentation/emulator wiring is disabled: {path.relative_to(ROOT)}: {token}")

workflow_dir = ROOT / ".github/workflows"
for workflow in sorted(workflow_dir.glob("*.yml")) + sorted(workflow_dir.glob("*.yaml")):
    source = workflow.read_text(encoding="utf-8")
    for token in ("android-emulator-runner", "connectedDebugAndroidTest", "am instrument",
                  "scripts/run_android_emulator_tests.sh"):
        if token in source:
            raise SystemExit(f"Android emulator workflow is disabled: {workflow.relative_to(ROOT)}: {token}")

emulator_paths = (
    ROOT / ".github/workflows/android-emulator.yml",
    ROOT / "scripts/run_android_emulator_tests.sh",
    ROOT / "scripts/enroll_emulator_fingerprint.py",
    ROOT / "scripts/drive_emulator_fingerprint.py",
    ROOT / "app/src/androidTest",
)
for path in emulator_paths:
    if path.exists():
        raise SystemExit(f"Remove disabled emulator test path: {path.relative_to(ROOT)}")

print(f"Verified: no Android emulator or instrumentation wiring in {len(gradle_files)} Gradle files or GitHub workflows.")
