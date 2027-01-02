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
export AKSHAR_LING_DATA=<data root>              # or pass --data-root
export AKSHAR_KTOOLS=<folder of the Kotlin tools>  # needed by the stages morph and outputs
python3 -B tools/vocab-pipeline/vocab_pipeline.py <stage> --run-id <id>
python3 -B tools/vocab-pipeline/vocab_pipeline.py all --run-id <id> [--from <stage>] [--to <stage>]
```

Both folders are outside the repository and differ per machine, so no path of either is written in
a tracked file. `AKSHAR_LING_DATA` is the data root. `AKSHAR_KTOOLS` holds a JDK
(`jdk-17.0.21.1+2/bin/java`), the Kotlin standard library (`kotlinc/lib/kotlin-stdlib.jar`) and the
engine jar built from `core/nepali-linguistics` (`agents/vocab-pipeline/out/core.jar`); `--jar` and
`--java` replace the last and the first, the standard library is always taken from that folder.
A run writes

- `vocab/consolidated/<id>/`: the delivered files and `MANIFEST.json`;
- `work/vocab-pipeline/runs/<id>/`: the intermediate tables, `stats/<stage>.json` and
  `timing/<stage>.json` (wall time and peak memory of the stage; `all` starts one process per
  stage so that the peak is the stage's own);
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
| `ocr` | `vp_ocr.py` | the tables above | `ocr.tsv` (words only scanned sources show that sit one slip from a far more frequent word), `ocr-confusions.tsv` (the confusion table, derived from the data) |
| `context` | `vp_context.py` | `corpus/*/{train,dev}.txt` | `context.tsv` (cached) |
| `categories` | `vp_categories.py` | the tables above | `categories.tsv` |
| `frequency` | `vp_frequency.py` | `attest.tsv` | `freq.tsv` (weights, and the pooled and register-balanced rate per million, for all sources and for cleared sources) |
| `fit` | `vp_calibrate.py` | labelled words, the tables above | `validity-model.json` (diagnostic score only; no band depends on it), `labels.tsv` |
| `properties` | `vp_properties.py`, `vp_tiers.py` | everything above | `research.tsv.gz` (validity by evidence bands in two readings, see below; the tier is decided by `tools/dict-pipeline/tiers.py`), `curated-docs.tsv` (documents inside curated sources, per word) |
| `outputs` | `vp_outputs.py` | `research.tsv.gz`, the engine | the band files, `production-cleared.tsv.gz` (with the per-register evidence columns), `aliases.tsv`, `ambiguous-queue.tsv` |
| `manifest` | `vp_manifest.py` | the stage statistics | `MANIFEST.json` |

After a run: `evaluate` (the gates against the labelled words, held-out part apart),
`negatives` (the gates against larger sets of known or believed mistakes: forms the engine names
as mistakes, the inputs of the shipped alias table, the labelled words; none of them is used as
a filter; for the labelled wrong words also the route by which each reaches the production list,
for all of them and for the part outside `work/vocab-pipeline/inputs/labelled-negatives-seen.txt`),
`sample` (a fresh stratified sample per band, with bands of their own for the far weaker spelling
of a cluster and for words only scanned text shows; run again after the review file is written to
count it), `overlap` (for every pair of large text sources, the share of one source's rare long
words that the other holds: the measurement behind the origin groups), `coverage` (development
text only, also for the N highest-weighted rows of the production list at fixed sizes),
`report` (the Markdown report under `vocab/reports/`; `--compare <run id>` prints an earlier
run's numbers beside each table).

Adding one source to a finished run:

```
python3 -B tools/vocab-pipeline/vocab_pipeline.py all --run-id <new id> --base <finished id> --add-source <source id>
python3 -B tools/vocab-pipeline/vocab_pipeline.py delta --run-id <new id>
```

The new run keeps the source numbering of the base run, reads only the new source (the other
normalized lists come from the cache), merges it into the base attestation table in one pass,
sends only words the morphology cache does not hold to the engine, and runs the later stages
again. `delta` writes `delta-vs-<finished id>.tsv.gz`: the new words, and the words whose validity
band or basis, spelling level, tier, weights, origin-group count or distribution eligibility
changed. The base run is not touched. If a source of the base run changed since, the command
refuses and a full run is needed. `delta --compare <run id>` reads the new run against a run
recomputed from the same base (below) instead of the base, when the code of the later stages
changed in between.

Computing the later stages again from a finished run (after a change to how properties, tiers or
outputs are computed, when no source and no earlier stage changed):

```
python3 -B tools/vocab-pipeline/vocab_pipeline.py all --run-id <new id> --base <finished id> --from frequency
python3 -B tools/vocab-pipeline/vocab_pipeline.py delta --run-id <new id>
```

The tables of the stages before `--from` are linked from the base run (delivered files and
statistics are copied), and the report marks those stages as taken from it. `delta` then lists
the words with a change other than a weight, and counts where the words of each tier rule of
the base run went.

Options: `--roots` names the list of known roots for the engine (default: the pinned open list
`work/vocab-pipeline/inputs/open-list-50k.fe17ca60.tsv`, which is
`git show fe17ca60:app/src/main/assets/ime/dict/ne_NP/akshar_ne_v1.tsv`; without it the app's
dictionary asset). `--jar` and `--java` name the engine build. `--labels a.tsv,b.tsv` adds review
files to the labelled words of `fit`. `--model` applies a model fitted elsewhere. `--force`
recomputes cached tables.

The engine runs under `akshar-heavy` when that command exists (one JVM at a time on the shared
machine); the large sorts are meant to be started under `akshar-corpus`.

## Curated origins and the two readings of the validity

`sources_policy.json` gives every origin group one status, `curated_groups` or
`uncurated_groups`, with a reason; `uncurated_sources` names sources inside a curated group that
are not edited text. The `registry` stage and the `properties` stage stop with the names of the
groups when a used group is in neither list or in both. A new source therefore needs a line in
the policy file before a run can use it.

Every list has two pairs of validity columns. `validity_band` and `validity_basis` are the
reading of every run up to r3c (groups under `curated_in_the_first_reading` still count as
curated there, and the route `curated-documents` counts the documents of all sources).
`validity_band_strict` and `validity_basis_strict` take the lists as written, source by source,
and count the documents inside curated sources (`curated_docs_strict`). The row sets, weights and
tiers of all lists are those of the first reading; nothing is removed. To build from the strict
reading, keep the rows whose `validity_band_strict` is `high` or `valid` and read `strict_note`
of `production-cleared.tsv.gz`. `MANIFEST.json` describes both under `validity_readings`. The
stages `negatives`, `coverage` and `delta` report every figure for both readings, and the report
sets them side by side in its section 21, with the validated words by route and occurrences
(rarity alone rejects nothing). A group can be listed by the digest of its name
(`sha256:` and 16 hex digits, `vp_registry.group_digest`) where the private-corpus guard does not
let this file hold the name.

The column `spelling_alternative` keeps accepted alternative spellings (`accepted`), open pairs
(`open`) and confirmed mistakes (`mistake`) apart, and marks as `candidate` a spelling that only
the spread of its cluster calls the weaker one and that differs from the most used spelling by
the nasal sign, vowel length, ब/व, a sibilant or a final halanta alone. The column `spelling` is
unchanged. Section 22 of the report counts them and the alias rows that start from them.
`aliases.tsv` carries the same value for its input in a fourth column, `source_class`: only the
rows with `mistake` are corrections, every other row is a fact for recognition and review.

The strict reading has four rules for lists (a list alone is not enough; template-written forms
of a dictionary project are no list entries; labels written by programs do not count on the
route `name-list`; no list validates a spelling the revised spelling step doubts). The column
`strict_steps` holds one letter per reading (`h`, `v`, `-`) in the order of
`vp_properties.STEPS`: `r3d`, `a`, `b`, `c`, `d`, `spelling`, `all`; the last one is
`validity_band_strict`. `template_form_sources` and `bot_label_sources` of the policy file name
the sources rules b and c read. The revised spelling step writes `spelling_strict`,
`spelling_strict_evidence`, `standard_form` and `spelling_revision`; `orthography`,
`recognition`, `suggestion` and `correction` say what a build may do with a word. Rulings on
spelling (who ruled, when) are in `vp_rules.RULINGS`. Two optional inputs give as-spoken forms
with their standard form: `work/vocab-pipeline/inputs/colloquial-pairs.tsv.gz` (as_spoken,
standard, count, speakers, kind; a header row) and `colloquial-as-spoken-counts.tsv.gz` (word,
count); without them no form is called colloquial and the statistics say `NOT_MEASURED`.
`properties`, `coverage` and section 23 of the report give every figure per reading.

## Lists of as-spoken forms

`sources_policy.json`, key `evidence`, value `as-spoken`: a transcript column that spells speech
as it was heard. Such a list adds a word's name to its list of sources and nothing else (no
count, document, text origin, register count or origin group; never a curated source), so no
spelling level, rate, weight or tier rises by it. A word only such lists show is kept as
`unverified` (`rule:as-spoken-source-only`). The first reading of the validity counts the list as
one more origin on the route `curated-and-another` (recognition); the strict reading never does
(suggestion, correction). The method document has the reasons (section 2, "Lists of as-spoken
forms").

## What is never read

`vp_common.guard` refuses any path with a part named `quarantine`, `_excluded`, `excluded`,
`isolated`, `access-pending` or `v3_heldout`, and any file named `test.txt`, `test.txt.gz` or `heldout.bin`. The registry skips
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
| `common-everyday.tsv.gz` | high-confidence words that the tier rule calls COMMON (names and other-language words apart) |
| `rare-literary.tsv.gz` | validated with an acceptable spelling, rare or mostly literary |
| `proper-nouns.tsv.gz` | names, with the kind their source gives |
| `generated-forms.tsv.gz` | forms the engine generates, with stem and rule, attested or not |
| `unverified.tsv.gz` | not enough evidence either way; other-language marks |
| `production-cleared.tsv.gz` | validated, acceptable spelling, eligible; root or form, storage mark, `w_cleared`, four pairs of tier and flags (all sources or cleared sources; doubted spellings kept or held back), spelling level; `distribution` separates the cleared list (`eligible`) from the larger one (`eligible:unresolved-only` too); counts and document counts per register (`detail_*`, in the order of `vp_common.DETAIL_REGISTERS`) and the rates per million (`pm_*`) |
| `rejected-malformed.tsv.gz` | mechanical rejects with reason codes |
| `ambiguous-queue.tsv` | cases worth a review, the most frequent first, at most 20,000 |
| `recognition-added.tsv.gz` | eligible words whose `recognition` is `yes` or `candidate` and that are no row of the production list (accepted alternatives, candidate spellings); no tier, never offered |
| `reading-recognition.tsv.gz` | the broader reading, for recognition: every eligible word whose `recognition` is `yes` or `candidate` (the production rows and the added words in one file), with `orthography` and `standard_form` |
| `reading-suggestion.tsv.gz` | the strict reading, for suggestions: the production rows whose `suggestion` is `yes`, `secondary` or `doubted`, with every column of the production list |
| `reading-corrections.tsv` | the strict reading, for corrections: the alias rows whose preferred form is a target of the strict reading, with `apply` (`auto`, `explicit`, `offer`); only `auto` is applied unasked |
| `aliases.tsv` | `# akshar-aliases-v1`, a comment line with the columns, then `input<TAB>preferred<TAB>kind<TAB>source_class`; only `source_class` `mistake` is a correction |
| `registry.tsv`, `origin-groups.json` | the sources as used, and why sources count as one origin |
| `samples/review-sample.tsv` | the stratified sample; `samples/review.tsv` is the review of it |
| `samples/dropped-sample.tsv` | a stratified sample of the words the first reading validates and the strict reading does not; `samples/dropped-review.tsv` is the review of it (same format), and `sample` turns it into a share of valid words with an interval |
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

The tests build a small data root in a temporary folder, run every stage but the JVM one, run
it twice to compare checksums, and add one source to the finished small run to compare the
result with a full run.
