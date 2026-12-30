#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Writes ``PACK.json`` and ``ATTRIBUTION.md`` for every licence-separated pack (contract C5).

A pack is one folder under ``sources/packs/`` built only from sources of one licence group. Its
manifest names the licence, the attribution, every source with URL, sha256 of the input and the
date it was fetched, the build commands, and every data file of the folder with its sha256. The
manifest is derived from ``corpora.json`` (pack definitions and corpus records), from the count
table manifest of the pack and from the files themselves, so it cannot drift from them:

    python3 tools/dict-pipeline/pack_manifests.py            # write
    python3 tools/dict-pipeline/pack_manifests.py --check    # fail when a manifest is stale

The output holds no build date: the same folder gives the same bytes.

Python standard library only.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import sys
from pathlib import Path
from typing import Dict, List, Optional, Sequence

_PIPELINE_DIR = Path(__file__).resolve().parent
if str(_PIPELINE_DIR) not in sys.path:
    sys.path.insert(0, str(_PIPELINE_DIR))

import corpus_counts  # noqa: E402

PACK_FILE = "PACK.json"
ATTRIBUTION_FILE = "ATTRIBUTION.md"
SCHEMA = "akshar-pack-v1"
GENERATED = (PACK_FILE, ATTRIBUTION_FILE)

# What the runtime loader of a compiled pack needs from the source folder, said once for all packs.
READER_CONTRACT = {
    "unigrams/<corpus>.tsv.gz": "word<TAB>count<TAB>documents, one corpus per file, sorted by word; '#' lines are comments",
    "bigrams/<corpus>.tsv.gz": "first<TAB>second<TAB>count, at most 32 continuations per first word",
    "manifest.json": "per corpus: word_tokens, types, estimated_vocabulary, lidstone (smoothing constant), part (register group)",
    "names.tsv.gz": "word<TAB>evidence kinds (names pack only)",
    "admitted_words.tsv.gz / words.tsv.gz": "word<TAB>ground<TAB>source classes: vocabulary the pack adds",
    "admitted_modern.tsv.gz": "the same columns: loanwords and names of today, written by roman_spellings.py (base pack only)",
    "roman_spellings.tsv.gz": "roman<TAB>word<TAB>sources: Roman spellings that the sound of the word does not give (base pack only)",
    "mixing": (
        "per pack a probability U_g(w) from that pack's tables alone (weighting.WeightModel); the engine mixes "
        "U(w) = sum_g share_g * U_g(w) with the shares of ../mixture.json renormalised over the installed packs"
    ),
}


def sha256_file(path: Path) -> str:
    return corpus_counts.sha256_file(path)


def data_files(folder: Path) -> Dict[str, Dict[str, object]]:
    out: Dict[str, Dict[str, object]] = {}
    for path in sorted(p for p in folder.rglob("*") if p.is_file()):
        name = path.relative_to(folder).as_posix()
        if name in GENERATED:
            continue
        out[name] = {"sha256": sha256_file(path), "bytes": path.stat().st_size}
    return out


def corpus_sources(pack: str, registry: Dict[str, object], folder: Path) -> List[Dict[str, object]]:
    """One record per corpus whose tables are in the pack, with the numbers of its count table."""
    manifest_path = folder / corpus_counts.MANIFEST_FILE
    counted = corpus_counts.load_manifest(manifest_path)["corpora"] if manifest_path.is_file() else {}
    sources: List[Dict[str, object]] = []
    for spec in registry["corpora"]:  # type: ignore[index]
        if spec.get("pack") != pack or spec.get("class") == "internal":
            continue
        row = counted.get(spec["id"], {})  # type: ignore[union-attr]
        sources.append({
            "id": spec["id"],
            "title": spec["title"],
            "kind": "corpus counts",
            "url": spec["url"],
            "licence_spdx": spec["licence_spdx"],
            "licence_url": spec["licence_url"],
            "attribution": spec["attribution"],
            "duty": spec["duty"],
            "retrieved": spec["retrieved"],
            "register": spec["register"],
            "input_file": row.get("raw_file", ""),
            "input_sha256": row.get("raw_sha256", ""),
            "word_tokens": row.get("word_tokens", 0),
            "types": row.get("types", 0),
            "sentences_dropped_for_benchmark_overlap": row.get("dropped_benchmark_overlap", 0),
        })
    for spec in registry.get("legacy_tables", ()):  # type: ignore[union-attr]
        if spec.get("pack") != pack:
            continue
        tables = {key: (folder / str(spec[key])).resolve() for key in ("unigram_table", "bigram_table")}
        sources.append({
            "id": spec["id"],
            "title": spec["title"],
            "kind": "count tables made before this pipeline",
            "url": spec["url"],
            "licence_spdx": spec["licence_spdx"],
            "licence_url": spec["licence_url"],
            "attribution": spec["attribution"],
            "duty": spec["duty"],
            "register": spec["register"],
            "limits": spec["limits"],
            "tables": {
                key: {"file": "tools/dict-pipeline/sources/nepali_extended/" + path.name, "sha256": sha256_file(path)}
                for key, path in sorted(tables.items()) if path.is_file()
            },
        })
    return sources


def name_sources(folder: Path) -> List[Dict[str, object]]:
    path = folder / "sources.json"
    if not path.is_file():
        return []
    record = json.loads(path.read_text(encoding="utf-8"))
    out: List[Dict[str, object]] = []
    for source_id in sorted(record["sources"]):
        spec = record["sources"][source_id]
        out.append({
            "id": source_id,
            "title": spec["title"],
            "kind": "name list",
            "url": spec["url"],
            "licence_spdx": spec["licence_spdx"],
            "licence_url": spec["licence_url"],
            "attribution": spec["title"] + " (" + spec["url"] + ")",
            "duty": spec["duty"],
            "retrieved": record["generated_date_utc"],
            "inputs_sha256": spec["inputs_sha256"],
            "words": spec["words"],
        })
    return out


def word_evidence_sources(folder: Path) -> List[Dict[str, object]]:
    """The sources that showed the admitted words of a pack, from the summary of ``vocabulary_admission``."""
    path = folder / "admission.json"
    if not path.is_file():
        return []
    keep = ("id", "title", "class", "licence", "licence_url", "url", "date", "kind", "mined_list", "table_sha256")
    records = json.loads(path.read_text(encoding="utf-8"))["sources"]
    # The count tables of the pack are among them; they are already listed with the pack's corpora.
    return [{key: record.get(key, "") for key in keep} for record in records if record.get("origin") != "count table"]


def recognition_sources(folder: Path) -> Dict[str, object]:
    """The list of recognition words of a pack and the sources that show them, from the record that
    ``recognition_tail.py make`` writes next to the list. Empty when the pack has no such list."""
    path = folder / "recognition.json"
    if not path.is_file():
        return {}
    record = json.loads(path.read_text(encoding="utf-8"))
    keep = (
        "id", "title", "publisher", "class", "kind", "licence", "licence_url", "url", "date", "taken", "words",
        "words_no_other_source_of_the_list_shows", "uncertain",
    )
    return {
        "list": record["list"],
        "sha256": record["sha256"],
        "words": record["words"],
        "what_the_list_holds": record["what_the_list_holds"],
        "rule": record["rule"],
        "sources": [{key: source.get(key, "") for key in keep} for source in record["sources"]],
    }


def pack_manifest(pack: str, registry: Dict[str, object], packs_dir: Path) -> Dict[str, object]:
    spec = registry["packs"][pack]  # type: ignore[index]
    folder = packs_dir / pack
    sources = corpus_sources(pack, registry, folder) + name_sources(folder)
    files = data_files(folder)
    missing = [name for name in spec["licence_files"] if name not in files]
    if missing:
        raise SystemExit(f"pack {pack}: licence text missing: {missing}")
    manifest = {
        "schema": SCHEMA,
        "id": pack,
        "title": spec["title"],
        "version": spec["version"],
        "source_class": spec["source_class"],
        "licence_spdx": spec["licence_spdx"],
        "licence_note": spec["licence_note"],
        "licence_files": spec["licence_files"],
        "licence_files_elsewhere": spec.get("licence_files_elsewhere", ""),
        "attribution_file": ATTRIBUTION_FILE,
        "attribution": [str(s["attribution"]) for s in sources],
        "vocabulary_sources": spec["vocabulary_sources"],
        "sources": sources,
        "word_evidence_sources": word_evidence_sources(folder),
        "optional_files": spec["optional_files"],
        "build": spec["build"],
        "reader_contract": READER_CONTRACT,
        "files": files,
        "bytes": sum(int(f["bytes"]) for f in files.values()),
    }
    recognition = recognition_sources(folder)
    if recognition:  # a pack without the list keeps the manifest it had
        manifest["recognition_words"] = recognition
    return manifest


def attribution_text(manifest: Dict[str, object]) -> str:
    lines = [
        f"# {manifest['title']}: attribution",
        "",
        f"Licence of this pack: `{manifest['licence_spdx']}`. {manifest['licence_note']}",
        "",
        "The pack holds aggregate counts and single words only. No sentence of any source is in it.",
        "The tables were made by counting, filtering and rescaling; they are changed forms of the sources.",
        "",
    ]
    for item in manifest["vocabulary_sources"]:  # type: ignore[union-attr]
        lines.append(f"- **{item['title']}** (`{item['licence_spdx']}`), vocabulary.")
    for source in manifest["sources"]:  # type: ignore[union-attr]
        lines.append(
            f"- **{source['title']}** (`{source['licence_spdx']}`, {source['kind']}). {source['attribution']} "
            f"Source: <{source['url']}>. Licence: <{source['licence_url']}>. {source['duty']}"
        )
    evidence = manifest.get("word_evidence_sources") or []
    if evidence:
        lines.extend([
            "",
            "## Sources that show the admitted words",
            "",
            "The list of admitted words holds single words. A word is on it because the sources below show it",
            "(see `admission.json` for the rule and the counts). Licence as stated by each source:",
            "",
        ])
        for source in evidence:  # type: ignore[union-attr]
            url = source["url"][0] if isinstance(source["url"], list) and source["url"] else source["url"]
            lines.append(f"- **{source['title'] or source['id']}** (`{source['id']}`): {source['licence']}. <{url}>")
    recognition = manifest.get("recognition_words") or {}
    if recognition:
        lines.extend([
            "",
            "## Sources that show the recognition words",
            "",
            f"`{recognition['list']}` holds {recognition['words']:,} single words that the keyboard may know without"
            " offering them: no count,",
            "no sentence and no definition of any source. Each row names the sources that show the word. What was",
            "taken from each source is the fact that a word occurs in it; its licence, as the source states it:",
            "",
        ])
        for source in recognition["sources"]:  # type: ignore[index]
            doubt = " Stated as uncertain in the source record: " + "; ".join(source["uncertain"]) if source["uncertain"] else ""
            lines.append(
                f"- **{source['title'] or source['id']}** (`{source['id']}`"
                + (f", {source['publisher']}" if source["publisher"] else "")
                + f"): {source['licence']}. {source['words']:,} words. <{source['url']}>{doubt}"
            )
    lines.extend(["", "Licence texts: " + ", ".join(f"`{name}`" for name in manifest["licence_files"]) + ".", ""])  # type: ignore[union-attr]
    return "\n".join(lines)


def render(pack: str, registry: Dict[str, object], packs_dir: Path) -> Dict[str, str]:
    manifest = pack_manifest(pack, registry, packs_dir)
    return {
        PACK_FILE: json.dumps(manifest, ensure_ascii=False, indent=2) + "\n",
        ATTRIBUTION_FILE: attribution_text(manifest),
    }


def stale_files(packs_dir: Path) -> List[str]:
    """Generated files that are missing or do not match what the folder gives now."""
    registry = json.loads((packs_dir / corpus_counts.CORPORA_FILE).read_text(encoding="utf-8"))
    stale: List[str] = []
    for pack in sorted(registry["packs"]):
        for name, text in render(pack, registry, packs_dir).items():
            path = packs_dir / pack / name
            if not path.is_file() or path.read_text(encoding="utf-8") != text:
                stale.append(f"{pack}/{name}")
    return stale


def write_all(packs_dir: Path) -> List[str]:
    registry = json.loads((packs_dir / corpus_counts.CORPORA_FILE).read_text(encoding="utf-8"))
    written: List[str] = []
    for pack in sorted(registry["packs"]):
        for name, text in render(pack, registry, packs_dir).items():
            (packs_dir / pack / name).write_text(text, encoding="utf-8")
            written.append(f"{pack}/{name}")
    return written


def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("--packs-dir", type=Path, default=corpus_counts.PACKS_DIR)
    parser.add_argument("--check", action="store_true", help="Write nothing; fail when a generated file is stale.")
    args = parser.parse_args(argv)
    if args.check:
        stale = stale_files(args.packs_dir)
        if stale:
            print("[PACKS STALE] " + ", ".join(stale))
            return 1
        print("[PACKS OK] every PACK.json and ATTRIBUTION.md matches its folder")
        return 0
    for name in write_all(args.packs_dir):
        print(f"[written] {name}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
