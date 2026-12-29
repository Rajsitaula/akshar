<!--
  Copyright (C) 2026 The Akshar Contributors

  Licensed under the Apache License, Version 2.0 (the "License");
  you may not use this file except in compliance with the License.
  You may obtain a copy of the License at

  http://www.apache.org/licenses/LICENSE-2.0

  Unless required by applicable law or agreed to in writing, software
  distributed under the License is distributed on an "AS IS" BASIS,
  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
  See the License for the specific language governing permissions and
  limitations under the License.
-->

# Akshar SDK API Stability & Schema Versioning Policy

This document defines the Semantic Versioning (`SemVer 2.0.0`), binary/source compatibility, deprecation, and dictionary schema (`akshar-dict-v1`) lifecycle guarantees for **Akshar SDK** (`:core:nepali-linguistics`, package `org.akshar.linguistics.*`, and its Apple export `NepaliLinguisticsKit.xcframework`).

---

## 1. Public API Surface vs. Internal Implementation

Only declarations explicitly marked `public` (Kotlin default visibility) inside `org.akshar.linguistics.*` are covered by this compatibility policy.

| Scope | Examples | Covered by Stability Policy? |
| :--- | :--- | :--- |
| **Public API** | `DevanagariScript`, `ComposeAction`, `DevanagariUnicodeComposer`, `DevanagariDeletionEngine`, `BakamanKeyMapper`, `TransliterationCandidate`, `NepaliCoreLexicon`, `RomanizedNepaliTransliterator`, `NepaliWordPredictor`, `AksharDictionaryLoader`, `DictionaryRow`, `UserLexiconOverlay`, `PersonalizationNormalizer`, `SensitiveTokenFilter`, `EnglishWordEngine`, `NepaliAutocorrectEngine`, `BikramSambatCalendar`, `BsDate`, `AdDate`, `PreetiUnicodeConverter`, `NepaliSnippets` | **Yes** (subject to `0.x` vs `1.0+` rules below) |
| **Internal Implementation** | `internal` classes, helpers, and constructors (`PhoneticSyllableLattice`, `WeightedEditDistance`, `NepaliPhonetics`, `NepaliLexiconData`, `EnglishCodeSwitchWords`, `EnglishStarterWords`, `lowerBound`, `frequencyNorm`, `softmax`) | **No** - may change or be removed without notice in any release |
| **Experimental Opt-In (`0.x`, not yet stable)** | `TransliterationEnhancementConfig` (`DISABLED` default / `ARCHITECTURE_A`), the `enhancementConfig` parameter of `RomanizedNepaliTransliterator`, `NepaliGrammarPostProcessor` (see [ADR-0005](../docs/adr/0005-nikit-transliteration-integration.md)) | **No** - may change shape or be removed before `1.0`; the explicit `RomanizedNepaliTransliterator(lexicon, englishEngine)` constructor and the disabled-by-default output **are** covered |
| **Statistical Ranking Details** | Exact confidence floats (`TransliterationCandidate.confidence`) and exact tie-break ordering beyond documented behavioral invariants | **Behavioral contracts only** - ranking quality improves over time while preserving documented safety invariants (e.g., at most one `isAutoCommit`, verbatim fallback offered, offensive filtering respected) |

---

## 2. Semantic Versioning Lifecycle

Akshar SDK follows `MAJOR.MINOR.PATCH[-PRERELEASE]` (currently `0.1.0-alpha.1` in root [`gradle.properties`](../gradle.properties)).

### 2.1 `0.x` Alpha / Beta Evolution (Current Phase)

During `0.x`, the API is actively evolving as Android Phase 2 language intelligence, iOS Weeks 6–10 integration, and community Nepali benchmarks mature:

- **Alpha (`0.x.0-alpha.N`):** Rapid iteration. Public signatures, constructors, and Swift/ObjC export shapes may change between alpha tags. All breaking changes are documented in [`CHANGELOG.md`](../CHANGELOG.md).
- **Beta (`0.x.0-beta.N`):** Public API freeze candidate. Only bug fixes, performance work, and strictly additive APIs are expected; any unavoidable breaking change requires explicit maintainer review and migration notes.
- **Minor bumps (`0.MINOR.0`):** May introduce source- or binary-breaking changes during `0.x`, though Akshar strongly prefers additive default parameters (as used when adding `overlay`, `allowPossiblyOffensive`, and `englishEngine` to `RomanizedNepaliTransliterator.transliterate` and `NepaliWordPredictor.predictCompletions`).
- **Patch bumps (`0.x.PATCH`):** Bug fixes, orthographic table updates, and performance improvements only; source-compatible with `0.x.0`.

Additive in the current alpha: the enum `morph.Spelling` has a fourth level, `ALTERNATIVE`, between `JOINED` and `MISSPELT` (an accepted alternative spelling such as `हरु`). Code that compares levels with `<=` keeps its meaning; code with an exhaustive `when` over `Spelling` needs the new branch. New calls: `NepaliAutocorrectEngine.standardSpelling(typed, overlay)` and `NepaliMorphology.standardForm(word, lexicon, overlay)`. `NepaliAutocorrectEngine.isValidWord` now also accepts a form of that level. The rules are in `docs/linguistics/MORPHOLOGY.md`, "Accepted alternatives".

### 2.2 `1.0+` Binary & Source Compatibility Guarantees

Once `1.0.0` is tagged, Akshar SDK enforces strict SemVer guarantees across JVM/Android and Apple XCFramework consumers:

| Version Bump | Permitted Changes | Source Compatibility | Binary / ABI Compatibility |
| :--- | :--- | :--- | :--- |
| **`PATCH` (`1.x.Y`)** | Bug fixes, Devanagari normalization edge-case fixes, lexicon/calendar data fixes, internal speed/memory optimizations | **100% preserved** | **100% preserved** (JVM bytecode & XCFramework selectors) |
| **`MINOR` (`1.X.0`)** | New public classes/methods, new enum-like bit flags (e.g., `DictionaryRow` flags), additive overloaded functions, new optional features | **100% preserved** | **100% preserved** on JVM/Android; see platform caveats below |
| **`MAJOR` (`X.0.0`)** | Removal of previously deprecated APIs, signature/type changes, behavioral contract revisions | Breaking changes allowed with migration guide | Breaking changes allowed with migration guide |

#### Platform-Specific Binary Compatibility Rules (Post-`1.0`)

1. **JVM / Android Bytecode (`Kotlin` default arguments):**
   - Adding a new parameter with a default value to an existing Kotlin function is source-compatible for Kotlin callers, **but changes the JVM method signature** (breaking precompiled callers).
   - Post-`1.0`, `MINOR` additions MUST preserve existing JVM descriptors by adding explicit method overloads (or `@Deprecated(level = DeprecationLevel.HIDDEN)` binary-compatibility bridges) rather than mutating an existing published method descriptor in place.
   - Binary compatibility on JVM will be guarded in CI using Kotlin Binary Compatibility Validator (API dump verification) prior to tagging `1.0.0`.
2. **Apple XCFramework (`NepaliLinguisticsKit` / Objective-C & Swift Interop):**
   - Kotlin/Native does **not** project Kotlin default argument values into Swift/Objective-C; adding a parameter to an exported Kotlin method changes its Objective-C selector and Swift signature.
   - Post-`1.0`, `MINOR` releases will preserve existing Objective-C selectors via explicit Kotlin overloads where Swift callers are affected, and iOS integrators are strongly encouraged to isolate `NepaliLinguisticsKit` behind a thin Swift wrapper protocol (such as [`AksharLinguisticsBridge.swift`](../ios/AksharKeyboard/Sources/AksharLinguisticsBridge.swift)).
   - Because `NepaliLinguisticsKit.xcframework` is linked statically (`isStatic = true`), applications recompile against updated XCFramework drops during upgrades; Swift source compatibility across `1.x` `MINOR` releases remains guaranteed.

---

## 3. Deprecation Policy

Akshar avoids abrupt API removal once an API reaches stable release (`1.0+`):

1. **Announcement (`WARNING`):** Deprecated APIs are annotated with `@Deprecated(message = "...", replaceWith = ReplaceWith("..."), level = DeprecationLevel.WARNING)` and recorded in `CHANGELOG.md` with migration instructions.
2. **Minimum Window:** Post-`1.0`, a deprecated public API remains functional and binary-compatible for at least **one full `MINOR` release AND a minimum of 90 calendar days** before escalation.
3. **Escalation (`ERROR` / `HIDDEN`):** Optional intermediate `DeprecationLevel.ERROR` in a subsequent `MINOR` release if wide adoption warrants a compile-time warning before removal.
4. **Removal:** Deprecated APIs are removed only in the next **`MAJOR`** release (`2.0.0`, `3.0.0`, ...).
5. **Security & Data-Corruption Exceptions:** Vulnerabilities or privacy regressions (e.g., private-session leakage or Unicode corruption) are fixed immediately per [`SECURITY.md`](../SECURITY.md), with clear release advisories.

---

## 4. Dictionary Format (`akshar-dict-v1`) Schema Versioning & Rollback Rules

Akshar separates **SDK code versioning** from **linguistic data format versioning** so dictionary updates can ship independently of engine upgrades and roll back safely if a pack is corrupted or incompatible.

### 4.1 `akshar-dict-v1` Contract (Verified)

Generated by [`tools/dict-pipeline/build_dictionaries.py`](../tools/dict-pipeline/build_dictionaries.py) and loaded by `AksharDictionaryLoader`:

```text
# akshar-dict-v1 locale=ne-NP license=per-source record=PROVENANCE.json
<word>\t<frequency>\t<flags>
```

| Field / Property | `akshar-dict-v1` Specification | Loader Behavior (`AksharDictionaryLoader`) |
| :--- | :--- | :--- |
| **Encoding & Line Endings** | UTF-8 without BOM, Unix `\n`, Unicode **NFC** | Tolerates leading UTF-8 BOM and Windows `\r\n`; normalizes Devanagari via `DevanagariUnicodeComposer.normalizeDevanagari`. |
| **Header Line** | Starts with `# akshar-dict-v1` followed by space-separated `key=value` metadata (`locale=`, `license=`, etc.) | Detects `# akshar-dict-v1` prefix to enable linear `1..255` → `1..1000` frequency scaling. Ignores unrecognized `#` comment lines and optional `word\tfreq\tflags` title headers. |
| **`word` (col 1)** | Canonical NFC Devanagari (with valid medial `ZWJ`/`ZWNJ`) for `ne-NP`, or ASCII letters/`'`/`-` for `en-US` | Canonicalized on load; Latin words filtered out when merging into `NepaliCoreLexicon` and Devanagari words filtered out when constructing `EnglishWordEngine`. |
| **`frequency` (col 2)** | Quantized integer `1..255` in `akshar-dict-v1` files | Linearly rescaled `255 → 1000` (`AksharDictionaryLoader.AKSHAR_DICT_V1_SCALE_MAX`). Missing column defaults to `DEFAULT_FREQUENCY` (`100`). Duplicate words keep the highest frequency. |
| **`flags` (col 3)** | Unsigned integer bitmask (optional, defaults to `0`):<br>• Bit `0` (`1`): `FLAG_POSSIBLY_OFFENSIVE` / no-suggest<br>• Bit `1` (`2`): `FLAG_SECONDARY_VARIANT` (living orthographic variant) | Duplicate words bitwise-OR their flags (`old.flags or flags`). Unknown higher bits are preserved cleanly without error. |
| **Companion Manifest** | `PROVENANCE.json` in the pack directory | Records upstream URLs, input/output SHA-256 checksums, word counts, license SPDX identifier, and `"provisional_frequencies"` flag. |

### 4.2 User Overlay Format (`akshar-user-lexicon v1`)

`UserLexiconOverlay.exportLearnedStateTsv(includeUsageHistory)` / `importLearnedStateTsv(tsv)` use the same header and escaping for the learned state alone (`learned`, `usage`, `roman_pref`, `rejection`, `blocked`), filter every row through `SensitiveTokenFilter` on the way out and on the way in, and never touch explicit words, shortcuts or bigrams. With `includeUsageHistory = false`, as the Android keyboard writes its file, no `usage` row is written.

`UserLexiconOverlay.exportToTsv()` / `importFromTsv()` uses a separate, user-owned TSV schema prefixed by `# akshar-user-lexicon v1`:

- Record kinds: `word` (explicit personal words), `learned` (auto-learned words with confirm count and epoch day), `shortcut`, `blocked`, `rejection`, `bigram`, `usage`, and `roman_pref` (Romanized input-to-target preferences with verbatim flag, accept/reject counts, and epoch day), with `\t`, `\n`, `\r`, `\\` escaping. RAM-only staging entries are never exported.
- Unknown or malformed lines are skipped cleanly rather than crashing import. Old files containing only earlier record kinds remain 100% importable.
- Plain one- or two-column user word lists are also accepted by `importFromTsv`.

### 4.3 Schema Evolution Rules

| Change Type | Requires Schema Bump? | Compatibility Rule |
| :--- | :--- | :--- |
| Adding new `#` header metadata keys (e.g., `version=`, `sha256=`) | **No** (stays `akshar-dict-v1`) | Older `v1` loaders ignore unknown `#` comment metadata. |
| Adding new flag bits (`1 << 2`, `1 << 3`, ...) | **No** (stays `akshar-dict-v1`) | Older `v1` loaders parse integer bitmasks safely and ignore unrecognized bits. |
| Changing column order, delimiter semantics, or frequency scale (`1..255`) | **Yes** (`akshar-dict-v2`) | Must bump header token to `# akshar-dict-v2`; `v1` loaders remain supported for at least one full `MAJOR` SDK cycle. |
| Introducing a compact binary format (e.g., planned `.akd` LOUDS-FST/DAT for `mmap` loading) | **Yes** (separate binary magic + version header) | Must ship alongside `akshar-dict-v1` TSV compatibility until a full `MAJOR` deprecation cycle completes. |

The header of the bundled Nepali files reads `license=per-source record=PROVENANCE.json`: the file holds parts under several licences, and the record next to it names them source by source. A pack made from one source may still state that source's licence in the header.

The binary `AKD1` file may carry an optional Section 6, the recognition tail (header flag bit 4, offset at header byte 44): words that are known and never offered. It adds `AksharBinaryLexicon.recognitionTailCount`, `inRecognitionTail`, `withRecognitionTail`, `NepaliCoreLexicon.recognitionOnlySize`, `isRecognitionOnly` and `LexiconEligibilityConfig.recognitionTailRoots` (default `false`); `wordCount`, the indexes and every existing call keep their meaning. A file without the section reads as before. The format and the rules are in `docs/LANGUAGE_ENGINE.md` section 4.1 and `docs/linguistics/LEXICON_TIERS.md`.

### 4.4 Immutable Artifacts & Mandatory Rollback Rules

Applications that load bundled or user-updated Akshar dictionary packs MUST follow these rollback invariants:

1. **Never overwrite a published pack in place:** Every released dictionary pack is immutable and identified by its content SHA-256 in `PROVENANCE.json`.
2. **Validate before atomic swap:** Before promoting a newly downloaded or user-imported dictionary pack into active use, the host application MUST verify:
   - SHA-256 digest matches the signed/pinned `PROVENANCE.json` (for official packs);
   - Header declares a supported schema version (`# akshar-dict-v1`);
   - Parsed row count meets a non-empty sanity threshold and loads without out-of-memory errors.
3. **Automatic fallback on failure:** If validation fails, a file is truncated, or an older app encounters an unsupported future schema (`# akshar-dict-v2`), the host MUST retain the previously active verified pack - or fall back gracefully to the built-in offline starter lexicons (`NepaliCoreLexicon.default()` and `EnglishWordEngine.builtIn()`). Core typing and Devanagari Unicode composition MUST NEVER break due to a bad dictionary file.
4. **User data isolation across rollbacks:** Because personal words, shortcuts, blocklists, and auto-correct rejections live exclusively in `UserLexiconOverlay` (`# akshar-user-lexicon v1`), upgrading or rolling back a bundled dictionary pack NEVER erases or corrupts user personalization.
