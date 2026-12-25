#!/usr/bin/env python3
# Copyright 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Count the sound confusions in the speech recogniser's output.

Input is a hypothesis file of the voice benchmark (``akshar.voice.hyp/1``). Only tuning data may
be used: the script refuses lines of a ``test`` split unless ``--allow-test-split`` is given.

Method, per stage:

1. Both texts are normalised with the scorer's ``normalized`` profile and aligned word by word
   with the scorer's own aligner (``benchmarks/voice/tools``). The substitutions, deletions and
   insertions of that alignment are the *word errors*.
2. Each run of adjacent errors is aligned again, character by character, with a symbol for the
   space between words. A nasal letter with its halanta before a stop (``ङ्`` before ``क``)
   counts as one nasal symbol, so it can be compared with ``ं`` and with another nasal letter.
3. Reference and hypothesis words that share aligned characters form a *group*. One word on each
   side is a substitution pair; several words on one side is a merge or a split.
4. In a group whose two sides are at least half the same, every character difference is counted
   as a confusion with its direction (reference to hypothesis). Groups that are less alike are
   "different word": their characters say nothing about how sounds are confused.

A confusion has a ``category`` (for example ``sibilant``), a ``ref`` and a ``hyp`` side (empty
when something was added or dropped), the number of times it occurs, the number of groups and
word errors it occurs in, and the number of groups where it is the only kind of difference.

Whether a word is in the lexicon is decided by the Kotlin ``word-coverage`` command (see
``coverage_report.py``), with the voice decoder's definition of "known".

The data file holds counts only, no words. It is evidence for general similarity weights and
nothing else: no word, sentence or n-gram of a benchmark reference may enter a dictionary, a
language model or a rule.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import sys
import unicodedata
from collections import Counter, defaultdict
from pathlib import Path
from typing import Any, Dict, List, Mapping, NamedTuple, Optional, Sequence, Set, Tuple

_HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(_HERE))
sys.path.insert(0, str(_HERE.parent.parent / "benchmarks" / "voice" / "tools"))

import coverage_report as cr  # noqa: E402
import voice_metrics as vm  # noqa: E402
import voice_normalize as vn  # noqa: E402

SCHEMA = "akshar.asr-confusions/1"
STAGES = ("raw", "decoder", "live", "punct")
# The normalised profile with joiners kept: the form a word is looked up in.
LOOKUP_RULES = tuple(r for r in vn.PROFILES["normalized"] if r != "remove_zero_width")
RELATED_THRESHOLD = 0.5

BOUNDARY = " "
VIRAMA = "\u094d"
NASAL_SIGNS = ("\u0902", "\u0901")  # ं ँ
VOWEL_SIGNS = frozenset(chr(c) for c in range(0x093E, 0x094D)) | {"\u0962", "\u0963"}
INDEPENDENT_VOWELS = frozenset(chr(c) for c in range(0x0904, 0x0915)) | {"\u0960", "\u0961"}
CONSONANTS = frozenset(chr(c) for c in range(0x0915, 0x093A)) \
    | frozenset(chr(c) for c in range(0x0958, 0x0960))
# A nasal letter and halanta before a stop is how ं is also written (पञ्चम वर्ण). The letter of
# another class (घन्टा for घण्टा) is the same kind of spelling, so it is one symbol too.

LENGTH_PAIRS = ({"ि", "ी"}, {"ु", "ू"}, {"इ", "ई"}, {"उ", "ऊ"})
_SIBILANTS = set("शषस")
_STOP_ROWS = ("कखगघ", "चछजझ", "टठडढ", "तथदध", "पफबभ")
_PLACE = {c: row for row, letters in enumerate(_STOP_ROWS) for c in letters}
_ASPIRATE_PAIRS = [set(row[0:2]) for row in _STOP_ROWS] + [set(row[2:4]) for row in _STOP_ROWS]
_NASAL_CONSONANTS = set("ङञणनम")
_STOPS = "".join(_STOP_ROWS)

SUFFIXES = vm.SUFFIXES


class Unit(NamedTuple):
    """One symbol of the character alignment."""

    text: str
    kind: str  # "C", "V" (independent vowel), "M" (vowel sign), "N" (nasal), "H", "B", "O"
    word: int


def units(words: Sequence[str]) -> List[Unit]:
    """The words of a span as alignment symbols, with a boundary symbol between words."""
    out: List[Unit] = []
    for index, word in enumerate(words):
        if index:
            out.append(Unit(BOUNDARY, "B", -1))
        i = 0
        while i < len(word):
            char = word[i]
            following = word[i + 2:i + 3]
            if char in _NASAL_CONSONANTS and word[i + 1:i + 2] == VIRAMA and following \
                    and following in _STOPS:
                out.append(Unit(char + VIRAMA, "N", index))
                i += 2
                continue
            if char in CONSONANTS:
                kind = "C"
            elif char in INDEPENDENT_VOWELS:
                kind = "V"
            elif char in VOWEL_SIGNS:
                kind = "M"
            elif char in NASAL_SIGNS:
                kind = "N"
            elif char == VIRAMA:
                kind = "H"
            else:
                kind = "O"
            out.append(Unit(char, kind, index))
            i += 1
    return out


def consonant_category(ref: str, hyp: str) -> str:
    """The family of one consonant substitution; the first family that matches."""
    pair = {ref, hyp}
    if pair <= _SIBILANTS:
        return "sibilant"
    if pair == {"ब", "व"}:
        return "ba_va"
    if pair == {"न", "ण"}:
        return "na_nna"
    if pair <= _NASAL_CONSONANTS:
        return "nasal_consonant"
    if pair in _ASPIRATE_PAIRS:
        return "aspiration"
    if ref in _PLACE and hyp in _PLACE:
        row_a, row_b = _PLACE[ref], _PLACE[hyp]
        column_a, column_b = _STOP_ROWS[row_a].index(ref), _STOP_ROWS[row_b].index(hyp)
        if {row_a, row_b} == {2, 3}:
            return "dental_retroflex" if column_a == column_b else "dental_retroflex_and_manner"
        if row_a == row_b:
            return "voicing" if column_a % 2 == column_b % 2 else "voicing_and_aspiration"
        return "place_of_articulation"
    if pair <= set("रलडढ"):
        return "liquid_or_flap"
    if pair <= set("छसश"):
        return "affricate_sibilant"
    return "other_consonant"


def _bare_nasal(a: Unit, b: Unit) -> bool:
    """A nasal conjunct symbol on one side and a full nasal letter on the other."""
    return a.kind == "N" and len(a.text) == 2 and b.text in _NASAL_CONSONANTS


def _substitution_cost(a: Unit, b: Unit) -> float:
    if a.text == b.text:
        return 0.0
    if a.kind == "B" or b.kind == "B":
        return 100.0
    if _bare_nasal(a, b) or _bare_nasal(b, a):
        return 0.8 if a.text[0] == b.text[0] else 1.0
    if a.kind == b.kind:
        if a.kind == "C":
            return 0.8 if consonant_category(a.text, b.text) != "other_consonant" else 1.0
        return 0.8 if a.kind in ("M", "V", "N") else 1.0
    if {a.kind, b.kind} == {"M", "V"}:
        return 1.2
    return 2.5  # across classes a deletion and an insertion explain more


def _gap_cost(unit: Unit) -> float:
    return 0.6 if unit.kind == "B" else 1.0


def align_units(ref: Sequence[Unit], hyp: Sequence[Unit]) -> List[Tuple[Optional[int], Optional[int]]]:
    """Weighted Levenshtein alignment: pairs of indices, ``None`` for the missing side."""
    rows, cols = len(ref), len(hyp)
    cost = [[0.0] * (cols + 1) for _ in range(rows + 1)]
    back: List[List[str]] = [[""] * (cols + 1) for _ in range(rows + 1)]
    for i in range(1, rows + 1):
        cost[i][0], back[i][0] = cost[i - 1][0] + _gap_cost(ref[i - 1]), "d"
    for j in range(1, cols + 1):
        cost[0][j], back[0][j] = cost[0][j - 1] + _gap_cost(hyp[j - 1]), "i"
    for i in range(1, rows + 1):
        for j in range(1, cols + 1):
            best = cost[i - 1][j - 1] + _substitution_cost(ref[i - 1], hyp[j - 1])
            step = "s"
            delete = cost[i - 1][j] + _gap_cost(ref[i - 1])
            if delete < best - 1e-9:
                best, step = delete, "d"
            insert = cost[i][j - 1] + _gap_cost(hyp[j - 1])
            if insert < best - 1e-9:
                best, step = insert, "i"
            cost[i][j], back[i][j] = best, step
    pairs: List[Tuple[Optional[int], Optional[int]]] = []
    i, j = rows, cols
    while i or j:
        step = back[i][j]
        if step == "s":
            i, j = i - 1, j - 1
            pairs.append((i, j))
        elif step == "d":
            i -= 1
            pairs.append((i, None))
        else:
            j -= 1
            pairs.append((None, j))
    pairs.reverse()
    return pairs


def similarity(ref: str, hyp: str) -> float:
    """1 minus the code point edit distance over the longer length."""
    longest = max(len(ref), len(hyp))
    if not longest:
        return 1.0
    ops = vm.align(list(ref), list(hyp))
    return 1.0 - sum(op.kind != "ok" for op in ops) / longest


class Diff(NamedTuple):
    category: str
    ref: str
    hyp: str


def classify(ref: Sequence[Unit], hyp: Sequence[Unit],
             pairs: Sequence[Tuple[Optional[int], Optional[int]]]) -> List[Diff]:
    """The character differences of one aligned group, boundary symbols left out."""
    diffs: List[Diff] = []
    skip: Set[int] = set()
    for k, (i, j) in enumerate(pairs):
        if k in skip:
            continue
        a = ref[i] if i is not None else None
        b = hyp[j] if j is not None else None
        if (a and a.kind == "B") or (b and b.kind == "B"):
            continue
        if a and b:
            if a.text == b.text:
                continue
            if a.kind == "C" and b.kind == "C":
                diffs.append(Diff(consonant_category(a.text, b.text), a.text, b.text))
            elif a.kind in ("M", "V") and b.kind in ("M", "V"):
                if {a.text, b.text} in LENGTH_PAIRS:
                    name = "vowel_length"
                elif {a.text, b.text} == {"अ", "आ"}:
                    name = "a_aa_changed"
                else:
                    name = "vowel_quality"
                diffs.append(Diff(name, a.text, b.text))
            elif a.kind == "N" and b.kind == "N":
                if len(a.text) == len(b.text) == 2:
                    diffs.append(Diff(consonant_category(a.text[0], b.text[0]), a.text[0],
                                      b.text[0]))
                else:
                    diffs.append(Diff("nasal_spelling", a.text, b.text))
            elif _bare_nasal(a, b) or _bare_nasal(b, a):
                if a.text[0] != b.text[0]:
                    diffs.append(Diff(consonant_category(a.text[0], b.text[0]), a.text[0],
                                      b.text[0]))
                dropped = a.kind == "N"
                diffs.append(Diff(f"halanta_{'dropped' if dropped else 'added'}",
                                  VIRAMA if dropped else "", "" if dropped else VIRAMA))
            else:
                diffs.append(_one_sided(a, "dropped"))
                diffs.append(_one_sided(b, "added"))
            continue
        side = a or b
        assert side is not None
        direction = "dropped" if a else "added"
        # A reph is र plus halanta before a consonant: count it once.
        if side.text == "र" and k + 1 < len(pairs):
            next_i, next_j = pairs[k + 1]
            other = ref[next_i] if a and next_i is not None and next_j is None else \
                hyp[next_j] if b and next_j is not None and next_i is None else None
            if other is not None and other.kind == "H":
                skip.add(k + 1)
                diffs.append(Diff(f"reph_{direction}", "र्" if a else "", "" if a else "र्"))
                continue
        diffs.append(_one_sided(side, direction))
    return diffs


def _one_sided(unit: Unit, direction: str) -> Diff:
    names = {"H": "halanta", "N": "nasal_mark", "M": "vowel_sign", "V": "independent_vowel",
             "C": "consonant", "O": "other_character"}
    ref, hyp = (unit.text, "") if direction == "dropped" else ("", unit.text)
    # अ is not written after a consonant, so a ा that appears or vanishes is the pair अ and आ.
    name = "a_aa" if unit.text == "ा" else names[unit.kind]
    return Diff(f"{name}_{direction}", ref, hyp)


def ending_difference(ref: str, hyp: str) -> Optional[Diff]:
    """A whole postposition, or only the final vowel sign, dropped, added or changed."""
    for longer, shorter, direction in ((ref, hyp, "dropped"), (hyp, ref, "added")):
        tail = longer[len(shorter):]
        if shorter and longer.startswith(shorter) and tail in SUFFIXES:
            return Diff(f"suffix_{direction}", tail if direction == "dropped" else "",
                        tail if direction == "added" else "")
    stem_ref = ref[:-1] if ref and ref[-1] in VOWEL_SIGNS else ref
    stem_hyp = hyp[:-1] if hyp and hyp[-1] in VOWEL_SIGNS else hyp
    if ref == hyp or stem_ref != stem_hyp:
        return None
    end_ref, end_hyp = ref[len(stem_ref):], hyp[len(stem_hyp):]
    if end_ref and end_hyp:
        return Diff("final_vowel_changed", end_ref, end_hyp)
    return Diff("final_vowel_dropped" if end_ref else "final_vowel_added", end_ref, end_hyp)


class Group(NamedTuple):
    """Reference and hypothesis words that the character alignment ties together."""

    ref: Tuple[int, ...]
    hyp: Tuple[int, ...]
    diffs: Tuple[Diff, ...]
    related: bool

    @property
    def errors(self) -> int:
        return max(len(self.ref), len(self.hyp))

    @property
    def shape(self) -> str:
        if not self.hyp:
            return "word_deleted"
        if not self.ref:
            return "word_inserted"
        if not self.related:
            return "different_word"
        # "exact": the characters are right and only the spaces are wrong.
        exact = "" if self.diffs else "_exact"
        if len(self.ref) > len(self.hyp):
            return "words_merged" + exact
        if len(self.ref) < len(self.hyp):
            return "word_split" + exact
        return "substitution" if len(self.ref) == 1 else "resegmented"


def group_region(ref: Sequence[str], hyp: Sequence[str]) -> List[Group]:
    """Split one run of word errors into groups; indices are relative to the run."""
    ref_units, hyp_units = units(ref), units(hyp)
    pairs = align_units(ref_units, hyp_units)

    parent = list(range(len(ref) + len(hyp)))

    def find(node: int) -> int:
        while parent[node] != node:
            parent[node] = parent[parent[node]]
            node = parent[node]
        return node

    # Only identical characters and substitutions within one class tie two words together.
    for i, j in pairs:
        if i is None or j is None or ref_units[i].kind == "B" or hyp_units[j].kind == "B":
            continue
        if _substitution_cost(ref_units[i], hyp_units[j]) <= 1.0:
            parent[find(ref_units[i].word)] = find(len(ref) + hyp_units[j].word)

    members: Dict[int, Tuple[List[int], List[int]]] = defaultdict(lambda: ([], []))
    for i in range(len(ref)):
        members[find(i)][0].append(i)
    for j in range(len(hyp)):
        members[find(len(ref) + j)][1].append(j)

    groups: List[Group] = []
    # A reference word and a hypothesis word that both found no partner are one substitution,
    # as the scorer counts them, not a deletion and an insertion.
    deleted = [r[0] for r, h in members.values() if r and not h]
    inserted = [h[0] for r, h in members.values() if h and not r]
    paired = list(zip(sorted(deleted), sorted(inserted)))
    tied = [m for m in members.values() if m[0] and m[1]]
    tied += [([i], [j]) for i, j in paired]
    tied += [([i], []) for i in sorted(deleted)[len(paired):]]
    tied += [([], [j]) for j in sorted(inserted)[len(paired):]]
    for ref_ids, hyp_ids in sorted(tied, key=lambda m: (m[0] or [len(ref)], m[1])):
        if not ref_ids or not hyp_ids:
            groups.append(Group(tuple(ref_ids), tuple(hyp_ids), (), False))
            continue
        side_ref = [ref[i] for i in ref_ids]
        side_hyp = [hyp[j] for j in hyp_ids]
        related = similarity("".join(side_ref), "".join(side_hyp)) >= RELATED_THRESHOLD
        diffs: List[Diff] = []
        if related:
            own_ref, own_hyp = units(side_ref), units(side_hyp)
            diffs = classify(own_ref, own_hyp, align_units(own_ref, own_hyp))
            if len(ref_ids) == 1 and len(hyp_ids) == 1:
                ending = ending_difference(side_ref[0], side_hyp[0])
                if ending:
                    diffs.append(ending)
        groups.append(Group(tuple(ref_ids), tuple(hyp_ids), tuple(diffs), related))
    return groups


def error_regions(ops: Sequence[vm.Op]) -> List[Tuple[List[int], List[int]]]:
    """Maximal runs of errors as (reference indices, hypothesis indices)."""
    regions: List[Tuple[List[int], List[int]]] = []
    open_region = False
    for op in ops:
        if op.kind == "ok":
            open_region = False
            continue
        if not open_region:
            regions.append(([], []))
            open_region = True
        regions[-1][0].extend(range(op.i, op.i + op.n))
        regions[-1][1].extend(range(op.j, op.j + op.m))
    return regions


class Utterance(NamedTuple):
    ref: List[str]  # normalised, as aligned
    hyp: List[str]
    ref_lookup: List[str]  # the same words with joiners, as looked up
    hyp_lookup: List[str]


def _lookup_form(text: str, aligned: List[str]) -> List[str]:
    kept = [cr.lookup_key(w) for w in vn.apply_rules(text, LOOKUP_RULES).split()]
    return kept if len(kept) == len(aligned) else list(aligned)


def read_utterances(rows: Sequence[Mapping[str, Any]], stage: str) -> List[Utterance]:
    out = []
    for row in rows:
        ref, hyp = vn.words(row["ref_raw"]), vn.words(row["stages"][stage])
        out.append(Utterance(ref, hyp, _lookup_form(row["ref_raw"], ref),
                             _lookup_form(row["stages"][stage], hyp)))
    return out


def lookup_vocabulary(utterances: Sequence[Utterance]) -> List[str]:
    words: Set[str] = set()
    for u in utterances:
        words.update(w for w in u.ref_lookup + u.hyp_lookup if vm.is_checkable_word(cr.lookup_key(w)
                     .replace("\u200d", "")))
    return sorted(words)


def status(words: Sequence[str], known: Mapping[str, bool]) -> str:
    """``in``, ``out`` or ``not_checkable`` (Latin script or digits) for a span of words."""
    checked = [known[w] for w in words if w in known]
    if not checked:
        return "not_checkable"
    return "in" if all(checked) and len(checked) == len(words) else "out"


def analyse(utterances: Sequence[Utterance], known: Mapping[str, bool], max_examples: int = 5
            ) -> Dict[str, Any]:
    """All counts of one stage. ``examples`` holds words and belongs in reports, not in data."""
    totals: Counter = Counter()
    shapes: Counter = Counter()
    shape_errors: Counter = Counter()
    lexicon_sub: Counter = Counter()
    lexicon_del: Counter = Counter()
    lexicon_ins: Counter = Counter()
    occurrences: Counter = Counter()
    groups_with: Counter = Counter()
    errors_with: Counter = Counter()
    sole: Counter = Counter()
    category_groups: Counter = Counter()
    category_errors: Counter = Counter()
    category_sole: Counter = Counter()
    lexicon_by_key: Dict[Diff, Counter] = defaultdict(Counter)
    lexicon_by_category: Dict[str, Counter] = defaultdict(Counter)
    examples: Dict[Diff, Counter] = defaultdict(Counter)

    for u in utterances:
        ops = vm.align(u.ref, u.hyp)
        totals["reference_words"] += len(u.ref)
        for op in ops:
            if op.kind == "ok":
                continue
            totals[op.kind] += 1
            if op.kind == "sub":
                lexicon_sub[(status([u.ref_lookup[op.i]], known),
                             status([u.hyp_lookup[op.j]], known))] += 1
            elif op.kind == "del":
                lexicon_del[status([u.ref_lookup[op.i]], known)] += 1
            else:
                lexicon_ins[status([u.hyp_lookup[op.j]], known)] += 1
        for ref_ids, hyp_ids in error_regions(ops):
            for group in group_region([u.ref[i] for i in ref_ids], [u.hyp[j] for j in hyp_ids]):
                shapes[group.shape] += 1
                shape_errors[group.shape] += group.errors
                totals["grouped_errors"] += group.errors
                boundary = group.shape.startswith(("words_merged", "word_split"))
                if not group.diffs and not boundary:
                    continue
                ref_words = [u.ref_lookup[ref_ids[i]] for i in group.ref]
                hyp_words = [u.hyp_lookup[hyp_ids[j]] for j in group.hyp]
                membership = f"ref_{status(ref_words, known)}__hyp_{status(hyp_words, known)}"
                occurrences.update(group.diffs)
                for diff in set(group.diffs):
                    groups_with[diff] += 1
                    errors_with[diff] += group.errors
                    lexicon_by_key[diff][membership] += 1
                    examples[diff][(" ".join(ref_words), " ".join(hyp_words))] += 1
                # An ending difference repeats a character difference under another name.
                core = {d for d in group.diffs
                        if not d.category.startswith(("suffix_", "final_vowel_"))}
                if len(core) == 1 and len(group.ref) == len(group.hyp):
                    sole[next(iter(core))] += 1
                categories = {d.category for d in group.diffs}
                if boundary:
                    categories.add(group.shape.replace("_exact", ""))
                for category in categories:
                    category_groups[category] += 1
                    category_errors[category] += group.errors
                    lexicon_by_category[category][membership] += 1
                core_categories = {d.category for d in core}
                if len(core_categories) == 1 and len(group.ref) == len(group.hyp):
                    category_sole[next(iter(core_categories))] += 1
                elif boundary and not group.diffs:
                    category_sole[group.shape.replace("_exact", "")] += 1

    errors = totals["sub"] + totals["del"] + totals["ins"]

    def share(value: int, whole: int) -> Optional[float]:
        return round(value / whole, 6) if whole else None

    def ordered(counter: Counter) -> List[Tuple[Any, int]]:
        return sorted(counter.items(), key=lambda item: (-item[1], item[0]))

    def occurrences_of(name: str) -> int:
        # A boundary error is not a character difference: it occurs once per group.
        if name in ("words_merged", "word_split"):
            return category_groups[name]
        return sum(n for d, n in occurrences.items() if d.category == name)

    categories = [
        {"category": name, "occurrences": occurrences_of(name),
         "groups": count, "word_errors": category_errors[name],
         "share_of_word_errors": share(category_errors[name], totals["grouped_errors"]),
         "sole_difference_groups": category_sole[name],
         "lexicon": dict(sorted(lexicon_by_category[name].items()))}
        for name, count in ordered(category_groups)
    ]
    confusions = [
        {"category": diff.category, "ref": diff.ref, "hyp": diff.hyp, "occurrences": count,
         "groups": groups_with[diff], "word_errors": errors_with[diff],
         "share_of_word_errors": share(errors_with[diff], totals["grouped_errors"]),
         "sole_difference_groups": sole[diff],
         "lexicon": dict(sorted(lexicon_by_key[diff].items()))}
        for diff, count in ordered(occurrences)
    ]
    ref_side = sum(lexicon_sub.values()) + sum(lexicon_del.values())
    return {
        "reference_words": totals["reference_words"],
        "word_errors": errors,
        "substitutions": totals["sub"],
        "deletions": totals["del"],
        "insertions": totals["ins"],
        "wer": share(errors, totals["reference_words"]),
        "grouped_word_errors": totals["grouped_errors"],
        "shapes": {name: {"groups": count, "word_errors": shape_errors[name]}
                   for name, count in ordered(shapes)},
        "lexicon": {
            "substitutions": {f"ref_{r}__hyp_{h}": n for (r, h), n in sorted(lexicon_sub.items())},
            "deletions": {f"ref_{k}": n for k, n in sorted(lexicon_del.items())},
            "insertions": {f"hyp_{k}": n for k, n in sorted(lexicon_ins.items())},
            "errors_with_reference_word_out": share(
                sum(n for (r, _), n in lexicon_sub.items() if r == "out") + lexicon_del["out"],
                errors),
            "substituted_or_deleted_reference_words_out": share(
                sum(n for (r, _), n in lexicon_sub.items() if r == "out") + lexicon_del["out"],
                ref_side),
        },
        "categories": categories,
        "confusions": confusions,
        "examples": {
            f"{d.category}|{d.ref}|{d.hyp}": [list(pair) for pair, _ in ordered(c)[:max_examples]]
            for d, c in examples.items()
        },
    }


def data_document(source: Mapping[str, Any], stages: Mapping[str, Mapping[str, Any]]
                  ) -> Dict[str, Any]:
    """The committed data file: counts only, no words."""
    return {
        "schema": SCHEMA,
        "note": "Measured on FLEURS dev (a tuning split). Evidence for general similarity "
                "weights only: no word of a benchmark reference is stored here or may be "
                "imported anywhere. Rows are reference -> hypothesis.",
        "source": dict(source),
        "stages": {name: {k: v for k, v in result.items() if k != "examples"}
                   for name, result in stages.items()},
    }


def compact_json(value: Any, depth: int = 0) -> str:
    """JSON with one line per row, so that the committed data file stays small and diffable."""
    pad = " " * (depth + 1)
    if isinstance(value, dict) and depth < 3:
        body = ",\n".join(f"{pad}{json.dumps(k)}: {compact_json(v, depth + 1).rstrip()}"
                          for k, v in value.items())
    elif isinstance(value, list) and depth < 4:
        body = ",\n".join(pad + json.dumps(v, ensure_ascii=False, separators=(",", ":")) for v in value)
    else:
        return json.dumps(value, ensure_ascii=False, separators=(",", ":"))
    opening, closing = ("{", "}") if isinstance(value, dict) else ("[", "]")
    end = "\n" if depth == 0 else ""
    return f"{opening}\n{body}\n{' ' * depth}{closing}{end}"


def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.split("\n", 1)[0])
    parser.add_argument("hyp", help="hypothesis file (JSON lines)")
    parser.add_argument("--stage", action="append", help=f"default: {' '.join(STAGES)}")
    parser.add_argument("--akd", default=cr.DEFAULT_AKD)
    parser.add_argument("--classpath", default=os.environ.get("AKSHAR_CLI_CLASSPATH"))
    parser.add_argument("--java", default="java")
    parser.add_argument("--data-out", help="counts without words")
    parser.add_argument("--report-out", help="counts with example word pairs")
    parser.add_argument("--allow-test-split", action="store_true",
                        help="for the coordinator's final measurement only")
    args = parser.parse_args(argv)
    if not args.classpath:
        parser.error("--classpath or AKSHAR_CLI_CLASSPATH is required")
    path = Path(args.hyp)
    rows = [json.loads(line) for line in path.read_text(encoding="utf-8").split("\n")
            if line.strip()]
    held_out = sum(row.get("split") == "test" for row in rows)
    if held_out and not args.allow_test_split:
        parser.error(f"{held_out} lines are of a test split, which is held out")
    stages = tuple(args.stage) if args.stage else STAGES
    utterances = {stage: read_utterances(rows, stage) for stage in stages}
    vocabulary = sorted(set().union(*(lookup_vocabulary(u) for u in utterances.values())))
    info = cr.jvm_describer(args.classpath, args.java)(vocabulary, args.akd)
    known = {word: info[word].known for word in vocabulary}
    results = {stage: analyse(utterances[stage], known) for stage in stages}
    source = {
        "file": path.name,
        "sha256": hashlib.sha256(path.read_bytes()).hexdigest(),
        "dataset": sorted({f"{r.get('dataset')}:{r.get('split')}" for r in rows}),
        "utterances": len(rows),
        "lexicon_sha256": hashlib.sha256(Path(args.akd).read_bytes()).hexdigest(),
        "scorer_normalization": vn.NORMALIZATION_VERSION,
    }
    if args.data_out:
        target = Path(args.data_out)
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(compact_json(data_document(source, results)), encoding="utf-8")
    if args.report_out:
        _write_json(args.report_out, {"schema": SCHEMA, "source": source, "stages": results})
    for stage, result in results.items():
        print(f"{stage}: WER {100 * result['wer']:.2f}% ({result['word_errors']} errors of "
              f"{result['reference_words']} words)")
    return 0


def _write_json(path: str, document: Mapping[str, Any]) -> None:
    target = Path(path)
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_text(json.dumps(document, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")


if __name__ == "__main__":
    sys.exit(main())
