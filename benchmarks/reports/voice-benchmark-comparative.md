# Voice typing benchmark: FLEURS, real-world Nepali and Android

Date: 2026-12-24. Branch `wip/eval`. Pipeline measured: recognition, segmentation and the
word-level text stage at commit `7160f707`; the committed text with its marks (stage `punct`)
at commit `b2ad3ae9`, by replaying the text stage on the same segments (section 8.1). Scorer
1.3.1, normalisation 1.0.0.

Every measured number in this report comes from one machine: **Raspberry Pi 5 Model B Rev 1.0,
Linux aarch64, 4 cores, JVM 17.0.21, ONNX Runtime Java 1.22.0, 2 threads**. It is a desktop JVM
that runs the keyboard's own Kotlin sources. The machine was shared with other jobs during the
runs, so the timings are not from an idle machine. **Nothing here was measured on a phone.** No
human recording exists yet for the real-world benchmark. Those two columns say so and stay empty.

The owner saw about 80 to 97% of words right when dictating everyday sentences on a phone. That
is the owner's observation. It is not a result of this benchmark, it cannot be scored again
(there are no recordings), and it appears in no table below.

## 1. Short answers

- **The trustworthy FLEURS number.** On the held-out FLEURS Nepali test split (726 clips of 343
  sentences, 13,349 words) the text the keyboard would commit has a normalized WER of 31.49%
  (95% interval 29.96 to 33.18), a strict WER of 36.99% and a CER of 11.68%. The raw model alone
  has 33.70%. The original upstream implementation has 33.67%.
- **The scoring is right.** 14,560 alignments were checked against an independent implementation
  with no mismatch, and 48 scored utterances were read by hand with no wrong count. One defect
  was found and fixed: confidence intervals treated the two or three recordings of one FLEURS
  sentence as independent. No WER or CER changed. The intervals became wider (section 5).
- **The earlier 34.63% and the scorer's 33.70% are the same raw output.** The earlier figure
  was scored with rules that count Devanagari digits against ASCII digits. The documented rules
  give 33.70% for the same text. The difference is explained step by step in section 5. The
  committed text is at 31.49% because of the decoder and the text stage.
- **What the linguistic stage does.** On test it removes 36 word errors net (31.76% to 31.49%,
  -0.27 points, interval -0.46 to -0.09). On dev it removes 8 (-0.15 points, interval -0.46 to
  +0.15, which includes zero). It is a small help for words and not harmful. Its large visible
  effect is the closing `।`: strict WER falls by 4.28 points on test. Of its 109 edits on test,
  59 fixed an error and 5 were plainly harmful (section 7).
- **Question marks.** Before the last change the stage placed 9 `?` on FLEURS dev and test and
  all 9 were wrong. A stricter rule now places none. That rule was written after reading those 9
  cases, so FLEURS holds no unseen evidence for it, and FLEURS has one real question in 1,031
  clips, so its recall on recognised speech is unknown (section 8.1).
- **Where the rest of the gain comes from.** The lexicon decoder: -1.84 points on test. The live
  path costs nothing measurable against decoding the whole clip (+0.04 points on test).
- **Why FLEURS says 31.5% WER and a phone looked like 80 to 97% right.** Three measured facts
  explain most of the distance, and one part cannot be decided without recordings (section 9):
  1. FLEURS text is much harder for this keyboard than everyday sentences. 62.7% of the 726
     FLEURS test references hold a word the keyboard's lexicon does not know, against 4.5% of
     the 628 short prompts in our own recording manifest. On the 213 FLEURS test clips that have no
     digits, no Latin words and only known words, WER is 23.6%, not 31.5%.
  2. WER is not "words wrong". It also counts inserted words and counts a joined or split word
     twice. On FLEURS test 72.1% of the reference words are right while WER is 31.5%.
  3. Clips differ a lot. On the 82 FLEURS test clips most like everyday dictation the median
     clip has 80% of its words right and a quarter have 91.7% or more. A handful of sentences at
     80 to 97% is what the upper half of comparable FLEURS clips looks like.
  4. Not decidable here: whether the owner's voice, phone and room are easier or harder than the
     FLEURS recordings, and how the words were counted by eye.
- **The "363 clips, 34.46% to 34.33%" figures** could not be reproduced from any run we have
  (section 5.3).
- **Real-world Nepali and Android: no data.** 668 prompts are ready to be read. 0 recordings
  exist. Section 14 lists every test that needs people or a phone.

## 2. Comparative table

All FLEURS numbers: Raspberry Pi 5, desktop JVM, scorer 1.3.1. Recognition, segments, the
word-level stages and all timings are from the run at commit `7160f707`. Stage `punct` is the
text stage replayed on those segments at commit `b2ad3ae9`. "Raw model" is stage `raw`.
"Corrected" is stage `punct`, the text exactly as the keyboard commits it.
Intervals are 95% bootstrap intervals over sentences.

| Metric | FLEURS test (held out) | FLEURS dev (tuning split) | Real-world Nepali | Android live testing |
| --- | --- | --- | --- | --- |
| Sample count | 726 clips, 343 sentences, 13,349 words, 8,224 s | 305 clips, 146 sentences, 5,203 words, 3,265 s | NO_DATA (0 recordings; 668 prompts written) | NOT_MEASURED (0 recordings, 0 devices) |
| Speaker count | NOT_MEASURED (the dataset documents none; every row is labelled male) | NOT_MEASURED (same) | NO_DATA (0 speakers) | NOT_MEASURED |
| Raw model WER, normalized | 33.70% (32.17 to 35.26) | 33.21% (30.44 to 36.05) | NO_DATA (0 recordings) | NOT_MEASURED |
| Raw model WER, strict | 43.12% (41.58 to 44.74) | 43.95% (40.99 to 46.89) | NO_DATA (0 recordings) | NOT_MEASURED |
| Corrected WER, normalized | 31.49% (29.96 to 33.18) | 31.48% (28.56 to 34.44) | NO_DATA (0 recordings) | NOT_MEASURED |
| Corrected WER, strict | 36.99% (35.35 to 38.65) | 37.79% (34.58 to 40.93) | NO_DATA (0 recordings) | NOT_MEASURED |
| CER, normalized (raw, corrected) | 12.23%, 11.68% | 13.03%, 12.73% | NO_DATA (0 recordings) | NOT_MEASURED |
| CER, strict (raw, corrected) | 14.68%, 13.28% | 15.62%, 14.37% | NO_DATA (0 recordings) | NOT_MEASURED |
| Word-boundary accuracy (raw, corrected) | 96.88%, 97.12% | 97.28%, 97.60% | NO_DATA (0 recordings) | NOT_MEASURED |
| Punctuation, `।` (corrected) | precision 99.3%, recall 78.0%, F1 0.874 (664 right, 5 wrong, 187 missed of 851) | precision 98.9%, recall 85.1%, F1 0.915 (279 right, 3 wrong, 49 missed of 328) | NO_DATA (0 recordings) | NOT_MEASURED |
| Punctuation, `,` (corrected) | 0 placed, 443 in the reference | 0 placed, 206 in the reference | NO_DATA (0 recordings) | NOT_MEASURED |
| Punctuation, `?` (corrected) | 0 placed; 1 in the reference, missed (before the rule of section 8.1: 5 placed, all wrong) | 0 placed; 0 in the reference (before: 4 placed, all wrong) | NO_DATA (0 recordings) | NOT_MEASURED |
| Punctuation, `!` (corrected) | 0 placed, 2 in the reference | 0 placed, 3 in the reference | NO_DATA (0 recordings) | NOT_MEASURED |
| Punctuation, all marks (corrected) | precision 99.3%, recall 51.2%, F1 0.675 | precision 98.9%, recall 52.0%, F1 0.681 | NO_DATA (0 recordings) | NOT_MEASURED |
| Inference latency, Raspberry Pi 5 desktop JVM (not a phone number) | Compute per clip p50 424 ms, p95 917 ms (clips average 11.3 s). Real-time factor 0.041. End of segment to text p50 368 ms, p95 847 ms. Model load 1.05 s. Text stage 3.2 ms per segment | Compute per clip p50 412 ms, p95 815 ms (clips average 10.7 s). Real-time factor 0.042. End of segment to text p50 353 ms, p95 791 ms. Model load 1.02 s. Text stage 3.2 ms per segment | NO_DATA (0 recordings) | NOT_MEASURED |
| Microphone startup latency | NOT_MEASURED (files, no microphone) | NOT_MEASURED | NO_DATA | NOT_MEASURED |
| Grammatical correctness | NOT_MEASURED (needs human rating) | NOT_MEASURED | NO_DATA | NOT_MEASURED |

FLEURS is in the model's training data. The splits are not named. Every FLEURS figure is
therefore optimistic for speech the model has not seen. "Held out" in the table means
held out from our own tuning only. One row is not held out even in that sense: the question
rule was written after its failures on test had been read, so the `?` row is a fit to known
cases on both splits (section 8.1).

The nine upstream sample clips (66 words, references without marks) were also run through every
stage: `raw` 28.79%, `live` 22.73%, `punct` 27.27% normalized WER (19, 15 and 18 word errors).
The text stage changed one clip: `थाप्नु पर्ने छ` became `थाप्नुपर्नेछ।`. That is the spelling the grammar
reference prescribes, but the sample's reference writes it apart, so it counts as three errors.
Nine clips cannot rank anything. They are a check that the pipeline runs.

## 3. What each stage name means

A stage name is a position in the pipeline. The contribution of a stage is always measured
against the stage before it. The SPEC-BENCH section 6 list maps to the stages like this.

| Stage | SPEC-BENCH 6 item | Pipeline that produced the text |
| --- | --- | --- |
| `upstream` | 1 | The original upstream JavaScript implementation with its defaults (greedy CTC plus its own boundary rules), whole clip |
| `raw` | 2 | Akshar's Kotlin feature extraction and model run, greedy CTC, whole clip, nothing else |
| `boundary` | 3 | `raw` plus Akshar's word-boundary rules |
| `decoder` | (part of 3) | The lexicon decoder plus the boundary rules, whole clip. It replaces greedy CTC |
| `live` | (the recogniser as shipped) | What the recogniser emits before the text stage: the shipped `ShrotaRecognizer` fed 50 ms chunks (speech detection, segmentation, lexicon decoder, boundary rules), its segments joined by single spaces |
| `grammar` | 4 | `live` after the keyboard's text stage, word level only: the committed text with the marks the composer added taken out |
| `punct` | 5 and 6 | The text exactly as committed: every segment with its real pause length goes through `VoiceDictationWriter` and `VoiceCommitComposer`, the classes the voice panel uses, including the closing mark at the end of dictation |

`live` is never the final text. `punct` is. Item 6, "complete production Android voice typing
pipeline", is `punct` as far as code goes. The part of item 6 that is a phone (microphone,
Android audio stack, Android build of the runtime) is not measured. Section 4 says exactly what
differs.

## 4. Audit: is the FLEURS benchmark the same pipeline as the phone?

From the PCM samples onward the harness compiles and runs the same Kotlin source files as the
app. Before the samples, and around the text field, it does not. "Measured" says whether the
effect was measured, and where.

| SPEC-BENCH 2 item | Phone | Harness | Same? | Measured |
| --- | --- | --- | --- | --- |
| Sample rate and resampling | `AudioRecord` is asked for 16 kHz mono PCM16. No resampling in app code | FLEURS and sample files are 16 kHz. Other rates are rejected. No resampling | Same in our code. What the phone's audio stack does to reach 16 kHz is not ours | NOT_MEASURED on a phone |
| Audio normalization and amplitude | `sample / 32768`. No gain control or normalisation in app code | The same expression. Float files are rounded to 16 bits first | Same | Quiet speech (-20 and -30 dB) measured on files in `shrota-asr-accuracy.md`. The phone's own input gain: NOT_MEASURED |
| Feature extraction | `ShrotaFeatures.compute` | The same source file | Same code | Against a numpy reference: largest difference 4.8e-7. Upstream JavaScript to Kotlin: +4 word errors on 13,349 words (+0.03 points, interval -0.28 to +0.35) |
| Silence detection and removal | `ShrotaRecognizer` speech detector, 320 ms pre-roll | Same code | Same code, different input: clean files instead of a room | Quiet and synthetic noise measured on files. Real rooms: NOT_MEASURED |
| Sentence segmentation | Endpoint after 700 ms of silence, 20 s cap, forced split between words | Same code | Same code. FLEURS barely exercises it: 757 segments for 726 test clips | `decoder` to `live`: +0.04 points on test, +0.29 on dev |
| Decoder configuration | `ShrotaLexiconDecoder`, default configuration | Same code and configuration | Same | `boundary` to `decoder`: -1.84 points on test |
| Model files and vocabulary | Bundled assets, SHA-256 pinned | The same files | Same | SHA-256 in every run-info file (below) |
| Word-boundary correction | `ShrotaBoundaryRules` with `boundary-rules.v1.json` | Same code and file | Same | `raw` to `boundary`: -0.13 points on test |
| Nepali Unicode normalization | Sequence repair inside `NepaliSpeechPostProcessor` | The same class | Same | Part of `live` to `grammar` (1 edit on test) |
| व्याकरण and contextual correction | `NepaliSpeechPostProcessor` with the user's personal dictionary overlay | The same class, overlay empty | Same rules. A phone that has learned words can leave more words alone | `live` to `grammar`: -0.27 points on test. Effect of a personal dictionary: NOT_MEASURED |
| Final post-processing | `VoiceDictationWriter` and `VoiceCommitComposer`, text before the cursor is read, the editor can refuse a commit | The same two classes, empty text field, nothing refused | Same code. Differs when dictation continues existing text | `grammar` to `punct`: -4.28 points strict on test |

Three more differences are not on the owner's list:

- **Runtime.** The phone uses `onnxruntime-android` 1.22.0. The harness uses ONNX Runtime Java
  1.22.0 with the linux-aarch64 native library. Same session options, different native build.
  Effect: NOT_MEASURED. The ASR report shows that single tokens can flip with tiny numeric
  changes.
- **Timing.** The harness feeds audio faster than real time and without previews. Final
  segments do not depend on previews. Preview timing on a phone: NOT_MEASURED.
- **The lexicon.** Both load the bundled `akshar_ne_v1.akd`. A phone with a locally built
  dictionary would use that instead. Effect: NOT_MEASURED.

**Are prerecorded audio and live microphone input processed differently?** In our code, no:
both become 16-bit samples that enter the same recogniser. Outside our code, yes, in ways we
cannot see from here: the microphone, the Android audio source `VOICE_RECOGNITION` and whatever
the device does behind it, and the moment the microphone actually starts. None of that was
measured.

SHA-256 of the files used: model `5f19f9a840ef3befa2654d43e9e05293b8696272d2f17a17e36344a403acf201`,
tokenizer `7315937d74e8b56b093c341907a2280f6088a7028d364d28365430b6e58b15de`, CMVN
`3f012f6f932cdd9c3c4a259e239ae7002c4584d0352e7924656d4454c572e04c`, boundary rules
`b7b3fb417eb064d38f1cdb62b755d9f547faace429a67a5ad18a1ee9c38abd7e`, lexicon
`071c162186492c29122d6612f7c8e8aaa7cbde7fd7d46b4a8376662ae5d0db9e`. The model files were not
modified.

## 5. Audit: is the WER calculation right?

### 5.1 From the earlier 34.63% to the scorer's 33.70%

The ASR work reported 34.63% for the raw model on FLEURS test. The scorer reports 33.70% for the
same text. Nothing was changed to get a better score: the scorer's rules were fixed and
documented (`benchmarks/voice/README.md`) before these runs. The table walks from one number to
the other on the `raw` stage. The `live` column shows the same steps for the recogniser output.

| Step | `raw` WER | `live` WER | What changed |
| --- | --- | --- | --- |
| Harness (Java), as printed by the run | 34.63% (4634 / 13,383) | 32.69% | NFC, lower case, punctuation to spaces, reference is the dataset's "normalized" column |
| A. The same rules in Python | 34.61% (4632 / 13,385) | 32.67% | Two references hold a no-break space. Java's `\s` does not split there |
| B. Raw transcription column instead | 34.61% (4637 / 13,398) | 32.68% | The leftover `।` in the "normalized" column makes no difference once punctuation is removed |
| C. Zero-width characters removed | 34.53% (4626 / 13,398) | 32.59% | The tokenizer cannot write ZWJ or ZWNJ |
| D. Devanagari digits written as ASCII | 33.65% (4509 / 13,398) | 31.68% | The model writes `१२`, the references write `12`. 117 word errors were digit script only |
| E. Grouping commas inside numbers removed | 33.62% (4503 / 13,393) | 31.67% | `1,00,000` is one number |
| F. Scorer `normalized` profile | 33.70% (4498 / 13,349) | 31.76% | The rest of the documented punctuation rules. Fewer reference words, 5 fewer errors |

So 0.93 points separate the two figures: 0.02 for the no-break spaces, 0.08 for zero-width
characters, 0.88 for digit script, 0.03 for digit grouping, and 0.08 back the other way from the
remaining rules. Both figures are corpus level (all errors over all reference words). The mean
of per-clip WER is a different number and is always labelled: 33.96% for `raw`, 31.81% for
`punct` on test.

Two more differences against the ASR report's file, measured, not assumed:

- That report's `live` stage was 31.79% under the scorer. At `7160f707` it is 31.76%. The text in
  `live` differs in 33 of 726 test clips (9 of 305 on dev). The cause is the merge of the text
  branch, which widened `NepaliMorphologyEngine.isValidInflectedDevanagari`. The lexicon decoder
  asks that function whether a word exists, so its choices moved in a few clips.
- The pipeline as on `main`, scored with the same scorer: 36.05% on test, 35.42% on dev.

### 5.2 Checking the scorer on real data

- **Automatic.** Every clip, every stage, strict and normalized, on test, dev and the samples
  (14,560 alignments) was compared with an independent Levenshtein implementation: the word
  error count, that every "match" is an equal pair and every "substitution" an unequal one, and
  the character error count. 0 mismatches.
- **By hand.** 48 scored utterances (27 test, 21 dev) were drawn with a fixed seed across seven
  error ranges, from 0% to over 100% WER, and read one by one: reference words, hypothesis
  words, alignment and S, D, I counts. All 48 were correct.
- **Not bugs, but worth knowing.** Strict scoring counts a lone `)` as a word and counts digit
  script, quotes and joiners. A joined or split word costs two word errors. A reference without
  a final `।` turns a correct closing mark into a strict error. When two alignments cost the
  same, the pairing of words can look odd, but the count is minimal.

**One defect, fixed.** The scorer promises that several readings of one sentence are resampled
together for the confidence intervals. It grouped by `id`. The harness writes FLEURS ids as
`sentence:recording`, so no two clips shared an id and the 726 test clips were treated as
independent, although they are 343 sentences. Minimal example: two lines with ids `7:a` and
`7:b` and `meta.sentence_id` 7 were two clusters before and are one now. The scorer (1.3.1) now
groups by `meta.sentence_id` when it is present. Test:
`test_sentence_id_groups_recordings_with_distinct_ids`.

| FLEURS test | Before (726 clusters) | After (343 clusters) |
| --- | --- | --- |
| `punct` normalized WER | 31.49% (30.26 to 32.81) | 31.49% (29.96 to 33.18) |
| `raw` to `boundary` | -0.13 (-0.26 to -0.01) | -0.13 (-0.34 to +0.05) |
| `live` to `grammar` | -0.27 (-0.43 to -0.12) | -0.27 (-0.46 to -0.09) |

No point estimate changed. One conclusion did: the boundary rules' gain on test no longer
excludes zero. On dev the `punct` interval went from 28.98 to 33.98 to 28.56 to 34.44.

### 5.3 The "363 clips: 34.46% before, 34.33% after" figures

These figures came from none of our runs. What can be established:

- 363 is half of the 726 test clips. Ten simple halves were tried (first, last, even and odd
  rows, in file order, TSV order and id order) under four scoring variants. None gives 34.46 and
  34.33. The closest is every second row of `test.tsv` with the harness's rules: 34.38% and
  34.25%.
- A change of -0.13 points matches the boundary rules alone (`raw` to `boundary` is -0.13 on all
  726 clips with the scorer, -0.14 with the harness's rules). It does not match the text stage
  of this branch, which measures -0.27 with the scorer and -0.25 with the harness's rules.
- So "linguistic correction moved WER by 0.13 points" may have described the word-boundary
  rules. That is plausible, not proven. The origin of the two figures cannot be established.

## 6. Stage by stage

Normalized unless marked. S, D, I are substituted, deleted and inserted words. "First word" and
"Last word" are the share of clips whose first and last reference word was recognised.

### 6.1 FLEURS test (726 clips, 343 sentences, 13,349 words normalized, 13,307 strict)

| Stage | Normalized WER | 95% interval | S / D / I | Normalized CER | Strict WER | Strict CER | Word-boundary accuracy | First word | Last word |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| `upstream` | 33.67 | 32.13 to 35.28 | 3460 / 698 / 336 | 12.27 | 43.08 | 14.71 | 97.01 | 63.36 | 87.74 |
| `raw` | 33.70 | 32.17 to 35.26 | 3456 / 693 / 349 | 12.23 | 43.12 | 14.68 | 96.88 | 63.91 | 88.02 |
| `boundary` | 33.56 | 32.02 to 35.17 | 3447 / 699 / 334 | 12.23 | 42.97 | 14.68 | 96.99 | 63.91 | 88.02 |
| `decoder` | 31.73 | 30.19 to 33.36 | 3312 / 452 / 471 | 11.78 | 41.49 | 14.22 | 97.06 | 67.08 | 89.12 |
| `live` | 31.76 | 30.22 to 33.42 | 3313 / 449 / 478 | 11.73 | 41.51 | 14.17 | 97.03 | 67.08 | 88.98 |
| `grammar` | 31.49 | 29.96 to 33.18 | 3275 / 456 / 473 | 11.68 | 41.26 | 14.13 | 97.12 | 67.22 | 88.98 |
| `punct` | 31.49 | 29.96 to 33.18 | 3275 / 456 / 473 | 11.68 | 36.99 | 13.28 | 97.12 | 67.22 | 88.98 |

| Step | Profile | Clips improved / worsened / unchanged | Word errors, net | WER change, points | 95% interval |
| --- | --- | --- | --- | --- | --- |
| `upstream` to `raw` | normalized | 89 / 90 / 547 | +4 | +0.03 | -0.28 to +0.35 |
| `raw` to `boundary` | normalized | 17 / 7 / 702 | -18 | -0.13 | -0.34 to +0.05 |
| `boundary` to `decoder` | normalized | 241 / 89 / 396 | -245 | -1.84 | -2.30 to -1.40 |
| `decoder` to `live` | normalized | 19 / 19 / 688 | +5 | +0.04 | -0.10 to +0.18 |
| `live` to `grammar` | normalized | 50 / 15 / 661 | -36 | -0.27 | -0.46 to -0.09 |
| `live` to `grammar` | strict | 47 / 15 / 664 | -33 | -0.25 | -0.42 to -0.08 |
| `grammar` to `punct` | normalized | 0 / 0 / 726 | +0 | +0.00 | zero by construction |
| `grammar` to `punct` | strict | 573 / 4 / 149 | -569 | -4.28 | -4.57 to -3.99 |
| `upstream` to `punct` | normalized | 281 / 103 / 342 | -290 | -2.17 | -2.70 to -1.67 |
| `upstream` to `punct` | strict | 557 / 50 / 119 | -811 | -6.09 | -6.63 to -5.56 |

### 6.2 FLEURS dev (305 clips, 146 sentences, 5,203 words normalized, 5,176 strict)

| Stage | Normalized WER | 95% interval | S / D / I | Normalized CER | Strict WER | Strict CER | Word-boundary accuracy | First word | Last word |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| `upstream` | 33.25 | 30.34 to 36.29 | 1321 / 286 / 123 | 13.21 | 44.05 | 15.76 | 97.67 | 72.13 | 91.48 |
| `raw` | 33.21 | 30.44 to 36.05 | 1336 / 278 / 114 | 13.03 | 43.95 | 15.62 | 97.28 | 72.46 | 91.15 |
| `boundary` | 33.00 | 30.23 to 35.90 | 1327 / 281 / 109 | 13.03 | 43.74 | 15.62 | 97.49 | 72.46 | 91.15 |
| `decoder` | 31.35 | 28.54 to 34.19 | 1273 / 188 / 170 | 12.57 | 42.43 | 15.15 | 97.70 | 74.75 | 91.48 |
| `live` | 31.64 | 28.76 to 34.59 | 1276 / 190 / 180 | 12.76 | 42.70 | 15.29 | 97.66 | 74.75 | 91.15 |
| `grammar` | 31.48 | 28.56 to 34.44 | 1268 / 194 / 176 | 12.73 | 42.50 | 15.25 | 97.60 | 74.43 | 91.48 |
| `punct` | 31.48 | 28.56 to 34.44 | 1268 / 194 / 176 | 12.73 | 37.79 | 14.37 | 97.60 | 74.43 | 91.48 |

| Step | Profile | Clips improved / worsened / unchanged | Word errors, net | WER change, points | 95% interval |
| --- | --- | --- | --- | --- | --- |
| `upstream` to `raw` | normalized | 44 / 41 / 220 | -2 | -0.04 | -0.53 to +0.43 |
| `raw` to `boundary` | normalized | 6 / 1 / 298 | -11 | -0.21 | -0.44 to -0.02 |
| `boundary` to `decoder` | normalized | 89 / 31 / 185 | -86 | -1.65 | -2.23 to -1.01 |
| `decoder` to `live` | normalized | 5 / 11 / 289 | +15 | +0.29 | +0.00 to +0.61 |
| `live` to `grammar` | normalized | 18 / 11 / 276 | -8 | -0.15 | -0.46 to +0.15 |
| `live` to `grammar` | strict | 16 / 10 / 279 | -10 | -0.19 | -0.46 to +0.06 |
| `grammar` to `punct` | normalized | 0 / 0 / 305 | +0 | +0.00 | zero by construction |
| `grammar` to `punct` | strict | 247 / 3 / 55 | -244 | -4.71 | -5.18 to -4.26 |
| `upstream` to `punct` | normalized | 102 / 42 / 161 | -92 | -1.77 | -2.55 to -0.97 |
| `upstream` to `punct` | strict | 234 / 19 / 52 | -324 | -6.26 | -7.14 to -5.41 |

### 6.3 Other metrics at the final stage (`punct`)

| Metric | FLEURS test | FLEURS dev |
| --- | --- | --- |
| Clips with every word right | 21 of 726 (2.9%) | 5 of 305 (1.6%) |
| Mean of per-clip WER (not the headline) | 31.81% | 31.21% |
| WER if boundaries cost nothing | 28.31% (boundaries are 3.18 points) | 28.85% (2.63 points) |
| Boundaries kept / missed / spurious | 7317 / 108 / 109 | 2811 / 38 / 31 |
| Unicode accuracy of matched words | 99.85% (14 of 9512 differ, all by a joiner) | 99.84% (6 of 3690) |
| First word: right / substituted / deleted | 488 / 201 / 37 | 227 / 62 / 16 |
| Last word: right / substituted / deleted | 646 / 79 / 1 | 279 / 26 / 0 |
| Repeated words beyond the reference | 11 (1.52 per 100 clips) | 4 (1.31 per 100 clips) |
| Hypothesis words not in the keyboard's word list | 19.07% (`raw`: 22.82%) | 19.60% (`raw`: 23.18%) |
| Reference words in that list | 83.68% | 82.67% |
| WER with the `lenient_orthography` folds (diagnosis only) | 29.52% | 29.58% |
| WER without the references that hold a digit (labelled view) | 30.61% (588 clips) | 29.62% (267 clips) |
| Strict WER against the dataset's "normalized" column | 36.74% | 37.77% |
| Proper nouns, code switching | NOT_MEASURED (FLEURS has no such labels) | NOT_MEASURED |

Reading the tables:

- The Kotlin model run equals upstream within noise on both splits.
- The decoder is the one large step, and it holds on the held-out split.
- The boundary rules help on dev. On test the interval now includes zero.
- The live path is free on test. On dev it costs 15 word errors (interval +0.00 to +0.61). Most
  of that is in 12 clips that were cut into several segments (section 10).
- The first word of a clip is right far less often than the last one, in every stage and in
  upstream too. Every stage reads the same file, so this is not audio lost by our capture code.
  Whether the recordings themselves start tight on the first word was not checked.

## 7. The text stage on recogniser output

The text stage was built and evaluated on clean text. This is the first measurement on what the
recogniser really emits. Tool: `benchmarks/voice/tools/voice_stage_edits.py`. It lists every
changed place between `live` and `grammar`, applies each edit alone, and scores the clip again.
Each edit is attributed to a rule family by running the stage again with that family off.

### 7.1 How much it changes

| | FLEURS test | FLEURS dev |
| --- | --- | --- |
| Clips changed | 92 of 726 | 40 of 305 |
| Edits (one changed place each) | 109 | 45 |
| Words touched | 126 of 13,378 | 55 of 5,193 |
| Fixed / broke / neutral, normalized, trusting the reference | 54 / 19 / 36 | 20 / 11 / 14 |
| Net word errors, normalized | -36 | -8 |
| Net word errors, strict | -33 | -10 |

"Trusting the reference" matters. FLEURS references are not consistent in spelling, so a
mechanical "broke" is often a second valid spelling or a reference that is itself misspelt.

### 7.2 Every edit on test, read one by one

All 109 edits were read against the reference and the grammar reference in
`docs/skills/nepali-byakaran/`. The judgement is one reader's, not a second annotation.

| Verdict | Edits | Correction | Joining | Eyelash-ra | Sequence repair | Examples |
| --- | --- | --- | --- | --- | --- | --- |
| Fixed an error | 59 | 46 | 11 | 2 | 0 | `नर्भक्षी` to `नरभक्षी`, `मस्तिक` to `मस्तिष्क`, `आदानपदान` to `आदानप्रदान`, `गर्नु हुँदैन` to `गर्नुहुँदैन`, `सङ्क्रामित` to `सङ्क्रमित` (three times; the reference writes `संक्रमित`, so normalized scoring cannot see it) |
| Plainly harmful: broke a correct word | 5 | 4 | 1 | 0 | 0 | `क्याल्सियम` to `क्याल्सीयम` (twice), `बङ्गलादेशी` to `बङ्गलादेश` (twice, a change of meaning), `कस्ता देखि` to `कस्तादेखि` |
| Debatable | 6 | 3 | 3 | 0 | 0 | `क्रिश्चियन` to `क्रिस्चियन`, `पोल्यान्डका` to `पोल्याण्डका`, `बकवास` to `बकबास`, `गरिने छैन` to `गरिनेछैन` (twice), `एड सम्म` to `एडसम्म` |
| Neutral: both forms acceptable, or the reference is the odd one | 16 | 7 | 5 | 4 | 0 | `अत्याधिक` to `अत्यधिक` where the reference itself writes `अत्याधिक`, `कानूनमा` to `कानुनमा`, `कुटनीतिक` to `कूटनीतिक`, `गर्यो` to `गर्‍यो`, `जाँदैछ` to `जाँदै छ`, `दिनु पर्दछ` to `दिनुपर्दछ` |
| Wrong before, differently wrong after | 23 | 16 | 2 | 4 | 1 | `उत्करण` to `उत्कर्षण`, `शरीहरू` to `सरीहरू`, `धम्कीदिँदै` to `धम्किदिँदै` |
| Total | 109 | 76 | 22 | 10 | 1 | |

Plural suffix, boundary move and agreement made no edit on test.

Harmful-edit rate on test:

- Plainly harmful: 5 of 109 edits (4.6%), 0.37 per 1,000 recognised words.
- With the debatable ones: 11 of 109 (10.1%), 0.82 per 1,000 words.
- Mechanical, trusting the reference: 19 of 109 (17.4%), 1.42 per 1,000 words.

For comparison, on clean reference text the same stage had 7 plainly wrong and 9 debatable
edits among 162 changed places in 9,066 words: 4.3% of edits plainly wrong, 9.9% with the
debatable ones. On recogniser output the shares are the same (4.6% and 10.1%). A stage built on
clean text does not do more damage on noisy text, on this data.

The references themselves are not consistent: they write both `क्रिश्चियन` and `क्रिस्चियन`, and
both `अत्यधिक` and `अत्याधिक`. The same edit is a "fix" in one clip and a "break" in another.

### 7.3 By rule family

Fixed / broke / neutral and net word errors, normalized, trusting the reference.

| Family | Test edits | Test | Test net | Dev edits | Dev | Dev net |
| --- | --- | --- | --- | --- | --- | --- |
| Correction (`NepaliConservativeCorrector`) | 76 | 43 / 10 / 23 | -33 | 29 | 15 / 6 / 8 | -10 |
| Joining and splitting (`NepaliPadayog`) | 22 | 11 / 9 / 2 | -3 | 11 | 3 / 5 / 3 | +4 |
| Eyelash-ra | 10 | 0 / 0 / 10 | 0 | 3 | 0 / 0 / 3 | 0 |
| Sequence repair | 1 | 0 / 0 / 1 | 0 | 1 | 1 / 0 / 0 | -1 |
| Agreement | 0 | | 0 | 1 | 1 / 0 / 0 | -1 |
| Plural suffix, boundary move | 0 | | 0 | 0 | | 0 |

- **Correction helps.** It carries the whole gain on both splits. With the spelling folds on
  (so that a fix is not credited merely for matching the reference's choice of `ि` or `ी`) it is
  still 28 fixed, 5 broke on test and 9 fixed, 1 broke on dev. About 5 of its 43 test "fixes" are
  flips between two valid spellings toward the one the reference happens to use.
- **Joining is not a measurable help for WER.** -3 on test, +4 on dev. Reading the "broke"
  cases shows why: most are the grammar reference's spelling against a reference that does not
  follow it (on dev `गर्दैछन्` to `गर्दै छन्` and `राखिने छ` to `राखिनेछ`, on test `दिनु पर्दछ` to
  `दिनुपर्दछ`). They are correct Nepali and cost WER.
  Real mistakes exist too: `च ले` to `चले`, `जी मा` to `जीमा` on dev, `कस्ता देखि` on test.
- **Eyelash-ra is invisible to normalized scoring** because joiners are removed. With joiners
  kept, dev shows 3 fixed and test 2 fixed, 4 "broke" where the reference omits the joiner
  (`गर्यो`). The tokenizer cannot write a joiner, so only this stage can produce `गर्‍यो`.

### 7.4 Verdict

On held-out data the stage is a small, real help for words: -0.27 points, interval -0.46 to
-0.09. On dev the gain is smaller and its interval includes zero. It is not harmful on either
split. It does not explain or close the distance between FLEURS and the phone: 36 word errors
out of 4,240. Its value on FLEURS is mostly what normalized WER cannot see: the closing mark,
the eyelash-ra, standard joined spellings.

### 7.5 Tightening: what was tried, kept and rejected

Both experiments were run on dev only and frozen before any text-stage number on test was read.

- **Kept: first-person agreement stays inside its own clause** (`firstPersonOwnClause`). On dev
  the stage turned `थिए` into `थिएँ` twice in a sentence where an earlier `मैले` no longer governed
  the verb. A first-person singular subject now stops governing after the first finite verb.
  Dev: 1 clip changes, 2 harmful edits removed, the one good agreement fix kept. Net on dev goes
  from -6 to -8 word errors. **Test, measured once: 0 of 726 clips change.** Samples: 0 of 9. So
  the held-out split neither supports nor contradicts the change. It rests on the dev case and
  on unit tests. Its known price: in `म घर गए र खाना खाए अनि सुते`, only the first verb gets its
  chandrabindu now.
- **Rejected: correct only toward ranked vocabulary.** On dev this removed 8 edits: 3 fixes
  lost, 1 harmful edit removed, 4 that only changed one wrong word into another. A net loss. Not
  committed, never run on test.

Proposals from reading the test edits. None is implemented, because they were seen on test and
dev has too few cases to tune them:

- Do not join the negative future (`गरिने छैन`). The grammar reference lists `नेछ` joined and says
  nothing of the negative, which is commonly written apart.
- Be stricter when the corrector would change one same-sound letter (vowel length, sibilant,
  ब/व, nasal) or drop a final vowel sign in a word that looks like a loan or a name
  (`क्याल्सियम`, `क्रिश्चियन`, `पोल्यान्डका`, `बकवास`, `बङ्गलादेशी`). All 4 plainly harmful correction
  edits and all 3 debatable ones are of this kind. The same mechanism also gives real fixes
  (`नेसनल` to `नेशनल`, `बाहक` to `वाहक`), so this needs a principled test and dev data, not a word
  list.
- Do not attach a postposition to a one-syllable fragment (`च ले`, `जी मा`, `एड सम्म`). The fragment
  is usually a piece of a misrecognised word.

Whoever implements these needs fresh held-out data. FLEURS test has now been read for them.

## 8. Punctuation

Scored apart from words, on the raw punctuated references, for stage `punct`. The tokenizer
cannot write any mark, so `live` has none and every mark comes from the text stage. The table
is for the final code (commit `b2ad3ae9`). Section 8.1 shows what changed against the first
measurement at `7160f707`.

| Mark | Test: right / wrong / missed | Precision | Recall | F1 | Dev: right / wrong / missed | Precision | Recall | F1 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| `।` | 664 / 5 / 187 | 0.993 | 0.780 | 0.874 | 279 / 3 / 49 | 0.989 | 0.851 | 0.915 |
| `,` | 0 / 0 / 443 | none placed | 0.000 | 0.000 | 0 / 0 / 206 | none placed | 0.000 | 0.000 |
| `?` | 0 / 0 / 1 | none placed | 0.000 | 0.000 | 0 / 0 / 0 | none placed | none in the reference | not defined |
| `!` | 0 / 0 / 2 | none placed | 0.000 | 0.000 | 0 / 0 / 3 | none placed | 0.000 | 0.000 |
| All | 664 / 5 / 633 | 0.993 | 0.512 | 0.675 | 279 / 3 / 258 | 0.989 | 0.520 | 0.681 |

- **Doubled marks:** 0 on test, 0 on dev.
- **A pause inside a sentence that produced a wrong `।`:** 0 of 8 on test, 0 of 5 on dev. Those
  13 are all the pauses of 700 ms or more inside a clip that the recogniser found. All 13 fell
  inside a sentence, and the stage placed no mark at any of them. The 31 forced splits of long
  segments (23 on test, 8 on dev) are not pauses, and no mark was placed at any of them either.
- **The closing `।`.** 720 of the 726 test references end in `।`. The stage closed 665 of them
  with `।` (92.4%) and left 55 open. It leaves a clip open when it does not take the last word
  for a finite verb: endings such as `गरे`, `रहे`, `लिए`, `भनिन्छ`, `सकिन्छ`, or a noun where the
  recogniser lost the verb. On dev: 279 of 299 (93.3%), 20 left open.
- **Sentence ends inside a clip.** 131 of the 851 reference `।` on test sit inside a clip. None
  was restored, because the readers did not pause there and the stage never places a mark
  without a pause. This is the larger part of the 187 missed.
- **`?`: none placed, and the one real question is missed.** The only question on FLEURS test is
  a tag question with no question word (`... महसुस गर्दैन, गर्छ त?`). The stage closes it with
  `।`, before and after the change of section 8.1. Dev has no question.

### 8.1 The question rule, before and after

The first measurement (commit `7160f707`) found that every `?` the stage placed on FLEURS was
wrong: 9 placed on dev and test together, 9 wrong. Each was a long statement that holds a
question word, either in an embedded clause (`के हो भने निर्धारण गर्न`, `कि के यदि`) or produced by
a misrecognition (`कहिलेका`, `कतिले`).

Because of that finding the text stage was changed (commit `6ab4953d`,
`NepaliSentenceBoundary.asksInFinalClause`). An interrogative word now counts as a question
signal only when all of this holds: it is the first or second word of the sentence or stands
within the last seven words; no finite verb closes its clause before the final verb; and it
does not follow the complementizer `कि`.

The text stage was then replayed on the stored recogniser segments at the merged commit
`b2ad3ae9` (`benchmarks/shrota/run.sh --replay-hyp`). The stages `upstream`, `raw`, `boundary`,
`decoder`, `live` and `grammar` are byte-identical to the first measurement on all 1,040 clips
(726 test, 305 dev, 9 samples). Stage `punct` differs in 9 clips: the 9 that had the wrong `?`.
Each of them now ends in `।`, which is the mark its reference has.

| | Test before | Test after | Dev before | Dev after |
| --- | --- | --- | --- | --- |
| `?` placed | 5 | 0 | 4 | 0 |
| `?` correct | 0 | 0 | 0 | 0 |
| `?` wrong | 5 | 0 | 4 | 0 |
| `?` in the reference, missed | 1 of 1 | 1 of 1 | 0 of 0 | 0 of 0 |
| `।`: right / wrong / missed | 659 / 5 / 192 | 664 / 5 / 187 | 275 / 3 / 53 | 279 / 3 / 49 |
| `।`: precision, recall, F1 | 0.992, 0.774, 0.870 | 0.993, 0.780, 0.874 | 0.989, 0.838, 0.908 | 0.989, 0.851, 0.915 |
| All marks: precision, recall, F1 | 0.985, 0.508, 0.670 | 0.993, 0.512, 0.675 | 0.975, 0.512, 0.672 | 0.989, 0.520, 0.681 |
| Strict WER at `punct` | 37.03% (4,927 errors) | 36.99% (4,922 errors) | 37.85% (1,959 errors) | 37.79% (1,956 errors) |
| Strict CER at `punct` | 13.29% | 13.28% | 14.38% | 14.37% |
| Normalized WER and CER at `punct` | 31.49%, 11.68% | unchanged | 31.48%, 12.73% | unchanged |

Strict WER falls by 5 word errors on test and by 3 on dev. On dev the fourth clip keeps its
strict error on the last word for another reason (`गर्दै छन्।` against `गर्दैछन्।`).

How far this result can be trusted:

- **It is not held-out evidence.** The rule was designed after reading the 9 failures from
  both FLEURS splits. That it removes exactly those 9 shows that the rule does what it was
  written to do. It does not show how the rule behaves on sentences nobody looked at. FLEURS
  has no unseen data left for this rule.
- **Recall is unknown.** Real questions are almost absent from FLEURS: 1 in 1,031 clips, and
  that one has no question word. So FLEURS cannot say how many real spoken questions the
  stricter rule now closes with `।`. A real question whose question word sits in the middle of
  a long sentence is exactly what the rule gives up.
- **What exists instead:** on the text stage's own corpus of 216 written sentences
  (`VoiceTextEvaluationTest`, correct text, not recogniser output) question precision and
  recall are the same before and after the change: 0.969 and 0.795 (31 right, 1 wrong, 8
  missed). This was run again at `b2ad3ae9` for this report. On the 489 clean FLEURS reference
  sentences of the same test the two wrong `?` are gone (0 placed, 1 missed) and `।` moved from
  508 right and 53 missed to 510 and 51.
- **What would settle it:** the 44 question prompts of the recording manifest, read by people
  and scored. Until then question recall on dictated speech is NOT_MEASURED.

One of the nine sample clips still ends in `?` (`महाभारतमा लेखिएको छ कि?`). It comes from another
signal, a final `कि` at the end of dictation, which this change does not touch. The clip is cut
off in the middle of a sentence and its reference has no punctuation, so it is not scored.

What FLEURS can show: whether a statement that ends in a finite verb is closed, that marks are
not doubled, and that a pause inside a sentence does not get a mark (on 13 pauses only).

What FLEURS cannot show: commas (the stage places a comma only at a pause, and these readers
make almost none), `?` and `!` recall (1 and 2 cases on test), `?` precision on unseen text
(section 8.1), sentence ends found by pauses in continuous dictation, and anything about
dictation that continues existing text. Each clip is one read sentence in one breath. Real
dictation is many segments with pauses. The manifest has 44 question prompts, 32 exclamations
and 40 paragraphs for exactly this. They need recordings.

## 9. Why FLEURS and the phone disagree

Diagnostics in this section come from `benchmarks/voice/tools/voice_gap_analysis.py` on stage
`punct`, normalized. **Every "WER if not counted" figure is a labelled diagnostic. None is a
result, and none replaces the headline.**

### 9.1 (d) "Words right" is not WER

- FLEURS: WER 31.49% on 726 clips. WER is (substituted + deleted + inserted) / reference words.
- The owner: about 80 to 97% of words right, by eye, on several everyday sentences.

"Words right" on FLEURS test is 72.05%: 9,618 of 13,349 reference words are matched. WER is 3.5
points worse than 100 minus that, because 473 inserted words also count (3.54 per 100 reference
words). So the first step is: 31.5% WER is not 68.5% of words right. It is 72% of words right.

What "80 to 97% of words right" means as WER, measured on the FLEURS test clips themselves: the
236 clips in which 80 to 97% of the reference words are right have a pooled WER of 15.95%
(per-clip WER from 3.3% to 53.3%, median 15.6%). With no insertions the band would be 3 to 20%.

A count by eye also differs from WER in ways that can be measured only in part:

- A joined or split word is two WER errors. A reader sees one slip or none.
- A second valid spelling (`ठूलो` and `ठुलो`) or a vowel length is a WER error. Many readers do
  not count it.
- `१२` against `बाह्र` is a WER error. A reader sees the right number.
- A reader counts the sentences tried. There is no fixed sample and no interval.

How the owner counted is not recorded. So this part is plausible, not established.

### 9.2 (a) FLEURS errors a keyboard user would not call a wrong word

Of the 4,204 word errors on test (`punct`, normalized). Classes overlap, so the rows do not add
up. Each row is an upper bound for its class, because a discounted difference can also hide a
real mistake.

| Class (diagnostic) | Errors | Share of errors | WER if not counted | Dev errors |
| --- | --- | --- | --- | --- |
| Word boundaries only (letters all right) | 425 | 10.1% | 28.31% | 137 |
| Same sound, other spelling: vowel length 128, nasal sign 53, ब/व 31, श/ष/स 28 | 241 | 5.7% | 29.69% | 93 |
| Two forms the grammar reference lists as both correct (a lower bound for accepted variants) | 27 | 0.6% | 31.29% | 6 |
| Number form (digits against number words, and words beside them) | 267 | 6.4% | 29.49% | 88 |
| Reference word written in Latin script | 162 | 3.9% | 30.28% | 84 |
| Reference word the keyboard's lexicon does not know (names, loans, rare words) | 744 | 17.7% | 25.92% | 280 |
| All classes together (a floor for diagnosis, never a result) | 1,679 | 39.9% | 18.92% | 617 (dev floor 19.62%) |

Punctuation remnants are not a class here: the normalized profile already removes punctuation.
Their size shows in the strict profile instead, together with digit script and joiners: 36.99%
strict against 31.49% normalized at `punct`, and 41.51% against 31.76% at `live`, where no mark
exists.

So about 40% of the FLEURS errors fall in a class that a keyboard user might not call a plainly
wrong everyday word. About 60% (2,525 errors, 18.9% WER) are ordinary known words that came out
wrong.

### 9.3 (b) FLEURS text is not everyday dictation

"Unknown" means the keyboard's own lexicon and morphology do not accept the word (harness
option `--word-info`).

| Text | Texts | Mean words | 10 words or fewer | Has digits | Has Latin | Words unknown to the keyboard | Texts with an unknown word |
| --- | --- | --- | --- | --- | --- | --- | --- |
| FLEURS test references | 726 | 18.4 (median 17, longest 51) | 10% | 19.0% | 11.2% | 6.82% | 62.7% |
| Manifest prompts without the paragraphs | 628 | 5.9 | 94% | 8.9% | 9.9% | 0.80% | 4.5% |
| Manifest prompts, all | 668 | 8.7 (median 6) | 89% | 8.7% | 9.6% | 0.86% | 6.0% |
| The owner's manual test text in the manifest (13 sentences and the 4 whole paragraphs) | 17 | 21.4 (median 13) | 6% (1 of 17) | 0% | 0% | 0.55% (2 of 364 words) | 11.8% (2 of 17) |

FLEURS sentences are encyclopaedia and news prose: long, full of foreign names, numbers and
Latin-script terms. The manifest prompts are short messages, commands and household talk.

WER on FLEURS test by properties of the reference text (`punct`, normalized):

| Bucket | Clips | Words | WER | Words right |
| --- | --- | --- | --- | --- |
| No word unknown to the keyboard | 271 | 4,809 | 25.4% | 77.2% |
| Up to 10% unknown | 257 | 4,990 | 31.8% | 71.7% |
| 10 to 20% unknown | 149 | 2,690 | 37.6% | 67.5% |
| Over 20% unknown | 49 | 860 | 44.4% | 59.7% |
| No digits in the reference | 588 | 10,609 | 30.6% | 72.6% |
| Digits in the reference | 138 | 2,740 | 34.9% | 70.0% |
| No Latin in the reference | 645 | 11,816 | 29.8% | 73.5% |
| Latin in the reference | 81 | 1,533 | 44.5% | 60.7% |
| 1 to 10 words | 72 | 630 | 39.0% | 69.2% |
| 11 to 20 words | 419 | 6,555 | 31.0% | 72.6% |
| 21 to 30 words | 186 | 4,471 | 30.1% | 72.6% |
| 31 words or more | 49 | 1,693 | 34.3% | 69.4% |
| A: up to 15 words, no digits, no Latin, every word known | 82 | 980 | 22.7% | 79.2% |
| B: over 15 words, no digits, no Latin, every word known | 131 | 2,788 | 23.9% | 78.7% |
| A and B together | 213 | 3,768 | 23.6% | 78.8% |
| C: everything else | 513 | 9,581 | 34.6% | 69.4% |

Unknown vocabulary is the strongest of these. Short FLEURS sentences are not easier: the 72
shortest are the worst length bucket. On dev, bucket A has 49 clips at 24.6% WER and bucket B
54 clips at 23.5%.

The owner's test paragraphs have no digits, no Latin words and almost no unknown words. Their
FLEURS counterpart is A and B together: 23.6% WER, 78.8% of words right. When boundary-only
differences and same-sound spellings are also forgiven (a diagnostic of what a lenient reader
might count), 82.2% of the words in those 213 clips are right.

### 9.4 (c) A corpus average hides the spread

| `punct`, normalized | FLEURS test (726 clips) | Bucket A on test (82 clips) | FLEURS dev (305 clips) |
| --- | --- | --- | --- |
| Corpus WER | 31.5% | 22.7% | 31.5% |
| Per-clip WER: median, mean | 30.0%, 31.8% | 21.8%, 22.5% | 26.9%, 31.2% |
| Clips under 10% WER | 9.5% | 28.0% | 9.5% |
| Clips under 20% WER | 25.8% | 43.9% | 31.1% |
| Clips over 50% WER | 13.2% | 4.9% | 16.1% |
| Clips with 80% of words right or more | 35.4% | 53.7% | 42.6% |
| Clips with 90% or more | 12.1% | 28.0% | 11.5% |
| Clips with 97% or more | 2.9% | 13.4% | 2.0% |
| Per-clip words right: 25th, 50th, 75th percentile | 61.5%, 74.4%, 83.3% | 67.3%, 80.0%, 91.7% | 61.9%, 76.5%, 84.0% |

The worst tenth of the test clips holds 24.4% of all errors. Without it WER would be 27.9%
(diagnostic; no clip is dropped from any result). The highest per-clip WER on test is 155.6%.
On dev one clip in which the reader restarts three times gives 38 errors alone.

With the lenient reading of section 9.3, 365 of the 726 test clips (50.3%) have at least 80% of
their words right and 152 (20.9%) have at least 90%.

**The same sentence, another recording.** 270 test sentences have two or three recordings. The
per-clip WER of one sentence differs between its recordings by 14.3 points at the median and
16.6 on average. For a third of them (32.6%) the difference is 20 points or more. Over all 343
sentences the best recording averages 25.7% WER and the worst 38.8%. So who reads, and how,
moves a sentence by about as much as the whole distance in question. 70.9% of the variance of
per-clip WER lies between sentences and the rest between recordings of one sentence.

### 9.5 Putting the owner's range next to FLEURS

On the 213 FLEURS test clips with the same kind of text as the owner's sentences (A and B),
78.8% of the words are right, and 82.2% by a lenient reading. 54.5% of those clips have 80% or
more of their words right (62.9% by a lenient reading), 22.5% have 90% or more (32.4% lenient)
and 7.5% have 97% or more. In bucket A alone a quarter of the clips have 91.7% or more. A range
of 80 to 97% on several sentences is therefore inside what FLEURS shows for comparable text. It
sits in the upper half, not above it.

### 9.6 (e) What cannot be decided without recordings

- Whether the phone path (microphone, Android audio stack, Android runtime build) recognises
  better or worse than the harness on the same speech.
- Whether the owner's voice, pace and room are easier than a typical FLEURS recording. The
  spread between recordings of one sentence says such an effect can be 15 points or more.
- How the owner's sentences would score with this scorer. 80 to 97% is a count by eye.
- Whether accuracy on everyday text really is as good as bucket A suggests. Bucket A is still
  FLEURS: read speech that the model may have seen in training.
- How the model does on speakers who are not in FLEURS, on women's voices (FLEURS Nepali labels
  every row male), on accents, on noise, on real pauses and hesitation.

### 9.7 Conclusion

**Supported by measurement:**

- The FLEURS score is computed correctly, and the earlier 34% is the same output under rules
  that count digit script.
- FLEURS text is much harder for this keyboard than everyday text, and WER on FLEURS rises with
  the share of unknown words, from 25.4% to 44.4%.
- On FLEURS clips of everyday-like text, 79% of the words are right and the upper half of the
  clips lies in the range the owner saw.
- WER overstates "words wrong" by 3.5 points here because of insertions.
- One sentence can differ by 15 points or more between two recordings.

**Plausible, not measured:**

- The owner counted leniently (boundaries, spelling variants, digits). Worth up to about 3 to 4
  points of words right on comparable clips.
- The owner's voice and conditions suit the model better than the FLEURS average.
- The few sentences tried were not a random sample of what people dictate.
- The phone path performs like the harness path.

**Ruled out:**

- A scoring bug that inflates FLEURS WER. None in 14,560 alignments checked automatically and
  48 utterances read by hand.
- Punctuation or Unicode handling as the cause. The headline profile already removes both, and
  the dataset column's leftover `।` changes nothing once punctuation is removed.
- A difference in our pipeline code between harness and phone after the audio samples, apart
  from the ones listed in section 4 (runtime build, personal dictionary, existing text).
  Differences before the samples are not ruled out.
- The live, segmented path losing accuracy against whole-clip decoding on this data (+0.04
  points on test).
- "FLEURS audio is unfamiliar to the model." It is in the training data. If anything FLEURS
  flatters the acoustic model.

In one sentence: the FLEURS number is right for FLEURS, FLEURS asks for much harder text than
everyday dictation and is scored more strictly than an eye counts, and the owner's observations
fit the better half of comparable FLEURS clips. Neither figure is the accuracy of everyday
voice typing. That number does not exist until the manifest is recorded.

## 10. Bottlenecks

The 4,204 word errors that remain on FLEURS test at `punct` (3,275 substituted, 456 deleted, 473
inserted), attributed to the SPEC-BENCH 11 list. Classes overlap.

| Bottleneck | Evidence on FLEURS test | Size |
| --- | --- | --- |
| Acoustic recognition | 2,525 errors (60%, 18.9% WER) remain when every class of section 9.2 is set aside: errors on words the keyboard knows, with no digit, Latin, boundary or same-sound explanation. 1,125 substitutions are a real word for another real word. The first word of a clip is right in 67.2% of clips, the last in 89.0% | The largest |
| Vocabulary limitations | 744 errors (17.7%) on reference words the keyboard does not know. 267 (6.4%) on number form. 162 (3.9%) on Latin-script words. The tokenizer cannot spell 39 reference words at all (`.` and `:` inside numbers, `$`, `~`, `ğ`, fractions): 39 errors, 0.29 points. It also cannot write `।`, `?`, `,`, ZWJ, ZWNJ or ASCII digits | Second |
| Audio preprocessing | Kotlin features against numpy: 4.8e-7. Upstream JavaScript to Kotlin `raw`: +4 errors (+0.03 points, interval -0.28 to +0.35) | None measurable on files |
| Decoder | Greedy to lexicon decoder: -245 errors (-1.84 points). Still 741 substitutions where the reference word is in the word list and the output is not a word (1,093 at `raw`) | Gain measured. Headroom not measured: the harness exports no alternatives, so there is no best-of-beam oracle |
| Sentence segmentation | Whole clip to live: +5 errors (+0.04 points). The 697 one-segment clips: 31.78% to 31.70%. The 23 clips with a forced split: 31.56% to 32.92% (+11 errors). The 6 clips split at a pause: +3 errors. On dev +15 errors, 12 of them in the 12 clips with several segments | Near zero on test, visible on dev. Barely tested: 29 of 726 clips have more than one segment |
| Word-boundary detection | 425 errors (10.1%) are boundaries only: 3.18 points. 108 missed boundaries (joins) and 109 spurious ones (splits). Boundary accuracy 97.12%. The boundary rules remove 18 errors, the text stage's joining 3 | Third |
| Nepali grammatical correction | Removes 36 errors net. 5 to 11 harmful edits in 109. It cannot repair a real word that replaced another. 241 errors (5.7%) are same-sound spellings, the kind only a text layer can repair | A small gain. Its ceiling on this data is a few hundred errors |
| Microphone capture | NOT_MEASURED | Unknown |

What the harness-against-phone audit leaves untested for microphone capture: the microphone
itself and its distance, the `VOICE_RECOGNITION` audio source and any processing the device
applies behind it, how the device reaches 16 kHz, input gain and clipping, the delay before
`AudioRecord` delivers the first samples (which decides whether the first word is heard at all),
Bluetooth and wired headsets, real room noise, and the Android build of ONNX Runtime.

Oracles that were cheap: boundaries free (28.31%), unspellable words free (31.20%), every class
of section 9.2 free (18.9%). Not available: a best-of-beam oracle and a perfect-segmentation
oracle beyond the whole-clip `decoder` stage.

## 11. What was tuned on which split

| What | Chosen on | Test use |
| --- | --- | --- |
| Decoder weights, speech detector, segmentation (ASR work) | FLEURS dev | Reported only. One disclosure in `shrota-asr-accuracy.md`: a detector weakness was first noticed on a test subset |
| Text stage rules (text work) | The author's own corpus and the grammar reference | According to `VOICE_TEXT_PROCESSING.md`, the reference text of FLEURS dev and test was used read-only, as clean text, to count harmful edits. So the test sentences were seen as text before this benchmark, not as recogniser output |
| `firstPersonOwnClause` | FLEURS dev (1 clip), frozen before test text-stage numbers were read | Measured once: 0 clips change |
| "Ranked targets only" for the corrector | FLEURS dev, rejected | Never run |
| Question rule `asksInFinalClause` (commit `6ab4953d`) | Written after reading the 9 wrong `?` of FLEURS dev (4) and test (5) in the first measurement | Not held out. Test was seen before the rule existed, so the 0 wrong `?` after the change is a fit to known cases, not a test result (section 8.1) |
| Scorer rules | Fixed at normalisation 1.0.0 before these runs | The interval fix in 1.3.1 changes no score |
| Edit judgements in section 7.2 | Read on test after the freeze | No code change followed. The proposals in 7.5 are therefore not held out any more |

No clip was dropped from any split, anywhere.

## 12. Regression infrastructure

- **Baselines:** `benchmarks/voice/baselines/fleurs-dev.json` and `fleurs-test.json`, pinned
  with `voice_regression.py pin`. A baseline holds the identity of the scored set (references,
  rules, clip count per stage, word list) and 58 metrics with tolerances. The tolerance is a
  quarter of the half-width of the 95% interval, at least 0.2 points.
- **History:** `benchmarks/voice/history/fleurs-dev.jsonl` and `fleurs-test.jsonl`, appended
  with the explicit flag, with the commit, the model SHA-256 and the machine. Each file has two
  lines: the first measurement at `7160f707` and the final code at `b2ad3ae9`. Between them only
  the strict figures of `punct` differ. The baselines are pinned to the second.
- **Reports:** `benchmarks/voice/results/` holds the scorer's Markdown and a summary JSON for
  dev, test and the samples. The full JSON for test is 346 KB, so it is not committed. The
  summary JSON (`--summary-json-out`, 73 KB) keeps every number and drops only the lists of
  examples. The regression check accepts it like the full report.
- **Hypothesis files are not committed.** They contain the FLEURS sentences.
- **The CI job that would produce hypotheses stays a placeholder.** The harness needs only JDK
  17, `kotlinc` 2.x and `curl`, and it ran end to end through `benchmarks/shrota/run.sh` on the
  Raspberry Pi. It has never run on a GitHub runner, where it would also have to install
  `kotlinc`, download FLEURS with checksums, and run the upstream reference from a clone. An
  untested workflow job is worse than an honest placeholder. The manual procedure is in
  `benchmarks/voice/README.md`, section "The FLEURS run, by hand".
- **Word list.** The spelling proxies and the baselines use a 193,530-line export of the
  keyboard's lexicon (the 193,423 words of `akshar_ne_v1.akd` plus 107 core words; SHA-256
  `81efa5a4...`). The export was made outside the repository by the ASR work and no repository
  command produces it yet. WER, CER, boundaries, capture and punctuation do not depend on it.
  The regression check refuses another list.

## 13. Limitations

- FLEURS is in the model's training data. Splits are not named. All FLEURS figures are
  optimistic.
- FLEURS Nepali documents no speaker count and labels every row male. The intervals describe
  sampling of sentences. They say nothing about other speakers.
- FLEURS is read prose, one sentence per clip, recorded cleanly. It has almost no pauses,
  questions or exclamations.
- FLEURS references have inconsistent spelling and some misspellings (`अत्याधिक`, `प्रतिकात्मक`),
  and keep parenthesised English that a reader may or may not say.
- The harness is not a phone: no microphone, no Android audio stack, a different native build
  of the runtime, faster than real time, an empty text field, no personal dictionary.
- A developer utility for phones now exists (Akshar Voice Bench, debug builds only,
  `docs/development/VOICE_BENCH_UTILITY.md`). It has been compiled and unit tested on the
  Raspberry Pi. It has not been run on a device. It produced none of the numbers here, and the
  Android column stays NOT_MEASURED until someone runs it on a phone.
- Timings are from a shared Raspberry Pi. They are not Android numbers and not idle-machine
  numbers.
- The edit judgements in section 7.2 are one reader's. Grammatical correctness of the output
  has not been rated by people.
- The tightening in section 7.5 changed nothing on test, so it has no held-out evidence.
- The question rule of section 8.1 was designed on the FLEURS failures of both splits. It has
  no held-out FLEURS evidence, and its recall on real spoken questions is not measured.
- Stage `punct` at the final code comes from a replay of the text stage on stored segments, not
  from a second run over the audio. Every other stage was compared and is byte-identical. The
  timings are those of the `7160f707` run and were not measured again.
- The discounts in section 9.2 are upper bounds and overlap. They are diagnostics.
- "Unknown to the keyboard" depends on the bundled lexicon. A personal dictionary changes it.
- There is no best-of-beam oracle, so the decoder's remaining headroom is not known.
- Nine sample clips are too few for any conclusion.
- The spelling proxies depend on a word list that is not yet reproducible from the repository.

## 14. Tests that need human recordings or a phone

Human recordings (any microphone), scored with this scorer:

1. The 668 manifest prompts, by several speakers, with the protocol in
   `benchmarks/voice/recording/`. This gives the first real-world WER, the per-category
   breakdown, proper-noun and code-switching recall, and the `normalized+variants` view.
2. The owner's four manual test paragraphs (17 prompts in the manifest's `dev` split: 13
   sentences and the 4 whole paragraphs), recorded again and scored. This is the only way to
   put the 80 to 97% observation on the same scale as FLEURS.
3. Question, exclamation and paragraph prompts with natural pauses, for `?`, `!`, `,` and for
   sentence ends found by pauses. This is the only way to measure the recall of the question
   rule of section 8.1, and its precision on sentences it was not written on.
4. Women and men, several regions, several speaking speeds, for a speaker count and a
   between-speaker spread.
5. Human rating of grammatical correctness on a fixed random sample (procedure in
   `benchmarks/voice/README.md`).

A phone. The developer utility Akshar Voice Bench (debug builds,
`docs/development/VOICE_BENCH_UTILITY.md`) was built for items 6 to 8 and exports files this
scorer reads. It has not been run on a device yet, so none of these has a number:

6. The same recordings played or spoken into the phone and committed by the keyboard, to
   compare the phone path with the harness on identical speech.
7. First-word and last-word capture with speech that starts at the tap, on a cold and a warm
   model.
8. Microphone startup latency, time from end of speech to committed text, real-time factor,
   memory, battery and heat, on at least one low-end and one mid-range device.
9. Quiet and noisy rooms, a headset, a Bluetooth microphone.
10. Dictation that continues existing text, and a phone that has a personal dictionary.

## 15. Reproducing

```bash
# Hypotheses for every stage (about 17 minutes for test on a Raspberry Pi 5)
benchmarks/shrota/run.sh --dataset fleurs:<fleurs>:test --threads 2 --no-previews \
  --upstream-hyp <out>/upstream-test.jsonl --text-stage shrotabench.ShrotaBenchAksharTextStage \
  --hyp-out <out>/fleurs-test.jsonl --run-info <out>/fleurs-test.run.json

# Score, check against the baseline
python3 -B benchmarks/voice/tools/voice_score.py score <out>/fleurs-test.jsonl \
  --run-info <out>/fleurs-test.run.json --lexicon <cache>/lexicon.tsv \
  --json-out <out>/fleurs-test.json --markdown-out <out>/fleurs-test.md
python3 -B benchmarks/voice/tools/voice_regression.py check <out>/fleurs-test.json \
  --baseline benchmarks/voice/baselines/fleurs-test.json

# The text stage alone at a later commit, on the stored segments (stage punct of this report:
# only stages.punct of the result was joined onto the first file, so its timings stay)
benchmarks/shrota/run.sh --text-stage shrotabench.ShrotaBenchAksharTextStage \
  --replay-hyp <out>/fleurs-test.jsonl --hyp-out <out>/fleurs-test.replayed.jsonl

# The text stage again without audio, one rule family off, and the edit analysis
benchmarks/shrota/run.sh --text-stage shrotabench.ShrotaBenchAksharTextStage \
  --replay-hyp <out>/fleurs-test.jsonl --text-options off=joining --hyp-out <out>/off-joining.jsonl
python3 -B benchmarks/voice/tools/voice_stage_edits.py <out>/fleurs-test.jsonl --from live \
  --to grammar --without joining=<out>/off-joining.jsonl --tsv-out <out>/edits.tsv

# Gap analysis
python3 -B benchmarks/voice/tools/voice_gap_analysis.py words <out>/fleurs-test.jsonl \
  --manifest benchmarks/voice/manifests/akshar-realworld-v0.1.0.jsonl --out <out>/words.txt
benchmarks/shrota/run.sh --word-info <out>/words.txt --word-info-out <out>/word-info.tsv
python3 -B benchmarks/voice/tools/voice_gap_analysis.py analyse <out>/fleurs-test.jsonl \
  --stage punct --word-info <out>/word-info.tsv \
  --manifest benchmarks/voice/manifests/akshar-realworld-v0.1.0.jsonl --json-out <out>/gap.json
```

Related reports: `shrota-asr-accuracy.md` (capture, segmentation, decoder, the parity table with
line numbers), `docs/architecture/VOICE_TEXT_PROCESSING.md` (the text stage and its evaluation
on clean text), `shrota-android-evaluation.md` (the device protocol).
