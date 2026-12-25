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
- onnx
- int8
- consica-labs
---

# Transliteration LM

Romanized Nepali to Devanagari transliteration models by [Consica Labs](https://ai.consicalabs.com/models/transliteration).

## Included Profiles
- `v8_compact/` — **Default** 3-teacher distilled zero-leakage INT8 ONNX model (6.6 MB) + sentence-context scorer (`ctx.int8.onnx`) + updated Nepali/Hindi lexicons (`direct_ne.tsv`, `lex_ne.tsv`, `lex_hi.tsv`, `subword_lm.tsv`)
- `v8_pro/` — Declarative ensemble combining `v8_compact` (0.75) + `v6_pro` (0.25)
- `v7_ultra_tiny/` — Ultra-compact selective-INT8 ONNX pair (3.3 MB)
- `v6_pro/`, `v5_pro/`, `v5_tiny/`, `a4kd/`, `m2/` — Previous releases kept for compatibility and blind comparison

## Usage
Load directly in the browser with ONNX Runtime Web via `https://huggingface.co/NikitHamal/transliteration-lm/resolve/main/`.

## Links
- Live Playground: https://ai.consicalabs.com/playground/?model=translit
- Source Repository: https://github.com/NikitHamal/transliteration
