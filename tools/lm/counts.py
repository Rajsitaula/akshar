#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Word types, per-source n-gram counts and vocabulary mapping for the Akshar language model.

Three id spaces are used:

* ``gid`` (count stage): 0 padding, 1 ``<s>``, 2 ``</s>``, 3 ``<num>``, 4 ``<foreign>``, then every
  word type of the type list in code point order, then one last id for words that are not in the
  type list. It does not depend on the vocabulary of a model, so the counts of a source are made
  once and reused for every vocabulary size.
* public id (the id in the model file and in the Kotlin API): 0 ``<unk>``, 1 ``<s>``, 2 ``</s>``,
  3 ``<num>``, 4 ``<foreign>``, then the vocabulary words in code point order.
* ``kid`` (keys of the estimator): public id + 1, with 0 for padding.

Per-source count files hold 4-gram windows twice, sorted by the words oldest first (``.fwd``)
and newest first (``.rev``). A sentence ``w1 .. wn`` is counted as the windows of
``pad pad pad <s> w1 .. wn </s> pad pad pad``, so cutting a ``.fwd`` key to its first ``k`` words
or a ``.rev`` key to its newest ``k`` words gives every ``k``-gram of the text, for any k up to 4.
"""

from __future__ import annotations

import collections
import heapq
import itertools
import os
import struct
from pathlib import Path
from typing import Dict, Iterable, Iterator, List, Optional, Sequence, Tuple

import extsort
import lmtext

MAX_ORDER = 4
GID_PAD = 0
GID_BOS = 1
GID_EOS = 2
GID_NUM = 3
GID_FOREIGN = 4
GID_FIRST_WORD = 5

ID_UNK = 0
ID_BOS = 1
ID_EOS = 2
ID_NUM = 3
ID_FOREIGN = 4
ID_FIRST_WORD = 5

KID_PAD = 0
KID_UNK = ID_UNK + 1
KID_BOS = ID_BOS + 1

_BE = struct.Struct(">I")


def be(value: int) -> bytes:
    return _BE.pack(value)


# --------------------------------------------------------------------------------------------
# Word types
# --------------------------------------------------------------------------------------------


class TypeList:
    """Every word type of a set of sources with its count per source and its written forms."""

    def __init__(self, sources: List[str]) -> None:
        self.sources = sources
        self.keys: List[str] = []
        self.surfaces: List[str] = []
        self.counts: List[List[int]] = []  # counts[i][source index]
        self.specials: Dict[str, List[int]] = {}

    def total(self, index: int, source_indices: Optional[Sequence[int]] = None) -> int:
        row = self.counts[index]
        if source_indices is None:
            return sum(row)
        return sum(row[i] for i in source_indices)

    def write(self, path: Path) -> None:
        with path.open("w", encoding="utf-8") as handle:
            handle.write("#sources\t" + "\t".join(self.sources) + "\n")
            for name, row in sorted(self.specials.items()):
                handle.write("#special\t%s\t%s\n" % (name, "\t".join(map(str, row))))
            for key, surface, row in zip(self.keys, self.surfaces, self.counts):
                handle.write("%s\t%s\t%s\n" % (key, surface, "\t".join(map(str, row))))

    @staticmethod
    def read(path: Path) -> "TypeList":
        with path.open(encoding="utf-8") as handle:
            header = handle.readline().rstrip("\n").split("\t")
            types = TypeList(header[1:])
            for line in handle:
                parts = line.rstrip("\n").split("\t")
                if parts[0] == "#special":
                    types.specials[parts[1]] = [int(x) for x in parts[2:]]
                    continue
                types.keys.append(parts[0])
                types.surfaces.append(parts[1])
                types.counts.append([int(x) for x in parts[2:]])
        return types


def collect_types(train_files: Dict[str, Path], min_total: int = 2) -> TypeList:
    """Counts the word types of the training slices. Types seen fewer than ``min_total`` times
    over all sources are left out (they can never enter a vocabulary)."""
    sources = sorted(train_files)
    per_key: Dict[str, List[int]] = {}
    surface_counts: Dict[str, Dict[str, int]] = {}
    specials: Dict[str, List[int]] = {name: [0] * len(sources) for name in lmtext.SPECIAL_TOKENS}
    for index, source in enumerate(sources):
        counter: collections.Counter = collections.Counter()
        sentences = 0
        with train_files[source].open(encoding="utf-8") as handle:
            for line in handle:
                counter.update(line.split())
                sentences += 1
        specials[lmtext.BOS][index] = sentences
        specials[lmtext.EOS][index] = sentences
        for surface, count in counter.items():
            if surface[0] == "<":
                if surface in specials:
                    specials[surface][index] += count
                continue
            key = lmtext.word_key(surface)
            row = per_key.get(key)
            if row is None:
                row = [0] * len(sources)
                per_key[key] = row
            row[index] += count
            if key != surface or key in surface_counts:
                surface_counts.setdefault(key, {})
                surface_counts[key][surface] = surface_counts[key].get(surface, 0) + count
        del counter
    types = TypeList(sources)
    types.specials = specials
    for key in sorted(per_key):
        row = per_key[key]
        total = sum(row)
        if total < min_total:
            continue
        surface = key
        variants = surface_counts.get(key)
        if variants:
            joiner_forms = {form: count for form, count in variants.items() if form != key}
            if joiner_forms:
                plain = total - sum(joiner_forms.values())
                best_surface, best_count = max(joiner_forms.items(), key=lambda item: (item[1], item[0]))
                # The joiner form wins a tie: it is the explicit spelling.
                surface = best_surface if best_count >= plain else key
        types.keys.append(key)
        types.surfaces.append(surface)
        types.counts.append(row)
    return types


# --------------------------------------------------------------------------------------------
# Per-source counts
# --------------------------------------------------------------------------------------------


def gid_table(types: TypeList) -> Dict[str, int]:
    table = {key: GID_FIRST_WORD + i for i, key in enumerate(types.keys)}
    table[lmtext.NUM] = GID_NUM
    table[lmtext.FOREIGN] = GID_FOREIGN
    return table


def count_source(
    train_file: Path,
    types: TypeList,
    out_fwd: Path,
    out_rev: Path,
    tmp_dir: Path,
    chunk_keys: int = 2_000_000,
) -> Dict[str, int]:
    """Writes the sorted 4-gram window counts of one training slice in both orders."""
    gids = gid_table(types)
    gid_unknown = GID_FIRST_WORD + len(types.keys)
    packed = [be(i) for i in range(gid_unknown + 1)]
    surface_gid: Dict[str, bytes] = {}
    head = [packed[GID_PAD]] * 3 + [packed[GID_BOS]]
    tail = [packed[GID_EOS]] + [packed[GID_PAD]] * 3
    unknown = packed[gid_unknown]
    counts: collections.Counter = collections.Counter()
    fwd_chunks: List[Path] = []
    rev_chunks: List[Path] = []
    tmp_dir.mkdir(parents=True, exist_ok=True)
    stem = out_fwd.name
    sentences = 0
    tokens = 0
    join = b"".join
    pack = extsort.COUNT.pack

    def spill() -> None:
        index = len(fwd_chunks)
        records = [key + pack(count) for key, count in counts.items()]
        records.sort()
        path = tmp_dir / ("%s.fwd%04d" % (stem, index))
        with path.open("wb") as handle:
            for start in range(0, len(records), extsort.READ_RECORDS):
                handle.write(join(records[start : start + extsort.READ_RECORDS]))
        fwd_chunks.append(path)
        records = [key[12:16] + key[8:12] + key[4:8] + key[0:4] + pack(count) for key, count in counts.items()]
        records.sort()
        path = tmp_dir / ("%s.rev%04d" % (stem, index))
        with path.open("wb") as handle:
            for start in range(0, len(records), extsort.READ_RECORDS):
                handle.write(join(records[start : start + extsort.READ_RECORDS]))
        rev_chunks.append(path)
        counts.clear()

    with train_file.open(encoding="utf-8") as handle:
        for line in handle:
            row = head[:]
            for token in line.split():
                packed_id = surface_gid.get(token)
                if packed_id is None:
                    gid = gids.get(lmtext.word_key(token))
                    packed_id = unknown if gid is None else packed[gid]
                    surface_gid[token] = packed_id
                row.append(packed_id)
            tokens += len(row) - 4
            sentences += 1
            row += tail
            counts.update(map(join, zip(row, row[1:], row[2:], row[3:])))
            if len(counts) >= chunk_keys:
                spill()
    if counts:
        spill()
    key_len = 4 * MAX_ORDER
    stats = {"sentences": sentences, "tokens": tokens}
    for chunks, out in ((fwd_chunks, out_fwd), (rev_chunks, out_rev)):
        streams = [extsort.read_counts(path, key_len) for path in chunks]
        records = extsort.write_counts(out, extsort.merge_counts(streams) if streams else iter(()), key_len)
        stats["windows_" + out.suffix.lstrip(".")] = records
        for path in chunks:
            os.unlink(path)
    return stats


# --------------------------------------------------------------------------------------------
# Document frequency
# --------------------------------------------------------------------------------------------


def read_documents(train_file: Path, docs_file: Path) -> Iterator[List[List[str]]]:
    """The training sentences (token lists) of one document after another. ``docs_file`` has one
    document number for every line of ``train_file``; the sentences of a document are adjacent."""
    current: Optional[str] = None
    group: List[List[str]] = []
    with train_file.open(encoding="utf-8") as text, docs_file.open(encoding="utf-8") as docs:
        for line in text:
            number = docs.readline().strip()
            if not number:
                raise ValueError("%s is shorter than %s" % (docs_file, train_file))
            if number != current:
                if group:
                    yield group
                group = []
                current = number
            group.append(line.split())
        if docs.readline().strip():
            raise ValueError("%s is longer than %s" % (docs_file, train_file))
    if group:
        yield group


def count_document_frequency(
    train_file: Path,
    docs_file: Path,
    types: TypeList,
    out_paths: Dict[int, Path],
    tmp_dir: Path,
    chunk_keys: int = 1_500_000,
) -> Dict[str, int]:
    """For every order k in ``out_paths``: the number of documents each k-gram occurs in, as a
    sorted count file with keys in count-stage ids.

    A k-gram is k adjacent tokens of ``<s> w1 .. wn </s>``, which is exactly the set of k-grams
    the estimator sees. A document counts once however often it repeats the k-gram. One pass over
    the text for every order keeps the memory at one sorter.
    """
    gids = gid_table(types)
    gid_unknown = GID_FIRST_WORD + len(types.keys)
    packed = [be(i) for i in range(gid_unknown + 1)]
    unknown = packed[gid_unknown]
    surface_gid: Dict[str, bytes] = {}
    join = b"".join
    stats: Dict[str, int] = {}
    for k in sorted(out_paths):
        sorter = extsort.CountSorter(tmp_dir, out_paths[k].name, 4 * k, chunk_keys)
        documents = 0
        for sentences in read_documents(train_file, docs_file):
            documents += 1
            seen = set()
            for tokens in sentences:
                row = [packed[GID_BOS]]
                for token in tokens:
                    packed_id = surface_gid.get(token)
                    if packed_id is None:
                        gid = gids.get(lmtext.word_key(token))
                        packed_id = unknown if gid is None else packed[gid]
                        surface_gid[token] = packed_id
                    row.append(packed_id)
                row.append(packed[GID_EOS])
                if k == 1:
                    seen.update(row)
                else:
                    seen.update(map(join, zip(*[row[i:] for i in range(k)])))
            sorter.add_all(seen)
        stats["documents"] = documents
        stats["df%d_ngrams" % k] = extsort.write_counts(out_paths[k], sorter.sorted_counts(), 4 * k)
    return stats


def count_group_frequency(
    train_file: Path,
    groups_file: Path,
    types: TypeList,
    out_paths: Dict[int, Path],
    tmp_dir: Path,
    chunk_keys: int = 1_500_000,
) -> Dict[str, int]:
    """For every order k in ``out_paths``: the number of groups each k-gram occurs in, in the
    format of ``count_document_frequency``.

    ``groups_file`` has one group label for every line of ``train_file``. A group is a set of
    documents that belong together, for example all the documents of one author; unlike the
    sentences of a document, the sentences of a group need not be adjacent. A k-gram that one
    author repeats in a hundred documents is in a hundred documents and in one group.
    """
    gids = gid_table(types)
    gid_unknown = GID_FIRST_WORD + len(types.keys)
    packed = [be(i) for i in range(gid_unknown + 1)]
    unknown = packed[gid_unknown]
    surface_gid: Dict[str, bytes] = {}
    join = b"".join
    stats: Dict[str, int] = {}
    labels: Dict[str, bytes] = {}
    for k in sorted(out_paths):
        width = 4 * k
        sorter = extsort.CountSorter(tmp_dir, out_paths[k].name, width + 4, chunk_keys)
        current: Optional[bytes] = None
        seen: set = set()
        with train_file.open(encoding="utf-8") as text, groups_file.open(encoding="utf-8") as groups:
            for line in text:
                label = groups.readline().strip()
                if not label:
                    raise ValueError("%s is shorter than %s" % (groups_file, train_file))
                group = labels.get(label)
                if group is None:
                    group = labels[label] = be(len(labels))
                if group != current or len(seen) >= chunk_keys:
                    # a long run of one group is written in parts: the sorter merges equal keys
                    if seen:
                        sorter.add_all(key + current for key in seen)  # type: ignore[operator]
                    seen = set()
                    current = group
                row = [packed[GID_BOS]]
                for token in line.split():
                    packed_id = surface_gid.get(token)
                    if packed_id is None:
                        gid = gids.get(lmtext.word_key(token))
                        packed_id = unknown if gid is None else packed[gid]
                        surface_gid[token] = packed_id
                    row.append(packed_id)
                row.append(packed[GID_EOS])
                if k == 1:
                    seen.update(row)
                else:
                    seen.update(map(join, zip(*[row[i:] for i in range(k)])))
            if groups.readline().strip():
                raise ValueError("%s is longer than %s" % (groups_file, train_file))
        if seen:
            sorter.add_all(key + current for key in seen)  # type: ignore[operator]
        in_groups = (
            (key, sum(1 for _ in pairs))
            for key, pairs in itertools.groupby(sorter.sorted_counts(), key=lambda item: item[0][:width])
        )
        stats["groups"] = len(labels)
        stats["gf%d_ngrams" % k] = extsort.write_counts(out_paths[k], in_groups, width)
    return stats


def read_word_document_frequency(paths: Sequence[Path], types: TypeList) -> Dict[str, int]:
    """Word key to the number of documents it occurs in, summed over the order-1 files ``paths``."""
    totals: Dict[str, int] = {}
    keys = types.keys
    for path in paths:
        for key, value in extsort.read_counts(path, 4):
            index = int.from_bytes(key, "big") - GID_FIRST_WORD
            if 0 <= index < len(keys):
                totals[keys[index]] = totals.get(keys[index], 0) + value
    return totals


# --------------------------------------------------------------------------------------------
# Vocabulary and mapping to model ids
# --------------------------------------------------------------------------------------------


class Vocabulary:
    """The words of one model. ``words[public id]`` is the model key, ``surfaces`` the written form."""

    def __init__(self, words: List[str], surfaces: List[str]) -> None:
        self.words = words
        self.surfaces = surfaces
        self.index = {word: i for i, word in enumerate(words)}

    def __len__(self) -> int:
        return len(self.words)

    def id_of(self, key: str) -> int:
        return self.index.get(key, ID_UNK)


def select_vocabulary(
    types: TypeList,
    size: int,
    sources: Optional[Sequence[str]] = None,
    min_count: int = 2,
    document_frequency: Optional[Dict[str, int]] = None,
    min_documents: int = 1,
    group_frequency: Optional[Dict[str, int]] = None,
    min_groups: int = 1,
    excluded: Iterable[str] = (),
) -> Vocabulary:
    """The ``size`` most frequent word types of ``sources`` (all when None), ties by code point
    order, at least ``min_count`` occurrences each and, when ``document_frequency`` is given, in
    at least ``min_documents`` documents, and the same for ``group_frequency`` and ``min_groups``
    (groups of documents). A word in ``excluded`` is never chosen. ``size`` counts words only, not
    the five special ids."""
    left_out = set(excluded)
    indices = None if sources is None else [types.sources.index(s) for s in sources]
    ranked = []
    for i in range(len(types.keys)):
        total = types.total(i, indices)
        if total >= min_count:
            if document_frequency is not None and document_frequency.get(types.keys[i], 0) < min_documents:
                continue
            if group_frequency is not None and group_frequency.get(types.keys[i], 0) < min_groups:
                continue
            if types.keys[i] in left_out:
                continue
            ranked.append((-total, types.keys[i], i))
    chosen = sorted(heapq.nsmallest(size, ranked), key=lambda item: item[1])
    words = list(lmtext.SPECIAL_TOKENS) + [item[1] for item in chosen]
    surfaces = list(lmtext.SPECIAL_TOKENS) + [types.surfaces[item[2]] for item in chosen]
    return Vocabulary(words, surfaces)


def kid_table(types: TypeList, vocabulary: Vocabulary) -> List[bytes]:
    """``table[gid]`` is the packed estimator key id of that count-stage id."""
    table = [be(KID_UNK)] * (GID_FIRST_WORD + len(types.keys) + 1)
    table[GID_PAD] = be(KID_PAD)
    table[GID_BOS] = be(ID_BOS + 1)
    table[GID_EOS] = be(ID_EOS + 1)
    table[GID_NUM] = be(ID_NUM + 1)
    table[GID_FOREIGN] = be(ID_FOREIGN + 1)
    index = vocabulary.index
    for i, key in enumerate(types.keys):
        public = index.get(key)
        if public is not None:
            table[GID_FIRST_WORD + i] = be(public + 1)
    return table


def map_counts(
    stream: Iterable[Tuple[bytes, int]], order: int, table: List[bytes], out_path: Path, tmp_dir: Path
) -> int:
    """Rewrites sorted count-stage keys (already cut to ``order`` words) in estimator key ids and
    writes them sorted to ``out_path``.

    The type list and the vocabulary are both in code point order, so keys made only of
    vocabulary words keep their order. Keys with an out-of-vocabulary word (it becomes
    ``<unk>``) are sorted separately and merged back in.
    """
    unpack = struct.Struct(">%dI" % order).unpack
    unknown = be(KID_UNK)
    key_len = 4 * order
    main_path = out_path.with_suffix(out_path.suffix + ".main")
    main = extsort.RecordWriter(main_path)
    side = extsort.CountSorter(tmp_dir, out_path.name + ".side", key_len)
    side_counts = side.counts
    pack = extsort.COUNT.pack
    join = b"".join
    for key, count in stream:
        parts = [table[g] for g in unpack(key)]
        if unknown in parts:
            mapped = join(parts)
            side_counts[mapped] = side_counts.get(mapped, 0) + count
            if len(side_counts) >= side.chunk_keys:
                side.spill()
                side_counts = side.counts
        else:
            main.write(join(parts) + pack(count))
    main.close()
    merged = heapq.merge(extsort.read_counts(main_path, key_len), side.sorted_counts())
    records = extsort.write_counts(out_path, merged, key_len)
    os.unlink(main_path)
    return records


def merged_source_counts(paths: List[Path], order: int) -> Iterator[Tuple[bytes, int]]:
    """The summed counts of several per-source files, cut to ``order`` words."""
    key_len = 4 * MAX_ORDER
    merged = extsort.merge_counts([extsort.read_counts(path, key_len) for path in paths])
    if order == MAX_ORDER:
        return merged
    return extsort.truncate_counts(merged, 4 * order)
