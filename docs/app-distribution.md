# Test builds (Firebase App Distribution)

The **App Distribution** workflow (`.github/workflows/app-distribution.yml`) builds a release APK and sends it to
testers through Firebase App Distribution. It only runs when started by hand:
GitHub → Actions → **App Distribution** → **Run workflow**, then pick:

| Input | Meaning |
| --- | --- |
| groups | tester group aliases, comma-separated (default `testers`); leave empty to upload without inviting anyone |
| release_notes | what to test; the branch, commit and run number are added below it |

Testers get an email with a link and install the APK from it.

**Android only.** iOS tester builds (ad hoc or TestFlight) need the paid Apple Developer Program, and PeakBud
won't be on the App Store. On iOS, use the Simulator, or install on your own device from Xcode with a free
Personal Team (the install expires after 7 days).

The repository is public, so run logs are public too. The workflow masks the Firebase app and project IDs, picks
testers by group alias only, and doesn't keep the APK as a run artifact. Never type tester emails into the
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

Without the keystore secrets the APK is signed with a throwaway debug key. It installs, but each run has a
different key, so testers must uninstall before the next build, and it can't update a Play install.

From a terminal: `base64 -i peakbud.jks | gh secret set RELEASE_KEYSTORE_BASE64`, then
`gh secret set RELEASE_KEYSTORE_PASSWORD` (and the alias and key password), which prompts for the value.

## Version numbers

Builds use `versionName`/`versionCode` from `app/build.gradle.kts`. Testers see each run as a separate release
with its notes even when the numbers don't change. Raise them when you want testers to see a new version.
