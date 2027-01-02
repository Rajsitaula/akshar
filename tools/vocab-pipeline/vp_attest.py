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
NDET = len(vc.DETAIL_REGISTERS)

COLUMNS = (
    "word", "n_sources", "n_groups", "sources", "groups", "count_all", "count_cleared", "docs", "max_docs",
    "n_text_groups", "n_list_groups", "n_lexical_groups", "n_strings_groups", "n_names_groups", "n_fragment_sources",
    "names_kinds", "languages", "bulk_best", "n_groups_cleared", "register_counts_all", "register_counts_cleared",
    "detail_counts_all", "detail_counts_cleared", "detail_docs_all", "detail_docs_cleared",
    "n_ocr_sources", "n_groups_without_ocr",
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


def _structure(indices: Sequence[int], sources: Sequence[vr.Source]) -> Dict[str, object]:
    """Everything in a row that follows from which sources show the word, without the counts.

    A source of as-spoken forms (``vr.AS_SPOKEN``) describes a word only when no other source shows
    it: next to another source it is named in the list of sources and changes nothing else."""
    if any(not sources[idx].as_spoken for idx in indices):
        indices = [idx for idx in indices if not sources[idx].as_spoken]
    groups = set()
    cleared_groups = set()
    plain_groups = set()
    by_evidence: Dict[str, set] = {"text": set(), "text-derived-list": set(), "lexical": set(), "strings": set(), "names": set()}
    n_frag = n_ocr = 0
    names_kinds = set()
    langs = set()
    bulk_rank = 3
    for idx in indices:
        s = sources[idx]
        groups.add(s.group_index)
        langs.add(s.language)
        if s.cleared:
            cleared_groups.add(s.group_index)
        if s.ocr:
            n_ocr += 1
        else:
            plain_groups.add(s.group_index)
        if s.evidence == "fragments":
            n_frag += 1
        elif not s.as_spoken:
            by_evidence[s.evidence].add(s.group_index)
        if s.evidence == "names":
            names_kinds.add(s.names_kind or "other")
        bulk_rank = min(bulk_rank, {"cleared": 0, "unresolved": 1, "restricted": 2}.get(s.bulk, 2))
    return {
        "groups": sorted(groups), "n_text": len(by_evidence["text"]), "n_list": len(by_evidence["text-derived-list"]),
        "n_lex": len(by_evidence["lexical"]), "n_strings": len(by_evidence["strings"]), "n_names": len(by_evidence["names"]),
        "n_frag": n_frag, "names_kinds": ",".join(sorted(names_kinds)) or "-", "langs": "+".join(sorted(langs)),
        "bulk": "cur"[bulk_rank], "n_cleared": len(cleared_groups), "n_ocr": n_ocr, "n_plain_groups": len(plain_groups),
    }


def spoken_only(a: Sequence[str]) -> bool:
    """Only sources of as-spoken forms show the word (a row of ``attest.tsv``): no column of evidence counts it."""
    return all(a[c] == "0" for c in range(9, 15))


def _row(word: str, indices: Sequence[int], sources: Sequence[vr.Source], count_all: int, count_cleared: int,
         docs: int, max_docs: int, registers: Sequence[Sequence[int]]) -> List[object]:
    st = _structure(indices, sources)
    groups = st["groups"]
    assert isinstance(groups, list)
    return [
        word, len(indices), len(groups), ",".join(map(str, indices)), ",".join(map(str, groups)),
        count_all, count_cleared, docs, max_docs, st["n_text"], st["n_list"], st["n_lex"], st["n_strings"],
        st["n_names"], st["n_frag"], st["names_kinds"], st["langs"], st["bulk"], st["n_cleared"],
    ] + [",".join(map(str, r)) for r in registers] + [st["n_ocr"], st["n_plain_groups"]]


def _add_registers(registers: List[List[int]], s: vr.Source, count: int, ndocs: int) -> None:
    """registers: formula counts all, formula counts cleared, detail counts all, detail counts cleared,
    detail documents all, detail documents cleared. Only running text has a register."""
    if s.evidence != "text":
        return
    reg = vc.REGISTERS.index(s.register)
    det = vc.DETAIL_REGISTERS.index(s.detail)
    registers[0][reg] += count
    registers[2][det] += count
    registers[4][det] += ndocs
    if s.cleared:
        registers[1][reg] += count
        registers[3][det] += count
        registers[5][det] += ndocs


def _empty_registers() -> List[List[int]]:
    return [[0] * NREG, [0] * NREG, [0] * NDET, [0] * NDET, [0] * NDET, [0] * NDET]


def aggregate(word: str, hits: List[Tuple[str, int, int, int]], sources: Sequence[vr.Source]) -> List[object]:
    """The attestation row of one word from its (word, source index, count, docs) hits."""
    registers = _empty_registers()
    count_all = count_cleared = docs = max_docs = 0
    for _, idx, count, ndocs in hits:
        s = sources[idx]
        if s.as_spoken:
            continue    # no occurrence, document or register count: see ``_structure``
        count_all += count
        docs += ndocs
        max_docs = max(max_docs, ndocs)
        if s.cleared:
            count_cleared += count
        _add_registers(registers, s, count, ndocs)
    return _row(word, [h[1] for h in hits], sources, count_all, count_cleared, docs, max_docs, registers)


def add_hit(row: Sequence[str], idx: int, count: int, ndocs: int, sources: Sequence[vr.Source]) -> List[object]:
    """``row`` with one more source: equal to ``aggregate`` over all the hits. ``row`` is None for a new word."""
    s = sources[idx]
    indices = [int(x) for x in row[3].split(",")] + [idx]
    registers = [[int(x) for x in row[c].split(",")] for c in range(19, 25)]
    if s.as_spoken:
        count = ndocs = 0
    _add_registers(registers, s, count, ndocs)
    return _row(row[0], indices, sources, int(row[5]) + count, int(row[6]) + (count if s.cleared else 0),
                int(row[7]) + ndocs, max(int(row[8]), ndocs), registers)


def with_one_more(base_rows: Iterator[List[str]], new_rows: Iterator[List[str]], idx: int,
                  sources: Sequence[vr.Source]) -> Iterator[List[object]]:
    """The attestation rows of a finished run with the words of one more source merged in.

    Both inputs are sorted by word. A word of the base that the new source does not show keeps its
    row as it is; a shared word gets the new hit added; a new word gets a row of its own."""
    new = next(new_rows, None)
    for row in base_rows:
        while new is not None and new[0] < row[0]:
            yield aggregate(new[0], [(new[0], idx, int(new[1]), int(new[2]))], sources)
            new = next(new_rows, None)
        if new is not None and new[0] == row[0]:
            yield add_hit(row, idx, int(new[1]), int(new[2]), sources)
            new = next(new_rows, None)
        else:
            yield row  # type: ignore[misc]
    while new is not None:
        yield aggregate(new[0], [(new[0], idx, int(new[1]), int(new[2]))], sources)
        new = next(new_rows, None)


def attestation_rows(run: vc.Run, sources: Sequence[vr.Source], dirs: Sequence[Tuple[int, str, Path]]) -> Iterator[List[object]]:
    base = vc.base_of(run)
    if base is None:
        for word, hits in _grouped(merged_hits(dirs, run.tmp)):
            yield aggregate(word, hits, sources)
        return
    added = next(s for s in sources if s.id == base["add_source"])
    folder = next(f for i, _, f in dirs if i == added.index)
    base_table = vc.Run(run.root, base["base"]).work / "attest.tsv"
    vc.log(f"attest: adding {added.id} to the attestation table of run {base['base']}")
    yield from with_one_more(vc.rows(base_table), vc.rows(folder / "ok.tsv"), added.index, sources)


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
    det_tokens = [[0] * NDET, [0] * NDET]
    det_types = [[0] * NDET, [0] * NDET]
    ocr_only = with_ocr = 0
    with vc.Writer(run.work / "attest.tsv") as out:
        for row in attestation_rows(run, sources, dirs):
            out.row(row)
            words += 1
            ng = min(int(row[2]), 6)  # type: ignore[call-overload]
            by_groups[ng] = by_groups.get(ng, 0) + 1
            n_hits = int(row[1])  # type: ignore[call-overload]
            ns = min(n_hits, 10)
            by_sources[ns] = by_sources.get(ns, 0) + 1
            if n_hits == 1:
                sid = sources[int(row[3])].id  # type: ignore[call-overload]
                sole[sid] = sole.get(sid, 0) + 1
            for i, (a, c) in enumerate(zip(map(int, str(row[19]).split(",")), map(int, str(row[20]).split(",")))):
                if a:
                    reg_tokens_all[i] += a
                    reg_types_all[i] += 1
                if c:
                    reg_tokens_cleared[i] += c
                    reg_types_cleared[i] += 1
            for k, col in ((0, 21), (1, 22)):
                for i, v in enumerate(str(row[col]).split(",")):
                    if v != "0":
                        det_tokens[k][i] += int(v)
                        det_types[k][i] += 1
            if int(row[25]):  # type: ignore[call-overload]
                with_ocr += 1
                if not int(row[26]):  # type: ignore[call-overload]
                    ocr_only += 1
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
        "detail_register_tokens_all": dict(zip(vc.DETAIL_REGISTERS, det_tokens[0])),
        "detail_register_tokens_cleared": dict(zip(vc.DETAIL_REGISTERS, det_tokens[1])),
        "detail_register_types_all": dict(zip(vc.DETAIL_REGISTERS, det_types[0])),
        "detail_register_types_cleared": dict(zip(vc.DETAIL_REGISTERS, det_types[1])),
        "words_attested_by_ocr_sources_only": ocr_only,
        "words_with_an_ocr_source": with_ocr,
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
