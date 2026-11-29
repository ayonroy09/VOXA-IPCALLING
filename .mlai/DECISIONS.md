# Decisions

## D1 — PJSIP stays at 2.5 until the native library is rebuilt (2026-11-29)

Voxa does not use a Maven PJSIP dependency: it ships `app/libs/pjsua2-classes.jar` plus a
prebuilt `app/src/main/jniLibs/arm64-v8a/libpjsua2.so`. Moving to 2.18 is therefore a native
build project, not a version bump:

- pjproject must be cross-compiled with the Android NDK for arm64-v8a (and any other ABI we
  ship), then `pjsua2` regenerated with SWIG for Kotlin/Java.
- The Kotlin API wrappers change between releases; `SipAccountDelegate`, `SipCallDelegate`,
  `SipAudioController`, `SipEngine` and `CallEncryptionHelper` all touch pjsua2 types directly
  and would need a migration pass.
- The 2.5-specific hazards documented in AGENTS.md (never `getMedTransportInfo()`, serialize
  every call under `pjsipLock`, `tlsConfig.caListFile` instead of `setCaListPath`) were found
  empirically on this build; they must be re-tested on any new .so.
- Nothing in this sandbox can run an Android native toolchain build plus an on-device call test,
  so an upgrade here would be unverifiable.

Payoff when it does happen: pjsua2 2.7+ has `AudioMediaPort`, which would replace the
WAV-playlist in-app capture fallback (`InAppCaptureBridge`) with live PCM. Today that fallback
can only replay buffered chunks.

## D2 — One microphone source per call

`CaptureSourcePolicy.mayTransmitDeviceCapture()` is the single decision point. Two live feeds
(device capture plus the in-app playlist) made the far end hear a doubled voice, and
`AudDevManager.setEcOptions(0, 0)` must never be called because tail 0 takes pjmedia's device-EC
branch and switches Android's echo canceller off.
