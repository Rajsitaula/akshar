# Material 3 Expressive Implementation & Final Pre-Merge Verification Report

**Branch:** `feat/material-3-expressive` (synced with `origin/main` `ba9f116b7` — zero diverged commits; not merged, released, or deployed pending explicit approval)  
**Pre-cleanup CI Run:** [Akshar CI #52134982235](https://github.com/Rajsitaula/akshar/actions/runs/52134982235) (`65133a0b6`) — **5 / 5 jobs green** (`Android Offline/Voice/Full APKs + Unit Tests + lintVital*Release + CycloneDX SBOMs`, `Docs/Privacy/Themes/Provenance`, `Official Website & Lab`, `iOS KMP`, `Component Routing`).

---

## 1. Executive Summary

PR #111 adjusted baseline Material 3 radii and spacing while leaving Android on standard `MaterialTheme`, `PaletteStyle.Neutral`, `ColorSpec.SpecVersion.Default`, inherited FlorisBoard `DEFAULT_GREEN` (`#4CAF50`), and `"Material You"` terminology — and leaving the website on flat `1px` bordered pill controls without tonal elevation or expressive motion.

This branch delivers:
1. **Genuine Material 3 Expressive** across Android (`MaterialExpressiveTheme`, `MotionScheme.expressive()`, `SPEC_2025` + `PaletteStyle.Expressive`, 30 Typography styles including all 15 `*Emphasized`, 8 Shapes, connected button groups, split buttons, floating toolbars, morphing loading indicators, tonal surface hierarchy, Akshar brand seeds) and the official website (M3E + Apple-clean restraint preserving **Akshar Parchment** and **Himalayan Night**).
2. **Real Android Typing-Lag Root-Cause Fix (discovered during final pre-merge audit):** Eliminated a genuine UI-thread blocking bug where `NlpManager.preload()` held a global `providers` coroutine `Mutex` during dictionary/model loading while **every keystroke** (`commitChar`, `commitTextInternal`, `finalizeComposingText`, `deleteBackwards`, `deleteForwards`, `setSelection`, `refreshComposing`, `replaceTextBeforeCursor`, `handleStartInput`, `clearSuggestions`) executed `runBlocking` on the Android Main Thread waiting on `providers.withLock` or `internalSuggestionsGuard`.
3. **Full Preservation & Cleanup:** Compact default-off keypress popup, genuinely distinct Bakaman vs. Preeti Half Shift layouts (Android + Web parity), 100% preservation of all recent PR #111–#116 work, custom themes, accessibility, reduced motion, and user preferences, dead-code removal (`Color.kt`, `ColorScheme.amoled()`, `DEFAULT_GREEN`, unused `kotlinx-coroutines-core` alias), and a reproducible-build fix (`utils/repr_build` updated for `platforms;android-37.1`).

---

## 2. Measurement Environment Boundaries (Explicit Disclosure)

To prevent overstating performance results, every metric in this report is labeled by its exact measurement environment:

| Environment | What Was Measured | What Was NOT Measured |
| --- | --- | --- |
| **GitHub Actions Linux JVM** (`ubuntu-latest`) | KMP engine benchmark (`99.17%` word top-1, `100%` sentence top-1, `15.74 MB` RSS), `TypingPipelineBenchmarkTest` microbenchmarks, debug APK sizes across all 3 editions, `lintVital*Release`, CycloneDX SBOMs. | Not Android ART runtime; cross-run JVM timings between AWS and Azure CI runners cannot be compared directly for microsecond latency deltas. |
| **Robolectric Native Graphics** (`sdk = 35`) | 10 before/after Android Compose UI PNG renders (`412×915 xxhdpi`), layout/a11y/theme composition, `PreetiHalfShiftLayoutAssetTest`, `AksharPopupGeometryTest`. | Not hardware GPU rasterization, SurfaceFlinger frame pacing, or touch compositor latency. |
| **Headless Chromium** (`1440×900` & `375×812`) | Website before/after tap latency (`p50`/`p95`), 6-layout flag-switch latency, `0.00` CLS deck stability, `0 px` overflow across 7 routes, client bundle size. | Desktop/mobile web engine only; not Android IME. |
| **Android Emulator** | **Not run** (unavailable on ARM64 Linux host without local Android SDK/emulator). | Cold-start time, Compose UI frame timing, memory PSS on emulated ART. |
| **Physical Android Device** | **Not run** (no physical device attached to host). | Real-world keyboard startup time, live memory PSS/RSS, CPU%, jank/frame drops, touch-to-pixel latency, and ONNX neural latency on budget ARM phones remain **unmeasured** until verified on hardware. |

---

## 3. APK Sizes & Performance Comparison vs. Production (`main` / `v0.9.0-alpha.2`)

### 3.1 Debug APK Sizes — `main` (`ba9f116b7`, CI `#52068047207`) vs. M3E (`65133a0b6`, CI `#52134982235`)

| Edition | `main` Debug APK | M3E Debug APK | Delta | `v0.9.0-alpha.2` Release APK (Minified Reference) |
| --- | ---: | ---: | ---: | ---: |
| **Strict Offline** (`offline`) | `53,215,393 B` (`50.75 MB`) | `53,874,770 B` (`51.38 MB`) | **`+659.4 KB` (`+1.24%`)** | `31.45 MB` (not rebuilt in debug CI) |
| **Offline Complete** (`voice`, Play) | `77,945,413 B` (`74.33 MB`) | `78,599,425 B` (`74.96 MB`) | **`+654.0 KB` (`+0.84%`)** | `62.65 MB` (not rebuilt in debug CI) |
| **Full** (`full`, GitHub) | `77,945,926 B` (`74.33 MB`) | `78,598,971 B` (`74.96 MB`) | **`+653.0 KB` (`+0.84%`)** | `62.65 MB` (not rebuilt in debug CI) |

The `~655 KB` debug APK increase comes from upgrading `compose-bom` (`2026.03.01` → `2026.12.00` / `material3:1.5.0` + `graphics-shapes-android:1.0.1`). R8-minified release APK/AAB deltas are expected to be smaller but have not yet been measured because release bundles are built on tag/Play workflows.

### 3.2 Typing-Lag Root-Cause Investigation & Concrete Fixes

**Already resolved in PR #111 (verified present on this branch):**
- Removed per-touch `MotionEvent` cloning & coroutine `Channel` hop in `TextKeyboardLayout.kt`; decoupled `desiredKey` geometry `remember(...)` from Shift/evaluator state so Shift taps never re-layout keys or reload glide vocabulary.
- Replaced `runBlocking` + `guardedByLock` in `InputEventDispatcher.kt` (`sendDown`/`sendUp`) and `ExpectedContentQueue` (`AbstractEditorInstance.kt`) with `synchronized`.
- Replaced `cache4k` + `GuardedByLock` in `BreakIteratorGroup.kt` with `ConcurrentHashMap` + `synchronized` + ASCII fast-path.
- Moved `View.performHapticFeedback` directly onto the calling UI thread in `InputFeedbackController.kt`.
- Added `NEURAL_STAGE2_DEBOUNCE_MS = 45L`, `lastSuggestionJob?.cancel()`, and `trimMemory(level)` in `NlpManager.kt`, plus precomputed tensor names and reusable direct `ByteBuffer` KV caches in `OrtSeq2SeqRuntime.kt`.

**Additional residual typing-lag bugs uncovered and fixed in this final audit:**
1. **`NlpManager.providers` Global Mutex Contention (`NlpManager.kt`):** The immutable 3-provider map was wrapped in `guardedByLock { mapOf(...) }`. During keyboard startup and layout switches, `preload(subtype)` held `providers.withLock` across `createIfNecessary()` + `preload(subtype)` (loading the 5.5 MB Nepali dictionary and dictionaries/models). Simultaneously, **every keystroke** on the UI thread entered `runBlocking { content.generateCopy(...) }` → `determineLocalComposing(...)` → `providers.withLock`, blocking the Android Main Thread until background preload completed. **Fix:** Replaced `providers` with a lock-free immutable `Map` (keeping per-provider `lifecycleMutex` solely inside `ProviderInstanceWrapper.createIfNecessary`/`destroyIfNecessary`) and made `getSpellingProvider`, `getSuggestionProvider`, `determineLocalComposing`, and `providerForcesSuggestionOn` synchronous and lock-free.
2. **11 Per-Keystroke `runBlocking` Event Loops on the Main Thread (`AbstractEditorInstance.kt`, `EditorInstance.kt`, `NlpManager.kt`):** Eliminated all 7 `runBlocking` blocks in `AbstractEditorInstance.kt` (`handleStartInput`, `setSelection`, `commitChar`, `commitTextInternal`, `finalizeComposingText`, `refreshComposing`, `replaceTextBeforeCursor`), all 4 in `EditorInstance.kt` (`deleteBackwards`, `deleteForwards`, `setSelectionSurrounding`), and 3 in `NlpManager.kt` (`providerForcesSuggestionOn`, `suggestDirectly`, `clearSuggestions` — replacing `internalSuggestionsGuard = Mutex()` with `synchronized(internalSuggestionsLock)`).

**Remaining structural / unverified typing-lag risks (honest limitations):**
- Real-device measurement on low-end Android phones is still required to confirm zero frame drops during fast typing, Shift toggles (where `KeyboardManager.updateActiveEvaluators` recomputes `key.compute()` for all keys and emits a new `activeEvaluator`), and Stage-2 neural transliteration under memory pressure.
- `SnyggBox` inside `TextKeyButton` still runs a Compose-based `SnyggTheme` style lookup per pressed state change (scoped to the pressed key via `Key.isPressed` snapshot state, not full keyboard re-layout).

### 3.3 JVM & Website Benchmark Summary

| Scope & Metric | Baseline (`main`) | After (`feat/material-3-expressive`) | Environment |
| --- | ---: | ---: | --- |
| KMP Engine Accuracy (word top-1 / sentence top-1 / spelling) | `99.17%` / `100.00%` / `95.00%` | `99.17%` / `100.00%` / `95.00%` | GitHub Actions JVM |
| KMP Engine RSS Memory / Dictionary Size | `15.74 MB` / `5,503,060 B` | `15.74 MB` / `5,503,060 B` | GitHub Actions JVM |
| `DevanagariUnicodeComposer.compose` avg (10k ops) | — | `703.2 ns` (`0.0007 ms`) | Same-JVM (`TypingPipelineBenchmarkTest`) |
| `RomanizedNepaliTransliterator.transliterate` p50 / p95 | — | `139.7 µs` / `416.9 µs` | Same-JVM (`TypingPipelineBenchmarkTest`) |
| `PreetiHalfShiftKeyMapper.typeSequence` / `BikramSambatCalendar` avg | — | `4.40 µs` / `2.83 µs` | Same-JVM (`TypingPipelineBenchmarkTest`) |
| Dynamic color generation (theme init, memoized via `remember()`) | `552.2 µs` p50 (`Neutral`/`Default`) | `7.48 ms` p50 (`Expressive`/`SPEC_2025`, `0 µs`/key) | Same-JVM (`TypingPipelineBenchmarkTest`) |
| Web Key Tap Latency (p50 / p95, 36 taps) | `16.70 ms` / `29.00 ms` | **`16.60 ms` / `20.70 ms` (`-28.6%` p95)** | Headless Chromium (`1440×900`) |
| Web 6-Layout Switch Avg / Deck CLS / Overflow | `38.90 ms` / `0 px` / `0 px` | **`31.62 ms` (`-18.7%`) / `0 px` / `0 px`** | Headless Chromium (`1440×900` & `375×812`) |
| Web Client Build Size (`website/build/client`) | `12,831,017 B` | `12,911,898 B` (`+80.9 KB` / `+0.63%`) | Local `vite build` |

---

## 4. Dependency Compatibility Matrix (`compileSdk 37.1`, Play, F-Droid, 3 Editions)

| Dependency / Config | Before | After | Store & Edition Compatibility |
| --- | --- | --- | --- |
| `androidx.compose:compose-bom` / `material3` | `2026.03.01` / `1.4.0` | **`2026.12.00` / `1.5.0` (stable)** | Pure Apache-2.0 Google Maven; compatible across `offline`, `voice`, `full`. |
| `com.materialkolor:material-kolor-android` | `4.1.1` | **`4.1.1` (kept)** | Targets Kotlin `2.3.x` (compatible with Akshar's Kotlin `2.3.20`; `5.0.1` requires Kotlin `2.4.10`). Ships `SPEC_2025` + `PaletteStyle.Expressive`. |
| `compileSdk` / `targetSdk` / `minSdk` | `36` / `36` / `26` | **`37.1` / `36` / `26`** | Required by `material3:1.5.0` & `ui:1.13.1`. Target/Min SDK unchanged; Google Play API 36 requirement satisfied. Updated CI workflows (`android.yml`, `play-aab.yml`, `release.yml`), `wiki/Build-From-Source.md`, and `utils/repr_build/{Dockerfile,run.sh}` to install `platforms;android-37.1`. |
| Three Editions & Permissions | Strict Offline / Offline Complete (Play) / Full | **Preserved verbatim** | `offline` (zero `INTERNET`, zero `RECORD_AUDIO`), `voice` (zero `INTERNET`, `RECORD_AUDIO` + on-device Shrota + Android on-device English), `full` (optional system fallback with consent). Verified by `scripts/ci/permission_matrix.py`. |
| F-Droid & Reproducible Builds | `dependenciesInfo = false`, zero GMS/Firebase | **Verified (`validate_fdroid.py` green)** | Self-hosted F-Droid repo unaffected; official `fdroiddata` submission remains on hold due to prebuilt ONNX Runtime (`v0.9.0-alpha.1` owner decision). |

---

## 5. Key Functional & Cleanup Verifications

- **Keypress Popup Default-Off & Compact:** `AppPrefs.kt` `popupEnabled` defaults to `false`; `AksharPopupGeometry.kt` enforces compact `1.22×` portrait / `1.16×` landscape height and `1.12×–1.18×` width when manually enabled (tested by `AksharPopupGeometryTest`). Web `NativeAksharKeyboard.svelte` also defaults `showKeyPressPopup = false`.
- **Bakaman vs. Preeti Half Shift Parity (Android + Web):** Genuinely distinct on both platforms (`4` unshifted diffs, `34` shifted diffs, direct half-consonant shifted keys with halant `्`, distinct `charactersMod` & `ne-bakaman.json`/`ne-preeti.json` popup mappings, and `preetiFullMode = true` Unicode composition). Verified by `PreetiHalfShiftLayoutAssetTest` on Android and `generatedAssets.test.ts` / `layoutEngine.test.ts` on Web.
- **Accessibility, Custom Themes, Dynamic Colors & Reduced Motion:** `LocalReducedMotion` + `ReducedMotionScheme` (Android) and `@media (prefers-reduced-motion: reduce)` `0ms` snap overrides (Web); `migrateLegacyThemeId` & `MaterialYouFlags` JSON backward compatibility preserved; all 16 static themes + 6 dynamic themes + user `.flex` themes preserved; `AppPrefs` defaults untouched.
- **Codebase Cleanup Completed:** Deleted dead `app/apptheme/Color.kt` (71 unused constants), removed unused `ColorScheme.amoled()` in `Theme.kt`, removed legacy `DEFAULT_GREEN` from `lib/color/ColorMappings.kt`, removed unused `kotlinx-coroutines-core` alias in `gradle/libs.versions.toml`, and updated remaining `"Material You"` / `"FlorisBoard"` comment remnants in `ThemePreviewCard.kt`, `sync-keyboard-assets.mjs`, `generatedAssets.test.ts`, and `strings.xml`.
