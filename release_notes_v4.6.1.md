# Voxa 4.6.1

## Google Phone shows Voxa again

- **One call instead of two.** In the redirect mode, dialling from Google Phone used to cancel
  the SIM call and then open a separate call inside Voxa. Telecom therefore kept its own
  SIM-labelled call alive while Voxa placed a second one. Voxa now redirects that single call
  to its own calling account (`VoxaCallRedirectionService.redirectToVoxa`, `redirectCall(uri,
  handle, true)`), so there is one call in the log and one owner of its label. If a device's
  Telecom refuses the redirect, Voxa falls back to the previous cancel-and-dial path instead of
  dropping the call.
- **`tel:` is advertised.** Both calling accounts now list `tel:` among their supported URI
  schemes (`TelecomHelper.registerPhoneAccount`). Without it a dialled number could not be
  routed to Voxa from the system dialer at all, which is how the SIM ended up owning the call.

## The remaining generated-looking decoration is gone

The `unslop-anything` detector was re-run against `app/src/main/java`:

| Before | After |
|---|---|
| 23 findings — 12 unvirtualized-list, 9 status-dot, 1 nested-cards, 1 icon-tile | 12 findings — all unvirtualized-list |

- Registration state is a labelled icon (`RegistrationStateIcon`) with a `contentDescription`,
  not an unlabelled coloured dot: the dot carried a colour and no meaning for a screen reader.
- The features hero card is a plain surface: no gradient wash, no pill badge, no all-caps
  version chip.
- The theme preview draws a time and three nav icons instead of three coloured dots.
- Menu rows lost their rounded icon tiles.
- The warning inside the Google Phone screen is a tinted panel, not a card inside a card.

The 12 remaining findings are dialpad rows and short settings groups — fixed-size lists where a
plain `Column` is the correct control, not a scrolling list.

## Checks

`./gradlew :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease` — see the run log for
this release. Not verified: a real call through Google Phone (no device here), so the on-screen
label is unconfirmed on hardware.
