package com.voxa.sip.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * FGS type matrix: while a call is active the service must advertise phoneCall | microphone
 * (Android silences background mic capture with phoneCall alone on API 34+); while idle it
 * must demote to the low-power type and never hold the microphone type.
 */
class ForegroundServiceTypesTest {

    @Test
    fun activeCallIncludesMicrophoneOnModernAndroid() {
        for (sdk in 34..36) {
            val type = ForegroundServiceTypes.activeCallType(sdk)
            assertTrue("sdk=$sdk must include PHONE_CALL", (type and ForegroundServiceTypes.TYPE_PHONE_CALL) != 0)
            assertTrue("sdk=$sdk must include MICROPHONE", (type and ForegroundServiceTypes.TYPE_MICROPHONE) != 0)
        }
    }

    @Test
    fun activeCallOnApi29To33IsPhoneCallOnly() {
        for (sdk in 29..33) {
            val type = ForegroundServiceTypes.activeCallType(sdk)
            assertEquals(ForegroundServiceTypes.TYPE_PHONE_CALL, type)
        }
    }

    @Test
    fun preApi29HasNoTypedForegroundService() {
        assertEquals(0, ForegroundServiceTypes.activeCallType(28))
        assertEquals(0, ForegroundServiceTypes.idleType(28))
    }

    @Test
    fun idleNeverHoldsMicrophone() {
        for (sdk in 26..36) {
            val type = ForegroundServiceTypes.idleType(sdk)
            assertFalse("idle sdk=$sdk must not hold MICROPHONE", ForegroundServiceTypes.allowsMicrophone(type))
        }
    }

    @Test
    fun idleUsesSpecialUseOnApi34Plus() {
        assertEquals(ForegroundServiceTypes.TYPE_SPECIAL_USE, ForegroundServiceTypes.idleType(34))
        assertEquals(ForegroundServiceTypes.TYPE_SPECIAL_USE, ForegroundServiceTypes.idleType(36))
    }

    @Test
    fun microphoneBitIsServiceInfoValue() {
        // Exact android.content.pm.ServiceInfo constants (manifest = 0x40000085).
        assertEquals(1, ForegroundServiceTypes.TYPE_DATA_SYNC)
        assertEquals(4, ForegroundServiceTypes.TYPE_PHONE_CALL)
        assertEquals(128, ForegroundServiceTypes.TYPE_MICROPHONE)
        assertEquals(1073741824, ForegroundServiceTypes.TYPE_SPECIAL_USE)
        assertEquals(132, ForegroundServiceTypes.activeCallType(34))
        assertEquals(4, ForegroundServiceTypes.activeCallFallbackType(34))
        assertEquals(1, ForegroundServiceTypes.idleType(33))
        // Guard against legacy confusion with CONNECTED_DEVICE (16) or undeclared 4096.
        assertEquals(0, ForegroundServiceTypes.activeCallType(34) and 16)
        assertEquals(0, ForegroundServiceTypes.idleType(33) and 4096)
    }

    @Test
    fun refusedForegroundTypeKeepsTheServiceWhileACallIsUp() {
        // A refused type promotion used to stopSelf(), which killed the live call with it.
        assertFalse(ForegroundServiceTypes.shouldStopAfterForegroundFailure(callInProgress = true))
        assertTrue(ForegroundServiceTypes.shouldStopAfterForegroundFailure(callInProgress = false))
    }

    @Test
    fun incomingRingingUsesPhoneCallOnlyWhenBackgroundedOrInGooglePhone() {
        assertTrue(
            ForegroundServiceTypes.shouldUsePhoneCallOnlyWhileRinging(
                directionIsIncoming = true,
                isSystemDialerManaged = true,
                isAppForeground = false
            )
        )
        assertTrue(
            ForegroundServiceTypes.shouldUsePhoneCallOnlyWhileRinging(
                directionIsIncoming = true,
                isSystemDialerManaged = false,
                isAppForeground = false
            )
        )
        assertFalse(
            ForegroundServiceTypes.shouldUsePhoneCallOnlyWhileRinging(
                directionIsIncoming = true,
                isSystemDialerManaged = false,
                isAppForeground = true
            )
        )
        assertFalse(
            ForegroundServiceTypes.shouldUsePhoneCallOnlyWhileRinging(
                directionIsIncoming = false,
                isSystemDialerManaged = true,
                isAppForeground = false
            )
        )
    }

    @Test
    fun micGateLaunchesOnlyWhenApi34PlusLacksMicAndWithinRetryBudget() {
        assertTrue(ForegroundServiceTypes.shouldLaunchMicGate(35, false, attemptsForCall = 0, inFlight = false))
        assertTrue(ForegroundServiceTypes.shouldLaunchMicGate(34, false, attemptsForCall = 1, inFlight = false))
        assertFalse(ForegroundServiceTypes.shouldLaunchMicGate(33, false, attemptsForCall = 0, inFlight = false))
        assertFalse(ForegroundServiceTypes.shouldLaunchMicGate(35, true, attemptsForCall = 0, inFlight = false))
        assertFalse(ForegroundServiceTypes.shouldLaunchMicGate(35, false, attemptsForCall = 0, inFlight = true))
        assertFalse(ForegroundServiceTypes.shouldLaunchMicGate(35, false, attemptsForCall = 2, inFlight = false))
    }
}
