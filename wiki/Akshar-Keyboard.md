# Akshar Keyboard

**Akshar Keyboard** is the flagship consumer application of the **Akshar (अक्षर)** Nepali language technology ecosystem - *"Your language. Your keyboard. Your privacy."*

It brings together faithful Traditional Nepali **Bakaman (बकमान)** typing, natural offline **Romanized Nepali** transliteration, **Direct Nepali Alphabet (वर्णमाला)**, **English QWERTY**, Nepali productivity utilities, and strict privacy protections - free forever, open-source (Apache-2.0), and completely advertisement-free.

> [!NOTE]
> **Current Status:** Android Alpha (`v0.4.0-alpha.1` pre-release live on GitHub Releases; active development on `main`). Broad physical-device QA across Android OEMs and target apps is ongoing. Akshar Keyboard is **not yet production-ready**. Active native iOS product development is deferred until Android v1.0 maturity while shared KMP compatibility remains green in CI.

<p align="center">
  <img src="https://raw.githubusercontent.com/Rajsitaula/akshar/main/docs/assets/screenshots/akshar-collage.png" alt="Akshar Android Keyboard Real Screenshots Collage" width="100%">
</p>

---

## Platform Overview

| Platform | Implementation | Status | Distribution Strategy |
| :--- | :--- | :--- | :--- |
| **Android (8.0+ / API 26–36)** | Kotlin + Jetpack Compose IME (`app/`, `lib/*`) derived from [FlorisBoard](Upstream-FlorisBoard) (`2a44855c`), powered by [Akshar Engine](Akshar-Engine) | **In development (Alpha)** | Three Gradle flavors from one codebase: **Strict Offline Edition** (`offline`), **Offline Complete Edition** (`voice`) and **Full Edition** (`full`) |
| **iOS (Early prototype)** | Native Swift `UIInputViewController` keyboard extension + SwiftUI companion app (`ios/`) over static `NepaliLinguisticsKit.xcframework` | **Early prototype (build from source; not on TestFlight or the App Store)** | Single offline-first app where core Nepali typing works 100% with **Allow Full Access OFF** |

For platform-specific engineering guides, see [Android Development](Android-Development) and [iOS Development](iOS-Development).

---

## Three Android Editions (`offline`, `voice` and `full`)

Akshar maintains a single Android codebase with three Gradle product flavors (the third, `voice`, is the Offline Complete Edition added in `v0.9.0-alpha.1`; it was called Offline Voice while it was being developed) defined in [`app/build.gradle.kts`](https://github.com/Rajsitaula/akshar/blob/main/app/build.gradle.kts) (documented in [ADR-0004](https://github.com/Rajsitaula/akshar/blob/main/docs/adr/0004-distribution-variants-offline-vs-full.md)):

| Capability / Permission | Strict Offline Edition (`offline`) | Offline Complete Edition (`voice`) | Full Edition (`full`) |
| :--- | :--- | :--- | :--- |
| **Core Nepali & English Typing** | 100% Offline | 100% Offline | 100% Offline |
| **Bundled Nepali + English Dictionaries** | Included (offline) | Included (offline) | Included (offline) |
| **Offline Handwriting, Text Editing & Nepali Utilities** | Included (offline) | Included (offline) | Included (offline) |
| **Neural Romanized Nepali Transliteration & Emoji Studio** *(experimental)* | Included: ONNX Runtime and a transliteration model run on the device | Included | Included |
| **`android.permission.INTERNET`** | **ABSENT (CI-verified)** | **ABSENT (CI-verified)** | **ABSENT today** *(reserved strictly for future opt-in connected features)* |
| **`android.permission.RECORD_AUDIO`** | **ABSENT (CI-verified)** | Declared *(runtime prompt for in-IME voice typing only)* | Declared *(runtime prompt for in-IME voice typing only)* |
| **Voice Typing Panel** | Strict-offline privacy notice + Android system voice IME handoff; no speech model, the app cannot open the microphone | On-device Nepali voice typing with the bundled Shrota Tiny v9 model *(experimental)*; blocked in password fields | On-device Nepali voice typing, plus `SpeechRecognizer` (`en-US`, and `ne-NP` by choice) with explicit disclosure; blocked in password fields |
| **Ads, Analytics, Keystroke Telemetry** | **NEVER** | **NEVER** | **NEVER** |

All three editions install cleanly side-by-side with upstream FlorisBoard and Google Gboard using `org.projectakshar.keyboard` (and `org.projectakshar.keyboard.debug` for debug/alpha previews).

---

## Typing Modes & Flag Language Switch UX

Akshar replaces the monochrome Globe key on the bottom row with its **Flag Language Switch button** (`AksharSubtypeDisplay`) so multilingual typists always know which layout is active:

| Badge | Mode | Spacebar Label | Highlights |
| :---: | :--- | :--- | :--- |
| **`🇳🇵`** | **Traditional Nepali Bakaman** | `नेपाली (Bakaman)` | MPP/LTK Traditional 4-row layout + Preeti half-consonant shift variant (`nepali_bakaman_preeti`), popups, Danda (`।`), optional Preeti-order `ि` reordering, suggestions-only default |
| **`🇺🇸→🇳🇵`** | **Romanized Nepali** | `Romanized → नेपाली` | Real-time offline phonetic transliteration handling everyday chat variations (`chha`/`cha`/`xa -> छ`, `hunchha`/`hunxa -> हुन्छ`), English code-switching, and URL/email bypass |
| **`🇳🇵य`** | **Nepali - Unicode Phonetic** *(opt-in preset)* | `नेपाली (Unicode Phonetic)` | Community-requested 30-key (11-11-8) mobile direct Unicode grid (`ट ◌ौ ◌े र त य`) with visual-only dotted circles and strict logical Unicode composition |
| **`🇳🇵अ`** | **Direct Nepali Alphabet** | `नेपाली (Alphabet)` | Beginner-friendly Varnamala layout for learners and casual typists |
| **`🇺🇸`** | **English QWERTY** | `English (US)` | SCOWL-backed prefix completions, bigram next-word predictions, and conservative autocorrection |

- **Tap** the Flag key to cycle through your enabled Akshar layouts.
- **Long-press** the Flag key to open Akshar's own flag-labeled Subtype Picker.
- **Long-press Spacebar** to open Android's System Keyboard Picker (`SHOW_INPUT_METHOD_PICKER`) to switch between different keyboard apps.

For end-user guides to each layout, see [Keyboard Layouts](Keyboard-Layouts), [Bakaman Keyboard](Bakaman-Keyboard), and [Romanized Nepali](Romanized-Nepali).

---

## Implemented Android Capabilities (`v0.4.0-alpha.1` / `main`)

- **Devanagari Unicode Composition & Akshara Editing:** Step-wise matra/virama deletion that preserves atomic ZWJ emoji sequences, NFC normalization, canonical eyelash-ra (`र्‍`), and Devanagari akshara-aware cursor movement in the 4x4 `TextEditingPanel`.
- **Compact `AKD1` v1 Binary Lexicon & Offline Dictionaries:** Build-time compiled `akshar_ne_v1.akd` (<!--lex:entries-->165,474<!--/lex--> Nepali entries + <!--lex:pair-heads-->257<!--/lex--> pair heads in the source tree, CRC-32 verified, built from open sources only; the <!--lex:released-tag-->v0.8.0-alpha.1<!--/lex--> APKs carry the older lexicon of <!--lex:released-entries-->193,423<!--/lex--> entries) and 58,000-word English SCOWL dictionary bridged with Room & Android System User Dictionaries via `UserLexiconOverlay` (excluded from Android cloud backups), plus **Clear learned typing data** in Settings. *(See [Akshar Corpus](Akshar-Corpus) and [Licensing](Licensing) for full provenance.)*
- **Consistent Multi-Layout Height & Sizing Settings:** Normalized keyboard height across 3-row and 4-row layouts plus **Settings -> Keyboard -> Layout & Sizing** (portrait/landscape sliders, live preview, Reset to Default, synced with interactive Resize mode) and visual layout preview cards under **Settings -> Languages & Layouts**.
- **Conservative Autocorrection, 1-Tap Undo Chip & Swipe Typing:** Real `prefs.correction.autoCorrect` toggle, race-free 1-tap Backspace and Smartbar Undo chip, private-session-safe rejection learning, and gesture/swipe typing enabled on English/Romanized while safely suppressed on direct Devanagari layouts.
- **Nepali Utilities, Emoji Search, Stylish Text & Offline Phrase Translation:** Bikram Sambat (`1970-2100 BS`) month calendar with the AD date of every day (tap a day to insert it; also an in-app Nepali calendar screen and a home screen Nepali date widget), categorized Nepali snippets, `१२३ <-> 123` numeral converter, clean-room Preeti <-> Unicode text converter, 100% offline CLDR v48 Nepali emoji search (`akshar_emoji_ne.tsv`, 267 emojis), 8-style English text converter with Devanagari guard, and 146-phrase offline Nepali-English translation panel.
- **Offline Handwriting Pad (Experimental):** Pure-Kotlin `$P`-style multi-stroke Devanagari & English canvas recognizer (`StrokeTemplateHandwritingRecognizer`) with zero proprietary ML SDKs.
- **Themes, Window Modes & Nepali UI:** 4 original Akshar Snygg v2 themes (`Akshar Parchment Day`, `Akshar Himalayan Night`, `Akshar Rhododendron Day`, `Akshar AMOLED Night`) alongside upstream themes, floating/one-handed/resizable windowing (`ImeWindowController`), and complete Nepali companion app localization (`values-ne/strings.xml`).
- **Hardened Privacy & Security:** Clipboard capture, media cloning, and smartbar clipboard suggestions suppressed in Incognito, `IME_FLAG_NO_PERSONALIZED_LEARNING`, password/PIN fields, and `EXTRA_IS_SENSITIVE` (API 26-36); Zip-Slip and streamed Zip-Bomb limits in `ZipUtils`; `Devtools` routes and debug overlays gated behind `BuildConfig.DEBUG`.

---

## Planned & Deferred Capabilities

- **Permanent release keystore signing** for seamless in-place upgrades across Android releases (`docs/RELEASE_SIGNING.md`).
- **Original openly licensed Nepali cultural sticker packs**, custom sticker creator, and offline Devanagari text-to-sticker generator (SIL OFL-1.1 fonts).
- **Optional ad-free replaceable GIF provider** and on-device neural translation (`full` flavor only, opt-in).
- **Broad physical-device QA**, full Nepali/English TalkBack accessibility audit, and published comparative benchmarks.
- **Native Swift/SwiftUI iOS keyboard extension & companion app** *(early prototype in `ios/`; device testing, daily-driver quality and an App Store release are still to come)*.

---

## Related Wiki Pages & Source Links

- **Wiki:** [Getting Started](Getting-Started) · [Installation](Installation) · [Features](Features) · [Offline Privacy](Offline-Privacy) · [Akshar Engine](Akshar-Engine) · [Releases](Releases) · [Roadmap](Roadmap)
- **Repository:** [`app/`](https://github.com/Rajsitaula/akshar/tree/main/app) · [`specs/layouts/`](https://github.com/Rajsitaula/akshar/tree/main/specs/layouts) · [`docs/ARCHITECTURE.md`](https://github.com/Rajsitaula/akshar/blob/main/docs/ARCHITECTURE.md) · [`docs/NEPALI_LAYOUTS.md`](https://github.com/Rajsitaula/akshar/blob/main/docs/NEPALI_LAYOUTS.md) · [`docs/UI_UX_DESIGN.md`](https://github.com/Rajsitaula/akshar/blob/main/docs/UI_UX_DESIGN.md)
