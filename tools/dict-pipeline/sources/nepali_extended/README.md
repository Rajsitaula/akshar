# Leipzig count tables (news, 2020)

Two aggregate tables from the University of Leipzig Corpora Collection, corpus
`nep_news_2020_100K` (`CC-BY-4.0`), are the only files in this directory.

| File | Rows | Contents |
| :--- | ---: | :--- |
| `leipzig_nep_news_2020_100k_freq.tsv.gz` | 20,493 | `word<TAB>count`, one row per word |
| `leipzig_nep_news_2020_100k_bigrams.tsv.gz` | 12,000 | `prev<TAB>next<TAB>weight`, adjacent word pairs |

Both hold counts only, no sentences. Source archive:
<https://downloads.wortschatz-leipzig.de/corpora/nep_news_2020_100K.tar.gz>.

## How the build uses them

- The unigram table was cut down, when it was made, to the words of the lexicon of that time.
  It is therefore not a full corpus table. `nepali_lexicon.py` treats it as a corpus that can
  only observe the words of the Madan Puraskar Pustakalaya vocabulary and of the project's own
  lists (the engine's starter word lists and the reviewed additions), and estimates its size
  against the Global Voices table from the rows of the Madan Puraskar Pustakalaya words alone
  (`weighting.estimate_legacy_size`). Rows for other words are not read.
- The pair table gives weights, not counts. It counts only as the presence of a pair in the
  evidence group `leipzig-news-2020`; a pair still needs a second, independent group to be kept.
- The Leipzig download servers could not be reached from the build machine in December 2026,
  so the full corpus was not counted again. These two tables are what is available.

## Files that were removed from this directory

Until 2026-12-24 this directory also held four word lists (`extended_headwords.txt.gz`,
`extended_definition_words.txt.gz`, `extended_compounds.txt.gz`, `extended_mwe.txt.gz`).
They were taken from the third-party dump
[`bikashpadhikari/nepali-brihat-sabdakosh-json`](https://github.com/bikashpadhikari/nepali-brihat-sabdakosh-json)
of the Pragya Nepali Brihat Shabdakosh (Nepal Academy, 1st edition 2079 BS). The MIT licence of
that repository covers its code; no licence was found for the dictionary data.

The project owner had approved their use on 2026-12-19 (headwords, compounds, multi-word
headwords) and 2026-12-22 (word forms from definition text). On 2026-12-24 the owner decided to
quarantine them: the files are no longer in the repository, no build step reads them, and
`--foss-only` is accepted and ignored because every build is now the build without them.
Releases made before that date contain data from these lists; they were not changed.

Method, formulas and parameters: `docs/linguistics/VOCABULARY_PIPELINE.md`.
