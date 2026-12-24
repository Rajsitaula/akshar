#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Text normalisation and tokenisation for the Akshar Nepali language model.

This module is the build-time twin of the Kotlin runtime code:

* ``normalize_word`` is a line-by-line port of ``DevanagariTextNormalizer.normalizeWord`` (which
  ends with ``DevanagariUnicodeComposer.normalizeDevanagari``) from ``core/nepali-linguistics``.
* ``tokenize`` / ``split_sentences`` / ``word_key`` are mirrored by
  ``org.akshar.linguistics.lm.NepaliLmText``.

The rules, in the order they are applied to a line of text:

1.  Unicode NFC (``unicodedata.normalize``). For Devanagari this decomposes the precomposed nukta
    letters U+0958..U+095F and composes U+0929, U+0931, U+0934, which is exactly what the Kotlin
    normaliser does without a platform normaliser.
2.  Sentence splitting at danda, double danda, ``?``, ``!``, ``|`` and line breaks. A Latin full
    stop is NOT a sentence end (abbreviations such as "डा." and decimal numbers use it); it is an
    ordinary separator.
3.  Tokens are maximal runs of one class; everything else (punctuation, symbols, spaces, hyphens,
    other scripts) separates tokens and is dropped:
      * Devanagari word: letters and signs U+0900..U+0963 and U+0971..U+097F plus ZWJ/ZWNJ;
      * number: ASCII or Devanagari digits, with single ``. , : / -`` between digit groups;
      * foreign word: Latin letters (ASCII and U+00C0..U+024F), with ``'`` between letter groups.
    A token that mixes classes is split at the class change, so "२०७७को" is a number followed
    by "को".
4.  A Devanagari token goes through ``normalize_word`` (repair of ill-formed sequences, eyelash-ra
    form, stray joiners). A token longer than ``MAX_WORD_CHARS`` or without any base letter
    becomes ``<unk>``.
5.  Numbers become the class token ``<num>`` and foreign words ``<foreign>``. A run of the same
    class token is written once.
6.  The model key of a word (``word_key``) is the normalised word without ZWJ/ZWNJ, so
    "गर्‍यो" and "गर्यो" are one model word. The most frequent written form is stored in the model.

Digits are never converted between ASCII and Devanagari, no spelling is changed, and nothing here
consults a dictionary.
"""

from __future__ import annotations

import re
import unicodedata
from typing import Dict, Iterator, List, Optional

VIRAMA = "\u094D"
NUKTA = "\u093C"
ZWJ = "\u200D"
ZWNJ = "\u200C"
LETTER_RA = "\u0930"
LETTER_RRA = "\u0931"
CANDRABINDU = "\u0901"
ANUSVARA = "\u0902"
EYELASH_RA = "\u0930\u094D\u200D"
EYELASH_RA_ALTERNATE = "\u0931\u094D"

UNK = "<unk>"
BOS = "<s>"
EOS = "</s>"
NUM = "<num>"
FOREIGN = "<foreign>"
CLASS_TOKENS = (NUM, FOREIGN)
SPECIAL_TOKENS = (UNK, BOS, EOS, NUM, FOREIGN)

MAX_WORD_CHARS = 32


def is_devanagari(c: str) -> bool:
    return "\u0900" <= c <= "\u097F" or "\uA8E0" <= c <= "\uA8FF"


def is_consonant(c: str) -> bool:
    return "\u0915" <= c <= "\u0939" or "\u0958" <= c <= "\u095F" or "\u0979" <= c <= "\u097F"


def is_independent_vowel(c: str) -> bool:
    return "\u0904" <= c <= "\u0914" or c == "\u0960" or c == "\u0961" or "\u0972" <= c <= "\u0977"


def is_dependent_vowel(c: str) -> bool:
    return (
        c == "\u093A"
        or c == "\u093B"
        or "\u093E" <= c <= "\u094C"
        or c == "\u094E"
        or c == "\u094F"
        or "\u0955" <= c <= "\u0957"
        or c == "\u0962"
        or c == "\u0963"
    )


def is_vowel_modifier(c: str) -> bool:
    return "\u0900" <= c <= "\u0903"


def is_vedic_mark(c: str) -> bool:
    return "\u0951" <= c <= "\u0954" or "\uA8E0" <= c <= "\uA8F1"


def is_combining_mark(c: str) -> bool:
    return is_vowel_modifier(c) or c == NUKTA or is_dependent_vowel(c) or c == VIRAMA or is_vedic_mark(c)


_NUKTA_DECOMPOSITION = {
    "\u0929": "\u0928",
    "\u0931": "\u0930",
    "\u0934": "\u0933",
    "\u0958": "\u0915",
    "\u0959": "\u0916",
    "\u095A": "\u0917",
    "\u095B": "\u091C",
    "\u095C": "\u0921",
    "\u095D": "\u0922",
    "\u095E": "\u092B",
    "\u095F": "\u092F",
}
_NUKTA_COMPOSITION = {"\u0928": "\u0929", "\u0930": "\u0931", "\u0933": "\u0934"}

_FUSE_MATRAS = {
    ("ा", "े"): "ो",
    ("ा", "ै"): "ौ",
    ("े", "ा"): "ो",
    ("ै", "ा"): "ौ",
}
_FUSE_VOWEL_AND_MATRA = {
    ("अ", "ा"): "आ",
    ("अ", "ो"): "ओ",
    ("अ", "ौ"): "औ",
    ("आ", "े"): "ओ",
    ("आ", "ै"): "औ",
    ("ए", "े"): "ऐ",
}
_INDEPENDENT_VOWEL = {
    "ा": "आ",
    "ि": "इ",
    "ी": "ई",
    "ु": "उ",
    "ू": "ऊ",
    "ृ": "ऋ",
    "े": "ए",
    "ै": "ऐ",
    "ो": "ओ",
    "ौ": "औ",
}


def _mark_rank(c: str) -> int:
    if c == NUKTA:
        return 0
    if c == VIRAMA or is_dependent_vowel(c):
        return 1
    if is_vowel_modifier(c):
        return 2
    if is_vedic_mark(c):
        return 3
    return 1


def normalize_devanagari(text: str) -> str:
    """Port of ``DevanagariUnicodeComposer.normalizeDevanagari``."""
    if not any(is_devanagari(c) for c in text):
        return text
    chars: List[str] = []
    for c in text:
        base = _NUKTA_DECOMPOSITION.get(c)
        if base is not None:
            chars.append(base)
            chars.append(NUKTA)
        else:
            chars.append(c)
    i = 0
    n = len(chars)
    while i < n:
        if is_combining_mark(chars[i]):
            j = i
            while j < n and is_combining_mark(chars[j]):
                j += 1
            if j - i > 1:
                chars[i:j] = sorted(chars[i:j], key=_mark_rank)  # sorted() is stable
            i = j
        else:
            i += 1
    out: List[str] = []
    k = 0
    while k < n:
        c = chars[k]
        if k + 1 < n and chars[k + 1] == NUKTA:
            composed = _NUKTA_COMPOSITION.get(c)
            if composed is not None:
                out.append(composed)
                k += 2
                continue
        out.append(c)
        k += 1
    return "".join(out)


def _consonant_follows(src: str, start: int) -> bool:
    i = start
    while i < len(src) and (src[i] == ZWJ or src[i] == ZWNJ or src[i] == VIRAMA):
        i += 1
    return i < len(src) and is_consonant(src[i])


def _append_matra(out: List[str], c: str, last: str) -> None:
    if last == "" or (not is_devanagari(last) and last != ZWJ and last != ZWNJ):
        vowel = _INDEPENDENT_VOWEL.get(c)
        if vowel is not None:
            out.append(vowel)
    elif last == VIRAMA:
        out.pop()
        out.append(c)
    elif last == ZWJ or last == ZWNJ:
        out.pop()
        if out and out[-1] == VIRAMA:
            out.pop()
        out.append(c)
    elif is_dependent_vowel(last):
        fused = last if last == c else _FUSE_MATRAS.get((last, c))
        if fused is not None:
            out.pop()
            out.append(fused)
    elif is_independent_vowel(last):
        fused = _FUSE_VOWEL_AND_MATRA.get((last, c))
        if fused is not None:
            out.pop()
            out.append(fused)
    elif is_vowel_modifier(last):
        if len(out) >= 2 and is_consonant(out[-2]):
            out.insert(len(out) - 1, c)
    elif is_consonant(last) or last == NUKTA:
        out.append(c)
    else:
        vowel = _INDEPENDENT_VOWEL.get(c)
        if vowel is not None:
            out.append(vowel)


def normalize_word(word: str) -> str:
    """Port of ``DevanagariTextNormalizer.normalizeWord`` (default reading)."""
    if not word or not any(is_devanagari(c) for c in word):
        return word
    src = word.replace(EYELASH_RA_ALTERNATE, EYELASH_RA)
    out: List[str] = []
    for index, raw in enumerate(src):
        c = LETTER_RA if raw == LETTER_RRA else raw
        last = out[-1] if out else ""
        if c == ZWJ or c == ZWNJ:
            if last == VIRAMA:
                out.append(c)
        elif c == VIRAMA:
            if last == VIRAMA:
                pass
            elif last != "" and (is_consonant(last) or last == NUKTA):
                out.append(c)
            elif last != "" and is_dependent_vowel(last) and len(out) >= 2 and (
                is_consonant(out[-2]) or out[-2] == NUKTA
            ):
                if _consonant_follows(src, index + 1):
                    out.pop()
                    out.append(c)
        elif is_dependent_vowel(c):
            _append_matra(out, c, last)
        elif is_vowel_modifier(c):
            if last == c:
                pass
            elif last != "" and is_vowel_modifier(last) and last in (CANDRABINDU, ANUSVARA) and c in (
                CANDRABINDU,
                ANUSVARA,
            ):
                pass
            elif last == "" or not is_devanagari(last):
                pass
            elif last == VIRAMA:
                pass
            else:
                out.append(c)
        elif c == NUKTA:
            if last != "" and is_consonant(last):
                out.append(c)
        else:
            out.append(c)
    while out and (out[-1] == ZWJ or out[-1] == ZWNJ):
        out.pop()
    return normalize_devanagari("".join(out))


def word_key(word: str) -> str:
    """The model key of a normalised word: the word without ZWJ and ZWNJ."""
    if ZWJ in word or ZWNJ in word:
        return word.replace(ZWJ, "").replace(ZWNJ, "")
    return word


def is_model_word(word: str) -> bool:
    """True for a token that may enter the vocabulary: Devanagari only, with a base letter."""
    if not word or len(word) > MAX_WORD_CHARS:
        return False
    has_base = False
    for c in word:
        if c == ZWJ or c == ZWNJ:
            continue
        if not ("\u0900" <= c <= "\u0963" or "\u0971" <= c <= "\u097F"):
            return False
        if is_consonant(c) or is_independent_vowel(c) or c == "\u0950":
            has_base = True
    return has_base


_DEV = "\u0900-\u0963\u0971-\u097F\u200C\u200D"
_DIGIT = "0-9\u0966-\u096F"
_LATIN = "A-Za-z\u00C0-\u00D6\u00D8-\u00F6\u00F8-\u024F"
_TOKEN_RE = re.compile(
    "([" + _DEV + "]+)"
    "|([" + _DIGIT + "]+(?:[.,:/\\-][" + _DIGIT + "]+)*)"
    "|([" + _LATIN + "]+(?:'[" + _LATIN + "]+)*)"
)
_SENTENCE_END_RE = re.compile("[\u0964\u0965?!|\n\r]+")
_JOINERS = ZWJ + ZWNJ


class Tokenizer:
    """Tokenises sentences. Keeps a cache of normalised Devanagari tokens."""

    def __init__(self) -> None:
        self._cache: Dict[str, str] = {}

    def normalize_token(self, raw: str) -> str:
        cached = self._cache.get(raw)
        if cached is None:
            word = normalize_word(raw)
            cached = word if is_model_word(word) else UNK
            if len(self._cache) < 4_000_000:
                self._cache[raw] = cached
        return cached

    def tokenize(self, sentence: str) -> List[str]:
        """Tokens of one sentence in written form (joiners kept), class tokens applied."""
        out: List[str] = []
        last: Optional[str] = None
        for match in _TOKEN_RE.finditer(sentence):
            kind = match.lastindex
            if kind == 1:
                raw = match.group(1)
                if not raw.strip(_JOINERS):
                    continue
                token = self.normalize_token(raw)
            elif kind == 2:
                token = NUM
            else:
                token = FOREIGN
            if token is last and (token is NUM or token is FOREIGN):
                continue
            out.append(token)
            last = token
        return out


def split_sentences(text: str) -> Iterator[str]:
    """Yields the sentences of NFC-normalised ``text`` (may yield empty strings)."""
    return iter(_SENTENCE_END_RE.split(text))


def nfc(text: str) -> str:
    return unicodedata.normalize("NFC", text)


def keys_of(tokens: List[str]) -> List[str]:
    return [word_key(t) for t in tokens]
