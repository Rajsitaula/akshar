# 03 · Keyboard fidelity and the shared linguistic engine

- **Scope:** what the browser keyboard must reproduce from the shipped Android app, and how the website should run the linguistic engine.
- **Source read:** commit `1fab9a182` (v0.9.0-alpha.1), branch `feat/website-interactive-revamp`, 2026-12-25. Where a document and a shipped file disagree, this spec follows the shipped file.
- **Labels:** **Measured** = run for this spec. **Read** = taken from source. **Proposal** = a design choice, not built. **Not checked** = still open.
- Speeds were measured in Node 22 on a Raspberry Pi 5 that was also doing other work. They are not phone or browser results.

## 1. Summary

1. **Six Akshar layouts.** Four are enabled by default (Bakaman, Romanized, वर्णमाला, English US). Two are add-able presets (Unicode Phonetic, Preeti half-shift). Generate the web keys from the app's JSON; do not retype them.
2. **The current TypeScript engine is not at parity.** On 390 public benchmark words, its first candidate equals the shipped rule engine's on 275 (70.5 %). Its nine "parity" tests pass because they compare against hand-written answers, never against Kotlin output.
3. **Recommendation: compile the real Kotlin core to JavaScript and retire the TypeScript port.** A trial build worked. It is 106.5 KB brotli for typing, or 120.0 KB with calendar, Preeti, correction and prediction. All 1,542 compared candidate rows were identical to the JVM build.
4. **Load in two stages.** The JS module carries the built-in lexicon and is usable at once. The full 165,474-entry dictionary (4.66 MB raw, 2.04 MB gzip) follows in a Web Worker.
5. **Use JavaScript, not Wasm, for now.** The Wasm build gave the same rows but was 313.5 KB brotli, and Wasm needs a looser Content Security Policy.
6. **Stickers, themes and Emoji Studio can all run in the browser**, with licences kept. Material You themes, system voice, insertion into other apps and keyboard installation cannot; say so plainly.

## 2. Layouts

### 2.1 Subtypes

Read from `AksharDefaultSubtypes.kt` and `AksharSubtypeDisplay.kt`.

| Id | `characters` layout | Picker name | Badge | Default | Composer | Popup map |
|---|---|---|---|---|---|---|
| 1 | `nepali_bakaman` | नेपाली - बकमान (Traditional Bakaman) | 🇳🇵 | yes, 1st | devanagari-unicode | ne-bakaman |
| 2 | `nepali_romanized` | नेपाली - Romanized (English → Nepali) | 🇺🇸→🇳🇵 | yes, 2nd | appender | ne-romanized |
| 3 | `nepali_alphabet` | नेपाली - वर्णमाला (Direct Alphabet) | 🇳🇵अ | yes, 3rd | devanagari-unicode | ne-alphabet |
| 4 | `qwerty` | flag + locale name (English US) | 🇺🇸 | yes, 4th | appender | en |
| 5 | `nepali_unicode_phonetic` | नेपाली - युनिकोड ध्वन्यात्मक (Unicode Phonetic) | 🇳🇵य | add-able | devanagari-unicode | ne-unicode-phonetic |
| 6 | `nepali_bakaman_preeti` | नेपाली - प्रीति/बकमान (Preeti Half-Shift) | 🇳🇵प | add-able | devanagari-unicode | ne-bakaman |

Accessibility labels: "नेपाली बकमान (Nepali Traditional Bakaman)", "नेपाली प्रीति बकमान (Nepali Preeti Half-Shift)", "रोमनाइज्ड नेपाली (Romanized Nepali, English to Nepali)", "नेपाली युनिकोड ध्वन्यात्मक (Nepali Unicode Phonetic)", "नेपाली वर्णमाला (Direct Nepali Alphabet)".

Preset subtitles: "ब क म ा न · Traditional Unicode Bakaman"; "hamro → हाम्रो · Type Nepali with English letters"; "Community requested · ट ◌ौ ◌े र त य · Direct Unicode"; "अ आ इ ई उ · Alphabetical Nepali keys"; "क् ख् ग् ब क · Preeti half-consonant Shift layer".

All Nepali subtypes use the `nepali` symbols, symbols2, numeric and numericAdvanced layouts, the `devanagari` number row and the currency set ₨ ₹ $ € £ ¥. The app also carries inherited FlorisBoard layouts (81 character-layout files in total). The website should show only these six.

### 2.2 Character keys (normal/Shift)

**Traditional Bakaman**: 11 + 11 + 11 + [⇧ 9 ⌫]

| Row | Keys |
|---|---|
| 1 | ञ/॥ ज्ञ/श्र ई/ओ घ/औ द्ध/ः छ/ऽ ट/्र ठ/रु ड/ड्ड ढ/रू ण/र्‍ |
| 2 | त्र/त्त ध/ड्ढ भ/ऐ च/द्व त/ट्ट थ/ठ्ठ ग/ऊ ष/क्ष य/इ उ/ए े/ै |
| 3 | ब/आ क/ङ्क म/ङ्ग ा/ँ न/द्द ज/झ व/ो प/फ ि/ी स/ट्ठ ु/ू |
| 4 | ⇧ श/क्क ह/ह्म अ/ऋ ख/ॐ द/ौ ल/द्य ङ/ृ ्/ं र/र् ⌫ |

**Preeti half-shift**: the same, except that Shift gives half-consonants on eleven keys: ध् च् त् थ् क् म् न् स् श् ह् ल्.

**वर्णमाला**: 10 + 10 + 9 + [⇧ 8 ⌫]

| Row | Keys |
|---|---|
| 1 | क/ा ख/ि ग/ी घ/ु ङ/ू च/ृ छ/े ज/ै झ/ो ञ/ौ |
| 2 | ट/अ ठ/आ ड/इ ढ/ई ण/उ त/ऊ थ/ए द/ऐ ध/ओ न/औ |
| 3 | प/ऋ फ/ं ब/ँ भ/ः म/र् य/्र र/श्र ल/ॐ व/ऽ |
| 4 | ⇧ श/द्य ष/द्व स/द्ध ह/त्त क्ष/रु त्र/रू ज्ञ/र्‍ ्/॥ ⌫ |

**Unicode Phonetic**: 11 + 11 + [⇧ 8 ⌫]

| Row | Keys |
|---|---|
| 1 | ट/ठ ◌ौ/औ ◌े/◌ै र/◌ृ त/थ य/ञ ◌ु/◌ू ◌ि/◌ी ◌ो/ओ प/फ इ/ई |
| 2 | ◌ा/आ स/श द/ध उ/ऊ ग/घ ह/अ ज/झ क/ख ल/॥ ए/ऐ ॐ/◌ः |
| 3 | ⇧ ष/ऋ ड/ढ च/छ व/◌ँ ब/भ न/ण म/◌ं ◌्/ङ ⌫ |

The dotted circle is on the keycap only and is never inserted.

**Romanized** and **English US**: 10 / 9 / [⇧ 7 ⌫] QWERTY.

### 2.3 Bottom row

As first installed: `?123` · `,` · space · `।` or `.` · [joiner] · Enter.

- **No globe key.** Language is changed with the flag button in the Smartbar. The emoji key exists in the JSON but is hidden, because `utilityKeyAction` defaults to `SWITCH_LANGUAGE`.
- **Joiner key** (Bakaman, Preeti, वर्णमाला, Phonetic): `▸|◂` inserts ZWJ (U+200D). Long press or Shift gives `◂|▸`, ZWNJ (U+200C).
- **Comma key:** `@` in e-mail fields, `/` in URL fields.
- **Space label:** "अक्षर" on Nepali layouts, "AKSHAR" on Latin ones, at 28 % opacity.

| Full stop key | Text field | E-mail / URL | Password | Main long-press item |
|---|---|---|---|---|
| Bakaman, Preeti, वर्णमाला, Phonetic | `।` | `।` | `।` | `॥`; in URL fields `.np` |
| Romanized | `।` | `.` | `.` | `.` in text, `।` in password, `.np` in URL |
| English | `.` | `.` | `.` | `,` in text, `.com` in URL |

### 2.4 Symbols and numbers

| Page | Rows |
|---|---|
| Symbols (नेपाली) | `१ २ ३ ४ ५ ६ ७ ८ ९ ०` / `@ # ₨ % & - + ( ) /` / `=\<` `। * " ' : ; ! ?` ⌫ / `ABC` `,` `12 34` space `.` ↵ |
| Symbols 2 (नेपाली) | ``~ ` \| • √ π ÷ × ॐ ऽ`` / `₹ $ € £ ^ ° = { } \` / `?123` `॥ ZWJ ZWNJ _ © ✓ [ ]` ⌫ / `ABC` `<` 123 space `>` ↵ |
| Numeric | `१ २ ३ -` / `४ ५ ६ space` / `७ ८ ९ ⌫` / `, ० . ↵`, ASCII digits on long press |

The number row is off by default. Digits are reached by long press: on Bakaman from ज्ञ to ण, and on the first ten keys of row 1 on the other Nepali layouts. Appendix A has every popup.

### 2.5 Shift, long press and gestures

- Shift: one tap for one letter, double tap for caps lock (icon turns the theme's `secondary` colour).
- Long press opens after 300 ms. The main popup comes first, then symbol hint, number hint, and the rest.
- Swipe on keys: up = Shift, down = hide keyboard, left/right = next/previous language. Slide on space = move cursor; long press on space = Android's keyboard picker (not possible on the web). Slide left on ⌫ = precise delete.
- Glide typing is on by default, but only for English and Romanized.

### 2.6 How the app builds a page

`LayoutManager.mergeLayouts`: optional number row first; the last character row is spliced into the modifier row between ⇧ and ⌫; the bottom row is appended. A layout's own `modifier` overrides the default one. Port this rule once and feed it the app's JSON.

### 2.7 Documentation that does not match the app

`docs/NEPALI_LAYOUTS.md` (§3.2, §5.2) shows १–० on Bakaman's Shift row and a language key in the bottom row. The shipped JSON has neither. Use the JSON, and correct that document separately.

`website/src/lib/nepaliUnicodePhonetic.ts` was compared with the shipped JSON by script: 30 keys, 60 faces, **0 mismatches** (measured). It should still be generated, so that it stays that way.

## 3. Typing rules

### 3.1 Devanagari composition

From `DevanagariUnicodeComposer`. The call is `compose(textBefore, insert, preetiReorder)`, and it returns how many characters to delete and what to insert. It keeps no state and reads the last 8 characters.

| Case | Rule |
|---|---|
| Storage order | Always logical Unicode order. There are no dead keys. |
| Conjunct | consonant + `्` + consonant |
| Reph | `र्` typed **before** the consonant |
| Rakar | `्र` typed after the consonant; after an existing virama only `र` is added |
| Eyelash ra | `र्‍` = U+0930 U+094D U+200D |
| Double virama | the second one is dropped |
| Mark order | nukta, then virama or matra, then ँ ं ः, then Vedic marks |
| Nukta letters | U+0958–095F are decomposed; U+0929, 0931 and 0934 are composed |
| Preeti ikar order | optional, off by default, only on the two Bakaman layouts: `ि`+`स` = `सि`; `सि`+`्` = `स्ि`; then +`त` = `स्ति` |

### 3.2 Backspace

From `DevanagariDeletionEngine`: one code unit for Devanagari; two for virama + ZWJ/ZWNJ; two for a pending Preeti ikar. For other scripts it returns `null` and the platform deletes one grapheme (`Intl.Segmenter` on the web).

### 3.3 Full stop

From `NepaliFullStopSession.kt`. It lives in `app/`, not `core/`, so it is the one typing rule that needs porting or moving into the core.

- `।` in prose. `.` in non-prose fields, after an ASCII digit or `.`, and after technical text (`x@y`, `://`, `_`, `www`, `x.y`).
- A quick second tap swaps `।` and `.` once. Repeated periods continue as an ellipsis.
- `।` is repaired to `.` when the next character shows it was a decimal or a domain.
- Double space inserts `। ` on Nepali layouts and `. ` on others.

### 3.4 Romanized typing

- Letters stay Latin while composing. The first candidate is committed on space when it is marked auto-commit.
- Addresses, e-mails, `@handles`, `#tags` and anything with a digit or `_` are left alone. Letters are read the same in every
  case pattern (`sathi`, `SATHI`, `saTHI`), and the row keeps the letters as they were typed.
- English words lead when they have no explicit Nepali reading: `meeting` stays Latin, `ram` gives राम.
- Number words offer digits lower in the row: `pachas` → पचास … ५०.
- `x` is छ by default and क्ष in known Sanskrit contexts.

## 4. Look and behaviour

### 4.1 Geometry

Use a container unit, not the viewport: `u = keyboard width / 10`.

| Item | Value |
|---|---|
| Letter key | 1.0 u; 11-key rows shrink to fit |
| ⇧ ⌫ `?123` `ABC` `=\<` ↵ | 1.56 u |
| Space | takes what is left |
| Keyboard height, portrait phone | 0.325 × baseline screen **height**, limited to 0.16–0.56 |
| Other forms | phone landscape 0.5875; tablet portrait 0.275; tablet landscape and desktop 0.4375 |
| Row height | height ÷ rows, at most 1.12 × the four-row height |
| Example, 395 × 875 dp | 284 dp of keys: 71 dp per row with 4 rows, 57 dp with 5 |
| Key margins, portrait | 2 dp horizontal, 5 dp vertical; the vertical one is scaled by 0.65–1.0 when rows are compressed |
| Smartbar | 0.753 × default row height |
| Popup | 1.1 × key width, 2.5 × key height (portrait) |
| Type | key 22 sp, space 12 sp, `?123` 18 sp, hint 12 sp monospace top right, popup 22 sp, candidate 15 sp |
| Shape | 8 dp radius, 2 dp shadow |

Total height is the same for every layout, so changing language must not move the page. Rows narrower than the keyboard are centred, and the end keys' touch areas extend to the edge.

### 4.2 Smartbar

`[› toggle] [candidates or actions] [microphone] [flag]`

- **Flag:** tap = next language, long press = language list.
- **Candidates:** scrolling chips 44–148 dp wide, thin separators. The auto-commit chip is bold, with a 1 dp primary border and the typed Latin beneath. The Latin original is shown in “ ”. After an auto-commit, a leading chip offers undo.
- **Actions in order:** Patro/Nepali tools, Emoji, Text editing, Clipboard, Handwriting, Undo, Redo, Settings, Floating, Resize, One-handed, Autocorrect, Incognito, arrows, clear clip, Copy, Cut, Paste, Select all, Language, Forward delete, Hide. What does not fit goes behind ⋯.
- **Text selected:** Sticker, Style, Translate, Convert.

On the web, show only actions that work there. Leave out Floating, Resize, One-handed and Hide rather than drawing dead buttons.

### 4.3 Themes

Sixteen stylesheet themes plus six Material You themes. By default the app follows the system: **Parchment** by day, **Himalayan** by night.

| Group | Themes | Web |
|---|---|---|
| Akshar, plain | Parchment, Himalayan, Rhododendron, AMOLED | yes |
| Akshar, with picture | Everest, Chandra-Surya, Jhanda, Rastriya, Dhaka Topi, Daura | yes; six 1080 × 720 PNG files, 132 KB together |
| Akshar Day/Night/Pure Night, each with a borderless form | 6 | yes |
| Material You | 6 | **no**: colours come from the phone's wallpaper |

Exact colours are in Appendix B. Generate CSS variables from the stylesheets. Colours in the stylesheets are already CSS order (`#RRGGBBAA`), but Android **drawables** are `#AARRGGBB`.

Roles: pressed key = `surface-variant`; Enter = `primary`, pressed `primary-variant`; auto-commit chip = `auto-commit-surface`. The six green themes have no auto-commit colours.

### 4.4 Tools

| Tool | In the app | On the website |
|---|---|---|
| BS calendar and date | BS 1970–2100; conversion, month grid, Saturday and Sunday in red | **Full.** Included in the Kotlin module. Checked: 2026-12-25 = 2083-09-10 |
| Holidays | `data/holidays` holds official gazette data for BS 2080–2083, but no code reference to it was found in the app | May be shown on the site; do not present it as an app feature |
| Snippets | 67 phrases in 5 groups, with Romanized search | **Full**, from the Kotlin module |
| Numerals, Preeti ↔ Unicode | Yes | **Full**, from the Kotlin module |
| Stylish text | 8 Latin styles, with a screen-reader warning | **Full**; small port, keep the warning |
| Phrase translation | Offline phrase list, not general translation | Demo possible; describe it as a phrase list |
| Clipboard history | **Off by default**; 20 items, pins | Page-local demo only. Never read the visitor's real clipboard without a click |
| Handwriting | Template matching, experimental | Possible later; canvas and port needed |
| Emoji | 9 groups + recent; Nepali search | **Full**; 71 KB gzip of data plus 50 KB (raw) Nepali search terms |
| Voice | Shrota on-device (Offline Complete, Full); Android speech (Full only) | Explain, do not imitate |
| Date home-screen widget, keyboard installation, use in other apps | Android | Show pictures and say "Android only" |

## 5. Stickers and Emoji Studio

### 5.1 Inventory

| Set | Count | Source | Licence |
|---|---|---|---|
| Nepali characters | 24 | `app/src/main/res/drawable/akshar_sticker_*.xml` | Apache-2.0, original |
| Momo Couple | 12 stickers × 2 frames = 24 files; 2.4 s loop | same folder | Apache-2.0, original |
| Art text | 116 texts × 6 designs × 10 palettes, no image files | `NepaliArtTextStickers.kt` + 3 fonts | code Apache-2.0; fonts OFL-1.1 |
| Emoji Studio parts | 969 emoji, 6,679 paths, 7 blend styles | `app/src/main/assets/ime/emojistudio/`, 19 files, 1.80 MB | MIT (Microsoft Fluent Emoji Flat) |

Art-text groups: greetings 20, hype 18, reactions 30, banter 32, love/food 16. Fonts: Kalam Bold 461 KB, Rozha One 323 KB, Yatra One 276 KB; make WOFF2 subsets and ship the OFL text.

`docs/ASSET_PROVENANCE.json` speaks of 24 character drawables, but there are 48 files on disk. That record needs correcting.

### 5.2 Web delivery

- **Vector stickers:** all 48 files converted to SVG by script (measured): 223 KB raw, 40.7 KB gzip as one file. They use only paths. **The result has not been looked at in a browser.**
- **Animation:** move and swap the two frames with CSS or canvas, using the formulas in `NepaliStickerRenderer.kt`. Stop it when `prefers-reduced-motion` is set.
- **Art text:** draw on canvas or SVG with the three fonts.
- **Export:** PNG download works. Sending into another app is Android-only.

### 5.3 Emoji Studio

Blending is feasible in the browser: the pack is path data and the composer is about 1,400 lines of plain Kotlin geometry. Load the index (31 KB gzip) when the tab opens, then only the shards of the chosen emoji (16 shards, 11–146 KB raw). Total if everything is loaded: 649 KB gzip. Ship `LICENSE-FLUENT-EMOJI.txt`. The app marks the feature experimental and its document says it has not been run on a phone, so label it the same way.

## 6. Engine: where the website stands now

### 6.1 Measured drift

"App rule engine" is the shipped Kotlin code with the shipped dictionary, aliases, English list and `ARCHITECTURE_A` setting, without the neural model.

| Public set | n | TypeScript now | Kotlin, built-in lexicon only | App rule engine |
|---|---:|---:|---:|---:|
| Seed words, top 1 | 120 | 79.2 % | 95.8 % | 99.2 % |
| Seed words, top 3 | 120 | 87.5 % | 98.3 % | 100 % |
| v2 words, top 1 | 270 | 73.0 % | 97.0 % | 99.6 % |
| v2 words, top 3 | 270 | 81.1 % | 99.3 % | 99.6 % |
| Seed sentences, exact | 30 | 16 | 29 | 30 |
| v2 sentences, exact | 65 | 24 | 63 | 64 |

Same first candidate, TypeScript against app: 91/120 and 184/270. Identical candidate row: 41 of 390.

**Read these with care.** The Kotlin engine was developed with these sets in view, the seed set still awaits a linguist's review, and v2 is not human-verified. They show how far the two engines are apart, not how accurate Akshar is for real users. The held-out v3 set was deliberately not used.

Examples:

| Typed | Website | App |
|---|---|---|
| bato | बाट | बाटो |
| himal | हिमल | हिमाल |
| tarkari | तर्करी | तरकारी |
| paisa | पैस | पैसा |
| gaun | गएँ | गाउँ |
| dashain | दशैन | दसैं |
| kathmandu | काठमाडौँ | काठमाडौं |

`parity.test.ts` passes 9 of 9, but 2 of its 49 simple word pairs (`kathmandu`, `sikxa`) expect an answer the app does not put first.

### 6.2 Why they differ

| Area | TypeScript port (last changed 2026-12-19) | Kotlin core (v0.9.0-alpha.1) |
|---|---|---|
| Lexicon | 364 entry lines, 78 pairs, about 200 English words | 165,474 entries, 489 pairs, 488 aliases, 58,000-word English list |
| Word status | none | tiers, offensive and variant flags, eligibility per feature |
| Lattice | beam 44; no nasal vowel units; fixed `x` weights | beam 48; `aaun/aun/aen/ain`, more vowel pairs, Sanskrit `x` and `jn` contexts, plural हरू |
| Ranking | base formula only | phonetic fidelity, aspiration and variant penalties, short-form and bound-stem rules |
| Architecture A | absent | chat spellings, direct aliases, spelling snap, compound split, wider morphology |
| Morphology | short suffix and stem tables | rule engine, form generation and recognition |
| Context | one previous word, pairs only | two words, trigrams, phrases, previous-word kind, `ma` → म/मा rule, optional language model |
| Numbers, correction, next word, personalization | absent | present |
| Neural model | absent | TransliterationLM v8 compact, on by default |
| Source size | 5 files, 66 KB | 87 files, 1.30 MB |

Copying this by hand is not a one-time job: the 15 newest commits to the core, merges included, are all dated 2026-12-25.

## 7. Engine: the decision

### 7.1 Trial build

**Measured** with Kotlin 2.3.20 from the unmodified core, except that one `@Volatile` annotation was removed. The bare compiler rejects that annotation outside a multiplatform build. A Gradle build should not need the change, but **Gradle was not tried**.

| | TypeScript now | **Kotlin/JS** | Kotlin/Wasm |
|---|---:|---:|---:|
| Minified | 50.3 KB | 467.3 KB | 1,418 KB, not run through Binaryen |
| gzip | 13.4 KB | 130.4 KB | 415.7 KB |
| brotli | not measured | **106.5 KB** | 313.5 KB |
| With calendar, Preeti, correction, prediction, snippets | n/a | 526.9 KB; **120.0 KB brotli** | not built |
| First use, built-in lexicon | 40 ms | 283 ms | 506 ms |
| Load full dictionaries | n/a | 794 ms | 1,507 ms (base64 input) |
| Per word, full dictionary, median / p95 | 0.24–0.34 / 0.63–1.31 ms, small lexicon | 3.2–3.7 / 6.8–9.9 ms | 2.4–2.6 / 8.4–9.4 ms |
| Matches | 275/390 first candidates | **1,542/1,542 rows equal to the JVM** | 390/390 rows equal to JS |

The JVM check used 514 words, each with no previous word, after मेरो and after घर, eight candidates each. All 8 composition vectors also passed. Another compiler was running during the Wasm test, so its times are not a clean comparison with JS.

### 7.2 Comparison

| | Kotlin → JS | Maintained TypeScript port |
|---|---|---|
| Correctness | same source as the app | must be re-proved after every core change |
| First download | 106–120 KB | about 13 KB now; would grow with real coverage |
| Work | build target, a facade, a worker | port and keep up with 28,384 lines |
| Debugging | generated code, source maps | easier |
| Risk | Kotlin toolchain in CI; BigInt output | silent drift, which has already happened |

**Decision: Kotlin → JS.** The extra ~100 KB buys real parity, and it need not block the page: load it when the visitor focuses the keyboard. Write TypeScript only for browser matters: layout, touch, themes and the worker client.

**Why not Wasm:** three times the download, no demonstrated speed gain, and `script-src` would need `'wasm-unsafe-eval'`. The JS output contains no `eval` or `new Function`, so it fits the current policy. Revisit if phone tests show a CPU problem.

### 7.3 Build (proposal)

```kotlin
// core/nepali-linguistics/build.gradle.kts — only when -Pakshar.web=true,
// so Android, iOS and F-Droid builds never see the Node toolchain.
if (providers.gradleProperty("akshar.web").orNull == "true") {
    js {
        nodejs()               // runs commonTest on JavaScript
        useEsModules()
        binaries.library()
        generateTypeScriptDefinitions()
        compilerOptions { target.set("es2015") }
    }
}
```

- Add a thin `@JsExport` facade in `jsMain`. Return plain objects; do not expose core classes.
- The trial also used `-Xir-minimized-member-names` and `-Xes-long-as-bigint`, then esbuild.
- Move `NepaliFullStopSession` into the core so both platforms share it.

**Delivery.** The website's Docker build sees only `website/` and has no JDK. So commit the generated module:

```
website/src/lib/engine/generated/
  akshar-core.mjs   akshar-core.d.ts   akshar-core.manifest.json
website/static/engine/akshar_ne_v1.<sha8>.akd.gz  aliases, English list, licences
```

The manifest records the source commit, a hash of `commonMain`, the Kotlin version, file hashes and `engineVersion`. Use that value for the Lab's `engineVersion` field. CI rebuilds the module when `core/**` changes and fails if the committed copy is out of date. `website-publish.yml` already runs on `core/**`.

### 7.4 Loading

| Stage | When | Download | Result |
|---|---|---|---|
| 0 | page load | layout and theme data, small | keyboard visible; direct Devanagari keys can be drawn |
| 1 | keyboard near view or focused | 107–120 KB brotli | composition, tools, Romanized with built-in lexicon |
| 2 | after stage 1, in idle time | 2.04 MB dictionary + 207 KB English + 3 KB aliases, gzip | same rule row as the app |
| 3, later | only on request | about 1.8 MB brotli runtime + 5.4 MB gzip model | neural ranking |

- Run the engine in a **Web Worker**. Number each request and drop stale answers.
- Compose Devanagari on the main thread; a key must appear without waiting for the worker.
- Skip stage 2 when `navigator.connection.saveData` is set. Offer it as a button.
- Fetch the gzip file and unpack it with `DecompressionStream`; the loader already verifies the dictionary's checksum. Cache by hashed name.
- Doc 04 forbids `fetch` in engine modules. Put the loader in one separate module that allows only same-origin `/engine/` files, and exempt that module by name.

Targets to test on a real low-end Android phone (**proposal**, nothing measured there yet): key echo under 50 ms; candidates p95 under 60 ms; no main-thread task over 50 ms while the dictionary loads.

### 7.5 Neural model

The app has the neural model **on by default**, so its final row can differ from the rule row. Until stage 3 exists, say on the page: *"This demo runs Akshar's own rule engine and dictionary. The Android app can also re-rank words with an on-device neural model."*

Stage 3 is more than a download. The core's model interface is synchronous, while ONNX Runtime Web answers through promises, so the beam search needs an asynchronous path. The model is MIT (Nikit Hamal); keep its licence file. Its upstream training data is unspecified, and the licensing record says so.

### 7.6 Golden vectors (proposal)

Location: `core/nepali-linguistics/testvectors/v1/*.jsonl` with a manifest of hashes. A JVM task writes them; the web tests only read them.

```json
{"id":"rom-0001","op":"romanized","profile":"full","input":"bato","previous":null,"max":8,
 "expect":[{"text":"बाटो","auto":true,"verbatim":false}]}
```

| File | Content | Start from |
|---|---|---|
| `romanized` | whole rows, `builtin` and `full`, with context | the 514-word export used here |
| `compose`, `delete` | step-by-step edits | `unicode_composition.jsonl`, core tests |
| `full_stop` | field type + key sequence | `NepaliFullStopSession` tests |
| `layout` | merged pages for six layouts, each Shift state and field type | shipped JSON |
| `calendar`, `preeti`, `numbers` | conversions | core tests |

Checks in CI:

1. Kotlin's own tests on JVM **and** JS.
2. JVM-written vectors against the committed JS module: 100 % equal rows.
3. The layout generator run again leaves no difference.
4. A small browser run in Chromium, Firefox and WebKit.

Golden vectors prove that two builds are **the same**. Accuracy benchmarks are separate. Do not tune on `v3_heldout`, and never export anything from the private corpus.

### 7.7 Licences for web delivery

| Item | Terms | Duty |
|---|---|---|
| Kotlin core | Apache-2.0 | notice |
| Nepali dictionary | no single licence: LGPL-2.1-only, CC BY 4.0, CC BY 3.0, CC BY 2.0 FR, CC0, Apache-2.0, MIT parts | serve the LGPL text and `PROVENANCE.json`; attribution on `/licenses` |
| English list | SCOWL, permissive | notice |
| Layout JSON | Apache-2.0 repository files | notice |
| Fluent Emoji parts, neural model | MIT | licence files |
| Fonts | OFL-1.1 | licence files |

Use only the default dictionary in the repository. Its records state that the quarantined Academy lists are not in it.

## 8. Build order

1. **Data generators** for layouts, popups and themes from the app's files. Delete hand-written copies.
2. **Kotlin/JS target**, facade, manifest and vectors, behind the Gradle property.
3. **Worker** with stages 1 and 2, then remove `lattice.ts`, `lexicon.ts`, `morphology.ts`, `phonetics.ts` and `transliterator.ts`, and replace `parity.test.ts`.
4. **Keyboard UI:** one component that draws a merged page; six layouts; popups; Smartbar; field types.
5. **Tools:** calendar, snippets, Preeti, numerals, style, emoji.
6. **Stickers, then Emoji Studio.**
7. **Neural model**, only if phone tests support it.

Accept a layout when its merged page equals the golden page in every Shift state, and an accessible name exists for each key. Do not steal hardware keys or open the phone's own keyboard over the demo (`inputmode="none"` while it is active). Offer physical-keyboard mapping through the core's `NepaliHardwareKeyMapper`.

## 9. Words the website may use

| Say | Do not say |
|---|---|
| "Same rule engine and dictionary as the app" (after stage 2 and passing vectors) | "Same results as the app" while the neural model is missing |
| "Runs in your browser; typing is not uploaded" | "Works offline", unless a service worker is built and tested |
| "Voice typing: Offline Complete and Full editions on Android" | anything that suggests voice works in this demo |
| "Emoji Studio (experimental)" | "All Android features in your browser" |

Until step 3 is done, the current page should not call its engine the app's engine.

## 10. Not checked

- Any real browser or phone; all runtime figures are Node on a Raspberry Pi 5.
- A Gradle build of the JS target, Kotlin's tests on JS, and whether the output is byte-for-byte repeatable.
- Row equality for personalization, correction, prediction and the language model.
- The look of converted stickers and generated themes.
- Accuracy for real users.

## Appendix A. Layout and popup dump

Made by script from the shipped JSON. Key format: `normal/shift‹popups›`. `*` marks the main popup. `~left`, `~right` and `~enter` are the comma, full stop and Enter positions. ZWJ and ZWNJ are written as words.

```text
### characters/nepali_bakaman.json
11 ञ/॥ | ज्ञ/श्र | ई/ओ | घ/औ | द्ध/ः | छ/ऽ | ट/्र | ठ/रु | ड/ड्ड | ढ/रू | ण/र्‍
11 त्र/त्त | ध/ड्ढ | भ/ऐ | च/द्व | त/ट्ट | थ/ठ्ठ | ग/ऊ | ष/क्ष | य/इ | उ/ए | े/ै
11 ब/आ | क/ङ्क | म/ङ्ग | ा/ँ | न/द्द | ज/झ | व/ो | प/फ | ि/ी | स/ट्ठ | ु/ू
9 श/क्क | ह/ह्म | अ/ऋ | ख/ॐ | द/ौ | ल/द्य | ङ/ृ | ्/ं | र/र्
### characters/nepali_bakaman_preeti.json
11 ञ/॥ | ज्ञ/श्र | ई/ओ | घ/औ | द्ध/ः | छ/ऽ | ट/्र | ठ/रु | ड/ड्ड | ढ/रू | ण/र्‍
11 त्र/त्त | ध/ध् | भ/ऐ | च/च् | त/त् | थ/थ् | ग/ऊ | ष/क्ष | य/इ | उ/ए | े/ै
11 ब/आ | क/क् | म/म् | ा/ँ | न/न् | ज/झ | व/ो | प/फ | ि/ी | स/स् | ु/ू
9 श/श् | ह/ह् | अ/ऋ | ख/ॐ | द/ौ | ल/ल् | ङ/ृ | ्/ं | र/र्
### characters/nepali_alphabet.json
10 क/ा | ख/ि | ग/ी | घ/ु | ङ/ू | च/ृ | छ/े | ज/ै | झ/ो | ञ/ौ
10 ट/अ | ठ/आ | ड/इ | ढ/ई | ण/उ | त/ऊ | थ/ए | द/ऐ | ध/ओ | न/औ
9 प/ऋ | फ/ं | ब/ँ | भ/ः | म/र् | य/्र | र/श्र | ल/ॐ | व/ऽ
8 श/द्य | ष/द्व | स/द्ध | ह/त्त | क्ष/रु | त्र/रू | ज्ञ/र्‍ | ्/॥
### characters/nepali_romanized.json
10 q/Q | w/W | e/E | r/R | t/T | y/Y | u/U | i/I | o/O | p/P
9 a/A | s/S | d/D | f/F | g/G | h/H | j/J | k/K | l/L
7 z/Z | x/X | c/C | v/V | b/B | n/N | m/M
### characters/nepali_unicode_phonetic.json
11 ट/ठ | ◌ौ/औ | ◌े/◌ै | र/◌ृ | त/थ | य/ञ | ◌ु/◌ू | ◌ि/◌ी | ◌ो/ओ | प/फ | इ/ई
11 ◌ा/आ | स/श | द/ध | उ/ऊ | ग/घ | ह/अ | ज/झ | क/ख | ल/॥ | ए/ऐ | ॐ/◌ः
8 ष/ऋ | ड/ढ | च/छ | व/◌ँ | ब/भ | न/ण | म/◌ं | ◌्/ङ
### characters/qwerty.json
10 q | w | e | r | t | y | u | i | o | p
9 a | s | d | f | g | h | j | k | l
7 z | x | c | v | b | n | m
### numericRow/devanagari.json
10 १‹1* ₁ ⅐ ⅛ ⅑ ⅒ ⅟ ¹ ½ ⅓ ¼ ⅕ ⅙› | २‹2* ₂ ² ⅔ ⅖› | ३‹3* ¾ ⅗ ⅜ ₃ ³› | ४‹4* ₄ ⁴ ⅘› | ५‹5* ⅚ ₅ ⁵ ⅝› | ६‹6* ₆ ⁶› | ७‹7* ⅞ ₇ ⁷› | ८‹8* ₈ ⁸› | ९‹9* ₉ ⁹› | ०‹0* ∅ ⁿ ⁰ ↉ ₀›
### numericRow/western_arabic.json
10 1‹¹* ₁ ⅐ ⅛ ⅑ ⅒ ⅟ ½ ⅓ ¼ ⅕ ⅙›/ | 2‹²* ₂ ⅔ ⅖›/ | 3‹³* ⅜ ₃ ¾ ⅗›/ | 4‹⁴* ₄ ⅘›/ | 5‹⁵* ₅ ⅚ ⅝›/ | 6‹⁶* ₆›/ | 7‹⁷* ₇ ⅞›/ | 8‹⁸* ₈›/ | 9‹⁹* ₉›/ | 0‹⁰* ∅ ⁿ ↉ ₀›/
### numeric/nepali.json
4 १‹1*› | २‹2*› | ३‹3*› | -
4 ४‹4*› | ५‹5*› | ६‹6*› | space
4 ७‹7*› | ८‹8*› | ९‹9*› | delete
4 , | ०‹0* +› | .‹।*› | enter
### numeric/western_arabic.json
4 1 | 2 | 3 | -
4 4 | 5 | 6 | space
4 7 | 8 | 9 | delete
4 , | 0‹+*› | . | enter
### numericAdvanced/nepali.json
5 +‹- * / × ÷› | १‹1*› | २‹2*› | ३‹3*› | %‹‰* ( )›
5 ₨‹₹* रु. $ ( [ {› | ४‹4*› | ५‹5*› | ६‹6*› | space
5 ।‹॥* ) ] }› | ७‹7*› | ८‹8*› | ९‹9*› | delete
7 view_characters | , | view_symbols | ०‹0*› | =‹- * /› | .‹।*› | enter
### numericAdvanced/western_arabic.json
5 +‹- * /› | 1 | 2 | 3 | %
5 (‹[ {› | 4 | 5 | 6 | space
5 )‹] }› | 7 | 8 | 9 | delete
7 view_characters | , | view_symbols | 0 | = | . | enter
### symbols/nepali.json
10 @ | #‹№*› | currency_slot_1‹currency_slot_2* रु. currency_slot_6 currency_slot_3 currency_slot_4 currency_slot_5› | %‹‰* ℅› | & | -‹_* ⁻ — – ·› | +‹±* ⁺› | (‹<* [ {› | )‹>* ] }› | /‹\*›
8 ।‹॥* … —› | *‹†* ★ ‡› | "‹”* „ “ « »› | '‹’* ‚ ‘ ‹ ›› | :‹⋮* ः› | ;‹ऽ*› | !‹¡*› | ?‹¿* ‽›
### symbols/western.json
10 @ | #‹№*› | currency_slot_1‹currency_slot_2* currency_slot_6 currency_slot_3 currency_slot_4 currency_slot_5› | %‹‰* ℅› | & | -‹_* ⁻ — – ·› | +‹±* ⁺› | (‹<* [ {› | )‹>* ] }› | /
7 *‹†* ★ ‡› | "‹”* „ “ « »› | '‹’* ‚ ‘ ‹ ›› | :‹⋮*› | ; | !‹¡*› | ?‹¿* ‽›
### symbols2/nepali.json
10 ~ | ` | | | •‹♪* ♣ ♠ ♥ ♦› | √ | π‹Π* ω α β Ω μ› | ÷ | × | ॐ‹॥* । ॰› | ऽ‹¶* § ∆›
10 currency_slot_2 | currency_slot_3 | currency_slot_4 | currency_slot_5 | ^‹↑* ← ↓ →› | °‹′* ″› | =‹≠* ∞ ≈› | {‹(*› | }‹)*› | \
8 ॥‹।*› | ZWJ | ZWNJ | _ | ©‹®* ™› | ✓ | [ | ]
### symbols2/western.json
10 ~ | ` | | | •‹♪* ♣ ♠ ♥ ♦› | √ | π‹Π* ω α β Ω μ› | ÷ | × | ¶‹§*› | ∆
10 currency_slot_5 | currency_slot_4 | currency_slot_3 | currency_slot_2 | ^‹↑* ← ↓ →› | °‹′* ″› | =‹≠* ∞ ≈› | {‹(*› | }‹)*› | \
7 _ | © | ® | ™ | ✓ | [ | ]
###popup default
-- all
   ~enter → ‹ime_ui_mode_media* compact_layout_to_right ime_ui_mode_clipboard›
   ~left → ‹ime_ui_mode_media* compact_layout_to_left settings›
###popup ne-bakaman
-- all
   ञ → ‹॥* ङ ZWJ ZWNJ›
   ज्ञ → ‹१* 1 श्र›
   ई → ‹२* 2 इ ओ›
   घ → ‹३* 3 औ›
   द्ध → ‹४* 4 द्य द्व ः›
   छ → ‹५* 5 ऽ›
   ट → ‹६* 6 ट्ट ट्ठ›
   ठ → ‹७* 7 ठ्ठ›
   ड → ‹८* 8 ड्ड ड्ढ›
   ढ → ‹९* 9›
   ण → ‹०* 0 ङ›
   त्र → ‹त्त* ्र›
   ध → ‹ड्ढ* ध्›
   भ → ‹ऐ* भ्›
   च → ‹द्व* च्›
   त → ‹ट्ट* त् त्त›
   थ → ‹ठ्ठ* थ्›
   ग → ‹ऊ* ग्›
   ष → ‹क्ष* ष्›
   य → ‹इ* ई य्›
   उ → ‹ए* ऊ ऐ ओ औ›
   े → ‹ै* ो ौ ृ र्›
   ब → ‹आ* ब्›
   क → ‹ङ्क* क् क्क क्ष›
   म → ‹ङ्ग* म्›
   ा → ‹ँ* ं ः›
   न → ‹द्द* न् ङ ञ›
   ज → ‹झ* ज्ञ ज्›
   व → ‹ो* ौ ओ औ व्›
   प → ‹फ* प्›
   ि → ‹ी* ृ›
   स → ‹ट्ठ* स्›
   ु → ‹ू* ृ›
   श → ‹श्र* क्क श्›
   ह → ‹ह्म* ह्›
   अ → ‹ओ* औ आ ऋ›
   ख → ‹ॐ* ख्›
   द → ‹ौ* द्य द्व द्ध द्द›
   ल → ‹द्य* ल्›
   ङ → ‹ृ* ः ऽ ड्ड ओ औ›
   ् → ‹ं* ँ ः र् ्र ZWJ ZWNJ›
   र → ‹र्* ्र रु रू र्‍ ऱ् श्र›
   , → ‹ऽ* ; : - ? !›
   ~right → ‹॥* . , श्र ? ! — … ZWJ ZWNJ›
-- uri
   ~right → ‹.np* .com.np .gov.np .edu.np .org.np .com .org .net›
###popup ne-romanized
-- all
   q → ‹१* 1›
   w → ‹२* 2›
   e → ‹३* 3 ए ऐ े ै›
   r → ‹४* 4 ऋ र् ्र र्‍ रु रू›
   t → ‹५* 5 ट ठ त्र›
   y → ‹६* 6›
   u → ‹७* 7 उ ऊ ु ू›
   i → ‹८* 8 इ ई ि ी›
   o → ‹९* 9 ओ औ ॐ›
   p → ‹०* 0›
   a → ‹आ* अ ा ँ›
   s → ‹श* ष श्र›
   d → ‹ड* ढ द्य द्व›
   g → ‹ज्ञ* घ›
   h → ‹ः* ् ZWJ ZWNJ›
   k → ‹क्ष* ख›
   n → ‹ण* ङ ञ ं ँ›
   m → ‹ं* ँ›
   ~right → ‹॥* , ? ! र् ्र र्‍ ZWJ ZWNJ ऽ ॐ ₨ — …›
-- uri
   ~right → ‹.np* .com.np .gov.np .edu.np .org.np .com .org .net›
###popup ne-alphabet
-- all
   क → ‹१* 1 क् क्क क्ष›
   ख → ‹२* 2 ख्›
   ग → ‹३* 3 ग्›
   घ → ‹४* 4 घ्›
   ङ → ‹५* 5 ङ्क ङ्ग›
   च → ‹६* 6 च्›
   छ → ‹७* 7›
   ज → ‹८* 8 ज् ज्ञ›
   झ → ‹९* 9›
   ञ → ‹०* 0 ञ्›
   ट → ‹ट्ट* ट्ठ›
   ठ → ‹ठ्ठ*›
   ड → ‹ड्ड* ड्ढ›
   त → ‹त्* त्त त्र›
   थ → ‹थ्*›
   द → ‹द्य* द्व द्ध द्द›
   ध → ‹ध्*›
   न → ‹न्* ं ँ›
   प → ‹प्*›
   ब → ‹ब्*›
   भ → ‹भ्*›
   म → ‹म्*›
   य → ‹य्*›
   र → ‹र्* ्र रु रू र्‍ ऱ् ऋ›
   ल → ‹ल्*›
   व → ‹व्*›
   श → ‹श्र* श्›
   ष → ‹ष्*›
   स → ‹स्*›
   ह → ‹ह्* ह्म›
   ् → ‹ा* ं ँ ः र् ्र ZWJ ZWNJ›
   ा → ‹आ* अ ँ ं›
   ि → ‹इ* ी ई›
   ु → ‹उ* ू ऊ›
   े → ‹ए* ै ऐ›
   ो → ‹ओ* ौ औ›
   , → ‹ऽ* ; : - ? !›
   ~right → ‹॥* . , ? ! — … ZWJ ZWNJ›
-- uri
   ~right → ‹.np* .com.np .gov.np .edu.np .org.np .com .org .net›
###popup ne-unicode-phonetic
-- all
   ट → ‹१* 1 ठ ट्ट ट्ठ›
   ◌ौ → ‹२* 2 औ›
   ◌े → ‹३* 3 ◌ै ए ऐ›
   र → ‹४* 4 ◌ृ र् ्र रु रू र्‍›
   त → ‹५* 5 थ त्र त्त›
   य → ‹६* 6 ञ›
   ◌ु → ‹७* 7 ◌ू उ ऊ›
   ◌ि → ‹८* 8 ◌ी इ ई›
   ◌ो → ‹९* 9 ओ›
   प → ‹०* 0 फ›
   इ → ‹ई*›
   ◌ा → ‹आ* अ›
   स → ‹श* ष श्र›
   द → ‹ध* द्य द्व द्ध द्द›
   उ → ‹ऊ*›
   ग → ‹घ*›
   ह → ‹अ* ह्म›
   ज → ‹झ* ज्ञ›
   क → ‹ख* क्ष क्क›
   ल → ‹॥*›
   ए → ‹ऐ*›
   ॐ → ‹◌ः* ऽ । ॥›
   ष → ‹ऋ* क्ष›
   ड → ‹ढ* ड्ड ड्ढ›
   च → ‹छ*›
   व → ‹◌ँ*›
   ब → ‹भ*›
   न → ‹ण*›
   म → ‹◌ं*›
   ◌् → ‹ङ* ◌ं ◌ँ ◌ः ZWJ ZWNJ›
   , → ‹ऽ* ; : - ? !›
   ~right → ‹॥* . , ? ! … ZWJ ZWNJ›
-- uri
   ~right → ‹.np* .com.np .gov.np .edu.np .org.np .com .org .net›
###popup en
-- all
   a → ‹æ ã å ā à á â ä›
   c → ‹ç›
   e → ‹ē ê é è ë›
   i → ‹ì ï í î ī›
   n → ‹ñ ń›
   o → ‹õ ō œ ø ò ö ó ô›
   s → ‹ß›
   u → ‹ú ū ü û ù›
   ~right → ‹,* & % + " - : ' @ ; / ( ) # ! ?›
-- uri
   ~right → ‹.com* .gov .edu .org .net›
```

## Appendix B. Theme colours

Made by script from `org.projectakshar.themes`. A dash means the theme does not define the colour.

| Theme | background | bg-variant | surface | surface-variant | primary | primary-variant | on-primary | secondary | on-background | on-surface | on-surface-variant | auto-commit | on-auto-commit | popup | popup focus | spacer |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| akshar_parchment_day | #efeae2 | #e5ddd2 | #faf6f0 | #eae2d6 | #c8102e | #a20d25 | #ffffff | #c98a2e | #1b2a4a | #1b2a4a | #4a5878 | #f8ecee | #a20d25 | #f5efe6 | #ddd3c5 | rgba(27, 42, 74, 0.22) |
| akshar_himalayan_night | #111a2c | #18243c | #1e2e4a | #2b3f63 | #e0314b | #c8102e | #ffffff | #e0a458 | #f4f7fb | #f4f7fb | #9bb0ce | #2a1f34 | #f4f7fb | #253759 | #39527e | rgba(244, 247, 251, 0.22) |
| akshar_crimson_day | #f7f2f3 | #ede3e5 | #ffffff | #f2e4e7 | #c8102e | #a20d25 | #ffffff | #c98a2e | #1f1a1c | #1f1a1c | #66565b | #fdf2f4 | #a20d25 | #fff9fa | #ebd6da | rgba(31, 26, 28, 0.22) |
| akshar_amoled_night | #000000 | #0b0f18 | #121826 | #202b42 | #e0314b | #c8102e | #ffffff | #e0a458 | #ffffff | #ffffff | #9ba9c4 | #26121a | #ffffff | #192236 | #2e3e5e | rgba(255, 255, 255, 0.22) |
| akshar_everest_day | #dce8f5 | #c9dcf0 | #ffffffe6 | #e8f1fbe6 | #1f5fa8 | #174982 | #ffffff | #c98a2e | #14284b | #14284b | #465b7d | #eaf2fc | #174982 | #f7fafe | #d3e3f5 | rgba(20, 40, 75, 0.22) |
| akshar_chandra_surya_night | #0b1b3a | #11244a | #16294fe0 | #223b6ce0 | #dc143c | #b51031 | #ffffff | #e0b45a | #f3f6ff | #f3f6ff | #9db1d6 | #2a1935 | #f3f6ff | #1c3360 | #2d4c87 | rgba(243, 246, 255, 0.22) |
| akshar_jhanda_night | #8e0e24 | #730b1d | #b3122ee0 | #c91b39e0 | #003893 | #002a6e | #ffffff | #f2c94c | #ffffff | #ffffff | #ffd6dc | #002a6e | #ffffff | #9e1028 | #c41d3a | rgba(255, 255, 255, 0.28) |
| akshar_rastriya_day | #f4f7f2 | #e4ece0 | #ffffff | #eaf0e7 | #c8102e | #a20d25 | #ffffff | #2e6f40 | #1e2a1e | #1e2a1e | #516351 | #fcecef | #a20d25 | #fafdf8 | #dce6d7 | rgba(30, 42, 30, 0.22) |
| akshar_dhaka_topi_day | #efe6da | #e3d5c3 | #ffffffe8 | #f2e8dce8 | #9c2a1f | #7d2118 | #ffffff | #b87a24 | #2b1d14 | #2b1d14 | #6b5445 | #f9ebe8 | #7d2118 | #faf5ee | #dfcfc0 | rgba(43, 29, 20, 0.22) |
| akshar_daura_day | #f6f1e7 | #eae1d0 | #fffdf8 | #efe7d8 | #6e5a3a | #56462c | #ffffff | #a65d3b | #2e2a22 | #2e2a22 | #696152 | #f4ece0 | #56462c | #fcf9f2 | #e2d6c1 | rgba(46, 42, 34, 0.22) |
| akshar_day | #e0e0e0 | #d0d0d0 | #ffffff | #f5f5f5 | #4caf50 | #388e3c | #f0f0f0 | #ff9800 | #121212 | #000000 | #5f5f5f | – | – | #eeeeee | #bdbdbd | rgba(0 ,0, 0, 0.25) |
| akshar_day_borderless | #e0e0e0 | #d0d0d0 | #f0f0f0 | #ffffff | #4caf50 | #388e3c | #f0f0f0 | #ff9800 | #121212 | #000000 | #5f5f5f | – | – | #eeeeee | #bdbdbd | rgba(0 ,0, 0, 0.25) |
| akshar_night | #212121 | #313131 | #424242 | #616161 | #4caf50 | #388e3c | #f0f0f0 | #f57c00 | #dcdcdc | #ffffff | #a0a0a0 | – | – | #757575 | #bdbdbd | rgba(255, 255, 255, 0.25) |
| akshar_night_borderless | #212121 | #313131 | #424242 | #616161 | #4caf50 | #388e3c | #f0f0f0 | #f57c00 | #dcdcdc | #ffffff | #a0a0a0 | – | – | #757575 | #bdbdbd | rgba(255, 255, 255, 0.25) |
| akshar_pure_night | #000000 | #111111 | #212121 | #3d3d3d | #388e3c | #306d32 | #f0f0f0 | #ff9800 | #eeeeee | #eeeeee | #ffffff73 | – | – | #424242 | #707070 | rgba(255, 255, 255, 0.25) |
| akshar_pure_night_borderless | #000000 | #111111 | #212121 | #3d3d3d | #388e3c | #306d32 | #f0f0f0 | #ff9800 | #eeeeee | #eeeeee | #ffffff73 | – | – | #424242 | #707070 | rgba(255, 255, 255, 0.25) |
