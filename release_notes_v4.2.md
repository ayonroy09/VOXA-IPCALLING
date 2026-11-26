# Voxa 4.2.0

A big Contacts & usability update, with several features ported from and inspired by [IPDial](https://github.com/nazimunaeem/IPDial) (v1.2.2 → v2.0.0) by [@nazimunaeem](https://github.com/nazimunaeem) — thank you for open-sourcing.

## New

- **Redesigned Contacts tab** — clean contact rows with avatar, name and one-tap dial button; multi-number contacts expand inline into a card.
- **Dedicated Contact Details screen** — full contact view with photo, labeled phone numbers, copy / dialpad / SMS actions, auto-detected third-party calling apps (WhatsApp, Telegram, Google Meet, etc.), system Contacts editor integration, and confirmed in-app deletion.
- **Instant contact sync** — a real-time contact provider observer plus a sync on app resume, so newly added or edited contacts appear right away.
- **SMS & history quick actions** — send SMS directly from Contact Details, the call history long-press menu, and the call history detail dialog.
- **Live dialer preview** in Dialpad Style settings.

## Fixed

- Proximity-sensor wake lock during SIM calls.
- Removed unnecessary restricted permission prompts on launch.

## Upgrades & notes

- Google Phone (dialer) integration remains **experimental and off by default**; Direct Mode stays the recommended default.
- Version: 4.2.0 (versionCode 420). Debug and signed release APKs attached.
