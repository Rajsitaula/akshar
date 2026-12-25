# Vocabulary audit

What the Nepali language resources in this repository contain, and what is wrong with them.
This is a report. Nothing was deleted, rewritten or re-weighted.

Measured on 2026-12-24 at commit `de72ea7c`, on a Raspberry Pi 5. The full run takes 54 to 59 s
and peaks at about 557 MB. Two separate runs with different hash seeds produced identical files.

```sh
python3 -B tools/dict-pipeline/audit_lexicon.py            # writes outside the repository
python3 -B -m unittest tools/dict-pipeline/test_audit_lexicon.py
```

The default output directory is `~/data/.akshar-ling-data/reports/audit/` (override with
`AKSHAR_LING_DATA` or `--output-dir`; a directory inside the repository is refused).
No benchmark file is read. The list of basic words was written from the grammar skill
(`docs/skills/nepali-byakaran/`) and general knowledge of Nepali.

## How to read the judgements

| Kind | Meaning | How far to trust it |
| :--- | :--- | :--- |
| Count | Exact property of the files (entries, overlap, code points, corpus counts) | Reproducible |
| Rule-based | A pattern applied to every word (malformed, spelling pairs, redundancy, indicators) | Reproducible; the pattern can be wrong for a word |
| Model-judged | Noise estimates and remarks on samples | Claude (an AI model) read them. **Not checked by a linguist** |

## Headline numbers

| Measure | Value |
| :--- | ---: |
| Entries across the 16 sources read | 472,654 |
| Unique words in the vocabulary sources | 195,167 |
| Structurally valid among them | 195,161 |
| Words the runtime knows (binary lexicon plus Kotlin starter lexicon) | 193,530 |
| Valid words with no corpus count | 174,668 |
| Words in the shipped binary lexicon at the floor frequency 35 | 142,011 of 193,423 (73%) |
| Cosmetic Unicode duplicate pairs | 317 |
| Candidate spelling conflict pairs | 9,406 |
| Shipped words recognisable as an inflection of another entry | 55,715 of 193,417 (29%) |

"Structurally valid" means only that the string is possible Devanagari. It does not mean the
word is spelt correctly; see the noise estimates.

## The five findings that matter most

1. **The corpus counts are stale.** The Leipzig tables were built on 2026-12-19 against the
   lexicon of that day. The 56,483 words added on 2026-12-22 have no counts: not one. Common
   forms therefore sit at the floor: `उनले`, `उनीहरू`, `हुनेछ`, `गरिएको`, `भएकाले`, `उनका`,
   `त्यसपछि` are all frequency 35. 89 words that the starter lexicon rates highly are at 35 in
   the binary lexicon.
2. **Most frequencies are invented, and they outrank real ones.** Words from the Hunspell base
   that never occur in the corpus keep synthetic tier values of 400 or more (34,857 words,
   mostly 565, 502, 533 or 596). 5,299 words that do occur in the corpus rank below 400.
3. **Two spellings of the same word are shipped as two words.** 316 pairs differ only by an
   invisible joiner (ZWJ or ZWNJ), for example `अश्लील` and `अश्‌लील`. The runtime treats them
   as different.
4. **Spelling variants are everywhere and mostly unresolved.** 9,406 pairs differ by one class of
   common Nepali spelling confusion. A rule of the grammar skill decides only 50 of them outright (227 more conditionally).
5. **The licence of most of the vocabulary is unknown**, and the documentation disagrees with
   itself about it (see [Licences](#licences)).

## Resources

Sizes are of the files in the repository. "Words" is the number of unique words.

| Resource | Entries | Words | Size | Licence status | Role at runtime and readers |
| :--- | ---: | ---: | ---: | :--- | :--- |
| `ne_NP/akshar_ne_v1.akd` | 193,423 | 193,423 | 6,212,847 B | Mixed: LGPL-2.1 base, CC-BY-4.0 counts, unknown-licence extension | Main lexicon. `AksharLinguisticsStore`: spell check, suggestions, both Nepali keyboards, swipe typing, voice text processing, dictionary screen |
| `ne_NP/akshar_ne_v1.tsv` | 50,000 | 50,000 | 1,331,586 B | LGPL-2.1-only (MPP) plus Akshar additions | Build input of the `.akd`; fallback if the `.akd` fails to load |
| `extended_headwords.txt.gz` | 113,403 | 113,403 | 434,129 B | **Unknown** (owner exception) | Build input of the `.akd`, left out with `--foss-only` |
| `extended_definition_words.txt.gz` | 61,010 | 61,010 | 253,728 B | **Unknown** (owner exception) | Same |
| `extended_mwe.txt.gz` | 9,966 | 9,283 | 68,335 B | **Unknown** (owner exception) | Next-word table of the `.akd` |
| `extended_compounds.txt.gz` | 14 | 14 | 298 B | **Unknown** (owner exception) | Build input |
| `leipzig_..._freq.tsv.gz` | 20,493 | 20,493 | 106,409 B | CC-BY-4.0 | Calibrates `.akd` frequencies at build time |
| `leipzig_..._bigrams.tsv.gz` | 12,000 | 3,661 | 83,934 B | CC-BY-4.0 | Next-word table of the `.akd` |
| Kotlin starter lexicon (`LexiconCoreWords`, `Everyday`, `Formal`, `Verbs`, `Geography`) | 1,622 | 1,622 | in code | Apache-2.0 | `NepaliCoreLexicon.default()`, merged over the `.akd`; the higher frequency wins |
| `LexiconBigrams`, `LexiconTrigrams` | 436 | 195 and 151 | in code | Apache-2.0 | Built-in next-word context |
| `DirectNepaliAliasesData` | 610 | 455 | in code | MIT (NikitHamal) plus Akshar | Romanized key to Devanagari, used by `NikitInspiredEnhancements` |
| Word lists inside engine rules | 2,036 | 977 | in code | Apache-2.0 | Suffixes, closed classes and exceptions. Fragments are expected here |
| Word lists inside `build_dictionaries.py` | 682 | 682 | in code | Apache-2.0 | Frequency tiers, expansion roots, added words |
| `ime/emoji/akshar_emoji_ne.tsv` | 1,553 | 727 | 50,614 B | Unicode-3.0 (CLDR) plus Akshar | Emoji search only |
| `voice/shrota/boundary-rules.v1.json` | 5,406 | 3,428 | 145,921 B | MIT; derived by upstream from the Shrota language model (CC BY 4.0) | Joins words in voice typing output (voice editions). SHA-256 pinned, read only |

Also looked at and not counted as vocabulary: `corpus/datasets/` holds 20 Unicode test vectors
and three empty community manifests; the quarantine and raw data directories were empty; there is
no seed data for personalization; the voice model tokenizer holds subword pieces, not words;
`benchmarks/` is excluded by rule.

### How the build turns sources into the shipped lexicon

| Step | Script | Effect on the data |
| :--- | :--- | :--- |
| Hunspell roots | `build_dictionaries.py` | Roots get 152, 144, 136, 130 or 108 by length and halanta stem |
| "Living essentials" | `build_dictionaries.py` | Hand-added forms at 192, variants at 172 |
| Affix expansion | `build_dictionaries.py` | Four tiers, frequencies 116 to 184, output capped at 50,000 words |
| Top tiers | `build_dictionaries.py` | Listed words raised to 196 to 255 |
| Merge | `akd_compiler.py` | TSV scores scaled to 0 to 1000; unknown extended words get 35 and the `extended` flag |
| Calibration | `akd_compiler.py` | A core word takes the higher of its tier and `min(780, 60 + 700 x log ratio)`; an extended word needs a count of 5 (20 if two code points or fewer) |

Flags: 1 offensive, 2 variant, 4 extended, 8 compound.

### Overlap

Shared words between the main sources.

| | akd | mpp | headwords | definitions | mwe | leipzig | starter | aliases |
| :--- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| akd | 193,423 | 50,000 | 113,403 | 61,010 | 7,685 | 20,493 | 1,515 | 414 |
| mpp | 50,000 | 50,000 | 26,477 | 4,527 | 4,900 | 15,143 | 1,379 | 368 |
| headwords | 113,403 | 26,477 | 113,403 | 0 | 7,030 | 15,513 | 1,097 | 272 |
| definitions | 61,010 | 4,527 | 0 | 61,010 | 599 | 2,485 | 285 | 98 |
| mwe | 7,685 | 4,900 | 7,030 | 599 | 9,283 | 3,988 | 607 | 154 |
| leipzig | 20,493 | 15,143 | 15,513 | 2,485 | 3,988 | 20,493 | 1,407 | 371 |
| starter | 1,515 | 1,379 | 1,097 | 285 | 607 | 1,407 | 1,622 | 316 |
| aliases | 414 | 368 | 272 | 98 | 154 | 371 | 316 | 455 |

The complete matrix for all sources is in `audit.json` under `overlap`.

## Duplicates and Unicode variants (rule-based)

No vocabulary source repeats a word exactly or only by NFC or NFD form. The exact repeats are in
auxiliary lists: 773 in the emoji keywords (a keyword shared by several emoji), 503 in rule
literals, 10 in the voice boundary rules, 1 in the aliases.

| Variant type | Pairs |
| :--- | ---: |
| Differ only by ZWJ or ZWNJ | 316 |
| Fake vowel built from two signs (`का` + `े` for `को`) | 1 (`काे`, voice boundary rules) |

Examples of joiner pairs, shown as plain form and joiner form: `रङ्गाइ`, `सद्व्रती`,
`लोत्र्याइ`, `व्युत्पत्ति`, `सहोक्ति`, `खुट्टिनु`, `खप्तड`, `शाश्वत`, `वर्त्स`, `हृद्गत`,
`खिप्ती`, `उद्विग्न`, `अश्लील`, `अष्टमी`, `अन्तर्राष्ट्रिय`, `अड्डा`. In most pairs one form
comes from the Hunspell base and the other from the Sabdakosh headwords.

The eyelash ra (`र्‍`, as in `गर्‍यो`) uses a joiner that does change the spelling. It is not
counted here.

## Malformed entries (rule-based)

| Source | Words | Faults |
| :--- | ---: | :--- |
| Shipped lexicon (all six from definition words) | 6 | Lone consonant with virama: `क्` `ज्` `द्` `म्` `र्` `ष्` |
| Voice boundary rules | 9 | `काे`; lone consonants `क्` `ज्` `त्` `न्` `प्` `फ्` `र्` `स्` |
| Emoji keywords | 2 | Punctuation inside a keyword: `म:म`, `वि.सं.` |
| Rule literals | 71 | Expected fragments: `ाइ`, `ाउँ`, `ंँ`, `ेै`, `ङ्`, `गरिन्छ।`, `।` |

The checks cover leading combining marks, vowel signs after a vowel or vowel sign, doubled or
stray virama and nukta, doubled nasal signs, joiners with no virama, digits, punctuation and
non-Devanagari characters. The vocabulary sources are otherwise clean at this level.

## Spelling conflict pairs (rule-based)

Two words are a pair when they become identical after collapsing one class of difference. A pair
is a question, not an error: many are two different words.

| Class | Pairs | Both shipped | Rule | Conditional | Both valid | Different words | Undecided |
| :--- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Missing or extra halanta, inside | 2,379 | 2,338 | 0 | 6 | 0 | 0 | 2,373 |
| Nasal sign present or absent | 1,935 | 1,859 | 0 | 8 | 0 | 9 | 1,918 |
| ह्रस्व/दीर्घ इ | 1,586 | 1,544 | 9 | 117 | 10 | 15 | 1,435 |
| ब/व | 950 | 938 | 3 | 5 | 0 | 2 | 940 |
| Halanta at the end | 762 | 747 | 0 | 25 | 0 | 2 | 735 |
| ह्रस्व/दीर्घ उ | 523 | 513 | 2 | 9 | 8 | 2 | 502 |
| स/श/ष | 457 | 450 | 6 | 30 | 3 | 1 | 417 |
| पञ्चम वर्ण or अनुस्वार/चन्द्रबिन्दु | 271 | 259 | 3 | 5 | 41 | 0 | 222 |
| न/ण | 270 | 245 | 0 | 4 | 3 | 1 | 262 |
| अनुस्वार/चन्द्रबिन्दु | 160 | 149 | 0 | 17 | 143 | 0 | 0 |
| रेफ/eyelash ra | 91 | 83 | 27 | 0 | 0 | 0 | 64 |
| ऋ/रि | 14 | 14 | 0 | 0 | 0 | 0 | 14 |
| क्ष/छ्य | 3 | 3 | 0 | 0 | 0 | 0 | 3 |
| Nukta | 3 | 3 | 0 | 0 | 0 | 0 | 3 |
| ज्ञ/ग्य | 2 | 2 | 0 | 1 | 0 | 0 | 1 |
| **All** | **9,406** | | **50** | **227** | **208** | **32** | **8,889** |

Meaning of the status column in `variant_pairs.tsv`:

| Status | Meaning | May a pipeline act on it? |
| :--- | :--- | :--- |
| `rule` | A rule of the skill prefers one form | Demote the other form, after spot checks |
| `conditional` | The preference holds only if the word is तत्सम, or is one derivation, or rests on a single example written in the skill | No. A person decides |
| `both_valid` | The skill accepts both spellings | Keep both |
| `distinct_words` | Two different words | Keep both |
| `undecided` | No rule decides | Keep both |

Examples of rule decisions (preferred form first): `सम्बोधन` over `सम्वोधन` and `अवलम्बन` over
`अवलम्वन` (ब after म); `पश्चिम` forms over `पस्चिम` and `निश्चेष्टता` over `निष्चेष्टता`
(श before च); `मस्तिष्क` over `मष्तिष्क` (स before त); `सम्प्रदाय` over `संप्रदाय`, `सम्भावना`
over `संभावना` (सम् sandhi takes the class nasal); `गुप्ति` over `गुप्ती`, `सुद्धि` over
`सुद्धी` (तत्सम ending); `फुल्ने` over `फूल्ने` (short verb stem); `गर्‍यो` over `गर्यो`,
`पर्‍यो` over `पर्यो`, `पुर्‍याउन` over `पुर्याउन` (eyelash ra).

Examples of undecided pairs, all shipped today: `बर्मा`/`वर्मा`, `बामन`/`वामन`,
`खर्ब`/`खर्व`, `प्रबर्द्धन`/`प्रवर्द्धन`, `सबारी`/`सवारी`, `विपद`/`विपद्`, `संसद`/`संसद्`,
`हडताल`/`हड्ताल`, `इमानदार`/`इमान्दार`, `कबिरपन्थी`/`कबीरपन्थी`, `धुलिखेल`/`धुलीखेल`,
`बिउ`/`बीउ`, `तरुण`/`तरूण`, `उर्जा`/`ऊर्जा`, `भुकम्प`/`भूकम्प`, `कर्णाली`/`कर्नाली`,
`इण्डिया`/`इन्डिया`, `क्षमा`/`छ्यमा`, `कृयाकलाप`/`क्रियाकलाप`, `प्रकृया`/`प्रक्रिया`,
`शंसोधन`/`संशोधन`, `मधेश`/`मधेस`.

Model-judged remark: several undecided pairs have an obvious error on one side (`शंसोधन`,
`प्रकृया`, `भुकम्प`), and the corpus counts often show which. Others are different words
(`घाँटी`/`घाटी`, `त`/`तँ`, `सिता`/`सीता`). A rule cannot tell these apart, so no automatic
deletion is safe for this class.

## Foreign-origin indicators (rule-based, not verdicts)

281 words carry at least one indicator; 46 of them occur in the corpus.

| Indicator | Words | Examples |
| :--- | ---: | :--- |
| Visarga at the end (Sanskrit form) | 170 | `चतुः` `अधः` `निसर्गतः` `बहुशः` `कामतः` `अन्तः` `सहस्रशः` `प्रमुखतः` `सम्पूर्णतः` `पार्श्वतः` `शनैः` `नित्यशः` `परिणामतः` `आदितः` |
| म् at the end, not a verb imperative | 89 | `तापम्` `सायम्` `चक्रम्` `शाकुन्तलम्` `समाप्तम्` `सुखम्` `रम्` `सुप्रभातम्` `शून्यम्` |
| Hindi function word | 14 | `और` `कुछ` `तक` `तुम` `बाद` `लेकिन` `वह` `वे` `से` `है` `सिर्फ` `होते` `अगर` `उनकी` |
| Vedic or rare sign | 4 | `बऽ` `बऽडी` `जोऽडा` `जोऽरा` |
| Nukta letter | 3 | `कुँड़िया` `झाड़ु` `ल़ोकविश्वासअनुसार` |
| Hindi plural ending | 1 | see `foreign_indicators.tsv` |

Model-judged remark: most visarga and म् words are legitimate तत्सम vocabulary. `उनकी`, `अगर`,
`बाद` and `तक` are also Nepali. Words such as `और`, `कुछ`, `वह`, `है`, `लेकिन` look like Hindi,
yet most are listed headwords in the Sabdakosh extraction, so a person has to decide whether each
is a borrowed Nepali entry or noise.

## Frequency

| Frequency in the shipped lexicon | Words |
| :--- | ---: |
| 35 or less (floor) | 142,011 |
| 36 to 100 | 0 |
| 101 to 200 | 391 |
| 201 to 300 | 781 |
| 301 to 400 | 190 |
| 401 to 500 | 3,852 |
| 501 to 600 | 41,350 |
| 601 to 700 | 1,920 |
| 701 to 800 | 2,601 |
| 801 to 900 | 200 |
| 901 to 1000 | 127 |

| Corpus count (20,493 words that have one) | Words |
| :--- | ---: |
| 1 or less | 5,615 |
| 2 to 4 | 5,335 |
| 5 to 9 | 2,889 |
| 10 to 99 | 5,156 |
| 100 to 999 | 1,363 |
| more than 999 | 135 |

Never seen in the corpus, yet frequency 400 or more: `बुज्रुक` (565), `चुल्ठ्याउनु` (490),
`घाती` (596), `निरवच्छिन्न` (510), `झसङ्ङ` (565), `डग्नु` (502), `च्यार्र` (565), `घुसाइने`
(490), `छाल्दै` (502), `बेटौना` (565), `सङ्खेत्रो` (533), `कदर्य` (565), `मुडुले` (565),
`उघ्राइ` (565), `कोपरेका` (502), `खजुरगाछी` (533).

Seen 100 times or more, yet frequency below 400: `क्वारेन्टाइन` (383, count 110), `बरामद`
(399, 140), `निकट` (381, 107), `नभए` (397, 136), `संस्थापक` (391, 125), `पोखरेल` (394, 130),
`सही` (398, 138), `पोजिटिभ` (384, 113), `बिदा` (389, 120), `प्रतिष्ठान` (386, 115),
`परम्परागत` (384, 112), `सामाग्री` (380, 106), `दबाब` (399, 140), `चौथो` (388, 119).

A frequency value in this lexicon is therefore not evidence that a word is common.

## Conflicts between sources (rule-based)

The source files do not disagree on flags.

| Conflict | Words | Examples (starter value, shipped value) |
| :--- | ---: | :--- |
| Starter and shipped frequency differ by 300 or more | 532 | `उस्तै` (300, 643), `जसको` (350, 690), `भित्र` (600, 941), `मन्त्रालय` (400, 769), `खान्छन्` (300, 851), `सिराहा` (250, 565), `लेख्छु` (350, 722), `इन्टरनेट` (350, 788) |
| Starter word at the floor in the shipped lexicon | 89 | `अँ` (400), `अरूको` (300), `अहिलेसम्म` (400), `आऊ` (300), `आएँ` (400), `आजको` (350), `उनको` (750), `उनलाई` (650), `उनले` (600), `उनीहरू` (700) |
| Starter word missing from the shipped lexicon | 107 | `आइन्`, `बैंक`, `भेटौंला`, `खाएँ`, `पहेंलो`, `सकेन`, `छौं`, `जनसंख्या`, `गरिन्`, `पठाइदिनुहोस्`, `बताउनुहोस्`, `जान्दिनँ`, `सक्दिनँ`, `हैन` |
| Alias target found in no lexicon | 38 | `अंक`, `आउनुस्`, `आएन`, `आको`, `ओएमजी`, `खाउँछु`, `खाएन`, `गर्नुस्`, `गर्यौ`, `गाइज`, `चाई`, `ठीकै` |

## Redundancy (rule-based)

55,715 of 193,417 valid shipped words can be explained as another entry plus suffixes, or as a
generated form of a listed infinitive (9,047 infinitives). The test is the audit's Python
approximation, not the engine's rules (`NepaliVerbForms`, `NepaliWordForms`,
`NepaliMorphologyEngine`), which were not run.

| Kind | High | Medium | Low | Total |
| :--- | ---: | ---: | ---: | ---: |
| Noun or pronoun plus suffixes | 32,670 | 2,961 | 780 | 36,411 |
| Verb form | 0 | 17,175 | 2,129 | 19,304 |

Most common first suffixes: `को` 8,434, `का` 4,650, `मा` 4,363, `ले` 2,595, `बाट` 1,861,
`लाई` 1,786, `हरू` 1,565, `सम्बन्धी` 1,337.

| Example kind | Examples |
| :--- | :--- |
| Nominal, high | `गुप्ताङ्गका` `पकेटखर्चका` `प्रचलनप्रति` `भन्सारमा` `व्यापारहरू` `बाबियोका` `बादलमा` |
| Nominal, medium | `किच्दाको` `तिघ्रासम्म` `छोड्नका` `छाप्रामा` `अर्कामाथि` `कामकारोबारमा` `तताउनका` |
| Verb, medium | `फाप्दै` `घोल्दै` `खोतलिने` `चस्कन` `राख्न` `पगालि` |

**The low class is largely wrong and must not be pruned.** It contains real words that only look
like a stem plus an ending: `चापकी` read as `चाप` + `की`, `पङ्की` as `पङ्` + `की`,
`पिच्कारी` as a form of `पिच्कार्नु`, `सर` as a form of `सर्नु`. Recognisable is also not the
same as removable: an inflected form that is frequent deserves its own frequency.

## Word boundaries (rule-based)

The shipped lexicon has no entry containing a space and 14 hyphenated words.

| Fault | Count | Examples |
| :--- | ---: | :--- |
| Particle joined to the word | 21 (shipped) | `अंशमात्र` `आधामात्र` `आफूचाहिँ` `एउटामात्र` `एकमात्र` `कुनचाहिँ` `गतिविधिचाहिँ` `घरभित्रमात्रै` `नाममात्र` `पानीमात्र` `फूलचाहिँ` `पोथीचाहिँ` |
| Aspect auxiliary joined | 8 shipped, 2 starter | `जाँदैछ` `जाँदैछु` `जाँदैछौ` `होइँदैछ` `होइँदैछौँ` `गर्दैछ` `गर्दैछु` |
| Second postposition joined | 3 (shipped) | `जीविकाबाहेक` `टाउकापछाडि` `निर्वाहकानिम्ति` |
| Obligation verb written apart | 10 (bigrams) | `गर्नु पर्ने` `बनाउनु पर्ने` `हुनु पर्ने` `दिनु पर्ने` `पाउनु पर्ने` `लगाउनु पर्ने` |
| Case marker written apart | 2 bigrams, 1 phrase | `ए मा`, `सो को` |

Model-judged remarks: `एकमात्र` and `नाममात्र` are established compounds, so this list needs a
reader before anything changes. The obligation bigrams follow how newspapers write.

## Missing basic words (rule-based against a self-made list)

| Category | Checked | Absent from the runtime lexicon | Absent from the starter lexicon |
| :--- | ---: | ---: | ---: |
| Verb paradigms of common verbs | 331 | 112 | 178 |
| Numbers | 122 | 6 | 84 |
| Pronoun forms | 109 | 2 | 39 |
| Particles, conjunctions, adverbs | 96 | 0 | 24 |
| Kinship | 58 | 1 | 37 |
| Weekdays, months (both calendars), seasons | 56 | 1 | 21 |
| Postpositions | 37 | 0 | 8 |

The absent words are not listed, so the lexicon cannot offer them as completions. Whether the
Kotlin engine accepts them as correctly spelt through its inflection rules is **NOT_MEASURED**.
The `recognisable_by_rule` column uses the audit's own Python rules (111 of 122), and for verbs
those rules also wrote the expected list, so it says nothing about the engine.

- Verbs: `गर्छस्` `गर्छे` `गर्छिन्` `गर्थिन्` `गर्नेछन्` `गर्नेछौँ` `गरेन` `गरेनन्`
  `गर्दैनौँ` `पढेँ` `लेखिन्` `भन्नुहुन्छ` `बस्नुपर्छ` `हेर्नुभयो` `खाँदैन` `लिएँ` `गर्‍यौँ`.
  Whole cells are missing for common verbs: low-honorific, feminine, negative and future.
- Numbers: `उनन्तीस` `तेत्तीस` `चौँतीस` `उनन्चालीस` `चौंसट्ठी` `पैंसट्ठी`. Other spellings of
  these are listed (`तेत्तिस`, `उनन्चालिस`, `चौंतीस`, `चौँसट्ठी`).
- Others: `ऊसँग` `उहाँकी` `अगस्ट` (`अगस्त` is listed) `ठूलोबुबा`.

## Known noise (model-judged, not verified by a linguist)

**Method.** From each population, 200 distinct items were drawn with a fixed seed
(`20261224`, written to `samples/*.tsv`). Claude read each item and labelled it `X` (not usable
Nepali vocabulary: misspelling, fragment, non-word, wrong boundary), `R` (a real word but
archaic, rare, highly technical or a marginal stem; reasonable to recognise, poor to suggest) or
usable. The labels are in `work/ling-audit/noise_judgements.tsv` in the data directory. The
interval is the 95% Wilson interval for sampling error only. It does not measure the reader's
error, which is likely the larger one, mostly for rare words.

| Population | Size | Not usable (X) | 95% interval | Marginal (R) | 95% interval |
| :--- | ---: | ---: | :--- | ---: | :--- |
| Hunspell roots and curated words | 34,412 | 3.5% | 1.7 to 7.0 | 9.0% | 5.8 to 13.8 |
| Hunspell affix expansion | 15,588 | 2.5% | 1.1 to 5.7 | 3.0% | 1.4 to 6.4 |
| Shipped lexicon, above the floor | 51,412 | 3.0% | 1.4 to 6.4 | 8.0% | 5.0 to 12.6 |
| Shipped lexicon, at the floor | 142,011 | 2.0% | 0.8 to 5.0 | 19.0% | 14.2 to 25.0 |
| Sabdakosh headwords | 113,403 | 1.5% | 0.5 to 4.3 | 17.0% | 12.4 to 22.8 |
| Definition words | 61,010 | 2.0% | 0.8 to 5.0 | 3.0% | 1.4 to 6.4 |
| Multi-word headwords | 9,966 | 0.0% | 0.0 to 1.9 | 6.5% | 3.8 to 10.8 |
| Leipzig counted words | 20,493 | 2.0% | 0.8 to 5.0 | 4.0% | 2.0 to 7.7 |
| Leipzig bigrams | 12,000 | 3.5% | 1.7 to 7.0 | 0.0% | 0.0 to 1.9 |
| Starter lexicon | 1,622 | 0.0% | 0.0 to 1.9 | 0.0% | 0.0 to 1.9 |
| Aliases | 455 | 1.0% | 0.3 to 3.6 | 1.5% | 0.5 to 4.3 |
| Emoji keywords | 780 | 0.5% | 0.1 to 2.8 | 0.0% | 0.0 to 1.9 |
| Voice boundary rules | 5,396 | NOT_MEASURED | | NOT_MEASURED | |

Weighted over the two shipped strata, about 2.3% of the shipped lexicon (roughly 4,400 words) is
not usable and about 16% (31,000) is marginal. Boundary rules are joining instructions, not
vocabulary; some join into misspelt targets (`कार्यलय`, `वर्षहरुमा`).

Examples judged not usable: `सिदिन` `दम्कि` `उन्नती` `दुरावस्था` `बोस्याइली` `पाउन्छ`
`खहर्याइने` `बच्च` `ठस्कि` `रक्तस्राब` `मूत्रेन्द्रय` `फमा` `बिकेन्द्रिनु` `आँङन` `स्वभको`
`मिठाईविशेष` `ब्रतबन्ध` `रङ्गिन` `बिछ्याउना` `उर्जा`.

The unusable share is low in every source. The larger problems are the two above: rare words are
ranked no lower than common ones without counts, and common forms sit at the floor.

## Licences

| Data | Status |
| :--- | :--- |
| Sabdakosh headwords, definition words, compounds, phrases | Data licence unknown. The upstream MIT licence covers code only. Included by recorded owner decisions of 2026-12-19 and 2026-12-22; left out with `--foss-only` |
| `app/src/main/assets/ime/dict/ne_NP/PROVENANCE.json` | Declares `LGPL-2.1-only` for the pack, although the `.akd` in it contains the unknown-licence words. The nested `extended_akd_sources` block records the exception |
| `docs/DATA_SOURCES.md` section 5, item 3 | Says public APKs compile the `.akd` strictly from LGPL-2.1 MPP data. That contradicts section 2 of the same file, the provenance file and the shipped binary |

## Recommended pipeline actions

Ordered by expected benefit to a person typing. The benefit is a judgement; none was measured.

1. **Recount the corpus against the current vocabulary** and rebuild the Leipzig tables. Fixes the
   floor-frequency common forms. Cheapest large gain.
2. **Stop synthetic tiers outranking attested words.** An unattested word should not rank above an
   attested one unless it is on the curated basic list.
3. **Fold joiner-only duplicates** at lookup and ranking, keeping one display form. Keep the
   eyelash ra distinct.
4. **List the basic paradigms** (the 122 absent words) with real frequencies, or generate them
   from the verb rules so they can be completed, not only accepted.
5. **Demote rather than delete** marginal and floor-only words in suggestions; keep accepting them
   as correctly spelt.
6. **Apply `rule` spelling preferences** as ranking demotions of the other form. Never act on
   `conditional`, `both_valid`, `distinct_words` or `undecided`.
7. **Drop the six lone consonants**, and drop Hindi function words from suggestions once a person
   has checked them.
8. **Use redundancy to save space only for high-confidence rows** whose frequency is at the floor,
   and only once the engine is shown to accept every removed form.
9. **Settle the licence** before investing in cleaning the unknown-licence part, which is most of
   the vocabulary.

## Decisions for a person

For a linguist:

- Which spelling to prefer in the undecided classes, above all halanta at the end (`संसद` or
  `संसद्`), ब/व in names and loans, and ह्रस्व/दीर्घ in place names.
- Whether `गर्नु पर्ने` and `गर्नुपर्ने` should both be offered.
- Whether the joined particles and `जाँदैछ`-type forms are errors or accepted usage.
- A check of the noise labels, especially the `R` class.

For the owner:

- Whether the unknown-licence words stay in GitHub and Play builds.
- Whether the licence statements above are corrected.

## Output files and their columns

| File | Columns |
| :--- | :--- |
| `audit.json` | Keys `schema_version`, `inputs_sha256`, `sources`, `overall`, `overlap`, `unicode_variants`, `spelling_pairs`, `spelling_pairs_total`, `spelling_rules_fired`, `foreign_indicators`, `redundancy`, `frequency`, `conflicts`, `boundaries`, `missing_basics`, `samples`, `voice_model_tokenizer_pieces` |
| `words.tsv` | `word akd_freq akd_flags corpus_count malformed sources` |
| `variant_pairs.tsv` | `class a b preferred status rule a_akd_freq b_akd_freq a_corpus_count b_corpus_count a_sources b_sources` |
| `unicode_variants.tsv` | `types a b a_code_points b_code_points a_sources b_sources runtime_treats_as_different` |
| `malformed.tsv` | `source word reasons` |
| `foreign_indicators.tsv` | `word indicators akd_freq corpus_count sources` |
| `redundant_inflections.tsv` | `word root suffixes_or_form kind confidence akd_freq corpus_count sources` |
| `no_evidence.tsv` | `word akd_freq akd_flags sources` |
| `conflicts.tsv` | `type word value_a value_b` |
| `boundaries.tsv` | `source fault entry suggestion_or_pair is_headword corpus_count` |
| `missing_basics.tsv` | `category word in_mpp_base recognisable_by_rule corpus_count` (flags are `1` or `0`) |
| `duplicates.tsv` | `source entry occurrences` |
| `samples/*.tsv` | `n entry` |

Words are written in the canonical form of `akd_compiler.normalize_devanagari`.
