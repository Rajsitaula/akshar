# Akshar Nepali Linguistic Engine

Working notes and reports for the shared Nepali linguistic resources: the lexicon, morphology,
the statistical language model, phonetic similarity, and how typing and voice features use them.

| Document | Contents |
| --- | --- |
| `VOCABULARY_AUDIT.md` | What the shipped Nepali resources contain and what is wrong with them. |
| `VOCABULARY_COVERAGE.md` | Unknown-word rates on corpora and benchmarks, missing words by category. |
| `RESOURCE_SURVEY.md` | External Nepali resources, their licences and whether Akshar may use them. |
| `VOCABULARY_PIPELINE.md` | The reproducible import, validation, cleaning and classification pipeline. |
| `VOCABULARY_CONSOLIDATION.md` | How all collected word lists become one research vocabulary with five separate properties per word, and how the validated, production and review lists are cut from it. |
| `MORPHOLOGY.md` | Analysis and generation of inflected Nepali word forms. |
| `NUMBERS.md` | The shared number engine: words and digits, typed categories, when dictated or typed number words become digits. |
| `LANGUAGE_MODEL.md` | The n-gram language model: training, file format, sizes, measurements. |
| `PHONETIC_SIMILARITY.md` | Sound confusions and the similarity measure built on them. |
| `LEXICON_TIERS.md` | Entry tiers and what each keyboard feature may do with them. |
| `COMMUNITY_VALIDATION.md` | Word review in the Language Lab and how reviewed decisions reach maintainers. |

Rules that hold for all of it:

- Everything runs offline on the device. No network, no downloaded model.
- Benchmark references are never a source of vocabulary or training text.
- Every imported resource keeps its source, licence and checksum, and can be removed on its own.
- A number that was not measured is written `NOT_MEASURED`.
