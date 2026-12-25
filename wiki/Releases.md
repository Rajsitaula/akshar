# Releases

Official Android pre-release APKs and SHA-256 checksums for **Akshar (अक्षर)** are built automatically via GitHub Actions ([`.github/workflows/release.yml`](https://github.com/Rajsitaula/akshar/blob/main/.github/workflows/release.yml)) and published on **[GitHub Releases](https://github.com/Rajsitaula/akshar/releases)**.

> [!WARNING]
> **Early Alpha Pre-Releases:** Current releases are debug-signed Android Alpha previews (`org.projectakshar.keyboard.debug`) intended for physical-device testing and community feedback. They are **not yet production-ready**. They install cleanly side-by-side alongside FlorisBoard, Google Gboard, and other keyboards.

---

## Release History

<!-- AKSHAR:GENERATED:START id="releases-table" -->
| Tag | Channel | Expected Artifacts (per release notes) | Release Notes |
| :--- | :--- | :--- | :--- |
| `v0.8.0-alpha.1` | Pre-Release | `akshar-v0.8.0-alpha.1-full-release.apk`, `akshar-v0.8.0-alpha.1-offline-release.apk` | [`v0.8.0-alpha.1.md`](https://github.com/Rajsitaula/akshar/blob/main/.github/release-notes/v0.8.0-alpha.1.md) |
| `v0.7.1-alpha.1` | Pre-Release | `akshar-v0.7.1-alpha.1-full-release.apk`, `akshar-v0.7.1-alpha.1-offline-release.apk` | [`v0.7.1-alpha.1.md`](https://github.com/Rajsitaula/akshar/blob/main/.github/release-notes/v0.7.1-alpha.1.md) |
| `v0.7.0-alpha.1` | Pre-Release | `akshar-v0.7.0-alpha.1-full-release.apk`, `akshar-v0.7.0-alpha.1-offline-release.apk` | [`v0.7.0-alpha.1.md`](https://github.com/Rajsitaula/akshar/blob/main/.github/release-notes/v0.7.0-alpha.1.md) |
| `v0.6.0-alpha.1` | Pre-Release | `akshar-v0.6.0-alpha.1-full-debug.apk`, `akshar-v0.6.0-alpha.1-offline-debug.apk` | [`v0.6.0-alpha.1.md`](https://github.com/Rajsitaula/akshar/blob/main/.github/release-notes/v0.6.0-alpha.1.md) |
| `v0.5.0-alpha.1` | Pre-Release | `akshar-v0.5.0-alpha.1-full-debug.apk`, `akshar-v0.5.0-alpha.1-offline-debug.apk` | [`v0.5.0-alpha.1.md`](https://github.com/Rajsitaula/akshar/blob/main/.github/release-notes/v0.5.0-alpha.1.md) |
| `v0.4.0-alpha.1` | Pre-Release | `akshar-v0.4.0-alpha.1-full-debug.apk`, `akshar-v0.4.0-alpha.1-offline-debug.apk` | [`v0.4.0-alpha.1.md`](https://github.com/Rajsitaula/akshar/blob/main/.github/release-notes/v0.4.0-alpha.1.md) |
| `v0.3.0-alpha.1` | Pre-Release | `akshar-v0.3.0-alpha.1-full-debug.apk`, `akshar-v0.3.0-alpha.1-offline-debug.apk` | [`v0.3.0-alpha.1.md`](https://github.com/Rajsitaula/akshar/blob/main/.github/release-notes/v0.3.0-alpha.1.md) |
| `v0.2.0-alpha.1` | Pre-Release | `akshar-v0.2.0-alpha.1-full-debug.apk`, `akshar-v0.2.0-alpha.1-offline-debug.apk` | [`v0.2.0-alpha.1.md`](https://github.com/Rajsitaula/akshar/blob/main/.github/release-notes/v0.2.0-alpha.1.md) |
| `v0.1.0-alpha.1` | Pre-Release | `akshar-v0.1.0-alpha.1-full-debug.apk`, `akshar-v0.1.0-alpha.1-offline-debug.apk` | [`v0.1.0-alpha.1.md`](https://github.com/Rajsitaula/akshar/blob/main/.github/release-notes/v0.1.0-alpha.1.md) |

*Generated from local repository release notes (offline mode). Check live published binaries on [GitHub Releases](https://github.com/Rajsitaula/akshar/releases).*
<!-- AKSHAR:GENERATED:END id="releases-table" -->

*(Note: Historical Git tags from `v0.1.0` through `v0.6.0-alpha02` without Akshar's `-alpha.N` suffix are preserved upstream FlorisBoard tags retained from baseline commit `2a44855c` for transparent Git history.)*

---

## Choosing Between Strict Offline and Full APKs

Every Android release ships two clearly named APKs from the same source tree:

1. **`akshar-<tag>-offline-debug.apk` (Recommended - Strict Offline Edition):**
   - CI-verified **zero `INTERNET`** and **zero `RECORD_AUDIO`** permissions in the merged `AndroidManifest.xml`.
   - Includes 100% offline Bakaman, Romanized Nepali, Direct Unicode Phonetic, Direct Alphabet, English QWERTY, Nepali + English dictionaries, personal dictionary, offline handwriting, text editing panel, and Nepali utilities.
2. **`akshar-<tag>-full-debug.apk` (Full Edition):**
   - Same 100% offline core typing, dictionaries, handwriting, and Nepali utilities.
   - Adds optional in-IME **Voice Typing** (`RECORD_AUDIO` declared exclusively in `app/src/full/AndroidManifest.xml`, blocked in password fields) and serves as the home for future opt-in connected features.

---

## Verifying APK Checksums & Upgrading Alpha Builds

Before installing, verify the downloaded `.apk` against `SHA256SUMS.txt` from the GitHub Release page:

```bash
sha256sum -c SHA256SUMS.txt
```

> [!NOTE]
> **Upgrading Across Signed Releases (`v0.7.0-alpha.1`+):** Starting with `v0.7.0-alpha.1`, GitHub Releases, Obtainium, and Akshar's self-hosted F-Droid repository all ship permanently signed `org.projectakshar.keyboard` APKs using the same developer signing key (`SIGNING_CERT_SHA256.txt`) for seamless in-place upgrades. Google Play Closed Testing uses Google Play App Signing (back up, uninstall, and reinstall when switching between Google Play and GitHub/F-Droid). Upgrading from legacy `v0.1`-`v0.6` debug-signed `org.akshar.keyboard.debug` builds is a one-time clean install.

---

## Release Automation & Quality Gates

How `.github/workflows/release.yml` publishes releases on `v*` tag pushes:
1. Sets up the exact pinned Android/JDK/NDK/CMake/Rust toolchain.
2. Runs `:core:nepali-linguistics:jvmTest`, `:lib:kotlin:test`, `:app:testOfflineDebugUnitTest`, and `:app:testFullDebugUnitTest`.
3. Builds permanently release-signed `assembleOfflineRelease` and `assembleFullRelease` APKs when `AKSHAR_KEYSTORE_BASE64` is configured (falling back cleanly to debug builds only on unsigned forks).
4. **Hard privacy gate:** Inspects `app/build/intermediates/merged_manifests/offlineRelease/.../AndroidManifest.xml` (or `offlineDebug`) and fails the release if `INTERNET` or `RECORD_AUDIO` appears anywhere.
5. Generates and verifies **4 byte-for-byte reproducible CycloneDX 1.5 SBOMs** (`offline`, `full`, `rust`, `website`) from each variant's actual resolved Gradle classpath, merged manifests, and built APKs, running `tools/sbom/validate_compliance.py` against both APKs before publishing.
6. Generates `SHA256SUMS.txt` covering both APKs and all 4 `.cdx.json` SBOMs, and attaches all APKs, SBOMs, `SHA256SUMS.txt`, `SIGNING_CERT_SHA256.txt`, and `.github/release-notes/<tag>.md` to the GitHub Release, then refreshes the self-hosted GitHub Pages F-Droid repository (`fdroid-repo.yml`).

Active distribution channels today: **GitHub Releases** (permanently release-signed APKs), **Akshar Self-Hosted F-Droid Repo** (`https://rajsitaula.github.io/akshar/fdroid/repo`), **Obtainium**, and **Google Play Closed Testing** (Strict Offline Edition); **Official F-Droid.org** pure-FOSS recipe is ready for `fdroiddata` submission, and **TestFlight / Apple App Store** for iOS remain deferred (Phases 6-8).

---

## Related Wiki Pages & Source Links

- **Wiki:** [Installation](Installation) · [Changelog](Changelog) · [Development Progress](Development-Progress) · [Roadmap](Roadmap) · [Troubleshooting](Troubleshooting)
- **Repository:** [GitHub Releases](https://github.com/Rajsitaula/akshar/releases) · [`.github/workflows/release.yml`](https://github.com/Rajsitaula/akshar/blob/main/.github/workflows/release.yml) · [`CHANGELOG.md`](https://github.com/Rajsitaula/akshar/blob/main/CHANGELOG.md)
