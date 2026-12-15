# Voxa 4.7.7 — Google Phone Dead-Mic Recovery & Capture Source Fallback

**Version:** `4.7.7` (`versionCode 477`)

## Fixes Since 4.7.6
- **Stopped False "Mic Is Back" Locks on Dead-Mic Noise Blips (`MicHealthPolicy.kt`, `SipCallDelegate.kt`):**
  - Real-device testing on `v4.7.6` showed calls with `capture=0, outgoing=0` emitting an occasional `capture=7, outgoing=7` blip that wiped the silence counter (`micSilentSamples = 0`) and set `micProvenAlive = true`, cancelling recovery for the rest of the call.
  - Added `DEAD_FLOOR_MAX = 15L` so sub-15 blips never clear silence counters or abort repair, and `SPEECH_PROVEN_MIN = 40L` (`shouldProveMicAlive()`) so ambient floor readings keep health monitoring active without disturbing healthy quiet conversations (`>= 16`).
  - Lowered `SILENT_SAMPLES_BEFORE_REPAIR` to `3`, sampled every `1.4s` until speech is proven live, moved `MIC PROBE` (`2.0s`) and `ensureMicPathRebuilt()` (`3.5s`) earlier, and cleared `micSilentSamples` after rebuild so single-input phones escalate promptly to `ACTION_IN_APP_CAPTURE`.
- **Restored Earpiece HAL Recovery & Telecom-First Mic Promotion (`MicHealthPolicy.kt`, `SipAudioRouter.kt`, `SipCallDelegate.kt`, `SipConnectionService.kt`, `SipService.kt`):**
  - Restored `v4.6.1`-style `MODE_NORMAL -> 150ms -> MODE_IN_COMMUNICATION + communicationDevice` recovery for Google Phone (`SYSTEM_DIALER`) calls strictly when `micDead && !onSpeakerOrBluetooth` (protecting active Bluetooth/speaker and healthy calls).
  - Updated `SipCallDelegate` (`CONFIRMED`) to call `conn.markConfirmedWithHold()` (`setActive()`) **before** promoting `TYPE_PHONE_CALL | TYPE_MICROPHONE` (`132`) and restarting PJSIP's sound device.
  - Triggered `SipService.ensureActiveCallForegroundNow(reopenCallAudioIfPromoted = true)` from `SipConnection.onCallAudioStateChanged()` so a delayed `4 -> 132` foreground upgrade immediately reopens call audio, and mirrored FGS & `SipAudioRouter` events to `SipLogger`.
- **Multi-Source Fallback Capture (`LiveCapturePort.kt`):**
  - Connected `LiveCapturePort` to `CaptureSourcePolicy` (`MIC` → `VOICE_COMMUNICATION` → `VOICE_RECOGNITION` → `CAMCORDER`) with `LivePcm.isZeroAmplitudeChunk()` digital-silence detection (~500 ms probe windows).

## Verification
- `.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:lintDebug --offline --no-daemon` (**87/87 unit tests passing across 10 suites**, 0 failures, 0 lint errors).
