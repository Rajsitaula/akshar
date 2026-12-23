# Voice typing benchmark report

Scorer 1.3.0, normalisation 1.0.0 (fingerprint `d9cc8b224e3b`), bootstrap seed 20261223, 2000 resamples.

| Input file | Utterances | SHA-256 |
| --- | --- | --- |
| fixtures.hyp.jsonl | 28 | `2b1a9d2b7eaf` |

## What was scored

| Item | Value |
| --- | --- |
| Utterances scored | 28 |
| Distinct prompts | 28 |
| Excluded | 0 (none) |
| Reference words (strict / normalised) | 106 / 106 |
| Speakers | 3 |
| Audio seconds | 56.0 |
| Datasets and splits | smoke-fixture/dev |
| References containing digits | 2 |
| Reference set SHA-256 | `24e74b254e94` |

Known limitation: digits and number words are not equated. A correct spoken number written the other way counts as an error. See the view without number-bearing references below.

## Headline: all views side by side

Headline view for this set: `normalized`. Strict is always shown.

| Stage | n | Missing | WER strict | WER norm. | WER norm.+variants | WER norm.+spoken | WER norm.+variants+spoken | WER norm. 95% CI | CER strict | CER norm. | CER norm. 95% CI | Exact sentence norm. |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| upstream | 28 | 0 | 59.43% | 35.85% | n/a | n/a | n/a | 24.53% to 47.75% | 19.48% | 13.40% | 7.42% to 21.10% | 32.14% |
| raw | 28 | 0 | 59.43% | 35.85% | n/a | n/a | n/a | 24.53% to 47.75% | 19.48% | 13.40% | 7.42% to 21.10% | 32.14% |
| boundary | 28 | 0 | 52.83% | 29.25% | n/a | n/a | n/a | 19.05% to 40.00% | 19.48% | 13.40% | 7.42% to 21.10% | 35.71% |
| live | 28 | 0 | 24.53% | 19.81% | n/a | n/a | n/a | 12.39% to 28.04% | 12.52% | 11.28% | 5.49% to 19.36% | 42.86% |
| grammar | 28 | 0 | 46.23% | 19.81% | n/a | n/a | n/a | 12.39% to 28.04% | 17.30% | 11.28% | 5.49% to 19.36% | 42.86% |
| punct | 28 | 0 | 24.53% | 19.81% | n/a | n/a | n/a | 12.39% to 28.04% | 12.52% | 11.28% | 5.49% to 19.36% | 42.86% |

CER is computed with all spaces removed.

## Error counts

| Stage | Profile | Word S | Word I | Word D | Words | Mean per-utterance WER | Char S | Char I | Char D | Chars |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| upstream | strict | 52 | 7 | 4 | 106 | 64.79% | 33 | 12 | 53 | 503 |
| upstream | normalized | 27 | 7 | 4 | 106 | 37.14% | 27 | 14 | 22 | 470 |
| raw | strict | 52 | 7 | 4 | 106 | 64.79% | 33 | 12 | 53 | 503 |
| raw | normalized | 27 | 7 | 4 | 106 | 37.14% | 27 | 14 | 22 | 470 |
| boundary | strict | 50 | 2 | 4 | 106 | 60.92% | 33 | 12 | 53 | 503 |
| boundary | normalized | 25 | 2 | 4 | 106 | 33.27% | 27 | 14 | 22 | 470 |
| live | strict | 20 | 2 | 4 | 106 | 30.30% | 27 | 15 | 21 | 503 |
| live | normalized | 15 | 2 | 4 | 106 | 24.64% | 22 | 14 | 17 | 470 |
| grammar | strict | 43 | 2 | 4 | 106 | 55.27% | 28 | 12 | 47 | 503 |
| grammar | normalized | 15 | 2 | 4 | 106 | 24.64% | 22 | 14 | 17 | 470 |
| punct | strict | 20 | 2 | 4 | 106 | 30.30% | 27 | 15 | 21 | 503 |
| punct | normalized | 15 | 2 | 4 | 106 | 24.64% | 22 | 14 | 17 | 470 |

## Other views (none of these is the headline)

| Stage | Lenient orthography WER (diagnosis only) | Strict WER against the dataset's normalised reference | Norm. WER without number references | Number references left out | Empty hypotheses |
| --- | --- | --- | --- | --- | --- |
| upstream | 28.30% | NOT_MEASURED | 37.76% | 2 | 1 |
| raw | 28.30% | NOT_MEASURED | 37.76% | 2 | 1 |
| boundary | 20.75% | NOT_MEASURED | 30.61% | 2 | 1 |
| live | 16.98% | NOT_MEASURED | 20.41% | 2 | 1 |
| grammar | 16.98% | NOT_MEASURED | 20.41% | 2 | 1 |
| punct | 16.98% | NOT_MEASURED | 20.41% | 2 | 1 |

## Word boundaries

| Stage | Boundary accuracy | Joins | Splits | Only spaces differ | WER norm. | WER if boundaries free | Points due to boundaries |
| --- | --- | --- | --- | --- | --- | --- | --- |
| upstream | 93.18% | 1 | 2 | 2 | 35.85% | 30.19% | +5.66 |
| raw | 93.18% | 1 | 2 | 2 | 35.85% | 30.19% | +5.66 |
| boundary | 97.62% | 1 | 0 | 1 | 29.25% | 27.36% | +1.89 |
| live | 98.04% | 1 | 0 | 1 | 19.81% | 17.92% | +1.89 |
| grammar | 98.04% | 1 | 0 | 1 | 19.81% | 17.92% | +1.89 |
| punct | 98.04% | 1 | 0 | 1 | 19.81% | 17.92% | +1.89 |

## Spelling proxies

These are proxies. Grammatical correctness is NOT_MEASURED (needs human rating).

| Stage | Non-word rate | Reference words in list | Substitutions that are non-words | Substitutions that are real words |
| --- | --- | --- | --- | --- |
| upstream | 23.36% | 100.00% | 70.37% | 14.81% |
| raw | 23.36% | 100.00% | 70.37% | 14.81% |
| boundary | 18.63% | 100.00% | 72.00% | 12.00% |
| live | 10.78% | 100.00% | 66.67% | 6.67% |
| grammar | 10.78% | 100.00% | 66.67% | 6.67% |
| punct | 10.78% | 100.00% | 66.67% | 6.67% |

| Near-miss category (share of substitutions) | upstream | raw | boundary | live | grammar | punct |
| --- | --- | --- | --- | --- | --- | --- |
| halant_conjunct_only | 2 (7.41%) | 2 (7.41%) | 2 (8.00%) | 2 (13.33%) | 2 (13.33%) | 2 (13.33%) |
| hrasva_dirgha_only | 5 (18.52%) | 5 (18.52%) | 5 (20.00%) | 3 (20.00%) | 3 (20.00%) | 3 (20.00%) |
| matra_only | 1 (3.70%) | 1 (3.70%) | 1 (4.00%) | 1 (6.67%) | 1 (6.67%) | 1 (6.67%) |
| nasal_sign_only | 4 (14.81%) | 4 (14.81%) | 5 (20.00%) | 0 (0.00%) | 0 (0.00%) | 0 (0.00%) |
| other | 15 (55.56%) | 15 (55.56%) | 12 (48.00%) | 9 (60.00%) | 9 (60.00%) | 9 (60.00%) |

## Unicode

| Stage | Unicode accuracy | NFC only | Zero width only | Mark order | Hypothesis words not NFC |
| --- | --- | --- | --- | --- | --- |
| upstream | 97.30% | 0 | 2 | 0 | 0 |
| raw | 97.30% | 0 | 2 | 0 | 0 |
| boundary | 97.37% | 0 | 2 | 0 | 0 |
| live | 98.84% | 0 | 1 | 0 | 0 |
| grammar | 98.84% | 0 | 1 | 0 | 0 |
| punct | 98.84% | 0 | 1 | 0 | 0 |

## Punctuation (scored apart from words)

Stage `live`: 28 utterances with punctuated references, 0 without (0 marks added to those), 1 doubled-punctuation runs.

Stage `punct`: 28 utterances with punctuated references, 0 without (0 marks added to those), 1 doubled-punctuation runs.

| Stage | Mark | In reference | Precision | Recall | F1 |
| --- | --- | --- | --- | --- | --- |
| live | । | 22 | 91.30% | 95.45% | 93.33% |
| live | , | 1 | 100.00% | 100.00% | 100.00% |
| live | ? | 4 | 100.00% | 100.00% | 100.00% |
| live | ! | 2 | 100.00% | 50.00% | 66.67% |
| live | all | 29 | 93.10% | 93.10% | 93.10% |
| punct | । | 22 | 91.30% | 95.45% | 93.33% |
| punct | , | 1 | 100.00% | 100.00% | 100.00% |
| punct | ? | 4 | 100.00% | 100.00% | 100.00% |
| punct | ! | 2 | 100.00% | 50.00% | 66.67% |
| punct | all | 29 | 93.10% | 93.10% | 93.10% |

## Capture, repetition, names and code switching

| Stage | First word | First deleted | Last word | Last deleted | Repeats per 100 utt / 1000 words | Proper nouns | Latin tokens |
| --- | --- | --- | --- | --- | --- | --- | --- |
| upstream | 78.57% | 2 | 78.57% | 1 | 7.14 / 18.35 | 40.00% of 5 | 25.00% of 4 (Devanagari instead: 3) |
| raw | 78.57% | 2 | 78.57% | 1 | 7.14 / 18.35 | 40.00% of 5 | 25.00% of 4 (Devanagari instead: 3) |
| boundary | 78.57% | 2 | 78.57% | 1 | 7.14 / 19.23 | 40.00% of 5 | 25.00% of 4 (Devanagari instead: 3) |
| live | 85.71% | 2 | 89.29% | 1 | 7.14 / 19.23 | 60.00% of 5 | 25.00% of 4 (Devanagari instead: 3) |
| grammar | 85.71% | 2 | 89.29% | 1 | 7.14 / 19.23 | 60.00% of 5 | 25.00% of 4 (Devanagari instead: 3) |
| punct | 85.71% | 2 | 89.29% | 1 | 7.14 / 19.23 | 60.00% of 5 | 25.00% of 4 (Devanagari instead: 3) |

Capture failures in stage `punct` (first 10 of each):

| Position | Utterance | Expected | Got | Outcome |
| --- | --- | --- | --- | --- |
| first word | smoke-fixture/dev/fx-012#12 | अब |  | deleted |
| first word | smoke-fixture/dev/fx-017#17 | सीता | सिता | substituted |
| first word | smoke-fixture/dev/fx-026#26 | उसको | उसका | substituted |
| first word | smoke-fixture/dev/fx-027#27 | खाना |  | deleted |
| last word | smoke-fixture/dev/fx-003#3 | देऊ | देउ | substituted |
| last word | smoke-fixture/dev/fx-017#17 | गइन् | गइन | substituted |
| last word | smoke-fixture/dev/fx-027#27 | पाक्यो |  | deleted |

## What each stage contributes

Change in WER is in percentage points; negative is better.

| Step | Profile | n | Improved | Worsened | Unchanged | Words fixed | Words broken | WER change | 95% CI |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| upstream to raw | strict | 28 | 0 | 0 | 28 | 0 | 0 | +0.00 | +0.00 to +0.00 |
| upstream to raw | normalized | 28 | 0 | 0 | 28 | 0 | 0 | +0.00 | +0.00 to +0.00 |
| raw to boundary | strict | 28 | 4 | 0 | 24 | 2 | 0 | -6.60 | -11.97 to -1.05 |
| raw to boundary | normalized | 28 | 4 | 0 | 24 | 2 | 0 | -6.60 | -11.97 to -1.05 |
| boundary to live | strict | 28 | 23 | 0 | 5 | 31 | 1 | -28.30 | -36.19 to -21.24 |
| boundary to live | normalized | 28 | 5 | 1 | 22 | 11 | 1 | -9.43 | -18.85 to -0.93 |
| live to grammar | strict | 28 | 0 | 22 | 6 | 0 | 23 | +21.70 | +16.96 to +27.17 |
| live to grammar | normalized | 28 | 0 | 0 | 28 | 0 | 0 | +0.00 | +0.00 to +0.00 |
| grammar to punct | strict | 28 | 22 | 0 | 6 | 23 | 0 | -21.70 | -27.17 to -16.96 |
| grammar to punct | normalized | 28 | 0 | 0 | 28 | 0 | 0 | +0.00 | +0.00 to +0.00 |
| upstream to punct | strict | 28 | 23 | 0 | 5 | 33 | 1 | -34.91 | -43.55 to -26.09 |
| upstream to punct | normalized | 28 | 7 | 1 | 20 | 13 | 1 | -16.04 | -27.19 to -5.21 |

Fixes, raw to boundary (normalised, top 10):

| before | correct_after | count | example |
| --- | --- | --- | --- |
| आमाको | हजुरआमाको | 1 | smoke-fixture/dev/fx-013#13 |
| भाषाको | मातृभाषाको | 1 | smoke-fixture/dev/fx-009#9 |

Harmful edits, boundary to live (normalised, top 10):

| correct_before | after | count | example |
| --- | --- | --- | --- |
| थिएँ | थियो | 1 | smoke-fixture/dev/fx-025#25 |

Fixes, boundary to live (normalised, top 10):

| before | correct_after | count | example |
| --- | --- | --- | --- |
| अनुकुल | अनुकूल | 1 | smoke-fixture/dev/fx-022#22 |
| आवस्यक | आवश्यक | 1 | smoke-fixture/dev/fx-007#7 |
| कहा | कहाँ | 1 | smoke-fixture/dev/fx-014#14 |
| जान्छौ | जान्छौँ | 1 | smoke-fixture/dev/fx-016#16 |
| बिकास | विकास | 1 | smoke-fixture/dev/fx-007#7 |
| भेटौला | भेटौँला | 1 | smoke-fixture/dev/fx-005#5 |
| भोली | भोलि | 1 | smoke-fixture/dev/fx-005#5 |
| सिक्षा | शिक्षा | 1 | smoke-fixture/dev/fx-007#7 |
| सुर्यबिनायक | सूर्यविनायक | 1 | smoke-fixture/dev/fx-016#16 |
| हुदै | हुँदै | 1 | smoke-fixture/dev/fx-016#16 |

Harmful edits, upstream to punct (normalised, top 10):

| correct_before | after | count | example |
| --- | --- | --- | --- |
| थिएँ | थियो | 1 | smoke-fixture/dev/fx-025#25 |

Fixes, upstream to punct (normalised, top 10):

| before | correct_after | count | example |
| --- | --- | --- | --- |
| अनुकुल | अनुकूल | 1 | smoke-fixture/dev/fx-022#22 |
| आमाको | हजुरआमाको | 1 | smoke-fixture/dev/fx-013#13 |
| आवस्यक | आवश्यक | 1 | smoke-fixture/dev/fx-007#7 |
| कहा | कहाँ | 1 | smoke-fixture/dev/fx-014#14 |
| छौ | हेर्नेछौँ | 1 | smoke-fixture/dev/fx-022#22 |
| जान्छौ | जान्छौँ | 1 | smoke-fixture/dev/fx-016#16 |
| बिकास | विकास | 1 | smoke-fixture/dev/fx-007#7 |
| बिनायक | सूर्यविनायक | 1 | smoke-fixture/dev/fx-016#16 |
| भाषाको | मातृभाषाको | 1 | smoke-fixture/dev/fx-009#9 |
| भेटौला | भेटौँला | 1 | smoke-fixture/dev/fx-005#5 |

## Breakdowns (normalised WER)

| Category | n | upstream | raw | boundary | live | grammar | punct |
| --- | --- | --- | --- | --- | --- | --- | --- |
| code_switch | 2 | 33.33% | 33.33% | 33.33% | 33.33% | 33.33% | 33.33% |
| command | 3 | 28.57% | 28.57% | 28.57% | 28.57% | 28.57% | 28.57% |
| exclamation | 1 | 0.00% | 0.00% | 0.00% | 0.00% | 0.00% | 0.00% |
| formal | 3 | 40.00% | 40.00% | 26.67% | 6.67% | 6.67% | 6.67% |
| household | 4 | 38.46% | 38.46% | 38.46% | 38.46% | 38.46% | 38.46% |
| informal | 3 | 25.00% | 25.00% | 25.00% | 33.33% | 33.33% | 33.33% |
| literature | 1 | 0.00% | 0.00% | 0.00% | 0.00% | 0.00% | 0.00% |
| messaging | 4 | 33.33% | 33.33% | 33.33% | 11.11% | 11.11% | 11.11% |
| names_places | 2 | 77.78% | 77.78% | 66.67% | 33.33% | 33.33% | 33.33% |
| numbers_dates_money | 2 | 12.50% | 12.50% | 12.50% | 12.50% | 12.50% | 12.50% |
| paragraph | 1 | 83.33% | 83.33% | 50.00% | 16.67% | 16.67% | 16.67% |
| question | 2 | 27.27% | 27.27% | 9.09% | 0.00% | 0.00% | 0.00% |

| Speaker | n | upstream | raw | boundary | live | grammar | punct |
| --- | --- | --- | --- | --- | --- | --- | --- |
| spk-a | 10 | 33.33% | 33.33% | 30.56% | 25.00% | 25.00% | 25.00% |
| spk-b | 9 | 29.63% | 29.63% | 29.63% | 22.22% | 22.22% | 22.22% |
| spk-c | 9 | 41.86% | 41.86% | 27.91% | 13.95% | 13.95% | 13.95% |

| Utterance length | n | upstream | raw | boundary | live | grammar | punct |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 01-05 words | 23 | 27.03% | 27.03% | 27.03% | 24.32% | 24.32% | 24.32% |
| 06-10 words | 5 | 56.25% | 56.25% | 34.38% | 9.38% | 9.38% | 9.38% |

| Dataset | n | upstream | raw | boundary | live | grammar | punct |
| --- | --- | --- | --- | --- | --- | --- | --- |
| smoke-fixture | 28 | 35.85% | 35.85% | 29.25% | 19.81% | 19.81% | 19.81% |

| Split | n | upstream | raw | boundary | live | grammar | punct |
| --- | --- | --- | --- | --- | --- | --- | --- |
| dev | 28 | 35.85% | 35.85% | 29.25% | 19.81% | 19.81% | 19.81% |

## Timing and resources

| Measure | Value |
| --- | --- |
| offline_compute_ms | p50 135.5, p95 147.7 (n=28) |
| offline_real_time_factor | 0.06775 |
| live_total_compute_ms | p50 164.5, p95 176.7 (n=28) |
| live_real_time_factor | 0.08225 |
| cold_load_ms | 1000 |
| peak_rss_mb | 100 |
| cpu_seconds | NOT_MEASURED |
| cpu_percent | NOT_MEASURED |
| mic_startup_ms | NOT_MEASURED |
| real_time_factor_reported | NOT_MEASURED |
| machine | fixture (no machine) |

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
