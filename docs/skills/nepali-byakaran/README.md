# Nepali Grammar Skill (नेपाली व्याकरण / Nepali-Grammar-Skill)

This folder holds the **`nepali-byakaran`** skill: a guide, written in Nepali, to Nepali grammar and spelling (वर्णविन्यास, शुद्धलेखन, पदयोग, कारक, क्रिया, वाक्य शुद्धि). It covers proofreading and editing Nepali text, school grammar exercises, and choosing Romanized Nepali candidates. It also sets out how a keyboard or writing assistant should decide between keeping, suggesting and fixing a word in context.

| File | Contents |
|---|---|
| [`SKILL.md`](SKILL.md) | The main guide. It is enough for ordinary editing, and it says when to open one of the files below. |
| [`references/varnavinyas.md`](references/varnavinyas.md) | Spelling and pronunciation: short and long vowels, nasals, श/ष/स, ब/व, halanta, joining and separating words, accepted variant spellings, dictionary order, easily confused words. |
| [`references/shabdanirman.md`](references/shabdanirman.md) | Word formation and word classes: prefixes, suffixes, sandhi, samasa, reduplication, word origins. |
| [`references/kriya-vakya.md`](references/kriya-vakya.md) | Verbs and sentences: conjugation tables, aspect, mood, negation, causatives, agreement, case, voice, reported speech, combining and splitting sentences. |
| [`references/abhyas-rachana.md`](references/abhyas-rachana.md) | School exercises and composition: answer formats, differences between grammar traditions, punctuation, summaries, verse metres (छन्द). |

**Status: reference only, not in use yet.**

- The keyboard, the Akshar Engine, the dictionary pipeline and CI do not read these files.
- It is not an active Claude Code skill. It is kept outside `.claude/skills/`, so agents working in this repository do not load it automatically.
- It is kept for future work on the Akshar Corpus and the Nepali dictionary, for example:
  - spelling and grammar rules for checking vocabulary;
  - candidate ranking for Romanized and glide input;
  - test cases for context-aware suggestions.
- To try it with Claude Code later, copy this folder, including `references/`, to `.claude/skills/nepali-byakaran/`.

**Provenance:** provided by the project owner and stored unchanged. It was first imported on 2026-12-22 as a single `SKILL.md` (SHA-256 `8672d18e96e67ca099808d01f45936b174b8eef70b63b4ead325d961fe9db44d`). It was updated on 2026-12-23 from the owner's `.skill` archive, which revised `SKILL.md` and added the four `references/` files. SHA-256 checksums of the current version:

| File | SHA-256 |
|---|---|
| `.skill` archive (not stored here) | `ba2f6c13c88fbbe95a933dfae34d98168328dc0554649cebfc0efa719c4669ff` |
| `SKILL.md` | `e4c0517203a4244c9943d8d7859ed4194c5da80ebae6589ca259e28addd8ffe0` |
| `references/varnavinyas.md` | `ddd843cfb31ecb56de11335d93cf410233bfdaccad88557f1cf16fe21e8746e2` |
| `references/shabdanirman.md` | `5a04ca37b50dbfca9f533c56080ef283e69b35403247bf9e281d235f6f8b3f16` |
| `references/kriya-vakya.md` | `1a3a0410369351143031e36f3d9b4beda0b02b68ccc37050b879b45149baaefc` |
| `references/abhyas-rachana.md` | `3911c75982fa47634b5f8e40120e61d5e1f89fb56d79f711c3c0ca1d0c7eb495` |

It is project documentation under the repository's license. Any rule taken from it into code or data still needs review by Nepali speakers before release, as [AI_POLICY.md](../../../AI_POLICY.md) requires for linguistic changes.
