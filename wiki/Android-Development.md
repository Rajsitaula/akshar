# Android Development

This guide covers developing, building, and testing the Android flagship **Akshar Keyboard** (`:app`, `:lib/*`, and `:core:nepali-linguistics`) derived from FlorisBoard (`2a44855c`).

---

## Pinned Android Toolchain

<!-- AKSHAR:GENERATED:START id="android-toolchain" -->
| Component | Version / Value | Source |
| :--- | :--- | :--- |
| **Version Name / Code** | `0.9.0-alpha.1` (`10`) | [`gradle.properties`](https://github.com/Rajsitaula/akshar/blob/main/gradle.properties) |
| **Application ID** | `org.projectakshar.keyboard` (`.debug` on debug builds) | [`gradle.properties`](https://github.com/Rajsitaula/akshar/blob/main/gradle.properties) |
| **Android SDK Levels** | `minSdk` `26` · `targetSdk` `36` · `compileSdk` `36` | [`gradle.properties`](https://github.com/Rajsitaula/akshar/blob/main/gradle.properties) |
| **Gradle Wrapper** | `9.6.0` | [`gradle/wrapper/gradle-wrapper.properties`](https://github.com/Rajsitaula/akshar/blob/main/gradle/wrapper/gradle-wrapper.properties) |
| **Android Gradle Plugin (AGP)** | `9.5.3` | [`gradle/libs.versions.toml`](https://github.com/Rajsitaula/akshar/blob/main/gradle/libs.versions.toml) |
| **Kotlin** | `2.3.20` | [`gradle/libs.versions.toml`](https://github.com/Rajsitaula/akshar/blob/main/gradle/libs.versions.toml) |
| **JDK** | `17` | [`gradle/tools.versions.toml`](https://github.com/Rajsitaula/akshar/blob/main/gradle/tools.versions.toml) |
| **Android Build Tools** | `36.0.0` | [`gradle/tools.versions.toml`](https://github.com/Rajsitaula/akshar/blob/main/gradle/tools.versions.toml) |
| **CMake / NDK** | CMake `4.1.2` · NDK `29.0.14206865` | [`gradle/tools.versions.toml`](https://github.com/Rajsitaula/akshar/blob/main/gradle/tools.versions.toml) |
| **Rust Toolchain** | `1.93.0` (rustup `1.28.2`) | [`gradle/tools.versions.toml`](https://github.com/Rajsitaula/akshar/blob/main/gradle/tools.versions.toml) |
| **Jetpack Compose BOM** | `2026.03.01` | [`gradle/libs.versions.toml`](https://github.com/Rajsitaula/akshar/blob/main/gradle/libs.versions.toml) |
| **Room / KSP / Kotest** | Room `2.8.4` · KSP `2.3.6` · Kotest `6.1.11` | [`gradle/libs.versions.toml`](https://github.com/Rajsitaula/akshar/blob/main/gradle/libs.versions.toml) |
<!-- AKSHAR:GENERATED:END id="android-toolchain" -->

---

## Product Flavors & Build Types

Defined in [`app/build.gradle.kts`](https://github.com/Rajsitaula/akshar/blob/main/app/build.gradle.kts):

- **Flavor Dimension (`edition`):**
  - `offline` (`BuildConfig.IS_OFFLINE_EDITION = true`): Strict Offline Edition. Merged manifest is CI-verified to contain **zero `INTERNET`** and **zero `RECORD_AUDIO`** permissions.
  - `full` (`BuildConfig.IS_OFFLINE_EDITION = false`): Full Edition. Declares `RECORD_AUDIO` exclusively in [`app/src/full/AndroidManifest.xml`](https://github.com/Rajsitaula/akshar/blob/main/app/src/full/AndroidManifest.xml) for opt-in in-IME Voice Typing.
- **Build Types:** `debug` (`.debug` suffix, coexists with release builds and FlorisBoard), `beta` (`.beta`, R8 minified), `release` (R8 minified + resource shrinking), `benchmark` (`.bench`).

```bash
# Assemble both Android Alpha debug APKs
./gradlew assembleOfflineDebug assembleFullDebug

# Run KMP engine tests, pure Kotlin lib tests, and Android unit tests for both flavors
./gradlew :core:nepali-linguistics:jvmTest :lib:kotlin:test
./gradlew :app:testOfflineDebugUnitTest :app:testFullDebugUnitTest
```

Output APKs:
- `app/build/outputs/apk/offline/debug/app-offline-debug.apk`
- `app/build/outputs/apk/full/debug/app-full-debug.apk`

### Neural transliteration is part of every build

There is no separate neural build any more. Every edition and build type carries the TransliterationLM `v8_compact` model files (MIT, in the repository under `app/src/neuralModel/`, nothing is downloaded) and links ONNX Runtime 1.22.0 as a prebuilt library from Maven Central, for ARM devices only. In the Strict Offline flavor the runtime runs the transliteration model and nothing else, and no permission is added: Strict Offline keeps zero `INTERNET` and zero `RECORD_AUDIO`. The debug build is **Akshar Debug** (`org.projectakshar.keyboard.debug`) again.

The user setting "Neural transliteration" (Settings, Typing) is on by default and can be switched off; off is the rule-based engine exactly as before. The rule-based engine stays the immediate candidate generator and the fallback: the row that replaces its row is ranked by the core's neural-primary ranker (`NeuralPrimaryCoordinator`), and a typed English word keeps the first cell. If the runtime or a model file cannot be loaded (an x86 device, a damaged package, a failed checksum), the keyboard types with the rule engine, does not crash, and Devtools, "Neural transliteration", names the reason.

Debug builds also carry 40 reference answers for the parity self-test of the developer tools (Devtools, "Run the parity self-test"), which tells whether a phone computes the candidates the model was measured with. The developer tools also hold one ranking experiment, off by default ("Experiment: transliterate English proper names"). Details, guarantees and what is not measured yet: [`docs/architecture/NEURAL_TRANSLITERATION_RUNTIME.md`](https://github.com/Rajsitaula/akshar/blob/main/docs/architecture/NEURAL_TRANSLITERATION_RUNTIME.md).

---

## Key Android Subsystems & Code Locations

| Subsystem | Location | Engineering Notes |
| :--- | :--- | :--- |
| **Shared Linguistic Core Bridge** | `app/src/main/kotlin/.../ime/nlp/nepali/AksharLinguisticsStore.kt` | Loads `ne_NP/akshar_ne_v1.akd` (136k, TSV fallback) & `en_US/akshar_en_v1.tsv` (58k), hydrates Room & Android System User Dictionaries across Nepali, English, and all-language entries into `UserLexiconOverlay` without cross-locale eviction, keys Glide/NLP caches on `Snapshot.version`, tracks in-memory Romanized explicit picks, and feeds `NepaliRomanizedProvider`, `NepaliDevanagariProvider`, and `LatinLanguageProvider`. |
| **Flag Language Switch & Subtypes** | `AksharSubtypeDisplay.kt`, `AksharDefaultSubtypes.kt`, `SubtypeManager` | Maps `🇳🇵`, `🇺🇸→🇳🇵`, `🇳🇵अ`, `🇺🇸` badges & distinct spacebar labels; tap cycles Akshar subtypes, long-press opens Akshar Subtype Picker, Spacebar long-press triggers `SHOW_INPUT_METHOD_PICKER`. |
| **Layouts & Nepali Assets** | `app/src/main/assets/ime/keyboard/`, `specs/layouts/` | `nepali_bakaman`, `nepali_bakaman_preeti`, `nepali_romanized`, `nepali_alphabet`, Nepali numerals/symbols, and 4 Akshar Snygg v2 themes (`app/src/main/assets/ime/theme/`). |
| **Editor & 1-Tap Undo** | `EditorInstance.kt`, `AbstractEditorInstance.kt` | Race-free `tryRevertLastCommittedCandidate` + `replaceTextBeforeCursor` for immediate Backspace undo of auto-committed corrections/transliterations, plus reverted-word auto-commit suppression. |
| **Flavor-Isolated Voice Typing** | `VoiceInputPanel.kt`, `VoiceInputController.kt`, `VoicePermissionActivity.kt` | Uses `BuildConfig.IS_OFFLINE_EDITION` to gate `SpeechRecognizer` (`ne-NP` / `en-US`) strictly to `full` while showing a privacy notice + system voice IME handoff in `offline`. Blocked in password fields. |
| **Offline Handwriting & Utilities** | `HandwritingInputPanel.kt`, `StrokeTemplateHandwritingRecognizer.kt`, `TextEditingPanel.kt`, `NepaliUtilitiesPanel.kt`, `BsMonthCalendar.kt`, `BsMonthCalendarModel.kt`, `app/calendar/NepaliCalendarScreen.kt`, `app/widget/BsDateWidgetProvider.kt` | 100% offline pure-Kotlin stroke recognizer, 4×4 akshara-safe cursor/selection pad, Bikram Sambat month calendar (shared by the keyboard date tool and the in-app Nepali calendar screen) and the home screen Nepali date widget (RemoteViews, midnight refresh without new permissions), Nepali snippets, numeral converter, and clean-room Preeti ↔ Unicode converter. |
| **Privacy & Security Hardening** | `PersonalizationPrivacyGate.kt`, `ClipboardManager.kt`, `NlpManager.kt`, `ZipUtils.kt`, `res/xml/backup_rules.xml`, `res/xml/data_extraction_rules.xml`, `Devtools*` | Centralizes sensitive-field and Incognito gating (including `IME_FLAG_NO_PERSONALIZED_LEARNING` even when Incognito is Forced Off); suppresses clipboard capture/media/suggestions in Incognito, `IME_FLAG_NO_PERSONALIZED_LEARNING`, password/PIN, and `EXTRA_IS_SENSITIVE`; hardens `ZipUtils` against Zip-Slip & streamed Zip-Bombs; excludes `floris_user_dictionary` from cloud backup and device transfer; gates Devtools behind `BuildConfig.DEBUG`. |
| **Nepali UI Localization** | `app/src/main/res/values-ne/strings.xml` | Complete Nepali companion app UI localization (1,015 entries). |

---

## Upstream-Friendly Development Guidelines

1. **Preserve Package Boundaries:** Keep inherited FlorisBoard files under `dev.patrickgold.florisboard` so upstream bug fixes remain easy to cherry-pick ([ADR-0003](https://github.com/Rajsitaula/akshar/blob/main/docs/adr/0003-branding-and-coexistence.md)). Place platform-independent Nepali logic inside `:core:nepali-linguistics` (`org.akshar.linguistics.*`).
2. **Preserve Copyright Headers:** Never remove `The FlorisBoard Contributors` or AOSP headers. Append `Modified 2026 by The Akshar Contributors` directly beneath on modified upstream files; add `Copyright (C) 2026 The Akshar Contributors` (Apache-2.0) to new files.
3. **Never Add Network Libraries to Base `:app`:** Coil (`3.4.0`) intentionally omits `coil-network-*`. Verify merged `offlineDebug` manifests contain zero `INTERNET` and zero `RECORD_AUDIO` permissions before opening a PR.
4. **Physical-Device Verification:** Headless CI runs JVM/Android unit tests and builds APKs, but cannot run Android emulators. Test Devanagari composition, Bakaman layout ergonomics, WebView editing, and TalkBack accessibility on real Android devices whenever modifying IME UI or `EditorInstance`.

---

## Related Wiki Pages & Source Links

- **Wiki:** [Build From Source](Build-From-Source) · [Testing](Testing) · [Akshar Keyboard](Akshar-Keyboard) · [Akshar Engine](Akshar-Engine) · [Upstream FlorisBoard](Upstream-FlorisBoard)
- **Repository:** [`app/build.gradle.kts`](https://github.com/Rajsitaula/akshar/blob/main/app/build.gradle.kts) · [`docs/ARCHITECTURE.md`](https://github.com/Rajsitaula/akshar/blob/main/docs/ARCHITECTURE.md) · [`docs/COMPATIBILITY.md`](https://github.com/Rajsitaula/akshar/blob/main/docs/COMPATIBILITY.md)
