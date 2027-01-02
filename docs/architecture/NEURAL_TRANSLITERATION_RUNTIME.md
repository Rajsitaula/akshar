# Neural transliteration runtime

Status on 2026-12-25: **part of every edition and build type, on by default, for v0.9.0-alpha.1; never run
on an Android device** (the owner waived device testing for this release). This page records the runtime
decision, the files that are bundled, the lifecycle of the model inside the keyboard, what happens when
the model cannot be used, what is guaranteed per edition, and what is still to be measured on Android.

Every statement below says how it was established: **tested here** (compiled and run on the development
machine, a Raspberry Pi 5, on a desktop JVM), **type-checked here**, **CI only** (first proven by the
Android build in CI), or `NOT_MEASURED`. Nothing on this page was measured on an Android device. A number
from the Raspberry Pi is a desktop number and says nothing about a phone.

## 1. What it is

Romanized Nepali typing has a rule-based engine (`RomanizedNepaliTransliterator` in
`core/nepali-linguistics`). It answers at once and stays the immediate candidate generator and the
fallback in every build. Every build of every edition (Strict Offline, Offline Complete and Full) also
carries TransliterationLM `v11` (upstream's `standard` profile), a character-level encoder and decoder by Nikit Hamal (MIT). After the rule row is shown, the
core's neural-primary ranker (`NeuralPrimaryCoordinator`; design, weights and accuracy in
[NEURAL_PRIMARY_RANKING.md](NEURAL_PRIMARY_RANKING.md)) builds the row from the model's spellings, the
model's scores of the rule engine's candidates and the lexicon, and that row replaces the rule row. The
rule row stays whenever the model is not asked, is absent, fails or is overtaken by the next key.

The model is asked one Romanized word at a time (2 to 32 letters `a` to `z`). It never sees the sentence,
the field or anything else: the previous words are evidence for the ranker, not input of the model. It runs on the device, in the keyboard's own process. No build of any edition
has the `INTERNET` permission, and the model path contains no network code.

## 2. Decision record

| Question | Decision | Basis |
| --- | --- | --- |
| Runtime | **ONNX Runtime 1.22.0** (`com.microsoft.onnxruntime:onnxruntime-android`), the version the voice editions already link | Owner decisions of 2026-12-25 ("ONNX Runtime 1.22.0 as the initial runtime", then "Retain ONNX Runtime 1.22.0 for this release."). It runs upstream's published files unchanged, and its answers are upstream's answers (section 10). |
| Default profile | **`v11`**, upstream's `standard` profile | Owner decision of 2027-01-02, after comparison on development words ([NEURAL_PRIMARY_RANKING.md](NEURAL_PRIMARY_RANKING.md)). It replaces `v8_compact`, the default from v0.9.0-alpha.1 to alpha.7: same architecture, layout, symbol tables and file sizes, other weights. Measurements below that name `v8_compact` were made with that model. |
| How many profiles in an APK | **One** | Owner decision of 2026-12-25: "Do not bundle multiple model profiles unnecessarily." What a change of profile touches today is listed in section 9. |
| Where the model files live | In the repository, as plain git blobs, next to their licence | Owner decision of 2026-12-25. CI does not download anything. |
| How a build gets them | Always: the main source set adds the model folder, every flavor links the runtime | Owner decision 11 of 2026-12-25 (neural transliteration in every edition by default). The earlier build property `-Pakshar.neural=true` is removed, not kept as an escape hatch: a second kind of build that nobody builds or tests would drift. The user's switch is the way to type without the model (section 5). |
| Alternative: the Rust engine inside `libfl_native.so` | **Not in this release** (owner decision of 2026-12-25: "Do not introduce Rust inference into this release."). The desktop measurements are kept as research in section 10 | It would add no second native library to Strict Offline and it needs far less memory, but it needs a converted weight file and its candidate lists differ from ONNX Runtime's on the int8 files. The owner: "Different candidate lists do not automatically mean worse linguistic accuracy"; a comparison of accuracy, recall and resources under equivalent conditions is future work and does not block this release. |
| One runtime per edition | ONNX Runtime in all three | Offline Complete and Full already link it for Shrota. Strict Offline links it too, and there it runs the transliteration model and nothing else. It is the prebuilt library from Maven Central; what that means for an official F-Droid build is in section 9. |
| Memory arena of the runtime | **ONNX Runtime's default (on)** | Tried without it (`SessionOptions.setCPUArenaAllocator(false)`): the candidates and scores stay exact, but no memory gain could be shown on the desktop and the run was slower, so the configuration of every other measurement is kept (section 10). |

The app code does not depend on the runtime. `org.akshar.linguistics.neural.Seq2SeqStepRuntime` is the
seam: `OrtSeq2SeqRuntime` (main source set, like the rest of `ime/nlp/nepali/neural`) implements it with
ONNX Runtime. A second runtime is one more implementation of that interface.

## 3. Bundled files

<!-- AKSHAR:TRANSLIT-MODEL:START id="files" -->
`app/src/neuralModel/assets/ime/translit/tlm-v11/` holds five files, all exactly as upstream publishes them (Changes: none), from <https://huggingface.co/NikitHamal/transliteration-lm> at revision `1bf1b137b6524d692fb4fc68e189fd3aa93b995a` (2027-01-02T13:07:13Z), checked on 2027-01-02.

| Role | File | Upstream path | Licence | Bytes | SHA-256 | Source of the checksum |
| --- | --- | --- | --- | --- | --- | --- |
| Encoder | `encoder.int8.onnx` | `standard/encoder.int8.onnx` | MIT | 3,910,940 | `1c620efc0ce517beb4a82530cfa665a48be46aedef2882dff0db29f00eb0a949` | LFS metadata of the revision |
| Decoder | `decoder.int8.onnx` | `standard/decoder.int8.onnx` | MIT | 2,684,506 | `d7043462e11ba6b6d0c681b81b929536871c21c973aade741b17e7df95ac876e` | LFS metadata of the revision |
| Symbol tables | `vocab.json` | `standard/vocab.json` | MIT | 732 | `3807453c8ae5968fdb6af2825db1759692d81767e352419ae7679d2c6636af24` | computed; git blob id matches the revision |
| Model settings | `config.json` | `standard/config.json` | MIT | 5,738 | `85c2ef4d3f7339add83fa31689631af25634f59713e19a346ebd4d8850051532` | computed; git blob id matches the revision |
| Upstream licence text | `LICENSE` | `LICENSE` | MIT | 1,068 | `428ea913b32bb7f1f3b9a3b75cd3125004b2831475bfe2883b4df13cb399ab1f` | computed; git blob id matches the revision |

Upstream's SHA256SUMS.txt at the pinned revision lists the four files of this profile, and its values equal the ones here. It does not list LICENSE; that SHA-256 is Akshar's own, computed over the downloaded bytes. The Hugging Face LFS metadata of the revision states the same SHA-256 for the two model files, and the git blob ids of the three small files equal the ones the file listing of the revision states.

The file listing, the model card and upstream's checksum list of that revision are kept in `tools/provenance/evidence/transliteration-lm/`. To reproduce the files: `python3 tools/provenance/translit_model.py --fetch <empty folder>`.

Training data of the model: not stated by upstream (not verified). The model card and the repositories do not say what the weights were trained on, and Akshar has not established it. The author told the project on 2027-01-02 that no text of the Nepalipi benchmark was used, and showed it the training scripts of v11, which drop every word of that benchmark from the training pairs. Akshar has read those scripts and has not repeated the training; what the earlier model that v11 was trained from had seen is not known.
<!-- AKSHAR:TRANSLIT-MODEL:END id="files" -->

From `config.json` the app reads `max_src`, `rev`, `d` and `cfg.h` and nothing else. The blocks `keep`,
`suffixes`, `join` and `hybrid` are upstream's own ranking settings and name upstream resources that Akshar
does not bundle; they are ignored.

`TransliterationModelPack` lists the five files with their digests and sizes. Before the first load the
app reads each file from the APK, compares size and SHA-256 with those constants, and refuses the whole
pack on any difference (`NeuralModelFiles.lookUp`; tested here with a stand-in pack). A missing file, an
unexpected size and a wrong digest are told apart in the status line of the developer tools.

### Upstream files that are not bundled

<!-- AKSHAR:TRANSLIT-MODEL:START id="not-bundled" -->
| Upstream file | Why Akshar does not bundle it |
| --- | --- |
| lex_ne.tsv, lex_hi.tsv | Not cleared: origin and rights of the lexicons are not established (upstream's commit message calls them Reddit-mined). Never bundled; the packaging guard forbids them by name. |
| subword_lm.tsv | Not cleared: derived counts of unknown origin. Never bundled; forbidden by name. |
| freq_ne.bin | Not cleared: a spelling frequency table counted from web-crawled text. Never bundled; forbidden by name. |
| byakaran-v0.1 | The author's grammar and spelling model (44 MB). Not part of any package. |
| ctx_vocab.txt, ctx.int8.onnx, ctx.q8_0.gguf | Not cleared: sentence-context scorer and its word list, origin not established. Never bundled; forbidden by name. |
| direct_ne.tsv | Upstream's alias table. Not bundled as a file; forbidden by name. (An earlier, filtered subset lives in Akshar's code under MIT, see THIRD_PARTY_NOTICES.md.) |
| model.q8_0.gguf | GGUF copy of the same model. Not used by Akshar. |
| lite and the files at the top level | Other profiles. Only the default profile is bundled; the others are measured on a desktop machine and are not part of any package. |
| SHA256SUMS.txt | Upstream's checksum list; a copy is kept as evidence, not as an asset. |
<!-- AKSHAR:TRANSLIT-MODEL:END id="not-bundled" -->

`docs/ASSET_PROVENANCE.json` forbids these names in every asset folder (`forbidden_asset_globs`), so
`:app:verifyPackagedAssets` stops a build that contains one, and `tools/provenance/translit_model.py
--check` fails when one is tracked under an asset folder.

### Checks

| Check | What it proves | Where it runs |
| --- | --- | --- |
| `python3 -B tools/provenance/translit_model.py --check` | Record, bundled bytes, saved upstream listing, notices, in-app library entry, licence entry, About credit, `TransliterationModelPack` constants, Gradle file list and the `.gitattributes` rule agree; nothing else is in the model folder | Here and in CI |
| `python3 -B tools/provenance/sync.py --check` | `NOTICE` and its copy in the APK hold the model's section | Here and in CI |
| `:app:verifyPackagedAssets` (`scripts/ci/packaged_assets.py`) | Every packaged asset is recorded; the model is complete (licence text included) and byte-identical; no forbidden name | CI only |
| `tools/sbom/validate_compliance.py` | Source files match the record; every APK of every edition contains all five recorded files, byte for byte, and no other file in the model folder; every APK holds both ONNX Runtime libraries for each ARM ABI it is built for | Source check here and in CI; APK check CI only |
| `NeuralModelFilesTest` | The committed files are the pinned ones and parse to the expected shape (`max_src` 34, width 256, 8 heads, 29 source symbols) | JVM unit test |

### Reference answers of the parity self-test (debug builds only)

A debug build carries one more file, which is not part of the model and not from
upstream: `assets/ime/translit-selftest/parity.v1.json` (45,107 bytes, source
`app/src/neuralSelfTest/assets/`). It holds 40 Romanized test words and what the bundled model files
answered for each of them under the reference implementation: token ids, the 79 log-probabilities of the
first decoder step, the five beam candidates with their scores, and the teacher-forced scores of those
candidates. The developer tools compare the device's answers with it (section 8).

| | |
| --- | --- |
| Record | group `transliteration-parity-selftest` of `docs/ASSET_PROVENANCE.json` (`file_record`: size, SHA-256, schema, number of vectors); Apache-2.0, Akshar's own file |
| Words | 40 of the 284 inputs of the transliteration parity study, evenly spaced over its groups (everyday words, inflected forms, colloquial spellings, names, places, foreign words, edge cases). Written by hand for that study; none comes from a benchmark, an evaluation set or a corpus |
| Answers | the unmodified upstream JavaScript class, model alone, ONNX Runtime node 1.22.0, one thread, linux arm64 (Raspberry Pi 5, desktop); reference file SHA-256 `7baaecee48ae055532b3c5cde129293bef89a2e6fb9f2f41073d4a77a0d39747` |
| Written by | `python3 tools/translit-parity/make_selftest_vectors.py <reference folder>`; the file names the encoder and decoder SHA-256 it belongs to |
| Packaged by | the `debug` source set of every edition (`app/build.gradle.kts`). No release build holds it; the Play bundle workflow refuses a bundle that does |
| Guards | `translit_model.py --check`: bytes equal the record, the answers belong to the recorded model files, the folder is not the model's, the build adds it in the debug source set and nowhere else. The packaging guard compares the bytes in the tree and in every APK. `validate_compliance.py` refuses an APK that holds the file without the complete model, with other bytes, or with an unrecorded neighbour. The SBOM lists it exactly when the APK holds it |

## 4. Builds

There is one kind of build. Every edition and build type carries the five model files of section 3 and
ONNX Runtime for the ARM ABIs; the separate "Akshar Debug Neural" build, its application ID
`org.projectakshar.keyboard.debug.neural` and the property that made it are gone.

| | Debug | Release |
| --- | --- | --- |
| Gradle | `assembleOfflineDebug`, `assembleVoiceDebug`, `assembleFullDebug` | `assembleOfflineRelease`, `assembleVoiceRelease`, `assembleFullRelease`, the Play bundles |
| Application ID | `org.projectakshar.keyboard.debug` | `org.projectakshar.keyboard` |
| Name on the device | Akshar Debug | Akshar |
| Model files | the five files of section 3 | the five files of section 3 |
| ONNX Runtime | `arm64-v8a`, `armeabi-v7a` | `arm64-v8a`, `armeabi-v7a` |
| Reference answers of the parity self-test | `ime/translit-selftest/parity.v1.json` | none |
| Neural transliteration | on by default; switch in Settings, Typing | on by default; switch in Settings, Typing |
| Developer tools for the model (status, report, self-test, log) | Devtools | Devtools, when the user has enabled them |

The Strict Offline edition has no `INTERNET`, no `RECORD_AUDIO` and no voice assets, as before; its ONNX
Runtime is linked for transliteration only. `-Pakshar.voice.x86=true` keeps the x86 libraries of the
runtime for emulator work; without it an x86 device has no runtime and types with the rule engine
(section 5, "When the model cannot be used"). All of this section is **CI only**: there is no Gradle and
no Android SDK on the development machine, and no release variant had been built with the model before
this change.

## 5. Lifecycle

`NeuralTransliterationController` owns the model. It is plain Kotlin without Android types, so the JVM
tests drive it with a fake runtime (tested here; see section 12).

- **One worker thread** (`akshar-neural`, a daemon just below normal priority) loads the model, runs every
  beam search and every scoring pass, runs the ranker's second stage around them and releases the model. Nothing of this runs on the main thread or on the coroutine pool.
- **Lazy**: nothing is opened until the first Romanized Nepali word that qualifies, or until warm-up.
- **Warm-up**: when the Romanized provider is preloaded and the switch is on, the worker loads the model
  and runs one short word so that the first real word does not pay for session creation.
- **One session pair**, created once and reused. ONNX Runtime is configured with one intra-op and one
  inter-op thread, so it never competes with Shrota's recognition threads for more than one core.
- **Verification before load**: section 3.
- **Bounded memory**: the ranker remembers at most 512 finished rows (the core's default,
  `NeuralRankingConfig.maxCacheEntries`), keyed by the word, the two words before it, the row length and
  the mode. It is in memory only, is never used in a private session or while the user's own words could
  change the row, and is emptied when the input session ends (section 7). The controller's older `beam()`
  call with its memory of 256 plain beams stays in the code for this release: nothing on the typing path
  calls it, and `endSession()` empties that memory as well.
- **Cancellation**: each new suggestion request takes a new generation. A queued request of an older
  generation is dropped before it starts; a running beam search or scoring pass checks the generation at
  every decoder step and stops, and the ranker checks it again between its steps.
- **Release**: after 120 s without a request; on `onTrimMemory` at `RUNNING_CRITICAL` and from
  `BACKGROUND` upwards; on `onLowMemory`; when the switch is turned off. `RUNNING_LOW` clears the beam cache
  only. `UI_HIDDEN` does nothing, so hiding the keyboard does not cost a reload.
- **Recovery**: after a release the next qualifying word loads the model again. Every way the model can
  fail ends in the same place, the rule row: see the next subsection.

### When the model cannot be used

The model is in every build and nothing of it has run on a phone, so a failure has to be invisible: the
keyboard behaves exactly as with the switch off, does not crash, shows no message, and the developer
tools name the reason (Devtools, "Model status": `state: unavailable: <reason> (<detail>)`; the detail
names files, sizes and exception classes, never typed text). "Given up" below means: for the rest of the
process the provider sees `isUsable == false` and calls the rule engine itself.

| What happens | Reason in the developer tools | Result |
| --- | --- | --- |
| The device has no runtime library (x86, x86_64) | `NO_RUNTIME` | given up at the first word, without reading a file |
| The runtime library cannot be linked or initialised (`LinkageError`, `UnsupportedOperationException`) | `NO_RUNTIME` | given up |
| No model file in the package, or its assets cannot be opened | `NOT_BUNDLED` | given up |
| Some model files are there and others are missing or unreadable | `INCOMPLETE` | given up |
| A file has another size or another SHA-256 than the pinned one (changed, cut short, empty) | `CHECKSUM_MISMATCH` | given up; the pack is refused as a whole, nothing of it is loaded |
| The settings or the symbol tables do not parse, the runtime refuses a graph, memory runs out while loading | `LOAD_FAILED` | tried once more at the next word, then given up |
| An inference throws | `LOAD_FAILED`, detail "inference failed: ..." | that word keeps the rule row and the model is closed; the next word loads it again; after three such failures in a process: given up |
| The ranker around the model throws (stage 1, stage 2, building the ranker, the word for Space) | `RANKER_FAILED`, detail "ranker failed (<step>): ..." | that word gets the rule engine's row as with the switch off; after three such failures in a process: model released, given up |
| The process died during a load or during the first word after a load, twice in a row | `UNSTABLE` | the model is not loaded again until the app is updated or the user switches the setting off and on |

How each line is enforced:

- **Loading never throws.** `NeuralModelLoader.load` and `open` turn every `Throwable` of reading,
  checking, parsing and session creation into one of the reasons above (`NeuralModelLoaderTest`: every
  line of the table down to `LOAD_FAILED`, for each of the five files where a file is concerned, among
  them a changed byte, a file cut short, an `IOException`, an `OutOfMemoryError` and four kinds of link
  failure; for every one of them the row the keyboard shows is compared with the rule engine's own
  row).
- **The ranker is fenced.** Every call of the provider into the ranker runs inside
  `NeuralTransliterationController.guarded`: anything it throws is counted, and the caller falls through
  to the rule-engine call that the switch-off path uses. Coroutine cancellation is passed on, as it
  must be. A listener of the developer tools that throws cannot disturb the model either.
- **A native crash cannot be caught, so it is remembered.** If the runtime's native code kills the
  process, no `catch` runs. `NeuralStartGuard` therefore writes four numbers (format, app version code,
  starts that did not finish, one flag) to `noBackupFilesDir/neural/neural-transliteration-start-guard`
  before the model is loaded, and clears the flag after the first word was answered. A start that an
  earlier process left open counts as unfinished; after two in a row the model is refused with
  `UNSTABLE` and the keyboard types with the rule engine, so a phone whose processor or system build
  the runtime cannot handle gets at most two crashes of the keyboard, not a crash at every word. The
  file holds no input, is not backed up, and is reset by an app update, by one finished start, and when
  the user switches the setting off (and on again). The cost: a process that the system kills for
  another reason exactly between a load and its first answer counts as well; two such coincidences in a
  row switch the model off until one of the resets.
- **What stays uncovered.** A native crash in a later inference, after the first word of a load was
  answered, is not counted by anything: the keyboard process restarts, the next word loads the model
  again. It cannot be caught in the process and has not been observed on the desktop; whether it exists
  on a phone can only be seen on a phone.

### Typing flow and the ranker

`NepaliRomanizedProvider.suggestStaged`, for a Romanized word while the switch is on and the model has not
been given up:

1. **Stage 1, at once**, on the suggestion coroutine: `NeuralPrimaryCoordinator.stage1Immediate`. It
   returns the rule row, or the row the ranker remembers for exactly this word and context, and says
   whether the model is to be asked. This row is shown.
2. **Stage 2, on the worker thread**, only when stage 1 asks for it, the word is something the model
   reads (`NeuralWordPolicy`) and the request has a token: `NeuralPrimaryCoordinator.stage2Refine` inside
   `NeuralTransliterationController.refine`, with the request's generation as `cancelGen`. The ranker
   asks the model for five spellings, runs the rule engine once more and deeper, lets the model score the
   rule engine's candidates, and ranks.
3. The ranked row replaces the shown one only through the guard of section 6.

Whether the model is asked for a word is the ranker's decision alone: the provider follows
`Stage1Result.shouldRunNeural` and has no list of its own of words to keep from the model. The ranker
keeps a token the rule engine passes through unchanged, a shortcut of the user's dictionary and a word
of one letter. The keyboard adds two limits of its own: no row at all in a password, e-mail or non-text
field (section 7), and nothing is given to the model that is not 2 to 32 letters `a` to `z`
(`NeuralWordPolicy`).

**English words.** A word the rule engine reads as English keeps the typed word in the first cell; that
is the rule engine's decision and the ranker does not change it. With the ranker's default
(`refineEnglishRows = true`) the model is asked for such a word as well, and its best Devanagari
candidates fill the cells behind the typed word, so every English word costs one model call too. The
keyboard holds the first cell on its own account as well (`NeuralPrimaryRows.verdict`): a ranked row
whose first cell differs from a typed word that stage 1 put first is not shown, whatever the ranker
returned, and the diagnostics record it with the outcome `refused-first-cell`. The one exception is the
experiment with proper names below, whose purpose is to let the Devanagari spelling lead.

With the **switch off**, or once the model was given up for the process, the provider calls
`RomanizedNepaliTransliterator.transliterate` exactly as it did before the model existed. The ranker is
not asked at all.

What the Android side adds around the core's ranker (`NeuralPrimaryRows`, `controller.rankingEngine`):

- **The model behind the controller.** The ranker receives a `NeuralFallbackEngine` whose calls go to the
  controller's one model: loading with verification and retry, the failure count, the timings of the
  device report. An exception of the runtime never reaches the ranker: it gets an empty answer, keeps the
  rule row, and the controller closes the model as after any failed inference.
- **One call ends a session for both.** `NeuralTransliterationController.endSession` (section 7) calls
  `NeuralPrimaryCoordinator.endSession()`; a memory signal and a release clear the ranker's rows together
  with the model.
- **A row stored late is forgotten again.** The ranker checks that its request is current and stores its
  row afterwards, in two steps. If the session ends between them, the controller notices that it ended
  while the work ran and clears the ranker's rows once more before it returns
  (`NeuralTransliterationControllerTest`: "a row stored by work that was running while the session ended
  is forgotten again").
- **Space** (`resolveAutoCommitCandidateSync`, used when Space arrives before a row exists) asks stage 1
  only, with the row length of the last suggestion request, and never runs the model.

**Ranking settings.** The core's defaults (`NeuralRankingConfig.DEFAULT`), unchanged; none is a user
setting. One experiment is exposed in the developer tools, **off by default**: "Experiment: transliterate
English proper names" (`NeuralRankingConfig.softProperNouns`, owner-approved as an experiment). With it a
lower-case word that is English only as a name (`boston` because of `Boston`) is also given to the model
and its Devanagari spelling leads when the model is confident; every other English word stays English.
Switching it builds a new ranker with an empty memory. The diagnostics and the status line name the
ranker (`neural-primary`, or `neural-primary+soft-proper-nouns` with the experiment).

## 6. A late result never overwrites anything newer

Owner requirement of 2026-12-25: "Ensure asynchronous neural results cannot overwrite newer input,
committed text or manually selected candidates."

The rule row is published first. The ranked row may replace it only while **all** of these hold, checked
under one lock at the moment of replacing (`NeuralRowGuard.replaceIfCurrent` inside `NlpManager`):

1. no newer suggestion request was started (any key, deletion, cursor move or field change starts one or
   clears the row);
2. the word was not committed (Space, Enter, punctuation and a tap on a candidate all pass through
   `KeyboardManager.commitCandidate`, which closes the row before it commits);
3. the row was not replaced by another producer (a glide result, a manual candidate list);
4. the same subtype is still active.

`NeuralLateResultTest` has one case for each: newer input while the model runs and after it finished,
commit while it runs and after it finished, cursor move, field change, cleared row, picked candidate,
glide row, and a clean next word.

The first cell of an English row never changes after it was shown (section 5, "English words"), so for
those words a late answer can only change the cells behind the typed word.

One consequence is deliberate and is the owner's to judge on a device: Space commits what the row shows
at that moment, so a fast typist gets the rule engine's first candidate and a slower one the ranker's
first candidate. How often the first candidate changes is recorded by the diagnostics (`topChanged`).

## 7. Privacy

The owner's requirements for private sessions (2026-12-25), and where each is enforced. The core's ranker
states the same contract for its callers (private session: the model is asked, the row memory is neither
read nor written; password field: the model is never asked; the platform must call `endSession()` when an
input session ends), and the keyboard maps onto it as the table says:

| Requirement | How |
| --- | --- |
| "No neural inference in password fields." | The provider returns before the ranker is asked at all (`AksharInputPolicy.isPasswordField`), so the core's `isSensitiveField` is never needed; `NeuralPrimaryRowsTest` shows that the core refuses the model there as well. The same early return covers e-mail fields and fields that are not text (numbers, phone numbers, dates): no row and no model there either. |
| Neural inference in incognito and no-learning fields | The model runs, on the same thread and with the same limits. |
| "No persistent caching." | Nothing of the model is ever written to storage, in any session. In a private session the ranker's row memory is neither read nor written (`isPrivateSession = true` in both stages; `NeuralPrimaryRowsTest`: "a private session asks the model and neither stores a row nor reads a stored one"). |
| "No personalization or learning." | The model does not learn; it has fixed weights. The personal overlay and the learning of the rule engine stay under `PersonalizationPrivacyGate`, unchanged. |
| "No diagnostic logging." | `TransliterationDiagnostics.mayRecord` refuses a private session whatever the switch says. A private request does not even add a duration to the device report (section 8). |
| "No storage of user input." | The only place typed letters ever go is the diagnostics log, and that is refused as above. |
| "Clear temporary input-derived state when the session ends." | `NlpManager.onInputSessionEnded`, called when the field is left (`onFinishInput`), when the keyboard is hidden (`onFinishInputView`, `onWindowHidden`) and when incognito is switched on or off. First, and whatever the neural setting is, `AksharLinguisticsStore.endInputSession()` empties the lexicon's in-memory table of word analyses (`NepaliCoreLexicon.clearRecognitionCache()`, which reaches the built-in lexicon the engines used before the dictionary was loaded): the rule-based engine fills that table too, so it is emptied on the path where the switch is off or the model was given up as well, and once more when the last suggestion job of the session has finished, because a lookup in progress can store one answer just after the first emptying (`AksharInputSessionEndTest`). Then the row guard is closed (a late answer can no longer replace a row), and `NeuralTransliteration.endSession` reaches `NeuralTransliterationController.endSession`, which stops the pending request and calls `NeuralPrimaryCoordinator.endSession()`: the ranker's rows are gone. A request that was running stores nothing that stays (section 5, "A row stored late is forgotten again"). This applies to every session, private or not. The loaded weights stay: they hold no input. `NeuralPrimaryRowsTest`: "the end of the input session reaches the ranker and its rows are gone" and "a word that is being ranked when the session ends is stopped and leaves no row". |

- **Nothing leaves the device**: no network code, no permission that would allow it.
- The model is given the Romanized letters of the word being typed and nothing else.

## 8. Diagnostics

The user's switch is in the ordinary settings: Akshar settings, Typing, "Neural transliteration", on by
default. Off is the rule engine exactly as before the model existed; switching it off also releases the
model and resets the start guard (section 5).

Akshar settings, Other, Devtools, group "Neural transliteration": the same switch, a status line, the
experiment with English proper names (off by default, section 5), a switch for the log, "Export
diagnostics", "Run the parity self-test" and "Clear diagnostics". When the model was given up, the
status line names the reason (section 5, "When the model cannot be used").

Two different things are kept apart:

**The device report: numbers only, always available.** Tapping "Model status" shows it; the export begins
with it. It is made of counters and durations and cannot hold typed text (a unit test types words and
looks for them in the report):

- the build (edition, build type), the device, Android version, ABIs, cores, RAM;
- memory of the keyboard process at that moment: native heap, Java heap, PSS;
- the ranker that builds the row (`ranker: neural-primary`), once a word was typed;
- loads, releases, ended sessions; load time of the first load, the last and the longest;
- words ranked with the model (one per word, however often the model was called for it), requests
  stopped, rows remembered now, rows replaced by the model, late answers dropped;
- model time per word and waiting time before the model started, each as p50, p90, p95, p99, maximum and
  mean over the newest 512 words;
- size of the model files, and by how much the native heap grew across the load and after the warm-up
  word. The whole process is measured, so other work that allocates at the same moment is included.

A private session adds no duration to it. "Clear diagnostics" resets the durations.

**The parity self-test: does this phone give the candidates the model was measured with?** "Run the
parity self-test" opens the bundled model a second time, next to the keyboard's own, runs the 40 bundled
test words through it off the main thread, closes it again and shows the result; the result is also the
last part of the device report and of the export. Typing is not disturbed, the timings of the report are
not touched, and nothing typed by the user is involved: the only words are the bundled test words, and
the report names them by id only. Compared per word (`NeuralParitySelfTest`): token ids, the first
decoder step, the five beam candidates and their scores, and the teacher-forced scores of those
candidates, each word scored on its own as the reference scored it.

| Verdict | Meaning |
| --- | --- |
| identical to the reference | every candidate list is the reference's and no number differs by more than 1e-5 (the file rounds to six decimals) |
| within the accepted limits, not identical | token ids all equal; first candidate equal in at least 99 % of the words (with 40 words: in all 40); candidate list equal in at least 95 % (38 of 40); no log-probability off by more than 0.3. These are the limits of the parity study for a processor or runtime build whose integer kernels differ |
| FAILED | outside those limits, or one differing token id (token ids are integer logic and never differ legitimately), or the test stopped with an error |
| not run | no reference answers in the build (every release build), the model did not load, or the answers belong to other model files |

The lines of the report give the counts, the two largest differences, the limits and the ids of the first
words whose list differs. A build of another profile needs its own reference answers; answers of other
model files are refused, not compared.

**The log: typed text, off by default.**

- One JSON line per finished model request and per commit: time, typed letters, what the model was asked,
  outcome (`ranked`, `remembered` for a row from the ranker's memory, or `refused-first-cell` for a ranked
  row that was not shown because it would have moved a typed English word), which ranker produced the row
  (`ranker`), cache hit, waiting and model milliseconds, whether the first candidate changed, the rule
  row, the model's beam and the shown row. A remembered row comes without the rule row and the beam. Model events (load, release, failure) are recorded as well.
- Stored in the app's private files (`files/diagnostics/transliteration.jsonl`), at most 256 KiB plus one
  rotated file of the same size.
- Nothing is recorded in a password field, in a private session, or for text the personalization gate
  would not learn from (`PersonalizationPrivacyGate.isRecordableText`).
- Export is started by the user and writes to the document the user picks: the device report as comment
  lines (`# ...`), then the log. There is no upload path.
- "Clear" deletes both files.

## 9. The default build, and what is still open

Owner decision 11 of 2026-12-25: neural transliteration is in every edition by default for
v0.9.0-alpha.1, with device testing waived. The build property is gone (section 2). What that leaves
open, in the order it matters:

1. **Nothing has run on an Android device.** The model, the runtime, the loader and the ranker are tested
   on a desktop JVM; the Android build is proven by CI as far as CI can: it compiles, the unit tests of
   all three editions pass, the APKs hold the files and libraries. First load, speed, memory and battery
   on a phone are `NOT_MEASURED` (section 11). The failure handling of section 5 is what stands between
   an unknown device and its user.
2. **Strict Offline now contains an inference runtime and a model.** It links
   `com.microsoft.onnxruntime:onnxruntime-android:1.22.0`, a prebuilt native library from Maven Central
   (MIT, source at <https://github.com/microsoft/onnxruntime>), and carries the model files, whose
   training data upstream does not state (section 3). Its permissions are unchanged: no `INTERNET`, no
   `RECORD_AUDIO`.
3. **An official F-Droid build.** F-Droid builds from source and its scanner refuses prebuilt native
   libraries that are not themselves built from source in the recipe. The recipe in
   `fdroid/metadata/org.projectakshar.keyboard.yml` (on hold, pinned to v0.8.0-alpha.1) therefore cannot
   build Strict Offline from v0.9.0-alpha.1 on as it is. The ways out are known and none is taken here:
   build ONNX Runtime from source in the recipe (the reduced-operator build of section 10), a flavor
   without the runtime for F-Droid, or the Rust engine in a later release. The self-hosted repository is
   not affected: it publishes the signed Strict Offline APK that CI builds. This is the owner's decision.
4. APK size: what the runtime and the model add to each APK is read from the CI summary of the Android
   job ("Debug APK sizes"); see section 10 for the numbers known without a build.
5. Android memory, CPU, battery, cold start and latency of `v11` have not been measured. Its files have the
   size and the network shape of `v8_compact`, so no difference is expected.
6. The decision on late changes of the first candidate (section 6).
7. Release packaging: release APKs and the Play bundles carry the model for the first time with this
   change. `release.yml` runs `validate_compliance.py` over the three APKs it built (model bytes, runtime
   libraries, permissions), and `play-aab.yml` checks the bundle for the five files and both libraries per
   ARM ABI. Code shrinking keeps `ai.onnxruntime.**` and `org.akshar.linguistics.**`
   (`app/proguard-rules.pro`). No release variant with the model has been built before the first CI run
   of this change, and none has run on a device.
8. What is open about the ranking itself is in [NEURAL_PRIMARY_RANKING.md](NEURAL_PRIMARY_RANKING.md).

**One profile, and what a change of profile touches.** An APK holds one profile. Today the profile name is
part of the asset folder (`ime/translit/tlm-v11`), of the record's group id and of the pinned
constants in `TransliterationModelPack.kt`, so a change of profile is: replace the five files, update the
record (names, sizes, SHA-256, blob ids, profile), run `translit_model.py` and correct what its check names.
The decoding code needs nothing: width, heads, source length and direction are read from the profile's own
`config.json`, and both decoder layouts are supported. Making the change a replacement of the recorded files
and nothing else is planned next.

What is off by default: the diagnostics log, the experiment with English proper names, and any neural
input to glide typing (section 13).

## 10. Runtime comparison

All numbers in this section are **Raspberry Pi 5, desktop**. They compare runtimes with each other on one
machine. They are not Android numbers, and nothing here says how a phone behaves.

### ONNX Runtime: the production class gives upstream's answers

`tools/translit-parity/ProductionParity.kt` loads the bundled files through the production loader
(`NeuralModelFiles.lookUp`, pinned sizes and SHA-256) and the production runtime class
(`NeuralRuntimePlatform.open`, `OrtSeq2SeqRuntime`), decodes with the shared core, and compares with the
reference of the transliteration parity study: upstream's unmodified JavaScript class on the same 284
hand-written inputs. Run of 2026-12-25, ONNX Runtime Java 1.22.0, one thread:

| Reference | Source ids | First decoder step | Beam 5 lists | First candidate | Beam 10 lists | Teacher-forced scores (recorded batches) | Largest score difference |
| --- | --- | --- | --- | --- | --- | --- | --- |
| upstream on ONNX Runtime node 1.22.0 (same runtime version, same CPU architecture) | 284 of 284 | 22,436 values, largest difference 5.0e-7 | **284 of 284** | 284 of 284 | 284 of 284 | 284 of 284 | **5.0e-7** |
| upstream on ONNX Runtime web 1.20.1 (WebAssembly kernels) | 284 of 284 | largest difference 0.071 | 280 of 284 | 283 of 284 | 257 of 284 | 284 of 284 (same spellings, scores differ) | 0.21 |

The first row is the check: with the same runtime the app's path is upstream's path. The second row shows
what other integer kernels do to the int8 files, and why a phone CPU may differ a little; the acceptance
limits for a device are in section 11.

The self-test of the developer tools is the same comparison in small, with the code the device runs
(`ProductionParity <model dir> --selftest`, `NeuralParitySelfTest` over the 40 bundled reference answers).
Run of 2026-12-25, Raspberry Pi 5, desktop, ONNX Runtime Java 1.22.0, one thread: **identical to the
reference**; token ids 40 of 40, first candidate 40 of 40, candidate list 40 of 40, largest difference
5.0e-7 in the first decoder step and in the scores; 1.4 s for the 40 words, each decoded and scored. On a
phone: NOT_MEASURED.

**Without the runtime's memory arena** (`setCPUArenaAllocator(false)`, one run of 2026-12-25 on the same
284 inputs, Raspberry Pi 5, desktop, while other jobs ran on the machine): candidate lists identical in
284 of 284, largest score difference 5.0e-7, so the setting does not change any answer. Peak resident
memory of the JVM process 262 MB against 254 MB with the arena, beam 5 median 17.8 ms against 12.4 ms,
load 537 ms against 403 ms. The times are not a clean comparison (the machine was busy) and a JVM process
says little about native memory, so nothing is concluded from them except that no gain was seen. The
shipped setting is the default, with the arena. Whether the arena matters in a keyboard process on a
phone is `NOT_MEASURED`.

### Speed and memory

| Profile | Files | ONNX Runtime: load | ONNX Runtime: per word (median / p95) | Rust engine: load | Rust engine: per word (median / p95) | Note |
| --- | --- | --- | --- | --- | --- | --- |
| `v8_compact` | 6.6 MB | 403 ms (runtime start and both sessions, cold process) | encode 2.0 / 3.2 ms, beam 5: 12.4 / 26.1 ms (mean 14.2), beam 10: 19.4 / 38.1 ms | 17.7 ms | beam 5: 22.3 / 42.5 ms (mean 25.8) | provisional default; exact parity (above) |
| `v8_pro` | no model files of its own | NOT_MEASURED | NOT_MEASURED | NOT_MEASURED | NOT_MEASURED | not an upstream inference path: at the pinned revision it is a `config.json` alone, an ensemble setting of `v8_compact` (0.75) with `v6_pro` (0.25) |
| `v7_ultra_tiny` | 3.3 MB | 374 ms (the same) | encode 1.5 / 2.5 ms, beam 5: 6.6 / 13.8 ms (mean 7.7), beam 10: 10.2 / 21.6 ms | 9.3 ms | beam 5: 8.9 / 17.9 ms (mean 10.2) | the owner's second candidate; not bundled; the same exact parity with its own reference (284 of 284, largest difference 5.0e-7), files read without the pinned loader |
| `v6_pro` | 6.1 MB | NOT_MEASURED | NOT_MEASURED | NOT_MEASURED | NOT_MEASURED | whole-prefix decoder |
| `v5_tiny` | 3.2 MB | NOT_MEASURED | NOT_MEASURED | NOT_MEASURED | NOT_MEASURED | whole-prefix decoder |

- ONNX Runtime column: this repository's parity check, the production runtime class, one thread, the 284
  inputs, after one warm-up word. "Files" is encoder plus decoder.
- Rust column: measured by the transliteration parity study on the same machine with the engine of
  `neural_fallback.rs` unchanged, built for size (`opt-level = "z"`); built for speed the same engine needs
  18.6 / 35.1 ms. It was not measured again here.
- Memory: the Rust process peaked at 12.3 MB resident (`v7_ultra_tiny`: 7.4 MB). The ONNX Runtime numbers available are whole
  processes that are not comparable with an Android app: 166 MB for upstream's Node.js process and 260 MB
  for the JVM of the parity check. What the keyboard process gains with the model loaded is `NOT_MEASURED`
  and is the first number of section 11.

### The Rust engine: research record, not in this release

Against the same reference (ONNX Runtime node 1.22.0) the parity study found for the unmodified Rust engine
on `v8_compact`: beam 5 lists identical in 187 of 284, first candidate identical in 278 of 284, largest score
difference 0.41. The cause it names: the Rust engine computes with float32 activations where ONNX Runtime
quantises them. So it is not the same inference, and it is much smaller in memory and faster to load.

Owner decision of 2026-12-25: "Do not introduce Rust inference into this release." and "Different candidate
lists do not automatically mean worse linguistic accuracy." Open for later, and not blocking: accuracy,
candidate recall and resource use of both runtimes under equivalent conditions, and whether quantised
inference parity is practical in the Rust engine.

### Native library size

| Native library | arm64-v8a | armeabi-v7a | Source |
| --- | --- | --- | --- |
| `libonnxruntime.so` + `libonnxruntime4j_jni.so`, 1.22.0, uncompressed | 18,314,824 bytes (17.5 MiB) | 13,316,012 bytes (12.7 MiB) | read from the published AAR (SHA-256 `04a4617a9c797cf49225595e45b5546081cb34c86ac817581141577d3b7dbfe2`, equal to the digest Maven Central publishes) |
| The same two files, deflated as the AAR stores them | 6,589,795 bytes (6.3 MiB) | 6,024,909 bytes (5.7 MiB) | the same AAR; the app packages these libraries compressed (`useLegacyPackaging`), so this approximates what one ABI adds to an APK |
| The same, inside the built APKs | NOT_MEASURED | NOT_MEASURED | CI artifacts |
| Reduced-operator build for these two graphs | NOT_MEASURED | NOT_MEASURED | not built; needs the ONNX Runtime build toolchain, which is not on the development machine |
| Rust engine added to `libfl_native.so` | NOT_MEASURED | NOT_MEASURED | not built for Android |

The AAR also holds x86 and x86_64 libraries (about 21.6 MB and 22.0 MB uncompressed). The build excludes them
from every edition (`-Pakshar.voice.x86=true` keeps them), so an x86 device types with the rule engine
(section 5).

### Reduced-operator build: investigated, not built

The published runtime carries every operator. The model needs few of them. Read from the pinned files
themselves (operator types of every graph node, default ONNX domain, opset 17, produced by `onnx.quantize`):

| Profile | Distinct operator types | Operators |
| --- | --- | --- |
| `v8_compact`, `v7_ultra_tiny` (cached decoder) | 21 | `Add`, `Cast`, `Concat`, `Constant`, `Div`, `DynamicQuantizeLinear`, `Equal`, `Erf`, `Gather`, `Greater`, `LayerNormalization`, `LogSoftmax`, `MatMul`, `MatMulInteger`, `Mul`, `Range`, `Reshape`, `Shape`, `Softmax`, `Transpose`, `Unsqueeze` |
| `v6_pro`, `v5_tiny` (whole-prefix decoder) | 23 | the same without `Greater`, plus `ConstantOfShape`, `DequantizeLinear`, `Trilu` |

ONNX Runtime documents a custom Android package for this case
(<https://onnxruntime.ai/docs/build/custom.html>): `tools/android_custom_build/build_custom_android_package.py`
with `--include_ops_by_config`, run in a Docker container against a release tag, produces an AAR that holds
only the listed operator kernels. Two levels exist:

- **Reduced operators, ONNX files kept.** The bundled files stay the pinned upstream bytes. This is the
  level that fits the provenance record as it is.
- **Minimal build.** Smaller again, but it loads only models converted to the ORT format
  (`python -m onnxruntime.tools.convert_onnx_models_to_ort`). The bundled files would then be Akshar's
  conversions and no longer byte-identical to upstream, so the record, its checksums and the notice
  ("unmodified") would have to change with it.

What stands in the way, in the order it matters:

1. Offline Complete and Full use the same native library for Shrota. A reduced library there must also hold
   every operator of the Shrota graph (`model.int8.onnx`: 36 distinct operator types, read the same way;
   together with `v8_compact` 38, because only `Erf` and `Greater` are new), and must be proven on it. The
   saving is largest and simplest in Strict Offline, where transliteration is the library's only user.
2. A custom AAR is a binary that Akshar builds. It replaces a Maven Central artifact with a published
   digest by one that needs its own reproducible build, provenance entry and review, and F-Droid style
   source builds would have to build ONNX Runtime too.
3. It was not built: the development machine has no Docker, Android SDK or NDK. Size and speed of a reduced
   build are `NOT_MEASURED`, and no number is assumed here.

For v0.9.0-alpha.1 the published 1.22.0 library ships in every edition. A reduced build for Strict
Offline is a question for after the Android numbers of section 11 and the Rust engine comparison exist; it
is also one of the ways to an official F-Droid build (section 9).

## 11. Android measurement plan

Nothing below has been measured. Each line names how it will be measured once a device or an emulator
with a debug build is available.

| Quantity | How | Result |
| --- | --- | --- |
| APK size of each debug APK, before and after the model became part of every build | CI summary "Debug APK sizes" of the Android job, against the artifacts of the last run on `main` before it | NOT_MEASURED |
| What ONNX Runtime and the model occupy inside the Strict Offline APK | the same summary: stored size of each native library and model file | NOT_MEASURED |
| Cold load: verification + session creation | device report, "load ms: first" after a force stop | NOT_MEASURED |
| Reload after the idle release | device report, "load ms: last" after two idle minutes | NOT_MEASURED |
| Per-word inference, median and p95 | device report, "model ms per word"; by word length from `inferMs` of the log, if the log is switched on | NOT_MEASURED |
| Wait in the queue before inference | device report, "wait ms before the model started" | NOT_MEASURED |
| How often the first candidate changes after the rule row | `topChanged` | NOT_MEASURED |
| How often a result arrives too late and is dropped | device report, "rows replaced by the model" and "late answers dropped" | NOT_MEASURED |
| Memory with the model loaded and after release | device report: native heap growth by load, and PSS before and after the idle release; `dumpsys meminfo` of the keyboard process for the full picture | NOT_MEASURED |
| Typing while Shrota is recognising | both active, frame times of the keyboard and voice latency | NOT_MEASURED |
| Recovery after `onTrimMemory` and after process death | forced trim, then the next word | NOT_MEASURED |
| Battery over a fixed typing script | device battery statistics | NOT_MEASURED |
| Parity with upstream on the recorded vectors, on the device | developer tools, "Run the parity self-test": the production `OrtSeq2SeqRuntime` over the 40 bundled reference answers (section 8). Expected on arm64 with the same runtime: identical, as on the desktop (section 10). Accepted if a phone's kernels differ: first candidate identical in at least 99 %, beam 5 list identical in at least 95 %, largest score difference at most 0.3, and reported. The full 284 vectors run on the desktop only | NOT_MEASURED |

### Device protocol for the owner

What to do on the phone, and what to send back. Fifteen minutes; no computer is needed for steps 1 to 8.
"Akshar Debug" below is a debug APK of the CI run (artifact `akshar-voice-debug-apk`, or
`akshar-offline-debug-apk` for Strict Offline). It installs next to the Play version.

1. **Install Akshar Debug** and enable it in the system's keyboard settings.
2. **Cold start.** Force-stop Akshar Debug (system settings, Apps). Open any note app, switch to Akshar
   Debug, Romanized Nepali, and type one word, for example `namaste`. Notice whether the first row
   appears at once, and whether it changes a moment later.
3. **Type normally for two or three minutes**: a few sentences of Romanized Nepali, with names and a few
   English words in between. Notice: any lag while typing; the row changing under the finger. Then switch
   "Neural transliteration" off (Akshar Debug settings, Typing), type the same sentences again, and
   write down the words whose first candidate was right in one and wrong in the other. Switch it on again.
4. **Read the report.** Akshar Debug settings, Other, Devtools, "Neural transliteration", tap "Model
   status". Note "load ms: first", "model ms per word" and "native heap growth by load". If the status
   says `unavailable`, the words after it are the reason: send them as they are.
5. **Idle release.** Leave the phone alone for a little over two minutes, come back, tap "Model status"
   ("releases" has gone up by one), type one word, tap again ("loads" has gone up; "load ms: last" is the
   reload time).
6. **Private field.** Type a word in a browser's private tab and in a password field. Expected: candidates
   appear in the private tab and "remembered now" does not rise; in the password field there is no row.
7. **Parity self-test.** Tap "Run the parity self-test" and wait a few seconds for the result under it.
   Expected: "identical to the reference". Anything else is worth reporting word for word; the export of
   the next step contains it.
8. **Export.** Tap "Export diagnostics" and save the file. With the log switch off, the file holds the
   device report only: numbers, no typed text. Switch "Record transliteration diagnostics" on only if the
   typed Romanized words of the test may be in the file; it then also shows, word by word, what the rules
   and the model offered. Send the file.
9. **Optional, with a computer:** `adb shell dumpsys meminfo org.projectakshar.keyboard.debug` after
   step 3 and again after step 5; and the battery screen of the system after a day of ordinary use with
   the switch on and a day with it off. Battery cannot be judged from fifteen minutes.

**Seeing the fallback.** There is no way to make the model fail to load on an ARM phone without tools,
and none was added for this release. What the owner can see without tools:

- Switch "Neural transliteration" off (step 3). The keyboard then types with the rule engine alone, which
  is exactly what it does when the model cannot be used: the row appears and does not change a moment
  later. "Model status" then reads `state: not loaded`, and "releases" has gone up by one.
- "Model status" says whether the model is in use: `state: ready` while it is, `state: not loaded` after
  an idle release or with the switch off, and `state: unavailable: <reason> (<detail>)` when the keyboard
  gave it up on this device (the table of section 5).
- The edition and the commit of the installed build: Akshar Debug settings, About (version
  `<version>-debug+<commit>`, and the card that names the edition). All three editions share the debug
  application ID, so only one of them is installed at a time.

With a computer a failure can be provoked: an x86 emulator has no runtime library, so the status there
reads `unavailable: no runtime` and typing is the rule engine's.

If the keyboard closes by itself while typing: note what was typed just before, open Devtools, "Model
status", and send what it says. After two such closures during a start of the model the status reads
`unstable` and the keyboard goes on with the rule engine (section 5).

What the file answers: cold load, reload, time per word (median, p95, worst), waiting time, how often the
row was replaced and how often an answer came too late, what the model costs in native memory, and
whether this phone computes the candidates of the reference. To
compare `v8_compact` with `v7_ultra_tiny` the same protocol is run on a build of each.

## 12. What has been proven where

| Part | State |
| --- | --- |
| Provenance record, notices, library and licence entries, pinned constants, the unconditional Gradle wiring | checked here by the Python tools and their tests |
| Model files in the tree | byte-identical to the pinned revision (SHA-256, LFS digests, git blob ids); checked here |
| Core: the ranker and its session rules (`NeuralPrimaryCoordinator`, `NeuralPrimaryRanker`) | compiled and tested here with `kotlinc` outside Gradle: 590 of 590 tests of the core, with `d4dc759b1` and `fe85207b0` merged. Compiled by Gradle: CI |
| The whole package `ime/nlp/nepali/neural` (controller, loader, start guard, ranker rows, model lookup, word policy, diagnostics, device report, parity self-test, row guard, `OrtSeq2SeqRuntime`, `NeuralRuntimePlatform`, `NeuralTransliteration`) and its JVM tests | compiled here with `kotlinc` against the Android API jar, the desktop ONNX Runtime 1.22.0 jar and stand-ins for the rest of the app; 121 of 121 tests. Compiled by Gradle against the Android AAR: CI |
| Every load failure ends in the rule row | tested here on the JVM (`NeuralModelLoaderTest`, `NeuralLoadGuardTest`, `NeuralPrimaryRowsTest`, `NeuralTransliterationControllerTest`). On a device: not run; an x86 emulator is the one device that shows a failure without tools being built for it |
| The start guard against a crashing native runtime | its file logic and the controller's use of it: tested here on the JVM. A real native crash: never provoked, here or on a device |
| `OrtSeq2SeqRuntime` with the bundled files | run here by the parity check of `tools/translit-parity` on the desktop ONNX Runtime 1.22.0: identical to upstream on the same runtime version in 284 of 284 inputs, largest score difference 5.0e-7 (section 10). The class is unchanged since that run except for its source folder |
| Parity self-test (`NeuralParitySelfTest`) with the bundled model | run here on the desktop runtime through the production loader and runtime class: identical to the reference, 40 of 40 (section 10). The Android side of it (reading the asset, the action in the developer tools) is compiled by CI only and has not run on a device |
| `NepaliRomanizedProvider`, `AksharLinguisticsStore` (the code that calls the ranker) | type-checked here, copied word for word into a harness that compiles against the real core and the real neural package with stand-ins for the settings. The files themselves: CI only |
| The emptying of the lexicon's table at a session end (`AksharLinguisticsStore.endInputSession`, `AksharInputSessionEndTest`) | the test was compiled and run here, 2 of 2, against the real core and a stand-in store that holds the real declarations and the real function word for word; the source check in it reads the real `NlpManager.kt`. With the real store class: CI only |
| `NlpManager`, `TypingScreen`, `DevtoolsScreen`, `AboutScreen`, `AppPrefs`, the strings, the manifest of the debug build, `VoiceBenchPackagingTest` | CI only |
| Gradle wiring (model folder in the main source set, runtime in every flavor, self-test folder in the debug source set, packaging of native libraries), release variants and code shrinking with the model | CI only. Before this change CI had built the model only into debug APKs of two flavors |
| Packaging, checksum and permission checks on APKs and on the Play bundle | the tools and their tests run here (`test_sbom.py`, `test_packaged_assets.py`, `test_permission_matrix.py`); on real packages: CI only. `aapt2` is not on the development machine, so the exact permission set of a built APK is first seen in CI |
| Behaviour on a device | not run |

## 13. Glide typing

Romanized glide typing resolves a gesture in `AksharSwipeTypingPolicy.resolveRomanizedNepaliGlide`: up to
eight Latin readings of the path are each transliterated by the rule engine and fused into one row, which
is committed at once through `NlpManager.suggestDirectly`. The neural model is not part of this today,
and the row guard forbids a late result from touching a glide row.

Where a neural candidate could enter: after the rule fusion, for the one or two best Latin readings only,
as a second, asynchronous row update of the kind section 6 describes. Asking the model for all eight
readings would cost up to eight beam searches per gesture; the cost of one is `NOT_MEASURED` on Android,
so no path is proposed before the per-word numbers of section 11 exist. A glide word is committed when the
finger lifts, so a late neural result could only change the suggestions offered for replacing it, never
the committed text.
