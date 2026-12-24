# Shrota decoder: lexicon, morphology and a word language model

Date: 2026-12-24. Branch `wip/ling-decoder`. Harness: `benchmarks/shrota/ShrotaDecoderLab.kt`
(`benchmarks/shrota/README.md`, section "Decoder lab").

Every number here was produced on one machine: **Raspberry Pi 5 Model B, Linux aarch64, 4 cores,
desktop JVM 17**, running the app's own Kotlin sources. **Nothing here is an Android number.**
Decode time, latency and memory on a phone are `NOT_MEASURED`.

The acoustic model was run once. What the live recognizer hands to the decoder (the log-probability
frames of every segment) was stored, and every experiment replays decoding from that store. Replaying
the decoder of that day gives the stored live text for 305 of 305 recordings, so a replayed number
is the number of the whole pipeline. The model weights were not touched.

Data: FLEURS Nepali **dev**, 305 recordings, 318 segments, 3,264.7 s, 5,216 reference words. Weights
were chosen on dev only: on half A and read on half B, then the reverse (halves are made of
sentences, so the recordings of one sentence stay together). FLEURS **test** and `v3_heldout` were
not decoded for any experiment, scored or read. The test split was captured once (726 recordings,
hashes only, no text stored) and is untouched since.

## 1. Summary

- **Baseline.** The decoder with the lexicon rebuilt from open sources writes dev at **33.03% WER**.
  With the old lexicon it was 32.99% in the original pipeline and is 33.07% with today's engine.
  Removing the quarantined word lists cost nothing measurable in voice typing.
- **Headroom.** The right text is often among the hypotheses the search already has: the best of
  the 8 kept hypotheses is at 30.00% WER, the best of 64 (beam 64) at 26.67%.
- **A word language model helps when it is large enough.** Shallow fusion with the `open-sa` pack
  model (OpenSLR 54 transcripts, Wikipedia, Wikibooks; CC BY-SA 4.0; 94,301 words) gives
  **31.31% WER** against 32.96% without a model, better on both halves (30.38 against 31.68, 32.29
  against 34.31), and words outside the lexicon are right more often, not less (sections 5 and 6).
  Its 1.27 MB pruned build gives the same (31.29%).
- **The default build's model alone does not qualify.** The `base` model (4,761 words, production
  sources) gives at most 0.76 points and makes words outside the lexicon worse at every weight
  measured. The
  decoder therefore ignores a model that knows fewer than 50,000 words.
- **So the gain is not in the default build today.** It needs the separately licensed `open-sa`
  pack. No model built from `internal` data exists: that row is `NOT_MEASURED`.
- **Most of the gain is word frequency, not context.** A unigram model gives as much as the
  trigram on this set, and context across segments gives nothing.
- **Measured and not adopted:** frequency-weighted lexicon bonus, confusion-aware alternatives
  (vowel length, nasal spelling, न/ण, श/स/ष, ब/व, aspiration, merged and split words), N-best
  rescoring, stem backoff for unseen inflections, same-text merging, wider beams, context across
  pauses. None beat the plain setting by more than 10 words of 5,216 (section 4).
- **Cost on this machine:** decoding goes from 0.19 to 0.34 ms per second of audio; the live
  pipeline's real-time factor from 0.206 to 0.208. The pack model loads in 37 to 62 ms.
- Coverage of the vocabulary is not voice accuracy: every claim here is a measured word error rate.

## 2. What the decoder is given

| Resource | Used as | Licence class |
| --- | --- | --- |
| Lexicon `akshar_ne_v1.akd` (open sources only, tiers) | known-word bonus by tier share | production |
| Old lexicon, commit `de72ea7c` (with the quarantined lists) | comparison only, never shipped | quarantined |
| Morphology (`NepaliMorphology.isRecognised`) | known-word test for unlisted forms | production |
| `ne-base-3g.aklm`, 140,350 bytes, 4,761 words, sha256 `789da419…` | language model | production |
| `ne-open-sa-3g.aklm`, 4,217,177 bytes, 94,301 words, sha256 `3436c271…` | language model | pack (CC BY-SA 4.0) |
| `ne-open-sa-3g-c40.aklm`, 1,268,141 bytes, 94,301 words, sha256 `8ab487ae…` | language model, pruned | pack (CC BY-SA 4.0) |
| Stand-in trigram (Wikipedia, 185,246 words) | harness only, for the first grids | not shipped |
| A model with `internal` data (IndicCorp v2, web crawl) | none exists | `NOT_MEASURED` |

No text from a benchmark reference went into any lexicon, model or rule. The language model
builder removes sentences that share eight consecutive words with a benchmark reference. Nepali
Wiktionary text was not used.

The model files were rebuilt by their owner while this work ran. The grids of sections 4 and 5
used the builds current at the time (`ne-open-sa-3g.aklm` was 4,223,513 bytes, sha256 `a199d044…`,
in the first runs); the final table of section 6 uses the files above, copied aside first. Between
builds the shipped setting did not move (31.19%); one other setting moved by two words.

## 3. Baseline, lexicon and oracle

| Decoder (no language model) | WER % | CER % | sub / del / ins |
| --- | --- | --- | --- |
| Greedy CTC | 34.43 | | |
| Beam search, no lexicon | 34.26 | | |
| Old lexicon, original pipeline (stored live text) | 32.99 | | 1344 / 200 / 177 |
| Old lexicon, today's engine | 33.07 | | 1344 / 207 / 174 |
| **Clean lexicon (baseline of this report)** | **33.03** | 13.40 | 1344 / 210 / 169 |
| Clean lexicon, bonus by tier share, strict morphology (**shipped now**) | 32.96 | 13.42 | 1341 / 210 / 168 |

Clean against old lexicon: 11 words worse, 8 better. First word right in 71.5% of recordings, last
word in 87.2%. Reference words by class with the clean lexicon: known to lexicon or morphology
77.2% right (3,596 of 4,657), unknown 14.6% (66 of 452), not writable by the model 0 of 107.

How much the bonus depends on the lexicon: none 34.26, old 33.07, clean 33.03. With the pack
model: none 32.57, old 31.31, clean 31.19. The bonus is worth about 1.2 to 1.4 points with either
lexicon; which of the two lexicons is used changes 0.04 to 0.12 points.

Bonus per character (clean lexicon): 0.05 gives 33.63, 0.10 33.22, **0.15 33.03**, 0.20 33.03,
0.30 32.78 with more insertions. Kept at 0.15.

Bonus by tier share (a penalized word gets half the bonus): 32.96 against 33.03, 4 words worse and
6 better; with the pack model 31.31 against 31.19. Strict against lenient morphology: 1 word
better without a model, 1 with. Both are neutral for accuracy. They are shipped because the
lexicon's tier policy asks the decoder not to favour rare, regional or unverified words as much as
ordinary ones, not because they lower the error rate.

Oracle: the lowest error rate reachable by always picking the best of the N best hypotheses.

| Beam | N=1 | N=4 | N=8 | N=16 | N=32 | N=64 | reference words found at largest N % |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 8 | 33.03 | 30.81 | 30.00 | | | | 72.89 |
| 16 | 32.98 | 30.62 | 29.52 | 28.78 | | | 74.08 |
| 32 | 32.98 | 30.48 | 29.43 | 28.39 | 27.76 | | 75.10 |
| 64 | 32.86 | 30.37 | 29.24 | 28.26 | 27.32 | 26.67 | 76.28 |
| 8, acoustic only | 34.41 | 32.17 | 31.19 | | | | 71.17 |
| 64, acoustic only | 34.41 | 32.27 | 31.06 | 30.18 | 29.14 | 28.36 | 74.18 |
| 64, old lexicon | 32.94 | 30.46 | 29.24 | 28.24 | 27.38 | 26.74 | 76.23 |

About 24% of the reference words are in no hypothesis at beam 64: those errors are acoustic and no
decoder change reaches them. The best of the 8 kept hypotheses is 3.0 points better than the first;
the shipped setting with the pack model gains 1.8 points.

## 4. Variants, each measured alone

All on dev with the clean lexicon; "pack" is `ne-open-sa-3g`, "base" `ne-base-3g`, "stand-in" the
harness model. The reference setting with a model is fusion, weight 0.2, word bonus 0.5, beam 8.

| Variant | Result (WER % all, or as stated) | Decision |
| --- | --- | --- |
| Shallow fusion, pack | 31.19 (33.03 without) | **adopted**, section 5 |
| Shallow fusion, base | 32.27 at best | not adopted: harms unknown words |
| Shallow fusion, stand-in | 31.38 | harness only |
| N-best rescoring instead of fusion, pack | 32.15 at beam 8, 31.60 at beam 16 | not adopted: less gain, more time |
| Rescoring on top of fusion, pack | 31.00 to 31.23 | not adopted: within 10 words |
| End-of-sentence score | -0.08 to +0.08 | not adopted |
| Lexicon bonus replaced by the model (bonus 0) | 32.57 | bonus stays on top |
| Lexicon bonus 0.2 with the model | 31.12 | kept at 0.15: within 4 words |
| Model order 1 / 2 / 3, stand-in | 31.27 / 31.44 / 31.38 | context adds nothing here |
| Unfinished word not scored | 32.82 | not adopted |
| Unfinished word scored by look-ahead | 31.00 pack, 31.17 stand-in | not adopted: 10 words, needs a prefix index of the vocabulary whose memory is `NOT_MEASURED` |
| Floor on the cost of one word, -6 / -10 | 32.53 / 32.80 | no floor (-20) |
| Same-text merging | 31.08 | not adopted: within 6 words, more time |
| Beam 4 / 16 with the model | 31.52 / 31.08 | beam 8: 16 costs 70% more time for 6 words |
| Beam 16 / 32 / 64 without a model | 32.98 / 32.98 / 32.86 | beam 8 |
| Pieces per frame 3 / 8, stand-in | 31.35 / 31.38 | 5 |
| Unseen inflection scored through its stem | 31.23 to 31.33 pack, 32.17 to 32.21 base (32.36 off) | not adopted: no gain with the pack |
| Context across pauses, 500 to 5,000 ms | no word changed | off |
| Context across forced 8 s segments (311 forced splits) | 31.79 with, 31.81 without | kept as is, no gain |
| Frequency-weighted lexicon bonus 0.5 / 1 / 2 / 3 | 33.01 / 33.05 / 33.84 / 35.26 | **removed** from the code |
| Confusion-aware alternatives, per kind | below | **removed** from the code |
| User word bonus | section 5 | **adopted** with a model, 0.2 per character |

Confusion-aware alternatives: after the search, every word of the final text was compared with its
single-edit neighbours of one confusion kind (and with merged or split neighbours), each scored by
a CTC forward pass over the word's frames plus lexicon and model, and replaced only above a margin.

| Kind | No model, margin 0 / 4 | Pack, margin 2 / 4 | Stand-in, margin 0 |
| --- | --- | --- | --- |
| off | 33.03 | 31.19 | 31.38 |
| Vowel length | 33.21 / 33.11 | 31.65 / 31.58 | 32.00 |
| Nasal spelling | 33.03 / n.m. | n.m. | 31.38 |
| न/ण | 33.03 / n.m. | n.m. | 31.38 |
| श/स/ष | 32.99 / 33.01 | 31.17 / 31.17 | 31.40 |
| ब/व | 33.03 / 33.03 | 31.25 / 31.25 | 31.44 |
| Aspiration | 33.30 / 33.19 | 31.33 / 31.29 | 31.67 |
| Merged words | 33.44 / 33.44 | 31.52 / 31.50 | 31.69 |
| Split words | 33.26 / 33.03 | 31.40 / 31.25 | 31.63 |
| All kinds | 33.93 / n.m. | n.m. | 32.84 |

(n.m.: that cell was not run.) No kind is better than off by more than two words; vowel length,
aspiration and merging are clearly worse. The lexicon and the model cannot tell `ि` from `ी` where
both spellings are words, and the acoustic scores of the two are close by construction. The code is
in history at commit `8e211e29` and is not in the tree.

## 5. The language model by licence class

Fusion weight and word bonus, WER % on half A / half B / all (without a model: 31.68 / 34.47 / 33.03):

| Weight, bonus | base (production) | pack `open-sa` | base + pack mixed | stand-in (not shipped) |
| --- | --- | --- | --- | --- |
| 0.1, 0 | 31.35 / 33.24 / 32.27 | 30.79 / 32.65 / 31.69 | 30.90 / 32.93 / 31.88 | 31.75 all |
| 0.1, 0.5 | 31.31 / 33.56 / 32.40 | 30.67 / 32.81 / 31.71 | 30.71 / 32.96 / 31.81 | |
| 0.15, 0.5 | 31.16 / 33.68 / 32.38 | 30.38 / 32.53 / 31.42 | | 30.23 / 32.89 / 31.52 |
| **0.2, 0.5** | 31.49 / 33.91 / 32.67 | **30.00 / 32.45 / 31.19** | 29.93 / 32.57 / 31.21 | 30.34 / 32.49 / 31.38 |
| 0.2, 1 | 30.79 / 34.11 / 32.40 | 30.04 / 32.69 / 31.33 | 30.12 / 32.89 / 31.46 | 29.89 / 33.08 / 31.44 |
| 0.25, 0.5 | | 30.26 / 32.14 / 31.17 | | 30.30 / 32.73 / 31.48 |
| 0.3, 1 | 31.83 / 34.62 / 33.19 | 30.15 / 31.98 / 31.04 | 30.08 / 32.65 / 31.33 | 31.50 all |
| 0.4, 1 | 33.81 / 35.89 / 34.82 | 30.82 / 32.77 / 31.77 | 30.97 / 32.93 / 31.92 | |

Pack model, chosen on one half and read on the other (16 settings, weight 0.15 to 0.3, bonus 0.25
to 1): best on A is 0.25, 1 and gives B 32.53 (34.47 without); best on B is 0.3, 1 and gives A
30.15 (31.68 without). All 16 settings are between 31.04 and 31.73 on the whole split. Shipped:
0.2, 0.5, the lowest weight of that flat region, because a higher weight deletes more words (261
deletions at 0.2, 0.5; 344 at 0.3, 0.5) and is harder on words the model has never seen.

What happens to words the vocabulary does not hold (right / total, whole dev split):

| Setting | unknown to lexicon and morphology | outside the model's vocabulary | right before, wrong now | wrong before, right now |
| --- | --- | --- | --- | --- |
| no model | 66 / 452 | pack 116 / 371, base 880 / 1,692 | | |
| pack, 0.15, 0.5 | 75 / 452 | 112 / 371 | 31 | 92 |
| **pack, 0.2, 0.5** | **75 / 452** | **112 / 371** | 47 | 103 |
| pack, 0.3, 1 | 68 / 452 | 105 / 371 | 67 | 138 |
| pack pruned to 1.27 MB, 0.2, 0.5 | 75 / 452 | 114 / 371 | 49 | 97 |
| base + pack mixed, 0.2, 0.5 | 74 / 452 | 112 / 371 | 43 | 98 |
| base, 0.1, 0.25 | 62 / 452 | 866 / 1,692 | 36 | 49 |
| base, 0.2, 0.5 | 56 / 452 | 819 / 1,692 | 103 | 74 |

With the pack model, words the lexicon does not know come out right more often (66 to 75), on both
halves (A 33 to 41, B 33 to 34). Words outside the model's own vocabulary lose 4 of 371 (A 73 to
74, B 43 to 38). Words of four letters or more that neither the lexicon nor the model knows: 23 of
190 right without the model, 25 with it. The open path for unseen names and new words stays open.
With the base model every one of these counts goes down, which is why it is not used alone.

Pruned builds of the pack model at 0.2, 0.5: 4.2 MB 31.19, 2.7 MB 31.15, 1.7 MB 31.15, 1.4 MB
31.13, **1.27 MB 31.13**. The n-grams above unigrams carry almost none of the gain on this set.

User words: reference words of four letters or more that neither lexicon nor model knows were
split in two; one half went on a user list together with never-spoken distractors.

| Setting | listed words right | unlisted control words right | other words: worse / better | distractors written |
| --- | --- | --- | --- | --- |
| pack, no list | 13 / 97 | 12 / 93 | | |
| pack, list, 0.1 or 0.2 per character | 16 / 97 | 12 / 93 | 0 / 0 | 0 |
| pack, list, 0.4 per character | 18 / 97 | 12 / 93 | 0 / 0 | 0 |
| base, no list | 27 / 179 | 24 / 162 | | |
| base, list, 0.2 per character | 46 / 179 | 24 / 162 | 1 / 2 | 0 |
| base, list, 0.4 per character | 49 / 179 | 24 / 162 | 1 / 2 | 0 |
| no model, no list | 12 / 97 | 11 / 93 | | |
| no model, list, 0.1 / 0.2 / 0.4 per character | 16 / 17 / 18 of 97 | 11 / 93 | 0 / 0 | 0 |

Shipped with a model: 0.2 per character. Without a model the list bonus is 0; there the user's
words can go through the lexicon overlay, which gives them the known-word bonus of 0.15 per
character (the measured range 0.1 to 0.2 gives 16 to 17 of 97). The distractors are artificial
strings; the boost has not been tried on a real personal dictionary.

## 6. Final settings, measured again after the last code change

Unit tests on the desktop JVM: 100 of 100 pass (13 classes). The settings of before this change
(`share=0,morph=lenient`) give the baseline numbers again exactly (33.03%, 1344 / 210 / 169), so
removing the unused switches changed nothing else. Model files are the pinned copies of section 2.

| Setting | Model | WER % A / B / all | CER % | sub / del / ins | first / last word % |
| --- | --- | --- | --- | --- | --- |
| Before this change (flat share, lenient morphology) | none | 31.68 / 34.47 / 33.03 | 13.40 | 1344 / 210 / 169 | 71.5 / 87.2 |
| **Shipped** | none | 31.68 / 34.31 / **32.96** | 13.42 | 1341 / 210 / 168 | 72.1 / 87.2 |
| **Shipped** | pack, 4.2 MB | 30.38 / 32.29 / **31.31** | 13.25 | 1239 / 271 / 123 | 72.1 / 86.6 |
| Shipped | pack pruned, 1.27 MB | all 31.29 | 13.37 | 1238 / 276 / 118 | 70.8 / 86.9 |
| Shipped | base + pack mixed | all 31.23 | 13.26 | 1241 / 265 / 123 | 71.8 / 87.2 |
| Same settings forced on the base model alone (the guard prevents this) | base | all 32.80 | 13.46 | 1276 / 315 / 120 | 68.2 / 86.9 |

Shipped with the pack model against shipped without: 58 words that were right are wrong, 99 that
were wrong are right. Words unknown to lexicon and morphology: 66 to 74 right of 452 (half A 33 to
39, half B 33 to 35). Words outside the model's vocabulary: 117 to 112 of 371 (A 73 to 74, B 44 to
38). Deletions rise from 210 to 271 and insertions fall from 168 to 123; the last word is right in
86.6% of recordings instead of 87.2% (two recordings). The base model alone at these settings:
unknown words 66 to 56, 114 words worse and 74 better, first word 72.1% to 68.2%.

The half B loss on words outside the model's vocabulary (6 of 181) is the one place where the
model costs unseen words something. It is smaller than the gain on words outside the lexicon, but
it is a cost, and section 9 says what would settle it.

Examples, shipped decoder against shipped decoder with the pack model (reference word, then what
was written; recording ids in the run output):

Each line is what was written before, then what is written now.

- Better, glued words separated: `विशेषगरी` to `विशेष गरी`, `सम्झौतापत्रमा` to `सम्झौता पत्रमा`.
- Better, a near-miss spelt as the word: `नितृत्व` to `नेतृत्व`, `परिभाचित` to `परिभाषित`, `एडाम` to `एडम`.
- Worse, the first part of a correct joined form dropped: `गर्नुपर्दछ` to `पर्दछ`, `कुराहरूभन्दा` to
  `भन्दा`, `सक्नुअघि` to `अघि`.
- Worse, a short word deleted: `अझ` to nothing (twice), `लिए` to nothing.
- Worse, a correct less frequent form replaced by a frequent one: `विस्तारले` to `विस्तारै`.

## 7. Cost (Raspberry Pi 5, desktop JVM, single thread for the decoder)

| Measure | No model | With the pack model |
| --- | --- | --- |
| Decode time per second of audio | 0.19 ms | 0.34 ms (0.32 in an earlier run) |
| Decode time per segment, mean / p50 / p95 / max | 2.0 / 1.7 / 4.1 / 10.2 ms | 3.5 / 2.9 / 7.3 / 18.0 ms |
| Added per segment, mean | | 1.5 ms |
| Live pipeline real-time factor, previews on (31 recordings, 2 threads) | 0.2058 | 0.2076 |
| Decoder's share of the live pipeline | 0.54% | 1.04% |
| Preview latency p50 / p95 | 118 / 399 ms | 128 / 401 ms |
| Finalize latency p50 / p95 | 234 / 639 ms | 220 / 642 ms |
| Peak resident memory of the JVM, whole pipeline | 633 MB | 635 MB |
| Model file | | 4.2 MB (1.27 MB pruned) |
| Model load time / heap after load | | 37 to 62 ms / about 5 MB (24 ms / about 2 MB pruned; base + pack mixed 392 ms / about 7 MB) |

Beam 16 with the model costs 0.55 ms per second of audio. The same measures on Android:
`NOT_MEASURED`. The JVM's resident memory is dominated by the runtime and the acoustic model and
says nothing about a phone.

## 8. What ships in the code

- `ShrotaDecoderConfig()` (no model): as before, except that the known-word bonus is multiplied by
  the lexicon's tier share and unlisted forms are judged by `NepaliMorphology.isRecognised`.
  32.96% against 33.03% on dev: 4 words worse, 7 better.
- `ShrotaDecoderConfig.LANGUAGE_MODEL`: fusion weight 0.2, word bonus 0.5, user word bonus 0.2 per
  character. Used only when `ShrotaEngine.languageModel` returns a model with at least
  `MIN_LANGUAGE_MODEL_WORDS` (50,000) words. Without a model nothing else changes.
- Switches that stay in `ShrotaDecoderConfig`, all off, because the harness reproduces this report
  with them: rescoring, end-of-sentence weight, partial-word modes, word floor, stem backoff,
  same-text merging, context across pauses, preview settings.
- Removed after measurement: the frequency-weighted bonus and the confusion-aware alternatives.

Integration hook (Android code, not written here; `ShrotaVoiceController.loadEngine`):

```kotlin
val lexicon = ShrotaCoreLexicon(
    allowOffensive = { !prefs.suggestion.blockPossiblyOffensive.get() },
    overlay = { /* the user's word overlay, or null */ },
) { AksharLinguisticsStore.nepaliLexicon }
ShrotaEngine(
    model, cmvnJson, tokenizer, rules, lexicon,
    languageModel = { /* the linguistics store's loaded model, or null; must not block or load */ },
    userWords = null, // or a ShrotaLexicon over the user's own words
)
```

The supplier is called once per dictation on the worker thread. The model belongs to the
linguistics store, is shared with prediction and correction, and is never closed by the voice
code. A dictation that starts before the model is loaded runs without it.

## 9. Limits

- One read-speech set of 305 recordings. A difference under about 0.3 points (15 words) is not a
  result. No conversational or noisy speech, no owner recordings, and FLEURS has few personal
  names: the cost to unseen words (section 6) needs a set with names to be settled.
- The final settings were not run on FLEURS test. That is one run for whoever accepts the change.
- Android: nothing measured. The pack model's reader was compiled from the `wip/ling-lm2` worktree.
- The 50,000-word guard rests on two models (4,761 and 94,301 words).
- The language model cannot restore characters the acoustic model cannot write (107 reference
  words), and it does not fix the vowel-length and aspiration confusions (section 4).

## 10. Reproduce

```bash
benchmarks/shrota/run.sh lab capture --dataset fleurs:<root>:dev --store <stores>/fleurs-ne_np-dev
benchmarks/shrota/run.sh lab oracle --store <stores>/fleurs-ne_np-dev --dataset fleurs:<root>:dev
benchmarks/shrota/run.sh lab grid --store <stores>/fleurs-ne_np-dev --dataset fleurs:<root>:dev \
  --lm akshar:<ne-open-sa-3g.aklm> --base beam=8 --vary alpha=0.15:0.2:0.25:0.3 --vary beta=0.25:0.5:0.75:1
benchmarks/shrota/run.sh lab eval --store <stores>/fleurs-ne_np-dev --dataset fleurs:<root>:dev \
  --lm akshar:<ne-open-sa-3g.aklm> --examples 12 \
  --config before:beam=8,share=0,morph=lenient --config shipped:beam=8 --config model:alpha=0.2,beta=0.5
```
