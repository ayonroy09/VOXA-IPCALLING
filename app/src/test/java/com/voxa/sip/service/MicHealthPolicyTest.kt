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
        alternateInputAvailable: Boolean = true,
        micProvenAlive: Boolean = false
    ) = MicHealthPolicy.decide(
        muted = muted,
        callConfirmed = confirmed,
        confirmedForMs = confirmedForMs,
        captureLevel = capture,
        outgoingLevel = outgoing,
        silentSamples = silentSamples,
        repairsDone = repairsDone,
        inAppCaptureActive = inAppCaptureActive,
        alternateInputAvailable = alternateInputAvailable,
        micProvenAlive = micProvenAlive
    )

    @Test
    fun `strong capture means the microphone never triggers a repair`() {
        val d = decide(capture = MicHealthPolicy.CAPTURE_ALIVE_MIN, silentSamples = 99)
        assertEquals(MicHealthPolicy.ACTION_NONE, d.action)
        assertEquals("mic alive", d.reason)
    }

    @Test
    fun `faint noise-floor capture with nothing transmitted is still a broken mic`() {
        // On PJSUA2's 0..100% scale, a faint unproven floor (8..15) is not speech proof.
        val d = decide(capture = 10L, outgoing = 0L, silentSamples = 99)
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
    fun `quiet listening pause with proven live capture is never disrupted`() {
        // After real speech has proven the mic alive, quiet pauses (capture=10, outgoing=10)
        // stay untouched so working calls never drop or chop.
        val d = decide(capture = 10L, outgoing = 10L, silentSamples = 99, micProvenAlive = true)
        assertEquals(MicHealthPolicy.ACTION_NONE, d.action)
        assertEquals("mic alive", d.reason)
        assertFalse(MicHealthPolicy.shouldProveMicAlive(10L, 10L, inAppCaptureActive = false))
    }

    @Test
    fun `unproven dead-HAL noise floor at 10 triggers repair instead of staying silent`() {
        // Dead HAL capture can emit an 8..15% floor when no speech has ever crossed
        // SPEECH_PROVEN_MIN (16%); until speech is proven, repair must escalate.
        val d = decide(capture = 10L, outgoing = 10L, silentSamples = MicHealthPolicy.SILENT_SAMPLES_BEFORE_REPAIR, micProvenAlive = false)
        assertEquals(MicHealthPolicy.ACTION_RECLAIM, d.action)
    }

    @Test
    fun `post-repair settle window prevents sampling immediately after rebuild`() {
        assertFalse(MicHealthPolicy.isInRepairSettleWindow(nowMs = 5_000L, lastRepairAtMs = 0L))
        assertTrue(MicHealthPolicy.isInRepairSettleWindow(nowMs = 10_105L, lastRepairAtMs = 10_000L))
        assertFalse(
            MicHealthPolicy.isInRepairSettleWindow(
                nowMs = 10_000L + MicHealthPolicy.POST_REPAIR_SETTLE_MS,
                lastRepairAtMs = 10_000L
            )
        )
    }

    /**
     * Device log 08:20:36.590: three silent samples followed by `capture=7, outgoing=7`
     * wiped `micSilentSamples = 0` and permanently marked `micProvenAlive = true`, leaving
     * the far end deaf for the rest of the call.
     */
    @Test
    fun `dead-mic noise blip does not reset silence or prove mic alive`() {
        assertFalse(MicHealthPolicy.isMicAlive(7L, 7L, inAppCaptureActive = false))
        assertFalse(MicHealthPolicy.shouldProveMicAlive(7L, 7L, inAppCaptureActive = false))
        assertFalse(MicHealthPolicy.isMicAlive(MicHealthPolicy.DEAD_FLOOR_MAX, MicHealthPolicy.DEAD_FLOOR_MAX, inAppCaptureActive = false))

        val d = decide(
            capture = 7L,
            outgoing = 7L,
            silentSamples = MicHealthPolicy.SILENT_SAMPLES_BEFORE_REPAIR,
            repairsDone = 0
        )
        assertEquals(MicHealthPolicy.ACTION_RECLAIM, d.action)

        assertTrue(
            MicHealthPolicy.shouldProveMicAlive(
                MicHealthPolicy.SPEECH_PROVEN_MIN,
                MicHealthPolicy.SPEECH_PROVEN_MIN,
                inAppCaptureActive = false
            )
        )
    }

    @Test
    fun `in-app capture that transmits speech keeps the call alive`() {
        // The fallback feeds the call while the device capture is detached, so here the
        // outgoing level (audio.rxLevel, 0..100%) is independent evidence of live voice.
        val d = decide(capture = 0L, outgoing = 24L, silentSamples = 99, inAppCaptureActive = true)
        assertEquals(MicHealthPolicy.ACTION_NONE, d.action)
    }

    @Test
    fun `in-app capture that transmits only a noise floor still escalates`() {
        val d = decide(
            capture = 0L, outgoing = 10L, silentSamples = 99,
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
    fun `system dialer calls never have their communication device torn down`() {
        assertFalse(
            MicHealthPolicy.shouldRerouteCommunicationDevice(
                forceReroute = true, isSystemDialerManaged = true,
                currentDevicePresent = true, onSpeakerOrBluetooth = false
            )
        )
        assertFalse(
            MicHealthPolicy.shouldRerouteCommunicationDevice(
                forceReroute = true, isSystemDialerManaged = true,
                currentDevicePresent = true, onSpeakerOrBluetooth = true
            )
        )
        assertTrue(
            MicHealthPolicy.shouldRerouteCommunicationDevice(
                forceReroute = true, isSystemDialerManaged = false,
                currentDevicePresent = true, onSpeakerOrBluetooth = true
            )
        )
        // Dead-mic earpiece Google Phone call is allowed to recover just like v4.6.1,
        // while Bluetooth/speaker routes stay untouched.
        assertTrue(
            MicHealthPolicy.shouldRerouteCommunicationDevice(
                forceReroute = true, isSystemDialerManaged = true,
                currentDevicePresent = true, onSpeakerOrBluetooth = false,
                micDead = true
            )
        )
        assertFalse(
            MicHealthPolicy.shouldRerouteCommunicationDevice(
                forceReroute = true, isSystemDialerManaged = true,
                currentDevicePresent = true, onSpeakerOrBluetooth = true,
                micDead = true
            )
        )
    }

    @Test
    fun `communication device is picked only for in-app calls when unset`() {
        assertTrue(MicHealthPolicy.shouldPickCommunicationDevice(currentDevicePresent = false, isSystemDialerManaged = false))
        assertFalse(MicHealthPolicy.shouldPickCommunicationDevice(currentDevicePresent = false, isSystemDialerManaged = true))
        assertTrue(MicHealthPolicy.shouldPickCommunicationDevice(currentDevicePresent = false, isSystemDialerManaged = true, micDead = true))
        assertFalse(MicHealthPolicy.shouldPickCommunicationDevice(currentDevicePresent = true, isSystemDialerManaged = false))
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
