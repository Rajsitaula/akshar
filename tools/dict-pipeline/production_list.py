#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Reader of the production word list that the vocabulary pipeline writes (``tools/vocab-pipeline``).

The list is one row per validated word with an acceptable spelling. Its ``MANIFEST.json`` says
that a reader goes by the header and never by the position of a column, so everything here is
looked up by column name, and three choices are names too:

``policy``
    which pair of evidence and tier columns a build reads. ``cleared`` and ``cleared-strict`` read
    the evidence of the sources whose bulk terms are cleared (``w_cleared``, ``tier_cleared``,
    ``tier_cleared_strict``); ``all`` and ``all-strict`` read every source. A strict policy stores
    a doubted spelling as UNVERIFIED: recognized, never offered.
``validity_column``
    the column that says whether the word is validated. A later run of the pipeline can carry
    several readings of validity side by side; the build names the one it trusts. A row whose
    value is not one of ``accepted`` is not read.
``distribution``
    the values of the ``distribution`` column that may be read. The default is ``eligible`` alone:
    a row marked ``eligible:unresolved-only`` is attested only by sources whose terms are not
    settled, and is not read.

:func:`reconcile` asks the tier rule of this build (``tiers.py``) again from the facts of each row
and lists every row whose tier in the list differs, by cause. The list does not carry every fact
the rule reads (whether a list made by people holds the word is one), so a difference can have a
cause the row cannot show; it is counted under that name and not guessed away.

Python standard library only. No word is named here.
"""

from __future__ import annotations

import argparse
import gzip
import json
import sys
from collections import Counter
from pathlib import Path
from typing import Dict, FrozenSet, Iterable, Iterator, List, NamedTuple, Optional, Sequence, Tuple

import tiers

DEFAULT_VALIDITY_COLUMN = "validity_band"
ACCEPTED_BANDS: Tuple[str, ...] = ("high", "valid")
DEFAULT_DISTRIBUTION: Tuple[str, ...] = ("eligible",)
# Spelling levels that a strict policy holds back (``tiers.doubted_levels`` of the list's manifest).
DOUBTED_SPELLINGS: FrozenSet[str] = frozenset({"contested", "undecided"})
STORED_AT_RUN_TIME = "form:recognised-at-run-time"
KIND_FORM = "observed-form"
CATEGORY_NAME = "proper-noun"
CATEGORY_BOUND_MARKER = "bound-marker"


class Policy(NamedTuple):
    """The columns one policy reads."""

    name: str
    weight: str
    tier: str
    flags: str
    count: str
    groups: str
    pooled: str
    balanced: str
    strict: bool


def _policy(name: str, scope: str, strict: bool) -> Policy:
    cleared = scope == "cleared"
    base = "tier_cleared" if cleared else "tier"
    flags = "flags_cleared" if cleared else "flags"
    return Policy(
        name=name,
        weight="w_cleared" if cleared else "w_all",
        tier=base + "_strict" if strict else base,
        flags=flags + "_strict" if strict else flags,
        count="count_cleared" if cleared else "count_all",
        groups="text_groups_cleared" if cleared else "text_groups",
        pooled="pm_pooled_cleared" if cleared else "pm_pooled_all",
        balanced="pm_balanced_cleared" if cleared else "pm_balanced_all",
        strict=strict,
    )


POLICIES: Dict[str, Policy] = {
    "cleared": _policy("cleared", "cleared", False),
    "cleared-strict": _policy("cleared-strict", "cleared", True),
    "all": _policy("all", "all", False),
    "all-strict": _policy("all-strict", "all", True),
}

TIER_CODES: Dict[str, int] = {name: code for code, name in tiers.TIER_NAMES.items()}


class Row(NamedTuple):
    """One word of the list under one policy."""

    word: str
    kind: str                # root, observed-form or unanalysed
    stored: str              # how the list keeps the word (root, entry:..., form:...)
    stem: str                # the stem the engine reads the word from ("" without a reading)
    rule: str                # the engine's rule id of that reading
    weight: int              # 1..1000, the list's weight of the policy's scope
    tier: int                # the list's tier under the policy
    flags: int               # the list's flags byte under the policy
    count: int               # occurrences in the sources of the scope
    groups: int              # independent text origins of the scope that show the word
    per_million: float       # the larger of the pooled and the register-balanced rate
    spelling: str
    category: str
    starter: bool
    validity: str            # the value of the chosen validity column
    distribution: str

    @property
    def recognised_at_run_time(self) -> bool:
        """The engine reads the form from its stem on the device, without a record."""
        return self.stored == STORED_AT_RUN_TIME

    @property
    def doubted_spelling(self) -> bool:
        return self.spelling in DOUBTED_SPELLINGS


class ListError(ValueError):
    """The file is not a production list this reader can read."""


def open_text(path: Path):
    return gzip.open(path, "rt", encoding="utf-8") if path.suffix == ".gz" else path.open("r", encoding="utf-8")


def read_rows(
    path: Path,
    policy: str = "cleared",
    validity_column: str = DEFAULT_VALIDITY_COLUMN,
    accepted: Sequence[str] = ACCEPTED_BANDS,
    distribution: Sequence[str] = DEFAULT_DISTRIBUTION,
) -> Iterator[Row]:
    """The rows of ``path`` that the choices admit, in file order."""
    if policy not in POLICIES:
        raise ListError(f"unknown policy {policy!r}; one of {', '.join(sorted(POLICIES))}")
    p = POLICIES[policy]
    with open_text(path) as handle:
        header = handle.readline().rstrip("\n").split("\t")
        at = {name: i for i, name in enumerate(header)}
        needed = [
            "word", "kind", "stored", "stem", "rule", "spelling", "category", "starter", "distribution",
            p.weight, p.tier, p.flags, p.count, p.groups, p.pooled, p.balanced,
        ]
        missing = [name for name in needed if name not in at]
        if missing:
            raise ListError(f"{path.name}: no column {', '.join(missing)}")
        if validity_column not in at:
            choices = ", ".join(name for name in header if name.startswith("validity"))
            raise ListError(f"{path.name}: no validity column {validity_column!r}; the file has {choices}")
        accepted_set, distribution_set = frozenset(accepted), frozenset(distribution)
        iv, idist = at[validity_column], at["distribution"]
        ik, ist, istem, irule = at["kind"], at["stored"], at["stem"], at["rule"]
        iw, it, ifl, ic, ig = at[p.weight], at[p.tier], at[p.flags], at[p.count], at[p.groups]
        ipo, iba, isp, icat, istar = at[p.pooled], at[p.balanced], at["spelling"], at["category"], at["starter"]
        for line_number, line in enumerate(handle, start=2):
            cells = line.rstrip("\n").split("\t")
            if len(cells) != len(header):
                raise ListError(f"{path.name}:{line_number}: {len(cells)} cells, the header has {len(header)}")
            if cells[idist] not in distribution_set or cells[iv] not in accepted_set:
                continue
            tier = TIER_CODES.get(cells[it])
            if tier is None:
                raise ListError(f"{path.name}:{line_number}: unknown tier {cells[it]!r}")
            stem = cells[istem]
            yield Row(
                word=cells[0], kind=cells[ik], stored=cells[ist], stem="" if stem == "-" else stem,
                rule="" if cells[irule] == "-" else cells[irule], weight=int(cells[iw]), tier=tier,
                flags=int(cells[ifl]), count=int(cells[ic]), groups=int(cells[ig]),
                per_million=max(float(cells[ipo]), float(cells[iba])), spelling=cells[isp],
                category=cells[icat], starter=cells[istar] == "1", validity=cells[iv],
                distribution=cells[idist],
            )


def evidence_order(row: Row) -> Tuple[int, int, str]:
    """Sort key: the heavier word first, then the one seen more often, then the word itself."""
    return (-row.weight, -row.count, row.word)


def word_facts(row: Row, listed: Optional[bool] = None) -> tiers.WordFacts:
    """The fields of the tier rule that a row fills, as ``vp_tiers.facts`` of the vocabulary
    pipeline fills them. ``listed`` (a list made by people holds the word) is not a column of the
    production list: ``None`` leaves it out, and :func:`reconcile` names what that costs."""
    name = row.category == CATEGORY_NAME
    sources = set()
    if listed or (row.count <= 0 and not name):
        sources.add("open-word-list")
    if row.count > 0:
        sources.add("corpus")
    engine_root = row.stem if row.kind == KIND_FORM and row.stem != row.word else ""
    return tiers.WordFacts(
        word=row.word, sources=frozenset(sources), count=row.count, groups=row.groups,
        is_bound_marker=row.category == CATEGORY_BOUND_MARKER, strong_name=name,
        per_million=row.per_million if row.count > 0 else 0.0, starter_word=row.starter,
        engine_root=engine_root, engine_variant="@" in row.rule,
    )


class Difference(NamedTuple):
    word: str
    list_tier: str
    build_tier: str
    build_rule: str
    cause: str


def reconcile(
    rows: Sequence[Row], strict: bool, listed: Optional[Dict[str, bool]] = None
) -> Tuple[Counter, List[Difference]]:
    """Asks the tier rule again for every row. Returns the count of rows by (list tier, build tier)
    and the rows that differ, each with a cause. ``rows`` must be every row of one policy, because a
    form leans on the decision of its stem."""
    facts = {row.word: word_facts(row, None if listed is None else listed.get(row.word, False)) for row in rows}
    own = {word: tiers.assign_tier(f) for word, f in facts.items()}
    common_root = {word: tiers.is_common_root(own[word], f) for word, f in facts.items()}
    table: Counter = Counter()
    differences: List[Difference] = []
    for row in rows:
        f = facts[row.word]
        decision = tiers.form_of_common_entry(own[row.word], f, common_root.get(f.engine_root, False))
        tier = decision[0]
        if strict and row.doubted_spelling and tier != tiers.TIER_BOUND_MARKER:
            tier = tiers.TIER_UNVERIFIED
        table[(tiers.TIER_NAMES[row.tier], tiers.TIER_NAMES[tier])] += 1
        if tier == row.tier:
            continue
        if listed is None and row.category == CATEGORY_NAME:
            cause = "a name: whether a list made by people also holds it is not a column of the list"
        elif f.engine_root and f.engine_root not in facts:
            cause = "a form whose stem is not a row of the list that was read"
        else:
            cause = "not explained by the columns of the list"
        differences.append(
            Difference(row.word, tiers.TIER_NAMES[row.tier], tiers.TIER_NAMES[tier], decision[1], cause)
        )
    return table, differences


def summary(rows: Iterable[Row]) -> Dict[str, object]:
    by_tier: Counter = Counter()
    by_stored: Counter = Counter()
    total = 0
    for row in rows:
        total += 1
        by_tier[tiers.TIER_NAMES[row.tier]] += 1
        by_stored[row.stored] += 1
    offered = sum(by_tier[tiers.TIER_NAMES[t]] for t in (tiers.TIER_COMMON, tiers.TIER_INFLECTED, tiers.TIER_PROPER_NOUN))
    return {
        "rows": total, "by_tier": dict(sorted(by_tier.items())), "offered_freely": offered,
        "by_stored": dict(sorted(by_stored.items())),
    }


def parse_args(argv: Optional[Sequence[str]] = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("list", type=Path, help="production-cleared.tsv.gz of a run of the vocabulary pipeline")
    parser.add_argument("--policy", default="cleared", choices=sorted(POLICIES))
    parser.add_argument("--validity-column", default=DEFAULT_VALIDITY_COLUMN)
    parser.add_argument("--accepted", default=",".join(ACCEPTED_BANDS), help="comma-separated accepted values")
    parser.add_argument("--reconcile", action="store_true", help="ask the tier rule again and list the differences")
    parser.add_argument("--differences-out", type=Path, default=None)
    return parser.parse_args(argv)


def main(argv: Optional[Sequence[str]] = None) -> int:
    args = parse_args(argv)
    rows = list(read_rows(args.list, args.policy, args.validity_column, tuple(args.accepted.split(","))))
    report: Dict[str, object] = {"policy": args.policy, "validity_column": args.validity_column}
    report.update(summary(rows))
    if args.reconcile:
        table, differences = reconcile(rows, POLICIES[args.policy].strict)
        report["tier_in_list_then_in_build"] = {f"{a} -> {b}": n for (a, b), n in sorted(table.items()) if a != b}
        report["rows_that_differ"] = len(differences)
        report["differences_by_cause"] = dict(Counter(d.cause for d in differences))
        if args.differences_out is not None:
            with args.differences_out.open("w", encoding="utf-8") as out:
                out.write("word\tlist_tier\tbuild_tier\tbuild_rule\tcause\n")
                for d in differences:
                    out.write("\t".join(d) + "\n")
    json.dump(report, sys.stdout, ensure_ascii=False, indent=1)
    sys.stdout.write("\n")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
