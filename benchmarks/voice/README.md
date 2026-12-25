# Voice typing benchmark

Everything about measuring Akshar's Nepali voice typing. The aim is a measurement that can be
trusted, not a high score. All tools are pure Python 3 (3.9 or newer, standard library only).

## How the pieces fit

| Path | What it is |
| --- | --- |
| [`../shrota/`](../shrota/) | Kotlin harness that runs the shipped pipeline and writes hypothesis files |
| [`DATASET_RESEARCH.md`](DATASET_RESEARCH.md), [`datasets.json`](datasets.json) | Dataset survey and registry (approved or quarantined) |
| [`manifests/`](manifests/), [`recording/`](recording/) | Prompts for people to read, and the recording protocol |
| [`tools/check_manifest.py`](tools/check_manifest.py) | Manifest validation |
| `tools/voice_normalize.py` | Every rule that can change a score |
| `tools/voice_metrics.py` | Alignment and metric definitions |
| `tools/voice_score.py`, `tools/voice_report.py` | Scorer, JSON and Markdown reports, comparison table |
| `tools/voice_regression.py` | Regression check and metric history |
| `tools/voice_stage_edits.py` | Every edit one stage made to the stage before it, judged one at a time |
| `tools/voice_gap_analysis.py` | Diagnostics that explain a WER: distribution, labelled discounts, text buckets |
| `tools/voice_manifest_join.py` | Fills references and metadata from a recording manifest |
| `smoke/` | Hand-written fixtures for CI. They are not measurements |
| `baselines/` | Pinned values for regression detection (`smoke`, `fleurs-dev`, `fleurs-test`) |
| `history/` | Append-only metric history |
| `results/` | Scorer output of the last deliberate FLEURS run: Markdown and summary JSON. Measurements of a desktop JVM, not of a phone |
| [`../reports/voice-benchmark-comparative.md`](../reports/voice-benchmark-comparative.md) | The comparative report: what was measured, what was not, and why FLEURS and a phone disagree |

Audio and datasets stay outside the repository and are never committed.

The scorer reads hypothesis files with schema `akshar.voice.hyp/1`: one JSON object per line with
`dataset`, `split`, `id`, `ref_raw`, optional `ref_norm`, `speaker`, `category`, `audio_sec`,
`timing`, `meta`, and `stages` (any of `upstream`, `raw`, `boundary`, `decoder`, `live`,
`grammar`, `punct`). A stage that was not run is left out. An empty string means the pipeline
produced nothing.
`meta.sentence_id` names the sentence when `id` is per recording.
Two optional `meta` fields add views: `variants`, a list of groups of equally valid written forms
such as `[["ठूलो","ठुलो"],["एक जना","एकजना"]]`, and `ref_spoken`, the reference as read aloud.

## Stages

A stage name is a position in the pipeline. The scorer keeps this order, and the contribution of a
stage is always measured against the stage before it.

| Stage | Pipeline that produced the text |
| --- | --- |
| `upstream` | The original upstream JavaScript implementation with its defaults (greedy CTC plus its boundary rules), whole clip |
| `raw` | Akshar's Kotlin feature extraction and model run, greedy CTC, whole clip, nothing else |
| `boundary` | `raw` plus Akshar's word-boundary rules |
| `decoder` | The lexicon decoder plus the boundary rules, whole clip. This replaces greedy CTC, so `boundary` to `decoder` is the effect of the decoder |
| `live` | What the recogniser emits before the text stage: the shipped `ShrotaRecognizer` on 50 ms chunks (speech detection, segmentation, lexicon decoder, boundary rules), its segments joined by single spaces |
| `grammar` | `live` after the keyboard's text stage, word level only: the committed text with the marks the composer added taken out |
| `punct` | The text exactly as the keyboard commits it: every segment through `VoiceDictationWriter` and `VoiceCommitComposer` as on the phone, with pause marks and the closing mark |

`live` is never the final text. The final text is `punct`. On a phone the last step also sees the
text already in the field and the user's own dictionary; the harness uses an empty field and the
bundled lexicon (see [`../shrota/README.md`](../shrota/README.md)).

## Which view is the headline

| Dataset | Headline view | Also shown |
| --- | --- | --- |
| FLEURS and any set without accepted variants | `normalized` | `strict` |
| Recording manifest (`akshar-realworld`) | `normalized+variants` | `normalized`, `strict`, `normalized+spoken`, `normalized+variants+spoken` |

`strict` is always shown. The report names the headline view in `headline_view`: it is
`normalized+variants` only when every utterance belongs to an `akshar-realworld` dataset and at
least one carries variants. The two spoken views are never a headline.
`normalized+variants+spoken` is the fairest view for number and code-switch prompts, but it is
not the headline: read it beside `normalized+variants`.

## Recording manifest runs

A producer writes only `id` (the prompt id) and `stages`, plus `speaker`, `audio_sec` and
`timing` when it has them. The join adds the schema, dataset, split, category, `ref_raw` and
`meta` (`proper_nouns`, `latin_tokens`, `tags`, `variants`, `ref_spoken`) from the manifest.

```bash
python3 -B benchmarks/voice/tools/voice_manifest_join.py HYP.jsonl \
  --manifest benchmarks/voice/manifests/akshar-realworld-v0.1.0.jsonl --out JOINED.jsonl
python3 -B benchmarks/voice/tools/voice_score.py score JOINED.jsonl --json-out report.json \
  --markdown-out report.md
```

The join stops on an unknown id, or when a `ref_raw` already in the file differs from the
manifest text. The manifest overrides any `variants` or `ref_spoken` in the input.

## Android developer utility

Debug builds of the Offline Complete and Full Editions contain **Akshar Voice Bench**, a screen
that runs the keyboard's own voice pipeline on a prompt of the recording manifest and exports
`akshar.voice.hyp/1` files with the stages `raw` and `live`, a run-info file and a CSV. Score
its `hyp-live.jsonl` with the two commands above. Its on-screen error rates are a convenience;
the report from `voice_score.py` is the number of record. Its `raw` stage is the text before
the grammar stage, not the greedy CTC `raw` of the desktop harness. See
[`docs/development/VOICE_BENCH_UTILITY.md`](../../docs/development/VOICE_BENCH_UTILITY.md).

## Commands

Run from the repository root.

```bash
# Unit tests
python3 -B -m unittest discover -v -s benchmarks/voice/tools -p 'test_*.py'

# Score hypothesis files. --run-info may be repeated. --lexicon enables the spelling proxies.
python3 -B benchmarks/voice/tools/voice_score.py score HYP.jsonl \
  --run-info RUN.json \
  --lexicon app/src/main/assets/ime/dict/ne_NP/akshar_ne_v1.tsv \
  --json-out report.json --markdown-out report.md

# The same, plus a summary JSON: the report without its example lists. Every number is kept and
# the regression check reads it like the full report. Use it when the full JSON is too big to commit.
python3 -B benchmarks/voice/tools/voice_score.py score HYP.jsonl --run-info RUN.json \
  --lexicon WORDS --summary-json-out summary.json --markdown-out report.md

# Comparison table across datasets. A missing report prints NO_DATA (n=0).
python3 -B benchmarks/voice/tools/voice_score.py compare \
  --fleurs fleurs.json --real-world realworld.json --android android.json

# Regression check, and pinning a new baseline
python3 -B benchmarks/voice/tools/voice_regression.py check report.json --baseline BASE.json
python3 -B benchmarks/voice/tools/voice_regression.py pin report.json \
  --name "FLEURS test" --source "commit, command and machine" --out BASE.json

# Record a deliberate benchmark run in the history
python3 -B benchmarks/voice/tools/voice_regression.py check report.json --baseline BASE.json \
  --append-history benchmarks/voice/history/fleurs.jsonl --commit "$(git rev-parse HEAD)"

# The CI smoke check
python3 -B benchmarks/voice/tools/voice_score.py score benchmarks/voice/smoke/fixtures.hyp.jsonl \
  --run-info benchmarks/voice/smoke/run_info.json \
  --lexicon benchmarks/voice/smoke/lexicon.txt --json-out /tmp/voice-smoke.json \
  --markdown-out /tmp/voice-smoke.md
python3 -B benchmarks/voice/tools/voice_regression.py check /tmp/voice-smoke.json \
  --baseline benchmarks/voice/baselines/smoke.json
```

The word list for `--lexicon` is one word per line, or a TSV with the word in the first column.
Lines starting with `#` are skipped, so the shipped `akshar_ne_v1.tsv` works as it is. The list
used is recorded in the report by SHA-256. A larger list gives different spelling numbers, so
compare only runs with the same list.

`RUN.json` keys that are read: `machine`, `model_sha256`, `dataset_version`, `manifest_version`,
`cold_load_ms`, `peak_rss_mb`, `cpu_seconds`, `cpu_percent`, `mic_startup_ms`,
`real_time_factor`. The whole object is copied into the report.

## Normalisation

Two headline profiles are always reported side by side.

- `strict`: Unicode NFC, collapse white space, trim. Punctuation, ZWJ, ZWNJ, digit script, Latin
  case and spelling variants all count.
- `normalized`: the rules below up to `lowercase_latin`, plus white space.

`lenient_orthography` adds the `fold_` rules. It is for diagnosis and is never the headline.

| Rule | strict | normalized | lenient | What it does and why |
| --- | --- | --- | --- | --- |
| `nfc` | yes | yes | yes | Canonically equivalent text is the same text. This also gives one form for U+0958 to U+095F |
| `remove_zero_width` | | yes | yes | ZWJ, ZWNJ, ZWSP, word joiner, BOM, soft hyphen. They shape glyphs, not sound. `गर्‍यो` and `गर्यो` become equal |
| `nukta_form` | | yes | yes | U+0929, U+0931, U+0934 written as base plus nukta. Nukta is never dropped |
| `unify_digits` | | yes | yes | Devanagari to ASCII digits. Digit script is a keyboard setting |
| `digit_grouping` | | yes | yes | `1,00,000` becomes `100000`. Decimal points and clock colons are kept, so `3.5` is not `35` |
| `hyphen_as_space` | | yes | yes | Hyphens and dashes split words. A compound written joined then counts as a boundary error, reported separately |
| `remove_punctuation` | | yes | yes | See below |
| `lowercase_latin` | | yes | yes | Capitals are not spoken |
| `fold_vowel_length` | | | yes | ई/इ, ऊ/उ, ी/ि, ू/ु. Real spelling errors, folded only to measure their share |
| `fold_sibilants` | | | yes | श, ष, स |
| `fold_ba_va` | | | yes | ब, व |
| `fold_nasals` | | | yes | ँ and ं, and homorganic nasal plus virama (सङ्घ, संघ) |
| `collapse_whitespace` | yes | yes | yes | Spacing amount carries no meaning |

`remove_punctuation` in detail: apostrophes between letters are deleted; a closing bracket or
quote between a letter or digit and a Devanagari suffix is deleted, so `(FTIR)मार्फत` is one
word; `.` and `:` between digits are kept; `% ‰ & @ #` are kept because they are read aloud;
every other punctuation character (including `।`, `॥` and `|`) becomes a space, so that `हो,तर`
stays two words. Symbols such as `$` and `~` are kept.

Not done on purpose: chandrabindu and anusvara are not unified, hrasva and dirgha are not
unified, visarga is not dropped, and number words are not converted to digits. These are real
differences in written Nepali.

The scorer version (1.3.1; the three views above came after 1.0.0, 1.3.0 put the stages in
pipeline order and added `decoder`, and 1.3.1 groups recordings by `meta.sentence_id` for the
confidence intervals) and the normalisation version (1.0.0, rules unchanged) are separate. Changing any rule requires a new `NORMALIZATION_VERSION` and a new pinned fingerprint in
`tools/test_voice_normalize.py`, and every baseline must be pinned again in a reviewed commit
that says why. The regression check refuses to compare reports from different rules.

### Numbers

Digits and number words are not equated (`७` and `सात` differ). The report counts references that
contain a digit and shows a second WER without them, labelled as such. Number words written out in
both reference and hypothesis are unaffected.

### Audit against the FLEURS normalised column

Measured on the FLEURS `ne_np` TSV files (reference text only, no model involved):

- Our `normalized` form of the raw transcription equals our `normalized` form of the dataset's
  normalised column for all 305 dev and 726 test rows.
- The dataset's column, as shipped, is not free of punctuation. It keeps 55 of 328 `।` in dev and
  139 of 851 in test, along with some hyphens, commas, quotes and ZWJ. A hypothesis with every word
  right and no punctuation would score 2.86% WER on dev and 2.06% on test against that column.
  Any WER computed directly against it is inflated by about that much.
- The reference text keeps parenthesised English after the Nepali term, which speakers may or may
  not read. This is a property of the dataset that no rule should hide.

### `normalized+variants`

`normalized` text, with one change to the alignment: a span of reference words may match, at no
cost, another form from a variant group attached to that same utterance. The form may have a
different number of words (`एक जना` and `एकजना`).

- The match applies only to the words aligned at that place. There is no global replacement, and
  one utterance's variants never apply to another. An utterance without variants scores as in
  `normalized`. So do `MANIFEST.json` dataset-level rules: they count only where a prompt lists
  them.
- Among equal costs the order is match or substitution, variant, deletion, insertion.
- WER and CER keep the denominators of the reference as written. CER is measured against the
  reference with the matched spans written the way the hypothesis wrote them, and is never
  higher than the `normalized` CER.
- The report lists every accepted pair with its number of matches and the word errors it removed,
  and the total errors removed. Nothing is truncated.
- Variants are part of the reference set SHA-256, so adding one breaks a pinned baseline.

Proper nouns, code switching, boundaries, spelling, capture, punctuation and stage contribution
are computed as before, without variants.

Manifest notes can list a variant of a word that occurs only in the read-aloud form (mostly
number words and रुपैयाँ). These count only in `normalized+variants+spoken`, and the join tool
reports how many there are.

### `normalized+spoken`

For each utterance with `ref_spoken`, the hypothesis is scored against both `ref_raw` and
`ref_spoken` under `normalized`, and the one with fewer word errors is used for WER, CER and
exact match. A tie uses the written text. The report counts which reference won. Because a
spoken reference usually has more words, the denominator changes; it is shown as
`reference_units`. Utterances without `ref_spoken` use the text. Variants are not applied, and
no number words are parsed. A recogniser that writes `साढे सात` for `7:30`, or `वाइफाइको` for
`WiFi को`, heard correctly but did not format; compare this view with `normalized` to see how
much of the error is formatting. Code-switching recall is unchanged and still counts Devanagari
words found instead of Latin ones.

Each view is computed on its own.

### `normalized+variants+spoken`

For each utterance, the hypothesis is scored against the written reference and against
`ref_spoken`, both with the utterance's own variant groups accepted (so `दश` matches a spoken
`दस`). The one with fewer word errors is used; a tie uses the written text. The report counts
which reference won, and lists the accepted pairs and errors removed for the references that were
used. A variant applies only where it is aligned, as in `normalized+variants`. It is computed
when the set has variants or spoken references.

## Metric definitions

`S`, `I`, `D` are substitutions, insertions and deletions. `N` is the number of reference units.

**Alignment.** Levenshtein with unit costs. The table is filled from the start and traced from the
end; among equal costs the preference is match or substitution, then deletion, then insertion.
The distance, and so WER, equals `benchmarks/tools/metrics.py` on the same text (tested). The split
into S, I and D depends on the tie-break.

| Metric | Definition |
| --- | --- |
| WER | (S + I + D) / N over all words of all utterances (corpus level). `mean_utterance_wer` is the plain mean of each utterance's WER and is labelled separately. Can exceed 100% |
| CER | The same over code points, with all spaces removed from both sides, so that word boundaries do not count twice. Matras and virama are separate code points |
| Sentence exact match | Utterances whose word lists are identical / utterances |
| Confidence interval | 95% percentile bootstrap, 2000 resamples, fixed seed. Recordings of one prompt are resampled together: utterances with the same `id`, or with the same `meta.sentence_id` when ids are per recording (the harness writes it for FLEURS, where most sentences have two or three recordings). The report shows the count as `distinct_prompts` |
| Dataset reference view | Strict WER against `ref_norm` instead of `ref_raw` |

**Word boundaries** (normalised profile). A second alignment lets 2 to 4 reference words match one
identical hypothesis word (a join), or one reference word match several (a split), at no cost.

- `wer_if_boundaries_free`: errors of that alignment / N. The difference from WER is the share due
  to boundaries alone.
- Preserved boundaries: places between two neighbouring correct segments (match, join or split).
  Missed: k - 1 for a join of k words. Spurious: k - 1 for a split into k.
- Word-boundary accuracy: preserved / (preserved + missed + spurious). A boundary next to a
  misrecognised word is not judged, and a join that also has a spelling error counts as an ordinary
  error, not a boundary error.
- `utterances_differing_only_in_spaces`: texts equal once all spaces are removed, but not equal.

**Unicode.** Words are aligned on a key that ignores NFC, zero-width characters and the order of
dependent signs (virama excluded). Unicode accuracy is the share of matched words that are also
identical code point by code point. Differences are labelled NFC only, zero width only or mark
order. Punctuation is removed first.

**Spelling proxies** (normalised profile). These are not a spelling or grammar score.

- Non-word rate: Devanagari hypothesis words absent from the word list / Devanagari hypothesis
  words.
- Each substitution is a non-word error (reference in the list, hypothesis not), a real-word error
  (both in the list), reference not in the list (a vocabulary limit), or not checkable.
- Near-miss category, first match wins: zero width only; hrasva/dirgha only; nasal sign only
  (ँ, ं, homorganic nasal); halant or conjunct only; vowel sign only (`matra_only`); case marker
  or particle only (`suffix_marker_only`); other.

**Punctuation**, scored apart from words, for stages `punct` and `live` only (`live` has no
marks, so its recall is the floor). Words are aligned in
the normalised profile and the marks that follow each aligned word are compared, for `।`, `,`,
`?`, `!` separately (`॥` and `|` count as `।`). Precision = TP / (TP + FP), recall =
TP / (TP + FN), F1 = 2 TP / (2 TP + FP + FN). Marks on unaligned words count against the score.
Only utterances whose reference has punctuation are scored; marks added to the others are counted
separately. Doubled punctuation is a run of two or more marks.

**Capture.** The first (last) reference word is captured if the boundary-free alignment matches it
exactly, joined or split. Otherwise it is substituted or deleted. A high deletion count points at
clipped audio at the start or end. Failures are listed in the report.

**Repeated-word hallucination.** Adjacent repeated words or repeated word pairs in the hypothesis
beyond those in the reference, per 100 utterances and per 1,000 hypothesis words. Real
reduplication (`बिस्तारै बिस्तारै`) in the reference is not counted.

**Proper nouns.** Recall of `meta.proper_nouns` as a contiguous phrase in the hypothesis; the last
word may carry a different case marker. **Code switching.** Recall of `meta.latin_tokens`, ignoring
case. It also counts when a Devanagari word stands at that position (not verified to be the same
word). Both are `NOT_MEASURED` without metadata.

**Stage contribution.** For each pair of consecutive stages, and from the first stage to the last,
on utterances that have both: utterances improved, worsened and unchanged; reference words fixed
and broken; change in WER with a paired bootstrap interval; and the most frequent harmful edits
(a word that was right and became wrong) and fixes. `decoder` to `live` changes how the audio is
cut and fed, not the text rules. `grammar` to `punct` only adds marks, so it is zero in the
normalised profile by construction and shows in `strict` only.

**Breakdowns** by category, speaker (with spread), reference length, dataset and split.

**Timing.** p50 and p95 of `features_ms + decode_ms + post_ms` per utterance, and of
`live_total_ms`. Real-time factor is total compute time / total audio time. These are compute
times on the machine named in the run info, not the delay a person feels. A Raspberry Pi or CI
number is never an Android number. Microphone startup latency exists only for device runs.
Anything absent is `NOT_MEASURED`.

## Diagnostics beside the score

Two tools explain a score. Neither changes one, and neither drops an utterance.

```bash
# Every place where the text stage changed the recogniser's text, one edit at a time.
# OFF.jsonl is the same run with one rule family switched off (see ../shrota/README.md).
python3 -B benchmarks/voice/tools/voice_stage_edits.py HYP.jsonl --from live --to grammar \
  --without joining=OFF-joining.jsonl --without correction=OFF-correction.jsonl \
  --json-out edits.json --tsv-out edits.tsv

# What the keyboard's lexicon knows about the words involved, then the gap analysis.
python3 -B benchmarks/voice/tools/voice_gap_analysis.py words HYP.jsonl \
  --manifest benchmarks/voice/manifests/akshar-realworld-v0.1.0.jsonl --out words.txt
benchmarks/shrota/run.sh --word-info words.txt --word-info-out word-info.tsv
python3 -B benchmarks/voice/tools/voice_gap_analysis.py analyse HYP.jsonl --stage punct \
  --word-info word-info.tsv --manifest benchmarks/voice/manifests/akshar-realworld-v0.1.0.jsonl \
  --json-out gap.json
```

`voice_stage_edits.py` applies each edit alone to the earlier stage and scores the utterance
again. The verdict is `fixed`, `broke` or `neutral` under four lenses: `strict`, `normalized`,
`normalized_keep_joiners` (so that an eyelash-ra repair can be seen) and `lenient_orthography`
(so that a repair hidden by the reference's own spelling can be seen). The verdict trusts the
reference. Whether a `broke` edit is a real mistake or a second valid spelling needs a reader;
the TSV has an empty `judgement` column for that.

`voice_gap_analysis.py` reports the spread of WER over utterances, "words right" next to WER,
WER by properties of the reference text, and labelled discounts: what WER would be if one class
of difference (boundaries only, number form, Latin words, spelling folds, words the keyboard does
not know) were not counted. A discount is an upper bound for its class and is never a headline.

## Safeguards

- No option drops utterances. The only exclusion is an empty reference, and it is counted.
- Empty hypotheses count as all deletions. Malformed lines stop the run.
- Reports carry input SHA-256, the rule list, its version and a behaviour fingerprint.
- A baseline pins the fingerprint, the SHA-256 of all ids, references and metadata, the utterance
  count per stage and the word list. Dropping hard utterances or editing references makes the check
  fail with exit code 2.
- Strict and normalised scores are always printed together.

## What is automatic and what needs people

Automatic: everything above. Needs people:

- Recording the manifest prompts (see `recording/`).
- Checking that references match what was actually said.
- Grammatical correctness, reported as `NOT_MEASURED (needs human rating)`. Procedure:
  1. Draw a fixed random sample of at least 100 utterances from a held-out set, before looking at
     any output, and keep the list.
  2. Two Nepali readers, not the developer of the change under test, rate each final output
     without seeing the stage or version it came from: 2 grammatical, 1 minor error (matra, nasal
     sign or marker) that keeps the meaning, 0 ungrammatical or meaning changed. Rate the sentence
     as written, not against the reference.
  3. Report the share of each rating per reader and Cohen's kappa, and list disagreements.

## Adding a dataset

1. Register it in `datasets.json` with licence and status. Quarantined data is not scored in
   published reports.
2. Keep audio outside the repository. Assign `dev`, `validation` and `test` splits, with no speaker
   in two of them.
3. Give `dataset`, `split`, unique `id` (or the prompt id for repeated readings), `ref_raw`, and
   when known `speaker`, `category`, `meta.proper_nouns`, `meta.latin_tokens`.
4. Produce hypotheses, score each dataset into its own report, then pin a baseline.

Never tune on a `test` split.

## Reading a regression failure

| Exit code | Meaning | What to do |
| --- | --- | --- |
| 1 | A metric is worse than its allowed tolerance | Read the `REGRESSION` lines, then the harmful edits and breakdowns in the report |
| 2 | Not comparable: rules, references, utterance count or word list differ, or a pinned metric is missing | Find out why. Pin again only if the change is intended, in a reviewed commit |

Tolerance for a real dataset is a quarter of the 95% interval half-width, at least 0.2 points
(1 per 1,000 words for repetitions). The interval describes how results might differ for other
speakers; re-running the same audio has far less noise. Fixtures are pinned with zero tolerance.

History is appended only from deliberate benchmark runs, never from routine CI, and only with
`--append-history`. A run that regressed is recorded too.

## CI

Routine CI downloads nothing and runs no speech model. The step for
`.github/workflows/android.yml`, next to the existing benchmark step:

```yaml
      - name: Verify voice benchmark scorer, smoke fixtures & regression check
        run: |
          python3 -B -m unittest discover -v -s benchmarks/voice/tools -p 'test_*.py'
          python3 -B benchmarks/voice/tools/voice_score.py score benchmarks/voice/smoke/fixtures.hyp.jsonl \
            --run-info benchmarks/voice/smoke/run_info.json \
            --lexicon benchmarks/voice/smoke/lexicon.txt \
            --json-out "$RUNNER_TEMP/voice-smoke.json" --markdown-out "$RUNNER_TEMP/voice-smoke.md"
          python3 -B benchmarks/voice/tools/voice_regression.py check "$RUNNER_TEMP/voice-smoke.json" \
            --baseline benchmarks/voice/baselines/smoke.json
```

The manual workflow [`voice-benchmark.yml`](../../.github/workflows/voice-benchmark.yml) scores a
committed hypothesis file and checks it against a baseline. Producing hypotheses on a runner is
still a placeholder job there. The harness itself needs only JDK 17, `kotlinc` 2.x and `curl`, and
it was run end to end with `benchmarks/shrota/run.sh` on a Raspberry Pi 5. What has not been done
is a run on a GitHub runner: installing `kotlinc` there, fetching FLEURS at run time with
checksums, and the upstream reference (a Node 22 run from a local clone of the upstream
repository). The job stays a placeholder until someone has watched it pass once. FLEURS
hypothesis files carry the dataset's sentences, so they are not committed either; a run on a
runner has to produce them.

## The FLEURS run, by hand

This is the procedure behind `baselines/fleurs-dev.json`, `baselines/fleurs-test.json` and
`results/`. `<fleurs>` is a local copy of the `google/fleurs` `ne_np` files, `<asr>` a clone of
the upstream repository, `<out>` a folder outside the repository.

```bash
# 1. Upstream reference (optional; without it the `upstream` stage is absent)
node benchmarks/shrota/upstream/run_upstream.mjs --upstream <asr> \
  --dataset fleurs:<fleurs>:test --out <out>/upstream-test.jsonl

# 2. Every stage from one command (about 17 minutes for the 726 test clips on a Raspberry Pi 5)
benchmarks/shrota/run.sh --dataset fleurs:<fleurs>:test --threads 2 --no-previews \
  --upstream-hyp <out>/upstream-test.jsonl --text-stage shrotabench.ShrotaBenchAksharTextStage \
  --hyp-out <out>/fleurs-test.jsonl --run-info <out>/fleurs-test.run.json

# 3. Score with the keyboard's full word list (see the note on <cache>/lexicon.tsv below)
python3 -B benchmarks/voice/tools/voice_score.py score <out>/fleurs-test.jsonl \
  --run-info <out>/fleurs-test.run.json --lexicon <cache>/lexicon.tsv \
  --json-out <out>/fleurs-test.json --summary-json-out benchmarks/voice/results/fleurs-test.summary.json \
  --markdown-out benchmarks/voice/results/fleurs-test.md

# 4. Check against the pinned baseline and record the run
python3 -B benchmarks/voice/tools/voice_regression.py check <out>/fleurs-test.json \
  --baseline benchmarks/voice/baselines/fleurs-test.json \
  --append-history benchmarks/voice/history/fleurs-test.jsonl --commit "$(git rev-parse HEAD)"
```

`<cache>/lexicon.tsv` is a 193,530-line export of the keyboard's lexicon: the 193,423 words of
`akshar_ne_v1.akd` plus the 107 extra words of the core lexicon, one `word<TAB>frequency<TAB>flags`
line each (SHA-256 `81efa5a455dfa295bc613a74b8fcefb8ef9ca4606c66dc15e1bd5c324debea78`). It was
made outside the repository and no repository command writes it yet. WER, CER, boundaries,
capture and punctuation do not depend on the word list; the spelling proxies and the identity of
the baseline do, so the check refuses a run scored with another list.

Use `dev` in place of `test` for the tuning split. Tune on `dev` only. A baseline is pinned again
(`voice_regression.py pin`) only when the references, the rules or the word list change on
purpose, or when a measured change to the pipeline is accepted, in a reviewed commit that says
why. The word list is part of the baseline's identity: the check refuses another list.

After an intended change to scoring or fixtures, regenerate `smoke/expected_report.json` and
`.md` with the smoke command above (with `--json-out` and `--markdown-out` pointing at them), then
pin `baselines/smoke.json` with `pin --exact`.
