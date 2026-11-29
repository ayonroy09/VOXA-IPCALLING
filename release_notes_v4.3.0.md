# Voxa 4.3.0

## Upgraded: the SIP/media engine (PJSIP 2.5 → 2.18)

Voxa's core engine was rebuilt from current pjproject sources for arm64-v8a and integrated with
a code migration across every class that touches it.

**Real TLS for the first time.** The old 2.5 binary shipped with *no* TLS backend — no OpenSSL,
no mbedTLS symbols at all — so accounts configured for TLS transport could not actually complete
a TLS handshake. The new engine statically links **OpenSSL 3.3.2**; TLS accounts now negotiate
for real (verify afterwards: `nm` shows no exported SSL symbols because OpenSSL is linked
statically, but the string table confirms `OpenSSL 3.3.2`).

**The Opus codec now exists.** Voxa's UI has offered Opus since earlier versions, but the 2.5
binary was built without it, so the setting did nothing. libopus 1.5.2 is now compiled in and
Opus is offered first in the SDP (priority 260), giving wideband audio on any provider that
supports it.

**Modern WebRTC acoustic echo canceller** is compiled into the engine. It stays off by default —
Voxa relies on Android's platform AEC (see 4.2.2) — but it is available for future use.

## Migrated

- SWIG bindings regenerated for 2.18 (319 classes); enum-style constants (`pjmedia_srtp_use`,
  `pjsip_status_code`) changed shape, and `codecEnum`/`enumDev` became `codecEnum2`/`enumDev2`.
- Files touched: `SipEngine.kt`, `SipCallDelegate.kt`, `SipAccountDelegate.kt`,
  `CallEncryptionHelper.kt`, `CallHangupResolver.kt`.
- `libc++_shared.so` is now bundled (the new engine needs it).

## Unchanged by design

- All 4.2.2 audio behaviour (single microphone source per call, platform echo cancellation).
- The 2.5 invariants documented in AGENTS.md: never `getMedTransportInfo()`, all pjsua2 calls
  serialized under `SipEngine.pjsipLock`, TLS CA bundle via `caListFile`.

## Notes

- Unit tests: `:app:testDebugUnitTest`, 38 passing (unchanged suite; pure logic does not touch
  the native engine).
- Needs a device test before trusting it in the field: one TLS registration, one Opus call,
  one echo check on speaker. The 38 unit tests do not exercise the native library.
