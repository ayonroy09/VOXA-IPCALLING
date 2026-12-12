package com.voxa.sip.service

import android.content.pm.ServiceInfo


/**
 * Foreground-service type resolution for [SipService].
 *
 * On Android 14+ (API 34) a `phoneCall`-typed foreground service does NOT by itself grant
 * background microphone access while the app is in the background. `microphone` must be
 * included in the while-in-use type set at the moment the call is active, otherwise Android
 * silences capture (all-zero RTP TX) exactly when the user answers from Google Phone's
 * full-screen UI — the classic "other side cannot hear me" one-way-audio bug.
 *
 * Pure so unit tests can verify the promotion/demotion matrix without a device.
 */
object ForegroundServiceTypes {

    // ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE (manifest declares it, API 30+ constant).
    const val TYPE_MICROPHONE: Int = 128

    // ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL.
    const val TYPE_PHONE_CALL: Int = 16

    // ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE — reserved for this app's UID only.
    const val TYPE_SPECIAL_USE: Int = 1073741824

    // ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC.
    const val TYPE_DATA_SYNC: Int = 4096

    /**
     * The type set to promote to while a call is in progress (ringing or confirmed).
     * `phoneCall` alone is not sufficient for background mic capture on Android 14+.
     */
    fun activeCallType(sdkInt: Int): Int = when {
        // Android 14+: phoneCall alone no longer grants background mic capture.
        sdkInt >= 34 -> TYPE_PHONE_CALL or TYPE_MICROPHONE
        sdkInt >= 29 -> TYPE_PHONE_CALL
        else -> 0
    }

    /** The low-power type while idle (registered, no call). */
    fun idleType(sdkInt: Int): Int = when {
        sdkInt >= 34 -> TYPE_SPECIAL_USE
        sdkInt >= 29 -> TYPE_DATA_SYNC
        else -> 0
    }

    /** True when the given type set allows background microphone capture. */
    fun allowsMicrophone(type: Int): Boolean = (type and TYPE_MICROPHONE) != 0

    /**
     * A foreground-type promotion the platform refuses must not take a live call with it:
     * while a call is up the service keeps running and retries an untyped promotion. With
     * no call there is nothing to protect, so the service stops as before.
     */
    fun shouldStopAfterForegroundFailure(callInProgress: Boolean): Boolean = !callInProgress
}
