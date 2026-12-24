# The Nepali word n-gram language model

Akshar's statistical language model: a word-level backoff n-gram model of order 1 to 4, built
offline by `tools/lm/` and read on the device by `org.akshar.linguistics.lm` in
`core/nepali-linguistics`. It gives a probability to the next word given the words before it. The
voice decoder, next-word prediction, autocorrect and candidate ranking can all ask it the same
question through one interface, `NepaliLanguageModel`.

It is not a neural model. It has no native code, needs no network and adds no runtime
dependency. A model is one file that is read in place from one `ByteArray`.

Status on 2026-12-24: work in progress. The pipeline, the file format, the reader, the run-time
mixture and their tests exist. No model file is part of the app yet: nothing under `app/` reads
one. Sections 7 and 8 say what has been measured so far (Raspberry Pi 5, JVM; nothing here is an
Android measurement) and what has not.

## Contents

1. [Data policy: packs](#1-data-policy-packs)
2. [Text rules](#2-text-rules)
3. [The pipeline](#3-the-pipeline)
4. [The AKLM file format](#4-the-aklm-file-format)
5. [The runtime](#5-the-runtime)
6. [Contract for callers](#6-contract-for-callers)
7. [Measurements](#7-measurements)
8. [What is not done](#8-what-is-not-done)

## 1. Data policy: packs

The owner's decision of 2026-12-24 sorts every text source into a class, and a model inherits the
class of the text it counted.

| Pack | Class | Sources | Licence of the model | May ship |
|---|---|---|---|---|
| `base` | production | Tatoeba (CC BY 2.0 FR), Common Voice sentence collection (CC0 1.0), Global Voices via OPUS (CC BY 3.0) | CC BY 4.0, attribution to the sources | yes, in the default build |
| `open-sa` | pack | Nepali Wikipedia, Nepali Wikibooks, OpenSLR 54 transcripts (all CC BY-SA 4.0) | CC BY-SA 4.0 | yes, only as its own pack with manifest, attribution and licence text |
| `internal` | internal | IndicCorp v2 (CC0 on its dataset card; news crawl, Wikipedia and Common Crawl text its publisher does not own) | none | no: experiments only |

Rules the pipeline enforces (`tools/lm/lmbuild.py`, `tools/lm/sources.json`):

- A model that may ship is built from the sources of exactly one pack. `build` refuses sources of
  two packs unless `--experiment` is given, and then writes to an experiments folder.
- A model that counted an `internal` source is written to `lm/internal/` in the data directory.
  It is never committed, never referenced by a build, and appears in this repository only as
  reported numbers.
- Packs are combined at run time, not at build time: `AksharMixtureLanguageModel` loads the model
  files that are installed and adds their probabilities with weights. Nothing of one file is
  copied into another. Section 7 reports what this separation costs against one model trained on
  the pooled text.
- Nothing quarantined is read, at any step: not as text, not as vocabulary, not as a filter and
  not for evaluation. A source whose resource the survey marks other than approved stops the
  pipeline. The vocabulary of a model is the most frequent words of its own training text. It
  does not come from the shipped lexicon, the Brihat-derived lists or Nepali Wiktionary, and it
  is not filtered by them.
- A model cannot be used to rebuild a sentence of its sources. No n-gram is longer than four
  words. No n-gram of two or more words is stored unless it was seen at least twice in the
  training text (`--cutoffs 1,2,2,2`, the default, refused if lowered without `--experiment`),
  and no word enters a vocabulary unless it was seen at least twice. Exact duplicate sentences
  are removed inside each source before counting, so two occurrences are two different
  sentences of that source. Entropy pruning then removes most of the remaining long n-grams.
  Numbers and words in Latin letters are replaced by class tokens before counting, so telephone
  numbers, e-mail addresses, URLs and identifiers cannot enter a model.
- Benchmark text is never training text. Before counting, every corpus sentence that shares 8 or
  more consecutive words (after the text rules below) with a reference of FLEURS dev or test,
  `benchmarks/voice/manifests/*.jsonl` or `benchmarks/datasets/**` is removed and counted.
  `prepare` stops if it cannot find any reference.

The licence statements above are the position the pipeline records in each manifest. Whether a
pack ships, and under which wording, is the owner's decision.

Leipzig Corpora Collection files (CC BY) could not be downloaded from the build machine: its
download servers time out. Nothing of Leipzig is in any model here. The Leipzig bigram table that
is committed under `tools/dict-pipeline/sources/nepali_extended/` was not used either: it holds
scaled weights, not counts, and it was filtered by the old lexicon.

## 2. Text rules

A model only helps if the text it is asked about is cut into words the same way as the text it
was trained on. The rules exist twice, `tools/lm/lmtext.py` for training and
`NepaliLmText` in the core for the keyboard, and a parity test holds them together
(section 5).

1. Unicode NFC first.
2. A sentence ends at `।`, `॥`, `?`, `!`, `|` and at a line break. A Latin full stop does not end
   a sentence, because abbreviations (`डा.`) and decimal numbers use it.
3. Tokens are maximal runs of one class. Everything else (punctuation, symbols, spaces, hyphens,
   other scripts) separates tokens and is dropped.
   - Devanagari word: U+0900..U+0963 and U+0971..U+097F plus ZWJ and ZWNJ.
   - Number: ASCII or Devanagari digits, with single `. , : / -` between digit groups. It becomes
     the class token `<num>`.
   - Foreign word: Latin letters (ASCII and U+00C0..U+024F), with `'` between letter groups. It
     becomes the class token `<foreign>`.
   - A token of mixed classes is split (`५औँ` is `<num> औँ`, `Facebookमा` is `<foreign> मा`).
   - A run of the same class token is written once (`WiFi router` is one `<foreign>`).
4. A Devanagari token is repaired exactly as the keyboard repairs typed text:
   `DevanagariTextNormalizer.normalizeWord` (the Python port follows it line by line). A token
   longer than 32 characters or without a base letter becomes `<unk>`.
5. The key a model stores for a word is the word without ZWJ and ZWNJ. The written form with
   joiners is kept beside the key when it is the more frequent spelling, so `गर्‍यो` and `गर्यो`
   are one word that is shown as `गर्‍यो`.

Not done on purpose: no spelling is changed and no dictionary is consulted. The plural fold
`हरु` to `हरू` and other variant folds of the keyboard depend on the lexicon, so they are not
applied here; a caller that folds variants must do so before asking the model.

## 3. The pipeline

Python standard library only. Data lives outside the repository in a data directory
(`--data-dir` or `AKSHAR_LING_DATA`).

```
raw/<source>/                  downloads with SOURCE.json (not made by this tool)
corpus/<source>/               train.txt dev.txt test.txt heldout.bin stats.json   prepare
work/ling-lm/counts/<tag>/     types.tsv  <source>.fwd  <source>.rev               count
work/ling-lm/models/<name>/    estimator scratch, cached unpruned model            build
lm/packs/<pack>/<name>.aklm    a model that may ship, with <name>.manifest.json    build
lm/experiments/, lm/internal/  pooled comparisons and internal experiments         build
lm/eval/<label>.json           measurements                                        lmeval.py
```

```
python3 -B tools/lm/lmbuild.py --data-dir D prepare --pack all --fleurs-dir F
python3 -B tools/lm/lmbuild.py --data-dir D count --tag all --pack all
python3 -B tools/lm/lmbuild.py --data-dir D build --tag all --pack open-sa --name NAME \
    --order 3 --vocab 60000 --prune 1e-7
python3 -B -m unittest tools/lm/test_lm.py
```

| Step | Module | What it does |
|---|---|---|
| prepare | `corpus.py` | Reads a source (plain, gzip, bzip2, tab separated column, byte slices of a large file, MediaWiki dump), applies the text rules, drops sentences that are too short (under 2 tokens), too long (over 200), under 60 % Devanagari words, overlapping a benchmark, or exact duplicates, and writes the slices. |
| split | `corpus.py` | A sentence goes to dev, test or train by a 64-bit BLAKE2b hash of its words: 2 % dev and 2 % test for large sources, 10 % and 10 % for sources under one million tokens. A sentence held out in one source is dropped from the training slice of every other source. |
| count | `counts.py`, `extsort.py` | One pass over a training slice writes every 4-word window twice, sorted oldest word first and newest word first, in chunks merged on disk. Cutting the keys gives every n-gram of order 1 to 4, so one count serves every order and every vocabulary size. Counts stay per source, so any source can be left out of a model. |
| vocabulary | `counts.py` | The most frequent words of the chosen sources, at least two occurrences each. Ids are in code point order. |
| estimate | `estimate.py` | Interpolated modified Kneser-Ney (`mkn`), Kneser-Ney with one discount (`kn`) or absolute discounting on raw counts (`abs`), with count cut-offs per order. Three streaming passes; the model is kept as sorted arrays, never as one object per n-gram. |
| prune | `estimate.py` | Entropy pruning (Stolcke): an n-gram is removed when removing it changes the model by less than a threshold; backoff weights are renormalised. |
| write | `aklm.py` | Quantises, writes the file, and holds a reference reader used by the tests. |
| unknown words | `lmbuild.py` | A character n-gram model of the word types of the same sources, stored in the same file. |
| manifest | `lmbuild.py` | Next to every model: sources with licence, URL, sha256 and date of the raw file, counts per slice, dropped sentences and why, options, n-gram counts, sizes, sha256, the pack and licence position, the reconstruction guard. |

The estimator is checked against a slow implementation written from the definition of modified
Kneser-Ney, for orders 1 to 4, and every scheme is checked to give probabilities that sum to one,
with cut-offs and after pruning (`tools/lm/test_lm.py`).

Memory: counting keeps at most two million distinct windows in memory before it writes a sorted
chunk; estimation streams its inputs and holds only the finished model arrays (about 36 bytes an
n-gram in Python).

## 4. The AKLM file format

Version 1, little-endian, read in place. The complete layout is the module comment of
`tools/lm/aklm.py`; in short:

- Header (28 bytes): magic `AKLM`, version, table layout, order, file length, CRC-32 of
  everything after the checksum field, vocabulary size, order of the character model, number of
  sections. Then a section table (tag, offset, length). A reader ignores tags it does not know.
- `VOCB`: the vocabulary in code point order, front-coded in blocks of 16 words, one byte a
  character (U+0900..U+097F is 0x00..0x7F). The id of a word is 5 plus its position. Written
  forms with joiners are listed separately.
- `NGRM`: the word n-grams as a sorted trie in arrays. Every n-gram of order k has its last word,
  a probability, a backoff weight and the index of its first continuation in order k + 1.
- `CHRM`: the character model, in the same table format.
- `TOPU`: the 512 most probable words, for predictions when the history has few continuations.
- `META`: a small JSON description (name, order, sources, packs, licence).
- `MIXW` (optional): one float, the weight of this model in a run-time mixture.

Two table layouts were built and measured (section 7):

| Layout | Storage | Use |
|---|---|---|
| 1, byte columns | one array per field, 1 to 4 bytes an element | fastest lookups |
| 2, bit-packed rows | all fields of an n-gram in one row of exactly as many bits as needed | smallest file |

Probabilities and backoff weights are natural logarithms, stored either as an 8-bit index into a
256-entry codebook (Lloyd's algorithm, with an exact zero for backoff weights) or as 16-bit
linear codes.

Ids: 0 `<unk>`, 1 sentence start, 2 sentence end, 3 `<num>`, 4 `<foreign>`, then the words.

## 5. The runtime

`core/nepali-linguistics/src/commonMain/kotlin/org/akshar/linguistics/lm/`

| Class | Role |
|---|---|
| `NepaliLanguageModel` | The interface every caller uses. |
| `AksharNgramLanguageModel` | One model file. `load(bytes)` validates magic, version, length, CRC-32 and every section bound, and throws `AksharLmFormatException` on anything else; `loadOrNull` returns null instead. Nothing is unpacked: the array is kept and read in place, lookups allocate nothing. |
| `AksharMixtureLanguageModel` | Several model files as one model (packs). |
| `NepaliLmText` | The text rules of section 2 for running text. |
| `NgramTable` | Internal: the table reader for both layouts. |

Unknown words never get probability zero. `unknownWordLogProb(state, word)` is
`logProb(state, <unk>)` plus the character model's score of the spelling, so a string that looks
like a Nepali word costs less than a random one.

Tests (all run on the JVM with kotlinc; see section 7 for what was run):

- `AksharNgramLanguageModelTest`: random models written by an independent test-only writer and
  read by the real reader, both layouts, 8 and 16 bits, orders 1 to 4: header, word ids, joiners,
  backoff arithmetic against a direct definition, state packing, predictions against a full
  scan, unknown words, more than 65,536 words, and damaged files (bit flips, truncation,
  impossible fields with a valid checksum).
- `AksharMixtureLanguageModelTest`: union vocabulary, weighted sums against the single models,
  words that only one model has, states, predictions, weights from files.
- `NepaliLmTextTest`: the tokeniser.
- `AklmFixtureParityTest` (JVM): reads the two tiny models of `tools/lm/fixture/`, which the
  Python pipeline wrote, and compares word ids, probabilities, unknown-word scores, predictions
  and tokenisation with what the Python reference reader computed. `tools/lm/test_lm.py` checks
  that the pipeline still writes those files byte for byte.

## 6. Contract for callers

Loading:

```kotlin
val model: NepaliLanguageModel = AksharNgramLanguageModel.load(bytes)      // one file
val mixed: NepaliLanguageModel = AksharMixtureLanguageModel.of(listOf(base, openSa))  // packs
```

- `bytes` is the whole file, read once. The reader keeps the array and never copies it; the
  caller must not change it. Heap cost is the file size plus a few kilobytes of decode tables.
  A mixture adds three 4-byte tables per model and word of the union vocabulary.
- A damaged or foreign file never loads: the caller gets an exception (or null) and should run
  without a language model.
- Instances are immutable and may be shared between threads.

Asking:

1. Turn text into tokens with `NepaliLmText.tokenize`, `sentences` or, for the text before the
   cursor, `contextTokens`. Do not pass raw text.
2. Start at `startState` at the beginning of a sentence, or at `0L` when the history is unknown.
   Move with `nextState(state, wordId(token))`.
3. `logProb(state, id)` is the natural logarithm of P(word | history). `logProbEnd(state)` is the
   same for the end of the sentence. For a word with id 0 use `unknownWordLogProb(state, word)`.
   No call returns minus infinity or NaN for a valid state.
4. `predict(state, limit)` returns the most probable next words, best first, ties by lower id.
   It never returns a class token, the sentence marks or `<unk>`.
5. A state is a `Long` with the newest `order - 1` word ids, 21 bits each. `nextState` shortens
   it to the longest history the model has continuations for, so two states are equal exactly
   when the model cannot tell the histories apart. A decoder may merge hypotheses with equal
   states.
6. Ids belong to the object that gave them. The ids of a mixture are not the ids of its models,
   and ids change when a model is rebuilt. Store words, not ids.
7. Numbers and Latin words are classes: every number has the probability of `<num>`. A caller
   that compares candidates inside a class must add its own score for the member.
8. Scores of different models or mixtures are comparable only on the same text. A larger
   vocabulary spreads probability over more words.

What the model does not do: it does not correct spelling, it does not know the user's own words
(personalization stays in the overlay), it does not fold spelling variants, and it does not see
across a sentence end.

For the owners of other modules (nothing of theirs was changed here):

- Voice decoder: score a hypothesis word by word with the calls above, add `logProbEnd` when the
  utterance ends, and weight the sum against the acoustic score with a scale fitted on FLEURS dev.
  Tokenise the hypothesis text with `NepaliLmText` first, because the recogniser writes digits
  and Latin words.
- Next-word prediction: `predict(stateAfter(contextTokens(textBeforeCursor)), n)`, then merge
  with the user's overlay and filter with the lexicon as today. The model does not replace the
  offensive-word filter.
- Autocorrect and candidate ranking: add `weight * logProb(state, wordId(candidate))` to the
  existing score of each candidate; an unknown candidate uses `unknownWordLogProb`.
- Android: read the asset of each installed pack into a `ByteArray` on a background thread, call
  `loadOrNull`, build the mixture once, keep it for the life of the keyboard service.

## 7. Measurements

Raspberry Pi 5, JDK 17, kotlinc 2.3.20. Not Android.

Corpus preparation (training slices, after all filters):

| Source | Pack | Register | Sentences | Tokens | Dropped: benchmark overlap | Dropped: duplicate | Dropped: held out elsewhere |
|---|---|---|---:|---:|---:|---:|---:|
| Common Voice sentences | base | conversational | 933 | 5,506 | 0 | 1 | 0 |
| Tatoeba | base | conversational | 3,541 | 18,134 | 0 | 61 | 0 |
| Global Voices | base | news | 4,441 | 62,616 | 0 | 287 | 0 |
| Nepali Wikipedia | open-sa | encyclopedic | 408,721 | 5,695,949 | 0 | 38,107 | 173 |
| Nepali Wikibooks | open-sa | literary | 31,228 | 304,793 | 0 | 7,658 | 0 |
| OpenSLR 54 transcripts | open-sa | spoken | 67,221 | 202,380 | 0 | 72,076 | 0 |
| IndicCorp v2 (four parts) | internal | news and web | 4,307,324 | 63,297,795 | 1 | 83,168 | 325 |

The base pack has 86,256 training tokens. A first base-pack trigram model (`ne-base-3g`, count
cut-offs 1,2,2) is 205,114 bytes (135,106 gzip) with 7,916 words, 9,599 bigrams and 5,050
trigrams; on the development slices of its own three sources its perplexity is 249.8 with 21.0 %
of the words unknown (unquantised probabilities, Python estimator). That is far too little text
for a useful model, and it is all that the production class holds today.

Everything else is `NOT_MEASURED` yet: models of the `open-sa` pack, orders 2 to 4, vocabulary
sizes, pruning levels, smoothing schemes, the run-time mixture against a pooled model, the
predictor that ships today on the same inputs, registers, unknown-word separation, speed, load
time and memory.

## 8. What is not done

- The experiments listed above, and the choice of the size points that could ship.
- Safeguards asked for after the first design: a document-frequency threshold beside the count
  threshold for every stored n-gram, a filter for person names, and a reconstruction test that
  tries to regenerate source sentences from a finished model. Preparation already records a
  document number for every training sentence (`train.docs`); the rest is not written.
- `PACK.json` files for real packs (the command exists; no pack has been assembled).
- A morphology-aware variant.
- Nothing has run on Android.
