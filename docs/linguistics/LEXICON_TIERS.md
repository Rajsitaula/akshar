# Lexicon tiers and feature eligibility

A word being in the dictionary does not make it a good suggestion. Every Nepali lexicon entry
carries a **tier** that says what kind of entry it is, and one policy decides what each keyboard
feature may do with each tier. Code: `LexiconEligibility.kt` in `core/nepali-linguistics`
(`LexiconTier`, `LexiconFeature`, `LexiconEligibilityPolicy`, `LexiconEligibilityConfig`). Tests:
`LexiconEligibilityTest.kt` (the table), `LexiconPolicyTypingTest.kt` and
`LexiconPolicyLookupTest.kt` (every feature, on small synthetic lexicons with explicit tiers).

## Storage

The entry layout of the binary lexicon and of the TSV does not change. The flags byte is split:

- low nibble, unchanged bits: 1 offensive, 2 secondary variant (an accepted spelling that is not
  the leading one), 4 extended vocabulary, 8 compound;
- high nibble: the tier code, `(flags shr 4) and 0x0F`.

| code | tier | meaning |
|---:|---|---|
| 0 | UNCLASSIFIED | file written before tiers; read as COMMON, or RARE when bit 4 is set |
| 1 | COMMON | verified common vocabulary |
| 2 | RARE | valid rare or literary vocabulary |
| 3 | INFLECTED | a valid inflected form of a known word |
| 4 | REGIONAL | regional or colloquial vocabulary |
| 5 | PROPER_NOUN | names of people, places, organisations |
| 6 | BOUND_MARKER | postpositions and other markers that are not free words |
| 7 | UNVERIFIED | no independent evidence either way |
| 8 | FRAGMENT | suspected fragment: bare stem, cut word, glued words |
| 9 | MISSPELLING | confirmed incorrect spelling, kept only as a correction alias |

A code that a reader does not know is read as UNVERIFIED. Frequency is not part of the tier: it is
the entry weight.

A tier code is a number, not a set of bits. When two sources list the same word (the starter list
and the dictionary file, or two rows of one file) the codes are never OR-ed: a source without a
code yields to the one that has one, so a tier written in the dictionary file wins over an
unclassified starter entry (`LexiconTier.mergeFlags`).

Because the file wins, the dictionary build may not call a starter word RARE for want of corpus
counts: RARE is penalized in every feature and is never predicted as a next word. The build
therefore stores a word of the starter lists as COMMON unless a stronger rule decides
(misspelling, fragment, bound marker, unverified), and stores a little-attested regular form of
a common entry as INFLECTED, which is what `WordRecognition` derives for the same form when it
has no record (`docs/linguistics/VOCABULARY_PIPELINE.md`, section 4).

### The recognition tail

A word can be known without having a record. The binary lexicon may carry a recognition tail
(Section 6 of the file, `docs/LANGUAGE_ENGINE.md` section 4.1): an exact set of words with no
weight, no flags byte and no place in an index. Reading one costs a walk through an automaton, and
storing one costs a fraction of a record.

- `entry(word)` answers a tail word with weight 1 and the fixed flags `(7 shl 4) or 4`: tier
  UNVERIFIED, extended vocabulary. Every feature therefore treats it by the UNVERIFIED row of the
  table below with nothing written for it: recognized when typed, never replaced by autocorrect,
  never predicted, completed, swiped or used as a correction.
- `wordCount`, the indexes, the prefix scans and the swipe vocabulary are those of the records. A
  tail word is not found by a Romanized, phonetic or skeleton key.
- A tail word is not a root for the morphology unless
  `LexiconEligibilityConfig.recognitionTailRoots` is set; the default is off, and the shipped
  configuration leaves it off, because a form built on an unverified word would make more
  non-words acceptable.
- A stored record always wins over analysis, and the tail answers `entry`. The build therefore
  leaves out of the tail every word the engine already recognises from a record
  (`recognition_tail.py mark`): such a word keeps the tier of its root (INFLECTED, RARE) and is not
  lowered to UNVERIFIED by being listed.
- The membership is exact. A filter that can answer yes for a word it does not hold is not used
  for recognition.

#### A tail word and a far stronger neighbour

A tail word is a weak typed word. It is never replaced unasked, and like every weak word it may be
shown a much more common neighbour before itself (`weakTypedWordMaxEditCost` 0.60, a neighbour of
weight 350 or more). A list of recognition words also holds misspellings that the sources repeat,
and that bound is too near for some of them: `राष्टिय` is 1.45 from `राष्ट्रिय` (a halanta and a
consonant), so once the first is listed the second is no longer shown. The owner's rule is that a
recognition-only word must not "suppress a stronger correction suggestion or become an
autocorrection target". Two settings of `LexiconEligibilityConfig`, both off by default, let a
recognition-only word be shown a far stronger neighbour that an ordinary weak word is too far
from. The weight terms are those of every weak word. Neither setting replaces a word, and neither
reads a word that has a record of its own.

| setting | what it admits |
| --- | --- |
| `recognitionOnlyMissingConjunctMember` | a neighbour that is the typed word with one member of a conjunct more (`NepaliAutocorrectEngine.lacksOneConjunctMember`): the slip of leaving out a half letter or a rakar |
| `recognitionOnlyNeighbourMaxEditCost` | any neighbour up to this edit cost |

Measured on a development build that is not shipped: the base tail of the r3c list with engine
marks, 381,729 tail words (Raspberry Pi 5, desktop JVM 17; Android NOT_MEASURED). The labelled
words are the 645 valid, 41 misspelt and 37 invalid words of the vocabulary work; 103, 6 and 11 of
them are tail words in that build. "Shown first" is the first entry of the suggestion row with
nothing opted in.

| | bound of every weak word | missing conjunct member | one member more or less | wider bound 1.0 | wider bound 1.5 |
| --- | --- | --- | --- | --- | --- |
| seed record `sc-004` (`राष्टिय`): correction shown first | no | yes | yes | no | yes |
| seed corrections shown first, of 20 | 18 | 19 | 19 | 18 | 19 |
| `v2_realworld` corrections shown first, of 60 | 60 | 60 | 60 | 60 | 60 |
| false corrections of valid words, of 20 and 50 | 0 | 0 | 0 | 0 | 0 |
| valid tail words that see another word first, of 103 | 11 | 11 | 12 | 30 | 30 |
| misspelt tail words that see another word first, of 6 | 5 | 5 | 5 | 5 | 5 |
| invalid tail words that see another word first, of 11 | 0 | 0 | 0 | 4 | 4 |

- The class with a direction restores the record and costs no labelled valid word. Read in both
  directions it showed `सिर्जन` another word first, because `सिजन` is that word with a member
  less; that form was measured and is not in the code.
- The wider bound costs 19 valid tail words more (`नागरी`, `बीउ`, `रुपियाँ` among them), and the
  valid term `नेवाः` (seed `sc-033`) is shown `नेपाल` first again.
- No setting brings back an automatic replacement, and none is meant to. With the opt-in, the
  lexicon without a tail replaces 11 of the 20 seed misspellings and 44 of the 60 of `v2_realworld`
  unasked; with the tail it replaces 5 and 40, because ten of the typed misspellings are tail words
  (seed `sc-002`, `003`, `006`, `010`, `016`, `020`; `v2_realworld` `sc2-004`, `008`, `009`, `050`).
  Their correction is still shown first.
- Wrong words offered for Romanized input (26 first, 42 in the first three of the 78 labelled
  wrong words) are the same at every setting: the settings act on Devanagari that was typed.
- On a lexicon without a tail the settings change nothing: 0 of 705 development records differ.

The lexicon in the source tree has no tail yet: no pack holds a recognition list, so the build
compiles none and the binary is unchanged. The measurements, and why the first list was not
shipped, are in `docs/linguistics/VOCABULARY_PIPELINE.md`, section 2.3.

Which words go into the tail is decided at build time from the cleared production list, pack by
pack (`docs/linguistics/VOCABULARY_PIPELINE.md`): a word enters the list of the base file only when
a source of the production class shows it, and a word that only share-alike sources show goes to
the list of the `open-sa` pack.

## What each feature may do

`recognized` means the entry counts as a known word: text that equals it is left alone. The
candidate column says whether the feature may produce the entry when the user did not spell
exactly that word: `normal`, `penalized` (ranked below ordinary candidates of similar fit unless
context favours it), `exact` (only when the input maps to exactly this word), `never`.

| tier | recognized | voice | transliteration | glide | autocorrect | prediction | completion | lookup |
|---|---|---|---|---|---|---|---|---|
| COMMON, INFLECTED, PROPER_NOUN | yes | normal | normal | normal | normal | normal | normal | normal |
| RARE, REGIONAL | yes | penalized | penalized | penalized | penalized | never | penalized | normal |
| BOUND_MARKER | yes | normal | normal | penalized | never | never | penalized | normal |
| UNVERIFIED | yes | penalized | exact | never | never | never | never | exact |
| FRAGMENT, MISSPELLING | no | never | never | never | never (correctable) | never | never | never |

`prediction` is suggesting a word the user has not started to type. `completion` is finishing a
word of which the user has typed the beginning, in Devanagari or Romanized: a rare word can be
finished, after the ordinary ones, but an unverified word is never invented from a beginning.

Offensive entries (bit 1) stay recognized everywhere, so a deliberately typed or spoken word is
respected and never corrected away. Unless the user allows offensive suggestions they are capped
at `exact` for voice, transliteration and lookup, and `never` for glide, autocorrect, prediction
and completion. The user's setting is the existing "block possibly offensive" preference
(`prefs.suggestion.blockPossiblyOffensive`); the app passes its negation as `allowOffensive`.

A word the user has taught the keyboard (a personal dictionary word or a learned word of the
`UserLexiconOverlay`) outranks its tier: it is recognized and an ordinary candidate in every
feature. The offensive rule still applies to it. What may be learned, and in which fields, is
decided elsewhere and is not changed by tiers.

For voice, `never` only means that the decoder gives the word no lexicon bonus. The decoder can
still output it, because names and new words must not be blocked by the vocabulary.

## How the features ask

No feature reads a tier or the extended-vocabulary bit itself, and no feature has its own idea of
"known word". Each one asks `NepaliMorphology.recognise(text, lexicon, overlay)`
(`docs/linguistics/MORPHOLOGY.md`, section 9) and reads the answer:

- `eligibility(feature, allowOffensive)`: what the feature may do with the word, for a listed word,
  a personal word and a form that is not stored alike. `null` means the word is unknown.
- `isKnown(upTo, weakRoots)`: the boolean "is this a word".
- `tier`, `weight`, `isListed`, `isPersonal`, `isForm`, `root`.

A form that is not stored gets the tier of its root: a form of a RARE or REGIONAL root keeps that
tier, a form of an UNVERIFIED, FRAGMENT or MISSPELLING entry is UNVERIFIED, a derived word is RARE,
every other form is INFLECTED. A fragment or a confirmed misspelling is never a root, so nothing is
built on it. Tiers 7, 8 and 9 are therefore never a correct word for autocorrection, stored or not.
A stored record always wins over the rules: its tier and weight are what the features see.

For a listed entry that is already in hand, `NepaliCoreLexicon.eligibilityOf(entry or word, feature,
allowOffensive, overlay)` gives the same answer without the analysis.

| feature | where | what it does with the answer |
|---|---|---|
| autocorrect | `NepaliAutocorrectEngine` | a recognized typed word is never replaced; a candidate must be `normal` or `penalized`, and a penalized one must make up `correctionMargin`; a typed word that is correctable (misspelling, fragment) is replaced, first of all by its alias |
| finished text (speech) | `NepaliConservativeCorrector` | the same rule; a penalized candidate also needs a longer word |
| next word | `NepaliWordPredictor.predictNextWords` | only `normal` words, listed or forms; a word that is neither comes from the user's own text and is kept |
| next word, filled from the language model | `NepaliTypingLanguageModel.fillNextWords`, only when a language model pack is installed and only in the slots the row above leaves empty | the same question (`NEXT_WORD_PREDICTION`) and the same answer for a listed word or a form; a word the model knows and the lexicon does not is not offered, because it has no tier and no offensive flag, and a word on the user's block list is not offered (`docs/linguistics/LANGUAGE_MODEL.md`, section 10.2) |
| completion | `NepaliWordPredictor.predictCompletions`, the completions of autocorrect and of transliteration | `normal` and `penalized` (minus the completion margin) |
| transliteration | `RomanizedNepaliTransliterator` | `exact` entries only when the typed letters are the word's own romanization (with or without long vowels and the final `a`), never through a phonetic, skeleton or typo match; `penalized` entries minus `transliterationMargin` |
| neural re-ranking | `HybridTransliterationCoordinator` | a neural guess is never an exact reading, so `exact` and `never` entries are dropped; unlisted words stay |
| glide | `NepaliCoreLexicon.swipeEntries(limit, allowOffensive)` for the vocabulary; `AksharSwipeTypingPolicy` for the attestation bonus | the vocabulary holds every `normal` and `penalized` entry that text attests (weight above the floor), the most frequent first whatever its tier, and the starter words; the bonus is the full one for a `normal` word, a smaller one for a form that is not stored and a small one for a `penalized` word, except that a `penalized` word that is the only reading of the swiped letters is treated as the exact reading (section "The swipe vocabulary") |
| voice | `ShrotaCoreLexicon.bonusShare(word)` | 1 for `normal`, `voicePenalizedBonus` for `penalized`, 0 otherwise, for listed words and for forms. Never a ban |
| lookup | `NepaliCoreLexicon.lookup(text, overlay)` | is it a word, its tier, weight, variant, offensive and compound flags, whether it is a personal word, the preferred form of an alias, and for a form (`isForm`) its `root` |
| text repair | `NepaliWordForms.describe`, `NepaliPadayog`, `NepaliGrammarPostProcessor`, `NepaliSpeechPostProcessor` | `isRecognized` or `recognise`: a fragment or a misspelling is not a word and not a stem |

`NepaliCoreLexicon.contains` still answers "is listed" and is for tools only. `isRecognized(word,
overlay)` answers "is a listed or personal word": false for a fragment or a misspelling, and false
for a form that is not stored, which only `recognise` knows.

## The swipe vocabulary

Swipe typing can only produce a word whose Roman spelling is in its vocabulary, so what the
vocabulary admits decides what a person can swipe. Until the tier rebuild it was "the first
28,000 entries of `topEntries`", which orders by class first: every `normal` entry by weight,
then the `penalized` ones. That was harmless while the lexicon had 50,000 entries of one class.
In the rebuilt lexicon (165,474 entries) it meant:

| | Entries | In the old cut |
|---|---:|---:|
| COMMON | 5,191 | 5,191 |
| INFLECTED with corpus evidence | 16,126 | 16,126 |
| INFLECTED at the weight floor (stored, no text attests it) | 110,867 | 6,658, the first in dictionary order |
| RARE with corpus evidence | 8,184 | 0 |
| RARE at the weight floor | 22,139 | 0 |
| PROPER_NOUN | 33 | 25 |
| BOUND_MARKER | 15 | 0 |

A RARE word of weight 81 could not be swiped while an unattested form beginning with the first
letters of the alphabet could, and where the cut fell among the floor forms depended on how
many entries the tier rules had lifted. RARE says "no evidence of common use", not "known to
be rare", and it holds many everyday nouns.

`NepaliCoreLexicon.swipeEntries(limit, allowOffensive, minFrequency)` chooses by rule instead:

1. Only what `LexiconEligibilityPolicy` lets glide typing produce (`normal` and `penalized`;
   no fragment, misspelling or unverified entry, no offensive word unless the user allows it).
2. Only entries above the weight floor (`SWIPE_MIN_FREQUENCY`, one above `MorphWeights.FLOOR`):
   text attests them. The starter words are always in.
3. Ordered by weight, the tier only breaking a tie. `limit` is a memory bound
   (`AksharSwipeTypingPolicy.DEFAULT_MAX_GLIDE_LEXICON_ENTRIES`, 32,000) and not the selection:
   the bundled lexicon has 29,541 such entries, so the bound cuts nothing, and a test fails if
   it ever does. Moving one word to another tier changes no other entry of the vocabulary.

The floor forms are out as a class (110,867 would not fit and no evidence orders them). A
regular form of a starter verb is still reachable, because the policy builds those itself.

The second rule is in the fusion step of `AksharSwipeTypingPolicy`. The transliterator ranks a
`penalized` reading below a `normal` one by a margin, which is right for typed letters, where a
longer common word is one key away. In a swipe the letters are the decoder's hypothesis and
each word competes as a whole path. So when the swiped letters are spelled by a listed
`penalized` entry (its own plain spellings, as the vocabulary builder writes them) and by no
personal word, no curated alias and no `normal` entry, that entry is the exact reading: it is
ranked first for that hypothesis and gets the bonus of a listed word. A `normal` entry that
spells the same letters keeps its place.

Measured with ideal paths over the key centres on the bundled lexicon (Raspberry Pi 5, desktop
JVM 17, the real policy and matcher with stand-ins for the Android classes; nothing on a
device, and an ideal path is not a finger):

| Words swiped | Before: letters / word right | After: letters / word right |
|---|---:|---:|
| the 41 words of the regression test | 40 / 39 | 41 / 41 |
| 400 of 19,738 attested `normal` entries | 344 / 323 | 344 / 322 |
| 400 of 8,185 attested `penalized` entries | 111 / 81 | 325 / 288 |
| 400 of 1,618 starter entries | 389 / 381 | 389 / 381 |
| 400 of the 6,658 floor forms of the old cut | 374 / 368 | 91 / 96 |

Vocabulary spellings 47,663 before and 50,534 after; mean time of one decode with fusion 24.5
ms before and 28.9 ms after on that machine. The one attested `normal` word lost is a weight-9
form whose path is the same line as a RARE word of weight 77 that is now in the vocabulary; the
more frequent word wins. The floor forms lost are the price of rule 2. On a device: not
measured.

## The numbers and the switch

All numbers of tier eligibility are in one object, `LexiconEligibilityConfig`, carried by the
lexicon (`NepaliCoreLexicon.eligibility`, changed with `withEligibility(config)`). There is no
global state: an engine reads the configuration of the lexicon it was built on.

| parameter | default | meaning |
|---|---:|---|
| `tierEligibility` | `true` | the switch. `false` ignores tier codes and reads only the extended and offensive bits, as the engine did before tiers (`LexiconEligibilityConfig.TIERS_OFF`) |
| `correctionMargin` | 0.35 | what a penalized spelling correction must make up (one phonetic slip costs 0.7 on the same scale) |
| `completionMargin` | 0.55 | the same for completions of a Devanagari prefix |
| `transliterationMargin` | 0.75 | the same for Romanized lookup matches |
| `transliterationLatticeMargin` | 0.45 | a spelling generated from the typed letters that is a penalized entry |
| `transliterationCompletionMargin` | 0.40 | completions of a Romanized prefix |
| `transliterationShortFormMargin` | 1.0 | extra for a penalized entry of one or two characters that only the large dictionary lists |
| `neuralFusionMargin` | 1.0 | a first-stage candidate that is not an ordinary entry, when the neural model re-ranks |
| `voicePenalizedBonus` | 0.5 | share of the known-word bonus for a penalized word |
| `weakTypedWordMaxFrequency` | 50 | a recognized typed word that is not an ordinary candidate and has at most this weight may be shown a much more common neighbour (never replaced) |
| `weakTypedWordMinNeighbourFrequency` | 350 | least weight of such a neighbour |
| `weakTypedWordMaxEditCost` | 0.60 | greatest edit cost of such a neighbour |
| `weakFormMaxWeight` | 0 | a form that is not stored and whose derived weight is at most this is read as an unverified word; 0 turns the rule off (`MORPHOLOGY.md`, section 9) |
| `recognitionTailRoots` | `false` | `true`: the analysers also read regular forms of a word of the recognition tail |
| `recognitionOnlyMissingConjunctMember` | `false` | `true`: a typed word known only through the recognition tail may be shown a much more common neighbour that is the same word with one member of a conjunct more ("The recognition tail" above) |
| `recognitionOnlyNeighbourMaxEditCost` | 0 | above 0: such a word may be shown a much more common neighbour up to this edit cost |

The margins are the values the engine used for extended vocabulary before tiers, so a lexicon file
without tier codes behaves as it did. With such a file the switch changes one thing only:
next-word prediction no longer offers extended vocabulary.

To measure eligibility apart from vocabulary cleaning and frequency weighting, run the same
lexicon file twice: `lexicon.withEligibility(LexiconEligibilityConfig.TIERS_OFF)` and the default.

## Alias table

A misspelling reaches its preferred form through the alias table that ships next to the lexicon,
`akshar_ne_aliases_v1.tsv`: UTF-8, first line `# akshar-aliases-v1`, then rows
`input<TAB>preferred<TAB>kind`. Kinds: `misspelling`, `joiner`, `conjunct-order`, `eyelash`
(corrections) and `variant` (an accepted spelling: reported by lookup, never corrected). A kind a
reader does not know is treated like `variant`.

Code: `LexiconAliases.kt` (`LexiconAliasTable`, two sorted parallel arrays, no copy of the
dictionary). `AksharDictionaryLoader.attachAliases(lexicon, content)` attaches it; a missing,
empty or damaged file leaves the lexicon as it was. An input is never offered as output, and an
alias is followed only when its preferred form is a recognized word that is not blocked.
The Android app reads the file once in `AksharLinguisticsStore` when the Nepali lexicon loads.

## Seven properties, one lexicon

The properties below are separate questions about a word. None of them has a dictionary of its
own: each is read from the one lexicon object, from the policy, or is decided when the lexicon is
built.

| property | where it lives | read by |
|---|---|---|
| word recognition | the record table and the recognition tail of the lexicon file, the grammar rules, the personal words | `NepaliMorphology.recognise`: a record, a tail word, an analysed form of a record root or a personal word is known |
| suggestion eligibility | the tier in the flags byte of a record; a tail word has the fixed tier UNVERIFIED; a form takes the tier of its root | `LexiconEligibilityPolicy` (the table above), per feature |
| autocorrection eligibility, as a target | the same tier through the policy (only `normal` and `penalized` candidates), and the alias table for confirmed mistakes | `NepaliAutocorrectEngine`, `NepaliConservativeCorrector` |
| autocorrection eligibility, as the typed word | a run-time rule: a recognized word is never replaced; an alias input of a correction kind and tiers FRAGMENT and MISSPELLING are correctable | the same engines; no stored list of "words to correct" other than the alias table |
| contextual ranking | the pair table of the lexicon file and, when installed, a language model pack | `NepaliWordPredictor`, `NepaliTypingLanguageModel`; a model never makes a word eligible |
| spelling confidence | decided at build time: the tier rules and the spelling repairs set the tier, the secondary-variant bit and the alias kind (`variant` for an accepted alternative, a correction kind for a confirmed mistake); for the recognition lists it is the `spelling` column of the production list | the policy and `LexiconAliasTable`; the level itself is not stored |
| morphological validity | the grammar rules at run time; `engine_forms.tsv.gz` at build time, which records the stored forms the engine derives | `NepaliMorphology`, `WordRecognition` |
| distribution eligibility | build time only: the `distribution` column of the production list and the class of each source decide whether a word may be in the base file, in a pack list, or nowhere; the record of origins is in `PROVENANCE.json` and in each pack's `recognition.json` | `production_list.py`, `recognition_tail.py`, `lexicon_manifest.py`; nothing in the binary |

A confirmed incorrect form is an input of the alias table with a correction kind. It is never
offered, it is not a word of the lexicon or of the tail (the build leaves every alias input out of
the tail), and it is "known" only in the sense that the alias leads to its target. A contested or
undecided spelling is the opposite case: it is recognised when typed, is never corrected away, and
is not put forward as a correction of something else.

An accepted alternative is the third case, and it is a rule of the engine and not a row of any
table: the plural marker with a short vowel (`हरु`) on any root. Typed, such a form is a word and
nothing replaces it; no feature produces it; the suggestion row shows the typed word first and its
standard spelling second; an explicit check may ask `NepaliAutocorrectEngine.standardSpelling`.
The rules, and how a member is added, are in `MORPHOLOGY.md`, "Accepted alternatives". No record,
tail word or alias is needed for it, so the class costs no storage.

## Status

The policy, the configuration, the alias table and the lookup are in place and every feature in
the core asks the policy. The shipped lexicon carries tier codes and an alias file, both written by
the dictionary build (`docs/linguistics/VOCABULARY_PIPELINE.md`); a file without tier codes still
reads as UNCLASSIFIED: COMMON, or RARE for extended vocabulary.

Every feature of the core and the voice text stage now ask `recognise`: typing, transliteration,
autocorrection, prediction, lookup, the text repair stages and the voice bonus. The morphology and
the word-form helpers no longer accept a fragment or a misspelling as a stem.

Still to check on a device build (the files are changed but were not compiled outside CI): the
glide policy `AksharSwipeTypingPolicy`. The speech decoder reads the boolean
`ShrotaLexicon.contains` in one place and should scale its bonus by `bonusShare`.
