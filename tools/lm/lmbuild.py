#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Build steps of the Akshar Nepali language model, as functions and as a command line.

Data layout under ``--data-dir`` (never inside the repository):
    raw/<source>/                 downloads with SOURCE.json
    corpus/<source>/              train.txt, dev.txt, test.txt, stats.json   (``prepare``)
    work/ling-lm/counts/<tag>/    types.tsv, <source>.fwd, <source>.rev      (``count``)
    work/ling-lm/models/<name>/   mapped counts, estimator scratch, model.pickle
    lm/packs/<pack>/<name>.aklm   a model of one pack, with <name>.manifest.json next to it
    lm/packs/<pack>/PACK.json     what the pack holds, its licence and sources   (``pack``)

Sources and their packs are listed in ``sources.json``. A model that may ship is built from the
sources of one pack (``--pack base`` or ``--pack open-sa``) and is written to
``lm/packs/<pack>/``. A model that counted an ``internal`` source is written to ``lm/internal/``,
and a model of several packs (a pooled comparison) needs ``--experiment`` and is written to
``lm/experiments/``: neither is ever part of a build. The manifest and the header of every model
name the packs and sources that were counted.

Typical run:
    python3 -B tools/lm/lmbuild.py --data-dir D prepare --pack all
    python3 -B tools/lm/lmbuild.py --data-dir D count --tag all --pack all
    python3 -B tools/lm/lmbuild.py --data-dir D build --tag all --name ne-sa-3g --order 3 \
        --pack open-sa --vocab 120000 --prune 3e-8
"""

from __future__ import annotations

import argparse
import datetime
import gzip
import hashlib
import json
import math
import os
import pickle
import shlex
import sys
import time
from pathlib import Path
from typing import Dict, Iterable, Iterator, List, Optional, Sequence, Set, Tuple

TOOL_DIR = Path(__file__).resolve().parent
if str(TOOL_DIR) not in sys.path:
    sys.path.insert(0, str(TOOL_DIR))

import aklm  # noqa: E402
import corpus  # noqa: E402
import counts  # noqa: E402
import estimate  # noqa: E402
import extsort  # noqa: E402
import lmtext  # noqa: E402
import reconstruct  # noqa: E402

REPO_ROOT = TOOL_DIR.parent.parent
SOURCES_FILE = TOOL_DIR / "sources.json"
# Sources that exist on one machine only are listed in this file of the data directory, in the
# format of the "sources" list of sources.json. They can only be of class internal.
LOCAL_SOURCES_NAME = "sources.local.json"
USABLE_STATUS = ("approved", "approved-with-conditions")
# No stored n-gram of two or more words was seen fewer than this many times, and none is longer
# than four words: a model cannot be used to reconstruct a sentence of its sources.
MIN_NGRAM_COUNT = 2
DEFAULT_CUTOFFS = "1,2,2,2"
# Person-name words for the name filter: the committed names pack, rows whose evidence says the word
# is part of the label of a person (Wikidata, CC0). Rows from other evidence are not used here.
NAMES_FILE = REPO_ROOT / "tools" / "dict-pipeline" / "sources" / "packs" / "names" / "names.tsv.gz"
NAME_EVIDENCE = ("wikidata:person",)
HONORIFICS = ("\u0936\u094d\u0930\u0940", "\u0936\u094d\u0930\u0940\u092e\u0924\u0940",
              "\u0936\u094d\u0930\u0940\u092e\u093e\u0928\u094d", "\u0938\u0941\u0936\u094d\u0930\u0940",
              "\u0921\u093e", "\u0921\u093e\u0915\u094d\u091f\u0930")
NAME_FILTERS = ("off", "pair", "any")


def log(message: str) -> None:
    print("[lm %s] %s" % (time.strftime("%H:%M:%S"), message), flush=True)


def sha256_of(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for chunk in iter(lambda: handle.read(1 << 20), b""):
            digest.update(chunk)
    return digest.hexdigest()


# --------------------------------------------------------------------------------------------
# Sources
# --------------------------------------------------------------------------------------------


def load_sources(data_dir: Path) -> Dict[str, Dict[str, object]]:
    """The sources of ``sources.json``. A source whose resource the survey in the data directory
    does not list as approved is refused: nothing quarantined can enter a build."""
    registry: Dict[str, Dict[str, object]] = {}
    for entry in json.loads(SOURCES_FILE.read_text(encoding="utf-8"))["sources"]:
        registry[entry["id"]] = dict(entry)
    registry.update(local_sources(data_dir, registry))
    survey = data_dir / "reports" / "resources" / "resources.json"
    if survey.is_file():
        listed = json.loads(survey.read_text(encoding="utf-8"))
        if isinstance(listed, dict):
            listed = listed.get("resources", [])
        status = {str(e.get("id")): str(e.get("status", "")) for e in listed if isinstance(e, dict)}
        for identifier, entry in registry.items():
            resource = str(entry.get("resource", identifier))
            found = status.get(resource)
            if found is not None and found not in USABLE_STATUS:
                raise SystemExit("source %s: the resource survey says '%s', it cannot be used" % (identifier, found))
            entry["survey_status"] = found or "not listed"
    return registry


def local_sources(data_dir: Path, known: Dict[str, Dict[str, object]]) -> Dict[str, Dict[str, object]]:
    """The sources of ``<data-dir>/sources.local.json``: text that exists on this machine only and
    is described nowhere in the repository (an additional internal corpus). Every one of them is
    of class internal whatever the file says otherwise, so a model that counted one is written
    under ``lm/internal/`` and can never be part of a pack. An id of sources.json is refused."""
    path = data_dir / LOCAL_SOURCES_NAME
    if not path.is_file():
        return {}
    found: Dict[str, Dict[str, object]] = {}
    for entry in json.loads(path.read_text(encoding="utf-8"))["sources"]:
        identifier = str(entry["id"])
        if identifier in known or identifier in found:
            raise SystemExit("%s: the source id %s is already taken" % (LOCAL_SOURCES_NAME, identifier))
        for key in ("class", "pack"):
            if entry.get(key, "internal") != "internal":
                raise SystemExit("%s: %s can only be of %s internal" % (LOCAL_SOURCES_NAME, identifier, key))
        found[identifier] = dict(entry, pack="internal", local=True)
        found[identifier]["class"] = "internal"
    return found


def packs() -> Dict[str, Dict[str, str]]:
    return dict(json.loads(SOURCES_FILE.read_text(encoding="utf-8"))["packs"])


def packs_of(registry: Dict[str, Dict[str, object]], source_ids: Sequence[str]) -> List[str]:
    return sorted({str(registry[s]["pack"]) for s in source_ids if s in registry})


def output_dir(data_dir: Path, registry: Dict[str, Dict[str, object]], source_ids: Sequence[str]) -> Path:
    """Where a model of these sources is written: one shippable pack, an experiment, or internal."""
    used = packs_of(registry, source_ids)
    if "internal" in used:
        return data_dir / "lm" / "internal"
    if len(used) == 1:
        return data_dir / "lm" / "packs" / used[0]
    return data_dir / "lm" / "experiments"


def select_sources(
    registry: Dict[str, Dict[str, object]],
    groups: Optional[Sequence[str]] = None,
    sources: Optional[Sequence[str]] = None,
    without: Optional[Sequence[str]] = None,
) -> List[str]:
    """Source ids of the named packs (``all`` for every pack) plus the named sources, minus
    ``without``, in sorted order. A name may be a source id or a resource id (a resource
    split into parts, such as ``indiccorp-v2-ne``, names all of its parts)."""

    def expand(name: str) -> List[str]:
        if name in registry:
            return [name]
        parts = [i for i, e in registry.items() if e.get("resource") == name]
        if not parts:
            raise SystemExit("unknown source: " + name)
        return parts

    known = set(packs())
    chosen = set()
    for group in groups or []:
        if group != "all" and group not in known:
            raise SystemExit("unknown pack: " + group)
        chosen.update(i for i, e in registry.items() if group == "all" or e.get("pack") == group)
    for name in sources or []:
        chosen.update(expand(name))
    for name in without or []:
        chosen.difference_update(expand(name))
    if not chosen:
        raise SystemExit("no source selected: give --pack or --source")
    return sorted(chosen)


def raw_path(data_dir: Path, source: Dict[str, object]) -> Path:
    raw = Path(str(source["path"]))
    return raw if raw.is_absolute() else data_dir / "raw" / raw


def source_record(data_dir: Path, source: Dict[str, object]) -> Dict[str, object]:
    """Provenance of one source for a manifest."""
    keys = ("id", "resource", "class", "pack", "register", "licence", "licence_spdx", "url", "conditions",
            "attribution", "survey_status", "slice", "held_out_percent")
    record = {k: source[k] for k in keys if k in source}
    raw = raw_path(data_dir, source)
    source_json = raw.parent / "SOURCE.json"
    if source_json.is_file():
        try:
            recorded = json.loads(source_json.read_text(encoding="utf-8"))
        except ValueError:
            recorded = {}
        sha = recorded.get("sha256")
        if isinstance(sha, dict):
            sha = sha.get(raw.name)
        if sha is None:
            for item in recorded.get("files", []):
                if item.get("name") == raw.name:
                    sha = item.get("sha256")
        record["raw_file"] = raw.name
        record["raw_sha256"] = sha
        record["raw_date"] = recorded.get("date")
    stats = data_dir / "corpus" / str(source["id"]) / "stats.json"
    if stats.is_file():
        record["corpus_stats"] = json.loads(stats.read_text(encoding="utf-8"))
    return record


def prepare(data_dir: Path, source_ids: Sequence[str], fleurs_dir: Optional[Path]) -> None:
    """Prepares the sources, those with the largest held-out share first. A source is prepared
    after every source with a larger held-out share, so that a sentence held out there is never
    trained on from here (``dropped_held_out_elsewhere``)."""
    registry = load_sources(data_dir)
    tokenizer = lmtext.Tokenizer()
    leak_set = corpus.build_leak_set(corpus.benchmark_reference_texts(REPO_ROOT, fleurs_dir), tokenizer)
    if not leak_set:
        raise SystemExit("no benchmark reference was found: refusing to prepare a corpus without the overlap filter")
    log("benchmark %d-gram set: %d entries" % (corpus.LEAK_WINDOW, len(leak_set)))

    def share(identifier: str) -> int:
        return int(registry[identifier].get("held_out_percent", corpus.HELD_OUT_PERCENT))  # type: ignore[arg-type]

    for source_id in sorted(source_ids, key=lambda i: (-share(i), i)):
        source = registry[source_id]
        elsewhere = set()
        applied = []
        for other in sorted(registry):
            if other == source_id or share(other) <= share(source_id):
                continue
            held = data_dir / "corpus" / other / "heldout.bin"
            if not held.is_file():
                if other in source_ids or raw_path(data_dir, registry[other]).is_file():
                    raise SystemExit("prepare %s first: it holds out a larger share than %s" % (other, source_id))
                continue
            elsewhere |= corpus.read_held_out(held)
            applied.append(other)
        out_dir = data_dir / "corpus" / source_id
        spec = dict(source, path=str(raw_path(data_dir, source)))
        stats = corpus.prepare_source(
            source_id, corpus.open_source(spec), out_dir, leak_set, tokenizer, share(source_id), elsewhere,
            line_documents=source.get("documents", "line") not in ("page", "marked"),
        )
        stats["held_out_applied_from"] = applied
        (out_dir / "stats.json").write_text(json.dumps(stats, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        log("%s: %s" % (source_id, json.dumps({k: v for k, v in stats.items() if isinstance(v, int)})))


# --------------------------------------------------------------------------------------------
# Counting
# --------------------------------------------------------------------------------------------


def counts_dir(data_dir: Path, tag: str) -> Path:
    return data_dir / "work" / "ling-lm" / "counts" / tag


def count(data_dir: Path, tag: str, source_ids: Sequence[str], quiet: bool = False) -> None:
    out = counts_dir(data_dir, tag)
    out.mkdir(parents=True, exist_ok=True)
    train = {source: data_dir / "corpus" / source / "train.txt" for source in source_ids}
    types = counts.collect_types(train)
    types.write(out / "types.tsv")
    if not quiet:
        log("%s: %d word types seen twice or more" % (tag, len(types.keys)))
    for source in sorted(train):
        stats = counts.count_source(train[source], types, out / (source + ".fwd"), out / (source + ".rev"), out / "tmp")
        (out / (source + ".counts.json")).write_text(json.dumps(stats, indent=2) + "\n", encoding="utf-8")
        if not quiet:
            log("%s: %s" % (source, json.dumps(stats)))


def document_frequency(data_dir: Path, tag: str, source_ids: Sequence[str], quiet: bool = False) -> None:
    """Writes ``<source>.df1`` .. ``.df4`` next to the counts of ``tag``: in how many documents of
    the source every n-gram occurs. Needs ``train.docs`` of the prepared source."""
    out = counts_dir(data_dir, tag)
    types = counts.TypeList.read(out / "types.tsv")
    for source in sorted(source_ids):
        folder = data_dir / "corpus" / source
        if source not in types.sources:
            raise SystemExit("%s was not counted under the tag %s" % (source, tag))
        if not (folder / "train.docs").is_file():
            raise SystemExit("%s has no train.docs: prepare it again" % source)
        paths = {k: out / ("%s.df%d" % (source, k)) for k in range(1, counts.MAX_ORDER + 1)}
        stats = counts.count_document_frequency(folder / "train.txt", folder / "train.docs", types, paths, out / "tmp")
        (out / (source + ".df.json")).write_text(json.dumps(stats, indent=2) + "\n", encoding="utf-8")
        if not quiet:
            log("%s: %s" % (source, json.dumps(stats)))
        if (folder / "train.groups").is_file():
            # documents that belong together (the documents of one author): ``<source>.gf1`` ..
            paths = {k: out / ("%s.gf%d" % (source, k)) for k in range(1, counts.MAX_ORDER + 1)}
            stats = counts.count_group_frequency(folder / "train.txt", folder / "train.groups", types, paths, out / "tmp")
            (out / (source + ".gf.json")).write_text(json.dumps(stats, indent=2) + "\n", encoding="utf-8")
            if not quiet:
                log("%s: %s" % (source, json.dumps(stats)))


def load_person_names(path: Path = NAMES_FILE) -> List[str]:
    """Model keys of the words that are parts of the names of persons, from the names pack."""
    tokenizer = lmtext.Tokenizer()
    names = set()
    with gzip.open(path, "rt", encoding="utf-8") as handle:
        for line in handle:
            parts = line.rstrip("\n").split("\t")
            if line.startswith("#") or len(parts) < 2:
                continue
            if not any(kind in NAME_EVIDENCE for kind in parts[1].split(",")):
                continue
            tokens = tokenizer.tokenize(lmtext.nfc(parts[0]))
            if len(tokens) == 1 and tokens[0][0] != "<":
                names.add(lmtext.word_key(tokens[0]))
    return sorted(names)


def name_filter(vocabulary: counts.Vocabulary, names: Iterable[str], mode: str):
    """A test on estimator keys that is true for an n-gram the name filter rejects.

    ``pair``: two adjacent words that are both name words (a personal name, or part of one), or
    any word straight after an honorific. ``any``: one name word is enough. Words outside the
    vocabulary are ``<unk>`` in a key and never match. Returns None for ``off``.
    """
    if mode == "off":
        return None
    if mode not in NAME_FILTERS:
        raise ValueError("unknown name filter: " + mode)
    tokenizer = lmtext.Tokenizer()
    index = vocabulary.index
    name_ids = {counts.be(index[name] + 1) for name in names if name in index}
    honorific_ids = set()
    for word in HONORIFICS:
        for token in tokenizer.tokenize(lmtext.nfc(word)):
            key = lmtext.word_key(token)
            if key in index:
                honorific_ids.add(counts.be(index[key] + 1))
    any_name = mode == "any"

    def banned(key: bytes) -> bool:
        previous_name = False
        last = len(key) - 4
        for offset in range(0, len(key), 4):
            part = key[offset : offset + 4]
            if offset < last and part in honorific_ids:
                return True
            is_name = part in name_ids
            if is_name and (any_name or previous_name):
                return True
            previous_name = is_name
        return False

    return banned


def read_removals(path: Optional[Path], vocabulary: counts.Vocabulary) -> Dict[int, set]:
    """The n-grams of a removal list (one a line, model words separated by spaces) as estimator
    keys, by their number of words. Lines with a word outside the vocabulary are skipped."""
    out: Dict[int, set] = {}
    if path is None or not path.is_file():
        return out
    index = vocabulary.index
    for line in path.read_text(encoding="utf-8").splitlines():
        words = line.split()
        if len(words) < 2 or any(word not in index for word in words):
            continue
        out.setdefault(len(words), set()).add(b"".join(counts.be(index[word] + 1) for word in words))
    return out


def read_excluded_words(path: Optional[Path]) -> Set[str]:
    """The model keys of a file of words, one a line, that must not enter a vocabulary: for example
    words that identify where an internal corpus came from. Such a word is ``<unk>`` wherever it
    occurs, so no n-gram can hold it. A line is read with the text rules; a line that is not one
    word of the model is skipped."""
    out: Set[str] = set()
    if path is None:
        return out
    tokenizer = lmtext.Tokenizer()
    for line in path.read_text(encoding="utf-8").splitlines():
        tokens = tokenizer.tokenize(lmtext.nfc(line))
        if len(tokens) == 1 and tokens[0][0] != "<":
            out.add(lmtext.word_key(tokens[0]))
    return out


def removal_filter(removals: Dict[int, set]):
    """True for an n-gram that contains an n-gram of the removal list. None when the list is empty."""
    if not removals:
        return None
    sizes = [(4 * words, keys) for words, keys in sorted(removals.items())]

    def banned(key: bytes) -> bool:
        for width, keys in sizes:
            for offset in range(0, len(key) - width + 1, 4):
                if key[offset : offset + width] in keys:
                    return True
        return False

    return banned


def any_filter(*filters):
    """One test that is true when any of ``filters`` (None entries ignored) is."""
    active = [f for f in filters if f is not None]
    if not active:
        return None
    if len(active) == 1:
        return active[0]
    return lambda key: any(f(key) for f in active)


# --------------------------------------------------------------------------------------------
# Model building
# --------------------------------------------------------------------------------------------


class BuiltModel:
    """An estimated model with its vocabulary and build description."""

    def __init__(self, model: estimate.NgramModel, vocabulary: counts.Vocabulary, options: Dict[str, object]) -> None:
        self.model = model
        self.vocabulary = vocabulary
        self.options = options


def model_dir(data_dir: Path, name: str) -> Path:
    return data_dir / "work" / "ling-lm" / "models" / name


def build_base(
    data_dir: Path,
    tag: str,
    name: str,
    order: int,
    vocab_size: int,
    sources: Optional[Sequence[str]] = None,
    smoothing: str = "mkn",
    cutoffs: Sequence[int] = (1, 2, 2, 2),
    min_count: int = 2,
    reuse: bool = True,
    quiet: bool = False,
    min_counts: Sequence[int] = (),
    min_documents: Sequence[int] = (),
    min_word_documents: int = 1,
    names: str = "off",
    removals: Optional[Path] = None,
    min_groups: Sequence[int] = (),
    min_word_groups: int = 1,
    excluded_words: Optional[Path] = None,
    listed_ngrams: Optional[Path] = None,
) -> BuiltModel:
    """Maps the counts of ``sources`` to a vocabulary and estimates the unpruned model. The result
    is cached as ``model.pickle`` under the model's work folder.

    ``min_counts`` and ``min_documents`` are the smallest number of occurrences and of documents
    of a stored n-gram of each order, ``min_word_documents`` the smallest number of documents of
    a vocabulary word, ``min_groups`` and ``min_word_groups`` the same limits counted in groups
    of documents (the documents of one author are one group; ``<source>.gf1`` .. of ``docfreq``),
    ``excluded_words`` a file of words that never enter the vocabulary (``read_excluded_words``),
    ``listed_ngrams`` a second removal list, given by the caller and never changed by a build, ``names`` the person-name filter (``NAME_FILTERS``), ``removals`` a file
    of n-grams that are not stored, nor any n-gram that contains one (``read_removals``)."""
    work = model_dir(data_dir, name)
    cache = work / "model.pickle"
    options = {
        "counts_tag": tag,
        "order": order,
        "vocab_words": vocab_size,
        "smoothing": smoothing,
        "cutoffs": list(cutoffs[:order]),
        "min_word_count": min_count,
        "min_counts": list(min_counts[:order]),
        "min_documents": list(min_documents[:order]),
        "min_word_documents": min_word_documents,
        "name_filter": names,
        "removals_sha256": hashlib.sha256(removals.read_bytes()).hexdigest()
        if removals is not None and removals.is_file()
        else None,
    }
    for key, path in (("excluded_words_sha256", excluded_words), ("listed_ngrams_sha256", listed_ngrams)):
        if path is not None:
            options[key] = hashlib.sha256(path.read_bytes()).hexdigest()
    group_limits = any(limit > 1 for limit in min_groups[:order]) or min_word_groups > 1
    if group_limits:
        # recorded only when used, so that estimations cached before the limits existed stay valid
        options["min_groups"] = list(min_groups[:order])
        options["min_word_groups"] = min_word_groups
    if reuse and cache.is_file():
        with cache.open("rb") as handle:
            built = pickle.load(handle)
        if built.options.get("request") == dict(options, sources=list(sources) if sources else None):
            return built
    work.mkdir(parents=True, exist_ok=True)
    cdir = counts_dir(data_dir, tag)
    types = counts.TypeList.read(cdir / "types.tsv")
    chosen = list(sources) if sources else list(types.sources)
    if group_limits and len(chosen) != 1:
        # a group (an author) can have documents in several sources: the numbers cannot be added
        raise SystemExit("limits in groups need a model of one source: " + ", ".join(chosen))
    word_groups = None
    if min_word_groups > 1:
        word_groups = counts.read_word_document_frequency([cdir / ("%s.gf1" % s) for s in chosen], types)
    word_documents = None
    if min_word_documents > 1:
        word_documents = counts.read_word_document_frequency([cdir / ("%s.df1" % s) for s in chosen], types)
    excluded = read_excluded_words(excluded_words)
    vocabulary = counts.select_vocabulary(
        types, vocab_size, chosen, min_count, word_documents, min_word_documents, word_groups, min_word_groups,
        excluded,
    )
    table = counts.kid_table(types, vocabulary)
    document_paths: Dict[int, Path] = {}
    for k in range(2, order + 1):
        if len(min_documents) >= k and min_documents[k - 1] > 1:
            stream = extsort.merge_counts(
                [extsort.read_counts(cdir / ("%s.df%d" % (s, k)), 4 * k) for s in chosen]
            )
            document_paths[k] = work / ("df%d" % k)
            counts.map_counts(stream, k, table, document_paths[k], work / "tmp")
    group_paths: Dict[int, Path] = {}
    for k in range(2, order + 1):
        if len(min_groups) >= k and min_groups[k - 1] > 1:
            group_paths[k] = work / ("gf%d" % k)
            stream = extsort.read_counts(cdir / ("%s.gf%d" % (chosen[0], k)), 4 * k)
            counts.map_counts(stream, k, table, group_paths[k], work / "tmp")
    removed = read_removals(removals, vocabulary)
    listed = read_removals(listed_ngrams, vocabulary)
    for words_in, keys in listed.items():
        removed.setdefault(words_in, set()).update(keys)
    banned = any_filter(
        name_filter(vocabulary, load_person_names(), names) if names != "off" else None,
        removal_filter(removed),
    )
    started = time.time()
    paths = {}
    for direction in ("fwd", "rev"):
        stream = counts.merged_source_counts([cdir / ("%s.%s" % (s, direction)) for s in chosen], order)
        out = work / ("ng%d.%s" % (order, direction))
        records = counts.map_counts(stream, order, table, out, work / "tmp")
        paths[direction] = out
        if not quiet:
            log("%s: %d %s windows of order %d (%.0fs)" % (name, records, direction, order, time.time() - started))
    model = estimate.estimate(
        paths["fwd"], paths["rev"], order, len(vocabulary), work / "est", smoothing, cutoffs,
        min_counts=min_counts, document_paths=document_paths, min_documents=min_documents, banned=banned,
        group_paths=group_paths, min_groups=min_groups,
    )
    if not quiet:
        log("%s: estimated %s n-grams (%.0fs)" % (name, model.counts(), time.time() - started))
    for path in list(paths.values()) + list(document_paths.values()) + list(group_paths.values()):
        os.unlink(path)
    options_out = dict(options)
    options_out["request"] = dict(options, sources=list(sources) if sources else None)
    options_out["sources"] = chosen
    options_out["vocab_size"] = len(vocabulary)
    options_out["removed_ngrams"] = sum(len(keys) for keys in removed.values())
    options_out["listed_ngrams"] = sum(len(keys) for keys in listed.values())
    options_out["excluded_words"] = len(excluded)
    built = BuiltModel(model, vocabulary, options_out)
    with cache.open("wb") as handle:
        pickle.dump(built, handle, protocol=pickle.HIGHEST_PROTOCOL)
    return built


# --------------------------------------------------------------------------------------------
# The character model for unknown words
# --------------------------------------------------------------------------------------------

CHAR_UNKNOWN = aklm.AklmModel.CHAR_UNKNOWN
CHAR_FIRST = aklm.AklmModel.CHAR_FIRST
CHAR_SYMBOLS = CHAR_FIRST + 0x80


def char_symbols(word: str) -> List[int]:
    out = []
    for c in word:
        if c == lmtext.ZWJ or c == lmtext.ZWNJ:
            continue
        code = ord(c) - 0x0900
        out.append(CHAR_FIRST + code if 0 <= code < 0x80 else CHAR_UNKNOWN)
    return out


def write_windows(
    sequences: Iterable[Tuple[Sequence[int], int]], order: int, fwd_path: Path, rev_path: Path, tmp_dir: Path
) -> None:
    """Window counts of id sequences (public ids, without sentence marks) for ``estimate``."""
    fwd = extsort.CountSorter(tmp_dir, fwd_path.name, 4 * order)
    rev = extsort.CountSorter(tmp_dir, rev_path.name, 4 * order)
    pad = [counts.be(counts.KID_PAD)] * (order - 1)
    bos = counts.be(counts.ID_BOS + 1)
    eos = counts.be(counts.ID_EOS + 1)
    packed: Dict[int, bytes] = {}
    for ids, weight in sequences:
        row = pad + [bos]
        for i in ids:
            b = packed.get(i)
            if b is None:
                b = counts.be(i + 1)
                packed[i] = b
            row.append(b)
        row += [eos] + pad
        for start in range(len(row) - order + 1):
            window = row[start : start + order]
            fwd.add_counted(b"".join(window), weight)
            rev.add_counted(b"".join(reversed(window)), weight)
    extsort.write_counts(fwd_path, fwd.sorted_counts(), 4 * order)
    extsort.write_counts(rev_path, rev.sorted_counts(), 4 * order)


def spelling_words(data_dir: Path, tag: str, sources: Sequence[str], min_count: int = 2) -> List[str]:
    """The word types the character model learns from: every type seen ``min_count`` times or
    more in the model's own sources (not only its vocabulary, and nothing of other sources)."""
    types = counts.TypeList.read(counts_dir(data_dir, tag) / "types.tsv")
    indices = [types.sources.index(s) for s in sources]
    return [key for i, key in enumerate(types.keys) if types.total(i, indices) >= min_count]


def build_char_model(
    words: Iterable[str], order: int, work: Path, cutoffs: Sequence[int] = (1, 1, 2, 2), prune: float = 0.0
) -> estimate.NgramModel:
    """A character n-gram model of word types: every type counts once."""
    work.mkdir(parents=True, exist_ok=True)
    fwd = work / "char.fwd"
    rev = work / "char.rev"
    write_windows(((char_symbols(w), 1) for w in words), order, fwd, rev, work)
    model = estimate.estimate(fwd, rev, order, CHAR_SYMBOLS, work / "est", "mkn", cutoffs)
    os.unlink(fwd)
    os.unlink(rev)
    if prune > 0.0 and order > 1:
        model = estimate.entropy_prune(model, prune)
    return model


# --------------------------------------------------------------------------------------------
# Writing a model file and its manifest
# --------------------------------------------------------------------------------------------


def licence_summary(records: Sequence[Dict[str, object]]) -> Dict[str, object]:
    """What the classes and licences of the counted sources mean for the model file, under the
    project's data policy (owner decision of 2026-12-24)."""
    spdx = sorted({str(r.get("licence_spdx") or r.get("licence") or "UNKNOWN") for r in records})
    used = sorted({str(r.get("pack", "UNKNOWN")) for r in records})
    classes = sorted({str(r.get("class", "UNKNOWN")) for r in records})
    note = (
        "The model is a statistical summary (counts of word sequences turned into probabilities) of the listed "
        "sources. It holds no sentence of any source. "
    )
    if "internal" in used:
        licence = "NONE"
        status = "internal experiment: never shipped, never committed"
        note += (
            "It counted a source of class internal (text approved for internal aggregate research only), "
            "so it is an experiment: distribution of statistics derived from that text is not established."
        )
    elif len(used) > 1:
        licence = "NONE"
        status = "experiment: pooled from several packs, never shipped"
        note += (
            "It pools sources of several packs into one file, which the data policy does not allow for a shipped "
            "model: packs are combined only at run time. It exists to measure what the separation costs."
        )
    elif used == ["open-sa"]:
        licence = "CC-BY-SA-4.0"
        status = "pack open-sa: ships only as its own CC BY-SA 4.0 pack"
        note += (
            "All sources are CC BY-SA 4.0, so this file is distributed as CC BY-SA 4.0 data in its own pack, with "
            "its manifest, the attributions below and the licence text. It is never merged into another file."
        )
    else:
        licence = "CC-BY-4.0"
        status = "pack base: can ship in the default build"
        note += (
            "All sources allow redistribution and derived data with attribution at most. The file is offered under "
            "CC BY 4.0 with the attributions below."
        )
    return {
        "packs": used,
        "classes": classes,
        "source_licences": spdx,
        "model_licence": licence,
        "status": status,
        "note": note,
        "attributions": sorted({str(r.get("attribution")) for r in records if r.get("attribution")}),
    }


def limits_by_order(options: Dict[str, object], *names: str) -> List[int]:
    """The larger of the named per-order limits of a build, for orders 1 to the model order."""
    order = int(options["order"])  # type: ignore[arg-type]
    out = [1] * order
    for name in names:
        for k, value in enumerate(list(options.get(name) or [])[:order]):  # type: ignore[call-overload]
            out[k] = max(out[k], int(value))
    return out


def smallest_ngram_count(options: Dict[str, object]) -> int:
    return min(limits_by_order(options, "cutoffs", "min_counts")[1:] or [0])


def name_filter_record(mode: str) -> Dict[str, object]:
    if mode == "off":
        return {"mode": "off"}
    return {
        "mode": mode,
        "rule": "an n-gram of two or more words is not stored if "
        + ("it contains a name word" if mode == "any" else "two adjacent words are both name words")
        + ", or if a word follows an honorific",
        "name_words": "tools/dict-pipeline/sources/packs/names/names.tsv.gz, evidence " + ", ".join(NAME_EVIDENCE),
        "name_words_sha256": sha256_of(NAMES_FILE),
        "honorifics": list(HONORIFICS),
    }


def command_line(argv: Sequence[str]) -> str:
    """The command as it is recorded in a manifest: the data directory is written as DATA, because the path on the
    build machine is nobody's business and changes nothing in the output. The same holds for the lists of words
    and n-grams a builder hands in (LIST): the manifest records their size and hash, not where they lie."""
    out: List[str] = ["python3", "-B", "tools/lm/lmbuild.py", "--data-dir", "DATA"]
    lists = ("--exclude-words", "--remove-ngrams")
    skip = False
    for arg in argv:
        if skip:
            skip = False
        elif arg == "--data-dir":
            skip = True
        elif arg in lists:
            out += [arg, "LIST"]
            skip = True
        elif arg.startswith(tuple(name + "=" for name in lists)):
            out.append(arg.split("=", 1)[0] + "=LIST")
        elif not arg.startswith("--data-dir="):
            out.append(shlex.quote(arg))
    return " ".join(out)


def build_commands(built: BuiltModel, command: Optional[str]) -> List[str]:
    """Every command that leads from the raw downloads to the model file.

    ``prepare`` is recorded for all sources, not only for those of the model: a sentence that is held out for
    evaluation in any source is left out of the training slice of every other source, so the slices of one pack
    are those that were made when all packs were prepared together (``dropped_held_out_elsewhere`` in the source
    statistics counts the sentences this removed)."""
    sources = " ".join("--source %s" % s for s in built.options["sources"])  # type: ignore[union-attr]
    return [
        command_line(["prepare", "--pack", "all", "--fleurs-dir", "FLEURS"]),
        command_line(["count", "--tag", str(built.options["counts_tag"]), *sources.split()]),
        command_line(["docfreq", "--tag", str(built.options["counts_tag"]), *sources.split()]),
        command or "NOT_RECORDED",
    ]


def write_model_file(
    data_dir: Path,
    built: BuiltModel,
    model: estimate.NgramModel,
    name: str,
    char_model: Optional[estimate.NgramModel],
    layout: int = aklm.LAYOUT_COLUMNS,
    prob_bits: int = 8,
    bow_bits: int = 8,
    extra: Optional[Dict[str, object]] = None,
    out_dir: Optional[Path] = None,
    mixture_weight: Optional[float] = None,
    command: Optional[str] = None,
    levels: int = 256,
) -> Dict[str, object]:
    registry = load_sources(data_dir)
    out_dir = out_dir or output_dir(data_dir, registry, built.options["sources"])  # type: ignore[arg-type]
    out_dir.mkdir(parents=True, exist_ok=True)
    sources = [source_record(data_dir, registry[s]) for s in built.options["sources"] if s in registry]  # type: ignore[union-attr]
    meta = {
        "name": name,
        "format": "AKLM/1",
        "order": model.order,
        "vocab_size": model.vocab_size,
        "ngrams": model.counts(),
        "sources": [s["id"] for s in sources],
        "packs": licence_summary(sources)["packs"],
        "licence": licence_summary(sources)["model_licence"],
    }
    char_table = None
    char_order = 0
    if char_model is not None:
        char_table = aklm.encode_table(char_model, aklm.LAYOUT_COLUMNS, 8, 8)
        char_order = char_model.order
    data = aklm.write_model(
        model,
        built.vocabulary.words,
        built.vocabulary.surfaces,
        char_table,
        char_order,
        layout,
        prob_bits,
        bow_bits,
        meta,
        mixture_weight,
        levels=levels,
    )
    path = out_dir / (name + ".aklm")
    path.write_bytes(data)
    manifest: Dict[str, object] = {
        "name": name,
        "file": path.name,
        "format": "AKLM/1",
        "created": datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "sha256": hashlib.sha256(data).hexdigest(),
        "size_bytes": len(data),
        "size_gzip_bytes": len(gzip.compress(data, 9)),
        "layout": "byte columns" if layout == aklm.LAYOUT_COLUMNS else "bit-packed rows",
        "probability_bits": prob_bits,
        "codebook_levels": levels if prob_bits == 8 else None,
        "backoff_bits": bow_bits,
        "order": model.order,
        "vocab_size": model.vocab_size,
        "ngrams": model.counts(),
        "character_model": None if char_model is None else {"order": char_model.order, "ngrams": char_model.counts()},
        "options": {k: v for k, v in built.options.items() if k != "request"},
        "estimation": model.info,
        "sources": sources,
        "licences": licence_summary(sources),
        "mixture_weight": mixture_weight,
        "build_commands": build_commands(built, command),
        "reconstruction_guard": {
            "longest_ngram_words": model.order,
            "smallest_count_of_a_stored_ngram_of_two_or_more_words": smallest_ngram_count(built.options),
            "smallest_count_by_order": limits_by_order(built.options, "cutoffs", "min_counts"),
            "smallest_number_of_documents_by_order": limits_by_order(built.options, "min_documents"),
            "smallest_count_of_a_vocabulary_word": built.options["min_word_count"],
            "smallest_number_of_documents_of_a_vocabulary_word": built.options.get("min_word_documents", 1),
            "smallest_number_of_groups_by_order": limits_by_order(built.options, "min_groups"),
            "smallest_number_of_groups_of_a_vocabulary_word": built.options.get("min_word_groups", 1),
            "ngrams_on_the_removal_list": built.options.get("removed_ngrams", 0),
            "of_those_listed_by_the_builder": built.options.get("listed_ngrams", 0),
            "words_kept_out_of_the_vocabulary_by_a_list": built.options.get("excluded_words", 0),
            "person_name_filter": name_filter_record(str(built.options.get("name_filter", "off"))),
            "numbers": "every number is the class token <num> and every word in Latin letters <foreign> before "
            "counting, so no digit, address, identifier or URL is stored",
            "note": "counts are occurrences in the training slices; a document is a wiki page or, for sources "
            "without pages, a line of the source; a group is a set of documents that belong together (the "
            "documents of one author), for sources that name one; exact duplicate sentences are removed within each source before "
            "counting; a limit of order 1 other than the vocabulary limits is not applied; entropy pruning removes "
            "further n-grams",
        },
        "normalisation": "tools/lm/lmtext.py (NFC, DevanagariTextNormalizer port, class tokens <num> and <foreign>)",
        "held_out": "dev and test sentences are chosen by a blake2b-64 hash of the sentence (2 % each, 10 % each for "
        "small sources) and are never counted; a sentence held out in one source is dropped from every other",
        "benchmark_filter": "sentences sharing %d consecutive tokens with a benchmark reference are removed"
        % corpus.LEAK_WINDOW,
    }
    if extra:
        manifest.update(extra)
    (out_dir / (name + ".manifest.json")).write_text(
        json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8"
    )
    return manifest


# --------------------------------------------------------------------------------------------
# PACK.json: the manifest of the language-model files of one pack (data policy, contract C5)
# --------------------------------------------------------------------------------------------


def write_pack(data_dir: Path, pack: str, version: str, names: Sequence[str], licence_text: Path) -> Dict[str, object]:
    """Writes ``PACK.json`` and ``LICENSE`` into ``lm/packs/<pack>/`` for the models ``names`` of that folder.

    Refuses a model whose manifest names a source of another pack, so a pack never describes data computed from
    another licence group."""
    info = packs().get(pack)
    if info is None or info.get("class") == "internal":
        raise SystemExit("%s is not a pack that can be distributed" % pack)
    folder = data_dir / "lm" / "packs" / pack
    files: List[Dict[str, object]] = []
    sources: Dict[str, Dict[str, object]] = {}
    licence = ""
    for name in names:
        manifest = json.loads((folder / (name + ".manifest.json")).read_text(encoding="utf-8"))
        data = (folder / manifest["file"]).read_bytes()
        if hashlib.sha256(data).hexdigest() != manifest["sha256"]:
            raise SystemExit("%s does not match its manifest" % manifest["file"])
        summary = manifest["licences"]
        if summary["packs"] != [pack]:
            raise SystemExit("%s was built from packs %s, not from %s alone" % (name, summary["packs"], pack))
        licence = licence or summary["model_licence"]
        if summary["model_licence"] != licence:
            raise SystemExit("the models of one pack must have one licence")
        guard = manifest["reconstruction_guard"]
        files.append({
            "file": manifest["file"],
            "kind": "word n-gram language model, AKLM/1",
            "sha256": manifest["sha256"],
            "size_bytes": manifest["size_bytes"],
            "order": manifest["order"],
            "vocab_size": manifest["vocab_size"],
            "ngrams": manifest["ngrams"],
            "mixture_weight": manifest.get("mixture_weight"),
            "sources": [s["id"] for s in manifest["sources"]],
            "build_commands": manifest.get("build_commands"),
            "reconstruction_guard": guard,
        })
        for record in manifest["sources"]:
            sources[record["id"]] = {
                "id": record["id"],
                "url": record.get("url"),
                "licence": record.get("licence"),
                "licence_spdx": record.get("licence_spdx"),
                "attribution": record.get("attribution"),
                "sha256": record.get("raw_sha256"),
                "date": record.get("raw_date"),
                "file": record.get("raw_file"),
            }
    if not files:
        raise SystemExit("a pack needs at least one model")
    text = licence_text.read_bytes()
    (folder / "LICENSE").write_bytes(text)
    attributions = sorted({str(s["attribution"]) for s in sources.values() if s.get("attribution")})
    document: Dict[str, object] = {
        "id": pack,
        "component": "language-model",
        "version": version,
        "class": info.get("class"),
        "licence_spdx": licence,
        "licence_file": "LICENSE",
        "licence_file_sha256": hashlib.sha256(text).hexdigest(),
        "attribution": "Akshar Nepali language model, pack %s. Derived from: %s" % (pack, " ".join(attributions)),
        "sources": [sources[key] for key in sorted(sources)],
        "files": files,
        "note": "Built only from the sources listed here. No file of this pack holds data computed from a source "
        "of another pack; packs are combined when the keyboard runs (AksharMixtureLanguageModel).",
    }
    (folder / "PACK.json").write_text(json.dumps(document, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    return document


# --------------------------------------------------------------------------------------------
# Evaluation on text (the in-memory, unquantised model)
# --------------------------------------------------------------------------------------------


def read_ids(path: Path, vocabulary: counts.Vocabulary, limit: Optional[int] = None) -> Iterator[List[int]]:
    index = vocabulary.index
    with path.open(encoding="utf-8") as handle:
        for number, line in enumerate(handle):
            if limit is not None and number >= limit:
                return
            yield [index.get(lmtext.word_key(token), counts.ID_UNK) for token in line.split()]


def record_reconstruction(manifest_path: Path, result: Dict[str, object], removals: Path, rounds: int) -> None:
    """Writes the reconstruction test and the targeted removals into a model's manifest."""
    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    guard = manifest.setdefault("reconstruction_guard", {})
    listed = removals.read_bytes() if removals.is_file() else b""
    guard["targeted_removal"] = {
        "rule": "after a build the reconstruction test runs on the finished file; for every span that comes "
        "out of one document only, the longest stored n-gram that ends at its last chosen word is put on a "
        "removal list; the model is built again without any n-gram that contains a listed one, until no such "
        "span is left",
        "rounds": rounds,
        "ngrams_removed": len(listed.splitlines()),
        "list_sha256": hashlib.sha256(listed).hexdigest(),
    }
    guard.setdefault("reconstruction_test", {})["top_%d" % result["choices_per_step"]] = result
    manifest_path.write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


def dev_perplexity(data_dir: Path, built: BuiltModel, model: estimate.NgramModel, sources: Sequence[str]) -> Dict[str, float]:
    def sentences() -> Iterator[List[int]]:
        for source in sources:
            yield from read_ids(data_dir / "corpus" / source / "dev.txt", built.vocabulary)

    return estimate.perplexity(model, sentences())


# --------------------------------------------------------------------------------------------
# The test fixture: a tiny model of sentences written for the tests, with expected values
# --------------------------------------------------------------------------------------------

FIXTURE_DIR = TOOL_DIR / "fixture"
FIXTURE_SOURCE = "fixture"
FIXTURE_MODELS = (
    ("tiny-columns", aklm.LAYOUT_COLUMNS, 8, 8),
    ("tiny-bits", aklm.LAYOUT_BITS, 16, 8),
)
FIXTURE_WORDS = (
    "\u092d\u093e\u0924", "\u0917\u0930\u094d\u200d\u092f\u094b", "\u0917\u0930\u094d\u092f\u094b",
    "\u200d\u092d\u093e\u200c\u0924", "\u0968\u0966", "2026", "1,250.50", "WiFi", "\u0915\u0916\u0917", "<num>",
    "<foreign>", "<unk>", "<s>", "", "\u0964", "\u092d\u093e\u0924a", "a1", "\u200d",
)
FIXTURE_TEXTS = (
    "\u092e 2026 \u092e\u093e WiFi router \u0915\u093f\u0928\u094d\u091b\u0941\u0964 \u0924\u093f\u092e\u0940 \u0906\u0909\u0901\u091b\u094c? \u0939\u094b!",
    "\u0967,\u0968\u0969,\u096a\u096b\u096c.\u096d\u096e \u0930\u0941\u092a\u0948\u092f\u093e\u0901 \u0930 \u096b\u0914\u0901 \u0926\u093f\u0928",
    "Facebook\u092e\u093e \u2018\u0918\u0930\u2019, (\u092c\u093e\u091f\u094b) - \u0916\u0947\u0924; \u0921\u093e. \u0936\u0930\u094d\u092e\u093e \u0906\u090f\u0965",
    "\u0917\u0930\u094d\u200d\u092f\u094b \u0917\u0930\u094d\u092f\u094b \u200c\u200d \u0936\u094d\u0930\u0940\u092e\u093e\u0928\u094d\u200c\u0932\u0947 \u0915\u093c\u093e\u0928\u0941\u0928 \u0958\u093e\u0928\u0941\u0928",
    "\u0915\u093f\u0924\u093e\u092c\u0915\u094b  \u0928\u093e\u092e\t\u0915\u0947 \u0939\u094b |\u0920\u093f\u0915 \u091b\n\u0905\u0930\u094d\u0915\u094b \u092a\u0919\u094d\u0915\u094d\u0924\u093f",
)
FIXTURE_UNKNOWN = ("\u0915\u093f\u0924\u093e\u092c\u0939\u0930\u0942", "\u0915\u094d\u0915\u094d\u0915\u094d", "\u0918\u0930\u092e\u093e")


def fixture_files(work: Path) -> Dict[str, bytes]:
    """Builds the fixture from ``fixture/sentences.txt`` and returns every fixture file by name.

    The fixture pins the pipeline (the bytes must not change by accident) and gives the Kotlin
    reader values to agree with: ``tiny.expected.tsv`` holds, for both layouts, word ids,
    probabilities of every word of the held-out sentences as the Python reference reader
    computes them from the file, the same from the unquantised model, unknown-word scores and
    predictions.
    """
    data_dir = work / "data"
    tokenizer = lmtext.Tokenizer()
    lines = (FIXTURE_DIR / "sentences.txt").read_text(encoding="utf-8").split("\n")
    corpus.prepare_source(FIXTURE_SOURCE, lines, data_dir / "corpus" / FIXTURE_SOURCE, set(), tokenizer, 10)
    count(data_dir, "fixture", [FIXTURE_SOURCE], quiet=True)
    built = build_base(data_dir, "fixture", "tiny", 3, 40, [FIXTURE_SOURCE], "mkn", (1, 1, 1), quiet=True)
    words = spelling_words(data_dir, "fixture", [FIXTURE_SOURCE])
    char_model = build_char_model(words, 3, model_dir(data_dir, "tiny") / "char", (1, 1, 1))
    dev = [line.split() for line in (data_dir / "corpus" / FIXTURE_SOURCE / "dev.txt").read_text("utf-8").split("\n")]
    dev = [tokens for tokens in dev if tokens]
    files: Dict[str, bytes] = {}
    rows = [
        "# Expected values of the fixture models. Written by: python3 -B tools/lm/lmbuild.py fixture",
        "# W file word id | P file prefix word ln-prob-from-file ln-prob-unquantised (prefix '-' is the sentence start,",
        "# word '</s>' the sentence end) | U file prefix word unknown-word-ln-prob | T file prefix id:ln-prob ...",
        "# K escaped-text tokens: the tokens of a text, sentences separated by ' / ' (\\t and \\n are escaped)",
    ]
    raw_lines = [line for line in lines if line][:40] + list(FIXTURE_TEXTS)
    for text in raw_lines:
        sentences = [tokenizer.tokenize(s) for s in lmtext.split_sentences(lmtext.nfc(text))]
        tokens = " / ".join(" ".join(s) for s in sentences if s)
        rows.append("K\t%s\t%s" % (text.replace("\t", "\\t").replace("\n", "\\n"), tokens))
    for name, layout, prob_bits, bow_bits in FIXTURE_MODELS:
        char_table = aklm.encode_table(char_model, aklm.LAYOUT_COLUMNS, 8, 8)
        meta = {"name": name, "format": "AKLM/1", "order": 3, "sources": [FIXTURE_SOURCE], "licence": "Apache-2.0"}
        data = aklm.write_model(
            built.model, built.vocabulary.words, built.vocabulary.surfaces, char_table, 3, layout, prob_bits,
            bow_bits, meta,
        )
        files[name + ".aklm"] = data
        reader = aklm.AklmModel(data)
        for word in FIXTURE_WORDS + tuple(built.vocabulary.surfaces[5:12]):
            rows.append("W\t%s\t%s\t%d" % (name, word, reader.word_id(word)))
        worst = 0.0
        seen = set()
        for tokens in dev:
            state = reader.start_state
            context = [counts.ID_BOS]
            for position, token in enumerate(tokens + [lmtext.EOS]):
                prefix = " ".join(tokens[:position]) or "-"
                if (prefix, token) not in seen:
                    seen.add((prefix, token))
                    word_id = reader.EOS if token == lmtext.EOS else reader.word_id(token)
                    from_file = reader.log_prob(state, word_id)
                    exact = math.log(built.model.prob(context[-2:], word_id))
                    worst = max(worst, abs(from_file - exact))
                    rows.append("P\t%s\t%s\t%s\t%.9f\t%.9f" % (name, prefix, token, from_file, exact))
                    if position in (0, 2) and (prefix, "") not in seen:
                        seen.add((prefix, ""))
                        for unknown in FIXTURE_UNKNOWN:
                            score = reader.unknown_word_log_prob(state, unknown)
                            rows.append("U\t%s\t%s\t%s\t%.9f" % (name, prefix, unknown, score))
                        top = " ".join("%d:%.9f" % item for item in reader.predict(state, 8))
                        rows.append("T\t%s\t%s\t%s" % (name, prefix, top))
                if token != lmtext.EOS:
                    word_id = reader.word_id(token)
                    state = reader.next_state(state, word_id)
                    context.append(word_id)
        rows.append("# %s: largest |file - unquantised| over the P rows: %.6f" % (name, worst))
    files["tiny.expected.tsv"] = ("\n".join(rows) + "\n").encode("utf-8")
    return files


def write_fixture() -> None:
    import tempfile

    with tempfile.TemporaryDirectory() as tmp:
        files = fixture_files(Path(tmp))
    for name, data in files.items():
        (FIXTURE_DIR / name).write_bytes(data)
        log("fixture/%s: %d bytes" % (name, len(data)))


# --------------------------------------------------------------------------------------------
# Command line
# --------------------------------------------------------------------------------------------


def main(argv: Optional[List[str]] = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawTextHelpFormatter)
    parser.add_argument("--data-dir", type=Path, default=os.environ.get("AKSHAR_LING_DATA"), required=False)
    sub = parser.add_subparsers(dest="command", required=True)
    def add_selection(sub_parser: argparse.ArgumentParser) -> None:
        sub_parser.add_argument(
            "--pack", "--group", action="append", dest="pack", help="pack of sources.json (base, open-sa, internal) or all"
        )
        sub_parser.add_argument("--source", action="append", help="one more source (or resource) id")
        sub_parser.add_argument("--without", action="append", help="a source (or resource) id to leave out")

    p = sub.add_parser("prepare", help="normalise, filter and split raw sources")
    add_selection(p)
    p.add_argument("--fleurs-dir", type=Path, default=os.environ.get("AKSHAR_FLEURS_DIR"))
    p = sub.add_parser("count", help="count word types and 4-gram windows of prepared sources")
    p.add_argument("--tag", required=True)
    add_selection(p)
    sub.add_parser("fixture", help="rewrite tools/lm/fixture (the tiny test models and their expected values)")
    p = sub.add_parser("weight", help="store the weight of a finished model in a run-time mixture")
    p.add_argument("--model", required=True, help="model file, relative to <data-dir>/lm")
    p.add_argument("--weight", required=True, type=float, help="fitted on development text against the other packs")
    p = sub.add_parser("build", help="estimate, prune and write one model")
    p.add_argument("--tag", required=True)
    p.add_argument("--name", required=True)
    p.add_argument(
        "--base", help="name of the cached unpruned model to start from (default: --name); lets several pruning\n"
        "levels and layouts share one estimation")
    p.add_argument("--order", type=int, default=3)
    p.add_argument("--vocab", type=int, default=120000)
    add_selection(p)
    p.add_argument("--smoothing", choices=estimate.SMOOTHINGS, default="mkn")
    p.add_argument("--cutoffs", default=DEFAULT_CUTOFFS, help="smallest count kept, for orders 1,2,3,4")
    p.add_argument("--experiment", action="store_true", help="allow a pooled model or lower cut-offs (never shipped)")
    p.add_argument("--min-count", default="", help="smallest number of occurrences of a stored n-gram, orders 1,2,3,4")
    p.add_argument("--min-df", default="", help="smallest number of documents of a stored n-gram, orders 1,2,3,4")
    p.add_argument("--min-word-df", type=int, default=1, help="smallest number of documents of a vocabulary word")
    p.add_argument(
        "--min-groups", default="",
        help="smallest number of groups of documents (authors) of a stored n-gram, orders 1,2,3,4; one source only",
    )
    p.add_argument("--min-word-groups", type=int, default=1, help="smallest number of groups of a vocabulary word")
    p.add_argument(
        "--exclude-words", type=Path,
        help="a file of words, one a line, that never enter the vocabulary (the manifest records how many, not which)",
    )
    p.add_argument(
        "--remove-ngrams", type=Path,
        help="a file of n-grams, model words separated by spaces, one a line: none of them is stored, nor any\n"
        "n-gram that contains one. It is used beside the list --guard-rounds makes and is never changed.",
    )
    p.add_argument(
        "--guard-unit", choices=reconstruct.UNITS, default="document",
        help="what a span must not come out of alone in the reconstruction test: one document or one group",
    )
    p.add_argument(
        "--guard-rounds", type=int, default=0,
        help="run the reconstruction test on the finished file and rebuild without the n-grams that "
        "carry single-document spans, at most this many times",
    )
    p.add_argument(
        "--reconstruction-test", action="store_true",
        help="run the reconstruction test on the finished file and record it in the manifest (always "
        "done for a file made from an estimation that has a removal list)",
    )
    p.add_argument("--names", choices=NAME_FILTERS, default="off", help="person-name filter for n-grams")
    p.add_argument("--mixture-weight", type=float, help="weight of this model in a run-time mixture")
    p.add_argument("--prune", type=float, default=0.0, help="entropy pruning threshold")
    p.add_argument("--layout", type=int, choices=(1, 2), default=1)
    p.add_argument("--prob-bits", type=int, choices=(8, 16), default=8)
    p.add_argument("--bow-bits", type=int, choices=(8, 16), default=8)
    p.add_argument(
        "--code-levels", type=int, default=256,
        help="codebook entries the 8-bit codes may use (16, 32, 64 or 128 measure 4 to 7-bit codes)",
    )
    p.add_argument("--char-order", type=int, default=4)
    p.add_argument("--char-prune", type=float, default=0.0)
    p = sub.add_parser("docfreq", help="count in how many documents every n-gram of prepared sources occurs")
    p.add_argument("--tag", required=True)
    add_selection(p)
    p = sub.add_parser("pack", help="write PACK.json and LICENSE for the models of one pack")
    p.add_argument("--pack", required=True)
    p.add_argument("--version", required=True)
    p.add_argument("--model", action="append", required=True, help="name of a model in lm/packs/<pack>/")
    p.add_argument("--licence-text", type=Path, required=True, help="file with the full text of the pack's licence")
    args = parser.parse_args(argv)
    if args.command == "fixture":
        write_fixture()
        return 0
    if args.data_dir is None:
        parser.error("--data-dir (or AKSHAR_LING_DATA) is required")
    data_dir = Path(args.data_dir)
    if args.command == "pack":
        document = write_pack(data_dir, args.pack, args.version, args.model, args.licence_text)
        log("pack %s %s: %d files, %d sources, %s" % (
            args.pack, args.version, len(document["files"]), len(document["sources"]), document["licence_spdx"]))  # type: ignore[arg-type]
        return 0
    if args.command == "weight":
        path = data_dir / "lm" / args.model
        manifest_path = path.with_name(path.name[: -len(".aklm")] + ".manifest.json")
        data = aklm.with_mixture_weight(path.read_bytes(), args.weight)
        path.write_bytes(data)
        manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
        manifest["mixture_weight"] = args.weight
        manifest["sha256"] = hashlib.sha256(data).hexdigest()
        manifest["size_bytes"] = len(data)
        manifest["size_gzip_bytes"] = len(gzip.compress(data, 9))
        commands = manifest.get("build_commands") or []
        line = "python3 -B tools/lm/lmbuild.py --data-dir DATA weight --model %s --weight %r" % (args.model, args.weight)
        manifest["build_commands"] = [c for c in commands if " weight --model " not in c] + [line]
        manifest_path.write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        log("%s: mixture weight %s, %d bytes, sha256 %s" % (args.model, args.weight, len(data), manifest["sha256"]))
        return 0
    registry = load_sources(data_dir)
    chosen = select_sources(registry, args.pack, args.source, args.without)
    if args.command == "prepare":
        if args.fleurs_dir is None:
            parser.error("--fleurs-dir (or AKSHAR_FLEURS_DIR) is required: the benchmark overlap filter needs it")
        prepare(data_dir, chosen, Path(args.fleurs_dir))
    elif args.command == "count":
        count(data_dir, args.tag, chosen)
    elif args.command == "docfreq":
        document_frequency(data_dir, args.tag, chosen)
    elif args.command == "build":
        used = packs_of(registry, chosen)
        if len(used) > 1 and "internal" not in used and not args.experiment:
            parser.error("sources of several packs (%s) may only be pooled with --experiment" % ", ".join(used))
        cutoffs = [int(x) for x in args.cutoffs.split(",")]
        if min(cutoffs[1:] or [MIN_NGRAM_COUNT]) < MIN_NGRAM_COUNT and not args.experiment:
            parser.error("n-grams of order 2 and above need a count of %d or more (--cutoffs)" % MIN_NGRAM_COUNT)
        base = args.base or args.name
        min_counts = [int(x) for x in args.min_count.split(",")] if args.min_count else []
        min_documents = [int(x) for x in args.min_df.split(",")] if args.min_df else []
        min_groups = [int(x) for x in args.min_groups.split(",")] if args.min_groups else []
        # A removal list belongs to the cached estimation: --guard-rounds makes it from nothing (so
        # a build is repeatable); a later build that shares the estimation with --base keeps it.
        removals = model_dir(data_dir, base) / "removals.txt"
        if args.guard_rounds > 0 and removals.is_file():
            removals.unlink()
        use_removals = args.guard_rounds > 0 or removals.is_file()
        out_dir = output_dir(data_dir, registry, chosen)
        if args.experiment and "internal" not in used:
            out_dir = data_dir / "lm" / "experiments"
        rounds = 0
        while True:
            built = build_base(
                data_dir, args.tag, base, args.order, args.vocab, chosen, args.smoothing, cutoffs,
                min_counts=min_counts, min_documents=min_documents, min_word_documents=args.min_word_df,
                names=args.names, removals=removals if use_removals else None,
                min_groups=min_groups, min_word_groups=args.min_word_groups,
                excluded_words=args.exclude_words, listed_ngrams=args.remove_ngrams,
            )
            model = built.model
            if args.prune > 0.0 and args.order > 1:
                model = estimate.entropy_prune(model, args.prune)
                log("%s: pruned to %s" % (args.name, model.counts()))
            char_model = None
            if args.char_order > 0:
                words = spelling_words(data_dir, args.tag, built.options["sources"])  # type: ignore[arg-type]
                char_model = build_char_model(
                    words, args.char_order, model_dir(data_dir, base) / "char", prune=args.char_prune
                )
            dev: Dict[str, object] = dict(dev_perplexity(data_dir, built, model, built.options["sources"]))  # type: ignore[arg-type]
            if not dev["events"]:  # sources that arrive already split have no development slice here
                dev["perplexity"] = dev["perplexity_known_words"] = None
            manifest = write_model_file(
                data_dir, built, model, args.name, char_model, args.layout, args.prob_bits, args.bow_bits,
                {"dev": dict(dev, data="dev.txt of every source of the model, unquantised probabilities")},
                out_dir=out_dir,
                mixture_weight=args.mixture_weight,
                command=command_line(sys.argv[1:] if argv is None else argv),
                levels=args.code_levels,
            )
            log("%s: %d bytes, gzip %d, dev perplexity %s, OOV %.2f%%" % (
                args.name, manifest["size_bytes"], manifest["size_gzip_bytes"],
                "none (no dev slice)" if dev["perplexity"] is None else "%.1f" % dev["perplexity"],  # type: ignore[str-format]
                100 * dev["oov_rate"]))  # type: ignore[operator]
            guarding = args.guard_rounds > 0
            wanted = args.reconstruction_test or (use_removals and not args.experiment)
            if not guarding and not wanted:
                break
            found: List[Tuple[int, ...]] = []
            result = reconstruct.reconstruction_test(
                aklm.AklmModel((out_dir / (args.name + ".aklm")).read_bytes()),
                reconstruct.model_sources(data_dir, manifest, args.guard_unit),
                removals=found if guarding else None,
                unit=args.guard_unit,
            )
            log("%s: reconstruction round %d: longest run %d words, %d spans, %d from one document" % (
                args.name, rounds, result["longest_run_words"], result["spans_recovered"],
                result["spans_recovered_from_one_document"]))
            rounds_file = removals.with_name("removals.rounds")
            if not guarding:
                # a file made from a guarded estimation (pruned, repacked) is tested again, once
                done = int(rounds_file.read_text()) if rounds_file.is_file() else 0
                record_reconstruction(out_dir / (args.name + ".manifest.json"), result, removals, done)
                if not result["passed"]:
                    log("%s: THE RECONSTRUCTION TEST FAILS" % args.name)
                break
            if result["passed"] or rounds >= args.guard_rounds or not found:
                rounds_file.write_text("%d\n" % rounds)
                record_reconstruction(out_dir / (args.name + ".manifest.json"), result, removals, rounds)
                if not result["passed"]:
                    log("%s: THE RECONSTRUCTION TEST FAILS after %d rounds" % (args.name, rounds))
                break
            rounds += 1
            words = built.vocabulary.words
            listed = set(removals.read_text(encoding="utf-8").splitlines()) if removals.is_file() else set()
            listed.update(" ".join(words[i] for i in ngram) for ngram in found)
            removals.write_text("".join(line + "\n" for line in sorted(listed)), encoding="utf-8")
    return 0


if __name__ == "__main__":
    sys.exit(main())
