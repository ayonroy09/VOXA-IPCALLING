package com.voxa.sip.service

/**
 * Pure decision logic for the in-app capture fallback: when the recorder reads digital
 * silence, a different audio source (and a re-asserted audio mode) often brings the mic
 * back, because the OS muted the current source. Unit-tested without Android.
 */
object CaptureSourcePolicy {

    /** Audio sources tried in order; indices into this list travel with the bridge. */
    val SOURCES = listOf(
        "VOICE_COMMUNICATION",// tuned for calls (7) — matches v4.6.1 default & platform AEC/AGC
        "MIC",                // MediaRecorder.AudioSource.MIC (3)
        "VOICE_RECOGNITION",  // plain main mic, no processing (6)
        "CAMCORDER"           // rear-mic path (5)
    )

    const val MAX_SILENT_CHUNKS_PER_SOURCE = 2

    enum class Action { KEEP, RESTART_NEXT_SOURCE, EXHAUSTED }

    /**
     * Whether the PJSIP device capture may be transmitted into the call media.
     *
     * Exactly one microphone source may feed a call. When the in-app fallback playlist
     * is transmitting, the device capture must stay detached: two copies of the same
     * voice, offset by the playlist's buffering latency, arrive at the far end as a
     * doubled voice or an echo.
     */
    fun mayTransmitDeviceCapture(inAppCaptureActive: Boolean): Boolean = !inAppCaptureActive

    data class Decision(val action: Action, val nextSourceIndex: Int, val reason: String)

    /**
     * @param sourceIndex        index into [SOURCES] currently recording
     * @param consecutiveSilent  consecutive fully-silent chunks from the current source
     */
    fun decide(sourceIndex: Int, consecutiveSilent: Int): Decision {
        val nextSilent = consecutiveSilent + 1
        return when {
            sourceIndex < 0 || sourceIndex >= SOURCES.size ->
                Decision(Action.EXHAUSTED, 0, "invalid source index $sourceIndex")
            nextSilent < MAX_SILENT_CHUNKS_PER_SOURCE ->
                Decision(Action.KEEP, sourceIndex, "give source ${SOURCES[sourceIndex]} another chunk")
            sourceIndex + 1 < SOURCES.size ->
                Decision(
                    Action.RESTART_NEXT_SOURCE,
                    sourceIndex + 1,
                    "silence on ${SOURCES[sourceIndex]}: restart with ${SOURCES[sourceIndex + 1]}"
                )
            else ->
                Decision(Action.EXHAUSTED, sourceIndex, "all capture sources read silence")
        }
    }
}
