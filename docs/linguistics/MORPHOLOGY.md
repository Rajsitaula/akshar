# Nepali Morphology

How the keyboard recognises and builds inflected Nepali words from a root and rules, instead of
storing every form. The engine is one object, `NepaliMorphology`, in
`core/nepali-linguistics/src/commonMain/kotlin/org/akshar/linguistics/morph/`, and is shared by
typing, prediction, transliteration, glide input and voice. The authority for every rule is the
grammar reference in `docs/skills/nepali-byakaran/`.

## 1. API

| Call | Use | Notes |
| --- | --- | --- |
| `isRecognised(word, lexicon, overlay, upTo)` | Hot loops: is this a headword, a personal word or a regular form? | Section 4 has the cost. Default accepts `VARIANT` spellings. |
| `analyze(word, lexicon, overlay, upTo, weakRoots)` | Root, root class, suffix chain, confidence, spelling level, verb features | `null` for a word that is not a form of another word, headwords included |
| `generate(root, lexicon, maxRarity)` | Forms of a listed root, everyday forms first | Standard spellings only; every form reads back through `analyze` |
| `classOf(root, lexicon)` | The class the generator uses; `MARKER` for `हरू`, `को`, `मा` and other bound markers | `null` for a word that is not listed |
| `NepaliFormGenerator.forms(lemma, class, options, sink)` | Forms of a lemma that is listed nowhere, from its word class alone | Section 5. Returns a `Refusal` instead of guessing |

All calls are pure, keep no state and are safe from any thread. Words must be normalised first
(`DevanagariUnicodeComposer.normalizeDevanagari` or `NepaliWordForms.lookupKey`).

`Spelling` orders how far a form is from the standard, and `upTo` is the worst level accepted:

| Level | Example | Meaning |
| --- | --- | --- |
| `STANDARD` | `गर्छौँ`, `घरहरू` | What the reference teaches; the only level that is generated |
| `VARIANT` | `गर्छौं`, `गरुन्` | An accepted alternative |
| `JOINED` | `गर्दैछ`, `घरनै` | Two words written as one |
| `MISSPELT` | `घरहरु`, `गर्यो`, `उनीको` | A known mistake with one certain correction |

`confidence` is a rule-based weight, not a probability: 0.95 a ranked verb, 0.9 a ranked noun, 0.6 an
unranked root, 0.5 to 0.7 a derived word, 0.4 a short unranked verb, 0.3 a short unranked noun.

`weakRoots` (off by default, and never on in `isRecognised`) also believes the short unranked roots
described in section 2. It answers "should this word be left alone?", where believing too much is the
safe side. It must not be used to prefer a word over another one.

### How each feature should call it

| Feature | Call |
| --- | --- |
| Voice decoder | `isRecognised(word, lexicon, overlay)`, memoised per word. `isValidInflectedDevanagari`, which it calls today, still works but is the lenient check |
| Autocorrect ("leave this word alone") | `NepaliMorphologyEngine.isValidInflectedDevanagari` (`upTo = JOINED`, `weakRoots = true`) |
| Autocorrect ("is this a good correction?") | `isRecognised(word, lexicon, overlay)`; do not offer a word whose analysis has `isDerived` |
| Text repair (`NepaliOrthography`, `NepaliPadayog`) | `NepaliWordForms.describe`, which accepts all levels and weak roots because these stages repair them; `lemma` is `null` for derived words |
| Sentence boundary, agreement | `NepaliVerbForms.analyze` (finiteness, person, negation) |
| Prediction | `generate(root, lexicon, maxRarity = 0)` and rank by the language model; do not show rarity 1 or 2 without a frequency |
| Transliteration, glide | Rank candidates higher when `analyze` gives a chain; weight by `confidence` |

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
| `unanalysed` | None of these. A known mistake still has a stem, and its rule-id ends in `@MISSPELT` or `@JOINED` | `गर्यो`, `जाँदैछ` |

- `@VARIANT` marks an accepted alternative spelling. The rule-id is the one the generator writes, so observed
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

## 8. Questions for a linguist

The generated vocabulary data has a review file with counts and examples. The questions are the `UnsureRule`
texts and these:

- Do mass and abstract nouns take `हरू` in good Nepali when one writer has used it once? One occurrence opens the
  whole plural today.
- Are postpositions such as `विरुद्ध`, `अन्तर्गत`, `सम्बन्धी` joined after a plural (`मठहरूविरुद्ध`)?
- May a passive or an intransitive verb take the honorific `-नुहुन्छ` (`उनिनुहुन्छ`)? It is formed regularly and rarely said.
- Is `उनीले` an accepted variant of `उनले`? The engine accepts it and does not make it.
