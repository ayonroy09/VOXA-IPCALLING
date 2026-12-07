# Voxa 4.7.1 — Google Phone Two-Way Audio & Call-Drop Hotfix

**Version:** `4.7.1` (`versionCode 471`)

## Critical Fixes (Regressions Since 4.6.1)
- **Restored Two-Way Voice in Google Phone (`SYSTEM_DIALER`):**
  - Preserved `phoneCall | microphone` (`ForegroundServiceTypes.activeCallType()`) during incoming ringing/early states instead of downgrading to `TYPE_PHONE_CALL` only before confirmation (`SipService`), and added `SipService.prepareForCallAudio()` inside `SipConnection.onAnswer()` and `onUnhold()`.
  - Reverted PJSIP software WebRTC EC/NS (`adm.setEcOptions(128, 200)`) back to opt-in (`software_ec_enabled` / `software_ns_enabled` default `false` in `AccountRepository`, `SipEngine`, `SipViewModel`), preventing double AEC/NS from suppressing TX speech or tripping `MicHealthPolicy` while Android's platform HAL handles echo cancellation.
  - Preserved Google Phone / Telecom's active `communicationDevice` in `SipAudioRouter.reclaimVoipCapture()`, skipped blind 4-second audio-path rebuilds & `MODE_IN_CALL` fighting in `SipCallDelegate` for `SYSTEM_DIALER` calls, added Bluetooth route-change re-bridging in `SipConnection`, and added clean fallback when `TYPE_BLE_HEADSET` lacks a bidirectional communication device.
- **Eliminated Mid-Call Drops & Registration Flapping:**
  - Protected active calls in `SipEngine.handleIpChange()` via `NetworkReconnectPolicy` (`REREGISTER_ACCOUNTS_ONLY`): when any call is live (`callMap.isNotEmpty()`), PJSIP no longer executes `ep.handleIpChange(restartListener = true)` or `forceAudioDevicesForCall()` mid-call (which restarted SIP UDP/TCP/TLS listeners and audio capture behind active dialogs).
  - Updated `SipService` `NetworkCallback` (`NetworkReconnectPolicy.decideOnAvailable`) so errored/unregistered secondary accounts on an unchanged network never trigger active-call `handleIpChange()` or tear down healthy registrations/sockets.
  - Fixed `SipEngine.updateGlobalNatSettings()` cold-start `null != ""` normalization mismatch and added active-call guards across `updateGlobalNatSettings()`, `updatePowerAndPushSettings()`, and non-forced Doze heartbeat refreshes.
  - Restored upfront Telecom `CAPABILITY_HOLD | CAPABILITY_SUPPORT_HOLD` in `SipConnectionService` and updated `SipCallDelegate` to call `conn.markConfirmedWithHold()` on confirmation.

## Checks
- `./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug` (69/69 unit tests across 10 suites, including `NetworkReconnectPolicyTest`)
