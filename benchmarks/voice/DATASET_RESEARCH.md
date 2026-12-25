# Nepali speech datasets for the voice typing benchmark

Checked on 2026-12-23 with anonymous requests only. No account was created, no terms were accepted and no
dataset audio was downloaded. "Not verified" means no primary source was read for that point. The
machine-readable registry is [`datasets.json`](datasets.json). This is a licence survey by an engineer, not
legal advice.

## Main finding: the recogniser was trained on FLEURS

The upstream model licence names three acoustic training sets:

> "The acoustic models were trained on these public datasets:" OpenSLR 54, FLEURS, IndicVoices
> ([`LICENSE-MODELS.md` lines 36 to 46 at commit `6fb63be9`](https://github.com/NikitHamal/asr/blob/6fb63be9/LICENSE-MODELS.md),
> the same text is on the [Hugging Face model repository](https://huggingface.co/NikitHamal/shrota-tiny-v9/blob/main/LICENSE-MODELS.md)).

Related upstream statements:

- `benchmarks.json` line 5: "Language-model weights are tuned on dev splits only. No test or dev text is used
  for training."
- `benchmarks.json` line 13 (OpenSLR 54): "Read Nepali, frozen speaker- and text-disjoint test split".
- `benchmarks.json` lines 31 and 37 (IndicVoices): "training-text-disjoint split (2,181 clips)" and "Official
  valid, text- and speaker-disjoint split".
- `benchmarks.json` lines 19 and 25: "Frozen FLEURS Nepali test split", "Frozen Common Voice 17 Nepali test
  split".

How to read our FLEURS number:

- It is an in-domain result. The model learned from FLEURS material with the same collection method and the
  same kind of text. Expect it to be optimistic compared with unrelated speech.
- Upstream does not say which FLEURS splits were used. Its statement implies the test split was not used. We
  cannot check that. Treat FLEURS dev as possibly seen.
- FLEURS dev and test sentences do not appear in FLEURS train (0 exact matches, computed from the official
  TSV files).
- The text used to train the 3-gram language model is not documented anywhere we looked.
- Common Voice is not listed as training data.

The local read-only clone (commit `53151b0`) does not contain this training data section. Upstream added it on
2026-12-23 when it relicensed the models from the Shrota Model License 1.0 to CC BY 4.0. Akshar's bundled notices
were updated to CC BY 4.0 on 2026-12-25 (`docs/architecture/VOICE_MODEL_DISTRIBUTION.md`).

## Summary

Status: A approved, Q quarantined, R rejected. Overlap: known, none (none documented) or unknown. "n/v" is
not verified.

| Dataset | Type of speech | Speakers | Hours | Licence | Status | Use for keyboard dictation | Training overlap |
|---|---|---:|---:|---|:-:|---|---|
| FLEURS `ne_np` dev and test (baseline) | read, formal | n/v (all labelled male) | 3.19 | CC BY 4.0 | A | low | known |
| Vaani-Benchmark V1.0 Nepali | spontaneous | 264 | 0.57 | CC BY 4.0 (login) | A | high | none |
| Indic DiarBench Nepali | meetings | up to 11 | 1.31 | CC BY 4.0 | A | high | none |
| Common Voice 28.0 Nepali | read, crowdsourced | 66 | 1.40 validated | CC0, no re-hosting | A | medium | none |
| PVSpeech public half | read | 2 | 0.07 | CC BY 4.0 | A | low (smoke test) | none |
| NepFinSpeech-403 | read commands | n/v | n/v | CC BY 4.0 | A | medium (numbers, names) | none |
| OpenSLR 43 | read, TTS | 18 female | 2.8 | CC BY-SA 4.0 | A | low | none |
| OpenSLR 54 | read, crowdsourced | 527 | n/v | CC BY-SA 4.0 | A | low as evaluation | known |
| IndicVoices Nepali | read and spontaneous | 1,076 | 467.4 | CC BY 4.0 (login) | A | in-domain only | known |
| Vaani main release Nepali | spontaneous | n/v | n/v | CC BY 4.0 (login) | A | medium | none |
| Rasa Nepali | acted | n/v | n/v | CC BY 4.0 (login) | A | low | none |
| eQOURSE Nepali | simulated call | 2 | under 0.1 | CC BY 4.0 | A | negligible | none |
| NepTel 0.2 | telephone calls | n/v | 0.52 | CC BY 4.0 declared | Q | high | none |
| InfoBay call samples | telephone calls | n/v | n/v | CC BY 4.0 tag | Q | high | unknown |
| Kaggle parallel corpus | read phrases | 4 | 2.08 | CC BY-SA 4.0 | Q | medium | unknown |
| ne-en technical interview | read, code-switched | n/v | n/v | Apache-2.0 | Q | medium | unknown |
| Nepglish custom STT | code-switched | 6 | n/v | Apache-2.0 | Q | medium | unknown |
| Code-switched podcasts | conversational | n/v | 15.45 | none | Q | high | none |
| nepali-cs-asr | lectures | n/v | 58.42 | CC BY-NC 4.0 | Q | medium | none |
| NepASR-Bench v0 | code-switched, read | n/v | 1.63 | CC BY-NC 4.0 | Q | medium | known (FLEURS part) |
| WorldSpeech `ne_np`, `ne_in` | parliament, radio | n/v | 63.7 | CC BY-NC 4.0 | Q | low | unknown |
| Nepali parliament sets | parliament | n/v | n/v | unclear | Q | low | unknown |
| OpenSLR 143 | read, TTS | n/v | n/v | CC BY-NC-SA 4.0 | Q | low | none |
| Nepali National Corpus spoken | spontaneous | n/v | 31.4 | ELRA non-commercial | Q | high content, old | none |
| LDC-IL Nepali | read | 346 | 43.07 | undertaking | Q | low | none |
| Shrutilipi Nepali | mined | n/v | n/v | CC BY 4.0 tag | Q | low | unknown |
| ILPRL Kathmandu University | n/v | n/v | n/v | none readable | Q | n/v | unknown |
| Bhashini / ULCA | n/v | n/v | n/v | n/v | Q | n/v | unknown |

Rejected (9 entries): SPRING-INX, Kathbath and IndicSUPERB, Svarah and Lahaja, VoxPopuli (no Nepali);
VoxLingua107 (no transcripts); MMS (no speech release found); re-uploads and mixtures; very small community
sets; paid vendor corpora.

Totals: 12 approved, 16 quarantined, 9 rejected.

"Approved" means the licence was read at a primary source and allows evaluation. It does not mean the set is
unseen by the model: check the overlap column.

## Rules for excerpts in the public repository

- CC BY 4.0 (FLEURS, Vaani benchmark, DiarBench, PVSpeech, NepFinSpeech): a small excerpt may be committed
  with attribution, a licence link and a note of any change.
- CC BY-SA 4.0 (OpenSLR 43 and 54): allowed with attribution; the excerpt and adaptations of it stay CC BY-SA.
  Keep it in its own folder with its own licence file.
- Common Voice: do not commit any clip. The download page says "It is forbidden to re-host or re-share this
  dataset."
- Quarantined sets: commit nothing.
- A licence does not remove privacy duties. Do not commit clips of real customer calls or clips containing
  names or numbers of real people.

## Approved datasets

### FLEURS `ne_np` (baseline)

- Sources: [dataset card](https://huggingface.co/datasets/google/fleurs),
  [paper](https://arxiv.org/abs/2205.12446) (read via ar5iv), official
  [TSV files](https://huggingface.co/datasets/google/fleurs/tree/main/data/ne_np).
- Licence: CC BY 4.0. Open download. Local copy: dev 174 MB, test 440 MB (archives).
- Size, computed from the TSV files: train 3332 clips and 11.32 h, dev 305 clips and 0.91 h, test 726 clips
  and 2.28 h. Dev covers 146 sentence ids, test 343.
- Speakers: no count is documented. The paper says each sentence got three recordings by different native
  speakers, speakers are disjoint between train/dev and test, and the target sex ratio was at least 30/70
  "when possible". The files have a gender column but no speaker id.
- Gender, computed: **every Nepali dev and test row is labelled MALE** (305 of 305, 726 of 726). Train has 1914
  female and 1418 male rows. Our FLEURS number therefore says nothing about women's voices.
- Recruitment, age, region: not documented.
- Audio: 16 kHz, quiet and noisy environments kept as recorded.
- Transcripts: read prompts (translated Wikipedia-style sentences); other workers checked that each recording
  matches its sentence.
- Relevance: low. Formal written register, long sentences.
- Overlap: known (see above).

### Vaani-Benchmark V1.0, Nepali

- Source: [dataset page](https://huggingface.co/datasets/ARTPARK-IISc/Vaani-Benchmark-V1.0).
- Licence: CC BY 4.0 on the card.
- Access: needs a Hugging Face login and acceptance of the access conditions. **Owner step.** The card
  describes the standard Hugging Face sharing of account information; the full text behind the login was not
  read.
- Size: 408 segments, 264 speakers, about 0.57 h, 4 districts. Nepali folder is 66 MB. Test split only.
- Audio: 16 kHz WAV.
- Transcripts: three independent human transcriptions per segment. Score against all three by a rule fixed in
  advance, and report that it is multi-reference.
- Speech: spontaneous description of a prompt image.
- Region: India. It is Indian Nepali, not Nepali from Nepal. District names and demographics for Nepali were
  not verified.
- Overlap: none documented. The card calls it a held-out collection separate from the public Vaani release.

### Indic DiarBench, Nepali

- Source: [dataset card](https://huggingface.co/datasets/sarvamai/indic-diarbench).
- Licence: CC BY 4.0. Ungated. 145 MB.
- Size: 25 clips, 1.31 h (summed from the dataset server rows). The clips come from **only two recordings**,
  with 6 and 5 speaker labels. Whether anyone is in both is not documented, hence "up to 11".
- Audio: 16 kHz mono, near-field, one close microphone per speaker in online meetings.
- Transcripts: drafts from several ASR systems, then human transcription, quality checks and expert review.
  Time-aligned per speaker, with a native-script and a normalised variant.
- Speech: real conversation with fillers and code-mixing. Average overlap for Nepali 22.9 percent.
- Use: cut into speaker turns using the annotated times. Exclude overlapped turns by a written rule decided
  before any run, and report how many were excluded.
- Region and demographics for Nepali: not verified.
- Overlap: none documented.

### Common Voice Scripted Speech 28.0, Nepali

- Sources: [download page](https://mozilladatacollective.com/datasets/cmxntzxrv005s06mnkb8ycz8q),
  [release statistics](https://github.com/common-voice/cv-dataset/blob/main/datasets/scripted-speech/cv-corpus-28.0-2026-12-04.json).
- Licence: CC0 1.0, plus platform restrictions: no voice cloning, no identifying speakers, no re-hosting or
  re-sharing.
- Access: Mozilla Data Collective account. **Owner step.** 43.95 MB, MP3.
- Size: 1873 clips and 2.18 h recorded, 1207 validated clips and 1.40 h validated, 66 contributors. Published
  buckets: train 481, dev 218, test 290.
- Demographics (share of clips): male 55 percent, female under 1 percent, unstated 44 percent; twenties 58
  percent, thirties 11 percent. No accent information.
- Transcripts: read prompts, validated by community votes. Only 2 h of speech, short clips (4.2 s average).
- Sample rate: not verified. Devices are contributors' own phones and computers, not documented per clip.
- Spontaneous Speech 6.0 lists 89 languages and Nepali is not one of them
  ([statistics](https://github.com/common-voice/cv-dataset/tree/main/datasets/spontaneous-speech)).
- Overlap: none documented. Upstream reports a Common Voice 17 score as an evaluation. A newer release
  contains the older clips, so compare with their number only on version 17 data.

### PVSpeech public half

- Source: [dataset card](https://huggingface.co/datasets/ampixa/pvspeech). CC BY 4.0, ungated, 12 MB.
- 50 clips, 4.2 minutes, 24 kHz, two adults who consented to public release and may withdraw. Wikipedia and
  news sentences read neutrally. The licence of the source sentences is not stated.
- Use: CI smoke audio candidate. Too small to measure accuracy. Overlap: none documented.

### NepFinSpeech-403

- Source: [dataset card](https://huggingface.co/datasets/birajsubedi/NepFinSpeech). CC BY 4.0, ungated, 72 MB.
- 403 read voice commands (303 train, 40 validation, 60 test): money transfers, wallet loading, balance
  checks, with numbers, bank and person names. 16 kHz mono.
- Transcripts checked by the author alone. Speaker count, demographics and devices are not given.
- Use: a small targeted check for numbers and names. Overlap: none documented.

### OpenSLR 43

- Sources: [OpenSLR page](https://www.openslr.org/43/) and its LICENSE file. CC BY-SA 4.0, open, about 763 MB.
- Collected by Google in Nepal, manually quality checked. TTS prompts.
- 18 female speakers, 2,064 utterances, about 2.8 h, 48 kHz: taken from an
  [unofficial repackaging](https://huggingface.co/datasets/JeevanDai/OpenSLR43-Nepali-TTS-parquet), not from
  the official page.
- Use: an optional check on female voices with clean audio. Overlap: none documented.

### OpenSLR 54

- Sources: [OpenSLR page](https://www.openslr.org/54/), LICENSE and `utt_spk_text.tsv`. CC BY-SA 4.0.
- 157,905 utterances and 527 speaker ids (computed; median 310 utterances per speaker). About 9 GB in 16 zip
  files. Hours and sample rate: not verified. Crowdsourced read speech collected by Google, manually checked
  ("there might still be errors").
- Overlap: known. The held-out split upstream used is not published, so any clip we pick may be a training
  clip. Use it only for engineering parity tests, never as accuracy evidence.

### IndicVoices, Nepali

- Sources: [dataset page](https://huggingface.co/datasets/ai4bharat/IndicVoices),
  [paper](https://arxiv.org/abs/2403.01926) (table 6, read via ar5iv).
- CC BY 4.0, Hugging Face login and acceptance needed. Public files: train 27.9 GB, valid 275 MB.
- Paper: train 496 speakers and 100 h, test 114 speakers and 5 h, validation 1 h. The test split is not in the
  public repository. The 610 total assumes no speaker is in both.
- Counted in the public files on 2026-12-25 (revision `c96f9088`, `nepali/` folder): 1,076 speakers, 249,422 clips,
  467.37 h (train 462.63 h, valid 4.74 h), all recorded in India (West Bengal, Assam, Sikkim), none in Nepal.
  All 310 `valid` speakers also occur in `train`. The table above now gives the counted figures, not the paper's.
  Details: `benchmarks/reports/shrota-indicvoices.md`.
- Mostly extempore and conversational across the whole corpus (74 and 17 percent); Nepali shares not given.
  Two-level human transcription. App recordings at 44.1 kHz, telephone conversations at 8 kHz.
- Overlap: known. At most use the valid split as an "in-domain spontaneous" row, clearly labelled.

### Smaller or lower-priority approved sets

- [Vaani main release](https://huggingface.co/datasets/ARTPARK-IISc/Vaani): CC BY 4.0, login. Nepali audio is
  96 parquet files, 48 GB. A search result quoting the paper gave 420 h with 38 h transcribed; not verified.
- [Rasa](https://huggingface.co/datasets/ai4bharat/Rasa): CC BY 4.0 tag, login. Nepali train and test, about
  18 GB. Expressive TTS speech; contents not verified.
- [eQOURSE](https://huggingface.co/datasets/eQOURSE/multilingual-speech): CC BY 4.0, open. Nepali is 10
  segments of one simulated customer call, two male speakers from Kathmandu.

## Quarantined datasets

The owner decides whether any of these may be used. Until then nothing is downloaded or committed.

- [NepTel 0.2](https://huggingface.co/datasets/ampixa/neptel): 78 segments, 8 kHz, human-corrected references,
  marked evaluation only. 56 segments are real support calls cut from InfoBay samples, 22 are calls with the
  publisher's voice assistant. Caller consent is not documented. 113 MB.
- [InfoBay call samples](https://huggingface.co/datasets/InfoBayAI/Nepali_Call_Center_Audio_Dataset_Dual_Channel):
  vendor samples, login, consent not verified.
- [Kaggle parallel corpus](https://www.kaggle.com/datasets/prashantrajbista/nepali-english-parallel-audio-text-dataset):
  about 125 minutes of Nepali, 4 speakers, travel phrases and short queries, 953 MB with English. Close to
  keyboard text. Ask the author how speakers consented; this one could move to approved.
- [ne-en technical interview](https://huggingface.co/datasets/devrahulbanjara/ne-en-codeswitching-asr-technical-interview):
  799 clips, 16 kHz, LLM-written scripts read aloud. Useful for technical code-switching; ask the author about
  speakers and consent.
- [Nepglish custom STT](https://huggingface.co/datasets/nepglish-stt/nepglish-custom-stt-dataset): 3785 rows,
  6 anonymised speakers, two-script transcripts, no description of collection.
- [Code-switched podcasts](https://huggingface.co/datasets/SamaFiroz/nepali-english-codeswitch-podcasts):
  13,044 clips from 28 episodes, no licence, no documented permission from podcasters
  ([paper](https://arxiv.org/abs/2610.30860)).
- [nepali-cs-asr](https://huggingface.co/datasets/saileshbro/nepali-cs-asr): clips from 20 YouTube channels.
  Version 2 is CC BY-NC 4.0. An older revision was tagged CC BY 4.0, which does not settle rights in the
  videos.
- [NepASR-Bench](https://huggingface.co/datasets/DontHash/nepasr-bench): CC BY-NC 4.0; 300 YouTube-derived
  code-switched clips with "silver" references plus 250 FLEURS clips.
- [WorldSpeech](https://huggingface.co/datasets/disco-eth/WorldSpeech): `ne_np` 58 h from parliament,
  `ne_in` 5.7 h from All India Radio, CC BY-NC 4.0. Three sampled parliament transcripts show broken Devanagari.
- Parliament sets: [kiranpantha](https://huggingface.co/datasets/kiranpantha/NepaliParliamentDSv2) and
  [Kaggle](https://www.kaggle.com/datasets/ishworsubedii/nepali-speech-to-text-dataset) (339 files of 30 s,
  licence "Unknown").
- [OpenSLR 143](https://www.openslr.org/143/): the page reads "Attribution-ShareAlike 4.0 (CC BY-NC-SA 4.0)",
  which contradicts itself. Treat as non-commercial. 165 MB.
- [Nepali National Corpus spoken](https://catalogue.elra.info/en-us/repository/browse/ELRA-S0368/): 115
  recordings, 31 h 26 min, 17 kinds of social activity, checked transcripts that are phonological (scoring
  would need conversion), free of charge, non-commercial end-user agreement.
- [LDC-IL](https://data.ldcil.org/nepali-sentence-aligned-corpus): 346 speakers (187 female, 159 male), 43 h
  read speech, undertaking form required.
- [Shrutilipi](https://huggingface.co/datasets/ai4bharat/Shrutilipi): has a Nepali folder (5 GB) although the
  original paper lists 12 languages without Nepali. Source of the Nepali audio not verified.
- [ILPRL Kathmandu University](https://huggingface.co/datasets/kiranpantha/ILPRL_KU_Nep_DS) and
  [DOAIxILPRL-KU code-switched](https://huggingface.co/datasets/DOAIxILPRL-KU/nepali-english-codeswitched):
  gated, cards not readable.
- [Bhashini / ULCA](https://github.com/bhashini-dibd/ulca): only the platform code licence was found, no
  Nepali speech release.

## Rejected and not found

- No Nepali: [SPRING-INX](https://arxiv.org/abs/2310.14654) (ten languages listed in the abstract),
  [Kathbath](https://huggingface.co/datasets/ai4bharat/Kathbath) (no Nepali folder),
  [Svarah](https://huggingface.co/datasets/ai4bharat/Svarah) and
  [Lahaja](https://huggingface.co/datasets/ai4bharat/Lahaja),
  [VoxPopuli](https://github.com/facebookresearch/voxpopuli).
- [VoxLingua107](https://cs.taltech.ee/staff/tanel.alumae/data/voxlingua107/): 72 h of Nepali YouTube audio,
  CC BY 4.0, no transcripts.
- [MMS](https://arxiv.org/abs/2305.13516): built on readings of religious texts; no downloadable Nepali
  evaluation speech found; code and weights are CC BY-NC.
- Re-uploads and mixtures, for example
  [pujanpaudel](https://huggingface.co/datasets/pujanpaudel/nepali_speech_to_text) (MIT label over FLEURS,
  Common Voice and OpenSLR audio). Use originals.
- [darvilab](https://huggingface.co/datasets/darvilab/nepali-asr-community-data) (9 rows),
  [Fat-Shork](https://huggingface.co/datasets/Fat-Shork/nepali-homophone-asr-benchmark) (one speaker,
  unverified labels).
- Paid corpora ([DataoceanAI](https://dataoceanai.com/datasets/asr/india-nepali-speech-recognition-corpus-mobile/),
  [Defined.ai](https://defined.ai/datasets/nepali-podcasts)).
- Not found: a public speech set from Tribhuvan University or NAAMII. A
  [community collection tool](https://github.com/Samir-Khadka/nepali-speech) says it will publish CC0 data;
  it had collected no audio.

## Recommendation

### What to add, in order

1. **Indic DiarBench Nepali.** Open today, conversational, human corrected. Small and from two meetings, so
   report it as indicative only.
2. **Vaani-Benchmark Nepali.** The best speaker coverage of any approved set and spontaneous. Needs the
   owner's Hugging Face login.
3. **Common Voice 28.0 Nepali.** Phone-era crowdsourced short read sentences. Needs the owner's Mozilla Data
   Collective account.

Then NepFinSpeech test (numbers and names) and, optionally, OpenSLR 43 (female voices). Report every dataset in
its own row. Do not average them.

### Splits

Pick splits by a hash of a stable id before any model run, and record them in a versioned manifest.

| Dataset | Dev | Validation | Held-out test | Speaker disjointness |
|---|---|---|---|---|
| Vaani-Benchmark (only a test split is published) | 20% of speakers | 20% | 60% | by `speakerID`, about 53 / 53 / 158 speakers |
| Indic DiarBench | none | none | all 25 clips | two recordings cannot support three splits |
| Common Voice 28.0 | 20% of contributors | 20% | 60% of validated clips | by `client_id`; cap clips per contributor |
| NepFinSpeech | none | none | published test (60) | no speaker ids verified; disjointness unknown |
| OpenSLR 43 | none | none | all, or a fixed sample | by file-name speaker prefix |
| FLEURS | published dev | none | published test | documented as disjoint by the paper |

If the Common Voice figure must be compared with upstream, also report the published test bucket of release 17.

### Gaps that need our own recordings

No approved public set covers these, or covers them only in passing:

- Chat, SMS and messenger style text, dictated to a keyboard, with spoken punctuation habits.
- Nepali-English code-switching in everyday (not technical or meeting) talk with a clean licence.
- Regional accents from inside Nepal with labels, and Nepali spoken by first-language speakers of other
  languages.
- Android phone microphones at arm's length in real noise (street, vehicle, fan, television).
- Women's voices in conversational and phone conditions.
- Older speakers and children.
- Short commands and one-word replies, addresses, place names, dates, times and money.
- First-word and last-word capture with natural microphone start and stop.

The 500 to 1,000 sample, 20 to 30 speaker recording plan in the specification is therefore still required for
the "real-world" column.

## Synthetic (TTS) audio

Synthetic audio is allowed only as a separately reported engineering check (for example, that numbers or
segmentation rules behave the same across builds). It never enters an accuracy table, a split or a release
claim, and must be labelled synthetic in manifests and reports. Check the voice model's licence first.

## Not verified

- FLEURS Nepali speaker count and recruitment; which FLEURS splits trained the recogniser.
- Language model training text.
- Full text of the Hugging Face access conditions for gated sets, and anything inside gated cards or files.
- Hours and sample rate of OpenSLR 54; Vaani transcribed Nepali hours and districts.
- Speaker counts for NepFinSpeech, the podcast set, NepTel and others marked n/v.
- LDC-IL terms and price; whether ELRA's 2015 post-earthquake free offer still applies.
- The Indic ASR papers were read through ar5iv's HTML rendering, and some web pages through a fetch tool that
  summarises; re-read the licence at the source before committing any audio.
- Kaggle was searched through its anonymous listing API with five queries; other Kaggle sets may exist.
