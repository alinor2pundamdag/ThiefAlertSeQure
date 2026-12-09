#!/usr/bin/env python3
"""Ensure release preflight matches CI safety gates without invoking Android emulators."""
from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parents[1]
android = (ROOT / ".github/workflows/android.yml").read_text(encoding="utf-8")
release = (ROOT / ".github/workflows/release.yml").read_text(encoding="utf-8")

required = [
    "verify_no_emulator_workflow.py",
    "verify_no_hardcoded_secrets.py",
    "verify_dependency_policy.py",
    "audit_dependency_licenses.py",
    "summarize_osv_dependency_audit.py",
    "verify_ranging_privacy.py",
    "verify_evidence_privacy.py",
    "verify_local_history_storage.py",
    "verify_local_history_auth.py",
    "verify_intro_lifecycle.py",
    "verify_batch3_contracts.py",
    "verify_batch2_contracts.py",
    "verify_bypass_charging_contract.py",
    "verify_navigation.py",
    "verify_preferences.py",
    "verify_manifest_contract.py",
    "verify_state_ownership.py",
    "verify_release_identity.py",
    "verify_legal_policy_contract.py",
    "verify_packaged_legal_assets.py",
]
missing_android = [script for script in required if f"scripts/{script}" not in android]
missing_release = [script for script in required if f"scripts/{script}" not in release]
forbidden_instrumentation_tasks = (
    "compileDebugAndroidTest",
    "compileReleaseAndroidTest",
    "assembleAndroidTest",
    "connectedAndroidTest",
    "connectedDebugAndroidTest",
    "connectedReleaseAndroidTest",
    "connectedCheck",
    "managedDeviceCheck",
    "managedDeviceGroupCheck",
    "instrumentationTestBuild",
    "android-emulator-runner",
)
checks = {
    "Android CI locks resolved transitive dependencies and runs OSV/SBOM": (
        "--write-locks" in android and "--write-verification-metadata sha256" in android and "osv-scanner" in android
        and "debugUnitTestRuntimeClasspath" in android and "debugAndroidTestRuntimeClasspath" in android
        and "osv-runtime-vulnerabilities.json" in android and "osv-all-configurations.json" in android
        and "runtime-dependency-sbom.cdx.json" in android and "dependency-licenses.json" in android
        and "--verification-metadata gradle/verification-metadata.xml" in android
        and ":app:assembleDebug :app:assembleRelease" in android
    ),
    "release preflight locks resolved transitive dependencies and runs OSV/SBOM": (
        "--write-locks" in release and "--write-verification-metadata sha256" in release and "osv-scanner" in release
        and "debugUnitTestRuntimeClasspath" in release and "debugAndroidTestRuntimeClasspath" in release
        and "osv-runtime-vulnerabilities.json" in release and "osv-all-configurations.json" in release
        and "runtime-dependency-sbom.cdx.json" in release and "dependency-licenses.json" in release
        and "--verification-metadata gradle/verification-metadata.xml" in release
        and ":app:assembleDebug :app:assembleRelease" in release
    ),
    "Android CI does not invoke emulator or instrumentation tasks": not any(
        task in android for task in forbidden_instrumentation_tasks
    ),
    "release preflight does not invoke emulator or instrumentation tasks": not any(
        task in release for task in forbidden_instrumentation_tasks
    ),
    "Android CI invokes the no-emulator guard": "scripts/verify_no_emulator_workflow.py" in android,
    "release preflight invokes the no-emulator guard": "scripts/verify_no_emulator_workflow.py" in release,
    "Android CI runs every required non-physical safety contract": not missing_android,
    "signed-release preflight runs every required non-physical safety contract": not missing_release,
}
for name, passed in checks.items():
    print(("PASS" if passed else "FAIL") + ": " + name)
if missing_android:
    print("Missing from Android CI: " + ", ".join(missing_android))
if missing_release:
    print("Missing from signed-release preflight: " + ", ".join(missing_release))
if not all(checks.values()):
    sys.exit("Release preflight parity contract failed.")
print(f"Verified {len(required)} shared safety and integration checks; neither workflow invokes an emulator or instrumentation task. Physical-device instrumentation support remains in Gradle.")
