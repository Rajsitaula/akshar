# The Nepali word n-gram language model

Akshar's statistical language model: a word-level backoff n-gram model of order 1 to 4, built
offline by `tools/lm/` and read on the device by `org.akshar.linguistics.lm` in
`core/nepali-linguistics`. It gives a probability to the next word given the words before it. The
voice decoder, next-word prediction, autocorrect and candidate ranking can all ask it the same
question through one interface, `NepaliLanguageModel`.

It is not a neural model. It has no native code, needs no network and adds no runtime
dependency. A model is one file that is read in place, from a `ByteArray` or from a mapped file.

Status on 2026-12-30: the pipeline, the file format, the reader, the run-time mixture, the
safeguards against reconstruction and their tests exist, and the pruned 2.5 MB `open-sa` pack
(`ne-open-sa-3g-p1e-6g.aklm`, 2,483,130 bytes, 94,301 words, order 3, CC BY-SA 4.0) is bundled in
`app/src/main/assets/ime/lm/ne_NP/open-sa/` in every edition (Strict Offline, Offline Complete and
Full) following the owner's approval of 2026-12-25. Voice dictation and typing share one mapped
read-only model instance offline with no runtime downloads; if no pack can be read every feature
falls back cleanly to `null`. Sections 8 and 10 record what has been measured on a Raspberry Pi 5
desktop JVM 17 (nothing here is an Android device measurement) and section 9 records what remains.

## Contents

1. [Data policy: packs](#1-data-policy-packs)
2. [Text rules](#2-text-rules)
3. [The pipeline](#3-the-pipeline)
4. [Safeguards against reconstruction](#4-safeguards-against-reconstruction)
5. [The AKLM file format](#5-the-aklm-file-format)
6. [The runtime](#6-the-runtime)
7. [Contract for callers](#7-contract-for-callers)
8. [Measurements](#8-measurements)
9. [What is not done](#9-what-is-not-done)
10. [Typing: next words and Romanized candidates](#10-typing-next-words-and-romanized-candidates)
11. [Romanized keys with two readings: the kind of the previous word](#11-romanized-keys-with-two-readings-the-kind-of-the-previous-word)
12. [A spelling replacement and the words before it](#12-a-spelling-replacement-and-the-words-before-it)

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
- Text that exists on one machine only (an additional internal corpus) is not described in this
  repository at all. It is listed in `sources.local.json` of the data directory, in the format of
  the source list of `tools/lm/sources.json`. Every source of that file is of class `internal`,
  whatever the file says: an entry that names another class or pack, or an id that
  `sources.json` already uses, stops the pipeline. So nothing listed there can reach a pack.
- Packs are combined at run time, not at build time: `AksharMixtureLanguageModel` loads the model
  files that are installed and adds their probabilities with weights. Nothing of one file is
  copied into another, so a pack can be removed without rebuilding anything. Section 8 reports
  what this separation costs against one model trained on the pooled text.
- Nothing quarantined is read, at any step: not as text, not as vocabulary, not as a filter and
  not for evaluation. A source whose resource the survey marks other than approved stops the
  pipeline. The vocabulary of a model is the most frequent words of its own training text. It
  does not come from the shipped lexicon, the Brihat-derived lists or Nepali Wiktionary, and it
  is not filtered by them.
- A model that may ship passes the reconstruction test of section 4 before it is written, and
  its manifest records the limits and the result.
- No list derived from a voter roll is read. The person-name filter uses only the rows of the
  names pack that come from Wikidata.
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
(section 6).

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
sources.local.json             sources of this machine only, always class internal            (by hand)
corpus/<source>/               train.txt train.docs dev.txt test.txt heldout.bin stats.json   prepare
corpus/<source>/               train.groups, for a source that names groups of documents     prepare
work/ling-lm/counts/<tag>/     types.tsv  <source>.fwd  <source>.rev                          count
work/ling-lm/counts/<tag>/     <source>.df1 .. .df4, document frequencies                     docfreq
work/ling-lm/counts/<tag>/     <source>.gf1 .. .gf4, group frequencies (with train.groups)    docfreq
work/ling-lm/models/<name>/    estimator scratch, cached unpruned model, removals.txt         build
lm/packs/<pack>/<name>.aklm    a model that may ship, with <name>.manifest.json               build
lm/experiments/, lm/internal/  pooled comparisons and internal experiments                    build
lm/eval/<label>.json           measurements                                                   lmeval.py
```

```
python3 -B tools/lm/lmbuild.py --data-dir D prepare --pack all --fleurs-dir F
python3 -B tools/lm/lmbuild.py --data-dir D count --tag open --pack base --pack open-sa
python3 -B tools/lm/lmbuild.py --data-dir D docfreq --tag open --pack base --pack open-sa
python3 -B tools/lm/lmbuild.py --data-dir D build --tag open --pack open-sa --name ne-open-sa-3g \
    --order 3 --vocab 120000 --min-count 1,3,3 --min-df 1,2,3 --min-word-df 3 --names pair \
    --guard-rounds 8
python3 -B tools/lm/lmeval.py --data-dir D reference-fit --model packs/base/A.aklm,packs/open-sa/B.aklm
python3 -B tools/lm/lmbuild.py --data-dir D weight --model packs/open-sa/B.aklm --weight 0.77
python3 -B tools/lm/reconstruct.py --data-dir D --model lm/packs/open-sa/B.aklm
python3 -B -m unittest tools/lm/test_lm.py
```

| Step | Module | What it does |
|---|---|---|
| prepare | `corpus.py` | Reads a source (plain, gzip, bzip2, tab separated column, byte slices of a large file, MediaWiki dump), applies the text rules, drops sentences that are too short (under 2 tokens), too long (over 200), under 60 % Devanagari words, overlapping a benchmark, or exact duplicates, and writes the slices. `train.docs` holds the document number of every training sentence: the page for a MediaWiki dump, the line of the source otherwise. A text file can mark its own documents (`"documents": "marked"` in the source entry): a line that starts with the character U+0000 ends a document, and what follows the mark on that line is the label of the group of the next document, for example its author. `train.groups` then holds that label for every training sentence; a document without a label is a group of its own. |
| split | `corpus.py` | A sentence goes to dev, test or train by a 64-bit BLAKE2b hash of its words: 2 % dev and 2 % test for large sources, 10 % and 10 % for sources under one million tokens. A sentence held out in one source is dropped from the training slice of every other source. A source that arrives already split by its owner (by document, say) is listed with `"held_out_percent": 0`: all of it is training text, nothing of it is held out here, and what the other sources hold out is still dropped from it. |
| count | `counts.py`, `extsort.py` | One pass over a training slice writes every 4-word window twice, sorted oldest word first and newest word first, in chunks merged on disk. Cutting the keys gives every n-gram of order 1 to 4, so one count serves every order and every vocabulary size. Counts stay per source, so any source can be left out of a model. |
| docfreq | `counts.py` | For every n-gram of order 1 to 4, the number of different documents it occurs in and, for a source with `train.groups`, the number of different groups. The sentences of a group need not be adjacent. |
| vocabulary | `counts.py` | The most frequent words of the chosen sources that occur in enough documents (`--min-word-df`). Ids are in code point order. |
| estimate | `estimate.py` | Interpolated modified Kneser-Ney (`mkn`), Kneser-Ney with one discount (`kn`) or absolute discounting on raw counts (`abs`). An n-gram is kept only above the limits of its order on occurrences (`--min-count`), documents (`--min-df`) and groups of documents (`--min-groups`), and only if no filter of section 4 rejects it. Three streaming passes; the model is kept as sorted arrays, never as one object per n-gram. |
| prune | `estimate.py` | Entropy pruning (Stolcke): an n-gram is removed when removing it changes the model by less than a threshold; backoff weights are renormalised. |
| write | `aklm.py` | Quantises, writes the file, and holds the reference reader used by the tests and by `lmeval.py reference`. |
| unknown words | `lmbuild.py` | A character n-gram model of the word types of the same sources, stored in the same file. |
| guard | `reconstruct.py`, `lmbuild.py` | The reconstruction test and the targeted removal of section 4. |
| weight | `lmbuild.py`, `lmeval.py` | `reference-fit` fits the mixture weights of several files on development text (EM); `weight` stores one in a file. |
| manifest | `lmbuild.py` | Next to every model: sources with licence, URL, sha256 and date of the raw file, counts per slice, dropped sentences and why, options, n-gram counts, sizes, sha256, the pack and licence position, the limits, filters, removal list hash and the result of the reconstruction test. |

The estimator is checked against a slow implementation written from the definition of modified
Kneser-Ney, for orders 1 to 4, and every scheme is checked to give probabilities that sum to one,
with limits and after pruning (`tools/lm/test_lm.py`).

Memory: counting keeps at most two million distinct windows in memory before it writes a sorted
chunk; estimation streams its inputs and holds only the finished model arrays (about 36 bytes an
n-gram in Python). Section 8 gives the measured peaks.

## 4. Safeguards against reconstruction

A model that ships must not let anybody rebuild sentences of its sources. The governance study
(`reports/governance/STATISTICS_DISTRIBUTION.md`, section 9) proposed engineering safeguards;
this is what the pipeline does and what was measured. None of this is a legal threshold.

1. Order. Shipped models are of order 3. Order 4 was built and measured (section 8) and is not
   proposed for shipping.
2. Limits on every kept n-gram, per order: occurrences (`--min-count`) and number of different
   documents (`--min-df`). A word enters the vocabulary only if it occurs in at least
   `--min-word-df` documents. Limits may not fall with the order. Exact duplicate sentences are
   removed inside each source before counting.

   A document limit says little when many documents have one origin: a refrain, a signature line
   or a standing introduction that one author repeats in a hundred documents is in a hundred
   documents. For a source that names groups of documents (the documents of one author),
   `--min-groups` and `--min-word-groups` are the same limits counted in groups. They need a
   model of one source, because a group can have documents in several sources and the numbers
   of two sources cannot be added. If the group is an account and not a person, several people
   may stand behind one label: the limit is then stricter than it reads for them and exact for
   everyone else.
3. Person names (`--names off|pair|any`). The names come from the `wikidata:person` rows of the
   names pack. `pair` drops an n-gram that holds two adjacent name words, or any word directly
   after an honorific; `any` drops every n-gram of two or more words with a name word. Single
   words stay in the vocabulary: a name is a word people type.
4. Numbers and Latin words are class tokens before counting, so telephone numbers, e-mail
   addresses, URLs and identifiers cannot enter a model, and a number sequence is one token.
5. One model per licence group, combined only at run time, so a group can be removed.
6. The reconstruction test (`tools/lm/reconstruct.py`). It asks of the finished file, with the
   reader the device uses: starting from the sentence start, from any word or from any stored
   history, and always taking the most probable next word, how long a run of words of a training
   sentence comes out? Because the state of the model is the last `order - 1` words, this is
   decided by one pass over the training slices: at each position, is the next word the reader's
   first choice? The test reports the longest run, the number of different spans of 8 words, and
   how many of those occur in one document only. It fails when a span of 8 or more words that
   occurs in a single document comes out. Spans that many documents share (infobox and stub
   sentences of Wikipedia, for example) are counted but do not fail the test: they are not one
   author's sentence. With `--unit group` (`--guard-unit group` in `build`) a span fails when
   all the documents it occurs in belong to one group, which is the stricter reading for a
   source where one author has many documents.
7. Targeted removal (`--guard-rounds N`). Limits alone did not pass the test at any level tried
   (section 8), so the build repeats: write the file, run the test, put on a removal list the
   longest stored n-gram that ends at the last word of every failing span, and estimate again
   without any n-gram that contains a listed one, until the test passes. The list stays in the
   build directory; the manifest records its size and hash, never its words.

8. Lists handed in by the builder. The name filter knows only names that Wikidata has. For a
   source whose own identifiers are known to the builder (the names of its authors, the name of
   the place it came from), `--exclude-words FILE` keeps the listed words out of the vocabulary,
   so they are the unknown word wherever they occur and no n-gram can hold them, and
   `--remove-ngrams FILE` adds n-grams that are never stored, nor any n-gram that contains one,
   beside the list of step 7 and untouched by it. The manifest records how many words and
   n-grams the lists held and their hash; the recorded build command names them as `LIST`, not
   by path.

The manifest of every model that may ship carries the limits by order, the name filter, the
size of the removal list and the test result (`reconstruction_guard`). The test and the manifest
hold lengths and counts only, never text.

What the test does not show: it measures greedy regeneration. Someone with the file can still
read off which word pairs and triples were frequent in the sources; that is what a language
model is.

## 5. The AKLM file format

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

Two table layouts were built and measured (section 8):

| Layout | Storage | Use |
|---|---|---|
| 1, byte columns | one array per field, 1 to 4 bytes an element | fastest lookups |
| 2, bit-packed rows | all fields of an n-gram in one row of exactly as many bits as needed | smallest file |

Probabilities and backoff weights are natural logarithms, stored either as an 8-bit index into a
codebook of at most 256 levels or as 16-bit linear codes. The 8-bit codebook is made by Lloyd's
algorithm. For probabilities a value weighs the square root of its probability when the cells
are chosen, and a level decodes to the logarithm of the mean probability of its cell, so the
probability mass of a cell is kept. For backoff weights every value weighs the same, a level is
the mean, and zero is exact. The first codebook counted every stored n-gram once: nearly all
levels went to rare n-grams, the 512 most probable words shared 5 levels, and the probabilities
of the empty history summed to 0.97. Section 8 has the comparison.

Ids: 0 `<unk>`, 1 sentence start, 2 sentence end, 3 `<num>`, 4 `<foreign>`, then the words.

## 6. The runtime

`core/nepali-linguistics/src/commonMain/kotlin/org/akshar/linguistics/lm/`, and
`src/jvmMain/.../lm/AklmFiles.kt` for mapped files.

| Class | Role |
|---|---|
| `NepaliLanguageModel` | The interface every caller uses. |
| `AksharNgramLanguageModel` | One model file. `load` validates magic, version, length, CRC-32 and every section bound, and throws `AksharLmFormatException` on anything else; `loadOrNull` returns null instead. Nothing is unpacked: the bytes are kept and read in place, lookups allocate nothing. |
| `AklmBytes` | The bytes of a file: a size and a byte at an index. `load(ByteArray)` wraps an array; any other storage implements the two members. |
| `AklmFiles`, `AklmBuffer` (JVM and Android) | `AklmFiles.map(file)` maps a file read-only and loads it; `map(channel, offset, length)` maps a region, which is how an uncompressed asset inside an APK is reached. `verifyChecksum = false` skips the one pass over the file that the CRC needs, so no page is read before it is used. |
| `AksharMixtureLanguageModel` | Several model files as one model (packs). |
| `LanguageModelPacks`, `LanguageModelPackFiles` | Finds the installed packs and builds the one model of the keyboard (section 6.1). Plain Kotlin, no platform call. |
| `LanguageModelHolder` (JVM and Android) | Keeps that model for the process: loaded once, shared by typing and voice. |
| `NepaliTypingLanguageModel`, `TypingLanguageModelConfig` | What next-word prediction and Romanized candidate ranking ask of the model (section 10). |
| `NepaliLmText` | The text rules of section 2 for running text. |
| `NgramTable` | Internal: the table reader for both layouts. |

Unknown words never get probability zero. `unknownWordLogProb(state, word)` is
`logProb(state, <unk>)` plus the character model's score of the spelling, so a string that looks
like a Nepali word costs less than a random one.

One instance serves typing and voice. An instance is immutable after loading and holds no
per-caller state: the state of a history is a `Long` the caller keeps. The app has one
`LanguageModelHolder` (`AksharLanguageModels`); the typing providers and the voice controller ask
it, so the installed packs are opened once and the same mapped object goes to the predictor, to
the transliterator and to the voice decoder. `LanguageModelSharingTest` has eight threads ask one
holder at once and checks that the model file is opened once and every caller holds the same
object.

The vocabulary is not held a second time. Words are read from the `VOCB` section in place:
`wordId` is a binary search over the front-coded blocks and `wordOf` decodes one block. The
reader makes no string table and no hash map. A mixture keeps, per model, two `Int` arrays that
translate between the ids of the model and the ids of the union vocabulary (4 bytes a word
each); its cache of spelling scores is allocated only when an unknown word is first scored.

Sharing word ids with the lexicon (`AksharBinaryLexicon`) was examined and is not done:

- Measured on the files of section 8: 45.2 % of the words of the open-sa model and 87.2 % of the
  words of the base model are keys of the shipped lexicon (165,444 keys); of the tokens of the
  development text, 90.9 % are in the model and 79.9 % are in both. A model that could only name
  lexicon words would lose 11 points of token coverage.
- The saving would be the `VOCB` section: 459,614 of 4,223,513 bytes in the open-sa file, and
  that part is mapped, not heap.
- What it would take: a lexicon id space that covers the model vocabulary (or a model limited
  to lexicon words), ids that stay stable between lexicon builds or a lexicon hash in the model
  header that the reader checks, a build that reads the lexicon word list, a reader variant
  without `VOCB`, and every pack built against the same list, which would also remove the
  translation tables of the mixture. This couples every model file to one lexicon build, so it
  is a decision for the owners of both.

Tests (all run on the JVM with kotlinc; see section 8 for what was run):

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
- `AklmFilesTest` (JVM): a mapped file, a mapped region at an offset and a heap buffer give the
  same answers as the array, with and without the checksum pass; a damaged mapped file is
  refused.

### 6.1 Packs in the app

The app looks for installed packs in its own assets and nowhere else. Every edition bundles the
separately licensed `open-sa` pack (`app/src/main/assets/ime/lm/ne_NP/open-sa/`), holding
`ne-open-sa-3g-p1e-6g.aklm` (2,483,130 bytes, 94,301 words, order 3), `PACK.json` and the full
CC BY-SA 4.0 legal code in `LICENSE` (owner approval of 2026-12-25). If no usable pack is present
or a file fails validation, the app runs without a language model as before.

```
app/src/<source set>/assets/ime/lm/ne_NP/<pack>/
    PACK.json      written by `lmbuild.py pack`: id, component "language-model", licence_spdx,
                   licence_file, licence_file_sha256, attribution, files[]
    LICENSE        the licence text PACK.json names
    <name>.aklm    one model file
```

`LanguageModelPacks.load` (`core/nepali-linguistics`, common code; until 2026-12-25 it lived in
the voice package of the app as `ShrotaLanguageModelPacks`) reads every folder under
`ime/lm/ne_NP/` in name order and builds one model. It has no platform call: the licence digest
is a plain Kotlin SHA-256 (`Sha256`, checked against the published vectors and against the
platform digest at every padding length).

- A pack is used only when its `PACK.json` parses, says `component: "language-model"`, has an
  `id` and a `licence_spdx`, and names a licence file that is present, is not empty, and has the
  recorded SHA-256 when one is recorded. A pack without its licence text is not used.
- The model is the first entry of `files[]` whose `.aklm` file is present and loads. The reader's
  own checks (magic, version, length, CRC-32, section bounds) apply, and `size_bytes` and
  `vocab_size` of the entry must match the file when they are given. A pack folder should hold
  one model file: the size points of section 8.3 are alternatives, not parts.
- One usable pack gives its model as is. Several give an `AksharMixtureLanguageModel` with the
  weights stored in the files; if they cannot be mixed, the model with the largest vocabulary is
  used alone.
- Anything else, including any exception or error while reading, means that pack is left out;
  with no pack left the answer is null. Nothing is downloaded, nothing is written, and no call
  throws.

On Android the model file is mapped in place from the APK
(`AssetManager.openFd` and `AklmFiles.map(channel, offset, length)`), which needs the asset to be
stored uncompressed: `androidResources { noCompress += "aklm" }` in `app/build.gradle.kts`. A
compressed asset cannot be mapped and is treated as no pack (`AssetLanguageModelPackFiles`).

`AksharLanguageModels` (`app/src/main/kotlin/.../ime/nlp/`) is the holder of the process. Whoever
asks first maps the files, and the result, including "none", is kept:

- The voice controller calls `ensureLoaded` on the worker thread that loads the voice engine,
  as before.
- The typing providers call `ensureLoadedInBackground` before they ask for candidates. It starts
  one daemon thread and returns at once; until the load has finished, candidates are what they
  are without a model, so no key waits for a file.
- `typingModelFor(field)` is null in password and PIN fields, in email address fields and in
  fields that are not text, the fields in which the keyboard offers no suggestions. The model is
  read-only: nothing the user types reaches it and nothing is learned from any field.
- `release` (called with the voice model when the system asks for memory) forgets the model; a
  feature that is using it keeps its own reference, and the next request maps the packs again.

The voice decoder uses a model only when it knows at least 50,000 words
(`ShrotaDecoderConfig.MIN_LANGUAGE_MODEL_WORDS`); see `docs/architecture/VOICE_TYPING.md`. Typing
has no such limit, because it only adds behind the shipped tables (section 10).

`ShrotaLanguageModelPacksTest` (app) runs the loader on a directory with the tiny models of
`tools/lm/fixture/`: no folder, a complete pack, a missing, empty or different licence text, a
damaged, truncated or empty model, a manifest that is not JSON, describes another size, another
component or a path outside the pack, a reader that throws an error, two packs mixed, and the
holder. The Android part (assets, `openFd`, the Gradle rule) is compiled and run only by the
Android build.

## 7. Contract for callers

Loading:

```kotlin
val base = AksharNgramLanguageModel.load(bytes)                 // a ByteArray holding the file
val openSa = AklmFiles.map(File(dir, "ne-open-sa-3g.aklm"))     // JVM and Android: mapped
val model: NepaliLanguageModel = AksharMixtureLanguageModel.of(listOf(base, openSa))
```

- An array is kept and never copied; the caller must not change it. Its heap cost is the file
  size plus a few kilobytes of decode tables. A mapped file costs those few kilobytes of heap;
  its pages belong to the page cache and the system can drop and reload them.
- `AksharMixtureLanguageModel.of(models, weights)` takes the weights stored in the files (`MIXW`)
  when `weights` is null and renormalises them over the models given, so the same call works
  with one pack or several. A single file can also be used directly: it is a
  `NepaliLanguageModel` itself.
- A damaged or foreign file never loads: the caller gets an exception (or null) and should run
  without a language model.
- Instances are immutable and may be shared between threads and between features.

Asking:

1. Turn text into tokens with `NepaliLmText.tokenize`, `sentences` or, for the text before the
   cursor, `contextTokens`. Do not pass raw text.
2. Start at `startState` at the beginning of a sentence, or at `0L` when the history is unknown.
   Move with `nextState(state, wordId(token))`; `NepaliLmText.stateAfter(model, tokens)` does
   both for a list of tokens.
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
- Next-word prediction and Romanized candidate ranking: done, through
  `NepaliTypingLanguageModel` (section 10). The model does not replace the offensive-word
  filter; a word it proposes passes the lexicon's eligibility policy or is not shown.
- Autocorrect: not connected. The same wrapper's `contextEvidence` is the quantity to add.
- Android: store each pack's model uncompressed, map it with `AklmFiles.map` (a file) or with
  the channel, offset and length of the asset, on a background thread; call the mixture once and
  keep it for the life of the keyboard service. Reading the asset into a `ByteArray` and calling
  `loadOrNull` also works and costs the file size in heap.

## 8. Measurements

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

Machine and reader are named with every table. "Python" is the reference reader of
`tools/lm/aklm.py` on the quantised file; "JVM" is the Kotlin reader. Both give the same
perplexities and prediction rates to the digits shown. Only development slices were used: no
test slice, no FLEURS test, no held-out benchmark.

Terms: `OOV` is the share of running words outside the vocabulary. `ppl` is the perplexity over
the words the model knows (unknown words skipped), so it flatters a small vocabulary. `ppl open`
scores every word, an unknown one through `<unk>` and the character model; it is the number to
compare between configurations. Top 1 / 3 / 5 is how often the next word is among the first
1, 3 or 5 predictions, over every position of the text.

### 8.1 The two models that follow the shipping rules

Order 3, limits of occurrences 1 / 3 / 3 and of documents 1 / 2 / 3 by order, vocabulary words
in at least 3 documents, name filter `pair`, targeted removal, 8-bit codebooks, byte columns.

| | `ne-base-3g` | `ne-open-sa-3g` |
|---|---:|---:|
| Training tokens | 86,256 | 6,203,122 |
| Vocabulary | 4,761 | 94,301 |
| n-grams of 1 / 2 / 3 words | 4,761 / 5,059 / 2,291 | 94,301 / 289,987 / 159,721 |
| File, bytes (gzip) | 140,350 (93,166) | 4,217,181 (2,108,707) |
| Build time, peak memory (Python) | 3.7 s, 76 MB | 1,070 s with 4 guard rounds, 467 MB |
| Mixture weight (EM on 17,543 development events) | 0.221 | 0.779 |
| Reconstruction: longest run | 11 words | 23 words |
| Reconstruction: spans of 8 words, of these from one document | 4, 0 | 512, 0 |
| n-grams on the removal list | 0 | 140 |

Counting the six sources took 96 s (peak 615 MB) and their document frequencies 149 s (peak
390 MB).

Perplexity and unknown words (Raspberry Pi 5, Python and JVM agree):

| Development set (words) | base OOV | base ppl open | open-sa OOV | open-sa ppl | open-sa ppl open | both OOV | both ppl open |
|---|---:|---:|---:|---:|---:|---:|---:|
| conversational (1,645) | 18.5 % | 1,756.6 | 7.7 % | 955.5 | 2,987.5 | 5.5 % | 1,207.8 |
| spoken, OpenSLR 54 (12,722) | 40.7 % | 31,261.0 | 7.3 % | 728.3 | 2,236.4 | 7.2 % | 2,202.9 |
| encyclopedic (59,527) | 39.4 % | 125,448.0 | 7.7 % | 576.3 | 2,617.9 | 7.7 % | 2,748.0 |
| literary (19,765) | 51.3 % | 562,053.5 | 14.0 % | 1,291.5 | 23,779.1 | 14.0 % | 23,783.4 |
| news, Global Voices (4,047) | 29.0 % | 36,829.8 | 11.5 % | 1,249.6 | 13,539.8 | 10.2 % | 8,388.1 |
| news and web, IndicCorp (87,126) | 38.4 % | 132,126.5 | 8.6 % | 1,250.5 | 6,978.0 | 8.6 % | 6,770.3 |
| FLEURS dev references (2,560) | 33.1 % | 67,587.9 | 7.9 % | 1,238.3 | 5,814.5 | 7.9 % | 5,541.0 |

"both" is the run-time mixture of the two files. The base pack alone leaves 18 to 51 % of the
words unknown: it is 86 thousand tokens of text.

Next word among the first 1 / 3 / 5 predictions (Raspberry Pi 5, JVM), against the predictor
that ships today (`NepaliWordPredictor.predictNextWords` with the shipped lexicon) at the same
positions:

| Development set | shipped predictor | base | open-sa | both |
|---|---|---|---|---|
| conversational | 3.1 / 5.1 / 5.4 % | 10.0 / 16.0 / 20.0 % | 5.7 / 9.6 / 12.8 % | 7.5 / 13.0 / 18.4 % |
| spoken | 1.2 / 1.9 / 2.1 % | 2.5 / 5.3 / 6.5 % | 6.9 / 12.0 / 14.4 % | 7.0 / 11.9 / 14.5 % |
| encyclopedic | 1.4 / 2.7 / 3.0 % | 4.7 / 8.2 / 9.5 % | 12.9 / 20.5 / 24.1 % | 12.8 / 20.7 / 24.2 % |
| literary | 0.9 / 1.5 / 1.7 % | 2.6 / 4.6 / 5.6 % | 6.0 / 10.1 / 12.3 % | 6.1 / 10.2 / 12.4 % |
| news | 2.4 / 3.7 / 4.1 % | 5.8 / 9.7 / 11.3 % | 6.7 / 12.4 / 14.7 % | 7.8 / 13.7 / 16.6 % |
| news and web | 2.3 / 3.4 / 3.7 % | 4.2 / 7.2 / 8.8 % | 7.0 / 13.0 / 15.8 % | 7.1 / 13.2 / 16.1 % |
| FLEURS dev references | 2.0 / 2.6 / 3.0 % | 4.9 / 8.7 / 9.9 % | 8.0 / 13.8 / 16.0 % | 8.2 / 13.9 / 16.2 % |

The shipped predictor gives no answer at 67 to 83 % of these positions. On the 45 rows of
`benchmarks/datasets/v2_realworld/contextual_prediction.jsonl` (development benchmark) the order
is the other way round: the shipped predictor has the expected word first in 68.9 % of the rows
(top 5: 84.4 %), base 15.6 %, open-sa 6.7 %, both 11.1 % (top 5: 40.0 %). The shipped tables hold
hand-written everyday phrases; the models hold what Wikipedia, transcripts and 86 thousand
tokens of base text contain. The model is an addition to the shipped tables for running text,
not a replacement, and conversational text is what it lacks.

Unknown words (JVM, 3,000 real words outside the vocabulary against the same words with one
edit, and against random strings; area under the curve of the spelling score): open-sa 0.851
and 0.9998, base 0.771 and 0.9994.

Load, memory and speed (Raspberry Pi 5, JDK 17, `-Xmx1g`; load includes the checksum pass;
resident memory is `VmRSS` before and after loading and predicting once):

| Configuration | Bytes | Load, median (first load in a fresh JVM) | Heap added | Resident before / after | Word ids / s | Probabilities / s | Predictions of 5 / s |
|---|---:|---|---:|---|---:|---:|---:|
| base, array | 140,350 | 0.8 ms (33 ms) | 154,488 B | 37,940 / 39,388 kB | 3.33 M | 5.29 M | 212,989 |
| open-sa, array | 4,217,181 | 14.7 ms (57 ms) | 5,257,000 B | 38,644 / 44,476 kB | 2.40 M | 2.12 M | 28,705 |
| open-sa, mapped | 4,217,181 | 14.9 ms (59 ms) | 14,384 B | 39,080 / 44,224 kB | 2.31 M | 2.15 M | 22,635 |
| both, arrays | 4,357,531 | 112 ms (245 ms) | 6,565,232 B | 38,804 / 53,792 kB | 1.24 M | 0.98 M | 11,925 |
| both, mapped | 4,357,531 | 115 ms (341 ms) | 1,182,512 B | 38,656 / 54,516 kB | 1.84 M | 0.97 M | 11,914 |

Mapping removes the file from the heap (5.3 MB to 14 kB for one file) and costs nothing
measurable in lookups. The resident size is the same here because the checksum pass touches
every page; without it (`verifyChecksum = false`) pages are read as they are used, which was
not measured. A mixture takes about 0.1 s to build its union vocabulary and 1.2 MB of heap.

### 8.2 Limits, the reconstruction test and targeted removal

Open-sa trigram models, Raspberry Pi 5, Python. Perplexity is that of the build's own
development slices before quantisation; "single" is the number of 8-word spans that come out
and occur in one document only (the test passes at 0).

| Occurrences 2 / 3 words | Documents 2 / 3 words | Bytes | Dev ppl | Longest run | Spans | Single |
|---|---|---:|---:|---:|---:|---:|
| 3 / 3 | 2 / 3 | 4,223,513 | 691.0 | 23 | 955 | 238 |
| 5 / 5 | 3 / 5 | 2,703,459 | 802.3 | 19 | 374 | 78 |
| 10 / 10 | 5 / 10 | 1,707,748 | 965.5 | 19 | 180 | 21 |
| 20 / 20 | 10 / 20 | 1,400,523 | 1,141.0 | 14 | 88 | 10 |
| 40 / 40 (the study's proposal) | 20 / 30 | 1,268,141 | 1,324.3 | 14 | 48 | 3 |
| 3 / 3 with targeted removal (140 n-grams) | 2 / 3 | 4,217,181 | 708.1 | 23 | 512 | 0 |

Raising the limits never passed the test and nearly doubled the perplexity. Removing 140
n-grams passed it at a cost of 2.5 % in perplexity. Single-document spans by round of the
removal: 238, 66, 11, 1, 0. The rows above the last were tested with the first codebook, which
changes the ranking slightly (947 spans and 233 single for the first row then).

### 8.3 Size against accuracy, orders, and what each safeguard costs

Raspberry Pi 5, Python reference reader on the quantised files. Every row is an open-sa model
with the limits of 8.1 unless it says otherwise. The columns are `ppl open` on four of the
development sets and the top 1 / top 5 rate on the encyclopedic set. "Test" is the
reconstruction test: the number of 8-word spans from a single document (0 passes); a dash
means the file was not tested.

| Model | Bytes | conversational | spoken | encyclopedic | FLEURS dev | Top 1 / 5 | Test |
|---|---:|---:|---:|---:|---:|---|---|
| order 3, delivered (`ne-open-sa-3g`) | 4,217,181 | 2,987.5 | 2,236.4 | 2,617.9 | 5,814.5 | 12.9 / 24.1 % | 0 |
| no targeted removal | 4,223,515 | 2,974.6 | 2,222.4 | 2,523.7 | 5,804.4 | 13.4 / 24.7 % | 238 |
| no targeted removal, no name filter | 4,258,951 | 2,960.9 | 2,202.6 | 2,455.7 | 5,801.0 | 13.6 / 25.0 % | - |
| pruned 1e-8, removal list of the parent | 4,194,011 | 2,985.0 | 2,237.5 | 2,618.1 | 5,816.9 | 12.9 / 24.1 % | 0 |
| pruned 1e-7, removal list of the parent | 4,003,823 | 2,991.7 | 2,252.1 | 2,625.1 | 5,837.4 | 12.8 / 24.1 % | 7 |
| pruned 3e-7, removal list of the parent | 3,560,814 | 3,007.3 | 2,289.0 | 2,661.8 | 5,866.2 | 12.8 / 24.0 % | 11 |
| pruned 1e-6, removal list of the parent | 2,483,027 | 3,289.6 | 2,466.9 | 2,885.2 | 6,250.0 | 12.4 / 23.3 % | 15 |
| pruned 1e-6 with its own guard rounds (`ne-open-sa-3g-p1e-6g`) | 2,483,130 | 3,289.9 | 2,470.2 | 2,879.6 | 6,286.7 | 12.5 / 23.3 % | 0 |
| order 2, guarded (`ne-open-sa-2g`) | 2,455,982 | 3,040.3 | 2,252.4 | 2,834.1 | 5,989.5 | 11.2 / 22.5 % | 0 |
| order 4, guarded (`ne-open-sa-4g`) | 4,835,465 | 2,998.4 | 2,278.6 | 2,840.6 | 5,824.4 | 12.3 / 23.3 % | 0 |
| vocabulary 60,000, no targeted removal | 3,491,108 | 3,092.4 | 2,457.1 | 2,737.3 | 6,303.3 | 13.4 / 24.8 % | - |
| vocabulary 30,000, no targeted removal | 3,187,534 | 3,450.7 | 2,953.2 | 3,308.4 | 7,413.9 | 13.1 / 24.6 % | - |
| Kneser-Ney, one discount, no targeted removal | 4,223,510 | 2,970.8 | 2,229.8 | 2,519.2 | 5,847.8 | 13.4 / 24.7 % | - |
| absolute discounting, no targeted removal | 4,302,879 | 3,263.2 | 2,065.0 | 2,701.5 | 6,767.5 | 13.1 / 24.6 % | - |
| bit-packed rows (layout 2) | 3,547,270 | 2,987.5 | 2,236.4 | 2,617.9 | 5,814.5 | 12.9 / 24.1 % | - |
| 16-bit linear codes | 5,140,380 | 2,974.3 | 2,237.3 | 2,613.2 | 5,811.7 | 12.8 / 24.2 % | - |
| codebook of 128 levels | 4,217,164 | 2,959.9 | 2,226.2 | 2,612.1 | 5,803.2 | 12.7 / 24.1 % | - |
| codebook of 64 levels | 4,217,163 | 3,017.2 | 2,235.5 | 2,608.4 | 5,779.9 | 12.7 / 24.1 % | - |
| codebook of 32 levels | 4,217,163 | 3,005.3 | 2,214.2 | 2,618.0 | 5,862.2 | 12.7 / 24.0 % | - |
| codebook of 16 levels | 4,217,163 | 2,978.3 | 2,291.3 | 2,605.8 | 5,718.6 | 12.5 / 23.5 % | - |

What the table says:

- Safeguards. The name filter costs 2.8 % on encyclopedic text and at most 1.5 % elsewhere. The
  targeted removal costs a further 3.7 % on encyclopedic text and under 1 % on conversational,
  spoken and FLEURS dev text: what it removes is wording that single Wikipedia pages repeat.
- Pruning changes which word comes first, so a pruned file must be tested again: with the
  removal list of the unpruned model, the files pruned at 1e-7, 3e-7 and 1e-6 fail (7, 11 and
  15 single-document spans; longest run 36 and 39 words for the first two). A pruned model
  needs its own guard rounds: pruned at 1e-6 it passes after 4 rounds and 96 removed n-grams
  (1,045 s, peak 447 MB; longest run 16 words, 255 spans). Pruning to 3e-7 saves 16 % of the file for 0.7 to 2.4 % in perplexity; 1e-6 saves
  41 % for 7 to 10 %, and is the smallest open-sa trigram file here that passes the test.
- Orders. Order 2 is 58 % of the size of order 3 and 0.7 to 8.3 % worse; it passes the
  reconstruction test without any removal (longest run 10 words, 3 spans). Order 4 without
  targeted removal is 5,077,931 bytes (20 % more than order 3) and its development perplexity
  is 1.2 % lower (682.7 against 691.0), but 696 single-document spans come out of it, with
  runs of up to 41 words. It passes only after 7 rounds and 737 removed n-grams (2,563 s, peak
  564 MB), and the file that passes is 15 % larger than the order 3 file and worse on every
  development set (8.5 % on encyclopedic text). Order 4 is not worth shipping on this data.
- Vocabulary. Cutting the vocabulary to 60,000 words saves 0.7 MB and raises the unknown words
  from 7.3 to 14.0 % to 9.3 to 16.9 %; 30,000 words gives 13.1 to 22.2 %.
- Smoothing. Modified Kneser-Ney and Kneser-Ney with one discount are within 1 % of each
  other; the modified scheme is the better one on five of the seven sets. Absolute discounting
  is 7 to 17 % worse on six sets and 7 % better on the spoken set.
- Storage. The bit-packed layout is 16 % smaller on disk with identical probabilities, but
  compresses worse (2,963,229 bytes after gzip against 2,108,707), so inside a compressed APK
  the byte columns are the smaller choice, and outside one the bit-packed rows.
  On the JVM, in one session on a machine that other jobs were loading, the bit-packed file
  gave 0.90 million probabilities and 12,108 predictions a second against 1.18 million and
  19,819 for the byte columns: a quarter to two fifths slower.
- Quantisation. With the mass-keeping codebook, 8 bits cost nothing measurable against 16-bit
  codes (2,617.9 against 2,613.2 on encyclopedic text) and save 0.92 MB. Even 16 levels stay
  within 2.5 % in perplexity and lose 0.6 points of top 5. The files do not get smaller with
  fewer levels, because both layouts store a code in 8 bits; 4-bit codes in the bit-packed
  layout would save 4 bits for every stored probability and backoff weight, roughly 0.45 MB
  here. That is a calculation, not a file that was built. Sums of the probabilities over the whole vocabulary for five histories:
  1.0000 to 1.0265 with the delivered open-sa file, 0.9952 to 1.0007 with the base file. Of
  the 512 most probable words, 14 distinct values remain in the open-sa file (395 with 16-bit
  codes), so the order of predictions among frequent words after an unseen history is coarse.

The first 8-bit codebook (every n-gram counted once, mean of the logarithms), same limits:

| Codebook | conversational `ppl` | spoken `ppl` | encyclopedic `ppl` | Sum, empty history | Values among the 512 most probable words |
|---|---:|---:|---:|---:|---:|
| first codebook | 975.1 | 783.3 | 588.1 | 0.9706 | 5 |
| 16-bit linear | 951.2 | 728.6 | 575.3 | 1.0000 | 395 |
| delivered: square-root weights, mean probability | 955.5 | 728.3 | 576.3 | 1.0000 | 14 |

A codebook weighted by the probability itself was tried and dropped: its perplexities were
lower still (948.3, 698.3, 568.4), but the probabilities after the sentence start summed to
1.52, so the gain was not real.

### 8.4 One pooled model against the run-time mixture

The same text, base and open-sa together: one model that counted both (an experiment, not
allowed to ship, no targeted removal) against the two delivered files mixed at run time.

| Development set | pooled OOV | pooled `ppl open` | mixture OOV | mixture `ppl open` |
|---|---:|---:|---:|---:|
| conversational | 5.2 % | 1,686.5 | 5.5 % | 1,207.8 |
| spoken | 7.2 % | 2,206.3 | 7.2 % | 2,202.9 |
| encyclopedic | 7.7 % | 2,516.1 | 7.7 % | 2,748.0 |
| literary | 13.9 % | 23,558.1 | 14.0 % | 23,783.4 |
| news | 9.9 % | 9,562.0 | 10.2 % | 8,388.1 |
| news and web | 8.5 % | 6,736.9 | 8.6 % | 6,770.3 |
| FLEURS dev references | 7.7 % | 5,629.4 | 7.9 % | 5,541.0 |

Keeping the licence groups apart costs nothing overall. The mixture is better where the small
base pack matters (conversational 28 %, news 12 %), because a fitted weight of 0.22 gives its
86 thousand tokens more say than pooling them into 6.2 million does. The pooled model is 8 %
better on encyclopedic text: 3.7 points of that are the targeted removal it does not have, the
rest is the weight the mixture gives to the base file. The mixture needs two files (4,357,531 bytes against 4,279,119) and about 0.1 s to build.

### 8.5 The experimental configuration with internal text

Not a model that may ship and not committed: a trigram model of one of the four parts of
IndicCorp v2 (15.0 million training tokens, limits of occurrences 1 / 3 / 3, no document
limits, no name filter, no reconstruction test), 120,005 words, 9,386,843 bytes, built in
196 s (peak 379 MB), mixed with the two delivered files. Weights fitted on the same
development events: base 0.156, open-sa 0.574, internal 0.270.

| Development set | base + open-sa OOV | `ppl open` | with internal OOV | `ppl open` |
|---|---:|---:|---:|---:|
| conversational | 5.5 % | 1,207.8 | 3.1 % | 889.7 |
| spoken | 7.2 % | 2,202.9 | 5.9 % | 2,002.0 |
| encyclopedic | 7.7 % | 2,748.0 | 6.6 % | 2,360.1 |
| literary | 14.0 % | 23,783.4 | 12.8 % | 22,305.2 |
| news | 10.2 % | 8,388.1 | 7.9 % | 5,969.1 |
| news and web (IndicCorp's own slice) | 8.6 % | 6,770.3 | 4.1 % | 1,816.8 |
| FLEURS dev references | 7.9 % | 5,541.0 | 6.4 % | 4,412.2 |

Three files, 13,744,374 bytes; on the JVM, mapped: 318 ms to load (1.0 s for the first load in
a fresh JVM), 4.1 MB of heap, resident memory 38.7 to 69.3 MB, 0.30 million probabilities and
3,233 predictions a second on a loaded machine. Web text helps every register, FLEURS dev references by 20 %
and conversational text by 26 %. Whether statistics of web-crawled text may ship is the
owner's decision; until then this stays an experiment.

News bias of that text, measured on counts (15.1 million news and web tokens against 5.8
million tokens of the other registers): 18.5 % of the news tokens are words at least 4 times
more frequent in news than elsewhere and 3.7 % are words at least 16 times more frequent; of
the 20,000 most frequent news words, 6.8 % are 16 times more frequent in news and 2.4 % never
occur in the other registers. Whether those words are dated events or political terms was not
classified: the text carries no dates.

### 8.6 The four configurations

| Configuration | Files, bytes | May ship today | Unknown words, conversational / spoken / FLEURS dev | Top 1, conversational / spoken / FLEURS dev |
|---|---|---|---|---|
| 1. What ships today: `NepaliWordPredictor` with the shipped lexicon and its bigram table | in the app | ships | not a word model | 3.1 / 1.2 / 2.0 % |
| 2. base pack only | 1 file, 140,350 | yes | 18.5 / 40.7 / 33.1 % | 10.0 / 2.5 / 4.9 % |
| 3. base + open-sa, mixed at run time | 2 files, 4,357,531 | yes, open-sa as its own CC BY-SA pack | 5.5 / 7.2 / 7.9 % | 7.5 / 7.0 / 8.2 % |
| 4. experimental, with internal web text | 3 files, 13,744,374 | no | 3.1 / 5.9 / 6.4 % | 8.2 / 7.0 / 8.8 % |

Tests that were run for this state (Raspberry Pi 5): `python3 -B -m unittest tools/lm/test_lm.py`
78 tests pass; the model package on the JVM (kotlinc 2.3.20, JDK 17, JUnit console) 53 tests
pass; the whole core module 365 tests pass.

## 9. What is not done

- Nothing has run on a physical Android device yet: no load time, memory or speed on a phone.
  The pruned `open-sa` pack is bundled in `app/src/main/assets/ime/lm/ne_NP/open-sa/` and tested
  on the JVM (unit tests for `LanguageModelPacks`, `AklmFiles`, `AksharLanguageModels`, compliance
  and packaging guards), and `AssetLanguageModelPackFiles` is type-checked against the Android
  stubs, but on-device Android verification remains open. Raspberry Pi numbers do not replace
  Android phone measurements.
- Voice recognition with the bundled `ne-open-sa-3g-p1e-6g.aklm` file is measured in section 10.7
  and `benchmarks/reports/shrota-decoder-lm.md` (FLEURS dev, Raspberry Pi 5 desktop JVM): live +
  text stage WER drops from 32.67% to 30.71% (-1.96 pp; both halves improve). Perplexity and word
  coverage do not stand in for it.
- The base pack is 86 thousand tokens. A base-only model leaves 18 to 51 % of the words of the
  development sets unknown. More production-class text is the only remedy.
- Conversational Nepali is thin in every pack: 299 development sentences, and the training
  text of that register is Tatoeba and the Common Voice sentence collection.
- Only the `open-sa` pack is bundled today (CC BY-SA 4.0, separate from the lexicon and code); the
  small `base` pack is not bundled because its 4,761-word vocabulary is below
  `ShrotaDecoderConfig.MIN_LANGUAGE_MODEL_WORDS`.
- Autocorrect, Devanagari word completion and glide typing do not ask the model (section 10.5).
- A morphology-aware variant (scoring an unknown inflected form through its stem).
- Loading without the checksum pass, and a mapped file on Android, are written and tested on
  the JVM but not measured on a phone.
- Word ids shared with the lexicon (section 6).

## 10. Typing: next words and Romanized candidates

Since 2026-12-25 the two typing providers ask the same model object as the voice decoder, through
`NepaliTypingLanguageModel` (`core/nepali-linguistics`, common code). The model is an addition
behind the shipped tables and never a replacement: `NepaliWordPredictor` has no answer at 67 to
83 % of the positions of running text, but where it answers it is far better than the model
(section 8), so its answers are never moved.

Everything in this section was measured on a Raspberry Pi 5 with a desktop JVM 17, on the
development material only: the `seed` and `v2_realworld` typing sets and the development slices
of the model (`spoken.txt`, `conversational.txt`, `fleurs-dev.txt`). The held-out typing set was
not read. Nothing was measured on Android. The three model configurations studied earlier were the
base file alone (140,350 bytes), base with the open-sa 3-gram file (4,357,531 bytes together) and
base with the pruned open-sa file (2,623,480 bytes together). On 2026-12-25 the owner approved
bundling the pruned 2.5 MB `open-sa` file (`ne-open-sa-3g-p1e-6g.aklm`, 2,483,130 bytes) as a
separately licensed CC BY-SA 4.0 pack for both typing and voice; section 10.7 records the final
privacy, voice and typing verification on the shipped file.

### 10.1 No pack, no change

Every engine method takes the model as an optional last argument with the default `null`
(`NepaliWordPredictor.predictNextWords` and `predictCompletions`,
`RomanizedNepaliTransliterator.transliterate`). With `null` the code path is the one that
existed before. Checked: the benchmark CLI built from the integration commit without this work
and the one built with it, both without a pack, write the same candidates and auto-commits for
all 215 `seed` records and all 490 `v2_realworld` records.

The app passes `null` when no pack is installed, while a pack is still loading, and in every
field where no suggestion may be shown (section 6.1). The model is read-only: typing teaches it
nothing, in any field.

### 10.2 Next words

`NepaliWordPredictor.predictNextWords` first builds its own list as before: learned
continuations of the user, the shipped pair and triple tables, the followers of a number. Only
when that list is shorter than the number of slots asked for does
`NepaliTypingLanguageModel.fillNextWords` add words, after the shipped ones:

1. The state is the one or two words before the cursor (`stateAfter`).
2. The model's most probable next words are read in order (`predict`, the first 48).
3. A word is taken only when it is a Devanagari word and not a class token, is not already in
   the list, is not on the user's block list, and passes the eligibility policy for
   `LexiconFeature.NEXT_WORD_PREDICTION` exactly as a shipped continuation does
   (`NepaliMorphology.recognise(...).eligibility(...)`): no offensive word unless the user
   allowed them, tier rules, the user's own words respected.
4. The confidence of a filled word is never above that of the word before it.

Two choices were measured both ways (3 slots; "first" and "within 3" count the positions where
the word that was really written next is first or among the three; base with the open-sa 3-gram
file unless another model is named):

| Text (positions) | Shipped tables only | Lexicon words, seen context | Lexicon words, any context | Any model word, seen context |
|---|---:|---:|---:|---:|
| `seed` sentences (94), first / within 3 | 9 / 14 | 11 / 20 | 11 / 20 | 11 / 20 |
| `v2_realworld` sentences (190) | 16 / 23 | 25 / 42 | 25 / 42 | 25 / 42 |
| `spoken.txt` (3,858) | 68 / 92 | 314 / 534 | 314 / 534 | 318 / 538 |
| `conversational.txt` (1,334) | 51 / 84 | 99 / 190 | 99 / 190 | 96 / 190 |
| words offered that the lexicon does not know, `spoken.txt` / `conversational.txt` | 0 / 0 | 0 / 0 | 0 / 0 | 105 / 87 |

- **Words the model knows and the lexicon does not** (the model's vocabulary is only 45 %
  lexicon keys): not offered (`ModelNextWordRule.LEXICON_WORDS`). Offering them
  (`ANY_MODEL_WORD`) gains 4 first places in 3,858 on one text and loses 3 in 1,334 on the
  other, and puts 105 and 87 words on the strip that have no tier and no offensive flag, so
  nothing but the user's block list could keep one away. The rule stays in the code for
  measurement only.
- **A previous word the model has no continuation for:** nothing is filled
  (`nextWordNeedsSeenContext`). Without a seen context the model can only name the most frequent
  words of the language, whatever was written. With the open-sa file this case is rare and the
  two columns are equal; with the base file alone "any context" finds a little more (`seed` 11 /
  19 against 10 / 18, `spoken.txt` 130 / 230 against 121 / 207) by showing the same few words
  after every unknown word, which was judged not worth a strip that always shows something.

The same counts for the other two configurations with the rule that ships (lexicon words, seen
context): base alone `seed` 10 / 18, `v2_realworld` 21 / 33, `spoken.txt` 121 / 207,
`conversational.txt` 89 / 163; base with the pruned file 12 / 21, 25 / 43, 298 / 514, 96 / 181.

#### 10.2.1 Pairs written by hand against pairs counted in text

The shipped list has two sources on one scale: 265 pairs written by hand (`LexiconBigrams`,
weights 1 to 100) and the 489 pairs of the phrase table counted in text, which
`NepaliWordPredictor.scaledPhraseWeight` puts on 15 to 80. One development record
(`cp2-045`) has a hand-written pair in front of the word that was wanted. Whether that is a fault of the scale was measured over every next-word position of the
development text (`typing-context --mode pairs`, 3 slots, no model, no user data; Raspberry Pi
5, desktop JVM 17):

| Text (positions) | Answered | Hand only / counted only / both | Both and they disagree: hand first right / counted first right |
|---|---:|---:|---:|
| `seed` sentences (94) | 65 | 28 / 14 / 23 | 21: 2 / 0 |
| `v2_realworld` sentences (190) | 98 | 37 / 25 / 36 | 36: 3 / 2 |
| `v2_realworld` contextual (45) | 42 | 31 / 0 / 11 | 9: 8 / 1 |
| `spoken.txt` (8,165) | 1,996 | 262 / 1,395 / 339 | 337: 7 / 6 |
| `conversational.txt` (1,334) | 530 | 128 / 225 / 177 | 174: 9 / 9 |

First word right under other ways of putting the two on one scale (`seed` / `v2_realworld`
sentences / contextual / `spoken.txt` / `conversational.txt`):

| Order | First word right |
|---|---|
| as shipped | 9 / 16 / 41 / 126 / 47 |
| every counted pair before every hand pair | 6 / 17 / 34 / 123 / 50 |
| every hand pair before every counted pair | 8 / 18 / 41 / 124 / 50 |
| hand weights times 0.75 | 8 / 15 / 41 / 125 / 46 |
| hand weights times 0.5 | 8 / 15 / 41 / 126 / 46 |
| hand weights times 0.35 | 8 / 15 / 41 / 126 / 47 |
| hand weights times 0.25 | 6 / 17 / 40 / 127 / 49 |

Where both sources answer and disagree, neither is right more often than the other (29 against
18 over all five sets; 21 against 17 without the 45 contextual records, where hand pairs decide
almost every position), and in more than nine of ten such positions neither first word is the
word that was written. No order is better than the shipped one on every set: each gains a
few positions on one text and loses as many on another. The mechanism is unchanged and the one
record stays as it is. What the table does show is reach: in running text the counted pairs
answer five times as many positions as the hand pairs (1,395 against 262 alone in
`spoken.txt`), so more counted pairs, not a new scale, is where next-word accuracy without a
pack would come from.

### 10.3 Romanized candidates in context

One rule for every word, in `NepaliTypingLanguageModel.addContextEvidence`, applied to the
scores of `RomanizedNepaliTransliterator.transliterate` after the lexicon, pair-table, personal
and offensive terms and before the list is cut:

```
evidence(word) = max(0, ln P(word | previous words) - ln P(word | no history))
score(word)   += weight * min(evidence(word), cap)
```

- The frequency of the word cancels out of the difference, which matters because the
  candidate's own score already holds it. What is left is only what the previous words say.
- Only what the model has seen counts. A word the model does not know, and a word it has not
  seen after these words, get nothing, and no score is lowered: a model of a few megabytes has
  not seen most correct pairs, so absence is no evidence against a reading.
- The influence is bounded: a candidate that leads another by more than `weight * cap` cannot be
  overtaken. For comparison, an exact lexicon match is worth about 4 and an explicit personal
  word 1.0 to 1.15 on the same scale.
- Without a previous word, with a previous word the model has no continuation for, and with a
  weight of zero nothing is asked and nothing changes. Isolated-word ranking is untouched.

**The weight that ships is 0: the rule is implemented, tested and switched off**
(`TypingLanguageModelConfig.DEFAULT_ROMAN_CONTEXT_WEIGHT`), with a cap of 4.

How it was chosen. The typing sets hold too few ambiguous keys to fit a weight, so a round trip
was added to the tool: every word of a development text is written in Roman letters by the
engine's own romanizer with the vowel lengths folded, and typed back with the two words before
it as context. Those spellings are machine-made. They are a tuning aid, not human typing, and
no accuracy is claimed from them. The weight was tuned on the `seed` sentences and the first
5,878 words of `spoken.txt` with base and the open-sa 3-gram file, by a rule fixed before the
run: among the points with `weight * cap` below 1.0 that lose no tuning sentence, take the one
with the most words gained minus lost, and only if it gains at least twice what it loses;
otherwise 0.

| Weight | Cap 2: gained / lost | Cap 4: gained / lost |
|---:|---:|---:|
| 0.05 | 6 / 7 | 9 / 7 |
| 0.1 | 10 / 7 | 15 / 8 |
| 0.15 | 10 / 11 | 20 / 12 |
| 0.2 | 15 / 13 | 25 / 14 |
| 0.3 | 20 / 15 | 26 / 17 |
| 0.4 | 24 / 17 | 27 / 22 |

(Words of 5,878 whose first candidate becomes right or stops being right; 4,992 are right
without the model. The `seed` sentences stay at 29 of 30 at every point.) No point gains twice
what it loses, so the rule gave 0.

On records that were not used for tuning, at the best candidate point (weight 0.1, cap 4):

| Not tuned on | Base alone | Base + open-sa 3-gram | Base + pruned |
|---|---:|---:|---:|
| `seed` sentences (30) | 29, no change | 29, no change | 29, no change |
| `v2_realworld` sentences (65) | 64, no change | 64, no change | 64, no change |
| `conversational.txt` round trip (1,639 words), gained / lost | 1 / 1 | 3 / 0 | 2 / 0 |
| `fleurs-dev.txt` round trip (2,497 words), gained / lost | 2 / 7 | 10 / 3 | 7 / 3 |

So a small weight helps a little with the larger files and hurts with the base file alone. The
gain is below one word in two hundred, measured on machine-made spellings, and that is not
enough to change what a user sees by default.

The known probe is not fixed by this rule. For the key `jana` after `पोखरा` the order stays
जना, then जान: the base model has no continuation for `पोखरा` at all, and the mixture has seen
`पोखरा` but never the pair `पोखरा जान`, so no reading has evidence. The model's word frequency
alone would favour जान (ln P -8.38 against -9.25), but that is frequency, which the candidate
score already owns, not context. An earlier form of the rule (a signed difference, with unknown
words scored by the share of unknown words after the history) was measured and dropped: at
weight 0.05 and cap 4 it gained 15 and lost 27 of the same 5,878 words, lost a `seed` sentence
from weight 0.2, and lifted spellings that are not words above listed words.

### 10.4 The typing benchmark per configuration

`AksharBenchmarkCli`, shipped settings (fill on, context weight 0), per cent:

| Set | Measure | No pack | Base | Base + open-sa 3-gram | Base + pruned |
|---|---|---:|---:|---:|---:|
| `seed` | Romanized words, top 1 / top 3 | 99.17 / 100.00 | same | same | same |
| `seed` | Romanized sentences, top 1 | 96.67 | same | same | same |
| `seed` | spelling, corrected / false corrections | 95.00 / 0 | same | same | same |
| `seed` | next word in sentences, top 1 / top 3 | 9.57 / 14.89 | 10.64 / 19.15 | 11.70 / 21.28 | 12.77 / 22.34 |
| `v2_realworld` | Romanized words, top 1 / top 3 | 99.63 / 99.63 | same | same | same |
| `v2_realworld` | Romanized sentences, top 1 | 98.46 | same | same | same |
| `v2_realworld` | spelling, corrected / false corrections | 100.00 / 0 | same | same | same |
| `v2_realworld` | next word in sentences, top 1 / top 3 | 8.42 / 12.11 | 11.05 / 17.37 | 13.16 / 22.11 | 13.16 / 22.63 |
| `v2_realworld` | contextual set (45), top 1 / top 3 / top 5 | 88.89 / 88.89 / 88.89 | 88.89 / 88.89 / 88.89 | 88.89 / 91.11 / 91.11 | 88.89 / 91.11 / 91.11 |

Records that change against no pack:

- Romanized word, Romanized sentence and spelling records: none, in any configuration.
- Next word in sentences (94 and 190 positions): no position is lost and no shipped answer
  moves. Lists that get longer: base 41 and 98, open-sa 3-gram 49 and 125, pruned 49 and 124.
  Positions that become right at first place: base 1 and 5, open-sa 3-gram 2 and 9, pruned 3 and
  9; within three: base 4 and 10, open-sa 3-gram 6 and 19, pruned 7 and 20.
- Contextual set: base lengthens 31 lists; in 28 the shipped words stay in front and the rank of
  the expected word is the same, and 3 records that had no answer (`cp2-012`, `cp2-036`,
  `cp2-041`) now show words, none of them the expected one. The open-sa files lengthen 35 lists;
  `cp2-041` goes from no answer to the expected word in third place, and `cp2-012`, `cp2-025`
  and `cp2-036` go from no answer to words that are not the expected one. An empty strip that
  becomes a strip of plausible but unexpected words is the visible price of the fill.

### 10.5 What does not ask the model

- **Autocorrect.** The app does not hand the model to the spelling corrector. The corrector
  accepts one since section 12, and then the model can only withhold a replacement; which word
  is recognised and which words are offered still rests on the eligibility policy and the tiers.
- **Devanagari word completion.** `predictCompletions` hands the model on only when the prefix
  is empty, which is next-word prediction. The completions of a typed prefix do not ask it; a
  context term there was not built or measured.
- **Glide typing.** The gesture capture and its candidate list are unchanged, and the glide path
  does not pass the model. Reranking the glide list with the model was not run: the glide
  development records give no previous word, and the rule of 10.3 changes nothing without one,
  so those results cannot move by construction. It stays off. The same holds for the rule of
  section 11. The glide regression lists in the app's tests are single words drawn as ideal
  paths over the key centres; no record has a sentence before it. A contextual glide
  development set would need, per record: the words written before the gesture, the gesture
  as sampled points (recorded from people, or ideal paths with a stated noise model for
  position, corner cutting and overshoot), the keyboard geometry it was drawn on, and the word
  that was meant. It has to include gestures whose best geometric reading is wrong or tied,
  because with ideal paths the first hypothesis is the typed key itself and a rerank would
  only repeat the Romanized measurement of 10.3. None of that exists in the repository, so
  nothing was measured and the gesture capture was not touched.

### 10.6 Cost

Desktop JVM 17 on a Raspberry Pi 5, files mapped, 6,855 keys of the two typing sets typed key by
key and 1,320 next-word requests per side, measured in alternating passes after three warm-up
passes each. Milliseconds, median / 95th percentile. These are not phone numbers.

| | Base | Base + open-sa 3-gram | Base + pruned |
|---|---:|---:|---:|
| Key, without model | 0.214 / 0.762 | 0.189 / 0.825 | 0.231 / 0.949 |
| Key, with model (weight 0) | 0.204 / 0.719 | 0.188 / 0.729 | 0.231 / 0.827 |
| Next-word request, without model | 0.070 / 0.150 | 0.047 / 0.165 | 0.070 / 0.210 |
| Next-word request, with model | 0.128 / 0.287 | 0.837 / 1.423 | 0.944 / 1.532 |
| Load (map and check) | 48.1 | 474.4 | 420.6 |
| First key after the load | 1.36 | 2.14 | 2.72 |
| First next-word request after the load | 0.19 | 16.39 | 15.37 |
| Heap added after the load, MB | about 0 | 0.26 | 0.21 |
| Heap added after use, MB | about 0 | 1.55 | 1.55 |

- A key costs the same with and without the model while the context weight is 0, as expected:
  the rule is not entered. The differences in the table are run-to-run noise.
- A next-word request costs about 0.8 to 0.9 ms more with the larger files, because the model's
  48 best continuations are read and each is judged by the eligibility policy.
- The first request after the load is slower (pages of the mapped file are read for the first
  time). The load itself runs on a background thread in the app, and keys typed meanwhile are
  answered without the model, so no key waits for it. The load times were taken after asking the
  system to drop the file from its page cache; whether it did was not verified.
- The mapped file is not heap. Its pages are page cache, which the system can drop and reload.

With the context rule switched on (weight 0.1, cap 4, base with the open-sa 3-gram file, a
separate run of the same measurement): a key takes 0.225 / 0.781 ms with the model against
0.203 / 1.022 ms without, so about 0.02 ms more at the median and no visible difference at the
95th percentile, where the noise between passes is larger than the rule.

### 10.7 Tool and tests

`AksharBenchmarkCli` takes `--lm a.aklm[,b.aklm]` and the options `--lm-next-rule off|any`,
`--lm-next-context any`, `--lm-roman-weight`, `--lm-roman-cap`; `--next-word-out` writes every
next-word position with its predictions. The subcommand `lm-typing` (`LanguageModelTypingCli`)
has the modes `grid` (sentences and round trip over weights and caps), `next` (the rule
comparison of 10.2), `timing` (10.6) and `probe` (one key after given words, with the evidence
of every candidate). It refuses a path that contains the held-out set.

Tests: `NepaliTypingLanguageModelTest` (common; a small hand-written model: no model means the
same list, shipped words first, policy and block list, offensive words only when allowed, the
two rules, an unseen context, a full list returned as it is, evidence inside its bound, the
cap, no context and unseen context leave scores alone and do not ask the model, the shipped
configuration), `Sha256Test` (common), `LanguageModelSharingTest` (JVM: the digest against the
platform, pack loading, eight threads on one holder open the file once, a failed load is
remembered until `release`), `BundledLanguageModelPackTest` (JVM: verifies the shipped `open-sa`
pack in `app/src/main/assets/ime/lm/ne_NP/open-sa/`), `AksharLanguageModelsTest` (app: which fields
may use the model).

### 10.7 Bundled `open-sa` pack verification (2026-12-30)

All measurements below ran on a Raspberry Pi 5 (Linux aarch64, desktop JVM 17, not Android) against
the exact file bundled at `app/src/main/assets/ime/lm/ne_NP/open-sa/ne-open-sa-3g-p1e-6g.aklm`
(2,483,130 bytes, SHA-256 `13f33196f8f3d0732fa5ff51f880744ae30772b5306860c7715b8d08938c6d15`,
order 3, 94,301 vocabulary words, n-grams `[94301, 149672, 44259]`, CC BY-SA 4.0).

**Privacy audit:**
- Sources in `PACK.json` and binary `META`: `openslr54-transcripts`, `wikimedia-newiki`,
  `wikimedia-newikibooks` (all CC BY-SA 4.0, class `pack`; zero internal or quarantined sources).
- Vocabulary inspection (94,296 non-special words + 5 specials): 0 words with ASCII or Devanagari
  digits, 0 words with non-Devanagari/Latin characters, 0 words with e-mail or URL characters
  (`@:/._`, `http`, `www`), max word length 26 characters; 0 e-mails or phone numbers in `META`.
- Stored n-grams checked directly against all 95,676 training documents of the three slices:
  0 unigrams, 0 bigrams and 0 trigrams with occurrence count <= 1 (minimum count 3 at every order);
  0 non-`<unk>` trigrams in fewer than 3 documents (all 305 trigrams with `< 3` documents include
  `<unk>`, and the 34 non-`<unk>` bigrams with 1 document have count >= 3 and are forced prefixes
  of `<unk>`-ending trigrams from public Wikipedia pages).
- Person-name and honorific filter (`wikidata:person`, 2,113 names; 6 honorifics): 0 adjacent
  person-name pair bigrams/trigrams and 0 honorific-followed bigrams/trigrams.
- `tools/lm/reconstruct.py` on `ne-open-sa-3g-p1e-6g.aklm`: `passed: true`, 507,170 sentences,
  6,203,122 tokens, `spans_recovered_from_one_document: 0`,
  `spans_of_chosen_words_only_from_one_document: 0` (4 targeted removal rounds, 96 n-grams removed).

**Voice benchmark (FLEURS dev only, 305 clips, 3,264.7 s audio, 5,216 reference words; FLEURS test
was not touched):**

| Pipeline stage | Split | Without LM WER % | With `open-sa` WER % | Delta (pp) | Right -> wrong | Wrong -> right | Net words |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Live decoder (`live`) | All (305) | 32.84 | 30.89 | -1.95 | 50 | 101 | +51 |
| Live decoder (`live`) | Half A (155) | 31.72 | 29.85 | -1.86 | 22 | 54 | +32 |
| Live decoder (`live`) | Half B (150) | 34.03 | 31.98 | -2.05 | 28 | 47 | +19 |
| Live + text stage (`grammar`/`punct`) | All (305) | 32.67 | 30.71 | -1.96 | 47 | 95 | +48 |
| Live + text stage (`grammar`/`punct`) | Half A (155) | 31.46 | 29.48 | -1.98 | 18 | 50 | +32 |
| Live + text stage (`grammar`/`punct`) | Half B (150) | 33.95 | 32.02 | -1.93 | 29 | 45 | +16 |

On `voice_score.py` normalised scoring (5,203 reference words), live + text stage WER drops from
31.42% to 29.37% (-2.05 pp). On cached FLEURS dev (`ShrotaDecoderLab time`, single thread, 3 timed
passes, 318 segments), decode time moves from 0.304 to 0.482 ms/s of audio (segment p50 2.64 to
4.29 ms, p95 6.59 to 10.26 ms); file map load takes 38 to 62 ms with ~0 MB added managed heap, and
`ShrotaVocabularyBound` takes 217 ms to build and 4.4 MB of heap while the voice engine is loaded.

**Typing benchmark (`seed`, `v2_realworld`, `lm-typing`, `GoldenVectors`; `v3_heldout` untouched):**
- `seed` (215 items): 0 / 215 prediction differences across Romanized words (Top-1 99.17%),
  Romanized sentences (Top-1 100.00%, WER 0.00%), spelling correction (Top-1 90.00%, FAR 0.00%),
  and Unicode composition (100.00%). Next-word prediction (94 pairs) improves from 9.57% to 11.70%
  Top-1 (+2.13 pp) and 14.89% to 20.21% Top-3 (+5.32 pp).
- `v2_realworld` (490 items): Romanized words (Top-1 99.63%), Romanized sentences (Top-1 98.46%,
  WER 0.34%), and spelling correction (Top-1 100.00%, FAR 0.00%) are 100% identical. Contextual
  prediction (45 items) improves Top-3 and Top-5 from 95.56% to 97.78% (+2.22 pp; Top-1 unchanged at
  93.33%); aligned sentence next-word prediction (190 pairs) improves from 8.95% to 12.63% Top-1
  (+3.68 pp) and 12.63% to 21.58% Top-3 (+8.95 pp).
- Running dev text (`openslr54-transcripts` + `wikimedia-newiki` dev slices, 6,876 probes, shipped
  rule `lexicon_words`, seen context only, 3 slots): Top-1 rises from 1.40% (96) to 8.00% (550) and
  Top-3 from 2.50% (172) to 15.07% (1,036), with 0 filled words outside the lexicon.
- Typing timing (`lm-typing --mode timing`, 3 passes): key p50 0.279 to 0.242 ms (p95 1.012 to
  0.815 ms); next-word prediction p50 0.067 to 0.151 ms (p95 0.159 to 0.304 ms); model load 114 ms,
  ~0 MB heap added. No typing metric regressed, so the pack stays shared for both typing and voice.

## 11. Romanized keys with two readings: the kind of the previous word

The rule of 10.3 needs a model that has seen the two words together, and the open models have
not seen most pairs. This section is a second, smaller source of context that needs no model at
run time: the **kind** of the previous word, which the engine can already compute. The table
of preferences is implemented, tested and **switched off** (`RomanContextConfig.DEFAULT_WEIGHT`
is 0, no table is bundled, the app does not load one). The measurements below say why. One
table-free term of the rule is **on**: after a number or a quantifier, a candidate that the
number engine lists as a follower gains a small constant. It is the keyboard's half of a rule
whose other half is in the dictionary build (11.6).

### 11.1 Kinds

`PreviousWordKinds.of(previous, lexicon)` (`core/nepali-linguistics`, common code) answers with
one of four kinds, from parts the engine already has:

| Kind | What it is | Who decides |
|---|---|---|
| `NUMBER` | digits, a number word, a quantifier | `NepaliDigits`, `NepaliNumberEngine.valueOf`, the numeral roots of `NominalMorphology` |
| `MARKED` | a noun or pronoun with a case marker, a postposition or the plural, or a marker written alone | `NepaliMorphology.recognise`: a `CASE`, `POSTPOSITION` or `PLURAL` morph, or a marker root |
| `VERB` | a verb form | `NepaliMorphology.recognise`: the analysis has verb features |
| `OTHER` | everything else, including a word the engine does not know | |

A copula that looks like a number word (`छ`) is not a number. A token such as `१०मा` is judged
by its Devanagari tail. The start of a sentence is counted when the table is built, so the
shares are right, but it is never stored and never applied: without a previous word nothing
changes, which keeps isolated-word ranking exactly as it is.

Known gap, found in the measurements: a numeral written together with another numeral or with
an emphatic ending (three hundred as one word, "all three") is classified `OTHER`.

### 11.2 The table

`RomanContextClassTable` is a tiny asset, not a second dictionary. It stores no word: a row is
the 32-bit FNV-1a hash of the word's lookup key and four signed bytes, one per kind, in
sixteenths of a natural-log unit (-8 to +7.94). Layout, little endian: `AKCC`, version, number
of kinds, steps per unit, a zero byte, the row count, the hashes in ascending unsigned order,
the values, a CRC-32. Size: 16 bytes and 8 bytes a row. A damaged file is refused. Two words
with the same hash are both left out when the table is written.

The value of a word `w` for a kind `k` is how much more or less often than average the word
follows that kind:

```
preference(w, k) = ln((n(w, k) + a * p(k)) / (n(w) + a)) - ln p(k)
```

with `n` the counts, `p(k)` the share of the kind among all counted words and `a` a
pseudo-count (10) that keeps a word seen a few times near zero. A word gets a row when it was
seen at least 20 times, the engine recognises it, some other counted word shares its loose
Roman key (the table is for keys with more than one reading) and its largest preference is at
least 0.5 in either direction.

The generator is a build tool: `ContextClassTableBuilder` (JVM) and the subcommand
`typing-context --mode build` of the benchmark jar. It reads the text the language-model
pipeline already prepares (`corpus/<source>/train.txt`, numbers written as `<num>`), takes the
sources of the named packs from `tools/lm/sources.json`, refuses a source whose class is not
`production` or `pack`, and writes the table, a report with every row's counts and a manifest
(sources, licences, counts, SHA-256). With `--number-against-rest true` the three kinds that
are not `NUMBER` are pooled into one value ("after a number" against "after a word that is not
a number").

| Table | Text | Word tokens counted | Rows | Bytes |
|---|---|---:|---:|---:|
| base, four kinds | Common Voice sentences 5,506, Tatoeba 18,134, Global Voices 62,616 tokens (CC0, CC BY) | 84,969 | 37 | 312 |
| base, number against rest | the same | 84,969 | 28 | 240 |
| base + open-sa, four kinds | the above and Wikipedia 5,695,949, Wikibooks 304,793, OpenSLR 54 transcripts 202,380 tokens (CC BY-SA 4.0) | 6,060,666 | 2,919 | 23,368 |
| base + open-sa, number against rest | the same | 6,060,666 | 2,462 | 19,712 |
| base + open-sa, every word (no rival needed) | the same | 6,060,666 | 17,693 | 141,560 |

Of the 6,060,666 counted words 5.0 % follow a number, 19.8 % a marked word, 11.0 % a verb form,
56.1 % another word and 8.1 % start a sentence. A table made from open-sa text is CC BY-SA 4.0
material and could ship only inside that pack, never in the base app.

### 11.3 The rule

`RomanContextRule.apply`, called by `RomanizedNepaliTransliterator.transliterate` after the
model evidence of 10.3 when a rule is passed:

```
score(word) += weight * clamp(preference(word, kind of the previous word), -cap, +cap)
```

A candidate without a row is not moved. One score moves by `weight * cap` at most (0.5 in
everything measured here), below a shipped pair of words (1.2 and more) and the alias and
personal terms, so a strong lexical or personal match is not overturned. A second, table-free
term (`numberFollowerBoost`) adds a constant to the number engine's followers after a number.
`kinds` restricts the table to some kinds.

When `transliterate` is given no rule it applies `RomanContextRule.DEFAULT`: no table, and the
follower term at `RomanContextConfig.DEFAULT_NUMBER_FOLLOWER_BOOST` (0.1). That term asks two
functions and nothing else: `PreviousWordKinds.isNumber(previous)` (digits in either script, the
`<num>` token, numerals, quantifiers and number words; no lexicon lookup) and
`NepaliNumberEngine.isFollower(word)` (what the number engine offers after a number, and its
classifiers). After any other word, and for any other candidate, no score moves.

### 11.4 Measurements

Raspberry Pi 5, desktop JVM 17, development material only; nothing on Android. The round trip
is the one of 10.3: machine-made Roman spellings, a tuning aid and not human typing. The
operating point was to be picked on the first 6,000 words of `spoken.txt`, `encyclopedic.txt`
and `literary.txt` (17,574 words typed back) by a rule fixed before the run: among the points
with `weight * cap` at most 0.5 that gain at least twice what they lose, the largest gained
minus lost. It was then to be judged on records nobody tuned on: the `seed` and `v2_realworld`
sentences and the round trip of `conversational.txt` (1,639 words) and `fleurs-dev.txt` (2,497
words).

Tuning text, best point of each variant (gained / lost first candidates):

| Variant | Best point | Gained / lost | Meets the rule |
|---|---|---:|---|
| base + open-sa, four kinds, all kinds asked | weight 0.05, cap 2 | 42 / 25 | no |
| the same at weight 0.1 and above | | 53 / 59 (cap 1), 58 / 63 (cap 2) and worse | no |
| base + open-sa, every word | weight 0.05, cap 2 | 48 / 28 | no |
| base + open-sa, number against rest | weight 0.2, cap 1 | 20 / 12 | no |
| base, four kinds | weight 0.05, cap 1 | 2 / 6 | no |
| base, number against rest | any | 2 / 6 | no |
| base + open-sa, only after a number | weight 0.1, cap 1 | 5 / 2 | yes |
| base, only after a number | any | 0 / 3 | no |
| follower constant alone, 0.2 to 0.8 | | 0 / 0 | no |

By kind, the catch-all `OTHER` is where the full table loses (at weight 0.1: 24 gained, 43
lost), and it is 56 % of all positions.

The one point the rule allows, on the records nobody tuned on:

| Not tuned on | Without the rule | Only after a number, weight 0.1, cap 1 |
|---|---:|---:|
| `seed` sentences (30) | 29 | 29, no change |
| `v2_realworld` sentences (65) | 64 | 64, no change |
| `conversational.txt` (1,639 words), gained / lost | | 0 / 0 |
| `fleurs-dev.txt` (2,497 words), gained / lost | | 0 / 0 |
| full benchmark, records that differ | | 0 of 215, 0 of 490 |

It changes nothing there, so it is not shipped: the class "a classifier after a number", the
clearest one, is already decided by the lexicon, which ranks the classifier first with or
without a number.

For the record, points that did not pass on tuning text, on the same untuned records: the
base number-against-rest table (240 bytes) at weight 0.05 gains 4 and loses 0 (one `seed`
sentence, 1 word of `conversational.txt`, 2 of `fleurs-dev.txt`), against 2 gained and 6 lost
on tuning text; the base + open-sa number-against-rest table at weight 0.05 also gains 4 and
loses 0, against 8 and 7 on tuning text; the base + open-sa four-kind table at weight 0.05 gains
7 and loses 3, and at weight 0.1 gains 9 and loses 24. Read alone, the three small points with
4 gained and 0 lost look like a pass. They are not shipped because the same points lose on the
tuning text, which is four times as long and is development text too, and because counts this
small and of both signs are not a result.

Why it does not work as built, from the changed words:

- It only acts on near-ties, and it then flips them on weak evidence. The values are real
  (a common adverb is less usual after a number than the average word) but its rival on the
  same key often has no row, so one side is moved and the other is not.
- `OTHER` is too coarse to carry a preference.
- The kind is sometimes wrong for numerals written as one word (11.1), which makes a
  classifier after such a word count as a mistake.

The probe `jana`. In the counted base + open-sa text the classifier reading occurs 2,341 times
and the verb reading 722 times, which is why the lexicon ranks the classifier first. But 2,132
of the 2,341 follow a number. After a word that is not a number the verb reading leads 717 to
209 (77 %), and at the start of a sentence 16 to 10. The base text alone says the same: 36 of
44 against 0 of 30 after a number, 8 against 30 elsewhere. So the order without a number
before it should be the verb reading, and the present order comes from counting a classifier's
number contexts into its weight. Every table variant above, even the 240-byte one, puts the
verb reading first after `पोखरा` at weight 0.05 and so repairs the `seed` sentence that the
rebuilt lexicon lost against main; none of them passed on tuning text, so the sentence stays
as it is. The cleaner repair is in the dictionary build: weigh a word that mostly follows
numbers by its uses elsewhere, and let the follower term of this rule lift it after a number.
That change was made afterwards and is section 11.6.

### 11.5 Tool and tests

`typing-context` (`TypingContextCli`) has the modes `build`, `grid` (sentences and round trip
over points, gained and lost by kind, with examples), `kinds` (the distribution of kinds in a
text), `probe` (one key after a given word), `pairs` (the next-word comparison of 10.2.1),
`number-context` (counts, for one prepared corpus of the dictionary build, the uses of each word
directly after a number and marks the followers; the input of
`tools/dict-pipeline/number_context.py`) and `followers` (every follower typed by its
romanization alone and after numbers).
It refuses a path that contains the held-out set. `AksharBenchmarkCli` takes `--context-table`,
`--context-weight`, `--context-cap`, `--context-kinds` and `--context-follower-boost` for the
sentence suite.

Tests: `RomanContextRuleTest` (common: the kinds, the table round trip and its size, rounding,
damaged files, no previous word changes nothing, the shipped configuration asks no table and
lifts only followers after a number, the bound, the restriction to kinds, the number kind
without a lexicon, the transliterator lifting a follower after a number and nowhere else) and
`ContextClassTableBuilderTest` (JVM: the counts, the pooled variant, the rival rule, class
tokens, rare words, the same text gives the same file). The build's side is tested in
`tools/dict-pipeline/test_lexicon_build.py` (`NumberContextTest`).

### 11.6 Followers of numbers: weight from the uses elsewhere, and the keyboard gives it back

The repair named at the end of 11.4, as one rule with two halves and no word named in either.

**The build** (`tools/dict-pipeline/number_context.py`,
[VOCABULARY_PIPELINE.md](VOCABULARY_PIPELINE.md), section 3). A word that the number engine
lists as a follower is weighed by its uses that do not stand directly after a number or a
quantifier. "After a number" is `PreviousWordKinds.isNumber`, asked by the engine's own tool
while it counts, so build and keyboard share the definition. The stored weight never falls by
more than the keyboard gives back, and never to the weight of an unattested word. Tiers do not
change.

**The keyboard.** After a number or a quantifier a follower gets the taken weight back in every
ranking that has a previous word and reads the lexicon weight:

| Ranking | Term |
|---|---|
| Romanized candidates (`RomanizedNepaliTransliterator`, `RomanContextRule.DEFAULT`) | `+ 0.1` on the score, which weighs `frequencyNorm` by 1.2 |
| Devanagari completion (`NepaliWordPredictor.predictCompletions`) | the same share on its scale: `+ 0.1 * 2.0 / 1.2` (`RomanContextConfig.numberFollowerBoostFor`) |
| Next words (`NepaliWordPredictor.predictNextWords`) | the lexicon weight only breaks ties there: followers of the same pair weight keep the number engine's order; no other word moves |

The terms are bounded by construction: the build lowers a follower by at most the 0.1 (in
score) that the first row adds, so after a number a follower scores at least what it scored
with all its uses, and elsewhere nothing but the lower weight acts. Swipe typing and spelling
correction take no previous word into their ranking and read the lower weight as it is.

Measured on a Raspberry Pi 5, desktop JVM 17, development sets only; nothing on Android or iOS.
The shipped lexicon before the change against the rebuilt one, both under the code of this
section:

| Check | Before | After |
|---|---:|---:|
| Entries whose weight changes | | 21, all followers; stored level lower by 3 to 59 (median 25) |
| Entries whose tier or flags change | | 0 |
| `seed` sentences right (30) | 29 | 30 |
| `seed`, records that differ (215, all task types) | | 1, the sentence above, now right |
| `v2_realworld`, records that differ (490, all task types) | | 0 |
| Next-word files, `seed` and `v2_realworld` | | identical |
| Followers first for their key after `5`, `५`, `तीन`, `दुई`, `धेरै` (25 words, 35 machine-made keys) | 35 of 35 | 35 of 35 |
| The same with the follower term switched off, after `5` and `५` | 35 of 35 | 34 of 35 |
| Followers first for their key with no word before | 35 of 35 | 34 of 35 |
| Glide: the 41 words of the regression test, right | 41 | 41 |
| Glide: sampled entries of the four classes that are in both samples (530) | | 0 change outcome |

The one key that changes with no word before it is `jana`: the verb reading now leads there
and after a word that is not a number, and the classifier leads after a number in digits only
because of the follower term (0.350 against 0.323 in candidate confidence; without the term
0.333 against 0.339). After a number written as a word the pair evidence of the lexicon
already decided it. The code of this section on the lexicon as it was changes no record and
no next-word line, so the lexicon change and the terms are only useful together. The glide
samples are drawn by weight order and so differ in a few words between the two lexicons (32
only in one, 24 only in the other); the summary counts are 344 and 322 of 400 (ideal path and
word) before and 347 and 327 after for attested ordinary entries, 325 and 288 both times for
attested penalized entries, 91 and 96 both times for the unattested forms of the old cut, and
389 and 381 before and 390 and 384 after for starter words.

### 11.7 The previous word itself: a second kind of row

Four kinds are coarse: many keys are decided by the word before them and not by its kind. The
same file and the same reader therefore hold a second kind of row. It is implemented, tested
and **switched off** (`RomanContextConfig.DEFAULT_PAIR_WEIGHT` is 0, no table is bundled, the
app loads none). No word is named in code.

**Format.** Byte 7 of the header, zero until now, names the kind of rows: 0 is the table of
11.2, 1 is a table of pairs with one column. A row of a pair table is the FNV-1a hash of "lookup
form of the previous word, a space, lookup form of the word" and one signed byte in the same
sixteenths. Size: 16 bytes and 5 bytes a row. `RomanContextClassTable.load` refuses a kind it
does not know, and a pair table answers 0 to the questions of 11.2. A number before the word is
the token `<num>` (`PreviousWordKinds.contextToken`), as in the prepared text.

**Which rows.** `ContextPairTableBuilder` (JVM; `typing-context --mode pair-build`) reads the
prepared text of 11.2 under the same source rule. A key is the spelling the keyboard itself
computes, `NepaliPhonetics.looseKey(NepaliPhonetics.romanize(word))`: it is **machine-spelled**
and no evidence of how people write. A key takes part when two recognised words share it and
the second is common too (at least 100 tokens and a tenth of the first). The reading with the
most tokens is the default of its key. For a previous word and a key, the reading that leads
there gets a row only when it is not the default (a row changes a decision; other rows could
only repeat it), and only when that pair was seen at least 5 times, in at least 5 documents and,
where the source names groups of documents, in at least 3. Optional limits: a minimum share of
the lead among the key's tokens after that word, and a minimum ratio to the default. Lists
handed to the tool keep words out (as a reading, as a previous word, as a pair, or name words on
either side); the manifest records the size of each list and not its content. The value is

```
preference(previous, w) = ln((n(previous, w) + s * p(w)) / (n(previous, key) + s)) - ln p(w)
```

with `p(w)` the share of the reading among the tokens of its key and `s` a pseudo-count (5).

**The rule.** `RomanContextRule(table, config, pairTable)` adds
`pairWeight * min(preference, pairCap)` to a candidate that has a row after the previous word.
It only raises, by `pairWeight * pairCap` at most, and asks nothing when the weight is 0.
`RomanContextRule.forField(suggestionsAllowed)` gives the shipped rule without any table for a
password, PIN or e-mail field, as the model is silent there.

**Measured** on a Raspberry Pi 5, desktop JVM 17, development sets only; nothing on Android or
iOS. Table from base and open-sa text (6,060,666 word tokens, 102,788 documents): 333 keys,
422,519 tokens of those keys with a word before them.

| Limits | Rows | Bytes |
|---|---:|---:|
| 5 times, 5 documents, 3 groups | 2,076 | 10,396 |
| the same, lead share at least 0.8 | 1,576 | 7,896 |
| the same, lead share at least 0.9 | 1,331 | 6,671 |
| 3, 3, 2 | 4,990 | 24,966 |
| 10, 10, 5 | 730 | 3,666 |
| every leading reading, also where it is the default | 7,433 | 37,181 |

First a count on text the table was not built from, with no keyboard involved: of the tokens
of the 333 keys, how often the default reading is the word that was written, how often a row
makes it right ("corrected") or wrong ("broken"). It is an upper bound for the rule.

| Text (tokens of the keys) | Default right | With rows | Corrected | Broken | Share 0.8: corrected, broken |
|---|---:|---:|---:|---:|---:|
| conversational (227) | 69.60 % | 74.89 % | 13 | 1 | 12, 0 |
| spoken (942) | 64.54 % | 68.47 % | 42 | 5 | 35, 0 |
| encyclopedic (4,217) | 67.47 % | 72.63 % | 259 | 41 | 202, 5 |
| development part of an additional internal corpus (90,816) | 63.58 % | 66.56 % | 3,431 | 722 | 2,680, 182 |

Rows break where the previous word says little: after a verb form or a word of no kind the
broken are 17 to 25 % of the corrected on the largest text, after a number 13 %, after a marked
word 11 %; and nearly half of them fall on seven very frequent keys of the 211 that change. A
minimum lead share of 0.8 removes three quarters of the broken for a fifth of the corrected; 0.9
removes nine tenths for two fifths. Counting higher limits instead (10, 10, 5) loses a third of the corrected and keeps
half of the broken.

Then the keyboard, as in 11.4: the round trip over the 17,574-word tuning text (spoken,
encyclopedic, literary), the conversational slice (1,639 words) and the two sentence suites,
against the shipped rule. Gained and lost are first candidates.

| Table, pair weight (cap 2) | Tuning text | Conversational | `seed` 30, `v2_realworld` 65 sentences |
|---|---:|---:|---|
| 5, 5, 3 at 0.1 | +6 -1 | +2 -0 | unchanged |
| 5, 5, 3 at 0.5 | +7 -4 | +2 -0 | unchanged |
| 5, 5, 3 at 1.0 | +10 -5 | +2 -0 | unchanged |
| 5, 5, 3 at 2.0 | +13 -18 | +2 -1 | unchanged |
| 5, 5, 3 at 5.0 | +15 -98 | +3 -5 | one `v2_realworld` record lost |
| share 0.9 at 1.0 | +7 -1 | +2 -0 | unchanged |
| share 0.9 at 2.0 | +10 -9 | +2 -0 | unchanged |
| class table of 11.4 alone (0.05, cap 2) | +40 -22 | +0 -3 | unchanged |
| share 0.9 at 1.0 with the class table | +45 -22 | +2 -3 | unchanged |
| model rule of 10.3 alone (base + open-sa, 0.1, cap 4) | +57 -30 | +4 -0 | unchanged |
| share 0.9 at 1.0 with the model rule | +60 -31 | +4 -0 | unchanged |
| all three | +83 -49 | +4 -3 | unchanged |

The keyboard realises little of the count: the lexicon's own pair evidence and weights already
decide most of these keys, and a bounded term moves few of the rest. The rule for switching a
term on is that it gains more than it loses on every set and loses no sentence record. The
table from open text does not meet it at any point (the encyclopedic part gains nothing at the
best one), so the weight stays 0. With the other two rules its gains and losses simply add.
A table built the same way from more text can meet the rule; a table from an additional
internal corpus is not part of this repository and is not described here.

Cost with the table loaded (share 0.9, weight 1.0; 11,425 keys of the sentence suites typed key
by key, five alternating passes): 0.339 ms a key with the rule against 0.352 ms without (median
0.231 against 0.239), so no cost that this measurement can see; loading 11.7 ms; no measurable
heap.

**The other questions of Romanized typing**, on the same round trip (machine-spelled keys: the
single-vowel spelling of each word of the tuning text, 14,177 of 17,574 first candidates right
under the shipped rule). The classes name how a wrong first candidate differs from the word.

| Question | What was measured |
|---|---|
| Vowel length | 1,204 of the 3,397 wrong first candidates differ from the word only in the length of `i` (266), `u` (171) or `a` (767). The key writes one vowel letter for both lengths, so this is the ambiguity by construction and not a rate of human error |
| Nasal sounds | 81 of the 3,397 differ only in chandrabindu against anusvara |
| Conjuncts | 95 differ only in a halant or a joiner |
| Sibilants, `n`, `b` and `v` | 44, 29 and 65 |
| Morphological suffixes | a word that carries a marker is right 3,167 of 3,470 times (91.3 %), a verb form 2,553 of 2,826 (90.3 %), a word of neither kind 8,126 of 10,930 (74.3 %) |
| Sentence-level transliteration | `seed` 30 of 30 and `v2_realworld` 64 of 65 sentences exact under the shipped rule; no point above changes one below weight 5 |
| Common informal Roman spellings | only the benchmark records of the category `romanized_variation`: 30 of 30 (`seed`) and 55 of 55 (`v2_realworld`, not human-verified) right at first under the shipped rule. Beyond them not investigated: no text written by people in Roman letters is among the sources, and machine spellings cannot stand in for it |
| Word segmentation | not investigated: every key of the round trip is one word, and no source holds keys typed together |

`typing-context --mode pair-build` also writes the keys with their readings, a report of every
row with its counts, and the count above for `--eval-texts`; `--mode timing` measures the cost;
grid points take a pair weight and cap (`label=weight:cap:kinds:boost:pairWeight:pairCap:lm`),
`--baseline shipped` compares with the shipped rule and `--breakdown true` prints the classes
above. Tests: `RomanContextRuleTest` (pair rows read back, an unknown kind of rows refused, the
context token, the bounded raise after its previous word and nowhere else, nothing asked in the
shipped configuration or a private field, the transliterator's ranking),
`ContextPairTableBuilderTest` (a decision row, every-row tables, one document or one group is
not enough, share and ratio, a rare second reading, the lists, the count) and
`SpellingDifferenceTest`.

## 12. A spelling replacement and the words before it

The spelling corrector for Devanagari typed directly (`NepaliAutocorrectEngine`) can be handed the
typing model. The model does one thing there: it can keep a replacement from being made. It is
implemented and tested, and **nothing in the app uses it**: the app never opts in to automatic
replacement and passes no model to the corrector, so every result of the keyboard is what it was.

### 12.1 Two confidences, kept apart

- **Is the word as typed a spelling?** `NepaliAutocorrectEngine.spellingConfidence(word)` gives
  one of three levels: `RECOGNISED` (no correction is looked for), `WEAK` (a word with little
  behind it: kept, and only a much more common close neighbour is shown next to it),
  `UNRECOGNISED` (corrections are looked for). It reads what the lexicon already holds of a word
  (tier, flags, weight, the alias table, the forms the morphology derives). It is not a second
  dictionary, and it knows nothing of the sentence.
- **Is this replacement right here?** `Correction.confidence` comes from the distance, the kind of
  confusion, the weight of the candidate, a close runner-up and the alias table. A replacement is
  made without the user asking only above `autoCommitThreshold`, with the opt-in, and through the
  other gates of the class.

The second never overrules the first: a recognised word is not corrected however likely a
neighbour is in the sentence. A frequent spelling is therefore never preferred to a word the
lexicon recognises, and a rare, regional or literary word that the lexicon holds is left alone.

### 12.2 The rule

`suggest(..., languageModel = typing)` asks the model about one replacement, the one every other
gate has let through:

```text
gain = ln P(replacement | words before) - ln P(typed word | words before)
the replacement is made when gain >= replacementMargin, else it is withheld
```

- `TypingLanguageModelConfig.replacementMargin` is 0 by default: the typed word must not be the
  more probable of the two. A word the model does not know is scored as an unknown word. With no
  word before, the two are compared with no history.
- A withheld replacement keeps its place as the first suggestion with the same confidence. The
  list is the same; only the commit is left to the user. So the first suggestion of every
  benchmark record is unchanged by construction, and the count of words replaced can only fall.
- A correction the alias table records (`Correction.isRecorded`) is dictionary evidence and is
  not put to the model.
- The model proposes nothing and ranks nothing here. Without a model, or without the opt-in,
  the method returns what it returned before.

### 12.3 Measurements

Raspberry Pi 5, desktop JVM 17, development material only; nothing measured on Android or iOS.
Tool: `AksharBenchmarkCli spelling-study` (12.5). The corrector is called as a caller with the
opt-in would call it, for every word of running text with the two words before it.

**False replacements.** A word counts as attested when it stands in five or more documents of the
text the base and open-sa models were built from and nothing records it as a misspelling. The
texts are the four shared development slices (20,000 words each at most), which no model and no
list was built from.

| Text | Attested words | Not recognised | Replaced: corrector alone | Margin 0 | Margin 2 | Margin 4 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Conversational | 1,388 | 48 | 18 | 15 | 6 | 3 |
| Spoken | 10,889 | 553 | 88 | 72 | 24 | 10 |
| Encyclopedic | 16,426 | 1,268 | 245 | 217 | 109 | 38 |
| Literary | 15,075 | 1,727 | 236 | 214 | 115 | 35 |
| All four | 43,778 | 3,596 | 587 (1.34 %) | 518 | 254 | 86 |

The margins are those of the gate with the base model and the open-sa pack together. With the base
model alone the four texts give 468, 355 and 306. "Not recognised" is the level `UNRECOGNISED` of
12.1: every false replacement starts there, with a word that is in use and that the lexicon does
not hold. For 1,980 more of those tokens another word is listed first without a replacement; the
gate does not change that list. The 587 by the kind of change: length of `i` 235, halant or
conjunct 99, length of `u` 83, `ब`/`व` 74, sibilants 35, chandrabindu or anusvara 23, a longer
word 21, other 11, `न`/`ण` 5, a missing or extra character 1. By the tier of the replacement:
common 413, rare 111, an inflected form 63.

The same texts hold 241 tokens that the alias table or a rule records as misspelt. The corrector
alone replaces 82 of them; with the gate 79 at margin 0, 29 at margin 2 and 17 at margin 4. A
margin above zero therefore withholds right replacements at about the rate at which it withholds
false ones: the model has seen frequent misspellings as words, and cannot tell a recorded mistake
from a valid form the lexicon lacks. That is why the default is zero, and why the alias table,
not the model, is what lets a replacement through unasked.

**Synthetic errors.** One error is made by rule in every fourth recognised word of the same
texts, one class of confusion at a time. These errors are synthetic: they say how the corrector
handles a class of error, not how often people make it.

| Error made by rule | Errors | The error is a recognised word | Right word first | Replaced by the right word: corrector alone | Margin 0 | Margin 2 | Margin 4 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Length of `i` | 2,116 | 261 | 94.9 % | 1,552 | 1,548 | 1,472 | 1,219 |
| Length of `u` | 1,074 | 213 | 93.5 % | 788 | 785 | 730 | 670 |
| Sibilant | 1,497 | 100 | 94.0 % | 1,160 | 1,158 | 1,149 | 1,114 |
| `न` / `ण` | 2,229 | 23 | 94.8 % | 1,598 | 1,598 | 1,597 | 1,590 |
| `ब` / `व` | 917 | 94 | 94.2 % | 664 | 662 | 643 | 517 |
| Chandrabindu / anusvara | 233 | 62 | 93.1 % | 180 | 180 | 173 | 139 |
| Halant dropped | 2,485 | 41 | 94.3 % | 1,624 | 1,624 | 1,622 | 1,604 |
| A character missing | 5,170 | 1,237 | 37.1 % | 0 | 0 | 0 | 0 |
| A consonant doubled | 6,326 | 80 | 89.3 % | 0 | 0 | 0 | 0 |
| All | 22,047 | 2,111 | 79.5 % | 7,566 | 7,555 | 7,386 | 6,853 |

The gate costs 11 right replacements of 7,566 at margin 0 and 713 at margin 4; the right word
stays first in every case. Replaced by a wrong word: 211 alone, 207, 199 and 159 with the gate. A
missing or doubled character is a general edit, which the corrector never replaces by itself.

Two words written as one and one word written as two are not operations of the corrector. Of
4,332 pairs joined by rule, 271 are accepted as a word, for 90 a single word is listed first and
3 are replaced by one. Of 4,644 words split by rule, both parts are recognised words for 1,138, a
part is replaced for 124, and the whole word is the first suggestion for 386.

**Benchmark records** (`spelling_correction`, `seed` and `v2_realworld`): the corrector alone
has the right word first for 19 of the 20 errors of `seed` (11 replaced, 8 listed first, one
missed) and for all 60 of `v2_realworld` (44 replaced, 16 listed first); of the valid words 18 of
20 and 50 of 50 are kept as typed and none is replaced. With the gate at margin 0 no record
changes, for the base model, base with open-sa, or a third file beside them. At margin 2 with
base and open-sa one record (`sc-016`) is no longer replaced and stays first; at margin 4 nine
are (`sc-012`, `sc-016`, `sc-017`, `sc-020`, `sc2-006`, `sc2-008`, `sc2-009`, `sc2-022`,
`sc2-050`). No record loses its first place at any margin and no valid word is replaced. The
whole benchmark run, which passes no model, gives the same 215 and 490 predictions as before.

**What these numbers are not.** The reference list and the open-sa model were built from the same
text, so a word of the list is by construction a word that model has seen; the list says a word
is in use, not that it is right. A second reference list and a second development text from an
additional internal corpus, which the open models never saw, gave the same order of the
conditions; those numbers are not published. No list here was checked by a person.

### 12.4 Measured and not built

Each of these was worked out in the tool on the same texts and left out of the engine:

- **Ordering the corrector's list by the model alone.** The right word was first for 76.6 % of
  the synthetic errors against 79.7 % for the corrector alone, and benchmark records moved from
  first to listed (2 of `seed`, 6 to 8 of `v2_realworld`, by model set). Dropped.
- **Adding 0.3 times the model's log probability to the corrector's own score.** The right word
  was first for 82.4 % of the synthetic errors against 79.5 %, and no benchmark record changed.
  Not built: the only evidence is errors made by rule, and a change of order needs errors that
  people made.
- **A replacement stands only when the model does not know the typed word at all.** No false
  replacement was left on the list above (7 of 387 on the second list), and a quarter of the
  right replacements of synthetic errors went with them (5,806 of 7,566 left). Not built.
- **A replacement stands only when the model has not seen the typed word after the words before
  it.** 467 of the 587 false replacements stay. Not built.

### 12.5 Tool and tests

`AksharBenchmarkCli spelling-study --mode scan|inject|bench|recognise` (`SpellingStudyCli`): `scan`
counts, per condition, the words of a text for which the corrector lists another word first or
replaces the word, split by how well a reference list attests the typed word (`--attested`, rows
`word<TAB>count<TAB>documents[<TAB>m]`), by the class of the change (`SpellingDifference`) and by
the tiers of both words; `inject` makes the synthetic errors; `bench` runs the benchmark records
under every condition and lists each record whose outcome differs; `recognise` writes what the
engine knows of each word of a list. Conditions: the corrector alone, with the two words before,
and for every `--lm-sets name=a.aklm,b.aklm` the engine with that model at every
`--gate-margins` value (`name/gate/<margin>`); the rules of 12.4 are worked out in the tool
(`--lm-weights`, `--margins`). A path that names the held-out suite is refused.

Tests: `NepaliTypingLanguageModelTest` (a replacement the words before do not support is withheld
and stays first with the same list; one they support, a model that knows neither word, no opt-in
and a recognised word give exactly what the corrector gives alone; the margin; a correction the
alias table records is not put to the model).
