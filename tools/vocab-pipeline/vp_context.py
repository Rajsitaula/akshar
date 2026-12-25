#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Contextual evidence from running text (part of stages 9 and 10).

Reads the ``train`` and ``dev`` splits of the prepared corpora (never ``test``) and writes, per
word: how often it was seen, how many different words stand directly before and after it, in how
many text chunks it occurs, how often a Nepali function word is its neighbour, and in what kind
of sentence it stands. A sentence is called Nepali, Hindi, Maithili or Sanskrit by the function
words it contains; a sentence without any of them is undetermined. A word that is only ever seen
in sentences of another language is positive evidence that it is used as that language. A word
seen in both is shared vocabulary and nothing is held against it.

Context does not prove correctness: a misspelling stands in good sentences too.
"""

from __future__ import annotations

import re
import sys
from pathlib import Path
from typing import Dict, FrozenSet, Iterator, List, Tuple

import vp_common as vc
import vp_normalize as vn

_DICT_PIPELINE = Path(__file__).resolve().parents[1] / "dict-pipeline"
if str(_DICT_PIPELINE) not in sys.path:
    sys.path.insert(0, str(_DICT_PIPELINE))

import audit_lexicon  # noqa: E402

CONTEXT_VERSION = "2"
SPLITS = ("train.txt", "dev.txt")
CHUNK_LINES = 5000
TOKEN = re.compile("[\u0900-\u0963\u0971-\u097f\u200c\u200d]+")

COLUMNS = ("word", "n", "left_distinct", "right_distinct", "chunks", "function_word_neighbour", "in_nepali",
           "in_hindi", "in_maithili", "in_sanskrit", "in_undetermined")


def nepali_function_words() -> FrozenSet[str]:
    """Closed-class Nepali words: the lists of the first audit (written from the grammar skill)."""
    groups = audit_lexicon.basic_words()
    words = set()
    for name in ("pronoun_paradigm", "particles_conjunctions_adverbs", "postpositions"):
        words.update(groups[name])
    words.update("""छ छन् छु छौ छौँ छैन छैनन् हो हुन् होइन थियो थिए थिइन् थिएन भएको भएका भएकी भयो भए भएर हुन्छ हुन्छन् हुँदैन
        हुने हुन गर्न गर्ने गरेको गरेका गरेकी गरी गरे गर्छ गर्छन् गरिएको गरिने भने भन्ने भनेर भन्दै रहेको रहेका रहेकी छिन् हुँ""".split())
    # Words Hindi, Maithili or Sanskrit share as function words prove nothing either way.
    words -= {"न", "त", "या", "वा", "तथा", "कि", "है", "हो", "ल", "के", "को", "का", "की", "एक", "जो", "यदि", "आज", "अब", "जब", "तब"}
    return frozenset(vn.normalize(w)[0] for w in words)


NEPALI = nepali_function_words()
HINDI = frozenset(audit_lexicon.HINDI_FUNCTION_WORDS) | frozenset("था थे हूँ हूं हो रहा रही रहे गया गई गए ने पर".split())
HINDI = HINDI - NEPALI - {"हो", "पर", "गए", "रही"}
MAITHILI = frozenset("अछि छथि छल छलाह छै केँ सँ मे एहि ओहि हुनक हमर अहाँ नहि गेल भेल कएल करैत अपन एकटा ओ".split()) - NEPALI
SANSKRIT = frozenset("च एव इति अस्ति भवति तु अपि तस्य तत्र यदा तदा किम् अहम् त्वम् सः तत् यत् स्म वा अथ".split())
_SANSKRIT_END = ("\u0903", "म्", "त्")


def classify(tokens: List[str]) -> str:
    """N Nepali, H Hindi, M Maithili, S Sanskrit, U undetermined."""
    nep = hin = mai = san = 0
    for t in tokens:
        if t in NEPALI:
            nep += 1
        elif t in HINDI:
            hin += 1
        elif t in MAITHILI:
            mai += 1
        elif t in SANSKRIT or t.endswith(_SANSKRIT_END):
            san += 1
    if nep and nep >= hin + mai:
        return "N"
    if hin >= 2 and hin > nep and hin >= mai:
        return "H"
    if mai >= 2 and mai > nep:
        return "M"
    if not nep and not hin and not mai and len(tokens) >= 4 and san >= max(3, (2 * len(tokens) + 4) // 5):
        return "S"
    return "U"


def corpus_files(run: vc.Run) -> List[Path]:
    files: List[Path] = []
    if run.corpus.exists():
        for folder in sorted(p for p in run.corpus.iterdir() if p.is_dir()):
            for name in SPLITS:
                if (folder / name).exists():
                    files.append(vc.guard(folder / name))
    return files


def token_lines(files: List[Path]) -> Iterator[Tuple[str, str, str, str, str]]:
    """(word, left, right, sentence class, chunk id) for every token of the files."""
    norm = vn.normalize
    cache: Dict[str, str] = {}
    for fi, path in enumerate(files):
        with vc.open_read(path) as f:
            for ln, line in enumerate(f):
                toks = TOKEN.findall(line)
                if not toks:
                    continue
                out: List[str] = []
                for t in toks:
                    w = cache.get(t)
                    if w is None:
                        w = norm(t)[0]
                        if len(cache) < 400000:
                            cache[t] = w
                    if w:
                        out.append(w)
                if not out:
                    continue
                cls = classify(out)
                chunk = f"{fi}.{ln // CHUNK_LINES}"
                last = len(out) - 1
                for i, w in enumerate(out):
                    yield (w, out[i - 1] if i else "^", out[i + 1] if i < last else "$", cls, chunk)


def aggregate(sorted_rows: Iterator[List[str]]) -> Iterator[List[object]]:
    """One row per word from token rows sorted by word; memory is bounded by one word's neighbours."""
    word = None
    n = fw = 0
    left: set = set()
    right: set = set()
    chunks: set = set()
    cls = {"N": 0, "H": 0, "M": 0, "S": 0, "U": 0}

    def row() -> List[object]:
        return [word, n, len(left), len(right), len(chunks), fw, cls["N"], cls["H"], cls["M"], cls["S"], cls["U"]]

    for r in sorted_rows:
        if r[0] != word:
            if word is not None:
                yield row()
            word, n, fw = r[0], 0, 0
            left, right, chunks = set(), set(), set()
            cls = {"N": 0, "H": 0, "M": 0, "S": 0, "U": 0}
        n += 1
        left.add(r[1])
        right.add(r[2])
        chunks.add(r[4])
        cls[r[3]] += 1
        if r[1] in NEPALI or r[2] in NEPALI:
            fw += 1
    if word is not None:
        yield row()


def run_stage(run: vc.Run, force: bool = False) -> Dict[str, object]:
    import json

    files = corpus_files(run)
    key_text = CONTEXT_VERSION + Path(__file__).read_text(encoding="utf-8")
    key_text += "".join(f"{p}:{p.stat().st_size}:{int(p.stat().st_mtime)}" for p in files)
    key = f"{vc.stable_hash(key_text) % (16 ** 12):012x}"
    cached = run.cache / "context" / f"context.{key}.tsv"
    cached_stats = cached.with_suffix(".json")
    target = run.work / "context.tsv"
    if cached.exists() and cached_stats.exists() and not force:
        stats = json.loads(cached_stats.read_text(encoding="utf-8"))
        stats["reused_from_cache"] = True
    else:
        cached.parent.mkdir(parents=True, exist_ok=True)
        sink = vc.SortSink(run.tmp, memory="900M", stable=False)
        tokens = 0
        classes = {"N": 0, "H": 0, "M": 0, "S": 0, "U": 0}
        for t in token_lines(files):
            sink.row(t)
            tokens += 1
            classes[t[3]] += 1
            if tokens % 10000000 == 0:
                vc.log(f"context: {tokens} tokens")
        words = 0
        with vc.Writer(cached) as out:
            for r in aggregate(sink.sorted_rows()):
                out.row(r)
                words += 1
        stats = {
            "files": [str(p.relative_to(run.root)) for p in files], "tokens": tokens, "words": words,
            "tokens_by_sentence_class": {"nepali": classes["N"], "hindi": classes["H"], "maithili": classes["M"],
                                         "sanskrit": classes["S"], "undetermined": classes["U"]},
            "chunk_lines": CHUNK_LINES, "reused_from_cache": False,
        }
        vc.write_json(cached_stats, stats)
    if target.exists() or target.is_symlink():
        target.unlink()
    target.symlink_to(cached)
    run.write_stats("context", stats)
    return stats
