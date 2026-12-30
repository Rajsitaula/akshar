# On-device Nepali voice typing (Shrota)

Status: experimental. Offline Complete and Full Editions. The Strict Offline Edition contains no part
of it.

Akshar's Offline Complete and Full Editions can turn Nepali speech into Unicode Devanagari text entirely on the device,
using the Shrota ASR model by Nikit Hamal (<https://github.com/NikitHamal/asr>). This document
describes how it is built. Why it is built this way is in
`docs/research/SHROTA_ASR_FEASIBILITY.md`; how the model reaches the device is in
`docs/architecture/VOICE_MODEL_DISTRIBUTION.md`.

## One tap, and which engine it starts

A tap on the microphone key opens the voice panel and starts listening at once. There is no
language step and no engine step in front of listening. The engine follows the keyboard layout
that is active when the key is tapped, and `VoiceEngineSelector.decide` is the whole decision
(pure Kotlin, `ime/voice/VoiceEngineSelector.kt`):

| Edition | Keyboard layout | What the tap does |
| --- | --- | --- |
| Strict Offline | any | A notice that this edition has no voice typing, with a button to the system voice keyboard. |
| Offline Complete | Nepali (any `ne` layout, including Romanized Nepali) | On-device Shrota. |
| Offline Complete | English | Android's built-in on-device `SpeechRecognizer` (`SystemRecognizerMode.ON_DEVICE`, API 31+). If unavailable or missing the offline English pack, shows a clear notice explaining how to enable/install it (with an Android 13+ download button or speech settings shortcut and a Nepali fallback button). Never falls back to cloud speech. |
| Full | Nepali | The engine saved in `voice__nepali_provider`. The default is on-device Shrota. |
| Full | English | Android's `SpeechRecognizer` for `en-US`, on-device when the device has one, with optional consented default fallback. |

Android's recognizer is created in one of two modes (`SystemRecognizerMode`):

| Mode | How | Leaves the device? |
| --- | --- | --- |
| `ON_DEVICE` | `SpeechRecognizer.createOnDeviceSpeechRecognizer` (API 31+, when `isOnDeviceRecognitionAvailable`) | No, by platform contract. |
| `DEFAULT_PREFER_OFFLINE` | `SpeechRecognizer.createSpeechRecognizer` with `EXTRA_PREFER_OFFLINE` | Possibly. The provider of the device's speech service decides. |

The rules the selector enforces, each covered by `VoiceEngineSelectorTest` (one test walks every
combination of edition, device support, layout, saved engine, consent and choice):

- Nepali starts on-device unless the user saved or picked Android speech. Nothing else moves
  Nepali to Android's recognizer.
- `DEFAULT_PREFER_OFFLINE` never starts without consent. Before its first use the panel shows a
  one-time notice (what may leave the device, Continue, Cancel). Accepting is stored in
  `voice__system_voice_consent`. `ON_DEVICE` needs no consent because nothing leaves the device.
- Akshar never replaces a missing engine silently. On a device where the bundled model cannot run
  (x86) the panel says so; in the Full Edition it offers Android speech as an explicit button,
  which still passes the consent rule.
- When Android's on-device recognizer has no model for the language, or cannot start at all, the
  language is remembered for the life of the process and the decision is made again: the consent
  notice appears, or, when the user accepted it earlier, the default recognizer starts and the
  privacy line under the waveform says that audio may be sent to the provider.
- In the Offline Complete Edition, Nepali always uses on-device Shrota regardless of any restored preference, and English uses strictly Android's on-device recognizer (`SystemRecognizerMode.ON_DEVICE`). Offline Complete never starts `DEFAULT_PREFER_OFFLINE` and never silently falls back to cloud recognition.
- Password, PIN, OTP and payment fields start nothing (`ShrotaVoice.isBlockedField`).

Where a choice exists (Full Edition, supported device, a recognizer present) a small icon in the
panel header opens a two-entry chooser: "On-device (Akshar)" and "Android speech". It is never
between the tap and listening. On a Nepali layout the pick is saved to `voice__nepali_provider`;
on an English layout the on-device entry dictates Nepali for that opening of the panel only.
Opening the chooser stops the running dictation first, so the words said so far are committed
with the engine they were spoken to.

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
beam search (8 beams, at most 5 tokens per frame) over the model's own output with four additions
that use only knowledge the keyboard already has:

- Known-word bonus: when a hypothesis completes a word that the Akshar lexicon contains, or that
  the morphology engine recognises as a regular form of a believed root
  (`NepaliMorphology.isRecognised`, asked once per word and remembered), its score is raised by
  0.15 per character times the share the lexicon's tier policy gives the word for voice
  recognition: all of it for an ordinary word, half for a rare, regional or unverified one, none
  for a fragment, a confirmed misspelling or, unless the user allows such suggestions, a possibly
  offensive word (`ShrotaCoreLexicon.bonusShare`, `docs/linguistics/LEXICON_TIERS.md`). The bonus
  is small on purpose: it decides between readings the model finds almost equally likely and
  cannot override clear audio, so names and new words are still written as heard. No share is a
  ban.
- Ill-formed penalty: a hypothesis loses 2.0 for every Devanagari sign that cannot stand where it
  is (a vowel sign after a vowel sign or a virama, a virama after anything but a consonant, and so
  on). The tokenizer's pieces can be concatenated into such sequences.

- Number-word bonus: a word that the shared number engine reads as a number word
  (`NepaliNumberEngine.isNumberWord`: `पचास`, `सत्ताइस`, `सय`, in any accepted spelling) gets 0.4 per
  character on top of the known-word bonus.
- Digit-letter penalty: a word loses 4.0 for every place where it glues a digit to Devanagari letters
  in a way Nepali writing does not use (`NepaliNumberEngine.digitLetterBreaks`). The model's
  vocabulary has the ten Devanagari digits and it often writes half of a spoken number with them
  (`ए१` for `एघार`, `पचा०` for `पचास`, `४या६` for `छयालीस`). Endings that are written after digits
  (`५औँ`, `२०८१मा`, `१०वटा`, `१२बजे`) cost nothing.

There is no word list of corrections and no rule keyed to particular words; the number words come
from the engine's grammar of numbers, not from a list made for the recognizer. The first two weights
were chosen on FLEURS dev and reported on FLEURS test. The two number weights were chosen on the `dev`
takes of a spoken-number set as the largest gain there that does not raise the FLEURS dev word error
rate on the whole split or on either half, and reported on its `test` takes
(`benchmarks/reports/shrota-numbers.md`). Both are scores, not bans: clear audio still wins. They are
off in `ShrotaDecoderConfig.LANGUAGE_MODEL`: measured with the final model files on the `dev` splits,
every bonus above 0 costs words on one half of FLEURS dev, and the penalty alone gains one recording
for two more wrong numbers. With a model pack installed the right number is written for 58.78% of the
`dev` recordings, against 62.72% without a pack and with the two weights (section 10.1 of the report).
Decoding costs well under 1% of real time on the benchmark machine.

- Rival test for numbers (`ShrotaDecoderConfig.numberRivalMargin`, 0 = off, the default): where the
  best alternative is a number and another alternative of the same search, within the margin of its
  total score, reads as a different number, the segment is decoded once more without the two number
  weights and that answer is kept. A wrong number is worse for a writer than no number, and the two
  weights add wrong numbers (52 to 71 on the 507 `dev` recordings). At margin 1 the rule keeps 59 of
  the 73 extra right numbers and adds 5 wrong numbers instead of 19; no margin brings wrong numbers
  back to 52, which was the condition for turning it on, so it is off. FLEURS dev and the decode
  time do not move at any margin (section 10.3 of the report).

#### Optional word language model

The decoder can weigh its hypotheses with a word n-gram model (`NepaliLanguageModel`; the voice
code never closes it). `ShrotaEngine.languageModel` is a supplier that the dictation core asks
once per dictation on the worker thread. When it returns a model that knows at least
`ShrotaDecoderConfig.MIN_LANGUAGE_MODEL_WORDS` (50,000) words, that dictation is decoded with
`ShrotaDecoderConfig.LANGUAGE_MODEL`; otherwise the decoder runs as described above.

- Shallow fusion: every time a hypothesis finishes a word, `0.2 * ln P(word | two words before)`
  plus 0.5 is added to its score, on top of the known-word bonus. A word the model has never seen
  is charged the model's unknown-word probability, not forbidden, so the search can still write it.
- Look-ahead: while a word is still being spelled it is scored with the best word it can still
  become, so the first pieces of a long word are not pruned for not being a word yet. This needs
  `ShrotaEngine.lookAhead`, a prefix index of the model's vocabulary (`ShrotaVocabularyBound`);
  without one the unfinished word is scored as if it ended there.
- User words: a word on `ShrotaEngine.userWords` gets 0.2 per character.
- The text of the previous segment is the model's context when a long utterance was cut without a
  pause.

Where the model comes from: `ShrotaVoiceController.loadEngine` looks for language model packs in
the APK's own assets, `ime/lm/ne_NP/<pack>/` with a `PACK.json`, the licence text it names and one
`.aklm` model file (`LanguageModelPacks` in `core/nepali-linguistics`; the rules are in
`docs/linguistics/LANGUAGE_MODEL.md`, section 6.1). The model belongs to the whole keyboard:
`AksharLanguageModels` holds it for the process, and next-word prediction and Romanized
candidates use the same object, so nothing is loaded twice. Every edition (Strict Offline,
Offline Complete and Full) bundles the pruned 2.5 MB `open-sa` pack (`ne-open-sa-3g-p1e-6g.aklm`,
CC BY-SA 4.0, 94,301 words, order 3) under `app/src/main/assets/ime/lm/ne_NP/open-sa/` as a
separately licensed data pack (owner approval of 2026-12-25), available offline without runtime
downloads.

- The model file is mapped in place from the APK and not copied, which is why `aklm` is on the
  `noCompress` list of `app/build.gradle.kts` next to `onnx`. Several packs are mixed with the
  weights stored in their files.
- The packs are looked for once per process, by whichever asks first: the worker thread that
  loads the voice engine, or the background thread that typing starts
  (`AksharLanguageModels`, a `LanguageModelHolder`); "no pack" is remembered too. The look-ahead index is heap, so
  it is built with each voice engine and freed with it (after `IDLE_RELEASE_MS`).
  `trimMemory` lets go of both.
- A pack without its licence text, a damaged or compressed model file, a manifest that does not
  describe the file, or any error while reading means no model for that pack. It never stops a
  dictation, and nothing is ever downloaded.
- The supplier only hands out what is already loaded. A dictation keeps the model it started
  with.

Measured on FLEURS dev on a Raspberry Pi 5 with a desktop JVM 17 (not a phone; nothing here was
run on Android) with the bundled pruned `open-sa` pack (`ne-open-sa-3g-p1e-6g.aklm`, CC BY-SA 4.0,
94,301 words, 2,483,130 bytes) through the live pipeline plus text stage (`ShrotaBenchAksharTextStage`,
305 clips, 5,216 reference words): live WER drops from 32.84% to 30.89% (-1.95 pp; half A 31.72% to
29.85%, half B 34.03% to 31.98%), and live + text stage (`grammar` and `punct`) WER drops from
32.67% to 30.71% (-1.96 pp; half A 31.46% to 29.48%, half B 33.95% to 32.02%; 47 words right became
wrong, 95 words wrong became right, net +48). On `voice_score.py` normalised scoring (5,203 words),
live + text stage WER drops from 31.42% to 29.37% (-2.05 pp). The small model of the default build
(4,761 words) made words outside the lexicon worse and is therefore not used: the gain needs the
pack. Single-thread decode time on cached acoustic output rises from 0.304 to 0.482 ms per second of
audio; mapping the file adds ~0 MB of managed heap (38 to 62 ms load) and the look-ahead index takes
4.4 MB of heap (217 ms build) while the voice engine is loaded. What was tried and not adopted
(N-best rescoring, a larger word bonus, a length term, scoring only at word ends, stem backoff,
confusion-aware respelling, wider beams) and every number are in
`benchmarks/reports/shrota-decoder-lm.md`.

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
  stops the microphone at once. The input method service also ends any dictation from
  `onFinishInputView` and `onWindowHidden`. The loaded model stays cached for 45 s for the next
  dictation and is freed earlier from `onTrimMemory` and `onLowMemory`.
- An app that restarts input on the same field (some do after every commit) does not end a
  running dictation, but only when the service can verify it is the same text: the field looks
  the same, is not a sensitive one, and the text in front of the cursor still ends with what the
  dictation wrote last (`VoicePanelModel.keepsPanelOnRestart`). A restart is also what a web
  page, a Compose or a Flutter screen sends when focus moves between fields that share one view,
  and what a chat app sends when it replaces the text after Send. In every such case, and when
  nothing was written yet or the app does not report its text, the panel closes and the
  microphone is released, as on every restart before.
- On-device Nepali results are committed through `VoiceDictationWriter` and
  `VoiceCommitComposer` (see `VOICE_TEXT_PROCESSING.md`): each commit only appends text, the mark
  that closes a segment is written when the next segment arrives or the dictation ends, and a
  cancelled dictation leaves what was written untouched.
- Before every later write the writer reads the text in front of the cursor again. If it no
  longer ends with what the dictation wrote last (the field was cleared, a word was deleted, the
  cursor moved), the sentence in progress is forgotten: the next segment starts a new composer on
  the text that is there now, and the end of dictation appends no closing mark and no space. A
  field that does not expose its text cannot be checked and is written to as before.
- An exception inside the text stage never loses speech or stops the keyboard: from then on the
  recogniser's words are written as they are, separated by spaces.

## Privacy

- Recognition is local. Neither edition has the `INTERNET` permission.
- Audio exists only in RAM for the current segment. It is never written to disk, logged, or sent.
- Recognized text is never logged and is not used for personalization or learning.
- Voice typing is refused in password, PIN, OTP, and payment fields, using the same field
  detection as the personalization privacy gate (`ShrotaVoice.isBlockedField`).
- The microphone opens only after the user taps the microphone key (or Speak, Try again, or an
  engine entry inside the panel) and closes on stop, cancel, 8 s of continuous silence, 5 minutes
  of dictation, or when the panel goes away. A permission grant never opens the microphone, not
  even one given from the panel: the panel comes back ready and waits for a tap on Speak. Nor does
  a change of recognizer: when Android's on-device recognizer cannot serve the language, the panel
  shows what the next tap would use and waits. There is no background capture, no wake lock, and
  no foreground service.
- Incognito mode needs no special handling because nothing is learned or stored.

## Idle cost

Nothing related to voice runs at keyboard startup: no model is loaded, no native library is
loaded, and no thread exists until the user taps the microphone key. ONNX Runtime's native
library is loaded on the first dictation. The model (about 31 MB, bundled in the APK) is read from
the APK then.

After a dictation the loaded model stays in a process-wide cache for 45 s
(`ShrotaVoiceController.IDLE_RELEASE_MS`), so the next dictation, even from a newly opened panel,
starts without loading. While the model is only cached there is no microphone, no inference, and
no thread: the cost is memory alone, and a single delayed message on the main thread that releases
the model when the 45 s are over. `ShrotaVoiceController.trimMemory()` releases it at once (or as
soon as the running dictation ends); the input method service calls it from
`onTrimMemory` and `onLowMemory`. Forty-five seconds covers the dictate, read, send, dictate
rhythm of a chat without holding the memory through a longer break; a reload costs time but no
words, because the microphone does not wait for it.

## Editions

| | Strict Offline (`offline`) | Offline Complete (`voice`) | Full (`full`) |
| --- | --- | --- | --- |
| `INTERNET` | absent | absent | absent |
| `RECORD_AUDIO` | absent | declared, asked in onboarding (skippable) or on first use | declared, asked in onboarding (skippable) or on first use |
| Microphone step in the setup wizard | no | yes | yes |
| On-device Nepali voice typing (Shrota) | no | yes (all Nepali layouts, including Romanized) | yes |
| Android on-device English voice typing (`ON_DEVICE`) | no | yes (English layouts only; zero cloud fallback) | yes |
| Consented Android default speech fallback (`DEFAULT_PREFER_OFFLINE`) & system Nepali choice | no | no | yes (explicit one-time consent required) |
| `<queries>` for speech recognition services | absent | declared (required by Android 11+ for `isOnDeviceRecognitionAvailable` / `createOnDeviceSpeechRecognizer`) | declared |
| ONNX Runtime | linked, ARM ABIs only, for neural transliteration only | linked, ARM ABIs only | linked, ARM ABIs only |
| Audio capture and inference code | stub (`src/offline`) | `src/shrota` | `src/shrota` |
| Boundary rules and model weights | absent | bundled | bundled |
| `BuildConfig` flags (`IS_OFFLINE_EDITION`, `HAS_ONDEVICE_VOICE`, `HAS_ONDEVICE_ENGLISH_VOICE`, `HAS_SYSTEM_VOICE`) | true, false, false, false | true, true, true, false | false, true, true, true |
| Where it ships | GitHub, self-hosted F-Droid | GitHub, Google Play bundle | GitHub |

The edition-specific code sits behind `ShrotaRuntime`. `app/src/shrota/` is an extra source
directory that `app/build.gradle.kts` adds to the `voice` and `full` flavors only; it provides
`ShrotaPlatform` with ONNX Runtime and `AudioRecord` and holds the bundled model. `src/offline`
provides a `ShrotaPlatform` that reports "unsupported". The Offline Complete Edition is the Strict
Offline Edition plus the microphone: every other feature behaves as in Strict Offline.
`tools/sbom/validate_compliance.py` fails the build if an offline APK contains anything under
`assets/voice/`, if Strict Offline gains `INTERNET`, `RECORD_AUDIO`, or a speech-service query,
or if the Offline Complete manifest gains `INTERNET`. CI checks the same on the merged manifests and built APKs.

## Voice panel

`VoiceInputPanel` (`ime/voice/VoiceInputPanel.kt`) shows exactly one screen at a time.
`VoicePanelModel.screen` picks it from the selector's decision and the microphone permission, and
`VoicePanelModel.phase` maps the engine state to what the listening interface shows. Both are
pure Kotlin.

| Screen or phase | What it shows | How it is reached |
| --- | --- | --- |
| Initialising | "Getting ready" (model loading) or "Connecting" (Android speech), a flat waveform, Stop | Right after the tap, while the engine reports `VoiceState.Preparing`. |
| Listening | "Listening", the live waveform, the newest words of the preview, Stop | The engine reports `Listening` or `Partial`. |
| Processing | "Processing", Stop disabled | Stop was pressed, or the utterance ended (`VoiceState.Finishing`). |
| Idle | "Tap the mic to speak", Speak | A dictation ended by itself (silence, end of utterance), or the panel was rebuilt without a tap (rotation). |
| Error | The message, Try again | The engine reports `VoiceState.Error`. |
| Permission needed | One sentence and one button: Allow microphone, or Open app settings after a permanent refusal | `RECORD_AUDIO` is not granted. |
| Consent notice | What Android's speech service may send, Continue, Cancel | The selector answers `NeedsSystemConsent`. |
| Blocked field | "Voice typing is off in password, PIN and payment fields" | `ShrotaVoice.isBlockedField`. |
| On-device English unavailable | Explains how to enable/install offline English (Android 12+), with Download (API 33+) or Open speech settings, plus Dictate in Nepali | Offline Complete Edition on an English layout when Android's on-device English recognizer or pack is unavailable. |
| English not in this edition | The notice, Dictate in Nepali | Edition without any English recognizer. |
| On-device unsupported | The notice, Use Android speech (Full) or the system voice keyboard | `ShrotaPlatform.isSupported` is false. |
| No speech service | The notice, Dictate in Nepali | Full Edition, no Android recognizer on the device. |
| No voice in this edition | The notice, system voice keyboard | Strict Offline Edition. |

Pressing Stop commits what was said and returns to the keyboard. The header always has "back to
keyboard" and a backspace key. While the on-device engine is active the panel shows the one-line
privacy statement in small print and nothing else below the button. The credit for the voice model is
on the About screen ("Voice typing model"), in the third-party licences list and in the notices.

### Waveform

The waveform draws the measured microphone level and nothing else. Both controllers expose
`level: StateFlow<Float>` in 0..1. `VoiceInputController` feeds it from
`RecognitionListener.onRmsChanged` through `VoiceLevelMeter` (-2 dB to 10 dB mapped to 0..1, fast
attack, slow release). The panel samples the level every 50 ms into a short history and redraws a
`Canvas`; a level change never recomposes or re-measures anything. With the system animator
duration scale at 0 ("Remove animations") `VoiceWaveformPolicy.mode` picks a static eight-segment
level bar that refreshes four times a second.

### Layout and accessibility

- The panel is as tall as the keyboard (`FlorisImeSizing.imeUiHeight()`). When less than 200 dp
  is left under the header (short keyboards, landscape) the listening interface puts the status,
  waveform and preview beside the Stop button instead of above it. Notices scroll instead of
  clipping.
- Every control is at least 48 dp tall and wide and has a role and a label. The status line and
  the notices are polite live regions and errors are assertive ones, so TalkBack announces each
  state change. The live preview is not a live region: it would talk over the speaker.
- Labels are bilingual constants in `VoicePanelStrings`, in the style the panel always used. The
  buttons and text reuse the keyboard's Snygg theme elements, so the panel follows every theme.

### Microphone permission

An input method cannot show the permission dialog, so `VoicePermissionActivity` (transparent, same
process) does it. With the permission granted the tap starts listening directly. Without it the
panel shows one explanation and one button. `VoicePermissionPolicy.classifyDenial` tells a plain
refusal (ask again) from a permanent one (offer the app settings page) from
`shouldShowRequestPermissionRationale` before and after the request and from how fast the answer
came back.

A grant never starts listening. The panel arms a resume request for the field the microphone key
was tapped in, and after a grant `VoiceSessionRegistry` reopens the panel, idle, only when the
keyboard is visible again on that same, non-sensitive field within 10 s
(`VoicePermissionPolicy.shouldReopenPanel`). The user then taps Speak. A grant from the setup
wizard or from the system settings arms nothing, so it does not even reopen the panel.

### Lifecycle

The panel owns one `VoicePanelSession` (both controllers and the few flags that must survive
recomposition). `VoiceSessionRegistry` keeps at most one session alive and releases the previous
one before it creates the next, so rapid taps or recomposition cannot produce two recognizers.

| Event | What happens |
| --- | --- |
| Panel leaves composition (back, mode switch, view torn down) | The session is released: capture stops, Android's recognizer is destroyed, the model is unloaded. |
| Keyboard window hidden (`ON_PAUSE` of the IME lifecycle) | `session.cancel()`. |
| Focused field or app changes, or input finishes | `session.cancel()`, from the `activeInfo` flow. |
| Keyboard layout (subtype) changes | `session.cancel()`, and the engine choice of this opening is forgotten. |
| Field becomes sensitive | `session.cancel()`. |
| Screen turns off | `session.cancel()` and the keyboard returns to the text layout. |
| Keyboard view rebuilt while the panel is showing (rotation) | The new panel is idle. It was not opened by a tap, so it does not listen. |
| App restarts input (`onStartInputView` with `restarting`) | A dictation that already wrote into this same text goes on. Anything else: `stopActive()` and back to the text layout. |
| Panel reopened after a permission grant | The new panel is idle and waits for a tap on Speak. |

`cancel()` discards what was not committed and clears every pending wish to start, so nothing
restarts without a new tap. Android's `SpeechRecognizer` exists only during a dictation: it is
destroyed on result, error, cancel and timeout (10 s to connect, 8 s to deliver the final result).
`VoiceSessionRegistry.stopActive()` and `releaseActive()` do the same from any thread for callers
outside the panel.

All text reaches the app through one function, `commitVoiceSegment` in `VoiceInputPanel.kt`. It
commits only while the session is active, the focused field is the one the dictation started in,
and the field is not sensitive (`VoicePanelModel.canCommit`).

## Onboarding

The setup wizard of the Offline Complete and Full Editions has a microphone step between the
notification step and the layout step (`SetupWizardStep.MICROPHONE`). It explains that voice
typing recognizes speech on the phone, and offers "Allow microphone" and a clearly visible
"Skip". A permission the system already holds shows as done and is not asked again. Declining,
dismissing the dialog, or skipping all move on, and the wizard does not come back to the step by
itself (`voice__setup_microphone_state`). The Strict Offline Edition has no such step. The step
only asks for the permission: it never opens the microphone.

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
  calls and is scaled by the lexicon's share, the ill-formed penalty, frame ranges, CTC alignment,
  the lexicon adapter.
- `ShrotaCoreLexiconTest`: the bonus share of every tier, offensive words and the user's setting,
  the user's own words, strict and lenient morphology for unlisted forms.
- `ShrotaLanguageModelDecoderTest`: a decoder with a model attached and every weight at zero is
  the lexicon-only decoder, fusion decides close calls and never clear audio, unknown words stay
  writable, rescoring, partial-word modes, same-text merging, context between segments, previews
  without the model, the user word bonus.
- `ShrotaDictationCoreTest`: words spoken while the model loads are kept, the level flow, listener
  callbacks on the main thread with exactly one end, cancel and stale sessions, automatic stop,
  errors, one model load for repeated dictations, idle release, `trimMemory`, a language model is
  used from the dictation that finds it loaded, and a model with a small vocabulary is not used.
- `ShrotaEngineCacheTest`: an engine in use is never closed, overlapping users, failed loads.
- `ShrotaModelPackTest`: the bundled file manifest (digest format, sizes, asset paths).

`app/src/test/.../ime/voice/` (JVM, no Android):

- `VoiceEngineSelectorTest`: the engine for every edition, layout, saved engine, consent and
  device combination, and the privacy rules above.
- `VoicePermissionPolicyTest`: refusal classification, the permission action, and when a grant
  may reopen the panel.
- `VoiceLevelTest`: level normalisation and smoothing, the waveform history, the reduced-motion
  choice, bar and segment maths.
- `VoicePanelModelTest`: which screen shows, when listening may start, when text may be
  committed, when an input restart keeps the panel, the compact layout threshold, labels, and
  preview trimming for Devanagari.
- `VoiceDictationWriterTest`: append-only commits, the closing mark at a normal end, silence after
  a refused commit or a cancel, a field that was cleared or edited between segments, a field that
  hides its text, and a failing text stage.

`app/src/test/.../app/setup/MicrophoneSetupStepTest`: where the microphone step sits, when it is
asked, its buttons, and its strings in both languages.

`benchmarks/shrota/` runs the same sources end to end against real audio on a desktop.

## Known limits

- Not yet verified on a physical Android device; see
  `benchmarks/reports/shrota-android-evaluation.md`.
- The Shrota model itself is Nepali only; English voice typing in Offline Complete and Full uses Android's built-in on-device speech recognizer (Android 12+, with the offline English pack installed on the phone). No mixed-language on-device recognition.
- `ShrotaVoiceController` loads and passes the bundled `open-sa` word language model pack
  (CC BY-SA 4.0, offline), but does not pass a user word list yet. Nothing about the language model
  pack has been measured on a physical Android phone yet.
- The session controller and the Compose UI have no instrumented tests yet. The panel, the
  permission flow and the system recognizer path have not been run on a device.
- Android's recognizer hears one utterance per tap; the on-device engine keeps listening across
  pauses.
- The consent for Android speech can be withdrawn only by clearing the app's data; there is no
  switch for it in the settings yet.
- x86 and x86_64 devices report "not available on this device".
- An input restart keeps a dictation only after it has written text that can be verified in the
  field. An app that restarts input before the first words are committed, or that does not report
  its text, closes the panel; the user taps the microphone key again.
- In steady background noise the 8 s silence stop may not fire, so the microphone stays open
  until Stop is pressed, the panel goes away, or the 5 minute limit ends the dictation.
- While the last words are still being recognised after Stop, the status line can still read
  "Listening" for a moment although the microphone is already closed.
