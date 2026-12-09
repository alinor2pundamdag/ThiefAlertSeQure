package com.thiefalertsequre.app

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import androidx.biometric.BiometricPrompt

/**
 * Ephemeral proof emitted only after successful native Keyguard dismissal,
 * Android credential callback, or Keystore-backed BiometricPrompt operation.
 * It is never persisted.
 */
internal class OwnerAuthenticationProof private constructor(
    internal val source: String,
    private val issuedElapsedRealtimeMs: Long,
    private val issuedBootCount: Int,
    private val biometricMacProof: ByteArray?
) {
    internal fun isFresh(nowElapsedRealtimeMs: Long, currentBootCount: Int): Boolean {
        if (!OwnerAuthenticationProofPolicy.isFresh(
                issuedElapsedRealtimeMs, nowElapsedRealtimeMs, issuedBootCount, currentBootCount
            )
        ) return false
        return OwnerAuthenticationProofPolicy.isValidProofSource(source, biometricMacProof?.size)
    }

    companion object {
        fun fromBiometricKeystoreProof(context: Context, proof: ByteArray): OwnerAuthenticationProof? {
            if (proof.size != 32) return null
            return OwnerAuthenticationProof(
                OwnerAuthenticationProofPolicy.SOURCE_BIOMETRIC,
                ProtectionClock.elapsedRealtime(),
                ProtectionClock.bootCount(context),
                proof.copyOf()
            )
        }

        fun fromBiometricPromptCredentialResult(
            context: Context,
            authenticationType: Int
        ): OwnerAuthenticationProof? {
            if (authenticationType != BiometricPrompt.AUTHENTICATION_RESULT_TYPE_DEVICE_CREDENTIAL) return null
            return deviceCredential(context)
        }

        fun fromKeyguardResult(context: Context, resultCode: Int): OwnerAuthenticationProof? {
            if (resultCode != Activity.RESULT_OK) return null
            return deviceCredential(context)
        }

        fun fromKeyguardDismissSuccess(context: Context): OwnerAuthenticationProof =
            OwnerAuthenticationProof(
                OwnerAuthenticationProofPolicy.SOURCE_KEYGUARD_DISMISS_SUCCESS,
                ProtectionClock.elapsedRealtime(),
                ProtectionClock.bootCount(context),
                null
            )

        /**
         * Accepts only a fresh locked-to-unlocked transition observed by FSAA
         * while a secure Android credential is configured. This covers a user
         * unlocking through the system Keyguard UI instead of the app-requested
         * requestDismissKeyguard callback.
         */
        fun fromObservedKeyguardUnlock(
            context: Context,
            keyguardWasObservedLocked: Boolean
        ): OwnerAuthenticationProof? {
            val keyguard = context.getSystemService(KeyguardManager::class.java)
            if (!OwnerAuthenticationProofPolicy.isObservedKeyguardUnlockEligible(
                    keyguardWasObservedLocked, keyguard.isKeyguardLocked, keyguard.isDeviceSecure
                )
            ) return null
            return OwnerAuthenticationProof(
                OwnerAuthenticationProofPolicy.SOURCE_KEYGUARD_UNLOCK_OBSERVED,
                ProtectionClock.elapsedRealtime(),
                ProtectionClock.bootCount(context),
                null
            )
        }

        private fun deviceCredential(context: Context): OwnerAuthenticationProof =
            OwnerAuthenticationProof(
                OwnerAuthenticationProofPolicy.SOURCE_DEVICE_CREDENTIAL,
                ProtectionClock.elapsedRealtime(),
                ProtectionClock.bootCount(context),
                null
            )
    }
}

internal object OwnerAuthenticationProofPolicy {
    const val MAX_AGE_MS = 30_000L
    const val SOURCE_BIOMETRIC = "biometric_keystore"
    const val SOURCE_DEVICE_CREDENTIAL = "android_device_credential"
    const val SOURCE_KEYGUARD_DISMISS_SUCCESS = "android_keyguard_dismiss_success"
    const val SOURCE_KEYGUARD_UNLOCK_OBSERVED = "android_keyguard_unlock_observed"

    fun isObservedKeyguardUnlockEligible(
        keyguardWasObservedLocked: Boolean,
        keyguardIsCurrentlyLocked: Boolean,
        secureDeviceCredentialConfigured: Boolean
    ): Boolean = keyguardWasObservedLocked && !keyguardIsCurrentlyLocked && secureDeviceCredentialConfigured

    fun isValidProofSource(source: String, biometricMacProofSize: Int?): Boolean = when (source) {
        SOURCE_BIOMETRIC -> biometricMacProofSize == 32
        SOURCE_DEVICE_CREDENTIAL, SOURCE_KEYGUARD_DISMISS_SUCCESS,
        SOURCE_KEYGUARD_UNLOCK_OBSERVED -> biometricMacProofSize == null
        else -> false
    }

    fun isFresh(
        issuedElapsedRealtimeMs: Long,
        nowElapsedRealtimeMs: Long,
        issuedBootCount: Int,
        currentBootCount: Int
    ): Boolean {
        if (issuedElapsedRealtimeMs <= 0L || nowElapsedRealtimeMs < issuedElapsedRealtimeMs) return false
        if (nowElapsedRealtimeMs - issuedElapsedRealtimeMs > MAX_AGE_MS) return false
        // A known boot identity becoming unavailable (or vice versa) is not proof
        // that this ephemeral credential result belongs to the current boot.
        if ((issuedBootCount >= 0) != (currentBootCount >= 0)) return false
        if (issuedBootCount >= 0 && issuedBootCount != currentBootCount) return false
        return true
    }
}
