#!/usr/bin/env python3
"""Enroll fingerprint 1 in a fresh Android Emulator using the system enrollment UI."""
from __future__ import annotations

import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET


PIN = "2468"
BOUNDS = re.compile(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]")


def run(*args: str, check: bool = True) -> str:
    result = subprocess.run(args, check=check, text=True, capture_output=True)
    return result.stdout.strip()


def dump_ui() -> tuple[str, ET.Element | None]:
    run("adb", "shell", "uiautomator", "dump", "--compressed", "/sdcard/taq-enrollment.xml", check=False)
    raw = run("adb", "shell", "cat", "/sdcard/taq-enrollment.xml", check=False)
    try:
        root = ET.fromstring(raw)
    except ET.ParseError:
        return raw, None
    return " ".join(
        value
        for node in root.iter()
        for value in (node.attrib.get("text", ""), node.attrib.get("content-desc", ""))
        if value
    ), root


def tap_node(root: ET.Element, patterns: tuple[str, ...]) -> bool:
    # Accessibility trees contain parent nodes whose aggregated text includes
    # child button labels. Never tap the first substring match: that can hit
    # the center of the whole screen instead of the actual consent button.
    candidates: list[tuple[int, int, int, int, int]] = []
    for node in root.iter():
        label = " ".join((node.attrib.get("text", ""), node.attrib.get("content-desc", ""))).strip().lower()
        if not label:
            continue
        matched = next((i for i, pattern in enumerate(patterns) if label == pattern), None)
        if matched is None:
            matched = next((i + len(patterns) for i, pattern in enumerate(patterns) if pattern in label), None)
        if matched is None:
            continue
        bounds = BOUNDS.fullmatch(node.attrib.get("bounds", ""))
        if not bounds:
            continue
        left, top, right, bottom = map(int, bounds.groups())
        area = max(0, right - left) * max(0, bottom - top)
        clickable = node.attrib.get("clickable", "false").lower() == "true"
        # Prefer exact, clickable, smallest matching nodes (the real button).
        candidates.append((matched, 0 if clickable else 1, area, left, top))
        if matched == 0 and clickable:
            candidates[-1] += (right, bottom)
    if not candidates:
        return False
    exact_rank, clickable_rank, _, left, top, *rest = min(candidates)
    if rest:
        right, bottom = rest
    else:
        # Recover bounds for the chosen candidate without relying on tree order.
        chosen = None
        for node in root.iter():
            label = " ".join((node.attrib.get("text", ""), node.attrib.get("content-desc", ""))).strip().lower()
            bounds = BOUNDS.fullmatch(node.attrib.get("bounds", ""))
            if not bounds or not label:
                continue
            l, t, r, b = map(int, bounds.groups())
            area = max(0, r - l) * max(0, b - t)
            matched = next((i for i, pattern in enumerate(patterns) if label == pattern), None)
            if matched is None:
                matched = next((i + len(patterns) for i, pattern in enumerate(patterns) if pattern in label), None)
            if (matched, 0 if node.attrib.get("clickable", "false").lower() == "true" else 1, area, l, t) == (exact_rank, clickable_rank, _, left, top):
                chosen = (r, b)
                break
        if chosen is None:
            return False
        right, bottom = chosen
    run("adb", "shell", "input", "tap", str((left + right) // 2), str((top + bottom) // 2))
    return True


def main() -> None:
    run("adb", "wait-for-device")
    run("adb", "shell", "input", "keyevent", "KEYCODE_WAKEUP", check=False)
    run("adb", "shell", "locksettings", "set-pin", PIN)
    run(
        "adb", "shell", "am", "start", "-a", "android.settings.BIOMETRIC_ENROLL",
        "--ei", "android.provider.extra.BIOMETRIC_AUTHENTICATORS_ALLOWED", "15",
        check=False
    )
    time.sleep(2)

    # The system wizard varies slightly by Android image. Drive its visible
    # controls by text/bounds instead of assuming fixed screen coordinates.
    last_pin_entry = 0.0
    last_touch = 0.0
    deadline = time.monotonic() + 150
    while time.monotonic() < deadline:
        combined, root = dump_ui()
        text = combined.lower()

        if "fingerprint added" in text or "fingerprint is added" in text:
            if root is not None:
                tap_node(root, ("done",))
            print("Virtual fingerprint 1 enrollment UI completed.")
            return

        if "touch the sensor" in text or "touch sensor" in text:
            if time.monotonic() - last_touch >= 0.8:
                run("adb", "emu", "finger", "touch", "1")
                time.sleep(0.25)
                run("adb", "emu", "finger", "remove", check=False)
                last_touch = time.monotonic()
            time.sleep(0.4)
            continue

        if "confirm your pin" in text or "enter your pin" in text or "confirm screen lock" in text:
            if time.monotonic() - last_pin_entry >= 2.0:
                run("adb", "shell", "input", "text", PIN)
                run("adb", "shell", "input", "keyevent", "KEYCODE_ENTER")
                last_pin_entry = time.monotonic()
            time.sleep(0.5)
            continue

        if root is not None and tap_node(root, ("more", "i agree", "agree", "next", "continue", "use pin", "use pattern", "use password", "confirm")):
            time.sleep(0.8)
            continue

        # Some emulator images route the enrollment action to Security settings.
        if "security" in text and "fingerprint" in text and root is not None:
            if tap_node(root, ("fingerprint", "fingerprint unlock")):
                time.sleep(0.8)
                continue

        time.sleep(0.6)

    # Save the final UI for diagnosis; the CI job uploads this directory.
    subprocess.run(["adb", "shell", "screencap", "-p", "/sdcard/taq-enrollment-failed.png"], check=False)
    subprocess.run(["adb", "pull", "/sdcard/taq-enrollment-failed.png", "build/emulator-diagnostics/fingerprint-enrollment-failed.png"], check=False)
    print("Fingerprint enrollment did not reach the system confirmation screen within 150 seconds.", file=sys.stderr)
    print(combined[-2000:], file=sys.stderr)
    raise SystemExit(1)


if __name__ == "__main__":
    main()
