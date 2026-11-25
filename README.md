# Voxa — Encrypted Native SIP Softphone for Android (v3.0.0)

Voxa is a privacy-first, battery-optimized SIP/VoIP softphone for Android built with Kotlin, Jetpack Compose (Material 3 Expressive), Android Telecom, and PJSIP.

## Key Features
- **Native Google Phone Integration:** Register Voxa as a system Calling Account (`CAPABILITY_CALL_PROVIDER`) or use Call Redirection (`VoxaCallRedirectionService`) with automatic emergency-number SIM bypass.
- **TLS 1.2 + SDES-SRTP Encryption:** System CA verification (`TlsCaHelper`), optional or fail-closed mandatory SRTP, and a clickable live security inspector on call screens.
- **Hardware-Backed Local Security:** SIP/TURN/push credentials encrypted at rest via AndroidKeyStore AES-256-GCM, plus passphrase-protected `.voxabackup` (PBKDF2-HMAC-SHA256 + AES-256-GCM) export/import.
- **Ultra-Low Battery Usage:** Zero idle CPU wake locks, `sndAutoCloseTime = 1` audio hardware release, Doze-aware `AlarmManager` heartbeats, exponential reconnect backoff, and optional RFC 8599 / UnifiedPush incoming call wake-ups.
- **Live Balance & Quick Presets:** Built-in AmarIP, WebVoice, and Custom Encrypted presets with strict domain-matched balance lookup (zero credential leakage).
- **Modern UI & Call Tools:** Material 3 Expressive themes (Dark, Light, Dynamic, Obsidian Glass, Quartz Glass), Grid/Rounded/Ring dialpads, one-tap/auto call recording, and built-in Connection Tester.

## Building Locally
Requires **JDK 17** and **Android SDK 36**.

```bash
# Linux / macOS
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

```powershell
# Windows PowerShell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
```

For coding agents (Claude Opus / Claude Code / Codex), see [`AGENTS.md`](./AGENTS.md) and [`HANDOFF.md`](./HANDOFF.md).

## License
Distributed under the MIT License.
