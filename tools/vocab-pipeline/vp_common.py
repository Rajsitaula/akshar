#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Shared helpers of the vocabulary pipeline: paths, guarded file access, streaming sort and join.

Every stage streams. Tables are tab-separated text sorted by the word in code point order, which
is the order of ``LC_ALL=C sort`` on UTF-8 bytes and of Python string comparison, so files written
by ``sort`` and files written by Python can be merged without re-sorting.

Python standard library only.
"""

from __future__ import annotations

import gzip
import hashlib
import io
import json
import os
import subprocess
import sys
from pathlib import Path
from typing import Dict, IO, Iterable, Iterator, List, Optional, Sequence, Tuple

PIPELINE_VERSION = "1"

# Paths that no stage may open (owner rules: quarantined compilations, excluded sources, isolated
# social-media and access-pending sources, held-out benchmark text and the test split of any corpus).
FORBIDDEN_PARTS = ("quarantine", "_excluded", "excluded", "isolated", "access-pending", "v3_heldout")
FORBIDDEN_NAMES = ("test.txt", "test.txt.gz", "heldout.bin")

REGISTERS = (
    "news", "web", "encyclopedic", "literary", "legal", "government", "academic", "conversational",
    "technical", "names", "mixed",
)
# The registers of the evidence columns. REGISTERS stays the set the weight formula is built on.
DETAIL_REGISTERS = (
    "news", "web", "encyclopedic", "literary", "legal", "government", "academic", "conversational",
    "conversational-written-discussion", "conversational-scripted-instruction", "technical", "children",
    "names", "mixed",
)


class ForbiddenPath(Exception):
    """A stage tried to open data that the owner's rules exclude."""


def guard(path: os.PathLike) -> Path:
    """Returns ``path`` or raises when it lies in an excluded place."""
    p = Path(path)
    for part in p.parts:
        if part in FORBIDDEN_PARTS:
            raise ForbiddenPath(f"refusing to read {p}: '{part}' is excluded by the data policy")
    if p.name in FORBIDDEN_NAMES:
        raise ForbiddenPath(f"refusing to read {p}: test and held-out splits are never read")
    return p


def data_root(explicit: Optional[str] = None) -> Path:
    root = explicit or os.environ.get("AKSHAR_LING_DATA")
    if not root:
        raise SystemExit("set AKSHAR_LING_DATA (source env.sh) or pass --data-root")
    return Path(root)


def repo_root() -> Path:
    return Path(__file__).resolve().parents[2]


class Run:
    """Folders of one run. ``work`` holds intermediate tables, ``out`` the delivered files."""

    def __init__(self, root: Path, run_id: str) -> None:
        self.root = root
        self.id = run_id
        self.sources = root / "vocab" / "sources"
        self.generated = root / "vocab" / "generated"
        self.corpus = root / "corpus"
        self.base = root / "work" / "vocab-pipeline"
        self.cache = self.base / "cache"
        self.work = self.base / "runs" / run_id
        self.out = root / "vocab" / "consolidated" / run_id
        self.tmp = self.base / "tmp"

    def ensure(self) -> None:
        for d in (self.cache, self.work, self.out, self.tmp, self.work / "stats"):
            d.mkdir(parents=True, exist_ok=True)

    def stats_path(self, stage: str) -> Path:
        return self.work / "stats" / f"{stage}.json"

    def write_stats(self, stage: str, stats: Dict[str, object]) -> None:
        write_json(self.stats_path(stage), stats)

    def read_stats(self, stage: str) -> Dict[str, object]:
        p = self.stats_path(stage)
        return json.loads(p.read_text(encoding="utf-8")) if p.exists() else {}


def _base_file(run: Run) -> Optional[Dict[str, str]]:
    p = run.work / "base.json"
    return json.loads(p.read_text(encoding="utf-8")) if p.exists() else None


def base_of(run: Run) -> Optional[Dict[str, str]]:
    """{"base": run id, "add_source": source id} when this run adds one source to a finished run, else None."""
    d = _base_file(run)
    return d if d is not None and "add_source" in d else None


def recomputed_from(run: Run) -> Optional[Dict[str, str]]:
    """{"base": run id, "from": stage} when this run took the tables of the stages before ``from``
    from a finished run and computed the rest again, else None."""
    d = _base_file(run)
    return d if d is not None and "from" in d else None


def compared_base(run: Run) -> Optional[Dict[str, str]]:
    """The base of this run of either kind, else None."""
    return _base_file(run)


def lineage(run: Run) -> Tuple[str, Optional[str]]:
    """(the full run this run goes back to, the source added on the way or None).

    A run can be recomputed from a run that added a source to a run that was itself recomputed; the
    chain of ``base.json`` files says what its words and sources are."""
    added: Optional[str] = None
    current = run
    for _ in range(64):
        d = _base_file(current)
        if d is None:
            return current.id, added
        if "add_source" in d:
            if added is not None:
                raise RuntimeError(f"run {run.id} goes back to two added sources; compare it step by step")
            added = d["add_source"]
        current = Run(run.root, d["base"])
    raise RuntimeError(f"run {run.id}: the chain of base runs does not end")


def write_json(path: Path, value: object) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix(path.suffix + ".part")
    tmp.write_text(json.dumps(value, ensure_ascii=False, indent=1, sort_keys=True) + "\n", encoding="utf-8")
    tmp.replace(path)


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with open(guard(path), "rb") as f:
        for block in iter(lambda: f.read(1 << 20), b""):
            h.update(block)
    return h.hexdigest()


def stable_hash(text: str, salt: str = "") -> int:
    """A hash that does not change between Python runs (``hash()`` is salted per process)."""
    return int.from_bytes(hashlib.sha256((salt + "\x00" + text).encode("utf-8")).digest()[:8], "big")


# ---------------------------------------------------------------------------------------------
# Reading and writing
# ---------------------------------------------------------------------------------------------


class _ChildReader(io.TextIOWrapper):
    """Text of a child process's output; closing it also reaps the child."""

    def __init__(self, proc: subprocess.Popen) -> None:
        assert proc.stdout is not None
        super().__init__(proc.stdout, encoding="utf-8", newline="\n")
        self._proc = proc

    def close(self) -> None:
        if not self.closed:
            super().close()
            self._proc.wait()


def open_read(path: os.PathLike) -> IO[str]:
    """Text reader for a plain or gzip file; gzip is decompressed by a ``gzip`` child process."""
    p = guard(path)
    if p.suffix == ".gz":
        return _ChildReader(subprocess.Popen(["gzip", "-dc", str(p)], stdout=subprocess.PIPE, bufsize=1 << 20))
    return open(p, "r", encoding="utf-8", newline="\n")


class Writer:
    """Atomic text writer. A ``.gz`` name is compressed by ``gzip -n`` (no name, no time stamp)."""

    def __init__(self, path: Path) -> None:
        self.path = path
        self.part = path.with_name(path.name + ".part")
        path.parent.mkdir(parents=True, exist_ok=True)
        self._raw = open(self.part, "wb")
        self._proc: Optional[subprocess.Popen] = None
        if path.suffix == ".gz":
            self._proc = subprocess.Popen(["gzip", "-n", "-6", "-c"], stdin=subprocess.PIPE, stdout=self._raw)
            assert self._proc.stdin is not None
            self._text = io.TextIOWrapper(self._proc.stdin, encoding="utf-8", newline="\n", write_through=False)
        else:
            self._text = io.TextIOWrapper(self._raw, encoding="utf-8", newline="\n")
        self.rows = 0

    def write(self, line: str) -> None:
        self._text.write(line)

    def row(self, cols: Sequence[object]) -> None:
        self._text.write("\t".join(map(str, cols)))
        self._text.write("\n")
        self.rows += 1

    def close(self) -> None:
        self._text.flush()
        if self._proc is not None:
            self._text.close()
            if self._proc.wait() != 0:
                raise RuntimeError(f"gzip failed for {self.path}")
            self._raw.close()
        else:
            self._text.close()
        self.part.replace(self.path)

    def __enter__(self) -> "Writer":
        return self

    def __exit__(self, exc_type, exc, tb) -> None:
        if exc_type is None:
            self.close()
        else:
            try:
                self._raw.close()
            finally:
                if self.part.exists():
                    self.part.unlink()


def rows(path: os.PathLike, skip_header: bool = False) -> Iterator[List[str]]:
    """Rows of a tab-separated file; lines starting with ``#`` are comments."""
    with open_read(path) as f:
        first = True
        for line in f:
            if first:
                first = False
                if skip_header:
                    continue
            if line.startswith("#"):
                continue
            yield line.rstrip("\n").split("\t")


# ---------------------------------------------------------------------------------------------
# Sorting and joining
# ---------------------------------------------------------------------------------------------


def sort_env() -> Dict[str, str]:
    env = dict(os.environ)
    env["LC_ALL"] = "C"
    return env


def sort_cmd(tmp: Path, memory: str = "400M", keys: Sequence[str] = ("-k1,1",), extra: Sequence[str] = ()) -> List[str]:
    tmp.mkdir(parents=True, exist_ok=True)
    return ["sort", "-t", "\t", *keys, "-S", memory, "-T", str(tmp), *extra]


def sort_file(src: Path, dst: Path, tmp: Path, keys: Sequence[str] = ("-k1,1",), memory: str = "400M",
              unique: bool = False) -> None:
    """Sorts a tab-separated file by its key fields in byte order (stable)."""
    part = dst.with_name(dst.name + ".part")
    extra = ["-s"] + (["-u"] if unique else [])
    subprocess.run(sort_cmd(tmp, memory, keys, extra) + ["-o", str(part), str(src)], check=True, env=sort_env())
    part.replace(dst)


class SortSink:
    """Rows written here come back sorted by the first column from :meth:`sorted_rows`."""

    def __init__(self, tmp: Path, memory: str = "400M", keys: Sequence[str] = ("-k1,1",), stable: bool = True) -> None:
        self._proc = subprocess.Popen(
            sort_cmd(tmp, memory, keys, ["-s"] if stable else []), stdin=subprocess.PIPE, stdout=subprocess.PIPE,
            env=sort_env(),
            bufsize=1 << 20,
        )
        assert self._proc.stdin is not None and self._proc.stdout is not None
        self._in = io.TextIOWrapper(self._proc.stdin, encoding="utf-8", newline="\n")
        self._out = io.TextIOWrapper(self._proc.stdout, encoding="utf-8", newline="\n")

    def row(self, cols: Sequence[object]) -> None:
        self._in.write("\t".join(map(str, cols)))
        self._in.write("\n")

    def sorted_rows(self) -> Iterator[List[str]]:
        self._in.close()
        for line in self._out:
            yield line.rstrip("\n").split("\t")
        self._out.close()
        if self._proc.wait() != 0:
            raise RuntimeError("sort failed")


def merge_sorted(paths: Sequence[Path], tmp: Path) -> Iterator[List[str]]:
    """Rows of several files, each sorted by column 1, merged by ``sort -m`` in byte order."""
    if not paths:
        return
    cmd = ["sort", "-m", "-s", "-t", "\t", "-k1,1", "-T", str(tmp), f"--batch-size={max(16, len(paths) + 4)}"]
    proc = subprocess.Popen(cmd + [str(guard(p)) for p in paths], stdout=subprocess.PIPE, env=sort_env(), bufsize=1 << 20)
    assert proc.stdout is not None
    with io.TextIOWrapper(proc.stdout, encoding="utf-8", newline="\n") as out:
        for line in out:
            yield line.rstrip("\n").split("\t")
    if proc.wait() != 0:
        raise RuntimeError("sort -m failed")


def groups(sorted_rows: Iterable[List[str]], column: int = 0) -> Iterator[Tuple[str, List[List[str]]]]:
    """Consecutive rows with the same value in ``column``."""
    key: Optional[str] = None
    bucket: List[List[str]] = []
    for r in sorted_rows:
        if r[column] != key:
            if key is not None:
                yield key, bucket
            key, bucket = r[column], []
        bucket.append(r)
    if key is not None:
        yield key, bucket


class Side:
    """A table sorted by its first column, read in step with another sorted stream.

    ``get(word)`` must be called with words in ascending order; it returns the row of that word
    or ``None``. A table may hold several rows per word only if ``multi`` is set.
    """

    def __init__(self, path: Optional[os.PathLike], skip_header: bool = False) -> None:
        self._it: Iterator[List[str]] = iter(()) if path is None or not Path(path).exists() else rows(path, skip_header)
        self._cur: Optional[List[str]] = next(self._it, None)

    def get(self, word: str) -> Optional[List[str]]:
        cur = self._cur
        while cur is not None and cur[0] < word:
            cur = next(self._it, None)
        self._cur = cur
        if cur is not None and cur[0] == word:
            self._cur = next(self._it, None)
            return cur
        return None


def log(message: str) -> None:
    sys.stderr.write(message + "\n")
    sys.stderr.flush()


def wilson(successes: int, n: int, z: float = 1.959964) -> Tuple[float, float]:
    """The Wilson score interval of a proportion (95% by default)."""
    if n == 0:
        return (0.0, 1.0)
    p = successes / n
    denom = 1 + z * z / n
    centre = (p + z * z / (2 * n)) / denom
    half = z * ((p * (1 - p) / n + z * z / (4 * n * n)) ** 0.5) / denom
    return (max(0.0, centre - half), min(1.0, centre + half))


def git_commit() -> str:
    try:
        out = subprocess.run(["git", "-C", str(repo_root()), "rev-parse", "HEAD"], capture_output=True, text=True, check=True)
        return out.stdout.strip()
    except Exception:
        return "unknown"


def code_fingerprint() -> str:
    """Hash of the pipeline's own source files: a cached table is reused only for the same code."""
    h = hashlib.sha256()
    here = Path(__file__).resolve().parent
    for p in sorted(here.glob("vp_*.py")) + sorted(here.glob("*.json")):
        h.update(p.name.encode())
        h.update(p.read_bytes())
    return h.hexdigest()[:16]
