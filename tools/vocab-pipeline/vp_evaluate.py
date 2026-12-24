#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Checks the finished columns against the labelled words, the held-out part apart from the fit part.

Three questions, each answered with counts and Wilson intervals:

    validated gate       does band ``valid`` or ``high`` keep the words labelled valid and leave
                         out the ones labelled invalid?
    correct-word gate    the gate the keyboard uses to treat a word as correctly spelled
                         (validated and an acceptable spelling): here a labelled misspelling
                         counts as a negative too
    spelling column      of the words labelled as misspellings, how many does the spelling column
                         flag, and how many valid words does it flag wrongly?

A labelled word that no source attests is not in the vocabulary at all: it counts as left out.
Labels are judgements of language models unless the judge says ``human``.
"""

from __future__ import annotations

from typing import Dict, List, Tuple

import vp_common as vc
import vp_properties as vp

C = vp.COL
FLAGGED = (vp.S_MISSPELLING, vp.S_SUSPECT, vp.S_JOINED, vp.S_SECONDARY)


def _rate(k: int, n: int) -> object:
    if n == 0:
        return "NOT_MEASURED"
    lo, hi = vc.wilson(k, n)
    return {"value": round(k / n, 4), "k": k, "n": n, "wilson95": [round(lo, 4), round(hi, 4)]}


def _gate(rows: List[Tuple[str, bool]], negatives: Tuple[str, ...]) -> Dict[str, object]:
    tp = sum(1 for lab, passed in rows if lab == "valid" and passed)
    fn = sum(1 for lab, passed in rows if lab == "valid" and not passed)
    fp = sum(1 for lab, passed in rows if lab in negatives and passed)
    tn = sum(1 for lab, passed in rows if lab in negatives and not passed)
    return {"precision": _rate(tp, tp + fp), "recall": _rate(tp, tp + fn), "negatives_left_out": _rate(tn, tn + fp)}


def run_stage(run: vc.Run) -> Dict[str, object]:
    labels: Dict[str, Tuple[str, str, str]] = {}
    for r in vc.rows(run.work / "labels.tsv"):
        labels[r[0]] = (r[1], r[2], r[3])
    seen: Dict[str, Tuple[str, str, str, str]] = {}
    for row in vc.rows(run.out / "research.tsv.gz", skip_header=True):
        if row[0] in labels:
            seen[row[0]] = (row[C["validity_band"]], row[C["spelling"]], row[C["tier"]], row[C["distribution"]])
    result: Dict[str, object] = {}
    with vc.Writer(run.work / "labels.evaluated.tsv") as out:
        out.row(("word", "label", "judge", "part", "validity_band", "spelling", "tier"))
        for word in sorted(labels):
            lab, judge, part = labels[word]
            s = seen.get(word, ("absent", "-", "-", "-"))
            out.row((word, lab, judge, part, s[0], s[1], s[2]))
    groups: Dict[str, List[str]] = {}
    for word, (lab, judge, part) in labels.items():
        groups.setdefault(part, []).append(word)
        groups.setdefault(part + " / " + judge.split("+")[0], []).append(word)
    for name in sorted(groups):
        validated: List[Tuple[str, bool]] = []
        correct: List[Tuple[str, bool]] = []
        high: List[Tuple[str, bool]] = []
        flagged_mis = n_mis = flagged_valid = n_valid = absent = 0
        for word in groups[name]:
            lab = labels[word][0]
            band, level, _, _ = seen.get(word, ("absent", "-", "-", "-"))
            if band == "absent":
                absent += 1
            ok = band in vp.VALIDATED_BANDS
            validated.append((lab, ok))
            correct.append((lab, ok and level in vp.CORRECT_LEVELS))
            high.append((lab, band == vp.BAND_HIGH and level in vp.FIRM_LEVELS + (vp.S_SECONDARY,)))
            if band != "absent":
                if lab == "misspelling":
                    n_mis += 1
                    flagged_mis += level in FLAGGED
                elif lab == "valid":
                    n_valid += 1
                    flagged_valid += level in FLAGGED
        result[name] = {
            "labelled_words": len(groups[name]), "not_attested_by_any_source": absent,
            "labels": {k: sum(1 for w in groups[name] if labels[w][0] == k) for k in ("valid", "invalid", "misspelling", "undecided")},
            "validated_gate": _gate(validated, ("invalid",)),
            "correct_word_gate": _gate(correct, ("invalid", "misspelling")),
            "high_confidence_gate": _gate(high, ("invalid", "misspelling")),
            "spelling_column": {"labelled_misspellings_flagged": _rate(flagged_mis, n_mis),
                                "valid_words_flagged": _rate(flagged_valid, n_valid)},
        }
    stats: Dict[str, object] = {
        "by_part_and_judge": result,
        "note": "the held-out part was not used to fit the model or to choose a threshold; labels are judgements of "
                "language models unless the judge is human",
    }
    run.write_stats("evaluate", stats)
    return stats
