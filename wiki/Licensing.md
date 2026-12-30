# Licensing & Third-Party Notices

**Akshar (अक्षर)** maintains strict, transparent separation between **Apache License 2.0 application/engine source code** and **openly licensed third-party libraries and linguistic data packs**.

> [!NOTE]
> This page summarizes Akshar's verified licensing structure for users and developers and is not formal legal advice. Canonical legal documents live in [`LICENSE`](https://github.com/Rajsitaula/akshar/blob/main/LICENSE), [`NOTICE`](https://github.com/Rajsitaula/akshar/blob/main/NOTICE), [`THIRD_PARTY_NOTICES.md`](https://github.com/Rajsitaula/akshar/blob/main/THIRD_PARTY_NOTICES.md), [`docs/LICENSING.md`](https://github.com/Rajsitaula/akshar/blob/main/docs/LICENSING.md), and [`sdk/LICENSING.md`](https://github.com/Rajsitaula/akshar/blob/main/sdk/LICENSING.md). An interactive view is also available in the Android app under **Settings → About → Third-party licenses** (AboutLibraries).

---

## 1. Primary Source Code License (`Apache-2.0`)

Akshar's source code (Android `:app`, `:lib/*`, KMP `:core:nepali-linguistics`, `ios/`, `sdk/`, `tools/`, `benchmarks/tools/`, `website/`) is licensed under the **[Apache License, Version 2.0](https://github.com/Rajsitaula/akshar/blob/main/LICENSE)**.

### Upstream FlorisBoard Attribution & Contributor Notice
Akshar is an independent Apache-2.0 derivative of **[FlorisBoard](https://github.com/florisboard/florisboard)** (`Copyright 2020–2026 The FlorisBoard Contributors`, baseline commit **`2a44855c7fcce943a2d3b2092fe45808037ad258`**):
- All original FlorisBoard and AOSP copyright headers are preserved verbatim; modified upstream files carry `Modified 2026 by The Akshar Contributors` directly beneath (Apache-2.0 §4(b)).
- Full upstream Git history is intentionally preserved for transparent provenance. As a result, **historical FlorisBoard contributors appear in GitHub's contributor count alongside Akshar's contributors - this reflects upstream historical authorship only and does not imply they actively maintain, sponsor, or endorse Akshar.**
- Akshar maintains its own independent [AI-Assisted Development Policy](AI-Assisted-Development) (**Built with AI. Maintained by humans. Open to everyone.**) while fully respecting FlorisBoard's independent human-only upstream AI policy (never submitting AI-generated contributions upstream to `florisboard/florisboard`).

---

## 2. Code vs. Linguistic Data License Separation

Akshar never mixes copyleft dictionary rows into Apache-2.0 Kotlin or Swift source files. Every linguistic dataset is loaded cleanly at runtime from separable assets with SHA-256 `PROVENANCE.json` manifests:

| Component / Dataset | Path | Origin / Attribution | License | Separation & Notes |
| :--- | :--- | :--- | :--- | :--- |
| **Akshar Source & Built-In Starter Lexicons** | `core/nepali-linguistics/`, `app/`, `sdk/`, `ios/`, `website/`, `tools/` | The Akshar Contributors (+ FlorisBoard Contributors in derived Android files) | **`Apache-2.0`** | Includes provisional starter fallback (`1,575` Nepali words + `110` bigrams; ~400 English starter words). Zero LGPL rows compiled into code. |
| **Nepali Lexicon (`ne_NP`, <!--lex:entries-->196,585<!--/lex--> entries)** | `app/src/main/assets/ime/dict/ne_NP/` | Madan Puraskar Pustakalaya (MPP), Nepal via LibreOffice Dictionaries (<!--lex:from-hunspell-->49,931<!--/lex--> entries, `LGPL-2.1-only`); the project's own lists; single words admitted on the evidence of open sources | **Each part keeps its own licence** (parts: <!--lex:licence-parts-->LGPL-2.1-only AND CC-BY-4.0 AND CC-BY-3.0 AND LicenseRef-CC-BY-2.0-FR AND CC0-1.0 AND Apache-2.0 AND MIT<!--/lex-->) | Ships verbatim `LICENSE_LGPL-2.1.txt`, `README_ne_NP.txt`, `PROVENANCE.json`, AboutLibraries entries, and reproducible build script (`tools/dict-pipeline/build_dictionaries.py`). Sources, licences, attribution and the open licence decisions: [Lexicon provenance](https://github.com/Rajsitaula/akshar/blob/main/docs/LEXICON_PROVENANCE.md). |
| **SCOWL English Wordlist (`en_US`, 58,000 words)** | `app/src/main/assets/ime/dict/en_US/` & `data.json` | Kevin Atkinson & SCOWL Contributors (+ Ispell BSD affix) via LibreOffice | **SCOWL Permissive (`MIT`/BSD-style)** | Replaced unattributed upstream `data.json`; ships `README_en_US.txt`, `PROVENANCE.json`, and AboutLibraries entry. Frequencies provisional. |
| **Akshar Community Corpus & Benchmark Seeds** | `corpus/datasets/human-verified/`, `benchmarks/datasets/`, Akshar Lab exports | The Akshar Contributors & Community | **`CC0-1.0`** | Public domain dedication for original Nepali linguistic contributions and benchmark suites. |
| **Unicode CLDR v48 Emoji Data** | `app/src/main/assets/ime/media/emoji/*.txt` | Unicode, Inc. (1991–2026) | **`Unicode-3.0`** | Explicit AboutLibraries notice in `app/src/main/config/`. |
| **Leipzig Nepali Corpus Calibration (`20,493` frequencies + `12,000` bigrams)** | `tools/dict-pipeline/sources/nepali_extended/leipzig_nep_news_2020_100k_*.tsv.gz` -> `akshar_ne_v1.akd` | University of Leipzig Corpora Collection (`nep_news_2020_100K`) | **`CC-BY-4.0`** | Aggregate word frequencies and adjacent word-pair bigram weights only (zero raw sentences); AboutLibraries entry bundled. |
| **Extended Nepali Headword & Word-Form Vocabulary (quarantined `2026-12-24`)** | Not in the source tree; read by no build. Present only in the APKs of `v0.5.0-alpha.1` to <!--lex:released-tag-->v0.8.0-alpha.1<!--/lex--> | [`bikashpadhikari/nepali-brihat-sabdakosh-json`](https://github.com/bikashpadhikari/nepali-brihat-sabdakosh-json) (underlying: Nepal Academy's *Nepali Brihat Sabdakosh*, extracted from a third-party Android app) | **Unknown Data License** *(repo MIT covers code only; no written permission obtained)* | Word forms only (zero definitions). The released APKs named in the second column were not changed; the lexicon of the source tree does not contain these lists. |
| **Devanagari Display Fonts (`Yatra One`, `Kalam Bold`, `Rozha One`)** | `app/src/main/res/font/akshar_art_*.ttf` | Indian Type Foundry & Catherine Leigh Schmidt (via Google Fonts) | **`OFL-1.1`** | Three unmodified SIL Open Font License 1.1 `.ttf` files powering offline artistic Devanagari text stickers; audited in [`docs/ASSET_PROVENANCE.json`](https://github.com/Rajsitaula/akshar/blob/main/docs/ASSET_PROVENANCE.json) and in-app AboutLibraries. |
| **Fluent Emoji, Flat Style (Emoji Studio parts pack, 969 emoji)** | `app/src/main/assets/ime/emojistudio/` | Microsoft Corporation ([`microsoft/fluentui-emoji`](https://github.com/microsoft/fluentui-emoji) @ `1ffb34c752ecf5d402f04cfb4b392c77f57c54bc`) | **`MIT`** | Modified: converted to plain outlines, split into reusable parts and recombined on the device. The licence text ships with the pack (`LICENSE-FLUENT-EMOJI.txt`) and in `NOTICE`, the in-app `notice.txt`, `THIRD_PARTY_NOTICES.md` and AboutLibraries; every file is listed with its checksum in the pack's `PROVENANCE.json` and audited in [`docs/ASSET_PROVENANCE.json`](https://github.com/Rajsitaula/akshar/blob/main/docs/ASSET_PROVENANCE.json). No other style of the set and no artwork of Google's Emoji Kitchen is used. |
| **NikitHamal/transliteration Reference & Benchmarking Scripts** | `benchmarks/tools/`, `docs/research/`, adapted KMP rules | Nikit Hamal ([`NikitHamal/transliteration`](https://github.com/NikitHamal/transliteration)) | **`MIT`** | Preserved MIT attribution in `NOTICE`, in-app `notice.txt`, and `THIRD_PARTY_NOTICES.md`. These rules contain no model weights; the model files that the builds carry are the next two rows. |
| **TransliterationLM v8_compact Model Files (All Editions)** | `app/src/neuralModel/assets/ime/translit/tlm-v8-compact/` | <!--translit:tpn-source-->Copyright (c) 2026 Nikit Hamal ([`NikitHamal/transliteration-lm`](https://huggingface.co/NikitHamal/transliteration-lm) @ `ac9a8b83b795b9c981a8db4250cb46d893c03b25`, `v8_compact/` and `LICENSE`)<!--/translit--> | <!--translit:tpn-licence-->**MIT** (upstream's licence text is bundled as `LICENSE`, see [upstream](https://huggingface.co/NikitHamal/transliteration-lm/blob/ac9a8b83b795b9c981a8db4250cb46d893c03b25/LICENSE); full text below)<!--/translit--> | <!--translit:wiki-notes-->TransliterationLM v8_compact by Nikit Hamal (https://huggingface.co/NikitHamal/transliteration-lm), Copyright (c) 2026 Nikit Hamal, licensed under the MIT License. Changes: none. Bundled byte for byte in every edition (Strict Offline, Offline Complete and Full). A separate work from the Apache-2.0 code; neither licence extends to the other.<!--/translit--> |
| **Shrota Tiny v9 Voice Model Files (Offline Complete and Full Editions)** | `app/src/shrota/assets/voice/shrota/` | <!--voice:tpn-source-->Copyright (c) 2026 Nikit Hamal ([`NikitHamal/asr`](https://github.com/NikitHamal/asr) @ `53151b0284a223083e7c70c63807cb37c5250645`, `model_tiny_v8/`; identical to [`NikitHamal/shrota-tiny-v9`](https://huggingface.co/NikitHamal/shrota-tiny-v9) @ `2aedf7a838cb6a9c8d33944a6df924af78ae92b4`)<!--/voice--> | <!--voice:tpn-licence-->**CC BY 4.0** ([`CC-BY-4.0`](https://creativecommons.org/licenses/by/4.0/); upstream's notice is bundled as `LICENSE-MODELS.md`, see [upstream](https://github.com/NikitHamal/asr/blob/60cd2c611d51a2655e4c7453c0ab95d7183f0a68/LICENSE-MODELS.md))<!--/voice--> | <!--voice:wiki-notes-->Powered by Shrota ASR by Nikit Hamal (https://github.com/NikitHamal/asr), licensed under CC BY 4.0 (https://creativecommons.org/licenses/by/4.0/). Changes: none. Bundled byte for byte in the Offline Complete and Full Editions only. A separate work from the Apache-2.0 code; neither licence extends to the other.<!--/voice--> |
| **Akshar Nepali Word Language Model (`open-sa` pack, All Editions)** | `app/src/main/assets/ime/lm/ne_NP/open-sa/` | <!--lm:tpn-source-->Google / OpenSLR 54 contributors (transcripts only), Nepali Wikipedia contributors, and Nepali Wikibooks contributors; built offline by `tools/lm/lmbuild.py`<!--/lm--> | <!--lm:tpn-licence-->**CC BY-SA 4.0** ([`CC-BY-SA-4.0`](https://creativecommons.org/licenses/by-sa/4.0/); full legal code bundled as `LICENSE`)<!--/lm--> | <!--lm:wiki-notes-->Akshar Nepali language model, pack open-sa. Derived from: Large Nepali ASR training data set, OpenSLR 54, copyright Google (O. Kjartansson et al.: Crowd-Sourced Speech Corpora for Javanese, Sundanese, Sinhala, Nepali, and Bangladeshi Bengali. SLTU 2018). CC BY-SA 4.0. Transcripts only. Nepali Wikibooks contributors, dump of 2026-12-01, https://ne.wikibooks.org/ (CC BY-SA 4.0). Nepali Wikipedia contributors, dump of 2026-12-01, https://ne.wikipedia.org/ (CC BY-SA 4.0). Bundled offline in every edition (Strict Offline, Offline Complete and Full) (2.48 MB, 94,301 words) as a separately licensed `CC-BY-SA-4.0` data pack for voice dictation and typing; separate from Akshar's Apache-2.0 source code and from the Nepali lexicon.<!--/lm--> |

---

## 3. Software Dependencies Overview

All direct Maven, Cargo, and npm dependencies are verified in [`THIRD_PARTY_NOTICES.md`](https://github.com/Rajsitaula/akshar/blob/main/THIRD_PARTY_NOTICES.md) with **zero `-SNAPSHOT` artifacts**:

- **Android / KMP (`gradle/libs.versions.toml`):** AndroidX (`Activity`, `Compose BOM 2026.03.01`, `Core`, `Emoji2`, `Navigation`, `Room 2.8.4`, `Window`), Kotlin `2.3.20`, Coroutines, Serialization, Coil 3 (without network fetchers), Cache4k, AboutLibraries, JetPref, Compose Tooltip, Kotest, Turbine (`Apache-2.0`), and MaterialKolor (`MIT`).
- **Native / Rust (`:lib:native`):** `jni 0.21.1` (`Apache-2.0 OR MIT`) and locked permissive transitive crates (`MIT` / `Apache-2.0` / `Unlicense`).
- **Website & Akshar Lab (`website/package.json`):** Svelte, SvelteKit, `@sveltejs/adapter-node`, Vite, `pg`, Vitest (`MIT`), TypeScript (`Apache-2.0`) - deployed independently from mobile apps.
- **Icons & Docs:** AOSP drawables, Google Material Icons, Pictogrammers Material Icons (`Apache-2.0`); Contributor Covenant v2.1 (`CC BY 4.0`).

---

## 4. Reproducible CycloneDX 1.5 SBOMs & Provenance Verification

Every CI build ([`android.yml`](https://github.com/Rajsitaula/akshar/blob/main/.github/workflows/android.yml)) and GitHub Release ([`release.yml`](https://github.com/Rajsitaula/akshar/blob/main/.github/workflows/release.yml)) automatically generates and validates four byte-for-byte reproducible **CycloneDX 1.5 JSON SBOMs** via [`tools/sbom/generate_sbom.py`](https://github.com/Rajsitaula/akshar/blob/main/tools/sbom/generate_sbom.py) and [`tools/sbom/validate_compliance.py`](https://github.com/Rajsitaula/akshar/blob/main/tools/sbom/validate_compliance.py):
- `akshar-<tag>-offline-<variant>.cdx.json` - Strict Offline Android variant (Gradle resolved runtime classpath + SHA-256 digests, Android ELF Rust crates, bundled assets, zero `INTERNET`/`RECORD_AUDIO` manifest verification).
- `akshar-<tag>-full-<variant>.cdx.json` - Full Android variant (includes `RECORD_AUDIO` voice-typing metadata alongside resolved runtime dependencies and assets).
- `akshar-<tag>-rust.cdx.json` - Rust native JNI library (`lib/native/src/main/rust/Cargo.lock`).
- `akshar-<tag>-website.cdx.json` - Official Website & Akshar Lab (`website/package-lock.json`).

All bundled assets under `app/src/main/assets/` and bundled font/sticker resources are audited 100% against [`docs/ASSET_PROVENANCE.json`](https://github.com/Rajsitaula/akshar/blob/main/docs/ASSET_PROVENANCE.json), and shipped APKs are verified to contain synced `project_license.txt`, `notice.txt`, `LICENSE_LGPL-2.1.txt`, `README_ne_NP.txt`, `README_en_US.txt`, and compiled `aboutlibraries.json` (with stale unused `icu4c` removed). Original Apache-2.0 Nepali character VectorDrawables (`app/src/main/res/drawable/akshar_sticker_*.xml`) and three unmodified SIL OFL 1.1 Devanagari fonts (`app/src/main/res/font/akshar_art_*.ttf`) are audited in `docs/ASSET_PROVENANCE.json` with zero proprietary fonts or third-party binary model weights bundled.

## 5. Completed Upstream Provenance Remediations & Permanent Exclusions

Both inherited upstream audit defects from FlorisBoard `2a44855c` have been **remediated**:
1. **Removed `han.sqlite3` (7.43 MB):** Removed in Phase 1 along with `HanShapeBasedLanguageProvider` due to conflicting GPL-3.0 / Apache-2.0 provenance and Boshiamy IP concerns (guarded permanently in CI).
2. **Replaced unattributed `ime/dict/data.json` (808 KB):** Replaced in Phase 2 with a reproducibly generated, license-audited SCOWL `en_US` wordlist and `PROVENANCE.json`.
3. **Removed stale `icu4c.json` AboutLibraries entry:** Removed after verifying zero ICU4C native linkage; added FlorisBoard, AOSP, Rust Cargo, CLDR Nepali, Leipzig `CC-BY-4.0`, and transparent unknown-data-license headword notices in-app alongside bundled Apache-2.0 `NOTICE`.

**Permanently prohibited in Akshar:** `CC-BY-NC-*` / `CC-BY-ND-*` assets (e.g., Meta NLLB-200 weights), proprietary fonts (`Preeti.ttf`), proprietary keyboard databases, GPL/AGPL tables inside Apache-2.0 code, and raw scraped web prose.

For third-party SDK integrators choosing between **Path A (100% Apache-2.0 Code-Only)**, **Path B (Code + Full Dictionaries)**, and **Path C (Code + CC0/Custom Data)**, see [Akshar SDK](Akshar-SDK) and [`sdk/LICENSING.md`](https://github.com/Rajsitaula/akshar/blob/main/sdk/LICENSING.md).

---

## Related Wiki Pages & Source Links

- **Wiki:** [Upstream FlorisBoard](Upstream-FlorisBoard) · [Akshar SDK](Akshar-SDK) · [Akshar Corpus](Akshar-Corpus) · [AI-Assisted Development](AI-Assisted-Development)
- **Repository:** [`LICENSE`](https://github.com/Rajsitaula/akshar/blob/main/LICENSE) · [`NOTICE`](https://github.com/Rajsitaula/akshar/blob/main/NOTICE) · [`THIRD_PARTY_NOTICES.md`](https://github.com/Rajsitaula/akshar/blob/main/THIRD_PARTY_NOTICES.md) · [`docs/LICENSING.md`](https://github.com/Rajsitaula/akshar/blob/main/docs/LICENSING.md)
