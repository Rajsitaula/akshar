# Investigation & Design: On-Device Personalized Dictionary and Adaptive Typing Intelligence

- **Status**: Phase 1 investigation & design complete (ready for owner review before Phase 2 implementation)
- **Date**: 2026-12-22
- **Branch**: `feat/on-device-personalization` (based on `origin/main` `18390488`)
- **Scope**: Investigation and architecture design only; no production code, build files, resources, tests, or other docs were modified.

> [!IMPORTANT]
> Conducted strictly via static source inspection and Python arithmetic checks on a Raspberry Pi (`linux/arm64`) with no JDK, Android SDK, Gradle build, or Android device/emulator. **Nothing was built, compiled, or run on a device**, and **no network access was used**. All Android runtime latency, memory, and Room/Keystore metrics are `NOT_MEASURED` until Phase 2/device profiling.

---

## 1. Summary

Akshar does not lack personalization building blocks—it already ships a pure-Kotlin `UserLexiconOverlay` (`words`, `shortcuts`, `blocked`, `rejections`, `wordUsages`, `bigrams`) and an Android Room `FlorisUserDictionaryDatabase` bridged via `DictionaryManager`—yet personalization fails for users because six breaks sever the pipeline: (1) all runtime learning (`wordUsages`, `bigrams`, `rejections`, `blocked`) lives solely in volatile RAM (`AksharLinguisticsStore.userOverlay`) and is never persisted to disk, wiping on every IME process death or reboot; (2) Space/Enter/punctuation commits without an auto-commit candidate never invoke any learning hook (`LatinLanguageProvider.notifySuggestionAccepted` is a no-op, and `DictionaryManager.addOrBoostUserWord` has zero callers); (3) `wordUsages` only boosts already-known candidates and never promotes unknown words into candidate generation; (4) `RomanizedNepaliTransliterator` has no Romanized-to-Devanagari preference table and never prefix-matches `overlay.romanKeys` (so typing `sahitya` cannot complete `साहित्यपोको` even when manually saved); (5) `AksharLinguisticsStore.syncedOverlay(locale)` evicts the other language's personal words on subtype switches; and (6) private/incognito sessions still serve personalized overlay candidates while `NlpManager` ignores `IME_FLAG_NO_PERSONALIZED_LEARNING` when `IncognitoMode.FORCE_OFF` is chosen.

- **Classification (mixed by component):**
  - *Partially implemented & unpersisted:* KMP `UserLexiconOverlay`, `AksharLinguisticsStore` RAM recording, Nepali `notifySuggestionAccepted`/`notifySuggestionReverted`, `DictionaryScreen` clear-learned action.
  - *Inherited & wired read-only (manual only):* `FlorisUserDictionaryDatabase`, `SystemUserDictionaryDatabase`, `DictionaryManager` (`addOrBoostUserWord`/`queryUserDictionary` unused), `UserDictionaryScreen`.
  - *Intentionally disabled:* English acceptance learning (`LatinLanguageProvider.kt:167-169`).
  - *Never implemented:* unknown-word commit promotion, Romanized preference learning, Romanized personal prefix completion, centralized privacy/token gate, opt-in onboarding/upgrade controls, and `device-transfer` backup exclusion.
- **Recommended smallest reliable solution:** Reuse and migrate `FlorisUserDictionaryDatabase` (Room v1 → v2, removing `.allowMainThreadQueries()`) with `personal_learned_words`, `romanized_preferences`, and `correction_rejections` tables (deferring persistent bigrams per spec §10), hydrated asynchronously into the existing lock-free KMP `UserLexiconOverlay` snapshot, gated by a centralized `PersonalizationPrivacyGate` + `SensitiveTokenFilter`, controlled by opt-in `PersonalizationScreen` settings (default OFF), and excluded from both cloud backup and device transfer.

---

## 2. Lifecycle Trace

Tracing `User types → engine generates candidates → user commits a word → learning event → local persistence → future candidate retrieval → personalized ranking` in the current codebase:

### Stage 1: User types
1. Soft key taps flow through `InputEventDispatcher` → `KeyboardManager.onInputKeyUp()` (`app/src/main/kotlin/dev/patrickgold/florisboard/ime/keyboard/KeyboardManager.kt:785-895`) → `commitCharacterWithAutoCommit()` (`KeyboardManager.kt:939-961`) → `EditorInstance.commitChar()` (`app/src/main/kotlin/dev/patrickgold/florisboard/ime/editor/EditorInstance.kt:314-339`) → `AbstractEditorInstance.commitChar()` (`app/src/main/kotlin/dev/patrickgold/florisboard/ime/editor/AbstractEditorInstance.kt:398-469`).
2. Physical keyboard input enters `FlorisImeService.onKeyDown()` (`app/src/main/kotlin/dev/patrickgold/florisboard/FlorisImeService.kt:538-540`) → `KeyboardManager.onHardwareKeyDown()` (`KeyboardManager.kt:963-1044`) → `commitCharacterWithAutoCommit()` (`KeyboardManager.kt:1039`).
3. `AbstractEditorInstance` updates `activeContentFlow` via `handleSelectionUpdate()` (`AbstractEditorInstance.kt:198-252`) or `expectedContentQueue`, triggering `KeyboardManager`'s collector (`KeyboardManager.kt:169-171`) → `resetSuggestions()` (`KeyboardManager.kt:230-251`) → `NlpManager.suggest()` (`app/src/main/kotlin/dev/patrickgold/florisboard/ime/nlp/NlpManager.kt:224-282`).

### Stage 2: Engine generates candidates
1. `NlpManager.suggest()` (`NlpManager.kt:224-282`) checks `AksharInputPolicy.isPasswordField()` (`NlpManager.kt:225-232`), then launches on `Dispatchers.Default` and calls the active subtype's `SuggestionProvider.suggest()` (`NlpManager.kt:253-260`), passing `isPrivateSession = keyboardManager.activeState.isIncognitoMode` (`NlpManager.kt:244,259`).
2. Subtype provider routing (`app/src/main/kotlin/dev/patrickgold/florisboard/ime/core/AksharDefaultSubtypes.kt:34-160`):
   - **Romanized Nepali** → `NepaliRomanizedProvider.suggest()` (`app/src/main/kotlin/dev/patrickgold/florisboard/ime/nlp/nepali/NepaliRomanizedProvider.kt:113-186`) → `AksharLinguisticsStore.syncedOverlay(subtype.primaryLocale)` (`NepaliRomanizedProvider.kt:138`) → `RomanizedNepaliTransliterator.transliterate()` or `NepaliWordPredictor.predictNextWords()`.
   - **Bakaman / Preeti Half-Shift / Direct Unicode Phonetic / Direct Nepali Alphabet (वर्णमाला)** → `NepaliDevanagariProvider.suggest()` (`app/src/main/kotlin/dev/patrickgold/florisboard/ime/nlp/nepali/NepaliDevanagariProvider.kt:97-184`) → `syncedOverlay()` (`NepaliDevanagariProvider.kt:114`) → `NepaliWordPredictor.predictCompletions()` / `predictNextWords()` + `NepaliAutocorrectEngine.suggest()`. Every candidate is forced suggestion-only (`isEligibleForAutoCommit = false`, `NepaliDevanagariProvider.kt:175`).
   - **English QWERTY** → `LatinLanguageProvider.suggest()` (`app/src/main/kotlin/dev/patrickgold/florisboard/ime/nlp/latin/LatinLanguageProvider.kt:122-165`) → `syncedOverlay()` (`LatinLanguageProvider.kt:138`) → `EnglishWordEngine.suggest()`.
3. `NlpManager.assembleCandidates()` (`NlpManager.kt:392-420`) publishes `activeCandidatesFlow`, rendered by `CandidatesRow` (`app/src/main/kotlin/dev/patrickgold/florisboard/ime/smartbar/CandidatesRow.kt:76-176`).
4. Rapid Space/punctuation/Enter before async `suggest()` finishes falls back synchronously through `NlpManager.getAutoCommitCandidate()` (`NlpManager.kt:320-367`) → `NepaliRomanizedProvider.resolveAutoCommitCandidateSync()` (`NepaliRomanizedProvider.kt:197-240`).

### Stage 3: User commits a word — **PIPELINE BREAK #1 & #2**
- **Path A (Tap suggestion chip):** `CandidatesRow.kt:156` → `KeyboardManager.commitCandidate(it)` (`KeyboardManager.kt:304-312`) → fires `candidate.sourceProvider?.notifySuggestionAccepted(...)` (`KeyboardManager.kt:306`) and calls `editorInstance.commitCompletion(candidate, isAutoCommitted = false)` (`EditorInstance.kt:426-496`).
- **Path B (Auto-commit on Space / Enter / Shift+Enter / prose punctuation):** `handleSpace()` (`KeyboardManager.kt:619-652`), `handleHardwareKeyboardSpace()` (`KeyboardManager.kt:602-613`), `handleEnter()` (`KeyboardManager.kt:489-513`), `handleShiftEnter()` (`KeyboardManager.kt:519-527`), and `commitCharacterWithAutoCommit()` (`KeyboardManager.kt:939-961`) query `nlpManager.getAutoCommitCandidate()` and call `commitCandidate(it, isAutoCommitted = true)`.
- **Path C (Normal typed word without auto-commit — STOPS HERE #1):** When the user finishes a word with Space/punctuation/Enter and `getAutoCommitCandidate()` returns `null`—which is **100% of direct Devanagari typing** (Bakaman, Preeti, Unicode Phonetic, वर्णमाला, since `isEligibleForAutoCommit = false` at `NepaliDevanagariProvider.kt:175`), **all accurately typed or unknown English words**, and **all verbatim/non-auto-commit Romanized words**—`KeyboardManager` calls `editorInstance.commitText(" ")` / `commitChar(text)` / `performEnter()` directly. **No word-commitment event is emitted anywhere.**
- **Path D (Glide/swipe typing — STOPS HERE #2):** `GlideTypingManager.kt:193-197` calls `editorInstance.commitGesture()` / `keyboardManager.commitGesture()` (`KeyboardManager.kt:314-316`) with no `notifySuggestionAccepted` or learning callback.
- **Path E (Undo / rejection):** Immediate Backspace (`KeyboardManager.kt:465-467`) or tapping the Smartbar Undo chip (`CandidatesRow.kt:112,170`) invokes `KeyboardManager.revertLastCommittedCandidate()` (`KeyboardManager.kt:439-452`) → `notifySuggestionReverted()`. Backspace while `phantomSpace.candidateForRevert` is active calls `revertPreviouslyAcceptedCandidate()` (`KeyboardManager.kt:421-432`) → `notifySuggestionReverted()`.

### Stage 4: Learning event — **PIPELINE BREAK #3 & #4**
- `NepaliRomanizedProvider.notifySuggestionAccepted()` (`NepaliRomanizedProvider.kt:264-279`) and `NepaliDevanagariProvider.notifySuggestionAccepted()` (`NepaliDevanagariProvider.kt:192-207`) guard with `isPrivateOrSensitiveInput()` and call `AksharLinguisticsStore.recordCommittedWord(accepted, false)` and `recordCommittedBigram(prev, accepted, false)`.
  - **Break #3a:** `candidate.rawTypedText` is **ignored**; no Romanized-to-Devanagari preference is recorded.
  - **Break #3b:** Neither provider ever calls `userOverlay.addWord()` or `DictionaryManager.addOrBoostUserWord()` (`DictionaryManager.kt:141-174`), so unknown words are never added to `words`.
  - **Break #3c:** No user personalization opt-in preference is checked; `isPrivateOrSensitiveInput()` omits email/URI/numeric/phone/OTP fields (`AksharInputPolicy.kt:113-121`).
- `LatinLanguageProvider.notifySuggestionAccepted()` (`LatinLanguageProvider.kt:167-169`) is an explicit empty no-op (**Break #4**: English never learns).
- `notifySuggestionReverted()` (`NepaliRomanizedProvider.kt:293-305`, `NepaliDevanagariProvider.kt:221-233`, `LatinLanguageProvider.kt:171-189`) calls `AksharLinguisticsStore.recordRejection()`.
- Long-press candidate removal (`CandidatesRow.kt:159-165` → `NlpManager.removeSuggestion()` `NlpManager.kt:369-382` → provider `removeSuggestion()`) calls `AksharLinguisticsStore.blockSuggestion()` (`AksharLinguisticsStore.kt:237-242`) without checking `isPrivateSession`.

### Stage 5: Local persistence — **PIPELINE BREAK #5 (HARD STOP)**
- `AksharLinguisticsStore.userOverlay` (`AksharLinguisticsStore.kt:86`) is an **in-memory-only singleton** (`UserLexiconOverlay()`).
- `recordCommittedWord()` (`AksharLinguisticsStore.kt:211-217`), `recordCommittedBigram()` (`AksharLinguisticsStore.kt:219-225`), `recordRejection()` (`AksharLinguisticsStore.kt:202-209`), and `blockSuggestion()` (`AksharLinguisticsStore.kt:237-242`) mutate only `UserLexiconOverlay.state` (`AtomicReference<Snapshot>`, `UserLexiconOverlay.kt:114`).
- **Nothing in `app/src` calls `UserLexiconOverlay.exportToTsv()`, `importFromTsv()`, or `DictionaryManager.addOrBoostUserWord()`.** Only manual CRUD in `UserDictionaryScreen.kt:340-369` writes to `FlorisUserDictionaryDatabase` (`floris_user_dictionary`).
- **Result:** Every learned word usage, bigram, rejection, and blocked suggestion is **permanently lost whenever Android terminates the IME process or restarts the device**.

### Stage 6: Future candidate retrieval — **PIPELINE BREAK #6, #7 & #8**
- `AksharLinguisticsStore.syncedOverlay(locale)` (`AksharLinguisticsStore.kt:151-199`) reads `DictionaryManager.queryAllUserEntries(locale)` (`DictionaryManager.kt:109-135`), syncing only manual `words` and `shortcuts` into `userOverlay`.
  - **Break #6 (Cross-locale eviction):** Whenever `locale` changes (e.g., `en-US` ↔ `ne-NP`), `syncedOverlay` removes every word in `lastSyncedPersonalWords` not returned for the new locale (`AksharLinguisticsStore.kt:182-193`), evicting English personal words during Romanized Nepali code-switching and vice versa.
  - **Break #7 (Usage entries are not retrievable candidates):** `UserLexiconOverlay.wordUsages` is never queried to *generate* candidates in `RomanizedNepaliTransliterator`, `NepaliWordPredictor`, `NepaliAutocorrectEngine`, or `EnglishWordEngine`; it is only queried to *re-score* candidates already found in static lexicons or `personalWords`. Unknown words recorded in `wordUsages` never appear in completions.
  - **Break #8 (Missing Romanized prefix completion over personal words):** `RomanizedNepaliTransliterator.kt:206-213` calls `overlay.personalWordsMatchingRoman(lower)` (`UserLexiconOverlay.kt:171-183`), which requires full-string loose-key similarity `>= 0.6` (`NepaliCoreLexicon.MIN_MATCH_QUALITY`, `NepaliCoreLexicon.kt:611`). For `sahitya` (`looseKey = "sahity"`) vs `साहित्यपोको` (`looseKey = "sahityapoko"`), `similarity = 1 - 5/11 = 0.545 < 0.60`. Meanwhile `RomanizedNepaliTransliterator.kt:286-292` only calls `lexicon.romanPrefixCompletions(key, 6)` and **never prefix-matches `overlay.romanKeys`**. Thus even a manually saved `साहित्यपोको` cannot be completed from `sahitya`.
  - **Privacy leak on retrieval:** `NepaliRomanizedProvider.suggest` (`NepaliRomanizedProvider.kt:138`), `resolveAutoCommitCandidateSync` (`NepaliRomanizedProvider.kt:222`), `NepaliDevanagariProvider.suggest` (`NepaliDevanagariProvider.kt:114`), `LatinLanguageProvider.suggest` (`LatinLanguageProvider.kt:138`), and `GlideTypingManager` (`GlideTypingManager.kt:162`) all pass `overlay` even when `isPrivateSession == true`.

### Stage 7: Personalized ranking — **PIPELINE BREAK #9 & #10**
- `RomanizedNepaliTransliterator.kt:340-342` applies flat `PERSONAL_BOOST = +1.0` and `wordUsageBoost` (`0.0..0.85`). No Romanized-preference boost exists.
- **Break #9 (`ARCHITECTURE_A` English-alias override):** `AksharLinguisticsStore.kt:74,116` activates `TransliterationEnhancementConfig.ARCHITECTURE_A` in production. `DirectNepaliAliasesData.kt` maps `haha` (`L219`), `lol` (`L331`), `omg` (`L368`), `plz` (`L413`), `reply` (`L436`), and `vlog` (`L581`) to Devanagari, setting `hasExplicitNepaliAlias = true` (`RomanizedNepaliTransliterator.kt:185`). Because `englishFirst = !hasExplicitNepaliAlias` (`RomanizedNepaliTransliterator.kt:362`), these tokens auto-commit as Devanagari even if added to the user's English personal dictionary.
- **Break #10 (`EnglishWordEngine` ignores usage history):** `EnglishWordEngine.suggest()` (`EnglishWordEngine.kt:265-358`) never calls `overlay.wordUsageBoost()` or `overlay.userBigramWeight()`.

---

## 3. Component Audit Table

| Spec §3 Component | Status | Evidence (`path:line`) | Reusable? | Notes |
| :--- | :--- | :--- | :--- | :--- |
| Existing personal dictionary implementation | Inherited & wired read-only (manual CRUD only) | `app/src/main/kotlin/dev/patrickgold/florisboard/ime/dictionary/UserDictionary.kt:61-267`, `app/src/main/kotlin/dev/patrickgold/florisboard/app/settings/dictionary/UserDictionaryScreen.kt:85-409`, `DictionaryScreen.kt:39-91` | **Yes (extend & refactor)** | Room v1 schema (`app/schemas/.../1.json`) stores `words(_id, word, frequency, locale, shortcut)`. Currently opens with `.allowMainThreadQueries()` (`DictionaryManager.kt:241`) and runs DAO calls on UI thread in `UserDictionaryScreen`. |
| Android system user dictionary integration | Inherited & wired read-only into `syncedOverlay` | `app/src/main/kotlin/dev/patrickgold/florisboard/ime/dictionary/UserDictionary.kt:269-574`, `DictionaryManager.kt:131-133,248-252` | **Yes (read-only)** | Wraps `android.provider.UserDictionary.Words.CONTENT_URI`. Must stay read-only for Akshar auto-learning (other apps/OEM cloud backup can read the system dictionary). |
| FlorisBoard dictionary infrastructure | Inherited; partially used, helper methods orphaned | `app/src/main/kotlin/dev/patrickgold/florisboard/ime/dictionary/DictionaryManager.kt:34-265`, `FlorisApplication.kt:153`, `FlorisSpellCheckerService.kt:38,44` | **Yes** | `queryAllUserEntries()` (`L109`) and `changeVersion` (`L42`) are used by `AksharLinguisticsStore`. `queryUserDictionary()` (`L72`), `addOrBoostUserWord()` (`L141`), and `spell()` (`L176`) have **zero callers**. |
| `AksharLinguisticsStore` | Partially implemented (RAM-only learning + single-locale sync) | `app/src/main/kotlin/dev/patrickgold/florisboard/ime/nlp/nepali/AksharLinguisticsStore.kt:49-243` | **Yes (refactor sync & add persistence hook)** | Loads `akshar_ne_v1.akd` + `akshar_en_v1.tsv` on `Dispatchers.IO`. Enables `ARCHITECTURE_A` at `L74,L116`. Holds volatile `userOverlay` (`L86`). `syncedOverlay(locale)` (`L151-199`) clobbers cross-locale words on switch. |
| `NepaliRomanizedProvider` | Partially implemented | `app/src/main/kotlin/dev/patrickgold/florisboard/ime/nlp/nepali/NepaliRomanizedProvider.kt:48-375`, `RomanizedComposingTracker.kt:34-144` | **Yes** | Calls `recordCommittedWord`/`Bigram` on `notifySuggestionAccepted` (`L264-279`), `recordRejection` on revert (`L293-305`). Ignores `rawTypedText`, leaks `overlay` in private sessions (`L138,L222`), glide cache keyed only by count (`L63,L327`). |
| `RomanizedNepaliTransliterator` | Partially implemented | `core/nepali-linguistics/src/commonMain/kotlin/org/akshar/linguistics/RomanizedNepaliTransliterator.kt:54-499`, `DirectNepaliAliasesData.kt:26-644` | **Yes (extend)** | Uses `overlay` for shortcuts, exact/phonetic personal words, blocked words, rejections, bigrams, and `wordUsageBoost`. Missing Romanized preferences and Romanized personal prefix completion; `DirectNepaliAliasesData` overrides `haha`/`lol`/`omg`/`plz`/`reply`/`vlog`. |
| `EnglishWordEngine` & `LatinLanguageProvider` | Intentionally disabled learning; partial overlay read | `core/nepali-linguistics/src/commonMain/kotlin/org/akshar/linguistics/EnglishWordEngine.kt:42-446`, `app/src/main/kotlin/dev/patrickgold/florisboard/ime/nlp/latin/LatinLanguageProvider.kt:46-281` | **Yes (extend)** | `LatinLanguageProvider.notifySuggestionAccepted()` is a no-op (`L167-169`). `EnglishWordEngine` reads personal words, shortcuts, blocked words, and rejections, but ignores `wordUsageBoost`. `suggest()` leaks `overlay` in private sessions (`L138`). |
| Nepali word prediction | Partially implemented (RAM-only usage/bigram) | `core/nepali-linguistics/src/commonMain/kotlin/org/akshar/linguistics/NepaliWordPredictor.kt:28-222`, `NepaliDevanagariProvider.kt:42-260`, `NepaliAutocorrectEngine.kt:43-569` | **Yes** | Shared across Bakaman, Preeti Half-Shift, Unicode Phonetic, and Direct Alphabet (`AksharDefaultSubtypes.kt:34-160`). Never auto-commits (`L175`). Uses `personalWordsWithPrefix`, `wordUsageBoost`, `userNextWords`. Leaks `overlay` in private sessions (`L114`). |
| Candidate ranking & frequency scoring | Implemented for static + flat personal boost; missing preference/prefix layers | `RomanizedNepaliTransliterator.kt:120-385`, `NepaliWordPredictor.kt:64-131`, `EnglishWordEngine.kt:288-358`, `HybridNeuralTransliterator.kt:365-456` | **Yes (refine bounds)** | Uses log-scaled `frequencyNorm` (`NepaliCoreLexicon.kt:748`) and softmax confidence (`L750`). Needs bounded Romanized preference boost, personal Romanized prefix layer, rejection score penalty, and cap enforcement. |
| Word commitment events | Partial (suggestion accept only; misses direct typed commits) | `KeyboardManager.kt:304-316,489-527,602-652,939-961`, `EditorInstance.kt:314-496`, `GlideTypingManager.kt:193-197` | **Yes (add commit hook)** | Direct Space/Enter/punctuation commits bypass `commitCandidate()` whenever `getAutoCommitCandidate() == null`. No flag distinguishes user-typed compositions from cursor jumps or pasted text. |
| User-selected suggestions | Wired for Nepali; no-op for English; no Romanized pair signal | `CandidatesRow.kt:156`, `KeyboardManager.kt:304-312`, `SuggestionCandidate.kt:106-114`, `NlpProviders.kt:153` | **Yes** | `commitCandidate(candidate, isAutoCommitted)` already knows tap (`false`) vs auto-commit (`true`), and `WordSuggestionCandidate.rawTypedText` carries the raw Latin token (`SuggestionCandidate.kt:113`), but `notifySuggestionAccepted` drops `isAutoCommitted`. |
| Rejected suggestions | Wired for 1-tap undo & long-press remove (RAM-only) | `KeyboardManager.kt:421-452`, `CandidatesRow.kt:112,159-171`, `NlpManager.kt:369-382`, `UserLexiconOverlay.kt:241-262` | **Yes (persist & add score penalty)** | Immediate Backspace / Undo chip calls `notifySuggestionReverted`. Suppresses auto-commit after 1 rejection (`REJECTION_SUPPRESS_THRESHOLD = 1`), does not persist, does not track subsequent manual correction, and does not penalize Romanized rank. |
| Existing personalization configuration | Minimal (dictionary toggles + clear-learned button only) | `AppPrefs.kt:222-231,706-732`, `DictionaryScreen.kt:39-91`, `TypingScreen.kt:142-207`, `HomeSections.kt:80-178`, `SetupWizard.kt:19-110` | **Yes (expand)** | JetPref DataStore (`florisboard-app-prefs`). No master personalization toggle, no "Learn new words" / "Personalized suggestions" / "Learn Romanized preferences" toggles, no consent state, no dedicated `PersonalizationScreen`. |
| Incognito mode | Implemented, with `FORCE_OFF` and overlay-leak bugs | `IncognitoMode.kt:19-23`, `EditorInstance.kt:181-187`, `KeyboardManager.kt:658-678`, `NlpManager.kt:182,244,259,351,406` | **Yes (harden)** | `IncognitoMode.DYNAMIC_ON_OFF` is default (`AppPrefs.kt:723-726`). Setting `FORCE_OFF` overrides `flagNoPersonalizedLearning` in `activeState.isIncognitoMode`. Providers still serve `overlay` suggestions in incognito. |
| Privacy-related feature flags | Fragmented across 4 separate policy helpers | `AksharInputPolicy.kt:45-171`, `SelectionActions.kt:68-123`, `ClipboardManager.kt:173-186`, `NepaliStickersPanel.kt:291-296`, `ImeOptions.kt:55-56`, `InputAttributes.kt:30-167` | **Consolidate** | `AksharInputPolicy.isPrivateOrSensitiveInput()` (`L113-121`) omits email/URI/numeric/phone/OTP/payment fields. `NlpManager` does not combine `flagNoPersonalizedLearning` with `isIncognitoMode`. |
| Local DB & persistence mechanisms | 3 Room DBs + JetPref DataStore; no personalization persistence | `FlorisUserDictionaryDatabase` (`UserDictionary.kt:238`), `ClipboardHistoryDatabase` & `ClipboardFilesDatabase` (`ClipboardDatabase.kt:335,397`), `FlorisPreferenceStore` (`AppPrefs.kt:75`), `UserLexiconOverlay` (`AksharLinguisticsStore.kt:86`) | **Yes (reuse Room)** | Room 2.8.4 + KSP schema export (`app/build.gradle.kts:231-235`) already wired. `EmojiHistory` lives in JetPref (`AppPrefs.kt:247`). |
| Application backup configuration | Cloud backup excluded; **device-transfer leaks `floris_user_dictionary`** | `AndroidManifest.xml:26-28`, `res/xml/backup_rules.xml:1-21`, `res/xml-v31/backup_rules.xml:1-35`, `BackupScreen.kt:179-248` | **Fix required** | `xml-v31/backup_rules.xml:31-33` explicitly includes `database/floris_user_dictionary` in `<device-transfer>`. No automated test validates backup rules today. |
| Strict Offline vs Full edition differences | Clean Gradle flavors; zero difference in core dictionary/NLP | `app/build.gradle.kts:150-159`, `app/src/main/AndroidManifest.xml`, `app/src/full/AndroidManifest.xml`, `BuildConfig.IS_OFFLINE_EDITION` | **Shared identically** | Only `RECORD_AUDIO` + `VoicePermissionActivity` (`app/src/full/AndroidManifest.xml:4-21`) and `IS_OFFLINE_EDITION` gates (`VoiceInput*`, `AksharTranslationEngine`, `TypingScreen`, `AboutScreen`) differ. Both flavors share 100% of local personalization cleanly. |

---

## 4. Privacy Gate Audit

### 4.1 Current Sensitive-Context Detection (`path:line`)

| Context / Flag | Where Detected Today | Enforced on Suggestions? | Enforced on Learning / Persistence? | Gaps Found |
| :--- | :--- | :--- | :--- | :--- |
| `PASSWORD`, `VISIBLE_PASSWORD`, `WEB_PASSWORD`, `KeyVariation.PASSWORD` | `InputAttributes.kt:41-61`, `EditorInstance.kt:152-158`, `AksharInputPolicy.kt:45-55`, `ClipboardManager.kt:178-185`, `SelectionActions.kt:107-115` | Yes (`NlpManager.kt:225,394`, all 3 providers, `KeyboardManager.kt:232`) | Yes in Nepali/Latin `notifySuggestion*` and `ClipboardManager`; **not** in `EmojiSuggestionProvider.kt:130` | `EmojiSuggestionProvider.notifySuggestionAccepted()` (`L130-136`) persists emoji recents without checking password/incognito. |
| `TYPE_NUMBER_VARIATION_PASSWORD` (numeric PIN) | `InputAttributes.kt:41-42` maps to `Variation.PASSWORD`; `EditorInstance.kt:137-140` sets `KeyboardMode.NUMERIC` (`KeyVariation.NORMAL`, `isComposingEnabled = false`) | Yes (via `isPasswordField` + `isNonTextField`) | Yes via `isPasswordField` | `AksharInputPolicy.isPrivateOrSensitiveInput()` checks `inputVariation`, which works, but does not take `inputType`. |
| `NUMBER`, `PHONE`, `DATETIME` | `InputAttributes.kt:30-31,105-115`, `EditorInstance.kt:137-144,173-180`, `AksharInputPolicy.kt:87-94` | Yes (`KeyboardManager.kt:232`, `NepaliRomanizedProvider.kt:123`); **missing** in `NepaliDevanagariProvider.suggest` and `LatinLanguageProvider.suggest` | **GAP:** `AksharInputPolicy.isPrivateOrSensitiveInput()` (`L113-121`) does **not** check `inputType` (`NUMBER`/`PHONE`/`DATETIME`). | Any direct commit or candidate accept in a numeric/phone/datetime field is not rejected by `isPrivateOrSensitiveInput()`. |
| `EMAIL_ADDRESS`, `WEB_EMAIL_ADDRESS`, `URI` | `InputAttributes.kt:45,55,58`, `EditorInstance.kt:147-162`, `AksharInputPolicy.kt:61-80` | `NepaliRomanizedProvider.kt:125` blocks email (not URI); auto-commit off (`AksharInputPolicy.kt:138-140`); **not** blocked in `NepaliDevanagariProvider` or `LatinLanguageProvider` | **GAP:** `isPrivateOrSensitiveInput()` does **not** block email or URI fields. | User emails and URLs could be suggested against or learned if a word commit hook fires in email/URI fields. |
| `IncognitoMode` | `EditorInstance.kt:181-187`, `KeyboardManager.kt:658-678`, `NlpManager.kt:182,244,259,351,406` | **CRITICAL GAP:** Providers receive `isPrivateSession` but still pass `overlay = syncedOverlay(...)` (`NepaliRomanizedProvider.kt:138,222`, `NepaliDevanagariProvider.kt:114`, `LatinLanguageProvider.kt:138`, `GlideTypingManager.kt:162`). | Blocked in `notifySuggestionAccepted`/`Reverted`, **not** in `removeSuggestion` (`blockSuggestion`) or `EmojiSuggestionProvider`. | Previously learned/personal words **leak into suggestions in Incognito Mode**! Upstream `NlpProviders.kt:137` explicitly allowed serving learned data in private sessions; Akshar spec §6 forbids this. |
| `IME_FLAG_NO_PERSONALIZED_LEARNING` | `ImeOptions.kt:55-56`, `EditorInstance.kt:184-186`, `AksharInputPolicy.kt:115`, `ClipboardManager.kt:177`, `Smartbar.kt:237` | **CRITICAL GAP:** `NlpManager.kt:182,244,259,351,406` only passes `keyboardManager.activeState.isIncognitoMode`. If user picks `IncognitoMode.FORCE_OFF` (`EditorInstance.kt:182`), `isIncognitoMode` is `false` even when the host app sets `flagNoPersonalizedLearning`! | Checked in `isPrivateOrSensitiveInput()` (`AksharInputPolicy.kt:115`), **not** in `NlpManager`, `lastContextWordForLearn` (`NepaliRomanizedProvider.kt:143,164`), `removeSuggestion`, or `GlideTypingManager`. | Must compute `effectivePrivateSession = activeState.isIncognitoMode || activeInfo.imeOptions.flagNoPersonalizedLearning` in one place (`PersonalizationPrivacyGate`), independent of `IncognitoMode.FORCE_OFF`. |
| OTP / PIN / Payment fields (plain-text or hint-tagged) | **Not detected anywhere today.** `FlorisEditorInfo` wraps `base: EditorInfo` (`FlorisEditorInfo.kt:23`) but does not inspect `base.hintText`, `base.privateImeOptions`, or `base.extras`. | None | None | Inspect `base.hintText`, `base.privateImeOptions`, and `base.extras` for conservative OTP/PIN/credit-card/CVV/payment markers (e.g., `otp`, `one-time`, `passcode`, `pin`, `cvv`, `cvc`, `card number`, `routing`, `iban`, `noMicrophoneKey` is not sensitive, `nm`/`incognito` etc.), paired with `SensitiveTokenFilter`. |
| Raw editors (`TYPE_NULL`) | `FlorisEditorInfo.kt:28-31` | Shadow tracker runs for Romanized (`AksharInputPolicy.kt:198-213`) | Not checked by `isPrivateOrSensitiveInput()` | Terminal emulators / SSH / custom raw widgets (`TYPE_NULL`) should disable automatic learning (`isRawInputEditor == true`). |

### 4.2 Exhaustive Inventory of Non-Typing Text Commit Paths (Must Be Excluded From Learning)

Every code path in `app/src/main/kotlin/` that writes text into the editor without character-by-character user typing:

| # | Commit Source | Exact Code Path (`path:line`) | Exclusion Strategy |
| :--- | :--- | :--- | :--- |
| 1 | **Paste key (`KeyCode.CLIPBOARD_PASTE`)** | `KeyboardManager.kt:793` → `EditorInstance.performClipboardPaste()` (`EditorInstance.kt:822-830`) → `commitClipboardItem()` (`EditorInstance.kt:566-573`) | Never triggers typing commit hook; reset `isUserTypedComposition = false` on paste. |
| 2 | **Text Editing panel Paste button** | `TextEditingPanel.kt:182` → `editorInstance.performClipboardPaste()` | Same as #1. |
| 3 | **Clipboard history panel paste** | `ClipboardInputLayout.kt:278,543` → `ClipboardManager.pasteItem()` (`ClipboardManager.kt:422-429`) → `commitClipboardItem()` | Same as #1. |
| 4 | **Smartbar clipboard suggestion chip** | `CandidatesRow.kt:156` → `KeyboardManager.commitCandidate()` (`KeyboardManager.kt:309`, `is ClipboardSuggestionCandidate`) | Skip learning for `ClipboardSuggestionCandidate`. |
| 5 | **Android Inline Autofill (API 30+)** | `FlorisImeService.kt:506-513` → `NlpInlineAutofill.kt:55-97` → system `InlineContentView` commits directly to host `EditText`; IME only observes `onUpdateSelection` | Because learning requires `typedKeystrokeCount > 0` for the active composing word, host-side autofill insertions are ignored automatically. |
| 6 | **Nepali Utilities panel (BS Date, Snippets, Numerals, Preeti converter, Stylish text, Offline translator)** | `NepaliUtilitiesPanel.kt:296,300,305,309,322,337` → `editorInstance.commitText(text)` | Direct `commitText` resets `isUserTypedComposition = false`; never invokes learning hook. |
| 7 | **Smartbar Selection Actions replacement (Style / Translate / Convert)** | `SelectionActionsBar.kt:116` → `EditorInstance.replaceSelectedText()` (`EditorInstance.kt:608-618`) | Never invokes learning hook; clears pending correction state. |
| 8 | **QuickAction `InsertText`** | `QuickAction.kt:67-71` → `editorInstance.commitText(data)` | Never invokes learning hook. |
| 9 | **Emoji & Emoticon palette** | `EmojiPaletteView.kt:230,327` → `sendDownUp(emoji)` → `KeyboardManager.kt:862-866` (`imeUiMode == ImeUiMode.MEDIA` → `editorInstance.commitText`) | Auto-commits any prior typed word first, then commits emoji without learning emoji text as vocabulary. |
| 10 | **Smartbar Emoji suggestions** | `CandidatesRow.kt:156` → `KeyboardManager.commitCandidate(EmojiSuggestionCandidate)` | Skip learning for `EmojiSuggestionCandidate` (and gate `EmojiHistoryHelper` on private sessions!). |
| 11 | **Stickers (PNG / GIF `commitContent`)** | `NepaliStickersPanel.kt:259` → `EditorInstance.commitStickerContent()` (`EditorInstance.kt:649-667`) | Binary media commit; never touches text learning. |
| 12 | **Voice typing (Full Edition)** | `VoiceInputPanel.kt:207` → `editorInstance.commitText("$text ")` | Direct `commitText`; excluded from learning (third-party `SpeechRecognizer` errors must not poison personal dictionary). |
| 13 | **Handwriting panel** | `HandwritingInputPanel.kt:251,355,370` → `editorInstance.commitText(...)` | Direct `commitText`; excluded from automatic learning in v1. |
| 14 | **Glide / swipe typing** | `GlideTypingManager.kt:194-196` → `editorInstance.commitGesture()` / `keyboardManager.commitGesture()` (`EditorInstance.kt:534-555`) | Never auto-learns unknown words (glide only emits dictionary words). Optional frequency reinforcement only if user does not immediately backspace-delete (`lastGestureCommit`), or excluded entirely in v1. |
| 15 | **Text-expansion shortcuts** | `RomanizedNepaliTransliterator.kt:92,96,383`, `NepaliWordPredictor.kt:57,130`, `EnglishWordEngine.kt:279` | Tag shortcut candidates with `isShortcutExpansion = true` on `TransliterationCandidate` & `WordSuggestionCandidate` so accepting a shortcut expansion never re-learns its expanded text. |
| 16 | **Numeric / Phone keypad commits** | `KeyboardManager.kt:867-884` (`KeyboardMode.NUMERIC*`, `PHONE*` → `editorInstance.commitText`) | Excluded both by `KeyboardMode` and by `SensitiveTokenFilter` (digit rejection). |
| 17 | **Surrounding editor text / cursor jump** | `AbstractEditorInstance.hydrateContentFromInputConnection()` (`L130-189`), `handleSelectionUpdate()` (`L198-252`), `EditorInstance.setSelection()` (`L275-283`) | Never scan `textBeforeSelection`/`textAfterSelection` to learn words. Track `typedKeystrokeCount` per active word and reset it to `0` on `handleStartInput`, `setSelection`, non-adjacent selection jump, paste, or panel insert. |

---

## 5. Backup and Data-Extraction Audit

### 5.1 Current Manifest & Backup XML (Verbatim)

`app/src/main/AndroidManifest.xml:26-28`:
```xml
android:allowBackup="true"
android:dataExtractionRules="@xml/backup_rules"
android:fullBackupContent="@xml/backup_rules"
```

`app/src/main/res/xml/backup_rules.xml:1-21` (applies to Android 11 / API 30 and lower via `fullBackupContent`):
```xml
<?xml version="1.0" encoding="utf-8"?>
<!--
    Copyright (C) 2021-2025 The FlorisBoard Contributors
    Modified 2026 by The Akshar Contributors
-->
<full-backup-content>
    <include
        domain="root"
        path="jetpref_datastore"/>
    <include
        domain="file"
        path="ime"/>
    <!--
        database/floris_user_dictionary is intentionally excluded from cloud
        backup by omission. Once any <include> rule is present, backup rules use
        allowlist semantics: only the paths included above are backed up, and no
        "database" domain path is included. An explicit <exclude> here is
        rejected by Android Lint (FullBackupContent) because the path is not
        inside an included path.
    -->
</full-backup-content>
```

`app/src/main/res/xml-v31/backup_rules.xml:1-35` (applies to Android 12+ / API 31+ via `dataExtractionRules`):
```xml
<?xml version="1.0" encoding="utf-8"?>
<!--
    Copyright (C) 2021-2025 The FlorisBoard Contributors
    Modified 2026 by The Akshar Contributors
-->
<data-extraction-rules>
    <cloud-backup>
        <include
            domain="root"
            path="jetpref_datastore"/>
        <include
            domain="file"
            path="ime"/>
        <!--
            database/floris_user_dictionary is intentionally excluded from
            cloud backup by omission. Once any <include> rule is present,
            backup rules use allowlist semantics: only the paths included
            above are backed up, and no "database" domain path is included.
            An explicit <exclude> here is rejected by Android Lint
            (FullBackupContent) because the path is not inside an included
            path. Device-to-device transfer below still includes it.
        -->
    </cloud-backup>
    <device-transfer>
        <include
            domain="root"
            path="jetpref_datastore"/>
        <include
            domain="file"
            path="ime"/>
        <include
            domain="database"
            path="floris_user_dictionary"/>
    </device-transfer>
</data-extraction-rules>
```

### 5.2 Complete Storage Backup Inventory Today

| Storage Artifact | Location | API ≤ 30 Auto Backup (`fullBackupContent`) | API 31+ Cloud Backup (`cloud-backup`) | API 31+ Device Transfer (`device-transfer`) | In-App Manual Backup (`BackupScreen.kt`) |
| :--- | :--- | :--- | :--- | :--- | :--- |
| JetPref preferences (`florisboard-app-prefs.jetpref`, incl. `emoji__history_data`) | `root/jetpref_datastore` | **Included** | **Included** | **Included** | Included (checked by default, `BackupScreen.kt:94`) |
| Themes & keyboard extensions | `files/ime/*` | **Included** | **Included** | **Included** | Included (`imeKeyboard`/`imeTheme`, `BackupScreen.kt:95-96`) |
| Personal dictionary DB (`floris_user_dictionary` + `-wal`/`-shm`) | `databases/floris_user_dictionary` | Excluded (omission) | Excluded (omission) | **INCLUDED (`xml-v31/backup_rules.xml:31-33`) — VIOLATES SPEC §5** | Excluded (separate manual `.clb` export in `UserDictionaryScreen.kt:166`) |
| Clipboard DBs & media files | `databases/clipboard_history`, `databases/clipboard_files`, `files/clipboard_files` | Excluded (omission) | Excluded (omission) | Excluded (omission) | Opt-in unchecked (`BackupScreen.kt:97-99`) |
| Crash utility prefs & stacktraces | `shared_prefs/crash_utility.xml`, `no_backup/unhandled_stacktraces` | Excluded | Excluded | Excluded | Excluded |

### 5.3 Exact Changes Required

1. **Remove `<include domain="database" path="floris_user_dictionary"/>` from `<device-transfer>`** in `app/src/main/res/xml-v31/backup_rules.xml` (lines 31–33). Better yet, split the resource names cleanly so `AndroidManifest.xml` is unambiguous across all API levels and passes `lintVitalOfflineRelease` (`android.yml:320`):
   - `AndroidManifest.xml:27`: `android:dataExtractionRules="@xml/data_extraction_rules"`
   - `AndroidManifest.xml:28`: `android:fullBackupContent="@xml/backup_rules"`
   - Delete `app/src/main/res/xml-v31/backup_rules.xml` and add `app/src/main/res/xml/data_extraction_rules.xml`:
     ```xml
     <?xml version="1.0" encoding="utf-8"?>
     <data-extraction-rules>
         <cloud-backup>
             <include domain="root" path="jetpref_datastore"/>
             <include domain="file" path="ime"/>
         </cloud-backup>
         <device-transfer>
             <include domain="root" path="jetpref_datastore"/>
             <include domain="file" path="ime"/>
         </device-transfer>
     </data-extraction-rules>
     ```
   - Keep `app/src/main/res/xml/backup_rules.xml` with only `root/jetpref_datastore` and `file/ime`. Because `<include>` uses strict allowlist semantics (and Android Lint's `FullBackupContent` / `DataExtractionRules` rejects `<exclude>` outside an `<include>`), omitting every `database` domain entry excludes `floris_user_dictionary` (plus `-wal`/`-shm`), any personalization database, and clipboard databases from **both** cloud backup and device-to-device transfer.
2. **Never store personalization data inside `jetpref_datastore` or `files/ime/`.** Only boolean/enum preference toggles (`personalization__*`) belong in `jetpref_datastore`; zero learned vocabulary or Romanized mappings may ever be written to JetPref.
3. **Keep learned data excluded from `BackupScreen.kt` by default** (manual ZIP backups continue exporting only preferences, layouts, themes, and optional clipboard).
4. **Add a JVM unit test (`BackupRulesXmlTest`)** parsing `AndroidManifest.xml`, `res/xml/backup_rules.xml`, and `res/xml/data_extraction_rules.xml` to fail CI if any `database` domain or dictionary/personalization path ever appears in `<full-backup-content>`, `<cloud-backup>`, or `<device-transfer>` (currently zero backup tests exist despite `wiki/Testing.md:36`).

---

## 6. Proposed Architecture (Reuse First)

### 6.1 Component Boundaries (KMP Core vs. Android IME)

```mermaid
flowchart TB
    subgraph KMP["Shared KMP Core (:core:nepali-linguistics commonMain — Android & iOS)"]
        Norm["PersonalizationNormalizer<br/>(DevanagariUnicodeComposer.normalizeDevanagari<br/>+ toPreferredEyelashRa + joiner trim)"]
        Filter["SensitiveTokenFilter<br/>(digits, email, URL, phone, OTP, high-entropy, script check)"]
        Overlay["UserLexiconOverlay (AtomicReference&lt;Snapshot&gt;)<br/>• words (explicit + auto-learned, localeTag ne/en)<br/>• sortedWordKeys + sortedRomanKeys (O(log N) prefix)<br/>• romanPreferences (romanKey -> chosen target)<br/>• blocked + rejections + monotonic version"]
        Engines["Transliterator / Predictor / Autocorrect / EnglishEngine / HybridCoordinator<br/>(pure read against Snapshot, overlay = null when private/disabled)"]
    end

    subgraph Android["Android IME (:app)"]
        Gate["PersonalizationPrivacyGate<br/>(Incognito, flagNoPersonalizedLearning, password/PIN/OTP/<br/>payment/email/URI/numeric/phone/raw + user prefs)"]
        Hook["KeyboardManager + EditorInstance<br/>(typedKeystrokeCount, delayed commit confirmation,<br/>candidate tap vs auto-commit, undo/revert, manual correction)"]
        Mgr["PersonalizationManager<br/>(Volatile staging N=3, coalesced dirty queue,<br/>single-thread Dispatchers.IO writer, immediate wipe)"]
        Room[("FlorisUserDictionaryDatabase v2 (Room)<br/>• words (manual, existing)<br/>• personal_learned_words<br/>• romanized_preferences<br/>• correction_rejections")]
        SysDict["SystemUserDictionaryDatabase (read-only)"]
    end

    Hook --> Gate
    Gate -->|"allowed write"| Mgr
    Mgr --> Norm
    Mgr --> Filter
    Mgr -->|"immediate RAM snapshot"| Overlay
    Mgr -->|"async batched tx"| Room
    Room -->|"startup hydration (IO)"| Overlay
    SysDict -->|"read-only sync (IO)"| Overlay
    Gate -->|"allowed read: overlay / denied: null"| Engines
    Overlay --> Engines
```

### 6.2 Reuse-First Design Decisions

1. **Where the learning hook goes:**
   - Create `PersonalizationManager` (singleton lazy property on `FlorisApplication`, next to `nlpManager` and `DictionaryManager`, exposed via `Context.personalizationManager()`).
   - **Commit & confirmation hook:**
     - Add a lightweight `typedKeystrokeCount: Int` and `pendingConfirmedWord` tracker in `EditorInstance` (incremented ONLY in `EditorInstance.commitChar()` when called from `KeyboardManager` typing paths; reset to `0` on `handleStartInput`, `setSelection`, non-adjacent selection jump, paste, clipboard commit, utilities/voice/handwriting/QuickAction/emoji commits, and subtype switch).
     - On `KeyboardManager.commitCandidate(candidate, isAutoCommitted)`: pass `(subtype, candidate, isAutoCommitted, rawTyped, wasUserTyped)` to `PersonalizationManager.onCandidateCommitted(...)` (skipping `ClipboardSuggestionCandidate`, `EmojiSuggestionCandidate`, and `isShortcutExpansion`).
     - On Space / Enter / prose punctuation in `KeyboardManager` when `getAutoCommitCandidate() == null` and `typedKeystrokeCount > 0`: capture the finalized composing word and pass `(subtype, committedWord, rawTyped = committedWord, isExplicitTap = false)` to `PersonalizationManager.onTypedWordCommitted(...)`.
     - **Delayed confirmation:** `PersonalizationManager` holds the most recent `PendingWordCommit` in volatile RAM and only promotes/counts it once the *next* character/word begins, cursor advances away, or `onFinishInputView` runs without an undo. If the user instead hits Backspace/Undo immediately (`KeyboardManager.revertLastCommittedCandidate()` / `revertPreviouslyAcceptedCandidate()`), `PendingWordCommit` is cancelled and converted into `onSuggestionReverted(...)` + a short-lived `PendingCorrection(rawTyped, rejectedText)`.
   - **Blocking hook:** `NlpManager.removeSuggestion()` routes to `PersonalizationManager.onWordBlocked(word)` (respecting privacy gate and persisting to `personal_learned_words.is_blocked = 1`).
2. **Storage choice — extend `FlorisUserDictionaryDatabase` (Room v1 → v2):**
   - **Why reuse `FlorisUserDictionaryDatabase` instead of creating a second Room DB or raw TSV file:**
     - Room `2.8.4` + KSP schema export (`app/build.gradle.kts:231-235`, `app/schemas/.../1.json`) is already configured and tested.
     - Satisfies spec §3 ("Do not create a duplicate dictionary system if a suitable implementation already exists") and spec §5 ("Prefer reusing existing Room, SQLite or dictionary infrastructure where appropriate").
     - Keeps existing `words` table and `.clb` import/export 100% backwards-compatible while adding `personal_learned_words`, `romanized_preferences`, and `correction_rejections` in `MIGRATION_1_2`.
     - Enables single-transaction atomic deletes/promotions and a single backup-exclusion boundary.
     - *Trade-off noted:* Sharing one SQLite file means catastrophic DB corruption affects both manual and learned tables together; mitigated by preserving explicit `.clb` export in Settings and handling corruption cleanly (Section 8.4).
   - **Mandatory hygiene fix:** Remove `.allowMainThreadQueries()` from `DictionaryManager.kt:241` and convert `UserDictionaryScreen.kt` queries/writes to `Dispatchers.IO` coroutines.
3. **In-memory index for zero-blocking prefix lookup:**
   - Reuse `UserLexiconOverlay.Snapshot` (`UserLexiconOverlay.kt:59-111`, lock-free `AtomicReference<Snapshot>`).
   - Add a lazily built sorted Romanized index `sortedRomanKeys: Array<String>` + `sortedRomanEntries: Array<PersonalWord>` to `Snapshot` so Romanized prefix completion (`sahitya` → `साहित्यपोको`) uses binary search `lowerBound()` in `O(log N + k)` (typically < 0.05 ms for 2,000 Nepali words) instead of a linear scan.
   - Add `romanPreferences: Map<String, List<RomanizedPreference>>` to `Snapshot` for `O(1)` Romanized preference lookup.
   - Add a monotonic `version: Long` to `Snapshot` so `NepaliRomanizedProvider.cachedGlideVocabulary` (`L63,L327`) and `LatinLanguageProvider.cachedGlideVocabulary` (`L66,L227`) invalidate on `cachedVersion != snapshot.version` (fixing the current bug where deleting 1 word and adding 1 word leaves `size` unchanged and serves stale deleted words!).
   - All typing-path calls (`suggest`, `resolveAutoCommitCandidateSync`, `spell`, `glide`) read ONLY from `UserLexiconOverlay.snapshot` in RAM — **zero SQLite reads or writes on the main thread or during keystrokes**.
4. **Threading & batched persistence:**
   - Hydrate `UserLexiconOverlay` once asynchronously on `Dispatchers.IO` after `ACTION_USER_UNLOCKED` (`FlorisApplication.init()`, `FlorisApplication.kt:120-154`) and on `DictionaryManager.changeVersion`.
   - Route all DB writes through a single-threaded serializer (`Dispatchers.IO.limitedParallelism(1)`) inside `PersonalizationManager` with a coalesced dirty map flushed after 2,000 ms of idle, after 20 queued updates, or immediately on `onFinishInputView()` / `onWindowHidden()`.
   - Individual deletion, Clear Learned, and Reset All synchronously drop queued writes, synchronously publish a clean `UserLexiconOverlay.Snapshot`, clear `HybridTransliterationCoordinator` / Glide caches, and immediately execute a Room transaction + `PRAGMA wal_checkpoint(TRUNCATE)`.
5. **KMP core & iOS reuse (`core/nepali-linguistics`):**
   - Put `PersonalizationNormalizer`, `SensitiveTokenFilter`, extended `UserLexiconOverlay` (`RomanizedPreference`, `sortedRomanKeys`, `isExplicit`, bounded decay helper), and ranking updates in `:core:nepali-linguistics` `commonMain` so Android and iOS (`ios/AksharKeyboard/Sources/AksharLinguisticsBridge.swift`) share identical normalization, filtering, and ranking logic.
   - Keep Room / Android Keystore persistence in `:app`; iOS later persists the same KMP overlay snapshot via App Group SQLite/file (`docs/IOS.md:48`, `ios/README.md:155`).
   - Preserve existing public constructors and overloads on `UserLexiconOverlay` and `RomanizedNepaliTransliterator` per `sdk/API_STABILITY.md:48-68` so `AksharLinguisticsBridge.swift` does not break in `ios-kmp-verify` CI.
6. **Cross-layout Nepali vocabulary & language separation:**
   - Fix `AksharLinguisticsStore.syncedOverlay()` (`AksharLinguisticsStore.kt:151-199`) to hydrate **all** locales (`ne`, `en`, `null`) into `UserLexiconOverlay` once (keyed by `(lang, normalizedKey)`), never evicting English words when switching to Nepali or vice versa.
   - All five Nepali layouts (`nepali_bakaman`, `nepali_bakaman_preeti`, `nepali_unicode_phonetic`, `nepali_alphabet`, `nepali_romanized` — `AksharDefaultSubtypes.kt:34-160`) share the single `"ne"` vocabulary store. A Devanagari word learned in Bakaman/Preeti/वर्णमाला/Unicode Phonetic automatically enters `sortedWordKeys` (for Devanagari completion) **and** `sortedRomanKeys` (via `NepaliPhonetics.looseKey(NepaliPhonetics.romanize(word))` for Romanized lookup & prefix completion).
   - English words live under `lang = "en"` (read by `EnglishWordEngine` and by `RomanizedNepaliTransliterator`'s `personalEnglish` bilingual preservation check, never polluting Nepali completions).
   - Romanized→Nepali mappings live in `romanized_preferences` (read only by `RomanizedNepaliTransliterator` and `HybridTransliterationCoordinator`).
7. **Existing Unicode/Nepali normalizer — reuse & strengthen:**
   - Reuse `DevanagariUnicodeComposer.normalizeDevanagari(text)` (`DevanagariUnicodeComposer.kt:85-124`, pure KMP, handles nukta composition/decomposition and canonical combining-mark order) and `DevanagariUnicodeComposer.toPreferredEyelashRa(text)` (`DevanagariUnicodeComposer.kt:134-135`, currently *not* called in `UserLexiconOverlay.canonical()` at `UserLexiconOverlay.kt:572-573`).
   - Wrap them in `PersonalizationNormalizer.canonical(word)`: `trim()` → `normalizeDevanagari()` → `toPreferredEyelashRa()` → strip orphan leading/trailing `ZWJ`/`ZWNJ` (preserving medial `ZWJ`/`ZWNJ` in valid conjuncts like `र्‍` and `क्‍ष`). Lookup key = `canonical.lowercase()`.
8. **Contextual word-pair (bigram) deferral (spec §10):**
   - Existing `UserLexiconOverlay.recordCommittedBigram()` (`UserLexiconOverlay.kt:274-300`) runs in RAM today when called by Nepali providers (`NepaliRomanizedProvider.kt:274`, `NepaliDevanagariProvider.kt:202`). Per spec §10 ("Do not implement persistent sentence history or unrestricted n-gram collection as part of the initial version"), **do not persist `user_bigrams` in v1**, and stop calling `recordCommittedBigram()` from Android providers in v1 (keeping the KMP method intact for API compatibility until a separate opt-in contextual-learning review in PR 3).

---

## 7. Privacy Threat Assessment

| # | Threat | Concrete Failure Mode | Mitigation |
| :--- | :--- | :--- | :--- |
| 1 | **Passwords, OTPs, PINs, card numbers, emails, URLs, phones typed in mislabelled plain-text fields** | Banking app or WebView uses `TYPE_CLASS_TEXT` instead of `PASSWORD`/`NUMBER`; user types `482910`, `Pass@123`, `user@bank.com`, or `9841000000`. | **Defense-in-depth:** (a) `PersonalizationPrivacyGate` checks `EditorInfo.inputType`, `imeOptions`, `hintText`, `privateImeOptions`, `extras`; (b) `SensitiveTokenFilter` rejects any token with ASCII or Devanagari digits (`0-9`, `०-९`), `@`, `://`, `www.`, domains, `/`, `_`, punctuation/symbols (except English internal `'`/`-` and Devanagari medial `ZWJ`/`ZWNJ`), mixed scripts, `camelCase`, `ALLCAPS > 6`, hex/base64-like strings, length `< 2` Devanagari letters / `< 3` ASCII letters, or length `> 32` chars; (c) unknown words require `N = 3` confirmed commits before DB persistence, and occurrences 1–2 stay in bounded volatile RAM (never hitting disk). *Honest caveat:* a normal-looking English passphrase (e.g. `correct` / `battery`) typed 3+ times in a mislabelled field cannot be distinguished from prose with 100% certainty; users are informed and can disable learning or use Incognito. |
| 2 | **Shoulder-surfing / cross-app leakage of learned words** | Private medical/legal/personal word learned in Notes surfaces in a shared browser Incognito tab or banking field. | When `isIncognitoMode`, `flagNoPersonalizedLearning`, any sensitive field, or `personalization.personalizedSuggestions == false`, pass `overlay = null` to **all** providers (`NepaliRomanizedProvider`, `NepaliDevanagariProvider`, `LatinLanguageProvider`, `GlideTypingManager`, `HybridTransliterationCoordinator`) while keeping static transliteration, Unicode typing, and bundled dictionaries 100% functional. |
| 3 | **Silent learning under `IME_FLAG_NO_PERSONALIZED_LEARNING`** | User chooses `IncognitoMode.FORCE_OFF`, then opens Chrome Incognito; `NlpManager` today reads only `activeState.isIncognitoMode` (`false`). | `PersonalizationPrivacyGate` always treats `editorInfo.imeOptions.flagNoPersonalizedLearning == true` as private regardless of `prefs.suggestion.incognitoMode`. |
| 4 | **Clipboard / pasted text / autofill / surrounding text poisoning** | User pastes an OTP, address, or private paragraph, taps Space, and IME scrapes surrounding text or pasted tokens. | Learning requires `typedKeystrokeCount > 0` for the current composing word; non-typing commit paths (Section 4.2) reset `typedKeystrokeCount = 0`; never scan `textBeforeSelection`/`textAfterSelection` to harvest words; exclude `ClipboardSuggestionCandidate`, `EmojiSuggestionCandidate`, and shortcut expansions. |
| 5 | **Cloud backup & device-to-device transfer leakage** | Android Auto Backup or cable/wireless D2D transfer copies `floris_user_dictionary` off-device (currently **active** in `xml-v31/backup_rules.xml:31-33`). | Remove `floris_user_dictionary` from `<device-transfer>`; allowlist only `root/jetpref_datastore` and `file/ime`; never store learned tokens in JetPref or `files/ime/`; add CI-enforced `BackupRulesXmlTest`; keep System User Dictionary read-only for auto-learning. |
| 6 | **Leakage via logs, crash reports, diagnostics, or benchmarks** | Exception message, `flogDebug`, `Devtools.generateDebugLog()` (`logcat -d`, `Devtools.kt:142-151`), or `FlorisSpellCheckerService` debug overlay (`L171`) records a learned word. | Zero-vocabulary logging invariant: log only counts, error codes, and timings—never words, prefixes, `rawTyped`, or SQL parameters. Add unit/static checks verifying no personalization class passes word strings to `flog*`/`Log.*` or exception messages. Benchmark CLI (`AksharBenchmarkCli`) never reads device DBs. |
| 7 | **Incomplete deletion ("zombie" learned words)** | User deletes a word or taps Reset, but it reappears from: (a) pending async write queue, (b) `UserLexiconOverlay` RAM snapshot, (c) `NepaliRomanizedProvider`/`LatinLanguageProvider` Glide cache (currently invalidated only by word *count*!), (d) `HybridTransliterationCoordinator.cache`, or (e) SQLite `-wal`/freelist pages on disk. | Deletion & Reset pipeline executes in strict order: (1) cancel/remove matching keys from pending write queue & volatile staging buffer; (2) atomically publish updated `UserLexiconOverlay` snapshot with incremented `version`; (3) invalidate Glide caches (keyed on `snapshot.version`) and `HybridTransliterationCoordinator.clearCache()`; (4) execute Room `DELETE` with `PRAGMA secure_delete = ON` + `PRAGMA wal_checkpoint(TRUNCATE)` (plus `VACUUM` on full reset). |
| 8 | **Local physical / rooted device extraction** | Attacker with unlocked root/forensic access reads `databases/floris_user_dictionary`. | Credential-Encrypted (CE) storage protected by Android OS File-Based Encryption (FBE) + `isUserUnlocked` Direct Boot guard (`FlorisApplication.kt:104`, `DictionaryManager.kt:237`). Optional application-layer `AndroidKeyStore` AES-256-GCM encryption evaluated in Section 8.5. |
| 9 | **Accidental telemetry / network exfiltration** | Future contributor adds analytics or auto-sync to Akshar Lab. | Strict Offline flavor has zero `INTERNET` permission (CI-verified via merged manifest & `aapt2`, `android.yml:322,354`). Community contributions remain strictly manual web/explicit 6-gate flow (`PRIVACY.md:76-85`). |

---

## 8. Storage Schema & Encryption at Rest

### 8.1 Room Schema (`FlorisUserDictionaryDatabase`, Version `1 → 2`)

Preserve the existing `words` table (`UserDictionary.kt:61-75`, `app/schemas/.../1.json`) unchanged for backwards compatibility with manually added entries, `.clb` import/export, and `UserDictionaryDao`. Add three normalized tables in `MIGRATION_1_2` (with Room KSP exporting `2.json` to `app/schemas/`):

```sql
-- 1. Existing table (UNCHANGED): manual Personal Dictionary & shortcuts
-- words(_id INTEGER PK, word TEXT NOT NULL, frequency INTEGER NOT NULL, locale TEXT, shortcut TEXT)

-- 2. Auto-learned & unified personalized vocabulary (cross-layout Nepali + separate English)
CREATE TABLE IF NOT EXISTS personal_learned_words (
    id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
    normalized_key TEXT NOT NULL,       -- canonical lowercased lookup key
    display_word TEXT NOT NULL,         -- canonical display form (NFC Devanagari / Latin)
    lang TEXT NOT NULL,                 -- 'ne' (all Nepali layouts) or 'en'
    frequency INTEGER NOT NULL DEFAULT 1,      -- bounded 1..1000 (decays for auto-learned)
    confirm_count INTEGER NOT NULL DEFAULT 1,  -- bounded 1..10000
    is_explicit INTEGER NOT NULL DEFAULT 0,    -- 1 = user-pinned/explicit (never auto-evicted), 0 = auto
    last_used_epoch_day INTEGER NOT NULL,      -- coarse day bucket (epochMs / 86_400_000L), no timestamps
    is_blocked INTEGER NOT NULL DEFAULT 0      -- 1 = user-blocked/removed; never suggested or re-learned
);
CREATE UNIQUE INDEX IF NOT EXISTS idx_plw_lang_key
    ON personal_learned_words(lang, normalized_key);
CREATE INDEX IF NOT EXISTS idx_plw_active_rank
    ON personal_learned_words(is_blocked, lang, frequency DESC);

-- 3. Confirmed Romanized-Nepali -> chosen candidate mappings
CREATE TABLE IF NOT EXISTS romanized_preferences (
    id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
    roman_key TEXT NOT NULL,            -- lowercased ASCII input (e.g. 'kathmandu', 'maya', 'reply')
    target_word TEXT NOT NULL,          -- canonical Devanagari or verbatim Latin (e.g. 'काठमाडौँ', 'reply')
    target_is_verbatim INTEGER NOT NULL DEFAULT 0, -- 1 = user prefers verbatim Latin/English
    accept_count INTEGER NOT NULL DEFAULT 1,       -- bounded 1..10000
    reject_count INTEGER NOT NULL DEFAULT 0,       -- bounded 0..1000
    last_used_epoch_day INTEGER NOT NULL
);
CREATE UNIQUE INDEX IF NOT EXISTS idx_rp_pair
    ON romanized_preferences(roman_key, target_word);
CREATE INDEX IF NOT EXISTS idx_rp_roman
    ON romanized_preferences(roman_key);

-- 4. Persisted autocorrection / suggestion rejections
CREATE TABLE IF NOT EXISTS correction_rejections (
    id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
    lang TEXT NOT NULL,                 -- 'ne', 'ne-rom', or 'en'
    raw_key TEXT NOT NULL,              -- normalized typed input
    rejected_word TEXT NOT NULL,        -- canonical rejected suggestion
    reject_count INTEGER NOT NULL DEFAULT 1,       -- bounded 1..1000
    last_used_epoch_day INTEGER NOT NULL
);
CREATE UNIQUE INDEX IF NOT EXISTS idx_cr_pair
    ON correction_rejections(lang, raw_key, rejected_word);
```

**Data minimization verified against spec §5:** Stores **only** normalized word/mapping, language tag (`ne`/`en`), bounded usage/rejection counts, explicit vs. auto flag, blocked flag, and coarse epoch-day recency (`epochMs / 86_400_000L`). Stores **zero** sentences, conversations, chronological timestamps, app package names, raw keystrokes, clipboard text, or credentials.

### 8.2 Size Bounds, Decay, and Eviction

| Table / Scope | Hard Cap | Decay Rule | Eviction Rule |
| :--- | :--- | :--- | :--- |
| `personal_learned_words` (`is_explicit = 0, is_blocked = 0`) | **2,000** (`ne`) + **1,000** (`en`) | Once per 30 days (tracked via `personalization__last_decay_epoch_day` in JetPref, never per keystroke): rows untouched > 30 days multiply `frequency = max(1, (frequency * 0.85).toInt())`. | When over cap, batch-delete 100 lowest `score = frequency * exp(-0.02 * ageDays)` rows strictly among `is_explicit = 0 AND is_blocked = 0`. |
| `personal_learned_words` (`is_explicit = 1`) & `words` table | Soft sanity guard 10,000 | **Never decayed.** | **Never auto-evicted** (per spec §9). |
| `personal_learned_words` (`is_blocked = 1`) | 1,000 | Never decayed | Never auto-evicted unless > 1,000 (oldest blocked row only); explicit unblock removes row. |
| `romanized_preferences` | **1,500** total (max 4 targets per `roman_key`) | Same 30-day decay on `accept_count` if untouched > 90 days (floor 1). | Evict lowest `(accept_count - reject_count) * exp(-0.015 * ageDays)` batch of 100. |
| `correction_rejections` | **500** | None | LRU by `last_used_epoch_day` when > 500. |
| Volatile RAM `PendingCandidateBuffer` | **256** entries | Cleared on incognito, clear-learned, process exit | FIFO/LRU in RAM only. |

Estimated worst-case footprint at full caps: ~3,000 words + 1,500 Romanized prefs + 500 rejections ≈ **350–500 KB on disk** and **< 1.5 MB JVM heap** (including `sortedWordKeys` and `sortedRomanKeys`).

### 8.3 Normalization & Duplicate Prevention
- Every write passes through `PersonalizationNormalizer.canonical(word)`: `trim()` → `DevanagariUnicodeComposer.normalizeDevanagari()` → `DevanagariUnicodeComposer.toPreferredEyelashRa()` → trim orphan leading/trailing `ZWJ`/`ZWNJ`.
- Examples deduplicated into a single row: precomposed nukta `क़` (`U+0958`) == `क` + `़` (`U+0915 U+093C`); misordered combining marks `क` + `ं` + `ि` == `किं`; alternate eyelash-ra `ऱ्` == `र्‍`; English `Kathmandu` / `kathmandu` share `normalized_key = "kathmandu"`.
- `UNIQUE` indices prevent duplicate rows under concurrent retries; upserts merge counts atomically inside a Room transaction.

### 8.4 Database Configuration & Corruption Recovery
- Open `FlorisUserDictionaryDatabase` on `Dispatchers.IO` (never `.allowMainThreadQueries()`), set `PRAGMA secure_delete = ON` in `RoomDatabase.Callback.onOpen`, and enable `JOURNAL_MODE_WRITE_AHEAD_LOGGING`.
- Wrap DB open and all DAO operations in a corruption handler catching `SQLiteDatabaseCorruptException` / `SQLiteFullException` / `SQLiteDiskIOException`:
  1. Log only an error code (zero user words).
  2. Close the Room handle, delete `floris_user_dictionary`, `floris_user_dictionary-wal`, `floris_user_dictionary-shm`, and `floris_user_dictionary-journal`.
  3. Reset `UserLexiconOverlay` to `Snapshot.EMPTY` and invalidate caches.
  4. Recreate an empty DB on next IO write; static transliteration and typing never crash or block.

### 8.5 Encryption at Rest — Honest Evaluation

Audited against `gradle/libs.versions.toml`, `docs/FDROID.md`, and `docs/LICENSING.md` (`minSdk = 26`, universal APK ~14.5 MB, strict F-Droid reproducibility & Apache-2.0 compliance):

| Option | APK Size Delta | New Dependencies / Licensing | Runtime Overhead | Security Gain vs. OS FBE | Risks & Trade-Offs |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **A. SQLCipher (`net.zetetic:sqlcipher-android`)** | **+4.5 to +7.0 MB** (4 ABI native `.so`s) | New native Maven dep (BSD-3-Clause); complicates F-Droid reproducible native builds (`docs/FDROID.md:107`) | Moderate (page-level AES-CBC + PBKDF2 open latency) | Full SQLite page & schema encryption | Disproportionate APK bloat for 350 KB of vocabulary; unnecessary given our tiny bounded dataset. **Not recommended.** |
| **B.1 Encrypted Snapshot File (`AndroidKeyStore` AES-256-GCM)** | **0 KB** | **Zero** (`javax.crypto` + `AndroidKeyStore`, built into API 26+, 100% F-Droid clean) | ~2–5 ms per batched flush on `Dispatchers.IO`; 0 ms during typing | Protects whole blob (zero plaintext SQLite/WAL on disk) | Replaces Room for learned tables (loses Room query/migration ergonomics); requires atomic temp-file swap. |
| **B.2 Room + Column-Level `AndroidKeyStore` AES-256-GCM + Keystore HMAC** | **0 KB** | **Zero** (API 26+ stdlib, 100% F-Droid clean) | < 0.2 ms per batched row on `Dispatchers.IO`; 0 ms during typing (RAM snapshot is plaintext only while unlocked) | Encrypts `display_word` & `target_word` in SQLite; `normalized_key` / `roman_key` stored as keyed HMAC-SHA256 | Breaks SQLite `LIKE 'prefix%'` (acceptable because all prefix lookups happen in RAM `UserLexiconOverlay`); OEM Keystore bugs on some MIUI/Samsung devices can invalidate keys after lockscreen/biometric reset (must handle `AEADBadTagException` / `KeyPermanentlyInvalidatedException` by resetting learned tables gracefully). |
| **C. Android OS FBE (CE Storage) + `PRAGMA secure_delete=ON` + WAL Truncation** | **0 KB** | **Zero** | **Zero** | Full-disk encryption whenever device is locked (mandatory on Android 10+; `isUserUnlocked` Direct Boot guard already active at `FlorisApplication.kt:104`) | Plaintext SQLite readable only if attacker already has unlocked root/shell access to app sandbox. Zero risk of OEM Keystore wipeout. |

**Proportionate recommendation:**
- **Reject SQLCipher** (4.5–7 MB native bloat for ≤ 500 KB of bounded non-credential vocabulary).
- **Ship Option C in PR 1** (`FlorisUserDictionaryDatabase` v2 in CE app-private storage + `PRAGMA secure_delete = ON` + `wal_checkpoint(TRUNCATE)` on delete + zero backup/device-transfer + volatile RAM staging for unconfirmed words), and **present Option B2 (zero-dependency `AndroidKeyStore` AES-256-GCM column encryption) as an owner decision** for PR 1 or PR 2 (see Section 15, Q1). Note that if Option B2 is enabled, `words` (manual entries) should either remain plaintext or migrate carefully so OEM Keystore resets never wipe manually curated personal dictionaries.

---

## 9. Candidate-Ranking Strategy

### 9.1 Layered Ranking Model Mapped to Actual Engine Score Scales

Current score scales verified in `RomanizedNepaliTransliterator.kt` (`frequencyNorm(f) = ln(1 + f) / ln(1001)` at `NepaliCoreLexicon.kt:748`):
- Exact core Nepali alias + `autoExact` (`माया`, freq 700): `4.0 + 1.14 + 1.5 + 0.8 = 7.44`
- Exact core Nepali alias without `autoExact` (`काठमाडौं`, freq 800): `4.0 + 1.16 + 1.5 = 6.66`
- `ARCHITECTURE_A` direct alias rank-0 (`काठमाडौँ`): `6.20`
- Exact AKD lexicon word (`राज`, freq 152, `autoExact`, `fidelity = 1.0`): `4.0 + 0.87 + 0.8 + 0.30 = 5.97`
- Phonetic syllable lattice unseen top-1: `2.40`
- Static Romanized prefix completion (`len >= 3`): `1.0 + 0.8 * freqNorm` = `1.00..1.80`

Proposed 7-layer ranking integration (all personalization adjustments strictly **bounded** so frequency can never hijack unrelated inputs):

1. **Layer 1 — Bypass & Exact Input / Transliteration Relevance:** Bypass tokens (`URL`, email, `@handle`, `#tag`, digits) remain verbatim (`isBypassedToken`, `RomanizedNepaliTransliterator.kt:69-81`). Exact core/AKD matches (`5.5..7.5`) remain the anchor.
2. **Layer 2 — Static Dictionary Candidates:** Bundled `akshar_ne_v1.akd` (136k Nepali) and `akshar_en_v1.tsv` (58k English) scored as today.
3. **Layer 3 — Phonetic & Morphological Candidates:** `NepaliMorphologyEngine`, `NikitInspiredEnhancements` (Arch A), and `PhoneticSyllableLattice` (and optional Arch D `HybridTransliterationCoordinator` neural fallback on low-confidence/OOV).
4. **Layer 4 — Personalized Vocabulary Retrieval & Bounded Boost:**
   - **Exact/phonetic personal match** (`overlay.personalWordsMatchingRoman(lower)`): require `q >= 0.60` for `isExplicit = true`, `q >= 0.78` for `isExplicit = false` (conservative against spurious partial matches). Base score `3.6 * q * q + 1.1 * freqNorm(freq)` (full match `q = 1.0`, `freq = 400` → `4.55`, decisively beating unseen lattice `2.40` while staying below exact core aliases `5.5..7.5` unless confirmed by preference).
   - **NEW: Romanized Personal Prefix Completion** (`overlay.personalWordsWithRomanPrefix(looseKey, limit = 4)`):
     - **Minimum prefix length:** `lower.length >= 3` (Romanized Nepali & English), `prefix.length >= 2` (direct Devanagari).
     - Matches `personalLooseKey.startsWith(queryLooseKey)` and `personalLooseKey.length > queryLooseKey.length`.
     - Score: `1.40 + 0.90 * freqNorm(freq) + boundedUsageBoost(w, cap = 0.65)` → strictly capped in **`1.40..2.95`**.
     - Guarantees a learned compound/name (`साहित्यपोको`) appears cleanly at Rank 2 under an exact shorter word (`साहित्य`, `7.38`) and rises to Rank 1 as soon as the user types past the shorter word (`sahityap`).
   - **Direct Devanagari & English personal words:**
     - `NepaliWordPredictor`: keep `PERSONAL_BOOST` capped at `+0.80` (explicit) / `+0.50` (auto-learned) + `boundedUsageBoost` (`0.0..0.60`).
     - `EnglishWordEngine`: add bounded `wordUsageBoost` (`0.0..0.50`) on prefix completions and personal words; NEVER raise `autoCorrection` eligibility for personal auto-learned words until `confirmCount >= 5`, and NEVER auto-correct away any personal word (`isValidWord == true`).
5. **Layer 5 — Confirmed Romanized-to-Nepali Mappings (`romanized_preferences`):**
   - Lookup `overlay.romanizedPreferences(lower)`:
     - Only active when `netAccepts = acceptCount - rejectCount` satisfies `acceptCount >= 2 && netAccepts >= 1` (single tap only breaks ties within `+0.20`).
     - Bounded boost: `romanPrefBoost = min(1.15, 0.45 + 0.35 * ln(1.0 + netAccepts))` (2 accepts → `+0.83`; 3 accepts → `+0.94`; 5 accepts → `+1.08`; hard cap `+1.15`).
     - If the preferred `target_word` is not yet in `scores` (e.g., an uncommon spelling the user explicitly confirmed for `roman_key`), inject it at `4.6 + romanPrefBoost` (still below unrelated high-confidence switches, never injected if blocked).
   - **Verbatim English preservation & `ARCHITECTURE_A` fix:**
     - Update `RomanizedNepaliTransliterator.kt:360-366`:
       ```kotlin
       val confirmedVerbatimPref = overlay?.prefersVerbatimRoman(lower) == true
       val confirmedNepaliPref = overlay?.prefersNepaliRoman(lower) == true
       val englishFirst = when {
           isNepaliOnlyMode -> false
           confirmedVerbatimPref -> true
           confirmedNepaliPref -> false
           personalEnglish -> true
           curatedEnglish -> !hasExplicitNepaliAlias
           engineEnglish -> !hasExplicitNepaliAlias && !hasExactNepaliReading &&
               !(lower.length <= 3 && hasStrongNepaliLooseMatch)
           else -> false
       }
       ```
     - Also review removing `haha`, `lol`, `omg`, `plz`, `reply`, `vlog` from `DirectNepaliAliasesData.kt` (Section 15, Q3).
6. **Layer 6 — Contextual Relevance:** Existing static bigrams/trigrams/MWEs (`NepaliCoreLexicon`) remain active. Persistent user bigrams are **deferred** per spec §10.
7. **Layer 7 — Bounded Frequency & Rejection Penalties:**
   - Cap `wordUsageBoost` at **`+0.65`** (down from `+0.85` at `UserLexiconOverlay.kt:562`) and combine with `PERSONAL_BOOST` so total personalization boost for an existing lexicon word cannot exceed **`+1.15`** (or **`+1.60`** when combined with a confirmed Romanized mapping).
   - Rejection penalty on `(lower, w)`: 1st rejection sets `noAutoCommit` + `-0.40` score penalty; `k >= 2` rejections applies `-min(2.0, 0.40 * k)`, cleanly demoting rejected suggestions below alternatives.

### 9.2 Worked Examples (Verified Against Bundled Dictionary Frequencies)

| Input | Prior State | Candidate Scores & Final Rank | Explanation |
| :--- | :--- | :--- | :--- |
| **`sahitya`** | User typed/confirmed `साहित्यपोको` (not in `akshar_ne_v1.akd`) 3+ times (`freq = 250`, `usageBoost = 0.45`). | 1. **`साहित्य`** (`7.38`, auto-commit) — core freq `500`, `explicitAlias` + `autoExact` (`4.0 + 1.08 + 1.5 + 0.8`)<br>2. **`साहित्यपोको`** (`2.58`) — personal Romanized prefix (`1.40 + 0.90*0.80 + 0.45`)<br>3. Static prefix completions (`1.0..1.8`)<br>4. `sahitya` (verbatim) | `साहित्य` remains Rank 1 and auto-commits cleanly; `साहित्यपोको` is immediately available as a 1-tap personalized completion at Rank 2. Typing one more letter (`sahityap`) promotes `साहित्यपोको` to **Rank 1**. |
| **`maya`** | Core word `माया` (`LexiconCoreWords.kt:309`, freq `700`, `explicitAlias` + `autoExact`). | 1. **`माया`** (`7.44` base; up to `8.09` with usage boost, auto-commit)<br>2. Alternative readings / `maya` (verbatim) | If a user frequently types `maaya` → `माया` (or prefers an alternative reading for `maya` via 2+ explicit taps), `romanPrefBoost` (`+0.83..+1.15`) locks in their preference without modifying global data. |
| **`kathmandu`** | Core has `काठमाडौं` (freq `800`, `explicitAlias` → **`6.66`**); Arch A `DirectNepaliAliasesData.kt:282` has `काठमाडौँ` (**`6.20`**). User taps `काठमाडौँ` twice. | **Before:** 1. `काठमाडौं` (`6.66`), 2. `काठमाडौँ` (`6.20`)<br>**After 2 explicit taps on `काठमाडौँ`:**<br>1. **`काठमाडौँ`** (`6.20 + 0.83 = 7.03`, auto-commit)<br>2. `काठमाडौं` (`6.66`)<br>3. `kathmandu` (verbatim) | Bounded `+0.83` preference boost crosses the `0.46` gap cleanly for this user alone; global lexicon stays untouched. |
| **`raj`** | AKD has `राज` (`akshar_ne_v1.tsv:9898`, freq `152`, `autoExact`, `fidelity = 1.0` → **`5.97`**) and `राजा` (freq `152` → `~4.9`). | 1. **`राज`** (`5.97`, rising to `~6.42` with usage boost, auto-commit)<br>2. `राजा` (`~4.9`)<br>3. `raj` (verbatim) | If user repeatedly picks `राजा` or verbatim `Raj` for `raj`, 2+ explicit taps flip it cleanly (`राजा` `4.9 + 1.15 = 6.05 > 5.97`, or `confirmedVerbatimPref = true`). |
| **`reply` / `haha`** | Today `DirectNepaliAliasesData.kt:219,436` sets `hasExplicitNepaliAlias = true` (`रिप्लाई` / `हाहा`, `6.20`, auto-commit). | **With `confirmedVerbatimPref` (2 taps on verbatim `reply` / `haha`) or removing English-colliding aliases:**<br>1. **`reply`** (verbatim, `isAutoCommit = false`)<br>2. `रिप्लाई` (`6.20`) | Mixed-language English preservation works even when Arch A is active. |

---

## 10. Learning Rules

### 10.1 Confirmation vs. Accidental Edits, Deletions & Abandoned Compositions

| User Action | Treated As | Effect on Personalization |
| :--- | :--- | :--- |
| Types word (`typedKeystrokeCount > 0`), presses Space / Enter / prose punctuation (`।`, `॥`, `.`, `,`, `?`, `!`, `;`, `:`), then continues typing next word or finishes input without undoing | **Confirmed commit** (delayed confirmation) | Eligible for word frequency update / unknown-word staging (`N = 3`) after privacy gate & `SensitiveTokenFilter`. |
| Explicitly taps a candidate chip in Smartbar (`isAutoCommitted == false`, not clipboard/emoji/shortcut) | **Explicit confirmation** | Immediately counts as confirmed; for Romanized Nepali, also records `(rawTyped, chosenText, isVerbatim)` in `romanized_preferences` (if `chosenText != defaultTop1` or already tracked or `isVerbatim`). |
| Auto-commit on Space/punctuation (`isAutoCommitted == true`), NOT undone before next token | **Confirmed commit (weak)** | Counts toward word usage frequency; **does NOT create a new `romanized_preferences` entry** for the engine's own default choice (prevents reinforcing bad default auto-commits!), though it may reinforce an *already-confirmed* preference. |
| Immediate Backspace undo (`revertLastCommittedCandidate`), Undo chip tap, or immediate Backspace on `phantomSpace.candidateForRevert` | **Rejection** | Cancels `PendingWordCommit`; increments `correction_rejections(lang, rawTyped, rejectedText)` and `romanized_preferences.reject_count` (if present); opens volatile `PendingCorrection(rawTyped, rejectedText)`. |
| User edits reverted word and confirms a different `correctedWord != rejectedText` before moving cursor away | **Deliberate manual correction** | Keeps rejection of `rejectedText`; records confirmation of `correctedWord` (and if Romanized, `(rawTyped, correctedWord)` preference with weight +1). |
| User backspaces entire word, selects & deletes, switches app mid-word, taps cursor elsewhere mid-word, or switches subtype mid-word | **Abandoned composition / accidental edit** | Discards `PendingWordCommit` and `PendingCorrection`; **zero learning**. |
| User long-presses suggestion chip to remove it | **Explicit block** | Persists `is_blocked = 1` (if not in private session) and removes word from active `UserLexiconOverlay` & caches immediately. |

### 10.2 Promotion Thresholds
- **Unknown word via normal typing (Space/punctuation/Enter):** Requires **`N = 3` confirmed commits** in volatile `PendingCandidateBuffer` (at least 2 of which must come from distinct committed words, never counting back-to-back duplicate taps on the same token) before inserting into `personal_learned_words(is_explicit = 0, frequency = 120, confirm_count = 3)`.
- **Unknown word via explicit verbatim chip tap:** Requires **`N = 2` explicit verbatim taps** before promotion (guards against accidental 1-off typo taps while feeling responsive for names/slang).
- **Manual add in Settings (`PersonalizationScreen` / `UserDictionaryScreen`):** Immediate (`N = 1`, `is_explicit = 1`, never auto-evicted).
- **Known static-lexicon word frequency boost:** Promoted to `personal_learned_words` after **`N = 2` confirmed commits** (1st sighting stays in volatile RAM so one-off words never bloat SQLite).
- **Romanized preference (`roman_key -> target_word`):** Stored on 1st explicit tap (`accept_count = 1`, tie-break only `+0.20`), actively outranks competing candidates starting at **`accept_count >= 2`** (`+0.83`, capped at `+1.15`), and requires `accept_count > reject_count`.

---

## 11. Settings and Onboarding Plan

### 11.1 Preferences System & New Keys (`AppPrefs.kt`)

Akshar uses **JetPref DataStore** (`dev.patrickgold.jetpref:jetpref-datastore-model:0.3.0`) in `app/src/main/kotlin/dev/patrickgold/florisboard/app/AppPrefs.kt` (`FlorisPreferenceModel`, file `florisboard-app-prefs.jetpref`). Add `val personalization = Personalization()`:

| Key | Type | Default | Semantics |
| :--- | :--- | :--- | :--- |
| `personalization__consent_state` | `enum PersonalizationConsentState` (`UNDECIDED`, `ACCEPTED`, `DECLINED`) | `UNDECIDED` | Tracks first-time onboarding choice and one-time upgrade notice for existing users. |
| `personalization__enabled` | `Boolean` | **`false`** | Master on-device personalization switch. **Stays OFF for upgrading users until they explicitly choose.** |
| `personalization__learn_new_words` | `Boolean` | `true` | Sub-toggle (active when `enabled == true`): auto-learn new words & usage frequency. |
| `personalization__personalized_suggestions` | `Boolean` | `true` | Sub-toggle (active when `enabled == true`): use learned words & preferences in candidate ranking/completions. Disabling immediately sets learned overlay off during suggestions without deleting stored data. |
| `personalization__learn_romanized_preferences` | `Boolean` | `true` | Sub-toggle (active when `enabled == true`): learn preferred Romanized-to-Nepali mappings. |
| `personalization__last_decay_epoch_day` | `Long` | `0L` | Internal coarse epoch-day marker for 30-day decay job (no user data). |

*Note:* Existing `prefs.dictionary.enableFlorisUserDictionary` (`AppPrefs.kt:227`) and `prefs.dictionary.enableSystemUserDictionary` (`AppPrefs.kt:223`) remain for explicit manual dictionaries; disabling `personalization.personalizedSuggestions` stops auto-learned words and Romanized preferences (and optionally manual dictionary suggestions—see Section 15, Q4).

### 11.2 Onboarding & Existing-User Notice (Zero Silent Activation)
- **New users (`SetupWizard.kt` & `SetupScreen.kt`):** Insert `SetupWizardStep.PERSONALIZATION` between `CHOOSE_LAYOUTS` and `CUSTOMIZE_APPEARANCE` (`SetupWizard.kt:19-41`). Display the clear EN/NE privacy explanation and two equal-weight buttons: **"Enable on-device personalization"** (`consent = ACCEPTED`, `enabled = true`) and **"Keep off for now"** (`consent = DECLINED`, `enabled = false`). Update `WelcomeSetupLayoutTest.kt` step counts/assertions.
- **Existing users upgrading (`isImeSetUp == true` && `consentState == UNDECIDED`):** Personalization remains **OFF** (`enabled = false`). Show a single non-blocking dismissible card on `HomeScreen.kt` (and at the top of `PersonalizationScreen`) introducing on-device personalization with **"Turn on"** (`ACCEPTED`, `enabled = true`) and **"Keep off"** (`DECLINED`, `enabled = false`). Once chosen, the card never reappears.

### 11.3 Screens to Add / Reuse
1. **New `PersonalizationScreen`** (`Routes.Settings.Personalization`, deep link `ui://akshar/settings/personalization` in `Routes.kt`):
   - Linked from **`HomeSections.ALL`** under `Typing` (`HomeSections.kt:80-115` — remember to update `HomeSectionsTest.kt`!) and from **`TypingScreen.kt:200-207`** (replacing the bare `Dictionary` link at the bottom of `TypingScreen`).
   - Layout (covering every item in spec §7):
     - **Privacy summary card** (verbatim spec §7 EN/NE description + Offline/Full edition note).
     - **Master toggle** (`On-device personalization`) + sub-toggles: **Learn new words**, **Personalized suggestions**, **Learn Romanized Nepali preferences**.
     - **Personal dictionary & learned data** group:
       - **Personal dictionary** (opens upgraded `UserDictionaryScreen(FLORIS)` for manual words + shortcuts; supports Add manually, Edit, Delete, Import/Export).
       - **Manage learned words** (new screen `LearnedWordsScreen` or tabbed mode in `UserDictionaryScreen` with tabs: *Learned words* [delete individual / pin to personal dictionary], *Romanized preferences* [`kathmandu → काठमाडौँ`, delete individual], *Blocked words* [unblock individual], plus search filter).
       - **System user dictionary** toggle & manager link (reused from `DictionaryScreen.kt:48-59`).
     - **Privacy & Reset** group:
       - **Incognito mode** (`ListPreference` for `prefs.suggestion.incognitoMode`, reused from `TypingScreen.kt:155-160`).
       - **Clear learned vocabulary** (wipes auto-learned words, Romanized preferences, rejections, and staging buffer; preserves manually added personal dictionary words & shortcuts).
       - **Reset all personalization** (confirmation dialog wiping ALL learned vocabulary, Romanized preferences, rejections, blocked words, AND offering a checkbox to also wipe manual personal dictionary words).
2. **Keep `Routes.Settings.Dictionary` redirecting or aliasing cleanly** so existing deep links (`ui://akshar/settings/dictionary`) never break.

### 11.4 Required EN & NE String Resources

All strings strictly omit em dashes (`\u2014`) to comply with `HomeSectionsTest.kt:267-268` and `WelcomeSetupLayoutTest.kt:300-301`.

| String Key | English (`values/strings.xml`) | Nepali (`values-ne/strings.xml`) |
| :--- | :--- | :--- |
| `akshar__personalization__title` | Personalization | व्यक्तिगत सिकाइ |
| `akshar__home__personalization__summary` | On-device learned words, Romanized preferences, personal dictionary and privacy controls | उपकरणमै शब्द सिकाइ, रोमनाइज्ड प्राथमिकता, व्यक्तिगत शब्दकोश र गोपनीयता नियन्त्रण |
| `akshar__personalization__description` | Akshar can learn your frequently used words and typing preferences to improve suggestions. This information stays on your device and is never sent to Project Akshar. | अक्षरले तपाईंले बारम्बार प्रयोग गर्ने शब्द र लेखन शैली सम्झेर शब्द सुझाव सुधार गर्न सक्छ। यो जानकारी तपाईंको उपकरणमै सुरक्षित रहन्छ र अक्षर परियोजनामा पठाइँदैन। |
| `akshar__personalization__enabled__label` | On-device personalization | उपकरणमै व्यक्तिगत सिकाइ |
| `akshar__personalization__learn_new_words__label` | Learn new words | नयाँ शब्द सिक्नुहोस् |
| `akshar__personalization__learn_new_words__summary` | Gradually remember names, local terms and words you type repeatedly | तपाईंले बारम्बार टाइप गर्ने नाम, स्थानीय शब्द र नयाँ शब्दहरू बिस्तारै सम्झनुहोस् |
| `akshar__personalization__suggestions__label` | Personalized suggestions | व्यक्तिगत शब्द सुझाव |
| `akshar__personalization__suggestions__summary` | Use your personal dictionary and learned words to rank and complete suggestions | सुझाव क्रमबद्ध गर्न र पूरा गर्न तपाईंको व्यक्तिगत शब्दकोश र सिकेका शब्द प्रयोग गर्नुहोस् |
| `akshar__personalization__romanized_prefs__label` | Learn Romanized Nepali preferences | रोमनाइज्ड नेपाली प्राथमिकता सिक्नुहोस् |
| `akshar__personalization__romanized_prefs__summary` | Remember which Nepali spelling you choose for Romanized inputs | रोमनाइज्ड इनपुटका लागि तपाईंले रोज्ने नेपाली हिज्जे सम्झनुहोस् |
| `akshar__personalization__manage_learned__label` | Manage learned words | सिकेका शब्द व्यवस्थापन गर्नुहोस् |
| `akshar__personalization__manage_learned__summary` | View, pin or remove learned words, Romanized preferences and blocked suggestions | सिकेका शब्द, रोमनाइज्ड प्राथमिकता र रोकिएका सुझाव हेर्नुहोस्, सुरक्षित गर्नुहोस् वा हटाउनुहोस् |
| `akshar__personalization__personal_dict__label` | Personal dictionary | व्यक्तिगत शब्दकोश |
| `akshar__personalization__add_word__label` | Add a word manually | म्यानुअल रूपमा शब्द थप्नुहोस् |
| `akshar__personalization__clear_learned__label` | Clear learned vocabulary | सिकेको शब्दभण्डार मेटाउनुहोस् |
| `akshar__personalization__clear_learned__summary` | Remove auto-learned words, Romanized preferences and rejections (keeps manually added words) | स्वतः सिकेका शब्द, रोमनाइज्ड प्राथमिकता र अस्वीकृति मेटाउनुहोस् (म्यानुअल शब्द सुरक्षित रहन्छन्) |
| `akshar__personalization__reset_all__label` | Reset all personalization | सबै व्यक्तिगत सिकाइ रिसेट गर्नुहोस् |
| `akshar__personalization__reset_all__summary` | Delete all learned words, preferences, rejections and blocked suggestions | सबै सिकेका शब्द, प्राथमिकता, अस्वीकृति र रोकिएका सुझाव मेटाउनुहोस् |
| `akshar__setup__personalization__title` | Private on-device learning | उपकरणमै सुरक्षित सिकाइ |
| `akshar__setup__personalization__enable_btn` | Enable on-device learning | उपकरणमै सिकाइ सक्रिय गर्नुहोस् |
| `akshar__setup__personalization__decline_btn` | Keep off for now | अहिले बन्द राख्नुहोस् |

---

## 12. Test Plan Mapped to Spec Section 12

### 12.1 What CI Runs Today (`.github/workflows/android.yml`)
- **Runs in CI on every PR:**
  - `compliance-and-specs` (`android.yml:38-183`): manifest zero-`INTERNET`/zero-`RECORD_AUDIO` check, JSON validation, dictionary/SBOM/F-Droid/wiki checks, `check_docs_impact.py`.
  - `:core:nepali-linguistics:jvmTest` & `:lib:kotlin:test` (`android.yml:226`): all KMP `commonTest` + `jvmTest`.
  - `:core:nepali-linguistics:runBenchmark` + `benchmarks/tools/check_regression.py` (`android.yml:229-283`): Romanized accuracy, English preservation, p95 latency regression gate.
  - `assembleOfflineDebug` & `assembleFullDebug`, `:app:testOfflineDebugUnitTest` & `:app:testFullDebugUnitTest`, `:app:lintVitalOfflineRelease` & `:app:lintVitalFullRelease` (`android.yml:311-320`).
  - Merged-manifest permission check + `aapt2` CycloneDX SBOM compliance (`android.yml:322-395`).
  - `ios-kmp-verify` on `macos-latest` (`android.yml:432-472`): `compileKotlinIosArm64`, `iosSimulatorArm64Test`, XCFramework + Xcode Simulator build.
- **NOT run in CI today:** Android instrumented tests (`:app:connectedOfflineDebugAndroidTest`), Android Macrobenchmarks (`:benchmark`), and physical-device QA.

### 12.2 Spec §12 Requirement → Test Suite Mapping

| Spec §12 Test Requirement | Source Set / Test Class | Runs in CI? |
| :--- | :--- | :--- |
| Learning explicitly confirmed unknown word (`N = 2` verbatim / `N = 1` manual) | KMP `commonTest` (`PersonalizationOverlayAndRankingTest`) + Android JVM (`PersonalizationManagerTest`) | Yes |
| Learning frequently used words (`साहित्यपोको` completed from `sahitya`) | KMP `commonTest` (`PersonalizationOverlayAndRankingTest`) | Yes |
| Remembering preferred Romanized mappings (`kathmandu` → `काठमाडौँ`, `maya` → `माया`, `raj` → `राज`) | KMP `commonTest` (`PersonalizationOverlayAndRankingTest`) + Android JVM (`PersonalizationManagerTest`) | Yes |
| Retrieving learned words after app restart & device restart | Instrumented `androidTest` (`PersonalizationDatabaseInstrumentedTest` — close/reopen Room DB) + Device test (reboot/Direct Boot) | Instrumented: Local/Device; Device reboot: Physical device |
| Cross-layout Nepali vocabulary (Bakaman/Preeti/वर्णमाला/Unicode → Romanized) | KMP `commonTest` + Android JVM (`PersonalizationCrossLayoutTest`) | Yes |
| English vocabulary separation & English preservation (`office`, `reply`, `haha`) | KMP `commonTest` (`RomanizedNepaliTransliteratorTest`, `EnglishWordEngineTest`) | Yes |
| Unicode normalization & duplicate prevention (nukta, combining marks, `ऱ्`/`र्‍`, ZWJ) | KMP `commonTest` (`PersonalizationNormalizerTest`) | Yes |
| Candidate ranking bounds (personal words cannot hijack unrelated inputs) | KMP `commonTest` (`PersonalizationOverlayAndRankingTest`) | Yes |
| Rejected suggestions & deliberate manual correction vs. abandoned edit | KMP `commonTest` + Android JVM (`PersonalizationManagerTest`) | Yes |
| Manual word addition, individual deletion, clear learned, full reset (incl. cache/Glide/hybrid/WAL check) | Android JVM (`PersonalizationManagerTest`) + Instrumented (`PersonalizationDatabaseInstrumentedTest` verifying zero deleted bytes in DB & `-wal`) | JVM: Yes; WAL file check: Instrumented |
| Disabling personalization stops learning & suggestions without breaking static transliteration | Android JVM (`PersonalizationPrivacyGateTest`, `PersonalizationManagerTest`) | Yes |
| Incognito mode (disables BOTH learning & personalized suggestions; static transliteration stays active) | Android JVM (`PersonalizationPrivacyGateTest`, `NlpManagerPrivacyTest`) | Yes |
| Password, visible password, web password, numeric PIN, OTP, payment, email, URL, phone fields | Android JVM (`PersonalizationPrivacyGateTest`, `SensitiveTokenFilterTest`) + Instrumented (`RomanizedSearchInputInstrumentedTest` extension) | JVM: Yes; Real `EditorInfo`: Instrumented |
| `IME_FLAG_NO_PERSONALIZED_LEARNING` (including when `IncognitoMode.FORCE_OFF` is set!) | Android JVM (`PersonalizationPrivacyGateTest`) | Yes |
| Clipboard, pasted text, utilities, emoji, voice, shortcut expansion, surrounding-text exclusion | Android JVM (`PersonalizationNonTypingExclusionTest`) | Yes |
| Database corruption recovery | Instrumented (`PersonalizationDatabaseInstrumentedTest` — corrupt SQLite header on disk & verify clean rebuild) | Instrumented (local/emulator) |
| Concurrent typing, batched persistence & deletion races | KMP `commonTest` (concurrent snapshot CAS) + Instrumented (`PersonalizationDatabaseInstrumentedTest`) | KMP: Yes; Room: Instrumented |
| Backup & device-transfer exclusion (`backup_rules.xml`, `data_extraction_rules.xml`, `AndroidManifest.xml`) | Android JVM (`BackupRulesXmlTest`) | Yes |
| Zero learned vocabulary in logs, crash reports, diagnostics, benchmark artifacts | Android JVM (`PersonalizationPrivacyAuditTest` — static source scan + log sink test) | Yes |
| Strict Offline operation (zero `INTERNET`, zero `RECORD_AUDIO`, identical offline/full behavior) | CI merged-manifest gate (`android.yml:322`) + `:app:testOfflineDebugUnitTest` | Yes |
| Existing Romanized Nepali accuracy & keyboard layout non-regression | KMP `commonTest` + `benchmarks/tools/check_regression.py` (`android.yml:280`) + existing layout tests | Yes |
| Real-world Android validation (Spec §13: real apps, lockscreen/reboot, `FrameTimingMetric`, `bmgr`) | **Physical Android device only** (clearly separated from automated tests) | Device only |

---

## 13. Implementation Plan

### First PR (PR 1 — Safe, Complete MVP)

| Task | Scope & Files to Create / Modify | Rough Size | Acceptance Criteria |
| :--- | :--- | :--- | :--- |
| **1.1 Backup & device-transfer hardening** | Modify `app/src/main/AndroidManifest.xml`, `app/src/main/res/xml/backup_rules.xml`; delete `res/xml-v31/backup_rules.xml`; create `app/src/main/res/xml/data_extraction_rules.xml` & `app/src/test/.../BackupRulesXmlTest.kt`. | XS | `floris_user_dictionary` absent from `fullBackupContent`, `cloud-backup`, and `device-transfer`; `lintVitalOfflineRelease` & `BackupRulesXmlTest` pass. |
| **1.2 Centralized privacy gate & token filter** | Create `core/nepali-linguistics/.../PersonalizationNormalizer.kt`, `SensitiveTokenFilter.kt`; create `app/src/main/.../ime/nlp/PersonalizationPrivacyGate.kt`; fix `NlpManager.kt`, `NepaliRomanizedProvider.kt`, `NepaliDevanagariProvider.kt`, `LatinLanguageProvider.kt`, `GlideTypingManager.kt`, `EmojiSuggestionProvider.kt`. | S | `overlay = null` in incognito, `flagNoPersonalizedLearning` (even with `FORCE_OFF`), password/PIN/OTP/email/URI/numeric/phone; static transliteration unchanged; unit tests pass. |
| **1.3 KMP overlay & bounded ranking upgrade** | Modify `core/nepali-linguistics/.../UserLexiconOverlay.kt`, `RomanizedNepaliTransliterator.kt`, `NepaliWordPredictor.kt`, `NepaliAutocorrectEngine.kt`, `EnglishWordEngine.kt`, `HybridNeuralTransliterator.kt`, `TransliterationCandidate.kt`, (and `DirectNepaliAliasesData.kt` per owner Q3); add KMP tests. | M | `sahitya` completes `साहित्यपोको` at Rank 2; `kathmandu` flips to `काठमाडौँ` after 2 taps; `EnglishWordEngine` uses bounded usage boost; `Snapshot.version` bumps on every change; `ios-kmp-verify` & benchmark regression gate pass with zero regression. |
| **1.4 Room v1 → v2 schema & async DAO** | Modify `app/src/main/.../ime/dictionary/UserDictionary.kt` & `DictionaryManager.kt`; add Room entities/DAOs for `personal_learned_words`, `romanized_preferences`, `correction_rejections`, `MIGRATION_1_2`, `PRAGMA secure_delete = ON`, WAL truncation helper, and corruption recovery; remove `.allowMainThreadQueries()`; export `app/schemas/.../2.json`. | M | Clean v1→v2 migration preserving manual `words`; zero main-thread DB queries; corrupt DB recovers cleanly; WAL truncated on delete. |
| **1.5 `PersonalizationManager` & commit hooks** | Create `app/src/main/.../ime/nlp/PersonalizationManager.kt`; wire into `FlorisApplication.kt`, `EditorInstance.kt` (`typedKeystrokeCount`), `KeyboardManager.kt` (typed commit, candidate accept/revert, manual correction), `NlpManager.kt`, `AksharLinguisticsStore.kt` (fix cross-locale sync, remove RAM bigram persistence, fix Glide cache invalidation). | M | Unknown words promoted at N=3 typed / N=2 explicit verbatim; non-typing inserts excluded; async batched Room writes on `Dispatchers.IO.limitedParallelism(1)`; deletion immediately removes suggestions everywhere; survives app restart. |
| **1.6 Settings, Personalization UI & onboarding** | Modify `AppPrefs.kt`, `Routes.kt`, `HomeSections.kt`, `HomeScreen.kt`, `TypingScreen.kt`, `SetupWizard.kt`, `SetupScreen.kt`, `UserDictionaryScreen.kt`, `values/strings.xml`, `values-ne/strings.xml`; create `PersonalizationScreen.kt` & `LearnedWordsScreen.kt`; update `HomeSectionsTest.kt` & `WelcomeSetupLayoutTest.kt`. | M | New users choose during setup; existing users stay OFF until choosing via one-time Home card; all spec §7 toggles, manual add, individual delete, clear learned, reset all, and EN+NE strings (zero em dashes) implemented. |
| **1.7 Tests, Privacy Policy & Docs** | Add KMP, JVM, and instrumented Room tests mapped in Section 12; update `PRIVACY.md`, `docs/THREAT_MODEL.md`, `README.md`, `website/src/routes/{privacy,features}/+page.svelte`, `fastlane/metadata/`, `store/google-play/README.md`, `wiki/`, `docs/feature-status.json`, `sdk/API_STABILITY.md`, `CHANGELOG.md`. | M | All CI jobs (`compliance-and-specs`, `android-build-and-test`, `ios-kmp-verify`, `website-and-lab-ci`) green. |

### Later PRs (PR 2 & PR 3)

| PR / Task | Scope | Rough Size | Acceptance Criteria |
| :--- | :--- | :--- | :--- |
| **PR 2.1 Optional Keystore encryption at rest** | Zero-dependency `AndroidKeyStore` AES-256-GCM column encryption + HMAC keys for Room personalization tables (if approved in Q1) with OEM key-invalidation fallback. | M | Plaintext learned words absent from SQLite file; survives normal restarts; degrades gracefully if Keystore key invalidated. |
| **PR 2.2 Physical-device profiling & QA** | Extend `AksharTransliterationProfilingTest.kt` / `:benchmark` with 3,000-word personal dictionary latency & RAM measurements + physical device validation checklist (spec §13). | S | Measured p95 keystroke overhead ≤ 0.5 ms, zero main-thread DB stalls, verified across reboot, incognito, password, OTP, and `bmgr`. |
| **PR 3.1 Optional contextual word-pair learning** | Separate opt-in privacy review, bounded persisted bigram table (`user_bigrams`, cap 512), dedicated off-by-default toggle & independent clear control (spec §10). | M | Independently toggleable and clearable; privacy review signed off before merge. |
| **PR 3.2 iOS personalization persistence** | Wire KMP `UserLexiconOverlay` + `SensitiveTokenFilter` persistence into iOS App Group storage (`ios/AksharKeyboard/Sources/AksharLinguisticsBridge.swift`). | M | Android/iOS parity on shared KMP engine; Jetsam memory budget respected. |

---

## 14. Docs and Privacy-Policy Changes Needed

Exact claims in the repository that become untrue or incomplete once persistent opt-in personalization is enabled, and the required updates (accurately separating *data processed locally*, *data stored locally*, *data transmitted externally*, and *optional community contributions*):

| File (`path:line`) | Current Text That Becomes Untrue / Incomplete | Required Update |
| :--- | :--- | :--- |
| `PRIVACY.md:48-51` | `"3. Personal Dictionary & Rejection Learning (Local Room DB + In-Memory Overlay): Words and text-expansion shortcuts you explicitly add remain strictly local. Excluded from Android cloud backup in both res/xml/backup_rules.xml and res/xml-v31/backup_rules.xml..."` | Rewrite to clearly distinguish: (a) local processing (keystrokes processed transiently in RAM), (b) optional opt-in local storage (explicit personal dictionary + learned vocabulary, Romanized preferences, and rejection state stored exclusively in local Room DB when enabled), (c) zero external transmission (and zero `INTERNET` in Offline), (d) optional community contributions (Akshar Lab). Explicitly state exclusion from **both** Android cloud backup and device-to-device transfer (`data_extraction_rules.xml`). |
| `PRIVACY.md:95` | `"You can clear clipboard history, personal dictionary entries, emoji history, or all app data at any time via Settings or Android App Storage."` | Add clearing learned vocabulary, removing individual learned words/preferences, disabling personalization, and full personalization reset in **Settings → Personalization**. |
| `docs/THREAT_MODEL.md:33,94-103` | `Gap 3` still quotes old `backup_rules.xml` as including `floris_user_dictionary` in cloud backup while overlooking `<device-transfer>` in `xml-v31/backup_rules.xml`. | Mark Gap 3 remediated for both `fullBackupContent` and `dataExtractionRules` (`cloud-backup` + `device-transfer`); document `PersonalizationPrivacyGate`, `SensitiveTokenFilter`, volatile staging, `PRAGMA secure_delete`, and WAL truncation. |
| `docs/THREAT_MODEL.md:122-135` | `Gap 6` matrix omits `PHONE`/`NUMBER`/`OTP`/payment nuances for learning and lists `Static dictionary only` for incognito (now enforced after PR 1). | Update matrix to match `PersonalizationPrivacyGate` and note honest limitation on mislabelled plain-text fields. |
| `website/src/routes/privacy/+page.svelte:38-41` | `"Akshar Keyboard never collects, logs, or uploads keystrokes, passwords, OTPs, clipboard history, or personal dictionaries."` | Keep the zero-upload guarantee accurate, and add a concise **On-Device Personalization** card stating that when opted in, learned words and Romanized preferences are stored locally on-device only, never transmitted to Project Akshar, excluded from cloud backup/device transfer, and deletable anytime. |
| `website/src/routes/features/+page.svelte:53-54,105-108` | References `Settings -> Typing -> Dictionary -> Clear learned typing data`. | Update navigation path to `Settings -> Personalization` and describe opt-in on-device word learning and Romanized preference adaptation. |
| `README.md:131` | `"Personal dictionary data is excluded from Android cloud backups, and Settings -> Typing -> Dictionary -> Clear learned typing data wipes local adaptation in one tap."` | Update to mention opt-in on-device personalization, exclusion from both cloud backup and device transfer, and `Settings -> Personalization`. |
| `fastlane/metadata/android/en-US/full_description.txt:9,13` & `ne-NP/full_description.txt:9` | Mentions `"personal dictionary management"` and `"local data excluded from cloud backups"`. | Clarify optional on-device personalization (opt-in, stays on device, excluded from cloud backup and device transfer). |
| `store/google-play/README.md` | No Google Play Data Safety guidance currently recorded. | Add a brief **Data Safety disclosure note**: under Google Play's Data Safety policy, purely on-device personalization that is never transmitted off-device is **not "collected"** and **not "shared"**; still maintain accurate disclosure in `PRIVACY.md` and store copy. (`scripts/brand/generate_play_assets.py:130,139` already accurately reads `"Learning stays on the device"` / `"सिकाइ फोनमै रहन्छ"`.) |
| `wiki/Offline-Privacy.md:65-67`, `wiki/Offline-Privacy-ne.md:60-61`, `wiki/Features.md:46,77`, `wiki/Getting-Started.md:97`, `wiki/Troubleshooting.md:41,72`, `wiki/Architecture.md:55`, `docs/feature-status.json:126` | Describe `floris_user_dictionary` as excluded from cloud backup only (missing device transfer), describe learning as in-memory / `Settings → Dictionary`. | Update hand-authored wiki pages + `docs/feature-status.json` (and re-run `scripts/wiki/generate.py` + `scripts/wiki/validate.py` in PR 1 so `check_docs_impact.py` passes). |
| `sdk/API_STABILITY.md:111-116` | Lists `# akshar-user-lexicon v1` record kinds as `word`, `shortcut`, `blocked`, `rejection` (already missing `bigram`/`usage`, and will add `roman_pref`). | Document additive `# akshar-user-lexicon v1` record kinds and note forward-compatible skipping of unknown lines. |

---

## 15. Open Questions for the Owner

1. **Encryption at rest in PR 1 vs. PR 2:** Is Android OS File-Based Encryption (CE storage, `isUserUnlocked` Direct Boot guard) + `PRAGMA secure_delete = ON` + `wal_checkpoint(TRUNCATE)` + full backup/device-transfer exclusion sufficient for PR 1, or should we include zero-dependency `AndroidKeyStore` AES-256-GCM column encryption (Option B2) in PR 1 despite the small OEM Keystore-invalidation risk on lockscreen changes?
2. **Pre-promotion staging across app restarts (`N = 3` threshold):** Should unconfirmed occurrences 1 and 2 of an unknown word live **strictly in volatile RAM** (maximally private: a one-off mislabelled secret never touches disk, but learning a rare word requires 3 uses within one IME process lifetime), or use a persisted **keyed-HMAC counter table** (survives restarts across days without storing plaintext until confirmed 3 times)?
3. **English-colliding `ARCHITECTURE_A` aliases (`haha`, `lol`, `omg`, `plz`, `reply`, `vlog`):** Should PR 1 remove these 6 English-colliding entries from `DirectNepaliAliasesData.kt` globally (matching `office`/`meeting`), or keep them as Devanagari defaults and let per-user Romanized personalization flip them to English once a user chooses verbatim twice?
4. **Disabling "Personalized suggestions" and manual/system dictionaries:** When a user turns off **Personalized suggestions**, should it suppress *only* auto-learned vocabulary and Romanized preferences (keeping explicitly added Personal Dictionary entries active via `enableFlorisUserDictionary`), or suppress *all* personal dictionary + System User Dictionary suggestions at once?
5. **Existing-user opt-in prompt placement:** Confirm keeping personalization **OFF by default** for upgrading users with a one-time dismissible card on Settings Home (plus an onboarding step in `SetupWizard` for new users), rather than showing any prompt inside the keyboard Smartbar itself.
6. **Persistent contextual word-pair (bigram) learning (spec §10):** Confirm stopping in-memory `recordCommittedBigram()` calls in PR 1 (keeping v1 strictly single-word frequencies + Romanized preferences) and deferring persistent bigram learning to a separate opt-in privacy review in PR 3.
