# Akshar (अक्षर) - Nepali Keyboard Layout Specifications

> **Tagline:** *Your language. Your keyboard. Your privacy.*  
> **Project:** Akshar (अक्षर) - Free, open-source, advertisement-free, privacy-first Nepali-first keyboard derived from FlorisBoard (`2a44855c`, Apache License 2.0).  
> **Machine-Readable Single Source of Truth:** [`specs/layouts/bakaman_mpp_traditional.json`](../specs/layouts/bakaman_mpp_traditional.json)

---

## 1. Layout Philosophy & Disambiguation

> **Important Clarification:** **ALL Nepali keyboard layouts in Akshar output standard Unicode Devanagari text (NFC).** None of Akshar's layouts use legacy non-Unicode ASCII/Preeti font encodings. The layouts differ solely in their **key arrangement** and **input method** so users can pick the typing habit they already know.

Nepal's digital typing ecosystem suffers from chronic layout confusion across operating systems and mobile IMEs. Akshar treats Nepali typography as a first-class engineering discipline and establishes strict naming and behavioral boundaries across five distinct Nepali typing options plus English QWERTY:

| Layout Family (ID) | Native Name | Core Identity | Must NEVER Be Confused With |
| :--- | :--- | :--- | :--- |
| **Nepali - Bakaman** (`nepali_bakaman`) *(Primary Default)* | नेपाली - बकमान | Home row starts with **`ब क म ा न`** (`a s d f g`); derived from Nepali mechanical typewriter & Madan Puraskar Pustakalaya (MPP) / Language Technology Kendra (LTK) Unicode Traditional standard | **Indian InScript** or **Unicode Phonetic (`ट ौ े र त य`)** |
| **Nepali - Preeti / Bakaman** (`nepali_bakaman_preeti`) | नेपाली - प्रीति / बकमान | Same Bakaman unshifted rows with 11 Preeti-style half-consonant Shift keys (`क्, म्, न्, ल्, स्...`); still outputs 100% standard Unicode Devanagari | Legacy proprietary `Preeti.ttf` ASCII encoding |
| **Nepali - Romanized** (`nepali_romanized`) | नेपाली - रोमनाइज्ड | Latin QWERTY surface feeding Akshar's offline phonetic Devanagari transliteration & code-switching engine (`hamro -> हाम्रो`, `namaste -> नमस्ते`) | Direct Devanagari keycap layouts |
| **Nepali - Unicode Phonetic** (`nepali_unicode_phonetic`) *(Community Requested)* | नेपाली - युनिकोड ध्वन्यात्मक | 30-key (11-11-8) direct Devanagari layout mapped phonetically onto QWERTY (`ट ◌ौ ◌े र त य` / Shift `ठ औ ◌ै ◌ृ थ ञ`), derived from MPP Nepali Unicode Romanized mobile grid | **Bakaman (`ब क म ा न`)**, **Romanized transliteration (`hamro -> हाम्रो`)**, or **Indian InScript** |
| **Nepali - Alphabet** (`nepali_alphabet`) | नेपाली - वर्णमाला | Beginner-friendly phonetic grid organized by **व्यञ्जन (क-ह वर्ग order)** and **स्वर/मात्रा** | Bakaman, Unicode Phonetic, or InScript |
| **English - US** (`qwerty`) | अङ्ग्रेजी - US | Standard Latin QWERTY paired tightly with Nepali for seamless bilingual typing | - |

> **Critical Upstream Disambiguation Warning (Linux XKB `symbols/np`):**  
> In `freedesktop/xkeyboard-config`'s `symbols/np`, **`xkb_symbols "basic"` is Romanized Nepali - NOT Traditional Bakaman**. The Bakaman Traditional mapping in XKB lives under **`xkb_symbols "olpc"`**. Furthermore, FlorisBoard's upstream `hindi_in.json` is neither Nepali Bakaman nor standard InScript (it is a Hindi phonetic touch layout). Akshar ships dedicated, primary-source-verified Nepali layouts and never aliases InScript or Hindi layouts as Nepali Traditional.

---

### 1.1 पूर्णविराम (`।`) and Full Stop (`.`) on Every Nepali Layout

The key is the one right of the space bar. All Nepali presets share the `nepali` symbols layouts, where `।` is on the first symbols page, `॥` on the second, and `.` is on the bottom row.

| Layout | `।` | `.` |
| :--- | :--- | :--- |
| Romanized | Tap the key | Long press the key, or symbols bottom row |
| Bakaman | Tap the key | Long press the key, or symbols bottom row |
| Preeti / Bakaman | Tap the key | Long press the key, or symbols bottom row |
| Unicode Phonetic | Tap the key (also long press `ॐ`) | Long press the key, or symbols bottom row |
| Alphabet | Tap the key | Long press the key, or symbols bottom row |
| English US | Symbols page | Tap the key (unchanged) |

#### Romanized: when the key types a literal period

The Romanized key shows `।` and inserts it. It inserts `.` instead:

- in password, email, URI, number, phone and date fields (the key also shows `.` in password, email and URI fields; in a password field `।` is its long press);
- directly after an ASCII digit (`3.30`, `192.168.1.1`);
- after a token that is visibly technical (`name@site`, `https://…`, `www`, `google.com`, `my_file`).

Two follow-ups apply only while the cursor is still where the key left it:

- **Second tap:** a quick second tap (double tap timeout) swaps the mark just inserted, `।` to `.` or `.` to `।`, once. Further taps directly after a period type more periods, so three or more quick taps give an ellipsis (`...`).
- **Repair:** an ordinary Latin word gets `।`, because a loanword can end a Nepali sentence. If a letter or digit is typed directly after it, with no space, the `।` becomes `.` (`example.com`). The same applies between Devanagari digits (`३.५`).

Limits: a word that auto-commits to Devanagari before the `।` (for example `site`) is not turned back into Latin; use a URL field or the long press. The repair does nothing when the auto-space-after-punctuation setting has already added a space, or on editors that expose no text before the cursor. In number fields switched to the letter keyboard the key shows `।` and types `.`. Physical keyboards are unchanged: in Romanized Nepali `.` types `.`.

Double space types `। ` on Nepali subtypes and `. ` on others and in technical fields.

---

## 2. Traditional Nepali Bakaman (बकमान) - Primary-Source Verification

Akshar's Traditional Bakaman specification was verified directly against **three open-source primary references**:

1. **Reference 1 - Primary Canonical Desktop Standard (MPP / LTK Traditional Unicode):**  
   `keymanapp/keyboards` - `release/n/nepali_mpp_traditional/source/nepali_mpp_traditional.kmn`  
   Official Madan Puraskar Pustakalaya (MPP) / Language Technology Kendra (LTK) Traditional Unicode keyboard mapping. Defines all 47 alphanumeric keys with classical Nepali conjuncts (`ङ्क, ङ्ग, द्द, द्य, ट्ठ, द्व, ट्ट, ठ्ठ, ड्ढ, क्क, ह्म, क्ष, त्र, ज्ञ, श्र, द्ध, त्त, ड्ड`) on shifted positions.
2. **Reference 2 - Preeti-Influenced Half-Consonant Variant:**  
   `keymanapp/keyboards` - `release/n/nepali_traditional/source/nepali_traditional.kmn` (Santosh Pradhan)  
   Uses **identical unshifted alphabet rows** (`q..p`, `a..;`, `z../`), but maps 11 shifted upper/home/bottom keys to **half-consonants** (`क्, म्, न्, ल्, स्, च्, त्, थ्, ध्, श्, ह्`) instead of MPP's classical conjuncts (`ङ्क, ङ्ग, द्द, द्य, ट्ठ, द्व, ट्ट, ठ्ठ, ड्ढ, क्क, ह्म`). Popular among legacy Preeti and Hamro Keyboard desktop typists.
3. **Reference 3 - Linux XKB Confirmation Reference (`olpc`):**  
   `freedesktop/xkeyboard-config` - `symbols/np`, section `xkb_symbols "olpc"`  
   Independently confirms the exact unshifted core Bakaman home row (`a=ब, s=क, d=म, f=ा, g=न, h=ज, j=व, k=प, l=ि, ;=स, '=ु`) and aligns closely with MPP Traditional conjunct placements.

### 2.1 Variant Comparison Matrix

| Dimension | MPP/LTK Traditional (`nepali_mpp_traditional.kmn`) | Preeti Half-Consonant (`nepali_traditional.kmn`) | XKB `np(olpc)` | Indian InScript *(Excluded as Bakaman)* |
| :--- | :--- | :--- | :--- | :--- |
| Home row unshifted (`a..;'`) | `ब क म ा न ज व प ि स ु` | `ब क म ा न ज व प ि स ु` | `ब क म ा न ज व प ि स ु` | `ो े ् ि ु प र क त च ट` |
| Shifted `s d g ; n` | `ङ्क ङ्ग द्द ट्ठ द्य` | `क् म् न् स् ल्` | MPP conjuncts | Independent vowels / aspirates |
| Shifted `w r t y z x` | `ड्ढ द्व ट्ट ठ्ठ क्क ह्म` | `ध् च् त् थ् श् ह्` | MPP conjuncts | Consonants |
| Role in Akshar | **Canonical Default** | **Optional Shift Sub-Variant Toggle** | Verification baseline | Not used for Bakaman |

### 2.2 Complete Verified 47-Key MPP/LTK Traditional Unicode Mapping

Every codepoint below is programmatically verified in [`specs/layouts/bakaman_mpp_traditional.json`](../specs/layouts/bakaman_mpp_traditional.json).

#### Number Row (13 keys: `` ` `` through `=`)

| QWERTY Key | Normal Output | Normal Codepoint(s) | Shift Key | Shift Output | Shift Codepoint(s) | Notes |
| :---: | :---: | :--- | :---: | :---: | :--- | :--- |
| `` ` `` | `ञ` | `U+091E` | `~` | `॥` | `U+0965` | Palatal nasal / Double danda |
| `1` | `१` | `U+0967` | `!` | `ज्ञ` | `U+091C U+094D U+091E` | Digit 1 / Conjunct `ज+्+ञ` |
| `2` | `२` | `U+0968` | `@` | `ई` | `U+0908` | Digit 2 / Independent vowel `ई` |
| `3` | `३` | `U+0969` | `#` | `घ` | `U+0918` | Digit 3 / Consonant `घ` |
| `4` | `४` | `U+096A` | `$` | `द्ध` | `U+0926 U+094D U+0927` | Digit 4 / Conjunct `द+्+ध` |
| `5` | `५` | `U+096B` | `%` | `छ` | `U+091B` | Digit 5 / Consonant `छ` |
| `6` | `६` | `U+096C` | `^` | `ट` | `U+091F` | Digit 6 / Retroflex `ट` |
| `7` | `७` | `U+096D` | `&` | `ठ` | `U+0920` | Digit 7 / Retroflex `ठ` |
| `8` | `८` | `U+096E` | `*` | `ड` | `U+0921` | Digit 8 / Retroflex `ड` |
| `9` | `९` | `U+096F` | `(` | `ढ` | `U+0922` | Digit 9 / Retroflex `ढ` |
| `0` | `०` | `U+0966` | `)` | `ण` | `U+0923` | Digit 0 / Retroflex nasal `ण` |
| `-` | `औ` | `U+0914` | `_` | `ओ` | `U+0913` | Independent vowels `औ` / `ओ` |
| `=` | `ZWJ` | `U+200D` | `+` | `ZWNJ` | `U+200C` | Zero Width Joiner / Non-Joiner |

#### Row 1 - Upper Row (13 keys: `q..p [ ] \`)

| QWERTY Key | Normal Output | Normal Codepoint(s) | Shift Key | MPP Shift Output | MPP Shift Codepoint(s) | Preeti-Variant Shift |
| :---: | :---: | :--- | :---: | :---: | :--- | :--- |
| `q` | `त्र` | `U+0924 U+094D U+0930` | `Q` | `त्त` | `U+0924 U+094D U+0924` | *(same)* |
| `w` | `ध` | `U+0927` | `W` | `ड्ढ` | `U+0921 U+094D U+0922` | `ध्` (`U+0927 U+094D`) |
| `e` | `भ` | `U+092D` | `E` | `ऐ` | `U+0910` | *(same)* |
| `r` | `च` | `U+091A` | `R` | `द्व` | `U+0926 U+094D U+0935` | `च्` (`U+091A U+094D`) |
| `t` | `त` | `U+0924` | `T` | `ट्ट` | `U+091F U+094D U+091F` | `त्` (`U+0924 U+094D`) |
| `y` | `थ` | `U+0925` | `Y` | `ठ्ठ` | `U+0920 U+094D U+0920` | `थ्` (`U+0925 U+094D`) |
| `u` | `ग` | `U+0917` | `U` | `ऊ` | `U+090A` | *(same)* |
| `i` | `ष` | `U+0937` | `I` | `क्ष` | `U+0915 U+094D U+0937` | *(same)* |
| `o` | `य` | `U+092F` | `O` | `इ` | `U+0907` | *(same)* |
| `p` | `उ` | `U+0909` | `P` | `ए` | `U+090F` | *(same)* |
| `[` | `र्` (reph) | `U+0930 U+094D` | `{` | `ृ` | `U+0943` | *(same)* |
| `]` | `े` | `U+0947` | `}` | `ै` | `U+0948` | *(same)* |
| `\` | `्` (halanta) | `U+094D` | `\|` | `ं` (anusvara) | `U+0902` | *(same)* |

#### Row 2 - Home Row (`बकमान`, 11 keys: `a..; '`)

| QWERTY Key | Normal Output | Normal Codepoint(s) | Shift Key | MPP Shift Output | MPP Shift Codepoint(s) | Preeti-Variant Shift |
| :---: | :---: | :--- | :---: | :---: | :--- | :--- |
| `a` | `ब` | `U+092C` | `A` | `आ` | `U+0906` | *(same)* |
| `s` | `क` | `U+0915` | `S` | `ङ्क` | `U+0919 U+094D U+0915` | `क्` (`U+0915 U+094D`) |
| `d` | `म` | `U+092E` | `D` | `ङ्ग` | `U+0919 U+094D U+0917` | `म्` (`U+092E U+094D`) |
| `f` | `ा` | `U+093E` | `F` | `ँ` (chandrabindu) | `U+0901` | *(same)* |
| `g` | `न` | `U+0928` | `G` | `द्द` | `U+0926 U+094D U+0926` | `न्` (`U+0928 U+094D`) |
| `h` | `ज` | `U+091C` | `H` | `झ` | `U+091D` | *(same)* |
| `j` | `व` | `U+0935` | `J` | `ो` | `U+094B` | *(same)* |
| `k` | `प` | `U+092A` | `K` | `फ` | `U+092B` | *(same)* |
| `l` | `ि` | `U+093F` | `L` | `ी` | `U+0940` | *(same)* |
| `;` | `स` | `U+0938` | `:` | `ट्ठ` | `U+091F U+094D U+0920` | `स्` (`U+0938 U+094D`) |
| `'` | `ु` | `U+0941` | `"` | `ू` | `U+0942` | *(same)* |

#### Row 3 - Bottom Row (10 keys: `z../`)

| QWERTY Key | Normal Output | Normal Codepoint(s) | Shift Key | MPP Shift Output | MPP Shift Codepoint(s) | Preeti-Variant Shift |
| :---: | :---: | :--- | :---: | :---: | :--- | :--- |
| `z` | `श` | `U+0936` | `Z` | `क्क` | `U+0915 U+094D U+0915` | `श्` (`U+0936 U+094D`) |
| `x` | `ह` | `U+0939` | `X` | `ह्म` | `U+0939 U+094D U+092E` | `ह्` (`U+0939 U+094D`) |
| `c` | `अ` | `U+0905` | `C` | `ऋ` | `U+090B` | *(same)* |
| `v` | `ख` | `U+0916` | `V` | `ॐ` | `U+0950` | *(same)* |
| `b` | `द` | `U+0926` | `B` | `ौ` | `U+094C` | *(same)* |
| `n` | `ल` | `U+0932` | `N` | `द्य` | `U+0926 U+094D U+092F` | `ल्` (`U+0932 U+094D`) |
| `m` | `ः` (visarga) | `U+0903` | `M` | `ड्ड` | `U+0921 U+094D U+0921` | *(same)* |
| `,` | `ऽ` (avagraha) | `U+093D` | `<` | `ङ` | `U+0919` | *(same)* |
| `.` | `।` (danda) | `U+0964` | `>` | `श्र` | `U+0936 U+094D U+0930` | *(same)* |
| `/` | `र` | `U+0930` | `?` | `रु` | `U+0930 U+0941` | *(same)* |

---

## 3. Mobile Touchscreen Adaptation - Primary 4-Row Mobile Bakaman

### 3.1 The Physical-to-Touchscreen Ergonomic Challenge

A physical ANSI/ISO keyboard provides **47 alphanumeric keys** distributed as `13 + 13 + 11 + 10` across four rows. Smartphone touchscreens (360 dp–430 dp portrait width) comfortably support **10 to 11 keys per row** (32–36 dp key pitch) before tap error rates spike. Simply shrinking all 13 keys of Row 0 and Row 1 onto a phone makes keys ~27 dp wide and unusable for thumb typing, whereas dropping the 4th top row hides essential Nepali retroflexes (`ट ठ ड ढ ण`) and aspirates (`घ छ`) behind multi-tap symbol layers.

Akshar solves this with an **11-column, 4-row Mobile Bakaman Layout** (`11 + 11 + 11 + [Shift + 9 + Backspace]` + bottom action row) governed by five ergonomic invariants:

1. **Zero Home-Row Drift:** All 11 keys of the desktop home row (`ब क म ा न ज व प ि स ु`) remain in **exact 1-to-1 column order**.
2. **Direct Reach for Retroflexes & Nasals:** `ट ठ ड ढ ण घ छ ञ` stay on a dedicated 4th top row (aligned to their desktop `` ` 1..0 `` column order), and `ङ` is promoted to single-tap reach on Row 3.
3. **Single-Tap Structural Primitives:** `्` (halanta), `े` (ekar), `ु` (ukar), `।` (danda), and a dedicated **ZWJ/ZWNJ joiner button** (`▸|◂` tap for ZWJ `U+200D`, long-press or Shift `◂|▸` for ZWNJ `U+200C`) immediately to the left of Enter on all direct Devanagari layouts (Bakaman, Preeti Half-Shift, Unicode Phonetic, and Nepali Alphabet; omitted on English QWERTY and Romanized Nepali) are all reachable without symbol-page switching.
4. **Rich Long-Press Popups with Visual Hints:** `ै, ू, ी, ो, ौ, ृ, र्, ्र, ँ, ं, ः, ॥, ZWJ, ZWNJ`, independent vowels `ओ`/`औ`, `रु`/`रू`, eyelash-ra `र्‍`/`ऱ्`, `ऽ`, `श्र`, and Nepali/ASCII numerals `१–०`/`1–0` are reachable via top-right corner hints on their natural parent keys.
5. **Zero-Friction Migration Toggles:** Typists migrating from desktop MPP, Preeti, or Hamro Keyboard can customize top-row polarity, shift-layer half-consonants, and optional Preeti-order `ि` reordering.

### 3.2 Visual Key Grid - Primary 4-Row Mobile Bakaman

#### Unshifted (Normal) Layer - Default `letters_first` Top-Row Mode

```text
Row 0 (11): [ ञ ] [ ज्ञ ] [ ई ] [ घ ] [ द्ध ] [ छ ] [ ट ] [ ठ ] [ ड ] [ ढ ] [ ण ]
Row 1 (11): [ त्र ] [ ध ] [ भ ] [ च ] [ त ] [ थ ] [ ग ] [ ष ] [ य ] [ उ ] [ े ]
Row 2 (11): [ ब ] [ क ] [ म ] [ ा ] [ न ] [ ज ] [ व ] [ प ] [ ि ] [ स ] [ ु ]
Row 3 (11): [ ⇧ ] [ श ] [ ह ] [ अ ] [ ख ] [ द ] [ ल ] [ ङ ] [ ् ] [ र ] [ ⌫ ]
Action Row: [ ?१२३ ] [ , ] [      नेपाली · बकमान      ] [ । ] [ ▸|◂ ] [ ↵ ]
```

#### Shifted Layer - Default `mpp_conjuncts` Mode

```text
Row 0 (11): [ ॥ ] [ १ ] [ २ ] [ ३ ] [ ४ ] [ ५ ] [ ६ ] [ ७ ] [ ८ ] [ ९ ] [ ० ]
Row 1 (11): [ त्त ] [ ड्ढ ] [ ऐ ] [ द्व ] [ ट्ट ] [ ठ्ठ ] [ ऊ ] [ क्ष ] [ इ ] [ ए ] [ ै ]
Row 2 (11): [ आ ] [ ङ्क ] [ ङ्ग ] [ ँ ] [ द्द ] [ झ ] [ ो ] [ फ ] [ ी ] [ ट्ठ ] [ ू ]
Row 3 (11): [ ⇪ ] [ क्क ] [ ह्म ] [ ऋ ] [ ॐ ] [ ौ ] [ द्य ] [ ृ ] [ ं ] [ र् ] [ ⌫ ]
Action Row: [ ?१२३ ] [ , ] [      नेपाली · बकमान      ] [ । ] [ ▸|◂ ] [ ↵ ]
```

*(When `shift_layer_mode = preeti_half_consonants` is enabled, the 11 shifted keys on `ध च त थ क म न स श ह ल` emit `ध् च् त् थ् क् म् न् स् श् ह् ल्` instead of `ड्ढ द्व ट्ट ठ्ठ ङ्क ङ्ग द्द ट्ठ क्क ह्म द्य`, matching `nepali_traditional.kmn` and Hamro Keyboard muscle memory.)*

### 3.3 Mobile Long-Press Popup Map (Summary)

Full machine-readable definitions live under `mobile_touch_layout.popups` in [`specs/layouts/bakaman_mpp_traditional.json`](../specs/layouts/bakaman_mpp_traditional.json).

| Parent Key | Primary Hint (`main`) | Relevant Popups | Rationale |
| :---: | :---: | :--- | :--- |
| `ञ` | `॥` | `ङ`, `ZWJ`, `ZWNJ` | Desktop `` ` `` / `~` pair + format joiners |
| `ज्ञ..ण` (Row 0) | `१..०` | `1..0`, plus `ट्ट/ट्ठ` on `ट`, `ठ्ठ` on `ठ`, `ड्ड/ड्ढ` on `ड`, `द्य/द्व` on `द्ध`, `ङ` on `ण` | Instant digit entry without shifting or opening `?१२३` |
| `े` | `ै` | `ो`, `ौ`, `ृ`, `र्` | Clustered upper/compound matras + reph |
| `ा` | `ँ` | `ं`, `ः` | Nasalization & visarga diacritics on home row |
| `ि` | `ी` | `ृ` | Short/long i-matra pair |
| `ु` | `ू` | `ृ` | Short/long u-matra pair + vocalic-r matra |
| `व` | `ो` | `ौ`, `ओ`, `औ`, `व्` | Desktop `Shift+j = ो` association |
| `अ` / `उ` | `ओ` / `ए` | `औ`, `आ`, `ऋ` / `ऊ`, `ऐ`, `ओ`, `औ` | Guarantees canonical `ओ` (`U+0913`) & `औ` (`U+0914`) |
| `्` | `ं` | `ँ`, `ः`, `र्`, `्र`, `ZWJ`, `ZWNJ` | Central control key for all conjunct modifiers & joiners |
| `र` | `र्` (reph) | `्र` (rakar), `रु`, `रू`, `र्‍` (ZWJ eyelash-ra), `ऱ्`, `श्र` | All Nepali ra-variants in one ergonomic hub |
| `ङ` | `ृ` | `ः`, `ऽ`, `ड्ड`, `ओ`, `औ` | Desktop `m`/`,` overflow characters |
| `,` | `ऽ` | `;`, `:`, `-`, `?`, `!` | Avagraha & inline punctuation |
| `।` | `॥` | `.`, `श्र`, `?`, `!`, ` - `, `…` | Full stop (ASCII `.`), double danda, `श्र` (desktop `Shift+.`) |
| `क..ह` consonants | MPP Shift output | Half-consonant (`क्, म्, न्...`) & related conjuncts (`क्ष, ज्ञ, श्र, द्य, द्व, द्ध`) | Single-gesture fallback even without Shift |

### 3.4 Configurable Mobile Bakaman Options

1. **Top-Row Polarity (`top_row_mode`):**
   - `letters_first` *(Default)*: Row 0 unshifted is `ञ ज्ञ ई घ द्ध छ ट ठ ड ढ ण`; digits `१–०` are on Shift and long-press. Avoids Shift for 8 frequent consonants on phones.
   - `digits_first`: Row 0 unshifted is `ञ १ २ ३ ४ ५ ६ ७ ८ ९ ०` (matching desktop Bakaman), with `॥ ज्ञ ई घ द्ध छ ट ठ ड ढ ण` on Shift. Note: when `digits_first` is enabled, FlorisBoard's separate optional `numericRow/devanagari.json` is suppressed automatically to prevent duplicate number rows.
2. **Shift Sub-Variant (`shift_layer_mode`):**
   - `mpp_conjuncts` *(Default)*: Canonical MPP/LTK shifted conjuncts.
   - `preeti_half_consonants`: Preeti / Santosh Pradhan half-consonants (`क् म् न् ल् स् च् त् थ् ध् श् ह्`).
3. **Optional Preeti-Order `ि` Reorder Helper (`preeti_ikar_reorder`):**
   - `false` *(Default)*: Standard Unicode logical-order entry (`क` then `ि` → `कि`).
   - `true`: Buffers leading `ि` tapped before a consonant/conjunct cluster and emits canonical Unicode logical order (see [`docs/LANGUAGE_ENGINE.md` §2.2](./LANGUAGE_ENGINE.md)).

### 3.5 Alpha Usability Validation Plan (Days 2–7)

> **Important Engineering Gate:** Mobile Bakaman touchscreen ergonomics MUST NOT be frozen purely from desktop theory. During **Days 2–7 Alpha Testing**, Akshar will recruit **10–15 experienced Nepali Bakaman typists** (covering journalists, government clerks, students, and Hamro Keyboard / Preeti users) on 360 dp, 393 dp, and 412 dp Android devices to validate:
>
> - **Key Pitch & Mistap Rate:** Compare 11-column rows (`~32.7 dp` on 360 dp phones) against a compact 10-column fallback (moving `ञ` into Row 3 or popup and `ु` onto long-press/Shift) measuring WPM and mistap heatmaps.
> - **Row 0 Default Preference:** A/B test `letters_first` vs `digits_first` on real prose (`संविधान`, `दृष्टिकोण`, `राष्ट्रियता`, dates with Nepali digits).
> - **Row 3 Right-Thumb Cluster (`ङ`, `्`, `र`):** Measure mistaps between `र`, `्`, and `⌫` (Backspace), and verify whether `र्` (reph) should stay on Shift+`र` vs a dedicated Row 3 key.
> - **Preeti Half-Consonant Discoverability:** Verify onboarding prompt clarity for users choosing between MPP Conjuncts and Preeti Half-Consonants.

---

## 4. Hardware Keyboard Mapping (USB / Bluetooth / Chromebook)

When a physical keyboard is attached on Android (USB OTG, Bluetooth, Foldables, ChromeOS/Android Desktop Mode), Akshar switches seamlessly from the 4-row touch layout to the **exact 1-to-1 47-key MPP/LTK Traditional Unicode mapping** defined in `physical_hardware_mapping` of [`specs/layouts/bakaman_mpp_traditional.json`](../specs/layouts/bakaman_mpp_traditional.json).

### Implementation Strategy

1. **Primary Runtime Interception (`InputMethodService.onKeyDown` / `onKeyUp`):**
   - When the active Akshar subtype is `ne-NP / bakaman` and a hardware key event arrives without `Ctrl`/`Alt`/`Meta` shortcuts (preserving `Ctrl+C/V/X/Z/A`, `Alt+Tab`, etc.), Akshar looks up `(event.keyCode, isShiftPressed)` directly from the compiled table derived from `bakaman_mpp_traditional.json`.
   - Respects the user's `shift_layer_mode` (`mpp_conjuncts` vs `preeti_half_consonants`) and `preeti_ikar_reorder` preference identically to touch input.
   - Routes emitted text through the exact same `DevanagariComposer` and `DevanagariDeletionEngine` (so hardware `KEYCODE_DEL` also performs Devanagari code-point-step deletion rather than destroying entire aksharas!).
2. **Optional System `.kcm` Companion (`res/raw/keyboard_layout_nepali_bakaman.kcm`):**
   - Android's `ACTION_QUERY_KEYBOARD_LAYOUTS` `.kcm` format supports single UTF-16 code units per key directly, but cannot natively emit multi-codepoint conjuncts (`क्ष, त्र, ज्ञ, श्र, द्ध, त्त, द्य, र्`) without IME interception. Therefore, Akshar registers the IME hardware handler as the canonical path while optionally exposing a `.kcm` metadata descriptor so Android Settings displays *"Nepali (Bakaman - Akshar)"*.

---

## 5. FlorisBoard (`2a44855c`) JSON Layout Architecture & Integration

Akshar inherits FlorisBoard's extensible JSON layout system located in `app/src/main/assets/ime/keyboard/org.florisboard.layouts/` and `app/src/main/assets/ime/keyboard/org.florisboard.localization/`.

### 5.1 Upstream Primitives Used by Akshar

| FlorisBoard Primitive | File Location (`2a44855c`) | How Akshar Uses It for Nepali |
| :--- | :--- | :--- |
| `case_selector` | `layouts/characters/*.json` (e.g. `hindi_in.json`) | Maps Normal (`lower`) vs Shifted (`upper`) Devanagari keys on the same touch slot |
| `multi_text_key` | `layouts/characters/hindi_in.json` (`codePoints: [2332, 2381, 2334]`) | Emits multi-codepoint conjuncts (`ज्ञ, क्ष, त्र, द्ध, त्त, द्य, द्व, द्द, ङ्क, ङ्ग, ट्ट, ठ्ठ, ट्ठ, ड्ड, ड्ढ, क्क, ह्म, श्र`) and `र्` (reph) in a single tap |
| `auto_text_key` | `popupMappings/*.json` (e.g. `hi-IN.json`) | Defines long-press popup keys for single-codepoint characters |
| `charactersMod` | `layouts/charactersMod/*.json` (e.g. `bengali_unijoy.json`) | Injects `shift` (`-11`), `delete` (`-7`), and bottom action row with Devanagari danda `।` (`code: 2404`) next to Space |
| `variation_selector` | `layouts/charactersMod/*.json` | Adapts `,` key to `@` in email fields and `/` in URI fields |
| `numericRow/devanagari.json` | `layouts/numericRow/devanagari.json` | Reused directly for Nepali Romanized and Direct Alphabet layouts (`१ २ ३ ४ ५ ६ ७ ८ ९ ०` with ASCII `1–0` popups); disabled on Bakaman 4-row to avoid duplicating Row 0 |
| `popupMappings` | `org.florisboard.localization/popupMappings/ne-NP.json` | Attaches Nepali long-press popups keyed by base character label (`"े"`, `"्"`, `"र"`, `"।"`, etc.) |

### 5.2 Concrete FlorisBoard JSON Integration Examples

#### A. Character Layout Excerpt (`layouts/characters/nepali_bakaman.json`)

```json
[
  [
    { "$": "case_selector", "lower": { "code": 2334, "label": "ञ" }, "upper": { "code": 2405, "label": "॥" } },
    { "$": "case_selector", "lower": { "$": "multi_text_key", "codePoints": [2332, 2381, 2334], "label": "ज्ञ" }, "upper": { "code": 2407, "label": "१" } },
    { "$": "case_selector", "lower": { "code": 2312, "label": "ई" }, "upper": { "code": 2408, "label": "२" } },
    { "$": "case_selector", "lower": { "code": 2328, "label": "घ" }, "upper": { "code": 2409, "label": "३" } },
    { "$": "case_selector", "lower": { "$": "multi_text_key", "codePoints": [2342, 2381, 2343], "label": "द्ध" }, "upper": { "code": 2410, "label": "४" } },
    { "$": "case_selector", "lower": { "code": 2331, "label": "छ" }, "upper": { "code": 2411, "label": "५" } },
    { "$": "case_selector", "lower": { "code": 2335, "label": "ट" }, "upper": { "code": 2412, "label": "६" } },
    { "$": "case_selector", "lower": { "code": 2336, "label": "ठ" }, "upper": { "code": 2413, "label": "७" } },
    { "$": "case_selector", "lower": { "code": 2337, "label": "ड" }, "upper": { "code": 2414, "label": "८" } },
    { "$": "case_selector", "lower": { "code": 2338, "label": "ढ" }, "upper": { "code": 2415, "label": "९" } },
    { "$": "case_selector", "lower": { "code": 2339, "label": "ण" }, "upper": { "code": 2406, "label": "०" } }
  ],
  [
    { "$": "case_selector", "lower": { "$": "multi_text_key", "codePoints": [2340, 2381, 2352], "label": "त्र" }, "upper": { "$": "multi_text_key", "codePoints": [2340, 2381, 2340], "label": "त्त" } },
    { "$": "case_selector", "lower": { "code": 2343, "label": "ध" }, "upper": { "$": "multi_text_key", "codePoints": [2337, 2381, 2338], "label": "ड्ढ" } },
    { "$": "case_selector", "lower": { "code": 2349, "label": "भ" }, "upper": { "code": 2320, "label": "ऐ" } },
    { "$": "case_selector", "lower": { "code": 2330, "label": "च" }, "upper": { "$": "multi_text_key", "codePoints": [2342, 2381, 2357], "label": "द्व" } },
    { "$": "case_selector", "lower": { "code": 2340, "label": "त" }, "upper": { "$": "multi_text_key", "codePoints": [2335, 2381, 2335], "label": "ट्ट" } },
    { "$": "case_selector", "lower": { "code": 2341, "label": "थ" }, "upper": { "$": "multi_text_key", "codePoints": [2336, 2381, 2336], "label": "ठ्ठ" } },
    { "$": "case_selector", "lower": { "code": 2327, "label": "ग" }, "upper": { "code": 2314, "label": "ऊ" } },
    { "$": "case_selector", "lower": { "code": 2359, "label": "ष" }, "upper": { "$": "multi_text_key", "codePoints": [2325, 2381, 2359], "label": "क्ष" } },
    { "$": "case_selector", "lower": { "code": 2351, "label": "य" }, "upper": { "code": 2311, "label": "इ" } },
    { "$": "case_selector", "lower": { "code": 2313, "label": "उ" }, "upper": { "code": 2319, "label": "ए" } },
    { "$": "case_selector", "lower": { "code": 2375, "label": "े" }, "upper": { "code": 2376, "label": "ै" } }
  ],
  [
    { "$": "case_selector", "lower": { "code": 2348, "label": "ब" }, "upper": { "code": 2310, "label": "आ" } },
    { "$": "case_selector", "lower": { "code": 2325, "label": "क" }, "upper": { "$": "multi_text_key", "codePoints": [2329, 2381, 2325], "label": "ङ्क" } },
    { "$": "case_selector", "lower": { "code": 2350, "label": "म" }, "upper": { "$": "multi_text_key", "codePoints": [2329, 2381, 2327], "label": "ङ्ग" } },
    { "$": "case_selector", "lower": { "code": 2366, "label": "ा" }, "upper": { "code": 2305, "label": "ँ" } },
    { "$": "case_selector", "lower": { "code": 2344, "label": "न" }, "upper": { "$": "multi_text_key", "codePoints": [2342, 2381, 2342], "label": "द्द" } },
    { "$": "case_selector", "lower": { "code": 2332, "label": "ज" }, "upper": { "code": 2333, "label": "झ" } },
    { "$": "case_selector", "lower": { "code": 2357, "label": "व" }, "upper": { "code": 2379, "label": "ो" } },
    { "$": "case_selector", "lower": { "code": 2346, "label": "प" }, "upper": { "code": 2347, "label": "फ" } },
    { "$": "case_selector", "lower": { "code": 2367, "label": "ि" }, "upper": { "code": 2368, "label": "ी" } },
    { "$": "case_selector", "lower": { "code": 2360, "label": "स" }, "upper": { "$": "multi_text_key", "codePoints": [2335, 2381, 2336], "label": "ट्ठ" } },
    { "$": "case_selector", "lower": { "code": 2369, "label": "ु" }, "upper": { "code": 2370, "label": "ू" } }
  ],
  [
    { "$": "case_selector", "lower": { "code": 2358, "label": "श" }, "upper": { "$": "multi_text_key", "codePoints": [2325, 2381, 2325], "label": "क्क" } },
    { "$": "case_selector", "lower": { "code": 2361, "label": "ह" }, "upper": { "$": "multi_text_key", "codePoints": [2361, 2381, 2350], "label": "ह्म" } },
    { "$": "case_selector", "lower": { "code": 2309, "label": "अ" }, "upper": { "code": 2315, "label": "ऋ" } },
    { "$": "case_selector", "lower": { "code": 2326, "label": "ख" }, "upper": { "code": 2384, "label": "ॐ" } },
    { "$": "case_selector", "lower": { "code": 2342, "label": "द" }, "upper": { "code": 2380, "label": "ौ" } },
    { "$": "case_selector", "lower": { "code": 2354, "label": "ल" }, "upper": { "$": "multi_text_key", "codePoints": [2342, 2381, 2351], "label": "द्य" } },
    { "$": "case_selector", "lower": { "code": 2329, "label": "ङ" }, "upper": { "code": 2371, "label": "ृ" } },
    { "$": "case_selector", "lower": { "code": 2381, "label": "्" }, "upper": { "code": 2306, "label": "ं" } },
    { "$": "case_selector", "lower": { "code": 2352, "label": "र" }, "upper": { "$": "multi_text_key", "codePoints": [2352, 2381], "label": "र्" } }
  ]
]
```

#### B. Characters Modifier Layout (`layouts/charactersMod/nepali_bakaman.json`)

Modeled directly on upstream `charactersMod/bengali_unijoy.json`, placing `।` (U+0964 / `2404`) right next to Space:

```json
[
  [
    { "code": -11, "label": "shift", "type": "modifier" },
    { "code": 0, "type": "placeholder" },
    { "code": -7, "label": "delete", "type": "enter_editing" }
  ],
  [
    { "code": -202, "label": "view_symbols", "type": "system_gui" },
    {
      "$": "variation_selector",
      "default": { "code": 44, "label": ",", "groupId": 1 },
      "email": { "code": 64, "label": "@", "groupId": 1 },
      "uri": { "code": 47, "label": "/", "groupId": 1 }
    },
    { "code": -227, "label": "language_switch", "type": "system_gui" },
    { "code": -212, "label": "ime_ui_mode_media", "type": "system_gui" },
    { "code": 32, "label": "space" },
    { "code": 2404, "label": "।", "groupId": 2 },
    { "code": 10, "label": "enter", "groupId": 3, "type": "enter_editing" }
  ]
]
```

#### C. Popup Mapping Excerpt (`org.florisboard.localization/popupMappings/ne-NP.json`)

```json
{
  "all": {
    "्": {
      "main": { "$": "auto_text_key", "code": 2306, "label": "ं" },
      "relevant": [
        { "$": "auto_text_key", "code": 2305, "label": "ँ" },
        { "$": "auto_text_key", "code": 2307, "label": "ः" },
        { "$": "multi_text_key", "codePoints": [2352, 2381], "label": "र्" },
        { "$": "multi_text_key", "codePoints": [2381, 2352], "label": "्र" },
        { "$": "auto_text_key", "code": 8205, "label": "ZWJ" },
        { "$": "auto_text_key", "code": 8204, "label": "ZWNJ" }
      ]
    },
    "।": {
      "main": { "$": "auto_text_key", "code": 2405, "label": "॥" },
      "relevant": [
        { "$": "auto_text_key", "code": 46, "label": "." },
        { "$": "multi_text_key", "codePoints": [2358, 2381, 2352], "label": "श्र" },
        { "$": "auto_text_key", "code": 63, "label": "?" },
        { "$": "auto_text_key", "code": 33, "label": "!" }
      ]
    }
  }
}
```

#### D. Extension Registration (`org.florisboard.layouts/extension.json`)

Each Akshar Nepali layout registers in `layouts.characters` with `direction: "ltr"`, `modifier: "org.florisboard.layouts:nepali_bakaman"` (or `nepali_romanized` / `nepali_alphabet`), and binds to subtype locale `ne-NP` with `popupMapping: "org.florisboard.localization:ne-NP"`.

---

## 6. Additional First-Class Layouts in Akshar

### 6.1 Romanized Nepali (`nepali_romanized`)

- **Touch Surface:** Standard 3-row Latin QWERTY (`q..p`, `a..l`, `z..m`) paired with optional `numericRow/devanagari.json` (`१–०` with `1–0` popups) and Devanagari danda `।` on the bottom action bar (long-press `.` for ASCII period).
- **Live Phonetic Transliteration Bar:** Typing Latin sequences (e.g., `ma ghar janchhu`, `swatantrata`, `kathmandu`) updates the candidate strip in real time with ranked Devanagari candidates (`म घर जान्छु`, `स्वतन्त्रता`, `काठमाडौं`) while **always preserving the verbatim Latin/English token** as a 1-tap candidate so Nepali-English code-switching (`"meeting 3 baje chha"`) works without toggling layouts.
- **Explicit Case Disambiguation:** Shift allows explicit retroflex/palatal/aspirated hints (`T`→`ट`, `D`→`ड`, `N`→`ण`, `S`→`श/ष`) when the user wants to override statistical ranking, while lowercase input still ranks retroflexes automatically via dictionary lookup.
- **Engine Architecture:** Full 5-stage hybrid transliteration pipeline is documented in [`docs/LANGUAGE_ENGINE.md` §3](./LANGUAGE_ENGINE.md).

### 6.2 Direct Nepali Alphabet (`nepali_alphabet` - सरल नेपाली वर्णमाला)

Designed specifically for beginners, older adults, and casual Nepali typists who never learned Bakaman touch-typing and find Romanized spelling ambiguous.

- **Organization Principle:** Preserves traditional **वर्णमाला (Varnamala)** mental model (`क ख ग घ ङ`, `च छ ज झ ञ`, `ट ठ ड ढ ण`, `त थ द ध न`, `प फ ब भ म`, `य र ल व`, `श ष स ह`, `क्ष त्र ज्ञ`) while **eliminating excessive page switches** via a dynamic top **Contextual Vowel / Matra Strip**:
  - **Before a consonant (or word start):** Top strip displays independent vowels (`अ आ इ ई उ ऊ ए ऐ ओ औ ऋ अं`).
  - **Immediately after tapping a consonant:** Top strip automatically morphs into dependent vowel matras + modifiers (`ा ि ी ु ू ृ े ै ो ौ ं ँ ्`) so `क + ा → का`, `क + े → के`, or `क + ् + ष → क्ष` requires zero Shift or page flips!
- **Consonant Grid (Primary Page - 4 rows, 9–10 keys/row, large tap targets):**
  - Row 1 (क-वर्ग + च-वर्ग): `क ख ग घ ङ च छ ज झ ञ`
  - Row 2 (ट-वर्ग + त-वर्ग): `ट ठ ड ढ ण त थ द ध न`
  - Row 3 (प-वर्ग + य-वर्ग): `प फ ब भ म य र ल व`
  - Row 4 (श-वर्ग + conjuncts + halanta): `⇧` `श ष स ह क्ष त्र ज्ञ ्` `⌫`
- **All 36 Nepali letters + every vowel/matra fit on a SINGLE page** (no page-1 / page-2 alphabet juggling!). Secondary Shift layer exposes rare symbols (`ः, ऽ, ॐ, ॥, र्, ्र, श्र, द्य, द्ध, ZWJ, ZWNJ`).

### 6.2.1 Nepali - Unicode Phonetic (`nepali_unicode_phonetic` - नेपाली - युनिकोड ध्वन्यात्मक)

Added directly from early-tester community feedback, **`nepali_unicode_phonetic`** implements the widely used 30-key (11-11-8) mobile direct Devanagari keyboard derived from the **Madan Puraskar Pustakalaya (MPP) Nepali Unicode Romanized** standard (distinct from Traditional Bakaman `ब क म ा न`, Indian InScript, and English-letter Romanized transliteration `hamro -> हाम्रो`).

- **Asset Files:**
  - Character layout: [`app/src/main/assets/ime/keyboard/org.florisboard.layouts/layouts/characters/nepali_unicode_phonetic.json`](../app/src/main/assets/ime/keyboard/org.florisboard.layouts/layouts/characters/nepali_unicode_phonetic.json)
  - Popup mapping: [`app/src/main/assets/ime/keyboard/org.florisboard.localization/popupMappings/ne-unicode-phonetic.json`](../app/src/main/assets/ime/keyboard/org.florisboard.localization/popupMappings/ne-unicode-phonetic.json)
  - Modifier bar: reuses `org.florisboard.layouts:nepali_bakaman` (Akshar's standard bottom row with `?१२३`, `,`, Flag Language Switch `🇳🇵य`, Emoji, Spacebar, `।` Danda, Enter) so keyboard height stays 100% layout-invariant via `FlorisImeSizing`.
- **Dotted-Circle Display Guarantee:** Dependent vowel signs and combining marks (`◌ौ`, `◌े`, `◌ै`, `◌ृ`, `◌ु`, `◌ू`, `◌ि`, `◌ी`, `◌ो`, `◌ा`, `◌ः`, `◌ँ`, `◌ं`, `◌्`) render with `◌` (`U+25CC`) on keycaps for legibility ONLY; `TextKeyData.asString(isForDisplay = false)` emits ONLY the canonical Devanagari Unicode code point and **never** commits `U+25CC` into user text.
- **Direct Language Engine & Logical Unicode Composition:** Bound to `NepaliDevanagariProvider` (offline Nepali completions, next-word prediction, conservative spelling suggestions) and `DevanagariUnicodeComposer` in strict logical Unicode order (`supportsPreetiIkarReorder("nepali_unicode_phonetic") == false`, so enabling the Preeti helper for Bakaman never affects Unicode Phonetic). Swipe typing is suppressed via `AksharSwipeTypingPolicy.SUPPRESSED_LAYOUT_IDS` until a dedicated Devanagari swipe decoder is validated.

#### Complete Verified 60-Key Normal & Shift Mapping (`nepali_unicode_phonetic`)

**Row 1 (11 keys; top-row numeric popups `१-०` / `1-0` on keys 1-10):**

| Key # | Normal Display | Normal Codepoint | Shift Display | Shift Codepoint | Notes |
| :---: | :---: | :--- | :---: | :--- | :--- |
| 1 | `ट` | `U+091F` (`2335`) | `ठ` | `U+0920` (`2336`) | QWERTY `q/Q` |
| 2 | `◌ौ` | `U+094C` (`2380`) | `औ` | `U+0914` (`2324`) | Visual `◌` only; commits `U+094C` |
| 3 | `◌े` | `U+0947` (`2375`) | `◌ै` | `U+0948` (`2376`) | Visual `◌` only; commits `U+0947`/`U+0948` |
| 4 | `र` | `U+0930` (`2352`) | `◌ृ` | `U+0943` (`2371`) | QWERTY `r/R`; Shift commits `U+0943` |
| 5 | `त` | `U+0924` (`2340`) | `थ` | `U+0925` (`2341`) | QWERTY `t/T` |
| 6 | `य` | `U+092F` (`2351`) | `ञ` | `U+091E` (`2334`) | QWERTY `y/Y` |
| 7 | `◌ु` | `U+0941` (`2369`) | `◌ू` | `U+0942` (`2370`) | Visual `◌` only; commits `U+0941`/`U+0942` |
| 8 | `◌ि` | `U+093F` (`2367`) | `◌ी` | `U+0940` (`2368`) | Logical order (`क` + `◌ि` -> `कि`) |
| 9 | `◌ो` | `U+094B` (`2379`) | `ओ` | `U+0913` (`2323`) | Visual `◌` only; commits `U+094B` |
| 10 | `प` | `U+092A` (`2346`) | `फ` | `U+092B` (`2347`) | QWERTY `p/P` |
| 11 | `इ` | `U+0907` (`2311`) | `ई` | `U+0908` (`2312`) | Independent vowels |

**Row 2 (11 keys):**

| Key # | Normal Display | Normal Codepoint | Shift Display | Shift Codepoint | Notes |
| :---: | :---: | :--- | :---: | :--- | :--- |
| 1 | `◌ा` | `U+093E` (`2366`) | `आ` | `U+0906` (`2310`) | Visual `◌` only; commits `U+093E` |
| 2 | `स` | `U+0938` (`2360`) | `श` | `U+0936` (`2358`) | QWERTY `s/S` |
| 3 | `द` | `U+0926` (`2342`) | `ध` | `U+0927` (`2343`) | QWERTY `d/D` |
| 4 | `उ` | `U+0909` (`2313`) | `ऊ` | `U+090A` (`2314`) | Independent vowels |
| 5 | `ग` | `U+0917` (`2327`) | `घ` | `U+0918` (`2328`) | QWERTY `g/G` |
| 6 | `ह` | `U+0939` (`2361`) | `अ` | `U+0905` (`2309`) | QWERTY `h/H` |
| 7 | `ज` | `U+091C` (`2332`) | `झ` | `U+091D` (`2333`) | QWERTY `j/J` |
| 8 | `क` | `U+0915` (`2325`) | `ख` | `U+0916` (`2326`) | QWERTY `k/K` |
| 9 | `ल` | `U+0932` (`2354`) | `॥` | `U+0965` (`2405`) | Double danda on Shift |
| 10 | `ए` | `U+090F` (`2319`) | `ऐ` | `U+0910` (`2320`) | Independent vowels |
| 11 | `ॐ` | `U+0950` (`2384`) | `◌ः` | `U+0903` (`2307`) | Shift commits Visarga `U+0903` |

**Row 3 (Shift + 8 character keys + Backspace):**

| Key # | Normal Display | Normal Codepoint | Shift Display | Shift Codepoint | Notes |
| :---: | :---: | :--- | :---: | :--- | :--- |
| 1 | `ष` | `U+0937` (`2359`) | `ऋ` | `U+090B` (`2315`) | Retroflex sibilant / vocalic-r |
| 2 | `ड` | `U+0921` (`2337`) | `ढ` | `U+0922` (`2338`) | Retroflex voiced stops |
| 3 | `च` | `U+091A` (`2330`) | `छ` | `U+091B` (`2331`) | QWERTY `c/C` |
| 4 | `व` | `U+0935` (`2357`) | `◌ँ` | `U+0901` (`2305`) | Shift commits Chandrabindu `U+0901` |
| 5 | `ब` | `U+092C` (`2348`) | `भ` | `U+092D` (`2349`) | QWERTY `b/B` |
| 6 | `न` | `U+0928` (`2344`) | `ण` | `U+0923` (`2339`) | QWERTY `n/N` |
| 7 | `म` | `U+092E` (`2350`) | `◌ं` | `U+0902` (`2306`) | Shift commits Anusvara `U+0902` |
| 8 | `◌्` | `U+094D` (`2381`) | `ङ` | `U+0919` (`2329`) | Normal commits Halant `U+094D` |

### 6.3 English QWERTY (`qwerty` - Bilingual Companion)

- Standard FlorisBoard US/International QWERTY layout configured as the default secondary subtype alongside the user's chosen Nepali primary layout.
- Instant 1-tap Globe (`🌐`) or Spacebar-swipe switching between Nepali and English.
- Subtle Nepal-localized symbol popups (`$` long-press offers `रु.`, `₨`, `₹`; `.` offers `।`).

### 6.4 Nepali & English Number Pads and Symbol Layers

| Mode | Default Script Behavior | Toggle / Popups | Key Nepali Additions |
| :--- | :--- | :--- | :--- |
| `numeric` / `phone` | Respects user preference: **Devanagari (`०–९`)** or **Arabic (`0–9`)**; OTP/phone/number-password fields auto-default to ASCII `0–9` for app compatibility! | 1-tap `१२३ / 123` switch pill | `रु.`, `₨`, `।`, `-`, `+`, `.`, `,` |
| `symbols` (Page 1) | Top row `१ २ ३ ४ ५ ६ ७ ८ ९ ०` (long-press `1–0`) | `?१२३` ↔ `=\<` | `।`, `॥`, `रु.`, `₨`, `ॐ`, `ऽ`, ` - `, `…`, Nepali quotes `‘ ’ “ ”` |
| `symbols2` (Page 2) | ASCII `1–0` + math, currency, arrows, brackets | - | Explicit `ZWJ`, `ZWNJ`, `र्`, `्र`, `ृ`, `ऋ`, `ओ`, `औ`, `ः`, `ँ`, `ं`, fractions (`½ ¼ ¾`) |

> **Important Compatibility Rule for Number Fields:** Android `TYPE_CLASS_NUMBER`, `TYPE_CLASS_PHONE`, `TYPE_NUMBER_VARIATION_PASSWORD`, and OTP inputs often reject Devanagari digits `०–९`. Akshar automatically serves ASCII `0–9` on strict numeric/phone input types while allowing Devanagari numerals `०–९` freely in general text fields.

---

## 7. Automated Layout Verification & Single Source of Truth

All layout JSON files generated for FlorisBoard Android and iOS targets MUST be verified against [`specs/layouts/bakaman_mpp_traditional.json`](../specs/layouts/bakaman_mpp_traditional.json) in CI:

1. **Codepoint Integrity Test:** Every `text` field matches its declared `codepoints` and `decimal_codepoints`, and every emitted string is Unicode NFC-normalized.
2. **47-Key Physical Parity Test:** All 47 hardware keys (`normal` and `shift`) match MPP/LTK Traditional Unicode, and all 11 `preeti_variant_shift` entries match `nepali_traditional.kmn`.
3. **19-Word End-to-End Typing Test:** Simulating `mpp_physical_key_sequence` through the hardware mapper and equivalent touch sequences through the mobile 4-row layout MUST reproduce all 19 complex Nepali validation words (`संस्कृति` through `तपाईं`) byte-for-byte.
4. **No Missing Character Audit:** Every consonant (`क–ह`), independent vowel (`अ–औ, ऋ`), matra (`ा–ौ, ृ`), diacritic (`्, ं, ँ, ः`), punctuation (`।, ॥, ऽ`), and format control (`ZWJ, ZWNJ`) MUST be reachable on the 4-row mobile layout in ≤ 1 tap + optional Shift/long-press without visiting `symbols2`.
