# Parity check of the app's neural transliteration path

`ProductionParity.kt` answers one question: does the code that the keyboard ships give the candidates
that the model's own author's code gives?

It loads the bundled model the way the keyboard does (`NeuralModelFiles.lookUp` with the pinned sizes
and SHA-256 values, then `NeuralRuntimePlatform.open`, which builds the production `OrtSeq2SeqRuntime`),
decodes with the shared core (`NeuralSeq2SeqModel`), and compares every answer with a reference file
written by the unmodified upstream JavaScript class:

- the source ids of each Romanized word;
- the log-probabilities of the first decoder step;
- the beam candidates (width 5 and 10) and their scores;
- teacher-forced scores, in the decoder batches the reference recorded. The int8 models give slightly
  different scores when the same spelling is scored in a different batch, so a comparison that ignores
  the batch proves nothing.

It also times encoding and beam search per word, which is the desktop measurement of the production
runtime class. Those numbers are a desktop measurement and say nothing certain about a phone.

## Why it is not a Gradle test

The Android ONNX Runtime artifact has no desktop native library, so a JVM unit test of the app cannot
load a model. The check is compiled by hand against the desktop ONNX Runtime jar of the same version
(1.22.0). It needs on the class path:

- the compiled core (`core/nepali-linguistics`);
- the compiled app package `ime/nlp/nepali/neural` with the source set `app/src/neuralOrt/kotlin`;
- `kotlinx-serialization-json` and the desktop `onnxruntime` jar.

```text
ProductionParity <model dir> <reference vectors.jsonl | inputs.txt> <out dir>
                 [--threads N] [--unpinned] [--label TEXT]
```

- `<model dir>`: `app/src/neuralModel/assets/ime/translit/tlm-v8-compact` for the bundled model.
- `--unpinned` reads another profile's files without the pinned checksums, to time profiles that are
  not bundled. The production loader is skipped; the production runtime class is not.
- A reference that is a plain list of Romanized words (one a line, `#` starts a comment line) gives
  timings only.

It writes `production.jsonl` (the candidates) and `summary.json` (the comparison and the timings) and
exits with a failure when a source id list or a width-5 candidate list differs from the reference.

## The reference

The reference vectors are produced by the transliteration parity study outside this repository, from
upstream's unmodified `tlm.js` and the same pinned model files. They are not committed here: they are
derived from upstream's code and are a research record, not a part of the app. The measured result of
a run and the exact reference used are written in
[`docs/architecture/NEURAL_TRANSLITERATION_RUNTIME.md`](../../docs/architecture/NEURAL_TRANSLITERATION_RUNTIME.md).
