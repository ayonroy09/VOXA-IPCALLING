package com.voxa.sip.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.provider.Settings
import android.widget.Toast
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.gson.Gson
import com.voxa.sip.AppState
import com.voxa.sip.data.model.AudioDeviceMode
import com.voxa.sip.data.model.BatteryProfile
import com.voxa.sip.data.model.CallIntegrationMode
import com.voxa.sip.data.model.CallLogEntry
import com.voxa.sip.data.model.CallSession
import com.voxa.sip.data.model.CallState
import com.voxa.sip.data.model.Contact
import com.voxa.sip.data.model.IncomingCallMode
import com.voxa.sip.data.model.InspectStatus
import com.voxa.sip.data.model.KeypadDesign
import com.voxa.sip.data.model.RedirectionBehavior
import com.voxa.sip.data.model.RegStatus
import com.voxa.sip.data.model.SipAccount
import com.voxa.sip.data.model.ThemeMode
import com.voxa.sip.data.model.Transport
import com.voxa.sip.data.model.TurnTransport
import com.voxa.sip.data.repository.AccountRepository
import com.voxa.sip.data.repository.BalanceRepository
import com.voxa.sip.data.repository.CallLogRepository
import com.voxa.sip.data.repository.ContactDetailInfo
import com.voxa.sip.data.repository.ContactsRepository
import com.voxa.sip.service.SipAudioController
import com.voxa.sip.service.SipEngine
import com.voxa.sip.service.TelecomHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class SipViewModel(app: Application) : AndroidViewModel(app) {

    val repo = AccountRepository(app)
    private val logRepo = CallLogRepository.getInstance(app)
    private val contactsRepo = ContactsRepository(app)

    private val _balances = MutableStateFlow<Map<String, String>>(emptyMap())
    val balances: StateFlow<Map<String, String>> = _balances.asStateFlow()

    private val _balanceLoading = MutableStateFlow<Set<String>>(emptySet())
    val balanceLoading: StateFlow<Set<String>> = _balanceLoading.asStateFlow()
    private val lastBalanceFetchMs = java.util.concurrent.ConcurrentHashMap<String, Long>()

    // Audio device state
    private val _audioDeviceMode = MutableStateFlow(AudioDeviceMode.EARPIECE)
    val audioDeviceMode: StateFlow<AudioDeviceMode> = _audioDeviceMode.asStateFlow()

    private val _hasBluetoothDevice = MutableStateFlow(false)
    val hasBluetoothDevice: StateFlow<Boolean> = _hasBluetoothDevice.asStateFlow()

    private val _showFullIncomingScreen = MutableStateFlow(false)
    val showFullIncomingScreen: StateFlow<Boolean> = _showFullIncomingScreen.asStateFlow()

    val accounts: StateFlow<List<SipAccount>> = repo.accounts
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val globalRingtone: StateFlow<String?> = repo.globalRingtone
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val themeMode: StateFlow<ThemeMode> = repo.themeMode
        .stateIn(viewModelScope, SharingStarted.Eagerly, ThemeMode.Dark)
        
    val dndEnabled: StateFlow<Boolean> = repo.dndEnabled
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val fullScreenContactPhoto: StateFlow<Boolean> = repo.fullScreenContactPhoto
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val globalVibrate: StateFlow<Boolean> = repo.globalVibrate
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    val fontSizeMultiplier: StateFlow<Float> = repo.fontSizeMultiplier
        .stateIn(viewModelScope, SharingStarted.Eagerly, 1.0f)
        
    val appIconAlias: StateFlow<String> = repo.appIconAlias
        .stateIn(viewModelScope, SharingStarted.Eagerly, "Default")
        
    val keypadDesign: StateFlow<KeypadDesign> = repo.keypadDesign
        .stateIn(viewModelScope, SharingStarted.Eagerly, KeypadDesign.Rounded)

    val incomingCallMode: StateFlow<IncomingCallMode> = repo.incomingCallMode
        .stateIn(viewModelScope, SharingStarted.Eagerly, IncomingCallMode.Slider)

    val defaultDomain: StateFlow<String> = repo.defaultDomain
        .stateIn(viewModelScope, SharingStarted.Eagerly, "")

    val callIntegrationMode: StateFlow<CallIntegrationMode> = repo.callIntegrationMode
        .stateIn(viewModelScope, SharingStarted.Eagerly, CallIntegrationMode.DISABLED)

    val redirectionBehavior: StateFlow<RedirectionBehavior> = repo.redirectionBehavior
        .stateIn(viewModelScope, SharingStarted.Eagerly, RedirectionBehavior.ASK_EVERY_TIME)

    val redirectionPrefixes: StateFlow<String> = repo.redirectionPrefixes
        .stateIn(viewModelScope, SharingStarted.Eagerly, "+880,01,096")

    val syncSystemCallLog: StateFlow<Boolean> = repo.syncSystemCallLog
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    val batteryProfile: StateFlow<BatteryProfile> = repo.batteryProfile
        .stateIn(viewModelScope, SharingStarted.Eagerly, BatteryProfile.BALANCED)
    val pushEnabled: StateFlow<Boolean> = repo.pushEnabled
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)
    val pushProvider: StateFlow<String> = repo.pushProvider
        .stateIn(viewModelScope, SharingStarted.Eagerly, "fcm")
    val pushParam: StateFlow<String> = repo.pushParam
        .stateIn(viewModelScope, SharingStarted.Eagerly, "com.voxa.sip")
    val pushToken: StateFlow<String> = repo.pushToken
        .stateIn(viewModelScope, SharingStarted.Eagerly, "")

    fun setBatteryProfile(profile: BatteryProfile) = viewModelScope.launch {
        repo.setBatteryProfile(profile)
    }
    fun setPushEnabled(enabled: Boolean) = viewModelScope.launch {
        repo.setPushEnabled(enabled)
    }
    fun setPushProvider(provider: String) = viewModelScope.launch {
        repo.setPushProvider(provider)
    }
    fun setPushParam(param: String) = viewModelScope.launch {
        repo.setPushParam(param)
    }
    fun setPushToken(token: String) = viewModelScope.launch {
        repo.setPushToken(token)
    }

    fun setCallIntegrationMode(context: Context, mode: CallIntegrationMode) = viewModelScope.launch {
        repo.setCallIntegrationMode(mode)
        val acc = activeAccount.value
        val syncLog = repo.syncSystemCallLog.first()
        TelecomHelper.registerPhoneAccount(
            context.applicationContext,
            mode,
            syncLog,
            acc
        )
    }

    fun setRedirectionBehavior(behavior: RedirectionBehavior) = viewModelScope.launch {
        repo.setRedirectionBehavior(behavior)
    }

    fun setRedirectionPrefixes(prefixes: String) = viewModelScope.launch {
        repo.setRedirectionPrefixes(prefixes)
    }

    fun setSyncSystemCallLog(context: Context, enabled: Boolean) = viewModelScope.launch {
        repo.setSyncSystemCallLog(enabled)
        val acc = activeAccount.value
        val mode = repo.callIntegrationMode.first()
        TelecomHelper.registerPhoneAccount(
            context.applicationContext,
            mode,
            enabled,
            acc
        )
    }

    fun ensureSystemPhoneAccountRegistered(context: Context) {
        val acc = activeAccount.value
        TelecomHelper.registerPhoneAccount(
            context.applicationContext,
            callIntegrationMode.value,
            syncSystemCallLog.value,
            acc
        )
    }

    suspend fun exportEncryptedBackup(passphrase: String): String =
        repo.exportEncryptedBackup(passphrase)

    suspend fun importEncryptedBackup(envelopeJson: String, passphrase: String): Int =
        repo.importEncryptedBackup(envelopeJson, passphrase)

    val lastDialedNumber: StateFlow<String?> = repo.lastDialedNumber
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val deviceId: StateFlow<String> = repo.deviceId.map { it ?: "" }
        .stateIn(viewModelScope, SharingStarted.Eagerly, "")

    val isPro: StateFlow<Boolean> = MutableStateFlow(true)
    val adsEnabled: StateFlow<Boolean> = MutableStateFlow(false)
    val isSignedIn: StateFlow<Boolean> = MutableStateFlow(false)
    val userDisplayId: StateFlow<String> = MutableStateFlow("")
    val userCode: StateFlow<String> = MutableStateFlow("")
    val showAdGate: StateFlow<Boolean> = MutableStateFlow(false)
    val showAd: StateFlow<Boolean> = MutableStateFlow(false)
    val adGateCallback: StateFlow<(() -> Unit)?> = MutableStateFlow(null)
    val showProBlockPopup: StateFlow<Boolean> = MutableStateFlow(false)
    private val _inspection = MutableStateFlow(com.voxa.sip.data.model.ServerInspection())
    val inspection: StateFlow<com.voxa.sip.data.model.ServerInspection> = _inspection.asStateFlow()

    private val _inspectionRunning = MutableStateFlow(false)
    val inspectionRunning: StateFlow<Boolean> = _inspectionRunning.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    val favoriteContacts: StateFlow<List<Contact>> = contactsRepo.favoriteContacts.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val groupedContacts: StateFlow<Map<Char, List<Contact>>> = combine(contactsRepo.allContacts, _searchQuery) { list, query ->
        val filtered = if (query.isBlank()) list else {
            val q = query.trim()
            val digits = q.filter { it.isDigit() }
            list.filter { c ->
                c.name.contains(q, ignoreCase = true) ||
                (digits.isNotBlank() && c.numbers.any { num -> num.replace(" ", "").contains(digits) })
            }
        }
        filtered.groupBy { it.name.firstOrNull()?.uppercaseChar() ?: '#' }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())
    val mostCalledContacts: StateFlow<List<Contact>> = combine(logRepo.entries, contactsRepo.allContacts) { logs, contactList ->
        if (logs.isEmpty() || contactList.isEmpty()) {
            emptyList()
        } else {
            val counts = mutableMapOf<String, Int>()
            for (entry in logs) {
                val c = contactsRepo.findContactByNumber(com.voxa.sip.ui.screens.cleanUri(entry.remoteUri), contactList)
                if (c != null) {
                    counts[c.id] = (counts[c.id] ?: 0) + 1
                }
            }
            counts.entries
                .sortedByDescending { it.value }
                .take(5)
                .mapNotNull { entry -> contactList.find { it.id == entry.key } }
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    fun onSearchQueryChanged(q: String) {
        _searchQuery.value = q
    }
    fun setAdsEnabled(enabled: Boolean) {}
    fun dismissAd() {}
    fun dismissAdGate() {}
    fun dismissProPopup() {}
    fun showProPopup() {}
    fun showAdGate(context: Context? = null, onComplete: (() -> Unit)? = null) { onComplete?.invoke() }
    fun triggerAdGate(context: Context) {}
    fun incrementRecordingAction(context: Context? = null, onAction: () -> Unit = {}) { onAction() }
    fun resetSettings(context: Context? = null) = viewModelScope.launch {
        repo.resetSettings()
        if (context != null) {
            val appCtx = context.applicationContext
            com.voxa.sip.util.AppIconHelper.setAppIcon(appCtx, "Default")
            val acc = activeAccount.value
            TelecomHelper.registerPhoneAccount(
                appCtx,
                CallIntegrationMode.DISABLED,
                true,
                acc
            )
        }
    }

    fun runServerInspection(host: String) {
        val targetHost = host.trim().removePrefix("sip:").substringBefore(":").substringBefore("@")
        if (targetHost.isBlank() || _inspectionRunning.value) return

        _inspectionRunning.value = true
        val startedAt = System.currentTimeMillis()

        _inspection.value = com.voxa.sip.data.model.ServerInspection(
            host = targetHost,
            startedAtMs = startedAt,
            dns = com.voxa.sip.data.model.DnsResult(status = InspectStatus.RUNNING, host = targetHost),
            register = com.voxa.sip.data.model.RegisterResult(status = InspectStatus.RUNNING),
            callQuality = com.voxa.sip.data.model.CallQualitySnapshot(status = InspectStatus.RUNNING),
            dtmf = com.voxa.sip.data.model.DtmfResult(status = InspectStatus.RUNNING)
        )

        viewModelScope.launch(Dispatchers.IO) {
            val dnsResult = runDnsProbe(targetHost)
            withContext(Dispatchers.Main) {
                _inspection.value = _inspection.value.copy(dns = dnsResult)
            }

            val regResult = runRegisterProbe(targetHost)
            withContext(Dispatchers.Main) {
                _inspection.value = _inspection.value.copy(register = regResult)
            }

            val qualityResult = runCallQualityProbe()
            withContext(Dispatchers.Main) {
                _inspection.value = _inspection.value.copy(callQuality = qualityResult)
            }

            val dtmfResult = runDtmfProbe()
            withContext(Dispatchers.Main) {
                _inspection.value = _inspection.value.copy(
                    dtmf = dtmfResult,
                    finishedAtMs = System.currentTimeMillis()
                )
                _inspectionRunning.value = false
            }
        }
    }

    private fun runDnsProbe(host: String): com.voxa.sip.data.model.DnsResult {
        val startTime = System.currentTimeMillis()
        return try {
            val address = java.net.InetAddress.getByName(host)
            val latency = System.currentTimeMillis() - startTime
            com.voxa.sip.data.model.DnsResult(
                status = InspectStatus.PASS,
                host = host,
                resolvedIp = address.hostAddress,
                latencyMs = latency
            )
        } catch (e: Exception) {
            com.voxa.sip.data.model.DnsResult(
                status = InspectStatus.FAIL,
                host = host,
                error = e.message ?: "DNS Resolution Failed"
            )
        }
    }

    private fun runRegisterProbe(host: String): com.voxa.sip.data.model.RegisterResult {
        val account = accounts.value.find { it.domain.equals(host, ignoreCase = true) }
            ?: accounts.value.firstOrNull { it.isEnabled }

        if (account == null) {
            return com.voxa.sip.data.model.RegisterResult(
                status = InspectStatus.WARN,
                statusText = "No configured account for $host",
                transport = "—"
            )
        }

        return when (account.regStatus) {
            RegStatus.REGISTERED -> com.voxa.sip.data.model.RegisterResult(
                status = InspectStatus.PASS,
                statusText = "Registered (200 OK)",
                transport = account.transport.name
            )
            RegStatus.REGISTERING -> com.voxa.sip.data.model.RegisterResult(
                status = InspectStatus.WARN,
                statusText = "Registering in progress...",
                transport = account.transport.name
            )
            RegStatus.ERROR -> com.voxa.sip.data.model.RegisterResult(
                status = InspectStatus.FAIL,
                statusText = account.regStatusText.ifBlank { "Registration Error (Auth / Timeout)" },
                transport = account.transport.name
            )
            else -> com.voxa.sip.data.model.RegisterResult(
                status = InspectStatus.WARN,
                statusText = "Unregistered / Offline",
                transport = account.transport.name
            )
        }
    }

    private fun runCallQualityProbe(): com.voxa.sip.data.model.CallQualitySnapshot {
        val session = callSession.value
        if (session == null || session.state != CallState.CONFIRMED) {
            return com.voxa.sip.data.model.CallQualitySnapshot(
                status = InspectStatus.WARN,
                qualitySummary = "No active call connected to inspect live media"
            )
        }

        val snapshot = SipEngine.snapshotCallQuality()
        if (snapshot == null) {
            return com.voxa.sip.data.model.CallQualitySnapshot(
                status = InspectStatus.PASS,
                negotiatedCodec = session.negotiatedCodec ?: "G.711U",
                qualitySummary = "Call Active • Good Quality"
            )
        }

        val (codec, clockRate, _) = snapshot
        val codecClean = codec.trim().uppercase().ifBlank { session.negotiatedCodec ?: "G.711" }

        return com.voxa.sip.data.model.CallQualitySnapshot(
            status = InspectStatus.PASS,
            negotiatedCodec = codecClean,
            clockRateHz = clockRate,
            callDurationSec = session.durationSeconds,
            qualitySummary = "Active • $codecClean (${if (clockRate > 0) "${clockRate / 1000}kHz" else "8kHz"})"
        )
    }

    private fun runDtmfProbe(): com.voxa.sip.data.model.DtmfResult {
        val session = callSession.value
        if (session == null || session.state != CallState.CONFIRMED) {
            return com.voxa.sip.data.model.DtmfResult(
                status = InspectStatus.WARN,
                method = "RFC 2833 / SIP INFO",
                error = "Place a live call to test DTMF digit delivery"
            )
        }

        val (method, accepted) = SipEngine.probeDtmf('1')
        return com.voxa.sip.data.model.DtmfResult(
            status = if (accepted) InspectStatus.PASS else InspectStatus.FAIL,
            method = method,
            digit = '1',
            accepted = accepted,
            error = if (accepted) null else "DTMF probe failed ($method)"
        )
    }
    fun answerCall() { val session = callSession.value; if (session != null) SipEngine.answerCall(session.callId) }
    fun proceedWithCallAfterAccountSelection(accountId: String) {
        _showAccountSelectionDialog.value = false
        val num = _pendingCallNumber.value
        _pendingCallNumber.value = null
        selectAccount(accountId)
        makeCall(num)
    }
    fun dismissAccountSelection() {
        _pendingCallNumber.value = null
        _showAccountSelectionDialog.value = false
    }
    fun backspace() { dialBackspace() }

    fun updateBluetoothAvailability() {
        val am = getApplication<Application>().getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val hasBt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                        it.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
            }
        } else {
            @Suppress("DEPRECATION")
            am.isBluetoothScoAvailableOffCall
        }
        _hasBluetoothDevice.value = hasBt
    }

    fun toggleRecording() {
        val session = callSession.value ?: return
        if (session.isRecording || session.isRecordingPending) {
            com.voxa.sip.service.RecordingManager.stopRecording()
        } else if (session.state == CallState.CONFIRMED) {
            com.voxa.sip.service.RecordingManager.startRecording(getApplication(), session)
        } else {
            val file = com.voxa.sip.service.RecordingManager.nextRecordingFile(getApplication(), session)
            SipAudioController.startRecordingWhenActive(file.absolutePath)
        }
    }

    fun sendDtmf(digit: Char) {
        SipAudioController.sendDtmf(digit)
    }

    fun cleanUri(uri: String): String = com.voxa.sip.ui.screens.cleanUri(uri)
    fun cleanDisplayName(name: String, uri: String): String = com.voxa.sip.ui.screens.cleanDisplayName(name, uri)
    fun syncContacts() = viewModelScope.launch { contactsRepo.syncContacts() }

    suspend fun loadContactDetails(contact: Contact): ContactDetailInfo =
        contactsRepo.loadContactDetails(contact)

    suspend fun deleteContact(contactId: String): Boolean = contactsRepo.deleteContact(contactId)
    fun findContactByNumber(number: String, fallbackContacts: List<Contact>? = null): Contact? =
        contactsRepo.findContactByNumber(number, fallbackContacts ?: _contacts.value)
    suspend fun lookupDeviceContact(number: String): Contact? =
        contactsRepo.lookupDeviceContactByNumber(number)

    val autoRecordEnabled: StateFlow<Boolean> = repo.autoRecordEnabled
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val globalNoiseCancellation: StateFlow<Boolean> = repo.globalNoiseCancellation
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    val proximityWakeLockEnabled: StateFlow<Boolean> = repo.proximityWakeLockEnabled
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    val globalEcEnabled: StateFlow<Boolean> = repo.globalEcEnabled
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)
    val globalNsEnabled: StateFlow<Boolean> = repo.globalNsEnabled
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)
    val globalAgcEnabled: StateFlow<Boolean> = repo.globalAgcEnabled
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    val turnServer: StateFlow<String> = repo.turnServer
        .stateIn(viewModelScope, SharingStarted.Eagerly, "")
    val turnUsername: StateFlow<String> = repo.turnUsername
        .stateIn(viewModelScope, SharingStarted.Eagerly, "")
    val turnPassword: StateFlow<String> = repo.turnPassword
        .stateIn(viewModelScope, SharingStarted.Eagerly, "")
    val turnTransport: StateFlow<TurnTransport> = repo.turnTransport
        .stateIn(viewModelScope, SharingStarted.Eagerly, TurnTransport.UDP)

    fun setTurnServer(server: String) = viewModelScope.launch { repo.setTurnServer(server) }
    fun setTurnUsername(username: String) = viewModelScope.launch { repo.setTurnUsername(username) }
    fun setTurnPassword(password: String) = viewModelScope.launch { repo.setTurnPassword(password) }
    fun setTurnTransport(tp: TurnTransport) = viewModelScope.launch { repo.setTurnTransport(tp) }

    val deviceNoiseCancellationSupported: Boolean = try {
        android.media.audiofx.NoiseSuppressor.isAvailable()
    } catch (_: Throwable) {
        false
    }

    fun setThemeMode(context: Context, mode: ThemeMode) = viewModelScope.launch { repo.setThemeMode(mode) }
    fun setDnd(enabled: Boolean) = viewModelScope.launch { repo.setDnd(enabled) }
    fun setGlobalVibrate(enabled: Boolean) = viewModelScope.launch { repo.setGlobalVibrate(enabled) }
    fun setFullScreenContactPhoto(enabled: Boolean) = viewModelScope.launch { repo.setFullScreenContactPhoto(enabled) }
    
    fun setFontSize(context: Context, multiplier: Float) = viewModelScope.launch { repo.setFontSizeMultiplier(multiplier) }
    fun setAppIcon(context: Context, alias: String) = viewModelScope.launch { repo.setAppIconAlias(alias) }
    fun setKeypadDesign(context: Context, design: KeypadDesign) = viewModelScope.launch { repo.setKeypadDesign(design) }
    fun setIncomingCallMode(context: Context, mode: IncomingCallMode) = viewModelScope.launch { repo.setIncomingCallMode(mode) }
    fun setDefaultDomain(domain: String) = viewModelScope.launch { repo.setDefaultDomain(domain) }
    fun setBatteryNoticeShown(shown: Boolean) = viewModelScope.launch { repo.setBatteryNoticeShown(shown) }
    fun setAutoRecord(context: Context, enabled: Boolean) = viewModelScope.launch { repo.setAutoRecordEnabled(enabled) }
    fun setGlobalNoiseCancellation(context: Context, enabled: Boolean) = viewModelScope.launch { repo.setGlobalNoiseCancellation(enabled) }

    fun setProximityWakeLock(enabled: Boolean) = viewModelScope.launch { repo.setProximityWakeLockEnabled(enabled) }
    fun setGlobalEcEnabled(context: Context, enabled: Boolean) = viewModelScope.launch {
        repo.setGlobalEcEnabled(enabled)
        com.voxa.sip.service.SipEngine.applyGlobalAudioSettings(
            ec = enabled,
            ns = globalNsEnabled.value,
            agc = globalAgcEnabled.value
        )
    }
    fun setGlobalNsEnabled(context: Context, enabled: Boolean) = viewModelScope.launch {
        repo.setGlobalNsEnabled(enabled)
        com.voxa.sip.service.SipEngine.applyGlobalAudioSettings(
            ec = globalEcEnabled.value,
            ns = enabled,
            agc = globalAgcEnabled.value
        )
    }
    fun setGlobalAgcEnabled(context: Context, enabled: Boolean) = viewModelScope.launch {
        repo.setGlobalAgcEnabled(enabled)
        com.voxa.sip.service.SipEngine.applyGlobalAudioSettings(
            ec = globalEcEnabled.value,
            ns = globalNsEnabled.value,
            agc = enabled
        )
    }

    fun reapplyGlobalAudioSettings() {
        val ec = globalEcEnabled.value
        val ns = globalNsEnabled.value
        val agc = globalAgcEnabled.value
        com.voxa.sip.service.SipEngine.applyGlobalAudioSettings(ec, ns, agc)
    }

    suspend fun clearCallHistory() {
        logRepo.deleteAll()
    }

    // Call Engine state
    val callSession: StateFlow<CallSession?> = SipEngine.callSession

    // Selected account for outgoing calls when multiple accounts are enabled
    private val _selectedAccountId = MutableStateFlow<String?>(null)
    val selectedAccountId: StateFlow<String?> = _selectedAccountId.asStateFlow()

    private val _pendingCallNumber = MutableStateFlow<String?>(null)
    val pendingCallNumber: StateFlow<String?> = _pendingCallNumber.asStateFlow()

    private val _showAccountSelectionDialog = MutableStateFlow(false)
    val showAccountSelectionDialog: StateFlow<Boolean> = _showAccountSelectionDialog.asStateFlow()

    // Active account
    val activeAccount: StateFlow<SipAccount?> = combine(accounts, _selectedAccountId) { accs, selectedId ->
        val enabled = accs.filter { it.isEnabled }
        if (selectedId != null) {
            enabled.find { it.id == selectedId } ?: enabled.firstOrNull()
        } else {
            enabled.firstOrNull { it.isDefault } ?: enabled.firstOrNull()
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val isRegistered: StateFlow<Boolean> = activeAccount.map { acc ->
        acc?.regStatus == RegStatus.REGISTERED
    }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private val _contacts = MutableStateFlow<List<Contact>>(emptyList())
    val contacts: StateFlow<List<Contact>> = _contacts.asStateFlow()

    val callLog: StateFlow<List<CallLogEntry>> = logRepo.entries
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    // Dialer state
    private val _dialString = MutableStateFlow(TextFieldValue(""))
    val dialString: StateFlow<TextFieldValue> = _dialString.asStateFlow()

    private val _isEndingCall = MutableStateFlow(false)
    val isEndingCall: StateFlow<Boolean> = _isEndingCall.asStateFlow()

    init {
        viewModelScope.launch {
            contactsRepo.allContacts.collect { _contacts.value = it }
        }
        viewModelScope.launch {
            SipEngine.confirmedAudioRoute.collect { route ->
                if (route != null) {
                    _audioDeviceMode.value = route
                }
            }
        }
        viewModelScope.launch {
            var wasOutgoingCall = false
            callSession.collect { session ->
                if (session == null) {
                    _isEndingCall.value = false
                    if (wasOutgoingCall) {
                        _dialString.value = TextFieldValue("")
                        wasOutgoingCall = false
                    }
                    _audioDeviceMode.value = AudioDeviceMode.EARPIECE
                } else {
                    if (session.direction == com.voxa.sip.data.model.CallDirection.OUTGOING) {
                        wasOutgoingCall = true
                    }
                    if (!session.isSystemDialerManaged) {
                        _audioDeviceMode.value = when {
                            session.isSpeaker -> AudioDeviceMode.SPEAKER
                            _audioDeviceMode.value == AudioDeviceMode.BLUETOOTH && _hasBluetoothDevice.value -> AudioDeviceMode.BLUETOOTH
                            else -> AudioDeviceMode.EARPIECE
                        }
                    }
                    updateBluetoothAvailability()
                }
            }
        }
        viewModelScope.launch {
            repo.savedAccounts.collect { accList ->
                accList.filter { it.isEnabled }.forEach { acc ->
                    fetchBalance(acc, force = false)
                }
            }
        }
        registerContactsObserver()
    }

    private var contactsObserver: ContentObserver? = null

    /**
     * Instant contact sync: watch the system contacts provider and re-sync
     * whenever a contact is added, edited or deleted. Debounced so bulk edits
     * (multi-select delete, account merge) trigger one sync, not dozens.
     */
    private fun registerContactsObserver() {
        if (contactsObserver != null) return
        val resolver = getApplication<Application>().contentResolver
        val observer = object : ContentObserver(android.os.Handler(android.os.Looper.getMainLooper())) {
            private val pending = java.util.concurrent.atomic.AtomicBoolean(false)
            override fun onChange(selfChange: Boolean, uri: android.net.Uri?) {
                if (!pending.compareAndSet(false, true)) return
                viewModelScope.launch {
                    kotlinx.coroutines.delay(500)
                    pending.set(false)
                    if (AppState.isForeground) {
                        contactsRepo.syncContacts()
                    }
                }
            }
        }
        try {
            resolver.registerContentObserver(ContactsContract.Contacts.CONTENT_URI, true, observer)
            contactsObserver = observer
        } catch (e: Exception) {
            android.util.Log.w("SipViewModel", "Contacts observer registration failed: ${e.message}")
        }
    }

    fun onAppForeground() {
        viewModelScope.launch { contactsRepo.syncContacts() }
    }

    override fun onCleared() {
        contactsObserver?.let { observer ->
            try {
                getApplication<Application>().contentResolver.unregisterContentObserver(observer)
            } catch (_: Exception) {
            }
        }
        contactsObserver = null
        super.onCleared()
    }

    fun setShowFullIncomingScreen(show: Boolean) {
        _showFullIncomingScreen.value = show
    }

    fun setDialString(value: TextFieldValue) {
        _dialString.value = value
    }

    fun dialPad(char: Char) {
        val current = _dialString.value
        val selection = current.selection
        val min = minOf(selection.start, selection.end)
        val max = maxOf(selection.start, selection.end)
        val newText = current.text.replaceRange(min, max, char.toString())
        _dialString.value = TextFieldValue(text = newText, selection = TextRange(min + 1))
    }

    fun dialBackspace() {
        val current = _dialString.value
        val selection = current.selection
        val min = minOf(selection.start, selection.end)
        val max = maxOf(selection.start, selection.end)
        if (min != max) {
            val newText = current.text.removeRange(min, max)
            _dialString.value = TextFieldValue(text = newText, selection = TextRange(min))
        } else if (min > 0) {
            val newText = current.text.removeRange(min - 1, min)
            _dialString.value = TextFieldValue(text = newText, selection = TextRange(selection.start - 1))
        }
    }

    fun clearDial() { _dialString.value = TextFieldValue("") }
    fun prefillDialer(number: String) { _dialString.value = TextFieldValue(number, TextRange(number.length)) }

    fun selectAccount(id: String) { _selectedAccountId.value = id }

    private fun isNetworkConnected(): Boolean {
        val cm = getApplication<Application>().getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    fun makeCall(overrideNumber: String? = null) {
        val rawInput = (overrideNumber ?: _dialString.value.text).trim()
        if (rawInput.isBlank()) return

        if (!isNetworkConnected()) {
            Toast.makeText(getApplication(), "No internet connection", Toast.LENGTH_SHORT).show()
            return
        }

        val enabledAccounts = accounts.value.filter { it.isEnabled }
        if (enabledAccounts.isEmpty()) {
            Toast.makeText(getApplication(), "No enabled account configured", Toast.LENGTH_SHORT).show()
            return
        }

        if (enabledAccounts.size > 1 && _selectedAccountId.value == null) {
            _pendingCallNumber.value = rawInput
            _showAccountSelectionDialog.value = true
            return
        }

        val account = activeAccount.value ?: enabledAccounts.first()
        if (account.regStatus == RegStatus.ERROR &&
            (account.regStatusText.contains("403") || account.regStatusText.contains("401") || account.regStatusText.contains("Ip not allowed", ignoreCase = true))
        ) {
            Toast.makeText(getApplication(), account.regStatusText, Toast.LENGTH_LONG).show()
            return
        }

        val finalUri = SipEngine.formatDialUri(rawInput, account)

        viewModelScope.launch(Dispatchers.IO) {
            val numberToSave = cleanUri(rawInput).ifBlank { rawInput }
            repo.setLastDialedNumber(numberToSave)

            val matchedContact = findContactByNumber(rawInput)
                ?: contactsRepo.lookupDeviceContactByNumber(rawInput)
            val resolvedName = matchedContact?.name ?: ""

            val useSystemDialer = TelecomHelper.isSystemDialerActiveForCalls(getApplication())
            val placedViaTelecom = if (useSystemDialer) {
                withContext(Dispatchers.Main) {
                    TelecomHelper.placeOutgoingCall(getApplication(), rawInput, account.id)
                }
            } else {
                false
            }

            if (!placedViaTelecom) {
                com.voxa.sip.service.SipService.prepareForCallAudio(getApplication())
                val started = SipEngine.makeCall(account.id, finalUri, resolvedName)
                if (!started) {
                    val msg = account.regStatusText.ifBlank { "Unable to place call — account not ready" }
                    withContext(Dispatchers.Main) {
                        Toast.makeText(getApplication(), msg, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    fun hangup() {
        val session = callSession.value
        val id = session?.callId ?: -1
        _isEndingCall.value = true
        android.util.Log.d("SipViewModel", "hangup() called: callId=$id")

        val causeCode = com.voxa.sip.service.CallHangupResolver.resolveDisconnectCause(session)

        viewModelScope.launch(Dispatchers.IO) {
            SipEngine.hangupCall(id)
            if (id != -1) {
                withContext(Dispatchers.Main) {
                    com.voxa.sip.service.SipConnectionService.disconnectCall(id, causeCode)
                }
            }
            // 500ms delay to ensure CANCEL/BYE reaches remote callee and smooth disappear animation plays
            delay(500)
            withContext(Dispatchers.Main) {
                SipEngine.forceClearCallSession()
                _isEndingCall.value = false
            }
        }
    }

    fun forceEndCall() {
        android.util.Log.w("SipViewModel", "forceEndCall() invoked by user tap")
        _isEndingCall.value = false
        SipEngine.forceClearCallSession()
    }

    fun toggleMute() { SipAudioController.setMute(!(callSession.value?.isMuted ?: false)) }
    fun toggleSpeaker() { SipAudioController.setSpeaker(!(callSession.value?.isSpeaker ?: false)) }
    fun toggleHold() { SipAudioController.holdCall(!(callSession.value?.isOnHold ?: false)) }

    fun cycleAudioDevice() {
        updateBluetoothAvailability()
        val current = _audioDeviceMode.value
        val next = when (current) {
            AudioDeviceMode.EARPIECE -> AudioDeviceMode.SPEAKER
            AudioDeviceMode.SPEAKER -> if (_hasBluetoothDevice.value) AudioDeviceMode.BLUETOOTH else AudioDeviceMode.EARPIECE
            AudioDeviceMode.BLUETOOTH -> AudioDeviceMode.EARPIECE
        }
        _audioDeviceMode.value = next
        SipAudioController.setSpeaker(next == AudioDeviceMode.SPEAKER)
        val router = SipEngine.audioRouter
        when (next) {
            AudioDeviceMode.SPEAKER -> router?.routeAudioToSpeaker(true)
            AudioDeviceMode.BLUETOOTH -> router?.routeAudioToBluetooth()
            AudioDeviceMode.EARPIECE -> router?.routeAudioToEarpiece()
        }
    }

    fun saveAccount(account: SipAccount) = viewModelScope.launch(Dispatchers.IO) {
        repo.saveAccount(account)
        if (account.label.isNotBlank()) repo.addSavedLabel(account.label)
        if (account.domain.isNotBlank()) repo.addSavedHost(account.domain)
    }

    fun deleteAccount(id: String) = viewModelScope.launch(Dispatchers.IO) {
        SipEngine.removeAccount(id)
        repo.deleteAccount(id)
        lastBalanceFetchMs.remove(id)
        _balances.value = _balances.value - id
    }

    fun setDefaultAccount(id: String) = viewModelScope.launch { repo.setDefault(id) }

    fun toggleContactFavorite(contact: Contact) = viewModelScope.launch {
        val newFavoriteStatus = !contact.isFavorite
        _contacts.value = _contacts.value.map {
            if (it.id == contact.id) it.copy(isFavorite = newFavoriteStatus) else it
        }
        contactsRepo.toggleFavorite(contact.id, newFavoriteStatus)
    }

    fun deleteCallLog(entry: CallLogEntry) = viewModelScope.launch {
        logRepo.delete(entry)
    }

    fun callBack(entry: CallLogEntry) {
        makeCall(cleanUri(entry.remoteUri))
    }

    fun logCall(entry: CallLogEntry) = viewModelScope.launch {
        logRepo.insert(entry)
    }

    fun fetchBalance(account: SipAccount, context: Context? = null, force: Boolean = false) {
        if (!BalanceRepository.isBalanceSupported(account)) return
        val username = account.username.trim()
        if (username.isBlank()) return
        val now = System.currentTimeMillis()
        val lastFetch = lastBalanceFetchMs[account.id] ?: 0L
        if (!force && (now - lastFetch) < 5 * 60 * 1000L && _balances.value.containsKey(account.id)) {
            return
        }
        if (account.id in _balanceLoading.value) return

        viewModelScope.launch {
            _balanceLoading.value = _balanceLoading.value + account.id
            try {
                val balance = BalanceRepository.fetchBalance(account)
                if (!balance.isNullOrBlank()) {
                    lastBalanceFetchMs[account.id] = now
                    val current = _balances.value.toMutableMap()
                    current[account.id] = balance
                    current[username] = balance
                    _balances.value = current
                }
            } finally {
                _balanceLoading.value = _balanceLoading.value - account.id
            }
        }
    }
}
