package com.voxa.sip.service

/**
 * Pure decision core for the incoming-call fail-safe: should this incoming call be handed to
 * Telecom (Google Phone), or does Voxa need to render its own incoming-call UI? Extracted so
 * the fallback rules are unit-testable without an Android Telecom stack.
 */
object IncomingCallFallbackPolicy {

    /** True when the call should be reported to Telecom via addNewIncomingCall. */
    fun shouldReportToTelecom(
        mode: CallIntegrationModeStub,
        systemAccountEnabled: Boolean,
        telecomThrew: Boolean = false
    ): Boolean = mode == CallIntegrationModeStub.SYSTEM_DIALER &&
        systemAccountEnabled &&
        !telecomThrew
}

/** Mirror of [com.voxa.sip.data.model.CallIntegrationMode] for JVM-only tests. */
enum class CallIntegrationModeStub { SYSTEM_DIALER, CALL_REDIRECTION, SELF_MANAGED, DISABLED }
