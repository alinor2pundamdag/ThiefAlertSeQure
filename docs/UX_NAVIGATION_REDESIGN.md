# ThiefAlertSeQure v1.1.4 — Navigation and Settings Information Architecture

## Scope and invariants

This UI refactor changes navigation and presentation only. It does not change charger detection, the 10-second disconnect grace, trusted Bluetooth timing, alarm latching, owner authentication, evidence encryption, retention, updater verification, Device Owner policy, or Bypass Charging certification boundaries.

The integration remains on the existing v1.1.4 branch and draft PR. No merge, tag, production signing, APK publication, or official release is authorized by this change.

## Primary navigation

The dashboard and all normal feature/settings screens use the same persistent five-destination bottom bar:

1. **Home** — live protection status, device summary, and owner-authentication controls.
2. **Protect** — managed-device hardening and reliability/system-access controls.
3. **Devices** — Android/device intelligence, split into Overview, Hardware, Reliability, and Diagnostics tabs; verified setup status is split into Alarm, Security, Background, and Bluetooth categories.
4. **Records** — authenticated local tamper history.
5. **Settings** — categorized settings directory.

Home and Protect are separate visibility-scoped pages in the same activity. Devices, Records, and Settings reuse their existing Activities while retaining the same bottom bar. Navigation preserves the selected Home/Protect page when returning from a secondary destination. The bar remains outside the content ScrollView so it is not displaced by page content. The previous horizontal anchor-navigation strip is removed.

## Settings directory

The settings directory groups destinations into three compact categories and provides text search across all categories.

### Protection
- Alarm display and lock-screen presentation
- Flash alert
- Main alarm audio and secondary alert audio
- Haptic feedback
- Charger monitoring, independent motion alerts, and battery thresholds
- Bypass Charging capability boundary
- Background/OEM reliability

### Device
- Device readiness
- Bluetooth capability center
- Device intelligence
- Notifications, alarm scheduling, app permissions, background/DND, device security, and alarm volume
- Manual official update check
- Appearance Studio
- About and legal information

### Privacy
- Local tamper history
- Encrypted evidence vault and optional camera evidence
- Encrypted evidence/configuration backup and restore
- Owner-requested location snapshots
- Privacy and data handling

Each settings destination launches SettingsActivity with a section identifier. SettingsActivity retains existing controls and callbacks but constructs a focused screen from only the selected section's child views; it no longer scrolls the user to an anchor in the full settings document. A back action returns to the directory.

## Screen boundaries

SettingsActivity uses focused destinations for Device Readiness, Background Reliability, Alarm Display, Flash Alert, Notifications, Alarm Scheduling, App Permissions, Background & DND, Screen Lock & Device Admin, Alarm Volume, Main Alarm Audio, Secondary Alert Audio, Haptics, Charger Monitor, Motion Alert, Battery Alert, Tamper History, Evidence Vault, Backup & Restore, Location Snapshots, Bypass Charging, Official Updates, and Privacy & Data.

The category directory and new Activity must retain theme application, system-bar/cutout insets, accessibility heading semantics, and Android back navigation.

## Verification gates

- Static navigation contract checks verify every primary destination, settings section anchor, manifest Activity declaration, accessibility heading, and absence of the old horizontal dashboard navigation.
- Android CI must compile the new Activity, run unit tests, lint, build APKs, and run existing manifest/navigation/security contracts on the exact integration commit.
- CodeQL must complete on the same commit.
- Physical device checks remain the owner's acceptance gate for layout, font scaling, TalkBack, rotation, cutouts, and navigation behavior. A CI pass does not substitute for these device checks.
