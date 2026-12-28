# Google Play Console checklist for `v0.9.0-alpha.3` (versionCode 12)

For the project owner, who uploads the bundle by hand. Nothing in this repository uploads to Google Play.

## 1. What changes on Google Play with this release

| | Previous Play upload (`v0.9.0-alpha.2`, versionCode 11) | This upload (`v0.9.0-alpha.3`, versionCode 12) |
| :--- | :--- | :--- |
| Edition | **Offline Complete** (Gradle flavor `voice`) | **Offline Complete** (Gradle flavor `voice`) |
| Application ID | `org.projectakshar.keyboard` | `org.projectakshar.keyboard` (in-place update) |
| `INTERNET` permission | absent | absent (CI-verified) |
| `RECORD_AUDIO` permission | declared | declared (unchanged) |
| `<queries>` visibility | `android.speech.RecognitionService` | `android.speech.RecognitionService` (unchanged) |
| Target / Min / Compile SDK | `36` / `26` / `36` | `36` / `26` / `37.1` (`targetSdk` & `minSdk` unchanged) |
| Key changes | On-device Nepali (Shrota) + English (Android on-device) voice, Preeti Half-Shift, typing perf, default-off popup | Genuine **Material 3 Expressive** redesign (`MaterialExpressiveTheme`, `SPEC_2025` dynamic colors, Akshar brand palette, expressive components across Onboarding/Settings/IME, 0 ms key-press blocking), **UI-thread typing-path mutex/`runBlocking` stall fix** across `NlpManager`/`AbstractEditorInstance`/`EditorInstance`, dead-code cleanup |

## 2. Build the signed AAB (GitHub Actions -> `Prepare signed Google Play bundle`)

- Trigger `.github/workflows/play-aab.yml` on `main` with `edition = voice`.
- Verify the run passes unit tests, `permission_matrix.py`, `check_private_corpus.py`, and `jarsigner -verify`.
- Download `signed-play-bundle-voice` (`akshar-voice-<sha>.aab` + `SHA256SUMS.txt`) and verify SHA-256.

## 3. Upload in Google Play Console

- [ ] **Testing -> Closed testing -> Create new release** -> upload `akshar-voice-<sha>.aab`.
- [ ] Confirm version shows **`12 (0.9.0-alpha.3)`**, `RECORD_AUDIO` present, and `INTERNET` **absent**.
- [ ] Release name: `0.9.0-alpha.3 (12)`.
- [ ] Paste release notes ("What's new"):
  - `en-US`: [`fastlane/metadata/android/en-US/changelogs/12.txt`](../../fastlane/metadata/android/en-US/changelogs/12.txt)
  - `ne-NP`: [`fastlane/metadata/android/ne-NP/changelogs/12.txt`](../../fastlane/metadata/android/ne-NP/changelogs/12.txt)
- [ ] Optionally refresh Store Listing full descriptions from [`store/google-play/en-US/full_description.txt`](../../store/google-play/en-US/full_description.txt) and [`store/google-play/ne-NP/full_description.txt`](../../store/google-play/ne-NP/full_description.txt).
- [ ] Data safety: unchanged (**No data collected, No data shared** - zero `INTERNET` permission, strictly on-device recognition, no cloud fallback).
- [ ] Roll out to Closed testing.
