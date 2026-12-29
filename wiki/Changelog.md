# Changelog

All notable changes to **Akshar (अक्षर)** are tracked canonically in [`CHANGELOG.md`](https://github.com/Rajsitaula/akshar/blob/main/CHANGELOG.md) following [Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

---

## Recent Changes

<!-- AKSHAR:GENERATED:START id="changelog-recent" -->
### [Unreleased]

See [`CHANGELOG.md`](https://github.com/Rajsitaula/akshar/blob/main/CHANGELOG.md) for complete details.

### [0.9.0-alpha.4] - 2026-12-29

- **Root cause**: a capital after a small letter made the engine treat the word as a camelCase identifier and drop every Nepali candidate, whatever the word was.
- **Fix (`RomanWordCase`)**: one place now decides, from lexicon and English word evidence, whether such capitals mean an identifier. Lookup, ranking, caching and learned choices share the case-folded form; the typed form stays available as the Latin candidate.
- **Root causes (Android)**: the last commit position stayed inside letters brought back by Backspace, so only the tail of the word was composing; Backspace counted at once as a rejection of the candidate; editors that hide or delay composing spans made Akshar drop its newer state; and the row, word and context were stored separately, so Space could pair a row with other text.
- **Fix (Android)**: they are one immutable unit (`SuggestionRowStore`), a missing or outdated row is computed by the rule engine at once, and a rejection is recorded only when the user commits the reverted letters as they are.
- **Fix (website)**: the word is read from the text around the cursor (`RomanComposer`) instead of a separate copy that went stale, and a Space pressed before the engine answers is completed when the answer arrives.
- **Root cause (`NeuralPrimaryRanker`, `RomanizedNepaliTransliterator`, `UserLexiconOverlay`)**: an explicit pick of a lower candidate only added a bounded boost (at most `+1.60` in the rule engine, `+4.8` in the neural-primary ranker) that was nearly flat after the second pick, on a score scale where the first two candidates are usually further apart. Measured with the bundled model over 300 ambiguous inputs taken from the lexicon, the candidate picked five times was first for 23 %. Picks whose target was a one-letter Devanagari word (`म`, `छ`, `हो`) or whose input had two letters (`ma`, `ho`) were not recorded at all, and nothing learned survived a restart of the keyboard process.
- **Fix**: both stages now end with one shared step, `UserLexiconOverlay.applyRomanizedChoice`, which is relative to the row: one pick is remembered and never changes the first place, two picks move the word two thirds of the way to it, and from three consistent picks the word leads the rule row and the neural row and is what Space commits. Two to four picks of another candidate reverse it, however often the first was picked. Choices are keyed on the case-folded input, an explicit pick clears an earlier undo of the same word, and short inputs and one-letter Devanagari targets can be learned.
- **Persistence (`PersonalizationStore`, `AksharLinguisticsStore`, `FlorisApplication`)**: explicit choices (Romanized picks, undone corrections, removed suggestions) are written to `no_backup/personalization/learned-v1.tsv` on a single background thread (coalesced, atomic, never on the typing thread) and read back at start. Counts of typed words, word pairs and text are never written. Nothing is recorded in incognito, no-learning or password fields. **Clear learned typing data** deletes the learned choices; suggestions the user removed stay removed. **Settings > User dictionaries > Remember my word choices** (`personalization__enabled`, default on) switches the file off.
- **Poppins** (SIL OFL 1.1, five weights) in the app, on the keys and on the website. The ten Devanagari digit mappings are removed from the bundled copies, because Poppins draws them as Latin digits; Noto Sans Devanagari draws them.
- The home page shows only the title, download button and keyboard on the first screen, and the keyboard keeps its proportions on very large screens.
- *…and 1 additional entries in [`CHANGELOG.md`](https://github.com/Rajsitaula/akshar/blob/main/CHANGELOG.md).*

*Full history: [`CHANGELOG.md`](https://github.com/Rajsitaula/akshar/blob/main/CHANGELOG.md)*
<!-- AKSHAR:GENERATED:END id="changelog-recent" -->

---

## Related Wiki Pages & Source Links

- **Wiki:** [Releases](Releases) · [Development Progress](Development-Progress) · [Roadmap](Roadmap)
- **Repository:** [`CHANGELOG.md`](https://github.com/Rajsitaula/akshar/blob/main/CHANGELOG.md) · [Release Notes (`v0.4.0-alpha.1`)](https://github.com/Rajsitaula/akshar/blob/main/.github/release-notes/v0.4.0-alpha.1.md) · [Release Notes (`v0.3.0-alpha.1`)](https://github.com/Rajsitaula/akshar/blob/main/.github/release-notes/v0.3.0-alpha.1.md) · [Release Notes (`v0.2.0-alpha.1`)](https://github.com/Rajsitaula/akshar/blob/main/.github/release-notes/v0.2.0-alpha.1.md) · [Release Notes (`v0.1.0-alpha.1`)](https://github.com/Rajsitaula/akshar/blob/main/.github/release-notes/v0.1.0-alpha.1.md)
