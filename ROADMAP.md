# Roadmap - Akshar (अक्षर) Ecosystem & Keyboard

**Tagline:** *Your language. Your keyboard. Your privacy.*  
**Primary External Quality Benchmark:** Google Gboard *(evaluated against human-verified Nepali ground truth)*

This living roadmap tracks the complete **Akshar (अक्षर) Nepali Language Technology Ecosystem** - **Akshar Keyboard**, **Akshar Engine**, **Akshar Corpus**, **Akshar Lab & Website**, **Akshar Benchmark**, and **Akshar SDK** - under our accelerated, milestone-driven parallel development strategy.

> [!IMPORTANT]
> **Milestone-driven delivery & honesty:** Timelines are ambitious targets, not rigid waiting periods. Quality, linguistic accuracy, privacy, and licensing compliance are never sacrificed for dates. We never market experimental features as production-ready or fabricate benchmark scores.

---

## Engineering Attention Allocation (Android-First, iOS-Last)

- **40%** - Android Keyboard (daily-driver reliability, permanent APK signing, layout accuracy, responsiveness, consistent sizing, accessibility, physical-device polish)
- **35%** - Akshar Engine (offline Romanized Nepali transliteration, colloquial & inflected handling, contextual prediction, conservative autocorrection)
- **10%** - Akshar Corpus (verified dataset infrastructure, provenance tracking, import pipelines)
- **10%** - Akshar Lab & Website (focused community linguistic contribution & human verification workflows)
- **5%** - Akshar Benchmark (expanded real-world evaluation & regression benchmarks)
- **0%** - Public SDK product development *(deferred; internal KMP APIs preserved)*
- **0%** - Native iOS development *(no planned maintainer time; an early community prototype is in `ios/` and CI builds it on macOS)*

---

## Release Quality Gates (Non-Negotiable)

1. **Correct Traditional Bakaman typing** validated by experienced Nepali typists.
2. **Reliable Devanagari Unicode composition** passing conjunct, matra, Preeti-order `ि`, deletion, and multi-app editing tests.
3. **Accurate Nepali & Romanized suggestions** with conservative autocorrection verified by public benchmarks (zero aggressive replacement of valid Nepali or proper nouns).
4. **Responsive performance** on affordable Android devices (<16.6 ms keypress processing, <30 ms local suggestion latency).
5. **Verified privacy protections** (zero keystroke telemetry, sensitive-field/incognito isolation, CI-verified zero `INTERNET` / `RECORD_AUDIO` in Strict Offline Edition).
6. **Genuine working features** (zero placeholder UI or simulated metrics).
7. **Complete license & attribution compliance** (Apache-2.0, preserved FlorisBoard notices, audited third-party & dataset provenance).

---

## Completed & Active Milestones

### Phase 0 - Project Foundation - ✅ Completed
- [x] Clone FlorisBoard (`2a44855c`), preserve full Git history, configure `origin` (`Rajsitaula/akshar`) and `upstream` (`florisboard/florisboard`).
- [x] Establish **Akshar (अक्षर)** branding, adaptive icon, coexistence ID (`org.akshar.keyboard` / `.debug`), `ui://akshar/` deep links, independent `AI_POLICY.md`, and complete governance/architecture/security/licensing docs + ADRs `0001`–`0004`.
- [x] Configure GitHub Actions CI, issue/PR templates, and verify baseline green build.

### Phase 1 - Functional Android Alpha (`v0.1.0-alpha.1`) - ✅ Published on GitHub Releases
- [x] Remove license-conflicting `han.sqlite3` (7.43 MB) and configure `offline` / `full` Gradle product flavors.
- [x] Build shared KMP `:core:nepali-linguistics` (`DevanagariScript`, `DevanagariUnicodeComposer`, `DevanagariDeletionEngine`, `BakamanKeyMapper`, provisional starter `NepaliCoreLexicon`, `RomanizedNepaliTransliterator`, `NepaliWordPredictor`).
- [x] Ship Traditional Bakaman (`nepali_bakaman` + `nepali_bakaman_preeti`), Romanized Nepali (`nepali_romanized`), Direct Nepali Alphabet (`nepali_alphabet`), English QWERTY, Nepali numerals/symbols, 4 Akshar Snygg themes, and full Nepali UI localization (`values-ne`).
- [x] Publish official GitHub Pre-Release [`v0.1.0-alpha.1`](https://github.com/Rajsitaula/akshar/releases/tag/v0.1.0-alpha.1) with direct installable `.apk` files and `SHA256SUMS.txt`.
- [ ] Complete broad physical-device QA matrix across Android OEMs and target apps (ongoing with project owner & community).

### Phase 2 - Akshar Engine, Open Dictionaries & Language Intelligence - ✅ Core Implemented (`v0.2.0-alpha.1` Published)
- [x] Build reproducible, license-audited dictionary pipeline (`tools/dict-pipeline/`) generating **50,000-word Nepali** (LibreOffice/MPP `ne_NP`, LGPL-2.1) and **58,000-word English** (SCOWL `en_US`, Permissive) dictionaries, replacing unattributed upstream `ime/dict/data.json`, with `--extra-nepali`/`--extra-bigrams`/`--blocklist` hooks for future curated imports.
- [x] Upgrade `:core:nepali-linguistics` with `AksharDictionaryLoader`, binary-search sorted indices (~59 µs prefix lookup), `UserLexiconOverlay` (personal words, shortcuts, blocklist, private-session-safe rejection learning), `EnglishWordEngine`, conservative `NepaliAutocorrectEngine`, `BikramSambatCalendar` (1970–2100 BS), clean-room `PreetiUnicodeConverter`, `NepaliSnippets`, and `XCFramework("NepaliLinguisticsKit")` (104 unit tests).
- [x] Wire shared `AksharLinguisticsStore`, personal dictionary Room/System DB bridge (excluded from cloud backup), 1-tap Backspace correction/transliteration undo, real autocorrect toggle, and **Flag Language Switch** (`🇳🇵`, `🇺🇸→🇳🇵`, `🇳🇵अ`, `🇺🇸`) + Spacebar long-press system keyboard picker UX.
- [x] Verify `:core:nepali-linguistics` compiles and passes tests for **iOS** on `macos-latest` CI (`iosArm64` + `iosSimulatorArm64Test` + `NepaliLinguisticsKit`).
- [x] Implement reproducible vocabulary ingestion (`process_vocabulary.py`), compact build-time `AKD1` v1 binary lexicon (`akd_compiler.py` + pure KMP `AksharBinaryLexicon` with O(1) `wordMetaTable`), and Settings -> Clear learned typing data (`v0.4.0-alpha.1`).
- [x] Integrate expanded **136,940-word** headword-only Nepali vocabulary (`akshar_ne_v1.akd`, zero definitions/editorial content) calibrated with independent empirical frequencies and 12,000 contextual bigrams from University of Leipzig `nep_news_2020_100K` (`CC-BY-4.0`) (`+35.7%` attested types, `+42.8%` relative open-domain next-word Top-1 gain on `0.1.0-seed`, `0.00%` FAR, `13.67 MB` JVM heap).
- [x] Append **61,010** normalized inflected word forms appearing in definition text (`extended_definition_words.txt.gz`, word forms only, zero definitions; project-owner decision `2026-12-22`, excluded from official F-Droid pure-FOSS builds), expanding `akshar_ne_v1.akd` from `136,940` to **`193,423` unique Nepali words** (`+56,483` new entries).
- [x] Quarantine the Academy-derived word lists of the two items above and rebuild the Nepali lexicon from open sources only (`2026-12-24`); every statement of its size, sources and licences is now written from one record by `tools/provenance/sync.py`. Present numbers: [docs/LEXICON_PROVENANCE.md](docs/LEXICON_PROVENANCE.md).
- [ ] Incorporate additional community-verified Nepali Romanized pairs, conversational sentences, and spelling corrections via Akshar Corpus & Lab.

### Phase 3 - Productivity, Privacy Hardening & Nepali Utilities - ✅ Core Implemented
- [x] Harden Clipboard Manager & `NlpManager` (suppress capture, media cloning, and smartbar suggestions in Incognito, password/PIN fields, and `EXTRA_IS_SENSITIVE` on API 26–36).
- [x] Harden `ZipUtils` against Zip-Slip & streamed Zip-Bombs (+ unit tests) and guard all `Devtools` routes/deep links/overlays behind `BuildConfig.DEBUG`.
- [x] Implement flavor-isolated **Voice Typing** (`full` flavor only for `RECORD_AUDIO`; strict-offline privacy notice + system voice handoff in `offline`; blocked in password fields).
- [x] Implement 100% offline pure-Kotlin **Handwriting Recognition** canvas (`StrokeTemplateHandwritingRecognizer` + unit tests).
- [x] Implement Devanagari akshara-safe **Text Editing Panel** and **Nepali Utilities Panel** (Bikram Sambat date picker, Nepali snippets, `१२३↔123` converter, clean-room Preeti↔Unicode converter).
- [x] Re-enable and tune **Gesture / Swipe Typing** for English & Romanized Nepali (`AksharSwipeTypingPolicy`, automatically suppressed on Bakaman, Preeti, and Direct Alphabet) (`v0.3.0-alpha.1`).
- [x] Stabilize multi-layout keyboard height across Bakaman, Preeti, Romanized, English, and Alphabet (`FlorisImeSizing.effectiveSizingRowCount`) and surface **Keyboard Height, Width & Layout Mode** controls under Settings -> Keyboard -> Layout & Sizing synced with `ImeWindowConfig` (`v0.3.0-alpha.1`).
- [x] Implement community-requested **Nepali - Unicode Phonetic** (`nepali_unicode_phonetic`, MPP mobile 11-11-8 direct Unicode grid) with visual-only dotted circles, visual layout preview cards in Settings -> Languages & Layouts, onboarding shortcut, and interactive Website preview & practice pad (`v0.4.0-alpha.1`).

### Ecosystem Launch - Akshar Corpus, Lab, Website, Benchmark & SDK - ✅ Foundations Implemented
- [x] **Akshar Corpus (`corpus/`, `tools/corpus/`):** 8 JSON Schemas, 4-tier provenance separation, multi-format CSV/TSV/JSON/JSONL/TXT CLI with NFC normalization, PII filtering, conflict resolution, and SHA-256 package manifests with rollback metadata (19 tests).
- [x] **Akshar Benchmark (`benchmarks/`):** 16-category methodology, 215 curated seed items (`0.1.0-seed` toward 5,000 target), leakage checker, CER/WER/Top-1/Top-3/FAR metrics engine, and Gboard physical-device comparison template (17 tests).
- [x] **Official Website & Akshar Lab (`website/`):** Bilingual Nepali/English SvelteKit + TypeScript + PostgreSQL + Docker app with all 21 routes, env-configurable domain, Cloudflare Turnstile, rate limiter, PII validator, moderation state machine, protected `/admin` dashboard, and interactive `/playground` with engine parity tests.
- [x] **Akshar SDK & iOS Architecture (`sdk/`, `ios/`):** SemVer stability policy, licensing playbooks, Kotlin & Swift integration examples, and Swift `NepaliLinguisticsKit` bridge scaffold.
- [x] Wire JVM CLI benchmark runner (`:core:nepali-linguistics:runBenchmark`) executing directly against `benchmarks/datasets/` in CI with Wave 1 baseline comparison ([`benchmarks/reports/wave1-vs-v0.2.0-baseline.md`](benchmarks/reports/wave1-vs-v0.2.0-baseline.md)) and 9 automated non-regression gates (`v0.3.0-alpha.1`).
- [ ] Deploy Akshar Website & Lab once owner selects a domain and approves hosting infrastructure.

### Phase 4 - Modern Expressive Features (Core Shipped in `v0.3.0` - `v0.7.1+`)
- [x] 100% offline Nepali Emoji Search via Unicode CLDR v48 `annotations/ne.xml` (`akshar_emoji_ne.tsv`, 267 emojis, Devanagari + Romanized + English search) (`v0.3.0-alpha.1`) + larger 7-8/row emoji grid and top-level Emoji/Stickers tabs.
- [x] Original openly licensed Nepali stickers (24 Apache-2.0 illustrated Nepali character VectorDrawables + 12 dual-keyframe animated Momo Couple VectorDrawable stickers + 116 artistic Devanagari text stickers using 3 unmodified SIL OFL 1.1 fonts + custom text-to-sticker creator + pure-Kotlin transparent animated GIF89a / static PNG auto-delivery).
- [x] 1-tap Smartbar Selection Actions bar (`Sticker`, `Style`, `Translate`, `Convert`) with sensitive-field/Incognito privacy gating.
- [x] Stylish English Unicode text converter (8 styles, TalkBack accessibility warnings, strict Devanagari pass-through guard) (`v0.3.0-alpha.1`).
- [x] Strict-Offline-safe pluggable Translation panel with 146-phrase offline Nepali-English lookup & password/Incognito privacy gate (`v0.3.0-alpha.1`); optional on-device neural translation & ad-free GIF provider planned next.

### Phase 5 - Polish, Permanent Signing, Accessibility & Android Stable v1.0
- [x] Configure permanent release APK signing keystore (`docs/RELEASE_SIGNING.md`), official package ID `org.projectakshar.keyboard`, Google Play Closed Testing (Strict Offline), self-hosted GitHub Pages F-Droid repository, and CycloneDX 1.5 SBOM validation (`v0.7.0-alpha.1` - `v0.7.1-alpha.1`).
- [x] Graphical 9-step Quick Guide spotlight tour, 1-step-per-screen bilingual onboarding wizard with top-right `EN | ने` app language toggle, 6 new original Nepali art themes (10 built-in themes total), physical/hardware keyboard Nepali mapping, and native library size optimization (~4 MB reclaimed across 4 ABIs).
- [ ] Foldable/tablet/split polish, full Nepali + English TalkBack accessibility audit, and low-end physical-device profiling.
- [ ] Physical-device comparative benchmark runs against Gboard (offline & online separately) with published reproducible reports.
- [ ] Public Android Beta, security/privacy/license audits, Official F-Droid.org main repository submission (`fdroiddata` MR), and Google Play open rollout -> **Android v1.0**.

### Phases 6–8 - Native iOS App & Stable v1.0 (`Early Prototype` - Android-First Priority)
- *An early native iOS prototype (SwiftUI companion app + UIKit keyboard extension over `NepaliLinguisticsKit.xcframework`) is in [`ios/`](ios/README.md); build it from source. It has not been tested on physical iPhones or released, and Android stays the priority. Milestones 7–8 remain open without committed dates.*
- [ ] Bring the `ios/` prototype to daily-driver quality over the CI-verified `NepaliLinguisticsKit.xcframework` (zero Full Access required for offline typing, Jetsam <= 30–48 MB budget).
- [ ] TestFlight beta, App Store compliance review, and **iOS v1.0** sharing the same Akshar Corpus packages and cross-platform regression tests.

---

## Live Tracking & Public Documentation

- **GitHub Wiki (Self-Updating, Bilingual):** [Akshar Wiki](https://github.com/Rajsitaula/akshar/wiki) · [Development Progress](https://github.com/Rajsitaula/akshar/wiki/Development-Progress)
- **GitHub Milestones & Issues:** [Milestones](https://github.com/Rajsitaula/akshar/milestones) · [GitHub Project Board](https://github.com/users/Rajsitaula/projects/1) · [Project Management Guide](docs/PROJECT_MANAGEMENT.md)
