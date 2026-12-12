package com.voxa.sip.service

/**
 * Pure decision core for tearing down the process-wide PJSIP endpoint.
 *
 * The 2026-12-12 Google Phone log showed the endpoint being destroyed 1.6 s into an
 * outgoing call: Telecom had started a fresh [SipService] while the previous instance's
 * `onDestroy()` ran, and that teardown deleted the endpoint the new instance was dialing
 * on ("endpoint is null", then "makeCall failed ... not found in accountMap"). The same
 * teardown also resets the audio route, which is what silenced the microphone.
 *
 * The endpoint may only go away when nothing can still be using it.
 */
object EngineTeardownPolicy {

    /**
     * True only when no service instance, no SIP call, no Telecom connection and no dial in
     * progress can still reference the endpoint.
     *
     * [hasPendingDial] covers the window the log shows: Telecom has already handed over the
     * outgoing connection but `makeCall()` has not returned, so the connection is not yet in
     * `activeConnections` and no call exists. `SipConnectionService` only registers a
     * connection after a successful `makeCall()` (SipConnectionService.kt:291), and
     * `SipService.prepareForCallAudio()` only fires an async `startForegroundService`, so a
     * teardown from the previous instance could still land in that window.
     */
    fun shouldDestroy(
        hasLiveServiceInstance: Boolean,
        hasActiveCall: Boolean,
        hasLiveTelecomConnection: Boolean,
        hasPendingDial: Boolean = false
    ): Boolean =
        !hasLiveServiceInstance && !hasActiveCall && !hasLiveTelecomConnection && !hasPendingDial
}
