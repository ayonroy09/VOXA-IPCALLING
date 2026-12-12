package com.voxa.sip.service

/**
 * Pure decision core for placing a call that came from Google Phone / Android Telecom.
 *
 * Telecom hands the app a cold process on the first call after a reboot or after the
 * system killed the service, so the SIP account is still REGISTERING when Telecom asks
 * for the INVITE. Dialing at that moment fails, Telecom reports the call as failed, and
 * the user has to dial a second time (when everything is warm). These rules gate the
 * dial on registration and allow exactly one delayed retry.
 */
object SystemDialerDialPolicy {

    /** Longest we hold the INVITE waiting for the account to reach REGISTERED. */
    const val REGISTRATION_WAIT_MS = 2_500L

    /** Poll interval while waiting for registration. */
    const val REGISTRATION_POLL_MS = 100L

    /** Delay before the single retry, so a stale session and the transport can settle. */
    const val RETRY_DELAY_MS = 400L

    /** One attempt plus one retry. */
    const val MAX_DIAL_ATTEMPTS = 2

    /**
     * True while a system-dialer call should keep waiting for registration instead of
     * dialing into a stack that cannot complete an INVITE yet.
     *
     * In-app dialing (the Voxa dialpad) keeps the engine warm, so it is never delayed.
     */
    fun shouldWaitForRegistration(
        isSystemDialerManaged: Boolean,
        registered: Boolean,
        waitedMs: Long
    ): Boolean = isSystemDialerManaged && !registered && waitedMs < REGISTRATION_WAIT_MS

    /** True when a failed dial should be retried once instead of reported as failed. */
    fun shouldRetryDial(attempt: Int, makeCallSucceeded: Boolean): Boolean =
        !makeCallSucceeded && attempt + 1 < MAX_DIAL_ATTEMPTS
}
