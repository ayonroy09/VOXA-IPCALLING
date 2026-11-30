# Voxa 4.4.1 — one call, one alert. And the echo is cancelled now.

## What you reported after 4.4.0

- The double incoming call alert was back.
- One call showed a full-screen calling notification **and** a status-bar popup.
- The far end heard their own voice echoed back, worse than before.

All three came out of the same area: how Voxa announces a call and how it treats audio coming
back from the speaker.

## Fixed: one call, exactly one alert

Every incoming call used to be announced by up to three things at the same time:

1. Voxa's own in-app incoming call screen,
2. a `CallStyle` notification carrying a **full-screen intent**,
3. that same notification's **status-bar heads-up**.

Pressing Home during a ring also re-posted the full-screen-intent notification, so the call screen
jumped back on top of whatever you had opened — the "double call" feeling.

Alert routing is now a single rule in `service/IncomingAlertPolicy.kt`:

| Situation | Who announces the call |
|---|---|
| Google Phone (experimental integration) manages the call | Google Phone only — Voxa posts nothing |
| Voxa is on screen | the in-app incoming screen only — no notification |
| Do Not Disturb is on | nothing |
| Voxa is in the background | the Voxa notification, once |

And the full-screen intent is requested **only when the screen is off or locked**. On an interactive,
unlocked screen Android also paints the notification as a heads-up, which is exactly how the same
call ended up on screen twice.

## Fixed: echo

Nothing was cancelling echo. `ecTailLen`/`ecOptions` are 0 in the media config, and Android's
`AcousticEchoCanceler` is a session effect that has to be attached to the `AudioRecord` the app
creates — PJSIP opens its own capture stream, so the platform never applied it. The far end heard
their own voice come back, up to 2.0x louder than it should have been.

- The PJSIP 2.18 engine shipped with a **WebRTC echo canceller that was never switched on**.
  `SipEngine.applyEchoCancellationLocked()` now enables it on the live sound device (200 ms tail,
  noise suppression, honouring the per-account EC/NS toggles) through the runtime `setEcOptions`
  API, which returns an error instead of aborting on hardware that cannot cancel echo.
- The amplified return path is gone: the RX bridge gain default dropped from 2.0x (+6 dB) to
  unity, and the mic gain from 1.2 to 1.0 — about 7.6 dB less echo energy around the loop, and no
  more clipping from the over-driven receive path.

## Verification

- `./gradlew :app:testDebugUnitTest` — 48 tests, 0 failures (42 before this change).
  Six new cases in `service/IncomingCallFallbackPolicyTest.kt` pin the single-surface routing, the
  full-screen-intent rule, the unity gains and the echo-canceller configuration; the routing and
  gain cases fail on the 4.4.0 code.
- `./gradlew :app:assembleDebug :app:assembleRelease` — both APKs built from this commit.

Not verified here: the actual echo level on a real phone and how clean PJSIP's canceller sounds on
the Pixel 6 audio HAL — there is no device in the build environment. If a device ever logs
`echo canceller unavailable`, the call continues without one, exactly as in 4.4.0.
