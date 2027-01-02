# Google Play Console checklist for `v0.9.0-alpha.7` (versionCode 16)

For the project owner, who uploads the bundle by hand. Nothing in this repository uploads to Google Play.

## 1. What changes on Google Play with this release

| | Previous Play upload (`v0.9.0-alpha.5`, versionCode 14) | This upload (`v0.9.0-alpha.7`, versionCode 16) |
| :--- | :--- | :--- |
| Edition | **Offline Complete** (Gradle flavor `voice`) | **Offline Complete** (Gradle flavor `voice`) |
| Application ID | `org.projectakshar.keyboard` | `org.projectakshar.keyboard` (in-place update) |
| `INTERNET` permission | absent | absent (CI-verified) |
| `RECORD_AUDIO` permission | declared | declared (unchanged) |
| Target / Min / Compile SDK | `36` / `26` / `37.1` | `36` / `26` / `37.1` (unchanged) |
| Key changes | Names and brands kept as typed, more Nepali words, date suggestions, new top bar, emoji key on the bottom row | Smart Phrase, Material 3 Expressive day and night themes, theme from your own photo, offline sentence context for typing and voice, misheard-word repair, faster suggestions, TalkBack labels, Burmese keyboard |

## 2. Build the signed AAB (GitHub Actions -> `Prepare signed Google Play bundle`)

- Trigger `.github/workflows/play-aab.yml` on `main` with `edition = voice`.
- Verify the run passes unit tests, `permission_matrix.py`, `check_private_corpus.py`, and `jarsigner -verify`.
- Download `signed-play-bundle-voice` (`akshar-voice-<sha>.aab` + `SHA256SUMS.txt`) and verify SHA-256.

## 3. Upload in Google Play Console

- [ ] **Testing -> Closed testing -> Create new release** -> upload `akshar-voice-<sha>.aab`.
- [ ] Confirm version shows **`16 (0.9.0-alpha.7)`**, `RECORD_AUDIO` present, and `INTERNET` **absent**.
- [ ] Release name: `0.9.0-alpha.7 (16)`.
- [ ] Paste release notes ("What's new"):
  - `en-US`: [`fastlane/metadata/android/en-US/changelogs/16.txt`](../../fastlane/metadata/android/en-US/changelogs/16.txt)
  - `ne-NP`: [`fastlane/metadata/android/ne-NP/changelogs/16.txt`](../../fastlane/metadata/android/ne-NP/changelogs/16.txt)
- [ ] Data safety: unchanged (**No data collected, No data shared**). Word choices are saved only on the device, in a file excluded from backup. Smart Phrases and a theme photo stay on the phone.
- [ ] Roll out to Closed testing.
