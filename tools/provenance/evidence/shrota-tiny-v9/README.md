# Evidence: licence of the Shrota Tiny v9 model files

Kept so that the statements in `model_record` of `docs/ASSET_PROVENANCE.json` can be checked without the
network. `python3 tools/provenance/voice_model.py --check` verifies the two files it names by SHA-256.
Retrieved on 2026-12-25 from the public repositories, without an account.

| File | What it is | Source |
| --- | --- | --- |
| `SHA256SUMS.txt` | Upstream's own checksum list of the model repository | <https://huggingface.co/NikitHamal/shrota-tiny-v9> at revision `2aedf7a838cb6a9c8d33944a6df924af78ae92b4` |
| `LICENSE-MODELS.previous.md` | The licence notice the model files had until 2026-12-23 (Shrota Model License 1.0). History only: it no longer applies | <https://github.com/NikitHamal/asr> at commit `53151b0284a223083e7c70c63807cb37c5250645`, file `LICENSE-MODELS.md` |
| `huggingface-revisions.json` | File listings of the model repository at the first publication, at the relicensing commit, at the commit that set the licence tag of the model card, and at the revision checked; with the commit list | The public API of the model repository |

The notice in force is not copied here: it is the bundled file
`app/src/shrota/assets/voice/shrota/LICENSE-MODELS.md`.

What the listings show: `model.int8.onnx` has the same SHA-256, and `tokenizer.json` and `cmvn.json` the same
git blob id, at all four revisions. The relicensing changed the notice and the model card, not the model.
