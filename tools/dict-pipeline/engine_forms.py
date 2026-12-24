#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""The engine's reading of lexicon entries as regular forms, as an input of the lexicon build.

The keyboard engine (``NepaliMorphology``) recognises far more regular forms than the affix grammar
of the base dictionary that the build uses: honorific and negative verb forms, emphatic forms,
converbs. A form without a record takes the tier of its root at run time, and a stored record
always wins (contract C6). So an entry that the build leaves RARE or UNVERIFIED only for want of
counts, and that the engine reads as a regular form of a common entry, was ranked below its
unlisted sister forms. The build therefore reads the engine's analysis of such entries from a
table and gives them the tier of a form (``tiers.form_of_common_entry``).

The table is made in three steps, because the engine is Kotlin and the build is Python:

    python3 tools/dict-pipeline/engine_forms.py words <report>/entries.tsv.gz > words.txt
    java -cp <core jar>:<kotlin-stdlib> org.akshar.linguistics.benchmark.MorphologyAnalyseCli \\
        --roots <output>/ne_NP/akshar_ne_v1.tsv < words.txt > analysis.tsv
    python3 tools/dict-pipeline/engine_forms.py table analysis.tsv tools/dict-pipeline/sources/akshar/engine_forms.tsv.gz

``words`` lists the entries the rule can apply to. ``table`` keeps the rows the engine reads as a
form of a root the lexicon lists, by a rule that is not a misspelling and not two words written as
one. A row is ``word<TAB>root<TAB>rule``; a rule that ends in ``@VARIANT`` is an accepted variant
spelling of the form. The table holds lexicon words and rule labels only. It goes stale when the
engine's rules or the vocabulary change: a stale row can only name a word or a root that is no
longer an entry, which the build ignores, and a missing row leaves an entry as it was.

Python standard library only.
"""

from __future__ import annotations

import argparse
import gzip
import sys
from pathlib import Path
from typing import Dict, Iterable, List, Optional, Sequence, Tuple

import tiers

TABLE_FILE = "engine_forms.tsv.gz"
HEADER = (
    "# akshar-engine-forms-v1",
    "# word\troot\trule   (MorphologyAnalyseCli, status form-of-known-root; see engine_forms.py)",
)
FORM_STATUS = "form-of-known-root"
VARIANT_MARK = "@VARIANT"
# Readings that are no support for a word: a misspelt form, two words written as one.
REJECTED_MARKS = ("@MISSPELT", "@JOINED")
# The rules whose entries the table is made for: the three that rule 8 can lift, and rule 8 itself
# so that a table made from a later build still holds the entries it lifted.
CANDIDATE_RULES = tiers.LIFTED_RULES | {tiers.FORM_OF_COMMON_RULE}


def candidate_words(entries_report: Path) -> List[str]:
    """The entries of a build report (``entries.tsv.gz``) that the rule can apply to."""
    out: List[str] = []
    with gzip.open(entries_report, "rt", encoding="utf-8") as f:
        head = f.readline().rstrip("\n").split("\t")
        word_at, rule_at = head.index("word"), head.index("rule")
        for line in f:
            cols = line.rstrip("\n").split("\t")
            if cols[rule_at] in CANDIDATE_RULES:
                out.append(cols[word_at])
    return out


def table_rows(analysis_lines: Iterable[str]) -> List[Tuple[str, str, str]]:
    """(word, root, rule) from the output of MorphologyAnalyseCli (word, stem, rule, status)."""
    rows: List[Tuple[str, str, str]] = []
    for line in analysis_lines:
        cols = line.rstrip("\n").split("\t")
        if len(cols) < 4 or cols[3] != FORM_STATUS or cols[0] == cols[1]:
            continue
        if any(mark in cols[2] for mark in REJECTED_MARKS):
            continue
        rows.append((cols[0], cols[1], cols[2]))
    return sorted(set(rows))


def write_table(path: Path, rows: Sequence[Tuple[str, str, str]]) -> None:
    with path.open("wb") as raw:
        with gzip.GzipFile(filename="", mode="wb", fileobj=raw, compresslevel=9, mtime=0) as gz:
            for line in HEADER:
                gz.write((line + "\n").encode("utf-8"))
            for row in rows:
                gz.write(("\t".join(row) + "\n").encode("utf-8"))


def read_table(path: Path) -> Dict[str, Tuple[str, str]]:
    """word -> (root, rule). An absent file is an empty table: the build then lifts nothing."""
    table: Dict[str, Tuple[str, str]] = {}
    if not path.is_file():
        return table
    with gzip.open(path, "rt", encoding="utf-8") as f:
        for line in f:
            if line.startswith("#"):
                continue
            cols = line.rstrip("\n").split("\t")
            if len(cols) == 3 and cols[0] and cols[1]:
                table[cols[0]] = (cols[1], cols[2])
    return table


def is_variant(rule: str) -> bool:
    return rule.endswith(VARIANT_MARK)


def rule_class(rule: str) -> str:
    """The rule label without its ending and marks: ``VERB.HONORIFIC:खानु+भयो`` -> ``VERB.HONORIFIC``."""
    return rule.split(":", 1)[0].split("@", 1)[0]


def main(argv: Optional[Sequence[str]] = None) -> int:
    p = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    sub = p.add_subparsers(dest="command", required=True)
    w = sub.add_parser("words", help="Print the entries of a build report that the rule can apply to.")
    w.add_argument("entries", type=Path)
    t = sub.add_parser("table", help="Write the table from the output of MorphologyAnalyseCli.")
    t.add_argument("analysis", type=Path)
    t.add_argument("out", type=Path)
    args = p.parse_args(argv)
    if args.command == "words":
        sys.stdout.write("".join(word + "\n" for word in candidate_words(args.entries)))
        return 0
    with args.analysis.open("r", encoding="utf-8") as f:
        rows = table_rows(f)
    write_table(args.out, rows)
    print(f"[engine-forms] {len(rows):,} rows, {sum(1 for r in rows if is_variant(r[2])):,} variant spellings -> {args.out}", file=sys.stderr)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
