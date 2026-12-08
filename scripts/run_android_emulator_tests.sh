#!/usr/bin/env bash
set -Eeuo pipefail

APP_ID="com.thiefalertsequre.app.v114test"
DIAGNOSTICS="build/emulator-diagnostics"
mkdir -p "$DIAGNOSTICS"

DRIVER_PID=""
finish() {
  status=$?
  if [[ -n "$DRIVER_PID" ]]; then
    kill "$DRIVER_PID" 2>/dev/null || true
    wait "$DRIVER_PID" 2>/dev/null || true
  fi
  adb logcat -d -v threadtime > "$DIAGNOSTICS/logcat.txt" 2>&1 || true
  adb shell dumpsys biometric > "$DIAGNOSTICS/dumpsys-biometric.txt" 2>&1 || true
  adb shell dumpsys fingerprint > "$DIAGNOSTICS/dumpsys-fingerprint.txt" 2>&1 || true
  adb shell getprop > "$DIAGNOSTICS/emulator-properties.txt" 2>&1 || true
  adb shell screencap -p /sdcard/taq-emulator-final.png >/dev/null 2>&1 || true
  adb pull /sdcard/taq-emulator-final.png "$DIAGNOSTICS/emulator-final.png" >/dev/null 2>&1 || true
  exit "$status"
}
trap finish EXIT

adb wait-for-device
adb shell 'while [ "$(getprop sys.boot_completed)" != "1" ]; do sleep 1; done'
adb shell settings put system screen_off_timeout 1800000
adb shell settings put global window_animation_scale 0
adb shell settings put global transition_animation_scale 0
adb shell settings put global animator_duration_scale 0
adb logcat -c

# The emulator is disposable. Configure a synthetic device PIN, then enroll
# fingerprint 1 through Android's own biometric enrollment UI.
python3 scripts/enroll_emulator_fingerprint.py

# The host-side console driver coordinates failed and successful scans with
# BiometricPromptIntegrationTest through private app-data marker files.
python3 scripts/drive_emulator_fingerprint.py &
DRIVER_PID=$!

./gradlew :app:connectedDebugAndroidTest --no-daemon --stacktrace --console=plain

wait "$DRIVER_PID"
DRIVER_PID=""
echo "Android emulator instrumentation and virtual fingerprint tests completed."
