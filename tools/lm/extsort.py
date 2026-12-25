#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Fixed-width record files and an external (on disk) sort for n-gram counting.

A record is ``key`` (``key_len`` bytes, compared as bytes, so big-endian ids sort numerically)
followed by ``value_len`` bytes of payload. Only one chunk of records is in memory at a time.
"""

from __future__ import annotations

import heapq
import os
import struct
from pathlib import Path
from typing import BinaryIO, Dict, Iterable, Iterator, List, Tuple

READ_RECORDS = 1 << 15
COUNT = struct.Struct("<I")


def read_records(path: Path, record_len: int) -> Iterator[bytes]:
    """Yields the records of a file as ``bytes`` of ``record_len``."""
    block = record_len * READ_RECORDS
    with path.open("rb") as handle:
        while True:
            buffer = handle.read(block)
            if not buffer:
                return
            for start in range(0, len(buffer), record_len):
                yield buffer[start : start + record_len]


def read_counts(path: Path, key_len: int) -> Iterator[Tuple[bytes, int]]:
    """Yields ``(key, count)`` from a file of ``key`` + little-endian uint32 records."""
    unpack = struct.Struct("<%dsI" % key_len)
    block = unpack.size * READ_RECORDS
    with path.open("rb") as handle:
        while True:
            buffer = handle.read(block)
            if not buffer:
                return
            yield from unpack.iter_unpack(buffer)


class RecordWriter:
    """Buffered writer of records given as ``bytes``."""

    def __init__(self, path: Path) -> None:
        self.path = path
        self._handle: BinaryIO = path.open("wb")
        self._buffer: List[bytes] = []
        self.records = 0

    def write(self, record: bytes) -> None:
        self._buffer.append(record)
        if len(self._buffer) >= READ_RECORDS:
            self._flush()

    def _flush(self) -> None:
        self.records += len(self._buffer)
        self._handle.write(b"".join(self._buffer))
        self._buffer = []

    def close(self) -> None:
        self._flush()
        self._handle.close()


def write_counts(path: Path, items: Iterable[Tuple[bytes, int]], key_len: int) -> int:
    """Writes ``(key, count)`` pairs; counts above 2^32-1 are clamped. Returns the record count."""
    writer = RecordWriter(path)
    pack = COUNT.pack
    limit = 0xFFFFFFFF
    for key, count in items:
        writer.write(key + pack(count if count < limit else limit))
    writer.close()
    return writer.records


def merge_counts(streams: List[Iterator[Tuple[bytes, int]]]) -> Iterator[Tuple[bytes, int]]:
    """Merges sorted ``(key, count)`` streams, adding the counts of equal keys."""
    merged = streams[0] if len(streams) == 1 else heapq.merge(*streams)
    last = None
    total = 0
    for key, count in merged:
        if key == last:
            total += count
        else:
            if last is not None:
                yield last, total
            last = key
            total = count
    if last is not None:
        yield last, total


def truncate_counts(stream: Iterable[Tuple[bytes, int]], key_len: int) -> Iterator[Tuple[bytes, int]]:
    """Cuts every key to its first ``key_len`` bytes and adds the counts of keys that become equal."""
    last = None
    total = 0
    for key, count in stream:
        key = key[:key_len]
        if key == last:
            total += count
        else:
            if last is not None:
                yield last, total
            last = key
            total = count
    if last is not None:
        yield last, total


class CountSorter:
    """Counts keys and returns them sorted. Spills a sorted chunk to disk when it grows large."""

    def __init__(self, tmp_dir: Path, name: str, key_len: int, chunk_keys: int = 2_500_000) -> None:
        self.tmp_dir = tmp_dir
        self.name = name
        self.key_len = key_len
        self.chunk_keys = chunk_keys
        self.counts: Dict[bytes, int] = {}
        self.chunks: List[Path] = []
        tmp_dir.mkdir(parents=True, exist_ok=True)

    def add_all(self, keys: Iterable[bytes]) -> None:
        counts = self.counts
        get = counts.get
        for key in keys:
            counts[key] = get(key, 0) + 1
        if len(counts) >= self.chunk_keys:
            self.spill()

    def add_counted(self, key: bytes, count: int) -> None:
        counts = self.counts
        counts[key] = counts.get(key, 0) + count
        if len(counts) >= self.chunk_keys:
            self.spill()

    def spill(self) -> None:
        if not self.counts:
            return
        path = self.tmp_dir / ("%s.chunk%04d" % (self.name, len(self.chunks)))
        counts = self.counts
        write_counts(path, ((key, counts[key]) for key in sorted(counts)), self.key_len)
        self.chunks.append(path)
        self.counts = {}

    def sorted_counts(self) -> Iterator[Tuple[bytes, int]]:
        """The sorted, aggregated ``(key, count)`` pairs. Removes the chunk files when done."""
        if not self.chunks:
            counts = self.counts
            self.counts = {}
            for key in sorted(counts):
                yield key, counts[key]
            return
        self.spill()
        yield from merge_counts([read_counts(path, self.key_len) for path in self.chunks])
        for path in self.chunks:
            os.unlink(path)
        self.chunks = []


class RecordSorter:
    """Sorts records with unique keys. Spills sorted chunks to disk."""

    def __init__(self, tmp_dir: Path, name: str, record_len: int, chunk_records: int = 3_000_000) -> None:
        self.tmp_dir = tmp_dir
        self.name = name
        self.record_len = record_len
        self.chunk_records = chunk_records
        self.records: List[bytes] = []
        self.chunks: List[Path] = []
        self.total = 0
        tmp_dir.mkdir(parents=True, exist_ok=True)

    def add(self, record: bytes) -> None:
        self.records.append(record)
        if len(self.records) >= self.chunk_records:
            self.spill()

    def spill(self) -> None:
        if not self.records:
            return
        self.records.sort()
        path = self.tmp_dir / ("%s.chunk%04d" % (self.name, len(self.chunks)))
        with path.open("wb") as handle:
            for start in range(0, len(self.records), READ_RECORDS):
                handle.write(b"".join(self.records[start : start + READ_RECORDS]))
        self.total += len(self.records)
        self.chunks.append(path)
        self.records = []

    def sorted_records(self) -> Iterator[bytes]:
        if not self.chunks:
            self.records.sort()
            records = self.records
            self.records = []
            yield from records
            return
        self.spill()
        yield from heapq.merge(*[read_records(path, self.record_len) for path in self.chunks])
        for path in self.chunks:
            os.unlink(path)
        self.chunks = []
