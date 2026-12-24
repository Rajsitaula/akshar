#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Reduces openly licensed name lists to one compact table of name words.

The lexicon build uses the table as evidence for the PROPER_NOUN tier and as a second independent
source when a corpus word is considered for admission. Only single words are kept, never a label.

Evidence kinds (column 2 of the table, comma separated, sorted):

``<source>:label``   the word is a whole label of the source (a place, a surname, a given name);
``<source>:person``  the word is one token of a person's name;
``<source>:part``    the word is one token of a longer label. Longer labels mix names with ordinary
                     words (राष्ट्रिय, नगरपालिका), so this kind is weak evidence and never enough
                     for the PROPER_NOUN tier on its own.

Sources and their licences are recorded in ``sources.json`` beside the table (the ``names`` pack).

Python standard library only.
"""

from __future__ import annotations

import argparse
import csv
import datetime
import gzip
import hashlib
import io
import json
import re
import sys
import tarfile
import zipfile
from pathlib import Path
from typing import Dict, Iterable, Iterator, List, Optional, Sequence, Set, Tuple

_PIPELINE_DIR = Path(__file__).resolve().parent
if str(_PIPELINE_DIR) not in sys.path:
    sys.path.insert(0, str(_PIPELINE_DIR))

import orthography_repairs as ortho  # noqa: E402

_LABEL_RE = re.compile(r'^"(.*)"@ne$')
_SPLIT_RE = re.compile(r"[\s,;/()\[\]\-\u2013\u0964.]+")

SOURCES: Dict[str, Dict[str, str]] = {
    "wikidata": {
        "title": "Wikidata Nepali labels and aliases (entities of Nepal, people, given names, surnames, countries)",
        "url": "https://query.wikidata.org/sparql",
        "licence_spdx": "CC0-1.0",
        "licence_url": "https://dumps.wikimedia.org/legal.html",
        "duty": "None (public domain dedication).",
        "raw_dir": "wikidata-ne-labels",
    },
    "geonames": {
        "title": "GeoNames Nepal gazetteer, alternate names in Nepali",
        "url": "https://download.geonames.org/export/dump/",
        "licence_spdx": "CC-BY-4.0",
        "licence_url": "https://download.geonames.org/export/dump/readme.txt",
        "duty": "Attribution to GeoNames.",
        "raw_dir": "geonames-NP",
    },
    "canonical-places": {
        "title": "nepali-canonical: standardised local level names",
        "url": "https://github.com/ritushishir/nepali-canonical",
        "licence_spdx": "CC-BY-4.0",
        "licence_url": "https://github.com/ritushishir/nepali-canonical/blob/HEAD/LICENSE",
        "duty": "Attribution.",
        "raw_dir": "nepali-canonical-places",
    },
    "local-states": {
        "title": "local-states-nepal: provinces, districts and local levels",
        "url": "https://github.com/sagautam5/local-states-nepal",
        "licence_spdx": "MIT",
        "licence_url": "https://github.com/sagautam5/local-states-nepal/blob/master/LICENSE",
        "duty": "Keep the MIT notice (Copyright (c) Sagar Gautam).",
        "raw_dir": "local-states-nepal",
    },
    "surnames": {
        "title": "Thar: Nepali surnames (surname strings only)",
        "url": "https://github.com/amitness/thar",
        "licence_spdx": "MIT",
        "licence_url": "https://github.com/amitness/thar/blob/HEAD/LICENSE",
        "duty": "Keep the MIT notice (Copyright (c) 2015 Amit Chaudhary).",
        "raw_dir": "thar-surnames",
    },
}


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for block in iter(lambda: f.read(1 << 20), b""):
            h.update(block)
    return h.hexdigest()


def label_words(label: str) -> List[str]:
    """The valid Devanagari words of one label, in lexicon form."""
    out: List[str] = []
    for token in _SPLIT_RE.split(label):
        word = ortho.lexicon_form(token)
        if len(word) >= 2 and ortho.is_valid_devanagari_word(word):
            out.append(word)
    return out


def add_label(table: Dict[str, Set[str]], source: str, label: str, person: bool = False) -> None:
    words = label_words(label)
    if not words:
        return
    if person:
        kind = "person"
    else:
        kind = "label" if len(words) == 1 else "part"
    for word in words:
        table.setdefault(word, set()).add(f"{source}:{kind}")


def _wikidata_labels(path: Path) -> Iterator[str]:
    with path.open("r", encoding="utf-8") as f:
        next(f, None)
        for line in f:
            cols = line.rstrip("\n").split("\t")
            if len(cols) >= 2:
                m = _LABEL_RE.match(cols[1])
                if m:
                    yield m.group(1)


def _json_strings(node: object) -> Iterator[str]:
    if isinstance(node, str):
        yield node
    elif isinstance(node, dict):
        for value in node.values():
            yield from _json_strings(value)
    elif isinstance(node, list):
        for value in node:
            yield from _json_strings(value)


def _tar_members(path: Path, wanted: Sequence[str]) -> Iterator[Tuple[str, bytes]]:
    with tarfile.open(path, "r:gz") as tar:
        for member in sorted(tar.getmembers(), key=lambda m: m.name):
            if member.isfile() and any(member.name.endswith(w) for w in wanted):
                handle = tar.extractfile(member)
                if handle is not None:
                    yield member.name, handle.read()


def read_sources(raw_dir: Path) -> Tuple[Dict[str, Set[str]], Dict[str, Dict[str, str]]]:
    table: Dict[str, Set[str]] = {}
    inputs: Dict[str, Dict[str, str]] = {}

    def note(source: str, path: Path) -> None:
        inputs.setdefault(source, {})[path.name] = sha256_file(path)

    wd = raw_dir / SOURCES["wikidata"]["raw_dir"]
    for name, person in (
        ("nepal_entities.tsv", False), ("nepal_entities_aliases.tsv", False), ("countries.tsv", False),
        ("given_names_of_nepali_people.tsv", False), ("surnames_of_nepali_people.tsv", False),
        ("nepal_people.tsv", True), ("nepal_people_aliases.tsv", True),
    ):
        path = wd / name
        if not path.is_file():
            continue
        note("wikidata", path)
        for label in _wikidata_labels(path):
            add_label(table, "wikidata", label, person)

    gn = raw_dir / SOURCES["geonames"]["raw_dir"] / "alternatenames-NP.zip"
    if gn.is_file():
        note("geonames", gn)
        with zipfile.ZipFile(gn) as archive:
            for member in sorted(archive.namelist()):
                if not member.endswith(".txt") or "readme" in member.lower():
                    continue
                with archive.open(member) as handle:
                    for line in io.TextIOWrapper(handle, encoding="utf-8"):
                        cols = line.rstrip("\n").split("\t")
                        if len(cols) >= 4 and cols[2] == "ne":
                            add_label(table, "geonames", cols[3])

    cp = raw_dir / SOURCES["canonical-places"]["raw_dir"] / "repo.tar.gz"
    if cp.is_file():
        note("canonical-places", cp)
        for _name, data in _tar_members(cp, ("municipalities.json", "provinces.json")):
            for text in _json_strings(json.loads(data.decode("utf-8"))):
                add_label(table, "canonical-places", text)

    ls = raw_dir / SOURCES["local-states"]["raw_dir"] / "repo.tar.gz"
    if ls.is_file():
        note("local-states", ls)
        for _name, data in _tar_members(ls, ("districts/np.json", "municipalities/np.json", "provinces/np.json")):
            for text in _json_strings(json.loads(data.decode("utf-8"))):
                add_label(table, "local-states", text)

    th = raw_dir / SOURCES["surnames"]["raw_dir"] / "repo.tar.gz"
    if th.is_file():
        note("surnames", th)
        for _name, data in _tar_members(th, ("surnames_np.csv",)):
            for row in csv.reader(io.StringIO(data.decode("utf-8"))):
                for cell in row:
                    add_label(table, "surnames", cell)
    return table, inputs


def write_names_table(path: Path, table: Dict[str, Set[str]]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("wb") as raw:
        with gzip.GzipFile(filename="", mode="wb", fileobj=raw, compresslevel=9, mtime=0) as gz:
            gz.write("# akshar-name-words-v1\tword\tevidence kinds\n".encode("utf-8"))
            for word in sorted(table):
                gz.write(f"{word}\t{','.join(sorted(table[word]))}\n".encode("utf-8"))


def read_names_table(path: Path) -> Dict[str, Tuple[str, ...]]:
    table: Dict[str, Tuple[str, ...]] = {}
    with gzip.open(path, "rt", encoding="utf-8") as f:
        for line in f:
            if line.startswith("#"):
                continue
            cols = line.rstrip("\n").split("\t")
            if len(cols) == 2:
                table[cols[0]] = tuple(cols[1].split(","))
    return table


def is_strong_name(kinds: Iterable[str]) -> bool:
    """A whole label or a token of a person's name; a part of a longer label is not enough."""
    return any(kind.endswith(":label") or kind.endswith(":person") for kind in kinds)


def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = argparse.ArgumentParser(description="Build the compact table of name words from open name lists.")
    parser.add_argument("--raw-dir", type=Path, required=True, help="Folder that holds the downloaded sources.")
    parser.add_argument(
        "--out-dir", type=Path, default=_PIPELINE_DIR / "sources" / "packs" / "names",
        help="Folder of the names pack: names.tsv.gz and sources.json.",
    )
    args = parser.parse_args(argv)
    table, inputs = read_sources(args.raw_dir)
    out = args.out_dir / "names.tsv.gz"
    write_names_table(out, table)
    per_source: Dict[str, int] = {}
    for kinds in table.values():
        for source in {k.split(":")[0] for k in kinds}:
            per_source[source] = per_source.get(source, 0) + 1
    manifest = {
        "schema": "akshar-name-words-v1",
        "generated_date_utc": datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%d"),
        "table": {"file": out.name, "sha256": sha256_file(out), "bytes": out.stat().st_size, "words": len(table)},
        "strong_words": sum(1 for kinds in table.values() if is_strong_name(kinds)),
        "sources": {
            source: dict(meta, words=per_source.get(source, 0), inputs_sha256=inputs.get(source, {}))
            for source, meta in SOURCES.items()
        },
    }
    for meta in manifest["sources"].values():  # type: ignore[union-attr]
        meta.pop("raw_dir", None)
    (args.out_dir / "sources.json").write_text(
        json.dumps(manifest, ensure_ascii=False, indent=2, sort_keys=True) + "\n", encoding="utf-8"
    )
    print(f"[OK] {len(table):,} name words ({manifest['strong_words']:,} strong) -> {out}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
