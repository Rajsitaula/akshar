#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""A fresh stratified sample per band for review, and the score of a finished review.

Strata are a band crossed with a frequency class, so that a sample is not all words seen once.
Within a stratum the words with the smallest hash of (run id, word) are taken: the sample is the
same whenever the run is the same, and nobody chooses a word. Words that already carry a label
are left out, so the sample is fresh.

The review itself is not part of the pipeline. A reviewer fills ``review.tsv`` beside the sample
(``word<TAB>label<TAB>judge[<TAB>note]``; labels valid, invalid, misspelling, undecided); this
stage then counts, per stratum and per band, how the labels fall. A reviewer that is a language
model writes its name in the judge column (``ai:<reader>``); such a review is a model's
judgement and is reported as that.
"""

from __future__ import annotations

import heapq
from typing import Dict, List, Sequence, Tuple

import vp_common as vc
import vp_properties as vp

C = vp.COL
PER_STRATUM = 50
FREQUENCY_CLASSES = ((9, "count 1 to 9"), (10 ** 12, "count 10 and more"))
# Bands that are sampled. Words a rule excludes (known mistakes, other-language marks) are not:
# a reviewer's time goes to the bands a dictionary would be built from and to the two doubtful ones.
# Three bands measure a mechanism instead of a list: the far weaker spelling of a cluster, and the two
# kinds of word that only scanned text shows (with and without a far more frequent twin).
BANDS = ("high-confidence", "valid", "suspected-spelling", "unverified", "weaker-variant", "contested-spelling",
         "scanned-only", "scanned-confusion")
SAMPLE_COLUMNS = ("stratum", "word", "count_all", "n_groups", "validity", "validity_band", "spelling", "candidate",
                  "morph_status", "stem", "category")


def band_of(row: Sequence[str]) -> str:
    band, level = row[C["validity_band"]], row[C["spelling"]]
    if band == vp.BAND_OTHER_LANGUAGE:
        return "other-language"
    if band == vp.BAND_NOT_VOCABULARY:
        return "not-vocabulary"
    if level == vp.S_WEAKER:
        return "weaker-variant"
    if level == vp.S_CONTESTED and band in vp.VALIDATED_BANDS:
        return "contested-spelling"
    if row[C["n_ocr_sources"]] != "0" and row[C["n_groups_without_ocr"]] == "0":
        if level == vp.S_OCR:
            return "scanned-only"
        if level == vp.S_SUSPECT:
            return "scanned-confusion"
    if band in vp.VALIDATED_BANDS:
        if level in (vp.S_SUSPECT, vp.S_UNDECIDED):
            return "suspected-spelling"
        if level not in vp.CORRECT_LEVELS:
            return "not-vocabulary"
        return "high-confidence" if band == vp.BAND_HIGH else "valid"
    return "unverified"


def frequency_class(count: int) -> str:
    for top, name in FREQUENCY_CLASSES:
        if count <= top:
            return name
    return FREQUENCY_CLASSES[-1][1]


def _candidate(row: Sequence[str]) -> str:
    for c in ("spelling_target", "twin", "cluster_anchor"):
        if row[C[c]] not in ("-", row[0]):
            return row[C[c]]
    return "-"


def draw(run: vc.Run, per_stratum: int) -> Dict[str, object]:
    heaps: Dict[str, List[Tuple[int, str, Tuple[str, ...]]]] = {}
    sizes: Dict[str, int] = {}
    for row in vc.rows(run.out / "research.tsv.gz", skip_header=True):
        band = band_of(row)
        stratum = band + " | " + frequency_class(int(row[C["count_all"]]))
        sizes[stratum] = sizes.get(stratum, 0) + 1
        if band not in BANDS:
            continue
        if row[C["label"]] != "-":
            continue
        key = -vc.stable_hash(row[0], "sample:" + run.id)
        heap = heaps.setdefault(stratum, [])
        item = (key, row[0], (stratum, row[0], row[C["count_all"]], row[C["n_groups"]], row[C["validity"]],
                              row[C["validity_band"]], row[C["spelling"]], _candidate(row), row[C["morph_status"]],
                              row[C["stem"]], row[C["category"]]))
        if len(heap) < per_stratum:
            heapq.heappush(heap, item)
        elif item > heap[0]:
            heapq.heapreplace(heap, item)
    folder = run.out / "samples"
    folder.mkdir(parents=True, exist_ok=True)
    drawn = 0
    with vc.Writer(folder / "review-sample.tsv") as out:
        out.row(SAMPLE_COLUMNS)
        for stratum in sorted(heaps):
            for _, _, r in sorted(heaps[stratum], key=lambda x: x[1]):
                out.row(r)
                drawn += 1
    return {"per_stratum": per_stratum, "words_drawn": drawn, "stratum_sizes": dict(sorted(sizes.items()))}


def score(run: vc.Run, sizes: Dict[str, int]) -> Dict[str, object]:
    """Counts the labels of ``samples/review.tsv`` per stratum and per band."""
    folder = run.out / "samples"
    review = folder / "review.tsv"
    if not review.exists():
        return {"review": "NOT_MEASURED: no review file beside the sample"}
    labels: Dict[str, Tuple[str, str]] = {}
    for r in vc.rows(review):
        if len(r) >= 3 and r[0] != "word":
            labels[r[0]] = (r[1], r[2])
    per: Dict[str, Dict[str, int]] = {}
    judges: Dict[str, int] = {}
    missing = 0
    for r in vc.rows(folder / "review-sample.tsv", skip_header=True):
        lab = labels.get(r[1])
        if lab is None:
            missing += 1
            continue
        judges[lab[1]] = judges.get(lab[1], 0) + 1
        d = per.setdefault(r[0], {})
        d[lab[0]] = d.get(lab[0], 0) + 1
    strata: Dict[str, object] = {}
    bands: Dict[str, Dict[str, float]] = {}
    for stratum in sorted(per):
        d = per[stratum]
        n = sum(d.values())
        decided = n - d.get("undecided", 0)
        valid = d.get("valid", 0)
        lo, hi = vc.wilson(valid, n)
        strata[stratum] = {"reviewed": n, "labels": dict(sorted(d.items())), "words_in_stratum": sizes.get(stratum, 0),
                           "valid_share": round(valid / n, 4), "valid_share_wilson95": [round(lo, 4), round(hi, 4)],
                           "decided": decided}
        band = stratum.split(" | ")[0]
        b = bands.setdefault(band, {"words": 0.0, "weighted_valid": 0.0, "weighted_misspelling": 0.0,
                                    "weighted_invalid": 0.0, "weighted_undecided": 0.0, "reviewed": 0.0})
        size = sizes.get(stratum, 0)
        b["words"] += size
        b["reviewed"] += n
        for lab in ("valid", "misspelling", "invalid", "undecided"):
            b["weighted_" + lab] += size * d.get(lab, 0) / n
    by_band: Dict[str, object] = {}
    for band, b in sorted(bands.items()):
        if b["words"]:
            by_band[band] = {
                "words_in_band": int(b["words"]), "reviewed": int(b["reviewed"]),
                "estimated_share": {lab: round(b["weighted_" + lab] / b["words"], 4)
                                    for lab in ("valid", "misspelling", "invalid", "undecided")},
                "note": "stratum shares weighted by stratum size; a point estimate, see the strata for intervals",
            }
    return {"judges": dict(sorted(judges.items())), "sample_words_without_a_review": missing, "by_stratum": strata,
            "by_band": by_band,
            "who_judged": "see judges; a judge starting with ai is a language model, not a linguist"}


def run_stage(run: vc.Run) -> Dict[str, object]:
    folder = run.out / "samples"
    old = run.read_stats("sample")
    if (folder / "review-sample.tsv").exists() and old.get("drawn"):
        drawn = old["drawn"]
    else:
        drawn = draw(run, PER_STRATUM)
    stats: Dict[str, object] = {"drawn": drawn, "review": score(run, drawn["stratum_sizes"])}  # type: ignore[index]
    run.write_stats("sample", stats)
    return stats
