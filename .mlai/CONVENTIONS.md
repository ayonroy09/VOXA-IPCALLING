# Conventions

## Guards (added after a mistake repeated)
- Report a test, build or fix as passing only after running it in the same task; quote the command and its result, and write "Not verified:" otherwise.
- Before finishing, stop the servers and background commands you started; long-lived work goes in a job or the preview.
- Make the final message self-contained: what changed, how it was checked and what is open; do not point to earlier messages.
- UI text colours come from the theme, never a fixed hex: a hue that reaches 4.5:1 on the light paper (e.g. jade `#0B7A5B`) is unreadable on the night surfaces, so status colours live as light/dark pairs in `VoxaSignal` and are resolved per surface (`VoxaEmerald`, `VoxaTeal`, `ForestGreen` are composable getters). Check any new pair against `#F4F6F1`, `#FFFFFF`, `#080C0A` and `#1B2521` before shipping.
- README, release notes and in-app copy must match the code: count the actual tokens (radius/shadow/type steps), quote the real touch-target sizes, and name the real status roles. Do not write "every screen uses tokens" while literals remain.

## Release process (established v4.1)
- Releases are published with `gh release create v<X.Y.Z> --repo ayonroy09/VOXA-IPCALLING --target <commit-sha> --title "Voxa <version>" --notes-file <file> <apk assets>`, attaching both `app-debug.apk` and `app-release.apk` from `app/build/outputs/apk/`.
- The origin URL may still be the old name `ayonroy09/read-handoff-bug-tracking-further` (GitHub redirects after rename); use the new name for gh calls.
- Verify after publishing: `gh release view <tag> --json name,isDraft,assets` and fetch README.md from the default branch to confirm the version headline is live.
- `.github/workflows/test.yml` runs the unit tests on every push; check the run for the pushed SHA (`gh run list --repo ayonroy09/VOXA-IPCALLING`) before calling a push verified.
