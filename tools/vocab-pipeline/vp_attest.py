#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Stage 4: the attestation table.

One row per normalized word that passed the mechanical filter: which sources and which
independent origin groups show it, how often, in how many documents and in which registers.
This is provenance and evidence, not a verdict: nothing here says a word is right or wrong.
"""

from __future__ import annotations

import io
import shlex
import subprocess
from pathlib import Path
from typing import Dict, Iterator, List, NamedTuple, Sequence, Tuple

import vp_common as vc
import vp_normalize as vn
import vp_registry as vr

NREG = len(vc.REGISTERS)

COLUMNS = (
    "word", "n_sources", "n_groups", "sources", "groups", "count_all", "count_cleared", "docs", "max_docs",
    "n_text_groups", "n_list_groups", "n_lexical_groups", "n_strings_groups", "n_names_groups", "n_fragment_sources",
    "names_kinds", "languages", "bulk_best", "n_groups_cleared", "register_counts_all", "register_counts_cleared",
)


class Att(NamedTuple):
    """One parsed row of ``attest.tsv``."""

    word: str
    n_src: int
    n_grp: int
    srcs: Tuple[int, ...]
    grps: Tuple[int, ...]
    count_all: int
    count_cleared: int
    docs: int
    max_docs: int
    n_text: int
    n_list: int
    n_lex: int
    n_strings: int
    n_names: int
    n_frag: int
    names_kinds: str
    langs: str
    bulk: str
    n_grp_cleared: int
    reg_all: Tuple[int, ...]
    reg_cleared: Tuple[int, ...]


def parse(r: Sequence[str]) -> Att:
    ints = lambda s: tuple(int(x) for x in s.split(",")) if s else ()  # noqa: E731
    return Att(r[0], int(r[1]), int(r[2]), ints(r[3]), ints(r[4]), int(r[5]), int(r[6]), int(r[7]), int(r[8]),
               int(r[9]), int(r[10]), int(r[11]), int(r[12]), int(r[13]), int(r[14]), r[15], r[16], r[17], int(r[18]),
               ints(r[19]), ints(r[20]))


def read(path: Path) -> Iterator[Att]:
    for r in vc.rows(path):
        yield parse(r)


def merged_hits(dirs: Sequence[Tuple[int, str, Path]], tmp: Path) -> Iterator[Tuple[str, int, int, int]]:
    """(word, source index, count, docs) of every per-source table, merged by word.

    ``sort -m`` does the merge; each table is tagged with its source index on the way in. Rows of
    one word come in the order of the source indexes (the merge is stable).
    """
    if not dirs:
        return
    tmp.mkdir(parents=True, exist_ok=True)
    feeds = " ".join(
        "<(awk -v i=%d 'BEGIN{FS=OFS=\"\\t\"}{print $1,i,$2,$3}' %s)" % (idx, shlex.quote(str(vc.guard(folder / "ok.tsv"))))
        for idx, _, folder in dirs
    )
    cmd = "LC_ALL=C sort -m -s -t $'\\t' -k1,1 -T %s --batch-size=%d %s" % (
        shlex.quote(str(tmp)), max(16, len(dirs) + 4), feeds)
    proc = subprocess.Popen(["bash", "-c", cmd], stdout=subprocess.PIPE, env=vc.sort_env(), bufsize=1 << 20)
    assert proc.stdout is not None
    with io.TextIOWrapper(proc.stdout, encoding="utf-8", newline="\n") as out:
        for line in out:
            w, i, c, d = line.rstrip("\n").split("\t")
            yield (w, int(i), int(c), int(d))
    if proc.wait() != 0:
        raise RuntimeError("merging the per-source tables failed")


def aggregate(word: str, hits: List[Tuple[str, int, int, int]], sources: Sequence[vr.Source]) -> List[object]:
    """The attestation row of one word from its (word, source index, count, docs) hits."""
    reg_all = [0] * NREG
    reg_cleared = [0] * NREG
    groups: Dict[int, str] = {}
    cleared_groups = set()
    by_evidence: Dict[str, set] = {"text": set(), "text-derived-list": set(), "lexical": set(), "strings": set(), "names": set()}
    n_frag = 0
    names_kinds = set()
    langs = set()
    count_all = count_cleared = docs = max_docs = 0
    bulk_rank = 3
    for _, idx, count, ndocs in hits:
        s = sources[idx]
        groups[s.group_index] = s.group
        langs.add(s.language)
        count_all += count
        docs += ndocs
        max_docs = max(max_docs, ndocs)
        if s.cleared:
            count_cleared += count
            cleared_groups.add(s.group_index)
        if s.evidence == "fragments":
            n_frag += 1
        else:
            by_evidence[s.evidence].add(s.group_index)
        if s.evidence == "names":
            names_kinds.add(s.names_kind or "other")
        if s.evidence == "text":
            reg = vc.REGISTERS.index(s.register)
            reg_all[reg] += count
            if s.cleared:
                reg_cleared[reg] += count
        bulk_rank = min(bulk_rank, {"cleared": 0, "unresolved": 1, "restricted": 2}.get(s.bulk, 2))
    return [
        word, len(hits), len(groups), ",".join(str(h[1]) for h in hits), ",".join(str(g) for g in sorted(groups)),
        count_all, count_cleared, docs, max_docs, len(by_evidence["text"]), len(by_evidence["text-derived-list"]),
        len(by_evidence["lexical"]), len(by_evidence["strings"]), len(by_evidence["names"]), n_frag,
        ",".join(sorted(names_kinds)) or "-", "+".join(sorted(langs)), "cur"[bulk_rank], len(cleared_groups),
        ",".join(map(str, reg_all)), ",".join(map(str, reg_cleared)),
    ]


def run_stage(run: vc.Run) -> Dict[str, object]:
    sources = vr.used(vr.read(run.work / "registry.tsv"))
    dirs = vn.norm_dirs(run)
    words = 0
    by_groups: Dict[int, int] = {}
    by_sources: Dict[int, int] = {}
    sole: Dict[str, int] = {}
    reg_tokens_all = [0] * NREG
    reg_tokens_cleared = [0] * NREG
    reg_types_all = [0] * NREG
    reg_types_cleared = [0] * NREG
    with vc.Writer(run.work / "attest.tsv") as out:
        for word, hits in _grouped(merged_hits(dirs, run.tmp)):
            row = aggregate(word, hits, sources)
            out.row(row)
            words += 1
            ng = min(int(row[2]), 6)  # type: ignore[call-overload]
            by_groups[ng] = by_groups.get(ng, 0) + 1
            ns = min(len(hits), 10)
            by_sources[ns] = by_sources.get(ns, 0) + 1
            if len(hits) == 1:
                sid = sources[hits[0][1]].id
                sole[sid] = sole.get(sid, 0) + 1
            for i, (a, c) in enumerate(zip(map(int, str(row[19]).split(",")), map(int, str(row[20]).split(",")))):
                if a:
                    reg_tokens_all[i] += a
                    reg_types_all[i] += 1
                if c:
                    reg_tokens_cleared[i] += c
                    reg_types_cleared[i] += 1
            if words % 2000000 == 0:
                vc.log(f"attest: {words} words")
    rejected = _write_rejected(run, dirs, sources)
    changed = _write_changed(run, dirs)
    stats: Dict[str, object] = {
        "distinct_words_after_normalization": words,
        "words_by_independent_groups": {("6+" if k == 6 else str(k)): v for k, v in sorted(by_groups.items())},
        "words_by_sources": {("10+" if k == 10 else str(k)): v for k, v in sorted(by_sources.items())},
        "words_in_one_source_only": dict(sorted(sole.items())),
        "register_tokens_all": dict(zip(vc.REGISTERS, reg_tokens_all)),
        "register_tokens_cleared": dict(zip(vc.REGISTERS, reg_tokens_cleared)),
        "register_types_all": dict(zip(vc.REGISTERS, reg_types_all)),
        "register_types_cleared": dict(zip(vc.REGISTERS, reg_types_cleared)),
        "distinct_rejected_raw_tokens": rejected["tokens"],
        "rejected_tokens_by_first_reason": rejected["by_reason"],
        "distinct_raw_tokens_changed_by_normalization": changed,
    }
    run.write_stats("attest", stats)
    return stats


def _grouped(merged: Iterator[Tuple[str, int, int, int]]) -> Iterator[Tuple[str, List[Tuple[str, int, int, int]]]]:
    key = None
    bucket: List[Tuple[str, int, int, int]] = []
    for hit in merged:
        if hit[0] != key:
            if key is not None:
                yield key, bucket
            key, bucket = hit[0], []
        bucket.append(hit)
    if key is not None:
        yield key, bucket


def _write_rejected(run: vc.Run, dirs, sources: Sequence[vr.Source]) -> Dict[str, object]:
    """``rejected-malformed.tsv.gz``: every rejected raw token once, with its reasons and sources."""
    sink = vc.SortSink(run.tmp, memory="300M")
    for idx, _, folder in dirs:
        for r in vc.rows(folder / "rejected.tsv"):
            sink.row((r[0], r[1], r[2], idx, r[3], r[4]))
    tokens = 0
    by_reason: Dict[str, int] = {}
    with vc.Writer(run.out / "rejected-malformed.tsv.gz") as out:
        out.row(("token", "normalized", "reasons", "n_sources", "sources", "count", "docs"))
        for raw, bucket in vc.groups(sink.sorted_rows()):
            first = bucket[0]
            ids = sorted({sources[int(b[3])].id for b in bucket})
            out.row((raw, first[1], first[2], len(ids), ",".join(ids), sum(int(b[4]) for b in bucket),
                     sum(int(b[5]) for b in bucket)))
            tokens += 1
            reason = first[2].split(",")[0].split(":")[0]
            by_reason[reason] = by_reason.get(reason, 0) + 1
    return {"tokens": tokens, "by_reason": dict(sorted(by_reason.items()))}


def _write_changed(run: vc.Run, dirs) -> int:
    """``work/normalization-changes.tsv``: raw token, normalized word, rules (one row per raw token)."""
    sink = vc.SortSink(run.tmp, memory="200M")
    for _, _, folder in dirs:
        for r in vc.rows(folder / "changed.tsv"):
            sink.row((r[0], r[1], r[2]))
    n = 0
    with vc.Writer(run.work / "normalization-changes.tsv") as out:
        for raw, bucket in vc.groups(sink.sorted_rows()):
            out.row(bucket[0])
            n += 1
    return n
