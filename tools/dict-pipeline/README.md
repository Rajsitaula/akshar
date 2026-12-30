# Akshar (अक्षर) Reproducible Dictionary Pipeline

> Pure Python 3 standard-library pipeline (zero `pip` dependencies) that builds, cleans, normalizes, and cryptographically verifies Akshar's bundled Nepali (`ne_NP`) and English (`en_US`) dictionary assets.

## 1. Quick Start - Reproducible Build & Verification

Run from the repository root:

```bash
# Build all dictionary assets from pinned sources.json (downloads cached outside repo)
python3 tools/dict-pipeline/build_dictionaries.py

# Verify generated assets and PROVENANCE.json SHA-256 checksums (zero network access)
python3 tools/dict-pipeline/build_dictionaries.py --verify-only

# Run the automated pipeline & asset verification test suite
python3 -B -m unittest tools/dict-pipeline/test_pipeline.py

# Check that every pack manifest matches its folder
python3 -B tools/dict-pipeline/pack_manifests.py --check

# After a rebuild: bring every notice, manifest and document that states a fact about the
# Nepali lexicon in step with ne_NP/PROVENANCE.json, then prove it (see tools/provenance/README.md)
python3 tools/provenance/sync.py
python3 tools/provenance/sync.py --check
```

Raw upstream `.dic`/`.aff`/license files are downloaded into `--cache-dir` (default: `/tmp/akshar-dict-cache`) and verified against pinned SHA-256 checksums in `tools/dict-pipeline/sources.json`, so temporary upstream files are never left untracked inside the repository.

For offline rebuilds using an already-populated cache:

```bash
python3 tools/dict-pipeline/build_dictionaries.py --cache-dir /tmp/akshar-dict-cache --no-download
```

## 2. How the Nepali lexicon is built

Method, formulas, tier rules and every parameter with its origin are in
[`docs/linguistics/VOCABULARY_PIPELINE.md`](../../docs/linguistics/VOCABULARY_PIPELINE.md). In short:

| Step | Module | What it does |
| :--- | :--- | :--- |
| vocabulary | `build_dictionaries.py`, `morphology.py` | roots and affix forms of the pinned Hunspell files, with three affix rules corrected; the project's own word lists; the words of the engine's Kotlin lists |
| admission | `vocabulary_admission.py` | adds words that independent open sources show, per licence scope; writes `sources/packs/<pack>/admitted_words.tsv.gz` or `words.tsv.gz` |
| loanwords, names, spellings | `roman_spellings.py` | adds words of today the lexicon lacks and the Roman spellings their sound does not give; writes `sources/packs/base/admitted_modern.tsv.gz` and `roman_spellings.tsv.gz` |
| mixed-case names | `build_names.py` | writes `ime/dict/names/akshar_names_v1.txt`: names such as `eSewa` that typing leaves alone |
| counts | `prepare_open_corpora.py`, `corpus_counts.py` | prepares open corpora and reduces them to count tables per licence group under `sources/packs/` |
| names | `prepare_name_lists.py` | name words from open name lists, for the PROPER_NOUN tier |
| repairs | `orthography_repairs.py` | eyelash, joiner and conjunct-order rules; the alias table |
| tiers | `tiers.py` | one eligibility tier per entry, stored in the high four bits of the flags |
| engine forms | `engine_forms.py` | the engine's reading of little-attested entries as regular forms (`sources/akshar/engine_forms.tsv.gz`), so that a stored form of a common word is not ranked below an unstored one |
| weights | `weighting.py` | one weight scale from corpus counts; no value is set by hand |
| uses after a number | `number_context.py` | a word the keyboard supplies after a number (a classifier, a unit) is weighed by its uses that do not stand directly after a number; reads `sources/packs/<pack>/number_context/<corpus>.tsv.gz`, counted by the engine's own tool so that build and keyboard share one definition of "after a number" |
| assembly | `nepali_lexicon.py` | calls the steps above and builds the pair table |
| packs | `pack_manifests.py` | `PACK.json` and `ATTRIBUTION.md` per pack; `--check` in CI style |
| measurement | `measure_lexicon.py` | tiers, weights, pair checks, coverage of development text, sizes |

The default build is the clean build: it reads `production`-class sources only. `--foss-only` is
still accepted and does nothing. Other configurations are for measurement and write outside the
repository:

```bash
python3 tools/dict-pipeline/build_dictionaries.py --configuration base+open-sa --nepali-only \
  --output-dir <work>/build/open-sa/dict --report-dir <work>/build/open-sa/report
```

`--report-dir` writes the per-entry provenance table (`entries.tsv.gz`) and the review lists
(repairs, fragments, glued forms, unverified entries, variant pairs for a linguist, entries
beside a far more frequent spelling neighbour, followers of numbers with both weights). They are
never shipped.

The number-context tables are remade when a corpus is recounted or the engine's follower list or
number kinds change, in two steps (the engine is Kotlin, the build Python), then the pack
manifests are regenerated:

```bash
java -cp <core jar and its libraries> org.akshar.linguistics.benchmark.AksharBenchmarkCli typing-context \
  --mode number-context --train <prepared>/<corpus>/train.txt --out <work>/<corpus>.tsv
python3 tools/dict-pipeline/number_context.py table <work>/<corpus>.tsv <corpus> \
  --pack-dir tools/dict-pipeline/sources/packs/<pack>
python3 -B tools/dict-pipeline/pack_manifests.py
```

`table` refuses counts made on a text other than the one the pack's word counts were made from.

### Optional overlays

- `--extra-nepali <path>` (repeatable): a `.txt` word list or a TSV `word<TAB>freq[<TAB>flags]`.
  The words enter the vocabulary after NFC normalization and the Devanagari checks; flags are
  ORed in. The `freq` column is ignored: every weight comes from corpus counts.
- `--extra-bigrams <path>` (repeatable): TSV `word1<TAB>word2<TAB>freq` (`1..255`), merged into
  `akshar_ne_bigrams_v1.tsv`.
- `--extra-trigrams <path>` and `--extra-romanized <path>`: written to
  `akshar_ne_trigrams_v1.tsv` and `akshar_ne_romanized_v1.tsv` when given.
- `--blocklist <path>` (repeatable, one word per line): sets bit 0 (`FLAG_OFFENSIVE`). The
  project's own list is `sources/akshar/offensive_ne.txt`.

> **Non-Censorship Policy:** Flagged entries are **never deleted** from the dictionary. Runtime NLP suppresses bit-`1` entries from unsolicited next-word/autocorrect predictions when offensive filtering is enabled, while never blocking a word the user explicitly types.

## 3. License Separation & Provenance Rules

Akshar maintains strict license boundary separation between application source code and bundled linguistic data packs:

| Asset Directory / File | Upstream Source | License | Separation Rule |
| :--- | :--- | :--- | :--- |
| `app/src/main/assets/ime/dict/ne_NP/*` | Several sources, each named in `PROVENANCE.json` (`lexicon_manifest`): the vocabulary of the Madan Puraskar Pustakalaya (MPP) Nepali Hunspell `ne_NP` (Release 1.1, 2006-10-17, via LibreOffice dictionaries, `LGPL-2.1-only`), the project's own lists (`Apache-2.0`), words admitted on the evidence of open sources, and weights and word pairs computed from aggregate counts of open corpora | **No single licence for the combined file.** Each part keeps the licence and attribution of its source (owner decision of 2026-12-25); the file headers say `license=per-source record=PROVENANCE.json` | Shipped as a separable linguistic data pack with `README_ne_NP.txt`, the verbatim `LICENSE_LGPL-2.1.txt` for the MPP part, `PROVENANCE.json`, the generated `NOTICE` section and the AboutLibraries entries. The statements about sources and licences are written by `tools/provenance/sync.py` from the record of the build, never by hand. **Never** copy lexicon rows into `Apache-2.0` Kotlin/Swift source files. |
| `app/src/main/assets/ime/dict/en_US/*` & `app/src/main/assets/ime/dict/data.json` | SCOWL `en_US` Size 60 (Version 2020.12.07, Kevin Atkinson) + Ispell BSD `en_US.aff` via LibreOffice dictionaries | **SCOWL Permissive (MIT/BSD-style)** | Replaces upstream FlorisBoard's unattributed `data.json` with a 100% SCOWL-derived, license-audited English lexicon accompanied by `README_en_US.txt`, `PROVENANCE.json`, and AboutLibraries entry (`scowl-en-us.json`). |
| `tools/dict-pipeline/*` & Kotlin/Swift code | Akshar Contributors | **Apache-2.0** | Build scripts and runtime engine code remain `Apache-2.0`, loading data packs cleanly at runtime from assets. |

## 4. Output File Schemas

### `app/src/main/assets/ime/dict/ne_NP/akshar_ne_v1.tsv`
- Encoding: UTF-8 (no BOM), Unix `\n` line endings, Unicode **NFC**.
- Line 1 header:
  ```text
  # akshar-dict-v1 locale=ne-NP license=per-source record=PROVENANCE.json
  ```
- Data rows (`word<TAB>freq<TAB>flags`), deterministically sorted by `(-freq, word)`:
  - `word`: valid NFC Devanagari (`U+0900..U+097F` plus a medial `U+200D` in the eyelash `र्‍`).
  - `freq`: integer `1..255`, the weight of `weighting.py` on 255 levels. The engine reads it as `1..1000`.
  - `flags`: `(tier << 4) | bits`.
    - bits: `1` OFFENSIVE, `2` SECONDARY_VARIANT, `4` EXTENDED_VOCABULARY, `8` COMPOUND
    - tier: `1` COMMON, `2` RARE, `3` INFLECTED, `4` REGIONAL, `5` PROPER_NOUN, `6` BOUND_MARKER, `7` UNVERIFIED, `8` FRAGMENT, `9` MISSPELLING (`0` is not used by this build)
    - EXTENDED is set for tiers 7, 8 and 9 and for RARE entries that no corpus shows.

### `app/src/main/assets/ime/dict/ne_NP/akshar_ne_aliases_v1.tsv`
- Header `# akshar-aliases-v1`, rows `input<TAB>preferred<TAB>kind`, kind one of `misspelling`, `joiner`, `conjunct-order`, `eyelash`, `variant`.
- `preferred` is a lexicon entry. An `input` is not an entry and is not offered as output.

### `app/src/main/assets/ime/dict/ne_NP/akshar_ne_roman_v1.tsv`
`roman<TAB>word[ word ...]`, sorted by the lower-case Roman form, the best shown word first.

### `app/src/main/assets/ime/dict/names/akshar_names_v1.txt`
One name per line in ASCII order, with its capitals.

### `app/src/main/assets/ime/dict/ne_NP/akshar_ne_bigrams_v1.tsv`
- Rows `word1<TAB>word2<TAB>freq`, built from the pair counts of the `base` pack and filtered by rule.

### `app/src/main/assets/ime/dict/en_US/akshar_en_v1.tsv`
- Encoding: UTF-8 (no BOM), Unix `\n` line endings.
- Line 1 header:
  ```text
  # akshar-dict-v1 locale=en-US license=SCOWL-Permissive
  ```
- Data rows (`word<TAB>freq<TAB>flags`), deterministically sorted by `(-freq, word)`:
  - `word`: Clean SCOWL-derived alphabetic/contraction word matching `^[A-Za-z][A-Za-z'-]*$`, deduplicated case-insensitively while preserving proper-case display (e.g. `I`, `I'm`, `Nepal`, `Nepali`, `Kathmandu`, `Monday`).
  - `freq`: Integer `1..255` tiered frequency weighting strictly over SCOWL entries.
  - `flags`: Bit `1` (`FLAG_OFFENSIVE`) propagated from SCOWL's `NOSUGGEST` (`!`) affix flag and optional `--blocklist`.

### `app/src/main/assets/ime/dict/data.json`
- Compact UTF-8 JSON object `{ "word": freq_1_to_255 }` with lowercase keys derived 100% from SCOWL `en_US` (excluding `NOSUGGEST`-flagged words), preserving compatibility with FlorisBoard `LatinLanguageProvider` callers and tests with full provenance tracked in `en_US/PROVENANCE.json`.

## 5. Vocabulary Processing Pipeline (`process_vocabulary.py`) & Compact Binary Lexicon (`akd_compiler.py`)

### Processing Raw Headword Files (`.txt`, `.json`, `.jsonl`, `.tsv`, `.csv`)
Use `process_vocabulary.py` to normalize, validate, deduplicate, and classify raw Nepali vocabulary files without modifying the original input:

```bash
python3 tools/dict-pipeline/process_vocabulary.py \
  --input /path/to/nepali_headwords.txt \
  --output-dir local-datasets/my-dataset
```

- Preserves the original source file untouched and records its SHA-256 hash.
- For JSON dictionary arrays, extracts **headwords only** (never copies definitions or prose).
- Normalizes to Unicode NFC, strips BOM/NBSP/ZWSP/control chars, fixes legacy fake vowels, preserves valid contextual `ZWJ`/`ZWNJ` adjacent to Halant (`्`), safely expands valid full-word slash variants while rejecting truncated suffix fragments, preserves short particles and uncommon/literary/Sanskrit words, and outputs:
  - `single_words.txt`, `compounds.txt`, `multi_word_expressions.txt`, `rejected.tsv`, `processing_report.json`, `processing_report.md`, and `PROVENANCE_TEMPLATE.json` (`"redistribution_confirmed": false` by default).

### Compiling & Verifying Compact `AKD1` v1 Binary Lexicons (`.akd`)
`build_dictionaries.py` compiles `app/src/main/assets/ime/dict/ne_NP/akshar_ne_v1.akd` from `akshar_ne_v1.tsv` and `akshar_ne_bigrams_v1.tsv` alone. The entry and pair counts, the CRC-32 and the sizes are recorded in `ne_NP/PROVENANCE.json`. The binary layout is unchanged (`freq` uint16, `flags` uint8), so an engine that knows only the four low flag bits reads the file as before.

```bash
# Recompile the .akd from the committed TSV files; gives the same bytes as the full build
python3 tools/dict-pipeline/build_dictionaries.py --rebuild-akd-only
```

To compile or verify a standalone local `.akd` overlay:

```bash
python3 tools/dict-pipeline/akd_compiler.py \
  --base-tsv local-datasets/my-dataset/my_words.tsv \
  --bigrams app/src/main/assets/ime/dict/ne_NP/akshar_ne_bigrams_v1.tsv \
  --output local-datasets/my-dataset/akshar_ne_local.akd \
  --verify
```

- **Local-only Android build overlay (optional):** Pass `-Pakshar.localNepaliAkd=/abs/path/to/local.akd` to Gradle to bundle a private local overlay (`ime/dict/ne_NP/akshar_ne_local.akd`) without modifying `src/main/assets/`.

### `PROVENANCE.json` (in `ne_NP/` and `en_US/`)
Records upstream URLs, raw input SHA-256 hashes, output SHA-256 hashes (including `akshar_ne_v1.akd` CRC-32, byte sizes, and component counts), license metadata, attribution notices, and separate project-owner integration decision records.

`ne_NP/PROVENANCE.json` also holds `lexicon_manifest` (written by `lexicon_manifest.py`): entry counts in total, by origin and by pack; each pack with its licence, manifest checksum and sources with their licence and attribution; the licence expression of the parts with the questions left to the owner; the quarantined files no step reads; and fingerprints of the pipeline code and of the inputs. It is the one source of truth for every statement about the Nepali lexicon in the repository: `tools/provenance/sync.py` writes the notices, manifests and documents from it and `--check` fails when one of them differs.
