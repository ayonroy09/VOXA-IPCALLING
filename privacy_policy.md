# VOXA Privacy Policy

**Last updated: December 2026 — applies to Voxa 4.7.0 and later**

## Summary

VOXA is a SIP (VoIP) calling app that works with your existing internet calling service. Voxa has **no accounts, no sign-in, no advertising, no analytics and no tracking**. Your SIP credentials and call history never leave your device except in the specific cases described below.

## Information Collection

Voxa itself does not collect, transmit or sell any personal information. There is no Voxa server. All user data lives locally on your device:

- **SIP account credentials** (server, username, password, transport settings) are stored on-device and encrypted with Android's hardware-backed Keystore (AES-256-GCM).
- **Call log** is stored in a local, private app database on your device and is capped at 500 entries. It is never uploaded anywhere.
- **Call recordings** created manually or automatically are saved locally on your device inside private/user Recordings folders and only leave your device if you explicitly tap Share.
- **Settings and preferences** are stored in private on-device storage.

## Permissions

Voxa requests the following Android permissions, only for the feature they belong to:

- **Microphone:** to capture your voice during calls.
- **Contacts:** to look up and display names for SIP numbers on the dialpad and in the call log.
- **Phone / call management (MANAGE_OWN_CALLS, CALL_PHONE, READ_PHONE_STATE):** to register Voxa as a Calling Account so your phone's default Phone app (for example Google Phone) can ring and display Voxa calls.
- **Nearby audio devices (Bluetooth):** to route call audio to your Bluetooth headset.
- **Notifications:** to show incoming-call, ongoing-call and missed-call notifications.
- **Boot completed:** to restore the background service after a restart so incoming calls ring.

You can revoke any permission in Android settings; the related feature will stop working but nothing else changes.

## What Leaves Your Device (and where)

Voxa sends data only to the services you configure or use explicitly:

1. **Your SIP/VoIP provider:** registration and call traffic (SIP/RTP), including your SIP credentials, which are required for your provider to authenticate you. This is the core function of the app.
2. **Balance check (optional, off until you use it):** when you ask Voxa to fetch your prepaid balance, your SIP username and password are sent over HTTPS **only** to your provider's known balance API endpoints, or to a custom `https://` address you configure yourself. Voxa refuses to send credentials anywhere else.
3. **Push-to-wake (optional):** if you enable push, Voxa tells your SIP proxy to wake the app for incoming calls. Depending on your setup, a push token may be handled by the UnifiedPush distributor app you installed on your device. Voxa does not operate any push server.
4. **Update check:** Voxa queries the public GitHub releases API (`api.github.com/repos/ayonroy09/VOXA-IPCALLING`) to tell you when a new version is available. GitHub sees your IP address as with any web request. No other data is sent.
5. **Google Phone / Android Telecom integration (experimental, off by default):** when you turn it on, call details (such as the remote SIP address) are shared with Android's Telecom stack and your default Phone app so they can ring and display the call. That processing is covered by Google's privacy policy, not this one.

## Call Log Sync

If you enable "sync to system call log" in settings, Voxa writes call entries to your device's standard phone call log, which is managed by Android and your Phone app.

## Emergency Calls

Voxa is an internet calling app. It does not replace your mobile network, and it cannot reliably place emergency calls. Voxa's call redirection feature always passes emergency numbers to your phone's normal dialer untouched.

## Data Security

SIP secrets are encrypted on-device using Android Keystore (AES-256-GCM). Encrypted backups you export from Voxa are protected with a passphrase (PBKDF2 + AES-256-GCM). Keep your passphrase safe: without it, a backup cannot be decrypted by anyone, including Voxa.

## Your Choices

- Delete an account in Voxa to remove its credentials and history from the device.
- Clear the in-app call log at any time, or disable system call-log sync in settings.
- Uninstalling Voxa removes all locally stored data.

## Changes to This Policy

This policy applies to Voxa 4.7.0 and later. If data practices change in a future version, the revised date above will reflect when the policy was last updated.
