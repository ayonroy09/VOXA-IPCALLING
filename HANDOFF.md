# Voxa v4.8.0 — Agent Handoff Summary

**Last Verified Build:** `:app:testDebugUnitTest` (93/93 tests, 0 failures), `:app:assembleDebug`, `:app:lintDebug` (exit 0)
**Package / Version:** `com.voxa.sip` — `versionCode 480`, `versionName "4.8.0"`

---

## Session: Incoming Background Mic `SecurityException`, Ringing Watchdog Hijack & Async-Null Telecom Registration → 4.8.0 (2026-12-22)

Diagnosed from the user's live `v4.7.9` incoming Google Phone trace (`09:05:45.817`–`09:24:19.538`):

- **Root Cause 1 — Android 14/15 `SecurityException` denying `type=132` (`PHONE_CALL | MICROPHONE`) on background incoming calls (`CallMicGateActivity.kt`, `SipService.kt`, `SipConnectionService.kt`, `SipServiceNotification.kt`, `ForegroundServiceTypes.kt`, `AndroidManifest.xml`, `themes.xml`):**
  - `SipService` had been running as `specialUse (1073741824)` for 18 min when the incoming SIP call arrived. Every attempt to call `startForeground(..., 132)` threw `SecurityException` (`must be in the eligible state/exemptions to access the foreground only permission`) **11 times** (`09:23:58.005`–`09:24:02.008`), keeping `SipService` stuck at `type=4` (`PHONE_CALL`). Without `TYPE_MICROPHONE (128)`, Android 15 AudioFlinger zeroed **all 4** `AudioRecord` sources (`VOICE_COMMUNICATION`, `MIC`, `VOICE_RECOGNITION`, `CAMCORDER` all read `peak=0`), while `remote=33` confirmed the caller spoke normally.
  - Added invisible 1×1 px, zero-dim, non-touchable, auto-finishing `CallMicGateActivity` (`Theme.Voxa.InvisibleGate`, `showWhenLocked="true"`, `noHistory="true"`). Launched only when `type=132` is denied on an answered/connecting/confirmed call (max 2 attempts per call, direct launch first + `300 ms` silent one-shot `fullScreenIntent` fallback on `call_mic_activation_v1`), granting `PROCESS_STATE_TOP` briefly (~20–50 ms) so `4 -> 132` succeeds and immediately reopens PJSIP capture.
  - Kept background/Google Phone ringing on `TYPE_PHONE_CALL (4)` only (`shouldUsePhoneCallOnlyWhileRinging()`) and throttled repeated `SecurityException` logs to 1 per `2 s`.
- **Root Cause 2 — `audioWatchdog` hijacking `MODE_RINGTONE` before answer (`SipCallDelegate.kt`):**
  - Watchdog started on `EARLY (180 Ringing)`, flipped `MODE_RINGTONE (1)` → `MODE_IN_COMMUNICATION (3)` 5 times, and triggered `MIC RECLAIM #1` before the user tapped Answer. Now starts only on `CONFIRMED` and ignores non-`CONFIRMED` states.
- **Root Cause 3 — Async-null Telecom double-registration (`PhoneAccountRegistrationPolicy.kt`, `TelecomHelper.kt`):**
  - `v4.7.9` fixed the double-wrapped label (`'Voxa (Ayon Roy)'`) but still registered twice `57 ms` apart (`09:05:45.857` & `09:05:45.914`) because `getPhoneAccount()` returned `null` before Telecom finished persisting the first call. Added a `5 s` lag window (`shouldSkipRegistration()`).

---

## Session: Live `v4.7.8` Audio-Probe Inversion, Double-Label Telecom Fix & Direct-Call Lock-Screen Hardening → 4.7.9 (2026-12-20)

Diagnosed from the user's live `v4.7.8` `SipLogger` trace (`18:40:08.145`–`18:41:33.442`) plus report of Direct Mode calls disconnecting on screen lock:

- **Inverted PJSUA2 Signal-Level Probe & Scale Calibration (`SipEngine.kt`, `SipCallDelegate.kt`, `MicHealthPolicy.kt`):**
  - PJSUA2's `AudioMedia.getRxLevel()` wraps `pjsua_conf_get_signal_level(id, &tx_level, NULL)` (bridge → port) and `getTxLevel()` wraps `pjsua_conf_get_signal_level(id, NULL, &rx_level)` (port → bridge) on a `0..100` percentage scale (`level * 100 / 255`).
  - `SipEngine.probeCallAudioLevels()` had all three inverted (`captureMedia.rxLevel`, `audio.txLevel`, `audio.rxLevel`), so `capture` and `outgoing` both measured the **remote caller's voice** (`23/23, 32/32, 19/19, 21/21, 29/29, 1/1, 23/23` identically even after `captureMedia.stopTransmit(aud)` detached the mic!). Quiet remote pauses falsely triggered `MIC WATCHDOG` rebuilds and `LiveCapturePort` hijacks.
  - Fixed `probeCallAudioLevels()` (`captureLevel = captureMedia.txLevel`, `outgoingLevel = audio.rxLevel`, `remoteLevel = audio.txLevel`) and debug media-dump labels in `SipCallDelegate.kt`.
  - Recalibrated `MicHealthPolicy` to PJSUA2's real `0..100%` scale (`DEAD_FLOOR_MAX = 7L`, `SPEECH_PROVEN_MIN = 16L`, `CAPTURE_ALIVE_MIN = 25L`) and added `POST_REPAIR_SETTLE_MS = 2_200L` (`isInRepairSettleWindow()`) so `MIC HEALTH` no longer samples `105 ms` after `MIC REBUILD`.
- **`LiveCapturePort` Source Order, Noise-Floor Rotation & Hangup `PJ_EINVAL` Fix (`CaptureSourcePolicy.kt`, `LiveCapturePort.kt`, `SipEngine.kt`):**
  - Put `VOICE_COMMUNICATION` first in `CaptureSourcePolicy.SOURCES` (matching `v4.6.1`) before `MIC`, `VOICE_RECOGNITION`, and `CAMCORDER`.
  - Raised `LivePcm.isZeroAmplitudeChunk()` dead-HAL noise-floor threshold to `SILENCE_PEAK_THRESHOLD = 300` (previously `-1..1`, so `peak=246` suppressed rotation forever), raised speech-detected log threshold to `SPEECH_PEAK_LOG_THRESHOLD = 900`, and reset `livePeakLogged` on source switches.
  - Tracked `liveCaptureTargetCallId` and re-verified active call media before `port.stopTransmit(...)` in `stopInAppCaptureFallback()` to eliminate `[PJSIP] pjsua_conf_disconnect ... PJ_EINVAL (70004)` on hangup teardown.
- **Double-Wrapped PhoneAccount Label & Startup Double-Registration (`PhoneAccountRegistrationPolicy.kt`, `TelecomHelper.kt`):**
  - Fixed `TelecomHelper.registerPhoneAccount(..., activeAccount)` passing an already-resolved `"Voxa (Ayon Roy)"` into the 5-arg overload that called `phoneAccountLabel()` twice (`"Voxa (Voxa (Ayon Roy))"`). Routed through private `registerPhoneAccountResolved(...)` and made `phoneAccountLabel()` idempotent against already-wrapped labels.
  - Cached `lastRegisteredKey` in memory (still requiring `existing != null`) so Telecom's async persistence lag between `VoxaApplication` and `SipService` at `+44 ms` stops issuing redundant `registerPhoneAccount()` broadcasts, and logged exact mismatch fields when a real update occurs.
- **Direct-Call Screen-Lock Hardening & BT Consistency (`SipWakeLockManager.kt`, `SipService.kt`, `SipServiceNotification.kt`, `SipViewModel.kt`, `SipAudioRouter.kt`):**
  - Verified zero lifecycle `hangup()` calls across `MainActivity`, `CallScreen`, `IncomingCallScreen`, and `SipService`. Added active-call `WifiLock` (`WIFI_MODE_FULL_LOW_LATENCY` on API 29+, `WIFI_MODE_FULL_HIGH_PERF` below API 29, released on disconnect), called `SipService.prepareForCallAudio()` before Direct Mode `SipEngine.makeCall()`, wrapped `showCallNotificationStatic()` `nm.notify()` in `try/catch` + `SipLogger.log`, logged `SipService.onTimeout()` to `SipLogger`, and aligned `SipAudioRouter.reclaimVoipCapture()` with `isBluetoothCommunicationActive()`.
- **Verification boundary:** No Direct Mode screen-lock `SipLogger` trace or physical Android handset was available in this session; if Direct Mode still drops on screen lock on the user's phone, a live log from that call is needed to pinpoint OEM killer / RTP timeout / OS behavior.

---

## Session: Google Dialer "Ask Every Time" Reset & Deep TX Audio Parity → 4.7.8 (2026-12-18)

Resolved two root-cause failures compared directly against `v4.6.1` (`9a012de`):

- **Google Dialer "Ask Every Time" Switching Back to Default SIM (`PhoneAccountRegistrationPolicy.kt`, `TelecomHelper.kt`, `VoxaApplication.kt`, `SipService.kt`, `SipViewModel.kt`, `CallIntegrationSettingsScreen.kt`):**
  - Previously `VoxaApplication`, `SipService` (including background Doze/keepalive restarts), `SipViewModel`, and `CallIntegrationSettingsScreen` unconditionally called `TelecomManager.registerPhoneAccount(...)` or `unregisterPhoneAccount(...)` — and passed inconsistent labels/addresses (`CallIntegrationSettingsScreen` passed `null` overwriting the SIP URI with `voxa@voxa.sip`, `SipViewModel` formatted blank names differently, and `DISABLED` mode sent blind unregisters on every start).
  - Re-registering/mutating `CAPABILITY_CALL_PROVIDER` accounts in the background triggers Android Telecom `PHONE_ACCOUNT_REGISTERED` / `PHONE_ACCOUNTS_CHANGED` broadcasts, causing Google Dialer / OEM SIM managers to reset *"Make calls with: Ask every time"* back to the physical default SIM.
  - Added `PhoneAccountRegistrationPolicy.isRegistrationUnchanged()` + `resolveAccountIdentity()`, made `TelecomHelper.registerPhoneAccount()` strictly idempotent against live `TelecomManager.getPhoneAccount(handle)` (no-op when unchanged; unregisters only if handle actually exists), fixed `SipViewModel.setSyncSystemCallLog` to read `repo.callIntegrationMode.first()` instead of stale `SharingStarted.Eagerly` default `DISABLED`, and added `TelecomHelper.ensureInitialized(context)` for cold-start `SipConnectionService` calls.
- **Unbroken FGS Promotion-to-Capture Reopen & Unproven Dead-HAL Noise Floor Recovery (`SipService.kt`, `SipCallDelegate.kt`, `SipConnectionService.kt`, `MicHealthPolicy.kt`, `SipAudioRouter.kt`, `LiveCapturePort.kt`):**
  - Replaced all 4 direct `updateForegroundType(activeType)` calls in `SipService.observeCallState()` and `prepareCallAudioPath()` with `promoteCallAudioForegroundNow(reopenCallAudioIfPromoted = true)`, removed synchronous pre-return FGS mic downgrade inside `SipConnectionService.onCreateOutgoingConnection()`, and added a `+350 ms` post-`CONFIRMED` promotion check so any async `4 -> 132` (`PHONE_CALL | MICROPHONE`) upgrade immediately reopens PJSIP capture instead of leaving an OS-silenced `AudioRecord`.
  - Updated `MicHealthPolicy.isMicAlive()` / `decide()` to require `capture >= SPEECH_PROVEN_MIN (40)` before `micProvenAlive` is earned (fixing `16..35` dead-HAL floors such as `capture=26, outgoing=26` reported in live `dd8e856` logs while still protecting quiet listening pauses once speech is proven).
  - Switched BT blocking check from passive `isBluetoothConnected()` (triggered by paired smartwatches/BLE devices) to `isBluetoothCommunicationActive()` + `confirmedAudioRoute == BLUETOOTH`, waited `150 ms` between `reclaimVoipCapture()`'s async `setCommunicationDevice()` and `repairCallAudio()`, and sped `LiveCapturePort` zero-frame source rotation (`15` frames = `300 ms` windows) with first-speech logging.
- **Tests (`MicHealthPolicyTest.kt`, `IncomingCallFallbackPolicyTest.kt`):** Added unit tests covering unproven `capture=26` dead-HAL recovery vs proven listening pause preservation, plus `PhoneAccountRegistrationPolicy` idempotency (`89/89` passing across 10 suites).

---

## Session: Live-Log Dead-Mic & Telecom Promotion Recovery → 4.7.7 (2026-12-15)

Diagnosed and fixed the second-stage one-way TX silence regression observed in live `v4.7.6` Google Phone logs (`08:20:26`–`08:20:42`) after hours of background operation:

- **Noise-Floor Blip & Early Watchdog Lock Fix (`MicHealthPolicy.kt`, `SipCallDelegate.kt`):**
  - `isMicAlive()` previously treated any `captureLevel > 0 && outgoingLevel > 0` as live, so a single `capture=7, outgoing=7` resampler/DC blip after 3 zero samples reset `micSilentSamples = 0` and permanently set `micProvenAlive = true`, killing all recovery before the remote party hung up at 15 s.
  - Added `DEAD_FLOOR_MAX = 15L` (sub-15 readings do not reset silence or prove mic alive) and `SPEECH_PROVEN_MIN = 40L` (`shouldProveMicAlive()` prevents ambient blips from prematurely disabling recovery while `16..39` still avoids tearing down quiet listening calls). Tightened `SILENT_SAMPLES_BEFORE_REPAIR` from `4` to `3`, polled every `1.4s` (`watchdogTicks % 2`) until proven alive, sped `MIC PROBE` (`2.0s`) and `ensureMicPathRebuilt()` (`3.5s`), and reset `micSilentSamples = 0` after rebuild so `ACTION_IN_APP_CAPTURE` escalates promptly on single-input phones (`captureInputCount == 1`).
- **System-Dialer Earpiece Recovery & Telecom-First Promotion Ordering (`MicHealthPolicy.kt`, `SipAudioRouter.kt`, `SipCallDelegate.kt`, `SipConnectionService.kt`, `SipService.kt`):**
  - Restored `v4.6.1`-style `MODE_NORMAL -> 150ms -> MODE_IN_COMMUNICATION + communicationDevice` rebuild/pick in `SipCallDelegate` and `SipAudioRouter` **only** when `micDead && !onSpeakerOrBluetooth`, leaving healthy or Bluetooth/speaker Google Phone routes untouched.
  - Moved `conn.markConfirmedWithHold()` (`setActive()`) **before** `SipService.ensureActiveCallForegroundNow()` and `forceAudioDevicesForCall()` on `CONFIRMED` so Android 14+ sees an active Telecom call before mic FGS promotion and `AudioRecord` startup.
  - Re-checked `SipService.ensureActiveCallForegroundNow(reopenCallAudioIfPromoted = true)` on `SipConnection.onCallAudioStateChanged()`, reopening `SipEngine` capture immediately whenever FGS transitions from non-mic (`4`) to `TYPE_PHONE_CALL | TYPE_MICROPHONE` (`132`), and mirrored `SipService`/`SipAudioRouter` FGS and routing transitions to `SipLogger`.
- **Multi-Source Fallback Capture (`LiveCapturePort.kt`):**
  - Wired `LiveCapturePort` to `CaptureSourcePolicy` (`MIC`, `VOICE_COMMUNICATION`, `VOICE_RECOGNITION`, `CAMCORDER`) with `LivePcm.isZeroAmplitudeChunk()` zero-amplitude monitoring (~500 ms windows) instead of hardcoding a single `VOICE_COMMUNICATION` recorder.
- **Tests (`MicHealthPolicyTest.kt`, `VoxaPhase2Test.kt`):** Added unit tests covering `08:20` dead-mic `capture=7` blips, ambient quiet preservation, dead-mic Telecom reroute gating, and `LivePcm.isZeroAmplitudeChunk()` (**87/87 passing across 10 suites**).

---

## Session: Forensic Regression Recovery (4.6.1 → 4.7.5) → 4.7.6 (2026-12-13)

Identified and resolved the root causes behind all post-4.6.1 regressions (`v4.7.0`–`v4.7.5`) affecting outgoing/incoming TX audio, Google Dialer (`SYSTEM_DIALER`) calls, and mid-call/dial drops:

- **Root Cause 1 — Invalid Foreground Service Bitmasks (`ForegroundServiceTypes.kt`, `SipService.kt`):**
  - `ForegroundServiceTypes` defined `TYPE_PHONE_CALL = 16` (`CONNECTED_DEVICE`) and `TYPE_DATA_SYNC = 4096`, whereas `android.content.pm.ServiceInfo` requires `FOREGROUND_SERVICE_TYPE_PHONE_CALL = 4` and `FOREGROUND_SERVICE_TYPE_DATA_SYNC = 1` (manifest declares `0x40000085` = `SPECIAL_USE | MICROPHONE | PHONE_CALL | DATA_SYNC`).
  - Once `v4.7.0` removed the 2-arg `startForeground` fallback on API 34+, every call promotion to `144` (`16 | 128`) or fallback to `16` threw `IllegalArgumentException` — triggering `stopSelf()` mid-dial or stranding `SipService` on `TYPE_SPECIAL_USE` without `TYPE_MICROPHONE` (Android OS silenced capture to faint noise floor).
  - Fixed constants (`TYPE_DATA_SYNC = 1`, `TYPE_PHONE_CALL = 4`, `TYPE_MICROPHONE = 128`, `TYPE_SPECIAL_USE = 1073741824`), added `activeCallFallbackType()`, added synchronous `SipService.ensureActiveCallForegroundNow()` called before `makeCall`/`answerCall`/`forceAudioDevicesForCall`/`onCallMediaStateLocked`, deferred eager `startForeground()` on background `startService()` boot/keepalive wakes (`SipKeepAliveReceiver.startKeepAliveFromBackground`), seeded initial NAT/audio/power settings prior to `registerAccountsFromDataStore()`, and skipped retry account re-adds while a call is active.
- **Root Cause 2 — Destructive Mic-Health Watchdog on Quiet Audio & Google Phone (`MicHealthPolicy.kt`, `SipCallDelegate.kt`, `SipAudioRouter.kt`):**
  - `v4.7.5` required `captureLevel >= 60` while ignoring `outgoingLevel > 0` and tore down `communicationDevice` even on `SYSTEM_DIALER` calls. Quiet listening pauses (`capture=1..59`) triggered `clearCommunicationDevice()`, `setCaptureDev(-1)`, alternate input switching, and dual-`AudioRecord` `LiveCapturePort` contention.
  - Restored `isMicAlive` so live signal (`captureLevel >= 60 || (!inAppCaptureActive && captureLevel > 0 && outgoingLevel > 0)`) keeps healthy calls undisturbed, disabled `clearCommunicationDevice()`/`shouldPickCommunicationDevice()` for `isSystemDialerManaged` calls, gated 4s `ensureMicPathRebuilt()` on `SYSTEM_DIALER` to mode drift, restored 2.1s sampling cadence, and added atomic `disconnectCleanedUp` guard so `onCallTsxState` never double-cleans after `onCallState`.
- **Root Cause 3 — Telecom Dial & Engine Thread Races (`SipConnectionService.kt`, `SipEngine.kt`):**
  - Marked `beginPendingDial()` before `SipService.prepareForCallAudio()`, avoided redundant `SipService.start()` and triple `addAccount()` calls inside `onCreateOutgoingConnection()`, normalized formatting in duplicate-call destination comparison (`normalizeDialMatchKey()`), guarded `updatePowerAndPushSettings()`/`updateGlobalNatSettings()`/`reconnectOnNetworkChangeOnThread()` against active connections or pending dials, incremented `engineGeneration` in `addAccountOnPjsipThread` self-heal, synchronized `ensurePjsipThread()`/`stopPjsipThread()` with `threadLock`, and moved `LiveCapturePort.stop()` join outside `pjsipLock`.
- **Tests (`ForegroundServiceTypesTest.kt`, `MicHealthPolicyTest.kt`):** Updated assertions for real `ServiceInfo` bitmasks (with explicit guards against `16` and `4096`) and non-disruptive mic/Telecom policies (**85/85 passing across 10 suites**).

---

## Session: Google Phone One-Way Audio & Call-Drop Hotfix → 4.7.1 (2026-12-07)

Resolved two-way voice loss in Google Phone (`SYSTEM_DIALER`) and mid-call/registration drops introduced in `4.7.0`:

- **Google Phone Microphone FGS & Telecom Audio Route Preservation:**
  - `SipService.observeCallState` (`CallState.INCOMING`/`EARLY`) no longer downgrades the foreground service to `TYPE_PHONE_CALL` only — preserves `ForegroundServiceTypes.activeCallType()` (`phoneCall | microphone` on API 34+) from incoming/ringing through `CONFIRMED` so background answers in Google Phone never open `AudioRecord` to OS silence.
  - `SipConnection.onAnswer()` and `SipConnection.onUnhold()` invoke `SipService.prepareForCallAudio(appContext)` inside the Telecom exemption window, and `onCallAudioStateChanged()` triggers `SipEngine.reconnectAudioPathForCall()` when Bluetooth routing transitions occur mid-call.
  - Restored upfront `CAPABILITY_MUTE | CAPABILITY_HOLD | CAPABILITY_SUPPORT_HOLD` in `SipConnectionService` and switched `SipCallDelegate` `CONFIRMED` updates to `conn.markConfirmedWithHold()`.
  - `SipAudioRouter.reclaimVoipCapture()` preserves Telecom's active `communicationDevice` when `isSystemDialerManaged == true`, falls back cleanly from `TYPE_BLE_HEADSET` to `TYPE_BLUETOOTH_SCO`/earpiece in `routeAudioToBluetooth()`, and `SipCallDelegate` stops fighting `MODE_IN_CALL` or running blind 4s teardown rebuilds on system-dialer calls.
- **Restored Platform AEC/NS Defaults (`AccountRepository`, `SipEngine`, `SipViewModel`, `SettingsScreen`):**
  - Switched `AccountRepository` software filter keys to `software_ec_enabled` / `software_ns_enabled` defaulting `false` (and `SipEngine`/`SipViewModel` defaults `false`), stopping `v4.7.0`'s automatic `adm.setEcOptions(128, 200)` override on top of Android HAL AEC so TX speech isn't suppressed or misclassified by `MicHealthPolicy`.
- **Active-Call & Network Stability (`NetworkReconnectPolicy`, `SipEngine`, `SipService`):**
  - `SipEngine.handleIpChange()` now runs `REREGISTER_ACCOUNTS_ONLY` (`acc.setRegistration(true)`) whenever `callMap.isNotEmpty()`, preventing `ep.handleIpChange(restartListener = true)` and `forceAudioDevicesForCall()` from dropping live SIP/RTP dialogs or breaking background audio.
  - `SipService` `NetworkCallback` uses `NetworkReconnectPolicy.decideOnAvailable()` so an errored secondary account on an unchanged network neither triggers active-call `handleIpChange()` nor wipes healthy registrations/transports; normalized `updateGlobalNatSettings()` empty strings so cold-start collection never re-adds accounts unnecessarily; skipped non-forced Doze heartbeat registration refresh while a call is active; and reset `lastForegroundType` / `hasSeenInitialNetworkCallback` in `onDestroy()`.
- **Tests (`NetworkReconnectPolicyTest.kt`):** Added 6 new JVM unit tests (**69/69 passing across 10 suites**).

---

## Session: Routine Audit, Engine/Telecom/Crypto Fixes & Soft Dial Polish → 4.7.0 (2026-12-06)

Comprehensive audit across SIP/audio engine, Telecom/push/service lifecycle, data/security/utilities, and Soft Dial UI:

- **SIP & Audio Engine (`SipEngine.kt`, `EchoControl.kt`, `SipCallDelegate.kt`, `SipAudioController.kt`):**
  - Unified PJSIP account teardown into `removeAccountOnPjsipThread()` under `pjsipLock` across add/re-add/remove/reconnect (eliminated self-deletion race).
  - Honored global EC/NS preferences (`EchoControl.resolveAudioProcessing`) alongside per-account flags (without ever calling `setEcOptions(0, 0)`), and capped SDP codec priorities cleanly in uint8 `0..255` (`EchoControl.resolveCodecPriority`).
  - Fixed native vector cleanup (`codecs.delete()`, `devs.delete()`, `codecGetParam().delete()` in `finally`), aborted `repairCallAudio()` if call gone, serialized `probeDtmf()` under `pjsipLock`, added `engineGeneration` guard to prevent `init()`/`destroy()` races, and updated `handleIpChange()` to PJSIP 2.18 `IpChangeParam` (with fallback).
  - Deferred WAV creation until `CONFIRMED` (`pendingRecordingPath`), routed call recording to tap `liveCapturePort` when in-app capture is active, moved `_callSession` recording flags strictly under `pjsipLock`, and synced Telecom hold state (`setOnHold()`/`setActive()`).
  - Fixed `SipCallDelegate` double-incremented `micSilentSamples`, aligned 2.5s `MIC PROBE` check with `CAPTURE_ALIVE_MIN` (`>= 60`), and shared `cleanupOnDisconnectLocked()` across disconnect paths.
- **Service, Telecom & Push (`SipService.kt`, `SipConnectionService.kt`, `TelecomHelper.kt`, `SipAudioRouter.kt`, `SipPushManager.kt`, `VoxaPushReceiver.kt`, `SipRingtonePlayer.kt`, `SipServiceNotification.kt`, `VoxaCallRedirectionService.kt`, `CallChooserActivity.kt`, `AndroidManifest.xml`, `file_paths.xml`):**
  - Added `<files-path name="internal_recordings" path="VoxaRecordings/" />` in `file_paths.xml` and `<queries>` entries in `AndroidManifest.xml` for UnifiedPush discovery, `ACTION_DIAL`, and `smsto:` on API 30+.
  - Added `TYPE_BLE_HEADSET` routing (API 31+) in `SipAudioRouter` and `SipViewModel`; guarded Telecom `VoxaCallRedirectionService` and `SipConnectionService` hold/failure/cold-start edges (`onCreateOutgoingConnectionFailed`, account map wait, clear `isSystemDialerManaged` on failure).
  - Fixed `SipServiceNotification` DND gating for confirmed calls and unique pending-intent requestCodes; fixed `SipService` removed-account retry suppression, duplicate system-dialer missed call suppression, `onTimeout()`, Doze heartbeat stop when 0 accounts enabled, and initial `onAvailable` churn.
  - Added `ringtoneSessionId` race guard, system `interruptionFilter` DND check, and `destroy()` in `SipRingtonePlayer`.
- **Data, Crypto & Utils (`AccountRepository.kt`, `BalanceRepository.kt`, `CallLogRepository.kt`, `CallLogDao.kt`, `ContactsRepository.kt`, `CryptoHelper.kt`, `DeviceUtil.kt`, `SipLogger.kt`):**
  - Made DataStore mutations atomic, deduplicated decrypted secrets post-decryption, cleared ringtone/DND/vibrate/photo settings in `resetSettings()`, and added batched `CallLogRepository.insertAll(entries)` retaining the 500-entry cap.
  - Fixed `DeviceUtil` `"nox"` false-matching Samsung `"knox"` (`matchesEmulatorMarkers`); made `SipLogger` thread-safe (`DateTimeFormatter` + `_logs.update`); synchronized KeyStore creation and validated KDF/salt/IV/tag bounds in `CryptoHelper`; hardened `BalanceRepository` (`lowercase()` before prefix removal, `URL.host`, no redirects); separated exact vs 6-digit suffix phone lookups and removed init `runBlocking` in `ContactsRepository`.
- **ViewModel, Theme & Soft Dial UI (`SipViewModel.kt`, `MainActivity.kt`, `VoxaTheme.kt`, `CallScreen.kt`, `CallControls.kt`, `DialpadScreen.kt`, `DialpadKeypad.kt`, `DialpadStyleScreen.kt`, `ContactsScreen.kt`, `RecordingsScreen.kt`, `LineCard.kt`, `IncomingCallScreen.kt`, `ThemeSettingsScreen.kt`, `FeaturesScreen.kt`, `AboutScreen.kt`, `PrivacyPolicyScreen.kt`, etc.):**
  - Added **Hold / Resume** control (`CallControls` + amber Hold indicator), preserved elapsed call timer across rotation using `startedAtMs`, added tabular numerals (`tnum`), fixed `ObsidianColors.onPrimary`, removed `key(themeMode, clampedFont)` navigation state destruction, upgraded `ThemeSettingsScreen` miniature preview to reflect Soft Dial cards & dock, wired real `SipEngine.probeDtmf('1')`, implemented `resetSettings(context)`, resolved `NonObservableLocale` in `RecordingsScreen`, aligned `DialpadStyleScreen` & `ContactsScreen` adaptive layouts, and removed legacy hardcoded Material/Tailwind colors and stale `4.4`/`4.6.1` strings.
- **Tests (`RoutineAuditTest.kt`, `PureJvmEdgeCasesTest.kt`):** Added 9 new JVM unit tests covering `EchoControl`, `DeviceUtil.matchesEmulatorMarkers`, `BalanceRepository`, `SipLogger`, `UpdateChecker`, `CallRedirectionPolicy`, `AppDatabase` migrations, and `CallEncryptionHelper` (**63/63 total passing across 9 suites**).

---

## Session: single incoming alert + echo cancellation → 4.4.1 (2026-11-30)

Reported after 4.4.0: "double call is back", a full-screen call notification *plus* a status-bar
popup for one call, and louder echo for the far end.

- `service/IncomingAlertPolicy.kt` (new, pure): `decide(isForeground, isSystemDialerManaged, isDnd)`
  returns `NONE` / `IN_APP_ONLY` / `NOTIFICATION`, and `wantsFullScreenIntent(screenInteractive,
  keyguardLocked)` is true only for a dark or locked screen. `SipServiceNotification.showCallNotificationStatic`
  now cancels and returns for anything but `NOTIFICATION`, so the in-app incoming screen is the only
  alert while Voxa is visible (it used to post the notification on top of it), and a ringing notification
  no longer asks for full-screen **and** heads-up at once.
- `SipEngine.applyEchoCancellationLocked()`: enables PJSIP's WebRTC echo canceller on the live sound
  device via `AudDevManager.setEcOptions(128, 200)` — called after `forceAudioDevicesForCall()` reopens
  the device and again from `reconnectAudioPathForCall()`. Respects `currentEcEnabled`/`currentNsEnabled`.
  medConfig still has `ecOptions = 0` / `ecTailLen = 0` on purpose: a bad tail there fails device open
  and kills the audio path, while the runtime call only throws (caught, logged, call continues).
  `service/EchoControl.kt` holds the tail/flags without pjsua2 types so JVM tests can assert them.
- `SipAudioController`: `DEFAULT_RX_VOLUME` 6f → 3f (2.0x → 1.0x) and `MIC_GAIN_REAL` 1.2 → 1.0.
  Those two gains were adding ~7.6 dB to the echo loop and clipping the RX path.
- Tests: 6 new cases in `service/IncomingCallFallbackPolicyTest.kt` (48 total). The alert-policy and
  gain cases fail on the 4.4.0 code.

Not verifiable here: on-device echo level and whether the Pixel's AEC via PJSIP is clean; no phone in
this sandbox. If a device ever reports `echo canceller unavailable` in the log, the call continues
without EC exactly as in 4.4.0.

---

## Session: "Signal" redesign → 4.4.0 (2026-11-30)

4.3.1 was folded into 4.4.0 and never shipped on its own: the release carries both the
design rebuild and the crash fix below.

- New token layer `ui/theme/VoxaTokens.kt` (`VoxaSpace`, `VoxaRadius`, `VoxaElevation`,
  `VoxaMotion`, `VoxaSignal`). Palette moved from Google blue to one jade accent on warm ink
  neutrals; `VoxaBlue` remains an alias of the accent. Status greens live in `VoxaSignal` as
  light/dark pairs (`emerald`/`emeraldDark`, `teal`/`tealDark`); `VoxaEmerald`, `VoxaTeal`
  and `ForestGreen` are composable getters that pick the value for the current surface, so a
  status label keeps ≥ 4.5:1 contrast in light, dark and both glass themes.
- `VoxaTypography.kt`: display sizes up (52/40 sp) with tighter tracking; `VoxaShapes` now
  maps to the radius tokens.
- `FloatingPillNavBar.kt`: full-width labelled dock (Recents / Keypad / Contacts) plus a
  detached menu key; jade capsule indicator slides with the pager.
- `DialpadKeypad.kt`: rounded style is now a wide squircle tile with a large tabular numeral
  and a spaced letter row; `DialpadScreen.kt`: the call action is a labelled jade bar.
- Screens still hold some literal colours (e.g. `FeaturesScreen`, `CallStatus`) — migrate them
  to `MaterialTheme.colorScheme` / `VoxaSignal` as they are touched.

---

## Session: Startup / random crashes (2026-11-30)

Reported after the 4.3.0 update as random crashes and the app closing by itself.

- **The 2 -> 3 Room migration never created the `contacts` table.** Room validates every
  entity after a migration, so an install upgrading from database version 2 threw
  `IllegalStateException` on the first database access (contacts sync at launch) and died.
  `AppDatabase.contactsMigrationStatements()` now creates the table, and rebuilds it if a
  half-built copy exists. `MigrationDdl` holds the DDL for every entity table so a future
  entity cannot ship without one; `VoxaPhase2Test` checks it against the exported schema.
- **Installs already stamped at database version 3 never re-ran that migration**, so they kept
  crashing even with the DDL fix. The database is now version 4 (`DATABASE_VERSION`) with
  `MIGRATION_3_4` running the same idempotent repair, and `AppDatabase.MIGRATIONS` is
  registered as one array; a test asserts a migration exists for every step 1..4.
- **Type converter was not total.** `Converters.toStringList` returned null (Room then threw
  "Expected NON-NULL") and threw `JsonSyntaxException` on legacy rows that stored a raw
  number; it now always returns a list and keeps such a value as the single number.
- **Native use-after-free on PJSIP 2.18.** `adm.enumDev2().get(i).name` read a non-owning
  view into a vector that GC could free first (SIGSEGV). The vectors are now held and
  `delete()`d explicitly (`SipEngine.probeCallAudioLevels`, `repairCallAudio`).
- **Repository reads/writes no longer kill the process**: `CallLogRepository`,
  `ContactsRepository` and `savedAccounts` catch database/parse failures (log + empty list)
  instead of throwing inside an eagerly collected ViewModel flow, and the DataStore has a
  `ReplaceFileCorruptionHandler` so a corrupt preferences file cannot crash-loop the app.

---

## Session: Far-end echo / double voice (2026-11-29)

- **Only one microphone source per call.** `bridgeInAppCaptureLocked()` now detaches the device
  capture (`captureMedia.stopTransmit(aud)`) before bridging the fallback playlist, and both
  re-bridge paths (`rebridgeLocked`, `SipCallDelegate.onCallMediaState`) consult
  `CaptureSourcePolicy.mayTransmitDeviceCapture()`. Two live feeds were the "double voice".
- **No fallback from stale state.** `SipCallDelegate` no longer starts the in-app fallback at
  CONFIRMED from the persisted `deviceCaptureKnownBroken` verdict; only the repair ladder starts
  it, after a probe reads real silence on that call. A probe that shows a live device capture
  calls `SipEngine.stopInAppCaptureFallback()` + `clearDeviceCaptureBrokenFlag()`.
- **Platform AEC left alone.** The two surviving `adm.setEcOptions(0, 0)` calls are gone; as this
  file already recorded, tail 0 takes pjmedia's device-EC branch and switches Android's echo
  canceller off.
- **Managed outgoing calls.** `SipService.startServiceForeground(assumeActiveCall = true)` from
  `prepareCallAudioPath()`: calls placed from Google Phone are handed over before a call session
  exists, so the service used to come up with an idle (no-microphone) type and PJSIP's
  `AudioRecord` stayed silent for the whole call.
- **Still open:** no Android device/emulator here, so far-end echo and the managed outgoing path
  still need one real call each. Look for `IN-APP CAPTURE: ... device capture detached`,
  `MIC HEALTH: device capture is live` and `MIC PROBE` lines.

---

## Session: Push Auto-Bind, Live Feature Status & Warning Cleanup (2026-11-25)

1. **One-tap UnifiedPush auto-registration** — `SipPushManager.registerUnifiedPush()` / `hasUnifiedPushDistributor()`: at `SipService.onCreate()` the app now detects any installed UnifiedPush distributor (ntfy, NextPush, Sunup, …) and requests an endpoint; `VoxaPushReceiver` stores it as the `pn-prid` token. Previously push wakes only worked after the user hand-typed raw tokens; now it binds with zero configuration (silent no-op when no distributor is installed).
2. **Push settings de-cluttered** — the raw `pn-provider` / `pn-param` / `pn-prid` text-field form in `SettingsScreen` is gone from the main flow. New plain-English dialog: green "set up automatically" card when a distributor is present, a single "Use instant call alerts" switch, and the raw provider fields tucked behind an "Advanced" expander with its own save button.
3. **Live status indicators on Features screen** — Google Phone and encryption cards now show real state ("Active — Voxa answers in your phone app" from `callIntegrationMode`, "Protected — encrypted calls on" from any TLS+SRTP account) with a colored dot; computed from actual VM flows, not static copy.
4. **Last compiler warning fixed** — `SipCallDelegate.kt` redundant `ci.media.size.toInt()` removed (the final item from the `SipEngine.kt` warnings cleanup backlog).
5. **Battery architecture re-audited (no drain found)** — verified: burst wake locks released in `finally`, event-driven watchdog (no polling), Doze-aware `setAndAllowWhileIdle` heartbeats with battery-profile-aware cadence, network callback unregistered, infinite animations confined to the on-screen call surface, audio device released on teardown, duplicate Google Phone alerts already suppressed.

---

## Session: Google Phone Microphone Silence (2026-11-25, v4.0.1)

**Symptom:** calls placed from Google Phone connected and the far end was audible, but they could not hear the caller. Calls from inside Voxa were fine.

**Root cause (two compounding defects, both now fixed):**
1. The only microphone health check in the app sampled `playbackDevMedia.getTxLevel()` — the *playback* port, i.e. how loud we hear the far end. It could never notice a dead mic, so the app logged "outgoing audio path is live" while the far end heard nothing. The real TX signal is the call media's own `txLevel`, and the mic signal is `captureDevMedia.rxLevel`.
2. Nothing re-opened the capture path after CONFIRMED for calls owned by Google Phone. OEM builds (Samsung OneUI, MIUI, ColorOS) move the device to the cellular "SIM CALL" audio mode when a Telecom connection goes ACTIVE; the telephony HAL then owns the mic and PJSIP reads digital silence. The in-app path hides this because it re-routes audio itself (`routeAudioToDefault()`); the Google Phone path deliberately skips that, and the old watchdog only wrote `AudioManager.mode`, which does not move the input back.

**Fix:**
- `MicHealthPolicy.kt` (new, unit-tested): repair ladder — reclaim → alternate capture device → give up, with mute/settling guards.
- `SipEngine.probeCallAudioLevels()` + `repairCallAudio()`: real bridge levels (capture/outgoing/remote) and a fresh `setCaptureDev(-1)` (or an alternate input) followed by `rebridgeLocked()`.
- `SipCallDelegate`: the in-call watchdog now reclaims the VoIP capture path and runs the repair ladder from measured levels instead of guessing; `reclaimAndReopen()` performs the MODE_NORMAL → IN_COMMUNICATION teardown that makes OEM audio policies drop their cellular routing.
- `SipAudioRouter.reclaimVoipCapture(forceReroute)`: re-asserts mode, focus and the communication device without changing Google Phone's chosen output route.
- `SipService.prepareForCallAudio()`: the mic-typed foreground service is promoted from the ConnectionService callback, before SIP media opens.
- Removed `forceEcForCallAudio()`: `setEcOptions(0, 0)` disables the *platform* echo canceller (pjmedia device-EC branch), it does not "adjust a tail".

**Not verified:** no Android device or emulator is available in this workspace, so the on-device behaviour must be confirmed with one call from Google Phone. The in-app log now carries `MIC PROBE` / `MIC REPAIR` lines that show exactly what the bridge measured.

---

## Session: P0 One-Way-Audio Fix & Native Incoming Calls (2026-11-25)

1. **P0 fix — silent TX on Google Phone calls** — `ForegroundServiceTypes.kt` (new): FGS type resolver. All service promotions in `SipService.kt` (ringing, CONFIRMED, in-call update, `startServiceForeground`) now advertise `phoneCall | microphone` while a call is active instead of `phoneCall` alone — on Android 14+ `phoneCall` does not grant background mic capture, so Android zeroed the RTP TX stream when the user answered from Google Phone. Idle demotes to `specialUse` (API 34+) / `dataSync`. Matrix covered by `ForegroundServiceTypesTest`.
2. **CONFIRMED TX health probe** — `SipEngine.withCallMediaAtConfimed()` (runs under `pjsipLock`, no `getMedTransportInfo()`) + a one-shot `TX-PROBE` log 2.5s after CONFIRMED in `SipCallDelegate`: logs `callTx=0 — capture bridge is silent` at the earliest sign of a recurring one-way-audio path.
3. **Incoming-call fail-safe** — `IncomingCallFallbackPolicy.kt` (new, unit-tested): `reportIncomingCall` returns success and pre-checks the Calling Account; `SipIncomingCallHandler` posts Voxa's own full-screen incoming notification when Telecom can't take the call; `onCreateIncomingConnectionFailed` falls back in-app instead of dropping the call (hangs up only when no UI can render it).
4. **Zero duplicate UI in Google Phone** — `CallOverlay` in `MainActivity` short-circuits to an "Active call in your Phone app" pill (`ActiveInPhoneAppPill` in `StatusIndicators.kt`) when `isSystemDialerManaged` — Google Phone owns ringing, answering and in-call controls exclusively.
5. **Plain-English setup** — `CallIntegrationSettingsScreen` now opens with a live Ready / Action-needed badge and a "How this works" card explaining that the phone's usual Phone app rings, with no jargon.

---

## Completed Milestones (Phases 1–3)

1. **Rebrand, Cleanup & Build Modernization**
   - Migrated package from legacy VOXA to `com.voxa.sip`, removed Start.io ads, SupportKori banners, and third-party Telegram cards.
   - Upgraded build to AGP `9.1.1`, Kotlin `2.3.10`, KSP `2.3.6`, `compileSdk 36`, added `gradlew.bat` and `gradle.properties` (`-Xmx3072m`).
   - Designed new adaptive vector launcher icon (`ic_launcher_foreground.xml` / `ic_launcher_background.xml`) and matching pure-white monochrome notification/Telecom icon (`ic_notif_call.xml`).

2. **Encryption, Local Vault & Hardened Balance**
   - `CryptoHelper.kt`: AndroidKeyStore AES-256-GCM at-rest encryption + PBKDF2-HMAC-SHA256 / AES-256-GCM `.voxabackup` export/import in `AccountsScreen.kt`.
   - `TlsCaHelper.kt` + `SipTransportManager.kt` + `SipEngine.kt`: TLS 1.2 (`setCaListFile`) + SDES-SRTP (`srtpUse` / `srtpSecureSignaling`) + fail-closed mandatory SRTP enforcement + `CallEncryptionHelper.inspectCallDump()` (no `getMedTransportInfo()`).
   - Clickable `CallEncryptionBadge` + `CallEncryptionDetailsSheet` on `CallScreen` and `IncomingCallScreen`; AmarIP / WebVoice / Custom Encrypted quick presets + encryption toggles in `AccountsScreen`.
   - `BalanceRepository.kt`: Strict AmarIP/WebVoice domain matching + custom HTTPS-only `balanceApiUrl` + currency symbol + 5-minute fetch cooldown.
   - `AppDatabase.kt` + `CallLogRepository.kt`: Explicit Room migrations (`MIGRATION_1_2`, `MIGRATION_2_3`) + 500-entry call log cap.

3. **Groundwire-Style Google Phone / Telecom Integration**
   - `CallIntegrationMode`: `SYSTEM_DIALER` (`CAPABILITY_CALL_PROVIDER`), `CALL_REDIRECTION` (`VoxaCallRedirectionService` + emergency-number bypass + `CallChooserActivity`), `SELF_MANAGED`, and `DISABLED`, with `CallIntegrationSettingsScreen`.
   - Fixed dual-call bug where outgoing Google Phone calls triggered a phantom Voxa incoming notification/ringtone (suppresses Voxa notification, ringtone, proximity lock, and audio override when `isSystemDialerManaged == true`; keeps outgoing `EARLY` in `setDialing()`).
   - Fixed Google Phone showing SIM partner/carrier name instead of **Voxa** by setting SIP `address`/`subscriptionAddress` on `PhoneAccount` and `StatusHints("Voxa • <Account>", voxaIcon, null)` on every `SipConnection`.

4. **RFC 8599 Push, Battery Optimization & Crash Fixes**
   - `SipPushManager.kt` + `VoxaPushReceiver.kt` + `SipKeepAliveReceiver.kt`: RFC 8599 Contact URI push parameters (`pn-provider`, `pn-param`, `pn-prid`), UnifiedPush + `ACTION_PUSH_WAKE` receiver, Android 14+ `canUseFullScreenIntent()` check, and Doze-aware `AlarmManager.setAndAllowWhileIdle` heartbeats.
   - Fixed severe battery drain: `medConfig.sndAutoCloseTime = 1`, removed idle startup audio device open, disabled STUN when ICE is off, lowered native log level, replaced 10s reconnect loop with exponential backoff (`15s → 300s`), released burst wake locks immediately in `finally`, deduplicated DataStore flows with `savedAccounts` + `distinctUntilChanged()`.
   - Fixed crashes: serialized `pjsipLock` in `SipCallDelegate`/`SipAudioController`/`SipEngine`, removed background `startForegroundService()` from `VoxaApplication.onCreate()`, guarded `SipService.onStartCommand()` when `RECORD_AUDIO` is missing.

5. **Material 3 Expressive UI/UX Revamp & Plain-English Copy**
   - Added `FeaturesScreen.kt` ("Voxa 3.0 Features" guide) accessible from bottom menu & Settings.
   - Simplified jargon ("NAT Traversal / TURN" → "Call Connection Helper") and added explicit "no incoming call will ever be declined" guarantee + plain-English explanations in parentheses for all three `BatteryProfile` tiers.
   - Fixed portrait dialpad overlap (clean vertical `Column` instead of overlapping `Box`), centered `FloatingPillNavBar`, updated `VoxaTopBar`, `SearchSection`, `CallLogSection`, `SettingsScreen`, `ContactsScreen`, and `VoxaTheme` surfaceContainer tokens.

---

## Potential Next Tasks / Polish Backlog for Next Agent
- **Device Testing & Logcat Verification:** Verify live battery drain (`adb shell dumpsys batterystats com.voxa.sip`) and confirm Google Phone label + notification icon on the user's physical Android phone.
- **Remaining UI Polish:** Audit `ContactsScreen`, `AccountsScreen`, `RecordingsScreen`, `AudioCodecScreen`, and `CallIntegrationSettingsScreen` on small/tall screens for any minor padding or M3 Expressive consistency improvements.
- **Compiler Warnings Cleanup:** Clean up minor Kotlin warnings in `AccountRepository.kt` (lines 412–420 redundant Elvis) and `SipEngine.kt` (redundant `.toInt()` / `.toLong()` conversions on SWIG types).
- **Release Signing & Verification:** Run `:app:assembleRelease` once a release keystore is configured to verify R8/ProGuard rules against PJSIP 2.18, Room, Gson, and Compose.
- **UpdateChecker Repo URL:** Update `app/src/main/java/com/voxa/sip/util/UpdateChecker.kt` once the user creates their GitHub repository.
