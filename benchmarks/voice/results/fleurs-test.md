# Voice typing benchmark report

Scorer 1.3.1, normalisation 1.0.0 (fingerprint `d9cc8b224e3b`), bootstrap seed 20261223, 2000 resamples.

| Input file | Utterances | SHA-256 |
| --- | --- | --- |
| fleurs-test.jsonl | 726 | `588ddd72da12` |

## What was scored

| Item | Value |
| --- | --- |
| Utterances scored | 726 |
| Distinct prompts | 343 |
| Excluded | 0 (none) |
| Reference words (strict / normalised) | 13307 / 13349 |
| Speakers | NOT_MEASURED |
| Audio seconds | 8224.14 |
| Datasets and splits | fleurs-ne_np/test |
| References containing digits | 138 |
| Reference set SHA-256 | `be83d610e90d` |

Known limitation: digits and number words are not equated. A correct spoken number written the other way counts as an error. See the view without number-bearing references below.

## Headline: all views side by side

Headline view for this set: `normalized`. Strict is always shown.

| Stage | n | Missing | WER strict | WER norm. | WER norm.+variants | WER norm.+spoken | WER norm.+variants+spoken | WER norm. 95% CI | CER strict | CER norm. | CER norm. 95% CI | Exact sentence norm. |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| upstream | 726 | 0 | 43.08% | 33.67% | n/a | n/a | n/a | 32.13% to 35.28% | 14.71% | 12.27% | 11.50% to 13.14% | 2.34% |
| raw | 726 | 0 | 43.12% | 33.70% | n/a | n/a | n/a | 32.17% to 35.26% | 14.68% | 12.23% | 11.45% to 13.07% | 2.20% |
| boundary | 726 | 0 | 42.97% | 33.56% | n/a | n/a | n/a | 32.02% to 35.17% | 14.68% | 12.23% | 11.45% to 13.07% | 2.20% |
| decoder | 726 | 0 | 41.49% | 31.73% | n/a | n/a | n/a | 30.19% to 33.36% | 14.22% | 11.78% | 11.00% to 12.63% | 3.17% |
| live | 726 | 0 | 41.51% | 31.76% | n/a | n/a | n/a | 30.22% to 33.42% | 14.17% | 11.73% | 10.95% to 12.58% | 2.89% |
| grammar | 726 | 0 | 41.26% | 31.49% | n/a | n/a | n/a | 29.96% to 33.18% | 14.13% | 11.68% | 10.90% to 12.53% | 2.89% |
| punct | 726 | 0 | 36.99% | 31.49% | n/a | n/a | n/a | 29.96% to 33.18% | 13.28% | 11.68% | 10.90% to 12.53% | 2.89% |

CER is computed with all spaces removed.

## Error counts

| Stage | Profile | Word S | Word I | Word D | Words | Mean per-utterance WER | Char S | Char I | Char D | Chars |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| upstream | strict | 4719 | 347 | 667 | 13307 | 43.83% | 4795 | 1602 | 4960 | 77190 |
| upstream | normalized | 3460 | 336 | 698 | 13349 | 33.89% | 4162 | 1715 | 3387 | 75504 |
| raw | strict | 4708 | 364 | 666 | 13307 | 43.88% | 4780 | 1600 | 4949 | 77190 |
| raw | normalized | 3456 | 349 | 693 | 13349 | 33.96% | 4158 | 1705 | 3368 | 75504 |
| boundary | strict | 4703 | 346 | 669 | 13307 | 43.72% | 4780 | 1600 | 4949 | 77190 |
| boundary | normalized | 3447 | 334 | 699 | 13349 | 33.78% | 4158 | 1705 | 3368 | 75504 |
| decoder | strict | 4598 | 492 | 431 | 13307 | 42.39% | 4814 | 1603 | 4562 | 77190 |
| decoder | normalized | 3312 | 471 | 452 | 13349 | 32.10% | 4188 | 1717 | 2990 | 75504 |
| live | strict | 4597 | 499 | 428 | 13307 | 42.36% | 4797 | 1603 | 4541 | 77190 |
| live | normalized | 3313 | 478 | 449 | 13349 | 32.07% | 4173 | 1717 | 2969 | 75504 |
| grammar | strict | 4562 | 494 | 435 | 13307 | 42.12% | 4794 | 1598 | 4513 | 77190 |
| grammar | normalized | 3275 | 473 | 456 | 13349 | 31.81% | 4166 | 1707 | 2946 | 75504 |
| punct | strict | 3993 | 494 | 435 | 13307 | 37.13% | 4780 | 1613 | 3859 | 77190 |
| punct | normalized | 3275 | 473 | 456 | 13349 | 31.81% | 4166 | 1707 | 2946 | 75504 |

## Other views (none of these is the headline)

| Stage | Lenient orthography WER (diagnosis only) | Strict WER against the dataset's normalised reference | Norm. WER without number references | Number references left out | Empty hypotheses |
| --- | --- | --- | --- | --- | --- |
| upstream | 31.80% | 35.55% | 32.81% | 138 | 0 |
| raw | 31.86% | 35.63% | 32.85% | 138 | 0 |
| boundary | 31.70% | 35.45% | 32.71% | 138 | 0 |
| decoder | 29.70% | 33.72% | 30.89% | 138 | 0 |
| live | 29.72% | 33.76% | 30.93% | 138 | 0 |
| grammar | 29.52% | 33.48% | 30.61% | 138 | 0 |
| punct | 29.52% | 36.74% | 30.61% | 138 | 0 |

Reference audit: our normalisation of the raw reference differs from our normalisation of the dataset's normalised reference in 0 of 726 utterances.

## Word boundaries

| Stage | Boundary accuracy | Joins | Splits | Only spaces differ | WER norm. | WER if boundaries free | Points due to boundaries |
| --- | --- | --- | --- | --- | --- | --- | --- |
| upstream | 97.01% | 123 | 88 | 5 | 33.67% | 30.56% | +3.11 |
| raw | 96.88% | 123 | 98 | 7 | 33.70% | 30.45% | +3.24 |
| boundary | 96.99% | 127 | 86 | 7 | 33.56% | 30.44% | +3.12 |
| decoder | 97.06% | 104 | 115 | 9 | 31.73% | 28.51% | +3.21 |
| live | 97.03% | 108 | 114 | 9 | 31.76% | 28.51% | +3.25 |
| grammar | 97.12% | 108 | 108 | 9 | 31.49% | 28.31% | +3.18 |
| punct | 97.12% | 108 | 108 | 9 | 31.49% | 28.31% | +3.18 |

## Spelling proxies

These are proxies. Grammatical correctness is NOT_MEASURED (needs human rating).

| Stage | Non-word rate | Reference words in list | Substitutions that are non-words | Substitutions that are real words |
| --- | --- | --- | --- | --- |
| upstream | 23.00% | 83.68% | 31.73% | 28.01% |
| raw | 22.82% | 83.68% | 31.63% | 27.72% |
| boundary | 22.90% | 83.68% | 31.77% | 27.53% |
| decoder | 19.44% | 83.68% | 23.64% | 33.70% |
| live | 19.43% | 83.68% | 23.57% | 33.81% |
| grammar | 19.07% | 83.68% | 22.63% | 34.35% |
| punct | 19.07% | 83.68% | 22.63% | 34.35% |

| Near-miss category (share of substitutions) | upstream | raw | boundary | decoder | live | grammar | punct |
| --- | --- | --- | --- | --- | --- | --- | --- |
| halant_conjunct_only | 46 (1.33%) | 46 (1.33%) | 47 (1.36%) | 39 (1.18%) | 41 (1.24%) | 36 (1.10%) | 36 (1.10%) |
| hrasva_dirgha_only | 120 (3.47%) | 114 (3.30%) | 117 (3.39%) | 131 (3.96%) | 131 (3.95%) | 128 (3.91%) | 128 (3.91%) |
| matra_only | 262 (7.57%) | 250 (7.23%) | 250 (7.25%) | 211 (6.37%) | 209 (6.31%) | 202 (6.17%) | 202 (6.17%) |
| nasal_sign_only | 73 (2.11%) | 77 (2.23%) | 77 (2.23%) | 76 (2.29%) | 75 (2.26%) | 75 (2.29%) | 75 (2.29%) |
| other | 2835 (81.94%) | 2843 (82.26%) | 2830 (82.10%) | 2715 (81.97%) | 2717 (82.01%) | 2692 (82.20%) | 2692 (82.20%) |
| suffix_marker_only | 124 (3.58%) | 126 (3.65%) | 126 (3.66%) | 140 (4.23%) | 140 (4.23%) | 142 (4.34%) | 142 (4.34%) |

## Unicode

| Stage | Unicode accuracy | NFC only | Zero width only | Mark order | Hypothesis words not NFC |
| --- | --- | --- | --- | --- | --- |
| upstream | 99.88% | 0 | 11 | 0 | 0 |
| raw | 99.88% | 0 | 11 | 0 | 0 |
| boundary | 99.88% | 0 | 11 | 0 | 0 |
| decoder | 99.87% | 0 | 12 | 0 | 0 |
| live | 99.87% | 0 | 12 | 0 | 0 |
| grammar | 99.85% | 0 | 14 | 0 | 0 |
| punct | 99.85% | 0 | 14 | 0 | 0 |

## Punctuation (scored apart from words)

Stage `live`: 726 utterances with punctuated references, 0 without (0 marks added to those), 0 doubled-punctuation runs.

Stage `punct`: 726 utterances with punctuated references, 0 without (0 marks added to those), 0 doubled-punctuation runs.

| Stage | Mark | In reference | Precision | Recall | F1 |
| --- | --- | --- | --- | --- | --- |
| live | । | 851 | NOT_MEASURED | 0.00% | 0.00% |
| live | , | 443 | NOT_MEASURED | 0.00% | 0.00% |
| live | ? | 1 | NOT_MEASURED | 0.00% | 0.00% |
| live | ! | 2 | NOT_MEASURED | 0.00% | 0.00% |
| live | all | 1297 | NOT_MEASURED | 0.00% | 0.00% |
| punct | । | 851 | 99.25% | 78.03% | 87.37% |
| punct | , | 443 | NOT_MEASURED | 0.00% | 0.00% |
| punct | ? | 1 | NOT_MEASURED | 0.00% | 0.00% |
| punct | ! | 2 | NOT_MEASURED | 0.00% | 0.00% |
| punct | all | 1297 | 99.25% | 51.20% | 67.55% |

## Capture, repetition, names and code switching

| Stage | First word | First deleted | Last word | Last deleted | Repeats per 100 utt / 1000 words | Proper nouns | Latin tokens |
| --- | --- | --- | --- | --- | --- | --- | --- |
| upstream | 63.36% | 64 | 87.74% | 1 | 1.24 / 0.69 | NOT_MEASURED | NOT_MEASURED |
| raw | 63.91% | 63 | 88.02% | 1 | 1.24 / 0.69 | NOT_MEASURED | NOT_MEASURED |
| boundary | 63.91% | 63 | 88.02% | 1 | 1.24 / 0.69 | NOT_MEASURED | NOT_MEASURED |
| decoder | 67.08% | 37 | 89.12% | 1 | 1.52 / 0.82 | NOT_MEASURED | NOT_MEASURED |
| live | 67.08% | 37 | 88.98% | 1 | 1.65 / 0.90 | NOT_MEASURED | NOT_MEASURED |
| grammar | 67.22% | 37 | 88.98% | 1 | 1.52 / 0.82 | NOT_MEASURED | NOT_MEASURED |
| punct | 67.22% | 37 | 88.98% | 1 | 1.52 / 0.82 | NOT_MEASURED | NOT_MEASURED |

Capture failures in stage `punct` (first 10 of each):

| Position | Utterance | Expected | Got | Outcome |
| --- | --- | --- | --- | --- |
| first word | fleurs-ne_np/test/1901:10173058289132403552#8 | द्यपि |  | deleted |
| first word | fleurs-ne_np/test/1736:10293145480095617430#12 | रोलान्डो |  | deleted |
| first word | fleurs-ne_np/test/1723:10307131837778198638#13 | सन् | सन्89 | substituted |
| first word | fleurs-ne_np/test/1805:10310589866877402849#15 | स्कटर्ब | स्कटर | substituted |
| first word | fleurs-ne_np/test/1711:10350353474777078920#17 | यी | प्रान्तहरूले | substituted |
| first word | fleurs-ne_np/test/1763:10378257327746320452#19 | जसरी | जसलाई | substituted |
| first word | fleurs-ne_np/test/1978:10387789025012893515#20 | स्प्रिङबोक्सका | बक्सका | substituted |
| first word | fleurs-ne_np/test/1843:10450448077917867406#22 | ड्युन्डी | दयन्डी | substituted |
| first word | fleurs-ne_np/test/1758:10462338528708734121#23 | द्विपहरूको | लेखहरूको | substituted |
| first word | fleurs-ne_np/test/1962:10621624116913369261#25 | ph | टिएच | substituted |
| last word | fleurs-ne_np/test/1972:10364434491474528132#18 | सोच्दैनन् | हुँदैन | substituted |
| last word | fleurs-ne_np/test/1763:10378257327746320452#19 | लगाउँछ | बनाउँछ | substituted |
| last word | fleurs-ne_np/test/1978:10387789025012893515#20 | गर्यो | गरियो | substituted |
| last word | fleurs-ne_np/test/1766:11465463162278742241#66 | टुक्रिन्छन् | टुक्राउँछन् | substituted |
| last word | fleurs-ne_np/test/1898:11926905123980441894#87 | गर्यो | गरे | substituted |
| last word | fleurs-ne_np/test/1741:11995352043233693719#93 | हो | छ | substituted |
| last word | fleurs-ne_np/test/1850:12029945032508469412#97 | भने | भन्ने | substituted |
| last word | fleurs-ne_np/test/1674:12130223253685977247#101 | छ | पर्छ | substituted |
| last word | fleurs-ne_np/test/1961:12484347841007966802#115 | हो | गरिन्छ | substituted |
| last word | fleurs-ne_np/test/1714:12572113419568868464#118 | गर्छन् | गर्दछन् | substituted |

## What each stage contributes

Change in WER is in percentage points; negative is better.

| Step | Profile | n | Improved | Worsened | Unchanged | Words fixed | Words broken | WER change | 95% CI |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| upstream to raw | strict | 726 | 83 | 90 | 553 | 120 | 108 | +0.04 | -0.25 to +0.32 |
| upstream to raw | normalized | 726 | 89 | 90 | 547 | 136 | 127 | +0.03 | -0.28 to +0.35 |
| raw to boundary | strict | 726 | 19 | 5 | 702 | 8 | 6 | -0.15 | -0.31 to -0.02 |
| raw to boundary | normalized | 726 | 17 | 7 | 702 | 15 | 12 | -0.13 | -0.34 to +0.05 |
| boundary to decoder | strict | 726 | 227 | 96 | 403 | 395 | 52 | -1.48 | -1.91 to -1.07 |
| boundary to decoder | normalized | 726 | 241 | 89 | 396 | 440 | 58 | -1.84 | -2.30 to -1.40 |
| decoder to live | strict | 726 | 19 | 18 | 689 | 28 | 24 | +0.02 | -0.09 to +0.14 |
| decoder to live | normalized | 726 | 19 | 19 | 688 | 30 | 28 | +0.04 | -0.10 to +0.18 |
| live to grammar | strict | 726 | 47 | 15 | 664 | 50 | 22 | -0.25 | -0.42 to -0.08 |
| live to grammar | normalized | 726 | 50 | 15 | 661 | 56 | 25 | -0.27 | -0.46 to -0.09 |
| grammar to punct | strict | 726 | 573 | 4 | 149 | 573 | 4 | -4.28 | -4.57 to -3.99 |
| grammar to punct | normalized | 726 | 0 | 0 | 726 | 0 | 0 | +0.00 | +0.00 to +0.00 |
| upstream to punct | strict | 726 | 557 | 50 | 119 | 1064 | 106 | -6.09 | -6.63 to -5.56 |
| upstream to punct | normalized | 726 | 281 | 103 | 342 | 541 | 114 | -2.17 | -2.70 to -1.67 |

Harmful edits, upstream to raw (normalised, top 10):

| correct_before | after | count | example |
| --- | --- | --- | --- |
| अर्कोतर्फ | तर्फ | 3 | fleurs-ne_np/test/1921:1566421330975788175#259 |
| एकसाथ | साथ | 3 | fleurs-ne_np/test/1815:12180264009709121320#102 |
| हुनुअघि | अघि | 3 | fleurs-ne_np/test/1947:10022685377830883165#1 |
| र | (deleted) | 2 | fleurs-ne_np/test/1741:11995352043233693719#93 |
| 20 | (deleted) | 1 | fleurs-ne_np/test/1960:9648707932255869970#722 |
| 40000भन्दा | भन्दा | 1 | fleurs-ne_np/test/1684:18320240045341951995#389 |
| अँध्यारो | अध्यारो | 1 | fleurs-ne_np/test/1734:8024149964944306834#653 |
| अदालतमा | आदालतमा | 1 | fleurs-ne_np/test/1669:6745060700990781664#604 |
| अफ्रिकाको | (deleted) | 1 | fleurs-ne_np/test/1707:6407774057263186948#588 |
| अश्लीलताका | अश्लताका | 1 | fleurs-ne_np/test/1671:3262907683777409516#454 |

Fixes, upstream to raw (normalised, top 10):

| before | correct_after | count | example |
| --- | --- | --- | --- |
| (deleted) | छुट्टा | 2 | fleurs-ne_np/test/1911:13087302796477561615#137 |
| छुट्टाछुट्टै | छुट्टै | 2 | fleurs-ne_np/test/1911:13087302796477561615#137 |
| (deleted) | अन्यत्र | 1 | fleurs-ne_np/test/1757:5448920941829862876#540 |
| (deleted) | आधाले | 1 | fleurs-ne_np/test/1813:14049351573887683724#189 |
| (deleted) | एक | 1 | fleurs-ne_np/test/1681:3134533728810076623#449 |
| (deleted) | कागजात | 1 | fleurs-ne_np/test/1682:1923357297820873670#396 |
| (deleted) | कि | 1 | fleurs-ne_np/test/1969:11452293302157059439#63 |
| (deleted) | क्रस्ट | 1 | fleurs-ne_np/test/1827:2672226953455467786#430 |
| (deleted) | खोजकर्ताहरूले | 1 | fleurs-ne_np/test/1842:11594380346109942844#74 |
| (deleted) | गस्ती | 1 | fleurs-ne_np/test/1716:6158771091387079253#573 |

Harmful edits, raw to boundary (normalised, top 10):

| correct_before | after | count | example |
| --- | --- | --- | --- |
| छुट्टा | (deleted) | 2 | fleurs-ne_np/test/1911:13087302796477561615#137 |
| छुट्टै | छुट्टाछुट्टै | 2 | fleurs-ne_np/test/1911:13087302796477561615#137 |
| को | ल्याइएकोको | 1 | fleurs-ne_np/test/1753:4291692961485384991#493 |
| पछि | मिनेटपछि | 1 | fleurs-ne_np/test/1773:11043021942636642425#44 |
| पछि | समयपछि | 1 | fleurs-ne_np/test/1773:17206593631543935842#337 |
| मिनेट | (deleted) | 1 | fleurs-ne_np/test/1773:11043021942636642425#44 |
| ल्याइएको | (deleted) | 1 | fleurs-ne_np/test/1753:4291692961485384991#493 |
| समय | (deleted) | 1 | fleurs-ne_np/test/1773:17206593631543935842#337 |
| हराउनुपर्ने | पर्ने | 1 | fleurs-ne_np/test/1954:238387214528160962#413 |
| हराउनुपर्ने | हराउनु | 1 | fleurs-ne_np/test/1954:8197803257636872912#659 |

Fixes, raw to boundary (normalised, top 10):

| before | correct_after | count | example |
| --- | --- | --- | --- |
| अघि | हुनुअघि | 3 | fleurs-ne_np/test/1947:10022685377830883165#1 |
| तर्फ | अर्कोतर्फ | 3 | fleurs-ne_np/test/1921:1566421330975788175#259 |
| साथ | एकसाथ | 3 | fleurs-ne_np/test/1815:12180264009709121320#102 |
| 3130 | को | 1 | fleurs-ne_np/test/1732:2663805969381139719#429 |
| अघि | गर्नुअघि | 1 | fleurs-ne_np/test/1716:6158771091387079253#573 |
| को | एकको | 1 | fleurs-ne_np/test/1906:5186486781943826051#523 |
| देखि | एकदेखि | 1 | fleurs-ne_np/test/1977:6581799546560233546#598 |
| राति | मध्यराति | 1 | fleurs-ne_np/test/1706:17323881020074969818#343 |
| स्थापन | प्रतिस्थापन | 1 | fleurs-ne_np/test/1708:5501897119038684097#547 |

Harmful edits, boundary to decoder (normalised, top 10):

| correct_before | after | count | example |
| --- | --- | --- | --- |
| ग्रेट | ग्रेड | 2 | fleurs-ne_np/test/1824:3531970244660944494#471 |
| घाइतेहरूमध्ये | मध्ये | 2 | fleurs-ne_np/test/1860:14911825625717829902#228 |
| चीजहरूमध्ये | मध्ये | 2 | fleurs-ne_np/test/1740:11481996841853236838#67 |
| जल्दोबल्दो | बल्दो | 2 | fleurs-ne_np/test/1725:3122979951050734531#446 |
| निकटपक्ष | पक्ष | 2 | fleurs-ne_np/test/1754:15720930687474290376#264 |
| पहाडहरूमध्ये | मध्ये | 2 | fleurs-ne_np/test/1739:13174863792195961822#142 |
| महिनामा | जल्दो | 2 | fleurs-ne_np/test/1725:3122979951050734531#446 |
| सुन्दरबन | वन | 2 | fleurs-ne_np/test/1918:16023101277120174728#282 |
| 40000भन्दा | भन्दा | 1 | fleurs-ne_np/test/1684:14533881951575277102#211 |
| अन्तरदृष्टि | अन्तर्दृष्टि | 1 | fleurs-ne_np/test/1750:16119720217891793328#287 |

Fixes, boundary to decoder (normalised, top 10):

| before | correct_after | count | example |
| --- | --- | --- | --- |
| (deleted) | यो | 3 | fleurs-ne_np/test/1954:238387214528160962#413 |
| (deleted) | र | 3 | fleurs-ne_np/test/1988:11881678486077572515#85 |
| (deleted) | 20 | 2 | fleurs-ne_np/test/1960:16857094893240928861#326 |
| (deleted) | गोमा | 2 | fleurs-ne_np/test/1713:17102462686039502569#332 |
| (deleted) | जसमा | 2 | fleurs-ne_np/test/1831:1445888113428981790#208 |
| (deleted) | थुप्रै | 2 | fleurs-ne_np/test/1689:2469453809780279457#417 |
| (deleted) | नयाँ | 2 | fleurs-ne_np/test/1879:15087546164672492704#234 |
| (deleted) | पुल | 2 | fleurs-ne_np/test/1883:17784586611753613513#358 |
| (deleted) | प्रमुख | 2 | fleurs-ne_np/test/1872:16806601892867432198#319 |
| (deleted) | लागि | 2 | fleurs-ne_np/test/1675:15738627239545788521#266 |

Harmful edits, decoder to live (normalised, top 10):

| correct_before | after | count | example |
| --- | --- | --- | --- |
| 20 | (deleted) | 1 | fleurs-ne_np/test/1960:16857094893240928861#326 |
| 70 | 77 | 1 | fleurs-ne_np/test/1932:6271924283311561781#579 |
| अवरोध | अपरोध | 1 | fleurs-ne_np/test/1921:16812840213906896264#320 |
| कुसिङले | कोसिङले | 1 | fleurs-ne_np/test/1670:99847298022105938#725 |
| खोजकर्ताहरूले | कोजकर्ताहरूले | 1 | fleurs-ne_np/test/1842:11594380346109942844#74 |
| गरिने | गरिनेछ | 1 | fleurs-ne_np/test/1961:9198019626694648811#701 |
| घोच्छ | घोज्छ | 1 | fleurs-ne_np/test/1932:6271924283311561781#579 |
| चुम्बकीय | चुम्बक्य | 1 | fleurs-ne_np/test/1744:6300873469428125483#581 |
| ठूलो | ठुलो | 1 | fleurs-ne_np/test/1932:6271924283311561781#579 |
| दुःखद | घ | 1 | fleurs-ne_np/test/1960:16857094893240928861#326 |

Fixes, decoder to live (normalised, top 10):

| before | correct_after | count | example |
| --- | --- | --- | --- |
| (deleted) | जुन | 1 | fleurs-ne_np/test/1660:13328006990214789340#150 |
| (deleted) | भर्चुअल | 1 | fleurs-ne_np/test/1995:17364614877066511553#344 |
| (deleted) | यो | 1 | fleurs-ne_np/test/1734:2181746933668336342#403 |
| 2 | दुई | 1 | fleurs-ne_np/test/1923:16596935433560151980#308 |
| 5 | पाँच | 1 | fleurs-ne_np/test/1978:10387789025012893515#20 |
| 800ति | जति | 1 | fleurs-ne_np/test/1975:14909418889537523962#227 |
| cए | सिए | 1 | fleurs-ne_np/test/1675:15738627239545788521#266 |
| m6ल | राइफल | 1 | fleurs-ne_np/test/1736:11503322039603215048#68 |
| अनुकूलत्त | अनुकूलित | 1 | fleurs-ne_np/test/1743:12038125644477167527#98 |
| अन्त | अन्त्य | 1 | fleurs-ne_np/test/1978:10387789025012893515#20 |

Harmful edits, live to grammar (normalised, top 10):

| correct_before | after | count | example |
| --- | --- | --- | --- |
| अत्याधिक | अत्यधिक | 2 | fleurs-ne_np/test/1971:16805827337674173331#318 |
| कुटनीतिक | कूटनीतिक | 2 | fleurs-ne_np/test/1733:10975269926242908290#41 |
| क्याल्सियम | क्याल्सीयम | 2 | fleurs-ne_np/test/2006:4475788697190652268#501 |
| छैन | गरिनेछैन | 2 | fleurs-ne_np/test/1835:10882194938963835424#38 |
| जाँदैछ | छ | 2 | fleurs-ne_np/test/1952:12073970508303164085#99 |
| कस्ता | (deleted) | 1 | fleurs-ne_np/test/1768:729006505725219655#623 |
| कानूनमा | कानुनमा | 1 | fleurs-ne_np/test/1810:17712614642778559502#356 |
| क्रिश्चियन | क्रिस्चियन | 1 | fleurs-ne_np/test/1922:2511836424558076629#419 |
| गरिने | (deleted) | 1 | fleurs-ne_np/test/1835:13092295651200621887#139 |
| गरिने | जारी | 1 | fleurs-ne_np/test/1835:10882194938963835424#38 |

Fixes, live to grammar (normalised, top 10):

| before | correct_after | count | example |
| --- | --- | --- | --- |
| अत्याधिक | अत्यधिक | 4 | fleurs-ne_np/test/1759:11338834638564111220#55 |
| उत्पन | उत्पन्न | 3 | fleurs-ne_np/test/1717:12396292474668520304#111 |
| नेसनल | नेशनल | 3 | fleurs-ne_np/test/1849:11108266527395016027#48 |
| बाहक | वाहक | 3 | fleurs-ne_np/test/1762:12652278804527179580#124 |
| मजबूत | मजबुत | 2 | fleurs-ne_np/test/1901:10173058289132403552#8 |
| मस्तिक | मस्तिष्क | 2 | fleurs-ne_np/test/1821:18293343005749470197#386 |
| महान | महान् | 2 | fleurs-ne_np/test/1948:2049353967168217836#401 |
| विलासीताको | विलासिताको | 2 | fleurs-ne_np/test/1724:17147342117769072828#333 |
| सुन्दैछ | छ | 2 | fleurs-ne_np/test/1898:11926905123980441894#87 |
| हराउनु | हराउनुपर्ने | 2 | fleurs-ne_np/test/1954:17539304732982104215#348 |

Harmful edits, upstream to punct (normalised, top 10):

| correct_before | after | count | example |
| --- | --- | --- | --- |
| ग्रेट | ग्रेड | 3 | fleurs-ne_np/test/1838:1862148771221589632#393 |
| 40000भन्दा | भन्दा | 2 | fleurs-ne_np/test/1684:14533881951575277102#211 |
| अत्याधिक | अत्यधिक | 2 | fleurs-ne_np/test/1971:16805827337674173331#318 |
| कुटनीतिक | कूटनीतिक | 2 | fleurs-ne_np/test/1733:10975269926242908290#41 |
| क्याल्सियम | क्याल्सीयम | 2 | fleurs-ne_np/test/2006:4475788697190652268#501 |
| घाइतेहरूमध्ये | मध्ये | 2 | fleurs-ne_np/test/1860:14911825625717829902#228 |
| छैन | गरिनेछैन | 2 | fleurs-ne_np/test/1835:10882194938963835424#38 |
| जाँदैछ | छ | 2 | fleurs-ne_np/test/1952:12073970508303164085#99 |
| निकटपक्ष | पक्ष | 2 | fleurs-ne_np/test/1754:15720930687474290376#264 |
| पहाडहरूमध्ये | मध्ये | 2 | fleurs-ne_np/test/1739:13174863792195961822#142 |

Fixes, upstream to punct (normalised, top 10):

| before | correct_after | count | example |
| --- | --- | --- | --- |
| अत्याधिक | अत्यधिक | 4 | fleurs-ne_np/test/1759:11338834638564111220#55 |
| (deleted) | यो | 3 | fleurs-ne_np/test/1734:2181746933668336342#403 |
| (deleted) | र | 3 | fleurs-ne_np/test/1988:11881678486077572515#85 |
| (deleted) | लागि | 3 | fleurs-ne_np/test/1675:15738627239545788521#266 |
| उत्पन | उत्पन्न | 3 | fleurs-ne_np/test/1717:12396292474668520304#111 |
| नेसनल | नेशनल | 3 | fleurs-ne_np/test/1849:11108266527395016027#48 |
| बाहक | वाहक | 3 | fleurs-ne_np/test/1762:12652278804527179580#124 |
| (deleted) | गोमा | 2 | fleurs-ne_np/test/1713:17102462686039502569#332 |
| (deleted) | जसमा | 2 | fleurs-ne_np/test/1831:1445888113428981790#208 |
| (deleted) | जीन | 2 | fleurs-ne_np/test/1782:15293855819387260915#243 |

## Breakdowns (normalised WER)

Category: NOT_MEASURED

Speaker: NOT_MEASURED

| Utterance length | n | upstream | raw | boundary | decoder | live | grammar | punct |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 06-10 words | 72 | 38.57% | 38.41% | 38.41% | 39.52% | 38.89% | 39.05% | 39.05% |
| 11-20 words | 419 | 33.35% | 33.58% | 33.24% | 31.33% | 31.33% | 31.00% | 31.00% |
| 21+ words | 235 | 33.50% | 33.34% | 33.40% | 31.34% | 31.49% | 31.25% | 31.25% |

| Dataset | n | upstream | raw | boundary | decoder | live | grammar | punct |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| fleurs-ne_np | 726 | 33.67% | 33.70% | 33.56% | 31.73% | 31.76% | 31.49% | 31.49% |

| Split | n | upstream | raw | boundary | decoder | live | grammar | punct |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| test | 726 | 33.67% | 33.70% | 33.56% | 31.73% | 31.76% | 31.49% | 31.49% |

## Timing and resources

| Measure | Value |
| --- | --- |
| offline_compute_ms | p50 432.9, p95 915.0 (n=726) |
| offline_real_time_factor | 0.042703 |
| live_total_compute_ms | p50 424.0, p95 916.8 (n=726) |
| live_real_time_factor | 0.041489 |
| cold_load_ms | 1053.58073 |
| peak_rss_mb | 387.195312 |
| cpu_seconds | 1567.38 |
| cpu_percent | NOT_MEASURED |
| mic_startup_ms | NOT_MEASURED |
| real_time_factor_reported | 0.042406 |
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
