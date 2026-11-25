package com.voxa.sip.service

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
}
