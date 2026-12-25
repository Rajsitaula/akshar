#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Counts words and adjacent word pairs in prepared open corpora; one compact table per corpus.

Input: one folder per corpus as written by ``prepare_open_corpora.py`` (``train.txt`` with one
tokenised sentence per line and ``train.docs`` with the number of sentences per document). Only
``train.txt`` is read; ``dev.txt`` and ``test.txt`` are for evaluation.

Output, in the folder of the pack the corpus belongs to (``sources/packs/<pack>/``, contract C5):

* ``unigrams/<corpus>.tsv.gz``  word, count, number of documents;
* ``bigrams/<corpus>.tsv.gz``   first word, second word, count;
* ``manifest.json``             per corpus: licence, source, attribution, hashes, tokens, types,
  the frequency spectrum, the fitted smoothing constant and the row rules that were applied.

One table per corpus and one folder per licence group: no file of a pack holds data computed from
another group, and a table can be dropped from the repository without touching the others. A
corpus of class ``internal`` (owner policy of 2026-12-24) is never written inside the repository:
its tables go to the folder given with ``--internal-dir``, or it is skipped.

Row rules. A row is kept or dropped by its count in that corpus alone, never by membership in any
word list, so a table cannot silently lose a word that a later lexicon wants (the fault of the
older Leipzig table, which was cut down to the lexicon of its day). The rules are the constants
below; a corpus may set its own minimum in ``corpora.json``.

Python standard library only. Large inputs are streamed; a corpus made of a few very large
documents is counted document by document with a merge on disk.
"""

from __future__ import annotations

import argparse
import array
import collections
import gzip
import hashlib
import heapq
import io
import json
import math
import sys
import tempfile
from pathlib import Path
from typing import Dict, Iterable, Iterator, List, Optional, Sequence, Tuple

_PIPELINE_DIR = Path(__file__).resolve().parent
if str(_PIPELINE_DIR) not in sys.path:
    sys.path.insert(0, str(_PIPELINE_DIR))

import orthography_repairs as ortho  # noqa: E402

PACKS_DIR = _PIPELINE_DIR / "sources" / "packs"
UNIGRAM_DIR = "unigrams"
BIGRAM_DIR = "bigrams"
MANIFEST_FILE = "manifest.json"
CORPORA_FILE = "corpora.json"
MANIFEST_SCHEMA = "akshar-corpus-tables-v2"

# A corpus below this size keeps every word and counts pairs exactly.
SMALL_CORPUS_TOKENS = 1_000_000
# Minimum count of a unigram row: every word in a small corpus; in a large one, two, which drops
# the words seen once (mostly typing slips, most of the table by size, almost no evidence).
UNIGRAM_MIN_SMALL = 1
UNIGRAM_MIN_LARGE = 2
# A corpus marked "aggregate counts only" (web text whose publisher does not own it) keeps a word
# only from this many occurrences, so that nothing rare and possibly personal is carried over.
UNIGRAM_MIN_AGGREGATE_ONLY = 5
# Minimum count of a pair: three, or three per ten million word tokens of the corpus if larger.
BIGRAM_MIN_COUNT = 3
BIGRAM_MIN_PER_TOKEN = 3e-7
# At most this many continuations are kept per first word, strongest first. The binary lexicon
# stores 16 per first word; twice that leaves room for the build filters.
BIGRAM_MAX_PER_HEAD = 32
SPECTRUM_MAX = 50
_SKETCH_BITS = 27
_PAIR_SHIFT = 22  # word ids below 2**22


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def is_class_token(token: str) -> bool:
    return token.startswith("<")


class TokenNormalizer:
    """Maps a corpus token to the lexicon's normal form, or to "" when it is not a countable word."""

    def __init__(self) -> None:
        self._cache: Dict[str, str] = {}

    def __call__(self, token: str) -> str:
        cached = self._cache.get(token)
        if cached is None:
            cached = ""
            if not is_class_token(token):
                form = ortho.lexicon_form(token)
                if ortho.is_valid_devanagari_word(form):
                    cached = form
            if len(self._cache) < 3_000_000:
                self._cache[token] = cached
        return cached


def iter_documents(train_path: Path, docs_path: Optional[Path]) -> Iterator[List[str]]:
    """Yields the sentences of each document. Without ``train.docs`` every sentence is a document."""
    with train_path.open("r", encoding="utf-8") as text:
        if docs_path is None or not docs_path.is_file():
            for line in text:
                yield [line]
            return
        with docs_path.open("r", encoding="utf-8") as docs:
            for raw in docs:
                size = int(raw)
                yield [text.readline() for _ in range(size)]


class CorpusCounts:
    """Unigram counts and document counts of one corpus."""

    def __init__(self) -> None:
        self.counts: Dict[str, int] = {}
        self.docs: Dict[str, int] = {}
        self.sentences = 0
        self.tokens = 0        # every token, class tokens included
        self.word_tokens = 0   # countable Devanagari words
        self.documents = 0

    def types(self) -> int:
        return len(self.counts)

    def spectrum(self) -> Dict[str, int]:
        spec = collections.Counter(c for c in self.counts.values() if c <= SPECTRUM_MAX)
        return {str(r): spec.get(r, 0) for r in range(1, SPECTRUM_MAX + 1)}


def count_documents(documents: Iterable[List[str]], normalizer: TokenNormalizer) -> CorpusCounts:
    """Counts in memory. Right for corpora with many small documents."""
    out = CorpusCounts()
    counts: collections.Counter = collections.Counter()
    docs: collections.Counter = collections.Counter()
    for sentences in documents:
        out.documents += 1
        in_doc: collections.Counter = collections.Counter()
        for line in sentences:
            tokens = line.split()
            out.sentences += 1
            out.tokens += len(tokens)
            for token in tokens:
                word = normalizer(token)
                if word:
                    in_doc[word] += 1
        out.word_tokens += sum(in_doc.values())
        counts.update(in_doc)
        docs.update(in_doc.keys())
    out.counts = dict(counts)
    out.docs = dict(docs)
    return out


def count_documents_on_disk(
    documents: Iterable[Iterable[str]], normalizer: TokenNormalizer, work_dir: Path
) -> CorpusCounts:
    """Counts each (large) document on its own, writes it sorted, then merges the files."""
    out = CorpusCounts()
    parts: List[Path] = []
    for sentences in documents:
        out.documents += 1
        in_doc: collections.Counter = collections.Counter()
        for line in sentences:
            tokens = line.split()
            out.sentences += 1
            out.tokens += len(tokens)
            for token in tokens:
                word = normalizer(token)
                if word:
                    in_doc[word] += 1
        out.word_tokens += sum(in_doc.values())
        part = work_dir / f"part{len(parts):04d}.tsv"
        with part.open("w", encoding="utf-8") as f:
            for word in sorted(in_doc):
                f.write(f"{word}\t{in_doc[word]}\n")
        parts.append(part)
        del in_doc

    def rows(path: Path) -> Iterator[Tuple[str, int]]:
        with path.open("r", encoding="utf-8") as f:
            for line in f:
                word, count = line.rstrip("\n").split("\t")
                yield word, int(count)

    counts: Dict[str, int] = {}
    docs: Dict[str, int] = {}
    current: Optional[str] = None
    total = 0
    seen = 0
    for word, count in heapq.merge(*(rows(p) for p in parts), key=lambda r: r[0]):
        if word != current:
            if current is not None:
                counts[current] = total
                docs[current] = seen
            current, total, seen = word, 0, 0
        total += count
        seen += 1
    if current is not None:
        counts[current] = total
        docs[current] = seen
    for part in parts:
        part.unlink()
    out.counts = counts
    out.docs = docs
    return out


# ---------------------------------------------------------------------------------------------
# Smoothing constant of one corpus
# ---------------------------------------------------------------------------------------------


def chao1_unseen_types(n1: int, n2: int) -> float:
    """Chao's lower bound on the number of word types a corpus did not show (n1 squared over 2 n2)."""
    if n1 <= 0:
        return 0.0
    if n2 <= 0:
        return n1 * (n1 - 1) / 2.0
    return n1 * n1 / (2.0 * n2)


def fit_lidstone(count_of_counts: Dict[int, int], vocabulary_size: float) -> float:
    """The additive constant that maximises the leave-one-out likelihood of the corpus.

    With counts c(w), N tokens and V word types (seen plus the estimate of unseen), the estimate
    p(w) = (c(w) + k) / (N + k V) is scored on each token with that token taken out:
    sum over r of n_r * r * ln((r - 1 + k) / (N - 1 + k V)). The maximum is found by golden-section
    search on ln k between 1e-6 and 10.
    """
    total = sum(r * n for r, n in count_of_counts.items())
    if total <= 1:
        return 1.0
    items = sorted(count_of_counts.items())

    def score(log_k: float) -> float:
        k = math.exp(log_k)
        denominator = math.log(total - 1 + k * vocabulary_size)
        return sum(n * r * (math.log(r - 1 + k) - denominator) for r, n in items)

    lo, hi = math.log(1e-6), math.log(10.0)
    ratio = (math.sqrt(5.0) - 1.0) / 2.0
    c = hi - ratio * (hi - lo)
    d = lo + ratio * (hi - lo)
    fc, fd = score(c), score(d)
    for _ in range(80):
        if fc < fd:
            lo, c, fc = c, d, fd
            d = lo + ratio * (hi - lo)
            fd = score(d)
        else:
            hi, d, fd = d, c, fc
            c = hi - ratio * (hi - lo)
            fc = score(c)
    return round(math.exp((lo + hi) / 2.0), 6)


# ---------------------------------------------------------------------------------------------
# Bigrams
# ---------------------------------------------------------------------------------------------


def bigram_min_count(word_tokens: int) -> int:
    return max(BIGRAM_MIN_COUNT, int(round(word_tokens * BIGRAM_MIN_PER_TOKEN)))


def _sentence_ids(line: str, normalizer: TokenNormalizer, ids: Dict[str, int]) -> List[int]:
    """Word ids of a sentence; -1 breaks adjacency (class token, invalid or infrequent word)."""
    out: List[int] = []
    for token in line.split():
        word = normalizer(token)
        out.append(ids.get(word, -1) if word else -1)
    return out


def count_bigrams(
    train_path: Path, counts: Dict[str, int], normalizer: TokenNormalizer, min_count: int, exact: bool
) -> Dict[Tuple[str, str], int]:
    """Counts of every adjacent pair of countable words that occurs at least ``min_count`` times.

    A small corpus is counted exactly in one pass. A large one takes two passes: the first fills a
    table of saturating one-byte counters addressed by a hash of the pair, the second counts
    exactly the pairs whose counter reached the threshold. A hash collision can only add a
    candidate, and candidates are filtered again by their exact count, so the result does not
    depend on the hash.
    """
    vocabulary = sorted(w for w, c in counts.items() if c >= min_count)
    if len(vocabulary) >= (1 << _PAIR_SHIFT):
        raise ValueError("vocabulary too large for the pair key")
    ids = {w: i for i, w in enumerate(vocabulary)}
    low = (1 << _PAIR_SHIFT) - 1
    exact_counts: Dict[int, int] = {}

    def pairs_of(line: str) -> Iterator[int]:
        prev = -1
        for cur in _sentence_ids(line, normalizer, ids):
            if prev >= 0 and cur >= 0:
                yield (prev << _PAIR_SHIFT) | cur
            prev = cur

    if exact:
        counter: collections.Counter = collections.Counter()
        with train_path.open("r", encoding="utf-8") as f:
            for line in f:
                counter.update(pairs_of(line))
        exact_counts = dict(counter)
    else:
        mask = (1 << _SKETCH_BITS) - 1
        sketch = bytearray(1 << _SKETCH_BITS)
        with train_path.open("r", encoding="utf-8") as f:
            for line in f:
                for key in pairs_of(line):
                    slot = (key * 0x9E3779B97F4A7C15 >> 20) & mask
                    if sketch[slot] < 255:
                        sketch[slot] += 1
        threshold = min(min_count, 255)
        with train_path.open("r", encoding="utf-8") as f:
            for line in f:
                for key in pairs_of(line):
                    if sketch[(key * 0x9E3779B97F4A7C15 >> 20) & mask] >= threshold:
                        exact_counts[key] = exact_counts.get(key, 0) + 1
        del sketch
    return {
        (vocabulary[key >> _PAIR_SHIFT], vocabulary[key & low]): count
        for key, count in exact_counts.items()
        if count >= min_count
    }


def cap_per_head(pairs: Dict[Tuple[str, str], int], limit: int = BIGRAM_MAX_PER_HEAD) -> Dict[Tuple[str, str], int]:
    by_head: Dict[str, List[Tuple[int, str]]] = {}
    for (w1, w2), count in pairs.items():
        by_head.setdefault(w1, []).append((-count, w2))
    kept: Dict[Tuple[str, str], int] = {}
    for w1, items in by_head.items():
        items.sort()
        for neg, w2 in items[:limit]:
            kept[(w1, w2)] = -neg
    return kept


# ---------------------------------------------------------------------------------------------
# Tables
# ---------------------------------------------------------------------------------------------


def _write_gzip_text(path: Path, lines: Iterable[str]) -> None:
    """Deterministic gzip: no file name, no time stamp."""
    raw = io.BytesIO()
    with gzip.GzipFile(filename="", fileobj=raw, mode="wb", compresslevel=9, mtime=0) as gz:
        for line in lines:
            gz.write(line.encode("utf-8"))
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(raw.getvalue())


def unigram_min_count(spec: Dict[str, object], word_tokens: int) -> int:
    if "unigram_min_count" in spec:
        return int(spec["unigram_min_count"])  # type: ignore[arg-type]
    if spec.get("aggregate_counts_only"):
        return UNIGRAM_MIN_AGGREGATE_ONLY
    return UNIGRAM_MIN_SMALL if word_tokens < SMALL_CORPUS_TOKENS else UNIGRAM_MIN_LARGE


def write_unigram_table(path: Path, corpus_id: str, counted: CorpusCounts, min_count: int) -> int:
    rows = 0

    def lines() -> Iterator[str]:
        nonlocal rows
        yield "# akshar-corpus-unigrams-v1\t" + corpus_id + "\n"
        yield "# word\tcount\tdocuments\n"
        for word in sorted(counted.counts):
            count = counted.counts[word]
            if count >= min_count:
                rows += 1
                yield f"{word}\t{count}\t{counted.docs.get(word, 0)}\n"

    _write_gzip_text(path, lines())
    return rows


def read_unigram_table(path: Path) -> Dict[str, Tuple[int, int]]:
    """word -> (count, documents)."""
    table: Dict[str, Tuple[int, int]] = {}
    with gzip.open(path, "rt", encoding="utf-8") as f:
        for line in f:
            if line.startswith("#"):
                continue
            word, count, docs = line.rstrip("\n").split("\t")
            table[word] = (int(count), int(docs))
    return table


def write_bigram_table(path: Path, corpus_id: str, pairs: Dict[Tuple[str, str], int]) -> int:
    def lines() -> Iterator[str]:
        yield "# akshar-corpus-bigrams-v1\t" + corpus_id + "\n"
        yield "# first word\tsecond word\tcount\n"
        for (w1, w2) in sorted(pairs):
            yield f"{w1}\t{w2}\t{pairs[(w1, w2)]}\n"

    _write_gzip_text(path, lines())
    return len(pairs)


def read_bigram_table(path: Path) -> Dict[Tuple[str, str], int]:
    pairs: Dict[Tuple[str, str], int] = {}
    with gzip.open(path, "rt", encoding="utf-8") as f:
        for line in f:
            if line.startswith("#"):
                continue
            w1, w2, count = line.rstrip("\n").split("\t")
            pairs[(w1, w2)] = int(count)
    return pairs


def load_corpora(path: Path = PACKS_DIR / CORPORA_FILE) -> List[Dict[str, object]]:
    return list(json.loads(path.read_text(encoding="utf-8"))["corpora"])


def load_manifest(path: Path) -> Dict[str, object]:
    """The manifest of one table folder; empty when the folder has none."""
    if not path.is_file():
        return {"schema": MANIFEST_SCHEMA, "corpora": {}}
    return json.loads(path.read_text(encoding="utf-8"))


def table_folder(spec: Dict[str, object], packs_dir: Path, internal_dir: Optional[Path]) -> Optional[Path]:
    """Where the tables of a corpus live: its pack folder, or the internal folder outside the
    repository. None when the corpus is internal and no internal folder was given."""
    if spec.get("class") == "internal":
        return internal_dir
    return packs_dir / str(spec["pack"])


def count_one_corpus(spec: Dict[str, object], folder: Path, out_dir: Path, normalizer: TokenNormalizer) -> Dict[str, object]:
    """Counts one prepared corpus, writes its two tables and returns its manifest entry."""
    cid = str(spec["id"])
    train = folder / "train.txt"
    docs = folder / "train.docs"
    if spec.get("doc_kind") == "slice":
        with tempfile.TemporaryDirectory(dir=str(out_dir)) as tmp:
            counted = count_documents_on_disk(iter_documents(train, docs), normalizer, Path(tmp))
    else:
        counted = count_documents(iter_documents(train, docs), normalizer)
    prep = json.loads((folder / "stats.json").read_text(encoding="utf-8")) if (folder / "stats.json").is_file() else {}
    count_of_counts = dict(collections.Counter(counted.counts.values()))
    n1, n2 = count_of_counts.get(1, 0), count_of_counts.get(2, 0)
    vocabulary_size = counted.types() + chao1_unseen_types(n1, n2)
    minimum = unigram_min_count(spec, counted.word_tokens)
    unigram_path = out_dir / UNIGRAM_DIR / (cid + ".tsv.gz")
    unigram_rows = write_unigram_table(unigram_path, cid, counted, minimum)
    pair_min = bigram_min_count(counted.word_tokens)
    pairs = count_bigrams(train, counted.counts, normalizer, pair_min, counted.word_tokens < SMALL_CORPUS_TOKENS)
    pair_types = len(pairs)
    bigram_path = out_dir / BIGRAM_DIR / (cid + ".tsv.gz")
    bigram_rows = write_bigram_table(bigram_path, cid, cap_per_head(pairs))
    entry: Dict[str, object] = {key: spec[key] for key in spec if key != "id"}
    entry.update({
        "raw_file": prep.get("raw_file"),
        "raw_sha256": prep.get("raw_sha256"),
        "train_sha256": sha256_file(train),
        "documents": counted.documents,
        "sentences": counted.sentences,
        "tokens": counted.tokens,
        "word_tokens": counted.word_tokens,
        "types": counted.types(),
        "dropped_benchmark_overlap": prep.get("dropped_benchmark_overlap"),
        "dropped_duplicate": prep.get("dropped_duplicate"),
        "spectrum": counted.spectrum(),
        "estimated_vocabulary": round(vocabulary_size, 1),
        "lidstone": fit_lidstone(count_of_counts, vocabulary_size),
        "unigram_min_count": minimum,
        "bigram_min_count": pair_min,
        "bigram_max_per_head": BIGRAM_MAX_PER_HEAD,
        "unigram_table": {"file": f"{UNIGRAM_DIR}/{cid}.tsv.gz", "rows": unigram_rows,
                          "sha256": sha256_file(unigram_path), "bytes": unigram_path.stat().st_size},
        "bigram_table": {"file": f"{BIGRAM_DIR}/{cid}.tsv.gz", "rows": bigram_rows, "pairs_before_cap": pair_types,
                         "sha256": sha256_file(bigram_path), "bytes": bigram_path.stat().st_size},
    })
    return entry


def build_tables(
    prepared_dir: Path,
    packs_dir: Path,
    corpora: Sequence[Dict[str, object]],
    only: Optional[Sequence[str]] = None,
    internal_dir: Optional[Path] = None,
) -> Dict[str, Dict[str, object]]:
    """Counts every listed corpus that is present and returns the manifests by folder.

    Entries of corpora not counted now are kept. An internal corpus is skipped unless
    ``internal_dir`` is given, and that folder may not lie inside ``packs_dir``.
    """
    if internal_dir is not None and packs_dir.resolve() in internal_dir.resolve().parents:
        raise ValueError("the folder for internal tables must be outside the pack folders")
    normalizer = TokenNormalizer()
    manifests: Dict[str, Dict[str, object]] = {}
    order = [str(c["id"]) for c in corpora]
    for spec in corpora:
        cid = str(spec["id"])
        folder = prepared_dir / cid
        out_dir = table_folder(spec, packs_dir, internal_dir)
        if out_dir is None or (only and cid not in only) or not (folder / "train.txt").is_file():
            continue
        out_dir.mkdir(parents=True, exist_ok=True)
        manifest = manifests.setdefault(str(out_dir), load_manifest(out_dir / MANIFEST_FILE))
        entry = count_one_corpus(spec, folder, out_dir, normalizer)
        manifest["corpora"][cid] = entry  # type: ignore[index]
        print(f"[counted] {cid}: {entry['word_tokens']:,} word tokens, {entry['types']:,} types, "
              f"{entry['unigram_table']['rows']:,} unigram rows, {entry['bigram_table']['rows']:,} pair rows", flush=True)  # type: ignore[index]
    for out, manifest in manifests.items():
        entries = manifest["corpora"]
        manifest["schema"] = MANIFEST_SCHEMA
        manifest["corpora"] = {cid: entries[cid] for cid in order if cid in entries}  # type: ignore[index]
        Path(out, MANIFEST_FILE).write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    return manifests


def parse_args(argv: Optional[Sequence[str]] = None) -> argparse.Namespace:
    p = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    p.add_argument("--prepared-dir", type=Path, required=True, help="Output folder of prepare_open_corpora.py.")
    p.add_argument("--packs-dir", type=Path, default=PACKS_DIR, help="Folder that holds one folder per pack.")
    p.add_argument("--corpora", type=Path, default=PACKS_DIR / CORPORA_FILE)
    p.add_argument(
        "--internal-dir", type=Path, default=None,
        help="Folder outside the repository for tables of internal-class corpora; without it they are skipped.",
    )
    p.add_argument("only", nargs="*", help="Corpus ids to count; default: every prepared corpus.")
    return p.parse_args(argv)


def main(argv: Optional[Sequence[str]] = None) -> int:
    args = parse_args(argv)
    build_tables(args.prepared_dir, args.packs_dir, load_corpora(args.corpora), args.only or None, args.internal_dir)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
