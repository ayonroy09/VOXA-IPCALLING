package com.voxa.sip.service

import com.voxa.sip.BuildConfig
import android.content.Context
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import com.voxa.sip.data.model.*
import com.voxa.sip.data.model.CallSession
import com.voxa.sip.data.model.CallState
import com.voxa.sip.data.model.SipAccount
import com.voxa.sip.util.DeviceUtil
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.channels.BufferOverflow
import org.pjsip.pjsua2.*

object SipEngine {

    private const val TAG = "SipEngine"

    // ------------------------------------------------------------------
    // PJSIP thread-safety serialization.
    //
    // pjsua2 (PJSIP 2.18) requires thread registration and strict locking:
    // native callbacks arrive on the internal SIP worker thread, and ANY concurrent
    // call into a pjsua2 object from another thread (call.info, audDevManager,
    // startTransmit, delete, hangup, ...) can corrupt dialog mutex ownership.
    //
    //   os_core_unix.c:1309 pj_mutex_unlock(): assertion "mutex->owner ==
    //   pj_thread_this()" failed   (SIGABRT, seen repeatedly in logcat)
    //
    // The correct pattern (used by Linphone) is a single "PJSIP thread": one
    // dedicated serialized executor that owns the endpoint until it is fully
    // initialized, and through which all app-initiated calls are funneled. That
    // way only two threads ever touch native objects — the SIP worker (callbacks)
    // and this single app-side thread (API calls) — and they never run the same
    // dialog operation at the same time.
    //
    // We keep the endpoint creation/init racing-free by posting init to this
    // thread; every public API (makeCall, answerCall, hangupCall, mute, volume,
    // DTMF, hold, recording, device/EC forced setup) is queued here too.
    // ------------------------------------------------------------------
    private val threadLock = Any()
    private var pjsipThread: HandlerThread? = null
    private var pjsipHandler: Handler? = null
    private val pjsipOps = java.util.concurrent.atomic.AtomicLong(0)

    /**
     * Global monitor that serializes EVERY native pjsua2 call — API calls on the
     * app threads AND callbacks on the SIP worker thread. PJSIP dialog mutexes are
     * not safe across threads; holding this lock while touching any pjsua2 object
     * guarantees no two threads are ever inside native code at the same moment.
     */
    internal val pjsipLock = Any()

    /** Queue [block] to run on the single PJSIP thread (serialized). */
    internal fun runOnPjsipThread(block: () -> Unit) {
        val h = pjsipHandler
        if (h != null) {
            h.post(block)
        } else {
            // No thread yet (pre-init or after destroy): run inline on a best-effort
            // basis. During destroy the endpoint is null, so native calls will no-op.
            try {
                block()
            } catch (e: Throwable) {
                log("runOnPjsipThread (no thread): ${e.message}", true)
            }
        }
    }

    /**
     * Blocking variant used by callers that need the result (makeCall, addAccount).
     * Only call from a non-main thread — the callers (Telecom ConnectionService and
     * SipService coroutines) all run on Dispatchers.IO.
     */
    internal fun <T> runOnPjsipThreadAndWait(block: () -> T): T? {
        val h = pjsipHandler
        if (h == null) {
            return try { block() } catch (e: Throwable) {
                log("runOnPjsipThreadAndWait (no thread): ${e.message}", true)
                null
            }
        }
        if (Thread.currentThread() === pjsipThread) {
            return try { block() } catch (e: Throwable) {
                log("runOnPjsipThreadAndWait (already on thread): ${e.message}", true)
                null
            }
        }
        val latch = java.util.concurrent.CountDownLatch(1)
        var result: T? = null
        var error: Throwable? = null
        h.post {
            try {
                result = block()
            } catch (e: Throwable) {
                error = e
            } finally {
                latch.countDown()
            }
        }
        try {
            latch.await(10, java.util.concurrent.TimeUnit.SECONDS)
        } catch (e: InterruptedException) {
            log("runOnPjsipThreadAndWait interrupted: ${e.message}", true)
            Thread.currentThread().interrupt()
        }
        error?.let {
            log("runOnPjsipThreadAndWait error: ${it.message}", true)
        }
        return result
    }

    private fun ensurePjsipThread() {
        synchronized(threadLock) {
            if (pjsipThread != null && pjsipThread?.isAlive == true && pjsipHandler != null) return
            val t = HandlerThread("PjsipThread").apply { start() }
            pjsipThread = t
            pjsipHandler = Handler(t.looper)
            // Post registration so the constant thread the worker sees is this one.
            Handler(t.looper).post {
                registerCurrentThreadEx()
                log("PJSIP app thread ready: ${Thread.currentThread().name}", false)
            }
        }
    }

    private fun stopPjsipThread() {
        synchronized(threadLock) {
            try {
                pjsipHandler?.removeCallbacksAndMessages(null)
            } catch (_: Throwable) {}
            try {
                pjsipThread?.quitSafely()
            } catch (_: Throwable) {}
            pjsipThread = null
            pjsipHandler = null
        }
    }

    @Volatile
    internal var endpoint: Endpoint? = null
    private var isLibraryLoaded = false
    internal val accountMap = java.util.concurrent.ConcurrentHashMap<String, SipAccountDelegate>()
    internal val accountConfigs = java.util.concurrent.ConcurrentHashMap<String, SipAccount>()
    internal val callMap = java.util.concurrent.ConcurrentHashMap<Int, SipCallDelegate>()
    internal val registeredThreads = java.util.Collections.synchronizedSet(mutableSetOf<Long>())
    internal val localHangupCauses = java.util.concurrent.ConcurrentHashMap<Int, Int>()

    /** Track the native call object for a pending outgoing call (callId == -1) so we can cancel it if user hangs up before makeCall returns. */
    @Volatile internal var pendingOutgoingCall: SipCallDelegate? = null

    private val transportManager = SipTransportManager()

    internal lateinit var audioManager: AudioManager
    internal var audioRouter: SipAudioRouter? = null
    internal var appContext: android.content.Context? = null

    internal fun probeDir(): java.io.File? =
        appContext?.let { ctx ->
            java.io.File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "probes")
                .apply { if (!exists()) mkdirs() }
        }

    private val initLock = Any()
    private var initCallCount = 0

    /**
     * Live SipService instances sharing this singleton engine.
     *
     * Telecom cold-starts SipService to place a Google Phone call, and the previous
     * instance can be torn down at the same moment. Without this count the old
     * instance's onDestroy() destroyed the endpoint the new instance was dialing on
     * ("endpoint is null" then "account not found in accountMap").
     */
    private val liveServiceInstances = java.util.concurrent.atomic.AtomicInteger(0)

    /** Called by SipService.onCreate, before the engine is initialised. */
    fun acquireServiceInstance() {
        liveServiceInstances.incrementAndGet()
    }

    /** Called by SipService.onDestroy. True when this was the last live instance. */
    fun releaseServiceInstance(): Boolean =
        liveServiceInstances.updateAndGet { if (it > 0) it - 1 else 0 } == 0

    internal fun hasLiveServiceInstance(): Boolean = liveServiceInstances.get() > 0

    internal val _callSession = MutableStateFlow<CallSession?>(null)
    val callSession: StateFlow<CallSession?> = _callSession.asStateFlow()

    // A2: the audio route as CONFIRMED by Telecom via onCallAudioStateChanged.
    // This only fires once the framework has actually switched the route
    // (i.e. the Bluetooth SCO link is established), so it is the reliable signal
    // for "Bluetooth audio is live" instead of assuming it from device presence.
    private val _confirmedAudioRoute = MutableStateFlow<AudioDeviceMode?>(null)
    val confirmedAudioRoute: StateFlow<AudioDeviceMode?> = _confirmedAudioRoute.asStateFlow()

    fun setConfirmedAudioRoute(route: AudioDeviceMode) {
        _confirmedAudioRoute.value = route
    }

    internal val _registrationEvents = MutableSharedFlow<RegistrationEvent>(
        replay = 0,
        extraBufferCapacity = 16,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val registrationEvents: SharedFlow<RegistrationEvent> = _registrationEvents.asSharedFlow()

    /** Accounts whose last reported registration state was REGISTERED. */
    private val registeredAccounts: MutableSet<String> =
        java.util.Collections.synchronizedSet(mutableSetOf<String>())

    /** True when this account's most recent REGISTER succeeded. */
    fun isAccountRegistered(accountId: String): Boolean = registeredAccounts.contains(accountId)

    /** Records the registration state and forwards it to [registrationEvents] consumers. */
    internal fun publishRegistrationEvent(event: RegistrationEvent) {
        if (event.status == RegStatus.REGISTERED) {
            registeredAccounts.add(event.accountId)
        } else {
            registeredAccounts.remove(event.accountId)
        }
        _registrationEvents.tryEmit(event)
    }

    @Volatile
    var onIncomingCall: ((CallSession) -> Unit)? = null
    @Volatile
    var onOutgoingCallStarted: ((CallSession) -> Unit)? = null
    @Volatile
    var onCallDisconnected: ((callId: Int) -> Unit)? = null

    // Recorder is written/deleted from two threads: the PJSIP worker (call
    // callbacks under pjsipLock) and the PJSIP handler thread (startRecording/
    // stopRecording). Making the reference volatile ensures every reader sees
    // the latest value, and all native delete() calls are serialized under
    // pjsipLock (see startRecording/stopRecording) to prevent double-delete.
    @Volatile
    internal var recorder: org.pjsip.pjsua2.AudioMediaRecorder? = null
    private var logWriter: LogWriter? = null

    @Volatile private var _dndActive = false
    fun setDndActive(active: Boolean) { _dndActive = active }
    fun isDndActive(): Boolean = _dndActive

    private var currentEcEnabled = false
    private var currentNsEnabled = false
    private var currentAgcEnabled = true

    @Volatile
    private var globalEcEnabled = false
    @Volatile
    private var globalNsEnabled = false
    @Volatile
    private var globalAgcEnabled = true

    /**
     * Global audio-processing preferences (Software Echo Cancellation, Software Noise
     * Suppression, Auto Gain Control) chosen in Settings.
     *
     * Off by default so Android's platform HAL handles AEC/NS cleanly without stacking
     * duplicate processing; applied when explicitly opted in globally or per account
     * (never calling `setEcOptions(0, 0)`, which disables platform hardware AEC).
     */
    fun applyGlobalAudioSettings(ec: Boolean, ns: Boolean, agc: Boolean) {
        globalEcEnabled = ec
        globalNsEnabled = ns
        globalAgcEnabled = agc
        val activeAcc = _callSession.value?.accountId?.let { accountConfigs[it] }
        val (resolvedEc, resolvedNs) = EchoControl.resolveAudioProcessing(
            globalEcEnabled = ec,
            globalNsEnabled = ns,
            accountEcEnabled = activeAcc?.ecEnabled ?: false,
            accountNsEnabled = activeAcc?.nsEnabled ?: false
        )
        currentEcEnabled = resolvedEc
        currentNsEnabled = resolvedNs
        currentAgcEnabled = agc || (activeAcc?.agcEnabled ?: false)
        log("Global audio settings: EC=$ec, NS=$ns, AGC=$agc (resolved software EC=$resolvedEc, NS=$resolvedNs)")
        if (endpoint != null && callMap.isNotEmpty() && resolvedEc) {
            runOnPjsipThread {
                registerCurrentThreadEx()
                synchronized(pjsipLock) {
                    endpoint?.audDevManager()?.let { applyEchoCancellationLocked(it) }
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // Global NAT traversal (TURN relay) settings — universal, applies to ALL
    // accounts (configured once in Settings → Network). ICE + STUN + IPv6 handle
    // most NAT types for free; TURN is only a fallback for symmetric/CGNAT where
    // no amount of STUN tuning helps. Credentials are user-supplied, never baked
    // into the app.
    // ------------------------------------------------------------------
    @Volatile
    private var globalTurnServer: String? = ""
    @Volatile
    private var globalTurnUsername: String? = ""
    @Volatile
    private var globalTurnPassword: String? = ""
    @Volatile
    private var globalTurnTransport: TurnTransport = TurnTransport.UDP

    @Volatile
    private var globalBatteryProfile: BatteryProfile = BatteryProfile.BALANCED
    @Volatile
    private var globalPushContactParams: String = ""

    fun updatePowerAndPushSettings(
        profile: BatteryProfile,
        pushEnabled: Boolean,
        pushProvider: String,
        pushParam: String,
        pushToken: String
    ) {
        val newParams = SipPushManager.buildRfc8599ContactParams(
            pushEnabled = pushEnabled,
            provider = pushProvider,
            appParam = pushParam,
            token = pushToken
        )
        val changed = globalBatteryProfile != profile || globalPushContactParams != newParams
        globalBatteryProfile = profile
        globalPushContactParams = newParams
        if (!changed) return
        log("Power/Push settings updated: profile=$profile, rfc8599Push=${newParams.isNotBlank()}", false)
        val fresh = accountConfigs.values.toList()
        if (fresh.isNotEmpty() && callMap.isEmpty() && _callSession.value == null &&
            !SipConnectionService.hasLiveConnections() && !SipConnectionService.hasPendingDial()
        ) {
            runOnPjsipThread {
                fresh.forEach { reAddAccountIfNeeded(it) }
            }
        }
    }

    /**
     * Called by SipService whenever the global NAT settings change. Re-applies
     * them by re-adding all enabled accounts so the new TURN config takes effect
     * without a restart. Never interrupts an active call.
     */
    fun updateGlobalNatSettings(server: String?, username: String?, password: String?, transport: TurnTransport) {
        val normServer = server?.trim().orEmpty()
        val normUser = username?.trim().orEmpty()
        val normPass = password?.trim().orEmpty()
        val changed = (globalTurnServer ?: "") != normServer ||
                (globalTurnUsername ?: "") != normUser ||
                (globalTurnPassword ?: "") != normPass ||
                globalTurnTransport != transport
        globalTurnServer = normServer
        globalTurnUsername = normUser
        globalTurnPassword = normPass
        globalTurnTransport = transport
        if (!changed) return
        log(
            "Global NAT settings updated: TURN server=${normServer.ifBlank { "(none)" }} transport=$transport " +
                "→ re-adding enabled accounts",
            false
        )
        val accounts = accountMap.keys.toList()
        val fresh = accountConfigs.values.toList()
        // Re-add every account currently configured so ICE/TURN negotiation picks
        // up the new global values (never tear down accounts mid-call or mid-dial).
        if (accounts.isNotEmpty() && callMap.isEmpty() && _callSession.value == null &&
            !SipConnectionService.hasLiveConnections() && !SipConnectionService.hasPendingDial()
        ) {
            runOnPjsipThread {
                fresh.forEach { reAddAccountIfNeeded(it) }
            }
        }
    }

    private fun reAddAccountIfNeeded(account: SipAccount) {
        if (!account.isEnabled) return
        if (accountMap.containsKey(account.id)) {
            removeAccountOnPjsipThread(account.id)
        }
        addAccountOnPjsipThread(account)
    }

    private fun resultOrNull(server: String?): String? = server?.trim()?.ifBlank { null }

    // D5: reliable side-channel for the final SIP disconnect code/reason.
    // StateFlow conflates intermediate values, so the DISCONNECTED-stamped
    // session can be skipped for slow collectors. This field is set on the
    // PJSIP thread right before the session is nulled, and consumed by
    // SipService.observeCallState() when it sees session == null.
    @Volatile internal var pendingDisconnectInfo: Pair<Int?, String?>? = null

    // Task 7 — TURN/media failure graceful degradation.
    // Set (on the PJSIP thread) when a call is torn down because its media
    // transport hit PJSUA_CALL_MEDIA_ERROR (ICE/TURN allocation failure, e.g.
    // relay quota exhausted or UDP blocked). Consumed by
    // SipService.observeCallState() to show a user-visible toast instead of a
    // silent hang/stuck call screen. Only affects calls that actually needed the
    // relay — direct-connect calls never set it.
    @Volatile internal var mediaFailureToastShownFor: Int = -1
    @Volatile internal var encryptionFailureToastShownFor: Int = -1

    // On disconnect, the session stays alive briefly so the user hears the busy
    // tone/announcement (2s for 486/487, 500ms otherwise) before the screen closes.
    // nullSessionIfStale() must not preempt that delay, so SipCallDelegate records a
    // grace deadline here; the stale-session watchdog skips until it passes.
    @Volatile internal var disconnectGraceUntilMs: Long = 0L

    /** Mark the current disconnect as holding the session for [delayMs]. */
    fun beginDisconnectHold(delayMs: Long) {
        disconnectGraceUntilMs = System.currentTimeMillis() + delayMs
    }

    fun consumeDisconnectInfo(): Pair<Int?, String?>? {
        val v = pendingDisconnectInfo
        pendingDisconnectInfo = null
        return v
    }

    internal fun logEx(message: String, isError: Boolean = false) {
        if (isError) Log.e(TAG, message) else Log.d(TAG, message)
        com.voxa.sip.util.SipLogger.log(TAG, message)
    }

    internal fun registerCurrentThreadEx() {
        val ep = endpoint ?: return
        val threadId = @Suppress("DEPRECATION") Thread.currentThread().id
        if (registeredThreads.contains(threadId)) return
        try {
            // Some older PJSIP wrappers don't have libIsThreadRegistered().
            // libRegisterThread is usually safe to call multiple times or 
            // handles already-registered threads internally.
            val threadName = Thread.currentThread().name ?: "SipEngineThread"
            ep.libRegisterThread(threadName)
            registeredThreads.add(threadId)
        } catch (e: Throwable) {
            // Only log if it's not a "Thread already registered" type error
            val msg = e.message ?: ""
            if (!msg.contains("already registered", ignoreCase = true)) {
                logEx("Thread registration info: $msg", false)
            }
            // Still mark as registered to avoid repeated attempts if it failed for this reason
            registeredThreads.add(threadId)
        }
    }

    /** Serialize native account destruction with callbacks that inspect Account.info. */
    private fun deleteAccountNative(account: SipAccountDelegate?) {
        if (account == null) return
        synchronized(pjsipLock) {
            account.delete()
        }
    }

    private fun log(message: String, isError: Boolean = false) = logEx(message, isError)

    private fun registerCurrentThread() = registerCurrentThreadEx()

    private val engineGeneration = java.util.concurrent.atomic.AtomicInteger(0)

    fun init(context: Context) {
        engineGeneration.incrementAndGet()
        initCallCount++
        appContext = context.applicationContext
        loadMicBrokenFlag()
        val callId = initCallCount
        @Suppress("DEPRECATION")
        val threadInfo = "${Thread.currentThread().name}[${Thread.currentThread().id}]"
        log("init() called (#$callId from $threadInfo)")

        if (endpoint != null) {
            log("init() skipped (#$callId) — endpoint already set")
            return
        }

        // The whole PJSIP endpoint lifecycle belongs on the dedicated PJSIP thread:
        // create + libCreate + libInit + libStart all run there so no other thread
        // can race the native init.
        ensurePjsipThread()
        val h = pjsipHandler ?: return
        h.post {
            doInitLocked(context, callId)
        }
    }

    private fun doInitLocked(context: Context, callId: Int) {
        registerCurrentThreadEx()
        synchronized(initLock) {
            if (endpoint != null) {
                log("init() skipped in synchronized block (#$callId) — endpoint already set")
                return
            }

            try {
                if (!isLibraryLoaded) {
                    try {
                        System.loadLibrary("pjsua2")
                        isLibraryLoaded = true
                        log("#$callId: Native library pjsua2 loaded")
                    } catch (e: Throwable) {
                        log("#$callId: Failed to load pjsua2 (ABIs=${Build.SUPPORTED_ABIS.joinToString()}): ${e.message}", true)
                        return
                    }
                }

                audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

                log("#$callId: Creating PJSIP Endpoint...")

                val ep = try {
                    Endpoint()
                } catch (e: Throwable) {
                    log("#$callId: CRITICAL: Failed to create Endpoint instance: ${e.message}", true)
                    return
                }

                try {
                    ep.libCreate()
                    log("#$callId: PJSIP libCreate() successful")
                } catch (e: Throwable) {
                    log("#$callId: CRITICAL: PJSIP libCreate() failed: ${e.message}", true)
                    return
                }

                endpoint = ep

                log("#$callId: Thread already registered (pj_init in Endpoint constructor)")

                val writer = object : LogWriter() {
                    override fun write(entry: LogEntry) {
                        val msg = entry.msg
                        if (!msg.isNullOrBlank()) {
                            val trimmed = msg.trim()
                            com.voxa.sip.util.SipLogger.log("PJSIP", trimmed)
                            Log.d("PJSIP", trimmed)
                        }
                    }
                }
                this.logWriter = writer

                ep.apply {
                    val isEmulator = DeviceUtil.isEmulator()
                    val epCfg = EpConfig().apply {
                        // Keep native log level lean to avoid JNI callback churn while idle
                        logConfig.level = if (com.voxa.sip.BuildConfig.DEBUG) 3 else 2
                        logConfig.consoleLevel = 2
                        logConfig.writer = writer

                        medConfig.apply {
                            clockRate = 16000
                            // BlueStacks' virtual HAL only advertises 48 kHz; a 16 kHz OpenSL
                            // capture stream returns digital silence there. Force 48 kHz so the
                            // OpenSL input is served a supported rate (48 kHz is universally
                            // supported on real devices too, so this is safe everywhere).
                            sndClockRate = 48000
                            // CRITICAL BATTERY FIX: Auto-close Android's AudioRecord/AudioTrack
                            // 1 second after media goes idle instead of holding the audio HAL &
                            // DSP awake 24/7 (PJSIP default -1 keeps the sound device open forever).
                            sndAutoCloseTime = 1
                            val hasHwAec = try { android.media.audiofx.AcousticEchoCanceler.isAvailable() } catch(e: Exception) { false }
                            
                            // Echo cancellation is applied per call through the running sound
                            // device (applyEchoCancellationLocked), after the device has been
                            // (re)opened. A non-zero tail here takes the whole audio path down
                            // if EC init fails, so the runtime API is used instead.
                            ecOptions = 0
                            ecTailLen = 0
                            log("PJSIP echo canceller configured at call time (hwAecAvailable=$hasHwAec).")

                            // Stream VAD off. With VAD on, a quiet/low-gain microphone was
                            // classified as silence and the far end received no speech at all.
                            noVad = true
                            // DSP quality 7 (was 5). Safe for any device released after ~2018;
                            // improves the resampler quality on non-standard rates used by
                            // MediaTek/Unisoc/Spreadtrum SoCs.
                            quality = 7
                            channelCount = 1
                            audioFramePtime = 20

                            // Jitter buffer tuned for bursty mobile-network RTP delivery.
                            // MIUI/EMUI/ColorOS can batch-deliver RTP packets after screen-off;
                            // a higher max (400 ms) and larger min pre-buffer (60 ms = 3 frames)
                            // absorb the bursts without dropping packets.
                            jbInit = 60
                            jbMinPre = 60
                            jbMax = 400
                        }
                        uaConfig.apply {
                            userAgent = "Voxa/${BuildConfig.VERSION_NAME} (Android)"
                            maxCalls = 4
                            stunIgnoreFailure = true

                            // STUN servers for NAT traversal (ICE candidate gathering).
                            // Two public servers for redundancy — if one is unreachable
                            // on a given network, ICE still gets srflx candidates from
                            // the other. Even with STUN+ICE, symmetric/CGNAT networks
                            // structurally require a TURN relay (user-configurable in
                            // Settings → Network).
                            try {
                                stunServer.add("stun.l.google.com:19302")
                            } catch (_: Throwable) {
                                log("Failed to add Google STUN server", isError = true)
                            }
                            try {
                                stunServer.add("stun.cloudflare.com:3478")
                            } catch (_: Throwable) {
                                log("Failed to add Cloudflare STUN server", isError = true)
                            }
                        }
                    }
                    libInit(epCfg)

                    libStart()
                    log("#$callId: PJSIP started successfully")

                    try {
                        // BATTERY FIX: Do NOT call setCaptureDev(-1)/setPlaybackDev(-1) at idle
                        // startup — opening the audio HAL at init keeps AudioRecord/DSP running
                        // even when no call is active. forceAudioDevicesForCall() opens it on demand,
                        // and medConfig.sndAutoCloseTime = 1 closes it 1s after every call ends.
                        // Echo cancellation stays with the platform: PJSIP's software EC is off
                        // via medConfig, and setEcOptions(0, 0) must never be called here — it
                        // switches Android's AcousticEchoCanceler off and the far end hears echo.
                        ep.audDevManager()
                    } catch (e: Exception) {
                        log("Failed to configure audio devices: ${e.message}", true)
                    }

                    endpoint = ep
                }
            } catch (e: Throwable) {
                log("#$callId: PJSIP init failed: ${e.message}", true)
            }
        }
    }

    fun addAccount(account: SipAccount): Boolean {
        logEx("addAccount requested: id=${account.id} user=${account.username}")
        return runOnPjsipThreadAndWait {
            addAccountOnPjsipThread(account)
        } ?: false
    }

    private fun addAccountOnPjsipThread(account: SipAccount): Boolean {
        registerCurrentThreadEx()
        logEx("addAccount: id=${account.id} user=${account.username} passLen=${account.password.length}")
        var ep = endpoint
        if (ep == null) {
            // Self-heal: a stale teardown can leave the engine without an endpoint while
            // the service is alive and a call is being placed. Rebuild it here instead of
            // failing the add (that failure is what made the first Dialer call die).
            val ctx = appContext
            if (ctx != null) {
                logEx("addAccount: endpoint is null — re-initialising PJSIP before retry", true)
                try {
                    engineGeneration.incrementAndGet()
                    initCallCount++
                    doInitLocked(ctx, initCallCount)
                } catch (e: Throwable) {
                    logEx("addAccount: re-init failed: ${e.message}", true)
                }
                ep = endpoint
            }
        }
        if (ep == null) {
            logEx("addAccount failed: endpoint is null. PJSIP might not be initialized.", true)
            return false
        }
        try {
            val existingConfig = accountConfigs[account.id]
            if (existingConfig != null) {
                val hasChanged = existingConfig.username != account.username ||
                        existingConfig.password != account.password ||
                        existingConfig.domain != account.domain ||
                        existingConfig.proxy != account.proxy ||
                        existingConfig.port != account.port ||
                        existingConfig.transport != account.transport ||
                        existingConfig.codec != account.codec ||
                        existingConfig.enabledCodecs != account.enabledCodecs ||
                        existingConfig.ecEnabled != account.ecEnabled ||
                        existingConfig.nsEnabled != account.nsEnabled ||
                        existingConfig.agcEnabled != account.agcEnabled ||
                        existingConfig.srtpMode != account.srtpMode ||
                        existingConfig.requireSecureSignaling != account.requireSecureSignaling ||
                        existingConfig.tlsVerifyServer != account.tlsVerifyServer ||
                        existingConfig.useSipsUri != account.useSipsUri ||
                        existingConfig.enableIce != account.enableIce ||
                        existingConfig.enableTurn != account.enableTurn

                if (!hasChanged) {
                    log("Account ${account.id} configuration unchanged, triggering re-registration")
                    // Check if the PJSIP account still exists before trying re-registration
                    val existingPjAcc = accountMap[account.id]
                    if (existingPjAcc != null) {
                        try {
                            synchronized(pjsipLock) {
                                existingPjAcc.setRegistration(true)
                            }
                        } catch (e: Throwable) {
                            // PJSIP_EBUSY (171001) means a REGISTER transaction is already
                            // in flight, so the account is registering on its own. Destroying
                            // and re-adding it here only churns the transport/transaction.
                            val isBusy = e.message?.contains("PJSIP_EBUSY", ignoreCase = true) == true ||
                                    e.message?.contains("Object is busy", ignoreCase = true) == true
                            if (isBusy) {
                                log("Account ${account.id} already has a registration in flight, skipping re-registration")
                                return false
                            }
                            log("Re-registration failed for ${account.id}, force re-adding: ${e.message}", true)
                            // Account exists in our map but PJSIP internal state is lost
                            // Force remove and re-add
                            synchronized(pjsipLock) {
                                try { deleteAccountNative(existingPjAcc) } catch (_: Throwable) {}
                            }
                            accountMap.remove(account.id)
                            // Fall through to full addAccount below
                        }
                    } else {
                        log("Account ${account.id} not in accountMap, force adding", true)
                        // Fall through to full addAccount below
                    }
                    // Only return if re-registration succeeded (account still exists)
                    if (accountMap.containsKey(account.id)) {
                        return true
                    }
                }
            }

            if (accountMap.containsKey(account.id)) {
                removeAccountOnPjsipThread(account.id)
            }

            val cleanUsername = account.username.trim()
            var cleanDomain = account.domain.trim().removePrefix("sip:").removePrefix("sips:")
            var explicitPort = account.port
            if (cleanDomain.contains(":")) {
                val parts = cleanDomain.split(":")
                cleanDomain = parts[0]
                if (explicitPort == null || explicitPort <= 0) {
                    explicitPort = parts.getOrNull(1)?.toIntOrNull()
                }
            }
            val cleanProxy = account.proxy.trim().removePrefix("sip:").removePrefix("sips:")

            val uriScheme = if (account.useSipsUri && account.transport == Transport.TLS) "sips" else "sip"
            val acfg = AccountConfig().apply {
                idUri = "$uriScheme:$cleanUsername@$cleanDomain"

                val transportSuffix = when (account.transport) {
                    Transport.TCP -> ";transport=tcp"
                    Transport.TLS -> if (uriScheme == "sips") "" else ";transport=tls"
                    else -> ""
                }

                regConfig.registrarUri = if (explicitPort != null && explicitPort > 0) {
                    "$uriScheme:$cleanDomain:$explicitPort$transportSuffix"
                } else {
                    "$uriScheme:$cleanDomain$transportSuffix"
                }

                val (regTimeoutSec, udpKaSec) = SipPushManager.resolveKeepAliveTimings(
                    profile = globalBatteryProfile,
                    isUdp = account.transport == Transport.UDP
                )
                regConfig.timeoutSec = regTimeoutSec.toLong()
                regConfig.retryIntervalSec = 45
                regConfig.firstRetryIntervalSec = 15
                regConfig.delayBeforeRefreshSec = 60

                if (globalPushContactParams.isNotBlank()) {
                    sipConfig.contactUriParams = globalPushContactParams
                }

                val cred = AuthCredInfo("digest", "*", cleanUsername, 0, account.password)
                sipConfig.authCreds.add(cred)

                if (cleanProxy.isNotBlank()) {
                    val proxyUri = if (cleanProxy.contains(";lr")) {
                        "$uriScheme:$cleanProxy"
                    } else {
                        "$uriScheme:$cleanProxy$transportSuffix;lr"
                    }
                    sipConfig.proxies.add(proxyUri)
                }

                val caBundlePath = if (account.transport == Transport.TLS && account.tlsVerifyServer) {
                    appContext?.let { com.voxa.sip.util.TlsCaHelper.ensureSystemCaBundle(it) }
                } else null
                transportManager.createTransport(
                    ep = ep,
                    tp = account.transport,
                    log = ::log,
                    verifyServer = account.tlsVerifyServer,
                    caListFile = caBundlePath
                )

                val chosenTpId = transportManager.getTransportId(account.transport, account.tlsVerifyServer)
                if (chosenTpId != -1) {
                    sipConfig.transportId = chosenTpId
                }

                val srtpParams = CallEncryptionHelper.resolveSrtpParams(account)
                mediaConfig.apply {
                    srtpUse = srtpParams.srtpUse
                    srtpSecureSignaling = srtpParams.srtpSecureSignaling
                }
                log("Account ${account.id} encryption: transport=${account.transport}, srtp=${account.srtpMode}, secureSig=${srtpParams.srtpSecureSignaling}, tlsVerify=${account.tlsVerifyServer}")

                natConfig.apply {
                    // Per-account ICE opt-in (default OFF for legacy SIP PBX compatibility)
                    iceEnabled = account.enableIce
                    iceAggressiveNomination = account.enableIce

                    val gServer = resultOrNull(globalTurnServer)
                    val gUser = resultOrNull(globalTurnUsername)
                    val gPass = globalTurnPassword ?: ""
                    if (account.enableIce && account.enableTurn && gServer != null && gUser != null) {
                        turnEnabled = true
                        turnServer = gServer
                        turnUserName = gUser
                        turnPassword = gPass
                        turnPasswordType = 0
                        turnConnType = when (globalTurnTransport) {
                            TurnTransport.TCP -> pj_turn_tp_type.PJ_TURN_TP_TCP
                            TurnTransport.TLS -> pj_turn_tp_type.PJ_TURN_TP_TLS
                            TurnTransport.UDP -> pj_turn_tp_type.PJ_TURN_TP_UDP
                        }
                        log("Account ${account.id}: ICE + TURN relay enabled ($gServer via $globalTurnTransport)")
                    } else {
                        turnEnabled = false
                        if (account.enableTurn && !account.enableIce) {
                            log("INFO: TURN requested for ${account.id} but ICE is disabled — enable ICE to activate TURN relay.")
                        }
                    }

                    // Only run STUN binding polls when ICE is explicitly enabled on this account;
                    // disabling STUN on standard accounts avoids periodic background radio wakeups.
                    val stunMode = if (account.enableIce) {
                        pjsua_stun_use.PJSUA_STUN_USE_DEFAULT
                    } else {
                        pjsua_stun_use.PJSUA_STUN_USE_DISABLED
                    }
                    sipStunUse = stunMode
                    mediaStunUse = stunMode
                    contactRewriteUse = 1
                    viaRewriteUse = 1
                    sipOutboundUse = 0
                    udpKaIntervalSec = udpKaSec.toLong()
                }
            }

            val pjAcc = SipAccountDelegate(
                accountId = account.id,
                callMap = callMap,
                accountConfigs = accountConfigs,
                _callSession = _callSession,
                publishRegistration = ::publishRegistrationEvent,
                onIncomingCall = onIncomingCall,
                log = ::log
            )
            try {
                // Add config BEFORE create to ensure callbacks have access to it
                accountConfigs[account.id] = account

                val (resolvedEc, resolvedNs) = EchoControl.resolveAudioProcessing(
                    globalEcEnabled = globalEcEnabled,
                    globalNsEnabled = globalNsEnabled,
                    accountEcEnabled = account.ecEnabled,
                    accountNsEnabled = account.nsEnabled
                )
                currentEcEnabled = resolvedEc
                currentNsEnabled = resolvedNs
                currentAgcEnabled = globalAgcEnabled || account.agcEnabled

                synchronized(pjsipLock) {
                    configureCodecs(account)
                    pjAcc.create(acfg)
                    accountMap[account.id] = pjAcc
                }
                log("Account added successfully: ${account.id} (${account.username})")
                log("Audio settings cached: EC=$currentEcEnabled, NS=$currentNsEnabled, AGC=$currentAgcEnabled")
            } catch (e: Throwable) {
                synchronized(pjsipLock) {
                    deleteAccountNative(pjAcc)
                }
                accountMap.remove(account.id)
                accountConfigs.remove(account.id)
                throw e
            }
        } catch (e: Throwable) {
            log("addAccount failed: ${e.message}", true)
            publishRegistrationEvent(
                RegistrationEvent(account.id, RegStatus.ERROR, 0, e.message ?: "Account setup failed")
            )
            return false
        }
        return true
    }

    private fun removeAccountOnPjsipThread(accountId: String) {
        try {
            synchronized(pjsipLock) {
                deleteAccountNative(accountMap[accountId])
                accountMap.remove(accountId)
                accountConfigs.remove(accountId)
                registeredAccounts.remove(accountId)
            }
            log("Account removed: $accountId")
        } catch (e: Throwable) {
            log("removeAccount failed: ${e.message}", true)
        }
    }

    fun removeAccount(accountId: String) {
        runOnPjsipThread {
            registerCurrentThreadEx()
            removeAccountOnPjsipThread(accountId)
        }
    }

    fun reconnectAccount(accountId: String) {
        runOnPjsipThread {
            registerCurrentThreadEx()
            try {
                synchronized(pjsipLock) {
                    accountMap[accountId]?.setRegistration(true)
                }
            } catch (e: Throwable) {
                log("reconnectAccount failed: ${e.message}", true)
            }
        }
    }

    fun forceReconnectAll() {
        runOnPjsipThread {
            registerCurrentThreadEx()
            try {
                val configs = accountConfigs.values.toList()
                configs.forEach { config ->
                    log("Force reconnecting account: ${config.id}")
                    removeAccountOnPjsipThread(config.id)
                }
                configs.forEach { config ->
                    addAccountOnPjsipThread(config)
                }
            } catch (e: Throwable) {
                log("forceReconnectAll failed: ${e.message}", true)
            }
        }
    }

    fun reconnectOnNetworkChange(network: Network?, context: Context) {
        runOnPjsipThread {
            registerCurrentThreadEx()
            reconnectOnNetworkChangeOnThread(network, context)
        }
    }

    private fun reconnectOnNetworkChangeOnThread(network: Network?, context: Context) {
        val ep = endpoint ?: return
        if (callMap.isNotEmpty() || _callSession.value != null || SipConnectionService.hasPendingDial()) {
            log("reconnectOnNetworkChange: call or dial active — re-registering accounts only without closing transports")
            accountMap.values.forEach { acc ->
                try {
                    synchronized(pjsipLock) { acc.setRegistration(true) }
                } catch (_: Throwable) {}
            }
            return
        }

        log("reconnectOnNetworkChange: network=$network")

        val savedConfigs = accountConfigs.values.toList()
        accountMap.keys.toList().forEach { accId ->
            try {
                deleteAccountNative(accountMap[accId])
            } catch (e: Throwable) {
                log("Error deleting account $accId prior to network switch: ${e.message}", true)
            }
        }
        accountMap.clear()
        registeredAccounts.clear()

        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val boundToNetwork = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                cm.bindProcessToNetwork(network)
                log("Bound process to network: $network")
                true
            } else false
        } catch (e: Throwable) {
            log("bindProcessToNetwork failed: ${e.message}", true)
            false
        }

        transportManager.closeTransports(ep, ::log)

        try {
            transportManager.recreateTransports(ep, ::log)
        } finally {
            if (boundToNetwork) {
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        cm.bindProcessToNetwork(null)
                    }
                } catch (_: Throwable) {}
                log("Released process network binding")
            }
        }

        savedConfigs.forEach { config ->
            accountConfigs[config.id] = config
            try {
                addAccountOnPjsipThread(config)
            } catch (e: Throwable) {
                log("Failed to re-add account ${config.id} after network change: ${e.message}", true)
            }
        }
    }

    fun handleIpChange() {
        runOnPjsipThread {
            registerCurrentThreadEx()
            val ep = endpoint ?: return@runOnPjsipThread
            try {
                // Never call ep.handleIpChange(restartListener = true) or reopen audio
                // devices while a call is active: restarting UDP/TCP/TLS listeners
                // mid-call drops dialogs behind carrier NAT/PBXs and background AudioRecord
                // reopens risk OS mic silence on Android 14+.
                if (NetworkReconnectPolicy.resolveIpChangeMode(callMap.isNotEmpty()) ==
                    NetworkReconnectPolicy.ActiveCallIpChangeMode.REREGISTER_ACCOUNTS_ONLY
                ) {
                    log("handleIpChange: active call in progress — re-registering accounts only without restarting call transports/audio")
                    accountMap.values.forEach { acc ->
                        try {
                            synchronized(pjsipLock) { acc.setRegistration(true) }
                        } catch (e: Throwable) {
                            val isBusy = e.message?.contains("PJSIP_EBUSY", ignoreCase = true) == true ||
                                e.message?.contains("Object is busy", ignoreCase = true) == true
                            if (!isBusy) {
                                log("handleIpChange: re-register failed: ${e.message}", true)
                            }
                        }
                    }
                    return@runOnPjsipThread
                }

                var handledNatively = false
                val ipParam = IpChangeParam().apply {
                    restartListener = true
                    shutdownTransport = false
                }
                try {
                    synchronized(pjsipLock) {
                        ep.handleIpChange(ipParam)
                    }
                    handledNatively = true
                    log("handleIpChange: dispatched PJSIP 2.18 ep.handleIpChange()")
                } catch (e: Throwable) {
                    log("handleIpChange native call failed, falling back to manual re-register: ${e.message}", true)
                } finally {
                    runCatching { ipParam.delete() }
                }

                if (!handledNatively) {
                    accountMap.values.forEach { acc ->
                        try {
                            synchronized(pjsipLock) { acc.setRegistration(true) }
                        } catch (e: Throwable) {
                            log("handleIpChange: re-register failed: ${e.message}", true)
                        }
                    }
                }
            } catch (e: Throwable) {
                log("handleIpChange failed: ${e.message}", true)
            }
        }
    }

    @Volatile
    private var pendingRecordingPath: String? = null

    fun startRecording(filePath: String) {
        runOnPjsipThread {
            registerCurrentThreadEx()
            synchronized(pjsipLock) {
                if (recorder != null) {
                    log("startRecording: already recording, stopping first.")
                    stopRecordingLocked()
                }
                pendingRecordingPath = null

                try {
                    val rec = AudioMediaRecorder()
                    rec.createRecorder(filePath)
                    recorder = rec
                    log("startRecording: recorder created for $filePath")

                    // If a call is already active and confirmed, connect its media now.
                    // (New calls will connect in onCallMediaState).
                    connectRecordingMedia()
                    _callSession.value = _callSession.value?.copy(isRecording = true, isRecordingPending = false)
                } catch (e: Throwable) {
                    log("startRecording failed: ${e.message}", true)
                    recorder = null
                    _callSession.value = _callSession.value?.copy(isRecording = false, isRecordingPending = false)
                }
            }
        }
    }

    /**
     * Arms recording without creating an empty/ringback WAV file until the call
     * actually reaches [CallState.CONFIRMED]. If already confirmed, starts immediately.
     */
    fun startRecordingWhenActive(filePath: String) {
        runOnPjsipThread {
            registerCurrentThreadEx()
            synchronized(pjsipLock) {
                val cur = _callSession.value
                if (cur?.state == CallState.CONFIRMED) {
                    startRecording(filePath)
                } else {
                    pendingRecordingPath = filePath
                    log("startRecordingWhenActive: armed for CONFIRMED ($filePath)")
                }
            }
        }
    }

    /** Called under [pjsipLock] when a call reaches CONFIRMED to start any armed recording. */
    internal fun startPendingRecordingIfNeededLocked(): Boolean {
        val path = pendingRecordingPath ?: return recorder != null
        pendingRecordingPath = null
        if (recorder != null) return true
        return try {
            val rec = AudioMediaRecorder()
            rec.createRecorder(path)
            recorder = rec
            connectRecordingMedia()
            log("startPendingRecordingIfNeededLocked: started recording for $path")
            true
        } catch (e: Throwable) {
            log("startPendingRecordingIfNeededLocked failed: ${e.message}", true)
            recorder = null
            false
        }
    }

    /** Called under [pjsipLock] by [SipCallDelegate.onCallMediaStateLocked] to tap both call directions. */
    internal fun connectRecorderToMediaLocked(callAudio: AudioMedia, captureMedia: AudioMedia?) {
        val rec = recorder ?: return
        try {
            callAudio.startTransmit(rec)
            val micTap: AudioMedia? = if (isInAppCaptureActive && liveCapturePort != null) {
                liveCapturePort
            } else {
                captureMedia
            }
            micTap?.startTransmit(rec)
        } catch (e: Throwable) {
            log("connectRecorderToMediaLocked failed: ${e.message}", true)
        }
    }

    /**
     * Bridges the active call's media into the recorder. Must be called with
     * pjsipLock held. New calls connect here in onCallMediaState.
     */
    private fun connectRecordingMedia() {
        val captureMedia = try { endpoint?.audDevManager()?.captureDevMedia } catch (_: Throwable) { null }
        callMap.values.forEach { call ->
            try {
                val ci = call.info
                for (i in 0 until ci.media.size) {
                    val mi = ci.media.get(i)
                    if (mi.type == pjmedia_type.PJMEDIA_TYPE_AUDIO &&
                        mi.status == pjsua_call_media_status.PJSUA_CALL_MEDIA_ACTIVE) {
                        val aud = AudioMedia.typecastFromMedia(call.getMedia(mi.index))
                        connectRecorderToMediaLocked(aud, captureMedia)
                        log("startRecording: connected active call ${ci.id} media to recorder (inAppCapture=$isInAppCaptureActive)")
                    }
                }
            } catch (e: Throwable) {
                log("startRecording: failed to connect call media: ${e.message}", true)
            }
        }
    }

    fun stopRecording() {
        runOnPjsipThread {
            registerCurrentThreadEx()
            synchronized(pjsipLock) {
                stopRecordingLocked()
            }
        }
    }

    /**
     * Deletes the native recorder under pjsipLock. Must be called with
     * pjsipLock held (the SipCallDelegate disconnect path also deletes the
     * recorder under pjsipLock on the PJSIP worker thread — serializing both
     * prevents a concurrent native double-delete / use-after-delete).
     */
    internal fun stopRecordingLocked() {
        pendingRecordingPath = null
        recorder?.let {
            try {
                it.delete()
                log("stopRecording: recorder stopped and deleted")
            } catch (e: Throwable) {
                log("stopRecording failed: ${e.message}", true)
            } finally {
                recorder = null
            }
        }
        _callSession.value = _callSession.value?.let { s ->
            if (s.isRecording || s.isRecordingPending) {
                s.copy(isRecording = false, isRecordingPending = false)
            } else s
        }
    }

    fun updateCallSessionName(name: String) {
        _callSession.value = _callSession.value?.copy(remoteDisplayName = name)
    }

    fun hasActiveCall(callId: Int): Boolean = callMap.containsKey(callId)

    fun nullSessionIfStale() {
        val session = _callSession.value ?: return
        if (session.callId == -1) return

        // During the disconnect grace window the session is intentionally kept alive
        // so the busy tone/announcement plays before the screen closes. Do not force
        // cleanup until the hold expires or is consumed.
        if (System.currentTimeMillis() < disconnectGraceUntilMs) return

        val inMap = callMap.containsKey(session.callId)
        log("nullSessionIfStale: session callId=${session.callId} state=${session.state} inCallMap=$inMap callMapKeys=${callMap.keys}")
        if (!inMap) {
            log("nullSessionIfStale: force-nulling session for callId=${session.callId}")
            _callSession.value = null
            SipConnectionService.disconnectCall(session.callId)
            return
        }
        
        // Additional check: if session is DISCONNECTED but still in callMap, clean it up
        if (session.state == CallState.DISCONNECTED) {
            log("nullSessionIfStale: session is DISCONNECTED but still in callMap, cleaning up callId=${session.callId}")
            callMap.remove(session.callId)
            _callSession.value = null
            SipConnectionService.disconnectCall(session.callId)
        }
    }

    fun markSystemDialerManaged(callId: Int, managed: Boolean) {
        val current = _callSession.value ?: return
        if (current.callId == callId || current.callId == -1) {
            _callSession.value = current.copy(isSystemDialerManaged = managed)
        }
    }

    fun makeCall(
        accountId: String,
        destination: String,
        remoteDisplayName: String = "",
        isSystemDialerManaged: Boolean = false
    ): Boolean {
        return runOnPjsipThreadAndWait {
            registerCurrentThreadEx()
            makeCallOnThread(accountId, destination, remoteDisplayName, isSystemDialerManaged)
        } ?: false
    }

    private fun makeCallOnThread(
        accountId: String,
        destination: String,
        remoteDisplayName: String = "",
        isSystemDialerManaged: Boolean = false
    ): Boolean {
        return try {
            // GUARD: never place a second INVITE while a call session is already
            // active. Direct-to-engine calls (Telecom 3s fallback) and late Telecom
            // deliveries both route through here; without this check two INVITEs for
            // the same destination get fired and the failed second one tears the
            // first (successful) call's session/UI down.
            val existingSession = _callSession.value
            if (existingSession != null && existingSession.state != CallState.DISCONNECTED) {
                log("makeCall blocked: active session already exists (callId=${existingSession.callId}, state=${existingSession.state})", true)
                return false
            }
            // Fresh outgoing call must not replay DTMF digits buffered from a
            // previously connected/aborted call.
            SipAudioController.clearPendingDtmf()
            val pjAcc = accountMap[accountId] ?: run {
                log("makeCall failed: accountId $accountId not found in accountMap.", true)
                return false
            }
            val destUri = formatSipUri(destination, accountId)
            log("makeCall: destination=$destination -> destUri=$destUri")
            log("making call to $destUri")
            val call = SipCallDelegate(
                acct = pjAcc,
                callMap = callMap,
                _callSession = _callSession,
                audioManager = audioManager,
                endpoint = { endpoint },
                log = ::logEx
            )

            // D5: clear any stale disconnect info from a previous call so the next
            // call's log entry doesn't inherit the old reason.
            pendingDisconnectInfo = null

            val accountCfg = accountConfigs[accountId]
            val initialTls = accountCfg?.transport == Transport.TLS
            val outgoingSession = CallSession(
                callId = -1,
                accountId = accountId,
                remoteUri = destUri,
                remoteDisplayName = remoteDisplayName,
                direction = CallDirection.OUTGOING,
                state = CallState.CALLING,
                isSignalingEncrypted = initialTls,
                encryptionLevel = if (initialTls) EncryptionLevel.SIGNALING_ONLY_TLS else EncryptionLevel.UNENCRYPTED,
                encryptionSuite = if (initialTls) "TLS Signaling" else "Negotiating…",
                transportLabel = accountCfg?.transport?.name ?: "UDP",
                isSystemDialerManaged = isSystemDialerManaged
            )
            onOutgoingCallStarted?.invoke(outgoingSession)
            _callSession.value = outgoingSession

            val prm = CallOpParam(true).apply {
                opt.audioCount = 1
                opt.videoCount = 0
            }

            pendingOutgoingCall = call
            try {
                call.makeCall(destUri, prm)
                val realId: Int
                try {
                    realId = call.getId()
                } catch (e: Throwable) {
                    log("makeCall: getId() failed after makeCall returned: ${e.message}", true)
                    callMap.entries.removeAll { it.value === call }
                    _callSession.value = null
                    pendingOutgoingCall = null
                    return false
                }

                pendingOutgoingCall = null
                callMap[realId] = call
                log("call.makeCall returned successfully. assigned call ID = $realId")

                val currentSession = _callSession.value
                if (currentSession == null || currentSession.state == CallState.DISCONNECTED) {
                    log("makeCall: user or remote already hung up before makeCall returned — hanging up realId=$realId")
                    try { call.hangup(CallOpParam()) } catch (_: Throwable) {}
                    callMap.remove(realId)
                    return false
                }

                _callSession.value = currentSession.copy(callId = realId)
                true
            } catch (e: Throwable) {
                log("call.makeCall failed with exception: ${e.message}", true)
                pendingOutgoingCall = null

                val wasAlreadyCleanedUp = !callMap.entries.any { it.value === call }
                if (!wasAlreadyCleanedUp) {
                    callMap.entries.removeAll { it.value === call }
                    synchronized(pjsipLock) {
                        try { call.delete() } catch (_: Throwable) {}
                    }
                } else {
                    log("makeCall: onCallState already handled cleanup for this call — skipping delete")
                }
                _callSession.value = null
                false
            }
        } catch (e: Throwable) {
            log("makeCall failed: ${e.message}", true)
            false
        }
    }

    fun answerCall(callId: Int) {
        runOnPjsipThread {
            registerCurrentThreadEx()
            synchronized(pjsipLock) {
                callMap[callId]?.let { call ->
                    try {
                        val prm = CallOpParam(true).apply { statusCode = pjsip_status_code.PJSIP_SC_OK }
                        call.answer(prm)
                    } catch (e: Throwable) {
                        log("answerCall failed: ${e.message}", true)
                    }
                }
            }
        }
    }

    fun forceClearCallSession() {
        disconnectGraceUntilMs = 0L
        val session = _callSession.value
        val id = session?.callId ?: -1
        log("forceClearCallSession: clearing session for callId=$id")
        if (id >= 0) {
            val call = callMap.remove(id)
            if (call != null) {
                runOnPjsipThread {
                    registerCurrentThreadEx()
                    synchronized(pjsipLock) {
                        call.safeDeleteLocked()
                    }
                }
            }
            SipConnectionService.disconnectCall(id, android.telecom.DisconnectCause.LOCAL)
        }
        _callSession.value = null
    }

    fun hangupCall(callId: Int = -1) {
        disconnectGraceUntilMs = 0L
        runOnPjsipThread {
            registerCurrentThreadEx()
            hangupCallOnThread(callId)
        }
    }

    private fun hangupCallOnThread(callId: Int) {
        disconnectGraceUntilMs = 0L
        val id = if (callId >= 0) callId else _callSession.value?.callId ?: -1
        log("Hangup requested for callId=$id")
        
        // Handle pending outgoing call (callId == -1 while INVITE is in-flight)
        val pendingCall = if (id == -1) pendingOutgoingCall else null
        val call = callMap[id] ?: pendingCall
        
        if (call == null) {
            log("hangupCall: no active call object found for callId=$id — force-clearing session")
            _callSession.value = null
            try { onCallDisconnected?.invoke(id) } catch (_: Throwable) {}
            SipConnectionService.disconnectCall(id, android.telecom.DisconnectCause.LOCAL)
            return
        }

        try {
            val stateText = try { call.info.stateText } catch (_: Throwable) { "Unknown" }
            val session = _callSession.value
            log("hangupCall execution: callId=$id state=$stateText direction=${session?.direction} callState=${session?.state}")

            val sipStatusCode = CallHangupResolver.resolveSipStatusCode(session)
            val telecomCause = CallHangupResolver.resolveDisconnectCause(session)
            localHangupCauses[id] = telecomCause

            val prm = CallOpParam().apply {
                val pjCode = sipStatusCode
                if (pjCode != null) {
                    statusCode = pjCode
                }
            }
            synchronized(pjsipLock) {
                call.hangup(prm)
            }
            log("hangupCall: call.hangup() sent successfully for callId=$id")

            // Mark session DISCONNECTED so UI dismisses immediately
            if (session != null && session.callId == id) {
                _callSession.value = session.copy(state = CallState.DISCONNECTED)
            }

            // 3-second local hangup fallback watchdog: if remote BYE/CANCEL never arrives
            // (peer-to-peer NAT drop), ensure local map, Telecom, recorder, and session tear down cleanly.
            val hangupTargetId = id
            Handler(Looper.getMainLooper()).postDelayed({
                if (hangupTargetId >= 0 && callMap.containsKey(hangupTargetId)) {
                    runOnPjsipThread {
                        registerCurrentThreadEx()
                        val staleCall = synchronized(pjsipLock) {
                            stopRecordingLocked()
                            callMap.remove(hangupTargetId)?.also { it.safeDeleteLocked() }
                        }
                        if (staleCall != null) {
                            log("hangupCall watchdog (3s): forcing cleanup for callId=$hangupTargetId")
                            SipConnectionService.disconnectCall(hangupTargetId, telecomCause)
                            if (_callSession.value?.callId == hangupTargetId) {
                                _callSession.value = null
                            }
                            try { onCallDisconnected?.invoke(hangupTargetId) } catch (_: Throwable) {}
                        }
                    }
                }
            }, 3000L)
        } catch (e: Throwable) {
            log("hangupCall exception: ${e.message} — force clearing session", true)
            if (id != -1) {
                try { callMap.remove(id) } catch (_: Throwable) {}
                synchronized(pjsipLock) { call.safeDeleteLocked() }
            }
            _callSession.value = null
            try { onCallDisconnected?.invoke(id) } catch (_: Throwable) {}
            SipConnectionService.disconnectCall(id, android.telecom.DisconnectCause.LOCAL)
        }
        pendingOutgoingCall = null
    }

    private fun PreferredCodec.toCodecId(): String = when (this) {
        PreferredCodec.G729  -> "g729"
        PreferredCodec.G722  -> "g722"
        PreferredCodec.G711U -> "pcmu"
        PreferredCodec.G711A -> "pcma"
        PreferredCodec.Opus  -> "opus"
    }

    private fun configureCodecs(account: SipAccount) {
        val ep = endpoint ?: return
        val preferred = account.codec ?: PreferredCodec.G711U
        // Keep the user's codec choice when the peer requires G.729. The RTP
        // payload must match the negotiated SDP; rejecting payload 18 while the
        // peer sends G.729 causes every incoming audio packet to be discarded.
        val effectivePreferred = preferred
        val targetCodecId = effectivePreferred.toCodecId()
        // Codecs the user can toggle in settings. Anything not in this set (e.g. gsm,
        // ilbc, speex) stays auto-enabled as a universal fallback so connectivity is
        // never worse than the old always-on behaviour.
        val controllableIds = PreferredCodec.entries.map { it.toCodecId() }.toSet()
        val enabled = account.enabledCodecs.ifEmpty { DEFAULT_ENABLED_CODECS }

        try {
            val codecs = ep.codecEnum2()
            try {
                log("Configuring codecs. Preferred: $targetCodecId, enabled: ${enabled.joinToString { it.toCodecId() }}")

                // Linphone-style multi-codec offering inside uint8 priority range (0..255):
                //  User's preferred codec -> 250 (explicit user choice always wins)
                //  Opus  -> 235 (wideband adaptive default when not overridden)
                //  G.722 -> 220 (wideband, good quality)
                //  G.711A -> 180 (narrowband, universally supported)
                //  G.711U -> 170 (narrowband, universally supported)
                //  G.729 ->  160 (narrowband low-bitrate, software BCG729)
                //  GSM  ->  140 (fallback)
                //  telephone-event -> 100 (RFC 4733/2833 DTMF — MUST stay enabled)
                //  everything else -> 0 (disabled — keeps the SIP INVITE compact)
                for (i in 0 until codecs.size) {
                    val codec = codecs.get(i)
                    val codecId = codec.codecId
                    val nameLower = codecId.lowercase()

                    val isControllable = controllableIds.any { nameLower.startsWith(it) }
                    val userEnabled = enabled.any { nameLower.startsWith(it.toCodecId()) }
                    val isTe = nameLower.contains("telephone-event") || nameLower.contains("telephone_event")
                    val isEnabled = if (isControllable) userEnabled else (isTe || nameLower.startsWith("gsm"))

                    val priority = EchoControl.resolveCodecPriority(
                        codecIdLower = nameLower,
                        targetCodecId = targetCodecId,
                        isEnabled = isEnabled
                    )
                    ep.codecSetPriority(codecId, priority.toShort())
                    if (priority > 0) log("Codec ENABLED: $codecId (priority $priority)")
                    else log("Codec DISABLED: $codecId")
                }

                // Echo cancellation is left to the platform / per-call runtime EC.
                // Never call setEcOptions(0, 0) here — it switches Android AEC off.
                log("Codec & Audio configuration complete. Preferred=$targetCodecId (configured=${preferred.toCodecId()})")
            } finally {
                runCatching { codecs.delete() }
            }
        } catch (e: Throwable) {
            log("Error configuring codecs: ${e.message}", true)
        }
    }

    /**
     * Ensures the sound device is open and capture is routed through the platform's
     * WORKING audio driver, without hard-coding a specific driver.
     *
     * Forcing the "Java Audio (Android JNI)" driver breaks mic capture on devices
     * (and emulators) where the OpenSL ES driver is the one that actually provides
     * usable capture — the far end hears only DTMF/RFC2833 but no speech.
     * Linphone, which works on those same platforms, lets PJSIP auto-select the
     * sound device.
     *
     * So: we let PJSIP auto-select capture/playback (its default device is the one
     * the platform/media framework actually provides), and only restart the sound
     * device so the media bridge in onCallMediaState() operates against a valid,
     * live capture device.
     */
    fun forceAudioDevicesForCall() {
        SipService.ensureActiveCallForegroundNow()
        runOnPjsipThread {
            registerCurrentThreadEx()
            synchronized(pjsipLock) {
                try {
                    val adm = endpoint?.audDevManager() ?: return@runOnPjsipThread
                    val devs = adm.enumDev2()
                    val names = try {
                        var inputs = 0
                        (0 until devs.size).map { i ->
                            val info = try { devs.get(i) } catch (_: Throwable) { null }
                            if ((info?.inputCount ?: 0) > 0) inputs++
                            "${i}:${info?.name}"
                        }.also { captureInputCount = inputs }.joinToString(", ")
                    } finally {
                        runCatching { devs.delete() }
                    }
                    // Restart the sound device with auto-selection. Calling
                    // setCaptureDev/setPlaybackDev restarts the PJSIP sound device
                    // even when the same value (-1) is re-applied, which re-opens
                    // the mic and ensures the conference-bridge startTransmit()
                    // bridges operate against a live capture device.
                    adm.setCaptureDev(-1)
                    adm.setPlaybackDev(-1)
                    applyEchoCancellationLocked(adm)
                    log("Call audio: restarted sound device (auto-select). Available: [$names]", false)
                } catch (e: Throwable) {
                    log("forceAudioDevicesForCall failed: ${e.message}", true)
                }
            }
        }
    }

    /**
     * Switches on PJSIP's acoustic echo canceller on the live sound device.
     *
     * Nothing cancelled echo before this: `ecTailLen` is 0 (see the medConfig comment) and
     * the Android [android.media.audiofx.AcousticEchoCanceler] is a session effect that has
     * to be attached to the AudioRecord the app creates. PJSIP opens its own capture
     * stream, so the platform never applied it and the far end heard its own voice come
     * back — louder still under the old 2.0x RX gain. The 2.18 build ships a WebRTC EC and
     * this runtime call is where it takes effect.
     *
     * Must run under [pjsipLock] with the sound device open. The call throws instead of
     * aborting when the device is not open or the build has no EC backend, so a phone that
     * cannot cancel echo keeps working exactly as it did.
     */
    private fun applyEchoCancellationLocked(adm: AudDevManager) {
        val (useEc, useNs) = EchoControl.resolveAudioProcessing(
            globalEcEnabled = globalEcEnabled,
            globalNsEnabled = globalNsEnabled,
            accountEcEnabled = currentEcEnabled,
            accountNsEnabled = currentNsEnabled
        )
        if (!useEc) {
            log("Call audio: echo canceller disabled in audio settings", false)
            return
        }
        val options = if (useNs) EchoControl.OPTIONS
                      else EchoControl.OPTIONS and EchoControl.NOISE_SUPPRESSOR.inv()
        try {
            adm.setEcOptions(options, EchoControl.TAIL_MS)
            log("Call audio: echo canceller on (tail ${EchoControl.TAIL_MS}ms, ns=$useNs)", false)
        } catch (e: Throwable) {
            log("Call audio: echo canceller unavailable (${e.message}) — call continues without it", true)
        }
    }

    /**
     * Live audio levels of an active call, read straight from the conference bridge.
     *
     * PJSUA2 conference-bridge direction (`pjsip/src/pjsua2/media.cpp`):
     * - `AudioMedia.getTxLevel()` calls `pjsua_conf_get_signal_level(id, NULL, &rx_level)`
     *   (port -> bridge), returned on a 0..100% scale (`level * 100 / 255`).
     * - `AudioMedia.getRxLevel()` calls `pjsua_conf_get_signal_level(id, &tx_level, NULL)`
     *   (bridge -> port), returned on a 0..100% scale (`level * 100 / 255`).
     *
     * On sound-device slot 0 (`captureDevMedia` / `playbackDevMedia`), `txLevel` is the
     * microphone going into the bridge and `rxLevel` is remote audio going to the speaker.
     * On a call slot (`audio`), `rxLevel` is our outgoing audio sent to the remote party
     * and `txLevel` is remote audio entering the bridge.
     */
    data class CallAudioLevels(
        val captureLevel: Long,
        val outgoingLevel: Long,
        val remoteLevel: Long,
        val captureDevice: Int,
        val captureDeviceName: String
    )

    fun probeCallAudioLevels(callId: Int, onResult: (CallAudioLevels?) -> Unit) {
        runOnPjsipThread {
            registerCurrentThreadEx()
            val levels = synchronized(pjsipLock) {
                try {
                    val call = callMap[callId] ?: return@synchronized null
                    val adm = endpoint?.audDevManager() ?: return@synchronized null
                    val audio = activeAudioMediaLocked(call) ?: return@synchronized null
                    val captureMedia = adm.captureDevMedia
                    val devIndex = adm.captureDev
                    val devName = try {
                        // The device list owns the AudioDevInfo entries, and pjsua2
                        // hands out non-owning views of them: the vector must stay
                        // alive while its entries are read, or GC can free the native
                        // memory first and the process dies with a SIGSEGV.
                        val devs = adm.enumDev2()
                        try {
                            devs.get(devIndex)?.name ?: ""
                        } finally {
                            runCatching { devs.delete() }
                        }
                    } catch (_: Throwable) {
                        ""
                    }
                    CallAudioLevels(
                        captureLevel = captureMedia.txLevel,
                        outgoingLevel = audio.rxLevel,
                        remoteLevel = audio.txLevel,
                        captureDevice = devIndex,
                        captureDeviceName = devName
                    )
                } catch (e: Throwable) {
                    log("probeCallAudioLevels failed for callId=$callId: ${e.message}", true)
                    null
                }
            }
            onResult(levels)
        }
    }

    /**
     * Re-opens the PJSIP capture device and re-establishes both bridges for an active
     * call. Needed when the mic reports digital silence: an AudioRecord opened while
     * the telephony HAL owned the capture path keeps returning zeros even after the
     * audio mode is restored, so a fresh open is the only way back to the real mic.
     *
     * [alternateCaptureDevice] escalates to another enumerated input when the
     * auto-selected device is dead on this build.
     */
    fun repairCallAudio(callId: Int, alternateCaptureDevice: Boolean, onDone: (String) -> Unit = {}) {
        runOnPjsipThread {
            registerCurrentThreadEx()
            val outcome = synchronized(pjsipLock) {
                try {
                    if (!callMap.containsKey(callId)) return@synchronized "call already ended"
                    val adm = endpoint?.audDevManager() ?: return@synchronized "no audio device manager"
                    val current = adm.captureDev
                    var target = -1
                    var targetName: String? = null
                    if (alternateCaptureDevice) {
                        // Entries are non-owning views into the vector: read them while it
                        // is alive, then free it explicitly (see probeCallAudioLevels).
                        val devs = adm.enumDev2()
                        try {
                            for (i in 0 until devs.size) {
                                val info = try { devs.get(i) } catch (_: Throwable) { null } ?: continue
                                if (info.inputCount > 0 && i != current) {
                                    target = i
                                    targetName = info.name
                                    break
                                }
                            }
                        } finally {
                            runCatching { devs.delete() }
                        }
                    }
                    val name = if (target >= 0) targetName ?: "#$target" else "auto"
                    adm.setCaptureDev(target)
                    rebridgeLocked(callId)
                    "capture device=$name (id=$target, was $current), bridges re-established"
                } catch (e: Throwable) {
                    log("repairCallAudio failed for callId=$callId: ${e.message}", true)
                    "repair failed: ${e.message}"
                }
            }
            onDone(outcome)
        }
    }

    private fun activeAudioMediaLocked(call: Call): AudioMedia? {
        val ci = call.info
        for (i in 0 until ci.media.size) {
            val mi = ci.media.get(i)
            if (mi.type != pjmedia_type.PJMEDIA_TYPE_AUDIO) continue
            if (mi.status != pjsua_call_media_status.PJSUA_CALL_MEDIA_ACTIVE) continue
            return AudioMedia.typecastFromMedia(call.getMedia(mi.index))
        }
        return null
    }

    private var inAppBridge: InAppCaptureBridge? = null
    private var inAppPlaylistPlayer: AudioMediaPlayer? = null
    private var liveCapturePort: LiveCapturePort? = null
    private var liveCaptureTarget: AudioMedia? = null
    private var liveCaptureTargetCallId: Int = -1

    /**
     * How many capture-capable sound devices the platform reports, as seen the last time
     * the device list was enumerated on the PJSIP thread. A phone that exposes a single
     * input gains nothing from re-opening the same device, so the mic repair ladder skips
     * its alternate-device rung there and reaches the in-app capture fallback sooner.
     */
    @Volatile
    var captureInputCount: Int = 1
        private set

    val hasAlternateCaptureDevice: Boolean
        get() = captureInputCount > 1

    /**
     * True while Voxa's own recorder playlist feeds the call. The device capture must
     * NOT be transmitted into the same call at the same time: two copies of one
     * microphone, offset by the playlist's buffering latency, reach the far end as a
     * doubled voice or an echo.
     */
    @Volatile
    var isInAppCaptureActive: Boolean = false
        private set

    private const val MIC_PREFS = "voxa_mic_health"
    private const val MIC_KEY_BROKEN = "device_capture_broken"

    /**
     * True once a call proved the device capture path stays dead even after repairs.
     * Persisted so every later call starts the in-app capture immediately and the far
     * end hears the user from the first moment, not after a fallback delay.
     */
    var deviceCaptureKnownBroken: Boolean = false
        private set

    private fun loadMicBrokenFlag() {
        deviceCaptureKnownBroken = try {
            appContext?.getSharedPreferences(MIC_PREFS, 0)?.getBoolean(MIC_KEY_BROKEN, false) ?: false
        } catch (_: Throwable) { false }
    }

    private fun markDeviceCaptureBroken() {
        deviceCaptureKnownBroken = true
        try {
            appContext?.getSharedPreferences(MIC_PREFS, 0)?.edit()?.putBoolean(MIC_KEY_BROKEN, true)?.apply()
        } catch (_: Throwable) {}
    }

    /**
     * Starts the in-app capture fallback: Voxa's own AudioRecord feeds the call through
     * a playlist player, bypassing PJSIP's sound device capture entirely. Called on the
     * third rung of the mic repair ladder when the device capture path stays dead.
     */
    fun startInAppCaptureFallback(callId: Int) {
        runOnPjsipThread {
            registerCurrentThreadEx()
            bridgeInAppCaptureLocked(callId)
        }
    }

    /**
     * Wires a real-time capture port into the call on the PJSIP thread. The port
     * replaces the old WAV-chunk playlist player, whose queue ahead of the call grew
     * the far end's delay by seconds every minute and dropped the mic entirely when
     * its chunk-writer thread died.
     */
    private fun bridgeInAppCaptureLocked(callId: Int) {
        synchronized(pjsipLock) {
            try {
                val call = callMap[callId] ?: return
                val adm = endpoint?.audDevManager() ?: return
                if (liveCapturePort == null) {
                    val port = LiveCapturePort { msg, err -> log(msg, err) }
                    if (!port.start()) {
                        log("IN-APP CAPTURE: live recorder failed to start for callId=$callId", true)
                        return
                    }
                    try {
                        port.create("voxa_live_cap")
                    } catch (e: Throwable) {
                        log("IN-APP CAPTURE: createPort failed: ${e.message}", true)
                        port.stop()
                        return
                    }
                    liveCapturePort = port
                }
                val port = liveCapturePort ?: return
                val captureMedia = try { adm.captureDevMedia } catch (_: Throwable) { null }
                val ci = call.info
                for (i in 0 until ci.media.size) {
                    val mi = ci.media.get(i)
                    if (mi.type != pjmedia_type.PJMEDIA_TYPE_AUDIO) continue
                    if (mi.status != pjsua_call_media_status.PJSUA_CALL_MEDIA_ACTIVE) continue
                    val aud = AudioMedia.typecastFromMedia(call.getMedia(mi.index))
                    // Detach the device capture first: from here on the live port is the
                    // ONLY microphone source feeding this call. Leaving both bridged makes
                    // the far end hear the same voice twice — the "double voice" reports.
                    try {
                        captureMedia?.stopTransmit(aud)
                    } catch (e: Throwable) {
                        log("IN-APP CAPTURE: could not detach device capture: ${e.message}", true)
                    }
                    try {
                        port.startTransmit(aud)
                        liveCaptureTarget = aud
                        liveCaptureTargetCallId = callId
                    } catch (e: Throwable) {
                        log("IN-APP CAPTURE: port transmit failed: ${e.message}", true)
                        return
                    }
                }
                isInAppCaptureActive = true
                log("IN-APP CAPTURE: live capture port bridged into callId=$callId, device capture detached", false)
                markDeviceCaptureBroken()
            } catch (e: Throwable) {
                log("IN-APP CAPTURE: bridging failed: ${e.message}", true)
            }
        }
    }

    /** Stops and cleans up the in-app capture fallback, if it was running. */
    fun stopInAppCaptureFallback() {
        runOnPjsipThread {
            registerCurrentThreadEx()
            var portToCleanup: LiveCapturePort? = null
            var bridgeToStop: InAppCaptureBridge? = null
            val liveCallId = synchronized(pjsipLock) {
                try { inAppPlaylistPlayer?.delete() } catch (_: Throwable) {}
                inAppPlaylistPlayer = null
                liveCapturePort?.let { port ->
                    // Only disconnect while the target call still exists with active media;
                    // disconnecting after hangup triggers PJSIP PJ_EINVAL (70004).
                    val targetCall = if (liveCaptureTargetCallId >= 0) callMap[liveCaptureTargetCallId] else null
                    val liveAud = if (targetCall != null) {
                        try { activeAudioMediaLocked(targetCall) } catch (_: Throwable) { null }
                    } else null
                    if (liveAud != null) {
                        try { port.stopTransmit(liveAud) } catch (_: Throwable) {}
                    }
                    portToCleanup = port
                }
                liveCaptureTarget = null
                liveCaptureTargetCallId = -1
                liveCapturePort = null
                bridgeToStop = inAppBridge
                inAppBridge = null
                isInAppCaptureActive = false
                _callSession.value?.callId?.takeIf { callMap.containsKey(it) }
            }
            // Stop AudioRecord / join readerThread outside pjsipLock so worker callbacks never stall.
            portToCleanup?.let { port ->
                try { port.stop() } catch (_: Throwable) {}
                synchronized(pjsipLock) {
                    try { port.delete() } catch (_: Throwable) {}
                }
            }
            bridgeToStop?.stop()
            // Hand the microphone back to the device path so a call that is still
            // running keeps sending audio after the fallback is torn down.
            if (liveCallId != null) {
                synchronized(pjsipLock) { rebridgeLocked(liveCallId) }
            }
        }
    }

    /** Forgets the persisted "capture is broken on this phone" verdict. */
    fun clearDeviceCaptureBrokenFlag() {
        deviceCaptureKnownBroken = false
        try {
            appContext?.getSharedPreferences(MIC_PREFS, 0)?.edit()
                ?.putBoolean(MIC_KEY_BROKEN, false)?.apply()
        } catch (_: Throwable) {}
    }

    /**
     * Bridges capture → call and call → playback and re-applies the current gains and
     * recorder taps. Callers must hold [pjsipLock] and run on the PJSIP thread.
     */
    private fun rebridgeLocked(callId: Int) {
        val call = callMap[callId] ?: return
        val adm = endpoint?.audDevManager() ?: return
        val ci = call.info
        val captureMedia = adm.captureDevMedia
        val playbackMedia = adm.playbackDevMedia
        SipEngine.audioRouter?.requestAudioFocus()
        val session = _callSession.value
        val baseGain = if (DeviceUtil.isEmulator()) {
            SipAudioController.MIC_GAIN_EMULATOR
        } else {
            SipAudioController.MIC_GAIN_REAL
        }
        for (i in 0 until ci.media.size) {
            val mi = ci.media.get(i)
            if (mi.type != pjmedia_type.PJMEDIA_TYPE_AUDIO) continue
            if (mi.status != pjsua_call_media_status.PJSUA_CALL_MEDIA_ACTIVE) continue
            val aud = AudioMedia.typecastFromMedia(call.getMedia(mi.index))
            // RX: call media -> playback (what we hear). TX: capture -> call media.
            // While the in-app playlist feeds the call the device capture stays detached,
            // otherwise the far end receives the microphone twice (double voice / echo).
            aud.startTransmit(playbackMedia)
            if (CaptureSourcePolicy.mayTransmitDeviceCapture(isInAppCaptureActive)) {
                captureMedia.startTransmit(aud)
            }
            // Empirical pjsua2 gain direction: adjustTxLevel = mic -> remote.
            aud.adjustTxLevel(if (session?.isMuted == true) 0f else baseGain)
            aud.adjustRxLevel(
                SipAudioController.callVolumeToPjsipLevel(
                    session?.rxVolume ?: SipAudioController.DEFAULT_RX_VOLUME
                )
            )
            recorder?.let { rec ->
                aud.startTransmit(rec)
                val micTap: AudioMedia = if (isInAppCaptureActive) {
                    liveCapturePort ?: captureMedia
                } else {
                    captureMedia
                }
                micTap.startTransmit(rec)
            }
            log("audio bridge re-established for callId=$callId stream=$i", false)
        }
    }

    /**
     * Re-establishes the bidirectional audio path (device → call, call → device)
     * for an active call. Used after un-hold / re-INVITE and after network switches
     * where pjsip does not always re-fire onCallMediaState with a usable media state.
     */
    fun reconnectAudioPathForCall(callId: Int) {
        runOnPjsipThread {
            registerCurrentThreadEx()
            synchronized(pjsipLock) {
                try {
                    val call = callMap[callId] ?: return@runOnPjsipThread
                    endpoint?.audDevManager()?.let { applyEchoCancellationLocked(it) }
                    val ci = call.info

                    rebridgeLocked(callId)

                    // Refresh the negotiated codec too (media may have been re-negotiated).
                    try {
                        for (i in 0 until ci.media.size) {
                            val mi = ci.media.get(i)
                            if (mi.type != pjmedia_type.PJMEDIA_TYPE_AUDIO) continue
                            val codec = try { call.getStreamInfo(mi.index)?.codecName } catch (_: Throwable) { "" }
                            if (!codec.isNullOrBlank()) {
                                val clean = codec.trim().uppercase()
                                _callSession.value = _callSession.value?.copy(negotiatedCodec = clean)
                                log("reconnectAudioPathForCall: re-negotiated codec = $clean", false)
                            }
                            break
                        }
                    } catch (e: Throwable) {
                        log("reconnectAudioPathForCall: codec refresh failed: ${e.message}", true)
                    }

                    // Media is ACTIVE again — flush any DTMF keyed during CALLING/EARLY
                    // or while the call was on hold (dialDtmf is dropped without an
                    // active audio stream otherwise).
                    SipAudioController.flushPendingDtmf()
                } catch (e: Throwable) {
                    log("reconnectAudioPathForCall failed for callId=$callId: ${e.message}", true)
                }
            }
        }
    }

    fun getAvailableCodecs(): List<com.voxa.sip.data.model.CodecInfo> {
        val ep = endpoint ?: return emptyList()
        // May be called from UI/IO threads (ViewModel). The native pjsua2 call
        // requires the calling thread to be registered with PJSIP — otherwise
        // pj_mutex assertions can abort the process.
        registerCurrentThreadEx()
        return synchronized(pjsipLock) {
            try {
                val codecs = ep.codecEnum2()
                try {
                    val result = mutableListOf<com.voxa.sip.data.model.CodecInfo>()
                    for (i in 0 until codecs.size) {
                        val codec = codecs.get(i)
                        val codecId = codec.codecId
                        val nameLower = codecId.lowercase()
                        val priority = codec.priority
                        val isAvailable = priority > 0.toShort()

                        val quality = when {
                            nameLower.contains("opus") || nameLower.contains("g722") ->
                                com.voxa.sip.data.model.CodecQuality.Excellent
                            nameLower.contains("pcma") || nameLower.contains("pcmu") || nameLower.contains("g729") ->
                                com.voxa.sip.data.model.CodecQuality.Fair
                            nameLower.contains("gsm") ->
                                com.voxa.sip.data.model.CodecQuality.Low
                            else ->
                                com.voxa.sip.data.model.CodecQuality.Minimal
                        }

                        val (bandwidth, mos) = when {
                            nameLower.contains("opus") -> 24 to 4.3f
                            nameLower.contains("g722") -> 64 to 4.1f
                            nameLower.contains("pcma") -> 64 to 4.0f
                            nameLower.contains("pcmu") -> 64 to 4.0f
                            nameLower.contains("g729") -> 8 to 3.7f
                            nameLower.contains("gsm") -> 13 to 3.5f
                            else -> 0 to 0f
                        }

                        var clockRate = 0L
                        var channelCount = 1L
                        val frameLength = 20L
                        when {
                            nameLower.contains("pcma") || nameLower.contains("pcmu") -> clockRate = 8000
                            nameLower.contains("g722") -> clockRate = 16000
                            nameLower.contains("g729") || nameLower.contains("gsm") -> clockRate = 8000
                            nameLower.contains("opus") -> clockRate = 48000
                        }
                        if (clockRate == 0L) {
                            val param = try { ep.codecGetParam(codecId) } catch (_: Throwable) { null }
                            if (param != null) {
                                try {
                                    clockRate = param.info.clockRate
                                    channelCount = param.info.channelCnt
                                } catch (_: Throwable) {
                                } finally {
                                    runCatching { param.delete() }
                                }
                            }
                        }

                    result.add(
                        com.voxa.sip.data.model.CodecInfo(
                            id = codecId,
                            name = codecId,
                            priority = priority,
                            isAvailable = isAvailable,
                            quality = quality,
                            clockRate = clockRate.toInt(),
                            channelCount = channelCount.toInt(),
                            frameLength = frameLength.toInt(),
                            bandwidthKbps = bandwidth,
                            estimatedMOS = mos
                        )
                    )
                }
                result
                } finally {
                    runCatching { codecs.delete() }
                }
            } catch (e: Exception) {
                log("Error enumerating codecs: ${e.message}", true)
                emptyList()
            }
        }
    }

    /**
     * Closes the PJSIP sound device so the mic (AudioRecord) is released.
     * Called after a call ends so the mic isn't held until the next call.
     * Must run on a PJSIP-registered thread; the next call's
     * forceAudioDevicesForCall() will re-open it automatically.
     */
    fun releaseSoundDevice() {
        // No-op: PJSIP automatically idles audio playback/capture when active call
        // media ports are disconnected. Do NOT call adm.setNullDev() here because
        // switching the driver to NullDev destroys the audio device driver state,
        // causing all subsequent calls (call 2, call 3, etc.) to have no earpiece/mic audio.
        logEx("releaseSoundDevice: call finished, audio driver kept ready for next call", false)
    }

    fun setCodecPriority(codecId: String, priority: Short) {
        // May be called from UI/IO threads (ViewModel). Register the calling
        // thread with PJSIP before touching native endpoint objects.
        registerCurrentThreadEx()
        synchronized(pjsipLock) {
            val ep = endpoint ?: return
            try {
                ep.codecSetPriority(codecId, priority)
                log("Codec priority set: $codecId -> $priority")
            } catch (e: Exception) {
                log("Error setting codec priority: ${e.message}", true)
            }
        }
    }

    fun destroy() {
        val destroyGen = engineGeneration.get()
        runOnPjsipThread {
            if (engineGeneration.get() != destroyGen) {
                log("destroy skipped: newer init() already requested", false)
                return@runOnPjsipThread
            }
            val liveService = hasLiveServiceInstance()
            val liveCall = _callSession.value != null
            val liveTelecom = SipConnectionService.hasLiveConnections()
            val pendingDial = SipConnectionService.hasPendingDial()
            if (!EngineTeardownPolicy.shouldDestroy(liveService, liveCall, liveTelecom, pendingDial)) {
                log(
                    "destroy skipped: engine still in use (service=$liveService, call=$liveCall, " +
                        "telecom=$liveTelecom, pendingDial=$pendingDial)",
                    false
                )
                return@runOnPjsipThread
            }
            registerCurrentThreadEx()
            try {
            synchronized(initLock) {
                if (engineGeneration.get() != destroyGen) return@runOnPjsipThread
                if (!EngineTeardownPolicy.shouldDestroy(
                        hasLiveServiceInstance = hasLiveServiceInstance(),
                        hasActiveCall = _callSession.value != null,
                        hasLiveTelecomConnection = SipConnectionService.hasLiveConnections(),
                        hasPendingDial = SipConnectionService.hasPendingDial()
                    )
                ) {
                    log("destroy skipped: service instance or call appeared while tearing down", false)
                    return@runOnPjsipThread
                }
                synchronized(pjsipLock) {
                    callMap.values.forEach { it.safeDeleteLocked() }
                    callMap.clear()
                    accountMap.values.forEach { deleteAccountNative(it) }
                    accountMap.clear()

                    stopRecordingLocked()

                    transportManager.udpTransportId = -1
                    transportManager.tcpTransportId = -1
                    transportManager.tlsTransportId = -1
                    transportManager.tlsVerifiedTransportId = -1

                    endpoint?.libDestroy()
                    endpoint?.delete()
                    endpoint = null
                }
            }

                logWriter?.delete()
                logWriter = null

                registeredThreads.clear()
                registeredAccounts.clear()

                if (::audioManager.isInitialized) {
                    audioManager.mode = AudioManager.MODE_NORMAL
                    @Suppress("DEPRECATION")
                    audioManager.isSpeakerphoneOn = false
                }
                log("destroy: PJSIP endpoint destroyed", false)
            } catch (e: Throwable) {
                log("destroy failed: ${e.message}", true)
            } finally {
                synchronized(threadLock) {
                    if (engineGeneration.get() == destroyGen && endpoint == null && !hasLiveServiceInstance()) {
                        // Teardown complete; stop the worker thread only when no newer init()/service raced us.
                        stopPjsipThread()
                    }
                }
            }
        }
    }

    fun formatDialUri(destination: String, account: SipAccount?): String {
        val trimmed = destination.trim()
        val useSips = account?.useSipsUri == true && account.transport == Transport.TLS
        val scheme = if (useSips) "sips" else "sip"
        val transportSuffix = when (account?.transport) {
            Transport.TCP -> ";transport=tcp"
            Transport.TLS -> if (useSips) "" else ";transport=tls"
            else -> ""
        }
        if ((trimmed.startsWith("sip:", ignoreCase = true) || trimmed.startsWith("sips:", ignoreCase = true)) &&
            trimmed.contains("@")
        ) {
            val cleanedFull = trimmed.filter { !it.isWhitespace() }
            return if (!cleanedFull.contains("transport=", ignoreCase = true) && transportSuffix.isNotEmpty()) {
                cleanedFull + transportSuffix
            } else {
                cleanedFull
            }
        }
        if (trimmed.contains("@") && !trimmed.contains(" ")) {
            val noPrefix = trimmed.removePrefix("sip:").removePrefix("sips:")
            val base = "$scheme:$noPrefix"
            return if (!base.contains("transport=", ignoreCase = true) && transportSuffix.isNotEmpty()) {
                base + transportSuffix
            } else {
                base
            }
        }

        var rawNumber = trimmed
            .replace("<", "")
            .replace(">", "")
        when {
            rawNumber.startsWith("sip:", ignoreCase = true) -> rawNumber = rawNumber.substring(4)
            rawNumber.startsWith("sips:", ignoreCase = true) -> rawNumber = rawNumber.substring(5)
            rawNumber.startsWith("tel:", ignoreCase = true) -> rawNumber = rawNumber.substring(4)
            rawNumber.startsWith("voxa:", ignoreCase = true) -> rawNumber = rawNumber.substring(5)
        }
        rawNumber = rawNumber.substringBefore("@").substringBefore(";").trim()
        val number = if (rawNumber.none { it.isLetter() }) {
            rawNumber.filter { !it.isWhitespace() && it != '-' && it != '(' && it != ')' && it != '.' }
        } else {
            rawNumber.filter { !it.isWhitespace() && it != '(' && it != ')' }
        }

        val domain = account?.domain?.trim()?.removePrefix("sip:")?.removePrefix("sips:") ?: ""
        return if (domain.isNotBlank()) {
            val hostWithPort = if (account?.port != null && account.port > 0 && !domain.contains(":")) {
                "$domain:${account.port}"
            } else {
                domain
            }
            "$scheme:$number@$hostWithPort$transportSuffix"
        } else {
            "$scheme:$number"
        }
    }

    private fun formatSipUri(destination: String, accountId: String? = null): String {
        val targetAccountId = accountId ?: _callSession.value?.accountId
        val account = if (targetAccountId != null) accountConfigs[targetAccountId] else null
        return formatDialUri(destination, account)
    }

    // ── Server Inspection helpers ────────────────────────────────────

    /**
     * Snapshot the negotiated codec and call state for the currently active call.
     * Safe to call from any thread (serialized through pjsipLock).
     * Returns a triple of (codecName, clockRateHz, dumpText) or null if no active call.
     */
    fun snapshotCallQuality(): Triple<String, Int, String>? {
        return runOnPjsipThreadAndWait {
            registerCurrentThreadEx()
            synchronized(pjsipLock) {
                val session = _callSession.value ?: return@synchronized null
                val call = callMap[session.callId] ?: return@synchronized null
                try {
                    val ci = call.info
                    var codecName = ""
                    var clockRate = 0
                    for (i in 0 until ci.media.size) {
                        val mi = ci.media.get(i)
                        if (mi.type != pjmedia_type.PJMEDIA_TYPE_AUDIO) continue
                        val streamInfo = try { call.getStreamInfo(mi.index) } catch (_: Throwable) { null }
                        if (streamInfo != null) {
                            codecName = streamInfo.codecName ?: ""
                            clockRate = try { streamInfo.codecClockRate.toInt() } catch (_: Throwable) { 0 }
                        }
                        break
                    }
                    // call.dump() gives the full SDP + media path info
                    val dump = try { call.dump(true, "") } catch (_: Throwable) { "" }
                    Triple(codecName, clockRate, dump)
                } catch (e: Throwable) {
                    log("snapshotCallQuality failed: ${e.message}", true)
                    null
                }
            }
        }
    }

    /**
     * Attempt to send a single DTMF digit using the same logic as [SipAudioController.sendDtmf]
     * but returns a diagnostic result (method used, success/failure).
     */
    fun probeDtmf(digit: Char): Pair<String, Boolean> {
        return runOnPjsipThreadAndWait {
            registerCurrentThreadEx()
            synchronized(pjsipLock) {
                val session = _callSession.value
                    ?: return@synchronized "NO_SESSION" to false
                val call = callMap[session.callId]
                    ?: return@synchronized "NO_CALL" to false

                // Check if media is active
                val mediaActive = try {
                    val ci = call.info
                    (0 until ci.media.size).any { idx ->
                        val mi = ci.media.get(idx)
                        mi.type == pjmedia_type.PJMEDIA_TYPE_AUDIO &&
                            mi.status == pjsua_call_media_status.PJSUA_CALL_MEDIA_ACTIVE
                    }
                } catch (_: Throwable) { false }

                if (!mediaActive) {
                    return@synchronized "BUFFERED" to false
                }

                // Try RFC 2833 first, fall back to SIP-INFO
                try {
                    call.dialDtmf(digit.toString())
                    "RFC2833" to true
                } catch (_: Throwable) {
                    try {
                        val prm = CallSendRequestParam().apply { method = "INFO" }
                        prm.txOption = SipTxOption().apply {
                            contentType = "application/dtmf-relay"
                            msgBody = "Signal=$digit\r\nDuration=160"
                        }
                        call.sendRequest(prm)
                        "SIP-INFO" to true
                    } catch (_: Throwable) {
                        "FAILED" to false
                    }
                }
            }
        } ?: ("NO_ENGINE" to false)
    }

    /** Hook so SipCallDelegate (no engine reference) can start the fallback. */
    fun startInAppCaptureFallbackStatic(callId: Int, onDone: (String) -> Unit = {}) {
        startInAppCaptureFallback(callId)
        onDone("requested for callId=$callId")
    }

    /** Stop the in-app capture fallback when a call ends. */
    fun stopInAppCaptureFallbackStatic() {
        stopInAppCaptureFallback()
    }
}
