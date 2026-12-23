# Recording protocol for the Akshar real-world speech benchmark

This document says how the prompts in `../manifests/akshar-realworld-v0.1.0.jsonl` are to be
recorded, stored, checked and counted.

**Status: plan only.** No recording has been made under this protocol. No speaker has been
recruited. Every number in this document about speakers, recordings or minutes is a target or
an estimate, and each is marked as such. Nothing here is a result.

## 1. Short version

1. A volunteer reads the consent text (`CONSENT.md`), agrees, and gets an anonymous speaker id.
2. The coordinator assigns the speaker to one split (`test`, `dev` or `validation`) and one
   reading sheet before any recording.
3. The speaker reads the prompts of that sheet into the keyboard's developer benchmark
   utility. The recogniser's output stays hidden.
4. The speaker reads 13 core prompts again under five other conditions (fan, traffic, phone at
   arm's length, fast speech, natural pauses).
5. A second person listens to every recording and confirms that the prompt was read as
   written, or writes down what was actually said.
6. Audio stays outside Git. Each file gets a SHA-256 and one line in the `recordings` file.
7. Numbers are reported only when the minimum amounts in section 13 are met.

## 2. Speakers

### Target

20 to 30 adult speakers, collected over time. Recording happens in batches as volunteers
become available. Nobody has to wait for all speakers before starting.

Recruitment targets for the full set (targets, not achieved figures):

- At least 40% women.
- At least one third whose first language is not Nepali (for example Maithili, Bhojpuri,
  Tharu, Tamang, Nepal Bhasa, Magar, Doteli, Limbu, Gurung, Sherpa, a Rai language).
- Speakers who grew up in at least four of the seven provinces. Not more than half from the
  Kathmandu valley.
- At least three age bands.

The report must state the actual mix. If a target is missed, say so. Do not describe the set
as covering "regional accents" unless it does.

Speakers must be 18 or older. Nobody is pressed to take part.

### What is stored about a speaker

Only what the speaker sheet (`speaker-sheet.csv`) has columns for:

- An anonymous id: `spk-0001`, `spk-0002`, and so on, given in order of enrolment.
- Age band: `18-24`, `25-34`, `35-44`, `45-54`, `55-64`, `65+`.
- Gender, only if the speaker wishes to give it. Blank is a valid answer.
- First language. Other languages spoken daily, if the speaker wishes.
- District and region where the speaker grew up.
- How the speaker describes their own accent, in their own words (for example "पूर्वेली",
  "काठमाडौँको", "तराईको").
- The split, the reading sheet, the consent answers and their date.

Not stored anywhere: name, phone number, email, address, employer, photo, or any document
that links the id to a person. The speaker gets their id on a slip of paper. They quote the id
if they later withdraw. If they lose it, the coordinator may still remember who they are, but
no file may record it.

The filled speaker sheet is personal data of a mild kind (a district, an age band and a first
language can point to one person in a small community). It is kept outside Git, next to the
audio. Only the empty template is in the repository. For any public release, replace the
district by the province and drop the self-described accent unless at least five speakers
share the same value.

### Assigning speakers to splits

A speaker belongs to exactly one split, for ever. A speaker's voice in `test` must never have
been heard while tuning.

1. The owner, anyone who works on the recogniser, and anyone whose voice was used in earlier
   informal tests go to `dev`. They are outside the pattern below.
2. People who live in the same household go to the same split.
3. Everyone else is assigned in order of enrolment with this repeating pattern of ten, run
   separately for women, for men, and for speakers who gave no gender or another answer:

   `test, dev, test, validation, test, dev, test, validation, test, dev`

   That gives 5 test, 3 dev and 2 validation speakers in every ten. With 24 speakers it gives
   about 12 test, 7 or 8 dev and 4 or 5 validation.
4. If all speakers from one region or one first language would land in one split, the
   coordinator may move the **next** such speaker to another split by hand. This is done
   before that speaker records anything, and it is written in the `notes` column.
5. The split is never changed after the speaker's first recording.

### Fewer speakers than the target

| Speakers recorded | What to do |
| --- | --- |
| 1 to 9 | Pilot. Use the pattern from the first volunteer. Use the pilot to fix the procedure and the utility. Any figure is labelled "pilot, N speakers" and is not a benchmark result. Test recordings are stored and not looked at. |
| 10 to 19 | The pattern gives at least 5 test speakers. A headline test figure may be reported if section 13 is met, with the speaker count beside it. Per-accent and per-region figures are not reported. |
| 20 to 30 | Full reporting, including per-condition and per-category figures where section 13 allows. |

Never fill a gap by letting one person record under two ids, by moving a dev speaker to
`test`, or by synthetic speech.

## 3. What each speaker reads

Prompts with the tag `condition_matrix` are the **core prompts**: 13 in each split, one from
each category. Every speaker of a split reads all 13 core prompts of that split.

All other prompts of a split are divided into **reading sheets**, so that one session stays a
reasonable length and every prompt still gets several readers.

Rule for sheets: take the prompts of one split that are not core prompts. Inside each category,
order them by `id` and number them 0, 1, 2 and so on. The sheet of a prompt is that number
modulo the number of sheets, plus 1.

| Split | Sheets | Prompts per sheet | Words per sheet | Core prompts |
| --- | ---: | --- | --- | ---: |
| `test` | 4 | 84, 81, 77, 73 | 784, 683, 693, 630 | 13 (121 words) |
| `dev` | 3 | 68, 62, 59 | 649, 533, 541 | 13 (104 words) |
| `validation` | 2 | 64, 61 | 523, 432 | 13 (112 words) |

Every sheet has prompts from all 13 categories. Speakers of a split get sheets in rotation
(first speaker sheet 1, second speaker sheet 2, and so on, then back to sheet 1).

A session has up to three blocks:

- **Block A, baseline.** The speaker's sheet plus the 13 core prompts, in a quiet room, phone
  near, normal speed. At most 97 recordings.
- **Block B, conditions.** The 13 core prompts again under conditions C1 to C5 (section 4).
  65 recordings.
- **Block C, spontaneous speech (optional).** Section 11.

With 12 test speakers, each test prompt outside the core is read by 3 speakers and each core
test prompt by 12. With 10 speakers in total (5 test), every test prompt has at least one
reader and sheet 1 has two.

Planned totals, if every speaker does blocks A and B (targets, nothing recorded yet):

| Speakers (test / dev / validation) | Block A recordings | Block B recordings | Total |
| --- | ---: | ---: | ---: |
| 10 (5 / 3 / 2) | 843 | 650 | 1,493 |
| 24 (12 / 7 / 5) | 2,017 | 1,560 | 3,577 |

Length of a session: `NOT_MEASURED`. As a planning guess only, a test speaker's blocks A and B
contain about 1,400 words. At an assumed two words per second that is about 12 minutes of
speech, and probably 45 to 60 minutes with handling. Measure this in the pilot and replace the
guess. A speaker may split the session over two sittings. If time is short, the order of
priority is: block A, then C4 and C5 (no setup needed), then C1 and C3, then C2.

Prompts are shown in a shuffled order that mixes categories, with paragraphs spread out, so
that tiredness does not fall on one category. The order used is stored by the utility.

## 4. Condition matrix

Recording every prompt under every combination of noise, distance, speed and device would
need far more sessions than volunteers can give. The design is therefore: one baseline, then
one change at a time, on the 13 core prompts of the speaker's split.

| Id | Environment | Phone distance | Speed | Pauses | Read |
| --- | --- | --- | --- | --- | --- |
| `c0` | quiet room | near | normal | none | sheet and core |
| `c1` | fan noise | near | normal | none | core |
| `c2` | traffic noise | near | normal | none | core |
| `c3` | quiet room | arm's length | normal | none | core |
| `c4` | quiet room | near | fast | none | core |
| `c5` | quiet room | near | normal | natural | core |
| `c6` (optional) | traffic noise | arm's length | fast | none | core |

Definitions:

- **Quiet room.** Indoors, windows and doors closed, fan and TV off, nobody else talking.
- **Fan noise.** A ceiling or table fan running at a normal high setting in the same room.
  Note the kind of fan and the rough distance.
- **Traffic noise.** Next to an open window on a road with traffic, or on a roadside or bus
  stop. Stay safe. No music, radio or TV as the noise source, and no other person's words
  that can be understood: other people have not consented.
- **Near.** The phone held as people hold it when they dictate to a keyboard, roughly 20 to
  30 cm from the mouth, screen facing the speaker.
- **Arm's length.** The phone held with a straight arm, or lying on a table in front of the
  speaker, roughly 60 to 70 cm away.
- **Normal speed.** The speaker's own everyday pace.
- **Fast.** As the speaker talks when in a hurry. Still their own natural speech. Not a race.
- **Natural pauses.** The speaker says the sentence as if composing it while speaking:
  stopping to think, and using fillers such as `अँ` if that is what they do. Nobody is told
  where to pause. What was actually said is transcribed (section 10).

Because the same speaker reads the same 13 prompts under each condition, each condition can be
compared with the baseline as a paired difference. That needs far fewer recordings than
comparing different speakers.

Accent is not a condition a speaker can switch on. It is covered by who is recruited
(section 2) and reported from the speaker sheet.

## 5. Devices

Three device classes. The class is a property of the session and is written in every
recording line together with the exact model.

| Class | Code in file names | Rough description |
| --- | --- | --- |
| `low_end` | `low` | Entry-level Android phone, 4 GB of RAM or less. |
| `mid_range` | `mid` | The common middle of the market, 6 to 8 GB of RAM. |
| `flagship` | `flag` | A top model of its generation. One such device is enough. |

The coordinator decides the class and records the model name and Android version, so the
class can be reviewed later.

- A speaker records a whole session on one phone, their own or one that is lent.
- Aim for about a third of the speakers of each split in each class. Report the actual mix.
- **Device sub-study.** At least three test speakers and two dev speakers also read the 13
  core prompts at `c0` on all three device classes. Same speaker, same prompts, different
  phone: this separates the effect of the microphone from the effect of the speaker.

### Capture path

Recordings are made with the developer-only voice benchmark utility of the keyboard (the
internal testing utility in the owner's request, built separately). This matters: the audio
must pass through the same microphone path as real voice typing.

What this protocol needs from the utility:

- Audio captured with the same audio source and settings as production voice typing,
  16 kHz, mono, 16-bit PCM, saved as uncompressed WAV.
- No processing after capture: no trimming, no gain change, no noise removal, no re-encoding.
- A collection mode that shows the prompt `text`, and under it the `spoken` reading when the
  prompt has one, and that **hides the recogniser's output** from the speaker.
- Fields for speaker id, condition, device class and take number, and a retake button.
- Audio is kept only after explicit consent, and export needs a deliberate action.
- No network use.

Until that utility exists, recordings made with another recorder app are not part of this
benchmark. They may be kept as dev material with `capture_path` set to `other`.

## 6. Running a session

1. Read the consent text with the speaker. Record their answers in the speaker sheet. Give
   them their id slip.
2. Fill the speaker sheet row. Assign the split and the sheet (section 2 and 3).
3. Explain the reading:
   - Speak as you would when dictating a message to your phone. Do not speak "for the
     machine".
   - Do not say punctuation marks aloud.
   - Read numbers the way you normally say them. The line under the prompt shows one usual
     reading. Another natural reading is fine.
   - Say English words the way you normally say them inside Nepali.
   - Do not say your name, phone number, address or anything private.
   - If you stumble, carry on. If you want to say it again, ask straight away.
4. Record block A. Then block B, changing one thing at a time as in section 4.
5. Copy the files from the phone to the computer by cable. Do not send them through a chat
   app, email or a cloud drive.
6. Compute checksums and write the recording lines (sections 8 and 9).

The recogniser is not run during a session, and its output is not shown to the speaker or to
the person who checks the recordings. People adapt their speech very quickly when they see
what the machine got wrong, and that would make the benchmark too easy.

### Retakes

A retake is allowed only when the speaker asks for it immediately, or when there was a
technical fault or an interruption (a phone call, someone walking in). It is never offered
because a reading sounded unclear or hard. All takes are kept and numbered `t1`, `t2`. The
last take of a prompt and condition is the one that is scored. The others get status
`superseded`.

## 7. File naming and layout

```
<data root>/akshar-realworld/
  audio/<split>/<speaker_id>/<prompt_id>_<speaker_id>_<condition>_<device code>_t<take>.wav
  recordings/akshar-realworld-recordings-v<manifest version>-r<NN>.jsonl
  speakers/speaker-sheet.csv
  SHA256SUMS
```

Example of a file name (made up): `audio/test/spk-0007/rw-000629_spk-0007_c1_mid_t1.wav`

The data root is outside the Git repository. On the development machine the agreed place is
`/home/blackkspydo/data/.shrota-bench-data/`.

`r01`, `r02` and so on are releases of the recordings file. A release is a frozen list: later
batches make a new release and do not edit an old one. Every report names the manifest version
and the recordings release it used.

## 8. The `recordings` file

One JSON object per line, UTF-8, one line per take. The contract lists the minimum content
(prompt id, anonymous speaker id, split, device class, environment, speaking speed, audio file
name and SHA-256, consent flags). This protocol adds the fields needed to apply its rules. The
schema name `akshar.voice.recording/1` is proposed here.

| Field | Values |
| --- | --- |
| `schema` | `akshar.voice.recording/1` |
| `recording_id` | `rec-` and six digits, unique |
| `prompt_id` | id from the manifest |
| `manifest_version` | for example `0.1.0` |
| `speaker_id` | `spk-` and four digits |
| `split` | the speaker's split; must equal the prompt's split |
| `condition` | `c0` to `c6` |
| `environment` | `quiet`, `fan`, `traffic` |
| `mic_distance` | `near`, `arm_length` |
| `speaking_speed` | `normal`, `fast` |
| `pauses` | `none`, `natural` |
| `device_class` | `low_end`, `mid_range`, `flagship` |
| `device_model`, `android_version` | as shown by the phone |
| `capture_path` | `keyboard_utility`, `other` |
| `sample_rate_hz`, `channels`, `bits_per_sample` | `16000`, `1`, `16` |
| `audio_file` | path below the data root |
| `audio_sha256` | SHA-256 of the WAV file |
| `audio_sec` | length in seconds |
| `take` | 1, 2, ... |
| `recorded_on` | date only, `YYYY-MM-DD` |
| `consent` | `version`, `benchmark_use` (true or false), `public_release` (true or false) |
| `status` | `accepted`, `rejected`, `superseded`, `withdrawn`, `excluded_unclear` |
| `reject_reason` | empty unless rejected |
| `read_as_prompted` | true or false, set by the checker |
| `said` | `null` when read as prompted; otherwise what was actually said (section 10) |
| `flags` | list, for example `clipped`, `low_volume`, `hesitation`, `self_correction` |
| `checked_by` | anonymous checker ids, for example `chk-01` |
| `notes` | free text, no personal details |

The reference used for scoring a recording is `said` when it is not null, and the prompt's
`text` otherwise.

### Example lines (fictional)

**The two lines below are invented to show the format. They do not describe real recordings,
real speakers or real devices. The hashes are placeholders. They are printed on several lines
here for reading; the real file has one line per recording.**

```json
{"schema": "akshar.voice.recording/1", "recording_id": "rec-000001",
 "prompt_id": "rw-000629", "manifest_version": "0.1.0",
 "speaker_id": "spk-0007", "split": "test",
 "condition": "c1", "environment": "fan", "mic_distance": "near",
 "speaking_speed": "normal", "pauses": "none",
 "device_class": "mid_range", "device_model": "EXAMPLE-PHONE-M", "android_version": "14",
 "capture_path": "keyboard_utility",
 "sample_rate_hz": 16000, "channels": 1, "bits_per_sample": 16,
 "audio_file": "audio/test/spk-0007/rw-000629_spk-0007_c1_mid_t1.wav",
 "audio_sha256": "0000000000000000000000000000000000000000000000000000000000000000",
 "audio_sec": 4.1, "take": 1, "recorded_on": "2027-01-15",
 "consent": {"version": "draft-0.1", "benchmark_use": true, "public_release": false},
 "status": "accepted", "reject_reason": "",
 "read_as_prompted": true, "said": null,
 "flags": [], "checked_by": ["chk-01"],
 "notes": "FICTIONAL EXAMPLE. Number read as बाह्र सय पचास, a listed alternative reading."}
{"schema": "akshar.voice.recording/1", "recording_id": "rec-000002",
 "prompt_id": "rw-000012", "manifest_version": "0.1.0",
 "speaker_id": "spk-0007", "split": "test",
 "condition": "c5", "environment": "quiet", "mic_distance": "near",
 "speaking_speed": "normal", "pauses": "natural",
 "device_class": "mid_range", "device_model": "EXAMPLE-PHONE-M", "android_version": "14",
 "capture_path": "keyboard_utility",
 "sample_rate_hz": 16000, "channels": 1, "bits_per_sample": 16,
 "audio_file": "audio/test/spk-0007/rw-000012_spk-0007_c5_mid_t1.wav",
 "audio_sha256": "1111111111111111111111111111111111111111111111111111111111111111",
 "audio_sec": 6.3, "take": 1, "recorded_on": "2027-01-15",
 "consent": {"version": "draft-0.1", "benchmark_use": true, "public_release": false},
 "status": "accepted", "reject_reason": "",
 "read_as_prompted": false, "said": "EXAMPLE: what the speaker actually said, written in Nepali, would go here",
 "flags": ["hesitation"], "checked_by": ["chk-01", "chk-02"],
 "notes": "FICTIONAL EXAMPLE. The speaker added a filler and changed one word, so the audio is kept and 'said' becomes the reference."}
```

## 9. Checksums, storage and privacy

- **Audio never goes into Git.** Not in a commit, not in an issue, not in a pull request, not
  in CI. The repository holds prompts, tools and documents only.
- **Nothing is uploaded anywhere without consent.** Recordings are not put on a cloud drive,
  a chat app, a file-sharing site or a public dataset host. Public sharing is possible only
  for recordings whose speaker ticked the separate public sharing box, and only after the
  owner decides to publish.
- Every WAV file gets a SHA-256 in its recording line and in `SHA256SUMS`. Before a scoring
  run, verify every file. A file whose hash does not match is not scored.
- Files are never edited. A corrected transcription changes the recording line in a new
  release of the recordings file, not the audio.
- Keep one offline backup on a disk the owner controls. Encrypt it if it leaves the house.
- Results exported from the utility or the scorer contain speaker ids only.
- No telemetry. The utility and the tools do not send audio or recognised text anywhere.

### Withdrawal

A speaker can withdraw at any time by giving their id. Then:

1. Delete all audio files of that speaker, including backups.
2. In the next release of the recordings file, set their lines to `withdrawn` and remove the
   file name and hash. Remove their row from the speaker sheet.
3. Recompute reports from then on without them.

Figures already published as totals cannot be taken back, and copies of publicly shared audio
that other people already hold cannot be recalled. The consent text says so.

## 10. Accepting, rejecting and checking recordings

Every recording is listened to once by a checker: a fluent Nepali speaker who is not the
person recorded. The checker sees the prompt, hears the audio, and does **not** see any
recogniser output.

### Reject only for these reasons

- The file is empty, corrupt, or not 16 kHz mono.
- Speech is cut off at the start or the end.
- Another person's words can be understood in the background.
- The speaker said something private (a name, a number, an address).
- Consent is missing or was withdrawn.
- The recording is of the wrong prompt and cannot be matched to another prompt of the
  speaker's own split.

A rejected recording keeps its line with `status: "rejected"` and the reason. Re-record it if
the speaker is still available.

### Never reject for these reasons

- The recogniser gets it wrong, or would probably get it wrong.
- A strong accent, fast or quiet speech, mumbling, a cough, a laugh.
- Noise that belongs to the condition.
- Hesitation, a repeated word, a self-correction.
- A misreading.

**Do not discard hard recordings.** They are the reason this benchmark exists. Removing them
would make the benchmark report a better recogniser than users have. Use `flags` to describe
them.

### Misreadings

If the speaker did not say exactly the prompt, **keep the audio and transcribe what was said.**

- Set `read_as_prompted` to false.
- Write in `said` the words actually spoken, using the same spelling and punctuation rules as
  the manifest (`docs/skills/nepali-byakaran`), with digits and English words written the same
  way as in the prompt's `text` wherever the speaker did say them.
- Fillers that were spoken (`अँ`, `अम्`) are written. A repeated or restarted word is written
  as often as it was said. A part nobody can make out is written `[अस्पष्ट]`.
- A different but natural reading of a number (for example `बाह्र सय पचास` for `१,२५०`) is
  **not** a misreading. Leave `read_as_prompted` true and mention the reading in `notes`.
- A regional pronunciation of the same word is not a misreading. A different word is.

A `said` transcription is written by the checker and confirmed by a second person. If they
disagree, section 11 applies.

All recordings under `c5` (natural pauses) are checked by two people, because the speaker is
expected to depart from the text.

## 11. Spontaneous speech and two-person transcription

Read speech is cleaner than real dictation. Block C is an optional step towards real use. It
is not part of manifest v0.1.0, and its prompts would need their own id series and manifest
file (a proposal, not yet in the contract).

- The speaker gets a few everyday topics and talks freely for 10 to 30 seconds on each, as
  if dictating a message. Examples: how you make tea; what you plan to do at the next
  festival; tell a friend you will be late and why; explain the way from a bus park to a
  market in a town you know.
- The speaker is reminded not to mention real names, numbers or addresses.

There is no reference text before the recording, so the reference is made afterwards:

1. **Two transcribers work independently.** Both are fluent Nepali speakers. Neither sees the
   other's text, and neither sees any recogniser output.
2. Both follow the same written guide: the byakaran skill for spelling and joining; write what
   was said, including fillers, repeats and false starts; `[अस्पष्ट]` for what cannot be made
   out; no correction of the speaker's grammar; numbers in digits where a person would type
   digits.
3. **Compare.** Normalise both texts with the scorer's normaliser and compare them.
   - Identical: accepted.
   - They differ only by an accepted spelling variant (the kinds listed in the manifest):
     accepted, using the preferred spelling.
   - Anything else is a disagreement.
4. **Resolve.** A third fluent speaker (the adjudicator) listens to the audio with both texts
   and decides. The decision and a short reason are recorded. If a new spelling question comes
   up, it is added to the guide so the next case is decided the same way.
5. If the adjudicator cannot decide what was said either, the recording gets status
   `excluded_unclear`. It is kept, not scored, and counted in the report.
6. **Report the disagreement.** State how many recordings had a disagreement and the word
   error rate between the two transcribers before resolution. A recogniser cannot be measured
   more precisely than people agree with each other.

The same two-person rule applies to every `said` transcription in section 10.

## 12. Order of work, so that results stay honest

1. Record. 2. Check and transcribe. 3. Freeze a recordings release with checksums.
4. Only then run the recogniser on it.

Nobody who tunes the recogniser listens to test audio or reads test hypotheses to find things
to fix. Test results are looked at as totals and by category. Error examples for debugging
come from `dev`.

## 13. Minimum amounts before a number is reported

### Why a minimum is needed

Word error rate (WER) is errors divided by reference words. With few words the figure moves a
lot by chance. If errors were independent, the 95% interval for a WER of `p` measured on `N`
words would be about

```
p ± 1.96 × sqrt(p × (1 − p) / N)
```

Errors are not independent. They come in runs inside an utterance, and some speakers are
much harder than others. The real interval is wider. Until it is measured, this protocol
**assumes** a design effect of 3, which means the interval is about 1.7 times wider than the
formula says. This factor is an assumption for planning, not a measurement. Replace it with
the bootstrap interval once recordings exist.

Half-width of the 95% interval at a WER of 20% (calculated from the formula, not measured):

| Reference words | If errors were independent | With the assumed design effect of 3 |
| ---: | ---: | ---: |
| 500 | ± 3.5 points | ± 6.1 points |
| 1,000 | ± 2.5 points | ± 4.3 points |
| 2,500 | ± 1.6 points | ± 2.7 points |
| 2,911 (every test prompt once) | ± 1.5 points | ± 2.5 points |
| 5,000 | ± 1.1 points | ± 1.9 points |
| 8,700 (every test prompt three times) | ± 0.8 points | ± 1.5 points |

At a WER of 30% the intervals are about 15% wider. At 10% they are about 25% narrower.

So a few hundred words cannot tell 20% from 25%. About 2,500 words can tell differences of
roughly 3 points. That is the reason for the floor below.

The number of speakers matters as much as the number of words. Ten thousand words from two
speakers describe those two people. They say little about Nepali speakers in general.

### Rules

| What is reported | Minimum |
| --- | --- |
| Headline WER or CER on `test` | At least 5 test speakers, every test prompt recorded at least once at `c0` (328 prompts, 2,911 words), all recordings checked. With the split pattern this is reached at about 10 speakers in total. |
| A figure for one category | At least 50 accepted recordings from at least 5 speakers. For WER also at least 300 reference words. For `command`, whose prompts have one to four words, report the share of utterances that are exactly right, not WER. |
| A condition compared with baseline | The same core prompts from at least 5 speakers under both conditions, reported as a paired difference with its interval. |
| A figure for one device class | At least 5 speakers in that class, or the device sub-study with at least 3 speakers reported as a paired difference. |
| A figure for one accent, region or first language | At least 5 speakers in the group. Smaller groups are not reported separately, for accuracy and for privacy. |
| One pipeline version compared with another | The same recordings for both, a paired bootstrap interval of the difference, and a claim of improvement only if that interval does not include zero. |

Five speakers is a floor chosen by judgement. Below it, one unusual voice decides the result.
It is not a guarantee that the figure holds for all speakers. The target remains 20 to 30.

Below a minimum, write the count and "too few to report". Do not print the figure with a
warning beside it, because figures get copied without their warnings.

### How every reported figure is presented

- With the number of speakers, recordings and reference words it rests on.
- With a 95% bootstrap interval. Resample speakers when there are at least 10 in the split.
  With 5 to 9, resample utterances and say that the interval does not cover the difference
  between speakers.
- With the manifest version, the recordings release, and the split.
- With the count of rejected, withdrawn and `excluded_unclear` recordings.
- `dev` figures are labelled as tuning-set figures. The owner's manual samples are in `dev`.
- A figure for numbers and dates states which number normalisation was used.
- Anything not measured is written `NOT_MEASURED`.
