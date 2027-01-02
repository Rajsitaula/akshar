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
| **Nepali Lexicon (`ne_NP`, <!--lex:entries-->196,585<!--/lex--> entries)** | `app/src/main/assets/ime/dict/ne_NP/akshar_ne_v1.tsv`, `akshar_ne_v1.akd`, `akshar_ne_bigrams_v1.tsv`, `akshar_ne_aliases_v1.tsv`, `akshar_ne_roman_v1.tsv`, `PROVENANCE.json`, `LICENSE_LGPL-2.1.txt`, `README_ne_NP.txt` | Madan Puraskar Pustakalaya Hunspell dictionary via LibreOffice Dictionaries (`ne_NP.dic` / `ne_NP.aff`), the project's own lists, and the open sources of section 2.1 | See section 2.1 | **Each part keeps its own licence** (parts: <!--lex:licence-parts-->LGPL-2.1-only AND CC-BY-4.0 AND CC-BY-3.0 AND LicenseRef-CC-BY-2.0-FR AND CC0-1.0 AND Apache-2.0 AND MIT<!--/lex-->) | <!--lex:from-hunspell-->49,931<!--/lex--> entries are roots of the Hunspell dictionary or forms its affix rules make (`LGPL-2.1-only`, full text bundled in the APK); the rest are single words admitted on the evidence of open sources and the project's own lists. No definition or sentence of any source is included. |
| **SCOWL English Wordlist (`en_US`, 58,000 words)** | `app/src/main/assets/ime/dict/en_US/akshar_en_v1.tsv`, `app/src/main/assets/ime/dict/data.json`, `PROVENANCE.json`, `README_en_US.txt` | LibreOffice Dictionaries (`en_US.dic` / `en_US.aff`, SCOWL Size 60) | Kevin Atkinson & SCOWL Contributors | **Permissive (MIT/BSD-style SCOWL)** | Replaced unattributed upstream `ime/dict/data.json`; full `README_en_US.txt` notice bundled in APK |
| **Mixed-case names (brands, apps, companies, products)** | `app/src/main/assets/ime/dict/names/akshar_names_v1.txt`, `PROVENANCE.json` | Wikidata labels and aliases; `tools/dict-pipeline/sources/akshar/names_nepal.tsv` | Wikidata contributors & The Akshar Contributors | **CC0-1.0** / **Apache-2.0** | Names left as typed (`eSewa`); trademarks of their owners, no endorsement implied |
| **Unicode CLDR Nepali Emoji Annotations (`ne`, 267 entries)** | `app/src/main/assets/ime/emoji/akshar_emoji_ne.tsv`, `app/src/main/assets/ime/emoji/PROVENANCE.json` | Unicode CLDR v48 (`annotations/ne.xml`) + Akshar Romanized aliases | Unicode, Inc. & The Akshar Contributors | **Unicode-3.0** / **Apache-2.0** | 100% offline Devanagari + Romanized Nepali + English emoji keyword search |
| **Akshar Starter Lexicon & Corpus Seeds** | `core/nepali-linguistics/`, `corpus/datasets/human-verified/`, `benchmarks/datasets/` | Akshar Project | The Akshar Contributors | **Apache-2.0** (code/starter) / **CC0-1.0** (seed corpus & benchmarks) | Clearly marked provisional until expanded/verified by Nepali linguists & owner-supplied resources |

### 2.1 Nepali Lexicon: sources, licences and attribution

The three parts below are written by `tools/provenance/sync.py` from the `lexicon_manifest` of `app/src/main/assets/ime/dict/ne_NP/PROVENANCE.json`. Do not edit them by hand; run the tool after a rebuild of the lexicon.

<!-- AKSHAR:LEXICON:START id="summary" -->
The Nepali lexicon in this source tree (akshar_ne_v1, configuration base, built 2026-12-29) holds 196,585 entries, 489 word pairs and 488 aliases. Origin of the entries: 49,931 from the Madan Puraskar Pustakalaya Hunspell dictionary (its roots and the forms its affix rules make, LGPL-2.1-only); 303 from the project's own lists (Apache-2.0); 146,351 words admitted by the project's pipeline on the evidence of the open sources listed for the pack. Weights and word pairs are computed from aggregate counts of the corpora of the same pack; no sentence of any source is shipped. Packs in the file: base (LGPL-2.1-only AND CC-BY-4.0 AND CC-BY-3.0 AND LicenseRef-CC-BY-2.0-FR AND CC0-1.0 AND Apache-2.0). Read for name marks only, adding no entry: names (CC0-1.0 AND CC-BY-4.0 AND MIT). Not read by this build: open-sa (CC-BY-SA-4.0). No share-alike source (CC BY-SA, ODbL) is in the file. Licence of the combined file (owner decision of 2026-12-25): The combined file is offered under no single licence. Every part keeps the licence and the attribution of its source, and the record names them source by source; a word list or a count table carries the terms of the source it was taken from, and no label on the file replaces them. The Academy-derived word lists (a third-party dump of the Nepali Brihat Shabdakosh, no licence found for the data) are quarantined: they are not in the source tree and no build step reads them. Releases v0.5.0-alpha.1 to v0.8.0-alpha.1 shipped older lexicons that contained them (v0.8.0-alpha.1: 193,423 entries); those releases were not changed. Full record: `app/src/main/assets/ime/dict/ne_NP/PROVENANCE.json` (`lexicon_manifest`); readable form: `docs/LEXICON_PROVENANCE.md`.
<!-- AKSHAR:LEXICON:END id="summary" -->

<!-- AKSHAR:LEXICON:START id="sources-table" -->
| Source | Pack | Used for | Licence | Attribution and duty |
| :--- | :--- | :--- | :--- | :--- |
| Madan Puraskar Pustakalaya ne_NP Hunspell dictionary | `base` | vocabulary | `LGPL-2.1-only` | Madan Puraskar Pustakalaya (MPP), Patan Dhoka, Lalitpur, Nepal - Contributors: Amar Gurung, Bal Krishna Bal, Basanta Karki, Basanta Shrestha, Ishwor Sharma, Laxmi Prasad Khatiwada, Paras Pradhan, Prajol Shrestha, Subir Pradhanang. <https://github.com/LibreOffice/dictionaries/tree/master/ne_NP> |
| The project's own word lists (build_dictionaries.py, the engine's Lexicon*.kt lists, sources/akshar/offensive_ne.txt) | `base` | vocabulary | `Apache-2.0` | The Akshar Contributors. |
| Global Voices, Nepali monolingual text (OPUS v2018q4) | `base` | weights and word pairs (aggregate counts) | `CC-BY-3.0` | Global Voices (globalvoices.org); corpus prepared by OPUS (J. Tiedemann, 2012). Attribution. The licence version 3.0 is inferred from the policy page. <https://object.pouta.csc.fi/OPUS-GlobalVoices/v2018q4/mono/ne.txt.gz> |
| Tatoeba, Nepali sentences | `base` | weights and word pairs (aggregate counts) | `LicenseRef-CC-BY-2.0-FR` | Tatoeba contributors (tatoeba.org). Attribution (part of the sentences is CC0). <https://downloads.tatoeba.org/exports/per_language/npi/npi_sentences.tsv.bz2> |
| Mozilla Common Voice, Nepali sentence prompts | `base` | weights and word pairs (aggregate counts) | `CC0-1.0` | Mozilla Common Voice contributors. None (CC0). <https://github.com/common-voice/common-voice/tree/main/server/data/ne-NP> |
| Leipzig Corpora Collection, nep_news_2020_100K (aggregate tables made before this pipeline) | `base` | weights and word pairs (aggregate counts) | `CC-BY-4.0` | Leipzig Corpora Collection (Leipzig University), nep_news_2020_100K. D. Goldhahn, T. Eckart, U. Quasthoff: Building Large Monolingual Dictionaries at the Leipzig Corpora Collection: From 100 to 200 Languages. LREC 2012. Attribution; mark changes (the tables are filtered and rescaled). <https://downloads.wortschatz-leipzig.de/corpora/nep_news_2020_100K.tar.gz> |
| Aksharantar Nepali, Devanagari side of train and valid | `base` | evidence for admitted words | CC BY 4.0 (manual) and CC0 1.0 (mined) (as stated by the source) | Aksharantar Nepali, Devanagari side of train and valid <https://huggingface.co/datasets/ai4bharat/Aksharantar> |
| Unicode CLDR, Nepali locale data and emoji annotations (ne, ne_IN) | `base` | evidence for admitted words | Unicode License v3 (as stated by the source) | Unicode CLDR, Nepali locale data and emoji annotations (ne, ne_IN) <https://github.com/unicode-org/cldr> |
| GeoNames Nepal: alternate names tagged ne or dty | `base` | evidence for admitted words | CC BY 4.0 (as stated by the source) | GeoNames Nepal: alternate names tagged ne or dty <https://download.geonames.org/export/dump/> |
| nepali_transliteration package: dictionary, domain, name, place and surname words | `base` | evidence for admitted words | MIT (as stated by the source) | nepali_transliteration package: dictionary, domain, name, place and surname words <https://github.com/pratt778/nepali_transliteration> |
| NepaliKit data files (lemma, POS, NER, spelling and stop-word lists) | `base` | evidence for admitted words | MIT (as stated by the source) | NepaliKit data files (lemma, POS, NER, spelling and stop-word lists) <https://github.com/prabhashj07/nepalikit> |
| foss-np localization glossary (English-Nepali): Nepali words | `base` | evidence for admitted words | The Unlicense (public domain dedication) (as stated by the source) | foss-np localization glossary (English-Nepali): Nepali words <https://github.com/foss-np/np-l10n-glossary> |
| Google Nepali pronunciation lexicon (language-resources ne/data/lexicon.tsv) | `base` | evidence for admitted words | CC BY 4.0 (stated in the file header; repository code Apache 2.0) (as stated by the source) | Google Nepali pronunciation lexicon (language-resources ne/data/lexicon.tsv) <https://github.com/google/language-resources/blob/master/ne/data/lexicon.tsv> |
| Android Open Source Project Nepali resource strings (framework and apps) | `base` | evidence for admitted words | Apache 2.0 (as stated by the source) | Android Open Source Project Nepali resource strings (framework and apps) <https://android.googlesource.com/platform/> |
| Chromium Nepali translation bundles | `base` | evidence for admitted words | BSD 3-Clause (Chromium LICENSE) (as stated by the source) | Chromium Nepali translation bundles <https://github.com/chromium/chromium> |
| Flutter framework Nepali localizations | `base` | evidence for admitted words | BSD 3-Clause (as stated by the source) | Flutter framework Nepali localizations <https://github.com/flutter/flutter> |
| iso-codes Nepali names of countries (ISO 3166-1 and 3166-3) | `base` | evidence for admitted words | LGPL 2.1 or later (as stated by the source) | iso-codes Nepali names of countries (ISO 3166-1 and 3166-3) <https://salsa.debian.org/iso-codes-team/iso-codes> |
| Wikipedia Android app Nepali strings | `base` | evidence for admitted words | Apache 2.0 (as stated by the source) | Wikipedia Android app Nepali strings <https://github.com/wikimedia/apps-android-wikipedia> |
| Nepal provinces, districts and local levels (Nepali names) | `base` | evidence for admitted words | MIT (as stated by the source) | Nepal provinces, districts and local levels (Nepali names) <https://github.com/sagautam5/local-states-nepal> |
| Nepali Thesaurus th_ne_NP_v2 (Madan Puraskar Pustakalaya): headwords and one-word synonyms | `base` | evidence for admitted words | LGPL 2.1 (as stated by the source) | Nepali Thesaurus th_ne_NP_v2 (Madan Puraskar Pustakalaya): headwords and one-word synonyms <https://github.com/LibreOffice/dictionaries/tree/master/ne_NP> |
| nepali-canonical: standardised local level names | `base` | evidence for admitted words | CC BY 4.0 (as stated by the source) | nepali-canonical: standardised local level names <https://github.com/ritushishir/nepali-canonical> |
| TICO-19 Nepali (COVID-19 translations) | `base` | evidence for admitted words | CC0 1.0 (TICO-19 release) (as stated by the source) | TICO-19 Nepali (COVID-19 translations) <https://object.pouta.csc.fi/OPUS-tico-19/v2020-10-28/mono/ne.txt.gz> |
| tldr-pages Nepali (command help, OPUS) | `base` | evidence for admitted words | CC BY 4.0 (as stated by the source) | tldr-pages Nepali (command help, OPUS) <https://object.pouta.csc.fi/OPUS-tldr-pages/v2023-08-29/mono/ne.txt.gz> |
| PanLex expressions, variety npi-000 (20240301 dump, per-language file) | `base` | evidence for admitted words | CC0 1.0 (as stated by the source) | PanLex expressions, variety npi-000 (20240301 dump, per-language file) <https://huggingface.co/datasets/cointegrated/panlex-meanings/blob/main/data/npi.tsv> |
| Snowball stemmer Nepali test vocabulary (nepali/voc.txt) | `base` | evidence for admitted words | BSD 3-Clause (repository COPYING) (as stated by the source) | Snowball stemmer Nepali test vocabulary (nepali/voc.txt) <https://github.com/snowballstem/snowball-data/tree/main/nepali> |
| Nepali stop words and number words (spaCy lang/ne; Nepali_nlp) | `base` | evidence for admitted words | MIT (as stated by the source) | Nepali stop words and number words (spaCy lang/ne; Nepali_nlp) <https://github.com/explosion/spaCy/tree/master/spacy/lang/ne> |
| Tesseract OCR training word lists, nep (langdata and langdata_lstm) | `base` | evidence for admitted words | Apache 2.0 (as stated by the source) | Tesseract OCR training word lists, nep (langdata and langdata_lstm) <https://github.com/tesseract-ocr/langdata> |
| Wikidata: every label and alias in language ne | `base` | evidence for admitted words | CC0 1.0 (as stated by the source) | Wikidata: every label and alias in language ne <https://qlever.dev/api/wikidata> |
| Wikidata lexemes, Nepali (Q33823): lemmas and forms | `base` | evidence for admitted words | CC0 1.0 (as stated by the source) | Wikidata lexemes, Nepali (Q33823): lemmas and forms <https://qlever.dev/api/wikidata> |
| nepali-canonical: standardised local level names | `names` | name marks | `CC-BY-4.0` | nepali-canonical: standardised local level names (https://github.com/ritushishir/nepali-canonical) Attribution. <https://github.com/ritushishir/nepali-canonical> |
| GeoNames Nepal gazetteer, alternate names in Nepali | `names` | name marks | `CC-BY-4.0` | GeoNames Nepal gazetteer, alternate names in Nepali (https://download.geonames.org/export/dump/) Attribution to GeoNames. <https://download.geonames.org/export/dump/> |
| local-states-nepal: provinces, districts and local levels | `names` | name marks | `MIT` | local-states-nepal: provinces, districts and local levels (https://github.com/sagautam5/local-states-nepal) Keep the MIT notice (Copyright (c) Sagar Gautam). <https://github.com/sagautam5/local-states-nepal> |
| Wikidata Nepali labels and aliases (entities of Nepal, people, given names, surnames, countries) | `names` | name marks | `CC0-1.0` | Wikidata Nepali labels and aliases (entities of Nepal, people, given names, surnames, countries) (https://query.wikidata.org/sparql) None (public domain dedication). <https://query.wikidata.org/sparql> |
<!-- AKSHAR:LEXICON:END id="sources-table" -->

<!-- AKSHAR:LEXICON:START id="licence-status" -->
- Licence ids of the parts: `LGPL-2.1-only AND CC-BY-4.0 AND CC-BY-3.0 AND LicenseRef-CC-BY-2.0-FR AND CC0-1.0 AND Apache-2.0 AND MIT`. The licence ids of every source group named by the packs this build read, joined by AND: each part keeps its own licence and attribution. It is a list of the parts, not a licence chosen for the whole.
- No share-alike source (CC BY-SA, ODbL) is in the file.
- Licence of the combined file (owner decision of 2026-12-25): The combined file is offered under no single licence. Every part keeps the licence and the attribution of its source, and the record names them source by source; a word list or a count table carries the terms of the source it was taken from, and no label on the file replaces them.
- The project's own part (owner decision of 2026-12-25): What the project adds itself (the mechanisms that choose the admitted words, the ranking weights and the resources the project wrote) is offered under Apache-2.0, to the extent the project holds the relevant rights. Nothing changes for a third-party part: every source keeps its own licence and attribution, as the record names them.
<!-- AKSHAR:LEXICON:END id="licence-status" -->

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
| **ONNX Runtime (all editions)** | `com.microsoft.onnxruntime:onnxruntime-android` | `1.22.0` | **MIT** | Verified via `microsoft/onnxruntime` `LICENSE`; linked by every flavor as a prebuilt library from Maven Central: it runs the transliteration model in all three, and on-device voice typing in the `voice` and `full` flavors (in the `offline` flavor it runs the transliteration model and nothing else); ARM ABIs only |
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
| **Poppins v4.004 (App, Keyboard & Web UI Font)** | `app/src/main/res/font/akshar_poppins_{regular,medium,semibold,bold,extrabold}.ttf`, `website/static/fonts/Poppins-*.ttf`, `store/google-play/_src/fonts/Poppins-*.ttf` | Copyright 2020 The Poppins Project Authors ([Indian Type Foundry / Google Fonts](https://github.com/itfoundry/Poppins)) | **OFL-1.1** | Modified: app and website copies have the ten Devanagari digit mappings (U+0966 to U+096F) removed, because Poppins draws them as Latin digits (`tools/provenance/poppins_nepali_digits.py`); the store artwork copies are unmodified. Geometric Latin + Devanagari typeface for Akshar app UI, keyboard typography, and self-hosted website (`app/src/main/config/libraries/google-fonts-devanagari.json`) |
| **NikitHamal/transliteration rules & curated aliases** | `core/nepali-linguistics/src/commonMain/kotlin/org/akshar/linguistics/{NikitInspiredEnhancements,NepaliGrammarPostProcessor,DirectNepaliAliasesData}.kt` (opt-in, default **disabled**) | Copyright (c) 2026 Nikit Hamal ([`NikitHamal/transliteration`](https://github.com/NikitHamal/transliteration) @ `a555f6d3eb253aa35449f85121d07bf9aeda4722`) | **MIT** (full text below) | Adapted code concepts (`keys.rs`, `hybrid.rs`, `post.rs`) and an English-collision-filtered subset of `direct_ne.tsv`; these rules contain **no** model weights (`s2s.tlmw`, ONNX) and no `lex_ne.tsv`; the model files of builds made with neural transliteration are a separate entry (next row). `NikitHamal/Keyboard` (no license) is **not** used. See [ADR-0005](docs/adr/0005-nikit-transliteration-integration.md). |
| **TransliterationLM v11 model files (all editions)** | `app/src/neuralModel/assets/ime/translit/tlm-v11/{encoder.int8.onnx,decoder.int8.onnx,vocab.json,config.json,LICENSE}` | <!--translit:tpn-source-->Copyright (c) 2026 Nikit Hamal ([`NikitHamal/transliteration-lm`](https://huggingface.co/NikitHamal/transliteration-lm) @ `1bf1b137b6524d692fb4fc68e189fd3aa93b995a`, `standard/` and `LICENSE`)<!--/translit--> | <!--translit:tpn-licence-->**MIT** (upstream's licence text is bundled as `LICENSE`, see [upstream](https://huggingface.co/NikitHamal/transliteration-lm/blob/1bf1b137b6524d692fb4fc68e189fd3aa93b995a/LICENSE); full text below)<!--/translit--> | <!--translit:tpn-notes-->TransliterationLM v11 by Nikit Hamal (https://huggingface.co/NikitHamal/transliteration-lm), Copyright (c) 2026 Nikit Hamal, licensed under the MIT License. Changes: none. Bundled byte for byte in every edition (Strict Offline, Offline Complete and Full). A separate work from Akshar's Apache-2.0 code: neither licence extends to the other. Training data of the model: not stated by upstream (not verified). The model card and the repositories do not say what the weights were trained on, and Akshar has not established it. The author told the project on 2027-01-02 that no text of the Nepalipi benchmark was used, and showed it the training scripts of v11, which drop every word of that benchmark from the training pairs. Akshar has read those scripts and has not repeated the training; what the earlier model that v11 was trained from had seen is not known. Upstream's lexicons, counts and context resources (`lex_ne.tsv`, `lex_hi.tsv`, `subword_lm.tsv`, `freq_ne.bin`, `ctx_vocab.txt`, `ctx.int8.onnx`, `direct_ne.tsv`) are not bundled. SHA-256 values, the upstream revision and where each checksum comes from are in `docs/ASSET_PROVENANCE.json` and are checked by `tools/provenance/translit_model.py --check` and `tools/sbom/validate_compliance.py`. See `docs/architecture/NEURAL_TRANSLITERATION_RUNTIME.md`.<!--/translit--> |
| **Shrota ASR pipeline port & word-boundary rules (Offline Complete and Full Editions)** | `app/src/main/kotlin/dev/patrickgold/florisboard/ime/voice/shrota/{ShrotaFeatures,ShrotaCtc,ShrotaBoundary}.kt`, `app/src/shrota/assets/voice/shrota/boundary-rules.v1.json` | Copyright (c) 2026 Nikit Hamal ([`NikitHamal/asr`](https://github.com/NikitHamal/asr) @ `53151b0284a223083e7c70c63807cb37c5250645`) | **MIT** (same text as the NikitHamal/transliteration license below) | Kotlin port of `js/features.js`, `js/ctc.js` (greedy) and `js/boundary.js`; `boundary-rules.v1.json` is bundled unmodified. Powered by Shrota ASR. |
| **Shrota Tiny v9 model files (Offline Complete and Full Editions)** | `app/src/shrota/assets/voice/shrota/{model.int8.onnx,tokenizer.json,cmvn.json,LICENSE-MODELS.md}` | <!--voice:tpn-source-->Copyright (c) 2026 Nikit Hamal ([`NikitHamal/asr`](https://github.com/NikitHamal/asr) @ `53151b0284a223083e7c70c63807cb37c5250645`, `model_tiny_v8/`; identical to [`NikitHamal/shrota-tiny-v9`](https://huggingface.co/NikitHamal/shrota-tiny-v9) @ `2aedf7a838cb6a9c8d33944a6df924af78ae92b4`)<!--/voice--> | <!--voice:tpn-licence-->**CC BY 4.0** ([`CC-BY-4.0`](https://creativecommons.org/licenses/by/4.0/); upstream's notice is bundled as `LICENSE-MODELS.md`, see [upstream](https://github.com/NikitHamal/asr/blob/60cd2c611d51a2655e4c7453c0ab95d7183f0a68/LICENSE-MODELS.md))<!--/voice--> | <!--voice:tpn-notes-->Powered by Shrota ASR by Nikit Hamal (https://github.com/NikitHamal/asr), licensed under CC BY 4.0 (https://creativecommons.org/licenses/by/4.0/). Changes: none. Bundled byte for byte in the Offline Complete and Full Editions. A separate work from Akshar's Apache-2.0 code: neither licence extends to the other. SHA-256 values, the upstream revisions and the evidence of the relicensing are in `docs/ASSET_PROVENANCE.json` and are checked by `tools/provenance/voice_model.py --check` and `tools/sbom/validate_compliance.py`. Not present in the Strict Offline Edition. See `docs/architecture/VOICE_MODEL_DISTRIBUTION.md`.<!--/voice--> |
| **Akshar Nepali Word Language Model, `open-sa` pack (all editions)** | `app/src/main/assets/ime/lm/ne_NP/open-sa/{ne-open-sa-3g-p1e-6g.aklm,PACK.json,LICENSE}` | <!--lm:tpn-source-->Google / OpenSLR 54 contributors (transcripts only), Nepali Wikipedia contributors, and Nepali Wikibooks contributors; built offline by `tools/lm/lmbuild.py`<!--/lm--> | <!--lm:tpn-licence-->**CC BY-SA 4.0** ([`CC-BY-SA-4.0`](https://creativecommons.org/licenses/by-sa/4.0/); full legal code bundled as `LICENSE`)<!--/lm--> | <!--lm:tpn-notes-->Akshar Nepali language model, pack open-sa. Derived from: Large Nepali ASR training data set, OpenSLR 54, copyright Google (O. Kjartansson et al.: Crowd-Sourced Speech Corpora for Javanese, Sundanese, Sinhala, Nepali, and Bangladeshi Bengali. SLTU 2018). CC BY-SA 4.0. Transcripts only. Nepali Wikibooks contributors, dump of 2026-12-01, https://ne.wikibooks.org/ (CC BY-SA 4.0). Nepali Wikipedia contributors, dump of 2026-12-01, https://ne.wikipedia.org/ (CC BY-SA 4.0). Bundled offline in every edition (Strict Offline, Offline Complete and Full) as `ne-open-sa-3g-p1e-6g.aklm` (2.48 MB, 94,301 words, order 3). Separate CC BY-SA 4.0 data pack under ime/lm/ne_NP/open-sa/. Built exclusively from CC BY-SA 4.0 sources; contains zero data from base, internal or quarantined sources, and is never merged into akshar_ne_v1.akd or Apache-2.0 source code. SHA-256 values, sources and privacy-audit results are pinned in `docs/ASSET_PROVENANCE.json` and `app/src/main/assets/ime/lm/ne_NP/open-sa/PACK.json` and checked by `tools/provenance/language_model.py --check` and `tools/sbom/validate_compliance.py`. See `docs/linguistics/LANGUAGE_MODEL.md`.<!--/lm--> |
| **Mukta (Store Assets Only)** | `store/google-play/_src/fonts/Mukta-*.ttf` | Copyright (c) 2014, Girish Dalvi, Ek Type | SIL OFL 1.1 | Google Play listing graphics only; **not** packaged in APK |
| **Fluent Emoji, Flat style (artwork of Emoji Studio)** | `app/src/main/assets/ime/emojistudio/{index.tsv,parts-*.tsv,PROVENANCE.json,LICENSE-FLUENT-EMOJI.txt}` | Copyright (c) Microsoft Corporation ([`microsoft/fluentui-emoji`](https://github.com/microsoft/fluentui-emoji) @ `1ffb34c752ecf5d402f04cfb4b392c77f57c54bc`) | **MIT** (full text below) | Modified: 969 Flat style emoji converted to plain outlines and split into reusable parts by `tools/emoji-studio/build_pack.py`; blended on the device, nothing fetched (`app/src/main/config/libraries/microsoft-fluent-emoji.json`) |
| **Yatra One (Artistic Sticker Font)** | `app/src/main/res/font/akshar_art_yatra_one.ttf` | Copyright 2014 The Yatra Project Authors ([Google Fonts](https://github.com/google/fonts/tree/main/ofl/yatraone)) | **OFL-1.1** | Unmodified open-source Devanagari calligraphy display font for offline Nepali stickers (`app/src/main/config/libraries/google-fonts-devanagari.json`) |
| **Kalam Bold (Artistic Sticker Font)** | `app/src/main/res/font/akshar_art_kalam_bold.ttf` | Copyright (c) 2014, Indian Type Foundry ([Google Fonts](https://github.com/google/fonts/tree/main/ofl/kalam)) | **OFL-1.1** | Unmodified open-source hand-brushed Devanagari font for offline Nepali stickers (`app/src/main/config/libraries/google-fonts-devanagari.json`) |
| **Rozha One (Artistic Sticker Font)** | `app/src/main/res/font/akshar_art_rozha_one.ttf` | Copyright (c) 2014, Indian Type Foundry ([Google Fonts](https://github.com/google/fonts/tree/main/ofl/rozhaone)) | **OFL-1.1** | Unmodified open-source Devanagari display poster font for offline Nepali stickers (`app/src/main/config/libraries/google-fonts-devanagari.json`) |

---

### Shrota Tiny v9 model files (CC BY 4.0): credit and training data

<!-- AKSHAR:VOICE-MODEL:START id="training-data" -->
**Credit for the model files.** Powered by Shrota ASR by Nikit Hamal (https://github.com/NikitHamal/asr), licensed under CC BY 4.0 (https://creativecommons.org/licenses/by/4.0/). Changes: none. Copyright (c) 2026 Nikit Hamal. The files come without warranties (section 5 of the licence). The credit does not mean that Shrota or Nikit Hamal endorses Akshar.

**Training data of the model.** Upstream states that the acoustic model was trained on the public datasets below and that they are not included in the model files. Akshar ships none of them. They are credited here so that every credit their licences could ask for is given, whichever way the open question about models and training data is answered (see `docs/research/SHROTA_TRAINING_DATA_LICENCES.md`).

| Dataset | Holder as credited | Licence | Source |
| --- | --- | --- | --- |
| OpenSLR 54 (Large Nepali ASR training data set) | Copyright 2016, 2017, 2018 Google, Inc. | CC BY-SA 4.0 | <https://www.openslr.org/54/> |
| FLEURS | Google | CC BY 4.0 | <https://huggingface.co/datasets/google/fleurs> |
| IndicVoices | AI4Bharat | CC BY 4.0 | <https://huggingface.co/datasets/ai4bharat/IndicVoices> |
<!-- AKSHAR:VOICE-MODEL:END id="training-data" -->

### Akshar Nepali Word Language Model (`open-sa` pack, CC BY-SA 4.0): attribution and sources

The block below is written by `tools/provenance/language_model.py` from `docs/ASSET_PROVENANCE.json` and `app/src/main/assets/ime/lm/ne_NP/open-sa/PACK.json`. Full CC BY-SA 4.0 legal code is bundled in `app/src/main/assets/ime/lm/ne_NP/open-sa/LICENSE` and in Settings -> About -> Third-party licenses.

<!-- AKSHAR:LANGUAGE-MODEL:START id="sources" -->
**Attribution.** Akshar Nepali language model, pack open-sa. Derived from: Large Nepali ASR training data set, OpenSLR 54, copyright Google (O. Kjartansson et al.: Crowd-Sourced Speech Corpora for Javanese, Sundanese, Sinhala, Nepali, and Bangladeshi Bengali. SLTU 2018). CC BY-SA 4.0. Transcripts only. Nepali Wikibooks contributors, dump of 2026-12-01, https://ne.wikibooks.org/ (CC BY-SA 4.0). Nepali Wikipedia contributors, dump of 2026-12-01, https://ne.wikipedia.org/ (CC BY-SA 4.0).

**Pack files (`app/src/main/assets/ime/lm/ne_NP/open-sa/`).** `ne-open-sa-3g-p1e-6g.aklm` (2,483,130 bytes, SHA-256 `13f33196f8f3d0732fa5ff51f880744ae30772b5306860c7715b8d08938c6d15`), `PACK.json` (manifest and reconstruction-guard record), and `LICENSE` (full CC BY-SA 4.0 legal code). Separate CC BY-SA 4.0 data pack under ime/lm/ne_NP/open-sa/. Built exclusively from CC BY-SA 4.0 sources; contains zero data from base, internal or quarantined sources, and is never merged into akshar_ne_v1.akd or Apache-2.0 source code.

| Source id | Attribution | Licence | Upstream URL | Raw SHA-256 |
| --- | --- | --- | --- | --- |
| `openslr54-transcripts` | Large Nepali ASR training data set, OpenSLR 54, copyright Google (O. Kjartansson et al.: Crowd-Sourced Speech Corpora for Javanese, Sundanese, Sinhala, Nepali, and Bangladeshi Bengali. SLTU 2018). CC BY-SA 4.0. Transcripts only. | `CC-BY-SA-4.0` | <https://www.openslr.org/54/> | `2e4379f4799a280ef71150bce91dc629cc87e89ae344db1ec1575b00c76740fa` |
| `wikimedia-newiki` | Nepali Wikipedia contributors, dump of 2026-12-01, https://ne.wikipedia.org/ (CC BY-SA 4.0). | `CC-BY-SA-4.0` | <https://dumps.wikimedia.org/newiki/20261201/newiki-20261201-pages-articles.xml.bz2> | `789a4e529937dc746f21ffd6ac7927d3049d169c18434eb8d80f66c7dac54b51` |
| `wikimedia-newikibooks` | Nepali Wikibooks contributors, dump of 2026-12-01, https://ne.wikibooks.org/ (CC BY-SA 4.0). | `CC-BY-SA-4.0` | <https://dumps.wikimedia.org/newikibooks/20261201/newikibooks-20261201-pages-articles.xml.bz2> | `8300c07970fdff7839a40daf07eeb534eb52c6060d1483a5c01e2867ab2137af` |
<!-- AKSHAR:LANGUAGE-MODEL:END id="sources" -->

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

### MIT License - TransliterationLM v11 model files

The licence text that upstream publishes with the model files, bundled next to them as `LICENSE`. It is written here from the bundled file by `tools/provenance/translit_model.py`.

<!-- AKSHAR:TRANSLIT-MODEL:START id="licence-text" -->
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
<!-- AKSHAR:TRANSLIT-MODEL:END id="licence-text" -->

### MIT License - Fluent Emoji (microsoft/fluentui-emoji)

```text
MIT License

Copyright (c) Microsoft Corporation.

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
SOFTWARE
```

---

## 7. Completed Upstream Provenance Remediations & CycloneDX SBOMs

1. **`han.sqlite3` (7.43 MB, conflicting GPL/Apache provenance):** **Removed** in Phase 1 along with `HanShapeBasedLanguageProvider.kt`, with CI and APK compliance validation ensuring it cannot re-enter the repository or APKs.
2. **Unattributed `app/src/main/assets/ime/dict/data.json` (808 KB):** **Replaced** in Phase 2 by a reproducibly generated, license-audited SCOWL `en_US` dataset (`tools/dict-pipeline/build_dictionaries.py`) with full `PROVENANCE.json`, `README_en_US.txt`, and AboutLibraries attribution.
3. **Stale `icu4c.json` AboutLibraries entry:** **Removed** after confirming zero ICU4C native linkage in Akshar; replaced with explicit in-app acknowledgements for FlorisBoard, AOSP, Rust transitive Cargo crates, Leipzig (`CC-BY-4.0`), CLDR v48 emoji + Nepali annotations (`Unicode-3.0`), and transparent provenance for the owner-authorized headword-only vocabulary exception (`unknown-data-license`), alongside bundled Apache-2.0 `NOTICE` (`app/src/main/assets/license/notice.txt`) displayed inside **Settings -> About -> Project license**.
4. **Fonts & Stickers Audit:** Eight SIL OFL 1.1 Latin + Devanagari fonts are bundled under `app/src/main/res/font/`: five Poppins v4.004 UI & keyboard weights (`akshar_poppins_{regular,medium,semibold,bold,extrabold}.ttf`, with only the ten Devanagari digit mappings (U+0966 to U+096F) removed, because Poppins draws them as Latin digits) plus three unmodified Devanagari display fonts (`akshar_art_yatra_one.ttf`, `akshar_art_kalam_bold.ttf`, `akshar_art_rozha_one.ttf`) for offline artistic Devanagari text stickers, with full OFL 1.1 attribution in `app/src/main/config/licenses/ofl-1.1.json`, `app/src/main/config/libraries/google-fonts-devanagari.json`, `NOTICE`, and `docs/ASSET_PROVENANCE.json` (zero fonts exist in `app/src/main/assets/`). Original Apache-2.0 Nepali character stickers ship as compact VectorDrawables (`app/src/main/res/drawable/akshar_sticker_*.xml`), with zero third-party raster sticker packs.
5. **Reproducible CycloneDX 1.5 SBOMs (`tools/sbom/`):** Every CI build and GitHub Release generates and validates separate variant-specific SBOMs for Strict Offline Android, Full Android, Rust Cargo (`Cargo.lock`), and Website npm (`package-lock.json`), verified against `docs/ASSET_PROVENANCE.json` and attached alongside APKs and `SHA256SUMS.txt`.
