# Akshar Corpus (अक्षर कर्पस)

> **Independent, community-driven, open-source Nepali language dataset repository and verification framework for Akshar (अक्षर).**

Akshar Corpus provides clean schemas, cryptographic provenance manifests, strict license separation, automated PII filtering, and reproducible build tooling to grow high-quality open Nepali linguistic datasets without ever mixing unverified, generated, or legally ambiguous data into verified dictionaries.

> [!IMPORTANT]
> **Truth & Provenance Disclosure:**
> - The Nepali lexicon in this source tree (`akshar_ne_v1.akd`) holds <!--lex:entries-->165,474<!--/lex--> entries: <!--lex:from-hunspell-->49,931<!--/lex--> from the Madan Puraskar Pustakalaya (MPP) Hunspell dictionary (its roots and the forms its affix rules make, `LGPL-2.1-only`), <!--lex:from-own-lists-->303<!--/lex--> from the project's own lists (`Apache-2.0`) and <!--lex:from-admitted-->115,240<!--/lex--> words admitted by the project's pipeline on the evidence of open sources; weights and word pairs are computed from aggregate counts of open corpora (zero raw sentences). The Academy-derived word lists (a third-party dump of the *Nepali Brihat Sabdakosh*; no licence was found for the data) are quarantined: no build of this source tree reads them. The released <!--lex:released-tag-->v0.8.0-alpha.1<!--/lex--> APKs still carry the older lexicon of <!--lex:released-entries-->193,423<!--/lex--> entries that contained them. Sources, licences and attribution: [`docs/LEXICON_PROVENANCE.md`](../docs/LEXICON_PROVENANCE.md).
> - The corpora whose aggregate counts give the weights and word pairs are listed with their licences in [`docs/LEXICON_PROVENANCE.md`](../docs/LEXICON_PROVENANCE.md). The 58,000-word `en_US` lexicon uses SCOWL Size 60 (`SCOWL-Permissive`).
> - Every count listed below distinguishes **verified current inventory** from **future collection targets**.

---

## 1. License Tiers

Akshar Corpus enforces strict license boundaries so downstream keyboards, NLP libraries, academic researchers, and F-Droid builds remain legally clean:

| License Tier | Applies To | License | Redistribution Rule |
| :--- | :--- | :--- | :--- |
| **Original Community Contributions** | Vocabularies, Romanized pairs, natural/code-mixed sentences, spelling corrections, normalization tests authored for Akshar Corpus | **`CC0-1.0`** (Public Domain Dedication) | Unrestricted reuse across Akshar data packs and the wider Nepali NLP ecosystem. |
| **Imported Permissive Third-Party** | SCOWL `en_US`, Leipzig Corpora (`CC-BY-4.0`), Unicode CLDR (`Unicode-3.0`) | Upstream license preserved (`MIT`, `CC-BY-4.0`, `Unicode-3.0`) | Attribution and upstream license metadata retained in manifests and `THIRD_PARTY_NOTICES.md`. |
| **Imported Weak-Copyleft / ShareAlike** | MPP / LibreOffice `ne_NP` Hunspell (`LGPL-2.1-only`), Wikipedia / Wiktionary dumps (`CC-BY-SA-4.0`) | Upstream license preserved (`LGPL-2.1-only`, `CC-BY-SA-4.0`) | Shipped strictly as **separable linguistic data packs** with full license text and source recipe; NEVER pasted into `Apache-2.0` code. |
| **Prohibited / Rejected** | Non-commercial (`CC-BY-NC`), proprietary freeware (`Preeti.ttf`), raw scraped Nepali web pages, undocumented datasets | Rejected by `akshar_corpus.py validate` | **Never ingested, never hosted, never redistributed.** Public Nepali web pages are NOT assumed to be freely redistributable. |

---

## 2. Provenance & Verification Tiers

Every dataset and every record carries an explicit `verification_tier` enforced by [`tools/corpus/akshar_corpus.py`](../tools/corpus/akshar_corpus.py):

| Tier | Trust Rank | Meaning | Eligible for Default `merge` / Production Package? |
| :--- | :---: | :--- | :--- |
| **`human-verified`** | 4 (Highest) | Directly authored or audited and signed off by native Nepali linguistic reviewers; PII-scrubbed; NFC-canonical. | **Yes** |
| **`imported`** | 3 | Audited third-party open-source dataset with preserved license, attribution, upstream URL, and SHA-256 verification. | **Yes** (respecting license boundaries) |
| **`generated`** | 2 | Provisional, heuristic, or auto-generated assets (e.g., Phase 1 starter lexicon). | **NO** - blocked unless explicitly forced with `--include-provisional` (permanently flags output as provisional). |
| **`experimental`** | 1 (Lowest) | Unvetted prototypes, research drafts, or extraction candidates. | **NO** - never eligible for production dictionary releases. |

---

## 3. Adjustable Collection Targets vs. Current Honest Status

> **Note:** The numbers in the **Target** column are **adjustable long-term community collection goals**, NOT completed dataset counts.

| Dataset Category | Long-Term Collection Target | Current `human-verified` | Current `imported` | Current `generated` (Provisional) | Tracking Manifest(s) |
| :--- | ---: | ---: | ---: | ---: | :--- |
| **Unique Nepali Words** | `100,000` | `0` | <!--lex:from-hunspell-->49,931<!--/lex--> *(MPP Hunspell vocabulary in the shipped lexicon)* | <!--lex:generated-entries-->115,543<!--/lex--> *(admitted words and own lists in the shipped lexicon)* | `akshar-ne-lexicon-v1`, `akshar-starter-lexicon-v1` |
| **Romanized ↔ Devanagari Pairs** | `200,000` | `0` | `0` | `0` | `community-romanized-v0` *(empty CC0 seed)* |
| **Nepali & Code-Mixed Sentence Pairs** | `50,000` | `0` | `0` | `0` | `community-sentences-v0` *(empty CC0 seed)* |
| **Contextual N-gram Sequences** | `1,000,000` | `0` | `0` | `110` *(starter bigrams)* | `akshar-starter-lexicon-v1` *(bigrams)* |
| **Human-Verified Benchmarks & Reference Sets** | `5,000` | `20` *(Unicode norm `seed_v1`)* | `0` | `0` | `unicode-normalization-seed-v1` |
| **English Code-Switch / Secondary Lexicon** | *(maintained via SCOWL)* | `0` | `58,000` *(provisional freq.)* | `0` | `scowl-en-us-v1` |

---

## 4. Repository Structure

```text
corpus/
├── README.md                             # This overview
├── schemas/                              # JSON Schema Draft 2020-12 definitions (10 schemas)
│   ├── vocabulary.schema.json            # Normalized vocabulary records
│   ├── romanized_pair.schema.json        # Multi-variant Romanized -> Devanagari mappings
│   ├── sentence_pair.schema.json         # Natural Nepali & Nepali-English code-mixed sentences
│   ├── ngram.schema.json                 # Contextual bigrams (n=2) & trigrams (n=3)
│   ├── nepali_morphology.schema.json     # Nepali roots/stems, POS, inflected forms & vibhakti/suffixes
│   ├── contextual_ngrams.schema.json     # Contextual bigrams/trigrams with domain & 1..100 weights
│   ├── correction_pair.schema.json       # Common Nepali spelling mistakes & living variants
│   ├── normalization.schema.json         # Devanagari Unicode normalization reference vectors
│   ├── dataset_manifest.schema.json      # Dataset provenance, license, SHA-256 & tier manifest
│   └── dictionary_package.schema.json    # Exported offline dictionary package & bundle manifest
├── manifests/
│   ├── catalog.json                      # Master honest catalog of all current corpus datasets
│   ├── akshar-ne-lexicon-v1.manifest.json # The shipped Nepali lexicon (written by tools/provenance/sync.py)
│   ├── scowl-en-us-v1.manifest.json      # Imported SCOWL en_US (SCOWL-Permissive / MIT, 58,000 words)
│   ├── akshar-starter-lexicon-v1.manifest.json  # Provisional generated starter lexicon (1,575 words)
│   ├── unicode-normalization-seed-v1.manifest.json # Human-verified CC0 seed_v1 (20 vectors)
│   ├── community-romanized-v0.manifest.json     # Empty-ready CC0 seed (0 records)
│   ├── community-sentences-v0.manifest.json     # Empty-ready CC0 seed (0 records)
│   └── community-corrections-v0.manifest.json   # Empty-ready CC0 seed (0 records)
└── datasets/
    ├── human-verified/
    │   ├── README.md
    │   └── unicode_normalization.jsonl   # 20 curated Devanagari Unicode normalization vectors (seed_v1)
    ├── imported/
    │   └── README.md                     # References app/src/main/assets/ime/dict/ without duplicating TSVs
    ├── generated/
    │   └── README.md                     # Documents provisional generated assets & merge restrictions
    └── experimental/
        └── README.md                     # Sandbox tier rules
```

---

## 5. Validation & Tooling

Validate the entire corpus (schemas, manifests, SHA-256 checksums, NFC compliance, PII screening, and strict tier separation) using Python 3 standard library only:

```bash
python3 tools/corpus/akshar_corpus.py validate --corpus-dir corpus
```

See [`tools/corpus/README.md`](../tools/corpus/README.md) for importing future owner-supplied wordlists (CSV/TSV/JSON/JSONL/TXT), merging tiers, and exporting `akshar-dict-v1` packages compatible with `tools/dict-pipeline/build_dictionaries.py`. See [`docs/CORPUS_GOVERNANCE.md`](../docs/CORPUS_GOVERNANCE.md) for full licensing, privacy, verification, and release governance.
