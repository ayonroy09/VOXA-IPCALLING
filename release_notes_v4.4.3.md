# Voxa 4.4.3

**The in-app capture fallback was transmitting silence. It now transmits your voice, and its teardown can no longer crash the call.**

## What was wrong

4.4.2 replaced the growing-delay WAV playlist with a PJSIP `AudioMediaPort`, but the port filled the
wrong buffer, so the fallback microphone never actually sent audio:

- pjsua2's `get_frame` (`pjsip/src/pjsua2/media.cpp`) gives `onFrameRequested` a `MediaFrame` whose
  `buf` is **empty**, puts the byte count PJSIP wants in `frame.size`, and afterwards copies
  `min(frame.buf.size, frame.size)` bytes into the bridge.
- 4.4.2 sized its output from `frame.buf.size` — always 0 — so every 20 ms frame carried zero bytes.
  Whenever the fallback was active, the far end heard nothing at all.
- The frame type was also set from `pjmedia_type.PJMEDIA_TYPE_AUDIO`, an unrelated enum that happens
  to share the value 1 with `pjmedia_frame_type.PJMEDIA_FRAME_TYPE_AUDIO`.

## What changed

- `service/LiveCapturePort.kt`
  - `onFrameRequested` now builds exactly `frame.size` bytes from the 500 ms ring buffer (silence only
    on a genuine under-run) and sets `PJMEDIA_FRAME_TYPE_AUDIO`.
  - Frame geometry and the ring buffer moved into `LivePcm` / `PcmRingBuffer` so the audio path can be
    unit-tested on a plain JVM (the port itself extends a native pjsua2 class).
  - `start()` now fails cleanly if `AudioRecord` is not initialized or does not enter the recording
    state, and `stop()` stops the recorder before joining the reader thread so a blocked `read()`
    cannot stall teardown.
- `service/SipEngine.kt`
  - The port is detached with `stopTransmit` before `delete()`, so ending a call can no longer leave
    the conference bridge holding a destroyed port.
- `app/src/test/java/com/voxa/sip/VoxaPhase2Test.kt`
  - `liveCapturePortBuildsTheFrameSizePjsipRequests`: the frame must be the size PJSIP requested, carry
    the queued PCM in order, and a nonsense request size must never collapse to a silent 0-byte frame.
  - `pcmRingBufferPinsLatencyAndSendsSilenceOnUnderrun`: the ring keeps only the newest 500 ms, so the
    delay cannot grow, and starves to silence instead of stale audio.

## Unchanged guarantees

- One microphone source per call (D2): device capture is still detached before the port transmits.
- `AudioRecord` still uses `VOICE_COMMUNICATION`, so the platform echo canceller keeps applying.
- No file I/O and no queue ahead of the call: latency is bounded by the 500 ms ring, not by accumulated
  chunks.

## Checks

- `./gradlew :app:testDebugUnitTest :app:assembleDebug --offline --rerun-tasks` → BUILD SUCCESSFUL,
  50 tests, 0 failures, 0 errors.
- Both APKs rebuilt from this source and verified as `versionCode 443 / versionName 4.4.3`, signed.

## Known limits

- Not verified on a live call: there is no phone in the build environment. Install 4.4.3 and place one
  call with the fallback active; the far end should hear you in real time with no drift.
