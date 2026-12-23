# Akshar (अक्षर) - Testing, Linguistic Quality & Benchmarking Strategy

> **Akshar (अक्षर)** - *"Your language. Your keyboard. Your privacy."*  
> A Nepali keyboard succeeds or fails on **Devanagari correctness, transliteration naturalness, zero-lag typing on affordable phones, and verifiable privacy guarantees**. Every claim MUST be backed by automated tests or honestly reported real measurements.

---

## Epistemic Status & Measurement Integrity Policy

| Tag | Meaning |
| --- | --- |
| **[VERIFIED BASELINE]** | Confirmed test tooling or module state in FlorisBoard commit `2a44855c` (`gradle/libs.versions.toml`, `app/build.gradle.kts`, `.github/workflows/android.yml`). |
| **[TARGET]** | Engineering target / acceptance budget (NOT yet measured until Akshar implementation lands). |
| **[MEASURED]** | Reserved strictly for real numbers recorded with exact commit SHA, device specs, and evaluation split. **Never fabricate or extrapolate benchmark scores.** |

> [!IMPORTANT]
> **Execution Environment Reality**: Headless cloud development/CI servers do **NOT** run Android emulators.
> - **Run in Headless CI / Cloud**: JVM unit tests (Kotest / JUnit 5), KMP `commonTest` (`:core:nepali-linguistics`), static analysis (Android Lint, ktlint/detekt), merged-manifest permission checks, dataset/layout schema validation, SBOM/license checks, and Markdown link validation.
> - **Run on Capable Developer Hardware / Physical Devices / Device Farms**: Android `androidTest` instrumentation suites (Espresso / UIAutomator / Compose UI), Macrobenchmarks (`:benchmark`), Baseline Profile generation, visual screenshot verification, and the 15-app real-world compatibility matrix.

---

## 1. 12-Layer Verification Architecture

```mermaid
flowchart TB
    L12["Layer 12: GitHub Actions CI Automation Gate"]
    L11["Layer 11: Physical-Device & 15-App Compatibility Matrix"]
    L10["Layer 10: Macrobenchmark & Frame-Time Budgets (<16.6 ms)"]
    L9["Layer 9: UI Screenshot & Theme Regression Tests"]
    L8["Layer 8: Android Instrumentation Tests (Espresso / UIAutomator)"]
    L7["Layer 7: Privacy, Clipboard & Merged-Manifest Security Tests"]
    L6["Layer 6: Linguistic Quality & Latency Benchmarks (<30 ms)"]
    L5["Layer 5: Romanized Transliteration Regression Suite"]
    L4["Layer 4: Devanagari Unicode Composition & Editing Suite (19+ Golden Words)"]
    L3["Layer 3: Exhaustive Bakaman Layout & Hardware Keymap Tests"]
    L2["Layer 2: KMP commonTest Parity (:core:nepali-linguistics Android ↔ iOS)"]
    L1["Layer 1: Unit & Coroutine Tests (Kotest 6.1.11 + JUnit 5 + Turbine)"]

    L1 --> L2 --> L3 --> L4 --> L5 --> L6 --> L7 --> L8 --> L9 --> L10 --> L11 --> L12
```

---

## 2. Layer-by-Layer Testing Specification

### Layer 1: Unit, Property & Coroutine Tests **[VERIFIED BASELINE + TARGET]**
Verified existing test stack in [`gradle/libs.versions.toml`](../gradle/libs.versions.toml) and [`app/build.gradle.kts`](../app/build.gradle.kts):
- **Framework**: `io.kotest:kotest-runner-junit5:6.1.11`, `kotest-assertions-core:6.1.11`, `kotest-property:6.1.11`, `kotlin-test-junit5:2.3.20` (configured with `useJUnitPlatform()`).
- **Async & Flows**: `kotlinx-coroutines-test:1.10.2`, `app.cash.turbine:turbine:1.2.1`.
- **Coverage**: `org.jetbrains.kotlinx.kover:0.9.8` (JaCoCo engine).
- **Coverage Targets [TARGET]**:
  - `≥ 90%` branch coverage on `:core:nepali-linguistics` (Devanagari composer, Bakaman mapper, transliteration engine, candidate ranker, grapheme deletion).
  - `≥ 85%` coverage on security-critical paths (`ClipboardManager` incognito/sensitive guards, `ZipUtils` hardening, `InputAttributes` classifier, `CrashReportSanitizer`).
  - Property-based tests (`kotest-property`) fuzzing arbitrary sequences of Devanagari codepoints, halantas, matras, ZWJ/ZWNJ, and backspaces to guarantee **zero crashes, zero invalid surrogate splits, and bounded O(n) execution**.

### Layer 2: Cross-Platform KMP `commonTest` (`:core:nepali-linguistics`) **[TARGET]**
- All pure Nepali linguistic logic (Bakaman mapping tables, Devanagari Unicode normalization/composition, Romanized transliteration, trie/FST lookup, n-gram scoring, Nepali Bikram Sambat calendar & numeral utilities) lives in `:core:nepali-linguistics` (Kotlin Multiplatform).
- Every golden test suite in Layers 3–5 runs under `commonTest`, guaranteeing byte-for-byte identical outputs on Android JVM (`jvmTest`) and iOS Native (`iosSimulatorArm64Test` / `iosArm64Test`).

### Layer 3: Exhaustive Bakaman Layout Mapping Tests **[TARGET]**
Every single key position in the Nepali Bakaman layout JSON and hardware keymap MUST be verified by automated unit tests against the canonical Nepali Traditional (Bakaman) specification:
- **Normal Layer**: Every key emits the exact expected Devanagari consonant, independent vowel, matra, halanta (`्` `U+094D`), or punctuation (`।` `U+0964`, `॥` `U+0965`).
- **Shift Layer**: Every shifted key (half-forms, aspirated consonants, `क्ष`/`त्र`/`ज्ञ` shortcuts if mapped, independent vowels, Nepali digits `०–९`, chandrabindu `ँ`, anusvara `ं`, visarga `ः`) emits the exact expected Unicode sequence.
- **Long-Press / Popup Layer**: Every popup mapping resolves to valid Devanagari/symbol codepoints with zero dangling references or duplicate empty labels.
- **Symbol & Numeric Layers**: Nepali numerals (`०१२३४५६७८९`), ASCII numerals (`0123456789`), currency (`रू`, `Rs.`, `$`, `€`), and punctuation switch cleanly.
- **Physical / Hardware Keyboard Map**: Every Android `KeyEvent` keycode + `Shift`/`AltGr` modifier combination matches the on-screen Bakaman mapping with zero dead keys silently dropped.

### Layer 4: Devanagari Unicode Composition & Grapheme Editing Suite **[TARGET]**

#### 4.1 Mandatory 19 Complex Nepali Reference Words
Every release MUST pass exact UTF-16/UTF-8 composition, round-trip editing, and rendering checks on at least these **19 complex Nepali words** covering all hard Devanagari edge cases:

| # | Word | Devanagari Complex Features Exercised |
| --- | --- | --- |
| 1 | `नमस्ते` | Half-consonant conjunct (`स् + त` = `स्त`) + `े` matra |
| 2 | `काठमाडौं` | Long `ा`, half-consonant (`ठ् + म`), `ा`, anusvara (`ं`), long `ऊ` / chandrabindu (`ँ`) |
| 3 | `कृष्ण` | Vocalic `ृ` matra (`U+0943`) + retroflex conjunct (`ष् + ण` = `ष्ण`) |
| 4 | `क्षत्री` | Core conjunct `क्ष` (`क् + ष`) + `त्र` (`त् + र`) + long `ी` |
| 5 | `ज्ञानी` | Core conjunct `ज्ञ` (`ज् + ञ`) + `ा` + `ी` |
| 6 | `श्रमिक` | Core conjunct `श्र` (`श् + र`) + **pre-base `ि` (`U+093F`)** reordering |
| 7 | `विद्यालय` | **Pre-base `ि` (`U+093F`)** + `द्य` (`द् + य`) conjunct |
| 8 | `प्रकृति` | **Rakar** (`प् + र` = `प्र`) + vocalic `ृ` + pre-base `ि` |
| 9 | `विश्वविद्यालय` | Multi-conjunct compound (`श्व` + `द्य`) + multiple pre-base `ि` |
| 10 | `अन्तर्राष्ट्रिय` | Half-nasal (`न्त`) + **Reph** (`र् + र`) + triple conjunct (`ष् + ट् + र` = `ष्ट्र`) + pre-base `ि` |
| 11 | `संविधान` | Anusvara (`ं`) + pre-base `ि` + `ा` |
| 12 | `राष्ट्रपति` | Triple conjunct `ष्ट्र` (`ष् + ट् + र`) + pre-base `ि` |
| 13 | `अक्षर` | Brand name - `क्ष` (`क् + ष`) ligature |
| 14 | `छुट्टी` | Geminate retroflex conjunct (`ट् + ट` = `ट्ट`) + `ु` + `ी` |
| 15 | `उत्कृष्ट` | Half-`त` (`त् + क`) + vocalic `ृ` + `ष्ट` (`ष् + ट`) |
| 16 | `गर्छन्` | **Reph** (`र् + छ`) + word-final explicit **halanta** (`न्`) |
| 17 | `पृथ्वी` | Vocalic `ृ` + `थ्व` (`थ् + व`) + `ी` |
| 18 | `हृदय` | `ह + ृ` (`हृ`) special rendering form |
| 19 | `द्वन्द्व` | Repeated `द्व` (`द् + व`) + `न्द्व` (`न् + द् + व`) 3-consonant cluster |

#### 4.2 Mandatory Structural & Editing Edge Cases
- **Pre-base `ि` (`U+093F`)**: In Bakaman mode, typing `ि` before or after consonant cluster (depending on ergonomic rule) MUST emit canonical Unicode logical order (`C + (् + C)* + ि`), never orphaned visual-order `ि + C`.
- **Reph (`र् + C`) vs Eyelash-Ra (`र्‍`, `र + ् + ZWJ`)**: Exact preservation of Nepali `र्‍` (`U+0930 U+094D U+200D`, e.g., `गर्‍यो`, `मर्‍यो`, `पर्‍यो`) vs standard reph (`गर्छ`).
- **ZWNJ (`U+200C`) & ZWJ (`U+200D`)**: Explicit half-form vs ligature preservation without stripping ZWJ/ZWNJ unintentionally.
- **Grapheme-Aware Backspace**:
  - Backspace after `कि` removes `ि` leaving `क` (NOT deleting the entire cluster `कि`).
  - Backspace after `क्ष` (`क् + ष`) removes `ष` leaving `क्`, then removes `्` leaving `क`.
  - Backspace after `गर्‍यो` removes `ो` → `गर्‍य` → `य` → `गर्‍` → cleanly removes `् + ZWJ` without leaving an invisible stray `ZWJ` behind!
- **Forward Delete, Cursor Movement, Selection, Copy/Paste, Undo**: Verified to respect Unicode extended grapheme cluster boundaries so cursors never split surrogate pairs or leave dangling invisible `ZWJ`/`ZWNJ` artifacts.

### Layer 5: Romanized Transliteration Regression Suite **[TARGET]**
Frozen versioned JSON golden suite (`core/nepali-linguistics/src/commonTest/resources/transliteration_golden.json`) covering:
1. **Everyday Core Vocabulary**: `namaste → नमस्ते`, `kathmandu → काठमाडौं`, `nepal → नेपाल`, `dhanyabad → धन्यवाद`, `ramro → राम्रो`, `sanchai → सञ्चै`, `tapai → तपाईं`, `ma → म`, `timi → तिमी`, `hunchha / hunxa → हुन्छ`, `garchhu / garxu → गर्छु`, `ke chha / k xa → के छ`.
2. **Formal, Religious & Complex Words**: `krishna → कृष्ण`, `kshatriya / kshetri → क्षत्री`, `gyani → ज्ञानी`, `shramik → श्रमिक`, `vidyalaya / bidyalaya → विद्यालय`, `prakriti → प्रकृति`, `antarrashtriya → अन्तर्राष्ट्रिय`, `samvidhan / sambidhan → संविधान`, `rastrapati → राष्ट्रपति`, `akshar → अक्षर`, `chhutti → छुट्टी`, `prithvi → पृथ्वी`, `hridaya → हृदय`, `dwandwa → द्वन्द्व`.
3. **Ambiguous & Informal Chat Spellings**: `x` ↔ `छ` (`xa → छ`, `xaina → छैन`), `v` ↔ `भ/व` (`vayo → भयो`, `bikas / vikas → विकास`), `w` ↔ `व` (`wada → वडा`), `aa/a`, `ee/i`, `oo/u`, `sh/s`, `t/T`, `d/D`, `n/N`, `ch/chh`, `rri/ri` (`krisna / krishna`), `y` vs `ey` (`gayo → गयो`, `garyo → गर्‍यो`).
4. **Proper Nouns & Nepali Geography**: `pokhara → पोखरा`, `lalitpur → ललितपुर`, `biratnagar → विराटनगर`, `sagarmatha → सगरमाथा`, `dashain → दशैं`, `tihar → तिहार`.
5. **Mixed Nepali-English (Code-Switching)**: `"ma office janchu"` → `"म office जान्छु"` (keeps English token in Top-3 / preserves exact Latin option on user tap).
6. **Strict Bypass Rules**: URLs (`https://akshar.org`), emails (`user@example.com`), `@handles`, `#hashtags`, file paths, and password fields MUST bypass transliteration completely and commit raw Latin characters.

### Layer 6: Linguistic Quality & Performance Benchmarks **[TARGET]**

#### 6.1 Dataset Hygiene & Evaluation Split
- Every dictionary / n-gram / transliteration benchmark MUST enforce a **strict, frozen split** (minimum `80%` train / `10%` validation / `10%` held-out test) hashed via SHA-256 so held-out test sentences are **never** tuned on or leaked into lexicon weights.
- Evaluation sets include balanced buckets: Formal News Nepali, Conversational Social/Chat Nepali, Mixed Nepali-English, Proper Nouns, and Typo-Perturbed Inputs.

#### 6.2 Target KPIs & Honest Reporting Table

| Metric | Target **[TARGET]** | Baseline `2a44855c` **[VERIFIED BASELINE]** | Akshar Measured **[MEASURED]** |
| --- | --- | --- | --- |
| **Nepali Transliteration Top-1 Accuracy** (held-out golden set) | `≥ 90%` (Alpha ≥ 80%, Beta ≥ 90%) | N/A (absent) | *Pending WS-02/WS-03 implementation* |
| **Nepali Transliteration Top-3 Accuracy** | `≥ 97%` | N/A (absent) | *Pending WS-02/WS-03 implementation* |
| **Nepali Next-Word Prediction Top-1 / Top-3** | `≥ 25%` / `≥ 45%` | N/A (absent) | *Pending WS-04 implementation* |
| **False Autocorrection Rate** (valid Nepali/English word wrongly changed) | `< 2.0%` | N/A (`LatinLanguageProvider` stub) | *Pending WS-04 implementation* |
| **Keystroke Savings Rate (KSR)** | `≥ 20%` on conversational Nepali | N/A | *Pending WS-04 implementation* |
| **Local Suggestion Latency (p95)** | **`< 30 ms`** (mid-range Android) | Not benchmarked | *Pending benchmark run* |
| **Engine Peak Heap Footprint** | `≤ 25 MB` (lexicon + transliterator + n-gram) | Not benchmarked | *Pending profiler run* |
| **Bundled Nepali + English Dictionary Binary Size** | `≤ 8 MB` compressed in APK | `7.1 MiB` (`han.sqlite3`, removing) + `789 KiB` (`data.json`, replacing) | *Pending WS-04 asset build* |

> [!NOTE]
> Whenever benchmark numbers are published in release notes or `docs/`, they MUST include: Git commit SHA, exact evaluation corpus version, device model + Android API level, p50/p95/p99 latency, and known failure categories.

### Layer 7: Privacy, Clipboard & Security Regression Tests **[TARGET]**
1. **Merged-Manifest Offline Gate**: Gradle test task inspects `app/build/intermediates/merged_manifests/offlineRelease/AndroidManifest.xml` (and `offlineDebug`) and **FAILS** if `android.permission.INTERNET`, `ACCESS_NETWORK_STATE`, or `CAMERA` appear anywhere in the manifest.
2. **Sensitive Field Matrix Tests**: Verify every `InputAttributes` password/PIN/`IME_FLAG_NO_PERSONALIZED_LEARNING` combination disables learning, clipboard persistence, suggestions, transliteration, and online panels.
3. **Incognito & `EXTRA_IS_SENSITIVE` Clipboard Tests**: Verify `ClipboardManager.onPrimaryClipChanged()` inserts **zero** rows into `ClipboardHistoryDatabase` during Incognito mode or password focus, and auto-expires `EXTRA_IS_SENSITIVE` items on schedule.
4. **Zero Keystroke Logging Test**: Run synthetic typing session through IME controller with custom test logger sink; assert **zero** typed test tokens appear in emitted logs or sanitized crash dumps.
5. **Adversarial `.flex` Import Tests**: Feed Zip-Slip (`../../evil.txt`), spoofed-header Zip-Bomb (`entry.size = 10`, actual stream = 60 MB), and executable payload (`evil.dex`) archives into `ZipUtils.unzip()` / `ExtensionManager` and assert hard rejection + zero leftover files.
6. **Backup Rules XML Verification**: Assert `floris_user_dictionary` and clipboard databases are excluded from `backup_rules.xml` and `data_extraction_rules.xml` cloud backup rules.

### Layer 8: Android Instrumentation & Compose UI Tests **[TARGET]**
- Executed on capable developer devices / local emulators (NOT headless cloud CI).
- Uses `androidx.test.ext:junit:1.3.0`, `espresso-core:3.7.0`, `uiautomator:2.3.0`, and Compose UI Test rules.
- Verifies IME service binding, subtype switching (Bakaman ↔ Romanized ↔ English), Smartbar candidate taps, clipboard overlay paste/pin/delete, Settings navigation, and privacy toggles end-to-end.

### Layer 9: Visual / UI Screenshot Regression Tests **[TARGET]**
- Snapshot coverage (e.g., Roborazzi/Paparazzi JVM screenshot tests or device screenshots) across:
  - **Themes**: Akshar Light, Akshar Dark, AMOLED Black, Material You Dynamic, Nepali Heritage (Dhaka / Himalayan accents).
  - **Layouts**: Bakaman (Normal/Shift/Symbols), Romanized (Normal/Shift), English QWERTY, Number pad.
  - **Form Factors**: Compact phone (360 dp), standard phone (412 dp), One-Handed Left/Right, Floating Keyboard, Landscape, Tablet/Foldable (800+ dp), and 1.3×/1.5× Android font scaling.
  - **Devanagari Clipping Gate**: Zero clipped `ि`/`ी`/`ु`/`ू`/`ृ`/`े`/`ै`/`ँ`/`ं` marks on keycaps, popup keys, or Smartbar suggestion chips.

### Layer 10: Macrobenchmark & Frame-Time Budgets **[VERIFIED BASELINE + TARGET]**
- **Verified Baseline State**: The `:benchmark` module exists in the repository with `androidx.benchmark:benchmark-macro-junit4:1.4.1`, but is **currently commented out** in [`settings.gradle.kts`](../settings.gradle.kts) (line 46: `//include(":benchmark")`).
- **Action**: Re-enable `:benchmark` in Phase 1/2 and establish an unmodified FlorisBoard `2a44855c` baseline recording on reference physical devices before measuring Akshar deltas.
- **Performance Budgets [TARGET]**:

| Metric | Budget **[TARGET]** | Notes |
| --- | --- | --- |
| **Keypress Processing & Frame Time (p95)** | **`< 16.6 ms`** (60 FPS floor on affordable Android; `< 8.3 ms` ideal on 120 Hz) | Measured end-to-end from touch down to frame commit |
| **IME Warm Open Latency (p50 / p95)** | `< 80 ms` / `< 140 ms` | Tapping an `EditText` to keyboard first frame visible |
| **IME Cold Start Latency (p95)** | `< 350 ms` | First activation after process start (with Baseline Profile installed) |
| **Layout / Subtype Switch Latency (p95)** | `< 40 ms` | Switching Bakaman ↔ Romanized ↔ English |
| **Regression Guard vs FlorisBoard `2a44855c`** | `≤ +10%` cold start & `≤ +2 ms` p95 frame time delta | Must not regress baseline responsiveness |

### Layer 11: Physical-Device & 15-App Compatibility Test Matrix **[TARGET]**

#### 11.1 Mandatory 15-App Compatibility Matrix
Every Beta and Release Candidate MUST pass manual + scripted typing, Devanagari composing, backspace, emoji/sticker insertion, clipboard paste, and sensitive-field checks across **all 15 target applications/surfaces**:

| # | Application / Input Surface | Specific Devanagari / IME Risks Tested |
| --- | --- | --- |
| 1 | **WhatsApp** | Composing text commit on Send button, `commitContent()` animated stickers, multiline Shift+Enter, Romanized mixed chat |
| 2 | **Facebook Messenger** | Chat heads / overlay window insets, GIF/sticker MIME insertion, composing span sync |
| 3 | **Facebook** | Comments/posts React Native / Litho `EditText` cursor sync, backspace on `ि` & conjuncts |
| 4 | **Instagram** | Stories text overlays, DM replies, caption hashtags (`#nepal` transliteration bypass) |
| 5 | **Telegram** | Custom native text view, inline emoji/sticker commit, fast backspace repeat |
| 6 | **Gmail** | Rich-text `WebView` / Compose body, `EMAIL_ADDRESS` To/CC transliteration bypass, subject line |
| 7 | **Google Chrome** | Address bar (`URI` bypass), HTML `<input>` / `<textarea>` / `contenteditable` Devanagari composing |
| 8 | **Mozilla Firefox** | GeckoView IME composition protocol (`setComposingText` / `finishComposingText` quirks!) |
| 9 | **Google Docs** | Rich-text canvas cursor synchronization, undo/redo, Devanagari conjunct selection |
| 10 | **Microsoft Word** | Office mobile custom `InputConnection`, half-letter deletion, physical keyboard |
| 11 | **SMS / Android Messages** | Standard `EditText`, UCS-2 / Unicode SMS character counter with Devanagari, OTP autofill |
| 12 | **Nepali & International Banking Apps** (e.g., eSewa, Khalti, Nabil/Global IME Mobile) | Password/PIN/MPIN detection, zero clipboard capture, zero learning, numeric pad reliability |
| 13 | **Native Android `EditText`** | Reference `BaseInputConnection` composing, selection, copy/paste, cursor handles |
| 14 | **Jetpack Compose `TextField` / `BasicTextField`** | `TextFieldState` / `TextInputService` Devanagari composing & grapheme deletion |
| 15 | **Android `WebView`** | Hybrid web apps (e.g., Nepali government portals, Lok Sewa forms) Devanagari input fidelity |

#### 11.1.1 Community-Requested `Nepali - Unicode Phonetic` (`nepali_unicode_phonetic`) Physical-Device QA Checklist
Because headless CI verifies JSON mapping integrity, zero `U+25CC` emission, and exact NFC composition across all 20 reference words (`हाम्रो`, `नेपाली`, `अक्षर`, `काठमाडौं`, `संस्कृति`, `साहित्य`, `विद्यालय`, `श्रद्धा`, `दृष्टि`, `ज्ञान`, `क्षेत्र`, `राष्ट्र`, `कृष्ण`, `प्रज्ञा`, `स्वास्थ्य`, `सङ्गीत`, `संविधान`, `स्वाधीनता`, `विश्वविद्यालय`, `चन्द्रबिन्दु`), physical Android testing is still required to validate visual rendering and OEM IME integration:
- [ ] Enable `Nepali - Unicode Phonetic` from **Settings -> Languages & Layouts** visual cards and verify existing Bakaman, Romanized, Alphabet, and English layouts remain intact.
- [ ] Verify normal and Shift layers render cleanly without clipped diacritics or dotted-circle overlap across compact (360 dp), standard (412 dp), landscape, one-handed, floating, and small height settings.
- [ ] Type `हाम्रो`, `काठमाडौं`, `संस्कृति`, `दृष्टि`, `राष्ट्र`, `विश्वविद्यालय`, and `चन्द्रबिन्दु` directly in **WhatsApp, Messenger, Facebook, Chrome, and Google Keep** and confirm zero `◌` (`U+25CC`) characters appear in committed text.
- [ ] Confirm switching rapidly among Bakaman, Romanized, Unicode Phonetic, Alphabet, and English causes **zero keyboard height jump**.
- [ ] Confirm offline Nepali suggestions appear, swipe typing stays disabled on Unicode Phonetic, password/Incognito fields block learning, and in-place APK upgrades preserve all settings and personal dictionary entries.

#### 11.2 Device Tier Matrix
- **Tier 1 (Affordable Nepal Mass-Market - Primary Performance Target)**: 3–4 GB RAM, entry-level MediaTek/Snapdragon SoC, Android 10–12 (API 29–31), 60 Hz display.
- **Tier 2 (Mid-Range)**: 6–8 GB RAM, Android 13–14 (API 33–34), 90–120 Hz display.
- **Tier 3 (Flagship & Foldable / Tablet)**: 12+ GB RAM, Android 15–16 (API 35–36), large screen / split keyboard.
- **iOS Companion (Weeks 6–14)**: iPhone SE (tight 48–60 MB Keyboard Extension memory ceiling!) + modern Pro iPhone on iOS 17+.

### Layer 12: CI Automation Pipeline (GitHub Actions) **[VERIFIED BASELINE + TARGET]**

**Verified Baseline (`.github/workflows/android.yml`)**: Currently runs ONLY `./gradlew clean assembleDebug` on `ubuntu-latest` with JDK 17 + CMake/Ninja and uploads `app-debug.apk`. It does **not** run unit tests, lint, formatting, license checks, or manifest audits.

**Target Akshar CI Pipeline**:

| CI Job | Trigger | Commands / Checks | Merge Gate |
| --- | --- | --- | --- |
| **1. Build Matrix** | Every PR & push | `./gradlew assembleOfflineDebug assembleVoiceDebug assembleFullDebug` | Required |
| **2. Unit & KMP Tests + Coverage** | Every PR & push | `./gradlew testOfflineDebugUnitTest :core:nepali-linguistics:jvmTest koverXmlReport` | Required |
| **3. Static Analysis & Formatting** | Every PR & push | `./gradlew lintOfflineDebug ktlintCheck detekt` | Required |
| **4. Security & Manifest Gate** | Every PR & push | Merged-manifest zero-`INTERNET` assertion on `offline`, backup-rules check, zero-keystroke-log lint | Required |
| **5. License, Provenance & SBOM** | Every PR & tag | AboutLibraries config validation, asset provenance schema check, `cargo-deny` (if Rust retained), CycloneDX SBOM on release tags | Required |
| **6. Linguistic Dataset & Layout Validation** | PR touching `assets/` or `core/` | JSON schema validation for Bakaman/Romanized layouts, golden 19-word Devanagari & transliteration regression threshold gate | Required |
| **7. Documentation & Link Validation** | PR touching `docs/` or `*.md` | Markdown internal link validator & formatting check | Required |
| **8. iOS KMP & Swift Check** *(Weeks 6+)* | PR touching `core/` or `ios/` | `macos-latest`: `:core:nepali-linguistics:iosSimulatorArm64Test` + `xcodebuild test` | Required (once iOS module lands) |
