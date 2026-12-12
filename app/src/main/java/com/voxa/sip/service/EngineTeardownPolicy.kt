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
     * True only when no service instance, no SIP call and no Telecom connection can still
     * reference the endpoint.
     */
    fun shouldDestroy(
        hasLiveServiceInstance: Boolean,
        hasActiveCall: Boolean,
        hasLiveTelecomConnection: Boolean
    ): Boolean = !hasLiveServiceInstance && !hasActiveCall && !hasLiveTelecomConnection
}
