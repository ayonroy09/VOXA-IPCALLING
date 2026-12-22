package com.voxa.sip.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fail-safe routing: when Telecom cannot take an incoming call, Voxa must fall back to its
 * own UI (never drop the call); when Telecom took it, Voxa must suppress its own UI.
 */
class IncomingCallFallbackPolicyTest {

    private fun shouldFallbackToVoxaUi(
        mode: CallIntegrationModeStub,
        systemAccountEnabled: Boolean,
        telecomThrew: Boolean
    ): Boolean = !IncomingCallFallbackPolicy.shouldReportToTelecom(
        mode, systemAccountEnabled, telecomThrew
    )

    @Test
    fun telecomTakesCallWhenSystemDialerModeAndAccountEnabled() {
        assertFalse(
            shouldFallbackToVoxaUi(
                CallIntegrationModeStub.SYSTEM_DIALER,
                systemAccountEnabled = true,
                telecomThrew = false
            )
        )
    }

    @Test
    fun fallbackWhenCallingAccountDisabled() {
        assertTrue(
            shouldFallbackToVoxaUi(
                CallIntegrationModeStub.SYSTEM_DIALER,
                systemAccountEnabled = false,
                telecomThrew = false
            )
        )
    }

    @Test
    fun fallbackWhenTelecomThrows() {
        assertTrue(
            shouldFallbackToVoxaUi(
                CallIntegrationModeStub.SYSTEM_DIALER,
                systemAccountEnabled = true,
                telecomThrew = true
            )
        )
    }

    @Test
    fun fallbackWhenModeDisabledOrSelfManaged() {
        assertTrue(shouldFallbackToVoxaUi(CallIntegrationModeStub.DISABLED, true, false))
        assertTrue(shouldFallbackToVoxaUi(CallIntegrationModeStub.SELF_MANAGED, true, false))
    }

    // ---- one call, one surface (double incoming alert regression) ----

    @Test
    fun inAppScreenOwnsTheAlertWhileActivityIsForeground() {
        assertEquals(
            IncomingAlertSurface.IN_APP_ONLY,
            IncomingAlertPolicy.decide(
                isForeground = true,
                isSystemDialerManaged = false,
                isDnd = false
            )
        )
    }

    @Test
    fun notificationOnlyWhenAppIsNotVisible() {
        assertEquals(
            IncomingAlertSurface.NOTIFICATION,
            IncomingAlertPolicy.decide(
                isForeground = false,
                isSystemDialerManaged = false,
                isDnd = false
            )
        )
    }

    @Test
    fun googlePhoneAndDndSuppressVoxaAlertsEntirely() {
        assertEquals(
            IncomingAlertSurface.NONE,
            IncomingAlertPolicy.decide(false, isSystemDialerManaged = true, isDnd = false)
        )
        assertEquals(
            IncomingAlertSurface.NONE,
            IncomingAlertPolicy.decide(false, isSystemDialerManaged = false, isDnd = true)
        )
    }

    @Test
    fun fullScreenIntentOnlyForADarkOrLockedScreen() {
        // Screen on and unlocked: heads-up only, so the call is not shown twice.
        assertFalse(
            IncomingAlertPolicy.wantsFullScreenIntent(
                screenInteractive = true,
                keyguardLocked = false
            )
        )
        assertTrue(
            IncomingAlertPolicy.wantsFullScreenIntent(
                screenInteractive = false,
                keyguardLocked = false
            )
        )
        assertTrue(
            IncomingAlertPolicy.wantsFullScreenIntent(
                screenInteractive = true,
                keyguardLocked = true
            )
        )
    }

    // ---- no amplified echo path ----

    @Test
    fun bridgeGainsAreUnitySoEchoIsNotAmplified() {
        assertEquals(1.0f, SipAudioController.MIC_GAIN_REAL, 0.0001f)
        assertEquals(
            1.0f,
            SipAudioController.callVolumeToPjsipLevel(SipAudioController.DEFAULT_RX_VOLUME),
            0.0001f
        )
    }

    @Test
    fun echoCancellationIsConfiguredWithAUsableTail() {
        assertTrue(EchoControl.isConfigured())
        assertTrue(EchoControl.TAIL_MS >= 150L)
    }

    // ---- phone account re-registration must not lose the user's default ----

    @Test
    fun reRegisteringSameModeNeverUnregistersTheAccount() {
        assertFalse(
            PhoneAccountRegistrationPolicy.shouldRetirePreviousHandle(
                hasPreviousRegistration = true,
                previousSameAsNew = true,
                newModeIsDisabled = false
            )
        )
        // First registration after a process restart: nothing to retire either.
        assertFalse(
            PhoneAccountRegistrationPolicy.shouldRetirePreviousHandle(
                hasPreviousRegistration = false,
                previousSameAsNew = false,
                newModeIsDisabled = false
            )
        )
    }

    @Test
    fun switchingModesRetiresOnlyTheOtherHandle() {
        assertTrue(
            PhoneAccountRegistrationPolicy.shouldRetirePreviousHandle(
                hasPreviousRegistration = true,
                previousSameAsNew = false,
                newModeIsDisabled = false
            )
        )
        // Disabled mode unregisters both handles itself.
        assertFalse(
            PhoneAccountRegistrationPolicy.shouldRetirePreviousHandle(
                hasPreviousRegistration = true,
                previousSameAsNew = false,
                newModeIsDisabled = true
            )
        )
    }

    @Test
    fun phoneAccountIsAlwaysLabelledVoxa() {
        assertEquals("Voxa", PhoneAccountRegistrationPolicy.phoneAccountLabel("Voxa", null))
        assertEquals("Voxa", PhoneAccountRegistrationPolicy.phoneAccountLabel("Voxa", "voxa"))
        assertEquals("Voxa (Personal)", PhoneAccountRegistrationPolicy.phoneAccountLabel("Voxa", "Personal"))
        assertEquals("Voxa (Ayon Roy)", PhoneAccountRegistrationPolicy.phoneAccountLabel("Voxa", "Voxa (Ayon Roy)"))
        assertEquals("Voxa", PhoneAccountRegistrationPolicy.phoneAccountLabel("Voxa", "Voxa (Voxa)"))
        assertEquals(
            "Voxa (Work)" to "100@pbx.example.com",
            PhoneAccountRegistrationPolicy.resolveAccountIdentity("Voxa", "Work", "100", "pbx.example.com")
        )
        assertEquals(
            "Voxa" to "voxa@voxa.sip",
            PhoneAccountRegistrationPolicy.resolveAccountIdentity("Voxa", null, null, null)
        )
    }

    @Test
    fun identicalPhoneAccountRegistrationIsSkippedSoAskEveryTimeSimSettingStaysIntact() {
        assertTrue(
            PhoneAccountRegistrationPolicy.isRegistrationUnchanged(
                existingPresent = true,
                existingCapabilities = 2,
                expectedCapabilities = 2,
                existingLabel = "Voxa",
                expectedLabel = "Voxa",
                existingAddress = "sip:096@10.0.0.1",
                expectedAddress = "sip:096@10.0.0.1",
                existingSubscriptionAddress = "sip:096@10.0.0.1",
                expectedSubscriptionAddress = "sip:096@10.0.0.1",
                existingSkipCallLogging = false,
                expectedSkipCallLogging = false
            )
        )
        assertFalse(
            PhoneAccountRegistrationPolicy.isRegistrationUnchanged(
                existingPresent = true,
                existingCapabilities = 2,
                expectedCapabilities = 2,
                existingLabel = "Voxa",
                expectedLabel = "Voxa (Work)",
                existingAddress = "sip:096@10.0.0.1",
                expectedAddress = "sip:096@10.0.0.1",
                existingSubscriptionAddress = "sip:096@10.0.0.1",
                expectedSubscriptionAddress = "sip:096@10.0.0.1",
                existingSkipCallLogging = false,
                expectedSkipCallLogging = false
            )
        )
        assertFalse(
            PhoneAccountRegistrationPolicy.isRegistrationUnchanged(
                existingPresent = false,
                existingCapabilities = 2,
                expectedCapabilities = 2,
                existingLabel = "Voxa",
                expectedLabel = "Voxa",
                existingAddress = "sip:096@10.0.0.1",
                expectedAddress = "sip:096@10.0.0.1",
                existingSubscriptionAddress = "sip:096@10.0.0.1",
                expectedSubscriptionAddress = "sip:096@10.0.0.1",
                existingSkipCallLogging = false,
                expectedSkipCallLogging = false
            )
        )
        assertTrue(
            PhoneAccountRegistrationPolicy.shouldSkipRegistration(
                existingPresent = false,
                policyUnchanged = false,
                lastRegisteredKey = "k1",
                currentKey = "k1",
                elapsedSinceLastMs = 57L
            )
        )
        assertFalse(
            PhoneAccountRegistrationPolicy.shouldSkipRegistration(
                existingPresent = false,
                policyUnchanged = false,
                lastRegisteredKey = "k1",
                currentKey = "k1",
                elapsedSinceLastMs = 6_000L
            )
        )
    }

    // ---- lock-screen alerts survive a revoked full-screen grant ----

    @Test
    fun revokedFullScreenIntentIsReportedInsteadOfSilentlyDroppingTheCall() {
        assertFalse(IncomingAlertPolicy.fullScreenPermissionRequired(sdkInt = 33, canUseFullScreenIntent = false))
        assertFalse(IncomingAlertPolicy.fullScreenPermissionRequired(sdkInt = 34, canUseFullScreenIntent = true))
        assertTrue(IncomingAlertPolicy.fullScreenPermissionRequired(sdkInt = 34, canUseFullScreenIntent = false))
    }
}
