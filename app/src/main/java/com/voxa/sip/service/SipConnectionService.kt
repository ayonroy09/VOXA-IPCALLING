package com.voxa.sip.service

import android.graphics.drawable.Icon
import android.os.Build
import android.telecom.*
import android.util.Log
import com.voxa.sip.R
import com.voxa.sip.data.model.AudioDeviceMode
import com.voxa.sip.data.model.CallDirection
import com.voxa.sip.data.model.CallIntegrationMode
import com.voxa.sip.data.model.CallState
import com.voxa.sip.data.repository.AccountRepository
import com.voxa.sip.data.repository.ContactsRepository
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

/**
 * Supports both:
 * - Groundwire-style `SYSTEM_DIALER` mode (`CAPABILITY_CALL_PROVIDER`): calls are rendered
 *   natively by Google Phone's In-Call UI with full Bluetooth/Android Auto/Hold/Swap/DTMF control.
 * - Standalone `SELF_MANAGED` mode: calls are rendered by Voxa's custom full-screen UI.
 */
class SipConnectionService : ConnectionService() {

    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    companion object {
        private const val TAG = "SipConnectionService"
        private val activeConnections = java.util.concurrent.ConcurrentHashMap<Int, SipConnection>()

        fun getConnection(callId: Int): SipConnection? = activeConnections[callId]

        fun registerConnection(callId: Int, connection: SipConnection) {
            activeConnections[callId] = connection
        }

        fun removeConnection(callId: Int) {
            activeConnections.remove(callId)
        }

        fun disconnectCall(callId: Int, causeCode: Int = DisconnectCause.REMOTE) {
            val conn = activeConnections[callId]
            Log.d(TAG, "disconnectCall: callId=$callId cause=$causeCode activeConnections=${activeConnections.keys}")
            if (conn == null) return

            synchronized(conn) {
                if (conn.isDestroyed) return
                conn.isDestroyed = true
            }
            activeConnections.remove(callId)
            try {
                conn.setDisconnected(DisconnectCause(causeCode))
            } catch (e: Throwable) {
                Log.e(TAG, "disconnectCall: setDisconnected failed for callId=$callId: ${e.message}")
            }
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                try {
                    conn.destroy()
                } catch (e: Throwable) {
                    Log.e(TAG, "disconnectCall: destroy failed for callId=$callId: ${e.message}")
                }
            }
        }

        fun destroyAll() {
            for ((callId, conn) in activeConnections.toMap()) {
                synchronized(conn) {
                    if (conn.isDestroyed) continue
                    conn.isDestroyed = true
                }
                try {
                    conn.setDisconnected(DisconnectCause(DisconnectCause.REMOTE))
                } catch (e: Throwable) {
                    Log.e(TAG, "destroyAll: setDisconnected failed for callId=$callId: ${e.message}")
                }
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    try { conn.destroy() } catch (_: Throwable) {}
                }
            }
            activeConnections.clear()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
    }

    private fun isSystemManagedRequest(
        connectionManagerPhoneAccount: PhoneAccountHandle?,
        request: ConnectionRequest?
    ): Boolean {
        val explicit = request?.extras?.getBoolean("com.voxa.sip.EXTRA_IS_SYSTEM_MANAGED", false) == true ||
            request?.extras?.getBundle(TelecomManager.EXTRA_OUTGOING_CALL_EXTRAS)
                ?.getBoolean("com.voxa.sip.EXTRA_IS_SYSTEM_MANAGED", false) == true ||
            request?.extras?.getBundle(TelecomManager.EXTRA_INCOMING_CALL_EXTRAS)
                ?.getBoolean("com.voxa.sip.EXTRA_IS_SYSTEM_MANAGED", false) == true
        if (explicit) return true
        val systemHandle = TelecomHelper.getSystemPhoneAccountHandle(applicationContext)
        return request?.accountHandle == systemHandle ||
            connectionManagerPhoneAccount == systemHandle ||
            TelecomHelper.currentMode == CallIntegrationMode.SYSTEM_DIALER
    }

    private fun applyVoxaStatusHint(connection: Connection, accountName: String? = null) {
        try {
            val clean = accountName?.trim()?.takeIf { it.isNotBlank() && !it.equals("Voxa", ignoreCase = true) }
            val label = if (clean != null) "Voxa • $clean" else "Voxa Internet Call"
            val icon = Icon.createWithResource(applicationContext, R.drawable.ic_notif_call)
            connection.statusHints = StatusHints(label, icon, null)
        } catch (e: Throwable) {
            Log.w(TAG, "Failed to set Voxa statusHints: ${e.message}")
        }
    }

    override fun onCreateOutgoingConnection(
        connectionManagerPhoneAccount: PhoneAccountHandle?,
        request: ConnectionRequest?
    ): Connection {
        // Take the microphone before the SIP call opens its audio device: calls placed
        // from Google Phone run with this app in the background, and a mic-typed FGS
        // that lands after capture started leaves the far end hearing silence.
        SipService.prepareForCallAudio(applicationContext)
        val isSystemManaged = isSystemManagedRequest(connectionManagerPhoneAccount, request)
        Log.d(TAG, "onCreateOutgoingConnection (systemManaged=$isSystemManaged)")
        com.voxa.sip.util.SipLogger.log(TAG, "onCreateOutgoingConnection (systemManaged=$isSystemManaged)")

        val connection = SipConnection(isSystemManaged)
        applyVoxaStatusHint(connection)
        val address = request?.address
        address?.let { connection.setAddress(it, TelecomManager.PRESENTATION_ALLOWED) }
        connection.setInitializing()
        connection.connectionCapabilities =
            Connection.CAPABILITY_MUTE or Connection.CAPABILITY_HOLD or Connection.CAPABILITY_SUPPORT_HOLD

        connection.audioModeIsVoip = true
        if (!isSystemManaged) {
            connection.connectionProperties = Connection.PROPERTY_SELF_MANAGED
        }

        val subExtras = request?.extras?.getBundle(TelecomManager.EXTRA_OUTGOING_CALL_EXTRAS)
        var accountId = request?.extras?.getString("com.voxa.sip.EXTRA_ACCOUNT_ID")
            ?: subExtras?.getString("com.voxa.sip.EXTRA_ACCOUNT_ID")
        val rawNumber = request?.extras?.getString("com.voxa.sip.EXTRA_RAW_NUMBER")
            ?: subExtras?.getString("com.voxa.sip.EXTRA_RAW_NUMBER")
            ?: address?.schemeSpecificPart

        // Guard against duplicate INVITE if direct call path won the race
        val existingSession = SipEngine.callSession.value
        if (existingSession != null && existingSession.state != CallState.DISCONNECTED) {
            if (existingSession.callId >= 0) {
                connection.callId = existingSession.callId
                registerConnection(existingSession.callId, connection)
                SipEngine.markSystemDialerManaged(existingSession.callId, isSystemManaged)
                when (existingSession.state) {
                    CallState.CONFIRMED -> connection.setActive()
                    else -> connection.setDialing()
                }
            } else {
                connection.setDisconnected(DisconnectCause(DisconnectCause.CANCELED))
                connection.destroy()
            }
            return connection
        }

        if (!rawNumber.isNullOrBlank()) {
            serviceScope.launch {
                val repo = AccountRepository(applicationContext)
                val accounts = repo.accounts.first()
                val enabledAccounts = accounts.filter { it.isEnabled }
                val chosenAccount = if (!accountId.isNullOrBlank()) {
                    enabledAccounts.firstOrNull { it.id == accountId }
                } else {
                    enabledAccounts.firstOrNull { it.isDefault } ?: enabledAccounts.firstOrNull()
                }

                if (chosenAccount == null) {
                    withContext(Dispatchers.Main) {
                        connection.setDisconnected(DisconnectCause(DisconnectCause.ERROR, "No enabled SIP account"))
                        connection.destroy()
                    }
                    return@launch
                }

                // Update Google Phone's calling-via header with "Voxa • <Account>" so it never
                // falls back to displaying the mobile SIM carrier / partner name.
                withContext(Dispatchers.Main) {
                    applyVoxaStatusHint(connection, chosenAccount.displayName)
                }

                // Resolve contact display name for native Google Phone UI
                val contactsRepo = ContactsRepository(applicationContext)
                val cleanNum = com.voxa.sip.ui.screens.cleanUri(rawNumber).ifBlank { rawNumber }
                val matched = contactsRepo.findContactByNumber(cleanNum)
                    ?: contactsRepo.lookupDeviceContactByNumber(cleanNum)
                val displayName = matched?.name ?: ""
                if (displayName.isNotBlank()) {
                    withContext(Dispatchers.Main) {
                        connection.setCallerDisplayName(displayName, TelecomManager.PRESENTATION_ALLOWED)
                    }
                }

                if (SipEngine.endpoint == null) {
                    SipService.start(applicationContext)
                    var waited = 0
                    while (SipEngine.endpoint == null && waited < 2000) {
                        delay(100)
                        waited += 100
                    }
                }

                val dialUri = SipEngine.formatDialUri(rawNumber, chosenAccount)
                val success = SipEngine.makeCall(
                    accountId = chosenAccount.id,
                    destination = dialUri,
                    remoteDisplayName = displayName,
                    isSystemDialerManaged = isSystemManaged
                )

                withContext(Dispatchers.Main) {
                    if (success) {
                        val session = SipEngine.callSession.value
                        if (session != null && session.state != CallState.DISCONNECTED) {
                            connection.callId = session.callId
                            registerConnection(session.callId, connection)
                            when (session.state) {
                                CallState.CONFIRMED -> connection.setActive()
                                else -> connection.setDialing()
                            }
                        } else {
                            connection.setDisconnected(DisconnectCause(DisconnectCause.ERROR))
                            connection.destroy()
                        }
                    } else {
                        val sessionNow = SipEngine.callSession.value
                        if (sessionNow != null && sessionNow.state != CallState.DISCONNECTED && sessionNow.callId >= 0) {
                            connection.callId = sessionNow.callId
                            registerConnection(sessionNow.callId, connection)
                            when (sessionNow.state) {
                                CallState.CONFIRMED -> connection.setActive()
                                else -> connection.setDialing()
                            }
                        } else {
                            connection.setDisconnected(DisconnectCause(DisconnectCause.ERROR))
                            connection.destroy()
                        }
                    }
                }
            }
        } else {
            connection.setDisconnected(DisconnectCause(DisconnectCause.ERROR))
            connection.destroy()
        }

        return connection
    }

    override fun onCreateIncomingConnection(
        connectionManagerPhoneAccount: PhoneAccountHandle?,
        request: ConnectionRequest?
    ): Connection {
        SipService.prepareForCallAudio(applicationContext)
        val isSystemManaged = isSystemManagedRequest(connectionManagerPhoneAccount, request)
        Log.d(TAG, "onCreateIncomingConnection (systemManaged=$isSystemManaged)")
        val connection = SipConnection(isSystemManaged)
        val activeAccName = SipEngine.callSession.value?.accountId?.let { SipEngine.accountConfigs[it]?.displayName }
        applyVoxaStatusHint(connection, activeAccName)
        request?.address?.let { connection.setAddress(it, TelecomManager.PRESENTATION_ALLOWED) }

        val incomingExtras = request?.extras?.getBundle(TelecomManager.EXTRA_INCOMING_CALL_EXTRAS)
        val name = incomingExtras?.getString("com.voxa.sip.EXTRA_CALLER_NAME")
        if (!name.isNullOrBlank()) {
            connection.setCallerDisplayName(name, TelecomManager.PRESENTATION_ALLOWED)
        }

        connection.setInitializing()
        connection.setRinging()
        connection.connectionCapabilities =
            Connection.CAPABILITY_MUTE or Connection.CAPABILITY_HOLD or Connection.CAPABILITY_SUPPORT_HOLD
        connection.audioModeIsVoip = true
        if (!isSystemManaged) {
            connection.connectionProperties = Connection.PROPERTY_SELF_MANAGED
        }

        val callId = incomingExtras?.getInt("com.voxa.sip.EXTRA_CALL_ID", -1) ?: -1
        if (callId != -1) {
            if (!SipEngine.hasActiveCall(callId)) {
                connection.setDisconnected(DisconnectCause(DisconnectCause.CANCELED))
                connection.destroy()
                return connection
            }
            val existing = activeConnections[callId]
            if (existing != null) return existing
            connection.callId = callId
            registerConnection(callId, connection)
            SipEngine.markSystemDialerManaged(callId, isSystemManaged)
        } else {
            SipEngine.callSession.value?.let { session ->
                connection.callId = session.callId
                registerConnection(session.callId, connection)
                SipEngine.markSystemDialerManaged(session.callId, isSystemManaged)
            }
        }

        return connection
    }

    /**
     * Telecom failed to create the incoming connection (e.g. the Calling Account was disabled
     * between report and create, or Telecom is in a bad state). Hang the SIP leg up only when
     * no Voxa-side session is rendering it — otherwise leave the call for the fallback UI.
     */
    override fun onCreateIncomingConnectionFailed(
        connectionManagerPhoneAccount: PhoneAccountHandle?,
        request: ConnectionRequest?
    ) {
        val incomingExtras = request?.extras?.getBundle(TelecomManager.EXTRA_INCOMING_CALL_EXTRAS)
        val callId = incomingExtras?.getInt("com.voxa.sip.EXTRA_CALL_ID", -1) ?: -1
        Log.e(TAG, "onCreateIncomingConnectionFailed callId=$callId")
        if (callId != -1 && SipEngine.hasActiveCall(callId)) {
            val session = SipEngine.callSession.value
            val stillRinging = session?.callId == callId && session.state == CallState.EARLY &&
                session.direction == CallDirection.INCOMING
            if (stillRinging && !com.voxa.sip.AppState.isForeground) {
                // Fall back to Voxa's own incoming UI so the user can still answer.
                val name = incomingExtras?.getString("com.voxa.sip.EXTRA_CALLER_NAME") ?: session.remoteDisplayName
                showIncomingCallNotificationStatic(applicationContext, name, callId)
                return
            }
            // No UI can render this call — hang the SIP leg up on the engine's own scope.
            SipEngine.runOnPjsipThread { SipEngine.hangupCall(callId) }
        }
    }
}

class SipConnection(private val isSystemManaged: Boolean = false) : Connection() {
    var callId: Int = -1
    @Volatile var isDestroyed: Boolean = false
    private val connectionScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    init {
        setAudioModeIsVoip(true)
    }

    override fun onAnswer() {
        Log.d("SipConnection", "onAnswer(id=$callId, systemManaged=$isSystemManaged)")
        setActive()
        connectionScope.launch {
            SipEngine.answerCall(callId)
        }
    }

    override fun onDisconnect() {
        Log.d("SipConnection", "onDisconnect(id=$callId)")
        if (isDestroyed) return
        isDestroyed = true
        val session = SipEngine.callSession.value
        val causeCode = CallHangupResolver.resolveDisconnectCause(session)
        setDisconnected(DisconnectCause(causeCode))
        connectionScope.launch {
            SipEngine.hangupCall(callId)
            withContext(Dispatchers.Main) {
                SipConnectionService.removeConnection(callId)
                destroy()
                connectionScope.cancel()
            }
        }
    }

    override fun onAbort() {
        Log.d("SipConnection", "onAbort(id=$callId)")
        if (isDestroyed) return
        isDestroyed = true
        setDisconnected(DisconnectCause(DisconnectCause.CANCELED))
        connectionScope.launch {
            SipEngine.hangupCall(callId)
            withContext(Dispatchers.Main) {
                SipConnectionService.removeConnection(callId)
                destroy()
                connectionScope.cancel()
            }
        }
    }

    override fun onHold() {
        Log.d("SipConnection", "onHold(id=$callId)")
        setOnHold()
        connectionScope.launch {
            SipAudioController.holdCall(true)
        }
    }

    override fun onUnhold() {
        Log.d("SipConnection", "onUnhold(id=$callId)")
        setActive()
        connectionScope.launch {
            SipAudioController.holdCall(false)
        }
    }

    override fun onReject() {
        Log.d("SipConnection", "onReject(id=$callId)")
        if (isDestroyed) return
        isDestroyed = true
        setDisconnected(DisconnectCause(DisconnectCause.REJECTED))
        connectionScope.launch {
            SipEngine.hangupCall(callId)
            withContext(Dispatchers.Main) {
                SipConnectionService.removeConnection(callId)
                destroy()
                connectionScope.cancel()
            }
        }
    }

    override fun onPlayDtmfTone(c: Char) {
        Log.d("SipConnection", "onPlayDtmfTone($c)")
        SipAudioController.sendDtmf(c)
    }

    override fun onStopDtmfTone() {
        // RFC 2833 / SIP INFO tones are discrete bursts
    }

    @Deprecated("Deprecated in Java", ReplaceWith("onCallAudioStateChanged(state)"))
    override fun onCallAudioStateChanged(state: CallAudioState?) {
        if (state == null) return
        SipAudioController.setMute(state.isMuted)
        val route = state.route
        val mode = when {
            route and CallAudioState.ROUTE_BLUETOOTH != 0 -> AudioDeviceMode.BLUETOOTH
            route and CallAudioState.ROUTE_SPEAKER != 0 -> AudioDeviceMode.SPEAKER
            else -> AudioDeviceMode.EARPIECE
        }
        SipEngine.setConfirmedAudioRoute(mode)
        if (isSystemManaged) {
            SipAudioController.setSpeaker(mode == AudioDeviceMode.SPEAKER)
        }
    }
}
