"""Per-clip acoustic measures for the audit: levels, where the speech sits in the clip, pitch, spectral centroid.

usage: features.py <wav dir> <audio_props.jsonl> <out.jsonl>
Simple signal measures only; every number that comes from them is an estimate.
Resumable: clips already in the output are skipped.
"""
import json, os, sys
import numpy as np

wav_dir, props_path, out_path = sys.argv[1:4]
RATE = 16000
FRAME = 640   # 40 ms
HOP = 160     # 10 ms
NFFT = 2048
LAG_MIN = RATE // 400   # 400 Hz
LAG_MAX = RATE // 60    # 60 Hz
window = np.hanning(FRAME)


def read_wav(path):
    with open(path, "rb") as f:
        data = f.read()
    return np.frombuffer(data[44:], dtype="<i2").astype(np.float64) / 32768.0


def measure(x):
    n = 1 + max(0, (len(x) - FRAME) // HOP)
    if n < 5:
        return None
    idx = np.arange(FRAME)[None, :] + HOP * np.arange(n)[:, None]
    frames = x[idx]
    energy = np.sqrt(np.mean(frames * frames, axis=1)) + 1e-9
    db = 20 * np.log10(energy)
    floor = float(np.percentile(db, 10))
    top = float(np.percentile(db, 95))
    threshold = max(floor + 10.0, top - 25.0)
    active = db > threshold
    if not active.any():
        return dict(floor_db=floor, top_db=top, active_s=0.0)
    first = int(np.argmax(active))
    last = int(len(active) - 1 - np.argmax(active[::-1]))
    # Pitch by normalised autocorrelation on the active frames.
    w = frames[active] * window
    spec = np.fft.rfft(w, NFFT, axis=1)
    power = spec.real ** 2 + spec.imag ** 2
    ac = np.fft.irfft(power, axis=1)[:, : LAG_MAX + 1]
    ac = ac / (ac[:, :1] + 1e-12)
    seg = ac[:, LAG_MIN:]
    lag = np.argmax(seg, axis=1) + LAG_MIN
    strength = seg[np.arange(len(seg)), lag - LAG_MIN]
    voiced = strength > 0.5
    f0 = RATE / lag[voiced]
    freqs = np.fft.rfftfreq(NFFT, 1.0 / RATE)
    centroid = (power * freqs).sum(axis=1) / (power.sum(axis=1) + 1e-12)
    # Share of energy above 4 kHz: tells a band-limited source (8 kHz telephone style or a low-pass) apart.
    high = power[:, freqs >= 4000].sum() / (power.sum() + 1e-12)
    return dict(
        floor_db=round(floor, 2), top_db=round(top, 2),
        start_s=round(first * HOP / RATE, 3), end_s=round((last * HOP + FRAME) / RATE, 3),
        active_s=round(float(active.sum()) * HOP / RATE, 3),
        f0_median=round(float(np.median(f0)), 1) if len(f0) >= 3 else None,
        f0_p10=round(float(np.percentile(f0, 10)), 1) if len(f0) >= 3 else None,
        f0_p90=round(float(np.percentile(f0, 90)), 1) if len(f0) >= 3 else None,
        voiced_frames=int(voiced.sum()),
        centroid_hz=round(float(np.median(centroid)), 1),
        high_share=round(float(high), 5),
    )


done = set()
if os.path.exists(out_path):
    for line in open(out_path, encoding="utf-8"):
        done.add(json.loads(line)["file_name"])
with open(out_path, "a", encoding="utf-8") as out:
    for line in open(props_path, encoding="utf-8"):
        row = json.loads(line)
        name = row["file_name"]
        if name in done or "error" in row:
            continue
        x = read_wav(os.path.join(wav_dir, os.path.basename(name)[:-4] + ".wav"))
        m = measure(x) or {}
        m.update(file_name=name, seconds=row["seconds"], rms=round(row["rms"], 5), peak=round(row["peak"], 4))
        out.write(json.dumps(m) + "\n")
print("done")
