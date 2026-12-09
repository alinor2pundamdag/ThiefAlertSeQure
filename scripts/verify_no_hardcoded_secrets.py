#!/usr/bin/env python3
"""High-confidence secret-pattern scan for tracked text files.

This is a guardrail, not a substitute for provider-side secret scanning or
review of repository history. Findings report paths and pattern classes only;
matched values are never printed.
"""
from __future__ import annotations

import re
import subprocess
import sys
from pathlib import Path

PATTERNS = (
    ("private-key-block", re.compile(r"-----BEGIN (?:RSA |EC |OPENSSH |DSA |PGP )?PRIVATE KEY(?: BLOCK)?-----")),
    ("github-token", re.compile(r"\b(?:gh[pousr]_[A-Za-z0-9_]{36,}|github_pat_[A-Za-z0-9_]{20,})\b")),
    ("openai-or-service-secret", re.compile(r"\bsk-[A-Za-z0-9]{20,}\b")),
    ("google-api-key", re.compile(r"\bAIza[0-9A-Za-z_-]{35}\b")),
    ("aws-access-key-id", re.compile(r"\bAKIA[0-9A-Z]{16}\b")),
    ("slack-token", re.compile(r"\bxox[baprs]-[A-Za-z0-9-]{10,}\b")),
    ("credential-assignment", re.compile(
        r"""(?i)(?:api[_-]?key|access[_-]?token|client[_-]?secret|private[_-]?key|password)\s*[:=]\s*["']([A-Za-z0-9+/=_-]{20,})["']"""
    )),
)

TEXT_SUFFIXES = {
    ".kt", ".java", ".xml", ".gradle", ".kts", ".properties", ".yml",
    ".yaml", ".json", ".py", ".sh", ".html", ".md", ".pro", ".toml",
    ".txt", ".cfg", ".ini", ".env", ".pem", ".key", ".secret",
}
MAX_FILE_BYTES = 2 * 1024 * 1024


def tracked_paths() -> list[Path]:
    result = subprocess.run(
        ["git", "ls-files", "-z"],
        check=True,
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
    )
    return [
        Path(item.decode("utf-8", errors="replace"))
        for item in result.stdout.split(b"\0")
        if item
    ]


def main() -> int:
    findings: list[tuple[str, str]] = []
    for path in tracked_paths():
        if path.suffix.lower() not in TEXT_SUFFIXES or not path.is_file():
            continue
        try:
            if path.stat().st_size > MAX_FILE_BYTES:
                continue
            raw = path.read_bytes()
            if b"\0" in raw:
                continue
            source = raw.decode("utf-8", errors="replace")
        except OSError:
            continue

        for label, pattern in PATTERNS:
            if pattern.search(source):
                findings.append((path.as_posix(), label))

    if findings:
        for path, label in sorted(set(findings)):
            print(f"Potential hardcoded secret pattern: {label} in {path}")
        print(f"Found {len(set(findings))} potential secret-pattern location(s); values were not printed.")
        return 1

    print("No high-confidence hardcoded secret patterns detected in tracked text files.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
