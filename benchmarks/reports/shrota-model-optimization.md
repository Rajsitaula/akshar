# Shrota model and pipeline optimization notes

Date: 2026-12-23. All timings: Raspberry Pi 5 (Cortex-A76, Linux arm64). Not Android.

## Model: left exactly as published

The upstream model is already dynamically quantized to INT8 (115 `MatMulInteger` and 115
`DynamicQuantizeLinear` nodes, opset 17, 31.1 MB for 27.65M parameters). It was not re-quantized,
pruned, distilled, or converted:

- Quantizing an already quantized graph again cannot shrink it further and can only cost accuracy.
- When this was measured, the written Shrota Model License forbade redistributing modified or
  converted weights. The owner has the author's permission to optimize the model for Akshar, but no
  measured gain justifies a modified file yet, so the bundled model is the upstream file.
  (Update 2026-12-25: upstream relicensed the model files to CC BY 4.0 on 2026-12-23, which allows
  redistributing changed weights with credit and a statement of the change. The owner's decision is
  unchanged: the weights stay as upstream publishes them for this release. See
  `docs/architecture/VOICE_MODEL_DISTRIBUTION.md`.)
- Loading the upstream bytes unchanged is what makes SHA-256 pinning meaningful.

## Variant comparison

Streaming graphs, greedy, ONNX Runtime 1.32 (Python), 1 thread, 9 sample clips, 66 words.

| Variant | WER | RTF | Verdict |
| --- | --- | --- | --- |
| Tiny v9 (`model_tiny_v8`) | 42.4% | 0.099 | default |
| Tiny v8.5 (`model_tiny_v85`) | 47.0% | 0.091 | worse |
| Swara v1.1 (`model_swara`) | 43.9% | 0.105 | no gain, extra 5.5 MB rescorer, not named in the model license |

The offline graph of Tiny v9 scores 28.8% raw and 24.2% with boundary rules on the same clips, so
the offline graph is what Akshar ships support for.

## Decoding

| Decoder | Status | Evidence |
| --- | --- | --- |
| Greedy CTC | shipped | reproduces upstream's greedy transcripts |
| Greedy + boundary rules | shipped | 28.8% to 24.2% WER on the sample clips at no measurable cost |
| Beam search | not implemented | no gain without a language model |
| Beam search + upstream 3-gram LM (29.6 MB) | not implemented, not benchmarked in Akshar | upstream reports about 1 to 2 points absolute |
| Akshar-assisted decoding (lexicon biasing) | not implemented | would need careful work to respect incognito and learning rules |

## Runtime comparison

10.26 s clip (`test_fleurs_02`), offline graph, 1 thread unless noted.

| Runtime | Inference time | RTF | Load | Parity with ONNX Runtime |
| --- | --- | --- | --- | --- |
| ONNX Runtime 1.32 (Python) | about 0.34 s | 0.033 (all clips) | 0.6 s | reference |
| ONNX Runtime 1.22 (Java, as shipped) | about 0.27 s | 0.027 (all clips) | 1.0 s | same transcripts |
| ONNX Runtime 1.22 (Java), 2 threads | about 0.18 s | 0.017 (all clips) | 1.0 s | same transcripts |
| tract 0.21.21 (Rust) | 1.25 s | 0.122 | 5.3 s, repeated for every input length | 2 of 257 frames differ, max abs diff 9.9 |

The per-clip ONNX Runtime times are derived from the all-clip real-time factors; tract was timed on
this clip directly.

## Where the time goes now

With 2 threads, inference costs RTF 0.017 and Kotlin feature extraction 0.018. Possible next steps,
in order of value:

1. Replace the direct 400-point DFT with a mixed-radix FFT (feature cost down several times).
2. Build ONNX Runtime from source with only the operators this model uses (runtime size from
   about 6.6 MB to roughly 2 MB per ABI). Needs an NDK build job in CI.
3. Decode previews on a shorter trailing window once segments are long.

None of these is needed for correctness, and none should be done before the feature has been
measured on real phones.
