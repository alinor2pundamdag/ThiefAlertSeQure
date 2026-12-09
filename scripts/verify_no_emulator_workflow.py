#!/usr/bin/env python3
"""Fail if GitHub Android emulator execution has been reintroduced.

Physical-device instrumentation sources and dependencies are intentionally retained.
This guard only prohibits GitHub-hosted emulator workflows and emulator runner scripts.
"""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
workflow_dir = ROOT / ".github/workflows"
for workflow in sorted(workflow_dir.glob("*.yml")) + sorted(workflow_dir.glob("*.yaml")):
    source = workflow.read_text(encoding="utf-8")
    for token in (
        "android-emulator-runner",
        "scripts/run_android_emulator_tests.sh",
        "scripts/enroll_emulator_fingerprint.py",
        "scripts/drive_emulator_fingerprint.py",
    ):
        if token in source:
            raise SystemExit(
                f"GitHub Android emulator execution is disabled: {workflow.relative_to(ROOT)} contains {token}"
            )

disabled_paths = (
    ROOT / ".github/workflows/android-emulator.yml",
    ROOT / "scripts/run_android_emulator_tests.sh",
    ROOT / "scripts/enroll_emulator_fingerprint.py",
    ROOT / "scripts/drive_emulator_fingerprint.py",
)
for path in disabled_paths:
    if path.exists():
        raise SystemExit(f"Remove disabled GitHub emulator path: {path.relative_to(ROOT)}")

print("Verified: no GitHub Android emulator workflow or runner is configured. Physical-device tests remain available.")
