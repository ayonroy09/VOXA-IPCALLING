package com.voxa.sip.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureSourcePolicyTest {

    @Test
    fun `first silent chunk keeps the current source`() {
        val d = CaptureSourcePolicy.decide(sourceIndex = 0, consecutiveSilent = 0)
        assertEquals(CaptureSourcePolicy.Action.KEEP, d.action)
        assertEquals(0, d.nextSourceIndex)
    }

    @Test
    fun `second consecutive silence restarts with next source`() {
        val d = CaptureSourcePolicy.decide(sourceIndex = 0, consecutiveSilent = 1)
        assertEquals(CaptureSourcePolicy.Action.RESTART_NEXT_SOURCE, d.action)
        assertEquals(1, d.nextSourceIndex)
        assertTrue(d.reason.contains("VOICE_COMMUNICATION"))
    }

    @Test
    fun `ladder walks all four sources then reports exhausted`() {
        var idx = 0
        for (step in 1..3) {
            val d = CaptureSourcePolicy.decide(sourceIndex = idx, consecutiveSilent = 1)
            assertEquals(CaptureSourcePolicy.Action.RESTART_NEXT_SOURCE, d.action)
            idx = d.nextSourceIndex
        }
        val last = CaptureSourcePolicy.decide(sourceIndex = idx, consecutiveSilent = 1)
        assertEquals(CaptureSourcePolicy.Action.EXHAUSTED, last.action)
        assertEquals(CaptureSourcePolicy.SOURCES.size - 1, last.nextSourceIndex)
    }

    @Test
    fun `signal returning resets via caller not policy - exhausted stays on last source`() {
        val d = CaptureSourcePolicy.decide(
            sourceIndex = CaptureSourcePolicy.SOURCES.size - 1,
            consecutiveSilent = 5
        )
        assertEquals(CaptureSourcePolicy.Action.EXHAUSTED, d.action)
    }

    @Test
    fun `invalid index is exhausted not crash`() {
        val d = CaptureSourcePolicy.decide(sourceIndex = 99, consecutiveSilent = 0)
        assertEquals(CaptureSourcePolicy.Action.EXHAUSTED, d.action)
    }

    @Test
    fun `device capture may transmit only while in-app fallback is silent`() {
        assertTrue(CaptureSourcePolicy.mayTransmitDeviceCapture(inAppCaptureActive = false))
        assertTrue(!CaptureSourcePolicy.mayTransmitDeviceCapture(inAppCaptureActive = true))
    }
}
