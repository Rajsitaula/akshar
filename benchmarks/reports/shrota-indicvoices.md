# Shrota on IndicVoices Nepali (recorded in India, not independent)

Date: 2026-12-25. Branch `wip/indicvoices`, harness at commit `a0bfa07cd` plus the loader this
branch adds (`--dataset indicvoices:<root>:<split>`, `benchmarks/shrota/DATASETS.md`, section 4).

Every number here was produced on one machine: **Raspberry Pi 5 Model B, Linux aarch64, 4 cores,
desktop JVM 17, 2 threads**, running the app's own Kotlin sources and the shipped model files
(`model.int8.onnx` sha256 `5f19f9a840ef3bef`, lexicon sha256 `337ac706ed985a52`). **Nothing here is an Android
number**: accuracy, latency and memory on a phone are `NOT_MEASURED`. The model weights were not
touched, and no decoder setting was changed or tuned on this data.

**Label for every number below: not independent.** IndicVoices is in the recognizer's training
data (the model's notice lists OpenSLR 54, FLEURS and IndicVoices and names no splits), and all 310
speakers of the published `valid` split also occur in its `train` split. The `valid` clips are the
least exposed material the dataset has (upstream reports its own scores on them), but they are the
voices of speakers the model has most likely heard. **Every speaker was recorded in India.** No
number here says anything about speakers from Nepal.

## 1. What was measured

- `iv-valid`: every clip of the published `valid` split with at least one reference word: 2,824
  clips, 4.74 hours, 310 speakers, 35,287 reference words.
- `iv-seen`: 649 clips, 0.97 hours, 112 of the same speakers, taken from the `train` split (whole
  recordings, weighted toward Assam and Sikkim). In the train split, so probably seen in training:
  a contrast set, not a test.
- Two configurations, decoder settings as shipped: **no model** (the lexicon decoder alone), and
  **base + open pack** (`ne-base-3g.aklm` + `ne-open-sa-3g-p1e-6g.aklm`, stored weights; the
  second file is the separately licensed CC BY-SA 4.0 pack, not part of the default build).
- Reference: the dataset's `text` column (standard spelling, numbers as words, no punctuation) with
  the tag `<unintelligible>` removed. Scoring is the harness's: NFC, punctuation and symbols to
  spaces, corpus-level WER, CER without spaces.
- Per-group numbers come from the hypothesis files the harness writes (`--hyp-out`), joined to the
  dataset's metadata by a script outside the repository. Its pooled error counts equal the
  harness's own for every run (8 of 8 comparisons).

## 2. Pooled results (whole clip, offline path)

| Set and configuration | clips | ref. words | WER % | CER % | S / D / I |
| --- | ---: | ---: | ---: | ---: | ---: |
| `iv-valid`, raw model, greedy | 2824 | 35287 | 36.67 | 14.80 | 10068 / 1542 / 1330 |
| `iv-valid`, decoder, no model | 2824 | 35287 | 33.36 | 13.75 | 9017 / 919 / 1834 |
| `iv-valid`, decoder, base + open pack | 2824 | 35287 | 31.41 | 13.60 | 8211 / 1438 / 1433 |
| `iv-seen`, raw model, greedy | 649 | 7051 | 31.77 | 12.73 | 1746 / 265 / 229 |
| `iv-seen`, decoder, no model | 649 | 7051 | 29.29 | 11.83 | 1579 / 174 / 312 |
| `iv-seen`, decoder, base + open pack | 649 | 7051 | 27.85 | 11.95 | 1440 / 266 / 258 |
| recorded in Nepal: none in the dataset | 0 | 0 | `NOT_MEASURED` | `NOT_MEASURED` | |

For comparison, the model's own card reports 35.90% greedy WER on its "text-disjoint" selection of
2,181 `valid` clips and 34.79% with its own beam search and 3-gram model (a different decoder and
a different clip selection, so not the same measurement).

The model pack lowers WER on `iv-valid` in 7 of 8 districts that have reference words, and
moves errors from insertions to deletions.

## 3. By place of recording (`iv-valid`)

| all | clips | speakers | hours | ref. words | WER % no model | WER % base + open pack | CER % no model | CER % base + open pack |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| recorded in India: all clips | 2824 | 310 | 4.74 | 35287 | 33.36 | 31.41 | 13.75 | 13.60 |
| recorded in Nepal: none in the dataset | 0 | 0 | 0.00 | 0 | NOT_MEASURED | NOT_MEASURED | NOT_MEASURED | NOT_MEASURED |

| state | clips | speakers | hours | ref. words | WER % no model | WER % base + open pack | CER % no model | CER % base + open pack |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| recorded in India: West Bengal | 2644 | 292 | 4.36 | 32922 | 34.22 | 32.21 | 14.17 | 14.03 |
| recorded in India: Assam | 170 | 15 | 0.36 | 2219 | 20.91 | 20.05 | 7.98 | 7.82 |
| recorded in India: Sikkim | 10 | 3 | 0.02 | 146 | 27.40 | 23.29 | 13.15 | 11.62 |
| recorded in Nepal: none in the dataset | 0 | 0 | 0.00 | 0 | NOT_MEASURED | NOT_MEASURED | NOT_MEASURED | NOT_MEASURED |

| district | clips | speakers | hours | ref. words | WER % no model | WER % base + open pack | CER % no model | CER % base + open pack |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| recorded in India: West Bengal / Kalimpong | 1417 | 144 | 2.39 | 17944 | 33.15 | 31.35 | 13.51 | 13.39 |
| recorded in India: West Bengal / Darjeeling | 848 | 100 | 1.33 | 10028 | 34.45 | 31.86 | 14.54 | 14.34 |
| recorded in India: West Bengal / Jalpaiguri | 292 | 35 | 0.53 | 4019 | 36.10 | 34.59 | 14.84 | 14.72 |
| recorded in India: Assam / Kamrup Metropolitan | 121 | 5 | 0.23 | 1567 | 24.51 | 23.36 | 9.70 | 9.54 |
| recorded in India: Assam / Chirang | 44 | 9 | 0.12 | 646 | 12.38 | 12.23 | 3.92 | 3.77 |
| recorded in India: West Bengal / Alipurduar | 87 | 13 | 0.12 | 931 | 44.15 | 42.21 | 20.01 | 19.83 |
| recorded in India: Sikkim / Namchi | 10 | 3 | 0.02 | 146 | 27.40 | 23.29 | 13.15 | 11.62 |
| recorded in India: Assam / Sonitpur | 5 | 1 | 0.00 | 6 | 0.00 | 0.00 | 0.00 | 0.00 |
| recorded in Nepal: none in the dataset | 0 | 0 | 0.00 | 0 | NOT_MEASURED | NOT_MEASURED | NOT_MEASURED | NOT_MEASURED |

Assam and Sikkim are small (15 and 3 speakers): their rows are measurements, not estimates of a
region. The Alipurduar and Sonitpur rows rest on 13 speakers and 1 speaker.

## 4. By kind of speech, gender, age and area (`iv-valid`)

| kind of speech | clips | speakers | hours | ref. words | WER % no model | WER % base + open pack | CER % no model | CER % base + open pack |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Extempore | 1258 | 144 | 2.83 | 19952 | 30.65 | 28.84 | 12.05 | 11.89 |
| Conversation | 1367 | 56 | 1.53 | 13263 | 40.31 | 37.89 | 18.24 | 18.09 |
| Read | 199 | 154 | 0.37 | 2072 | 14.86 | 14.53 | 4.01 | 3.91 |

| gender | clips | speakers | hours | ref. words | WER % no model | WER % base + open pack | CER % no model | CER % base + open pack |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Female | 1554 | 161 | 2.61 | 19489 | 32.30 | 30.71 | 13.12 | 13.04 |
| Male | 1252 | 148 | 2.10 | 15541 | 34.56 | 32.21 | 14.47 | 14.24 |
| Other | 18 | 1 | 0.03 | 257 | 40.47 | 35.80 | 17.51 | 17.33 |

| age group | clips | speakers | hours | ref. words | WER % no model | WER % base + open pack | CER % no model | CER % base + open pack |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 30-45 | 1023 | 94 | 1.62 | 12063 | 32.89 | 31.29 | 13.80 | 13.67 |
| 18-30 | 759 | 100 | 1.35 | 10267 | 32.33 | 30.53 | 13.08 | 12.85 |
| 60+ | 560 | 50 | 0.94 | 6682 | 36.47 | 34.21 | 15.08 | 14.88 |
| 45-60 | 482 | 66 | 0.83 | 6275 | 32.61 | 30.07 | 13.35 | 13.34 |

| area | clips | speakers | hours | ref. words | WER % no model | WER % base + open pack | CER % no model | CER % base + open pack |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Rural | 2486 | 273 | 4.10 | 30655 | 33.22 | 31.11 | 13.65 | 13.48 |
| Urban | 338 | 37 | 0.63 | 4632 | 34.26 | 33.33 | 14.40 | 14.39 |

## 5. Clip properties and reference variants (`iv-valid`)

| text also in the train split | clips | speakers | hours | ref. words | WER % no model | WER % base + open pack | CER % no model | CER % base + open pack |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| no | 2227 | 260 | 4.59 | 34394 | 33.37 | 31.52 | 13.73 | 13.60 |
| yes | 597 | 143 | 0.15 | 893 | 32.70 | 27.10 | 14.65 | 13.69 |

| clip length | clips | speakers | hours | ref. words | WER % no model | WER % base + open pack | CER % no model | CER % base + open pack |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 5 to 15 s | 1200 | 209 | 2.94 | 21813 | 32.48 | 30.67 | 13.24 | 13.03 |
| 15 s and more | 210 | 120 | 1.05 | 7599 | 33.04 | 31.25 | 13.23 | 13.35 |
| 1 to 5 s | 915 | 173 | 0.66 | 5234 | 36.59 | 34.39 | 16.44 | 16.19 |
| under 1 s | 499 | 124 | 0.09 | 641 | 40.56 | 33.70 | 18.08 | 17.34 |

| Variant | clips | ref. words | WER % no model | WER % base + open pack | CER % no model | CER % base + open pack |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| reference = `verbatim` column (colloquial forms kept) | 2824 | 35175 | 33.46 | 34.21 | 12.99 | 13.38 |
| eyelash ra folded (`ऱ्` and `र्` + joiner counted as one) | 2824 | 35287 | 33.31 | 31.27 | 13.73 | 13.55 |
| clips of 1 s and longer only | 2325 | 34646 | 33.22 | 31.36 | 13.69 | 13.54 |

Against the `verbatim` reference the model pack is worse than no model: it moves colloquial
pronunciations toward the standard spelling, which the `text` reference rewards and the `verbatim`
reference counts as an error. Which of the two a user wants typed is a product question, not
something this table decides.

## 6. Speakers' train-split clips (`iv-seen`) and the streaming path

| all | clips | speakers | hours | ref. words | WER % no model | WER % base + open pack | CER % no model | CER % base + open pack |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| recorded in India: all clips | 649 | 112 | 0.97 | 7051 | 29.29 | 27.85 | 11.83 | 11.95 |
| recorded in Nepal: none in the dataset | 0 | 0 | 0.00 | 0 | NOT_MEASURED | NOT_MEASURED | NOT_MEASURED | NOT_MEASURED |

| state | clips | speakers | hours | ref. words | WER % no model | WER % base + open pack | CER % no model | CER % base + open pack |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| recorded in India: West Bengal | 378 | 100 | 0.51 | 3712 | 29.80 | 28.42 | 12.18 | 12.23 |
| recorded in India: Assam | 174 | 9 | 0.33 | 2190 | 22.97 | 21.92 | 7.73 | 7.73 |
| recorded in India: Sikkim | 97 | 3 | 0.13 | 1149 | 39.69 | 37.34 | 18.69 | 19.27 |
| recorded in Nepal: none in the dataset | 0 | 0 | 0.00 | 0 | NOT_MEASURED | NOT_MEASURED | NOT_MEASURED | NOT_MEASURED |

| kind of speech | clips | speakers | hours | ref. words | WER % no model | WER % base + open pack | CER % no model | CER % base + open pack |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Conversation | 362 | 13 | 0.36 | 3104 | 37.37 | 35.70 | 16.54 | 16.74 |
| Extempore | 158 | 22 | 0.36 | 2478 | 28.85 | 26.84 | 11.57 | 11.72 |
| Read | 129 | 96 | 0.25 | 1469 | 12.93 | 13.00 | 3.51 | 3.44 |

By kind of speech, without a model, the train-split clips score 37.37% (conversation), 28.85%
(extempore) and 12.93% (read) against 40.31%, 30.65% and 14.86% on `iv-valid`. The two sets differ in
speakers, districts and recordings, so the difference is not a measure of how much the model
remembers.

The streaming path (the one the keyboard runs while a user speaks: the recognizer cuts the audio into
segments itself) on a fixed quarter of `iv-valid` (`p01`: every fourth clip in manifest order, 706
clips, 204 of the 310 speakers).

| Path, `p01` only | clips | ref. words | WER % | CER % | S / D / I |
| --- | ---: | ---: | ---: | ---: | ---: |
| streaming, no model | 706 | 9093 | 32.54 | 13.44 | 2276 / 231 / 452 |
| streaming, base + open pack | 706 | 9093 | 30.83 | 13.24 | 2084 / 339 / 380 |
| whole clip, no model (same clips) | 706 | 9093 | 32.66 | 13.55 | 2289 / 232 / 449 |
| whole clip, base + open pack (same clips) | 706 | 9093 | 31.08 | 13.37 | 2107 / 339 / 380 |

| all | clips | speakers | hours | ref. words | WER % no model | WER % base + open pack | CER % no model | CER % base + open pack |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| recorded in India: all clips | 706 | 204 | 1.22 | 9093 | 32.54 | 30.83 | 13.44 | 13.24 |
| recorded in Nepal: none in the dataset | 0 | 0 | 0.00 | 0 | NOT_MEASURED | NOT_MEASURED | NOT_MEASURED | NOT_MEASURED |

| state | clips | speakers | hours | ref. words | WER % no model | WER % base + open pack | CER % no model | CER % base + open pack |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| recorded in India: West Bengal | 661 | 193 | 1.13 | 8490 | 33.40 | 31.65 | 13.85 | 13.69 |
| recorded in India: Assam | 43 | 9 | 0.09 | 573 | 20.24 | 19.20 | 8.02 | 7.39 |
| recorded in India: Sikkim | 2 | 2 | 0.00 | 30 | 23.33 | 20.00 | 12.98 | 11.45 |
| recorded in Nepal: none in the dataset | 0 | 0 | 0.00 | 0 | NOT_MEASURED | NOT_MEASURED | NOT_MEASURED | NOT_MEASURED |

| kind of speech | clips | speakers | hours | ref. words | WER % no model | WER % base + open pack | CER % no model | CER % base + open pack |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Extempore | 317 | 114 | 0.75 | 5171 | 29.18 | 28.02 | 11.76 | 11.55 |
| Conversation | 339 | 56 | 0.38 | 3379 | 40.34 | 37.50 | 17.90 | 17.74 |
| Read | 50 | 50 | 0.10 | 543 | 16.02 | 16.02 | 4.36 | 4.13 |

Streaming timings on this machine (desktop JVM, shared with other jobs, 2 threads): real-time factor
0.059 without a model and 0.051 with the pack; decode at the end of a segment p50 231 ms and p95 975 ms
without a model, 202 ms and 875 ms with the pack (765 and 764 segments). On a phone: `NOT_MEASURED`.

## 7. Run facts and what was not measured

- The no-model runs computed the acoustic output for all clips of both sets and stored it; the
  runs with the model pack replayed it (`--cache`). The no-model runs took 1109 s of wall time and
  1584 s of process CPU for 20555 s of audio, on a machine shared with other jobs, three
  decoding paths per clip. Per-clip decode time is `NOT_MEASURED` (the harness does not time a
  cached run).
- Peak resident memory of the JVM: 311 to 398 MB over the runs (whole JVM, not comparable to
  Android).
- No confidence interval was computed. No dev or test split of this data was used to tune anything.
- The audio and the transcripts are not in the repository. No clip id, speaker id or transcript is
  printed here.
- Not measured: Android; speakers from Nepal in conversational speech (the dataset has none); any
  recording the model has certainly never heard from these speakers (the dataset has no
  speaker-disjoint split).
