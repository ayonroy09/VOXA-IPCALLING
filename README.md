# Voxa — Encrypted Native SIP Softphone for Android (v4.7.9)

Voxa is a privacy-first, battery-optimized SIP/VoIP softphone for Android built with **Kotlin**, **Jetpack Compose (Material 3 Expressive)**, **Android Telecom**, and **PJSIP 2.18**. It supports multiple SIP providers, TLS-secured registration, SDES-SRTP encrypted calls, Google Push (FCM)-style keep-alive via `SipPushManager`, and a fully native Material 3 Expressive interface — no webviews, no ads, no telemetry.

---

## ✨ Features

### Calls & Audio
- **Native PJSIP 2.18 engine** (`libpjsua2.so`, arm64, with OpenSSL 3.3.2, Opus and WebRTC AEC) with a dedicated `PjsipThread`; every native call is serialized under `SipEngine.pjsipLock` to prevent native races.
- **Codecs:** PCMU, PCMA, Opus, G.722, G.729, GSM and more (selectable in `AudioCodecScreen`, per-account priority).
- **Audio routing & hold:** earpiece / speakerphone / Bluetooth SCO & LE headsets (`SipAudioRouter`), in-call **Hold / Resume** toggle (`CallControls`), proximity handling (user-configurable on/off in Settings — screen sleeps against your ear during calls), and audio-focus management that never fights the system dialer when both are active.
- **Call recording** (`RecordingManager` + `RecordingsScreen`): one-tap or auto-recording during a call (deferred WAV creation only once `CONFIRMED`), stored locally with `FileProvider` sharing (`VoxaRecordings` internal fallback + MediaStore public Documents), playable from the Recordings screen.
- **Call log** with a hard 500-entry cap (`CallLogRepository`) so the database never grows unbounded.
- **Contacts** — redesigned tab with avatar rows, one-tap dial and inline expansion for multi-number contacts; a dedicated Contact Details screen with labeled numbers, copy/dialpad/SMS actions, auto-detected third-party calling apps (WhatsApp, Telegram, Google Meet), system Contacts editor integration and confirmed in-app deletion. Instant sync: newly added or edited device contacts appear right away (live provider observer + sync on app resume). SMS quick actions in Contact Details and the call-history menus.
- **Balance display:** automatic balance fetch for AmarIP / WebVoice style providers (see Security below for how credentials are handled).

### Security & Encryption
- **TLS 1.2 SIP transport** with the system CA bundle (`TlsCaHelper.ensureSystemCaBundle`).
- **SDES-SRTP media encryption**, optional per account or **fail-closed mandatory** — if a mandatory-SRTP call cannot negotiate encryption, the call is dropped instead of silently transmitting in the clear (`CallEncryptionHelper.isMandatoryEncryptionViolated`).
- **Live security inspector:** during a call, the encryption state is parsed from the native call dump and shown in the UI.
- **Credential vault:** SIP/TURN/push secrets are encrypted at rest with **AndroidKeyStore AES-256-GCM** (`CryptoHelper.encryptForStorage`).
- **Encrypted backups:** portable account backups use PBKDF2-HMAC-SHA256 key derivation + AES-256-GCM (`CryptoHelper.encryptBackupPayload`).
- **Zero-leak balance API:** `BalanceRepository` only ever posts credentials to strictly matched AmarIP/WebVoice hosts or a user-configured `https://` URL — never anywhere else.

### Battery Life
Voxa is engineered for near-zero idle drain:
- **Audio HAL auto-close** (`sndAutoCloseTime = 1`) and no idle audio-device open — the DSP is allowed to sleep between calls.
- **Zero idle wake locks** — `SipWakeLockManager` holds only short (<10 s) burst locks, always released in `finally`.
- **No polling loops** — registration retries use exponential backoff; server heartbeats use Doze-aware `AlarmManager.setAndAllowWhileIdle`; push wakeups are event-driven.
- **`BootReceiver`** restores service after reboot without keeping the device awake.

### "Soft Dial" design system (Material 3 Expressive)
- One token layer (`ui/theme/VoxaTokens.kt`) drives spacing (6 steps), 5 radius steps (`field` 14 dp, `key`/`card` 26 dp, `sheet` 32 dp, `pill` 100 dp), 3 elevation levels, 3 motion timings, and the Soft Dial palette (`VoxaSignal`): forest accent (`#2F6B4F` light / `#7FC9A3` dark) on warm paper (`#F4F1EA`) and warm night (`#14130F`), plus surface-resolved status pairs for emerald (encrypted/connected), teal (media-only), amber (hold/warning) and coral (end/error). Type lives in `ui/theme/VoxaTypography.kt`.
- Dialpad tiles with tabular numerals (`tnum`), SIP URI paste support, and a labelled full-width **Call** bar; rounded, grid and rotary ring styles all share theme tokens.
- Labelled floating navigation dock (Recents / Keypad / Contacts) with an active capsule that slides with the pager, plus a detached menu key.
- Adaptive themes (Light, Dark, System, Dynamic Android 12+, Obsidian glass, Quartz glass with theme-synced preview cards) in `ThemeSettingsScreen` without destroying navigation state when switching themes.
- Full-screen contact photos for incoming calls, favorites, recents and unified search on the home screen.
- Live connection diagnostics (DNS, SIP registration, codec quality & live DTMF probe) in `ServerInspectorScreen` and an activity log in `ActivityLogScreen`.

---

## 🔬 Google Dialer integration — **Experimental** (off by default)

Voxa can integrate with your phone's **built-in dialer (Google Phone)** so internet calls appear in the native call UI, the native call log, and the native calling-accounts switcher. As of **v4.1.0 this integration is OFF by default and marked experimental**.

**Why experimental?** On some devices — notably certain Pixel 6 + recent Android combinations — handing call audio to the Google Phone dialer causes **one-way audio (the other party cannot hear you)**, silent microphones, or dialer glitches. This happens at the phone/HAL level and cannot be fully worked around from an app. To make sure nobody else has to debug this, the integration is now opt-in:

| Mode | What it does | Status |
|---|---|---|
| **Direct Mode (Recommended)** — default | Voxa stays completely separate from the built-in dialer; all calls use Voxa's own full-screen call UI | ✅ Most reliable |
| **Voxa Call Screen** | Same as Direct Mode, with self-managed Telecom connection metadata | ✅ Reliable |
| **Google Dialer (Experimental)** | Calls are answered and placed inside Google Phone | ⚠️ Experimental |
| **Smart Call Switcher (Experimental)** | Asks Voxa vs. SIM when dialing from the Phone app (`VoxaCallRedirectionService`) | ⚠️ Experimental |

**Safety rules enforced even in experimental mode:** no duplicate ringtones/notifications when Google Phone owns the call, outgoing calls never enter `setRinging()`, emergency numbers are always routed unmodified, and Voxa never overrides Google Phone's chosen audio route.

**Enable it at your own risk:** Settings → *Google Phone Integration (Experimental)* → pick *Google Dialer* or *Smart Call Switcher*. If calls ever connect with no sound, switch back to **Direct Mode**.

---

## 🎙️ Known device issue: silent microphone on some Pixels (diagnosed)

On some Pixel 6 (Android 12+) devices the microphone returns **pure digital silence** to *every* capture path — PJSIP's native device and any independent app recorder — during some calls, even though the exact same phone works fine on other calls. This is a device/HAL-level capture mute, not an app bug, and root access cannot change it.

Voxa v4.0.4–v4.0.7 layered every possible app-side mitigation, all automatic and always on:

1. **In-app capture bridge** (`InAppCaptureBridge`, v4.0.4): if the far end stops receiving audio, Voxa records through its own `AudioRecord` and feeds the samples directly into the call, bypassing the broken system routing.
2. **Capture at connect, per call** (v4.0.5, corrected in v4.2.2): when the mic on this call is proven dead, in-app capture engages without a further restart — but it is never started from a *remembered* verdict any more, and while it runs it is the only microphone source feeding the call (the device capture is detached), so the far end never hears two copies of the same voice.
3. **Faint-signal escalation** (v4.0.6): a noise-floor-only capture (levels 0–5 with nothing transmitted) is treated as a broken mic, not a working one, so the fallback engages immediately.
4. **Recorder restart on digital silence** (v4.0.7): if the recorder reads pure zeros, the capture source is torn down and restarted through the capture-source ladder (`CaptureSourcePolicy` / `MicHealthPolicy`), which rotates through all available mic sources.

**Quick self-check if the other party can't hear you:**
- Make sure **Settings → Security & privacy → Microphone access** is on, and the **Mic access** quick-settings tile is enabled (Android 12+ system-wide mic kill switch gives every app digital silence).
- During a failing call, open the stock **Recorder** app and record 10 seconds. If that file is silent too, the mute is at the phone/HAL level — no app or root fix can change it.
- Keep Voxa in **Direct Mode**; the in-app capture mitigations work best there.

---

## 🛠️ Building from source

Requirements: JDK 17, Android SDK 36, `minSdk 26` / `targetSdk 35` / `compileSdk 36`.

```bash
# Unit tests + debug APK
./gradlew :app:testDebugUnitTest :app:assembleDebug --no-daemon

# Signed release APK (requires keystore.properties + keystore)
./gradlew :app:assembleRelease --no-daemon
# → app/build/outputs/apk/release/app-release.apk
```

The Gradle heap is intentionally set to 3 GB (`org.gradle.jvmargs=-Xmx3072m` in `gradle.properties`) — do not lower it, `mergeExtDexDebug` thrashes at 512 MB.

Releases are produced by `.github/workflows/release.yml` (manual `workflow_dispatch`), which builds, tests, signs and publishes the APK to GitHub Releases.

---

## 📜 Version history

| Version | Highlights |
|---|---|
| **4.7.9** | **Live-log audio-probe inversion fix, Telecom double-label fix & Direct Mode lock-screen hardening.** Fixed `SipEngine.probeCallAudioLevels()` (and `SipCallDelegate` media dump) reading inverted PJSUA2 `getRxLevel()`/`getTxLevel()` directions (which caused both `capture` and `outgoing` to measure the remote caller's voice identically even after detaching the mic, falsely triggering mic rebuilds and fallback hijacks on remote pauses). Recalibrated `MicHealthPolicy` to PJSUA2's real `0..100%` scale (`DEAD_FLOOR_MAX = 7`, `SPEECH_PROVEN_MIN = 16`, `CAPTURE_ALIVE_MIN = 25`) with a `2.2 s` post-repair settle window. Moved `VOICE_COMMUNICATION` first in `CaptureSourcePolicy`, raised `LiveCapturePort`'s noise-floor threshold to `300` so `peak=246` rotates sources, guarded hangup `stopTransmit` against `PJ_EINVAL (70004)`, fixed `TelecomHelper`'s `"Voxa (Voxa (...))"` double-label and startup double-registration, aligned `SipAudioRouter` with `isBluetoothCommunicationActive()`, and hardened Direct Mode calls with an active-call `WifiLock`, pre-dial `prepareForCallAudio()`, guarded `nm.notify()`, and `onTimeout` logging. Verified with **91/91 JVM unit tests** across 10 suites (`:app:testDebugUnitTest`, `:app:assembleDebug`, `:app:lintDebug`). |
| **4.7.8** | **Google Dialer "Ask every time" SIM preference stability & unbroken FGS/HAL audio recovery.** Made `TelecomHelper.registerPhoneAccount()` strictly idempotent against live `TelecomManager.getPhoneAccount()` state (`PhoneAccountRegistrationPolicy.isRegistrationUnchanged()` + `resolveAccountIdentity()`), eliminated blind background re-registrations and unregisters across `VoxaApplication`, `SipService`, `SipViewModel`, and `CallIntegrationSettingsScreen`, fixed `SipViewModel.setSyncSystemCallLog()` stale initial mode, and added `TelecomHelper.ensureInitialized()` for cold-start `SipConnectionService` calls — stopping Android Telecom / Google Dialer from resetting *"Ask every time"* back to the default SIM card. Unified all active-call FGS promotions through `SipService.promoteCallAudioForegroundNow(reopenCallAudioIfPromoted = true)` (including `+350 ms` post-`CONFIRMED` check) so any delayed `4 -> 132` (`PHONE_CALL \| MICROPHONE`) upgrade immediately reopens PJSIP capture, required proven speech (`>= 40`) in `MicHealthPolicy` before treating `16..39` floors as live, checked active BT route (`isBluetoothCommunicationActive()`) instead of passive paired devices, waited `150 ms` after `setCommunicationDevice()` before `adm.setCaptureDev(-1)`, and sped `LiveCapturePort` multi-source rotation (`300 ms` windows). Verified with **89/89 JVM unit tests** across 10 suites (`:app:testDebugUnitTest`, `:app:assembleDebug`, `:app:lintDebug`). |
| **4.7.7** | **Google Phone dead-mic noise-blip fix, Telecom-first foreground promotion & multi-source fallback.** Fixed `MicHealthPolicy.isMicAlive()` treating sub-15 digital/resampler noise blips (observed `capture=7, outgoing=7` in live `4.7.6` logs) as recovered mic audio that wiped silence counters and prematurely locked `micProvenAlive = true`. Added `DEAD_FLOOR_MAX = 15L` + `SPEECH_PROVEN_MIN = 40L` (`shouldProveMicAlive()`), tightened `SILENT_SAMPLES_BEFORE_REPAIR = 3`, sampled every `1.4s` until proven alive, moved `MIC PROBE` (`2.0s`) and `ensureMicPathRebuilt()` (`3.5s`) earlier, and restored `v4.6.1`-style `MODE_NORMAL` + `communicationDevice` earpiece recovery on `SYSTEM_DIALER` calls strictly when `micDead && !onSpeakerOrBluetooth`. Ordered `conn.markConfirmedWithHold()` ahead of `SipService.ensureActiveCallForegroundNow()` and PJSIP sound-device restart on `CONFIRMED`, added delayed `4 -> 132` FGS reopen on `SipConnection.onCallAudioStateChanged()`, logged FGS & `SipAudioRouter` transitions to `SipLogger`, and wired `LiveCapturePort` to `CaptureSourcePolicy` multi-source rotation (`MIC` -> `VOICE_COMMUNICATION` -> `VOICE_RECOGNITION` -> `CAMCORDER`) on digital zeros (`LivePcm.isZeroAmplitudeChunk()`). Verified with **87/87 JVM unit tests** across 10 suites (`:app:testDebugUnitTest`, `:app:assembleDebug`, `:app:lintDebug`). |
| **4.7.6** | **Root-cause fix for Android 14+ one-way voice, Google Dialer call drops, and post-4.6.1 regressions.** Fixed corrupted `ForegroundServiceTypes` constants (`TYPE_PHONE_CALL` was `16`=`CONNECTED_DEVICE` instead of `4`; `TYPE_DATA_SYNC` was `4096` instead of `1`), which previously caused `IllegalArgumentException` on every API 34+ active-call foreground promotion (`stopSelf()` / missing `TYPE_MICROPHONE` -> OS-silenced TX audio). Added synchronous `SipService.ensureActiveCallForegroundNow()` promotion before opening PJSIP capture, deferred FGS start safely on background `startService()` boot/keepalive wakes, seeded global audio/NAT/push settings prior to account registration, restored non-destructive `MicHealthPolicy` thresholds (`outgoingLevel > 0` with live capture keeps healthy quiet calls untouched and never tears down Google Phone `communicationDevice`), eliminated `SipConnectionService` duplicate `addAccount` churn & retry interruption during active calls, guarded `SipCallDelegate.cleanupOnDisconnectLocked` against double disconnect cleanup, and synchronized `SipEngine` `PjsipThread` lifecycle + `LiveCapturePort` teardown off `pjsipLock`. Verified with **85/85 JVM unit tests** across 10 suites (`:app:testDebugUnitTest`, `:app:assembleDebug`, `:app:lintDebug`). |
| **4.7.2–4.7.5** | Superseded intermediate patches addressing Google Phone dialer races and faint capture detection. |
| **4.7.1** | **Hotfix for Google Phone two-way voice and call stability.** Restored microphone FGS (`phoneCall \| microphone`) across ringing and Google Phone `onAnswer()` / `onUnhold()`, reverted PJSIP software WebRTC EC/NS defaults to opt-in (`software_ec_enabled` / `software_ns_enabled = false`) so platform HAL AEC handles calls without muting capture or tripping `MicHealthPolicy`, guarded `SipEngine.handleIpChange()` & `SipService` network callbacks (`NetworkReconnectPolicy`) + NAT/Doze updates so live calls never suffer listener restarts or account wipes, restored upfront Telecom `CAPABILITY_HOLD \| CAPABILITY_SUPPORT_HOLD` + `markConfirmedWithHold()`, preserved Google Phone `communicationDevice` in `SipAudioRouter`/`SipCallDelegate`, and added Bluetooth LE headset fallback. Verified with **69/69 JVM unit tests** across 10 suites (`NetworkReconnectPolicyTest`). |
| **4.7.0** | **Engine, Telecom, Data/Crypto Audit, Copilot Collaboration & Soft Dial Polish.** Serialized PJSIP account removal/re-add under `pjsipLock` to eliminate self-deletion races, fixed global EC/NS toggle enforcement and uint8 SDP codec priority bounds, deferred call recording WAV creation until `CONFIRMED` with live capture-port recording support, and updated `handleIpChange` to PJSIP 2.18 `IpChangeParam`. Added Bluetooth LE (`TYPE_BLE_HEADSET`) routing, UnifiedPush Android 11+ `<queries>` discovery, atomic DataStore transactions, synchronized KeyStore access, non-blocking exact-vs-suffix Contacts lookup, batched `CallLogRepository.insertAll`, and Telecom redirect/failure safeguards (`CallChooserActivity` config retention, `VoxaCallRedirectionService` system-account guard, FGS timeout/Doze fixes). UI & Lint: added **Hold / Resume** button + rotation-safe call timer on `CallScreen`, Soft Dial token alignment across theme previews/dialpad/`DialpadStyleScreen`/`RecordingsScreen`/`ContactsScreen`/`LineCard`/status badges, fixed `NonObservableLocale` lint error in `RecordingsScreen`, fixed `ObsidianColors.onPrimary` contrast, and preserved navigation state on theme/font switches. Verified with **63/63 JVM unit tests** across 9 suites (`RoutineAuditTest`, `PureJvmEdgeCasesTest`). |
| **4.6.1** | **One call, labelled Voxa.** Calling through Google Phone in the redirect mode no longer cancels the SIM call and opens a second call in the app: the one Telecom call is redirected to Voxa's own calling account, so there is a single call in the log and Google Phone labels it with Voxa instead of the carrier. Voxa's calling accounts now advertise the `tel:` scheme they were missing, so a dialled number can actually be routed to Voxa from the system dialer. The generated-looking decoration is gone from the remaining screens: registration state is a labelled icon instead of an unlabelled coloured dot (the dot said a colour and nothing to a screen reader), the features hero card lost its gradient-and-pill treatment, the settings theme preview shows a time and nav icons instead of coloured dots, menu rows lost their rounded icon tiles, and the warning box inside the Google Phone screen is a plain tinted panel instead of a card inside a card. |
| **4.6.0** | **Fixes for the calling account and the lock-screen alert.** Registering Voxa's Telecom account no longer unregisters the account it is about to register: that churn cleared the account's enabled state and the user's default-calling-account choice, which is why Google Phone fell back to the SIM and labelled calls with the carrier's name instead of Voxa. Switching integration mode still retires only the handle belonging to the other mode. The Google Phone screen now requests the phone-state permission it needs and says plainly when the SIM is still the default account. Lock-screen call alerts are re-checked every time Settings opens, say "Off right now" in plain words when Android has revoked the full-screen grant (it does this on its own after updates), and the incoming-call notification no longer depends on the grant: it still posts and rings, the system just shows a heads-up instead of taking over the lock screen. Design: the generated-looking sparkle icon is gone from the nav, menu and settings (a grid icon stands for "features" instead), the decorative status dots next to account names and feature states are gone in favour of the words already there, and the drawer hamburger is a plain "More options" button. |
| **4.5.0** | **The Soft Dial redesign.** The whole interface is rebuilt on a new token set in `ui/theme/VoxaTokens.kt`: warm paper `#F4F1EA` surfaces and warm night `#14130F` for dark mode instead of the old blue-grey and jade palette, one forest accent `#2F6B4F` for anything live or actionable, a 26 dp soft-key radius shared by the dialpad tiles, the call button, cards and the navigation dock, and a calmer six-step type scale with semibold displays and sentence-case labels. Recents now opens on a single line card — which account you are on, whether it is ready in plain words ("Connected · calls are encrypted", "Can't reach the provider…") and one obvious call action — with favourites and recents below it. The dialpad keys are raised surfaces that scale down on press, the call action is a soft key labelled "Call again" when it will redial, and the in-call and incoming surfaces use the same accent instead of fixed greens. The Google Phone integration is still experimental, off by default and gated behind its own row. All user-facing colours resolve through `MaterialTheme`; status colours keep separate light/dark values for contrast. |
| **4.4.3** | **The 4.4.2 fallback microphone was silent — fixed, and the port is now torn down safely.** pjsua2's `get_frame` (`pjsip/src/pjsua2/media.cpp`) hands `onFrameRequested` a frame with an **empty** buffer, states the wanted byte count in `frame.size`, then copies `min(frame.buf.size, frame.size)` bytes. The 4.4.2 port sized its output from `frame.buf.size` (always 0), so every frame carried zero bytes and the far end heard nothing while the in-app fallback was active. `LiveCapturePort` now builds exactly `frame.size` bytes from the 500 ms ring (silence only on a real under-run) and marks them `PJMEDIA_FRAME_TYPE_AUDIO` instead of the unrelated `pjmedia_type` constant. Teardown now calls `stopTransmit` before `delete()`, so a call ending can no longer leave the conference bridge holding a destroyed port. Frame geometry and the ring moved into `LivePcm` / `PcmRingBuffer` so they are unit-tested on the JVM; two regression tests in `VoxaPhase2Test.kt` pin the requested-size frame and the latency-pinned ring. |
| **4.4.2** | **No more growing delay or dead mic on the fallback path.** When Voxa falls back to its own capture (the third rung of the mic repair ladder), the old bridge recorded your voice into WAV chunks and played them into the call through an `AudioMediaPlayer` playlist. The player queued every chunk it was given, so the far end's delay grew a few seconds every minute — 5 s, then 10 s, then 15 s — and when the chunk-writer thread died the far end heard nothing at all. The new `service/LiveCapturePort.kt` uses the PJSIP 2.18 `AudioMediaPort` API instead: Voxa's own `AudioRecord` (VOICE_COMMUNICATION, so the platform echo canceller keeps applying) fills a 500 ms ring buffer, and PJSIP pulls each 20 ms frame straight out of it on the media thread. There is no queue ahead of the call, so the delay cannot grow; an under-run emits silence instead of stale audio; and there is no file I/O left to die mid-call. Device capture is still detached before the port transmits, so the one-microphone-source-per-call rule (D2) holds. |
| **4.4.1** | **One call, one alert — and no more amplified echo.** An incoming call used to be announced by up to three surfaces at once: Voxa's own in-app incoming screen, a CallStyle notification carrying a full-screen intent, and that same notification's status-bar heads-up. Pressing Home during a ring also re-posted a full-screen-intent notification, so the call screen jumped back on top of whatever was open. Alert routing is now a single pure rule (`service/IncomingAlertPolicy.kt`): Android Telecom/Google Phone owns the alert in SYSTEM_DIALER mode, the in-app screen owns it while the app is visible (no notification is posted at all), Do Not Disturb silences it, and only a backgrounded Voxa posts the notification. The full-screen intent is requested only when the screen is off or locked — on an interactive, unlocked screen Android paints the notification as a heads-up as well, which was the "full-screen notification plus status-bar popup" duplicate. Echo: nothing was cancelling it. `ecTailLen`/`ecOptions` are 0, and Android's `AcousticEchoCanceler` is a session effect that must be attached to the `AudioRecord` the app itself creates — PJSIP opens its own capture stream, so the platform never applied it and the far end heard its own voice come back. The 2.18 build ships a WebRTC echo canceller that was simply never switched on; `SipEngine.applyEchoCancellationLocked()` now enables it on the live sound device (200 ms tail, noise suppression, honours the per-account EC/NS toggles) through the runtime `setEcOptions` API, which returns an error instead of aborting when a device cannot cancel echo. The amplified return path is gone too: the RX bridge gain default dropped from 2.0x (+6 dB) to unity and the mic gain from 1.2 to 1.0, which alone cut roughly 7.6 dB from the echo loop. Covered by new unit tests in `IncomingCallFallbackPolicyTest.kt` (single-surface routing, full-screen-intent rule, unity gains, EC config). |
| **4.4.0** | **"Signal" redesign + the crash fix for installs upgraded from an older Voxa.** The interface was rebuilt on a real design-token layer (`ui/theme/VoxaTokens.kt`): one jade accent (`#0B7A5B` light / `#5FE3B0` dark) on warm ink neutrals instead of Google blue, a 15-slot Material 3 type scale with tighter display tracking, a 4/8 px spacing scale, five radius steps and three elevation levels — the shell, dialpad, dock and call surfaces read their colour and size from those tokens instead of hardcoded hexes. The dialpad keys became wide squircle tiles with large tabular numerals and a full-width labelled **Call** bar, the navigation dock shows text labels for all three tabs with a jade capsule that slides with the pager (62 dp dock, 52 dp tab targets), and the palette's semantic roles (connected = emerald, media-only = teal, hold = amber, end = coral) are resolved per surface so text keeps ≥ 4.5:1 contrast in light, dark and both glass themes. Included in the same release: the 4.3.1 crash fix (the "random crashes / app closing by itself" reports after 4.3.0). Root cause: the database upgrade from version 2 to 3 never created the `contacts` table, so Room refused to open the database and the app died on the first database access at launch. Fixed three ways: the 2→3 migration now creates (and if needed rebuilds) `contacts`, the database is bumped to **version 4** with a `MIGRATION_3_4` repair so phones already stamped at an unrepairable version 3 are fixed, and every entity's `CREATE TABLE` DDL now lives in one place (`MigrationDdl`) that a unit test checks against the exported schema. Also: the contact type converter is total (a legacy raw-number row no longer throws), repository reads return an empty list instead of killing the process, a corrupt DataStore preferences file gets a `ReplaceFileCorruptionHandler` instead of a crash loop, and two `adm.enumDev2()` reads no longer touch a PJSIP vector that the GC could free first (native SIGSEGV). |
| **4.3.0** | **PJSIP engine upgraded 2.5 → 2.18** — the SIP/media engine was rebuilt from current sources: real **TLS** (statically linked OpenSSL 3.3.2 — the old 2.5 build shipped with *no* TLS backend, so TLS accounts could never actually negotiate), the **Opus** codec (already selectable in Voxa's UI; it could never exist in the old binary — it is now genuinely offered in the SDP, with priority 260), and the modern **WebRTC acoustic echo canceller** compiled in. Codecs are unchanged in the UI; the upgrade is transparent except that TLS and Opus now really work. The 2.5 invariants (no `getMedTransportInfo()`, everything under `pjsipLock`, `caListFile` only) are preserved. |
| **4.2.2** | **Echo / double-voice fix for the far end.** Three separate causes removed: (1) once any call had marked the microphone path "broken", *every* later call ran Voxa's recorder-based fallback **alongside** the real microphone, so the other side heard the same voice twice — the fallback is now only engaged after that call actually reads silence, and it is the **only** microphone source while it runs (detached device capture in `bridgeInAppCaptureLocked`, guarded in `rebridgeLocked` and `onCallMediaState` by `CaptureSourcePolicy.mayTransmitDeviceCapture`); (2) `AudDevManager.setEcOptions(0, 0)` was still called at two places, which switches Android's platform acoustic echo canceller off through pjmedia's device-EC branch — both calls removed so the OS keeps cancelling echo on speaker calls; (3) a stale "capture broken" verdict is now forgotten as soon as a probe proves the microphone delivers real audio. Also: calls placed **from Google Phone** now start the mic-typed foreground service before the call session exists, closing the window where Android hands PJSIP's `AudioRecord` silence for the whole call (we hear them, they hear nothing). |
| **4.2.1** | **Proximity Sensor setting** — new on/off toggle in Settings with a plain-English explanation of what it does (turns the screen off against your ear and back on when you move the phone away); when off, Voxa never touches the proximity wake lock, fixing screens going dark or phantom touches for some devices. |
| **4.2.0** | **Redesigned Contacts tab** (avatar rows, one-tap dial, inline multi-number expansion), **new Contact Details screen** (photo, labeled numbers, copy/dialpad/SMS, auto-detected WhatsApp/Telegram/Meet apps, system editor, confirmed in-app delete), **instant contact sync** (live provider observer + foreground resume), **SMS quick actions** in call-history menus, **SIM-call proximity fix**, **fewer launch permission prompts**, and a **live dialer preview** in Dialpad Style settings. Contacts redesign inspired by [IPDial](https://github.com/nazimunaeem/IPDial) (v1.2.2→v2.0.0) — thank you [@nazimunaeem](https://github.com/nazimunaeem) for open-sourcing it. |
| **4.1.0** | Google Dialer integration becomes **opt-in and experimental** (Direct Mode is the new default); UI warnings and plain-English descriptions for every integration mode |
| 4.0.7 | Capture-source ladder: restart the in-app recorder on digital silence |
| 4.0.6 | Faint noise-floor capture now treated as broken mic — escalate to in-app capture |
| 4.0.5 | Instant in-app capture at call connect for phones with known-dead device capture |
| 4.0.4 | In-app capture fallback: Voxa's own AudioRecord feeds the call directly |
| 4.0.1 | One-way mic fix on Google Phone calls (plain `VOICE_RECOGNITION` mic path); telecom enable-check fallback |
| 4.0.0 | Google Dialer Material 3 redesign, Telecom status fix, updated privacy policy |

---

## 🙏 Credits & acknowledgements

Voxa is mostly other people's excellent work glued together. Thank you to everyone below.

### Calling engine and native audio
| Component | Version | What it does in Voxa | Licence | Author |
|---|---|---|---|---|
| **PJSIP / pjproject** (`pjsua2`) | 2.18 | The whole SIP stack: registration, INVITE/BYE, SDP negotiation, RTP/SRTP media, jitter buffer, audio conference bridge | GPL-2.0-or-later (or a commercial licence from Teluu) | Teluu — Benny Prijono and the pjproject community |
| **OpenSSL** | 3.3.2, statically linked | TLS for signalling and SRTP key exchange on `sips:` / TLS accounts | Apache-2.0 | The OpenSSL Project |
| **libopus** | as bundled in pjproject | The Opus codec offered in the SDP | BSD-3-Clause | Xiph.Org Foundation, Skype and Jean-Marc Valin |
| **WebRTC acoustic echo canceller** | as bundled in pjproject | Echo cancellation on speaker calls | BSD-3-Clause | The WebRTC project (Google) |
| **SWIG** | build tool | Generates the pjsua2 Java bindings Voxa calls into | GPL-3.0 | The SWIG developers |
| **Android NDK toolchain** | — | Cross-compiles pjproject and OpenSSL for `arm64-v8a` | Apache-2.0 | The Android Open Source Project |

### Android app
| Component | What it does in Voxa | Licence |
|---|---|---|
| **Jetpack Compose + Material 3 (Expressive)** | Every screen in the app | Apache-2.0 |
| **AndroidX** (Core, Lifecycle, Activity, Navigation) | App plumbing, ViewModels, navigation between screens | Apache-2.0 |
| **Room** | The local database: contacts, call history, migrations | Apache-2.0 |
| **DataStore Preferences** | Encrypted account and setting storage | Apache-2.0 |
| **Kotlin & kotlinx.coroutines** | Language and concurrency | Apache-2.0 |
| **Coil** | Contact photos and avatar loading | Apache-2.0 |
| **Gson** | JSON for account persistence and backups | Apache-2.0 |
| **Material Symbols / Material Icons** | Every icon in the UI | Apache-2.0 |
| **Android Telecom framework** | The optional Google Phone integration | Apache-2.0 |

### People and projects
- **[IPDial](https://github.com/nazimunaeem/IPDial)** by [@nazimunaeem](https://github.com/nazimunaeem) — the inspiration and reference for Voxa 4.2's redesigned Contacts tab, Contact Details screen and the live dialer preview. Thank you for open-sourcing it.
- **Everyone who reported a broken microphone, a dropped call or a crash** — the 4.0.x microphone ladder, the 4.2.2 echo fix and the 4.3.1 database repair all exist because those reports came with logs.
- **The pjproject, OpenSSL and Opus maintainers**, whose release notes and mailing-list answers made the 2.18 rebuild possible without a single native debugger session.

### Voxa itself
The application code — UI, service layer, Telecom bridge, storage, encryption and tests — is © Ayon Roy ([@ayonroy09](https://github.com/ayonroy09)) and released as described under [License](#-license).

If you believe your work is used here without proper credit, please open an issue and it will be corrected.

---

## 📄 License

See `privacy_policy.md` for the privacy policy. Voxa never collects analytics, never sends your credentials anywhere except your own SIP provider and the strictly matched balance-API hosts, and stores all secrets encrypted on-device.
