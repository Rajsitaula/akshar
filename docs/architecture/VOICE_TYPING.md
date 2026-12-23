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
Speak tapped
   |-> microphone thread: AudioRecord (16 kHz mono, VOICE_RECOGNITION)   src/shrota: ShrotaPlatform
   |      50 ms chunks -> level meter -> bounded queue (15 s)
   |-> worker thread: model from the process-wide cache, loaded if needed
          |
ShrotaRecognizer                                  main: pure Kotlin, unit tested
   |- energy VAD on 20 ms blocks, adaptive noise floor
   |- ShrotaFeatures: log-mel + CMVN, computed once per frame
   |- ShrotaAcousticModel.logProbs  ------------> src/shrota: ShrotaOrtModel (ONNX Runtime)
   |- ShrotaLexiconDecoder: CTC prefix beam search with a known-word bonus
   |- ShrotaBoundaryRules: word-boundary post-processing
   v
ShrotaResult.Partial  -> shown in the panel only
ShrotaResult.Final    -> ShrotaDictationCore -> main thread -> ShrotaDictationListener.onSegment
```

`ShrotaDictationCore` holds the session logic and has no Android dependency, so it is unit tested
on the JVM with a fake microphone and a fake model. `ShrotaVoiceController` is the thin Android
wrapper that supplies `AudioRecord`, the assets, the main thread, and the process-wide model cache.

### Starting: the microphone does not wait for the model

The microphone opens on its own thread the moment a dictation starts, while the model loads (or
is fetched from the cache) on the worker thread. Audio captured in the meantime waits in a bounded
in-memory queue of 15 s and is recognized as soon as the model is ready, without previews until
the backlog is gone. The state changes from Preparing to Listening when the microphone is open,
not when the model is loaded, because from that moment nothing the user says is lost. If the queue
ever fills (recognition more than 15 s behind), the oldest audio is dropped.

Before this change the microphone was opened only after the model had loaded, and the model was
unloaded every time the panel closed, so each dictation lost roughly the first second of speech.
`benchmarks/reports/shrota-asr-accuracy.md` has the measurements.

Nothing is captured before the user's tap, and the queued audio of a cancelled dictation is
discarded without being decoded.

### Level meter

`ShrotaVoiceController.level` is a `StateFlow<Float>` in 0..1 computed from the audio actually
captured: the RMS of each 50 ms chunk on a decibel scale (-60 dBFS maps to 0, -12 dBFS to 1) with
an instant attack and a release factor of 0.7 per chunk. It updates about 20 times a second while a
dictation is capturing and is 0 at all other times.

### Segmentation

The model is an offline (whole utterance) model, so the recognizer keeps the audio of the segment
being spoken in memory and decodes it as a whole:

- Speech is detected on 20 ms blocks against an adaptive noise floor. A block starts speech when
  it is 1.6 times louder than the floor and continues it while it is 1.3 times louder, and in any
  case louder than -66 dBFS. The thresholds are low on purpose: the model still understands speech
  recorded 30 dB quieter than usual and speech in noise, and it writes nothing for noise alone, so
  a missed word costs more than a decoded stretch of noise. The floor starts low, so speech in the
  very first block is detected.
- One second of steady sound (loudest block at most 1.5 times the quietest) is reclassified as
  background and sets the floor, so a fan or hiss cannot hold a segment open. In noise whose level
  keeps changing, the end of speech can be found late; the segment is then closed by the 20 s
  limit or by Stop, and no words are lost.
- While the user speaks, the segment is re-decoded at most every 800 ms of new audio for a preview.
  Previews are skipped whenever recognition is behind the microphone, and are spaced at least three
  times the duration of the last decode apart, so a slow phone spends at most about a third of
  its time on previews.
- After 700 ms of silence the segment is decoded one last time and finalized.
- A segment that reaches 20 s without a pause is split between two words. The whole segment is
  decoded once, the CTC alignment gives the frame of every word start, and the cut is placed at
  the quietest 20 ms block of the gap before a word that starts in the last 6 s. The words before
  the cut are committed from that same decode; the audio after the cut starts the next segment.
  No audio is decoded into text twice, and no word is cut in half. If the alignment offers no gap,
  the quietest block of the last 6 s is used.
- Leading silence is trimmed to a 320 ms pre-roll and never reaches the model.
- A segment with less than 160 ms of speech-level energy is dropped without decoding.

Each finalized segment is reported as `ShrotaSegment(text, silenceBeforeMs, forcedSplit)`.
`silenceBeforeMs` is the pause between the end of the previous segment's speech and the start of
this one (0 for the first segment and after a forced split); `forcedSplit` is true when the
segment continues a sentence that was cut only because of the 20 s limit. A punctuation stage can
use both; the recognizer itself adds no punctuation.

Finalized text is never revised. The audio of a finalized segment is overwritten with zeros and
dropped immediately, so the recognizer holds at most 20 s of audio (its buffers are sized for
22 s: about 2 MB of samples and features) no matter how long the user dictates.

### Decoding

`ShrotaLexiconDecoder` replaces plain greedy CTC for previews and final text. It is a CTC prefix
beam search (8 beams, at most 5 tokens per frame) over the model's own output with two additions
that use only knowledge the keyboard already has:

- Known-word bonus: when a hypothesis completes a word that the Akshar lexicon contains, or that
  the morphology engine accepts as a regular inflection of a known word, its score is raised by
  0.15 per character. The bonus is small on purpose: it decides between readings the model finds
  almost equally likely and cannot override clear audio, so names and new words are still written
  as heard. Offensive entries get no bonus.
- Ill-formed penalty: a hypothesis loses 2.0 for every Devanagari sign that cannot stand where it
  is (a vowel sign after a vowel sign or a virama, a virama after anything but a consonant, and so
  on). The tokenizer's pieces can be concatenated into such sequences.

There is no language model, no word list of corrections, and no rule keyed to particular words.
The weights were chosen on FLEURS dev and reported on FLEURS test. Decoding costs well under 1%
of real time on the benchmark machine.

The model's vocabulary has no punctuation, no ASCII digits, and neither ZWJ nor ZWNJ. Forms that
need a joiner (for example the eyelash ra in `गर्‍यो`) can therefore never come out of the decoder
and have to be restored by a later orthography stage.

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
library is loaded on the first dictation. The model (about 31 MB, bundled in the APK) is read from
the APK then.

After a dictation the loaded model stays in a process-wide cache for 45 s
(`ShrotaVoiceController.IDLE_RELEASE_MS`), so the next dictation, even from a newly opened panel,
starts without loading. While the model is only cached there is no microphone, no inference, and
no thread: the cost is memory alone, and a single delayed message on the main thread that releases
the model when the 45 s are over. `ShrotaVoiceController.trimMemory()` releases it at once (or as
soon as the running dictation ends); the input method service should call it from
`onTrimMemory` and `onLowMemory`. Forty-five seconds covers the dictate, read, send, dictate
rhythm of a chat without holding the memory through a longer break; a reload costs time but no
words, because the microphone does not wait for it.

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
- `ShrotaRecognizerTest`: silence never reaches the model, speech in the first block, quiet
  speech, steady noise, pause finalization and `silenceBeforeMs`, preview throttling, stop,
  cancel, noise bursts, bounded decode size.
- `ShrotaForcedSplitTest`: across forced splits every word is transcribed exactly once and no
  audio is decoded into text twice.
- `ShrotaDecoderTest`: greedy equivalence on clear audio, the known-word bonus only decides close
  calls, the ill-formed penalty, frame ranges, CTC alignment, the lexicon adapter.
- `ShrotaDictationCoreTest`: words spoken while the model loads are kept, the level flow, listener
  callbacks on the main thread with exactly one end, cancel and stale sessions, automatic stop,
  errors, one model load for repeated dictations, idle release, `trimMemory`.
- `ShrotaEngineCacheTest`: an engine in use is never closed, overlapping users, failed loads.
- `ShrotaModelPackTest`: the bundled file manifest (digest format, sizes, asset paths).

`benchmarks/shrota/` runs the same sources end to end against real audio on a desktop.

## Known limits

- Not yet verified on a physical Android device; see
  `benchmarks/reports/shrota-android-evaluation.md`.
- No punctuation, no numerals formatting, no English or mixed-language recognition.
- No language-model rescoring and no personalization biasing.
- The session controller and the Compose UI have no instrumented tests yet.
- x86 and x86_64 devices report "not available on this device".
