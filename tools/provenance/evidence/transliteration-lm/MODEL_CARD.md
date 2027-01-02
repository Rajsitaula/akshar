---
language:
- ne
- hi
- en
license: mit
tags:
- transliteration
- nepali
- devanagari
- grammar-correction
- gguf
- onnx
- int8
---

# Transliteration LM

On-device Romanized Nepali to Devanagari transliteration models (GGUF Q8_0 and ONNX INT8) and the Byakaran v0.1 Nepali grammar & spelling checker.

## Profiles

- **`standard/`** — Default profile (~6.5 MB, best accuracy). Contains `model.q8_0.gguf`, `encoder.int8.onnx`, `decoder.int8.onnx`, `vocab.json`, and `config.json`.
- **`lite/`** — Fast & light profile (~3.2 MB, smaller and faster). Contains `model.q8_0.gguf`, `encoder.int8.onnx`, `decoder.int8.onnx`, `vocab.json`, and `config.json`.

## Shared Assets

- `ctx.q8_0.gguf`, `ctx.int8.onnx`, `ctx_vocab.txt` — Sentence-context reranker
- `lex_ne.tsv`, `lex_hi.tsv`, `direct_ne.tsv` — Nepali/Hindi lexicons and direct mappings
- `freq_ne.bin` — Nepali spelling frequency table
- `subword_lm.tsv` — Compact bigram language model
- `config.json` — Shared runtime configuration
- `SHA256SUMS.txt` — SHA-256 checksums for all model and data files

## Byakaran Nepali Grammar Checker (`byakaran-v0.1/`)

On-device 62M-parameter Span-Only Encoder Tagger + Local Span Infill Micro-Decoder Nepali grammar and spelling correction model in compact `.byk4` v2 format (`Q4_b128` + `Q8_0` embeddings, ~44.3 MB):

- `byakaran-v0.1/byakaran_v0.1_q4_b128_embq8.byk4` — Quantized Byakaran v0.1 weights (`44,315,456` bytes)
- `byakaran-v0.1/tokenizer.json` — ByteLevel + Unigram 32k tokenizer (`2,551,655` bytes)
- `byakaran-v0.1/manifest.json` — Metadata, checksums, and calibrated gate presets (`balanced`, `max_recall`, `high_prec_95`, `ultra_safe_97`)
- `byakaran-v0.1/SHA256SUMS.txt` — SHA-256 checksums for `byakaran-v0.1/`
- `byakaran-v0.1/README.md` — Model card and preset reference

## Usage

Load directly in the browser or download via:

```
https://huggingface.co/NikitHamal/transliteration-lm/resolve/main/
```

## Links

- Web App: https://nikithamal.github.io/transliteration/
- Byakaran Web App (100% in-browser WASM): https://nikithamal.github.io/transliteration/byakaran.html
- Byakaran Hugging Face Space: https://huggingface.co/spaces/NikitHamal/byakaran
- Source Repository: https://github.com/NikitHamal/transliteration
