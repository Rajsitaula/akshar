# Akshar (अक्षर) - Licensing, Provenance & Compliance Audit

> **Akshar (अक्षर)** - *"Your language. Your keyboard. Your privacy."*  
> Repository: `https://github.com/Rajsitaula/akshar`  
> License: **Apache License, Version 2.0** (`SPDX-License-Identifier: Apache-2.0`)

---

> [!NOTE]
> **Compliance & Remediation Status Update (Issue #35 Completed):**
> 1. `han.sqlite3` (7.43 MB, conflicting GPL/Apache provenance) and `HanShapeBasedLanguageProvider` were **removed** in Phase 1 (enforced by CI & `tools/sbom/validate_compliance.py`).
> 2. Unattributed `app/src/main/assets/ime/dict/data.json` was **replaced** in Phase 2 by a reproducibly generated, license-audited SCOWL `en_US` wordlist (`tools/dict-pipeline/build_dictionaries.py`).
> 3. Stale `app/src/main/config/{libraries,licenses}/icu4c.json` entries were **removed**; in-app acknowledgements now cover FlorisBoard, AOSP, Google/Pictogrammers Material Icons, CLDR v48 emoji + Nepali annotations, MPP `LGPL-2.1`, Leipzig `CC-BY-4.0`, SCOWL `en_US`, Rust `Cargo.lock` crates, and transparent unknown-data-license provenance for the owner-authorized headword-only vocabulary, plus bundled Apache-2.0 `NOTICE` (`app/src/main/assets/license/notice.txt`) surfaced in `ProjectLicenseScreen`.
> 4. Deterministic **CycloneDX 1.5 JSON SBOMs** (`tools/sbom/generate_sbom.py`, verified by `tools/sbom/validate_compliance.py` and `docs/ASSET_PROVENANCE.json`) are generated separately for Strict Offline APK, Offline Complete APK (build name `voice`), Full APK, Rust Cargo, and Website npm in both `android.yml` CI and `release.yml`. See [docs/DATA_SOURCES.md](./DATA_SOURCES.md), [docs/CORPUS_GOVERNANCE.md](./CORPUS_GOVERNANCE.md), and [sdk/LICENSING.md](../sdk/LICENSING.md).

> [!NOTE]
> **Later change (source tree after `v0.8.0-alpha.1`):** point 3 above and the Issue #35 line of the checklist in section 8 record the state when Issue #35 was closed. Since then the headword lists that have no stated licence were quarantined: they are not in the source tree, no build step reads them, and the app no longer carries an acknowledgement for them. Released APKs that contained them were not changed. The Nepali lexicon of the source tree, its sources, the licence and attribution of each part and the licence questions that are open for the owner are written from the record of the dictionary build to [docs/LEXICON_PROVENANCE.md](./LEXICON_PROVENANCE.md); `python3 tools/provenance/sync.py --check` fails when a statement about the lexicon is out of step with that record.

## Epistemic Status Legend

Every statement in this document separates **verified codebase/primary-source facts** from **planned actions and compliance targets**:

| Tag | Meaning |
| --- | --- |
| **[VERIFIED]** | Directly inspected in the upstream FlorisBoard commit `2a44855c` repository files, `gradle/libs.versions.toml`, `Cargo.lock`, or upstream vendor repositories/licenses. |
| **[REMEDIATION REQUIRED]** | A verified license, provenance, or attribution defect identified in the baseline that MUST be resolved before the specified release gate. |
| **[POLICY / TARGET]** | Compliance process, CI gate, or future licensing rule defined for Akshar releases. |

---

## 1. Primary Project License & Upstream Provenance

### 1.1 Primary License **[VERIFIED]**
- Akshar is distributed under the **Apache License, Version 2.0**.
- The root [`LICENSE`](../LICENSE) file is preserved unmodified from upstream FlorisBoard.
- In accordance with **Apache License 2.0 §4(a)–(d)**:
  1. **License Retention (§4(a))**: Every source and binary distribution includes the full unmodified `LICENSE` file and exposes it in-app via `ProjectLicenseScreen`.
  2. **Prominent Modification Notices (§4(b))**: Every upstream FlorisBoard file modified for Akshar MUST carry a clear modification notice in its file header (e.g., `Modified by The Akshar Contributors (2026)` alongside the preserved upstream copyright header). Upstream copyright lines are **never** removed.
  3. **Copyright & Attribution Retention (§4(c))**: All upstream copyright, patent, trademark, and attribution notices in source files, drawables, and configs are preserved intact.
  4. **NOTICE File (§4(d))**: A root `NOTICE` file is added documenting Akshar's derivation from FlorisBoard and required third-party attributions; its contents are surfaced in the application's About / Licenses UI.
  5. **Trademark Separation (§6)**: Apache-2.0 does not grant rights to FlorisBoard trademarks, branding, icons, or package identity (`dev.patrickgold.florisboard`). Akshar performs a complete brand, visual identity, deep-link scheme (`ui://akshar/`), and `applicationId` separation while transparently crediting FlorisBoard as upstream.

### 1.2 Upstream Baseline Provenance **[VERIFIED]**
| Attribute | Verified Value |
| --- | --- |
| Upstream Project | FlorisBoard (`https://github.com/florisboard/florisboard`) |
| Upstream Commit SHA | `2a44855c7fcce943a2d3b2092fe45808037ad258` |
| Upstream Commit Date | `2026-07-01` (post-`v0.6.0-alpha02`, `projectVersionCode=119`) |
| Upstream Copyright | `Copyright 2020-2026 The FlorisBoard Contributors` |
| Upstream License | Apache License 2.0 |
| Upstream `AI_POLICY.md` | Licensed under **CC-BY-4.0** (Gusted / FlorisBoard); prohibits AI-generated contributions to upstream `florisboard/florisboard`. |

> [!IMPORTANT]
> **Upstream AI Policy Boundary**: Akshar is an independent downstream derivative hosted at `https://github.com/Rajsitaula/akshar`. Akshar does **not** submit AI-assisted patches back to `florisboard/florisboard`, thereby respecting upstream's `AI_POLICY.md`. If Akshar retains or references upstream `AI_POLICY.md`, CC-BY-4.0 attribution is preserved; Akshar's own contributor guidelines govern `Rajsitaula/akshar` independently.

### 1.3 Akshar's Code and the Shrota Voice Model Files **[VERIFIED]**

The Offline Complete and Full Editions carry two kinds of material from the Shrota ASR project, under different
licences. The table is written from the record of the model in [`ASSET_PROVENANCE.json`](ASSET_PROVENANCE.json)
by `tools/provenance/voice_model.py`; details are in
[`architecture/VOICE_MODEL_DISTRIBUTION.md`](architecture/VOICE_MODEL_DISTRIBUTION.md).

<!-- AKSHAR:VOICE-MODEL:START id="separation" -->
| Part | Where | Holder | Licence |
| --- | --- | --- | --- |
| Akshar's code, including the Kotlin port of Shrota's feature extraction, decoding and word-boundary post-processing | `app/`, `core/`, `sdk/`, `tools/` | The Akshar Contributors (FlorisBoard Contributors in derived files; the ported algorithms are Copyright (c) 2026 Nikit Hamal, MIT) | **Apache-2.0** (ported parts keep their MIT notice) |
| Shrota Tiny v9 model files: `model.int8.onnx`, `tokenizer.json` and `cmvn.json` | `app/src/shrota/assets/voice/shrota/` | Copyright (c) 2026 Nikit Hamal | **CC BY 4.0** (`CC-BY-4.0`) |
| Word-boundary rules `boundary-rules.v1.json` | `app/src/shrota/assets/voice/shrota/` | Copyright (c) 2026 Nikit Hamal | **MIT** |
| ONNX Runtime | Maven dependency of every edition (in the Strict Offline Edition for transliteration only) | Microsoft Corporation | **MIT** |

The model files are data that the app loads at run time. They are a separate work: the Apache-2.0 licence of the code does not apply to them, and their licence does not apply to the code. Anyone who redistributes an Akshar voice APK passes on both, each under its own licence, and must keep the credit for the model files: "Powered by Shrota ASR by Nikit Hamal (https://github.com/NikitHamal/asr), licensed under CC BY 4.0 (https://creativecommons.org/licenses/by/4.0/). Changes: none."
<!-- AKSHAR:VOICE-MODEL:END id="separation" -->

The Strict Offline Edition contains neither the model files nor the voice code.

### 1.4 Akshar's Code and the TransliterationLM Model Files **[VERIFIED]**

Every edition (Strict Offline, Offline Complete and Full) carries the model files of TransliterationLM next to Akshar's
own code that runs them, from v0.9.0-alpha.1 on. The table is written from the record of
the model in [`ASSET_PROVENANCE.json`](ASSET_PROVENANCE.json) by `tools/provenance/translit_model.py`; details are in
[`architecture/NEURAL_TRANSLITERATION_RUNTIME.md`](architecture/NEURAL_TRANSLITERATION_RUNTIME.md).

<!-- AKSHAR:TRANSLIT-MODEL:START id="separation" -->
| Part | Where | Holder | Licence |
| --- | --- | --- | --- |
| Akshar's code that runs the model: beam search, lifecycle, row merging | `core/nepali-linguistics/`, `app/src/main/kotlin/.../ime/nlp/nepali/neural/` | The Akshar Contributors | **Apache-2.0** |
| TransliterationLM v8_compact model files: `encoder.int8.onnx`, `decoder.int8.onnx`, `vocab.json` and `config.json` | `app/src/neuralModel/assets/ime/translit/tlm-v8-compact/` | Copyright (c) 2026 Nikit Hamal | **MIT** |
| Upstream's licence text `LICENSE` | `app/src/neuralModel/assets/ime/translit/tlm-v8-compact/` | Copyright (c) 2026 Nikit Hamal | **MIT** |
| ONNX Runtime | Maven dependency of every edition | Microsoft Corporation | **MIT** |

The model files are data that the app loads at run time. They are a separate work: the Apache-2.0 licence of the code does not apply to them, and their licence does not apply to the code. The two are kept apart in the tree as well: no Akshar source file lies in the model folder, and the model folder holds nothing but upstream's files. Anyone who redistributes a build that contains them passes on both, each under its own licence, and keeps upstream's copyright line and licence text: "TransliterationLM v8_compact by Nikit Hamal (https://huggingface.co/NikitHamal/transliteration-lm), Copyright (c) 2026 Nikit Hamal, licensed under the MIT License. Changes: none."
<!-- AKSHAR:TRANSLIT-MODEL:END id="separation" -->

The Strict Offline Edition therefore links ONNX Runtime too, as a prebuilt library from Maven Central, and uses it for
transliteration only. The training data of the model is not specified by upstream; the record states that as it is.
Upstream's lexicons, counts and context resources are not cleared and are in no build.

### 1.5 Akshar's Code and the Nepali Word Language Model Pack (`open-sa`) **[VERIFIED]**

Every edition (Strict Offline, Offline Complete and Full) carries the pruned 2.5 MB `open-sa` Nepali word language model
pack under `app/src/main/assets/ime/lm/ne_NP/open-sa/` as a separately licensed CC BY-SA 4.0 data pack (owner approval
of 2026-12-25). The table is written from [`ASSET_PROVENANCE.json`](ASSET_PROVENANCE.json) by
`tools/provenance/language_model.py`; details are in [`linguistics/LANGUAGE_MODEL.md`](linguistics/LANGUAGE_MODEL.md).

<!-- AKSHAR:LANGUAGE-MODEL:START id="separation" -->
| Part | Where | Holder / Sources | Licence |
| --- | --- | --- | --- |
| Akshar's language-model reader, pack loader, voice decoder and typing integration | `core/nepali-linguistics/`, `app/src/main/kotlin/.../ime/nlp/`, `app/src/main/kotlin/.../ime/voice/shrota/` | The Akshar Contributors | **Apache-2.0** |
| Pruned Nepali word language model `ne-open-sa-3g-p1e-6g.aklm` and manifest `PACK.json` | `app/src/main/assets/ime/lm/ne_NP/open-sa/` | Derived from OpenSLR 54 (Google), Nepali Wikipedia and Nepali Wikibooks | **CC BY-SA 4.0** (`CC-BY-SA-4.0`) |
| Full licence legal code `LICENSE` | `app/src/main/assets/ime/lm/ne_NP/open-sa/` | Creative Commons | **CC BY-SA 4.0** (`CC-BY-SA-4.0`) |

The language model pack is statistical data that the app memory-maps at run time (`LanguageModelPacks`, `AksharLanguageModels`), with no native library and no network access. It is a separate work under CC BY-SA 4.0: Akshar's Apache-2.0 licence does not apply to the pack, and CC BY-SA 4.0 does not extend to Akshar's source code or to the separate Nepali lexicon (`akshar_ne_v1.akd`). No raw sentences or audio are included, and no internal or quarantined source was read. Anyone who redistributes a build passes on both under their respective licences and keeps the pack manifest, licence text and attribution: "Akshar Nepali language model, pack open-sa. Derived from: Large Nepali ASR training data set, OpenSLR 54, copyright Google (O. Kjartansson et al.: Crowd-Sourced Speech Corpora for Javanese, Sundanese, Sinhala, Nepali, and Bangladeshi Bengali. SLTU 2018). CC BY-SA 4.0. Transcripts only. Nepali Wikibooks contributors, dump of 2026-12-01, https://ne.wikibooks.org/ (CC BY-SA 4.0). Nepali Wikipedia contributors, dump of 2026-12-01, https://ne.wikipedia.org/ (CC BY-SA 4.0)."
<!-- AKSHAR:LANGUAGE-MODEL:END id="separation" -->

---

## 2. Verified Direct Maven Dependencies (`2a44855c`)

All Gradle dependencies declared in [`gradle/libs.versions.toml`](../gradle/libs.versions.toml) and [`app/build.gradle.kts`](../app/build.gradle.kts) were audited at baseline `2a44855c`. **Zero `-SNAPSHOT` dependencies are present.** All repositories are restricted to `google()`, `mavenCentral()`, and `gradlePluginPortal()`.

### 2.1 Application & Library Dependencies **[VERIFIED]**

| Maven Coordinate / Family | Verified Version (`2a44855c`) | License (SPDX) | Verification Method | Notes |
| --- | --- | --- | --- | --- |
| `com.android.tools.build:gradle` (AGP) | `9.0.0` | `Apache-2.0` | Google Maven / AOSP | Build plugin only |
| `androidx.activity:activity-{compose,ktx}` | `1.13.0` | `Apache-2.0` | Google Maven / AOSP | Runtime |
| `androidx.autofill:autofill` | `1.3.0` | `Apache-2.0` | Google Maven / AOSP | Inline autofill chips |
| `androidx.collection:collection-ktx` | `1.6.0` | `Apache-2.0` | Google Maven / AOSP | Runtime |
| `androidx.compose:compose-bom` (`material3`, `material-icons-extended`, `ui`, `runtime-livedata`, `ui-tooling*`) | `2026.03.01` | `Apache-2.0` | Google Maven / AOSP | Compose UI stack |
| `androidx.core:core-ktx` | `1.18.0` | `Apache-2.0` | Google Maven / AOSP | Runtime |
| `androidx.core:core-splashscreen` | `1.2.0` | `Apache-2.0` | Google Maven / AOSP | Settings splash |
| `androidx.emoji2:emoji2{,-views}` | `1.6.0` | `Apache-2.0` | Google Maven / AOSP | Default initializer removed in Manifest |
| `androidx.exifinterface:exifinterface` | `1.4.2` | `Apache-2.0` | Google Maven / AOSP | Clipboard image orientation |
| `androidx.navigation:navigation-compose` | `2.9.7` | `Apache-2.0` | Google Maven / AOSP | Settings navigation |
| `androidx.profileinstaller:profileinstaller` | `1.4.1` | `Apache-2.0` | Google Maven / AOSP | Baseline profiles |
| `androidx.room:room-{runtime,compiler}` | `2.8.4` | `Apache-2.0` | Google Maven / AOSP | Clipboard & UserDictionary DB |
| `androidx.window:window-core` | `1.5.1` | `Apache-2.0` | Google Maven / AOSP | Foldable / tablet window metrics |
| `org.jetbrains.kotlin:*` (`kotlin-reflect`, compiler plugins) | `2.3.20` | `Apache-2.0` | Maven Central / JetBrains | Language & Compose compiler |
| `org.jetbrains.kotlinx:kotlinx-coroutines-android` | `1.10.2` | `Apache-2.0` | Maven Central / JetBrains | Async runtime |
| `org.jetbrains.kotlinx:kotlinx-serialization-json` | `1.11.0` | `Apache-2.0` | Maven Central / JetBrains | Layout/theme/extension JSON |
| `com.google.devtools.ksp` | `2.3.5` | `Apache-2.0` | Maven Central / Google | Build-time annotation processor |
| `io.github.reactivecircus.cache4k:cache4k` | `0.14.0` | `Apache-2.0` | Verified via upstream repo | In-memory caching |
| `io.coil-kt.coil3:coil-{compose,gif}` | `3.4.0` | `Apache-2.0` | Verified via upstream repo | Local image/GIF decode only (no network fetcher) |
| `com.materialkolor:material-kolor-android` | `4.1.1` | `MIT` | Verified via upstream repo | Material You dynamic palette |
| `com.mikepenz:aboutlibraries-{core,compose-m3}` + plugin | `14.0.1` | `Apache-2.0` | Verified via upstream repo | License metadata & UI |
| `dev.patrickgold.jetpref:jetpref-*` (`datastore-model`, `processor`, `datastore-ui`, `material-ui`) | `0.3.0` | `Apache-2.0` | Verified directly from `patrickgold/jetpref` `LICENSE` | Preferences & settings UI |
| `dev.patrickgold.compose.tooltip:tooltip` | `0.2.0-rc02` | `Apache-2.0` | Verified via upstream repo | Compose tooltips |

### 2.2 Test, Coverage & Benchmark Dependencies **[VERIFIED]**

| Maven Coordinate | Verified Version (`2a44855c`) | License (SPDX) | Verification Method | Scope |
| --- | --- | --- | --- | --- |
| `androidx.benchmark:benchmark-macro-junit4` | `1.4.1` | `Apache-2.0` | Google Maven / AOSP | `:benchmark` |
| `androidx.test.ext:junit` | `1.3.0` | `Apache-2.0` | Google Maven / AOSP | `androidTest` |
| `androidx.test.espresso:espresso-core` | `3.7.0` | `Apache-2.0` | Google Maven / AOSP | `androidTest` |
| `androidx.test.uiautomator:uiautomator` | `2.3.0` | `Apache-2.0` | Google Maven / AOSP | `:benchmark` / UI tests |
| `io.kotest:kotest-{assertions-core,property,runner-junit5}` + plugin | `6.1.11` | `Apache-2.0` | Verified via upstream repo | `test` |
| `org.jetbrains.kotlin:kotlin-test-junit5` | `2.3.20` | `Apache-2.0` | Maven Central / JetBrains | `test` |
| `org.jetbrains.kotlinx:kotlinx-coroutines-test` | `1.10.2` | `Apache-2.0` | Maven Central / JetBrains | `test` |
| `org.jetbrains.kotlinx.kover` | `0.9.8` | `Apache-2.0` | Maven Central / JetBrains | Coverage plugin |
| `app.cash.turbine:turbine` | `1.2.1` | `Apache-2.0` | Verified via upstream repo | Flow `test` |

---

## 3. Rust / Native Dependencies (`:lib:native`) **[VERIFIED]**

The module [`:lib:native`](../lib/native/src/main/rust/Cargo.toml) builds a static Rust library (`fl_native_rust`) depending on a local `dummy` crate ([`libnative/dummy`](../libnative/dummy/Cargo.toml)) and `jni = "0.21.1"`.

### 3.1 Verified Crate Graph (`lib/native/src/main/rust/Cargo.lock`)
- **Direct external crate**: `jni 0.21.1` (`MIT OR Apache-2.0`).
- **Transitive crates pinned in `Cargo.lock`** (15+ crates): `bytes 1.11.1`, `cesu8 1.1.0`, `cfg-if 1.0.4`, `combine 4.6.7`, `jni-sys 0.3.0`, `log 0.4.29`, `memchr 2.8.0`, `proc-macro2 1.0.106`, `quote 1.0.44`, `same-file 1.0.6`, `syn 2.0.114`, `thiserror 1.0.69`, `thiserror-impl 1.0.69`, `unicode-ident 1.0.23`, `walkdir 2.5.0` (plus Windows host/target-conditional crates `winapi-util`, `windows-link`, `windows-sys`, `windows-targets` that are not linked on Android ELF targets).
- All audited crates are permissively licensed (`MIT`, `Apache-2.0`, `MIT OR Apache-2.0`, or `Unlicense OR MIT`).

### 3.2 Compliance Gap & Remediation **[REMEDIATION REQUIRED]**
- **Verified Gap**: `com.mikepenz.aboutlibraries` scans Gradle/Maven graphs ONLY and **does NOT scan Cargo crates**. Any Rust crate compiled into shipped `.so` artifacts would silently be omitted from the in-app Third-Party Licenses screen unless tracked explicitly.
- **Decision & Action**:
  - **Option A (Preferred if `:lib:native` remains a stub)**: Remove the unused `:lib:native` Rust dummy stub from Akshar's build graph in Phase 1 to eliminate Rust toolchain build overhead, APK native bloat, and redundant Cargo license maintenance.
  - **Option B (Mandatory if Rust native code is used, e.g., for high-speed trie/FST NLP)**: Maintain manual attribution descriptors in `app/src/main/config/libraries/` (Phase 0 already added [`rust-jni.json`](../app/src/main/config/libraries/rust-jni.json) as an interim baseline) AND enforce `cargo-deny` (license allowlist) + `cargo-about` (notice generation) covering all 15+ transitive crates in CI before any release.

---

## 4. Bundled Assets, Drawables & Remediation Queue

### 4.1 Verified Clean Bundled Assets **[VERIFIED]**

| Asset / Source Path | Upstream Source | License | Required Attribution Action |
| --- | --- | --- | --- |
| `app/src/main/assets/ime/media/emoji/*.txt` (`root`, `en`, `de`, `es`, `fr`, `it`, `pt`) | Unicode CLDR v48 | `Unicode-3.0` | **[VERIFIED - ADDED IN PHASE 0]** Dedicated attribution entry added in [`app/src/main/config/libraries/unicode-cldr.json`](../app/src/main/config/libraries/unicode-cldr.json) + [`app/src/main/config/licenses/unicode-3.0.json`](../app/src/main/config/licenses/unicode-3.0.json) and `THIRD_PARTY_NOTICES.md`. |
| `ic_accessibility_one_handed.xml`, `inline_autofill_chip_bg.xml`, `lib/compose/.../KeyboardForwardDelete.kt` | Android Open Source Project (AOSP) | `Apache-2.0` | Preserve AOSP file headers and include AOSP attribution in `NOTICE`. |
| `ic_incognito*.xml` | Pictogrammers Material Design Icons | `Apache-2.0` | Covered by [`app/src/main/config/libraries/pictogrammers-material-icons.json`](../app/src/main/config/libraries/pictogrammers-material-icons.json). |
| Material Symbols / Icons | Google Material Icons | `Apache-2.0` | Covered by [`app/src/main/config/libraries/google-material-icons.json`](../app/src/main/config/libraries/google-material-icons.json). |

### 4.2 Flagged Assets & Remediation Queue **[REMEDIATION REQUIRED]**

| Severity | Asset Path | Size / Scale | Verified Defect | Mandatory Remediation & Gate |
| --- | --- | --- | --- | --- |
| **CRITICAL (Blocker)** | `app/src/main/assets/ime/languagepack/org.florisboard.hanshapebasedbasicpack/han.sqlite3` (+ `extension.json`) | `7.43 MB` (`7.1 MiB` on disk) | **Conflicting license provenance**: `extension.json` declares `"license": "apache-2.0"`, while upstream [`LANGUAGEPACKS-CHINESE.md`](../LANGUAGEPACKS-CHINESE.md) cites `fcitx5-table-extra` (**GPL-3.0-or-later**) and includes **Boshiamy** tables (historically proprietary/encumbered). | **REMOVE in Phase 1** (Days 2–7 Alpha). Eliminates GPL-3.0 incompatibility with Apache-2.0, avoids Boshiamy IP exposure, and immediately saves ~7.1 MiB in APK size. |
| **HIGH (Pre-Release Blocker)** | `app/src/main/assets/ime/dict/data.json` | `808 KB` (`789 KiB`), `49,981` English words | **Zero documented provenance or license**: Loaded by `LatinLanguageProvider.kt`, but no copyright holder, corpus source, or license is recorded anywhere in the repo. | **REPLACE in Phase 2** (before any public Beta/Release) with a verified, openly licensed English frequency wordlist (e.g., SCOWL / Wiktionary / Wikimedia-derived list with documented permissive license and attribution manifest). |
| **MEDIUM (Hygiene)** | `app/src/main/config/licenses/icu4c.json` & `app/src/main/config/libraries/icu4c.json` | `26 KB` | Upstream `2a44855c` had JSON key typo `"url:"` (trailing colon) in `licenses/icu4c.json` (**fixed in Phase 0**), AND ICU4C native C library is no longer bundled in `2a44855c`. | `"url:"` → `"url"` fixed in Phase 0; verify zero ICU4C native linkage in build outputs and remove stale `icu4c.json` config entries in Phase 1 once confirmed unused. |

---

## 5. Multi-Layer Asset & ML Licensing Governance **[POLICY / TARGET]**

> [!CAUTION]
> **Never assume a repository's source-code license covers its datasets, trained weights, fonts, or artwork.** In machine learning and linguistics projects, code is frequently MIT/Apache-2.0 while weights or corpora carry `CC BY-NC` (non-commercial) or restrictive terms that legally break open-source redistribution and app-store publishing.

Every external asset introduced into Akshar MUST be recorded in a checked-in provenance manifest (`docs/ASSET_PROVENANCE.json` or per-asset `PROVENANCE.md`) across five independent layers:

| Asset Layer | Allowed Licenses for Bundled / Shipped Artifacts | Explicitly Forbidden in Apache-2.0 Releases | Examples in Akshar |
| --- | --- | --- | --- |
| **1. Source Code** | `Apache-2.0`, `MIT`, `BSD-2/3-Clause`, `ISC`, `MPL-2.0` (file-level, clearly isolated) | `GPL-*`, `AGPL-*`, `SSPL`, proprietary source in Offline Edition | Kotlin/KMP modules, Swift iOS host, Rust crates (if retained) |
| **2. Linguistic Corpora & Dictionaries** | `CC0-1.0`, `MIT`, `Apache-2.0`, `BSD-*`, `CC-BY-4.0`, `CC-BY-SA-4.0` (when dictionary data is clearly separated as standalone data pack with share-alike attribution), public domain | Unattributed scrapes (`data.json`), `CC BY-NC-*`, proprietary dictionaries, GPL-encumbered tables (`han.sqlite3`) | Nepali frequency lexicon, n-gram tables, transliteration gold pairs, replacement English lexicon |
| **3. ML Model Weights** | `MIT`, `Apache-2.0`, `CC-BY-4.0`, `CC0-1.0` (for open downloadable packs); proprietary SDKs strictly isolated to opt-in Full Edition only | **`CC BY-NC-4.0`** (e.g., **Meta NLLB-200** - explicitly excluded), non-redistributable weights | IndicTrans2 Distilled-200M (`MIT`), OPUS-MT (`CC-BY-4.0`), MediaPipe `face_landmarker.task` (`Apache-2.0`), Vosk/Whisper (`Apache-2.0`/`MIT`) |
| **4. Fonts** | `OFL-1.1` (SIL Open Font License), `Apache-2.0`, `UFL` | Proprietary/OEM-extracted fonts, unlicensed Devanagari fonts | Noto Sans Devanagari (`OFL-1.1`), Mukta (`OFL-1.1`) if bundled |
| **5. Artwork, Stickers & Audio** | Original Akshar creations (`Apache-2.0` or `CC-BY-4.0`), `CC0-1.0`, `Apache-2.0`, `MIT` | Scraped memes/stickers, unlicensed cultural illustrations, proprietary icon packs | Nepali festival/cultural sticker packs, key-click sound assets, app icons |

---

## 6. SBOM Generation & Continuous Compliance Workflow **[POLICY / TARGET]**

```mermaid
flowchart LR
    PR["Pull Request / Dependency Change"] --> G1["AboutLibraries Export & Config Check"]
    PR --> G2["Asset Provenance Schema Gate"]
    PR --> G3{"Rust :lib:native active?"}
    G3 -- "Yes" --> G4["cargo-deny + cargo-about"]
    G3 -- "No (Removed)" --> G5["Skip Cargo Audit"]
    G1 --> REL["Release Tag Build"]
    G2 --> REL
    G4 --> REL
    G5 --> REL
    REL --> SBOM["Generate CycloneDX SBOM (JSON + XML)"]
    REL --> UI["Bundle Verified AboutLibraries JSON in APK/AAB"]
    SBOM --> ATT["Attach SBOM + NOTICE + SHA256SUMS to GitHub Release"]
```

### Concrete Compliance Controls
1. **Runtime Attribution UI**: `com.mikepenz.aboutlibraries` compiles Gradle dependency licenses + manual entries in `app/src/main/config/{libraries,licenses}/` into the in-app **Third-Party Licenses** screen (`ThirdPartyLicensesScreen`).
2. **Release CycloneDX SBOM**: CI runs the CycloneDX Gradle plugin (`org.cyclonedx.bom`) on every tagged release (and `cargo-cyclonedx` if Rust is retained), publishing `akshar-offline-sbom.cdx.json` and `akshar-full-sbom.cdx.json` alongside release artifacts.
3. **Pull Request Dependency Gate**: Any PR modifying `gradle/libs.versions.toml`, `Cargo.toml`, or `app/src/main/assets/` must document:
   - Exact upstream URL and version/commit.
   - Verified SPDX license identifier (separately for code vs data/weights/fonts).
   - Required attribution text (added to `NOTICE` and/or `app/src/main/config/`).
   - Edition eligibility (`Offline + Full` vs `Full-only`).

---

## 7. Distribution Channel & Edition Compatibility Matrix **[POLICY / TARGET]**

To preserve strict open-source purity for privacy-conscious users and F-Droid while allowing optional convenience modules on Google Play / GitHub Releases, Akshar defines two clean product flavors. Since `v0.9.0-alpha.1` there is a third flavor between them, the Offline Complete Edition (`voice` flavor; called Offline Voice during development): the Strict Offline Edition plus the microphone and the bundled Shrota voice model, still without `INTERNET`. It is the edition built for Google Play from that release on and is also published on GitHub Releases; F-Droid carries the Strict Offline Edition only. The table states the policy for the two outer flavors:

| Distribution Requirement | Strict Offline Edition (`offline` flavor) | Full Edition (`full` flavor) |
| --- | --- | --- |
| **Target Channels** | **F-Droid**, GitHub Releases, Obtainium | Google Play Store, GitHub Releases |
| **`INTERNET` Permission** | **ABSENT** (verified by automated merged-manifest test) | Present ONLY if an online module is enabled; still off-by-default |
| **Proprietary SDKs (e.g., Google ML Kit Digital Ink)** | **STRICTLY EXCLUDED** (zero closed-source binaries) | Isolated behind optional feature/provider interface; opt-in download only |
| **Anti-Features (F-Droid)** | **Zero** (`NonFreeNet`, `NonFreeDep`, `Tracking`, `Ads` all absent) | Transparently discloses optional opt-in services (e.g., Google Speech / ML Kit) |
| **Reproducible Builds** | Target for F-Droid reproducible build verification (pinned JDK/Gradle/NDK versions, zero timestamps in generated resources) | Signed release bundle (AAB/APK) with reproducible dependency locks |
| **Apple App Store (iOS Companion)** | N/A (iOS uses Swift host + Apache-2.0 KMP `:core:nepali-linguistics` XCFramework) | App Store distribution with matching Apache-2.0 license notice & zero third-party ad/analytics SDKs |

---

## 8. Licensing Compliance Checklist

- [x] **Phase 0**: Fix `"url:"` typo in `app/src/main/config/licenses/icu4c.json`; add root `NOTICE` and `THIRD_PARTY_NOTICES.md`; add CLDR v48 Unicode-3.0 entry (`unicode-cldr.json` / `unicode-3.0.json`) and interim `rust-jni.json` to `app/src/main/config/`.
- [x] **Phase 1-2**: Delete `han.sqlite3` (7.43 MB) and `HanShapeBasedLanguageProvider`; replace unattributed `app/src/main/assets/ime/dict/data.json` with audited SCOWL `en_US` + `PROVENANCE.json`; verify zero ICU4C native linkage and remove stale `icu4c.json` files.
- [x] **Issue #35 (SBOM & Full Audit)**: Add canonical `docs/ASSET_PROVENANCE.json`, bundle `NOTICE` in `app/src/main/assets/license/notice.txt` for `ProjectLicenseScreen`, expand in-app AboutLibraries configs (FlorisBoard, AOSP, Rust Cargo crates, CLDR Nepali annotations, Leipzig `CC-BY-4.0`, transparent unknown-data-license disclosure for owner-authorized headwords), wire deterministic CycloneDX 1.5 SBOMs (Offline APK, Full APK, Rust Cargo, Website npm) + APK compliance validation into `android.yml` and `release.yml`.
