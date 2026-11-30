package com.voxa.sip.service

/**
 * Acoustic echo-cancellation settings for the live PJSIP sound device.
 *
 * Kept free of pjsua2 types so the values can be asserted in plain JVM unit tests.
 */
object EchoControl {

    /**
     * Echo-canceller tail in milliseconds. A phone's speaker-to-mic round trip is
     * typically 40-150 ms once the Android HAL, OpenSL/AAudio and the PJSIP jitter
     * buffer are counted, so 200 ms leaves margin without costing CPU.
     */
    const val TAIL_MS = 200L

    /**
     * PJMEDIA_ECHO_USE_NOISE_SUPPRESSOR (128) with the algorithm mask left at 0, which
     * selects the best backend the binary was built with (WebRTC AEC in the 2.18 build).
     * Naming a specific backend would fail on a build that lacks it.
     */
    const val OPTIONS = 128L

    /** The noise-suppressor flag inside [OPTIONS]: PJMEDIA_ECHO_USE_NOISE_SUPPRESSOR. */
    const val NOISE_SUPPRESSOR = 128L

    fun isConfigured(tailMs: Long = TAIL_MS, options: Long = OPTIONS): Boolean =
        tailMs > 0 && options >= 0
}
