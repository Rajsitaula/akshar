# Voice typing benchmark report

Scorer 1.3.1, normalisation 1.0.0 (fingerprint `d9cc8b224e3b`), bootstrap seed 20261223, 2000 resamples.

| Input file | Utterances | SHA-256 |
| --- | --- | --- |
| samples.jsonl | 9 | `bb3409bcb60b` |

## What was scored

| Item | Value |
| --- | --- |
| Utterances scored | 9 |
| Distinct prompts | 9 |
| Excluded | 0 (none) |
| Reference words (strict / normalised) | 66 / 66 |
| Speakers | NOT_MEASURED |
| Audio seconds | 46.959 |
| Datasets and splits | shrota-upstream-samples/samples |
| References containing digits | 0 |
| Reference set SHA-256 | `4b94c3cab47b` |

## Headline: all views side by side

Headline view for this set: `normalized`. Strict is always shown.

| Stage | n | Missing | WER strict | WER norm. | WER norm.+variants | WER norm.+spoken | WER norm.+variants+spoken | WER norm. 95% CI | CER strict | CER norm. | CER norm. 95% CI | Exact sentence norm. |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| upstream | 9 | 0 | 25.76% | 25.76% | n/a | n/a | n/a | 11.90% to 37.97% | 10.82% | 10.82% | 3.24% to 14.88% | 44.44% |
| raw | 9 | 0 | 28.79% | 28.79% | n/a | n/a | n/a | 17.24% to 39.66% | 10.82% | 10.82% | 3.24% to 14.88% | 33.33% |
| boundary | 9 | 0 | 24.24% | 24.24% | n/a | n/a | n/a | 10.26% to 35.90% | 10.82% | 10.82% | 3.24% to 14.88% | 44.44% |
| decoder | 9 | 0 | 22.73% | 22.73% | n/a | n/a | n/a | 9.23% to 33.33% | 9.76% | 9.76% | 1.90% to 14.58% | 44.44% |
| live | 9 | 0 | 22.73% | 22.73% | n/a | n/a | n/a | 9.23% to 33.33% | 9.76% | 9.76% | 1.90% to 14.58% | 44.44% |
| grammar | 9 | 0 | 27.27% | 27.27% | n/a | n/a | n/a | 15.71% to 37.04% | 9.76% | 9.76% | 1.90% to 14.58% | 33.33% |
| punct | 9 | 0 | 34.85% | 27.27% | n/a | n/a | n/a | 15.71% to 37.04% | 11.35% | 9.76% | 1.90% to 14.58% | 33.33% |

CER is computed with all spaces removed.

## Error counts

| Stage | Profile | Word S | Word I | Word D | Words | Mean per-utterance WER | Char S | Char I | Char D | Chars |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| upstream | strict | 14 | 2 | 1 | 66 | 22.52% | 14 | 10 | 17 | 379 |
| upstream | normalized | 14 | 2 | 1 | 66 | 22.52% | 14 | 10 | 17 | 379 |
| raw | strict | 14 | 2 | 3 | 66 | 23.57% | 14 | 10 | 17 | 379 |
| raw | normalized | 14 | 2 | 3 | 66 | 23.57% | 14 | 10 | 17 | 379 |
| boundary | strict | 13 | 2 | 1 | 66 | 18.81% | 14 | 10 | 17 | 379 |
| boundary | normalized | 13 | 2 | 1 | 66 | 18.81% | 14 | 10 | 17 | 379 |
| decoder | strict | 12 | 3 | 0 | 66 | 17.75% | 18 | 10 | 9 | 379 |
| decoder | normalized | 12 | 3 | 0 | 66 | 17.75% | 18 | 10 | 9 | 379 |
| live | strict | 12 | 3 | 0 | 66 | 17.75% | 18 | 10 | 9 | 379 |
| live | normalized | 12 | 3 | 0 | 66 | 17.75% | 18 | 10 | 9 | 379 |
| grammar | strict | 13 | 3 | 2 | 66 | 22.51% | 18 | 10 | 9 | 379 |
| grammar | normalized | 13 | 3 | 2 | 66 | 22.51% | 18 | 10 | 9 | 379 |
| punct | strict | 18 | 3 | 2 | 66 | 29.68% | 18 | 16 | 9 | 379 |
| punct | normalized | 13 | 3 | 2 | 66 | 22.51% | 18 | 10 | 9 | 379 |

## Other views (none of these is the headline)

| Stage | Lenient orthography WER (diagnosis only) | Strict WER against the dataset's normalised reference | Norm. WER without number references | Number references left out | Empty hypotheses |
| --- | --- | --- | --- | --- | --- |
| upstream | 22.73% | 25.76% | 25.76% | 0 | 0 |
| raw | 25.76% | 28.79% | 28.79% | 0 | 0 |
| boundary | 21.21% | 24.24% | 24.24% | 0 | 0 |
| decoder | 19.70% | 22.73% | 22.73% | 0 | 0 |
| live | 19.70% | 22.73% | 22.73% | 0 | 0 |
| grammar | 24.24% | 27.27% | 27.27% | 0 | 0 |
| punct | 24.24% | 34.85% | 27.27% | 0 | 0 |

Reference audit: our normalisation of the raw reference differs from our normalisation of the dataset's normalised reference in 0 of 9 utterances.

## Word boundaries

| Stage | Boundary accuracy | Joins | Splits | Only spaces differ | WER norm. | WER if boundaries free | Points due to boundaries |
| --- | --- | --- | --- | --- | --- | --- | --- |
| upstream | 97.44% | 1 | 0 | 1 | 25.76% | 22.73% | +3.03 |
| raw | 92.50% | 2 | 0 | 2 | 28.79% | 21.21% | +7.58 |
| boundary | 97.50% | 1 | 0 | 1 | 24.24% | 21.21% | +3.03 |
| decoder | 100.00% | 0 | 0 | 1 | 22.73% | 22.73% | +0.00 |
| live | 100.00% | 0 | 0 | 1 | 22.73% | 22.73% | +0.00 |
| grammar | 94.87% | 1 | 0 | 2 | 27.27% | 22.73% | +4.55 |
| punct | 94.87% | 1 | 0 | 2 | 27.27% | 22.73% | +4.55 |

## Spelling proxies

These are proxies. Grammatical correctness is NOT_MEASURED (needs human rating).

| Stage | Non-word rate | Reference words in list | Substitutions that are non-words | Substitutions that are real words |
| --- | --- | --- | --- | --- |
| upstream | 17.91% | 87.88% | 28.57% | 35.71% |
| raw | 18.46% | 87.88% | 28.57% | 35.71% |
| boundary | 16.42% | 87.88% | 23.08% | 38.46% |
| decoder | 13.04% | 87.88% | 16.67% | 41.67% |
| live | 13.04% | 87.88% | 16.67% | 41.67% |
| grammar | 14.93% | 87.88% | 23.08% | 38.46% |
| punct | 14.93% | 87.88% | 23.08% | 38.46% |

| Near-miss category (share of substitutions) | upstream | raw | boundary | decoder | live | grammar | punct |
| --- | --- | --- | --- | --- | --- | --- | --- |
| hrasva_dirgha_only | 1 (7.14%) | 1 (7.14%) | 1 (7.69%) | 1 (8.33%) | 1 (8.33%) | 1 (7.69%) | 1 (7.69%) |
| matra_only | 1 (7.14%) | 0 (0.00%) | 0 (0.00%) | 0 (0.00%) | 0 (0.00%) | 0 (0.00%) | 0 (0.00%) |
| other | 12 (85.71%) | 13 (92.86%) | 12 (92.31%) | 11 (91.67%) | 11 (91.67%) | 12 (92.31%) | 12 (92.31%) |

## Unicode

| Stage | Unicode accuracy | NFC only | Zero width only | Mark order | Hypothesis words not NFC |
| --- | --- | --- | --- | --- | --- |
| upstream | 100.00% | 0 | 0 | 0 | 0 |
| raw | 100.00% | 0 | 0 | 0 | 0 |
| boundary | 100.00% | 0 | 0 | 0 | 0 |
| decoder | 100.00% | 0 | 0 | 0 | 0 |
| live | 100.00% | 0 | 0 | 0 | 0 |
| grammar | 100.00% | 0 | 0 | 0 | 0 |
| punct | 100.00% | 0 | 0 | 0 | 0 |

## Punctuation (scored apart from words)

Stage `live`: 0 utterances with punctuated references, 9 without (0 marks added to those), 0 doubled-punctuation runs.

Stage `punct`: 0 utterances with punctuated references, 9 without (6 marks added to those), 0 doubled-punctuation runs.

NOT_MEASURED

## Capture, repetition, names and code switching

| Stage | First word | First deleted | Last word | Last deleted | Repeats per 100 utt / 1000 words | Proper nouns | Latin tokens |
| --- | --- | --- | --- | --- | --- | --- | --- |
| upstream | 55.56% | 0 | 88.89% | 0 | 0.00 / 0.00 | NOT_MEASURED | NOT_MEASURED |
| raw | 66.67% | 0 | 88.89% | 0 | 0.00 / 0.00 | NOT_MEASURED | NOT_MEASURED |
| boundary | 66.67% | 0 | 88.89% | 0 | 0.00 / 0.00 | NOT_MEASURED | NOT_MEASURED |
| decoder | 77.78% | 0 | 88.89% | 0 | 0.00 / 0.00 | NOT_MEASURED | NOT_MEASURED |
| live | 77.78% | 0 | 88.89% | 0 | 0.00 / 0.00 | NOT_MEASURED | NOT_MEASURED |
| grammar | 77.78% | 0 | 88.89% | 0 | 0.00 / 0.00 | NOT_MEASURED | NOT_MEASURED |
| punct | 77.78% | 0 | 88.89% | 0 | 0.00 / 0.00 | NOT_MEASURED | NOT_MEASURED |

Capture failures in stage `punct` (first 10 of each):

| Position | Utterance | Expected | Got | Outcome |
| --- | --- | --- | --- | --- |
| first word | shrota-upstream-samples/samples/test_fleurs_01#2 | क्रान्तिकारी | कान्तिका | substituted |
| first word | shrota-upstream-samples/samples/test_cv17_07#8 | मामाघर | मामा | substituted |
| last word | shrota-upstream-samples/samples/test_cv17_06#7 | सरर | सरहको | substituted |

## What each stage contributes

Change in WER is in percentage points; negative is better.

| Step | Profile | n | Improved | Worsened | Unchanged | Words fixed | Words broken | WER change | 95% CI |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| upstream to raw | strict | 9 | 1 | 1 | 7 | 1 | 3 | +3.03 | -4.55 to +15.09 |
| upstream to raw | normalized | 9 | 1 | 1 | 7 | 1 | 3 | +3.03 | -4.55 to +15.09 |
| raw to boundary | strict | 9 | 1 | 0 | 8 | 3 | 0 | -4.55 | -16.67 to +0.00 |
| raw to boundary | normalized | 9 | 1 | 0 | 8 | 3 | 0 | -4.55 | -16.67 to +0.00 |
| boundary to decoder | strict | 9 | 2 | 1 | 6 | 2 | 0 | -1.52 | -5.80 to +3.37 |
| boundary to decoder | normalized | 9 | 2 | 1 | 6 | 2 | 0 | -1.52 | -5.80 to +3.37 |
| decoder to live | strict | 9 | 0 | 0 | 9 | 0 | 0 | +0.00 | +0.00 to +0.00 |
| decoder to live | normalized | 9 | 0 | 0 | 9 | 0 | 0 | +0.00 | +0.00 to +0.00 |
| live to grammar | strict | 9 | 0 | 1 | 8 | 0 | 3 | +4.55 | +0.00 to +16.67 |
| live to grammar | normalized | 9 | 0 | 1 | 8 | 0 | 3 | +4.55 | +0.00 to +16.67 |
| grammar to punct | strict | 9 | 0 | 5 | 4 | 0 | 5 | +7.58 | +3.92 to +11.48 |
| grammar to punct | normalized | 9 | 0 | 0 | 9 | 0 | 0 | +0.00 | +0.00 to +0.00 |
| upstream to punct | strict | 9 | 1 | 4 | 4 | 3 | 8 | +9.09 | +0.00 to +20.75 |
| upstream to punct | normalized | 9 | 3 | 2 | 4 | 3 | 3 | +1.52 | -8.11 to +14.04 |

Harmful edits, upstream to raw (normalised, top 10):

| correct_before | after | count | example |
| --- | --- | --- | --- |
| छ | थाप्नुपर्नेछ | 1 | shrota-upstream-samples/samples/test_cv17_08#9 |
| थाप्नु | (deleted) | 1 | shrota-upstream-samples/samples/test_cv17_08#9 |
| पर्ने | (deleted) | 1 | shrota-upstream-samples/samples/test_cv17_08#9 |

Fixes, upstream to raw (normalised, top 10):

| before | correct_after | count | example |
| --- | --- | --- | --- |
| चलि्यो | चल्यो | 1 | shrota-upstream-samples/samples/test_cv17_06#7 |

Fixes, raw to boundary (normalised, top 10):

| before | correct_after | count | example |
| --- | --- | --- | --- |
| (deleted) | थाप्नु | 1 | shrota-upstream-samples/samples/test_cv17_08#9 |
| (deleted) | पर्ने | 1 | shrota-upstream-samples/samples/test_cv17_08#9 |
| थाप्नुपर्नेछ | छ | 1 | shrota-upstream-samples/samples/test_cv17_08#9 |

Fixes, boundary to decoder (normalised, top 10):

| before | correct_after | count | example |
| --- | --- | --- | --- |
| प्यात | मस्तिष्क | 1 | shrota-upstream-samples/samples/test_fleurs_02#3 |
| प्राय | प्रायः | 1 | shrota-upstream-samples/samples/test_fleurs_00#1 |

Harmful edits, live to grammar (normalised, top 10):

| correct_before | after | count | example |
| --- | --- | --- | --- |
| छ | थाप्नुपर्नेछ | 1 | shrota-upstream-samples/samples/test_cv17_08#9 |
| थाप्नु | (deleted) | 1 | shrota-upstream-samples/samples/test_cv17_08#9 |
| पर्ने | (deleted) | 1 | shrota-upstream-samples/samples/test_cv17_08#9 |

Harmful edits, upstream to punct (normalised, top 10):

| correct_before | after | count | example |
| --- | --- | --- | --- |
| छ | थाप्नुपर्नेछ | 1 | shrota-upstream-samples/samples/test_cv17_08#9 |
| थाप्नु | (deleted) | 1 | shrota-upstream-samples/samples/test_cv17_08#9 |
| पर्ने | (deleted) | 1 | shrota-upstream-samples/samples/test_cv17_08#9 |

Fixes, upstream to punct (normalised, top 10):

| before | correct_after | count | example |
| --- | --- | --- | --- |
| चलि्यो | चल्यो | 1 | shrota-upstream-samples/samples/test_cv17_06#7 |
| प्यात | मस्तिष्क | 1 | shrota-upstream-samples/samples/test_fleurs_02#3 |
| प्राय | प्रायः | 1 | shrota-upstream-samples/samples/test_fleurs_00#1 |

## Breakdowns (normalised WER)

Category: NOT_MEASURED

Speaker: NOT_MEASURED

| Utterance length | n | upstream | raw | boundary | decoder | live | grammar | punct |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 01-05 words | 4 | 15.38% | 7.69% | 7.69% | 7.69% | 7.69% | 7.69% | 7.69% |
| 06-10 words | 2 | 15.38% | 38.46% | 15.38% | 15.38% | 15.38% | 38.46% | 38.46% |
| 11-20 words | 3 | 32.50% | 32.50% | 32.50% | 30.00% | 30.00% | 30.00% | 30.00% |

| Dataset | n | upstream | raw | boundary | decoder | live | grammar | punct |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| shrota-upstream-samples | 9 | 25.76% | 28.79% | 24.24% | 22.73% | 22.73% | 27.27% | 27.27% |

| Split | n | upstream | raw | boundary | decoder | live | grammar | punct |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| samples | 9 | 25.76% | 28.79% | 24.24% | 22.73% | 22.73% | 27.27% | 27.27% |

## Timing and resources

| Measure | Value |
| --- | --- |
| offline_compute_ms | p50 122.7, p95 384.2 (n=9) |
| offline_real_time_factor | 0.038719 |
| live_total_compute_ms | p50 114.4, p95 364.7 (n=9) |
| live_real_time_factor | 0.036042 |
| cold_load_ms | 1034.134614 |
| peak_rss_mb | 261.414062 |
| cpu_seconds | 9.24 |
| cpu_percent | NOT_MEASURED |
| mic_startup_ms | NOT_MEASURED |
| real_time_factor_reported | 0.03753 |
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
