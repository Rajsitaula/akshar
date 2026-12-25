# Neural-primary ranking of Romanized Nepali (experimental)

**Status: experimental.** The Android keyboard constructs `NeuralPrimaryCoordinator` for Romanized
typing when neural transliteration is switched on and its model is usable; how it is called there, and
what the platform adds around it, is section 5 of
[NEURAL_TRANSLITERATION_RUNTIME.md](NEURAL_TRANSLITERATION_RUNTIME.md). The experiment
`softProperNouns` stays off unless it is switched on in the developer tools. The model files are those
of that document, not of this one. The numbers below come from a Raspberry Pi 5 (desktop JVM); nothing
here has been measured on an Android device.

Code: `core/nepali-linguistics`, `org.akshar.linguistics.NeuralPrimaryCoordinator`
(`NeuralPrimaryTransliterator.kt`) and `org.akshar.linguistics.neural.NeuralPrimaryRanker`
(`neural/NeuralPrimaryRanker.kt`). Tests: `NeuralPrimaryCoordinatorTest`, `NeuralPrimaryRankerTest`.

## What it does

The older coordinator asks the neural model only when the rule engine is unsure, and merges at most a
few neural candidates into the rule engine's row. This one asks the model for **every** word and lets
its candidates lead. The rule engine stays in three roles:

1. its row is shown at once (stage 1) and is what the user keeps when the model is absent, fails to
   load, returns nothing or is overtaken by the next key;
2. its candidates join the pool, so aliases, colloquial short forms and personal words are never lost;
3. its own score of each candidate is evidence in the ranking.

A candidate is **never removed because the lexicon does not list it**. Three things remove a
candidate: text that is not a well-formed Devanagari word, a word the user blocked, and a listed word
that the lexicon allows only on an exact reading (or never) when the model alone offered it.

The two calls and their result types are those of the older coordinator (`stage1Immediate`,
`stage2Refine`, `Stage1Result`, `Stage2Result`), with one more argument, `isSensitiveField`, and one
more method, `endSession()`.

## The score

For every Devanagari candidate (the model's beam of 5 and up to 12 candidates of the rule engine):

```
score = max(model log-probability, best log-probability - modelDeficitCap)
      + frequencyWeight * ln(1 + frequency) + listedBonus      word listed as an ordinary candidate
        ... - penalizedCost                                    listed but penalised, or exact-only
                                                               and offered by the rule engine
      + formBonus                                              not listed, a regular form of a listed root
      + confidentUnlistedBonus                                 not known at all, model log-probability
                                                               at least confidentLogProbability
      + ruleMarginWeight * d                                   the rule engine's judgement (see below)
      + bounded boosts for the user's own words and choices
      + shifts of the context rule and the language model for the words before the cursor
```

`d` is the rule engine's own score of the candidate relative to its best one: `ln(confidence /
best confidence)` of its row, 0 for its first candidate, negative below, never under
`-ruleMarginCap`. A candidate the rule engine did not offer gets the lowest `d` of its row. The effect:
where the rule engine is sure (an alias, a short form, an everyday word far ahead of the rest) its
first candidate leads even if the model would not write it; where it only guesses between candidates
it scores almost alike, its order weighs almost nothing and the model decides.

Defaults (`NeuralRankingConfig.DEFAULT`):

| Setting | Value | Where it comes from |
| --- | --- | --- |
| `beamWidth` | 5 | the published decoding of the model |
| `ruleDepth` | 12 | fixed |
| `minTokenLength` | 2 | fixed (one letter is left to the rule engine) |
| `listedBonus` | 2.0 | value the model's authors publish for `v8_compact` |
| `confidentLogProbability` | -1.2 | value the model's authors publish for `v8_compact` |
| `penalizedCost` | 1.5 | fixed, not tuned |
| `frequencyWeight` | 0.45 | chosen on development words |
| `confidentUnlistedBonus` | 1.5 | chosen on development words |
| `formBonus` | 3.0 | chosen on development words |
| `ruleMarginWeight` | 1.5 | chosen on development words |
| `ruleMarginCap` | 6.0 | chosen on development words |
| `modelDeficitCap` | 8.0 | chosen on development words |
| `gateSlope` | 0.0 (off) | the gate of the model's authors lowered the result on development words |
| `softProperNouns` | false | owner decision: off until comparative results exist |
| `refineEnglishRows` | true | measured on development words (see "The row"); first place unaffected |

The development words are Akshar's two development sets (`benchmarks/datasets/romanized_words.jsonl`,
120 words, and `v2_realworld`, 270 words) and the development split of the independent evaluation
set (1,692 words). One setting applies to all words; no word was added to any lexicon and nothing was
tuned per word. The Nepalipi benchmark and every held-out split were not used. Over the whole range
tried the number of first-place hits changed by less than one point (3,022 to 3,117 of 4,164 word and
mode pairs in the second pass), so the exact values matter little.

## The row

At most `maxCandidates` candidates. The typed Latin word always has a place:

- **last** in Nepali-only mode and whenever the rule engine did not read the input as English;
- **first** when the rule engine reads the input as intended English (mixed-language typing). The first
  place is the rule engine's decision and this code does not change it. With `refineEnglishRows = true`
  (the default) the model is still asked and the Devanagari places behind the typed word are ranked as
  for any other word, so that a Nepali word wrongly read as English is one tap away. With
  `refineEnglishRows = false` stage 1 reports `INTENTIONAL_ENGLISH`, the model is not asked and the row
  is the rule engine's, exactly as in the older coordinator; that saves one inference for every English
  word. Measured on the development split of the independent evaluation set, mixed mode, 1,506 words
  with a Devanagari target: right within three 87.78 % with the model asked against 82.74 % without,
  within five 90.37 % against 85.59 %, first place 70.85 % in both.

A candidate of the rule engine's row that is not a word (a number in Devanagari digits, `sat` and
`७`) keeps one place just before the typed word.

### English proper nouns (experimental switch, off)

Today a lower-case input whose only English evidence is a capitalised entry of the English list
(`boston` because of `Boston`) puts the Latin word first. With `softProperNouns = true` such an input is
sent to the model, and the Devanagari candidate leads when the model's log-probability of its best
candidate reaches `softProperNounLogProbability` (-1.0); the Latin word is then second. Nothing else
changes: an input typed with a capital, a word that is English as typed, a curated code-switch word,
a Latin word the user saved and a confirmed choice of the typed form keep today's behaviour.

## Privacy

The model runs on the device and stores nothing.

- **Password fields** (`isSensitiveField = true`): the model is never asked.
- **Incognito and no-learning sessions** (`isPrivateSession = true`): the model is asked; the result
  memory is neither read nor written; nothing is learned; nothing is logged.
- **Other sessions**: results are remembered in RAM only (at most 512 words), never on disk, and never
  when personal data took part in the ranking.
- `StepRuntimeNeuralEngine` drops the scores it remembers while one word is ranked at the end of
  every call.
- **The platform must call `NeuralPrimaryCoordinator.endSession()` when an input session ends.** It
  stops work in flight and clears the result memory.

This is also recorded in `docs/THREAT_MODEL.md` (sensitive input field matrix).

## What was measured

All figures: Raspberry Pi 5, desktop. Model `v8_compact` (MIT, `NikitHamal/transliteration-lm` at
`ac9a8b83b795b9c981a8db4250cb46d893c03b25`), int8, ONNX Runtime 1.22.0, Akshar's own lexicon and
morphology, no upstream lexicon. The table is a replay of the ranking formula over recorded outputs
of the real rule engine and the real model; the runs of the Kotlin coordinator itself are in the
research report.

Independent evaluation set, development split, 1,506 words whose target is Devanagari (their Roman
input is human-attested for 522, rule-generated for 680 and AI-written for 304; none is
human-verified). First candidate right / right within three / within five, in percent:

| Engine | Nepali-only mode | Mixed mode |
| --- | --- | --- |
| Rule engine alone | 58.43 / 67.93 / 70.58 | 56.31 / 67.20 / 70.65 |
| Older coordinator (model only when unsure) | 74.17 / 87.45 / 88.84 | 68.13 / 82.01 / 84.53 |
| Model alone, no lexicon, no rules | 73.44 / 87.65 / 89.58 | 67.33 / 87.38 / 89.58 |
| **Neural-primary ranking (this code)** | **77.29 / 88.25 / 90.37** | **70.85 / 87.78 / 90.37** |

In mixed mode 166 of the 1,506 words keep the Latin word first because the rule engine reads them as
English (103 of them only through a capitalised entry). Of the 186 inputs of the same set that must
stay Latin, 174 (93.55 %) stay Latin with every engine: the neural-primary ranking does not change
the English decision.

Akshar's own development sets, mixed mode, first candidate right: 119 of 120 (rule engine 119) and
266 of 270 (rule engine 269, older coordinator 264); the right word is within the first three for all
390. The three words the rule engine has first and this ranking has second or third are `porsi`,
`tha` and `hetauda`.

Not measured: anything on Android (memory, latency, battery, cold start), glide typing, and the
effect of the language-model packs (their weight on Roman candidates is 0.0 at default settings).
