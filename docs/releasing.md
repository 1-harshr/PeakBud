# Releases

[GitHub Releases](https://github.com/1-harshr/PeakBud/releases) is where both apps are published. Each release has:

| File | For |
| --- | --- |
| `PeakBud.apk` | Android, signed with the upload key |
| `PeakBud-unsigned.ipa` | iPhone, to sideload |
| `SHA256SUMS.txt` | checksums of both |

The newest ones are always at `https://github.com/1-harshr/PeakBud/releases/latest/download/<file>`.

## Making a release

1. Raise the version and build number in `app/build.gradle.kts` and in the Xcode project. They must match.
2. Write what changed in `docs/releases/v<version>.md`.
3. Merge to `main`, then tag it: `git tag v1.3 && git push origin v1.3`.

The **Release** workflow (`.github/workflows/release.yml`) checks the versions, runs the unit tests, builds both apps
and publishes the release. If anything fails, nothing is published. It also keeps the bundle for Google Play as the
`play-bundle` artifact of the run for 7 days; uploading that to Play is done by hand.

Installs from Google Play are signed by Google, so the APK here can't update them, nor they it. Someone who wants to
switch has to uninstall first, which removes their downloaded areas.

For test builds that aren't releases, see [test builds](app-distribution.md).

## Installing on an iPhone

PeakBud isn't in the App Store, so the IPA is unsigned and you sign it with your own free Apple ID. Download
[PeakBud-unsigned.ipa](https://github.com/1-harshr/PeakBud/releases/latest/download/PeakBud-unsigned.ipa), then install it with one of these:

- **[AltStore](https://altstore.io)** (recommended). Install AltServer on a Mac or Windows PC, use it to put
  AltStore on the iPhone, then open the `.ipa` in AltStore. AltStore refreshes the app over Wi-Fi while
  AltServer runs on the same network, so it keeps working past 7 days.
- **[Sideloadly](https://sideloadly.io)** (Mac or Windows). Connect the iPhone, drop in the `.ipa`, sign in
  with the Apple ID. You redo this every 7 days.

The first time, on the iPhone: Settings → General → VPN & Device Management → trust your Apple ID, and turn on
Settings → Privacy & Security → **Developer Mode** (the phone restarts).

Limits that come from Apple's free accounts:

- The app stops opening 7 days after it was signed, unless it's refreshed (AltStore) or reinstalled.
- One Apple ID can have at most 3 sideloaded apps at a time (AltStore counts as one), and 10 new app IDs a week.
- Sideloading tools usually change the bundle ID, so each tester's install is separate from any other copy.
  Crash reports still arrive in Crashlytics.
