# Akshar (अक्षर) - Nepali Language & Devanagari Engine Architecture

> **Tagline:** *Your language. Your keyboard. Your privacy.*  
> **Scope:** Pure-offline, zero-telemetry Devanagari Unicode composition, script-aware editing/deletion, hybrid Romanized Nepali transliteration, statistical prediction, conservative autocorrection, and cross-platform Kotlin Multiplatform (`:core:nepali-linguistics`) API specification.

---

## 1. Architectural Principles & Performance Budgets

Akshar's language engine is designed from day one to run **100% on-device** with zero network permissions, zero cloud keystroke upload, and identical linguistic behavior across Android (FlorisBoard `2a44855c` fork) and iOS (`UIInputViewController` Swift host via KMP `XCFramework`).

| Engineering Constraint | Target Budget | Rationale |
| :--- | :--- | :--- |
| **Prediction & Transliteration Latency** | **< 15 ms p50**, **< 30 ms p95** (mid-range ARMv8) | Zero dropped UI frames at 60–120 Hz touch sampling |
| **Resident Memory Footprint (Engine + Lexicon)** | **≤ 14 MB total** (≤ 10 MB lexicon mmap + ≤ 4 MB working heap) | Comfortably respects **iOS Keyboard Extension 30–60 MB Jetsam ceiling** and low-RAM Android Go devices |
| **On-Disk Base Lexicon Footprint** | **≤ 6–8 MB** (Nepali + English combined) | Keeps offline FOSS APK compact without sacrificing vocabulary coverage |
| **Platform Isolation** | **Zero `android.*` / `UIKit` imports** in `:core:nepali-linguistics` | Single verified Kotlin Multiplatform engine compiled to Android JVM + iOS native `XCFramework` |
| **Privacy Invariant** | Strict `IME_FLAG_NO_PERSONALIZED_LEARNING` & password/OTP zero-persistence | No keystrokes or learned tokens ever leave the device or persist from sensitive fields |

---

## 2. Devanagari Unicode Composition & Editing Engine

Devanagari (`U+0900–U+097F`, Devanagari Extended `U+A8E0–U+A8FF`) is an **abugida** where consonants carry an inherent vowel (`अ`), modified by dependent vowel signs (matras), virama/halanta (`्`), nasalization marks, and multi-consonant ligatures (conjuncts / संयुक्ताक्षर). Correct Unicode handling requires strict adherence to **logical code-point ordering**, letting the platform text shaper (HarfBuzz on Android, CoreText on iOS) compute visual glyph reordering.

### 2.1 Canonical Code-Point Sequence Rules

Every Devanagari syllable (**akshara**) emitted or normalized by Akshar conforms to the standard Unicode canonical cluster grammar:

```text
Akshara := [Reph] BaseConsonant (Halanta [ZWJ|ZWNJ] Consonant)* [Nukta] [Matra] [Candrabindu | Anusvara | Visarga]
```

| Category | Characters & Codepoints | Logical Ordering & Shaping Behavior |
| :--- | :--- | :--- |
| **Pre-base Vowel Sign** | `ि` (`U+093F`) | **Stored AFTER the full consonant or conjunct cluster** (`क + ि = कि`, `ष + ् + ट + ् + र + ि = ष्ट्रि`), even though HarfBuzz/CoreText renders the hook visually to the **left** of the cluster. |
| **Post-base & Above/Below Matras** | `ा` (`U+093E`), `ी` (`U+0940`), `ु` (`U+0941`), `ू` (`U+0942`), `ृ` (`U+0943`), `े` (`U+0947`), `ै` (`U+0948`), `ो` (`U+094B`), `ौ` (`U+094C`) | Stored immediately after the final consonant of the cluster. Only one vowel sign may legally attach per base consonant; tapping a second matra either replaces or stays cleanly separated depending on editing context. |
| **Combining Marks** | `ँ` (`U+0901` chandrabindu), `ं` (`U+0902` anusvara), `ः` (`U+0903` visarga), `़` (`U+093C` nukta) | Nukta attaches directly to the base consonant *before* halanta/matra; `ँ`, `ं`, `ः` appear at the *end* of the syllable after any matra (e.g., `तपाईं` = `U+0924 U+092A U+093E U+0908 U+0902`). |
| **Halanta / Virama** | `्` (`U+094D`) | Strips inherent `अ` and joins preceding consonant with following consonant into a conjunct (`क + ् + ष → क्ष`), or displays an explicit halanta at word end (`श्रीमान्`). |
| **Reph (`र्`)** | `र` (`U+0930`) + `्` (`U+094D`) *before* consonant cluster | Stored *before* the consonant it modifies (`क + र + ् + त = कर्त`, `स + ङ + ् + घ + र + ् + ष = सङ्घर्ष`); shaper moves the hook above the right edge of the syllable (including over `ा`/`ी`, as in `विद्यार्थी`). |
| **Rakar (`्र`)** | `्` (`U+094D`) + `र` (`U+0930`) *after* consonant | Stored *after* the base consonant (`प + ् + र = प्र`, `ट + ् + र = ट्र` in `राष्ट्र`); shaper renders subjoined diagonal stroke or inverted-V under rounded consonants (`ट ठ ड ढ`). |
| **Eyelash-Ra (`र्‍` / `ऱ्`)** | **Preferred Nepali ZWJ form:** `U+0930 U+094D U+200D` (`र्‍`, e.g., `गर्‍यो`, `भन्‍या`)<br>**Alternate RRA form:** `U+0931 U+094D` (`ऱ्`, e.g., `गऱ्यो`) | Used in Nepali grammar when `र्` must stay an inline eyelash half-form rather than climbing above the following consonant as a reph. Akshar emits `U+0930 U+094D U+200D` by default (broadest rendering support in Noto Sans Devanagari, Mukta, and system fonts) and treats `U+0931 U+094D` as equivalent during dictionary lookup. |
| **Explicit ZWJ & ZWNJ** | `ZWJ` (`U+200D`), `ZWNJ` (`U+200C`) | `C1 + ् + ZWJ + C2` requests a **half-form** instead of a fused ligature (e.g., `क्‍ष` vs `क्ष`).<br>`C1 + ् + ZWNJ + C2` forces a **visible explicit halanta** preventing conjunct fusion (essential for Nepali morphological writing such as `श्रीमान्‌को`, `कम्प्युटर` educational drills, or `क्‌ष`). |
| **NFC Normalization & Fake-Vowel Hygiene** | Unicode Normalization Form C (`NFC`) | All composed output and dictionary keys are strictly NFC. Akshar's composer also guards against legacy Preeti-habit "fake independent vowels" (`अ + ा` instead of `आ U+0906`, `अ + ो` instead of `ओ U+0913`, `अ + ौ` instead of `औ U+0914`, `इ + र्` instead of `ई U+0908`) by auto-canonicalizing or offering the canonical single-codepoint vowel. |

### 2.2 Pre-Base `ि` (`U+093F`) - Standard Logical Order & Optional Preeti Reorder Helper

In legacy non-Unicode Preeti font typing, `ि` (hraswa-ikar) had to be typed **before** the consonant because Preeti stored visual glyph order rather than logical Unicode order. Many veteran Nepali Bakaman typists still carry this reflex when transitioning to Unicode.

Akshar handles both worlds cleanly:

1. **Default Mode (`preeti_ikar_reorder = false` - Standard Unicode Logical Order):**  
   Typing `क` then `ि` immediately commits `क` (`U+0915`) followed by `ि` (`U+093F`) → `कि`. Typing `ष` + `्` + `ट` + `्` + `र` + `ि` → `ष्ट्रि`.
2. **Optional Configurable Mode (`preeti_ikar_reorder = true` - Preeti Hraswa-Ikar Reorder Helper):**  
   A lightweight finite-state machine inside `DevanagariComposer` detects a leading `ि` tapped when no consonant precedes it (or at a new syllable boundary):
   - **Step 1:** User taps `ि` → composer enters `PENDING_PREBASE_IKAR` state (displaying subtle visual `◌ि` composing preview).
   - **Step 2:** User taps consonant `क` → composer outputs `क + ि` (`कि`), while staying **cluster-extendable** if the immediately next key is `्` (halanta)!
   - **Step 3 (Conjunct Cluster Extension):** If user continues `्` then `त` (having typed Preeti order `ि` → `क` → `्` → `त` for `क्ति`), composer dynamically re-positions `ि` to the end of the extending cluster (`क + ् + त + ि` = `क्ति`)!
   - **Step 4 (Safe Flush & Abort Conditions):** Any non-virama/non-consonant key (Space, punctuation, Enter, another matra), cursor movement, focus loss, or Backspace cleanly commits or cancels the pending `ि` state so text is never corrupted.

### 2.3 CRITICAL UPSTREAM FINDING - FlorisBoard `2a44855c` Grapheme-Cluster Backspace Defect

Direct inspection of the upstream FlorisBoard `2a44855c` editor pipeline reveals a severe Devanagari usability defect:

- In [`AbstractEditorInstance.kt:468`](../app/src/main/kotlin/dev/patrickgold/florisboard/ime/editor/AbstractEditorInstance.kt#L468), backward single-character deletion computes deletion length via:
  ```kotlin
  OperationUnit.CHARACTERS -> breakIterators.measureLastUChars(scopeText, n, locale)
  ```
- In [`BreakIteratorGroup.kt:34`](../app/src/main/kotlin/dev/patrickgold/florisboard/ime/nlp/BreakIteratorGroup.kt#L34), `measureLastUChars` delegates directly to ICU's extended grapheme cluster iterator:
  ```kotlin
  BreakIterator.getCharacterInstance(locale.base)
  ```
- **Why This Breaks Nepali Typing:** Under UAX #29 (Unicode Extended Grapheme Clusters, including `Indic_Conjunct_Break` in modern ICU / Android 14–16), an entire Devanagari akshara - such as `ष्ट्रि` (`ष + ् + ट + ् + र + ि`, 6 codepoints) or `द्ध्या` (`द + ् + ध + ् + य + ा`, 6 codepoints) - is treated as a **single grapheme cluster**. Pressing Backspace once to fix a mistyped matra (`ि` → `ी`) **wipes out the entire 6-codepoint conjunct syllable!**

#### Akshar's Script-Aware Deletion, Cursor & Composing Architecture

Akshar replaces monolithic grapheme deletion with a dedicated **`DevanagariDeletionEngine`** in `:core:nepali-linguistics`, cleanly separating **backward deletion** from **cursor navigation**:

| Editor Operation | Trailing Text Class | Akshar Behavior | Example |
| :--- | :--- | :--- | :--- |
| **Single-Tap Backspace** (`BEFORE_CURSOR`, `n = 1`) | **Devanagari** (`U+0900–U+097F`, `U+A8E0–U+A8FF`) | **Code-point-step deletion:** Removes **1 codepoint** (trailing combining mark, matra, consonant, or virama). | `राष्ट्रियता` → tap ⌫ → `राष्ट्रियत` (`ा` removed)<br>`ष्ट्रि` → tap ⌫ → `ष्ट्र` (`ि` removed) → tap ⌫ → `ष्ट्` (`र` removed) → tap ⌫ → `ष्ट` (`्` removed) |
| **Single-Tap Backspace** | **Devanagari + Trailing ZWJ / ZWNJ** (`C + ् + ZWJ/ZWNJ`) | **Joiner-paired deletion:** Deletes trailing `ZWJ`/`ZWNJ` together with its immediately preceding `्` (2 codepoints) if the joiner is trailing at cursor, or deletes `ZWJ`/`ZWNJ` cleanly so invisible zero-width orphans never remain in the editor buffer. | `र्‍` (`U+0930 U+094D U+200D`) → tap ⌫ → `र` (or `र्` if user explicitly typed standalone ZWJ) - zero ghost `U+200D` left behind! |
| **Single-Tap Backspace** | **Emoji, ZWJ Emoji Sequences, Flags (`🇳🇵`), Skin Tones, Keycaps** | **Atomic grapheme-cluster deletion** via ICU `BreakIterator.getCharacterInstance()` (or KMP UAX #29 emoji matcher). | `👨‍👩‍👧‍👦` → tap ⌫ → `""` (1 tap, never decomposes into `👨‍👩‍👧`)<br>`🇳🇵` → tap ⌫ → `""` (1 tap) |
| **Word Delete / Swipe-Backspace** (`OperationUnit.WORDS`) | Devanagari or Latin | Deletes entire space/punctuation-delimited word cleanly (preserving 1-tap Undo). | `राष्ट्रियता` → word-delete → `""` |
| **Cursor Movement & Selection** (`EditorInstance.kt:392, 405`) | Devanagari | **Akshara-aware (grapheme-cluster) stepping** using ICU `BreakIterator` so the caret never lands mid-matra or splits a visual conjunct awkwardly during spacebar-cursor scrubbing. | Caret jumps cleanly across `द`, `ृ` (`दृ`), `ष्टि`, `को`, `ण` |
| **Composing Text Boundaries** | Active Nepali word | Keeps the entire contiguous Devanagari word (consonants + `्` + matras + `ं/ँ/ः` + internal `ZWJ/ZWNJ`) inside a single `InputConnection.setComposingRegion`; breaks composing cleanly on Space, `।`, `॥`, ASCII punctuation, or cursor jump. | Editing `संस्कृति` keeps the full word underlined until committed |
| **Undo Stack** | Autocorrect / Suggestion commit / Word-delete | Immediate Backspace after an autocorrect or suggestion replacement reverts to the exact pre-replacement text in 1 tap. | `namste` auto-commits `नमस्ते` → immediate ⌫ reverts to `namste` |

#### Step-by-Step Backspace Verification Trace (`राष्ट्रियता`)

Starting from `राष्ट्रियता` (`र ा ष ् ट ् र ि य त ा`, 11 codepoints):
1. Tap ⌫ #1 → `राष्ट्रियत` (removes `ा U+093E`)
2. Tap ⌫ #2 → `राष्ट्रिय` (removes `त U+0924`)
3. Tap ⌫ #3 → `राष्ट्रि` (removes `य U+092F`)
4. Tap ⌫ #4 → `राष्ट्र` (removes `ि U+093F` - **critical test: preserves `ष्ट्र`!**)
5. Tap ⌫ #5 → `राष्ट्` (removes `र U+0930`)
6. Tap ⌫ #6 → `राष्ट` (removes `् U+094D`)
7. Tap ⌫ #7 → `राष्` (removes `ट U+091F`)

### 2.4 Complex Nepali Validation Suite (19 Required Test Words)

All 19 words below are verified **Unicode NFC**, cross-checked in [`specs/layouts/bakaman_mpp_traditional.json`](../specs/layouts/bakaman_mpp_traditional.json), and MUST pass automated composition, HarfBuzz/CoreText shaping snapshot, code-point-step backspace, and dictionary lookup tests in CI:

| # | Word | CPs | Exact Unicode Codepoint Sequence (NFC) | Akshara Breakdown | Key Linguistic / Rendering Features |
| :-: | :--- | :-: | :--- | :--- | :--- |
| 1 | **संस्कृति** | 8 | `U+0938 U+0902 U+0938 U+094D U+0915 U+0943 U+0924 U+093F` | `सं` · `स्कृ` · `ति` | Anusvara `ं`, conjunct `स्क` + vocalic-r `ृ`, pre-base `ि` |
| 2 | **दृष्टिकोण** | 9 | `U+0926 U+0943 U+0937 U+094D U+091F U+093F U+0915 U+094B U+0923` | `दृ` · `ष्टि` · `को` · `ण` | `ृ` under `द`, `ि` spanning conjunct `ष्ट`, `ो`, retroflex `ण` |
| 3 | **श्रद्धाञ्जली** | 12 | `U+0936 U+094D U+0930 U+0926 U+094D U+0927 U+093E U+091E U+094D U+091C U+0932 U+0940` | `श्र` · `द्धा` · `ञ्ज` · `ली` | `श्र` ligature, `द्ध` stacked conjunct, palatal nasal `ञ्` + `ज`, `ी` |
| 4 | **राष्ट्र** | 7 | `U+0930 U+093E U+0937 U+094D U+091F U+094D U+0930` | `रा` · `ष्ट्र` | 3-consonant cluster `ष+्+ट+्+र` with inverted-V rakar under `ट` |
| 5 | **राष्ट्रियता** | 11 | `U+0930 U+093E U+0937 U+094D U+091F U+094D U+0930 U+093F U+092F U+0924 U+093E` | `रा` · `ष्ट्रि` · `य` · `ता` | Pre-base `ि` spanning full 3-consonant cluster `ष्ट्र` (6-CP akshara!) |
| 6 | **प्रज्ञा** | 7 | `U+092A U+094D U+0930 U+091C U+094D U+091E U+093E` | `प्र` · `ज्ञा` | Diagonal rakar `प्र`, opaque classical conjunct `ज्ञ` (`ज+्+ञ`) |
| 7 | **स्वतन्त्रता** | 11 | `U+0938 U+094D U+0935 U+0924 U+0928 U+094D U+0924 U+094D U+0930 U+0924 U+093E` | `स्व` · `त` · `न्त्र` · `ता` | Half `स्` + `व`, 3-consonant cluster `न+्+त+्+र` (`न्त्र`) |
| 8 | **कर्तव्य** | 7 | `U+0915 U+0930 U+094D U+0924 U+0935 U+094D U+092F` | `क` · `र्त` · `व्य` | Reph `र्` before `त`, half `व्` + `य` |
| 9 | **साहित्य** | 7 | `U+0938 U+093E U+0939 U+093F U+0924 U+094D U+092F` | `सा` · `हि` · `त्य` | Pre-base `ि`, `त्य` conjunct |
| 10 | **विद्यार्थी** | 10 | `U+0935 U+093F U+0926 U+094D U+092F U+093E U+0930 U+094D U+0925 U+0940` | `वि` · `द्या` · `र्थी` | `द्य` ligature, reph `र्` climbing over `थी` (`थ + ी`) |
| 11 | **स्वास्थ्य** | 9 | `U+0938 U+094D U+0935 U+093E U+0938 U+094D U+0925 U+094D U+092F` | `स्वा` · `स्थ्य` | 3-consonant cluster `स+्+थ+्+य` (`स्थ्य`) |
| 12 | **उत्कृष्ट** | 8 | `U+0909 U+0924 U+094D U+0915 U+0943 U+0937 U+094D U+091F` | `उ` · `त्कृ` · `ष्ट` | Independent `उ`, `त्क` + `ृ`, `ष्ट` |
| 13 | **शृङ्खला** | 7 | `U+0936 U+0943 U+0919 U+094D U+0916 U+0932 U+093E` | `शृ` · `ङ्ख` · `ला` | Special `श + ृ` (`शृ`) ligature, velar nasal `ङ` + `्` + `ख` |
| 14 | **सङ्ग्रह** | 7 | `U+0938 U+0919 U+094D U+0917 U+094D U+0930 U+0939` | `स` · `ङ्ग्र` · `ह` | 3-consonant cluster `ङ + ् + ग + ् + र` (`ङ्ग्र`) |
| 15 | **सङ्घर्ष** | 7 | `U+0938 U+0919 U+094D U+0918 U+0930 U+094D U+0937` | `स` · `ङ्घ` · `र्ष` | Velar nasal `ङ्घ`, reph over `ष` (`र्ष`) |
| 16 | **अन्तर्राष्ट्रिय** | 15 | `U+0905 U+0928 U+094D U+0924 U+0930 U+094D U+0930 U+093E U+0937 U+094D U+091F U+094D U+0930 U+093F U+092F` | `अ` · `न्त` · `र्रा` · `ष्ट्रि` · `य` | `न्त`, geminate reph-over-ra `र+्+र+ा` (`र्रा`), 6-CP `ष्ट्रि` |
| 17 | **प्रतिनिधित्व** | 12 | `U+092A U+094D U+0930 U+0924 U+093F U+0928 U+093F U+0927 U+093F U+0924 U+094D U+0935` | `प्र` · `ति` · `नि` · `धि` · `त्व` | Rakar `प्र`, 3 consecutive pre-base `ि` syllables, `त्व` |
| 18 | **जिम्मेवारी** | 10 | `U+091C U+093F U+092E U+094D U+092E U+0947 U+0935 U+093E U+0930 U+0940` | `जि` · `म्मे` · `वा` · `री` | Pre-base `ि`, geminate `म्म` + `े` (`म्मे`), `ी` |
| 19 | **तपाईं** | 5 | `U+0924 U+092A U+093E U+0908 U+0902` | `त` · `पा` · `ईं` | Independent `ई` + anusvara `ं` (high-frequency Nepali honorific) |

---

## 3. Romanized Nepali Transliteration Architecture

Simplistic 1-to-1 character replacement (e.g. static rule tables like `a→अ, k→क`) fails catastrophically for real-world Nepali because Nepali speakers write Romanized Nepali informally without fixed spelling standards:
- **Inherent Schwa Deletion:** `nepal` is `नेपाल` (final `ल` has no halanta in Nepali spelling, even though spoken without schwa!), `karyakram` is `कार्यक्रम`, `janchhu` is `जान्छु` (medial schwa deleted between `न` and `छ` → `न्छु`).
- **Multiple Romanization Conventions:** `छ` is typed as `chh` or `ch`; `च` as `ch` or `c`; `श/ष/स` all frequently typed as `s` or `sh`; `ट/त` as `t` or `T`; `ड/द` as `d` or `D`; `व/ब` as `w`, `v`, or `b`; `ऋ/ृ` as `ri` or `rri`; `ज्ञ` as `gya` or `jna`; `क्ष` as `ksha`, `ksh`, `chha`, or `x`.
- **Nasalization Ambiguity:** `n`/`m` before stops may map to `ँ`, `ं`, or homorganic half-nasals (`ङ्`, `ञ्`, `ण्`, `न्`, `म्`) - e.g., `kathmandu` → `काठमाडौं`, `tapai` → `तपाईं`, `sangraha` → `सङ्ग्रह`/`संग्रह`.
- **Pervasive Nepali-English Code-Switching:** Everyday Nepali messaging mixes English words directly into Nepali grammar (`"ma office jadai chhu"`, `"meeting 3 baje chha"`, `"download garera pathau"`).

### 3.1 Five-Stage Hybrid Transliteration Pipeline

```mermaid
flowchart LR
    A["Raw Latin Input + Left Context"] --> B["Stage 1: Input Guard & Classifier"]
    B -->|"URL / Email / @handle / #tag / Code / Number"| Z["Verbatim Latin Bypass"]
    B -->|"Transliterable Token"| C["Stage 2: Phonetic FST & Syllable Lattice"]
    C -->|"Top-K Devanagari Hypotheses"| D["Stage 3: Lexicon & Nepali Morphology Lookup"]
    D -->|"Scored Word & Stem+Suffix Candidates"| E["Stage 4: N-gram Contextual & User Reranker"]
    E --> F["Stage 5: Candidate Bar (Devanagari + Verbatim Latin)"]
```

#### Stage 1 - Input Guard & Token Classifier (< 0.2 ms)
Before invoking phonetic expansion, Akshar inspects the active composing token and `EditorInfo` context:
- **Hard Bypass (No Auto-Transliteration):** URLs (`http://`, `www.`, `.com`, `.np`), email addresses (`user@domain`), social handles (`@username`), hashtags (`#hashtag`), file paths, mixed alphanumeric codes/OTPs (`NTC400`, `BA12PA`), and `TYPE_TEXT_VARIATION_URI / EMAIL_ADDRESS / PASSWORD`.
- **English Loanword Detection:** Cross-checks the token against Akshar's compact English lexicon + recent sentence language bias so common English words (`office`, `meeting`, `phone`, `report`, `download`) surface cleanly alongside phonetic Devanagari options (`अफिस`, `मिटिङ`) instead of forcing garbled transliteration.

#### Stage 2 - Deterministic Phonetic FST & Syllable Lattice Generator (< 4 ms)
A compiled, weighted Finite-State Transducer (FST) expands the Latin input into a bounded lattice (beam width = 24) of valid Devanagari syllables:
- **Multi-Convention Consonant Rules:**
  - Aspirates & digraphs: `kh→ख`, `gh→घ`, `ch/c→च`, `chh/ch→छ`, `jh→झ`, `th→थ/ठ`, `dh→ध/ढ`, `ph/f→फ`, `bh→भ`, `sh→श/ष`, `ksh/x→क्ष`, `tr→त्र`, `gy/gya/jn→ज्ञ`, `shr→श्र`.
  - Letter case carries no meaning: `Hamro`, `HAMRO` and `haMro` are read as `hamro` (`RomanWordCase`). An early design gave Shift a meaning (`T→ट`, `N→ण`); the engine never implemented it. The only capitals that matter are those that join English words (`getText`), which mark an identifier.
  - Lowercase ambiguity expansion: `t→{त, ट}`, `d→{द, ड}`, `n→{न, ण, ं, ँ, ङ, ञ}`, `s→{स, श, ष}`, `w/v→{व, ब}`, `ri/rri→{रि, री, ऋ, ृ}`.
- **Contextual Schwa Deletion & Vowel Rules:**
  - Word-initial vowels produce independent vowels (`a→अ/आ`, `aa→आ`, `i→इ/ई`, `u→उ/ऊ`, `e→ए`, `ai→ऐ`, `o→ओ`, `au→औ`, `ri→ऋ`).
  - Post-consonant vowels produce matras; consonant clusters (`st`, `pr`, `kr`, `nt`, `nchh`) emit `्` between consonants, while word-final consonants default to inherent-schwa-less full consonant (`nepal→नेपाल`, NOT `नेपाल्`) unless dictionary/morphology explicitly demands final halanta (`श्रीमान्`, `अर्थात्`, `तत्काल्` vs `तत्काल`).
- **Nasal Assimilation Rules:** `n`/`m` before velars (`क ख ग घ`) expands to `{ं, ङ्}`; before palatals (`च छ ज झ`) to `{ं, ञ्}`; before retroflexes (`ट ठ ड ढ`) to `{ं, ण्}`; before dentals (`त थ द ध`) to `{ं, न्}`; before labials (`प फ ब भ`) to `{ं, म्}`; word-final/vowel-nasalization expands to `{ँ, ं}` (recovering `तपाईं`, `काठमाडौं`, `गर्छौं`).

#### Stage 3 - Lexicon & Nepali Morphological Analyzer (< 5 ms)
Rather than storing every inflected surface form statically (which explodes RAM in an agglutinative/inflected language like Nepali), Stage 3 scores lattice paths against:
1. **Core Nepali Word Trie** (80,000–120,000 NFC Nepali stems, common words, proper nouns, Nepal districts/places/institutions, and high-frequency inflected forms).
2. **Productive Nepali Suffix & Postposition FST:** Dynamically composes valid stems with attached Nepali case markers (**विभक्ति**), pluralizers, and emphatic particles (`-को, -का, -की, -ले, -लाई, -मा, -बाट, -देखि, -सँग, -द्वारा, -हरू, -हरूमा, -हरूको, -पनि, -नै, -चाहिँ`) and verb auxiliaries (`-छु, -छौ, -छ, -छन्, -थिएँ, -थियो, -यो, -ए, -ने, -दै, -नुहोस्, -नुभयो`).
3. **OOV Fallback Path:** Even for unseen names or rare regional words not in the dictionary, the best-scoring phonotactically valid Devanagari path from Stage 2 is always returned cleanly.

#### Stage 4 - Statistical Contextual Reranker & Local Personalization (< 4 ms)
Combines four quantized log-probability features:

$$\text{Score}(w_i \mid x_i, w_{i-2}, w_{i-1}) = \lambda_1 \log P_{\text{FST}}(x_i \mid w_i) + \lambda_2 \log P_{\text{uni}}(w_i) + \lambda_3 \log P_{\text{ngram}}(w_i \mid w_{i-2}, w_{i-1}) + \lambda_4 \log P_{\text{user}}(w_i)$$

- Bigram/trigram context disambiguates homophones and inflections (`मेरो` strongly boosts `नाम`, `घर`, `देश`; `म घर` strongly boosts `जान्छु` over `जानु`).
- Local user frequency adaptation boosts words the user repeatedly selects (gated strictly off in sensitive/incognito fields).

#### Stage 5 - Candidate Bar & Bilingual Code-Switching UX
- **Candidate Slot 1 (Center/Primary):** Highest-ranked Devanagari transliteration (committed on Space unless overridden).
- **Candidate Slots 2–4:** Alternate Devanagari orthographies/disambiguations (e.g., `सङ्ग्रह` vs `संग्रह`, `तपाईं` vs `तपाई`, `छ` vs `च`).
- **Guaranteed Verbatim Latin Slot:** The exact typed Latin/English token (e.g., `office`, `meeting`, `PDF`) is **ALWAYS preserved** in the candidate bar so the user can commit an English word in a single tap without switching layouts! If the token matches a high-confidence English word that has no strong Nepali dictionary match (e.g., `download`, `WhatsApp`, `spreadsheet`), Akshar elevates the verbatim English candidate or offers a 1-tap toggle.

### 3.2 Romanized Transliteration Evaluation Benchmarks

All 10 core Nepali benchmarks and code-switching test cases below form Akshar's automated CI regression suite (`:core:nepali-linguistics:test`):

| Category | Romanized Input | Expected Top-1 Output | Key Phenomena Tested |
| :--- | :--- | :--- | :--- |
| Single word | `namaste` | `नमस्ते` | Medial conjunct `स्त`, final `े` |
| Proper noun | `nepal` | `नेपाल` | Implicit long `आ`, word-final schwa deletion |
| Phrase | `mero naam` | `मेरो नाम` | Bigram context (`मेरो` + `नाम`) |
| Honorific | `tapai` | `तपाईं` | Nasalized final `ईं` without explicit `n` |
| Literary | `sahitya` | `साहित्य` | Pre-base `ि`, `त्य` conjunct |
| Tatsama | `shiksha` | `शिक्षा` | `sh→श`, `ksh→क्ष`, final `आ` |
| Complex ra | `karyakram` | `कार्यक्रम` | Reph `र्य` + rakar `क्र` in one word |
| Cluster | `swatantrata` | `स्वतन्त्रता` | `स्व` + triconsonantal `न्त्र` |
| Place name | `kathmandu` | `काठमाडौं` | Non-literal conventional Nepali spelling (`काठमाडौं`, not `काठमान्डु` only) |
| Full sentence | `ma ghar janchhu` | `म घर जान्छु` | Verb inflection `जान्छु` (`च्ह/छ` + medial schwa deletion `न्+छ`) |
| Code-switching | `ma office jadai chhu` | `म office जाँदै छु` *(or `म अफिस जाँदै छु`)* | Preserves verbatim English `office` in candidate bar alongside Devanagari `अफिस` |
| Code-switching | `meeting 3 baje chha` | `meeting 3 बजे छ` *(or `मिटिङ ३ बजे छ`)* | Digit preservation + English/Nepali mixed phrase |

**Quantitative Release Gates (Held-Out Test Set):**
- Single-word Top-1 accuracy **≥ 88%**, Top-3 accuracy **≥ 97%** on held-out Nepali Romanized benchmark.
- Transliteration p95 latency **< 25 ms** on mid-range Snapdragon 6-series / Dimensity 6000-series device.

---

## 4. Nepali Prediction, Ranking & Conservative Autocorrection

### 4.1 Compact Platform-Independent Data Structures (`AKD1` v1 Implemented)

To respect both Android APK budgets and **iOS's strict 30-60 MB Keyboard Extension Jetsam memory limit**, Akshar compiles dictionaries at build time into immutable, deterministic binary files (`*.akd`, magic `AKD1` v1) built by [`tools/dict-pipeline/akd_compiler.py`](../tools/dict-pipeline/akd_compiler.py) and decoded natively in pure Kotlin Multiplatform by [`AksharBinaryLexicon.kt`](../core/nepali-linguistics/src/commonMain/kotlin/org/akshar/linguistics/AksharBinaryLexicon.kt) (zero `java.*` imports, zero per-word `String`/`Entry` allocations on load):

1. **48-Byte Big-Endian Header + IEEE 802.3 CRC-32:**
   - Validates magic `AKD1`, format version `1`, block size `16`, feature bitflags, word count, section byte offsets, embedded provenance JSON string, and full payload CRC-32 checksum on open.
2. **Section 1 - Front-Coded Word Table (`16`-entry UTF-8 blocks):**
   - Words sorted strictly in unsigned UTF-8 byte order (matching UTF-16 code-unit order across BMP Devanagari), with `uint32` block anchor offsets for zero-allocation binary search and `O(log B)` prefix scans.
   - Each entry stores `uint16` frequency (`1..1000`) and `uint8` bitflags: `bit 0 = offensive`, `bit 1 = secondaryVariant`, `bit 2 = extendedVocabulary` (unranked headword without invented frequencies), `bit 3 = compound`.
3. **Sections 2, 3 & 5 - Pre-Sorted Delta-Varint Posting Indexes:**
   - **Section 2 (Romanized Loose-Key Index):** Precomputed phonetic keys (including dual `क्ष` keys) with delta-encoded `wordId` posting lists (capped at 128 postings/key) for sub-millisecond transliteration validation and single-edit typo recovery.
   - **Section 3 (Consonant Skeleton Index):** Vowel-stripped phonetic skeletons (capped at top 96 words/bucket) enabling tolerant Romanized spelling matches.
   - **Section 5 (Devanagari Phonetic Skeleton Index):** Canonicalized Devanagari confusable skeletons (`श/ष->स`, `व->ब`, `ण/ञ/ङ->न`, `ट/त`, `ड/द`, vowel-length folding, matra/virama stripping; capped at top 96 words/bucket) powering O(1) candidate lookup for `NepaliAutocorrectEngine` instead of scanning the entire lexicon.
4. **Section 4 - Multi-Word Expression (MWE) Continuation Table:**
   - Front-coded `first_word -> (next_word, weight)` transitions that boost multi-word Nepali expressions in contextual prediction and transliteration without polluting single-word dictionary validity checks.
5. **Section 6 - Recognition Tail (optional, header flag bit 4, offset at header byte 44):**
   - Words that are known and nothing more: no weight, no flags byte, no place in any index. The section is a minimal acyclic automaton over a one-byte character code (`U+0900..U+097F` as the low byte, `U+200C` as `0x80`, `U+200D` as `0x81`): 12 bytes (`tailWordCount`, `transitionCount`, `rootIndex`), then four bytes a transition (label in the high byte, bit 23 a word ends here, bit 22 last transition of the state, low 22 bits the first transition of the target state).
   - Membership is exact: a lookup walks the automaton character by character and answers yes only for a stored word. It is not a probabilistic filter; the build reads the section back and compares it with the list word for word, and `MorphologyStorageCli tail` probes it with one-edit neighbours of every word.
   - A tail word answers `entry(word)` with weight 1 and the fixed flags of tier UNVERIFIED (`RECOGNITION_TAIL_FLAGS`): it is recognized when typed, is found by an exact Romanization only through the engine's own analysis, and is never a prediction, completion, correction target or glide word. `wordCount` and every index stay those of the word table. The same file serves both views, so there is no second dictionary in memory.
   - A file without the section is read as before, and the flag and the offset must agree or the file is refused. The section lies inside the checksummed payload. Reading a file with a tail by a reader from before the section existed was not tested.
6. **Measured `AKD1` v1 Footprint & Latency (ARM64 Linux JVM Eval, 215-item `0.1.0-seed` + 490-item `0.2.0-expanded` Benchmark Suites):**

| Configuration | Words | Raw `.akd` / Gzip-9 | Cold-Start p50 | Heap RSS | Romanized Word p50 / p95 | Autocorrect p50 / p95 | Romanized Sent. Top-1 / WER |
| :--- | ---: | :---: | :---: | :---: | :---: | :---: | :---: |
| **Legacy TSV (`akshar_ne_v1.tsv`, LGPL-2.1)** | 50,239 | 1,300.4 KB / 193.0 KB | 2,640.3 ms | 33.45 MB | - | 31.84 / 84.15 ms | 86.67% / 3.47% |
| **Baseline `AKD1` (50k MPP, LGPL-2.1)** | 50,000 | 1,327.2 KB / 626.7 KB | 956.3 ms | 9.17 MB | 1.14 / 2.99 ms | 2.08 / 5.98 ms | 100.00% / 0.00% |
| **Benchmarked `AKD1` (`v0.5.0-alpha.1`: 136k Headwords + Leipzig `CC-BY-4.0` + O(1) `wordMetaTable`)** | 136,940 (+8,324 MWE/bigram heads) | 4,255.1 KB / 1,995.3 KB | 1,055.1 ms | 13.67 MB | 1.65 / 3.26 ms | 1.74 / 7.11 ms | 100.00% / 0.00% |
| **`v0.8.0-alpha.1` `AKD1` (`193,423` words: +61,010 definition-derived word forms, Leipzig `CC-BY-4.0`; these word lists were quarantined on `2026-12-24`)** | **193,423 (+8,324 MWE/bigram heads)** | **6,067.2 KB / 2,830.1 KB** | `NOT_MEASURED` | `NOT_MEASURED` | `NOT_MEASURED` | `NOT_MEASURED` | `NOT_MEASURED` |
| **Source tree `AKD1` (rebuilt from open sources only, see [`LEXICON_PROVENANCE.md`](LEXICON_PROVENANCE.md))** | **<!--lex:entries-->196,585<!--/lex--> (+<!--lex:pair-heads-->257<!--/lex--> pair heads)** | **<!--lex:akd-size-->5.42 MiB<!--/lex--> / <!--lex:akd-gzip-size-->2.47 MiB<!--/lex-->** | not measured for this table | - | - | - | - |

*(On the 490-item disjoint `0.2.0-expanded` suite, the benchmarked `136k + Leipzig` snapshot achieved `98.52%` Romanized word Top-1 / `100.0%` English preservation, `98.46%` sentence Top-1 / `0.34%` WER, `100.0%` spelling correction Top-1 / `0.00%` FAR across 50 protected words, `93.33%` contextual Top-1, and `+42.8%` / `+22.7%` relative gains in open-domain sentence next-word prediction Top-1/Top-3. Full report: [`benchmarks/reports/headword-136k-leipzig-evaluation.md`](../benchmarks/reports/headword-136k-leipzig-evaluation.md). On `2026-12-22`, `61,010` normalized single word forms from definition text (`56,483` new to AKD) were appended to grow `akshar_ne_v1.akd` to `193,423` words; JVM benchmark rerun is pending CI.)*

### 4.2 Typo Tolerance - Phonetic Confusions & Layout-Aware Proximity

Akshar scores fuzzy edits using a weighted Levenshtein / Damerau-Levenshtein automaton over two combined cost tables:

1. **Devanagari Phonetic & Orthographic Confusion Table (Low Edit Cost `0.25–0.45`):**
   - `ब ↔ व` (extremely common in Nepali pronunciation/spelling: `बिचार/विचार`, `बिकास/विकास`)
   - `स ↔ श ↔ ष` (`शहर/सहर`, `बिषय/विषय`)
   - `ि ↔ ी` and `ु ↔ ू` (hraswa/dirgha vowel-length confusions: `नेपालि→नेपाली`, `सुरु/शुरू`, `फुल/फूल`)
   - `ण ↔ न`, `त ↔ ट`, `द ↔ ड`, `थ ↔ ठ`, `ध ↔ ढ`
   - `ं ↔ ँ ↔ ङ्/ञ्/ण्/न्/म्` (`संग्रह↔सङ्ग्रह`, `तपाई↔तपाईं`, `संविधान↔सम्बिधान`)
   - `ऋ/ृ ↔ रि` (`शृङ्खला↔श्रृङ्खला`, `कृषि↔क्रिषि`) and `क्ष ↔ छ्य`
2. **Layout-Specific Key Proximity Graphs (Low Edit Cost `0.35–0.50`):**
   - Distinct 2D key-neighbor distance matrices compiled for **Mobile Bakaman**, **Physical Bakaman**, **Romanized QWERTY**, **Direct Nepali Alphabet**, and **English QWERTY** so adjacent-key fat-finger taps (e.g., `क`/`म` or `ा`/`न` on Bakaman home row) rank accurately without cross-layout pollution.

3. **One Character Left Out (exact lookup, `NepaliAutocorrectEngine.corrections`):**
   - The weighted distance only scores words that some lookup has found, and the skeleton lookup never adds a letter, so a word typed with one letter missing was mostly not found at all. For an unrecognised typed word the corrector therefore asks the lexicon, by exact spelling, for the typed word with one character put back: a consonant anywhere, a vowel letter where no sign follows, a vowel sign, the halant or the nukta after a consonant, a nasal sign or the visarga after a syllable, and a member of a conjunct with its halant before or after a consonant. Only well-formed sequences are asked for; the one lexicon object answers, there is no second index.
   - **What it costs depends on what is missing,** not on the keys around the place (a neighbouring key is evidence for a wrong character, not for a missing one): halant `0.45`, nasal sign `0.55`, another sign `0.60` (`MISSING_SIGN_COST`), a conjunct member with its halant `0.70` as one slip (`MISSING_CONJUNCT_MEMBER_COST`; two edits, `1.45`, by the plain distance, which is over the limit of a short word), a consonant or a vowel letter `1.0`. The weight of the word orders candidates of equal cost.
   - **Suggestion only.** A word found only this way has a confidence of at most `0.80` (`MISSING_CHARACTER_MAX_CONFIDENCE`), below the threshold of a replacement, and a typed word that is itself recognised gets no such neighbour. The eligibility policy, blocked words and personal words apply as to every other candidate.

### 4.3 Conservative Confidence-Gated Autocorrection Policy

Aggressive autocorrect is the #1 complaint Nepali typists voice about mainstream mobile keyboards, because auto-replacing deliberate conjuncts, village names, or literary words destroys typing trust.

Akshar enforces a **strictly conservative autocorrection policy**:

1. **Bakaman Defaults to Suggestions-Only (`autocorrect = OFF`):**  
   In Traditional Bakaman (touch and hardware), Akshar displays next-word predictions and spelling suggestions in the strip, but **never silently auto-replaces** a typed Devanagari word on Space unless the user explicitly enables opt-in autocorrection.
2. **Confidence-Gated Opt-In Autocorrect (Romanized / English / Opt-In Bakaman):**  
   Auto-replacement triggers ONLY when all four gates pass:
   - Input is NOT in the core dictionary or personal dictionary;
   - Best candidate exceeds input score by a strict log-odds confidence margin $\Delta \ge \tau$;
   - Candidate is NOT flagged as profanity/offensive;
   - The word does not match a previously rejected correction pair.
3. **1-Tap Backspace Undo:** Pressing Backspace immediately after any auto-commit or suggestion insertion restores the exact original pre-corrected characters in one tap.
4. **Proper Noun & Literary Preservation:** Words matching Nepali surname/district/honorific patterns or repeated twice in the same document are automatically shielded from replacement.
5. **Rejection Learning:** Undoing a correction increments a local negative-feedback counter for `(input → rejectedCandidate)` so Akshar immediately stops nagging the user with that replacement.
6. **Sensitive-Field Zero-Learning Enforcement:**  
   Whenever `EditorInfo.imeOptions` contains `IME_FLAG_NO_PERSONALIZED_LEARNING` (incognito browser tabs, private chats), or `inputType` indicates password, visible password, web password, PIN, or OTP, Akshar sets `LearningMode.DISABLED`:
   - Zero writes to the personal dictionary or user n-gram tables;
   - Zero in-memory session frequency updates;
   - Suggestions sourced strictly from static read-only system dictionaries (or disabled completely for password fields).

### 4.4 Personal Dictionary & Text Expansion

Stored strictly in local app-private storage (Android **Room DB** / iOS **SQLite** sharing identical KMP schema):

- **User Vocabulary:** Custom Nepali/English words, local place names, family names, and learned bigram frequencies.
- **Text Expansion Shortcuts:** User-defined triggers (e.g., `nm` → `नमस्कार`, `dhn` → `धन्यवाद`, `addr` → custom address, plus built-in dynamic date triggers like today's Bikram Sambat date).
- **Suggestion Blocklist:** Long-press any suggestion in the candidate bar to hide/block it permanently from future predictions.
- **User Control & Portability:** Offline JSON/CSV export & import (user-chosen file via Android Storage Access Framework / iOS Files), one-tap **"Reset Learned Data"**, and a master **"Disable Personalized Learning"** toggle in Settings.

### 4.5 Written-Nepali Rules Shared by Voice Typing, Transliteration and Autocorrect

The rules that turn "nearly right" Devanagari into written Nepali live in `:core:nepali-linguistics` as small, pure Kotlin objects. They were added for the voice text stage (`docs/architecture/VOICE_TEXT_PROCESSING.md`) and are deliberately not speech-specific, so every producer of Devanagari words can use the same engine. None of them contains a table of word pairs: each decision is a rule plus a lexicon lookup, and each of them leaves a word alone when the lexicon gives no single answer.

| Object | What it answers | Who uses it |
| --- | --- | --- |
| `DevanagariTextNormalizer` | Is this code-point sequence well formed? Repairs a vowel sign before a virama (`गरि्यौँ`), doubled signs, a sign without a base, stray joiners. No lexicon needed. | Voice text stage; safe for any pasted or generated text. |
| `NepaliVerbForms` | Is this word a form of a lexicon verb, is it finite, which person, negative, imperative? Covers the paradigm of `docs/skills/nepali-byakaran/references/kriya-vakya.md`: present, simple, habitual and unknown past, future, probable, optative, imperative, their negatives, `नु` + `हुनु`/`पर्नु` compounds, passive and compound verbs. | Sentence boundaries, eyelash-ra, joining rules, and `NepaliMorphologyEngine.isValidInflectedDevanagari` (so autocorrect and suggestions accept `जान्नँ`, `गर्थेँ`, `गरौँ`, `आउनुभएन`). |
| `NepaliWordForms` | Is this token a headword, a personal word or a regular inflection (`describe`, `isKnown`, `isCoreWord`)? | The gate of every correction: a known word is never changed. |
| `NepaliOrthography` | Eyelash-ra after a verb stem in `र्` (`गर्यो` to `गर्‍यो`, `गर्नुपर्यो` to `गर्नुपर्‍यो`) and where the lexicon has the eyelash headword (`पुर्‍याउनु`), reph kept in loans (`कार्य`, `सूर्य`, `धैर्य`); plural suffix `हरू`. | Voice text stage, and Romanized candidates through `NikitInspiredEnhancements.canonicalizeOrthography`. |
| `NepaliConservativeCorrector` | For a token that is not a word: is there exactly one lexicon word one recogniser-style edit away? Same-sound edits first, then near-sound edits on long stems, then the lost vowel sign of a case marker; neighbours may confirm a compound. | Voice text stage. Usable as a strict second opinion for autocorrect. |
| `NepaliPadayog` | Which words are written joined and which apart (case markers, plural, `नु` + `पर्छ`, `ने` + `छ`, `दै` and `एको` + auxiliary, glued particles). Shares its guards with `NepaliGrammarPostProcessor`. | Voice text stage. |
| `NepaliGrammarPostProcessor.agreeSpokenClause` | Subject-verb agreement for text that was not typed in Roman letters (`हामी ... जान्छौ` to `जान्छौँ`, `हामी ... जाउँला` to `जाऔँला`). The Roman-keyed disambiguations of `postProcess` stay off. | Voice text stage. |
| `NepaliSentenceBoundary` | Which mark belongs at a pause: `।`, `?`, `!`, `,` or nothing. | `VoiceCommitComposer`. |

Two existing behaviours changed with this work, both additive:

- `NepaliMorphologyEngine.isValidInflectedDevanagari` now also accepts any form `NepaliVerbForms` can derive from a lexicon infinitive. Before, valid forms such as `जान्नँ`, `गइनँ`, `गर्थेँ`, `जाऔँ`, `पुगेछ` and `गर्नेछैनन्` were treated as unknown.
- `NikitInspiredEnhancements.canonicalizeOrthography` offers the eyelash spelling for a Romanized candidate that was generated with a reph on a verb stem (`गर्यो`). The bundled lexicon contains both spellings of 83 such words, so lexicon membership alone cannot decide.

A ranked headword is not re-read as a verb form that only the unranked extended list supports: `माला`, `छाला` and `रेडियो` stay nouns although `मानु`, `छानु` and `रेड्नु` are in the extended list.

---

## 5. Cross-Platform Kotlin Multiplatform API (`:core:nepali-linguistics`)

All linguistic logic lives in a standalone Gradle Kotlin Multiplatform module `:core:nepali-linguistics` with **zero `android.*`, `java.awt.*`, or `UIKit` dependencies**. Android consumes it directly as a JVM/Android library dependency; iOS consumes it as a compiled Swift-friendly `XCFramework`.

### 5.1 Module Architecture

```text
core/nepali-linguistics/
├── src/commonMain/kotlin/org/akshar/linguistics/
│   ├── composition/
│   │   ├── DevanagariComposer.kt          # Logical composition, Preeti ि helper, NFC hygiene
│   │   ├── DevanagariDeletionEngine.kt    # Code-point-step Devanagari vs atomic Emoji delete
│   │   └── AksharaSegmenter.kt            # Akshara boundary detection for cursor/selection
│   ├── transliteration/
│   │   ├── RomanizedTransliterator.kt     # 5-stage hybrid pipeline interface & implementation
│   │   ├── InputGuard.kt                  # URL/email/@handle/#tag/code bypass classifier
│   │   └── PhoneticFst.kt                 # Weighted syllable lattice generator
│   ├── prediction/
│   │   ├── NepaliPredictor.kt             # Next-word, completion, typo-tolerant ranking
│   │   ├── AutocorrectPolicy.kt           # Confidence gates & Bakaman suggestions-only defaults
│   │   └── ConfusionMatrix.kt             # Devanagari phonetic + layout proximity weights
│   ├── lexicon/
│   │   ├── BinaryLexiconStore.kt          # Zero-copy .akd reader (expect/actual mmap)
│   │   ├── NepaliMorphology.kt            # Productive vibhakti / verb suffix analyzer
│   │   └── PersonalDictionaryRepo.kt      # Platform-agnostic interface (Room / SQLite)
│   └── tools/
│       └── PreetiConverter.kt             # Clean-room algorithmic Unicode ↔ Preeti converter
└── src/commonTest/kotlin/                 # 19-word NFC suite, backspace tests, transliteration benchmarks
```

### 5.2 Core Public Kotlin Interfaces

```kotlin
package org.akshar.linguistics

enum class InputLayoutKind {
    BAKAMAN_MOBILE,
    BAKAMAN_HARDWARE,
    ROMANIZED_NEPALI,
    DIRECT_ALPHABET,
    ENGLISH_QWERTY,
}

enum class LearningMode {
    ENABLED,
    DISABLED_SENSITIVE_FIELD, // IME_FLAG_NO_PERSONALIZED_LEARNING, passwords, PINs, OTP
    DISABLED_BY_USER,
}

data class CompositionConfig(
    val preetiIkarReorder: Boolean = false,
    val canonicalizeFakeVowels: Boolean = true,
    val preferredEyelashRa: EyelashRaStyle = EyelashRaStyle.RA_VIRAMA_ZWJ,
)

enum class EyelashRaStyle { RA_VIRAMA_ZWJ, RRA_VIRAMA }

data class CompositionResult(
    val replaceBeforeCursorChars: Int,
    val commitText: String,
    val composingPreview: String? = null,
)

interface DevanagariComposer {
    fun processInput(
        textBeforeCursor: String,
        incomingText: String,
        config: CompositionConfig,
    ): CompositionResult

    fun resetPendingState()
}

data class DeletionPlan(
    val deleteUtf16UnitsBeforeCursor: Int,
    val reason: DeletionUnitKind,
)

enum class DeletionUnitKind {
    DEVANAGARI_CODEPOINT_STEP,
    DEVANAGARI_JOINER_PAIR,
    EMOJI_GRAPHEME_CLUSTER,
    GENERIC_GRAPHEME_CLUSTER,
}

interface DevanagariDeletionEngine {
    /**
     * Computes exact UTF-16 code units to delete on a single Backspace tap.
     * Devanagari trails delete 1 logical code point (stripping matras/virama step-by-step);
     * Emoji ZWJ sequences and flags delete atomically.
     */
    fun planSingleBackspace(textBeforeCursor: String): DeletionPlan
}

data class Candidate(
    val text: String,
    val score: Float,
    val kind: CandidateKind,
    val isVerbatimLatin: Boolean = false,
    val isAutoCommitEligible: Boolean = false,
)

enum class CandidateKind {
    TRANSLITERATION,
    COMPLETION,
    NEXT_WORD,
    CORRECTION,
    TEXT_EXPANSION,
    VERBATIM_PASSTHROUGH,
}

data class PredictionContext(
    val layout: InputLayoutKind,
    val previousWords: List<String>,      // Up to 2 preceding tokens for trigram context
    val activeToken: String,              // Current composing Devanagari or Latin token
    val learningMode: LearningMode,
    val allowAutocorrect: Boolean,        // Defaults to FALSE for BAKAMAN_*
    val filterUnsolicitedOffensive: Boolean = true,
    val maxCandidates: Int = 5,
)

interface RomanizedTransliterator {
    fun transliterate(context: PredictionContext): List<Candidate>
}

interface NepaliPredictor {
    fun suggest(context: PredictionContext): List<Candidate>
    fun recordAcceptedCandidate(context: PredictionContext, accepted: Candidate)
    fun recordRejectedCorrection(typed: String, rejected: String, learningMode: LearningMode)
}
```

### 5.3 Platform Integration Notes

- **Android (`app/`):** `EditorInstance` wires `DevanagariDeletionEngine.planSingleBackspace()` inside `AbstractEditorInstance.deleteAroundCursor(OperationUnit.CHARACTERS, BEFORE_CURSOR, n = 1)` while preserving `BreakIteratorGroup` for `setSelectionSurrounding()` cursor/selection movement and emoji clusters. `NlpManager` delegates `ne-NP` subtypes to `NepaliNlpProvider` wrapping `RomanizedTransliterator` and `NepaliPredictor`.
- **iOS (`ios/AksharKeyboardExtension/`):** Swift `UIInputViewController` links `AksharLinguistics.xcframework`, invoking `planSingleBackspace(textDocumentProxy.documentContextBeforeInput)` before `deleteBackward()`, and reading `.akd` lexicon files via POSIX `mmap(PROT_READ, MAP_PRIVATE)` from the App Group container to stay well within Jetsam RAM limits.
