# Voice text processing: from recogniser output to written Nepali

Status: experimental, like the voice typing it serves. Offline, deterministic, no network; the
base rules need no model, and an optional context-aware second pass activates only when a Nepali
language model is loaded.

The on-device recogniser (`docs/architecture/VOICE_TYPING.md`) returns Nepali words without
punctuation and with the spelling the acoustic model happened to produce. This document describes
the text stage that runs after it: what it corrects, what it refuses to correct, how punctuation
is restored, and how text reaches the editor while the user is still speaking.

The stage has two parts.

- The rules live in the shared Kotlin Multiplatform module `core/nepali-linguistics`
  (`org.akshar.linguistics`). They are not speech-specific and are also used by Romanized
  transliteration, suggestions and autocorrect (`docs/LANGUAGE_ENGINE.md`, section 4.5).
- The app package `dev.patrickgold.florisboard.ime.voice.text` holds three small classes:
  `NepaliSpeechPostProcessor` (runs the rules in order over one segment), `VoiceCommitComposer`
  (the live commit model) and `VoiceTextProcessing` (hands both the lexicon the keyboard already
  has in memory).

There is one Nepali engine. The stage adds no second dictionary, no second morphology and no list
of corrected words.

## Why the raw text is wrong

Findings from the audit of the recogniser assets and the existing engine:

| Symptom | Root cause |
| --- | --- |
| `गरि्यौँ` instead of `गर्‍यौँ` | The recogniser's 512 word pieces contain `▁गरि`, `्य` and `ौँ`. CTC can emit them in a row, which puts a virama after a vowel sign. The sequence cannot be rendered. |
| `पर्यो`, `गर्यो` instead of `पर्‍यो`, `गर्‍यो` | The piece inventory has no ZWJ (U+200D), so the eyelash-ra cannot be written by the model at all. The bundled lexicon cannot settle it either: it lists both spellings for 83 words, and 158 verb pasts only without the joiner. |
| No `।`, `?`, `!`, `,` | The piece inventory has no punctuation. |
| `घर मा`, `मान्छे हरु`, `जानु पर्छ`, `गर्दैछ` | Word boundaries come from the `▁` marker of the pieces. The recogniser's own boundary pass (`ShrotaBoundaryRules`) attaches a few case markers and keeps forms such as `गर्दैछ` merged. |
| `सम्पदाक`, `मुस्कराउँदै`, `सिजनशीलता` | One vowel sign or one member of a conjunct was not emitted. |
| `उस्त`, `नरस्कर`, `धर्य` | The acoustic model heard something else. Text alone cannot recover the word. |

## Pipeline

```text
recogniser segment (raw words, no punctuation)
        |
        v
ShrotaRecognizer (worker thread, final segments only)
   ShrotaLexiconDecoder.decodeWithRivals     top text + close kept rivals (gap <= 1.0)
   ShrotaBoundaryRules.apply
   NepaliVoiceContextCorrector.repairText    optional: only when a large enough LM is loaded;
                                             repairs OOV non-words using left + right context
        |
        v
NepaliSpeechPostProcessor.processSegment(raw, wordsOfTheOpenSentence)
   1. NepaliOrthography.normalizeWord        sequence repair, eyelash-ra, plural suffix
   2. NepaliPadayog.apply                    split, then join
   3. NepaliConservativeCorrector.correct    only for tokens that are not words
      + boundary move for a token that is not a word
      + NepaliVoiceContextCorrector.repairSegment  optional: only if an LM was passed to the stage
      (then step 2 again if anything changed)
   4. NepaliGrammarPostProcessor.agreeSpokenClause
   5. NepaliNumberEngine.normalize           only when the user chose digits for dictated numbers
        |
        v
VoiceCommitComposer.onSegment / onEnd
   NepaliSentenceBoundary.decide             mark between the previous segment and this one
        |
        v
text to append at the cursor
```

Every step works on whole words. A token that is not purely Devanagari (English, digits, a token
that already carries punctuation) passes through untouched. Processing the output again changes
nothing; a test checks this for the whole evaluation corpus.

## The rule that governs every correction

A word is changed only when the grammar or the lexicon leaves exactly one answer.

- A token that is a lexicon headword, one of the user's personal words, or a regular inflection of
  a headword (`NepaliWordForms.isKnown`) is left alone, unless a grammar rule with context applies
  (joining, splitting, agreement, eyelash-ra).
- Accepted spelling variants are not turned into each other. `ठूलो` and `ठुलो`, `मीठो` and `मिठो`,
  `महत्वपूर्ण` and `महत्त्वपूर्ण` all stay as the recogniser wrote them, because each is a headword.
- A token that is not a word is replaced only by a lexicon word that is one edit away, where the
  edit is of a kind a recogniser makes, and only if that word is the single candidate or the
  neighbouring words single it out. Otherwise the token is kept: names, loanwords and rare words
  survive.

## Rules

### 1. Unicode sequence repair (`DevanagariTextNormalizer`, `NepaliOrthography.repairSequence`)

| Input | Output | Rule |
| --- | --- | --- |
| `गरि्यौँ` | `गर्यौँ` (then `गर्‍यौँ` by rule 2) | A vowel sign followed by virama and a consonant: the conjunct was meant, the sign is dropped. If only the reading that keeps the sign is a word, that reading wins. |
| `कीी`, `क््ष` | `की`, `क्ष` | Doubled signs and doubled virama. |
| `खाेज` | `खोज` | Two vowel signs that are one (`ा` + `े` is `ो`). |
| `ाम` | `आम` | A vowel sign with no base becomes the independent vowel. |
| `घर` + ZWJ | `घर` | A joiner is kept only directly after a virama. |
| `ऱ्य` | `र्‍य` | The alternate eyelash encoding. |

Well-formed text, including ZWJ and ZWNJ used to shape a conjunct, is not touched.

### 2. Eyelash-ra and reph (`NepaliOrthography.normalizeEyelashRa`)

`र्` + `य` is written with the eyelash-ra in native Nepali words and with a reph in Sanskrit loans.
The two sound the same, so the decision is morphological:

- **Verb stem rule.** If the word is a verb stem ending in `र्` followed by a past ending that
  begins with `य` (`यो`, `यौ`, `यौँ`, `योस्`), and `NepaliVerbForms` derives it from a lexicon
  infinitive, the eyelash is written: `गर्यो` to `गर्‍यो`, `पर्यो` to `पर्‍यो`, `झर्यो` to `झर्‍यो`,
  `गर्नुपर्यो` to `गर्नुपर्‍यो`. This rule overrides the lexicon, which lists many of these forms
  without the joiner.
- **Headword rule.** If the lexicon headword behind the word has the eyelash (`पुर्‍याउनु`), its
  forms get it: `पुर्याउँछ` to `पुर्‍याउँछ`.
- Everything else keeps the reph: `कार्य`, `सूर्य`, `धैर्य`, `पर्याप्त`, `आचार्य`, `सौन्दर्य`.

The same function is called for Romanized transliteration candidates, so `garyo` can no longer
surface as `गर्यो`.

### 3. Plural suffix (`NepaliOrthography.normalizePluralSuffix`)

`हरु` is rewritten as `हरू` when it is the suffix: after a known word, or before a chain of case
markers. A `हरु` at the start of a word is not a suffix and is left alone.

### 4. Joining and splitting (`NepaliPadayog`)

The authority is the project's grammar reference (`docs/skills/nepali-byakaran`, section "पदयोग र
पदवियोग"). The guards are shared with `NepaliGrammarPostProcessor`, which applies the same rules
to typed text.

| Joined | Condition |
| --- | --- |
| `घर मा` to `घरमा`, `राम ले` to `रामले`, `भाइ लाई`, `पोखरा बाट`, `साथी सँग`, `... द्वारा`, `... सित` | Case markers that never stand alone. The word before must be Devanagari and must not be a particle or a conjunction. A marker said twice (`क्षेत्रमा मा`) is not joined. |
| `राम को घर` to `रामको घर`, `... का` | Genitive, only inside a phrase. `यो को हो`, `त्यहाँ को छ` (the pronoun "who") stay apart. |
| `म भन्दा` to `मभन्दा`, `... देखि`, `... सम्म`, `... तिर` | Only after a known non-verb. `उसले भन्दा` (the converb of `भन्नु`) stays apart. |
| `मान्छे हरु ले` to `मान्छेहरूले` | Plural suffix, alone or with case markers. |
| `जानु पर्छ` to `जानुपर्छ`, `लेख्नु भयो` to `लेख्नुभयो`, `आउने छ` to `आउनेछ` | Compound verbs: `नु` + a form of `पर्नु` or of honorific `हुनु`, `ने` + `छ`. The joined form must be derivable by `NepaliVerbForms`. |
| `पुस्त कालय` to `पुस्तकालय` | Two fragments, at least one of which is not a word, that together are a lexicon word. |

| Separated | Condition |
| --- | --- |
| `गाउँदैछ` to `गाउँदै छ`, `खाएकोछु` to `खाएको छु`, `गरेकोथियो` to `गरेको थियो` | An auxiliary after a `दै` or `एको` participle is a separate word. |
| `मपनि` to `म पनि`, `घरनै` to `घर नै` | A particle glued to a word, when the glued form is not a word. |
| `घरकोलागि` to `घरको लागि` | `लागि` after the genitive. |

Deliberately not done:

- Two valid words are never joined only because the lexicon also has the compound. On the
  external transcripts this "obvious" rule would have produced `गरे र` to `गरेर` and `हुन सक्छ` to
  `हुनसक्छ`. Long compounds are a matter of style in the reference (`प्रधान न्यायाधीश` and
  `प्रधानन्यायाधीश` are both accepted), so `हिम शृङ्खला` is left as it is.
- `सँगै` is left as it came. It is the joined postposition (`साथीहरूसँगै`) and also a free adverb
  (`सँगै आउँछ`), and the text does not say which.
- `बस्नु हुन्छ` is joined only when the sentence has an honorific subject (`तपाईं`, `हजुर`, `उहाँ`,
  a noun in `ज्यू`). Without one it can mean "it is fine to sit".
- `प्रति` is not joined: it is also the preposition "per" (`किलोमिटर प्रति घण्टा`).
- English words do not take a joined case marker (`computer मा`).

### 5. Conservative correction (`NepaliConservativeCorrector`)

Runs only on tokens that are not words, with at least three letters.

1. **Same-sound edits**: `ि`/`ी`, `ु`/`ू`, `इ`/`ई`, `उ`/`ऊ`, `ँ`/`ं`, anusvara against the homorganic
   nasal consonant, `श`/`ष`/`स`, `ब`/`व`, `ण`/`न`, `ृ` against `्रि`, `ज्ञ` against `ग्य`, `ये` against
   `ए`, `क्ष` against `छ`, a final halant. Examples: `किताव` to `किताब`, `नेपालि` to `नेपाली`,
   `परिक्षा` to `परीक्षा`, `संचार` to `सञ्चार`.
2. **Near-sound edits**, only if step 1 found nothing and the token has four letters or more: one
   vowel sign missing or extra, `े`/`ै`, `ो`/`ौ`, one member of a conjunct missing or extra (most
   often a reph), a missing or extra virama or nasal sign, dental against retroflex. A candidate
   is trusted on its own only when the headword behind it has at least five letters (six for a
   headword from the unranked extended list). Examples: `अस्पतल` to `अस्पताल`, `कायक्रम` to
   `कार्यक्रम`, `पुस्तकलय` to `पुस्तकालय`.
3. **Case marker**: a ranked word of at least three letters followed by a bare `क`, `ल` or `म` lost
   the vowel sign of its marker: `नेपालक राजधानी` to `नेपालको राजधानी`, `सरकारल` to `सरकारले`. `का`
   is chosen instead of `को` before `लागि`, `बारेमा` and similar words and before a plural noun. A
   genitive is restored only before a word that is not the finite verb, and never when a
   neighbouring word makes a lexicon compound with another candidate (rule 4).
4. **Choice.** One candidate: accept. Several: accept the one that forms a ranked lexicon compound
   with a neighbour (the two words are then written joined), else the one with an attested word
   pair with a neighbour, else the only one from the ranked vocabulary. Otherwise keep the token.

A candidate must be a headword, a personal word, or a regular inflection of a ranked headword.
Inflections of the 142,000 unranked extended headwords are not accepted as targets, because that
list makes almost any string "one edit from a word".

Not attempted: aspiration swaps, transpositions, two edits, and anything on two-letter tokens.

**Boundary move.** When a token is not a word and moving the boundary with its neighbour by whole
syllables makes both sides words, the boundary is moved, provided exactly one position works and
the side that grows is a ranked headword of five letters or more.

### 6. Agreement (`NepaliGrammarPostProcessor.agreeSpokenClause`)

Recognisers drop the chandrabindu that separates persons. With an explicit subject in the clause
(which may already be committed, or typed before dictation started):

- `हामी ... जान्छौ` to `जान्छौँ`, `हामी ... गयौ` to `गयौँ`;
- `हामी ... जाउँला` to `जाऔँला`, `हामी ... पढुँला` to `पढौँला` (first person plural probable);
- `तिमी ... आउँछौँ` to `आउँछौ`;
- `म ... गए र ...` to `गएँ`, but only when the clause goes on with a word that cannot make it a
  conditional. `म गए पनि हुन्छ` and `म आए भने` are not touched, and neither is a `गए` at the end
  of a segment, because the next segment may begin with `भने`.

A first-person singular subject governs only its own clause. Speech has no punctuation, and one
segment often holds several clauses: in `मैले साथी गुमाए र बाटामा मानिसहरू बसिरहेका थिए` the first
verb becomes `गुमाएँ` and the second stays `थिए`, because its subject is `मानिसहरू`. The rule ends
the subject's reach at the first finite verb after it. Before this limit the subject stayed in
force to the end of the segment and turned later third-person verbs into first person (measured
on recogniser output, see "On recogniser output" below). Two things follow from the limit and
are accepted: a second verb that does share the subject (`म घर गएँ र खाना खाए`) is left as it was
heard, and a past form that the rule does not complete (`मैले किताब पढे र ...`, because `पढेँ` is not
in the lexicon) does not end the clause.

The disambiguations that `postProcess` applies to Romanized typing (`ma`, `khana`, `pani`, `ki`,
and `पठाउ` to `पढाउ` after `शिक्षक`) are off for speech. The `कि`/`की` rule in particular would turn
`चिया कि कफी` into `की`.

### 7. Numbers (`NepaliNumberEngine`)

Two things, both from the shared number engine (`docs/linguistics/NUMBERS.md`).

**Guard, always on.** A number word in any accepted spelling (`उनन्तीस`, `सत्ताइस`, `पच्चिस`) and any token
with a digit is never repaired into another word by rule 5, even when the lexicon does not list it. A
number word may get the dictionary's spelling of the same number (`पच्चिस` to `पच्चीस`) and nothing else:
the correction is accepted only when both forms read as the same value. The benchmark switch is
`off=protectNumbers`.

**Written form, by setting.** "Numbers in dictation" (`voice__number_style`) has three values:

| Setting | Engine style | `मैले पाँच सय रुपैयाँ तिरेँ` | `बीस जना आए` |
| --- | --- | --- | --- |
| As spoken (default) | engine not called | unchanged | unchanged |
| Digits where clearly a number | `DIGITS_WHERE_NUMERIC` | `मैले ५०० रुपैयाँ तिरेँ` | unchanged |
| Always digits | `ALWAYS_DIGITS` | `मैले ५०० रुपैयाँ तिरेँ` | `२० जना आए` |

A second switch writes `0-9` where the first would write `०-९`. The step runs on the words of one
segment after agreement and before punctuation, so the sentence mark is still decided on words. The
engine keeps no state and learns nothing. A number that a pause splits over two segments (`पाँच`,
pause, `सय`) is not joined: each segment is committed when it ends, and committed text is never
rewritten.

The default is "as spoken". The engine never changes the value of a number, so the share of right
numbers is the same in all three styles; what was measured is in "On recogniser output" below and in
`benchmarks/reports/shrota-numbers.md`.

### 8. Context-aware non-word repair (`NepaliVoiceContextCorrector`)

When a Nepali language model with a large vocabulary (`Config.minLanguageModelWords`) is loaded, a
small deterministic second pass runs on final segments (never on partial previews) on the recogniser's worker thread in
`ShrotaDictationCore` / `ShrotaRecognizer`. It is off whenever no language model is loaded. The
same pass is also wired into `NepaliSpeechPostProcessor` when a caller supplies a `languageModel`.

What it repairs and what it leaves alone:

- **Known words stay untouched.** Any token known to the lexicon or morphology
  (`NepaliWordForms.isKnown`), the user's personal overlay, or the language model's own vocabulary
  is never replaced, even if another word fits the context better. Numbers, English tokens, nukta
  tokens, names listed in the language model or lexicon, and tokens that `NepaliPadayog` splits or
  joins are left alone.
  When a rival joins a non-word to a known word after it, the known word's letters must survive at
  the end of the result; otherwise the rival is ignored.
- **The user's words are protected here, not favoured.** They reach this pass only
  (`ShrotaCoreLexicon.protectedWords`); the decoder gives them no preference.
- **Why known-word rivals are not rewritten.** Close N-best swaps between two known words,
  including same-root ending swaps, right-context-only swaps, minimum-Bayes-risk voting and
  post-text-stage whole-hypothesis rescoring, were measured on FLEURS Nepali `dev` and fell below
  the 5 fixes per harm bar (0.5 to 3.8 fixes per harm). Keeping every known word protects right
  words one sound away from a more common word.
- **Candidates for a remaining Devanagari non-word.**
  1. Close alternatives from the single decoder beam search (`ShrotaLexiconDecoder.decodeWithRivals`,
     score gap `<= 1.0`, at most 7 rivals), aligned word-for-word against the top segment
     (including 1-to-2 splits and 2-to-1 merges for spans containing a non-word).
  2. One-edit acoustic confusions: same-sound and near-sound edits for tokens of at least 3 base
     letters, plus aspiration and single-vowel swaps for tokens of at least 4 base letters.
     Voicing/place swaps, consonant deletions and consonant-skeleton edits failed the 5:1 bar and
     are not generated.
- **Left and right context scoring.** Every candidate must be both in the language model and
  eligible for autocorrection in the lexicon (or a user personal word; blocked and, unless
  allowed, offensive entries are excluded). Candidates are scored with both left and right
  trigram context (`ln P(w_i | w_{i-2}, w_{i-1})` plus the next two words and segment-end
  probability), which left-to-right decoding cannot see. A confusion edit wins only when its
  language-model gain is at least `2.0` and it leads any runner-up by at least `1.0`.
- **Bounded work, zero state.** At most 8 non-word slots are inspected per segment, confusion
  generation skips tokens over 24 characters and caps at 32 candidates per word, rival alignment
  skips segments over 96 words, and a bounded second convergence pass checks only neighbours
  within 2 words of a repaired word so calling the pass twice changes nothing. No text is stored
  and nothing is logged.

## Punctuation (`NepaliSentenceBoundary`)

Marks are placed only at segment boundaries, that is at pauses the recogniser already found, and
at the end of dictation. A pause alone never produces a mark.

| Mark | Needs |
| --- | --- |
| `।` | The clause before the pause ends in a finite verb or copula (after final particles such as `नि`, `है`, `रे`, `पो`), the pause is at least 500 ms, and the next clause does not continue the sentence. Continuations: a first word such as `र`, `अनि`, `कि`, `भने`, `पनि`, `किनभने`, `जसले`, or any form of `भन्नु` (the clause before was quoted speech). |
| `?` | A sentence end as above, plus a question signal: an interrogative word (`के`, `को`, `किन`, `कसरी`, `कहाँ`, `कहिले`, `कति`, `कुन`, `कता`, `कस्तो`, with case markers) that is not followed by `पनि`, is not in a sentence with `थाहा`, `भन्ने`, `भनेर`, `भनी`, and belongs to the final clause (see below); or a final `है` after a verb that is neither first person nor imperative; or an alternative (`जान्छौ कि जाँदैनौ`, `हो कि होइन`); or, at the end of dictation only, a final `र` or `कि`. Spoken questions that end in a participle (`तिमी कता हिँडेको`, `हामी कहिले भेट्ने`) and `खान्छौ कि कफी` are covered too. |
| `!` | An interjection that stands alone (`ओहो`, `आहा`, `वाह`, `स्याबास`, `छि`, `धत्`), an interjection followed by a clause with `कति`, `कस्तो` or `क्या`, and the surprised `कति ... रहेछ`. |
| `,` | Before `तर`, `त्यसैले`, `तैपनि`, `नत्र`, `त्यसकारण`, `बरु` after a finite clause; after a subordinate clause opened by `जब`, `जहाँ`, `जसले`, `जो`, `जुन`, `यदि`; after an answer or greeting word alone (`हो`, `होइन`, `हजुर`, `अँ`, `ल`, `नमस्ते`, `धन्यवाद`); after a term of address (`आमा`, `दाइ`, `साथी`, a noun in `ज्यू`) when the next clause speaks to a second person. No comma before `किनभने`. |

Forms that are finite in one reading only are treated with care: `गए` ends a sentence when the
subject is plural or honorific (`उनीहरू`, a noun in `हरू`, two subjects joined by `र`, `सबैले`)
and the next clause does not begin with `भने` or `पनि`; a bare imperative stem (`हेर`, `सोध`)
ends a sentence only with a particle (`हेर त`, `सोध न`).

An interrogative word belongs to the final clause (`asksInFinalClause`) only when all of this
holds: it is the first or second word of the sentence or one of its last seven words; no finite
verb stands between it and the final verb (`कति ठूलो थियो र ...` is not a question); and it does
not come directly after the complementizer `कि` (`प्रश्न गर्‍यो कि के ...`). In a long sentence an
interrogative word far from the end is usually a relative, an indefinite or part of an embedded
question, and the sentence is a statement. The price is known and not measured: a real question
whose question word sits in the middle of a long sentence now gets `।`. The rule was written
after the measurement in "On recogniser output" below found every `?` on FLEURS wrong.

Quotation marks are not produced. The start of quoted speech cannot be found reliably, and the
commit model below could not place an opening mark after the fact. What the stage does do is keep
the quoted verb and `भन्यो` together: `उसले भोलि आउँछु भन्यो` gets no mark before `भन्यो`.

Known misses, all of them measured in the evaluation below: questions asked by intonation only
(`तिमीले गृहकार्य गर्‍यौ?`), sentences without a verb (`भर्खरै आएको।`, `धन्यवाद!`), commas in
lists, and commas between two finite clauses (the stage writes `।`, which is also correct).

## Live commit model (`VoiceCommitComposer`)

The editor only accepts appended text, and the punctuation after a segment depends on the segment
that follows it. The composer therefore commits the mark of a segment together with the next
segment:

```kotlin
class VoiceCommitComposer(processor: NepaliSpeechPostProcessor, textBeforeCursor: String) {
    fun onSegment(rawText: String, silenceBeforeMs: Int, forcedSplit: Boolean): String
    fun onEnd(cancelled: Boolean): String
}
```

| Call | Returns (commit as it is) |
| --- | --- |
| `onSegment("आज पानी परिरहेको छ", 0, false)` | `आज पानी परिरहेको छ` |
| `onSegment("त्यसैले म घरमै बसेको छु", 900, false)` | `, त्यसैले म घरमै बसेको छु` |
| `onSegment("तिमी कहाँ जाँदै छौ", 1200, false)` | `। तिमी कहाँ जाँदै छौ` |
| `onEnd(false)` | `?` |

Guarantees, each covered by a test in `VoiceCommitComposerTest`:

- Append only. Nothing returned earlier is ever changed, and the text committed after `n`
  segments is a prefix of the text committed after `n + 1`.
- `onSegment` returns the mark and the space that close the previous segment, then the new
  segment with no trailing separator. `onEnd` returns the closing mark, or an empty string.
- `textBeforeCursor` decides the leading space of the first segment (none in an empty field, after
  whitespace or after an opening bracket or quote) and is read as context: its words after the
  last sentence-ending mark count as the beginning of the open sentence, so a verb dictated after
  a typed `हामी` agrees with it. Text typed before dictation is never punctuated.
- A mark is never placed after another mark, whether that mark was typed, committed earlier, or
  came inside the recogniser text.
- `forcedSplit = true` means the boundary before this segment was cut by the recogniser in
  continuous speech (segment length limit), not found at a pause. No mark is placed there. If the
  last committed word and the first new word are only together a word, the new half is appended
  without a space (`विश्ववि` + `द्यालयमा`). No other correction crosses the cut.
- `onEnd(true)` (cancelled) and a session that committed nothing return an empty string.
- The composer keeps only the words of the sentence in progress (at most 48). It stores no audio
  and nothing persistent.

## Integration contract

For the code that wires the composer into the voice panel:

1. Call `AksharLinguisticsStore.ensureLoaded(context)` before dictation, as suggestions already
   do. Then `VoiceTextProcessing.newComposer(textBeforeCursor)` gives a composer bound to
   `AksharLinguisticsStore.nepaliLexicon` and `AksharLinguisticsStore.userOverlay`. Nothing is
   loaded a second time. If the full lexicon is not loaded yet the stage still runs on the
   built-in starter lexicon and simply corrects less.
2. Create one composer per dictation session, with a few hundred characters of text before the
   cursor. Call it from one thread.
3. For every final segment call `onSegment(text, silenceBeforeMs, forcedSplit)` and commit the
   returned string unchanged. `silenceBeforeMs` is the silence between the end of the previous
   segment's speech and the start of this one. With the current endpoint setting every unforced
   boundary carries at least 700 ms.
4. When the session ends call `onEnd(cancelled)` and commit the result.
5. Pass the recogniser text after `ShrotaBoundaryRules`, or before it: the stage does not depend
   on that pass. Where the two disagree the stage wins because it runs later; it separates
   `गर्दैछ` and `गरेकोछ`, which the boundary rules keep merged.
6. Partial (not yet final) hypotheses are not to be passed to the composer.

The stage must not be used for English dictation; it leaves Latin tokens alone but its marks are
Nepali.

## Evaluation

Method (`VoiceTextEvaluationTest`): a punctuated dictation is cut at its marks and at marked
pauses, the marks are removed, and the pieces are fed to the composer as segments (1200 ms after
a sentence, 600 ms after a comma, 800 ms at a pause that carries no mark). The mark placed at
each boundary is compared with the removed one. Every changed word counts as a harmful edit,
because the input was correct.

All numbers below were measured on a Raspberry Pi 5 (JDK 17, `kotlinc` 2.3.20 output, the bundled
`akshar_ne_v1.akd`). Nothing here is an Android measurement.

### Own corpus

125 dictations, 216 sentences, 277 segment boundaries, 948 words, all written for this test (`VoiceTextEvaluationCorpus`): everyday statements, questions, answers, greetings, commands, quoted speech, conditionals, lists, names and a few English words.

| Mark | Precision | Recall | Correct | Wrong or extra | Missed |
| --- | --- | --- | --- | --- | --- |
| `।` | 0.924 | 0.952 | 157 | 13 | 8 |
| `?` | 0.969 | 0.795 | 31 | 1 | 8 |
| `!` | 1.000 | 0.750 | 9 | 0 | 3 |
| `,` | 0.893 | 0.676 | 25 | 3 | 12 |

- Marks placed at a pause that carries none in the reference: 0 of 24.
- Harmful edits on correct text: 0 of 948 words, 0 of 125 dictations.

Where it does badly: question recall. Yes or no questions asked only by intonation
(`तपाईंले खाना खानुभयो`) get `।`. Commas between two finite clauses become `।`, list commas are
missed, a term of address is not followed by a comma unless the next clause addresses a second
person, and a sentence that ends without a verb gets no closing mark. The precision floors of the
regression test sit just below these values.

### External transcripts (FLEURS Nepali, dev and test, read-only)

489 unique sentences from the raw punctuated column of `dev.tsv` and `test.tsv`, 897 segment boundaries, 9066 words. This is written news and encyclopedia prose read aloud, not dictation, with long sentences and many foreign names. The files were read, never changed or copied into the repository; the test runs only when `AKSHAR_VOICE_EVAL_FLEURS` points at them.

| Mark | Precision | Recall | Correct | Wrong or extra | Missed |
| --- | --- | --- | --- | --- | --- |
| `।` | 0.934 | 0.909 | 510 | 36 | 51 |
| `?` | n/a | 0.000 | 0 | 0 | 1 |
| `!` | n/a | 0.000 | 0 | 0 | 2 |
| `,` | 0.821 | 0.097 | 32 | 7 | 297 |

- Marks placed at a pause that carries none: 2 of 4.
- Words changed: 206 of 9066 (2.3%), in 121 of 489 sentences.

The reference was taken as correct, so the test counts every changed word. The 206 words fall
into 162 changed places. Sorted by a script into kinds, and then read one by one (the judgement
of right and wrong below is the author's reading, not a second reference):

| Kind | Places | Examples |
| --- | --- | --- |
| Same-sound respelling to the lexicon headword | 92 | `कानून` to `कानुन`, `विपरित` to `विपरीत`, `संचार` to `सञ्चार`, `पुरूषहरूले` to `पुरुषहरूले` |
| Joined or separated by rule 4 | 45 | `सक्नु पर्ने` to `सक्नुपर्ने`, `सिंह ले` to `सिंहले`, `गर्दैछन्` to `गर्दै छन्` |
| Joiner only | 12 | a stray ZWNJ at the end of a word removed (8), `गर्यो` to `गर्‍यो` (4) |
| Other single edits | 13 | `आपतकालीन` to `आपत्कालीन`, `उलङ्घन` to `उल्लङ्घन`, `अत्याधिक` to `अत्यधिक`, `भन्छन` to `भन्छन्` |

- Plainly wrong, 7 places: `बुशका` to `बुसका` (a name), `सेटअपहरू` to `सेन्टअपहरू`, `क्याल्सियम` to
  `क्याल्सीयम`, `टाइहरू` to `टाईहरू`, `पोल्यान्डका` and `पोल्यान्डमा` to `पोल्याण्ड...`, `अन्टार्कटिक` to
  `अन्टार्कटिका`. In each case the transcript's word is missing from the lexicon and a listed word,
  sometimes a poor one, sits one edit away.
- Debatable, 9 places: `श` to `स` in loanwords (`ब्रिटिश` to `ब्रिटिस`, `स्टेशनबाट` to `स्टेसनबाट`,
  `पोशाक` to `पोसाक`, `स्पेनिश`, `एसोसिएशन`, `क्रिश्चियन`). The lexicon lists only the `स` spelling;
  many writers use `श`.
- Unclear, 2 places (`सिउडि`, and a typing slip in the transcript itself).
- The other 144 places replace a spelling the lexicon does not have with the headword, or apply
  the joining rules of the grammar reference.

So the measured rate of changed words on this set is 2.3%; by the reading above the share that
is plainly wrong is 7 of 162 places, and 16 of 162 when the debatable ones are counted.

Where it does badly: commas. Recall is under ten percent, because almost all commas in this prose
sit inside lists and between phrases where the grammar gives no reliable signal, and the stage
does not guess. There are too few `?` and `!` in the set to say anything about them. Before the
final-clause condition the stage placed two `?` on this set and both were wrong (`।` was then
508 correct, 53 missed). The condition was written with these sentences in view, so their
absence now is not independent evidence.

### On recogniser output

The two evaluations above feed the stage correct text. What it does to the text the recogniser
really emits was measured with the benchmark harness (`benchmarks/shrota/`, text stage hook
`ShrotaBenchAksharTextStage`) on all FLEURS Nepali clips: every segment with its real pause
goes through `VoiceDictationWriter`, `VoiceCommitComposer` and `NepaliSpeechPostProcessor`, as
on the phone, with an empty text field and no personal dictionary. Raspberry Pi 5, desktop JVM.
Recognition, segments and the word-level rules are from commit `7160f707`; the marks are from
the text stage replayed on the same segments at commit `b2ad3ae9`, which has the final-clause
condition for `?`. Not an Android measurement. Full method and every table:
`benchmarks/reports/voice-benchmark-comparative.md`.

| | FLEURS test (726 clips, 13,349 words) | FLEURS dev (305 clips, 5,203 words) |
| --- | --- | --- |
| Normalized WER before and after the word-level rules | 31.76% to 31.49% | 31.64% to 31.48% |
| Change, with 95% interval | -0.27 points (-0.46 to -0.09) | -0.15 points (-0.46 to +0.15) |
| Word errors, net | -36 | -8 |
| Clips changed, edits | 92, 109 | 40, 45 |
| Strict WER change from the marks | -4.28 points | -4.71 points |
| `।`: precision, recall | 0.993, 0.780 | 0.989, 0.851 |
| `?` placed, right (in the reference) | 0, 0 (1) | 0, 0 (0) |
| `?` placed, right, before the final-clause condition | 5, 0 | 4, 0 |
| `,` placed | 0 | 0 |

All 109 edits on test were read one by one (one reader): 59 fixed an error, 5 broke a correct
word, 6 are debatable, 16 are neutral (two acceptable spellings, or a reference that does not
follow the grammar reference), 23 changed a wrong word into another wrong word. Plainly harmful
edits are 4.6% of edits, 0.37 per 1,000 recognised words. By family, trusting the reference:
correction nets -33 word errors on test and -10 on dev, joining -3 and +4, and the eyelash-ra is
invisible to normalized WER because joiners are removed.

What this shows:

- The stage is a small help for words on held-out recogniser output and does no net harm. On
  dev its gain does not exclude zero.
- Its closing `।` is reliable: 665 of the 720 test clips that end in `।` get it.
- Before the final-clause condition every `?` it placed on this data was wrong (9 of 9, dev and
  test). Each was a long statement that contains a question word. With the condition it places
  none, and the 9 clips end in `।` as their references do. No other stage and no other clip
  changed.
- That is not held-out evidence. The condition was designed after reading those 9 failures
  from both FLEURS splits, so FLEURS has no unseen data for it. FLEURS has one real question in
  1,031 clips (a tag question without a question word, missed before and after), so the recall
  of the stricter rule on spoken questions is unknown until the question prompts of the
  recording manifest are recorded. On the own corpus above question precision and recall did
  not move (0.969, 0.795).
- Commas and sentence ends inside a clip are not tested: the readers make almost no pauses
  (13 pauses in 1,031 clips, all inside a sentence, none given a mark).
- Plainly harmful edits: `क्याल्सियम` to `क्याल्सीयम`, `बङ्गलादेशी` to `बङ्गलादेश`, `कस्ता देखि` to
  `कस्तादेखि`. Debatable: `गरिने छैन` to `गरिनेछैन`, `क्रिश्चियन` to `क्रिस्चियन`.

The one change made after this measurement is the own-clause limit of first-person agreement
(section 6 above). It was chosen on dev, where it removes two wrong `थिएँ` in one clip, and it
changes none of the 726 test clips.

### Context-aware second pass (FLEURS dev, pruned `open-sa` language model)

Measured on the stored FLEURS Nepali `dev` acoustic frames (305 recordings, 318 segments, 5,216
reference words) with the pruned 3-gram `open-sa` model (`ne-open-sa-3g-p1e-6g.aklm`, 2.48 MB,
94,301 words) active in shallow fusion (`ShrotaDecoderConfig.LANGUAGE_MODEL`), on a Raspberry Pi
5 (Linux aarch64, JDK 17 server JVM, desktop JVM, not an Android device). Reproducible via
`benchmarks/shrota/run_context_eval.sh`. FLEURS `test` and `v3_heldout` were not opened or scored.

Remaining errors at the `live` baseline (30.89% WER, 1,611 word errors; shipped `grammar` stage
30.71% WER, 1,602 word errors):

| Error kind | Count | In kept 8-best | One acoustic confusion away |
| --- | ---: | ---: | ---: |
| `real_word_wrong_for_context` | 406 | 48 | 70 |
| `non_word` | 261 | 33 | 53 |
| `name` | 212 | 20 | 31 |
| `number` | 164 | 13 | 17 |
| `split_or_merged` | 138 | 26 | 0 |
| `ending_or_agreement` | 125 | 16 | 52 |
| `spelling_variant` | 86 | 16 | 84 |
| `deletion_other` | 132 | 15 | 0 |
| `insertion_other` | 87 | 0 | 0 |
| Total | 1,611 | 187 | 307 |

Sentence-disjoint split-half cross-validation (Half A vs Half B; acceptance requires at least 5
fixes per harm on the held-out half and a lower WER on both halves; `f/h/w` = wrong-to-right /
right-to-wrong / wrong-to-other-wrong):

| Mode (vs shipped `grammar` baseline: A 29.48%, B 32.02%, All 30.71%) | Half A `f/h/w` | WER A (dErr) | Half B `f/h/w` | WER B (dErr) | All `f/h/w` | WER All |
| --- | --- | ---: | --- | ---: | --- | ---: |
| Shipped worker+text (`Config.DEFAULT`) | 8/0/15 (inf) | 29.22% (-7) | 13/0/15 (inf) | 31.54% (-12) | 21/0/30 (inf) | 30.35% |
| Shipped worker only (vs `live` 30.89%) | 9/0/15 (inf) | 29.56% (-8) | 13/0/15 (inf) | 31.54% (-11) | 22/0/30 (inf) | 30.52% |
| Text-stage only, no N-best rivals | 5/0/7 (inf) | 29.30% (-5) | 5/0/6 (inf) | 31.82% (-5) | 10/0/13 (inf) | 30.52% |
| CV: chosen on A, read on B (`gap=1.0, multi=true, SNAv4`, PASS) | 8/0/15 (inf) | 29.22% (-7) | 13/0/15 (inf) | 31.54% (-12) | 21/0/30 (inf) | 30.35% |
| CV: chosen on B, read on A (`gap=1.0, multi=false, SNAv3`, PASS) | 6/1/14 (6.0:1) | 29.30% (-5) | 13/0/12 (inf) | 31.50% (-13) | 19/1/26 (19.0:1) | 30.37% |

Sanity checks:

- Unpruned `ne-open-sa-3g.aklm` (4.22 MB): shipped `Config.DEFAULT` scores 18/0/28 vs `grammar`
  (A 8/0, 29.82% to 29.56%; B 10/0, 31.86% to 31.46%; All 30.81% to 30.48%).
- Own corpus (`VoiceTextEvaluationCorpus`, 125 correct dictations, 948 words) with the pruned
  `open-sa` model attached: 0 harmful edits of 948 words, 0 differences from the no-LM stage.
- Idempotency on FLEURS `dev`: 0/305 clips changed on a second worker-pass call (same context and
  rivals), 0/305 changed on a second `NepaliSpeechPostProcessor` call with the LM, and 0/305
  changed when no LM is loaded.
- Second-pass latency (`NepaliVoiceContextCorrector.repairText` on FLEURS `dev`, 5 timed passes
  after 2 warm-ups, n = 1,590 segments, Raspberry Pi 5 desktop JVM): mean 0.17 ms (174 us), p50
  0.15 ms (146 us), p95 0.48 ms (480 us), p99 0.68 ms (675 us), max 1.19 ms (1,187 us). Time and
  memory on an Android device: `NOT_MEASURED`.

### Cost

Measured with a separate benchmark program (not part of the repository) on the same
Raspberry Pi 5, JDK 17 server VM, one thread, lexicon already loaded, after warm-up passes.
The external column runs every line of the two files (1,031 lines, duplicates included), cut at
the marks as in the evaluation.

| | Own corpus | External transcripts |
| --- | --- | --- |
| Segments | 277 | 1835 |
| Words per segment | 3.4 | 10.3 |
| First pass, cold JIT | 831 us per segment | 2629 us per segment |
| Warm mean | 142 us | 1056 us |
| Warm p50 | 137 us | 242 us |
| Warm p95 | 252 us | 4404 us |
| Warm p99 | 349 us | 7358 us |
| Warm max | 1196 us | 16265 us |
| Allocated per segment | 10 KiB | 318 KiB |
| Used heap added by the stage (after GC, after the first pass) | 973 KiB | 968 KiB |

The time goes to candidate generation for tokens that are not words; a segment of known words
costs little. The stage keeps no dictionary of its own. The heap it adds (about 1 MiB here, not
broken down further) is small next to the lexicon the keyboard already holds for suggestions
(8 MiB of used heap in this JVM with the 193,423 entries loaded).

Time and memory on an Android device: `NOT_MEASURED`.

## What the stage cannot do

- It cannot recover a word the acoustic model replaced by another word or by a non-word with no
  close lexicon neighbour (`उस्त`, `नरस्कर`). That is the recogniser's work.
- It cannot choose between two valid words (`कृषकहरूको` and `कृषकहरूले`, `शक` and `सक`).
- It does not decide between a non-word's several neighbours without a language model (`धर्य`:
  `धैर्य`, `धार्य`, `धुर्य` are all headwords of equal rank). With a language model loaded,
  `NepaliVoiceContextCorrector` picks a neighbour only when left and right context give a clear
  margin.
- The lexicon has gaps and noise. A correct word that is missing from it and sits one edit from a
  listed word can be changed; the external transcripts show how often (see above).
- Punctuation inside a segment is never produced.
- It cannot repair a misheard number. `तेइस` heard for `तीस` is a valid number word and stays; with a
  digit style it is written `२३`, which looks exact and is wrong.

## Files

| Path | Content |
| --- | --- |
| `core/nepali-linguistics/src/commonMain/kotlin/org/akshar/linguistics/DevanagariTextNormalizer.kt` | Sequence repair. |
| `.../NepaliVerbForms.kt` | Verb paradigm, finiteness, person. |
| `.../NepaliWordForms.kt` | Known-word test. |
| `.../NepaliOrthography.kt` | Eyelash-ra, plural suffix. |
| `.../NepaliConservativeCorrector.kt` | Correction of non-words. |
| `.../NepaliVoiceContextCorrector.kt` | Context-aware second pass for OOV non-words using a language model and optional close N-best rivals. |
| `.../NepaliPadayog.kt` | Joining and splitting. |
| `.../NepaliSentenceBoundary.kt` | Punctuation decisions. |
| `.../NepaliGrammarPostProcessor.kt` | `agreeSpokenClause`, shared joining guards. |
| `app/src/main/kotlin/dev/patrickgold/florisboard/ime/voice/shrota/` | `ShrotaLexiconDecoder.decodeWithRivals`, `ShrotaRecognizer`, `ShrotaDictationCore` worker-thread second pass. |
| `app/src/main/kotlin/dev/patrickgold/florisboard/ime/voice/text/` | `NepaliSpeechPostProcessor`, `VoiceCommitComposer`, `VoiceTextProcessing`. |
| `core/nepali-linguistics/src/commonTest/kotlin/org/akshar/linguistics/NepaliSpeechTextRulesTest.kt` | Rule tests on the starter lexicon. |
| `core/nepali-linguistics/src/commonTest/kotlin/org/akshar/linguistics/NepaliVoiceContextCorrectorTest.kt` | Context-aware second pass safety, disambiguation and idempotency tests. |
| `app/src/test/kotlin/dev/patrickgold/florisboard/ime/voice/text/` | Processor, composer and evaluation tests on the bundled lexicon. |
| `benchmarks/shrota/ShrotaContextEval.kt`, `run_context_eval.sh` | Reproducible FLEURS `dev` error analysis, split-half cross-validation and latency evaluation. |
