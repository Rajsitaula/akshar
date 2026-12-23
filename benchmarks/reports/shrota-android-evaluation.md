# Shrota voice typing: Android evaluation

Date: 2026-12-23, branch `feat/shrota-nepali-voice-typing`. Updated 2026-12-24 on `wip/voice-asr`
(commit `5b52f295`) for the capture, segmentation and decoding changes; the accuracy work is in
`benchmarks/reports/shrota-asr-accuracy.md`.

## Summary

No Android device or emulator was available to the development environment, so every Android
metric below is NOT_MEASURED. The only measurements that exist were taken on a Raspberry Pi 5 with
the app's Kotlin pipeline running on a desktop JVM. They show that the pipeline is correct and
give a rough idea of CPU cost on a Cortex-A76 class core. They are not Android results.

## Measured: Raspberry Pi 5 (not Android)

Cortex-A76, 4 cores, Linux arm64, JDK 17, ONNX Runtime 1.22.0 (Java API), model Shrota Tiny v9
offline INT8, 9 upstream sample clips (47.0 s, 66 reference words), commit `5b52f295`. Produced
with `benchmarks/shrota/run.sh`. "Live" is the shipped recognizer with the lexicon decoder.

| Metric | 1 thread | 2 threads (app default) | 4 threads |
| --- | --- | --- | --- |
| WER, offline greedy, raw | 28.8% | 28.8% | 28.8% |
| WER, offline greedy + boundary rules (as on `main`) | 24.2% | 24.2% | 24.2% |
| WER, offline lexicon decoder + boundary rules | 22.7% | 22.7% | 22.7% |
| WER, live segmented path | 22.7% | 22.7% | 22.7% |
| Inference real-time factor | 0.028 | 0.020 | 0.017 |
| Feature extraction real-time factor | not recorded here | 0.018 | not recorded here |
| Live real-time factor including previews | 0.148 | 0.108 | 0.099 |
| Preview decode p50 / p95 | 87 / 232 ms | 64 / 188 ms | 55 / 160 ms |
| Finalize decode p50 / p95 | 89 / 325 ms | 64 / 226 ms | 56 / 201 ms |
| Cold model load | 1.0 s | 1.1 s | 1.0 s |
| Process RSS before load / after load / peak (JVM, not comparable to Android) | 70 / 179 / 301 MB | 70 / 180 / 305 MB | 70 / 180 / 298 MB |

On the FLEURS Nepali test split (726 clips, 8224 s, 13,383 words; in the model's training data,
so optimistic) the same machine gave: live WER 32.71% (`main`: 36.91%), offline real-time factor
0.045 in total, finalize p95 915 ms for segments of up to 20 s, peak RSS 364 MB.

Feature parity with the numpy reference: maximum absolute difference 4.8e-7 over 1,026 frames.

The 66-word sample is too small for the WER figures to be more than a sanity check. Upstream
reports greedy WER of 20.84% (SLR54), 33.65% (FLEURS), 34.35% (Common Voice 17), and 35.9%
(IndicVoices) for the same model; those are upstream's numbers, not reproduced here.

## Android: NOT_MEASURED

| Metric | Low-end phone | Mid-range phone | Flagship | Emulator |
| --- | --- | --- | --- | --- |
| Builds and installs (Full) | NOT_MEASURED | NOT_MEASURED | NOT_MEASURED | NOT_MEASURED |
| Microphone capture from the IME works | NOT_MEASURED | NOT_MEASURED | NOT_MEASURED | NOT_MEASURED |
| Tap on Speak to the first captured sample (`AudioRecord` start) | NOT_MEASURED | NOT_MEASURED | NOT_MEASURED | NOT_MEASURED |
| First word kept when speaking at the tap, cold and warm | NOT_MEASURED | NOT_MEASURED | NOT_MEASURED | NOT_MEASURED |
| Cold model load (tap Speak to first text possible) | NOT_MEASURED | NOT_MEASURED | NOT_MEASURED | NOT_MEASURED |
| Input level of quiet and normal speech (`VOICE_RECOGNITION` source) | NOT_MEASURED | NOT_MEASURED | NOT_MEASURED | NOT_MEASURED |
| End of speech found in a noisy room | NOT_MEASURED | NOT_MEASURED | NOT_MEASURED | n/a |
| Preview decode p50 / p95 | NOT_MEASURED | NOT_MEASURED | NOT_MEASURED | NOT_MEASURED |
| Finalize latency after a pause | NOT_MEASURED | NOT_MEASURED | NOT_MEASURED | NOT_MEASURED |
| Peak memory during dictation (PSS) | NOT_MEASURED | NOT_MEASURED | NOT_MEASURED | NOT_MEASURED |
| Memory 60 s after the last dictation (model released after 45 s idle) | NOT_MEASURED | NOT_MEASURED | NOT_MEASURED | NOT_MEASURED |
| Memory right after `onTrimMemory` | NOT_MEASURED | NOT_MEASURED | NOT_MEASURED | NOT_MEASURED |
| Battery per 10 minutes of dictation | NOT_MEASURED | NOT_MEASURED | NOT_MEASURED | NOT_MEASURED |
| Thermal throttling during 5 minutes | NOT_MEASURED | NOT_MEASURED | NOT_MEASURED | NOT_MEASURED |
| Real dictation WER (own voice, quiet / noisy) | NOT_MEASURED | NOT_MEASURED | NOT_MEASURED | n/a |
| Full APK size, universal and arm64 split | NOT_MEASURED (expected about +43.9 MB / +37.9 MB: 12.6 / 6.6 MB of ONNX Runtime from the published AAR, 31.1 MB of uncompressed model, 0.2 MB of other voice files) | | | |
| Strict Offline APK size change | NOT_MEASURED (expected 0) | | | |

## How to fill this in

1. Install the Full debug APK from the CI artifacts of this branch on a physical ARM phone.
2. Open any text field, tap the mic key, allow the microphone, and tap Speak. The model is bundled,
   so nothing has to be downloaded.
3. Size: compare the `full` and `offline` APK sizes in the CI artifacts with the previous release.
4. Latency: record the screen while dictating a 10 word sentence. Measure from the tap on Speak to
   "Listening", and from the end of speech to the text appearing.
   First words: after a fresh start of the keyboard, tap Speak and start talking at the same
   moment; check that the first word is there. Repeat within 45 seconds (model still loaded) and
   after two minutes (model released).
5. Memory: `adb shell dumpsys meminfo org.projectakshar.keyboard` before opening the voice panel,
   during dictation, and 60 seconds after the last dictation. The model is kept for 45 seconds
   after a dictation so that the next one starts at once, then released; the last value should
   return to the first.
6. Idle: with the keyboard open and the voice panel closed, confirm there is no microphone
   indicator at any time, and 60 seconds after the last dictation no model file mapped in
   `adb shell cat /proc/$(pidof org.projectakshar.keyboard)/maps`. The runtime library itself may
   stay mapped once it has been loaded; whether it does is NOT_MEASURED.
7. Battery and thermals: dictate for 10 minutes and read
   `adb shell dumpsys batterystats --charged org.projectakshar.keyboard` and
   `adb shell dumpsys thermalservice`.
8. Safety: check that dictation is refused in a password field, stops when you switch fields or
   apps, and commits nothing after Cancel.
9. Accuracy: read 20 fixed sentences in a quiet room and in a noisy one, also once in a low voice,
   and score them with the scorer in `benchmarks/shrota/ShrotaBenchSupport.kt` (`Scoring`).

An emulator can be used for steps 1 to 3 and 8 only if the app is built with
`-Pakshar.voice.x86=true`; emulator timings say nothing about phones.
