#!/usr/bin/env python3
# Copyright 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Alignment and voice-typing metrics. Definitions are in ``benchmarks/voice/README.md``."""

from __future__ import annotations

import functools
import random
import unicodedata
from dataclasses import dataclass
from typing import Dict, FrozenSet, List, NamedTuple, Optional, Sequence, Set, Tuple

import voice_normalize as vn

BOOTSTRAP_SEED = 20261223
BOOTSTRAP_RESAMPLES = 2000
MAX_JOIN = 4


class Op(NamedTuple):
    """One alignment step. ``kind`` is ok, sub, del, ins, join, split or var.

    ``i`` and ``j`` are the start indices in reference and hypothesis; ``n`` and ``m`` are the
    number of reference and hypothesis items consumed.
    """

    kind: str
    i: int
    j: int
    n: int
    m: int


Variants = Dict[Tuple[str, ...], FrozenSet[Tuple[str, ...]]]


def variant_table(groups: Sequence[Sequence[str]]) -> Variants:
    """Lookup from a normalised reference span to the spans accepted in its place.

    ``groups`` are lists of equally valid written forms; a form may be more than one word.
    """
    table: Dict[Tuple[str, ...], Set[Tuple[str, ...]]] = {}
    for group in groups:
        forms = sorted({tuple(vn.words(form)) for form in group} - {()})
        for form in forms:
            table.setdefault(form, set()).update(f for f in forms if f != form)
    return {key: frozenset(value) for key, value in table.items() if value}


def align(ref: Sequence[str], hyp: Sequence[str], boundaries: bool = False,
          variants: Optional[Variants] = None) -> List[Op]:
    """Levenshtein alignment with unit costs and a fixed tie-break.

    The table is filled from the start and traced back from the end. Among equal-cost
    predecessors the order of preference is: diagonal (match or substitution), variant, join,
    split, deletion, insertion. A variant step (cost 0) matches a reference span against an
    accepted form of exactly that span. With ``boundaries=True``, joining 2 to ``MAX_JOIN``
    reference words into one identical hypothesis word, or splitting one into several, costs
    nothing.

    Without ``boundaries`` or ``variants`` only a diagonal band is filled, widened until it is
    at least as wide as the distance. Every optimal path lies inside such a band, so the result
    is the same as for the full table.
    """
    width = max(abs(len(ref) - len(hyp)), 8)
    if boundaries or variants:
        width = max(len(ref), len(hyp))
    while True:
        distance, back = _fill(ref, hyp, boundaries, width, variants)
        if distance <= width or width >= max(len(ref), len(hyp)):
            break
        width *= 2
    ops: List[Op] = []
    i, j = len(ref), len(hyp)
    while i or j:
        step_here = back[i][j]
        assert step_here is not None
        kind, n, m = step_here
        i, j = i - n, j - m
        ops.append(Op(kind, i, j, n, m))
    ops.reverse()
    return ops


_OK, _SUB, _DEL, _INS = ("ok", 1, 1), ("sub", 1, 1), ("del", 1, 0), ("ins", 0, 1)


def _fill(ref: Sequence[str], hyp: Sequence[str], boundaries: bool,
          width: int, variants: Optional[Variants] = None) -> Tuple[int, list]:
    rows, cols = len(ref), len(hyp)
    far = 1 << 30
    cost: List[List[int]] = []
    back: List[list] = []
    for i in range(rows + 1):
        here = [far] * (cols + 1)
        steps: list = [None] * (cols + 1)
        cost.append(here)
        back.append(steps)
        above = cost[i - 1] if i else here
        item = ref[i - 1] if i else None
        for j in range(max(0, i - width), min(cols, i + width) + 1):
            if not i and not j:
                here[0] = 0
                continue
            best, step = far, None
            if i and j:
                if item == hyp[j - 1]:
                    best, step = above[j - 1], _OK
                else:
                    best, step = above[j - 1] + 1, _SUB
                if variants:
                    for key, forms in variants.items():
                        n = len(key)
                        if n > i or tuple(ref[i - n:i]) != key:
                            continue
                        for form in sorted(forms):
                            m = len(form)
                            if m <= j and tuple(hyp[j - m:j]) == form \
                                    and cost[i - n][j - m] < best:
                                best, step = cost[i - n][j - m], ("var", n, m)
                if boundaries:
                    for k in range(2, min(MAX_JOIN, i) + 1):
                        if "".join(ref[i - k:i]) == hyp[j - 1] and cost[i - k][j - 1] < best:
                            best, step = cost[i - k][j - 1], ("join", k, 1)
                    for k in range(2, min(MAX_JOIN, j) + 1):
                        if "".join(hyp[j - k:j]) == item and above[j - k] < best:
                            best, step = above[j - k], ("split", 1, k)
            if i and above[j] + 1 < best:
                best, step = above[j] + 1, _DEL
            if j and here[j - 1] + 1 < best:
                best, step = here[j - 1] + 1, _INS
            here[j] = best
            steps[j] = step
    return cost[rows][cols], back


class Counts(NamedTuple):
    sub: int
    ins: int
    delete: int
    ref: int

    @property
    def errors(self) -> int:
        return self.sub + self.ins + self.delete


def count_ops(ops: Sequence[Op], ref_length: int) -> Counts:
    kinds = [op.kind for op in ops]
    return Counts(kinds.count("sub"), kinds.count("ins"), kinds.count("del"), ref_length)


def rate(errors: int, total: int) -> Optional[float]:
    return errors / total if total else None


@functools.lru_cache(maxsize=4)
def bootstrap_weights(clusters: int, resamples: int = BOOTSTRAP_RESAMPLES,
                      seed: int = BOOTSTRAP_SEED) -> List[List[int]]:
    """Cluster indices for each resample. Uses only ``random()``, stable across Python 3."""
    rng = random.Random(seed)
    return [[int(rng.random() * clusters) for _ in range(clusters)] for _ in range(resamples)]


def bootstrap_ci(pairs: Sequence[Tuple[float, int]], clusters: Sequence[str]) -> Optional[dict]:
    """95% percentile interval for sum(numerator) / sum(denominator).

    Utterances sharing a cluster key (the same prompt read several times) are resampled
    together. With unique keys this is the ordinary utterance bootstrap.
    """
    sums: Dict[str, List[float]] = {}
    for (num, den), key in zip(pairs, clusters):
        entry = sums.setdefault(key, [0.0, 0.0])
        entry[0] += num
        entry[1] += den
    items = list(sums.values())
    if len(items) < 2:
        return None
    nums = [item[0] for item in items]
    dens = [item[1] for item in items]
    values = []
    for draw in bootstrap_weights(len(items)):
        den = sum(map(dens.__getitem__, draw))
        if den:
            values.append(sum(map(nums.__getitem__, draw)) / den)
    if not values:
        return None
    values.sort()
    last = len(values) - 1
    return {"low": values[round(0.025 * last)], "high": values[round(0.975 * last)]}


# Spelling ----------------------------------------------------------------------------------

_MATRAS = set("\u093a\u093b\u093e\u093f\u0940\u0941\u0942\u0943\u0944\u0945\u0946\u0947"
              "\u0948\u0949\u094a\u094b\u094c")
_SIGNS = _MATRAS | set("\u0900\u0901\u0902\u0903\u093c\u0951\u0952\u0953\u0954\u0962\u0963")
SUFFIXES = tuple(sorted(
    ("हरू", "हरु", "लाई", "बाट", "सँग", "देखि", "सम्म", "द्वारा", "भित्र", "बाहिर", "तिर", "ले",
     "को", "का", "की", "मा", "नै", "पनि", "चाहिँ", "मात्र", "भन्दा"),
    key=len, reverse=True))


def strip_suffixes(word: str) -> str:
    """Remove trailing case markers and particles, keeping at least one character of stem."""
    changed = True
    while changed:
        changed = False
        for suffix in SUFFIXES:
            if word.endswith(suffix) and len(word) > len(suffix):
                word, changed = word[: -len(suffix)], True
                break
    return word


def near_miss(ref: str, hyp: str) -> str:
    """Category of a substituted word pair; the first test that matches wins."""
    def same(rules: Sequence[str]) -> bool:
        return vn.apply_rules(ref, rules) == vn.apply_rules(hyp, rules)

    if same(("remove_zero_width",)):
        return "zero_width_only"
    if same(("fold_vowel_length",)):
        return "hrasva_dirgha_only"
    if same(("fold_nasals",)):
        return "nasal_sign_only"
    drop = lambda word, chars: "".join(c for c in word if c not in chars)
    if drop(ref, "\u0901\u0902") == drop(hyp, "\u0901\u0902"):
        return "nasal_sign_only"
    if drop(ref, "\u094d\u200c\u200d") == drop(hyp, "\u094d\u200c\u200d"):
        return "halant_conjunct_only"
    if drop(ref, _MATRAS) == drop(hyp, _MATRAS):
        return "matra_only"
    if strip_suffixes(ref) == strip_suffixes(hyp):
        return "suffix_marker_only"
    return "other"


# Unicode -----------------------------------------------------------------------------------

def code_point_key(word: str) -> str:
    """Key that ignores normalisation form, zero-width characters and dependent-sign order."""
    word = unicodedata.normalize("NFC", word).translate({ord(c): None for c in vn.ZERO_WIDTH})
    out: List[str] = []
    run: List[str] = []
    for ch in word:
        if ch in _SIGNS:
            run.append(ch)
            continue
        out.extend(sorted(run))
        run = []
        out.append(ch)
    out.extend(sorted(run))
    return "".join(out)


def unicode_difference(ref: str, hyp: str) -> Optional[str]:
    """Why two words with the same key differ in code points, or ``None`` if identical."""
    if ref == hyp:
        return None
    nfc_ref, nfc_hyp = unicodedata.normalize("NFC", ref), unicodedata.normalize("NFC", hyp)
    if nfc_ref == nfc_hyp:
        return "nfc_only"
    if vn.apply_rules(nfc_ref, ("remove_zero_width",)) == \
            vn.apply_rules(nfc_hyp, ("remove_zero_width",)):
        return "zero_width_only"
    return "mark_order"


# Repetition --------------------------------------------------------------------------------

def adjacent_repeats(tokens: Sequence[str], size: int) -> Dict[Tuple[str, ...], int]:
    """Count places where a unigram (size 1) or bigram (size 2) is immediately repeated."""
    found: Dict[Tuple[str, ...], int] = {}
    for i in range(len(tokens) - 2 * size + 1):
        unit = tuple(tokens[i:i + size])
        if unit == tuple(tokens[i + size:i + 2 * size]) and (size == 1 or unit[0] != unit[1]):
            found[unit] = found.get(unit, 0) + 1
    return found


def hallucinated_repeats(ref: Sequence[str], hyp: Sequence[str]) -> List[str]:
    """Adjacent repeated words or bigrams in ``hyp`` beyond those the reference has."""
    extra: List[str] = []
    for size in (1, 2):
        expected = adjacent_repeats(ref, size)
        for unit, count in sorted(adjacent_repeats(hyp, size).items()):
            extra.extend([" ".join(unit)] * max(0, count - expected.get(unit, 0)))
    return extra


# Punctuation -------------------------------------------------------------------------------

@dataclass
class MarkCount:
    tp: int = 0
    fp: int = 0
    fn: int = 0

    def scores(self) -> dict:
        precision = rate(self.tp, self.tp + self.fp)
        recall = rate(self.tp, self.tp + self.fn)
        f1 = rate(2 * self.tp, 2 * self.tp + self.fp + self.fn)
        return {"tp": self.tp, "fp": self.fp, "fn": self.fn, "reference": self.tp + self.fn,
                "precision": precision, "recall": recall, "f1": f1}


def punctuation_counts(ref: str, hyp: str, totals: Dict[str, MarkCount]) -> None:
    """Add one utterance to ``totals``: marks compared after each aligned word pair."""
    ref_words, ref_lead, ref_after = vn.words_and_marks(ref)
    hyp_words, hyp_lead, hyp_after = vn.words_and_marks(hyp)

    def add(expected: Sequence[str], got: Sequence[str]) -> None:
        for mark in vn.PUNCT_MARKS:
            want, have = expected.count(mark), got.count(mark)
            totals[mark].tp += min(want, have)
            totals[mark].fp += max(0, have - want)
            totals[mark].fn += max(0, want - have)

    add(ref_lead, hyp_lead)
    for op in align(ref_words, hyp_words):
        add(ref_after[op.i] if op.n else (), hyp_after[op.j] if op.m else ())


def doubled_punctuation(text: str) -> int:
    """Runs of two or more sentence marks, with or without spaces between them."""
    for alias, mark in vn.MARK_ALIASES.items():
        text = text.replace(alias, mark)
    compact = "".join(text.split())
    runs, length = 0, 0
    for ch in compact + " ":
        if ch in vn.PUNCT_MARKS:
            length += 1
        else:
            runs += length > 1
            length = 0
    return runs


# Named entities ----------------------------------------------------------------------------

def phrase_count(phrase: Sequence[str], tokens: Sequence[str]) -> int:
    """Occurrences of a phrase in ``tokens``; the last word may carry case markers."""
    size = len(phrase)
    if not size:
        return 0
    found = 0
    for i in range(len(tokens) - size + 1):
        window = list(tokens[i:i + size])
        if window[:-1] != list(phrase[:-1]):
            continue
        last = window[-1]
        if last == phrase[-1] or strip_suffixes(last) == strip_suffixes(phrase[-1]):
            found += 1
    return found


def is_devanagari(word: str) -> bool:
    return any("\u0900" <= c <= "\u097f" for c in word)


def is_latin(word: str) -> bool:
    return any("a" <= c.lower() <= "z" for c in word)


def is_checkable_word(word: str) -> bool:
    """A word the Nepali word list can judge: Devanagari letters and signs only."""
    return bool(word) and all("\u0900" <= c <= "\u097f" for c in word) \
        and not any("०" <= c <= "९" for c in word)


def load_lexicon(path: str) -> Set[str]:
    """One word per line, or TSV with the word first. Lines starting with ``#`` are skipped."""
    entries: Set[str] = set()
    with open(path, encoding="utf-8") as handle:
        for line in handle:
            if line.startswith("#"):
                continue
            word = line.split("\t", 1)[0].strip()
            entries.update(vn.words(word))
    if not entries:
        raise ValueError(f"word list is empty: {path}")
    return entries
