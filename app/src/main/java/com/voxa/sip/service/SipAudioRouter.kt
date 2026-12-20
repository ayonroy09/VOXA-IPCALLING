package com.voxa.sip.service

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.util.Log
import com.voxa.sip.util.SipLogger

class SipAudioRouter(
    private val context: Context,
    private val audioManager: AudioManager
) {
    private val TAG = "SipService"

    private var audioFocusRequest: AudioFocusRequest? = null

    /**
     * Returns true if a Bluetooth SCO device (headset/handsfree) is connected.
     * SCO is the only Bluetooth profile that supports full-duplex audio for calls.
     * A2DP is a one-way music profile with no mic path and must NOT be used for VoIP.
     */
    fun isBluetoothConnected(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val devices = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            return devices.any {
                it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                        it.type == android.media.AudioDeviceInfo.TYPE_BLE_HEADSET)
            }
        } else {
            @Suppress("DEPRECATION")
            return audioManager.isBluetoothScoAvailableOffCall
        }
    }

    /**
     * True only when the active communication route itself is Bluetooth (so a passive paired
     * watch/car does not wrongly disable earpiece HAL recovery during a handset call).
     */
    fun isBluetoothCommunicationActive(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val commType = audioManager.communicationDevice?.type
            return commType == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                commType == android.media.AudioDeviceInfo.TYPE_BLE_HEADSET
        }
        @Suppress("DEPRECATION")
        return audioManager.isBluetoothScoOn
    }

    fun routeAudioToDefault() {
        val session = SipEngine.callSession.value ?: return
        requestAudioFocus()
        if (session.isSpeaker) {
            routeAudioToSpeaker(true)
        } else if (isBluetoothConnected()) {
            routeAudioToBluetooth()
        } else {
            routeAudioToEarpiece()
        }
    }

    /**
     * Re-takes the microphone for this app without changing the visible call route.
     *
     * Samsung OneUI, MIUI and ColorOS switch the device into the cellular "SIM CALL"
     * audio mode the moment a Telecom connection goes ACTIVE. The telephony HAL then
     * owns the capture path: PJSIP reads digital silence, the far end hears nothing,
     * while we still hear them (DTMF survives because it never touches the mic).
     *
     * Writing MODE_IN_COMMUNICATION alone does not move the mic back. The framework
     * hands capture to this app again once it holds communication audio focus and a
     * communication device is selected, so both are re-asserted here. An existing
     * device choice is preserved so Google Phone keeps its speaker/Bluetooth/eardbud
     * routing; a device is only picked when the framework reports none.
     */
    fun reclaimVoipCapture(forceReroute: Boolean = false, micDead: Boolean = false): Boolean {
        val session = SipEngine.callSession.value ?: return false
        if (session.state == com.voxa.sip.data.model.CallState.DISCONNECTED) return false
        var changed = false

        val initialMode = audioManager.mode
        val initialDeviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            audioManager.communicationDevice?.type
        } else {
            null
        }
        SipLogger.log(
            "SipAudioRouter",
            "reclaimVoipCapture: mode=$initialMode commDevType=$initialDeviceType " +
                "forceReroute=$forceReroute micDead=$micDead " +
                "systemManaged=${session.isSystemDialerManaged} speaker=${session.isSpeaker}"
        )

        if (audioManager.mode != AudioManager.MODE_IN_COMMUNICATION) {
            audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
            changed = true
            SipLogger.log("SipAudioRouter", "reclaimVoipCapture: mode $initialMode -> MODE_IN_COMMUNICATION")
        }
        if (audioManager.isMicrophoneMute) {
            audioManager.isMicrophoneMute = false
            changed = true
            SipLogger.log("SipAudioRouter", "reclaimVoipCapture: cleared OS microphone mute")
        }
        requestAudioFocus()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val current = audioManager.communicationDevice
            val onSpeakerOrBluetooth = session.isSpeaker || isBluetoothCommunicationActive()
            if (MicHealthPolicy.shouldRerouteCommunicationDevice(
                    forceReroute = forceReroute,
                    isSystemDialerManaged = session.isSystemDialerManaged,
                    currentDevicePresent = current != null,
                    onSpeakerOrBluetooth = onSpeakerOrBluetooth,
                    micDead = micDead
                )
            ) {
                // Re-selecting the device makes the framework rebuild the communication
                // session, which is what hands the input back after the telephony HAL
                // held it. A speaker/Bluetooth route chosen by the user is left alone.
                audioManager.clearCommunicationDevice()
                current?.let { audioManager.setCommunicationDevice(it) }
                changed = true
                SipLogger.log(
                    "SipAudioRouter",
                    "reclaimVoipCapture: re-selected communicationDevice type=${current?.type}"
                )
            } else if (MicHealthPolicy.shouldPickCommunicationDevice(
                    currentDevicePresent = current != null,
                    isSystemDialerManaged = session.isSystemDialerManaged,
                    micDead = micDead
                )
            ) {
                val available = audioManager.availableCommunicationDevices
                val btDevice = if (isBluetoothConnected()) {
                    available.find { it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
                        ?: available.find { it.type == android.media.AudioDeviceInfo.TYPE_BLE_HEADSET }
                } else null
                val device = btDevice ?: run {
                    val wantedType = if (session.isSpeaker) {
                        android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                    } else {
                        android.media.AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
                    }
                    available.find { it.type == wantedType } ?: available.firstOrNull()
                }
                device?.let {
                    audioManager.setCommunicationDevice(it)
                    changed = true
                    SipLogger.log(
                        "SipAudioRouter",
                        "reclaimVoipCapture: picked missing communicationDevice type=${it.type}"
                    )
                }
            }
        } else {
            @Suppress("DEPRECATION")
            if (audioManager.isSpeakerphoneOn != session.isSpeaker) {
                @Suppress("DEPRECATION")
                audioManager.isSpeakerphoneOn = session.isSpeaker
                changed = true
            }
        }
        return changed
    }

    fun routeAudioToEarpiece() {
        val session = SipEngine.callSession.value
        if (session != null && session.callId >= 0) {
            val connection = SipConnectionService.getConnection(session.callId)
            @Suppress("DEPRECATION")
            connection?.setAudioRoute(android.telecom.CallAudioState.ROUTE_EARPIECE)
        }
        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        audioManager.isMicrophoneMute = false
        @Suppress("DEPRECATION")
        audioManager.isSpeakerphoneOn = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val devices = audioManager.availableCommunicationDevices
            val earpieceDevice = devices.find { it.type == android.media.AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
            if (earpieceDevice != null) {
                val res = audioManager.setCommunicationDevice(earpieceDevice)
                Log.d(TAG, "setCommunicationDevice earpiece: $res")
            } else {
                audioManager.clearCommunicationDevice()
                Log.d(TAG, "Earpiece device not found, clearCommunicationDevice")
            }
        }
    }

    fun routeAudioToSpeaker(on: Boolean) {
        val session = SipEngine.callSession.value
        if (session != null && session.callId >= 0) {
            val connection = SipConnectionService.getConnection(session.callId)
            if (connection != null) {
                val route = if (on) android.telecom.CallAudioState.ROUTE_SPEAKER else android.telecom.CallAudioState.ROUTE_EARPIECE
                @Suppress("DEPRECATION")
                connection.setAudioRoute(route)
                Log.d(TAG, "Routed audio via Telecom Connection to speaker=$on")
            }
        }

        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        audioManager.isMicrophoneMute = false
        @Suppress("DEPRECATION")
        audioManager.isSpeakerphoneOn = on

        // Echo cancellation: leave it entirely to the platform. medConfig already
        // disables PJSIP's software EC (ecTailLen = 0). pjsua2's setEcOptions(0, 0)
        // does NOT merely "adjust" a tail — on a device that advertises an audio
        // device EC (pjmedia's device-EC branch) it calls set_cap(EC, false) and turns
        // the platform's AcousticEchoCanceler OFF, which is what makes speakerphone
        // echo back to the far end. So nothing is touched here.
        Log.d(TAG, "Speaker=$on: platform AEC left alone, software EC disabled")

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (on) {
                val devices = audioManager.availableCommunicationDevices
                val speakerDevice = devices.find { it.type == android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                if (speakerDevice != null) {
                    val res = audioManager.setCommunicationDevice(speakerDevice)
                    Log.d(TAG, "setCommunicationDevice speaker: $res")
                } else {
                    Log.e(TAG, "Built-in speaker device not found")
                }
            } else {
                audioManager.clearCommunicationDevice()
                Log.d(TAG, "clearCommunicationDevice")
            }
        }
    }


    fun routeAudioToBluetooth() {
        val session = SipEngine.callSession.value
        if (session != null && session.callId >= 0) {
            val connection = SipConnectionService.getConnection(session.callId)
            @Suppress("DEPRECATION")
            connection?.setAudioRoute(android.telecom.CallAudioState.ROUTE_BLUETOOTH)
            Log.d(TAG, "Routed audio via Telecom Connection to Bluetooth")
        }
        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        audioManager.isMicrophoneMute = false
        @Suppress("DEPRECATION")
        audioManager.isSpeakerphoneOn = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val devices = audioManager.availableCommunicationDevices
            // Only SCO and BLE Headset support full-duplex (microphone + speaker) for VoIP.
            // A2DP is a music-only profile with no mic path; selecting it here
            // would silence the caller's microphone entirely.
            val btDevice = devices.find { it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
                ?: devices.find { it.type == android.media.AudioDeviceInfo.TYPE_BLE_HEADSET }
            if (btDevice != null) {
                val res = audioManager.setCommunicationDevice(btDevice)
                Log.d(TAG, "setCommunicationDevice Bluetooth (${btDevice.type}): $res")
            } else {
                Log.w(TAG, "No bidirectional Bluetooth device in available communication devices — falling back to earpiece")
                val earpieceDevice = devices.find { it.type == android.media.AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
                if (earpieceDevice != null) {
                    audioManager.setCommunicationDevice(earpieceDevice)
                }
            }
        } else {
            @Suppress("DEPRECATION")
            audioManager.startBluetoothSco()
            @Suppress("DEPRECATION")
            audioManager.isBluetoothScoOn = true
        }
    }


    fun requestAudioFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (audioFocusRequest == null) {
                audioFocusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    // TRANSIENT_EXCLUSIVE: fully silences competing audio (music, podcasts, etc.)
                    // for the duration of the call. TRANSIENT would only duck them, which
                    // bleeds audible background media into the microphone on low-end devices.
                    .setOnAudioFocusChangeListener { }
                    .build()
            }
            audioManager.requestAudioFocus(audioFocusRequest!!)
        } else {
            @Suppress("DEPRECATION")
            audioManager.requestAudioFocus(null, AudioManager.STREAM_VOICE_CALL, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
        }
    }


    fun restoreAudio() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            audioFocusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        } else {
            @Suppress("DEPRECATION")
            audioManager.abandonAudioFocus(null)
        }

        if (audioManager.mode != AudioManager.MODE_NORMAL) {
            audioManager.mode = AudioManager.MODE_NORMAL
        }
        @Suppress("DEPRECATION")
        if (audioManager.isSpeakerphoneOn) {
            audioManager.isSpeakerphoneOn = false
        }
        @Suppress("DEPRECATION")
        if (audioManager.isBluetoothScoOn) {
            @Suppress("DEPRECATION")
            audioManager.stopBluetoothSco()
            @Suppress("DEPRECATION")
            audioManager.isBluetoothScoOn = false
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                audioManager.clearCommunicationDevice()
            } catch (e: Exception) {
                Log.e(TAG, "Failed to clear communication device", e)
            }
        }
    }
}
