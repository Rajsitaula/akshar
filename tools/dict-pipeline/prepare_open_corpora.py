#!/usr/bin/env python3
"""Prepares openly licensed raw text into tokenised train/dev/test slices with document boundaries.

This is the step before ``corpus_counts.py``. It never writes into the repository and never ships a
sentence: the slices stay in a work directory, and only aggregate counts are committed later.

The text handling is the language-model tool's (``tools/lm/lmtext.py`` and ``tools/lm/corpus.py``):
the same normalisation as the shipped engine, the same sentence split, the same train/dev/test
split (blake2b of the token keys, 2 % dev, 2 % test) and the same benchmark screen (a sentence that
shares 8 consecutive tokens with any benchmark reference is dropped). What this script adds is the
document each training sentence came from (``train.docs``), which the dispersion measures need, and
a low-memory duplicate filter for very large inputs.

Python standard library only.
"""

from __future__ import annotations

import argparse
import bz2
import gzip
import hashlib
import importlib
import json
import sys
from pathlib import Path
from typing import Callable, Dict, Iterable, Iterator, List, Optional, Sequence, Set
from xml.etree import ElementTree

_PIPELINE_DIR = Path(__file__).resolve().parent
_REPO_ROOT = _PIPELINE_DIR.parent.parent

# A document that is not a real document (a slice of a shuffled web sample) is still a unit over
# which a word can be spread or concentrated; the reader says which kind it produced.
DOC_KINDS = ("article", "slice", "sentence")


class BloomDuplicateFilter:
    """Two-probe bit filter over 64-bit sentence hashes; deterministic, fixed memory.

    With ``bits`` = 2**30 (128 MB) and 8 million sentences the chance that a new sentence is taken
    for a duplicate is about (2 * 8e6 / 2**30) ** 2 = 0.02 %.
    """

    def __init__(self, log2_bits: int = 30) -> None:
        self._mask = (1 << log2_bits) - 1
        self._shift = log2_bits
        self._bits = bytearray(1 << (log2_bits - 3))

    def seen_then_add(self, digest: int) -> bool:
        a = digest & self._mask
        b = (digest >> self._shift) & self._mask
        bits = self._bits
        hit = bool(bits[a >> 3] & (1 << (a & 7))) and bool(bits[b >> 3] & (1 << (b & 7)))
        bits[a >> 3] |= 1 << (a & 7)
        bits[b >> 3] |= 1 << (b & 7)
        return hit


class ExactDuplicateFilter:
    def __init__(self) -> None:
        self._seen: Set[int] = set()

    def seen_then_add(self, digest: int) -> bool:
        if digest in self._seen:
            return True
        self._seen.add(digest)
        return False


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def load_lm_tools(lm_dir: Path):
    """Imports the language-model text tools; they define the normalisation and the split."""
    if not (lm_dir / "lmtext.py").is_file() or not (lm_dir / "corpus.py").is_file():
        raise SystemExit(
            f"{lm_dir} does not hold lmtext.py and corpus.py. Pass --lm-tools with the folder of the "
            "language-model tools (tools/lm)."
        )
    sys.path.insert(0, str(lm_dir))
    return importlib.import_module("lmtext"), importlib.import_module("corpus")


# ---------------------------------------------------------------------------------------------
# Readers: each yields documents; a document is an iterable of raw text lines
# ---------------------------------------------------------------------------------------------


def read_wikimedia_pages(path: Path, wikitext_to_lines: Callable[[str], Iterable[str]]) -> Iterator[List[str]]:
    """One document per main-namespace, non-redirect page of a ``pages-articles.xml.bz2`` dump."""
    with bz2.open(path, "rb") as handle:
        namespace = ""
        title_ns = "0"
        redirect = False
        for event, element in ElementTree.iterparse(handle, events=("start", "end")):
            tag = element.tag
            if event == "start":
                if not namespace and tag.endswith("mediawiki"):
                    namespace = tag[: tag.index("}") + 1] if tag.startswith("{") else ""
                if tag == namespace + "page":
                    title_ns = "0"
                    redirect = False
                continue
            if tag == namespace + "ns":
                title_ns = element.text or "0"
            elif tag == namespace + "redirect":
                redirect = True
            elif tag == namespace + "text":
                if title_ns == "0" and not redirect and element.text:
                    yield list(wikitext_to_lines(element.text))
            elif tag == namespace + "page":
                element.clear()


def read_sliced_text(path: Path, slices: int) -> Iterator[Iterator[str]]:
    """Cuts one large text file into ``slices`` consecutive parts of equal byte length."""
    size = path.stat().st_size
    with path.open("rb") as handle:
        state = {"line": handle.readline(), "offset": 0}

        def one_slice(limit: int) -> Iterator[str]:
            while state["line"] and state["offset"] < limit:
                raw = state["line"]
                state["offset"] += len(raw)
                state["line"] = handle.readline()
                yield raw.decode("utf-8", errors="replace")

        for index in range(slices):
            limit = size if index == slices - 1 else (size * (index + 1)) // slices
            yield one_slice(limit)


def read_lines_as_documents(lines: Iterable[str]) -> Iterator[List[str]]:
    for line in lines:
        yield [line]


def _open_text(path: Path):
    name = path.name.lower()
    if name.endswith(".gz"):
        return gzip.open(path, "rt", encoding="utf-8", errors="replace")
    if name.endswith(".bz2"):
        return bz2.open(path, "rt", encoding="utf-8", errors="replace")
    return path.open("r", encoding="utf-8", errors="replace")


def read_text_lines(path: Path, column: Optional[int] = None) -> Iterator[str]:
    with _open_text(path) as handle:
        for line in handle:
            line = line.rstrip("\n")
            if column is None:
                yield line
            else:
                cols = line.split("\t")
                if len(cols) > column:
                    yield cols[column]


# ---------------------------------------------------------------------------------------------
# Preparation
# ---------------------------------------------------------------------------------------------


def prepare_documents(
    source_id: str,
    documents: Iterable[Iterable[str]],
    out_dir: Path,
    leak_set: Set[str],
    tokenizer,
    lmtext,
    corpus,
    duplicate_filter=None,
) -> Dict[str, object]:
    """Writes train.txt, dev.txt, test.txt, train.docs and stats.json for one source.

    ``train.docs`` has one integer per line: the number of consecutive ``train.txt`` sentences that
    came from one document. Documents without a training sentence are not listed.
    """
    out_dir.mkdir(parents=True, exist_ok=True)
    duplicate_filter = duplicate_filter or ExactDuplicateFilter()
    names = ("train", "dev", "test")
    stats: Dict[str, int] = {
        "lines_read": 0, "documents_read": 0, "sentences_seen": 0, "dropped_short": 0, "dropped_long": 0,
        "dropped_not_devanagari": 0, "dropped_benchmark_overlap": 0, "dropped_duplicate": 0,
        "train_documents": 0,
    }
    for name in names:
        stats[name + "_sentences"] = 0
        stats[name + "_tokens"] = 0
    handles = {name: (out_dir / (name + ".txt")).open("w", encoding="utf-8") for name in names}
    docs_handle = (out_dir / "train.docs").open("w", encoding="utf-8")
    try:
        for document in documents:
            stats["documents_read"] += 1
            train_in_doc = 0
            for line in document:
                stats["lines_read"] += 1
                for sentence in lmtext.split_sentences(lmtext.nfc(line)):
                    if not sentence or sentence.isspace():
                        continue
                    tokens = tokenizer.tokenize(sentence)
                    if not tokens:
                        continue
                    stats["sentences_seen"] += 1
                    count = len(tokens)
                    if count < corpus.MIN_TOKENS:
                        stats["dropped_short"] += 1
                        continue
                    if count > corpus.MAX_TOKENS:
                        stats["dropped_long"] += 1
                        continue
                    words = sum(1 for t in tokens if t[0] != "<")
                    if words < corpus.MIN_DEVANAGARI_SHARE * count:
                        stats["dropped_not_devanagari"] += 1
                        continue
                    keys = lmtext.keys_of(tokens)
                    if corpus.overlaps_benchmark(keys, leak_set):
                        stats["dropped_benchmark_overlap"] += 1
                        continue
                    digest = corpus.sentence_hash(keys)
                    if duplicate_filter.seen_then_add(digest):
                        stats["dropped_duplicate"] += 1
                        continue
                    name = corpus.split_of(digest)
                    handles[name].write(" ".join(tokens))
                    handles[name].write("\n")
                    stats[name + "_sentences"] += 1
                    stats[name + "_tokens"] += count
                    if name == "train":
                        train_in_doc += 1
            if train_in_doc:
                docs_handle.write(str(train_in_doc) + "\n")
                stats["train_documents"] += 1
    finally:
        for handle in handles.values():
            handle.close()
        docs_handle.close()
    result: Dict[str, object] = dict(stats)
    result["source"] = source_id
    result["leak_window"] = corpus.LEAK_WINDOW
    result["duplicate_filter"] = type(duplicate_filter).__name__
    result["train_sha256"] = sha256_file(out_dir / "train.txt")
    (out_dir / "stats.json").write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    return result


def source_readers(raw_dir: Path, corpus) -> Dict[str, Dict[str, object]]:
    """The raw sources this script knows how to read. A source is used only when its file exists."""

    def wiki(folder: str, stem: str):
        path = raw_dir / folder / (stem + "-pages-articles.xml.bz2")
        return path, "article", lambda: read_wikimedia_pages(path, corpus.wikitext_to_lines)

    def lines(folder: str, name: str, column: Optional[int] = None):
        path = raw_dir / folder / name
        return path, "sentence", lambda: read_lines_as_documents(read_text_lines(path, column))

    indic = raw_dir / "indiccorp-v2-ne" / "ne.sample12x100MB.txt"
    table = {
        "wikimedia-newiki": wiki("wikimedia-newiki", "newiki-20261201"),
        "wikimedia-newikibooks": wiki("wikimedia-newikibooks", "newikibooks-20261201"),
        "openslr54-transcripts": lines("openslr54-transcripts", "utt_spk_text.tsv", 2),
        "tatoeba-npi": lines("tatoeba-npi", "npi_sentences.tsv.bz2", 2),
        "common-voice-sentences-ne": lines("common-voice-sentences-ne", "sentence-collector.txt"),
        "opus-globalvoices-ne": lines("opus-globalvoices-ne", "ne.txt.gz"),
        "indiccorp-v2-ne": (indic, "slice", lambda: read_sliced_text(indic, 12)),
    }
    return {sid: {"path": p, "doc_kind": k, "open": o} for sid, (p, k, o) in table.items()}


def parse_args(argv: Optional[Sequence[str]] = None) -> argparse.Namespace:
    p = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    p.add_argument("--raw-dir", type=Path, required=True, help="Folder with one sub-folder per raw resource.")
    p.add_argument("--out-dir", type=Path, required=True, help="Work folder; one sub-folder per source is written.")
    p.add_argument("--lm-tools", type=Path, default=_REPO_ROOT / "tools" / "lm")
    p.add_argument("--repo-root", type=Path, default=_REPO_ROOT, help="Benchmark references are read from here.")
    p.add_argument("--fleurs-dir", type=Path, default=None, help="Optional FLEURS transcripts, for the screen only.")
    p.add_argument("--bloom", action="append", default=[], help="Source id that uses the fixed-memory filter.")
    p.add_argument("sources", nargs="*", help="Source ids; default: every source whose file is present.")
    return p.parse_args(argv)


def main(argv: Optional[Sequence[str]] = None) -> int:
    args = parse_args(argv)
    lmtext, corpus = load_lm_tools(args.lm_tools)
    tokenizer = lmtext.Tokenizer()
    fleurs = args.fleurs_dir if (args.fleurs_dir and args.fleurs_dir.is_dir()) else None
    leak_set = corpus.build_leak_set(corpus.benchmark_reference_texts(args.repo_root, fleurs), tokenizer)
    print(json.dumps({"benchmark_screen_grams": len(leak_set), "fleurs": bool(fleurs)}), flush=True)
    readers = source_readers(args.raw_dir, corpus)
    for sid in args.sources or sorted(readers):
        reader = readers[sid]
        if not Path(reader["path"]).is_file():
            print(json.dumps({"source": sid, "skipped": "raw file not present"}), flush=True)
            continue
        dedupe = BloomDuplicateFilter() if sid in args.bloom else ExactDuplicateFilter()
        stats = prepare_documents(sid, reader["open"](), args.out_dir / sid, leak_set, tokenizer, lmtext, corpus, dedupe)
        stats["doc_kind"] = reader["doc_kind"]
        stats["raw_sha256"] = sha256_file(Path(reader["path"]))
        stats["raw_file"] = Path(reader["path"]).name
        (args.out_dir / sid / "stats.json").write_text(
            json.dumps(stats, ensure_ascii=False, indent=2) + "\n", encoding="utf-8"
        )
        print(json.dumps(stats, ensure_ascii=False), flush=True)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
