#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""The record of what the built Nepali lexicon is made of (``lexicon_manifest`` of PROVENANCE.json).

``build_dictionaries.py`` calls :func:`describe` at the end of a full build and writes the result
into ``ne_NP/PROVENANCE.json``. That file is the one source of truth for every statement about the
lexicon made elsewhere (notices, corpus manifests, F-Droid metadata, SBOM, wiki, website): those
are written from it by ``tools/provenance/sync.py`` and checked against it by
``tools/provenance/sync.py --check``. Nothing here selects a word or sets a weight.

The record holds:

* the entry counts, in total, per origin and per pack;
* per pack: licence (SPDX expression), source class, every source with its licence and attribution
  text, the licence texts, and the sha256 of the pack's ``PACK.json``;
* what the licences of the packs mean for the one file that holds their entries, as facts, with the
  open questions listed as decisions for the owner (no legal conclusion is drawn here);
* fingerprints of the code that ran and of the inputs that were read.

Python standard library only.
"""

from __future__ import annotations

import hashlib
import json
import sys
from pathlib import Path
from typing import Dict, Iterable, List, Mapping, Optional, Sequence, Tuple

SCHEMA = "akshar-lexicon-manifest-v1"
PACK_FILE = "PACK.json"
ADMITTED_LISTS = ("admitted_modern.tsv.gz", "admitted_words.tsv.gz", "words.tsv.gz")

# Source tags of nepali_lexicon.Entry.sources, in the order in which an entry is assigned an origin.
ORIGIN_MPP = "mpp-hunspell"
ORIGIN_OWN = "akshar-own-lists"
ORIGIN_EXTRA = "extra-input"
ORIGIN_ADMITTED = "admitted-words"
ORIGIN_NAMES = "names-pack"
ORIGIN_OTHER = "other"
_TAG_ORIGIN: Tuple[Tuple[Tuple[str, ...], str], ...] = (
    (("mpp-root", "mpp-form"), ORIGIN_MPP),
    (("akshar-essential", "akshar-kotlin"), ORIGIN_OWN),
    (("extra-nepali",), ORIGIN_EXTRA),
    (("open-word-list", "corpus-admitted"), ORIGIN_ADMITTED),
    (("names-pack",), ORIGIN_NAMES),
)
ORIGIN_MEANING = {
    ORIGIN_MPP: "roots of the Madan Puraskar Pustakalaya Hunspell dictionary and forms made by its affix rules",
    ORIGIN_OWN: "the project's own lists (living essentials in build_dictionaries.py, the engine's Lexicon*.kt lists)",
    ORIGIN_EXTRA: "words given with --extra-nepali",
    ORIGIN_ADMITTED: "words admitted by vocabulary_admission.py and roman_spellings.py on the evidence of the pack's sources",
    ORIGIN_NAMES: "names of the names pack added as entries (--with-names-pack)",
    ORIGIN_OTHER: "entries with no tag above",
}

# Licence ids whose terms reach works that are derived from the material (share-alike, copyleft).
# Used only to name them in the record; what follows from them is not decided here.
SHARE_ALIKE_PREFIXES = ("CC-BY-SA-", "ODbL-", "GPL-", "AGPL-", "GFDL-")
WEAK_COPYLEFT_PREFIXES = ("LGPL-", "MPL-")


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as fh:
        for chunk in iter(lambda: fh.read(1 << 20), b""):
            digest.update(chunk)
    return digest.hexdigest()


def sha256_text(text: str) -> str:
    return hashlib.sha256(text.encode("utf-8")).hexdigest()


def canonical_digest(obj: object) -> str:
    """sha256 of the object as JSON with sorted keys: one value for a whole fingerprint table."""
    return sha256_text(json.dumps(obj, ensure_ascii=False, sort_keys=True, separators=(",", ":")))


def repo_path(path: Path, repo_root: Path) -> str:
    """The path as written in the record: relative to the repository, never a local absolute path."""
    try:
        return path.resolve().relative_to(repo_root.resolve()).as_posix()
    except ValueError:
        return "<outside the repository>/" + path.name


def split_expression(expression: str) -> List[str]:
    """The licence ids of a plain ``A AND B AND C`` expression, in order, without repeats."""
    out: List[str] = []
    for part in str(expression or "").split(" AND "):
        part = part.strip().strip("()")
        if part and part not in out:
            out.append(part)
    return out


def join_expression(ids: Iterable[str]) -> str:
    out: List[str] = []
    for licence_id in ids:
        if licence_id and licence_id not in out:
            out.append(licence_id)
    return " AND ".join(out)


# ---------------------------------------------------------------------------------------------
# Packs
# ---------------------------------------------------------------------------------------------


def load_pack(pack: str, packs_dir: Path) -> Optional[Dict[str, object]]:
    path = packs_dir / pack / PACK_FILE
    if not path.is_file():
        return None
    return json.loads(path.read_text(encoding="utf-8"))


def _first_url(url: object) -> str:
    if isinstance(url, list):
        return str(url[0]) if url else ""
    return str(url or "")


def pack_record(pack: str, packs_dir: Path, repo_root: Path) -> Dict[str, object]:
    """Licence, sources and attribution of one pack, copied from its ``PACK.json``.

    A pack folder without a manifest (a test fixture, a work folder) gives a record that says so;
    the build still runs, and the check refuses such a record for the shipped lexicon.
    """
    manifest = load_pack(pack, packs_dir)
    folder = packs_dir / pack
    if manifest is None:
        return {"id": pack, "pack_manifest": None, "licence_spdx": "", "sources": [], "word_evidence_sources": []}
    sources = [
        {
            "id": s.get("id", ""),
            "title": s.get("title", ""),
            "kind": s.get("kind", ""),
            "licence_spdx": s.get("licence_spdx", ""),
            "licence_url": s.get("licence_url", ""),
            "url": _first_url(s.get("url")),
            "attribution": s.get("attribution", ""),
            "duty": s.get("duty", ""),
        }
        for s in manifest.get("sources", [])  # type: ignore[union-attr]
    ]
    evidence = [
        {
            "id": s.get("id", ""),
            "title": s.get("title", ""),
            "kind": s.get("kind", ""),
            "class": s.get("class", ""),
            "licence_as_stated": s.get("licence", ""),
            "licence_url": s.get("licence_url", ""),
            "url": _first_url(s.get("url")),
        }
        for s in manifest.get("word_evidence_sources", [])  # type: ignore[union-attr]
    ]
    record: Dict[str, object] = {
        "id": pack,
        "title": manifest.get("title", ""),
        "version": manifest.get("version", ""),
        "source_class": manifest.get("source_class", ""),
        "licence_spdx": manifest.get("licence_spdx", ""),
        "licence_note": manifest.get("licence_note", ""),
        "licence_files": [repo_path(folder / str(name), repo_root) for name in manifest.get("licence_files", [])],  # type: ignore[union-attr]
        "licence_files_elsewhere": manifest.get("licence_files_elsewhere", ""),
        "attribution_file": repo_path(folder / str(manifest.get("attribution_file", "ATTRIBUTION.md")), repo_root),
        "pack_manifest": {"file": repo_path(folder / PACK_FILE, repo_root), "sha256": sha256_file(folder / PACK_FILE)},
        "vocabulary_sources": [
            {"id": v.get("id", ""), "title": v.get("title", ""), "licence_spdx": v.get("licence_spdx", "")}
            for v in manifest.get("vocabulary_sources", [])  # type: ignore[union-attr]
        ],
        "sources": sources,
        "word_evidence_sources": evidence,
    }
    recognition = manifest.get("recognition_words")
    if recognition:  # the list of words the keyboard may know without offering them, and who shows them
        record["recognition_words"] = {
            "list": repo_path(folder / str(recognition["list"]), repo_root),  # type: ignore[index]
            "sha256": recognition["sha256"],  # type: ignore[index]
            "words": recognition["words"],  # type: ignore[index]
            "what_the_list_holds": recognition["what_the_list_holds"],  # type: ignore[index]
            "sources": [
                {
                    "id": s.get("id", ""),
                    "title": s.get("title", ""),
                    "publisher": s.get("publisher", ""),
                    "class": s.get("class", ""),
                    "licence_as_stated": s.get("licence", ""),
                    "licence_url": s.get("licence_url", ""),
                    "url": _first_url(s.get("url")),
                    "taken": s.get("taken", ""),
                    "words": s.get("words", 0),
                }
                for s in recognition["sources"]  # type: ignore[index]
            ],
        }
    return record


def read_admitted_list(path: Path) -> Dict[str, str]:
    """word -> ground of one admitted-word list of a pack (empty when the pack has none)."""
    import gzip

    out: Dict[str, str] = {}
    if not path.is_file():
        return out
    with gzip.open(path, "rt", encoding="utf-8") as fh:
        for line in fh:
            if line.startswith("#"):
                continue
            cols = line.rstrip("\n").split("\t")
            if len(cols) >= 2:
                out[cols[0]] = cols[1]
    return out


def origin_of(tags: Sequence[str]) -> str:
    present = set(tags)
    for names, origin in _TAG_ORIGIN:
        if present.intersection(names):
            return origin
    return ORIGIN_OTHER


def count_entries(
    entry_tags: Mapping[str, Sequence[str]],
    packs_in_build: Sequence[str],
    packs_dir: Path,
) -> Dict[str, object]:
    """Entries per origin and per pack, counted from the source tags the build gave every entry.

    An admitted word belongs to the first pack of the configuration whose list holds it. Everything
    that is not an admitted word or a name of the names pack belongs to the first pack (``base``):
    the Hunspell vocabulary and the project's own lists are the base pack's vocabulary sources.
    """
    lists = {
        pack: {word for name in ADMITTED_LISTS for word in read_admitted_list(packs_dir / pack / name)}
        for pack in packs_in_build
    }
    home = packs_in_build[0] if packs_in_build else ""
    per_origin: Dict[str, int] = {}
    per_pack: Dict[str, Dict[str, int]] = {pack: {} for pack in packs_in_build}
    for word, tags in entry_tags.items():
        origin = origin_of(tags)
        per_origin[origin] = per_origin.get(origin, 0) + 1
        if origin == ORIGIN_NAMES:
            pack = "names"
        elif origin == ORIGIN_ADMITTED:
            pack = next((p for p in packs_in_build if word in lists[p]), "unlisted")
        elif origin == ORIGIN_EXTRA:
            pack = "extra-input"
        else:
            pack = home
        bucket = per_pack.setdefault(pack, {})
        bucket[origin] = bucket.get(origin, 0) + 1
    return {
        "total": len(entry_tags),
        "per_origin": {k: per_origin[k] for k in sorted(per_origin)},
        "per_pack": {
            pack: {"total": sum(bucket.values()), "per_origin": {k: bucket[k] for k in sorted(bucket)}}
            for pack, bucket in per_pack.items()
        },
        "origin_meaning": {k: ORIGIN_MEANING[k] for k in sorted(per_origin)},
    }


# ---------------------------------------------------------------------------------------------
# Licence of the one file
# ---------------------------------------------------------------------------------------------


# The words by which tools/provenance/sync.py tells the question about the project's own part from the others.
OWN_PART_MARK = "its own part"


def recognition_record(recognition_packs: Sequence[str], packs: Mapping[str, Mapping[str, object]]) -> Dict[str, object]:
    """The recognition tail of the file, by pack: whose lists were compiled, the classes of their
    sources and the licences as the sources state them. Empty when the file has no tail."""
    if not recognition_packs:
        return {}
    sources = [
        source
        for pack in recognition_packs
        for source in (packs.get(pack, {}).get("recognition_words") or {}).get("sources", [])  # type: ignore[union-attr]
    ]
    return {
        "what_this_is": (
            "Single words the keyboard knows and never offers, stored in the same file without a weight. What "
            "was taken from each source is the fact that a word occurs in it. Sources per pack: "
            "packs.<pack>.recognition_words."
        ),
        "packs": list(recognition_packs),
        "source_classes": sorted({str(s.get("class", "")) for s in sources}),
        "licences_as_stated_by_the_sources": sorted({str(s.get("licence_as_stated", "")) for s in sources}),
    }


def licence_record(packs_in_build: Sequence[str], marks_from: Sequence[str], packs: Mapping[str, Mapping[str, object]]) -> Dict[str, object]:
    """What the licences of the packs mean for the file that holds their entries: facts and open questions."""
    ids: List[str] = []
    for pack in list(packs_in_build) + list(marks_from):
        ids.extend(split_expression(str(packs.get(pack, {}).get("licence_spdx", ""))))
    expression = join_expression(ids)
    unique = split_expression(expression)
    share_alike = [i for i in unique if i.startswith(SHARE_ALIKE_PREFIXES)]
    weak_copyleft = [i for i in unique if i.startswith(WEAK_COPYLEFT_PREFIXES)]
    share_alike_packs = [
        p for p in packs_in_build
        if any(i.startswith(SHARE_ALIKE_PREFIXES) for i in split_expression(str(packs.get(p, {}).get("licence_spdx", ""))))
    ]
    questions: List[str] = []
    if len(unique) > 1:
        questions.append(
            "One file (akshar_ne_v1.tsv, compiled to akshar_ne_v1.akd) holds entries and statistics that come from "
            "sources under several licences (" + ", ".join(unique) + "). The pack manifests state the licence of "
            "each source; none of them states a single licence for the combined file. Decision needed: the licence "
            "statement for the combined file."
        )
    if weak_copyleft:
        questions.append(
            "The file also holds what the project adds itself beyond its own word lists (those are Apache-2.0, as "
            "the pack manifest says): the choice of the admitted words and the weights computed from the corpus "
            "counts. Decision needed: under which licence the project offers " + OWN_PART_MARK + ", or that it "
            "claims none beyond the licences of the sources that part is derived from."
        )
    if share_alike_packs:
        questions.append(
            "Entries of the share-alike pack(s) " + ", ".join(share_alike_packs) + " are in the same file as the "
            "entries of the other packs. Owner policy: \"Do not assume that placing differently licensed resources "
            "in separate folders is sufficient if the resulting database combines them into a single derivative "
            "work.\" Decision needed before such a build is shipped: ship the share-alike pack as a separate file "
            "mixed at runtime, or accept the share-alike terms for the combined file."
        )
    return {
        "spdx_expression_of_the_parts": expression,
        "meaning_of_the_expression": (
            "The licence ids of every source group named by the packs this build read, joined by AND: each part "
            "keeps its own licence and attribution. It is a list of the parts, not a licence chosen for the whole."
        ),
        "one_file_holds": list(packs_in_build),
        "marks_computed_from": list(marks_from),
        "share_alike_ids": share_alike,
        "share_alike_packs_in_the_file": share_alike_packs,
        "weak_copyleft_ids": weak_copyleft,
        "decisions_for_the_owner": questions,
    }


# ---------------------------------------------------------------------------------------------
# Fingerprints
# ---------------------------------------------------------------------------------------------


def code_fingerprint(pipeline_dir: Path, repo_root: Path) -> Dict[str, str]:
    """sha256 of every module of the pipeline folder that is loaded when the record is written."""
    root = pipeline_dir.resolve()
    files: Dict[str, str] = {}
    for module in list(sys.modules.values()):
        name = getattr(module, "__file__", None)
        if not name:
            continue
        path = Path(name).resolve()
        if path.parent == root and path.suffix == ".py" and not path.name.startswith("test_"):
            files[repo_path(path, repo_root)] = sha256_file(path)
    return {key: files[key] for key in sorted(files)}


def kotlin_lists_fingerprint(kotlin_words: Mapping[str, Sequence[str]]) -> Dict[str, object]:
    """The words of the engine's lists as the build read them (a comment edit does not change it)."""
    lines = sorted(word + "\t" + ",".join(lists) for word, lists in kotlin_words.items())
    return {"words": len(lines), "sha256": sha256_text("\n".join(lines))}


def input_fingerprint(
    packs_read: Sequence[str],
    packs_dir: Path,
    repo_root: Path,
    hunspell: Mapping[str, str],
    own_files: Mapping[str, Path],
    kotlin_words: Mapping[str, Sequence[str]],
    extra: Mapping[str, Sequence[str]],
) -> Dict[str, object]:
    registry = {
        name: sha256_file(packs_dir / name)
        for name in ("corpora.json", "mixture.json")
        if (packs_dir / name).is_file()
    }
    packs: Dict[str, object] = {}
    for pack in packs_read:
        path = packs_dir / pack / PACK_FILE
        packs[pack] = {"file": repo_path(path, repo_root), "sha256": sha256_file(path)} if path.is_file() else None
    return {
        "hunspell": {key: hunspell[key] for key in sorted(hunspell)},
        "packs": packs,
        "pack_registry": registry,
        "own_files": {
            key: {"file": repo_path(path, repo_root), "sha256": sha256_file(path)}
            for key, path in sorted(own_files.items()) if path.is_file()
        },
        "kotlin_lists": kotlin_lists_fingerprint(kotlin_words),
        "extra_inputs": {key: list(values) for key, values in sorted(extra.items()) if values},
    }


# ---------------------------------------------------------------------------------------------
# The record
# ---------------------------------------------------------------------------------------------


def describe(
    *,
    configuration: str,
    packs_in_build: Sequence[str],
    names_pack_read: bool,
    packs_dir: Path,
    repo_root: Path,
    pipeline_dir: Path,
    entry_tags: Mapping[str, Sequence[str]],
    pairs: int,
    aliases: int,
    hunspell: Mapping[str, str],
    hunspell_source: Mapping[str, object],
    own_files: Mapping[str, Path],
    kotlin_words: Mapping[str, Sequence[str]],
    extra: Mapping[str, Sequence[str]],
    internal_statistics: bool,
    quarantined: Sequence[str],
    recognition_packs: Sequence[str] = (),
) -> Dict[str, object]:
    marks_from = ["names"] if names_pack_read and "names" not in packs_in_build else []
    read = list(packs_in_build) + marks_from
    registry_path = packs_dir / "corpora.json"
    known = sorted(json.loads(registry_path.read_text(encoding="utf-8")).get("packs", {})) if registry_path.is_file() else []
    packs: Dict[str, Dict[str, object]] = {}
    counts = count_entries(entry_tags, packs_in_build, packs_dir)
    per_pack = counts["per_pack"]  # type: ignore[index]
    for pack in sorted(set(known) | set(read)):
        record = pack_record(pack, packs_dir, repo_root)
        if pack in packs_in_build:
            record["role"] = "entries, weights and word pairs of this lexicon"
        elif pack in marks_from:
            record["role"] = "marks entries as names (tier and word-pair filter); adds no entry"
        else:
            record["role"] = "not read by this build"
        record["read_by_this_build"] = pack in read
        record["entries"] = per_pack.get(pack, {"total": 0, "per_origin": {}})  # type: ignore[union-attr]
        packs[pack] = record
    inputs = input_fingerprint(read, packs_dir, repo_root, hunspell, own_files, kotlin_words, extra)
    code = code_fingerprint(pipeline_dir, repo_root)
    stray = [pack for pack in recognition_packs if pack not in packs_in_build]
    if stray:
        raise SystemExit(f"recognition lists of packs that are not in this build: {stray}")
    record: Dict[str, object] = {
        "schema": SCHEMA,
        "what_this_is": (
            "The one record of what the shipped Nepali lexicon is made of. Notices, corpus manifests, F-Droid "
            "metadata, SBOM, wiki and website statements are written from it (tools/provenance/sync.py) and "
            "checked against it (tools/provenance/sync.py --check)."
        ),
        "configuration": configuration,
        "packs_in_this_build": list(packs_in_build),
        "packs_read_for_marks_only": marks_from,
        "internal_statistics_used": bool(internal_statistics),
        "entries": counts,
        "pairs": pairs,
        "aliases": aliases,
        "hunspell_vocabulary": {
            "title": hunspell_source.get("name", ""),
            "version": hunspell_source.get("version", ""),
            "licence_spdx": hunspell_source.get("license_spdx", ""),
            "attribution": hunspell_source.get("attribution", ""),
            "upstream_homepage": hunspell_source.get("upstream_homepage", ""),
            "pack": packs_in_build[0] if packs_in_build else "",
        },
        "packs": packs,
        "licence": licence_record(packs_in_build, marks_from, packs),
        "quarantined_and_not_read": {
            "files": list(quarantined),
            "note": (
                "Academy-derived word lists (third-party dump of the Pragya Nepali Brihat Shabdakosh). No licence "
                "was found for the data. Quarantined by the owner on 2026-12-24; not in the repository; no build "
                "step reads them. Releases made before that date contain them and were not changed."
            ),
        },
        "fingerprints": {
            "code": code,
            "code_digest": canonical_digest(code),
            "inputs": inputs,
            "inputs_digest": canonical_digest(inputs),
        },
    }
    recognition = recognition_record(recognition_packs, packs)
    if recognition:  # a file without a tail keeps the record it had
        record["recognition_words"] = recognition
    return record


def top_level_licence_fields(manifest: Mapping[str, object], hunspell_source: Mapping[str, object]) -> Dict[str, str]:
    """``license``, ``license_spdx``, ``license_boundary`` and ``attribution`` of PROVENANCE.json.

    They used to repeat the licence of the Hunspell dictionary alone. They now say what the pack
    manifests say about everything in the file. When no pack has a manifest (a test fixture) the
    Hunspell values stay, since nothing else is known.
    """
    licence = manifest["licence"]  # type: ignore[index]
    expression = str(licence["spdx_expression_of_the_parts"])  # type: ignore[index]
    if not expression:
        return {
            "license": str(hunspell_source.get("license", "")),
            "license_spdx": str(hunspell_source.get("license_spdx", "")),
            "license_boundary": str(hunspell_source.get("license_boundary", "")),
            "attribution": str(hunspell_source.get("attribution", "")),
        }
    packs: Mapping[str, Mapping[str, object]] = manifest["packs"]  # type: ignore[assignment]
    read = list(manifest["packs_in_this_build"]) + list(manifest["packs_read_for_marks_only"])  # type: ignore[arg-type]
    credits: List[str] = [str(hunspell_source.get("attribution", ""))]
    for pack in read:
        for source in packs[pack].get("sources", []):  # type: ignore[union-attr]
            text = str(source.get("attribution", ""))
            if text and text not in credits:
                credits.append(text)
    share_alike = list(licence["share_alike_packs_in_the_file"])  # type: ignore[index]
    boundary = (
        "Linguistic data, kept apart from the Apache-2.0 application code. The parts keep their own licences: "
        "the list above names them, it is not one licence chosen for the whole file. Sources, licences and "
        "attribution per pack: lexicon_manifest. "
        + (
            "This build holds entries of the share-alike pack(s) " + ", ".join(share_alike) + "."
            if share_alike else "No share-alike source (CC BY-SA, ODbL) is in this build."
        )
    )
    return {
        "license": expression,
        "license_spdx": expression,
        "license_boundary": boundary,
        "attribution": " | ".join(c for c in credits if c),
    }
