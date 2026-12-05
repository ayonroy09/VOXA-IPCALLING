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

    /**
     * Resolves whether acoustic echo cancellation and noise suppression should be active
     * for a call. [SettingsScreen] exposes global toggles (defaulting to `true`), while
     * [com.voxa.sip.data.model.SipAccount] fields default to `false` for backward compatibility
     * and can still opt-in per account.
     */
    fun resolveAudioProcessing(
        globalEcEnabled: Boolean,
        globalNsEnabled: Boolean,
        accountEcEnabled: Boolean,
        accountNsEnabled: Boolean
    ): Pair<Boolean, Boolean> {
        val ec = globalEcEnabled || accountEcEnabled
        val ns = ec && (globalNsEnabled || accountNsEnabled)
        return ec to ns
    }

    /**
     * Computes PJSIP codec priority inside valid uint8 bounds (0..255).
     * Explicit user preference ([targetCodecId]) receives 250 so it strictly beats
     * Opus's default (235) and all lower codecs.
     */
    fun resolveCodecPriority(
        codecIdLower: String,
        targetCodecId: String,
        isEnabled: Boolean
    ): Int {
        val base = when {
            codecIdLower.contains("telephone-event") || codecIdLower.contains("telephone_event") -> 100
            codecIdLower.startsWith("opus") -> 235
            codecIdLower.startsWith("g722") -> 220
            codecIdLower.startsWith("pcma") -> 180
            codecIdLower.startsWith("pcmu") -> 170
            codecIdLower.startsWith("g729") -> 160
            codecIdLower.startsWith("gsm") -> 140
            else -> 0
        }
        if (!isEnabled) return 0
        return if (codecIdLower.startsWith(targetCodecId)) maxOf(base, 250) else base
    }
}
