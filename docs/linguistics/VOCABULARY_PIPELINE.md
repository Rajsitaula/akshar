# Nepali vocabulary pipeline

How the shipped Nepali lexicon (`app/src/main/assets/ime/dict/ne_NP/akshar_ne_v1.akd` and
`akshar_ne_v1.tsv`) is built: where the words come from, how a word is admitted, how it gets its
weight and its tier, which spellings are repaired, and how the data is kept apart by licence.

The code is in `tools/dict-pipeline/`. `build_dictionaries.py` is the only entry point of a build;
the modules named below are called by it or prepare its committed inputs. Everything is Python
standard library.

Numbers in this document were measured on a Raspberry Pi 5 (Linux, Python 3.12) on 2026-12-24.
None of them is an Android number.

## 1. Source classes and packs

Every source has one class. The class decides what may be done with it.

| class | meaning | examples |
| --- | --- | --- |
| `production` | licence allows redistribution of derived data inside the app | Nepali Hunspell of Madan Puraskar Pustakalaya (LGPL-2.1), Leipzig tables (CC BY 4.0), Tatoeba (CC BY 2.0 FR), Common Voice sentences (CC0), Global Voices (CC BY 3.0), Wikidata labels (CC0), GeoNames (CC BY 4.0), Aksharantar word list (CC BY 4.0 and CC0), localisation glossaries with permissive licences |
| `pack` | redistributable, but only under its own share-alike or database licence | Nepali Wikipedia and Wikibooks, OpenSLR 54 transcripts (CC BY-SA 4.0), OpenStreetMap names (ODbL 1.0) |
| `internal` | may be read for experiments in a work folder; nothing computed from it is committed or shipped | IndicCorp v2 and other web crawls, social media text, converted PDFs |
| `quarantined` | used for nothing, not as a filter and not for evaluation | lists taken from the Pragya Nepali Brihat Shabdakosh dump, Nepali Wiktionary, Varnavinyas, Yo Shabdakosh |
| `rejected` | never read | sources with terms that forbid the use |

A **pack** is a folder of files built only from sources of one licence group. The folders are in
`tools/dict-pipeline/sources/packs/`:

| pack | licence of the data | holds |
| --- | --- | --- |
| `base` | LGPL-2.1 vocabulary, CC BY and CC0 evidence | count tables of Global Voices, Tatoeba and Common Voice; the words admitted on `production` evidence |
| `open-sa` | CC BY-SA 4.0 | count tables of Nepali Wikipedia, Wikibooks and OpenSLR 54; the words admitted with share-alike evidence |
| `names` | CC0, CC BY 4.0, MIT | name words from Wikidata labels, GeoNames and the local-level lists. No list compiled from voter rolls or candidate lists is read (a surname list of that origin was removed on 2026-12-25) |
| `osm` | ODbL 1.0 | not built yet |

Rules that the code and the tests enforce:

* No file of a pack is computed from a source of another licence group. The weights and the pair
  table of the shipped lexicon are computed from the `base` pack alone.
* Each pack has `PACK.json` (id, version, SPDX licence, attribution, every source with URL, sha256
  and date, the build commands, the files with their sha256), `ATTRIBUTION.md` and the licence
  texts under `LICENSES/`. `pack_manifests.py --check` fails when a manifest does not match its
  folder.
* `internal` tables live outside the repository and are read only when a build names
  `--internal-dir`. Such a build is an experiment; its output is not committed.

The shipped lexicon today is the **clean base**: configuration `base`, the default of
`build_dictionaries.py`. `--foss-only` is still accepted and does nothing, because the default
build no longer reads any list of unknown licence.

### What a later runtime loader reads

The compiled runtime format of a pack, its loader and the score mixer are not written yet. The
pack source tables are their input, and this is the contract:

| file in a pack | rows |
| --- | --- |
| `unigrams/<corpus>.tsv.gz` | `word<TAB>count<TAB>documents`, sorted by word, one corpus per file, `#` lines are comments |
| `bigrams/<corpus>.tsv.gz` | `first<TAB>second<TAB>count`, at most 32 continuations per first word |
| `manifest.json` | per corpus: `word_tokens`, types, `estimated_vocabulary`, `lidstone`, `part` (register group), `independence_group`, input sha256 |
| `admitted_words.tsv.gz` (base), `words.tsv.gz` (other packs) | `word<TAB>ground<TAB>source classes`: the vocabulary the pack adds |
| `names.tsv.gz` (names pack) | `word<TAB>evidence kinds` |
| `../mixture.json` | the mixture shares per configuration and the hashes of the development slices they were fitted on |

A pack gives a probability estimate `U_g(w)` from its own tables alone (section 3). The runtime
mixes `U(w) = sum over installed packs g of share_g * U_g(w)`, with the shares of `mixture.json`
renormalised over the packs that are installed. A word is stored once; a pack that adds evidence
for a word of another pack adds a count row, not a second entry.

For measurement the same mixture is computed at build time:
`build_dictionaries.py --configuration base+open-sa` (and `experimental` with `--internal-dir`).

## 2. Vocabulary

### 2.1 Base vocabulary

1. The roots of the pinned `ne_NP.dic` and their forms through `ne_NP.aff`, capped at
   `--max-nepali` (50,000) entries. Both files are fetched by URL and checked against the sha256
   in `sources.json`.
2. Three rules of the affix file are corrected over the generated form (`morphology.py`): a case
   marker goes on the oblique pronoun stem (जसबाट, not जोबाट; with the comitative endings both
   stems are kept, as the grammar reference and the corpora show both), the second person
   low-grade unknown past is -एछस् (not -इछस्), and a participle in -दै is not joined to its
   auxiliary.
3. The words of the engine's Kotlin lists (`Lexicon*.kt`) and the project's essential words. A
   test fails when a Kotlin list word is missing from the lexicon.

### 2.2 Admission of further words (`vocabulary_admission.py`)

The tool reads the count tables of the packs and a research vocabulary folder with one folder per
source (`SOURCE.json` with class, licence, kind and register; `types.tsv.gz` with
`word<TAB>count<TAB>documents`, sorted by word). Every folder present when the tool runs is read,
so a new source is picked up by running the tool again. The sources are merged as sorted streams;
no type table is held in memory. `sources/packs/admission_sources.json` says which sources share
text (independence groups), which lists were cut from running text by a program (mined lists) and
which sources are left out, each with its reason.

No dictionary of unknown licence is read. A word is admitted because independent open sources show
it, never because a list contains it.

A word that is not yet an entry is admitted when its spelling passes the checks and one ground
holds. The grounds are tried in this order:

| ground | condition |
| --- | --- |
| `affix-grammar` | the affix grammar generates the word from a root of the base dictionary, and at least one source shows it |
| `joined-ending-on-entry` | an entry or an admitted word with a joined case or plural ending, seen 5 times in 3 documents |
| `name-list` | a whole label or person-name token of the names pack, with the same counts |
| `open-word-list` | two word lists made by people, from different independence groups, hold it |
| `second-corpus-group` | the same counts, and two independence groups show it |

Never admitted, whatever the evidence: a word that fails the script and orthography checks, a
word with a nukta sign, a word that starts with a reph, a participle and its auxiliary written as
one, endings written apart from their word, and a word that a repair rule would spell differently.

**Spelling twins.** A frequent misspelling passes any count threshold. So each candidate is
compared with the entries and the other candidates that share a confusion key with it: short and
long i and u, श ष स, ब and व, chandrabindu, anusvara and a nasal letter before a consonant, a
final halanta, and a left-out chandrabindu. A candidate stands beside a twin only where it is
strictly more frequent than every twin that already stands. When nothing separates two candidates,
neither stands. A form whose stem is held is held too. Forms the affix grammar generates are
spelled by the grammar and are not held. The key cannot say which spelling is right, so every twin
group, held or admitted, is written to a review file for a person.

**Frequency neighbours.** A second check covers slips that the confusion key does not see. A
corpus word that has no grammar analysis and no support from word lists (ground
`second-corpus-group`) is held when a standing word one edit away is at least 20 times more
frequent in the same scope. One edit is a sign or letter left out, added or exchanged with its
neighbour, a changed sign, or a letter changed to one that sounds alike (the aspirated and the
plain letter of one row, the dental and the retroflex letter of one column). Any other letter in
the same place is not an edit: गरिरहेको and परिरहेको are forms of two verbs. One slip in twenty
occurrences is far above the rate at which text misspells a word, so a spelling that rare beside
its neighbour is explained by slips alone.

**Scopes.** The grounds are tried three times with a growing set of classes; the first that
succeeds decides where the word goes:

1. `production` sources only: `packs/base/admitted_words.tsv.gz`
2. `production` and CC BY-SA `pack` sources: `packs/open-sa/words.tsv.gz`
3. every class, `internal` included: a list in the work folder, outside the repository

So no word of the base list depends on share-alike text, and no committed list depends on an
internal source. The third list enters a build only when it is named with `--extra-admitted`. The
third column of each list names the classes, inside the scope of that list, that show the word.
`admission.json` in each pack records the thresholds, the counts per ground and every source read
with its sha256.

Result of the run of 2026-12-24 (80 sources read: 26 `production`, 12 `pack`, 42 `internal`; 20
left out; 12,902,859 distinct words seen, 1,314,892 passed a ground):

| list | words | affix-grammar | joined-ending | name-list | open-word-list | second-corpus-group |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| base (committed) | 115,285 | 110,705 | 672 | 33 | 2,520 | 1,355 |
| open-sa (committed) | 33,219 | 10,128 | 8,460 | 954 | 1,899 | 11,778 |
| internal only (work folder) | 771,273 | 66,564 | 438,586 | 2,041 | 1,433 | 262,649 |

395,094 candidates were held: 189,603 as spelling twins, 100,895 as rare neighbours of a frequent
word, 104,596 because their stem was held. Nearly all of them come from the internal web text.
A test checks that the two committed lists come out the same with and without internal sources.
95,944 of the base words are grammar forms that
only a mined list shows (the Aksharantar word list, which its publisher cut from web text). The
grammar and the list are two independent witnesses, but the list is one source; this is stated so
that the set can be judged as a whole.

The open-sa row is the run's list less 21 words. They had been admitted on the ground `name-list`
and their only strong name evidence was the surname list that left the names pack on 2026-12-25.
`vocabulary_admission.py --drop-unsupported-names` takes such words out of a committed list and
its counts without deciding the other rows again (`admission.json`, `withdrawn_after_the_run`); a
test fails when a committed `name-list` word is no strong name of the names pack.

### 2.2.1 Loanwords, names and their Roman spellings (`roman_spellings.py`)

`admitted_modern.tsv.gz` holds 31,127 words on the ground `modern-word-or-name`: stems (no inflected
forms) that the lexicon lacked. Each is shown by the train part of Aksharantar, a pair of Wikidata
labels or the nepali_transliteration name list. The table of checked words, which also reads internal
sources, can only refuse a word. Refused are other spellings of an entry, forms with a sign left out
(आउदै), short words with little evidence, and Hindi: a word that stands in Hindi sentences at least
half as often as in Nepali ones, and verb forms and pronouns that only Hindi has. Indian names stay.

`roman_spellings.tsv.gz` holds the Roman spellings from the same sources whose word the engine does not
put among its first two by sound. The build writes them to `akshar_ne_roman_v1.tsv`
(`roman<TAB>word[ word ...]`, at most three). At run time a listed word leads unless a common word (weight
120 or more) is read from the same letters. The test and valid parts of Aksharantar are not read by the
tool; they measure it: first suggestion right 42.9 % before and 50.3 % after on 4,101 test words (rule
engine, desktop JVM).

### 2.3 Recognition words (`recognition_tail.py`)

Recognising a word and offering it are different things (`LEXICON_TIERS.md`, "Seven properties,
one lexicon"). The entries of sections 2.1 and 2.2 are the words the keyboard may offer; they have
a weight and a tier. Beyond them the keyboard may know a much larger set of words only in the
sense that it leaves them alone when they are typed. Those words are stored in the recognition
tail of the lexicon file, without a record.

**Input.** The production list of the vocabulary consolidation
(`<vocab>/consolidated/<run>/production-cleared.tsv.gz`, read by `production_list.py`): only rows
whose `distribution` is `eligible`, with the cleared-evidence columns, and with the validity
column chosen by name (`--validity-column`, `--accepted`). The folder of an isolated, excluded or
private source is never opened; the tool reads the list, the run's `registry.tsv` and
`research.tsv.gz` (which sources show which word), and with `--vocab-dir` the `SOURCE.json` of the
sources a list names.

**Lists per pack.** `recognition_tail.py make` writes into each pack folder
`recognition_words.tsv.gz` (`word<TAB>source ids[<TAB>engine]`, sorted, fixed bytes) and
`recognition.json` (the run, the list's sha256, the policy and validity column, and per source its
licence, what was taken and how many words it shows):

- a word goes to the `base` list when at least one cleared source of class `production` shows it,
  and its row names those sources only;
- a word that no such source shows, and that a cleared source of class `pack` shows, goes to the
  `open-sa` list;
- a word whose only cleared evidence is of another class is in no list;
- the stored key is the spelling the keyboard reaches (`orthography_repairs.lexicon_form`); a word
  with a character the tail cannot hold, or without a reachable key, is left out and counted.

That a word is also shown by a restricted source does not keep it out of the base list: the
production-class source is its ground there.

**Engine marks.** `recognition_tail.py mark` marks the rows the engine already recognises from the
records of the built lexicon (`MorphologyStorageCli check`). A marked word is not compiled into
the tail: it stays an analysed form with the tier of its root. The marks belong to one lexicon
(its sha256 is in `recognition.json`), and the build refuses to compile a tail with marks made for
another one.

**The tail of a build.** `build_dictionaries.py` compiles the lists of the packs of its
configuration (`base` for the shipped file) less: the records of the lexicon, the inputs of the
alias table (a confirmed mistake is never a known word), the marked rows. It reads the section
back and fails unless it holds exactly those words, and `--verify-only` repeats the comparison
from the files. `PROVENANCE.json` records the lists with their sha256, the words per pack, what
was left out by cause, and the words per source.

**Procedure.**

```bash
python3 tools/dict-pipeline/recognition_tail.py make --run-dir <vocab>/consolidated/<run> \
    --vocab-dir <vocab>/sources [--validity-column <name> --accepted <bands>]
python3 tools/dict-pipeline/build_dictionaries.py --no-recognition-tail      # the records the marks are made for
python3 tools/dict-pipeline/recognition_tail.py words --out <work>/words.txt
<MorphologyStorageCli> check --lexicon <akd> --base default --words <work>/words.txt --out <work>/unrecognised.txt
python3 tools/dict-pipeline/recognition_tail.py mark --unrecognised <work>/unrecognised.txt \
    --checked <work>/words.txt --lexicon app/src/main/assets/ime/dict/ne_NP/akshar_ne_v1.tsv
python3 tools/dict-pipeline/pack_manifests.py
python3 tools/dict-pipeline/build_dictionaries.py && python3 tools/provenance/sync.py
```

**What was measured, and why no list is shipped yet.** Raspberry Pi 5, desktop JVM 17, development
sets only (`seed`, `v2_realworld`, 78 labelled wrong and 645 labelled valid words, 20,000 one-edit
non-words, 20,000 Romanized forms); nothing on Android. The list was run `r3c` of the
consolidation. "Records" are entries with a weight; a tail adds known words only.

| point | records | tail words | development records lost | labelled valid known (645) | labelled wrong known (78) | non-words known (20,000) | file / gzip MB |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | --- |
| lexicon in the tree | 165,474 | 0 | 0 | 464 | 40 | 485 | 4.66 / 2.04 |
| tail to 250,000 known words | 165,474 | 84,526 | 1 | 533 | 53 | 528 | 5.12 / 2.37 |
| tail to 500,000 | 165,474 | 334,526 | 1 | 565 | 57 | 668 | 6.38 / 3.32 |
| tail to 1,000,000 | 165,474 | 834,526 | 2 | 578 | 58 | 784 | 7.95 / 4.38 |
| tail, whole list | 165,474 | 969,873 | 2 | 578 | 59 | 823 | 8.33 / 4.64 |
| tail, base list with engine marks | 165,474 | 381,729 | 1 | 564 | 57 | 718 | 6.41 / 3.34 |
| records to 250,000 | 250,000 | 0 | 21 | 537 | 55 | 737 | 7.09 / 3.54 |
| records to 500,000 | 500,000 | 0 | 24 | 570 | 59 | 1,011 | 14.99 / 7.62 |
| records, whole list | 1,135,347 | 0 | 25 | 582 | 62 | 1,190 | 35.39 / 16.87 |

- More records lose typing results at every size: wrong words are offered more often and spelling
  correction falls from 95.00 % and 100.00 % to at most 60.00 % and 83.33 %. Today's record set is
  the size beyond which typing does not improve.
- A tail changes no Romanized word, sentence or next-word record, offers no wrong word more often,
  and has no measurable cost per keystroke (1.29 and 1.43 ms a Romanized word with the marked base
  tail against 1.43 and 1.30 ms without, interleaved runs). Membership was exact on every point:
  no word missing and no false positive among up to 4,755,176 one-edit probes.
- A tail is not free of harm with this list. Every tail point loses the `seed` spelling record
  `राष्टिय` (the list holds the misspelling as a supported valid word, shown by four sources), and on
  ten more spelling records the correction is still offered first but is no longer applied without
  being asked, because the typed word is now known. A count of sources does not separate these
  words from valid ones: most are shown by two or more. The build does not edit the words of a
  list, so no recognition list is committed until the list's spelling judgment passes these
  records.
- Token coverage of an in-sample news text rises from 86.3 % to 96.9 % at 500,000 known words and
  no further. It is stated for completeness and was not a reason for any choice.

## 3. Weights (`weighting.py`)

One scale for every entry, no value set by hand. For a word `w`:

1. Per corpus `c`, a smoothed relative frequency
   `p_c(w) = (count_c(w) + k_c) / (N_c + k_c * V_c)`,
   with `N_c` the word tokens, `V_c` the seen types plus Chao's estimate of the unseen ones, and
   `k_c` the additive constant that maximises the leave-one-out likelihood of the corpus.
2. The pooled estimate `p(w) = sum_c N_c p_c(w) / sum_c N_c` over the corpora that can observe
   `w`. A word that no corpus shows gets the pooled value of count zero. A form of an attested
   paradigm may start higher, from a stem-times-ending estimate
   `family(stem) * s(ending)`, where `s(ending)` is the share of the occurrences of that ending
   among the forms of the stems that could take it; the estimate is capped below one occurrence
   in the largest corpus.
3. Per register part `r`, the posterior mean of a gamma-Poisson model:
   `p_r(w) = (count_r(w) + a) / (N_r + a / p(w))`. The shape `a` is fitted by maximum likelihood
   of the negative-binomial distribution of the part counts around the pool.
4. Rosengren's adjusted frequency over the parts, which rewards dispersion:
   `U(w) = ((1/R) * sum_r sqrt(p_r(w)))^2`. A word spread evenly keeps `U = p`; a word that lives
   in one of `R` registers falls towards `p / R^2`.
5. With several packs, `U(w) = sum_g share_g * U_g(w)`. The shares are fitted by expectation
   maximisation on development text, every development corpus with the same say.
6. The stored weight: `1 + round(999 * (ln U(w) - ln U_0) / (ln U_max - ln U_0))`, in 1..1000,
   where `U_0` is the value of a word without evidence and `U_max` that of the most frequent
   word.
7. A word that the keyboard supplies after a number is weighed by its uses that do not stand
   directly after a number: `U_g(w)` is multiplied by a factor of at most 1 before step 5, and
   the stored weight is bounded from below twice (see "Uses after a number" below). Tiers read
   the values of steps 1 to 5 and never this one.

A confirmed misspelling gives its counts to the correct form. The former clamps (60..760, 780),
the flat weight 35 for extended words, the hand weights of the essential words and the shared
affix weights are gone.

Two limits that follow from the file formats, not from the method: the TSV stores 255 levels, and
the binary lexicon is compiled from the TSV, so the engine sees 255 distinct weights at most; the
lowest stored level reads as weight 4.

### How much evidence there is

| pack | corpus | register | word tokens |
| --- | --- | --- | ---: |
| base | Global Voices | news | 74,726 |
| base | Tatoeba | conversational | 21,780 |
| base | Common Voice sentences | conversational | 6,494 |
| base | Leipzig news 2020 table | news | rows for words of the base dictionary and of the project's own lists only |
| open-sa | Nepali Wikipedia | encyclopedic | 5,476,199 |
| open-sa | Wikibooks | other | 364,179 |
| open-sa | OpenSLR 54 transcripts | other | 239,254 |

Conversational evidence in the shipped build is about 28,000 word tokens. The base pack as a
whole is small; this is the main limit of the shipped weights, and it is why 136,400 of 165,498
entries sit at the lowest weight. Only `train.txt` of each prepared corpus is counted. A corpus
sentence that shares 8 or more consecutive words with a benchmark reference is removed before
counting (`prepare_open_corpora.py`).

The Leipzig table was cut down to the words of an older lexicon when it was made. It is read for
the words of the base dictionary and for the words that the project lists itself (the engine's
starter lists and the reviewed additions). Before that second group was read, 826 entries had a
row in the table that the build ignored, and the largest corpus of the shipped build said nothing
about everyday words the project had added by hand. Rows for words that were admitted from corpus
counts alone are still not read, because their presence in the table depends on lists that are
now quarantined. The size, the smoothing constant and the vocabulary of the table are estimated
from the rows of the base dictionary only, so reading more rows does not change the estimate. A
full recount needs the Leipzig corpus itself, which could not be reached from the build machine.

### Uses after a number (`number_context.py`)

Nepali counts with classifiers and units (a word directly after a numeral or a quantifier). Such
a word is frequent in text, but almost only in that place, and there the keyboard supplies it by
a term of its own: the number engine offers its followers as next words, and a Romanized
candidate that is a follower gains a constant after a number (`RomanContextRule`,
[LANGUAGE_MODEL.md](LANGUAGE_MODEL.md), section 11.3). Counting the same uses into the weight
made a classifier outrank an everyday word of the same Roman key where no number stands before
it. The rule, with no word named in the build:

1. **Bound use.** A use of a word directly after a number or a quantifier. What a number is, is
   decided by one function of the engine, `PreviousWordKinds.isNumber` (digits in either script,
   the `<num>` token of the prepared texts, numerals and quantifiers by the morphology's closed
   classes, number words by the number engine), the same function the keyboard asks while
   typing. The engine's tool counts the bound uses per corpus
   (`typing-context --mode number-context`); the Python build only reads the resulting tables.
2. **Which words.** Only a word the number engine lists as a follower
   (`NepaliNumberEngine.isFollower`: what it offers after a number, and its classifiers) is
   discounted, because only for those does the keyboard give the weight back after a number. The
   flag is written into the table by the same tool. A postposition after digits or a noun that
   is being counted keeps its weight, however often it follows a number.
3. **Share.** Per licence group, from the corpora that have a table:
   `s(w) = (B(w) + a * p0) / (O(w) + a)`, with `B` the bound uses, `O` all uses in those corpora,
   `p0 = sum B / sum O` over all words and `a` the concentration that maximises the
   beta-binomial likelihood of `(O, B)` over all words of the group. A word seen a few times
   stays near `p0`.
4. **Factor.** `f(w) = min(1, (1 - s(w)) / (1 - p0))` on the group's `U_g(w)`. A word that
   follows numbers no more often than words do on average keeps its weight exactly. The factor
   applies to the whole estimate of the group, also to the part that comes from a count table
   without word order (the share is a property of the word, not of one corpus). A word with no
   use in a corpus with word order has `f = 1`: unchanged.
5. **Bounds.** The stored weight never falls below the smallest weight that the stored scale
   shows as attested (stored level 2), and never by more than the keyboard gives a follower
   back after a number: `weighting.covered_min_weight` is the smallest weight whose candidate
   score (`1.2 * ln(1 + frequency) / ln(1001)` on the stored level) is within the follower boost
   (0.1) of the score of the full weight. So after a number a follower scores at least what it
   scored with all its uses, and the rule cannot make a candidate after a number worse. The
   three numbers of that bound are the engine's; `test_lexicon_build.NumberContextTest` reads
   the Kotlin sources and fails when one of them moves alone.
6. **Tiers and pairs** read the undiscounted counts and rates. No entry changes tier or flag by
   this rule.

Word order is needed, so only counted text can supply the split:

| pack | corpora with a table | word tokens with order | bound uses | `p0` | `a` |
| --- | --- | ---: | ---: | ---: | ---: |
| base (shipped build) | Global Voices, Tatoeba, Common Voice sentences | 103,000 | 3,406 | 0.0331 | 3.82 |
| open-sa (measurement builds) | Nepali Wikipedia, Wikibooks, OpenSLR 54 transcripts | 5,857,763 | 296,819 | 0.0507 | 3.78 |

The open-sa figure counts the words that its word tables hold (rarer words are cut from those
tables). The Leipzig table has no word order and supplies no split; a word whose only counts come
from it is unchanged, and a follower seen in ordered text has its Leipzig part discounted by the
same factor. The tables are `sources/packs/<pack>/number_context/<corpus>.tsv.gz` (word, bound
uses, follower flag; no text), each in the folder of the pack its corpus belongs to and each
bound to the SHA-256 of the text its word counts were made from. An absent table means "no word
order known for this corpus". The build writes the discounted entries with their counts, shares
and both weights to the review list `number_context_weights.tsv`, and the fitted values of each
group into `PROVENANCE.json` (`weight_model.groups.<pack>.number_context`).

What the rule changes in the shipped (base) build, measured on a Raspberry Pi 5 against the
build without it: 21 of the entries change weight, every one a follower with bound uses in the
base text. On the 1..1000 scale they lose 9 to 228 (median 96), in stored levels 3 to 59 (median
25); the largest loss of candidate score is 0.0835, below the 0.1 the keyboard gives back, so
neither bound was reached. No entry changes tier or flags, no entry is added or removed, and the
pair table and the alias table are byte for byte the same. With the open-sa tables the shares
are larger (up to 0.99) and the second bound decides for most followers; that configuration was
not built for this change (NOT_MEASURED).

### The rate the tier rule reads

`WeightModel.common_rate(w)` is the larger of the pooled estimate of step 2 and the
register-balanced value of step 4, and 0 for a word that no corpus shows. The pool is dominated
by its largest corpus: in the shipped build news text is about 98 % of the tokens, so a word of
everyday speech has a low pooled rate however often conversation uses it. Step 4 gives every
register the same say after the shrinkage of step 3 has pulled the count of a small part towards
the pool. With several packs the rate is the share-weighted sum over the packs. The least
evidence that can make a word COMMON is one occurrence in each of two independent groups of a
small register; the tier rule asks for the two groups in every case.

## 4. Tiers and flags (`tiers.py`)

`flags = (tier << 4) | bits`. Bits: 1 OFFENSIVE, 2 SECONDARY_VARIANT, 4 EXTENDED, 8 COMPOUND.
The binary layout (`freq` uint16, `flags` uint8) and the three TSV columns are unchanged, and the
engine reads the bits as before.

| code | tier | rule (the first that applies decides) |
| ---: | --- | --- |
| 9 | MISSPELLING | the build confirmed the spelling as an error of another entry; the alias is kept |
| 6 | BOUND_MARKER | a case marker or the plural marker |
| 8 | FRAGMENT | a bare verb stem in -अ or -इ, or a word with a stray final halanta, in both cases without attestation |
| 7 | UNVERIFIED | a participle with its auxiliary joined on; two entries written as one and seen nowhere; a form with neither lexical nor corpus evidence; a corpus word admitted on fewer than 20 occurrences |
| 5 | PROPER_NOUN | a name of the open name lists that is not a word of a lexical source |
| 3 | INFLECTED | a form of another entry: generated by the affix grammar, or a joined nominal ending on an entry |
| 1 | COMMON | a lexeme that at least 2 independent corpus groups show, at a rate of at least 2.5 per million words (the rate of the paragraph above); or a word of the engine's starter word lists |
| 2 | RARE | any other lexeme: no evidence of common use, which is not the same as known to be rare |
| 3 | INFLECTED | afterwards: an entry left RARE, or UNVERIFIED for thin evidence, that the build grammar or the engine's morphology reads as a regular form of an entry in common use |
| 4 | REGIONAL | never assigned: no licensed source marks regional words |
| 0 | UNCLASSIFIED | not used by this build |

The EXTENDED bit is set for tiers 7, 8 and 9 and for RARE entries that no corpus shows. Real
words that look like stems (पनि, पछि, पढाइ) and attested low-grade imperatives stay words.
Nothing uncertain is deleted: a doubtful entry is demoted and listed.

Why COMMON is a rate and not a count. A count of 5 means one word in 20,000 in a corpus of
100,000 tokens and one in two million in a corpus of ten million, so a fixed count lets the bar
fall as evidence grows: with ten million more tokens of text the old rule called 12,136 entries
common instead of 4,237. The rate is the old count read at the size it was written for (5
occurrences in two million tokens). The condition of two independent groups stays.

Why the starter lists count. The engine holds about 1,600 everyday words in hand-kept lists
(`Lexicon*.kt`). At run time the tier of the dictionary file wins over a starter entry, which
has no tier, so a starter word that the small shipped corpora happen not to show was stored
RARE and then penalized as if it were known to be rare: 410 starter words were in that state.
A hand-kept list of everyday words is evidence of common use that the build must not overrule
with an absence of counts. The pair lists (`LexiconBigrams`, `LexiconTrigrams`) do not count:
they hold phrases, not a choice of words.

Why a form follows its root. The engine gives a form without a record the tier of its root
(`WordRecognition`), and a stored record always wins. A stored record that says RARE or
UNVERIFIED about a regular form of a common word therefore makes the form worse than if it were
not stored at all. Rule 8 of `tiers.py` lifts such a record to INFLECTED. The build grammar does
not know every ending the engine knows (honorific, negative and emphatic forms among them), so
the build also reads `sources/akshar/engine_forms.tsv.gz`: the engine's own reading of the
entries concerned, written by `MorphologyAnalyseCli` and `engine_forms.py` (the three commands
are in the docstring of `engine_forms.py`). A reading marked as a misspelling or as two words
joined is not used; a form in a spelling the grammar calls a variant is lifted and keeps the
SECONDARY_VARIANT bit. The table is a generated input: it must be written again when the
morphology or the vocabulary changes, and a row that no longer applies is ignored (the root
must still be an entry in common use). No stored form is removed.

Spelling confidence. Admission already holds back a corpus word that stands one edit from a
word 20 times as frequent, and a word admitted on thin evidence stays UNVERIFIED. The same test
runs once more over the finished entry list, with one more kind of neighbour (a conjunct that
lacks one of its members, which is two code points and which the one-edit test does not see),
for the entries that no word list and no grammar rule supports. It changes no tier. Measured on
the shipped build it finds 30 such entries, 27 of them already held by an earlier rule; with
ten million more tokens it finds 59, and the pairs it would newly demote are other words, not
slips (a loanword beside a native word, a regular verb form beside its sister form). A count
ratio and one edit are therefore not evidence enough, and the most frequent spelling is not
taken to be the correct one. The entries are written to the review list
`spelling_confidence.tsv` (word, neighbour, both counts, tier, sources, `already-held` or
`open`) for a reader.

Offensive words come from the project's own list
(`tools/dict-pipeline/sources/akshar/offensive_ne.txt`, with its provenance in the file). The words stay typable.

## 5. Spelling repairs (`orthography_repairs.py`)

Each repair is a rule over character sequences and grammar classes. A certain repair replaces the
entry and keeps the old spelling as an alias; an uncertain one changes nothing and is listed.

| rule | what it does |
| --- | --- |
| eyelash | in a verb form, र + halanta + य is written with the eyelash (र + halanta + ZWJ + य): गर्‍यो, पुर्‍याउनु. कार्य and सूर्य are not verb forms and are not touched |
| joiner | two entries that differ only in ZWJ or ZWNJ are one word. Every entry is stored under its lookup form: the keyboard removes shaping joiners before it searches (`NepaliWordForms.lookupKey`), so an entry with one could never be found. The eyelash ZWJ (after र + halanta) is part of the spelling and stays |
| conjunct order | consonant + halanta + य + halanta + र is repaired to consonant + halanta + र + halanta + य |
| -हरु | the plural marker is -हरू; the short form is an alias |

The alias table `akshar_ne_aliases_v1.tsv` sits beside the lexicon: header `# akshar-aliases-v1`,
rows `input<TAB>preferred<TAB>kind`, kind one of `misspelling`, `joiner`, `conjunct-order`,
`eyelash`, `variant`. `preferred` is a lexicon entry; an `input` is not offered as output.

### Reachable keys

A stored key is reachable when it equals what the engine searches for after it has normalized that
same key: Devanagari normal form, then the lookup form (`orthography_repairs.runtime_key`, the
same rule as `NepaliWordForms.lookupKey` in the engine; `ReachableKeyTest` holds the two together).
The build stops when a lexicon entry, a word of the pair table or a preferred form of the alias
table is not reachable, and `--verify-only` reports the same for the committed files. An alias
input is matched against the text as typed, before joiners are removed, so it only has to be in
Devanagari normal form.

Before this check the committed lexicon held 384 entries with a shaping joiner (118 with ZWNJ, 136
with ZWJ, 130 with both) and 133 alias rows whose preferred form had one. None of them could be
found by a Devanagari lookup. In the rebuilt lexicon 55 of the 384 fell together with a twin that
was already listed and 330 are listed under the form without the joiner (165,498 entries before,
165,474 after; 68 other entries changed weight or tier by the knock-on of the merged counts).

## 6. Pair table

Pairs come from the per-corpus pair counts of the packs of the build. A pair is dropped when one
side is a confirmed misspelling (it is mapped to the preferred form first), when it is a detached
case or plural marker, when it is a piece of a name, a title or an address, or when it was seen
in one independent corpus group only. At most 16 continuations are kept per first word. No trigram
or longer model is built.

The last filter is strict for the base pack, whose corpora are small: the shipped table has 489
pairs. Next-word prediction is weaker than before for that reason (section 8).

## 7. Parameters

| parameter | value | where | origin |
| --- | ---: | --- | --- |
| `ADMIT_MIN_COUNT`, `ATTESTED_MIN_COUNT` | 5 | `nepali_lexicon.py`, `tiers.py` | the usual smallest count at which a relative frequency is taken as more than chance |
| `ADMIT_MIN_DOCUMENTS` | 3 | `nepali_lexicon.py` | one page repeating a string must not bring it in |
| `ADMIT_SOLID_MIN_COUNT` | 20 | `nepali_lexicon.py` | relative standard error of a Poisson count is about 22 % at 20 and 45 % at 5 |
| `ADMIT_PARADIGM_MIN_COUNT` | 1 | `nepali_lexicon.py` | a grammar form is its own second witness |
| `ADMIT_MAX_LENGTH` | 40 | `nepali_lexicon.py` | longest run the research tables keep |
| `OPEN_LIST_MIN_GROUPS`, `SECOND_GROUP_MIN_GROUPS`, `COMMON_MIN_GROUPS`, `PAIR_MIN_GROUPS` | 2 | `vocabulary_admission.py`, `tiers.py`, `nepali_lexicon.py` | the smallest number that makes evidence independent |
| `NEIGHBOUR_RATIO` | 20 | `vocabulary_admission.py`, `nepali_lexicon.py` | a slip rate of one in twenty is far above what text shows; chosen once, not searched |
| `COMMON_MIN_PER_MILLION` | 2.5 | `tiers.py` | `ATTESTED_MIN_COUNT` occurrences in two million tokens, the size of evidence the count was written for; not searched |
| `PAIR_MAX_TARGETS` | 16 | `nepali_lexicon.py` | what the binary format holds per first word |
| `UNIGRAM_MIN_LARGE` | 2 | `corpus_counts.py` | drops words seen once in a corpus above one million tokens |
| `UNIGRAM_MIN_AGGREGATE_ONLY` | 5 | `corpus_counts.py` | nothing rare is carried over from text whose publisher does not own it |
| `BIGRAM_MIN_COUNT`, `BIGRAM_MIN_PER_TOKEN` | 3, 3e-7 | `corpus_counts.py` | three, or three per ten million tokens if larger |
| `BIGRAM_MAX_PER_HEAD` | 32 | `corpus_counts.py` | twice what the binary format holds, room for the filters |
| Lidstone constant per corpus | fitted | pack `manifest.json` | leave-one-out likelihood |
| gamma shape per build | fitted | build report | negative-binomial likelihood |
| mixture shares | fitted | `packs/mixture.json` | expectation maximisation on development text |
| development and test slices | 2 % each | `prepare_open_corpora.py` | never counted |

No parameter was tuned on a benchmark. The held-out benchmark set and the FLEURS test split were
not read.

## 8. Build, checks and what was measured

```bash
# the shipped lexicon (clean base); the same inputs give the same bytes
python3 tools/dict-pipeline/build_dictionaries.py
python3 tools/dict-pipeline/build_dictionaries.py --verify-only
python3 -B -m unittest tools/dict-pipeline/test_pipeline.py
python3 -B tools/dict-pipeline/pack_manifests.py --check

# the per-rule steps of derived weights (docs/linguistics/MORPHOLOGY.md, section 9)
python3 tools/dict-pipeline/fit_rule_priors.py <plan.tsv of MorphologyStorageCli split> \
    --kotlin core/nepali-linguistics/src/commonMain/kotlin/org/akshar/linguistics/morph/RulePriorTable.kt --report <report.json>

# measurement builds, outside the repository
python3 tools/dict-pipeline/build_dictionaries.py --configuration base+open-sa \
    --nepali-only --output-dir <work>/build/open-sa/dict --report-dir <work>/build/open-sa/report
python3 tools/dict-pipeline/measure_lexicon.py --label base --dict-dir <dict> --prepared <work>/prep --out base.json
```

Preparing the count tables again needs the raw corpora (`prepare_open_corpora.py`, then
`corpus_counts.py`); the commands are in each `PACK.json`. Running the admission again needs the
research vocabulary folder. Neither is needed for a build: the tables and lists are committed
(3.4 MB under `sources/packs/`).

`--report-dir` writes the per-entry provenance table (`entries.tsv.gz`: sources, counts, tier,
rule, weight) and the review lists: applied and uncertain repairs, fragments, glued forms,
unverified entries, misspellings, variant pairs for a linguist, and the entries that stand beside
a far more frequent spelling neighbour.

Measured for the clean base against the lexicon shipped before it (193,423 entries, 142,011 of
them at one flat weight):

| measure | before | clean base |
| --- | ---: | ---: |
| entries | 193,423 | 165,498 |
| entries with a tier | 0 | 165,498 |
| near-pair ranking faults (95 pairs) | 25 | 1 |
| token coverage, Tatoeba development text | 85.47 % | 93.48 % |
| token coverage, Global Voices development text | 76.39 % | 82.02 % |
| token coverage, Wikipedia development text | 81.85 % | 82.60 % |
| token coverage, Wikibooks development text | 75.95 % | 72.55 % |
| spelling correction top 1, development benchmark `v2_realworld` | 96.67 % | 100.00 % |
| romanized sentences top 1, seed benchmark | 100.00 % | 96.67 % |
| next word top 1, `v2_realworld` | 0.105 | 0.089 |
| `.akd` size | 6,212,847 bytes | 4,661,408 bytes |
| `.tsv` size | 1,331,586 bytes | 4,982,837 bytes |

The table was measured before the joiner repair of section 5. The committed lexicon now holds
165,474 entries; the coverage rows were not measured again.

### Tiers from rates, starter lists and the engine's forms

Measured for the rules of section 4 (rate instead of count, starter lists, forms of common
entries, the older table read for listed words) against the lexicon built without them, same
sources, on a Raspberry Pi 5 with a desktop JVM 17. Nothing was measured on Android.

| measure | before | after |
| --- | ---: | ---: |
| entries | 165,474 | 165,474 |
| COMMON | 4,237 | 5,188 |
| INFLECTED | 126,457 | 127,017 |
| RARE | 31,667 | 30,329 |
| UNVERIFIED | 1,483 | 1,310 |
| entries whose tier changes | | 1,511 |
| entries whose stored weight changes | | 2,295 |
| next word top 1, `v2_realworld` (45 records) | 40 | 42 |
| every other score of `seed` and `v2_realworld` | | unchanged |

Tier moves: 595 RARE entries become COMMON on evidence, 356 as starter words, 387 RARE and 173
UNVERIFIED entries become INFLECTED as forms of a common entry. No entry is added or removed and
no entry moves down. Six next-word records of `v2_realworld` change their first candidate: three
become correct (a polite reply, and a farewell in the future tense twice), one becomes wrong (a
pair of the engine's own pair list now ranks first, because its second word is no longer
penalized), and two exchange an accepted alternative for the expected word (an honorific past
form among them). One spelling record keeps its first candidate and is no longer committed
automatically: both spellings of the word are now ordinary entries, which is how the engine
already treated the neighbouring record.

The promoted entries were checked against an additional internal corpus that the build does not
read. Of the entries promoted to COMMON, 78 % are in wide use there (20 documents and 10 authors
or more) and 96 % appear in at least 5 documents by 3 authors; of all RARE entries, 20 % and
38 %. Of the entries lifted to INFLECTED, 59 % and 81 %. Honorific forms and bare-stem
imperatives are the weakest classes of lifted forms (40 % in wide use, about 70 % in 5 documents
by 3 authors): they are regular forms of common verbs, which is what the tier says, and many
are simply seldom written.

Known limits:

* A starter word that no corpus shows is COMMON with the lowest stored weight. At run time the
  engine takes the larger of the stored weight and the hand weight of the starter list, so such
  a word is ranked by a hand weight.
* 16 honorific forms of common verbs are still UNVERIFIED as "two entries written as one, seen
  nowhere" (infinitive and auxiliary are both entries). The engine reads them as one regular
  form; the rule for joined words was left as it is.
* `engine_forms.tsv.gz` is generated by the engine and committed. It must be written again
  when the morphology or the vocabulary changes.
* The base pack's evidence is thin (section 3).
* The pair table is small, so next-word prediction on the development benchmarks is below the
  old table.
* One seed sentence is lost: with unigram counts alone the more frequent of two words that share
  a romanization wins, and no weight is set by hand to change that.
* Coverage of Wikibooks development text is below the old lexicon.
* The TSV now holds every entry and is larger than before.
* Admitted corpus words can still be misspellings that neither check sees: a wrong vowel, or a
  conjunct member left out (two code points). In the base list this concerns the 1,355 words of
  the ground `second-corpus-group`, which enter at tier UNVERIFIED below 20 occurrences. In the
  wider configurations it lowers spelling correction on the seed benchmark (95 % for the clean
  base, 90 % with the open-sa words, 75 % with the internal-only words), because the engine
  treats every entry as a correct word, whatever its tier.
