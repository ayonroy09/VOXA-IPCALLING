package com.voxa.sip.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MicHealthPolicyTest {

    private fun decide(
        muted: Boolean = false,
        confirmed: Boolean = true,
        confirmedForMs: Long = 5_000L,
        capture: Long = 0L,
        outgoing: Long = 0L,
        silentSamples: Int = MicHealthPolicy.SILENT_SAMPLES_BEFORE_REPAIR,
        repairsDone: Int = 0,
        inAppCaptureActive: Boolean = false,
        alternateInputAvailable: Boolean = true
    ) = MicHealthPolicy.decide(
        muted = muted,
        callConfirmed = confirmed,
        confirmedForMs = confirmedForMs,
        captureLevel = capture,
        outgoingLevel = outgoing,
        silentSamples = silentSamples,
        repairsDone = repairsDone,
        inAppCaptureActive = inAppCaptureActive,
        alternateInputAvailable = alternateInputAvailable
    )

    @Test
    fun `strong capture means the microphone never triggers a repair`() {
        val d = decide(capture = MicHealthPolicy.CAPTURE_ALIVE_MIN, silentSamples = 99)
        assertEquals(MicHealthPolicy.ACTION_NONE, d.action)
        assertEquals("mic alive", d.reason)
    }

    @Test
    fun `faint noise-floor capture with nothing transmitted is still a broken mic`() {
        // Observed on the failing phone: capture 1..35 while the far end hears nothing.
        val d = decide(capture = 19L, outgoing = 0L, silentSamples = 99)
        assertEquals(MicHealthPolicy.ACTION_RECLAIM, d.action)
    }

    @Test
    fun `user mute is respected`() {
        val d = decide(muted = true, capture = 0L, silentSamples = 99)
        assertEquals(MicHealthPolicy.ACTION_NONE, d.action)
    }

    @Test
    fun `digitally silent capture triggers reclaim first`() {
        val d = decide(capture = 0L, outgoing = 0L, repairsDone = 0)
        assertEquals(MicHealthPolicy.ACTION_RECLAIM, d.action)
    }

    @Test
    fun `silence during the settling window is not repaired`() {
        val d = decide(confirmedForMs = 1_000L, capture = 0L)
        assertEquals(MicHealthPolicy.ACTION_NONE, d.action)
        assertEquals("settling", d.reason)
    }

    @Test
    fun `one silent sample is not enough to act`() {
        val d = decide(capture = 0L, silentSamples = 1)
        assertEquals(MicHealthPolicy.ACTION_NONE, d.action)
    }

    @Test
    fun `faint outgoing level is the same noise floor and never proves the mic works`() {
        // Log 2026-12-12 23:59:29: capture=26, outgoing=26 and the far end heard nothing.
        // Outgoing is the capture signal after the conference bridge, so a faint outgoing
        // level is the dead-mic floor as well — the old rule read it as "far end already
        // receiving audio" and cancelled the repair ladder, which is why the mic stayed
        // dead for the whole call.
        val d = decide(capture = 26L, outgoing = 26L, silentSamples = 99)
        assertEquals(MicHealthPolicy.ACTION_RECLAIM, d.action)
    }

    @Test
    fun `in-app capture that transmits speech keeps the call alive`() {
        // The fallback feeds the call while the device capture is detached, so here the
        // outgoing level is independent evidence and speech on it means the mic works.
        val d = decide(capture = 0L, outgoing = 140L, silentSamples = 99, inAppCaptureActive = true)
        assertEquals(MicHealthPolicy.ACTION_NONE, d.action)
    }

    @Test
    fun `in-app capture that transmits only a noise floor still escalates`() {
        val d = decide(
            capture = 0L, outgoing = 26L, silentSamples = 99,
            repairsDone = 2, inAppCaptureActive = true
        )
        assertEquals(MicHealthPolicy.ACTION_GIVE_UP, d.action)
    }

    @Test
    fun `single-input phone skips the alternate-device rung`() {
        // One input device means re-opening it cannot help, so the ladder goes straight to
        // Voxa's own recorder instead of spending a sampling window on the same reopen.
        assertEquals(
            MicHealthPolicy.ACTION_ALT_DEVICE,
            decide(repairsDone = 1, alternateInputAvailable = true).action
        )
        assertEquals(
            MicHealthPolicy.ACTION_IN_APP_CAPTURE,
            decide(repairsDone = 1, alternateInputAvailable = false).action
        )
    }

    @Test
    fun `after a repair a shorter run of faint samples escalates`() {
        assertEquals(
            MicHealthPolicy.ACTION_NONE,
            decide(repairsDone = 1, silentSamples = 1, alternateInputAvailable = false).action
        )
        assertEquals(
            MicHealthPolicy.ACTION_IN_APP_CAPTURE,
            decide(
                repairsDone = 1,
                silentSamples = MicHealthPolicy.SILENT_SAMPLES_AFTER_REPAIR,
                alternateInputAvailable = false
            ).action
        )
    }

    @Test
    fun `repair ladder escalates to another device then in-app capture then gives up`() {
        assertEquals(
            MicHealthPolicy.ACTION_ALT_DEVICE,
            decide(repairsDone = 1).action
        )
        assertEquals(
            MicHealthPolicy.ACTION_IN_APP_CAPTURE,
            decide(repairsDone = 2).action
        )
        assertEquals(
            MicHealthPolicy.ACTION_GIVE_UP,
            decide(repairsDone = MicHealthPolicy.MAX_REPAIRS_PER_CALL).action
        )
    }

    @Test
    fun `unconfirmed call is never repaired`() {
        val d = decide(confirmed = false, capture = 0L, silentSamples = 99)
        assertEquals(MicHealthPolicy.ACTION_NONE, d.action)
    }

    @Test
    fun `system dialer call is repaired when the capture was never proven alive`() {
        // v4.7.1 skipped every rung for Google Phone calls, so a call where Telecom took
        // the input after CONNECT stayed silent at the far end with no recovery.
        assertTrue(MicHealthPolicy.shouldRepairSystemDialerCall(isSystemDialerManaged = true, micProvenAlive = false))
        assertFalse(MicHealthPolicy.shouldRepairSystemDialerCall(isSystemDialerManaged = true, micProvenAlive = true))
        assertTrue(MicHealthPolicy.shouldRepairSystemDialerCall(isSystemDialerManaged = false, micProvenAlive = true))
        assertTrue(MicHealthPolicy.shouldRepairSystemDialerCall(isSystemDialerManaged = false, micProvenAlive = false))
    }

    @Test
    fun `os microphone mute is cleared unless the user muted the call`() {
        assertTrue(MicHealthPolicy.shouldClearOsMicMute(userMuted = false, osMicMuted = true))
        assertFalse(MicHealthPolicy.shouldClearOsMicMute(userMuted = true, osMicMuted = true))
        assertFalse(MicHealthPolicy.shouldClearOsMicMute(userMuted = false, osMicMuted = false))
    }

    @Test
    fun `communication device is re-selected on managed calls without fighting the route`() {
        // Earpiece route on a Google Phone call: re-selecting the device is what rebuilds
        // the communication session and hands the microphone back.
        assertTrue(
            MicHealthPolicy.shouldRerouteCommunicationDevice(
                forceReroute = true, isSystemDialerManaged = true,
                currentDevicePresent = true, onSpeakerOrBluetooth = false
            )
        )
        // A speaker or Bluetooth route is the user's own choice: leave it alone.
        assertFalse(
            MicHealthPolicy.shouldRerouteCommunicationDevice(
                forceReroute = true, isSystemDialerManaged = true,
                currentDevicePresent = true, onSpeakerOrBluetooth = true
            )
        )
        // No forced reroute and a device present: nothing to do.
        assertFalse(
            MicHealthPolicy.shouldRerouteCommunicationDevice(
                forceReroute = false, isSystemDialerManaged = true,
                currentDevicePresent = true, onSpeakerOrBluetooth = false
            )
        )
        // In-app call: unchanged behaviour.
        assertTrue(
            MicHealthPolicy.shouldRerouteCommunicationDevice(
                forceReroute = true, isSystemDialerManaged = false,
                currentDevicePresent = true, onSpeakerOrBluetooth = true
            )
        )
    }

    @Test
    fun `communication device is picked when Telecom left no route`() {
        assertTrue(MicHealthPolicy.shouldPickCommunicationDevice(currentDevicePresent = false))
        assertFalse(MicHealthPolicy.shouldPickCommunicationDevice(currentDevicePresent = true))
    }

    @Test
    fun `engine teardown is refused while another service instance is alive`() {
        assertFalse(
            EngineTeardownPolicy.shouldDestroy(
                hasLiveServiceInstance = true,
                hasActiveCall = false,
                hasLiveTelecomConnection = false
            )
        )
    }

    @Test
    fun `engine teardown is refused while Telecom owns a live connection`() {
        assertFalse(
            EngineTeardownPolicy.shouldDestroy(
                hasLiveServiceInstance = false,
                hasActiveCall = false,
                hasLiveTelecomConnection = true
            )
        )
    }

    @Test
    fun `engine teardown is refused while a call is up`() {
        assertFalse(
            EngineTeardownPolicy.shouldDestroy(
                hasLiveServiceInstance = false,
                hasActiveCall = true,
                hasLiveTelecomConnection = false
            )
        )
    }

    @Test
    fun `engine teardown proceeds only when nothing is left`() {
        assertTrue(
            EngineTeardownPolicy.shouldDestroy(
                hasLiveServiceInstance = false,
                hasActiveCall = false,
                hasLiveTelecomConnection = false
            )
        )
    }

    /**
     * Log 2026-12-12 23:08:32-34: the outgoing connection existed, but it is only registered
     * after makeCall() succeeds, and the restarted SipService had not yet reached onCreate(),
     * so every other guard was false and the endpoint was deleted mid-dial.
     */
    @Test
    fun `engine teardown is refused while Telecom is still placing the call`() {
        assertFalse(
            EngineTeardownPolicy.shouldDestroy(
                hasLiveServiceInstance = false,
                hasActiveCall = false,
                hasLiveTelecomConnection = false,
                hasPendingDial = true
            )
        )
    }
}
