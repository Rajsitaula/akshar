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

The size sweep. A keyboard stores a list of a fixed size, so the production list is also cut to
its N highest-weighted words and the cut is measured, for two lists (the cleared one, and the
larger one that also counts words only sources with unresolved bulk terms attest) and several
vocabularies (recognition: every row; suggestion: the tiers a keyboard offers, under each policy
of ``POLICIES``). The order is the weight, then the count, then the word; the cleared list is
ordered by its cleared weight and count, the larger list by the weight and count over all sources.
This is a share of development-text tokens that are words of the list. It is not typing accuracy
and not voice accuracy.

The readings of the strict validity (``vp_properties.STEPS``) are measured one by one where the
table has them: for each reading the development tokens that the rows it keeps cover (recognition)
and those of the kept rows with an offered tier (suggestion), as exact token counts per file, so
that any group of files can be summed. The same is counted for the eligibility columns.

The suggestion policies are computed from the tier and the spelling level of a row, so the table
of an earlier run can be measured with them too. Whether the tier of a run already holds back a
level is that run's own rule; the policy only says which levels are held back on top of it.
"""

from __future__ import annotations

import re
from pathlib import Path
from array import array
from typing import Dict, Iterator, List, Optional, Sequence, Tuple

import vp_common as vc
import vp_morph as vm
import vp_normalize as vn
import vp_properties as vp

C = vp.COL
TOKEN = re.compile("[\u0900-\u0963\u0971-\u097f\u200c\u200d]+")
DEV_SOURCE = "wikimedia-newiki-dev"
OFFERED_TIERS = ("COMMON", "INFLECTED", "PROPER_NOUN")
# Suggestion policy -> the spelling levels it holds back (recognized, never offered).
POLICIES: Dict[str, Tuple[str, ...]] = {
    "suggestion": (),
    "suggestion_without_contested": (vp.S_CONTESTED,),
    "suggestion_without_undecided": (vp.S_UNDECIDED,),
    "suggestion_strict": (vp.S_CONTESTED, vp.S_UNDECIDED),
}
SETS = ("open_list_50k", "validated", "validated_correct", "high_confidence", "production_cleared") + tuple(
    "production_" + name for name in POLICIES) + tuple(
    "production_" + name + "_by_cleared_evidence" for name in ("suggestion", "suggestion_strict")) + (
    "production_without_dev_source", "production_b_entries_alone", "production_c_entries_alone", "research")
SIZES = (50_000, 100_000, 165_000, 250_000, 500_000, 1_000_000)
LISTS = ("cleared", "larger")
VOCABULARIES = ("recognition", "suggestion", "suggestion_without_undecided", "suggestion_strict")
CLEARED_EVIDENCE = ("suggestion_by_cleared_evidence", "suggestion_strict_by_cleared_evidence")
COUNT_BITS = 44


def offered_by(row: Sequence[str], col: Dict[str, int], tier_column: str = "tier") -> Dict[str, bool]:
    """Policy -> whether the row is offered under it; empty when the table has no such tier column."""
    if tier_column not in col:
        return {}
    offered = row[col[tier_column]] in OFFERED_TIERS
    level = row[col["spelling"]]
    return {name: offered and level not in held for name, held in POLICIES.items()}


def sweep_key(weight: int, count: int) -> int:
    """One integer that orders rows by weight, then by count."""
    return (weight << COUNT_BITS) | min(count, (1 << COUNT_BITS) - 1)


def cut_of(keys: Sequence[int], size: int) -> Tuple[int, int]:
    """(key of the last row inside the cut, how many rows with exactly that key are inside).

    ``keys`` is sorted from the highest down. A list shorter than ``size`` is inside as a whole."""
    if size >= len(keys):
        return -1, 0
    cut = keys[size - 1]
    above = 0
    lo, hi = 0, size
    while lo < hi:                      # first index whose key is not above the cut
        mid = (lo + hi) // 2
        if keys[mid] > cut:
            lo = mid + 1
        else:
            hi = mid
    above = lo
    return cut, size - above


STRICT_BAND = "validity_band_strict"


def production_rows(research: Path, strict: bool = False) -> Iterator[List[str]]:
    """The rows of the research table that are the production list: a tier is assigned and the word is eligible.

    With ``strict`` only the rows that the strict reading of the validity keeps."""
    header = next(vc.rows(research))
    tier, dist = header.index("tier"), header.index("distribution")
    band = header.index(STRICT_BAND) if strict else -1
    for row in vc.rows(research, skip_header=True):
        if row[tier] != "-" and row[dist] in vp.ELIGIBLE and (band < 0 or row[band] in vp.VALIDATED_BANDS):
            yield row


def size_sweep(research: Path, counts: Dict[str, List[int]], total: int, strict: bool = False) -> Dict[str, object]:
    """Development-token coverage of the N highest-weighted rows of each list and vocabulary."""
    header = next(vc.rows(research))
    col = {name: i for i, name in enumerate(header)}

    with_cleared_evidence = "tier_cleared" in col

    def keys_of(row: Sequence[str]) -> Dict[str, Optional[int]]:
        offered = offered_by(row, col)
        cleared = row[col["distribution"]] == vp.D_ELIGIBLE
        kc = sweep_key(int(row[col["w_cleared"]]), int(row[col["count_cleared"]]))
        ka = sweep_key(int(row[col["w_all"]]), int(row[col["count_all"]]))
        keys: Dict[str, Optional[int]] = {"cleared/recognition": kc if cleared else None, "larger/recognition": ka}
        for policy in VOCABULARIES[1:]:
            keys["cleared/" + policy] = kc if cleared and offered[policy] else None
            keys["larger/" + policy] = ka if offered[policy] else None
        if with_cleared_evidence:
            by_cleared = offered_by(row, col, "tier_cleared")
            keys["cleared/suggestion_by_cleared_evidence"] = kc if cleared and by_cleared["suggestion"] else None
            keys["cleared/suggestion_strict_by_cleared_evidence"] = \
                kc if cleared and by_cleared["suggestion_strict"] else None
        return keys

    names = [f"{l}/{v}" for l in LISTS for v in VOCABULARIES]
    if with_cleared_evidence:
        names += ["cleared/" + v for v in CLEARED_EVIDENCE]
    keys: Dict[str, array] = {n: array("q") for n in names}
    for row in production_rows(research, strict):
        for n, k in keys_of(row).items():
            if k is not None:
                keys[n].append(k)
    cuts: Dict[str, List[Tuple[int, int]]] = {}
    rows_in: Dict[str, int] = {}
    for n in names:
        ordered = sorted(keys[n], reverse=True)
        rows_in[n] = len(ordered)
        cuts[n] = [cut_of(ordered, size) for size in SIZES]
        del ordered
    del keys
    ties = {n: [0] * len(SIZES) for n in names}
    covered = {n: [0] * (len(SIZES) + 1) for n in names}
    found = {n: [0] * (len(SIZES) + 1) for n in names}
    for row in production_rows(research, strict):
        c = counts.get(row[0])
        tokens = sum(c) if c is not None else 0
        for n, k in keys_of(row).items():
            if k is None:
                continue
            for i, (cut, quota) in enumerate(cuts[n]):
                inside = k > cut
                if not inside and k == cut and ties[n][i] < quota:
                    ties[n][i] += 1          # equal weight and count: the words that sort first are inside
                    inside = True
                if inside and tokens:
                    covered[n][i] += tokens
                    found[n][i] += 1
            if tokens:
                covered[n][-1] += tokens
                found[n][-1] += 1
    out: Dict[str, object] = {
        "sizes": list(SIZES) + ["full"], "order": "weight, then count, then the word in code point order",
        "weight_and_count_of": {"cleared": "cleared sources (w_cleared, count_cleared)",
                                "larger": "all sources (w_all, count_all)"},
        "offered_tiers": list(OFFERED_TIERS),
        "policies": {name: "held back: " + (", ".join(held) or "nothing") for name, held in POLICIES.items()},
        "by_cleared_evidence": "the tier decided from cleared sources only (column tier_cleared)"
                               if with_cleared_evidence else "NOT_MEASURED: the table has no such tier",
        "lists": names,
    }
    for n in names:
        table: Dict[str, object] = {"rows_of_the_full_list": rows_in[n]}
        for i, size in enumerate(list(SIZES) + ["full"]):
            label = str(size)
            if size != "full" and size >= rows_in[n]:
                table[label] = {"rows": rows_in[n], "note": "the list is not larger than this size",
                                "token_coverage": round(covered[n][-1] / total, 6) if total else "NOT_MEASURED",
                                "dev_types": found[n][-1]}
            else:
                table[label] = {"rows": rows_in[n] if size == "full" else size,
                                "token_coverage": round(covered[n][i] / total, 6) if total else "NOT_MEASURED",
                                "dev_types": found[n][i]}
        out[n] = table
    return out


STEP_COLUMN = "strict_steps"
FIRST_READING = "first"
# Sets read from the eligibility columns: name -> (column, values, whether an offered tier is asked).
ELIGIBILITY_SETS: Dict[str, Tuple[str, Tuple[str, ...], bool]] = {
    "recognition_yes": ("recognition", (vp.E_YES,), False),
    "recognition_yes_or_candidate": ("recognition", (vp.E_YES, vp.E_CANDIDATE), False),
    "suggestion_yes": ("suggestion", (vp.E_YES,), True),
    "suggestion_yes_or_secondary": ("suggestion", (vp.E_YES, vp.E_SECONDARY), True),
    "suggestion_yes_secondary_or_doubted": ("suggestion", (vp.E_YES, vp.E_SECONDARY, vp.E_DOUBTED), True),
}


def step_sets(row: Sequence[str], col: Dict[str, int]) -> List[Tuple[bool, bool]]:
    """(recognised, offered) of one row for the first reading and then for each reading of ``vp.STEPS``.

    A row of the production list (validated and a correct spelling level in the first reading) is
    recognised by a reading that keeps it, and offered when its tier is one a keyboard offers. A
    reading that reads the revised spelling level also recognises the words that only that level
    lets in (an accepted alternative that the first reading called a mistake); no tier is assigned
    to those, so nothing offers them."""
    steps, revised = row[col[STEP_COLUMN]], row[col["spelling_strict"]]
    in_list = row[col["validity_band"]] in vp.VALIDATED_BANDS and row[col["spelling"]] in vp.CORRECT_LEVELS
    offered = in_list and row[col["tier"]] in OFFERED_TIERS
    out = [(in_list, offered)]
    for i, rules in enumerate(vp.STEP_RULES):
        kept = vp.step_keeps(steps, i, revised) and (in_list or "s" in rules)
        out.append((kept, kept and offered))
    return out


def eligibility_sets(row: Sequence[str], col: Dict[str, int]) -> Dict[str, bool]:
    """Set of ``ELIGIBILITY_SETS`` -> whether the row is in it."""
    offered = row[col["tier"]] in OFFERED_TIERS
    return {name: row[col[column]] in values and (offered or not tier)
            for name, (column, values, tier) in ELIGIBILITY_SETS.items()}


class StepCoverage:
    """Development tokens covered under each reading of the strict validity, per list and per file."""

    def __init__(self, files: Sequence[str]) -> None:
        self.files = list(files)
        self.names = [FIRST_READING] + list(vp.STEPS)
        self.sets = [f"{v}/{n}" for v in ("recognition", "suggestion") for n in self.names] + list(ELIGIBILITY_SETS)
        self.covered = {l: {s: [0] * len(self.files) for s in self.sets} for l in LISTS}
        self.types = {l: {s: 0 for s in self.sets} for l in LISTS}

    def add(self, row: Sequence[str], col: Dict[str, int], c: Sequence[int]) -> None:
        dist = row[col["distribution"]]
        if dist not in vp.ELIGIBLE:
            return
        inside = [name for name, yes in eligibility_sets(row, col).items() if yes]
        for name, (recognised, offered) in zip(self.names, step_sets(row, col)):
            if recognised:
                inside.append("recognition/" + name)
            if offered:
                inside.append("suggestion/" + name)
        for l in LISTS if dist == vp.D_ELIGIBLE else LISTS[1:]:
            for s in inside:
                self.types[l][s] += 1
                cov = self.covered[l][s]
                for i, n in enumerate(c):
                    cov[i] += n

    def stats(self, totals: Sequence[int]) -> Dict[str, object]:
        total = sum(totals)
        out: Dict[str, object] = {
            "what": "development tokens that are words of the list under each reading of the strict validity: "
                    "recognition is every row the reading keeps (a reading that reads the revised spelling level "
                    "also keeps the accepted alternatives that are no row of the production list), suggestion the "
                    "kept rows whose tier a keyboard offers. The sets after them are read from the columns "
                    "recognition and suggestion; a suggestion set also asks for an offered tier. Exact token counts "
                    "per file, so that a group of files can be summed. A share of development tokens: not typing "
                    "accuracy and not voice accuracy",
            "readings": {FIRST_READING: "the production list of the first reading", **vp.STEP_TEXT},
            "order_of_readings": self.names, "order_of_sets": self.sets,
            "files": self.files, "word_tokens": dict(zip(self.files, totals)),
        }
        for l in LISTS:
            table: Dict[str, object] = {}
            for s in self.sets:
                cov = self.covered[l][s]
                table[s] = {"dev_types": self.types[l][s], "covered_tokens": dict(zip(self.files, cov)),
                            "all_dev_text": round(sum(cov) / total, 6) if total else "NOT_MEASURED"}
            out[l] = table
        return out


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
    global C
    # by the header of the file, so that the table of an earlier run with other columns can be measured too
    C = {name: i for i, name in enumerate(next(vc.rows(run.out / "research.tsv.gz")))}
    files = dev_files(run)
    names = [p.parent.name for p in files]
    counts = count_tokens(files)
    rejected = counts.pop("\x00rejected", [0] * len(files))
    totals = [sum(c[i] for c in counts.values()) for i in range(len(files))]
    listed = vm.open_list_words(vm.roots_file(run))
    covered = {s: [0] * len(files) for s in SETS}
    types = {s: 0 for s in SETS}
    with_strict = STRICT_BAND in C
    # the same sets when only the rows that the strict reading of the validity keeps are counted
    covered_s = {s: [0] * len(files) for s in SETS}
    types_s = {s: 0 for s in SETS}
    in_strict = False
    by_step = StepCoverage(names) if STEP_COLUMN in C else None

    def add(name: str, c: List[int]) -> None:
        types[name] += 1
        row = covered[name]
        for i, n in enumerate(c):
            row[i] += n
        if in_strict:
            types_s[name] += 1
            row = covered_s[name]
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
        in_strict = False
        add("research", c)
        if by_step is not None:
            by_step.add(row, C, c)
        band, level = row[C["validity_band"]], row[C["spelling"]]
        if band not in vp.VALIDATED_BANDS:
            continue
        in_strict = with_strict and row[C[STRICT_BAND]] in vp.VALIDATED_BANDS
        add("validated", c)
        if level not in vp.CORRECT_LEVELS:
            continue
        add("validated_correct", c)
        if band == vp.BAND_HIGH and (level in vp.FIRM_LEVELS or level == vp.S_SECONDARY):
            keep, in_strict = in_strict, in_strict and row[C[STRICT_BAND]] == vp.BAND_HIGH
            add("high_confidence", c)
            in_strict = keep
        if row[C["distribution"]] in vp.ELIGIBLE:
            add("production_cleared", c)
            for policy, offered in offered_by(row, C).items():
                if offered:
                    add("production_" + policy, c)
            by_cleared = offered_by(row, C, "tier_cleared")
            for policy in ("suggestion", "suggestion_strict"):
                if by_cleared.get(policy):
                    add("production_" + policy + "_by_cleared_evidence", c)
            if row[C["sole_source"]] != DEV_SOURCE:
                add("production_without_dev_source", c)
            # what the stored entries cover without the engine: (b) roots and unrecognised forms, (c) also frequent forms
            how = stored.get(row[0], "")
            if how == "root" or how == "form:stored-not-recognised":
                add("production_b_entries_alone", c)
                add("production_c_entries_alone", c)
            elif how == "form:stored-frequent":
                add("production_c_entries_alone", c)

    def table(name: str, strict: bool = False) -> Dict[str, object]:
        cov, typ = (covered_s, types_s) if strict else (covered, types)
        out: Dict[str, object] = {"types_found_in_dev_text": typ[name]}
        for i, corpus in enumerate(names):
            out[corpus] = round(cov[name][i] / totals[i], 6) if totals[i] else "NOT_MEASURED"
        total = sum(totals)
        out["all_dev_text"] = round(sum(cov[name]) / total, 6) if total else "NOT_MEASURED"
        return out

    sweep = size_sweep(run.out / "research.tsv.gz", counts, sum(totals))
    by_band = [s for s in SETS if s not in ("open_list_50k", "research")
               and ("tier_cleared" in C or not s.endswith("_by_cleared_evidence"))]
    stats: Dict[str, object] = {
        "dev_files": names,
        "word_tokens": dict(zip(names, totals)), "tokens_left_out_as_not_nepali_words": dict(zip(names, rejected)),
        "distinct_words_in_dev_text": len(counts),
        "token_coverage": {s: table(s) for s in SETS
                           if "tier_cleared" in C or not s.endswith("_by_cleared_evidence")},
        "size_sweep": sweep,
        "strict_reading": {
            "what": "the same sets and the same size sweep when only the rows whose validity_band_strict is high or "
                    "valid are counted (high_confidence: high in both readings); the tiers, the weights and the "
                    "order are those of the first reading",
            "token_coverage": {s: table(s, True) for s in by_band},
            "size_sweep": size_sweep(run.out / "research.tsv.gz", counts, sum(totals), True),
        } if with_strict else "NOT_MEASURED: the table has no strict reading",
        "strict_steps": by_step.stats(totals) if by_step is not None
        else "NOT_MEASURED: the table has no column " + STEP_COLUMN,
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
