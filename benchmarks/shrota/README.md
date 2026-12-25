# Shrota voice pipeline benchmark

`ShrotaBench.kt` compiles the exact Kotlin sources the app ships (feature extraction, CTC
decoding, the lexicon decoder, boundary rules, the segmenting recognizer, the ONNX Runtime
wrapper, and the app's own lexicon and morphology module) and runs them on the JVM with the ONNX
Runtime Java API, the same API the Android build uses. It answers one question: on identical audio,
what does each stage of the pipeline do to the text?

## Systems compared

| Name in the output | What it is |
| --- | --- |
| upstream JavaScript reference | The original upstream implementation, run headless by `upstream/run_upstream.mjs` (optional) |
| raw model, greedy CTC | The acoustic model alone: whole clip, greedy CTC, nothing else |
| main offline | Greedy CTC plus boundary rules: what `main` at `51039463` produces for a whole clip |
| new offline | Lexicon decoder plus boundary rules on a whole clip |
| main live | The recognizer as on `main`, frozen in `baseline/BaselineRecognizer.kt`, fed 100 ms chunks |
| new live | The shipped `ShrotaRecognizer` with the lexicon decoder, fed 50 ms chunks like the app's capture thread |

`baseline/BaselineRecognizer.kt` is a frozen copy of the recognizer from `main` so that "before"
can be measured after `main` moves on. It is benchmark code and is not part of the app.

Live simulations (`--scenarios`):

- `normal`: each clip as recorded.
- `immediate`: the clip is cut so that speech starts at the first sample, as when a user talks the
  moment they tap. "main, cold" also loses the audio spoken while the model loads, because `main`
  opened the microphone only after loading; the improved pipeline captures from the first sample
  and feeds the backlog to the recognizer once the model is ready.
- `pauses`: two clips joined by 1.5 s of silence; reports whether the pause is reported to the
  caller (`silenceBeforeMs`) and whether words are lost or repeated at the join.

## What is reported

- Word error rate and character error rate, corpus level (all errors over all reference words),
  with substitutions, deletions and insertions.
- Boundary-only error words: reference words that are wrong only because a space is missing or
  extra (the letters match).
- First-word and last-word capture: how often the first and last reference word is recognized.
- Real-time factors for features, inference and decoding; preview and finalize decode latency
  (p50, p95, max); cold model load time; resident memory; process CPU time.
- Segment counts and forced splits.

Scoring normalizes both sides the same way: Unicode NFC, lower case, punctuation and symbols
replaced by spaces. Hypothesis files are written without any normalization.

## Running

You need JDK 17 or newer, `kotlinc` 2.x and `curl` (the script downloads the ONNX Runtime and
kotlinx.serialization jars from Maven Central on first use). The model files are bundled in this
repository under `app/src/shrota/assets/voice/shrota/` (CC BY 4.0, credit: Shrota ASR by Nikit Hamal). Speech data is
not in the repository: see `DATASETS.md`.

```bash
# the nine upstream clips, every simulation
benchmarks/shrota/run.sh --dataset upstream:<asr>/samples --scenarios normal,immediate,pauses

# FLEURS test, accuracy only, with hypothesis and run-info files
benchmarks/shrota/run.sh --dataset fleurs:<root>:test --no-previews \
  --hyp-out <out>/fleurs-test.jsonl --run-info <out>/fleurs-test.run.json

# the same with a language model, as the keyboard runs with a model pack installed
# (ShrotaDecoderConfig.LANGUAGE_MODEL and the look-ahead index; several files: a.aklm+b.aklm)
benchmarks/shrota/run.sh --dataset fleurs:<root>:dev --no-previews --lm <models>/ne-open-sa-3g.aklm \
  --hyp-out <out>/fleurs-dev.lm.jsonl

# quiet speech and SYNTHETIC white noise (always label these results as synthetic)
benchmarks/shrota/run.sh --dataset fleurs:<root>:test --stride 5 --gain-db -30
benchmarks/shrota/run.sh --dataset fleurs:<root>:test --stride 5 --noise-snr 10

# choose decoder weights: only allowed on a dev split
benchmarks/shrota/run.sh --dataset fleurs:<root>:dev --no-live --cache <cache dir> --tune

# compare speech detector settings on quiet and noisy versions: only allowed on a dev split
benchmarks/shrota/run.sh --dataset fleurs:<root>:dev --stride 5 --tune-vad

# a set cut from IndicVoices Nepali (recorded in India, in the training data: never an independent
# result, DATASETS.md section 4), whole clips, acoustic output cached for the run with a model
benchmarks/shrota/run.sh --dataset indicvoices:<root>/iv-valid:<split> --no-live --cache <cache dir> \
  --hyp-out <out>/iv-valid.jsonl --run-info <out>/iv-valid.run.json
```

`--tune-vad` prints, for each detector setting, WER, how often the end of speech was found and the
number of segments, on the clips as recorded, 20 and 30 dB quieter, and with synthetic noise.
`--vad-set shipped` prints only the shipped setting instead of the whole grid; `--vad
ON,OFF,STEADY` overrides the shipped ratios for a normal run (experiments only).

Run `run.sh` without arguments for the full option list. `--threads` defaults to 2, the number the
app uses.

### The upstream reference

`upstream/run_upstream.mjs` imports the upstream worker module from a local clone and sends it the
messages the upstream page sends, so feature extraction, ONNX Runtime Web, segmentation, decoding
and boundary post-processing are upstream's own code. It needs Node 22 and no network: model files
and the WASM runtime are read from the clone. It uses the page's defaults for an uploaded file:
decoder `greedy` (greedy CTC plus upstream's boundary rules) and "whisper boost" on. `--no-boost`
turns the boost off, and `--pcm16` rounds the samples to 16 bits first, which is what the Kotlin
path and a phone's `AudioRecord` see.

```bash
node benchmarks/shrota/upstream/run_upstream.mjs --upstream <asr> \
  --dataset fleurs:<root>:test --out <out>/upstream-test.jsonl
benchmarks/shrota/run.sh --dataset fleurs:<root>:test --upstream-hyp <out>/upstream-test.jsonl ...
```

### Hypothesis files

`--hyp-out` writes one JSON line per recording in the `akshar.voice.hyp/1` format, with these
stages, none of them normalized:

| Stage | Content |
| --- | --- |
| `upstream` | the upstream reference, when `--upstream-hyp` is given |
| `raw` | greedy CTC only |
| `boundary` | greedy CTC plus boundary rules |
| `decoder` | lexicon decoder plus boundary rules, whole clip |
| `live` | what the recognizer emits before the text stage: the shipped recognizer on chunked audio, segments joined by spaces |
| `grammar` | with `--text-stage`: the committed text without the marks the composer added (word-level processing only) |
| `punct` | with `--text-stage`: the text exactly as the keyboard commits it, marks and trailing space included |

Stage names are pipeline positions. `live` is never the final text: the final text is `punct`.
With `--text-stage` each line also stores the recognizer's segments in `meta.live_segments`
(`text`, `silence_before_ms`, `forced_split`), so the text stage can be run again without audio.

`--hyp-main-out` writes the same file for the pipeline as on `main` (`live` then comes from the
frozen baseline recognizer and there is no `decoder` stage). `--run-info` writes the machine, the
thread count, the SHA-256 of every model file, the commit, load time, memory, CPU time, real-time
factor, segment and forced-split counts, the text stage and its total time, the command and the
scores.

### Text stage

`--text-stage shrotabench.ShrotaBenchAksharTextStage` runs the keyboard's own commit path on the
segments of each clip: a `VoiceDictationWriter` (the listener `VoicePanelSession` gives the
recognizer) with a `VoiceCommitComposer` on a `NepaliSpeechPostProcessor`, every segment with its
real pause length and forced-split flag, and a normal end of dictation. Three things differ from a
phone and are fixed here: the text field is empty, there is no user dictionary, and the lexicon is
the bundled one.

```bash
# every stage from one command
benchmarks/shrota/run.sh --dataset fleurs:<root>:test --no-previews \
  --upstream-hyp <out>/upstream-test.jsonl --text-stage shrotabench.ShrotaBenchAksharTextStage \
  --hyp-out <out>/fleurs-test.jsonl --run-info <out>/fleurs-test.run.json

# the text stage again on stored segments, no model and no audio (seconds, not minutes)
benchmarks/shrota/run.sh --text-stage shrotabench.ShrotaBenchAksharTextStage \
  --replay-hyp <out>/fleurs-dev.jsonl --hyp-out <out>/fleurs-dev.replay.jsonl

# the same with one rule family switched off, to attribute edits to it
benchmarks/shrota/run.sh --text-stage shrotabench.ShrotaBenchAksharTextStage \
  --replay-hyp <out>/fleurs-dev.jsonl --text-options off=joining --hyp-out <out>/dev.off-joining.jsonl
```

`--text-options off=<name>+<name>` takes the fields of `NepaliSpeechPostProcessor.Rules`:
`sequenceRepair`, `eyelashRa`, `pluralSuffix`, `joining`, `correction`, `boundaryMove`,
`agreement`, `firstPersonOwnClause`. Without it the shipped rules run. A replay gives the same
`grammar` and `punct` text as the run that wrote the segments (checked on all 305 FLEURS dev
clips). `--live-only` skips the offline systems and the frozen `main` recognizer when only the
live stages are wanted.

Another text stage can be plugged in the same way: a class with a no-argument constructor that
implements `ShrotaBenchTextStage` (`configure`, `commit(segments)`, `describe`) in
`ShrotaBenchSupport.kt` and is on the class path.

### What the keyboard's lexicon knows

`--word-info <words.txt> --word-info-out <tsv>` needs no audio. For every line of the word list it
writes whether the keyboard's lexicon and morphology accept the word (`NepaliWordForms.isKnown`)
and whether it is ranked vocabulary. `benchmarks/voice/tools/voice_gap_analysis.py` uses the
table to compare what a dataset asks the recognizer to write with what the keyboard knows.

## Decoder lab

`ShrotaDecoderLab` is for experiments on the decoder alone. The acoustic model is run once; what the
live recognizer hands to the decoder is stored, and every later experiment replays decoding from that
store in seconds. `benchmarks/reports/shrota-decoder-lm.md` is the report made with it.

```bash
# 1. store what the shipped recognizer gives the decoder (about 3 minutes for FLEURS dev on a Pi 5)
benchmarks/shrota/run.sh lab capture --dataset fleurs:<root>:dev --store <stores>/fleurs-ne_np-dev

# 2. prove the store is exact: replaying the decoder must give the stored live text. A store made
#    before the shipped decoder or lexicon changed needs the settings and the lexicon of that day
#    (--config lex=other,share=0,morph=lenient with --other-lexicon <file>); capture again when the
#    engine itself has changed since
benchmarks/shrota/run.sh lab verify --store <stores>/fleurs-ne_np-dev [--config <spec>]

# 3. how much the N best hypotheses could give at most
benchmarks/shrota/run.sh lab oracle --store <stores>/fleurs-ne_np-dev --dataset fleurs:<root>:dev

# 4. compare decoder configurations; the first one is the baseline for harmful and helpful changes
benchmarks/shrota/run.sh lab eval --store <stores>/fleurs-ne_np-dev --dataset fleurs:<root>:dev \
  --lm <model> --config shipped:beam=8 --config fusion:alpha=0.2,beta=0.5 --examples 10

# 5. a grid, scored on each half of the split and on all of it
benchmarks/shrota/run.sh lab grid --store <stores>/fleurs-ne_np-dev --dataset fleurs:<root>:dev \
  --lm <model> --base beam=8 --vary alpha=0.2:0.3:0.4 --vary beta=0:1:2
```

The store (`akshar.shrota.asr-store/1`) is a directory with three files:

| File | Content |
| --- | --- |
| `meta.json` | dataset, split, counts, the recognizer and decoder settings, the SHA-256 of the model files, the boundary rules and the lexicon, the commit and the machine |
| `index.jsonl` | one line per recording: id, sentence id, audio file name, length, and for every final decode request its frame offset and count, `continuation`, `silence_before_ms`, `ends_with_pause` and whether the shipped decoder wrote nothing for it |
| `frames.f32` | the log-probability frames of all segments, little-endian 32-bit floats, 512 values per frame |

`index.jsonl` also holds the live text the shipped decoder wrote, so that `verify` can compare. For a
held-out split only the SHA-256 of that text is stored, `verify` compares hashes, and every other
command refuses the store: a held-out split may be captured for the final measurement and nothing
else. Frames are about 2 kB per frame: 166 MB for FLEURS dev.

A store captured before the number weights were added holds the text of a decoder without them:
verify it with `--config num=0,mix=0` (`num=` is `numberWordBonus`, `mix=` is `mixedDigitPenalty`;
see `benchmarks/reports/shrota-numbers.md`). `rival=` is `numberRivalMargin` (0, the default, is off;
section 10.3 of that report). A configuration starts from the shipped defaults, so a decoder
without the number weights has to say `num=0,mix=0` also when a language model is given.

Other commands: `time` (decode time per second of audio and per segment), `live` (the whole live
pipeline with the acoustic model and previews, for the real-time factor), `names` (the user word
boost on words that neither the lexicon nor the language model knows), `models` (one row per named
model set, below), `deletions` (which reference words one configuration drops that another wrote),
`nbest --config <spec> --out <dir>` (the N best alternatives of every segment with their scores and
how the number engine reads each, one JSON line per recording, for studying a decision rule outside
the decoder) and `batch --script <file>` (one command per line in one process, so the store and the model are
loaded once). Run `run.sh lab` with a command and no options for the full list.

`models --sets <file>` measures a list of language model sets in one run, so the same table can be
made again when model files change. Each line of the file is `name | licence class | model`, where
model is `none` or what `--lm` takes; file names are relative to `--model-root` (default: the
folder of the list), and `#` starts a comment:

```
no model | none | none
ne-open-sa-3g | pack open-sa (CC BY-SA) | akshar:ne-open-sa-3g.aklm
base + open-sa | base + pack open-sa | akshar:ne-base-3g.aklm+ne-open-sa-3g.aklm
three files, given weights | internal, not shippable | akshar:a.aklm+b.aklm+c.aklm@0.156,0.574,0.270
```

For every set it prints, at the settings the keyboard uses with a model
(`ShrotaDecoderConfig.LANGUAGE_MODEL`; `--with <spec>` changes them, for example
`--with partial=word,bound=0` for no look-ahead): file bytes, words, word error rate on half A,
half B and the whole split, character error rate, substitutions, deletions and insertions,
reference words unknown to the lexicon that are right, words outside the model that are right
without any model and with this one, words that got worse and better against no model, decode
time per second of audio, load time, heap added by loading, and build time and heap of the
look-ahead index. A second table gives the fusion weight and word bonus that are best on half A
with their result on half B, the reverse, and the best on the whole split (`--alphas`, `--betas`).
A set whose files cannot be loaded is printed as `NOT_MEASURED` with the reason. The licence class
is copied into the table as written: label a set that may not ship as such.

`deletions --config <before> --config <after>` sorts the reference words the alignment marks as
deleted: glued to a written neighbour or really missing, by length, by place in the sentence, by
whether the model knows them, by their neighbours, how many words each result wrote in all, and
whether a newly dropped word was right before or was already written as another word.

A decoder configuration is `name:key=value,...`. The keys are the fields of `ShrotaDecoderConfig`
under short names (`beam`, `tokens`, `floor`, `bonus`, `penalty`, `merge`, `alpha`, `beta`,
`partial`, `lmfloor`, `ralpha`, `rbeta`, `eos`, `infl`, `user`, `ctx`, `pbeam`, `plm`) and what the
decoder is given: `lex=0` no lexicon, `lex=other` the lexicon of `--other-lexicon <akd or tsv>` (for
example an older one, to see how much a result depends on the word list), `morph=lenient` the older
test for unlisted words, `share=0` the full bonus for every favoured word whatever its tier, `lm=0`
no language model, `order` (stand-in model only), `bound=1` prefix look-ahead bounds, `carry=0` no
text of the previous segment, `greedy=1`. Everything not named keeps the shipped value.

`--lm akshar:<file.aklm>` maps the keyboard's own language model file with the reader of
`core/nepali-linguistics` (`AklmFiles.map`), as the app maps it from its assets;
`akshar:<a.aklm>+<b.aklm>` mixes several files at run time (`AksharMixtureLanguageModel`) with the
weights stored in the files, or with the weights given after `@` (`...@0.2,0.8`), as the keyboard
does with several packs. `bound=1` gives the decoder the look-ahead index the app builds
(`ShrotaVocabularyBound`). `--lm standin:<dir>` loads a stand-in trigram model that exists
only in this harness, for experiments while the real one is not built. Its counts are made by
`tools/standin_lm_counts.py` from a Wikipedia dump; sentences that share eight consecutive words with
a benchmark reference are left out, and the tool prints how many.

Tuning protocol: weights are chosen on the dev split only. `grid` reports half A, half B and the
whole split, where the halves are made of sentences, not recordings (the two or three recordings of
one FLEURS sentence stay together). Choose on one half, read the other, then the reverse, and prefer
a setting whose neighbours score about the same.

## Reading the numbers

Numbers from this tool describe the machine it ran on. They are desktop or single-board-computer
numbers and must never be reported as Android numbers. Android latency, memory, battery, and
thermal behavior have to be measured on physical devices; see
`benchmarks/reports/shrota-android-evaluation.md` for the protocol and the current results table.

The audio is a clean file, not a phone microphone. `benchmarks/reports/shrota-asr-accuracy.md`
lists every place where this benchmark differs from the phone.
