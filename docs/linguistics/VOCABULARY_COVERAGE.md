# Vocabulary coverage

How much of real Nepali text the shipped Akshar vocabulary knows, and what the unknown words are.
These are the baseline figures, taken before any change to the dictionary.

- Lexicon: `akshar_ne_v1.akd`, sha256 `071c162186492c29...`, 193,423 words.
- Measured 2026-12-24 on a Raspberry Pi 5 with a desktop JVM. These are not Android measurements,
  but the lookup code is the app's own Kotlin.
- Tool: `tools/dict-pipeline/coverage_report.py`.
- **The data in this lexicon that derives from the Nepal Academy's Brihat dictionary has since been
  quarantined by the owner.** These figures describe the lexicon as shipped on the measurement
  date. Coverage with the open 50,000-row list (`akshar_ne_v1.tsv`) alone is `NOT_MEASURED`.

## Main findings

1. On 6.3 million words of Nepali Wikipedia the decoder knows 89.01% of tokens. 10.99% of tokens
   are unknown and 52.28% of sentences hold at least one unknown word.
2. The figure of 62.7% of FLEURS test sentences containing an unknown word is reproduced
   (62.67%) with the typing definition of "known". With the voice decoder's definition it is
   67.08%.
3. **Spelling is the largest single cause.** On a 10.8 million word web sample, 26.7% of all
   unknown tokens become known when one spelling feature is changed (`संग` to `सँग`, `शुरु` to
   `सुरु`, `अंक` to `अङ्क`). `लागू`, `कानून`, `कांग्रेस` and `संक्रमित` are all unknown as
   written.
4. More than half of the frequent unknown tokens are not missing vocabulary. Of the top 1,500
   unknown types of Wikipedia, 53.3% of tokens are spelling variants, misspellings, inflected
   forms, compounds, tokenisation artefacts or another language.
5. The real gaps are mostly names (people, places, organisations), loanwords and code-switched
   English, plus a few small closed sets such as Gregorian month names (`अगस्ट` is unknown).

## Method

### What "known" means

The app asks two different questions, and both are reported.

| Definition | Code | Used by |
| --- | --- | --- |
| `decoder` | `ShrotaCoreLexicon.contains`: a lexicon entry that is not flagged offensive, or a word of 3 or more characters that `NepaliMorphologyEngine` accepts | voice decoder |
| `typing` | `NepaliWordForms.isKnown`, which accepts more inflections | voice text stage, conservative corrector, padayog, `ShrotaBench --word-info` |

The `word-coverage` subcommand of `AksharBenchmarkCli` loads the `.akd` file the way the app does
and answers both, with the reason (lexicon with flags and frequency tier, morphology with root and
suffix, or unknown). The decoder figure is the headline one.

`ShrotaCoreLexicon` itself lives in the Android app module, so the CLI repeats its rule.
The two were compared by compiling `ShrotaCoreLexicon.kt` against the core module. They agreed on
every word of the four benchmark texts and on all but 2 of 393,460 Wikipedia types (`पहंेलो`,
`बंैक`, where the nasal mark is typed before the vowel sign): the CLI reordered the marks before
the lookup and the decoder does not. The CLI now looks a word up as written. **The figures in this
document were measured before that change**, which can move only words with misordered marks.

### Tokenisation

Unicode NFC. BOM, ZWSP, word joiner and soft hyphen are deleted. A token is a run of Devanagari
letters, signs, digits and joiners, a run of Latin letters, or a run of ASCII digits. Everything
else, including danda, hyphens and apostrophes, separates tokens. A token with a digit is a number
and a Latin token is Latin: both are counted and neither is judged. ZWNJ and ZWJ are removed from a
word except the ZWJ of the eyelash ra (`र्‍`). Nothing else is repaired, so a misspelt or legacy
form counts as unknown, as it would in the app.

A unit is one record of a source: a sentence of a wiki page, a corpus line or a benchmark
reference.

### Texts

| Name | Text | Licence | Role |
| --- | --- | --- | --- |
| `newiki` | Nepali Wikipedia dump 2026-12-01, article pages, markup stripped | CC BY-SA 4.0 and GFDL | development |
| `indiccorp_sample` | every 6th line of a 1.2 GB spaced sample of IndicCorp v2 `ne` (web text) | CC0 1.0 on the dataset card; the publisher does not own the web text | development, counts only |
| `openslr54` | OpenSLR 54 Nepali speech transcripts | CC BY-SA 4.0 | development |
| `globalvoices` | OPUS GlobalVoices v2018q4 Nepali (news and blogs) | CC BY 3.0 | development |
| `tatoeba` | Tatoeba Nepali sentences | CC BY 2.0 FR, part CC0 | development |
| `commonvoice` | Common Voice Nepali sentence collector | CC0 1.0 | development |
| `fleurs_dev` | FLEURS `ne_np` dev references | CC BY 4.0 | development |
| `fleurs_test` | FLEURS `ne_np` test references | CC BY 4.0 | diagnostic only |
| `manifest` | 668 prompts of `akshar-realworld-v0.1.0.jsonl` | in the repository | diagnostic only |
| `datasets` | targets of `benchmarks/datasets/**` | in the repository | diagnostic only |

The Leipzig `nep_news_2020_100K` corpus was asked for and is **NOT_MEASURED**: the Leipzig
download host did not accept a connection from this machine in repeated attempts. Wikipedia is the
text classified below. It is encyclopaedic, so it says little about conversation, and it holds many
bot-like articles (seven forms of `उपजिल्ला` alone make 5,798 unknown tokens).

No word of a benchmark reference was added to anything.

### Running it again

```bash
python3 -B tools/dict-pipeline/coverage_report.py \
    --classpath "$AKSHAR_CLI_CLASSPATH" \
    --source newiki=wiki:newiki-20261201-pages-articles.xml.bz2 \
    --source fleurs_dev=tsv:2:fleurs/dev.tsv \
    --source fleurs_test=tsv:2:fleurs/test.tsv --diagnostic fleurs_test \
    --out-dir reports/coverage
```

Add `--variants` for the respelling check, and further sources with `text:`, `tsv:` or
`leipzig:`. `--compare-akd second.akd` measures two lexicon builds on the same text and lists the words that
became known or unknown.

The full outputs (per-word tables) are kept outside the repository, under
`.akshar-ling-data/reports/coverage/`.

## Results

| Source | Units | Word tokens | Types | Definition | Token cov. | Type cov. | Unknown rate | Units with an unknown word | Unique units with one |
| --- | ---: | ---: | ---: | --- | ---: | ---: | ---: | ---: | ---: |
| newiki | 596,679 | 6,347,940 | 393,460 | decoder | 89.01% | 35.73% | 10.99% | 52.28% | 62.17% |
| newiki | | | | typing | 89.80% | 40.57% | 10.20% | 49.25% | 58.52% |
| fleurs_dev | 305 | 5,044 | 1,578 | decoder | 92.23% | 87.45% | 7.77% | 63.61% | 65.07% |
| fleurs_dev | | | | typing | 93.30% | 88.97% | 6.70% | 58.36% | 60.27% |
| fleurs_test (diagnostic) | 726 | 13,027 | 3,236 | decoder | 92.44% | 85.60% | 7.56% | 67.08% | 69.39% |
| fleurs_test (diagnostic) | | | | typing | 93.19% | 87.05% | 6.81% | 62.67% | 65.31% |
| manifest (diagnostic) | 668 | 5,590 | 2,571 | decoder | 98.44% | 96.85% | 1.56% | 9.88% | 9.88% |
| manifest (diagnostic) | | | | typing | 99.14% | 98.25% | 0.86% | 5.99% | 5.99% |
| datasets (diagnostic) | 893 | 1,259 | 650 | decoder | 98.41% | 97.23% | 1.59% | 2.24% | 2.72% |
| datasets (diagnostic) | | | | typing | 98.65% | 97.69% | 1.35% | 1.90% | 2.32% |

Known how, decoder definition (tokens / types):

| Source | Lexicon | Morphology | Unknown | Numbers | Latin |
| --- | ---: | ---: | ---: | ---: | ---: |
| newiki | 5,228,721 / 62,996 | 421,623 / 77,592 | 697,596 / 252,872 | 322,030 | 100,158 |
| fleurs_dev | 4,170 / 1,150 | 482 / 230 | 392 / 198 | 91 | 84 |
| fleurs_test | 10,908 / 2,252 | 1,134 / 518 | 985 / 466 | 234 | 157 |
| manifest | 4,962 / 2,016 | 541 / 474 | 87 / 81 | 120 | 124 |
| datasets | 1,206 / 603 | 33 / 29 | 20 / 18 | 4 | 188 |

No word was unknown only because it is flagged offensive.

Morphology carries a large part of the types (77,592 of Wikipedia's 140,588 known types) but only
6.6% of all tokens.

### Other development texts

A unit is a line of the source. In `indiccorp_sample` and `globalvoices` a line is often a whole
paragraph, so their shares of units with an unknown word are not sentence shares.

| Source | Units | Word tokens | Types | Definition | Token cov. | Type cov. | Unknown rate | Units with an unknown word |
| --- | ---: | ---: | ---: | --- | ---: | ---: | ---: | ---: |
| indiccorp_sample | 341,836 | 10,800,578 | 472,585 | decoder | 89.85% | 34.14% | 10.15% | 80.52% |
| indiccorp_sample | | | | typing | 91.67% | 44.44% | 8.33% | 74.35% |
| openslr54 | 157,905 | 455,635 | 47,842 | decoder | 93.30% | 70.89% | 6.70% | 16.96% |
| openslr54 | | | | typing | 94.15% | 74.52% | 5.85% | 14.79% |
| globalvoices | 3,120 | 79,035 | 19,966 | decoder | 84.53% | 65.18% | 15.47% | 89.46% |
| globalvoices | | | | typing | 86.60% | 70.56% | 13.40% | 86.79% |
| tatoeba | 4,506 | 23,187 | 4,744 | decoder | 96.28% | 88.28% | 3.72% | 17.09% |
| tatoeba | | | | typing | 96.74% | 89.78% | 3.26% | 15.27% |
| commonvoice | 1,146 | 6,767 | 2,816 | decoder | 91.84% | 84.98% | 8.16% | 36.82% |
| commonvoice | | | | typing | 93.50% | 87.86% | 6.50% | 31.33% |

The most frequent unknown words of the web sample are `संग`, `शुरु`, `संक्रमित`, `मंगलबार`,
`कांग्रेस`, `केहि`, `लागू`, `औं`, `संकलन`, `रू`, `उनीहरुले`, `उनीहरुको`, `त्यसैगरी`. In
`commonvoice`, written by volunteers, typed forms such as `अाज` (a legacy fake vowel) and spoken
forms such as `भाको` and `लागिराछ` appear.

## Known respellings of unknown words

For every unknown word seen at least 5 times, the tool changes one spelling feature at a time and
asks the app's code whether the result is known. This needs no judgement and can be repeated after
any change.

| Source | Unknown tokens | Of them in words seen 5 times or more | With a known respelling | Share of all unknown tokens |
| --- | ---: | ---: | ---: | ---: |
| indiccorp_sample | 1,095,994 | 719,287 | 292,095 | 26.7% |
| newiki | 697,596 | 383,915 | 107,304 | 15.4% |
| globalvoices | 12,223 | 3,742 | 1,478 | 12.1% |
| openslr54 | 30,535 | 8,934 | 2,314 | 7.6% |

By rule, in tokens (a word can match more than one):

| Rule | Example | newiki | indiccorp_sample |
| --- | --- | ---: | ---: |
| vowel length | `केहि` to `केही` | 56,777 | 147,978 |
| nasal letter for `ं` or back | `अंक` to `अङ्क` | 15,302 | 68,536 |
| `ब`/`व` | `आवद्ध` to `आबद्ध` | 12,582 | 33,940 |
| sibilant | `शुरु` to `सुरु` | 14,718 | 30,924 |
| `ँ` for `ं` or back | `संग` to `सँग` | 6,559 | 23,987 |
| final halanta | `पश्चात` to `पश्चात्` | 6,929 | 8,618 |

The shares are a floor in one way, since rarer words and words with two differences are not
counted, and a ceiling in another, since a known neighbour can be a different word. Against the
model-judged classification below, the check finds a respelling for 79.4% of the types judged
spelling variants or misspellings and for 9.0% of all other types.

Several lexicon spellings are the formal ones while the text uses another: `लागु` for `लागू`,
`कानुन` for `कानून`, `तस्विर` for `तस्वीर`, `सङ्क्रमित` for `संक्रमित`.

## What the unknown words are (model-judged)

**This classification is the judgement of a language model. No linguist has reviewed it.** It
covers the 1,500 most frequent unknown types of `newiki` (156,347 of 697,596 unknown tokens,
22.4%) and every unknown type of the four benchmark texts (744 distinct words). The word-level
tables are `classified_newiki_top1500.tsv` and `classified_benchmarks.tsv` in the report folder.

### Rules

Each word gets one category. The first rule that applies wins.

1. A fragment left by broken text (`यु`, `ः`, a lone suffix) is a **tokenisation artefact**.
2. A word of Hindi, Sanskrit or another language is **other language**.
3. A non-standard writing of a Nepali word that breaks ordinary orthography (`केहि`, `संग`,
   `गर्छन` without its halanta, a doubled vowel sign) is a **misspelling in the source**.
4. A writing that differs in a point where both forms are in wide use (vowel length in loanwords
   and names, `ं` against a nasal letter, `ँ` against `ं`, `ब`/`व` and `श`/`स` in loanwords) is a
   **spelling variant**. The line between rules 3 and 4 is the least certain judgement here.
5. A known root with an ending or derivational suffix is **inflected or derived**, and the suffix
   is recorded. An unknown root with an ending is classed by what the root is.
6. Two or more known words written together are a **compound**.
7. Everything else is a vocabulary gap, classed by subject: everyday, formal or literary,
   administrative, science and technology, education and health, agriculture and business,
   politics and economics, religious and cultural, geographical name, person name or surname,
   other proper name (organisation, brand, work), colloquial, modern term or loanword,
   code-switched English word, or number, date, currency or unit.

"Other proper name" and "other language" are additions to the categories in the request.

### Wikipedia, top 1,500 unknown types

| Category | Types | % types | Tokens | % tokens | Frequent examples |
| --- | ---: | ---: | ---: | ---: | --- |
| **Not a vocabulary gap** | **695** | **46.3** | **83,324** | **53.3** | |
| Misspelling in source | 275 | 18.3 | 32,804 | 21.0 | नैं, केहि, अर्थात, थियोे |
| Spelling variant | 273 | 18.2 | 29,250 | 18.7 | लागू, शुरू, औं, कानून |
| Inflected or derived | 52 | 3.5 | 10,116 | 6.5 | जसमध्ये, बङ्गलादेशी, उनकै |
| Other language | 38 | 2.5 | 3,954 | 2.5 | अल, तेलुगु, में, धीमहि |
| Compound of known words | 29 | 1.9 | 3,844 | 2.5 | भएपनि, त्यतिबेला, त्यसैगरी |
| Tokenisation artefact | 28 | 1.9 | 3,356 | 2.1 | यु, यू, डि, ः |
| **Vocabulary gap** | **805** | **53.7** | **73,023** | **46.7** | |
| Person names and surnames | 244 | 16.3 | 17,232 | 11.0 | जोन, रहमान, रोबर्ट, कृष्णप्रसाद |
| Geographical names | 161 | 10.7 | 11,600 | 7.4 | राजशाही, धवलागिरी, जम्मू, मेक्सिको |
| Nepali-English code-switching | 123 | 8.2 | 10,847 | 6.9 | न्यु, एण्ड, बेस्ट, गर्ल |
| Other proper names | 84 | 5.6 | 9,027 | 5.8 | डब्ल्युडब्ल्युई, गुगल, फिल्मफेयर |
| Modern terms and loanwords | 74 | 4.9 | 8,847 | 5.7 | प्रिमियर, करियर, रिलिज, ब्लग |
| Administrative | 11 | 0.7 | 6,027 | 3.9 | उपजिल्ला (96% of the category) |
| Numbers, dates, units | 31 | 2.1 | 4,428 | 2.8 | अगस्ट, ईसापूर्व, मीटर, सेमी |
| Science and technology | 24 | 1.6 | 1,568 | 1.0 | इलेक्ट्रोनिक, द्रव्यमान, सोडियम |
| Religious and cultural | 23 | 1.5 | 1,333 | 0.9 | लिच्छवी, मष्टो, कत्युरी |
| Education and healthcare | 11 | 0.7 | 814 | 0.5 | गर्भावस्था, स्ट्रोक, पीएचडी |
| Formal and literary | 6 | 0.4 | 488 | 0.3 | पुनर्स्थापित, ग्राहस्थ |
| Politics and economics | 7 | 0.5 | 419 | 0.3 | रिपब्लिकन, सभासद, प्रदेशसभा |
| Colloquial | 3 | 0.2 | 237 | 0.2 | भैसकेको, भैरहेको |
| Agriculture and business | 2 | 0.1 | 116 | 0.1 | वाणिज्यिक, इक्विटी |
| Everyday | 1 | 0.1 | 40 | 0.0 | शानदार |

The near-empty "everyday" row says that frequent everyday words of encyclopaedic text are already
in the lexicon. It says nothing about conversation, which Wikipedia hardly holds.

### Benchmarks, all unknown types (types / tokens)

| Category | fleurs_dev | fleurs_test | manifest | datasets |
| --- | ---: | ---: | ---: | ---: |
| All unknown | 198 / 392 | 466 / 985 | 81 / 87 | 18 / 20 |
| Inflected or derived | 31 / 63 | 50 / 106 | 35 / 39 | 4 / 5 |
| Geographical names | 31 / 60 | 76 / 159 | 14 / 14 | 1 / 1 |
| Person names and surnames | 27 / 44 | 76 / 132 | 10 / 10 | 0 |
| Code-switching | 24 / 48 | 28 / 68 | 0 | 0 |
| Modern terms and loanwords | 22 / 44 | 42 / 100 | 2 / 2 | 0 |
| Misspelling in source | 19 / 36 | 46 / 99 | 1 / 1 | 0 |
| Spelling variant | 16 / 35 | 52 / 117 | 4 / 6 | 3 / 3 |
| Science and technology | 6 / 12 | 42 / 101 | 0 | 0 |
| Compound | 3 / 6 | 10 / 21 | 10 / 10 | 2 / 2 |
| Colloquial | 0 | 1 / 2 | 3 / 3 | 6 / 6 |
| Religious and cultural | 3 / 7 | 7 / 10 | 0 | 2 / 3 |
| Other proper names | 2 / 3 | 8 / 15 | 0 | 0 |
| Tokenisation artefact | 2 / 6 | 10 / 23 | 0 | 0 |
| All others | 12 / 28 | 18 / 32 | 2 / 2 | 0 |

In the two sets written in Nepal (`manifest`, `datasets`) the picture differs from FLEURS, which is
translated from English: inflected forms, compounds and colloquial verb forms lead, not foreign
names.

### Inflected and derived forms: which suffixes

These are morphology gaps: the root is known.

- Wikipedia, by tokens: `-मध्ये` (5,019, almost all `जसमध्ये`), `-ी` adjectives from place names
  (1,845, 14 types), `-कै` (471), `-ै` (458), `-ली` (434), `-आती` (391), `-देखि` (332), `-मै`
  (237), `-ीय` (220).
- FLEURS dev: `-मध्ये`, `-ीहरूले`, `-देखि`, `-हरूद्वारा`, `-सहित`, `-मै`, `-भरि`, `-तर्फ`,
  `-तर्फको`, `-हरूका`.

The `typing` definition already accepts 22 of the 52 inflected types of the Wikipedia list, so
part of this gap is only the difference between the two definitions.

## What to add first

Ranked by frequency in non-benchmark text and by the expected benefit for everyday typing and for
speech. The benefit columns are judgement, not measurement.

| Rank | Gap | Wikipedia tokens (top 1,500) | Typing | Speech | Note |
| ---: | --- | ---: | --- | --- | --- |
| 1 | Spelling variants, matched as one word in the decoder and the corrector | 29,250 | high | high | rules, not duplicate entries; 26.7% of unknown web tokens have a known respelling |
| 2 | Accept the frequent endings: `-मध्ये`, `-सहित`, `-भरि`, `-तर्फ`, `-ै`, `-कै`, `-मै`, `-ी`/`-ली` of places | 10,116 | high | high | morphology rules, not new words |
| 3 | Month names and units | 4,428 | high | high | a small closed set |
| 4 | Loanwords in common use (career, release, blog, download) | 8,847 | high | high | need a spelling decision each |
| 5 | Geographical names, Nepal first | 11,600 | medium | high | licensed gazetteers exist |
| 6 | Nepali person names and surnames | 17,232 (includes foreign names) | high | high | licensed name lists exist |
| 7 | Common compounds (`भएपनि`, `त्यतिबेला`) | 3,844 | medium | medium | compound rule or listed forms |
| 8 | Science, health, politics, culture terms | 4,134 | medium | medium | domain lists |
| 9 | Foreign names, brands, code-switched English | 19,874 | low | medium | mostly title text in Wikipedia |

Misspellings in the source (32,804 tokens) must **not** be added. They are candidates for the
corrector's confusion rules.

Colloquial forms (`गरिराको`, `भनिराको` and the like) are rare in Wikipedia but matter for speech.
This text cannot rank them.

## Words seen only in benchmark references

**These are not import candidates.** Of the 744 distinct unknown benchmark words, 334 do not occur
among the unknown words of Wikipedia at all. By category: person names 66, inflected or derived 63,
geographical names 53, loanwords 27, science and technology 25, misspellings 21, code-switching 16,
compounds 14, spelling variants 10, tokenisation artefacts 9, other 30. The word list stays outside
the repository, in `classified_benchmarks.tsv`.

## Limits

- The classification is model-judged and unreviewed.
- Wikipedia is one register. News, chat and speech will give different proportions.
- The web sample is uncurated: it holds machine-translated and repeated text.
- "Known" means the app accepts the word, not that the word is correct. Morphology and the lexicon
  can both accept wrong forms: the `typing` definition accepts 8 of the 275 types judged to be
  misspellings.
- Sentence splitting of wiki text is rough, so the unit figures of `newiki` are approximate.

## For other owners

- `ShrotaCoreLexicon.contains`, `NepaliWordForms.isKnown`, `ShrotaBench --word-info` and this tool
  each state a form of "known". One shared function in `core/nepali-linguistics` would remove the
  chance of drift.
- `docs/linguistics/README.md` should list `PHONETIC_CONFUSIONS.md`.

## For a person to decide

- Which spelling of each variant pair is preferred (`शुरू`/`सुरु`, `लागू`/`लागु`).
- Whether a tatsama word without its final halanta (`अर्थात` for `अर्थात्`) is an accepted variant.
- Whether foreign names belong in the shipped lexicon at all.
