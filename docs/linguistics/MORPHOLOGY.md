# Nepali Morphology

How the keyboard recognises and builds inflected Nepali words from a root and rules, instead of
storing every form. The engine is one object, `NepaliMorphology`, in
`core/nepali-linguistics/src/commonMain/kotlin/org/akshar/linguistics/morph/`, and is shared by
typing, prediction, transliteration, glide input and voice. The authority for every rule is the
grammar reference in `docs/skills/nepali-byakaran/`.

## 1. API

| Call | Use | Notes |
| --- | --- | --- |
| `recognise(text, lexicon, overlay, weakRoots, analyseListed)` | The one entry point of every feature: listed or not, personal or not, the reading as a form, tier, weight, and what each feature may do with the word | Returns a `WordRecognition`. Answers are kept in one bounded table per lexicon. Section 9 |
| `isRecognised(word, lexicon, overlay, upTo)` | Hot loops: is this a headword, a personal word or a regular form? | The boolean of `recognise`. Section 4 has the cost. Default accepts `VARIANT` spellings. |
| `analyze(word, lexicon, overlay, upTo, weakRoots)` | Root, root class, suffix chain, confidence, spelling level, verb features | `null` for a word that is not a form of another word, headwords included |
| `generate(root, lexicon, maxRarity)` | Forms of a listed root, everyday forms first | Standard spellings only; every form reads back through `analyze` |
| `classOf(root, lexicon)` | The class the generator uses; `MARKER` for `हरू`, `को`, `मा` and other bound markers | `null` for a word that is not listed |
| `NepaliFormGenerator.forms(lemma, class, options, sink)` | Forms of a lemma that is listed nowhere, from its word class alone | Section 5. Returns a `Refusal` instead of guessing |

All calls are pure and safe from any thread. `recognise` and `isRecognised` remember answers in the
bounded table of the lexicon they are asked about (section 9); the other calls keep no state. Words
must be in Devanagari normal form first (`DevanagariUnicodeComposer.normalizeDevanagari`).
`recognise` removes shaping joiners itself (`NepaliWordForms.lookupKey`), `analyze` does not.

`Spelling` orders how far a form is from the standard, and `upTo` is the worst level accepted:

| Level | Example | Meaning |
| --- | --- | --- |
| `STANDARD` | `गर्छौँ`, `घरहरू` | What the reference teaches; the only level that is generated |
| `VARIANT` | `गर्छौं`, `गरुन्` | A second spelling the reference itself gives |
| `JOINED` | `गर्दैछ`, `घरनै` | Two words written as one |
| `ALTERNATIVE` | `घरहरु`, `साथीहरुसँग` | An accepted alternative: in common use, not what the standard teaches |
| `MISSPELT` | `गर्यो`, `उनीको` | A known mistake with one certain correction |

### Accepted alternatives

An accepted alternative is a spelling that many careful writers use and that the standard does not
teach. Its first member is the plural marker with a short vowel, `हरु` for `हरू`. The class is a
property of the engine and not a list of words, so it holds for every root and every chain of case
markers (`घरहरु`, `साथीहरुसँग`, `उनीहरुको`) and for the marker standing alone.

| Question | Answer for a form of this class |
| --- | --- |
| Typed by the user | It is a word (`NepaliAutocorrectEngine.isValidWord`, `spellingConfidence` = `RECOGNISED`). Nothing replaces it, with or without the opt-in for automatic replacement, and no spell check marks it |
| Suggestions, completions, next word, glide, Romanized candidates | Never produced: `generate` writes standard spellings only, `isRecognised` (default `VARIANT`) refuses it as a candidate, and the producers of text rewrite the marker (`NepaliOrthography.normalizePluralSuffix`) |
| The suggestion row for the typed word | The typed word first and verbatim, then the standard spelling as an offer the user may tap |
| An explicit spelling or grammar check | `NepaliAutocorrectEngine.standardSpelling(word)` or `NepaliMorphology.standardForm(word, lexicon)` gives the standard spelling (`घरहरूको` for `घरहरुको`), and `null` for every other word |
| Voice | Unchanged: the decoder asks `isValidInflectedDevanagari`, which stops at `JOINED`, and what it writes is the standard form |

The level sits between `JOINED` and `MISSPELT` on purpose. Every caller that stops at `JOINED` or
below (voice, candidates, the generator) keeps refusing the form as something to write, and a caller
that leaves typed words alone goes one level further. A form whose root or ending is also a known
mistake has the level `MISSPELT`: the worse level of the parts is the level of the word.

A new member needs two lines in `NominalMorphology`: the marker in `SUFFIXES` with
`spelling = Spelling.ALTERNATIVE`, and its standard spelling in `ALTERNATIVE_MARKERS`. Frequency is
not a reason to add one; the vocabulary lists record the decision per spelling
(`spelling_alternative` = `accepted`), and a spelling without that decision stays where it is.

`confidence` is a rule-based weight, not a probability: 0.95 a ranked verb, 0.9 a ranked noun, 0.6 an
unranked root, 0.5 to 0.7 a derived word, 0.4 a short unranked verb, 0.3 a short unranked noun.

`weakRoots` (off by default, and never on in `isRecognised`) also believes the short unranked roots
described in section 2. It answers "should this word be left alone?", where believing too much is the
safe side. It must not be used to prefer a word over another one.

### How each feature should call it

| Feature | Call |
| --- | --- |
| Voice decoder | `recognise(word, lexicon, overlay, weakRoots = true)`, then `eligibility(VOICE_DECODING)` for the share of the bonus (`ShrotaCoreLexicon.bonusShare`) |
| Autocorrect ("leave this word alone") | `recognise(word, lexicon, overlay, weakRoots = true).isKnown(ALTERNATIVE, weakRoots = true)` (`NepaliAutocorrectEngine.isValidWord`) |
| Autocorrect ("is this a good correction?") | `isRecognised(word, lexicon, overlay)`; do not offer a word whose analysis has `isDerived` |
| Next word, transliteration, glide | `recognise(word, lexicon, overlay)`, then `eligibility(feature)` and `weight` |
| Lookup | `NepaliCoreLexicon.lookup`, which reports `isForm` and `root` from `recognise(analyseListed = true)` |
| Text repair (`NepaliOrthography`, `NepaliPadayog`) | `NepaliWordForms.describe`, which accepts all levels and weak roots because these stages repair them; `lemma` is `null` for derived words |
| Sentence boundary, agreement | `NepaliVerbForms.analyze` (finiteness, person, negation) |
| Prediction | `generate(root, lexicon, maxRarity = 0)` and rank by the language model; do not show rarity 1 or 2 without a frequency |

The older entry points keep their signatures and now ask this engine: `NepaliVerbForms`,
`NepaliWordForms` and `NepaliMorphologyEngine.isValidInflectedDevanagari`. The Romanized functions
of `NepaliMorphologyEngine` and `decomposeDevanagari` are unchanged.

A bound marker standing alone (`हरू`, `को`, `लाई`) is analysed as a marker and never as a root, so
nothing is built on it. A bare verb stem is a word only where the grammar has it as an imperative
(`गर`), and a pronoun takes markers on its oblique stem only: `जसबाट`, `यसको`, never `जोबाट`.

## 2. Model

### Verbs

An ending is written once in `VerbParadigm`, with the kind of joint it needs. Each stem class says
what the joint looks like. The table is read forwards by the generator and backwards, through a
trie over reversed endings, by the analyser, so the two cannot disagree.

| Class | Stem | Before `छ`, `थ` | Before `द` | Before `न`, `ल` | Past |
| --- | --- | --- | --- | --- | --- |
| Consonant | `गर्` | `गर्छ` | `गर्दै` | `गर्ने` | `गर्‍यो`, `गरेको` |
| Inherent vowel (cluster or `ह`) | `फर्क`, `रह` | `फर्कन्छ` | `फर्कँदै` | `फर्कने` | `फर्क्यो`, `फर्केको` |
| `इ` | `गरि` | `गरिन्छ` | `गरिँदै` | `गरिने` | `गरियो`, `गरिएको` |
| `उ` after a vowel | `आउ` | `आउँछ` | `आउँदै` | `आउने` | `आयो`, `आएको` |
| One syllable (closed list) | `जा`/`ग`, `हु`/`भ`/`हो`, `दि`/`दे`, `लि`/`ले`, `खा`, `ला`, `रु`/`रो`, `धु`/`धो`, `छु`/`छो` | `जान्छ` | `जाँदै` | `जाने` | `गयो`, `गएको` |

A stem that is not listed is built from a listed one by a passive (`गरिन्छ`), a causative
(`गराउँछ`), an `इ` participle with one of a closed list of vector verbs (`गरिसक्यो`,
`भनिदिनुहोस्`), the honorific `नु` + `हुनु` (`गर्नुहुन्छ`) or the obligation `नु` + `पर्नु`
(`गर्नुपर्छ`). A prefixed `न` negates non-finite, imperative, optative, probable and past forms; the
present and the future have negative endings instead, so `नगर्छ` is refused.

### Nouns, pronouns, numerals and participles

`base (classifier or honorific)? (plural)? (postposition)? (case)?`, each slot at most once and in
this order. The reference writes a second postposition apart (`घरका अगाडि`), so only the
combinations people write joined are allowed after a postposition: the genitive after `सँग`, `देखि`,
`प्रति` and similar, and also `मा`, `बाट` after words of place and time (`घरभित्रको`,
`साथीहरूसँगको`). `लागि`, `पनि` and `मात्र` never join.

- **Bases:** headwords, personal words, participles (`गरेकाहरूलाई`, `जानेहरूले`, `गर्नुअघि`), oblique
  pronoun stems (`उस`, `यस`, `कस`, `म`; `उनको` but not `उनीको`), numerals and digits. Direct pronouns (`यो`, `ऊ`), finite
  verbs and particles are not bases.
- **A listed case form is not a base:** `घरको` + `ले` is refused although `घरको` is a headword. A noun
  that only looks like a case form (`भूमिका`, `प्रतिमा`) is recognised by the lexicon itself: it lists
  their own case forms, or lists no shorter root.
- **`ो` words:** `केटो` has the oblique stem `केटा`; `राम्री` and `राम्रै` need a listed `राम्रा`.

### Derivation

Only what the development corpus shows to be productive, on ranked roots of three letters or more:
`स्थित`, `युक्त`, `पूर्ण`, `वाद`, `वादी`, `कर्ता`, `गत`, `जन्य`, `मूलक`, `विहीन`, `रहित`, `कालीन` and similar,
place and name elements (`पुर`, `नगर`, `गाउँ`, `बहादुर`, `प्रसाद`), `ालय`, `ात्मक`, `ीकरण` with sandhi, `ता`
(with `ी` shortened: `उपयोगिता`), `पन`, and the prefixes `उप`, `गैर`, `बहु`, `अन्तर`, `सह`, `नव`, `पूर्व`,
`महा`, `पुनः`, `अर्ध`, `अति`. The verbal noun in `ाइ` of a ranked
verb is recognised too (`बसाइ` and `बसाइको` from `बस्नु`).

### Roots that are trusted less

The lexicon has no parts of speech, and its 142,000 unranked entries contain nouns in `नु` and rare
short words that a slip of the finger reaches easily. Therefore:

- an unranked verb with a stem under four letters needs another listed form (`-ने`, `-एको`, `-छ`);
- an unranked verb takes no variant spellings and no rare endings;
- an unranked noun of two letters needs a listed case form (`weakRoots` drops this rule and the first two);
- the generator and derivation use ranked roots or roots the caller names.

## 3. Not covered

- `ई` adjectives from nouns (`बिहारी`, `चुनावी`), `ईय`, `इक`, `इलो`, `आलु`, and the prefixes `अ`, `सु`,
  `प्र`, `नि`, `वि`, `बे`. In the development corpus these patterns matched misspellings and chance
  pairs (`माथी`, `यदी`, `अजमेर`, `विस्वास`) too often. Common derived words are headwords.
- Free noun + noun compounds (`कार्यअनुभव`). The reference writes most of them apart, and any two
  words would be accepted.
- Reduplication (`गर्दागर्दै`), dialect and archaic verb forms.
- Foreign names. Most corpus words the engine refuses are names or misspellings; they need the
  lexicon or a name list, not rules.

## 4. Recognition measured

All numbers are from a Raspberry Pi 5 on a desktop JVM, not from Android (`NOT_MEASURED` there). The text is
Nepali Wikipedia (dump of 2026-12-01, 392,850 word types). The question is always about words the
word list does **not** have. Wikipedia has names, foreign words and misspellings among them, so 100% is
neither reachable nor wanted. "Before" is the engine of commit `de72ea7c`.

**Open list** (`akshar_ne_v1.tsv`, 50,000 words, the list a clean build has):

| | `isValidInflectedDevanagari` before | after | `NepaliWordForms.isKnown` before | after | `isRecognised` (new) |
| --- | --- | --- | --- | --- | --- |
| Held-out half, types / tokens recognised (%) | 18.63 / 46.03 | 23.60 / 50.46 | 23.86 / 50.09 | 24.51 / 50.94 | 23.48 / 50.41 |
| Development half (%) | 18.37 / 47.12 | 23.45 / 50.85 | 23.79 / 50.53 | 24.36 / 51.32 | 23.35 / 50.80 |
| One-edit non-words accepted (% of 20,000) | 1.56 | 2.42 | 3.05 | 2.46 | 2.37 |
| Microseconds per call | 7.39 | 3.18 | 9.10 | 4.11 | 3.22 |

**Old shipped data** (193,423 words; three quarters come from lists whose licence is not clear, see
`tools/dict-pipeline/sources/nepali_extended/README.md`). For comparison only:

| | `isValidInflectedDevanagari` before | after | `NepaliWordForms.isKnown` before | after | `isRecognised` (new) |
| --- | --- | --- | --- | --- | --- |
| Held-out half, types / tokens recognised (%) | 23.71 / 39.10 | 27.99 / 42.33 | 29.64 / 43.83 | 29.19 / 43.27 | 26.97 / 41.53 |
| One-edit non-words accepted (% of 20,000) | 2.55 | 3.48 | 4.72 | 3.54 | 2.82 |
| Microseconds per call | 7.06 | 3.58 | 9.05 | 4.62 | 3.50 |

The two halves are a split by hash of the word; the rules were written while looking at the development half
only. The rows of the two lists are not comparable with each other: a larger list leaves rarer words to ask
about.

`isValidInflectedDevanagari` accepts more of the damaged words than before, because it now knows the
whole paradigm and one edit often turns one regular form into another (`सडकको` into `सडककी`). In a sample of
150 non-words that `isRecognised` accepts with the open list, 131 are correct Nepali and 19 are not
(`केर्ला`, `कानालाई`). In a sample of 300 corpus words it accepts, 294 are correct. Both samples were judged by the
AI model that wrote the rules, **not by a linguist**.

Voice: replaying the text stage on the FLEURS dev split (305 clips) changes one place and the word error
rate from 31.48% to 31.46%, which is no measurable difference. The voice decoder was not replayed with the
new engine (`NOT_MEASURED`).

## 5. Generation

`NepaliFormGenerator` needs only a lemma and its class: `VERB`, `VERB_KEEPS_VOWEL` (`दौडनु`, `दौडन्छ`), `NOUN`,
`PROPER_NOUN` (no plural), `ADJECTIVE`, `PRONOUN` (a closed table), `NUMERAL` or `INDECLINABLE`. It returns a
`Refusal` for a word it cannot inflect safely. `NepaliMorphology.generate` uses the same tables for listed roots.

- **Only standard spellings.** `गर्यो` is read and never made.
- **Derived words, causatives and compounds** are made only when the caller's text has them. No rule says
  which nouns form `राष्ट्रवाद`.
- **Unsure rules** (`UnsureRule`) are rules that are right for some lemmas and wrong for others, where the word
  class does not tell which: passive, the auxiliaries `दिनु` and `हाल्नु`, the past with `न` (`नगर्‍यो`), the plural of
  mass nouns, the two stems of nouns in `ो`, the feminine of adjectives in `ो`. With `withheld` set, their forms are
  made only for lemmas that the text shows using that rule, and are otherwise handed to the reviewer.
- **An infinitive with two readings** (`ओइलिनु`, which looks like a compound with `लिनु`) gets only the forms both
  readings share.

The bulk command writes the forms of a whole list, streaming:

```
java -cp nepali-linguistics.jar org.akshar.linguistics.benchmark.MorphologyBulkCli \
  --stems akshar_ne_v1.tsv --lexicon akshar_ne_v1.tsv --corpus counts.tsv \
  --out forms.tsv.gz --review review.tsv --refused refused.tsv --check 300
```

It writes `form<TAB>lemma<TAB>rule-id`. A rule-id is the paradigm cell or suffix chain, then the letters:
`VERB.PRESENT.FIRST_SINGULAR:्छु`, `NOUN.PLURAL+CASE:हरू+को`.

Measured on the open list, with the training part of Wikipedia (375,516 word types) as the text:

| | |
| --- | --- |
| Lemmas with forms | 33,212 |
| Rows (form and lemma) | 1,689,635 |
| Distinct forms | 1,539,936 |
| Distinct forms that occur in the text | 89,655 (5.8%) |
| Rows held back by unsure rules | 612,599 |
| Forms the analyser does not read back as a form of a listed root | 4,923 |
| Speed | 138,766 rows per second |

The forms not read back are correct ones that the analyser distrusts: `अटिनका` can also be read as a past, and
`सिक्का` looks like a case form. A low share of attested forms is expected, since most cells of a rare verb are
never written. An unattested form is a prediction, so the vocabulary data marks it (`attested` 0) and it must
not be mixed with observed words. Of 300 unattested forms judged by the AI model, **not by a linguist**, 290 are
well formed, 5 are wrong and 5 are doubtful. The wrong ones come from doubtful entries of the list (`उदारिनु`) and
from `सम्म` inflected as a noun, which has been fixed since.

## 6. Analysing a word list

For the vocabulary pipeline: one word per line in, one line out, in the same order.

```
java -cp nepali-linguistics.jar org.akshar.linguistics.benchmark.MorphologyAnalyseCli \
  --roots akshar_ne_v1.tsv < words.txt > analysed.tsv
```

Output is `word<TAB>stem<TAB>rule-id<TAB>status`. The same input, list and version always give the same output.
`-` stands for "none".

| Status | Meaning | Example |
| --- | --- | --- |
| `root-known` | Listed, and no regular form of another listed word. Rule-id `LISTED` | `घर`, `भूमिका`, `राष्ट्रवाद` |
| `form-of-known-root` | A regular form, whether it is listed or not | `घरहरूको`, `गर्छु` |
| `form-of-unknown-root` | Looks like a regular form; the stem is a **guess** | `टिकटकहरूले` |
| `unanalysed` | None of these. A known mistake, a joined word or an accepted alternative still has a stem, and its rule-id ends in `@MISSPELT`, `@JOINED` or `@ALTERNATIVE` | `गर्यो`, `जाँदैछ`, `घरहरु` |

- `@VARIANT` marks a second spelling the reference itself gives. The rule-id is the one the generator writes, so observed
  and generated words can be joined on it. The analyser cannot tell a name from a noun: `NAME` in generated
  data is `NOUN` here.
- No status says that a word is correct. Frequency is not used: a rare word is not wrong and a frequent one not
  right for that reason. Words shared with Hindi or Sanskrit are not marked, as sharing is no fault.
- **Guessed roots**: half of the roots of the open list were hidden with all their forms. On the half that was
  not used to choose the suffixes, 98.0% of 5,864 guesses gave the right root, and 76.0% of the 7,565 inflected
  words got one. Real unlisted words are harder: of 150 guesses on Wikipedia words, 139 cut the word at the
  right place (judged by the AI model, not by a linguist, before the last fix for `जी`). Many of those roots are
  misspellings (`बिभाग`) or names. `ले`, `मा` and `का` alone give no guess.
- Speed: 375,516 words in 16.5 s, start of the JVM included.

## 7. Storing roots or storing forms

Of the 50,000 entries of the open list, 14,963 are regular forms of another entry. `MorphologyStorageCli` compares
what the keyboard would recognise when they are left out. The texts are the test part of the Wikipedia corpus
(110,443 tokens) and Global Voices news (74,429 tokens). The generator saw neither. The rules were never checked
against the news; half of the word types of all Wikipedia parts were in the development half of section 4.
Numbers are % unless noted.

| Stored | Entries | The 14,963 forms | Wikipedia tokens | News tokens | Non-words accepted | µs per token | `.akd` MB | Words only MB | Heap MB |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Whole list, lookup only | 50,000 | 100.00 | 61.40 | 59.37 | 0 (*) | 0.81 | 1.36 | 0.57 | 2.19 |
| Whole list + rules | 50,000 | 100.00 | 81.12 | 78.75 | 2.35 | 3.37 | 1.36 | 0.57 | 2.79 |
| Roots only + rules | 35,037 | 94.59 | 79.96 | 77.64 | 2.13 | 3.86 | 1.06 | 0.45 | 2.73 |
| Roots and 761 evidence forms + rules | 35,798 | 100.00 | 80.54 | 78.23 | 2.18 | 4.36 | 1.07 | 0.45 | 2.73 |
| List + generated forms seen in text, lookup only | 116,941 | 100.00 | 78.96 | 75.65 | 0 (*) | 0.85 | 3.52 | 1.41 | 4.34 |
| List + all generated forms, lookup only | 1,543,184 | 100.00 | 79.45 | 76.58 | 1.48 | 1.26 | NOT_MEASURED | 18.30 | 19.32 |

(*) Zero by construction: the non-words were made so that neither the list nor the text has them. The stored
generated forms are favoured in the same way, since those seen in text cannot count against them.
`.akd` is the file with the Romanized and skeleton indexes, as the app ships it; the 1.5 million forms were
compiled without them, so their heap is for the words only and is not comparable with the rows above.

- **Roots with rules recognise more running text than all generated forms stored**, in a fraction of the space, at
  about 4 µs instead of about 1 µs per word.
- With roots only, 809 forms are lost, because the rules want to see one form of an ambiguous root (`राम्रा` for
  `राम्री`; one case form of `काम`, which is also a verb stem). Keeping 761 of them brings all 14,963 back.
- What the rules do not replace: an inflected entry also carries a frequency for ranking, and the Romanized
  index leads from Latin letters to it. Typing suggestions with roots only are `NOT_MEASURED`. Do not remove
  entries before that is measured.

### 7.1 The committed dictionary, with the typing benchmarks

The table above is for the 50,000-entry list. The committed dictionary holds 165,474 entries, and
124,463 of them are regular forms of another entry. `MorphologyStorageCli split --base default`
writes one row per form (`plan.tsv`: stored weight and flags, root, rule, derived weight); no
vocabulary is added. Four ways of storing the same dictionary were compiled and run through the
typing benchmarks (`seed` and `v2_realworld`; `v3_heldout` was not run). Machine: Raspberry Pi 5,
desktop JVM 17. Android is NOT_MEASURED.

| Stored | Entries | `.akd` bytes | gzip bytes | Lexicon heap MB |
| --- | ---: | ---: | ---: | ---: |
| Every form (as committed) | 165,474 | 4,659,333 | 2,048,404 | 5.81 |
| Roots only | 41,011 | 1,237,795 | 628,229 | 2.73 |
| Roots and the 3,965 forms the rules need to see | 44,976 | 1,339,275 | 675,942 | 2.73 |
| Roots and every form that needs its own record | 63,724 | 1,832,535 | 915,864 | 2.74 |

| Stored | Romanized words top-1 / top-3 | Romanized sentences top-1 | Spelling top-1 (false corrections) | Next word top-1 / top-3 |
| --- | --- | --- | --- | --- |
| Every form | seed 99.17 / 100.00, v2 99.63 / 99.63 | seed 96.67, v2 98.46 | seed 95.00 (0 of 20), v2 100.00 (0) | seed 0.0957 / 0.1489, v2 0.0842 / 0.1211 |
| Roots only | seed 96.67 / 98.33, v2 97.78 / 99.63 | seed 93.33, v2 96.92 | unchanged | unchanged |
| Roots and evidence forms | seed 96.67 / 98.33, v2 97.78 / 99.26 | seed 93.33, v2 96.92 | unchanged | unchanged |
| Roots and forms that need a record | equal to every form | equal | equal | equal |

| Stored | The 124,463 forms recognised | Wikipedia tokens % | News tokens % | Non-words accepted, of 20,000 | µs per token | µs per typed prefix | Peak resident memory of the measuring process MB |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Every form | 124,309 | 85.66 | 86.28 | 482 | 2.74 | 3.95 | 186.7 |
| Roots only | 118,415 | 85.00 | 85.57 | 442 | 3.13 | 3.39 | 188.0 |
| Roots and evidence forms | 124,459 | 85.60 | 86.24 | 463 | 3.63 | 3.27 | 184.9 |
| Roots and forms that need a record | 124,309 | 85.65 | 86.28 | 481 | 3.56 | 3.74 | 156.9 |

The 154 forms that are never recognised are stored fragments (tier 8), which are not words. Peak
resident memory is that of the whole JVM process that loads the dictionary and runs the probes; it
is dominated by the JVM and does not separate the rows. Cold start of the benchmark process was
between 1.2 and 2.9 seconds for every row across runs on the shared machine and does not separate
them either.

A form **needs its own record** when the engine cannot give back what the record says:

1. the rules need to see it (3,965 forms: evidence for an ambiguous or rare root), or
2. its stored tier is not INFLECTED (3,119 more: the list has it as a word in its own right, for
   example `बल`, `बार`, `हाल`, `सुन`, which are also bare verb stems, and stored fragments and
   unverified forms, whose record must keep overriding the rules), or
3. its stored weight differs from the derived weight of section 9 by more than one step, 20 weight
   units (15,621 forms; 9,697 of them are heavier than derived, forms that are attested much more
   often than their root suggests).

That is 22,705 forms, and 8 more that the check of the result asked for (forms the rules stop
recognising once the others are gone); 101,750 may leave (61.5 % of the entries, 60.7 % of the file). With them
gone no benchmark record changes its first candidate or its verdict: of 215 seed and 490 v2 records
41 and 84 differ, all of them in the second or third candidate only. The lists are
written by `explain.py` in the measurement folder (`storage/s4/diff.full-needed20.txt`). With a
tolerance of 100 units instead of 20 (109,371 forms gone) one record loses its first place
(`rw2-014`: `ghumne` gives `गुम्ने` before `घुम्ने`), so 20 is the tolerance to keep.

Roots only, and roots with only the evidence forms, lose Romanized answers: seed `rw-071` `har`,
`rw-074` `bar`, `rw-077` `bal`, `rs-004` (`चलिरहेको`), v2 `rw2-210` `sun`, `rw2-213` `hal`,
`rw2-216` `mar`, `rw2-219` `bhar`, `rw2-220` `chal`, `rs2-017` (`चलेन`). Each is a word of class 2
or 3 above.

**What the benchmarks do not show.** Each removed form was also typed in its own romanization
(`MorphologyStorageCli roman`, a sample of 20,000 of the 101,750), once with long vowels doubled
as the Romanized index writes them and once with single vowels:

| Typed | Stored | First candidate | Second or third | Fourth or fifth | Not offered |
| --- | --- | ---: | ---: | ---: | ---: |
| Long vowels doubled (`gharaharuulaaii`) | Every form | 19,787 | 213 | 0 | 0 |
| Long vowels doubled | Roots and forms that need a record | 16,090 | 1,606 | 164 | 2,140 |
| Single vowels (`gharaharulai`) | Every form | 19,297 | 693 | 9 | 1 |
| Single vowels | Roots and forms that need a record | 15,701 | 1,852 | 169 | 2,278 |

Before the Romanized decomposition learned to read doubled long vowels in an ending, the second
row was 13,453 / 1,928 / 244 / 4,375. So the engine does not yet lead from Latin letters to every
form that is not stored: a stored
form is found through the Romanized index whatever its spelling, a form that is not stored only
when the letters themselves give its spelling or when its ending is one of the endings the
Romanized decomposition lists. The forms that are lost are mostly rare (19,514 of the 20,000 forms
in the sample are at the lowest weight), which is why the benchmarks, made of everyday words, do
not move.

**Recommendation.** The 101,750 forms are redundant for recognition, autocorrection, next-word
prediction and for every benchmark record, and the per-record lists prove it. They are not yet
redundant for Romanized typing of rare forms. Do not remove them until the Romanized
decomposition reads every ending the morphology knows (it has its own, older table of endings), or
until the owner accepts the loss shown in the probe. Nothing was removed from the committed
dictionary.

## 8. Questions for a linguist

The generated vocabulary data has a review file with counts and examples. The questions are the `UnsureRule`
texts and these:

- Do mass and abstract nouns take `हरू` in good Nepali when one writer has used it once? One occurrence opens the
  whole plural today.
- Are postpositions such as `विरुद्ध`, `अन्तर्गत`, `सम्बन्धी` joined after a plural (`मठहरूविरुद्ध`)?
- May a passive or an intransitive verb take the honorific `-नुहुन्छ` (`उनिनुहुन्छ`)? It is formed regularly and rarely said.
- Is `उनीले` an accepted variant of `उनले`? The engine accepts it and does not make it.
- A one-letter slip that gives an emphatic or a feminine genitive of a real noun (`ै`, `कै`, `की`,
  `मै`) is read as a word (section 9). Which of these forms are common enough to be left alone, and
  which should be offered a correction?
- 330 words that the sources write with a joiner (`अद्‌भूत`, `अश्‍लील`) are now stored and offered
  without it, because a key with a joiner cannot be found. Should the keyboard write the joiner
  back for some of them?

## 9. One recognition for every feature

`NepaliMorphology.recognise(text, lexicon, overlay, weakRoots, analyseListed)` is the one place
that answers "does the keyboard know this word, and what may be done with it". Typing,
transliteration, glide, autocorrection, prediction, lookup, the text repair stages and the voice
bonus all ask it, so none of them keeps its own idea of a known word
(`docs/linguistics/LEXICON_TIERS.md`, "How the features ask"). It returns a `WordRecognition`:

| Field | Meaning |
| --- | --- |
| `isListed`, `isPersonal` | the dictionary or the user's own words hold the word |
| `analysis`, `isForm`, `root` | the reading as a form of another word; for a listed word only when asked (`analyseListed`) |
| `weakAnalysis` | a reading that needs a rare short root; only for "leave this word alone" |
| `tier`, `flags`, `eligibility(feature)` | a stored record gives its own; a form that is not stored takes them from its root |
| `weight` | the stored weight, or a derived one |
| `isKnown(upTo, weakRoots)` | the boolean |

The text is looked up under its lookup key: shaping joiners are removed, the eyelash joiner stays.
The user's own words are asked with the text as given, because they are saved with their joiners.

### Derived weights

A form that is not stored has no weight of its own. Stored weights are linear in the logarithm of
the corpus frequency (224 units are a factor of ten in the committed dictionary), so a rule that
makes a form a fixed number of times rarer than its root lowers the weight by a fixed number of
units:

    weight(form) = weight(root) - steps(rule) * 20,   kept within 4 (no evidence) and 700

`steps` is read from the generated table `RulePriorTable`: by the whole rule (category and endings,
91 rules that at least 40 stored forms show), else by its category (94 categories), else the
default of 23. A negative number is a form that is more frequent than the dictionary form of its
root. A stored record always wins. The table is fitted by
`tools/dict-pipeline/fit_rule_priors.py` on the 124,448 stored forms of the dictionary as it was
before the joiner repair, by least absolute error per rule.

How well the derived weight agrees with the stored one, on the half of the roots that the fit did
not see (62,878 forms, 8,352 of them above the lowest weight):

| Measure | Fitted per rule | One prior for every rule |
| --- | ---: | ---: |
| Rank correlation (Spearman), all forms | 0.527 | 0.347 |
| Rank correlation, forms above the lowest weight | 0.188 | 0.151 |
| Pairs of forms above the lowest weight ranked the same way (354,020 pairs) | 56.7 % | 54.5 % |
| Forms within one step of the stored weight | 86.0 % | 86.0 % |
| Forms at the lowest weight that are derived at the lowest weight | 95.9 % | 96.4 % |
| Mean absolute difference, all forms / forms above the lowest weight | 22.4 / 146.6 | 23.9 / 162.1 |

Read this as follows. The model is right about which forms have no evidence (107,713 of the 124,448
stored forms sit at the lowest weight, and the model puts 96 % of them there). It is weak at ranking the
attested forms among themselves: whether a form of a noun is attested depends on the weight of the
root (`को` on a root of weight 400 or more is attested in 97 % of the cases, on a root below 100
in 1 %), but once it is attested its weight hardly follows the root. This is why the forms whose
stored weight differs from the derived one are the largest class that needs its own record
(section 7.1), and why a derived weight is only used when there is no record.

### The shared cache

Answers are kept in one direct-mapped table per lexicon (`RecognitionCache`): a fixed number of
slots, a newer answer overwrites an older one in the same slot, no locks, no growth. The user's
own words are never kept in it. Measured with `MorphologyStorageCli cache` on 60,000 running words
drawn by their frequency from the news text (17,481 different words) and on 49,036 typed prefixes
of 10,000 of them, the committed dictionary, Raspberry Pi 5, desktop JVM 17:

| Slots | Found again, running text | Found again, typed prefixes | µs per call, running text | µs per call, prefixes | Heap held after the stream, kB |
| ---: | ---: | ---: | ---: | ---: | ---: |
| none | 0.1 % | 0.0 % | 5.40 (3.32 in the run before) | 3.12 | 0 |
| 256 | 13.5 % | 10.0 % | 2.79 | 3.03 | 14 |
| 1,024 | 28.1 % | 23.0 % | 2.64 | 3.43 | 59 |
| 4,096 | 47.3 % | 40.7 % | 2.16 | 2.80 | 237 |
| 16,384 | 61.9 % | 55.4 % | 1.82 | 2.05 | 682 |
| 65,536 | 68.3 % | 61.2 % | 1.68 | 1.81 | 1,003 |

The default is 4,096 slots: it answers almost half of the questions again for a quarter of a
megabyte. Four times the slots give 15 points more and cost three times the memory; the time saved
per call is a third of a microsecond. Timings on the shared machine vary by some tenths of a
microsecond between runs.

### Words recognised with little behind them

A one-letter slip on a common word sometimes lands on a regular form of some rare word, and the
keyboard then leaves it alone. 20,000 such non-words (one edit away from a word of the Wikipedia
text, in neither the dictionary nor the text) were asked, together with the 161,461 word types of
the held-out half of that text that the dictionary does not list. "Before" is the engine and the
dictionary at the start of this work, "now" the committed ones.

| | Before this work | Now |
| --- | ---: | ---: |
| Non-words read as a word | 2.24 % | 2.23 % |
| Held-out word types recognised | 16.11 % | 16.39 % |
| Held-out tokens recognised | 22.86 % | 23.14 % |

A threshold on the derived weight was measured as the way to separate the two: a form at or below
it would count as an unverified word (left alone when typed, not preferred, not predicted;
`LexiconEligibilityConfig.weakFormMaxWeight`).

| Threshold | Non-words still trusted | Held-out types still trusted | Held-out tokens still trusted |
| ---: | ---: | ---: | ---: |
| off | 2.23 % | 16.21 % | 23.01 % |
| 4 | 0.75 % | 3.42 % | 7.62 % |
| 44 | 0.60 % | 2.59 % | 6.48 % |
| 104 | 0.39 % | 1.63 % | 4.49 % |
| 224 | 0.19 % | 0.59 % | 1.74 % |
| 404 | 0.04 % | 0.10 % | 0.41 % |

(The first row counts forms only; 294 more held-out types are entries once their joiner is
removed, which gives the 16.39 % above.) Every threshold removes real words faster than non-words: the first step alone gives up 79 % of
the held-out types to remove 66 % of the non-words. The derived weight does not separate them,
because a real form that the dictionary lacks is mostly a form of a rare root, exactly like the
non-word that lands on one. The typing and autocorrection benchmarks gave the same score on every
task with the threshold off, at 4, at 44 and at 104. The operating point is therefore **off**
(`weakFormMaxWeight = 0`); the rule stays in the code, tested, for a dictionary whose weights
separate better. What is left alone when typed (any reading, also through a rare short root) is
2.35 % of the non-words and 17.62 % of the held-out types.

Most of the accepted non-words are correct Nepali: an emphatic `ै`, a feminine genitive `की`, `कै`
or `मै` on a real noun. Whether those should count as errors is a question for a linguist
(section 8).

### Keys that cannot be found

The engine normalizes what is typed before it searches, so a stored key that normalization would
change can never be found. What was checked, and what was found:

| Keys | Found | Now |
| --- | --- | --- |
| Dictionary entries | 384 with a shaping joiner (118 ZWNJ, 136 ZWJ, 130 both) | stored under the lookup form; the build stops on such a key (`docs/linguistics/VOCABULARY_PIPELINE.md`, section 5) |
| Alias table, preferred forms | 133 with a shaping joiner | repaired by the same rule; checked by the build |
| Alias table, inputs | 153 with a joiner | correct: an input is matched against the text as typed, before joiners are removed |
| Pair table | none; every word of every pair is an entry | checked by the build |
| Romanized keys | built by the engine from the entries when the file is compiled, so they follow the entry keys | nothing to repair |
| Personal dictionary | keyed by `PersonalizationNormalizer.lookupKey`, which keeps joiners inside a word; the dictionary key drops them | `recognise` asks the user's words with the text as given and the dictionary with the lookup key; a personal word that differs from a dictionary word only by a joiner stays a separate personal word |
| Autocorrection | normalized the typed word without removing joiners, so a word typed with a joiner was "unknown" | goes through `recognise` |
| Pack word lists (`sources/packs`) | not scanned key by key; the build normalizes every admitted word with the same function as the entries | covered by the build check on the result |
| Python copy of the lookup key in `coverage_report.py` | keeps a final ZWJ after `र्`, the engine and the build do not treat the end of the word specially | reported, not changed (a measuring tool of another owner) |

