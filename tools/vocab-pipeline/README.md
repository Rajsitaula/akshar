# Vocabulary validation and consolidation pipeline

Turns every collected word list into one research vocabulary with evidence columns, and cuts
the delivered files from it. The method and its reasons are in
[docs/linguistics/VOCABULARY_CONSOLIDATION.md](../../docs/linguistics/VOCABULARY_CONSOLIDATION.md).
The dictionary build that consumes the result is described in
[docs/linguistics/VOCABULARY_PIPELINE.md](../../docs/linguistics/VOCABULARY_PIPELINE.md).

Python standard library only, plus the morphology engine's command line tool
(`MorphologyAnalyseCli` in `core/nepali-linguistics`). No data file is kept in the repository.

## Running

```
. /home/blackkspydo/data/raj-projects/akshar-data/env.sh
python3 -B tools/vocab-pipeline/vocab_pipeline.py <stage> --run-id <id>
python3 -B tools/vocab-pipeline/vocab_pipeline.py all --run-id <id> [--from <stage>] [--to <stage>]
```

`AKSHAR_LING_DATA` (or `--data-root`) is the data root. A run writes

- `vocab/consolidated/<id>/`: the delivered files and `MANIFEST.json`;
- `work/vocab-pipeline/runs/<id>/`: the intermediate tables and `stats/<stage>.json`;
- `work/vocab-pipeline/cache/`: per-source normalization, engine analyses and corpus context,
  each keyed by the checksum of its input and of the code, so a later run only does new work.

Every stage is its own command and can be run again. All tables are tab-separated and sorted by
the word in code point order; stages read them in step, so no stage holds a table in memory.
The same inputs and code give byte-identical outputs (no time stamps, `gzip -n`).

| Stage | Module | Reads | Writes |
|---|---|---|---|
| `registry` | `vp_registry.py` | `vocab/sources/*/SOURCE.json`, `sources_policy.json` | `registry.tsv`, `origin-groups.json` |
| `normalize` | `vp_normalize.py` | each `types.tsv.gz` | cache: `ok.tsv`, `rejected.tsv`, `changed.tsv` per source |
| `attest` | `vp_attest.py` | the cache | `attest.tsv`, `rejected-malformed.tsv.gz` |
| `morph` | `vp_morph.py` | `attest.tsv`, the engine, `vocab/generated/*/forms.tsv.gz` | `morph.tsv`, `generated-forms.tsv.gz` |
| `variants` | `vp_variants.py` | `attest.tsv`, `morph.tsv` | `variants.tsv` |
| `neighbours` | `vp_neighbours.py` | `attest.tsv`, `morph.tsv` | `neighbours.tsv` |
| `rules` | `vp_rules.py` | `morph.tsv` | `rules.tsv` |
| `context` | `vp_context.py` | `corpus/*/{train,dev}.txt` | `context.tsv` (cached) |
| `categories` | `vp_categories.py` | the tables above | `categories.tsv` |
| `frequency` | `vp_frequency.py` | `attest.tsv` | `freq.tsv` |
| `fit` | `vp_calibrate.py` | labelled words, the tables above | `validity-model.json` (diagnostic score only; no band depends on it), `labels.tsv` |
| `properties` | `vp_properties.py` | everything above | `research.tsv.gz` (validity by evidence bands; `uncurated_groups` of `sources_policy.json` says which origins are not curated) |
| `outputs` | `vp_outputs.py` | `research.tsv.gz`, the engine | the band files, `production-cleared.tsv.gz`, `aliases.tsv`, `ambiguous-queue.tsv` |
| `manifest` | `vp_manifest.py` | the stage statistics | `MANIFEST.json` |

After a run: `evaluate` (the gates against the labelled words, held-out part apart),
`negatives` (the gates against larger sets of known or believed mistakes: forms the engine names
as mistakes, the inputs of the shipped alias table, the labelled words; none of them is used as
a filter),
`sample` (a fresh stratified sample per band; run again after the review file is written to
count it), `coverage` (development text only), `report` (the Markdown report under
`vocab/reports/`).

Options: `--roots` names the list of known roots for the engine (default: the pinned open list
`work/vocab-pipeline/inputs/open-list-50k.fe17ca60.tsv`, which is
`git show fe17ca60:app/src/main/assets/ime/dict/ne_NP/akshar_ne_v1.tsv`; without it the app's
dictionary asset). `--jar` and `--java` name the engine build. `--labels a.tsv,b.tsv` adds review
files to the labelled words of `fit`. `--model` applies a model fitted elsewhere. `--force`
recomputes cached tables.

The engine runs under `akshar-heavy` when that command exists (one JVM at a time on the shared
machine); the large sorts are meant to be started under `akshar-corpus`.

## What is never read

`vp_common.guard` refuses any path with a part named `quarantine`, `_excluded`, `excluded` or
`v3_heldout`, and any file named `test.txt`, `test.txt.gz` or `heldout.bin`. The registry skips
sources of class `quarantined` or `rejected`, sources made from a test split
(`sources_policy.json: held_out`), and machine-generated text. A quarantined compilation is
never a source, a filter or a proof.

## Files of a run

Each data file is `word<TAB>...`, sorted, with a header line.

| File | Contents |
|---|---|
| `research.tsv.gz` | every word that passed the mechanical filter, with all evidence columns |
| `validated.tsv.gz` | validity band `valid` or `high` (the spelling column is beside it) |
| `high-confidence.tsv.gz` | band `high` and a spelling nothing speaks against |
| `common-everyday.tsv.gz` | high-confidence, frequent, several text groups, everyday register |
| `rare-literary.tsv.gz` | validated with an acceptable spelling, rare or mostly literary |
| `proper-nouns.tsv.gz` | names, with the kind their source gives |
| `generated-forms.tsv.gz` | forms the engine generates, with stem and rule, attested or not |
| `unverified.tsv.gz` | not enough evidence either way; other-language marks |
| `production-cleared.tsv.gz` | validated, acceptable spelling, eligible; root or form, storage mark, `w_cleared`, tier, flags |
| `rejected-malformed.tsv.gz` | mechanical rejects with reason codes |
| `ambiguous-queue.tsv` | cases worth a review, the most frequent first, at most 20,000 |
| `aliases.tsv` | `# akshar-aliases-v1`: `input<TAB>preferred<TAB>kind` |
| `registry.tsv`, `origin-groups.json` | the sources as used, and why sources count as one origin |
| `samples/review-sample.tsv` | the stratified sample; `samples/review.tsv` is the review of it |
| `MANIFEST.json` | inputs with checksums, code commit, counts of every stage, parameters, file checksums |

The `sources` and `groups` columns of `research.tsv.gz` hold indexes into `registry.tsv`.

## Labels and reviews

`fit` reads `reports/verify/consensus.tsv` (judge `ai-agreement`: three language-model readers)
and any review file named with `--labels`. A review file is
`word<TAB>label<TAB>judge[<TAB>note]` with label `valid`, `invalid`, `misspelling` or
`undecided` and judge `human`, `rule`, or `ai:<reader>`. Any other judge is refused. No label is
written as verified anywhere; the `label_judge` column of the research table says who judged.

## Tests

```
python3 -B -m unittest tools/vocab-pipeline/test_vocab_pipeline.py
```

The tests build a small data root in a temporary folder, run every stage but the JVM one, and
run it twice to compare checksums.
