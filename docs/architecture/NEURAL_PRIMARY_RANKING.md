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
      + spellingEvidenceWeight * e                             not listed (the last two cases): how often
                                                               the word model has read this spelling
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
| `listedBonus` | 2.0 | value the model's authors publish (the same for `v8_compact` and `v11`) |
| `confidentLogProbability` | -1.2 | value the model's authors publish (the same for `v8_compact` and `v11`) |
| `penalizedCost` | 1.5 | fixed, not tuned |
| `frequencyWeight` | 0.45 | chosen on development words |
| `confidentUnlistedBonus` | 1.5 | chosen on development words |
| `formBonus` | 3.0 | chosen on development words |
| `spellingEvidenceWeight` | 0.4 | chosen on development words (2027-01-02, see "Spellings read in running text") |
| `ruleMarginWeight` | 1.5 | chosen on development words |
| `ruleMarginCap` | 6.0 | chosen on development words |
| `modelDeficitCap` | 8.0 | chosen on development words |
| `gateSlope` | 0.0 (off) | the gate of the model's authors lowered the result on development words |
| `softProperNouns` | false | owner decision: off until comparative results exist |
| `refineEnglishRows` | true | measured on development words (see "The row"); first place unaffected |

The development words are Akshar's two development sets (`benchmarks/datasets/romanized_words.jsonl`,
120 words, and `v2_realworld`, 270 words) and the development split of the independent evaluation
set (1,692 words). One setting applies to all words; no word was added to any lexicon and nothing was
tuned per word. The Nepalipi benchmark and every held-out split were not used. Of the 4,164 word and
mode pairs the committed setting has 3,114 right at first place. Over the whole grid of the vocabulary
weights the count moved between 3,022 and 3,114 (2.2 points); near the chosen values it is flat (eight
of ten neighbouring settings within three words of the best, which is 3,117 with `formBonus` 4.0), so
the exact values matter little.

### Spellings read in running text

A listed word brings its own frequency. For a word no lexicon lists, most of them names, the model's own
probability used to be all there was to choose between two spellings of the same sound. The word model the
keyboard already carries for next-word prediction (`open-sa`, built from openly licensed Nepali text) knows
how often it has read many of them, so an unlisted candidate now also gets `0.4 * e` with
`e = ln(1 + n)`, where `n` is close to the number of times the spelling stands in that text
(`NepaliTypingLanguageModel.spellingEvidence`). A spelling never read gets nothing and loses nothing, a
listed word gets nothing, and without the word model the ranking is what it was. It adds no file.

Measured with a replay of the ranking formula, first place right, in percent, 1,506 development words:

| Model and ranking | Names | Other words | Words repaired / broken against the first row |
| --- | --- | --- | --- |
| `v8_compact`, as in v0.9.0-alpha.7 | 65.9 | 88.2 | |
| `v11` | 69.4 | 88.6 | 27 / 6 |
| **`v11` with spelling evidence (this code)** | **70.2** | **88.7** | **31 / 5** |

On 753 validation words, looked at once, a count table with the same meaning gave 65.4 and 85.2 against
64.2 and 84.7 for `v8_compact`: the gain is real but small.

### The user's own choice

The last step of the ranking, here and in the rule engine alike, is
`UserLexiconOverlay.applyRomanizedChoice`. The bounded personal boost above is at most
`personalScale * 1.60` = 4.8 on a scale where the lexicon, the rule margin and the model together
separate the first two candidates by more than that for most words, so a word the user picked again
and again stayed second (measured before this step existed: first for 23 % of 300 ambiguous inputs
after five picks). The step is relative to the row instead of additive:

- each explicit pick of a candidate for the typed letters is one piece of evidence for it, counted
  up to five; a pick in a row (the second or later) takes one from every other picked candidate of
  the same letters;
- one pick is remembered and never changes the first place; two picks move the word two thirds of
  the way to the best candidate (a lead of one over another picked candidate, a third);
- from three picks, with a lead of two over any other picked candidate, the word is placed above
  the best candidate. It is then first in the rule row, first in this row, and what Space commits;
- two to four picks of another candidate reverse that, however often the first one was picked.

The typed letters are case-folded before they key a choice. A confirmed choice of the typed word
itself (intended English) is handled as before, by the rule engine's decision to keep it first.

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
  stops work in flight, clears the result memory and empties the lexicon's table of word analyses
  (`RecognitionCache`, in RAM, shared by every feature that reads the lexicon), which holds the
  candidate words of the session.
- **The table of word analyses can be emptied without the coordinator**:
  `NepaliCoreLexicon.clearRecognitionCache()` (and `recognitionCacheSize()`, a count for tests). The
  rule engine, prediction and autocorrection fill that table whether the model is on or off, so a
  platform calls it at every session end. Every lexicon object has a table of its own; a lexicon made
  from another one (alias table attached, binary index or merged dictionary over a base, another
  eligibility) starts empty and neither shares nor copies the earlier table. The call therefore
  empties the table of the lexicon it is called on and of every lexicon that one was made from, so
  that words typed before the dictionary had loaded (on the starter lexicon) go too. It does not
  reach a lexicon made from it later: call it on the object the engines hold.
- **A request that outlives its session stores nothing.** The result memory carries a session
  number that every clearing raises. A request notes the number when it begins, and its row is stored
  only if the number is unchanged, in the same atomic step as the store. If the number changed while
  the request ran, the request also empties the table of word analyses again when it ends. This does
  not depend on the platform cancelling the request. One limit: a caller that passes no generation
  and calls `stage2Refine` for a word of an earlier session after that session ended starts a new
  request, which belongs to the new session.
- **Rows ranked with another language model or context rule are not served.** The result memory
  remembers which language model and which context rule its rows were ranked with (the objects
  themselves; both are immutable). A request that comes with another one, for example after an
  optional pack finished loading, does not get the old rows, and the next store starts an empty
  memory. The key was not extended instead because the shared code has no stable identity for the
  two objects other than the objects themselves, and a hash in a text key could collide.
- The result memory is not used at all while the user's overlay holds active data (learned words,
  shortcuts, choices): such a user gets a model call for every request. A correct way to keep the
  memory is to bind it to the overlay's snapshot object in the same way as to the language model;
  that is not built, because the snapshot changes with every learned word and because rows ranked
  with personal data would then stay in RAM until the session ends.

This is also recorded in `docs/THREAT_MODEL.md` (sensitive input field matrix).

## What was measured

Figures of 2026-12-25, for the model bundled up to v0.9.0-alpha.7 and without the spelling evidence;
the change to `v11` is in "Spellings read in running text" above. Raspberry Pi 5, desktop. Model `v8_compact` (MIT, `NikitHamal/transliteration-lm` at
`ac9a8b83b795b9c981a8db4250cb46d893c03b25`), int8, ONNX Runtime 1.22.0, Akshar's own lexicon and
morphology, no upstream lexicon, no language-model pack. The table is from runs of the Kotlin
coordinator itself with its default settings; a replay of the ranking formula over recorded outputs
of the rule engine and the model gives the same numbers.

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
English (98 of them only through a capitalised entry). Of the 186 inputs of the same set that must
stay Latin, 174 (93.55 %) stay Latin with every engine: the neural-primary ranking does not change
the English decision.

Akshar's own development sets, mixed mode, first candidate right: 119 of 120 (rule engine 119) and
266 of 270 (rule engine 269, older coordinator 264); the right word is within the first three for all
390. The three words the rule engine has first and this ranking has second or third are `porsi`,
`tha` and `hetauda`.

Not measured: anything on Android (memory, latency, battery, cold start), glide typing, and the
effect of the language-model packs (their weight on Roman candidates is 0.0 at default settings).
