# Voxa 4.5.0 — Soft Dial

A full visual rebuild. No calling logic, audio path, PJSIP configuration or database
schema changed in this release; the work is the design system, the shell, Recents, the
dialpad and the call surfaces.

## The direction

Soft Dial is the low-pressure direction for everyday callers who have been burned by
technical hassle. One obvious call action, breathing room, and reassurance in plain
words instead of status telemetry.

- Warm paper `#F4F1EA`, ink `#2B2A26`, one forest accent `#2F6B4F`.
- Warm night `#14130F` / `#1C1A16` for dark mode instead of blue-grey or pure black.
- A 26 dp soft-key radius shared by the dialpad tiles, the call action, grouped cards
  and the navigation dock, so the interface reads as physical keys, not chips.
- Amber `#8A5A12` for unresolved states, brick coral `#B3302C` for end call and errors.

## What changed on screen

- **Recents opens on your line.** A single card states which account is on, whether it
  is ready in plain words, and carries one full-width action: "Call someone",
  "Fix the connection", or "Add an account". The encryption note appears only when
  SRTP is actually on — no invented security claim.
- **One accent, resolved per surface.** Hardcoded greens and per-screen hex values in
  the dialpad, call screen and incoming screen are gone; everything reads from
  `MaterialTheme` so light and dark both stay at contrast.
- **Soft keys that respond.** Dialpad keys scale to 0.95 over 120 ms on press. The call
  action is a 60 dp soft key and says "Call again" when it will redial the last number.
- **Calmer type.** Six-step scale, semibold displays with tight tracking, sentence-case
  section labels ("Favorites", "Most called") instead of tracked capitals in the accent.
- **Section rhythm.** Recents headings moved from accent-coloured uppercase labels to
  quiet muted titles, so the line card and the list rows carry the hierarchy.

## Contrast

Status colours keep light/dark pairs so they are readable on both surfaces:
emerald `#26664B` / `#7FD1A6`, teal `#1F5F66` / `#8FD6D2`, amber `#8A5A12` / `#F0C173`,
coral `#B3302C` / `#FF9A91`.

## Fixed during review of the redesign

- Status colours that were still fixed light-theme hues now resolve per surface:
  amber and coral (new `VoxaAmber` / `VoxaCoral` getters), and the Obsidian scheme's
  `error` no longer uses the 3:1 light coral on a night background.
- The favourite star, the record control and the decline affordance follow those pairs.
- The dialpad's "Call again" now actually places the call instead of only filling the
  field, and the line card no longer says "calls are encrypted" for optional SRTP.

## Unchanged on purpose

- The Google Phone / Android Telecom bridge stays **experimental**, off by default, and
  gated behind its own labelled row. Nothing in this release turns it on.
- The PJSIP 2.18 capture path, echo cancellation, one-microphone-source rule (D2),
  battery policy and Room schema are untouched.

## Checks

`./gradlew :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease --offline`
