#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Coverage of development text by the vocabulary, against the project's 50,000-row open list.

Only ``dev.txt`` of each prepared corpus is read; a test split or held-out file is never opened
(``vp_common.guard`` refuses them). A token is covered by a set when its normalized form is a
word of the set. Tokens that the mechanical filter would reject (digits, Latin) are not Nepali
word tokens and are left out of the denominator; their number is reported.

The source ``wikimedia-newiki-dev`` is made of the Wikipedia development text itself, so every
set is also counted without the words that only that source attests.
"""

from __future__ import annotations

import re
from pathlib import Path
from typing import Dict, List, Optional

import vp_common as vc
import vp_morph as vm
import vp_normalize as vn
import vp_properties as vp

C = vp.COL
TOKEN = re.compile("[\u0900-\u0963\u0971-\u097f\u200c\u200d]+")
DEV_SOURCE = "wikimedia-newiki-dev"
SETS = ("open_list_50k", "validated", "validated_correct", "high_confidence", "production_cleared",
        "production_suggestion", "production_without_dev_source", "production_b_entries_alone",
        "production_c_entries_alone", "research")


def dev_files(run: vc.Run) -> List[Path]:
    return [vc.guard(p) for p in sorted(run.corpus.glob("*/dev.txt"))] if run.corpus.exists() else []


def count_tokens(files: List[Path]) -> Dict[str, List[int]]:
    """word -> count per file (the list index is the file's)."""
    counts: Dict[str, List[int]] = {}
    cache: Dict[str, str] = {}
    for i, path in enumerate(files):
        with vc.open_read(path) as f:
            for line in f:
                for t in TOKEN.findall(line):
                    w = cache.get(t)
                    if w is None:
                        norm = vn.normalize(t)[0]
                        w = "" if vn.mechanical_reasons(norm, t) else norm
                        cache[t] = w
                    if not w:
                        w = "\x00rejected"
                    c = counts.get(w)
                    if c is None:
                        c = counts[w] = [0] * len(files)
                    c[i] += 1
    return counts


def run_stage(run: vc.Run, jar: Optional[str] = None, java: Optional[str] = None) -> Dict[str, object]:
    files = dev_files(run)
    names = [p.parent.name for p in files]
    counts = count_tokens(files)
    rejected = counts.pop("\x00rejected", [0] * len(files))
    totals = [sum(c[i] for c in counts.values()) for i in range(len(files))]
    listed = vm.open_list_words(vm.roots_file(run))
    covered = {s: [0] * len(files) for s in SETS}
    types = {s: 0 for s in SETS}

    def add(name: str, c: List[int]) -> None:
        types[name] += 1
        row = covered[name]
        for i, n in enumerate(c):
            row[i] += n

    for w, c in counts.items():
        if w in listed:
            add("open_list_50k", c)
    stored: Dict[str, str] = {}
    prod = run.out / "production-cleared.tsv.gz"
    if prod.exists():
        header = next(vc.rows(prod))
        si = header.index("stored")
        for row in vc.rows(prod, skip_header=True):
            if row[0] in counts:
                stored[row[0]] = row[si]
    for row in vc.rows(run.out / "research.tsv.gz", skip_header=True):
        c = counts.get(row[0])
        if c is None:
            continue
        add("research", c)
        band, level = row[C["validity_band"]], row[C["spelling"]]
        if band not in vp.VALIDATED_BANDS:
            continue
        add("validated", c)
        if level not in vp.CORRECT_LEVELS:
            continue
        add("validated_correct", c)
        if band == vp.BAND_HIGH and level != vp.S_UNDECIDED:
            add("high_confidence", c)
        if row[C["distribution"]] in vp.ELIGIBLE:
            add("production_cleared", c)
            if row[C["tier"]] in ("COMMON", "INFLECTED", "PROPER_NOUN"):
                add("production_suggestion", c)
            if row[C["sole_source"]] != DEV_SOURCE:
                add("production_without_dev_source", c)
            # what the stored entries cover without the engine: (b) roots and unrecognised forms, (c) also frequent forms
            how = stored.get(row[0], "")
            if how == "root" or how == "form:stored-not-recognised":
                add("production_b_entries_alone", c)
                add("production_c_entries_alone", c)
            elif how == "form:stored-frequent":
                add("production_c_entries_alone", c)

    def table(name: str) -> Dict[str, object]:
        out: Dict[str, object] = {"types_found_in_dev_text": types[name]}
        for i, corpus in enumerate(names):
            out[corpus] = round(covered[name][i] / totals[i], 6) if totals[i] else "NOT_MEASURED"
        total = sum(totals)
        out["all_dev_text"] = round(sum(covered[name]) / total, 6) if total else "NOT_MEASURED"
        return out

    stats: Dict[str, object] = {
        "dev_files": names,
        "word_tokens": dict(zip(names, totals)), "tokens_left_out_as_not_nepali_words": dict(zip(names, rejected)),
        "distinct_words_in_dev_text": len(counts),
        "token_coverage": {s: table(s) for s in SETS},
        "notes": {
            "storage": "production_cleared is choice (a), all forms stored. Under (b) and (c) the engine recognises "
                       "the forms that are not stored (each was seen to be recognised from a stored root), so with "
                       "the engine their coverage equals (a); the two entries_alone rows show what the stored "
                       "entries cover without the engine",
            "in_sample": "the type lists of several sources were counted from text that includes these development "
                         "files, so coverage of the vocabulary sets is measured on text the vocabulary has seen; "
                         "production_without_dev_source removes the one source that is nothing but development text",
        },
    }
    run.write_stats("coverage", stats)
    return stats
