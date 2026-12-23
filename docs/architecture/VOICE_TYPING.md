# On-device Nepali voice typing (Shrota)

Status: experimental. Offline Voice and Full Editions. The Strict Offline Edition contains no part
of it.

Akshar's Offline Voice and Full Editions can turn Nepali speech into Unicode Devanagari text entirely on the device,
using the Shrota ASR model by Nikit Hamal (<https://github.com/NikitHamal/asr>). This document
describes how it is built. Why it is built this way is in
`docs/research/SHROTA_ASR_FEASIBILITY.md`; how the model reaches the device is in
`docs/architecture/VOICE_MODEL_DISTRIBUTION.md`.

## Providers

In the Full Edition the voice panel offers two engines for Nepali, chosen explicitly by the user
and stored in the `voice__nepali_provider` preference. The Offline Voice Edition has only the
on-device engine: no engine switch, no English dictation, and no code path to a system recognizer.

| Provider | Engine | Network |
| --- | --- | --- |
| On-device (default) | Shrota Tiny v9 through ONNX Runtime | never |
| System voice | Android `SpeechRecognizer` (existing behavior) | depends on the system service |

Akshar never switches from one to the other by itself. The on-device model is bundled in the
APK, so there is nothing to install; in the Full Edition the user has to pick "System voice" to use the
system service. English dictation always uses the system service because Shrota is a Nepali model.

## Data flow

```
AudioRecord (16 kHz mono, VOICE_RECOGNITION)      src/shrota: ShrotaPlatform
   | 100 ms chunks, bounded queue (5 s)
ShrotaRecognizer                                  main: pure Kotlin, unit tested
   |- energy VAD on 20 ms blocks, adaptive noise floor
   |- ShrotaFeatures: log-mel + CMVN, computed once per frame
   |- ShrotaAcousticModel.logProbs  ------------> src/shrota: ShrotaOrtModel (ONNX Runtime)
   |- ShrotaTokenizer: greedy CTC
   |- ShrotaBoundaryRules: word-boundary post-processing
   v
ShrotaResult.Partial  -> shown in the panel only
ShrotaResult.Final    -> ShrotaVoiceController -> main thread -> editorInstance.commitText
```

### Segmentation

The model is an offline (whole utterance) model, so the recognizer keeps the audio of the segment
being spoken in memory and decodes it as a whole:

- While the user speaks, the segment is re-decoded at most every 800 ms of new audio for a preview.
  Previews are skipped whenever recognition is behind the microphone.
- After 700 ms of silence the segment is decoded one last time and finalized.
- A segment that reaches 12 s without a pause is split at the quietest 20 ms block of its last 4 s.
- Leading silence is trimmed to a 320 ms pre-roll and never reaches the model.
- A segment with less than 160 ms of speech-level energy is dropped without decoding.

Finalized text is never revised. The audio of a finalized segment is overwritten with zeros and
dropped immediately, so the recognizer holds at most 14 s of audio (under 2 MB of samples and
features) no matter how long the user dictates.

### Committing text

Previews are drawn inside the voice panel and are not written into the app as composing text.
Only finalized segments are committed, each followed by a space, through the same
`EditorInstance.commitText` call the system voice path already uses. This is deliberate: composing
spans behave inconsistently in search fields and web views, and a preview that is later revised
would have to rewrite text the app may already have acted on. Committing only final segments
works in search fields and does not depend on suggestions or the Smartbar.

## Session safety

`ShrotaVoiceController` gives every dictation a session object.

- Results are posted to the main thread and applied only if their session is still the active one
  and was not cancelled. `cancel()` runs on the main thread too, so a cancelled or replaced session
  can never commit, even if its decode finishes later.
- Cancel discards buffered audio without decoding it. Stop decodes and commits what was said.
- The panel cancels the session when the focused field changes and when the field is sensitive.
  The field (package, field id, input type, hint, name, and label) is compared again right before
  each commit, because a result can arrive before the panel has reacted to a focus change; a
  mismatch cancels the session instead of committing.
- Every use of the native model goes through one lock, so the model is never unloaded while a
  cancelled session is still decoding, and each session has its own feature extractor.
- The recorder is released only after the thread reading from it has returned.
- Closing the panel, hiding the keyboard, or switching the keyboard mode disposes the panel, which
  stops the microphone and unloads the model.

## Privacy

- Recognition is local. Neither edition has the `INTERNET` permission.
- Audio exists only in RAM for the current segment. It is never written to disk, logged, or sent.
- Recognized text is never logged and is not used for personalization or learning.
- Voice typing is refused in password, PIN, OTP, and payment fields, using the same field
  detection as the personalization privacy gate (`ShrotaVoice.isBlockedField`).
- The microphone opens only after the user taps Speak and closes on stop, cancel, 8 s of
  continuous silence, 5 minutes of dictation, or when the panel goes away. There is no background
  capture, no wake lock, and no foreground service.
- Incognito mode needs no special handling because nothing is learned or stored.

## Idle cost

Nothing related to voice runs at keyboard startup: no model is loaded, no native library is
loaded, and no thread exists until the user taps Speak in the voice panel. ONNX Runtime's native
library is loaded on the first dictation. The model (about 31 MB, bundled in the APK) is
memory-mapped from the APK then, and released when the panel closes.

## Editions

| | Strict Offline (`offline`) | Offline Voice (`voice`) | Full (`full`) |
| --- | --- | --- | --- |
| `INTERNET` | absent | absent | absent |
| `RECORD_AUDIO` | absent | declared, requested on first use | declared, requested on first use |
| On-device Nepali voice typing (Shrota) | no | yes | yes |
| System speech recognizer, English dictation | no | no | yes, chosen by the user |
| `<queries>` for speech recognition services | absent | absent | declared |
| ONNX Runtime | not linked | linked, ARM ABIs only | linked, ARM ABIs only |
| Audio capture and inference code | stub (`src/offline`) | `src/shrota` | `src/shrota` |
| Boundary rules and model weights | absent | bundled | bundled |
| `BuildConfig` flags (`IS_OFFLINE_EDITION`, `HAS_ONDEVICE_VOICE`, `HAS_SYSTEM_VOICE`) | true, false, false | true, true, false | false, true, true |
| Where it ships | GitHub, self-hosted F-Droid | GitHub, Google Play bundle | GitHub |

The edition-specific code sits behind `ShrotaRuntime`. `app/src/shrota/` is an extra source
directory that `app/build.gradle.kts` adds to the `voice` and `full` flavors only; it provides
`ShrotaPlatform` with ONNX Runtime and `AudioRecord` and holds the bundled model. `src/offline`
provides a `ShrotaPlatform` that reports "unsupported". The Offline Voice Edition is the Strict
Offline Edition plus the microphone: every other feature behaves as in Strict Offline.
`tools/sbom/validate_compliance.py` fails the build if an offline APK contains an
`onnxruntime` library or anything under `assets/voice/`, and if the Offline Voice manifest gains
`INTERNET` or a speech-service query. CI checks the same on the merged manifests and built APKs.

## Voice panel states

| State | Nepali | English |
| --- | --- | --- |
| Idle | नेपालीमा बोल्न तलको बटन थिच्नुहोस् | Tap Speak to dictate |
| Preparing | मोडल तयार हुँदैछ... | Preparing voice model... |
| Listening | सुन्दै छु... बोल्नुहोस् | Listening |
| Partial | (preview text) | |
| Finishing | प्रशोधन हुँदैछ... | Processing... |
| Blocked field | | Voice typing is disabled in password fields |
| Error | माइक खोल्न सकिएन। / आवाज चिन्न सकिएन। | microphone or recognition failure |

Buttons: बोल्नुहोस् (Speak), रोक्नुहोस् (Stop), रद्द गर्नुहोस् (Cancel). The panel reuses the
keyboard's Snygg theme elements, so it follows every built-in theme.

## Tests

`app/src/test/.../ime/voice/shrota/` (JVM, both flavors):

- `ShrotaFeaturesTest`: numeric parity with the reference pipeline, incremental computation, CMVN.
- `ShrotaCtcAndBoundaryTest`: greedy CTC rules, tokenizer parsing, every boundary rule, and the
  guarantee that only spaces change.
- `ShrotaRecognizerTest`: silence never reaches the model, pause finalization, preview throttling,
  stop, cancel, noise bursts, forced splitting, bounded decode size.
- `ShrotaModelPackTest`: the bundled file manifest (digest format, sizes, asset paths).

`benchmarks/shrota/` runs the same sources end to end against real audio on a desktop.

## Known limits

- Not yet verified on a physical Android device; see
  `benchmarks/reports/shrota-android-evaluation.md`.
- No punctuation, no numerals formatting, no English or mixed-language recognition.
- No language-model rescoring and no personalization biasing.
- The session controller and the Compose UI have no instrumented tests yet.
- x86 and x86_64 devices report "not available on this device".
