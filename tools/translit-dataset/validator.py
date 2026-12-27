#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Independent checks of a Roman-Nepali pair (sections 5, 6, 10, 12).

The aligner compares *sounds*. It has its own reading of both scripts and calls none of the
romanizer's functions, so a romanizer bug shows up as a misalignment instead of confirming itself.
Two word lists are shared as data: spellings of loanwords.

What rules cannot judge is whether a sentence is natural or what its author meant. Therefore rules
alone never give full confidence, and nothing here can produce ``HUMAN_VERIFIED``.

Akshar's engine output is recorded and raises the review priority when it differs. It never changes
the confidence or the status, in either direction.
"""

from __future__ import annotations

import functools
import json
import random
import re
import shutil
import subprocess
import threading
import unicodedata
from collections import Counter, defaultdict
from dataclasses import dataclass, field
from typing import Any, Dict, List, NamedTuple, Optional, Sequence, Set, Tuple

from lexicon import FUNCTION_WORDS, Lexicon, VocabularyTracker, split_suffix
from nepali_content import LOANWORDS
from romanizer import ESTABLISHED_LOANS, PROTECTED_RE
from schema import (
    CATEGORIES,
    TOOL_DIR,
    SentenceRecord,
    corpus,
    normalize_unicode,
    stable_hash64,
    unicode_dedup_key,
    utc_now_iso,
)

VALIDATION_METHOD = "akshar_linguistic_rules_v1"

# --- Moderation: the seed terms of migration 011 -----------------------------------------------
# (normalized term, language, category, severity, match mode)

MODERATION_TERMS: Tuple[Tuple[str, str, str, str, str], ...] = (
    ("मुजी", "ne_deva", "profanity", "quarantine", "stem"),
    ("माचिक्ने", "ne_deva", "profanity", "quarantine", "stem"),
    ("चिक्ने", "ne_deva", "profanity", "quarantine", "stem"),
    ("रान्डी", "ne_deva", "profanity", "quarantine", "word"),
    ("खाते", "ne_deva", "harassment", "flag", "word"),
    ("लाँडो", "ne_deva", "sexual", "quarantine", "word"),
    ("पुती", "ne_deva", "sexual", "quarantine", "word"),
    ("मार्दिन्छु", "ne_deva", "threat", "quarantine", "word"),
    ("muji", "ne_roman", "profanity", "quarantine", "obfuscated"),
    ("machikne", "ne_roman", "profanity", "quarantine", "obfuscated"),
    ("chikne", "ne_roman", "profanity", "quarantine", "obfuscated"),
    ("randi", "ne_roman", "profanity", "quarantine", "obfuscated"),
    ("lado", "ne_roman", "sexual", "flag", "word"),
    ("puti", "ne_roman", "sexual", "quarantine", "word"),
    ("madarchod", "hi", "profanity", "quarantine", "obfuscated"),
    ("behenchod", "hi", "profanity", "quarantine", "obfuscated"),
    ("bhenchod", "hi", "profanity", "quarantine", "obfuscated"),
    ("chutiya", "hi", "profanity", "quarantine", "obfuscated"),
    ("मादरचोद", "hi", "profanity", "quarantine", "stem"),
    ("बहनचोद", "hi", "profanity", "quarantine", "stem"),
    ("चूतिया", "hi", "profanity", "quarantine", "word"),
    ("fuck", "en", "profanity", "quarantine", "obfuscated"),
    ("motherfucker", "en", "profanity", "quarantine", "obfuscated"),
    ("bitch", "en", "harassment", "quarantine", "obfuscated"),
    ("asshole", "en", "harassment", "quarantine", "obfuscated"),
    ("kill yourself", "en", "threat", "quarantine", "word"),
)
_LEET = str.maketrans({"@": "a", "4": "a", "3": "e", "1": "i", "!": "i", "|": "i", "0": "o", "$": "s", "5": "s", "7": "t"})
_LATIN_ENDINGS = "(?:s|es|ed|er|ers|ing|haru|harulai|ko|ka|ki|le|lai|ma)?"


def _collapse(text: str) -> str:
    return re.sub(r"(.)\1+", r"\1", text)


def moderation_hits(text: str) -> List[Tuple[str, str, str]]:
    """``(category, severity, language)`` of every listed term, also when it is disguised."""
    lower = unicodedata.normalize("NFKC", text).lower()
    # Digits and signs become letters only inside a word that has letters: 100 stays a number.
    tokens = [t for t in re.split(r"[\s,;:।?\"'“”‘’()]+", lower) if t]
    latin: List[str] = []
    singles: List[str] = []
    for token in tokens + [""]:
        core = re.sub(r"[^a-z]", "", token.translate(_LEET)) if re.search(r"[a-z]", token) else ""
        if len(core) == 1:
            singles.append(core)
            continue
        if len(singles) >= 3:
            latin.append("".join(singles))  # m u j i
        singles = []
        if core:
            latin.append(core)
            latin.append(re.sub(r"[^a-z]", "", token))
    masked = [re.sub(r"[^a-z*]", "", t) for t in tokens if "*" in t]
    nepali = re.findall(r"[\u0900-\u0963\u0970-\u097f]+", normalize_unicode(text).replace("\u200d", "").replace("\u200c", ""))
    spaced = " ".join(re.findall(r"[a-z]+", lower))

    hits = []
    for term, language, category, severity, mode in MODERATION_TERMS:
        if "\u0900" <= term[0] <= "\u097f":
            if mode == "stem":
                found = any(w.startswith(term) for w in nepali)
            else:
                found = any(w == term or split_suffix(w)[0] == term for w in nepali)
        elif " " in term:
            found = re.search(rf"\b{re.escape(term)}\b", spaced) is not None
        elif mode == "word":
            found = any(w == term for w in latin)
        else:
            pattern = re.compile(_collapse(term) + _LATIN_ENDINGS)
            found = any(pattern.fullmatch(_collapse(w)) for w in latin)
            # f*ck: the star stands for letters, but enough of the word has to be there.
            found = found or any(
                len(m.replace("*", "")) >= max(2, len(term) // 2) and re.fullmatch(re.escape(m).replace(r"\*", "[a-z]{1,3}"), term)
                for m in masked
            )
        if found:
            hits.append((category, severity, language))
    return hits


_PUBLIC_EMAIL_HOSTS = ("example.com", "example.org", "example.net", "projectakshar.org")
_ADDRESS_RE = re.compile(
    r"(?i)(?:घर\s*(?:नं|नम्बर|न)\.?\s*[०-९0-9]+)|\b(?:house|ghar)\s*(?:no|number|nam?bar)\b\.?\s*\d+"
    r"|\b(?:citizenship|nagarikta)\s*(?:no|number|nam?bar)\b\.?\s*[\d-]+"
)
_CITIZENSHIP_RE = re.compile(r"(?<!\d)\d{2}-\d{2}-\d{2}-\d{4,6}(?!\d)")


def pii_kinds(text: str) -> List[str]:
    """The corpus rules, without public addresses and links, plus home addresses and card numbers."""
    without = PROTECTED_RE.sub(
        lambda m: " " if "@" not in m.group(0)[1:] or m.group(0).lower().endswith(tuple("@" + h for h in _PUBLIC_EMAIL_HOSTS)) else m.group(0),
        text,
    )
    found = {k for k in corpus.detect_pii(without) if k != "url"}
    digits = without.translate(corpus.DEVANAGARI_DIGIT_TRANS)
    if _ADDRESS_RE.search(without):
        found.add("address")
    if _CITIZENSHIP_RE.search(digits):
        found.add("identity_number")
    return sorted(found)


# --- Sounds ------------------------------------------------------------------------------------


class Sound(NamedTuple):
    kind: str  # one of the classes below
    weight: float  # what leaving it out costs


_VOWELS = "aiueo"
_D_CONSONANTS = {
    **dict.fromkeys("कखक़", "k"), **dict.fromkeys("गघ", "g"), **dict.fromkeys("चछ", "c"), **dict.fromkeys("जझ", "j"),
    **dict.fromkeys("टठतथ", "t"), **dict.fromkeys("डढदध", "d"), **dict.fromkeys("ङञणन", "n"), **dict.fromkeys("पफ", "p"),
    **dict.fromkeys("बभव", "b"), "म": "m", "य": "y", "र": "r", "ल": "l", **dict.fromkeys("शषस", "s"), "ह": "h",
}
_D_VOWELS = {
    "अ": "a", "आ": "a", "इ": "i", "ई": "i", "उ": "u", "ऊ": "u", "ए": "e", "ऐ": "ai", "ओ": "o", "औ": "au", "ऋ": "ri",
    "ा": "a", "ि": "i", "ी": "i", "ु": "u", "ू": "u", "े": "e", "ै": "ai", "ो": "o", "ौ": "au", "ृ": "ri", "ॉ": "o", "ऑ": "o",
}
_R_DIGRAPHS = (
    ("chh", "c"), ("ch", "c"), ("ksh", "ks"), ("sh", "s"), ("kh", "k"), ("gh", "g"), ("jh", "j"), ("th", "t"), ("dh", "d"),
    ("ph", "p"), ("bh", "b"), ("x", "c"), ("f", "p"), ("v", "b"), ("w", "b"), ("z", "j"), ("q", "k"),
)
_FULL, _VOWEL, _WEAK = 1.0, 0.45, 0.12


def _sound(kind: str, weight: Optional[float] = None) -> Sound:
    if weight is None:
        weight = _VOWEL if kind in _VOWELS else (0.4 if kind in "hy" else _FULL)
    return Sound(kind, weight)


def _merge(sounds: List[Sound]) -> Tuple[Sound, ...]:
    out: List[Sound] = []
    for s in sounds:
        if out and out[-1].kind == s.kind:
            out[-1] = Sound(s.kind, max(out[-1].weight, s.weight))
        else:
            out.append(s)
    return tuple(out)


@functools.lru_cache(maxsize=100_000)
def devanagari_sounds(word: str) -> Tuple[Sound, ...]:
    word = word.replace("\u200d", "").replace("\u200c", "").replace("\u093c", "").replace("ज्ञ", "ग्य")
    out: List[Sound] = []
    for i, c in enumerate(word):
        if c in _D_CONSONANTS:
            out.append(_sound(_D_CONSONANTS[c]))
            if (word[i + 1] if i + 1 < len(word) else "") not in _D_VOWELS or word[i + 1 : i + 2] in tuple("अआइईउऊएऐओऔऋ"):
                if word[i + 1 : i + 2] != "\u094d":
                    out.append(_sound("a", _WEAK))  # the inherent vowel, often silent
        elif c in _D_VOWELS:
            out += [_sound(k) for k in _D_VOWELS[c]]
        elif c in "ँं":
            out.append(_sound("n", _WEAK if c == "ँ" else 0.3))
        elif c == "ः":
            out.append(_sound("h", 0.1))
    return _merge(out)


@functools.lru_cache(maxsize=100_000)
def roman_sounds(word: str) -> Tuple[Sound, ...]:
    text = re.sub(r"[^a-z]", "", word.lower())
    out: List[Sound] = []
    i = 0
    while i < len(text):
        for letters, kinds in _R_DIGRAPHS:
            if text.startswith(letters, i):
                out += [_sound(k) for k in kinds]
                i += len(letters)
                break
        else:
            kind = {"c": "k"}.get(text[i], text[i])
            if text[i : i + 2] == "ee":
                kind, i = "i", i + 1
            elif text[i : i + 2] == "oo":
                kind, i = "u", i + 1
            out.append(_sound(kind))
            i += 1
    return _merge(out)


@functools.lru_cache(maxsize=None)  # a few hundred different sounds exist
def _swap_cost(a: Sound, b: Sound) -> float:
    if a.kind == b.kind:
        return 0.0
    pair = {a.kind, b.kind}
    if a.kind in _VOWELS and b.kind in _VOWELS:
        return 0.2 if pair in ({"i", "e"}, {"u", "o"}, {"a", "o"}, {"a", "e"}) else 0.35
    if pair in ({"i", "y"}, {"e", "y"}, {"u", "b"}, {"o", "b"}, {"m", "n"}):
        return 0.25
    return max(a.weight, b.weight) + 0.3


def similarity(a: Tuple[Sound, ...], b: Tuple[Sound, ...]) -> float:
    """1 for the same sounds, 0 for nothing in common (or lengths that rule a match out)."""
    if not a or not b:
        return 0.0
    left, right = [s.weight for s in a], [s.weight for s in b]
    small, size = sorted((sum(left), sum(right)))
    if small < 0.5 * size:
        return 0.0  # the difference in length alone costs more than a match may
    row = [0.0]
    for w in right:
        row.append(row[-1] + w)
    for x, w in zip(a, left):
        diagonal = row[0]
        cell = diagonal + w
        new = [cell]
        for y, wy, above in zip(b, right, row[1:]):
            cell += wy
            if above + w < cell:
                cell = above + w
            swap = diagonal + _swap_cost(x, y)
            if swap < cell:
                cell = swap
            new.append(cell)
            diagonal = above
        row = new
    return max(0.0, 1.0 - row[-1] / size)


# --- Alignment ---------------------------------------------------------------------------------

_ROMAN_SHORT = {
    "k": "के", "ktm": "काठमाडौँ", "hjr": "हजुर", "tmi": "तिमी", "mlai": "मलाई", "n": "न", "r": "र", "km": "किलोमिटर", "min": "मिनेट",
    "kg": "किलो", "ltr": "लिटर", "rs": "रुपैयाँ", "tmro": "तिम्रो", "plz": "please", "msg": "message", "yr": "यार", "tv": "टिभी",
}
_NUMBER_WORDS = {
    "एक": 1, "दुई": 2, "तीन": 3, "चार": 4, "पाँच": 5, "छ": 6, "सात": 7, "आठ": 8, "नौ": 9, "दश": 10, "दस": 10, "एघार": 11,
    "बाह्र": 12, "पन्ध्र": 15, "बीस": 20, "पचास": 50, "सय": 100,
}
_LOAN_ROMAN: Dict[str, Set[str]] = defaultdict(set)
for _english, _nepali in LOANWORDS.items():
    _LOAN_ROMAN[_nepali].add(_english)
for _nepali, _english in ESTABLISHED_LOANS.items():
    _LOAN_ROMAN[_nepali].add(_english)
for _short, _full in _ROMAN_SHORT.items():
    if "\u0900" <= _full[0] <= "\u097f":
        _LOAN_ROMAN[_full].add(_short)

_WORD_RE = re.compile(
    PROTECTED_RE.pattern + r"|[0-9\u0966-\u096f]+(?:[.:/,-][0-9\u0966-\u096f]+)*|[A-Za-z][A-Za-z0-9'+\#-]*|[\u0900-\u0963\u0970-\u097f\u200c\u200d]+",
    re.VERBOSE,
)


def words_of(text: str) -> List[str]:
    return [m.group(0) for m in _WORD_RE.finditer(text)]


def _is_deva(word: str) -> bool:
    return "\u0900" <= word[0] <= "\u0963" or "\u0970" <= word[0] <= "\u097f"


def _digits(word: str) -> str:
    return word.translate(corpus.DEVANAGARI_DIGIT_TRANS).replace(",", "")


@functools.lru_cache(maxsize=100_000)
def _loan_spellings(deva: str) -> Tuple[Tuple[str, str], ...]:
    stem, suffix = split_suffix(deva)
    return tuple((english, rest) for base, rest in ((deva, ""), (stem, suffix)) for english in _LOAN_ROMAN.get(base, ()))


def _is_loan(roman: str, deva: str) -> bool:
    for english, rest in _loan_spellings(deva):
        # The suffix has to be typed as well: "sir" alone is not सरले.
        if (not rest and roman == english) or (rest and roman.startswith(english) and similarity(roman_sounds(roman[len(english):]), devanagari_sounds(rest)) >= 0.7):
            return True
    return False


@functools.lru_cache(maxsize=200_000)
def word_match(roman: str, target: str) -> float:
    """How well one Roman word (or two run together) reads as one target word."""
    low = roman.lower()
    if PROTECTED_RE.fullmatch(roman) or PROTECTED_RE.fullmatch(target):
        return 1.0 if roman == target else 0.0
    if target[0].isdigit() or roman[0].isdigit():
        if target[0].isdigit() and roman[0].isdigit():
            return 1.0 if _digits(target) == _digits(roman) else 0.0
        number, word = (roman, target) if roman[0].isdigit() else (target, low)
        return 1.0 if _digits(number) == str(_NUMBER_WORDS.get(word, "")) else 0.0
    short = _ROMAN_SHORT.get(low)
    if short and short == target.lower():
        return 1.0
    if not _is_deva(target):
        return 1.0 if low == target.lower() else (0.5 if similarity(roman_sounds(low), roman_sounds(target)) > 0.85 else 0.0)
    if _is_loan(low, target):
        return 1.0
    return similarity(roman_sounds(low), devanagari_sounds(target))


@dataclass
class Alignment:
    score: float
    missing: List[str] = field(default_factory=list)  # Roman words without a target
    added: List[str] = field(default_factory=list)  # target words nobody typed
    substituted: List[Tuple[str, str]] = field(default_factory=list)
    weak: List[Tuple[str, str]] = field(default_factory=list)
    pairs: List[Tuple[str, str, float]] = field(default_factory=list)

    @property
    def kind(self) -> str:
        """``aligned``, ``word_errors`` (a few slips), or ``drift`` (another sentence: translated or reworded)."""
        wrong = len(self.missing) + len(self.added) + len(self.substituted)
        if not wrong:
            return "aligned"
        return "drift" if self.score < 0.6 else "word_errors"


_MATCH, _WEAK_MATCH = 0.70, 0.52
_SKIP = 0.62  # cost of leaving a word alone; two skips are dearer than one poor match


_MOVES = ((1, 1), (1, 0), (0, 1), (2, 1), (1, 2), (3, 1), (1, 3))  # words of each side taken in one step


def align(roman_text: str, unicode_text: str) -> Alignment:
    r, u = words_of(roman_text), words_of(unicode_text)
    if not r or not u:
        return Alignment(0.0, list(r), list(u))
    inf = float("inf")
    # Both texts keep the same order, so only a band around the diagonal can hold the answer.
    low, high = min(0, len(u) - len(r)) - 4, max(0, len(u) - len(r)) + 4
    right_ok = [_is_deva(w) for w in u]
    joinable = [not w[0].isdigit() and not PROTECTED_RE.fullmatch(w) for w in r]
    best = [[inf] * (len(u) + 1) for _ in range(len(r) + 1)]
    back: List[List[Optional[Tuple[int, int, float]]]] = [[None] * (len(u) + 1) for _ in range(len(r) + 1)]
    best[0][0] = 0.0
    for i in range(len(r) + 1):
        for j in range(max(0, i + low), min(len(u), i + high) + 1):
            here = best[i][j]
            if here == inf:
                continue
            single = word_match(r[i], u[j]) if i < len(r) and j < len(u) else 0.0
            for di, dj in _MOVES if single < 0.9 else _MOVES[:3]:
                if i + di > len(r) or j + dj > len(u):
                    continue
                if not di or not dj:
                    cost, score = _SKIP, 0.0
                elif di + dj == 2:
                    cost, score = 1 - single, single
                else:
                    # Only words are joined or split, never numbers, links or English.
                    if not all(right_ok[j : j + dj]) or not all(joinable[i : i + di]):
                        continue
                    score = word_match("".join(r[i : i + di]), "".join(u[j : j + dj]))
                    # A real join sounds better than any of its parts alone. Otherwise the extra word
                    # was added or left out, and a long neighbour must not hide it.
                    if score < _MATCH or score < 0.05 + max(word_match(x, y) for x in r[i : i + di] for y in u[j : j + dj]):
                        continue
                    score -= 0.02  # prefer one to one when both fit
                    cost = (1 - score) * max(di, dj)
                if here + cost < best[i + di][j + dj]:
                    best[i + di][j + dj] = here + cost
                    back[i + di][j + dj] = (di, dj, score)
    out = Alignment(0.0)
    i, j = len(r), len(u)
    total = weight = 0.0
    while i or j:
        di, dj, score = back[i][j]  # type: ignore[misc]
        left, right = " ".join(r[i - di : i]), " ".join(u[j - dj : j])
        if not dj:
            out.missing.insert(0, left)
        elif not di:
            out.added.insert(0, right)
        else:
            out.pairs.insert(0, (left, right, round(score, 3)))
            if score < _WEAK_MATCH:
                out.substituted.insert(0, (left, right))
            elif score < _MATCH:
                out.weak.insert(0, (left, right))
        size = max(di, dj)
        total += score * size
        weight += size
        i, j = i - di, j - dj
    out.score = round(min(1.0, total / weight), 4)
    return out


# --- Mixed language ----------------------------------------------------------------------------

# Roman spellings of the commonest Nepali words that are not English words of a chat.
_ROMAN_NEPALI = frozenset(
    "ko lai bata sanga cha chha xa chu xu chhu chhan xan chaina xaina ho hoina ra ani tara mero timro hamro tapai hajur maile timile "
    "usle ghar aaja aja bholi hijo kasto kasari kahile kina huncha hunxa garne garera gareko gare bhayo vayo bhayeko pani matra "
    "dherai ramro khana pani malai timilai yo tyo haru samma dekhi lagi garnu garchu garxu jane aune aaune thiyo thiye".split()
)


def code_mix_problems(record: SentenceRecord, alignment: Alignment, lexicon: Lexicon) -> Tuple[List[str], List[str]]:
    """``(errors, remarks)`` about what stayed Latin and what did not."""
    errors: Set[str] = set()
    remarks: Set[str] = set()
    protected_roman = [m.group(0) for m in PROTECTED_RE.finditer(record.roman_text)]
    protected_target = [m.group(0) for m in PROTECTED_RE.finditer(record.unicode_text)]
    if Counter(protected_roman) != Counter(protected_target):
        errors.add("protected_text_altered")

    plain_target = PROTECTED_RE.sub(" ", record.unicode_text)
    span_words = {w.lower() for s in record.language_spans if s.preserveLatin for w in words_of(s.text)}
    latin_target = [w for w in words_of(plain_target) if re.match(r"[A-Za-z]", w)]
    target_words = {w.lower() for w in latin_target}
    for span in record.language_spans:
        if span.preserveLatin and span.text.lower() not in record.unicode_text.lower():
            errors.add("english_converted_to_devanagari")
    for word in latin_target:
        low = word.lower()
        if low in _ROMAN_NEPALI and low not in span_words:
            errors.add("untransliterated_nepali")
        elif low in _ROMAN_NEPALI and not lexicon.is_english(low):
            errors.add("untransliterated_nepali")  # a span does not make Nepali English
        elif not lexicon.is_english(low) and low not in LOANWORDS and word.islower() and low not in _ROMAN_SHORT:
            remarks.add("unknown_latin_word")
        if low not in span_words:
            remarks.add("latin_word_without_span")
    for roman, target, _ in alignment.pairs:
        low = roman.lower()
        if low in LOANWORDS and target and _is_deva(target) and low not in target_words and low not in ESTABLISHED_LOANS.values():
            remarks.add("english_written_in_devanagari")
    if re.search(r"[A-Za-z][\u0900-\u097f]|[\u0900-\u097f][A-Za-z]", plain_target):
        errors.add("mixed_script_word")
    return sorted(errors), sorted(remarks)


# --- Spelling, punctuation, artifacts ----------------------------------------------------------

_ARTIFACT_RE = re.compile(
    r"(?i)as an ai|language model|here (?:is|are) (?:the|your)|```|\{\w*\}|<\w+>|\bundefined\b|\bnull\b|\\u[0-9a-f]{4}|\ufffd|\blorem\b|\[(?:name|place|insert)[^\]]*\]"
)


def spelling_problems(unicode_text: str, lexicon: Lexicon) -> Tuple[List[str], List[str], List[str], float]:
    """``(malformed, listed misspellings, unknown words, share of known words)``."""
    words = [w for w in words_of(unicode_text) if _is_deva(w)]
    malformed = [w for w in words if not corpus.is_valid_devanagari_word(w)]
    wrong = [w for w in words if lexicon.is_misspelling(w)]
    unknown = [
        w for w in words
        if w not in FUNCTION_WORDS and not lexicon.is_known(w) and w not in _LOAN_ROMAN and split_suffix(w)[0] not in _LOAN_ROMAN
        and w not in _NUMBER_WORDS
    ]
    return malformed, wrong, unknown, 1.0 if not words else 1 - len(unknown) / len(words)


def punctuation_problems(text: str) -> List[str]:
    out = []
    if re.search(r"[\u0900-\u0963\u0970-\u097f]\s*[.|](?:\s|$)", text):
        out.append("full_stop_instead_of_purnabiram")
    if not re.search(r"[।?!…\"'”’]\s*$", text):
        out.append("missing_final_punctuation")
    if re.search(r"\s[।?!,]|[।?!]{3,}|,,", text):
        out.append("punctuation_spacing")
    return out


def artifact_problems(record: SentenceRecord) -> List[str]:
    out = []
    joined = record.roman_text + "\n" + record.unicode_text
    if _ARTIFACT_RE.search(joined):
        out.append("synthetic_artifact")
    words = words_of(record.unicode_text)
    if any(a == b == c for a, b, c in zip(words, words[1:], words[2:])):
        out.append("repeated_word_run")
    pairs = Counter(zip(words, words[1:], words[2:]))
    if len(words) >= 9 and pairs.most_common(1)[0][1] >= 3:
        out.append("repeated_phrase_inside")
    if any("\u0900" <= c <= "\u097f" for c in record.roman_text):
        out.append("devanagari_in_roman")
    if words and not any(_is_deva(w) for w in words):
        out.append("no_devanagari_in_target")
    return out


# --- The verdict -------------------------------------------------------------------------------

HARD_FLAGS = frozenset(
    "malformed_devanagari synthetic_artifact devanagari_in_roman no_devanagari_in_target repeated_word_run "
    "translation_or_paraphrase_drift protected_text_altered mixed_script_word schema_violation".split()
)
# Something concrete is wrong: a person should look, whatever the score says.
DOUBT_FLAGS = frozenset(
    "missing_word added_word substituted_word english_converted_to_devanagari untransliterated_nepali listed_misspelling "
    "validator_disagreement validator_unnatural variant_misaligned repeated_phrase_inside".split()
)
HIGH_CONFIDENCE = 0.85
ACCEPTABLE = 0.70
RULES_ONLY_CEILING = 0.92
# What rules can vouch for depends on how the sentence came about.
_SOURCE_CEILING = {"vocabulary_frame": 0.84, "composed_clause": 0.89}


class Validator:
    def __init__(self, lexicon: Lexicon, *, audit_rate: float = 0.05, audit_salt: str = "akshar-audit-v1"):
        self.lexicon = lexicon
        self.audit_rate = audit_rate
        self.audit_salt = audit_salt

    def is_audit_sample(self, sentence_id: str) -> bool:
        return stable_hash64(f"{self.audit_salt}:{sentence_id}") % 1_000_000 < self.audit_rate * 1_000_000

    def validate(
        self,
        record: SentenceRecord,
        verdicts: Sequence[Dict[str, Any]] = (),
        diagnostic: Optional[Dict[str, Any]] = None,
        category_share: Optional[float] = None,
    ) -> Alignment:
        """Fills the judgement fields of ``record``. Running it again gives the same answer.

        ``verdicts`` come from other models, each with the key ``model``.
        """
        flags: Set[str] = set()
        normalized = normalize_unicode(record.original_unicode_text)
        if normalized != record.original_unicode_text.strip():
            flags.add("unicode_normalized")
        record.unicode_text = normalized
        if record.check():
            flags.add("schema_violation")

        alignment = align(record.roman_text, record.unicode_text)
        record.provenance["alignment_score"] = alignment.score
        if alignment.kind == "drift":
            flags.add("translation_or_paraphrase_drift")
        for name, found in (("missing_word", alignment.missing), ("added_word", alignment.added), ("substituted_word", alignment.substituted), ("weak_word_match", alignment.weak)):
            if found:
                flags.add(name)
        for variant in record.alternative_roman_variants:
            other = align(variant.roman, record.unicode_text)
            if not variant.isIntentionalTypo and other.kind != "aligned":
                flags.add("variant_misaligned")

        malformed, wrong, unknown, known_share = spelling_problems(record.unicode_text, self.lexicon)
        if malformed:
            flags.add("malformed_devanagari")
        if wrong:
            flags.add("listed_misspelling")
        if unknown:
            flags.add("word_not_in_lexicon")
        punctuation = punctuation_problems(record.unicode_text)
        flags.update(punctuation)
        flags.update(artifact_problems(record))
        mix_errors, mix_remarks = code_mix_problems(record, alignment, self.lexicon)
        flags.update(mix_errors)
        flags.update(mix_remarks)

        hits = [h for text in (record.roman_text, record.unicode_text, *(v.roman for v in record.alternative_roman_variants)) for h in moderation_hits(text)]
        pii = sorted({k for text in (record.roman_text, record.unicode_text, *record.alternative_unicode_targets) for k in pii_kinds(text)})
        record.moderation_flags = sorted({f"{c}:{s}:{l}" for c, s, l in hits} | {f"pii:{k}" for k in pii})
        record.moderation_flagged = bool(record.moderation_flags)
        blocked = bool(pii) or any(s == "quarantine" for _, s, _ in hits)

        score = (
            0.50 * alignment.score
            + 0.22 * known_share
            + 0.12 * (0.0 if mix_errors else 0.85 if mix_remarks else 1.0)
            + 0.06 * max(0.0, 1 - 0.5 * len(punctuation))
            + 0.10 * (0.0 if flags & HARD_FLAGS else 1.0)
        )
        score -= 0.12 * len(flags & {"missing_word", "added_word", "substituted_word", "listed_misspelling", "untransliterated_nepali", "english_converted_to_devanagari"})
        score = min(score, RULES_ONLY_CEILING, _SOURCE_CEILING.get(record.provenance.get("source_kind", ""), 1.0))
        composed_paragraph = record.provenance.get("source_kind") == "composed_clause" and record.length_bucket == "paragraph"
        if record.is_ambiguous or composed_paragraph:  # each clause is fine, whether they belong together is not known
            score = min(score, 0.84)

        # Only another model than the generating one counts, and each model once.
        independent = {v["model"]: v for v in verdicts if v.get("model") and v["model"] != record.generation_model}
        record.validator_agreement = None
        if independent:
            agree = [v for v in independent.values() if v["correct"]]
            record.validator_agreement = round(len(agree) / len(independent), 4)
            if len(agree) < len(independent):
                flags.add("validator_disagreement")
                score = min(score, 0.45 if not agree else 0.6)
            else:
                score = min(0.97, score + 0.05 * sum(v["score"] for v in independent.values()) / len(independent))
            if any(not v["natural"] for v in independent.values()):
                flags.add("validator_unnatural")
                score = min(score, 0.65)
            for verdict in independent.values():
                for target in verdict.get("alternatives", ()):
                    target = normalize_unicode(target)
                    if target and target != record.unicode_text and target not in record.alternative_unicode_targets and align(record.roman_text, target).kind == "aligned":
                        record.alternative_unicode_targets.append(target)
        record.confidence_score = round(max(0.0, min(1.0, score)), 4)
        record.validation_method = VALIDATION_METHOD + ("+independent_model" if independent else "")
        record.validation_model = ",".join(sorted(independent))

        if diagnostic:
            record.akshar_engine_output = diagnostic.get("akshar_engine_output")
            record.akshar_engine_version = diagnostic.get("akshar_engine_version")
            record.akshar_disagrees = bool(diagnostic.get("akshar_disagrees"))
            record.akshar_cer = diagnostic.get("akshar_cer")

        record.quality_flags = sorted(flags)
        if flags & HARD_FLAGS:
            status = "REJECTED"
        elif blocked:
            status = "QUARANTINED"
        elif flags & DOUBT_FLAGS or record.moderation_flagged or record.is_ambiguous or record.confidence_score < ACCEPTABLE:
            status = "PENDING_HUMAN_VERIFICATION"
        elif record.confidence_score >= HIGH_CONFIDENCE:
            status = "SYNTHETIC_HIGH_CONFIDENCE"
        else:
            status = "SYNTHETIC_VALIDATED"
        record.set_automated_status(status)
        record.is_audit_sample = status == "SYNTHETIC_HIGH_CONFIDENCE" and self.is_audit_sample(record.sentence_id)
        record.required_reviews = 3 if "validator_disagreement" in flags else 2
        record.priority_score = self.priority(record, category_share)
        record.updated_at = utc_now_iso()
        return alignment

    def priority(self, record: SentenceRecord, category_share: Optional[float] = None) -> float:
        """How much a human look at this pair would teach (section 10). 0..1, like the seed rows."""
        if record.verification_status in ("REJECTED", "QUARANTINED"):
            return 0.0
        score = 0.30 + 0.35 * (1 - record.confidence_score)
        score += 0.15 * ("validator_disagreement" in record.quality_flags)
        score += 0.12 * record.akshar_disagrees + 0.06 * min(1.0, record.akshar_cer or 0.0)
        score += 0.10 * record.is_ambiguous
        score += 0.08 * any(self.lexicon.is_rare(w) for w in record.vocabulary_coverage)
        score += 0.07 * record.has_code_mix
        score += 0.04 * (record.difficulty == "hard")
        if category_share is not None and category_share < 0.5 / len(CATEGORIES):
            score += 0.08
        if record.is_audit_sample:
            score = max(score, 0.60)  # hidden errors show only if audits are really looked at
        return round(min(1.0, score), 4)


# --- Duplicates --------------------------------------------------------------------------------

_PRIME = (1 << 61) - 1
_BANDS, _ROWS = 12, 3
_seeded = random.Random(20261227)
_HASHES = tuple((_seeded.randrange(1, _PRIME), _seeded.randrange(_PRIME)) for _ in range(_BANDS * _ROWS))


def char_grams(text: str, size: int = 4) -> Set[int]:
    key = f" {unicode_dedup_key(text)} "
    return {stable_hash64(key[i : i + size]) & 0x1FFFFFFFFFFFFFFF for i in range(max(1, len(key) - size + 1))}


def jaccard(a: Set[int], b: Set[int]) -> float:
    return len(a & b) / len(a | b) if a and b else 0.0


def lsh_bands(grams: Set[int]) -> List[int]:
    """MinHash in 12 bands of 3: finds 99 % of the pairs at Jaccard 0.7, checked exactly afterwards."""
    minima = [min((a * g + b) % _PRIME for g in grams) for a, b in _HASHES]
    return [
        # Signed 64 bit, as SQLite stores integers.
        int.from_bytes(stable_hash64(f"{band}:{minima[band * _ROWS : band * _ROWS + _ROWS]}").to_bytes(8, "big"), "big", signed=True)
        for band in range(_BANDS)
    ]


def content_overlap(a: str, b: str) -> float:
    """A cheap stand-in for semantic similarity: shared content words, whatever their order."""
    x, y = VocabularyTracker.content_words(a), VocabularyTracker.content_words(b)
    return len(x & y) / len(x | y) if x and y else 0.0


class RepetitionAudit:
    """Templates and phrases that come back too often in a batch."""

    def __init__(self) -> None:
        self.rows = 0
        self.templates: Counter = Counter()
        self.phrases: Counter = Counter()

    def add(self, record: SentenceRecord) -> None:
        self.rows += 1
        template = record.provenance.get("template_id")
        if template:
            self.templates[template] += 1
        words = words_of(record.unicode_text)
        self.phrases.update({" ".join(words[i : i + 4]) for i in range(len(words) - 3)})

    def summary(self, share: float = 0.005) -> Dict[str, Any]:
        limit = max(3, int(self.rows * share))
        return {
            "rows": self.rows,
            "distinct_templates": len(self.templates),
            "largest_template_share": round(self.templates.most_common(1)[0][1] / self.rows, 5) if self.templates else 0.0,
            "repeated_phrases": [{"phrase": p, "count": n} for p, n in self.phrases.most_common(20) if n > limit],
        }


# --- Akshar's engine, through Node -------------------------------------------------------------


class DiagnosticUnavailable(RuntimeError):
    pass


def run_akshar_diagnostic(rows: Sequence[Dict[str, Any]], processes: int = 1, timeout: float = 3600) -> Dict[str, Dict[str, Any]]:
    """Answers of the real engine by id. ``rows`` have ``id``, ``roman_text`` and ``unicode_text``."""
    node = shutil.which("node")
    if not node:
        raise DiagnosticUnavailable("node is not installed")
    rows = list(rows)
    if not rows:
        return {}
    processes = max(1, min(processes, len(rows) // 50 + 1))
    jobs = []
    for part in range(processes):
        payload = "".join(json.dumps(r, ensure_ascii=False) + "\n" for r in rows[part::processes])
        process = subprocess.Popen(
            [node, str(TOOL_DIR / "akshar_diagnostic.mjs")], stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.PIPE,
            text=True, encoding="utf-8",
        )
        jobs.append((process, payload))
    results: List[Tuple[int, str, str]] = [(1, "", "")] * len(jobs)

    def drive(i: int) -> None:
        process, payload = jobs[i]
        try:
            out, err = process.communicate(payload, timeout=timeout)
            results[i] = (process.returncode, out, err)
        except subprocess.TimeoutExpired:
            process.kill()
            process.communicate()
            results[i] = (1, "", "timed out")

    threads = [threading.Thread(target=drive, args=(i,)) for i in range(len(jobs))]
    for t in threads:
        t.start()
    for t in threads:
        t.join()
    answers: Dict[str, Dict[str, Any]] = {}
    for code, out, err in results:
        if code:
            raise DiagnosticUnavailable(f"akshar_diagnostic.mjs failed: {err.strip()[-500:]}")
        for line in out.splitlines():
            answer = json.loads(line)
            answers[answer["id"]] = answer
    return answers
