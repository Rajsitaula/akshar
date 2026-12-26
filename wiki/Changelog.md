# Changelog

All notable changes to **Akshar (अक्षर)** are tracked canonically in [`CHANGELOG.md`](https://github.com/Rajsitaula/akshar/blob/main/CHANGELOG.md) following [Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

---

## Recent Changes

<!-- AKSHAR:GENERATED:START id="changelog-recent" -->
### [Unreleased]

See [`CHANGELOG.md`](https://github.com/Rajsitaula/akshar/blob/main/CHANGELOG.md) for complete details.

### [0.9.0-alpha.2] - 2026-12-26

- **Automatic engine selection by active keyboard layout**: Offline Complete (`voice`, Google Play & GitHub) now supports both Nepali and English on-device voice typing without adding a fourth edition or any `INTERNET` permission. All Nepali layouts (including Romanized Nepali, Bakaman, Preeti Half-Shift, Unicode Phonetic, and Direct Alphabet) automatically use Akshar's bundled **Shrota ASR** model (`VoiceEngine.ON_DEVICE`), while English layouts automatically use Android's built-in on-device speech recognizer (`SpeechRecognizer.createOnDeviceSpeechRecognizer`, `SystemRecognizerMode.ON_DEVICE`, API 31+).
- **Consistent one-tap UX & strict zero-cloud-fallback guarantee**: Tapping the microphone key starts listening automatically across both engines. If Android's offline English recognition is unavailable or missing its offline speech pack on the phone, Offline Complete displays a clear bilingual guide explaining how to enable or install English (US) (offering Android 13+ `triggerModelDownload` or Android Speech Settings plus a one-tap `"Dictate in Nepali"` fallback) and **never** silently falls back to `DEFAULT_PREFER_OFFLINE` or cloud recognition.
- **Zero `INTERNET` permission preserved**: Added Android 11+ `<queries>` package visibility for `android.speech.RecognitionService` to `app/src/voice/AndroidManifest.xml` (zero new `uses-permission` entries; `INTERNET` stays absent and CI-verified across all three editions). Updated `VoiceEngineSelectorTest` (12,288-case combinatorial proof), `VoicePanelModelTest`, `AksharLicensingComplianceTest`, `tools/sbom/validate_compliance.py`, and CI/release workflows.
- **Play Console checklist**: [`docs/releases/PLAY_CONSOLE_v0.9.0-alpha.2.md`](https://github.com/Rajsitaula/akshar/blob/main/docs/releases/PLAY_CONSOLE_v0.9.0-alpha.2.md).
- **Single-source-of-truth layout spec & generator**: added [`specs/layouts/preeti_half_shift.json`](https://github.com/Rajsitaula/akshar/blob/main/specs/layouts/preeti_half_shift.json), [`scripts/layouts/sync-preeti-layout.mjs`](https://github.com/Rajsitaula/akshar/blob/main/scripts/layouts/sync-preeti-layout.mjs), and [`docs/PREETI_HALF_SHIFT_SPEC.md`](https://github.com/Rajsitaula/akshar/blob/main/docs/PREETI_HALF_SHIFT_SPEC.md) separating `nepali_bakaman_preeti` visually and functionally from Traditional Bakaman (`nepali_bakaman`, preserved 100% unchanged).
- **Direct Shift half-consonants, special half-consonants & authentic Preeti composition**: implemented `PreetiHalfShiftKeyMapper` (all 47×2 keys) and `DevanagariUnicodeComposer(..., preetiFullMode = true)` covering all 19 Shift half-consonants, `0=ण्`/`i=ष्`/`I=क्ष्` with contextual `+f` completion (`0f→ण`, `if→ष`, `If→क्ष`, `lIf→क्षि`), conjuncts (`Q=त्त`, `B=द्य`, `>=श्र`, `2=द्द`, `4=द्ध`), post-base Reph (`{`), Paden (`|`), Halant (`\`), Preeti hook (`m`: `km→फ`, `Km→फ्`, `em→झ`, `Em→झ्`, `pm→ऊ`, `qm→क्र`, `Qm→क्त`), composite vowels (`cf→आ`, `cf]→ओ`, `cf}→औ`, `O{→ई`, `P]→ऐ`), and automatic pre-base `ि` reordering (`l`), always producing canonical NFC Nepali Unicode (never legacy CP1252 bytes, `U+25CC`, or sentinel characters).
- **Dedicated `ne-preeti` popups, physical Caps Lock, TalkBack & Website parity**: added `ne-preeti.json` popups covering all 14 legacy Windows Alt-code conjuncts (`घ्`, `फ्`, `य्`, `द्द`, `द्ध`, `द्व`, `द्र`, `क्र`, `ट्ट`, `ठ्ठ`, `ड्ड`, `ढ्ढ`, `ह्य`, `ह्र`) plus `ङ/ङ्क/ङ्ग`, wired physical `CapsLock` on `A..Z` in Android `AksharHardwareKeyboardMapper` and web `NativeAksharKeyboard.svelte`, added spoken Nepali accessibility labels (`आधा क`, `आधा क्ष`, `रेफ (र्)`, `पदेन र (्र)`), updated `DevanagariHelperStrip.svelte` with live Preeti Half-Shift typing, and rebuilt the Kotlin/JS engine bundle (`akshar-typing.mjs` 16.2 KB brotli; median composition latency `809 ns/keystroke`, P95 `2.98 µs` across 100k keystrokes on ARM64 host).
- **Single-pass neural encoding (`beamAndScore`)**: eliminates duplicate ONNX/Seq2Seq encoder execution per Romanized word (`2.00 -> 1.00` encoder calls/word) across `StepRuntimeNeuralEngine`, `HybridNeuralTransliterator`, `NeuralPrimaryTransliterator`, and Android `NeuralTransliterationController`, paired with a 16-shard lock-free `RowMemory` cache and reusable direct native KV-cache buffers in `OrtSeq2SeqRuntime`.
- **Zero-allocation spelling & edit-distance hot paths**: precomputed O(1) substitution tables (`QWERTY_SUB_TABLE`, 16 KB `DEVA_SUB_TABLE`), bitmask mathematical lower-bound prefilters, and scratch-buffer `WeightedEditDistance` overloads (0.00% accuracy delta across 215 seed and 490 v2 benchmark items; host ARM64 JVM 5,000-key burst throughput `+69.7%`, GC pauses `-79%`, seed spelling correction P50 `4.31 ms -> 0.64 ms`; physical Android device numbers remain `NOT_MEASURED`).
- **Android UI-thread responsiveness**: removed the `Channel(64)` dispatch hop in `TextKeyboardLayout`, replaced `runBlocking` locks with `synchronized` in `InputEventDispatcher` and `ExpectedContentQueue`, skipped `runBlocking` font loads when empty in `SnyggUi`, added printable-ASCII fast-path cursor measurement and 250ms `handleStartInputView` IPC dedup, guarded `getTextBeforeCursor` with O(1) `hasPendingDanda()`, added stale job cancellation + 45ms Stage-2 neural debounce in `NlpManager`, and wired `trimMemory()`.
- *…and 7 additional entries in [`CHANGELOG.md`](https://github.com/Rajsitaula/akshar/blob/main/CHANGELOG.md).*

*Full history: [`CHANGELOG.md`](https://github.com/Rajsitaula/akshar/blob/main/CHANGELOG.md)*
<!-- AKSHAR:GENERATED:END id="changelog-recent" -->

---

## Related Wiki Pages & Source Links

- **Wiki:** [Releases](Releases) · [Development Progress](Development-Progress) · [Roadmap](Roadmap)
- **Repository:** [`CHANGELOG.md`](https://github.com/Rajsitaula/akshar/blob/main/CHANGELOG.md) · [Release Notes (`v0.4.0-alpha.1`)](https://github.com/Rajsitaula/akshar/blob/main/.github/release-notes/v0.4.0-alpha.1.md) · [Release Notes (`v0.3.0-alpha.1`)](https://github.com/Rajsitaula/akshar/blob/main/.github/release-notes/v0.3.0-alpha.1.md) · [Release Notes (`v0.2.0-alpha.1`)](https://github.com/Rajsitaula/akshar/blob/main/.github/release-notes/v0.2.0-alpha.1.md) · [Release Notes (`v0.1.0-alpha.1`)](https://github.com/Rajsitaula/akshar/blob/main/.github/release-notes/v0.1.0-alpha.1.md)
