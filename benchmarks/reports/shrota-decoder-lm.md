# Shrota decoder: lexicon, morphology and a word language model

Date: 2026-12-24, with a follow-up of 2026-12-25 in section 11 (the delivered model files, the
rise in deletions, look-ahead, and the path that loads a model in the app). Sections 1 to 10 are
the report of 2026-12-24 and keep its numbers; where section 11 replaces a statement, it says so.
Branch `wip/ling-decoder`. Harness: `benchmarks/shrota/ShrotaDecoderLab.kt`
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
- **Follow-up (section 11).** With the delivered model files on the merged tree: 32.98% without a
  model, 31.17% with the `open-sa` file and look-ahead for the unfinished word (half A 31.79 to
  30.19, half B 34.23 to 32.21). The rise in deletions is mostly wrong fragment words that are no
  longer written, not right words lost. The app now loads a model pack when one is installed; no
  pack is committed.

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
| Unfinished word scored by look-ahead | 31.00 pack, 31.17 stand-in | not adopted on 2026-12-24: 10 words, needs a prefix index of the vocabulary whose memory was `NOT_MEASURED`. Adopted in section 11 after the index was written and measured |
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

Section 11 changes two things here: `LANGUAGE_MODEL` now scores the unfinished word by
look-ahead, and the language model part of the hook below is written (section 11.5). The
lexicon's `allowOffensive` and `overlay` and the engine's `userWords` are still not passed by
`ShrotaVoiceController`.

Integration hook as proposed on 2026-12-24 (`ShrotaVoiceController.loadEngine`):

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
- Android: nothing measured. For sections 1 to 10 the pack model's reader was compiled from the
  `wip/ling-lm2` worktree; section 11 uses the reader that is in the tree.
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

## 11. Follow-up of 2026-12-25

Tree: `wip/ling-decoder` after merging `feat/nepali-linguistic-engine` at `22bfd71a` (the lexicon
pipeline, the morphology engine and the language model reader are now in the tree). The lab is
built against that reader (`AklmFiles.map`, `AksharMixtureLanguageModel.of`); the separate reader
jar is gone. Same machine, same store, same protocol as above: **Raspberry Pi 5, desktop JVM 17,
FLEURS dev, 305 recordings, 5,216 reference words; nothing is an Android number**; FLEURS test and
`v3_heldout` were not decoded, scored or read. Unit tests on the desktop JVM: 113 of 113 pass.

The model files are the delivered ones, whose quantisation differs from the files of section 2, so
these numbers replace those of sections 5 to 7 for today's files:

| File | Bytes | SHA-256 |
| --- | --- | --- |
| `ne-base-3g.aklm` | 140,350 | `23e3a486ac9e1cc7d07d91e80c676ec7c58c74cbf8bf03d6af69c570970feb47` |
| `ne-open-sa-3g.aklm` | 4,217,181 | `c764c7d28e14509118acb5e90891a7ee2a42c3717f0008e6a69844603250a266` |
| `ne-open-sa-3g-p1e-6g.aklm` | 2,483,130 | `13f33196f8f3d0732fa5ff51f880744ae30772b5306860c7715b8d08938c6d15` |
| `ne-open-sa-2g.aklm` | 2,455,982 | `9dafab36770f536f6c96d39cbc4d1bf77503ef35e71ea5a08e85a6465da0a0b2` |
| `ne-internal-p0-3g.aklm` (internal text, **not shippable**, never committed) | 9,386,843 | `06cc16964a4013ab29f4d21f7f66ee3b0b7e2ed781233caed5ef053a90f88ece` |

### 11.1 Model sets

One command makes these tables from a list of named model sets (`lab models --sets <file>`,
`benchmarks/shrota/README.md`), so they can be made again for other model files.

Fusion as in section 6 (weight 0.2, word bonus 0.5, the unfinished word scored as a word):

| Model set | Licence class | Bytes | Words | WER % A / B / all | CER % | sub / del / ins | unknown to lexicon, right of 452 | outside the model, right: no model to this model, of total | against no model: worse / better |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| no model | | | | 31.79 / 34.23 / 32.98 | 13.41 | 1341 / 208 / 171 | 67 | | |
| `ne-open-sa-3g` | pack open-sa (CC BY-SA) | 4,217,181 | 94,301 | 30.41 / 32.41 / 31.38 | 13.28 | 1234 / 279 / 124 | 74 | 116 to 111 of 371 | 55 / 91 |
| `ne-open-sa-3g-p1e-6g` (guarded, pruned) | pack open-sa (CC BY-SA) | 2,483,130 | 94,301 | 30.26 / 32.45 / 31.33 | 13.27 | 1238 / 273 / 123 | 73 | 116 to 111 of 371 | 56 / 94 |
| `ne-open-sa-2g` | pack open-sa (CC BY-SA) | 2,455,982 | 94,301 | 30.26 / 32.45 / 31.33 | 13.27 | 1239 / 273 / 122 | 73 | 116 to 111 of 371 | 57 / 94 |
| base + open-sa, stored weights 0.221 / 0.779 | base + pack open-sa | 4,357,531 | 94,659 | 30.34 / 32.53 / 31.40 | 13.30 | 1242 / 270 / 126 | 73 | 116 to 111 of 371 | 55 / 92 |
| base + open-sa + internal, weights 0.156 / 0.574 / 0.270 (configuration 4) | **internal, not shippable** | 13,744,374 | 155,759 | 30.04 / 32.18 / 31.08 | 13.30 | 1229 / 269 / 123 | 72 | 85 to 80 of 304 | 45 / 96 |

**What the keyboard now uses with a model** (`ShrotaDecoderConfig.LANGUAGE_MODEL`: the same
weights, the unfinished word scored by look-ahead, section 11.3):

| Model set | Licence class | WER % A / B / all | CER % | sub / del / ins | unknown to lexicon, right of 452 | outside the model, right: no model to this model, of total | against no model: worse / better |
| --- | --- | --- | --- | --- | --- | --- | --- |
| no model | | 31.79 / 34.23 / **32.98** | 13.41 | 1341 / 208 / 171 | 67 | | |
| `ne-open-sa-3g` | pack open-sa (CC BY-SA) | 30.19 / 32.21 / **31.17** | 13.22 | 1236 / 258 / 132 | 79 | 116 to 110 of 371 | 48 / 103 |
| `ne-open-sa-3g-p1e-6g` (guarded, pruned) | pack open-sa (CC BY-SA) | 30.12 / 32.21 / **31.13** | 13.24 | 1239 / 256 / 129 | 78 | 116 to 111 of 371 | 49 / 103 |
| `ne-open-sa-2g` | pack open-sa (CC BY-SA) | 30.00 / 32.25 / **31.10** | 13.21 | 1235 / 257 / 130 | 76 | 116 to 110 of 371 | 47 / 104 |
| base + open-sa, stored weights | base + pack open-sa | 30.04 / 32.41 / **31.19** | 13.24 | 1240 / 253 / 134 | 76 | 116 to 111 of 371 | 48 / 104 |
| base + open-sa + internal (configuration 4) | **internal, not shippable** | 29.89 / 32.25 / **31.04** | 13.28 | 1236 / 255 / 128 | 73 | 85 to 80 of 304 | 40 / 98 |

Reading:

- The four shippable sets are within 5 words of each other (31.10 to 31.19 of 5,216 words). The
  2.5 MB files do what the 4.2 MB file does; the base model adds nothing to the pack on this set;
  the bigram file is as good as the trigram files, as in section 4 (context adds nothing here).
- The internal configuration is 3 to 8 words better than the shippable sets (31.04 against 31.10
  to 31.19), with 9.4 MB more model. That is not a result on this set (section 9), and it exists
  only with internal data: **not shippable today**.
- Words outside the lexicon are right more often with every set (67 to 73 through 79 of 452).
  Words outside the model's own vocabulary lose 5 or 6 of 371 (5 of 304 for the internal set), as
  in section 6.

Fusion weight and word bonus chosen on one half and read on the other (weights 0.1 to 0.3, bonuses
0.25 to 1, 20 settings), with look-ahead:

| Model set | best on A (weight, bonus) | WER % A | read on B | best on B | WER % B | read on A | shipped 0.2, 0.5: A / B | all 20 settings, WER % all |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| `ne-open-sa-3g` | 0.25, 0.75 | 29.52 | 32.29 | 0.3, 0.5 | 31.94 | 30.12 | 30.19 / 32.21 | 30.87 to 32.48 |
| `ne-open-sa-3g-p1e-6g` | 0.25, 1 | 29.37 | 32.57 | 0.3, 0.5 | 31.54 | 30.34 | 30.12 / 32.21 | 30.73 to 32.55 |
| `ne-open-sa-2g` | 0.25, 1 | 29.52 | 32.65 | 0.3, 0.5 | 31.86 | 30.08 | 30.00 / 32.25 | 30.94 to 32.40 |
| base + open-sa | 0.25, 0.75 | 29.56 | 32.45 | 0.3, 0.5 | 32.02 | 29.93 | 30.04 / 32.41 | 30.94 to 32.57 |
| configuration 4 (not shippable) | 0.25, 0.75 | 29.48 | 32.53 | 0.3, 0.75 | 31.70 | 29.52 | 29.89 / 32.25 | 30.58 to 32.50 |

Chosen on half A, the best setting is worse than 0.2 and 0.5 on half B for every shippable set
(32.29 to 32.65 against 32.21 to 32.41). Chosen on half B (weight 0.3, bonus 0.5), it reads 29.93
to 30.34 on half A against 30.00 to 30.19: 2 and 3 words better for two sets, 2 and 6 words worse
for the other two. No setting wins on the half it was not chosen on, so the weights stay at 0.2
and 0.5. Without look-ahead the picture is the same (`ne-open-sa-3g`: best on A is 0.2, 1 and
reads 32.93 on B against 32.41; best on B is 0.25, 0.5 and reads 30.34 on A against 30.41).

### 11.2 Why deletions rise with fusion

`lab deletions` compares two results word by word (`ne-open-sa-3g`, weight 0.2, bonus 0.5, no
look-ahead, against no model): deletions 208 to 279, substitutions 1341 to 1234, insertions 171
to 124.

| | no model | fusion |
| --- | --- | --- |
| Words written | 5,179 | 5,061 |
| of them right | 3,667 | 3,703 |
| wrong or extra | 1,512 | 1,358 |

- **Fusion writes 118 fewer words, and what it stops writing is wrong words**: 154 fewer wrong or
  extra words, 36 more right ones.
- 96 reference words are dropped that were written before; 25 that were dropped are written now.
  Of the 96, **19 were right before and 77 were already written as another word**. For those 77
  the error changed its name from substitution to deletion. Against the 19 right words lost,
  14 of the 25 words that came back are right.
- Not glued words: 10 of the 96 are glued to a written neighbour, and 10 of the 25 that came back
  were (45 before, 44 now).
- Not short function words: of the 86 that are really missing, 10 have 1 or 2 letters, 19 have 3
  or 4, **57 have 5 or more**. 18 are frequent words (unigram probability 0.001 or more), 53
  other words the model knows, 15 words outside the model.
- Not word-final: 82 are inside the sentence, 4 are the first word, none is the last.
- **They come in stretches**: 63 stand next to another missing word and 52 next to a word that is
  written wrongly; 14 follow and 13 precede a reference word the model does not know (among all
  missing words such cases go from 4 and 10 to 18 and 23). 8 recordings have three or more new
  deletions.
- The words: foreign names in Latin letters and digits the acoustic model cannot write (`marie`,
  `antoinette`, `george`, `nhk`, `000`, `100`, `11`), and long or rare forms (`बसहरूद्वारा`,
  `मोजाम्बिकको`, `चौधौं`, `आर्द्रताले`).

The mechanism: where the recogniser cannot follow the audio (a foreign name, a number, a long
rare word), the decoder without a model writes several wrong fragments. With fusion every extra
fragment is an unknown or unlikely word that costs more than the word bonus returns, so fewer
fragments survive, and the reference words of that stretch are counted as deleted instead of
substituted. Most of the rise in deletions is therefore the gain in substitutions and insertions
seen from the other side; the real cost is 19 right words. A wider beam did not lower the
deletions on 2026-12-24 (271 at beam 16 against 261 at beam 8 in that run): it is scoring, not
search.

### 11.3 Remedies

All with `ne-open-sa-3g`; fusion weight 0.2 unless stated.

| Setting | WER % A / B / all | sub / del / ins | unknown to lexicon, right of 452 | Decision |
| --- | --- | --- | --- | --- |
| no model | 31.79 / 34.23 / 32.98 | 1341 / 208 / 171 | 67 | |
| fusion, word bonus 0.5 (section 6) | 30.41 / 32.41 / 31.38 | 1234 / 279 / 124 | 74 | reference |
| word bonus 0.25 | 30.23 / 32.41 / 31.29 | 1208 / 312 / 112 | | more deletions |
| word bonus 0.75 | 30.19 / 32.61 / 31.37 | 1254 / 238 / 144 | 76 | dropped: half B worse |
| word bonus 1 | 30.15 / 32.93 / 31.50 | 1264 / 216 / 163 | 78 | dropped: half B worse |
| word bonus 1.25 | 30.38 / 33.44 / 31.86 | 1271 / 204 / 187 | 77 | dropped |
| word bonus 1.5 | 30.60 / 33.95 / 32.23 | 1286 / 178 / 217 | 77 | dropped |
| weight 0.25, word bonus 1 | 30.15 / 32.96 / 31.52 | 1250 / 244 / 150 | 74 | dropped: half B worse |
| weight 0.3, word bonus 1.25 | 30.19 / 32.96 / 31.54 | 1238 / 253 / 154 | 71 | dropped: half B worse |
| length term: 0.05 per character, word bonus 0.5 | 30.45 / 32.37 / 31.38 | 1240 / 271 / 126 | 72 | dropped: no change |
| length term: 0.1 per character, no word bonus | 30.82 / 32.18 / 31.48 | 1208 / 329 / 105 | 69 | dropped |
| length term: 0.15 per character, no word bonus | 30.79 / 32.29 / 31.52 | 1209 / 327 / 108 | 69 | dropped |
| length term: 0.1 per character, word bonus 0.25 | 30.30 / 32.14 / 31.19 | 1213 / 300 / 114 | 71 | dropped: see below |
| scored only at word ends, no look-ahead, word bonus 0.5 | 31.83 / 34.03 / 32.90 | 1190 / 421 / 105 | 67 | dropped |
| the same, word bonus 1 | 30.67 / 34.07 / 32.32 | 1224 / 333 / 129 | 68 | dropped |
| the same, word bonus 1.5 | 30.56 / 34.03 / 32.25 | 1260 / 246 / 176 | 76 | dropped |
| the same, word bonus 2 | 31.05 / 34.39 / 32.67 | 1280 / 207 / 217 | 76 | dropped |
| **look-ahead for the unfinished word, word bonus 0.5** | 30.19 / 32.21 / **31.17** | 1236 / 258 / 132 | 79 | **kept** |
| look-ahead, word bonus 1 | 29.89 / 33.12 / 31.46 | 1267 / 205 / 169 | 77 | dropped: half B worse |

- **A larger word bonus** brings deletions back to the level without a model (216 at bonus 1),
  but mostly with wrong words: between bonus 0.5 and 1, 66 deletions go away and 3 appear, while
  substitutions rise by 30 and insertions by 39, and half B gets worse at every step.
- **A length term** (a score per character of a finished word, which does not favour splitting)
  changes nothing at 0.05 and raises deletions when it replaces the word bonus. One setting (0.1
  per character with word bonus 0.25) is 10 words better than the reference on both halves, but
  the whole region of word bonus 0.25 to 0.375 scores 31.17 to 31.29 with or without the length
  term (word bonus 0.25 alone 31.29, 0.375 alone 31.27), so the term itself is worth 5 words at
  most; those settings have more deletions (280 to 312), not fewer, and where it was counted fewer
  unknown words right (71 against 74). The switch was removed from the decoder again.
- **Scoring only at word ends with look-ahead off** is the worst variant: a hypothesis that keeps
  a word open pays nothing, so words are glued and dropped (421 deletions); a word bonus large
  enough to undo that (1.5 to 2) leaves half B no better than without a model.
- **Look-ahead** scores the unfinished word with the best word it can still become (the highest
  start-of-sentence probability of any vocabulary word with that prefix), or as a word if that is
  more. It is better on both halves, for every shippable model set (section 11.1: A 30.41 to 30.19,
  30.26 to 30.12, 30.26 to 30.00, 30.34 to 30.04; B 32.41 to 32.21, 32.45 to 32.21, 32.45 to 32.25,
  32.53 to 32.41), deletions fall by 16 to 21, words outside the lexicon gain 3 to 5, right words
  rise from 3,703 to 3,722 and 9 new deletions stand against 30 that go away. With the internal
  set half B is 2 words worse (32.18 to 32.25) and half A better (30.04 to 29.89). The gain is
  about 10 words of 5,216, the same size as on 2026-12-24 with the older files (31.19 to 31.00),
  small against the limits of section 9, and consistent in direction.

Kept: look-ahead. Dropped: every other remedy. Deletions with the shipped settings: 258 against
208 without a model, with 5,090 words written against 5,179, 3,722 right against 3,667.

### 11.4 Cost

Raspberry Pi 5, desktop JVM, decoder on one thread, 3 timed passes, `ne-open-sa-3g`. Android:
`NOT_MEASURED`.

| Measure | No model | Fusion | Fusion with look-ahead (shipped) |
| --- | --- | --- | --- |
| Decode time per second of audio | 0.225 ms | 0.414 ms | 0.445 ms |
| Decode time per segment, mean / p50 / p95 / max | 2.31 / 2.05 / 4.59 / 10.36 ms | 4.25 / 3.66 / 8.77 / 19.36 ms | 4.56 / 3.92 / 9.35 / 18.76 ms |

Per model set, shipped settings (decode time from the model-set run, which times each set once
and is noisier than the table above; load time is `AklmFiles.map` with the checksum pass, files
in the page cache):

| Model set | Decode ms per second of audio | Load ms | Heap added by loading, MB | Look-ahead index: build ms | Look-ahead index: heap MB |
| --- | --- | --- | --- | --- | --- |
| `ne-open-sa-3g` | 0.41 to 0.42 | 15 to 77 | 0.0 | 132 to 199 | 4.4 |
| `ne-open-sa-3g-p1e-6g` | 0.41 to 0.42 | 9 to 11 | 0.0 | 92 to 140 | 4.4 |
| `ne-open-sa-2g` | 0.40 to 0.41 | 9 to 10 | 0.0 | 69 to 72 | 4.4 |
| base + open-sa | 0.57 to 0.58 | 66 to 168 | 1.1 | 237 to 266 | 5.1 |
| configuration 4 (not shippable) | 0.75 to 0.76 | 176 to 197 | 3.9 | 618 to 633 | 10.0 |

Ranges are the two or three runs of this follow-up. A mapped model adds no managed heap; a
mixture adds its id translation tables. The look-ahead index (`ShrotaVocabularyBound`: the sorted
words in one character array and a range-maximum tree of their scores) is the one heap cost of
the shipped settings: 4.4 MB for 94,301 words on the desktop JVM. In the app it is built when the
voice engine loads and freed with it. The live pipeline's real-time factor and latency were not
measured again; section 7 has them for fusion without look-ahead.

### 11.5 The path that loads a model in the app

`ShrotaVoiceController.loadEngine` looks for language model packs in the APK's assets
(`ime/lm/ne_NP/<pack>/` with `PACK.json`, the licence file it names and one `.aklm` file), maps
the model file in place, mixes several packs with the weights stored in their files, and hands
the model and its look-ahead index to the engine. `docs/linguistics/LANGUAGE_MODEL.md`,
section 6.1, has the rules. Following the owner's approval of 2026-12-25, the pruned 2.5 MB
`open-sa` pack (`ne-open-sa-3g-p1e-6g.aklm`, CC BY-SA 4.0, 2,483,130 bytes, 94,301 words) is now
bundled at `app/src/main/assets/ime/lm/ne_NP/open-sa/` in every edition; any failure still falls
back cleanly to no model, and nothing is downloaded.

**Bundled pack live + text-stage verification (2026-12-30, Raspberry Pi 5 desktop JVM 17, not
Android; FLEURS dev only, 305 clips, 5,216 reference words):** through the live pipeline plus
`ShrotaBenchAksharTextStage`, `live` WER drops from 32.84% to 30.89% (-1.95 pp; half A 31.72% to
29.85%, half B 34.03% to 31.98%; 50 right->wrong, 101 wrong->right) and `grammar`/`punct` WER
drops from 32.67% to 30.71% (-1.96 pp; half A 31.46% to 29.48%, half B 33.95% to 32.02%; 47
right->wrong, 95 wrong->right). On cached FLEURS dev (`lab time`, 3 passes, single thread), decode
time moves from 0.304 to 0.482 ms/s of audio, file map load is 38 to 62 ms (~0 MB managed heap),
and `ShrotaVocabularyBound` builds in 217 ms using 4.4 MB of heap.

- Compiled with kotlinc and unit-tested on the desktop JVM: the pack loader and its holder
  (`LanguageModelPacks.kt`, tests on both `tools/lm/fixture/` and the bundled `open-sa` pack),
  the look-ahead index, the decoder and the dictation core.
- Type-checked with Android stubs on the desktop and built in CI: `AksharLanguageModels.kt`,
  `ShrotaVoiceController.kt` and the `noCompress += "aklm"` rule in `app/build.gradle.kts`.
- Not run on a physical phone yet: a model read from an APK on a device, its load time, the index
  build time and memory on a phone, and dictation with a model on a phone.

To reproduce this section:

```bash
benchmarks/shrota/run.sh lab models --store <stores>/fleurs-ne_np-dev --dataset fleurs:<root>:dev \
  --sets <sets.txt> --model-root <folder of the .aklm files> [--with partial=word,bound=0]
benchmarks/shrota/run.sh lab deletions --store <stores>/fleurs-ne_np-dev --dataset fleurs:<root>:dev \
  --lm akshar:<ne-open-sa-3g.aklm> --config plain:beam=8 --config fusion:alpha=0.2,beta=0.5,partial=word
```
