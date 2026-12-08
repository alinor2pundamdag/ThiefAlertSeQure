#!/usr/bin/env python3
"""Drive the CI emulator's enrolled and unrecognized fingerprint scans for instrumentation tests."""
from __future__ import annotations

import subprocess
import sys
import time


APP_ID = "com.thiefalertsequre.app.v114test"
TIMEOUT_SECONDS = 600


def adb(*args: str, check: bool = True) -> subprocess.CompletedProcess[str]:
    return subprocess.run(["adb", *args], check=check, text=True, capture_output=True)


def marker_exists(name: str) -> bool:
    result = adb("shell", "run-as", APP_ID, "test", "-f", f"files/{name}", check=False)
    return result.returncode == 0


def wait_for_marker(name: str, deadline: float) -> None:
    while time.monotonic() < deadline:
        if marker_exists(name):
            return
        time.sleep(0.25)
    raise TimeoutError(f"Instrumentation did not publish marker {name!r} before timeout")


def create_marker(name: str) -> None:
    adb("shell", "run-as", APP_ID, "touch", f"files/{name}")


def main() -> None:
    deadline = time.monotonic() + TIMEOUT_SECONDS
    wait_for_marker("biometric-prompt-ready", deadline)
    # Finger 2 is deliberately not enrolled; the app must remain locked and
    # surface BiometricPrompt's onAuthenticationFailed callback.
    wrong_scan = adb("emu", "finger", "touch", "2", check=False)
    print("Unrecognized fingerprint injection:", (wrong_scan.stdout + wrong_scan.stderr).strip())
    adb("emu", "finger", "remove", check=False)
    create_marker("biometric-failed-touch-sent")

    wait_for_marker("biometric-success-touch-requested", deadline)
    # Finger 1 was enrolled through Android's system enrollment wizard.
    adb("emu", "finger", "touch", "1")
    adb("emu", "finger", "remove", check=False)
    print("Injected unknown fingerprint 2, then enrolled fingerprint 1.")


if __name__ == "__main__":
    try:
        main()
    except Exception as error:
        print(f"Fingerprint driver failed: {error}", file=sys.stderr)
        raise
