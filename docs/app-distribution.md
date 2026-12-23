# Test builds (Firebase App Distribution)

The **App Distribution** workflow (`.github/workflows/app-distribution.yml`) builds release builds of the Android
and iOS apps and sends them to testers through Firebase App Distribution. It only runs when started by hand:
GitHub → Actions → **App Distribution** → **Run workflow**, then pick:

| Input | Meaning |
| --- | --- |
| platform | `both`, `android` or `ios` |
| groups | tester group aliases, comma-separated (default `testers`); leave empty to upload without inviting anyone |
| release_notes | what to test; the branch, commit and run number are added below it |

Testers get an email with a link. Android testers install the APK straight away. iOS testers can only install on
a device registered in the Apple Developer account (see [iOS devices](#ios-devices)).

The repository is public, so run logs are public too. The workflow masks the Firebase app and project IDs, picks
testers by group alias only, and doesn't keep the APK or IPA as run artifacts. Never type tester emails into the
run form.

## One-time setup

### Firebase

1. Firebase console → **App Distribution** → **Get started** (this accepts the terms; the API alone isn't enough).
2. **Testers & Groups** → add a group with the alias `testers` and add testers to it.
3. Service account: `app-distribution-ci@<project-id>.iam.gserviceaccount.com` already exists with the
   **Firebase App Distribution Admin** role and nothing else. Its JSON key goes in the secret below. To replace a key:
   `gcloud iam service-accounts keys create key.json --iam-account=app-distribution-ci@<project-id>.iam.gserviceaccount.com`,
   then delete the old one in Google Cloud → IAM → Service accounts.

### Apple (iOS only)

App Store Connect → Users and Access → Integrations → **App Store Connect API** → generate a key with the
**Admin** role. Admin lets Xcode use cloud-managed distribution certificates and create the ad hoc profile, so
no certificate or profile needs to be stored in GitHub. Download the `.p8` (you can only download it once) and
note the Key ID and Issuer ID.

### GitHub secrets

Settings → Secrets and variables → Actions → New repository secret.

| Secret | Value | Needed for |
| --- | --- | --- |
| `FIREBASE_APP_DISTRIBUTION_SA_JSON` | contents of the service account JSON key (not base64) | both |
| `GOOGLE_SERVICES_JSON_BASE64` | `base64 -i app/google-services.json` | Android |
| `RELEASE_KEYSTORE_BASE64`, `RELEASE_KEYSTORE_PASSWORD`, `RELEASE_KEY_ALIAS`, `RELEASE_KEY_PASSWORD` | upload key (same as the Android build workflow) | Android, optional |
| `GOOGLE_SERVICE_INFO_PLIST_BASE64` | `base64 -i iosApp/iosApp/GoogleService-Info.plist` | iOS |
| `ASC_KEY_ID`, `ASC_ISSUER_ID` | from the App Store Connect API key | iOS |
| `ASC_KEY_P8_BASE64` | `base64 -i AuthKey_XXXXXXXXXX.p8` | iOS |

Without the keystore secrets the APK is signed with a throwaway debug key. It installs, but each run has a
different key, so testers must uninstall before the next build, and it can't update a Play install.

From a terminal with the GitHub CLI: `gh secret set FIREBASE_APP_DISTRIBUTION_SA_JSON < key.json`,
`base64 -i app/google-services.json | gh secret set GOOGLE_SERVICES_JSON_BASE64`, and so on.

## iOS devices

Ad hoc builds only install on registered devices. When you add an iOS tester, App Distribution asks them to
register their device and emails you the UDID (or use App Distribution → Testers → **Export Apple UDIDs**).
Add the devices in the Apple Developer account (Certificates, IDs & Profiles → Devices), then run the workflow
again: automatic signing makes a fresh ad hoc profile that includes every registered device.

## Version numbers

Builds use the versions in the project (`versionName`/`versionCode` in `app/build.gradle.kts`,
`MARKETING_VERSION`/`CURRENT_PROJECT_VERSION` in the Xcode project). Testers see each run as a separate
release with its notes even when the numbers don't change. Raise them when you want testers to see a new version.
