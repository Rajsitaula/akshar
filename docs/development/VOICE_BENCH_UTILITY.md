# Akshar Voice Bench (Android developer utility)

Akshar Voice Bench is a screen for developers and testers. You read a known sentence into the
phone, the keyboard's own voice-typing pipeline turns it into text, and the screen shows how
close the result is, how long each step took, and lets you export the result for the scorer in
[`benchmarks/voice`](../../benchmarks/voice/README.md).

It answers one question that the desktop harness cannot: how does the pipeline behave on a real
phone, with a real microphone and a real person?

**Status.** Written and checked on a Raspberry Pi 5 that has neither Gradle nor the Android
SDK. There, every source file of the utility compiles with `kotlinc` 2.3.20 and the Compose
compiler plugin against the Android API 35 class stubs, older AndroidX and Compose libraries
than the app uses (activity 1.9.3, Compose 1.7.6, Material 3 1.3.1) and the production voice
sources, once for the editions with voice typing and once for the edition without; and the unit
tests pass on a desktop JVM. **It has not been built by Gradle, installed or run on a phone.**
No number in this document comes from a device: every device measurement is `NOT_MEASURED`
until somebody runs the utility and exports a result.

## It is not part of the keyboard

- All of it lives in the `debug` build type: `app/src/debug/kotlin/.../voicebench/`,
  `app/src/debug/AndroidManifest.xml` and `app/src/debug/res/raw/voicebench_prompts.jsonl`.
  The `beta`, `release` and `benchmark` build types do not compile that folder, so release
  APKs contain none of it: no class, no manifest entry, no prompt list.
- Nothing in the keyboard, in the voice panel or in the settings opens it. It has its own
  launcher entry, **Akshar Voice Bench**, next to **Akshar Debug**.
- It adds no dependency and no permission. No production source file was changed for it.
- Its strings are plain English in code. They are not in `strings.xml` and are not translated.

`.gitignore` contains the pattern `debug/`, so new files under `app/src/debug` must be added
with `git add -f`.

## Opening it

1. Build and install a debug build of an edition that has on-device voice typing:

   ```bash
   ./gradlew :app:assembleFullDebug        # or :app:assembleVoiceDebug
   adb install -r app/build/outputs/apk/full/debug/app-full-debug.apk
   ```

2. Tap the **Akshar Voice Bench** icon in the launcher, or run:

   ```bash
   adb shell am start -n org.projectakshar.keyboard.debug/dev.patrickgold.florisboard.voicebench.VoiceBenchActivity
   ```

The debug application id is `org.projectakshar.keyboard.debug`, so the utility installs next
to a release build and does not replace it.

| Edition (debug build) | What the utility shows |
| --- | --- |
| Full (`fullDebug`) | the whole utility |
| Offline Complete (`voiceDebug`) | the whole utility |
| Strict Offline (`offlineDebug`) | one screen that explains that this edition has no voice model, no speech runtime and no microphone permission |

The Akshar keyboard does not have to be the active keyboard. The utility talks to the voice
pipeline directly.

## What runs

The utility does not contain a copy of the pipeline. It creates the keyboard's
`ShrotaVoiceController` and gives it the keyboard's own runtime, `ShrotaPlatform`, seen through
a thin wrapper (`VoiceBenchRuntime`):

- the microphone is the production audio source. The wrapper counts the samples the pipeline
  reads and, only while **Keep audio** is on, copies them;
- the model is the production model. The wrapper adds up the time spent inside it;
- everything in between (capture thread, queue, voice activity detection, segmentation, decoder,
  word-boundary rules) is the production `ShrotaDictationCore`, untouched;
- the text is committed by the keyboard's `VoiceDictationWriter` with
  `VoiceTextProcessing.newComposer`, exactly as `VoiceInputPanel` wires it, writing into an
  empty "text field" instead of an editor.

For a replay the wrapper hands the pipeline a source that plays saved samples at the speed
they were recorded. No microphone is opened.

Two stages are reported:

| Stage | What it is |
| --- | --- |
| `raw` | The segments the controller delivered (live segmentation, lexicon-aware decoder and word-boundary rules), joined by one space, before the grammar and punctuation stage. |
| `live` | What the keyboard would have committed into an empty text field, including the closing mark and the trailing space the writer adds. |

**The `raw` of this utility is not the `raw` of the desktop harness.** The harness calls the
greedy CTC output of a whole clip `raw`. The controller does not expose that text, so the two
are not comparable. Compare `live` with `live`.

## The screen

Everything is on one scrolling page, in the order you use it.

1. **Sentence.** Pick a prompt from the bundled recording manifest
   (`akshar-realworld` version `0.1.0`, 668 prompts) with a split and a category filter and
   Previous, Random and Next, or switch to **Free text** and type or paste any sentence. The
   prompt id and the position (for example `12 of 202`) are shown. When the manifest gives a
   reading-aloud form (numbers, abbreviations) it is shown under the sentence.
2. **Speaker and conditions.** All optional outside collection mode: a speaker code (letters,
   digits, hyphen and underscore, at most 16 characters, for example `S07`; never a name), a
   condition `c0` to `c6` and a device class, as defined in
   [`PROTOCOL.md`](../../benchmarks/voice/recording/PROTOCOL.md).
3. **Keep audio.** Off by default. See [Privacy](#privacy).
4. **Record / Stop / Cancel**, a level meter fed by the controller's own level, and the elapsed
   time. Stop commits what was said. Cancel discards the attempt. The dictation also ends by
   itself after 8 seconds of silence or after 5 minutes, as in the keyboard.
5. **Result.** The expected sentence and the committed text, compared word by word:
   a wrong word is underlined, a missing word is struck through in the expected line and shown
   as `(-)` in the result, an added word carries a plus sign. Each mark also has its own colour
   (orange, blue, magenta; lighter shades in dark theme), and a legend sits under the
   comparison. Below it: WER and CER with substitutions, insertions and deletions, in a
   **Normalised** and a **Strict** view.
6. **Before and after the text stage.** The raw recogniser text with its own WER and CER, how
   many words the text stage fixed and broke, whether it helped or hurt, and each changed word
   (`FIXED`, `BROKE`, `CHANGED, STILL WRONG`).
7. **Timing and memory** of the attempt. See [the numbers](#what-the-numbers-mean).
8. **Repeated attempts.** Read the same sentence again and every attempt is listed with its
   result. Mean, minimum, maximum and sample standard deviation of the error rates and times
   are shown, and how often the transcripts differed. Tap a row to see that attempt.
   **Mark void** takes a misread attempt out of the statistics and out of the export; it stays
   in the list and in the CSV.
9. **Replay kept audio** runs the pipeline again on the saved audio of an attempt, so the same
   audio can be tried on another build. **Replay a WAV file** does the same for a 16 kHz mono
   16-bit file you pick; other formats are refused, nothing is resampled. Replays are listed and
   exported apart from live readings: a replay is the same audio again, not another reading.
10. **Export**, **Unload the model** (the next attempt is a cold start) and **Forget the
    results of this session**.
11. **Collection mode.** See [below](#collection-mode).

## Privacy

- **By default nothing is kept.** No audio is copied anywhere and no transcript is written to
  storage. Results exist only in memory.
- **Closing forgets.** The Back button (or Close) ends the screen and the results are gone. If
  you leave with Home the screen stays open in the background with its results in memory until
  you come back or Android ends the app.
- **Keep audio** is a switch, off by default, with its explanation next to it. While it is on,
  each finished take is saved as a WAV file, with one small text file describing it, in the
  app's private no-backup storage (`no_backup/voice-bench/`). Those files stay on the phone,
  also after the screen is closed, until you tap **Delete all**. The screen always shows how
  many there are and how much space they take. They are not included in Android backups.
  A cancelled attempt saves nothing.
- **Exporting recordings** asks for confirmation every time, and then for a folder in the
  system file picker. The utility cannot write anywhere you did not pick. Exporting does not
  delete the copies on the phone.
- **Exporting results** also goes through the system file picker. The files contain the
  transcripts of the scored attempts.
- **No network.** No edition has the `INTERNET` permission and the utility adds none. There is
  no upload, no share button, no analytics.
- **No logging.** Neither text nor audio is written to logcat.
- **Anonymous.** Exports describe the phone only by `Build.MANUFACTURER`, `Build.MODEL`,
  `Build.VERSION.SDK_INT` and the Android version. No serial number, Android ID, account or
  name is read. The session code is five random characters and is not derived from anything.
- **Microphone.** It is opened only by a tap on Record. It is released on Stop, on Cancel, when
  the screen is paused for any reason (the attempt is then discarded) and when it is closed.
  The permission is asked from this screen on the first tap on Record; recording then needs a
  second tap, so that the measured time does not contain the permission dialog.

## What is exported

**Export results** creates a folder `akshar-voice-bench-results-<session>-<date>-<time>` with:

| File | Content |
| --- | --- |
| `hyp-live.jsonl` | One `akshar.voice.hyp/1` line per scored live attempt on a manifest prompt, stages `raw` and `live`. |
| `hyp-replay.jsonl` | The same for replays. Only written when there are any. |
| `hyp-live-freetext.jsonl`, `hyp-replay-freetext.jsonl` | The same for free-text sentences (dataset `akshar-android-freetext`, split `dev`). Only written when there are any. |
| `run-info.json` | Phone, build, git commit, model id and SHA-256, manifest version, normalisation version and fingerprint, counts, timing summaries, the list of what was not measured, and in collection mode the reading order. |
| `attempts.csv` | One row per attempt of the session, including void, cancelled and failed ones. |

In a hypothesis line `id` is the prompt id alone, because `voice_manifest_join.py` looks the
prompt up by it and the scorer groups repeated readings by it. What makes a line unique is
`meta.utterance` (`<prompt id>#a<attempt>.<seq>@<session>`). The condition is in
`meta.condition` and `meta.condition_tags`; `meta.tags` is left to the manifest join.

**Export kept recordings** creates a folder `akshar-voice-bench-recordings-<date>-<time>` with:

| File | Content |
| --- | --- |
| `audio/<split>/<speaker>/<prompt id>_<speaker>_<condition>_<device code>_t<take>.wav` | 16 kHz mono 16-bit PCM, exactly the samples the pipeline read. No trimming, gain or filtering. |
| `recordings.jsonl` | One `akshar.voice.recording/1` line per take. |
| `SHA256SUMS` | One `<hash>  <path>` line per file, for `sha256sum -c`. |

A missing speaker, condition or device class is written as `anon`, `cx` or `unk` in the file
name.

## Getting an export to a computer and scoring it

Pick a folder on the phone (for example `Download`) in the file picker, then copy it by cable:

```bash
adb pull /sdcard/Download/akshar-voice-bench-results-K7QMD-20270115-101500 ./bench-K7QMD
```

Do not send recordings through a chat app, email or a cloud drive
([protocol section 9](../../benchmarks/voice/recording/PROTOCOL.md)).

Score from the repository root:

```bash
# Manifest prompts: add the manifest's metadata, then score.
python3 -B benchmarks/voice/tools/voice_manifest_join.py bench-K7QMD/hyp-live.jsonl \
  --manifest benchmarks/voice/manifests/akshar-realworld-v0.1.0.jsonl \
  --out bench-K7QMD/joined-live.jsonl
python3 -B benchmarks/voice/tools/voice_score.py score bench-K7QMD/joined-live.jsonl \
  --run-info bench-K7QMD/run-info.json \
  --lexicon app/src/main/assets/ime/dict/ne_NP/akshar_ne_v1.tsv \
  --json-out bench-K7QMD/report.json --markdown-out bench-K7QMD/report.md

# Free text has no manifest entry: score it as it is.
python3 -B benchmarks/voice/tools/voice_score.py score bench-K7QMD/hyp-live-freetext.jsonl \
  --run-info bench-K7QMD/run-info.json \
  --json-out bench-K7QMD/report-freetext.json --markdown-out bench-K7QMD/report-freetext.md
```

Score `hyp-replay.jsonl` the same way, into its own report. Do not put live readings and
replays into one report.

Check exported recordings before using them:

```bash
cd akshar-voice-bench-recordings-20270115-103000 && sha256sum -c SHA256SUMS
```

## What the numbers mean

**The number of record is the exported file scored by `voice_score.py`.** The screen computes
its numbers with a Kotlin port of `voice_normalize.py` version `1.0.0` and of the scorer's
alignment. A unit test holds the port to the scorer's pinned behaviour fingerprint and to the
scorer's output on all 668 prompts, but the screen is a convenience for the person holding the
phone, not a report.

- **Normalised** is the scorer's `normalized` profile: punctuation and the listed spelling
  variants are not counted. **Strict** is the `strict` profile: Unicode form and spacing only,
  so punctuation counts. The screen does not show `lenient_orthography` or the
  `+variants` / `+spoken` views; the scorer does.
- The reference is the prompt's `text`. A sentence with numbers that is read aloud correctly
  can still show errors on the screen when the pipeline writes the number another way. The
  scorer's `normalized+spoken` view handles that.
- WER and CER are errors divided by the length of the reference, so they can exceed 100%. CER
  ignores spaces. One short sentence is a tiny sample: one wrong word in four is 25%.
- The text stage's fixed and broken words are counted in the normalised view only.

Timing uses one monotonic clock, `SystemClock.elapsedRealtimeNanos`.

| On screen | From | To |
| --- | --- | --- |
| Record tap to audio source open | tap on Record | the microphone (or replay source) is open |
| Record tap to first audio | tap on Record | the first 50 ms chunk is handed to the pipeline |
| Record tap to first preview | tap on Record | the first preview state seen on the main thread |
| Record tap to first finished segment | tap on Record | the first segment delivered |
| Stop tap to final text | tap on Stop | the end of the dictation, after the writer's closing mark |
| Finishing state to final text | the controller's "finishing" state | the end of the dictation |
| Audio length | | samples the pipeline read, divided by 16,000 |
| Model: cold / warm | | whether the pipeline had to open the model for this attempt, and how long the open call took |
| Acoustic model time | | time inside the model for this attempt, previews included |
| Acoustic model time / audio time | | the two numbers above divided |
| Text stage | | time inside the writer and composer calls |
| Peak Java / native heap | | highest of the readings taken about ten times a second |

What they do **not** mean:

- "Acoustic model time / audio time" is **not** the pipeline's real-time factor. Feature
  extraction, decoding and the text stage are not in it, and previews are (the pipeline runs
  the model several times over the same audio while you speak).
- "Stop tap to final text" exists only when the attempt ended by a tap on Stop. If silence or
  the end of a replay ended it, the value is `NOT_MEASURED`.
- A preview is seen through the controller's state flow on the main thread, so its time is
  late by up to about one screen frame, and a preview that is replaced before the screen sees
  it is missed. Short sentences often have no preview at all.
- "Cold" measures the model open call only. Loading the tokenizer and the lexicon is not
  included.
- The heap numbers are sampled Java and native heap of the whole app process, keyboard
  included. They are not the resident set size.
- If the keyboard loaded the model before the utility was opened, that model is not the
  instrumented one and "Acoustic model time" is `NOT_MEASURED`. Tap **Unload the model** and
  record again.
- A replay with a warm model shows what the same audio gives again. It does not show
  microphone startup.

## Not measured

Written as `NOT_MEASURED`, never as `0`. Each line names what production code would have to
expose.

| Value | Why | Hook that would be needed |
| --- | --- | --- |
| Feature extraction time, decoding time | `ShrotaRecognizer` keeps its timing private | a timing callback or counters on `ShrotaRecognizer` / `ShrotaDictationCore` |
| Whole-pipeline real-time factor, `live_total_ms` | needs the two values above | the same |
| Model ready time (tokenizer, lexicon and model together) | the controller does not say when loading finished | a "model ready" event from `ShrotaDictationCore` |
| Greedy CTC text of the clip (the harness's `raw`) | only finished segments are delivered | access to the log-probabilities or a greedy decode per segment |
| Exact preview times | previews are published as a state, which can skip values | a listener call per preview |
| Peak resident set size, CPU time | not sampled by the utility | none in production code; the utility would have to sample them itself |
| Battery and temperature | out of scope | |

The utility does not write `live_total_ms`, `decode_ms`, `features_ms` or `real_time_factor`
into its export, so the scorer reports them as not measured instead of treating a partial
number as the whole.

## Collection mode

Collection mode records prompts for the benchmark following
[`PROTOCOL.md`](../../benchmarks/voice/recording/PROTOCOL.md). Switching it on:

- forces **Keep audio** on, and says so in a coloured box at the top;
- hides everything the recogniser produces: no preview, no result, no error rates. The text is
  discarded when the attempt ends and is neither stored nor exported;
- asks for the speaker id (`spk-` and four digits), the speaker's split, the reading list
  (a sheet plus the core prompts, or the core prompts alone), the condition, the device class
  and the two answers from the consent sheet. Recording is refused until the speaker id,
  condition and device class are set and "agreed to benchmark use" is on;
- loads the reading list in the shuffled order of protocol section 3 (categories mixed,
  paragraphs spread out). The order depends only on speaker id, split and list, and is written
  to `run-info.json`;
- numbers the takes of a prompt `t1`, `t2`, ... and keeps all of them. On export the earlier
  takes get the status `superseded`.

Where the utility differs from the protocol, on purpose or because the protocol leaves it open:

- **The pipeline still runs.** The protocol says the recogniser is not run during a session.
  The utility captures audio through the production pipeline, because that is the path the
  keyboard uses, and throws the text away unseen. Nothing of it reaches the speaker or the
  files.
- **`recording_id` is `null`.** Only the person who assembles a recordings release can give
  numbers that are unique across phones.
- **`status` is `unchecked`** for a take nobody has listened to. The protocol lists only the
  values a checker sets; the checker replaces it.
- `read_as_prompted`, `said`, `flags` and `checked_by` are left empty for the checker.
- Each line has an extra `utility` object with the session code and how the take ended.
- The recordings file is written as `recordings.jsonl`; give it its release name when you
  assemble a release.
- Block C (spontaneous speech) has no special support. Use **Free text** outside collection
  mode with **Keep audio** on.

## Updating the bundled prompt list

The prompt list is a byte copy of the manifest. When the manifest version changes:

```bash
cp benchmarks/voice/manifests/akshar-realworld-vX.Y.Z.jsonl app/src/debug/res/raw/voicebench_prompts.jsonl
python3 -B tools/voicebench/parity_hashes.py
```

Then set `VoiceBenchPrompts.MANIFEST_VERSION`, and paste the printed digests into
`VoiceBenchParityTest`. The unit tests fail until the copy, the version and the digests agree.

The list is a raw resource and not an asset, because every file under `assets/` of an APK must
be covered by `docs/ASSET_PROVENANCE.json`, which describes what ships to users. The manifest
is CC0-1.0 (see [`benchmarks/voice/manifests`](../../benchmarks/voice/manifests/README.md)).

If the scorer's normalisation changes, `VoiceBenchNormalizerTest` fails: port the change to
`VoiceBenchNormalizer` and update its version.

## Code and tests

| File (`app/src/debug/kotlin/dev/patrickgold/florisboard/voicebench/`) | Role |
| --- | --- |
| `VoiceBenchNormalizer.kt` | port of `voice_normalize.py` 1.0.0 |
| `VoiceBenchMetrics.kt` | alignment, WER, CER, word diff, text-stage effect, spread, consistency |
| `VoiceBenchPrompts.kt` | manifest, filters, reading sheets, reading order, conditions |
| `VoiceBenchAudio.kt` | WAV, tee source, replay source |
| `VoiceBenchRuntime.kt` | the wrapper around the production runtime |
| `VoiceBenchSession.kt` | attempt state machine, attempts, repeat statistics |
| `VoiceBenchExport.kt` | JSONL, run info, CSV, recording lines, checksums |
| `VoiceBenchAudioStore.kt` | the kept takes on the phone |
| `VoiceBenchFormat.kt` | how numbers are written on the screen |
| `VoiceBenchHost.kt`, `VoiceBenchSaf.kt`, `VoiceBenchActivity.kt`, `VoiceBenchScreen.kt` | Android and Compose |

The first nine files hold all logic and no Android UI type. Their tests are in
`app/src/testDebug/kotlin/.../voicebench/` and run in CI with
`:app:testOfflineDebugUnitTest`, `:app:testVoiceDebugUnitTest` and `:app:testFullDebugUnitTest`.
`VoiceBenchPipelineTest` runs the production `ShrotaDictationCore` and `VoiceDictationWriter`
behind the wrapper with a scripted microphone and model, and checks that a kept live attempt
and its replay give the pipeline the same samples and get the same text.
`VoiceBenchPackagingTest` fails if the debug manifest declares a permission or a second
component, or if any file outside the debug source sets mentions the utility.
