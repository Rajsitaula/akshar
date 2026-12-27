# Roman-Nepali transliteration dataset pipeline

Makes pairs of Romanized Nepali, as people type it on a phone, and the same words in Devanagari.
It checks them, groups near copies, assigns final splits, and exports or imports the result.

    maile aaja office ma meeting attend gare   ->   मैले आज office मा meeting attend गरेँ।

Needs Python 3.11 or newer (standard library only) and Node.js for the diagnostic. There is nothing
to install.

## What it guarantees, and what it does not

- **No program can call a pair human-verified.** The code refuses to set such a status.
- **Rules are not native speakers.** They check spelling, sounds, word order, scripts, punctuation,
  profanity and personal data. They do not know whether a sentence is natural or sensible.
  `SYNTHETIC_HIGH_CONFIDENCE` means "the two sides match by every rule".
- **Akshar's own output is a diagnostic.** It raises the review priority of a pair. It never changes
  the target, the confidence or the status.
- **English meant as English stays in Latin script**, and links, addresses and handles stay as typed.
- **Transliteration is not correction.** A corrected sentence goes to `corrected_grammar_text` only.
- **Paid services are refused** unless you pass `--allow-paid-api`.
- **Fewer good pairs beat many copies.** When nothing new is left under the caps, generation stops
  with `diversity_exhausted`, below the target.

## Quick start

Run from the root of the repository:

```sh
P="python3 -B tools/translit-dataset/pipeline.py"
$P hardware-check
$P generate --phase phase1_10k
$P validate
$P dedup-split
$P export --version pilot-1
$P report
```

Everything goes to `$AKSHAR_DATA/translit-dataset/main` (`--workdir` for another place), outside git.
Results are printed as JSON, progress goes to stderr.

You can stop any command and start it again. Work is saved in chunks, each in one transaction, so an
interrupted run ends up with exactly the same pairs as an uninterrupted one. One process at a time
may write to a work folder.

## Phases

| Phase | Pairs |
| --- | ---: |
| `phase1_10k` | 10,000 |
| `phase2_100k` | 100,000 |
| `phase3_500k` | 500,000 |
| `phase4_1m` | 1,000,000 |
| `phase5_5m` | 5,000,000 |

Phases build on each other in the same work folder, and splits given in one phase stay in the next.
From phase 2 on, `generate` wants `--pilot-approved`: somebody has read the pilot's report and a
sample of its pairs, and agreed to go on.

The sizes are targets, not quotas. The offline generator reaches the pilot. Its supply of sentence
patterns is limited, so expect it to stop early in larger phases. These need agents or a model.

## Providers

| Provider | What it is |
| --- | --- |
| `lexicon_guided` (default) | Offline. Grammar, curated phrases and the app's dictionary. Costs nothing. |
| `ollama` | A local model: `--provider ollama --model <name>`, `--ollama-url` for another machine in the network |
| `openai_compat` | Any endpoint of that kind: `--openai-url http://127.0.0.1:8000/v1 --model <name>` |
| agent shards | Files for coding agents, see below |

A key for `openai_compat` is read from `AKSHAR_LLM_API_KEY`. It is never stored or printed. Any
address that is not this machine is refused without `--allow-paid-api`, which needs approval first.

A second opinion from another model:

```sh
$P validate --validator-provider ollama --validator-model <another model>
```

A model never judges pairs it generated itself.

### Agent shards

```sh
$P export-shards --kind generation --count 2000     # shards/generation/*.prompt.jsonl
# agents write *.completed.jsonl next to them, see INSTRUCTIONS.md there
$P ingest-shards --kind generation
$P validate
$P export-shards --kind validation --select pending # or audit, or all
# a DIFFERENT model writes the verdicts
$P ingest-shards --kind validation
$P validate
```

The first line of a completed file names the model: `{"type":"meta","model":"..."}`. Validating agents
see the two texts only, without scores or Akshar's output. Unreadable lines are logged and skipped.
Reading a file twice does no harm.

## Hardware

Measured on a Raspberry Pi 5 (4 cores, 8 GB) with the offline generator:

| Step | 10,000 pairs |
| --- | --- |
| `generate` | 106 s, plus once about 2.5 minutes to read Aksharantar's 2.2 million Roman words (cached afterwards) |
| `validate` with 3 workers, engine included | 6.4 minutes |
| `dedup-split` | 26 s |
| Memory | 366 MiB in the largest process |
| State on disk | 49 MiB |

At this speed 100,000 pairs would take about 80 minutes of computing. That is a projection: checks for
near copies get slower as the dataset grows, and larger phases have not been run.

`hardware-check` names the class of local model that fits the memory. Its speeds for models are
estimates. On this Pi, models small enough to run are weak at Nepali spelling and would take months
for 100,000 pairs. Use a machine with a GPU, or agent shards.

## Keeping evaluation data out

`exclusions.py` builds a blocklist from:

- Nepalipi and Aksharantar: the Romanized inputs only. Their Devanagari answers are never parsed.
- `$AKSHAR_DATA/eval/translit-independent/{dev,validation,final-heldout}`: both sides
- `benchmarks/datasets` in this repository: both sides
- your own files: `--exclude FILE`, repeatable

A candidate is refused when any of its texts or variants equals a blocked one, ignoring case,
punctuation and spacing, or overlaps with it strongly. It is counted, never stored. The check runs
again at `validate` and `export`, because the list may have grown.

**`final-heldout` is for the Akshar coordinator only.** Everybody else runs with
`--skip-final-heldout`. The run is then marked incomplete, and `export` and `import-db --execute`
refuse it until the coordinator has run `validate --revalidate` with every source, or somebody passes
`--allow-incomplete-exclusions` for a private trial.

## Splits

`dedup-split` works on groups: the same sentence, its variants, and near copies (character 4-grams,
Jaccard 0.70 or more). Groups that use the same sentence pattern go to the same split too. A split is
final; the database refuses to change it. At most `--max-group-size` near copies are kept.

The website assigns splits by itself after an import, by another rule. **Do not train on an export of
this tool and measure on the website's validation split, or the other way round.** `import-db`
therefore keeps the evaluation split at home unless you pass `--include-evaluation`.

## Exports

One file per bucket, in the same buckets as the website: `synthetic_train`, `synthetic_validated`,
`human_verified`, `human_corrected`, `validation`, `evaluation`.

- `synthetic_validated`: training rows that passed every check
- `synthetic_train`: training rows still waiting for a person, mostly because a word is ambiguous
- rows with a concrete doubt or a moderation flag are left out and counted in the manifest

Formats: `jsonl`, `tsv`, `hf_metadata` (`metadata.jsonl` and a dataset card) and `manifest`, which has
the counts, licences, hashes and the state of the blocklist. An export is never overwritten.

Rows judged by people come from a JSONL export of the website: `--reviewed FILE`.

The `evaluation` bucket is synthetic. The final benchmark needs text written by people, and results on
synthetic rows are to be reported apart from it.

## Report

`report` writes `reports/report.json` and `report.md` with the nine pilot measures. Linguistic
accuracy, naturalness and human agreement stay empty until people have reviewed pairs. What rules can
say instead is listed as a proxy.

## Import into the review queue

Without `--execute` this only counts:

```sh
AKSHAR_ADMIN_COOKIE='...' $P import-db --api-url https://<site> --execute
DATABASE_URL='postgresql://...' $P import-db --postgres --execute
```

Prefer the API: it moderates every row again and checks the website's own evaluation keys. The
PostgreSQL way (through `psql`) skips both and is for a database you control. Rows already sent are
not sent again.

## Licence

New pairs are marked `CC0-1.0` (`--license` to change). Vocabulary comes from the app's dictionary,
which has several sources with their own licences. Settle whether that affects a public release first.

## Files

| File | Purpose |
| --- | --- |
| `pipeline.py` | Command line |
| `schema.py` | Records, statuses, categories, normalization |
| `exclusions.py` | Evaluation blocklist |
| `lexicon.py` | Dictionary, suffixes, vocabulary caps |
| `nepali_content.py` | Verb forms, phrases, sentence frames |
| `romanizer.py` | Typing habits, variants, labelled typos |
| `providers.py` | Generators, model clients, agent shards, hardware check |
| `validator.py` | Alignment, spelling, moderation, personal data, scores, duplicates |
| `akshar_diagnostic.mjs` | Runs Akshar's real engine |
| `store.py` | SQLite state, admission, grouping |
| `exporting.py` | Splits, exports, report, import |
| `test_pipeline.py` | `python3 -B -m unittest -v tools/translit-dataset/test_pipeline.py` |
