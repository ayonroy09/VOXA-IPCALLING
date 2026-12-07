# VOXA (`com.voxa.sip`) — App Understanding Guide (for future AI model edits)

This document is the single source of context for anyone (human or AI) making
changes to this codebase. Read it before editing. Paths are relative to the
repo root unless stated otherwise.

Last updated: 2026-12-07 (v4.7.1). This guide covers the Voxa codebase architecture across Kotlin, Jetpack Compose Soft Dial UI, Room v4, Android Telecom, and PJSIP 2.18.0. See `HANDOFF.md` for session history and `AGENTS.md` for build commands and hard invariants.

---

## 1. What this app is

VOXA is a **SIP softphone** for Android, in Kotlin + Jetpack Compose (Material 3 Expressive, Soft Dial token layer). It registers SIP accounts and makes/receives VoIP calls over data/Wi-Fi using the bundled **PJSIP 2.18.0 / pjsua2** native stack (with OpenSSL 3.3.2, libopus, and WebRTC AEC).

- Single module `app/`, namespace/applicationId `com.voxa.sip`.
- `minSdk 26`, `targetSdk 35`, `compileSdk 36`. Version 4.7.1 (versionCode 471).
- **Offline-first**: no backend server. All data lives on-device (DataStore + Room v4); the app speaks SIP directly to the user's own SIP server.
- **Direct Mode default + optional Google Phone integration**: Direct Mode is the reliable default; calls (incoming and outgoing) can optionally be placed inside the system Phone app (Google Dialer, experimental) via a Telecom `PhoneAccount`, with fail-safe fallback to Voxa's own UI.

### Big-picture architecture

```
┌───────────────────────── UI (Compose, M3 Expressive) ─────────────────┐
│ MainActivity → AppNavHost + CallOverlay                               │
│ Screens (home/ dialpad/ call/) ← StateFlow ← SipViewModel             │
└───────────────────────────────────────────────────────────────────────┘
        ▲ flows (callSession, accounts, settings, balance)
        │ actions (answer, hangup, route audio, telecom handoff)
┌─────────────────────────── SERVICE LAYER ─────────────────────────────┐
│ SipService (foreground; FGS types via ForegroundServiceTypes)         │
│   ├─ SipEngine (pjsua2 singleton; PjsipThread + pjsipLock)            │
│   │     ├─ SipAccountDelegate (registration, INVITE events)           │
│   │     ├─ SipCallDelegate (Call state machine, audio bridges)        │
│   │     ├─ SipTransportManager (UDP/TCP/TLS transports, keep-alive)   │
│   │     └─ SipAudioController (mic/speaker bridges, EC, levels)       │
│   ├─ Telecom: SipConnectionService / TelecomHelper /                  │
│   │            VoxaCallRedirectionService / CallChooserActivity        │
│   ├─ Audio: SipAudioRouter, SipRingtonePlayer                         │
│   ├─ Power/push: SipWakeLockManager, SipPushManager (UnifiedPush),    │
│   │              SipKeepAliveReceiver, VoxaPushReceiver, BootReceiver  │
│   └─ UI support: SipServiceNotification, RecordingManager,            │
│                   SipIncomingCallHandler, CallEncryptionHelper,        │
│                   CallHangupResolver, IncomingCallFallbackPolicy       │
└───────────────────────────────────────────────────────────────────────┘
┌─────────────────────────── DATA LAYER ────────────────────────────────┐
│ AccountRepository (DataStore Preferences: accounts + settings;        │
│                    secrets via CryptoHelper AES-256-GCM KeyStore)     │
│ BalanceRepository (zero-leak balance HTTP: matched hosts only)        │
│ CallLogRepository (Room, 500-entry cap) · ContactsRepository (Room)   │
│ util/: CryptoHelper, TlsCaHelper, UpdateChecker (GitHub Releases),    │
│        SipLogger, DeviceUtil, AppIconHelper, ContactPhotoUtil         │
└───────────────────────────────────────────────────────────────────────┘
```

**Key invariant — the PJSIP threading doctrine** (documented at the top of
`service/SipEngine.kt`): pjsua2 is NOT thread-safe. Concurrent native access
causes `pj_mutex_unlock()` SIGABRT crashes. The mitigation:

- Every **app-initiated** native call runs on a dedicated
  `HandlerThread("PjsipThread")` via `SipEngine.runOnPjsipThread(...)`.
- A global `pjsipLock` monitor serializes *every* native touch, including
  PJSIP worker-thread callbacks in the delegates.
- Non-worker threads call `SipEngine.registerCurrentThreadEx()` first.
- **Never call `call.getMedTransportInfo()`** — native SIGABRT in this build.
- **Never add a third thread that calls pjsua2 directly.**

---

## 2. Tech stack (`app/build.gradle`)

| Area | Choice |
|---|---|
| UI | Jetpack Compose (BOM, Material 3), Navigation Compose, `material-icons-extended` |
| SIP | `app/libs/pjsua2-classes.jar` (SWIG bindings) + `app/src/main/jniLibs/arm64-v8a/{libpjsua2.so,libc++_shared.so}` — PJSIP 2.18.0 (arm64-v8a; OpenSSL 3.3.2, libopus, WebRTC AEC) |
| Local storage | DataStore Preferences (accounts/settings) + Room v4 (`schemas/` exported, explicit `Migrations`, **never** `fallbackToDestructiveMigration`) |
| Serialization | Gson (import/export, balance API) |
| Images | Coil (`io.coil-kt:coil-compose`) |
| Build | AGP 9.1.1 + Kotlin 2.3.10 (Compose plugin) + KSP (Room); Gradle 9.9.1 |
| Signing | env vars (`STORE_FILE/STORE_PASSWORD/KEY_ALIAS/KEY_PASSWORD`) or root `keystore.properties` (git-ignored); `file()` resolves relative to `app/`, so use `../debug.keystore` |
| Release | R8 minify + `shrinkResources`; `./gradlew copySignedApk` → `~/Downloads/VOXA-v<version>-<date>-signed.apk` |

Removed vs. the old app (do not re-add): Start.io ads, Firebase (Auth,
Firestore, Crashlytics, Analytics), Credential Manager, ABI splits for
armeabi-v7a. The APK is intentionally lean and ad-free.

---

## 3. Directory map

```
app/src/main/java/com/voxa/sip/
├── MainActivity.kt          # single Activity; AppNavHost, CallOverlay, insets
├── VoxaApplication.kt       # Application; never startForegroundService here
├── data/
│   ├── local/               # Room: AppDatabase (v4), DAOs, entities, Converters, MigrationDdl
│   ├── model/               # SipModels.kt (CallSession, settings enums), Contact
│   └── repository/          # Account, Balance, CallLog, Contacts repositories
├── service/                 # all background/SIP/telecom components (see §4)
├── ui/
│   ├── SipViewModel.kt      # single ViewModel; all StateFlows + user actions
│   ├── components/          # AppBars, FloatingPillNavBar, Dialogs,
│   │                        # AppMenuBottomSheet, StatusIndicators, ContactAvatar
│   ├── screens/             # one file per screen (+ home/, dialpad/, call/ subdirs)
│   └── theme/               # VoxaTokens (Soft Dial), VoxaTheme, VoxaTypography
└── util/                    # CryptoHelper, TlsCaHelper, UpdateChecker, SipLogger…
app/src/main/AndroidManifest.xml  # FGS types: dataSync|phoneCall|specialUse|microphone
app/src/test/java/com/voxa/sip/   # JVM unit tests (pure-logic classes)
app/schemas/                      # exported Room schemas (keep in VCS)
```

---

## 4. Service layer — who does what

- **`SipEngine.kt`** — pjsua2 singleton. Owns endpoint, account, call map,
  `PjsipThread`, `pjsipLock`, and the public API the rest of the app calls
  (`makeCall`, `answerCall`, `hangupCall`, audio re-bridges, dump parsing).
  Exposes `callSession: StateFlow<CallSession?>`.
- **`SipAccountDelegate.kt`** — pjsua2 `Account` callbacks: registration state
  mapping (REGISTERED/REGISTERING/ERROR/UNREGISTERED), incoming INVITE
  dispatch, exponential retry backoff for registration.
- **`SipCallDelegate.kt`** — pjsua2 `Call` callbacks: the call state machine,
  media state handling, audio bridge (re)establishment, `TX-PROBE` diagnostic
  2.5s after CONFIRMED (early warning for silent TX / one-way audio),
  auto-record hooks.
- **`SipService.kt`** — foreground service. Collects account + call flows;
  starts/stops FGS with the right type, drives ringtone, notifications,
  vibration, proximity/wake locks, balance auto-fetch, call-state observers.
- **`ForegroundServiceTypes.kt`** — pure resolver: active calls promote to
  `phoneCall|microphone` (API 34+, mic capture!), idle demotes to
  `specialUse`/`dataSync`. Unit-tested.
- **Telecom (Google Phone)**:
  - `TelecomHelper` — PhoneAccount registration (Voxa branding), mode logic,
    `reportIncomingCall` (returns success), Calling-Account settings intent.
  - `SipConnectionService` — `ConnectionService`; outgoing + incoming
    `Connection`s, `onCreateIncomingConnectionFailed` fail-safe.
  - `IncomingCallFallbackPolicy` — pure decision core (report to Telecom vs
    Voxa UI). Unit-tested.
  - `SipIncomingCallHandler` — reports incoming calls to Telecom; posts
    Voxa's own full-screen notification when Telecom can't take the call.
  - `VoxaCallRedirectionService` — lets Google Dialer place calls through
    Voxa; always `placeCallUnmodified()` for emergency numbers.
  - `CallChooserActivity` — disambiguation UI when both Voxa and SIM apply.
- **Audio**: `SipAudioRouter` (route selection: earpiece/speaker/BT),
  `SipAudioController` (native bridge/level control), `SipRingtonePlayer`.
- **Power/push**: `SipWakeLockManager` (burst locks only, released in
  `finally`), `SipPushManager` (UnifiedPush auto-bind, Doze-aware
  `setAndAllowWhileIdle` heartbeats), `SipKeepAliveReceiver`,
  `VoxaPushReceiver`, `BootReceiver`.
- **Misc**: `SipServiceNotification` (CallStyle + service notifications),
  `RecordingManager` (call recording files), `CallEncryptionHelper`
  (TLS/SRTP state from `call.dump()`), `CallHangupResolver` (disconnect-cause
  mapping, unit-tested).

---

## 5. Data layer

- **`AccountRepository`** — DataStore Preferences. SIP accounts (JSON,
  passwords encrypted via `CryptoHelper.encryptForStorage()`), all settings
  keys, call-integration mode, ringtone/push preferences. `unsecureAccount`
  decrypts only for in-memory call use.
- **`CallLogRepository`** — Room; insert with **500-entry cap**.
- **`ContactsRepository`** — Room contacts with photo URIs.
- **`BalanceRepository`** — posts credentials ONLY to strictly matched
  AmarIP/WebVoice hosts or a user-configured `https://` URL (zero-leak rule).
- **`AppDatabase`** — version 4 (`DATABASE_VERSION`), `exportSchema = true`, explicit
  `MIGRATION_1_2`/`MIGRATION_2_3`/`MIGRATION_3_4` registered as `MIGRATIONS`. Add a new
  `Migration` + bump the version; never destructive.
- **`CryptoHelper`** — AndroidKeyStore AES-256-GCM for stored secrets;
  PBKDF2 + AES-GCM for portable backup payloads.
- **`TlsCaHelper`** — ensures a system CA bundle PEM for PJSIP TLS
  (`tlsConfig.caListFile`; never `setCaListPath`).

---

## 6. UI layer

- One Activity (`MainActivity`), one `NavHost`, one `SipViewModel` shared by
  every screen. Call UI lives in `CallOverlay` (CallScreen / IncomingCallScreen)
  layered over the nav host — not as navigation destinations.
- **System-dialer calls**: when `session.isSystemDialerManaged`, CallOverlay
  short-circuits to `ActiveInPhoneAppPill` ("Active call in your Phone app") —
  Google Phone owns ringing/answer/in-call UI. Never draw a second answer
  surface, post Voxa's CallStyle notification, or play Voxa's ringtone then.
- Theme: `VoxaTheme.kt` (M3 Expressive tonal surfaces `surfaceContainer*`,
  expressive shapes: rounded cards + pill buttons/chips), `VoxaTypography.kt`.
  `resConfigs "en"` — English-only resources.
- UX rule: no raw VoIP jargon (`ICE`, `STUN`, `TURN`, `pn-prid`) in
  user-facing settings unless paired with a plain-English explanation.
- Touch targets ≥ 48dp; grouped cards; `FloatingPillNavBar` centered over
  content.

---

## 7. How a call flows (outgoing and incoming)

**Outgoing (from Voxa or redirected from Google Phone):**
Dialpad → `SipViewModel.call()` → `SipEngine.makeCall` on PjsipThread →
`SipCallDelegate` state machine (EARLY → CONFIRMED) → audio bridges +
`setActive()` on the Telecom connection (outgoing calls stay `setDialing()`
until CONFIRMED; **never `setRinging()` on outgoing**).

**Incoming:**
INVITE → `SipAccountDelegate.onIncomingCall` → `SipIncomingCallHandler` →
`TelecomHelper.reportIncomingCall` → Google Phone rings natively (Voxa's own
UI/ringtone/notification suppressed) → user answers there →
`SipConnection.onAnswer` → FGS promoted (`phoneCall|microphone`) →
`SipEngine.answerCall` → audio bridges → CONFIRMED. If Telecom can't take the
call (mode off, Calling Account disabled, throw, or
`onCreateIncomingConnectionFailed`), the fallback chain shows Voxa's own
incoming UI instead — a call is never dropped for lack of UI.

**Foreground-service lifecycle:** `SipService.startServiceForeground` picks
the type from `ForegroundServiceTypes` based on call state; every state
transition re-evaluates it. On Android 14+, `phoneCall` alone does NOT grant
background mic capture — that was the one-way-audio P0 bug.

---

## 8. Tests & verification

- JVM unit tests in `app/src/test/java/com/voxa/sip/`:
  `VoxaPhase2Test`, `RoutineAuditTest`, `PureJvmEdgeCasesTest`,
  `service/CallHangupResolverTest`, `service/CaptureSourcePolicyTest`,
  `service/ForegroundServiceTypesTest`, `service/IncomingCallFallbackPolicyTest`,
  `service/MicHealthPolicyTest`, `ui/screens/UtilsAndDialUriTest` — 63 tests
  across 9 suites, all pure JVM logic (no Robolectric / device harness required).
- Pattern: extract pure decision objects (`ForegroundServiceTypes`,
  `IncomingCallFallbackPolicy`, `CallHangupResolver`, `EchoControl`,
  `LivePcm`, `PcmRingBuffer`) and test them on the JVM.
- Definition of Done: `:app:testDebugUnitTest`, `:app:assembleDebug`, AND `:app:lintDebug` exit 0.
- UI verification is Compose + on-device (no web preview exists for this app).

---

## 9. Hard invariants (violating these re-introduces fixed crashes/bugs)

1. **PJSIP threading doctrine** (§1) — PjsipThread + `pjsipLock`, never a
   third native thread, never `getMedTransportInfo()`.
2. **FGS mic type** — during calls the FGS must include
   `FOREGROUND_SERVICE_TYPE_MICROPHONE` on API 34+ (`ForegroundServiceTypes`);
   demote when idle (battery).
3. **Battery doctrine** — `medConfig.sndAutoCloseTime = 1`; never
   `adm.setCaptureDev(-1)/setPlaybackDev(-1)` while idle; zero idle wake
   locks; no polling loops (AlarmManager + event-driven only); disable
   STUN uses when ICE is off.
4. **Google Phone rules** — no dual alerts when `isSystemDialerManaged`;
   outgoing calls never `setRinging()`; `placeCallUnmodified()` for emergency
   numbers before any I/O; Voxa branding on the PhoneAccount and
   `statusHints`.
5. **Security** — encrypt stored secrets (`CryptoHelper`); BalanceRepository
   posts only to matched hosts / user-configured https URL; Room migrations
   explicit (never destructive); call log cap 500.
6. **Guarded service start** — never `startForegroundService()` unconditionally
   from `VoxaApplication.onCreate()` (Android 12–16 FGS-start exception).

---

## 10. Quick mental map for common tasks

| Task | Where to look |
|---|---|
| Change UI setting → persisted | `AccountRepository` key + `SipViewModel` flow/setter + screen collects it |
| Change call behavior | `SipEngine` (native API), `SipCallDelegate` (state/media), `SipService` observers |
| New notification | `SipServiceNotification.kt` |
| New screen | file under `ui/screens/`, register in `AppNavHost` (`MainActivity.kt`) |
| New Room table/migration | `data/local/` + bump `AppDatabase` version + explicit `Migration` + exported schema |
| Telecom / Google Phone | `TelecomHelper`, `SipConnectionService`, `IncomingCallFallbackPolicy` |
| Pure logic → testable | extract `object` in `service/`, add JVM test under `app/src/test/` |
| Release APK | `./gradlew :app:assembleRelease` (keystore via env or `keystore.properties`) or `copySignedApk` |
| Update checks | `util/UpdateChecker.kt` → GitHub Releases API for this repo |
