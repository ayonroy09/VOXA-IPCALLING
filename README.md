# Voxa — Encrypted Native SIP Softphone for Android (v4.3.0)

Voxa is a privacy-first, battery-optimized SIP/VoIP softphone for Android built with **Kotlin**, **Jetpack Compose (Material 3 Expressive)**, **Android Telecom**, and **PJSIP 2.18**. It supports multiple SIP providers, TLS-secured registration, SDES-SRTP encrypted calls, Google Push (FCM)-style keep-alive via `SipPushManager`, and a fully native Material 3 Expressive interface — no webviews, no ads, no telemetry.

---

## ✨ Features

### Calls & Audio
- **Native PJSIP 2.18 engine** (`libpjsua2.so`, arm64, with OpenSSL 3.3.2, Opus and WebRTC AEC) with a dedicated `PjsipThread`; every native call is serialized under `SipEngine.pjsipLock` to prevent native races.
- **Codecs:** PCMU, PCMA, Opus, G.722, G.729, GSM and more (selectable in `AudioCodecScreen`, per-account priority).
- **Audio routing:** earpiece / speakerphone / Bluetooth (`SipAudioRouter`), proximity handling (user-configurable on/off in Settings — screen sleeps against your ear during calls), and audio-focus management that never fights the system dialer when both are active.
- **Call recording** (`RecordingManager` + `RecordingsScreen`): one-tap recording during a call, stored locally, playable from the Recordings screen.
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

### Material 3 Expressive UI
- Adaptive themes (including a full `ThemeSettingsScreen`), dialpad styles, floating pill navigation bar, animated status indicators.
- Full-screen contact photos for incoming calls, favorites, recents and unified search on the home screen.
- Connection diagnostics in `ServerInspectorScreen` and an activity log in `ActivityLogScreen`.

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

## 📄 License

See `privacy_policy.md` for the privacy policy. Voxa never collects analytics, never sends your credentials anywhere except your own SIP provider and the strictly matched balance-API hosts, and stores all secrets encrypted on-device.
