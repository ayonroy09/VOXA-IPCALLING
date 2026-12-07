package com.voxa.sip.service

/**
 * Pure decision policy for network reconnect and IP-change handling.
 *
 * Kept free of Android / PJSIP types so active-call safety invariants can be verified in plain JVM tests:
 *  - Never call native `ep.handleIpChange(restartListener = true)` while a call is active (restarting
 *    UDP/TCP/TLS listeners mid-call drops dialogs behind carrier NAT / PBXs).
 *  - Never tear down healthy registrations or sockets just because a secondary account is unregistered
 *    or errored when the default network did not actually change.
 */
object NetworkReconnectPolicy {

    enum class ActiveCallIpChangeMode {
        /** Restart listeners and re-register natively (safe only when no calls are active). */
        FULL_NATIVE_IP_CHANGE,
        /** Re-register SIP accounts in place without touching live call transports or audio devices. */
        REREGISTER_ACCOUNTS_ONLY
    }

    enum class NetworkAvailableAction {
        /** Nothing changed that requires SIP action. */
        IGNORE,
        /** Active call experienced a real network switch / offline recovery: notify engine safely. */
        REREGISTER_FOR_ACTIVE_CALL,
        /** No active call and network changed or recovered from offline: recreate transports & re-add accounts. */
        FULL_RECONNECT,
        /** Same network is up: only add missing accounts or retry errored/unregistered accounts without touching live ones. */
        REFRESH_MISSING_OR_ERRORED_ACCOUNTS
    }

    fun resolveIpChangeMode(hasActiveCall: Boolean): ActiveCallIpChangeMode =
        if (hasActiveCall) ActiveCallIpChangeMode.REREGISTER_ACCOUNTS_ONLY
        else ActiveCallIpChangeMode.FULL_NATIVE_IP_CHANGE

    fun decideOnAvailable(
        isInitial: Boolean,
        wasOffline: Boolean,
        networkChanged: Boolean,
        hasMissingInEngine: Boolean,
        hasErroredOrUnreg: Boolean,
        hasActiveConfigs: Boolean,
        hasActiveCall: Boolean
    ): NetworkAvailableAction {
        if (isInitial && !wasOffline && !networkChanged && hasActiveConfigs) {
            return NetworkAvailableAction.IGNORE
        }
        if (hasActiveCall) {
            return when {
                networkChanged || wasOffline -> NetworkAvailableAction.REREGISTER_FOR_ACTIVE_CALL
                hasMissingInEngine -> NetworkAvailableAction.REFRESH_MISSING_OR_ERRORED_ACCOUNTS
                else -> NetworkAvailableAction.IGNORE
            }
        }
        return when {
            networkChanged || wasOffline -> NetworkAvailableAction.FULL_RECONNECT
            hasMissingInEngine || hasErroredOrUnreg -> NetworkAvailableAction.REFRESH_MISSING_OR_ERRORED_ACCOUNTS
            else -> NetworkAvailableAction.IGNORE
        }
    }
}
