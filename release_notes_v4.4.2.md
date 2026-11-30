# Voxa 4.4.2 — live capture port: no more growing delay or dead mic

## The problem you reported
- The far end heard your voice seconds late — and the delay kept growing: 5 s, then 10 s, then 15 s.
- After a minute or two into a call, the far end stopped hearing you entirely.

## The cause
When Voxa falls back to its own capture (because the device capture path stays dead — the Pixel 6 diagnosis), the old bridge recorded your voice into WAV chunks and played them into the call through an `AudioMediaPlayer` **playlist**. Two fatal properties:

1. **The playlist is a queue.** Every recorded chunk was appended and played *after* everything already queued, so the lag grew by a few seconds every minute — exactly the 5 → 10 → 15 s pattern.
2. **The chunk-writer thread could die silently** (file I/O error, storage pressure). Once it did, nothing new was ever queued: total silence at the far end after a minute or two.

## The fix
New `service/LiveCapturePort.kt`, built on the PJSIP 2.18 `AudioMediaPort` API (real-time pull-based media port):

- Voxa's own `AudioRecord` (VOICE_COMMUNICATION source, so the platform echo canceller still applies) fills a **500 ms ring buffer** — a hard ceiling, not a queue.
- PJSIP pulls each 20 ms frame directly from the ring on the media thread. **No queue ahead of the call exists, so the delay cannot grow.**
- An under-run emits **silence, never stale audio** — the latency can never drift upward.
- **No file I/O in the capture path** — nothing left to die mid-call.
- Device capture is still detached before the port transmits, so the one-microphone-source-per-call rule (D2) holds and the doubled-voice bug cannot return.

## Checks
- `./gradlew :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease` — all green, both APKs `versionCode 442 / 4.4.2`.
- Not verified on a live call (no phone in this environment) — please place one call and confirm the far end hears you in real time with no drift.
