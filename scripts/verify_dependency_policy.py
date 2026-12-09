#!/usr/bin/env python3
"""Static Gradle dependency and repository policy checks.

This verifies pinned direct declarations and wrapper integrity metadata. It does
not replace resolved transitive dependency/SBOM/CVE analysis.
"""
from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
ROOT_BUILD = ROOT / "build.gradle.kts"
SETTINGS = ROOT / "settings.gradle.kts"
APP_BUILD = ROOT / "app/build.gradle.kts"
WRAPPER = ROOT / "gradle/wrapper/gradle-wrapper.properties"

errors: list[str] = []


def read(path: Path) -> str:
    if not path.is_file():
        errors.append(f"Required Gradle configuration is missing: {path.relative_to(ROOT)}")
        return ""
    return path.read_text(encoding="utf-8")


root_build = read(ROOT_BUILD)
settings = read(SETTINGS)
app_build = read(APP_BUILD)
wrapper = read(WRAPPER)

for plugin in ("com.android.application", "org.jetbrains.kotlin.android"):
    pattern = rf'id\("{re.escape(plugin)}"\) version "[0-9]+\.[0-9]+\.[0-9]+" apply false'
    if not re.search(pattern, root_build):
        errors.append(f"Plugin {plugin} must have an exact pinned version in build.gradle.kts")

dependency_pattern = re.compile(
    r'\b(?:implementation|api|compileOnly|runtimeOnly|testImplementation|androidTestImplementation|'
    r'debugImplementation|releaseImplementation)\("([^"]+)"\)'
)
direct_dependencies = dependency_pattern.findall(app_build)
if not direct_dependencies:
    errors.append("No direct Gradle dependencies were found in app/build.gradle.kts")

for coordinate in direct_dependencies:
    parts = coordinate.split(":")
    if len(parts) != 3 or not all(parts):
        errors.append(f"Dependency must use an explicit group:artifact:version coordinate: {coordinate}")
        continue
    version = parts[2]
    if any(token in version.lower() for token in ("+", "latest.", "[", "]", "(", ")", ",")):
        errors.append(f"Dynamic or ranged dependency version is forbidden: {coordinate}")

for path, source in (
    ("build.gradle.kts", root_build),
    ("settings.gradle.kts", settings),
    ("app/build.gradle.kts", app_build),
):
    for forbidden in ("mavenLocal()", "jcenter()"):
        if forbidden in source:
            errors.append(f"{path} contains forbidden repository {forbidden}")
    if re.search(r'url\s*=\s*uri\("http://', source):
        errors.append(f"{path} contains a cleartext Maven repository URL")

if "RepositoriesMode.FAIL_ON_PROJECT_REPOS" not in settings:
    errors.append("settings.gradle.kts must enforce FAIL_ON_PROJECT_REPOS")
if "google()" not in settings or "mavenCentral()" not in settings:
    errors.append("Plugin and dependency repositories must use Google Maven and Maven Central")

if not re.search(r"distributionUrl=https\\?://services\.gradle\.org/distributions/gradle-[0-9.]+-bin\.zip", wrapper):
    errors.append("Gradle wrapper must use the official HTTPS Gradle binary distribution URL")
if not re.search(r"^distributionSha256Sum=[0-9a-f]{64}$", wrapper, re.M):
    errors.append("Gradle wrapper must pin a 64-character distribution SHA-256")
if "validateDistributionUrl=true" not in wrapper:
    errors.append("Gradle wrapper URL validation must remain enabled")

if errors:
    print("\n".join("ERROR: " + error for error in errors))
    sys.exit(1)

print(
    f"Verified {len(direct_dependencies)} exact direct dependency coordinates, "
    "pinned Android/Kotlin plugins, approved repositories, and Gradle wrapper SHA-256."
)
