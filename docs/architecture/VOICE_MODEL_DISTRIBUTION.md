# Voice model distribution

The Shrota Tiny v9 model ships inside the Offline Complete and Full Edition APKs. There is nothing to
download or import: voice typing works as soon as one of them is installed and the microphone
permission is granted. An earlier draft of this feature asked users to download and import the model themselves;
that was dropped because it is too difficult for many Nepali users.

## Bundled files

<!-- AKSHAR:VOICE-MODEL:START id="files" -->
`app/src/shrota/assets/voice/shrota/` holds five files, all exactly as upstream publishes them (Changes: none). They were taken from <https://github.com/NikitHamal/asr> at commit `53151b0284a223083e7c70c63807cb37c5250645`. The model files are also byte-identical to <https://huggingface.co/NikitHamal/shrota-tiny-v9> at revision `2aedf7a838cb6a9c8d33944a6df924af78ae92b4` (2026-12-23T19:16:15Z), checked on 2026-12-25.

| Role | File | Licence | Bytes | SHA-256 |
| --- | --- | --- | --- | --- |
| Model | `model.int8.onnx` | CC BY 4.0 | 31,131,292 | `5f19f9a840ef3befa2654d43e9e05293b8696272d2f17a17e36344a403acf201` |
| Tokenizer | `tokenizer.json` | CC BY 4.0 | 7,774 | `7315937d74e8b56b093c341907a2280f6088a7028d364d28365430b6e58b15de` |
| CMVN | `cmvn.json` | CC BY 4.0 | 3,235 | `3f012f6f932cdd9c3c4a259e239ae7002c4584d0352e7924656d4454c572e04c` |
| Upstream licence notice | `LICENSE-MODELS.md` | CC BY 4.0 | 2,426 | `165d43a5a1946cecf78395be688d6b2632b66ff8ba1681fc3decac6d6d6b44c2` |
| Word-boundary rules | `boundary-rules.v1.json` | MIT | 145,921 | `b7b3fb417eb064d38f1cdb62b755d9f547faace429a67a5ad18a1ee9c38abd7e` |
<!-- AKSHAR:VOICE-MODEL:END id="files" -->

`ShrotaModelPack` lists the first three with their digests and sizes. The Strict Offline Edition
has no `voice/` assets at all.

## Integrity

- The SHA-256 of each of the five files is stated once, in the record of the model
  (`model_record` and `file_record` in `docs/ASSET_PROVENANCE.json`).
- `tools/sbom/validate_compliance.py` fails if any of the five source files differs from the record, if the
  directory holds a file the record does not name, if an Offline Complete or Full APK is missing one or carries
  different bytes, or if a Strict Offline APK contains anything under `assets/voice/`.
- `tools/provenance/voice_model.py --check` fails if a notice, a library entry, a document or a constant of
  `ShrotaModelPack` disagrees with the record, and if a statement of the earlier licence is still written
  anywhere outside the historical records.
- `.gitattributes` marks the directory `-text` so git never rewrites line endings in these files.
- On the device the files are read straight from the installed APK, which Android verifies against
  the release signature. There is no writable copy that could be swapped.

## Loading

`.onnx` assets are stored uncompressed (`androidResources.noCompress`), so the app
memory-maps the model directly from the APK (`AssetManager.openFd` plus `FileChannel.map`) and
hands the mapped buffer to ONNX Runtime. No copy is written to app storage. If mapping is not
possible the asset is read into memory instead. Nothing is opened until the user taps Speak, and
the session is released when the voice panel closes.

A newer model means a new app release. There is no remote manifest, no download, and no
auto-update, and no edition has the `INTERNET` permission. Akshar never downloads or
loads native code from outside the APK.

## Licence

<!-- AKSHAR:VOICE-MODEL:START id="licence" -->
The model files (`model.int8.onnx`, `tokenizer.json` and `cmvn.json`) are Copyright (c) 2026 Nikit Hamal and are licensed under the **Creative Commons Attribution 4.0 International License** ([CC BY 4.0](https://creativecommons.org/licenses/by/4.0/), [legal code](https://creativecommons.org/licenses/by/4.0/legalcode)). Upstream's notice is bundled next to them as `LICENSE-MODELS.md` and shown in the in-app third-party licences list.

What Akshar does to meet the licence:

- **Credit.** "Powered by Shrota ASR by Nikit Hamal (https://github.com/NikitHamal/asr), licensed under CC BY 4.0 (https://creativecommons.org/licenses/by/4.0/). Changes: none." This line is in `NOTICE`, in its copy inside the APK, in `THIRD_PARTY_NOTICES.md`, in the in-app list and on the About screen of the editions that carry the model. The voice panel itself shows no credit line.
- **Changes.** None. Every file is byte-identical to upstream; the build fails if one byte differs.
- **No endorsement.** Nothing in the app or its listings says that Shrota or its author endorses Akshar.
- **No added restrictions.** Akshar puts no further terms on the model files.

Evidence of the licence, kept in the record:

| What | Value |
| --- | --- |
| Licence notice in force | [`LICENSE-MODELS.md`](https://github.com/NikitHamal/asr/blob/60cd2c611d51a2655e4c7453c0ab95d7183f0a68/LICENSE-MODELS.md), SHA-256 `165d43a5a1946cecf78395be688d6b2632b66ff8ba1681fc3decac6d6d6b44c2` |
| Relicensing commit, code repository | `60cd2c611d51a2655e4c7453c0ab95d7183f0a68` (2026-12-23T16:43:11Z) |
| Relicensing commit, model repository | `c91d7a7b70f05058adefa0d6a47df8bd2cf3f97e` (2026-12-23T16:43:39Z) |
| Model card licence tag set | `f7fa62d295f00c65f2fb58adaedbd96329ad3b62` (2026-12-23T16:45:01Z) |
| Revision the bundled files were checked against | `2aedf7a838cb6a9c8d33944a6df924af78ae92b4` (2026-12-23T19:16:15Z) |
| Licence before | Shrota Model License 1.0, notice SHA-256 `6d3224bf3120abf782dffa789b7f6e36acf7776cddb991d73af520aeeb54edab`, copy in `tools/provenance/evidence/shrota-tiny-v9/LICENSE-MODELS.previous.md` |
| Upstream on earlier copies | "The same files were first published under the Shrota Model License 1.0. You may use those copies under CC BY 4.0 instead." |
| Files the licence covers, in upstream's words | "Shrota Swara (including its rescorer), Shrota Tiny v9, Shrota Tiny v8.5 and the Shrota Nepali 3-gram LM, in every format they are published in: ONNX, GGUF, the language model files, and the tokenizer, CMVN and metadata files that ship with them." |
| Stored evidence | `tools/provenance/evidence/shrota-tiny-v9/` (upstream's checksum list, the earlier notice, the file listings of the model repository at the four revisions) |

Akshar's copy was taken from commit `53151b0284a223083e7c70c63807cb37c5250645`, which still carried the earlier notice. The weights, the tokenizer and the CMVN file did not change in the relicensing: they have the same SHA-256 at the first publication, at the relicensing commit and at the checked revision. Upstream's statement on earlier copies covers them in any case.
<!-- AKSHAR:VOICE-MODEL:END id="licence" -->

The paragraphs above are written from the record by `python3 tools/provenance/voice_model.py`. To change a
fact, change the record and run that command and `python3 tools/provenance/sync.py`; both have a `--check`.

### History

Until 2026-12-23 the same files were under the Shrota Model License 1.0, which was not an open-source licence:
it allowed shipping the unmodified files with credit and forbade redistributing modified, converted or
fine-tuned weights. Akshar releases up to `v0.8.0-alpha.1` shipped the files under that licence, with the
author's permission for use in Project Akshar. Upstream replaced it with CC BY 4.0 for all copies; the owner
approved the change of Akshar's notices on 2026-12-25. The earlier notice is kept as evidence only.

### Akshar's code and the model files

The Kotlin code that runs the model is part of Akshar and is under Apache-2.0 (the ported algorithms keep
upstream's MIT notice). The model files are data that the app loads at run time. They are a separate work
under CC BY 4.0. Neither licence extends to the other, and the two are never merged into one file. The same
distinction is drawn in `NOTICE`, `THIRD_PARTY_NOTICES.md`, `docs/LICENSING.md` and the in-app list.

### Training data

Upstream states that the acoustic model was trained on OpenSLR 54 (CC BY-SA 4.0), FLEURS (CC BY 4.0) and
IndicVoices (CC BY 4.0), and that the datasets are not included in the model files. Whether the share-alike
term of OpenSLR 54 puts any obligation on the weights is examined in
[`docs/research/SHROTA_TRAINING_DATA_LICENCES.md`](../research/SHROTA_TRAINING_DATA_LICENCES.md). In short:
it is not settled, upstream's relicensing does not settle it, and Akshar's way of distributing the files
(unchanged, as a separate file, with credit to the model's author and to the three datasets) meets the
conditions in either reading. The three datasets are credited in `THIRD_PARTY_NOTICES.md`.

## What the licence now allows (nothing of this is started)

The earlier licence forbade redistributing changed weights. CC BY 4.0 allows it, with credit and a statement
of what was changed. This opens the following, none of which is being done for this release:

| Possibility | What it would be | What it would need first |
| --- | --- | --- |
| Acoustic fine-tuning | Further training of the weights on Nepali speech, for example speech recorded in Nepal, numbers, names and place names | Speech data whose licence and consent allow it; a held-out test that the training never saw; the answer to the training-data question above for the new data as well |
| Model optimisation | Graph changes that keep the output the same or nearly so (operator fusion, a different export) | Measurements on a phone of accuracy, latency and memory against the present file |
| Other quantisation | A smaller or faster file than the INT8 one (for example mixed precision), or a float file for devices where it is faster | The same measurements; upstream's own files as the reference |
| Akshar-specific models | Redistributing a changed model inside the APK or as a separate file | A model card of its own; the credit line with the real change in place of "Changes: none"; new checksums in the record |

Rules that would apply to any of them:

- The credit stays and the change is named, for example "Changes: fine-tuned on ...; quantised to ...". The
  record field `changes` and the `changes` of each file carry it, and the credit line is written from them.
- A changed file gets a new name or version so that it cannot be taken for upstream's file.
- The share-alike question is looked at again for every dataset added.
- The owner's decision of 2026-12-25 stands until the owner changes it: the weights stay byte-identical to
  upstream for this release, and no fine-tuning is started.

## Cost and open decisions

1. **APK size.** The model adds about 31.1 MB to every Offline Complete and Full APK (it is stored uncompressed, and
   INT8 weights compress poorly anyway) on top of the ONNX Runtime libraries. The size of a built
   APK is NOT_MEASURED; see `benchmarks/reports/shrota-android-evaluation.md`.
2. **Repository size.** The 31 MB model is committed to git as an ordinary binary file. Every model
   update adds another copy to the history.
3. **Google Play.** The Play bundle is built from the Offline Complete Edition
   (`.github/workflows/play-aab.yml`, `edition=voice`), so Play users get on-device voice typing.
   This adds `RECORD_AUDIO` to the Play build: the store listing, the Data safety form, and the
   permission declaration in Play Console have to be updated by the owner before that bundle is
   uploaded. The workflow can still build the Strict Offline bundle (`edition=offline`).
4. **Official F-Droid.** The earlier model licence was not an open-source licence, which ruled the Offline
   Voice and Full Editions out. CC BY 4.0 removes that obstacle. Whether a bundled model file is accepted there is
   a separate question that has not been asked. Nothing has been submitted. The self-hosted repository
   carries only the Strict Offline Edition and is unaffected.
5. **Language model.** Upstream's 29.6 MB 3-gram model gives about 1 to 2 WER points. Not
   implemented.
