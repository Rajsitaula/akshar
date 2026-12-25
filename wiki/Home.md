🌐 **Language:** **English** | [नेपाली](Home-ne)

# अक्षर (Akshar) - Open Nepali Language Technology

**Your language. Your keyboard. Your privacy.**

Welcome to the official wiki of **Akshar (अक्षर)** - an independent, community-driven, free, open-source, advertisement-free, and privacy-first **Nepali language technology ecosystem**, anchored by the flagship **Akshar Keyboard**.

<p align="center">
  <img src="https://raw.githubusercontent.com/Rajsitaula/akshar/main/docs/assets/screenshots/akshar-collage.png" alt="Akshar Android Keyboard Real Screenshots Collage" width="100%">
</p>

> [!NOTE]
> **Project Stage - Active Alpha:** Akshar is in **active early development (Alpha)** and is **not yet production-ready**. Installable Android Alpha pre-releases are available for testing and community feedback, while language quality, physical-device QA, expressive features, and native iOS support continue in active development.

---

## Live Project Status

<!-- AKSHAR:GENERATED:START id="home-status" -->
| Metric | Current Verified Value | Source |
| :--- | :--- | :--- |
| **Current Version** | `0.8.0-alpha.1` (versionCode `9`, Early Alpha - not yet production-ready) | [`gradle.properties`](https://github.com/Rajsitaula/akshar/blob/main/gradle.properties) |
| **Application ID** | `org.projectakshar.keyboard` (`.debug` suffix on debug builds) | [`gradle.properties`](https://github.com/Rajsitaula/akshar/blob/main/gradle.properties) |
| **Android Support** | Android 8.0+ (`minSdk` `26`, `targetSdk` `36`, `compileSdk` `36`) | [`gradle.properties`](https://github.com/Rajsitaula/akshar/blob/main/gradle.properties) |
| **Strict Offline Permissions** | Zero `INTERNET`, zero `RECORD_AUDIO` (`2` manifest permissions) | [`app/src/main/AndroidManifest.xml`](https://github.com/Rajsitaula/akshar/blob/main/app/src/main/AndroidManifest.xml) |
| **Bundled Offline Dictionaries** | <!--lex:entries-->165,474<!--/lex--> Nepali entries (<!--lex:from-hunspell-->49,931<!--/lex--> from the MPP Hunspell dictionary, LGPL-2.1-only; <!--lex:from-own-lists-->303<!--/lex--> from the project's own lists; <!--lex:from-admitted-->115,240<!--/lex--> admitted on the evidence of open sources; sources and licences of the parts: [Lexicon provenance](https://github.com/Rajsitaula/akshar/blob/main/docs/LEXICON_PROVENANCE.md)) + 58,000 English words (SCOWL Permissive) | [`PROVENANCE.json`](https://github.com/Rajsitaula/akshar/blob/main/app/src/main/assets/ime/dict/ne_NP/PROVENANCE.json) |
| **Shared KMP Engine API** | 50 public declarations (`JVM` + `NepaliLinguisticsKit` XCFramework) | [`core/nepali-linguistics/build.gradle.kts`](https://github.com/Rajsitaula/akshar/blob/main/core/nepali-linguistics/build.gradle.kts) |
| **Benchmark Seed Suite** | 215 provisional seed items (target: 5,000) | [`benchmarks/datasets/MANIFEST.json`](https://github.com/Rajsitaula/akshar/blob/main/benchmarks/datasets/MANIFEST.json) |
| **Automated Test Suites** | 131 test files (1,358 test cases across KMP, Android, Python, Website) | [`Akshar CI`](https://github.com/Rajsitaula/akshar/blob/main/.github/workflows/android.yml) |
| **Source Snapshot** | Commit `9bb77ae4` (2026-12-25) | [9bb77ae4](https://github.com/Rajsitaula/akshar/commit/9bb77ae4cb83f6de651f7fc4af2b1ab9eb068977) |
<!-- AKSHAR:GENERATED:END id="home-status" -->

---

## Download Android Alpha (`v0.8.0-alpha.1`)

### Option 1: Google Play Closed Testing (Strict Offline Edition)
Akshar Alpha (`org.projectakshar.keyboard`, zero `INTERNET` and zero `RECORD_AUDIO`) is live in **Google Play Closed Testing**:

1. Fill out the tester signup form first: https://forms.gle/YvtEwjhJ9dVjb53t5
2. Wait briefly while your email address is added to the Google Play tester list.
3. Opt in on Google Play (**Join Testing**): https://play.google.com/apps/testing/org.projectakshar.keyboard
4. Download Akshar Keyboard from Google Play: https://play.google.com/store/apps/details?id=org.projectakshar.keyboard *(shows "Not Found" until Steps 1-3 are completed).*

Use the **same Google account** for both the signup form and Google Play Store.

### Option 2: Direct Signed APKs (No Account Required)
Download the permanently signed `v0.8.0-alpha.1` pre-release directly from GitHub Releases (no Google account or login required):

- **[Strict Offline Edition (`akshar-v0.8.0-alpha.1-offline-release.apk`)](https://github.com/Rajsitaula/akshar/releases/download/v0.8.0-alpha.1/akshar-v0.8.0-alpha.1-offline-release.apk)** - *Recommended:* CI-verified zero `INTERNET` and zero `RECORD_AUDIO` permissions.
- **[Full Edition (`akshar-v0.8.0-alpha.1-full-release.apk`)](https://github.com/Rajsitaula/akshar/releases/download/v0.8.0-alpha.1/akshar-v0.8.0-alpha.1-full-release.apk)** - Includes optional opt-in Voice Typing (`RECORD_AUDIO` isolated strictly to `full`; zero `INTERNET`).
- **[Release Notes, SBOMs & `SHA256SUMS.txt`](https://github.com/Rajsitaula/akshar/releases/tag/v0.8.0-alpha.1)** | **[All GitHub Releases](https://github.com/Rajsitaula/akshar/releases)**

Need step-by-step install instructions? Read **[Installation](Installation)** and **[Getting Started](Getting-Started)**.

---

## Project Mission & Principles

Akshar exists to build open, trustworthy, high-craft Nepali typing and language infrastructure owned by the community - without ads, tracking, paywalls, or forced accounts.

- **Free forever** - no subscriptions, paywalls, or locked typing features.
- **Zero advertisements** - no ad SDKs, sponsored suggestions, or promotional notifications.
- **No mandatory accounts** - install and type immediately.
- **No keystroke tracking** - zero analytics SDKs and zero silent telemetry.
- **Offline-first** - typing, transliteration, predictions, autocorrection, personal dictionary, handwriting, and Nepali utilities run locally on your device.
- **Honest open-source alternative** - Akshar is a free, open-source, community-driven Nepali keyboard alternative. Google Gboard serves strictly as an internal functional and quality benchmark against human-verified Nepali ground truth. Akshar never copies proprietary code, assets, or datasets from closed-source products, and never claims superiority without published reproducible comparisons.

Read the permanent charter in **[Governance](Governance)** and our full **[Offline & Privacy](Offline-Privacy)** guarantees.

---

## Quick Start (3 Steps)

1. **Install Akshar** via Google Play Closed Testing or direct signed APK from **[Installation](Installation)** (`org.projectakshar.keyboard` installs cleanly alongside Gboard and FlorisBoard).
2. **Enable Akshar** in **Android Settings → System → Languages & input → On-screen keyboard** (or launch the **Akshar** app to use the guided setup wizard).
3. **Pick your layouts & switch effortlessly:** Choose your preferred Nepali and English layouts during onboarding (or anytime in **Settings -> Languages & Layouts**), then use Akshar's **Flag Language Switch** button on the **Smartbar right next to the Voice Input mic**:
   - **Tap** (`🇳🇵`, `🇺🇸→🇳🇵`, `🇳🇵य`, `🇳🇵अ`, `🇺🇸`) to cycle through your enabled Akshar layouts.
   - **Long-press** the Flag button to open the **Akshar Subtype Picker** (with a **Manage / Add layouts** shortcut).
   - **Long-press the wider Spacebar** to open the **Android System Keyboard Picker** and switch back to another installed keyboard anytime.

For full onboarding guidance, see **[Getting Started](Getting-Started)**.

---

## Feature Overview

Statuses reflect the verified repository state on `main`:

| Capability | Status | Offline? | Learn More |
| :--- | :--- | :--- | :--- |
| **Traditional Nepali Bakaman (`🇳🇵`)** *(MPP/LTK + Preeti half-shift variant)* | Available *(Alpha)* | 100% Offline | [Bakaman Keyboard](Bakaman-Keyboard) |
| **Nepali - Unicode Phonetic (`🇳🇵य`)** *(30-key MPP mobile Unicode grid, opt-in preset)* | Available *(Alpha)* | 100% Offline | [Keyboard Layouts](Keyboard-Layouts) |
| **Romanized Nepali (`🇺🇸→🇳🇵`)** *(`AKD1` v1 136k Nepali + 58k English bilingual, Arch A transliteration)* | Available *(Alpha)* | 100% Offline | [Romanized Nepali](Romanized-Nepali) |
| **Direct Nepali Alphabet (`🇳🇵अ`)** *(वर्णमाला layout)* | Available *(Alpha)* | 100% Offline | [Keyboard Layouts](Keyboard-Layouts) |
| **English QWERTY (`🇺🇸`) & Flag Language Switch UX** | Available *(Alpha)* | 100% Offline | [Getting Started](Getting-Started) |
| **Consistent Multi-Layout Height & Layout/Sizing Settings** | Available *(Alpha)* | 100% Offline | [Features](Features) |
| **Devanagari Unicode Composition & Backspace Semantics** | Available *(CI unit-tested)* | 100% Offline | [Bakaman Keyboard](Bakaman-Keyboard) |
| **Conservative Autocorrection, 1-Tap Undo, Personal Dictionary & Clear Learned Data** | Available *(Alpha)* | 100% Offline | [Features](Features) |
| **Nepali Utilities (Bikram Sambat Date, Snippets, `१२३↔123`, Preeti↔Unicode)** | Available *(Alpha)* | 100% Offline | [Features](Features) |
| **Devanagari-Safe Text Editing Panel & Clipboard Privacy Hardening** | Available *(Alpha)* | 100% Offline | [Features](Features) |
| **Offline CLDR Nepali Emoji Search, Swipe Typing, Stylish Text & Offline Phrase Translation** | Available *(Alpha)* | 100% Offline | [Features](Features) |
| **Offline Handwriting Recognition** | Experimental | 100% Offline | [Features](Features) |
| **Animated Nepali Stickers (24 Characters + 116 Artistic Text + Custom Generator)** | Available *(Alpha)* | 100% Offline | [Features](Features) |
| **10 Built-In Nepali Themes, 9-Step Quick Guide Tour, 1-Step Onboarding & Smartbar Selection Actions** | Available *(Alpha)* | 100% Offline | [Features](Features) |
| **Voice Typing (`ne-NP` / `en-US`)** | Available *(Full Edition only)* | Online (`ne-NP`) | [Offline & Privacy](Offline-Privacy) |
| **Optional Ad-Free GIFs & Physical-Device Comparative Benchmarks** | Planned *(Phase 4-5)* | Opt-in (`full`) | [Roadmap](Roadmap) |
| **Native iOS Keyboard App (`UIInputViewController` + SwiftUI)** | Early prototype *(build from source)* | Offline Core | [iOS Development](iOS-Development) |

Explore the complete capability breakdown in **[Features](Features)**.

---

## The Six Pillars of the Akshar Ecosystem

All six components live in one unified open-source repository ([`Rajsitaula/akshar`](https://github.com/Rajsitaula/akshar)):

| Component | Wiki Guide | Role |
| :--- | :--- | :--- |
| **Akshar Keyboard** | [Akshar Keyboard](Akshar-Keyboard) | Flagship Android (8.0+) keyboard (Strict Offline & Full editions) plus an early native iOS keyboard prototype |
| **Akshar Engine** | [Akshar Engine](Akshar-Engine) | Shared 100% offline Kotlin Multiplatform Nepali & bilingual linguistic core (`:core:nepali-linguistics`, Android/JVM + Apple `NepaliLinguisticsKit.xcframework`) |
| **Akshar Corpus** | [Akshar Corpus](Akshar-Corpus) | Open, versioned, 4-tier provenance-separated Nepali linguistic datasets, schemas, and SHA-256 package tooling |
| **Akshar Lab & Website** | [Akshar Lab](Akshar-Lab) | Bilingual Nepali/English SvelteKit + PostgreSQL community platform for submitting and verifying Romanized pairs, words, and sentences |
| **Akshar Benchmark** | [Akshar Benchmark](Akshar-Benchmark) | Reproducible 16-category public accuracy and latency benchmark harness with leakage detection |
| **Akshar SDK** | [Akshar SDK](Akshar-SDK) | Reusable Kotlin Multiplatform and Swift interfaces, stability guarantees, and examples for third-party developers |

---

## Documentation Directory

- **User Guides:** [Getting Started](Getting-Started) · [Installation](Installation) · [Features](Features) · [Keyboard Layouts](Keyboard-Layouts) · [Romanized Nepali](Romanized-Nepali) · [Bakaman Keyboard](Bakaman-Keyboard) · [Offline & Privacy](Offline-Privacy) · [FAQ](FAQ) · [Troubleshooting](Troubleshooting)
- **नेपाली गाइडहरू:** [मुख्य पृष्ठ](Home-ne) · [सुरुवात गाइड](Getting-Started-ne) · [इन्स्टलेसन](Installation-ne) · [किबोर्ड लेआउटहरू](Keyboard-Layouts-ne) · [रोमनाइज्ड नेपाली](Romanized-Nepali-ne) · [बकमान किबोर्ड](Bakaman-Keyboard-ne) · [अफलाइन र गोपनीयता](Offline-Privacy-ne) · [प्रायः सोधिने प्रश्नहरू](FAQ-ne) · [भाषा योगदान](Linguistic-Contributions-ne)
- **Engineering & Ecosystem:** [Architecture](Architecture) · [Android Development](Android-Development) · [iOS Development](iOS-Development) · [Build From Source](Build-From-Source) · [Testing](Testing) · [Releases](Releases) · [Roadmap](Roadmap) · [Development Progress](Development-Progress) · [Changelog](Changelog)
- **Community & Governance:** [Contributing](Contributing) · [Linguistic Contributions](Linguistic-Contributions) · [AI-Assisted Development](AI-Assisted-Development) · [Governance](Governance) · [Licensing](Licensing) · [Security](Security) · [Upstream FlorisBoard](Upstream-FlorisBoard)

---

## Contributing & Community

Everyone who cares about Nepali language technology is welcome - programming experience is **not** required:

- **Nepali speakers, teachers, writers & Bakaman typists:** Test Android Alpha builds, report layout ergonomics or transliteration feedback, and help verify Nepali vocabulary. See **[Linguistic Contributions](Linguistic-Contributions)** ([नेपालीमा](Linguistic-Contributions-ne)).
- **Developers, designers & security reviewers:** Contribute to Android, KMP Engine, iOS/Swift, Corpus tooling, Benchmark, Website/Lab, themes, or Nepali translations. See **[Contributing](Contributing)**.
- **Join the conversation & track progress:**
  - **[GitHub Project Board](https://github.com/users/Rajsitaula/projects/1)** & **[GitHub Milestones](https://github.com/Rajsitaula/akshar/milestones)** - Tracked milestones, epics, and contributor-ready issues
  - **[GitHub Discussions](https://github.com/Rajsitaula/akshar/discussions)** - Questions, ideas, and community feedback
  - **[GitHub Issues](https://github.com/Rajsitaula/akshar/issues/new/choose)** - Structured bug reports for Bakaman, Romanized transliteration, crashes, or feature requests
  - **[GitHub Security Advisories](https://github.com/Rajsitaula/akshar/security/advisories/new)** - Private reporting for security or privacy issues

> [!WARNING]
> **Never post passwords, OTPs, banking details, private messages, or personal typing history in public GitHub issues, discussions, screenshots, or logs.**

---

## License & Upstream Acknowledgment

- **License:** Akshar's source code is licensed under the **[Apache License, Version 2.0](https://github.com/Rajsitaula/akshar/blob/main/LICENSE)**. Bundled third-party libraries and datasets remain under their respective open licenses (e.g., LibreOffice/MPP `ne_NP` under `LGPL-2.1`, SCOWL `en_US` under permissive terms, and community Akshar Corpus datasets under `CC0-1.0`). See **[Licensing](Licensing)**, [`NOTICE`](https://github.com/Rajsitaula/akshar/blob/main/NOTICE), and [`THIRD_PARTY_NOTICES.md`](https://github.com/Rajsitaula/akshar/blob/main/THIRD_PARTY_NOTICES.md).
- **Upstream Acknowledgment:** Akshar is an independent derivative of **[FlorisBoard](https://github.com/florisboard/florisboard)** ([florisboard.org](https://florisboard.org), Apache License 2.0), preserving FlorisBoard's Git history and copyright notices. Akshar is independently developed and maintained and is not affiliated with, sponsored by, or endorsed by the FlorisBoard project or its maintainers. See **[Upstream FlorisBoard](Upstream-FlorisBoard)**.
