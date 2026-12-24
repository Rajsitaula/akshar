# Vocabulary validation and consolidation

How the collected Nepali word lists (about ninety sources, from dictionaries compiled by people
to web crawls of billions of tokens) become one research vocabulary with evidence beside every
word, and how the lists a dictionary build may use are cut from it.

This document describes the method. The code is in `tools/vocab-pipeline/`
([README](../../tools/vocab-pipeline/README.md)). The build that turns an admitted word list
into the shipped lexicon is a different step, described in
[VOCABULARY_PIPELINE.md](VOCABULARY_PIPELINE.md); tiers are defined in
[LEXICON_TIERS.md](LEXICON_TIERS.md) and the engine in [MORPHOLOGY.md](MORPHOLOGY.md).

No number is given here. Each run writes its own counts to `MANIFEST.json` and to a report
under `vocab/reports/` in the data folder, and those are the only place numbers come from.
Nothing in this pipeline has been checked by a linguist; where a judgement is a language
model's, the files say so.

## 1. Principles

- A frequent token is not thereby a word, and a rare token or one seen in a single source is not
  thereby wrong. No count of occurrences enters the validity score.
- Hindi, Sanskrit, Maithili and Doteli written in Devanagari are not malformed, and a word that
  Nepali shares with them is not foreign. A word is marked as another language only on positive
  evidence.
- Similar-looking words are never merged by a program. A pair becomes an alias only when a rule
  says which spelling is the standard one.
- Nothing is deleted. A token that cannot be a word goes to `rejected-malformed.tsv.gz` with a
  reason code; everything else stays in `research.tsv.gz` whatever is decided about it.
- A quarantined compilation is never a source, a filter or a proof. The pipeline cannot open
  the quarantine folders, the excluded sources, the held-out benchmark folder or the test split
  of any corpus: `vp_common.guard` refuses those paths.
- Words only: no definitions, examples or personal data. Name lists that come from voter rolls
  are excluded sources and are not read.

## 2. Stages

| # | Stage | What it does |
|---|---|---|
| 1 | registry | one table of all sources: class, kind, register, licence, the terms of the source's own list, origin group |
| 2 | normalize | NFC, the project normalization, look-alike repair, doubled signs, joiners that do nothing; each rule is counted |
| 3 | mechanical filter | rejects, with reason codes, what cannot be a Nepali word by construction |
| 4 | attest | per word: sources, independent origin groups, counts, documents, counts per register |
| 5 | morph | the engine's stem, rule and status for every word; generated forms, attested or not |
| 6 | variants, neighbours | clusters of known spelling variations and rule decisions; near twins of supported words |
| 7 | rules | rules of the grammar skill as functions with the section cited: passes, violates, not applicable |
| 8 | categories | proper noun, loanword shape, number, unit, bound marker, other language |
| 9 | fit, properties | five separate properties per word |
| 10 | frequency, context | weights on the 1..1000 scale, everyday-ness, neighbours in running text |
| 11 | outputs | the delivered files |

### Origin groups

Sources made from the same underlying text count as one attestation. The grouping is in
`tools/vocab-pipeline/sources_policy.json` with a written reason for each group, and each run
copies it to `origin-groups.json`. The widest group is the web crawl: Aksharantar, IndicCorp,
Sangraha, HPLT, the fastText vocabulary and the other crawl-derived lists are treated as one
origin, because their overlap is known to be large and was not measured pair by pair. Wikipedia
text, its titles and Wikidata labels are one group. A source that declares an origin group in
its own `SOURCE.json` keeps it unless the policy file says otherwise.

### Normalization and joiners

The zero-width joiner and non-joiner are kept after a halanta, where they change what is
written (the eyelash र of गर्‍यो). A joiner anywhere else changes nothing on the page and is
removed, and the removal is counted. They are never stripped globally.

### What the mechanical filter rejects

No Devanagari letter, another script mixed in, a digit inside the word, punctuation, a letter
outside the Nepali range, a dependent sign at the start, an impossible sign sequence, a lone
consonant with halanta, a run of one repeated character, more than 30 code points, fragments of
a URL or markup.

## 3. Five properties, kept apart

None of the five is computed from another.

**1. Linguistic validity** (`validity`, `validity_band`, `validity_basis`). A logistic
combination of evidence: independent origin groups, lists compiled by people, the project's
open list, the engine reading the word as a standard form of a listed root, a form of a stem
that is itself attested, translators' strings, name lists, the number of documents, and context
in running text (how many Nepali sentences, what share of its sentences are Nepali, how often a
Nepali function word stands next to it, how many distinct neighbours it has). A broken rule of
the grammar skill is the one piece of negative evidence. The sign of each weight is fixed before
fitting: evidence can only raise the score and a broken rule can only lower it. No source has a
weight of its own.

The weights are fitted on labelled words. Each labelled word falls into the fit part or the
held-out part by a hash of the word; the model and the thresholds see the fit part only, and
precision and recall are reported on the held-out part with Wilson intervals. The two
thresholds are the lowest scores at which the fit part reaches a stated precision. Bands:
`high`, `valid`, `unverified`.

A rule can take a word out of the vocabulary but never put one in: a form the engine names as a
known mistake (`@MISSPELT`, `@JOINED`) has the band `not-vocabulary` whatever its score, and a
word with positive evidence of another language has the band `other-language`.

**2. Spelling confidence** (`spelling`, `spelling_evidence`, `spelling_target`).

| level | meaning | may the keyboard treat it as correctly spelled? |
|---|---|---|
| `rule-preferred` | a rule names it the preferred spelling of its cluster | yes |
| `supported` | open list, standard form of a listed root, or a list compiled by people | yes |
| `accepted-both` | the skill accepts both spellings | yes |
| `secondary-variant` | accepted, but a rule prefers the other spelling (alias kind `variant`) | yes, flagged |
| `unchallenged` | nothing speaks against it, nothing but counts speaks for it | yes |
| `undecided` | in a variant cluster with no rule and no clear majority | recognized only |
| `suspect` | one slip away from a supported word at least twenty times more frequent | no |
| `misspelling` | a rule decides against it | no (alias when the target is validated) |
| `joined` | the engine reads it as two words written as one | no |

A frequent misspelling passes every attestation test. Once it is a dictionary entry the keyboard
stops correcting it, so the spelling column, not the count, decides what counts as a correct
word. A suspicion is not a verdict: the word stays in the research vocabulary and goes to the
review queue with its twin beside it, and no alias is written for it.

**3. Frequency confidence** (`freq_confidence`, `freq_rse`): how well the frequency is known,
from the count and the number of independent text groups. It is not a statement about the word.

**4. Source provenance** (`n_sources`, `n_groups`, `sources`, `groups`): a record, not a gate.

**5. Distribution eligibility** (`distribution`): about the terms of sources, not about the
word. A validated word of our own selection is eligible. A word that only sources with terms
against redistribution show is not, because the list would then be an image of those sources.
A word that only sources with unresolved terms show is eligible and flagged. Each run reports,
per source, what share of the production list that source alone attests.

## 4. Spelling variants and aliases

Words are clustered when they differ only by a known variation: vowel length, the two nasal
signs and nasal letters before a stop, the three sibilants, ब and व, न and ण, a final halanta,
य and ए, joiners. Inside a cluster a member is decided only by a rule: the engine's paradigm
(a mistake next to the standard form of the same root and cell), an encoded rule of the skill
that one member breaks and its twin passes, य written for ए in a verb form, or a pair the skill
accepts both ways. Everything else is `undecided` and nothing is preferred.

`aliases.tsv` (`# akshar-aliases-v1`, `input<TAB>preferred<TAB>kind`) holds only rule-decided
pairs whose target is itself a validated word with an acceptable spelling.

The rules of the skill that are encoded, with the section each cites, and the rules that are
not encoded because they cannot be stated without exceptions, are listed in `vp_rules.py` and
printed in every report. The skill's own principle is kept: the established form of a word
stands above a rule.

## 5. Roots and forms

Every validated word is marked `root` or `observed-form`; a form the engine generates that no
source attests is a `generated-form` and stays in `generated-forms.tsv.gz`. A form of a stem
outside the open list is an `observed-form` only when the stem is itself validated; otherwise
the engine's split is only a guess and the word is kept as a root.

Whether a form needs its own dictionary entry is measured. The engine is run once more with the
production roots as its only known words, and a form is marked `form:recognised-at-run-time`
only when that run reads it as a standard form of a stored root. Frequent forms keep an entry
so that ranking has their own weight (`form:stored-frequent`); forms the engine does not
recognise are stored (`form:stored-not-recognised`). The report gives the entry counts of
storing all forms, roots only, and roots with frequent forms. Memory, lookup cost and typing
accuracy of the three choices are not measured by this pipeline.

## 6. Contracts for code that consumes the files

- **Tier and flags** (contract C1): `production-cleared.tsv.gz` gives `tier` and the `flags`
  byte. The base decision is `tools/dict-pipeline/tiers.assign_tier`; two statements are added:
  a word below the stricter validity threshold is never COMMON, and a word whose spelling is
  `undecided` is UNVERIFIED. FRAGMENT, MISSPELLING and REGIONAL are not assigned here: known
  mistakes are not in the production list at all, and no source marks regional words.
- **Weight** (contract C2): `w_cleared` uses production and pack sources only and is the weight
  for a shipped dictionary. `w_all` also uses internal corpora and is an experimental figure
  until the owner rules on shipping statistics derived from them. Both come from
  `tools/dict-pipeline/weighting.py`, with one part per register.
- **Aliases** (contract C3): as above. A consumer must not add an alias for a `suspect` word.
- **Recognition and suggestion** are different sets: every row of the production list may be
  recognized; only COMMON, INFLECTED and PROPER_NOUN are offered freely, RARE with a penalty,
  UNVERIFIED and BOUND_MARKER never.
- **A correct word** for autocorrection is a row of `production-cleared.tsv.gz`. A word of
  `validated.tsv.gz` whose spelling is `suspect` must not be loaded as a correct word.
- **Labels**: a `label_judge` of `ai-agreement` or `ai:<reader>` is a language model's
  judgement. No consumer may present it as verified.

## 7. Known limits

- The labelled words come from an earlier lexicon and from the pipeline's own samples, not from
  a random draw of the vocabulary, and all judges so far are language models.
- The sentence-language test is deliberately conservative (it needs function words), so most
  other-language marks come from spelling and endings.
- The loanword mark is a shape heuristic. Person and organisation names cannot be told apart
  from other names: no source in the registry marks them.
- Everyday-ness rests on conversational sources that are almost all `internal`.
- Development text is part of the text some type lists were counted from, so coverage of
  development text is measured on text the vocabulary has seen.
