# Test builds (Firebase App Distribution)

The **App Distribution** workflow (`.github/workflows/app-distribution.yml`) makes test builds of both apps:

- **Android:** a release APK, sent to testers through Firebase App Distribution.
- **iOS:** an unsigned IPA that testers sideload with their own free Apple ID ([iOS testers](#ios-testers)).

It only runs when started by hand:
GitHub → Actions → **App Distribution** → **Run workflow**, then pick:

| Input | Meaning |
| --- | --- |
| platform | `both`, `android` or `ios` |
| groups | Android tester group aliases, comma-separated (default `testers`); leave empty to upload without inviting anyone |
| release_notes | what to test; the branch, commit and run number are added below it |

Android testers get an email with a link and install the APK from it.

The repository is public, so run logs are public too. The workflow masks the Firebase app and project IDs, picks
testers by group alias only, and doesn't keep the APK as a run artifact. The iOS IPA *is* kept as a run artifact
for 7 days, so anyone signed in to GitHub who opens the run can download it. Never type tester emails into the
run form.

## One-time setup

### Firebase

1. Firebase console → **App Distribution** → **Get started** (this accepts the terms; the API alone isn't enough).
2. **Testers & Groups** → add a group with the alias `testers` and add testers to it.
3. Service account: `app-distribution-ci@<project-id>.iam.gserviceaccount.com` already exists with the
   **Firebase App Distribution Admin** role and nothing else. Its JSON key is in the secret below. To replace a key:
   `gcloud iam service-accounts keys create key.json --iam-account=app-distribution-ci@<project-id>.iam.gserviceaccount.com`,
   update the secret, then delete the old key in Google Cloud → IAM → Service accounts.

### GitHub secrets

Settings → Secrets and variables → Actions → New repository secret.

| Secret | Value | Status |
| --- | --- | --- |
| `FIREBASE_APP_DISTRIBUTION_SA_JSON` | contents of the service account JSON key (not base64) | set |
| `GOOGLE_SERVICES_JSON_BASE64` | `base64 -i app/google-services.json` | set |
| `RELEASE_KEYSTORE_BASE64`, `RELEASE_KEYSTORE_PASSWORD`, `RELEASE_KEY_ALIAS`, `RELEASE_KEY_PASSWORD` | upload key (same as the Android build workflow) | optional |
| `GOOGLE_SERVICE_INFO_PLIST_BASE64` | `base64 -i iosApp/iosApp/GoogleService-Info.plist` | set; iOS crash reports and published treks |

Without the keystore secrets the APK is signed with a throwaway debug key. It installs, but each run has a
different key, so testers must uninstall before the next build, and it can't update a Play install.

From a terminal: `base64 -i peakbud.jks | gh secret set RELEASE_KEYSTORE_BASE64`, then
`gh secret set RELEASE_KEYSTORE_PASSWORD` (and the alias and key password), which prompts for the value.

## iOS testers

Firebase App Distribution can't deliver iOS builds without the paid Apple Developer Program (ad hoc signing),
and PeakBud doesn't use it. Instead the workflow builds an **unsigned** IPA and each tester signs it with their
own free Apple ID when they install it.

To get a build: open the workflow run on GitHub (you need to be signed in), download the
`PeakBud-<version>-<build>-<commit>-unsigned` artifact from the bottom of the page, and unzip it. Then install
the `.ipa` with one of these:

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

## Version numbers

Builds use `versionName`/`versionCode` from `app/build.gradle.kts` and `MARKETING_VERSION`/`CURRENT_PROJECT_VERSION`
in the Xcode project. Android testers see each run as a separate release with its notes even when the numbers
don't change; iOS artifact names include the commit. Raise them when you want testers to see a new version.
