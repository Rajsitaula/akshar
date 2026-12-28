# Changelog

All notable changes to **Akshar (अक्षर)** are tracked canonically in [`CHANGELOG.md`](https://github.com/Rajsitaula/akshar/blob/main/CHANGELOG.md) following [Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

---

## Recent Changes

<!-- AKSHAR:GENERATED:START id="changelog-recent" -->
### [Unreleased]

See [`CHANGELOG.md`](https://github.com/Rajsitaula/akshar/blob/main/CHANGELOG.md) for complete details.

### [0.9.0-alpha.3] - 2026-12-28

- **Compose Material 3 Expressive (`compose-bom:2026.12.00` / `material3:1.5.0`, `compileSdk 37.1`, `targetSdk 36`, `minSdk 26`)**: migrated `FlorisAppTheme` and `FlorisImeTheme` to real `MaterialExpressiveTheme`, `MotionScheme.expressive()`, and `ReducedMotionScheme` (honoring system reduced motion with instant `snap()` transitions). Replaced legacy FlorisBoard green (`#4CAF50`) with Akshar's brand harmony (`AKSHAR_CRIMSON`, `AKSHAR_INDIGO`, `AKSHAR_GOLD`, `AKSHAR_PARCHMENT`, `AKSHAR_NIGHT`) using `ColorSpec.SpecVersion.SPEC_2025` and `PaletteStyle.Expressive`, memoized via `remember(...)` (`0 µs` per keystroke).
- **Expressive components & upgraded dynamic themes**: added 30 Typography tokens (15 baseline + 15 `*Emphasized` Devanagari-safe styles), 8 Shapes, and `AksharExpressiveComponents` (`AksharConnectedButtonGroup`, `AksharSplitActionButton`, `AksharFloatingToolbar`, `AksharLoadingIndicator`, tonal cards) across Onboarding, Settings Home, Theme Picker & Editor, Layouts, Nepali Patro, About, Smartbar, Media tabs, and Voice Input Panel while keeping the key-press path `0 ms` animation-blocking. Upgraded all 6 dynamic themes in `org.projectakshar.themes.my` (`SPEC_2025` + `Expressive`) while preserving existing theme IDs, custom `.flex` themes, and user preferences.
- **Website Material 3 Expressive + Apple-Clean (`projectakshar.org`)**: added M3E tonal surface ladder, spring motion tokens (`0 ms` under `prefers-reduced-motion: reduce`), and 5 Svelte 5 primitives (`ConnectedButtonGroup`, `SplitButton`, `FloatingToolbar`, `ExpressiveLoadingIndicator`, `ExpressiveToggle`) across Homepage, edge-to-edge native virtual keyboard, `/transliteration`, `/playground`, `/voice`, `/community`, and `/moderate`.
- **Eliminated startup & layout-switch UI-thread blocking (`NlpManager.kt`)**: replaced `providers = guardedByLock { mapOf(...) }` (whose global coroutine `Mutex` blocked keystroke `determineLocalComposing` lookups while background `preload()` loaded the 5.5 MB Nepali dictionary) with a lock-free immutable `Map` and per-provider `lifecycleMutex`, and replaced `internalSuggestionsGuard = Mutex()` with `synchronized(internalSuggestionsLock)`.
- **Removed 14 main-thread `runBlocking` event loops**: made `determineLocalComposing`, `generateContent`, `generateCopy`, `deleteAroundCursor`, and `BreakIteratorGroup.measure*WordsSync` synchronous, removing all 7 `runBlocking` blocks from `AbstractEditorInstance.kt`, all 4 from `EditorInstance.kt`, and 3 from `NlpManager.kt`.
- **Cleanup & tooling**: deleted dead `app/apptheme/Color.kt`, unused `ColorScheme.amoled()`, `DEFAULT_GREEN`, and unused `kotlinx-coroutines-core` catalog alias; fixed `utils/repr_build/{Dockerfile,run.sh}` for `platforms;android-37.1`.
- **Play Console checklist**: [`docs/releases/PLAY_CONSOLE_v0.9.0-alpha.3.md`](https://github.com/Rajsitaula/akshar/blob/main/docs/releases/PLAY_CONSOLE_v0.9.0-alpha.3.md).
- **Playground Voice Collection & Blind Verification (#115)**: added `Read & Record` + `Natural Speech` (with Shrota draft transcription), automated audio quality & moderation checks, blind community verification, admin review dashboard, and speaker-disjoint dataset exports.
- **Roman–Nepali Transliteration Dataset Pipeline (#116)**: added offline generation/validation pipeline (`tools/translit-dataset/`), Playground Mode J community verification (`Roman–Nepali Verification`), and `/moderate` dataset analytics & split-safe exports.

*Full history: [`CHANGELOG.md`](https://github.com/Rajsitaula/akshar/blob/main/CHANGELOG.md)*
<!-- AKSHAR:GENERATED:END id="changelog-recent" -->

---

## Related Wiki Pages & Source Links

- **Wiki:** [Releases](Releases) · [Development Progress](Development-Progress) · [Roadmap](Roadmap)
- **Repository:** [`CHANGELOG.md`](https://github.com/Rajsitaula/akshar/blob/main/CHANGELOG.md) · [Release Notes (`v0.4.0-alpha.1`)](https://github.com/Rajsitaula/akshar/blob/main/.github/release-notes/v0.4.0-alpha.1.md) · [Release Notes (`v0.3.0-alpha.1`)](https://github.com/Rajsitaula/akshar/blob/main/.github/release-notes/v0.3.0-alpha.1.md) · [Release Notes (`v0.2.0-alpha.1`)](https://github.com/Rajsitaula/akshar/blob/main/.github/release-notes/v0.2.0-alpha.1.md) · [Release Notes (`v0.1.0-alpha.1`)](https://github.com/Rajsitaula/akshar/blob/main/.github/release-notes/v0.1.0-alpha.1.md)
