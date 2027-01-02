# Akshar on the Nepalipi benchmark v1.1.0

### Tool and run

- **Tool:** [Akshar (अक्षर)](https://github.com/Rajsitaula/akshar), an open-source, offline Nepali keyboard for Android.
- **Version:** commit [`7bb68b68`](https://github.com/Rajsitaula/akshar/commit/7bb68b68990191ab5f0e37a0506aebce02d0c045). This is a development version, not a tagged release. It replaces our result for `cde1d829`.
- **Benchmark tag:** `v1.1.0`, all 4,092 word inputs and 120 sentences. No failures and no empty responses.
- **Sentence mode:** word composition.
- **Run date:** 2 January 2027.
- **Settings:** two separate rows, because Akshar has two modes. *All Nepali* always puts Nepali first. *Mixed* is the default and keeps words it reads as English in Latin letters. No personal dictionary, no learning, no surrounding words for the word sets.
- **Credit:** the neural model is now TransliterationLM v11 (`standard`) by Nikit Hamal (MIT), unchanged, the same model as in [issue 5 of the benchmark](https://github.com/Nepalipi/transliteration-benchmark/issues/5). Akshar adds its own rules, dictionary and ranking around it.
- **What changed since `cde1d829`:** that model, and for words our dictionary does not list, the ranking now looks at how often our word model has read a spelling in openly licensed Nepali text.

### Results

**All Nepali**

| Test set | First match | Within three | Within five | Character error |
|---|---:|---:|---:|---:|
| `balanced-2000` | 71.85% (1,437) | 87.30% (1,746) | 89.15% (1,783) | 6.39% |
| `public-full` | 71.36% (2,920) | 86.29% (3,531) | 88.32% (3,614) | 6.63% |
| `frequent-2000` | 87.40% (1,748) | 96.05% (1,921) | 96.45% (1,929) | 2.35% |
| `entities-2000` | 55.05% (1,101) | 76.55% (1,531) | 80.10% (1,602) | 12.54% |

Sentences, word composition: 15 of 120 exact, word error 13.02%, character error 2.48%.

**Mixed (default)**

| Test set | First match | Within three | Within five | Character error |
|---|---:|---:|---:|---:|
| `balanced-2000` | 60.50% (1,210) | 85.95% (1,719) | 89.15% (1,783) | 23.40% |
| `public-full` | 60.61% (2,480) | 84.80% (3,470) | 88.32% (3,614) | 22.79% |
| `frequent-2000` | 86.10% (1,722) | 96.05% (1,921) | 96.45% (1,929) | 3.88% |
| `entities-2000` | 34.40% (688) | 73.50% (1,470) | 80.10% (1,602) | 49.34% |

Sentences, word composition: 13 of 120 exact, word error 14.39%, character error 3.98%.

### Reproduce the result

- **Predictions, reports and scripts:** this folder
- **Command:** `scripts/run.sh` here builds the engine, runs both modes and calls your two scorers.

### Limits, please read

- **Treat this as a regression check.** We have run these public inputs several times during development. Ranking settings were chosen on our own development words, not on these inputs.
- **Overlap with our data.** Our dictionary lists an accepted spelling for 1,657 of the 4,092 inputs, and 168 of the 4,108 input and spelling pairs also appear in our list of common Roman spellings. The word model was built from Nepali running text, which naturally holds many of the answers as ordinary words. All were built from other sources.
- **Model training data.** The model's author told us that no text of this benchmark was used for v11 and showed us the training scripts, which drop its words from the training pairs. We have not repeated the training, and do not know what the earlier model it was trained from had seen.
- **Not a phone test.** The same engine the app uses ran on a desktop JVM. Nobody tapped keys on a device.
