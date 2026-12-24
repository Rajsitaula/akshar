# Voice typing benchmark report

Scorer 1.3.1, normalisation 1.0.0 (fingerprint `d9cc8b224e3b`), bootstrap seed 20261223, 2000 resamples.

| Input file | Utterances | SHA-256 |
| --- | --- | --- |
| fleurs-dev.jsonl | 305 | `a59f94701dda` |

## What was scored

| Item | Value |
| --- | --- |
| Utterances scored | 305 |
| Distinct prompts | 146 |
| Excluded | 0 (none) |
| Reference words (strict / normalised) | 5176 / 5203 |
| Speakers | NOT_MEASURED |
| Audio seconds | 3264.72 |
| Datasets and splits | fleurs-ne_np/dev |
| References containing digits | 38 |
| Reference set SHA-256 | `0acacba21f0d` |

Known limitation: digits and number words are not equated. A correct spoken number written the other way counts as an error. See the view without number-bearing references below.

## Headline: all views side by side

Headline view for this set: `normalized`. Strict is always shown.

| Stage | n | Missing | WER strict | WER norm. | WER norm.+variants | WER norm.+spoken | WER norm.+variants+spoken | WER norm. 95% CI | CER strict | CER norm. | CER norm. 95% CI | Exact sentence norm. |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| upstream | 305 | 0 | 44.05% | 33.25% | n/a | n/a | n/a | 30.34% to 36.29% | 15.76% | 13.21% | 11.09% to 15.48% | 1.97% |
| raw | 305 | 0 | 43.95% | 33.21% | n/a | n/a | n/a | 30.44% to 36.05% | 15.62% | 13.03% | 10.98% to 15.24% | 1.31% |
| boundary | 305 | 0 | 43.74% | 33.00% | n/a | n/a | n/a | 30.23% to 35.90% | 15.62% | 13.03% | 10.98% to 15.24% | 1.64% |
| decoder | 305 | 0 | 42.43% | 31.35% | n/a | n/a | n/a | 28.54% to 34.19% | 15.15% | 12.57% | 10.54% to 14.77% | 1.97% |
| live | 305 | 0 | 42.70% | 31.64% | n/a | n/a | n/a | 28.76% to 34.59% | 15.29% | 12.76% | 10.65% to 15.00% | 1.97% |
| grammar | 305 | 0 | 42.50% | 31.48% | n/a | n/a | n/a | 28.56% to 34.44% | 15.25% | 12.73% | 10.63% to 14.99% | 1.64% |
| punct | 305 | 0 | 37.79% | 31.48% | n/a | n/a | n/a | 28.56% to 34.44% | 14.37% | 12.73% | 10.63% to 14.99% | 1.64% |

CER is computed with all spaces removed.

## Error counts

| Stage | Profile | Word S | Word I | Word D | Words | Mean per-utterance WER | Char S | Char I | Char D | Chars |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| upstream | strict | 1860 | 142 | 278 | 5176 | 43.64% | 2020 | 743 | 2012 | 30305 |
| upstream | normalized | 1321 | 123 | 286 | 5203 | 32.70% | 1760 | 799 | 1348 | 29585 |
| raw | strict | 1882 | 128 | 265 | 5176 | 43.43% | 1984 | 742 | 2007 | 30305 |
| raw | normalized | 1336 | 114 | 278 | 5203 | 32.56% | 1725 | 792 | 1337 | 29585 |
| boundary | strict | 1873 | 123 | 268 | 5176 | 43.26% | 1984 | 742 | 2007 | 30305 |
| boundary | normalized | 1327 | 109 | 281 | 5203 | 32.39% | 1725 | 792 | 1337 | 29585 |
| decoder | strict | 1825 | 190 | 181 | 5176 | 42.20% | 2012 | 715 | 1865 | 30305 |
| decoder | normalized | 1273 | 170 | 188 | 5203 | 31.08% | 1750 | 769 | 1199 | 29585 |
| live | strict | 1833 | 197 | 180 | 5176 | 42.35% | 2020 | 757 | 1857 | 30305 |
| live | normalized | 1276 | 180 | 190 | 5203 | 31.24% | 1760 | 817 | 1197 | 29585 |
| grammar | strict | 1825 | 192 | 183 | 5176 | 42.25% | 2017 | 760 | 1846 | 30305 |
| grammar | normalized | 1268 | 176 | 194 | 5203 | 31.21% | 1759 | 819 | 1188 | 29585 |
| punct | strict | 1581 | 192 | 183 | 5176 | 36.89% | 2013 | 770 | 1571 | 30305 |
| punct | normalized | 1268 | 176 | 194 | 5203 | 31.21% | 1759 | 819 | 1188 | 29585 |

## Other views (none of these is the headline)

| Stage | Lenient orthography WER (diagnosis only) | Strict WER against the dataset's normalised reference | Norm. WER without number references | Number references left out | Empty hypotheses |
| --- | --- | --- | --- | --- | --- |
| upstream | 31.46% | 35.70% | 31.25% | 38 | 0 |
| raw | 31.33% | 35.61% | 31.50% | 38 | 0 |
| boundary | 31.12% | 35.40% | 31.25% | 38 | 0 |
| decoder | 29.43% | 34.04% | 29.64% | 38 | 0 |
| live | 29.71% | 34.31% | 29.73% | 38 | 0 |
| grammar | 29.58% | 34.14% | 29.62% | 38 | 0 |
| punct | 29.58% | 37.77% | 29.62% | 38 | 0 |

Reference audit: our normalisation of the raw reference differs from our normalisation of the dataset's normalised reference in 0 of 305 utterances.

## Word boundaries

| Stage | Boundary accuracy | Joins | Splits | Only spaces differ | WER norm. | WER if boundaries free | Points due to boundaries |
| --- | --- | --- | --- | --- | --- | --- | --- |
| upstream | 97.67% | 45 | 16 | 3 | 33.25% | 30.87% | +2.38 |
| raw | 97.28% | 47 | 25 | 4 | 33.21% | 30.42% | +2.79 |
| boundary | 97.49% | 47 | 19 | 3 | 33.00% | 30.44% | +2.56 |
| decoder | 97.70% | 37 | 29 | 4 | 31.35% | 28.83% | +2.52 |
| live | 97.66% | 37 | 30 | 4 | 31.64% | 29.08% | +2.56 |
| grammar | 97.60% | 38 | 31 | 5 | 31.48% | 28.85% | +2.63 |
| punct | 97.60% | 38 | 31 | 5 | 31.48% | 28.85% | +2.63 |

## Spelling proxies

These are proxies. Grammatical correctness is NOT_MEASURED (needs human rating).

| Stage | Non-word rate | Reference words in list | Substitutions that are non-words | Substitutions that are real words |
| --- | --- | --- | --- | --- |
| upstream | 23.30% | 82.67% | 29.75% | 27.63% |
| raw | 23.18% | 82.67% | 29.19% | 28.59% |
| boundary | 23.26% | 82.67% | 29.24% | 28.49% |
| decoder | 19.83% | 82.67% | 21.45% | 35.04% |
| live | 19.92% | 82.67% | 21.63% | 34.95% |
| grammar | 19.60% | 82.67% | 21.06% | 35.17% |
| punct | 19.60% | 82.67% | 21.06% | 35.17% |

| Near-miss category (share of substitutions) | upstream | raw | boundary | decoder | live | grammar | punct |
| --- | --- | --- | --- | --- | --- | --- | --- |
| halant_conjunct_only | 10 (0.76%) | 12 (0.90%) | 12 (0.90%) | 10 (0.79%) | 12 (0.94%) | 11 (0.87%) | 11 (0.87%) |
| hrasva_dirgha_only | 43 (3.26%) | 46 (3.44%) | 46 (3.47%) | 50 (3.93%) | 48 (3.76%) | 50 (3.94%) | 50 (3.94%) |
| matra_only | 104 (7.87%) | 113 (8.46%) | 113 (8.52%) | 92 (7.23%) | 95 (7.45%) | 92 (7.26%) | 92 (7.26%) |
| nasal_sign_only | 23 (1.74%) | 23 (1.72%) | 23 (1.73%) | 23 (1.81%) | 24 (1.88%) | 24 (1.89%) | 24 (1.89%) |
| other | 1084 (82.06%) | 1086 (81.29%) | 1077 (81.16%) | 1027 (80.68%) | 1028 (80.56%) | 1021 (80.52%) | 1021 (80.52%) |
| suffix_marker_only | 57 (4.31%) | 56 (4.19%) | 56 (4.22%) | 71 (5.58%) | 69 (5.41%) | 70 (5.52%) | 70 (5.52%) |

## Unicode

| Stage | Unicode accuracy | NFC only | Zero width only | Mark order | Hypothesis words not NFC |
| --- | --- | --- | --- | --- | --- |
| upstream | 99.77% | 0 | 8 | 0 | 0 |
| raw | 99.75% | 0 | 9 | 0 | 0 |
| boundary | 99.75% | 0 | 9 | 0 | 0 |
| decoder | 99.76% | 0 | 9 | 0 | 0 |
| live | 99.76% | 0 | 9 | 0 | 0 |
| grammar | 99.84% | 0 | 6 | 0 | 0 |
| punct | 99.84% | 0 | 6 | 0 | 0 |

## Punctuation (scored apart from words)

Stage `live`: 302 utterances with punctuated references, 3 without (0 marks added to those), 0 doubled-punctuation runs.

Stage `punct`: 302 utterances with punctuated references, 3 without (3 marks added to those), 0 doubled-punctuation runs.

| Stage | Mark | In reference | Precision | Recall | F1 |
| --- | --- | --- | --- | --- | --- |
| live | । | 328 | NOT_MEASURED | 0.00% | 0.00% |
| live | , | 206 | NOT_MEASURED | 0.00% | 0.00% |
| live | ? | 0 | NOT_MEASURED | NOT_MEASURED | NOT_MEASURED |
| live | ! | 3 | NOT_MEASURED | 0.00% | 0.00% |
| live | all | 537 | NOT_MEASURED | 0.00% | 0.00% |
| punct | । | 328 | 98.94% | 85.06% | 91.48% |
| punct | , | 206 | NOT_MEASURED | 0.00% | 0.00% |
| punct | ? | 0 | NOT_MEASURED | NOT_MEASURED | NOT_MEASURED |
| punct | ! | 3 | NOT_MEASURED | 0.00% | 0.00% |
| punct | all | 537 | 98.94% | 51.96% | 68.13% |

## Capture, repetition, names and code switching

| Stage | First word | First deleted | Last word | Last deleted | Repeats per 100 utt / 1000 words | Proper nouns | Latin tokens |
| --- | --- | --- | --- | --- | --- | --- | --- |
| upstream | 72.13% | 26 | 91.48% | 0 | 0.66 / 0.40 | NOT_MEASURED | NOT_MEASURED |
| raw | 72.46% | 21 | 91.15% | 0 | 0.98 / 0.60 | NOT_MEASURED | NOT_MEASURED |
| boundary | 72.46% | 21 | 91.15% | 0 | 0.98 / 0.60 | NOT_MEASURED | NOT_MEASURED |
| decoder | 74.75% | 17 | 91.48% | 0 | 1.31 / 0.77 | NOT_MEASURED | NOT_MEASURED |
| live | 74.75% | 17 | 91.15% | 0 | 1.31 / 0.77 | NOT_MEASURED | NOT_MEASURED |
| grammar | 74.43% | 16 | 91.48% | 0 | 1.31 / 0.77 | NOT_MEASURED | NOT_MEASURED |
| punct | 74.43% | 16 | 91.48% | 0 | 1.31 / 0.77 | NOT_MEASURED | NOT_MEASURED |

Capture failures in stage `punct` (first 10 of each):

| Position | Utterance | Expected | Got | Outcome |
| --- | --- | --- | --- | --- |
| first word | fleurs-ne_np/dev/1552:10377058460880764180#5 | षडयन्त्रको | षड्यन्त्रको | substituted |
| first word | fleurs-ne_np/dev/1596:10514060434053016556#7 | प्रकृतिवादी | प्रकृतवादी | substituted |
| first word | fleurs-ne_np/dev/1564:11769961682311887786#27 | केही | तिनीहरू | substituted |
| first word | fleurs-ne_np/dev/1630:12086647832851181173#30 | मेक्सिकोका |  | deleted |
| first word | fleurs-ne_np/dev/1538:1219404957706912804#31 | पोइन्ट | वेट | substituted |
| first word | fleurs-ne_np/dev/1578:1226312207629493808#32 | तब |  | deleted |
| first word | fleurs-ne_np/dev/1559:12289932433910173129#34 | लेखिएअनुसार | अनुसार | substituted |
| first word | fleurs-ne_np/dev/1552:12421729578735296917#36 | षडयन्त्रको |  | deleted |
| first word | fleurs-ne_np/dev/1582:12633102224736826739#45 | हिब्रु | हिभो | substituted |
| first word | fleurs-ne_np/dev/1657:12711011174872926033#49 | यात्रको | यात्राको | substituted |
| last word | fleurs-ne_np/dev/1645:10727837349455317788#12 | पार्यो | पारियो | substituted |
| last word | fleurs-ne_np/dev/1627:11616644653101196543#25 | हुँदैनन् | हुँदैन | substituted |
| last word | fleurs-ne_np/dev/1587:11739704600483676088#26 | थिए | थियो | substituted |
| last word | fleurs-ne_np/dev/1633:12066183778688660143#29 | छन् | समार्थ | substituted |
| last word | fleurs-ne_np/dev/1578:1226312207629493808#32 | लिए | गरे | substituted |
| last word | fleurs-ne_np/dev/1582:12633102224736826739#45 | बित्थ्यो | बित्यो | substituted |
| last word | fleurs-ne_np/dev/1526:13578032410597778162#62 | उदाउँदैन | उठाउँदैन | substituted |
| last word | fleurs-ne_np/dev/1587:13905744308861383008#70 | थिए | थियो | substituted |
| last word | fleurs-ne_np/dev/1576:14300765519960117713#77 | समेट्दछ | छ | substituted |
| last word | fleurs-ne_np/dev/1613:15105853446778942110#98 | झार्दछ | झार्दछन् | substituted |

## What each stage contributes

Change in WER is in percentage points; negative is better.

| Step | Profile | n | Improved | Worsened | Unchanged | Words fixed | Words broken | WER change | 95% CI |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| upstream to raw | strict | 305 | 43 | 35 | 227 | 41 | 50 | -0.10 | -0.55 to +0.34 |
| upstream to raw | normalized | 305 | 44 | 41 | 220 | 48 | 55 | -0.04 | -0.53 to +0.43 |
| raw to boundary | strict | 305 | 6 | 1 | 298 | 8 | 2 | -0.21 | -0.44 to -0.02 |
| raw to boundary | normalized | 305 | 6 | 1 | 298 | 8 | 2 | -0.21 | -0.44 to -0.02 |
| boundary to decoder | strict | 305 | 78 | 31 | 196 | 152 | 17 | -1.31 | -1.86 to -0.71 |
| boundary to decoder | normalized | 305 | 89 | 31 | 185 | 168 | 21 | -1.65 | -2.23 to -1.01 |
| decoder to live | strict | 305 | 5 | 11 | 289 | 5 | 12 | +0.27 | +0.00 to +0.58 |
| decoder to live | normalized | 305 | 5 | 11 | 289 | 6 | 11 | +0.29 | +0.00 to +0.61 |
| live to grammar | strict | 305 | 16 | 10 | 279 | 17 | 12 | -0.19 | -0.46 to +0.06 |
| live to grammar | normalized | 305 | 18 | 11 | 276 | 19 | 15 | -0.15 | -0.46 to +0.15 |
| grammar to punct | strict | 305 | 247 | 3 | 55 | 247 | 3 | -4.71 | -5.18 to -4.26 |
| grammar to punct | normalized | 305 | 0 | 0 | 305 | 0 | 0 | +0.00 | +0.00 to +0.00 |
| upstream to punct | strict | 305 | 234 | 19 | 52 | 420 | 46 | -6.26 | -7.14 to -5.41 |
| upstream to punct | normalized | 305 | 102 | 42 | 161 | 193 | 48 | -1.77 | -2.55 to -0.97 |

Harmful edits, upstream to raw (normalised, top 10):

| correct_before | after | count | example |
| --- | --- | --- | --- |
| र | (deleted) | 2 | fleurs-ne_np/dev/1539:3005872004546044184#189 |
| विश्वयुद्धको | युद्धको | 2 | fleurs-ne_np/dev/1557:10962678535208198585#16 |
| 108 | 1088 | 1 | fleurs-ne_np/dev/1532:513805687066493166#223 |
| 116 | (deleted) | 1 | fleurs-ne_np/dev/1586:10947613517732429675#15 |
| 8 | 5 | 1 | fleurs-ne_np/dev/1520:17006475218136305986#136 |
| अन्तिम | राष्ट्रसङघले | 1 | fleurs-ne_np/dev/1510:12830597223951814537#51 |
| अस्ट्रेलिया | जनामध्येष्ट | 1 | fleurs-ne_np/dev/1520:17006475218136305986#136 |
| आपत्तिजनक | जनक | 1 | fleurs-ne_np/dev/1568:9159290634868064361#284 |
| इजिप्टियनहरू | इजिप्पियनहरू | 1 | fleurs-ne_np/dev/1631:13764245966272446283#67 |
| उपग्रह | उपग | 1 | fleurs-ne_np/dev/1573:17924743807757550847#154 |

Fixes, upstream to raw (normalised, top 10):

| before | correct_after | count | example |
| --- | --- | --- | --- |
| (deleted) | उनीहरूको | 1 | fleurs-ne_np/dev/1544:1559581181514252313#106 |
| (deleted) | उप | 1 | fleurs-ne_np/dev/1589:2189161591070781086#171 |
| (deleted) | खुल्ला | 1 | fleurs-ne_np/dev/1569:16856875635304670225#132 |
| (deleted) | खेल | 1 | fleurs-ne_np/dev/1527:8003303582811946675#269 |
| (deleted) | जुन | 1 | fleurs-ne_np/dev/1523:11277680567524731960#22 |
| (deleted) | तीन | 1 | fleurs-ne_np/dev/1572:13197675710425348388#57 |
| (deleted) | दङ्गा | 1 | fleurs-ne_np/dev/1511:3834118548945202359#201 |
| (deleted) | पृथ्वीको | 1 | fleurs-ne_np/dev/1581:2114137983993892119#167 |
| (deleted) | फरक | 1 | fleurs-ne_np/dev/1512:16131980261954567895#116 |
| (deleted) | भनेर | 1 | fleurs-ne_np/dev/1547:2750535762142697345#182 |

Harmful edits, raw to boundary (normalised, top 10):

| correct_before | after | count | example |
| --- | --- | --- | --- |
| गर्न | प्राप्त | 1 | fleurs-ne_np/dev/1544:1559581181514252313#106 |
| मा | सुपरजीमा | 1 | fleurs-ne_np/dev/1630:13874391449869264743#69 |

Fixes, raw to boundary (normalised, top 10):

| before | correct_after | count | example |
| --- | --- | --- | --- |
| युद्धको | विश्वयुद्धको | 2 | fleurs-ne_np/dev/1557:10962678535208198585#16 |
| अघि | गर्नुअघि | 1 | fleurs-ne_np/dev/1623:16699924088721348441#130 |
| जनक | आपत्तिजनक | 1 | fleurs-ne_np/dev/1568:9159290634868064361#284 |
| जीवन | र | 1 | fleurs-ne_np/dev/1544:1559581181514252313#106 |
| पूर्ण | मैत्रीपूर्ण | 1 | fleurs-ne_np/dev/1635:14392026074822359645#81 |
| मक् | सजिलै | 1 | fleurs-ne_np/dev/1544:1559581181514252313#106 |
| साथी | जीवनसाथी | 1 | fleurs-ne_np/dev/1544:1559581181514252313#106 |

Harmful edits, boundary to decoder (normalised, top 10):

| correct_before | after | count | example |
| --- | --- | --- | --- |
| 1400 | (deleted) | 1 | fleurs-ne_np/dev/1520:343995457086792140#195 |
| अनुभवसहित | अनुभवसित | 1 | fleurs-ne_np/dev/1576:15750094249377020369#109 |
| अमेरिकाभर | (deleted) | 1 | fleurs-ne_np/dev/1580:7641681860521028212#261 |
| उनीहरूको | तिनीहरूहरूको | 1 | fleurs-ne_np/dev/1544:1559581181514252313#106 |
| उनीहरूमध्ये | मध्ये | 1 | fleurs-ne_np/dev/1598:16559371483582535660#127 |
| कार | कायर | 1 | fleurs-ne_np/dev/1598:171573633644160142#139 |
| गरे | रस्त | 1 | fleurs-ne_np/dev/1636:14857601904351289404#94 |
| झार्दछ | झार्दछन् | 1 | fleurs-ne_np/dev/1613:15105853446778942110#98 |
| टुटफुट | फुट | 1 | fleurs-ne_np/dev/1562:16409858815076989674#123 |
| दक्षिण | यान्यपि | 1 | fleurs-ne_np/dev/1617:12687144293698811744#46 |

Fixes, boundary to decoder (normalised, top 10):

| before | correct_after | count | example |
| --- | --- | --- | --- |
| (deleted) | र | 5 | fleurs-ne_np/dev/1649:10608443308214656017#10 |
| (deleted) | जुन | 2 | fleurs-ne_np/dev/1532:16293575487468905750#119 |
| (deleted) | धर्म | 2 | fleurs-ne_np/dev/1595:12799068692103029744#50 |
| (deleted) | धेरै | 2 | fleurs-ne_np/dev/1524:11219680106557671997#21 |
| (deleted) | प्रतिवेदन | 2 | fleurs-ne_np/dev/1569:16856875635304670225#132 |
| (deleted) | सुपर | 2 | fleurs-ne_np/dev/1630:11778628902202778789#28 |
| जनामध्येष्ट | अस्ट्रेलिया | 2 | fleurs-ne_np/dev/1520:17006475218136305986#136 |
| सुपरजीमा | जीमा | 2 | fleurs-ne_np/dev/1527:8003303582811946675#269 |
| सुरक्षापट्टीहरू | पट्टीहरू | 2 | fleurs-ne_np/dev/1613:14084794185337645815#73 |
| (deleted) | 116 | 1 | fleurs-ne_np/dev/1586:10947613517732429675#15 |

Harmful edits, decoder to live (normalised, top 10):

| correct_before | after | count | example |
| --- | --- | --- | --- |
| 11 | वर्षे | 1 | fleurs-ne_np/dev/1637:5129247518824140168#222 |
| आफ्ना | आफ्नो | 1 | fleurs-ne_np/dev/1637:5129247518824140168#222 |
| चिनी | चिन्नी | 1 | fleurs-ne_np/dev/1620:9380050616925133046#288 |
| ठूला | बोले | 1 | fleurs-ne_np/dev/1525:9996595624972455391#305 |
| दिन्छ | दििन्छ | 1 | fleurs-ne_np/dev/1549:2182116146370784091#170 |
| नट | दौडहिड | 1 | fleurs-ne_np/dev/1586:9708484338760920188#299 |
| पाँचौं | पाँचौँ | 1 | fleurs-ne_np/dev/1515:14551248043181534433#85 |
| प्रमाणित | परमाणित | 1 | fleurs-ne_np/dev/1542:16343322401509312826#121 |
| फिनिस | नटफिनिस | 1 | fleurs-ne_np/dev/1586:9708484338760920188#299 |
| मिलरले | मिललरले | 1 | fleurs-ne_np/dev/1644:16341010613153921094#120 |

Fixes, decoder to live (normalised, top 10):

| before | correct_after | count | example |
| --- | --- | --- | --- |
| (deleted) | 116 | 1 | fleurs-ne_np/dev/1586:9708484338760920188#299 |
| (deleted) | तेल | 1 | fleurs-ne_np/dev/1602:4015522197356765720#206 |
| 116मध्ये | मध्ये | 1 | fleurs-ne_np/dev/1586:9708484338760920188#299 |
| किलाग्रहण | ग्रहण | 1 | fleurs-ne_np/dev/1564:11769961682311887786#27 |
| परि | प्रयोग | 1 | fleurs-ne_np/dev/1548:10833554058474932947#14 |
| संरचारले | संरचनाले | 1 | fleurs-ne_np/dev/1546:9918506275641454179#303 |

Harmful edits, live to grammar (normalised, top 10):

| correct_before | after | count | example |
| --- | --- | --- | --- |
| कानून | कानुन | 4 | fleurs-ne_np/dev/1584:15766093259565361407#110 |
| गर्दैछन् | छन् | 2 | fleurs-ne_np/dev/1551:4932196627251373575#218 |
| मा | 15 | 2 | fleurs-ne_np/dev/1630:11778628902202778789#28 |
| छ | राखिनेछ | 1 | fleurs-ne_np/dev/1552:14329129433972541355#78 |
| धैर्यवान | धैर्यवान् | 1 | fleurs-ne_np/dev/1592:5625042880179583722#233 |
| प्रतिकात्मक | प्रतीकात्मक | 1 | fleurs-ne_np/dev/1539:3005872004546044184#189 |
| बीचको | बीचकोका | 1 | fleurs-ne_np/dev/1570:7003896230842202328#255 |
| मा | जीमा | 1 | fleurs-ne_np/dev/1630:13874391449869264743#69 |
| राखिने | (deleted) | 1 | fleurs-ne_np/dev/1552:14329129433972541355#78 |
| ले | चले | 1 | fleurs-ne_np/dev/1547:2750535762142697345#182 |

Fixes, live to grammar (normalised, top 10):

| before | correct_after | count | example |
| --- | --- | --- | --- |
| कानूनद्वारा | कानुनद्वारा | 2 | fleurs-ne_np/dev/1619:13860253435634776852#68 |
| (deleted) | पोल्याण्डका | 1 | fleurs-ne_np/dev/1527:10457792816923327789#6 |
| आद्रताले | आर्द्रताले | 1 | fleurs-ne_np/dev/1574:7402508860685456492#258 |
| आपत्त | सम्बन्धले | 1 | fleurs-ne_np/dev/1568:9989811207233375547#304 |
| उत्पीदनका | उत्पीडनका | 1 | fleurs-ne_np/dev/1632:13610079558848537200#63 |
| गिरजाघरहरू | गिर्जाघरहरू | 1 | fleurs-ne_np/dev/1525:9996595624972455391#305 |
| गुमाए | गुमाएँ | 1 | fleurs-ne_np/dev/1608:7316281029307732129#257 |
| तिर | माथितिर | 1 | fleurs-ne_np/dev/1611:2135902647969864685#168 |
| दर्शनिकहरू | दार्शनिकहरू | 1 | fleurs-ne_np/dev/1596:10514060434053016556#7 |
| दििन्छ | दिन्छ | 1 | fleurs-ne_np/dev/1549:2182116146370784091#170 |

Harmful edits, upstream to punct (normalised, top 10):

| correct_before | after | count | example |
| --- | --- | --- | --- |
| कानून | कानुन | 4 | fleurs-ne_np/dev/1584:15766093259565361407#110 |
| गर्दैछन् | छन् | 2 | fleurs-ne_np/dev/1551:4932196627251373575#218 |
| मा | 15 | 2 | fleurs-ne_np/dev/1630:11778628902202778789#28 |
| 108 | 1088 | 1 | fleurs-ne_np/dev/1532:513805687066493166#223 |
| 1400 | (deleted) | 1 | fleurs-ne_np/dev/1520:343995457086792140#195 |
| 8 | 5 | 1 | fleurs-ne_np/dev/1520:17006475218136305986#136 |
| अनुभवसहित | अनुभवसित | 1 | fleurs-ne_np/dev/1576:15750094249377020369#109 |
| अमेरिकाभर | (deleted) | 1 | fleurs-ne_np/dev/1580:7641681860521028212#261 |
| इजिप्टियनहरू | इजिप्पियनहरू | 1 | fleurs-ne_np/dev/1631:13764245966272446283#67 |
| उनीहरूमध्ये | मध्ये | 1 | fleurs-ne_np/dev/1598:16559371483582535660#127 |

Fixes, upstream to punct (normalised, top 10):

| before | correct_after | count | example |
| --- | --- | --- | --- |
| (deleted) | र | 4 | fleurs-ne_np/dev/1649:10608443308214656017#10 |
| (deleted) | जुन | 3 | fleurs-ne_np/dev/1523:11277680567524731960#22 |
| (deleted) | धर्म | 2 | fleurs-ne_np/dev/1595:12799068692103029744#50 |
| (deleted) | धेरै | 2 | fleurs-ne_np/dev/1524:11219680106557671997#21 |
| (deleted) | प्रतिवेदन | 2 | fleurs-ne_np/dev/1569:16856875635304670225#132 |
| (deleted) | यस | 2 | fleurs-ne_np/dev/1567:12565068546273201971#43 |
| (deleted) | सुपर | 2 | fleurs-ne_np/dev/1630:11778628902202778789#28 |
| कानूनद्वारा | कानुनद्वारा | 2 | fleurs-ne_np/dev/1619:13860253435634776852#68 |
| जनामध्येष्ट | अस्ट्रेलिया | 2 | fleurs-ne_np/dev/1520:343995457086792140#195 |
| सुपरजीमा | जीमा | 2 | fleurs-ne_np/dev/1527:8003303582811946675#269 |

## Breakdowns (normalised WER)

Category: NOT_MEASURED

Speaker: NOT_MEASURED

| Utterance length | n | upstream | raw | boundary | decoder | live | grammar | punct |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 06-10 words | 48 | 36.03% | 35.29% | 35.29% | 35.78% | 36.03% | 36.52% | 36.52% |
| 11-20 words | 178 | 29.74% | 29.45% | 29.30% | 27.93% | 27.86% | 27.79% | 27.79% |
| 21+ words | 79 | 37.50% | 37.94% | 37.60% | 35.13% | 35.92% | 35.52% | 35.52% |

| Dataset | n | upstream | raw | boundary | decoder | live | grammar | punct |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| fleurs-ne_np | 305 | 33.25% | 33.21% | 33.00% | 31.35% | 31.64% | 31.48% | 31.48% |

| Split | n | upstream | raw | boundary | decoder | live | grammar | punct |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| dev | 305 | 33.25% | 33.21% | 33.00% | 31.35% | 31.64% | 31.48% | 31.48% |

## Timing and resources

| Measure | Value |
| --- | --- |
| offline_compute_ms | p50 421.7, p95 862.3 (n=305) |
| offline_real_time_factor | 0.04378 |
| live_total_compute_ms | p50 412.3, p95 815.0 (n=305) |
| live_real_time_factor | 0.042182 |
| cold_load_ms | 1021.3035 |
| peak_rss_mb | 387.828125 |
| cpu_seconds | 638.55 |
| cpu_percent | NOT_MEASURED |
| mic_startup_ms | NOT_MEASURED |
| real_time_factor_reported | 0.043466 |
| machine | Raspberry Pi 5 Model B Rev 1.0, Linux aarch64, 4 cores, JVM 17.0.21.1 (desktop JVM, NOT an Android device) |

## Normalisation rules

| Rule | Profiles | What it does |
| --- | --- | --- |
| nfc | strict, normalized, lenient_orthography | Unicode Normalization Form C. |
| remove_zero_width | normalized, lenient_orthography | Delete ZWJ, ZWNJ, ZWSP, word joiner, BOM and soft hyphen. |
| nukta_form | normalized, lenient_orthography | Write U+0929, U+0931 and U+0934 as base letter plus U+093C. |
| unify_digits | normalized, lenient_orthography | Devanagari digits become ASCII digits. |
| digit_grouping | normalized, lenient_orthography | Delete a comma that groups digits (1,00,000 or 100,000). |
| hyphen_as_space | normalized, lenient_orthography | Hyphens and dashes become a space (this rule splits words). |
| remove_punctuation | normalized, lenient_orthography | Apostrophes between letters are deleted, and so is a closing bracket or quote between a letter and a Devanagari suffix ('(FTIR)मार्फत' is one word); '.' and ':' between digits are kept; % ‰ & @ # are kept; every other punctuation character and '\|' becomes a space. |
| lowercase_latin | normalized, lenient_orthography | Lower-case letters that have case (Latin). |
| fold_vowel_length | lenient_orthography | Diagnosis only: ई→इ, ऊ→उ, ी→ि, ू→ु. |
| fold_sibilants | lenient_orthography | Diagnosis only: श and ष become स. |
| fold_ba_va | lenient_orthography | Diagnosis only: व becomes ब. |
| fold_nasals | lenient_orthography | Diagnosis only: homorganic nasal plus virama and ँ become ं. |
| collapse_whitespace | strict, normalized, lenient_orthography | Runs of white space become one space; trim both ends. |
