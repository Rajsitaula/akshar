# Nepali Morphology

How the keyboard recognises and builds inflected Nepali words from a root and rules, instead of
storing every form. The engine is one object, `NepaliMorphology`, in
`core/nepali-linguistics/src/commonMain/kotlin/org/akshar/linguistics/morph/`, and is shared by
typing, prediction, transliteration, glide input and voice. The authority for every rule is the
grammar reference in `docs/skills/nepali-byakaran/`.

## 1. API

| Call | Use | Notes |
| --- | --- | --- |
| `isRecognised(word, lexicon, overlay, upTo)` | Hot loops: is this a headword, a personal word or a regular form? | Section 6 has the cost. Default accepts `VARIANT` spellings. |
| `analyze(word, lexicon, overlay, upTo, weakRoots)` | Root, root class, suffix chain, confidence, spelling level, verb features | `null` for a word that is not a form of another word, headwords included |
| `generate(root, lexicon, maxRarity)` | Forms of a listed root, everyday forms first | Standard spellings only; every form reads back through `analyze` |
| `classOf(root, lexicon)` | The class the generator uses | `null` for a word that is not listed |

All calls are pure, keep no state and are safe from any thread. Words must be normalised first
(`DevanagariUnicodeComposer.normalizeDevanagari` or `NepaliWordForms.lookupKey`).

`Spelling` orders how far a form is from the standard, and `upTo` is the worst level accepted:

| Level | Example | Meaning |
| --- | --- | --- |
| `STANDARD` | `गर्छौँ`, `घरहरू` | What the reference teaches; the only level that is generated |
| `VARIANT` | `गर्छौं`, `गरुन्` | An accepted alternative |
| `JOINED` | `गर्दैछ`, `घरनै` | Two words written as one |
| `MISSPELT` | `घरहरु`, `गर्यो` | A known misspelling with one certain correction |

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

## 4. Measurements

NOT_MEASURED on the committed code. Sections 4 to 6 (recall, false accepts, generation, cost per
call) are filled in when the work is resumed.
