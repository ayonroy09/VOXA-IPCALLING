# AGENTS.md — Voxa Android SIP Softphone (v4.7.1)

## Project Snapshot
- **App:** Voxa (`com.voxa.sip`), `versionCode 471`, `versionName "4.7.1"`
- **Stack:** Kotlin `2.3.10`, KSP `2.3.6`, AGP `9.1.1`, Gradle `9.9.1`, `compileSdk 36`, `targetSdk 35`, `minSdk 26`, Jetpack Compose (Material 3 Expressive, "Soft Dial" design tokens in `ui/theme/VoxaTokens.kt`), Room v4 (explicit migrations), DataStore Preferences, PJSIP `2.18.0` (`app/libs/pjsua2-classes.jar` + `app/src/main/jniLibs/arm64-v8a/{libpjsua2.so,libc++_shared.so}`; static OpenSSL 3.3.2, libopus, WebRTC AEC built in).
- **Deep Architecture Reference:** Read `HANDOFF.md` for current status and `APP_UNDERSTANDING.md` for architectural and historical PJSIP/device debugging context when touching low-level audio or SIP internals.

## Build, Test & Verification (Windows Host)
Always use these exact paths on this machine (JDK 17 + Android SDK 36):
```powershell
$env:JAVA_HOME = "C:\Users\Roy\.android-build\jdk\jdk-17.0.21.1+2"
$env:ANDROID_HOME = "C:\Users\Roy\.android-build\sdk"
$env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug --no-daemon
```
- **Heap:** `gradle.properties` sets `org.gradle.jvmargs=-Xmx3072m -XX:MaxMetaspaceSize=1024m`. Do not lower it (512 MiB causes GC thrash during `:app:mergeExtDexDebug`).
- **Definition of Done:** Never mark code edits complete until `:app:testDebugUnitTest` (currently 69/69 passing across 10 suites), `:app:assembleDebug`, AND `:app:lintDebug` exit `0`. Signed release builds run via `.github/workflows/release.yml` (`workflow_dispatch`) or local `keystore.properties`.

## Non-Negotiable Technical Invariants

### 1. PJSIP 2.18 Native Safety (SIGABRT Prevention)
- **NEVER call `call.getMedTransportInfo()`** anywhere — it triggered a fatal native `SIGABRT` (`pj_sockaddr_get_addr` assertion) on PJSIP 2.5; keep avoiding it on 2.18.
- **Serialize all native pjsua2 calls under `SipEngine.pjsipLock`** (both app API calls on `PjsipThread` and callbacks in `SipAccountDelegate` / `SipCallDelegate` / `SipAudioController`). Unserialized access causes `pj_mutex_unlock` `SIGABRT`.
- **TLS CA Bundle:** Use `tlsConfig.caListFile` (`setCaListFile`) with `TlsCaHelper.ensureSystemCaBundle(context)`. NEVER call `setCaListPath` (not supported on Android PEM bundles here).
- **SRTP Config:** Configure via `mediaConfig.srtpUse` and `mediaConfig.srtpSecureSignaling`. Parse live TLS+SRTP state from `call.dump(true, " ")` under `pjsipLock` via `CallEncryptionHelper.inspectCallDump(...)`.
- **Mandatory SRTP:** Fail closed in `SipCallDelegate.onCallMediaStateLocked` when `CallEncryptionHelper.isMandatoryEncryptionViolated(...)` is true.
- **Hangup Propagation:** Remove from `callMap` on disconnect and keep the 3-second teardown watchdog in `SipEngine.hangupCallOnThread()`.

### 2. Ultra-Low Battery Consumption
- **Audio HAL Auto-Close:** Keep `medConfig.sndAutoCloseTime = 1` in `SipEngine.kt`, and NEVER call `adm.setCaptureDev(-1)` / `adm.setPlaybackDev(-1)` during idle startup (keeps Android AudioRecord/DSP awake 24/7).
- **Zero Idle Wake Locks:** `SipWakeLockManager` must NEVER hold a wake lock while idle. Burst locks (`<= 10s`) must be explicitly released in `finally` (`releaseBurstWakeLock()`).
- **No Polling Loops:** Keep `SipPushManager` Doze-aware `AlarmManager.setAndAllowWhileIdle` heartbeats and event-driven call session watchdog. Never re-introduce 10s/30s `while(true)` polling loops.
- **Backoff & STUN:** Keep exponential registration retry backoff (`scheduleExponentialRetry` in `SipService.kt`). Disable `sipStunUse` / `mediaStunUse` when `account.enableIce == false`.
- **Flow Deduplication:** Observe `repo.savedAccounts` (not status-combined `repo.accounts`) in `SipService` and `SipViewModel` balance auto-fetch, and keep `.distinctUntilChanged()` on DataStore flows.

### 3. Google Phone / Android Telecom Integration
- **No Dual Call Alerts:** When `session.isSystemDialerManaged == true`, NEVER post Voxa's `CallStyle` notification (`SipServiceNotification.kt`), NEVER play Voxa's own ringtone (`SipService.kt`), and skip Voxa's `audioRouter.routeAudioToDefault()` / proximity wake lock so Google Phone owns the UI and audio route.
- **Outgoing State Rule:** NEVER call `Connection.setRinging()` on outgoing calls (including SIP `180/183 EARLY`). Outgoing calls stay in `setDialing()` until `CONFIRMED` -> `setActive()`.
- **Voxa Branding in Google Phone:** Always set `.setAddress(sipUri)`, `.setSubscriptionAddress(sipUri)`, and `ic_notif_call` on `PhoneAccount` (`TelecomHelper.kt`), and set `connection.statusHints` with `"Voxa • <Account>"` in `SipConnectionService.kt` so Google Phone never falls back to a SIM carrier name.
- **Emergency Bypass:** `VoxaCallRedirectionService` / `CallRedirectionPolicy` must ALWAYS call `placeCallUnmodified()` for emergency numbers before any I/O.
- **FGS Compliance (Android 12–16):** Never call `startForegroundService()` unconditionally from `VoxaApplication.onCreate()`. Guard `SipService.onStartCommand()` if `RECORD_AUDIO` was missing and `repo`/`audioRouter` were not initialized.

### 4. Security, Storage & UX Rules
- **Credential Vault:** Encrypt stored SIP/TURN/push secrets via `CryptoHelper.encryptForStorage()` (AndroidKeyStore AES-256-GCM) and portable backups via `CryptoHelper.encryptBackupPayload()` (PBKDF2-HMAC-SHA256 + AES-256-GCM).
- **Zero-Leak Balance API:** `BalanceRepository` must ONLY post credentials to strictly matched AmarIP/WebVoice hosts or a user-configured `https://` `balanceApiUrl`.
- **Room Database:** Never use `fallbackToDestructiveMigration()`. Keep explicit `Migration` objects in `AppDatabase.kt`, register them through `AppDatabase.MIGRATIONS`, and bump `DATABASE_VERSION` whenever the schema changes — a phone already stamped with a broken version only gets repaired by a newer version's migration. Every entity's `CREATE TABLE` DDL belongs in `MigrationDdl` (a test compares it to the exported schema). Preserve the 500-entry call log cap in `CallLogRepository`.
- **Plain-English UX:** Keep user-facing settings free of raw VoIP jargon (`ICE`, `STUN`, `TURN`, `NAT traversal`) unless paired with a simple plain-English explanation in parentheses underneath. Keep `ic_notif_call.xml` a pure-white (`#FFFFFFFF`) monochrome silhouette.

## Key File Map
- **SIP Engine & Audio:** `app/src/main/java/com/voxa/sip/service/{SipEngine,SipTransportManager,SipAccountDelegate,SipCallDelegate,SipAudioController,EchoControl,NetworkReconnectPolicy,LiveCapturePort,CallEncryptionHelper}.kt`
- **Service, Power & Push:** `app/src/main/java/com/voxa/sip/service/{SipService,SipServiceNotification,SipWakeLockManager,SipPushManager,SipKeepAliveReceiver,VoxaPushReceiver}.kt`
- **Google Phone / Telecom:** `app/src/main/java/com/voxa/sip/service/{TelecomHelper,SipConnectionService,VoxaCallRedirectionService,CallChooserActivity}.kt`
- **Data & Security:** `app/src/main/java/com/voxa/sip/data/model/SipModels.kt`, `data/local/{AppDatabase,Converters,Entities}.kt`, `data/repository/{AccountRepository,BalanceRepository,CallLogRepository,ContactsRepository}.kt`, `util/{CryptoHelper,TlsCaHelper}.kt`
- **UI (Compose M3 Soft Dial):** `app/src/main/java/com/voxa/sip/MainActivity.kt`, `ui/SipViewModel.kt`, `ui/theme/{VoxaTheme,VoxaTokens,VoxaTypography}.kt`, `ui/components/{AppBars,FloatingPillNavBar,AppMenuBottomSheet,StatusIndicators}.kt`, `ui/screens/{DialpadScreen,AccountsScreen,SettingsScreen,CallScreen,IncomingCallScreen,CallIntegrationSettingsScreen,FeaturesScreen,ContactsScreen}.kt`, `ui/screens/{home,dialpad,call}/*`
- **Tests:** `app/src/test/java/com/voxa/sip/{VoxaPhase2Test,RoutineAuditTest,PureJvmEdgeCasesTest,service/*Test,ui/screens/UtilsAndDialUriTest}.kt`
