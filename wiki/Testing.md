# Testing & Verification

A Nepali keyboard succeeds or fails on **Devanagari Unicode correctness, Bakaman accuracy, natural Romanized transliteration, zero-lag typing, and verifiable privacy boundaries**. Akshar validates every ecosystem pillar automatically in GitHub Actions while keeping an honest distinction between automated unit checks and physical-device QA.

> [!IMPORTANT]
> **Unit Tests ≠ Production Readiness:** Passing unit tests across Kotlin, Python, and TypeScript confirms regression safety for implemented logic, but **does not** replace physical-device testing across Android OEMs, target apps (WhatsApp, Messenger, Chrome/WebView, banking apps), TalkBack accessibility audits, or hardware latency/memory benchmarks. Headless Linux CI cannot run Android emulators.

---

## Automated Test Suites & CI Matrix

<!-- AKSHAR:GENERATED:START id="test-suites" -->
| Suite | Directory | Test Files | Test Cases | Command |
| :--- | :--- | ---: | ---: | :--- |
| Akshar Engine (KMP `commonTest`) | [`core/nepali-linguistics/src/commonTest`](https://github.com/Rajsitaula/akshar/tree/main/core/nepali-linguistics/src/commonTest) | 56 | 619 | `./gradlew :core:nepali-linguistics:jvmTest` |
| Android App Unit Tests | [`app/src/test`](https://github.com/Rajsitaula/akshar/tree/main/app/src/test) | 102 | 856 | `./gradlew :app:testOfflineDebugUnitTest :app:testFullDebugUnitTest` |
| Dictionary Pipeline Tests | [`tools/dict-pipeline`](https://github.com/Rajsitaula/akshar/tree/main/tools/dict-pipeline) | 8 | 219 | `python3 -B -m unittest -v tools/dict-pipeline/test_pipeline.py` |
| CycloneDX SBOM & Compliance Tests | [`tools/sbom`](https://github.com/Rajsitaula/akshar/tree/main/tools/sbom) | 1 | 9 | `python3 -B -m unittest -v tools/sbom/test_sbom.py` |
| Akshar Corpus CLI Tests | [`tools/corpus`](https://github.com/Rajsitaula/akshar/tree/main/tools/corpus) | 1 | 27 | `python3 -B -m unittest -v tools/corpus/test_corpus.py` |
| Akshar Benchmark Tests | [`benchmarks/tools`](https://github.com/Rajsitaula/akshar/tree/main/benchmarks/tools) | 3 | 46 | `python3 -B -m unittest discover -v -s benchmarks/tools -p 'test_*.py'` |
| Website & Akshar Lab Tests | [`website/src`](https://github.com/Rajsitaula/akshar/tree/main/website/src) | 45 | 301 | `cd website && npm test` |
| Wiki Automation Tests | [`scripts/wiki`](https://github.com/Rajsitaula/akshar/tree/main/scripts/wiki) | 1 | 29 | `python3 -B -m unittest -v scripts/wiki/test_wiki.py` |
| Project Automation Tests | [`scripts/project`](https://github.com/Rajsitaula/akshar/tree/main/scripts/project) | 1 | 23 | `python3 -B -m unittest -v scripts/project/test_project_automation.py` |
| **Total** | - | **218** | **2,129** | See [`Akshar CI`](https://github.com/Rajsitaula/akshar/blob/main/.github/workflows/android.yml) |
<!-- AKSHAR:GENERATED:END id="test-suites" -->

---

## 12-Layer Verification Strategy (`docs/TESTING.md`)

Akshar's testing blueprint in [`docs/TESTING.md`](https://github.com/Rajsitaula/akshar/blob/main/docs/TESTING.md) spans 12 progressive verification layers:

1. **Layers 1–2 (Active in CI):** Unit, property-based (`kotest-property`), coroutine (`turbine`), and cross-platform KMP `commonTest` parity across JVM and iOS Simulator.
2. **Layers 3–5 (Active in KMP tests & Benchmark seeds):** Exhaustive 47-key Bakaman mapping tests, 19 mandatory complex Devanagari golden words (`नमस्ते`, `काठमाडौं`, `कृष्ण`, `क्षत्री`, `ज्ञानी`, `श्रमिक`, `विद्यालय`, `प्रकृति`, `विश्वविद्यालय`, `अन्तर्राष्ट्रिय`, `संविधान`, `राष्ट्रपति`, `अक्षर`, `छुट्टी`, `उत्कृष्ट`, `गर्छन्`, `पृथ्वी`, `हृदय`, `द्वन्द्व`), eyelash-ra (`र्‍`), Preeti `ि` reorder, step-wise deletion, and Romanized transliteration regressions.
3. **Layer 6 (Tooling Active; Engine Runner & Device Runs Pending):** Reproducible evaluation via [Akshar Benchmark](Akshar-Benchmark) (`check_leakage.py`, `evaluate.py`).
4. **Layer 7 (Active in CI & Unit Tests):** Merged-manifest permission assertions, Incognito / password / `EXTRA_IS_SENSITIVE` clipboard suppression, `ZipUtilsSecurityTest` (Zip-Slip & streamed Zip-Bombs), and `backup_rules.xml` verification.
5. **Layers 8–11 (Pending Physical Hardware / Capable Dev Devices):** Espresso/UIAutomator instrumentation tests, visual Devanagari matra-clipping screenshot tests, Macrobenchmark (`:benchmark` upgrade to `compileSdk = 36` / AGP `9.0.0`), and the 15-app real-world compatibility matrix.
6. **Layer 12 (Active):** Automated GitHub Actions CI gating every push and pull request across all 4 workflows (`compliance-and-specs`, `android-build-and-test`, `ios-kmp-verify`, `website-and-lab-ci`).

---

## Physical-Device QA Checklist (Community Testers Welcome!)

When testing Android Alpha APKs on physical devices, check:
- **Bakaman & Preeti-Order `ि`:** Conjuncts (`क्ष`, `त्र`, `ज्ञ`, `ष्ट्र`, `द्वन्द्व`), eyelash-ra (`गर्‍यो`), and step-wise Backspace without leaving invisible stray `ZWJ` characters.
- **Romanized & Code-Switching:** Everyday variations (`chha`/`cha`/`xa`, `hunchha`/`hunxa`), mixed English sentences (`aaja office janchhu`), and exact preservation of URLs and emails.
- **Flag Language Switch & Spacebar:** 1-tap Flag switch cycling, long-press Flag picker, and Spacebar long-press Android System Keyboard Picker.
- **Privacy & Sensitive Fields:** Verify clipboard history does not capture items copied during Incognito or password entry, and Voice Typing (`full` flavor) blocks in password fields.
- **Real Target Apps:** Test across WhatsApp, Viber, Messenger, Chrome/WebView text boxes, SMS, Gmail, and banking password fields.

Report findings using our [GitHub Issue Templates](https://github.com/Rajsitaula/akshar/issues/new/choose) (using synthetic/dummy text only - never attach passwords, OTPs, or private messages).

---

## Related Wiki Pages & Source Links

- **Wiki:** [Build From Source](Build-From-Source) · [Akshar Benchmark](Akshar-Benchmark) · [Development Progress](Development-Progress) · [Security](Security)
- **Repository:** [`docs/TESTING.md`](https://github.com/Rajsitaula/akshar/blob/main/docs/TESTING.md) · [`.github/workflows/android.yml`](https://github.com/Rajsitaula/akshar/blob/main/.github/workflows/android.yml)
