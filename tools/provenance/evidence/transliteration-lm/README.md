# Evidence: licence and checksums of the TransliterationLM model files

Kept so that the statements in `model_record` of the group `transliteration-lm-v8-compact` in
`docs/ASSET_PROVENANCE.json` can be checked without the network. `python3 tools/provenance/translit_model.py
--check` verifies the three files it names by SHA-256 and compares the bundled files with the listing.
Retrieved on 2026-12-25 from the public model repository, without an account.

| File | What it is | Source |
| --- | --- | --- |
| `huggingface-model-info.json` | File listing of the model repository at the pinned revision: size of every file, SHA-256 of every LFS file, git blob id of every other file, and the licence tag of the model card | The public API of <https://huggingface.co/NikitHamal/transliteration-lm> at revision `ac9a8b83b795b9c981a8db4250cb46d893c03b25` |
| `huggingface-commits.json` | Commit list of the model repository up to that revision | The same API |
| `MODEL_CARD.md` | The model card (`README.md`) at that revision; it declares `license: mit` | The model repository |
| `SHA256SUMS.upstream.txt` | Upstream's own checksum list (`SHA256SUMS.txt`) at that revision | The model repository |

The licence text in force is not copied here: it is the bundled file
`app/src/neuralModel/assets/ime/translit/tlm-v8-compact/LICENSE`, byte-identical to `LICENSE` of the model
repository at the pinned revision (git blob id in the record).

What the files show, and what they do not:

- The two ONNX files of `v8_compact/` have the SHA-256 that the LFS metadata of the listing states, and
  `vocab.json`, `config.json` and `LICENSE` have the git blob ids of the listing.
- Upstream's checksum list does **not** name these files. For `v8_compact/` it lists the GGUF conversion only,
  which Akshar does not bundle. The checksums in the record are therefore Akshar's own, taken from the listing
  and from the downloaded bytes. The check fails if a later copy of the list starts to name a bundled file, so
  that the two are then compared and the statement is rewritten.
- The model card and the repositories do not say what the weights were trained on. The record states this as
  "not stated by upstream (not verified)", and every notice derived from it says the same.

To download the five files again from the pinned revision and compare them with the record:
`python3 tools/provenance/translit_model.py --fetch <empty folder>`.
