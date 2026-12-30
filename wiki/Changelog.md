# Changelog

All notable changes to **Akshar (अक्षर)** are tracked canonically in [`CHANGELOG.md`](https://github.com/Rajsitaula/akshar/blob/main/CHANGELOG.md) following [Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

---

## Recent Changes

<!-- AKSHAR:GENERATED:START id="changelog-recent" -->
### [Unreleased]

See [`CHANGELOG.md`](https://github.com/Rajsitaula/akshar/blob/main/CHANGELOG.md) for complete details.

### [0.9.0-alpha.5] - 2026-12-30

- **Today's date while typing (`DateSuggestions`)**: `today` or `date` keeps the word first and offers the Gregorian date behind it (`2026-12-30`, `30 December 2026`, `Wednesday, 30 December 2026` and others). `मिति`, `आज`, `गते` and `miti`, `aaja`, `aja`, `gate`, `gatey` offer the Bikram Sambat date (`२०८३ पुस १५`, `पुस १५ गते`, `2083-09-15` and others). A date replaces the word only when it is tapped, is never learned, and is not offered in password, e-mail or number fields. On the English layout `gate` stays an ordinary word.
- **Top bar**: Collapse, Calendar, Stickers, Text editing, Clipboard, Options, Voice, Flag. Stickers open with one tap. The buttons shrink a little on narrow phones so that all eight fit. A bar that was customised keeps its order.
- **Emoji key on the bottom row**: `?123`, `,`, emoji, Space, full stop, Enter. **Settings > Keyboard > Emoji or language key** switches it off or gives it another action.
- The website keyboard has the same bar and emoji key; its themes are in the options panel. It offers dates in Romanized Nepali.
- **Mixed-case names stay as typed**: `eSewa`, `connectIPS`, `YouTube` and 73,448 names in all, from Wikidata (CC0-1.0) and a list of names used in Nepal. A name on the list is never converted on Space (`MixedCaseNames`, `ime/dict/names/`). A mixed-case name that is not on the list may still be converted; the typed form stays in the suggestions.
- **31,127 more Nepali words**: loanwords, places, people and modern terms the lexicon lacked, each shown by an open source and refused when the project's checked word table doubts it.
- **Roman spellings that do not follow the sound**: `messi` gives मेस्सी, `huawei` gives हुवावे, also with endings (`messiko`). An English word typed as such stays first, a common Nepali word keeps its place (`man` stays मन), and a learned choice still wins.
- **No Hindi word list is used.** Some sources labelled Nepali hold stray Hindi; words that are Hindi only are refused by rule and by the share of Hindi sentences they appear in.
- **Measured** on the held-out Aksharantar Nepali test words (4,101, rule engine on a desktop JVM, not a phone): first suggestion right 42.9 % before, 50.3 % after; among the first five 54.7 % and 62.3 %. Foreign names 5.5 % to 17.3 %, Indian names 18.8 % to 32.9 %, common words 70.8 % to 72.9 %. 14 words lost their first place. The neural ranker was not measured.
- The dictionaries add about 1.1 MB to the download.

*Full history: [`CHANGELOG.md`](https://github.com/Rajsitaula/akshar/blob/main/CHANGELOG.md)*
<!-- AKSHAR:GENERATED:END id="changelog-recent" -->

---

## Related Wiki Pages & Source Links

- **Wiki:** [Releases](Releases) · [Development Progress](Development-Progress) · [Roadmap](Roadmap)
- **Repository:** [`CHANGELOG.md`](https://github.com/Rajsitaula/akshar/blob/main/CHANGELOG.md) · [Release Notes (`v0.4.0-alpha.1`)](https://github.com/Rajsitaula/akshar/blob/main/.github/release-notes/v0.4.0-alpha.1.md) · [Release Notes (`v0.3.0-alpha.1`)](https://github.com/Rajsitaula/akshar/blob/main/.github/release-notes/v0.3.0-alpha.1.md) · [Release Notes (`v0.2.0-alpha.1`)](https://github.com/Rajsitaula/akshar/blob/main/.github/release-notes/v0.2.0-alpha.1.md) · [Release Notes (`v0.1.0-alpha.1`)](https://github.com/Rajsitaula/akshar/blob/main/.github/release-notes/v0.1.0-alpha.1.md)
