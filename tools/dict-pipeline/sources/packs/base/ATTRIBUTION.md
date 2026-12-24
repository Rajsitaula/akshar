# Akshar Nepali base pack: attribution

Licence of this pack: `LGPL-2.1-only AND CC-BY-4.0 AND CC-BY-3.0 AND LicenseRef-CC-BY-2.0-FR AND CC0-1.0 AND Apache-2.0`. Vocabulary: Madan Puraskar Pustakalaya Hunspell dictionary (LGPL-2.1-only) and the project's own lists (Apache-2.0). Weights and pairs: aggregate counts from corpora under attribution licences and CC0. No share-alike source.

The pack holds aggregate counts and single words only. No sentence of any source is in it.
The tables were made by counting, filtering and rescaling; they are changed forms of the sources.

- **Madan Puraskar Pustakalaya ne_NP Hunspell dictionary** (`LGPL-2.1-only`), vocabulary.
- **The project's own word lists (build_dictionaries.py, the engine's Lexicon*.kt lists, sources/akshar/offensive_ne.txt)** (`Apache-2.0`), vocabulary.
- **Global Voices, Nepali monolingual text (OPUS v2018q4)** (`CC-BY-3.0`, corpus counts). Global Voices (globalvoices.org); corpus prepared by OPUS (J. Tiedemann, 2012). Source: <https://object.pouta.csc.fi/OPUS-GlobalVoices/v2018q4/mono/ne.txt.gz>. Licence: <https://globalvoices.org/about/global-voices-attribution-policy/>. Attribution. The licence version 3.0 is inferred from the policy page.
- **Tatoeba, Nepali sentences** (`LicenseRef-CC-BY-2.0-FR`, corpus counts). Tatoeba contributors (tatoeba.org). Source: <https://downloads.tatoeba.org/exports/per_language/npi/npi_sentences.tsv.bz2>. Licence: <https://tatoeba.org/en/downloads>. Attribution (part of the sentences is CC0).
- **Mozilla Common Voice, Nepali sentence prompts** (`CC0-1.0`, corpus counts). Mozilla Common Voice contributors. Source: <https://github.com/common-voice/common-voice/tree/main/server/data/ne-NP>. Licence: <https://github.com/common-voice/common-voice/blob/main/README.md>. None (CC0).
- **Leipzig Corpora Collection, nep_news_2020_100K (aggregate tables made before this pipeline)** (`CC-BY-4.0`, count tables made before this pipeline). Leipzig Corpora Collection (Leipzig University), nep_news_2020_100K. D. Goldhahn, T. Eckart, U. Quasthoff: Building Large Monolingual Dictionaries at the Leipzig Corpora Collection: From 100 to 200 Languages. LREC 2012. Source: <https://downloads.wortschatz-leipzig.de/corpora/nep_news_2020_100K.tar.gz>. Licence: <https://wortschatz.uni-leipzig.de/en/usage>. Attribution; mark changes (the tables are filtered and rescaled).

## Sources that show the admitted words

The list of admitted words holds single words. A word is on it because the sources below show it
(see `admission.json` for the rule and the counts). Licence as stated by each source:

- **Aksharantar Nepali, Devanagari side of train and valid** (`aksharantar-nep`): CC BY 4.0 (manual) and CC0 1.0 (mined). <https://huggingface.co/datasets/ai4bharat/Aksharantar>
- **Unicode CLDR, Nepali locale data and emoji annotations (ne, ne_IN)** (`cldr-ne`): Unicode License v3. <https://github.com/unicode-org/cldr>
- **GeoNames Nepal: alternate names tagged ne or dty** (`geonames-np`): CC BY 4.0. <https://download.geonames.org/export/dump/>
- **nepali_transliteration package: dictionary, domain, name, place and surname words** (`gh-nepali-transliteration`): MIT. <https://github.com/pratt778/nepali_transliteration>
- **NepaliKit data files (lemma, POS, NER, spelling and stop-word lists)** (`gh-nepalikit`): MIT. <https://github.com/prabhashj07/nepalikit>
- **foss-np localization glossary (English-Nepali): Nepali words** (`gh-np-l10n-glossary`): The Unlicense (public domain dedication). <https://github.com/foss-np/np-l10n-glossary>
- **Google Nepali pronunciation lexicon (language-resources ne/data/lexicon.tsv)** (`google-lexicon-ne`): CC BY 4.0 (stated in the file header; repository code Apache 2.0). <https://github.com/google/language-resources/blob/master/ne/data/lexicon.tsv>
- **Android Open Source Project Nepali resource strings (framework and apps)** (`l10n-android-aosp`): Apache 2.0. <https://android.googlesource.com/platform/>
- **Chromium Nepali translation bundles** (`l10n-chromium`): BSD 3-Clause (Chromium LICENSE). <https://github.com/chromium/chromium>
- **Flutter framework Nepali localizations** (`l10n-flutter`): BSD 3-Clause. <https://github.com/flutter/flutter>
- **iso-codes Nepali names of countries (ISO 3166-1 and 3166-3)** (`l10n-iso-codes`): LGPL 2.1 or later. <https://salsa.debian.org/iso-codes-team/iso-codes>
- **Wikipedia Android app Nepali strings** (`l10n-wikipedia-android`): Apache 2.0. <https://github.com/wikimedia/apps-android-wikipedia>
- **Nepal provinces, districts and local levels (Nepali names)** (`local-states-nepal`): MIT. <https://github.com/sagautam5/local-states-nepal>
- **Nepali Thesaurus th_ne_NP_v2 (Madan Puraskar Pustakalaya): headwords and one-word synonyms** (`mpp-thesaurus-ne`): LGPL 2.1. <https://github.com/LibreOffice/dictionaries/tree/master/ne_NP>
- **nepali-canonical: standardised local level names** (`nepali-canonical-places`): CC BY 4.0. <https://github.com/ritushishir/nepali-canonical>
- **TICO-19 Nepali (COVID-19 translations)** (`opus-tico19-ne`): CC0 1.0 (TICO-19 release). <https://object.pouta.csc.fi/OPUS-tico-19/v2020-10-28/mono/ne.txt.gz>
- **tldr-pages Nepali (command help, OPUS)** (`opus-tldr-ne`): CC BY 4.0. <https://object.pouta.csc.fi/OPUS-tldr-pages/v2023-08-29/mono/ne.txt.gz>
- **PanLex expressions, variety npi-000 (20240301 dump, per-language file)** (`panlex-npi`): CC0 1.0. <https://huggingface.co/datasets/cointegrated/panlex-meanings/blob/main/data/npi.tsv>
- **Snowball stemmer Nepali test vocabulary (nepali/voc.txt)** (`snowball-nepali`): BSD 3-Clause (repository COPYING). <https://github.com/snowballstem/snowball-data/tree/main/nepali>
- **Nepali stop words and number words (spaCy lang/ne; Nepali_nlp)** (`stopwords-mit`): MIT. <https://github.com/explosion/spaCy/tree/master/spacy/lang/ne>
- **Tesseract OCR training word lists, nep (langdata and langdata_lstm)** (`tesseract-langdata-nep`): Apache 2.0. <https://github.com/tesseract-ocr/langdata>
- **Wikidata: every label and alias in language ne** (`wikidata-labels-ne`): CC0 1.0. <https://qlever.dev/api/wikidata>
- **Wikidata lexemes, Nepali (Q33823): lemmas and forms** (`wikidata-lexemes-ne`): CC0 1.0. <https://qlever.dev/api/wikidata>

Licence texts: `LICENSES/CC-BY-4.0.txt`, `LICENSES/CC-BY-3.0.txt`, `LICENSES/CC-BY-2.0-FR.txt`, `LICENSES/CC0-1.0.txt`.
