# Spoken Nepali numbers: what the recognizer writes, and what a decoder change gains

Every number here was measured on a **Raspberry Pi 5 (4 cores, 8 GB), desktop JVM 17.0.21.1, kotlinc
2.3.20 output, 2 inference threads**. None is an Android number: on-device accuracy and speed are
`NOT_MEASURED`. Tools, splits and how to run: [`benchmarks/numbers/README.md`](../numbers/README.md).

## 1. Summary

- **The dataset** is 1,115 real recordings (0.56 hours, the numbers 0 to 100, about six estimated
  voices) plus 16,162 augmented copies and 3,997 sequences made from them. It is split by recording
  take, so every copy and every sequence is on the side of its recording: `dev` for tuning, `test`
  read once for the final table.
- **Before any change** the keyboard's recognizer wrote the right number for 47.93% of the `dev`
  recordings and 50.82% of the `test` recordings (committed text). Most failures are not a wrong
  number but no number at all: the model writes digits glued to letters (`ए१`, `पचा०`).
- **After the decoder change** (two weights in the lexicon decoder, model weights untouched):
  62.52% on `dev`, 62.17% on `test` recordings (+11.35 points on unseen takes); augmented sample
  `test` 52.59% to 63.65%; sequences `test` 22.19% to 30.79%.
- **Ordinary speech is not hurt:** FLEURS dev word error rate of the decoder 32.98% to 32.92%, neither
  half worse; decode time 0.2443 to 0.2245 ms per second of audio.
- **The text stage and the number engine change no value.** Writing dictated numbers in digits gained
  no accuracy on either set, so the default stays "as spoken" (section 6).
- **Word error rate** against the engine's spelling stays very high (90.88% on `test` recordings
  after) because the model writes digits and other spellings; it is reported separately and is not
  the measure to read.
- **Fine-tuning the acoustic model on this set was investigated and not done** (section 8).
- **Follow-up (section 10):** with a language model pack the number weights stay off, because every
  bonus costs words on one half of FLEURS dev; the model alone writes the right number for 58.78% of
  the `dev` recordings. A rule that keeps a number only when no other number comes close removes
  most of the added wrong numbers (71 to 57) for 2.76 points; it is available and off.

## 2. The dataset

Source: <https://huggingface.co/datasets/Bibek1129/nepali-number-speech-to-text>, revision `c4f54cae`,
one parquet of 771,769,183 bytes. All 21,274 clips decode (0 errors).

| Class | Clips | Hours | Clip length | What it is |
| --- | --- | --- | --- | --- |
| Recordings | 1,115 | 0.558 | 1.801 s each (7 clips 1.825 s) | one number per clip, file `<take>_<number>.mp3` |
| Augmented copies | 16,162 | 7.604 | 1.18 to 2.52 s | 13 to 16 copies of every recording, `<take>_<number>_augmented_<k>.mp3` |
| Sequences | 3,997 | 11.31 | 2.4 to 19.5 s | 2 to 10 numbers in a row (24,037 numbers), `sequence_<id>.mp3` |

- **Coverage.** The numbers 0 to 100, every value, nothing else: no number above 100, no decimal,
  fraction, ordinal, date, time, amount or phone number. Transcripts are Devanagari digit strings
  (`२५`), so the dataset does not say which word was spoken (`शून्य` or `सुन्ना`, `सय` or `एक सय`).
- **Takes.** 11 takes of every number (takes 0 to 10), 15 of the number 0 (takes 11 to 14 hold that one
  clip each).
- **Speakers.** Not stated anywhere. Estimated from pitch and spectral centroid per take: about six
  voices (take 0 at 118 Hz; take 1 at 182 Hz; takes 2, 4, 5 at 136 to 144 Hz; take 3 at 250 Hz with a
  much brighter spectrum; takes 6 to 9 at 216 to 219 Hz; take 10 at 235 Hz). This is a signal estimate,
  not a fact about people.
- **Audio.** MP3: 48 kHz mono 64 kb/s, 48 kHz stereo 128 kb/s, and 44.1 kHz stereo 128 kb/s (take 1).
  Recordings are padded with digital silence to a fixed length; the speech takes 0.6 to 1.2 s and
  starts 0.0 to 0.7 s into the clip.
- **Augmentation (estimated by comparing each copy with its recording).** Speed change, with length
  and pitch moving together, in 82.7% of the copies (58.4% also with a level change); time stretch
  6.8%; level only 4.8%; no change these measures can see 2.2%; added noise about 1.8%. Length ratio
  0.67 to 1.33, level within 5 dB, pitch ratio 0.76 to 1.50 (1st to 99th percentile). The copy number
  does not tell the kind of change.
- **Sequences are not recordings of someone counting.** Each is a concatenation of single clips, laid
  end to end with small overlaps: of 24,037 pieces, 22,449 were traced to an augmented copy and 1,517
  to a recording (normalised cross-correlation, median 0.998); 71 have no confident source. A sequence
  mixes up to nine takes; only 46 use one.

### What the licence tag covers, and what is unknown

The dataset card is metadata only: `license: apache-2.0`, the column names and the row count. It has
no description, no author statement, no speaker list and no word about consent or recording method.

- **Covered by the tag:** the uploader grants use, change and redistribution of the files under
  Apache-2.0, which includes use for development, benchmarking and training.
- **Not known:** who the speakers are, whether there is more than the uploader, whether they agreed
  to publication or to training, whether the uploader holds the rights that the tag grants, and how the
  augmented copies and sequences were made.
- **Therefore:** the audio and its transcripts stay outside the repository and outside the app
  (they live in one folder on the benchmark machine); this report holds aggregate results and the
  recognizer's own output for a few `dev` clips, never audio. Publishing a derived model or the audio
  is a decision for the owner, after asking the uploader.

## 3. Splits

Fixed before any recognizer output was looked at, written once, hashed (`SHA256SUMS` next to the
split tables). A take is the unit and estimated voices are kept on one side.

| Set | dev | test |
| --- | --- | --- |
| Takes | 2, 3, 4, 5, 10, 13, 14 | 0, 1, 6, 7, 8, 9, 11, 12 |
| Recordings (`orig`) | 507 | 608 |
| Augmented copies, all (`augall`, not decoded) | 7,365 | 8,797 |
| Augmented copies 0 to 3 of each recording (`aug4`) | 2,028 | 2,432 |
| Sequences whose every piece is from that side (`seq`) | 156 | 302 |

3,539 sequences mix both sides or have a piece without a source and are excluded. Every augmented
copy is in the split of its recording. `test` was decoded once, for the table in section 7, after
every choice had been made on `dev`.

## 4. What is measured

- **Exact numerical accuracy**: the output reads as exactly the spoken number (for a sequence: all
  of them, in order). `पच्चीस`, `पच्चिस` and `२५` are all right for 25. Read with the number engine.
- **Word error rate**, separately, against the engine's spelling of each number, because the dataset
  has no word transcripts. The recognizer writes many numbers in digits and `बिस` where the reference
  has `बीस`; this measure counts all of that as errors. "Spelling folded" reads both sides' number
  words as values first. Neither is a fair word error rate; exact numerical accuracy is the measure
  to read.
- Three places: **raw** (greedy output of the model on the whole clip), **live** (the recognizer as
  the keyboard runs it: segmenter and lexicon decoder), **committed** (after the text stage).

## 5. Before any change (`dev`)

The pipeline at commit `dd137b0a`, frozen in its own jars before the work started.

| Set | Place | Clips | Exact numerical accuracy % | WER % | WER, spelling folded % | Wrong number | Split or merged | Not a number | Empty |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Recordings | raw | 507 | 44.77 | 98.63 | 90.62 | 49 | 4 | 226 | 1 |
| Recordings | live | 507 | 47.93 | 99.41 | 90.82 | 52 | 2 | 209 | 1 |
| Recordings | committed | 507 | 47.93 | 96.29 | 90.62 | 52 | 2 | 209 | 1 |
| Augmented copies (4 per recording) | raw | 2028 | 44.03 | 96.04 | 86.57 | 136 | 17 | 978 | 4 |
| Augmented copies (4 per recording) | live | 2028 | 48.08 | 95.56 | 85.40 | 151 | 20 | 878 | 4 |
| Augmented copies (4 per recording) | committed | 2028 | 48.27 | 91.55 | 84.91 | 151 | 16 | 878 | 4 |
| Sequences | raw | 156 | 17.31 | 83.33 | 69.63 | 7 | 1 | 121 | 0 |
| Sequences | live | 156 | 21.79 | 82.65 | 70.55 | 9 | 2 | 111 | 0 |
| Sequences | committed | 156 | 22.44 | 77.40 | 69.63 | 10 | 1 | 110 | 0 |

What goes wrong, on the 507 `dev` recordings, live output: 243 right (108 of them written in digits
by the model itself), 52 a different number, 2 right letters with wrong word boundaries, 209 not a
number, 1 empty.

- **The model writes digits, and half-digits.** Its vocabulary has the ten Devanagari digits and it
  was evidently trained on text with numbers in digits. It writes `४५` for `पैँतालीस`, and often half of
  each: `ए१` (एघार, 4 of 5 takes), `सो६` (सोह्र), `४या६` (छयालीस), `पचा०` (पचास), `स७ासी` (सतासी).
- **Compounds come apart:** `एक ३०` for 31, `एक ४०` for 41, `ती राशि` for 83.
- **Near words win:** `साथी` for `साठी` (60), `पेरिस` for `तेइस`, `निराश` for `उनान्सय`.
- **By size:** 0 to 9: 63.5% right; 10 to 99: 46.2%; 100 (5 clips, spoken `सय`): 40.0%.
- **The segmenter** makes exactly one segment of 506 of 507 short clips and never a forced split;
  one clip gives no output at all, raw or live. Of the 156 sequence clips 125 stay one segment, 30
  become two and 1 three. The short clips are not lost by the speech detector.

## 6. The text stage and the number engine (`dev` recordings)

The same live output replayed through the keyboard's text stage with each setting:

| Text stage | Exact numerical accuracy % | Written as a plain digit string | Outputs that differ from "as spoken" |
| --- | --- | --- | --- |
| As spoken (shipped default), number guard on | 47.93 | 108 of 507 | |
| Number guard off (`off=protectNumbers`) | 47.93 | 108 | 0 |
| Digits where clearly a number | 47.93 | 108 | 0 |
| Always digits | 47.93 | 233 | 125 |

- The engine never changes a value, so accuracy is the same in every style. A bare number word is
  not "clearly a number" by the engine's rules, so the middle style changes nothing here.
- "Always digits" turns 125 more outputs into digits; 10 right answers stay words (`एक`, `छ`).
- The guard changes nothing on these clips: the corrector did not turn any of these number words
  into another word. It is a guard for number words the lexicon does not list.

### The three styles on ordinary speech (FLEURS `dev`, 305 clips)

The number set has bare numbers only, so the styles were also run on FLEURS `dev`: read sentences,
some with numbers in them. Shipped decoder, committed text, scored with `benchmarks/voice/tools/voice_score.py`
(normalized word error rate; the references write numbers the way FLEURS does, mostly in words).

| Dictated numbers | WER % | WER % without number references | Clips whose text changes |
| --- | --- | --- | --- |
| As spoken (default) | 31.48 | 29.43 | |
| Digits where clearly a number | 31.50 | 29.48 | 3 of 305 |
| Always digits | 31.85 | 29.87 | 36 of 305 |

- "Digits where clearly a number" changed three clips. Two are right as text (`छ माइल` became
  `६ माइल`) and still count as errors because the reference has the word. One is wrong:
  `उन्नाइस सय उन्नासी` became `१९०० उन्नासी`, because the engine does not read the spelling `उन्नासी`
  as 79 and so closes the number after `सय`.
- "Always digits" rewrites 36 clips; against word references every such rewrite is an error, so the
  0.37 point rise says how often it fires, not that the digits are wrong.
- **Default chosen: as spoken.** It changes no dictated text, it cannot produce a wrong value, and the
  measurement shows no accuracy to gain from either digit style: on bare numbers all three styles
  score the same, and on sentences the one conversion that went wrong came from a spelling the
  engine does not know. Digits stay one tap away as a setting.

## 7. Decoder: two number weights

`ShrotaDecoderConfig.numberWordBonus` (score per character of a number word) and
`mixedDigitPenalty` (score removed where a digit is glued to Devanagari letters against writing
practice), both through the shared number engine. Tuned on stored acoustic output of `dev`, so each
setting takes seconds.

| Setting | `dev` recordings, exact numerical accuracy % | FLEURS dev WER % | FLEURS dev words right before, wrong now / wrong before, right now |
| --- | --- | --- | --- |
| before (both 0) | 47.93 | 32.98 | |
| penalty 4 | 56.02 | 32.98 | 0 / 3 |
| penalty 8 | 56.02 | 32.98 | 0 / 3 |
| bonus 0.2 | 52.47 | 32.92 | 1 / 6 |
| bonus 0.4 | 54.83 | 32.92 | 2 / 7 |
| bonus 0.6 | 56.21 | 33.01 | 3 / 9 |
| bonus 0.8 | 57.00 | 33.03 | 5 / 12 |
| bonus 1.0 | 56.21 | 33.05 | 5 / 13 |
| penalty 4, bonus 0.2 | 60.16 | 32.92 | 1 / 9 |
| **penalty 4, bonus 0.4 (chosen)** | **62.52** | **32.92** | 2 / 10 |
| penalty 4, bonus 0.6 | 63.71 | 33.01 | 3 / 12 |
| penalty 4, bonus 0.8 | 63.51 | 33.03 | 5 / 15 |
| penalty 8, bonus 0.6 | 63.91 | 33.01 | 3 / 12 |

Rule for the choice, fixed before looking at `test`: the largest gain on the `dev` recordings among
settings that do not raise the FLEURS dev word error rate, on the whole split or on either half.
FLEURS dev halves for the chosen setting: A 31.79% to 31.79%, B 34.23% to 34.11%. A bonus of 0.6 and
more starts to insert number words into ordinary speech (insertions 171 to 179 and up).

### Before and after, `dev` and `test`

Committed text (what the keyboard would insert), shipped settings. `test` was decoded once, after
the setting was fixed.

| Set | Split | Clips | Exact numerical accuracy % before | after | WER % before | after | Not a number before | after | Wrong number before | after |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Recordings | dev | 507 | 47.93 | 62.52 | 96.29 | 91.99 | 209 | 116 | 52 | 71 |
| Recordings | test | 608 | 50.82 | 62.17 | 96.91 | 90.88 | 247 | 162 | 49 | 66 |
| Augmented copies (4 per recording) | dev | 2028 | 48.27 | 62.52 | 91.55 | 85.25 | 878 | 541 | 151 | 204 |
| Augmented copies (4 per recording) | test | 2432 | 52.59 | 63.65 | 90.11 | 84.93 | 971 | 631 | 158 | 230 |
| Sequences | dev | 156 | 22.44 | 36.54 | 77.40 | 69.63 | 110 | 81 | 10 | 16 |
| Sequences | test | 302 | 22.19 | 30.79 | 76.57 | 71.49 | 220 | 177 | 13 | 29 |

Raw model output does not change (the weights are the same): exact numerical accuracy orig dev 44.77%, orig test 48.36%, aug4 dev 44.03%, aug4 test 48.40%, seq dev 17.31%, seq test 19.87%.

By size, committed text, `test` recordings before and after:
- 0-9 (62 clips): 58.06% to 70.97%
- 10-99 (540 clips): 49.63% to 60.74%
- 100-999 (6 clips): 83.33% to 100.00%

The segmenter on `test`: all 608 recordings and all 2,432 augmented copies make exactly one segment,
no forced split, no empty output. Of the 302 sequences 238 stay one segment, 54 become two, 8 three
and 2 four. By take on the `test` recordings, before to after: take 0 (the lowest voice, about
118 Hz) 38.6% to 45.5%, take 1 55.4% to 68.3%, take 6 51.5% to 70.3%, take 7 65.3% to 74.3%, take 8
53.5% to 64.4%, take 9 41.6% to 51.5%; takes 11 and 12 are one clip each (zero), wrong both times.

More wrong numbers after the change (49 to 66 on `test` recordings) is the price of fewer
non-numbers (247 to 162): an output that was letters and digits mixed is now a number word, and
sometimes the neighbouring one.

## 8. Can the dataset improve the acoustic model? (investigated, nothing trained)

No training was started, the shipped weights were not touched, no compute was bought.

- **How much speech there is.** 0.56 hours of recordings, about six estimated voices, 101 different
  utterances, each a single word or two. The 7.6 hours of copies and 11.3 hours of sequences are the
  same 0.56 hours again, changed in speed and level and glued together: they add no speaker and no
  word.
- **What the model is.** Shrota Tiny v9, 27.65 million parameters, shipped as an int8 ONNX file. The
  repository holds no float checkpoint, no training code and no training configuration; fine-tuning
  needs all three from the model's author.
- **What the transcripts would teach.** They are digit strings. Training on them as they are pushes
  the model further towards writing digits and half-digits, the failure measured above. For words,
  the transcripts would have to be rewritten with the number engine, and the dataset does not say
  which word was spoken for 0 and 100.
- **How it would bias the model.** Isolated words in 1.8 s clips with silence around them, six voices,
  speed-changed copies with pitch from 0.76 to 1.50 of the original. A model tuned on that alone is
  likely to hear numbers in short ordinary utterances and to learn the augmentation's artefacts. It
  would have to be mixed into a much larger amount of ordinary Nepali speech with known rights, at a
  low learning rate. None of this was measured.
- **Hardware and time.** Not on this machine: a Raspberry Pi 5 has no GPU and 8 GB of memory. A
  machine with a GPU would be needed; the cost was not measured or estimated here.
- **How a result would be validated.** Train on the `dev` takes only and report on the `test` takes
  of this benchmark (recordings, not copies), with FLEURS dev and test for ordinary speech, and on a
  phone. Training on all takes leaves nothing clean to test on. With three estimated voices in `dev`
  (0.25 hours of recordings), the training set is very small.
- **Rights.** The audio: Apache-2.0 tag, speakers and consent unknown (section 2). The model: when
  this was written, the Shrota Model License 1.0 allowed shipping the unmodified files and did not
  allow redistributing fine-tuned weights. (Update 2026-12-25: the model files are under CC BY 4.0
  since 2026-12-23. Fine-tuned weights may be redistributed with credit and a statement of the
  change. The rights in the audio are unchanged, and the owner has decided not to fine-tune at this
  stage.)
- **Assessment.** The decoder change above gains 11.35 points on unseen takes without touching
  the weights. Fine-tuning on this set alone is not recommended; it becomes worth a trial only with the
  author's training setup, rewritten transcripts, and ordinary speech to mix in.

## 9. Limits

- 101 different numbers, about six voices, read in isolation, and the augmented copies are the same
  recordings. This is a benchmark for bare numbers from 0 to 100, not for numbers in sentences, large
  numbers, amounts, dates, times or phone numbers; the engine handles those, the recognizer was not
  measured on them.
- The reference words are the engine's spellings. Where the engine's canonical spelling is not what a
  native writer prefers, the word error rate moves; exact numerical accuracy does not.
- The engine does not read every spelling the recognizer writes. On the 507 `dev` recordings 10 outputs
  after the change (13 before) are spellings a reader would probably take as the right number and
  the engine counts as "not a number": `छ्यासी` (86), `छत्तर` and `छ्यात्तर` (76), `सैँतालिस` (47),
  `सरसठी` (67), `पैसाठी` (65), `सुन्न` (0). The same holds for `उन्नासी` (79), `एक्कासी` (81) and
  `छ्यानब्बे` (96). Which of these the engine should accept is a question for a native reviewer; the
  list was not changed for sections 5 to 8, so that every table there uses one engine. Two of them
  are read since the follow-up (section 10.4).
- Voices were separated by a signal estimate. If two takes on different sides are the same person,
  `test` is easier than a new voice would be.
- The two decoder weights were chosen without a language model. With one they were measured in the
  follow-up and stay off (section 10.1).
- Desktop JVM numbers. `NOT_MEASURED` on Android.

## 10. Follow-up: a language model, the wrong numbers, spellings

Same machine and runtime as above (Raspberry Pi 5, desktop JVM 17.0.21.1; Android `NOT_MEASURED`).
Everything in 10.1 to 10.4 is `dev` only. The engine reads two more spellings since 10.4, so the
`dev` recordings read 48.32% before and 62.72% after here (47.93% and 62.52% in section 7); no
recognizer output changed.

### 10.1 The number settings with a language model

With a model pack installed the decoder runs `ShrotaDecoderConfig.LANGUAGE_MODEL`, where both number
settings are 0. Measured on stored acoustic output with the final model files; the text scored is
the decoder's output before the text stage (for the two rows without a model the committed text of
section 7 scores the same on the recordings and one sequence better: 22.44% and 36.54%).
Model `ne-open-sa-3g-p1e-6g` (2,483,130 B, 94,301 words):

| Decoder | Recordings `dev` (507): right % | right | wrong number | not a number | Sequences `dev` (156): right % | wrong number | FLEURS dev WER % half A | half B | all |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| no model, settings 0 | 48.32 | 245 | 52 | 207 | 21.79 | 9 | 31.79 | 34.23 | 32.98 |
| no model, bonus 0.4, penalty 4 (shipped) | 62.72 | 318 | 71 | 115 | 35.90 | 16 | 31.79 | 34.11 | 32.92 |
| **model, settings 0 (kept)** | **58.78** | 298 | 83 | 123 | **24.36** | 15 | **30.12** | **32.21** | **31.13** |
| model, penalty 4 only | 58.97 | 299 | 85 | 120 | 25.00 | 16 | 30.12 | 32.21 | 31.13 |
| model, bonus 0.2, penalty 4 | 61.93 | 314 | 86 | 105 | 30.13 | 20 | 30.00 | 32.53 | 31.23 |
| model, bonus 0.4, penalty 0 | 63.51 | 322 | 83 | 99 | 34.62 | 22 | 30.04 | 32.37 | 31.17 |
| model, bonus 0.4, penalty 4 | 63.51 | 322 | 85 | 97 | 34.62 | 22 | 30.04 | 32.37 | 31.17 |
| model, bonus 0.6, penalty 4 | 64.50 | 327 | 88 | 89 | 35.26 | 25 | 30.08 | 32.37 | 31.19 |
| model, bonus 0.8, penalty 4 | 64.50 | 327 | 91 | 86 | 36.54 | 24 | 30.15 | 32.37 | 31.23 |

One recording is empty in every row. Penalty 2 and 8 with bonus 0.4 give the same counts as penalty 4.
FLEURS dev substitutions / deletions / insertions: 1239 / 256 / 129 with the model alone, 1240 / 255 /
129 with the penalty only, 1236 / 255 / 135 at bonus 0.4, 140 insertions at bonus 0.8. Model
`ne-open-sa-3g` (the unpruned one) gives the same picture: alone 58.78% (83 wrong), bonus 0.4 and
penalty 4 63.71% (85 wrong), bonus 0.8 64.89% to 65.09%; FLEURS dev 30.19 / 32.21 / 31.17 alone and
30.15 / 32.37 with bonus 0.4.

- **Choice.** The rule was: best on the number `dev` split with no loss on either FLEURS dev half.
  Every bonus above 0 raises half B (32.21% to 32.37% and more), so no bonus qualifies and
  `LANGUAGE_MODEL` keeps both settings at 0. The penalty alone qualifies on FLEURS but gains one
  recording for two more wrong numbers, so it stays 0 as well.
- **What the loss on half B is.** At bonus 0.4 it is about 4 words: two digit strings
  rewritten in words (`१९५००` to `१९ हजार ५००`), `दुईजना` to `दुई जना` where the reference writes one
  word, and one merge. Half A gains (`ती` to `तीन` where `तीन` was said, `३` to `तीन`).
- **What keeping 0 costs.** With a pack installed the keyboard writes the right number for 58.78% of
  the `dev` recordings and 24.36% of the sequences, against 62.72% and 35.90% for the shipped
  no-model decoder. A bonus of 0.4 with the model would give 63.51% and 34.62% with the same count of
  wrong numbers on recordings (83) and 7 more on sequences (15 to 22).
- **Does the model itself write numbers better or worse than no model?** Better than no model
  without the number settings (48.32% to 58.78% recordings, 21.79% to 24.36% sequences; digit strings
  that are exactly right 108 to 160), and worse than no model with them (62.72%, 35.90%). It also
  writes more wrong numbers than either (83 against 52 and 71) and drops words in sequences (word
  deletions 15 without a model, 43 with it, 21 with it and bonus 0.4).

### 10.2 Which numbers are wrong

`dev` recordings, shipped decoder without a model: 71 wrong numbers, 62 of them contain digits.

| Kind | no model, settings 0 (52) | shipped (71) |
| --- | --- | --- |
| a compound written as two numbers (`एक ४०` for 41) | 16 | 27 |
| three digits for a two-digit number (`५५५` for 55) | 14 | 15 |
| same ten, other unit (47 for 49) | 6 | 8 |
| only the unit (7 for 47) | 7 | 7 |
| same unit, other ten (57 for 47) | 5 | 6 |
| heard as `सय` plus a number | 1 | 4 |
| only the ten or the next ten | 2 | 3 |
| other | 1 | 1 |

With the model alone (83 wrong) the largest kinds are three digits (23), a compound as two numbers
(19) and only the unit (15). From settings 0 to shipped, 72 recordings go from not a number to right,
19 from not a number to wrong, 1 from right to wrong and 1 from wrong to right. The penalty alone
gives 286 right and 67 wrong, the bonus alone 279 right and 58 wrong: most of the new wrong numbers
come from the penalty taking a glued letter off a digit (`५सी` to `५`), and the same step makes
right numbers (`८सी` to `८०`), so the form of the output does not tell them apart.

### 10.3 A rule over evidence

Two rules were tried on `dev`.

**A limit on acoustic cost** (accept the number only if it costs at most m more acoustic score than
the answer without the settings). Simulated on 8-best lists, not run in the decoder: m 0.5 gives 263
right and 62 wrong, m 1 282 and 67, m 2 306 and 70, no limit 318 and 71. It does not separate: the
wrong numbers are among the cheapest changes.

**A rival test** (`ShrotaDecoderConfig.numberRivalMargin`, measured with the real decoder): where
the best alternative is a number and another alternative of the same search, within the margin of
its total score, reads as a different number, the segment keeps the answer of a decode without the
number settings.

| Rival margin (no model, bonus 0.4, penalty 4) | Recordings `dev` right % | right | wrong number | not a number | Sequences `dev` right % | wrong number |
| --- | --- | --- | --- | --- | --- | --- |
| settings 0 (baseline) | 48.32 | 245 | 52 | 207 | 21.79 | 9 |
| 0 (shipped, rule off) | 62.72 | 318 | 71 | 115 | 35.90 | 16 |
| 0.25 | 62.33 | 316 | 68 | 120 | 35.26 | 16 |
| 0.5 | 61.74 | 313 | 64 | 127 | 35.26 | 16 |
| 1 | 59.96 | 304 | 57 | 143 | 35.26 | 15 |
| 1.5 | 58.97 | 299 | 57 | 149 | 35.26 | 14 |
| 2 | 58.58 | 297 | 56 | 152 | 35.26 | 14 |
| 3 | 56.80 | 288 | 56 | 161 | 33.97 | 12 |
| any rival (99) | 56.02 | 284 | 56 | 165 | 32.05 | 12 |

FLEURS dev is the same at every margin (31.79 / 34.11 / 32.92, 1336 / 205 / 176) and so is the decode
time (0.2435 ms per second of audio without the rule, 0.2405 with margin 1). Bonus 0.4 without the
penalty and margin 1: 278 right, 55 wrong. Bonus 0.8, penalty 4, margin 1: 311 right, 62 wrong.

- **Decision.** The condition for a new default was that wrong numbers do not rise against the
  baseline without the settings (52). No margin reaches it (56 at best), so the default is
  unchanged: `numberRivalMargin` is 0, the rule is off.
- **What the rule would buy.** Margin 1 keeps 59 of the 73 extra right numbers and adds 5 wrong
  numbers instead of 19 (2.76 points of exact numerical accuracy for 14 fewer wrong numbers).
  Bringing wrong numbers back to 52 would mean giving up the settings, which costs 14.40 points.
- **With a model the rule does almost nothing:** model, bonus 0.4, penalty 4 and margin 0.5 / 1 / 2 /
  any: 322 right and 84 wrong, 321 and 86, 320 and 85, 315 and 86; FLEURS dev unchanged
  (30.04 / 32.37 / 31.17); decode time 0.4342 ms per second of audio for the model alone.

### 10.4 Spellings

Each spelling the recognizer writes and the engine did not read was checked against the lexicon and
the consolidated vocabulary evidence (14,179,689 rows). Enabled, because each is attested in three
independent source groups and has no other meaning: `छ्यानब्बे` (96; 73 occurrences) and `उनान्असी`
(79; 88). Not enabled: variants seen in one or two source groups (`उन्नासी`, `छ्यासी`, `छ्यहत्तर`,
`छ्यात्तर`, `छत्तर`, `छिहत्तर`, `सैंतालीस`, `सैंतालिस`, `सरसठी`, `सड्सठी`, `पैसाठी`, `एककासी`), `सोरा`
(693 occurrences in 7 groups, but not clearly the number), and two that are other words:
`एक्कासी` (suddenly) and `सुन्न` (to hear), which tests now pin as not numbers. The table with the
evidence for and against each is in [`docs/linguistics/NUMBERS.md`](../../docs/linguistics/NUMBERS.md),
section 8, for the native reviewer.

### 10.5 `test` with the model

Decoded once with the kept setting (`LANGUAGE_MODEL` unchanged, model `ne-open-sa-3g-p1e-6g`), after
everything above was fixed. This is the **third** decode of the `test` split in total: the first two
were the pipeline before any change and the shipped weights without a model (section 7). The
earlier two were scored again with the engine as it is now, without decoding again; only the
sequences row with the shipped weights moves (30.79% to 31.13%). Committed text:

| Set (`test`) | Clips | Decoder | Exact numerical accuracy % | right | wrong number | not a number |
| --- | --- | --- | --- | --- | --- | --- |
| Recordings | 608 | no model, settings 0 | 50.82 | 309 | 49 | 247 |
| Recordings | 608 | no model, shipped weights | 62.17 | 378 | 66 | 162 |
| Recordings | 608 | **model, settings 0** | **59.87** | 364 | 67 | 176 |
| Augmented copies (4 per recording) | 2432 | no model, settings 0 | 52.59 | 1279 | 158 | 971 |
| Augmented copies (4 per recording) | 2432 | no model, shipped weights | 63.65 | 1548 | 230 | 631 |
| Augmented copies (4 per recording) | 2432 | **model, settings 0** | **59.91** | 1457 | 243 | 715 |
| Sequences | 302 | no model, settings 0 | 22.19 | 67 | 13 | 220 |
| Sequences | 302 | no model, shipped weights | 31.13 | 94 | 29 | 176 |
| Sequences | 302 | **model, settings 0** | **24.17** | 73 | 24 | 197 |

No output is empty. `test` agrees with `dev`: installing a pack costs 2.30 points on the recordings,
3.74 on the augmented copies and 6.96 on the sequences against the shipped decoder without a pack,
and the model writes about as many wrong numbers as the shipped weights do (67 against 66 on the
recordings) with fewer right ones. Before the `test` decode the same benchmark command was run on
the `dev` recordings and gave the lab's figures exactly (58.78%, 298 right, 83 wrong, 123 not a
number).

### 10.6 `benchmarks/shrota/run.sh`

Every documented command was executed once through the script (6 FLEURS `dev` clips, the three
Maven jars already in the work folder, so no network request): the benchmark with and without
`--lm`, `--tune`, and the lab commands `capture`, `verify`, `oracle`, `eval`, `grid`, `time`,
`models`, `deletions`, `names`, `nbest`, `batch` and `live`. Three things broke and are fixed:

- `run.sh lab` with no command threw an exception instead of printing the usage.
- After the pack loader moved from the app to `core/nepali-linguistics`, the script still named the
  removed app file, and it compiled the core jar without the serialization jars the loader now
  needs, so nothing compiled. Executed again on the merged tree: benchmark with and without `--lm`,
  `lab verify` (6 of 6 recordings replay exactly), `lab eval` with a model and the usage all end
  with status 0, and the benchmark with `--lm` writes the same text as before the merge.

### 10.7 After the lexicon rebuild

Everything above used the lexicon file as it was before the tier rebuild that arrived on the
integration branch during this work (commit `71508e0d`). The decoder consults that file, so the `dev`
stores were replayed once with the rebuilt file; `test` was not decoded again.

| Decoder, rebuilt lexicon | Recordings `dev` right % | right | wrong number | Sequences `dev` right % | wrong number | FLEURS dev WER % half A | half B | all |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| no model, settings 0 | 48.32 | 245 | 52 | 21.79 | 9 | 31.79 | 34.11 | 32.92 |
| no model, shipped weights | 62.72 | 318 | 71 | 35.90 | 16 | 31.79 | 33.99 | 32.86 |
| no model, shipped weights, rival margin 1 | 59.96 | 304 | 57 | 35.26 | 15 | 31.79 | 33.99 | 32.86 |
| model, settings 0 | 58.97 | 299 | 83 | 25.00 | 15 | 30.00 | 32.10 | 31.02 |
| model, bonus 0.4, penalty 4 | 63.51 | 322 | 85 | 33.97 | 21 | 29.89 | 32.21 | 31.02 |

The number figures without a model are the same to the recording, and ordinary speech is slightly
better in every row. The choices stand: with the model a bonus still raises half B (32.10% to 32.21%
at 0.4 and 0.8, 32.41% at 0.2) while the whole split stays at 31.02%, and the rival test still ends
at 57 wrong numbers against 52.
