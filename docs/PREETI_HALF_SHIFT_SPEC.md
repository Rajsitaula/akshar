# Akshar Preeti Half-Shift Keyboard Specification (`nepali_bakaman_preeti`)

Canonical machine-readable source: [`specs/layouts/preeti_half_shift.json`](../specs/layouts/preeti_half_shift.json)  
Asset generator: [`scripts/layouts/sync-preeti-layout.mjs`](../scripts/layouts/sync-preeti-layout.mjs)  
Web mirror generator: [`scripts/web/sync-keyboard-assets.mjs`](../scripts/web/sync-keyboard-assets.mjs)  
Core engine: [`PreetiHalfShiftKeyMapper.kt`](../core/nepali-linguistics/src/commonMain/kotlin/org/akshar/linguistics/PreetiHalfShiftKeyMapper.kt) + [`DevanagariUnicodeComposer.kt`](../core/nepali-linguistics/src/commonMain/kotlin/org/akshar/linguistics/DevanagariUnicodeComposer.kt)

---

## 1. Root Cause of the Previous Duplicate Bakaman / Preeti Half-Shift Layouts

Previously, **Traditional Bakaman** (`nepali_bakaman`) and **Preeti Half-Shift** (`nepali_bakaman_preeti`) looked and behaved almost identically because of five compounding defects:

1. **Identical unshifted virtual layer:** All 42 unshifted keys in `nepali_bakaman_preeti.json` were copied verbatim from `nepali_bakaman.json` (`ई`, `ण`, `ष`, `ङ`, logical `्` / `र`), so opening Preeti Half-Shift showed the exact same screen as Traditional Bakaman.
2. **Incomplete shifted layer (11 overrides only):** Only 11 shifted keys (`W, R, T, Y, S, D, G, :, Z, X, N`) produced half-consonants, while 9 essential Preeti Shift half-consonants and conjuncts (`A` ब्, `E` भ्, `H` ज्, `J` व्, `K` प्, `U` ग्, `V` ख्, `~` ञ्, `I` क्ष्, `B` द्य, `>` श्र, `|` ्र, `{` र्, `0` ण्, `i` ष्, `2` द्द, `4` द्ध, `!..)` १..०) were missing and still emitted MPP Bakaman glyphs.
3. **Missing real-time Preeti Unicode composition:** `DevanagariUnicodeComposer` lacked real-time half-consonant stem completion (`0f → ण`, `if → ष`, `If → क्ष`), post-base reph reordering (`wd{ → धर्म`, `O{ → ई`), composite vowels (`cf → आ`, `cf] → ओ`, `cf} → औ`, `P] → ऐ`, `f] → ो`, `f} → ौ`), and right-side hook (`m`) transforms (`km → फ`, `em → झ`, `pm → ऊ`, `qm → क्र`, `Qm → क्त`). Furthermore, pre-base `ि` reordering defaulted to `false` unless manually toggled in Settings.
4. **Shared popup & modifier assets:** `nepali_bakaman_preeti` reused `ne-bakaman.json` and `charactersMod/nepali_bakaman.json`, omitting traditional Preeti conjunct popups and `। / श्र` bottom-row shifting.
5. **Missing Caps Lock physical-keyboard inversion & spoken half-consonant accessibility:** Physical `CapsLock` was ignored on `nepali_bakaman_preeti`, and half-consonant keys had no spoken `"आधा क"`-style TalkBack/ARIA labels.

---

## 2. Bakaman vs Preeti Half-Shift Comparison

Both layouts share the traditional Nepali Bakaman (`ब क म ा न`) base ergonomics, while differing sharply in Shift behavior, number row, and visual-vs-logical typing rules:

| Feature | Traditional Bakaman (`nepali_bakaman`) | Preeti Half-Shift (`nepali_bakaman_preeti`) |
|---|---|---|
| **Home row base** | `ब क म ा न ज व प ि स ु` | `ब क म ा न ज व प ि स ु` |
| **Shifted consonants** | MPP classical conjuncts & vowels (`आ ङ्क ङ्ग द्द झ ो फ ट्ठ ड्ढ ऐ द्व ट्ट ठ्ठ ऊ क्क ह्म ॐ ौ द्य`) | Direct Preeti half-consonants (`ब् क् म् न् ज् व् प् स् ध् भ् च् त् थ् ग् श् ह् ख् ल् ञ्`) + `त्त`, `क्ष्`, `द्य`, `इ`, `ए`, `ऋ` |
| **Number row (`1..0`)** | Physical: `१..०` normal / letters shifted; Virtual: `ञ ज्ञ ई घ द्ध छ ट ठ ड ढ ण` | Unshifted: `ञ ज्ञ द्द घ द्ध छ ट ठ ड ढ ण्`; Shifted: `ञ् १ २ ३ ४ ५ ६ ७ ८ ९ ०` |
| **`0`, `i`, `I` keys** | Full `ण`, `ष`, `क्ष` | Half `ण्`, `ष्`, `क्ष्` -> auto-completes on `+f` (`ा`) to full `ण`, `ष`, `क्ष` (never `ण्ा`/`ष्ा`/`क्ष्ा`) |
| **Pre-base `ि` (`l`)** | Logical order (`क + ि = कि`; optional setting) | Always active visual-order Preeti (`l + s = कि`, `l + : + y = स्थि`) |
| **Reph (`र्`)** | Pre-base logical (`[` before consonant: `ध + [ + म = धर्म`) | Post-base Preeti (`{` after syllable: `w + d + { = धर्म`, `O + { = ई`) |
| **Paden (`्र`) & Halant (`्`)** | `\` = `्`, `|` = `ं` | `\` = `्`, `|` = `्र` (`k\| = प्र`, `s\| = क्र`, `b\| = द्र`, `x\| = ह्र`), `+` = `ं` |
| **Hook (`m`) & Composite vowels** | Direct vowels (`A=आ`, `J=ो`, `B=ौ`, `H=झ`, `K=फ`) | Physical `m` hook (`km=फ`, `Km=फ्`, `em=झ`, `pm=ऊ`, `qm=क्र`, `Qm=क्त`) + `cf=आ`, `cf]=ओ`, `cf}=औ`, `P]=ऐ`, `f]=ो`, `f}=ौ` |
| **Popup mapping** | `ne-bakaman.json` | Dedicated `ne-preeti.json` with all 14 legacy Alt-code conjuncts |
| **Output encoding** | Canonical NFC Nepali Unicode | Canonical NFC Nepali Unicode (zero legacy font bytes) |

---

## 3. Verified Conflict Resolutions

1. **`O` (`Shift + o`) vs `घ्`:** Independently verified against `https://nepalityping.org/nepali-keyboard-layout` and standard Preeti TTF tables: **`O` maps to `इ` (`U+0907`)** so `O` = `इ` and `O{` = `ई`, while **`#` (`Shift + 3`) maps to `३`**. `घ्` (`U+0918 U+094D`) is entered via `3 + \` (`घ + ्`) or long-press on `घ`.
2. **`m` vs `M`:** In authentic Nepali Preeti, unshifted `m` is the right-side hook modifier (`km → फ`, `Km → फ्`, `em → झ`, `Em → झ्`, `pm → ऊ`, `qm → क्र`, `Qm → क्त`) and `M` (`Shift + m`) is visarga `ः` (`U+0903`). Note that some online blogs accidentally copy Krutidev (Hindi) tables where `m = ब`; Nepali Preeti always places `ब` on `a` and `ब्` on `A`.
3. **Isolated half-consonant rendering:** All half-consonant keycaps display canonical `C + U+094D` (`क्`, `ख्`, `ग्`, ..., `क्ष्`) with matra-safe line height (`overflow: visible`) and spoken TalkBack/ARIA labels (`आधा क`, `आधा ख`, ..., `आधा क्ष`). Display-only dotted circles (`U+25CC`) appear only on standalone combining marks and are never committed to editor text.

---

## 4. Legacy Windows Alt-Codes & Platform Limitations

Legacy Preeti `Alt + 0xxx` codes are a **Windows OS numeric-keypad CP1252 injection feature**, not Unicode input. Neither Android's `InputMethodService` (Bluetooth/USB keyboards) nor web browsers (`KeyboardEvent`) reliably deliver raw Windows-1252 Alt+Numpad sequences—browsers and Android intercept `Alt+digits` for window/tab switching and system shortcuts.

Akshar never inserts legacy CP1252 Latin bytes into editors. Instead, **every** traditional Alt-code conjunct and half-consonant is natively accessible via both physical Preeti keystrokes and single long-press popups in `ne-preeti.json`:

| Character | Legacy Alt Code (Ref) | Native Preeti Keystroke | Virtual Long-Press Key | Unicode Code Points |
|---|---|---|---|---|
| `घ्` | `Alt + 0200` | `3 + \` | `घ` | `U+0918 U+094D` |
| `फ्` | `Alt + 0206` | `K + m` or `k + m + \` | `प` | `U+092B U+094D` |
| `य्` | `Alt + 0173` | `o + \` | `य` | `U+092F U+094D` |
| `द्द` | `Alt + 0204` | `2` (direct key) | `द` | `U+0926 U+094D U+0926` |
| `द्ध` | `Alt + 0165` | `4` (direct key) | `द` | `U+0926 U+094D U+0927` |
| `द्व` | `Alt + 0166` / `0229` | `b + \ + j` | `द`, `द्द`, `व` | `U+0926 U+094D U+0935` |
| `द्र` | `Alt + 0217` | `b + \|` | `द`, `द्द` | `U+0926 U+094D U+0930` |
| `क्र` | `Alt + 0216` | `s + \|` or `q + m` | `क`, `त्र` | `U+0915 U+094D U+0930` |
| `ट्ट` | `Alt + 0177` | `6 + \ + 6` | `ट` | `U+091F U+094D U+091F` |
| `ठ्ठ` | `Alt + 0178` | `7 + \ + 7` | `ठ` | `U+0920 U+094D U+0920` |
| `ड्ड` | `Alt + 0179` | `8 + \ + 8` | `ड` | `U+0921 U+094D U+0921` |
| `ढ्ढ` | `Alt + 0180` | `9 + \ + 9` | `ढ` | `U+0922 U+094D U+0922` |
| `ह्य` | `Alt + 0222` | `X + o` | `ह` | `U+0939 U+094D U+092F` |
| `ह्र` | `Alt + 0223` | `x + \|` | `ह` | `U+0939 U+094D U+0930` |
| `ङ` | `Alt + 0170` | Long-press `ञ` / `ण्` / `न` | `ञ`, `ण्`, `न`, `ृ` | `U+0919` |
| `ङ्क` | `Alt + 0205` | `ङ + \ + s` | `क` | `U+0919 U+094D U+0915` |
| `ङ्ग` | `Alt + 0203` | `ङ + \ + u` | `ग`, `म` | `U+0919 U+094D U+0917` |
