#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Corpus preparation for the Akshar Nepali language model.

``prepare_source`` streams one raw source, normalises and tokenises it (``lmtext``), removes
sentences that overlap a benchmark reference, removes exact duplicates inside the source, and
writes a train, dev and test slice chosen by a hash of the sentence, plus a statistics file.

Output per source, under ``<corpus-dir>/<source-id>/``:
    train.txt, dev.txt, test.txt   one sentence per line, tokens separated by one space
    heldout.bin                    the 8-byte hashes of the dev and test sentences
    stats.json                     counts (sentences read, dropped and why, tokens per slice)

The slices stay in the data directory. They are working files, never part of a build: a model
holds counts of word sequences, and a source whose conditions forbid shipping sentences
(IndicCorp) is used only through those counts.

Nothing is held in memory except the set of sentence hashes of the source being read (one
integer a sentence) and the benchmark n-gram set (a few hundred thousand short strings).
"""

from __future__ import annotations

import bz2
import gzip
import hashlib
import json
import re
import xml.etree.ElementTree as ElementTree
from pathlib import Path
from typing import Dict, Iterable, Iterator, List, Optional, Set

import lmtext

LEAK_WINDOW = 8
HELD_OUT_PERCENT = 2  # dev share and test share of a source, in percent each
MIN_TOKENS = 2
MAX_TOKENS = 200
MIN_DEVANAGARI_SHARE = 0.6


# --------------------------------------------------------------------------------------------
# Benchmark references (never training data; used only to remove overlapping corpus sentences)
# --------------------------------------------------------------------------------------------


def _strings_in_json(value) -> Iterator[str]:
    if isinstance(value, str):
        yield value
    elif isinstance(value, list):
        for item in value:
            yield from _strings_in_json(item)
    elif isinstance(value, dict):
        for item in value.values():
            yield from _strings_in_json(item)


def benchmark_reference_texts(repo_root: Path, fleurs_dir: Optional[Path]) -> Iterator[str]:
    """Every text string of every benchmark reference file."""
    if fleurs_dir is not None:
        for name in ("dev.tsv", "test.tsv"):
            path = fleurs_dir / name
            if path.is_file():
                with path.open(encoding="utf-8") as handle:
                    for line in handle:
                        for column in line.rstrip("\n").split("\t")[2:]:
                            yield column
    paths: List[Path] = sorted((repo_root / "benchmarks" / "voice" / "manifests").glob("*.jsonl"))
    paths += sorted((repo_root / "benchmarks" / "datasets").rglob("*.jsonl"))
    for path in paths:
        with path.open(encoding="utf-8") as handle:
            for line in handle:
                line = line.strip()
                if not line:
                    continue
                try:
                    record = json.loads(line)
                except ValueError:
                    continue
                yield from _strings_in_json(record)


def build_leak_set(texts: Iterable[str], tokenizer: lmtext.Tokenizer, window: int = LEAK_WINDOW) -> Set[str]:
    """All runs of ``window`` consecutive normalised tokens of the reference texts."""
    grams: Set[str] = set()
    for text in texts:
        for sentence in lmtext.split_sentences(lmtext.nfc(text)):
            keys = lmtext.keys_of(tokenizer.tokenize(sentence))
            for i in range(len(keys) - window + 1):
                grams.add(" ".join(keys[i : i + window]))
    return grams


def overlaps_benchmark(keys: List[str], leak_set: Set[str], window: int = LEAK_WINDOW) -> bool:
    if len(keys) < window or not leak_set:
        return False
    for i in range(len(keys) - window + 1):
        if " ".join(keys[i : i + window]) in leak_set:
            return True
    return False


# --------------------------------------------------------------------------------------------
# Source readers: each yields raw text lines (a line may hold several sentences)
# --------------------------------------------------------------------------------------------

# A reader of a source made of documents (wiki pages) yields this line after the last line of each
# document. Sources without it are read as one document a line (``line_documents``). A text file
# can carry the mark itself: a line that starts with it ends the document before it, and what
# follows the mark on that line names the group of the document after it (``GROUP`` below).
DOC_BREAK = "\x00"


def read_text_file(path: Path, column: Optional[int] = None) -> Iterator[str]:
    """Lines of a plain, ``.gz`` or ``.bz2`` text file. With ``column`` the file is tab separated
    and only that column (counted from 0) is text; a line with fewer columns is skipped."""
    opener = bz2.open if path.suffix == ".bz2" else gzip.open if path.suffix == ".gz" else open
    with opener(path, mode="rt", encoding="utf-8", errors="replace") as handle:  # type: ignore[operator]
        for line in handle:
            line = line.rstrip("\n")
            if column is None:
                yield line
                continue
            parts = line.split("\t")
            if len(parts) > column:
                yield parts[column]


def read_text_slice(path: Path, index: int, count: int) -> Iterator[str]:
    """Part ``index`` of ``count`` equal byte ranges of a plain text file, cut at line ends: a
    line belongs to the part its first byte is in, so the parts cover the file exactly once."""
    size = path.stat().st_size
    start = size * index // count
    end = size * (index + 1) // count
    with path.open("rb") as handle:
        if start:
            handle.seek(start - 1)
            handle.readline()  # the line that crosses the start belongs to the previous part
        while handle.tell() < end:
            raw = handle.readline()
            if not raw:
                break
            yield raw.decode("utf-8", errors="replace").rstrip("\n")


_WIKI_COMMENT = re.compile(r"<!--.*?-->", re.S)
_WIKI_REF = re.compile(r"<ref[^>/]*?/>|<ref[^>]*?>.*?</ref>", re.S | re.I)
_WIKI_BLOCK_TAG = re.compile(
    r"<(gallery|math|nowiki|pre|source|syntaxhighlight|timeline|score|code)[^>]*>.*?</\1>", re.S | re.I
)
_WIKI_TAG = re.compile(r"</?[A-Za-z][^>]*>")
_WIKI_FILE_LINK = re.compile(
    r"\[\[\s*(?:File|Image|Category|चित्र|तस्वीर|श्रेणी|फाइल|फाईल|मिडिया|Media)\s*:[^\[\]]*(?:\[\[[^\[\]]*\]\][^\[\]]*)*\]\]",
    re.I,
)
_WIKI_INTERWIKI = re.compile(r"\[\[\s*[a-z\-]{2,12}\s*:[^\[\]]*\]\]")
_WIKI_LINK = re.compile(r"\[\[(?:[^\[\]|]*\|)?([^\[\]|]*)\]\]")
_WIKI_EXT_LINK = re.compile(r"\[(?:https?:|ftp:|//)[^\s\]]*\s*([^\]]*)\]")
_WIKI_URL = re.compile(r"(?:https?:|ftp:)//\S+")
_WIKI_QUOTES = re.compile(r"'{2,}")
_WIKI_ENTITY = re.compile(r"&(?:nbsp|amp|lt|gt|quot|ndash|mdash);")
_WIKI_LINE_SKIP = re.compile(r"^\s*(?:[|!{}]|=+.*=+\s*$|#REDIRECT|#अनुप्रेषित|__[A-Z]+__)", re.I)
_WIKI_LIST_MARK = re.compile(r"^[*#:;]+\s*")


def _strip_nested(text: str, opener: str, closer: str) -> str:
    """Removes balanced ``opener ... closer`` spans (templates and tables)."""
    out: List[str] = []
    depth = 0
    i = 0
    n = len(text)
    step_open = len(opener)
    step_close = len(closer)
    while i < n:
        if text.startswith(opener, i):
            depth += 1
            i += step_open
        elif depth and text.startswith(closer, i):
            depth -= 1
            i += step_close
        else:
            if not depth:
                out.append(text[i])
            i += 1
    return "".join(out)


def wikitext_to_lines(text: str) -> Iterator[str]:
    """A plain-text reading of wiki markup: prose lines only, no templates, tables or headings."""
    text = _WIKI_COMMENT.sub(" ", text)
    text = _WIKI_REF.sub(" ", text)
    text = _WIKI_BLOCK_TAG.sub(" ", text)
    text = _strip_nested(text, "{{", "}}")
    text = _strip_nested(text, "{|", "|}")
    text = _WIKI_FILE_LINK.sub(" ", text)
    text = _WIKI_INTERWIKI.sub(" ", text)
    text = _WIKI_LINK.sub(r"\1", text)
    text = _WIKI_EXT_LINK.sub(r"\1", text)
    text = _WIKI_URL.sub(" ", text)
    text = _WIKI_TAG.sub(" ", text)
    text = _WIKI_QUOTES.sub("", text)
    text = _WIKI_ENTITY.sub(" ", text)
    for line in text.split("\n"):
        if not line.strip() or _WIKI_LINE_SKIP.match(line):
            continue
        line = _WIKI_LIST_MARK.sub("", line)
        if "[[" in line or "]]" in line or "{{" in line or "}}" in line:
            continue
        yield line


def read_wikimedia_dump(path: Path) -> Iterator[str]:
    """Streams the prose of main-namespace pages of a ``pages-articles.xml.bz2`` dump, with
    ``DOC_BREAK`` after every page."""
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
                    yield from wikitext_to_lines(element.text)
                    yield DOC_BREAK
            elif tag == namespace + "page":
                element.clear()


def open_source(spec: Dict[str, object]) -> Iterator[str]:
    """``spec`` has ``reader`` and ``path``. Readers: ``text`` (plain, .gz or .bz2 lines; with
    ``column`` a tab separated file), ``text-slice`` (``slice``: [index, count] byte ranges of a
    large plain file), ``wikimedia`` (pages-articles dump)."""
    reader = spec["reader"]
    path = Path(str(spec["path"]))
    if reader == "text":
        column = spec.get("column")
        return read_text_file(path, None if column is None else int(column))  # type: ignore[arg-type]
    if reader == "text-slice":
        index, count = spec["slice"]  # type: ignore[misc]
        return read_text_slice(path, int(index), int(count))
    if reader == "wikimedia":
        return read_wikimedia_dump(path)
    raise ValueError("unknown reader: %s" % reader)


# --------------------------------------------------------------------------------------------
# Preparation
# --------------------------------------------------------------------------------------------


def sentence_hash(keys: List[str]) -> int:
    digest = hashlib.blake2b(" ".join(keys).encode("utf-8"), digest_size=8).digest()
    return int.from_bytes(digest, "big")


def split_of(hash_value: int, held_out_percent: int = HELD_OUT_PERCENT) -> str:
    """``dev`` for the first ``held_out_percent`` of the 100 hash buckets, ``test`` for the next
    ``held_out_percent``, ``train`` for the rest. A larger share only adds buckets, so the dev
    and test sentences of a 2 % source are dev or held out in a 10 % source as well."""
    bucket = hash_value % 100
    if bucket < held_out_percent:
        return "dev"
    if bucket < 2 * held_out_percent:
        return "test"
    return "train"


_HASH_BYTES = 8


def read_held_out(path: Path) -> Set[int]:
    """The sentence hashes of a ``heldout.bin`` file."""
    data = path.read_bytes()
    return {int.from_bytes(data[i : i + _HASH_BYTES], "big") for i in range(0, len(data), _HASH_BYTES)}


def prepare_source(
    source_id: str,
    lines: Iterable[str],
    out_dir: Path,
    leak_set: Set[str],
    tokenizer: Optional[lmtext.Tokenizer] = None,
    held_out_percent: int = HELD_OUT_PERCENT,
    held_out_elsewhere: Optional[Set[int]] = None,
    line_documents: bool = True,
) -> Dict[str, object]:
    """Writes the slices of one source and returns its statistics.

    ``held_out_elsewhere`` holds the hashes of dev and test sentences of other sources. A
    sentence of this source that would be trained on but is held out there is dropped, so no
    model is ever tested on a sentence it has counted, whatever mix of sources it is built from.

    ``train.docs`` gets one line for every line of ``train.txt``: the number of the document the
    sentence came from, which is what document frequencies are counted over. With
    ``line_documents`` every input line is a document; otherwise a document ends where the reader
    yields ``DOC_BREAK``.

    GROUP. Documents can belong to groups that are larger than a document, for example all the
    documents of one author. A mark line ``DOC_BREAK + label`` gives the label of the group of the
    document that follows it; ``train.groups`` then has that label for every line of
    ``train.txt`` (a document without a label is a group of its own). It is what group
    frequencies are counted over. Without any label the file is not written.

    ``held_out_percent`` 0 is for a source that arrives already split by its owner (by document,
    say): every sentence is training text and nothing is held out here.
    """
    if not 0 <= held_out_percent <= 25:
        raise ValueError("held_out_percent must be 0..25")
    tokenizer = tokenizer or lmtext.Tokenizer()
    elsewhere = held_out_elsewhere or set()
    out_dir.mkdir(parents=True, exist_ok=True)
    stats: Dict[str, int] = {
        "lines_read": 0,
        "sentences_seen": 0,
        "dropped_short": 0,
        "dropped_long": 0,
        "dropped_not_devanagari": 0,
        "dropped_benchmark_overlap": 0,
        "dropped_duplicate": 0,
        "dropped_held_out_elsewhere": 0,
        "train_sentences": 0,
        "dev_sentences": 0,
        "test_sentences": 0,
        "train_tokens": 0,
        "dev_tokens": 0,
        "test_tokens": 0,
        "train_documents": 0,
        "train_groups": 0,
    }
    seen: Set[int] = set()
    held_out: List[int] = []
    handles = {name: (out_dir / (name + ".txt")).open("w", encoding="utf-8") for name in ("train", "dev", "test")}
    docs = (out_dir / "train.docs").open("w", encoding="utf-8")
    groups = (out_dir / "train.groups").open("w", encoding="utf-8")
    document = 0
    last_written = -1
    label = ""
    labelled = False
    train_groups: Set[str] = set()
    try:
        for line in lines:
            if line.startswith(DOC_BREAK):
                document += 1
                label = "".join(line[len(DOC_BREAK):].split())
                labelled = labelled or bool(label)
                continue
            if line_documents:
                document += 1
            stats["lines_read"] += 1
            for sentence in lmtext.split_sentences(lmtext.nfc(line)):
                if not sentence or sentence.isspace():
                    continue
                tokens = tokenizer.tokenize(sentence)
                if not tokens:
                    continue
                stats["sentences_seen"] += 1
                count = len(tokens)
                if count < MIN_TOKENS:
                    stats["dropped_short"] += 1
                    continue
                if count > MAX_TOKENS:
                    stats["dropped_long"] += 1
                    continue
                words = sum(1 for t in tokens if t[0] != "<")
                if words < MIN_DEVANAGARI_SHARE * count:
                    stats["dropped_not_devanagari"] += 1
                    continue
                keys = lmtext.keys_of(tokens)
                if overlaps_benchmark(keys, leak_set):
                    stats["dropped_benchmark_overlap"] += 1
                    continue
                digest = sentence_hash(keys)
                if digest in seen:
                    stats["dropped_duplicate"] += 1
                    continue
                seen.add(digest)
                name = split_of(digest, held_out_percent)
                if name == "train":
                    if digest in elsewhere:
                        stats["dropped_held_out_elsewhere"] += 1
                        continue
                else:
                    held_out.append(digest)
                handles[name].write(" ".join(tokens))
                handles[name].write("\n")
                stats[name + "_sentences"] += 1
                stats[name + "_tokens"] += count
                if name == "train":
                    docs.write("%d\n" % document)
                    group = label or "document-%d" % document
                    groups.write(group + "\n")
                    if document != last_written:
                        stats["train_documents"] += 1
                        last_written = document
                        train_groups.add(group)
    finally:
        docs.close()
        groups.close()
        for handle in handles.values():
            handle.close()
    if labelled:
        stats["train_groups"] = len(train_groups)
    else:
        (out_dir / "train.groups").unlink()
    (out_dir / "heldout.bin").write_bytes(b"".join(h.to_bytes(_HASH_BYTES, "big") for h in sorted(held_out)))
    result: Dict[str, object] = dict(stats)
    result["source"] = source_id
    result["leak_window"] = LEAK_WINDOW
    result["held_out_percent"] = held_out_percent
    result["documents"] = "one a line of the source" if line_documents else "as marked by the reader (pages)"
    result["groups"] = "labels of the document marks" if labelled else "none"
    if held_out_percent:
        result["split"] = (
            "blake2b-64 of the space-joined model keys, mod 100: buckets 0..%d dev, %d..%d test, rest train"
            % (held_out_percent - 1, held_out_percent, 2 * held_out_percent - 1)
        )
    else:
        result["split"] = "none: the source arrives already split, every sentence is training text"
    (out_dir / "stats.json").write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    return result
