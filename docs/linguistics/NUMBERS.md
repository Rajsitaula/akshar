# Nepali Numbers

How Akshar reads, writes and decides about Nepali numbers. One engine, `NepaliNumberEngine`, in
`core/nepali-linguistics/src/commonMain/kotlin/org/akshar/linguistics/numbers/`, is shared by voice
typing, Romanized typing, autocorrection and prediction. It is pure common Kotlin: no file, no
network, no model, no state. Nothing that passes through it is logged, stored or learned.

The rule that shapes everything here: **a number written wrongly is worse than a number left in
words.** `पाँच सय` in a message is fine. `५००` where the speaker said `पाँच छ` is not. So the engine
converts only what a named rule is sure about and leaves the rest exactly as it was.

## 1. API

| Call | Use |
| --- | --- |
| `normalize(text, options)` | The text with its numbers written the way `options` asks |
| `analyze(text, options)` | The same, plus every decision: span, category, rule, replacement |
| `parse(text)` | The typed number that the whole string is, in words or digits, or `null` |
| `words(expression)` | The spoken form of a typed number |
| `digits(expression, options)` | The written form with digits |
| `valueOf(text)` | The whole number of `एक सय पाँच`, `१०५`, `105`, or `null` |
| `isNumberWord(word)` | A number word in any accepted spelling |
| `isProtected(token)` | A token autocorrection must leave alone: a number word or anything with a digit |
| `digitForm(word, system)` | `पचास` gives `५०`; for the candidate row, below the word itself |
| `followers(previous, limit)` | Classifiers and units that follow a number: `जना`, `वटा`, `रुपैयाँ` |
| `isFollower(word)`, `followerWords()` | Whether the engine supplies the word after some number (what `followers` can offer, and the classifiers), and the whole list. The Romanized follower term and the number-context discount of the dictionary build ask this one function ([VOCABULARY_PIPELINE.md](VOCABULARY_PIPELINE.md), section 3) |
| `devanagariDigits(typed)` | `2081` gives `२०८१`; `null` unless the text is digits and number marks only |
| `digitLetterBreaks(word)` | Places where a digit is glued to Devanagari letters against writing practice: `ए१` 1, `५औँ` 0 |

All calls are deterministic and safe from any thread. `normalize` returns the same `String` instance
when the text has no number in it, and running its output through again changes nothing
(idempotence is tested over 45 sentences and 10 option sets).

## 2. Options

`NumberOptions` carries every choice. The defaults are the conservative ones.

| Option | Values | Default |
| --- | --- | --- |
| `style` | `KEEP_WORDS`, `DIGITS_WHERE_NUMERIC`, `ALWAYS_DIGITS` | `DIGITS_WHERE_NUMERIC` |
| `digits` | `DEVANAGARI` (`०` to `९`), `INTERNATIONAL` (`0` to `9`), `FOLLOW_TEXT` | `FOLLOW_TEXT` |
| `grouping` | Nepali grouping `1,23,45,678` from five digits | on |
| `currency` | `WORD` (`५०० रुपैयाँ`), `SYMBOL` (`रु. ५००`) | `WORD` |
| `percent` | `WORD` (`५० प्रतिशत`), `SYMBOL` (`५०%`) | `WORD` |
| `time` | `WORDS` (`साढे ५ बजे`), `CLOCK` (`५:३० बजे`) | `WORDS` |
| `large` | `SCALE_WORD` (`२ लाख`), `DIGITS` (`२,००,०००`) | `SCALE_WORD` |
| `convertExistingDigits` | rewrite digits already in the text into `digits` | off |

`FOLLOW_TEXT` writes a new number with the digits the nearest number of the same text already uses,
and Devanagari digits when there is none. One number never mixes the two systems. Digits that are
already in the text are never touched unless `convertExistingDigits` is on.

A four digit number is not grouped (`१५००`, `२०८१`), so a year can never get a comma. Dates and phone
numbers are never grouped whatever the option says.

## 3. What becomes digits (default style)

Every decision carries a `NumberRule`, so a wrong conversion can be traced to the rule that made it.
All examples below are assertions in `NumberNormalizerTest`.

| Rule | Spoken or typed | Written |
| --- | --- | --- |
| `COMPOUND_NUMBER` | `एक हजार पाँच सय` | `१५००` |
| | `बाह्र हजार तीन सय पैँतालीस मत आयो` | `१२,३४५ मत आयो` |
| | `दुई लाख`, `साढे तीन लाख`, `पाँच सय करोड` | `२ लाख`, `३.५ लाख`, `५ अर्ब` |
| | `दुई लाख पचास हजार` | `२,५०,०००` |
| `CURRENCY_AMOUNT` | `पाँच सय रुपैयाँ`, `बीस रुपैयाँको चिया` | `५०० रुपैयाँ`, `२० रुपैयाँको चिया` |
| `PERCENTAGE` | `सात दशमलव पाँच प्रतिशतले बढ्यो` | `७.५ प्रतिशतले बढ्यो` |
| `MEASUREMENT` | `पाँच किलो चामल`, `साढे पाँच किलो` | `५ किलो चामल`, `५.५ किलो` |
| | `तीन रोपनी दुई आना जग्गा`, `दश तोला सुन` | `३ रोपनी २ आना जग्गा`, `१० तोला सुन` |
| `CLOCK_TIME` | `बिहान सात बजे भेटौँला`, `साढे पाँच बजे` | `बिहान ७ बजे भेटौँला`, `साढे ५ बजे` |
| | `पाँच बजेर तीस मिनेट` | `५ बजेर ३० मिनेट` |
| `DATE` | `वैशाख पन्ध्र गते`, `पन्ध्र जनवरी` | `वैशाख १५ गते`, `१५ जनवरी` |
| | `दुई हजार एकासी साल वैशाख एक गते` | `२०८१ साल वैशाख १ गते` |
| `DECIMAL` | `तीन दशमलव एक चार` | `३.१४` |
| `NEGATIVE_NUMBER` | `माइनस पाँच डिग्री` | `-५ डिग्री` |
| `PHONE_NUMBER` | `नौ आठ चार एक दुई तीन चार पाँच छ सात` | `९८४१२३४५६७` |
| `DIGIT_SEQUENCE` | `एक दुई तीन चार पाँच छ` | `१२३४५६` |

With the symbol options the same inputs give `रु. ५००`, `रु. ५००.५०` (rupees and paisa), `$१०`,
`७.५%ले`, `५:३० बजे`, `५:१५ बजे` (सवा), `५:४५ बजे` (पौने छ) and `५:३०मा`.

A postposition stays attached to what it was attached to: `दुई हजार एकासीमा` gives `२०८१मा`.

## 4. What stays in words

| Rule | Example | Why |
| --- | --- | --- |
| `SINGLE_WORD_NUMBER` | `बीस जना आए`, `सात दिन पछि`, `दुई घण्टा लाग्यो` | One number word in running text reads as a word |
| `EK_INDEFINITE` | `एक दिन म आउनेछु`, `एक जना मान्छे आयो` | `एक` as "a, some"; kept even with `ALWAYS_DIGITS` |
| `FIXED_EXPRESSION` | `एक आपसमा`, `सात समुद्र पारि`, `चार दिशामा` | Idioms; kept even with `ALWAYS_DIGITS` |
| `APPROXIMATE_PAIR` | `दुई चार दिनमा`, `चार पाँच जना`, `एक एक गरेर` | "About", not a compound |
| `APPROXIMATE_PLURAL` | `सयौँ मानिस`, `हजारौँ वर्ष पहिले` | An indefinite large number |
| `ORDINAL_IN_PROSE` | `पहिलो पटक`, `पाँचौँ तला` | Ordinals read as words |
| `NAME_OR_TITLE` | `सात दोबाटो`, `पाँच पोखरी` | Place names and titles |
| `FRACTION_WORD` | `आधा घण्टा`, `डेढ घण्टा`, `साढे तीन वर्ष` | No unit that asks for digits |
| `WRITTEN_WITH_DIGITS` | `२ लाख`, `साढे ५ बजे` | Already written |
| `UNSURE` | `पच्चीस बजे`, `पाँच सय दुई सय गरेर` | Not one well-formed number: left as it was |
| `KEEP_WORDS_STYLE` | everything | The caller asked for words |

A number word that carries its own postposition (`पाँचले`, `दुईलाई`) is never converted when it
stands alone. Units of time and count words (`घण्टा`, `दिन`, `वर्ष`, `जना`, `वटा`, `पटक`) do not ask for
digits by themselves; a compound in front of them still converts (`एक सय बीस जना` gives `१२० जना`).
`आधा` stays a word everywhere, also in front of a unit.

### The word `छ`

`छ` is the verb "is" far more often than the number six. It is read as six only where it counts:
in front of a scale word, a unit, an hour or a currency (`छ सय`, `छ किलो`, `छ बजे`), after a higher
part of the same number when a counted thing follows (`एक सय छ जना` gives `१०६ जना`), after
`दशमलव`, and inside a run of six or more digit words. At the end of a clause it is the verb:
`मसँग पाँच सय छ` gives `मसँग ५०० छ`.

### `ALWAYS_DIGITS`

Writes every quantity with digits: `छ जना आए` gives `६ जना आए`, `साढे तीन वर्ष` gives `३.५ वर्ष`,
`पाँचौँ तला` gives `५औँ तला`, and a rising pair becomes a range (`चार पाँच जना` gives `४-५ जना`).
Indefinite `एक`, fixed expressions, names, `पहिलो` to `चौथो`, `सयौँ` and reduplication still stay.

## 5. Typed categories

`parse` reads a whole string into a `NumberExpression`; `words` and `digits` write it back. Each
category round-trips in `NumberCategoriesTest`.

| Category | Words | Digits |
| --- | --- | --- |
| `Plain` | `एक करोड तेइस लाख पैँतालीस हजार छ सय अठहत्तर` | `१,२३,४५,६७८` |
| `Decimal` | `तीन दशमलव एक चार` | `३.१४` |
| `Fraction` | `दुई तिहाइ`, `तीन चौथाइ`, `साढे तीन` | `२/३`, `३/४`, `३.५` |
| `Ordinal` | `पहिलो`, `पाँचौँ`, `एक सय एकौँ` | `पहिलो` (no digit form), `१२औँ` |
| `Percentage` | `पचास प्रतिशत` | `५० प्रतिशत`, `५०%` |
| `Currency` | `पाँच सय रुपैयाँ पचास पैसा` | `५०० रुपैयाँ ५० पैसा`, `रु. ५००.५०` |
| `Date` | `दुई हजार एकासी साल बैशाख पन्ध्र गते` | `२०८१ साल बैशाख १५ गते`, `२०८१/०१/१५` |
| `Time` | `साढे पाँच बजे`, `पाँच बजेर तीस मिनेट` | `५:३० बजे` |
| `Phone` | digit by digit | `९८४१२३४५६७`, never grouped |
| `Measurement` | `साढे पाँच किलो`, `तीन रोपनी` | `५.५ किलो`, `३ रोपनी` |

A `Date` knows its calendar when the text tells it (month name, `वि.सं.`, `सन्`, `ई.सं.`) and converts
through `BikramSambatCalendar` (`toGregorian()`, `toBikramSambat()`); a bare `२०८१/०१/१५` has an
unknown calendar and is not converted by guessing.

## 6. The number words

`NepaliNumberWords` holds the irregular cardinals from 0 to 99 with their accepted spellings, the
scales `सय`, `हजार`, `लाख`, `करोड`, `अर्ब`, `खर्ब`, the irregular ordinals, and the fraction words.
`cardinalWords` writes any non-negative `Long`; the parser reads every spelling back to the same
value. Tested: a hand-written table of 0 to 99 in both directions, every listed spelling, a round
trip of every value from 0 to 20,000, 37,500 pseudo-random values up to `Long.MAX_VALUE`, and
ordinals from 1 to 1,200.

Spelling differences that do not change the number are folded before lookup: short and long `इ`
and `उ`, `ँ` and `ं`, `ञ्`, `ङ्`, `ण्` against `न्`, `व` against `ब`, `श` against `स`, and joiners. So
`पच्चीस` and `पच्चिस`, `असी` and `अस्सी`, `पाँच` and `पांच` are one number each, and the output always
uses the canonical spelling.
The marker tables (units, months, currencies) use the same fold without the `व`/`ब` merge, because
`वाट` is a unit and `बाट` is "from".

The parser accepts what people say: descending scales (`एक करोड बीस लाख`), a number in front of
`सय` up to 99 (`पन्ध्र सय`), `डेढ सय`, `साढे तीन लाख`, `सवा` and `पौने` with a scale. It refuses what is
not one number: `हजार लाख`, two units side by side, a scale out of order.

## 7. Where the keyboard uses the engine

One object serves every caller; no caller keeps a copy of a table or a second parser.

| Where | What it does | Default |
| --- | --- | --- |
| Voice text stage (`NepaliSpeechPostProcessor`) | Step 5 writes the numbers of a finished segment the way the setting "Numbers in dictation" asks: as spoken, digits where clearly a number (`DIGITS_WHERE_NUMERIC`), or always digits. A second setting chooses `0-9` over `०-९`. | As spoken |
| Voice text stage, unknown-word repair | A number word in any accepted spelling and any token with a digit is never repaired into another word. A number word may only get the dictionary's spelling of the same number (`पच्चिस` to `पच्चीस`). | on |
| Voice decoder (`ShrotaLexiconDecoder`) | `isNumberWord` gives a number word a bonus; `digitLetterBreaks` charges a word that glues a digit to letters (`ए१`, `पचा०`). See `docs/architecture/VOICE_TYPING.md`. | on, off with a language model |
| Romanized typing (`RomanizedNepaliTransliterator`) | When the first candidate is a number word, its digits are offered lower in the row: `pachas` gives `पचास` first and `५०` below. The word keeps first place and its auto-commit; the digits are never auto-committed; `छ` gets no `६`. Typed digits still pass through untouched. | on |
| Romanized typing, setting "Offer Devanagari digits" (`NepaliRomanizedProvider`) | `2081` typed on the number row is also offered as `२०८१`. What was typed stays first and is what Space commits. | off |
| Romanized typing after a number (`RomanContextRule`) | When the previous word is a number or a quantifier (`PreviousWordKinds.isNumber`), a candidate that is a follower (`isFollower`) gains 0.1 on its score. The dictionary build weighs the same words by their uses that do not follow a number, and never by more than this term gives back, so a classifier leads its key after a number and the everyday word of the same key leads elsewhere. | on |
| Autocorrection (`NepaliAutocorrectEngine`) | `isProtected`: a number word or a token with a digit is a valid word and gets no corrections. | on |
| Next-word prediction (`NepaliWordPredictor`) | After a number the classifiers and units of `followers` (`जना`, `वटा`, `रुपैयाँ`, by value also `बजे`, `गते`, `साल`) fill the row at a low weight (12 and less on the 1 to 100 scale of learned continuations). A word that is already a shipped or learned continuation keeps its own weight, so the table never reorders what was learned. Followers that have the same pair weight after a number stand in the number engine's order, because their lexicon weights are taken from their uses elsewhere. | on |
| Devanagari completion after a number (`NepaliWordPredictor.predictCompletions`) | A completion that is a follower gains the same share of its weight as a Romanized candidate does (`RomanContextConfig.numberFollowerBoostFor`). | on |

Why dictation keeps numbers as spoken by default: the engine never changes the value of a number, so
on the spoken-number benchmark the three styles give exactly the same share of right numbers. Digits
would only make a misheard number look exact, and the recognizer still mishears a large share of
isolated numbers (`benchmarks/reports/shrota-numbers.md`). On read sentences (FLEURS dev, 305 clips,
Raspberry Pi 5, desktop JVM) "digits where clearly a number" changed three clips: two correctly
(`छ माइल` to `६ माइल`) and one wrongly (`उन्नाइस सय उन्नासी` to `१९०० उन्नासी`, because the engine does
not read the spelling `उन्नासी` as 79). "Always digits" changed 36 clips. Neither digit style gained
accuracy on either set, so the style that changes no dictated text is the default.

Privacy: the engine keeps no state. A token with a digit of either system is refused by
`SensitiveTokenFilter.isLearnable`, so amounts, dates, times and phone numbers that the engine writes
never enter the learned words; a test pins this for every form the engine produces.

Measured on a Raspberry Pi 5 with a desktop JVM (not Android): the typing suites `benchmarks/datasets`
(215 items) and `benchmarks/datasets/v2_realworld` (490 items) score the same before and after these
changes in every measure; 2 of the 705 candidate rows differ, both by the digit candidate in fifth
place (`sat`: `७`, `char`: `४`).

## 8. What a native reviewer should check

These choices are the engine's, taken from the grammar reference and common usage, and have not
been confirmed by a native reviewer:

1. Canonical spellings where two are in use: `दश` (not `दस`), `बीस`, `तीस`, `चालीस` with the long
   vowel, `बैसट्ठी`, `छैसट्ठी`, `छयहत्तर`, `उनानब्बे`, `उनान्सय`. All variants are read; only the
   output form is in question.
2. Ordinals of compounds and of numbers ending in a vowel: `एक सय एकौँ`, `दुईऔँ`, `साठीऔँ`, `नब्बेऔँ`.
3. `नील`, `पद्म`, `शङ्ख` as scale names (read only by `parse`, never by `normalize`).
4. `सै` for `सय`, and `जिरो`, `सुन्ना` for zero.
5. The lists of fixed expressions and place names in `NepaliNumberMarkers`.
6. The reading of `छ` in section 4.
7. The default written forms: `२ लाख`, `साढे ५ बजे`, `१.५ किलो`, `आधा` always a word.
8. The words offered after a number (`जना`, `वटा`, `रुपैयाँ`, `प्रतिशत`, `वर्ष`, `दिन`, `किलो`, `महिना`, `पटक`,
   `घण्टा`, `मिनेट`, the scales, `मिटर`, `लिटर`) and their order.
9. The Nepali text of the three number settings in `values-ne/strings.xml`.
10. What may be written right after digits without a space (`५औँ`, `२०८१मा`, `१०वटा`, `१२बजे`): the decoder
    treats every other letter glued to a digit as a mistake.
11. Spellings the speech recognizer writes for numbers, checked against the keyboard's lexicon and the
    consolidated vocabulary evidence (occurrences and independent source groups per spelling). None is a
    canonical spelling and none is written by the engine. A spelling is **read** as its number only when it
    is attested in at least three source groups and can be nothing but that number; everything else waits
    for a decision here.

| Spelling | Value | Read now | In the lexicon | Occurrences / source groups | Canonical spelling, same measure | For and against |
| --- | --- | --- | --- | --- | --- | --- |
| `छ्यानब्बे` | 96 | yes (enabled) | no | 73 / 3 | `छयानब्बे` 545 / 10 | three groups, no other meaning |
| `उनान्असी` | 79 | yes (enabled) | no | 88 / 3 | `उनासी` 776 / 12 | three groups, no other meaning |
| `उन्नासी` | 79 | no | no | 44 / 1 | `उनासी` 776 / 12 | one source group only |
| `छ्यासी` | 86 | no | no | 59 / 1 | `छयासी` 805 / 13 | one source group only; same `छ्य` for `छय` as in `छ्यानब्बे` |
| `छ्यहत्तर`, `छ्यात्तर` | 76 | no | no | 30 / 1, 23 / 1 | `छयहत्तर` 456 / 9 | one source group only |
| `छत्तर` | 76 | no | no | 85 / 1 | `छयहत्तर` 456 / 9 | one source group, marked suspect in the evidence |
| `छिहत्तर` | 76 | no | no | 5 / 2 | `छयहत्तर` 456 / 9 | too rare |
| `सैँतालीस`, `सैंतालीस`, `सैंतालिस` | 47 | no | no | 0, 12 / 2, 27 / 1 | `सतचालीस` 265 / 7 | rare; the Hindi form |
| `सरसठी`, `सड्सठी` | 67 | no | no | 3 / 1, 8 / 2 | `सतसट्ठी` 192 / 8 | too rare (`सतसठ्ठी`, 251 / 5, is read by folding) |
| `पैसाठी` | 65 | no | no | 33 / 1 | `पैँसट्ठी` 379 / 7 | one source group (`पैसठी`, 221 / 2, is read by folding) |
| `सोरा` | 16 | no | no | 693 / 7 | `सोह्र` 32,782 / 26 | attested, but marked suspect and not clearly only a number |
| `एक्कासी`, `एककासी` | 81 | no, never | no | 107,932 / 21, 128 / 1 | `एकासी` 2,392 / 17 | `एक्कासी` is the common word for "suddenly" |
| `सुन्न` | 0 | no, never | yes | 259,380 / 35 | `शून्य` 416,541 / 30 | the verb "to hear" |

Until a spelling is read, such a word is neither protected nor turned into digits (`उन्नाइस सय उन्नासी` is
written `१९०० उन्नासी` in the digit styles). Counts: `research.tsv.gz` of the consolidated vocabulary,
round 2; lexicon: `akshar_ne_v1.akd`; a test pins `एक्कासी` and `सुन्न` as not numbers.
