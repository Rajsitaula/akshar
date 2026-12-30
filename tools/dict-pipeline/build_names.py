#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Builds akshar_names_v1.txt: names written with a capital inside, such as eSewa and YouTube.

Romanized typing leaves a listed name as typed when its capitals are exactly those of the list.

    python3 tools/dict-pipeline/build_names.py fetch --raw DIR     # Wikidata labels, slow, polite
    python3 tools/dict-pipeline/build_names.py build --raw DIR     # writes the asset
    python3 tools/dict-pipeline/build_names.py verify              # offline, no raw data needed

Sources: labels and aliases of Wikidata items (CC0-1.0), read through the public QLever mirror, and
sources/akshar/names_nepal.tsv (Apache-2.0).
"""
from __future__ import annotations

import argparse
import csv
import hashlib
import json
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SEED = Path(__file__).resolve().parent / "sources" / "akshar" / "names_nepal.tsv"
OUT = ROOT / "app/src/main/assets/ime/dict/names"
ASSET = "akshar_names_v1.txt"
HEADER = "# akshar-names-v1 license=CC0-1.0 AND Apache-2.0\n"
ENDPOINT = "https://qlever.dev/api/wikidata"
CLASSES = {
    "Q4830453": "business", "Q43229": "organization", "Q431289": "brand", "Q7397": "software",
    "Q35127": "website", "Q620615": "mobile app", "Q2424752": "product", "Q7889": "video game",
    "Q215380": "musical group", "Q15416": "television program", "Q11424": "film",
    "Q1002697": "periodical", "Q101352": "family name", "Q202444": "given name",
    "Q986008": "payment system", "Q9143": "programming language", "Q1656682": "event",
    "Q811979": "architectural structure", "Q486972": "human settlement",
}
# Classes that hold many things nobody types: genes and page templates among products, map objects.
WIDE = {"Q2424752", "Q811979", "Q1656682", "Q43229"}
PROPERTIES = {"label": "rdfs:label", "altLabel": "skos:altLabel"}
QUERY = """PREFIX wdt: <http://www.wikidata.org/prop/direct/>
PREFIX rdfs: <http://www.w3.org/2000/01/rdf-schema#>
PREFIX skos: <http://www.w3.org/2004/02/skos/core#>
PREFIX wd: <http://www.wikidata.org/entity/>
PREFIX wikibase: <http://wikiba.se/ontology#>
SELECT DISTINCT ?i ?l ?s WHERE { ?i wdt:P31/wdt:P279* wd:%s . ?i %s ?l .
FILTER(LANG(?l)="en" || LANG(?l)="mul") FILTER(REGEX(STR(?l),"[a-z][A-Z]"))
OPTIONAL { ?i wikibase:sitelinks ?s } }"""
TOKEN = re.compile(r"(?<![\w.@/#-])[A-Za-z]{3,24}(?![\w@/])")
INNER = re.compile(r"[a-z][A-Z]")
# Symbols of genes and proteins: yqjW, SucD, mRNA.
SYMBOL = re.compile(r"[A-Za-z][a-z]{0,2}[A-Z]{1,3}[a-z]?")


def fetch(raw: Path) -> None:
    raw.mkdir(parents=True, exist_ok=True)
    for cls in CLASSES:
        for name, prop in PROPERTIES.items():
            out = raw / f"{cls}-{name}.csv"
            if out.exists() and out.read_bytes()[:5] == b"i,l,s":
                continue
            url = ENDPOINT + "?" + urllib.parse.urlencode({"query": QUERY % (cls, prop)})
            request = urllib.request.Request(
                url, headers={"Accept": "text/csv", "User-Agent": "lexicon-research/1.0"}
            )
            for _ in range(12):
                try:
                    body = urllib.request.urlopen(request, timeout=170).read()
                    out.write_bytes(body)
                    print(cls, name, body.count(b"\n"), flush=True)
                    time.sleep(15)
                    break
                except urllib.error.HTTPError as error:
                    wait = re.search(r"retry in (\d+)", error.read().decode(errors="replace"))
                    time.sleep(int(wait[1]) + 5 if wait else 40)
                except OSError:
                    time.sleep(30)
            else:
                raise SystemExit(f"{cls} {name}: no answer")


def is_name(token: str) -> bool:
    return token.isascii() and token.isalpha() and 3 <= len(token) <= 24 and \
        any(c.isupper() for c in token[1:]) and any(c.islower() for c in token)


def seed_names() -> set[str]:
    rows = [l.split("\t") for l in SEED.read_text("utf-8").splitlines() if l and not l.startswith("#")]
    bad = [r[0] for r in rows if len(r) != 2 or not is_name(r[0])]
    if bad:
        raise SystemExit(f"{SEED.name}: not a mixed-case name: {bad}")
    return {r[0] for r in rows}


def keep(token: str, links: int, wide_only: bool) -> bool:
    """`links`: in how many Wikipedias and sister projects the best known item of that name has a page."""
    if SYMBOL.fullmatch(token):
        return links >= 10 and not wide_only
    if len(token) <= 5:
        return links >= 3
    return links >= 1 if wide_only else True


def build(raw: Path) -> None:
    links: dict[str, int] = {}
    narrow: set[str] = set()
    files = {}
    for cls in CLASSES:
        for name in PROPERTIES:
            path = raw / f"{cls}-{name}.csv"
            data = path.read_bytes()
            if data[:5] != b"i,l,s":
                raise SystemExit(f"{path}: not a complete answer")
            files[path.name] = {"class": CLASSES[cls], "rows": data.count(b"\n") - 1,
                                "sha256": hashlib.sha256(data).hexdigest()}
            for row in csv.DictReader(data.decode("utf-8").splitlines()):
                for token in TOKEN.findall(row["l"] or ""):
                    if INNER.search(token) and is_name(token):
                        links[token] = max(links.get(token, 0), int(row["s"] or 0))
                        if cls not in WIDE:
                            narrow.add(token)
    seed = seed_names()
    names = sorted(seed | {t for t, n in links.items() if keep(t, n, t not in narrow)})
    content = (HEADER + "\n".join(names) + "\n").encode("ascii")
    OUT.mkdir(parents=True, exist_ok=True)
    (OUT / ASSET).write_bytes(content)
    provenance = {
        "schema_version": "1.0",
        "dictionary_version": "akshar_names_v1",
        "generated_date_utc": time.strftime("%Y-%m-%d", time.gmtime()),
        "generator": "tools/dict-pipeline/build_names.py",
        "license": "CC0-1.0 AND Apache-2.0",
        "license_spdx": "CC0-1.0 AND Apache-2.0",
        "attribution": "Names from Wikidata (CC0-1.0) and a list of names used in Nepal by The Akshar Contributors.",
        "purpose": "Names with a capital inside, left as typed in Romanized typing. Never offered as suggestions.",
        "sources": {
            "wikidata": {"license_spdx": "CC0-1.0", "url": "https://www.wikidata.org/wiki/Wikidata:Licensing",
                         "endpoint": ENDPOINT, "files": files},
            "names_nepal": {"license_spdx": "Apache-2.0", "path": str(SEED.relative_to(ROOT)),
                            "sha256": hashlib.sha256(SEED.read_bytes()).hexdigest()},
        },
        "counts": {"distinct_tokens_read": len(links), "nepal_list": len(seed), "names": len(names)},
        "outputs": {ASSET: {"sha256": hashlib.sha256(content).hexdigest(), "bytes": len(content),
                            "entries": len(names)}},
    }
    (OUT / "PROVENANCE.json").write_text(json.dumps(provenance, indent=2, ensure_ascii=False) + "\n", "utf-8")
    print(provenance["counts"], len(content), "bytes")


def verify() -> list[str]:
    content = (OUT / ASSET).read_bytes()
    record = json.loads((OUT / "PROVENANCE.json").read_text("utf-8"))
    names = content.decode("ascii")[len(HEADER):].splitlines()
    checks = {
        "header": content.startswith(HEADER.encode()),
        "hash": record["outputs"][ASSET]["sha256"] == hashlib.sha256(content).hexdigest(),
        "count": record["outputs"][ASSET]["entries"] == len(names),
        "order": names == sorted(set(names)),
        "names": all(map(is_name, names)),
        "names_nepal.tsv": seed_names() <= set(names) and record["sources"]["names_nepal"]["sha256"]
        == hashlib.sha256(SEED.read_bytes()).hexdigest(),
    }
    return [name for name, ok in checks.items() if not ok]


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("command", choices=("fetch", "build", "verify"))
    parser.add_argument("--raw", type=Path)
    args = parser.parse_args()
    if args.command == "verify":
        failed = verify()
        print("FAILED: " + ", ".join(failed) if failed else "names: OK")
        return 1 if failed else 0
    if args.raw is None:
        parser.error("--raw is needed")
    (fetch if args.command == "fetch" else build)(args.raw)
    return 0


if __name__ == "__main__":
    sys.exit(main())
