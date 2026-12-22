package com.voxa.sip.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.IBinder
import android.util.Log
import com.voxa.sip.MainActivity
import com.voxa.sip.data.model.AudioDeviceMode
import com.voxa.sip.data.model.CallDirection
import com.voxa.sip.data.model.CallState
import com.voxa.sip.data.model.RegStatus
import com.voxa.sip.data.repository.AccountRepository
import com.voxa.sip.util.SipLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SipService : Service() {

    companion object {
        const val ACTION_PREPARE_CALL_AUDIO = "com.voxa.sip.action.PREPARE_CALL_AUDIO"

        @Volatile private var liveInstance: SipService? = null
        @Volatile private var pendingBackgroundStart: Boolean = false

        /**
         * Promotes the live [SipService] instance synchronously to active-call foreground
         * types (`phoneCall | microphone` on API 34+) before PJSIP opens its AudioRecord.
         */
        fun ensureActiveCallForegroundNow(reopenCallAudioIfPromoted: Boolean = false) {
            val inst = liveInstance ?: return
            inst.promoteCallAudioForegroundNow(reopenCallAudioIfPromoted)
        }

        fun hasMicrophoneForeground(): Boolean {
            val inst = liveInstance ?: return false
            return ForegroundServiceTypes.allowsMicrophone(inst.lastForegroundType)
        }

        fun requestMicPermissionElevation(callId: Int, reason: String) {
            val inst = liveInstance ?: return
            inst.launchMicGateIfNeeded(callId, reason)
        }

        fun onMicGateResumed(callId: Int) {
            val inst = liveInstance ?: return
            inst.handleMicGateResumed(callId)
        }

        fun startKeepAliveFromBackground(context: Context) {
            val svcIntent = Intent(context, SipService::class.java).apply {
                action = SipPushManager.ACTION_KEEPALIVE_ALARM
            }
            pendingBackgroundStart = true
            try {
                context.startService(svcIntent)
            } catch (e: Throwable) {
                pendingBackgroundStart = false
                throw e
            }
        }

        /**
         * Takes the microphone and the call foreground types BEFORE the SIP call opens
         * its audio device.
         *
         * Calls placed from Google Phone run with Voxa in the background. If the
         * mic-typed foreground service only lands after PJSIP opened its AudioRecord,
         * Android keeps handing that stream silence for the whole call: we hear the
         * other side, they hear nothing. The ConnectionService callback runs as part of
         * a Telecom call, which is exempt from the background FGS start restriction, so
         * this is the earliest safe point.
         */
        fun prepareForCallAudio(context: Context) {
            pendingBackgroundStart = false
            val intent = Intent(context, SipService::class.java).apply {
                action = ACTION_PREPARE_CALL_AUDIO
            }
            try {
                androidx.core.content.ContextCompat.startForegroundService(context, intent)
            } catch (e: Exception) {
                Log.w("SipService", "prepareForCallAudio could not start service: ${e.message}")
            }
        }

        fun start(context: Context, delayStartForeground: Boolean = false) {
            if (androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) !=
                android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                Log.w("SipService", "Cannot start SIP service: RECORD_AUDIO permission not granted")
                return
            }
            val intent = Intent(context, SipService::class.java).apply {
                action = ACTION_START
                if (delayStartForeground) {
                    putExtra("delayStartForeground", true)
                }
            }
            if (delayStartForeground) {
                pendingBackgroundStart = true
                try {
                    context.startService(intent)
                } catch (e: Exception) {
                    pendingBackgroundStart = false
                    Log.e("SipService", "Unable to start delayed SIP service", e)
                }
            } else {
                pendingBackgroundStart = false
                try {
                    context.startForegroundService(intent)
                } catch (e: Exception) {
                    Log.e("SipService", "startForegroundService failed, trying regular startService", e)
                    try {
                        pendingBackgroundStart = true
                        context.startService(intent)
                    } catch (fallbackError: Exception) {
                        pendingBackgroundStart = false
                        Log.e("SipService", "Unable to start SIP service", fallbackError)
                    }
                }
            }
        }

        fun silenceRinger(context: Context) {
            val intent = Intent(context, SipService::class.java).apply {
                action = ACTION_SILENCE_RINGER
            }
            try {
                context.startService(intent)
            } catch (e: Exception) {
                Log.e("SipService", "Unable to silence ringer", e)
            }
        }
    }

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    @Volatile private var proximityWakeLockEnabled = true
    private var deferForegroundJob: kotlinx.coroutines.Job? = null
    private lateinit var audioManager: AudioManager
    private lateinit var repo: AccountRepository
    private lateinit var contactsRepo: com.voxa.sip.data.repository.ContactsRepository
    private val activeConfigs = java.util.concurrent.ConcurrentHashMap<String, com.voxa.sip.data.model.SipAccount>()
    private var isConnected = false
    private var lastNetwork: Network? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    @Volatile private var currentBatteryProfile: com.voxa.sip.data.model.BatteryProfile = com.voxa.sip.data.model.BatteryProfile.BALANCED

    private lateinit var wakeLockManager: SipWakeLockManager
    private lateinit var ringtonePlayer: SipRingtonePlayer
    private lateinit var audioRouter: SipAudioRouter
    private lateinit var incomingCallHandler: SipIncomingCallHandler

    private var lastWasConfirmed = false
    private var callStartTime = 0L
    @Volatile private var lastSession: com.voxa.sip.data.model.CallSession? = null
    private var autoRecordedCallId = -1
    private var vibratedForCallId = -1
    @Volatile private var lastForegroundType = -1
    @Volatile private var lastMicFgsDeniedAtMs = 0L
    @Volatile private var lastMicFgsLogAtMs = 0L
    @Volatile private var micGateCallId = -1
    @Volatile private var micGateAttempts = 0
    @Volatile private var micGateInFlight = false
    private val foregroundLock = Any()
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    @Volatile private var hasSeenInitialNetworkCallback = false
    private val authFailedAccounts = java.util.Collections.synchronizedSet(mutableSetOf<String>())
    private val retryAttempts = java.util.concurrent.ConcurrentHashMap<String, Int>()
    private val retryJobs = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.Job>()

    private fun isPermanentAuthFailure(statusCode: Int) = statusCode == 401 || statusCode == 403

    private fun isNetworkAvailable(cm: ConnectivityManager): Boolean {
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun triggerCallConnectVibration() {
        try {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as android.os.VibratorManager
                vm.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Context.VIBRATOR_SERVICE) as android.os.Vibrator
            }
            if (!vibrator.hasVibrator()) return
            val effect = android.os.VibrationEffect.createOneShot(150L, android.os.VibrationEffect.DEFAULT_AMPLITUDE)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                vibrator.vibrate(
                    effect,
                    android.os.VibrationAttributes.createForUsage(android.os.VibrationAttributes.USAGE_COMMUNICATION_REQUEST)
                )
            } else {
                @Suppress("DEPRECATION")
                val attrs = android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                @Suppress("DEPRECATION")
                vibrator.vibrate(effect, attrs)
            }
        } catch (e: Throwable) {
            Log.w("SipService", "Call connect vibration failed: ${e.message}")
        }
    }

    override fun onCreate() {
        super.onCreate()

        // Register before anything else: the engine is a process-wide singleton and
        // must not be torn down by another instance's onDestroy() while this one dials.
        SipEngine.acquireServiceInstance()
        liveInstance = this

        val skipImmediateForeground = pendingBackgroundStart
        pendingBackgroundStart = false
        val activeCallOrDial = SipEngine.callSession.value?.let { it.state != CallState.DISCONNECTED } == true ||
            SipConnectionService.hasLiveConnections() ||
            SipConnectionService.hasPendingDial()

        // Must call startForeground() before anything else when started via startForegroundService().
        // Background-deferred startService() callers (boot, keepalive) skip eager startForeground()
        // so Android 12+ does not raise ForegroundServiceStartNotAllowedException.
        try {
            createNotificationChannels(this)
        } catch (e: Throwable) {
            Log.e("SipService", "Failed to create notification channels", e)
        }
        if (!skipImmediateForeground || activeCallOrDial) {
            try {
                startServiceForeground(assumeActiveCall = activeCallOrDial)
            } catch (e: Throwable) {
                Log.e("SipService", "startServiceForeground threw", e)
            }
        }

        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            Log.w("SipService", "Stopping SIP service because microphone permission is not granted")
            stopSelf()
            return
        }
        audioManager = getSystemService(AUDIO_SERVICE) as AudioManager

        repo = AccountRepository(applicationContext)
        contactsRepo = com.voxa.sip.data.repository.ContactsRepository(applicationContext)

        wakeLockManager = SipWakeLockManager(this)
        ringtonePlayer = SipRingtonePlayer(this, audioManager, repo)
        audioRouter = SipAudioRouter(this, audioManager)
        SipEngine.audioRouter = audioRouter
        incomingCallHandler = SipIncomingCallHandler(this, scope, repo, contactsRepo, wakeLockManager)

        // Zero-idle-drain policy: do NOT acquire a permanent CPU wake lock at idle startup.
        // Wake locks are acquired only in short bursts (keepalive/push wake) or during active calls.

        // Proximity wake lock preference: toggle takes effect immediately, releasing any held lock.
        scope.launch {
            repo.proximityWakeLockEnabled.collect { enabled ->
                proximityWakeLockEnabled = enabled
                if (!enabled) wakeLockManager.releaseProximityWakeLock()
            }
        }

        // Register PhoneAccount with saved integration mode + active SIP account name
        // so Google Phone always labels Voxa properly instead of falling back to a SIM carrier name.
        scope.launch {
            combine(repo.callIntegrationMode, repo.syncSystemCallLog, repo.savedAccounts) { mode, syncLog, accs ->
                val activeAcc = accs.firstOrNull { it.isEnabled && it.isDefault }
                    ?: accs.firstOrNull { it.isEnabled }
                TelecomHelper.registerPhoneAccount(
                    context = applicationContext,
                    mode = mode,
                    syncCallLog = syncLog,
                    activeAccount = activeAcc
                )
            }.collect { }
        }

        SipEngine.onIncomingCall = { session ->
            incomingCallHandler.handle(session)
        }

        // One-tap instant call alerts: if a UnifiedPush distributor app is installed,
        // ask it for an endpoint once at startup. The reply is stored by VoxaPushReceiver
        // and used as the pn-prid token. Silent no-op when no distributor exists.
        scope.launch {
            SipPushManager.registerUnifiedPush(applicationContext)
        }

        SipEngine.onOutgoingCallStarted = { session ->
            // Keep the final-state observer's fallback populated even if a very
            // fast failure conflates CALLING before its collector runs.
            lastSession = session
            val entry = com.voxa.sip.data.model.CallLogEntry(
                id = session.callLogId,
                accountId = session.accountId,
                remoteUri = session.remoteUri,
                remoteDisplayName = session.remoteDisplayName,
                direction = CallDirection.OUTGOING,
                timestampMs = session.startedAtMs
            )
            scope.launch(Dispatchers.IO) {
                com.voxa.sip.data.repository.CallLogRepository.getInstance(applicationContext).insert(entry)
            }
        }

        SipEngine.onCallDisconnected = { callId ->
            Log.d("SipService", "onCallDisconnected: callId=$callId — stopping ringtone/vibration and dismissing incoming UI")
            SipEngine.setDndActive(false)
            ringtonePlayer.stopRingtone()
            cancelIncomingNotification(this)

            // Removed the force-null of SipEngine._callSession here: SipCallDelegate
            // owns session teardown via scheduleSessionNull(), which keeps the session
            // alive briefly (2s for 486/487 busy) so the busy tone plays before the
            // screen closes. Force-nulling here raced that delay and cut it to zero.
        }

        scope.launch {
            withContext(Dispatchers.Main) {
                SipEngine.init(applicationContext)
            }

            // Seed global audio, NAT, and power/push settings BEFORE adding accounts so
            // SipService does not immediately tear down and re-add accounts at startup.
            try {
                SipEngine.applyGlobalAudioSettings(
                    repo.globalEcEnabled.first(),
                    repo.globalNsEnabled.first(),
                    repo.globalAgcEnabled.first()
                )
                SipEngine.updateGlobalNatSettings(
                    repo.turnServer.first().ifBlank { null },
                    repo.turnUsername.first().ifBlank { null },
                    repo.turnPassword.first(),
                    repo.turnTransport.first()
                )
                val initialProfile = repo.batteryProfile.first()
                currentBatteryProfile = initialProfile
                SipEngine.updatePowerAndPushSettings(
                    initialProfile,
                    repo.pushEnabled.first(),
                    repo.pushProvider.first(),
                    repo.pushParam.first(),
                    repo.pushToken.first()
                )
            } catch (e: Throwable) {
                Log.w("SipService", "Failed seeding initial settings before account registration: ${e.message}")
            }

            try {
                contactsRepo.buildNumberIndex()
                Log.d("SipService", "Contact number index built")
            } catch (e: Exception) {
                Log.e("SipService", "Failed to build contact number index", e)
            }

            registerDefaultNetworkCallback()
            registerAccountsFromDataStore()
        }

        observeCallState()

        // Event-driven stale-session watchdog: runs ONLY while a call session is active
        // (zero wakeups / zero battery drain when idle).
        scope.launch {
            SipEngine.callSession.collect { session ->
                if (session == null) return@collect
                while (SipEngine.callSession.value != null) {
                    delay(10_000)
                    try {
                        SipEngine.nullSessionIfStale()
                    } catch (_: Throwable) {}
                }
            }
        }
    }

    private fun registerDefaultNetworkCallback() {
        val connectivityManager = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val initialNet = connectivityManager.activeNetwork
        val initiallyConnected = isNetworkAvailable(connectivityManager)
        isConnected = initiallyConnected
        lastNetwork = if (initiallyConnected) initialNet else null
        hasSeenInitialNetworkCallback = false
        if (!initiallyConnected) {
            scope.launch(Dispatchers.IO) {
                repo.accounts.first().filter { it.isEnabled }.forEach {
                    repo.updateRegStatus(it.id, RegStatus.ERROR, "Offline (no internet)")
                }
            }
        }

        try {
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    Log.d("SipService", "onAvailable default network: $network")
                    val isInitial = !hasSeenInitialNetworkCallback
                    hasSeenInitialNetworkCallback = true
                    val wasOffline = !isConnected
                    val networkChanged = (lastNetwork != null && lastNetwork != network)

                    lastNetwork = network
                    isConnected = true

                    // Skip startup churn when the initial ConnectivityManager callback fires
                    // for the already-active network right after registerAccountsFromDataStore().
                    if (isInitial && !wasOffline && !networkChanged && activeConfigs.isNotEmpty()) {
                        return
                    }

                    // Reset auth-failed set & retry backoff on network switch so accounts get a fresh chance
                    // on the new network connection (e.g. switching off captive WiFi)
                    authFailedAccounts.clear()
                    retryAttempts.clear()
                    retryJobs.values.forEach { it.cancel() }
                    retryJobs.clear()

                    scope.launch(Dispatchers.IO) {
                        val freshAccounts = repo.accounts.first()
                        val enabledAccounts = freshAccounts.filter { it.isEnabled }
                        if (enabledAccounts.isEmpty()) return@launch

                        val hasMissingInEngine = enabledAccounts.any { !SipEngine.accountConfigs.containsKey(it.id) }
                        val hasErroredOrUnreg = enabledAccounts.any {
                            it.regStatus != RegStatus.REGISTERED && it.regStatus != RegStatus.REGISTERING
                        }
                        val hasActiveCall = SipEngine.callSession.value != null &&
                            SipEngine.callSession.value?.state != CallState.DISCONNECTED

                        val action = NetworkReconnectPolicy.decideOnAvailable(
                            isInitial = isInitial,
                            wasOffline = wasOffline,
                            networkChanged = networkChanged,
                            hasMissingInEngine = hasMissingInEngine,
                            hasErroredOrUnreg = hasErroredOrUnreg,
                            hasActiveConfigs = activeConfigs.isNotEmpty(),
                            hasActiveCall = hasActiveCall
                        )
                        if (action == NetworkReconnectPolicy.NetworkAvailableAction.IGNORE) {
                            return@launch
                        }

                        wakeLockManager.acquireShortBurstWakeLock(8_000L, "network_switch")
                        try {
                            Log.d("SipService", "Default network action=$action (isInitial=$isInitial, wasOffline=$wasOffline, networkChanged=$networkChanged)")
                            when (action) {
                                NetworkReconnectPolicy.NetworkAvailableAction.REREGISTER_FOR_ACTIVE_CALL -> {
                                    SipEngine.handleIpChange()
                                }
                                NetworkReconnectPolicy.NetworkAvailableAction.FULL_RECONNECT -> {
                                    enabledAccounts.forEach { account ->
                                        repo.updateRegStatus(account.id, RegStatus.REGISTERING, "Registering...")
                                    }
                                    if (SipEngine.accountConfigs.isNotEmpty()) {
                                        SipEngine.reconnectOnNetworkChange(network, applicationContext)
                                    }
                                    enabledAccounts.forEach { account ->
                                        if (!SipEngine.accountConfigs.containsKey(account.id)) {
                                            activeConfigs[account.id] = account
                                            SipEngine.addAccount(account)
                                        }
                                    }
                                }
                                NetworkReconnectPolicy.NetworkAvailableAction.REFRESH_MISSING_OR_ERRORED_ACCOUNTS -> {
                                    enabledAccounts.forEach { account ->
                                        val isMissing = !SipEngine.accountConfigs.containsKey(account.id)
                                        val isErrored = account.regStatus != RegStatus.REGISTERED &&
                                            account.regStatus != RegStatus.REGISTERING
                                        if (isMissing) {
                                            repo.updateRegStatus(account.id, RegStatus.REGISTERING, "Registering...")
                                            activeConfigs[account.id] = account
                                            SipEngine.addAccount(account)
                                        } else if (isErrored && !hasActiveCall) {
                                            repo.updateRegStatus(account.id, RegStatus.REGISTERING, "Registering...")
                                            SipEngine.reconnectAccount(account.id)
                                        }
                                    }
                                }
                                NetworkReconnectPolicy.NetworkAvailableAction.IGNORE -> {}
                            }
                        } finally {
                            if (SipEngine.callSession.value == null) {
                                wakeLockManager.releaseBurstWakeLock()
                            }
                        }
                    }
                }

                override fun onLost(network: Network) {
                    Log.d("SipService", "onLost default network: $network")
                    if (lastNetwork != null && network != lastNetwork) return
                    val stillConnected = isNetworkAvailable(connectivityManager)
                    if (!stillConnected) {
                        isConnected = false
                        lastNetwork = null
                        scope.launch(Dispatchers.IO) {
                            val freshAccounts = repo.accounts.first()
                            freshAccounts.filter { it.isEnabled }.forEach {
                                repo.updateRegStatus(it.id, RegStatus.ERROR, "Offline (no internet)")
                            }
                        }
                    }
                }
            }
            networkCallback = callback
            connectivityManager.registerDefaultNetworkCallback(callback)
        } catch (e: Exception) {
            Log.e("SipService", "Failed to register default network callback", e)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!::repo.isInitialized || !::audioRouter.isInitialized) {
            Log.w("SipService", "onStartCommand skipped: service not initialized (missing RECORD_AUDIO)")
            stopSelf()
            return START_NOT_STICKY
        }
        val delayFg = intent?.getBooleanExtra("delayStartForeground", false) ?: false

        if (!delayFg && intent?.action != SipPushManager.ACTION_KEEPALIVE_ALARM && lastForegroundType == -1) {
            startServiceForeground()
        }

        when (intent?.action) {
            ACTION_PREPARE_CALL_AUDIO -> prepareCallAudioPath()
            ACTION_ANSWER -> {
                val callId = intent.getIntExtra("callId", -1)
                if (callId >= 0 && !SipEngine.hasActiveCall(callId)) {
                    cancelIncomingNotification(this)
                    return START_STICKY
                }
                SipEngine.answerCall(callId)
                audioRouter.routeAudioToDefault()
                cancelIncomingNotification(this)
                val fullIntent = Intent(this, MainActivity::class.java).apply {
                    this.action = "com.voxa.sip.ACTION_SHOW_CALL"
                    this.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                    putExtra("callId", callId)
                }
                try {
                    startActivity(fullIntent)
                } catch (e: Exception) {
                    Log.e("SipService", "Failed to start MainActivity on answer", e)
                }
            }
            ACTION_DECLINE -> {
                val callId = intent.getIntExtra("callId", -1)
                val session = SipEngine.callSession.value
                val cause = CallHangupResolver.resolveDisconnectCause(session)
                SipEngine.hangupCall(callId)
                SipConnectionService.disconnectCall(callId, cause)
                cancelIncomingNotification(this)
            }
            "ACTION_STOP_BANNER" -> {
                cancelIncomingNotification(this)
            }
            ACTION_SILENCE_RINGER -> {
                Log.d("SipService", "ACTION_SILENCE_RINGER: silencing ringtone and vibration")
                if (::ringtonePlayer.isInitialized) {
                    ringtonePlayer.stopRingtone()
                }
            }
            ACTION_SET_AUDIO_DEVICE -> {
                val mode = intent.getStringExtra("mode") ?: AudioDeviceMode.EARPIECE.name
                Log.d("SipService", "ACTION_SET_AUDIO_DEVICE: $mode")
                when (mode) {
                    AudioDeviceMode.EARPIECE.name -> audioRouter.routeAudioToEarpiece()
                    AudioDeviceMode.SPEAKER.name -> audioRouter.routeAudioToSpeaker(true)
                    AudioDeviceMode.BLUETOOTH.name -> audioRouter.routeAudioToBluetooth()
                }
            }
            ACTION_HANGUP -> {
                val callId = intent.getIntExtra("callId", -1)
                val session = SipEngine.callSession.value
                val id = if (callId >= 0) callId else session?.callId ?: -1
                val cause = CallHangupResolver.resolveDisconnectCause(session)
                SipEngine.hangupCall(id)
                if (id != -1) {
                    SipConnectionService.disconnectCall(id, cause)
                }
            }
            ACTION_STOP -> stopSelf()
            SipPushManager.ACTION_KEEPALIVE_ALARM -> {
                handleDozeKeepAliveHeartbeat(forceRefresh = false)
            }
            SipPushManager.ACTION_PUSH_WAKE -> {
                handleDozeKeepAliveHeartbeat(forceRefresh = true)
            }
            ACTION_TEST_CALL -> {
                val number = intent.getStringExtra("number") ?: "123"
                scope.launch {
                    try {
                        val accountsList = repo.accounts.first()
                        val acc = accountsList.firstOrNull { it.isEnabled }
                        if (acc != null) {
                            Log.d("SipService", "Test calling $number with account ${acc.id}")

                            val finalUri = SipEngine.formatDialUri(number, acc)

                            Log.d("SipService", "Dialing URI: $finalUri")
                            Log.d("SipService", "Test call codec: ${acc.codec}")

                            val ok = withContext(Dispatchers.IO) {
                                SipEngine.makeCall(acc.id, finalUri)
                            }
                            withContext(Dispatchers.Main) {
                                android.widget.Toast.makeText(
                                    applicationContext,
                                    if (ok) "Test call using ${acc.codec?.name ?: "default"}" else "Test call failed",
                                    android.widget.Toast.LENGTH_SHORT
                                ).show()
                            }
                        } else {
                            Log.e("SipService", "Test call failed: No enabled account")
                        }
                    } catch (e: Exception) {
                        Log.e("SipService", "Test call failed with exception", e)
                    }
                }
            }
        }
        return START_STICKY
    }

    private fun registerAccountsFromDataStore() {
        scope.launch {
            // Observe savedAccounts (not status-combined accounts) so registration status
            // updates never re-trigger this loop and waste battery.
            repo.savedAccounts.collect { accounts ->
                val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
                val hasNet = isNetworkAvailable(cm)
                isConnected = hasNet

                // Remove deleted accounts from activeConfigs and PJSIP
                val currentIds = accounts.map { it.id }.toSet()
                val removedIds = activeConfigs.keys.toList().filter { it !in currentIds }
                removedIds.forEach { removedId ->
                    authFailedAccounts.remove(removedId)
                    retryAttempts.remove(removedId)
                    retryJobs.remove(removedId)?.cancel()
                    activeConfigs.remove(removedId)
                    SipEngine.removeAccount(removedId)
                }

                accounts.forEach { account ->
                    if (account.isEnabled) {
                        val active = activeConfigs[account.id]
                        val hasChanged = active == null ||
                                active.username != account.username ||
                                active.password != account.password ||
                                active.domain != account.domain ||
                                active.proxy != account.proxy ||
                                active.port != account.port ||
                                active.transport != account.transport ||
                                active.codec != account.codec ||
                                active.enabledCodecs != account.enabledCodecs ||
                                active.ecEnabled != account.ecEnabled ||
                                active.nsEnabled != account.nsEnabled ||
                                active.agcEnabled != account.agcEnabled ||
                                active.srtpMode != account.srtpMode ||
                                active.requireSecureSignaling != account.requireSecureSignaling ||
                                active.tlsVerifyServer != account.tlsVerifyServer ||
                                active.useSipsUri != account.useSipsUri ||
                                active.enableIce != account.enableIce ||
                                active.enableTurn != account.enableTurn

                        if (hasChanged) {
                            authFailedAccounts.remove(account.id)
                            activeConfigs[account.id] = account
                            if (hasNet) {
                                repo.updateRegStatus(account.id, RegStatus.REGISTERING, "Registering...")
                                SipEngine.addAccount(account)
                            } else {
                                repo.updateRegStatus(account.id, RegStatus.ERROR, "Offline (no internet)")
                            }
                        }
                    } else {
                        authFailedAccounts.remove(account.id)
                        retryAttempts.remove(account.id)
                        retryJobs.remove(account.id)?.cancel()
                        if (activeConfigs.containsKey(account.id)) {
                            activeConfigs.remove(account.id)
                            SipEngine.removeAccount(account.id)
                        }
                        scope.launch {
                            repo.updateRegStatus(account.id, RegStatus.UNREGISTERED, "Disabled")
                        }
                    }
                }
                if (accounts.any { it.isEnabled }) {
                    SipPushManager.scheduleKeepAliveAlarm(applicationContext, currentBatteryProfile)
                } else {
                    SipPushManager.cancelKeepAliveAlarm(applicationContext)
                }
            }
        }

        // Push global NAT traversal settings into the engine and re-add enabled
        // accounts whenever they change (Settings → Network). TURN is universal,
        // not per-account.
        scope.launch {
            combine(
                repo.turnServer,
                repo.turnUsername,
                repo.turnPassword,
                repo.turnTransport
            ) { server, user, pass, tp ->
                SipEngine.updateGlobalNatSettings(
                    server.ifBlank { null },
                    user.ifBlank { null },
                    pass,
                    tp
                )
            }.collect { }
        }

        scope.launch {
            SipEngine.registrationEvents.collect { event ->
                val (accountId, status, statusCode, reason) = event
                val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
                val hasNet = isNetworkAvailable(cm)
                isConnected = hasNet

                val effectiveStatus = if (!hasNet && status != RegStatus.UNREGISTERED) {
                    RegStatus.ERROR
                } else {
                    status
                }
                val statusText = when (effectiveStatus) {
                    RegStatus.REGISTERED -> "Registered (200 OK)"
                    RegStatus.REGISTERING -> "Registering..."
                    RegStatus.ERROR -> when {
                        !hasNet -> "Offline (no internet)"
                        statusCode > 0 && reason.isNotBlank() -> "Error ($statusCode): $reason"
                        statusCode > 0 -> "Error ($statusCode)"
                        reason.isNotBlank() -> reason
                        else -> "Error / Offline"
                    }
                    else -> "Unregistered"
                }
                repo.updateRegStatus(accountId, effectiveStatus, statusText)
                when {
                    effectiveStatus == RegStatus.REGISTERED -> {
                        retryAttempts.remove(accountId)
                        retryJobs.remove(accountId)?.cancel()
                        if (authFailedAccounts.remove(accountId)) {
                            Log.i("SipService", "Account $accountId re-registered, removed from auth-failed watchlist")
                        }
                    }
                    effectiveStatus == RegStatus.ERROR && isPermanentAuthFailure(statusCode) -> {
                        retryAttempts.remove(accountId)
                        retryJobs.remove(accountId)?.cancel()
                        authFailedAccounts.add(accountId)
                        Log.w("SipService", "Account $accountId permanent auth failure (code=$statusCode, reason=$reason). Pausing auto-retry until credentials change.")
                    }
                    effectiveStatus == RegStatus.UNREGISTERED -> {
                        authFailedAccounts.remove(accountId)
                        if (!hasNet || !activeConfigs.containsKey(accountId)) return@collect
                        scheduleExponentialRetry(accountId, statusCode, reason, isError = false)
                    }
                    effectiveStatus == RegStatus.ERROR -> {
                        // Non-permanent errors (e.g. DNS failure, 503 Network is unreachable)
                        authFailedAccounts.remove(accountId)
                        if (!hasNet) return@collect
                        scheduleExponentialRetry(accountId, statusCode, reason, isError = true)
                    }
                }
            }
        }

        // Sync Battery Profile + RFC 8599 Push settings into SipEngine & Doze heartbeat scheduler
        scope.launch {
            combine(
                repo.globalEcEnabled,
                repo.globalNsEnabled,
                repo.globalAgcEnabled
            ) { ec, ns, agc ->
                SipEngine.applyGlobalAudioSettings(ec, ns, agc)
            }.collect { }
        }

        scope.launch {
            combine(
                repo.batteryProfile,
                repo.pushEnabled,
                repo.pushProvider,
                repo.pushParam,
                repo.pushToken
            ) { profile, pushEnabled, provider, param, token ->
                currentBatteryProfile = profile
                SipEngine.updatePowerAndPushSettings(profile, pushEnabled, provider, param, token)
                val hasEnabled = repo.accounts.first().any { it.isEnabled }
                if (hasEnabled) {
                    SipPushManager.scheduleKeepAliveAlarm(applicationContext, profile)
                } else {
                    SipPushManager.cancelKeepAliveAlarm(applicationContext)
                }
            }.collect { }
        }
    }

    private fun observeCallState() {
        scope.launch {
            SipEngine.callSession.collect { session ->
                if (session == null) {
                    val sessionToLog = lastSession
                    if (sessionToLog != null) {
                        val duration = if (callStartTime > 0) (System.currentTimeMillis() - callStartTime) / 1000 else 0L
                        // D5: pull the final SIP disconnect code/reason from SipEngine's
                        // side-channel (StateFlow conflates the DISCONNECTED value for
                        // slow collectors, so we cannot rely on the session alone).
                        val pendingDisconnect = SipEngine.consumeDisconnectInfo()
                        val disconnectCode = sessionToLog.disconnectCode ?: pendingDisconnect?.first
                        val disconnectReason = sessionToLog.disconnectReason ?: pendingDisconnect?.second
                        Log.d("SipService", "Call ended: code=$disconnectCode reason=$disconnectReason (via session=${sessionToLog.disconnectCode}/${sessionToLog.disconnectReason}, sideChannel=${pendingDisconnect})")
                        val entry = com.voxa.sip.data.model.CallLogEntry(
                            id = sessionToLog.callLogId,
                            accountId = sessionToLog.accountId,
                            remoteUri = sessionToLog.remoteUri,
                            remoteDisplayName = sessionToLog.remoteDisplayName,
                            direction = sessionToLog.direction,
                            timestampMs = sessionToLog.startedAtMs,
                            durationSeconds = duration,
                            missed = !lastWasConfirmed && sessionToLog.direction == CallDirection.INCOMING,
                            disconnectCode = disconnectCode,
                            disconnectReason = disconnectReason
                        )
                        // D5: surface busy/no-answer/rejected as a toast so the user knows why.
                        if (disconnectCode != null && disconnectCode >= 300) {
                            val reasonText = buildString {
                                when (disconnectCode) {
                                    480 -> append("No Answer")
                                    486 -> append("Line Busy")
                                    487 -> append("Request Terminated")
                                    488 -> append("Media / Encryption Not Acceptable (488)")
                                    603 -> append("Call Declined")
                                    else -> append("Call Failed ($disconnectCode)")
                                }
                                if (!disconnectReason.isNullOrBlank() && disconnectCode != 480 && disconnectCode != 487) {
                                    append(" — ").append(disconnectReason)
                                }
                            }
                            withContext(Dispatchers.Main) {
                                android.widget.Toast.makeText(applicationContext, reasonText, android.widget.Toast.LENGTH_SHORT).show()
                            }
                        }
                        // Task 7 — TURN/media failure graceful degradation: if the call
                        // was torn down because its media transport errored (ICE/TURN
                        // allocation failure, relay quota exhausted, UDP blocked), show
                        // a clear user-visible message rather than letting the call
                        // screen just vanish / silently fail. Only set for calls that
                        // actually needed the relay — direct calls never hit this.
                        if (sessionToLog.callId == SipEngine.encryptionFailureToastShownFor) {
                            SipEngine.encryptionFailureToastShownFor = -1
                            withContext(Dispatchers.Main) {
                                android.widget.Toast.makeText(
                                    applicationContext,
                                    "Call blocked: Remote party does not support mandatory SRTP encryption",
                                    android.widget.Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                        if (sessionToLog.callId == SipEngine.mediaFailureToastShownFor) {
                            SipEngine.mediaFailureToastShownFor = -1
                            withContext(Dispatchers.Main) {
                                android.widget.Toast.makeText(
                                    applicationContext,
                                    "Call failed — network issue, please try again",
                                    android.widget.Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                        // Use the service scope so the write is tied to the service lifecycle
                        scope.launch(Dispatchers.IO) {
                            com.voxa.sip.data.repository.CallLogRepository.getInstance(applicationContext).insert(entry)
                        }
                        if (entry.missed && !(sessionToLog.isSystemDialerManaged && TelecomHelper.syncSystemCallLog)) {
                            showMissedCallNotification(this@SipService, sessionToLog.remoteDisplayName, sessionToLog.remoteUri)
                        }
                    }
                    ringtonePlayer.stopRingtone()
                    audioRouter.restoreAudio()

                    wakeLockManager.releaseWakeLock()
                    cancelIncomingNotification(this@SipService)
                    cancelMicGateNotification(this@SipService)
                    micGateCallId = -1
                    micGateAttempts = 0
                    micGateInFlight = false
                    lastMicFgsDeniedAtMs = 0L
                    lastMicFgsLogAtMs = 0L
                    CallMicGateActivity.clearResumedState()
                    sessionToLog?.callId?.let { SipConnectionService.disconnectCall(it) }
                    lastWasConfirmed = false
                    callStartTime = 0
                    activeCallStartTime = 0L
                    lastSession = null
                    autoRecordedCallId = -1
                    vibratedForCallId = -1

                    updateForegroundType(ForegroundServiceTypes.idleType(Build.VERSION.SDK_INT))
                } else {
                    val stateChanged = session.state != lastSession?.state
                    val speakerChanged = session.isSpeaker != lastSession?.isSpeaker

                    lastSession = session

                    audioManager.isMicrophoneMute = session.isMuted

                    when (session.state) {
                        // INCOMING fires on the PJSIP worker thread while the session is
                        // created on the app PjsipThread; if those race, the StateFlow
                        // collector can skip INCOMING (180 is answered immediately, so the
                        // value lands on EARLY). Handle both as "ringing" for an incoming
                        // call so the ringtone/wake locks/notification are never skipped.
                        CallState.INCOMING,
                        CallState.EARLY -> if (session.direction == CallDirection.INCOMING) {
                            if (!session.isSystemDialerManaged) {
                                if (audioManager.mode != AudioManager.MODE_NORMAL) {
                                    audioManager.mode = AudioManager.MODE_NORMAL
                                }
                                ringtonePlayer.playRingtone()
                                wakeLockManager.acquireWakeLockForIncoming()
                                if (speakerChanged) {
                                    audioRouter.routeAudioToSpeaker(session.isSpeaker)
                                }
                            } else {
                                // Google Phone owns the ringer and UI in SYSTEM_DIALER mode.
                                ringtonePlayer.stopRingtone()
                                cancelIncomingNotification(this@SipService)
                            }
                            wakeLockManager.acquireWakeLock()
                            if (ForegroundServiceTypes.shouldUsePhoneCallOnlyWhileRinging(
                                    directionIsIncoming = true,
                                    isSystemDialerManaged = session.isSystemDialerManaged,
                                    isAppForeground = com.voxa.sip.AppState.isForeground
                                )
                            ) {
                                updateForegroundType(ForegroundServiceTypes.activeCallFallbackType(Build.VERSION.SDK_INT))
                            } else {
                                promoteCallAudioForegroundNow(reopenCallAudioIfPromoted = true)
                            }
                        } else {
                            applyActiveCallProgress(session, stateChanged, speakerChanged)
                        }
                        CallState.CONFIRMED -> {
                            promoteCallAudioForegroundNow(reopenCallAudioIfPromoted = true)
                            if (audioManager.mode != AudioManager.MODE_IN_COMMUNICATION) {
                                audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
                            }
                            audioManager.isMicrophoneMute = session.isMuted
                            ringtonePlayer.stopRingtone()

                            if (vibratedForCallId != session.callId && !SipEngine.isDndActive()) {
                                vibratedForCallId = session.callId
                                triggerCallConnectVibration()
                            }

                            if (stateChanged || speakerChanged) {
                                scope.launch {
                                    if (stateChanged) delay(300)
                                    val liveNow = SipEngine.callSession.value
                                    if (liveNow == null || liveNow.callId != session.callId || liveNow.state == CallState.DISCONNECTED) {
                                        return@launch
                                    }
                                    if (!liveNow.isSystemDialerManaged) {
                                        audioRouter.routeAudioToDefault()
                                    }
                                    // Give the OS 150 ms to switch the physical audio
                                    // device (setCommunicationDevice is asynchronous on
                                    // many OEMs), then tell PJSIP to re-open its
                                    // AudioRecord/AudioTrack so it captures from the
                                    // new device instead of the old one.
                                    if (speakerChanged) {
                                        delay(150)
                                        val callId = SipEngine.callSession.value?.callId ?: -1
                                        if (callId >= 0) {
                                            SipEngine.reconnectAudioPathForCall(callId)
                                        }
                                    }
                                }
                            }

                            wakeLockManager.acquireWakeLock()
                            if (proximityWakeLockEnabled && !session.isSystemDialerManaged && !session.isSpeaker) {
                                wakeLockManager.acquireProximityWakeLock()
                            } else {
                                wakeLockManager.releaseProximityWakeLock()
                            }
                            lastWasConfirmed = true
                            if (callStartTime == 0L) {
                                callStartTime = System.currentTimeMillis()
                                activeCallStartTime = callStartTime
                            }
                            promoteCallAudioForegroundNow(reopenCallAudioIfPromoted = true)
                            autoStartRecordingIfEnabled(session)

                            if (!com.voxa.sip.AppState.isForeground && !session.isSystemDialerManaged) {
                                showCallNotificationStatic(this@SipService, session.remoteDisplayName, session.callId)
                            } else if (session.isSystemDialerManaged) {
                                cancelIncomingNotification(this@SipService)
                            }
                        }
                        CallState.CALLING, CallState.CONNECTING -> {
                            applyActiveCallProgress(session, stateChanged, speakerChanged)
                        }
                        else -> {
                            if (speakerChanged && !session.isSystemDialerManaged) {
                                audioRouter.routeAudioToDefault()
                            }
                        }
                    }
                }
            }
        }
    }

    /** Applies the dialing/progress handling for OUTGOING calls (CALLING / EARLY / CONNECTING). */
    private fun applyActiveCallProgress(
        session: com.voxa.sip.data.model.CallSession,
        stateChanged: Boolean,
        speakerChanged: Boolean
    ) {
        if (audioManager.mode != AudioManager.MODE_IN_COMMUNICATION) {
            audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        }
        if ((stateChanged || speakerChanged) && !session.isSystemDialerManaged) {
            audioRouter.routeAudioToDefault()
        }
        wakeLockManager.acquireWakeLock()
        if (proximityWakeLockEnabled && !session.isSystemDialerManaged && !session.isSpeaker) {
            wakeLockManager.acquireProximityWakeLock()
        } else {
            wakeLockManager.releaseProximityWakeLock()
        }
        promoteCallAudioForegroundNow(reopenCallAudioIfPromoted = true)

        if (!com.voxa.sip.AppState.isForeground && !session.isSystemDialerManaged) {
            showCallNotificationStatic(this@SipService, session.remoteDisplayName, session.callId)
        } else if (session.isSystemDialerManaged) {
            cancelIncomingNotification(this@SipService)
        }
    }

    private suspend fun autoStartRecordingIfEnabled(session: com.voxa.sip.data.model.CallSession) {
        try {
            if (autoRecordedCallId == session.callId) return
            if (session.isRecording || session.isRecordingPending) return

            val enabled = repo.autoRecordEnabled.first()
            if (!enabled) return

            autoRecordedCallId = session.callId
            Log.d("SipService", "Auto-recording call ${session.callId}")
            RecordingManager.startRecording(applicationContext, session)
        } catch (e: Exception) {
            Log.e("SipService", "Auto-record failed: ${e.message}", e)
        }
    }

    /**
     * Promotes this service to the call foreground types and takes the microphone for
     * the connection that is about to be placed or answered through Telecom.
     */
    private fun prepareCallAudioPath() {
        try {
            // A call is being placed or answered right now. If the service hasn't promoted
            // to foreground yet, claim activeCallType now; otherwise promote through
            // promoteCallAudioForegroundNow so gaining TYPE_MICROPHONE reopens capture.
            if (lastForegroundType == -1) {
                startServiceForeground(assumeActiveCall = true)
            } else {
                promoteCallAudioForegroundNow(reopenCallAudioIfPromoted = true)
            }
            audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
            audioManager.isMicrophoneMute = false
            audioRouter.requestAudioFocus()
            Log.d("SipService", "Call audio prepared before SIP media: mic-typed FGS + communication mode")
        } catch (e: Exception) {
            Log.e("SipService", "prepareCallAudioPath failed: ${e.message}", e)
        }
    }

    internal fun promoteCallAudioForegroundNow(
        reopenCallAudioIfPromoted: Boolean = false,
        bypassSecurityThrottle: Boolean = false
    ) {
        val activeType = ForegroundServiceTypes.activeCallType(Build.VERSION.SDK_INT)
        var previousType = 0
        var currentType = 0
        val nowMs = android.os.SystemClock.elapsedRealtime()
        synchronized(foregroundLock) {
            previousType = lastForegroundType
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && lastForegroundType == activeType) {
                return
            }
            if (!bypassSecurityThrottle &&
                lastMicFgsDeniedAtMs > 0L &&
                nowMs - lastMicFgsDeniedAtMs < 2_000L &&
                lastForegroundType == ForegroundServiceTypes.activeCallFallbackType(Build.VERSION.SDK_INT)
            ) {
                currentType = lastForegroundType
            } else {
                try {
                    updateForegroundType(activeType, logSecurityFailure = bypassSecurityThrottle || nowMs - lastMicFgsLogAtMs > 2_000L)
                } catch (e: Throwable) {
                    Log.w("SipService", "promoteCallAudioForegroundNow failed: ${e.message}")
                    SipLogger.log("SipService", "promoteCallAudioForegroundNow failed: ${e.message}")
                }
                currentType = lastForegroundType
            }
        }
        val gainedMicrophone =
            (previousType and ForegroundServiceTypes.TYPE_MICROPHONE) == 0 &&
                (currentType and ForegroundServiceTypes.TYPE_MICROPHONE) != 0
        if (gainedMicrophone) {
            lastMicFgsDeniedAtMs = 0L
            micGateInFlight = false
            cancelMicGateNotification(this)
        }
        val activeSession = SipEngine.callSession.value
        if (reopenCallAudioIfPromoted && gainedMicrophone) {
            if (activeSession != null && activeSession.callId >= 0 &&
                activeSession.state != CallState.DISCONNECTED
            ) {
                SipLogger.log(
                    "SipService",
                    "FGS promoted $previousType -> $currentType (mic granted) — reopening call audio"
                )
                SipEngine.forceAudioDevicesForCall()
                SipEngine.reconnectAudioPathForCall(activeSession.callId)
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            !ForegroundServiceTypes.allowsMicrophone(currentType) &&
            !bypassSecurityThrottle &&
            activeSession != null &&
            activeSession.callId >= 0 &&
            (activeSession.state == CallState.CONNECTING || activeSession.state == CallState.CONFIRMED)
        ) {
            launchMicGateIfNeeded(activeSession.callId, "fgs_mic_denied")
        }
    }

    internal fun handleMicGateResumed(callId: Int) {
        micGateInFlight = false
        lastMicFgsDeniedAtMs = 0L
        promoteCallAudioForegroundNow(reopenCallAudioIfPromoted = true, bypassSecurityThrottle = true)
        SipLogger.log("SipService", "handleMicGateResumed(callId=$callId): FGS type=$lastForegroundType")
    }

    internal fun launchMicGateIfNeeded(callId: Int, reason: String) {
        if (callId < 0) return
        if (micGateCallId != callId) {
            micGateCallId = callId
            micGateAttempts = 0
            micGateInFlight = false
        }
        if (!ForegroundServiceTypes.shouldLaunchMicGate(
                sdkInt = Build.VERSION.SDK_INT,
                hasMicrophoneFgs = ForegroundServiceTypes.allowsMicrophone(lastForegroundType),
                attemptsForCall = micGateAttempts,
                inFlight = micGateInFlight
            )
        ) {
            return
        }
        micGateAttempts++
        micGateInFlight = true
        SipLogger.log("CallMicGate", "launching trampoline attempt #$micGateAttempts for callId=$callId (reason=$reason)")
        mainHandler.post {
            try {
                startActivity(CallMicGateActivity.createIntent(this, callId))
            } catch (e: Throwable) {
                SipLogger.log("CallMicGate", "direct startActivity failed for callId=$callId: ${e.message}")
            }
            mainHandler.postDelayed({
                val live = SipEngine.callSession.value
                val stillActive = live != null && live.callId == callId && live.state != CallState.DISCONNECTED
                if (!stillActive) {
                    micGateInFlight = false
                    cancelMicGateNotification(this)
                    return@postDelayed
                }
                if (ForegroundServiceTypes.allowsMicrophone(lastForegroundType)) {
                    micGateInFlight = false
                    return@postDelayed
                }
                if (!CallMicGateActivity.hasResumedForCall(callId)) {
                    SipLogger.log("CallMicGate", "direct launch did not resume in 300ms — posting silent full-screen gate for callId=$callId")
                    postMicGateNotification(this, callId)
                }
                mainHandler.postDelayed({
                    micGateInFlight = false
                    cancelMicGateNotification(this)
                }, 1_500L)
            }, 300L)
        }
    }

    private fun startServiceForeground(assumeActiveCall: Boolean = false) {
        synchronized(foregroundLock) {
            try {
                val notification = buildServiceNotification(this)
                val session = SipEngine.callSession.value
                val callInProgress = assumeActiveCall ||
                    (session != null && session.state != CallState.DISCONNECTED) ||
                    SipConnectionService.hasLiveConnections() ||
                    SipConnectionService.hasPendingDial()
                val initialType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    if (callInProgress) {
                        ForegroundServiceTypes.activeCallType(Build.VERSION.SDK_INT)
                    } else {
                        ForegroundServiceTypes.idleType(Build.VERSION.SDK_INT)
                    }
                } else 0

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    try {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                            androidx.core.app.ServiceCompat.startForeground(
                                this,
                                NOTIF_ID_SERVICE,
                                notification,
                                initialType
                            )
                        } else {
                            startForeground(NOTIF_ID_SERVICE, notification, initialType)
                        }
                        lastForegroundType = initialType
                        Log.d("SipService", "Started FGS with type $initialType")
                        SipLogger.log(
                            "SipService",
                            "FGS started: type=$initialType (callInProgress=$callInProgress)"
                        )
                    } catch (e: Exception) {
                        Log.w("SipService", "Failed to start FGS with type $initialType: ${e.message}")
                        SipLogger.log(
                            "SipService",
                            "FGS start type=$initialType failed (${e.javaClass.simpleName}: ${e.message})"
                        )
                        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                            startForeground(NOTIF_ID_SERVICE, notification)
                            lastForegroundType = 0
                        } else {
                            throw e
                        }
                    }
                } else {
                    startForeground(NOTIF_ID_SERVICE, notification)
                    lastForegroundType = 0
                }
            } catch (e: Throwable) {
                Log.e("SipService", "startServiceForeground failed", e)
                val session = SipEngine.callSession.value
                val callInProgress = assumeActiveCall ||
                    (session != null && session.state != CallState.DISCONNECTED) ||
                    SipConnectionService.hasLiveConnections() ||
                    SipConnectionService.hasPendingDial()
                if (!ForegroundServiceTypes.shouldStopAfterForegroundFailure(callInProgress)) {
                    // Killing the service here also kills the live call, and with it the SIP
                    // dialog and the far-end audio. Degrade to the non-while-in-use phoneCall
                    // type (real PHONE_CALL=4) so the process survives the refused promotion
                    // and can still promote to phoneCall|microphone on CONFIRMED/answer.
                    val fallbackType = ForegroundServiceTypes.activeCallFallbackType(Build.VERSION.SDK_INT)
                    try {
                        val notification = buildServiceNotification(this)
                        if (fallbackType != 0) {
                            androidx.core.app.ServiceCompat.startForeground(
                                this,
                                NOTIF_ID_SERVICE,
                                notification,
                                fallbackType
                            )
                        } else {
                            startForeground(NOTIF_ID_SERVICE, notification)
                        }
                        lastForegroundType = fallbackType
                        Log.w(
                            "SipService",
                            "Fell back to phoneCall ($fallbackType) foreground promotion to keep the call alive"
                        )
                        SipLogger.log(
                            "SipService",
                            "FGS fallback: type=$fallbackType (mic permission/FGS blocked for active call)"
                        )
                        return
                    } catch (fallbackError: Throwable) {
                        Log.e("SipService", "phoneCall foreground fallback failed", fallbackError)
                        SipLogger.log(
                            "SipService",
                            "FGS fallback type=$fallbackType failed: ${fallbackError.message}"
                        )
                    }
                }
                // Never stay alive as a service started via startForegroundService()
                // without having promoted itself to foreground. The system would kill
                // the whole process anyway via ForegroundServiceDidNotStartInTimeException.
                try {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                } catch (_: Throwable) {
                }
                stopSelf()
            }
        }
    }

    private fun updateForegroundType(type: Int, logSecurityFailure: Boolean = true) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            synchronized(foregroundLock) {
                if (lastForegroundType == type) return
                val notification = buildServiceNotification(this)
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        androidx.core.app.ServiceCompat.startForeground(
                            this,
                            NOTIF_ID_SERVICE,
                            notification,
                            type
                        )
                    } else {
                        startForeground(NOTIF_ID_SERVICE, notification, type)
                    }
                    lastForegroundType = type
                    lastMicFgsDeniedAtMs = 0L
                    SipLogger.log("SipService", "FGS updated to type=$type")
                } catch (e: Exception) {
                    Log.w("SipService", "Failed to update FGS type to $type: ${e.message}")
                    if (e is SecurityException && ForegroundServiceTypes.allowsMicrophone(type)) {
                        val nowMs = android.os.SystemClock.elapsedRealtime()
                        lastMicFgsDeniedAtMs = nowMs
                        if (logSecurityFailure) {
                            lastMicFgsLogAtMs = nowMs
                            SipLogger.log(
                                "SipService",
                                "FGS update to type=$type failed (${e.javaClass.simpleName}: ${e.message})"
                            )
                        }
                    } else {
                        SipLogger.log(
                            "SipService",
                            "FGS update to type=$type failed (${e.javaClass.simpleName}: ${e.message})"
                        )
                    }
                    if (type == ForegroundServiceTypes.activeCallType(Build.VERSION.SDK_INT)) {
                        val fallback = ForegroundServiceTypes.activeCallFallbackType(Build.VERSION.SDK_INT)
                        if (fallback != 0 && fallback != type && lastForegroundType != fallback) {
                            try {
                                androidx.core.app.ServiceCompat.startForeground(
                                    this,
                                    NOTIF_ID_SERVICE,
                                    notification,
                                    fallback
                                )
                                lastForegroundType = fallback
                                SipLogger.log(
                                    "SipService",
                                    "FGS update fell back to type=$fallback"
                                )
                            } catch (fallbackError: Exception) {
                                Log.e("SipService", "Fallback FGS type update to $fallback failed", fallbackError)
                                SipLogger.log(
                                    "SipService",
                                    "FGS update fallback to $fallback failed: ${fallbackError.message}"
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * Exponential backoff retry scheduler (15s -> 30s -> 60s -> 180s -> 300s) to prevent
     * battery-draining 10-second reconnect storms when a SIP server or captive Wi-Fi is down.
     */
    private fun scheduleExponentialRetry(accountId: String, statusCode: Int, reason: String, isError: Boolean) {
        if (accountId in authFailedAccounts) return
        val attempt = (retryAttempts[accountId] ?: 0) + 1
        retryAttempts[accountId] = attempt
        val backoffMs = when {
            !isError && attempt == 1 -> 10_000L
            attempt == 1 -> 15_000L
            attempt == 2 -> 30_000L
            attempt == 3 -> 60_000L
            attempt == 4 -> 180_000L
            else -> 300_000L
        }
        retryJobs[accountId]?.cancel()
        Log.w("SipService", "Account $accountId retry #$attempt (code=$statusCode, reason=$reason) scheduled in ${backoffMs / 1000}s")
        retryJobs[accountId] = scope.launch(Dispatchers.IO) {
            delay(backoffMs)
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            if (!isNetworkAvailable(cm)) {
                repo.updateRegStatus(accountId, RegStatus.ERROR, "Offline (no internet)")
                return@launch
            }
            val freshAcc = repo.accounts.first().firstOrNull { it.id == accountId } ?: return@launch
            if (!freshAcc.isEnabled || freshAcc.regStatus == RegStatus.REGISTERED || accountId in authFailedAccounts) {
                return@launch
            }
            val hasActiveCall = (SipEngine.callSession.value != null &&
                SipEngine.callSession.value?.state != CallState.DISCONNECTED) ||
                SipConnectionService.hasLiveConnections() ||
                SipConnectionService.hasPendingDial()
            if (hasActiveCall) {
                Log.d("SipService", "Deferring retry for $accountId while a call is active")
                return@launch
            }
            repo.updateRegStatus(accountId, RegStatus.REGISTERING, "Registering...")
            if (isError && (statusCode == 503 || statusCode == 408 || statusCode == 0)) {
                SipEngine.reconnectOnNetworkChange(cm.activeNetwork, applicationContext)
            } else {
                SipEngine.addAccount(freshAcc)
            }
        }
    }

    /**
     * Battery-efficient Doze heartbeat & Push wake handler.
     * Acquires a short burst lock ONLY while needed and releases it immediately once done,
     * letting the CPU return to deep sleep without holding lingering wake locks.
     */
    private fun handleDozeKeepAliveHeartbeat(forceRefresh: Boolean) {
        if (!::repo.isInitialized || !::wakeLockManager.isInitialized) return
        val burstMs = if (forceRefresh) 10_000L else 5_000L
        wakeLockManager.acquireShortBurstWakeLock(burstMs, if (forceRefresh) "push_wake" else "doze_heartbeat")
        scope.launch(Dispatchers.IO) {
            var refreshedAny = false
            var keepAliveCancelled = false
            try {
                val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
                val hasNet = isNetworkAvailable(cm)
                isConnected = hasNet
                val enabledAccounts = repo.accounts.first().filter { it.isEnabled }
                if (enabledAccounts.isEmpty()) {
                    SipPushManager.cancelKeepAliveAlarm(applicationContext)
                    keepAliveCancelled = true
                    return@launch
                }
                if (!hasNet) {
                    enabledAccounts.forEach { acc ->
                        if (acc.regStatus != RegStatus.ERROR || acc.regStatusText != "Offline (no internet)") {
                            repo.updateRegStatus(acc.id, RegStatus.ERROR, "Offline (no internet)")
                        }
                    }
                    return@launch
                }

                if (SipEngine.endpoint == null) {
                    withContext(Dispatchers.Main) {
                        SipEngine.init(applicationContext)
                    }
                    var waited = 0
                    while (SipEngine.endpoint == null && waited < 2000) {
                        delay(100)
                        waited += 100
                    }
                }

                val hasActiveCall = SipEngine.callSession.value != null &&
                    SipEngine.callSession.value?.state != CallState.DISCONNECTED
                if (!forceRefresh && hasActiveCall) {
                    Log.d("SipService", "Heartbeat: active call in progress — skipping registration refresh")
                } else {
                    for (account in enabledAccounts) {
                        if (account.id in authFailedAccounts) continue
                        // Refresh even locally-cached REGISTERED accounts during Doze heartbeats so
                        // carrier NAT pinholes stay open when PJSIP's timer was frozen in sleep.
                        if (!forceRefresh && account.regStatus == RegStatus.REGISTERING) continue

                        refreshedAny = true
                        Log.d("SipService", "Heartbeat(force=$forceRefresh): refreshing account ${account.id}")
                        if (SipEngine.accountConfigs.containsKey(account.id)) {
                            SipEngine.reconnectAccount(account.id)
                        } else {
                            SipEngine.addAccount(account)
                        }
                    }
                    if (refreshedAny) {
                        delay(2_500)
                    }
                }
            } catch (e: Throwable) {
                Log.w("SipService", "Heartbeat error: ${e.message}")
            } finally {
                if (!keepAliveCancelled) {
                    SipPushManager.scheduleKeepAliveAlarm(applicationContext, currentBatteryProfile)
                }
                // Release burst wake lock immediately so CPU returns to deep sleep
                if (SipEngine.callSession.value == null) {
                    wakeLockManager.releaseBurstWakeLock()
                }
            }
        }
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        val session = SipEngine.callSession.value
        Log.w("SipService", "FGS timeout received (startId=$startId, type=$fgsType, callState=${session?.state}) — stopping service cleanly")
        SipLogger.log("SipService", "FGS timeout received (startId=$startId, type=$fgsType, callState=${session?.state})")
        stopSelf()
    }

    override fun onDestroy() {
        if (liveInstance === this) liveInstance = null
        lastForegroundType = -1
        hasSeenInitialNetworkCallback = false
        SipPushManager.cancelKeepAliveAlarm(applicationContext)
        networkCallback?.let { cb ->
            try {
                val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
                cm.unregisterNetworkCallback(cb)
            } catch (_: Throwable) {}
            networkCallback = null
        }
        if (::ringtonePlayer.isInitialized) {
            ringtonePlayer.destroy()
        }
        if (::wakeLockManager.isInitialized) {
            wakeLockManager.releaseWakeLock()
        }
        val lastLiveInstance = SipEngine.releaseServiceInstance()
        if (lastLiveInstance) {
            kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
                try {
                    SipEngine.destroy()
                } catch (_: Exception) {}
            }
        } else {
            // Another SipService instance is alive (Telecom restarts the service for a
            // Google Phone call): keep its endpoint, accounts and registration intact.
            Log.w("SipService", "onDestroy: another instance is alive — keeping the PJSIP engine")
        }
        scope.cancel()
        super.onDestroy()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // If the user swiped the app away from recents, keep the service running
        // to continue receiving calls (this is a VoIP app).
        // But if the app was explicitly exited via the Exit button,
        // the service is stopped before this is called.
        super.onTaskRemoved(rootIntent)
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
