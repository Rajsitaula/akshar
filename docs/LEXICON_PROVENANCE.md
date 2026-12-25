# Nepali lexicon: provenance, licences and attribution

<!-- Written by tools/provenance/sync.py from app/src/main/assets/ime/dict/ne_NP/PROVENANCE.json. Do not edit: run the tool. -->

This page is written by `python3 tools/provenance/sync.py` from the record the dictionary build leaves in
`app/src/main/assets/ime/dict/ne_NP/PROVENANCE.json` (`lexicon_manifest`). That record is the one source of truth for every statement about the
Nepali lexicon in this repository. `python3 tools/provenance/sync.py --check` fails when any derived
statement, checksum or count is out of step with it.

## What the lexicon is

The Nepali lexicon in this source tree (akshar_ne_v1, configuration base, built 2026-12-25) holds 165,474 entries, 489 word pairs and 488 aliases. Origin of the entries: 49,931 from the Madan Puraskar Pustakalaya Hunspell dictionary (its roots and the forms its affix rules make, LGPL-2.1-only); 303 from the project's own lists (Apache-2.0); 115,240 words admitted by the project's pipeline on the evidence of the open sources listed for the pack. Weights and word pairs are computed from aggregate counts of the corpora of the same pack; no sentence of any source is shipped. Packs in the file: base (LGPL-2.1-only AND CC-BY-4.0 AND CC-BY-3.0 AND LicenseRef-CC-BY-2.0-FR AND CC0-1.0 AND Apache-2.0). Read for name marks only, adding no entry: names (CC0-1.0 AND CC-BY-4.0 AND MIT). Not read by this build: open-sa (CC-BY-SA-4.0). No share-alike source (CC BY-SA, ODbL) is in the file. Each part keeps its own licence and attribution (LGPL-2.1-only AND CC-BY-4.0 AND CC-BY-3.0 AND LicenseRef-CC-BY-2.0-FR AND CC0-1.0 AND Apache-2.0 AND MIT). Under which single licence the combined file is offered has not been decided by the owner. The Academy-derived word lists (a third-party dump of the Nepali Brihat Shabdakosh, no licence found for the data) are quarantined: they are not in the source tree and no build step reads them. Releases v0.5.0-alpha.1 to v0.8.0-alpha.1 shipped older lexicons that contained them (v0.8.0-alpha.1: 193,423 entries); those releases were not changed.

| Fact | Value |
| :--- | :--- |
| Dictionary version | `akshar_ne_v1` |
| Build configuration | `base` |
| Built (UTC) | 2026-12-25 |
| Entries | 165,474 |
| Word pairs (heads) | 489 (257) |
| Aliases | 488 |
| `akshar_ne_v1.tsv` | 4,981,384 bytes, sha256 `0736cb95a16d3eaefa60b076e78a11cc8219862ea94ed1d4a29a93b4852e8f2d` |
| `akshar_ne_v1.akd` | 4,659,342 bytes (4.44 MiB), sha256 `337ac706ed985a52f7e95a822f5ab09c1dfaa3169ac2a81e0c7ff2853b7af487` |
| Internal-class statistics used | no |

## Entries by origin

| Origin | Entries | Meaning |
| :--- | ---: | :--- |
| `admitted-words` | 115,240 | words admitted by vocabulary_admission.py on the evidence of the pack's sources |
| `akshar-own-lists` | 303 | the project's own lists (living essentials in build_dictionaries.py, the engine's Lexicon*.kt lists) |
| `mpp-hunspell` | 49,931 | roots of the Madan Puraskar Pustakalaya Hunspell dictionary and forms made by its affix rules |

## Packs

A pack is a folder under `tools/dict-pipeline/sources/packs/` built only from sources of one licence group,
with a manifest (`PACK.json`), an attribution file and the licence texts.

| Pack | Role in this build | Entries | Licence of the parts (SPDX) | Class |
| :--- | :--- | ---: | :--- | :--- |
| `base` | entries, weights and word pairs of this lexicon | 165,474 | `LGPL-2.1-only AND CC-BY-4.0 AND CC-BY-3.0 AND LicenseRef-CC-BY-2.0-FR AND CC0-1.0 AND Apache-2.0` | `production` |
| `names` | marks entries as names (tier and word-pair filter); adds no entry | 0 | `CC0-1.0 AND CC-BY-4.0 AND MIT` | `production` |
| `open-sa` | not read by this build | 0 | `CC-BY-SA-4.0` | `pack` |

### Pack `base`

- Title: Akshar Nepali base pack (version 1).
- Role in this build: entries, weights and word pairs of this lexicon.
- Licence of the parts: `LGPL-2.1-only AND CC-BY-4.0 AND CC-BY-3.0 AND LicenseRef-CC-BY-2.0-FR AND CC0-1.0 AND Apache-2.0`. Vocabulary: Madan Puraskar Pustakalaya Hunspell dictionary (LGPL-2.1-only) and the project's own lists (Apache-2.0). Weights and pairs: aggregate counts from corpora under attribution licences and CC0. No share-alike source.
- Manifest: `tools/dict-pipeline/sources/packs/base/PACK.json` (sha256 `c3fe79d1002c9b5b92dabec6e6f9542282626c4677257f55b720e9aea84ed791`).
- Attribution file: `tools/dict-pipeline/sources/packs/base/ATTRIBUTION.md`.
- Licence texts: `tools/dict-pipeline/sources/packs/base/LICENSES/CC-BY-4.0.txt`, `tools/dict-pipeline/sources/packs/base/LICENSES/CC-BY-3.0.txt`, `tools/dict-pipeline/sources/packs/base/LICENSES/CC-BY-2.0-FR.txt`, `tools/dict-pipeline/sources/packs/base/LICENSES/CC0-1.0.txt`.
- The LGPL-2.1 text is fetched with the Hunspell files (tools/dict-pipeline/sources.json) and shipped as app/src/main/assets/ime/dict/ne_NP/LICENSE_LGPL-2.1.txt.

### Pack `names`

- Title: Akshar Nepali names pack (version 1).
- Role in this build: marks entries as names (tier and word-pair filter); adds no entry.
- Licence of the parts: `CC0-1.0 AND CC-BY-4.0 AND MIT`. Single name words from public-domain, attribution and MIT sources. No share-alike source.
- Manifest: `tools/dict-pipeline/sources/packs/names/PACK.json` (sha256 `6af9a26c193843ea90416538aa844dd25f878437fca6306d0a529f72559ab7be`).
- Attribution file: `tools/dict-pipeline/sources/packs/names/ATTRIBUTION.md`.
- Licence texts: `tools/dict-pipeline/sources/packs/names/LICENSES/CC0-1.0.txt`, `tools/dict-pipeline/sources/packs/names/LICENSES/CC-BY-4.0.txt`, `tools/dict-pipeline/sources/packs/names/LICENSES/MIT.txt`.

### Pack `open-sa`

- Title: Akshar Nepali open share-alike pack (version 1).
- Role in this build: not read by this build.
- Licence of the parts: `CC-BY-SA-4.0`. Every table of this pack is computed only from CC BY-SA 4.0 text and is itself offered under CC BY-SA 4.0. Nothing of it is fused into the base lexicon.
- Manifest: `tools/dict-pipeline/sources/packs/open-sa/PACK.json` (sha256 `97de54b00cb4572856ca9e0da9a9fa55a4b15604aaf8bb3fef3bef4499b2a865`).
- Attribution file: `tools/dict-pipeline/sources/packs/open-sa/ATTRIBUTION.md`.
- Licence texts: `tools/dict-pipeline/sources/packs/open-sa/LICENSES/CC-BY-SA-4.0.txt`.

## Sources of the packs this build read

Licence ids are SPDX ids taken from the pack manifests. For the sources that only show admitted words the
pack manifests hold the licence as the source states it, and that wording is repeated here unchanged.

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

## Licence of the combined file

- Licence ids of the parts: `LGPL-2.1-only AND CC-BY-4.0 AND CC-BY-3.0 AND LicenseRef-CC-BY-2.0-FR AND CC0-1.0 AND Apache-2.0 AND MIT`. The licence ids of every source group named by the packs this build read, joined by AND: each part keeps its own licence and attribution. It is a list of the parts, not a licence chosen for the whole.
- No share-alike source (CC BY-SA, ODbL) is in the file.
- Each part keeps its own licence and attribution (LGPL-2.1-only AND CC-BY-4.0 AND CC-BY-3.0 AND LicenseRef-CC-BY-2.0-FR AND CC0-1.0 AND Apache-2.0 AND MIT). Under which single licence the combined file is offered has not been decided by the owner.
- Open decisions for the owner:
  1. One file (akshar_ne_v1.tsv, compiled to akshar_ne_v1.akd) holds entries and statistics that come from sources under several licences (LGPL-2.1-only, CC-BY-4.0, CC-BY-3.0, LicenseRef-CC-BY-2.0-FR, CC0-1.0, Apache-2.0, MIT). The pack manifests state the licence of each source; none of them states under which single licence the combined file is offered. The file's header and the older notices call it LGPL-2.1 data. Decision needed: the licence statement for the combined file.
  2. The admitted words and the weights are stored in the same file as the LGPL-2.1-only vocabulary. Whether the project offers its own part (the admitted-word list, the weights, the project's own lists) under that licence, under Apache-2.0, or under another licence is not stated in any pack manifest. Decision needed.

## Quarantined material

The Academy-derived word lists (a third-party dump of the Nepali Brihat Shabdakosh, no licence found for the data) are quarantined: they are not in the source tree and no build step reads them. Releases v0.5.0-alpha.1 to v0.8.0-alpha.1 shipped older lexicons that contained them (v0.8.0-alpha.1: 193,423 entries); those releases were not changed.

Quarantined file names (none may be in the tree): `extended_headwords.txt.gz`, `extended_definition_words.txt.gz`, `extended_compounds.txt.gz`, `extended_mwe.txt.gz`.

## Fingerprints of the build

- Code digest: `203963222dd5099bf05398fcf4742802c883bd9bf93fba0c9e883f8e7a40996b` over 12 pipeline modules.
- Input digest: `43deeefa2f56b88c5f47b44286001714396121eabf2633b91f18f66d6cc22910` (Hunspell files, pack manifests, pack registry, the
  project's own lists).

| Pipeline module | sha256 |
| :--- | :--- |
| `tools/dict-pipeline/akd_compiler.py` | `59cdebbb4fcef02a780217b07c65cf804d645b49037295687920442b22e3cb5f` |
| `tools/dict-pipeline/build_dictionaries.py` | `7a43c7c2b8a4d0fe8c12e406ce0c01a5400cec4c168d707c95bf3cc231474b3a` |
| `tools/dict-pipeline/corpus_counts.py` | `24e722e5709e01ae7ec4aa968faac3a6b01e8aef4f9925c9877569531a4b88b8` |
| `tools/dict-pipeline/engine_forms.py` | `3e022ae4709165da36926bdb4345a6406fe2c75ed6250a74d486a06dd5031614` |
| `tools/dict-pipeline/lexicon_manifest.py` | `e46e97db5dae0e5988e746896a1fcbcc165d71e2186e9cae27a38fb0ef0e7f73` |
| `tools/dict-pipeline/morphology.py` | `c0eec8f76b3d3121f6e7e8317b27498ec26327da5fe64fcd564cb68cf0cd85f1` |
| `tools/dict-pipeline/nepali_lexicon.py` | `778d68e8874cfed96da46b444d741a9dd76f1bedf494e030e8ef2b4314c9fec5` |
| `tools/dict-pipeline/number_context.py` | `37c7ad4c0f4fd435e63b9179221fcd2eaa733a6f6b8ab3307637244bc64e763d` |
| `tools/dict-pipeline/orthography_repairs.py` | `b574fe78d4b60122222a0b42481166bf7d9acf8dc3fa5fd1403dbaad80ed02ca` |
| `tools/dict-pipeline/prepare_name_lists.py` | `db080d53a5e910c05dea55bf0c00cba07f7058086de8391e57b9564f568197d8` |
| `tools/dict-pipeline/tiers.py` | `05e44a73dd585e8ba4a6fe4011b6e52d2207d601b3a578acc74fbcadcb409f18` |
| `tools/dict-pipeline/weighting.py` | `85b270f73b75d0479a210cd6fa08a2e9dc01d1a13630b19520d5e55efec39884` |

## After the lexicon is rebuilt

```bash
python3 tools/dict-pipeline/pack_manifests.py     # only when a pack folder changed
python3 tools/dict-pipeline/build_dictionaries.py # builds the lexicon, writes the record, runs the sync
python3 tools/provenance/sync.py --check          # proves every statement is in step
```

`build_dictionaries.py` runs `tools/provenance/sync.py` itself when it writes the app's dictionary folder.
Files the sync writes or fills:

- `docs/LEXICON_PROVENANCE.md`: this page (whole file)
- `NOTICE`: the lexicon section, from `tools/provenance/templates/NOTICE.template` (whole file)
- `app/src/main/assets/license/notice.txt`: copy of `NOTICE` inside the APK (whole file)
- `corpus/manifests/akshar-ne-lexicon-v1.manifest.json`: corpus manifest of the lexicon (whole file)
- `corpus/manifests/catalog.json`: the lexicon's catalog entry, the word counts and the notice (fields)
- `website/src/lib/lexiconFacts.json`: facts the website pages read (whole file)
- `app/src/main/config/libraries/akshar-nepali-lexicon-sources.json`: in-app Third-party licenses entry for the lexicon's sources (whole file)
- `tools/provenance/history.json`: current entry count and the superseded ones (fields)
- `any tracked text file`: blocks between `AKSHAR:LEXICON:START` and `END`, and `<!--lex:key-->` values
