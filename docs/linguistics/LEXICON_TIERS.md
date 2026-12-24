# Lexicon tiers and feature eligibility

A word being in the dictionary does not make it a good suggestion. Every Nepali lexicon entry
carries a **tier** that says what kind of entry it is, and one policy decides what each keyboard
feature may do with each tier. Code: `LexiconEligibility.kt` in `core/nepali-linguistics`
(`LexiconTier`, `LexiconFeature`, `LexiconEligibilityPolicy`), tests in `LexiconEligibilityTest.kt`.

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

## What each feature may do

`recognized` means the entry counts as a known word: text that equals it is left alone. The
candidate column says whether the feature may produce the entry when the user did not spell
exactly that word: `normal`, `penalized` (ranked below ordinary candidates of similar fit unless
context favours it), `exact` (only when the input maps to exactly this word), `never`.

| tier | recognized | voice | transliteration | glide | autocorrect | prediction | lookup |
|---|---|---|---|---|---|---|---|
| COMMON, INFLECTED, PROPER_NOUN | yes | normal | normal | normal | normal | normal | normal |
| RARE, REGIONAL | yes | penalized | penalized | penalized | penalized | never | normal |
| BOUND_MARKER | yes | normal | normal | penalized | never | never | normal |
| UNVERIFIED | yes | penalized | exact | never | never | never | exact |
| FRAGMENT, MISSPELLING | no | never | never | never | never (correctable) | never | never |

Offensive entries (bit 1) stay recognized everywhere, so a deliberately typed or spoken word is
respected. Unless the user allows offensive suggestions they are capped at `exact` for voice,
transliteration and lookup, and `never` for glide, autocorrect and prediction.

For voice, `never` only means that the decoder gives the word no lexicon bonus. The decoder can
still output it, because names and new words must not be blocked by the vocabulary.

A misspelling reaches its preferred form through the alias table
(`akshar_ne_aliases_v1.tsv`: `input`, `preferred`, `kind`).

## Status

The policy and its tests are in place. Tier codes are written by the dictionary build and the
features are wired to the policy in later commits of this branch; until then entries read as
UNCLASSIFIED and behave as before.
