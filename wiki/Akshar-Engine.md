# Akshar Engine

**Akshar Engine** (`:core:nepali-linguistics`, Kotlin package `org.akshar.linguistics.*`) is Akshar's shared, 100% offline **Kotlin Multiplatform (KMP)** Nepali and bilingual language intelligence core.

It serves as the single source of truth for Devanagari Unicode composition, Bakaman key mapping, Romanized Nepali transliteration, bilingual word prediction, conservative autocorrection, personal dictionary overlays, and Nepali calendar/conversion utilities across **Android**, **JVM**, **iOS (`NepaliLinguisticsKit.xcframework`)**, and third-party **[Akshar SDK](Akshar-SDK)** integrations.

---

## Design Principles

1. **Zero Platform Lock-In (`commonMain`):** Zero `java.*`, Android SDK, or UIKit imports inside `commonMain`. The sole external runtime dependency beyond Kotlin stdlib is `kotlinx-serialization-json`.
2. **100% Offline & Zero Network I/O:** No HTTP client, no analytics, no telemetry, and no network calls anywhere in the module.
3. **Compact `AKD1` v1 Binary Lexicon & Low-Latency Execution:** Build-time compiled front-coded binary lexicon (`AksharBinaryLexicon`, IEEE 802.3 CRC-32 verified, lazy O(1) `wordMetaTable`) keeps <!--lex:entries-->165,474<!--/lex--> Nepali entries + 4 pre-sorted lookup indexes + <!--lex:pair-heads-->257<!--/lex--> pair heads in <!--lex:akd-size-->4.44 MiB<!--/lex--> raw (<!--lex:akd-gzip-size-->1.94 MiB<!--/lex--> gzip-9). On the earlier `136,940`-word `v0.5.0-alpha.1` benchmark snapshot (`4.16 MB` raw / `1,995.3 KB` gzip-9), ARM64 JVM measurements recorded `13.67 MB` heap RSS (-59% vs the legacy 33.45 MB TSV loader), `~1.0 s` cold-start, `3.26 ms` Romanized p95, and `1.74 ms` Devanagari autocorrect p50 (these figures were not measured again for the present lexicon).
4. **Strict Private-Session Safety & Bounded Personalization:** `UserLexiconOverlay` records rejections, usage counts, bigrams, learned-word staging, and Romanized preferences strictly in memory and treats every learning API as a guaranteed no-op when `isPrivateSession = true`. Learned words must pass `SensitiveTokenFilter.isLearnable`, blocked words never surface through any path, `PersonalizationNormalizer` unifies Devanagari nukta/mark/eyelash-ra keys while preserving manual display text, Romanized prefix completions use binary search over a lazily sorted index without altering Space auto-commit, and all personalization boosts stay strictly bounded (+0.45 usage, +1.15 total, or +1.60 with a confirmed Romanized preference) while leaving `overlay = null` and empty overlays byte-identical. Users can clear learned typing history anytime from Settings while keeping explicit personal words intact.
5. **Conservative Editing by Default:** Suggestions never aggressively overwrite valid Nepali proper nouns, cultural terms, or living orthographic variants (`FLAG_SECONDARY_VARIANT`).

---

## Compilation Targets & Verification

Configured in [`core/nepali-linguistics/build.gradle.kts`](https://github.com/Rajsitaula/akshar/blob/main/core/nepali-linguistics/build.gradle.kts):

| Target | Artifact / Output | CI Status |
| :--- | :--- | :--- |
| **`jvm()`** (JVM target 11) | JVM JAR consumed by `:app` (Android API 26+) and JVM tools | Verified on Linux CI (`./gradlew :core:nepali-linguistics:jvmTest`, `-Werror` clean) |
| **`iosArm64()`** | Static slice inside `NepaliLinguisticsKit.xcframework` | Compilation verified on `macos-latest` CI |
| **`iosSimulatorArm64()`** | Static slice inside `NepaliLinguisticsKit.xcframework` | Compiled, linked, and full shared `commonTest` suite executed on `macos-latest` CI (`iosSimulatorArm64Test`) |
| **`iosX64()`** | Intel Simulator static slice inside `NepaliLinguisticsKit.xcframework` | Configured in `XCFramework("NepaliLinguisticsKit")` |

Passing `-Pakshar.kmpOnly=true` to Gradle builds and tests `:core:nepali-linguistics` independently without requiring Android SDK, NDK, CMake, or Rust.

---

## Public Engine APIs

<!-- AKSHAR:GENERATED:START id="engine-apis" -->
- **Module:** `:core:nepali-linguistics` ([`core/nepali-linguistics/build.gradle.kts`](https://github.com/Rajsitaula/akshar/blob/main/core/nepali-linguistics/build.gradle.kts))
- **JVM Target:** `JVM_11`
- **Apple XCFramework:** `NepaliLinguisticsKit.xcframework` (`isStatic = true`), targets: `iosArm64`, `iosSimulatorArm64`, `iosX64`
- **Public API Count:** 33 top-level declarations in `org.akshar.linguistics`

| Declaration | Kind | Source File | Summary |
| :--- | :--- | :--- | :--- |
| `AksharBinaryLexicon` | `class` | [`AksharBinaryLexicon.kt`](https://github.com/Rajsitaula/akshar/blob/main/core/nepali-linguistics/src/commonMain/kotlin/org/akshar/linguistics/AksharBinaryLexicon.kt) | Compact, zero-materialization binary lexicon decoder and encoder for the Akshar `AKD1` v1 format. |
| `DictionaryRow` | `data class` | [`AksharDictionaryLoader.kt`](https://github.com/Rajsitaula/akshar/blob/main/core/nepali-linguistics/src/commonMain/kotlin/org/akshar/linguistics/AksharDictionaryLoader.kt) | One row of an Akshar dictionary file. |
| `AksharDictionaryLoader` | `object` | [`AksharDictionaryLoader.kt`](https://github.com/Rajsitaula/akshar/blob/main/core/nepali-linguistics/src/commonMain/kotlin/org/akshar/linguistics/AksharDictionaryLoader.kt) | Loads Akshar dictionary files (`akshar_ne_v1.tsv`, `akshar_en_v1.tsv`, owner or user word lists) and merges them into a [NepaliCoreLexicon]. |
| `BakamanKeyMapper` | `object` | [`BakamanKeyMapper.kt`](https://github.com/Rajsitaula/akshar/blob/main/core/nepali-linguistics/src/commonMain/kotlin/org/akshar/linguistics/BakamanKeyMapper.kt) | Hardware/ASCII key mapping for the traditional Nepali (Bakaman / MPP-LTK Unicode) layout. |
| `BsDate` | `data class` | [`BikramSambatCalendar.kt`](https://github.com/Rajsitaula/akshar/blob/main/core/nepali-linguistics/src/commonMain/kotlin/org/akshar/linguistics/BikramSambatCalendar.kt) | A Bikram Sambat (BS) date: [month] 1..12 (1 = Baisakh), [day] 1..32. |
| `AdDate` | `data class` | [`BikramSambatCalendar.kt`](https://github.com/Rajsitaula/akshar/blob/main/core/nepali-linguistics/src/commonMain/kotlin/org/akshar/linguistics/BikramSambatCalendar.kt) | A proleptic Gregorian (AD) date: [month] 1..12, [day] 1..31. |
| `BikramSambatCalendar` | `object` | [`BikramSambatCalendar.kt`](https://github.com/Rajsitaula/akshar/blob/main/core/nepali-linguistics/src/commonMain/kotlin/org/akshar/linguistics/BikramSambatCalendar.kt) | Bikram Sambat ↔ Gregorian conversion and Nepali date formatting, in pure Kotlin (no `java.time`), so Android and iOS share exactly the sa... |
| `ComposeAction` | `data class` | [`ComposeAction.kt`](https://github.com/Rajsitaula/akshar/blob/main/core/nepali-linguistics/src/commonMain/kotlin/org/akshar/linguistics/ComposeAction.kt) | An editor-agnostic edit produced by [DevanagariUnicodeComposer.compose]. |
| `DevanagariDeletionEngine` | `object` | [`DevanagariDeletionEngine.kt`](https://github.com/Rajsitaula/akshar/blob/main/core/nepali-linguistics/src/commonMain/kotlin/org/akshar/linguistics/DevanagariDeletionEngine.kt) | Backspace and cursor-movement rules for Devanagari. |
| `DevanagariScript` | `object` | [`DevanagariScript.kt`](https://github.com/Rajsitaula/akshar/blob/main/core/nepali-linguistics/src/commonMain/kotlin/org/akshar/linguistics/DevanagariScript.kt) | Unicode constants and character classifiers for the Devanagari script as used for Nepali. |
| `DevanagariUnicodeComposer` | `object` | [`DevanagariUnicodeComposer.kt`](https://github.com/Rajsitaula/akshar/blob/main/core/nepali-linguistics/src/commonMain/kotlin/org/akshar/linguistics/DevanagariUnicodeComposer.kt) | Stateless composer that turns key output into well-formed logical-order Unicode Devanagari. |
| `EnglishWordEngine` | `class` | [`EnglishWordEngine.kt`](https://github.com/Rajsitaula/akshar/blob/main/core/nepali-linguistics/src/commonMain/kotlin/org/akshar/linguistics/EnglishWordEngine.kt) | Pure-Kotlin English word engine for the bilingual (Nepali–English) keyboard: prefix completion, bigram next-word prediction and **conserv... |
| `NeuralFallbackEngine` | `interface` | [`HybridNeuralTransliterator.kt`](https://github.com/Rajsitaula/akshar/blob/main/core/nepali-linguistics/src/commonMain/kotlin/org/akshar/linguistics/HybridNeuralTransliterator.kt) | Platform-neutral interface for an optional on-device neural transliteration fallback (Architecture D in `docs/adr/0005-nikit-transliterat... |
| `GateSkipReason` | `enum class` | [`HybridNeuralTransliterator.kt`](https://github.com/Rajsitaula/akshar/blob/main/core/nepali-linguistics/src/commonMain/kotlin/org/akshar/linguistics/HybridNeuralTransliterator.kt) | Reason why Stage 2 neural refinement was skipped for a keystroke. |
| `ConfidenceGatePolicy` | `data class` | [`HybridNeuralTransliterator.kt`](https://github.com/Rajsitaula/akshar/blob/main/core/nepali-linguistics/src/commonMain/kotlin/org/akshar/linguistics/HybridNeuralTransliterator.kt) | Calibrated confidence gate controlling when Architecture D invokes Stage 2 neural fallback. |
| `Stage1Result` | `data class` | [`HybridNeuralTransliterator.kt`](https://github.com/Rajsitaula/akshar/blob/main/core/nepali-linguistics/src/commonMain/kotlin/org/akshar/linguistics/HybridNeuralTransliterator.kt) | Public API declaration |
| `Stage2Result` | `data class` | [`HybridNeuralTransliterator.kt`](https://github.com/Rajsitaula/akshar/blob/main/core/nepali-linguistics/src/commonMain/kotlin/org/akshar/linguistics/HybridNeuralTransliterator.kt) | Public API declaration |
| `HybridTransliterationCoordinator` | `class` | [`HybridNeuralTransliterator.kt`](https://github.com/Rajsitaula/akshar/blob/main/core/nepali-linguistics/src/commonMain/kotlin/org/akshar/linguistics/HybridNeuralTransliterator.kt) | Two-stage Architecture D coordinator combining Akshar's deterministic KMP engine (Stage 1) with an optional, gated, lazily-loaded, cancel... |
| `NepaliAutocorrectEngine` | `class` | [`NepaliAutocorrectEngine.kt`](https://github.com/Rajsitaula/akshar/blob/main/core/nepali-linguistics/src/commonMain/kotlin/org/akshar/linguistics/NepaliAutocorrectEngine.kt) | Spelling correction for Devanagari typed directly (Bakaman/Traditional or a Devanagari layout). |
| `NepaliCoreLexicon` | `class` | [`NepaliCoreLexicon.kt`](https://github.com/Rajsitaula/akshar/blob/main/core/nepali-linguistics/src/commonMain/kotlin/org/akshar/linguistics/NepaliCoreLexicon.kt) | Nepali lexicon: words with a frequency weight (1..1000), optional Romanized aliases and flags, plus word bigrams for next-word prediction. |
| `NepaliGrammarPostProcessor` | `object` | [`NepaliGrammarPostProcessor.kt`](https://github.com/Rajsitaula/akshar/blob/main/core/nepali-linguistics/src/commonMain/kotlin/org/akshar/linguistics/NepaliGrammarPostProcessor.kt) | Pure Kotlin Multiplatform Nepali sentence-level grammar (Byakaran) and optional Padayog postposition joining post-processor. |
| `NepaliHardwareKeyMapper` | `object` | [`NepaliHardwareKeyMapper.kt`](https://github.com/Rajsitaula/akshar/blob/main/core/nepali-linguistics/src/commonMain/kotlin/org/akshar/linguistics/NepaliHardwareKeyMapper.kt) | Platform-neutral physical (hardware) keyboard mapper for all Akshar Nepali layouts. |
| `NepaliMorphologyEngine` | `object` | [`NepaliMorphologyEngine.kt`](https://github.com/Rajsitaula/akshar/blob/main/core/nepali-linguistics/src/commonMain/kotlin/org/akshar/linguistics/NepaliMorphologyEngine.kt) | Rule-driven Nepali morphological decomposition and inflection engine for both Devanagari and Romanized input. |
| `NepaliSnippets` | `object` | [`NepaliSnippets.kt`](https://github.com/Rajsitaula/akshar/blob/main/core/nepali-linguistics/src/commonMain/kotlin/org/akshar/linguistics/NepaliSnippets.kt) | Ready-made Nepali text snippets for a snippet/clipboard panel: greetings, honorifics, formal letter-writing and administrative phrases, a... |
| `NepaliWordPredictor` | `class` | [`NepaliWordPredictor.kt`](https://github.com/Rajsitaula/akshar/blob/main/core/nepali-linguistics/src/commonMain/kotlin/org/akshar/linguistics/NepaliWordPredictor.kt) | Conservative Devanagari word completion and next-word prediction for the traditional (Bakaman) layout. |
| `TransliterationMode` | `enum class` | [`NikitInspiredEnhancements.kt`](https://github.com/Rajsitaula/akshar/blob/main/core/nepali-linguistics/src/commonMain/kotlin/org/akshar/linguistics/NikitInspiredEnhancements.kt) | Typing language mode for Romanized Nepali transliteration. |
| `TransliterationEnhancementConfig` | `data class` | [`NikitInspiredEnhancements.kt`](https://github.com/Rajsitaula/akshar/blob/main/core/nepali-linguistics/src/commonMain/kotlin/org/akshar/linguistics/NikitInspiredEnhancements.kt) | Feature-flagged configuration for opt-in Architecture A (model-free) transliteration enhancements derived from the NikitHamal/translitera... |
| `PersonalizationNormalizer` | `object` | [`PersonalizationNormalizer.kt`](https://github.com/Rajsitaula/akshar/blob/main/core/nepali-linguistics/src/commonMain/kotlin/org/akshar/linguistics/PersonalizationNormalizer.kt) | Pure Kotlin Multiplatform canonicalization helpers for on-device personalization. |
| `PreetiUnicodeConverter` | `object` | [`PreetiUnicodeConverter.kt`](https://github.com/Rajsitaula/akshar/blob/main/core/nepali-linguistics/src/commonMain/kotlin/org/akshar/linguistics/PreetiUnicodeConverter.kt) | Clean-room converter between legacy **Preeti** font text (ASCII codes rendered as Nepali glyphs) and standard Nepali Unicode. |
| `RomanizedNepaliTransliterator` | `class` | [`RomanizedNepaliTransliterator.kt`](https://github.com/Rajsitaula/akshar/blob/main/core/nepali-linguistics/src/commonMain/kotlin/org/akshar/linguistics/RomanizedNepaliTransliterator.kt) | Hybrid Romanized-Nepali to Devanagari transliterator. |
| `SensitiveTokenFilter` | `object` | [`SensitiveTokenFilter.kt`](https://github.com/Rajsitaula/akshar/blob/main/core/nepali-linguistics/src/commonMain/kotlin/org/akshar/linguistics/SensitiveTokenFilter.kt) | Pure Kotlin Multiplatform token safety filter deciding whether a single committed word token is safe to learn as personal vocabulary. |
| `TransliterationCandidate` | `data class` | [`TransliterationCandidate.kt`](https://github.com/Rajsitaula/akshar/blob/main/core/nepali-linguistics/src/commonMain/kotlin/org/akshar/linguistics/TransliterationCandidate.kt) | A single suggestion produced by [RomanizedNepaliTransliterator] or [NepaliWordPredictor]. |
| `UserLexiconOverlay` | `class` | [`UserLexiconOverlay.kt`](https://github.com/Rajsitaula/akshar/blob/main/core/nepali-linguistics/src/commonMain/kotlin/org/akshar/linguistics/UserLexiconOverlay.kt) | The user's personal language data, layered on top of the shared lexicons: - **personal words** ([addWord] for explicit entries, [recordCo... |
<!-- AKSHAR:GENERATED:END id="engine-apis" -->

---

## Experimental Opt-In Enhancements (Architecture A)

`RomanizedNepaliTransliterator` accepts an optional `TransliterationEnhancementConfig`. The default is `DISABLED`, and its output is byte-identical to `v0.7.0`. `ARCHITECTURE_A` turns on model-free rules adapted from the MIT-licensed [NikitHamal/transliteration](https://github.com/NikitHamal/transliteration): elongation normalization, direct aliases, a strict-aspiration penalty, and curated-stem inflection. The keyboard does not enable it yet. The decision is pending in [ADR-0005](https://github.com/Rajsitaula/akshar/blob/main/docs/adr/0005-nikit-transliteration-integration.md), and the host measurements are in [`benchmarks/reports/nikit-vs-akshar.md`](https://github.com/Rajsitaula/akshar/blob/main/benchmarks/reports/nikit-vs-akshar.md).

---

## Lexicon & Provenance Transparency

> [!IMPORTANT]
> **Provisional vs. Verified Data Boundary:**
> - **Built-in Starter Fallback (`NepaliCoreLexicon.default()`):** Contains **1,575 unique Nepali words** and **110 bigrams** (`akshar-starter-lexicon-v1`, Apache-2.0). This starter lexicon is explicitly classified as **`generated` / provisional** and exists solely as a zero-asset fallback.
> - **Runtime-Loaded Dictionaries (`AksharDictionaryLoader` & `AksharBinaryLexicon`):** Akshar Keyboard loads the compiled **`AKD1` v1 binary lexicon** (`ne_NP/akshar_ne_v1.akd`, <!--lex:entries-->165,474<!--/lex--> Nepali entries + <!--lex:pair-heads-->257<!--/lex--> pair heads in the source tree, built from open sources only, see [Lexicon provenance](https://github.com/Rajsitaula/akshar/blob/main/docs/LEXICON_PROVENANCE.md); with `akshar_ne_v1.tsv` fallback) and **58,000 English words** (`en_US/akshar_en_v1.tsv`, SCOWL, permissive) asynchronously on `Dispatchers.IO`.
> - **Clean Code/Data Separation:** Zero dictionary entries or definitions are embedded in Apache-2.0 Kotlin source files, and automated CI checks verify zero definitions, meanings, or editorial prose exist in `akshar_ne_v1.akd`. See [Akshar Corpus](Akshar-Corpus) and [Licensing](Licensing).

---

## Automated Verification

All test suites in [`core/nepali-linguistics/src/commonTest/`](https://github.com/Rajsitaula/akshar/tree/main/core/nepali-linguistics/src/commonTest/kotlin/org/akshar/linguistics) execute identically on JVM and iOS Simulator (live counts are tracked automatically on **[Testing](Testing)**):

```bash
# Run JVM tests on Linux/macOS/Windows
./gradlew :core:nepali-linguistics:jvmTest

# Run iOS Simulator tests & build XCFramework on macOS (no Android SDK needed)
./gradlew -Pakshar.kmpOnly=true \
  :core:nepali-linguistics:compileKotlinIosArm64 \
  :core:nepali-linguistics:iosSimulatorArm64Test \
  :core:nepali-linguistics:assembleNepaliLinguisticsKitDebugXCFramework
```

---

## Related Wiki Pages & Source Links

- **Wiki:** [Akshar SDK](Akshar-SDK) · [Akshar Corpus](Akshar-Corpus) · [Akshar Benchmark](Akshar-Benchmark) · [Architecture](Architecture) · [Testing](Testing) · [iOS Development](iOS-Development)
- **Repository:** [`core/nepali-linguistics/`](https://github.com/Rajsitaula/akshar/tree/main/core/nepali-linguistics) · [`docs/LANGUAGE_ENGINE.md`](https://github.com/Rajsitaula/akshar/blob/main/docs/LANGUAGE_ENGINE.md) · [`docs/adr/0002-shared-cross-platform-linguistic-core.md`](https://github.com/Rajsitaula/akshar/blob/main/docs/adr/0002-shared-cross-platform-linguistic-core.md)
