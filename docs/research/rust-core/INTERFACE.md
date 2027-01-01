# Akshar Rust Linguistic Core: Workspace Layout and Public Interface

- **Status**: Joined desktop + core contract (updated for desktop engine wiring and repaired subsystem interfaces)
- **Rust edition**: 2021, minimum supported Rust version **1.93.0** (`rust-version = "1.93.0"`, matching CI)
- **Safety policy**: `#![forbid(unsafe_code)]` in `akshar-core` and `akshar-session`; `unsafe` permitted only in `akshar-jni` (JNI boundary and `mmap` wrapper), `akshar-bench` (`mmap` wrapper), and `akshar-desktop` (audited `mmap` wrapper and OS file locking), each block documented with its safety invariant. No Rust panic may ever cross JNI.

---

## 1. Workspace Layout and Module Ownership

```text
rust/
├── Cargo.toml                         # Workspace root (Arch)
├── Cargo.lock                         # Committed workspace lockfile
├── akshar-core/                       # Pure safe Rust core (#![forbid(unsafe_code)], zero deps)
│   ├── Cargo.toml
│   └── src/
│       ├── lib.rs                     # Crate root, version constants, re-exports (Arch)
│       ├── error.rs                   # CoreError & CoreResult (Arch)
│       ├── text.rs                    # Unified text/Unicode/phonetics/CRC-32/math helpers
│       ├── date.rs                    # Bikram Sambat calendar, DateSuggestions, DateSuggestionRow
│       ├── types.rs                   # Shared immutable value types & Bytes backing (Arch)
│       ├── traits.rs                  # Public subsystem traits (Arch)
│       ├── wire.rs                    # Packed binary wire codec for coarse FFI calls (Arch)
│       ├── engine.rs                  # AksharEngine::from_assets, provider parity, privacy gate
│       ├── dictionary/                # OWNED BY PART 2 (dictionary)
│       │   └── mod.rs                 # AkdLexicon, CoreLexicon, AklmModel, EnglishLexicon, Aliases, Names, Eligibility
│       ├── translit/                  # OWNED BY PART 3 (translit)
│       │   └── mod.rs                 # Unicode, Composer, Deletion, Phonetics, Lattice, Transliterator, Guard, Numbers
│       ├── intelligence/              # OWNED BY PART 4 (intelligence)
│       │   └── mod.rs                 # Morphology, VerbForms, Autocorrect, Predictor, Context, Overlay, Voice
│       └── input/                     # OWNED BY PART 5 (input)
│           └── mod.rs                 # GlideMatcher, GlidePolicy, SmartPhraseMatcher, Snippets
├── akshar-session/                    # Pure safe desktop IME state machine (#![forbid(unsafe_code)], zero deps)
├── akshar-desktop/                    # Desktop asset discovery, mmap loader, settings, atomic learned TSV
├── akshar-ibus/                       # Linux IBus D-Bus engine daemon (`ibus-engine-akshar`)
├── akshar-jni/                        # OWNED BY PART 6 (integration) - cdylib + rlib
│   ├── Cargo.toml                     # Deps: akshar-core, jni = "0.21.1", memmap2 = "0.9"
│   └── src/
│       ├── lib.rs                     # Generational handle table, catch_unwind guard, coarse JNI entrypoints
│       └── mmap.rs                    # Audited mmap -> Bytes wrapper (isolated unsafe)
└── akshar-bench/                      # Consumed by PART 7 (bench) & all implementers
    ├── Cargo.toml                     # Deps: akshar-core, memmap2 = "0.9"
    └── src/
        ├── main.rs                    # CLI runner reading shared workload format, emitting JSONL + parity
        └── mmap.rs                    # Audited mmap -> Bytes wrapper
```

### Dependencies and Licences

| Crate | Used In | Licence | Reason |
| :--- | :--- | :--- | :--- |
| *(none)* | `akshar-core` | N/A | Zero external dependencies in core: fastest compiles, simplest F-Droid vendor audit, clean `wasm32` and iOS builds, pure safe std CRC-32 and UTF-8. |
| `jni = "0.21.1"` | `akshar-jni` | MIT OR Apache-2.0 | Matches existing `lib/native/src/main/rust/Cargo.lock` exactly. |
| `memmap2 = "0.9"` | `akshar-jni`, `akshar-bench` | MIT OR Apache-2.0 | Zero-copy read-only `mmap` of `AKD1` and `AKLM` files outside JVM/ART heap. |

---

## 2. Shared Data Types, Errors, and Subsystem Traits

All types below are defined verbatim in `rust/akshar-core/src/{error,types,traits}.rs` so Parts 2, 3, 4, and 5 compile against one frozen contract without coordination.

### 2.1 Zero-Copy Byte Backing (`types.rs`)

```rust
/// Shared, read-only byte buffer handed into `akshar-core` from owned `Vec<u8>`,
/// static slices, or an OS `mmap` created outside the core crate.
#[derive(Clone)]
pub struct Bytes(Arc<dyn AsRef<[u8]> + Send + Sync>);
```

`Bytes` implements `AsRef<[u8]>` and `Deref<Target = [u8]>`. `akshar-core` never opens files or calls `mmap`; callers pass `Bytes::from_vec(...)`, `Bytes::from_static(...)`, or `Bytes::from_backing(mmap_wrapper)`.

### 2.2 Versioning and Cancellation (`lib.rs`, `types.rs`)

- `ENGINE_ABI_VERSION: u32 = 1`: checked at JNI initialization; mismatch disables the Rust engine and falls back to Kotlin.
- `WIRE_PROTOCOL_VERSION: u16 = 1`: checked in the 4-byte header of every packed wire message (`[0x41, 0x57, ver_lo, ver_hi]` = `"AW"` + LE u16).
- `CancelToken`: wraps `Arc<AtomicU64>` (monotonic generation). Every hot-path method on `AksharEngine` and subsystems accepts a per-call `cancel: Option<CancelCheck<'_>>` (`token: &CancelToken, expected_gen: u64`). `AksharEngine` itself holds no shared `CancelToken`; each host or input context owns its own token (`akshar-jni` per handle, `akshar-ibus` per input-context actor) so concurrent contexts never cancel each other. `SuggestionRequest.generation` is echoed verbatim in `SuggestionResponse.generation` as a caller request id. Subsystems call `cancel.check()?` between coarse stages (lexicon lookup, morphology, lattice expansion, autocorrect scan, per glide hypothesis) and return `Err(CoreError::Cancelled)` immediately if a newer keystroke bumped the caller's token.

### 2.3 Error Model (`error.rs`)

```rust
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum CoreError {
    Unsupported { component: &'static str, operation: &'static str },
    InvalidFormat { format: &'static str, detail: String },
    ChecksumMismatch { format: &'static str, expected: u32, actual: u32 },
    InvalidArgument(String),
    InvalidWire(&'static str),
    InvalidHandle,
    Cancelled,
    CapacityExceeded(&'static str),
    Internal(&'static str),
}
```

Stubs in the skeleton return `Err(CoreError::Unsupported { component, operation })` with zero `todo!()` or `unimplemented!()` panics.

### 2.4 Core Request and Response Types (`types.rs`)

- **`InputMode`**: `RomanizedNepali`, `DevanagariDirect`, `EnglishLatin`.
- **`PrivacyMode`**:
  - `Normal`: may read overlay and learn (subject to `can_use_personal_data` and `SensitiveTokenFilter`).
  - `PrivateSession`: incognito / `IME_FLAG_NO_PERSONALIZED_LEARNING`. Engine ignores overlay when `!can_use_personal_data` and refuses all learning mutations.
  - `SensitiveField`: password / PIN / email / non-text field. Engine returns empty suggestions, disables auto-commit, ignores LM/overlay, and refuses all mutations.
- **`FieldPolicy`**: `allow_auto_commit: bool`, `allow_suggestions: bool`, `allow_language_model: bool`, `allow_possibly_offensive: bool`, `autocorrect_opt_in: bool`, `devanagari_digit_candidate: bool`, `transliteration_mode: TransliterationMode` (`BilingualMixed | NepaliOnly`).
- **`SuggestionRequest`**:
  - `mode: InputMode`
  - `composing: String`
  - `text_before_cursor: String` (bounded tail, e.g. last 256 UTF-8 bytes)
  - `text_after_cursor: String` (bounded head, e.g. first 16 UTF-8 bytes for Smart Phrase mid-word guard)
  - `previous_word: Option<String>`
  - `previous_previous_word: Option<String>`
  - `max_candidates: u8` (clamped `1..=16`, app uses `8`)
  - `privacy: PrivacyMode`
  - `can_use_personal_data: bool`
  - `field: FieldPolicy`
  - `epoch_day: i64`
  - `generation: u64`
- **`Candidate`**:
  - `text: String`
  - `secondary_text: Option<String>`
  - `raw_typed_text: Option<String>`
  - `confidence: f64` (`0.0..=1.0`)
  - `kind: CandidateKind` (`Word`, `SmartPhrase`, `Date`, `DevanagariDigit`)
  - `is_auto_commit: bool`
  - `is_verbatim: bool`
  - `is_eligible_for_user_removal: bool`
- **`SuggestionResponse`**:
  - `candidates: Vec<Candidate>`
  - `auto_commit_index: Option<u8>` (index into `candidates` if eligible)
  - `smart_phrase_replace_utf16: u32` (non-zero when candidate 0 is a Smart Phrase replacing `N` UTF-16 code units before cursor)
  - `generation: u64`
- **`ComposeAction`**: `delete_utf16_before_cursor: u32`, `insert_text: String`.
- **`DeletionPlan`**: `delete_utf16_before_cursor: Option<u32>` (`None` delegates to platform ICU grapheme cluster delete for emoji/flags/Latin).
- **`OverlayMutation`**: enum of `SyncManualEntries(Vec<ManualDictionaryEntry>)`, `AddWord { word, frequency, locale, is_learned, privacy }`, `RemoveWord { word }`, `AddShortcut { shortcut, expansion }`, `RemoveShortcut { shortcut }`, `RecordCommit { word, previous_word, privacy }`, `RecordConfirmedWord { word, previous_word, epoch_day, privacy }`, `RollbackWordConfirmation { word, previous_word }`, `RecordRomanizedPreference { roman_input, target_word, is_verbatim, is_auto_committed, epoch_day, privacy }`, `RecordRejection { raw_typed, rejected_text, epoch_day, privacy }`, `BlockWord { word, privacy }`, `UnblockWord { word, privacy }`, `ClearLearnedHistory`, `ApplyDailyMaintenance { epoch_day }`, `ImportLearnedTsv(String)`, `ImportFullTsv(String)`.
- **`EligibilityConfig`** (`types.rs`): matches all 16 Kotlin `LexiconEligibility.Config` defaults (tier policy, weak-word promotion/floor/recognition-tail rules, extended-vocabulary gates).
- **`SpellingLevel`** (`types.rs`): ordered identically to Kotlin `WordSpelling` (`Standard = 0`, `Variant = 1`, `Joined = 2`, `Alternative = 3`, `Misspelt = 4`).
- **`WordRecognition`** (`types.rs`): uses `Arc<str>` for `word` and `root` (zero-clone cache hits) and carries `analysis_spelling`, `weak_spelling`, and `is_known` alongside `is_listed`, `is_form`, `is_personal`, `is_blocked`, `flags`, and `frequency`.
- **`AutocorrectRequest`** (`traits.rs`): includes `auto_commit_threshold` (default `0.85`) and `is_likely_proper_noun`.

### 2.5 Exact Subsystem Traits (`traits.rs`)

Each of the four parallel implementers owns one module and implements its exact traits:

1. **Part 2 (`dictionary`)**:
   - `NepaliLexiconStore: Send + Sync`:
     - `word_count`, `recognition_tail_count`, `contains`, `has_record`, `in_recognition_tail`, `is_in_core`, `is_recognition_only`, `may_be_root`, `entry`, `flags_of`, `frequency_of`, `eligibility_config`, `eligibility_of_flags`, `is_recognized`, `alias_of`, `preferred_form_of`, `listed_roman_spellings`, `words_with_prefix`, `lookup_romanized`, `lookup_roman_loose`, `lookup_roman_skeleton`, `roman_prefix_entries`, `lookup_deva_skeleton`, `mwe_next_words`, `bigram_weight`, `trigram_weight`, `next_word_weights`, `starter_entries`, `swipe_entries`, `romanization_of`, `misspelled_words`.
   - `EnglishLexiconStore: Send + Sync`:
     - `size`, `is_known_word`, `frequency_of`, `is_possibly_offensive`, `is_mixed_case_name`, `bigram_weight`, `top_words`, `suggest`, `spell_check`.
   - `LanguageModelStore: Send + Sync`:
     - `order`, `vocabulary_size`, `start_state`, `size_bytes`, `word_id`, `word_of`, `next_state`, `log_prob`, `log_prob_end`, `unknown_word_log_prob`, `predict`.

2. **Part 3 (`translit`)**:
   - `UnicodeProcessor: Send + Sync`:
     - `normalize_devanagari<'a>(&self, text: &'a str) -> Cow<'a, str>` (zero-allocation fast path when already canonical)
     - `to_preferred_eyelash_ra<'a>(&self, text: &'a str) -> Cow<'a, str>`
     - `compose(&self, preceding: &str, to_insert: &str, preeti_ikar_reorder: bool, preeti_full_mode: bool) -> CoreResult<ComposeAction>`
     - `chars_to_delete_before_cursor(&self, text_before: &str) -> CoreResult<DeletionPlan>`
     - `previous_akshara_boundary(&self, text: &str, cursor_utf16: u32) -> CoreResult<u32>`
     - `next_akshara_boundary(&self, text: &str, cursor_utf16: u32) -> CoreResult<u32>`
   - `TransliteratorEngine: Send + Sync`:
     - `is_bypassed_token` (with `morphology: Option<&dyn MorphologyAnalyzer>`), `learning_input_of` (with `morphology: Option<&dyn MorphologyAnalyzer>`), `romanize_devanagari`, `curated_romanized_aliases`, `direct_alias_candidates`, `transliterate`, `devanagari_digits`, `number_digit_form`, `is_number_follower`, `number_followers`, `is_protected_number`.

3. **Part 4 (`intelligence`)**:
   - `OverlayView: Send + Sync` (read-only snapshot view) and `OverlayStore: Send + Sync` (copy-on-write `Arc<OverlaySnapshot>`):
     - `has_active_data`, `has_personal_words`, `version`, `vocabulary_version`, `is_blocked`, `is_personal_word`, `personal_word_ref` (`Cow`), `personal_word`, `expansion_for_ref` (`Cow`), `expansion_for`, `personal_words_with_prefix`, `personal_words_with_prefix_locale`, `personal_words_matching_roman`, `personal_words_with_roman_prefix`, `word_usage_boost`, `user_bigram_weight`, `user_next_words`, `romanized_preference_boost`, `active_romanized_preferences`, `prefers_verbatim_roman`, `prefers_nepali_roman`, `apply_romanized_choice_scaled`, `apply_romanized_choice`, `rejection_count`, `is_correction_suppressed`, `visit_personal_words`, `all_personal_words`, `all_shortcuts`, plus `snapshot_view`, `apply_mutation`, `export_learned_tsv`, `export_full_tsv`.
   - `MorphologyAnalyzer: Send + Sync`:
     - `recognise`, `eligibility_of_recognition`, `candidate_use_of`, `decompose_romanized_inflection` (with `curated_stems: Option<CuratedStemsFn<'_>>`), `decompose_devanagari`, `clear_session_cache`, `session_cache_len`.
   - `AutocorrectEngineTrait: Send + Sync`:
     - `is_valid_word`, `corrections`, `suggest` (taking `AutocorrectRequest`).
   - `WordPredictorTrait: Send + Sync`:
     - `predict_completions`, `predict_next_words`.
   - `VoicePostProcessor: Send + Sync`:
     - `process_segment`.

4. **Shared utilities (`text.rs`, `date.rs`) and `AksharEngine::from_assets` (`engine.rs`)**:
   - `text.rs`: single shared implementation of Devanagari normalization, eyelash-ra rewrite, phonetic `romanize` / `loose_key` / `consonant_skeleton`, `devanagari_skeleton`, UTF-16 comparison, slicing-by-8 CRC-32, Kotlin-compatible line/trim/lowercase rules, weighted edit distance, `frequency_norm`, and `softmax`.
   - `date.rs`: `BikramSambatCalendar`, `DateSuggestions`, and `DateSuggestionRow` mirroring `BikramSambatCalendar.kt`, `DateSuggestions.kt`, and `DateSuggestionRow.kt`.
   - `AksharEngine::from_assets(&EngineAssets)`: builds the real `CoreLexicon`, `EnglishLexicon`, optional `AklmModel` / `MixtureLanguageModel`, `DevanagariUnicodeProcessor`, `RomanizedTransliterator`, `NepaliMorphology`, `NepaliAutocorrectEngine`, `NepaliWordPredictor`, and `UserLexiconOverlay`. `suggest` runs provider-parity logic for `RomanizedNepali`, `DevanagariDirect`, and `EnglishLatin` without touching any unimplemented stub (`StubGlideEngine` remains unused on desktop typing; `StubSmartPhraseMatcher::match_before_cursor` returns `None`).

4. **Part 5 (`input`)**:
   - `GlideEngine: Send + Sync`:
     - `set_layout`, `evaluate_gesture`.
   - `SmartPhraseMatcher: Send + Sync`:
     - `replace_phrases`, `match_before_cursor`, `search`.

---

## 3. Coarse JNI Boundary, Handles, Ownership, Threads, and Personal Data

### 3.1 One Coarse Call Per Key Press (`wire.rs` + `akshar-jni`)

To prevent JNI overhead from erasing Rust gains, Android never calls into Rust per candidate, per overlay check, or per lexicon lookup. Each keystroke crosses JNI **once**:

| Kotlin Call Site | Single JNI Entrypoint | Wire Direction |
| :--- | :--- | :--- |
| ABI handshake | `nativeAbiVersion() -> jint` | Returns `ENGINE_ABI_VERSION` (`1`) |
| Startup / asset load | `nativeCreateEngine(akdPath/bytes, aliases, roman, enTsv, names, aklmPath/bytes) -> jlong` | Packed config / paths / bytes -> opaque `u64` handle (`0` on error) |
| Shutdown | `nativeDestroyEngine(handle: jlong)` | Drops handle entry in `akshar-jni` table |
| Keystroke (`NlpManager.suggest` / `resolveAutoCommitCandidateSync`) | `nativeSuggest(handle: jlong, req: jbyteArray) -> jbyteArray` | Packed binary `SuggestionRequest` (UTF-8) -> packed `SuggestionResponse` (UTF-8 + `auto_commit_index` + `smart_phrase_replace_utf16`) |
| Cancel stale request | `nativeCancel(handle: jlong) -> jlong` | Increments `CancelToken` atomically, returns new generation |
| Glide swipe | `nativeEvaluateGlide(handle: jlong, req: jbyteArray) -> jbyteArray` | Packed `GlideRequest` (`f32` coords + context) -> packed `GlideResult` |
| Glide layout change | `nativeSetGlideLayout(handle: jlong, req: jbyteArray) -> jint` | Packed `GlideMode` + `KeyGeometry[]` + `include_personal` |
| Smart Phrase sync | `nativeSetSmartPhrases(handle: jlong, req: jbyteArray) -> jint` | Packed `Vec<SmartPhrase>` |
| Personalization mutation / sync | `nativeMutateOverlay(handle: jlong, req: jbyteArray) -> jint` | Packed `OverlayMutation` (commit, pref, reject, block, manual sync, TSV import, daily decay, clear) |
| Personalization flush | `nativeExportLearnedTsv(handle: jlong, includeUsage: jboolean) -> jbyteArray` | Returns UTF-8 `learned-v1.tsv` bytes for `PersonalizationStore` atomic file write |
| Session end | `nativeEndInputSession(handle: jlong)` | Unconditionally clears `RecognitionCache` |
| Compose / Delete (optional) | `nativeCompose` / `nativeDeleteBeforeCursor` | Exposed for parity testing; **recommended to stay in Kotlin on Android** (`5-7 us` in Kotlin, where JNI round-trip eats the margin) |
| Voice segment | `nativeProcessVoiceSegment(handle: jlong, req: jbyteArray) -> jbyteArray` | Packed segment + context -> normalized words + boundary mark |

**Why packed UTF-8 `byte[]` instead of JNI `JString` / `JObject` graphs?**
- Avoids allocating dozens of JNI local refs (`JString`, `JObject`, `WordSuggestionCandidate` field IDs) per keystroke.
- `AKD1` and Rust `&str` are natively UTF-8; UTF-8 encoding of a ~20-byte composing token + ~40-byte context takes ~0.2 us, and every candidate string is read in one linear slice copy.
- All editor delete counts (`delete_utf16_before_cursor`, `smart_phrase_replace_utf16`) are explicitly computed in **UTF-16 code units** inside `akshar-core` so Android `InputConnection`, iOS `NSString`, and JS `String` agree on Devanagari and supplementary-plane emoji.

### 3.2 Handle Table, Thread Safety, and Panic Safety

- `akshar-jni` owns a `OnceLock<RwLock<HandleTable>>` mapping non-zero generational `u64` IDs (`(gen << 32) | slot`) to `Arc<AksharEngine>`.
- `akshar-core` has **zero global state** and spawns **zero threads**.
- Every JNI entrypoint clones `Arc<AksharEngine>` under a brief read lock, releases the table lock, and runs the engine call inside `std::panic::catch_unwind(AssertUnwindSafe(...))`.
- If `nativeDestroyEngine` runs while a background `suggest` call is in flight, `nativeDestroyEngine` removes the handle from the map and cancels the token; the in-flight `Arc<AksharEngine>` finishes safely and drops with zero use-after-free.
- Any caught panic is converted into an error status code (never unwinding into JVM/ART).

### 3.3 Ownership of Personal Data (`UserLexiconOverlay` and `learned-v1.tsv`)

- **Kotlin `PersonalizationStore` and `DictionaryManager` (Room DB) remain the single owners of disk files and Android `noBackupFilesDir` rules.** `akshar-core` never touches the filesystem for user data.
- On startup, Kotlin loads `learned-v1.tsv` and Room entries and pushes them once into Rust (`ImportLearnedTsv` + `SyncManualEntries`).
- On commit/revert/block, Kotlin forwards the small mutation only if `PersonalizationPrivacyGate` allows learning; `akshar-core` re-checks `PrivacyMode` and `SensitiveTokenFilter` before mutating.
- On debounced flush or `onInputSessionEnded`, Kotlin pulls `nativeExportLearnedTsv(includeUsage)` and writes atomically (`tmp` + `fsync` + `rename`).
- While running in dual-selector experiment mode, Kotlin can run the Rust engine against the exact same imported TSV snapshot so parity comparisons use identical personal state.

### 3.4 WebAssembly and iOS Bindings

- **iOS (`rust/akshar-ffi`, future Phase)**: `crate-type = ["staticlib"]` compiled for `aarch64-apple-ios`, `aarch64-apple-ios-sim`, and `x86_64-apple-ios` into `AksharCoreKit.xcframework`. Exposes C-ABI functions (`akshar_create`, `akshar_call_wire`, `akshar_free_buf`, `akshar_destroy`) using the exact same `wire.rs` framing and `memmap2` read-only mapping so 5.5 MiB AKD + 2.4 MiB AKLM stay in clean file-backed pages outside iOS's 30-60 MiB Jetsam dirty RAM ceiling. A thin ~150-line Swift adapter implements `AksharLinguisticsEngine` in `ios/AksharKeyboard/Sources/AksharLinguisticsBridge.swift`.
- **WebAssembly (`rust/akshar-wasm`, future Phase)**: compiles `akshar-core` directly for `wasm32-unknown-unknown` (zero `unsafe`, zero threads, zero FS). JS passes `Uint8Array` dictionary buffers into `Bytes::from_vec`, then exchanges packed `wire.rs` byte slices through linear memory behind the existing TypeScript surface (`EngineFacade.kt` / `TypingFacade.kt`).

---

## 4. Kotlin-to-Rust File Mirroring, Implementation Order, and Job Sizing

Implementation order: **Part 2 (dictionary)**, **Part 3 (translit)**, **Part 4 (intelligence)**, and **Part 5 (input)** all start immediately in parallel against `traits.rs`, using mock trait implementations in unit tests where a sibling subsystem is called, then integrate through `AksharEngine` (Part 6) once merged onto `experiment/rust-core`.

| Owner | Rust Module | Mirrored Kotlin Files | Kotlin LOC | Est. Rust LOC | Order / Notes |
| :--- | :--- | :--- | ---: | ---: | :--- |
| **Part 2 (`dictionary`)** | `dictionary/akd.rs` | `AksharBinaryLexicon.kt` | 1,741 | ~950 | 1st: AKD1 v1 reader, CRC-32, `wordMetaTable`, prefix/posting/tail lookup |
| **Part 2 (`dictionary`)** | `dictionary/eligibility.rs` | `LexiconEligibility.kt` | 428 | ~260 | 1st: `LexiconTier`, `LexiconFeature`, `CandidateUse`, policy matrix |
| **Part 2 (`dictionary`)** | `dictionary/aliases.rs`, `names.rs` | `LexiconAliases.kt`, `MixedCaseNames.kt`, `SortedLines.kt` | 350 | ~240 | 1st: sorted arrays & binary search |
| **Part 2 (`dictionary`)** | `dictionary/starter_data.rs`, `core_lexicon.rs` | `NepaliCoreLexicon.kt`, `NepaliLexiconData.kt`, `LexiconCoreWords/Everyday/Formal/Geography/Verbs/Bigrams/Trigrams.kt`, `MisspellingIndex.kt`, `AksharDictionaryLoader.kt` | 4,380 | ~1,600 (+data) | 2nd: starter entries/bigrams/trigrams + merged lookup over `AkdLexicon` |
| **Part 2 (`dictionary`)** | `dictionary/english.rs` | `EnglishWordEngine.kt`, `EnglishStarterWords.kt`, `EnglishCodeSwitchWords.kt` | 900 | ~650 | 2nd: sorted arrays, bitmask prefilter, 1-edit + 2-edit Damerau-Levenshtein |
| **Part 2 (`dictionary`)** | `dictionary/aklm.rs` | `lm/AksharNgramLanguageModel.kt`, `lm/NgramTable.kt`, `lm/AksharMixtureLanguageModel.kt`, `lm/NepaliLmText.kt`, `lm/NepaliTypingLanguageModel.kt` | 1,580 | ~900 | 3rd: zero-copy AKLM backoff table, CRC-32, `predict`, mixture |
| **Part 3 (`translit`)** | `translit/unicode.rs`, `composer.rs`, `deletion.rs` | `DevanagariScript.kt`, `DevanagariUnicodeComposer.kt`, `DevanagariTextNormalizer.kt`, `DevanagariDeletionEngine.kt`, `ComposeAction.kt`, `PreetiHalfShiftKeyMapper.kt` | 1,350 | ~800 | 1st: fast-path `Cow<str>` normalizer, Preeti ikar/full composer, akshara deletion |
| **Part 3 (`translit`)** | `translit/phonetics.rs`, `lattice.rs` | `NepaliPhonetics.kt`, `PhoneticSyllableLattice.kt`, `WeightedEditDistance.kt` | 1,080 | ~750 | 1st: romanize, looseKey, skeleton, fineSimilarity, beam-48 lattice |
| **Part 3 (`translit`)** | `translit/nikit.rs`, `input_guard.rs`, `transliterator.rs` | `RomanizedNepaliTransliterator.kt`, `RomanizedSentenceTransliterator.kt`, `NikitInspiredEnhancements.kt`, `DirectNepaliAliasesData.kt`, `RomanWordCase.kt`, `NepaliTypingContext.kt` | 2,150 | ~1,300 (+aliases) | 2nd: full Architecture A pipeline, verbatim/English policy, number digit form |
| **Part 3 (`translit`)** | `translit/numbers.rs` | `numbers/*.kt` (10 files) | 2,750 | ~1,100 | 3rd: `digitForm`, `devanagariDigits`, `isFollower`, `followers`, `isProtected`, `normalize` |
| **Part 4 (`intelligence`)** | `intelligence/overlay.rs` | `UserLexiconOverlay.kt`, `PersonalizationNormalizer.kt`, `SensitiveTokenFilter.kt` | 2,680 | ~1,200 | 1st: `Arc<OverlaySnapshot>`, fast-path lookup keys, TSV import/export, decay/eviction |
| **Part 4 (`intelligence`)** | `intelligence/morphology.rs`, `verb_forms.rs` | `NepaliMorphologyEngine.kt`, `morph/*.kt` (11 files), `NepaliVerbForms.kt`, `NepaliWordForms.kt` | 4,700 | ~2,100 | 2nd: sharded 4,096-slot `RecognitionCache`, verb/nominal analysis, Romanized inflection |
| **Part 4 (`intelligence`)** | `intelligence/autocorrect.rs`, `predictor.rs`, `context.rs` | `NepaliAutocorrectEngine.kt`, `NepaliWordPredictor.kt`, `BakamanKeyMapper.kt`, `context/*.kt` | 1,850 | ~1,050 | 2nd: 128-bit mask autocorrect, Bakaman adjacency, completions, next-word, `RomanContextRule` |
| **Part 4 (`intelligence`)** | `intelligence/voice.rs` | `NepaliOrthography.kt`, `NepaliPadayog.kt`, `NepaliConservativeCorrector.kt`, `NepaliGrammarPostProcessor.kt`, `NepaliVoiceContextCorrector.kt`, `NepaliSentenceBoundary.kt` | 2,400 | ~1,100 | 3rd: written-Nepali post-processing rules shared by voice & translit |
| **Part 5 (`input`)** | `input/glide.rs`, `glide_policy.rs` | `app/.../GlideGestureMatcher.kt`, `app/.../AksharSwipeTypingPolicy.kt` | 1,763 | ~900 | 1st: pre-resampled flat `[f32; 200]` ideal paths, RDP key-path, 8-hyp fusion |
| **Part 5 (`input`)** | `input/smart_phrase.rs`, `snippets.rs` | `feat/smart-phrase` `SmartPhrase.kt`, `SmartPhraseIndex.kt`, `NepaliSnippets.kt` | 300 | ~220 | 1st: NFC/joiner-stripped hash lookup, prefix search, snippets |
| **Part 6 (`integration`)** | `akshar-jni/` + Android selector | `lib/native`, `NlpManager.kt`, providers, `AksharLinguisticsStore.kt` | ~600 glue | ~550 | After Parts 2-5 pass parity: wire JNI, selector toggle, fallback |

**Stays in Kotlin (explicitly NOT ported in this experiment)**:
- All Compose UI, themes, Smartbar rendering, settings, `FlorisImeService`, `AbstractEditorInstance` Android `InputConnection` batching.
- `PersonalizationStore` disk I/O and Room `DictionaryManager` SQLite storage.
- `NeuralTransliterationController` / ONNX Runtime seq2seq stage-2 (stays behind `NlpManager` stage-2 debounce; `akshar-core` provides stage-1 rule row).
- Low-frequency utilities (`PreetiUnicodeConverter`, `NepaliHardwareKeyMapper`, `NepaliFullStopRules`) unless later iOS/WASM unification requires them. (`BikramSambatCalendar`, `DateSuggestions`, and `DateSuggestionRow` are now implemented in `akshar-core/src/date.rs` for desktop parity.)

---

## 5. Rust Benchmark Runner Contract (`rust/akshar-bench`)

Agent 7 builds the shared workload and Kotlin baseline under `benchmarks/rust-core/`. `rust/akshar-bench` is the companion Rust CLI executable that runs the **exact same workload files** through `AksharEngine` (the same coarse API `akshar-jni` calls, optionally exercising the `wire.rs` pack/unpack round-trip via `--wire` to quantify serialization cost):

- **CLI flags (proposed contract for Agent 7 alignment)**:
  - `--akd <path>` (mmapped via `akshar-bench/src/mmap.rs`), `--aliases <path>`, `--roman <path>`, `--en-tsv <path>`, `--names <path>`, `--aklm <path>` (optional, mmapped)
  - `--workload <path.jsonl>` (sequence of key/context/glide/smart-phrase events with warm-up vs measured split)
  - `--results-out <path.jsonl>` (one JSON line per operation class: `p50_ms`, `p95_ms`, `p99_ms`, `mean_ms`, `throughput_ops_s`, `alloc_bytes_per_op`, `rss_kb`, `peak_rss_kb`, `cpu_ms`)
  - `--parity-out <path.jsonl>` (full ordered candidate list of every measured step for line-by-line diff against Kotlin)
  - `--mode cold-start|warm|sustained` and `--wire` (toggle packed wire round-trip)
- **Entrypoints `akshar-bench` calls**:
  1. Load assets into `EngineAssets` (using `mmap::map_readonly` for `.akd` and `.aklm`) -> `AksharEngine::with_subsystems(...)` (or `AksharEngine::from_assets(&assets)` once Parts 2-5 wire concrete builders).
  2. For each event in the workload sequence:
     - Keystroke / next-word / auto-commit -> `engine.suggest(&req)` (or `wire::encode_suggestion_request` -> `engine.handle_wire_suggest` -> `wire::decode_suggestion_response` when `--wire` is set).
     - Compose / backspace -> `engine.compose(...)` / `engine.delete_before_cursor(...)`.
     - Commit / revert / personal word / shortcut -> `engine.mutate_overlay(...)`.
     - Glide swipe -> `engine.set_glide_layout(...)` (once per layout) and `engine.evaluate_glide(&glide_req)`.
     - Smart Phrase -> `engine.set_smart_phrases(...)` and `engine.match_smart_phrase(...)` (also evaluated automatically inside `engine.suggest`).
     - Session boundary -> `engine.end_input_session()`.
