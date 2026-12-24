# Spoken number benchmark

How well does the keyboard's voice typing write a spoken Nepali number? This folder holds the scorer
and the tools that audit the data and define the splits. Results are in
[`benchmarks/reports/shrota-numbers.md`](../reports/shrota-numbers.md).

**No audio and no transcript of the dataset is in this repository, and none may be committed.** The
tools read a folder outside the working tree and write their tables outside it too.

## The data

| | |
| --- | --- |
| Source | <https://huggingface.co/datasets/Bibek1129/nepali-number-speech-to-text>, revision `c4f54cae` |
| File | one parquet, 771,769,183 bytes, SHA-256 `5ed9b605...cda6c` (full value in `train.sha256` next to the download) |
| Licence tag | `apache-2.0` on the dataset card |
| Card | metadata only: no description, no speaker list, no statement of consent, no recording method |
| Rows | 21,274: 1,115 recordings, 16,162 augmented copies of them, 3,997 sequences built from both |
| Numbers | 0 to 100, every value, bare cardinals only; transcripts are Devanagari digit strings |

What the licence tag covers and what it does not is written down in the report. In short: the tag
permits use, change and redistribution of the files; it says nothing about who spoke or whether they
agreed, so the audio stays out of the repository, out of the app and out of anything published.

## What is measured

- **Exact numerical accuracy**: the share of clips whose output reads as exactly the spoken number
  (or numbers, in order). `पच्चीस`, `पच्चिस` and `२५` all count for 25: the question is the value, not the
  spelling. This is the main measure.
- **Word error rate**, separately. The dataset has no word transcripts, so the reference words are the
  number engine's spelling of each value. The recognizer writes many numbers in digits, which this
  measure counts as errors; it is reported because the brief asks for it, next to a variant that folds
  spelling differences between number words.
- **What went wrong**, per size of number (0 to 9, 10 to 99, 100 and over): a different number, the right
  letters with wrong word boundaries, words that are no number, nothing at all.
- **What the segmenter did**: segments per clip, forced splits, clips that produced no segment.

Three places in the pipeline are scored: the raw model output, the recognizer's live output and the
text the keyboard would commit.

## Splits

Defined once by `tools/make_splits.py`, before any recognizer output was looked at, and never
recomputed (the tool refuses to overwrite its output):

- A take (one pass of one voice through the numbers) is the unit. Takes whose pitch and spectral
  centroid look like the same voice are kept on one side. This is an estimate from the signal: the
  dataset names no speakers.
- `dev`: takes 2, 3, 4, 5, 10, 13, 14. `test`: takes 0, 1, 6, 7, 8, 9, 11, 12.
- Every augmented copy is in the split of its recording.
- A sequence belongs to a side only when every piece of it was traced, by cross-correlation, to a clip of
  that side; all other sequences are excluded (3,539 of 3,997).
- `test` is decoded for the final table only. Everything is tuned on `dev`.

Benchmark sets: `orig` (recordings), `aug4` (augmented copies 0 to 3 of each recording), `augall`,
`seq` (the sequences that are pure dev or pure test). Recordings and augmented copies are always
reported as separate rows.

## Tools

Python 3 with `numpy` and `pyarrow`, and `ffmpeg` for decoding. All paths are arguments.

| Tool | What it does |
| --- | --- |
| `tools/dump_meta.py` | one line per row of the parquet: file name, transcript, size, SHA-256 |
| `tools/decode_all.py` | every clip to 16 kHz mono WAV, with the properties of the source audio |
| `tools/features.py` | per clip: level, where the speech sits, pitch, spectral centroid (estimates) |
| `tools/seqcomp.py` | which clips each sequence is built from (normalised cross-correlation) |
| `tools/audit.py` | the audit tables: classes, coverage, encodings, takes, augmentation, sequences |
| `tools/make_splits.py` | the splits and the layout the voice benchmark reads |

## Running

The voice benchmark reads a split as `--dataset numbers:<root>:<split>` (same layout as FLEURS:
`<root>/<split>.tsv` and `<root>/audio/<split>/<split>/*.wav`). Then:

```bash
# hypotheses of the shipped pipeline (see benchmarks/shrota/README.md for the full command)
ShrotaBench --dataset numbers:<harness>/orig:dev --no-previews \
  --text-stage shrotabench.ShrotaBenchAksharTextStage --hyp-out orig-dev.jsonl
# the number table
NumberBench --table <splits>/orig.dev.tsv --hyp orig-dev.jsonl --stage raw,live,punct --by take
```

`NumberBench.kt` needs only the core library on its class path. `--examples N` prints outputs and
`--clips-out <file.tsv>` writes one line per clip and stage (expected values, outcome, how each word
was read, the text); both are refused for any split but `dev`.

Every number from these tools is a desktop or single-board-computer number. None is an Android number.
