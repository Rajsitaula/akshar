# Akshar on the Nepalipi benchmark v1.1.0

### Tool and run

- **Tool:** [Akshar (अक्षर)](https://github.com/Rajsitaula/akshar), an open-source, offline Nepali keyboard for Android.
- **Version:** commit [`cde1d829`](https://github.com/Rajsitaula/akshar/commit/cde1d829) on `main`. This is a development version, not a tagged release.
- **Benchmark tag:** `v1.1.0`, all 4,092 word inputs and 120 sentences. No failures and no empty responses.
- **Sentence mode:** word composition.
- **Run dates:** word sets and Mixed sentences on 1 January 2027, All Nepali sentences on 2 January 2027.
- **Settings:** two separate rows, because Akshar has two modes. *All Nepali* always puts Nepali first. *Mixed* is the default and keeps words it reads as English in Latin letters. No personal dictionary, no learning, no surrounding words.
- **Credit:** the neural model is TransliterationLM `v8_compact` by Nikit Hamal (MIT), unchanged. Akshar adds its own rules, dictionary and ranking around it.

### Results

**All Nepali**

| Test set | First match | Within three | Within five | Character error |
|---|---:|---:|---:|---:|
| `balanced-2000` | 70.20% (1,404) | 85.45% (1,709) | 87.55% (1,751) | 7.07% |
| `public-full` | 69.60% (2,848) | 84.56% (3,460) | 86.53% (3,541) | 7.29% |
| `frequent-2000` | 87.30% (1,746) | 95.70% (1,914) | 96.00% (1,920) | 2.40% |
| `entities-2000` | 51.50% (1,030) | 73.30% (1,466) | 77.00% (1,540) | 14.06% |

Sentences, word composition: 12 of 120 exact, word error 13.48%, character error 2.57%.

**Mixed (default)**

| Test set | First match | Within three | Within five | Character error |
|---|---:|---:|---:|---:|
| `balanced-2000` | 59.60% (1,192) | 84.00% (1,680) | 87.55% (1,751) | 23.74% |
| `public-full` | 59.68% (2,442) | 83.21% (3,405) | 86.53% (3,541) | 23.14% |
| `frequent-2000` | 86.00% (1,720) | 95.60% (1,912) | 96.00% (1,920) | 3.91% |
| `entities-2000` | 32.55% (651) | 70.70% (1,414) | 77.00% (1,540) | 50.14% |

Sentences, word composition: 11 of 120 exact, word error 14.84%, character error 4.08%.

### Reproduce the result

- **Predictions, reports and scripts:** this folder
- **Command:** `scripts/run.sh` here builds the engine, runs both modes and calls your two scorers.

### Limits, please read

- **Treat this as a regression check.** We have run these public inputs several times during development. Ranking settings were chosen on our own development words, not on these inputs.
- **Overlap with our data.** Our dictionary lists an accepted spelling for 1,657 of the 4,092 inputs, and 168 of the 4,108 input and spelling pairs also appear in our list of common Roman spellings. Both lists were built from other sources.
- **Model training data.** The model's author does not state what it was trained on, so we cannot say whether it saw any of these words.
- **Not a phone test.** The same engine the app uses ran on a desktop JVM. Nobody tapped keys on a device.
