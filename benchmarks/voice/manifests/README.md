# Akshar real-world recording manifest

This folder holds the list of Nepali sentences that volunteers will read aloud for the
Akshar Real-World Nepali Speech Benchmark, together with the correct written form of each
sentence (the reference transcription).

## Status: text only, nothing recorded, nothing measured

- **No audio exists yet.** No speaker has taken part. No recogniser has been scored on these
  prompts. Every accuracy figure for this benchmark is `NOT_MEASURED` until people record.
- **One author wrote all original prompts.** They follow the grammar rules in
  `docs/skills/nepali-byakaran`, but they still wait for review by native Nepali linguists.
  `MANIFEST.json` carries the two status flags `prompts_only_no_recordings_yet` and
  `awaiting_native_linguist_review`.
- No recogniser output was looked at while the prompts were written. The prompts are meant to
  represent ordinary keyboard use. They were not chosen to be easy or hard for any model.

## Files

| File | What it is |
| --- | --- |
| `akshar-realworld-v0.1.0.jsonl` | The prompts, one JSON object per line, schema `akshar.voice.prompt/1`. |
| `MANIFEST.json` | Version, date, licence, status, counts per category and split, and the SHA-256 of the prompt file. |
| `../tools/check_manifest.py` | Validator. Pure Python 3 standard library. |
| `../tools/test_check_manifest.py` | Unit tests for the validator. |
| `../recording/PROTOCOL.md` | How the prompts are to be recorded. |

Check the manifest at any time:

```
python3 benchmarks/voice/tools/check_manifest.py
python3 -m unittest benchmarks/voice/tools/test_check_manifest.py
```

Licence of the prompt text: CC0-1.0. All original prompts were written for this benchmark.
Nothing was copied from a book, news site, song, poem or other dataset. Proverbs and idioms are
common sayings that belong to nobody.

## One prompt

```json
{"schema": "akshar.voice.prompt/1", "id": "rw-000629", "split": "test",
 "category": "numbers_dates_money",
 "text": "यसको मूल्य रु. १,२५० हो।",
 "spoken": "यसको मूल्य एक हजार दुई सय पचास रुपैयाँ हो।",
 "proper_nouns": [], "latin_tokens": [],
 "tags": ["money", "condition_matrix", "has_digits"],
 "source": "original",
 "notes": "the amount is also read बाह्र सय पचास रुपैयाँ; variant:रुपैयाँ=रूपैयाँ"}
```

| Field | Meaning |
| --- | --- |
| `id` | `rw-` and six digits. Stable within a version. |
| `split` | `dev`, `validation` or `test`. |
| `category` | One of the 13 text categories below. |
| `text` | The reference as it should be written, with punctuation, in Unicode NFC. |
| `spoken` | Present only when reading aloud differs from `text`. See below. |
| `proper_nouns` | Names of people and places in `text`, as contiguous phrases without case endings. |
| `latin_tokens` | English words written in Latin letters in `text`. |
| `tags` | Sub-type and feature tags. See below. |
| `source` | `original` or `owner_manual_test`. |
| `notes` | Accepted alternative spellings and reading notes. See below. |

### Numbers and the `spoken` field

Dates, times, amounts, phone numbers and quantities are written in `text` with Devanagari
digits, the way people type them. `spoken` then gives the usual reading in words, for example
`२०८३ साल` read as `दुई हजार त्रियासी साल`. Where a second reading is common (`बीस त्रियासी`,
`बाह्र सय पचास`, `साढे नौ`), `notes` records it. 58 prompts contain digits.

This has a consequence for scoring. A recogniser that writes `दुई हजार त्रियासी` where the
reference has `२०८३` has heard the speaker correctly. The scorer needs number normalisation, or
it needs to compare against both `text` and `spoken`, before numbers on these prompts mean
anything. The manifest only supplies both forms. It does not do the comparison.

Phone numbers in the prompts are deliberately not real numbers.

### English words and the `spoken` field

Words that Nepali has taken in fully are written in Devanagari (`अफिस`, `मोबाइल`, `फोन`,
`टिकट`). Clearly English or technical words are written in Latin letters, the way people mix
them in chat (`meeting`, `WiFi`, `password`). A Nepali case ending after a Latin word is written
as a separate word in `text` (`WiFi को`), because that is how people type it.

For these prompts `spoken` gives the same sentence fully in Devanagari with the ending joined
(`वाइफाइको`). A recogniser that only outputs Devanagari can then still be scored fairly.
`MANIFEST.json` lists the Devanagari rendering used for every Latin token under
`latin_token_renderings`. 64 prompts contain Latin tokens.

The contract describes `spoken` for numbers and abbreviations only. Using it for Latin tokens
as well is an extension made here.

### Accepted alternative spellings in `notes`

Nepali has several words with two spellings in wide use. Each prompt uses the form the
byakaran skill prefers. Where another form is also common, `notes` lists it so that a scorer
can accept it:

```
variant:<form used in the prompt>=<alternative>|<alternative>
```

Entries are separated by `; `. Free text in `notes` is for people, not for the scorer.
`MANIFEST.json` lists the rules behind the variants under `accepted_variant_rules`. The main
kinds are:

- Long and short vowels in native words: `ठूलो` or `ठुलो`, `मीठो` or `मिठो`, `दूध` or `दुध`,
  `बीच` or `बिच`, `ठीक` or `ठिक`.
- Loan words: `स्कुल` or `स्कूल`, `सहर` or `शहर`, `चस्मा` or `चश्मा`.
- Nasal marks: `छौँ` or `छौं`, `सधैँ` or `सधैं`, `तपाईं` or `तपाईँ`, `सङ्ख्या` or `संख्या`,
  `अङ्क` or `अंक`.
- Number words: `बीस` or `बिस`, `तेईस` or `तेइस`, `दस` or `दश`.
- Joined or separate: `एक जना` or `एकजना`, `सबैजना` or `सबै जना`, `यसपालि` or `यस पालि`.
- Place names: `काठमाडौँ`, `काठमाडौं` or `काठमाण्डौ`; `नेपालगन्ज` or `नेपालगञ्ज`.

The variants are not errors. A recogniser that outputs an accepted variant should not be
counted wrong. The scorer does not read these notes yet (see "Known limits").

### Tags

| Kind | Tags |
| --- | --- |
| Recording design | `condition_matrix` (39 prompts, 13 in each split, one per category; these are read under every recording condition, see the protocol) |
| Owner samples | `owner_paragraph`, `owner_sentence`, `owner_sample_1` to `owner_sample_4` |
| Informal register | `honorific_tan`, `honorific_timi`, `honorific_tapai`, `honorific_hajur` |
| Formal register | `office`, `application`, `notice`, `news_style` |
| Messaging | `chat_spelling`, `chat_latin` |
| Commands and questions | `command`, `response`, `short_question` |
| Literature | `proverb`, `idiom`, `tatsam`, `literature_reference` |
| Names and places | `person_name`, `place_name`, `address` |
| Numbers | `date_bs`, `date_ad`, `time`, `money`, `phone_number`, `quantity` |
| Paragraph kind | `para_message`, `para_narrative`, `para_formal`, `para_instruction`, `para_literary`, `para_numbers`, `para_code_switch`, `para_names_places` |
| Automatic features | `has_question`, `has_exclamation`, `multi_sentence`, `has_digits`, `has_latin`, `has_proper_noun`, `eyelash_ra` |
| Other | `colloquial` |

`eyelash_ra` marks prompts with the half-र form in verbs such as `गर्‍यौँ` and `पर्‍यो`. These
are written as र, हलन्त, zero width joiner, य. The validator checks that the joiner is there.

## Category distribution

Version 0.1.0 has 668 prompts and 5,805 words.

| Category | Prompts | Share of prompts | Words | dev | validation | test |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| `household` | 55 | 8.2% | 334 | 16 | 11 | 28 |
| `messaging` | 69 | 10.3% | 315 | 20 | 14 | 35 |
| `informal` | 56 | 8.4% | 292 | 17 | 13 | 26 |
| `formal` | 51 | 7.6% | 481 | 15 | 11 | 25 |
| `command` | 60 | 9.0% | 102 | 18 | 13 | 29 |
| `question` | 44 | 6.6% | 203 | 13 | 9 | 22 |
| `exclamation` | 32 | 4.8% | 133 | 9 | 7 | 16 |
| `narrative` | 39 | 5.8% | 403 | 17 | 7 | 15 |
| `paragraph` | 40 | 6.0% | 2,107 | 14 | 6 | 20 |
| `literature` | 49 | 7.3% | 340 | 14 | 11 | 24 |
| `code_switch` | 54 | 8.1% | 326 | 16 | 11 | 27 |
| `names_places` | 54 | 8.1% | 361 | 16 | 11 | 27 |
| `numbers_dates_money` | 65 | 9.7% | 408 | 17 | 14 | 34 |
| **Total** | **668** | **100%** | **5,805** | **202** | **138** | **328** |

Words per split: dev 1,827, validation 1,067, test 2,911.

Why this distribution:

- **Everyday use comes first.** `household`, `messaging` and `informal` together are 27% of
  the prompts. A keyboard is used mostly for short personal messages, so `messaging` is the
  largest sentence category.
- **Short utterances are many but small.** `command` has 60 prompts of one to four words
  (`हुन्छ।`, `पर्खनुस् है।`). A short reply gives a recogniser almost no context, and such
  replies are a large part of chat. They add only 102 words, so they do not dominate the word
  error rate.
- **Long speech carries the word count.** `paragraph` is 6% of the prompts and 36% of the
  words (the original paragraphs have 40 to 120 words each). Continuous dictation is what the owner's manual tests looked
  at, and it is where sentence boundaries and punctuation matter.
- **Register is covered on purpose.** `informal` has all four levels of address (`तँ`, `तिमी`,
  `तपाईं`, `हजुर`), each with its own verb endings. `formal` has office language, applications,
  notices and news-style sentences.
- **Punctuation needs its own material.** `question` and `exclamation` exist so that question
  marks and exclamation marks can be scored on enough sentences.
- **Three categories have their own metrics.** `code_switch`, `names_places` and
  `numbers_dates_money` are each 8% to 10%. The scorer reports proper nouns and English tokens
  separately, numbers need their own normalisation, and each needs enough prompts to give a
  stable figure.
- **`literature`** has proverbs, idioms, tatsam vocabulary and a few sentences about
  literature. It is kept at 7% because it is real but less frequent keyboard use.
- **`narrative`** is an addition to the category list in the contract (which ends with `...`).
  It holds connected single sentences of the story-telling kind, including the single
  sentences of the owner's samples. Without it those sentences would have no honest category.

Sentence length is varied: 63 prompts have 1 or 2 words, 234 have 3 to 5, 295 have 6 to 10,
36 have 11 to 20, and 40 are long (2 with 21 to 39 words, 38 with 40 or more; the longest has
109 words).

Accent, speaking speed, pauses, background noise and device are **not** text categories. They
are recording conditions and are handled in `../recording/PROTOCOL.md`.

## Splits

| Split | Share | Use |
| --- | ---: | --- |
| `dev` | 30% (202 prompts) | Tuning is allowed. |
| `validation` | 21% (138 prompts) | Choosing between models and thresholds only. |
| `test` | 49% (328 prompts) | Held out. Reported only. |

Rules:

1. **The test split must not be tuned on.** Do not write rules, word lists, corrections or
   thresholds after looking at test prompts or test results. Do not add test sentences or
   their distinctive words to the keyboard lexicon or to any correction table because they
   are in the test split. If someone does tune on it, the test numbers stop meaning anything
   and a new test split has to be written.
2. No sentence appears in more than one split. The validator checks this sentence by sentence
   after removing punctuation and spaces, and it also rejects near-duplicates.
3. Every category is in every split. Splits were assigned inside each sub-type (the first tag)
   with a fixed repeating pattern, so sub-types and their rare vocabulary are spread out and
   not gathered in one split. Four paragraph sub-types have only one or two prompts
   (`para_instruction`, `para_numbers`, `para_code_switch`, `para_names_places`) and cannot be
   in all three splits.
4. Speakers are assigned to exactly one split when recordings are collected. A test speaker
   never reads dev or validation prompts. See the protocol.
5. A new version of the manifest may add prompts. It must not move an existing prompt from
   `dev` or `validation` into `test`, and it must not move a `test` prompt anywhere after
   results on it have been looked at.

## The owner's manual test samples

The owner's request gave four manual test paragraphs. They are included exactly as given,
in NFC, with the half-र forms intact, as four whole-paragraph prompts (`rw-000407` to
`rw-000410`, category `paragraph`, tag `owner_paragraph`). Each sentence of samples 1, 3 and 4
is also a separate prompt in category `narrative` (13 prompts, tag `owner_sentence`). Sample 2
is a single sentence, so one prompt serves as both its paragraph and its sentence. That makes
17 prompts with `source: "owner_manual_test"`.

**All 17 are in `dev`.** The recogniser and its correction rules have already been looked at
and adjusted with these paragraphs in hand. They are therefore not unseen data, and putting
them in `validation` or `test` would make those splits look better than they are. Results on
them must be reported as dev results.

The validator pins the SHA-256 of each of the four paragraphs, so a changed character fails
the check.

## How the prompts were written and checked

- Written by one author following `docs/skills/nepali-byakaran` (spelling, joining of words,
  verb forms, punctuation). No names of real private people. Personal names are invented.
  Place names are real. Two classical authors are named in the `literature` category.
- Checked by the validator for schema, NFC, allowed characters, punctuation spacing, the
  half-र form, duplicate and near-duplicate text, sentences shared between splits, category
  coverage and the file hash.
- A second proofreading pass read a random sample of 130 original prompts against the skill.
  One needed a text fix (a time adverb written as two words) and one needed an added variant
  note. The same kinds of slip were then searched for and fixed across the whole file.

## Known limits

- **One author, no native linguist review yet.** Spelling choices follow one skill document.
  A linguist may prefer other forms, and some sentences may sound bookish to a native ear.
- **Read speech is not spontaneous speech.** People reading a prompt speak more carefully
  than people dictating their own message. Results on these prompts will be better than real
  use. The protocol has an optional spontaneous block to reduce this gap, not to close it.
- **Prompts alone measure nothing.** Until recordings exist, this manifest only fixes what
  will be read and what the right answer is.
- **The scorer does not yet use `spoken` or the `variant:` notes.** The hypothesis format
  (`akshar.voice.hyp/1`) has no field for them, and the scorer does not treat digits and
  number words as equal. Until that changes, scores on `numbers_dates_money` and on words with
  two accepted spellings will be lower than the recogniser deserves.
- **The text reflects one person's idea of everyday Nepali.** It leans towards standard
  Kathmandu-style written Nepali. Regional vocabulary is thin.
- **The sizes are modest.** 668 prompts and 5,805 words. Small categories such as
  `exclamation` (32 prompts, 133 words) will give wide uncertainty on their own.
- The category `narrative`, several tags, and the use of `spoken` for Latin tokens go beyond
  the examples in the contract.

## Human work that remains

1. **Linguist review.** At least one native Nepali linguist, and preferably two, read all 668
   prompts and mark: wrong or unnatural sentences, spelling they would change, missing accepted
   variants, and `spoken` readings they would say differently. The owner's 17 prompts are not
   to be edited.
2. **Apply the review.** Fix the prompt source, raise the version (for example `0.2.0`),
   regenerate `MANIFEST.json`, run the validator, set `human_verified` and drop
   `awaiting_native_linguist_review`. Do this before recording starts if possible, because a
   changed test prompt after recording needs a new recording.
3. **Owner review of the consent text** in `../recording/CONSENT.md`. It is a draft and not
   legal advice.
4. **Recruit speakers and record** following `../recording/PROTOCOL.md`, using the developer
   benchmark utility in the app once it exists.
5. **Check every recording** (was the prompt read as written; if not, write down what was
   said) and transcribe any spontaneous speech with two people.
6. **Write the `recordings` file** and checksums, kept outside Git.
7. **Only then run the recogniser** and report numbers, with the sample sizes and confidence
   intervals the protocol asks for.
