#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Stage 1: the source registry.

One table from every ``vocab/sources/<id>/SOURCE.json``: class, kind, register, licence, whether
the source's own list may be redistributed, the kind of evidence it gives, and its origin group.
Sources that draw on the same underlying text share an origin group and count as one independent
attestation. The grouping and its reasons are in ``sources_policy.json``.
"""

from __future__ import annotations

import hashlib
import json
import re
from pathlib import Path
from typing import Dict, List, NamedTuple, Optional, Sequence, Tuple

import vp_common as vc

POLICY_FILE = Path(__file__).resolve().parent / "sources_policy.json"

CLEARED_CLASSES = ("production", "pack")
USED_CLASSES = ("production", "pack", "internal")
TEXT_KINDS = ("running-text", "transcripts")
# Evidence kind of a transcript column that spells speech as it was heard (चैँ for चाहिँ). Such a
# list says that a form is spoken and nothing about how a word is written: it adds no occurrence,
# document, text origin, register count or origin group to a word another source shows.
AS_SPOKEN = "as-spoken"
# Terms that forbid redistribution of a source's own list whatever the class says.
RESTRICTED_LICENCE = re.compile(r"non-?commercial|\bNC\b|research use|research only", re.IGNORECASE)

COLUMNS = (
    "index", "id", "status", "class", "kind", "register", "evidence", "language", "names_kind", "bulk_distribution",
    "bulk_reason", "origin_group", "group_index", "tokens", "types_declared", "types_sha256", "licence",
    "register_detail", "ocr",
)


class Source(NamedTuple):
    index: int          # position among the used sources, -1 when skipped
    id: str
    status: str         # "used" or "skipped:<reason>"
    cls: str
    kind: str
    register: str
    evidence: str       # text, text-derived-list, lexical, fragments, strings, names, as-spoken
    language: str       # "ne" or the code of another variety
    names_kind: str     # place, person, organisation, other, or ""
    bulk: str           # cleared, unresolved, restricted
    bulk_reason: str
    group: str
    group_index: int
    tokens: int
    types_declared: int
    sha256: str
    licence: str
    detail: str = "mixed"   # register of the evidence columns (vc.DETAIL_REGISTERS)
    ocr: bool = False       # text read from page images by a program

    @property
    def used(self) -> bool:
        return self.status == "used"

    @property
    def cleared(self) -> bool:
        return self.cls in CLEARED_CLASSES

    @property
    def is_text(self) -> bool:
        return self.evidence == "text"

    @property
    def as_spoken(self) -> bool:
        return self.evidence == AS_SPOKEN


def load_policy(path: Optional[Path] = None) -> Dict[str, object]:
    return json.loads((path or POLICY_FILE).read_text(encoding="utf-8"))


class Curation(NamedTuple):
    """The curated status of the origin groups, as the policy file writes it (key ``_curation`` there)."""

    curated: Dict[str, str]             # origin group -> reason
    uncurated: Dict[str, str]           # origin group -> reason
    uncurated_sources: Dict[str, str]   # source id inside a curated group -> reason
    first_reading: Tuple[str, ...]      # uncurated groups that the first reading still counts as curated
    undecided: Tuple[str, ...]          # curated groups whose status nobody has decided yet

    def named(self, groups: Sequence[str]) -> "Curation":
        """The same lists with every digest key replaced by the group of ``groups`` it stands for."""
        by_digest = {group_digest(g): g for g in groups}

        def swap(table: Dict[str, str]) -> Dict[str, str]:
            return {by_digest.get(k, k): v for k, v in table.items()}
        return Curation(swap(self.curated), swap(self.uncurated), self.uncurated_sources,
                        tuple(by_digest.get(g, g) for g in self.first_reading),
                        tuple(by_digest.get(g, g) for g in self.undecided))


class ListRules(NamedTuple):
    """What the policy file says about lists whose entries are not all written by people (key ``_strict_lists``)."""

    template_form_sources: Dict[str, str]   # source id -> reason: inflected forms written by templates
    bot_label_sources: Dict[str, str]       # source id -> reason: labels partly written by programs


def list_rules(policy: Optional[Dict[str, object]] = None) -> ListRules:
    policy = policy or load_policy()
    return ListRules(_named(policy.get("template_form_sources")), _named(policy.get("bot_label_sources")))


def group_digest(name: str) -> str:
    """The key that stands for an origin group in the policy file where its name must not be written.

    The private-corpus guard (``scripts/ci/check_private_corpus.py``) refuses a tracked file that
    holds an entry of a local identifier list, and the id of a public source can coincide with one."""
    return "sha256:" + hashlib.sha256(name.encode("utf-8")).hexdigest()[:16]


def _named(table: object) -> Dict[str, str]:
    return {str(k): str(v) for k, v in table.items() if not str(k).startswith("_")} if isinstance(table, dict) else {}


def curation(policy: Optional[Dict[str, object]] = None) -> Curation:
    policy = policy or load_policy()
    first = policy.get("curated_in_the_first_reading", {})
    return Curation(
        _named(policy.get("curated_groups")), _named(policy.get("uncurated_groups")),
        _named(policy.get("uncurated_sources")),
        tuple(first.get("groups", ())) if isinstance(first, dict) else (),
        tuple(policy.get("curation_undecided", ())),  # type: ignore[arg-type]
    )


def check_curation(sources: Sequence["Source"], cur: Curation) -> Curation:
    """Stops when a used origin group has no written status, or two; returns the lists by group name.

    A default would decide the validity of words nobody looked at: run r3b showed one occurrence in
    an origin that was curated only by default validating a word."""
    used_groups = sorted({s.group for s in sources if s.used})
    cur = cur.named(used_groups)
    missing = [g for g in used_groups if g not in cur.curated and g not in cur.uncurated]
    both = [g for g in used_groups if g in cur.curated and g in cur.uncurated]
    stray = sorted(set(cur.first_reading) - set(cur.uncurated)) + sorted(set(cur.undecided) - set(cur.curated))
    if missing or both or stray:
        raise RuntimeError(
            "sources_policy.json: every used origin group needs one status, curated_groups or uncurated_groups, "
            "with a reason. In neither list: " + (", ".join(missing) or "none") + ". In both: "
            + (", ".join(both) or "none") + ". Named in curated_in_the_first_reading or curation_undecided but "
            "not in the list that key refers to: " + (", ".join(stray) or "none"))
    return cur


def default_evidence(kind: str) -> str:
    if kind in TEXT_KINDS or any(k in kind for k in ("transcript", "subtitle", "book", "phrasebook")):
        return "text"   # the collectors also write "speech transcripts", "books-ocr" and the like
    if kind == "software-strings":
        return "strings"
    if kind == "names":
        return "names"
    if kind == "terminology":
        return "strings"
    if kind == "dictionary":
        return "lexical"
    if kind == "word-list":
        return "lexical"
    return "text-derived-list"


def bulk_distribution(meta: Dict[str, object], policy: Dict[str, object]) -> Tuple[str, str]:
    """Whether the source's own list may be redistributed, and why we say so."""
    sid = str(meta.get("id", ""))
    override = policy.get("bulk_distribution", {})
    if isinstance(override, dict) and sid in override:
        return str(override[sid]), "sources_policy.json"
    stated = meta.get("bulk_distribution")
    if stated in ("cleared", "unresolved", "restricted"):
        return str(stated), "SOURCE.json"
    cls = str(meta.get("class", ""))
    licence = " ".join(str(meta.get(k, "")) for k in ("licence", "content_licence", "licence_underlying"))
    if RESTRICTED_LICENCE.search(licence):
        return "restricted", "licence text names a non-commercial or research-only term"
    if cls in CLEARED_CLASSES:
        return "cleared", f"class {cls}: licence verified at the source"
    if cls == "internal":
        return "unresolved", "class internal: redistribution of the source's list not established"
    return "restricted", f"class {cls or 'missing'}"


def origin_group(meta: Dict[str, object], policy: Dict[str, object]) -> Tuple[str, str]:
    sid = str(meta.get("id", ""))
    table = policy.get("origin_groups", {})
    assert isinstance(table, dict)
    for gid in sorted(table):
        if sid in table[gid]["members"]:
            return gid, str(table[gid]["reason"])
    declared = meta.get("origin_group")
    if isinstance(declared, dict) and declared.get("id"):
        return str(declared["id"]), "SOURCE.json: " + str(declared.get("note", "declared by the collector"))
    if isinstance(declared, str) and declared:
        return declared, "SOURCE.json: " + str(meta.get("origin_note", "declared by the collector"))
    return sid, "no text shared with another source is known"


def status_of(meta: Dict[str, object], has_types: bool, policy: Dict[str, object]) -> str:
    sid = str(meta.get("id", ""))
    held = policy.get("held_out", [])
    source_input = str(meta.get("input", ""))
    if sid in held or sid.endswith("-test") or "test.txt" in source_input:  # type: ignore[operator]
        return "skipped:held-out-split"
    cls = str(meta.get("class", ""))
    if cls not in USED_CLASSES:
        return f"skipped:class-{cls or 'missing'}"
    if str(meta.get("kind", "")) == "generated":
        return "skipped:machine-generated-text"
    if not has_types:
        return "skipped:no-types-file" + (f"-{meta['status']}" if meta.get("status") else "")
    return "used"


def build(sources_dir: Path, policy: Optional[Dict[str, object]] = None, with_checksums: bool = True) -> List[Source]:
    """Reads every source folder; folders without SOURCE.json are ignored."""
    policy = policy or load_policy()
    languages = policy.get("languages", {})
    evidence = policy.get("evidence", {})
    names_kind = policy.get("names_kind", {})
    assert isinstance(languages, dict) and isinstance(evidence, dict) and isinstance(names_kind, dict)
    detail_of = policy.get("register_detail", {})
    ocr_sources = policy.get("ocr_sources", [])
    assert isinstance(detail_of, dict) and isinstance(ocr_sources, list)
    raw: List[Tuple[Dict[str, object], Path]] = []
    for folder in sorted(p for p in sources_dir.iterdir() if p.is_dir()):
        meta_path = folder / "SOURCE.json"
        if not meta_path.exists():
            continue
        try:
            meta = json.loads(meta_path.read_text(encoding="utf-8"))
        except (ValueError, OSError):
            continue
        meta["id"] = folder.name
        raw.append((meta, folder))

    rows: List[Dict[str, object]] = []
    for meta, folder in raw:
        types = folder / "types.tsv.gz"
        status = status_of(meta, types.exists(), policy)
        group, reason = origin_group(meta, policy)
        bulk, bulk_reason = bulk_distribution(meta, policy)
        kind = str(meta.get("kind", ""))
        sid = str(meta["id"])
        ev = str(evidence.get(sid, default_evidence(kind)))
        rows.append({
            "id": sid, "status": status, "cls": str(meta.get("class", "")), "kind": kind,
            "register": str(meta.get("register", "mixed")) if str(meta.get("register", "mixed")) in vc.REGISTERS else "mixed",
            "evidence": ev, "language": str(languages.get(sid, "ne")),
            "names_kind": str(names_kind.get(sid, "other" if ev == "names" else "")),
            "bulk": bulk, "bulk_reason": bulk_reason, "group": group, "group_reason": reason,
            "tokens": int(meta.get("tokens") or 0), "types_declared": int(meta.get("types") or 0),
            "sha256": vc.sha256_file(types) if (status == "used" and with_checksums) else "",
            "licence": str(meta.get("licence", "")).replace("\t", " ").replace("\n", " "),
        })
        declared = str(rows[-1]["register"])
        detail = str(detail_of.get(sid, declared))
        rows[-1]["detail"] = detail if detail in vc.DETAIL_REGISTERS else declared
        rows[-1]["ocr"] = sid in ocr_sources or meta.get("ocr") is True

    used_ids = sorted(r["id"] for r in rows if r["status"] == "used")
    group_ids = sorted({str(r["group"]) for r in rows if r["status"] == "used"})
    out: List[Source] = []
    for r in rows:
        used = r["status"] == "used"
        out.append(Source(
            used_ids.index(r["id"]) if used else -1, str(r["id"]), str(r["status"]), str(r["cls"]), str(r["kind"]),
            str(r["register"]), str(r["evidence"]), str(r["language"]), str(r["names_kind"]), str(r["bulk"]),
            str(r["bulk_reason"]), str(r["group"]), group_ids.index(str(r["group"])) if used else -1,
            int(r["tokens"]), int(r["types_declared"]), str(r["sha256"]), str(r["licence"]),  # type: ignore[arg-type]
            str(r["detail"]), bool(r["ocr"]),
        ))
    return out


def extended(base: List[Source], now: List[Source], source_id: str) -> List[Source]:
    """``base`` with one more used source appended. The indices of ``base`` stay as they are, so the
    tables of the finished run remain readable; a from-scratch registry would renumber them.

    ``now`` is the registry built from the source folders as they are. A used source of the base run
    whose list changed or disappeared since makes the base tables wrong for it: that is an error, and
    the answer is a full run."""
    if any(s.id == source_id and s.used for s in base):
        raise ValueError(f"{source_id} is already a used source of the base run")
    fresh = next((s for s in now if s.id == source_id), None)
    if fresh is None or not fresh.used:
        raise ValueError(f"{source_id} is not a usable source folder: {fresh.status if fresh else 'missing'}")
    current = {s.id: s for s in now}
    for s in base:
        if s.used and (s.id not in current or (s.sha256 and current[s.id].sha256 != s.sha256)):
            raise ValueError(f"{s.id} changed or disappeared since the base run; make a full run instead")
    groups = {s.group: s.group_index for s in base if s.used}
    index = max((s.index for s in base), default=-1) + 1
    group_index = groups.get(fresh.group, max(groups.values(), default=-1) + 1)
    return [s for s in base if s.id != source_id] + [fresh._replace(index=index, group_index=group_index)]


def group_reasons(sources: List[Source], sources_dir: Path, policy: Optional[Dict[str, object]] = None) -> Dict[str, Dict[str, object]]:
    """Per origin group: members that are used, and the written reason for the grouping."""
    policy = policy or load_policy()
    result: Dict[str, Dict[str, object]] = {}
    for s in sources:
        if not s.used:
            continue
        entry = result.setdefault(s.group, {"index": s.group_index, "members": [], "reason": ""})
        entry["members"].append(s.id)  # type: ignore[union-attr]
        if not entry["reason"]:
            meta = json.loads((sources_dir / s.id / "SOURCE.json").read_text(encoding="utf-8"))
            meta["id"] = s.id
            entry["reason"] = origin_group(meta, policy)[1]
    return result


def write(run: vc.Run, sources: List[Source]) -> None:
    for folder in (run.work, run.out):
        with vc.Writer(folder / "registry.tsv") as w:
            w.row(COLUMNS)
            for s in sources:
                w.row((s.index, s.id, s.status, s.cls, s.kind, s.register, s.evidence, s.language, s.names_kind,
                       s.bulk, s.bulk_reason, s.group, s.group_index, s.tokens, s.types_declared, s.sha256, s.licence,
                       s.detail, 1 if s.ocr else 0))
    vc.write_json(run.out / "origin-groups.json", group_reasons(sources, run.sources))


def read(path: Path) -> List[Source]:
    out: List[Source] = []
    for r in vc.rows(path, skip_header=True):
        out.append(Source(int(r[0]), r[1], r[2], r[3], r[4], r[5], r[6], r[7], r[8], r[9], r[10], r[11], int(r[12]),
                          int(r[13]), int(r[14]), r[15], r[16] if len(r) > 16 else "",
                          r[17] if len(r) > 17 else r[5], len(r) > 18 and r[18] == "1"))
    return out


def used(sources: List[Source]) -> List[Source]:
    """Used sources in index order."""
    return sorted((s for s in sources if s.used), key=lambda s: s.index)


def run_stage(run: vc.Run) -> Dict[str, object]:
    sources = build(run.sources)
    base = vc.base_of(run)
    left_out: List[str] = []
    if base is not None:
        # one source added to a finished run: the base registry, with its indices, and the new source
        base_sources = read(vc.Run(run.root, base["base"]).work / "registry.tsv")
        known = {s.id for s in base_sources}
        left_out = sorted(s.id for s in sources if s.used and s.id not in known and s.id != base["add_source"])
        sources = extended(base_sources, sources, base["add_source"])
    cur = check_curation(sources, curation())
    write(run, sources)
    by_status: Dict[str, int] = {}
    for s in sources:
        by_status[s.status] = by_status.get(s.status, 0) + 1
    stats: Dict[str, object] = {
        "source_folders": len(sources),
        "by_status": by_status,
        "used_by_class": _count(used(sources), lambda s: s.cls),
        "used_by_evidence": _count(used(sources), lambda s: s.evidence),
        "used_by_bulk_distribution": _count(used(sources), lambda s: s.bulk),
        "origin_groups": len({s.group for s in sources if s.used}),
        "origin_groups_by_curated_status": _count(
            sorted({(s.group, "curated" if s.group in cur.curated else "uncurated") for s in sources if s.used}),
            lambda g: g[1]),
        "inputs": {s.id: s.sha256 for s in used(sources)},
        "skipped": {s.id: s.status for s in sources if not s.used},
    }
    if base is not None:
        stats["added_to_run"] = base["base"]
        stats["added_source"] = base["add_source"]
        stats["usable_folders_left_out_because_this_run_adds_one_source_only"] = left_out
    run.write_stats("registry", stats)
    return stats


def _count(items, key) -> Dict[str, int]:
    out: Dict[str, int] = {}
    for it in items:
        out[key(it)] = out.get(key(it), 0) + 1
    return dict(sorted(out.items()))
