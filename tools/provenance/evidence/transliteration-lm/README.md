# Evidence: licence and checksums of the TransliterationLM model files

Kept so that the statements in `model_record` of the group `transliteration-lm-v11` in
`docs/ASSET_PROVENANCE.json` can be checked without the network. `python3 tools/provenance/translit_model.py
--check` verifies the three files it names by SHA-256 and compares the bundled files with the listing.
Retrieved on 2027-01-02 from the public model repository, without an account.

| File | What it is | Source |
| --- | --- | --- |
| `huggingface-model-info.json` | File listing of the model repository at the pinned revision: size of every file, SHA-256 of every LFS file, git blob id of every other file, and the licence tag of the model card | The public API of <https://huggingface.co/NikitHamal/transliteration-lm> at revision `1bf1b137b6524d692fb4fc68e189fd3aa93b995a` |
| `huggingface-commits.json` | Commit list of the model repository up to that revision | The same API |
| `MODEL_CARD.md` | The model card (`README.md`) at that revision; it declares `license: mit` | The model repository |
| `SHA256SUMS.upstream.txt` | Upstream's own checksum list (`SHA256SUMS.txt`) at that revision | The model repository |

The licence text in force is not copied here: it is the bundled file
`app/src/neuralModel/assets/ime/translit/tlm-v11/LICENSE`, byte-identical to `LICENSE` of the model
repository at the pinned revision (git blob id in the record).

What the files show, and what they do not:

- The two ONNX files of `standard/` have the SHA-256 that the LFS metadata of the listing states, and
  `vocab.json`, `config.json` and `LICENSE` have the git blob ids of the listing.
- Upstream's checksum list names the four files of `standard/`, and its values equal the ones in the record;
  the check compares them. It does not name `LICENSE`, whose SHA-256 is Akshar's own, computed over the
  downloaded bytes. The check fails when the list covers other files than the record says.
- Upstream calls this profile `standard`; `v11` is the author's name for this generation of the weights and
  does not stand in these files.
- The model card and the repositories do not say what the weights were trained on. The record states this as
  "not stated by upstream (not verified)", and every notice derived from it says the same. On
  2027-01-02 the author told the project that no text of the Nepalipi benchmark was used and showed it the
  training scripts of v11, which drop every word of that benchmark from the training pairs. They are not
  public and not kept here; the training was not repeated.

To download the five files again from the pinned revision and compare them with the record:
`python3 tools/provenance/translit_model.py --fetch <empty folder>`.
