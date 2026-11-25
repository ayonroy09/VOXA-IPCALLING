package com.voxa.sip.data.model

import java.util.UUID

enum class SrtpMode(val label: String, val description: String) {
    DISABLED("Off", "Standard voice call (no extra encryption)"),
    OPTIONAL("Automatic (Recommended)", "Encrypts your voice automatically whenever the other side supports it"),
    MANDATORY("Always Encrypted (Strict)", "Only allow encrypted calls — blocks calls if encryption isn't supported")
}

enum class EncryptionLevel(val badgeLabel: String) {
    FULL_TLS_SRTP("Fully Encrypted"),
    MEDIA_ONLY_SRTP("Voice Encrypted"),
    SIGNALING_ONLY_TLS("Signaling Protected"),
    UNENCRYPTED("Standard Call")
}

enum class CallIntegrationMode(val title: String, val subtitle: String) {
    SYSTEM_DIALER(
        "Google Dialer (Experimental)",
        "Answer and place calls inside your phone's default dialer (Google Phone). Experimental — on some phones this integration causes one-way audio or a silent microphone"
    ),
    CALL_REDIRECTION(
        "Smart Call Switcher (Experimental)",
        "Ask whether to use Voxa or your SIM card when dialing from your Phone app. Experimental — same dialer-handoff risks as the option above"
    ),
    SELF_MANAGED(
        "Voxa Call Screen",
        "Use Voxa's own full-screen call interface for all internet calls"
    ),
    DISABLED(
        "Direct Mode (Recommended)",
        "Keep Voxa completely separate from your phone's built-in dialer — the most reliable way to use Voxa"
    )
}

enum class RedirectionBehavior(val title: String, val subtitle: String) {
    ASK_EVERY_TIME("Ask Every Time", "Show a quick SIM vs. Voxa picker whenever you dial"),
    ALWAYS_SIP("Always Use Voxa", "Automatically place regular calls through Voxa (emergency numbers always use SIM)"),
    PREFIX_RULES_ONLY("Specific Prefixes Only", "Only use Voxa for numbers starting with your chosen codes"),
    DISABLED("Paused", "Let all calls go through your regular mobile SIM")
}

enum class BatteryProfile(
    val title: String,
    val subtitle: String,
    val simpleExplanation: String
) {
    ULTRA_SAVER(
        title = "Max Battery Saver",
        subtitle = "15 min Doze heartbeat • 90s UDP keep-alive • Zero idle wake locks",
        simpleExplanation = "(Best battery life. Your phone sleeps deeply when idle and wakes up as soon as a call arrives — no incoming call will ever be declined.)"
    ),
    BALANCED(
        title = "Balanced (Recommended)",
        subtitle = "10 min Doze heartbeat • 55s UDP keep-alive • Zero idle wake locks",
        simpleExplanation = "(Best for everyday use. Saves battery all day while keeping your line ready on Wi-Fi and mobile data — no incoming call will ever be declined.)"
    ),
    INSTANT(
        title = "Strongest Connection",
        subtitle = "4 min heartbeat • 25s UDP keep-alive • Aggressive NAT refresh",
        simpleExplanation = "(Refreshes your connection more often for strict mobile networks. Uses slightly more battery, and guarantees your line stays reachable with zero declined calls.)"
    )
}

data class ProviderPreset(
    val id: String,
    val name: String,
    val domain: String,
    val defaultPort: Int?,
    val transport: Transport,
    val srtpMode: SrtpMode,
    val currencySymbol: String,
    val balanceEnabled: Boolean
)

val BUILT_IN_PROVIDER_PRESETS = listOf(
    ProviderPreset(
        id = "amarip",
        name = "AmarIP",
        domain = "sip.amarip.net",
        defaultPort = null,
        transport = Transport.UDP,
        srtpMode = SrtpMode.OPTIONAL,
        currencySymbol = "৳",
        balanceEnabled = true
    ),
    ProviderPreset(
        id = "webvoice",
        name = "WebVoice",
        domain = "103.129.202.202",
        defaultPort = null,
        transport = Transport.UDP,
        srtpMode = SrtpMode.OPTIONAL,
        currencySymbol = "৳",
        balanceEnabled = true
    ),
    ProviderPreset(
        id = "custom_tls",
        name = "Custom Encrypted",
        domain = "",
        defaultPort = 5061,
        transport = Transport.TLS,
        srtpMode = SrtpMode.OPTIONAL,
        currencySymbol = "$",
        balanceEnabled = false
    )
)

data class SipAccount(
    val id: String = UUID.randomUUID().toString(),
    val label: String = "",
    val username: String = "",
    val password: String = "",
    val domain: String = "",
    val proxy: String = "",
    val port: Int? = null,
    val transport: Transport = Transport.UDP,
    val isEnabled: Boolean = true,
    val isDefault: Boolean = false,
    val regStatus: RegStatus = RegStatus.UNREGISTERED,
    val regStatusText: String = "",
    // Audio quality settings
    val codec: PreferredCodec? = null,
    val enabledCodecs: Set<PreferredCodec> = DEFAULT_ENABLED_CODECS,
    val ecEnabled: Boolean = false,
    val nsEnabled: Boolean = false,
    val agcEnabled: Boolean = true,
    val ringtoneUri: String? = null,
    // Call Encryption (TLS + SRTP)
    val srtpMode: SrtpMode = SrtpMode.OPTIONAL,
    val requireSecureSignaling: Boolean = false,
    val tlsVerifyServer: Boolean = false,
    val useSipsUri: Boolean = false,
    // NAT Traversal (opt-in ICE/TURN per account so legacy servers stay compatible)
    val enableIce: Boolean = false,
    val enableTurn: Boolean = false,
    // Hardened Balance API (strict domain matching or user-configured HTTPS endpoint)
    val balanceEnabled: Boolean = true,
    val balanceApiUrl: String = "",
    val currencySymbol: String = ""
) {
    val displayName: String get() = label.ifBlank { "$username@$domain" }
}

enum class Transport { UDP, TCP, TLS }

enum class TurnTransport { UDP, TCP, TLS }

enum class PreferredCodec {
    G711U,
    G711A,
    G722,
    G729,
    Opus,
}

val DEFAULT_ENABLED_CODECS: Set<PreferredCodec> = setOf(
    PreferredCodec.G711A,
    PreferredCodec.G711U,
    PreferredCodec.G722,
    PreferredCodec.G729,
    PreferredCodec.Opus,
)

enum class RegStatus {
    UNREGISTERED,
    REGISTERING,
    REGISTERED,
    ERROR
}

data class RegistrationEvent(
    val accountId: String,
    val status: RegStatus,
    val statusCode: Int,
    val reason: String = ""
)

data class CallSession(
    val callId: Int = -1,
    val accountId: String = "",
    val remoteUri: String = "",
    val remoteDisplayName: String = "",
    val direction: CallDirection = CallDirection.OUTGOING,
    val state: CallState = CallState.IDLE,
    val durationSeconds: Long = 0L,
    val isMuted: Boolean = false,
    val isSpeaker: Boolean = false,
    val isOnHold: Boolean = false,
    val isRecording: Boolean = false,
    val isRecordingPending: Boolean = false,
    val rxVolume: Float = com.voxa.sip.service.SipAudioController.DEFAULT_RX_VOLUME,
    val negotiatedCodec: String? = null,
    val disconnectCode: Int? = null,
    val disconnectReason: String? = null,
    val callLogId: String = UUID.randomUUID().toString(),
    val startedAtMs: Long = System.currentTimeMillis(),
    // Live encryption verification state
    val isSignalingEncrypted: Boolean = false,
    val isMediaEncrypted: Boolean = false,
    val encryptionSuite: String? = null,
    val encryptionLevel: EncryptionLevel = EncryptionLevel.UNENCRYPTED,
    val transportLabel: String = "UDP",
    // True when rendered natively by Google Phone / system InCallService
    val isSystemDialerManaged: Boolean = false
)

enum class CallDirection { INCOMING, OUTGOING }

data class CallLogEntry(
    val id: String = UUID.randomUUID().toString(),
    val accountId: String = "",
    val remoteUri: String = "",
    val remoteDisplayName: String = "",
    val direction: CallDirection = CallDirection.OUTGOING,
    val missed: Boolean = false,
    val timestampMs: Long = System.currentTimeMillis(),
    val durationSeconds: Long = 0L,
    val disconnectCode: Int? = null,
    val disconnectReason: String? = null,
)

enum class CallState {
    IDLE,
    CALLING,
    INCOMING,
    EARLY,
    CONNECTING,
    CONFIRMED,
    DISCONNECTED,
}

enum class KeypadDesign { Grid, Rounded, Ring }

enum class IncomingCallMode { Slider, Buttons }

enum class ThemeMode { System, Light, Dark, Dynamic, Obsidian, Quartz }

data class CodecInfo(
    val id: String,
    val name: String,
    val priority: Short,
    val isAvailable: Boolean,
    val quality: CodecQuality,
    val clockRate: Int,
    val channelCount: Int,
    val frameLength: Int,
    val bandwidthKbps: Int = 0,
    val estimatedMOS: Float = 0f,
)

enum class CodecQuality(val label: String, val level: Int) {
    Excellent("Excellent", 5),
    Good("Good", 4),
    Fair("Fair", 3),
    Low("Low", 2),
    Minimal("Minimal", 1),
}

enum class AudioDeviceMode { EARPIECE, SPEAKER, BLUETOOTH }

// ── Server Inspector Models ─────────────────────────────────────────

enum class InspectStatus { IDLE, RUNNING, PASS, WARN, FAIL }

data class DnsResult(
    val status: InspectStatus = InspectStatus.IDLE,
    val host: String = "",
    val resolvedIp: String? = null,
    val latencyMs: Long = 0,
    val error: String? = null,
)

data class RegisterResult(
    val status: InspectStatus = InspectStatus.IDLE,
    val statusCode: Int = 0,
    val statusText: String = "",
    val latencyMs: Long = 0,
    val transport: String = "",
    val error: String? = null,
)

data class CallQualitySnapshot(
    val status: InspectStatus = InspectStatus.IDLE,
    val negotiatedCodec: String = "",
    val clockRateHz: Int = 0,
    val callDurationSec: Long = 0,
    val qualitySummary: String = "",
    val error: String? = null,
)

data class DtmfResult(
    val status: InspectStatus = InspectStatus.IDLE,
    val method: String = "",
    val digit: Char = ' ',
    val accepted: Boolean = false,
    val error: String? = null,
)

data class ServerInspection(
    val host: String = "",
    val dns: DnsResult = DnsResult(),
    val register: RegisterResult = RegisterResult(),
    val callQuality: CallQualitySnapshot = CallQualitySnapshot(),
    val dtmf: DtmfResult = DtmfResult(),
    val startedAtMs: Long = 0L,
    val finishedAtMs: Long = 0L,
)
