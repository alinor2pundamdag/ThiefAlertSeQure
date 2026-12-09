#!/usr/bin/env python3
"""Static privacy and persistence contract for the opt-in local evidence vault."""
from pathlib import Path
import sys
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
APP = ROOT / "app/src/main/java/com/thiefalertsequre/app"
manifest = ET.parse(ROOT / "app/src/main/AndroidManifest.xml").getroot()
android = "{http://schemas.android.com/apk/res/android}"
permissions = {item.get(android + "name", "") for item in manifest.findall("uses-permission")}
location = (ROOT / "app/src/main/java/com/thiefalertsequre/app/EvidenceLocationCapture.kt").read_text(encoding="utf-8")
vault = (ROOT / "app/src/main/java/com/thiefalertsequre/app/LocalEvidenceVault.kt").read_text(encoding="utf-8")
camera_vault = (ROOT / "app/src/main/java/com/thiefalertsequre/app/CameraEvidenceVault.kt").read_text(encoding="utf-8")
camera_capture = (ROOT / "app/src/main/java/com/thiefalertsequre/app/CameraEvidenceCapture.kt").read_text(encoding="utf-8")
permissions_center = (ROOT / "app/src/main/java/com/thiefalertsequre/app/MyPermissionsActivity.kt").read_text(encoding="utf-8")
camera_policy = (ROOT / "app/src/main/java/com/thiefalertsequre/app/CameraEvidencePolicy.kt").read_text(encoding="utf-8")
settings = (ROOT / "app/src/main/java/com/thiefalertsequre/app/SettingsActivity.kt").read_text(encoding="utf-8")
privacy = (ROOT / "docs/PRIVACY_POLICY.md").read_text(encoding="utf-8")
main = (ROOT / "app/src/main/java/com/thiefalertsequre/app/MainActivity.kt").read_text(encoding="utf-8")
history = (ROOT / "app/src/main/java/com/thiefalertsequre/app/LocalTamperHistory.kt").read_text(encoding="utf-8")
history_policy = (ROOT / "app/src/main/java/com/thiefalertsequre/app/LocalTamperHistoryPolicy.kt").read_text(encoding="utf-8")
history_activity = (ROOT / "app/src/main/java/com/thiefalertsequre/app/LocalTamperHistoryActivity.kt").read_text(encoding="utf-8")
history_session_policy = (ROOT / "app/src/main/java/com/thiefalertsequre/app/LocalHistorySessionPolicy.kt").read_text(encoding="utf-8")
license_asset = ROOT / "app/src/main/assets/licenses/Apache-2.0.txt"
evidence_timestamp_policy = (ROOT / "app/src/main/java/com/thiefalertsequre/app/LocalEvidenceVaultPolicy.kt").read_text(encoding="utf-8")
policy_acknowledgements = (ROOT / "app/src/main/java/com/thiefalertsequre/app/PolicyAcknowledgementPolicy.kt").read_text(encoding="utf-8")
about = (ROOT / "app/src/main/java/com/thiefalertsequre/app/AboutActivity.kt").read_text(encoding="utf-8")
preference_cipher = (ROOT / "app/src/main/java/com/thiefalertsequre/app/LocalPreferenceCipher.kt").read_text(encoding="utf-8")

required = {
    "coarse and fine location are optional manifest declarations":
        {"android.permission.ACCESS_COARSE_LOCATION", "android.permission.ACCESS_FINE_LOCATION"} <= permissions,
    "background location is not declared":
        "android.permission.ACCESS_BACKGROUND_LOCATION" not in permissions,
    "location access checks both runtime grants":
        "ACCESS_FINE_LOCATION" in location and "ACCESS_COARSE_LOCATION" in location,
    "location supports cached and bounded one-shot current fixes without continuous updates":
        "getLastKnownLocation" in location and "getCurrentLocation" in location and "requestSingleUpdate" in location and "requestLocationUpdates" not in location and "CURRENT_LOCATION_TIMEOUT_MS = 20_000L" in location,
    "freshness is based on monotonic fix age":
        "elapsedRealtimeNanos" in location and "RECENT_CACHED_FIX" in location and "STALE_CACHED_FIX" in location,
    "owner sees an explicit consent explanation before location permission request, with the request centralized":
        "Save a location snapshot?" in settings and "Request a current location?" in settings
        and "Intent(this, MyPermissionsActivity::class.java)" in settings
        and "requestEvidenceLocation.launch" not in settings
        and "requestCurrentEvidenceLocation.launch" not in settings
        and "locationRequest.launch" in permissions_center,
    "vault uses AES-GCM local encryption with purpose-bound AAD":
        "LocalPreferenceCipher.encrypt(PURPOSE" in vault and "LocalPreferenceCipher.decrypt(PURPOSE" in vault,
    "vault enforces bounded records and retention":
        "MAX_RECORDS = 100" in vault and "RETENTION_MS" in vault,
    "privacy policy discloses one-shot location":
        "one cached location fix or request one current GPS/network fix" in privacy and "No background location permission" in privacy,
    "first-launch notice discloses optional location snapshot and encrypted backups":
        "current GPS/network location request" in main and "password-protected file" in main
        and "PolicyAcknowledgementPolicy.PRIVACY_PREFS" in main,
    "first launch requires current versioned Privacy Notice and Terms acknowledgements":
        "PolicyAcknowledgementPolicy.PRIVACY_VERSION" in main
        and "PolicyAcknowledgementPolicy.TERMS_VERSION" in main
        and "Terms of use and platform limitations" in main and "decision_at" in main
        and ".commit()" in main,
    "policy acknowledgement policy rejects stale or missing versions":
        "PRIVACY_VERSION = 6" in policy_acknowledgements
        and "TERMS_VERSION = 1" in policy_acknowledgements
        and "storedVersion == requiredVersion" in policy_acknowledgements,
    "Terms dialog stores its own versioned acknowledgement durably":
        'acknowledgeLabel = "I acknowledge"' in about
        and "setPositiveButton(acknowledgeLabel)" in (ROOT / "app/src/main/java/com/thiefalertsequre/app/LegalDocumentViewer.kt").read_text(encoding="utf-8")
        and "PolicyAcknowledgementPolicy.TERMS_PREFS" in about
        and "PolicyAcknowledgementPolicy.TERMS_VERSION" in about
        and "decision_at" in about and ".commit()" in about,
    "evidence backup uses password-derived authenticated encryption":
        "PBKDF2WithHmacSHA256" in (ROOT / "app/src/main/java/com/thiefalertsequre/app/EvidenceVaultBackup.kt").read_text(encoding="utf-8")
        and "AES/GCM/NoPadding" in (ROOT / "app/src/main/java/com/thiefalertsequre/app/EvidenceVaultBackup.kt").read_text(encoding="utf-8")
        and "Export encrypted evidence backup" in settings and "Restore encrypted evidence backup" in settings,
    "camera permission is optional and declared only for the front-camera evidence feature":
        "android.permission.CAMERA" in permissions
        and 'android:name="android.hardware.camera.front" android:required="false"' in (ROOT / "app/src/main/AndroidManifest.xml").read_text(encoding="utf-8")
        and "android.permission.FOREGROUND_SERVICE_CAMERA" not in permissions
        and 'android:foregroundServiceType="camera"' not in (ROOT / "app/src/main/AndroidManifest.xml").read_text(encoding="utf-8"),
    "camera permission is requested only after explicit owner opt-in through My Permissions":
        "Enable front-camera photo evidence?" in settings
        and "CameraEvidenceCapture.setEnabled(this, true)" in settings
        and "Intent(this, MyPermissionsActivity::class.java)" in settings
        and "requestCameraEvidencePermission" not in settings
        and "cameraRequest.launch(Manifest.permission.CAMERA)" in permissions_center
        and "CAMERA permission is requested only from Settings → My Permissions after you choose Enable" in settings,
    "photo capture is gated by successful authentication and a visible Activity":
        "CameraEvidenceCapture.captureAfterSuccessfulAuthentication(this@MainActivity)" in main
        and "captureAfterFailedAuthentication" in main
        and "capturePendingFailedAuthentication" in main
        and "onPasswordFailed" in (APP / "ThiefAlertAdminReceiver.kt").read_text(encoding="utf-8")
        and "<watch-login />" in (ROOT / "app/src/main/res/xml/device_admin.xml").read_text(encoding="utf-8")
        and "OwnerAuthenticationCoordinator.complete(this, proof)" in main
        and main.index("OwnerAuthenticationCoordinator.complete(this, proof)") < main.index("CameraEvidenceCapture.captureAfterSuccessfulAuthentication(this@MainActivity)")
        and "Lifecycle.State.RESUMED" in camera_capture
        and "(authenticationSucceeded || authenticationFailed) && activityVisible" in camera_policy,
    "queued failed Keyguard evidence is attempted immediately after MainActivity resumes and before the next owner-auth prompt":
        "CameraEvidenceCapture.capturePendingFailedAuthentication(this, continueOwnerAuthentication)" in main
        and main.index("CameraEvidenceCapture.capturePendingFailedAuthentication(this, continueOwnerAuthentication)")
            < main.index("continueOwnerAuthentication()")
        and "override fun onResume()" in main,
    "photo detail Back returns to the in-Activity encrypted photo list before leaving Evidence":
        "if (selectedId != null)" in (APP / "CameraEvidenceArchiveActivity.kt").read_text(encoding="utf-8")
        and "selectedId = null" in (APP / "CameraEvidenceArchiveActivity.kt").read_text(encoding="utf-8")
        and "Photo list and photo detail share one Activity" in (APP / "CameraEvidenceArchiveActivity.kt").read_text(encoding="utf-8"),
    "camera photos use Android Keystore AES-GCM and authenticated metadata":
        "AndroidKeyStore" in camera_vault and "AES/GCM/NoPadding" in camera_vault
        and "updateAAD(id.toByteArray" in camera_vault and "sha256" in camera_vault,
    "camera evidence has bounded retention, count, and image size":
        "MAX_IMAGES = 20" in camera_policy and "MAX_IMAGE_BYTES = 5 * 1024 * 1024" in camera_policy
        and "RETENTION_MS = 30L" in camera_policy,
    "camera evidence can be viewed, exported and deleted by the owner":
        "showCameraEvidenceArchive" in settings
        and "CameraEvidenceArchiveActivity" in (ROOT / "app/src/main/java/com/thiefalertsequre/app/SettingsActivity.kt").read_text(encoding="utf-8")
        and "exportPhoto.launch" in (APP / "CameraEvidenceArchiveActivity.kt").read_text(encoding="utf-8")
        and "CameraEvidenceVault.delete(this, entry.id)" in (APP / "CameraEvidenceArchiveActivity.kt").read_text(encoding="utf-8")
        and "CameraEvidenceVault.deleteAll(this)" in settings,
    "camera privacy notice and policy explain the opt-in capture boundary":
        "front-camera photo evidence" in main and "CAMERA permission is requested only after that choice" in main
        and "explicitly enables front-camera photo evidence" in privacy
        and "failed in-app BiometricPrompt match" in privacy
        and "watch-login callback" in privacy
        and "camera_permission" in (ROOT / "app/src/main/java/com/thiefalertsequre/app/PermissionChangeMonitor.kt").read_text(encoding="utf-8"),
    "local event history is encrypted with purpose-bound Android Keystore AES-GCM":
        "LocalPreferenceCipher.encrypt(PURPOSE" in history
        and "LocalPreferenceCipher.decrypt(PURPOSE" in history
        and "local_tamper_history_v2" in history,
    "history viewer requires biometric or device credential authentication":
        "BiometricPrompt" in history_activity
        and "createConfirmDeviceCredentialIntent" in history_activity
        and "FLAG_SECURE" in history_activity,
    "history viewer supports text search and event-category filters":
        "addTextChangedListener" in history_activity
        and "matchesCategory" in history_activity
        and all(category in history_activity for category in ('"power"', '"bluetooth"', '"alarm"', '"authentication"', '"evidence"', '"system"')),
    "history export and destructive actions re-check the two-minute authentication session":
        "requireAuthenticatedSession()" in history_activity
        and "if (!requireAuthenticatedSession()) return" in history_activity
        and "exportCsv(uri)" in history_activity,
    "history session expiry uses a strict monotonic deadline":
        "nowElapsedMs < expiresAtElapsedMs" in history_session_policy,
    "evidence retention preserves future-dated records after wall-clock rollback":
        "LocalEvidenceVaultPolicy.isWithinRetention" in vault
        and "timestampEpochMs >= nowEpochMs" in evidence_timestamp_policy
        and "isFutureDated" in history_activity,
    "evidence timestamps and timezone offsets are range-validated":
        "isValidTimestampMetadata" in vault
        and "timestampEpochMs >= 0L" in evidence_timestamp_policy
        and "timezoneOffsetMinutes in -840..840" in evidence_timestamp_policy,
    "About license acknowledgements bundle the complete Apache 2.0 license text":
        license_asset.is_file()
        and "Apache License" in license_asset.read_text(encoding="utf-8")
        and "END OF TERMS AND CONDITIONS" in license_asset.read_text(encoding="utf-8"),
    "local event history redacts exception messages and common sensitive values":
        all(token in history_policy for token in ("exceptionMessage", "credentialAssignment", "bearerCredential", "knownToken", "jwt", "uri", "filesystemPath", "email")),
    "legacy local event details are sanitized on read and append":
        history.count("sanitizeStoredHistory") >= 2,
    "clearing event history does not silently delete the separate evidence archive":
        "LocalEvidenceVault.deleteAll" not in history[history.index("fun clear"):history.index("private fun readStored")],
    "encrypted preference decryption never creates a replacement key":
        "Cipher.DECRYPT_MODE, getExistingKey()" in preference_cipher
        and "keyStore.getKey(KEY_ALIAS, null) as? SecretKey" in preference_cipher
        and "requireExistingKey" in preference_cipher
        and "Cipher.DECRYPT_MODE, getOrCreateKey()" not in preference_cipher,
}
for description, passed in required.items():
    if not passed:
        raise SystemExit("Evidence privacy contract failed: " + description)

for forbidden in ("android.permission.RECORD_AUDIO", "android.permission.ACCESS_BACKGROUND_LOCATION"):
    if forbidden in permissions:
        raise SystemExit("Evidence Vault must not add invasive/background permission: " + forbidden)

preference_cipher = (APP / "LocalPreferenceCipher.kt").read_text(encoding="utf-8")
configuration_backup = (APP / "ConfigurationBackup.kt").read_text(encoding="utf-8")
evidence_backup = (APP / "EvidenceVaultBackup.kt").read_text(encoding="utf-8")
assert "plaintextBytes.fill(0)" in preference_cipher and "plaintextBytes?.fill(0)" in preference_cipher, "Local preference plaintext buffers must be cleared"
assert "payload.fill(0)" in configuration_backup and "salt.fill(0)" in configuration_backup and "encrypted.fill(0)" in configuration_backup, "Configuration backup crypto buffers must be cleared"
assert "json.fill(0)" in evidence_backup and "plaintext?.fill(0)" in evidence_backup and "encrypted.fill(0)" in evidence_backup, "Evidence backup crypto buffers must be cleared"

print("Verified: owner-requested location, explicit visible front-camera consent/capture, encrypted bounded local evidence, no microphone/background location, password-protected metadata backup, and matching privacy disclosures.")
