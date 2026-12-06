# Decisions

## D1 — PJSIP upgraded from 2.5 to 2.18.0 (Superseded v4.3.0 / v4.4.2; historical context below)

Voxa ships `app/libs/pjsua2-classes.jar` plus prebuilt arm64 native libraries (`app/src/main/jniLibs/arm64-v8a/{libpjsua2.so,libc++_shared.so}`). In v4.3.0 PJSIP was rebuilt and upgraded to **2.18.0** (with OpenSSL 3.3.2, libopus, and WebRTC AEC), and in v4.4.2 `LiveCapturePort` replaced the WAV-playlist fallback using `AudioMediaPort`. The original safety invariants remain strictly enforced on 2.18.0 (never `call.getMedTransportInfo()`, serialize every call under `pjsipLock`, `tlsConfig.caListFile` instead of `setCaListPath`).

_Original 2026-11-29 note preserved for reference:_
- pjproject must be cross-compiled with the Android NDK for arm64-v8a (and any other ABI we
  ship), then `pjsua2` regenerated with SWIG for Kotlin/Java.
- The Kotlin API wrappers change between releases; `SipAccountDelegate`, `SipCallDelegate`,
  `SipAudioController`, `SipEngine` and `CallEncryptionHelper` all touch pjsua2 types directly
  and would need a migration pass.
- The 2.5-specific hazards documented in AGENTS.md (never `getMedTransportInfo()`, serialize
  every call under `pjsipLock`, `tlsConfig.caListFile` instead of `setCaListPath`) were found
  empirically on this build; they must be re-tested on any new .so.

## D2 — One microphone source per call

`CaptureSourcePolicy.mayTransmitDeviceCapture()` is the single decision point. Two live feeds
(device capture plus the in-app capture bridge) made the far end hear a doubled voice, and
`AudDevManager.setEcOptions(0, 0)` must never be called because tail 0 takes pjmedia's device-EC
branch and switches Android's echo canceller off.

## D3 — Soft Dial Token Contrast Pairs & Single-Authority Recording State (2026-12-06)

- Status hues must resolve against the surface (`VoxaEmerald`, `VoxaTeal`, `VoxaAmber`, `VoxaCoral`, `ObsidianColors.onPrimary`) via `VoxaTheme.kt` / `VoxaTokens.kt` rather than literal Material/Tailwind hex constants.
- `SipEngine` owns the live `_callSession.isRecording` and `isRecordingPending` state under `pjsipLock` (`startPendingRecordingIfNeededLocked()` defers WAV file creation until `CONFIRMED` and taps `liveCapturePort` when in-app capture is active), so UI controls never drift out of sync with the conference bridge.
