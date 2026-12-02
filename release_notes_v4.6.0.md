# Voxa 4.6.0 — Calls show as Voxa, and lock-screen alerts stop vanishing

Three fixes, no changes to the audio path or the SIP engine.

## Google Phone shows Voxa, not your carrier

When the Google Phone integration was on, the app re-registered its calling account on every
service start — and registered the account by unregistering it first. Unregistering drops the
account's enabled state *and* your "default calling account" choice, so the Phone app fell back
to the SIM and labelled calls with your carrier's name. Registration now never unregisters the
handle it is about to register; only a handle from the *other* integration mode is removed when
you switch modes.

The integration screen also asks for the phone-state permission it needs to read that default,
instead of leaving the "your SIM is still the default" warning silently unavailable.

If it still shows the carrier name after this update: Android keeps the default account in
Settings › Apps › Default apps › Calling account (or Phone app › Settings › Calling accounts).
Pick Voxa there once; nothing in the app can change that setting for you, and it will now stay
picked.

## Lock-screen call alerts

Android 14 and newer can revoke the "Full screen notifications" access on their own, for example
after an app update. Settings now re-reads that state every time the screen opens, says "Off
right now" in plain words when it has been revoked, and takes you straight to the Android toggle.
The incoming-call notification no longer depends on the grant: it still posts and still rings, and
the system shows a heads-up instead of taking over the lock screen.

## Less generated-looking chrome

- The sparkle icon is gone from the navigation bar, the menu and Settings; "features" uses a grid
  icon instead.
- The decorative coloured dots next to account names and feature states are gone — the words
  beside them already say the same thing, and the dots were unreadable noise at small sizes.
- The drawer button in the navigation dock is a plain "More options" control.
- Feature badges and the footer now say 4.6.0, and the feature list names this release's fixes.

## Verification

- `./gradlew :app:testDebugUnitTest` — 54 tests, 0 failures (4 new: phone-account registration
  never unregisters itself, mode switches retire only the other handle, the account is always
  labelled "Voxa", and a revoked full-screen grant is reported on API 34+).
- `./gradlew :app:assembleDebug :app:assembleRelease` — both APKs build and are signed.

Not verified: no device on this machine, so the calling-account label and the lock-screen alert
were not exercised on a real call.
