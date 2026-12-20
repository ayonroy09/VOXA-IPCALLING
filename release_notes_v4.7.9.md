# Voxa v4.7.9

## Fixes from Live `v4.7.8` Call Logs
- **Fixed inverted PJSUA2 call-audio probes (`SipEngine.kt`, `SipCallDelegate.kt`):**
  - PJSUA2's `AudioMedia.getRxLevel()` and `getTxLevel()` measure from the conference bridge's perspective (`getRxLevel()` = bridge → port, `getTxLevel()` = port → bridge) on a `0..100%` scale.
  - Previously, `captureLevel` (`captureMedia.rxLevel`) and `outgoingLevel` (`audio.txLevel`) both measured the **remote caller's voice**, which is why live `v4.7.8` logs printed identical values (`23/23`, `32/32`, `19/19`, `21/21`, `29/29`, `1/1`, `23/23`) even after detaching the microphone — and falsely triggered mic rebuilds and fallback hijacks whenever the remote caller stayed quiet.
  - Corrected to `captureLevel = captureMedia.txLevel` (mic → bridge), `outgoingLevel = audio.rxLevel` (bridge → remote RTP), and `remoteLevel = audio.txLevel` (remote RTP → bridge), and updated debug media-dump labels to match.
- **Recalibrated mic-health thresholds & post-rebuild settling (`MicHealthPolicy.kt`, `SipCallDelegate.kt`):**
  - Updated thresholds to match PJSUA2's real `0..100%` scale (`DEAD_FLOOR_MAX = 7`, `SPEECH_PROVEN_MIN = 16`, `CAPTURE_ALIVE_MIN = 25`).
  - Added a `2.2 s` post-repair settle window (`POST_REPAIR_SETTLE_MS`) so the watchdog no longer counts silence `105 ms` after `MIC REBUILD`, and included `remote=` in `MIC HEALTH` logs.
- **Improved `LiveCapturePort` fallback rotation & hangup teardown (`CaptureSourcePolicy.kt`, `LiveCapturePort.kt`, `SipEngine.kt`):**
  - Placed `VOICE_COMMUNICATION` first (matching `v4.6.1`) before `MIC`, `VOICE_RECOGNITION`, and `CAMCORDER`.
  - Raised the dead-HAL noise-floor threshold from `-1..1` to `300` (`~0.9%` full scale) so low-level static like `peak=246` no longer blocks source rotation, and raised speech logging to `peak >= 900` (resetting per source).
  - Guarded `stopInAppCaptureFallback()` on active target call media to stop `[PJSIP] pjsua_conf_disconnect ... PJ_EINVAL (70004)` on hangup.
- **Fixed double-wrapped Telecom label & startup double-registration (`PhoneAccountRegistrationPolicy.kt`, `TelecomHelper.kt`):**
  - Resolved the `v4.7.8` `"Voxa (Voxa (Ayon Roy))"` regression by passing already-resolved labels through `registerPhoneAccountResolved(...)` and hardening `phoneAccountLabel()` against duplicate wrapping.
  - Cached the last registered signature in memory (while still checking `existing != null`) so Telecom's async persistence lag between `VoxaApplication` and `SipService` no longer triggers a second registration `44 ms` later, and logged mismatch reasons when re-registering.
- **Aligned Bluetooth active-route check (`SipAudioRouter.kt`):**
  - Updated `reclaimVoipCapture()` to use `isBluetoothCommunicationActive()` so passive paired devices (e.g., watches) no longer block earpiece dead-mic recovery.

## Direct Mode Screen-Lock Hardening
- Verified zero lifecycle `hangup()` calls on `onPause`/`onStop`/`onDestroy` in `MainActivity`, `CallScreen`, `IncomingCallScreen`, and `SipService`.
- Added an active-call `WifiLock` (`WIFI_MODE_FULL_LOW_LATENCY` on API 29+, `WIFI_MODE_FULL_HIGH_PERF` below API 29, released immediately on disconnect) in `SipWakeLockManager.kt`.
- Promoted `phoneCall | microphone` foreground service *before* `SipEngine.makeCall()` in Direct Mode (`SipViewModel.kt`).
- Guarded `showCallNotificationStatic()` `nm.notify()` with `try/catch` + `SipLogger.log` so an OEM `CallStyle` exception during `MainActivity.onPause()` cannot crash the process and drop the call, and logged `SipService.onTimeout()` events to `SipLogger`.

## Verification Note
- Unit tests, debug APK build, and Android lint run offline on the JVM/Windows toolchain (`v4.7.9`, `versionCode 479`); signed release APK built and published via GitHub Actions. No physical Android handset was connected during development — if a Direct Mode call still disconnects on screen lock on your device, please send the `SipLogger` trace from that call.
