package com.thiefalertsequre.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OwnerAuthenticationProofPolicyTest {
    @Test fun acceptsFreshProofOnSameKnownBoot() {
        assertTrue(OwnerAuthenticationProofPolicy.isFresh(10_000L, 20_000L, 4, 4))
    }

    @Test fun rejectsExpiredProof() {
        assertFalse(OwnerAuthenticationProofPolicy.isFresh(10_000L, 50_001L, 4, 4))
    }

    @Test fun rejectsElapsedClockReset() {
        assertFalse(OwnerAuthenticationProofPolicy.isFresh(10_000L, 500L, -1, -1))
    }

    @Test fun rejectsKnownBootChange() {
        assertFalse(OwnerAuthenticationProofPolicy.isFresh(10_000L, 20_000L, 4, 5))
    }

    @Test fun rejectsProofWhenKnownIssuedBootIdentityBecomesUnavailable() {
        assertFalse(OwnerAuthenticationProofPolicy.isFresh(10_000L, 20_000L, 4, -1))
    }

    @Test fun rejectsProofWhenCurrentBootIdentityAppearsAfterUnknownIssueIdentity() {
        assertFalse(OwnerAuthenticationProofPolicy.isFresh(10_000L, 20_000L, -1, 4))
    }

    @Test fun allowsFreshProofWhenBothBootIdentitiesAreUnavailable() {
        assertTrue(OwnerAuthenticationProofPolicy.isFresh(10_000L, 20_000L, -1, -1))
    }

    @Test fun acceptsNativeKeyguardDismissalProofWithoutBiometricMac() {
        assertTrue(
            OwnerAuthenticationProofPolicy.isValidProofSource(
                OwnerAuthenticationProofPolicy.SOURCE_KEYGUARD_DISMISS_SUCCESS, null
            )
        )
    }

    @Test fun rejectsKeyguardDismissalProofWithUnexpectedBiometricMac() {
        assertFalse(
            OwnerAuthenticationProofPolicy.isValidProofSource(
                OwnerAuthenticationProofPolicy.SOURCE_KEYGUARD_DISMISS_SUCCESS, 32
            )
        )
    }

    @Test fun acceptsObservedSecureKeyguardUnlockProofWithoutBiometricMac() {
        assertTrue(
            OwnerAuthenticationProofPolicy.isValidProofSource(
                OwnerAuthenticationProofPolicy.SOURCE_KEYGUARD_UNLOCK_OBSERVED, null
            )
        )
    }

    @Test fun rejectsObservedKeyguardUnlockProofWithUnexpectedBiometricMac() {
        assertFalse(
            OwnerAuthenticationProofPolicy.isValidProofSource(
                OwnerAuthenticationProofPolicy.SOURCE_KEYGUARD_UNLOCK_OBSERVED, 32
            )
        )
    }

    @Test fun acceptsOnlyObservedLockedToUnlockedTransitionWithSecureCredential() {
        assertTrue(OwnerAuthenticationProofPolicy.isObservedKeyguardUnlockEligible(true, false, true))
        assertFalse(OwnerAuthenticationProofPolicy.isObservedKeyguardUnlockEligible(false, false, true))
        assertFalse(OwnerAuthenticationProofPolicy.isObservedKeyguardUnlockEligible(true, true, true))
        assertFalse(OwnerAuthenticationProofPolicy.isObservedKeyguardUnlockEligible(true, false, false))
    }

    @Test fun rejectsUnknownAuthenticationProofSource() {
        assertFalse(OwnerAuthenticationProofPolicy.isValidProofSource("unknown_source", null))
    }
}
