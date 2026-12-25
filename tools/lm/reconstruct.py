#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Reconstruction test of a finished language model file.

The question: can the text a model was counted from be regenerated from the model alone? The test
plays the reader of the file against the training slices. A start is a stored context: the
sentence start, any vocabulary word, or any stored n-gram of up to ``order - 1`` words. From a
start the model is followed greedily (the most probable next word of the state, or one of the
``top`` most probable) and the test counts how many words in a row of a training sentence come
out. Because a state is a function of the last ``order - 1`` words, walking the training text and
asking at every position whether the model would have chosen the word that follows finds every
such run without generating anything.

Reported: the longest run in words (start words included), the number of different spans of
``span`` words that came out, and how many of those occur in one document only. The same counts
are given for spans made of chosen words alone, without the start words the attacker supplied.
Only lengths and counts are written, never text. The test fails when a span of ``span`` words
from a single document comes out, start words included.

    python3 tools/lm/reconstruct.py --data-dir DIR --model lm/packs/base/ne-base-3g.aklm
"""

from __future__ import annotations

import argparse
import json
from bisect import insort
import struct
import sys
from pathlib import Path
from typing import Dict, Iterable, Iterator, List, Optional, Sequence, Tuple

sys.path.insert(0, str(Path(__file__).resolve().parent))

import aklm  # noqa: E402

DEFAULT_SPAN = 8
# What a span must not come out of alone: one document, or one group of documents (the documents
# of one author; ``train.groups`` of a source that names groups).
UNITS = ("document", "group")
MAX_SPANS = 2_000_000
STATE_CACHE = 1_500_000

UNKNOWN = aklm.AklmModel.UNKNOWN
BOS = aklm.AklmModel.BOS
END_AND_CLASSES = (aklm.AklmModel.EOS, aklm.AklmModel.NUM, aklm.AklmModel.FOREIGN, UNKNOWN)


class GreedyReader:
    """The ``top`` most probable next symbols of a state, exactly, from the stored tables."""

    def __init__(self, model: aklm.AklmModel, top: int = 1) -> None:
        self.model = model
        self.table = model.table
        self.top = top
        offset, size = model.sections[b"TOPU"]
        count = struct.unpack_from("<I", model.data, offset)[0]
        if 4 + 3 * count > size:
            raise aklm.FormatError("bad top unigram section")
        self.top_unigrams = [
            int.from_bytes(model.data[offset + 4 + 3 * i : offset + 7 + 3 * i], "little") for i in range(count)
        ]
        self._ranked: Dict[Tuple[int, int], List[Tuple[float, int]]] = {}
        self._choices: Dict[int, Tuple[int, ...]] = {}
        self._next: Dict[int, int] = {}

    def _children(self, k: int, node: int) -> List[Tuple[float, int]]:
        """Continuations of entry ``node`` of order ``k``, most probable first."""
        table = self.table
        rows = [
            (-table.log_prob_at(k + 1, entry), table.word(k + 1, entry))
            for entry in range(table.begin(k, node), table.begin(k, node + 1))
        ]
        rows.sort()
        return rows

    def _ranked_children(self, k: int, node: int) -> List[Tuple[float, int]]:
        key = (k, node)
        rows = self._ranked.get(key)
        if rows is None:
            rows = self._ranked[key] = self._children(k, node)
        return rows

    def choices(self, state: int) -> Tuple[int, ...]:
        """The ``top`` most probable next symbols of ``state`` (never the sentence start), ties
        by lower id: what a scan of the whole vocabulary would give."""
        found = self._choices.get(state)
        if found is not None:
            return found
        table = self.table
        top = self.top
        ids = self.model.unpack_state(state)
        higher: List[Tuple[int, int]] = []  # (order of the children, context entry) of longer contexts
        scored: List[Tuple[float, int]] = []
        best: List[float] = []  # the ``top`` lowest costs so far, sorted
        backoff = 0.0

        def add(cost: float, word: int) -> None:
            scored.append((cost, word))
            if len(best) < top or cost < best[-1]:
                insort(best, cost)
                del best[top:]

        def seen(word: int) -> bool:
            for order, parent in higher:
                if table.find_child(order, parent, word) >= 0:
                    return True
            return False

        for start in range(len(ids)):
            context = ids[start:]
            k = len(context)
            node = table.find_node(context)
            if node < 0 or k >= table.order:
                continue
            rows = self._children(k, node) if not higher else self._ranked_children(k, node)
            for cost, word in rows:
                cost -= backoff
                if len(best) == top and cost > best[-1]:
                    break  # sorted: nothing further can enter
                if not seen(word):
                    add(cost, word)
            higher.append((k + 1, node))
            backoff += table.log_bow_at(k, node)
        # The list is in the order of the probabilities before quantisation, so stored scores
        # only never rise along it: stop at the first one that cannot enter any more.
        exhausted = True
        for word in self.top_unigrams:
            cost = -table.log_prob_at(1, word) - backoff
            if len(best) == top and cost > best[-1]:
                exhausted = False
                break
            if not seen(word):
                add(cost, word)
        if exhausted and len(self.top_unigrams) < table.count[1] - aklm.SPECIAL_COUNT:
            # rare: the list ran out, or its end ties with words outside it; look at every word
            listed = set(self.top_unigrams)
            for word in range(aklm.SPECIAL_COUNT, table.count[1]):
                if word not in listed:
                    cost = -table.log_prob_at(1, word) - backoff
                    if not (len(best) == top and cost > best[-1]) and not seen(word):
                        add(cost, word)
        for word in END_AND_CLASSES:
            if not seen(word):
                add(-table.log_prob_at(1, word) - backoff, word)
        scored.sort()
        result = tuple(word for _, word in scored[:top])
        self._choices[state] = result
        return result

    def next_state(self, state: int, word: int) -> int:
        key = (state << 21) | word
        found = self._next.get(key)
        if found is None:
            if len(self._next) >= STATE_CACHE:
                self._next.clear()
            found = self._next[key] = self.model.next_state(state, word)
        return found


def read_sentences(train_file: Path, docs_file: Path) -> Iterator[Tuple[List[str], str]]:
    with train_file.open(encoding="utf-8") as text, docs_file.open(encoding="utf-8") as docs:
        for line in text:
            yield line.split(), docs.readline().strip()


def sentence_runs(
    reader: GreedyReader, ids: Sequence[int], floor: int
) -> List[Tuple[int, int, int]]:
    """Runs of one training sentence that come out of the model: (position, words in the run,
    start words supplied). Runs shorter than ``floor`` words may be left out."""
    model = reader.model
    table = reader.table
    context_words = max(model.order - 1, 0)
    n = len(ids)
    # hit[p]: from the state of the true history, the model chooses the word at p
    hit = [False] * n
    state = model.start_state
    for p, word in enumerate(ids):
        if word != UNKNOWN and word in reader.choices(state):
            hit[p] = True
        state = reader.next_state(state, word)
    run = [0] * (n + 1)  # run[p]: words that come out in a row from position p
    for p in range(n - 1, -1, -1):
        run[p] = run[p + 1] + 1 if hit[p] else 0
    found: List[Tuple[int, int, int]] = []
    if run[0]:
        found.append((0, run[0], 0))  # from the sentence start, no start word supplied
    for i in range(n):
        if ids[i] == UNKNOWN:
            continue
        for given in range(1, context_words + 1):
            if i + given > n:
                break
            synced = min(i + context_words, n)
            if synced - i + run[synced] < floor:
                continue
            start = ids[i : i + given]
            if UNKNOWN in start or (given > 1 and table.find_node(start) < 0):
                continue
            state = 0
            for word in start:
                state = reader.next_state(state, word)
            p = i + given
            while p < synced and ids[p] != UNKNOWN and ids[p] in reader.choices(state):
                state = reader.next_state(state, ids[p])
                p += 1
            found.append((i, p - i + (run[p] if p == synced else 0), given))
    return found


def removal_candidates(
    reader: GreedyReader,
    ids: Sequence[int],
    runs: Sequence[Tuple[int, int, int]],
    single: Dict[Tuple[int, ...], List[object]],
    span: int,
) -> List[Tuple[int, ...]]:
    """One stored n-gram of two or more words for every single-document span of these runs: the
    longest stored n-gram that ends at the last chosen word of the span. Without it the model no
    longer chooses that word there, which cuts every span that contains the position."""
    table = reader.table
    order = table.order
    out: List[Tuple[int, ...]] = []
    for i, length, given in runs:
        cut = -1  # last position of this run that is already cut
        for j in range(i, i + length - span + 1):
            entry = single.get(tuple(ids[j : j + span]))
            if entry is None or entry[2] or cut >= max(j, i + given):
                continue
            for p in range(j + span - 1, max(j, i + given) - 1, -1):
                chosen = None
                for words in range(min(order, p - i + 1), 1, -1):
                    ngram = list(ids[p - words + 1 : p + 1])
                    if table.find_node(ngram) >= 0:
                        chosen = tuple(ngram)
                        break
                if chosen is not None:
                    out.append(chosen)
                    cut = p
                    break
    return out


def reconstruction_test(
    model: aklm.AklmModel,
    sources: Sequence[Tuple[Path, Path]],
    top: int = 1,
    span: int = DEFAULT_SPAN,
    removals: Optional[List[Tuple[int, ...]]] = None,
    unit: str = "document",
) -> Dict[str, object]:
    """Runs of training text that come out of ``model``. ``sources``: (train.txt, train.docs), or
    (train.txt, train.groups) with the ``unit`` "group": a span then counts as coming from one
    place when all the documents it occurs in belong to one group. The result keeps the key
    names that say "document" and names the unit.

    When ``removals`` is a list, the stored n-grams whose removal cuts the single-document spans
    are appended to it (``removal_candidates``)."""
    reader = GreedyReader(model, top)
    word_ids: Dict[str, int] = {}
    longest = longest_chosen = 0
    histogram: Dict[int, int] = {}
    spans: Dict[Tuple[int, ...], List[object]] = {}  # source number, document, in several, chosen only
    flagged: List[Tuple[int, int]] = []  # source number, line number of sentences with a long run
    spans_full = False
    sentences = tokens_seen = 0

    def ids_of(tokens: Iterable[str]) -> List[int]:
        out = []
        for token in tokens:
            word = word_ids.get(token)
            if word is None:
                word = word_ids[token] = model.word_id(token)
            out.append(word)
        return out

    for number, (train_file, docs_file) in enumerate(sources):
        for line, (tokens, _) in enumerate(read_sentences(train_file, docs_file)):
            ids = ids_of(tokens)
            sentences += 1
            tokens_seen += len(ids)
            long_run = False
            for i, length, given in sentence_runs(reader, ids, min(longest + 1, span, 4)):
                if length > longest:
                    longest = length
                if length - given > longest_chosen:
                    longest_chosen = length - given
                if length >= 4:
                    histogram[length] = histogram.get(length, 0) + 1
                if length >= span and not spans_full:
                    long_run = True
                    for j in range(i, i + length - span + 1):
                        entry = spans.setdefault(tuple(ids[j : j + span]), [0, "", False, False])
                        if j >= i + given:
                            entry[3] = True
                    spans_full = len(spans) >= MAX_SPANS
            if long_run:
                flagged.append((number, line))

    # In how many documents does every span that came out occur?
    if spans:
        for number, (train_file, docs_file) in enumerate(sources):
            for tokens, document in read_sentences(train_file, docs_file):
                if len(tokens) < span:
                    continue
                ids = ids_of(tokens)
                for j in range(len(ids) - span + 1):
                    seen = spans.get(tuple(ids[j : j + span]))
                    if seen is None:
                        continue
                    if not seen[0]:
                        seen[0], seen[1] = number + 1, document
                    elif (seen[0], seen[1]) != (number + 1, document):
                        seen[2] = True
    single = sum(1 for entry in spans.values() if not entry[2])
    chosen = sum(1 for entry in spans.values() if entry[3])
    chosen_single = sum(1 for entry in spans.values() if entry[3] and not entry[2])
    if removals is not None and single:
        wanted = set(flagged)
        for number, (train_file, docs_file) in enumerate(sources):
            for line, (tokens, _) in enumerate(read_sentences(train_file, docs_file)):
                if (number, line) in wanted:
                    ids = ids_of(tokens)
                    removals.extend(removal_candidates(reader, ids, sentence_runs(reader, ids, span), spans, span))
    return {
        "method": "greedy walk of the finished file from every stored start, compared with the training slices",
        "choices_per_step": top,
        "unit": unit,
        "span_words": span,
        "sentences": sentences,
        "tokens": tokens_seen,
        "longest_run_words": longest,
        "starts_by_run_length": {str(length): histogram[length] for length in sorted(histogram)},
        "spans_recovered": len(spans),
        "spans_recovered_from_one_document": single,
        "longest_run_of_chosen_words": longest_chosen,
        "spans_of_chosen_words_only": chosen,
        "spans_of_chosen_words_only_from_one_document": chosen_single,
        "span_list_truncated": spans_full,
        "class_tokens": "<num> and <foreign> count as words; an unknown word ends a run",
        "passed": single == 0,
    }


def model_sources(data_dir: Path, manifest: Dict[str, object], unit: str = "document") -> List[Tuple[Path, Path]]:
    if unit not in UNITS:
        raise ValueError("unknown unit: " + unit)
    if unit == "group" and len(manifest["sources"]) != 1:  # type: ignore[arg-type]
        raise SystemExit("groups are compared within one source: a group can have documents in several")
    out = []
    for record in manifest["sources"]:  # type: ignore[union-attr]
        name = record["id"] if isinstance(record, dict) else record
        folder = data_dir / "corpus" / str(name)
        out.append((folder / "train.txt", folder / ("train.groups" if unit == "group" else "train.docs")))
    return out


def main(argv: Sequence[str] = ()) -> int:
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("--data-dir", required=True, type=Path)
    parser.add_argument("--model", required=True, help="model file, relative to the data directory")
    parser.add_argument("--top", type=int, default=1, help="choices per step (1 is greedy)")
    parser.add_argument("--span", type=int, default=DEFAULT_SPAN)
    parser.add_argument("--unit", choices=UNITS, default="document", help="one document, or one group of documents")
    parser.add_argument("--write-manifest", action="store_true", help="record the result in the manifest")
    args = parser.parse_args(list(argv) or None)
    path = args.data_dir / args.model
    manifest_path = path.with_name(path.name[: -len(".aklm")] + ".manifest.json")
    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    model = aklm.AklmModel(path.read_bytes())
    result = reconstruction_test(
        model, model_sources(args.data_dir, manifest, args.unit), args.top, args.span, unit=args.unit
    )
    result["model_sha256"] = manifest.get("sha256")
    if args.write_manifest:
        tests = manifest.setdefault("reconstruction_guard", {}).setdefault("reconstruction_test", {})
        tests["top_%d" % args.top + ("" if args.unit == "document" else "_by_group")] = result
        manifest_path.write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(result, ensure_ascii=False, indent=2))
    return 0 if result["passed"] else 1


if __name__ == "__main__":
    sys.exit(main())
