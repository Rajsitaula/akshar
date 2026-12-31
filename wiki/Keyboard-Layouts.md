🌐 **Language:** **English** | [नेपाली](Keyboard-Layouts-ne)

# Keyboard Layouts

> [!NOTE]
> **All Nepali layouts in Akshar output standard Unicode Devanagari text (NFC).** None of Akshar's layouts emit legacy non-Unicode Preeti ASCII encodings. The layouts differ only in their key arrangement and input method.

Akshar treats Nepali typography as a first-class engineering discipline. Unlike keyboards that confuse Traditional Nepali with Indian InScript or Hindi layouts, Akshar ships dedicated, primary-source-verified Nepali layouts alongside English QWERTY.

<p align="center">
  <img src="https://raw.githubusercontent.com/Rajsitaula/akshar/main/docs/assets/screenshots/akshar-layouts-strip.png" alt="Akshar Nepali Keyboard Layouts on Android: Bakaman, Romanized, and Alphabet" width="100%">
</p>

---

## Layout Overview Matrix

<!-- AKSHAR:GENERATED:START id="layouts-matrix" -->
### Default First-Launch Subtypes

| ID | Subtype | Locale(s) | Character Layout | Numeric Row | Composer | Popup Mapping | NLP Provider |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| `1` | `TRADITIONAL_BAKAMAN` | `ne-NP` | `nepali_bakaman` | `devanagari` | `devanagari-unicode` | `ne-bakaman` | `NepaliDevanagariProvider` |
| `2` | `ROMANIZED_NEPALI` | `ne-NP + en-US` | `nepali_romanized` | `devanagari` | `appender` | `ne-romanized` | `NepaliRomanizedProvider` |
| `3` | `DIRECT_NEPALI_ALPHABET` | `ne-NP` | `nepali_alphabet` | `devanagari` | `devanagari-unicode` | `ne-alphabet` | `NepaliDevanagariProvider` |
| `4` | `ENGLISH_QWERTY` | `en-US` | `qwerty` | `default` | `appender` | `en` | `LatinLanguageProvider` |
| `5` | `UNICODE_PHONETIC` | `ne-NP` | `nepali_unicode_phonetic` | `devanagari` | `devanagari-unicode` | `ne-unicode-phonetic` | `NepaliDevanagariProvider` |
| `6` | `PREETI_HALF_SHIFT` | `ne-NP` | `nepali_bakaman_preeti` | `devanagari` | `devanagari-unicode` | `ne-preeti` | `NepaliDevanagariProvider` |

*Source: [`app/src/main/kotlin/dev/patrickgold/florisboard/ime/core/AksharDefaultSubtypes.kt`](https://github.com/Rajsitaula/akshar/blob/main/app/src/main/kotlin/dev/patrickgold/florisboard/ime/core/AksharDefaultSubtypes.kt)*

### Registered Nepali & QWERTY Layout Files

| Group | Layout ID | Display Label | Direction | File |
| :--- | :--- | :--- | :--- | :--- |
| `characters` | `nepali_bakaman` | Nepali Traditional (बकमान) | `ltr` | [`nepali_bakaman.json`](https://github.com/Rajsitaula/akshar/blob/main/app/src/main/assets/ime/keyboard/org.florisboard.layouts/layouts/characters/nepali_bakaman.json) |
| `characters` | `nepali_bakaman_preeti` | Nepali Preeti (Half-Shift) | `ltr` | [`nepali_bakaman_preeti.json`](https://github.com/Rajsitaula/akshar/blob/main/app/src/main/assets/ime/keyboard/org.florisboard.layouts/layouts/characters/nepali_bakaman_preeti.json) |
| `characters` | `nepali_alphabet` | Nepali Alphabet (सरल वर्णमाला) | `ltr` | [`nepali_alphabet.json`](https://github.com/Rajsitaula/akshar/blob/main/app/src/main/assets/ime/keyboard/org.florisboard.layouts/layouts/characters/nepali_alphabet.json) |
| `characters` | `nepali_romanized` | Nepali Romanized (रोमनाइज्ड) | `ltr` | [`nepali_romanized.json`](https://github.com/Rajsitaula/akshar/blob/main/app/src/main/assets/ime/keyboard/org.florisboard.layouts/layouts/characters/nepali_romanized.json) |
| `characters` | `nepali_unicode_phonetic` | Nepali Unicode Phonetic (ट ौ े र त य) | `ltr` | [`nepali_unicode_phonetic.json`](https://github.com/Rajsitaula/akshar/blob/main/app/src/main/assets/ime/keyboard/org.florisboard.layouts/layouts/characters/nepali_unicode_phonetic.json) |
| `characters` | `qwerty` | QWERTY | `ltr` | [`qwerty.json`](https://github.com/Rajsitaula/akshar/blob/main/app/src/main/assets/ime/keyboard/org.florisboard.layouts/layouts/characters/qwerty.json) |
| `charactersMod` | `nepali_bakaman` | Nepali Bakaman | `ltr` | [`nepali_bakaman.json`](https://github.com/Rajsitaula/akshar/blob/main/app/src/main/assets/ime/keyboard/org.florisboard.layouts/layouts/charactersMod/nepali_bakaman.json) |
| `charactersMod` | `nepali_bakaman_preeti` | Nepali Preeti Half-Shift | `ltr` | [`nepali_bakaman_preeti.json`](https://github.com/Rajsitaula/akshar/blob/main/app/src/main/assets/ime/keyboard/org.florisboard.layouts/layouts/charactersMod/nepali_bakaman_preeti.json) |
| `charactersMod` | `nepali_alphabet` | Nepali Alphabet | `ltr` | [`nepali_alphabet.json`](https://github.com/Rajsitaula/akshar/blob/main/app/src/main/assets/ime/keyboard/org.florisboard.layouts/layouts/charactersMod/nepali_alphabet.json) |
| `charactersMod` | `nepali_romanized` | Nepali Romanized | `ltr` | [`nepali_romanized.json`](https://github.com/Rajsitaula/akshar/blob/main/app/src/main/assets/ime/keyboard/org.florisboard.layouts/layouts/charactersMod/nepali_romanized.json) |
| `numeric` | `nepali` | Nepali (Devanagari) | `ltr` | [`nepali.json`](https://github.com/Rajsitaula/akshar/blob/main/app/src/main/assets/ime/keyboard/org.florisboard.layouts/layouts/numeric/nepali.json) |
| `numericAdvanced` | `nepali` | Nepali (Devanagari) | `ltr` | [`nepali.json`](https://github.com/Rajsitaula/akshar/blob/main/app/src/main/assets/ime/keyboard/org.florisboard.layouts/layouts/numericAdvanced/nepali.json) |
| `numericRow` | `devanagari` | Devanagari | `ltr` | [`devanagari.json`](https://github.com/Rajsitaula/akshar/blob/main/app/src/main/assets/ime/keyboard/org.florisboard.layouts/layouts/numericRow/devanagari.json) |
| `symbols` | `nepali` | Nepali | `ltr` | [`nepali.json`](https://github.com/Rajsitaula/akshar/blob/main/app/src/main/assets/ime/keyboard/org.florisboard.layouts/layouts/symbols/nepali.json) |
| `symbols2` | `nepali` | Nepali | `ltr` | [`nepali.json`](https://github.com/Rajsitaula/akshar/blob/main/app/src/main/assets/ime/keyboard/org.florisboard.layouts/layouts/symbols2/nepali.json) |

*Registry: [`app/src/main/assets/ime/keyboard/org.florisboard.layouts/extension.json`](https://github.com/Rajsitaula/akshar/blob/main/app/src/main/assets/ime/keyboard/org.florisboard.layouts/extension.json)*
<!-- AKSHAR:GENERATED:END id="layouts-matrix" -->

---

## Switching Layouts: Flag Language Switch, Visual Previews & Spacebar UX

- **Smartbar Flag Switch & Subtle Spacebar Watermark:** Tap the Flag button (`🇳🇵`, `🇳🇵प`, `🇺🇸→🇳🇵`, `🇳🇵य`, `🇳🇵अ`, `🇺🇸`) on the right of the Smartbar (next to the Voice Input mic) to cycle layouts, long-press it for the Akshar Subtype Picker (with a direct **Manage / Add layouts** shortcut), or **long-press the wider Spacebar** to open the Android System Keyboard Picker. Because the Flag badge already shows the active layout, the Spacebar stays uncluttered with a whisper-subtle **`अक्षर`** (Nepali) or **`AKSHAR`** (English) brand watermark by default (switchable to `No label`, `Current language`, or `␣` in **Settings -> Keyboard**).
- **Dedicated ZWJ / ZWNJ Button (Direct Devanagari Layouts):** All four direct Devanagari layouts (`nepali_bakaman`, `nepali_bakaman_preeti`, `nepali_unicode_phonetic`, and `nepali_alphabet`) include a dedicated joiner/disjoiner key immediately to the left of Enter: tap `▸|◂` for Zero-Width Joiner (ZWJ `U+200D`, e.g., `गर्‍यो`), and long-press or Shift (`◂|▸`) for Zero-Width Non-Joiner (ZWNJ `U+200C`, e.g., `क्‌ष`). English QWERTY and Nepali - Romanized keep their standard bottom row without this key.
- **Long-Press Enter (`Shift+Enter`):** Across all layouts, normal tap on Enter keeps its standard action (Enter / Send / Search / Done / Next), while **long-pressing Enter** dispatches `Shift+Enter` (`KEYCODE_ENTER` with Shift modifier) for soft line breaks inside paragraphs/lists in word processors (Microsoft Word, Google Docs, web editors) and newline insertion without sending in chat apps.
- To browse visual key previews and toggle layouts on or off (including `Nepali - Unicode Phonetic`), open **Settings → Languages & Layouts**. Switching between any enabled layouts keeps keyboard height completely consistent with zero vertical jump.

---

## 1. Traditional Nepali Bakaman (`🇳🇵`)

Derived from Nepal's mechanical typewriter tradition and verified against **Madan Puraskar Pustakalaya (MPP) / Language Technology Kendra (LTK)** Traditional Unicode (`specs/layouts/bakaman_mpp_traditional.json`).

- **Unshifted Home Row:** `ब क म ा न ज व प ि स ु` (exact 1-to-1 desktop column order).
- **Two Shift Variants:**
  - **MPP Traditional (`nepali_bakaman`):** Shifted keys emit classical Nepali conjuncts (`ङ्क, ङ्ग, द्द, द्य, ट्ठ, द्व, ट्ट, ठ्ठ, ड्ढ, क्क, ह्म`).
  - **Preeti Half-Shift (`nepali_bakaman_preeti`):** Those 11 shifted keys emit Preeti/Hamro-style half-consonants (`क्, म्, न्, ल्, स्, च्, त्, थ्, ध्, श्, ह्`).
- **Not InScript:** Akshar never aliases Indian InScript or Hindi touch layouts as Nepali Traditional.

For the full 4-row mobile grid, 47-key desktop table, popups, and Devanagari typing rules, read **[Bakaman Keyboard](Bakaman-Keyboard)**.

---

## 2. Romanized Nepali (`🇺🇸→🇳🇵`)

Type Nepali words phonetically on a familiar Latin QWERTY surface (`namaste` → `नमस्ते`, `kathmandu` → `काठमाडौं`), powered 100% offline by **Akshar Engine**.

- Handles everyday Nepali spelling variations naturally (`chha`/`cha`/`xa` → `छ`, `hunchha`/`huncha`/`hunxa` → `हुन्छ`, `ramro`/`raamro` → `राम्रो`).
- Preserves English words (`office`, `meeting`, `email`), URLs, `@handles`, `#hashtags`, and code identifiers without toggling layouts.
- Long-press keys include Nepali & ASCII digits (`१–०` / `1–0`) and direct Devanagari helpers (`ा`, `्`, `र्`, `्र`, `र्‍`, `श`, `ष`, `ट`, `ड`, `ः`).

Read the full transliteration guide in **[Romanized Nepali](Romanized-Nepali)**.

---

## 3. Nepali - Unicode Phonetic (`🇳🇵य` - नेपाली - युनिकोड ध्वन्यात्मक)

Added from early-tester community feedback, **`nepali_unicode_phonetic`** provides the familiar 30-key (11-11-8) mobile direct Devanagari arrangement derived from Madan Puraskar Pustakalaya's **Nepali Unicode Romanized** phonetic key grid (distinct from Traditional Bakaman `ब क म ा न`, English-letter Romanized transliteration `hamro -> हाम्रो`, and Indian InScript).

### Unshifted Layer (`ट ◌ौ ◌े र त य`)
```text
Row 1 (11): [ ट ] [ ◌ौ ] [ ◌े ] [ र ] [ त ] [ य ] [ ◌ु ] [ ◌ि ] [ ◌ो ] [ प ] [ इ ]
Row 2 (11): [ ◌ा ] [ स ] [ द ] [ उ ] [ ग ] [ ह ] [ ज ] [ क ] [ ल ] [ ए ] [ ॐ ]
Row 3 ( 8): [ ⇧ ] [ ष ] [ ड ] [ च ] [ व ] [ ब ] [ न ] [ म ] [ ◌् ] [ ⌫ ]
```

### Shifted Layer (`ठ औ ◌ै ◌ृ थ ञ`)
```text
Row 1 (11): [ ठ ] [ औ ] [ ◌ै ] [ ◌ृ ] [ थ ] [ ञ ] [ ◌ू ] [ ◌ी ] [ ओ ] [ फ ] [ ई ]
Row 2 (11): [ आ ] [ श ] [ ध ] [ ऊ ] [ घ ] [ अ ] [ झ ] [ ख ] [ ॥ ] [ ऐ ] [ ◌ः ]
Row 3 ( 8): [ ⇪ ] [ ऋ ] [ ढ ] [ छ ] [ ◌ँ ] [ भ ] [ ण ] [ ◌ं ] [ ङ ] [ ⌫ ]
```

- **Visual dotted circles only:** The dotted circle `◌` (`U+25CC`) shown on dependent vowel signs and combining marks is strictly visual and is **never** inserted into your text.
- **Direct Devanagari intelligence:** Uses `DevanagariUnicodeComposer` in strict logical Unicode order (isolated from Preeti visual-order `ि` reordering), per-step Devanagari Backspace, offline Nepali word predictions, and disabled English/Romanized swipe decoding.
- Enable it anytime with one toggle in **Settings → Languages & Layouts** (existing user defaults are preserved during upgrades).

---

## 4. Direct Nepali Alphabet (`🇳🇵अ` - सरल नेपाली वर्णमाला)

Built for beginners, casual typists, and users who prefer the traditional Nepali **वर्णमाला (Varnamala)** order (`क ख ग घ ङ...`) without memorizing Bakaman or guessing Romanized spellings.

### Unshifted Layer (Consonants, Core Conjuncts & Halanta)
```text
Row 1 (10): [ क ] [ ख ] [ ग ] [ घ ] [ ङ ] [ च ] [ छ ] [ ज ] [ झ ] [ ञ ]
Row 2 (10): [ ट ] [ ठ ] [ ड ] [ ढ ] [ ण ] [ त ] [ थ ] [ द ] [ ध ] [ न ]
Row 3 ( 9):   [ प ] [ फ ] [ ब ] [ भ ] [ म ] [ य ] [ र ] [ ल ] [ व ]
Row 4 ( 8): [ ⇧ ] [ श ] [ ष ] [ स ] [ ह ] [ क्ष ] [ त्र ] [ ज्ञ ] [ ् ] [ ⌫ ]
```

### Shifted Layer (Dependent Matras, Independent Vowels & Special Forms)
```text
Row 1 (10): [ ा ] [ ि ] [ ी ] [ ु ] [ ू ] [ ृ ] [ े ] [ ै ] [ ो ] [ ौ ]
Row 2 (10): [ अ ] [ आ ] [ इ ] [ ई ] [ उ ] [ ऊ ] [ ए ] [ ऐ ] [ ओ ] [ औ ]
Row 3 ( 9):   [ ऋ ] [ ं ] [ ँ ] [ ः ] [ र् ] [ ्र ] [ श्र ] [ ॐ ] [ ऽ ]
Row 4 ( 8): [ ⇪ ] [ द्य ] [ द्व ] [ द्ध ] [ त्त ] [ रु ] [ रू ] [ र्‍ ] [ ॥ ] [ ⌫ ]
```

- Uses `DevanagariUnicodeComposer` and per-step Devanagari Backspace just like Bakaman.
- Long-press popups (`ne-alphabet.json`) also expose frequent vowels, matras, and digits without switching pages.

---

## 5. English QWERTY (`🇺🇸`)

Standard US QWERTY layout configured out-of-the-box alongside Nepali so bilingual users can switch cleanly with one tap on the Flag key. Backed offline on `main` by the **58,000-word SCOWL English dictionary** (`EnglishWordEngine`) with prefix completions, next-word predictions, and conservative autocorrection with 1-tap Backspace undo.

---

## 6. Burmese (`🇲🇲` - Myanmar)

A basic keyboard for Nepali speakers who also write Burmese. It is not switched on by default: add **Burmese** in **Settings → Languages & Layouts**. It follows the standard Myanmar Unicode key order (`xkeyboard-config`, `mm`), with `ဟ`, `ရ` and the punctuation `၊` `။` as extra keys.

```text
Row 1 (11): [ ဆ ] [ တ ] [ န ] [ မ ] [ အ ] [ ပ ] [ က ] [ င ] [ သ ] [ စ ] [ ဟ ]
Row 2 (11): [ ◌ေ ] [ ◌ျ ] [ ◌ိ ] [ ◌် ] [ ◌ါ ] [ ◌့ ] [ ◌ြ ] [ ◌ု ] [ ◌ူ ] [ ◌း ] [ ရ ]
Row 3 ( 8): [ ⇧ ] [ ဖ ] [ ထ ] [ ခ ] [ လ ] [ ဘ ] [ ည ] [ ◌ာ ] [ ၊ ] [ ⌫ ]
```

- Marks are typed after their consonant, in Unicode order. This includes `◌ေ`, although it is drawn in front.
- Rare letters are on long-press: `ဋ` on `တ`, `ဍ` on `ဒ`, `ဎ` on `ဓ`, `ၒ` on `ဥ`, `ဪ` on `ဩ`, `၏` on `၊`.
- Typing only: no word suggestions, spell check or swipe typing.

---

## 7. Nepali Numerals & Symbol Panels

All Nepali subtypes include dedicated Devanagari symbols and numpad layouts:

- **Nepali Numpad (`numeric/nepali.json`):** Displays `१ २ ३ ४ ५ ६ ७ ८ ९ ०` with ASCII `1–0` on long-press and `।` on long-press of `.`.
- **Nepali Symbols (`symbols/nepali.json`):** Includes Devanagari Purna Biram (`।`), Double Danda (`॥`), Nepalese Rupee currency slot (`रु.`, `₨`), dashes (` - `, `–`), ellipsis (`…`), and typographic quotes (`“ ” ‘ ’`).
- **Optional Devanagari Number Row:** All Nepali subtypes bind `numericRow = devanagari` (`१–०` with `1–0` popups) when you enable the optional number row in **Settings → Keyboard**.

---

## Source Specifications

- Primary Bakaman specification (single source of truth): [`specs/layouts/bakaman_mpp_traditional.json`](https://github.com/Rajsitaula/akshar/blob/main/specs/layouts/bakaman_mpp_traditional.json)
- Detailed design specification: [`docs/NEPALI_LAYOUTS.md`](https://github.com/Rajsitaula/akshar/blob/main/docs/NEPALI_LAYOUTS.md)
