"""Defines the dev and test splits of the spoken-number set ONCE and lays them out for the voice benchmark.

usage: make_splits.py singles|sequences <clips.tsv> <seqcomp.jsonl or -> <words-0-100.tsv> <wav dir>
                      <splits dir> <harness dir>
Two steps with one rule: `singles` writes the split of the single-number clips, `sequences` (which needs the
source of every sequence piece) the split of the sequence clips. Each step refuses to run when its
splits.<step>.tsv exists: the split is defined once and never recomputed.

Rule (fixed before any recogniser output was looked at):
- A take is the unit. Takes whose pitch and spectral centroid look like one voice go to the same side.
  dev takes: 2 4 5 (one low voice, estimate), 3, 10, and the one-clip takes 13 14 (pitch like 2 4 5).
  test takes: 0, 1, 6 7 8 9 (one higher voice, estimate), and the one-clip takes 11 12 (pitch like 6 to 9).
- Every augmented variant goes where its original recording goes.
- A sequence clip is built from single-number clips of many takes. It goes to dev when every piece comes from
  a dev take, to test when every piece comes from a test take, and is excluded otherwise (also when a piece
  has no confident source: correlation under 0.8).
"""
import collections, hashlib, json, os, sys

step, clips_path, seq_path, words_path, wav_dir, out_dir, harness = sys.argv[1:8]
assert step in ("singles", "sequences")
DEV = {2, 4, 5, 3, 10, 13, 14}
TEST = {0, 1, 6, 7, 8, 9, 11, 12}
BENCH_VARIANTS = {0, 1, 2, 3}   # the augmented variants the benchmark decodes: a fixed sample of 4 per original
target = os.path.join(out_dir, f"splits.{step}.tsv")
if os.path.exists(target):
    sys.exit(f"{target} exists: the split is defined once; delete nothing, change nothing")

words = dict(line.rstrip("\n").split("\t") for line in open(words_path, encoding="utf-8"))
seqs = {}
if step == "sequences":
    for line in open(seq_path, encoding="utf-8"):
        r = json.loads(line)
        seqs[r["clip"]] = r


def side(take):
    return "dev" if take in DEV else "test" if take in TEST else None


rows = []
header = None
for line in open(clips_path, encoding="utf-8"):
    c = line.rstrip("\n").split("\t")
    if header is None:
        header = c
        continue
    r = dict(zip(header, c))
    values = r["values"].split()
    if (r["kind"] == "seq") != (step == "sequences"):
        continue
    if r["kind"] == "seq":
        picks = seqs[r["clip"]]["picks"]
        sides = set()
        for p in picks:
            sides.add(side(int(p["source"].split("_")[0])) if p.get("source") and p["corr"] >= 0.8 else None)
        split = sides.pop() if len(sides) == 1 else None
        split = split or "excluded"
    else:
        split = side(int(r["take"])) or "excluded"
    rows.append(dict(clip=r["clip"], split=split, kind=r["kind"], group=r["group_id"], take=r["take"],
                     variant=r["variant"], values=" ".join(values), words=" ".join(words[v] for v in values)))

os.makedirs(out_dir, exist_ok=True)
with open(target, "w", encoding="utf-8") as f:
    f.write("clip\tsplit\tkind\tgroup_id\ttake\tvariant\tvalues\twords\n")
    for r in rows:
        f.write("\t".join(r[k] for k in ("clip", "split", "kind", "group", "take", "variant", "values", "words")) + "\n")

# Benchmark sets: originals, the fixed sample of augmented variants, all augmented, pure sequences.
sets = {
    "orig": lambda r: r["kind"] == "orig",
    "aug4": lambda r: r["kind"] == "aug" and int(r["variant"]) in BENCH_VARIANTS,
    "augall": lambda r: r["kind"] == "aug",
} if step == "singles" else {"seq": lambda r: r["kind"] == "seq"}
sums = []
counts = collections.OrderedDict()
for name, keep in sets.items():
    root = os.path.join(harness, name)
    for split in ("dev", "test"):
        chosen = sorted((r for r in rows if r["split"] == split and keep(r)), key=lambda r: r["clip"])
        counts[f"{name}:{split}"] = len(chosen)
        table = os.path.join(out_dir, f"{name}.{split}.tsv")
        with open(table, "w", encoding="utf-8") as f:
            f.write("clip\tsplit\tkind\tgroup_id\ttake\tvariant\tvalues\twords\n")
            for r in chosen:
                f.write("\t".join(r[k] for k in ("clip", "split", "kind", "group", "take", "variant", "values", "words")) + "\n")
        # The layout benchmarks/shrota reads: <root>/<split>.tsv and <root>/audio/<split>/<split>/<clip>.wav
        audio = os.path.join(root, "audio", split, split)
        os.makedirs(audio, exist_ok=True)
        with open(os.path.join(root, f"{split}.tsv"), "w", encoding="utf-8") as f:
            for r in chosen:
                f.write(f'{r["group"]}\t{r["clip"]}.wav\t{r["words"]}\t{r["words"]}\n')
                link = os.path.join(audio, r["clip"] + ".wav")
                if not os.path.lexists(link):
                    os.symlink(os.path.join(wav_dir, r["clip"] + ".wav"), link)

for name in sorted(os.listdir(out_dir)):
    path = os.path.join(out_dir, name)
    if os.path.isfile(path) and name.endswith(".tsv"):
        sums.append(f"{hashlib.sha256(open(path, 'rb').read()).hexdigest()}  {name}")
open(os.path.join(out_dir, "SHA256SUMS"), "w").write("\n".join(sums) + "\n")

by = collections.Counter((r["split"], r["kind"]) for r in rows)
summary = dict(split_by_kind={f"{k[0]}:{k[1]}": v for k, v in sorted(by.items())}, benchmark_sets=counts,
               dev_takes=sorted(DEV), test_takes=sorted(TEST), bench_variants=sorted(BENCH_VARIANTS))
json.dump(summary, open(os.path.join(out_dir, f"splits.{step}.summary.json"), "w"), indent=1)
print(json.dumps(summary, indent=1))
