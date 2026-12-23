# Third-Party Notices

This document records verified third-party software libraries, native crates, linguistic datasets, and bundled assets present in **Akshar (अक्षर)** (derived from FlorisBoard commit `2a44855c7fcce943a2d3b2092fe45808037ad258`).

An interactive view of Android dependency and dictionary licenses is also built into the companion application under **Settings → About → Third-party licenses** (powered by AboutLibraries).

For full licensing policy, dataset governance, and SDK integration rules, see [docs/LICENSING.md](docs/LICENSING.md), [docs/DATA_SOURCES.md](docs/DATA_SOURCES.md), [docs/CORPUS_GOVERNANCE.md](docs/CORPUS_GOVERNANCE.md), and [sdk/LICENSING.md](sdk/LICENSING.md).

---

## 1. Upstream Foundation

| Component | Source | Copyright | License | Notes |
| --- | --- | --- | --- | --- |
| **FlorisBoard** (`2a44855c`) | https://github.com/florisboard/florisboard | Copyright 2020–2026 The FlorisBoard Contributors | Apache-2.0 | Primary upstream Android IME foundation; full Git history and copyright headers preserved |

---

## 2. Bundled Linguistic Dictionaries & Datasets (`app/src/main/assets/ime/dict/`)

All bundled dictionaries are reproducibly built via [`tools/dict-pipeline/build_dictionaries.py`](tools/dict-pipeline/build_dictionaries.py) with verified SHA-256 provenance manifests and AboutLibraries configs (`app/src/main/config/libraries/`).

| Dataset | Path(s) | Upstream Source | Copyright / Author | License | Notes |
| --- | --- | --- | --- | --- | --- |
| **Nepali Spellcheck Base (`ne_NP`, 50,000 words)** | `app/src/main/assets/ime/dict/ne_NP/akshar_ne_v1.tsv`, `PROVENANCE.json`, `LICENSE_LGPL-2.1.txt`, `README_ne_NP.txt` | LibreOffice Dictionaries (`ne_NP.dic` / `ne_NP.aff`) | Madan Puraskar Pustakalaya (MPP), Nepal | **LGPL-2.1** | Separable runtime-loaded base data pack; full LGPL-2.1 text and README bundled in APK |
| **Leipzig Nepali Corpus Calibration (`20,493` word frequencies + `12,000` bigrams)** | `tools/dict-pipeline/sources/nepali_extended/leipzig_nep_news_2020_100k_*.tsv.gz`, compiled into `akshar_ne_v1.akd` | University of Leipzig Corpora Collection (`nep_news_2020_100K`) | University of Leipzig (ASV / Wortschatz) | **CC-BY-4.0** | Independent empirical word frequencies and adjacent word-pair bigram statistics only (zero raw sentences); AboutLibraries notice bundled |
| **Extended Nepali Headword & Word-Form Vocabulary (`113,403` single headwords + `61,010` definition-derived word forms + `14` compounds + `9,966` MWEs -> `193,423` merged words in `akshar_ne_v1.akd`)** | `tools/dict-pipeline/sources/nepali_extended/extended_*.txt.gz`, compiled into `akshar_ne_v1.akd` | [`bikashpadhikari/nepali-brihat-sabdakosh-json`](https://github.com/bikashpadhikari/nepali-brihat-sabdakosh-json) (underlying: Nepal Academy's *Nepali Brihat Sabdakosh*, extracted from a third-party Android app) | Nepal Academy (*Nepali Brihat Sabdakosh*) | **Unknown Data License** *(repo MIT covers code only; no written redistribution permission obtained)* | Strictly word forms only (zero definitions, meanings, examples, grammar annotations, or etymology); integrated into `akshar_ne_v1.akd` by explicit project-owner decisions (`2026-12-19` headwords; `2026-12-22` definition-derived word forms, recorded separately from verified licensing facts) and excluded from official F-Droid pure-FOSS builds |
| **SCOWL English Wordlist (`en_US`, 58,000 words)** | `app/src/main/assets/ime/dict/en_US/akshar_en_v1.tsv`, `app/src/main/assets/ime/dict/data.json`, `PROVENANCE.json`, `README_en_US.txt` | LibreOffice Dictionaries (`en_US.dic` / `en_US.aff`, SCOWL Size 60) | Kevin Atkinson & SCOWL Contributors | **Permissive (MIT/BSD-style SCOWL)** | Replaced unattributed upstream `ime/dict/data.json`; full `README_en_US.txt` notice bundled in APK |
| **Unicode CLDR Nepali Emoji Annotations (`ne`, 267 entries)** | `app/src/main/assets/ime/emoji/akshar_emoji_ne.tsv`, `app/src/main/assets/ime/emoji/PROVENANCE.json` | Unicode CLDR v48 (`annotations/ne.xml`) + Akshar Romanized aliases | Unicode, Inc. & The Akshar Contributors | **Unicode-3.0** / **Apache-2.0** | 100% offline Devanagari + Romanized Nepali + English emoji keyword search |
| **Akshar Starter Lexicon & Corpus Seeds** | `core/nepali-linguistics/`, `corpus/datasets/human-verified/`, `benchmarks/datasets/` | Akshar Project | The Akshar Contributors | **Apache-2.0** (code/starter) / **CC0-1.0** (seed corpus & benchmarks) | Clearly marked provisional until expanded/verified by Nepali linguists & owner-supplied resources |

---

## 3. Direct Android & Kotlin Multiplatform Dependencies (`gradle/libs.versions.toml`)

All versions are verified against `gradle/libs.versions.toml`. Zero `-SNAPSHOT` dependencies are present.

| Component | Artifact (`group:artifact`) | Version | License | Verification |
| --- | --- | --- | --- | --- |
| **AndroidX Activity** | `androidx.activity:activity-{compose,ktx}` | `1.13.0` | Apache-2.0 | Verified (AOSP/AndroidX) |
| **AndroidX Autofill** | `androidx.autofill:autofill` | `1.3.0` | Apache-2.0 | Verified (AOSP/AndroidX) |
| **AndroidX Collection** | `androidx.collection:collection-ktx` | `1.6.0` | Apache-2.0 | Verified (AOSP/AndroidX) |
| **AndroidX Compose BOM & UI** | `androidx.compose:compose-bom`, `ui`, `material3`, `material-icons-extended`, `runtime-livedata` | `2026.03.01` | Apache-2.0 | Verified (AOSP/AndroidX) |
| **AndroidX Core KTX** | `androidx.core:core-ktx` | `1.18.0` | Apache-2.0 | Verified (AOSP/AndroidX) |
| **AndroidX Core Splashscreen** | `androidx.core:core-splashscreen` | `1.2.0` | Apache-2.0 | Verified (AOSP/AndroidX) |
| **AndroidX Emoji2** | `androidx.emoji2:emoji2`, `emoji2-views` | `1.6.0` | Apache-2.0 | Verified (AOSP/AndroidX) |
| **AndroidX ExifInterface** | `androidx.exifinterface:exifinterface` | `1.4.2` | Apache-2.0 | Verified (AOSP/AndroidX) |
| **AndroidX Navigation Compose** | `androidx.navigation:navigation-compose` | `2.9.7` | Apache-2.0 | Verified (AOSP/AndroidX) |
| **AndroidX ProfileInstaller** | `androidx.profileinstaller:profileinstaller` | `1.4.1` | Apache-2.0 | Verified (AOSP/AndroidX) |
| **AndroidX Room** | `androidx.room:room-{runtime,compiler}` | `2.8.4` | Apache-2.0 | Verified (AOSP/AndroidX) |
| **AndroidX Window Core** | `androidx.window:window-core` | `1.5.1` | Apache-2.0 | Verified (AOSP/AndroidX) |
| **Cache4k** | `io.github.reactivecircus.cache4k:cache4k` | `0.14.0` | Apache-2.0 | Verified via `ReactiveCircus/cache4k` |
| **Coil 3** | `io.coil-kt.coil3:coil-{compose,gif}` | `3.4.0` | Apache-2.0 | Verified via `coil-kt/coil` (no `coil-network-*` module) |
| **Kotlin, KMP & Reflection** | `org.jetbrains.kotlin:{kotlin-multiplatform,kotlin-reflect,kotlin-test}` | `2.3.20` | Apache-2.0 | Verified (JetBrains) |
| **KotlinX Coroutines** | `org.jetbrains.kotlinx:kotlinx-coroutines-android` | `1.10.2` | Apache-2.0 | Verified (JetBrains) |
| **KotlinX Serialization** | `org.jetbrains.kotlinx:kotlinx-serialization-json` | `1.11.0` | Apache-2.0 | Verified (JetBrains) |
| **MaterialKolor** | `com.materialkolor:material-kolor-android` | `4.1.1` | **MIT** | Verified via `jordond/MaterialKolor` |
| **ONNX Runtime (Full Edition only)** | `com.microsoft.onnxruntime:onnxruntime-android` | `1.22.0` | **MIT** | Verified via `microsoft/onnxruntime` `LICENSE`; linked only by the `full` flavor for on-device voice typing, ARM ABIs only |
| **AboutLibraries** | `com.mikepenz:aboutlibraries-{core,compose-m3}` | `14.0.1` | Apache-2.0 | Verified via `mikepenz/AboutLibraries` |
| **Compose Tooltip** | `dev.patrickgold.compose.tooltip:tooltip` | `0.2.0-rc02` | Apache-2.0 | Verified via `patrickgold/compose-tooltip` |
| **JetPref** | `dev.patrickgold.jetpref:jetpref-{datastore-model,datastore-model-processor,datastore-ui,material-ui}` | `0.3.0` | Apache-2.0 | Verified directly from `patrickgold/jetpref` `LICENSE` |

### Testing & Build-Only Dependencies

| Component | Artifact | Version | License | Verification |
| --- | --- | --- | --- | --- |
| **Android Gradle Plugin** | `com.android.{application,library,test}` | `9.0.0` | Apache-2.0 | Verified (Google/AOSP) |
| **KSP** | `com.google.devtools.ksp` | `2.3.5` | Apache-2.0 | Verified (Google) |
| **KotlinX Kover** | `org.jetbrains.kotlinx.kover` | `0.9.8` | Apache-2.0 | Verified (JetBrains) |
| **Kotest** | `io.kotest:kotest-{assertions-core,property,runner-junit5}` | `6.1.11` | Apache-2.0 | Verified via `kotest/kotest` |
| **Turbine** | `app.cash.turbine:turbine` | `1.2.1` | Apache-2.0 | Verified via `cashapp/turbine` |
| **AndroidX Test & Benchmark** | `androidx.test.ext:junit`, `espresso-core`, `uiautomator`, `benchmark-macro-junit4` | `1.3.0` / `3.7.0` / `2.3.0` / `1.4.1` | Apache-2.0 | Verified (AOSP/AndroidX) |

---

## 4. Official Website & Akshar Lab Dependencies (`website/package.json`)

The web platform is deployed independently from the mobile keyboards and does not bundle into Android or iOS apps. Direct runtime/build packages (all permissive open-source):

| Component | Package | License | Purpose |
| --- | --- | --- | --- |
| **Svelte & SvelteKit** | `svelte`, `@sveltejs/kit`, `@sveltejs/adapter-node`, `@sveltejs/vite-plugin-svelte` | MIT | Web framework & portable Node server adapter |
| **TypeScript & Vite** | `typescript`, `vite`, `svelte-check` | Apache-2.0 / MIT | Static type checking & bundling |
| **node-postgres** | `pg`, `@types/pg` | MIT | PostgreSQL client for Akshar Lab persistence |
| **Vitest** | `vitest` | MIT | Automated engine-parity, validation & API tests |

---

## 5. Native / Rust Dependencies (`:lib:native`)

| Crate | Version | Source | License | Notes |
| --- | --- | --- | --- | --- |
| **`jni`** | `0.21.1` | https://github.com/jni-rs/jni-rs | Apache-2.0 OR MIT | Direct dependency for JNI bridge |
| **Transitive Cargo crates** (`Cargo.lock`) | Locked | crates.io | Permissive (MIT / Apache-2.0 / Unlicense) | `bytes`, `cesu8`, `cfg-if`, `combine`, `jni-sys`, `log`, `memchr`, `proc-macro2`, `quote`, `same-file`, `syn`, `thiserror`, `unicode-ident`, `walkdir` |

---

## 6. Bundled Assets, Icons & Third-Party Code Snippets

| Asset / Component | Path(s) | Copyright / Author | License | Status |
| --- | --- | --- | --- | --- |
| **Unicode CLDR v48 Emoji Data** | `app/src/main/assets/ime/media/emoji/*.txt` | Copyright © 1991–2026 Unicode, Inc. | **Unicode-3.0** | Verified; explicit notice in `app/src/main/config/` |
| **AOSP Drawables & Icon Paths** | `ic_accessibility_one_handed.xml`, `inline_autofill_chip_bg.xml`, `KeyboardForwardDelete.kt` | Copyright 2020–2025 The Android Open Source Project | Apache-2.0 | Verified |
| **AOSP MIME Comparison Helper** | `ClipboardManager.kt` (`compareMimeTypes`) | The Android Open Source Project | Apache-2.0 | Verified |
| **Google Material Icons** | Material icons in Compose & drawables | Google Inc. | Apache-2.0 | Verified (`app/src/main/config/libraries/google-material-icons.json`) |
| **Pictogrammers Material Icons** | `ic_incognito.xml`, `ic_incognito_off.xml` | Pictogrammers Icon Group | Apache-2.0 | Verified (`app/src/main/config/libraries/pictogrammers-material-icons.json`) |
| **Snygg Themes & Keyboard JSON Layouts** | `app/src/main/assets/ime/{theme,keyboard}/` | The FlorisBoard Contributors | Apache-2.0 | Verified |
| **Contributor Covenant v2.1** | `CODE_OF_CONDUCT.md` | Ethical Source / Contributor Covenant | CC BY 4.0 | Adapted for Akshar |
| **Roboto Light (Staging Only)** | `fastlane/staging/fonts/Roboto-Light.ttf` | Copyright 2011 The Roboto Project Authors | SIL OFL 1.1 | Upstream screenshot staging only; **not** packaged in APK |
| **Poppins (Store Assets Only)** | `store/google-play/_src/fonts/Poppins-*.ttf` | Copyright 2020 The Poppins Project Authors | SIL OFL 1.1 | Google Play listing graphics only; **not** packaged in APK |
| **NikitHamal/transliteration rules & curated aliases** | `core/nepali-linguistics/src/commonMain/kotlin/org/akshar/linguistics/{NikitInspiredEnhancements,NepaliGrammarPostProcessor,DirectNepaliAliasesData}.kt` (opt-in, default **disabled**) | Copyright (c) 2026 Nikit Hamal ([`NikitHamal/transliteration`](https://github.com/NikitHamal/transliteration) @ `a555f6d3eb253aa35449f85121d07bf9aeda4722`) | **MIT** (full text below) | Adapted code concepts (`keys.rs`, `hybrid.rs`, `post.rs`) and an English-collision-filtered subset of `direct_ne.tsv`; **no** model weights (`s2s.tlmw`, ONNX) or `lex_ne.tsv` bundled. `NikitHamal/Keyboard` (no license) is **not** used. See [ADR-0005](docs/adr/0005-nikit-transliteration-integration.md). |
| **Shrota ASR pipeline port & word-boundary rules (Offline Voice and Full Editions)** | `app/src/main/kotlin/dev/patrickgold/florisboard/ime/voice/shrota/{ShrotaFeatures,ShrotaCtc,ShrotaBoundary}.kt`, `app/src/shrota/assets/voice/shrota/boundary-rules.v1.json` | Copyright (c) 2026 Nikit Hamal ([`NikitHamal/asr`](https://github.com/NikitHamal/asr) @ `53151b0284a223083e7c70c63807cb37c5250645`) | **MIT** (same text as the NikitHamal/transliteration license below) | Kotlin port of `js/features.js`, `js/ctc.js` (greedy) and `js/boundary.js`; `boundary-rules.v1.json` is bundled unmodified. Powered by Shrota ASR. |
| **Shrota Tiny v9 model weights (Offline Voice and Full Editions)** | `app/src/shrota/assets/voice/shrota/{model.int8.onnx,tokenizer.json,cmvn.json,LICENSE-MODELS.md}` | Copyright (c) 2026 Nikit Hamal ([`NikitHamal/asr`](https://github.com/NikitHamal/asr) @ `53151b0284a223083e7c70c63807cb37c5250645`, `model_tiny_v8/`) | **Shrota Model License 1.0** (not an open-source license; bundled as `LICENSE-MODELS.md`, see [upstream](https://github.com/NikitHamal/asr/blob/main/LICENSE-MODELS.md)) | Bundled unmodified in the Offline Voice and Full Edition APKs with the license file and in-app credit, which the license allows. The maintainer has the author's permission to use and optimize Shrota ASR for Project Akshar. SHA-256 values are pinned in `docs/ASSET_PROVENANCE.json` and checked by `tools/sbom/validate_compliance.py`. Not present in the Strict Offline Edition. See `docs/architecture/VOICE_MODEL_DISTRIBUTION.md`. |
| **Mukta (Store Assets Only)** | `store/google-play/_src/fonts/Mukta-*.ttf` | Copyright (c) 2014, Girish Dalvi, Ek Type | SIL OFL 1.1 | Google Play listing graphics only; **not** packaged in APK |
| **Yatra One (Artistic Sticker Font)** | `app/src/main/res/font/akshar_art_yatra_one.ttf` | Copyright 2014 The Yatra Project Authors ([Google Fonts](https://github.com/google/fonts/tree/main/ofl/yatraone)) | **OFL-1.1** | Unmodified open-source Devanagari calligraphy display font for offline Nepali stickers (`app/src/main/config/libraries/google-fonts-devanagari.json`) |
| **Kalam Bold (Artistic Sticker Font)** | `app/src/main/res/font/akshar_art_kalam_bold.ttf` | Copyright (c) 2014, Indian Type Foundry ([Google Fonts](https://github.com/google/fonts/tree/main/ofl/kalam)) | **OFL-1.1** | Unmodified open-source hand-brushed Devanagari font for offline Nepali stickers (`app/src/main/config/libraries/google-fonts-devanagari.json`) |
| **Rozha One (Artistic Sticker Font)** | `app/src/main/res/font/akshar_art_rozha_one.ttf` | Copyright (c) 2014, Indian Type Foundry ([Google Fonts](https://github.com/google/fonts/tree/main/ofl/rozhaone)) | **OFL-1.1** | Unmodified open-source Devanagari display poster font for offline Nepali stickers (`app/src/main/config/libraries/google-fonts-devanagari.json`) |

---

### MIT License - NikitHamal/transliteration

```text
MIT License

Copyright (c) 2026 Nikit Hamal

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

---

## 7. Completed Upstream Provenance Remediations & CycloneDX SBOMs

1. **`han.sqlite3` (7.43 MB, conflicting GPL/Apache provenance):** **Removed** in Phase 1 along with `HanShapeBasedLanguageProvider.kt`, with CI and APK compliance validation ensuring it cannot re-enter the repository or APKs.
2. **Unattributed `app/src/main/assets/ime/dict/data.json` (808 KB):** **Replaced** in Phase 2 by a reproducibly generated, license-audited SCOWL `en_US` dataset (`tools/dict-pipeline/build_dictionaries.py`) with full `PROVENANCE.json`, `README_en_US.txt`, and AboutLibraries attribution.
3. **Stale `icu4c.json` AboutLibraries entry:** **Removed** after confirming zero ICU4C native linkage in Akshar; replaced with explicit in-app acknowledgements for FlorisBoard, AOSP, Rust transitive Cargo crates, Leipzig (`CC-BY-4.0`), CLDR v48 emoji + Nepali annotations (`Unicode-3.0`), and transparent provenance for the owner-authorized headword-only vocabulary exception (`unknown-data-license`), alongside bundled Apache-2.0 `NOTICE` (`app/src/main/assets/license/notice.txt`) displayed inside **Settings -> About -> Project license**.
4. **Fonts & Stickers Audit:** Three unmodified SIL OFL 1.1 Devanagari display fonts (`akshar_art_yatra_one.ttf`, `akshar_art_kalam_bold.ttf`, `akshar_art_rozha_one.ttf`) are bundled under `app/src/main/res/font/` exclusively for offline artistic Devanagari text stickers with full OFL 1.1 attribution in `app/src/main/config/licenses/ofl-1.1.json`, `app/src/main/config/libraries/google-fonts-devanagari.json`, `NOTICE`, and `docs/ASSET_PROVENANCE.json` (regular UI and keyboard keys continue using Android system fonts; zero fonts exist in `app/src/main/assets/`). Original Apache-2.0 Nepali character stickers ship as compact VectorDrawables (`app/src/main/res/drawable/akshar_sticker_*.xml`), with zero third-party raster sticker packs.
5. **Reproducible CycloneDX 1.5 SBOMs (`tools/sbom/`):** Every CI build and GitHub Release generates and validates separate variant-specific SBOMs for Strict Offline Android, Full Android, Rust Cargo (`Cargo.lock`), and Website npm (`package-lock.json`), verified against `docs/ASSET_PROVENANCE.json` and attached alongside APKs and `SHA256SUMS.txt`.
