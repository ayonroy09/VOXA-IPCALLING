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

    // Exact android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_* bitmask constants.
    // Manifest declares: phoneCall|microphone|dataSync|specialUse (0x40000085).
    // Note: 16 is CONNECTED_DEVICE and 4096 is undeclared — passing either on API 34+
    // always throws IllegalArgumentException in Service.startForeground().
    const val TYPE_DATA_SYNC: Int = 1
    const val TYPE_PHONE_CALL: Int = 4
    const val TYPE_MICROPHONE: Int = 128
    const val TYPE_SPECIAL_USE: Int = 1073741824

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

    /**
     * Fallback type when API 34+ refuses the `microphone` while-in-use permission before
     * the Telecom connection/UI window is active. Uses real `phoneCall` (4), never `16`.
     */
    fun activeCallFallbackType(sdkInt: Int): Int = if (sdkInt >= 29) TYPE_PHONE_CALL else 0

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

    /**
     * True while an incoming call is still ringing in the background / Google Phone.
     * Claiming `TYPE_MICROPHONE` before the user answers triggers a WIU `SecurityException`
     * on Android 14/15; keep `TYPE_PHONE_CALL` only until answer/confirm.
     */
    fun shouldUsePhoneCallOnlyWhileRinging(
        directionIsIncoming: Boolean,
        isSystemDialerManaged: Boolean,
        isAppForeground: Boolean
    ): Boolean = directionIsIncoming && (isSystemDialerManaged || !isAppForeground)

    /**
     * True when the invisible [CallMicGateActivity] should briefly run to grant
     * `PROCESS_STATE_TOP` so `startForeground(..., PHONE_CALL | MICROPHONE)` succeeds.
     */
    fun shouldLaunchMicGate(
        sdkInt: Int,
        hasMicrophoneFgs: Boolean,
        attemptsForCall: Int,
        inFlight: Boolean,
        maxAttempts: Int = 2
    ): Boolean = sdkInt >= 34 && !hasMicrophoneFgs && !inFlight && attemptsForCall < maxAttempts
}
