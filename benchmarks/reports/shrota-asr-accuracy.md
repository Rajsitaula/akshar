# Shrota voice typing: where the errors come from and what changed

Date: 2026-12-24. Branch `wip/voice-asr`. Code measured: commit `5b52f295`. Baseline ("main"):
commit `51039463`.

Every number in this report was produced on one machine: **Raspberry Pi 5 Model B, Linux aarch64,
4 cores, JVM 17, ONNX Runtime Java 1.22.0, 2 threads unless stated**. It is a desktop JVM running
the app's Kotlin sources. **Nothing here is an Android number.** Everything about a real phone is
`NOT_MEASURED` and listed in section 11.

## 1. Summary

- The model weights were not touched. The gains come from capture, segmentation and decoding.
- On the held-out FLEURS Nepali test split (726 clips, 13,383 reference words) the text the
  keyboard would commit went from **36.91% WER (main) to 32.71% WER** (CER 15.34% to 12.38%). The
  last word of a clip is right in 87.1% of clips instead of 77.0%.
- Lost first words had one clear cause in our code: `main` opened the microphone only after the
  model had loaded, and unloaded the model every time the panel closed. With speech starting at
  the tap, `main` got the first word in 3.4% of clips; the new code gets it in 64.4% (66.4% is the
  figure for the same clips decoded whole as recorded).
- `main`'s live path was 2.4 WER points worse than `main` decoding the whole clip. The cause was
  segmentation: a 12 s cap, cut at the quietest 20 ms (often inside a word), and a fixed loudness
  threshold that threw away quiet speech. The new live path is within 0.03 points of whole-clip
  decoding.
- A small lexicon-aware CTC beam search replaces greedy decoding: 1.8 WER points better on test,
  and malformed Devanagari sequences fall from 118 to 2. Its cost is 0.5% of inference time.
- Repeated words were not reproduced as a pipeline bug.
- The remaining errors (about 32% WER on in-domain read speech) are the acoustic model's. The
  tokenizer cannot write ZWJ, ZWNJ, danda or ASCII digits at all, so some spellings can only be
  restored by a later orthography stage.
- FLEURS is in the model's training data (section 2.3), so all FLEURS figures are optimistic for
  real dictation.

## 2. Method

### 2.1 Systems

| Name | What it is |
| --- | --- |
| upstream JS | The original upstream JavaScript implementation, run headless (section 2.4) |
| raw greedy | The acoustic model alone: whole clip, greedy CTC, nothing else |
| main offline | Greedy CTC plus boundary rules on the whole clip: what `main` does to one segment |
| new offline | Lexicon decoder plus boundary rules on the whole clip |
| main live | `main`'s recognizer (frozen copy in `benchmarks/shrota/baseline/`), 100 ms chunks |
| new live | The shipped `ShrotaRecognizer` with the lexicon decoder, 50 ms chunks |

"Live" means the audio is fed in chunks through the segmenting recognizer and the committed
segments are joined with spaces, which is what the keyboard commits.

### 2.2 Data and scoring

- FLEURS `ne_np` (CC BY 4.0), see `benchmarks/shrota/DATASETS.md`. `dev`: 305 clips, 146
  sentences, 3265 s, 5216 words. `test`: 726 clips, 343 sentences, 8224 s, 13,383 words.
- The nine upstream sample clips (47 s, 66 words). Far too small to rank anything; a sanity check.
- **Every parameter was chosen on `dev` only.** `test` was used only to report. No clip was
  dropped from either split. One disclosure: the weakness of my first speech detector in noise and
  on quiet speech was first *noticed* in a run on a `test` subset (section 7); the replacement
  parameters were then chosen on `dev` with `--tune-vad`, never on `test`.
- Reference: FLEURS TSV column 4 (the "normalized" transcription). It still contains `।` in
  114 of 726 test rows and 47 of 305 dev rows, which the scorer removes as punctuation.
- Normalisation, applied to reference and hypothesis alike, in the scorer only: Unicode NFC, lower
  case, every punctuation and symbol character (`\p{P}`, `\p{S}`) replaced by a space, whitespace
  collapsed (`benchmarks/shrota/ShrotaBenchSupport.kt`, `Scoring`, line 237). WER and CER are
  corpus level: all errors over all reference words or characters.
- First-word and last-word capture: the share of clips whose first (last) reference word equals
  the first (last) hypothesis word after the same normalisation.
- Boundary-only: reference words that are wrong only because a space is missing or extra.
- "Subset" below means every 5th clip of a split (`--stride 5`): 146 test clips with 2691 words,
  or 61 dev clips. Subsets were used for the slow live simulations.

### 2.3 FLEURS is in-domain

Upstream's `LICENSE-MODELS.md` (section "Training data") lists OpenSLR 54, FLEURS and IndicVoices
and does not say which splits. The FLEURS numbers here must therefore be read as **in-domain and
probably optimistic**. They are good for comparing pipelines on identical audio. They do not
predict the error rate of a person dictating into a phone.

### 2.4 The upstream reference

`benchmarks/shrota/upstream/run_upstream.mjs` imports upstream's own `js/asr-worker.js` from a
local clone (commit `53151b0`) in Node v22 and sends it the messages the upstream page sends. The
only shims are `self` and a `fetch` that reads the clone's files from disk; ONNX Runtime Web
(WASM) is loaded from the clone's `vendor/` folder. Feature extraction, segmentation, decoding
and boundary post-processing are upstream's code. Settings are the page's defaults for an
uploaded file: **decoder `greedy`** (greedy CTC plus upstream's boundary rules; the n-gram
language model is not used) and "whisper boost" on. Model, tokenizer and CMVN files in the clone
have the same SHA-256 as the bundled assets.

## 3. Results

### 3.1 FLEURS test, all 726 clips (Raspberry Pi 5, JVM, not Android)

| System | WER % | CER % | sub / del / ins | boundary-only % | first word % | last word % |
| --- | --- | --- | --- | --- | --- | --- |
| upstream JS (greedy + its rules, boost on) | 34.59 | 12.91 | 3593 / 716 / 320 | 1.24 | 58.0 | 86.0 |
| raw greedy | 34.63 | 12.87 | 3590 / 711 / 333 | 1.27 | 58.4 | 86.1 |
| main offline | 34.49 | 12.87 | 3581 / 717 / 318 | 1.26 | 58.8 | 86.1 |
| new offline | 32.68 | 12.43 | 3454 / 468 / 451 | 1.06 | 62.0 | 87.1 |
| main live | 36.91 | 15.34 | 3585 / 994 / 360 | 1.25 | 58.0 | 77.0 |
| **new live** | **32.71** | **12.38** | 3453 / 466 / 459 | 1.14 | 62.0 | 87.1 |

Segments: main 1027, new 757. Forced splits in the new path: 23. 259 of the 726 clips are longer
than `main`'s 12 s cap. Upstream's own published greedy WER for FLEURS test is 33.65% with its own
normaliser; ours for the same implementation is 34.59% with the normalisation of section 2.2.

### 3.2 FLEURS dev, all 305 clips (tuning split)

| System | WER % | CER % | sub / del / ins | boundary-only % | first word % | last word % |
| --- | --- | --- | --- | --- | --- | --- |
| upstream JS (greedy + its rules, boost on) | 34.51 | 13.89 | 1378 / 299 / 123 | 1.30 | 68.5 | 87.9 |
| raw greedy | 34.45 | 13.73 | 1394 / 290 / 113 | 1.50 | 69.2 | 87.5 |
| main offline | 34.24 | 13.73 | 1385 / 293 / 108 | 1.32 | 69.2 | 87.5 |
| new offline | 32.71 | 13.29 | 1341 / 198 / 167 | 1.34 | 71.1 | 87.2 |
| main live | 36.45 | 15.71 | 1406 / 369 / 126 | 1.13 | 68.5 | 79.0 |
| new live | 32.99 | 13.45 | 1344 / 200 / 177 | 1.36 | 70.8 | 86.9 |

Segments: main 413, new 318; 8 forced splits; 99 clips longer than `main`'s 12 s cap. The decoder
and detector parameters were chosen on this split, so these rows are not held-out results.

### 3.3 The nine upstream clips (66 words)

| System | WER % | sub / del / ins |
| --- | --- | --- |
| upstream JS | 25.76 | 14 / 1 / 2 |
| raw greedy | 28.79 | 14 / 3 / 2 |
| main offline | 24.24 | 13 / 1 / 2 |
| new offline | 22.73 | 12 / 0 / 3 |
| main live | 24.24 | 13 / 1 / 2 |
| new live | 22.73 | 12 / 0 / 3 |

One word is 1.5 points here. This table only shows that nothing is broken.

### 3.4 What each stage does (test, 726 clips, from the hypothesis files)

"Changed" counts clips whose normalised text differs; "better" and "worse" count clips whose word
error count fell or rose. The WER change is taken from table 3.1.

| Step | Clips changed | Better | Worse | WER change |
| --- | --- | --- | --- | --- |
| raw to boundary rules | 25 | 17 | 7 | -0.14 |
| boundary rules to lexicon decoder | 502 | 242 | 88 | -1.81 |
| main offline to main live (old segmentation) | 355 | 76 | 165 | +2.42 |
| new offline to new live (new segmentation) | 59 | 18 | 19 | +0.03 |
| main live to new live | 565 | 306 | 98 | -4.20 |

## 4. Root causes, one hypothesis at a time

### 4.1 Lost first words: ours, fixed

Evidence in `main` (`51039463`, `ShrotaVoiceController.kt`): the worker called `obtainEngine()`
(line 252) and only then `runtime.openMicrophone(appContext)` (line 268); `VoiceInputPanel` calls
`destroy()` when the panel leaves, and `destroy()` unloaded the model. So every dictation began
with a model load (about 1.0 s on this machine) during which nothing was recorded.

Measured effect of opening the microphone late (dev subset, whole-clip decoding with the first
N ms removed): first word right in 36% / 22% / 12% / 11% / 4% of clips for 100 / 200 / 300 / 500 /
1000 ms.

Simulation "user speaks at the tap" (test subset, 146 clips, leading silence removed):

| Path | WER % | sub / del / ins | first word % | last word % |
| --- | --- | --- | --- | --- |
| main, cold (first 1040 ms lost: the measured model load) | 44.96 | 767 / 368 / 75 | 3.4 | 79.5 |
| main, warm (model already loaded, nothing lost) | 40.69 | 784 / 215 / 96 | 62.3 | 76.7 |
| new (microphone first, backlog queued) | 35.38 | 736 / 82 / 134 | 64.4 | 87.0 |
| for comparison: new offline on the same clips as recorded | 33.22 | 689 / 101 / 104 | 66.4 | 88.4 |

Fix: `ShrotaDictationCore` opens the microphone at once on its own thread and queues 50 ms
chunks (up to 15 s) while the model loads; `ShrotaEngineCache` keeps the model for 45 s after a
dictation. The first-word rate that remains below 100% is the model's (58 to 62% on normal clips
too), not capture. The time Android's `AudioRecord` itself needs to deliver the first sample is
`NOT_MEASURED`.

### 4.2 Missing words in the live path: ours, fixed

`main` live deleted 994 words on test where `main` offline deleted 717; its last word was right
in 77.0% of clips against 86.1% offline. Two causes, both in the old recognizer:

1. Segments were capped at 12 s and cut at the quietest 20 ms block in the search window, which
   is often inside a word; the two halves were then decoded without each other's context.
2. Speech was detected with a fixed threshold (`minSpeechRms` 0.006). The model understands
   speech far below that. With the test subset played quieter:

| Level | main offline | new offline | main live | new live |
| --- | --- | --- | --- | --- |
| as recorded | 35.08 | 33.22 | 36.49 | 33.48 |
| -20 dB | 35.60 | 33.78 | 59.90 (894 deletions, last word 39.0%) | 34.04 |
| -30 dB | 36.38 | 34.82 | 94.80 (2341 deletions, last word 1.4%) | 35.30 |

Fix: segments may run for 20 s and are cut between two words located with the model's own greedy
CTC alignment (no audio is decoded into text twice and no word is cut); the detector follows the
noise floor with hysteresis and low thresholds (section 7).

### 4.3 Repeated or inserted words: not reproduced as a pipeline bug

Adjacent repeated words on test: references 9, raw greedy 14, lexicon decoder 17, new live 18,
main live 18. The pipeline adds at most a handful and `main` adds the same number. `main` never
decoded audio twice either: it decoded up to the split and then dropped exactly that audio, and
previews were never committed. Insertions rise with the lexicon decoder (318 to 451) while
deletions fall more (717 to 468); that is the decoder writing a word where greedy wrote nothing,
which is a net gain. If the phone shows repetitions beyond this, the cause is outside what this
benchmark exercises (for example the panel committing a preview and then the final text; that
code is not mine and was not tested here).

### 4.4 Split and merged words: small, and the rules help slightly

Boundary-only errors are 1.27% of reference words for the raw model. The bundled boundary rules
changed 25 of 726 test clips: 17 better, 7 worse, WER -0.14. The lexicon decoder lowers
boundary-only errors to 1.06% (offline). Word boundaries are a minor source of error next to
substitutions (26% of words). Joining compounds that are valid both ways (for example two known
words that the reference writes as one) cannot be decided by the decoder and belongs to the
grammar or orthography stage.

### 4.5 Unicode sequencing: a tokenizer limit plus malformed output

Facts about the 512-piece tokenizer: it has **no ZWJ (U+200D), no ZWNJ (U+200C), no danda, no
punctuation and no ASCII digits**. No hypothesis in any run contains ZWJ or ZWNJ.

- Reference words on test that contain a character the model cannot emit: 259 of 13,385 (1.94%):
  ASCII digits 234, ZWJ 14, ZWNJ 9. These are counted as errors for every system and no decoder
  can fix them.
- Eyelash ra needs ZWJ (`र` + virama + ZWJ + `य`). Reference words such as `गर्‍यो` and
  `पुर्‍याउने` come out as `गरियो`, `गर्यो` or `पुर्याउन`. Restoring `र्‍य` is a job for an
  orthography stage after decoding; the ASR stage cannot do it.
- Malformed Devanagari (a vowel sign, virama or nukta that does not follow a consonant, for
  example a vowel sign followed by a virama, or two vowel signs in a row), test: raw greedy 118 sequences in 108 clips; main live 122; lexicon decoder 1; new live 2;
  the references themselves 4. Dev: 43 for greedy, 0 to 1 for the decoder. This was ours to fix
  and the decoder's well-formedness penalty fixes it.
- The app does no Unicode normalisation of recognized text; NFC is applied only in the scorer.

### 4.6 Lexicon-aware decoding: shipped, with a real held-out gain

`ShrotaLexiconDecoder` is a CTC prefix beam search (8 beams, 5 tokens per frame) that adds a
bonus of 0.15 per character to a finished word that the Akshar lexicon or the morphology engine
knows, and a penalty of 2.0 per malformed Devanagari sequence. It has no word list of
corrections and no language model.

- Why it can work: 79.8% of dev reference words are in the lexicon; hypothesis words outside the
  lexicon are wrong 71% of the time, words inside it 16%.
- Gain on held-out test: WER 34.49 to 32.68 offline (502 clips changed, 242 better, 88 worse).
- Cost on this machine: decoder RTF 0.00021 against inference RTF 0.0265 and features 0.0181.
  Memory: the lexicon is the one the keyboard has already loaded.
- Tuned on dev only (bonus 0.15 per character and beam 8 were the best of the values tried).
  Negative results on dev: a frequency-weighted bonus and a flat per-word bonus were both worse
  than a per-character bonus.

## 5. Live simulations (test subset, 146 clips, 2691 words)

| Scenario | main live WER % | new live WER % | Notes |
| --- | --- | --- | --- |
| normal | 36.49 (last word 80.8%) | 33.48 (last word 87.7%) | raw 35.19, main offline 35.08, new offline 33.22 |
| speech at the tap | 44.96 cold, 40.69 warm | 35.38 | section 4.1 |
| two clips joined by 1.5 s of silence | 36.60 (last word 83.6%) | 33.59 (last word 89.0%) | 73 of 73 pauses reported as 1500 ms or more |

Nine upstream clips: speech at the tap: main cold 40.91% (first word 11.1%), main warm 22.73%,
new 22.73% (first word 66.7%); pauses: main 28.81%, new 25.42%, 4 of 4 pauses reported.

## 6. Latency and resources (Raspberry Pi 5, JVM, not Android)

| Metric | Value | Run |
| --- | --- | --- |
| Cold model load | 1035 ms (test run), 1091 ms (9 clips) | 2 threads |
| RSS before load / after load / peak | 70 / 181 / 364 MB | test, 726 clips; JVM, not comparable to Android |
| Offline RTF: features / inference / decoder / total | 0.0181 / 0.0265 / 0.00021 / 0.0448 | test, 726 clips |
| CPU time / wall time | 1685 s / 1058 s | test, 726 clips, 8224 s of audio |
| Live RTF with previews, main / new | 0.155 / 0.190 | test subset |
| Preview decode p50 / p95 / max | 109 / 353 / 685 ms (n = 1934) | test subset, new |
| Finalize decode p50 / p95 / max | 217 / 518 / 669 ms (n = 182) | test subset, new |

The new path's finalize is slower than `main`'s because segments are longer (up to 20 s instead
of 12 s); a 20 s segment costs about 0.9 s to finalize on this machine (p95 of the full test run
without previews: 915 ms).

Nine upstream clips, by thread count (new path):

| Threads | Inference RTF | Live RTF | Preview p50 / p95 | Finalize p50 / p95 | Cold load |
| --- | --- | --- | --- | --- | --- |
| 1 | 0.0278 | 0.148 | 87 / 232 ms | 89 / 325 ms | 1002 ms |
| 2 (app default) | 0.0202 | 0.108 (main 0.105) | 64 / 188 ms | 64 / 226 ms | 1091 ms |
| 4 | 0.0166 | 0.0988 | 55 / 160 ms | 56 / 201 ms | 1001 ms |

Idle cost: while the model is only cached there is no microphone, no inference and no thread of
ours running; the cache is released after 45 s or at once by `trimMemory()`. Covered by unit
tests (`ShrotaEngineCacheTest`), not by a measurement on a phone.

## 7. Speech detector: quiet speech and SYNTHETIC noise

The noise in this section is **synthetic white noise added by the harness** (`--noise-snr`). It
is not a recording of a real room and says little about traffic, fans, music or other voices.

Test subset, WER %:

| Condition | main offline | new offline | main live | new live |
| --- | --- | --- | --- | --- |
| SYNTHETIC noise, SNR 20 dB | 38.24 | 36.01 | 52.06 (507 deletions, last word 54.1%) | 36.01 (last word 87.0%) |
| SYNTHETIC noise, SNR 10 dB | 45.22 | 42.74 | 47.34 (last word 73.3%) | 43.29 (last word 78.8%) |
| SYNTHETIC noise, SNR 5 dB | 54.48 | 52.25 | 55.56 (last word 69.2%) | 54.29 (last word 61.0%, offline 70.5%) |

At SNR 5 dB the new live path still has a lower WER than `main` live, but it finds the end of the
clip less often (last word 61.0% against 69.2%). That is a remaining weakness, not a gain.

Negative result, disclosed: my first detector (speech at 3 times the noise floor, absolute floor
0.002, steady-noise ratio 2.5) was **worse than `main` in noise**: SNR 10: 51.51 against 47.34;
SNR 5: 69.94 against 55.56; and it lost quiet speech (-20 dB: 42.14; -30 dB: 61.46). It was
replaced. The shipped detector uses hysteresis (speech starts at 1.6 times the noise floor and
continues down to 1.3 times), an absolute floor of 0.0005 (-66 dBFS), a release for steady noise
(1 s window, max/min of block energy at most 1.5), and a noise floor that may rise to 0.3.

Grid on the dev subset (61 clips). Cells: WER % / end of speech found % / segments. Settings are
speech-on ratio / speech-off ratio / steady-noise ratio / absolute floor. All rows except the last
were run on the working tree just before the last change, when the noise floor could rise only to
0.05; with that ceiling the end of speech was missed in loud noise (82% at SNR 5 dB), so the
ceiling was raised to 0.3 and the last row was run on the code that was committed.

| Setting | clean | -20 dB | -30 dB | noise 20 dB | noise 10 dB | noise 5 dB | varying noise 10 dB |
| --- | --- | --- | --- | --- | --- | --- | --- |
| whole clip, no detector | 36.65 | 37.14 | 37.04 | 38.68 | 47.39 | 56.29 | 48.45 |
| first design (3.0 / 3.0 / 2.5 / 0.002) | 37.14 / 100 / 67 | 46.23 / 100 / 97 | 64.60 / 100 / 114 | 42.26 / 100 / 76 | 54.16 / 100 / 71 | 74.08 / 100 / 70 | 55.03 / 100 / 72 |
| 2.0 / 1.4 / 1.5 / 0.002 | 36.75 / 100 / 66 | 38.30 / 100 / 75 | 50.87 / 100 / 106 | 39.17 / 100 / 67 | 49.61 / 100 / 77 | 59.09 / 97 / 76 | 48.55 / 84 / 69 |
| 2.0 / 1.4 / 1.5 / 0.001 | 36.85 / 100 / 66 | 37.81 / 100 / 69 | 38.59 / 100 / 80 | 39.17 / 100 / 67 | 49.61 / 100 / 77 | 59.09 / 97 / 76 | 48.55 / 84 / 69 |
| 2.0 / 1.4 / 1.5 / 0.0005 | 37.04 / 100 / 65 | 37.62 / 100 / 67 | 37.43 / 100 / 72 | 39.17 / 100 / 67 | 49.61 / 100 / 77 | 59.09 / 97 / 76 | 48.55 / 84 / 69 |
| 2.5 / 1.5 / 1.5 / 0.0005 | 36.85 / 100 / 65 | 37.72 / 100 / 67 | 38.30 / 100 / 77 | 38.88 / 100 / 70 | 50.77 / 100 / 76 | 61.03 / 100 / 73 | 49.52 / 84 / 71 |
| 2.0 / 1.4 / 2.0 / 0.0005 | 36.75 / 100 / 65 | 37.62 / 100 / 67 | 37.43 / 100 / 72 | 39.26 / 100 / 67 | 50.29 / 100 / 77 | 61.22 / 97 / 93 | 50.97 / 97 / 77 |
| 1.6 / 1.3 / 1.5 / 0.0005 (floor max 0.05) | 36.85 / 100 / 64 | 37.43 / 100 / 67 | 37.43 / 100 / 72 | 39.17 / 100 / 67 | 48.26 / 100 / 70 | 56.38 / 82 / 75 | 48.07 / 84 / 67 |
| **shipped** (1.6 / 1.3 / 1.5 / 0.0005, floor max 0.3) | 36.85 / 100 / 64 | 37.43 / 100 / 67 | 37.43 / 100 / 72 | 39.17 / 100 / 67 | 48.36 / 100 / 70 | 58.22 / 100 / 80 | 47.97 / 82 / 68 |

Known limits of the shipped detector:

- With noise whose level changes (last column) the end of speech is found in 82% of clips; in the
  rest the segment ends at the 20 s cap or when the user stops. Text is not lost, but it appears
  later.
- The absolute floor is -66 dBFS, so a faint voice in the background counts as speech. The model
  wrote nothing for noise-only audio in every case tried (white, low-passed and modulated noise at
  RMS 0.003 to 0.1), but background *speech* was not tested.
- Real rooms, phone microphones and the gain Android applies to `VOICE_RECOGNITION` are
  `NOT_MEASURED`.

Other negative results (dev): normalising the gain of a segment before the model made WER worse;
splitting long audio with overlapping context made WER worse than a clean cut between words.

## 8. The model is numerically fragile

The same audio does not always give the same text across runtimes, and this is a property of the
int8 model, not a bug in one implementation:

- The same upstream runtime (ONNX Runtime Web 1.22, WASM) given the float samples of a WAV file
  and the same samples rounded to 16 bits produced identical text for only **87 of 120** clips.
  The difference between those inputs is inaudible.
- On 117 of the first 120 test clips where the boundary rules do nothing: upstream WASM (16-bit
  input) equals our Kotlin text in 84; upstream equals Python onnxruntime 1.32 in 88; Python equals
  Kotlin in 77. WER on those clips: Kotlin 35.08, Python 35.22, upstream 35.17.
- Our log-mel features differ from a numpy reference by at most 4.8e-7.
- Upstream default output equals our `boundary` stage in 338 of 726 test clips; upstream's
  "whisper boost" changed the gain of 542 clips before decoding.

Consequences: exact text parity between the harness, upstream and a phone cannot be expected; the
WER of the implementations agrees within about 0.15 points; and saying the same sentence twice
into a phone can legitimately give two different texts. That matches the "inconsistent across
repeated attempts" observation without any defect in capture. On this machine the Kotlin
raw-stage WER is the same from run to run.

## 9. Parity audit: benchmark harness against the Android path

"Measured" says whether the effect of a difference was measured. Paths are relative to the
repository; `S/` is `app/src/main/kotlin/dev/patrickgold/florisboard/ime/voice/shrota/`,
`P/` is `app/src/shrota/kotlin/dev/patrickgold/florisboard/ime/voice/shrota/`, `B/` is
`benchmarks/shrota/`.

| Stage | Android path | Harness | Same? | Measured |
| --- | --- | --- | --- | --- |
| Audio source | `AudioRecord`, source `VOICE_RECOGNITION`, 16 kHz mono PCM16 (`P/ShrotaPlatform.kt` 95 to 107, read at 124) | WAV files read by `Audio.readWav` (`B/ShrotaBenchSupport.kt` 127) | **No.** Clean studio-like files, no phone microphone, no vendor processing | NOT_MEASURED |
| Sample rate and resampling | 16 kHz requested from `AudioRecord`; no resampling in app code | FLEURS and sample clips are 16 kHz; no resampling; other rates are rejected | Same | n/a |
| Sample format | int16 from `AudioRecord` | float32 WAV rounded to int16 by the harness (int16 WAV passed through) | Same after rounding | Rounding changes text in 33 of 120 clips in upstream's runtime (section 8); WER effect within noise |
| Amplitude | `samples[i] / 32768f` (`S/ShrotaRecognizer.kt` 179); no gain control or normalisation in app code | Same code path live; offline `pcm[it] / 32768f` (`B/ShrotaBench.kt` 293) | Same | Gain -20 / -30 dB measured (section 4.2); Android's own input gain NOT_MEASURED |
| Feature extraction | `S/ShrotaFeatures.kt` `compute` (109): window 400, hop 160, 80 mel, CMVN from `cmvn.json` | The same source file, compiled into the harness | Same code | Against numpy: max abs diff 4.8e-7 |
| Silence detection | `classifyBlock` (`S/ShrotaRecognizer.kt` 184), `releaseSteadyNoise` (216) | Same code | Same code, different input levels and noise | Quiet and SYNTHETIC noise measured; real rooms NOT_MEASURED |
| Trimming | Pre-roll 320 ms before detected speech; nothing else trimmed | Same code | Same | Included in live numbers |
| Segmentation | `step` (253): endpoint after 700 ms of silence, 20 s cap, `forcedSplit` (322) between words | Same code | Same | Included in live numbers |
| Chunking and timing | Capture thread reads 50 ms chunks (`S/ShrotaDictationCore.kt` 84), real time; previews only when the queue is empty (`allowPartial`, 344) | 50 ms chunks (`B/ShrotaBench.kt` 326) fed faster than real time; a preview is allowed after every chunk unless `--no-previews` | **Differs.** Final segments do not depend on previews; preview count and timing do | Preview latency measured here only; NOT_MEASURED on Android |
| Capture while the model loads | Microphone opens first; up to 15 s queued (`S/ShrotaDictationCore.kt` 87, 258, 318) | `immediate` scenario feeds the whole clip from the first sample | Same logic in unit tests; harness does not run `ShrotaDictationCore` | `AudioRecord` start delay NOT_MEASURED |
| Decoder | `ShrotaLexiconDecoder.decode` (`S/ShrotaDecoder.kt` 162), bonus and penalty at 341 to 342, default config | Same code, default config | Same | Yes (section 4.6) |
| Lexicon | `NepaliCoreLexicon.default()` plus `akshar_ne_v1.akd` through `AksharLinguisticsStore` (`S/ShrotaVoiceController.kt` 115 to 128); `akshar_ne_local.akd` is preferred if a user has one | Core lexicon plus `akshar_ne_v1.akd` loaded with `AksharDictionaryLoader` (`B/ShrotaBench.kt` 243) | Same unless the phone has a local dictionary | NOT_MEASURED for a local dictionary |
| Runtime | `onnxruntime-android` 1.22.0, 2 intra-op threads, 1 inter-op (`P/ShrotaOrtModel.kt` 54 to 55; `MODEL_THREADS` at `S/ShrotaVoiceController.kt` 63) | ONNX Runtime Java 1.22.0, linux-aarch64 native library, same session options | **Different native build** | NOT_MEASURED; section 8 says single tokens can flip |
| Model files | Bundled assets, SHA-256 pinned in `S/ShrotaModelPack.kt` (54, 60, 66) | The same files from `app/src/shrota/assets/voice/shrota/` | Same | SHA-256 below, written to every run-info file |
| Boundary rules | `ShrotaBoundaryRules.apply` (`S/ShrotaBoundary.kt` 69) from `boundary-rules.v1.json`, called at `S/ShrotaRecognizer.kt` 397 | Same code, same file (`B/ShrotaBench.kt` 240) | Same | Yes (section 4.4) |
| Unicode normalisation | None in the app | None in hypotheses; NFC only inside the scorer | Same | n/a |
| Final post-processing | `VoiceInputPanel.kt` commits each segment followed by one space (lines 265 and 297) | Segments joined by single spaces | Equivalent for scoring; the trailing space is not modelled | n/a |

SHA-256 of the files used: model `5f19f9a840ef3befa2654d43e9e05293b8696272d2f17a17e36344a403acf201`,
tokenizer `7315937d74e8b56b093c341907a2280f6088a7028d364d28365430b6e58b15de`,
CMVN `3f012f6f932cdd9c3c4a259e239ae7002c4584d0352e7924656d4454c572e04c`,
boundary rules `b7b3fb417eb064d38f1cdb62b755d9f547faace429a67a5ad18a1ee9c38abd7e`,
lexicon `071c162186492c29122d6612f7c8e8aaa7cbde7fd7d46b4a8376662ae5d0db9e`.

## 10. The example errors from the owner's phone

These are a classification by most likely cause, made by checking each expected and observed word
against the tokenizer and the lexicon. **The owner's recordings were not available, so none of
these were reproduced on audio.** No rule keyed to any of these words exists in the code.

| Expected | Observed | Most likely cause | Can this change help? |
| --- | --- | --- | --- |
| उठ्दा | उस्त | Acoustic model (expected word is in the lexicon, observed is not) | Possibly, if the right word was a close second |
| निस्किएर | नरस्कर | Acoustic model | Unlikely |
| संवर्द्धन | सम्बद्धन | Acoustic model plus lexicon gap (expected word is not in the lexicon, observed is) | No; needs the word in the lexicon |
| गर्‍यौँ | गरि्यौँ | Tokenizer cannot emit ZWJ; observed form is malformed | Partly: the penalty removes the malformed form; eyelash ra needs the orthography stage |
| सिर्जनशीलता | सिजनशीलता | Acoustic model (neither form in the lexicon) | No |
| धैर्य | धर्य | Acoustic model (expected word is in the lexicon) | Possibly |
| सूर्यविनायक | सूर्य विनयक | Word boundary plus acoustic model | Possibly (joined form is in the lexicon) |
| हिमशृङ्खला | हिम शृङ्खला | Word boundary; all three forms are valid words | No; compound joining belongs to the grammar stage |
| सम्पदाको | सम्पदाक | Acoustic model, last character lost | Possibly |
| कृषकहरूले | कृषकहरूको | Acoustic model (both are valid words) | No |
| मुस्कुराउँदै | मुस्कराउँदै | Acoustic model (expected word is in the lexicon, observed is not) | Possibly |
| गृहकार्य सक | गृह कार्यशक | Word boundary plus acoustic model (स and श) | Unlikely |
| सबैजना सँगै | सबैजनासँगै | Word boundary (the split words are known, the merged one is not) | Possibly |
| जाऔँला | जाउँला | Acoustic model or spelling variant (neither in the lexicon) | No |
| पर्‍यो | पर्यो | Tokenizer cannot emit ZWJ | No; needs the orthography stage |

## 11. Not measured

- Anything on Android: time from tap to the first captured sample, levels and processing of the
  `VOICE_RECOGNITION` source, numerical behaviour of the Android ONNX Runtime build, latency,
  memory, battery, thermals. See `benchmarks/reports/shrota-android-evaluation.md`.
- Real dictation by real speakers, accents, spontaneous speech, real noisy rooms, background
  speech. All speech here is read, clean and in-domain.
- The effect of a user's local dictionary on the decoder.
- The voice panel (`VoiceInputPanel.kt`) and the IME service were not run; only the session core
  with fake microphones and models in unit tests.
- Nothing was built with Gradle. The app sources were compiled with `kotlinc` against stubs.

## 12. Reproducing

```bash
# upstream reference (Node 22, local clone, no network)
node benchmarks/shrota/upstream/run_upstream.mjs --upstream <asr> \
  --dataset fleurs:<root>:test --out <hyp>/upstream-js/fleurs-test.jsonl

# full test split: accuracy, hypothesis files, run information
benchmarks/shrota/run.sh --dataset fleurs:<root>:test --threads 2 --no-previews \
  --upstream-hyp <hyp>/upstream-js/fleurs-test.jsonl \
  --hyp-out <hyp>/akshar-new/fleurs-test.jsonl \
  --hyp-main-out <hyp>/akshar-main/fleurs-test.jsonl \
  --run-info <hyp>/akshar-new/fleurs-test.run.json

# live simulations with previews on every 5th clip
benchmarks/shrota/run.sh --dataset fleurs:<root>:test --stride 5 --scenarios normal,immediate,pauses

# quiet speech and SYNTHETIC noise
benchmarks/shrota/run.sh --dataset fleurs:<root>:test --stride 5 --gain-db -30
benchmarks/shrota/run.sh --dataset fleurs:<root>:test --stride 5 --noise-snr 10

# tuning, dev only
benchmarks/shrota/run.sh --dataset fleurs:<root>:dev --no-live --cache <dir> --tune
benchmarks/shrota/run.sh --dataset fleurs:<root>:dev --stride 5 --tune-vad
```

Hypothesis files (`akshar.voice.hyp/1`, not normalised, `id` = `<sentence id>:<wav stem>`) and run
logs for the numbers above are outside the repository, in the benchmark data folder under `hyp/`:
`akshar-new/` (stages `raw`, `boundary`, `decoder`, `live`, `upstream`), `akshar-main/`,
`upstream-js/`, `logs/`. No audio and no dataset file is in the repository.

Disclosure about two of those files: `akshar-new/fleurs-test.run.json` and
`akshar-new/fleurs-dev.run.json` were written with `"preview_ms_p50":NaN,"preview_ms_p95":NaN`
because the runs used `--no-previews`. NaN is not valid JSON, so those two keys were removed from
the two files by hand. No other value was edited. The writer no longer emits the keys when
previews are off.
