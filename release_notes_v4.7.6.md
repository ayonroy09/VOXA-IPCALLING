# Voxa 4.7.6 — Two-Way Voice & Google Phone Stability Recovery

**Version:** `4.7.6` (`versionCode 476`)

## Critical Fixes (Regressions Since 4.6.1 Across 4.7.0–4.7.5)
- **Fixed Android 14+ Foreground Service Bitmask Bug (`ForegroundServiceTypes.kt`, `SipService.kt`):**
  - Replaced invalid `ServiceInfo` constants (`TYPE_PHONE_CALL` was `16`=`CONNECTED_DEVICE` instead of `4`; `TYPE_DATA_SYNC` was `4096` instead of `1`), which failed manifest validation (`0x40000085`) on API 34+, killing `SipService` mid-call or leaving it on `TYPE_SPECIAL_USE` without `TYPE_MICROPHONE` (causing OS-silenced capture on outgoing/incoming Google Phone calls).
  - Promoted `SipService` synchronously via `SipService.ensureActiveCallForegroundNow()` before `makeCall()`, `answerCall()`, `forceAudioDevicesForCall()`, and `onCallMediaStateLocked()`, and added clean fallback to `TYPE_PHONE_CALL` (`4`) without dropping the service.
  - Prevented `BootReceiver` / `SipKeepAliveReceiver` background `startService()` wakes from triggering illegal eager `startForeground()` throws, seeded NAT/audio/power preferences prior to initial account registration, and paused retry re-adds during live calls.
- **Restored Non-Destructive Mic Health & Google Phone Audio Routing (`MicHealthPolicy.kt`, `SipCallDelegate.kt`, `SipAudioRouter.kt`):**
  - Restored `isMicAlive()` so live capture + outgoing audio during quiet listening pauses never triggers destructive `setCaptureDev(-1)`, alternate-mic switches, or dual-`AudioRecord` `LiveCapturePort` activation.
  - Preserved Telecom / Google Phone ownership of `communicationDevice` (never calling `clearCommunicationDevice()` on system-dialer calls) and gated 4-second `ensureMicPathRebuilt()` on `SYSTEM_DIALER` calls strictly to audio-mode drift.
  - Added single-shot `disconnectCleanedUp` guard so `onCallTsxState` never double-cleans after `onCallState`.
- **Stabilized Telecom Dialing & Native PJSIP Thread Lifecycle (`SipConnectionService.kt`, `SipEngine.kt`):**
  - Ordered `beginPendingDial()` ahead of `prepareForCallAudio()`, removed redundant `SipService.start()` and repeated `addAccount()` churn inside `onCreateOutgoingConnection()`, and normalized destination comparison (`normalizeDialMatchKey()`).
  - Synchronized `PjsipThread` start/stop (`threadLock`), bumped `engineGeneration` in `addAccountOnPjsipThread()` self-heal, blocked NAT/push/network transport teardown during active connections or pending dials, and moved `LiveCapturePort.stop()` join outside `pjsipLock`.

## Verification
- `.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:lintDebug --offline --no-daemon` (**85/85 unit tests passing across 10 suites**, 0 failures, 0 lint errors).
