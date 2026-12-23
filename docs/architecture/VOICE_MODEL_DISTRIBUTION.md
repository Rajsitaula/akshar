# Voice model distribution

The Shrota Tiny v9 model ships inside the Offline Voice and Full Edition APKs. There is nothing to
download or import: voice typing works as soon as one of them is installed and the microphone
permission is granted. An earlier draft of this feature asked users to download and import the model themselves;
that was dropped because it is too difficult for many Nepali users.

## Bundled files

`app/src/shrota/assets/voice/shrota/` holds five files taken unmodified from
<https://github.com/NikitHamal/asr> at commit `53151b0284a223083e7c70c63807cb37c5250645`:

| Role | File | Bytes | SHA-256 |
| --- | --- | --- | --- |
| Model | `model.int8.onnx` | 31,131,292 | `5f19f9a840ef3befa2654d43e9e05293b8696272d2f17a17e36344a403acf201` |
| Tokenizer | `tokenizer.json` | 7,774 | `7315937d74e8b56b093c341907a2280f6088a7028d364d28365430b6e58b15de` |
| CMVN | `cmvn.json` | 3,235 | `3f012f6f932cdd9c3c4a259e239ae7002c4584d0352e7924656d4454c572e04c` |
| Word-boundary rules (MIT) | `boundary-rules.v1.json` | 145,921 | `b7b3fb417eb064d38f1cdb62b755d9f547faace429a67a5ad18a1ee9c38abd7e` |
| Model license | `LICENSE-MODELS.md` | 2,042 | `6d3224bf3120abf782dffa789b7f6e36acf7776cddb991d73af520aeeb54edab` |

`ShrotaModelPack` lists the first three with their digests and sizes. The Strict Offline Edition
has no `voice/` assets at all.

## Integrity

- `tools/sbom/validate_compliance.py` fails if any of the five source files differs from its pinned
  SHA-256, if an Offline Voice or Full APK is missing one or carries different bytes, or if a Strict Offline APK
  contains anything under `assets/voice/`.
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

## License and permission

The model files are not open source. They are under the Shrota Model License 1.0, which allows
shipping the unmodified files with an application and requires a visible "Powered by Shrota" credit
with a link and the license file alongside the model. Akshar does all three. The project owner
also has Nikit Hamal's permission to use and optimize Shrota ASR for Project Akshar, which goes
beyond the written license. Akshar currently ships the files byte for byte as published; no
modified weights are distributed. If modified weights are shipped later, a short written note of
that permission should be kept with the project records, because the written license on its own
forbids redistributing modified weights.

## Attribution

The voice panel shows "Powered by Shrota ASR · Nikit Hamal". The same attribution is in `NOTICE`,
`THIRD_PARTY_NOTICES.md`, the in-app third-party licenses list (`shrota-asr` and
`shrota-tiny-v9-model`, the latter with the full license text), and `docs/ASSET_PROVENANCE.json`.

## Cost and open decisions

1. **APK size.** The model adds about 31.1 MB to every Offline Voice and Full APK (it is stored uncompressed, and
   INT8 weights compress poorly anyway) on top of the ONNX Runtime libraries. The size of a built
   APK is NOT_MEASURED; see `benchmarks/reports/shrota-android-evaluation.md`.
2. **Repository size.** The 31 MB model is committed to git as an ordinary binary file. Every model
   update adds another copy to the history.
3. **Google Play.** The Play bundle is built from the Offline Voice Edition
   (`.github/workflows/play-aab.yml`, `edition=voice`), so Play users get on-device voice typing.
   This adds `RECORD_AUDIO` to the Play build: the store listing, the Data safety form, and the
   permission declaration in Play Console have to be updated by the owner before that bundle is
   uploaded. The workflow can still build the Strict Offline bundle (`edition=offline`).
4. **Official F-Droid.** The model license is not an open-source license, so the Offline Voice and Full Editions
   are not eligible for the official F-Droid repository as it stands. Nothing has been submitted. The
   self-hosted repository carries only the Strict Offline Edition and is unaffected.
5. **Language model.** Upstream's 29.6 MB 3-gram model gives about 1 to 2 WER points. Not
   implemented.
