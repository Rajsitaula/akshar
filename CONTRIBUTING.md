# Contributing to Akshar (अक्षर)

Thank you for your interest in contributing to the **Akshar (अक्षर) Nepali Language Technology Ecosystem** - *"Your language. Your keyboard. Your privacy."*

We welcome contributions across all six ecosystem pillars from Nepali speakers, linguists, writers, teachers, experienced Bakaman typists, Kotlin/Android/Swift/iOS/SvelteKit/Python developers, designers, translators, security reviewers, and everyday testers.

By participating, you agree to abide by our [Code of Conduct](CODE_OF_CONDUCT.md), [Governance](GOVERNANCE.md), and [AI Policy](AI_POLICY.md).

---

## Ways to Contribute (No Coding Required for Linguistic Work!)

1. **Akshar Lab (Community Contributions & Verification)** - Submit Romanized→Nepali pairs (including natural variations like `chha`/`cha`/`xa`), Nepali dictionary words, naturally written Nepali and mixed Nepali–English sentences, or verify pending submissions via `website/` (`/lab`) - see [docs/LAB_MODERATION.md](docs/LAB_MODERATION.md).
2. **Traditional Bakaman & Romanized Feedback** - Test Android Alpha APKs on your phone and report layout, conjunct, or ranking issues using our [GitHub Issue Templates](https://github.com/Rajsitaula/akshar/issues/new/choose).
3. **Akshar Corpus & Dictionaries** - Submit legally redistributable datasets with verified provenance and licensing via `tools/corpus/` and `tools/dict-pipeline/` - see [docs/CORPUS_GOVERNANCE.md](docs/CORPUS_GOVERNANCE.md).
4. **Akshar Benchmark** - Expand human-verified Nepali evaluation cases or run documented physical-device comparisons - see [docs/BENCHMARK_METHODOLOGY.md](docs/BENCHMARK_METHODOLOGY.md).
5. **Akshar Keyboard & Akshar Engine (Kotlin / Compose / KMP / Swift)** - Improve Romanized accuracy, prediction/autocorrection, Android IME UI/UX, accessibility, or native iOS integration (`app/`, `core/nepali-linguistics/`, `ios/`, `sdk/`).
6. **Official Website & Akshar Lab (SvelteKit / TypeScript / PostgreSQL)** - Improve UI/UX, bilingual Nepali/English translations, moderation tools, and playground parity (`website/`).
7. **Themes, Stickers, Translations & Security Reviews** - Craft Snygg themes, original open-licensed Nepali stickers, `values-ne` translations, or security audits.

---

## Development Setup by Component

### Android Keyboard & Akshar Engine (`app/`, `core/nepali-linguistics/`)
Pinned in [`gradle/tools.versions.toml`](gradle/tools.versions.toml): JDK 17 (JVM target 11), Android SDK 36 (`minSdk = 26`), Build Tools `36.0.0`, NDK `29.0.14206865`, CMake `4.1.2`, Rust `1.93.0`, Gradle `9.4.1`.

```bash
git clone https://github.com/Rajsitaula/akshar.git
cd akshar
./gradlew assembleOfflineDebug assembleVoiceDebug assembleFullDebug
./gradlew :core:nepali-linguistics:jvmTest :lib:kotlin:test :app:testOfflineDebugUnitTest
```

### iOS KMP Core (`core/nepali-linguistics/`, macOS only - no Android SDK needed)
```bash
./gradlew -Pakshar.kmpOnly=true \
  :core:nepali-linguistics:compileKotlinIosArm64 \
  :core:nepali-linguistics:iosSimulatorArm64Test \
  :core:nepali-linguistics:assembleNepaliLinguisticsKitDebugXCFramework
```

### Dictionary Pipeline, Akshar Corpus & Akshar Benchmark (Python 3.12+ stdlib only)
```bash
python3 -B -m unittest -v tools/dict-pipeline/test_pipeline.py
python3 -B -m unittest -v tools/corpus/test_corpus.py
python3 benchmarks/tools/check_leakage.py
python3 -B -m unittest -v benchmarks/tools/test_benchmark.py
```

### Website & Akshar Lab (`website/`, Node 22+)
```bash
cd website && cp .env.example .env && npm ci
npm run check && npm test && npm run build
```

---

## Coding, Dataset, Licensing & Privacy Standards

### Code & Architecture
- Follow official Kotlin coding conventions (`kotlin.code.style=official`) and TypeScript strict mode (`website/`).
- Keep platform-independent Nepali logic inside `:core:nepali-linguistics` (zero `java.*` / Android SDK imports in `commonMain`).
- Never commit fake buttons, placeholder functionality claimed as complete, fabricated benchmark numbers, or secrets/signing keys.

### Licensing & Attribution Compliance
- **New original source files:** Include `Copyright (C) 2026 The Akshar Contributors` (Apache-2.0 header).
- **Modified upstream FlorisBoard files:** Preserve all original `The FlorisBoard Contributors` / AOSP copyright headers verbatim and add `Modified 2026 by The Akshar Contributors` directly beneath (Apache-2.0 §4(b)).
- **Linguistic datasets:** Original Akshar Lab / community contributions use **`CC0-1.0`** where explicitly agreed by contributors; imported third-party datasets must retain their original licenses (`LGPL-2.1`, `SCOWL`, etc.) and provenance manifests. Never copy proprietary dictionaries, Gboard outputs, copyrighted news/books, or proprietary Preeti `.ttf` font files.

### Privacy & Security
- Never add tracking, analytics, advertising SDKs, or background keystroke/telemetry collection.
- Keep `offline` edition strictly free of `INTERNET` and `RECORD_AUDIO`.
- Respect Incognito mode, `IME_FLAG_NO_PERSONALIZED_LEARNING`, password/PIN fields, and `EXTRA_IS_SENSITIVE`.

### AI-Assisted Contributions
- **Built with AI. Maintained by humans. Open to everyone.** Both human-written and AI-assisted contributions are welcome under [AI_POLICY.md](AI_POLICY.md).
- Contributors remain 100% accountable for review, automated tests, security/privacy checks, and licensing compliance.
- Never silently merge unverified AI-generated vocabulary into production dictionaries.
- Never submit AI-generated PRs upstream to `florisboard/florisboard` in violation of FlorisBoard's independent [upstream AI Policy](https://github.com/florisboard/florisboard/blob/main/AI_POLICY.md).

### Documentation, Wiki & Project Tracking
- **Documentation as code:** Canonical Wiki pages live under [`wiki/`](wiki/) and synchronize automatically to the [GitHub Wiki](https://github.com/Rajsitaula/akshar/wiki) via `.github/workflows/wiki-sync.yml` after merging to `main`. Never rely on manual-only Wiki web edits for managed pages.
- **Keep docs synchronized:** Significant user-facing, layout, permission, dataset, or public API changes must update the matching canonical documentation/Wiki page in the same pull request (or include an explicit, reviewable `[docs-not-needed: <clear reason>]` explanation).
- **Milestones & GitHub Project:** See [docs/PROJECT_MANAGEMENT.md](docs/PROJECT_MANAGEMENT.md), [GitHub Milestones](https://github.com/Rajsitaula/akshar/milestones), and [Akshar Project Board](https://github.com/users/Rajsitaula/projects/1) for labels, status transitions, and how to pick up `good first issue` / `help wanted` tasks.
- **Verify Wiki automation locally:**
  ```bash
  python3 -B -m unittest -v scripts/wiki/test_wiki.py
  python3 -B scripts/wiki/generate.py --output-dir /tmp/akshar-wiki-check
  python3 -B scripts/wiki/validate.py --wiki-dir /tmp/akshar-wiki-check
  ```

---

## Pull Request Checklist

- [ ] Relevant CI checks pass locally or in GitHub Actions (Android/KMP, Corpus/Benchmark Python tests, Wiki checks, and/or Website `check`/`test`/`build`).
- [ ] Automated regression tests cover new/changed behavior.
- [ ] Upstream copyright headers preserved and modification notices added where applicable.
- [ ] Dataset provenance, licensing, and `THIRD_PARTY_NOTICES.md` updated for any new library or data source.
- [ ] Zero secrets, signing keys, PII, or private typing data committed.
- [ ] Documentation (`README.md`, `ROADMAP.md`, `ARCHITECTURE.md`, `CHANGELOG.md`, and relevant `wiki/*.md` pages) stays synchronized with actual implementation.
