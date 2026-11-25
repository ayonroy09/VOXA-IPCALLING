package com.voxa.sip.service

import org.junit.Assert.assertEquals
import org.junit.Test

class MicHealthPolicyTest {

    private fun decide(
        muted: Boolean = false,
        confirmed: Boolean = true,
        confirmedForMs: Long = 5_000L,
        capture: Long = 0L,
        outgoing: Long = 0L,
        silentSamples: Int = MicHealthPolicy.SILENT_SAMPLES_BEFORE_REPAIR,
        repairsDone: Int = 0
    ) = MicHealthPolicy.decide(
        muted = muted,
        callConfirmed = confirmed,
        confirmedForMs = confirmedForMs,
        captureLevel = capture,
        outgoingLevel = outgoing,
        silentSamples = silentSamples,
        repairsDone = repairsDone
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
    fun `far end already receiving audio means the mic path works`() {
        val d = decide(capture = 0L, outgoing = 14L, silentSamples = 99)
        assertEquals(MicHealthPolicy.ACTION_NONE, d.action)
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
}
