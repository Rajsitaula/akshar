# Akshar Kotlin Linguistic Engine Audit and JVM Profile

- **Branch base**: `experiment/rust-core` (`36bcf5a79`)
- **Date**: 2026-12-31
- **Scope**: End-to-end audit of every call from `:app` into `:core:nepali-linguistics` (plus pure-JVM glide and Smart Phrase code) and JFR CPU/allocation profiling on Raspberry Pi 5 (arm64 Linux, HotSpot JDK 17).
- **Important runtime caveat**: Every number in this document was measured on a Raspberry Pi 5 running Linux aarch64 OpenJDK 17 (HotSpot Server VM). HotSpot C1/C2 is **not** Android ART, and Raspberry Pi 5 Cortex-A76 JVM numbers are **not** Android phone numbers. Physical Android device measurements remain `NOT_MEASURED` until Phase 7/8.

---

## 1. Real App Call Paths (Every Entry into `:core:nepali-linguistics`)

### 1.1 Startup and Asset Loading (`AksharLinguisticsStore`, `AksharLanguageModels`, `LatinLanguageProvider`, `PersonalizationStore`)

When the IME starts or a subtype preloads, assets are loaded across three separate pathways:

| Asset File | Disk Size | Loaded By | Thread | Read Method | Heap / Memory Footprint |
| :--- | ---: | :--- | :--- | :--- | :--- |
| Built-in starter (`NepaliLexiconData`) | Compiled Kotlin | `NepaliCoreLexicon.default()` | `Dispatchers.IO` (or first call) | Parses embedded text chunks (`1,622` entries, bigrams, trigrams) via regex split + `normalizeDevanagari` | `HashMap<String, Entry>`, `List<Entry>`, `Array<String>`, bigram/trigram maps, lazy `RomanIndex` + `MisspellingIndex` |
| `ime/dict/ne_NP/akshar_ne_v1.akd` | 5.5 MiB (`5,686,281` B) | `AksharLinguisticsStore.loadNepaliWordsFromAssets` | `Dispatchers.IO` | `assets.open(...).readBytes()` -> **full copy onto JVM heap** (NOT mmapped) | 5.5 MiB `ByteArray` + block offset `IntArray`s + `wordMetaTable: IntArray(196_585)` (~786 KiB) |
| `ime/dict/ne_NP/akshar_ne_aliases_v1.tsv` | 31 KiB | `AksharLinguisticsStore.loadNepaliFromAssets` | `Dispatchers.IO` | `assets.readText()` -> `LexiconAliasTable.parse()` | Parallel sorted `Array<String>` + `ByteArray` |
| `ime/dict/ne_NP/akshar_ne_roman_v1.tsv` | 364 KiB | `AksharLinguisticsStore.loadNepaliFromAssets` | `Dispatchers.IO` | `assets.readText()` -> `SortedLines.of()` | Sorted line-index over raw text |
| `ime/dict/en_US/akshar_en_v1.tsv` | 824 KiB | `AksharLinguisticsStore.ensureLoaded` | `Dispatchers.IO` | `assets.readText()` -> `AksharDictionaryLoader.parseTsv()` -> `EnglishWordEngine` (`58,000` words) | `keys: Array<String>`, `display: Array<String>`, `freqs: IntArray`, `flagBits: IntArray`, `hasLowercaseForm: BooleanArray`, `charMasks: IntArray` |
| `ime/dict/names/akshar_names_v1.txt` | 740 KiB | `AksharLinguisticsStore.ensureLoaded` | `Dispatchers.IO` | `assets.readText()` -> `MixedCaseNames.fromText()` | `SortedLines` |
| `ime/dict/data.json` | 824 KiB | `LatinLanguageProvider.preload` | `Dispatchers.IO` | `assets.readText()` -> `Json.decodeFromString<Map<String, Int>>` | Duplicate `MutableMap<String, Int>` held inside `LatinLanguageProvider` for glide weights |
| `ime/lm/ne_NP/open-sa/ne-open-sa-3g-p1e-6g.aklm` | 2.4 MiB | `AksharLanguageModels.ensureLoadedInBackground` | Dedicated daemon thread `akshar-lm-load` | `assets.openFd` -> `FileChannel.map(READ_ONLY)` (`AklmFiles.map`) | **Memory-mapped off managed heap** (`94,301` vocab words); CRC-32 verified on open |
| `noBackupFilesDir/personalization/learned-v1.tsv` | <= 2 MiB | `PersonalizationStore.loadIfEnabled` | Dedicated `ioDispatcher` | Bounded `FileInputStream` -> `UserLexiconOverlay.importLearnedStateTsv()` | Immutable copy-on-write `UserLexiconOverlay.Snapshot` behind `AtomicReference` |
| Room `UserDictionary` + System User Dict | Variable | `AksharLinguisticsStore.syncedOverlay` | Caller coroutine (`Dispatchers.Default` / `IO`) | SQLite/Room query when `DictionaryManager.changeVersion` changes | Merged into `UserLexiconOverlay` via CAS loop |

**Key startup finding**: Only `.aklm` is memory-mapped. The 5.5 MiB `.akd` binary lexicon is copied wholesale onto the managed heap via `readBytes()`, and the 824 KiB English TSV (`58,000` entries) is parsed from plain text on every cold start into 58,000 heap `String` objects plus temporary `DictionaryRow` and `HashMap` objects.

### 1.2 Per-Keystroke Call Graph (Typing)

#### A. Romanized Nepali Key Press (`NepaliRomanizedProvider`)

Triggered on every key press by `KeyboardManager` -> `NlpManager.suggest(subtype, content)` on `Dispatchers.Default` (cancelling `lastSuggestionJob`):

1. **Composing boundary (UI thread, synchronous)**:
   - `NlpManager.determineLocalComposing` -> `RomanizedWordBoundary.composingRange` -> `AksharInputPolicy.isRomanizedTokenChar` -> `NepaliFullStopRules.isRomanizedTokenChar`.
2. **Row key and context extraction (`Dispatchers.Default`)**:
   - `NlpManager.rowKey` -> `RomanizedWordBoundary.previousTwoWords` -> `NepaliTypingContext.previousTwoWords`.
3. **Sync overlay check**:
   - `AksharLinguisticsStore.syncedOverlay(locale)` (fast integer version check; Room query only if changed).
4. **When `composingText` is non-blank** -> `NepaliRomanizedProvider.suggestStaged`:
   - If neural transliteration is enabled, calls `NeuralPrimaryCoordinator.stage1Immediate` (checks session cache, otherwise calls `RomanizedNepaliTransliterator.transliterate`); if neural is disabled or bypassed, calls `RomanizedNepaliTransliterator.transliterate(...)` directly with `TransliterationEnhancementConfig.ARCHITECTURE_A`.
   - Inside `RomanizedNepaliTransliterator.transliterate` (per keystroke):
     1. `isBypassedForm` (regex `EMAIL`, `DOMAIN`, ASCII check) + `caseReading` (`MixedCaseNames.contains`, `RomanWordCase.read`).
     2. `UserLexiconOverlay.expansionFor(token)`.
     3. `NepaliPhonetics.chatXhAsChh` + `NikitInspiredEnhancements.normalizeElongation`.
     4. `DevanagariUnicodeComposer.normalizeDevanagari` on `previous` and `prevPrev`.
     5. `NepaliCoreLexicon.lookupRomanized(lower)`:
        - `NepaliPhonetics.looseKeys(lower)` (up to 2 keys when `'x'` is present).
        - For each key: core `looseIndex` + `AksharBinaryLexicon.lookupRomanLooseKey` (limit 64), trailing `'n'` nasal probe (limit 16), intervocalic `'y'` elision probe (limit 16), consonant `skeleton` probe (limit 64).
        - If no exact loose hit and `len >= 4`: single-transposition + single-deletion typo probes against `lookupRomanLooseKey` (limit 16 each).
        - Scores every candidate with `NepaliPhonetics.romanize`, `looseKey`, `similarity` (Levenshtein), `singleVowelRoman`, `phoneticFidelity` (`fineKey` + `fineSimilarity`), and `unrequestedAspirationCount`.
     6. Architecture A direct aliases (`DirectNepaliAliasesData.aliases`) + optional `chatAltRoman` second full `scoreLexiconMatches` pass.
     7. `UserLexiconOverlay.personalWordsMatchingRoman(lower)` (if personal words non-empty).
     8. `NepaliMorphologyEngine.decomposeRomanizedInflection` (+ `decomposeEnhancedRomanizedInflection` + `NikitInspiredEnhancements.decomposeCompound` when `!hasFullReading`).
     9. `PhoneticSyllableLattice.generate(lower, maxResults = 8, enhancedMode = true)`: beam width 48, expands each Latin unit into Devanagari states, prunes via `HashSet<String>` key concatenation, then validates each of the 8 outputs with `NepaliMorphology.recognise(g.text, lexicon, overlay)` (hitting the 4,096-slot `RecognitionCache` or running `VerbMorphology`/`NominalMorphology`).
     10. `NepaliCoreLexicon.misspelledWords(lower)` -> `MisspellingIndex.find` (weighted edit distance on consonant-deleted slots).
     11. `NikitInspiredEnhancements.canonicalizeOrthography` on up to 8 top non-exact candidates -> calls `NepaliOrthography.normalizeEyelashRa` + `NepaliCoreLexicon.devaSkeletonCandidates` (binary Devanagari skeleton lookups + single-char deletions).
     12. `NepaliCoreLexicon.romanPrefixCompletions(key, 6)` -> binary prefix scan `AksharBinaryLexicon.romanPrefixEntriesInternal`.
     13. First-person plural agreement (`NepaliGrammarPostProcessor.isFirstPersonPlural` / `isSecondPersonVerb`).
     14. Context boosts: `lexicon.mweNextWords(previous, 16)`, `lexicon.bigramWeight`, `lexicon.trigramWeight`, `overlay.userBigramWeight` for every scored candidate.
     15. Overlay filtering & personalization boosts: `isBlocked`, `isPossiblyOffensive`, `personalWord`, `wordUsageBoost`, `romanizedPreferenceBoost`, `rejectionCount` for every candidate.
     16. `NepaliTypingLanguageModel.addContextEvidence` (no-op at shipped `romanContextWeight = 0.0`, active if configured) + `RomanContextRule.apply` (number follower boost).
     17. `overlay.applyRomanizedChoice`, English code-switch check (`EnglishCodeSwitchWords`, `EnglishWordEngine.isKnownEnglishWord`), personal Roman prefix completions (`personalWordsWithRomanPrefix`), `softmax`, and `NepaliNumberEngine.digitForm`.
   - Plus `NepaliNumberEngine.devanagariDigits(raw)` and `DateSuggestions.forWord(...)` in `NlpManager`.
5. **When `composingText` is blank after space**:
   - `NepaliWordPredictor.predictNextWords(prev, 8, overlay, allowOffensive, prevPrev, typingLm)`: combines core bigrams/trigrams + `mweNextWords` + `overlay.userNextWords` + `NepaliNumberEngine.followers` + participle auxiliary backoff + `NepaliMorphology.recognise` eligibility filtering + `NepaliTypingLanguageModel.fillNextWords` (scans up to 48 AKLM predictions via `model.predict(state, 48)` and filters via `NepaliMorphology.recognise`).
6. **Synchronous auto-commit on Space/Enter/punctuation (UI thread)**:
   - `NlpManager.getAutoCommitCandidate()`: first checks `SuggestionRowStore.freshRow(rowKey)`. If the background `suggest()` job has not finished yet (common during rapid typing or hardware keyboard input), calls `NepaliRomanizedProvider.resolveAutoCommitCandidateSync` synchronously on the UI thread, running the entire `transliterate(..., maxCandidates = 4)` pipeline inline.
7. **On candidate commit / revert / block / session end**:
   - `notifySuggestionAccepted`: `recordCommittedWord`, `recordCommittedBigram`, `learningInputOf`, `recordRomanizedPreference` (or `refreshRomanizedPreferenceRecency`), `PersonalizationStore.markDirty()`.
   - `notifySuggestionReverted`: `recordRejection`, `recordRomanizedPreferenceRejection`, `markDirty()`.
   - `removeSuggestion`: `blockWord`, `markDirty()`.
   - `onInputSessionEnded`: `AksharLinguisticsStore.endInputSession()` -> `nepaliLexicon.clearRecognitionCache()` + `flushPersonalizationNow()`.

#### B. Devanagari Direct Key Press (Bakaman / Preeti Half-Shift / Phonetic / Alphabet)

1. **Key composition (UI thread, synchronous)**:
   - `AbstractEditorInstance` -> `DevanagariUnicodeComposer.getActionsForLayout` -> `CoreDevanagariComposer.compose(precedingText, toInsert, preetiIkarReorder, preetiFullMode)` (returns `ComposeAction(deleteCharsBeforeCursor, insertText)`).
   - Full stop / double-space: `KeyboardManager` -> `NepaliFullStopSession` / `NepaliFullStopRules`.
   - Backspace: `AbstractEditorInstance.deleteAroundCursor` -> `DevanagariDeletionEngine.charsToDeleteBeforeCursor(scopeText)` (returns `1`, `2`, `0`, or `null` to fall back to ICU grapheme deletion).
2. **Composing range (UI thread, synchronous)**:
   - `AksharInputPolicy.findDevanagariComposingRange`.
3. **Suggestions (`Dispatchers.Default`)** -> `NepaliDevanagariProvider.suggest`:
   - `NepaliWordPredictor.predictCompletions(composing, prev, 8, overlay, allowOffensive, prevPrev)` -> `lexicon.wordsWithPrefix(prefix, 40)` (binary UTF-8 block scan), context successors, `mweNextWords`, `userNextWords`, `personalWordsWithPrefix`, eligibility + overlay scoring.
   - If `composing.length >= 2` and `!nepaliAutocorrect.isValidWord(composing, overlay)`:
     - Calls `NepaliAutocorrectEngine.corrections(composing, 8, allowOffensive, overlay)`:
       - `lexicon.preferredFormOf` (alias lookup)
       - `lexicon.devaSkeletonCandidates(word, 96)` (exact skeleton + single-char skeleton deletions)
       - Length-bucketed scan of `wordsByLength` (1,622 core entries with 128-bit Devanagari bitmask prefilter + `WeightedEditDistance.distance`)
       - `homorganicNasalVariants` exact lookups
       - `conjunctVariants` exact lookups + secondary `devaSkeletonCandidates` + `wordsByLength` scan
       - Personal Devanagari words edit distance scan.
   - Always returns `isEligibleForAutoCommit = false` (suggestions only).

#### C. English Key Press (`LatinLanguageProvider`)

- `EnglishWordEngine.suggest(raw, prevWord, 8, allowOffensive, autocorrectEnabled, overlay)`:
  - `overlay.expansionFor(token)`
  - `prefixIndices(lower, 12, ...)` (binary search + scan checking `allowed` -> `overlay.isBlocked(keys[i])`)
  - `overlay.personalWordsWithPrefix`
  - If `!known && lower.length >= 2`: `corrections(lower, maxCost, ...)`:
    - Generates all single-edit strings (deletions, transpositions, 26 insertions per position, 25 substitutions per position) and binary-searches `keys: Array<String>` for each.
    - For `lower.length >= 5 && maxCost > 1.0`: scans every dictionary word sharing the first letter with ASCII 26-bit mask prefilter and runs weighted Damerau-Levenshtein `costWithScratch`.
  - Conservative autocorrect gates + `softmax`.

#### D. Glide / Swipe Typing (`GlideTypingManager`, `StatisticalGlideTypingClassifier`, `GlideGestureMatcher`, `AksharSwipeTypingPolicy`)

- **Vocabulary build (on layout init / subtype switch / `vocabularyVersion` change)**:
  - Romanized: `AksharSwipeTypingPolicy.buildRomanizedGlideVocabulary` calls `lexicon.swipeEntries(32_000)` + `englishEngine.topWords(4_000)` + `overlay.snapshot` + `forEachSwipeSpelling`, building a ~35,000-entry `LinkedHashMap<String, Double>`, then `GlideGestureMatcher` buckets all words by `(firstKey, lastKey)` into `wordTree`.
  - English: `englishEngine.topWords(20_000)` + `data.json` + personal words.
- **Per-swipe evaluation (and live preview every `previewRefreshDelay` ms) on `Dispatchers.Default`**:
  1. `GlideGestureMatcher.extractKeyPath` (3-tap smoothing + Ramer-Douglas-Peucker corners + nearest key).
  2. `GlideGestureMatcher.match`: resamples user gesture to 200 points, normalizes by bounding box, looks up 2x2 `(startKeys, endKeys)` buckets in `wordTree`, prunes by length difference (`cachedIdealLength`), and for every surviving word recomputes `generateIdealPaths` -> `resample(200)` -> `normalizeByBoxSide()` -> 200-point Euclidean shape distance + 200-point Manhattan location distance + start/end distance + log frequency.
  3. For Romanized Nepali: `AksharSwipeTypingPolicy.resolveRomanizedNepaliGlide` runs `RomanizedNepaliTransliterator.transliterate(...)` **up to 9 times** (top 8 geometric hypotheses + `keyPathFallback`), then calls `NepaliMorphology.recognise`, `lexicon.bigramWeight`, `lexicon.trigramWeight`, and `overlay.isPersonalWord` across all resulting Devanagari candidates.

#### E. Smart Phrase Matching

- On `experiment/rust-core`, text expansion shortcuts live inside `UserLexiconOverlay.shortcuts` (checked inside `RomanizedNepaliTransliterator`, `NepaliWordPredictor`, and `EnglishWordEngine`), and built-in read-only templates live in `NepaliSnippets`.
- On the parallel `feat/smart-phrase` branch (to be synced periodically per spec), `SmartPhraseIndex` adds dedicated user-saved multi-shortcut phrases (`SmartPhrase(id, text, nepaliShortcut, romanShortcut)`, up to 2,000 phrases, max 32-char shortcut / 10,000-char text) with O(1) hash matching over NFC-normalized, joiner-stripped, lowercased keys (`SmartPhraseIndex.match(textBefore, textAfter, composing)` and `search(query)`). Our Rust interface models Smart Phrase matching explicitly in the `input` module so both shortcut mechanisms are cleanly supported.

#### F. Voice Post-Processing (`NepaliSpeechPostProcessor`, `ShrotaCoreLexicon`)

- **Decoder (`ShrotaCoreLexicon`)**: calls `NepaliMorphology.recognise(word, lexicon, overlay, weakRoots = true)` (`bonusShare`) and `NepaliMorphologyEngine.decomposeDevanagari` (`stemOf`), plus `AksharLanguageModels.current` (`NepaliLanguageModel`).
- **Committed segment post-processor (`NepaliSpeechPostProcessor.processSegment`)**: runs once per speech segment (not per keystroke) calling `NepaliOrthography.normalizeWord`, `NepaliPadayog.apply`, `NepaliWordForms.isKnown`, `NepaliConservativeCorrector.correct`, `NepaliVoiceContextCorrector.repairSegment`, `NepaliGrammarPostProcessor.agreeSpokenClause`, `NepaliNumberEngine.normalize`, and `NepaliSentenceBoundary.decide`.

---

## 2. Raspberry Pi 5 JVM Profiling Methodology and Measured Results

### 2.1 Environment and Harness

- **Machine**: Raspberry Pi 5, ARM Cortex-A76 (4 cores, 1.5-2.4 GHz, `aarch64`), 7.8 GiB RAM, Linux `6.8.0-1068-raspi` Ubuntu.
- **Runtime**: OpenJDK 17.0.21.1+2 (Eclipse Temurin, 64-Bit Server VM, mixed mode, sharing). **Note: Raspberry Pi 5 HotSpot JVM is not Android ART.**
- **Build**: `:core:nepali-linguistics:jvmJar` compiled from Kotlin `2.3.20` (`experiment/rust-core` `36bcf5a79`).
- **Assets**: Full production assets under `app/src/main/assets/ime/`: `akshar_ne_v1.akd` (`196,585` words, `0` tail, 5.5 MiB), `akshar_ne_aliases_v1.tsv`, `akshar_ne_roman_v1.tsv`, `akshar_en_v1.tsv` (`58,000` words), `akshar_names_v1.txt`, `ne-open-sa-3g-p1e-6g.aklm` (`94,301` vocab, 2.4 MiB).
- **Workload**: Synthetic everyday typing sequences in scratch (`ArchProfiler.java`, never touching held-out `benchmarks/datasets/`), with a realistic `UserLexiconOverlay` (24 Nepali personal words, 8 English words, 3 shortcuts, 2 bigrams, 2 Romanized preferences, 1 rejection, 1 blocked word) and `NepaliTypingLanguageModel`.
- **Profiling protocol**:
  1. **JFR CPU + Allocation profiles** (`jdk.ExecutionSample` at 1 ms period, `jdk.ObjectAllocationInNewTLAB`, `jdk.ObjectAllocationOutsideTLAB`, `jdk.GCPhasePause`), using programmatic `jdk.jfr.Recording` started *after* warm-up (15-30 warm-up iterations) so steady-state profiles have zero startup contamination.
  2. **Clean wall-clock latency runs (JFR disabled)** with `-Xms128m -Xmx512m` (C2-warm) and `-Xms128m -Xmx128m -XX:TieredStopAtLevel=1` (C1-only rough lower-tier JIT bound), with and without overlay.

### 2.2 Cold Start and Memory (Raspberry Pi 5 HotSpot JVM, Not Android ART)

Measured over 5 load iterations in one JVM process (`startup.jfr`, iter 0 = cold JVM, iter 4 = JIT-warmed reload):

| Startup Phase | Iter 0 (Cold Pi 5 JVM) | Iter 4 (Warm Pi 5 JVM) | Notes |
| :--- | ---: | ---: | :--- |
| `NepaliCoreLexicon.default()` (1,622 starter entries) | `153.54 ms` | `0.07 ms` (cached) | One-time lazy init |
| Read `akshar_ne_v1.akd` (5.5 MiB) to heap `ByteArray` | `76.72 ms` | `10.10 ms` | Heap copy (not mmapped) |
| Parse `AKD1` + IEEE CRC-32 + block offset arrays | `90.92 ms` | `25.54 ms` | Scalar Kotlin CRC-32 |
| Attach `aliases` + `roman` TSVs | `50.79 ms` | `6.09 ms` | Sorted arrays + `SortedLines` |
| `warmUpIndexes()` (`RomanIndex` + `wordMetaTable`) | `90.26 ms` | `9.06 ms` | 1,622 core + 196,585 `IntArray` |
| **`EnglishWordEngine.fromTsv` (58k words + names)** | **`641.70 ms`** | **`419.78 ms`** | **57.3% of all startup CPU; ~35 MB temp alloc/load** |
| `AklmFiles.map` (2.4 MiB mmap + CRC-32) | `43.62 ms` | `9.70 ms` | Mapped off managed heap |
| `NepaliAutocorrectEngine` first call (`wordsByLength`) | `74.84 ms` | `3.67 ms` | Lazy 128-bit masks + Bakaman adjacency |
| Glide vocab build (`swipeEntries(32k)` + `topWords(4k)`) | `219.92 ms` | `158.02 ms` | 31,791 `entryAt` + boxed `Int` sort |
| **Total startup + glide vocab** | **`1,442.31 ms`** | **`642.02 ms`** | |

- **Managed heap after full GC (Pi 5 JVM)**: `3.44 MB` before load -> **`23.74 MB`** after load (`+20.30 MB` retained live heap).
- **Process RSS (Pi 5 HotSpot JVM, includes JVM/JIT/metaspace)**: `VmRSS 161.5 MB` (`RssAnon 138.0 MB`, `RssFile 23.4 MB`).
- **Startup JFR (`startup.jfr`, 2,308 CPU samples, 460.69 MB allocated across 5 loads, 17 GC pauses totaling 439.26 ms, max 53.72 ms)**:
  - `EnglishWordEngine.fromTsv`: **57.3%** inclusive CPU (`EnglishWordEngine.<init>` 30.8%, `AksharDictionaryLoader.parseTsv` 26.5%) and **45.3%** of startup allocations (`parseTsv` 38.3% + `<init>` 7.0%).
  - `NepaliCoreLexicon.swipeEntries` + `EnglishWordEngine.topWords`: **21.8%** inclusive CPU; `topWords` comparator boxed `58.76 MB` (12.8%) of `java.lang.Integer`, and `AksharBinaryLexicon.entryAt` allocated `51.09 MB` (11.1%) of throwaway `ByteArray(128)` buffers.

### 2.3 Clean Steady-State Latency (No JFR Overhead, Raspberry Pi 5 HotSpot JVM)

| Workload | Runtime / Overlay (Pi 5 JVM) | N | Mean | p50 | p95 | p99 | Max |
| :--- | :--- | ---: | ---: | ---: | ---: | ---: | ---: |
| **Romanized key (`transliterate`)** | C2-warm, overlay | 12,425 | `0.849 ms` | `0.735 ms` | `1.854 ms` | `2.668 ms` | `9.328 ms` |
| **Romanized key (`transliterate`)** | C2-warm, no overlay | 12,425 | `0.684 ms` | `0.555 ms` | `1.546 ms` | `2.481 ms` | `38.572 ms` |
| **Romanized key (`transliterate`)** | C1-only, overlay | 4,970 | `0.795 ms` | `0.711 ms` | `1.797 ms` | `2.485 ms` | `4.858 ms` |
| **Next-word (`predictNextWords` + AKLM)** | C2-warm, overlay | 2,225 | `0.216 ms` | `0.199 ms` | `0.365 ms` | `0.640 ms` | `3.533 ms` |
| **Devanagari compose + delete** | C2-warm, overlay | 5,325 | `0.007 ms` | `0.005 ms` | `0.017 ms` | `0.032 ms` | `0.605 ms` |
| **Devanagari suggest (pred + autocorrect)** | C2-warm, overlay | 5,325 | `0.622 ms` | `0.530 ms` | `1.444 ms` | `1.936 ms` | `5.384 ms` |
| **Devanagari suggest (pred + autocorrect)** | C2-warm, no overlay | 5,325 | `0.387 ms` | `0.277 ms` | `1.108 ms` | `1.373 ms` | `7.943 ms` |
| **Devanagari suggest (pred + autocorrect)** | C1-only, overlay | 2,130 | `0.900 ms` | `0.783 ms` | `2.083 ms` | `2.762 ms` | `4.369 ms` |
| **Devanagari corrections only** | C2-warm, overlay | 2,900 | `0.413 ms` | `0.291 ms` | `1.134 ms` | `1.571 ms` | `4.574 ms` |
| **Devanagari corrections only** | C2-warm, no overlay | 2,900 | `0.257 ms` | `0.183 ms` | `0.688 ms` | `0.971 ms` | `5.843 ms` |
| **English suggest (`EnglishWordEngine`)** | C2-warm, overlay | 11,280 | `0.339 ms` | `0.169 ms` | `0.905 ms` | `1.596 ms` | `2.593 ms` |
| **English suggest (`EnglishWordEngine`)** | C1-only, overlay | 3,760 | `0.747 ms` | `0.360 ms` | `1.982 ms` | `3.576 ms` | `3.852 ms` |
| **Glide Part A: 200-pt geom match (35.4k vocab)** | C2-warm | 200 | `6.635 ms` | `3.704 ms` | `20.085 ms` | `47.145 ms` | `145.781 ms` |
| **Glide Part B: 8-hyp translit fusion** | C2-warm, overlay | 250 | `12.116 ms` | `11.028 ms` | `19.571 ms` | `30.389 ms` | `33.686 ms` |
| **Voice post-process (full segment)** | C2-warm, overlay | 2,000 | `0.412 ms` | `0.359 ms` | `0.774 ms` | `1.070 ms` | `10.189 ms` |

### 2.4 Measured Steady-State Bottlenecks (Post-Warmup JFR CPU and Allocation Shares, Pi 5 JVM)

#### 1. Romanized Key Press (`steady_romanized.jfr`: 9,684 CPU samples, 2,488.41 MB alloc across 12,425 keys = **200 KB/key**, 34 GC pauses, max 6.48 ms)
- **Top CPU shares (inclusive)**:
  - `NepaliCoreLexicon.lookupRomanized`: **25.2%** (`AksharBinaryLexicon.lookupPostingSection` 9.6%, `compareUtf8` 5.6% leaf, `entryAt` 3.6%, `NepaliPhonetics.foldLooseKey` 6.6%)
  - `UserLexiconOverlay.lookupKey` / `PersonalizationNormalizer.lookupKey`: **11.8%** (`stripOrphanJoiners` 3.3%, `lookupKey` 4.5%, `normalizeDevanagari` 4.2% direct; `userBigramWeight` 6.6%)
  - `NikitInspiredEnhancements.canonicalizeOrthography`: **10.2%** (dominated by `NepaliCoreLexicon.devaSkeletonCandidates` at **8.1%** on up to 8 candidates per keystroke)
  - `NepaliMorphologyEngine.decomposeRomanizedInflection`: **8.1%**
  - `PhoneticSyllableLattice.generate`: **7.4%** (`generate` 3.1% + `prune` 1.8% direct)
  - `NepaliMorphology.recognise`: **6.3%**
- **Top allocation shares**:
  - `DevanagariUnicodeComposer.normalizeDevanagari`: **32.9%** (`817.45 MB`)
  - `AksharBinaryLexicon.entryAt`: **16.9%** (`420.48 MB`)
  - `NepaliPhonetics.foldLooseKey`: **5.8%** (`144.50 MB`)
  - `PhoneticSyllableLattice` (`prune` + `generate`): **4.6%** (`112.00 MB`)
  - `NepaliCoreLexicon.lookupRomanized`: **4.1%** (`102.99 MB`)
  - `AksharBinaryLexicon.lookupPostingSection` + `findWordIdUtf8` + `entry`: **6.6%** (`163.39 MB`)
  - By class: `[B` 48.0%, `String` 13.6%, `NepaliCoreLexicon$Entry` 6.0%, `[C` 4.2%, `StringBuilder` 3.1%, boxed `Double` 3.0%.

#### 2. Devanagari Suggest + Autocorrect (`steady_devanagari.jfr`: 3,919 CPU samples, 1,137.33 MB alloc across 5,325 keys = **214 KB/key**, 16 GC pauses, max 6.01 ms)
- **Top CPU shares (inclusive)**:
  - `NepaliWordPredictor.predictCompletions`: **51.4%** (`wordsWithPrefix` 19.2%, `AksharBinaryLexicon.wordsWithPrefix` 13.6%)
  - `NepaliAutocorrectEngine.corrections`: **45.2%** (`fastRawCost` 5.0%, `devaMaskCompatible` 6.2%, `corrections` 6.0%)
  - **Cross-cutting overhead**: `UserLexiconOverlay.lookupKey` -> `PersonalizationNormalizer.lookupKey` consumes **38.0% of total CPU** (`isBlocked` 18.7%, `userBigramWeight` 13.7%, `isPersonalWord` 7.6%). Disabling the overlay cuts median Devanagari suggest latency from `0.530 ms` to `0.277 ms` (-48%).
- **Top allocation shares**:
  - `DevanagariUnicodeComposer.normalizeDevanagari`: **54.7%** (`621.68 MB`)
  - `NepaliCoreLexicon.entryOrder` comparator boxing `Int` into `java.lang.Integer`: **22.9%** (`260.19 MB`)
  - `AksharBinaryLexicon.wordsWithPrefix` + `entryAt`: **12.1%** (`137.50 MB`)

#### 3. English Suggest (`steady_english.jfr`: 5,177 CPU samples, 201.00 MB alloc across 11,280 keys = **18 KB/key**, 3 GC pauses, max 8.23 ms)
- **Top CPU shares (inclusive)**:
  - `EnglishWordEngine.corrections`: **65.4%** (`costWithScratch` 27.8% CPU, `lowerBound`/`indexOf` 9.2%)
  - `EnglishWordEngine.prefixIndices`: **30.6%**
  - **Cross-cutting overhead**: `UserLexiconOverlay.isBlocked` -> `PersonalizationNormalizer.lookupKey` consumes **32.0% of total CPU** (normalizing and stripping orphan joiners on every ASCII dictionary word in the prefix scan, even when `blocked` has 1 entry).
- **Top allocation shares**:
  - `EnglishWordEngine.corrections` + `consider`: **72.6%** (`146.03 MB`, including `28.4%` boxed `java.lang.Integer` from `HashMap<Int, Double>` and comparator boxing).

#### 4. Glide Typing (`steady_glide_geom.jfr` + `glide.jfr`)
- **Geometry matching (`steady_glide_geom.jfr`, 200 swipes, 906.50 MB alloc = 4.53 MB/swipe)**:
  - **95.4%** of allocations (`865.01 MB`) are throwaway `float[500]` arrays allocated inside `makePath` / `resample(200)` / `normalize` for every candidate word in the `(startKey, endKey)` bucket on every swipe.
  - CPU: `matchGesture` inner 200-point Euclidean/Manhattan loop **58.8%**, `resample` **19.8%**, `ConcurrentHashMap.computeIfAbsent` **10.7%**.
- **Romanized 8-hypothesis fusion (`glide.jfr`, 400 swipes, 1,294.82 MB alloc = 3.24 MB/swipe)**:
  - Running `transliterate` 8-9 times sequentially per swipe amplifies every Romanized allocation and latency cost by 8x (`12.1 ms` mean, `19.6 ms` p95, `30.4 ms` p99 on Pi 5 JVM).
- **Combined Romanized swipe**: **~18.7 ms mean, ~39 ms p95, ~7.8 MB allocated per swipe**.

#### 5. Voice Post-Processing (`steady_voice.jfr`: 1,872 CPU samples, 311.25 MB alloc across 6,000 segments = **52 KB/segment**)
- **Top CPU shares (inclusive)**: `NepaliWordForms.describe` **54.1%**, `NepaliPadayog.apply` **46.0%**, `NepaliVerbForms.analyze` / `VerbMorphology.read` **36.6%**, `NepaliCoreLexicon.entry` **19.0%** (`compareUtf8` 11.1% leaf), `PersonalizationNormalizer.lookupKey` **16.5%**, `AksharNgramLanguageModel.wordId` **3.3%**.
- **Top allocations**: `normalizeDevanagari` **54.9%** (`170.77 MB`), `findWordIdUtf8` + `entry` **12.6%**, `VerbMorphology` **11.7%**.

---

## 3. Kotlin-Fixable Faults vs. Intrinsic Rust Advantages

Per experiment rules, faults found in Kotlin are **reported here and not fixed on this branch**, and algorithmic fixes that could apply equally to Kotlin must not be credited as Rust-only gains:

### 3.1 Kotlin-Fixable Inefficiencies (Not Intrinsic Rust Wins)
1. **`DevanagariUnicodeComposer.normalizeDevanagari` lacks an already-canonical fast path**: allocates 5 objects (`StringBuilder`, `String`, `CharArray`, `StringBuilder`, `String`) on *every* Devanagari call even when no nukta exclusion or unsorted mark run exists. Accounts for **33%-55% of all heap allocations** across Romanized, Devanagari, and Voice.
2. **`PersonalizationNormalizer.lookupKey` runs unconditionally on empty/small overlay maps and ASCII keys**: `UserLexiconOverlay.isBlocked` and `userBigramWeight` invoke `trim + normalizeDevanagari + replace(eyelash) + stripOrphanJoiners + lowercase` on every candidate even if `snapshot.blocked` or `snapshot.bigrams` is empty or the input is pure lowercase ASCII. Accounts for **11.8% (Romanized), 38.0% (Devanagari), and 32.0% (English) of steady-state CPU**.
3. **Comparator boxing (`compareBy { ... }.thenByDescending { ... }`)**: `NepaliCoreLexicon.entryOrder` and `EnglishWordEngine.topWords` box primitive `Int` into `java.lang.Integer` on every comparison (**22.9% of Devanagari allocations**, **12.8% of startup allocations**).
4. **`AksharBinaryLexicon.entryAt` allocates `ByteArray(128)` per call** instead of reusing a scratch buffer (**16.9% of Romanized allocations**, **11.1% of startup allocations**).
5. **`EnglishWordEngine.fromTsv` parses 824 KiB of plain TSV on every startup** (`641.7 ms` cold, **57.3% of startup CPU**); compiling English into a binary `AKD1`-like blob would cut startup in Kotlin too.
6. **`GlideGestureMatcher` recomputes and allocates six `FloatArray(500)` objects per candidate word on every swipe** (**95.4% of glide geometry allocations**, `4.53 MB/swipe`); caching flat pre-resampled templates would help Kotlin too.

### 3.2 Intrinsic Rust Advantages (Even After Fixing the Above in Kotlin)
1. **True zero-copy `mmap` for `AKD1` (5.5 MiB) + `AKLM` (2.4 MiB) + English lexicon**: keeps dictionary bytes out of managed ART heap and iOS Jetsam dirty memory (Kotlin on Android currently copies `akshar_ne_v1.akd` to a 5.5 MiB heap `ByteArray` and keeps `EnglishWordEngine` as 58k heap `String` objects).
2. **Native UTF-8 throughout**: `AKD1` stores UTF-8; JVM/ART `String` is UTF-16/Latin-1, forcing `.encodeToByteArray()` on queries and UTF-8 decoding on every match. Rust `&str` matches `AKD1` bytes directly with `slice::cmp` / `memcmp` and zero transcoding.
3. **Value types, stack scratch buffers, and zero GC pauses**: `[u8; 128]` block decode buffers, stack-allocated `WordMeta`, unboxed `Vec<(u32, f64)>`, flat `[f32; 200]` SIMD/NEON-vectorizable glide scoring, and zero stop-the-world pauses (vs. 6-35 ms GC pauses observed on Pi 5 HotSpot).
4. **AOT native execution from keystroke #1**: eliminates cold-start interpreter/C1 latency penalty (measured up to `2.2x` slower under C1-only on English and `1.48x` on Devanagari).
5. **Single portable core for Android, iOS, desktop, and WASM** without Kotlin/Native runtime overhead (~2-4 MB) or Obj-C bridging overhead under iOS's 30-60 MB Jetsam ceiling.
