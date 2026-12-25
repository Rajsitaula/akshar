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
  thereby wrong. Frequency alone never validates a word, and a word without positive evidence is
  kept as `unverified`, never deleted and never called invalid.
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
| 7b | ocr | words only scanned sources show: a twin one slip away, and a confusion table derived from the data |
| 8 | categories | proper noun, loanword shape, number, unit, bound marker, other language |
| 9 | fit, properties | five separate properties per word |
| 10 | frequency, context | weights on the 1..1000 scale, the pooled and the register-balanced rate per million, neighbours in running text |
| 11 | outputs | the delivered files |

### Origin groups

Sources made from the same underlying text count as one attestation. The grouping is in
`tools/vocab-pipeline/sources_policy.json` with a written reason for each group, and each run
copies it to `origin-groups.json`. The widest group is the web crawl: Aksharantar, IndicCorp,
Sangraha, HPLT, the fastText vocabulary and the other crawl-derived lists are treated as one
origin. Wikipedia text, its titles and Wikidata labels are one group. A source that declares an
origin group in its own `SOURCE.json` keeps it unless the policy file says otherwise.

The overlap is measured (stage `overlap`): for every pair of large text sources, a sample of
the rare long words of one is looked up in the other. A common word is in every large source and
shows nothing; a word that is rare on both sides points to the same documents. On the sources
of the third run the crawls shared 27% to 80% of such words with each other, the scraped news
collections 27% to 50% with the crawls and with each other, and unrelated edited sources 2% to
21%. The scraped news collections were therefore put into the web-crawl group. The cut between
"same text" and "independent" was chosen after looking at these numbers, not before.

The crawls also hold copies of text published elsewhere (they find most rare words of
Wikipedia and of one Bible translation). Next to another origin the web-crawl group is therefore
not a second independent origin: a word in a curated source and in the crawls has one
attestation for the route `curated-and-another`. A word seen in five crawls has one attestation.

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

**1. Linguistic validity** (`validity_band`, `validity_basis`, and the diagnostic `validity`).
A word is validated only on positive evidence, and the route that validated it is written in
`validity_basis`. The routes are tried in this order:

| Basis | Evidence | Band |
|---|---|---|
| `evidence:known-root` | the word is in the pinned open list, or the engine knows it as a root | `high` |
| `evidence:regular-form` | the engine reads it as a regular form of a known root | `high` when the reading is standard, else `valid` |
| `evidence:lexical-list` | a word list, terminology list or dictionary compiled by people | `high` with two curated origins, else `valid` |
| `evidence:name-list` | a list of names compiled by people | the same |
| `evidence:curated-origins` | two or more curated origin groups | `high` when the spelling is not in doubt, else `valid` |
| `evidence:curated-and-another` | one curated origin group and another independent group that is not the web crawls | `valid` |
| `evidence:curated-documents` | one curated origin group alone, in at least 3 documents | `valid` |
| `evidence:broad-web-in-context` | no curated origin: at least 20 documents, at least 3 Nepali sentences in the context sample and at least 0.9 of its sentences Nepali | `valid` |
| `evidence:form-of-validated-stem` | the engine splits it into a stem that is itself validated, and the spelling is not in doubt | `valid` |
| `no-positive-evidence-yet` | none of the above | `unverified` |

Every route below the first four also requires that the word is not a suspected one-slip
neighbour of a far more frequent word, not a known mistake and not a joined pair. The web route
also requires that two spellings of the word are not left undecided. The cut-offs are constants
in `vp_properties.py` and are reported with every run. They were set before the run and not
tuned on labelled words.

Curated origins. `sources_policy.json` lists every origin group under `curated_groups` or
under `uncurated_groups` (web crawls, social media, subtitles, automatic speech transcripts,
scanned text, text converted by a program, lists derived by a program), with a reason next to
each, and `uncurated_sources` names single sources inside a curated group that are not edited
text (talk pages of a wiki, for example). The registry stage stops when a used group is in
neither list: until run r3c a group that nobody had looked at counted as curated, and one
occurrence in such a group validated words. `curation_undecided` names the curated groups whose
status was taken from the source's own description and that no reader has confirmed; it is empty
since 2026-12-25, when the coordinator of the work called the ten groups that stood there, by
one question: is the group edited or reviewed running text? Five are curated (the wiki library of
literary works, the wiki textbooks, the tutorial scripts, the sentence collection of a speech
project, the speech prompts of one company) and five are uncurated (sentences nobody reviews,
item descriptions written by templates, two groups of word lists without a documented origin,
templated command sentences). The reason of each says that this is the coordinator's call for the
strict reading and not a linguist's; the first reading counts all ten as curated, as before. A key
written `sha256:` and 16 hex digits stands for the group whose name has that SHA-256 prefix; it
is used where the private-corpus guard does not let a tracked file hold the name of a public
source because the name coincides with an entry of a local identifier list.

No route asks for a number of occurrences or documents of a word as such. A word seen once is
validated when a list, the engine, a validated stem or two origins carry it, and no count
validates a frequent word. The cut-off of the route `curated-documents` is about one kind of
evidence only: how much edited text must show a word that nothing else vouches for. Every run
counts the validated words of both readings by route and by occurrences
(`rare_words_by_route` in the statistics, section 21 of the report).

Two readings of the validity. Every list carries two pairs of columns, and neither replaces
the other:

- `validity_band`, `validity_basis` (the first reading, the one of every run up to r3c): a
  group counts as curated when the policy lists it as curated or names it under
  `curated_in_the_first_reading`, every source of such a group counts, and the route
  `curated-documents` asks for 3 documents in all sources together. One occurrence in a curated
  origin and two documents of a web crawl therefore validate a word.
- `validity_band_strict`, `validity_basis_strict` (the strict reading): the lists of the policy
  file as written, counted source by source, and the route `curated-documents` asks for 3
  documents inside curated sources (`curated_docs_strict`). One curated origin with 3 documents
  still validates a word, so one source is enough. A word with one curated origin that no curated
  route takes is judged by the web route like a word without one. The strict band is never above
  the first.

The rows of every list, the kinds, the stored marks, the weights and the tiers are those of the
first reading. A word that the strict reading does not validate is not deleted from any table:
its strict band is `unverified` and its evidence stays beside it. A build that wants the strict
reading keeps the rows whose `validity_band_strict` is `high` or `valid`; in the production list
the column `strict_note` says `not-in-strict` for a row it would leave out and
`root-not-in-strict` for a row that the strict reading validates while the root the engine
recognises it from on the device, or the entry in common use that makes it INFLECTED, is not
validated by it. The tier such a row would have without that entry is not computed. Both
readings concern linguistic confidence only. Neither is a clearance for distribution, which is
a property of its own, and which reading serves typing better is not measured.

`unverified` means "no positive evidence yet". It is not a judgement that the word is wrong:
most single-occurrence web tokens are there, and they stay in `unverified.tsv.gz`.

A rule can take a word out of the vocabulary but never put one in: a form the engine names as a
known mistake (`@MISSPELT`, `@JOINED`) has the band `not-vocabulary` whatever its evidence, a
word with positive evidence of another language only has the band `other-language`, a word
seen only in sources that contain fragments has no band above `unverified`, and so has a word
that only scanned text shows (`rule:ocr-text-only`), unless the engine knows it or reads it as
a regular form.

Scanned text. A source read from page images by a program (`ocr_sources` in the policy file, or
`"ocr": true` in its `SOURCE.json`) gives no evidence for a spelling: a misread letter yields a
string that looks like a word. Such a word is not called wrong and is not removed. It keeps the
spelling level `ocr-only` and stays in `unverified.tsv.gz` until another kind of source shows
it. When a supported word at least twenty times as frequent is one slip away, the word is
`suspect` and the edit between the two is recorded. An edit (one letter for another, a letter
lost, a letter added) enters the confusion table when it is at least three times as common
among these pairs as among the suspected words of other sources; the table is written by the
run, never by hand.

The column `validity` is a score from a sign-constrained logistic fit on labelled words (stage
`fit`). The first run used a threshold on that score as the gate; it did not separate valid from
invalid words (the labelled words hold too few invalid ones), so the score is kept as a
diagnostic column only and no band depends on it.

How good the bands are is measured, never assumed, on three sets that no cut-off was fitted on:
the forms the engine names as known mistakes (what would the evidence alone have said about
them), the labelled words of earlier review rounds, and a fresh stratified sample of at most
400 words judged once by a language model (`judge` is `ai:<reader>`; such a label is never
stored or reported as verified).

**2. Spelling confidence** (`spelling`, `spelling_evidence`, `spelling_target`).

| level | meaning | may the keyboard treat it as correctly spelled? |
|---|---|---|
| `rule-preferred` | a rule names it the preferred spelling of its cluster | yes |
| `supported` | open list, standard form of a listed root, or a list compiled by people | yes |
| `accepted-both` | the skill accepts both spellings | yes |
| `secondary-variant` | accepted, but a rule prefers the other spelling (alias kind `variant`) | yes, flagged |
| `unchallenged` | nothing speaks against it, nothing but counts speaks for it | yes |
| `undecided` | in a variant cluster with no rule, and not far behind the most widely used spelling of the cluster | a doubted level: marked, and the consumer's policy decides |
| `contested` | a list or the engine supports it, but another spelling of its cluster is more widely used (not far ahead) and no rule decides | a doubted level: marked, queued for review, and the consumer's policy decides |
| `weaker-variant` | in a variant cluster with no rule; another spelling is used in at least twenty times as many documents, over at least three independent text origins (alias kind `variant`) | no |
| `ocr-only` | only scanned text shows it: nothing vouches for the spelling | no |
| `suspect` | one slip away from a supported word at least twenty times more frequent | no |
| `misspelling` | a rule decides against it | no (alias when the target is validated) |
| `joined` | the engine reads it as two words written as one | no |

A list entry is evidence that a word exists, not of how it is spelled: word lists compiled by
people hold misspellings too. Inside a variant cluster that no rule decides, the spelling level
of a list word therefore comes from the spread of the spellings over independent text origins
and documents, like that of any other word. The most widely used spelling is not declared
correct by this: it keeps the support it has and nothing is added. A spelling far behind it
(the ratio above) becomes a `weaker-variant` with an alias to it and a row in the review queue;
it is not deleted and its validity band is not changed. A regular form takes the level of its
stem when the stem is a weaker variant, a misspelling or suspect.

A spelling that is behind, but not far, cannot be judged by its spread. Such a pair is a
misspelling that lists repeat (रुपमा beside रूपमा), or two different words (हुन् beside हुन,
की beside कि), or a standard spelling beside a more common variant (विपरीत beside विपरित),
and the counts look the same in all three cases. A word without list or engine support in this
position is `undecided`. A word that a list or the engine supports is `contested`: it is not in
`high-confidence.tsv.gz`, and it is in the review queue with the more widely used spelling
beside it. The same holds for a rare spelling that two independent lists compiled by people
hold (दीन beside दिन). Only a rule or a reader can decide these pairs.

Spelling confidence is not validity and is not use. A doubted spelling (`undecided` or
`contested`) therefore keeps the tier its rate and spread earn, and the spelling level stands
beside the tier. What a feature does with a doubted spelling (offer it, offer it with a penalty,
recognize it only) is a policy of the consumer, and the production list carries both ends of it:
the columns `tier` and `flags` hold nothing back, the columns `tier_strict` and `flags_strict`
store every doubted spelling as UNVERIFIED. A policy between the two (hold back `undecided`
only, which is what the third run delivered) is `tier_strict` where `spelling` is `undecided`
and `tier` elsewhere. Each run measures every policy on the same sets: labelled wrong words
offered, labelled valid words offered, and the share of development-text tokens the offered
words cover. The pipeline does not choose between them.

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

`aliases.tsv` (`# akshar-aliases-v1`, a comment line that names the columns, then
`input<TAB>preferred<TAB>kind<TAB>source_class`) holds rule-decided pairs, and the far weaker
spelling of a cluster with the most widely used one as its target (kind `variant`: reported,
never forced), in both cases only when the target is itself a validated word with an
acceptable spelling. The fourth column is the value of `spelling_alternative` of the input.
Only a row with `mistake` is a correction; a row with `candidate`, `weaker` or `accepted` says
which spelling of a cluster is the most used one and is for recognition and review, and `-`
is an input whose level is `suspect` (nothing decided). The first three columns are those of
the three-column table of the dictionary pipeline, whose reader takes exactly three fields: a
build keeps the `mistake` rows and cuts them to three columns.

Accepted alternatives and confirmed mistakes are kept apart in the column
`spelling_alternative`. `accepted`: a rule accepts the spelling beside another one (levels
`accepted-both`, `secondary-variant`). `mistake`: a rule or the engine names the mistake and
its target (`misspelling`, `joined`). `open`: no rule decides and no spelling of the cluster is
far ahead (`undecided`, `contested`). `candidate`: the spread alone calls the spelling the weaker
one (level `weaker-variant`), and it differs from the most used spelling only by the nasal
sign, vowel length, ब/व, a sibilant or a final halanta. Older, literary and regional spellings
differ from the common one in exactly these classes, and they are rare beside it, so the spread
cannot tell them from a slip: such a word is a candidate for an accepted alternative and is not
called a mistake. `weaker`: the same level with a difference in another class. The column
`spelling` and the row sets are unchanged by this: a candidate still has the level
`weaker-variant`, is not a row of the production list, and `aliases.tsv` still names the most
used spelling as its target, with `candidate` in its fourth column. A build that follows
"recognised, never corrected" for such spellings takes them from `validated.tsv.gz` and
applies only the alias rows whose `source_class` is `mistake`. What would turn a candidate into an accepted alternative: a rule of the grammar skill
for the pair or its class, both spellings as headwords of independent dictionaries compiled by
people, the spelling kept through whole documents or registers, or a reader.

The rules of the skill that are encoded, with the section each cites, and the rules that are
not encoded because they cannot be stated without exceptions, are listed in `vp_rules.py` and
printed in every report. The skill's own principle is kept: the established form of a word
stands above a rule.

## 5. Roots and forms

Every word has one kind. `root`: the engine knows it as a root, or it is the attested stem of
at least two attested regular forms. `observed-form`: the engine reads it as a regular form of a
known root, or of a stem that is itself validated. `unanalysed`: everything else. A word is
never called a root because the engine could not analyse it; `unanalysed` words that are
validated on other evidence are stored as entries of their own (`entry:unanalysed`). A form the
engine generates that no source attests is a `generated-form` and stays in
`generated-forms.tsv.gz`.

Whether a form needs its own dictionary entry is measured. The engine is run once more with the
production entries that are not forms as its only known words, and a form is marked `form:recognised-at-run-time`
only when that run reads it as a standard form of a stored root. Frequent forms keep an entry
so that ranking has their own weight (`form:stored-frequent`); forms the engine does not
recognise are stored (`form:stored-not-recognised`). The report gives the entry counts of
storing all forms, roots only, and roots with frequent forms. Memory, lookup cost and typing
accuracy of the three choices are not measured by this pipeline.

## 6. Contracts for code that consumes the files

- **Tier and flags** (contract C1): there is one tier rule in the project,
  `tools/dict-pipeline/tiers.py`, and this pipeline calls it (`assign_tier`, `is_common_root`,
  `form_of_common_entry`); `vp_tiers.py` only says which fact of this pipeline fills which field
  of that rule. COMMON needs two independent text origins and the rate of
  `tiers.COMMON_MIN_PER_MILLION`, read from the larger of the pooled and the register-balanced
  rate, or a place in the engine's starter word lists. A regular form of an entry in common use
  that has little evidence of its own is INFLECTED; a form with the rate of its own is COMMON;
  a form of an entry that is not in common use is judged like any other word. Every form reading
  here is the engine's, so no form is INFLECTED merely for being a form. A validated word that
  no text of the scope shows is passed as a listed word (a lexeme without corpus evidence: RARE
  with the EXTENDED bit, or a form of an entry in common use), never as a word nothing vouches
  for: whether a word exists is the validity property's question. The validity band and
  the spelling level are not inputs of the tier: band `valid` caps nothing, and a doubted
  spelling keeps its tier (the strict columns are for a build that holds it back). FRAGMENT,
  MISSPELLING and REGIONAL are not assigned here: known mistakes are not in the production list
  at all, and no source marks regional words.
- **Four tiers per row**: `tier`, `flags`, `tier_rule` from the evidence of all sources;
  `tier_cleared`, `flags_cleared`, `tier_rule_cleared` from cleared sources only (counts, text
  origins and rates of the sources of class `production` or `pack`), for a build that may ship
  only statistics derived from those; and for each the strict pair (`tier_strict`,
  `flags_strict`, `tier_cleared_strict`, `flags_cleared_strict`). A build picks one pair and
  computes nothing again.
- **Registers and how each is weighted**: `production-cleared.tsv.gz` and `research.tsv.gz`
  carry four columns of comma-separated numbers in the order of `vp_common.DETAIL_REGISTERS`
  (news, web, encyclopedic, literary, legal, government, academic, conversational,
  conversational-written-discussion, conversational-scripted-instruction, technical, children,
  names, mixed): `detail_counts_all` and `detail_docs_all` over all sources,
  `detail_counts_cleared` and `detail_docs_cleared` over cleared sources. Only running text has
  a register. Every register that has text is one part of the weight model. In the pooled rate
  (`pm_pooled_*`) a register counts by its tokens, so the largest ones decide it. In the
  register-balanced rate (`pm_balanced_*`) every register with text has the same share, after
  the count of each register was pulled towards the pooled rate by the model's shrinkage, so a
  small register cannot move a word far on a few occurrences. The weights are the balanced rate
  on the log scale; the tier reads the larger of the two rates. Talk pages (written discussion)
  and tutorial subtitles (scripted instruction) are registers of their own, so neither speaks
  for conversation. No column compares one register with the others, and nothing is derived
  from such a comparison. A source belongs to one register, so the registers do not overlap.
  "Cleared" means the sources of class `production` or `pack`. A document count is summed over
  the sources of a register, and sources of one origin can repeat a document, so it is an upper
  bound of distinct documents.
- **The manifest says how to read the files**: `MANIFEST.json` of a run gives the header of
  every delivered file (`files.<name>.columns`), a note for every column (`columns`), under
  `registers` the order of the registers, the sources that feed each, their token and word
  totals and how they are weighted, under `tiers` the rule, the four pairs of tier columns and
  the rows of each tier under each, and under `production_list` where a row says whether it is
  a root or a form, its tier, the inputs of its weight per register and its spelling level. A
  consumer reads a file by its header, never by the position of a column.
- **Two production lists in one file**: rows with `distribution` `eligible` are the cleared
  list; rows with `eligible:unresolved-only` are attested only by sources whose bulk terms are
  unresolved and belong to the larger list alone.
- **Weight** (contract C2): `w_cleared` uses production and pack sources only and is the weight
  for a shipped dictionary. `w_all` also uses internal corpora and is an experimental figure
  until the owner rules on shipping statistics derived from them. Both come from
  `tools/dict-pipeline/weighting.py`, with one part per register.
- **Aliases** (contract C3): as above. A consumer must not add an alias for a `suspect` word.
- **Recognition and suggestion** are different sets: every row of the production list may be
  recognized; only COMMON, INFLECTED and PROPER_NOUN are offered freely, RARE with a penalty,
  UNVERIFIED and BOUND_MARKER never. Which tier column a build reads, and whether it holds back
  doubted spellings, decides the suggestion set; the report gives the size of each and what
  each covers.
- **Production-eligible** means: validated band, spelling not suspect or worse, not marked as
  another language only, not attested solely in restricted sources, and a storage mark (`root`,
  `entry:unanalysed`, `form:stored-*` or `form:recognised-at-run-time`).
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
- Little of the text is speech. The register-balanced rate gives the conversational register
  the same share as news, but a word that only speech uses and that the conversational sources
  do not show cannot be found by any rate.
- The rate of the tier rule is a rate of this corpus mix. With the web and news registers at
  billions of tokens, the pooled rate asks for tens of thousands of occurrences; the balanced
  rate is what lets a word of a small register in, and it depends on which registers have text.
- The context sample is the prepared running text under `corpus/` only. Type lists carry no
  sentences, so the web route cannot validate a word outside that sample.
- A doubted spelling keeps its tier in the columns that hold nothing back, so a misspelling
  that several lists repeat and that is widely written is offered by a build that reads those
  columns, until a rule or a reader decides its cluster. The strict columns keep it out and
  keep out the correct words of such clusters with it.
- The tier computed from cleared sources alone rests on far less text than the other, so fewer
  words reach the rate in two independent origins there.
- Adding one source to a finished run keeps the base run's source numbering; apart from that
  numbering its tables equal those of a full run over the same folders.
- A run can also take the tables of the earlier stages of a finished run as they are and compute
  the later stages again (`--base <run> --from <stage>`). It is as good as its base: a change in
  a source or in an earlier stage needs a full run.
- The route `curated-and-another` is the same in both readings: one occurrence in a curated
  origin and one in another independent origin that is not the web crawls validate a word. The
  statistics of a run count the words of that route by their documents inside curated sources.
- A list has no documents. A word whose one curated origin is a list derived by a program
  from edited text can reach the route `curated-documents` only through the documents of other
  sources in the first reading, and not at all in the strict one.
- The curated status of a group is read from the description its collector wrote. The ten groups
  that stood under `curation_undecided` were called by the coordinator of the work on 2026-12-25,
  not by a linguist, and nobody has compared the descriptions with the text.
- Development text is part of the text some type lists were counted from, so coverage of
  development text is measured on text the vocabulary has seen.
