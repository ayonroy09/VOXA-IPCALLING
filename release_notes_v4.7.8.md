# Voxa 4.7.8 — Google Dialer "Ask Every Time" Fix & Deep Two-Way Voice Recovery

**Version:** `4.7.8` (`versionCode 478`)

## Fixes Since 4.7.7
- **Stopped Google Dialer *"Ask every time"* from Resetting to Default SIM (`PhoneAccountRegistrationPolicy.kt`, `TelecomHelper.kt`, `VoxaApplication.kt`, `SipService.kt`, `SipViewModel.kt`, `CallIntegrationSettingsScreen.kt`):**
  - Made `TelecomHelper.registerPhoneAccount()` strictly idempotent against `TelecomManager.getPhoneAccount()`, skipping redundant registrations and only calling `unregisterPhoneAccount()` when an unwanted handle actually exists.
  - Unified Calling Account label and SIP URI formatting across `VoxaApplication`, `SipService`, `SipViewModel`, and `CallIntegrationSettingsScreen` so UI clicks never overwrite Voxa's registered identity with generic defaults.
  - Fixed `SipViewModel.setSyncSystemCallLog()` reading a stale `DISABLED` initial state and added `TelecomHelper.ensureInitialized()` for cold-start `SipConnectionService` calls.
- **Unbroken FGS Promotion-to-Capture Reopen & Unproven Noise-Floor Recovery (`SipService.kt`, `SipConnectionService.kt`, `SipCallDelegate.kt`, `MicHealthPolicy.kt`, `SipAudioRouter.kt`, `LiveCapturePort.kt`):**
  - Routed every active-call foreground promotion in `SipService.observeCallState()` and `prepareCallAudioPath()` through `promoteCallAudioForegroundNow(reopenCallAudioIfPromoted = true)` (plus a `+350 ms` post-`CONFIRMED` settle check) and removed premature pre-return `132 -> 4` fallback inside `SipConnectionService.onCreateOutgoingConnection()`. Any delayed promotion from `TYPE_PHONE_CALL` (`4`) to `TYPE_PHONE_CALL | TYPE_MICROPHONE` (`132`) now immediately reopens PJSIP capture.
  - Updated `MicHealthPolicy.isMicAlive()` / `decide()` so unproven `16..39` dead-HAL noise floors (`capture=26, outgoing=26` prior to any real speech) trigger the recovery ladder while proven-live calls keep quiet listening pauses undisturbed.
  - Checked active Bluetooth communication routes (`isBluetoothCommunicationActive()`) rather than passive paired devices, waited `150 ms` after `setCommunicationDevice()` before calling `adm.setCaptureDev(-1)`, and sped `LiveCapturePort` zero-frame source rotation to `300 ms` windows with speech logging.

## Verification
- `.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:lintDebug --offline --no-daemon` (**89/89 unit tests passing across 10 suites**, 0 failures, 0 lint errors).
