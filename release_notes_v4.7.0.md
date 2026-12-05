# Voxa 4.7.0 — Engine, Telecom, Data Audit & Soft Dial Polish

**Version:** `4.7.0` (`versionCode 470`)

## SIP Engine, Audio & Recording Reliability
- **Serialized account teardown:** Consolidated `removeAccountOnPjsipThread()` under `SipEngine.pjsipLock` across add, re-add, remove, and reconnect paths to prevent background posts from removing freshly re-added accounts, plus an `engineGeneration` guard across `init()` / `destroy()`.
- **Global audio processing & codec priority bounds:** Honored global echo-cancellation and noise-suppression switches (`EchoControl.resolveAudioProcessing`) without calling `setEcOptions(0, 0)`, constrained SDP codec priorities to valid uint8 bounds (`0..255`), aligned `MIC PROBE` thresholds with `CAPTURE_ALIVE_MIN` (`>= 60`), and added `Endpoint.handleIpChange(IpChangeParam)` handling for PJSIP 2.18.
- **Deferred & reliable call recording:** Deferred WAV file creation until `CONFIRMED` (`pendingRecordingPath`), routed recordings from `liveCapturePort` when in-app capture is active, kept recording state updates under `pjsipLock`, and added `internal_recordings` `FileProvider` exposure so internal fallback recordings share cleanly.
- **Bluetooth LE headset support:** Added `AudioDeviceInfo.TYPE_BLE_HEADSET` (Android 12+ / API 31+) detection and routing in `SipAudioRouter` and `SipViewModel`.

## Telecom, Notifications & Wake-Up Hardening
- **UnifiedPush Android 11+ visibility:** Added `<queries>` declarations in `AndroidManifest.xml` for UnifiedPush distributor discovery (`DISTRIBUTOR_BROADCAST`, `CONNECTOR_REGISTER`), `ACTION_DIAL`, and `smsto:`, plus target-package binding and URL/token validation in `SipPushManager` and `VoxaPushReceiver`.
- **Telecom edge-case guards:** Validated system calling-account enablement in `VoxaCallRedirectionService`, deferred `CAPABILITY_HOLD`/`SUPPORT_HOLD` until call confirmation in `SipConnectionService`, preserved chooser state across rotation in `CallChooserActivity`, and synchronized `TelecomHelper` phone-account registration.
- **Notifications, ringtone & FGS lifecycle:** Preserved ongoing confirmed call notifications under DND while muting ringing alerts, assigned unique notification action request codes, added `RingtoneSessionId` guards + interruption-filter checks in `SipRingtonePlayer`, and handled `SipService.onTimeout()` + Doze heartbeat stop when no accounts are enabled.

## Security, Storage & Utilities
- **Crypto & DataStore safety:** Synchronized `CryptoHelper` AndroidKeyStore initialization, validated KDF/salt/IV/tag bounds on `.voxabackup` import, made `AccountRepository` mutations atomic inside `dataStore.edit`, cleared ringtone/DND/vibrate/photo settings cleanly in `resetSettings()`, and added batched `CallLogRepository.insertAll(entries)` retaining the 500-entry limit.
- **Emulator false-positive & lookup fixes:** Fixed `DeviceUtil` `"nox"` substring falsely matching Samsung `"knox"` (`matchesEmulatorMarkers`), separated exact vs. 6-digit suffix phone lookups and removed init `runBlocking` in `ContactsRepository`, made `SipLogger` concurrency-safe, and hardened `BalanceRepository` host normalization & custom HTTPS URL validation.

## Soft Dial UI & In-App Docs
- **In-call Hold & rotation-safe timer:** Added a **Hold / Resume** control (`CallControls` + amber Hold badge) and timestamp-based call duration timer (`startedAtMs`) with tabular digits (`tnum`).
- **Design & accessibility polish:** Fixed `ObsidianColors.onPrimary` contrast, resolved the `NonObservableLocale` lint error in `RecordingsScreen`, preserved navigation state on theme/font changes (`VoxaTheme`), refreshed `ThemeSettingsScreen` miniature Soft Dial previews, updated `DialpadStyleScreen` & `ContactsScreen` adaptive layouts and tokens, enabled SIP URI pasting in `DialpadScreen`, aligned status/feature accents to `VoxaTheme` / `VoxaSignal` pairs, and synced `AboutScreen`, `PrivacyPolicyScreen`, `FeaturesScreen`, and repo docs to `4.7.0`.

## Checks
- `./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug` (63/63 unit tests across 9 suites)
- Added 9 new unit tests across `app/src/test/java/com/voxa/sip/RoutineAuditTest.kt` and `app/src/test/java/com/voxa/sip/PureJvmEdgeCasesTest.kt` (`EchoControl`, `DeviceUtil.matchesEmulatorMarkers`, `BalanceRepository`, `SipLogger`, `UpdateChecker`, `CallRedirectionPolicy`, `AppDatabase` migrations, and `CallEncryptionHelper`).
- Not verified on a physical Android device in this environment (live Bluetooth LE routing, Hold/Resume signaling, Google Phone call header, and on-device idle battery stats require hardware verification).
