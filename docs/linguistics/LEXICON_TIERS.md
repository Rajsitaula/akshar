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
| completion | `NepaliWordPredictor.predictCompletions`, the completions of autocorrect and of transliteration | `normal` and `penalized` (minus the completion margin) |
| transliteration | `RomanizedNepaliTransliterator` | `exact` entries only when the typed letters are the word's own romanization (with or without long vowels and the final `a`), never through a phonetic, skeleton or typo match; `penalized` entries minus `transliterationMargin` |
| neural re-ranking | `HybridTransliterationCoordinator` | a neural guess is never an exact reading, so `exact` and `never` entries are dropped; unlisted words stay |
| glide | `NepaliCoreLexicon.topEntries(limit, allowOffensive)`; `AksharSwipeTypingPolicy` for the attestation bonus | the candidate list holds `normal` entries by weight, then `penalized` ones; the bonus is the full one for a `normal` word, a smaller one for a form that is not stored and a small one for a `penalized` word |
| voice | `ShrotaCoreLexicon.bonusShare(word)` | 1 for `normal`, `voicePenalizedBonus` for `penalized`, 0 otherwise, for listed words and for forms. Never a ban |
| lookup | `NepaliCoreLexicon.lookup(text, overlay)` | is it a word, its tier, weight, variant, offensive and compound flags, whether it is a personal word, the preferred form of an alias, and for a form (`isForm`) its `root` |
| text repair | `NepaliWordForms.describe`, `NepaliPadayog`, `NepaliGrammarPostProcessor`, `NepaliSpeechPostProcessor` | `isRecognized` or `recognise`: a fragment or a misspelling is not a word and not a stem |

`NepaliCoreLexicon.contains` still answers "is listed" and is for tools only. `isRecognized(word,
overlay)` answers "is a listed or personal word": false for a fragment or a misspelling, and false
for a form that is not stored, which only `recognise` knows.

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
