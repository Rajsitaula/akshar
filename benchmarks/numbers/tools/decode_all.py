"""Decodes every clip of the parquet to 16 kHz mono 16-bit WAV (ffmpeg) and records the source audio properties.

usage: decode_all.py <parquet> <out dir> <props.jsonl> <ffmpeg>
Resumable: a clip whose WAV exists and is listed in props.jsonl is skipped.
"""
import json, os, re, struct, subprocess, sys
import numpy as np
import pyarrow.parquet as pq

src, out_dir, props_path, ffmpeg = sys.argv[1:5]
os.makedirs(out_dir, exist_ok=True)
done = set()
if os.path.exists(props_path):
    for line in open(props_path, encoding="utf-8"):
        done.add(json.loads(line)["file_name"])
stream_re = re.compile(r"Audio: (\w+)[^,]*, (\d+) Hz, (\w+)[^,]*, \w+(?:, (\d+) kb/s)?")
f = pq.ParquetFile(src)
with open(props_path, "a", encoding="utf-8") as props:
    for g in range(f.num_row_groups):
        for r in f.read_row_group(g).to_pylist():
            name = r["file_name"]
            if name in done:
                continue
            base = os.path.basename(name)[:-4]
            p = subprocess.run([ffmpeg, "-hide_banner", "-nostdin", "-i", "pipe:0", "-f", "s16le", "-ac", "1", "-ar", "16000", "pipe:1"],
                               input=r["audio"]["bytes"], capture_output=True)
            err = p.stderr.decode("utf-8", "replace")
            m = stream_re.search(err)
            pcm = p.stdout
            if p.returncode != 0 or not pcm:
                props.write(json.dumps(dict(file_name=name, error=err[-300:])) + "\n")
                continue
            with open(os.path.join(out_dir, base + ".wav"), "wb") as w:
                w.write(b"RIFF" + struct.pack("<I", 36 + len(pcm)) + b"WAVEfmt " + struct.pack("<IHHIIHH", 16, 1, 1, 16000, 32000, 2, 16) + b"data" + struct.pack("<I", len(pcm)))
                w.write(pcm)
            a = np.frombuffer(pcm, dtype="<i2").astype(np.float64) / 32768.0
            props.write(json.dumps(dict(file_name=name, codec=m.group(1) if m else None, src_rate=int(m.group(2)) if m else None,
                                        channels=m.group(3) if m else None, kbps=int(m.group(4)) if m and m.group(4) else None,
                                        samples=len(a), seconds=round(len(a) / 16000, 4), rms=float(np.sqrt(np.mean(a * a))) if len(a) else 0.0,
                                        peak=float(np.max(np.abs(a))) if len(a) else 0.0)) + "\n")
            props.flush()
print("done")
