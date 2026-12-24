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
| `names` | CC0, CC BY 4.0, MIT | name words from Wikidata labels, GeoNames, the local-level lists and a surname list |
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
| open-sa (committed) | 33,240 | 10,128 | 8,460 | 975 | 1,899 | 11,778 |
| internal only (work folder) | 771,273 | 66,564 | 438,586 | 2,041 | 1,433 | 262,649 |

395,094 candidates were held: 189,603 as spelling twins, 100,895 as rare neighbours of a frequent
word, 104,596 because their stem was held. Nearly all of them come from the internal web text.
A test checks that the two committed lists come out the same with and without internal sources.
95,944 of the base words are grammar forms that
only a mined list shows (the Aksharantar word list, which its publisher cut from web text). The
grammar and the list are two independent witnesses, but the list is one source; this is stated so
that the set can be judged as a whole.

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
| base | Leipzig news 2020 table | news | rows for words of the base dictionary only |
| open-sa | Nepali Wikipedia | encyclopedic | 5,476,199 |
| open-sa | Wikibooks | other | 364,179 |
| open-sa | OpenSLR 54 transcripts | other | 239,254 |

Conversational evidence in the shipped build is about 28,000 word tokens. The base pack as a
whole is small; this is the main limit of the shipped weights, and it is why 136,400 of 165,498
entries sit at the lowest weight. Only `train.txt` of each prepared corpus is counted. A corpus
sentence that shares 8 or more consecutive words with a benchmark reference is removed before
counting (`prepare_open_corpora.py`).

The Leipzig table was cut down to the words of an older lexicon when it was made. Rows for words
outside the base dictionary are not read, because their presence depends on lists that are now
quarantined. A full recount needs the Leipzig corpus itself, which could not be reached from the
build machine.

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
| 1 | COMMON | a lexeme seen at least 5 times in at least 2 independent corpus groups |
| 2 | RARE | any other lexeme |
| 4 | REGIONAL | never assigned: no licensed source marks regional words |
| 0 | UNCLASSIFIED | not used by this build |

The EXTENDED bit is set for tiers 7, 8 and 9 and for RARE entries that no corpus shows. Real
words that look like stems (पनि, पछि, पढाइ) and attested low-grade imperatives stay words.
Nothing uncertain is deleted: a doubtful entry is demoted and listed.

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
| `NEIGHBOUR_RATIO` | 20 | `vocabulary_admission.py` | a slip rate of one in twenty is far above what text shows; chosen once, not searched |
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
unverified entries, misspellings, variant pairs for a linguist.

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

Known limits:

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
