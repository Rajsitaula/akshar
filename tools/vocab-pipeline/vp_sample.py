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

A second sample is drawn where the table has the readings of the strict validity: from the words
that the first reading validates and the strict reading does not (``dropped``). Its strata are the
reading that drops the word, the route by which the first reading validated it, its origin (the one
origin group that shows it, or several) and a frequency class. A stratum gets its share of the
sample and never fewer than ``DROPPED_FLOOR`` words, so the share of valid words among the dropped
ones is an estimate with an interval (``stratified``), not a count over whatever was drawn. That
share says what a build loses when it recognises only what the strict reading keeps.
"""

from __future__ import annotations

import heapq
from typing import Dict, Iterable, List, Sequence, Tuple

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


# ---------------------------------------------------------------------------------------------
# The sample of the words that the strict reading drops
# ---------------------------------------------------------------------------------------------

DROPPED_TARGET = 360            # words in the sample before the floor is applied
DROPPED_FLOOR = 2               # words of every stratum, so that each has a share of its own
DROPPED_MIN_ORIGIN = 2000       # a stratum of one origin group below this size joins "another group"
DROPPED_FREQUENCY = ((1, "count 1"), (9, "count 2 to 9"), (10 ** 12, "count 10 and more"))
DROPPED_SAMPLE = "dropped-sample.tsv"
DROPPED_REVIEW = "dropped-review.tsv"
SEVERAL_ORIGINS = "several origins"
ANOTHER_ORIGIN = "one origin: another group"
TOGETHER = "rules together"
SEP = " | "
LABELS = ("valid", "misspelling", "invalid", "undecided")
DROPPED_COLUMNS = ("stratum", "word", "dropped_by", "route", "groups", "count_all", "docs", "list",
                   "validity_basis_strict", "strict_steps", "spelling", "spelling_strict", "candidate",
                   "morph_status", "stem", "category")


def dropped_by(row: Sequence[str]) -> str:
    """Which reading takes the band from a word of the first reading; empty when the word keeps it.

    ``r3d`` when the strict reading of that run already drops it; else the rules that each drop it
    alone (``a+d``), or ``TOGETHER`` when only the rules together do."""
    if row[C["validity_band"]] not in vp.VALIDATED_BANDS:
        return ""
    steps = row[C["strict_steps"]]
    if steps[vp.STEP_ALL] in "hv":
        return ""
    if steps[0] not in "hv":
        return vp.STEPS[0]
    alone = [vp.STEPS[i] for i in range(1, vp.STEP_ALL) if steps[i] not in "hv"]
    return "+".join(alone) if alone else TOGETHER


def list_of(row: Sequence[str]) -> str:
    """Whether the word is a row of the production list of the first reading: cleared, larger or -."""
    if row[C["spelling"]] not in vp.CORRECT_LEVELS or row[C["distribution"]] not in vp.ELIGIBLE:
        return "-"
    return "cleared" if row[C["distribution"]] == vp.D_ELIGIBLE else "larger"


def dropped_stratum(row: Sequence[str], by: str) -> Tuple[str, str, str, str]:
    origin = "one origin: " + row[C["groups"]] if row[C["n_groups"]] == "1" else SEVERAL_ORIGINS
    count = int(row[C["count_all"]])
    frequency = next(name for top, name in DROPPED_FREQUENCY if count <= top)
    return by, row[C["validity_basis"]], origin, frequency


def allocate(sizes: Dict[str, int], target: int, floor: int) -> Dict[str, int]:
    """Words to draw per stratum: its share of ``target``, at least ``floor``, never more than it holds."""
    total = sum(sizes.values())
    return {s: min(n, max(floor, int(target * n / total + 0.5))) for s, n in sizes.items()} if total else {}


def stratified(cells: Iterable[Tuple[int, int, int]]) -> Dict[str, object]:
    """The share of a label in a population from strata ``(words in the stratum, reviewed, with the label)``.

    The estimate weights the share of each stratum by its size. The interval is the normal
    approximation of that estimator; the variance of a stratum is computed with half a word added
    to each side, so that a stratum whose reviewed words all agree does not count as certain. A
    stratum without a reviewed word is left out: the caller reports how many words those hold."""
    covered = [(size, n, k) for size, n, k in cells if n and size]
    words = sum(size for size, _, _ in covered)
    if not words:
        return {"share": "NOT_MEASURED", "reviewed": 0, "words": 0}
    share = sum(size * k / n for size, n, k in covered) / words
    variance = 0.0
    for size, n, k in covered:
        p = (k + 0.5) / (n + 1)
        variance += (size / words) ** 2 * p * (1 - p) / n
    half = 1.959964 * variance ** 0.5
    return {"share": round(share, 4), "interval95": [round(max(0.0, share - half), 4), round(min(1.0, share + half), 4)],
            "reviewed": sum(n for _, n, _ in covered), "with_the_label": sum(k for _, _, k in covered),
            "words": words, "strata": len(covered)}


def draw_dropped(run: vc.Run) -> Dict[str, object]:
    research = run.out / "research.tsv.gz"
    fine: Dict[Tuple[str, str, str, str], int] = {}
    for row in vc.rows(research, skip_header=True):
        by = dropped_by(row)
        if by:
            key = dropped_stratum(row, by)
            fine[key] = fine.get(key, 0) + 1

    def name_of(key: Tuple[str, str, str, str]) -> str:
        if key[2] != SEVERAL_ORIGINS and fine[key] < DROPPED_MIN_ORIGIN:
            key = (key[0], key[1], ANOTHER_ORIGIN, key[3])
        return SEP.join(key)

    sizes: Dict[str, int] = {}
    for key, n in fine.items():
        sizes[name_of(key)] = sizes.get(name_of(key), 0) + n
    quota = allocate(sizes, DROPPED_TARGET, DROPPED_FLOOR)
    heaps: Dict[str, List[Tuple[int, str, Tuple[str, ...]]]] = {}
    in_list: Dict[str, Dict[str, int]] = {}
    labelled: Dict[str, int] = {}
    for row in vc.rows(research, skip_header=True):
        by = dropped_by(row)
        if not by:
            continue
        stratum = name_of(dropped_stratum(row, by))
        of_list = list_of(row)
        cell = in_list.setdefault(stratum, {})
        cell[of_list] = cell.get(of_list, 0) + 1
        if row[C["label"]] != "-":
            labelled[row[C["label"]]] = labelled.get(row[C["label"]], 0) + 1
            continue
        item = (-vc.stable_hash(row[0], "dropped:" + run.id), row[0], (
            stratum, row[0], by, row[C["validity_basis"]], row[C["groups"]], row[C["count_all"]], row[C["docs"]],
            of_list, row[C["validity_basis_strict"]], row[C["strict_steps"]], row[C["spelling"]],
            row[C["spelling_strict"]], _candidate(row), row[C["morph_status"]], row[C["stem"]], row[C["category"]]))
        heap = heaps.setdefault(stratum, [])
        if len(heap) < quota[stratum]:
            heapq.heappush(heap, item)
        elif item > heap[0]:
            heapq.heapreplace(heap, item)
    folder = run.out / "samples"
    folder.mkdir(parents=True, exist_ok=True)
    drawn = 0
    with vc.Writer(folder / DROPPED_SAMPLE) as out:
        out.row(DROPPED_COLUMNS)
        for stratum in sorted(heaps):
            for _, _, r in sorted(heaps[stratum], key=lambda x: x[1]):
                out.row(r)
                drawn += 1
    return {
        "what": "words that the first reading validates and the strict reading (all rules) does not",
        "strata": "the reading that drops the word | the route of the first reading | its origin | a frequency class",
        "target": DROPPED_TARGET, "floor_per_stratum": DROPPED_FLOOR,
        "one_origin_strata_below_this_size_join_another_group": DROPPED_MIN_ORIGIN,
        "words_dropped": sum(sizes.values()), "words_drawn": drawn, "stratum_sizes": dict(sorted(sizes.items())),
        "stratum_sizes_by_list": {s: dict(sorted(d.items())) for s, d in sorted(in_list.items())},
        "labelled_words_among_the_dropped_not_drawn": dict(sorted(labelled.items())),
    }


def score_dropped(run: vc.Run, drawn: Dict[str, object]) -> Dict[str, object]:
    """The labels of ``samples/dropped-review.tsv`` as shares of the dropped words, with intervals."""
    folder = run.out / "samples"
    review = folder / DROPPED_REVIEW
    if not review.exists():
        return {"review": "NOT_MEASURED: no review file beside the sample"}
    labels: Dict[str, Tuple[str, str]] = {}
    for r in vc.rows(review):
        if len(r) >= 3 and r[0] != "word":
            labels[r[0]] = (r[1], r[2])
    sizes: Dict[str, int] = drawn["stratum_sizes"]                              # type: ignore[assignment]
    by_list: Dict[str, Dict[str, int]] = drawn["stratum_sizes_by_list"]         # type: ignore[assignment]
    per: Dict[str, Dict[str, int]] = {}
    per_list: Dict[Tuple[str, str], Dict[str, int]] = {}
    judges: Dict[str, int] = {}
    missing = 0
    for r in vc.rows(folder / DROPPED_SAMPLE, skip_header=True):
        lab = labels.get(r[1])
        if lab is None:
            missing += 1
            continue
        judges[lab[1]] = judges.get(lab[1], 0) + 1
        for table, key in ((per, r[0]), (per_list, (r[0], r[DROPPED_COLUMNS.index("list")]))):
            d = table.setdefault(key, {})                                       # type: ignore[arg-type]
            d[lab[0]] = d.get(lab[0], 0) + 1

    def shares(strata: Iterable[str]) -> Dict[str, object]:
        chosen = list(strata)
        out: Dict[str, object] = {"words": sum(sizes[s] for s in chosen),
                                  "words_in_strata_without_a_review": sum(sizes[s] for s in chosen if s not in per)}
        for lab in LABELS:
            out[lab] = stratified((sizes[s], sum(per[s].values()), per[s].get(lab, 0)) for s in chosen if s in per)
        return out

    def by_part(i: int) -> Dict[str, object]:
        parts = sorted({s.split(SEP)[i] for s in sizes})
        return {part: shares(s for s in sizes if s.split(SEP)[i] == part) for part in parts}

    lists: Dict[str, object] = {}
    for name in ("cleared", "larger", "-"):
        cells = [(by_list.get(s, {}).get(name, 0), sum(per_list.get((s, name), {}).values()),
                  per_list.get((s, name), {}).get("valid", 0)) for s in sizes]
        result = stratified(c for c in cells if c[1])
        result["words_of_the_list_among_the_dropped"] = sum(c[0] for c in cells)
        result["words_in_strata_without_a_review_of_such_a_word"] = sum(c[0] for c in cells if not c[1])
        lists[name] = result
    return {
        "judges": dict(sorted(judges.items())), "sample_words_without_a_review": missing,
        "who_judged": "see judges; a judge starting with ai is a language model, not a linguist",
        "estimator": "the share of each stratum weighted by the size of the stratum; a 95% interval by the normal "
                     "approximation, the variance of a stratum computed with half a word added to each side",
        "all_dropped_words": shares(sizes),
        "by_reading_that_drops": by_part(0), "by_route_of_the_first_reading": by_part(1),
        "by_origin": by_part(2), "by_frequency": by_part(3),
        "valid_share_by_list_of_the_first_reading": lists,
        "by_stratum": {s: {"words_in_stratum": sizes[s], "reviewed": sum(d.values()), "labels": dict(sorted(d.items()))}
                       for s, d in sorted(per.items())},
    }


def run_stage(run: vc.Run) -> Dict[str, object]:
    folder = run.out / "samples"
    old = run.read_stats("sample")
    if (folder / "review-sample.tsv").exists() and old.get("drawn"):
        drawn = old["drawn"]
    else:
        drawn = draw(run, PER_STRATUM)
    stats: Dict[str, object] = {"drawn": drawn, "review": score(run, drawn["stratum_sizes"])}  # type: ignore[index]
    if "strict_steps" in next(vc.rows(run.out / "research.tsv.gz")):
        if (folder / DROPPED_SAMPLE).exists() and old.get("dropped_drawn"):
            dropped = old["dropped_drawn"]
        else:
            dropped = draw_dropped(run)
        stats["dropped_drawn"] = dropped
        stats["dropped_review"] = score_dropped(run, dropped)                   # type: ignore[arg-type]
    else:
        stats["dropped_drawn"] = "NOT_MEASURED: the table has no readings of the strict validity"
    run.write_stats("sample", stats)
    return stats
