#!/usr/bin/env python3
"""Packaging rules: what may be inside the app package, read from ``docs/ASSET_PROVENANCE.json``.

The record lists every asset the app ships (``bundled_asset_groups``). These rules turn that list
into an exclusion: whatever is not on it does not get packaged, and a data file is only on it with a
manifest that says it may be distributed. They are applied to the asset folders of the source tree
and to the files inside a built APK or AAB (``check_private_corpus.py``, default mode and
``--archives``).

``unexpected-asset``  an asset no group of the record declares
``forbidden-asset``   an asset matching ``forbidden_asset_globs``, or of a file type of raw exports
                      and dumps (``raw_export_file_globs``)
``raw-resource``      a file under ``res/raw`` of the source tree that ``raw_resource_files`` does
                      not name, or a raw resource of a forbidden type or of an export file type
``data-file``         a model, count or table file (``data_file_globs``) that is declared only by a
                      wildcard, whose group names no manifest or no distribution class that may ship
                      (``shippable_distribution_classes``), whose manifest declares a class that may
                      not ship, or whose bytes differ from the checksum its manifest states
``recorded-file``     a file whose checksum the record itself states (``model_record.files`` or
                      ``file_record`` of its group: the voice model, its tokenizer, its statistics,
                      its licence notice, the boundary rules; the transliteration model, its
                      vocabulary, its settings and its licence text; the reference answers of the
                      parity self-test of a debug build) and whose bytes
                      differ from it, or a tree or package that holds some files of such a group and
                      lacks another

A group that carries ``model_record`` or ``file_record`` needs no separate manifest: the record is
the manifest, and it must state a checksum for every model, count or table file of the group.

Patterns are Ant patterns, as Gradle reads them: ``*`` and ``?`` stay inside one path segment,
``**`` stands for any number of folders.

Python standard library only.
"""

from __future__ import annotations

import hashlib
import json
import re
from functools import lru_cache
from pathlib import Path
from typing import Callable, Dict, Iterable, List, NamedTuple, Optional, Sequence, Set, Tuple

RECORD_PATH = "docs/ASSET_PROVENANCE.json"

# Folders of the source tree whose files are packaged as assets, and as raw resources.
ASSET_DIR_RE = re.compile(r"^app/src/[^/]+/assets/(?P<rel>.+)$")
RAW_RESOURCE_DIR_RE = re.compile(r"^app/src/[^/]+/res/raw/(?P<rel>.+)$")
# The same two places inside an APK (``assets/``) and inside a module of an AAB (``base/assets/``).
ARCHIVE_ASSET_RE = re.compile(r"^(?:[^/]+/)?assets/(?P<rel>.+)$")
ARCHIVE_RAW_RESOURCE_RE = re.compile(r"^(?:[^/]+/)?res/raw/(?P<rel>.+)$")

# Written by the build tools into every package; not part of the record.
GENERATED_ASSETS: Tuple[str, ...] = ("dexopt/baseline.prof", "dexopt/baseline.profm")

DEFAULT_DATA_FILE_GLOBS: Tuple[str, ...] = (
    "**/*.akd", "**/*.aklm", "**/*.tsv", "**/*.tsv.gz", "**/*.onnx", "**/*.tflite", "**/*.bin",
    "**/*.arpa", "**/*.arpa.gz", "**/*.fst", "**/*.npy", "**/*.npz", "**/*.pt", "**/*.safetensors",
    "**/*.gguf", "**/*.sqlite", "**/*.sqlite3", "**/*.db", "**/*.counts", "**/*.counts.gz",
    "**/*.ngrams", "**/*.ngrams.gz",
)
DEFAULT_SHIPPABLE_CLASSES: Tuple[str, ...] = ("production", "pack")
_WILDCARD_RE = re.compile(r"[*?\[]")


class Problem(NamedTuple):
    rule: str
    detail: str


class Record(NamedTuple):
    groups: List[Dict[str, object]]
    declared: List[str]
    forbidden: List[str]
    export_types: List[str]
    data_globs: List[str]
    shippable: Set[str]
    raw_resources: Set[str]
    # Asset path -> (group id, sha256) for every file whose checksum the record itself states.
    recorded: Dict[str, List[Tuple[str, str]]]


@lru_cache(maxsize=4096)
def _ant_regex(pattern: str) -> "re.Pattern[str]":
    parts = pattern.strip("/").split("/")
    out: List[str] = []
    for index, part in enumerate(parts):
        last = index == len(parts) - 1
        if part == "**":
            out.append(".*" if last else "(?:[^/]+/)*")
            continue
        segment = "".join(
            "[^/]*" if ch == "*" else "[^/]" if ch == "?" else re.escape(ch) for ch in part
        )
        out.append(segment if last else segment + "/")
    return re.compile("^" + "".join(out) + "$")


def ant_match(pattern: str, path: str) -> bool:
    """True when the Ant pattern matches the whole relative path (forward slashes, case sensitive)."""
    return _ant_regex(pattern).match(path) is not None


def matches_any(path: str, patterns: Iterable[str]) -> bool:
    return any(ant_match(pattern, path) for pattern in patterns)


def recorded_files(group: Dict[str, object]) -> Dict[str, str]:
    """File name -> sha256 for the files a group of the record describes itself: ``model_record.files``
    (a list of ``{name, sha256}``) and ``file_record`` (one ``{name, sha256}``)."""
    entries: List[object] = []
    model_record = group.get("model_record")
    if isinstance(model_record, dict) and isinstance(model_record.get("files"), list):
        entries.extend(model_record["files"])
    entries.append(group.get("file_record"))
    return {
        str(entry["name"]): str(entry["sha256"]).lower()
        for entry in entries
        if isinstance(entry, dict) and entry.get("name") and entry.get("sha256")
    }


def describes_its_files(group: Dict[str, object]) -> bool:
    return isinstance(group.get("model_record"), dict) or isinstance(group.get("file_record"), dict)


def _exact_globs(group: Dict[str, object]) -> List[str]:
    return [str(g) for g in group.get("asset_globs", []) if not _WILDCARD_RE.search(str(g))]  # type: ignore[union-attr]


def record_from(data: Dict[str, object]) -> Record:
    groups = [g for g in data.get("bundled_asset_groups", []) if isinstance(g, dict)]  # type: ignore[union-attr]
    declared = [str(glob) for group in groups for glob in group.get("asset_globs", [])]  # type: ignore[union-attr]
    recorded: Dict[str, List[Tuple[str, str]]] = {}
    for group in groups:
        stated = recorded_files(group)
        for rel in _exact_globs(group):
            if rel.split("/")[-1] in stated:
                recorded.setdefault(rel, []).append((str(group.get("id", "?")), stated[rel.split("/")[-1]]))
    return Record(
        groups=groups,
        declared=declared,
        forbidden=[str(g) for g in data.get("forbidden_asset_globs", [])],  # type: ignore[union-attr]
        export_types=[str(g) for g in data.get("raw_export_file_globs", [])],  # type: ignore[union-attr]
        data_globs=[str(g) for g in data.get("data_file_globs", DEFAULT_DATA_FILE_GLOBS)],  # type: ignore[union-attr]
        shippable={str(c) for c in data.get("shippable_distribution_classes", DEFAULT_SHIPPABLE_CLASSES)},  # type: ignore[union-attr]
        raw_resources={str(n) for n in data.get("raw_resource_files", [])},  # type: ignore[union-attr]
        recorded=recorded,
    )


def load_record(repo_root: Path) -> Optional[Record]:
    path = repo_root / RECORD_PATH
    if not path.is_file():
        return None
    return record_from(json.loads(path.read_text(encoding="utf-8")))


def declared_classes(manifest: object) -> List[str]:
    """Every distribution class a manifest states, for itself or for a source it was built from.

    Known shapes: the record of a lexicon build (``lexicon_manifest`` with the packs of the build),
    a pack manifest (``source_class`` and a class per source), a model manifest (a class per source).
    """
    found: List[str] = []
    if not isinstance(manifest, dict):
        return found
    lexicon = manifest.get("lexicon_manifest")
    if isinstance(lexicon, dict):
        packs = lexicon.get("packs", {})
        for pack_id in lexicon.get("packs_in_this_build", []):
            pack = packs.get(pack_id, {}) if isinstance(packs, dict) else {}
            found.append(str(pack.get("source_class", "undeclared")))
        if lexicon.get("internal_statistics_used"):
            found.append("internal")
    for key in ("distribution_class", "source_class", "class"):
        if isinstance(manifest.get(key), str):
            found.append(manifest[key])  # type: ignore[arg-type]
    for key in ("sources", "word_evidence_sources", "vocabulary_sources"):
        for source in manifest.get(key, []) or []:
            if isinstance(source, dict) and isinstance(source.get("class"), str):
                found.append(source["class"])
    return found


def stated_checksum(manifest: object, file_name: str) -> Optional[str]:
    """The sha256 a manifest states for a file: ``outputs`` or ``files`` keyed by the file name,
    a ``files`` list of ``{file, sha256}`` entries (``PACK.json``), or a manifest that describes
    exactly that file (``file`` and ``sha256`` side by side)."""
    if not isinstance(manifest, dict):
        return None
    for key in ("outputs", "files"):
        table = manifest.get(key)
        if isinstance(table, dict):
            for name, entry in table.items():
                if str(name).split("/")[-1] == file_name and isinstance(entry, dict) and entry.get("sha256"):
                    return str(entry["sha256"]).lower()
        elif isinstance(table, list):
            for entry in table:
                if not isinstance(entry, dict) or not entry.get("sha256"):
                    continue
                entry_name = entry.get("file") or entry.get("name")
                if entry_name and str(entry_name).split("/")[-1] == file_name:
                    return str(entry["sha256"]).lower()
    if manifest.get("file") == file_name and manifest.get("sha256"):
        return str(manifest["sha256"]).lower()
    return None


def _groups_declaring_exactly(rel: str, record: Record) -> List[Dict[str, object]]:
    return [
        group for group in record.groups
        if any(glob == rel and not _WILDCARD_RE.search(glob) for glob in group.get("asset_globs", []))  # type: ignore[union-attr]
    ]


def check_data_file(
    rel: str,
    data: Optional[bytes],
    record: Record,
    read_repo_file: Callable[[str], Optional[bytes]],
) -> List[Problem]:
    """The ``data-file`` rule for one asset that matches ``data_file_globs``."""
    groups = _groups_declaring_exactly(rel, record)
    if not groups:
        return [Problem("data-file", "a model, count or table file needs its own entry in a group of the record")]
    problems: List[Problem] = []
    for group in groups:
        group_id = str(group.get("id", "?"))
        declared_class = group.get("distribution_class")
        if declared_class not in record.shippable:
            problems.append(Problem(
                "data-file",
                f"group {group_id}: no distribution class that may ship (distribution_class is {declared_class!r})",
            ))
        if describes_its_files(group):
            # The record is the manifest; the bytes are compared by the recorded-file rule.
            if rel.split("/")[-1] not in recorded_files(group):
                problems.append(Problem(
                    "data-file",
                    f"group {group_id}: its record (model_record or file_record) states no checksum for this file",
                ))
            continue
        manifest_path = group.get("manifest_file") or group.get("provenance_file")
        if not manifest_path:
            problems.append(Problem("data-file", f"group {group_id}: names no manifest (manifest_file or provenance_file)"))
            continue
        raw = read_repo_file(str(manifest_path))
        if raw is None:
            problems.append(Problem("data-file", f"group {group_id}: its manifest {manifest_path} is not in the tree"))
            continue
        if not str(manifest_path).endswith(".json"):
            continue
        try:
            manifest = json.loads(raw.decode("utf-8"))
        except (UnicodeDecodeError, ValueError):
            problems.append(Problem("data-file", f"group {group_id}: its manifest {manifest_path} is not valid JSON"))
            continue
        refused = sorted({c for c in declared_classes(manifest) if c not in record.shippable})
        if refused:
            problems.append(Problem(
                "data-file",
                f"group {group_id}: its manifest declares a class that may not ship ({', '.join(refused)})",
            ))
        expected = stated_checksum(manifest, rel.split("/")[-1])
        if expected and data is not None and hashlib.sha256(data).hexdigest() != expected:
            problems.append(Problem("data-file", f"group {group_id}: the file differs from the checksum in its manifest"))
    return problems


def needs_bytes(rel: str, record: Record) -> bool:
    """True when a rule compares the bytes of this asset with a stated checksum."""
    return rel in record.recorded or matches_any(rel, record.data_globs)


def check_recorded_file(rel: str, data: Optional[bytes], record: Record) -> List[Problem]:
    """The byte comparison of the ``recorded-file`` rule for one asset."""
    stated = record.recorded.get(rel, [])
    if not stated or data is None:
        return []
    actual = hashlib.sha256(data).hexdigest()
    return [
        Problem("recorded-file", f"group {group_id}: the file differs from the checksum the record states for it")
        for group_id, expected in stated
        if actual != expected
    ]


def check_complete(asset_rels: Iterable[str], record: Record) -> List[Tuple[str, Problem]]:
    """The other half of the ``recorded-file`` rule: where one file of a group that describes its files
    is present, every file the group records is present (a model never ships without its notice). A
    tree or package with none of the group's files, such as an edition without voice typing, is fine."""
    present = set(asset_rels)
    found: List[Tuple[str, Problem]] = []
    for group in record.groups:
        stated = recorded_files(group)
        mine = [rel for rel in _exact_globs(group) if rel.split("/")[-1] in stated]
        if not any(rel in present for rel in mine):
            continue
        for rel in mine:
            if rel not in present:
                found.append((rel, Problem(
                    "recorded-file",
                    f"group {group.get('id', '?')}: other files of the group are present, this one is missing",
                )))
    return found


def check_asset(
    rel: str,
    data: Optional[bytes],
    record: Record,
    read_repo_file: Callable[[str], Optional[bytes]],
) -> List[Problem]:
    """Every packaging rule for one asset path (relative to the asset folder)."""
    if rel in GENERATED_ASSETS:
        return []
    problems: List[Problem] = []
    if matches_any(rel, record.forbidden):
        problems.append(Problem("forbidden-asset", "matches a forbidden pattern of the record"))
    if matches_any(rel, record.export_types):
        problems.append(Problem("forbidden-asset", "file type of a raw export or dump"))
    if not matches_any(rel, record.declared):
        problems.append(Problem("unexpected-asset", "no group of the record declares this asset"))
    if matches_any(rel, record.data_globs):
        problems.extend(check_data_file(rel, data, record, read_repo_file))
    problems.extend(check_recorded_file(rel, data, record))
    return problems


def check_raw_resource(rel: str, record: Record, listed_only: bool) -> List[Problem]:
    """Raw resources: never a forbidden type; in the source tree also only the names of the record."""
    problems: List[Problem] = []
    if matches_any(rel, record.forbidden):
        problems.append(Problem("raw-resource", "matches a forbidden pattern of the record"))
    if rel not in record.raw_resources and matches_any(rel, record.export_types):
        problems.append(Problem("raw-resource", "file type of a raw export or dump"))
    if listed_only and rel not in record.raw_resources:
        problems.append(Problem("raw-resource", "not named in raw_resource_files of the record"))
    return problems


def check_tree(
    rel_paths: Sequence[str],
    record: Record,
    read_repo_file: Callable[[str], Optional[bytes]],
) -> List[Tuple[str, Problem]]:
    """The rules over the files of the source tree (paths relative to the repository root)."""
    found: List[Tuple[str, Problem]] = []
    assets: Set[str] = set()
    for path in rel_paths:
        asset = ASSET_DIR_RE.match(path)
        if asset:
            rel = asset.group("rel")
            assets.add(rel)
            data = read_repo_file(path) if needs_bytes(rel, record) else None
            found.extend((path, problem) for problem in check_asset(rel, data, record, read_repo_file))
            continue
        raw = RAW_RESOURCE_DIR_RE.match(path)
        if raw:
            found.extend((path, problem) for problem in check_raw_resource(raw.group("rel"), record, listed_only=True))
    found.extend((f"assets/{rel}", problem) for rel, problem in check_complete(assets, record))
    return found


def archive_asset(name: str) -> Optional[str]:
    """The asset path of a file inside an APK or AAB, or None when the file is not an asset."""
    asset = ARCHIVE_ASSET_RE.match(name)
    return asset.group("rel") if asset else None


def check_archive_entry(
    name: str,
    read_entry: Callable[[], bytes],
    record: Record,
    read_repo_file: Callable[[str], Optional[bytes]],
) -> List[Problem]:
    """The rules for one file inside an APK or AAB. Resource names may be shortened by the build, so
    raw resources are checked for forbidden types only; the list of names is checked in the tree."""
    asset = ARCHIVE_ASSET_RE.match(name)
    if asset:
        rel = asset.group("rel")
        data = read_entry() if needs_bytes(rel, record) else None
        return check_asset(rel, data, record, read_repo_file)
    raw = ARCHIVE_RAW_RESOURCE_RE.match(name)
    if raw:
        return check_raw_resource(raw.group("rel"), record, listed_only=False)
    return []
