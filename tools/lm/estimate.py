#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""N-gram estimation: interpolated (modified) Kneser-Ney and absolute discounting, count
cut-offs, backoff renormalisation and entropy pruning.

Input is two sorted count files in estimator key ids (see ``counts.py``): the ``order``-gram
windows newest word first (``rev``) and oldest word first (``fwd``). The work is done in three
streaming steps, none of which holds more than one context group in memory:

1. ``rev`` pass: for every k < order, the raw count and the adjusted count (number of distinct
   words seen before it) of every k-gram, sent to an on-disk sort by context;
2. context pass, highest order first: for every context the sum of the counts of its words and
   how many of them were seen once, twice, more often; the discounted probability of every
   n-gram that passes the count cut-off or is the context of a kept longer n-gram;
3. assembly, lowest order first: the kept n-grams become sorted arrays (a trie), their
   probabilities are interpolated with the lower order and every backoff weight is set so that
   the distribution of its context sums to one.

The result is an ``NgramModel`` held in ``array`` objects (about 30 bytes an n-gram).
"""

from __future__ import annotations

import itertools
import math
import os
import struct
from array import array
from bisect import bisect_left
from pathlib import Path
from typing import Callable, Dict, Iterable, Iterator, List, Optional, Sequence, Tuple

import extsort
from counts import ID_BOS, ID_EOS, ID_UNK, KID_BOS, KID_PAD, be

SMOOTHINGS = ("mkn", "kn", "abs")
_ADJ_RAW = struct.Struct("<II")
_KEPT = struct.Struct("<dI")
_GAMMA = struct.Struct("<d")
MIN_PROB = 1e-30
TINY = 1e-12


class Discounts:
    """Discounts of one order for counts 1, 2 and 3 or more."""

    def __init__(self, d1: float, d2: float, d3: float) -> None:
        self.d1 = d1
        self.d2 = d2
        self.d3 = d3

    def of(self, count: int) -> float:
        if count == 1:
            return self.d1
        if count == 2:
            return self.d2
        return self.d3

    def as_list(self) -> List[float]:
        return [self.d1, self.d2, self.d3]


def discounts_from(count_of_counts: Sequence[int], smoothing: str) -> Discounts:
    """``count_of_counts[c]`` is the number of n-grams with (adjusted) count c, for c in 1..4."""
    n1, n2, n3, n4 = (count_of_counts[i] for i in (1, 2, 3, 4))
    if n1 == 0 or n2 == 0:
        return Discounts(0.5, 0.75, 0.9) if smoothing == "mkn" else Discounts(0.5, 0.5, 0.5)
    y = n1 / (n1 + 2.0 * n2)
    if smoothing != "mkn" or n3 == 0 or n4 == 0:
        return Discounts(y, y, y)
    d1 = 1.0 - 2.0 * y * n2 / n1
    d2 = 2.0 - 3.0 * y * n3 / n2
    d3 = 3.0 - 4.0 * y * n4 / n3
    d1 = min(max(d1, 0.05), 0.98)
    d2 = min(max(d2, d1), 1.98)
    d3 = min(max(d3, d2), 2.98)
    return Discounts(d1, d2, d3)


# --------------------------------------------------------------------------------------------
# Step 1: raw and adjusted counts of the lower orders
# --------------------------------------------------------------------------------------------


def rev_pass(
    stream: Iterable[Tuple[bytes, int]],
    order: int,
    adjusted: bool,
    sorters: List[Optional[extsort.RecordSorter]],
) -> List[List[int]]:
    """Reads ``order``-gram windows newest word first. For each k < order adds one record
    ``key oldest first + (count used for estimation, raw count)`` to ``sorters[k]``.

    Returns ``count_of_counts[k][c]`` for k in 1..order and c in 1..4.
    """
    pad = be(KID_PAD)
    bos = be(KID_BOS)
    pack = _ADJ_RAW.pack
    n = order
    current: List[Optional[bytes]] = [None] * n
    raw = [0] * n
    distinct = [0] * n
    count_of_counts = [[0] * 5 for _ in range(n + 1)]
    last = 4 * (n - 1)

    def flush(level: int) -> None:
        group = current[level]
        if group is None:
            return
        oldest = group[-4:]
        if oldest == pad:
            return
        value = raw[level] if (oldest == bos or not adjusted) else distinct[level]
        if value <= 4:
            count_of_counts[level][value] += 1
        forward = b"".join([group[i : i + 4] for i in range(4 * level - 4, -1, -4)])
        sorters[level].add(forward + pack(value, raw[level]))  # type: ignore[union-attr]

    for key, count in stream:
        if key[:4] == pad:
            continue
        level = 1
        while level < n and key[: 4 * level] == current[level]:
            level += 1
        for j in range(level, n):
            flush(j)
            current[j] = key[: 4 * j]
            raw[j] = 0
            distinct[j] = 0
        for j in range(level if level > 1 else 2, n):
            if key[4 * j - 4 : 4 * j] != pad:
                distinct[j - 1] += 1
        if key[last:] != pad:
            if n > 1:
                distinct[n - 1] += 1
            if count <= 4:
                count_of_counts[n][count] += 1
        for j in range(1, n):
            raw[j] += count
    for j in range(1, n):
        flush(j)
    return count_of_counts


# --------------------------------------------------------------------------------------------
# Step 2: discounted probabilities by context
# --------------------------------------------------------------------------------------------


def _fwd_records(stream: Iterable[Tuple[bytes, int]]) -> Iterator[Tuple[bytes, int, int]]:
    pad = be(KID_PAD)
    for key, count in stream:
        if key[:4] == pad or key[-4:] == pad:
            continue
        yield key, count, count


def _sorted_records(records: Iterable[bytes], key_len: int) -> Iterator[Tuple[bytes, int, int]]:
    unpack = _ADJ_RAW.unpack_from
    for record in records:
        value, raw = unpack(record, key_len)
        yield record[:key_len], value, raw


class _Floor:
    """A sorted ``(key, number)`` stream read alongside sorted keys: is the number of a key at
    least ``minimum``? A key the stream does not have has the number 0."""

    def __init__(self, stream: Iterator[Tuple[bytes, int]], minimum: int) -> None:
        self.stream = stream
        self.minimum = minimum
        self.item = next(stream, None)

    def reached(self, key: bytes) -> bool:
        item = self.item
        while item is not None and item[0] < key:
            item = next(self.stream, None)
        self.item = item
        return item is not None and item[0] == key and item[1] >= self.minimum


def context_pass(
    records: Iterable[Tuple[bytes, int, int]],
    k: int,
    discounts: Discounts,
    cutoff: int,
    forced: Optional[Iterator[bytes]],
    kept_path: Path,
    ctx_path: Path,
    min_raw: int = 1,
    documents: Optional[Iterator[Tuple[bytes, int]]] = None,
    min_documents: int = 1,
    banned: Optional[Callable[[bytes], bool]] = None,
    groups: Optional[Iterator[Tuple[bytes, int]]] = None,
    min_groups: int = 1,
) -> int:
    """Order k >= 2. Writes the kept n-grams (``key + discounted probability + raw count``) and
    one record per context that keeps at least one word (``context + gamma``).

    ``forced`` yields, in sorted order, the k-grams that are contexts of kept longer n-grams.

    An n-gram is kept by its own right only if its count reaches ``cutoff``, it was seen
    ``min_raw`` times, ``documents`` (sorted ``(key, number of documents)``) gives it at least
    ``min_documents``, ``groups`` (the same for groups of documents, such as authors) at least
    ``min_groups``, and ``banned`` does not reject it. A rejected n-gram still takes part in
    the totals of its context, so its probability goes to the backoff, as with a count cut-off.
    """
    kept = extsort.RecordWriter(kept_path)
    contexts = extsort.RecordWriter(ctx_path)
    pack_kept = _KEPT.pack
    pack_gamma = _GAMMA.pack
    d1, d2, d3 = discounts.d1, discounts.d2, discounts.d3
    forced_key = next(forced, None) if forced is not None else None
    floors: List[_Floor] = []
    if documents is not None and min_documents > 1:
        floors.append(_Floor(documents, min_documents))
    if groups is not None and min_groups > 1:
        floors.append(_Floor(groups, min_groups))
    ctx_len = 4 * (k - 1)
    for context, group_iter in itertools.groupby(records, key=lambda item: item[0][:ctx_len]):
        group = list(group_iter)
        total = 0
        n1 = n2 = n3 = 0
        for _, value, _ in group:
            total += value
            if value == 1:
                n1 += 1
            elif value == 2:
                n2 += 1
            else:
                n3 += 1
        gamma = (d1 * n1 + d2 * n2 + d3 * n3) / total
        any_kept = False
        for key, value, raw in group:
            is_forced = False
            if forced_key is not None:
                while forced_key is not None and forced_key < key:
                    forced_key = next(forced, None)  # type: ignore[arg-type]
                is_forced = forced_key == key
            passes = value >= cutoff and raw >= min_raw
            for floor in floors:
                passes = passes and floor.reached(key)
            if passes and banned is not None and banned(key):
                passes = False
            if passes or is_forced:
                discount = d1 if value == 1 else d2 if value == 2 else d3
                kept.write(key + pack_kept((value - discount) / total, raw))
                any_kept = True
        if any_kept:
            contexts.write(context + pack_gamma(gamma))
    kept.close()
    contexts.close()
    return kept.records


# --------------------------------------------------------------------------------------------
# The in-memory model
# --------------------------------------------------------------------------------------------


class NgramModel:
    """A backoff n-gram model as a trie in sorted arrays. Index 0 of every list is unused.

    ``probs[1][w]`` is P(w); ``probs[k][i]`` the probability of the i-th k-gram given its
    context; ``words[k][i]`` its last word; ``begins[k][i] .. begins[k][i + 1]`` the range of its
    children in order k + 1; ``bows[k][i]`` its backoff weight. Probabilities are plain values,
    not logarithms. ``lower[k][i]`` is the probability the lower order gave the same word when
    the model was built (used by pruning), ``raws[k][i]`` the raw count.
    """

    def __init__(self, order: int, vocab_size: int) -> None:
        self.order = order
        self.vocab_size = vocab_size
        self.words: List[array] = [array("I") for _ in range(order + 1)]
        self.probs: List[array] = [array("d") for _ in range(order + 1)]
        self.bows: List[array] = [array("d") for _ in range(order + 1)]
        self.begins: List[array] = [array("I") for _ in range(order + 1)]
        self.raws: List[array] = [array("I") for _ in range(order + 1)]
        self.lower: List[array] = [array("d") for _ in range(order + 1)]
        self.total_tokens = 0
        self.info: Dict[str, object] = {}

    def count(self, k: int) -> int:
        return len(self.probs[k])

    def counts(self) -> List[int]:
        return [self.count(k) for k in range(1, self.order + 1)]

    def find_child(self, k: int, parent: int, word: int) -> int:
        """Index in order k of ``word`` under entry ``parent`` of order k - 1, or -1."""
        begins = self.begins[k - 1]
        low = begins[parent]
        high = begins[parent + 1]
        if low == high:
            return -1
        index = bisect_left(self.words[k], word, low, high)
        if index < high and self.words[k][index] == word:
            return index
        return -1

    def find_node(self, ids: Sequence[int]) -> int:
        """Index of the n-gram ``ids`` (oldest first) in order ``len(ids)``, or -1."""
        node = ids[0]
        for k in range(2, len(ids) + 1):
            node = self.find_child(k, node, ids[k - 1])
            if node < 0:
                return -1
        return node

    def suffix_nodes(self, context: Sequence[int]) -> List[int]:
        """``nodes[s]`` is the entry of ``context[s:]`` (or -1) for every s."""
        return [self.find_node(context[start:]) for start in range(len(context))]

    def prob_from(self, nodes: Sequence[int], word: int) -> float:
        """P(word | context) given ``suffix_nodes(context)``."""
        backoff = 1.0
        size = len(nodes)
        for start in range(size):
            node = nodes[start]
            if node < 0:
                continue
            k = size - start + 1
            if k <= self.order:
                entry = self.find_child(k, node, word)
                if entry >= 0:
                    return backoff * self.probs[k][entry]
                backoff *= self.bows[k - 1][node]
        return backoff * self.probs[1][word]

    def prob(self, context: Sequence[int], word: int) -> float:
        """P(word | context); ``context`` is oldest first and at most ``order - 1`` long."""
        if len(context) >= self.order:
            context = context[len(context) - self.order + 1 :]
        return self.prob_from(self.suffix_nodes(context), word)

    def contexts(self, k: int) -> Iterator[Tuple[List[int], int]]:
        """Every entry of order k with its words (oldest first) and its index."""
        if k == 1:
            for word in range(self.vocab_size):
                yield [word], word
            return
        for ids, parent in self.contexts(k - 1):
            begins = self.begins[k - 1]
            words = self.words[k]
            for index in range(begins[parent], begins[parent + 1]):
                yield ids + [words[index]], index


def _unigrams(
    model: NgramModel, records: Iterable[Tuple[bytes, int, int]], discounts: Discounts
) -> None:
    size = model.vocab_size
    values = [0] * size
    raws = [0] * size
    for key, value, raw in records:
        public = int.from_bytes(key, "big") - 1
        if public < 0:
            continue
        values[public] = value
        raws[public] = raw
    values[ID_BOS] = 0
    total = sum(values)
    n1 = sum(1 for v in values if v == 1)
    n2 = sum(1 for v in values if v == 2)
    n3 = sum(1 for v in values if v >= 3)
    gamma = (discounts.d1 * n1 + discounts.d2 * n2 + discounts.d3 * n3) / total
    # Words never seen (and unseen <unk>) share what the seen words do not use.
    uniform = 1.0 / (size - 1)
    probs = array("d", bytes(8 * size))
    for word in range(size):
        value = values[word]
        if word == ID_BOS:
            probs[word] = 0.0
        elif value == 0:
            probs[word] = gamma * uniform
        else:
            probs[word] = (value - discounts.of(value)) / total + gamma * uniform
    model.probs[1] = probs
    model.raws[1] = array("I", raws)
    model.bows[1] = array("d", [1.0]) * size
    model.total_tokens = sum(raws) - raws[ID_BOS]


def _assemble_order(model: NgramModel, k: int, kept_path: Path, ctx_path: Path, parent_keys: Iterator[bytes]) -> None:
    ctx_len = 4 * (k - 1)
    key_len = 4 * k
    record_len = key_len + _KEPT.size
    unpack_kept = _KEPT.unpack_from
    unpack_ids = struct.Struct(">%dI" % (k - 1)).unpack
    gammas = extsort.read_records(ctx_path, ctx_len + _GAMMA.size)
    words = array("I")
    probs = array("d")
    raws = array("I")
    lower = array("d")
    begins = array("I")
    parent_bows = model.bows[k - 1]
    parent = -1
    children = 0
    records = extsort.read_records(kept_path, record_len)
    for context, group in itertools.groupby(records, key=lambda record: record[:ctx_len]):
        while True:
            parent += 1
            begins.append(children)
            if next(parent_keys) == context:
                break
        gamma_record = next(gammas)
        if gamma_record[:ctx_len] != context:
            raise ValueError("context records out of step at order %d" % k)
        gamma = _GAMMA.unpack_from(gamma_record, ctx_len)[0]
        ids = [kid - 1 for kid in unpack_ids(context)]
        nodes = model.suffix_nodes(ids[1:])
        sum_prob = 0.0
        sum_lower = 0.0
        for record in group:
            word = int.from_bytes(record[ctx_len:key_len], "big") - 1
            discounted, raw = unpack_kept(record, key_len)
            below = model.prob_from(nodes, word)
            prob = discounted + gamma * below
            words.append(word)
            probs.append(prob)
            raws.append(raw)
            lower.append(below)
            sum_prob += prob
            sum_lower += below
            children += 1
        parent_bows[parent] = max(1.0 - sum_prob, TINY) / max(1.0 - sum_lower, TINY)
    total_parents = model.count(k - 1)
    while len(begins) < total_parents + 1:
        begins.append(children)
    model.words[k] = words
    model.probs[k] = probs
    model.raws[k] = raws
    model.lower[k] = lower
    model.begins[k - 1] = begins
    if k < model.order:
        model.bows[k] = array("d", [1.0]) * len(probs)
    else:
        model.bows[k] = array("d")


def estimate(
    fwd_path: Path,
    rev_path: Path,
    order: int,
    vocab_size: int,
    work_dir: Path,
    smoothing: str = "mkn",
    cutoffs: Sequence[int] = (1, 2, 2, 2),
    keep_work: bool = False,
    min_counts: Sequence[int] = (),
    document_paths: Optional[Dict[int, Path]] = None,
    min_documents: Sequence[int] = (),
    banned: Optional[Callable[[bytes], bool]] = None,
    group_paths: Optional[Dict[int, Path]] = None,
    min_groups: Sequence[int] = (),
) -> NgramModel:
    """Builds a model of ``order`` from sorted window counts. ``cutoffs[k - 1]`` is the smallest
    (adjusted) count an order-k n-gram needs to be stored; unigrams are always stored.

    The other limits protect the text the counts came from. ``min_counts[k - 1]`` is the smallest
    number of occurrences, ``min_documents[k - 1]`` the smallest number of documents
    (``document_paths[k]``: sorted document frequencies in estimator key ids), ``min_groups[k - 1]``
    the smallest number of groups of documents, for example authors (``group_paths[k]``, the same
    format) and ``banned`` a test on the key that rejects an n-gram outright. Limits must not get smaller as the order
    grows: a shorter n-gram that is kept only because a longer one needs it as its context then
    satisfies its own limits as well.
    """
    if smoothing not in SMOOTHINGS:
        raise ValueError("unknown smoothing: " + smoothing)
    for name, limits in (("min_counts", min_counts), ("min_documents", min_documents), ("min_groups", min_groups)):
        values = list(limits[1:order])
        if values != sorted(values):
            raise ValueError("%s must not decrease with the order: %s" % (name, list(limits)))
    work_dir.mkdir(parents=True, exist_ok=True)
    key_len = 4 * order
    sorters: List[Optional[extsort.RecordSorter]] = [None] * order
    for k in range(1, order):
        sorters[k] = extsort.RecordSorter(work_dir, "adj%d" % k, 4 * k + _ADJ_RAW.size)
    count_of_counts = rev_pass(extsort.read_counts(rev_path, key_len), order, smoothing != "abs", sorters)
    discounts = [Discounts(0, 0, 0)] + [discounts_from(count_of_counts[k], smoothing) for k in range(1, order + 1)]

    kept_paths = [work_dir / ("kept%d" % k) for k in range(order + 1)]
    ctx_paths = [work_dir / ("ctx%d" % k) for k in range(order + 1)]
    unigram_records: List[Tuple[bytes, int, int]] = []
    for k in range(order, 0, -1):
        if k == order:
            records: Iterable[Tuple[bytes, int, int]] = _fwd_records(extsort.read_counts(fwd_path, key_len))
        else:
            records = _sorted_records(sorters[k].sorted_records(), 4 * k)  # type: ignore[union-attr]
        if k == 1:
            unigram_records = list(records)
            continue
        forced = None
        if k < order:
            forced = (record[: 4 * k] for record in extsort.read_records(ctx_paths[k + 1], 4 * k + _GAMMA.size))
        documents = None
        if document_paths and k in document_paths and len(min_documents) >= k and min_documents[k - 1] > 1:
            documents = extsort.read_counts(document_paths[k], 4 * k)
        in_groups = None
        if group_paths and k in group_paths and len(min_groups) >= k and min_groups[k - 1] > 1:
            in_groups = extsort.read_counts(group_paths[k], 4 * k)
        context_pass(
            records, k, discounts[k], cutoffs[k - 1], forced, kept_paths[k], ctx_paths[k],
            min_raw=min_counts[k - 1] if len(min_counts) >= k else 1,
            documents=documents,
            min_documents=min_documents[k - 1] if len(min_documents) >= k else 1,
            banned=banned,
            groups=in_groups,
            min_groups=min_groups[k - 1] if len(min_groups) >= k else 1,
        )

    model = NgramModel(order, vocab_size)
    _unigrams(model, unigram_records, discounts[1])
    for k in range(2, order + 1):
        if k == 2:
            parent_keys: Iterator[bytes] = (be(word + 1) for word in range(vocab_size))
        else:
            parent_len = 4 * (k - 1)
            parent_keys = (r[:parent_len] for r in extsort.read_records(kept_paths[k - 1], parent_len + _KEPT.size))
        _assemble_order(model, k, kept_paths[k], ctx_paths[k], parent_keys)
    if not keep_work:
        for k in range(2, order + 1):
            os.unlink(kept_paths[k])
            os.unlink(ctx_paths[k])
    model.info = {
        "smoothing": smoothing,
        "cutoffs": list(cutoffs[:order]),
        "min_counts": list(min_counts[:order]),
        "min_documents": list(min_documents[:order]),
        "min_groups": list(min_groups[:order]),
        "discounts": [discounts[k].as_list() for k in range(1, order + 1)],
        "count_of_counts": [count_of_counts[k][1:] for k in range(1, order + 1)],
        "ngrams_before_pruning": model.counts(),
    }
    return model


# --------------------------------------------------------------------------------------------
# Pruning and renormalisation
# --------------------------------------------------------------------------------------------


def renormalize(model: NgramModel) -> None:
    """Sets every backoff weight so that its context sums to one, lowest order first."""
    for k in range(2, model.order + 1):
        begins = model.begins[k - 1]
        words = model.words[k]
        probs = model.probs[k]
        bows = model.bows[k - 1]
        for ids, parent in model.contexts(k - 1):
            low = begins[parent]
            high = begins[parent + 1]
            if low == high:
                bows[parent] = 1.0
                continue
            nodes = model.suffix_nodes(ids[1:])
            sum_prob = 0.0
            sum_lower = 0.0
            for index in range(low, high):
                sum_prob += probs[index]
                sum_lower += model.prob_from(nodes, words[index])
            bows[parent] = max(1.0 - sum_prob, TINY) / max(1.0 - sum_lower, TINY)


def entropy_prune(model: NgramModel, threshold: float) -> NgramModel:
    """Stolcke (1998) relative-entropy pruning with the history probability taken from the raw
    count of the history. An n-gram that is the context of a kept longer n-gram is never removed.
    Returns a new model; ``model`` is not changed."""
    pruned = NgramModel(model.order, model.vocab_size)
    pruned.total_tokens = model.total_tokens
    pruned.info = dict(model.info)
    pruned.probs[1] = array("d", model.probs[1])
    pruned.raws[1] = array("I", model.raws[1])
    pruned.bows[1] = array("d", model.bows[1])
    total = float(model.total_tokens)
    log = math.log
    # keep[k][i] for the entries of order k of the original model
    keep_flags: Dict[int, bytearray] = {}
    for k in range(model.order, 1, -1):
        begins = model.begins[k - 1]
        probs = model.probs[k]
        lower = model.lower[k]
        parent_raws = model.raws[k - 1]
        own_begins = model.begins[k] if k < model.order else None
        upper_keep = keep_flags.get(k + 1)
        keep = bytearray(len(probs))
        for parent in range(model.count(k - 1)):
            low = begins[parent]
            high = begins[parent + 1]
            if low == high:
                continue
            numerator = max(1.0 - sum(probs[low:high]), TINY)
            denominator = max(1.0 - sum(lower[low:high]), TINY)
            log_bow = log(numerator / denominator)
            history = parent_raws[parent] / total
            for index in range(low, high):
                if own_begins is not None and upper_keep is not None:
                    a = own_begins[index]
                    b = own_begins[index + 1]
                    if a != b and upper_keep.find(1, a, b) >= 0:
                        keep[index] = 1
                        continue
                p = probs[index]
                q = lower[index]
                if p <= 0.0 or q <= 0.0:
                    keep[index] = 1
                    continue
                log_new_bow = log((numerator + p) / (denominator + q))
                delta = -history * (p * (log(q) + log_new_bow - log(p)) + numerator * (log_new_bow - log_bow))
                if delta >= threshold:
                    keep[index] = 1
        keep_flags[k] = keep
    for k in range(2, model.order + 1):
        keep = keep_flags[k]
        words = array("I")
        probs = array("d")
        raws = array("I")
        lower = array("d")
        old_words = model.words[k]
        old_probs = model.probs[k]
        old_raws = model.raws[k]
        old_lower = model.lower[k]
        # new index of every old entry (prefix sums), needed to rebuild the child ranges
        new_index = array("I", bytes(4 * (len(keep) + 1)))
        position = 0
        for index in range(len(keep)):
            new_index[index] = position
            if keep[index]:
                words.append(old_words[index])
                probs.append(old_probs[index])
                raws.append(old_raws[index])
                lower.append(old_lower[index])
                position += 1
        new_index[len(keep)] = position
        pruned.words[k] = words
        pruned.probs[k] = probs
        pruned.raws[k] = raws
        pruned.lower[k] = lower
        pruned.bows[k] = array("d", [1.0]) * len(probs) if k < model.order else array("d")
        # child ranges of the kept entries of order k - 1
        old_begins = model.begins[k - 1]
        parent_keep = keep_flags.get(k - 1)
        begins = array("I")
        for parent in range(model.count(k - 1)):
            if parent_keep is None or parent_keep[parent]:
                begins.append(new_index[old_begins[parent]])
        begins.append(position)
        pruned.begins[k - 1] = begins
    renormalize(pruned)
    pruned.info["entropy_prune_threshold"] = threshold
    pruned.info["ngrams"] = pruned.counts()
    return pruned


# --------------------------------------------------------------------------------------------
# Scoring text
# --------------------------------------------------------------------------------------------


def sentence_log_probs(model: NgramModel, ids: Sequence[int]) -> List[float]:
    """Natural-log probability of every word of a sentence and of its end."""
    out: List[float] = []
    context: List[int] = [ID_BOS]
    limit = model.order - 1
    for word in list(ids) + [ID_EOS]:
        p = model.prob(context[-limit:] if limit else [], word)
        out.append(math.log(p if p > MIN_PROB else MIN_PROB))
        context.append(word)
    return out


def perplexity(model: NgramModel, sentences: Iterable[Sequence[int]]) -> Dict[str, float]:
    """Perplexity over all words and sentence ends; out-of-vocabulary words count as ``<unk>``."""
    total = 0.0
    events = 0
    unknown = 0
    words = 0
    known_total = 0.0
    known_events = 0
    for ids in sentences:
        scores = sentence_log_probs(model, ids)
        total += sum(scores)
        events += len(scores)
        words += len(ids)
        for word, score in zip(ids, scores):
            if word == ID_UNK:
                unknown += 1
            else:
                known_total += score
                known_events += 1
        known_total += scores[-1]
        known_events += 1
    return {
        "perplexity": math.exp(-total / events) if events else float("nan"),
        "perplexity_known_words": math.exp(-known_total / known_events) if known_events else float("nan"),
        "oov_rate": unknown / words if words else 0.0,
        "words": words,
        "events": events,
    }
