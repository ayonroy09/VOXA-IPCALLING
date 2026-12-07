package com.voxa.sip.service

import com.voxa.sip.data.model.SipAccount
import com.voxa.sip.service.NetworkReconnectPolicy.ActiveCallIpChangeMode
import com.voxa.sip.service.NetworkReconnectPolicy.NetworkAvailableAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class NetworkReconnectPolicyTest {

    @Test
    fun `active call never restarts native SIP listeners on IP change`() {
        assertEquals(
            ActiveCallIpChangeMode.REREGISTER_ACCOUNTS_ONLY,
            NetworkReconnectPolicy.resolveIpChangeMode(hasActiveCall = true)
        )
        assertEquals(
            ActiveCallIpChangeMode.FULL_NATIVE_IP_CHANGE,
            NetworkReconnectPolicy.resolveIpChangeMode(hasActiveCall = false)
        )
    }

    @Test
    fun `errored secondary account without network switch never triggers handleIpChange during call`() {
        val action = NetworkReconnectPolicy.decideOnAvailable(
            isInitial = false,
            wasOffline = false,
            networkChanged = false,
            hasMissingInEngine = false,
            hasErroredOrUnreg = true,
            hasActiveConfigs = true,
            hasActiveCall = true
        )
        assertEquals(NetworkAvailableAction.IGNORE, action)
    }

    @Test
    fun `errored secondary account on same network only refreshes missing or errored accounts when idle`() {
        val action = NetworkReconnectPolicy.decideOnAvailable(
            isInitial = false,
            wasOffline = false,
            networkChanged = false,
            hasMissingInEngine = false,
            hasErroredOrUnreg = true,
            hasActiveConfigs = true,
            hasActiveCall = false
        )
        assertEquals(NetworkAvailableAction.REFRESH_MISSING_OR_ERRORED_ACCOUNTS, action)
    }

    @Test
    fun `real network switch triggers active call reregister or idle full reconnect`() {
        assertEquals(
            NetworkAvailableAction.REREGISTER_FOR_ACTIVE_CALL,
            NetworkReconnectPolicy.decideOnAvailable(
                isInitial = false,
                wasOffline = false,
                networkChanged = true,
                hasMissingInEngine = false,
                hasErroredOrUnreg = false,
                hasActiveConfigs = true,
                hasActiveCall = true
            )
        )
        assertEquals(
            NetworkAvailableAction.FULL_RECONNECT,
            NetworkReconnectPolicy.decideOnAvailable(
                isInitial = false,
                wasOffline = true,
                networkChanged = false,
                hasMissingInEngine = false,
                hasErroredOrUnreg = true,
                hasActiveConfigs = true,
                hasActiveCall = false
            )
        )
    }

    @Test
    fun `initial callback on already configured network is ignored`() {
        assertEquals(
            NetworkAvailableAction.IGNORE,
            NetworkReconnectPolicy.decideOnAvailable(
                isInitial = true,
                wasOffline = false,
                networkChanged = false,
                hasMissingInEngine = true,
                hasErroredOrUnreg = true,
                hasActiveConfigs = true,
                hasActiveCall = false
            )
        )
    }

    @Test
    fun `new accounts leave software EC and NS disabled by default`() {
        val account = SipAccount()
        assertFalse(account.ecEnabled)
        assertFalse(account.nsEnabled)
    }
}
