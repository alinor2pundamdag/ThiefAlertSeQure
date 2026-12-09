#!/usr/bin/env python3
"""Build a POM-declared license inventory and a runtime-only Gradle lockfile."""
from __future__ import annotations
import argparse
import concurrent.futures
import csv
import json
import sys
import time
import urllib.error
import urllib.request
import xml.etree.ElementTree as ET
from pathlib import Path

REPOSITORIES = (
    "https://dl.google.com/dl/android/maven2",
    "https://repo.maven.apache.org/maven2",
    "https://plugins.gradle.org/m2",
)
RUNTIME_CONFIGS = {"debugRuntimeClasspath", "releaseRuntimeClasspath"}

def parse_lockfile(path: Path):
    records = []
    for raw in path.read_text(encoding="utf-8").splitlines():
        line = raw.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        coordinate, config_text = line.split("=", 1)
        if coordinate == "empty":
            continue
        parts = coordinate.split(":")
        if len(parts) != 3 or not all(parts):
            raise ValueError(f"Unsupported Gradle lock coordinate: {coordinate}")
        records.append({
            "coordinate": coordinate,
            "group": parts[0],
            "artifact": parts[1],
            "version": parts[2],
            "configurations": sorted(set(filter(None, config_text.split(",")))),
        })
    if not records:
        raise ValueError(f"No dependency coordinates found in {path}")
    return records

def merge_verification_metadata(records, metadata_path):
    by_coordinate = {record["coordinate"]: record for record in records}
    root = ET.parse(metadata_path).getroot()
    for component in root.findall(".//{*}component"):
        group = (component.attrib.get("group") or "").strip()
        artifact = (component.attrib.get("name") or "").strip()
        version = (component.attrib.get("version") or "").strip()
        if not group or not artifact or not version:
            continue
        coordinate = f"{group}:{artifact}:{version}"
        if coordinate not in by_coordinate:
            record = {
                "coordinate": coordinate,
                "group": group,
                "artifact": artifact,
                "version": version,
                "configurations": ["verification-metadata-only"],
            }
            records.append(record)
            by_coordinate[coordinate] = record
    return records

def fetch_pom_document(group, artifact, version):
    group_path = group.replace(".", "/")
    relative = f"{group_path}/{artifact}/{version}/{artifact}-{version}.pom"
    bases = list(REPOSITORIES)
    if group.startswith(("org.jetbrains", "org.jetbrains.kotlin")):
        bases = [REPOSITORIES[1], REPOSITORIES[2], REPOSITORIES[0]]
    errors = []
    for base in bases:
        url = f"{base}/{relative}"
        for attempt in range(2):
            try:
                request = urllib.request.Request(
                    url, headers={"User-Agent": "ThiefAlertSeQure-Dependency-License-Audit/1.0"}
                )
                with urllib.request.urlopen(request, timeout=15) as response:
                    xml_bytes = response.read(2_000_000)
                return ET.fromstring(xml_bytes), url, errors
            except urllib.error.HTTPError as error:
                errors.append(f"{url}: HTTP {error.code}")
                if error.code not in (429, 500, 502, 503, 504):
                    break
            except (urllib.error.URLError, TimeoutError, ET.ParseError, OSError) as error:
                errors.append(f"{url}: {type(error).__name__}: {error}")
            if attempt == 0:
                time.sleep(0.2)
    return None, None, errors

def declared_licenses(root):
    licenses = []
    for node in root.findall("./{*}licenses/{*}license"):
        name = (node.findtext("{*}name") or "").strip()
        license_url = (node.findtext("{*}url") or "").strip()
        distribution = (node.findtext("{*}distribution") or "").strip()
        if name or license_url:
            licenses.append({
                "name": name or None,
                "url": license_url or None,
                "distribution": distribution or None,
            })
    return licenses

def fetch_pom(record):
    root, url, errors = fetch_pom_document(record["group"], record["artifact"], record["version"])
    if root is None:
        return {
            **record,
            "pom_url": None,
            "license_status": "POM_NOT_FOUND_OR_UNREADABLE",
            "licenses": [],
            "lookup_errors": errors,
        }
    licenses = declared_licenses(root)
    license_source = "artifact POM"
    status = "LICENSES_DECLARED" if licenses else "LICENSES_NOT_DECLARED"
    if not licenses:
        parent = root.find("./{*}parent")
        if parent is not None:
            parent_group = (parent.findtext("{*}groupId") or "").strip()
            parent_artifact = (parent.findtext("{*}artifactId") or "").strip()
            parent_version = (parent.findtext("{*}version") or "").strip()
            if parent_group and parent_artifact and parent_version:
                parent_root, parent_url, parent_errors = fetch_pom_document(
                    parent_group, parent_artifact, parent_version
                )
                errors.extend(parent_errors)
                if parent_root is not None:
                    licenses = declared_licenses(parent_root)
                    if licenses:
                        license_source = "inherited from parent POM"
                        status = "LICENSES_INHERITED_FROM_PARENT_POM"
    return {
        **record,
        "pom_url": url,
        "license_status": status,
        "license_source": license_source if licenses else None,
        "licenses": licenses,
        "lookup_errors": errors if errors else None,
    }

def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--lockfile", required=True)
    parser.add_argument("--verification-metadata", required=True)
    parser.add_argument("--json-out", required=True)
    parser.add_argument("--csv-out", required=True)
    parser.add_argument("--runtime-lockfile", required=True)
    args = parser.parse_args()

    lock_path = Path(args.lockfile)
    lock_records = parse_lockfile(lock_path)
    records = merge_verification_metadata(
        lock_records.copy(), Path(args.verification_metadata)
    )
    runtime = [r for r in lock_records if RUNTIME_CONFIGS.intersection(r["configurations"])]
    if not runtime:
        raise SystemExit("No debug/release runtime dependencies found in Gradle lockfile")

    runtime_lock = Path(args.runtime_lockfile)
    runtime_lock.parent.mkdir(parents=True, exist_ok=True)
    runtime_lock.write_text(
        "# Filtered from Gradle's resolved lockfile; only app debug/release runtime configurations.\n"
        + "".join(
            r["coordinate"] + "=" + ",".join(sorted(RUNTIME_CONFIGS.intersection(r["configurations"]))) + "\n"
            for r in runtime
        ),
        encoding="utf-8",
    )

    results = []
    with concurrent.futures.ThreadPoolExecutor(max_workers=12) as pool:
        futures = [pool.submit(fetch_pom, record) for record in records]
        for future in concurrent.futures.as_completed(futures):
            results.append(future.result())
    results.sort(key=lambda item: item["coordinate"])

    runtime_coordinates = {r["coordinate"] for r in runtime}
    runtime_missing = [
        item["coordinate"] for item in results
        if item["coordinate"] in runtime_coordinates and item["license_status"] not in ("LICENSES_DECLARED", "LICENSES_INHERITED_FROM_PARENT_POM")
    ]
    summary = {
        "schema": "thiefalertsequre-dependency-license-audit-v1",
        "total_dependency_coordinates": len(records),
        "gradle_lockfile_coordinates": len(lock_records),
        "verification_metadata_only_coordinates": len(records) - len(lock_records),
        "runtime_locked_coordinates": len(runtime),
        "runtime_configurations": sorted(RUNTIME_CONFIGS),
        "license_metadata_available": sum(
            item["license_status"] in ("LICENSES_DECLARED", "LICENSES_INHERITED_FROM_PARENT_POM")
            for item in results
        ),
        "license_metadata_missing_or_unreadable": sum(
            item["license_status"] not in ("LICENSES_DECLARED", "LICENSES_INHERITED_FROM_PARENT_POM")
            for item in results
        ),
        "runtime_license_metadata_missing": runtime_missing,
        "runtime_license_metadata_complete": not runtime_missing,
        "dependencies": results,
    }
    json_path = Path(args.json_out)
    csv_path = Path(args.csv_out)
    json_path.parent.mkdir(parents=True, exist_ok=True)
    json_path.write_text(json.dumps(summary, indent=2, sort_keys=True) + "\n", encoding="utf-8")
    with csv_path.open("w", newline="", encoding="utf-8") as handle:
        writer = csv.writer(handle)
        writer.writerow(["coordinate", "runtime", "configurations", "license_status", "license_source", "license_names", "license_urls", "pom_url"])
        for item in results:
            writer.writerow([
                item["coordinate"],
                str(item["coordinate"] in runtime_coordinates).lower(),
                ";".join(item["configurations"]),
                item["license_status"],
                item.get("license_source") or "",
                ";".join(x["name"] or "" for x in item["licenses"]),
                ";".join(x["url"] or "" for x in item["licenses"]),
                item["pom_url"] or "",
            ])
    print(
        f"Audited {len(results)} locked Maven coordinates; {len(runtime)} are app debug/release runtime dependencies; "
        f"{len(runtime_missing)} runtime POMs lack declared license metadata."
    )
    if runtime_missing:
        print("Runtime license metadata requires manual review: " + ", ".join(runtime_missing))
        return 2
    return 0

if __name__ == "__main__":
    try:
        sys.exit(main())
    except Exception as error:
        print(f"ERROR: {type(error).__name__}: {error}", file=sys.stderr)
        sys.exit(1)
