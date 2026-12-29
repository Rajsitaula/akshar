🌐 **Language:** **English** | [नेपाली](Romanized-Nepali-ne)

# Romanized Nepali Typing Guide (`🇺🇸→🇳🇵`)

Akshar's **Romanized Nepali** layout lets you type Nepali phonetically using familiar Latin QWERTY keys (`namaste` → `नमस्ते`) - **100% offline**, with natural spelling-variation tolerance and seamless Nepali–English code-switching.

<p align="center">
  <img src="https://raw.githubusercontent.com/Rajsitaula/akshar/main/docs/assets/screenshots/akshar-romanized.jpg" alt="Akshar Romanized Nepali Keyboard on Android" width="320">
</p>

---

## How Romanized Transliteration Works in Akshar

Every word you type passes through Akshar Engine's 5-stage offline pipeline (`RomanizedNepaliTransliterator` in `:core:nepali-linguistics`):

1. **Input Guard (Never Mangles Technical Tokens):** URLs (`https://...`, `www.example.com`, `example.org`), email addresses (`name@example.com`), `@handles`, `#hashtags`, tokens containing digits (`v2`, `3pm`), `snake_case`, and `camelCase` identifiers are preserved verbatim automatically. Capitals change nothing else: `Hamro`, `HAMRO` and `haMro` give the same suggestions as `hamro`.
2. **Bilingual Code-Switching:** Common English words used in Nepali conversation (`office`, `meeting`, `email`, `school`, `wifi`, `whatsapp`, `budget`, `project`, and 58,000+ words in the offline SCOWL `EnglishWordEngine` on `main`) stay in English naturally instead of being forced into awkward Devanagari - while words that have explicit Nepali readings (such as `ram` → `राम` or `ma` → `म`) still prioritize Nepali.
3. **Hybrid Lexicon + Phonetic Syllable Lattice:** Known words match against the offline Nepali binary lexicon (`akshar_ne_v1.akd`, <!--lex:entries-->165,474<!--/lex--> entries in the source tree, weighted with aggregate counts of open corpora) using explicit aliases, canonical romanizations, and loose phonetic folding. Unseen words, regional terms, and proper names are generated dynamically via `PhoneticSyllableLattice` beam search.
4. **Contextual Bigram Boost:** The previous Nepali word boosts likely next-word candidates (e.g., `मेरो` → `नाम`).
5. **Verbatim Safety Net:** Your raw Latin token is always kept as a 1-tap candidate in the suggestion strip.

> [!NOTE]
> **Dictionary Provenance Transparency:** The Nepali lexicon in the source tree (`akshar_ne_v1.akd`) holds <!--lex:entries-->165,474<!--/lex--> entries: <!--lex:from-hunspell-->49,931<!--/lex--> from the Madan Puraskar Pustakalaya (MPP) Hunspell dictionary (its roots and the forms its affix rules make, `LGPL-2.1-only`), <!--lex:from-own-lists-->303<!--/lex--> from the project's own lists (`Apache-2.0`) and <!--lex:from-admitted-->115,240<!--/lex--> words admitted by the project's pipeline on the evidence of open sources; weights and word pairs are computed from aggregate counts of open corpora (zero raw sentences). The Academy-derived word lists (a third-party dump of the *Nepali Brihat Sabdakosh*; no licence was found for the data) are quarantined: no build of this source tree reads them. The released <!--lex:released-tag-->v0.8.0-alpha.1<!--/lex--> APKs still carry the older lexicon of <!--lex:released-entries-->193,423<!--/lex--> entries that contained them. It ships alongside the `58,000`-word English SCOWL lexicon; sources and licences: [Lexicon provenance](https://github.com/Rajsitaula/akshar/blob/main/docs/LEXICON_PROVENANCE.md). Everyday chat rankings continue to improve as community-verified Nepali pairs are added via **[Akshar Corpus](Akshar-Corpus)** and **[Akshar Lab](Akshar-Lab)**.

---

## Natural Everyday Spelling Variations

Nepali speakers rarely agree on a single Romanized spelling. Akshar's phonetic folding (`NepaliPhonetics.looseKey`) and lexicon aliases support natural chat styles automatically:

| What You Type | Devanagari Output | Pattern Handled |
| :--- | :---: | :--- |
| `chha`, `cha`, `xa` | `छ` | Nepali chat `x` / `ch` / `chh` variation |
| `hunchha`, `huncha`, `hunxa` | `हुन्छ` | Verb suffix variation (`-chha` / `-cha` / `-xa`) |
| `janchhu`, `janchu`, `janxu` | `जान्छु` | First-person verb variation |
| `ramro`, `raamro` | `राम्रो` | Vowel length folding (`a` / `aa`, `i` / `ee`, `u` / `oo`) |
| `dhanyabad`, `dhanyawad`, `dhanyavaad` | `धन्यवाद` | `b` / `v` / `w` equivalence in Nepali speech |
| `namaste`, `namaskaar`, `namaskar` | `नमस्ते` / `नमस्कार` | Standard & elongated vowels |
| `kathmandu`, `kaathamaadaun` | `काठमाडौं` | Common place-name aliases |
| `swatantrata`, `sanskriti` | `स्वतन्त्रता`, `संस्कृति` | Conjunct clusters & vocalic `ri` (`ृ`) |
| `gyan`, `pragy` | `ज्ञान`, `प्रज्ञ` | Nepali `gy` pronunciation for `ज्ञ` |
| `krishi`, `drishti`, `prithvi` | `कृषि`, `दृष्टि`, `पृथ्वी` | Consonant + `ri` → vocalic `ृ` matra |

---

## Mixing Nepali & English in One Sentence

You do **not** have to toggle layouts just to type an English word inside a Nepali sentence:

- Example: `aaja office jaana ali dhila hunchha` → `आज office जान अलि ढिला हुन्छ`
- Example: `meeting 3 baje zoom ma chha` → `meeting 3 बजे zoom मा छ`
- Example: `mero email test@example.com ho` → `मेरो email test@example.com हो`

### How to Override Either Direction
- **Want the English word instead of Nepali?** Tap the verbatim Latin chip in the suggestion strip - or if Space auto-committed Devanagari, press **Backspace immediately once** to revert it in 1 tap!
- **Want Nepali when an English word ranked first?** Tap the Devanagari candidate right next to it in the suggestion strip.
- **Rejection Learning:** When you undo an unwanted auto-conversion with Backspace, Akshar remembers not to keep auto-committing that conversion (strictly disabled in Incognito/private sessions).

---

## Handy Long-Press Popups on the Romanized Layout

Need a Devanagari symbol or digit directly while staying in Romanized mode? Long-press these keys (`ne-romanized.json`):

| Key | Primary Long-Press | Additional Popups |
| :---: | :---: | :--- |
| `q w e r t y u i o p` | `१ २ ३ ४ ५ ६ ७ ८ ९ ०` | ASCII `1–0` plus Devanagari vowels/letters below |
| `a` | `आ` | `अ`, `ा`, `ँ` |
| `e` | `३` | `3`, `ए`, `ऐ`, `े`, `ै` |
| `i` | `८` | `8`, `इ`, `ई`, `ि`, `ी` |
| `u` | `७` | `7`, `उ`, `ऊ`, `ु`, `ू` |
| `o` | `९` | `9`, `ओ`, `औ`, `ॐ` |
| `r` | `४` | `4`, `ऋ`, `र्`, `्र`, `र्‍`, `रु`, `रू` |
| `s` | `श` | `ष`, `श्र` |
| `t` | `५` | `5`, `ट`, `ठ`, `त्र` |
| `d` | `ड` | `ढ`, `द्य`, `द्व` |
| `g` | `ज्ञ` | `घ` |
| `h` | `ः` | `्`, `ZWJ`, `ZWNJ` |

---

## Personal Dictionary & Custom Shortcuts

- **Personal names & local words:** Add family names, town names, or slang in **Akshar Settings → Dictionary → Personal dictionary**. Personal Nepali words are boosted in Romanized matching automatically.
- **Text expansion shortcuts:** Define a shortcut (e.g., `adr` → your full address or Nepali greeting); it appears first in the suggestion strip without auto-committing unexpectedly.
- **Block unwanted suggestions:** Long-press an unwanted suggestion in the strip to remove/block it locally.

---

## Help Improve Romanized Nepali

Found a common Nepali word whose Romanized spelling ranks poorly or maps incorrectly?
- Report it via the **[Romanized Transliteration Issue Template](https://github.com/Rajsitaula/akshar/issues/new/choose)**, or
- Learn how community word pairs are curated in **[Linguistic Contributions](Linguistic-Contributions)** and **[Akshar Lab](Akshar-Lab)**.
