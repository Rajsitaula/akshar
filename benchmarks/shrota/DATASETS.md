# Speech data for the Shrota benchmark

No audio and no transcript file is stored in this repository, and none may be committed. The
benchmark reads data from a folder outside the working tree. This page says where each set comes
from, how to lay it out, and what its numbers can and cannot tell you.

## 1. The nine upstream sample clips

| | |
| --- | --- |
| Source | `samples/` in the upstream repository, <https://github.com/NikitHamal/asr> (checked at commit `53151b0`) |
| Size | 9 clips, 47 s, 66 reference words |
| Format | 16 kHz mono 16-bit WAV, references in `samples/samples.json` |
| Contents | 3 FLEURS test clips, 3 OpenSLR 54 clips, 3 Common Voice 17 clips |
| Harness name | `--dataset upstream:<clone>/samples` |

Nine clips are a smoke test. One word is 1.5 points of word error rate, so differences between
systems on this set are not evidence of anything by themselves. The three FLEURS clips are also
part of the FLEURS test split below.

## 2. FLEURS, Nepali (`ne_np`)

| | |
| --- | --- |
| Source | <https://huggingface.co/datasets/google/fleurs>, folder `data/ne_np` |
| License | CC BY 4.0 (Google Research, "FLEURS: Few-shot Learning Evaluation of Universal Representations of Speech") |
| Splits used | `dev`: 305 clips, 146 sentences, 3,265 s. `test`: 726 clips, 343 sentences, 8,224 s |
| Format | 16 kHz mono 32-bit float WAV, read speech, several speakers per sentence |
| Harness name | `--dataset fleurs:<root>:dev` or `--dataset fleurs:<root>:test` |

Fetch (plain anonymous downloads, about 590 MB together):

```bash
ROOT=<a folder outside the repository>
BASE=https://huggingface.co/datasets/google/fleurs/resolve/main/data/ne_np
mkdir -p "$ROOT/dl" "$ROOT/audio/dev" "$ROOT/audio/test"
for split in dev test; do
  curl -fL -o "$ROOT/$split.tsv" "$BASE/$split.tsv"
  curl -fL -o "$ROOT/dl/$split.tar.gz" "$BASE/audio/$split.tar.gz"
  tar -xzf "$ROOT/dl/$split.tar.gz" -C "$ROOT/audio/$split"
done
```

Resulting layout, which is what the harness expects:

```
<root>/dev.tsv                  <root>/test.tsv
<root>/audio/dev/dev/*.wav      <root>/audio/test/test/*.wav
```

SHA-256 of the files used for the numbers in `benchmarks/reports/shrota-asr-accuracy.md`:

| File | SHA-256 |
| --- | --- |
| `dev.tsv` | `af9cbf48a74e91d313d25452fa4be46e612887503233e34b21d403f91991203b` |
| `test.tsv` | `49c316f56b01887cd581f701b913545a42dcf22ca00af8cb306b9e25066cebbf` |
| `audio/dev.tar.gz` | `fc1e048e8a56c2c48e882dbdafc378019c1ef3f5f29b2d700608bf9f2e203908` |
| `audio/test.tar.gz` | `29b05fe545d9d8595f190f598573605cc1554a6351fad82cca02b7f8ad17bf15` |

### Columns and references

Each TSV row has seven tab-separated columns: sentence id, WAV file name, raw transcription,
normalized transcription, the normalized transcription split into characters, sample count, and
speaker gender.

- The harness scores against column 4, the normalized transcription. It keeps column 3, the raw
  transcription with punctuation and original digits, in memory for every clip so that a text stage
  (grammar, punctuation) can be scored against it later.
- Column 4 is not fully normalized. 114 of the 726 test rows and 47 of the 305 dev rows still end
  in a danda (`।`), and Latin words are lower-cased. The harness therefore normalizes both the
  reference and the hypothesis the same way before scoring: Unicode NFC, lower case, every
  punctuation mark and symbol (`\p{P}`, `\p{S}`) replaced by a space, runs of spaces collapsed.
  Nothing else is changed: no numeral conversion, no spelling folding.
- Several speakers read the same sentence, so a sentence id is not a recording id. Hypothesis files
  use `<sentence id>:<wav file stem>` as the id and carry the bare sentence id in
  `meta.sentence_id`.
- About 2% of the reference words (107 of 5,216 in dev) contain a character the model's vocabulary
  cannot produce, mostly ASCII digits. The model can never get those words right, and they are
  kept in the score.

### How to use the splits

- `dev` is for choosing settings. `ShrotaBench --tune` refuses to run on anything else.
- `test` is for reporting only. Every decoder and segmentation setting in the app was fixed on
  `dev` before `test` was decoded for the first time.
- No clip is removed for being hard, noisy or long.

### What these numbers are worth

FLEURS is in-domain for this model. The upstream `LICENSE-MODELS.md` (section "Training data",
upstream commit `6fb63be9`; the copy bundled with the app is older and has no such section) says
the Shrota acoustic models were trained on OpenSLR 54, FLEURS and IndicVoices. It does not name
splits. The upstream repository also publishes FLEURS test scores as its benchmark
(`model_tiny_v8/bench.json`: 726 clips, greedy 33.65% WER). A model usually does better on data like
its training data than on a stranger's voice in a room, so FLEURS word error rates are likely to be
optimistic for real dictation on a phone. FLEURS is read speech recorded close to the microphone;
it has no hesitations, no code-switching, and little background noise.

Use FLEURS to compare two versions of the pipeline on the same audio. Do not quote it as the
accuracy a user will see.

## 3. Synthetic conditions

`--noise-snr D` adds white noise at `D` dB below the clip's speech level, and `--gain-db D`
scales a clip. Both are synthetic: white noise is not traffic, a fan or other people talking, and
scaling a recording is not the same as speaking quietly or standing far away. Results from these
switches are always labelled SYNTHETIC and only show whether the pipeline breaks.

## 4. What is missing

There is no recording made on a phone with the keyboard's own microphone path, and no
conversational Nepali. Until such a set exists, the effect of a phone microphone, room echo and
natural speech on accuracy is `NOT_MEASURED`.
