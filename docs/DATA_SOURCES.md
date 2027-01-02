# Akshar (अक्षर) - Linguistic Data Sources, Licensing & Provenance Governance

> **Tagline:** *Your language. Your keyboard. Your privacy.*  
> **Project License:** Apache License 2.0 (derived from FlorisBoard `2a44855c`).  
> **Purpose:** Authoritative provenance register, license compatibility audit, upstream asset remediation plan, and reproducible dictionary build governance for Akshar.

---

## 1. Provenance & Distribution Governance Policy

Akshar is committed to being **100% open-source, F-Droid reproducible-build eligible, and legally clean** for downstream distributors, institutions, and community forks. Every non-code asset (dictionary, statistical n-gram model, font, emoji annotation, calendar table, or optional on-device translation model) MUST pass provenance review before entering the repository or release artifacts.

### Distribution Tiers

| Tier | Delivery Channel | License Requirement | Network Behavior |
| :--- | :--- | :--- | :--- |
| **Core Offline Build (F-Droid / FOSS APK & iOS App)** | Bundled directly in app binary | Strictly OSI/FSF-compatible open licenses (`Apache-2.0`, `MIT`, `BSD`, `SIL OFL 1.1`, `Unicode-3.0`, or cleanly separated `LGPL-2.1` / `CC BY 4.0` / `CC BY-SA 4.0` data packs with full attribution & source availability) | **Zero network permission** in base Offline flavor |
| **Optional Downloadable Packs (Full Flavor / In-App Manager)** | User-initiated explicit download (SHA-256 verified) | Strictly OSI/commercial-use-friendly open licenses (`MIT`, `Apache-2.0`, `CC BY 4.0`, `CC BY-SA 4.0`, `LGPL-2.1`) | Opt-in pack downloads only; zero telemetry |
| **Excluded / Prohibited** | **Never bundled, never hosted, never mirrored** | Non-commercial (`CC BY-NC`), proprietary freeware (`Preeti.ttf`), undocumented binary blobs, or raw scraped web corpora | N/A |

### Source Classes and Data Packs

Every Nepali text or word source has one class, decided by the project owner on 2026-12-24:

| Class | Meaning |
| :--- | :--- |
| `production` | The licence allows redistribution of derived data inside the app. |
| `pack` | Redistributable only under its own share-alike or database licence; kept in a pack of its own. |
| `internal` | Read for experiments in a work folder; nothing computed from it is committed or shipped. |
| `quarantined` | Used for nothing. |
| `rejected` | Never read. |

A pack is a set of files built only from sources of one licence group, with a manifest (`PACK.json`), its attribution and the licence texts: `base` (LGPL-2.1 vocabulary with CC BY and CC0 evidence; this is what ships in `akshar_ne_v1.akd`), `open-sa` (CC BY-SA 4.0; its pruned 2.5 MB word language model ships separately under `app/src/main/assets/ime/lm/ne_NP/open-sa/` by owner approval of 2026-12-25, while nothing from `open-sa` enters the shipped lexicon), `names` (CC0, CC BY 4.0, MIT) and, later, `osm` (ODbL 1.0). The pack source tables are in `tools/dict-pipeline/sources/packs/`. Method, formulas and parameters: [`docs/linguistics/VOCABULARY_PIPELINE.md`](linguistics/VOCABULARY_PIPELINE.md).

Quarantined today: the word lists taken from the Pragya Nepali Brihat Shabdakosh dump, the Nepali Wiktionary dump, and the Varnavinyas and Yo Shabdakosh word data. The facts for each are in the matrix of section 2.

### Non-Negotiable Rules
1. **License Boundary Separation:** Copyleft/weak-copyleft data (`LGPL-2.1`, `CC BY-SA 4.0`) MUST remain in clearly separated, independently attributed data packages (`assets/packs/<pack-id>/LICENSE`, `NOTICE`, source build recipe) and MUST NEVER be pasted into `Apache-2.0` Kotlin/Swift source files.
2. **Aggregate Statistics Only:** When training word frequencies or n-gram weights from large open text corpora, Akshar ships **ONLY** aggregated wordlists, quantized frequency counts, and n-gram statistics - **NEVER** raw scraped web sentences or personal data.
3. **Full Notice Compliance:** Every bundled or downloaded asset's copyright holder, license text, and upstream URL appear in both `THIRD_PARTY_NOTICES.md` and the in-app **Settings → About → Open-Source & Linguistic Licenses** screen.

---

## 2. Master Data Source & Licensing Matrix

| Category | Asset / Source | Maintainer / Copyright | Exact License | Rights & Obligations (Redist. / Mod. / Attr. / Source) | Akshar Compatibility | Verification Status |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| **Lexicon (Base)** | **Nepali Hunspell (`ne_NP`): roots and affix-generated forms, with further words admitted on open evidence -> `akshar_ne_v1.tsv` + `akshar_ne_v1.akd`** | Madan Puraskar Pustakalaya (MPP) / LibreOffice / Mozilla | **LGPL-2.1** | Redist: Yes · Mod: Yes · Attr: Required · Source: the `.dic`/`.aff` files are fetched by URL and checked against the SHA-256 pinned in `tools/dict-pipeline/sources.json` (they are not stored in this repository); the build tools are in `tools/dict-pipeline/` | **Bundled as Separable Data Pack** (`app/src/main/assets/ime/dict/ne_NP/`, full `LICENSE_LGPL-2.1.txt` + `PROVENANCE.json` + AboutLibraries entry) | **Verified & Active** |
| **Lexicon (quarantined)** | **Word lists taken from the *Pragya Nepali Brihat Shabdakosh*** (Nepal Academy, 1st edition 2079 BS): `113,403` headwords, `61,010` word forms from definition text, `14` compounds, `9,966` multi-word headwords | Taken from the third-party dump [`bikashpadhikari/nepali-brihat-sabdakosh-json`](https://github.com/bikashpadhikari/nepali-brihat-sabdakosh-json) | **No licence found for the dictionary data** *(the MIT licence of that repository covers its code)* | Not redistributed from 2026-12-24 on | **Quarantined (owner decision 2026-12-24).** The project owner approved their use on 2026-12-19 (headwords) and 2026-12-22 (word forms from definition text), and they were part of `akshar_ne_v1.akd` in the builds and releases made between those dates and 2026-12-24, including the default build used for the release, Play and self-hosted F-Droid APKs. Those releases were not changed. No build step reads the lists now | **Excluded** |
| **Corpus counts (class `production`)** | **Leipzig Corpora Collection (`nep_news_2020_100K`, `20,493` word counts + `12,000` word pairs)** | University of Leipzig (ASV / Wortschatz) | **CC BY 4.0** | Redist: Yes · Mod: Yes · Attr: Required (cite Leipzig Corpora Collection) · Aggregate counts & word-pair weights only (zero raw sentences) | **Active in `akshar_ne_v1.akd`** as one corpus of the `base` pack; only rows for words of the base dictionary are read (`tools/dict-pipeline/sources/nepali_extended/README.md`) | **Verified & Active** |
| **Corpus (class `pack`)** | **Nepali Wikipedia and Wikibooks dumps** (`newiki`, `newikibooks`) | Wikimedia Foundation Contributors | **CC BY-SA 4.0** | Redist: Yes · Mod: Yes · Attr: Required · ShareAlike: derived tables stay `CC BY-SA 4.0` | **Bundled in the separate `open-sa` word language model pack** (`app/src/main/assets/ime/lm/ne_NP/open-sa/`, CC BY-SA 4.0, owner approval 2026-12-25); count tables and admitted words stay in `tools/dict-pipeline/sources/packs/open-sa/` and nothing from them is in the shipped lexicon | **Verified & Active (separate pack)** |
| **Lexicon (quarantined)** | **Nepali Wiktionary dump** (`newiktionary`) | Wikimedia Foundation Contributors | **CC BY-SA 4.0 as stated by the site** | Not used | **Quarantined.** A survey of the dump found that 9,970 of its 15,746 main pages with text carry markers of the Nepal Academy dictionary or of a bot import, so the origin of most of its content is the same unlicensed dictionary | **Excluded** |
| **Lexicon (quarantined)** | **Varnavinyas** and **Yo Shabdakosh** word data | Third-party repositories | **MIT or Apache-2.0 stated for the repositories (code)** | Not used | **Quarantined.** The rows of the first match the Brihat Shabdakosh; the second holds 123,371 entries with full definitions of what appears to be the same dictionary. No licence from the dictionary's publisher was found for either | **Excluded** |
| **Corpus (class `internal`)** | **IndicCorp v2 (Nepali subset)** | AI4Bharat (IIT Madras) | **CC0 1.0 for the dataset** *(the dataset card says datasets are released under CC0 and models and code under MIT)* | The publisher's licence covers the publisher's own rights in the collection. The text itself was crawled from news sites and other web pages that the publisher does not own, and the paper says Wikipedia and OSCAR text was added; the rights in that underlying text are not cleared by the dataset licence | **Experiments only.** Read in a work folder outside the repository; no count table, weight, word pair or other file computed from it is committed or shipped | **Internal only (owner decision 2026-12-24)** |
| **Corpus** | **Leipzig Corpora Collection (Nepali)** | University of Leipzig (ASV / Wortschatz) | **CC BY 4.0** | Redist: Yes · Mod: Yes · Attr: Required (cite Leipzig corpus release) · Source: Not required | **Compatible** (Core & Full with attribution; statistical word/co-occurrence lists) | **Verify per-release terms on download** |
| **Corpus** | **CC-100 / OSCAR Nepali** | Common Crawl derived (Meta AI / Inria / OSCAR community) | **Common Crawl Terms / Research** | Redist of raw crawl restricted; legal provenance varies by snapshot | **Secondary / Conditional Only** - do not ship derived artifacts without legal clearance; prefer IndicCorp + Leipzig + Wikipedia first | **Needs Legal Review before any production use** |
| **Speech transcripts (class `pack`)** | **OpenSLR Nepali (`SLR43`, `SLR54`)** | Google / OpenSLR Contributors | **CC BY-SA 4.0** | Redist: Yes · Mod: Yes · Attr: Required · ShareAlike: Required for derivative datasets | **Transcript text of `SLR54` is bundled in the separate `open-sa` word language model pack** (`app/src/main/assets/ime/lm/ne_NP/open-sa/`, CC BY-SA 4.0, owner approval 2026-12-25); no audio is used and nothing from it is in the shipped lexicon | **Verified & Active (separate pack)** |
| **Emoji Data** | **Unicode CLDR v48 Emoji Annotations (`ne.xml`, `annotationsDerived/ne.xml`)** | Unicode, Inc. | **Unicode-3.0** | Redist: Yes · Mod: Yes · Attr: Retain Unicode copyright & permission notice · Source: Not required | **Fully Compatible** (Core Offline / F-Droid & Full) | **Verified** (CLDR v48 license header) |
| **Font** | **Noto Sans Devanagari** | Google / Monotype | **SIL OFL 1.1** | Redist: Yes · Mod: Yes · Attr: Retain OFL notice; respect Reserved Font Name · Source: Not required | **Verified Safe** (Core Offline bundling & text stickers) | **Verified** (`google/fonts` `OFL.txt`) |
| **Font** | **Mukta** | Ek Type | **SIL OFL 1.1** | Redist: Yes · Mod: Yes · Attr: Retain OFL notice; respect Reserved Font Name · Source: Not required | **Verified Safe** (Core Offline bundling & text stickers) | **Verified** (`EkType/Mukta` `OFL.txt`) |
| **Font** | **Kalimati** | Madan Puraskar Pustakalaya (MPP) | **Unclear / No Formal SIL OFL Metadata** | Free institutional download, but lacks formal OSI/OFL license text | **HOLD - DO NOT BUNDLE** until written SIL OFL 1.1 confirmation from MPP/LTK | **Unverified License (Blocked)** |
| **Font** | **Preeti (`Preeti.ttf`)** | Ajay Mishra Estate | **Proprietary Freeware** | Redistribution & bundling prohibited without commercial license | **STRICTLY EXCLUDED - NEVER BUNDLE `.ttf`** (clean-room algorithmic Unicode↔Preeti text converter only) | **Verified Proprietary (Permanently Excluded)** |
| **Translation Model** | **IndicTrans2 Distilled-200M** | AI4Bharat (IIT Madras) | **MIT License** | Redist: Yes · Mod: Yes · Attr: Retain MIT notice · Commercial use: Allowed | **Compatible for Optional Downloadable Pack** (quantized on-device translation; outside base APK) | **Verified** (`AI4Bharat/IndicTrans2` MIT license) |
| **Translation Model** | **OPUS-MT (`en-ne` / `mul-ne`)** | Helsinki-NLP (University of Helsinki) | **CC BY 4.0** | Redist: Yes · Mod: Yes · Attr: Required · Commercial use: Allowed | **Compatible for Optional Downloadable Pack** (with attribution) | **Verified** (Helsinki-NLP model cards) |
| **Translation Model** | **Meta NLLB-200** | Meta Platforms, Inc. | **CC BY-NC 4.0** *(weights)* | **Non-Commercial restriction** forbids commercial redistribution & violates OSD / F-Droid FOSS criteria | **STRICTLY EXCLUDED** | **Verified Incompatible (Permanently Excluded)** |
| **Calendar Data** | **Bikram Sambat Lookup Tables (BS 1970–2100 / AD 1913–2044)** | Nepal Panchanga Nirnayak Bikash Samiti (official calendar facts) / Open-source MIT & Apache-2.0 reference tables | **Apache-2.0 / MIT** *(code & verified data tables)* | Redist: Yes · Mod: Yes · Attr: Retain upstream table notice where referenced | **Fully Compatible** (Core Offline & Full) | **Verified for historical years; annual Panchanga check required** |
| **Holiday Data** | **Nepal Public & Government Holidays (BS 2080–2083)** | Government of Nepal, Ministry of Home Affairs (Nepal Rajpatra, Part 5 notices) | **Public government records** *(factual data; no copyright claimed)* | Redist: Yes · Mod: Yes · Attr: Cite Nepal Rajpatra / MoHA source per entry | **Fully Compatible** (`data/holidays/`, offline JSON, not bundled in APK) | **Verified** (160 dated entries, 0 weekday mismatches; Rajpatra reference per year) |
| **English Lexicon** | **SCOWL `en_US` Wordlist (Size 60, 58,000 words)** *(Replaced unattributed upstream `dict/data.json`)* | Kevin Atkinson & SCOWL Contributors (via LibreOffice) | **Permissive (MIT / BSD-style SCOWL)** | Redist: Yes · Mod: Yes · Attr: Required (`README_en_US.txt` bundled) | **Bundled & Active** (`app/src/main/assets/ime/dict/en_US/` + regenerated `data.json` + `PROVENANCE.json` + AboutLibraries entry) | **Verified & Active (`v1`)** |

---

## 3. Detailed Source-by-Source Provenance Analysis

### 3.1 Nepali Lexicons & Text Corpora

1. **Nepali Hunspell (`ne_NP`)**
   - **Source URL:** `https://cgit.freedesktop.org/libreoffice/dictionaries/tree/ne_NP` (originating from Madan Puraskar Pustakalaya / Language Technology Kendra; also mirrored in Mozilla/Ubuntu `hunspell-ne`).
   - **License:** `LGPL-2.1`.
   - **Engineering Usage:** Provides a clean, expert-curated baseline Nepali spelling dictionary (`.dic` + `.aff` morphological affix rules). Because `LGPL-2.1` carries weak-copyleft source-availability requirements, Akshar packages Hunspell-derived wordlists as a **separable linguistic data pack** (distinct from `Apache-2.0` application source code), bundles the `LGPL-2.1` text, credits MPP/LTK, and publishes the build tools in `tools/dict-pipeline/`. The unmodified `.dic`/`.aff` files are not stored in the repository: the build fetches them by URL and checks them against the SHA-256 values pinned in `tools/dict-pipeline/sources.json`.

2. **Nepali Wikipedia and Wikibooks Dumps (Wiktionary is quarantined)**
   - **Source URL:** `https://dumps.wikimedia.org/newiki/` and `https://dumps.wikimedia.org/newikibooks/`.
   - **License:** `CC BY-SA 4.0` (dual-licensed with GFDL for older Wikipedia prose).
   - **Engineering Usage:** Word and word-pair counts of the article text, and words admitted with this evidence, kept in the `open-sa` pack (`tools/dict-pipeline/sources/packs/open-sa/`). Nothing computed from them enters the shipped lexicon.
   - **Nepali Wiktionary (`newiktionary`) is quarantined and used for nothing.** A survey of the dump found that 9,970 of its 15,746 main pages with text carry markers of the Nepal Academy dictionary or of a bot import. The licence stated by the site does not settle the origin of that content.
   - **ShareAlike Governance:** Any pack that holds counts or words derived from Wikipedia or Wikibooks is distributed as a **separable `CC BY-SA 4.0` data pack** with Wikimedia attribution and the ShareAlike notice. It is never merged into the `base` pack and never re-licensed.

3. **IndicCorp v2 (Nepali Subset), class `internal`**
   - **Source URL:** `https://huggingface.co/datasets/ai4bharat/IndicCorpV2` and `https://github.com/AI4Bharat/indicnlp_corpus`.
   - **Maintainer:** AI4Bharat, IIT Madras.
   - **License of the dataset:** `CC0 1.0`. The dataset card says: "All the datasets created as part of this work will be released under a CC-0 license and all models & code will be release under an MIT license". Earlier versions of this document said MIT; that is the licence of the models and code.
   - **Rights in the underlying text:** The publisher's licence covers the publisher's own rights in the collection. The sentences were crawled from news sites and other web pages that the publisher does not own, and the paper says Wikipedia and OSCAR text was added. The dataset licence does not clear the rights of those third parties.
   - **Engineering Usage:** Experiments only (owner decision of 2026-12-24). The text and every table computed from it stay in a work folder outside the repository. No count table, weight, word pair or other file computed from it is committed or enters a pack. A word that this text shows may be proposed for admission, on a list that also stays outside the repository until the owner decides about it.

4. **Leipzig Corpora Collection (Nepali)**
   - **Source URL:** `https://wortschatz.uni-leipzig.de/en/download/Nepali`.
   - **Maintainer:** University of Leipzig (Natural Language Processing Group).
   - **License:** `CC BY 4.0` *(verify per-release README/LICENSE on each archive download)*.
   - **Engineering Usage:** Supplies clean, pre-tokenized statistical word frequency and co-occurrence lists ideal for cross-checking n-gram probabilities and news/web vocabulary balance. Attribution included in `THIRD_PARTY_NOTICES.md`.

5. **CC-100 / OSCAR Nepali**
   - **Source URL:** `https://data.statmt.org/cc-100/` and `https://oscar-project.org/`.
   - **License:** Common Crawl Terms of Use / research dataset terms (not a clean OSI/CC-BY license for arbitrary downstream redistribution).
   - **Engineering Policy:** **Deprioritized.** Akshar prioritizes `LGPL-2.1` (MPP Hunspell), `CC BY 4.0` and `CC0` sources (Leipzig, Tatoeba, Common Voice, Global Voices), and `CC BY-SA 4.0` (Wikipedia, in its own pack). CC-100/OSCAR MUST NOT be used to build shipped artifacts unless explicit legal suitability is confirmed and documented.

> **Voice Lab prompts:** 224 sentences of the Mozilla Common Voice Nepali collection (`CC0`, commit `7469b367a`) are read aloud in the Voice Lab. They were chosen by a dictionary check and one reading, not by a language expert (`website/db/migrations/014_more_voice_sentences.sql`). Another 205 sentences were written for Akshar with an AI writing tool (`CC0`), also not checked by a language expert (`website/db/migrations/015_voice_sentences_daily_life.sql`).

6. **OpenSLR Nepali (`SLR43` & `SLR54`)**
   - **Source URL:** `https://www.openslr.org/43/` (Nepali ASR corpus) and `https://www.openslr.org/54/` (Large Nepali ASR corpus).
   - **License:** `CC BY-SA 4.0`.
   - **Engineering Usage:** The transcript text of `SLR54` is counted in the `open-sa` pack. No audio is used. Nothing from these corpora is bundled in the keyboard binary today.

### 3.2 Unicode CLDR Emoji Annotations

- **Source URL:** `https://github.com/unicode-org/cldr/blob/release-48/common/annotations/ne.xml` and `common/annotationsDerived/ne.xml`.
- **Maintainer:** Unicode, Inc. (CLDR v48).
- **License:** `Unicode-3.0` (SPDX `Unicode-3.0`, formerly Unicode DFS-2016).
- **Engineering Usage:** Powers offline Nepali emoji search (e.g., typing `खुसी`, `नेपाल`, `फूल`, `नमस्ते` in the emoji search bar) and Nepali accessibility descriptions. Fully compatible with `Apache-2.0` and F-Droid; include the Unicode copyright and permission notice in `NOTICE` and the in-app licenses dialog.

### 3.3 Devanagari Fonts

| Font | Source URL | License | Decision & Rationale |
| :--- | :--- | :--- | :--- |
| **Noto Sans Devanagari** | `https://github.com/notofonts/devanagari` | **SIL OFL 1.1** | **APPROVED.** Primary bundled font for keycap previews, consistent Devanagari rendering across older Android OEMs, and offline Nepali text stickers. |
| **Mukta** | `https://github.com/EkType/Mukta` | **SIL OFL 1.1** | **APPROVED.** Secondary clean display/UI font option for stickers and themes. |
| **Kalimati** | `https://madanpuraskar.org/` / LTK Nepal | **No formal SIL OFL metadata** | **DO NOT BUNDLE.** Although distributed freely by MPP/LTK, the font package lacks formal SIL OFL 1.1 / OSI-recognized license headers required by F-Droid and Apache-2.0 redistribution hygiene. Re-evaluate only if MPP publishes an explicit SIL OFL release. |
| **Preeti (`Preeti.ttf`)** | Legacy proprietary freeware (Ajay Mishra estate) | **Proprietary** | **NEVER BUNDLE.** Strictly forbidden in repo or binaries. Instead, Akshar implements a clean-room algorithmic **Unicode ↔ Preeti encoding converter** inside `:core:nepali-linguistics` (`PreetiConverter.kt`) so users can convert legacy Preeti text without infringing font copyrights. |

### 3.4 On-Device Translation Models (Optional Future Feature)

On-device Nepali ↔ English translation is an **optional, user-downloaded pack** (never bundled in the core offline APK to avoid 150–400 MB binary bloat and keep the offline build 100% network-free):

- **IndicTrans2 Distilled-200M (AI4Bharat)** - `https://huggingface.co/ai4bharat/indictrans2-indic-en-dist-200M` & `indictrans2-en-indic-dist-200M` - **MIT License** - **RECOMMENDED.** Commercial-use-friendly, high Nepali BLEU quality, quantizable (INT8/INT4 ONNX/ExecuTorch) for local phone execution.
- **OPUS-MT (Helsinki-NLP)** - `https://huggingface.co/Helsinki-NLP` (`opus-mt-en-mul`, `opus-mt-mul-en`) - **CC BY 4.0** - **COMPATIBLE** lightweight fallback with attribution.
- **Meta NLLB-200** - `https://huggingface.co/facebook/nllb-200-distilled-600M` - **CC BY-NC 4.0** (weights) - **PERMANENTLY EXCLUDED.** The Non-Commercial (`NC`) restriction violates open-source definition (OSD), conflicts with F-Droid's FOSS inclusion policy, and restricts downstream ecosystem adoption.

### 3.5 Bikram Sambat (विक्रम संवत्) Calendar Lookup Data

- **Supported Date Range:** **BS 1970–2100** (corresponding to **AD 1913–2044**).
- **Provenance & Verification:** Bikram Sambat month lengths (29–32 days per month from Baisakh through Chaitra) are determined by solar sidereal longitude and officially published each year by the **Nepal Panchanga Nirnayak Bikash Samiti** (Ministry of Culture, Tourism and Civil Aviation, Government of Nepal). Akshar's lookup table is cross-verified against official published Nepali Panchangas and MIT/Apache-2.0 open-source reference tables (e.g. `bikram-sambat` / `nepali-date` datasets, retaining attribution where referenced).
- **Boundary & Annual Maintenance Process:**
  1. Dates outside **BS 1970–2100 / AD 1913–2044** degrade gracefully with an explicit range notice instead of silently returning inaccurate dates.
  2. **Annual Verification Checklist (Every Chaitra / March):** Before Nepali New Year (Baisakh 1), maintainers verify the upcoming 2 years of month lengths (and Tithi/festival metadata if enabled) against the newly published official Nepal Panchanga Nirnayak Samiti calendar and record the verification date + PR reference in the table header.

### 3.6 Nepal Public Holiday Data (BS 2080–2083)

- **Location:** `data/holidays/` - `holidays_2080.json` … `holidays_2083.json` (one per BS year) and `README.md` (schema, `type` values, verification notes).
- **Source:** Nepal Rajpatra (नेपाल राजपत्र), Part 5 notices published by the **Ministry of Home Affairs** (`moha.gov.np`). Each year carries its Rajpatra reference (खण्ड, संख्या, मिति) plus the official `page_url` / `pdf_url`; every holiday entry carries its own `source`.
  - BS 2080 - खण्ड ७२, संख्या ६५, मिति २०७९/१२/०२
  - BS 2081 - खण्ड ७३, संख्या ५४, मिति २०८०/१०/२९
  - BS 2082 - खण्ड ७४, संख्या ५९, मिति २०८१/११/१५
  - BS 2083 - खण्ड ७५, संख्या ६७, मिति २०८२/११/१८
- **License Basis:** Government gazette facts (public records); no third-party calendar or copyrighted compilation is used. Attribution to the Nepal Rajpatra / MoHA is retained in the data itself.
- **Verification:** 160 dated entries converted from BS to AD with `nepali_datetime` and compared against the gazette-printed weekday - **0 mismatches**; Saturday lists cross-checked for all 48 months; transcription checked three ways (OCR with tesseract-nep, visual transcription, calendar arithmetic). Canceled holidays follow the `cancelled` / `cancellations` format (e.g. जनयुद्ध दिवस, फागुन १, २०८०). Gazette PDFs are **not** stored in this repository (per issue #76); only the JSON and its official links are.

---

## 4. Upstream FlorisBoard (`2a44855c`) Flagged Asset Audit & Remediation

Direct inspection of the forked FlorisBoard `2a44855c` repository uncovered **two bundled assets with unacceptable license/provenance defects** that MUST be remediated before Akshar's first public release:

| Flagged Upstream File | Size on Disk | Defect Identified | Mandatory Remediation Action |
| :--- | :---: | :--- | :--- |
| `app/src/main/assets/ime/languagepack/org.florisboard.hanshapebasedbasicpack/han.sqlite3` | **7.43 MB** *(7.1 MiB)* | **Conflicting License Provenance & APK Bloat:** `extension.json` declares `"license": "apache-2.0"`, while root [`LANGUAGEPACKS-CHINESE.md`](../LANGUAGEPACKS-CHINESE.md) links Chinese shape-based tables to `fcitx5-table-extra` (`GPL-3.0-or-later`). Ships 7+ MB of unrelated Chinese shape tables inside a Nepali-first keyboard. | **REMOVE completely** (delete `org.florisboard.hanshapebasedbasicpack/` and unused Chinese shape-based provider hooks in Akshar's clean-fork milestone). |
| `app/src/main/assets/ime/dict/data.json` | **808 KB** *(789 KiB)* | **Undocumented Provenance:** Raw English dictionary JSON shipped with zero copyright header, zero license file, and no documented upstream generation script. | **REPLACE completely** with a reproducibly built, license-verified English companion lexicon derived from **SCOWL** (`MIT/BSD-like`) or **English Wiktionary** (`CC BY-SA 4.0`) with full attribution and deterministic build script. |

### CI Asset Provenance Guard
Akshar's CI pipeline enforces an **asset allowlist check** (`assets_manifest.json`): any new binary, SQLite database, font, or JSON lexicon added under `app/src/main/assets/` or `ios/Resources/` without a matching SPDX license, source URL, and SHA-256 entry fails CI immediately.

---

## 5. Reproducible Dictionary Pipeline & Quality Governance

All Akshar dictionaries (`.akd` binary bundles) MUST be built reproducibly from pinned upstream inputs using the deterministic Python 3 stdlib pipeline in `tools/dict-pipeline/` (`process_vocabulary.py`, `akd_compiler.py`, and `build_dictionaries.py`) so F-Droid and independent auditors can verify outputs byte-for-byte.

### 5.0 Vocabulary Ingestion & `AKD1` v1 Binary Compilation Workflow

Akshar separates **raw dataset validation** from **binary dictionary compilation** so future Nepali headword lists (`.txt`, `.json`, `.jsonl`, `.tsv`, `.csv`) can be audited, normalized, and imported without changing engine code:

1. **Process & Validate Raw Headwords (`tools/dict-pipeline/process_vocabulary.py`):**
   - Preserves the original source file untouched and logs its SHA-256 checksum.
   - Extracts headwords only (never copies dictionary definitions or prose from JSON records).
   - Applies Unicode NFC normalization, removes BOM/NBSP/ZWSP/soft-hyphens/control chars, canonicalizes legacy fake vowels (`अा -> आ`, `अो -> ओ`, etc.), preserves contextual `ZWJ`/`ZWNJ` adjacent to Halant (`्`), expands valid full-word slash variants while rejecting truncated suffix abbreviations, and keeps valid short particles as well as uncommon/literary/Sanskrit Nepali words.
   - Separates output cleanly into `single_words.txt`, `compounds.txt`, `multi_word_expressions.txt`, `rejected.tsv`, `processing_report.json` / `.md`, and `PROVENANCE_TEMPLATE.json` (`"redistribution_confirmed": false` by default).
2. **Compile Compact Binary Lexicon (`tools/dict-pipeline/akd_compiler.py`):**
   - Compiles verified open TSV frequency lists (and optional verified/local headword overlays) into deterministic `AKD1` v1 `.akd` binaries with IEEE 802.3 CRC-32 verification, front-coded 16-entry word blocks, pre-sorted Romanized loose-key and consonant-skeleton posting lists, a Devanagari phonetic-skeleton index, and an MWE continuation table.
   - Weights are not invented and not set by hand. Each entry's weight is computed from corpus counts on one scale, and each entry carries an eligibility tier in the high four bits of its flags (`docs/linguistics/VOCABULARY_PIPELINE.md`). The former uniform weight `35` for unranked words is gone.
3. **Public Distribution Boundary & Optional Local Overlay:**
   - From 2026-12-24 the default build (`build_dictionaries.py`) compiles `app/src/main/assets/ime/dict/ne_NP/akshar_ne_v1.akd` from `production`-class sources only: the MPP vocabulary, words admitted on open evidence, and the count tables of the `base` pack. `--foss-only` is still accepted and changes nothing.
   - This was not the case before that date. The default build then also read the four word lists taken from the Pragya Nepali Brihat Shabdakosh dump, and the release, Play and self-hosted F-Droid APKs made from it contain them; only builds made with `--foss-only` did not. Those releases were not changed.
   - Unconfirmed external datasets (such as local `sabdakosh.json` evaluations) remain strictly inside gitignored `local-datasets/` and may only be tested in private local builds via `-Pakshar.localNepaliAkd=/path/to/local.akd` (packaged as `ime/dict/ne_NP/akshar_ne_local.akd`, absent in all public CI builds).

### 5.1 Deterministic 8-Step Build Pipeline

```mermaid
flowchart TD
    S1["1. Pinned Source Fetch (SHA-256 lockfile + license verification)"] --> S2["2. Script & Boilerplate Cleaning (strip HTML, URLs, PII, non-Devanagari noise)"]
    S2 --> S3["3. Unicode NFC Normalization & Devanagari Hygiene (fix अ+ा→आ, stray ZWJ/ZWNJ)"]
    S3 --> S4["4. Deduplication & Orthography Mapping (preserve living Nepali variants)"]
    S4 --> S5["5. Frequency Aggregation & N-gram Extraction (no raw sentences retained)"]
    S5 --> S6["6. Profanity / Offensive Bit-Flagging (for optional unsolicited filter)"]
    S6 --> S7["7. LOUDS-FST / DAT + Quantized N-gram Compilation (.akd)"]
    S7 --> S8["8. Held-Out Evaluation Suite & Regression Gates"]
```

1. **Source Lockfile (`sources.lock.json`):** Pins exact upstream URLs, dump dates, commit SHAs, licenses, and SHA-256 checksums.
2. **Cleaning & PII Scrubbing:** Removes HTML/wiki markup, URLs, emails, phone numbers, ASCII spam, and tokens with invalid character sequences (e.g. double matras, leading halanta, malformed combining marks).
3. **Unicode NFC Normalization & Devanagari Hygiene:** Enforces strict Unicode NFC across every token; canonicalizes legacy fake vowels (`अ+ा` → `आ`, `अ+ो` → `ओ`, `अ+ौ` → `औ`); validates eyelash-ra (`र्‍`) and halanta boundaries.
4. **Deduplication & Living Variant Stewardship:** Preserves Nepal Academy (*Nepali Brihat Shabdakosh*) standard forms (`तपाईं`, `शृङ्खला`, `सङ्ग्रह`, `अन्तर्राष्ट्रिय`) as top-ranked primary forms while retaining widely used living variants (`तपाई`, `संग्रह`, `बिचार`) at lower secondary weight so users are never aggressively overridden.
5. **Aggregate-Only Extraction:** Outputs frequency-ranked unigrams (~100k Nepali, ~60k English) and pruned Kneser-Ney bigrams/trigrams; discards all raw corpus text before packaging.
6. **Profanity & Offensive-Word Tagging (Non-Censorship Policy):** Curated list of slurs and profanity receives an **`OFFENSIVE` metadata flag bit** in the trie rather than deletion. When Akshar's optional *"Filter offensive suggestions"* setting is ON (default), flagged words are suppressed from unsolicited next-word/autocorrect predictions - while **never censoring or blocking** a word the user explicitly types character-by-character.
7. **Binary Compilation (`.akd`):** Deterministic byte ordering (sorted UTF-8 keys, zero timestamps in header) guarantees reproducible checksums across Linux/macOS CI runners.
8. **Strict Train / Eval Benchmark Separation:**
   - **Held-Out Evaluation Corpora** (disjoint by document/article ID from all training dumps) covering four Nepali domains: (a) national news prose, (b) formal/literary Nepali, (c) conversational social messaging, and (d) Romanized + Nepali-English code-switched sentences.
   - **Mandatory Release Metrics:** Out-of-Vocabulary (OOV) rate, Keystroke Savings Rate (KSR), Top-1 / Top-3 next-word accuracy, Top-1 / Top-3 Romanized transliteration accuracy, and 100% pass rate on the 19 complex Devanagari validation words.

### 5.2 Linguistic Review & Community Dictionary PR Process

To welcome contributions from Nepali linguists, journalists, teachers, and regional communities (including regional vocabulary from Sudurpashchim, Karnali, Gandaki, Madhesh, Koshi, and diaspora communities) without degrading quality:

1. **Community Wordlist Contributions (`data/community/ne_NP_additions.tsv`):**
   - Plain-text UTF-8 TSV columns: `word<TAB>category<TAB>romanized_hints<TAB>source_note` (e.g. `मुस्ताङ	proper_noun	mustang	Nepal district`).
2. **Automated PR Checks (GitHub Actions):**
   - Strictly valid UTF-8 & **Unicode NFC** (fails if NFD or fake vowels like `अ+ा` are detected);
   - Zero duplicate collisions against base lexicon;
   - Zero PII (emails, phone numbers, personal identifiers) and zero copyrighted prose;
   - Contributor signs off provenance declaration confirming original knowledge or compatible open source (`CC0` / `Apache-2.0` dedication for community list additions).
3. **Native Nepali Linguistic Review Gate:**
   - Every dictionary PR requires sign-off from at least **one native Nepali linguistic maintainer** verifying orthography against *Nepali Brihat Shabdakosh* / Nepal Academy standards, proper `ि/ी` and `ु/ू` vowel lengths, valid conjunct formation, and appropriate `proper_noun` / `colloquial` / `offensive` tagging before merge.
