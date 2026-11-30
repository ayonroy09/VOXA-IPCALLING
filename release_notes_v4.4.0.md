# Voxa 4.4.0 — the "Signal" redesign

This release rebuilds the interface on a real design system and folds in the crash fix that
4.3.1 was carrying on its own: **4.3.1 is not being shipped.**

## A design system, not a skin

- **New token layer** — `ui/theme/VoxaTokens.kt` defines spacing (4/8 px scale), five radius
  steps, three elevation levels, motion durations and the whole accent palette in one place.
  Screens read colour from `MaterialTheme` and size from the tokens, so a hue or step can be
  changed once and the app follows.
- **New palette** — Google-dialer blue is gone. Voxa now runs on warm ink neutrals with a
  single **jade** accent (`#0B7A5B` light, `#5FE3B0` dark) that means "live and actionable",
  amber for hold, coral for end. Body text and controls were checked for contrast (≥ 4.5:1
  text, ≥ 3:1 controls) on the surfaces they sit on.
- **New type scale** — display sizes up to 52/40 sp with tighter tracking, so call names and
  the dialled number read at a glance; letter spacing opened up on dialpad letters.
- **Light and dark stay in step** — both schemes are generated from the same token values.
  The status greens ("connected/encrypted" and "media-only encryption") ship as light/dark
  pairs resolved per surface, so those labels keep ≥ 4.5:1 contrast in the light, dark and
  both glass themes instead of turning into near-invisible text on white.

## Dialpad

- Keys are **wide squircle tiles** with large tabular numerals and a spaced letter row, instead
  of flat circles: easier to hit with a thumb and easier to read number-by-number.
- The call action is a **full-width labelled Call bar** in the accent colour, not a bare circle.
- The dialpad, ring and grid styles all share the same tokens, so none of them drifts.

## Navigation

- The dock now **labels all three tabs** — Recents, Keypad, Contacts — with icons above the
  labels, and the active tab is a jade capsule that slides with the pager.
- A detached round **menu key** keeps the dock's hierarchy clear; the dock is 62 dp tall and
  each tab is a 52 dp target.

## Same release: the crash fix

The "random crashes / app closing by itself" reports after 4.3.0 are fixed here. The database
upgrade from version 2 to 3 never created the `contacts` table, so Room refused to open the
database and the app died on the first database access at launch.

- The 2→3 migration creates (and, if only a half-built copy exists, rebuilds) `contacts`.
- The database is bumped to **version 4** with `MIGRATION_3_4`, so phones already stamped at an
  unrepairable version 3 are repaired rather than crashing.
- Every entity's `CREATE TABLE` DDL now lives in `MigrationDdl`, which a unit test compares
  against the exported schema.
- The contact type converter is total, repository reads return empty instead of killing the
  process, a corrupt DataStore file gets a `ReplaceFileCorruptionHandler`, and two
  `adm.enumDev2()` reads no longer touch a PJSIP vector the GC could free first.

## Install

`app-release.apk` (signed) or `app-debug.apk`. Upgrading from 4.3.0 keeps your accounts, call
log and contacts; the repair migration runs once on first launch.

## Notes

- No call-audio, SIP or battery behaviour changed in this release beyond the `enumDev2()`
  lifetime fix above — the mutable invariants (`pjsipLock`, mandatory-SRTP fail-closed, zero
  idle wake locks, no polling loops) are intact.
- Not verified on a physical device in this run: visual layout, and the 4.3.0 → 4.4.0 upgrade
  path. The unit suite and both APK builds are green.
