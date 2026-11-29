# Voxa 4.2.2

## Fixed: the other side hears a double voice or an echo

Three separate defects produced the same complaint, and all three are gone.

**1. Two microphones were feeding the same call.** Once any call marked the microphone path
"broken", Voxa's recorder-based fallback was started on *every* later call — while the real
device capture kept transmitting too. The far end received the same voice twice, offset by the
playback buffering, which sounds like a doubled voice or an echo. Now:

- the fallback is only engaged after *this* call actually reads digital silence;
- while it runs it is the only microphone source: the device capture is detached
  (`bridgeInAppCaptureLocked`), and both re-bridging paths respect that through
  `CaptureSourcePolicy.mayTransmitDeviceCapture`;
- tearing the fallback down hands the microphone back to the normal path.

**2. Android's echo canceller was switched off.** `AudDevManager.setEcOptions(0, 0)` was still
called in two places. With a tail time of zero, pjmedia goes down its device-EC branch and turns
the platform acoustic echo canceller off, so on speaker calls the far end heard themselves.
Both calls are removed; echo cancellation stays with Android, while PJSIP's own software EC
remains disabled through `medConfig`.

**3. A stale verdict was remembered forever.** The "capture is broken on this phone" verdict is
persisted. It is now cleared as soon as a probe shows the microphone delivering real audio
(`MIC HEALTH: device capture is live`), so healed devices stop running the fallback.

## Fixed: outgoing calls placed from Google Phone

Calls started from Google Phone are handed to Voxa before the call session exists, so the
foreground service came up as an idle (no-microphone) service. Android then handed PJSIP's
`AudioRecord` silence for the whole call — you heard them, they heard nothing. The service now
claims the active-call (microphone) type up front in `prepareCallAudioPath()`.

Incoming calls through Google Phone were unaffected and still work.

## Notes

- Unit tests: `:app:testDebugUnitTest`, including a new regression test that the device capture
  may only transmit while the in-app fallback is not feeding the call.
- If you still hear an echo on one specific provider, it is most likely the provider's own
  echo path; the log line `IN-APP CAPTURE: ... device capture detached` tells you whether the
  fallback was involved at all.
