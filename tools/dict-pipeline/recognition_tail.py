#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""The recognition word lists of the packs, and the tail a build compiles from them.

A recognition word is a word the keyboard knows as a word and never offers: it is not suggested,
not completed, not a target of autocorrection, and typing it is not corrected away. The words are
those of the production list of the vocabulary pipeline (``production_list.py``), one list per
licence-separated pack:

``base``
    a word that at least one production-class source shows (attribution, permissive, public-domain
    and weak-copyleft sources; none share-alike);
``open-sa``
    a word that no production-class source shows and at least one share-alike source does.

So the base list takes on no share-alike term, and a word is not kept out of it because a
share-alike source shows it too. Each row carries the ids of the cleared sources of the pack's own
class that show the word (a base row names production-class sources only); ``recognition.json``
beside the list names every such source with its kind and licence as the registry of the pipeline
run states it, and how many words it alone shows. A list holds single words: no count, no
sentence, no definition.

    # make the lists (needs the run folder of the vocabulary pipeline; not needed for a build)
    python3 tools/dict-pipeline/recognition_tail.py make --run-dir <vocab>/consolidated/<run> \
        --vocab-dir <vocab>/sources --packs-dir tools/dict-pipeline/sources/packs

    # mark the words the engine already reads from a record of the lexicon (two steps: the engine is Kotlin)
    python3 tools/dict-pipeline/recognition_tail.py words --packs-dir <packs> --out <work>/words.txt
    java -cp <core jar and its libraries> org.akshar.linguistics.benchmark.MorphologyStorageCli check \
        --lexicon <akshar_ne_v1.akd compiled with --no-recognition-tail> --base default \
        --words <work>/words.txt --out <work>/unrecognised.txt
    python3 tools/dict-pipeline/recognition_tail.py mark --packs-dir <packs> --unrecognised <work>/unrecognised.txt \
        --lexicon app/src/main/assets/ime/dict/ne_NP/akshar_ne_v1.tsv

    # what a build would compile from them
    python3 tools/dict-pipeline/recognition_tail.py tail --packs-dir tools/dict-pipeline/sources/packs \
        --pack base --lexicon app/src/main/assets/ime/dict/ne_NP/akshar_ne_v1.tsv

The build (``build_dictionaries.py``) reads the lists of the packs of its configuration and
compiles, as the recognition tail of the binary lexicon, the words that are not a record of the
lexicon, not an input of the alias table, and not marked as read by the engine. A confirmed
mistake is known only as its alias. A word the engine reads as a regular form of a record keeps
that reading (its root, its tier, its derived weight): the tail must not answer for it, or a form
that may be offered today would become a word that is never offered. The marks are made for one
lexicon (its sha256 is in ``recognition.json``); a build refuses marks made for another.

Python standard library only. No word is named here.
"""

from __future__ import annotations

import argparse
import gzip
import hashlib
import json
import sys
from collections import Counter
from pathlib import Path
from typing import Dict, Iterable, Iterator, List, Mapping, NamedTuple, Optional, Sequence, Set, Tuple

_PIPELINE_DIR = Path(__file__).resolve().parent
if str(_PIPELINE_DIR) not in sys.path:
    sys.path.insert(0, str(_PIPELINE_DIR))

import akd_compiler  # noqa: E402
import orthography_repairs  # noqa: E402
import production_list  # noqa: E402

SCHEMA = "akshar-recognition-words-v1"
LIST_FILE = "recognition_words.tsv.gz"
RECORD_FILE = "recognition.json"
HEADER = (
    "# " + SCHEMA,
    "# word\tids of the cleared sources of the pack's class that show the word (recognition.json names them)"
    "\t'engine' when the engine reads the word from a record of the lexicon",
)
ENGINE_MARK = "engine"
# Why a word of a list is not stored in the tail (the keys of ``Tail.left_out``).
LEFT_OUT_RECORD = "a record of the lexicon"
LEFT_OUT_ALIAS = "an input of the alias table"
LEFT_OUT_ENGINE = "a form the engine reads from a record"
LEFT_OUT_KEY = "no reachable key"
# The pack whose list takes a word, by the class of the sources that show it. A word with a
# production-class source is a base word whatever else shows it.
PACK_OF_CLASS: Dict[str, str] = {"production": "base", "pack": "open-sa"}
PACK_ORDER: Tuple[str, ...] = ("base", "open-sa")
CLEARED = "cleared"
USED = "used"


class Source(NamedTuple):
    """One source of the registry of a pipeline run."""

    index: str
    id: str
    source_class: str
    kind: str
    evidence: str
    licence: str
    cleared: bool


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for chunk in iter(lambda: handle.read(1 << 20), b""):
            digest.update(chunk)
    return digest.hexdigest()


def read_registry(path: Path) -> Dict[str, Source]:
    """The sources of ``registry.tsv`` by their index in the research table. Columns by name."""
    out: Dict[str, Source] = {}
    with path.open("r", encoding="utf-8") as handle:
        header = handle.readline().rstrip("\n").split("\t")
        at = {name: i for i, name in enumerate(header)}
        needed = ("index", "id", "status", "class", "kind", "evidence", "licence", "bulk_distribution")
        missing = [name for name in needed if name not in at]
        if missing:
            raise production_list.ListError(f"{path.name}: no column {', '.join(missing)}")
        for line in handle:
            cells = line.rstrip("\n").split("\t")
            if len(cells) < len(header) or cells[at["status"]] != USED:
                continue
            out[cells[at["index"]]] = Source(
                index=cells[at["index"]], id=cells[at["id"]], source_class=cells[at["class"]],
                kind=cells[at["kind"]], evidence=cells[at["evidence"]], licence=cells[at["licence"]],
                cleared=cells[at["bulk_distribution"]] == CLEARED,
            )
    return out


def tail_key(word: str) -> Optional[str]:
    """The key a recognition word is stored under, or ``None`` when it cannot be stored.

    The key is the normal form of a lexicon key (``orthography_repairs.lexicon_form``): what a
    lookup of the engine searches for. A word whose normal form is not reachable, or holds a
    character the tail has no code for, is not stored (contract C6.7: no key that cannot be found).
    """
    key = orthography_repairs.lexicon_form(word)
    if not key or not orthography_repairs.is_reachable_key(key) or akd_compiler.tail_labels(key) is None:
        return None
    return key


def origins_of(research: Path, wanted: Set[str], registry: Mapping[str, Source]) -> Iterator[Tuple[str, List[Source]]]:
    """Per wanted word of the research table: the cleared production-class and pack-class sources
    that show it, in the order of their ids."""
    with production_list.open_text(research) as handle:
        header = handle.readline().rstrip("\n").split("\t")
        if "word" not in header or "sources" not in header:
            raise production_list.ListError(f"{research.name}: no column word or sources")
        iw, isrc = header.index("word"), header.index("sources")
        for line in handle:
            if line.split("\t", 1)[0] not in wanted and iw == 0:
                continue
            cells = line.rstrip("\n").split("\t")
            if cells[iw] not in wanted:
                continue
            shown = [registry[i] for i in cells[isrc].split(",") if i in registry]
            yield cells[iw], sorted(
                (s for s in shown if s.cleared and s.source_class in PACK_OF_CLASS), key=lambda s: s.id
            )


def write_list(path: Path, rows: Mapping[str, Sequence[str]], marked: Iterable[str] = ()) -> None:
    """``word<TAB>source ids[<TAB>engine]``, sorted by word; the same rows give the same bytes."""
    path.parent.mkdir(parents=True, exist_ok=True)
    marks = set(marked)
    with path.open("wb") as raw:
        with gzip.GzipFile(filename="", fileobj=raw, mode="wb", compresslevel=9, mtime=0) as out:
            out.write(("\n".join(HEADER) + "\n").encode("utf-8"))
            for word in sorted(rows):
                mark = "\t" + ENGINE_MARK if word in marks else ""
                out.write(f"{word}\t{','.join(rows[word])}{mark}\n".encode("utf-8"))


class PackList(NamedTuple):
    """One pack's list: per word the ids of the sources that show it, and the marked words."""

    rows: Dict[str, Tuple[str, ...]]
    engine: Set[str]


def read_pack_list(path: Path) -> PackList:
    rows: Dict[str, Tuple[str, ...]] = {}
    engine: Set[str] = set()
    if not path.is_file():
        return PackList(rows, engine)
    with gzip.open(path, "rt", encoding="utf-8") as handle:
        for number, line in enumerate(handle, start=1):
            if line.startswith("#") or not line.strip():
                continue
            cells = line.rstrip("\n").split("\t")
            if len(cells) not in (2, 3) or not cells[1] or (len(cells) == 3 and cells[2] != ENGINE_MARK):
                raise production_list.ListError(f"{path}:{number}: a row is word<TAB>source ids[<TAB>{ENGINE_MARK}]")
            rows[cells[0]] = tuple(cells[1].split(","))
            if len(cells) == 3:
                engine.add(cells[0])
    return PackList(rows, engine)


def read_list(path: Path) -> Dict[str, Tuple[str, ...]]:
    """The words of one pack's list with the ids of the sources that show each."""
    return read_pack_list(path).rows


def read_record(folder: Path) -> Dict[str, object]:
    path = folder / RECORD_FILE
    return json.loads(path.read_text(encoding="utf-8")) if path.is_file() else {}


def mark(packs_dir: Path, packs: Sequence[str], unrecognised: Path, lexicon: Path, checked: Optional[Path] = None) -> Dict[str, object]:
    """Marks, in the lists of ``packs``, the words the engine reads from a record of ``lexicon``.

    ``unrecognised`` is what ``MorphologyStorageCli check`` wrote for the words of the lists: the
    words the engine does not know when the lexicon has no recognition tail. Every other word of
    a list is a record or a form the engine reads from one. ``checked`` is the word file the check
    was given; with it, a list word that was never asked is an error and not a mark.
    """
    def lines_of(path: Path) -> Set[str]:
        with production_list.open_text(path) as handle:
            return {line.strip() for line in handle if line.strip()}

    unknown = lines_of(unrecognised)
    asked = None if checked is None else lines_of(checked)
    summary: Dict[str, object] = {}
    lexicon_sha = sha256_file(lexicon)
    for pack in packs:
        folder = packs_dir / pack
        rows = read_list(folder / LIST_FILE)
        if not rows:
            continue
        if asked is not None and not set(rows) <= asked:
            raise production_list.ListError(f"pack {pack}: {len(set(rows) - asked)} words of the list were not checked")
        marked = {word for word in rows if word not in unknown}
        write_list(folder / LIST_FILE, rows, marked)
        record = read_record(folder)
        record["sha256"] = sha256_file(folder / LIST_FILE)
        record["engine_marks"] = {
            "meaning": (
                "A marked word is a record of the lexicon or a form the engine reads from a record at run time. "
                "The tail leaves it out, so the engine's reading (root, tier, derived weight) stays the answer."
            ),
            "made_for_lexicon": lexicon.name,
            "lexicon_sha256": lexicon_sha,
            "marked": len(marked),
            "not_marked": len(rows) - len(marked),
            "command": (
                "MorphologyStorageCli check --lexicon <akshar_ne_v1.akd without a recognition tail> --base default "
                "--words <the words of the lists> --out <unrecognised>, then recognition_tail.py mark"
            ),
        }
        (folder / RECORD_FILE).write_text(json.dumps(record, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        summary[pack] = {"words": len(rows), "marked": len(marked), "not_marked": len(rows) - len(marked)}
    return summary


SOURCE_FIELDS: Tuple[str, ...] = ("title", "publisher", "url", "licence_url", "date")


def source_facts(vocab_dir: Optional[Path], source_id: str) -> Dict[str, object]:
    """Title, publisher, address, licence address and date of one source, from the ``SOURCE.json``
    of its folder in the research vocabulary, and what its record calls uncertain. Only the folder
    of a source that a list names is opened. Empty values without ``vocab_dir``."""
    facts: Dict[str, object] = {name: "" for name in SOURCE_FIELDS}
    facts["uncertain"] = []
    path = None if vocab_dir is None else vocab_dir / source_id / "SOURCE.json"
    if path is None or not path.is_file():
        return facts
    record = json.loads(path.read_text(encoding="utf-8"))
    for name in SOURCE_FIELDS:
        value = record.get(name, "")
        facts[name] = (value[0] if value else "") if isinstance(value, list) else str(value or "")
    facts["uncertain"] = [str(item) for item in record.get("uncertain", [])]
    return facts


def make(
    run_dir: Path,
    packs_dir: Path,
    policy: str = "cleared",
    validity_column: str = production_list.DEFAULT_VALIDITY_COLUMN,
    accepted: Sequence[str] = production_list.ACCEPTED_BANDS,
    vocab_dir: Optional[Path] = None,
) -> Dict[str, object]:
    """Writes ``recognition_words.tsv.gz`` and ``recognition.json`` into each pack folder."""
    list_path = run_dir / "production-cleared.tsv.gz"
    registry = read_registry(run_dir / "registry.tsv")
    keys: Dict[str, str] = {}
    causes: Counter = Counter()
    for row in production_list.read_rows(list_path, policy=policy, validity_column=validity_column, accepted=accepted):
        causes["rows read"] += 1
        key = tail_key(row.word)
        if key is None:
            causes["not stored: no reachable key"] += 1
            continue
        if key != row.word:
            causes["stored under its normal form"] += 1
        keys[row.word] = key
    lists: Dict[str, Dict[str, Set[str]]] = {pack: {} for pack in PACK_ORDER}
    found = 0
    for word, shown in origins_of(run_dir / "research.tsv.gz", set(keys), registry):
        found += 1
        if not shown:
            causes["not stored: no cleared production or pack source"] += 1
            continue
        classes = {s.source_class for s in shown}
        own = "production" if "production" in classes else "pack"
        lists[PACK_OF_CLASS[own]].setdefault(keys[word], set()).update(s.id for s in shown if s.source_class == own)
    causes["not stored: not in the research table"] += len(keys) - found
    # A key that both lists would hold is a base word: a production-class source shows one of its spellings.
    for key in list(lists["open-sa"]):
        if key in lists["base"]:
            del lists["open-sa"][key]
            causes["two spellings of one key, kept in base alone"] += 1
    by_id = {s.id: s for s in registry.values()}
    summary: Dict[str, object] = {"causes": dict(sorted(causes.items())), "packs": {}}
    for pack in PACK_ORDER:
        rows = {word: tuple(sorted(ids)) for word, ids in lists[pack].items()}
        folder = packs_dir / pack
        write_list(folder / LIST_FILE, rows)
        shows: Counter = Counter()
        alone: Counter = Counter()
        for ids in rows.values():
            shows.update(ids)
            if len(ids) == 1:
                alone[ids[0]] += 1
        record = {
            "schema": SCHEMA,
            "pack": pack,
            "list": LIST_FILE,
            "what_the_list_holds": "single words; no count, no sentence, no definition",
            "rule": (
                "a word of the production list that a production-class source shows"
                if pack == "base" else
                "a word of the production list that no production-class source shows and a share-alike source does"
            ),
            "made_from": {
                "run": run_dir.name,
                "list": list_path.name,
                "list_sha256": sha256_file(list_path),
                "policy": policy,
                "validity_column": validity_column,
                "accepted": list(accepted),
                "distribution": list(production_list.DEFAULT_DISTRIBUTION),
            },
            "command": (
                "python3 tools/dict-pipeline/recognition_tail.py make --run-dir <vocab>/consolidated/" + run_dir.name
                + " --vocab-dir <vocab>/sources" + f" --policy {policy} --validity-column {validity_column} --accepted {','.join(accepted)}"
            ),
            "words": len(rows),
            "sha256": sha256_file(folder / LIST_FILE),
            "sources": [
                {
                    "id": i, "class": by_id[i].source_class, "kind": by_id[i].kind, "evidence": by_id[i].evidence,
                    "licence": by_id[i].licence, **source_facts(vocab_dir, i),
                    "taken": "that a word occurs in it (the word, no count)",
                    "words": shows[i], "words_no_other_source_of_the_list_shows": alone[i],
                }
                for i in sorted(shows)
            ],
        }
        (folder / RECORD_FILE).write_text(json.dumps(record, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        summary["packs"][pack] = {"words": len(rows), "sources": len(shows)}  # type: ignore[index]
    return summary


class Tail(NamedTuple):
    """What a build compiles, and what it left out by cause."""

    words: List[str]
    left_out: Dict[str, int]
    by_pack: Dict[str, int]
    sources: Dict[str, int]


def tail_for_build(
    lists: Mapping[str, Mapping[str, Sequence[str]]],
    records: Iterable[str],
    alias_inputs: Iterable[str],
    engine_reads: Iterable[str] = (),
) -> Tail:
    """The words of the packs' lists that the binary lexicon holds as its recognition tail.

    Left out, and counted: a word that is a record of the lexicon (the record answers for it), an
    input of the alias table (a confirmed mistake is known only as its alias, never as a word), a
    word marked as read by the engine from a record (the engine's reading answers for it), and a
    word without a reachable key.
    """
    record_set = set(records)
    alias_set = set(alias_inputs)
    engine_set = set(engine_reads)
    left: Counter = Counter()
    by_pack: Counter = Counter()
    sources: Counter = Counter()
    words: Set[str] = set()
    for pack in sorted(lists, key=lambda p: (PACK_ORDER.index(p) if p in PACK_ORDER else len(PACK_ORDER), p)):
        for word, ids in lists[pack].items():
            if word in words:
                continue
            if word in record_set:
                left[LEFT_OUT_RECORD] += 1
            elif word in alias_set:
                left[LEFT_OUT_ALIAS] += 1
            elif word in engine_set:
                left[LEFT_OUT_ENGINE] += 1
            elif tail_key(word) != word:
                left[LEFT_OUT_KEY] += 1
            else:
                words.add(word)
                by_pack[pack] += 1
                sources.update(ids)
    return Tail(sorted(words), dict(sorted(left.items())), dict(by_pack), dict(sorted(sources.items())))


def read_pack_lists(packs_dir: Path, packs: Sequence[str]) -> Dict[str, PackList]:
    return {pack: read_pack_list(packs_dir / pack / LIST_FILE) for pack in packs if (packs_dir / pack / LIST_FILE).is_file()}


def tail_of_packs(
    packs_dir: Path, packs: Sequence[str], records: Iterable[str], alias_inputs: Iterable[str]
) -> Optional[Tail]:
    """:func:`tail_for_build` for the lists of ``packs`` with their engine marks; ``None`` without a list."""
    lists = read_pack_lists(packs_dir, packs)
    if not lists:
        return None
    engine: Set[str] = set()
    for pack_list in lists.values():
        engine |= pack_list.engine
    return tail_for_build({pack: pack_list.rows for pack, pack_list in lists.items()}, records, alias_inputs, engine)


def stale_marks(packs_dir: Path, packs: Sequence[str], lexicon: Path) -> List[str]:
    """The packs whose engine marks were made for another lexicon than ``lexicon`` (or never made)."""
    current = sha256_file(lexicon)
    out: List[str] = []
    for pack in packs:
        if not (packs_dir / pack / LIST_FILE).is_file():
            continue
        marks = read_record(packs_dir / pack).get("engine_marks") or {}
        if marks.get("lexicon_sha256") != current:  # type: ignore[union-attr]
            out.append(pack)
    return out


def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    sub = parser.add_subparsers(dest="command", required=True)
    m = sub.add_parser("make", help="write the lists of the packs from a run of the vocabulary pipeline")
    m.add_argument("--run-dir", type=Path, required=True)
    m.add_argument("--vocab-dir", type=Path, help="research vocabulary folder: SOURCE.json of each source a list names")
    m.add_argument("--packs-dir", type=Path, default=_PIPELINE_DIR / "sources" / "packs")
    m.add_argument("--policy", default="cleared", choices=sorted(production_list.POLICIES))
    m.add_argument("--validity-column", default=production_list.DEFAULT_VALIDITY_COLUMN)
    m.add_argument("--accepted", default=",".join(production_list.ACCEPTED_BANDS))
    w = sub.add_parser("words", help="the words of the lists, one a line, for the engine's check")
    w.add_argument("--packs-dir", type=Path, default=_PIPELINE_DIR / "sources" / "packs")
    w.add_argument("--pack", action="append", default=[])
    w.add_argument("--out", type=Path, required=True)
    k = sub.add_parser("mark", help="mark the words the engine reads from a record of the lexicon")
    k.add_argument("--packs-dir", type=Path, default=_PIPELINE_DIR / "sources" / "packs")
    k.add_argument("--pack", action="append", default=[])
    k.add_argument("--unrecognised", type=Path, required=True, help="output of MorphologyStorageCli check")
    k.add_argument("--checked", type=Path, help="the word file the check was given")
    k.add_argument("--lexicon", type=Path, required=True, help="akshar_ne_v1.tsv the check was made for")
    t = sub.add_parser("tail", help="what a build compiles from the lists")
    t.add_argument("--packs-dir", type=Path, default=_PIPELINE_DIR / "sources" / "packs")
    t.add_argument("--pack", action="append", default=[])
    t.add_argument("--lexicon", type=Path, required=True, help="akshar_ne_v1.tsv of the build")
    t.add_argument("--aliases", type=Path, help="akshar_ne_aliases_v1.tsv of the build")
    t.add_argument("--out", type=Path, help="write the words, one a line (plain or .gz)")
    args = parser.parse_args(argv)
    try:
        if args.command == "make":
            summary = make(
                args.run_dir, args.packs_dir, policy=args.policy, validity_column=args.validity_column,
                accepted=tuple(a for a in args.accepted.split(",") if a), vocab_dir=args.vocab_dir,
            )
            print(json.dumps(summary, ensure_ascii=False, indent=1))
            return 0
        if args.command == "words":
            words: Set[str] = set()
            for pack in args.pack or list(PACK_ORDER):
                words |= set(read_list(args.packs_dir / pack / LIST_FILE))
            args.out.write_text("".join(word + "\n" for word in sorted(words)), encoding="utf-8")
            print(json.dumps({"words": len(words)}))
            return 0
        if args.command == "mark":
            print(json.dumps(
                mark(args.packs_dir, args.pack or list(PACK_ORDER), args.unrecognised, args.lexicon, args.checked),
                ensure_ascii=False, indent=1,
            ))
            return 0
        records = [
            line.split("\t", 1)[0] for line in args.lexicon.read_text(encoding="utf-8").splitlines()
            if line and not line.startswith("#")
        ]
        aliases = [row[0] for row in orthography_repairs.read_alias_table(args.aliases)] if args.aliases else []
        tail = tail_of_packs(args.packs_dir, args.pack or ["base"], records, aliases)
        if tail is None:
            raise production_list.ListError("no pack named has a recognition list")
        if args.out:
            text = ("\n".join(tail.words) + "\n").encode("utf-8")
            if args.out.suffix == ".gz":
                with args.out.open("wb") as raw, gzip.GzipFile(filename="", fileobj=raw, mode="wb", mtime=0) as out:
                    out.write(text)
            else:
                args.out.write_bytes(text)
        print(json.dumps(
            {"words": len(tail.words), "by_pack": tail.by_pack, "left_out": tail.left_out, "sources": tail.sources},
            ensure_ascii=False, indent=1,
        ))
        return 0
    except production_list.ListError as error:
        print(f"error: {error}", file=sys.stderr)
        return 2


if __name__ == "__main__":
    raise SystemExit(main())
