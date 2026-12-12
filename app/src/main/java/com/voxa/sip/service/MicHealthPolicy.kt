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
    const val MAX_REPAIRS_PER_CALL = 3

    /**
     * Bridge-level scale is 0..~255. A phone whose far end hears nothing still shows a
     * faint noise floor (observed 1..35) — real speech is well above this. Capture below
     * this level is treated as silence even when non-zero.
     */
    const val CAPTURE_ALIVE_MIN = 60L

    data class Decision(val action: Int, val reason: String)

    fun decide(
        muted: Boolean,
        callConfirmed: Boolean,
        confirmedForMs: Long,
        captureLevel: Long,
        outgoingLevel: Long,
        silentSamples: Int,
        repairsDone: Int
    ): Decision {
        if (muted) return Decision(ACTION_NONE, "muted by user")
        if (!callConfirmed) return Decision(ACTION_NONE, "call not confirmed")
        if (confirmedForMs < MIN_CONFIRMED_MS) return Decision(ACTION_NONE, "settling")
        if (outgoingLevel > 0) return Decision(ACTION_NONE, "far end already receiving audio")
        if (captureLevel >= CAPTURE_ALIVE_MIN) return Decision(ACTION_NONE, "mic alive")
        if (silentSamples < SILENT_SAMPLES_BEFORE_REPAIR) {
            return Decision(ACTION_NONE, "confirming silence")
        }
        return when {
            repairsDone == 0 ->
                Decision(ACTION_RECLAIM, "silent mic: OEM audio mode took the capture path")
            repairsDone == 1 ->
                Decision(ACTION_ALT_DEVICE, "still silent after reclaim: trying another input device")
            repairsDone < MAX_REPAIRS_PER_CALL ->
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
     * Re-selecting the communication device makes the framework rebuild the communication
     * session, which hands the microphone back after the telephony HAL held it. A live
     * speaker/Bluetooth route is the user's own choice and is left alone.
     */
    fun shouldRerouteCommunicationDevice(
        forceReroute: Boolean,
        isSystemDialerManaged: Boolean,
        currentDevicePresent: Boolean,
        onSpeakerOrBluetooth: Boolean
    ): Boolean = when {
        !forceReroute -> false
        !isSystemDialerManaged -> currentDevicePresent
        else -> currentDevicePresent && !onSpeakerOrBluetooth
    }

    /**
     * Telecom does not always give the process a route — Voxa sets MODE_IN_COMMUNICATION
     * without a device, so the framework keeps whatever the telephony HAL had. Selecting
     * one hands the input back.
     */
    fun shouldPickCommunicationDevice(currentDevicePresent: Boolean): Boolean = !currentDevicePresent
}
