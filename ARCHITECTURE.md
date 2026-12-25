# Akshar Ecosystem Architecture

**Akshar (अक्षर)** - *"Your language. Your keyboard. Your privacy."*

Akshar is an independent, community-driven, open-source **Nepali language technology ecosystem** built around six interconnected components inside a single cohesive monorepo (`https://github.com/Rajsitaula/akshar`) that preserves [FlorisBoard](https://github.com/florisboard/florisboard)'s upstream Git history and Apache License 2.0 obligations.

For deep Android IME internals, see [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md), [docs/LANGUAGE_ENGINE.md](docs/LANGUAGE_ENGINE.md), [docs/IOS.md](docs/IOS.md), and the Architecture Decision Records in [docs/adr/](docs/adr/README.md).

---

## 1. The Six Interconnected Pillars

```mermaid
flowchart LR
    Community["Nepali Community & Linguists"] --> Lab["Akshar Lab & Website (website/)"]
    Lab -->|"Validated + Human-Verified"| Corpus["Akshar Corpus (corpus/ + tools/corpus/)"]
    Corpus -->|"Reproducible Offline Packages"| DictPipe["Dictionary Pipeline (tools/dict-pipeline/)"]
    DictPipe -->|"Versioned TSV + SHA-256"| Engine["Akshar Engine (core/nepali-linguistics/)"]
    Engine -->|"JVM / Android"| Android["Akshar Keyboard - Android (app/)"]
    Engine -->|"NepaliLinguisticsKit XCFramework"| iOS["Akshar Keyboard - iOS (ios/)"]
    Engine -->|"Public KMP / Swift APIs"| SDK["Akshar SDK (sdk/)"]
    Engine -->|"Offline Evaluation"| Bench["Akshar Benchmark (benchmarks/)"]
    Bench -. "Measured Quality Feedback" .-> Engine
```

| Pillar | Directory / Module | Purpose | Current Verified State |
| :--- | :--- | :--- | :--- |
| **1. Akshar Keyboard** | `app/`, `lib/*`, `specs/`, `ios/` | Flagship Android (8.0+) keyboard derived from FlorisBoard (`2a44855c`) and an early native Swift/SwiftUI iOS keyboard prototype | Android Alpha published (`v0.1.0-alpha.1`) + Phase 2/3 language intelligence, Flag Language Switch, voice (`full`), offline handwriting, text editing & Nepali utilities implemented; early iOS app + keyboard extension prototype in `ios/` |
| **2. Akshar Engine** | `core/nepali-linguistics/` | Shared Kotlin Multiplatform (JVM 11 + `iosX64`/`iosArm64`/`iosSimulatorArm64` `NepaliLinguisticsKit` XCFramework) offline Nepali & bilingual intelligence | Implemented (104 unit tests passing, `-Werror` clean, verified on the bundled Nepali and English dictionaries; macOS iOS compilation verified in CI) |
| **3. Akshar Corpus** | `corpus/`, `tools/corpus/`, `tools/dict-pipeline/` | Open, versioned, provenance-separated Nepali & English linguistic datasets + reproducible multi-format import/validation/export pipelines | Implemented (8 JSON Schemas, 4 provenance tiers, MPP `ne_NP` (LGPL-2.1) and SCOWL `en_US` vocabularies imported, multi-format CSV/TSV/JSON/JSONL/TXT CLI, 25 pipeline/corpus tests) |
| **4. Akshar Lab & Website** | `website/` | Bilingual Nepali/English SvelteKit + TypeScript + PostgreSQL + Docker website, community contribution & verification platform, interactive engine playground, and protected admin moderation dashboard | Implemented (21 routes, PostgreSQL schema + migrations, Cloudflare Turnstile, rate limiter, PII validator, moderation state machine, engine parity playground, Vitest test suite) |
| **5. Akshar Benchmark** | `benchmarks/` | Reproducible offline/online linguistic & performance benchmark suite using Google Gboard as external quality benchmark (human-verified Nepali ground truth) | Implemented (methodology, 215 curated seed items across 4 JSONL suites, leakage checker, CER/WER/Top-1/Top-3/FAR metrics, 17 tests; physical-device Gboard measurements pending) |
| **6. Akshar SDK** | `sdk/` | Reusable developer documentation, SemVer stability policy, licensing playbooks, and Kotlin/Swift examples wrapping `:core:nepali-linguistics` without code duplication | Implemented (`sdk/README.md`, `API_STABILITY.md`, `LICENSING.md`, Kotlin & Swift integration examples) |

---

## 2. Monorepo Layout (Upstream-Friendly)

Akshar keeps FlorisBoard's existing Android directory layout (`app/`, `lib/*`, `gradle/`) intact so upstream bug fixes remain easy to inspect and cherry-pick, while placing all Akshar ecosystem components in clean top-level directories:

```text
akshar/
├── app/                         # Android IME service, Compose UI, layouts, Snygg themes, offline & full flavors
├── lib/                         # Inherited FlorisBoard libraries (android, color, compose, kotlin, native, snygg)
├── core/nepali-linguistics/     # Akshar Engine (Kotlin Multiplatform: JVM + iOS NepaliLinguisticsKit XCFramework)
├── specs/layouts/               # Machine-readable Nepali keyboard layout specifications (Bakaman MPP/LTK)
├── ios/                         # Native iOS keyboard architecture & Swift bridge to NepaliLinguisticsKit
├── corpus/                      # Akshar Corpus JSON schemas, dataset manifests, and small seed resources
├── tools/
│   ├── dict-pipeline/           # Reproducible verified dictionary builder (LibreOffice MPP ne_NP + SCOWL en_US)
│   └── corpus/                  # Multi-format CSV/TSV/JSON/JSONL/TXT corpus import, PII filter, merge & export CLI
├── benchmarks/                  # Akshar Benchmark datasets, leakage checker, metrics & evaluation harness
├── website/                     # Official Akshar Website & Akshar Lab (SvelteKit + TS + PostgreSQL + Docker)
├── sdk/                         # Akshar SDK docs, SemVer stability policy, licensing guide & Kotlin/Swift examples
└── docs/                        # Deep technical specs, threat model, governance, moderation & ADRs
```

---

## 3. Continuous Ecosystem Improvement Workflow

```text
Community Contributions (Akshar Lab)
  → Automated Validation (NFC Unicode, PII Scrubbing, Duplicate & Spam Checks, Turnstile)
  → Human Verification & Moderation (Pending → Verified / Disputed / Rejected)
  → Akshar Corpus (Tier-Isolated Versioned Datasets + Manifests)
  → Reproducible Compilation (tools/corpus + tools/dict-pipeline → SHA-256 Offline Package)
  → Akshar Engine (:core:nepali-linguistics - 100% Offline Runtime)
  → Automated Benchmarks & Leakage Gates (benchmarks/)
  → Versioned Keyboard & SDK Releases (Strict Offline & Full Editions)
```

Key invariants enforced across the pipeline:

1. **Zero unverified direct merges:** Public Akshar Lab submissions enter a `pending` state and require independent community confirmations or trusted reviewer approval before export into Akshar Corpus.
2. **Strict provenance separation:** `human-verified`, `imported`, `generated`, and `experimental` datasets are tracked separately in `corpus/manifests/`. Unverified AI-generated vocabulary is never silently merged into production dictionaries.
3. **Offline-first package consumption:** Akshar Keyboard consumes versioned, SHA-256-verified offline dictionary packages with rollback metadata - never querying the community contribution database directly.
4. **Strict Offline Edition invariance:** The `offline` Android flavor (`app/src/main/AndroidManifest.xml` + `offline` flavor) is CI-verified to contain **zero `INTERNET`** and **zero `RECORD_AUDIO`** permissions. Optional connected features (e.g., `SpeechRecognizer` voice typing) are isolated exclusively to the `full` flavor (`app/src/full/AndroidManifest.xml`).

---

## 4. Related Governance & Technical Specifications

- [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) - Detailed Android IME & FlorisBoard baseline module architecture
- [docs/LANGUAGE_ENGINE.md](docs/LANGUAGE_ENGINE.md) - Romanized transliteration, phonetic lattice, and prediction specification
- [docs/NEPALI_LAYOUTS.md](docs/NEPALI_LAYOUTS.md) - Traditional Bakaman, Preeti-style, Romanized, and Direct Alphabet specifications
- [docs/CORPUS_GOVERNANCE.md](docs/CORPUS_GOVERNANCE.md) - Dataset provenance, licensing, PII filtering, and release/rollback lifecycle
- [docs/LAB_MODERATION.md](docs/LAB_MODERATION.md) - Akshar Lab submission moderation, spam/Turnstile defenses, and reviewer rules
- [docs/BENCHMARK_METHODOLOGY.md](docs/BENCHMARK_METHODOLOGY.md) - Public evaluation protocol and Google Gboard comparison standards
- [docs/THREAT_MODEL.md](docs/THREAT_MODEL.md) - Keyboard & ecosystem security threat model and mitigations
- [docs/UPSTREAM.md](docs/UPSTREAM.md) - Upstream FlorisBoard tracking and separation of independent policies
