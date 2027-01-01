<p align="center">
  <a href="https://projectakshar.org"><img src="docs/assets/readme/hero.webp" alt="Three phones with the Akshar (अक्षर) Nepali keyboard: Everest night theme, the default theme typing Nepali, and the Bakaman layout in the Dhaka theme" width="100%"></a>
</p>

<h1 align="center">Akshar (अक्षर) - Open Nepali Keyboard &amp; Language Ecosystem</h1>

<p align="center">
  <strong>हाम्रो भाषा, हाम्रो अक्षर। Your language. Your keyboard. Your privacy.</strong><br>
  A free, open-source, ad-free, offline-first Nepali keyboard for Android, built with the community for accurate Nepali typing.
</p>

<p align="center">
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-Apache%202.0-blue.svg" alt="License: Apache 2.0"></a>
  <img src="https://img.shields.io/badge/Android-8.0%2B-3DDC84.svg" alt="Android 8.0+">
  <a href="https://github.com/Rajsitaula/akshar/actions/workflows/android.yml"><img src="https://github.com/Rajsitaula/akshar/actions/workflows/android.yml/badge.svg" alt="Akshar CI"></a>
  <a href="https://github.com/Rajsitaula/akshar/releases/tag/v0.9.0-alpha.5"><img src="https://img.shields.io/badge/Alpha-v0.9.0--alpha.5-orange.svg" alt="Alpha: v0.9.0-alpha.5"></a>
  <a href="https://github.com/Rajsitaula/akshar/wiki"><img src="https://img.shields.io/badge/Wiki-English%20%2B%20%E0%A4%A8%E0%A5%87%E0%A4%AA%E0%A4%BE%E0%A4%B2%E0%A5%80-0969DA.svg" alt="Akshar Wiki"></a>
</p>

<p align="center">
  <a href="#download-android-alpha-v090-alpha5"><strong>Download</strong></a> &middot;
  <a href="#see-it-in-action"><strong>See It In Action</strong></a> &middot;
  <a href="#supported-keyboard-layouts"><strong>Layouts</strong></a> &middot;
  <a href="#feature-snapshot"><strong>Features</strong></a> &middot;
  <a href="https://projectakshar.org"><strong>Try It In Your Browser</strong></a> &middot;
  <a href="https://github.com/Rajsitaula/akshar/wiki"><strong>Wiki (EN / नेपाली)</strong></a> &middot;
  <a href="https://github.com/Rajsitaula/akshar/discussions"><strong>Discussions</strong></a> &middot;
  <a href="https://github.com/Rajsitaula/akshar/issues/new/choose"><strong>Report a Bug</strong></a> &middot;
  <a href="https://buymemomo.com/rajsitaula"><strong>Donate</strong></a>
</p>

---

## See It In Action

<p align="center">
  <img src="docs/assets/readme/typing.gif" alt="Typing 'mero desh nepal ramro chha' on the Romanized layout and getting मेरो देश नेपाल राम्रो छ" width="49%">
  <img src="docs/assets/readme/layouts.gif" alt="Switching between the Romanized, Bakaman, Nepali Alphabet and English layouts" width="49%">
</p>
<p align="center">
  <sub><b>Left:</b> type <code>mero desh nepal ramro chha</code>, get <code>मेरो देश नेपाल राम्रो छ</code>. <b>Right:</b> one tap on the flag button changes the layout.</sub>
</p>

| Bikram Sambat calendar | Nepali stickers | Emoji |
| :---: | :---: | :---: |
| ![Bikram Sambat month calendar with AD dates](docs/assets/readme/calendar.webp) | ![Original Nepali character stickers](docs/assets/readme/stickers.webp) | ![Emoji picker with search in Nepali, Romanized or English](docs/assets/readme/emoji.webp) |

<p align="center">
  <img src="docs/assets/readme/themes.webp" alt="Eight of the Nepali themes: Everest, Dashain, Dhaka, Rhododendron, Tihar, Chandra Surya, Shivaratri and Jhanda" width="100%">
</p>

<sub>Taken from the web keyboard at <a href="https://projectakshar.org/keyboard">projectakshar.org/keyboard</a>, which shares its typing rules, dictionary, layouts and themes with the app. Details can differ from the latest Android release.</sub>

---

## Why Choose Akshar?

- **100% Offline Core &amp; Zero Ads:** Transliteration, predictions, conservative autocorrection, swipe typing, offline CLDR Nepali emoji search, Bikram Sambat (`1970-2100 BS`) month calendar, Nepali snippets, numeral &amp; Preeti-to-Unicode converters, and text editing all work locally without internet access, accounts, ads, or keystroke telemetry.
- **Hardened Privacy:** Clipboard history, learning, and suggestions automatically stop in Incognito mode, password/PIN fields, and Android `EXTRA_IS_SENSITIVE` clips. Personal dictionary data is excluded from Android cloud backups, and **Settings -> Typing -> Dictionary -> Clear learned typing data** wipes local adaptation in one tap.
- **Built for Daily Nepali Typing:** Consistent keyboard height across 3-row and 4-row layouts, **Settings -> Keyboard -> Layout &amp; Sizing** sliders synced with live Resize mode, per-step Devanagari Backspace (`कि -> क`), 1-tap Backspace &amp; Smartbar Undo chip, and a compact `AKD1` v1 binary lexicon keeping memory low on affordable phones.
- **Honest Open-Source Alternative:** Akshar is a community-driven open-source alternative built on [FlorisBoard](https://github.com/florisboard/florisboard). We use Google Gboard strictly as an internal quality benchmark against Nepali ground truth and never claim superiority without independent, reproducible evidence.

---

## Supported Keyboard Layouts

All Nepali layouts emit **standard Unicode Devanagari (NFC)** - never legacy font-encoded ASCII. Pick the exact layouts you want during **onboarding** (or anytime in **Settings -> Languages &amp; Layouts**). Switch layouts with a single tap on the **Flag button** on the Smartbar (to the right of the Voice Input mic), long-press the Flag button for the Akshar picker, or **long-press the wider Spacebar** to open the Android System Keyboard Picker.

| Layout | Badge | Default? | Designed For |
| :--- | :---: | :---: | :--- |
| **Nepali - Bakaman (`बकमान`)** | `🇳🇵` | Enabled | MPP/LTK traditional 4-row mobile layout (`ब क म ा न`) + 47-key hardware mapping. |
| **Nepali - Romanized (`hamro -> हाम्रो`)** | `🇺🇸→🇳🇵` | Enabled | Offline phonetic Nepali typing (`chha`/`cha`/`xa -> छ`, `hunchha`/`hunxa -> हुन्छ`) with natural English mixing. |
| **Nepali - Alphabet (`वर्णमाला`)** | `🇳🇵अ` | Enabled | Direct alphabetical Devanagari layout (`क-ह`, `अ-औ`) for learners and casual typists. |
| **English - US (`QWERTY`)** | `🇺🇸` | Enabled | Offline 58k-word English typing, completions, next-word predictions, and swipe typing. |
| **Nepali - Unicode Phonetic (`ट ◌ौ ◌े र त य`)** | `🇳🇵य` | Opt-in* | Community-requested 30-key (11-11-8) mobile direct Unicode grid with visual-only dotted circles. |
| **Nepali - Bakaman (Preeti Half-Shift)** | `🇳🇵प` | Opt-in* | Bakaman home row with 11 Preeti-style half-consonants on Shift. |

*\*Enable or preview any layout anytime in **Akshar -> Settings -> Languages &amp; Layouts** with visual key previews. Full key maps live in the [Keyboard Layouts Wiki](https://github.com/Rajsitaula/akshar/wiki/Keyboard-Layouts).*

---

## Download Android Alpha (`v0.9.0-alpha.5`)

Install permanently signed Akshar on Android 8.0+ side-by-side with Gboard, Hamro Keyboard, or FlorisBoard (`org.projectakshar.keyboard`):

### Google Play Closed Testing

Akshar Alpha (`org.projectakshar.keyboard`) is available through **Google Play Closed Testing**. From `v0.9.0-alpha.1` the Google Play build is the **Offline Complete Edition** (zero `INTERNET`; the microphone is used only for on-device voice typing after you allow it); builds up to `v0.8.0-alpha.1` were the Strict Offline Edition. The Play update is uploaded by the maintainer after the GitHub release, so it can reach testers later than the APKs below:

1. **Fill out the tester form first:** https://forms.gle/YvtEwjhJ9dVjb53t5
2. **Wait briefly** while your email address is added to the Google Play tester list.
3. **Join Testing on Google Play:** https://play.google.com/apps/testing/org.projectakshar.keyboard
4. **Download Akshar Keyboard from Google Play:** https://play.google.com/store/apps/details?id=org.projectakshar.keyboard *(Note: this link shows "Not Found" until Steps 1-3 are completed.)*

> **Note:** Use the **same Google account** for both the signup form and Google Play Store. Participation is optional - if you prefer zero Google account or form signup, use the direct signed GitHub APKs below.

<details>
<summary>नेपालीमा निर्देशन (अक्षरको बेटा परीक्षणमा सहभागी हुने तरिका)</summary>

अक्षरको बेटा परीक्षणमा सहभागी हुने तरिका:

१. सबैभन्दा पहिले तलको फाराम भर्नुहोस्।  
https://forms.gle/YvtEwjhJ9dVjb53t5

२. फाराम भरिसकेपछि केही समय पर्खनुहोस्। तपाईंको इमेल ठेगाना परीक्षकहरूको सूचीमा थपिनेछ।

३. सूचीमा इमेल थपिएपछि तलको लिङ्कमा गएर परीक्षणमा सहभागी हुनुहोस् (Join Testing)।  
https://play.google.com/apps/testing/org.projectakshar.keyboard

४. त्यसपछि गुगल प्ले स्टोरबाट अक्षर किबोर्ड डाउनलोड गर्नुहोस्।  
https://play.google.com/store/apps/details?id=org.projectakshar.keyboard

नोट: फाराम भर्दा र गुगल प्ले स्टोरमा एउटै गुगल खाता प्रयोग गर्नुहोला।

किबोर्ड प्रयोग गर्नुहोस्, त्रुटिहरू औँल्याउनुहोस् र आफ्ना अमूल्य सुझावहरू दिनुहोस्।

हाम्रो भाषा, हाम्रो अक्षर। 🇳🇵

</details>

### Direct Signed APK Downloads (No Account Required)

| Edition | Direct APK Download | Permissions &amp; What Is Inside |
| :--- | :--- | :--- |
| **Strict Offline Edition** | **[Download `akshar-v0.9.0-alpha.5-offline.apk`](https://github.com/Rajsitaula/akshar/releases/download/v0.9.0-alpha.5/akshar-v0.9.0-alpha.5-offline.apk)** | **CI-verified zero `INTERNET` and zero `RECORD_AUDIO`.** Nepali &amp; English typing (including authentic Preeti Half-Shift), genuine Material 3 Expressive design, neural Romanized transliteration, predictions, emoji search, stickers, Emoji Studio, and Nepali utilities, all on the device. It contains an inference runtime (ONNX Runtime) and the transliteration model, but no speech model and no microphone access. This is the edition in Akshar's self-hosted F-Droid repository. |
| **Offline Complete Edition** | **[Download `akshar-v0.9.0-alpha.5-offline-complete.apk`](https://github.com/Rajsitaula/akshar/releases/download/v0.9.0-alpha.5/akshar-v0.9.0-alpha.5-offline-complete.apk)** | **CI-verified zero `INTERNET`;** `RECORD_AUDIO` for voice typing only. Everything in Strict Offline plus automatic on-device voice typing by active layout: bundled Shrota ASR for all Nepali layouts (including Romanized) and Android's built-in on-device speech recognizer for English (Android 12+, zero cloud fallback). This is the edition built for Google Play. |
| **Full Edition** | **[Download `akshar-v0.9.0-alpha.5-full.apk`](https://github.com/Rajsitaula/akshar/releases/download/v0.9.0-alpha.5/akshar-v0.9.0-alpha.5-full.apk)** | Zero `INTERNET` today; `RECORD_AUDIO` for voice typing. Everything in Offline Complete plus optional Android system speech recognition fallback requiring explicit one-time user consent (and optional Android speech for Nepali). |

*The three editions share one application ID and one signing key, so only one of them can be installed at a time, and Android installs another edition of the same or a newer version over it as an update. Offline Complete was called Offline Voice during development (its Gradle flavor is still `voice`). Release assets up to `v0.8.0-alpha.1` were named `akshar-<tag>-offline-release.apk` and `akshar-<tag>-full-release.apk`.*

- **[Release Notes, SBOMs, Licence Notices, Build Provenance, Signing Cert &amp; `SHA256SUMS.txt` (`v0.9.0-alpha.5`)](https://github.com/Rajsitaula/akshar/releases/tag/v0.9.0-alpha.5)** &middot; **[Installation Guide](https://github.com/Rajsitaula/akshar/wiki/Installation)** &middot; **[नेपाली इन्स्टलेसन गाइड](https://github.com/Rajsitaula/akshar/wiki/Installation-ne)**

### F-Droid &amp; Obtainium

- **Akshar Official F-Droid Repository (GitHub Pages - Strict Offline Edition):** `https://rajsitaula.github.io/akshar/fdroid/repo` - automated via [`.github/workflows/fdroid-repo.yml`](.github/workflows/fdroid-repo.yml) using a dedicated repository signing key and the same permanently signed `org.projectakshar.keyboard` APKs as GitHub Releases (seamless in-place upgrades with GitHub Releases and Obtainium). Scan the QR code and follow step-by-step setup at **[projectakshar.org/download#fdroid](https://projectakshar.org/download#fdroid)** or read **[docs/FDROID.md](docs/FDROID.md)** (including Alpha/Beta/Stable channels and signing compatibility across Google Play, GitHub, and F-Droid).
- **Obtainium:** Import [`fastlane/obtainium/preview.json`](fastlane/obtainium/preview.json) *(Alpha/Beta)* or [`fastlane/obtainium/stable.json`](fastlane/obtainium/stable.json) *(Stable v1.0+)* for automatic updates straight from GitHub Releases.
- **Official F-Droid.org Main Repository:** Pure-FOSS build recipe updated for `v0.8.0-alpha.1` in [`fdroid/metadata/org.projectakshar.keyboard.yml`](fdroid/metadata/org.projectakshar.keyboard.yml) (builds Strict Offline with verified open-licensed dictionaries only, excluding unknown-license headwords). The submission to the official repository is on hold; the recipe is kept as a record (see [docs/FDROID.md](docs/FDROID.md)).

> [!WARNING]
> **Early Alpha Notice:** Akshar is in active early development and is **not yet production-ready**. Starting with `v0.7.0-alpha.1`, GitHub Releases ship permanently signed `org.projectakshar.keyboard` APKs matching Google Play (see [docs/RELEASE_SIGNING.md](docs/RELEASE_SIGNING.md) - if upgrading from earlier `org.akshar.keyboard.debug` alpha builds, this is a clean one-time install). Bundled Nepali dictionary frequencies remain provisional pending community-verified corpora, and broad physical-device QA is ongoing. An early native iOS prototype is in [`ios/`](ios/README.md) (build it from source; it is not on TestFlight or the App Store yet). Public SDK stability commitments remain deferred while Android daily-driver reliability and offline Nepali accuracy stay our focus.

---

## Feature Snapshot

Canonical machine-readable status lives in [`docs/feature-status.json`](docs/feature-status.json) and the [Features Wiki](https://github.com/Rajsitaula/akshar/wiki/Features).

### Available in Android Alpha

| Area | What you get |
| :--- | :--- |
| **Typing** | Bakaman, Preeti Half-Shift, Unicode Phonetic, Romanized Nepali (Architecture A active), Direct Alphabet, English QWERTY, and Bluetooth/USB physical keyboard Nepali mapping. Gesture / swipe typing (English &amp; transliteration-aided Nepali), conservative autocorrection with a 1-tap Undo chip. The keyboard remembers the suggestions you pick, on the device only (**Settings → User dictionaries** turns it off or clears it). |
| **Language data** | `AKD1` v1 Nepali lexicon + 58k English (SCOWL) offline dictionary (from `v0.9.0-alpha.1` the APKs carry the lexicon of this source tree, rebuilt from open sources only: <!--lex:entries-->196,585<!--/lex--> Nepali entries, see [docs/LEXICON_PROVENANCE.md](docs/LEXICON_PROVENANCE.md); APKs up to <!--lex:released-tag-->v0.8.0-alpha.1<!--/lex--> carried <!--lex:released-entries-->193,423<!--/lex--> entries that included the word lists quarantined since) |
| **Emoji &amp; stickers** | Larger 7-8/row emoji grid and offline CLDR v48 Nepali emoji search. 24 original Apache-2.0 animated Nepali character stickers, 116 artistic Devanagari text stickers (SIL OFL 1.1 fonts), and a custom text-to-sticker generator with automatic GIF/PNG delivery. |
| **Nepali tools** | Bikram Sambat month calendar (BS + AD per day, in the keyboard and as an in-app Nepali calendar), home screen Nepali date widget, Nepali snippets, `१२३ <-> 123` and Preeti-to-Unicode utilities, offline Nepali-English phrase translation, stylish English text. |
| **Editing** | Smart Phrases (save reusable multiline text with Nepali and/or Roman shortcuts, expand on explicit tap from suggestions or insert from the Smart Phrase panel, offline and excluded from cloud backups), 1-tap Smartbar selection actions (Sticker, Style, Smart Phrase, Convert), Devanagari-safe text editing, Smartbar Flag Switch (right of the Voice mic), an emoji key on the bottom row, today's date as a suggestion (`today`, `date`, `मिति`, `आज`, `aaja`), consistent multi-layout height and sizing controls. |
| **Look &amp; setup** | 1-step-per-screen bilingual onboarding wizard, live `EN / ने` app language toggle, 9-step graphical Quick Guide spotlight tour, grouped Settings Home, **14 themes**, each with day and night, in a two-column picker, plus your own photo (**Settings > Themes**; the photo stays on the phone), full Nepali UI (`values-ne`). |
| **Privacy &amp; distribution** | Clipboard and password-field privacy hardening, permanent release APK signing (`org.projectakshar.keyboard`), Google Play Closed Testing, self-hosted F-Droid repo, CycloneDX 1.5 SBOMs. Full Edition Voice Typing (`RECORD_AUDIO` only, zero `INTERNET`). |

### Experimental and on the roadmap

- **Experimental (new in `v0.9.0-alpha.1`, not yet tested on a physical device by the project):** on-device Nepali voice typing with the bundled Shrota Tiny v9 model (Offline Complete and Full Editions; one tap on the microphone key, audio never leaves the phone); neural Romanized Nepali transliteration with the bundled TransliterationLM `v8_compact` model by Nikit Hamal, MIT (all three editions, run through ONNX Runtime; on by default, **Settings → Typing → Neural transliteration** switches it off; the rule-based engine stays as the immediate row and the fallback); Emoji Studio, which blends two emoji into one sticker on the device (all three editions).
- **Experimental (earlier):** Offline pure-Kotlin handwriting pad (`HandwritingInputPanel`); opt-in experimental Architecture D neural fallback controller in the Rust library (disabled by default, no weights of its own bundled).
- **Planned / Deferred:** Official F-Droid.org main repository submission, optional ad-free GIFs (`full` edition), physical-device comparative benchmarks, and full TalkBack accessibility audit; public SDK API stability guarantees remain deferred until Android daily-driver v1.0 maturity. The native iOS app is an early prototype in `ios/` with no TestFlight or App Store release yet (CI builds it on macOS).

---

## Contribute &amp; Join the Community

Akshar succeeds only if ordinary Nepali speakers genuinely enjoy typing with it every day. **You do not need to know how to code to help:**

- **Nepali Speakers, Writers &amp; Testers:** Install the Android alpha, report missing words or awkward Romanized suggestions via [GitHub Issues](https://github.com/Rajsitaula/akshar/issues/new/choose), or share layout ergonomics feedback in [GitHub Discussions](https://github.com/Rajsitaula/akshar/discussions).
- **Nepali Linguists &amp; Translators:** Help verify vocabulary, Romanized variants, and Nepali UI translations (see [Linguistic Contributions](https://github.com/Rajsitaula/akshar/wiki/Linguistic-Contributions)).
- **Android, Kotlin, Web &amp; NLP Engineers:** Pick an open task from the [Project Board](https://github.com/users/Rajsitaula/projects/1) or read [CONTRIBUTING.md](CONTRIBUTING.md).

### Quick Build from Source

Full prerequisites (JDK 17, Android SDK 36, NDK 29, Rust 1.93, Python 3.12, Node 22) live in the [Build From Source Wiki](https://github.com/Rajsitaula/akshar/wiki/Build-From-Source).

```bash
git clone https://github.com/Rajsitaula/akshar.git
cd akshar

# Build Strict Offline, Offline Complete (flavor `voice`) and Full Android debug APKs
./gradlew assembleOfflineDebug assembleVoiceDebug assembleFullDebug

# Run shared KMP linguistic tests & Android unit tests
./gradlew :core:nepali-linguistics:jvmTest :app:testOfflineDebugUnitTest :app:testVoiceDebugUnitTest :app:testFullDebugUnitTest
```

---

## Support Akshar

Akshar is free and has no ads. If it helps you, you can **[buy the maintainer a momo](https://buymemomo.com/rajsitaula)**. Donations are optional and never change what Akshar accepts, reviews or ships.

---

## Ecosystem &amp; Documentation

Akshar is organized into six complementary pillars in one repository, currently focused on **Android Keyboard (40%)** and **Akshar Engine (35%)**, alongside **Akshar Corpus (10%)**, **Akshar Lab &amp; Website (10%)**, and **Akshar Benchmark (5%)** (with **SDK** product work deferred at 0%, and the **Native iOS** app an early community prototype in `ios/` with no planned maintainer time yet):

| Topic | Where to Read |
| :--- | :--- |
| **User Guides (EN / नेपाली)** | [Akshar Wiki](https://github.com/Rajsitaula/akshar/wiki) &middot; [Getting Started](https://github.com/Rajsitaula/akshar/wiki/Getting-Started) &middot; [FAQ](https://github.com/Rajsitaula/akshar/wiki/FAQ) &middot; [Troubleshooting](https://github.com/Rajsitaula/akshar/wiki/Troubleshooting) |
| **Architecture &amp; Engine** | [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) &middot; [docs/LANGUAGE_ENGINE.md](docs/LANGUAGE_ENGINE.md) &middot; [docs/NEPALI_LAYOUTS.md](docs/NEPALI_LAYOUTS.md) &middot; [Wiki: Testing](https://github.com/Rajsitaula/akshar/wiki/Testing) |
| **Corpus, Lab &amp; Benchmarks** | [docs/DATA_SOURCES.md](docs/DATA_SOURCES.md) &middot; [docs/CORPUS_GOVERNANCE.md](docs/CORPUS_GOVERNANCE.md) &middot; [docs/BENCHMARK_METHODOLOGY.md](docs/BENCHMARK_METHODOLOGY.md) &middot; [benchmarks/](benchmarks/) &middot; [website/](website/) |
| **Roadmap &amp; Releases** | [ROADMAP.md](ROADMAP.md) &middot; [CHANGELOG.md](CHANGELOG.md) &middot; [docs/RELEASE_SIGNING.md](docs/RELEASE_SIGNING.md) &middot; [docs/FDROID.md](docs/FDROID.md) &middot; [Wiki: Development Progress](https://github.com/Rajsitaula/akshar/wiki/Development-Progress) |
| **Privacy, Security &amp; Governance** | [PRIVACY.md](PRIVACY.md) &middot; [SECURITY.md](SECURITY.md) &middot; [GOVERNANCE.md](GOVERNANCE.md) &middot; [CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md) &middot; [CONTRIBUTING.md](CONTRIBUTING.md) |
| **Licensing &amp; Upstream** | [LICENSE](LICENSE) &middot; [NOTICE](NOTICE) &middot; [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) &middot; [docs/LICENSING.md](docs/LICENSING.md) &middot; [docs/UPSTREAM.md](docs/UPSTREAM.md) |

---

## AI-Assisted Development

**Built with AI. Maintained by humans. Open to everyone.**

Akshar embraces responsible AI-assisted software development to accelerate innovation and make Nepali language technology more accessible. We welcome both human-written and AI-assisted contributions, with an emphasis on correctness, security, privacy, and maintainability. Every contributor remains accountable for submitted code, and AI-assisted changes undergo automated testing, security checks, and licensing review.

We respect FlorisBoard's independent contribution policies ([upstream `AI_POLICY.md`](https://github.com/florisboard/florisboard/blob/main/AI_POLICY.md)) and never submit AI-generated contributions upstream in violation of its rules. Read Akshar's independent policy in [AI_POLICY.md](AI_POLICY.md).

---

## Upstream Acknowledgment, Contributors &amp; License

- **FlorisBoard Foundation:** Akshar is an independent Apache-2.0 derivative of **[FlorisBoard](https://github.com/florisboard/florisboard)** ([florisboard.org](https://florisboard.org), [Apache License 2.0](https://github.com/florisboard/florisboard/blob/main/LICENSE)), baseline commit `2a44855c`. Akshar preserves upstream copyright notices and Git history, and is not affiliated with, sponsored by, or endorsed by the FlorisBoard project. See [docs/UPSTREAM.md](docs/UPSTREAM.md).
- **License:** Akshar source code is licensed under the **[Apache License, Version 2.0](LICENSE)**. Third-party libraries and datasets remain under their respective licenses and attributions: SCOWL `en_US` (`SCOWL-Permissive`), Unicode CLDR (`Unicode-3.0`), community Akshar Corpus datasets (`CC0-1.0`), and the sources of the Nepali lexicon. The Nepali lexicon in this source tree holds <!--lex:entries-->196,585<!--/lex--> entries: <!--lex:from-hunspell-->49,931<!--/lex--> from the Madan Puraskar Pustakalaya (MPP) Hunspell dictionary (its roots and the forms its affix rules make, `LGPL-2.1-only`), <!--lex:from-own-lists-->303<!--/lex--> from the project's own lists (`Apache-2.0`) and <!--lex:from-admitted-->146,351<!--/lex--> words admitted by the project's pipeline on the evidence of open sources; weights and word pairs are computed from aggregate counts of open corpora (zero raw sentences). Each part keeps its own licence and attribution; the licence status of the combined file is stated in [docs/LEXICON_PROVENANCE.md](docs/LEXICON_PROVENANCE.md). The Academy-derived word lists (a third-party dump of the *Nepali Brihat Sabdakosh*; no licence was found for the data) are quarantined: no build of this source tree reads them. The APKs released up to <!--lex:released-tag-->v0.8.0-alpha.1<!--/lex--> carry the older lexicon of <!--lex:released-entries-->193,423<!--/lex--> entries that contained them. Full provenance lives in [NOTICE](NOTICE), [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md), [docs/LEXICON_PROVENANCE.md](docs/LEXICON_PROVENANCE.md), [docs/DATA_SOURCES.md](docs/DATA_SOURCES.md), and [app/src/main/assets/ime/dict/ne_NP/PROVENANCE.json](app/src/main/assets/ime/dict/ne_NP/PROVENANCE.json).

### Contributors

Akshar preserves FlorisBoard's original Git history to respect upstream authorship and maintain transparent development practices. As a result, GitHub's contributor count includes historical FlorisBoard contributors alongside Akshar's own contributors.

We gratefully acknowledge their foundational work and welcome new contributors to the Akshar community.

### Official website hosting

See [production deployment and Google Play bundle preparation](docs/PRODUCTION_DEPLOYMENT.md).
