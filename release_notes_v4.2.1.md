# Voxa 4.2.1

## New: Proximity Sensor setting (on/off)
- The proximity-sensor wake lock is no longer forced on. It now has its own **on/off switch in Settings** with a plain-English explanation of what it does: it turns the screen off when the phone is against your ear during a call and back on when you move the phone away.
- Turning it off stops Voxa from ever touching the proximity wake lock — useful if your screen kept going dark mid-call or you saw phantom touches near the sensor.
- The switch takes effect immediately, including during an active call.

## Everything from 4.2.0
- Redesigned Contacts tab (avatar rows, one-tap dial, inline multi-number expansion).
- New Contact Details screen (photo, labeled numbers, copy/dialpad/SMS, auto-detected WhatsApp/Telegram/Meet apps, system editor, confirmed in-app delete).
- Instant contact sync (live provider observer + sync on app resume).
- SMS quick actions in call-history menus.
- SIM-call proximity fix, fewer launch permission prompts, live dialer preview in Dialpad Style settings.
- Contacts redesign inspired by [IPDial](https://github.com/nazimunaeem/IPDial) (v1.2.2→v2.0.0) — credit to [@nazimunaeem](https://github.com/nazimunaeem).

## Verification
- `./gradlew :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease` — BUILD SUCCESSFUL, tests=37 failures=0.
