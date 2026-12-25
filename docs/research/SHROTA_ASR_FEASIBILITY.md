# Shrota ASR feasibility and runtime decision

Status: implemented on `feat/shrota-nepali-voice-typing` (experimental, Full Edition only).
Date: 2026-12-23.

> **Update 2026-12-25.** This document describes the licence as it stood at the commit audited. On
> 2026-12-23 upstream relicensed the model files to CC BY 4.0 for all copies, and Akshar's notices
> follow that since 2026-12-25. Section 3 and the "Model license" row below are kept as the record
> of the decisions taken then; the present state is in
> `docs/architecture/VOICE_MODEL_DISTRIBUTION.md` and `docs/ASSET_PROVENANCE.json`.

This document records what was found in the upstream Shrota ASR project, what was measured, and
why each technical decision was taken. Every number names the machine it was measured on. Nothing
here is an Android measurement; those are tracked in
`benchmarks/reports/shrota-android-evaluation.md`.

## 1. Upstream

| Item | Value |
| --- | --- |
| Repository | <https://github.com/NikitHamal/asr> (Nikit Hamal) |
| Commit audited | `53151b0284a223083e7c70c63807cb37c5250645` |
| Code license | MIT |
| Model license | At this commit: Shrota Model License 1.0 (`LICENSE-MODELS.md`), not an open-source license. Since 2026-12-23: CC BY 4.0 |
| Authorization | The project owner reports having Nikit Hamal's permission to use and optimize Shrota ASR for Project Akshar. Akshar still stays inside the written model license (see section 3). |
| Architecture | 14-layer Conformer-CTC, d_model 288, 4 heads, 27.65M parameters, 512-piece tokenizer |
| Format | INT8 ONNX, opset 17 |
| Default model | "Shrota Tiny v9" (`model_tiny_v8/`) |

Upstream ships two graphs per model: an offline graph (`model.int8.onnx`, whole utterance in, log
probabilities out) and a stateful streaming graph (`model.stream.int8.onnx`, 320 ms chunks with
attention and convolution caches). Its web app uses the streaming graph only for a live preview and
re-decodes with the offline graph for the final text. It also has a "sliding window" mode that
re-decodes the active window with the offline graph.

Pinned artifacts (SHA-256):

| File | Bytes | SHA-256 |
| --- | --- | --- |
| `model_tiny_v8/model.int8.onnx` | 31,131,292 | `5f19f9a840ef3befa2654d43e9e05293b8696272d2f17a17e36344a403acf201` |
| `model_tiny_v8/tokenizer.json` | 7,774 | `7315937d74e8b56b093c341907a2280f6088a7028d364d28365430b6e58b15de` |
| `model_tiny_v8/cmvn.json` | 3,235 | `3f012f6f932cdd9c3c4a259e239ae7002c4584d0352e7924656d4454c572e04c` |
| `model_tiny_v8/model.stream.int8.onnx` (not used) | 30,987,538 | `577a757f7f1494ff396693cb10510aa68a1e0a31bdd3f7f95388eef5cfbb23ff` |
| `model_tiny_v8/lm.bin.gz` (not used) | about 29.6 MB | `badd22e49f73cf29394c948e0ce9e260b278dec021d5481b0379d0da244ca19b` |
| `data/boundary-rules.v1.json` (bundled, MIT) | 145,921 | `b7b3fb417eb064d38f1cdb62b755d9f547faace429a67a5ad18a1ee9c38abd7e` |

The offline model published at `huggingface.co/NikitHamal/shrota-tiny-v9` has the same SHA-256 as
the file in the repository (checked through the `x-linked-etag` header on 2026-12-23).

## 2. Pipeline that had to be reproduced

1. 16 kHz mono PCM, 240 zero samples of left context.
2. 25 ms periodic Hann window, 10 ms hop, 400-point power spectrum.
3. 80 area-normalized triangular mel filters, 20 to 7600 Hz, HTK mel scale.
4. `log(max(x, 1e-10))`, then global CMVN from `cmvn.json`.
5. Conformer-CTC forward pass.
6. Greedy CTC decoding, then a deterministic word-boundary post-processor that only moves spaces.

Akshar's Kotlin port of steps 1 to 4 matches a numpy reference to within 4.8e-7 (maximum absolute
difference over 1,026 frames of a 10 s clip). Steps 5 and 6 reproduce upstream's recorded greedy
transcripts on its sample clips.

## 3. Licensing consequences

(As decided on 2026-12-23 under the Shrota Model License 1.0; see the update note at the top.)

The model license allows shipping the unmodified model files and commercial use, requires a
"Powered by Shrota" credit with a link and the license file when redistributing, and forbids
redistributing modified, converted, fine-tuned, or distilled weights. Decisions that follow:

- The unmodified model files are bundled in the Full Edition APK together with `LICENSE-MODELS.md`
  and an in-app credit, which is what the license asks for. They are committed to this repository
  under `app/src/shrota/assets/voice/shrota/`. An earlier draft kept them out of the APK and asked
  users to import them; the owner rejected that as too hard for most users.
- The owner also has the author's permission to use and optimize Shrota ASR for Project Akshar.
  Akshar still ships the upstream files byte for byte and pins them by SHA-256.
- No re-quantization, pruning, or format conversion is shipped. The model is already INT8.
- `data/boundary-rules.v1.json` lives in the MIT-licensed repository and is not listed in the model
  license. It is bundled unmodified in the Full Edition with attribution. Open question for the
  owner: its header says it was derived from statistics of the Shrota language model, so it is
  worth one explicit confirmation from the author that MIT covers it.
- Because the model license is not an open-source license, the Full Edition with the bundled model
  is not eligible for the official F-Droid repository as it stands. The Strict Offline Edition (the
  only edition in the self-hosted F-Droid repository) contains none of this. Nothing has been
  submitted.

## 4. Decisions

### 4.1 Offline graph with segmenting, not the streaming graph

Measured on a Raspberry Pi 5 (Cortex-A76, 4 cores, Linux arm64), 9 upstream sample clips, 66
reference words. This sample is far too small to rank models finely; it is enough to see large
gaps.

| Path | Runtime | WER | Notes |
| --- | --- | --- | --- |
| Streaming graph, greedy | ONNX Runtime 1.32 (Python), 1 thread | 42.4% | chunk p95 35.9 ms, RTF 0.099, loses trailing words |
| Offline graph, greedy, raw | ONNX Runtime 1.32 (Python), 1 thread | 30.3% | RTF 0.033 |
| Offline graph, greedy, raw | ONNX Runtime 1.22 (Kotlin on JVM), 2 threads | 28.8% | |
| Offline graph, greedy + boundary rules | ONNX Runtime 1.22 (Kotlin on JVM), 2 threads | 24.2% | |
| Akshar live path (segmented, previews) | ONNX Runtime 1.22 (Kotlin on JVM), 2 threads | 24.2% | same text as offline on these clips |
| Upstream recorded greedy + boundary | upstream's own run | 25.8% | from `samples/samples.json` |

The offline graph is clearly more accurate, needs one file instead of two, and is fast enough that
re-decoding the current segment for a preview is cheap (section 4.4). Other variants: Tiny v8.5
streaming scored 47.0% and Swara streaming 43.9% on the same clips, so Tiny v9 stays the default.

### 4.2 Lexicon-aware decoding, no language model pack

Upstream reports that beam search with its 3-gram language model improves WER by about 1 to 2
points absolute (for example 20.84% to 19.89% on SLR54). The language model is another 29.6 MB
and was not benchmarked inside Akshar; it stays out of scope.

The first release decoded greedily. Since 2026-12-24 Akshar decodes with a small CTC prefix beam
search (`ShrotaLexiconDecoder`: 8 beams, 5 tokens per frame) that gives a small bonus per
character to words the keyboard's own lexicon or morphology engine knows and a penalty to
impossible Devanagari sequences. It uses data the keyboard has already loaded, adds no file and
no language model, and costs under 1% of inference time. Measured on a Raspberry Pi 5 (desktop
JVM, not Android) on the held-out FLEURS Nepali test split (726 clips, in the model's training
data, so optimistic): WER 34.49% to 32.68% for whole clips; malformed sequences 118 to 1. Weights
were chosen on the dev split only. Details: `benchmarks/reports/shrota-asr-accuracy.md`.

### 4.3 Runtime: ONNX Runtime for Android, Full flavor only

| Candidate | Result |
| --- | --- |
| **ONNX Runtime 1.22.0** (`com.microsoft.onnxruntime:onnxruntime-android`, MIT) | **Chosen.** It is the runtime the model was exported for, the fastest candidate, 16 KB page aligned, and it loads the unmodified model. |
| tract 0.21.21 (pure Rust, would live in the existing JNI library) | Rejected. Needed three in-memory graph patches to load the model (empty optional `Pad` inputs, a `Range` type bug, concrete shapes). On the Pi 5 it ran at RTF 0.12 to 0.13 (about 4x to 7x slower than ONNX Runtime), re-optimized for 5.3 s on every new input length, and diverged numerically (2 of 257 frames changed their best token on a 10 s clip). The test binary was 11.0 MB, so it would not have been smaller either. |
| Custom reduced-operator ONNX Runtime build | Not done. It could cut the runtime to roughly 2 MB per ABI but needs a from-source NDK build in CI. Recommended follow-up if APK size becomes the priority. |
| sherpa-onnx | Not adopted. It wraps the same ONNX Runtime plus its own feature and decoding code, which Akshar now has in about 600 lines of tested Kotlin. |
| WebView, custom inference engine | Excluded by the requirements. |

Size, read from the published AAR (not from a built Akshar APK):

| ABI | `libonnxruntime.so` | Deflated |
| --- | --- | --- |
| arm64-v8a | 18.2 MB | 6.6 MB |
| armeabi-v7a | 13.2 MB | 6.0 MB |
| x86 / x86_64 (excluded by default) | 21.5 / 21.9 MB | 7.8 / 7.8 MB |

The Full flavor stores native libraries compressed and ships the runtime for ARM only, so the
expected growth of the universal Full APK is about 12.6 MB, or about 6.6 MB for an arm64-only
split, for the runtime alone. The bundled model adds another 31.1 MB, stored uncompressed so it can
be memory-mapped, which brings the expected growth to about 44 MB (universal) or 38 MB (arm64
split). This is far above the 5 MB target and is the main cost of this feature; the owner accepted
it so that voice typing works without any download. The Strict Offline Edition does not grow at
all.

### 4.4 Performance on the development machine

Raspberry Pi 5, Kotlin pipeline on JVM 17, ONNX Runtime 1.22.0, 47 s of audio (nine upstream
clips), commit `5b52f295`. These are not Android numbers.

| Threads | Inference RTF | Preview decode p50 / p95 | Finalize decode p50 / p95 | Cold model load |
| --- | --- | --- | --- | --- |
| 1 | 0.028 | 87 / 232 ms | 89 / 325 ms | 1.0 s |
| 2 (app default) | 0.020 | 64 / 188 ms | 64 / 226 ms | 1.1 s |
| 4 | 0.017 | 55 / 160 ms | 56 / 201 ms | 1.0 s |

Segments may now be up to 20 s long (12 s before). On FLEURS test (726 clips, same machine) the
finalize decode was p50 399 ms and p95 915 ms; the total offline real-time factor was 0.045
(features 0.018, inference 0.026, decoder 0.0002).

Feature extraction costs RTF 0.018 in Kotlin, about the same as inference. It uses a direct
400-point DFT; a mixed-radix FFT would cut it several times and is a cheap future optimization.

### 4.5 No INTERNET permission

Neither Akshar edition declares `INTERNET`, and this feature does not add it. The model is
bundled in the Full Edition APK, so no download is needed and the "Full Edition has no internet
permission" guarantee stays intact. See `docs/architecture/VOICE_MODEL_DISTRIBUTION.md`.

## 5. What is not known yet

All Android metrics (latency on real phones, memory, battery, thermals, microphone behavior across
vendors, the time `AudioRecord` needs to deliver its first sample) are NOT_MEASURED. Accuracy on
real dictation, accents, and noisy rooms is NOT_MEASURED; the 9 clips and FLEURS are read speech
from public sets, and FLEURS is in the model's training data. The noise results in
`benchmarks/reports/shrota-asr-accuracy.md` use synthetic white noise only.
