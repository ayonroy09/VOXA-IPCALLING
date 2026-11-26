# Conventions

## Guards (added after a mistake repeated)
- Report a test, build or fix as passing only after running it in the same task; quote the command and its result, and write "Not verified:" otherwise.
- Before finishing, stop the servers and background commands you started; long-lived work goes in a job or the preview.
- Make the final message self-contained: what changed, how it was checked and what is open; do not point to earlier messages.

## Release process (established v4.1)
- Releases are published with `gh release create v<X.Y.Z> --repo ayonroy09/VOXA-IPCALLING --target <commit-sha> --title "Voxa <version>" --notes-file <file> <apk assets>`, attaching both `app-debug.apk` and `app-release.apk` from `app/build/outputs/apk/`.
- The origin URL may still be the old name `ayonroy09/read-handoff-bug-tracking-further` (GitHub redirects after rename); use the new name for gh calls.
- Verify after publishing: `gh release view <tag> --json name,isDraft,assets` and fetch README.md from the default branch to confirm the version headline is live.
