#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Stage ``fit``: the validity model, fitted and checked on labelled words.

Labels come from ``reports/verify/consensus.tsv`` (three language-model readers; the judge is
recorded as ``ai-agreement``) and from review files of this pipeline's own samples (judge
``ai:<reader>``). No label here is a linguist's, and none is ever written as verified.

Every labelled word is put into the fit part or the held-out part by a hash of the word, so the
split is the same in every run. The model sees the fit part only. Thresholds are chosen on the
fit part; precision and recall are reported on the held-out part with Wilson intervals.

What a label means for validity (property 1):

    valid         the word, as written or as a spelling of a word, is Nepali vocabulary
    invalid       a fragment, a boundary error, noise, or a word of another language
    misspelling   a Nepali word in a spelling the readers reject: this is a matter of spelling
                  confidence (property 2), so it is left out of the validity fit and used to
                  check the spelling column instead
    undecided     the readers could not tell, or disagreed: never used to fit

The ``source`` column of the consensus file is not read: where a labelled word came from is not
evidence about it.
"""

from __future__ import annotations

import csv
import math
from pathlib import Path
from typing import Dict, List, Optional, Sequence, Tuple

import vp_common as vc
import vp_normalize as vn
import vp_properties as vp

HELD_OUT_FIFTHS = 2            # two fifths of the labelled words are held out
PRECISION_VALID = 0.90         # the "valid word" threshold: fit-part precision at or above this
PRECISION_HIGH = 0.97          # the stricter threshold
MIN_OWN_ROWS = 200             # sampled fit rows needed before thresholds are chosen on them alone
L2 = 1.0                       # ridge penalty on the weights (not on the intercept)
ITERATIONS = 3000
STEP_SAFETY = 0.9

SPELLING_CLASSES = ("misspelling", "variant", "encoding-artefact")
LABELS = ("valid", "invalid", "misspelling", "undecided")


def part_of(word: str) -> str:
    return "held-out" if vc.stable_hash(word, "label-split") % 5 < HELD_OUT_FIFTHS else "fit"


def consensus_labels(path: Path) -> List[Tuple[str, str, str, str]]:
    """(word, label, judge, detail) of the word rows of the consensus sheet."""
    out: List[Tuple[str, str, str, str]] = []
    with open(vc.guard(path), "r", encoding="utf-8", newline="") as f:
        for r in csv.DictReader(f, delimiter="\t", quoting=csv.QUOTE_NONE):
            if r["kind"] != "word" or " " in r["item"].strip():
                continue
            readers = [r["r0"], r["a"], r["b"]]
            decision = r["decision"]
            if decision == "keep":
                label = "valid"
            elif decision == "human":
                label = "undecided"
            elif sum(1 for x in readers if x in SPELLING_CLASSES) >= 2:
                label = "misspelling"
            else:
                label = "invalid"
            out.append((r["item"].strip(), label, "ai-agreement", decision + ":" + "/".join(readers)))
    return out


def review_labels(path: Path) -> List[Tuple[str, str, str, str]]:
    """Rows ``word<TAB>label<TAB>judge[<TAB>note]`` of a review file written for this pipeline."""
    out: List[Tuple[str, str, str, str]] = []
    for r in vc.rows(path):
        if len(r) < 3 or r[0] == "word":
            continue
        if r[1] not in LABELS:
            raise ValueError(f"{path}: unknown label {r[1]!r}")
        if r[2] == "human" or r[2].startswith("ai") or r[2] == "rule":
            out.append((r[0], r[1], r[2], r[3] if len(r) > 3 else ""))
        else:
            raise ValueError(f"{path}: unknown judge {r[2]!r}")
    return out


def load_labels(run: vc.Run, extra: Optional[str]) -> Tuple[Dict[str, Tuple[str, str, str]], Dict[str, object]]:
    """Labels keyed by the normalized word. A later file wins only when it is a human's."""
    files: List[Tuple[str, List[Tuple[str, str, str, str]]]] = []
    consensus = run.root / "reports" / "verify" / "consensus.tsv"
    if consensus.exists():
        files.append((str(consensus), consensus_labels(consensus)))
    for name in (extra.split(",") if extra else []):
        if name:
            files.append((name, review_labels(Path(name))))
    labels: Dict[str, Tuple[str, str, str]] = {}
    info: Dict[str, object] = {}
    for name, rows in files:
        kept = conflicts = malformed = 0
        for word, label, judge, detail in rows:
            norm, _ = vn.normalize(word)
            if vn.mechanical_reasons(norm, word):
                malformed += 1
                continue
            old = labels.get(norm)
            if old is not None and old[0] != label:
                conflicts += 1
                if judge != "human":
                    labels[norm] = ("undecided", old[1] + "+" + judge, "conflict")
                    continue
            labels[norm] = (label, judge, detail)
            kept += 1
        info[name] = {"rows": len(rows), "used": kept, "conflicting_with_an_earlier_label": conflicts,
                      "rejected_by_the_mechanical_filter": malformed,
                      "sha256": vc.sha256_file(Path(name))}
    return labels, info


# ---------------------------------------------------------------------------------------------
# Fit
# ---------------------------------------------------------------------------------------------


def fit_logistic(xs: Sequence[Sequence[float]], ys: Sequence[int], signs: Sequence[int]) -> Tuple[float, List[float]]:
    """Ridge logistic regression by projected gradient descent; each weight keeps its sign.

    The step is below 2 / L for the largest curvature L = (1 + features) / 4 of the mean loss with
    features in 0..1, so the descent cannot diverge. The iteration count is fixed: same rows, same model.
    """
    n = len(xs)
    k = len(signs)
    sparse = [[(i, v) for i, v in enumerate(x) if v] for x in xs]
    w = [0.0] * k
    pos = sum(ys)
    b = math.log((pos + 0.5) / (n - pos + 0.5))
    step = STEP_SAFETY * 8.0 / (1 + k)
    for _ in range(ITERATIONS):
        gb = 0.0
        gw = [0.0] * k
        for x, y in zip(sparse, ys):
            z = b
            for i, v in x:
                z += w[i] * v
            d = 1.0 / (1.0 + math.exp(-max(-30.0, min(30.0, z)))) - y
            gb += d
            for i, v in x:
                gw[i] += d * v
        b -= step * gb / n
        for i in range(k):
            w[i] -= step * (gw[i] + L2 * w[i]) / n
            if w[i] * signs[i] < 0:
                w[i] = 0.0
    return b, w


def threshold_for(scored: Sequence[Tuple[float, int]], precision: float) -> float:
    """The lowest score at and above which the fit rows reach the wanted precision."""
    ordered = sorted(scored, reverse=True)
    best = 1.0
    good = total = 0
    i = 0
    while i < len(ordered):
        j = i
        while j < len(ordered) and ordered[j][0] == ordered[i][0]:
            good += ordered[j][1]
            total += 1
            j += 1
        if good / total >= precision:
            best = ordered[i][0]
        i = j
    return math.floor(best * 1000) / 1000


def measure(scored: Sequence[Tuple[float, int]], t: float) -> Dict[str, object]:
    tp = sum(1 for p, y in scored if p >= t and y == 1)
    fp = sum(1 for p, y in scored if p >= t and y == 0)
    fn = sum(1 for p, y in scored if p < t and y == 1)
    tn = sum(1 for p, y in scored if p < t and y == 0)
    out: Dict[str, object] = {"threshold": t, "true_positive": tp, "false_positive": fp, "false_negative": fn,
                              "true_negative": tn}
    for name, k, n in (("precision", tp, tp + fp), ("recall", tp, tp + fn), ("specificity", tn, tn + fp)):
        if n:
            lo, hi = vc.wilson(k, n)
            out[name] = {"value": round(k / n, 4), "n": n, "wilson95": [round(lo, 4), round(hi, 4)]}
        else:
            out[name] = "NOT_MEASURED"
    return out


def _own_measure(scored: Sequence[Tuple[float, int]], rows: Sequence[Tuple[List[float], int, str]],
                 wanted: Dict[str, Tuple[str, str, str]], t_valid: float, t_high: float) -> object:
    own = [(p, y) for (p, y), (_, _, word) in zip(scored, rows) if wanted[word][1] != "ai-agreement"]
    if not own:
        return "NOT_MEASURED"
    return {"valid": measure(own, t_valid), "high": measure(own, t_high)}


def run_stage(run: vc.Run, labels: Optional[str] = None) -> Dict[str, object]:
    wanted, info = load_labels(run, labels)
    found: Dict[str, List[float]] = {}
    for rec in vp.joined(run):
        if rec.a[0] in wanted:
            found[rec.a[0]] = vp.features(rec)

    # labels.tsv: every labelled word, sorted, for the research table (label and judge only)
    with vc.Writer(run.work / "labels.tsv") as out:
        for word in sorted(wanted):
            label, judge, _ = wanted[word]
            out.row((word, label, judge, part_of(word), 1 if word in found else 0))

    rows = {"fit": [], "held-out": []}          # type: Dict[str, List[Tuple[List[float], int, str]]]
    absent = {"fit": {"valid": 0, "invalid": 0}, "held-out": {"valid": 0, "invalid": 0}}
    counts: Dict[str, int] = {}
    judges: Dict[str, int] = {}
    for word in sorted(wanted):
        label, judge, _ = wanted[word]
        counts[label] = counts.get(label, 0) + 1
        judges[judge] = judges.get(judge, 0) + 1
        if label not in ("valid", "invalid"):
            continue
        part = part_of(word)
        if word not in found:
            absent[part][label] += 1
            continue
        rows[part].append((found[word], 1 if label == "valid" else 0, word))

    xs = [r[0] for r in rows["fit"]]
    ys = [r[1] for r in rows["fit"]]
    if not xs or sum(ys) in (0, len(ys)):
        raise SystemExit("fit: the fit part needs labelled words of both kinds")
    b, w = fit_logistic(xs, ys, vp.FEATURE_SIGNS)
    model = vp.Model(b, tuple(w), 0.5, 0.5)
    scored = {part: [(round(model.score(x), 6), y) for x, y, _ in rows[part]] for part in rows}
    # Thresholds are chosen on the fit rows that were sampled from this pipeline's own vocabulary
    # when there are enough of them: the earlier lexicon's words are nearly all valid and would
    # make any threshold look precise.
    own = [(p, y) for (p, y), (_, _, word) in zip(scored["fit"], rows["fit"]) if wanted[word][1] != "ai-agreement"]
    basis = own if len(own) >= MIN_OWN_ROWS and 0 < sum(y for _, y in own) < len(own) else scored["fit"]
    t_valid = threshold_for(basis, PRECISION_VALID)
    t_high = max(t_valid, threshold_for(basis, PRECISION_HIGH))

    document = {
        "features": list(vp.FEATURE_NAMES), "signs": list(vp.FEATURE_SIGNS),
        "what_each_feature_measures": {f[0]: f[2] for f in vp.FEATURES},
        "intercept": round(b, 6), "weights": [round(x, 6) for x in w],
        "thresholds": {"valid": t_valid, "high": t_high},
        "thresholds_chosen_on": ("fit rows sampled from this pipeline's vocabulary" if basis is own else "all fit rows")
                                + f" ({len(basis)} rows, each row counting once)",
        "parameters": {"ridge": L2, "iterations": ITERATIONS, "step_safety": STEP_SAFETY, "held_out_fifths": HELD_OUT_FIFTHS,
                       "precision_wanted_valid": PRECISION_VALID, "precision_wanted_high": PRECISION_HIGH},
    }
    vc.write_json(run.work / "validity-model.json", document)

    with vc.Writer(run.work / "labels.scored.tsv") as out:
        out.row(("word", "label", "part", "score") + vp.FEATURE_NAMES)
        for part in ("fit", "held-out"):
            for (x, y, word), (p, _) in zip(rows[part], scored[part]):
                out.row((word, "valid" if y else "invalid", part, f"{p:.3f}", *[f"{v:.3f}" for v in x]))

    stats: Dict[str, object] = {
        "label_files": info, "labelled_words": len(wanted), "labels": dict(sorted(counts.items())),
        "judges": dict(sorted(judges.items())),
        "labelled_words_found_in_the_attestation_table": len(found),
        "fit_rows": {"valid": sum(ys), "invalid": len(ys) - sum(ys)},
        "held_out_rows": {"valid": sum(r[1] for r in rows["held-out"]),
                          "invalid": sum(1 - r[1] for r in rows["held-out"])},
        "labelled_words_not_attested_by_any_source": absent,
        "model": document,
        "fit_part": {"valid": measure(scored["fit"], t_valid), "high": measure(scored["fit"], t_high)},
        "fit_part_sampled_rows": {"valid": measure(own, t_valid), "high": measure(own, t_high)} if own else "NOT_MEASURED",
        "held_out_part_sampled_rows": _own_measure(scored["held-out"], rows["held-out"], wanted, t_valid, t_high),
        "held_out_part": {"valid": measure(scored["held-out"], t_valid), "high": measure(scored["held-out"], t_high)},
        "note": "labels are judgements of language models, not of a linguist; the labelled words were drawn from "
                "an earlier lexicon and from this pipeline's samples, not at random from the vocabulary",
    }
    run.write_stats("fit", stats)
    return stats
