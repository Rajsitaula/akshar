# Changelog

All notable changes to **Akshar (अक्षर)** are tracked canonically in [`CHANGELOG.md`](https://github.com/Rajsitaula/akshar/blob/main/CHANGELOG.md) following [Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

---

## Recent Changes

<!-- AKSHAR:GENERATED:START id="changelog-recent" -->
### [Unreleased]

See [`CHANGELOG.md`](https://github.com/Rajsitaula/akshar/blob/main/CHANGELOG.md) for complete details.

### [0.9.0-alpha.1] - 2026-12-25

- **Three editions:** Strict Offline (no `INTERNET`, no `RECORD_AUDIO`; from this release it contains ONNX Runtime and the transliteration model, and still no speech model and no microphone access), Offline Complete (Strict Offline plus `RECORD_AUDIO` and on-device Nepali voice typing; no `INTERNET`; the Google Play edition) and Full (Offline Complete plus voice typing through Android's speech service). Flavor names, application ID and signing are unchanged.
- **New release asset names:** `akshar-<tag>-offline.apk`, `akshar-<tag>-offline-complete.apk`, `akshar-<tag>-full.apk` (a debug fallback build keeps a `-debug` suffix). Releases up to `v0.8.0-alpha.1` keep `akshar-<tag>-offline-release.apk` and `akshar-<tag>-full-release.apk`; the self-hosted F-Droid job accepts both names for the Strict Offline asset and refuses every other edition. The release also attaches `NOTICE.txt`, `THIRD_PARTY_NOTICES.md`, `ASSET_PROVENANCE.json` and `BUILD_PROVENANCE.txt`.
- **On-device Nepali voice typing (experimental; Offline Complete and Full):** the bundled Shrota Tiny v9 model, one tap to dictate, a rule-based text stage for written Nepali, and a microphone step in the setup wizard that can be skipped.
- **Neural Romanized Nepali transliteration (experimental; all three editions, on by default):** the bundled TransliterationLM `v8_compact` model through ONNX Runtime 1.22.0, with the rule-based engine as the immediate row and the fallback.
- **Emoji Studio (experimental; all three editions):** two emoji blended into one sticker on the device, with recents, favourites, search and a tab of Nepali blends.
- **Nepali lexicon rebuilt from open sources only:** every entry carries a tier; the word lists without a data licence are quarantined, so the lexicon is smaller than in the previous release (the counts are in the entries below); no single licence is claimed for the combined file.
- **Typing:** `।` on the Romanized full stop key, number words with their digits, `हरु` accepted and `हरू` preferred, a swipe vocabulary chosen by evidence, and a year picker in the Nepali calendar.
- **Licences and records:** the Shrota model files are under CC BY 4.0, the TransliterationLM files under MIT, the Emoji Studio artwork parts under MIT; each has one record from which notices, the in-app licence list and SBOM entries are written and checked.
- **Packaging guards:** a build fails on an undeclared asset, on a model file that differs from its record, and on private corpus material.
- **Play Console checklist for the maintainer:** [`docs/releases/PLAY_CONSOLE_v0.9.0-alpha.1.md`](https://github.com/Rajsitaula/akshar/blob/main/docs/releases/PLAY_CONSOLE_v0.9.0-alpha.1.md) (microphone declaration, Data safety answers, store texts, download commands).
- *…and 320 additional entries in [`CHANGELOG.md`](https://github.com/Rajsitaula/akshar/blob/main/CHANGELOG.md).*

*Full history: [`CHANGELOG.md`](https://github.com/Rajsitaula/akshar/blob/main/CHANGELOG.md)*
<!-- AKSHAR:GENERATED:END id="changelog-recent" -->

---

## Related Wiki Pages & Source Links

- **Wiki:** [Releases](Releases) · [Development Progress](Development-Progress) · [Roadmap](Roadmap)
- **Repository:** [`CHANGELOG.md`](https://github.com/Rajsitaula/akshar/blob/main/CHANGELOG.md) · [Release Notes (`v0.4.0-alpha.1`)](https://github.com/Rajsitaula/akshar/blob/main/.github/release-notes/v0.4.0-alpha.1.md) · [Release Notes (`v0.3.0-alpha.1`)](https://github.com/Rajsitaula/akshar/blob/main/.github/release-notes/v0.3.0-alpha.1.md) · [Release Notes (`v0.2.0-alpha.1`)](https://github.com/Rajsitaula/akshar/blob/main/.github/release-notes/v0.2.0-alpha.1.md) · [Release Notes (`v0.1.0-alpha.1`)](https://github.com/Rajsitaula/akshar/blob/main/.github/release-notes/v0.1.0-alpha.1.md)
