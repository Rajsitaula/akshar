# Akshar Features

This page documents every feature in **Akshar (अक्षर)** with an honest status label synchronized with the canonical [`docs/feature-status.json`](https://github.com/Rajsitaula/akshar/blob/main/docs/feature-status.json) registry.

<p align="center">
  <img src="https://raw.githubusercontent.com/Rajsitaula/akshar/main/docs/assets/screenshots/akshar-collage.png" alt="Akshar Android Keyboard Real Screenshots Collage" width="100%">
</p>

> [!IMPORTANT]
> **Status Definitions Used Across This Wiki:**
> - **Available (Alpha)** - Implemented in Android Alpha and verified by automated unit/CI tests; physical-device QA across diverse Android OEMs is ongoing.
> - **Experimental** - Functional prototype available for testing; accuracy or ergonomics are still evolving.
> - **In development** - Active engineering work underway.
> - **Planned** - On the roadmap; not yet implemented.
> - **Deferred** - Intentionally deferred until Android daily-driver v1.0 maturity.

---

## The Three Android Editions

From `v0.9.0-alpha.1` Akshar is built in three editions from one codebase. None has the `INTERNET` permission, and all three share one app ID and one signing key.

| Edition (build name) | Microphone (`RECORD_AUDIO`) | What it adds | Where it is published |
| :--- | :--- | :--- | :--- |
| **Strict Offline** (`offline`) | Not declared | The whole keyboard, including neural Romanized Nepali transliteration and Emoji Studio. It contains an inference runtime (ONNX Runtime) and a transliteration model; it contains no speech model and cannot open the microphone. | GitHub Releases, Akshar F-Droid repository |
| **Offline Complete** (`voice`) | Declared, for voice typing only | Everything in Strict Offline plus on-device Nepali voice typing with the bundled Shrota Tiny v9 model. It was called Offline Voice while it was being developed. | GitHub Releases, Google Play Closed Testing (from `v0.9.0-alpha.1`) |
| **Full** (`full`) | Declared, for voice typing only | Everything in Offline Complete plus voice typing through the Android speech service (English, and Nepali by choice). | GitHub Releases |

In the tables below, **All three editions** means Strict Offline, Offline Complete and Full. Nothing new in `v0.9.0-alpha.1` has been tested on a physical device by the project yet.

---

## 1. Nepali & Bilingual Input Modes

| Feature | Status | Edition | Notes |
| :--- | :--- | :--- | :--- |
| **Traditional Nepali Bakaman (`🇳🇵`)** | Available (Alpha) | All three editions | 4-row mobile MPP/LTK layout preserving `ब क म ा न ज व प ि स ु` home row + 47-key hardware mapper (`BakamanKeyMapper`). See **[Bakaman Keyboard](Bakaman-Keyboard)**. |
| **Nepali - Unicode Phonetic (`🇳🇵य`)** | Available (Alpha) | All three editions | Community-requested 30-key (11-11-8) mobile direct Unicode layout (`ट ◌ौ ◌े र त य` / Shift `ठ औ ◌ै ◌ृ थ ञ`) with visual-only dotted circles and visual layout preview cards in Settings. Opt-in preset under **Settings -> Languages & Layouts**. |
| **Bakaman Preeti Half-Shift Variant (`nepali_bakaman_preeti`)** | Available (Alpha) | All three editions | Opt-in preset replacing 11 shifted MPP conjuncts with Preeti/Hamro half-consonants (`ध् च् त् थ् क् म् न् स् श् ह् ल्`). |
| **Romanized Nepali Transliteration (`🇺🇸→🇳🇵`)** | Available (Alpha) | All three editions | 100% offline hybrid lexicon + phonetic syllable lattice handling `chha`/`cha`/`xa` -> `छ`, `hunchha`/`huncha`/`hunxa` -> `हुन्छ`, English code-switching, and URL/email preservation. See **[Romanized Nepali](Romanized-Nepali)**. |
| **Neural Romanized Nepali Transliteration (TransliterationLM v8_compact)** | Experimental | All three editions | On by default. The rule-based suggestions above appear at once; a ranked row that also holds the spellings of the bundled TransliterationLM `v8_compact` model then replaces them. The model runs on the device with ONNX Runtime and has no network code; it is not used in password, e-mail or other non-text fields, and it can be switched off under **Settings → Typing → Neural transliteration** (the keyboard then uses the rule-based engine alone, as it also does by itself if the model cannot be loaded). TransliterationLM v8_compact by Nikit Hamal (https://huggingface.co/NikitHamal/transliteration-lm), MIT License. **Not yet tested on a phone by the project.** See [`docs/architecture/NEURAL_TRANSLITERATION_RUNTIME.md`](https://github.com/Rajsitaula/akshar/blob/main/docs/architecture/NEURAL_TRANSLITERATION_RUNTIME.md). |
| **Direct Nepali Alphabet (`🇳🇵अ`)** | Available (Alpha) | All three editions | Beginner-friendly Devanagari वर्णमाला layout (`क-ह` unshifted; matras, independent vowels & conjuncts on Shift and popups). See **[Keyboard Layouts](Keyboard-Layouts)**. |
| **English QWERTY (`🇺🇸`)** | Available (Alpha) | All three editions | Standard English typing powered by the 58,000-word SCOWL offline engine (`EnglishWordEngine`) with completions, bigrams, and conservative autocorrection. |
| **Nepali Numerals & Symbols (`०-९`, `।`, `॥`, `रु.`)** | Available (Alpha) | All three editions | Dedicated Nepali symbols, numpad with ASCII popups, and Nepalese Rupee currency set. |
| **Smartbar Flag Switch, Sticker & Clipboard Top Bar & Bottom-Row Emoji Key** | Available (Alpha) | All three editions | Interactive layout selection during onboarding + Smartbar quick actions ordered as **Patro (`मिति`), Stickers, Text Editing, Clipboard, Options (`⋮`, with Handwriting inside), Voice Input, and Flag switch** (`🇳🇵`, `🇺🇸→🇳🇵`, `🇳🇵य`, `🇳🇵अ`, `🇺🇸`). The bottom row is `?123`, `,`, emoji, Spacebar, full stop, Enter (long-press Spacebar opens Android System Keyboard Picker). |
| **Date Suggestions (`DateSuggestions`)** | Available (Alpha) | All three editions | `today` or `date` offers today's Gregorian date in several formats; `मिति`, `आज`, `गते` (also `miti`, `aaja`, `aja`, `gate`, `gatey`) offers the Bikram Sambat date. Tap one to insert it; Space keeps the word. |
| **Consistent Multi-Layout Height & Sizing Settings** | Available (Alpha) | All three editions | Normalized keyboard height across 3-row and 4-row layouts plus **Settings -> Keyboard -> Layout & Sizing** (portrait/landscape sliders, live preview, Reset to Default, synced with interactive Resize mode). |
| **Physical / Hardware Keyboard Nepali Mapping (`AksharHardwareKeyboardMapper`)** | Available (Alpha) | All three editions | Translates connected Bluetooth/USB physical keyboard input according to the active Akshar layout (Bakaman, Preeti Half-Shift, Unicode Phonetic, Romanized Nepali, Alphabet, and English QWERTY). |
| **1-Step Onboarding Wizard, Live `EN \| ने` Toggle & 9-Step Quick Guide Tour** | Available (Alpha) | All three editions | Dedicated one-option-per-screen setup flow starting with bilingual English/नेपाली language selection, top-right `EN \| ने` app language toggle in Settings Home, grouped Settings cards, and a 9-step graphical Quick Guide spotlight tour rendered on the user's active theme. |

---

## 2. Devanagari Unicode Composition & Language Intelligence

| Feature | Status | Offline? | Details |
| :--- | :--- | :--- | :--- |
| **Devanagari Unicode Composer (`DevanagariUnicodeComposer`)** | Available (CI unit-tested) | 100% Offline | Logical-order NFC Devanagari composition, double-virama guard, combining-mark canonical ordering, eyelash-ra (`र्‍`) normalization, and opt-in Preeti-order `ि` reordering isolated strictly to Bakaman/Preeti layouts. |
| **Devanagari Deletion & Akshara Navigation (`DevanagariDeletionEngine`)** | Available (CI unit-tested) | 100% Offline | Peels one matra, virama, or consonant per Backspace tap (while keeping emoji ZWJ/flag clusters atomic via ICU fallback), plus akshara-boundary cursor stepping. |
| **`AKD1` v1 Binary Lexicon & Offline Dictionaries** | Available (Alpha) | 100% Offline | Build-time compiled `AKD1` v1 binary lexicon (`akshar_ne_v1.akd`, CRC-32 verified; <!--lex:entries-->196,585<!--/lex--> Nepali entries + <!--lex:pair-heads-->257<!--/lex--> pair heads in the source tree, built from open sources only; the <!--lex:released-tag-->v0.8.0-alpha.1<!--/lex--> APKs carry the older lexicon of <!--lex:released-entries-->193,423<!--/lex--> entries) + 58,000-word English SCOWL dictionary with SHA-256 `PROVENANCE.json`. |
| **Conservative Autocorrection (`NepaliAutocorrectEngine`)** | Available (Alpha) | 100% Offline | Weighted Damerau-Levenshtein tuned for Nepali confusions (`ब↔व`, `स↔श↔ष`, `ि↔ी`, `ु↔ू`, `े↔ै`, `ो↔ौ`, `ण↔न`, `त↔ट`, `ं↔ँ`), O(1) Devanagari skeleton matching, and valid inflection protection. Traditional Bakaman defaults to **suggestions only**. |
| **1-Tap Backspace & Smartbar Undo Chip + Rejection Learning** | Available (Alpha) | 100% Offline | Pressing Backspace right after an auto-committed candidate (or tapping the Smartbar Undo chip) reverts cleanly and suppresses repeating unwanted corrections. Strictly disabled in Incognito/private sessions. |
| **Personal Dictionary, Text Expansion & Clear Learned Data** | Available (Alpha) | 100% Offline | Local Room DB + Android UserDictionary hydrated across Nepali, English, and all-language entries into `UserLexiconOverlay` for personal words, Romanized prefix completions, bounded ranking, Romanized preference picks (kept on the device across restarts; **Settings → User dictionaries → Remember my word choices** turns this off), shortcuts, and blocklist, plus a 1-tap **Clear learned typing data** reset in Settings. Excluded from Android cloud backup and device-to-device transfer. |
| **Gesture / Swipe Typing (`AksharSwipeTypingPolicy`)** | Available (Alpha) | 100% Offline | Enabled on English QWERTY and Romanized Nepali; automatically suppressed on direct Devanagari layouts (Bakaman, Preeti, Unicode Phonetic, Alphabet) so direct typing is never disrupted. |

---

## 3. Productivity, Expressive & Nepali-Specific Tools

<p align="center">
  <img src="https://raw.githubusercontent.com/Rajsitaula/akshar/main/docs/assets/screenshots/akshar-layouts-strip.png" alt="Akshar Traditional Bakaman, Romanized Nepali, and Nepali Alphabet Layouts on Android" width="100%">
</p>

| Feature | Status | Edition | Details |
| :--- | :--- | :--- | :--- |
| **Nepali Utilities Panel (`NepaliUtilitiesPanel`)** | Available (Alpha) | All three editions | Theme-adaptive offline utilities with pill tab navigation: **मिति / Date** (Bikram Sambat `1970-2100 BS` month calendar: every day shows its BS and AD date, today highlighted, Saturdays and Sundays in red, previous/next month; tap a day to insert it in the chosen format: नेपाली मिति, बार सहित, अङ्क, BS English, BS ISO or AD ISO), **वाक्यांश** (category card with phrase counts and ordered greetings, honorifics, formal letter, administrative & symbol tiles), **`१२३ ↔ 123`**, **`Preeti ↔ यूनिकोड`**, **Style / शैली**, and **Translate / अनुवाद**. |
| **Nepali Calendar Screen (`NepaliCalendarScreen`, `BsMonthCalendar`)** | Available (Alpha) | All three editions | **नेपाली पात्रो** entry on Settings Home (also `ui://akshar/tools/calendar`): the same month view as the keyboard date tool in full screen, with the selected day in every format and copy buttons. Computed on the device; public holidays are not shown yet. |
| **Nepali Date Widget (`BsDateWidgetProvider`)** | Available (Alpha) | All three editions | Home screen widget (**नेपाली मिति**) with today's BS date in Nepali digits, the Nepali weekday and the AD date; Saturdays and Sundays are red and a tap opens the Nepali calendar. It changes on its own just after midnight through a non-waking, inexact alarm, so no new permission is needed. |
| **Offline Nepali Emoji Search (`NepaliEmojiSearchEngine`)** | Available (Alpha) | All three editions | 100% offline emoji search using Unicode CLDR v48 `annotations/ne.xml` (`akshar_emoji_ne.tsv`, 267 emojis searchable in Devanagari, Romanized Nepali, and English). |
| **Larger Emoji Grid & Animated Nepali Stickers (`EmojiGridSizing`, `NepaliStickersPanel`, `NepaliStickerRenderer`, `AnimatedGifEncoder`, `StickerWebp`)** | Available (Alpha) | All three editions | About 7-8 larger emojis per row on standard phones, plus top-level **Emoji** and **Stickers** tabs in the Emoji panel featuring **24 original Apache-2.0 illustrated Nepali character stickers**, **12 animated Momo Couple (`मःमः जोडी`) stickers**, **116 artistic Devanagari text stickers** (SIL OFL 1.1 fonts), custom text-to-sticker creator, real WhatsApp stickers (animated or still 512x512 WebP, `image/webp.wasticker`) in WhatsApp chat boxes, automatic animated GIF / static PNG delivery in other apps, and sticker grids that stretch to the panel width in the keyboard theme's colours. |
| **Emoji Studio (`EmojiStudioPanel`, `StudioComposer`, `StudioPack`)** | Experimental | All three editions | A third tab, **Studio**, in the Emoji panel: pick two emoji and get up to eight blended stickers (a hat or glasses on a face, a face on a fruit or a heart, swapped eyes or mouth, a new colour, a pattern), computed on the device from a parts pack of **969 emoji** (Fluent Emoji Flat, `MIT`, pinned revision; no finished blend is bundled, no artwork of Google's Emoji Kitchen, no network). `A + B` and `B + A` give different results, a pair that does not blend says so, a **Nepali blends** tab offers ten ready-made blends (momo, bhat, chiya, himal, kite, madal, diyo heart and others), recents and favourites stay on the device, search works in English, Devanagari and Romanized Nepali, and stickers go out through the existing sticker path (WhatsApp sticker WebP, PNG, GIF) on a transparent background. Unit tested on a desktop JVM; **not yet tested on a phone**. See [`docs/EMOJI_STUDIO.md`](https://github.com/Rajsitaula/akshar/blob/main/docs/EMOJI_STUDIO.md). |
| **Smartbar Selection Actions (`SelectionActionsBar`)** | Available (Alpha) | All three editions | Select text to get one-tap **Sticker**, **Style**, **Translate** and **Preeti ↔ Unicode Convert** actions with in-place replace; disabled in password, PIN, number, Incognito and raw editors. |
| **Devanagari-Safe Text Editing Panel (`TextEditingPanel`)** | Available (Alpha) | All three editions | 4x4 cursor navigation, selection toggle, select all, copy, cut, paste, undo, redo, and **Devanagari akshara-aware** left/right cursor stepping. |
| **Stylish English Unicode Text (`StylishTextConverter`)** | Available (Alpha) | All three editions | 8 Unicode text styles with TalkBack accessibility warnings and strict Devanagari pass-through protection (never corrupts Nepali text). |
| **Offline Nepali-English Phrase Translation (`AksharTranslationEngine`)** | Available (Alpha) | All three editions | Strict-Offline-safe 146-phrase offline Nepali-English translation lookup with password/Incognito privacy gate. |
| **Offline Handwriting Recognition (`HandwritingInputPanel`)** | Experimental | All three editions | Pure-Kotlin `$P`-style multi-stroke Nepali & English canvas recognizer with adjustable recognition delay (`Fast 450ms` / `Normal 750ms` / `Relaxed 1100ms`). Zero proprietary ML Kit SDKs and zero network calls. |
| **On-Device Nepali Voice Typing (`VoiceInputPanel`, Shrota Tiny v9)** | Experimental | **Offline Complete & Full** | Tap the microphone key on a Nepali layout and speak; the bundled Shrota Tiny v9 model recognizes the speech on the phone and a rule-based stage writes it as standard Nepali in Unicode Devanagari. The microphone opens only after the tap, audio is held in memory and never saved, and voice typing is refused in password and payment fields. No network is involved. Powered by Shrota ASR by Nikit Hamal (https://github.com/NikitHamal/asr), licensed under CC BY 4.0. **Not yet tested on a phone by the project.** See [`docs/architecture/VOICE_TYPING.md`](https://github.com/Rajsitaula/akshar/blob/main/docs/architecture/VOICE_TYPING.md). |
| **Voice Typing Through Android Speech (`VoiceInputPanel`)** | Available (Alpha, Full only) | **Full Edition only** | English (`en-US`), and Nepali (`ne-NP`) if you choose it, via the device's installed `SpeechRecognizer`, which is a separate app with its own privacy terms. Displays explicit privacy disclosure, captures audio only after a tap, and stops immediately on password fields. Strict Offline Edition has zero `RECORD_AUDIO` permission and offers a system voice IME handoff instead. |
| **Clipboard History & Privacy Hardening** | Available (Alpha) | All three editions | Optional local Room clipboard manager that suppresses capture, media URI cloning, and smartbar suggestions in Incognito mode, `IME_FLAG_NO_PERSONALIZED_LEARNING`, password/PIN fields, and `EXTRA_IS_SENSITIVE` (API 26-36). |
| **Themes, Visual Theme Previews, Nepali UI & Window Modes** | Available (Alpha) | All three editions | **10 built-in Akshar `Snygg v2` themes** (6 original Nepali art themes: Everest, Chandra-Surya, Jhanda, Rastriya, Dhaka Topi, Daura + 4 classic themes: Parchment Day, Himalayan Night, Rhododendron Day, AMOLED Night) alongside FlorisBoard & Material You themes with live miniature keyboard theme preview cards in **Settings -> Theme** and the 2-column Theme Manager gallery; full Nepali companion app UI (`values-ne`); fixed, one-handed compact, and resizable floating keyboard modes. |

---

## 4. Security & Privacy Protections

- **CI-Verified Strict Offline Manifest:** Automated CI fails if `INTERNET` or `RECORD_AUDIO` enters the merged `offlineDebug` (or `offlineRelease`) manifest.
- **Archive Safety (`ZipUtils`):** Hardened against Zip-Slip path traversal and streamed Zip-Bombs when importing themes or extensions.
- **Backup & Device-Transfer Exclusion:** Personal dictionary (`floris_user_dictionary`) and clipboard databases are excluded from Android cloud backup and device-to-device transfer in `backup_rules.xml` and `data_extraction_rules.xml`.
- **Release Debug-Tool Guard:** Developer diagnostic routes (`devtools`, `export-debug-log`) are gated behind `BuildConfig.DEBUG`.

See **[Offline & Privacy](Offline-Privacy)** and **[Security](Security)** for full verification details.

---

## 5. Planned & Deferred Features

Tracked transparently in **[Roadmap](Roadmap)**:

| Feature | Status | Target Phase |
| :--- | :--- | :--- |
| **Optional Ad-Free Replaceable GIF Provider & On-Device Neural Translation** | Planned | Phase 4-5 |
| **Broad Physical-Device QA, TalkBack Accessibility Audit, Official F-Droid.org Submission & Comparative Benchmarks** | In development | Phase 5 (Android v1.0) |
| **Public SDK API Stability Guarantees** *(internal KMP APIs already active)* | Deferred | Post-Android v1.0 |
| **Native iOS Keyboard Extension & SwiftUI Companion App** *(shared KMP core CI-verified)* | Early prototype | Phases 6-8 |
