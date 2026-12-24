"""Extra stage ``overlap``: do two sources repeat the same text?

Only word lists with counts exist for most sources, so shared text cannot be compared directly.
What can be measured is the fate of a source's rare long words: a word of at least 8 code points
that the source shows at most 3 times is a name, a compound, a typo or an extraction error, and
such words recur in another source mostly when the same documents are in both. For every pair the
stage reports the share of a sample of the first source's rare long words found in the second,
and the same share restricted to the words the second source also shows at most 3 times (a rare
word that is rare on both sides points at one shared document rather than at common vocabulary).

The measure grows with the size of the second source, so it is read against control sources of
known separate origin (scripture, statute text, scanned books) and against a pair known to be
one text (``news-classification-mteb`` inside ``news-inltk``). It is a measure on word lists, not
a count of shared documents; that count is not available.
"""
from __future__ import annotations

import gzip
import zlib
from pathlib import Path
from typing import Dict, List

import vp_common as vc
import vp_registry as vr

MIN_LEN = 8
RARE_MAX = 3
SAMPLE_MOD = 16
MIN_TYPES = 15000


def _sampled(word: str) -> bool:
    return zlib.crc32(word.encode("utf-8")) % SAMPLE_MOD == 0


def run_stage(run: vc.Run) -> Dict[str, object]:
    sources = [s for s in vr.used(vr.read(run.work / "registry.tsv")) if s.evidence == "text"]
    paths = {s.id: run.sources / s.id / "types.tsv.gz" for s in sources}
    big = [s for s in sources if s.types_declared >= MIN_TYPES]
    ids = [s.id for s in big]
    bit = {sid: i for i, sid in enumerate(ids)}
    rare: Dict[str, int] = {}
    n_rare = [0] * len(ids)
    for sid in ids:
        b = 1 << bit[sid]
        with gzip.open(paths[sid], "rt", encoding="utf-8") as f:
            for line in f:
                word, count = line.split("\t", 2)[:2]
                if len(word) >= MIN_LEN and int(count) <= RARE_MAX and _sampled(word):
                    rare[word] = rare.get(word, 0) | b
                    n_rare[bit[sid]] += 1
        vc.log(f"overlap: {sid} rare sample {n_rare[bit[sid]]}")
    found = [[0] * len(ids) for _ in ids]
    found_rare = [[0] * len(ids) for _ in ids]
    for tid in ids:
        t = bit[tid]
        with gzip.open(paths[tid], "rt", encoding="utf-8") as f:
            for line in f:
                word, count = line.split("\t", 2)[:2]
                mask = rare.get(word)
                if mask:
                    is_rare = int(count) <= RARE_MAX
                    i = 0
                    while mask:
                        if mask & 1:
                            found[i][t] += 1
                            if is_rare:
                                found_rare[i][t] += 1
                        mask >>= 1
                        i += 1
    pairs: Dict[str, Dict[str, object]] = {}
    with vc.Writer(run.work / "overlap.tsv") as out:
        out.row(("source", "in", "rare_sampled", "found", "share", "found_rare_in_both", "share_rare_in_both"))
        for sid in ids:
            i = bit[sid]
            row: Dict[str, object] = {}
            for tid in ids:
                if tid == sid or not n_rare[i]:
                    continue
                t = bit[tid]
                share = round(found[i][t] / n_rare[i], 4)
                share2 = round(found_rare[i][t] / n_rare[i], 4)
                out.row((sid, tid, n_rare[i], found[i][t], share, found_rare[i][t], share2))
                row[tid] = [share, share2]
            pairs[sid] = row
    stats = {
        "parameters": {"min_code_points": MIN_LEN, "rare_max_count": RARE_MAX, "sample_one_in": SAMPLE_MOD,
                       "min_types_of_a_source": MIN_TYPES},
        "sources": {sid: {"origin_group": s.group, "rare_sampled": n_rare[bit[sid]], "types": s.types_declared}
                    for sid, s in ((s.id, s) for s in big)},
        "share_of_rare_long_words_found_in": pairs,
        "note": "each pair: [share found, share found and rare on both sides]",
    }
    run.write_stats("overlap", stats)
    return {"sources": len(ids)}
