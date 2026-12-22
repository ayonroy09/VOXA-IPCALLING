# Voxa Bug Tracker (v4.8.0)

## Resolved (v4.8.0 Incoming Background Mic SecurityException, Ringing Watchdog & Telecom Lag)
- [x] Android 14/15 `SecurityException` denying `startForeground(..., 132)` (`PHONE_CALL | MICROPHONE`) on incoming Google Phone calls answered while Voxa was backgrounded (leaving `SipService` stuck at `type=4` so AudioFlinger zeroed `0:Android JNI`, `VOICE_COMMUNICATION`, `MIC`, `VOICE_RECOGNITION`, and `CAMCORDER` to `peak=0` while `remote=33`) → added invisible 1×1 `CallMicGateActivity` (`Theme.Voxa.InvisibleGate`, direct launch + `300 ms` silent `fullScreenIntent` fallback, max 2/call) to grant `PROCESS_STATE_TOP` briefly, promote `4 -> 132`, and reopen PJSIP capture; kept incoming ringing on `TYPE_PHONE_CALL (4)` only and throttled repeated `SecurityException` logs
- [x] `SipCallDelegate.audioWatchdog` starting at `EARLY (180 Ringing)` and fighting `MODE_RINGTONE (1)` 5 times + running `MIC RECLAIM #1` before Answer → restricted watchdog to `CONFIRMED` only
- [x] `TelecomHelper` double-registering `57 ms` apart (`09:05:45.857` & `09:05:45.914`) when `getPhoneAccount()` returned `null` during async Telecom persistence → added `5 s` in-memory lag window (`PhoneAccountRegistrationPolicy.shouldSkipRegistration()`)

## Resolved (v4.7.9 Live-Log Probe Inversion, Double-Label Telecom & Direct-Call Lock-Screen Hardening)
- [x] `SipEngine.probeCallAudioLevels()` & `SipCallDelegate` media dump reading inverted PJSUA2 signal-level directions (`captureMedia.rxLevel` & `audio.txLevel` both measured the **remote caller's voice**, showing identical `23/23, 32/32, 19/19, 21/21, 29/29, 1/1, 23/23` even after detaching `captureMedia`, falsely tripping mic rebuilds/hijacks during remote pauses) → swapped to `captureMedia.txLevel` (mic), `audio.rxLevel` (outgoing RTP), and `audio.txLevel` (remote RX)
- [x] `MicHealthPolicy` thresholds calibrated assuming `0..255` instead of PJSUA2's real `0..100%` scale + `MIC HEALTH` sampling `105 ms` after `MIC REBUILD` → recalibrated (`DEAD_FLOOR_MAX = 7L`, `SPEECH_PROVEN_MIN = 16L`, `CAPTURE_ALIVE_MIN = 25L`) and added `POST_REPAIR_SETTLE_MS = 2_200L` (`isInRepairSettleWindow()`)
- [x] `LiveCapturePort` defaulting to `MIC` and failing to rotate when a dead source emitted `peak=246` noise (`isZeroAmplitudeChunk()` used `-1..1`), plus `PJ_EINVAL (70004)` on hangup `stopTransmit` → put `VOICE_COMMUNICATION` first, raised noise-floor threshold to `300` (`SPEECH_PEAK_LOG_THRESHOLD = 900`), reset `livePeakLogged` on rotation, and guarded `stopInAppCaptureFallback()` on active target call media
- [x] `TelecomHelper` double-wrapping `"Voxa (Voxa (Ayon Roy))"` and double-registering `44 ms` apart at startup (`18:40:08.145` & `18:40:08.189`) → routed through `registerPhoneAccountResolved()`, made `phoneAccountLabel()` idempotent, cached `lastRegisteredKey`, and logged mismatch reasons
- [x] Direct Mode screen-lock hardening gaps (`WifiLock`, pre-dial `prepareForCallAudio()`, guarded `showCallNotificationStatic()` `nm.notify()`, `SipService.onTimeout()` logging) and `SipAudioRouter.reclaimVoipCapture()` passive BT check → hardened & aligned (awaiting physical-device confirmation / Direct Mode log if OEM killer or RTP timeout still disconnects)

## Resolved (v4.7.8 Google Dialer "Ask Every Time" Reset & Deep TX Audio Recovery)
- [x] Google Dialer *"Ask every time"* SIM/account preference switching back to default SIM after background service wakes → made `TelecomHelper.registerPhoneAccount()` idempotent via live `getPhoneAccount()` comparison (`PhoneAccountRegistrationPolicy.isRegistrationUnchanged()`), guarded `unregisterPhoneAccount()` so it only fires if the handle exists, unified `resolveAccountIdentity()` across `VoxaApplication`/`SipService`/`SipViewModel`/`CallIntegrationSettingsScreen`, fixed `SipViewModel.setSyncSystemCallLog()` stale `DISABLED` default, and added `TelecomHelper.ensureInitialized()` for cold-start `SipConnectionService`
- [x] `SipService.observeCallState()` and `prepareCallAudioPath()` bypassing `promoteCallAudioForegroundNow(reopenCallAudioIfPromoted = true)` (leaving PJSIP capturing on a pre-promotion `AudioRecord` silenced by Android after `4 -> 132` upgrade) + premature pre-return `ensureActiveCallForegroundNow()` inside `SipConnectionService.onCreateOutgoingConnection()` → unified all active-call FGS promotions to reopen audio whenever `TYPE_MICROPHONE` is newly acquired + added `+350 ms` post-`CONFIRMED` settle check
- [x] Unproven `16..35` dead-HAL capture floor (`capture=26, outgoing=26`), passive paired-BT/watch false-blocking in `isBluetoothConnected()`, missing `150 ms` settle delay after `setCommunicationDevice()` before `adm.setCaptureDev(-1)`, and slow `LiveCapturePort` source rotation → fixed with `micProvenAlive`-gated `isMicAlive`, `isBluetoothCommunicationActive()`, async route settle delay, and `300 ms` `LiveCapturePort` source rotation windows

## Resolved (v4.7.7 Dead-Mic Noise Blip, Telecom Promotion Order & Multi-Source Fallback)
- [x] `MicHealthPolicy.isMicAlive()` treating `capture=7, outgoing=7` dead-mic resampler/DC blips amidst zeros as recovered audio (resetting `micSilentSamples` and locking `micProvenAlive = true`) and `v4.7.6` blocking dead-mic earpiece reroute on Google Phone calls → added `DEAD_FLOOR_MAX = 15L` + `SPEECH_PROVEN_MIN = 40L` (`shouldProveMicAlive()`), tightened `SILENT_SAMPLES_BEFORE_REPAIR = 3`, polled `1.4s` until speech proven, and allowed `v4.6.1`-style earpiece `MODE_NORMAL` + `communicationDevice` recovery on `SYSTEM_DIALER` calls only when `micDead && !onSpeakerOrBluetooth`
- [x] `SipCallDelegate` calling `SipService.ensureActiveCallForegroundNow()` & `forceAudioDevicesForCall()` before `conn.markConfirmedWithHold()` (`setActive()`) + missing capture reopen after delayed `4 -> 132` FGS promotion + silent `SipService`/`SipAudioRouter` diagnostics → ordered `markConfirmedWithHold()` first on `CONFIRMED`, added `onCallAudioStateChanged` foreground retry with audio reopen, and mirrored FGS/audio-route logs to `SipLogger`
- [x] `LiveCapturePort` hardcoded to `MediaRecorder.AudioSource.VOICE_COMMUNICATION` even when PJSIP's dead stream holds that source → wired `CaptureSourcePolicy` rotation (`MIC` → `VOICE_COMMUNICATION` → `VOICE_RECOGNITION` → `CAMCORDER`) with `LivePcm.isZeroAmplitudeChunk()` monitoring

## Resolved (v4.7.6 Forensic Regression Recovery)
- [x] Corrupted `ForegroundServiceTypes` bitmasks (`TYPE_PHONE_CALL = 16` [`CONNECTED_DEVICE`] instead of `4`; `TYPE_DATA_SYNC = 4096` instead of `1`) causing `IllegalArgumentException` on every API 34+ call promotion (`stopSelf()` / dropped `TYPE_MICROPHONE` leaving background `AudioRecord` silenced by OS) → fixed to real `ServiceInfo` bitmasks (`1`, `4`, `128`, `1073741824`) with `activeCallFallbackType()` (`4`) and synchronous `SipService.ensureActiveCallForegroundNow()` promotion before opening capture
- [x] `SipService.onCreate()` calling `startForeground()` unconditionally before background `startService()` wakes (boot/keepalive) and double-registering accounts at startup before NAT/audio/battery flows settled → guarded via `pendingBackgroundStart`, `startKeepAliveFromBackground()`, initial settings seeding before `registerAccountsFromDataStore()`, and active-call suppression in `scheduleExponentialRetry()`
- [x] `MicHealthPolicy` + `SipCallDelegate` + `SipAudioRouter` treating quiet listening pauses (`capture=1..59, outgoing > 0`) as dead mic and clearing Google Phone's `communicationDevice` mid-call → restored non-destructive `isMicAlive`, protected `isSystemDialerManaged` routing from `clearCommunicationDevice()`/`shouldPickCommunicationDevice()` and unnecessary 4s rebuilds, added `disconnectCleanedUp` single-shot disconnect guard
- [x] `SipConnectionService` & `SipEngine` dial/teardown races (`beginPendingDial()` after `prepareForCallAudio`, redundant `SipService.start()` / triple `addAccount()`, missing `engineGeneration` bump on self-heal, unsynchronized `PjsipThread` start/stop, NAT/push re-adds during pending Telecom dials, `LiveCapturePort.stop()` thread join inside `pjsipLock`) → resolved

## Resolved (v4.7.1 Google Phone Audio & Call-Drop Hotfix)
- [x] `SipService` downgrading incoming FGS type to `TYPE_PHONE_CALL` only (stripping `TYPE_MICROPHONE` on API 34+ before `CONFIRMED`) + missing `prepareForCallAudio()` in `SipConnection.onAnswer()`/`onUnhold()` → preserved `activeCallType()` throughout incoming/ringing and Telecom answer/resume
- [x] `v4.7.0` forcing PJSIP WebRTC software EC/NS (`setEcOptions(128, 200)`) on every call via `globalEcEnabled`/`globalNsEnabled = true` defaults, stacking on Android HAL AEC and silencing TX speech → moved software EC/NS keys (`software_ec_enabled`, `software_ns_enabled`) back to `false` by default (matching v4.6.1 platform HAL handling)
- [x] `SipEngine.handleIpChange()` restarting PJSIP listeners (`restartListener = true`) and reopening audio devices while calls were active, plus `SipService` `NetworkCallback` triggering `handleIpChange`/`reconnectOnNetworkChange` for errored secondary accounts on unchanged networks and `updateGlobalNatSettings()` cold-start `null != ""` account wipe → fixed via `NetworkReconnectPolicy`, normalized NAT state + active-call guards, and Doze heartbeat active-call guard
- [x] Telecom `CAPABILITY_HOLD | CAPABILITY_SUPPORT_HOLD` omitted upfront & missing `markConfirmedWithHold()` in `SipCallDelegate` + `SipAudioRouter` `clearCommunicationDevice()` / `TYPE_BLE_HEADSET` fallback & `SipCallDelegate` blind 4s rebuild fighting Google Phone routing → fixed

## Resolved (v4.7.0 Routine Audit)
- [x] `SipEngine` account re-add / remove race (`h.post` self-deleting newly added account) → serialized unified `removeAccountOnPjsipThread()` under `pjsipLock`, plus `engineGeneration` `init()`/`destroy()` guard
- [x] Global echo-cancellation & noise-suppression toggles ignored when account flags defaulted `false` → resolved via `EchoControl.resolveAudioProcessing()`, uint8 codec priority bounds in `EchoControl.resolveCodecPriority()`
- [x] Call recording creating premature empty WAV files before `CONFIRMED` & missing live capture-port recording → deferred until `CONFIRMED` and tapped `liveCapturePort` when active; added `internal_recordings` `FileProvider` path in `file_paths.xml`
- [x] `DeviceUtil` `"nox"` substring falsely matching Samsung `"knox"` → token-safe `matchesEmulatorMarkers()`
- [x] Bluetooth LE headset detection missing in audio routing (`AudioDeviceInfo.TYPE_BLE_HEADSET`) → supported on API 31+ in `SipAudioRouter` and `SipViewModel`
- [x] UnifiedPush distributor discovery blocked on Android 11+ (`<queries>` missing) & broadcast missing target package/token validation → `<queries>` added in manifest, `SipPushManager`/`VoxaPushReceiver` hardened
- [x] Telecom edge races: `VoxaCallRedirectionService` targeting `SELF_MANAGED` handle, `SipConnectionService` hold before confirmed & cold-start account readiness, `CallChooserActivity` config rotation state loss → fixed
- [x] `SipServiceNotification` hiding confirmed calls during DND & reusing PendingIntent `requestCode` → fixed; suppressed duplicate Voxa missed-call notification when Google Phone logs call
- [x] Non-atomic DataStore edits, `ContactsRepository` `init` `runBlocking` + 6-digit suffix shadowing exact match, `CryptoHelper` KeyStore race, `SipLogger` unsynchronized date format → fixed
- [x] `CallScreen` missing Hold button & timer resetting on rotation → added Hold/Resume control and `startedAtMs` timer derivation; fixed `ObsidianColors.onPrimary`, `VoxaTheme` state reset on theme change, `NonObservableLocale` lint error in `RecordingsScreen`, and Soft Dial token alignment across `DialpadStyleScreen`/`ContactsScreen` and remaining screens
- [x] Update `UpdateChecker.kt` GitHub repository URL before public release → verified pointing to `ayonroy09/VOXA-IPCALLING`

## Previously Resolved (v4.0.0–v4.6.1)
- [x] Push setup required manual pn-provider/pn-param/pn-prid entry → UnifiedPush auto-binds at service start; raw fields tucked behind Settings "Advanced" expander
- [x] Features screen lacked live status indicators → Google Phone + encryption cards show real state from VM flows
- [x] Last redundant `.toInt()` compiler warning (`SipCallDelegate.kt`) → fixed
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
- [x] P0 one-way audio on Google Phone calls (`ForegroundServiceTypes.activeCallType()` = `phoneCall | microphone`, demote to `specialUse` / `dataSync` when idle)
- [x] Incoming-call fail-safe (`IncomingCallFallbackPolicy` + `TelecomHelper.reportIncomingCall` boolean result)
- [x] Duplicate Voxa UI during system-dialer calls (`ActiveInPhoneAppPill`)

## Open / Hardware Verification Needed
- [ ] Verify live idle battery stats (`dumpsys batterystats com.voxa.sip`), Bluetooth LE routing, Hold/Resume signaling, and Google Phone caller label on a physical Android device
- [ ] Trigger `.github/workflows/release.yml` (`workflow_dispatch`) to sign and publish `Voxa-v4.7.0.apk` with repository release signing secrets
