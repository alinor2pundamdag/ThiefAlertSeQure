#!/usr/bin/env python3
"""Classify OSV findings by the exact Gradle configurations that resolve each package."""
from __future__ import annotations
import argparse
import json
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

RUNTIME_CONFIGS = {"debugRuntimeClasspath", "releaseRuntimeClasspath"}

def lock_map(path):
    mapping = {}
    for raw in Path(path).read_text(encoding="utf-8").splitlines():
        line = raw.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        coordinate, config_text = line.split("=", 1)
        if coordinate == "empty":
            continue
        mapping[coordinate] = set(filter(None, config_text.split(",")))
    return mapping

def verification_map(path):
    mapping = {}
    root = ET.parse(path).getroot()
    for component in root.findall(".//{*}component"):
        group = component.attrib.get("group")
        name = component.attrib.get("name")
        version = component.attrib.get("version")
        if group and name and version:
            mapping[f"{group}:{name}:{version}"] = {"verification-metadata-only"}
    return mapping

def osv_packages(path):
    data = json.loads(Path(path).read_text(encoding="utf-8"))
    output = []
    for result in data.get("results", []):
        for item in result.get("packages", []):
            package = item.get("package", {})
            name = package.get("name", "")
            version = package.get("version", "")
            coordinate = f"{name}:{version}" if name and version else None
            vulnerabilities = item.get("vulnerabilities", []) or []
            if vulnerabilities:
                output.append({
                    "coordinate": coordinate,
                    "name": name,
                    "version": version,
                    "ecosystem": package.get("ecosystem"),
                    "purl": package.get("purl"),
                    "advisories": sorted({v.get("id", "UNKNOWN") for v in vulnerabilities}),
                    "vulnerability_count": len(vulnerabilities),
                })
    return output

def main():
    p = argparse.ArgumentParser()
    p.add_argument("--lockfile", required=True)
    p.add_argument("--verification-metadata", required=True)
    p.add_argument("--full-report", required=True)
    p.add_argument("--runtime-report", required=True)
    p.add_argument("--full-exit-code", required=True, type=int)
    p.add_argument("--runtime-exit-code", required=True, type=int)
    p.add_argument("--output", required=True)
    args = p.parse_args()

    scopes = lock_map(args.lockfile)
    for coordinate, configs in verification_map(args.verification_metadata).items():
        scopes.setdefault(coordinate, configs)

    full = osv_packages(args.full_report)
    runtime_report = osv_packages(args.runtime_report)
    runtime_findings = []
    build_findings = []
    unmapped = []
    for finding in full:
        coordinate = finding["coordinate"]
        configs = scopes.get(coordinate)
        if configs is None:
            unmapped.append(finding)
        elif RUNTIME_CONFIGS.intersection(configs):
            finding["configurations"] = sorted(configs)
            runtime_findings.append(finding)
        else:
            finding["configurations"] = sorted(configs)
            build_findings.append(finding)

    runtime_unmapped = []
    for finding in runtime_report:
        coordinate = finding["coordinate"]
        configs = scopes.get(coordinate)
        if configs is None or not RUNTIME_CONFIGS.intersection(configs):
            runtime_unmapped.append(finding)

    summary = {
        "schema": "thiefalertsequre-osv-audit-summary-v1",
        "full_scan_exit_code": args.full_exit_code,
        "runtime_scan_exit_code": args.runtime_exit_code,
        "full_scan_vulnerable_package_versions": len(full),
        "full_scan_unique_advisories": len({a for f in full for a in f["advisories"]}),
        "runtime_vulnerable_package_versions": len(runtime_findings),
        "runtime_unique_advisories": len({a for f in runtime_findings for a in f["advisories"]}),
        "build_or_test_only_vulnerable_package_versions": len(build_findings),
        "build_or_test_only_unique_advisories": len({a for f in build_findings for a in f["advisories"]}),
        "unmapped_full_scan_findings": unmapped,
        "runtime_report_findings": runtime_report,
        "runtime_scope_mismatches": runtime_unmapped,
        "runtime_findings": runtime_findings,
        "build_or_test_only_findings": build_findings,
        "runtime_scan_clean": args.runtime_exit_code == 0 and not runtime_report and not runtime_unmapped,
        "full_scan_reviewed_by_scope": not unmapped,
    }
    Path(args.output).write_text(json.dumps(summary, indent=2, sort_keys=True) + "\n", encoding="utf-8")
    print(
        f"OSV scope: {len(runtime_findings)} vulnerable runtime package versions; "
        f"{len(build_findings)} build/test-only package versions; {len(unmapped)} unmapped."
    )
    if args.runtime_exit_code != 0 or runtime_report or runtime_unmapped:
        print("ERROR: app runtime dependency vulnerability scan is not clean.")
        return 1
    if args.full_exit_code not in (0, 1):
        print("ERROR: full dependency scan had a scanner/network/configuration failure.")
        return 1
    if args.full_exit_code == 1 and not full:
        print("ERROR: full dependency scan returned a vulnerability exit code without classified findings.")
        return 1
    if args.full_exit_code == 0 and full:
        print("ERROR: full dependency scan reported findings but returned an inconsistent exit code.")
        return 1
    if unmapped:
        print("ERROR: full scan findings could not be mapped to a Gradle configuration.")
        return 1
    if build_findings:
        print("WARNING: build/test-only dependency advisories require toolchain review; they are not in the app runtime graph.")
    return 0

if __name__ == "__main__":
    try:
        sys.exit(main())
    except Exception as error:
        print(f"ERROR: {type(error).__name__}: {error}", file=sys.stderr)
        sys.exit(1)
