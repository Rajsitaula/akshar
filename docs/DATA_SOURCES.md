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

### Non-Negotiable Rules
1. **License Boundary Separation:** Copyleft/weak-copyleft data (`LGPL-2.1`, `CC BY-SA 4.0`) MUST remain in clearly separated, independently attributed data packages (`assets/packs/<pack-id>/LICENSE`, `NOTICE`, source build recipe) and MUST NEVER be pasted into `Apache-2.0` Kotlin/Swift source files.
2. **Aggregate Statistics Only:** When training word frequencies or n-gram weights from large open text corpora, Akshar ships **ONLY** aggregated wordlists, quantized frequency counts, and n-gram statistics - **NEVER** raw scraped web sentences or personal data.
3. **Full Notice Compliance:** Every bundled or downloaded asset's copyright holder, license text, and upstream URL appear in both `THIRD_PARTY_NOTICES.md` and the in-app **Settings → About → Open-Source & Linguistic Licenses** screen.

---

## 2. Master Data Source & Licensing Matrix

| Category | Asset / Source | Maintainer / Copyright | Exact License | Rights & Obligations (Redist. / Mod. / Attr. / Source) | Akshar Compatibility | Verification Status |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| **Lexicon (Base)** | **Nepali Hunspell (`ne_NP`, 50,000 words -> `akshar_ne_v1.tsv` + `akshar_ne_v1.akd`)** | Madan Puraskar Pustakalaya (MPP) / LibreOffice / Mozilla | **LGPL-2.1** | Redist: Yes · Mod: Yes · Attr: Required · Source: Corresponding `.dic/.aff` + `tools/dict-pipeline/` published | **Bundled as Separable Data Pack** (`app/src/main/assets/ime/dict/ne_NP/`, full `LICENSE_LGPL-2.1.txt` + `PROVENANCE.json` + AboutLibraries entry) | **Verified & Active** |
| **Lexicon (Extended Headwords & Word Forms)** | **Normalized Nepali Headword & Word-Form Lists (`113,403` single headwords + `61,010` definition-derived word forms + `14` compounds + `9,966` MWEs -> merged `193,423` words in `akshar_ne_v1.akd`; zero definitions)** | Upstream repo [`bikashpadhikari/nepali-brihat-sabdakosh-json`](https://github.com/bikashpadhikari/nepali-brihat-sabdakosh-json) (underlying: **Nepal Academy's *Nepali Brihat Sabdakosh***, extracted from a third-party Android app) | **Unknown Data License** *(repo MIT covers code only; no written redistribution permission obtained)* | Strictly word forms only; all definitions, meanings, examples, grammar, and etymology excluded; excluded from official F-Droid pure-FOSS builds | **Integrated into `akshar_ne_v1.akd` by Project Owner Decisions (`2026-12-19` headwords; `2026-12-22` definition-derived word forms)** (`tools/dict-pipeline/sources/nepali_extended/`; recorded separately from verified licensing facts) | **Active (Owner Override Recorded)** |
| **Corpus Calibration** | **Leipzig Corpora Collection (`nep_news_2020_100K`, `20,493` frequencies + `12,000` bigrams)** | University of Leipzig (ASV / Wortschatz) | **CC BY 4.0** | Redist: Yes · Mod: Yes · Attr: Required (cite Leipzig Corpora Collection) · Aggregate counts & word-pair weights only (zero raw sentences) | **Active in `akshar_ne_v1.akd`** (`tools/dict-pipeline/sources/nepali_extended/`, `PROVENANCE.json`, AboutLibraries `leipzig-nepali-corpora.json`) | **Verified & Active** |
| **Corpus / Lexicon** | **Nepali Wikipedia & Wiktionary Dumps** (`newiki`, `newiktionary`) | Wikimedia Foundation Contributors | **CC BY-SA 4.0** | Redist: Yes · Mod: Yes · Attr: Required · ShareAlike: Derivative lexicons/packs must remain `CC BY-SA 4.0` | **Compatible as CC BY-SA 4.0 Data Pack** (or verify legal scope for pure aggregate statistics) | **Verified** (Wikimedia Terms / CC BY-SA 4.0) |
| **Corpus** | **IndicCorp v1 / v2 (Nepali subset)** | AI4Bharat (IIT Madras) | **MIT License** | Redist: Yes · Mod: Yes · Attr: Copyright + MIT notice · Source: Not required; clean Common Crawl noise; ship aggregate stats only | **Compatible (Training Source Only)** - ship only derived aggregate unigrams/n-grams | **Verify exact HuggingFace dataset card prior to ingestion** |
| **Corpus** | **Leipzig Corpora Collection (Nepali)** | University of Leipzig (ASV / Wortschatz) | **CC BY 4.0** | Redist: Yes · Mod: Yes · Attr: Required (cite Leipzig corpus release) · Source: Not required | **Compatible** (Core & Full with attribution; statistical word/co-occurrence lists) | **Verify per-release terms on download** |
| **Corpus** | **CC-100 / OSCAR Nepali** | Common Crawl derived (Meta AI / Inria / OSCAR community) | **Common Crawl Terms / Research** | Redist of raw crawl restricted; legal provenance varies by snapshot | **Secondary / Conditional Only** - do not ship derived artifacts without legal clearance; prefer IndicCorp + Leipzig + Wikipedia first | **Needs Legal Review before any production use** |
| **Speech / ASR** | **OpenSLR Nepali (`SLR43`, `SLR54`)** | Google / OpenSLR Contributors | **CC BY-SA 4.0** | Redist: Yes · Mod: Yes · Attr: Required · ShareAlike: Required for derivative datasets | **Future Offline ASR / Evaluation Research Only** (not bundled in keyboard APK) | **Verified** (`openslr.org` metadata) |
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
   - **Engineering Usage:** Provides a clean, expert-curated baseline Nepali spelling dictionary (`.dic` + `.aff` morphological affix rules). Because `LGPL-2.1` carries weak-copyleft source-availability requirements, Akshar packages Hunspell-derived wordlists as a **separable linguistic data pack** (distinct from `Apache-2.0` application source code), bundles the `LGPL-2.1` text, credits MPP/LTK, and publishes the exact unmodified `.dic`/`.aff` source + build script in the repository.

2. **Nepali Wikipedia & Wiktionary Dumps**
   - **Source URL:** `https://dumps.wikimedia.org/newiki/` and `https://dumps.wikimedia.org/newiktionary/`.
   - **License:** `CC BY-SA 4.0` (dual-licensed with GFDL for older Wikipedia prose).
   - **Engineering Usage:** Rich coverage of Nepali encyclopedic entities (all 77 districts, municipalities, rivers, mountains, literary figures, historical events, science terms) and Wiktionary morphological entries.
   - **ShareAlike Governance:** Any dictionary pack that incorporates curated lemmas or definitions directly derived from Wikipedia/Wiktionary MUST be distributed as a **separable `CC BY-SA 4.0` data pack** with explicit Wikimedia attribution and ShareAlike notice. Never strip ShareAlike notices or re-license derivative lexical dumps as `Apache-2.0`.

3. **IndicCorp v1 / v2 (Nepali Subset)**
   - **Source URL:** `https://huggingface.co/datasets/ai4bharat/IndicCorpV2` and `https://github.com/AI4Bharat/indicnlp_corpus`.
   - **Maintainer:** AI4Bharat, IIT Madras.
   - **License:** `MIT License` *(verify exact dataset card & commit hash before every pipeline ingestion)*.
   - **Engineering Usage & Hygiene:** Primary source for modern Nepali unigram, bigram, and trigram frequency estimation across news, web, and contemporary prose. Because IndicCorp draws partly from Common Crawl / crawled Nepali news, Akshar's build pipeline MUST apply aggressive deduplication, script/Unicode NFC filtering, spam/boilerplate removal, and PII stripping - and MUST **only export aggregate token/n-gram frequency statistics**, never raw scraped sentences.

4. **Leipzig Corpora Collection (Nepali)**
   - **Source URL:** `https://wortschatz.uni-leipzig.de/en/download/Nepali`.
   - **Maintainer:** University of Leipzig (Natural Language Processing Group).
   - **License:** `CC BY 4.0` *(verify per-release README/LICENSE on each archive download)*.
   - **Engineering Usage:** Supplies clean, pre-tokenized statistical word frequency and co-occurrence lists ideal for cross-checking n-gram probabilities and news/web vocabulary balance. Attribution included in `THIRD_PARTY_NOTICES.md`.

5. **CC-100 / OSCAR Nepali**
   - **Source URL:** `https://data.statmt.org/cc-100/` and `https://oscar-project.org/`.
   - **License:** Common Crawl Terms of Use / research dataset terms (not a clean OSI/CC-BY license for arbitrary downstream redistribution).
   - **Engineering Policy:** **Deprioritized.** Akshar prioritizes `MIT` (IndicCorp), `CC BY 4.0` (Leipzig), `CC BY-SA 4.0` (Wikipedia/Wiktionary), and `LGPL-2.1` (MPP Hunspell). CC-100/OSCAR MUST NOT be used to build shipped artifacts unless explicit legal suitability is confirmed and documented.

6. **OpenSLR Nepali (`SLR43` & `SLR54`)**
   - **Source URL:** `https://www.openslr.org/43/` (Nepali ASR corpus) and `https://www.openslr.org/54/` (Large Nepali ASR corpus).
   - **License:** `CC BY-SA 4.0`.
   - **Engineering Usage:** Reserved exclusively as a future offline speech-recognition (ASR) evaluation and research reference. Not bundled in Akshar's keyboard binary.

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
   - Never invents frequencies for unranked headword lists: extended entries receive `FLAG_EXTENDED_VOCABULARY` (`bit 2 = 4`) at a uniform neutral baseline weight (`35`), keeping frequency-verified conversational words ranked above unranked literary vocabulary while preserving every valid word against false autocorrection.
3. **Public Distribution Boundary & Optional Local Overlay:**
   - Public Git and public APK releases (`build_dictionaries.py`) compile `app/src/main/assets/ime/dict/ne_NP/akshar_ne_v1.akd` **strictly from verified open LGPL-2.1 MPP data**.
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
