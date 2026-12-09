# Android and OEM Compatibility Review — 2026-12-09

## Scope and build baseline

- `minSdk = 26`: Android 8.0 and later.
- `compileSdk = 36`, `targetSdk = 36`: Android 16 target behavior.
- Java/Kotlin bytecode target: Java 17.
- No emulator or Android instrumentation workflow is used. This review is source-, policy-, and unit-test-based. Physical-device verification remains pending with the owner.

## Android version compatibility matrix

| Android release | API | Relevant platform behavior | App integration / expected fallback | Verification state |
|---|---:|---|---|---|
| Android 8.0–8.1 | 26–27 | Notification channels and channel importance; background execution limits | Alarm channel is created at HIGH importance; owner-controlled channel settings are read back and never silently overwritten | Source reviewed; CI pending |
| Android 9–10 | 28–29 | Keyguard dismissal callback; foreground-service requirements; full-screen notification APIs | Native Keyguard flow is used for device credentials; FSAA uses a full-screen notification and remains independent from audio/flash | Source reviewed; physical test pending |
| Android 11 | 30 | Package visibility restrictions can make preflight `resolveActivity()` misleading | Settings launch helper attempts public Settings intents directly and falls back safely; no undocumented OEM component names | Source reviewed; unit tests cover fallback guidance |
| Android 12 / 12L | 31–32 | Runtime Bluetooth Connect permission; exact-alarm special access; background FGS start restrictions | Bluetooth Connect and exact-alarm access are requested only from My Permissions; denied exact alarms degrade to the scheduler fallback | Source reviewed; CI pending |
| Android 13 | 33 | `POST_NOTIFICATIONS` runtime permission | One notification permission request lives in My Permissions; foreground-service notification requirements remain documented | Source reviewed; CI pending |
| Android 14 | 34 | Full-screen intent access is separately user-controlled for target-34+ apps; background activity launch restrictions | `NotificationManager.canUseFullScreenIntent()` is checked; user is sent to the public FSAA settings page only from My Permissions; if denied, the ongoing notification and other enabled alarm outputs remain | Source reviewed; physical test pending |
| Android 15 | 35 | Foreground-service type/permission enforcement; boot/background restrictions; edge-to-edge enforcement for target-35+ apps | Manifest declares media-playback and special-use foreground service types with their corresponding permissions/subtype; app screens apply system-bar and display-cutout insets | Source reviewed; CI pending |
| Android 16 | 36 | JobScheduler/WorkManager quotas for jobs running alongside FGS; Safer Intents opt-in; edge-to-edge opt-out no longer applies to target-36 apps | Current implementation does not opt out of intent-launch security protections; internal navigation uses explicit component intents; app screens use inset handling | Source reviewed; CI pending |

### Cross-version invariants

- The alarm's only ten-second countdown is owned by `ProtectionEngine`. After `ALARM_TRIGGERED`, the service requests optional screen lock and starts every owner-enabled output without another countdown.
- Automatic Screen Lock, FSAA, primary/secondary alarm audio, CFA flash, and haptics remain independently gated by their own settings.
- Native Android PIN/pattern/password authentication is never replaced with an app-owned credential dialog. Strong biometric authentication uses a Keystore-backed per-use HMAC.
- The camera is never opened from a background device-admin callback. Failed device-credential events are queued and a photo is attempted only after an Activity becomes visibly resumed, with owner opt-in and CAMERA permission.
- Android does not expose a public callback for failed biometric attempts on the system Keyguard. In-app BiometricPrompt failures and Device Admin watch-login credential failures are separate supported signals.
- Android's device-wide Camera access toggle cannot be read by ordinary apps on all releases. The app reports it as not verifiable instead of inventing a granted/denied state.
- OEM auto-start and background-manager switches are private vendor state. The app never marks them VERIFIED based on manufacturer name or guessed Settings paths.

## OEM compatibility matrix

| Manufacturer / OS family | Public Settings route strategy | Manual owner review | App-verifiable status |
|---|---|---|---|
| Samsung / One UI | Public Settings → Battery / Background usage limits; App info for per-app battery | Check Never sleeping apps; keep the app out of Sleeping/Deep sleeping; review Unrestricted/background usage where offered | UNKNOWN |
| HONOR / MagicOS | Public Settings root plus Settings search; no private component deep links | App launch: Manage automatically OFF; Auto-launch, Secondary launch, Run in background ON; review battery optimization and Recents lock where available | UNKNOWN |
| Huawei / EMUI | Public Settings root plus Settings search; no private component deep links | Same three App launch controls on supported builds; review battery optimization and Recents lock | UNKNOWN |
| Xiaomi / Redmi / POCO / MIUI / HyperOS | Public Settings root or App info | Review Background autostart, No restrictions, and Recents lock where available | UNKNOWN |
| OPPO / realme / OnePlus | Public Settings root or App info | Review Auto-launch, background activity, app battery management, and Recents lock where available | UNKNOWN |
| vivo / iQOO / Funtouch OS / OriginOS | Public Settings root or App info | Review Autostart / Background start and background power consumption management where available | UNKNOWN |
| Google Pixel | Standard Android App info → App battery usage | Review Allow background usage; choose Unrestricted only if needed and offered | NEUTRAL — standard Android controls |
| Motorola | Standard Android App info → App battery usage | Review background usage / Unrestricted if offered | NEUTRAL — standard Android controls |
| ASUS, Sony, Nothing, TECNO, Infinix, itel, ZTE, nubia, Lenovo, other OEMs | Safe generic public App info / Settings destinations; no guessed private component names | Search only for controls actually present on the specific model/region; review App battery usage and background activity | UNKNOWN |

The app reports the detected manufacturer/brand/model and Android release/API, supplies family-specific guidance, and opens only public Android Settings intents. Menu names and available controls vary by model, firmware, carrier, and region. No ordinary app API can read or switch most vendor auto-start controls.

## OEM implementation checks

- Manufacturer detection uses `Locale.ROOT`, and tests cover Samsung, HONOR, Huawei, Xiaomi, Redmi, POCO, OPPO, realme, OnePlus, vivo, iQOO, Pixel, Motorola, ASUS, Sony, Nothing, Transsion brands, ZTE/nubia, Lenovo, and unknown brands.
- Each detected family receives a background/battery compatibility item. Pixel and Motorola are neutral standard-Android cases; private vendor settings remain UNKNOWN until manually checked.
- The Settings launcher uses public intents, tries fallbacks, and avoids relying on package-visibility-sensitive `resolveActivity()` checks.
- No OEM switch is silently changed, no Accessibility service is used to automate Settings, and no private OEM component is hard-coded.
- The single My Permissions screen owns runtime permission and special-access requests. Other screens route users there rather than duplicating system permission dialogs.

## Known platform limits / physical acceptance required

1. Android/OEM may delay or suppress background work after Force stop, aggressive battery management, reboot, or vendor-specific process killing.
2. Android 14+ may deny FSAA permission. The app cannot override that decision; it must keep other enabled alarm outputs independent.
3. Full-screen notification delivery is subject to Android notification-channel state, lock-screen policy, and user-controlled FSAA access.
4. Camera evidence depends on visible Activity state, front-camera availability, CAMERA permission, device-wide camera privacy controls, and camera contention. It is not a guaranteed background capture.
5. Device Admin watch-login reports device-credential failures; system Keyguard biometric failure callbacks are not publicly exposed to ordinary apps.
6. OEM instructions must be checked on the actual device and firmware. This review does not claim universal OEM compatibility.
7. The owner must perform physical tests on the intended Android device(s). No merge or release is authorized until those tests are reported and the owner explicitly approves.

## Official Android references

- Android 14 behavior changes / full-screen intent access: https://developer.android.com/about/versions/14/behavior-changes-14
- Exact-alarm special access: https://developer.android.com/about/versions/14/changes/schedule-exact-alarms
- Notification runtime permission: https://developer.android.com/develop/ui/compose/notifications/notification-permission
- Notification channels and importance: https://developer.android.com/develop/ui/compose/notifications
- Background foreground-service start restrictions: https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start
- Foreground-service type requirements and changes: https://developer.android.com/develop/background-work/services/fgs/changes
- Android 16 behavior changes: https://developer.android.com/about/versions/16/behavior-changes-16
- Android 16 Safer Intents / security changes: https://developer.android.com/about/versions/16/behavior-changes-16
- Activity background-launch security: https://developer.android.com/guide/components/activities/secure-bal
