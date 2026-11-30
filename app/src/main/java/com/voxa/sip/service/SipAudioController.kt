package com.voxa.sip.service

import android.util.Log
import com.voxa.sip.data.model.CallSession
import com.voxa.sip.data.model.CallState
import com.voxa.sip.util.DeviceUtil
import kotlinx.coroutines.flow.MutableStateFlow
import org.pjsip.pjsua2.*

/**
 * Audio control for SIP calls.
 * Extracted from [SipEngine] — handles mute, speaker, volume, recording, DTMF, and hold.
 */
object SipAudioController {

    private const val TAG = "SipEngine"
    /**
     * Unity mic gain. The previous 1.2 added +1.6 dB to the caller's own echo, which is
     * the signal the far end hears twice while the acoustic path has no cancellation.
     */
    const val MIC_GAIN_REAL = 1.0f
    const val MIC_GAIN_EMULATOR = 2.5f

    /**
     * Default PJSIP RX bridge gain applied at call start, 3f = 1.0x (unity) through
     * [callVolumeToPjsipLevel]. The old 6f mapped to 2.0x — +6 dB of the far end's voice
     * pushed into the earpiece on every call, doubling the acoustic energy that leaks
     * back into the mic and returns to them as echo. Loudness is the phone's own call
     * volume slider, which still controls the full physical range.
     */
    const val DEFAULT_RX_VOLUME = 3f

    /** DTMF digits keyed while the call media was not yet ACTIVE (CALLING/EARLY or
     * re-INVITE unhold), flushed by [flushPendingDtmf] once the audio path is up. */
    private val pendingDtmfChars = java.util.Collections.synchronizedList(mutableListOf<Char>())

    // NOTE (verified 2026-09-23 on OPPO against sip.amarip.net gw 103.170.231.10):
    // The amarip/webvoice platform was previously routed through SIP INFO
    // (application/dtmf-relay). Live capture showed PJSIP retransmitting those
    // INFO requests forever — the gateway never answered them (no 200 OK, then
    // call died with 408 Request Timeout). So DTMF now uses RFC 2833 first with
    // SIP INFO only as a fallback when the telephone-event channel is missing,
    // exactly like every other provider.

    /**
     * Maps the app's 0..6 volume-bar scale to PJSIP's conference-bridge level,
     * where 1.0 = no adjustment, 0 = muted, 2.0 = amplified two times. Feeding
     * the raw 0..6 factor into the bridge would over-amp/clip outgoing audio.
     */
    fun callVolumeToPjsipLevel(factor: Float): Float = (factor / 3f).coerceIn(0f, 2f)

    fun setMute(muted: Boolean) {
        SipEngine.runOnPjsipThread {
            SipEngine.registerCurrentThreadEx()
            synchronized(SipEngine.pjsipLock) {
                SipEngine._callSession.value?.let { session ->
                    SipEngine.callMap[session.callId]?.let { call ->
                        try {
                            val ci = call.info
                            for (i in 0 until ci.media.size.toInt()) {
                                val mi = ci.media.get(i)
                                if (mi.type == pjmedia_type.PJMEDIA_TYPE_AUDIO &&
                                    mi.status == pjsua_call_media_status.PJSUA_CALL_MEDIA_ACTIVE) {
                                    val aud = AudioMedia.typecastFromMedia(call.getMedia(mi.index.toLong()))
                                    if (muted) {
                                        aud.adjustTxLevel(0f)
                                    } else {
                                        val isEmulator = DeviceUtil.isEmulator()
                                        val baseGain = if (isEmulator) MIC_GAIN_EMULATOR else MIC_GAIN_REAL
                                        aud.adjustTxLevel(baseGain)
                                    }
                                }
                            }
                            SipEngine._callSession.value = session.copy(isMuted = muted)
                        } catch (e: Throwable) {
                            SipEngine.logEx("setMute failed: ${e.message}", true)
                        }
                    }
                }
            }
        }
    }

    fun setSpeaker(enabled: Boolean) {
        SipEngine.logEx("setSpeaker: $enabled", false)
        SipEngine._callSession.value = SipEngine._callSession.value?.copy(isSpeaker = enabled)
    }

    fun setCallVolume(factor: Float) {
        SipEngine.runOnPjsipThread {
            SipEngine.registerCurrentThreadEx()
            synchronized(SipEngine.pjsipLock) {
                SipEngine.logEx("Adjusting call volume (listening) to factor: $factor", false)
                val level = callVolumeToPjsipLevel(factor)
                SipEngine._callSession.value?.let { session ->
                    SipEngine._callSession.value = session.copy(rxVolume = factor)
                    SipEngine.callMap[session.callId]?.let { call ->
                        try {
                            val ci = call.info
                            for (i in 0 until ci.media.size.toInt()) {
                                val mi = ci.media.get(i)
                                if (mi.type == pjmedia_type.PJMEDIA_TYPE_AUDIO &&
                                    mi.status == pjsua_call_media_status.PJSUA_CALL_MEDIA_ACTIVE) {
                                    val aud = AudioMedia.typecastFromMedia(call.getMedia(mi.index.toLong()))
                                    aud.adjustRxLevel(level)
                                }
                            }
                        } catch (e: Throwable) {
                            SipEngine.logEx("setCallVolume failed: ${e.message}", true)
                        }
                    }
                }
            }
        }
    }

    fun startRecording(filePath: String) {
        SipEngine.startRecording(filePath)
        SipEngine._callSession.value = SipEngine._callSession.value?.copy(isRecording = true, isRecordingPending = false)
    }

    fun stopRecording() {
        SipEngine.stopRecording()
        SipEngine._callSession.value = SipEngine._callSession.value?.copy(isRecording = false, isRecordingPending = false)
    }

    /** Start recording as soon as the call becomes active, without interrupting dialing. */
    fun startRecordingWhenActive(filePath: String) {
        SipEngine._callSession.value = SipEngine._callSession.value?.copy(isRecordingPending = true)
        SipEngine.startRecordingWhenActive(filePath)
    }

    fun sendDtmf(digit: Char) {
        SipEngine.runOnPjsipThread {
            SipEngine.registerCurrentThreadEx()
            synchronized(SipEngine.pjsipLock) {
                SipEngine._callSession.value?.let { session ->
                    SipEngine.callMap[session.callId]?.let { call ->
                        if (session.state == CallState.CONFIRMED && !session.isOnHold) {
                            if (!trySendDtmf(call, digit)) {
                                synchronized(pendingDtmfChars) { pendingDtmfChars.add(digit) }
                            }
                        } else {
                            synchronized(pendingDtmfChars) { pendingDtmfChars.add(digit) }
                            SipEngine.logEx("sendDtmf: call not CONFIRMED yet (state=${session.state}), buffering '$digit'", false)
                        }
                    }
                }
            }
        }
    }

    /**
     * Delivers a single digit automatically: RFC 4733/2833 telephone-event RTP
     * (PJSIP `dialDtmf`) by default, falling back to an in-dialog SIP INFO request
     * (`application/dtmf-relay` body, `Signal=<digit>`) when the telephone-event
     * channel is unavailable. Returns true when the digit was accepted for sending.
     */
    private fun trySendDtmf(call: Call, digit: Char): Boolean {
        return try {
            call.dialDtmf(digit.toString())
            true
        } catch (fallbackCause: Throwable) {
            SipEngine.logEx("sendDtmf: RFC2833 unavailable (${fallbackCause.message}) — switching to SIP INFO for '$digit'", true)
            try {
                sendSipInfoDtmf(call, digit)
                true
            } catch (e: Throwable) {
                SipEngine.logEx("sendDtmf failed for '$digit': ${e.message} (buffering for retry)", true)
                false
            }
        }
    }

    /**
     * Sends a single digit as an in-dialog SIP INFO request using the classic
     * `application/dtmf-relay` body (`Signal=<digit>`). Widely understood by
     * call-through/PBX gateways (Asterisk, most VAS platforms) that do not
     * interpret RFC 2833 telephone-event RTP.
     */
    private fun sendSipInfoDtmf(call: Call, digit: Char) {
        val prm = CallSendRequestParam().apply { method = "INFO" }
        prm.txOption = SipTxOption().apply {
            contentType = "application/dtmf-relay"
            msgBody = "Signal=$digit\r\nDuration=160"
        }
        call.sendRequest(prm)
    }

    /** Whether the call's audio stream is ACTIVE and can carry DTMF (RFC2833). */
    private fun isCallMediaActive(call: Call): Boolean {
        return try {
            val ci = call.info
            for (i in 0 until ci.media.size.toInt()) {
                val mi = ci.media.get(i)
                if (mi.type == pjmedia_type.PJMEDIA_TYPE_AUDIO &&
                    mi.status == pjsua_call_media_status.PJSUA_CALL_MEDIA_ACTIVE) {
                    return true
                }
            }
            false
        } catch (e: Throwable) {
            SipEngine.logEx("isCallMediaActive failed: ${e.message}", true)
            false
        }
    }

    /**
     * Sends any DTMF digits that were buffered while the call media was not yet
     * ACTIVE (e.g. digits keyed during the CALLING/EARLY phase). Safe to call
     * whenever the audio path is (re)established; it is a no-op when there is no
     * active media or nothing is buffered.
     *
     * Digits are removed from the buffer one-at-a-time ONLY after PJSIP reports a
     * successful send. If a digit fails, the remaining (and failed) digits stay
     * buffered so the next flush retries them instead of losing the key press.
     */
    fun flushPendingDtmf() {
        SipEngine.runOnPjsipThread {
            SipEngine.registerCurrentThreadEx()
            synchronized(SipEngine.pjsipLock) {
                SipEngine._callSession.value?.let { session ->
                    SipEngine.callMap[session.callId]?.let { call ->
                        if (session.state != CallState.CONFIRMED && !isCallMediaActive(call)) return@let
                        synchronized(pendingDtmfChars) {
                            if (pendingDtmfChars.isEmpty()) return@synchronized
                            SipEngine.logEx("flushPendingDtmf: sending buffered digits ${pendingDtmfChars.joinToString("")}", false)
                            val iterator = pendingDtmfChars.iterator()
                            while (iterator.hasNext()) {
                                val d = iterator.next()
                                if (trySendDtmf(call, d)) iterator.remove()
                            }
                        }
                    }
                }
            }
        }
    }

    /** Drops any buffered DTMF digits (call ended / new call about to start). */
    fun clearPendingDtmf() {
        synchronized(pendingDtmfChars) {
            pendingDtmfChars.clear()
        }
    }

    fun holdCall(onHold: Boolean) {
        SipEngine.runOnPjsipThread {
            SipEngine.registerCurrentThreadEx()
            synchronized(SipEngine.pjsipLock) {
                SipEngine._callSession.value?.let { session ->
                    SipEngine.callMap[session.callId]?.let { call ->
                        try {
                            val prm = CallOpParam()
                            if (onHold) {
                                call.setHold(prm)
                                SipEngine._callSession.value = session.copy(isOnHold = true)
                            } else {
                                call.reinvite(prm)
                                SipEngine._callSession.value = session.copy(isOnHold = false)
                                SipEngine.forceAudioDevicesForCall()
                                SipEngine.reconnectAudioPathForCall(session.callId)
                            }
                        } catch (e: Throwable) {
                            SipEngine.logEx("holdCall failed: ${e.message}", true)
                        }
                    }
                }
            }
        }
    }
}
