# Voice model distribution

The Shrota Tiny v9 model is an optional pack. It is not in the repository, not in any APK, and the
app cannot download it. This document describes the pack, how it is installed, and what the owner
can decide later.

## The pack

`ShrotaModelPack` pins one pack, `shrota-tiny-v9` version 1, taken unmodified from
<https://github.com/NikitHamal/asr> at commit `53151b0284a223083e7c70c63807cb37c5250645`:

| Role | File | Bytes | SHA-256 |
| --- | --- | --- | --- |
| Model | `model.int8.onnx` | 31,131,292 | `5f19f9a840ef3befa2654d43e9e05293b8696272d2f17a17e36344a403acf201` |
| Tokenizer | `tokenizer.json` | 7,774 | `7315937d74e8b56b093c341907a2280f6088a7028d364d28365430b6e58b15de` |
| CMVN | `cmvn.json` | 3,235 | `3f012f6f932cdd9c3c4a259e239ae7002c4584d0352e7924656d4454c572e04c` |

The digests are compiled into the app. A different or newer model needs a new app release that
changes this manifest; that is how packs are versioned and updated. There is no remote manifest,
no auto-download, and no auto-update.

The pack contains data only. Akshar never downloads or loads native code from outside the APK: the
inference runtime is the ONNX Runtime library that ships inside the Full APK.

## Installing

1. In the voice panel, the user taps "Get voice model". This opens `ShrotaModelActivity`.
2. "Open download page" hands
   `https://huggingface.co/NikitHamal/shrota-tiny-v9/tree/main` to the user's browser. Akshar
   itself has no `INTERNET` permission.
3. The user downloads the three files, then taps "Import files" and selects them in the system
   file picker (Storage Access Framework, no storage permission needed).
4. `ShrotaModelStore.importFrom` copies each selected source into app-private storage while
   hashing it and keeps it only if its size and SHA-256 match a pinned entry. Files are identified
   by content, never by name. A zip archive containing the files is also accepted; archive entry
   names are ignored, entries are capped at 64 MiB and 64 entries, and nothing is ever written to
   a path taken from the archive.
5. Accepted files wait in an `incoming` directory, so the three files can be imported in one go or
   one at a time. When all three are present the directory is renamed into place in one step.
6. Before every model load the installed pack is verified again by full SHA-256. A damaged pack is
   reported as missing and has to be imported again.

Storage is `noBackupFilesDir/voice/shrota-tiny-v9/`. It is excluded from Android backups and
removed by "Delete model" or by uninstalling the app. A failed or cancelled import never touches
an installed pack.

## Attribution

The model screen and the voice panel show "Powered by Shrota ASR · Nikit Hamal". The model screen
links to the upstream project and to the Shrota Model License. The same attribution is in
`NOTICE`, `THIRD_PARTY_NOTICES.md`, the in-app third-party licenses list (`shrota-asr`), and
`docs/ASSET_PROVENANCE.json`.

## Decisions left to the owner

1. **A single pack file.** The model license allows redistributing the unmodified files with
   credit and the license text. Publishing one `shrota-tiny-v9.zip` (the three files plus
   `LICENSE-MODELS.md`) as a GitHub release asset would turn three downloads into one. The importer
   already accepts such an archive. Nothing has been published.
2. **In-app download.** Adding `INTERNET` to the Full Edition would allow a one-tap download with
   the same SHA-256 verification. It would also end the guarantee that no Akshar edition can open a
   network connection, and it changes the privacy policy, the store listing, and the compliance
   checks. Not done and not recommended without an explicit decision.
3. **A microphone-without-network variant** already exists in effect: the Full Edition has
   `RECORD_AUDIO` and no `INTERNET`.
4. **Official F-Droid.** The model license is not an open-source license. The model is optional and
   user-supplied. Whether that satisfies F-Droid's inclusion policy has not been checked with
   F-Droid, and nothing has been submitted. The
   self-hosted repository carries only the Strict Offline Edition and is unaffected.
5. **Language model pack.** Upstream's 29.6 MB 3-gram model gives about 1 to 2 WER points. Not
   implemented.
