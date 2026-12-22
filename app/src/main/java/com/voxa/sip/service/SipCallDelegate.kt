package com.voxa.sip.service

import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.voxa.sip.data.model.AudioDeviceMode
import com.voxa.sip.data.model.CallDirection
import com.voxa.sip.data.model.CallSession
import com.voxa.sip.data.model.CallState
import com.voxa.sip.util.DeviceUtil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.pjsip.pjsua2.*

/**
 * PJSIP Call callback delegate.
 * Extracted from [SipEngine] inner class to top-level.
 */
class SipCallDelegate(
    acct: Account,
    callId: Int = -1,
    private val callMap: MutableMap<Int, SipCallDelegate>,
    private val _callSession: MutableStateFlow<CallSession?>,
    private val audioManager: AudioManager,
    private val endpoint: () -> Endpoint?,
    private val log: (String, Boolean) -> Unit
) : Call(acct, callId) {

    private var _isDeleteScheduled = false
    private val isNativelyDeleted = java.util.concurrent.atomic.AtomicBoolean(false)
    private val disconnectCleanedUp = java.util.concurrent.atomic.AtomicBoolean(false)
    private var ecEnforcedForCallId = -1
    private var mediaDumpScheduled = false
    private var audioWatchdogActive = false
    // Microphone health, tracked per call (see checkMicHealth()).
    private var confirmedAtMs = 0L
    private var micSilentSamples = 0
    private var micRepairsDone = 0
    private var micReclaims = 0
    private var micProbeInFlight = false
    private var micProvenAlive = false
    private var micGiveUpLogged = false
    @Volatile private var lastObservedCaptureLevel = 0L
    private var watchdogTicks = 0
    private var lastReclaimAtMs = 0L
    private var lastRepairAtMs = 0L
    // Last codec detected for this call — used to avoid redundant state updates.
    private var detectedCodec: String? = null

    private val mainHandler = Handler(Looper.getMainLooper())

    /**
     * Samsung OneUI Telecom flips the device into the cellular "SIM CALL" audio mode
     * the moment a connection becomes ACTIVE (logcat: "Audio focus entering SIM CALL state").
     * In that mode the telephony HAL owns the microphone and our OpenSL capture reads
     * digital silence, so the far end hears nothing (DTMF still passes since it bypasses
     * the mic). This watchdog reclaims the audio path for VoIP for the duration of the call.
     */
    private val audioWatchdog = object : Runnable {
        override fun run() {
            if (!audioWatchdogActive) return
            try {
                val session = _callSession.value
                // Never hijack MODE_RINGTONE or run mic reclaim before the call is CONFIRMED.
                if (session == null || session.state != CallState.CONFIRMED) {
                    if (audioWatchdogActive) mainHandler.postDelayed(this, 700L)
                    return
                }
                val drifted = audioManager.mode != AudioManager.MODE_IN_COMMUNICATION
                val canRepair = MicHealthPolicy.shouldRepairSystemDialerCall(
                    isSystemDialerManaged = session?.isSystemDialerManaged == true,
                    micProvenAlive = micProvenAlive
                )
                if (drifted && canRepair) {
                    log("AUDIO WATCHDOG: mode was ${audioManager.mode}, reclaiming VoIP capture path", false)
                    SipEngine.audioRouter?.reclaimVoipCapture(
                        forceReroute = false,
                        micDead = lastObservedCaptureLevel <= MicHealthPolicy.DEAD_FLOOR_MAX
                    )
                }
                if (MicHealthPolicy.shouldClearOsMicMute(
                        userMuted = session?.isMuted == true,
                        osMicMuted = audioManager.isMicrophoneMute
                    )
                ) {
                    audioManager.isMicrophoneMute = false
                    log("AUDIO WATCHDOG: cleared microphone mute", false)
                }
                val liveCallId = session?.callId ?: -1
                val now = SystemClock.elapsedRealtime()
                if (drifted && canRepair && liveCallId >= 0 &&
                    micReclaims < MicHealthPolicy.MAX_REPAIRS_PER_CALL &&
                    now - lastReclaimAtMs > 3_000L
                ) {
                    // The AudioRecord opened while the telephony HAL owned the mic keeps
                    // returning zeros even after the mode is restored, so a fresh open
                    // is required — not just a mode write.
                    micReclaims++
                    lastReclaimAtMs = now
                    reclaimAndReopen(liveCallId, alternateDevice = false, tag = "MIC RECLAIM #$micReclaims")
                }
                watchdogTicks++
                // Probe every 1.4s until speech proves capture live, then back off to 2.1s.
                val checkEveryTicks = if (micProvenAlive) 3 else 2
                if (session != null && session.state == CallState.CONFIRMED && watchdogTicks % checkEveryTicks == 0) {
                    checkMicHealth(session)
                }
            } catch (e: Throwable) {
                log("audio watchdog error: ${e.message}", true)
            }
            if (audioWatchdogActive) mainHandler.postDelayed(this, 700L)
        }
    }

    /**
     * Tears the OEM's cellular routing off the audio path and rebuilds it for VoIP:
     * a brief MODE_NORMAL makes the audio policy drop the "SIM CALL" session, then
     * mode, focus and the communication device are re-asserted and PJSIP re-opens its
     * capture device. Only used while repairing a call that already lost the mic.
     */
    private fun isDeadCaptureForRecovery(): Boolean =
        (!micProvenAlive && lastObservedCaptureLevel < MicHealthPolicy.SPEECH_PROVEN_MIN) ||
            lastObservedCaptureLevel <= MicHealthPolicy.DEAD_FLOOR_MAX

    private fun isOnSpeakerOrActiveBluetooth(session: CallSession?): Boolean {
        if (session?.isSpeaker == true) return true
        if (SipEngine.confirmedAudioRoute.value == AudioDeviceMode.BLUETOOTH) return true
        return SipEngine.audioRouter?.isBluetoothCommunicationActive() == true
    }

    private fun reclaimAndReopen(callId: Int, alternateDevice: Boolean, tag: String) {
        val session = _callSession.value
        val isSystemManaged = session?.isSystemDialerManaged == true
        val micDead = isDeadCaptureForRecovery()
        val onSpeakerOrBt = isOnSpeakerOrActiveBluetooth(session)
        val allowModeReset = !isSystemManaged || (micDead && !onSpeakerOrBt)
        if (allowModeReset) {
            audioManager.mode = AudioManager.MODE_NORMAL
        }
        mainHandler.postDelayed({
            val routeChanged = SipEngine.audioRouter?.reclaimVoipCapture(
                forceReroute = allowModeReset,
                micDead = micDead
            ) == true
            val reopen = {
                lastRepairAtMs = SystemClock.elapsedRealtime()
                SipEngine.repairCallAudio(callId, alternateCaptureDevice = alternateDevice) { outcome ->
                    lastRepairAtMs = SystemClock.elapsedRealtime()
                    log("$tag: $outcome", false)
                }
            }
            if (routeChanged) {
                // Allow async AudioPolicyManager setCommunicationDevice() transition to
                // finish before PJSIP opens a fresh AudioRecord.
                mainHandler.postDelayed(reopen, 150L)
            } else {
                reopen()
            }
        }, if (allowModeReset) 150L else 0L)
    }

    /** Starts Voxa's own AudioRecord feeding the call, bypassing the device capture path. */
    private fun startInAppCapture(callId: Int) {
        mainHandler.post {
            SipEngine.startInAppCaptureFallbackStatic(callId) { outcome ->
                log("IN-APP CAPTURE: $outcome", false)
            }
        }
    }
    /**
     * Rebuilds the capture path once if four seconds after CONFIRMED the microphone has
     * never reported any signal. Purely level-driven detection cannot fire when the OS
     * silences a working capture via platform noise suppression, so this guarantees the
     * input is re-opened at least once per call before the ladder gives up. Google Phone
     * calls are included: after CONNECT Telecom can take the input, and this rebuild is
     * what hands it back.
     */
    private fun ensureMicPathRebuilt(callId: Int) {
        val live = _callSession.value ?: return
        if (live.callId != callId || live.state != CallState.CONFIRMED || live.isMuted) return
        val micDead = isDeadCaptureForRecovery()
        val onSpeakerOrBt = isOnSpeakerOrActiveBluetooth(live)
        if (live.isSystemDialerManaged &&
            audioManager.mode == AudioManager.MODE_IN_COMMUNICATION &&
            (!micDead || onSpeakerOrBt)
        ) return
        if (micProvenAlive || micRepairsDone > 0 || micReclaims > 0) return
        micReclaims++
        // Count the rebuild as the first rung so the level-driven ladder does not
        // repeat the same reopen and moves straight to another input device.
        micRepairsDone++
        micSilentSamples = 0
        val now = SystemClock.elapsedRealtime()
        lastReclaimAtMs = now
        lastRepairAtMs = now
        log("MIC WATCHDOG: capture still dead ($lastObservedCaptureLevel, proven=$micProvenAlive) after CONFIRMED — rebuilding VoIP audio path", true)
        reclaimAndReopen(callId, alternateDevice = false, tag = "MIC REBUILD")
    }

    /**
     * Verifies the microphone against real bridge levels instead of assuming it works.
     *
     * A working capture path always carries a non-zero noise floor; exact zeros on a
     * confirmed, unmuted call mean the OS is feeding this app silence. The repair
     * ladder then re-opens the input, falling back to another capture device.
     */
    private fun checkMicHealth(session: CallSession) {
        if (micProbeInFlight || session.isMuted || confirmedAtMs == 0L) return
        micProbeInFlight = true
        val callId = session.callId
        SipEngine.probeCallAudioLevels(callId) { levels ->
            micProbeInFlight = false
            val live = _callSession.value
            if (live == null || live.callId != callId || live.state != CallState.CONFIRMED) {
                return@probeCallAudioLevels
            }
            if (levels == null) return@probeCallAudioLevels
            lastObservedCaptureLevel = levels.captureLevel
            val captureAlive = levels.captureLevel >= MicHealthPolicy.CAPTURE_ALIVE_MIN
            val micAlive = MicHealthPolicy.isMicAlive(
                captureLevel = levels.captureLevel,
                outgoingLevel = levels.outgoingLevel,
                inAppCaptureActive = SipEngine.isInAppCaptureActive,
                micProvenAlive = micProvenAlive
            )
            if (captureAlive && SipEngine.isInAppCaptureActive) {
                // The device microphone is delivering real audio while the in-app
                // fallback feeds the call. Hand the mic back so the far end hears ONE
                // source, and forget the persisted verdict that engaged the fallback.
                log(
                    "MIC HEALTH: device capture is live (capture=${levels.captureLevel}) — " +
                        "releasing in-app fallback, far end will hear a single source",
                    false
                )
                micProvenAlive = true
                micSilentSamples = 0
                SipEngine.stopInAppCaptureFallback()
                SipEngine.clearDeviceCaptureBrokenFlag()
                return@probeCallAudioLevels
            }
            if (micAlive) {
                val provenNow = MicHealthPolicy.shouldProveMicAlive(
                    captureLevel = levels.captureLevel,
                    outgoingLevel = levels.outgoingLevel,
                    inAppCaptureActive = SipEngine.isInAppCaptureActive
                )
                if (provenNow) {
                    micProvenAlive = true
                }
                if (micSilentSamples > 0) {
                    log(
                        "MIC HEALTH: mic is back (capture=${levels.captureLevel}, " +
                            "outgoing=${levels.outgoingLevel}, inApp=${SipEngine.isInAppCaptureActive}, proven=$micProvenAlive)",
                        false
                    )
                }
                micSilentSamples = 0
                return@probeCallAudioLevels
            }
            val nowMs = SystemClock.elapsedRealtime()
            if (MicHealthPolicy.isInRepairSettleWindow(nowMs, lastRepairAtMs)) {
                return@probeCallAudioLevels
            }
            // capture 1..CAPTURE_ALIVE_MIN-1 is a noise floor from a dead capture path
            // (observed on phones whose far end hears nothing): keep escalating.
            micSilentSamples++
            log(
                "MIC HEALTH: faint capture only (capture=${levels.captureLevel}, " +
                    "outgoing=${levels.outgoingLevel}, remote=${levels.remoteLevel}, " +
                    "inApp=${SipEngine.isInAppCaptureActive}) — sample $micSilentSamples",
                true
            )
            val decision = MicHealthPolicy.decide(
                muted = live.isMuted,
                callConfirmed = true,
                confirmedForMs = nowMs - confirmedAtMs,
                captureLevel = levels.captureLevel,
                outgoingLevel = levels.outgoingLevel,
                silentSamples = micSilentSamples,
                repairsDone = micRepairsDone,
                inAppCaptureActive = SipEngine.isInAppCaptureActive,
                alternateInputAvailable = SipEngine.hasAlternateCaptureDevice,
                micProvenAlive = micProvenAlive
            )
            when (decision.action) {
                MicHealthPolicy.ACTION_RECLAIM, MicHealthPolicy.ACTION_ALT_DEVICE -> {
                    val alternate = decision.action == MicHealthPolicy.ACTION_ALT_DEVICE
                    micRepairsDone++
                    micSilentSamples = 0
                    lastRepairAtMs = nowMs
                    log(
                        "MIC REPAIR #$micRepairsDone: ${decision.reason} " +
                            "(capture=${levels.captureLevel}, outgoing=${levels.outgoingLevel}, " +
                            "remote=${levels.remoteLevel}, device=${levels.captureDeviceName})",
                        true
                    )
                    reclaimAndReopen(callId, alternateDevice = alternate, tag = "MIC REPAIR #$micRepairsDone")
                }
                MicHealthPolicy.ACTION_IN_APP_CAPTURE -> {
                    micRepairsDone++
                    micSilentSamples = 0
                    lastRepairAtMs = nowMs
                    log(
                        "MIC REPAIR #$micRepairsDone: ${decision.reason} — starting in-app capture",
                        true
                    )
                    startInAppCapture(callId)                }
                MicHealthPolicy.ACTION_GIVE_UP -> {
                    if (!micGiveUpLogged) {
                        micGiveUpLogged = true
                        log(
                            "MIC REPAIR: giving up — microphone still silent after " +
                                "$micRepairsDone repairs. Send this log.",
                            true
                        )
                    }
                }
            }
        }
    }

    private fun startAudioWatchdog() {
        if (audioWatchdogActive) return
        audioWatchdogActive = true
        watchdogTicks = 0
        micSilentSamples = 0
        micRepairsDone = 0
        micReclaims = 0
        micGiveUpLogged = false
        micProvenAlive = false
        lastObservedCaptureLevel = 0L
        lastReclaimAtMs = 0L
        lastRepairAtMs = 0L
        log("AUDIO WATCHDOG: started", false)
        mainHandler.post(audioWatchdog)
    }

    private fun safeStatusCode(ci: org.pjsip.pjsua2.CallInfo): Int {
        return try {
            ci.lastStatusCode
        } catch (e: Throwable) {
            0
        }
    }

    private fun stopAudioWatchdog() {
        if (!audioWatchdogActive) return
        audioWatchdogActive = false
        mainHandler.removeCallbacks(audioWatchdog)
        confirmedAtMs = 0L
        micSilentSamples = 0
        micRepairsDone = 0
        micReclaims = 0
        micProbeInFlight = false
        log("AUDIO WATCHDOG: stopped", false)
    }

    /**
     * Null the session after a short delay so the user hears the busy tone or a
     * remote announcement before the screen closes (Busy 486 / Request Terminated 487
     * gets 2s, everything else 500ms). Registers a grace deadline on SipEngine so the
     * 1s stale-session watchdog in the ViewModel does not preempt the hold. The
     * callId re-check ensures a pending null from an earlier call can never close a
     * newer call's session.
     */
    private fun scheduleSessionNull(callId: Int, statusCode: Int) {
        val isBusy = statusCode == 486 || statusCode == 487
        val delayMs = if (isBusy) 2000L else 500L
        SipEngine.beginDisconnectHold(delayMs)
        mainHandler.postDelayed({
            SipEngine.disconnectGraceUntilMs = 0L
            // Only null if the current session still belongs to this call.
            if (_callSession.value?.callId == callId) {
                _callSession.value = null
                log("scheduleSessionNull: callId=$callId session nulled after ${delayMs}ms", false)
            }
        }, delayMs)
    }

    /**
     * Schedules the optional 2s-delayed native delete once and only once, no matter
     * which callback (onCallState or onCallTsxState) observes the disconnect first.
     * Without this, a disconnect seen only by onCallTsxState (e.g. remote BYE where
     * onCallState's info() throws) would never free the native Call object — and a
     * second lifecycle would clone the same dialog.
     */
    /**
     * Thread-safe, idempotent native Call deletion. Must be called on a PJSIP-registered
     * thread while holding [SipEngine.pjsipLock]. Prevents double-delete SIGSEGV crashes.
     */
    internal fun safeDeleteLocked() {
        if (!isNativelyDeleted.compareAndSet(false, true)) return
        try {
            delete()
        } catch (e: Throwable) {
            log("safeDeleteLocked: delete threw: ${e.message}", true)
        }
    }

    internal fun scheduleNativeDelete(callId: Int) {
        if (_isDeleteScheduled) return
        _isDeleteScheduled = true
        val callToDelete = this
        mainHandler.postDelayed({
            SipEngine.runOnPjsipThread {
                try {
                    val ep = SipEngine.endpoint
                    if (ep == null) {
                        log("DELAYED DELETE: endpoint already destroyed — skipping native delete for callId=$callId", false)
                        return@runOnPjsipThread
                    }
                    SipEngine.registerCurrentThreadEx()
                    synchronized(SipEngine.pjsipLock) {
                        callToDelete.safeDeleteLocked()
                        log("DELAYED DELETE: native call $callId deleted", false)
                    }
                } catch (e: Throwable) {
                    Log.e("SipEngine", "Failed to delete call on PJSIP thread", e)
                }
            }
        }, 2000L)
    }

    override fun onCallState(prm: OnCallStateParam) {
        synchronized(SipEngine.pjsipLock) {
            onCallStateLocked(prm)
        }
    }

    private fun onCallStateLocked(prm: OnCallStateParam) {
        val currentCallId = try {
            getId()
        } catch (e: Throwable) {
            val mappedId = callMap.entries.firstOrNull { it.value === this }?.key
            log("ONCALLSTATE ENTRY: getId() failed (mappedId=$mappedId): ${e.message}", true)
            if (mappedId != null) {
                cleanupOnDisconnectLocked(mappedId, 0, e.message, sourceTag = "ONCALLSTATE(getIdFail)")
            }
            return
        }
        @Suppress("DEPRECATION")
        val threadInfo = "${Thread.currentThread().name}[${Thread.currentThread().id}]"
        log("ONCALLSTATE ENTRY: callId=$currentCallId thread=$threadInfo session=${_callSession.value?.callId}/${_callSession.value?.state} callMapSize=${callMap.size} callMapHasId=${callMap.containsKey(currentCallId)}", false)
        try {

            val ci = try { info } catch (e: Throwable) {
                log("Failed to get call info for call $currentCallId: ${e.message}", true)
                // Don't aggressively clean up here — info() often throws during
                // remote BYE processing because the call is mid-destruction.
                // Let onCallTsxState handle the cleanup after SIP transaction completes.
                log("ONCALLSTATE: info() threw, deferring cleanup to onCallTsxState", false)
                return
            }

            if (ci == null) {
                log("Call info is null for call $currentCallId", true)
                // Same as above: defer to onCallTsxState
                log("ONCALLSTATE: ci is null, deferring cleanup to onCallTsxState", false)
                return
            }

            log("Call $currentCallId state changed to ${ci.stateText} (code=${safeStatusCode(ci)}, reason=${ci.lastReason})", false)
            val newState = when (ci.state) {
                pjsip_inv_state.PJSIP_INV_STATE_CALLING -> CallState.CALLING
                pjsip_inv_state.PJSIP_INV_STATE_INCOMING -> CallState.INCOMING
                pjsip_inv_state.PJSIP_INV_STATE_EARLY -> CallState.EARLY
                pjsip_inv_state.PJSIP_INV_STATE_CONNECTING -> CallState.CONNECTING
                pjsip_inv_state.PJSIP_INV_STATE_CONFIRMED -> CallState.CONFIRMED
                pjsip_inv_state.PJSIP_INV_STATE_DISCONNECTED,
                pjsip_inv_state.PJSIP_INV_STATE_NULL -> CallState.DISCONNECTED
                else -> CallState.IDLE
            }

            if (newState == CallState.DISCONNECTED || newState == CallState.IDLE) {
                val statusCode = safeStatusCode(ci)
                val statusReason = ci.lastReason
                log("ONCALLSTATE DISCONNECT BLOCK: callId=$currentCallId state=$newState code=$statusCode reason=$statusReason", false)
                cleanupOnDisconnectLocked(currentCallId, statusCode, statusReason, sourceTag = "ONCALLSTATE")
            } else {
                log("ONCALLSTATE ELSE: callId=$currentCallId newState=$newState sessionBefore=${_callSession.value?.state}", false)
                if (_callSession.value != null) {
                    _callSession.value = _callSession.value?.copy(state = newState, callId = currentCallId)
                    log("ONCALLSTATE ELSE: callId=$currentCallId sessionAfter=${_callSession.value?.state}", false)
                }

                // The media-dump diagnostic is a debug-only tool that records mic/TX
                // probes and samples levels 6s after the call goes CONFIRMED.
                //
                // It MUST NOT run in production:
                //  * It calls native `this.dump()` on the Main thread and then blocks the
                //    Main thread for ~7s (300ms + 12 x 500ms sleeps). Blocking the Main
                //    thread for that long after a call triggers an ANR ("app isn't
                //    responding") and the process gets stopped — exactly the
                //    "stops after making a call" symptom.
                //  * It touches the native Call after the call may have disconnected and
                //    been deleted, which can SIGSEGV the process.
                //
                // So: gate it to debug builds, run it on a background thread, and bail
                // out as soon as the call is no longer active.
                if (newState == CallState.CONFIRMED && !mediaDumpScheduled && com.voxa.sip.BuildConfig.DEBUG
                        && System.getProperty("voxa.mediaDump") == "1") {
                    mediaDumpScheduled = true
                    log("ONCALLSTATE CONFIRMED: scheduling media dump in 6s (debug only; voxa.mediaDump=1)", false)
                    val dumpCall = this
                    val dumpCallId = currentCallId
                    CoroutineScope(Dispatchers.IO).launch {
                        try {
                            delay(6000)
                            // Only proceed if the call is still live; otherwise the native
                            // Call has already been deleted and touching it would crash.
                            if (!callMap.containsKey(dumpCallId)) {
                                log("MEDIA DUMP: call $dumpCallId already disconnected — skipping", false)
                                return@launch
                            }
                            if (SipEngine.endpoint == null) {
                                log("MEDIA DUMP: endpoint already destroyed — skipping", false)
                                return@launch
                            }
                            // The dump touches native pjsua2 objects from a coroutine
                            // thread. It MUST be serialized with everything else that
                            // touches pjsua2 (worker callbacks are guarded by the same
                            // monitor), otherwise it races the SIP worker and aborts the
                            // process with a pj_mutex_unlock assertion.
                            synchronized(SipEngine.pjsipLock) {
                                SipEngine.registerCurrentThreadEx()
                                log("=== MEDIA DUMP (6s post-CONFIRMED) callId=$dumpCallId ===", false)
                                val dump = try { dumpCall.dump(true, "") } catch (e: Throwable) { "call dump failed: ${e.message}" }
                                dump.split('\n').forEach { line -> log(line, false) }
                                Thread.sleep(300)
                                log("=== MIC VS TX LEVELS (sample every 500ms while speaking) ===", false)
                                val capMedia = try { SipEngine.endpoint?.audDevManager()?.captureDevMedia } catch (e: Throwable) { null }
                                // The call's own media carries outgoing audio; sampling the
                                // playback device here measures our listening level instead.
                                val callMedia = try {
                                    val ci = dumpCall.info
                                    var found: org.pjsip.pjsua2.AudioMedia? = null
                                    for (i in 0 until ci.media.size) {
                                        val mi = ci.media.get(i)
                                        if (mi.type != org.pjsip.pjsua2.pjmedia_type.PJMEDIA_TYPE_AUDIO) continue
                                        if (mi.status != org.pjsip.pjsua2.pjsua_call_media_status.PJSUA_CALL_MEDIA_ACTIVE) continue
                                        found = org.pjsip.pjsua2.AudioMedia.typecastFromMedia(dumpCall.getMedia(mi.index))
                                        break
                                    }
                                    found
                                } catch (e: Throwable) { null }
                                var recMic: org.pjsip.pjsua2.AudioMediaRecorder? = null
                                var recTx: org.pjsip.pjsua2.AudioMediaRecorder? = null
                                try {
                                    val probeDir = SipEngine.probeDir()
                                    if (probeDir != null) {
                                        recMic = org.pjsip.pjsua2.AudioMediaRecorder().also { it.createRecorder(java.io.File(probeDir, "probe_mic.wav").absolutePath) }
                                        recTx = org.pjsip.pjsua2.AudioMediaRecorder().also { it.createRecorder(java.io.File(probeDir, "probe_tx.wav").absolutePath) }
                                        capMedia?.startTransmit(recMic)
                                        callMedia?.startTransmit(recTx)
                                        log("PROBE: recording mic+tx to ${probeDir.absolutePath}", false)
                                    } else {
                                        log("PROBE: probeDir unavailable", false)
                                    }
                                } catch (e: Throwable) {
                                    log("PROBE: recorder setup failed: ${e.message}", true)
                                }
                                if (capMedia != null || callMedia != null) {
                                    repeat(12) { i ->
                                        if (!callMap.containsKey(dumpCallId)) {
                                            log("MEDIA DUMP: call $dumpCallId ended mid-sampling — stopping", false)
                                            return@synchronized
                                        }
                                        try {
                                            val capMic = capMedia?.getTxLevel() ?: -1
                                            val callTx = callMedia?.getRxLevel() ?: -1
                                            val callRx = callMedia?.getTxLevel() ?: -1
                                            log("LEVELS[$i]: mic=$capMic callTx=$callTx callRx=$callRx", false)
                                        } catch (e: Throwable) {
                                            log("level sample $i failed: ${e.message}", true)
                                        }
                                        try { Thread.sleep(500) } catch (e: InterruptedException) { /* ignore */ }
                                    }
                                } else {
                                    log("LEVELS: could not obtain capture or call media", false)
                                }
                                try {
                                    recMic?.let { r ->
                                        try { capMedia?.stopTransmit(r) } catch (e: Throwable) {}
                                        r.delete()
                                    }
                                    recTx?.let { r ->
                                        try { callMedia?.stopTransmit(r) } catch (e: Throwable) {}
                                        r.delete()
                                    }
                                    log("PROBE: cleaned up recorders", false)
                                } catch (e: Throwable) {
                                    log("PROBE: cleanup failed: ${e.message}", true)
                                }
                            }
                        } catch (e: Throwable) {
                            log("media dump failed: ${e.message}", true)
                        }
                    }
                }

                if (newState == CallState.CONFIRMED && !audioWatchdogActive) {
                    startAudioWatchdog()
                }

                // Notify Telecom before promoting foreground type / restarting capture on
                // CONFIRMED so Android 14+ sees the active Telecom connection when granting
                // microphone eligibility and so any Telecom HAL transition settles first.
                SipConnectionService.getConnection(currentCallId)?.let { conn ->
                    try {
                        when (newState) {
                            CallState.CONFIRMED -> conn.markConfirmedWithHold()
                            // In Android Telecom, setRinging() is EXCLUSIVELY for incoming calls.
                            // Outgoing calls receiving SIP 180/183 (EARLY) must stay in DIALING state;
                            // calling setRinging() on an outgoing call confuses Google Phone into
                            // treating it like an incoming ringing call.
                            CallState.EARLY -> if (_callSession.value?.direction == CallDirection.OUTGOING) {
                                conn.setDialing()
                            }
                            CallState.CONNECTING -> conn.setDialing()
                            else -> {}
                        }
                        log("ONCALLSTATE ELSE: callId=$currentCallId telecom connection updated to $newState", false)
                    } catch (e: Throwable) {
                        log("Failed to update telecom connection state: ${e.message}", true)
                    }
                } ?: log("ONCALLSTATE ELSE: callId=$currentCallId no telecom connection found", false)

                if (newState == CallState.CONFIRMED) {
                    log("ONCALLSTATE: Call confirmed, ensuring audio path is active", false)
                    // The in-app capture fallback used to start here whenever a previous
                    // call had marked the device capture as broken. That verdict is
                    // persisted, so a single bad call put EVERY later call into the
                    // fallback: the far end then heard the device capture and the
                    // fallback playlist together — a doubled voice / echo. The verdict
                    // is re-earned per call now: only the repair ladder (a probe that
                    // really reads digital silence on this call) starts the fallback.
                    if (SipEngine.deviceCaptureKnownBroken) {
                        log("MIC: stale 'capture broken' verdict — ignoring until this call proves silence", false)
                    }
                    // A recording armed during dialing starts only once the call is confirmed
                    // so declined/unanswered attempts never leave ringback WAV files.
                    _callSession.value?.let { cur ->
                        if (cur.isRecordingPending) {
                            val started = SipEngine.startPendingRecordingIfNeededLocked()
                            _callSession.value = cur.copy(
                                isRecording = started,
                                isRecordingPending = false
                            )
                        }
                    }
                    try {
                        // Restarting the sound device at CONFIRMED time is essential:
                        // during EARLY→CONFIRMED Telecom and OEM audio policies re-route
                        // or re-open the mic, which silently invalidates the
                        // startTransmit bridges that onCallMediaState() set up during
                        // EARLY. Re-selecting the capture/playback device (auto = -1)
                        // restarts PJSIP's sound device, then
                        // reconnectAudioPathForCall() re-establishes the bridges with
                        // fresh media objects against the live capture device.
                        //
                        // No EC call here: pjsua2's setEcOptions(0, 0) does not adjust a
                        // tail, it turns the platform AcousticEchoCanceler off.
                        // Ensure mic-typed foreground promotion is active BEFORE reopening PJSIP AudioRecord
                        SipService.ensureActiveCallForegroundNow(reopenCallAudioIfPromoted = true)
                        SipEngine.forceAudioDevicesForCall()
                        SipEngine.reconnectAudioPathForCall(currentCallId)
                        confirmedAtMs = SystemClock.elapsedRealtime()
                        micSilentSamples = 0
                        micRepairsDone = 0
                        micReclaims = 0
                        micGiveUpLogged = false
                        micProvenAlive = false
                        lastObservedCaptureLevel = 0L
                        lastRepairAtMs = 0L
                        // Telecom processes setActive() over async Binder IPC; retry FGS
                        // mic promotion once settled and reopen PJSIP capture if promoted.
                        val probeCallId = currentCallId
                        mainHandler.postDelayed({
                            if (_callSession.value?.callId == probeCallId &&
                                _callSession.value?.state == CallState.CONFIRMED
                            ) {
                                SipService.ensureActiveCallForegroundNow(reopenCallAudioIfPromoted = true)
                            }
                        }, 350L)
                        mainHandler.postDelayed({
                            SipEngine.probeCallAudioLevels(probeCallId) { levels ->
                                if (levels == null) {
                                    log("MIC PROBE: levels unavailable for callId=$probeCallId", false)
                                    return@probeCallAudioLevels
                                }
                                lastObservedCaptureLevel = levels.captureLevel
                                val micAlive = MicHealthPolicy.isMicAlive(
                                    captureLevel = levels.captureLevel,
                                    outgoingLevel = levels.outgoingLevel,
                                    inAppCaptureActive = SipEngine.isInAppCaptureActive,
                                    micProvenAlive = micProvenAlive
                                )
                                val provenNow = MicHealthPolicy.shouldProveMicAlive(
                                    captureLevel = levels.captureLevel,
                                    outgoingLevel = levels.outgoingLevel,
                                    inAppCaptureActive = SipEngine.isInAppCaptureActive
                                )
                                if (provenNow) {
                                    micProvenAlive = true
                                }
                                log(
                                    "MIC PROBE: capture=${levels.captureLevel} " +
                                        "outgoing=${levels.outgoingLevel} " +
                                        "remote=${levels.remoteLevel} " +
                                        "device=${levels.captureDeviceName}(${levels.captureDevice}) proven=$provenNow",
                                    !micAlive
                                )
                            }
                        }, 2000)
                        // Safety net for OEM builds that never report the audio-mode
                        // change or trap Telecom capture in digital silence: rebuild once
                        // while the call is still young if capture stays dead.
                        mainHandler.postDelayed({ ensureMicPathRebuilt(probeCallId) }, 3500)
                        mainHandler.post {
                            if (_callSession.value?.isSystemDialerManaged != true) {
                                SipEngine.audioRouter?.routeAudioToDefault()
                            }
                        }
                    } catch (e: Throwable) {
                        log("Failed to verify audio setup on CONFIRMED: ${e.message}", true)
                    }
                }
            }
        } catch (e: Throwable) {
            log("ONCALLSTATE EXCEPTION: callId=$currentCallId error=${e.message}", true)
            // Removed: DO NOT null _callSession.value here! It hides the UI for a live call!
        }
    }

    override fun onCallTsxState(prm: OnCallTsxStateParam) {
        synchronized(SipEngine.pjsipLock) {
            onCallTsxStateLocked(prm)
        }
    }

    private fun cleanupOnDisconnectLocked(
        callId: Int,
        statusCode: Int,
        statusReason: String?,
        sourceTag: String
    ) {
        if (!disconnectCleanedUp.compareAndSet(false, true)) return
        stopAudioWatchdog()
        SipEngine.stopInAppCaptureFallbackStatic()
        SipAudioController.clearPendingDtmf()

        if (statusCode > 0 || !statusReason.isNullOrBlank()) {
            SipEngine.pendingDisconnectInfo = Pair(if (statusCode > 0) statusCode else null, statusReason)
        }

        try {
            SipEngine.onCallDisconnected?.invoke(callId)
        } catch (e: Throwable) {
            log("$sourceTag: onCallDisconnected callback failed: ${e.message}", true)
        }

        callMap.remove(callId)

        if (_callSession.value?.callId == callId) {
            _callSession.value = _callSession.value?.copy(
                state = CallState.DISCONNECTED,
                disconnectCode = if (statusCode > 0) statusCode else null,
                disconnectReason = statusReason?.takeIf { it.isNotBlank() }
            )
            log("$sourceTag DISCONNECT: session stamped DISCONNECTED for callId=$callId, UI will dismiss", false)
        }

        scheduleSessionNull(callId, statusCode)

        CoroutineScope(Dispatchers.Main).launch {
            try {
                audioManager.mode = AudioManager.MODE_NORMAL
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                    audioManager.clearCommunicationDevice()
                } else {
                    @Suppress("DEPRECATION")
                    audioManager.isSpeakerphoneOn = false
                }
            } catch (e: Throwable) {
                log("$sourceTag: failed to reset audio manager: ${e.message}", true)
            }
        }

        try {
            SipEngine.stopRecordingLocked()
        } catch (e: Throwable) {
            log("$sourceTag: failed to stop recorder on disconnect: ${e.message}", true)
        }

        val disconnectCause = SipEngine.localHangupCauses.remove(callId)
            ?: android.telecom.DisconnectCause.REMOTE
        log("$sourceTag DISCONNECT: callId=$callId telecomCause=$disconnectCause (wasLocal=${disconnectCause != android.telecom.DisconnectCause.REMOTE})", false)
        SipConnectionService.disconnectCall(callId, disconnectCause)

        scheduleNativeDelete(callId)
    }

    private fun onCallTsxStateLocked(prm: OnCallTsxStateParam) {
        try {
            val currentCallId = try { getId() } catch (_: Throwable) {
                callMap.entries.firstOrNull { it.value === this }?.key ?: -1
            }
            if (currentCallId != -1) {
                val callInfo = try { info } catch (_: Throwable) { null }
                if (callInfo == null || callInfo.state == pjsip_inv_state.PJSIP_INV_STATE_DISCONNECTED || callInfo.state == pjsip_inv_state.PJSIP_INV_STATE_NULL) {
                    val session = _callSession.value
                    val isStillTracked = callMap.containsKey(currentCallId) || session?.callId == currentCallId
                    if (isStillTracked) {
                        log("ONCALLTSXSTATE: Disconnect detected for callId=$currentCallId, executing cleanup", false)
                        val statusCode = if (callInfo != null) safeStatusCode(callInfo) else 0
                        val statusReason = callInfo?.lastReason
                        cleanupOnDisconnectLocked(currentCallId, statusCode, statusReason, sourceTag = "ONCALLTSXSTATE")
                    }
                }
            }
        } catch (e: Throwable) {
            log("onCallTsxState exception: ${e.message}", true)
        }
    }

    override fun onCallMediaState(prm: OnCallMediaStateParam) {
        // This callback runs on the PJSIP worker thread. It touches native call
        // media objects, so it must be serialized against any concurrent API calls
        // (mute/volume/DTMF on the PJSIP thread, speaker EC on the main thread).
        synchronized(SipEngine.pjsipLock) {
            onCallMediaStateLocked(prm)
        }
    }

    private fun onCallMediaStateLocked(prm: OnCallMediaStateParam) {
        try {
            val ci = try { info } catch (e: Throwable) {
                log("Failed to get call info in onCallMediaState: ${e.message}", true)
                return
            }

            if (ci == null) {
                log("Call info is null in onCallMediaState", true)
                return
            }

            try {
                SipService.ensureActiveCallForegroundNow()
                if (audioManager.mode != AudioManager.MODE_IN_COMMUNICATION) {
                    audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
                }
                audioManager.isMicrophoneMute = false
                SipEngine.audioRouter?.requestAudioFocus()
            } catch (e: Throwable) {
                log("Audio setup failed in onCallMediaState: ${e.message}", true)
            }

            val currentCallId = try { getId() } catch (_: Throwable) { -1 }
            log("onCallMediaState: callId=$currentCallId state=${ci.stateText} mediaCount=${ci.media.size}", false)

            val adm = endpoint()?.audDevManager()
            val captureMedia = adm?.captureDevMedia
            val playbackMedia = adm?.playbackDevMedia

            for (i in 0 until ci.media.size) {
                try {
                    val mi = ci.media.get(i)
                    if (mi.type == pjmedia_type.PJMEDIA_TYPE_AUDIO &&
                        mi.status == pjsua_call_media_status.PJSUA_CALL_MEDIA_ACTIVE) {
                        val aud = AudioMedia.typecastFromMedia(getMedia(mi.index))

                        // NOTE: getMedTransportInfo() was REMOVED entirely — it causes
                        // a native SIGABRT (pj_sockaddr_get_addr assertion:
                        // "sa_family == PJ_AF_INET || PJ_AF_INET6") on this PJSIP 2.5
                        // build no matter when it is called (onCallMediaState OR
                        // CONFIRMED). The transport's socket address is never fully
                        // initialized in this build when ICE is enabled, so ANY call
                        // to getMedTransportInfo() aborts the process. ICE candidate
                        // diagnostics via this API are therefore impossible; the call
                        // flow must never touch it.

                        // Local audio-device-open failure signature (task 6):
                        // media went ACTIVE but the app could not open the
                        // capture/playback device (AudioRecord/AudioTrack error,
                        // permission, or a stale sound-device state). This is a
                        // LOCAL issue — NOT a network/NAT problem — and is a
                        // candidate cause of two-way silence even when signaling
                        // and RTP are fine.
                        if (captureMedia == null || playbackMedia == null) {
                            val missing = listOfNotNull(
                                "capture" to (captureMedia == null),
                                "playback" to (playbackMedia == null)
                            ).filter { it.second }.joinToString { it.first }
                            log(
                                "onCallMediaState: WARNING callId=$currentCallId media stream ACTIVE " +
                                    "but local audio device is NULL (missing: $missing) — " +
                                    "this is a local audio-device-open failure, NOT a network/NAT issue. " +
                                    "Fix the device-open path (AudioRecord/AudioTrack/permissions) — TURN will not fix this.",
                                true
                            )
                        }

                        val currentSession = _callSession.value
                        val isEmulator = DeviceUtil.isEmulator()
                        val baseGain = if (isEmulator) SipAudioController.MIC_GAIN_EMULATOR else SipAudioController.MIC_GAIN_REAL
                        val micLevel = if (currentSession?.isMuted == true) 0f else baseGain
                        val speakerLevel = currentSession?.rxVolume ?: SipAudioController.DEFAULT_RX_VOLUME

                        // Empirical pjsua2 gain direction (verified live on OPPO):
                        //   adjustTxLevel  = mic → remote (what the OTHER caller hears).
                        //   adjustRxLevel  = remote → us (listening volume).
                        // v1.1.5 used these exact directions and remote audio worked;
                        // the 1.1.6 swap broke remote audio. Restoring v1.1.5 mapping
                        // while keeping the /3 scale mapping on listening side.
                        aud.adjustTxLevel(micLevel)
                        aud.adjustRxLevel(SipAudioController.callVolumeToPjsipLevel(speakerLevel))

                        // CRITICAL FIX: Ensure bidirectional audio path
                        // 1. Remote audio (RX) -> local speaker
                        playbackMedia?.let { aud.startTransmit(it) }
                        // 2. Local mic (TX) -> remote, unless Voxa's own recorder
                        //    playlist is already feeding the far end: two live mic feeds
                        //    make the other side hear a doubled voice / echo.
                        if (CaptureSourcePolicy.mayTransmitDeviceCapture(SipEngine.isInAppCaptureActive)) {
                            captureMedia?.let { it.startTransmit(aud) }
                        }

                        // Recording: both directions (taps liveCapturePort when fallback is active)
                        SipEngine.connectRecorderToMediaLocked(aud, captureMedia)
                        
                        log("onCallMediaState: Audio path established for callId=$currentCallId (captureMedia=$captureMedia, playbackMedia=$playbackMedia)", false)

                        // Re-apply speaker/earpiece/BT routing AFTER the PJSIP sound
                        // device is open. The SipService observer fires routeAudioToDefault()
                        // 300ms after stateChanged, but PJSIP may open its AudioRecord
                        // LATER (after SDP exchange). If we don't re-route here, the OS
                        // hands the new AudioRecord to the earpiece regardless of what
                        // routeAudioToDefault() already set, causing silent speaker calls.
                        mainHandler.post {
                            if (_callSession.value?.isSystemDialerManaged != true) {
                                SipEngine.audioRouter?.routeAudioToDefault()
                            }
                        }

                        // Detect and surface the negotiated codec + live TLS/SRTP encryption state to UI.
                        val codecName = try {
                            getStreamInfo(mi.index)?.codecName ?: ""
                        } catch (_: Throwable) { "" }
                        val dumpText = try { dump(true, " ") } catch (_: Throwable) { "" }
                        val sessionAccountId = _callSession.value?.accountId
                        val accountCfg = sessionAccountId?.let { SipEngine.accountConfigs[it] }
                        val encInfo = CallEncryptionHelper.inspectCallDump(
                            dumpText = dumpText,
                            accountTransport = accountCfg?.transport ?: com.voxa.sip.data.model.Transport.UDP,
                            remoteUri = ci.remoteUri ?: ""
                        )

                        val cleanCodec = codecName.trim().uppercase().takeIf { it.isNotBlank() }
                        if (cleanCodec != null && cleanCodec != detectedCodec) {
                            detectedCodec = cleanCodec
                            log("onCallMediaState: negotiated codec for callId=$currentCallId = $cleanCodec", false)
                        }
                        _callSession.value = _callSession.value?.copy(
                            negotiatedCodec = cleanCodec ?: _callSession.value?.negotiatedCodec,
                            isSignalingEncrypted = encInfo.isSignalingEncrypted,
                            isMediaEncrypted = encInfo.isMediaEncrypted,
                            encryptionSuite = encInfo.encryptionSuite,
                            encryptionLevel = encInfo.encryptionLevel,
                            transportLabel = encInfo.transportLabel
                        )
                        log("onCallMediaState: encryption for callId=$currentCallId -> ${encInfo.encryptionLevel} (${encInfo.encryptionSuite})", false)

                        // Fail-closed mandatory SRTP enforcement: block unencrypted fallback
                        if (CallEncryptionHelper.isMandatoryEncryptionViolated(accountCfg, encInfo)) {
                            log("SECURITY: Mandatory SRTP violated on callId=$currentCallId — terminating call immediately", true)
                            SipEngine.encryptionFailureToastShownFor = currentCallId
                            try {
                                hangup(CallOpParam(false))
                            } catch (e: Throwable) {
                                log("Failed to hangup after mandatory SRTP violation: ${e.message}", true)
                            }
                            return
                        }
                    }
                } catch (e: Throwable) {
                    log("Failed to process media state for stream $i: ${e.message}", true)
                }
            }

            // Flush any DTMF digits that were keyed while the media was still
            // being established (CALLING/EARLY). The stream is ACTIVE here, so
            // RFC2833 can now be sent.
            SipAudioController.flushPendingDtmf()

            // Task 7 — graceful degradation on media/turn failures.
            //
            // When ICE is enabled and a call NEEDS the TURN relay (symmetric NAT,
            // CGNAT, UDP blocked), media carries its own error state:
            // PJSUA_CALL_MEDIA_ERROR fires when ICE/TURN allocation or negotiation
            // fails (e.g. the 20 GB/month quota is exhausted, or TURN is
            // unreachable). That is exactly the scenario the task calls "silently
            // hang or stuck call screen" — the call is up in the signaling sense,
            // but NO media can ever flow.
            //
            // Note: we only act on media ERROR (native, tie-lifetime) — we never
            // touch the established call-disconnect handling in onCallState /
            // onCallTsxState, and we do NOT treat "capture/playback device null"
            // as a network error (that is a separate local-audio failure, logged
            // as WARNING above).
            if (ci.media.size > 0) {
                val anyMediaError = (0 until ci.media.size).any { idx ->
                    try {
                        ci.media.get(idx).status == pjsua_call_media_status.PJSUA_CALL_MEDIA_ERROR
                    } catch (_: Throwable) { false }
                }
                val session = _callSession.value
                if (anyMediaError && session != null && session.callId == currentCallId) {
                    log(
                        "onCallMediaState: MEDIA ERROR callId=$currentCallId — " +
                            "ICE/TURN transport failed (quota exhausted, relay unreachable, or UDP blocked). " +
                            "Failing call with user-visible error instead of leaving a stuck call screen.",
                        true
                    )
                    SipEngine.mediaFailureToastShownFor = currentCallId
                    try {
                        hangup(CallOpParam(false))
                    } catch (e: Throwable) {
                        log("onCallMediaState: hangup after media error failed: ${e.message}", true)
                    }
                }
            }
        } catch (e: Throwable) {
            log("onCallMediaState failed: ${e.message}", true)
        }
    }
}
