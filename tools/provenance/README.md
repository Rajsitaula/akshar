# Lexicon provenance: one record, one command, one check

Everything this repository says about the Nepali lexicon (how many entries, from which sources, under which
licences, with which checksums) comes from one record. Nothing else is edited by hand.

| | |
| :--- | :--- |
| The record | `lexicon_manifest` in `app/src/main/assets/ime/dict/ne_NP/PROVENANCE.json` |
| Who writes it | only the dictionary build (`tools/dict-pipeline/build_dictionaries.py`, through `lexicon_manifest.py`) |
| Regenerate everything derived | `python3 tools/provenance/sync.py` |
| Prove everything is in step | `python3 tools/provenance/sync.py --check` |
| Unit tests | `python3 -B -m unittest -v tools/provenance/test_sync.py` |

CI runs the check and the tests next to the dictionary verification (`.github/workflows/android.yml`).

## After a lexicon rebuild

1. Build the dictionaries as `tools/dict-pipeline/README.md` describes. The build writes the lexicon files and the
   record together.
2. Run `python3 tools/provenance/sync.py`. It rewrites every derived file and lists what it wrote.
3. Run `python3 tools/provenance/sync.py --check` and the test suites. Commit the lexicon files, the record and the
   derived files together.

The tool moves the old entry count to the list of superseded counts in `history.json` by itself, so that a sentence
somebody wrote by hand with the old number is found by the check.

A person is needed only when the check says so:

- A pack with a share-alike licence would be merged into the lexicon file: the tool stops until the owner's
  decision is recorded in `owner_decisions.json`. The tool never writes a legal conclusion of its own. It states
  the licence of each part and lists the open questions.
- A hand-written sentence states an old count: correct it, or put the value between markers (below).
- A source of a pack has no licence id or no attribution text: add it to the pack manifest
  (`tools/dict-pipeline/sources/packs/<pack>/PACK.json`, checked by `tools/dict-pipeline/pack_manifests.py --check`).

## What the tool owns

- **Whole files** (never edit): `docs/LEXICON_PROVENANCE.md`, `NOTICE` (from `templates/NOTICE.template`),
  `app/src/main/assets/license/notice.txt`, `corpus/manifests/akshar-ne-lexicon-v1.manifest.json`,
  `website/src/lib/lexiconFacts.json`, and the AboutLibraries files
  `app/src/main/config/libraries/akshar-nepali-lexicon-sources.json` and `app/src/main/config/licenses/lexicon-*.json`.
- **Fields of a JSON file**: the lexicon dataset and totals in `corpus/manifests/catalog.json`.
- **Marked blocks** in hand-written files. In Markdown, HTML and Svelte:

  ```text
  <!-- AKSHAR:LEXICON:START id="summary" -->
  (written by the tool)
  <!-- AKSHAR:LEXICON:END id="summary" -->
  ```

  In YAML and plain text the same with `# AKSHAR:LEXICON:START id="fdroid-notes"` and `# AKSHAR:LEXICON:END id="fdroid-notes"`.
  Blocks: `summary`, `summary-short`, `packs-table`, `sources-table`, `licence-status`, `fdroid-notes`.
- **Marked values** inside a sentence: `<!--lex:entries-->123,456<!--/lex-->`. Keys: `entries`, `pairs`,
  `pair-heads`, `aliases`, `akd-bytes`, `akd-size`, `akd-gzip-size`, `from-hunspell`, `from-own-lists`,
  `from-admitted`, `packs`, `configuration`, `licence-parts`, `built`, `generated-entries`, `released-tag`,
  `released-entries`, `english-entries`.

The wiki generator (`scripts/wiki/generate.py`) writes the same marked values, so the committed wiki pages are
refreshed by the sync command without a generator run. The website reads `website/src/lib/lexiconFacts.json`.
The SBOM generator (`tools/sbom/generate_sbom.py`) reads the record directly and lists each pack and each source
with its licence.

## What the check proves

- The lexicon files have the checksums, sizes and row counts the record states; the pack manifests have the
  checksums the record states; the build read no input from outside the tree.
- Every owned file, block and value has exactly the text the record gives.
- No tracked text file states a superseded entry count (Latin or Devanagari digits, Western or Indian grouping)
  outside the places listed in `known_mentions.json`. That file names records of the past (changelogs, release
  notes, benchmark reports) and single lines with the reason each one is allowed. A line rule that matches nothing
  fails, so the list cannot rot.
- Every source of a pack the build read is credited in `NOTICE`.
- No quarantined file is in the tree, and no share-alike pack is in the lexicon file without a recorded decision.
- A generated licence file that no source uses any more is reported.

By default a change to a pipeline module since the lexicon was built is printed as a note, because other work on
the pipeline is in progress and a rebuild takes minutes. `--strict-code` makes it an error; use it before a release.

## Files here

| File | Purpose |
| :--- | :--- |
| `sync.py` | the tool |
| `test_sync.py` | its tests, and the test that the repository is in step |
| `templates/NOTICE.template` | the hand-written part of `NOTICE`; the lexicon section and the voice section are inserted |
| `voice_model.py` | the same idea for the bundled voice model (below) |
| `test_voice_model.py` | its tests, and the test that the repository is in step |
| `translit_model.py` | the same idea for the transliteration model that every edition carries (below) |
| `test_translit_model.py` | its tests, and the test that the repository is in step |
| `language_model.py` | the same idea for the bundled Nepali word language model pack (`open-sa`, CC BY-SA 4.0) |
| `test_language_model.py` | its tests, and the test that the repository is in step |
| `evidence/shrota-tiny-v9/` | upstream's checksum list, the earlier licence notice and the file listings behind the record |
| `history.json` | superseded entry counts and the last release that shipped the quarantined lists |
| `owner_decisions.json` | licence decisions only the owner can take; empty means open |
| `known_mentions.json` | where an old count may stand, with reasons |

## The voice model: a second record, the same rule

The Shrota Tiny v9 model files have a record of their own: `model_record` in the group
`shrota-tiny-v9-model` of `docs/ASSET_PROVENANCE.json` (and `file_record` in `shrota-boundary-rules`). It
states the licence (CC BY 4.0), the credit line, the upstream revisions with their dates, the SHA-256 and
size of every bundled file, whether anything was changed, the datasets upstream names as training data, and
the evidence of the relicensing of 2026-12-23.

| | |
| :--- | :--- |
| Regenerate everything derived | `python3 tools/provenance/voice_model.py`, then `python3 tools/provenance/sync.py` (which writes `NOTICE`) |
| Prove everything is in step | `python3 tools/provenance/voice_model.py --check` |
| Unit tests | `python3 -B -m unittest -v tools/provenance/test_voice_model.py` |

Derived from it: the two in-app Third-party licenses entries and their licence entry, the voice section of
`NOTICE` and of its copy in the APK, the row and the credit block of `THIRD_PARTY_NOTICES.md`, the blocks of
`docs/architecture/VOICE_MODEL_DISTRIBUTION.md` and `docs/LICENSING.md`, the row of `wiki/Licensing.md`. Blocks
are marked `AKSHAR:VOICE-MODEL:START id="..."` and single values `<!--voice:key-->...<!--/voice-->`. The SBOM
generator and `tools/sbom/validate_compliance.py` read the record directly.

The check also proves that the bundled bytes and the evidence files are the recorded ones, that upstream's
checksum list gives the same digests, that `ShrotaModelPack.kt` states the same constants, and that the
superseded licence is named nowhere outside the historical records listed in `HISTORY_FILES` of the tool.

If the model is ever changed (fine-tuned, re-quantised, converted): set `changes` in the record and in each
file entry, update the checksums, and write the change into the credit line. The check fails until the
credit line says what `changes` says.

## The transliteration model: a third record, the same rule

The TransliterationLM `v8_compact` files that every build of every edition carries have a record of their
own: `model_record` in the group `transliteration-lm-v8-compact` of `docs/ASSET_PROVENANCE.json`. It
states the licence (MIT), the copyright line, the credit, the pinned revision of the model repository, the
SHA-256, size and source of the checksum of every bundled file, that nothing was changed, that the training
data is not stated by upstream and not verified, and the upstream files that are deliberately not bundled.

| | |
| :--- | :--- |
| Regenerate everything derived | `python3 tools/provenance/translit_model.py`, then `python3 tools/provenance/sync.py` (which writes `NOTICE`) |
| Prove everything is in step | `python3 tools/provenance/translit_model.py --check` |
| Download the files again and compare | `python3 tools/provenance/translit_model.py --fetch <empty folder>` |
| Unit tests | `python3 -B -m unittest -v tools/provenance/test_translit_model.py` |

Derived from it: the in-app Third-party licenses entry and its licence entry (upstream's MIT text), section 9
of `NOTICE` and of its copy in the APK, the row and the licence text in `THIRD_PARTY_NOTICES.md`, the blocks of
`docs/architecture/NEURAL_TRANSLITERATION_RUNTIME.md` and `docs/LICENSING.md`, the row of `wiki/Licensing.md`.
Blocks are marked `AKSHAR:TRANSLIT-MODEL:START id="..."` and single values
`<!--translit:key-->...<!--/translit-->`. The SBOM generator and `tools/sbom/validate_compliance.py` read the
record directly; the packaging guard (`scripts/ci/packaged_assets.py`) compares every packaged file with it.

The check also proves that the bundled bytes are the recorded ones, that the saved listing of the upstream
revision (`evidence/transliteration-lm/`) states the same digests, that nothing else lies in the model folder,
that no uncleared upstream file (`lex_ne.tsv`, `lex_hi.tsv`, `subword_lm.tsv`, `ctx_vocab.txt`, `ctx.int8.onnx`,
`direct_ne.tsv`, a GGUF copy) is tracked under an asset folder, and that `TransliterationModelPack.kt`, the
file list of `app/build.gradle.kts`, the `.gitattributes` rule and the About screen's credit agree with the
record. It proves as well that the record names all three editions and no build property, that the build adds
the model folder to the main source set once and unconditionally, and that it links ONNX Runtime into every
edition.

A fourth, small record belongs to the same model: the group `transliteration-parity-selftest` with its
`file_record`. It describes the reference answers of the parity self-test that debug builds carry
(`app/src/neuralSelfTest/assets/ime/translit-selftest/parity.v1.json`, written by
`tools/translit-parity/make_selftest_vectors.py`). The same check proves that its bytes are the recorded
ones, that the answers were computed with the recorded encoder and decoder, that the file does not lie in
the model folder, and that the build adds it to the debug source set and nowhere else.
After a change of the model files the answers are written again and the size and SHA-256 of the record
updated; until then the check fails.

`--fetch` is the only part that uses the network. No build and no check calls it: the files are in the
repository.

To change the default profile: fetch the new profile's files from a pinned revision, replace the five files,
rewrite the record (files, checksums, revision, evidence), run the two write commands, and change
`TransliterationModelPack.kt` until the check passes. The uncleared upstream files stay out whatever the profile.

## The Nepali word language model pack: a fifth record, the same rule

The pruned 2.5 MB `open-sa` Nepali word language model pack bundled in every edition has a record of its own:
`model_record` (`akshar-language-model-pack-record-v1`) in the group `akshar-nepali-lm-open-sa` of
`docs/ASSET_PROVENANCE.json`, cross-checked against `app/src/main/assets/ime/lm/ne_NP/open-sa/PACK.json`.

| | |
| :--- | :--- |
| Regenerate everything derived | `python3 tools/provenance/language_model.py`, then `python3 tools/provenance/sync.py` (which writes `NOTICE`) |
| Prove everything is in step | `python3 tools/provenance/language_model.py --check` |
| Unit tests | `python3 -B -m unittest -v tools/provenance/test_language_model.py` |

Derived from it: the in-app Third-party licenses entry (`akshar-nepali-lm-open-sa.json`) and its CC BY-SA 4.0
licence entry (`lm-open-sa-cc-by-sa-4.0.json`), section 11 of `NOTICE` and of its copy in the APK, the row and
sources block in `THIRD_PARTY_NOTICES.md`, section 1.5 of `docs/LICENSING.md`, and the row in
`wiki/Licensing.md`. Blocks are marked `AKSHAR:LANGUAGE-MODEL:START id="..."` and single values
`<!--lm:key-->...<!--/lm-->`. The SBOM generator, `tools/sbom/validate_compliance.py` and the packaging guard
(`scripts/ci/packaged_assets.py`) read the record directly.
