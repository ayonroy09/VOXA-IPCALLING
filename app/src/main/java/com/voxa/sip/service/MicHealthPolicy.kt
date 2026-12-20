package com.voxa.sip.service

/**
 * Decides what to do when a call is up but the microphone delivers digital silence.
 *
 * Pure logic (no Android, no PJSIP) so the repair ladder can be unit-tested. The
 * in-call watchdog feeds it live level readings taken from the conference bridge:
 *
 *  - [captureLevel]  microphone -> bridge. A working mic always reports a non-zero
 *                    noise floor; exact zeros mean the OS is handing us silence
 *                    (the telephony HAL owns the mic while an OEM build believes a
 *                    cellular call is in progress).
 *  - [outgoingLevel] bridge -> far end. Non-zero means the other party is already
 *                    receiving our audio, so no repair is needed.
 */
internal object MicHealthPolicy {

    const val ACTION_NONE = 0
    /** Re-assert mode/focus/communication device, then reopen the PJSIP sound device. */
    const val ACTION_RECLAIM = 1
    /** The auto-selected capture device is dead on this build: try another input. */
    const val ACTION_ALT_DEVICE = 2
    /** Bypass PJSIP's capture device: feed the call from Voxa's own AudioRecord. */
    const val ACTION_IN_APP_CAPTURE = 3
    const val ACTION_GIVE_UP = 4

    const val MIN_CONFIRMED_MS = 1_200L
    const val SILENT_SAMPLES_BEFORE_REPAIR = 3
    /** After a repair the capture was just re-opened, so a floor reading needs less proof. */
    const val SILENT_SAMPLES_AFTER_REPAIR = 2
    const val MAX_REPAIRS_PER_CALL = 3

    /**
     * Bridge-level scale is 0..100 (PJSUA2 `AudioMedia.getRxLevel()`/`getTxLevel()` compute
     * `level * 100 / 255`). A phone whose far end hears nothing can still emit a tiny
     * resampler/DC blip (e.g. `1..7`) amidst zeros — treat `<= 7` as dead HAL silence while
     * allowing real ambient room pauses (`>= 8`) to avoid churn once speech is proven.
     */
    const val DEAD_FLOOR_MAX = 7L
    /** Clear speech-level energy (0..100%) required before permanently proving the mic path alive. */
    const val SPEECH_PROVEN_MIN = 16L
    /** Strong live capture threshold (0..100%). */
    const val CAPTURE_ALIVE_MIN = 25L
    /** Wait after a capture rebuild or in-app switch before counting silent samples against it. */
    const val POST_REPAIR_SETTLE_MS = 2_200L

    data class Decision(val action: Int, val reason: String)

    /**
     * Whether the microphone path is live into the conference bridge.
     *
     * When PJSIP holds a real microphone stream (with `FOREGROUND_SERVICE_TYPE_MICROPHONE`),
     * normal quiet pauses / listening periods sit at a natural low level (e.g. 15..55).
     * If `captureLevel > DEAD_FLOOR_MAX && outgoingLevel > DEAD_FLOOR_MAX`, both AudioRecord
     * and the bridge are flowing — interrupting mid-call destroys call audio and fights
     * Google Phone. Tiny blips `<= DEAD_FLOOR_MAX` (such as DC/resampler `capture=7`) amidst
     * dead frames MUST NOT reset silence counters or disable recovery.
     * When in-app capture fallback is active, PJSIP's capture device is detached so only
     * speech-level outgoing signal proves the fallback is delivering voice.
     */
    fun isMicAlive(
        captureLevel: Long,
        outgoingLevel: Long,
        inAppCaptureActive: Boolean,
        micProvenAlive: Boolean = true
    ): Boolean = when {
        captureLevel >= CAPTURE_ALIVE_MIN -> true
        inAppCaptureActive -> outgoingLevel >= SPEECH_PROVEN_MIN
        !micProvenAlive -> captureLevel >= SPEECH_PROVEN_MIN
        else -> captureLevel > DEAD_FLOOR_MAX && outgoingLevel > DEAD_FLOOR_MAX
    }

    /**
     * Returns true only when observed energy is high enough to mark the call's mic as proven
     * alive, skipping aggressive rebuilds. Transient floor blips keep health checks active.
     */
    fun shouldProveMicAlive(
        captureLevel: Long,
        outgoingLevel: Long,
        inAppCaptureActive: Boolean
    ): Boolean =
        captureLevel >= SPEECH_PROVEN_MIN ||
            (inAppCaptureActive && outgoingLevel >= SPEECH_PROVEN_MIN)

    /** True while a recent capture rebuild or fallback switch is still settling. */
    fun isInRepairSettleWindow(nowMs: Long, lastRepairAtMs: Long): Boolean =
        lastRepairAtMs > 0L && nowMs - lastRepairAtMs < POST_REPAIR_SETTLE_MS

    fun decide(
        muted: Boolean,
        callConfirmed: Boolean,
        confirmedForMs: Long,
        captureLevel: Long,
        outgoingLevel: Long,
        silentSamples: Int,
        repairsDone: Int,
        inAppCaptureActive: Boolean = false,
        alternateInputAvailable: Boolean = true,
        micProvenAlive: Boolean = false
    ): Decision {
        if (muted) return Decision(ACTION_NONE, "muted by user")
        if (!callConfirmed) return Decision(ACTION_NONE, "call not confirmed")
        if (confirmedForMs < MIN_CONFIRMED_MS) return Decision(ACTION_NONE, "settling")
        if (isMicAlive(captureLevel, outgoingLevel, inAppCaptureActive, micProvenAlive)) {
            return Decision(ACTION_NONE, "mic alive")
        }
        val needed = if (repairsDone == 0) SILENT_SAMPLES_BEFORE_REPAIR else SILENT_SAMPLES_AFTER_REPAIR
        if (silentSamples < needed) {
            return Decision(ACTION_NONE, "confirming silence")
        }
        return when {
            repairsDone == 0 ->
                Decision(ACTION_RECLAIM, "silent mic: OEM audio mode took the capture path")
            // A phone with one input device cannot gain anything from re-opening the same
            // device: go straight to the source that bypasses PJSIP's capture path.
            repairsDone == 1 && alternateInputAvailable ->
                Decision(ACTION_ALT_DEVICE, "still silent after reclaim: trying another input device")
            !inAppCaptureActive && repairsDone < MAX_REPAIRS_PER_CALL ->
                Decision(ACTION_IN_APP_CAPTURE, "still silent: bypassing device capture with Voxa's own recorder")
            else ->
                Decision(ACTION_GIVE_UP, "mic silent after all repairs")
        }
    }

    /**
     * True when a Google Phone / Telecom managed call may run the repair ladder.
     *
     * Skipping every rung for those calls left the far end silent with no recovery: after
     * CONNECT Telecom can take the input, and nothing else hands it back.
     */
    fun shouldRepairSystemDialerCall(isSystemDialerManaged: Boolean, micProvenAlive: Boolean): Boolean =
        !isSystemDialerManaged || !micProvenAlive

    /**
     * An OS-level microphone mute silences TX even when the user never muted the call, so
     * it has to be cleared regardless of who owns the call UI.
     */
    fun shouldClearOsMicMute(userMuted: Boolean, osMicMuted: Boolean): Boolean =
        !userMuted && osMicMuted

    /**
     * Normally avoid tearing down the communication device while Google Phone / Telecom owns
     * a live route (`isSystemDialerManaged == true`). However, when the microphone is digitally
     * dead on earpiece (`micDead && !onSpeakerOrBluetooth`), re-selecting the communication
     * device clears wedged Samsung/OEM HAL sessions just as `v4.6.1` did.
     */
    fun shouldRerouteCommunicationDevice(
        forceReroute: Boolean,
        isSystemDialerManaged: Boolean,
        currentDevicePresent: Boolean,
        onSpeakerOrBluetooth: Boolean,
        micDead: Boolean = false
    ): Boolean =
        forceReroute && currentDevicePresent &&
            (!isSystemDialerManaged || (micDead && !onSpeakerOrBluetooth))

    /**
     * When no communication device is selected yet, pick the wanted route for self-managed
     * calls, or for system-managed calls whose microphone is dead and orphaned without a device.
     */
    fun shouldPickCommunicationDevice(
        currentDevicePresent: Boolean,
        isSystemDialerManaged: Boolean = false,
        micDead: Boolean = false
    ): Boolean = !currentDevicePresent && (!isSystemDialerManaged || micDead)
}
