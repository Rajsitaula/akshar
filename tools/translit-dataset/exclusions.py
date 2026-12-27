#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Hard blocklist against evaluation leakage (section 14).

What is read, and how much of it:

- **Nepalipi and Aksharantar**: only the Romanized inputs. Their files hold the Devanagari answers
  next to them, so they are not parsed as JSON: one regular expression picks the Roman field out of
  the raw bytes and nothing else is decoded.
- **Akshar's independent evaluation set** and the repository's ``benchmarks/``: inputs and references.
- **Custom files**: one sentence per line, or JSONL with ``roman``/``unicode``/``text`` fields.

Nothing of it is kept as text. Sentences become sets of 64-bit hashes in memory, a hit is reported
only as a kind (``exact_roman``...), and the pipeline stores counts, never the blocked sentence.

``final-heldout`` is readable by the coordinator only. Runs by anyone else pass
``include_final_heldout=False``; the summary then says that the blocklist is incomplete, and exports
refuse to call the data leak-free.
"""

from __future__ import annotations

import array
import bisect
import json
import re
import zipfile
from collections import Counter, defaultdict
from pathlib import Path
from typing import Any, Dict, Iterable, Iterator, List, Optional, Sequence, Set

from schema import (
    REPO_ROOT,
    akshar_data_dir,
    roman_dedup_key,
    stable_hash64,
    unicode_dedup_key,
)

_NEPALIPI_ROMAN_RE = re.compile(rb'"roman"\s*:\s*"((?:[^"\\]|\\.)*)"')
_AKSHARANTAR_ROMAN_RE = re.compile(rb'"english word"\s*:\s*"((?:[^"\\]|\\.)*)"')

GRAM = 5
MIN_GRAMS = 8
# Overlap protects sentences. A single evaluation word may of course occur in other sentences.
MIN_OVERLAP_WORDS = 3
CONTAINMENT_LIMIT = 0.75
JACCARD_LIMIT = 0.60

_SKELETON_RULES = (
    ("chh", "c"), ("ch", "c"), ("x", "c"), ("sh", "s"), ("kh", "k"), ("gh", "g"), ("jh", "j"),
    ("th", "t"), ("dh", "d"), ("ph", "p"), ("bh", "b"), ("f", "p"), ("v", "b"), ("w", "b"),
    ("z", "j"), ("q", "k"), ("ee", "i"), ("oo", "u"),
)


def roman_skeleton(text: str) -> str:
    """One key for the many ways to type a sentence: aspiration, x/chh, a and spacing are dropped."""
    out = roman_dedup_key(text)
    for old, new in _SKELETON_RULES:
        out = out.replace(old, new)
    out = out.replace("a", "").replace(" ", "")
    return re.sub(r"(.)\1+", r"\1", out)


def _grams(text: str) -> Set[int]:
    return {stable_hash64(text[i : i + GRAM]) for i in range(max(0, len(text) - GRAM + 1))}


class _OverlapIndex:
    """Character n-gram overlap with a small set of protected sentences."""

    def __init__(self) -> None:
        self.sizes: List[int] = []
        self.postings: Dict[int, List[int]] = defaultdict(list)

    def add(self, key: str) -> None:
        grams = _grams(key)
        if len(grams) < MIN_GRAMS:
            return
        number = len(self.sizes)
        self.sizes.append(len(grams))
        for gram in grams:
            self.postings[gram].append(number)

    def hit(self, key: str) -> bool:
        grams = _grams(key)
        shared: Counter = Counter()
        for gram in grams:
            shared.update(self.postings.get(gram, ()))
        for number, common in shared.items():
            size = self.sizes[number]
            if common / size >= CONTAINMENT_LIMIT or common / (len(grams) + size - common) >= JACCARD_LIMIT:
                return True
        return False


class ExclusionIndex:
    def __init__(self) -> None:
        self._roman: Set[int] = set()
        self._unicode: Set[int] = set()
        self._bulk_roman = array.array("Q")
        self._roman_overlap = _OverlapIndex()
        self._unicode_overlap = _OverlapIndex()
        self.source_counts: Counter = Counter()
        self.final_heldout_loaded = False
        self.missing: List[str] = []

    # --- adding ---

    def add_roman(self, text: str, source: str) -> None:
        key = roman_dedup_key(text)
        if not key:
            return
        self._roman.add(stable_hash64(key))
        if len(key.split()) >= MIN_OVERLAP_WORDS:
            self._roman_overlap.add(roman_skeleton(text))
        self.source_counts[source] += 1

    def add_unicode(self, text: str, source: str) -> None:
        key = unicode_dedup_key(text)
        if not key:
            return
        self._unicode.add(stable_hash64(key))
        if len(key.split()) >= MIN_OVERLAP_WORDS:
            self._unicode_overlap.add(key.replace(" ", ""))
        self.source_counts[source] += 1

    def add_bulk_roman(self, hashes: Iterable[int], source: str) -> None:
        merged = array.array("Q", sorted(set(self._bulk_roman) | set(hashes)))
        self.source_counts[source] += len(merged) - len(self._bulk_roman)
        self._bulk_roman = merged

    # --- asking ---

    def _known_roman(self, text: str) -> bool:
        value = stable_hash64(roman_dedup_key(text))
        if value in self._roman:
            return True
        at = bisect.bisect_left(self._bulk_roman, value)
        return at < len(self._bulk_roman) and self._bulk_roman[at] == value

    def check(self, romans: Sequence[str], unicodes: Sequence[str]) -> Optional[str]:
        """The kind of leak, or ``None``. All variants and targets of a candidate are asked at once."""
        if any(self._known_roman(r) for r in romans):
            return "exact_roman"
        if any(stable_hash64(unicode_dedup_key(u)) in self._unicode for u in unicodes):
            return "exact_unicode"
        if any(self._roman_overlap.hit(roman_skeleton(r)) for r in romans):
            return "overlap_roman"
        if any(self._unicode_overlap.hit(unicode_dedup_key(u).replace(" ", "")) for u in unicodes):
            return "overlap_unicode"
        return None

    def summary(self) -> Dict[str, Any]:
        """Totals only: safe to put into reports and manifests."""
        return {
            "sources": dict(sorted(self.source_counts.items())),
            "final_heldout_loaded": self.final_heldout_loaded,
            "missing_sources": sorted(self.missing),
            "complete": self.final_heldout_loaded and not self.missing,
        }


# --- Loaders -----------------------------------------------------------------------------------


def _decode_json_string(raw: bytes) -> str:
    return json.loads(b'"' + raw + b'"')


def _strings(value: Any) -> Iterator[str]:
    if isinstance(value, str):
        yield value
    elif isinstance(value, dict):
        yield from _strings(value.get("text"))
    elif isinstance(value, list):
        for item in value:
            yield from _strings(item)


_ROMAN_KEYS = ("roman", "input", "roman_text")
_UNICODE_KEYS = (
    "reference_text", "references", "acceptable_sentence_references", "expected",
    "acceptable_alternatives", "unicode", "unicode_text", "text",
)


def _add_mixed(index: ExclusionIndex, text: str, source: str) -> None:
    if any("\u0900" <= c <= "\u097f" for c in text):
        index.add_unicode(text, source)
    else:
        index.add_roman(text, source)


def _load_jsonl(index: ExclusionIndex, path: Path, source: str) -> None:
    with path.open(encoding="utf-8-sig") as handle:
        for line in handle:
            if not line.strip():
                continue
            row = json.loads(line)
            for key in _ROMAN_KEYS + _UNICODE_KEYS:
                for text in _strings(row.get(key)):
                    _add_mixed(index, text, source)


def load_nepalipi(index: ExclusionIndex, folder: Path) -> bool:
    found = False
    for name in ("sentence-cases.json", "word-cases.json"):
        path = folder / name
        if path.is_file():
            found = True
            for match in _NEPALIPI_ROMAN_RE.finditer(path.read_bytes()):
                index.add_roman(_decode_json_string(match.group(1)), "nepalipi_roman_inputs")
    return found


def load_aksharantar(index: ExclusionIndex, archive: Path, cache_dir: Optional[Path] = None) -> bool:
    if not archive.is_file():
        return False
    stat = archive.stat()
    cache = cache_dir / f"aksharantar-roman-{stat.st_size}-{int(stat.st_mtime)}.u64" if cache_dir else None
    hashes = array.array("Q")
    if cache and cache.is_file():
        hashes.frombytes(cache.read_bytes())
    else:
        with zipfile.ZipFile(archive) as bundle:
            for info in bundle.infolist():
                if not info.filename.endswith((".json", ".jsonl")):
                    continue
                with bundle.open(info) as handle:
                    for line in handle:
                        match = _AKSHARANTAR_ROMAN_RE.search(line)
                        if match:
                            hashes.append(stable_hash64(roman_dedup_key(_decode_json_string(match.group(1)))))
        hashes = array.array("Q", sorted(set(hashes)))
        if cache:
            cache.parent.mkdir(parents=True, exist_ok=True)
            tmp = cache.with_suffix(".tmp")
            tmp.write_bytes(hashes.tobytes())
            tmp.replace(cache)
    index.add_bulk_roman(hashes, "aksharantar_roman_inputs")
    return True


def load_exclusions(
    *,
    akshar_data: Optional[Path] = None,
    repo_root: Path = REPO_ROOT,
    custom_files: Sequence[Path] = (),
    include_final_heldout: bool = True,
    include_aksharantar: bool = True,
    cache_dir: Optional[Path] = None,
) -> ExclusionIndex:
    data = akshar_data or akshar_data_dir()
    index = ExclusionIndex()

    if not load_nepalipi(index, data / "bench" / "external" / "nepalipi-benchmark" / "data"):
        index.missing.append("nepalipi")
    archive = data / "ling-data" / "raw" / "aksharantar-nep" / "nep.zip"
    if not include_aksharantar or not load_aksharantar(index, archive, cache_dir):
        index.missing.append("aksharantar")

    independent = data / "eval" / "translit-independent"
    for split in ("dev", "validation", "final-heldout"):
        if split == "final-heldout" and not include_final_heldout:
            index.missing.append("translit-independent/final-heldout (skipped)")
            continue
        files = [independent / split / name for name in ("words.jsonl", "sentences.jsonl")]
        try:
            present = [path for path in files if path.is_file()]
            for path in present:
                _load_jsonl(index, path, "akshar_translit_independent")
        except PermissionError:
            present = []
        if len(present) < len(files):
            index.missing.append(f"translit-independent/{split}")
        elif split == "final-heldout":
            index.final_heldout_loaded = True

    datasets = repo_root / "benchmarks" / "datasets"
    benchmark_files = sorted(datasets.rglob("*.jsonl")) if datasets.is_dir() else []
    if not benchmark_files:
        index.missing.append("repo_benchmarks")
    for path in benchmark_files:
        _load_jsonl(index, path, "akshar_repo_benchmarks")

    for path in custom_files:
        # A blocklist somebody asked for and that is not there must not pass silently.
        if path.suffix == ".jsonl":
            _load_jsonl(index, path, "custom")
        else:
            for line in path.read_text(encoding="utf-8-sig").splitlines():
                if line.strip() and not line.startswith("#"):
                    for text in line.split("\t"):
                        _add_mixed(index, text, "custom")
    return index
