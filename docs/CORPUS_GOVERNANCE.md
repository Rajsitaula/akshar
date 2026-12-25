# Akshar Corpus Governance Policy (`docs/CORPUS_GOVERNANCE.md`)

> **Project:** Akshar (अक्षर) - *Your language. Your keyboard. Your privacy.*  
> **Scope:** Provenance tiers, open licensing boundaries, PII scrubbing, Devanagari normalization, human verification gates, and offline dictionary package release & rollback lifecycle for `corpus/` and `tools/corpus/`.  
> **Companion Documents:** [`docs/DATA_SOURCES.md`](DATA_SOURCES.md) · [`docs/LICENSING.md`](LICENSING.md) · [`corpus/README.md`](../corpus/README.md) · [`tools/corpus/README.md`](../tools/corpus/README.md)

---

## 1. Epistemic Truth Policy & Current Inventory

Akshar Corpus follows a strict **Zero-Fabrication Truth Policy**:

1. **Accurate Lexicon Provenance:** Every statement about Akshar's bundled Nepali lexicon (`app/src/main/assets/ime/dict/ne_NP/akshar_ne_v1.akd`) is written from one record, the `lexicon_manifest` of `app/src/main/assets/ime/dict/ne_NP/PROVENANCE.json`, by `tools/provenance/sync.py`; `sync.py --check` fails in CI when a file disagrees with that record. Present state: <!--lex:entries-->165,474<!--/lex--> entries: <!--lex:from-hunspell-->49,931<!--/lex--> from the Madan Puraskar Pustakalaya (MPP) Hunspell dictionary (its roots and the forms its affix rules make, `LGPL-2.1-only`), <!--lex:from-own-lists-->303<!--/lex--> from the project's own lists (`Apache-2.0`) and <!--lex:from-admitted-->115,240<!--/lex--> words admitted by the project's pipeline on the evidence of open sources; weights and word pairs are computed from aggregate counts of open corpora (zero raw sentences). The Academy-derived word lists (a third-party dump of the *Nepali Brihat Sabdakosh*; no licence was found for the data) are quarantined: no build of this source tree reads them. The released <!--lex:released-tag-->v0.8.0-alpha.1<!--/lex--> APKs still carry the older lexicon of <!--lex:released-entries-->193,423<!--/lex--> entries that contained them. Sources, licences and attribution: [`LEXICON_PROVENANCE.md`](LEXICON_PROVENANCE.md).
2. **Provisional Starter Lexicon Clearly Separated:** The Phase 1 starter lexicon inside `core/nepali-linguistics` (`1,575` unique Nepali words + `110` bigrams across `Lexicon*.kt`) is classified as **`generated` / `provisional-generated`** (`akshar-starter-lexicon-v1`). It is a bootstrap fallback only and is **never** counted as human-verified corpus data.
3. **Imported Open Dictionaries Clearly Separated:** The Hunspell vocabulary of Madan Puraskar Pustakalaya (`LGPL-2.1-only`; <!--lex:from-hunspell-->49,931<!--/lex--> entries of the Nepali lexicon, dataset `akshar-ne-lexicon-v1`) and `scowl-en-us-v1` (`58,000` English words, `SCOWL-Permissive` / `MIT`) remain reproducible builds under `app/src/main/assets/ime/dict/`. The manifest `mpp-ne-np-v1` was retired on `2026-12-25` because the file it pointed to is no longer a plain import of that dictionary; the reason is recorded under `retired_datasets` in `corpus/manifests/catalog.json`. The weights of the Nepali lexicon come from aggregate counts of open corpora (`"provisional_frequencies": false`).
4. **Honest Collection Targets:** Long-term community targets (`100k` human-verified Nepali words, `200k` Romanized pairs, `50k` sentence pairs, `1M` contextual n-grams, `5k` human-verified benchmarks) are always labeled as **adjustable collection targets**, never completed counts. Empty seed manifests (`community-romanized-v0`, `community-sentences-v0`, `community-corrections-v0`) explicitly report `record_count: 0` and `verification_status: "unverified-seed"`.

---

## 2. Dataset Provenance & Verification Tiers

Every dataset manifest (`corpus/schemas/dataset_manifest.schema.json`) and every dataset record MUST declare one of four mutually exclusive trust tiers:

| Tier | Trust Rank | Required `verification_status` | Directory Path | Production Merge Eligibility |
| :--- | :---: | :--- | :--- | :--- |
| **`human-verified`** | 4 | `human-verified` *(or `unverified-seed` strictly when `record_count == 0` and `data_file == null`)* | `corpus/datasets/human-verified/` | **Eligible** by default |
| **`imported`** | 3 | `imported-upstream-verified` | `corpus/datasets/imported/` *(or referenced in `app/src/main/assets/ime/dict/`)* | **Eligible** by default (respecting license boundary) |
| **`generated`** | 2 | `provisional-generated` | `corpus/datasets/generated/` | **BLOCKED** by default; requires explicit `--include-provisional` |
| **`experimental`** | 1 | `experimental-draft` | `corpus/datasets/experimental/` | **BLOCKED** by default; never eligible for production releases |

### Non-Negotiable Tier Separation Invariants
Enforced automatically by `tools/corpus/akshar_corpus.py validate`, `merge`, and `export-package`:

1. **No Silent Promotion:** A `generated` or `experimental` dataset MUST NEVER be labeled `human-verified` or `imported-upstream-verified`, nor placed inside `corpus/datasets/human-verified/`.
2. **Record-Level Monotonicity:** Every record inside a dataset MUST satisfy `TIER_RANK[record.verification_tier] >= TIER_RANK[manifest.verification_tier]`. A single `generated` record inside a `human-verified` or `imported` JSONL file fails validation.
3. **Downward Tier Propagation on Merge:** Merging datasets from multiple tiers sets the output manifest's `verification_tier` to the **lowest** contributing tier. Including any provisional source with `--include-provisional` permanently sets `"contains_provisional": true` and downgrades `verification_status` to `provisional-generated` or `experimental-draft`.
4. **Deterministic Conflict Resolution Precedence:** When merging duplicate keys across approved sources, conflicts resolve deterministically in strict order:
   1. **Explicit override** (`--override-file`)
   2. **Higher trust tier** (`human-verified > imported > generated > experimental`)
   3. **Higher frequency**
   4. **Deterministic lexicographical tie-breaker** `(source, canonical_json)`
   - On same-tier non-override vocabulary merges, `flags` bitmasks are OR'd so safety flags (`FLAG_OFFENSIVE = 1`) are never silently dropped.

---

## 3. Licensing Policy & Allowed License Registry

### 3.1 Original Community Contributions (`CC0-1.0`)
All original vocabulary lists, Romanized pairs, natural/code-mixed sentences, spelling corrections, and normalization test vectors authored for Akshar Corpus are dedicated to the public domain under **`CC0-1.0`** (`SPDX-License-Identifier: CC0-1.0`). Using `CC0-1.0` allows original Nepali linguistic data to be combined cleanly with `Apache-2.0` code, `LGPL-2.1` data packs, academic benchmarks, and downstream open-source keyboards without license incompatibility.

### 3.2 Third-Party Dataset License Preservation
Imported third-party open-source datasets MUST preserve their exact upstream license, copyright holder attribution, source URL, and cryptographic provenance:

| Allowed License ID | SPDX | Pack Separation & Obligations |
| :--- | :--- | :--- |
| `CC0-1.0` | `CC0-1.0` | Unrestricted reuse; preferred default for Akshar community datasets. |
| `MIT` / `SCOWL-Permissive` | `MIT` | Retain upstream copyright & README notice (e.g. SCOWL `en_US`). |
| `BSD-2-Clause` / `BSD-3-Clause` | `BSD-*` | Retain copyright notice and disclaimer. |
| `Apache-2.0` | `Apache-2.0` | Retain Apache-2.0 license and NOTICE attributions. |
| `Unicode-3.0` | `Unicode-3.0` | Retain Unicode permission notice (e.g. CLDR Nepali emoji annotations). |
| `CC-BY-4.0` | `CC-BY-4.0` | Retain required attribution (e.g. Leipzig Corpora statistical lists). |
| `LGPL-2.1` / `LGPL-2.1-only` / `LGPL-2.1-or-later` | `LGPL-2.1-*` | **Separable Data Pack Required:** Include verbatim LGPL-2.1 text, upstream attribution, and reproducible source recipe (`.dic`/`.aff`). NEVER copy rows into `Apache-2.0` source files. |
| `CC-BY-SA-4.0` | `CC-BY-SA-4.0` | **Separable Data Pack Required:** Derivative lexical packs retain `CC-BY-SA-4.0` ShareAlike terms and Wikimedia attribution. |

### 3.3 Prohibited Licenses & Public Web-Page Rule
> [!CAUTION]
> **Public Nepali Web Pages Are NOT Freely Redistributable:**
> Being publicly accessible on the internet (Nepali news portals, online magazines, personal blogs, social media posts, public PDFs, or government websites without an explicit open license) does **NOT** grant permission to copy, store, or redistribute text in Akshar Corpus.

The following are **permanently prohibited** and rejected by `akshar_corpus.py validate`:
- **Non-Commercial / No-Derivatives licenses:** `CC-BY-NC-*`, `CC-BY-ND-*`, `CC-BY-NC-SA-*` (violates Open Source Definition and F-Droid FOSS criteria).
- **Proprietary / Freeware / Unlicensed sources:** e.g. `Preeti.ttf`, proprietary mobile keyboard databases, unattributed scraped wordlists.
- **Raw scraped web prose:** Even when training frequency weights from legally cleared corpora (for example `Leipzig CC-BY-4.0`; IndicCorp v2, whose dataset licence is `CC0-1.0`, is class `internal` and nothing computed from it is shipped), Akshar ships **ONLY** aggregated word frequencies and n-gram statistics - NEVER raw crawled web sentences.
- **Incompatible Copyleft Mixing:** `akshar_corpus.py merge` refuses merging `LGPL-2.1-only` datasets with `CC-BY-SA-4.0` datasets into a single artifact; incompatible copyleft datasets must remain in separate data packs.

---

## 4. Privacy & PII Scrubbing Rules

Akshar is an offline, zero-telemetry Nepali keyboard ecosystem. No personally identifiable information (PII) may enter `corpus/` or any exported dictionary package.

### 4.1 Mandatory Automated PII Rejection (`import` and `validate`)
Every string field across all dataset types (checked across both ASCII digits `0–9` and Nepali Devanagari digits `०–९`) MUST pass automated PII rejection for:
1. **Email addresses** (e.g. `name@domain.tld`, `mailto:...`).
2. **URLs & web handles** (`http://`, `https://`, `ftp://`, `www.*`).
3. **Phone numbers** (international `+977-...`, `+1 ...`, formatted landlines `01-4412345`, `(555) 123-4567`, 3-group phones, and 10-digit Nepali mobile numbers `98xxxxxxxx` / `97xxxxxxxx` / `96xxxxxxxx` in ASCII or Devanagari digits `९८xxxxxxxx`).
4. **13–19 digit payment / card / account numbers** (contiguous or space/hyphen-grouped, e.g. `4532-1234-5678-9012`, `४५३२-१२३४-५६७८-९०१२`).

Records failing automated PII screening are rejected during `import` (logged by reason in `*.import_report.json`) and cause `validate` to exit non-zero if present in any committed dataset.

### 4.2 Human PII Review Checklist (Required for Sentences & Benchmarks)
Automated regexes cannot catch every privacy leak in natural prose. Before promoting any `sentence_pair` or benchmark dataset to `human-verified`, human reviewers MUST verify:
- No real private individuals' full names paired with personal facts, locations, or contact details (use generic names or well-known public/historical figures only where contextually relevant).
- No Nepali citizenship numbers (नागरिकता नं.), national ID numbers, passport/license numbers, bank account numbers, or exact home street addresses.
- No private chat logs, SMS exports, or personal emails submitted without scrubbing and explicit CC0 authorship.

### 4.3 Non-Censorship Offensive Word Policy
Potentially offensive or sensitive words are marked with bit `0` (`FLAG_OFFENSIVE = 1`) rather than silently deleted:
- Runtime NLP suppresses bit-`1` entries from unsolicited next-word/autocorrect predictions by default.
- Users who explicitly type a flagged word are **never** censored or blocked.

---

## 5. Devanagari Unicode Normalization & Orthographic Hygiene

All text stored in `corpus/` (except the intentionally raw `input` test column in `normalization` vectors) MUST satisfy:
1. **Unicode NFC Canonical Form:** `text == unicodedata.normalize("NFC", text)`.
   - `न + ़ → ऩ` (`U+0929`), `र + ़ → ऱ` (`U+0931`), `ळ + ़ → ऴ` (`U+0934`) compose under NFC.
   - Composition-excluded precomposed nukta letters `U+0958..U+095F` (e.g. `क़`, `ड़`) canonicalize to base consonant + `U+093C` (`क + ़`, `ड + ़`), matching Unicode Standard and `DevanagariUnicodeComposer.normalizeDevanagari`.
2. **Canonical Combining Mark Order:** `nukta (U+093C)` → `virama (U+094D)` / dependent vowel matras → `candrabindu/anusvara/visarga (U+0901..U+0903)` → Vedic marks.
3. **Legacy Repair:** Fake vowel pairs (`अा→आ`, `अो→ओ`, `अौ→औ`, `अे→ए`, `अै→ऐ`, `एे→ऐ`) and ASCII colons used as visarga (`दु:ख→दुःख`) are repaired at ingestion.
4. **Conjunct-Aware ZWJ / ZWNJ Hygiene:**
   - **Preserve** medial `ZWJ (U+200D)` and `ZWNJ (U+200C)` immediately after Devanagari halanta (`U+094D`) before a Devanagari consonant - essential for Nepali eyelash-ra (`गर्‍यो`, `भर्‍याङ`) and explicit halanta (`क्‌ष`).
   - **Strip** UTF-8 BOM (`U+FEFF`), C0/C1 control characters, zero-width space (`U+200B`), soft hyphen (`U+00AD`), bidi noise, and stray leading/trailing/non-conjunct `ZWJ`/`ZWNJ`.
5. **Living Orthographic Variants (`FLAG_VARIANT = 2`):**
   - Widely typed living Nepali spellings (e.g. `तपाई`, `सधैं`, `सन्चै`, `ठिक`, `संग्रह`, `बिचमा`) are retained alongside Nepal Academy standards (`तपाईं`, `सधैँ`, `सञ्चै`, `ठीक`, `सङ्ग्रह`, `बीचमा`) with `flags |= 2` (`LIVING_VARIANT`) and `is_living_variant: true` / `auto_correct_safe: false` in `correction_pair` datasets so Akshar never aggressively overwrites valid living usage.

---

## 6. Human Verification Gates & Contribution Workflow

### 6.1 Submission Gate (All Corpus PRs)
Every Pull Request adding or updating data under `corpus/` MUST:
1. Include an explicit license declaration (`CC0-1.0` for original contributions, or verified upstream license + attribution for `imported` datasets).
2. Include a valid `*.manifest.json` matching `corpus/schemas/dataset_manifest.schema.json` with exact `sha256` and `record_count`, and update `corpus/manifests/catalog.json`.
3. Pass `python3 -B tools/corpus/akshar_corpus.py validate --corpus-dir corpus` and `python3 -B -m unittest -v tools/corpus/test_corpus.py` with zero errors.

### 6.2 Human Linguistic Review Gates
| Action | Minimum Human Review Requirement |
| :--- | :--- |
| Adding `experimental` or `generated` research dataset | 1 maintainer license + PII audit (never eligible for production merge). |
| Importing new third-party `imported` open dataset | 1 maintainer legal/license audit against `docs/DATA_SOURCES.md` + reproducible build recipe + SHA-256 pinning. |
| Adding ≤ 500 records to `human-verified` vocabulary/romanized/correction sets | 1 native Nepali linguistic reviewer inspecting spelling, living-variant flags, NFC, and PII. |
| Adding > 500 records, sentence corpora, or benchmark suites to `human-verified` | **2 independent native Nepali reviewers** (100% review for benchmarks; ≥ 10% random audit sample with < 1% defect rate for large wordlists; inter-annotator agreement check for corrections/benchmarks). |
| Promoting any `generated` asset to `human-verified` | **100% line-by-line human audit** by 2 native Nepali reviewers, re-issued under a new `dataset_id` with reviewer metadata. |

### 6.3 Future Owner-Supplied Wordlist Onboarding Path
When the project owner provides a curated Nepali wordlist in the future (in CSV, TSV, JSON, JSONL, or TXT):
1. Ingest with `tools/corpus/akshar_corpus.py import` specifying explicit `--license` (e.g. `CC0-1.0`), `--source`, and `--tier`.
2. Review `<dataset_id>.import_report.json` (PII rejections, invalid script rows, conflicts).
3. Validate with `akshar_corpus.py validate --manifest ...`.
4. Merge with approved sources via `akshar_corpus.py merge --allow-tiers human-verified,imported` OR export directly via `akshar_corpus.py export-package` into an `akshar-dict-v1` TSV and feed into `tools/dict-pipeline/build_dictionaries.py --extra-nepali <exported.tsv>`.

---

## 7. Dictionary Package Release, Compatibility & Rollback Lifecycle

Offline dictionary packages exported by `tools/corpus/akshar_corpus.py export-package` follow a strict release and rollback contract governed by `corpus/schemas/dictionary_package.schema.json`.

### 7.1 Required Package Artifacts
Every release directory MUST contain:
1. **`akshar_<lang>_<version>.tsv`**: UTF-8 (no BOM), Unix `\n`, `# akshar-dict-v1 locale=<locale> license=<license>` header, 3-column `word<TAB>freq<TAB>flags` sorted strictly by `(-freq, word)`, NFC-valid, quantized `1..255`.
2. **`package_manifest.json`**:
   - `version`: Release version string (semver or `akshar_<lang>_vN`).
   - `source_manifest`: Cryptographic pointer (`dataset_id`, `manifest_sha256`, `dataset_sha256`, `verification_tier`, `contributing_manifests`).
   - `license` & `license_spdx` & `redistribution_allowed`.
   - `sha256`: Exact SHA-256 digest of the exported `.tsv` artifact.
   - `min_engine_version` & `compatibility`: Minimum `core/nepali-linguistics` engine version, `akshar-dict-v1` format, `NFC` guarantee, `1..255` frequency scale, and flags bitmask contract.
   - `validation_results`: Structured automated gate results (`passed`, `checked_at_utc`, `nfc_valid`, `pii_clean`, `tier_policy_passed`, `duplicate_count`, `invalid_count`, `warnings`, `errors`).
   - `changelog`: Non-empty list of human-readable release changes.
   - `rollback_from`: Previous stable package version identifier (or `null` for the initial release).

### 7.2 Release Promotion Gates
Before shipping a dictionary package in an Akshar release or optional pack update:
1. `contains_provisional` MUST be `false` (no unverified `generated`/`experimental` records).
2. `akshar_corpus.py validate --package-manifest <path>/package_manifest.json` MUST pass with `0` errors.
3. Downstream `tools/dict-pipeline/build_dictionaries.py --verify-only` (when integrated into bundled assets) and linguistics regression tests MUST pass with zero regressions on core Nepali words, eyelash-ra, and living variants.
4. License notices (`LICENSE_*`, `README_*`, `PROVENANCE.json`, `THIRD_PARTY_NOTICES.md`) MUST match the package's effective license.

### 7.3 Deterministic Rollback Procedure
If a released dictionary package causes ranking regressions, missing everyday Nepali words, unexpected autocorrect behavior, or a licensing/provenance dispute:
1. **Identify Rollback Target:** Read `rollback_from` in the faulty release's `package_manifest.json` to locate the exact prior stable package version and its pinned `sha256` + `source_manifest`.
2. **Verify Prior Artifact Integrity:** Validate the prior package's `package_manifest.json` and `.tsv` SHA-256 via `akshar_corpus.py validate --package-manifest ...` (or rebuild bit-identically from the pinned `source_manifest` commit).
3. **Publish Hotfix Rollback Release:** Emit a new monotonically increasing package version (e.g. `2.0.1`) whose contents match the verified prior stable dataset, recording `"rollback_from": "<faulty-version>"` and an explicit reason in `changelog`, so offline update clients cleanly replace the faulty package without downgrade errors.
4. **Post-Mortem Gate:** Add regression vectors for the failure mode to `corpus/datasets/human-verified/` before re-shipping the reverted change.

## 8. Privately Contributed Corpora & the Repository Guard

Akshar may use a corpus that its rights holder contributes privately, with permission for linguistic research, data processing, model training and for distributing approved derived linguistic resources. Such a corpus is **not** part of Akshar Corpus, is not a public dataset and is never licensed onward. The first one is registered as `akshar-private-literary-archive` (Akshar Private Nepali Literary Corpus: privately contributed Nepali literary and editorial corpus, used with permission).

### 8.1 Rules
1. The raw material, every text extracted from it, its private manifests and reports, and everything that identifies where it came from stay on local storage outside every git repository. They never go to GitHub, Git LFS, a model hub, cloud storage, an external AI service, a container image, an APK or AAB, a CI artifact or a release attachment.
2. Repository files, commit messages, branch names and public reports name such a corpus only by its neutral source ID and public description.
3. Only approved, sanitized and non-reconstructive derived resources (for example aggregated word statistics above a document-frequency threshold) may be considered for distribution, and only after a privacy and memorization audit of that artifact and the owner's approval. Until then nothing computed from a private corpus is committed or bundled.
4. Public code may hold generic extraction and training utilities. It holds no private path, no private content and no origin-identifying string, and its test fixtures are invented.

### 8.2 The guard (`scripts/ci/check_private_corpus.py`)
The guard fails a commit or a CI run on these rules, and on the packaging rules of 8.3:

| Rule | What it finds |
|---|---|
| `path` | a file inside a private corpus folder, a site export extension (`.wxr`), or a private artifact file name (raw export, normalized documents, private manifests, audits and frequency tables) |
| `export` | markers of a site export (extended RSS items, author records) in a file, also one level inside gzip and zip files |
| `private-path` | a private corpus folder path written in a file or a commit message |
| `fingerprint` | a file that is a registered raw archive, or its checksum or byte size written in a file. `scripts/ci/private_corpus_fingerprints.json` stores only hashes of the checksum and of the size, never the values |
| `identifier` | a string of the local private identifier list, in a file, a path, a commit message or (with `--refs`) a branch or tag name. The list lives with the private corpus, is never committed, and exists only on machines that hold the corpus, so this rule does not run in CI. Matched text is never printed, only the line number of the list. An entry written as `text<TAB>allow=glob,glob` is not reported in files whose path matches a glob and is still reported everywhere else |

It runs in CI over all tracked files (`python3 -B scripts/ci/check_private_corpus.py`) with its unit tests (`scripts/ci/test_check_private_corpus.py`, invented fixtures only). On a machine that holds a private corpus, install the hooks once per clone so that staged files, ref names and commit messages are checked before every commit:

```bash
git config core.hooksPath scripts/hooks
```

The identifier list is found through `AKSHAR_PRIVATE_IDENTIFIERS` (a file), `AKSHAR_PRIVATE_CORPUS_DIR` (a corpus folder) or `AKSHAR_DATA` (the local data root). Register a new raw archive with `--print-fingerprint RAW_FILE`, which prints the two hashes to add.

### 8.3 Packaging exclusions (`scripts/ci/packaged_assets.py`)
The app package is closed by a list, not by good intentions: `docs/ASSET_PROVENANCE.json` declares every asset the app ships, and whatever it does not declare is not packaged. The rules read that record:

| Rule | What it finds |
|---|---|
| `unexpected-asset` | an asset that no group of the record declares (`bundled_asset_groups`) |
| `forbidden-asset` | an asset matching `forbidden_asset_globs`, or of a file type of raw exports and dumps (`raw_export_file_globs`: `.xml`, `.sql`, `.jsonl`, `.csv`, `.warc`, `.mbox` and their compressed forms), also inside a folder a group declares by a wildcard |
| `raw-resource` | a file under `res/raw` of the source tree that `raw_resource_files` does not name, or a raw resource of a forbidden or export file type |
| `data-file` | a model, count or table file (`data_file_globs`: `.akd`, `.aklm`, `.tsv`, `.onnx`, `.bin`, `.arpa`, `.sqlite` and similar) that is declared only by a wildcard; whose group states no `distribution_class` from `shippable_distribution_classes` (`production`, `pack`; never `internal`); whose group names no manifest (`provenance_file` or `manifest_file`) or one that is not in the tree; whose manifest declares, for itself or for a source or pack it was built from, a class that may not ship (also `internal_statistics_used`); or whose bytes differ from the checksum its manifest states. A group that describes its own files (`model_record.files`, `file_record`) needs no separate manifest: the record is the manifest and must state a checksum for the file |
| `recorded-file` | a file whose checksum the record itself states (`model_record.files` or `file_record` of its group: `model.int8.onnx`, `tokenizer.json`, `cmvn.json`, `LICENSE-MODELS.md`, `boundary-rules.v1.json`) and whose bytes differ from it, in the tree or in a package; or a tree or package that holds some files of such a group and lacks another (a model without its licence notice). A package with none of them, such as the Strict Offline edition, is fine |

They are applied in three places:

1. **The tree.** The guard's default mode applies them to every tracked file under `app/src/*/assets` and `app/src/*/res/raw`, in CI and locally.
2. **The Gradle build.** `:app:verifyPackagedAssets` runs before `preBuild` of every variant and stops the build when a file of the asset folders is not declared or matches a forbidden or export pattern; the message names the rule and the file. It reads the same record and knows nothing else; the manifest and class of a data file and the checksums of the recorded files are checked by the guard. An asset folder that does not exist is an empty folder to it.
3. **The built packages.** `python3 -B scripts/ci/check_private_corpus.py --archives <APK or AAB> ...` reads every file inside a package: the content rules of 8.2 (export markers, private paths, registered archives, and the identifier rule where the list exists) over code, resources and assets, one level into gzip and zip files, and the packaging rules over `assets/` and `res/raw/` of an APK and of every module of an AAB. CI runs it on the three debug APKs of every build (`android.yml`), on the APKs of a release (`release.yml`) and on the Play bundle before it is kept (`play-aab.yml`).

To ship a new asset, declare it in a group of the record in the same change. A model, count or table file needs its own entry (no wildcard), a `distribution_class` and a manifest, or a `model_record` or `file_record` in its group that states its checksum (written by `tools/provenance/voice_model.py` for the voice model). The local-only lexicon overlay of `-Pakshar.localNepaliAkd` is not declared on purpose: a package built with it fails the scan and cannot pass CI. Tests with one failing case per rule, and invented APK and AAB files: `scripts/ci/test_packaged_assets.py`.

### 8.4 Other layers
`.gitignore` and `.dockerignore` exclude private corpus folders and artifact names. `docs/ASSET_PROVENANCE.json` lists them under `forbidden_asset_globs`, so `tools/sbom/validate_compliance.py` fails on such a file among the app assets or inside a built APK, in addition to its rule that every packaged asset must be declared and to the packaging exclusions of 8.3. The guard is a safety net, not a licence review: it cannot recognise text that was retyped or paraphrased.
