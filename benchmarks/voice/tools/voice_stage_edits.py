#!/usr/bin/env python3
# Copyright 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""List every place where one stage changed the text of the stage before it, and what each
change did to the word errors.

  voice_stage_edits.py HYP.jsonl [--from live] [--to grammar] [--without NAME=OTHER.jsonl ...]
                       [--json-out edits.json] [--tsv-out edits.tsv]

An edit is one changed place between the two stages: a replaced word, a join or a split. Each
edit is judged on its own: it is applied alone to the earlier stage's text and the
utterance is scored again. The change in word errors says what that one edit did:

  fixed     fewer word errors (the edit repaired something the reference confirms)
  broke     more word errors (a word that matched the reference no longer does)
  neutral   the same number of word errors (wrong before and wrong after, or a change the
            profile does not see)

Four lenses are reported. `strict` and `normalized` are the scorer's headline profiles. Strict
keeps the punctuation that is attached to reference words, so it cannot see most word-level
repairs on a punctuated reference; normalised removes zero-width joiners, so it cannot see an
eyelash-ra repair. `normalized_keep_joiners` is the normalised profile without the zero-width rule
and exists only here, to judge joiner edits. `lenient_orthography` is the scorer's diagnostic
profile: it shows an edit whose effect the reference hides behind a second spelling of a nasal,
a sibilant or a vowel length (`सङ्क्रमित` against a reference that writes `संक्रमित`). The verdict is
mechanical: it trusts the reference. Whether a
"broke" edit is a real mistake or a second valid spelling needs a reader; the TSV has an empty
`judgement` column for that, and `reference_words` shows what the reference has at that place.

`--without NAME=OTHER.jsonl` attributes edits to a rule family: OTHER is the same run with that
family switched off (ShrotaBench `--replay-hyp ... --text-options off=NAME`). An edit that is
absent from OTHER is attributed to NAME. An edit that survives every switch is `unattributed`.
"""

from __future__ import annotations

import argparse
import json
import sys
from collections import Counter
from pathlib import Path
from typing import Dict, List, Optional, Sequence, Tuple

import voice_metrics as vm
import voice_normalize as vn

SCHEMA = "akshar.voice.edits/1"
KEEP_JOINERS = "normalized_keep_joiners"
LENIENT = "lenient_orthography"
PROFILES = ("strict", "normalized", KEEP_JOINERS, LENIENT)
_KEEP_JOINERS_RULES = tuple(r for r in vn.PROFILES["normalized"] if r != "remove_zero_width")


def normalize(text: str, profile: str) -> str:
    if profile == KEEP_JOINERS:
        return vn.apply_rules(text, _KEEP_JOINERS_RULES)
    return vn.normalize(text, profile)


def read(path: str) -> Dict[str, dict]:
    rows: Dict[str, dict] = {}
    for line in Path(path).read_text(encoding="utf-8").split("\n"):
        if line.strip():
            row = json.loads(line)
            key = f"{row['dataset']}/{row['split']}/{row['id']}"
            if key in rows:
                raise ValueError(f"{path}: duplicate utterance {key}")
            rows[key] = row
    return rows


def edits_between(before: Sequence[str], after: Sequence[str]) -> List[Tuple[int, int, int, int]]:
    """Changed places as (start, end) in ``before`` and (start, end) in ``after``.

    A replaced word, a join and a split are one edit each, also when they stand next to each
    other. A word that only appears or only disappears belongs to the edit beside it.
    """
    if list(before) == list(after):
        return []
    runs: List[List[int]] = []
    open_run = False       # the previous alignment step was a change
    has_pair = False       # the current run already holds a replacement, join or split
    for op in vm.align(before, after, boundaries=True):
        if op.kind == "ok":
            open_run = False
            continue
        pair = op.n > 0 and op.m > 0
        if not open_run or (pair and has_pair):
            runs.append([op.i, op.i, op.j, op.j])
            has_pair = False
        runs[-1][1], runs[-1][3] = op.i + op.n, op.j + op.m
        has_pair = has_pair or pair
        open_run = True
    return [(a0, a1, b0, b1) for a0, a1, b0, b1 in runs]


def errors(reference: str, words: Sequence[str], profile: str) -> int:
    ref = normalize(reference, profile).split()
    hyp = normalize(" ".join(words), profile).split()
    return 0 if ref == hyp else vm.count_ops(vm.align(ref, hyp), len(ref)).errors


def reference_words(reference: str, words: Sequence[str], start: int, end: int) -> str:
    """The reference words aligned with ``words[start:end]``, joiners kept. For a reader."""
    ref = normalize(reference, KEEP_JOINERS).split()
    hyp: List[str] = []
    owner: List[int] = []  # for each normalised hypothesis word, the index of its source word
    for index, word in enumerate(words):
        for part in normalize(word, KEEP_JOINERS).split():
            hyp.append(part)
            owner.append(index)
    picked: List[str] = []
    for op in vm.align(ref, hyp):
        if any(start <= owner[j] < end for j in range(op.j, op.j + op.m)):
            picked.extend(ref[op.i:op.i + op.n])
    return " ".join(picked)


def verdict(delta: int) -> str:
    return "fixed" if delta < 0 else "broke" if delta > 0 else "neutral"


def kind(before: Sequence[str], after: Sequence[str]) -> str:
    """A description of the edit that needs no reference and no lexicon."""
    a, b = "".join(before), "".join(after)
    strip = {ord(c): None for c in vn.ZERO_WIDTH}
    if a == b:
        return "join" if len(after) < len(before) else "split" if len(after) > len(before) \
            else "spacing"
    if a.translate(strip) == b.translate(strip):
        return "zero_width_only" if len(before) == len(after) else "zero_width_and_spacing"
    if len(before) != len(after):
        return "respelling_and_spacing"
    return "respelling"


def collect(rows: Dict[str, dict], first: str, second: str) -> List[dict]:
    found: List[dict] = []
    for key, row in rows.items():
        stages = row["stages"]
        if first not in stages or second not in stages:
            continue
        before, after = stages[first].split(), stages[second].split()
        base = {p: errors(row["ref_raw"], before, p) for p in PROFILES}
        for a0, a1, b0, b1 in edits_between(before, after):
            alone = before[:a0] + after[b0:b1] + before[a1:]
            delta = {p: errors(row["ref_raw"], alone, p) - base[p] for p in PROFILES}
            found.append({
                "utterance": key, "before": " ".join(before[a0:a1]),
                "after": " ".join(after[b0:b1]),
                "context": " ".join(before[max(0, a0 - 2):a1 + 2]),
                "kind": kind(before[a0:a1], after[b0:b1]),
                "delta": delta, "verdict": {p: verdict(delta[p]) for p in PROFILES},
                "reference_words": reference_words(
                    row["ref_raw"], alone, a0, a0 + (b1 - b0)),
                "reference": row["ref_raw"],
            })
    return found


def attribute(found: List[dict], without: Dict[str, List[dict]]) -> None:
    index = {name: Counter((e["utterance"], e["before"], e["after"]) for e in edits)
             for name, edits in without.items()}
    for edit in found:
        key = (edit["utterance"], edit["before"], edit["after"])
        owners = [name for name, present in index.items() if not present[key]]
        edit["family"] = "+".join(owners) if owners else "unattributed"


def summary(found: List[dict], rows: Dict[str, dict], first: str, second: str) -> dict:
    paired = [r for r in rows.values() if first in r["stages"] and second in r["stages"]]
    words = sum(len(r["stages"][first].split()) for r in paired)
    out: dict = {
        "utterances": len(paired),
        "utterances_changed": len({e["utterance"] for e in found}),
        "words_before": words,
        "edits": len(found),
        "words_touched": sum(len(e["before"].split()) for e in found),
        "by_kind": dict(sorted(Counter(e["kind"] for e in found).items())),
    }
    for profile in PROFILES:
        tally = Counter(e["verdict"][profile] for e in found)
        out[profile] = {
            "fixed": tally["fixed"], "broke": tally["broke"], "neutral": tally["neutral"],
            "net_word_errors_single_edits": sum(e["delta"][profile] for e in found),
            "net_word_errors_stage": sum(
                errors(r["ref_raw"], r["stages"][second].split(), profile)
                - errors(r["ref_raw"], r["stages"][first].split(), profile) for r in paired),
            "harmful_edit_rate": vm.rate(tally["broke"], len(found)),
            "broke_per_1000_words": vm.rate(1000 * tally["broke"], words),
        }
    families = sorted({e.get("family") for e in found} - {None})
    if families:
        out["by_family"] = {}
        for family in families:
            mine = [e for e in found if e["family"] == family]
            out["by_family"][family] = {"edits": len(mine), **{
                profile: {v: sum(e["verdict"][profile] == v for e in mine)
                          for v in ("fixed", "broke", "neutral")} | {
                    "net_word_errors": sum(e["delta"][profile] for e in mine)}
                for profile in PROFILES}}
    return out


def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = argparse.ArgumentParser(description=(__doc__ or "").split("\n")[0])
    parser.add_argument("hypotheses")
    parser.add_argument("--from", dest="first", default="live")
    parser.add_argument("--to", dest="second", default="grammar")
    parser.add_argument("--without", action="append", default=[], metavar="NAME=FILE")
    parser.add_argument("--json-out")
    parser.add_argument("--tsv-out")
    args = parser.parse_args(argv)
    try:
        rows = read(args.hypotheses)
        found = collect(rows, args.first, args.second)
        if args.without:
            without = {}
            for item in args.without:
                name, _, path = item.partition("=")
                other = read(path)
                if other.keys() != rows.keys():
                    raise ValueError(f"{path}: not the same utterances as {args.hypotheses}")
                # The earlier stage must be the same text, or the two runs are not comparable.
                if any(other[k]["stages"].get(args.first) != rows[k]["stages"].get(args.first)
                       for k in rows):
                    raise ValueError(f"{path}: stage {args.first} differs from {args.hypotheses}")
                without[name] = collect(other, args.first, args.second)
            attribute(found, without)
    except (OSError, ValueError, KeyError, json.JSONDecodeError) as error:
        print(f"error: {error}", file=sys.stderr)
        return 2
    report = {"schema": SCHEMA, "input": Path(args.hypotheses).name, "from": args.first,
              "to": args.second, "summary": summary(found, rows, args.first, args.second),
              "edits": found}
    if args.json_out:
        Path(args.json_out).write_text(
            json.dumps(report, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    if args.tsv_out:
        header = ("utterance", "family", "kind", "before", "after", "reference_words", "strict",
                  "normalized", KEEP_JOINERS, LENIENT, "judgement", "context", "reference")
        lines = ["\t".join(header)]
        for e in found:
            lines.append("\t".join((
                e["utterance"], e.get("family", ""), e["kind"], e["before"], e["after"],
                e["reference_words"], e["verdict"]["strict"], e["verdict"]["normalized"],
                e["verdict"][KEEP_JOINERS], e["verdict"][LENIENT], "", e["context"],
                e["reference"].replace("\t", " "))))
        Path(args.tsv_out).write_text("\n".join(lines) + "\n", encoding="utf-8")
    print(json.dumps(report["summary"], ensure_ascii=False, indent=1))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
