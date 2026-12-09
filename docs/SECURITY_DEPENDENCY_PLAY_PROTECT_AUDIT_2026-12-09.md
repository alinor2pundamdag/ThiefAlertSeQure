# ThiefAlertSeQure Solo — Security, Dependency & Play Protect Audit

**Snapshot:** 2026-12-09  
**Scope:** static source/configuration review of the current PR branch. This is an internal engineering record; no Play Store submission is required.

## Executive status

| Area | Result | Remaining evidence |
|---|---|---|
| Manifest/component exposure | Source-reviewed | Merged manifest from a successful debug/release build |
| Authentication and local encryption | Source-reviewed | Runtime and physical-device validation |
| Updater and installer | Source-reviewed | Extract and verify the signer of the actual APK binary |
| Direct dependency inventory | Identified | Resolve full debug/release dependency graphs |
| Transitive CVE/SBOM scan | **NOT VERIFIED** | No current-head Gradle graph, SBOM, or OSV scan |
| Play Protect root cause | **NOT VERIFIED** | Exact warning text + exact APK hash/signer required |
| Current-head build/tests/lint/CodeQL | **NOT VERIFIED** | No current-head Actions run available from the connected GitHub integration |
| Android/OEM compatibility | **NOT VERIFIED** | Owner physical-device campaign still required; GitHub emulator is disabled |
| Release readiness | **BLOCKED** | No current-head APK verification or owner acceptance; no merge/release authorized |

## Manifest and component security

Reviewed `app/src/main/AndroidManifest.xml` and `app/src/main/res/xml/device_admin.xml`:

- `android:allowBackup="false"` and `android:usesCleartextTraffic="false"`.
- No background-location, Bluetooth Scan, overlay, accessibility-service, broad storage, SMS/contacts, microphone, or `QUERY_ALL_PACKAGES` declaration.
- Camera and coarse/fine location are optional; location is intended for a one-shot owner-requested evidence snapshot.
- Bluetooth Connect is declared; Bluetooth Scan is not requested.
- `REQUEST_INSTALL_PACKAGES`, optional battery-optimization exemption, exact alarms, full-screen intent, foreground-service, and wake-lock permissions are tied to updater/alarm functions.
- MainActivity is the only ordinary exported Activity. The Quick Settings tile and Device Admin receiver are exported only with their platform binding permissions. Other app components and FileProvider are non-exported; FileProvider grants URIs explicitly.
- Device Admin requests only `force-lock` and `watch-login`; no wipe, password reset, or device-owner policy is declared.

**Not yet verified:** merged manifest output from a successful build.

## WebView and local alarm presentation

Reviewed `FsaaAlarmActivity.kt` and `assets/fsaa_alarm_dashboard.html`:

- JavaScript, DOM storage, content access, and network loads are disabled.
- File access is enabled only to load the bundled local HTML from `file:///android_asset/`; cross-file and universal file-URL access are disabled.
- The WebView client blocks page navigation; no JavaScript bridge is registered.
- The bundled HTML contains no script tags or external network resources. Its only `http://` text is the standard SVG namespace identifier.
- The FSAA page is local presentation content, not a remote dashboard or web-hosted command surface.

## Authentication and evidence

Reviewed `OwnerAuthenticationCrypto.kt`, `OwnerAuthenticationProof.kt`, `CameraEvidenceCapture.kt`, `CameraEvidenceVault.kt`, `LocalEvidenceVault.kt`, `LocalPreferenceCipher.kt`, and `TrustedBluetoothRegistry.kt`:

- Biometric proof uses AndroidX BiometricPrompt with an Android Keystore HMAC operation. Device-credential proof comes from Android Keyguard/credential result callbacks.
- Proof is ephemeral, boot/elapsed-time bound, and expires after 30 seconds.
- The app does not read or store PINs, passwords, patterns, biometric templates, or fingerprint images.
- Device Admin `watch-login` can report failed device-credential/password attempts. Android does not expose a public callback for failed fingerprint/face attempts on the system lock screen. The app can observe failures from its own BiometricPrompt; universal system-lockscreen biometric-failure detection must not be claimed.
- A successful native `KeyguardManager.requestDismissKeyguard` callback is now accepted as one fresh, boot-bound owner-authentication proof. This prevents a second in-app BiometricPrompt/device-credential prompt after the system lock screen has already authenticated the owner. Swipe-only Keyguard without a configured secure credential is rejected.
- Camera capture runs only from a visible/resumed Activity, not a background camera service.
- Camera photos and local metadata use Android Keystore-backed AES-GCM; authentication proof uses a separate HMAC key.
- Failed-auth evidence is now retained in a short-lived queue until an encrypted photo is committed. A temporary camera/lifecycle failure is logged and may be retried while the queue is within its TTL. FSAA checks the queue while its Activity is visible over Keyguard.
- The bounded async evidence metadata queue no longer silently discards rejected writes; failures are counted for the current process and logged locally. The counter is diagnostic, not a durable forensic record.

**Not yet verified:** Keystore behavior, camera sensor privacy, image capture timing, low-memory devices, retention, and OEM-specific camera behavior on physical devices.

## Updater and installer

Reviewed `AppUpdatePolicy.kt`, `AppUpdateManager.kt`, `SettingsActivity.kt`, and `scripts/verify_release_identity.py`:

- HTTPS-only updater URL validation, GitHub host allowlist, standard HTTPS port, no embedded credentials.
- Candidate APK is checked against SHA-256, package ID, newer version code, and a pinned single-signer digest.
- Gradle, updater, and release-workflow package/signer identity constants are checked for parity.
- Installation uses Android's package installer and a non-exported FileProvider URI; owner confirmation is still required. No silent install path exists.
- Release signing material is referenced through GitHub Actions secrets; secret values are not hardcoded in the inspected source.
- Release builds enable minification/resource shrinking; debug builds use a separate `.v114test` application ID suffix.

**Not verified:** the pinned signer digest has not been independently compared with the certificate extracted from the actual v1.1.3 APK binary in this session.

## Play Protect assessment

The app cannot query or override Google Play Protect's private verdict. My Permissions therefore reports Play Protect as **NOT VERIFIABLE** and directs the owner to Google Play Store → profile → Play Protect → Scan.

Sensitive capabilities that need clear disclosure and least-privilege review:

- Device Admin (`force-lock`, `watch-login`).
- `REQUEST_INSTALL_PACKAGES` for owner-initiated GitHub APK updates.
- Optional `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`.
- `SCHEDULE_EXACT_ALARM` and `USE_FULL_SCREEN_INTENT`.
- Optional Camera/location and Bluetooth Connect.
- Foreground-service media playback and special-use monitoring.

These permissions being present does not prove malware and does not guarantee Play Protect will never warn. Sideload reputation and app behavior can both affect warnings. The exact warning text, install source, package ID, signer, and APK hash are required to distinguish a harmful-app detection from an unverified/sideload warning.

**No bypass remediation:** do not disable Play Protect, suppress scans, evade installer warnings, hide permissions, or use an alternate installer to evade checks. Fix actual code/signing issues, keep permissions minimal and disclosed, verify the signed APK, and use Google's supported review/false-positive route if evidence shows a false positive. No Play Store publication is required by this audit.

## Dependency and build-tool inventory

Versions read from root Gradle files, wrapper properties, and `app/build.gradle.kts`:

| Component | Current | Official stable / relevant migration baseline (2026-12-09) | Note |
|---|---:|---:|---|
| Android Gradle Plugin | 8.10.1 | 9.4 latest line; 8.11.1 baseline for Material 1.14.0 | AGP 9.x is a separate toolchain migration; Material 1.14.0 itself documents AGP 8.11.1 / Gradle 8.13. |
| Gradle wrapper | 8.11.1 | 9.6.0 for AGP 9.4; 8.13 for AGP 8.11 | Do not jump toolchains blindly. Distribution SHA-256 is pinned; `validateDistributionUrl=true`. |
| Kotlin plugin | 2.2.21 | Not upgraded | Build verification required before migration. |
| compileSdk / targetSdk / minSdk | 36 / 36 / 26 | — | Android 8.0+ minimum; runtime compatibility still needs physical tests. |
| `androidx.core:core-ktx` | 1.15.0 | 1.19.1 | Update candidate after dependency resolution. |
| `androidx.activity:activity-ktx` | 1.10.0 | 1.13.0 | Re-test Activity Result/lifecycle. |
| `androidx.fragment:fragment-ktx` | 1.8.5 | 1.9.1 | Re-test FragmentActivity/Activity Result. |
| `androidx.biometric:biometric` | 1.1.0 | 1.4.0 | High-priority update candidate; release notes include an API<28 R8 callback fix for SDK 37 builds. |
| `androidx.lifecycle:lifecycle-runtime-ktx` | 2.8.7 | 2.11.1 | Re-test Activity/camera lifecycle. |
| `androidx.documentfile:documentfile` | 1.0.1 | 1.1.0 | Re-test SAF evidence import/export. |
| `com.google.android.material:material` | 1.12.0 | 1.14.0 | Update build toolchain first (AGP 8.11.1 / Gradle 8.13). |
| `junit:junit` | 4.13.2 | 4.13.2 | Current. |
| AndroidX Test runner/core/ext-junit | 1.6.2 / 1.6.1 / 1.2.1 | Not fully re-resolved | Used by the read-only physical smoke suite; no UIAutomator dependency is needed. |

### Dependency audit gaps

- No Gradle dependency lockfile or `gradle/verification-metadata.xml`.
- Android CI and release preflight now statically enforce exact plugin/direct dependency versions, the Gradle wrapper SHA-256 and URL validation, approved repositories, and rejection of dynamic versions, `mavenLocal()`, `jcenter()`, and cleartext Maven URLs. This does not resolve or scan transitive dependencies.
- Android CI now resolves and uploads `debugRuntimeClasspath` and `releaseRuntimeClasspath` reports. No current-head workflow has produced those artifacts yet, so the resolved graph is still **NOT VERIFIED**.
- No SBOM or OSV/CVE scan of the resolved transitive graph.
- Android CI and release preflight now include a high-confidence hardcoded-secret pattern scan over tracked text files. This is not a scan of Git history or a replacement for provider-side secret scanning, and no current-head run has executed it yet.
- Dependabot is configured for weekly Gradle and GitHub Actions updates.
- CodeQL is configured for Java/Kotlin and GitHub Actions with the security-extended query suite; it is not a dependency CVE scanner.
- The inspected manifest and updater path use GitHub HTTPS for owner-initiated release checks/downloads. A repository-wide network-call inventory remains open; no global no-network/telemetry claim is made.

### Official release-note references

- [AndroidX Core](https://developer.android.com/jetpack/androidx/releases/core)
- [AndroidX Activity](https://developer.android.com/jetpack/androidx/releases/activity)
- [AndroidX Fragment](https://developer.android.com/jetpack/androidx/releases/fragment)
- [AndroidX Biometric](https://developer.android.com/jetpack/androidx/releases/biometric)
- [AndroidX Lifecycle](https://developer.android.com/jetpack/androidx/releases/lifecycle)
- [AndroidX DocumentFile](https://developer.android.com/jetpack/androidx/releases/documentfile)
- [Material Components for Android releases](https://github.com/material-components/material-components-android/releases)
- [Android Gradle Plugin release notes](https://developer.android.com/build/releases/gradle-plugin)

**Decision:** do not bump dependencies blindly without a successful build/regression run. First update the wrapper/toolchain to the minimum required by selected stable libraries, then update AndroidX in a dedicated commit and run JVM tests, lint, debug/release assembly, dependency resolution, and physical auth/camera regressions. Old does not automatically mean vulnerable; this is update debt, not a confirmed CVE finding.

## Changes in this PR audit pass

- Removed the unintended post-lock delay. The only countdown remains the existing 10-second ProtectionEngine grace period; the optional device lock and all enabled outputs synchronize immediately when the alarm state latches.
- Accepted successful native Keyguard dismissal as the single owner-authentication completion event, preventing duplicate authentication after a successful device unlock.
- Added a single owner-controlled primary alarm sound ON/OFF switch. It gates primary audio; secondary alert, FSAA, CFA flash, and haptics remain independent. Volume enforcement/restoration follows the effective audio toggles.
- Added an active-alarm partial wake lock only while at least one owner-enabled output is active.
- Made full-screen access readiness conditional on owner-enabled FSAA and cancel stale FSAA notification/activity when FSAA is turned OFF.
- Added Settings → My Permissions, live status refresh, exact settings destinations, a sequential first-run wizard, optional camera/Bluetooth steps only when those features are enabled, and NOT VERIFIABLE statuses for Play Protect/OEM controls.
- Retained failed-auth evidence until encrypted photo save succeeds; FSAA checks pending evidence while visible over Keyguard.
- Made async evidence metadata queue failures observable.
- Removed the GitHub Android emulator workflow and emulator-specific runner scripts. Added a read-only physical-device smoke suite that explicitly skips emulator fingerprints and never changes owner settings, permissions, volume, or services. CI and release preflight do not invoke instrumentation/emulator tasks.

## Acceptance gates still open

1. Run JVM tests, lint, debug/release assembly, release identity, navigation/manifest/security contract checks on the latest PR head.
2. Generate resolved Gradle dependency graphs and run a dependency vulnerability/SBOM scan; add lock/verification metadata after validating the graph.
3. Verify actual APK certificate, package ID, version code/name, SHA-256, merged manifest, and APK contents.
4. Obtain exact Play Protect warning text/screenshot and correlate it with the APK hash/signer.
5. Owner physical-device test: Android credential/biometric paths, failed-auth camera evidence, FSAA HTML/max brightness, immediate audio/flash/haptics, lock behavior, permission revocation, reboot, and representative OEM families.
6. Owner acceptance before any merge, tag, or production release.

**No Android 16 emulator is part of this plan. No current-head build, binary signature verification, physical-device test, or release is claimed complete.**
