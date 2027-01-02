#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Near twins: evidence for spelling confidence (property 2).

A frequent misspelling passes every attestation test (राष्टिय for राष्ट्रिय, अध्यन for अध्ययन),
and once it is an entry the keyboard stops correcting it. So each word without independent
support is compared with the supported words one edit away. The edit and the ratio are those of
``tools/dict-pipeline/vocabulary_admission.py`` (one code point left out, added or exchanged with
its neighbour, a changed sign, or a letter changed to one that sounds alike; twenty times more
frequent), reused here and not redefined. Two more slips are added, because the misspellings the
dictionary build admitted were of these kinds: one member of a conjunct left out (राष्टिय for
राष्ट्रिय) and a conjunct written by its sound (विधालय for विद्यालय).

The result is a suspicion, not a verdict, and not an alias: the word stays in the research
vocabulary and in the review queue with its twin beside it. It only keeps the word out of the
set the keyboard treats as correctly spelled until a rule or a person decides.

Supported (never suspected): a word of the project's open list, a standard form of a listed root,
a word that a list compiled by people holds.
"""

from __future__ import annotations

import sys
from pathlib import Path
from typing import Callable, Dict, Iterator, List, Optional, Set, Tuple

import vp_common as vc
import vp_variants as vv

_DICT_PIPELINE = Path(__file__).resolve().parents[1] / "dict-pipeline"
if str(_DICT_PIPELINE) not in sys.path:
    sys.path.insert(0, str(_DICT_PIPELINE))

import vocabulary_admission as admission  # noqa: E402

RATIO = admission.NEIGHBOUR_RATIO
# A candidate with fewer occurrences and one origin is unverified anyway; leaving it out keeps the join small.
MIN_COUNT = 3
BIG_GROUP = 400
TOP_SUPPORTED = 40

COLUMNS = ("word", "twin", "twin_count", "count", "via")

HALANTA = "\u094d"
# Two spellings that sound alike and are written for each other. The left side is the spelling
# of the standard word in the frequent cases (विद्यालय, बुद्ध, क्षेत्र, ज्ञान, कृपा); which side is
# right for a given word is not decided here: only a supported, far more frequent twin counts.
SOUND_ALIKE = (("द्य", "ध"), ("द्ध", "ध"), ("क्ष", "छ"), ("ज्ञ", "ग्य"), ("ृ", "्रि"))


def conjunct_keys(word: str) -> Set[str]:
    """The word with one member of a conjunct left out (a consonant with its halanta), every way."""
    out: Set[str] = set()
    for i, ch in enumerate(word):
        if ch == HALANTA:
            if i >= 1:
                out.add(word[:i - 1] + word[i + 1:])     # the consonant before the halanta
            if i + 1 < len(word):
                out.add(word[:i] + word[i + 2:])         # the consonant after it
    out.discard("")
    return out


def conjunct_member_edit(a: str, b: str) -> bool:
    """True when one word is the other with one conjunct member left out (राष्टिय, राष्ट्रिय)."""
    if abs(len(a) - len(b)) != 2:
        return False
    short, long_ = (a, b) if len(a) < len(b) else (b, a)
    return short in conjunct_keys(long_)


def sound_key(word: str) -> str:
    """The word with every sound-alike spelling written one way; '' when it has none of them."""
    key = word
    for left, right in SOUND_ALIKE:
        key = key.replace(left, right)
    if key != word or any(right in word for _, right in SOUND_ALIKE):
        return "~" + key
    return ""


def keys_of(word: str) -> Set[str]:
    keys = set(admission._edit_keys(word)) | conjunct_keys(word)
    keys.discard("")
    sk = sound_key(word)
    if sk:
        keys.add(sk)
    return keys


def neighbours(a: str, b: str, key: str) -> bool:
    if a == b:
        return False
    if key.startswith("~"):
        return True
    return admission.within_one_edit(a, b) or conjunct_member_edit(a, b)


# The slips a hand makes on a word it knows: a sign left out or added (halanta, candrabindu,
# anusvara, visarga), a conjunct member left out, a conjunct written by its sound. One letter or
# vowel sign more or less is as often another word (बयान, बयाना) and is not in this set.
SIGNS = frozenset("\u094d\u0901\u0902\u0903")
SLIP_SOUND = "sound-alike"
SLIP_CONJUNCT = "conjunct-member"
SLIP_SIGN = "sign"
SLIP_OTHER = "other-edit"
NARROW_SLIPS = (SLIP_SOUND, SLIP_CONJUNCT, SLIP_SIGN)


def sign_edit(a: str, b: str) -> bool:
    """True when one word is the other with one sign of ``SIGNS`` left out."""
    if abs(len(a) - len(b)) != 1:
        return False
    short, long_ = (a, b) if len(a) < len(b) else (b, a)
    return any(ch in SIGNS and long_[:i] + long_[i + 1:] == short for i, ch in enumerate(long_))


def slip_class(word: str, twin: str, via: str = "") -> str:
    """Which slip separates a word from its twin; ``via`` is the last column of a twin row."""
    if via == SLIP_SOUND:
        return SLIP_SOUND
    if conjunct_member_edit(word, twin):
        return SLIP_CONJUNCT
    if sign_edit(word, twin):
        return SLIP_SIGN
    if sound_key(word) and sound_key(word) == sound_key(twin):
        return SLIP_SOUND
    return SLIP_OTHER


def narrow_slip(word: str, twin: str, key: str) -> bool:
    """A filter for ``twins``: only the slips of ``NARROW_SLIPS``."""
    return key.startswith("~") or conjunct_member_edit(word, twin) or sign_edit(word, twin)


def supported(status: str, rule: str, listed: bool, n_lexical: int) -> bool:
    return vv.is_supported(status, rule, listed, n_lexical)


def _members(run: vc.Run) -> Iterator[Tuple[str, int, bool, str]]:
    """(word, count, supported, stem) for the words that take part."""
    morph = vc.rows(run.work / "morph.tsv")
    for a in vc.rows(run.work / "attest.tsv"):
        m = next(morph)
        count = int(a[5])
        ok = supported(m[3], m[2], m[4] == "1", int(a[11]))
        if ok or count >= MIN_COUNT or int(a[2]) >= 2:
            yield a[0], count, ok, m[1]


def twins(candidates: Iterator[Tuple[str, int]], supported_keys: Path, tmp: Path, ratio: int = RATIO,
          only: Optional[Callable[[str, str, str], bool]] = None) -> Iterator[Tuple[str, str, int, int, str]]:
    """(word, twin, twin count, count, via) for every candidate that is one slip away from a supported
    word at least ``ratio`` times as frequent; the most frequent such twin. ``supported_keys`` is the
    kept table of the stage (key, count, word; sorted by key). Sorted by word. ``only`` takes
    (word, twin, key) and leaves out the pairs it refuses."""
    sink = vc.SortSink(tmp, memory="600M", stable=False)
    for word, count in candidates:
        for key in sorted(keys_of(word)):
            sink.row((key, count, word))
    found = vc.SortSink(tmp, memory="200M")
    strong_rows = vc.groups(vc.rows(supported_keys))
    cur = next(strong_rows, None)
    for key, bucket in vc.groups(sink.sorted_rows()):
        while cur is not None and cur[0] < key:
            cur = next(strong_rows, None)
        if cur is None or cur[0] != key:
            continue
        strong = [(int(b[1]), b[2]) for b in cur[1]]
        if len(strong) > BIG_GROUP:
            strong = sorted(strong, reverse=True)[:TOP_SUPPORTED]
        for b in bucket:
            count, word = int(b[1]), b[2]
            for s_count, s_word in strong:
                if s_count >= ratio * max(count, 1) and neighbours(word, s_word, key) \
                        and (only is None or only(word, s_word, key)):
                    found.row((word, s_word, s_count, count, "sound-alike" if key.startswith("~") else "one-edit"))
    for word, bucket in vc.groups(found.sorted_rows()):
        best = max(bucket, key=lambda b: (int(b[2]), b[1]))
        yield word, best[1], int(best[2]), int(best[3]), best[4]


def write_supported_keys(run: vc.Run) -> int:
    """The key table of the supported words (key, count, word), sorted by key and kept in the run."""
    sink = vc.SortSink(run.tmp, memory="600M", stable=False)
    n = 0
    for word, count, ok, _stem in _members(run):
        if ok:
            n += 1
            for key in sorted(keys_of(word)):
                sink.row((key, count, word))
    with vc.Writer(run.work / "neighbours.supported-keys.tsv") as out:
        for r in sink.sorted_rows():
            out.row(r)
    return n


def run_stage(run: vc.Run) -> Dict[str, object]:
    n_supported = write_supported_keys(run)
    n_candidates = 0

    def candidates() -> Iterator[Tuple[str, int]]:
        nonlocal n_candidates
        for word, count, ok, _stem in _members(run):
            if not ok:
                n_candidates += 1
                yield word, count

    held = 0
    with vc.Writer(run.work / "neighbours.direct.tsv") as out:
        for row in twins(candidates(), run.work / "neighbours.supported-keys.tsv", run.tmp):
            out.row(row)
            held += 1

    # A form whose stem is suspected is suspected with it (the stem carries the spelling).
    by_stem = vc.SortSink(run.tmp, memory="300M")
    for word, count, ok, stem in _members(run):
        if not ok and stem != "-" and stem != word:
            by_stem.row((stem, word, count))
    direct = vc.Side(run.work / "neighbours.direct.tsv")
    via = vc.SortSink(run.tmp, memory="200M")
    for stem, bucket in vc.groups(by_stem.sorted_rows()):
        hit = direct.get(stem)
        if hit is None:
            continue
        for b in bucket:
            via.row((b[1], hit[1], hit[2], b[2], "stem:" + stem))
    inherited = 0
    direct2 = vc.rows(run.work / "neighbours.direct.tsv")
    with vc.Writer(run.work / "neighbours.tsv") as out:
        cur = next(direct2, None)
        for r in via.sorted_rows():
            while cur is not None and cur[0] < r[0]:
                out.row(cur)
                cur = next(direct2, None)
            if cur is not None and cur[0] == r[0]:
                continue
            out.row(r)
            inherited += 1
        while cur is not None:
            out.row(cur)
            cur = next(direct2, None)
    vc.sort_file(run.work / "neighbours.tsv", run.work / "neighbours.tsv", run.tmp)
    (run.work / "neighbours.direct.tsv").unlink()
    stats: Dict[str, object] = {
        "supported_words": n_supported, "candidate_words": n_candidates, "ratio": RATIO, "min_count": MIN_COUNT,
        "suspected_by_one_edit": held, "suspected_through_their_stem": inherited,
        "edit_definition": "tools/dict-pipeline/vocabulary_admission.py: within_one_edit, NEIGHBOUR_RATIO",
        "big_key": f"a key shared by more than {BIG_GROUP} supported words is compared with its {TOP_SUPPORTED} most frequent only",
    }
    run.write_stats("neighbours", stats)
    return stats
