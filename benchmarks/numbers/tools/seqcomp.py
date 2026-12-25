"""Which single-number clips is each sequence clip built from?

usage: seqcomp.py <wav dir> <rows.jsonl> <out.jsonl> [limit]
For every position of every sequence, every single-number clip of that number (original recordings and
augmented variants, all takes) is laid over the sequence audio by normalised cross-correlation, first on
audio reduced to 1 kHz (all candidates in one FFT), then the best two at 16 kHz. The best clip and its correlation are written.
A correlation near 1 means that clip is the source; a low one means nothing in the set matches there.
Resumable.
"""
import json, os, re, sys
import numpy as np

wav_dir, rows_path, out_path = sys.argv[1:4]
limit = int(sys.argv[4]) if len(sys.argv) > 4 else None
DEC = 16
SLACK = 800  # samples at 16 kHz either side of the expected start
SLACKC = SLACK // DEC
NFFT = 8192
FINE = 40    # samples either side of the coarse answer that the full-rate check looks at


def read_wav(path):
    with open(path, "rb") as f:
        data = f.read()
    return np.frombuffer(data[44:], dtype="<i2").astype(np.float32) / 32768.0


def coarse(x):
    n = len(x) // DEC
    return x[: n * DEC].reshape(n, DEC).mean(axis=1)


digits = str.maketrans("०१२३४५६७८९", "0123456789")
names = {}     # number -> clip names
spectra = {}   # number -> conj(rfft) of every candidate at 1 kHz
cums = {}      # number -> cumulative energy of every candidate at 1 kHz (for a piece cut short at the end)
clens = {}
sequences = []
pending = {}
for line in open(rows_path, encoding="utf-8"):
    row = json.loads(line)
    base = os.path.basename(row["file_name"])[:-4]
    m = re.fullmatch(r"(\d+)_(\d+)(?:_augmented_(\d+))?", base)
    if m:
        pending.setdefault(int(m.group(2)), []).append(base)
    elif base.startswith("sequence_"):
        sequences.append((base, [int(t.translate(digits)) for t in row["transcript"].split()]))
for value, bases in pending.items():
    cs = [coarse(read_wav(os.path.join(wav_dir, b + ".wav"))) for b in bases]
    names[value] = bases
    clens[value] = np.array([len(c) for c in cs])
    block = np.zeros((len(cs), NFFT), dtype=np.float32)
    cum = np.zeros((len(cs), int(clens[value].max()) + 1), dtype=np.float32)
    for i, c in enumerate(cs):
        block[i, : len(c)] = c
        cum[i, 1 : len(c) + 1] = np.cumsum(c.astype(np.float64) ** 2)
        cum[i, len(c) + 1 :] = cum[i, len(c)]
    cums[value] = cum
    spectra[value] = np.conj(np.fft.rfft(block, axis=1)).astype(np.complex64)
sequences.sort(key=lambda s: int(s[0].split("_")[1]))
if limit:
    sequences = sequences[:limit]
part = os.environ.get("SEQ_PART")  # "k/n": only every n-th sequence, starting at k
if part:
    k, n = map(int, part.split("/"))
    sequences = sequences[k::n]

done = set()
if os.path.exists(out_path):
    for line in open(out_path, encoding="utf-8"):
        done.add(json.loads(line)["clip"])
with open(out_path, "a", encoding="utf-8") as out:
    for base, values in sequences:
        if base in done:
            continue
        s = read_wav(os.path.join(wav_dir, base + ".wav"))
        sc = coarse(s)
        offset = 0
        picks = []
        for value in values:
            best = None
            if value in names:
                lo = max(0, (offset - SLACK) // DEC)
                hi = min(len(sc), lo + 2 * SLACKC + int(clens[value].max()) + 1)
                w = sc[lo:hi]
                wsum = np.concatenate([[0.0], np.cumsum(w.astype(np.float64) ** 2)])
                corr = np.fft.irfft(np.fft.rfft(w, NFFT)[None, :] * spectra[value], NFFT, axis=1)[:, : 2 * SLACKC + 1]
                lags = np.arange(corr.shape[1])
                ends = np.minimum(lags[None, :] + clens[value][:, None], len(w))
                overlap = np.maximum(ends - lags[None, :], 0)
                # A candidate may run past the end of the sequence: the last piece is often cut short.
                valid = overlap * 2 >= clens[value][:, None]
                energy = np.sqrt(np.maximum(wsum[ends] - wsum[lags][None, :], 1e-12))
                xnorm = np.sqrt(np.maximum(np.take_along_axis(cums[value], overlap, axis=1), 1e-12))
                score = np.where(valid, corr / (energy * xnorm), -1.0)
                top = score.max(axis=1)
                for i in np.argsort(-top)[:2]:
                    k = int(np.argmax(score[i]))
                    x = read_wav(os.path.join(wav_dir, names[value][i] + ".wav"))
                    a = max(0, offset - SLACK)
                    b = min(len(s), offset + len(x) + SLACK)
                    cut = len(s) - offset < len(x)
                    head = x[: max(0, len(s) - offset)] if cut else x
                    if len(head) * 2 < len(x):
                        continue
                    seg = s[a:b]
                    n = 1 << int(np.ceil(np.log2(len(seg) + len(head))))
                    span = len(seg) - len(head) + 1
                    fc = np.fft.irfft(np.fft.rfft(seg, n) * np.conj(np.fft.rfft(head, n)), n)[:span]
                    fsum = np.concatenate([[0.0], np.cumsum(seg.astype(np.float64) ** 2)])
                    st = np.arange(span)
                    fe = np.sqrt(np.maximum(fsum[st + len(head)] - fsum[st], 1e-12))
                    fs = fc / (fe * (float(np.sqrt(np.dot(head, head))) + 1e-9))
                    q = int(np.argmax(fs))
                    if best is None or fs[q] > best[0]:
                        best = (float(fs[q]), names[value][i], a + q, len(x), cut)
            if best is None:
                picks.append(dict(value=value, source=None, corr=0.0))
                offset += 28816
            else:
                picks.append(dict(value=value, source=best[1], corr=round(best[0], 3), at=best[2], cut=best[4]))
                offset = best[2] + best[3]
        out.write(json.dumps(dict(clip=base, samples=len(s), end=offset, picks=picks)) + "\n")
        out.flush()
print("done")
