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

if 'id("org.jetbrains.kotlin.android") version "2.4.20" apply false' not in root_build:
    errors.append("Kotlin Gradle Plugin 2.4.20 is required to avoid the audited unsafe build-cache deserialization advisory")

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

if not re.search(r"dependencyLocking\s*\{[^}]*lockAllConfigurations\(\)", app_build, re.S):
    errors.append("app/build.gradle.kts must lock resolved direct and transitive dependency configurations")
for workflow_name in (".github/workflows/android.yml", ".github/workflows/release.yml"):
    workflow = read(ROOT / workflow_name)
    if (
        "--write-locks" not in workflow
        or "app/gradle.lockfile" not in workflow
        or "--write-verification-metadata sha256" not in workflow
        or "debugUnitTestRuntimeClasspath" not in workflow
        or "debugAndroidTestRuntimeClasspath" not in workflow
        or "gradle/verification-metadata.xml" not in workflow
    ):
        errors.append(f"{workflow_name} must generate and preserve resolved Gradle locks and artifact verification metadata")
    if ("osv-scanner" not in workflow or "fb7dab19a8bd9bbe5c3189f09d4b7ee1820c9553a23bac202648a56efd2f6ee8" not in workflow
            or "osv-runtime-vulnerabilities.json" not in workflow
            or "osv-all-configurations.json" not in workflow
            or "runtime-dependency-sbom.cdx.json" not in workflow
            or "audit_dependency_licenses.py" not in workflow
            or "summarize_osv_dependency_audit.py" not in workflow
            or "--verification-metadata gradle/verification-metadata.xml" not in workflow
            or ":app:assembleDebug :app:assembleRelease" not in workflow):
        errors.append(f"{workflow_name} must install the pinned, checksum-verified OSV-Scanner binary")
    if (
        "osv-all-configurations.json" not in workflow
        or "osv-runtime-vulnerabilities.json" not in workflow
        or "cyclonedx-1-6" not in workflow
        or "dependency-licenses.json" not in workflow
        or "dependency-licenses.csv" not in workflow
        or "runtime/gradle.lockfile" not in workflow
        or "osv-dependency-summary.json" not in workflow
    ):
        errors.append(f"{workflow_name} must emit full/runtime vulnerability reports, CycloneDX SBOMs, and POM license inventories")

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
    "Gradle dependency locking, OSV vulnerability/SBOM workflow, approved repositories, and wrapper SHA-256."
)
