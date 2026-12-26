# Google Play Console checklist for `v0.9.0-alpha.2` (versionCode 11)

For the project owner, who uploads the bundle by hand. Nothing in this repository uploads to Google Play.

## 1. What changes on Google Play with this release

| | Previous Play upload (`v0.9.0-alpha.1`, versionCode 10) | This upload (`v0.9.0-alpha.2`, versionCode 11) |
| :--- | :--- | :--- |
| Edition | **Offline Complete** (Gradle flavor `voice`) | **Offline Complete** (Gradle flavor `voice`) |
| Application ID | `org.projectakshar.keyboard` | `org.projectakshar.keyboard` (in-place update) |
| `INTERNET` permission | absent | absent (CI-verified) |
| `RECORD_AUDIO` permission | declared | declared (unchanged) |
| `<queries>` visibility | none | `android.speech.RecognitionService` (Android 11+ package visibility for `SpeechRecognizer.createOnDeviceSpeechRecognizer` on English layouts only; zero new permissions) |
| Key changes | Shrota Nepali voice only | Shrota Nepali (all Nepali layouts incl. Romanized) + Android built-in on-device English voice typing (API 31+, zero cloud fallback), authentic Preeti Half-Shift layout, faster typing pipeline, default-off keypress popup, M3 Expressive polish |

## 2. Build the signed AAB (GitHub Actions -> `Prepare signed Google Play bundle`)

- Trigger `.github/workflows/play-aab.yml` on `main` with `edition = voice`.
- Verify the run passes unit tests, `permission_matrix.py`, `check_private_corpus.py`, and `jarsigner -verify`.
- Download `signed-play-bundle-voice` (`akshar-voice-<sha>.aab` + `SHA256SUMS.txt`) and verify SHA-256.

## 3. Upload in Google Play Console

- [ ] **Testing -> Closed testing -> Create new release** -> upload `akshar-voice-<sha>.aab`.
- [ ] Confirm version shows **`11 (0.9.0-alpha.2)`**, `RECORD_AUDIO` present, and `INTERNET` **absent**.
- [ ] Release name: `0.9.0-alpha.2 (11)`.
- [ ] Paste release notes ("What's new"):
  - `en-US`: [`fastlane/metadata/android/en-US/changelogs/11.txt`](../../fastlane/metadata/android/en-US/changelogs/11.txt)
  - `ne-NP`: [`fastlane/metadata/android/ne-NP/changelogs/11.txt`](../../fastlane/metadata/android/ne-NP/changelogs/11.txt)
- [ ] Update Store Listing full descriptions from [`store/google-play/en-US/full_description.txt`](../../store/google-play/en-US/full_description.txt) and [`store/google-play/ne-NP/full_description.txt`](../../store/google-play/ne-NP/full_description.txt) so they describe both Nepali (Shrota) and English (Android on-device) voice typing.
- [ ] Data safety: unchanged (**No data collected, No data shared** - zero `INTERNET` permission, strictly on-device recognition, no cloud fallback).
- [ ] Roll out to Closed testing.
