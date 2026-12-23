# Shrota voice pipeline benchmark

`ShrotaBench.kt` compiles the exact Kotlin sources the app ships (feature extraction, greedy CTC,
boundary rules, the segmenting recognizer, and the ONNX Runtime wrapper) and runs them on the JVM
with the ONNX Runtime Java API, the same API the Android build uses.

It reports, for a folder of reference clips:

- word error rate for offline greedy decoding, with and without boundary rules, and for the live
  segmented path the keyboard uses (100 ms chunks through `ShrotaRecognizer`);
- real-time factors for feature extraction and inference;
- preview and finalize decode latency (p50 and p95) and cold model load time;
- optional numeric parity of the mel features against a float32 dump from a reference pipeline.

## Running

You need JDK 17 or newer, `kotlinc` 2.x, `curl`, and a local copy of the upstream repository
(<https://github.com/NikitHamal/asr>) for the sample clips. The model files are bundled in this
repository under `app/src/shrota/assets/voice/shrota/` (Shrota Model License 1.0).

```bash
V=app/src/shrota/assets/voice/shrota
benchmarks/shrota/run.sh $V $V/boundary-rules.v1.json <asr>/samples 2
```

The fourth argument is the number of intra-op threads (the app uses 2).

## Reading the numbers

Numbers from this tool describe the machine it ran on. They are desktop or single-board-computer
numbers and must never be reported as Android numbers. Android latency, memory, battery, and
thermal behavior have to be measured on physical devices; see
`benchmarks/reports/shrota-android-evaluation.md` for the protocol and the current results table.
