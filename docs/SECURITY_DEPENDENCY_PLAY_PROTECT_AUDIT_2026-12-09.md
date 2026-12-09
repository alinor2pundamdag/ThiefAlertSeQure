# ThiefAlertSeQure Solo — Security, Dependency & Play Protect Audit

**Snapshot:** 2026-12-09  
**Scope:** static source/configuration review of the current PR branch. This is an internal engineering record; no Play Store submission is required.

## Executive status

| Area | Result | Remaining evidence |
|---|---|---|
| Manifest/component exposure | Source-reviewed | Merged manifest from a successful debug/release build |
| Authentication and local encryption | Source-reviewed | Runtime and physical-device validation |
| Updater and installer | Source-reviewed | Extract and verify the signer of the actual APK binary |
| Direct dependency inventory | **GENERATED + REVIEWED** | Commit the CI-generated lock and verification metadata files; rerun CI after commit |
| Transitive CVE/SBOM scan | **CURRENT-HEAD SCAN COMPLETE** | 0 runtime advisories; 53 advisories across 38 build/test/metadata-only package versions; commit reviewed lock/verification files |
| Play Protect root cause | **NOT VERIFIED** | Exact warning text + exact APK hash/signer required |
| Current-head build/tests/lint/CodeQL | **PASSED** | Android build/tests/lint and CodeQL succeeded on commit `fa253c3`; rerun after audit-file/lockfile commits |
| Android/OEM compatibility | Source matrix + unit tests updated | Owner physical-device campaign still required; GitHub emulator is disabled |
| Release readiness | **BLOCKED** | CI verified minified unsigned release build and separate debug-test APK signer; permanent production signing and owner physical-device acceptance remain open |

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
- A successful native `KeyguardManager.requestDismissKeyguard` callback is accepted as a fresh, boot-bound owner-authentication proof. A second path now accepts only an observed locked-to-unlocked Keyguard transition while a secure device credential is configured; this covers owners who unlock directly through Android system UI instead of the FSAA gesture callback. Both paths disarm through the same coordinator, avoiding a second app prompt. Swipe-only Keyguard without a secure credential is rejected.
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

**Current-head CI evidence:** the minified release APK passed ZIP/manifest integrity and package/version checks (`com.thiefalertsequre.app`, versionCode `6`, versionName `1.1.4_Developer_Alinor`). It is unsigned because permanent owner signing credentials are not configured. The separately uploaded debug-test APK (`com.thiefalertsequre.app.v114test`, `1.1.4-test`) passed APK Signature Scheme v2 verification against the cached CI debug keystore. This does not verify the permanent production signer or replace verification of the actual production APK binary.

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
| Kotlin plugin | 2.4.20 | Current value read from root `build.gradle.kts`; no Kotlin plugin migration performed in this pass. | Build verification required before any migration. |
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

- Gradle dependency locking is enabled for app configurations. The current-head CI artifact contains generated `app/gradle.lockfile` (62,840 bytes) and `gradle/verification-metadata.xml` (192,026 bytes); both copies match the uploaded CI outputs by SHA-256. They have been reviewed for generation and are not yet committed to the PR branch.
- Android CI and release preflight now statically enforce exact plugin/direct dependency versions, the Gradle wrapper SHA-256 and URL validation, approved repositories, and rejection of dynamic versions, `mavenLocal()`, `jcenter()`, and cleartext Maven URLs. This does not resolve or scan transitive dependencies.
- Android CI ran OSV-Scanner v2.7.1 using a checksum-pinned Linux binary (`fb7dab19a8bd9bbe5c3189f09d4b7ee1820c9553a23bac202648a56efd2f6ee8`), and generated JSON vulnerability reports plus CycloneDX 1.6 SBOMs. Current-head result: **0 runtime vulnerable package versions / 0 runtime advisories**. The full scan reports **38 vulnerable package versions / 53 unique advisories**, all scoped to build/test-only or verification-metadata-only configurations; the scanner's full-scan exit code is 1 because those non-runtime findings remain. No runtime-scope mismatch or unmapped full-scan finding was reported.
- The current-head license inventory contains 419 records: 345 declared, 61 inherited from parent POMs, and 13 without declared license metadata. All 13 missing-license records are non-runtime (verification-metadata-only or Android test-platform metadata). This is a metadata gap to track, not evidence of runtime license violation. The dependency SBOM and complete advisory records remain available in the CI artifact.
- Android CI's high-confidence hardcoded-secret pattern scan over tracked text files passed on the current head. This is not a scan of Git history or a replacement for provider-side secret scanning.
- Dependabot is configured for weekly Gradle and GitHub Actions updates.
- CodeQL is configured for Java/Kotlin and GitHub Actions with the security-extended query suite; it is not a dependency CVE scanner.
- A targeted source/API inventory across all 101 Kotlin app source files found `HttpURLConnection` only in `AppUpdateManager.kt`; the updater uses HTTPS, GitHub host allowlisting, hash verification, and signer pinning. The only WebView is the bundled FSAA page with JavaScript and network loads disabled. The scan found no app `AccessibilityService`, overlay, SMS, microphone recording, broad package-query, dynamic class-loader, or ad/analytics SDK usage. This is a source-pattern inventory, not proof that every transitive dependency is harmless.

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

## Targeted source-security review

- `LocalPreferenceCipher` and `CameraEvidenceVault` use Android Keystore AES-GCM with random IVs and purpose-bound authenticated data; evidence files remain in app-private storage and have bounded retention/count/size.
- `ConfigurationBackup` uses PBKDF2-HMAC-SHA256 with a random salt and bounded iteration range, then AES-GCM; backup passwords are not persisted.
- `OwnerAuthenticationCrypto` uses an Android Keystore HMAC key gated by per-use strong biometric authentication. Keyguard and device-credential proofs are ephemeral and boot/elapsed-time bound.
- `AppUpdateManager` is the only HTTP client pattern found in the 101 Kotlin source files. It rejects non-HTTPS, non-GitHub hosts, non-standard ports, credentials, untrusted redirects, wrong package IDs, non-newer versions, hash mismatch, and signer mismatch; Android Package Installer still requires owner confirmation.
- `RootCapabilityInspector` is the only `ProcessBuilder`/`su` call found. It runs fixed read-only diagnostic commands with bounded execution/output only after explicit root authorization; the privileged diagnostics method now independently rejects calls without a verified root-authorization result. This is a sensitive feature and a possible scanner heuristic, not evidence of malicious behavior.
- All reviewed `PendingIntent` creation sites use `FLAG_IMMUTABLE`; no mutable PendingIntent requirement was found.
- Device Admin is limited to `force-lock` and `watch-login`. Optional Device Owner mode is a separate, externally provisioned capability with persisted rollback and readback verification. It can restrict factory reset, adding users, and USB file transfer while active; it does not erase data or reset credentials. Owner recovery remains required.
- Logs reviewed in the targeted scan record event names/status and exception classes/messages; no credential, biometric template, photo, location, or secret values are intentionally logged.
- The custom secret scan examines tracked text files in CI. It does not scan Git history, binary artifacts, or provider-side secret exposure.

## Changes in this PR audit pass

- Removed the unintended post-lock delay. The only countdown remains the existing 10-second ProtectionEngine grace period; the optional device lock and all enabled outputs synchronize immediately when the alarm state latches.
- Accepted both successful app-requested Keyguard dismissal and an observed secure locked-to-unlocked system Keyguard transition as native owner-authentication proofs, preventing a duplicate app prompt after system authentication.
- Added a single owner-controlled primary alarm sound ON/OFF switch. It gates primary audio; secondary alert, FSAA, CFA flash, and haptics remain independent. Volume enforcement/restoration follows the effective audio toggles.
- Added an active-alarm partial wake lock only while at least one owner-enabled output is active.
- Made full-screen access readiness conditional on owner-enabled FSAA and cancel stale FSAA notification/activity when FSAA is turned OFF.
- Centralized runtime permission and special-access requests in Settings → My Permissions. Protect, Settings, Setup Status, Bluetooth, camera/location feature screens, and the updater now route there instead of duplicating permission dialogs or system-access destinations. My Permissions groups items by alarm/notification, authentication, evidence/connectivity, background/install, and platform limitations.
- Retained failed-auth evidence until encrypted photo save succeeds; FSAA checks pending evidence while visible over Keyguard.
- Made async evidence metadata queue failures observable.
- Removed the GitHub Android emulator workflow and emulator-specific runner scripts. Added a read-only physical-device smoke suite that explicitly skips emulator fingerprints and never changes owner settings, permissions, volume, or services. CI and release preflight do not invoke instrumentation/emulator tasks.

## Acceptance gates still open

1. **CI verification — PASSED** on commit `fa253c3ba4903029744784651fd5a764e6a5123d`: JVM tests, lint, debug/release assembly, minified release package/version metadata, debug-test APK package/version/signer verification, navigation/manifest/security contracts, and CodeQL.
2. **Commit generated dependency controls:** add the reviewed `app/gradle.lockfile` and `gradle/verification-metadata.xml` from the current-head CI artifact, then rerun CI. The generated dependency scan and SBOM have been reviewed; 0 runtime CVEs were reported, with 38 build/test/metadata-only vulnerable package versions across 53 advisories retained for scoped review.
3. **Permanent production signing:** owner signing credentials are not configured in CI. The minified production-release APK is therefore unsigned; only the separate debug-test APK signer was verified. Configure the owner's permanent release signing through GitHub Actions secrets when authorized, then verify the signed production APK certificate, package ID, version, SHA-256, merged manifest, and contents.
4. **Play Protect:** owner supplies the exact warning text/screenshot and the corresponding APK hash/signer so the warning can be assessed. Play Protect verdict itself cannot be queried by the app.
5. **Owner physical-device acceptance:** app-requested and externally observed Android Keyguard unlock, biometric/device-credential paths, failed-auth camera evidence, FSAA HTML/max brightness, immediate audio/flash/haptics, lock behavior, permission revocation, reboot, and representative OEM families. No GitHub emulator is used.
6. Owner acceptance before any merge, tag, or production release.

**No Android 16 emulator is part of this plan. Current-head CI and CodeQL passed. The minified production-release build was verified but remains unsigned; only the separate debug-test APK signer was verified. Physical-device testing and owner acceptance remain open. No merge or production release is authorized.**


## FSAA permission and HONOR wake-screen follow-up — 2026-12-10

- The owner confirmed that Android **Full-screen intent access is ON** on the physical HONOR phone. This confirms the user-facing toggle only; runtime FSI dispatch and the FSAA Activity launch still require device-side acceptance.
- Added `android:turnScreenOn="true"` beside `android:showWhenLocked="true"` for `.FsaaAlarmActivity`. The Activity continues to call `setTurnScreenOn(true)` and `setShowWhenLocked(true)` at runtime.
- Permission Center reads the actual DND policy-access state through `NotificationManager.isNotificationPolicyAccessGranted` and enabled notification-listener packages through `NotificationManagerCompat.getEnabledListenerPackages`. Both are explicitly marked NOT REQUIRED/unused. No DND policy permission, NotificationListenerService, or AccessibilityService was added.
- Added a separate HONOR/OEM wake-screen row. HONOR's support guidance describes **Settings → Notifications & status bar → Wake screen** (also searchable as “Notifications turn on screen”) as a system notification-wake setting. This is not the Android Full-screen intent special access grant, and no public API is available to reliably read the OEM toggle; Permission Center therefore reports it as NOT VERIFIABLE and instructs manual inspection. See [HONOR support: Notifications or notification content does not display on the lock screen](https://www.honor.com/uk/support/content/en-us00445086/) and [HONOR user guide: Notifications Turn on Screen](https://iknow-dl.service.hihonor.com/ctkbfm/servlet/download/downloadServlet/H4sIAAAAAAAAAE1RwW7bMAz9lUCnDbASSZYsqafZWdUVQZqhS4HdAsmiU22OE8hyi7Xov08psmI3PpKPfI98RdMIcfvnBOgKUVQgf3weLrDMsAs93NnDGX7b3G3uZz-lnz1kyuxmCh7wp7Xdh3bzY6bnZEdoAUMhbj7PT767kL_b9JjJxLcgiCJYa1dhzjuHHdEd7nhXUiFES0DvxnSMsFvY0-nMXGxXzWI99SnUKdn28QBDWjDCBCYas_L_UHJqles0boHn6cx32LmSY9o6AkxSZis3_9XHrMmFl1ufBa3qLzDgaaRCqVISkkttBJvCcdiGs18qJWO6JJRpxgo0hv1g0xTPl1CivGaKU2VMTXl9bagmvKZUUm5kUxn1VZimKZeKVzr3VUYqQ8iyIc1y2XCh865nmyCubfxtertHV8PU9wWCGI9xPX7gg21r7yOM47_Mk-2Df_j4WIoTvFu6fGxVo7e_epM6mtIBAAA%3D.pdf#page=114).
- FSAA notification preflight records the actual `canUseFullScreenIntent()` result, alarm channel importance, and eligibility. The Activity records receipt/rejection plus alarm, FSAA, and Keyguard state. The alarm transition is not marked `ONLY_ALERT_ONCE`, so SystemUI can evaluate the Full-screen Intent attached at alarm activation; the notification remains one stable foreground notification ID.
- Android CI passed on pre-follow-up commit `a4462d2a533dadbca3a16b5304d7ed430ad41892`: JVM unit tests, debug/release assembly, debug/release lint, minified release package checks, debug-test APK v2 signer verification, dependency scan, and CodeQL. A further workflow change now asserts that both merged and packaged manifests actually contain the FSAA Activity's `showWhenLocked` and `turnScreenOn` attributes and Full-screen Intent permission, while rejecting unrelated DND access/notification-listener service declarations. CI must pass again on the latest head before this assertion is considered verified.
- Latest dependency evidence from that passing CI run: **0 vulnerable runtime package versions / 0 runtime advisories**; **38 vulnerable build/test/metadata-only package versions across 53 advisories** remain scoped outside the app runtime. The full scan exit code remains 1 for those non-runtime findings. No runtime scope mismatch or unmapped finding was reported.
- The debug-test APK from the passing application-source commit is `com.thiefalertsequre.app.v114test`, versionCode 6, versionName `1.1.4-test`, SHA-256 `5fcc3a3790479395499da003bee8d4f95272219a75207a1c0efc1e50b46b06fc`; it is signed by the cached CI debug key, not the permanent production signer. It can coexist with the production package but is test-only.
- **Still owner-dependent:** manually enable HONOR's Wake screen setting if present; physical lock-screen FSAA test and inspection of local FSAA diagnostic events; exact Play Protect warning evidence; permanent production signing secrets. No emulator, merge, or production release was used.
