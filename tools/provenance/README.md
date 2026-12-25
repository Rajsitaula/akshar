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
| `templates/NOTICE.template` | the hand-written part of `NOTICE`; the lexicon section is inserted |
| `history.json` | superseded entry counts and the last release that shipped the quarantined lists |
| `owner_decisions.json` | licence decisions only the owner can take; empty means open |
| `known_mentions.json` | where an old count may stand, with reasons |
