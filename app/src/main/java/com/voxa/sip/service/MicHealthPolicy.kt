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
    const val SILENT_SAMPLES_BEFORE_REPAIR = 4
    /** After a repair the capture was just re-opened, so a floor reading needs less proof. */
    const val SILENT_SAMPLES_AFTER_REPAIR = 2
    const val MAX_REPAIRS_PER_CALL = 3

    /**
     * Bridge-level scale is 0..~255. A phone whose far end hears nothing still shows a
     * faint noise floor (observed 1..35) — real speech is well above this. Capture below
     * this level is treated as silence even when non-zero.
     */
    const val CAPTURE_ALIVE_MIN = 60L

    data class Decision(val action: Int, val reason: String)

    /**
     * Whether the microphone path is live into the conference bridge.
     *
     * When PJSIP holds a real microphone stream (with `FOREGROUND_SERVICE_TYPE_MICROPHONE`),
     * normal quiet pauses / listening periods sit at a natural low level (e.g. 15..55).
     * If `captureLevel > 0 && outgoingLevel > 0`, both AudioRecord and the bridge are
     * flowing — interrupting mid-call with `setCaptureDev(-1)`, alternate mics, or a
     * second AudioRecord destroys call audio and fights Google Phone.
     * Only genuine digital silence (`captureLevel == 0L`, or `outgoingLevel == 0L` while
     * capture is below [CAPTURE_ALIVE_MIN]) triggers recovery.
     * When in-app capture fallback is active, PJSIP's capture device is detached so only
     * speech-level outgoing signal proves the fallback is delivering voice.
     */
    fun isMicAlive(captureLevel: Long, outgoingLevel: Long, inAppCaptureActive: Boolean): Boolean =
        captureLevel >= CAPTURE_ALIVE_MIN ||
            (!inAppCaptureActive && captureLevel > 0L && outgoingLevel > 0L) ||
            (inAppCaptureActive && outgoingLevel >= CAPTURE_ALIVE_MIN)

    fun decide(
        muted: Boolean,
        callConfirmed: Boolean,
        confirmedForMs: Long,
        captureLevel: Long,
        outgoingLevel: Long,
        silentSamples: Int,
        repairsDone: Int,
        inAppCaptureActive: Boolean = false,
        alternateInputAvailable: Boolean = true
    ): Decision {
        if (muted) return Decision(ACTION_NONE, "muted by user")
        if (!callConfirmed) return Decision(ACTION_NONE, "call not confirmed")
        if (confirmedForMs < MIN_CONFIRMED_MS) return Decision(ACTION_NONE, "settling")
        if (isMicAlive(captureLevel, outgoingLevel, inAppCaptureActive)) {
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
     * Never clear/re-select the communication device while Google Phone / Telecom owns
     * the call route (`isSystemDialerManaged == true`), otherwise earpiece/speaker/BT
     * routing is torn down mid-call. Only in-app calls re-assert a stuck HAL route.
     */
    fun shouldRerouteCommunicationDevice(
        forceReroute: Boolean,
        isSystemDialerManaged: Boolean,
        currentDevicePresent: Boolean,
        onSpeakerOrBluetooth: Boolean
    ): Boolean = !isSystemDialerManaged && forceReroute && currentDevicePresent

    /**
     * For in-app calls when no communication device is selected yet, pick the wanted
     * route so the HAL moves out of telephony mode. Never overrides Telecom-managed calls.
     */
    fun shouldPickCommunicationDevice(
        currentDevicePresent: Boolean,
        isSystemDialerManaged: Boolean = false
    ): Boolean = !isSystemDialerManaged && !currentDevicePresent
}
