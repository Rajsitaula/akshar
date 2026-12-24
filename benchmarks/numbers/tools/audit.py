"""Dataset audit: classes, coverage, audio properties, augmentation types, takes, sequence composition.

usage: audit.py <rows.jsonl> <audio_props.jsonl> <features.jsonl> <seqcomp.jsonl or -> <out dir>
Writes clips.tsv (one line per row of the dataset) and audit.json, prints the tables.
Pitch, level and noise measures are simple signal estimates, labelled as such wherever they are used.
"""
import collections, json, os, re, statistics, sys

rows_path, props_path, feat_path, seq_path, out_dir = sys.argv[1:6]
os.makedirs(out_dir, exist_ok=True)
digits = str.maketrans("०१२३४५६७८९", "0123456789")


def load(path, key="file_name"):
    out = {}
    for line in open(path, encoding="utf-8"):
        r = json.loads(line)
        out[r[key]] = r
    return out


rows = [json.loads(l) for l in open(rows_path, encoding="utf-8")]
props = load(props_path)
feats = load(feat_path)
seqs = load(seq_path, "clip") if seq_path != "-" else {}

clips = []
for r in rows:
    name = r["file_name"]
    base = os.path.basename(name)[:-4]
    m = re.fullmatch(r"(\d+)_(\d+)(?:_augmented_(\d+))?", base)
    if m:
        take, number, variant = int(m.group(1)), int(m.group(2)), m.group(3)
        clips.append(dict(clip=base, kind="aug" if variant is not None else "orig", group=f"{take}_{number}",
                          take=take, number=number, variant=int(variant) if variant is not None else None,
                          values=[number], transcript=r["transcript"], sha256=r["sha256"]))
    else:
        values = [int(t.translate(digits)) for t in r["transcript"].split()]
        clips.append(dict(clip=base, kind="seq", group=base, take=None, number=None, variant=None, values=values,
                          transcript=r["transcript"], sha256=r["sha256"]))

with open(os.path.join(out_dir, "clips.tsv"), "w", encoding="utf-8") as f:
    f.write("clip\tgroup_id\tnumber\ttake\tis_augmented\tvariant\tkind\tvalues\tsha256_mp3\n")
    for c in clips:
        f.write("\t".join([
            c["clip"], c["group"], "" if c["number"] is None else str(c["number"]),
            "" if c["take"] is None else str(c["take"]), "1" if c["kind"] == "aug" else "0",
            "" if c["variant"] is None else str(c["variant"]), c["kind"], " ".join(map(str, c["values"])), c["sha256"],
        ]) + "\n")

report = {}
kinds = collections.Counter(c["kind"] for c in clips)
print("rows", len(clips), dict(kinds))
report["rows"] = len(clips)
report["classes"] = dict(kinds)


def med(xs):
    xs = [x for x in xs if x is not None]
    return round(statistics.median(xs), 3) if xs else None


def pct(xs, q):
    xs = sorted(x for x in xs if x is not None)
    return round(xs[min(len(xs) - 1, int(q * len(xs)))], 3) if xs else None


# Audio properties by class.
print("\n== audio properties (source MP3) ==")
report["audio"] = {}
for kind in ("orig", "aug", "seq"):
    ps = [props["data/" + c["clip"] + ".mp3"] for c in clips if c["kind"] == kind and "data/" + c["clip"] + ".mp3" in props]
    enc = collections.Counter((p["src_rate"], p["channels"], p["kbps"]) for p in ps)
    secs = [p["seconds"] for p in ps]
    info = dict(clips=len(ps), hours=round(sum(secs) / 3600, 3), seconds_min=min(secs), seconds_median=med(secs),
                seconds_max=max(secs), encodings={f"{k[0]} Hz {k[1]} {k[2]} kb/s": v for k, v in enc.most_common()})
    report["audio"][kind] = info
    print(kind, info)

# Takes.
print("\n== takes (original recordings; pitch and level are estimates) ==")
orig = [c for c in clips if c["kind"] == "orig"]
by_take = collections.defaultdict(list)
for c in orig:
    by_take[c["take"]].append(c)
report["takes"] = {}
print("take clips numbers encodings | f0 median (p10-p90 of clip medians) | centroid Hz | share>4kHz | level dB | "
      "speech s | start s | exact-zero floor")
for take in sorted(by_take):
    cs = by_take[take]
    fs = [feats.get("data/" + c["clip"] + ".mp3", {}) for c in cs]
    ps = [props["data/" + c["clip"] + ".mp3"] for c in cs]
    enc = collections.Counter(f'{p["src_rate"]//1000}k/{p["channels"][0]}/{p["kbps"]}' for p in ps)
    f0 = [f.get("f0_median") for f in fs]
    info = dict(
        clips=len(cs), numbers=len({c["number"] for c in cs}), encodings=dict(enc),
        f0_median=med(f0), f0_p10=pct(f0, 0.1), f0_p90=pct(f0, 0.9),
        centroid_hz=med([f.get("centroid_hz") for f in fs]), high_share=med([f.get("high_share") for f in fs]),
        top_db=med([f.get("top_db") for f in fs]), active_s=med([f.get("active_s") for f in fs]),
        start_s=med([f.get("start_s") for f in fs]),
        zero_floor=sum(1 for f in fs if f.get("floor_db", 0) < -150),
    )
    report["takes"][str(take)] = info
    print(take, info["clips"], info["numbers"], dict(enc), "|", info["f0_median"], f'({info["f0_p10"]}-{info["f0_p90"]})',
          "|", info["centroid_hz"], "|", info["high_share"], "|", info["top_db"], "|", info["active_s"], "|",
          info["start_s"], "|", info["zero_floor"])

# Coverage.
numbers = collections.Counter(c["number"] for c in orig)
report["coverage"] = dict(min=min(numbers), max=max(numbers), distinct=len(numbers),
                          missing=[n for n in range(0, 101) if n not in numbers],
                          takes_per_number=dict(collections.Counter(numbers.values())))
print("\n== coverage ==", report["coverage"])

# Augmentation.
print("\n== augmentation (each variant against its own original; estimates) ==")
orig_by_group = {c["group"]: c for c in orig}
per_group = collections.Counter(c["group"] for c in clips if c["kind"] == "aug")
report["variants_per_original"] = dict(collections.Counter(per_group.values()))
print("variants per original:", report["variants_per_original"])
labels = collections.Counter()
by_variant = collections.defaultdict(collections.Counter)
stats = collections.defaultdict(list)
for c in clips:
    if c["kind"] != "aug":
        continue
    o = orig_by_group.get(c["group"])
    if o is None:
        labels["no original"] += 1
        continue
    fa, fo = feats.get("data/" + c["clip"] + ".mp3"), feats.get("data/" + o["clip"] + ".mp3")
    if not fa or not fo:
        continue
    dur = fa["seconds"] / fo["seconds"]
    f0 = fa["f0_median"] / fo["f0_median"] if fa.get("f0_median") and fo.get("f0_median") else None
    gain = fa["top_db"] - fo["top_db"]
    noise = fa["floor_db"] > -100 and fo["floor_db"] < -150
    floor_rise = fa["floor_db"] - fo["floor_db"]
    tags = []
    if abs(dur - 1) > 0.02:
        if f0 is not None and abs(f0 * dur - 1) < 0.05 and abs(f0 - 1) > 0.04:
            tags.append("speed (length and pitch move together)")
        elif f0 is not None and abs(f0 - 1) <= 0.04:
            tags.append("time stretch (length changes, pitch stays)")
        else:
            tags.append("length changed, pitch unclear")
    elif f0 is not None and abs(f0 - 1) > 0.04:
        tags.append("pitch shift (pitch changes, length stays)")
    if noise or floor_rise > 15:
        tags.append("noise added")
    if abs(gain) > 1.5:
        tags.append("level changed")
    label = " + ".join(tags) if tags else "no change these measures can see"
    labels[label] += 1
    by_variant[c["variant"]][label] += 1
    stats["dur"].append(dur)
    stats["gain"].append(gain)
    if f0 is not None:
        stats["f0"].append(f0)
    stats["floor"].append(fa["floor_db"])
total = sum(labels.values())
report["augmentation_labels"] = {k: v for k, v in labels.most_common()}
for k, v in labels.most_common():
    print(f"{v:6d} {100*v/total:5.1f}%  {k}")
report["augmentation_ranges"] = {k: dict(p01=pct(v, 0.01), p10=pct(v, 0.1), median=med(v), p90=pct(v, 0.9), p99=pct(v, 0.99))
                                 for k, v in stats.items()}
print(report["augmentation_ranges"])
print("\nby variant id (top two labels):")
report["augmentation_by_variant"] = {}
for k in sorted(by_variant):
    top = by_variant[k].most_common(2)
    n = sum(by_variant[k].values())
    report["augmentation_by_variant"][str(k)] = {a: b for a, b in by_variant[k].most_common()}
    print(k, n, [(a, f"{100*b/n:.0f}%") for a, b in top])

# Sequences.
seq = [c for c in clips if c["kind"] == "seq"]
lengths = collections.Counter(len(c["values"]) for c in seq)
report["sequences"] = dict(clips=len(seq), numbers=sum(len(c["values"]) for c in seq),
                           by_length={str(k): v for k, v in sorted(lengths.items())},
                           values_min=min(min(c["values"]) for c in seq), values_max=max(max(c["values"]) for c in seq))
print("\n== sequences ==", report["sequences"])
if seqs:
    corr = [p["corr"] for s in seqs.values() for p in s["picks"]]
    src = collections.Counter()
    takes_in = collections.Counter()
    for s in seqs.values():
        takes = set()
        for p in s["picks"]:
            if p.get("source") is None or p["corr"] < 0.8:
                src["no confident source"] += 1
                takes.add(None)
            else:
                src["augmented clip" if "augmented" in p["source"] else "original clip"] += 1
                takes.add(int(p["source"].split("_")[0]))
        takes_in[len(takes)] += 1
    report["sequence_sources"] = dict(checked=len(seqs), pieces=len(corr), piece_sources=dict(src),
                                      corr_p01=pct(corr, 0.01), corr_p10=pct(corr, 0.1), corr_median=med(corr),
                                      distinct_takes_per_sequence={str(k): v for k, v in sorted(takes_in.items())})
    print(report["sequence_sources"])

json.dump(report, open(os.path.join(out_dir, "audit.json"), "w", encoding="utf-8"), ensure_ascii=False, indent=1)
print("\nwrote", os.path.join(out_dir, "clips.tsv"), os.path.join(out_dir, "audit.json"))
