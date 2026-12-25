# Architecture

**Akshar (अक्षर)** is organized as a single, upstream-friendly monorepo ([`https://github.com/Rajsitaula/akshar`](https://github.com/Rajsitaula/akshar)) containing six interconnected ecosystem pillars. It preserves [FlorisBoard](Upstream-FlorisBoard)'s Android directory structure (`app/`, `lib/*`, `gradle/`) and full upstream Git history from commit `2a44855c` while isolating all platform-independent Nepali linguistic intelligence inside a shared Kotlin Multiplatform module (`:core:nepali-linguistics`).

---

## Six-Pillar Ecosystem Topology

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

| Pillar | Directory / Module | Role |
| :--- | :--- | :--- |
| **[Akshar Keyboard](Akshar-Keyboard)** | `app/`, `lib/*`, `specs/`, `ios/` | Android (8.0+) Compose IME derived from FlorisBoard + early native Swift/SwiftUI iOS keyboard prototype |
| **[Akshar Engine](Akshar-Engine)** | `core/nepali-linguistics/` | Shared Kotlin Multiplatform offline Nepali & bilingual intelligence (`jvm` + `iosX64` / `iosArm64` / `iosSimulatorArm64`) |
| **[Akshar Corpus](Akshar-Corpus)** | `corpus/`, `tools/corpus/`, `tools/dict-pipeline/` | Open, provenance-tiered Nepali & English datasets, 8 JSON Schemas, multi-format import/export & dictionary builders |
| **[Akshar Lab & Website](Akshar-Lab)** | `website/` | Bilingual Nepali/English SvelteKit + TypeScript + PostgreSQL community platform, interactive playground & moderation console |
| **[Akshar Benchmark](Akshar-Benchmark)** | `benchmarks/` | 16-category evaluation protocol, 215-item CC0 seed suite (`0.1.0-seed`), leakage checker & deterministic evaluator |
| **[Akshar SDK](Akshar-SDK)** | `sdk/` | Public API documentation, SemVer stability policy, code-vs-data licensing guide & Kotlin/Swift examples |

---

## Monorepo Layout & Gradle Modules

```text
akshar/
├── app/                         # Android IME service, Compose UI, layouts, Snygg themes, offline & full flavors
├── lib/                         # Inherited FlorisBoard libraries (android, color, compose, kotlin, native, snygg)
├── core/nepali-linguistics/     # Akshar Engine (KMP: JVM 11 + NepaliLinguisticsKit static XCFramework)
├── specs/layouts/               # Machine-readable Nepali keyboard specs (Bakaman MPP/LTK)
├── ios/                         # Early native iOS prototype: SwiftUI app + UIKit keyboard extension over the KMP engine
├── corpus/                      # 8 JSON Schemas, 4 trust-tier dataset dirs, 7 manifests + catalog.json
├── tools/
│   ├── dict-pipeline/           # Reproducible verified dictionary builder (MPP ne_NP + SCOWL en_US)
│   └── corpus/                  # Multi-format CSV/TSV/JSON/JSONL/TXT import, NFC, PII filter, merge & export CLI
├── benchmarks/                  # Curated seed datasets (0.1.0-seed), leakage checker, metrics & evaluator
├── website/                     # Official Website & Akshar Lab (SvelteKit 2 + TS + PostgreSQL + Docker)
├── sdk/                         # SDK docs, API_STABILITY.md, LICENSING.md & Kotlin/Swift examples
└── docs/                        # Deep technical specs, threat model, governance, moderation & ADRs 0001–0004
```

### Active Gradle Modules ([`settings.gradle.kts`](https://github.com/Rajsitaula/akshar/blob/main/settings.gradle.kts))

- **`:core:nepali-linguistics`** - Always included (even with `-Pakshar.kmpOnly=true` on macOS/iOS CI). Pure Kotlin `commonMain` under `org.akshar.linguistics.*`.
- **`:app`** - Android IME (`FlorisImeService`), spellchecker (`FlorisSpellCheckerService`), Compose companion app (`FlorisAppActivity`), Room DBs (clipboard & personal dictionary), `JetPref` datastore, `NlpManager`, `AksharLinguisticsStore`, `LayoutManager`, `KeyboardManager`, `EditorInstance`, `ImeWindowController`, `ThemeManager`, and flavor-isolated `VoiceInputPanel` / `HandwritingInputPanel` / `TextEditingPanel` / `NepaliUtilitiesPanel`.
- **`:lib:android`, `:lib:color`, `:lib:compose`, `:lib:kotlin`, `:lib:snygg`** - Inherited FlorisBoard support libraries (system wrappers, WCAG/Material You palettes, Compose primitives, pure Kotlin utilities, and the data-driven Snygg v2 JSON stylesheet engine).
- **`:lib:native`** - Inherited Rust/JNI stub (`dummyAdd`, NDK `29.0.14206865`, CMake `4.1.2`, Rust `1.93.0`); evaluated for retention vs. removal if pure KMP satisfies all latency/memory budgets.
- **`:benchmark`** - Currently commented out (`//include(":benchmark")`) in `settings.gradle.kts` pending upgrade from `compileSdk = 34` / Java 8 to `compileSdk = 36` / AGP `9.0.0` / JVM 11.

---

## Android Keystroke-to-Commit Runtime Pipeline

```mermaid
sequenceDiagram
    participant User as User Touch
    participant UI as TextKeyboardLayout (Compose + Snygg)
    participant KM as KeyboardManager & LayoutManager
    participant Core as Akshar Engine (:core:nepali-linguistics)
    participant EI as EditorInstance (InputConnection)
    participant NLP as NlpManager & AksharLinguisticsStore
    participant Bar as Smartbar Candidates UI

    User->>UI: Tap / Long-Press key
    UI->>KM: Dispatch TextKeyData / MultiTextKeyData / Popup
    KM->>Core: Compose Devanagari / Transliterate Romanized token
    Core-->>KM: ComposeAction (deleteCharsBeforeCursor, insertText)
    KM->>EI: commitText / setComposingText (batch edit)
    EI-->>NLP: Content changed event (async coroutine)
    NLP->>Core: Query Nepali + English lexicons + UserLexiconOverlay
    Core-->>NLP: Ranked candidates (respecting isPrivateSession)
    NLP-->>Bar: StateFlow update (suggestions + undo tracking)
```

---

## Core Architectural Invariants & ADRs

1. **Zero unverified direct corpus merges:** Public [Akshar Lab](Akshar-Lab) submissions enter `pending` and require community verification or maintainer approval before export to [Akshar Corpus](Akshar-Corpus).
2. **Strict provenance separation:** `human-verified`, `imported`, `generated`, and `experimental` datasets are strictly isolated in manifests and automated checks.
3. **Offline-first package consumption:** Akshar Keyboard consumes versioned, SHA-256-verified offline `akshar-dict-v1` packages - never querying any contribution database directly.
4. **Strict Offline Edition invariance:** `offline` merged manifests are CI-verified to contain zero `INTERNET` and zero `RECORD_AUDIO` permissions.
5. **Data-driven extensibility:** Layouts, Snygg v2 themes, and dictionary packs are validated declarative data - zero dynamic DEX/JS execution.

### Architecture Decision Records (`docs/adr/`)

- [ADR-0001: Upstream Base Selection (`2a44855c`)](https://github.com/Rajsitaula/akshar/blob/main/docs/adr/0001-upstream-base-selection.md)
- [ADR-0002: Shared Cross-Platform KMP Linguistic Core](https://github.com/Rajsitaula/akshar/blob/main/docs/adr/0002-shared-cross-platform-linguistic-core.md)
- [ADR-0003: Branding, Package Namespace & Coexistence (`org.projectakshar.keyboard`)](https://github.com/Rajsitaula/akshar/blob/main/docs/adr/0003-branding-and-coexistence.md)
- [ADR-0004: Distribution Variants (`offline` vs. `full`)](https://github.com/Rajsitaula/akshar/blob/main/docs/adr/0004-distribution-variants-offline-vs-full.md)

---

## Related Wiki Pages & Source Links

- **Wiki:** [Android Development](Android-Development) · [iOS Development](iOS-Development) · [Akshar Engine](Akshar-Engine) · [Security](Security) · [Upstream FlorisBoard](Upstream-FlorisBoard)
- **Repository:** [`ARCHITECTURE.md`](https://github.com/Rajsitaula/akshar/blob/main/ARCHITECTURE.md) · [`docs/ARCHITECTURE.md`](https://github.com/Rajsitaula/akshar/blob/main/docs/ARCHITECTURE.md) · [`docs/adr/README.md`](https://github.com/Rajsitaula/akshar/blob/main/docs/adr/README.md)
