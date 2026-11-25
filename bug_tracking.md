# Voxa Bug Tracker (v3.0.0)

## Resolved
- [x] Push setup required manual pn-provider/pn-param/pn-prid entry → UnifiedPush now auto-binds at service start; raw fields tucked behind Settings "Advanced" expander
- [x] Features screen lacked live status indicators → Google Phone + encryption cards show real state from VM flows
- [x] Last redundant `.toInt()` compiler warning (SipCallDelegate.kt) → fixed
- [x] Volume slider level consistency (track default phone call volume)
- [x] Peer-to-peer hangup propagation (immediate `callMap` cleanup + 3s teardown watchdog)
- [x] Contact avatar not showing on call screen & full-screen photo support
- [x] Full-screen photo hides avatar (redundancy), Ken Burns zoom animation, text visibility with shadow
- [x] "Add to contact" on long-press of unknown number in call history
- [x] Dual call / phantom incoming notification when dialing from Google Phone (`SYSTEM_DIALER` mode)
- [x] Google Phone showing SIM carrier/partner name instead of Voxa (fixed via `PhoneAccount` SIP address + `Connection.statusHints`)
- [x] Old handset icon in status bar notification (replaced `ic_notif_call.xml` with Voxa 3.0 monochrome silhouette)
- [x] Severe idle battery drain (`sndAutoCloseTime = 1`, zero idle wake locks, STUN off when ICE disabled, exponential retry backoff, deduplicated DataStore collectors)
- [x] Portrait dialpad / floating navigation pill overlap
- [x] P0 one-way audio on Google Phone calls (other side cannot hear you): FGS ran with `phoneCall` only — on Android 14+ that does not grant background mic capture, so Android silenced TX the moment the user answered from Google Phone. All promotions now use `ForegroundServiceTypes.activeCallType()` = `phoneCall | microphone` (API 30+), demote to `specialUse` (API 34+) / `dataSync` when idle; new `TX-PROBE` log at CONFIRMED catches a silent capture bridge within 2.5s. Covered by `ForegroundServiceTypesTest`.

## Resolved (this session)
- [x] Incoming-call fail-safe: `TelecomHelper.reportIncomingCall` now returns success and pre-checks the Calling Account via `IncomingCallFallbackPolicy`; `SipIncomingCallHandler` posts Voxa's own full-screen incoming notification when Telecom can't take the call; `SipConnectionService.onCreateIncomingConnectionFailed` falls back in-app instead of dropping the call (hangup only when no UI can render it). Covered by `IncomingCallFallbackPolicyTest`.
- [x] Duplicate Voxa UI during system-dialer calls: `CallOverlay` short-circuits to an "Active call in your Phone app" pill (`ActiveInPhoneAppPill`) when `isSystemDialerManaged`, so Google Phone owns ringing/answering/in-call UI exclusively.
- [x] `CallIntegrationSettingsScreen` gained a plain-English "How this works" explainer and a live Ready / Action-needed status badge.

## Open / Backlog
- [ ] Verify live idle battery stats (`dumpsys batterystats com.voxa.sip`) and Google Phone header on physical device
- [x] Clean up minor Kotlin compiler warnings in `AccountRepository.kt` and `SipEngine.kt`
- [ ] Update `UpdateChecker.kt` GitHub repository URL before public release
- [x] Run `:app:assembleRelease` with release keystore to verify R8/ProGuard shrinking (verified with a local debug keystore via STORE_FILE env; R8 shrank the APK from 25.9 MB debug to 6.7 MB release)
