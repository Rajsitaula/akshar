"""Writes one JSON line per row (no audio): file name, transcript, embedded path, byte count, SHA-256, magic."""
import hashlib, json, sys
import pyarrow.parquet as pq
f = pq.ParquetFile(sys.argv[1])
with open(sys.argv[2], "w", encoding="utf-8") as out:
    n = 0
    for g in range(f.num_row_groups):
        for r in f.read_row_group(g).to_pylist():
            a = r["audio"]; b = a["bytes"]
            out.write(json.dumps(dict(row=n, file_name=r["file_name"], transcript=r["transcript"], path=a["path"], bytes=len(b), sha256=hashlib.sha256(b).hexdigest(), magic=b[:4].hex()), ensure_ascii=False) + "\n")
            n += 1
print("rows", n)
