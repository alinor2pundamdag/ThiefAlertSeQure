> Current FIXALL candidate: v`1.1.4` / versionCode `6`, package `com.thiefalertsequre.app`; side-by-side debug test variant is `com.thiefalertsequre.app.v114test`. Production identity and signing configuration are protected invariants. No production release is authorized by this verification work.
> Contract: [Universal Maximum Protection Specification](UNIVERSAL_MAXIMUM_PROTECTION_SPEC.md).
> Status labels: **Implemented** means source code exists; **Unit-covered** means a named local test exists; **CI-verified** means the exact baseline commit passed the named GitHub Actions job; **Device-unverified** means no independently verified physical-device evidence is recorded. These labels are deliberately not interchangeable.

## 1. Verification snapshot

| Area | Current evidence | Status / limitation |
|---|---|---|
| Branch / identity | Working branch `dev/fixall-data-integrity`, based on Phase One verified baseline `72cfad5e3f7e539a385cc09d6dd820d0de80dffa`; production branch `main` remains untouched; package `com.thiefalertsequre.app`; minSdk 26, compile/target SDK 36; Java/Kotlin 17; versionCode 6 / versionName 1.1.4 | Phase Two candidate remains unmerged and unreleased |
| Phase One baseline build and static checks | Workflow run [#1270](https://github.com/alinor2pundamdag/ThiefAlertSeQure/actions/runs/43734061025), exact Phase One baseline; build, unit tests, navigation verification, lint, asset/config checks, APK assembly and package/version/signer validation | PASS on that exact Phase One source head |
| Phase Two exact-head CI | Last inspectable target-branch Android workflow [#44655654144](https://github.com/alinor2pundamdag/ThiefAlertSeQure/actions/runs/44655654144) checked out `752e3e972ed3706beb2278609e03522ab996888a`: build, JVM unit, navigation, lint, asset/config, APK/package/version/signer checks and artifact upload passed; API 36 failed because the hosted runner lacked hardware acceleration and TCG opt-in; API 37 failed after PackageManager service loss during install and post-grant package verification. CodeQL [#44655654167](https://github.com/alinor2pundamdag/ThiefAlertSeQure/actions/runs/44655654167) passed Java/Kotlin and Actions analysis on that older commit. Later branch commits add explicit TCG opt-in, bounded PackageManager setup retry, and fake-ADB/fake-Gradle tests for transient recovery, three-attempt exhaustion, and fail-fast Gradle failure | Current exact-head CI is not verified; do not infer PASS from the older run |
| Instrumentation API 26 / 28 | 25 tests per API; zero failures and errors; one documented biometric-enrollment skip per API | PASS on Phase One baseline run #1270; not rerun on the Phase Two candidate head |
| Instrumentation API 30 | 25 tests; zero failures and errors; one documented biometric-enrollment skip | PASS on Phase One baseline run #1270; not rerun on the Phase Two candidate head |
| Instrumentation API 32 / 34 / 35 / 36 | 25 tests per API; zero failures and errors; one documented biometric-enrollment skip per API | PASS on Phase One baseline run #1270; not rerun on the Phase Two candidate head |
| Instrumentation API 36 / 37 (Phase Two) | Earlier run [#44655654144](https://github.com/alinor2pundamdag/ThiefAlertSeQure/actions/runs/44655654144) on `752e3e972ed3706beb2278609e03522ab996888a`: both instrumentation jobs failed before app assertions because of hosted-emulator acceleration/PackageManager instability. Current branch adds TCG opt-in and a bounded install/grant/package-verification retry with local fake-ADB coverage | Exact-head API 36 and API 37 instrumentation remains pending; require both jobs green on the final branch head |
| Architecture / event ownership | Source-backed map covers charger, countdown/alarm, authentication, Bluetooth, boot, settings, theme, history and updater paths | Documented and source-checked for Phase 1; hardware/OEM behavior remains device-dependent |
| Physical-device acceptance | HONOR 200 Pro testing for changed v1.1.4 behavior | Reserved for Phase 12; not a Phase 1 blocker and not inferred from emulator results |
| Release boundary | No merge, tag, production APK publication or official release in this work | Not authorized |

## 2. Core protection requirements

| ID | Requirement / acceptance condition | Primary owner(s) | Existing test / evidence | Baseline status |
|---|---|---|---|---|
| CORE-01 | A single authoritative state machine: DISARMED, ARMED, COUNTDOWN, ALARM_TRIGGERED | `ProtectionState.kt`, `ProtectionEngine.kt` | `ProtectionEngineTest` | Unit-covered |
| CORE-02 | Confirmed plug arms; unplug only starts countdown from ARMED | `PowerTransitionCoordinator.kt`, `ProtectionEngine.kt` | `unplugStartsTenSecondCountdown`; coordinator tests | Unit-covered; physical event ordering device-dependent |
| CORE-03 | No countdown from an arbitrary disconnected/unknown snapshot or first-run/reboot baseline. A missed same-boot disconnect may be recovered only when a durable connected baseline, enabled monitor, ARMED protection, no pending candidate, and confirmed live disconnection all agree; the fresh grace starts at recovery detection | `PowerTransitionCoordinator.kt`, `PowerTransitionRecoveryPolicy.kt`, `ExternalPowerState.kt` | `PowerTransitionRecoveryPolicyTest`, `PowerTransitionReceiverRuntimeInstrumentationTest` | Unit and emulator instrumentation coverage; OS/OEM service restart timing remains device acceptance |
| CORE-04 | Debounce charger state; reject stale or superseded connect/disconnect candidates; stop sampling as soon as three consecutive live-state reads confirm the event; a newer unplug supersedes an older still-persisted countdown | `PowerTransitionCoordinator.kt`, `PowerTransitionSamplingPolicy.kt`, `PowerTransitionReceiver.kt` | `PowerTransitionSamplingPolicyTest`, `PowerTransitionRecoveryPolicyTest`, generation-token and same-boot recovery instrumentation | Unit and emulator integration coverage; live OS event ordering remains device-dependent |
| CORE-05 | For a delivered runtime power broadcast, anchor grace to captured event receipt before debounce. If the process missed the broadcast and a sticky service restart later reconciles a same-boot connected baseline with live disconnection, anchor a fresh grace to recovery detection because the original event time is unknowable | `PowerTransitionReceiver.kt`, `PowerTransitionCoordinator.kt`, `PowerTransitionRecoveryPolicy.kt` | `PowerTransitionSamplingPolicyTest`, `PowerTransitionReceiverRuntimeInstrumentationTest` | Emulator instrumentation coverage; exact physical broadcast/restart latency remains device acceptance |
| CORE-06 | Reconnect before expiry cancels countdown and arms | `ProtectionEngine.kt`, coordinator, deadline receiver | `reconnectBeforeDeadlineRearms`, `reconnectAtDeadlineCancelsAlarmEvenIfDeadlineHasElapsed` | Unit-covered |
| CORE-07 | Unknown power state never expires countdown; retry without false alarm; failed expiry-state commits back off and retry; retain whichever exact/inexact callback Android accepts | `ProtectionEngine.kt`, `AlarmDeadlineReceiver.kt`, `ProtectionMonitorService.kt`, `AlarmScheduler.kt` | `unknownChargerStateNeverTriggersCountdown`, `ProtectionStoreUpdateResultTest`, `AlarmSchedulerInstrumentationTest`, `AlarmCallbackPolicyTest` | Unknown-state policy and durable retry mechanisms are covered; exact-head CI is tracked by the newest branch run |
| CORE-08 | Monotonic elapsed-time deadline and boot identity; never compare old-boot monotonic time | `ProtectionClock.kt`, `ProtectionState.kt`, engine/store | wall-clock, boot identity and reboot tests | Unit-covered |
| CORE-09 | Reboot invalidates the old charger baseline even when BOOT_COUNT is unavailable; unknown initial power sample waits on a dedicated marker; first confirmed disconnected sample starts a fresh grace period | `BootReceiver.kt`, `PowerTransitionCoordinator.kt`, engine, state decoder | Unit tests plus owner-reported reboot recovery PASS | Source/unit-covered; target-device reboot recovery reported PASS |
| CORE-10 | ARMED + unplugged boot snapshot must not invent a physical transition | `BootReceiver.kt`, engine | `rebootWhileArmedAndUnpluggedDoesNotInventTransition` | Unit-covered |
| CORE-11 | ALARM_TRIGGERED is latched; reconnect, reboot, or service recovery cannot clear it | engine, coordinator, boot receiver | reconnect/reboot latch tests | Unit-covered |
| CORE-12 | Only successful app-launched Android device-credential confirmation or BIOMETRIC_STRONG authentication clears the latched alarm | `MainActivity.kt`, `OwnerAuthenticationCoordinator.kt`, `ProtectionEngine.kt` | state transition tests plus owner-reported authentication protection PASS | State transition unit-covered; target-device authentication reported PASS |
| CORE-13 | Stale AlarmManager callbacks cannot affect a newer countdown | `ProtectionEngine.kt`, deadline receiver, scheduler | `staleDeadlineCallbackCannotMatchNewCountdown` | Unit-covered |
| CORE-14 | Persistence write failures do not report an uncommitted state as saved | `ProtectionStore.kt` | `ProtectionStoreUpdateResultTest.failedPreferenceCommitDoesNotReportOrExposeAnUnpersistedTransition` | Android instrumentation failure-injection coverage is implemented; exact-head Phase Two CI result is pending |
| CORE-15 | Corrupt or partially written state fails safely and is recoverable | `ProtectionState.fromPersisted`, `ProtectionStore.kt`, boot recovery | `ProtectionStoreUpdateResultTest.corruptProtectionStateIsPreservedAndOrdinaryUpdatesCannotDisarmIt`, `corruptAuthenticationThrottleIsPreservedWithoutOverwritingItsSource`, `SafePreferencesTest` | Android SharedPreferences corruption and wrong-type retention are covered by instrumentation; exact-head Phase Two CI result is pending |
| CORE-16 | Persisted disconnect candidates recover idempotently after monitor/process interruption; stale or duplicate events cannot create a second countdown. A missed event without a persisted candidate is recoverable only from a same-boot connected baseline after sticky-service restart, with a fresh grace anchored to recovery time | `PowerTransitionReceiver.kt`, `PowerTransitionCoordinator.kt`, `PowerTransitionRecoveryPolicy.kt`, monitor service | `PowerTransitionRecoveryInstrumentationTest`, `PowerTransitionReceiverRuntimeInstrumentationTest`, `PowerTransitionRecoveryPolicyTest`; recovery-token routing through `AlarmDeadlineReceiver`; serialized receiver queue and generation-token guards | Emulator recovery-path integration and monitor opt-out recheck are covered; if BOOT_COUNT is unavailable, pending candidates are not replayed after process death; actual OS/OEM restart timing, force-stop, and queue-saturation stress remain device/lifecycle acceptance items |
| CORE-17 | Monitoring opt-out stops monitoring without clearing a latched alarm | monitor service, boot receiver, policy | `ProtectionMonitorPolicyTest` | Unit-covered; lifecycle integration unverified |

## 3. Alarm, audio, lock, and authentication

| ID | Requirement / acceptance condition | Primary owner(s) | Existing test / evidence | Baseline status |
|---|---|---|---|---|
| ALARM-01 | Alarm starts only from persisted ALARM_TRIGGERED state | `AlarmService.kt`, deadline receiver | source guard | Implemented; integration test needed |
| ALARM-02 | Alarm runs as foreground service with ongoing notification | `AlarmService.kt`, manifest | CI lint/build plus owner-reported lock-screen presentation PASS | Implemented; target-device presentation reported PASS; denied-notification permission case remains unverified |
| ALARM-03 | Built-in alarm loops; invalid custom audio falls back to built-in, then vibration | `AlarmService.kt`, `AlarmSoundStore.kt` | no media instrumentation test identified | Implemented; device audio matrix required |
| ALARM-04 | Preserve user's prior alarm-stream volume and restore only after authenticated disarm; malformed saved-volume metadata must not crash recovery | `AlarmVolumeController.kt`, auth coordinator | source review plus owner-reported volume restoration PASS | Implemented; target-device volume restoration reported PASS |
| ALARM-05 | Reassert maximum alarm stream while latched, without claiming hardware-level volume control | `AlarmService.kt`, volume controller | source inspection | Implemented; OEM/fixed-volume/Bluetooth behavior varies |
| ALARM-06 | Device lock is optional and only requested when secure keyguard + active Device Admin permit it | `AlarmService.kt`, admin receiver, settings UI | no DPM instrumentation test identified | Implemented; physical test required |
| ALARM-07 | Do not relock after owner unlock during the same alarm episode | `AlarmService.kt` | persisted per-episode lock timestamp | Implemented; keyguard transition device test required |
| ALARM-08 | Full-screen dashboard requires local owner opt-in and Android 14+ system access; otherwise retain normal alarm notification | `AlarmPresentationPolicy.kt`, `AlarmService.kt`, SettingsActivity | `AlarmPresentationPolicyTest` plus owner-reported lock-screen presentation PASS | Unit-covered policy; target-device presentation reported PASS; permission-denied fallback remains separately unverified |
| ALARM-09 | Optional camera LED pulses only while persisted mode is ALARM_TRIGGERED; it stops on authenticated disarm/service teardown; flash failure never blocks audio; owner can disable it | `AlarmFlashController.kt`, `AlarmService.kt`, `SettingsActivity.kt`, manifest | `AlarmFlashPolicyTest`; source guards; owner-reported flashlight independence and camera-conflict PASS | Implemented; cadence/state unit-covered; target-device flashlight and audio independence reported PASS; thermal/long-duration behavior pending |
| AUTH-01 | Android verifies PIN/pattern/password/biometric; app never reads credential material | auth coordinator, MainActivity | source inspection | Implemented by design; integration test required |
| AUTH-02 | Failed authentication is throttled and persisted across process restart | `AuthenticationThrottle.kt`, store | `AuthenticationThrottleTest` | Unit-covered |
| AUTH-03 | Only explicit app-launched Android device-credential confirmation or BIOMETRIC_STRONG success clears the alarm; keyguard dismissal alone never clears it | `MainActivity.kt`, `OwnerAuthenticationCoordinator.kt` | authentication result handling; owner-reported authentication protection PASS | Implemented by source; target-device authentication reported PASS |

## 4. Android platform and universal OEM compatibility

| ID | Requirement / acceptance condition | Primary owner(s) | Existing test / evidence | Baseline status |
|---|---|---|---|---|
| AND-01 | minSdk 26 and target/compile SDK 36 are consistent with the owner-approved project invariant | `app/build.gradle.kts` | Build/lint | Source configuration minSdk 26; Phase One baseline passed run #1270; Phase Two API36/37 is tracked by the current branch workflow |
| AND-02 | Charger connect/disconnect actions are registered dynamically with `RECEIVER_NOT_EXPORTED` while the foreground monitor is active; a sticky-service restart may recover a missed disconnect only from a same-boot connected baseline and starts a fresh grace at recovery detection. No manifest implicit-broadcast delivery is claimed | `PowerTransitionReceiver.kt`, `ProtectionMonitorService.kt`, `PowerTransitionCoordinator.kt`, `AndroidManifest.xml` | `PowerTransitionReceiverRuntimeInstrumentationTest`, `PowerTransitionRecoveryPolicyTest`, `PowerTransitionSamplingPolicyTest`, `PowerTransitionRecoveryInstrumentationTest` | Instrumentation source/tests are present but exact-head CI is pending; OS/OEM restart timing and force-stop remain physical-device acceptance |
| AND-03 | Foreground-service declarations/types/permissions match service behavior and target SDK | manifest, monitor/alarm service | CI lint/build | Needs API 34–36 emulator/instrumentation validation and policy review |
| AND-04 | Exact-alarm denial or callback submission failure does not silently claim precise delivery; retain any callback Android accepted and surface fallback/recovery | `AlarmScheduler.kt`, `A2DisconnectScheduler.kt`, boot receiver, UI | `AlarmCallbackPolicyTest`, `A2DisconnectPolicyTest`, `A2DisconnectSchedulerInstrumentationTest`; Settings and Setup Status expose exact-alarm access | Inexact idle-aware fallback is implemented and recorded; exact-head CI is pending and Android can defer it substantially in Doze, so precise eight-second delivery is not claimed |
| A2-01 | Protected ACL connect/disconnect events use the foreground receiver plus a dynamically gated exported manifest receiver; encrypted per-device deadlines, reconnect cancellation, revision/boot/state guards, fail-closed corrupt-baseline handling, boot-reset gating before manifest/runtime listener re-enable, retained-pending-deadline rescheduling on service startup, independent exact/inexact callback retention, and bounded alarm-recovery handling protect the process-absent path | `A2BluetoothAclReceiver.kt`, `A2DisconnectScheduler.kt`, `ProtectionMonitorService.kt`, `AlarmDeadlineReceiver.kt`, `TrustedBluetoothRegistry.kt`, `AlarmRecoveryCoordinator.kt` | `A2BluetoothEventQueueTest`, `A2DisconnectPolicyTest`, `A2DisconnectSchedulerMergeTest`, `A2DisconnectSchedulerInstrumentationTest`, `A2BluetoothReceiverControllerInstrumentationTest` (including boot-baseline gate cases), `A2BluetoothAclReceiverInstrumentationTest`, `A2DisconnectSchedulerInstrumentationTest` (persisted-deadline reschedule), `TrustedBluetoothRegistryEncryptionTest`, `AlarmDeadlineReceiverInstrumentationTest` | Source and automated tests are present, but exact-head CI is pending; actual Bluetooth-stack delivery after process kill, Doze timing, exact-alarm revocation, notification denial, force-stop, and OEM behavior remain physical-device acceptance |
| AND-05 | Notification permission/channel denial is reflected in readiness UI | MainActivity, SettingsActivity | no UI/instrumentation test identified | Needs UI tests |
| AND-06 | Full-screen intent access is treated separately from app lock-screen dashboard preference | alarm service, settings UI | source/UI inspection | Implemented; API 34+ policy and behavior require verification |
| AND-07 | Edge-to-edge/system bars/cutouts keep controls reachable | compatibility helper, both activities | no screenshot/instrumentation test identified | Implemented; emulator UI matrix required |
| OEM-01 | Detect Samsung One UI and provide manual background guidance | compatibility helper | compatibility unit tests | Unit-covered guidance; device menus vary |
| OEM-02 | Detect HONOR MagicOS / Huawei EMUI and explain Manage automatically + three manual switches | compatibility helper | HONOR guide unit tests | Unit-covered guidance; user-reported HONOR 200 Pro test only |
| OEM-03 | Detect Xiaomi / Redmi / POCO (MIUI / HyperOS) | compatibility helper | family unit tests | Unit-covered detection; device menus unverified |
| OEM-04 | Detect OPPO / realme / OnePlus | compatibility helper | family unit tests | Unit-covered detection; device menus unverified |
| OEM-05 | Detect vivo / iQOO | compatibility helper | family unit tests | Unit-covered detection; device menus unverified |
| OEM-06 | Detect Google Pixel and Motorola / Lenovo | compatibility helper | family unit tests | Unit-covered detection; device menus unverified |
| OEM-07 | Unknown manufacturers receive safe generic guidance and standard Settings fallbacks | compatibility helper | unknown-brand test | Unit-covered generic fallback |
| OEM-08 | ASUS, Sony Xperia, Nothing OS, Lenovo, TECNO / Infinix / itel, ZTE / nubia, and other vendors are identified where possible; use safe generic fallback unless a stable public route is verified | compatibility helper, SettingsActivity | `recognizesAdditionalAndroidManufacturersWithSafeGenericGuidance` | Family recognition and generic fallback implemented; dedicated physical-device validation outstanding |
| OEM-09 | Never depend on undocumented OEM component names or claim the app can toggle private auto-start controls | compatibility helper, SettingsActivity | source inspection | Implemented by design |
| OEM-10 | Manufacturer/model/Android version are shown to help tailor instructions | compatibility helper, settings UI | device-summary helper; guide test | Implemented; verify rendered UI |

## 5. Privacy, security, administration, and documentation

| ID | Requirement / acceptance condition | Primary owner(s) | Existing test / evidence | Baseline status |
|---|---|---|---|---|
| PRIV-01 | Local protection core has no backend, analytics, advertising, or cloud dependency; INTERNET permission is restricted to explicit GitHub release checks | manifest, updater, Gradle dependencies, app code | manifest/dependency inspection and updater code review | Implemented; re-audit every dependency and network change |
| PRIV-02 | No unnecessary contacts/location/microphone/CAMERA/SMS permissions; optional flash uses CameraManager torch control without camera capture permission; camera and flash hardware are optional features | manifest, `AlarmFlashController.kt` | manifest inspection; no CAMERA permission added | Implemented by source; Google Play device filtering and torch behavior require final merged-manifest/physical validation |
| PRIV-03 | Backup disabled for sensitive local protection state | manifest | manifest inspection | Implemented at baseline |
| PRIV-04 | Local event history bounded and contains no owner credential material | local tamper history | source inspection; capacity test not identified | Implemented; boundedness test needed |
| PRIV-05 | Audio document URI permissions are scoped to user-selected files | audio store | source inspection | Implemented; provider revocation test needed |
| SEC-01 | No accessibility-based power-menu interception, privilege escalation, or hidden system API | app source/dependencies | source review | Prohibited by design; audit on each change |
| SEC-02 | Device Admin and Device Owner are clearly distinguished | managed controller, docs, UI | source/docs review; user-reported separate-device enrollment/rollback PASS | Implemented; user-reported physical pass, independent reproduction not recorded |
| SEC-03 | Managed restrictions require explicit Device Owner provisioning; snapshot admin-scoped restriction values and the DPM-visible Lock Task baseline; roll back partial enable; expose recovery for damaged metadata; keep Safe Boot and USB debugging available; never auto-reenter kiosk while rollback is pending | `ManagedProtectionController.kt`, `ManagedPolicySnapshot.kt`, MainActivity, Device Owner guide | `ManagedPolicySnapshotTest`; exact-source/workflow CI run `42479548944`; no Device Owner instrumentation test | Source and unit coverage implemented. New builds restrict Settings factory reset, adding users and USB file transfer only. Safe Boot and USB debugging remain recovery paths. Emergency rollback clears this feature's restrictions, removes its allowlist, and re-enables Home, Overview, notifications, system info, global actions and Keyguard. Android 14+ Lock Task getters return resolved policy rather than per-admin values; a multi-admin device may not expose enough information to reconstruct another admin's contribution. User reports Device Owner enrollment and in-app rollback PASS on a separate test device; device model/build and independent reproduction are not recorded |
| SEC-04 | Do not claim protection against force-stop, uninstall, physical shutdown, battery removal, recovery/bootloader, firmware, or factory reset | UI, privacy notice, docs | source/docs review | Documented limitation |
| DOC-01 | Master spec is implementation contract | `UNIVERSAL_MAXIMUM_PROTECTION_SPEC.md` | file exists | Present |
| DOC-02 | Every requirement maps to owner files, tests, and evidence | this matrix | updated source baseline and explicit device-unverified labels | Implemented; update when code or test evidence changes |
| DOC-03 | User-facing docs and README make privacy, setup, compatibility, authentication and limitations consistent | README and docs | README, Device Owner guide, security audit, protection rules and master spec reconciled | Updated; repeat consistency audit when behavior changes |
| DOC-04 | Release APK uses persistent owner-controlled signing key and versionCode increments | Gradle, CI | workflow conditionally verifies signer | CI path depends on secrets; release signing must be verified before distribution |

## 6. Required test matrix before calling the app release-ready

### Automated
- Unit tests for state transitions, stale event rejection, monotonic deadlines, reboot identity, authentication throttling, compatibility-family mapping, alarm volume restoration, corrupted storage, and failed persistence writes.
- Android instrumentation tests for runtime receiver registration, foreground-service start restrictions, exact-alarm permission changes, notification permission/channel behavior, keyguard dismissal, Device Admin lock behavior, audio routing, and process recreation.
- Emulator matrix: API 26–36 (configured representative supported API levels) (at minimum, representative API levels plus boundary versions).
- Static checks: lint, manifest/permission audit (confirm no CAMERA permission and optional camera/flash hardware features), dependency audit, packaged asset integrity, APK package/version/signer verification.
- Alarm flashlight unit checks for ALARM_TRIGGERED-only gating and slow pulse cadence; physical test must confirm LED pulses with audio and turns off after successful authentication.

### Physical OEM acceptance
- HONOR 200 Pro / MagicOS (user-reported v1.1.2 core PASS; repeat after v1.1.3 flash implementation).
- Samsung One UI.
- Xiaomi / Redmi / POCO HyperOS or MIUI.
- OPPO / realme / OnePlus.
- vivo / iQOO.
- Google Pixel / stock Android.
- Motorola / Lenovo.
- ASUS, Sony, Nothing, Tecno, Infinix, and ZTE when hardware is available.
- For each device: plug/unplug event timing; reconnect; screen off; foreground/background; battery saver; app swipe-away; force-stop boundary; reboot; exact-alarm denied/granted; notification denied/granted; audio route/volume; secure lock screen; Device Admin opt-in/out; OS update; app update.

## 7. Definition of Done

A requirement is **complete** only when:
1. Its owner implementation is present and reviewed.
2. Its failure modes and cross-file interactions are covered by automated tests where testable.
3. CI passes on the exact commit.
4. Device-dependent behavior is validated on the named Android/OEM targets, or explicitly remains marked **Device-unverified**.
5. UI and documentation accurately describe actual capability and limitations.
6. No unrelated feature or cloud dependency is introduced.
7. PR remains unmerged until the owner explicitly approves integration.

**No universal compatibility guarantee is implied by generic fallback guidance or a successful CI run.**


## 8. Recent audit changes

- `f8f434c`: added this traceability matrix.
- `ba2f07a` and `7b7cbdb`: expanded OEM family recognition and added unit coverage for ASUS, Sony Xperia, Nothing OS, TECNO / Infinix / itel, ZTE / nubia, and Lenovo.
- `e260ec0`: fixed the Kotlin exhaustive-`when` compile error in SettingsActivity found by CI.
- `dba4c81` / `bf74087`: added an explicit full-screen dashboard policy and connected it to the alarm notification only when the owner opts in and Android grants access.
- `ad80ec6`: added unit tests for API 26–37 full-screen-intent gating.
- `58d2271`: removed the optional full-screen dashboard permission from core readiness requirements when the feature is off.
- `75c00ae` / `b390038`: recognized the Transsion manufacturer alias and aligned the unknown-OEM test with the new generic fallback wording.
- `bb0e884`: added conservative persisted-state decoding: absent state remains first-install `DISARMED`; unknown modes and malformed countdown records become latched `ALARM_TRIGGERED` rather than silently disarming.
- `8d5490c`: connected `ProtectionStore.read()` to the conservative persisted-state decoder.
- `3f72955`: added `ProtectionStatePersistenceTest` coverage for missing, malformed, valid, and latched persisted states.
- `2086fe2` / `77522e8` / `6f86965`: strengthened fail-closed handling for partial/corrupt preferences (including wrong preference value types) and added state-engine regression coverage.
- `953a9c6`: increased Gradle wrapper distribution download timeout from 10 seconds to 120 seconds after repeated runner-side timeout/HTTP 502 failures; this changes CI resilience only, not app runtime behavior.
- Managed Device Owner safety audit: synchronous snapshots preserve pre-existing package/feature policies and local/global restriction values. New policy application leaves Safe Boot and USB debugging available. Pending rollback remains retryable; emergency recovery re-enables normal navigation controls. `ManagedPolicySnapshotTest` covers snapshot semantics. Source-head CI passed; user-reported Device Owner enrollment and rollback PASS on a separate test device; device/build details and independent reproduction are not recorded.
- Countdown recovery fixes: newly created countdowns use monotonic deadlines only when a valid boot identity is available; otherwise they use a wall-clock fallback. BOOT_COMPLETED now invalidates the previous charger baseline even if BOOT_COUNT is unavailable. If the first post-boot power sample is unknown, a dedicated pending marker retries until a reliable sample arrives; only a confirmed disconnected sample starts the fresh 10-second grace period.
- Authentication hardening: removed `ACTION_USER_PRESENT` and keyguard-state polling as alarm-disarm signals because a trusted-unlock flow can dismiss keyguard without a fresh PIN or biometric. Only explicit app-launched device-credential confirmation or BIOMETRIC_STRONG success clears the alarm. Malformed throttle preferences now recover with a bounded cooldown while preserving the Android credential fallback.
- Latched-alarm recovery: malformed persisted state is normalized to a persisted ALARM_TRIGGERED state; monitor and deadline recovery paths restart the alarm instead of rejecting a stale countdown token.
- Alarm volume recovery: malformed saved-volume preferences no longer crash service teardown or owner authentication; the invalid value is discarded and an incomplete-restore event is recorded because the original volume cannot be reconstructed.
- Unknown-power reboot recovery: `BOOT_COMPLETED` explicitly invalidates the previous charger baseline even if BOOT_COUNT is unavailable. A pending countdown with an unknown first power sample is represented by a dedicated persisted marker; the first confirmed disconnected sample starts a new full 10-second countdown. Added pure-engine and persistence regression tests.
- CI debug signing: the debug keystore path is created before cache restore so the cache action can save the first generated development key; push builds can reuse that identity. This is not a production release key.
- Documentation corrections align charger receiver registration with the runtime foreground-service registration, and align the stated target SDK with Gradle (API 36).
- Android 17 background-audio behavior is documented against the official platform guidance: [Android 17 background audio hardening](https://developer.android.com/develop/background-work/services/fgs/changes) and [Android 17 audio hardening details](https://developer.android.com/about/versions/17/changes/bg-audio).

## Phase Two exact-head evidence refresh — 2026-11-29

- Branch head confirmed as `ae1a5e9d2816e428c745f9e775bdd636ab229844` by zero-difference ref comparison; approved base comparison is 117 ahead / 0 behind.
- Prior Android run #45308704359 passed build/unit/lint/APK checks, but API 37 instrumentation compilation failed on unresolved `assertFalse` references; current head adds the import. API 36 failed before test execution due to hosted emulator PackageManager loss and incompatible release instrumentation variant selection after retries.
- CodeQL #45308704515 passed on the prior head. Current-head Android/CodeQL are not verified because push-triggered run listing is unavailable through the connector. No exact-head pass is claimed.
- Source tests do not supersede platform/OEM limits in `PHASE_TWO_POWER_DETECTION.md`; physical-device acceptance remains excluded and outstanding.
