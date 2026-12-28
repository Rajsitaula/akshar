# Material 3 Expressive Implementation Report — Android App & Official Website

**Branch:** `feat/material-3-expressive` (not merged, released, or deployed — awaiting approval)  
**Verified CI Run:** [Akshar CI #52134982235](https://github.com/Rajsitaula/akshar/actions/runs/52134982235) (`65133a0b6`) — **5 / 5 jobs green** (`Android Offline/Voice/Full APKs + Unit Tests + lintVital*Release + CycloneDX SBOMs`, `Docs/Privacy/Themes/Provenance`, `Official Website & Lab`, `iOS KMP`, `Component Routing`).

---

## 1. Executive Summary

PR #111 adjusted baseline Material 3 radii and spacing while leaving Android on standard `MaterialTheme`, `PaletteStyle.Neutral`, `ColorSpec.SpecVersion.Default`, inherited FlorisBoard `DEFAULT_GREEN` (`#4CAF50`), and `"Material You"` terminology — and leaving the website on flat `1px` bordered pill controls without tonal elevation or expressive motion.

This implementation delivers a **genuine Material 3 Expressive redesign** across both the Android application and the official Akshar website while combining M3 Expressive with **Apple-inspired visual cleanliness** on the web, preserving **Akshar Parchment** (`#FAF6F0` / `#1B2A4A` / `#C8102E` / `#E0A458`) and **Himalayan Night** (`#121B2E`) brand identities, keeping keyboard typing **0 ms animation-blocking**, and preserving all custom themes, accessibility semantics, reduced-motion preferences, and user settings.

---

## 2. Dependency Compatibility Matrix (Verified Before Upgrading)

Every dependency was audited directly from Google Maven / Maven Central POMs, AAR `aar-metadata.properties`, and Kotlin `sources.jar` before modifying `gradle/libs.versions.toml`:

| Dependency | Before | After | Compatibility Notes |
| --- | --- | --- | --- |
| `androidx.compose:compose-bom` | `2026.03.01` | **`2026.12.00`** (stable) | Resolves stable `androidx.compose.material3:material3:1.5.0`, `ui:1.13.1`, `foundation:1.13.1`, `animation:1.13.1`, and transitive `androidx.graphics:graphics-shapes-android:1.0.1`. |
| `androidx.compose.material3:material3` | `1.4.0` (no stable M3E) | **`1.5.0`** (stable) | First stable Compose Material 3 release stabilizing `MaterialExpressiveTheme`, `MotionScheme.expressive()`, all 15 `*Emphasized` Typography styles, extended `Shapes`, `ButtonGroup`, `ToggleButton`, `FilledTonalToggleButton`, `SplitButtonLayout`, `HorizontalFloatingToolbar`; `@OptIn(ExperimentalMaterial3ExpressiveApi::class)` required only for `LoadingIndicator` / `ContainedLoadingIndicator`. |
| `com.materialkolor:material-kolor-android` | `4.1.1` | **`4.1.1` (kept)** | **Intentionally NOT upgraded to `5.0.1`**: `5.0.1` compiles against `kotlin-stdlib:2.4.10` which is incompatible with Akshar's `kotlin = 2.3.20`. `4.1.1` targets Kotlin `2.3.0` and already ships full `ColorSpec.SpecVersion.SPEC_2025` and `PaletteStyle.Expressive`. |
| `projectCompileSdk` / minor | `36` | **`37.1`** (`compileSdk = 37`, `compileSdkMinor = 1`) | Required by `material3:1.5.0` (`minCompileSdk = 37`) and `ui/animation:1.13.1` (`minCompileMinorSdk = 1`). |
| `projectTargetSdk` / `projectMinSdk` | `36` / `26` | **`36` / `26` (unchanged)** | Zero change to runtime Android 8–16 device compatibility or Play Store target behavior. |
| `android-gradle-plugin` / `kotlin` | `9.5.3` / `2.3.20` | **`9.5.3` / `2.3.20` (unchanged)** | Exceeds `material3:1.5.0`'s `minAndroidGradlePluginVersion = 9.1.0`. |
| Third-party Compose libraries | `jetpref:0.3.0`, `aboutlibraries:14.0.1`, `compose-tooltip:0.2.0-rc02`, `coil:3.4.0` | **All verified compatible** | Compiled cleanly across `offlineDebug`, `voiceDebug`, `fullDebug`, and release `lintVital*Release` with zero binary clashes. |
| Test-only visual/benchmark deps (`testImplementation` only) | — | `robolectric:4.14.1`, `androidx.compose.ui:ui-test-junit4`, `junit4:4.13.2`, `junit-vintage-engine:5.13.4` | Strictly test-scoped (excluded from APK packaging and runtime CycloneDX SBOMs; Apache-2.0 / EPL-2.0 FOSS compliant). |

---

## 3. Component-by-Component Implementation Inventory

### 3.1 Android Core Design System & Dynamic Color Engine

| Module / File | Genuine M3 Expressive Implementation |
| --- | --- |
| `lib/color/.../ColorMappings.kt` | Replaced FlorisBoard `DEFAULT_GREEN` (`#4CAF50`) default with official Akshar brand seeds (`AKSHAR_CRIMSON = #C8102E`, `AKSHAR_INDIGO = #1B2A4A`, `AKSHAR_GOLD = #E0A458`, `AKSHAR_PARCHMENT = #FAF6F0`, `AKSHAR_NIGHT = #121B2E`). Added `expressiveDynamicColorScheme()` using `ColorSpec.SpecVersion.SPEC_2025` + `PaletteStyle.Expressive` anchored to Akshar brand harmony by default (or wallpaper/custom accent when selected). Retained `neutralDynamicColorScheme()` for custom themes that explicitly request Neutral. |
| `lib/color/.../MaterialYouFlags.kt` | Updated default `paletteStyle = PaletteStyle.Expressive` and `specVersion = ColorSpec.SpecVersion.SPEC_2025` while preserving JSON deserialization for saved custom user themes. |
| `lib/compose/.../ReducedMotion.kt` | Added `ReducedMotionScheme` implementing `androidx.compose.material3.MotionScheme` (all 6 spatial/effects specs return `snap()`) and `rememberAksharMotionScheme(reducedMotion)` switching between `MotionScheme.expressive()` and `ReducedMotionScheme`. |
| `lib/compose/.../AksharExpressiveComponents.kt` | Reusable library built directly on `material3:1.5.0`: `AksharConnectedButtonGroup` (`ToggleButton`/`FilledTonalToggleButton` + `ButtonGroupDefaults.connectedLeading/Middle/TrailingButtonShapes()`), `AksharActionButtonGroup` (`ButtonGroup` + `OverflowIndicator`), `AksharSplitActionButton` (`SplitButtonLayout` + `SplitButtonDefaults.Leading/TrailingButton` + `Tonal*`), `AksharFloatingToolbar` (`HorizontalFloatingToolbar`), `AksharLoadingIndicator` & `AksharContainedLoadingIndicator` (`LoadingIndicator`/`ContainedLoadingIndicator` with reduced-motion fallback), `AksharExpressiveSelectableCard` (spring corner morph `18dp <-> 26dp`), and `AksharTonalSectionCard`. |
| `app/apptheme/{Color,Shape,Type,Theme}.kt` | Replaced FlorisBoard green palette with Akshar Parchment & Himalayan Night roles; defined all 30 Typography tokens (15 baseline + 15 `*Emphasized` with matra-safe Devanagari line heights and `0.sp` tracking); defined all 8 Shapes (`extraSmall`..`extraExtraLarge`); migrated `FlorisAppTheme` to real **`MaterialExpressiveTheme`** with `rememberAksharMotionScheme(reducedMotion)`. |
| `ime/theme/FlorisImeTheme.kt` & `lib/snygg/.../SnyggUi.kt` | Migrated `FlorisImeTheme` to real **`MaterialExpressiveTheme`** + `expressiveDynamicColorScheme()` (`SPEC_2025` + `PaletteStyle.Expressive`), strictly memoized via `remember(...)` outside the keystroke draw path. |
| `assets/ime/theme/org.projectakshar.themes.my/*` | Preserved all 6 existing theme IDs (`akshar_day_my`, `akshar_night_my`, `akshar_pure_night_my`, plus borderless variants) for seamless upgrades; declared explicit `SPEC_2025` + `Expressive` `materialYouFlags`, replaced legacy `inversePrimary`/`surfaceDim`/`#5f5f5f` mappings with proper M3E tonal container pairs (`surfaceContainerLowest`/`surfaceContainer`/`surfaceContainerHigh`/`primary`/`onSurfaceVariant`), and updated user-facing `"Material You"` labels in `extension.json`, `values/strings.xml`, and `values-ne/strings.xml` to `"Dynamic M3 Expressive"`. |

### 3.2 Android Screens, Onboarding, Settings, Dialogs & IME Panels

| Surface / File | Upgrade Summary |
| --- | --- |
| `app/setup/AksharHero.kt` | Smooth `primaryContainer -> surfaceContainerLow` tonal gradient surface, `MaterialTheme.shapes.largeIncreased`, `titleLargeEmphasized`, borderless polish. |
| `app/settings/AppLanguageToggle.kt` | Borderless `surfaceContainerHigh` pill container with spring-animated active pill (`AksharMotionSpecs.fastSpatial`) and `labelMediumEmphasized`. |
| `app/settings/HomeScreen.kt` | Replaced heavy `ElevatedCard` shadows with `AksharTonalSectionCard`, upgraded section titles to `titleSmallEmphasized`, replaced hardcoded warning hex colors with theme tonal containers, and upgraded Quick Guide CTA to **`AksharSplitActionButton`** (Tour + quick jump to Themes / Layouts / Nepali Patro). |
| `app/setup/SetupScreen.kt` | Spring-driven step progress bar, `AksharExpressiveSelectableCard` language picker cards, `MaterialTheme.shapes.largeIncreased` icon badges, **`AksharConnectedButtonGroup`** for Day/Night slot and Keyboard Height presets, tonal `AksharTonalSectionCard` sections, and expressive bottom bar. |
| `app/settings/theme/{ThemeScreen,ThemeManagerScreen,ThemePreviewCard,ThemeEditorScreen,EditRuleDialog,SnyggValueIcon}.kt` | Replaced `FilterChip` bars with **`AksharConnectedButtonGroup`** (`Day`/`Night`, `All`/`Day`/`Night`, and `EditRuleDialog` `SnyggSelector` rail), added spring corner morph (`16dp <-> 22dp`) to `ThemePreviewCard`, upgraded FABs/dialog headers to emphasized typography, and memoized `SPEC_2025` color resolution inside `SnyggValueIcon`. |
| `app/settings/localization/{AksharLayoutPresetsUi,LocalizationScreen}.kt` | Corner-morphing tonal layout cards, **`AksharConnectedButtonGroup`** for Normal/Shift layer preview toggle, tonal subtype list card, expressive Extended FAB. |
| `app/calendar/NepaliCalendarScreen.kt` | `AksharTonalSectionCard` calendar and day detail cards, emphasized Nepali date display, and **`AksharSplitActionButton`** (Copy Nepali Date + quick dropdown for all 6 `BsDateInsertFormat` styles + Jump to Today). |
| `app/settings/about/AboutScreen.kt` | Tonal hero card (`headlineMediumEmphasized`), **`AksharActionButtonGroup`** quick links (Changelog / Repository / Privacy Policy), tonal info/license group card. |
| `ime/smartbar/SelectionActionsBar.kt` | Borderless tonal selection & replacement chips with crisp contrast and **0 ms** instant response. |
| `ime/utilities/NepaliUtilitiesPanel.kt` | Expressive pill-morphing utility tabs, date format chips, and snippet category filters fully respecting Snygg custom themes. |
| `ime/media/MediaInputLayout.kt` | Replaced thin bottom underline bar in `MediaPanelTabSwitcher` (Emoji / Stickers / Studio) with an expressive `CircleShape` tonal active pill (0 ms switch). |
| `ime/voice/VoiceInputPanel.kt` | Integrated **`AksharLoadingIndicator`** (with Snygg accent tint & reduced-motion fallback) for `INITIALISING` and `PROCESSING` voice phases. |
| `ime/text/keyboard/TextKeyboardLayout.kt` | **Deliberately untouched on touch/draw hot path** — zero animations block key presses, character commits, candidate taps, or layout switching. |

### 3.3 Website Material 3 Expressive + Apple-Clean Implementation

| Area / Files | Upgrade Summary |
| --- | --- |
| `website/src/app.css` | Full M3E tonal surface container ladder (`--surface-container-lowest`..`--surface-container-highest`), primary/secondary/tertiary container tokens in sRGB + OKLCH (`@supports`), spring spatial/effects motion tokens with `prefers-reduced-motion: reduce` `0ms` snap overrides, shape-morph tokens, emphasized display/headline scale, and tonal `.btn` / `.card` / `.chip` surfaces replacing noisy `1px` borders. Zero raw hex literals in components. |
| `website/src/lib/components/m3e/*` | Created 5 reusable Svelte 5 runes M3E primitives: **`ConnectedButtonGroup`**, **`SplitButton`**, **`FloatingToolbar`**, **`ExpressiveLoadingIndicator`** (GPU-composited organic polygon morphing with static reduced-motion fallback), and **`ExpressiveToggle`** (`chip` pill-morph + `switch`). |
| `Header.svelte` & `Footer.svelte` | Apple-translucent floating sticky bar (`prefers-reduced-transparency` fallback), M3E `--secondary-container` active nav pill, connected `ने / EN` + theme control cluster, tonal `Get Akshar` CTA, and quiet `--surface-container-low` footer. |
| Homepage (`+page.svelte`, `HomeBsCalendar.svelte`, `HomeEmojiStudio.svelte`) | Kept bold centered hero title + 100% edge-to-edge native keyboard; upgraded hero CTA to **`SplitButton`** (`Get Akshar` + Play/GitHub/F-Droid/Compare); upgraded Theme Picker strip (preserving mobile 4-card + Load More) with corner-morphing tonal cards; upgraded `HomeBsCalendar` (keeping equal-height symmetry + future holiday notice) and `HomeEmojiStudio` with **`ConnectedButtonGroup`** and **`ExpressiveLoadingIndicator`**. |
| Virtual Keyboard (`/keyboard`, `NativeAksharKeyboard.svelte`, `ThemesPanel`, `QuickActionsPanel`, `PatroToolsPanel`, `MediaStickersPanel`) | Added Apple-translucent **`FloatingToolbar`** + 6-layout **`ConnectedButtonGroup`** on `/keyboard`; kept `NativeAksharKeyboard` key grid and typing path 100% zero-blocking & edge-to-edge; added inline `ExpressiveLoadingIndicator` during background dictionary load; replaced `"Material You"` wording with `"Dynamic Color (M3 Expressive)"`. |
| Transliteration (`/transliteration`, `WordReportModal.svelte`) | **`FloatingToolbar`** (`Undo`/`Redo`/`Clear`/`NFC`), **`ConnectedButtonGroup`** (`Interactive words` / `Unicode text`), **`SplitButton`** (`Copy` + Shareable/Word/Report), inline **`ExpressiveLoadingIndicator`** for dictionary load, tonal editor wells, and **`ExpressiveToggle`** in `WordReportModal` (preserving unchecked-by-default privacy/CC0 consent). |
| Playground (`/playground`, `RomanNepaliVerifyPanel.svelte`) | **`ConnectedButtonGroup`** across Modes `A`–`J` and Roman–Nepali Verify sub-modes `A`–`D` (`wrap={true}`, 0 px mobile overflow), **`ExpressiveToggle`** session helpers, **`ExpressiveLoadingIndicator`** task/submit loaders, tonal cards & shape-morphing verdict options. |
| Voice Lab (`/voice`, `VoiceStudio`, `VoiceVerifyPanel`, `SpeakerProfileCard`) | **`ConnectedButtonGroup`** (`Read & Record` / `Natural Speech` + playback speed selector), **`ExpressiveToggle`** (`Stop & send automatically`), **`ExpressiveLoadingIndicator`** for Shrota transcription/uploads, preserving streamlined once-per-session `voice-v2` consent and zero WER/CER exposure. |
| Community (`/community`) & Moderation (`/moderate`, `QueuePanel`, `SubmissionReview`, `VoiceAdminPanel`, `TranslitAdminPanel`, `ModerationTermsPanel`, `TasksPanel`, `SnapshotsPanel`) | Hero **`SplitButton`**, leaderboard **`ConnectedButtonGroup`**, borderless tonal pathway cards, moderation section/filter **`ConnectedButtonGroup`**, fast Approve/Reject/Skip **`FloatingToolbar`**, **`ExpressiveToggle`** switches, and **`ExpressiveLoadingIndicator`** states. |

---

## 4. Before vs. After Performance Benchmarks

### 4.1 Website Keyboard & Runtime Benchmarks (Headless Chromium `1440×900` & `375×812`)

| Metric | BEFORE (`main`) | AFTER (`feat/material-3-expressive`) | Delta / Verdict |
| --- | ---: | ---: | --- |
| Virtual Keyboard Key Tap Latency (p50, 36 taps) | `16.70 ms` | **`16.60 ms`** | `-0.10 ms` (1 frame @ 60 Hz; 0 ms blocking) |
| Virtual Keyboard Key Tap Latency (p95, 36 taps) | `29.00 ms` | **`20.70 ms`** | **`-28.6%` faster tail latency** |
| 6-Layout Flag Switch Latency (avg, 6 switches) | `38.90 ms` | **`31.62 ms`** | **`-18.7%` faster** |
| Keyboard Deck Height Stability (`maxHeightDeltaPx`) | `0 px` (`400 px`) | **`0 px` (`400 px`)** | **`0.00` CLS preserved** |
| Horizontal Overflow across all 7 routes (`1440px` & `375px`) | `0 px` | **`0 px`** | Zero overflow across Desktop & Mobile |
| Uncaught JS `pageerror` count | `0` | **`0`** | Clean |
| Client Build Size (`website/build/client`) | `12,831,017 B` | `12,911,898 B` | `+80.9 KB` (`+0.63%` total across 5 new M3E primitives + 25 pages) |

### 4.2 Android Engine & Typing Hot-Path Benchmarks (GitHub Actions `ubuntu-latest`, Run `#52134982235`)

| Benchmark (`TypingPipelineBenchmarkTest` + Akshar Engine Seed Suite) | Measured Result | Hot-Path Impact |
| --- | ---: | --- |
| Legacy `neutralDynamicColorScheme` (`Default`, `Neutral`) p50 / p95 | `552.2 µs` / `918.3 µs` | Runs once on theme init |
| New `expressiveDynamicColorScheme` (`SPEC_2025`, `Expressive`) p50 / p95 | `7.48 ms` / `9.33 ms` | **Memoized via `remember(...)`** in `Theme.kt`, `FlorisImeTheme.kt`, `SnyggUi.kt`, `SnyggValueIcon.kt` — **0 µs per keystroke** |
| `DevanagariUnicodeComposer.compose` avg per keystroke (10,000 ops) | **`703.2 ns` (`0.0007 ms`)** | Sub-microsecond direct Devanagari commit |
| `RomanizedNepaliTransliterator.transliterate` p50 / p95 (2,000 words) | **`139.7 µs` / `416.9 µs`** | `< 0.5 ms` p95 word transliteration |
| `PreetiHalfShiftKeyMapper.typeSequence` avg per word (1,000 words) | **`4.40 µs`** | Zero regression |
| `BikramSambatCalendar.bsFromEpochDay` avg (2,000 lookups) | **`2.83 µs`** | Zero regression |
| Akshar Engine Overall Prediction Latency (p50 / p95 / p99) | **`0.87 ms` / `5.43 ms` / `11.10 ms`** | Passed `check_regression.py` vs pinned baseline (`99.17%` word top-1, `100%` sentence top-1, `15.74 MB` RSS) |

---

## 5. Verification Gates Passed

- **Android CI (`Build Offline & Full APKs + KMP & Android Unit Tests`):**
  - Built `app-offline-debug.apk`, `app-voice-debug.apk`, `app-full-debug.apk` with zero errors.
  - Passed `:core:nepali-linguistics:jvmTest`, `:lib:kotlin:test`, `:app:testOfflineDebugUnitTest`, `:app:testVoiceDebugUnitTest`, `:app:testFullDebugUnitTest` (including all 10 Robolectric Native Graphics before/after Compose screenshot tests and `TypingPipelineBenchmarkTest`).
  - Passed `:app:lintVitalOfflineRelease`, `:app:lintVitalVoiceRelease`, `:app:lintVitalFullRelease`.
  - Passed strict permission matrix & zero-`INTERNET` / zero-`RECORD_AUDIO` manifest checks on Strict Offline and zero-`INTERNET` check on Offline Complete.
  - Passed reproducible CycloneDX 1.5 SBOM generation and compliance validation across all 5 SBOM targets.
- **Website CI & Local Checks:**
  - `svelte-check`: `0` errors, `0` warnings.
  - `vitest`: `359` passed, `5` skipped (Postgres-only), `0` failed.
  - `npm run build` (`@sveltejs/adapter-node`): clean build.
  - `node scripts/web/sync-keyboard-assets.mjs --check`: `66 files, 0 stale`.
- **Monorepo Governance & Compliance:**
  - `tools/themes/test_theme_art.py`, `tools/fdroid/validate_fdroid.py`, `tools/provenance/sync.py --check`, `tools/sbom/test_sbom.py`, `scripts/ci/check_private_corpus.py`, `scripts/wiki/validate.py`, and iOS KMP XCFramework + Simulator build all passed.
